package com.defha.naffidha;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Arabic speech recognition: ar-YE first, ar-SA fallback on error.
 * Partial results stream to the pill. Clear Arabic message when no
 * recognition engine exists on the phone.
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
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static boolean isListening() { return listening; }

    public static void start(Context ctx, Listener listener) {
        MAIN.post(() -> startInternal(ctx.getApplicationContext(), listener, false));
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

    private static void startInternal(Context ctx, Listener listener, boolean fallback) {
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
        try {
            recognizer = SpeechRecognizer.createSpeechRecognizer(ctx);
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
                    // ar-YE unavailable on this phone: retry once with ar-SA.
                    startInternal(ctx, listener, true);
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
                    startInternal(ctx, listener, true);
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
            if (!fallback) startInternal(ctx, listener, true);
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
