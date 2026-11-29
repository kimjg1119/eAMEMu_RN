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
 * The user's intent, the card number in {@link #activeSid}, is the only state this module keeps.
 * The system registration cannot be queried and can be dropped without notice (screen off on
 * Android 14+, NFC turned off, NFC-F services changing), so it is reconciled to the intent at
 * every point the app can act: when the user toggles a card, on resume, and when NFC turns on.
 * Every change of the intent is reported to JS through {@link #EVENT_ACTIVE_SID_CHANGED}.
 *
 * Reconciling never calls setNfcid2ForService with the value the system already has, because
 * every successful call drops the current registration and the call fails while a reader is
 * talking to the phone. The system code comes from res/xml/nfc_setting.xml and is never
 * registered at runtime for the same reason.
 *
 * All state is read and written on the UI thread, where the lifecycle callbacks and broadcasts
 * also arrive.
 */
public class HcefModule extends ReactContextBaseJavaModule implements LifecycleEventListener {
    private static final String TAG = "Hcef";
    static final String EVENT_ACTIVE_SID_CHANGED = "HcefActiveSidChanged";

    private final ComponentName componentName;
    private final boolean isHceFSupport;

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
                // Turning NFC off clears the registration, so register the active card again.
                reconcileIfResumed();
            }
        }
    };

    HcefModule(ReactApplicationContext context) {
        super(context);
        componentName = new ComponentName(context, eAMEMuService.class);
        isHceFSupport = context.getPackageManager()
                .hasSystemFeature(PackageManager.FEATURE_NFC_HOST_CARD_EMULATION_NFCF);

        if (isHceFSupport) {
            // If the host is already resumed, this posts onHostResume, which also removes a
            // registration left over from a crashed process or a JS reload.
            context.addLifecycleEventListener(this);
            // The NFC service sends this broadcast from its own uid, not the system uid, so a
            // non-exported receiver never gets it. Only the system can send this protected
            // broadcast, so exporting the receiver is safe.
            ContextCompat.registerReceiver(
                    context,
                    nfcStateReceiver,
                    new IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED),
                    ContextCompat.RECEIVER_EXPORTED);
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
        constants.put("enabled", isHceFSupport && isNfcOn());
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

    private boolean isNfcOn() {
        NfcAdapter adapter = NfcAdapter.getDefaultAdapter(getReactApplicationContext());
        return adapter != null && adapter.isEnabled();
    }

    /** Returns the card emulation instance, or null while NFC is off or unavailable. */
    @Nullable
    private NfcFCardEmulation getCardEmulation() {
        if (!isHceFSupport || !isNfcOn()) {
            return null;
        }
        if (nfcFCardEmulation == null) {
            NfcAdapter adapter = NfcAdapter.getDefaultAdapter(getReactApplicationContext());
            nfcFCardEmulation = NfcFCardEmulation.getInstance(adapter);
        }
        return nfcFCardEmulation;
    }

    @Nullable
    private Activity getResumedActivity() {
        if (getReactApplicationContext().getLifecycleState() != LifecycleState.RESUMED) {
            return null;
        }
        return getReactApplicationContext().getCurrentActivity();
    }

    private void setActiveSid(@Nullable String sid) {
        if (sid == null ? activeSid == null : sid.equals(activeSid)) {
            return;
        }
        activeSid = sid;
        getReactApplicationContext().emitDeviceEvent(EVENT_ACTIVE_SID_CHANGED, sid);
    }

    /**
     * Sets the NFCID2 only when the system has a different one. Returns false if the system
     * refused, which happens while a reader is talking to the phone; nothing changes then.
     */
    private boolean applyNfcid2(NfcFCardEmulation emulation, String sid) {
        return sid.equalsIgnoreCase(emulation.getNfcid2ForService(componentName))
                || emulation.setNfcid2ForService(componentName, sid);
    }

    private void disableQuietly(NfcFCardEmulation emulation, Activity activity) {
        try {
            // false only means nothing was registered any more, which is the goal anyway.
            emulation.disableService(activity);
        } catch (RuntimeException e) {
            Log.w(TAG, "disableService failed", e);
        }
    }

    /**
     * Makes the system registration match {@link #activeSid}. Returns false if the system refused
     * to register the active card. While NFC is off there is nothing to register; the receiver
     * reconciles again when NFC turns on.
     */
    private boolean reconcile(Activity activity) {
        NfcFCardEmulation emulation = getCardEmulation();
        if (emulation == null) {
            return true;
        }
        if (activeSid == null) {
            disableQuietly(emulation, activity);
            return true;
        }
        try {
            return applyNfcid2(emulation, activeSid)
                    && emulation.enableService(activity, componentName);
        } catch (RuntimeException e) {
            Log.w(TAG, "registering the active card failed", e);
            return false;
        }
    }

    /** Reconciles while the app is resumed, and turns the card off if the system refuses it. */
    private void reconcileIfResumed() {
        Activity activity = getResumedActivity();
        if (activity == null) {
            return;
        }
        if (!reconcile(activity)) {
            Log.w(TAG, "the system refused the active card; turning it off");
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
            Activity activity = getResumedActivity();
            if (activity == null) {
                promise.reject("NOT_RESUMED", "The app is not in the foreground");
                return;
            }
            NfcFCardEmulation emulation = getCardEmulation();
            if (emulation == null) {
                promise.reject("NFC_OFF", "NFC is off or HCE-F is not available");
                return;
            }

            try {
                if (!applyNfcid2(emulation, sid)) {
                    // Nothing changed, so the previous card (if any) is still registered.
                    promise.reject("BUSY", "The NFCID2 cannot be changed while a reader is active");
                    return;
                }
                if (!emulation.enableService(activity, componentName)) {
                    // Setting the NFCID2 has already dropped the previous card.
                    setActiveSid(null);
                    promise.reject("ENABLE_FAILED", "The system refused to enable HCE-F");
                    return;
                }
            } catch (RuntimeException e) {
                disableQuietly(emulation, activity);
                setActiveSid(null);
                promise.reject("ENABLE_FAILED", e);
                return;
            }
            setActiveSid(sid);
            promise.resolve(true);
        });
    }

    @ReactMethod
    public void disableService(Promise promise) {
        UiThreadUtil.runOnUiThread(() -> {
            setActiveSid(null);
            // When the app is not resumed the system has already dropped the registration.
            Activity activity = getResumedActivity();
            NfcFCardEmulation emulation = getCardEmulation();
            if (activity != null && emulation != null) {
                disableQuietly(emulation, activity);
            }
            promise.resolve(true);
        });
    }

    @Override
    public void onHostResume() {
        reconcileIfResumed();
    }

    @Override
    public void onHostPause() {
        // The intent stays. Unregistering here makes every resume register from scratch, which
        // also repairs a registration the system kept but stopped routing.
        Activity activity = getReactApplicationContext().getCurrentActivity();
        NfcFCardEmulation emulation = getCardEmulation();
        if (activeSid != null && activity != null && emulation != null) {
            disableQuietly(emulation, activity);
        }
    }

    @Override
    public void onHostDestroy() {
    }
}
