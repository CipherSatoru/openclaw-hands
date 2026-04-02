package com.openclaw.hands;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class LiveConversationService extends Service {

    private static final String TAG = "Jarvis-Live";

    public static final String PREFS_NAME = "openclaw_live";
    public static final String PREF_API_KEY = "nvidia_api_key";

    public static final int STATE_IDLE = 0;
    public static final int STATE_LISTENING = 1;
    public static final int STATE_THINKING = 2;
    public static final int STATE_SPEAKING = 3;

    public static volatile boolean isRunning = false;
    public static volatile int currentState = STATE_IDLE;
    public static volatile String lastTranscript = "";
    public static volatile String lastResponse = "";

    private final AtomicBoolean active = new AtomicBoolean(false);
    private volatile boolean initialized = false;
    private SpeechRecognizer speechRecognizer;
    private NvidiaLLMClient llmClient;
    private TextToSpeech androidTts;
    private PowerManager.WakeLock wakeLock;
    private Handler mainHandler;
    private ExecutorService executor;
    private volatile boolean ttsReady = false;
    private String apiKey;
    private AudioManager audioManager;

    // Continuous recognizer management
    private volatile boolean recognizerReady = false;
    private volatile boolean userIsSpeaking = false;
    private volatile long lastSpeechTime = 0;
    private volatile boolean isAiSpeaking = false;
    private Runnable restartRecognizerRunnable;

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        mainHandler = new Handler(Looper.getMainLooper());
        executor = Executors.newCachedThreadPool();
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (isRunning) {
            Log.w(TAG, "Already running");
            return START_STICKY;
        }

        try {
            SharedPreferences prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
            apiKey = prefs.getString(PREF_API_KEY, "");

            if (apiKey.isEmpty()) {
                Log.e(TAG, "No API key configured");
                showErrorNotification("No API key - configure in app");
                stopSelf();
                return START_NOT_STICKY;
            }

            startForeground(2, buildNotification("Starting Jarvis..."));
            acquireWakeLock();

            isRunning = true;
            active.set(true);

            // Initialize on background thread (SSH reads take time)
            executor.submit(() -> {
                try {
                    llmClient = new NvidiaLLMClient(apiKey);

                    initTTS();

                    // Wait for TTS
                    int ttw = 0;
                    while (!ttsReady && ttw < 50) {
                        Thread.sleep(100);
                        ttw++;
                    }

                    initialized = true;
                    mainHandler.post(this::startContinuousListening);

                    Log.i(TAG, "Jarvis Live initialized");
                    updateNotification("Jarvis is ready");
                } catch (Exception e) {
                    Log.e(TAG, "Init failed", e);
                    showErrorNotification("Init error: " + e.getMessage());
                    stopSelfSafely();
                }
            });
        } catch (Exception e) {
            Log.e(TAG, "Start failed", e);
            showErrorNotification("Start error: " + e.getMessage());
            stopSelfSafely();
        }

        return START_STICKY;
    }

    private void startContinuousListening() {
        if (!active.get() || !initialized) return;

        try {
            // Destroy old recognizer if exists
            if (speechRecognizer != null) {
                try { speechRecognizer.destroy(); } catch (Exception ignored) {}
                speechRecognizer = null;
            }

            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            if (speechRecognizer == null) {
                Log.e(TAG, "SpeechRecognizer not available on this device");
                showErrorNotification("Speech recognition not available");
                stopSelfSafely();
                return;
            }

            speechRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override
                public void onReadyForSpeech(Bundle params) {
                    recognizerReady = true;
                    userIsSpeaking = false;
                }

                @Override
                public void onBeginningOfSpeech() {
                    userIsSpeaking = true;
                    lastSpeechTime = System.currentTimeMillis();

                    // BARGE-IN: If AI is talking, stop it immediately
                    if (isAiSpeaking) {
                        Log.d(TAG, "Barge-in detected - stopping TTS");
                        mainHandler.post(() -> {
                            if (androidTts != null) {
                                androidTts.stop();
                            }
                            isAiSpeaking = false;
            currentState = STATE_LISTENING;
            updateNotification("Listening for 'Jarvis'...");
                        });
                    }
                }

                @Override
                public void onRmsChanged(float rmsdB) {}

                @Override
                public void onBufferReceived(byte[] buffer) {}

                @Override
                public void onEndOfSpeech() {
                    userIsSpeaking = false;
                }

                @Override
                public void onError(int error) {
                    recognizerReady = false;
                    userIsSpeaking = false;

                    if (!active.get()) return;

                    // For timeout/no-match: just silently restart (no earcon if we're quick)
                    // These are normal - user paused, or no speech detected
                    if (error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                        error == SpeechRecognizer.ERROR_NO_MATCH ||
                        error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                        // Silently restart after brief delay
                        scheduleRestart(200);
                        return;
                    }

                    // For other errors, log and restart
                    Log.w(TAG, "SpeechRecognizer error: " + error);
                    scheduleRestart(500);
                }

                @Override
                public void onResults(Bundle results) {
                    recognizerReady = false;
                    userIsSpeaking = false;

                    if (!active.get()) return;

                    try {
                        ArrayList<String> matches =
                                results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                        if (matches != null && !matches.isEmpty()) {
                            String transcript = matches.get(0).trim();
                            if (!transcript.isEmpty() && transcript.length() > 1) {
                                lastTranscript = transcript;
                                Log.i(TAG, "Heard: " + transcript);
                                processTranscript(transcript);
                            }
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "Error processing results", e);
                    }

                    // Restart listening immediately (this is the key - no stop/start cycle)
                    scheduleRestart(100);
                }

                @Override
                public void onPartialResults(Bundle partialResults) {}

                @Override
                public void onEvent(int eventType, Bundle params) {}
            });

            // Start listening - this is the ONLY time we call startListening
            // We never call stopListening() - just let it run and restart when it returns
            Intent recogIntent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            recogIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            recogIntent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US");
            recogIntent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false);
            recogIntent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
            recogIntent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000);
            recogIntent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2000);
            recogIntent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 500);

            speechRecognizer.startListening(recogIntent);
            currentState = STATE_LISTENING;
            updateNotification("Listening...");

        } catch (Exception e) {
            Log.e(TAG, "Failed to start listening", e);
            scheduleRestart(1000);
        }
    }

    private void scheduleRestart(long delayMs) {
        if (!active.get()) return;
        mainHandler.postDelayed(() -> {
            if (active.get()) {
                startContinuousListening();
            }
        }, delayMs);
    }

    private void processTranscript(String transcript) {
        if (!active.get() || !initialized) return;

        // WAKE WORD: Only respond when "Jarvis" is said
        String lower = transcript.toLowerCase(Locale.US);
        if (!lower.contains("jarvis")) {
            // Background noise or other speech - ignore
            Log.d(TAG, "Ignored (no wake word): " + transcript);
            currentState = STATE_LISTENING;
            updateNotification("Listening...");
            return;
        }

        // Strip wake word from the command
        String command = transcript.replaceAll("(?i)\\bjarvis\\b[,\\s]*", "").trim();
        if (command.isEmpty()) {
            // Just said "Jarvis" with nothing else - acknowledge
            speak("Yes Sir?");
            return;
        }

        Log.i(TAG, "Wake word detected. Command: " + command);
        currentState = STATE_THINKING;
        updateNotification("Thinking: " + truncate(command, 40));

        executor.submit(() -> {
            try {
                String response = llmClient.generateResponse(command);

                // Extract and execute tools
                List<String> tools = NvidiaLLMClient.extractTools(response);
                String cleanResponse = NvidiaLLMClient.stripTools(response);

                lastResponse = cleanResponse;

                for (String tool : tools) {
                    try {
                        String result = executeTool(tool);
                        Log.d(TAG, "Tool [" + tool + "] -> " + result);
                    } catch (Exception e) {
                        Log.w(TAG, "Tool failed: " + tool, e);
                    }
                }

                // Log interaction
                llmClient.logInteraction(command, cleanResponse);

                if (!cleanResponse.isEmpty() && active.get()) {
                    mainHandler.post(() -> speak(cleanResponse));
                } else if (active.get()) {
                    currentState = STATE_LISTENING;
                    updateNotification("Listening...");
                }
            } catch (Exception e) {
                Log.e(TAG, "LLM error", e);
                if (active.get()) {
                    mainHandler.post(() -> speak("Forgive me Sir, I seem to have lost my train of thought."));
                }
            }
        });
    }

    private void speak(String text) {
        if (!ttsReady || androidTts == null || !active.get()) return;

        isAiSpeaking = true;
        currentState = STATE_SPEAKING;
        updateNotification("Speaking...");

        try {
            androidTts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String id) {}
                @Override public void onDone(String id) {
                    isAiSpeaking = false;
                    if (active.get()) {
                        currentState = STATE_LISTENING;
                        updateNotification("Listening...");
                    }
                }
                @Override public void onError(String id) {
                    isAiSpeaking = false;
                    if (active.get()) {
                        currentState = STATE_LISTENING;
                        updateNotification("Listening...");
                    }
                }
            });

            androidTts.speak(text, TextToSpeech.QUEUE_FLUSH, null,
                    "jarvis-" + System.currentTimeMillis());
        } catch (Exception e) {
            Log.e(TAG, "TTS error", e);
            isAiSpeaking = false;
            currentState = STATE_LISTENING;
        }
    }

    private void initTTS() {
        try {
            androidTts = new TextToSpeech(getApplicationContext(), status -> {
                if (status == TextToSpeech.SUCCESS) {
                    try {
                        androidTts.setLanguage(Locale.US);

                        // Try to find a male English voice
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                            java.util.Set<android.speech.tts.Voice> voices = androidTts.getVoices();
                            if (voices != null) {
                                for (android.speech.tts.Voice voice : voices) {
                                    String name = voice.getName().toLowerCase();
                                    if (name.contains("en-us") && name.contains("male")) {
                                        androidTts.setVoice(voice);
                                        Log.i(TAG, "Using male voice: " + voice.getName());
                                        break;
                                    }
                                }
                            }
                        }

                        // Low pitch = more natural male voice
                        androidTts.setPitch(0.75f);
                        // Slightly slower = more natural, less robotic
                        androidTts.setSpeechRate(1.0f);
                        ttsReady = true;
                        Log.i(TAG, "TTS ready (male voice, pitch 0.75)");
                    } catch (Exception e) {
                        Log.e(TAG, "TTS config error", e);
                        ttsReady = true;
                    }
                } else {
                    Log.e(TAG, "TTS init failed: " + status);
                }
            }, "com.google.android.tts");
        } catch (Exception e) {
            Log.e(TAG, "TTS creation error", e);
        }
    }

    private String executeTool(String toolCall) {
        try {
            if (toolCall.equals("screenshot")) {
                byte[] png = ScreenCapture.takeScreenshot();
                return png != null ? "Screenshot taken" : "No screen capture";
            }
            if (toolCall.equals("read_screen")) {
                if (OpenClawAccessibilityService.instance != null)
                    return OpenClawAccessibilityService.instance.getAllText();
                return "Accessibility not enabled";
            }
            if (toolCall.equals("back")) {
                if (OpenClawAccessibilityService.instance != null) {
                    OpenClawAccessibilityService.instance.performKey(4);
                    return "Pressed back";
                }
                return "Accessibility not enabled";
            }
            if (toolCall.equals("home")) {
                if (OpenClawAccessibilityService.instance != null) {
                    OpenClawAccessibilityService.instance.performKey(3);
                    return "Home";
                }
                return "Accessibility not enabled";
            }
            if (toolCall.equals("recents")) {
                if (OpenClawAccessibilityService.instance != null) {
                    OpenClawAccessibilityService.instance.performKey(187);
                    return "Recents";
                }
                return "Accessibility not enabled";
            }
            if (toolCall.equals("notifications")) {
                if (OpenClawAccessibilityService.instance != null) {
                    OpenClawAccessibilityService.instance.performGlobalAction(
                            OpenClawAccessibilityService.GLOBAL_ACTION_NOTIFICATIONS);
                    return "Notifications";
                }
                return "Accessibility not enabled";
            }
            if (toolCall.equals("scroll_down")) {
                if (OpenClawAccessibilityService.instance != null) {
                    OpenClawAccessibilityService.instance.performSwipe(540, 1500, 540, 500, 500);
                    return "Scrolled down";
                }
                return "Accessibility not enabled";
            }
            if (toolCall.equals("scroll_up")) {
                if (OpenClawAccessibilityService.instance != null) {
                    OpenClawAccessibilityService.instance.performSwipe(540, 500, 540, 1500, 500);
                    return "Scrolled up";
                }
                return "Accessibility not enabled";
            }
            if (toolCall.equals("list_apps")) {
                android.content.Intent mainIntent = new android.content.Intent(
                        android.content.Intent.ACTION_MAIN, null);
                mainIntent.addCategory(android.content.Intent.CATEGORY_LAUNCHER);
                java.util.List<?> apps = getPackageManager().queryIntentActivities(mainIntent, 0);
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < Math.min(apps.size(), 15); i++) {
                    android.content.pm.ResolveInfo info = (android.content.pm.ResolveInfo) apps.get(i);
                    if (i > 0) sb.append(", ");
                    sb.append(info.loadLabel(getPackageManager()));
                }
                return sb.toString();
            }
            if (toolCall.startsWith("tap(") && toolCall.endsWith(")")) {
                String[] c = toolCall.substring(4, toolCall.length() - 1).split(",");
                int x = Integer.parseInt(c[0].trim()), y = Integer.parseInt(c[1].trim());
                if (OpenClawAccessibilityService.instance != null) {
                    OpenClawAccessibilityService.instance.performTap(x, y);
                    return "Tapped (" + x + "," + y + ")";
                }
            }
            if (toolCall.startsWith("type(") && toolCall.endsWith(")")) {
                String text = toolCall.substring(5, toolCall.length() - 1);
                if (OpenClawAccessibilityService.instance != null) {
                    OpenClawAccessibilityService.instance.performTypeText(text);
                    return "Typed: " + text;
                }
            }
            if (toolCall.startsWith("click(") && toolCall.endsWith(")")) {
                String text = toolCall.substring(6, toolCall.length() - 1);
                if (OpenClawAccessibilityService.instance != null) {
                    return OpenClawAccessibilityService.instance.clickByText(text)
                            ? "Clicked: " + text : "Not found: " + text;
                }
            }
            if (toolCall.startsWith("open_app(") && toolCall.endsWith(")")) {
                String pkg = toolCall.substring(9, toolCall.length() - 1);
                android.content.Intent launch = getPackageManager().getLaunchIntentForPackage(pkg);
                if (launch != null) {
                    launch.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(launch);
                    return "Opened: " + pkg;
                }
                return "Not found: " + pkg;
            }
            if (toolCall.startsWith("shell(") && toolCall.endsWith(")")) {
                String cmd = toolCall.substring(6, toolCall.length() - 1);
                java.lang.Process p = Runtime.getRuntime().exec(new String[]{"sh", "-c", cmd});
                java.io.BufferedReader br = new java.io.BufferedReader(
                        new java.io.InputStreamReader(p.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = br.readLine()) != null) sb.append(line).append("\n");
                p.waitFor();
                return sb.toString().trim();
            }
        } catch (Exception e) {
            Log.e(TAG, "Tool error: " + toolCall, e);
            return "Tool error: " + e.getMessage();
        }
        return "Unknown: " + toolCall;
    }

    private void acquireWakeLock() {
        try {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "openclaw:jarvis-live");
            wakeLock.acquire(3600000);
        } catch (Exception e) {
            Log.e(TAG, "WakeLock error", e);
        }
    }

    private void updateNotification(String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.notify(2, buildNotification(text));
        } catch (Exception ignored) {}
    }

    private void showErrorNotification(String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.notify(3, buildNotification("Error: " + text));
        } catch (Exception ignored) {}
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel("openclaw-live",
                    "Jarvis Live", NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(ch);
        }
    }

    private Notification buildNotification(String text) {
        Intent intent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder = new Notification.Builder(this, "openclaw-live");
        } else {
            builder = new Notification.Builder(this);
        }
        return builder.setContentTitle("Jarvis")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    private String truncate(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max) + "...";
    }

    private void stopSelfSafely() {
        mainHandler.post(() -> {
            isRunning = false;
            active.set(false);
            stopSelf();
        });
    }

    @Override
    public void onDestroy() {
        active.set(false);
        isRunning = false;
        currentState = STATE_IDLE;
        isAiSpeaking = false;

        // Save session to OpenClaw
        if (llmClient != null) {
            try {
                llmClient.saveSessionToOpenClaw(LiveConversationService.this);
            } catch (Exception e) {
                Log.e(TAG, "Failed to save session", e);
            }
        }

        mainHandler.removeCallbacksAndMessages(null);

        if (speechRecognizer != null) {
            try { speechRecognizer.destroy(); } catch (Exception ignored) {}
            speechRecognizer = null;
        }
        if (androidTts != null) {
            try { androidTts.stop(); androidTts.shutdown(); } catch (Exception ignored) {}
            androidTts = null;
        }
        if (executor != null) executor.shutdownNow();
        if (wakeLock != null && wakeLock.isHeld()) {
            try { wakeLock.release(); } catch (Exception ignored) {}
        }

        Log.i(TAG, "Jarvis Live stopped");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
