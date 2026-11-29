package dev.nulldori.eamemu;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.nfc.NfcAdapter;
import android.nfc.cardemulation.NfcFCardEmulation;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.facebook.react.bridge.LifecycleEventListener;
import com.facebook.react.bridge.Promise;
import com.facebook.react.bridge.ReactApplicationContext;
import com.facebook.react.bridge.ReactContextBaseJavaModule;
import com.facebook.react.bridge.ReactMethod;
import com.facebook.react.bridge.UiThreadUtil;
import com.facebook.react.common.LifecycleState;

import java.util.HashMap;
import java.util.Map;

/**
 * Controls HCE-F emulation for the card the user turned on.
 *
 * The system can drop the foreground registration without telling the app (NFC turned off,
 * screen locked on Android 14+, another HCE-F app installed). So this module keeps the card the
 * user wants active in {@link #activeSid}, registers it again whenever it can, and reports every
 * change of that value to JS through the {@link #EVENT_ACTIVE_SID_CHANGED} event.
 *
 * All state is read and written on the UI thread, where the lifecycle callbacks and broadcasts
 * also arrive.
 */
public class HcefModule extends ReactContextBaseJavaModule implements LifecycleEventListener {
    private static final String TAG = "Hcef";
    private static final String SYSTEM_CODE = "4000";
    static final String EVENT_ACTIVE_SID_CHANGED = "HcefActiveSidChanged";

    private final ComponentName componentName;
    private final boolean isHceFSupport;
    private final boolean wasNfcEnabledAtStart;

    @Nullable
    private NfcFCardEmulation nfcFCardEmulation = null;

    /** Card number the user turned on, or null when emulation is off. */
    @Nullable
    private String activeSid = null;

    private final BroadcastReceiver nfcStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            int state = intent.getIntExtra(NfcAdapter.EXTRA_ADAPTER_STATE, NfcAdapter.STATE_OFF);
            if (state == NfcAdapter.STATE_ON) {
                // Turning NFC off clears the foreground registration, so register again.
                reassertIfResumed();
            }
        }
    };

    HcefModule(ReactApplicationContext context) {
        super(context);
        componentName = new ComponentName(context, eAMEMuService.class);
        isHceFSupport = context.getPackageManager()
                .hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION_NFCF);
        wasNfcEnabledAtStart = isHceFSupport && ensureCardEmulation();

        if (isHceFSupport) {
            context.addLifecycleEventListener(this);
            ContextCompat.registerReceiver(
                    context,
                    nfcStateReceiver,
                    new IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED);
        }
    }

    @Override
    public String getName() {
        return "Hcef";
    }

    @Override
    public Map<String, Object> getConstants() {
        final Map<String, Object> constants = new HashMap<>();
        constants.put("support", isHceFSupport);
        constants.put("enabled", wasNfcEnabledAtStart);
        return constants;
    }

    @Override
    public void invalidate() {
        if (isHceFSupport) {
            ReactApplicationContext context = getReactApplicationContext();
            context.removeLifecycleEventListener(this);
            context.unregisterReceiver(nfcStateReceiver);
        }
        super.invalidate();
    }

    /**
     * Gets the NfcFCardEmulation instance and registers the system code. NFC may be off when the
     * app starts, so this is retried until it succeeds.
     */
    private boolean ensureCardEmulation() {
        if (nfcFCardEmulation != null) {
            return true;
        }

        NfcAdapter nfcAdapter = NfcAdapter.getDefaultAdapter(getReactApplicationContext());
        if (nfcAdapter == null || !nfcAdapter.isEnabled()) {
            return false;
        }

        NfcFCardEmulation emulation = NfcFCardEmulation.getInstance(nfcAdapter);
        if (emulation == null) {
            return false;
        }
        if (!emulation.registerSystemCodeForService(componentName, SYSTEM_CODE)) {
            Log.w(TAG, "registerSystemCodeForService returned false");
        }
        nfcFCardEmulation = emulation;
        return true;
    }

    private void setActiveSid(@Nullable String sid) {
        if (sid == null ? activeSid == null : sid.equals(activeSid)) {
            return;
        }
        activeSid = sid;
        getReactApplicationContext().emitDeviceEvent(EVENT_ACTIVE_SID_CHANGED, sid);
    }

    private boolean isHostResumed() {
        return getReactApplicationContext().getLifecycleState() == LifecycleState.RESUMED;
    }

    /** Registers the card with the system. Returns false if the system refused it. */
    private boolean register(Activity activity, String sid) {
        try {
            return nfcFCardEmulation.setNfcid2ForService(componentName, sid)
                    && nfcFCardEmulation.enableService(activity, componentName);
        } catch (RuntimeException e) {
            Log.w(TAG, "registering the service failed", e);
            return false;
        }
    }

    private void unregister(Activity activity) {
        try {
            // false only means nothing was registered any more, which is the goal anyway.
            nfcFCardEmulation.disableService(activity);
        } catch (RuntimeException e) {
            Log.w(TAG, "unregistering the service failed", e);
        }
    }

    /**
     * Registers the active card again while the app is in the foreground. If the system refuses,
     * the card is turned off so the UI does not claim it is active.
     */
    private void reassertIfResumed() {
        if (activeSid == null || !isHostResumed()) {
            return;
        }
        Activity activity = getReactApplicationContext().getCurrentActivity();
        if (activity == null || !ensureCardEmulation()) {
            return;
        }
        if (!register(activity, activeSid)) {
            Log.w(TAG, "re-registering the active card failed; turning it off");
            setActiveSid(null);
        }
    }

    @ReactMethod
    public void getActiveSid(Promise promise) {
        UiThreadUtil.runOnUiThread(() -> promise.resolve(activeSid));
    }

    @ReactMethod
    public void enableService(String sid, Promise promise) {
        UiThreadUtil.runOnUiThread(() -> {
            if (!ensureCardEmulation()) {
                promise.reject("NFC_UNAVAILABLE", "NFC is off or HCE-F is not available");
                return;
            }
            Activity activity = getReactApplicationContext().getCurrentActivity();
            if (activity == null || !isHostResumed()) {
                promise.reject("NOT_RESUMED", "The app is not in the foreground");
                return;
            }

            if (!register(activity, sid)) {
                // Changing the NFCID2 may already have dropped the previous card, so make sure
                // nothing stays registered and report every card as off.
                unregister(activity);
                setActiveSid(null);
                promise.reject("ENABLE_FAILED", "The system refused to enable HCE-F");
                return;
            }
            setActiveSid(sid);
            promise.resolve(true);
        });
    }

    @ReactMethod
    public void disableService(Promise promise) {
        UiThreadUtil.runOnUiThread(() -> {
            Activity activity = getReactApplicationContext().getCurrentActivity();
            if (nfcFCardEmulation != null && activity != null && isHostResumed()) {
                unregister(activity);
            }
            // When the app is not resumed the system has already dropped the registration.
            setActiveSid(null);
            promise.resolve(true);
        });
    }

    @Override
    public void onHostResume() {
        reassertIfResumed();
    }

    @Override
    public void onHostPause() {
        Activity activity = getReactApplicationContext().getCurrentActivity();
        if (activeSid != null && nfcFCardEmulation != null && activity != null) {
            unregister(activity);
        }
    }

    @Override
    public void onHostDestroy() {
    }
}
