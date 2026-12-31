package com.defha.naffidha;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Build;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Arabic speech recognition, offline-first: the on-device recognizer
 * is tried first when the phone offers it (Android 12+), ar-YE then
 * ar-SA; only when no on-device engine/language exists does it fall
 * back to the regular engine, which may need the network depending
 * on the phone. That limit is labelled honestly in the UI; command
 * understanding and execution are always offline in offline mode.
 * Partial results stream to the pill.
 */
public final class Voice {
    private Voice() {}

    public interface Listener {
        void onPartial(String text);
        void onFinal(String text);
        void onError(String arabicMessage);
        void onListening();
    }

    private static SpeechRecognizer recognizer;
    private static boolean listening;
    private static volatile boolean lastOnDevice;
    private static volatile boolean onDeviceKnown;

    /** True when the last session really used the on-device engine. */
    public static boolean lastWasOnDevice() { return lastOnDevice; }

    /** Whether this phone offers an on-device recognizer at all. */
    public static boolean onDeviceAvailable(Context ctx) {
        try {
            return Build.VERSION.SDK_INT >= 31
                    && SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx);
        } catch (Exception e) {
            return false;
        }
    }

    /** Honest Arabic label of the speech engine situation. */
    public static String engineLabel(Context ctx) {
        if (onDeviceAvailable(ctx)) {
            return onDeviceKnown && lastOnDevice
                    ? "التعرف الصوتي على الجهاز نفسه (أوفلاين) — آخر جلسة اشتغلت كذا فعلًا."
                    : "يوجد تعرف صوتي على الجهاز؛ أجرّبه أولًا، وإن غابت حزمة العربية أرجع لمحرك الهاتف العادي وقد يحتاج نت.";
        }
        return "لا يوجد تعرف صوتي على الجهاز في هذا الهاتف؛ محرك الهاتف العادي قد يحتاج نت لسماعك، بينما الفهم والتنفيذ أوفلاين.";
    }
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static boolean isListening() { return listening; }

    public static void start(Context ctx, Listener listener) {
        MAIN.post(() -> startInternal(ctx.getApplicationContext(), listener, false, true));
    }

    public static void stop() {
        MAIN.post(() -> {
            if (recognizer != null) {
                try { recognizer.stopListening(); } catch (Exception ignored) {}
            }
            listening = false;
        });
    }

    public static void cancel() {
        MAIN.post(() -> {
            if (recognizer != null) {
                try { recognizer.cancel(); } catch (Exception ignored) {}
                try { recognizer.destroy(); } catch (Exception ignored) {}
                recognizer = null;
            }
            listening = false;
        });
    }

    private static void startInternal(Context ctx, Listener listener, boolean fallback,
                                      boolean tryOnDevice) {
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            listening = false;
            listener.onError("لا يوجد محرك تعرّف صوتي على هذا الهاتف. "
                    + "فعّل «التعرف الصوتي من جوجل» من إعدادات الهاتف، "
                    + "أو اكتب الأمر كتابة من داخل التطبيق.");
            return;
        }
        if (recognizer != null) {
            try { recognizer.destroy(); } catch (Exception ignored) {}
            recognizer = null;
        }
        final boolean useOnDevice = tryOnDevice && onDeviceAvailable(ctx);
        try {
            recognizer = useOnDevice
                    ? SpeechRecognizer.createOnDeviceSpeechRecognizer(ctx)
                    : SpeechRecognizer.createSpeechRecognizer(ctx);
            lastOnDevice = useOnDevice;
            onDeviceKnown = true;
        } catch (Exception e) {
            listening = false;
            listener.onError("تعذّر بدء محرك التعرّف الصوتي على هذا الهاتف. "
                    + "جرّب كتابة الأمر بدلًا من الصوت.");
            return;
        }

        final String language = fallback ? "ar-SA" : "ar-YE";
        recognizer.setRecognitionListener(new RecognitionListener() {
            @Override public void onReadyForSpeech(Bundle params) {
                listening = true;
                listener.onListening();
            }
            @Override public void onBeginningOfSpeech() {}
            @Override public void onRmsChanged(float rmsdB) {}
            @Override public void onBufferReceived(byte[] buffer) {}
            @Override public void onEndOfSpeech() { listening = false; }

            @Override public void onError(int error) {
                listening = false;
                boolean languageProblem = error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED
                        || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE
                        || error == SpeechRecognizer.ERROR_NO_MATCH
                        || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT;
                if (!fallback && languageProblem) {
                    // ar-YE unavailable: retry once with ar-SA.
                    startInternal(ctx, listener, true, tryOnDevice);
                    return;
                }
                if (tryOnDevice && languageProblem) {
                    // No Arabic pack on-device: regular engine, labelled.
                    startInternal(ctx, listener, false, false);
                    return;
                }
                listener.onError(arabicError(error));
            }

            @Override public void onResults(Bundle results) {
                listening = false;
                ArrayList<String> matches = results.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION);
                if (matches != null && !matches.isEmpty()
                        && !matches.get(0).trim().isEmpty()) {
                    listener.onFinal(matches.get(0).trim());
                } else if (!fallback) {
                    startInternal(ctx, listener, true, tryOnDevice);
                } else if (tryOnDevice) {
                    startInternal(ctx, listener, false, false);
                } else {
                    listener.onError("ما سمعت أمرًا واضحًا. قرّب الهاتف وجرّب مرة ثانية.");
                }
            }

            @Override public void onPartialResults(Bundle partialResults) {
                ArrayList<String> matches = partialResults.getStringArrayList(
                        SpeechRecognizer.RESULTS_RECOGNITION);
                if (matches != null && !matches.isEmpty()
                        && !matches.get(0).trim().isEmpty()) {
                    listener.onPartial(matches.get(0).trim());
                }
            }

            @Override public void onEvent(int eventType, Bundle params) {}
        });

        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, language);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, language);
        intent.putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false);
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
        intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, ctx.getPackageName());
        try {
            recognizer.startListening(intent);
            listening = true;
        } catch (Exception e) {
            listening = false;
            if (!fallback) startInternal(ctx, listener, true, tryOnDevice);
            else if (tryOnDevice) startInternal(ctx, listener, false, false);
            else listener.onError("تعذّر بدء الاستماع. تأكد من إذن الميكروفون وجرّب مجددًا.");
        }
    }

    private static String arabicError(int error) {
        switch (error) {
            case SpeechRecognizer.ERROR_AUDIO:
                return "مشكلة في الميكروفون. تأكد أنه غير مستخدم بتطبيق آخر.";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS:
                return "إذن الميكروفون غير ممنوح. امنحه من بطاقة الصلاحيات داخل «نفّذها».";
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT:
            case SpeechRecognizer.ERROR_SERVER:
                return "محرك التعرّف يحتاج اتصالًا بالشبكة الآن ولم يصله. "
                        + "تأكد من الاتصال أو اكتب الأمر كتابة.";
            case SpeechRecognizer.ERROR_NO_MATCH:
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                return "ما سمعت أمرًا واضحًا. قرّب الهاتف وجرّب مرة ثانية.";
            case SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED:
            case SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE:
                return "العربية غير متاحة في محرك التعرّف على هذا الهاتف. "
                        + "نزّل حزمة العربية من إعدادات التعرف الصوتي، أو اكتب الأمر كتابة.";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                return "المحرك مشغول لحظة. انتظر ثانية وجرّب مجددًا.";
            default:
                return "تعذّر التعرّف الصوتي هذه المرة. جرّب مجددًا أو اكتب الأمر كتابة.";
        }
    }

    /** Best Arabic locale available for TTS, or null. */
    public static Locale arabicLocale() {
        return new Locale("ar");
    }
}
