package com.openclaw.hands;

import android.content.Context;
import android.os.Bundle;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public class TTSEngine {

    private static final String TAG = "OpenClaw-TTS";
    private static final String GOOGLE_TTS_ENGINE = "com.google.android.tts";

    private static TextToSpeech tts;
    private static volatile boolean initialized = false;
    private static String activeVoice = "";
    private static String activeLanguage = "en-US";

    public static void init(Context context) {
        if (tts != null) return;
        try {
            tts = new TextToSpeech(context.getApplicationContext(), status -> {
                if (status == TextToSpeech.SUCCESS) {
                    Log.i(TAG, "TTS engine loaded, selecting best voice...");
                    selectBestVoice();
                    initialized = true;
                } else {
                    Log.e(TAG, "TTS init failed: " + status);
                }
            }, GOOGLE_TTS_ENGINE);
        } catch (Exception e) {
            Log.e(TAG, "Google TTS not available, trying system default");
            tts = new TextToSpeech(context.getApplicationContext(), status -> {
                if (status == TextToSpeech.SUCCESS) {
                    selectBestVoice();
                    initialized = true;
                }
            });
        }
    }

    private static void selectBestVoice() {
        try {
            // Try to find a neural/enhanced voice for natural sound
            Set<Voice> voices = tts.getVoices();
            Voice bestVoice = null;
            int bestScore = 0;

            if (voices != null) {
                for (Voice voice : voices) {
                    if (!voice.getLocale().getLanguage().equals("en")) continue;

                    int score = 0;

                    // Prefer neural/enhanced voices (highest priority)
                    String name = voice.getName().toLowerCase();
                    if (name.contains("neural") || name.contains("enhanced")) score += 100;
                    if (name.contains("wavenet")) score += 90;
                    if (name.contains("studio")) score += 80;

                    // Prefer en-US
                    if (voice.getLocale().getLanguage().equals("en") &&
                        voice.getLocale().getCountry().equals("US")) score += 20;

                    // Prefer network-quality voices
                    if (voice.getQuality() == Voice.QUALITY_VERY_HIGH) score += 50;
                    else if (voice.getQuality() == Voice.QUALITY_HIGH) score += 30;

                    // Prefer non-local voices (network voices sound better)
                    if (!voice.isNetworkConnectionRequired()) {
                        // Local voice, still good but prefer network for quality
                        score += 10;
                    } else {
                        score += 25; // Network voices typically sound better
                    }

                    // Avoid very slow latency
                    if (voice.getLatency() == Voice.LATENCY_VERY_LOW) score += 10;

                    if (score > bestScore) {
                        bestScore = score;
                        bestVoice = voice;
                    }
                    Log.d(TAG, "Voice: " + name + " score=" + score + " quality=" +
                            voice.getQuality() + " locale=" + voice.getLocale());
                }
            }

            if (bestVoice != null) {
                tts.setVoice(bestVoice);
                activeVoice = bestVoice.getName();
                Log.i(TAG, "Selected voice: " + activeVoice + " (score: " + bestScore + ")");
            } else {
                // Fallback: set high quality locale
                Locale us = Locale.US;
                tts.setLanguage(us);
                Log.i(TAG, "Using default en-US voice");
            }

            // Optimize for natural speech
            tts.setSpeechRate(1.05f);  // Slightly faster feels more natural
            tts.setPitch(1.0f);        // Natural pitch

        } catch (Exception e) {
            Log.e(TAG, "Voice selection error: " + e.getMessage());
            tts.setLanguage(Locale.US);
        }
    }

    public static String speak(String text) {
        if (!initialized || tts == null) {
            return "{\"error\":\"TTS not initialized\"}";
        }
        try {
            String utteranceId = "oc-" + System.currentTimeMillis();
            Bundle params = new Bundle();
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f);
            int result = tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId);
            if (result == TextToSpeech.SUCCESS) {
                return "{\"ok\":true,\"voice\":\"" + activeVoice + "\"}";
            }
            return "{\"error\":\"speak failed: " + result + "\"}";
        } catch (Exception e) {
            return "{\"error\":\"" + e.getMessage() + "\"}";
        }
    }

    public static String speakToFile(Context context, String text) {
        if (!initialized || tts == null) {
            return "{\"error\":\"TTS not initialized\"}";
        }
        try {
            File outFile = new File(context.getCacheDir(), "tts_" + System.currentTimeMillis() + ".wav");
            Bundle params = new Bundle();
            params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f);

            final CountDownLatch latch = new CountDownLatch(1);
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) {}
                @Override public void onDone(String id) { latch.countDown(); }
                @Override public void onError(String id) { latch.countDown(); }
            });

            int result = tts.synthesizeToFile(text, params, outFile, "oc-file-" + System.currentTimeMillis());
            if (result == TextToSpeech.SUCCESS) {
                latch.await(30, TimeUnit.SECONDS);
                return "{\"ok\":true,\"file\":\"" + outFile.getAbsolutePath() + "\",\"size\":" + outFile.length() + "}";
            }
            return "{\"error\":\"synthesize failed\"}";
        } catch (Exception e) {
            return "{\"error\":\"" + e.getMessage() + "\"}";
        }
    }

    public static String listVoices() {
        if (!initialized || tts == null) return "{\"error\":\"TTS not initialized\"}";
        try {
            Set<Voice> voices = tts.getVoices();
            StringBuilder sb = new StringBuilder("[");
            boolean first = true;
            if (voices != null) {
                for (Voice v : voices) {
                    if (!v.getLocale().getLanguage().startsWith("en")) continue;
                    if (!first) sb.append(",");
                    first = false;
                    sb.append("{\"name\":\"").append(v.getName())
                      .append("\",\"locale\":\"").append(v.getLocale())
                      .append("\",\"quality\":").append(v.getQuality())
                      .append(",\"network\":").append(v.isNetworkConnectionRequired())
                      .append(",\"latency\":").append(v.getLatency())
                      .append(",\"features\":").append(v.getFeatures() != null ?
                          "\"" + v.getFeatures().toString() + "\"" : "\"\"")
                      .append("}");
                }
            }
            sb.append("]");
            return "{\"voices\":" + sb.toString() + ",\"active\":\"" + activeVoice + "\"}";
        } catch (Exception e) {
            return "{\"error\":\"" + e.getMessage() + "\"}";
        }
    }

    public static String setVoice(String voiceName) {
        if (!initialized || tts == null) return "{\"error\":\"TTS not initialized\"}";
        try {
            Set<Voice> voices = tts.getVoices();
            if (voices != null) {
                for (Voice v : voices) {
                    if (v.getName().equalsIgnoreCase(voiceName)) {
                        tts.setVoice(v);
                        activeVoice = v.getName();
                        return "{\"ok\":true,\"voice\":\"" + activeVoice + "\"}";
                    }
                }
            }
            return "{\"error\":\"voice not found: " + voiceName + "\"}";
        } catch (Exception e) {
            return "{\"error\":\"" + e.getMessage() + "\"}";
        }
    }

    public static String setLanguage(String lang) {
        if (!initialized || tts == null) return "{\"error\":\"TTS not initialized\"}";
        try {
            Locale locale = new Locale(lang);
            int result = tts.setLanguage(locale);
            activeLanguage = lang;
            return "{\"ok\":" + (result >= 0) + ",\"language\":\"" + lang + "\"}";
        } catch (Exception e) {
            return "{\"error\":\"" + e.getMessage() + "\"}";
        }
    }

    public static String setRate(float rate) {
        if (!initialized || tts == null) return "{\"error\":\"TTS not initialized\"}";
        tts.setSpeechRate(rate);
        return "{\"ok\":true,\"rate\":" + rate + "}";
    }

    public static String setPitch(float pitch) {
        if (!initialized || tts == null) return "{\"error\":\"TTS not initialized\"}";
        tts.setPitch(pitch);
        return "{\"ok\":true,\"pitch\":" + pitch + "}";
    }

    public static String stop() {
        if (tts != null) { tts.stop(); return "{\"ok\":true}"; }
        return "{\"error\":\"TTS not initialized\"}";
    }

    public static void shutdown() {
        if (tts != null) { tts.stop(); tts.shutdown(); tts = null; initialized = false; }
    }

    public static boolean isInitialized() { return initialized; }
    public static String getActiveVoice() { return activeVoice; }
}
