package com.openclaw.hands;

import android.util.Log;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public class VADEngine {

    private static final String TAG = "OpenClaw-VAD";

    // Audio parameters
    public static final int SAMPLE_RATE = 16000;
    public static final int FRAME_DURATION_MS = 20;
    public static final int FRAME_SIZE = SAMPLE_RATE / 1000 * FRAME_DURATION_MS * 2; // 640 bytes

    // VAD parameters
    private static final double NOISE_FLOOR_INIT = 500.0;
    private static final double SIGNAL_THRESHOLD_MULTIPLIER = 3.0;
    private static final int MIN_SPEECH_FRAMES = 5;      // 100ms minimum speech
    private static final int SILENCE_GAP_FRAMES = 25;     // 500ms silence = end of speech
    private static final int MAX_SPEECH_FRAMES = 750;     // 15s max speech
    private static final int NOISE_ADAPTATION_RATE = 50;  // frames to adapt noise floor

    // State
    private double noiseFloor = NOISE_FLOOR_INIT;
    private double signalThreshold = NOISE_FLOOR_INIT * SIGNAL_THRESHOLD_MULTIPLIER;
    private int consecutiveSpeechFrames = 0;
    private int consecutiveSilenceFrames = 0;
    private int totalSpeechFrames = 0;
    private int adaptationFrames = 0;

    // Energy history for smooth detection
    private final double[] energyHistory = new double[10];
    private int energyHistoryIdx = 0;

    // Callback
    private VADCallback callback;
    private final AtomicBoolean inSpeech = new AtomicBoolean(false);
    private final AtomicBoolean speaking = new AtomicBoolean(false);

    public interface VADCallback {
        void onSpeechStart();
        void onSpeechData(byte[] audioData);
        void onSpeechEnd(byte[] fullUtterance);
        void onNoiseLevel(double energy, double threshold);
    }

    public VADEngine(VADCallback callback) {
        this.callback = callback;
    }

    public void feedAudio(byte[] frame) {
        if (frame == null || frame.length < FRAME_SIZE) return;

        double energy = calculateRMSEnergy(frame);

        // Update energy history
        energyHistory[energyHistoryIdx % energyHistory.length] = energy;
        energyHistoryIdx++;

        // Smooth energy (average of recent frames)
        double smoothEnergy = getSmoothEnergy();

        // Adaptive noise floor - only update during silence
        if (!inSpeech.get() && adaptationFrames < NOISE_ADAPTATION_RATE) {
            noiseFloor = noiseFloor * 0.95 + smoothEnergy * 0.05;
            signalThreshold = noiseFloor * SIGNAL_THRESHOLD_MULTIPLIER;
            adaptationFrames++;
        }

        // Detect speech
        boolean isSpeechFrame = smoothEnergy > signalThreshold;

        if (isSpeechFrame) {
            consecutiveSpeechFrames++;
            consecutiveSilenceFrames = 0;

            if (!inSpeech.get() && consecutiveSpeechFrames >= 2) {
                // Speech started - need 2 consecutive frames (~40ms) to confirm
                inSpeech.set(true);
                totalSpeechFrames = 0;
                Log.d(TAG, "Speech started (energy=" + (int)smoothEnergy +
                        " threshold=" + (int)signalThreshold + ")");
                if (callback != null) callback.onSpeechStart();
            }

            if (inSpeech.get()) {
                totalSpeechFrames++;
                if (callback != null) callback.onSpeechData(frame);

                // Max speech duration check
                if (totalSpeechFrames >= MAX_SPEECH_FRAMES) {
                    endSpeech();
                }
            }
        } else {
            consecutiveSilenceFrames++;
            consecutiveSpeechFrames = 0;

            if (inSpeech.get()) {
                // Still in speech, accumulate silence
                if (callback != null) callback.onSpeechData(frame);

                if (consecutiveSilenceFrames >= SILENCE_GAP_FRAMES) {
                    // Silence gap exceeded - speech ended
                    if (totalSpeechFrames >= MIN_SPEECH_FRAMES) {
                        endSpeech();
                    } else {
                        // Too short, treat as noise
                        inSpeech.set(false);
                        totalSpeechFrames = 0;
                        Log.d(TAG, "Speech too short, ignoring (" + totalSpeechFrames + " frames)");
                    }
                }
            }

            // Adapt noise floor during silence
            if (!inSpeech.get() && adaptationFrames >= NOISE_ADAPTATION_RATE) {
                noiseFloor = noiseFloor * 0.998 + smoothEnergy * 0.002;
                signalThreshold = noiseFloor * SIGNAL_THRESHOLD_MULTIPLIER;
            }
        }

        // Report noise level periodically
        if (callback != null && !inSpeech.get()) {
            callback.onNoiseLevel(smoothEnergy, signalThreshold);
        }
    }

    public void markUserSpeaking() {
        // Called by barge-in detector when TTS audio feedback detected
        if (inSpeech.get()) return; // Already in speech
        inSpeech.set(true);
        totalSpeechFrames = 0;
        consecutiveSpeechFrames = 2;
        Log.d(TAG, "Barge-in detected - user speaking");
        if (callback != null) callback.onSpeechStart();
    }

    private void endSpeech() {
        inSpeech.set(false);
        Log.d(TAG, "Speech ended (" + totalSpeechFrames + " frames, " +
                (totalSpeechFrames * FRAME_DURATION_MS) + "ms)");
        if (callback != null) callback.onSpeechEnd(null);
        totalSpeechFrames = 0;
        consecutiveSilenceFrames = 0;
    }

    public boolean isInSpeech() {
        return inSpeech.get();
    }

    public void reset() {
        inSpeech.set(false);
        consecutiveSpeechFrames = 0;
        consecutiveSilenceFrames = 0;
        totalSpeechFrames = 0;
    }

    private double calculateRMSEnergy(byte[] frame) {
        long sumSquares = 0;
        int numSamples = frame.length / 2;
        for (int i = 0; i < frame.length - 1; i += 2) {
            short sample = (short) ((frame[i + 1] << 8) | (frame[i] & 0xFF));
            sumSquares += (long) sample * sample;
        }
        return Math.sqrt((double) sumSquares / numSamples);
    }

    private double getSmoothEnergy() {
        double sum = 0;
        int count = Math.min(energyHistory.length, energyHistoryIdx);
        if (count == 0) return 0;
        for (int i = 0; i < count; i++) {
            sum += energyHistory[i];
        }
        return sum / count;
    }
}
