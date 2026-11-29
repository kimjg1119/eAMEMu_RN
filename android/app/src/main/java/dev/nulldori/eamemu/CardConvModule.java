package dev.nulldori.eamemu;

import com.facebook.react.bridge.ReactApplicationContext;
import com.facebook.react.bridge.ReactContextBaseJavaModule;
import com.facebook.react.bridge.ReactMethod;
import com.facebook.react.bridge.Promise;

import java.util.Locale;

public class CardConvModule extends ReactContextBaseJavaModule {
    private static ReactApplicationContext reactContext;
    private static A converter;

    CardConvModule(ReactApplicationContext context){
        super(context);
        reactContext = context;
        converter = new A();
    }

    @Override
    public String getName(){ return "CardConv"; }

    @ReactMethod
    void convertSID(String sid, Promise promise){
        if(sid.length() != 16 || sid.startsWith("02FE") == false){
            promise.reject("SID_FORMAT_ERROR", "SID must be 16-digit hex string.");
            return;
        }

        try {
            promise.resolve(converter.toKonamiID(sid));
        } catch (RuntimeException e) {
            promise.reject("SID_FORMAT_ERROR", e);
        }
    }

    @ReactMethod
    void convertKonamiID(String konamiId, Promise promise){
        // Accept the number as shown on a card ("XXXX - XXXX - ...") as well as the raw form.
        String normalized = konamiId == null ? "" : konamiId.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT);
        if(!normalized.matches("[0-9A-HJ-NPR-UW-Z]{16}")){
            promise.reject("KONAMI_ID_FORMAT_ERROR", "Konami ID must be 16 characters from 0-9 and A-Z without I, O, Q and V.");
            return;
        }

        String sid;
        try {
            sid = converter.toUID(normalized);
        } catch (RuntimeException e) {
            promise.reject("KONAMI_ID_CHECKSUM_ERROR", e);
            return;
        }

        // toUID returns an empty string when the decoded ID does not match the card type.
        // HCE-F only accepts an NFCID2 of the form 02FE followed by 12 hex digits.
        if(!sid.matches("02FE[0-9A-F]{12}")){
            promise.reject("NOT_HCEF_CARD", "Konami ID does not belong to an HCE-F card.");
            return;
        }

        promise.resolve(sid);
    }
}
