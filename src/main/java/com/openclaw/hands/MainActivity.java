package com.openclaw.hands;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Timer;
import java.util.TimerTask;

public class MainActivity extends Activity {

    private static final int REQUEST_MEDIA_PROJECTION = 1001;
    private static final int REQUEST_RECORD_AUDIO = 1003;

    private TextView statusText, urlText, streamStatusText, accessibilityStatus;
    private TextView liveStatusText, liveTranscriptText, liveResponseText, apiKeyStatus;
    private Button toggleServerBtn, toggleStreamBtn, accessibilityBtn;
    private Button toggleLiveBtn, configApiKeyBtn;
    private CheckBox magpieTtsCheckbox;
    private boolean serverRunning = false;
    private boolean streamRunning = false;
    private boolean liveRunning = false;
    private Timer liveUpdateTimer;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusText = (TextView) findViewById(R.id.statusText);
        urlText = (TextView) findViewById(R.id.urlText);
        streamStatusText = (TextView) findViewById(R.id.streamStatusText);
        accessibilityStatus = (TextView) findViewById(R.id.accessibilityStatus);
        liveStatusText = (TextView) findViewById(R.id.liveStatusText);
        liveTranscriptText = (TextView) findViewById(R.id.liveTranscriptText);
        liveResponseText = (TextView) findViewById(R.id.liveResponseText);
        apiKeyStatus = (TextView) findViewById(R.id.apiKeyStatus);
        toggleServerBtn = (Button) findViewById(R.id.toggleServerBtn);
        toggleStreamBtn = (Button) findViewById(R.id.toggleStreamBtn);
        accessibilityBtn = (Button) findViewById(R.id.accessibilityBtn);
        toggleLiveBtn = (Button) findViewById(R.id.toggleLiveBtn);
        configApiKeyBtn = (Button) findViewById(R.id.configApiKeyBtn);
        magpieTtsCheckbox = (CheckBox) findViewById(R.id.magpieTtsCheckbox);

        toggleServerBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { toggleServer(); }
        });
        toggleStreamBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { toggleStream(); }
        });
        accessibilityBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openAccessibilitySettings(); }
        });
        toggleLiveBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { toggleLive(); }
        });
        configApiKeyBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showApiKeyDialog(); }
        });

        updateUI();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateUI();
        startLiveUpdateTimer();
    }

    @Override
    protected void onPause() {
        super.onPause();
        stopLiveUpdateTimer();
    }

    private void toggleServer() {
        if (serverRunning) {
            stopService(new Intent(this, ControlService.class));
            serverRunning = false;
        } else {
            Intent intent = new Intent(this, ControlService.class);
            startService(intent);
            serverRunning = true;
        }
        updateUI();
    }

    private void toggleStream() {
        if (streamRunning) {
            stopService(new Intent(this, ScreenStreamService.class));
            streamRunning = false;
            updateUI();
        } else {
            requestScreenCapture();
        }
    }

    private void toggleLive() {
        if (liveRunning) {
            stopService(new Intent(this, LiveConversationService.class));
            liveRunning = false;
            updateUI();
        } else {
            // Check API key
            SharedPreferences prefs = getSharedPreferences(LiveConversationService.PREFS_NAME, MODE_PRIVATE);
            String apiKey = prefs.getString(LiveConversationService.PREF_API_KEY, "");
            if (apiKey.isEmpty()) {
                showApiKeyDialog();
                Toast.makeText(this, "Please configure your NVIDIA API key first", Toast.LENGTH_LONG).show();
                return;
            }

            // Check microphone permission
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(
                        new String[]{Manifest.permission.RECORD_AUDIO},
                        REQUEST_RECORD_AUDIO);
                return;
            }

            startLiveService();
        }
    }

    private void startLiveService() {
        Intent intent = new Intent(this, LiveConversationService.class);
        intent.putExtra("use_magpie_tts", magpieTtsCheckbox.isChecked());
        startService(intent);
        liveRunning = true;
        updateUI();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_RECORD_AUDIO) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startLiveService();
            } else {
                Toast.makeText(this, "Microphone permission is required for Live AI",
                        Toast.LENGTH_LONG).show();
            }
        }
    }

    private void showApiKeyDialog() {
        final EditText input = new EditText(this);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setHint("nvapi-...");

        SharedPreferences prefs = getSharedPreferences(LiveConversationService.PREFS_NAME, MODE_PRIVATE);
        String existing = prefs.getString(LiveConversationService.PREF_API_KEY, "");
        if (!existing.isEmpty()) {
            input.setText(existing);
        }

        new AlertDialog.Builder(this)
                .setTitle("NVIDIA API Key")
                .setMessage("Enter your NVIDIA API key from build.nvidia.com")
                .setView(input)
                .setPositiveButton("Save", (dialog, which) -> {
                    String key = input.getText().toString().trim();
                    if (!key.isEmpty()) {
                        prefs.edit().putString(LiveConversationService.PREF_API_KEY, key).apply();
                        Toast.makeText(this, "API key saved", Toast.LENGTH_SHORT).show();
                        updateUI();
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void requestScreenCapture() {
        MediaProjectionManager mpm = (MediaProjectionManager)
                getSystemService(MEDIA_PROJECTION_SERVICE);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQUEST_MEDIA_PROJECTION);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_MEDIA_PROJECTION && resultCode == RESULT_OK) {
            Intent intent = new Intent(this, ScreenStreamService.class);
            intent.putExtra("resultCode", resultCode);
            intent.putExtra("data", data);
            startService(intent);
            streamRunning = true;
            updateUI();
        }
    }

    private void openAccessibilitySettings() {
        Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        startActivity(intent);
    }

    private boolean isAccessibilityEnabled() {
        AccessibilityManager am = (AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
        if (am == null) return false;
        String enabledServices = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return enabledServices != null && enabledServices.contains(getPackageName());
    }

    private void startLiveUpdateTimer() {
        stopLiveUpdateTimer();
        liveUpdateTimer = new Timer("live-ui-update", true);
        liveUpdateTimer.scheduleAtFixedRate(new TimerTask() {
            @Override
            public void run() {
                runOnUiThread(new Runnable() {
                    public void run() { updateLiveStatus(); }
                });
            }
        }, 500, 500);
    }

    private void stopLiveUpdateTimer() {
        if (liveUpdateTimer != null) {
            liveUpdateTimer.cancel();
            liveUpdateTimer = null;
        }
    }

    private void updateLiveStatus() {
        liveRunning = LiveConversationService.isRunning;

        if (liveRunning) {
            toggleLiveBtn.setText("Stop Live AI");
            toggleLiveBtn.setBackgroundColor(0xFFFF4444);

            switch (LiveConversationService.currentState) {
                case LiveConversationService.STATE_LISTENING:
                    liveStatusText.setText("Listening...");
                    liveStatusText.setTextColor(0xFF2196F3);
                    break;
                case LiveConversationService.STATE_THINKING:
                    liveStatusText.setText("Thinking...");
                    liveStatusText.setTextColor(0xFFFF8800);
                    break;
                case LiveConversationService.STATE_SPEAKING:
                    liveStatusText.setText("Speaking...");
                    liveStatusText.setTextColor(0xFF4CAF50);
                    break;
                default:
                    liveStatusText.setText("Active");
                    liveStatusText.setTextColor(0xFF4CAF50);
            }

            String transcript = LiveConversationService.lastTranscript;
            if (!transcript.isEmpty()) {
                liveTranscriptText.setText("You: " + truncate(transcript, 60));
            }

            String response = LiveConversationService.lastResponse;
            if (!response.isEmpty()) {
                liveResponseText.setText("AI: " + truncate(response, 60));
            }
        } else {
            toggleLiveBtn.setText("Start Live AI");
            toggleLiveBtn.setBackgroundColor(0xFF4CAF50);
            liveStatusText.setText("Tap to start talking with AI");
            liveStatusText.setTextColor(0xFF888888);
        }
    }

    private void updateUI() {
        serverRunning = ControlService.isRunning;
        streamRunning = ScreenStreamService.isRunning;
        liveRunning = LiveConversationService.isRunning;

        if (serverRunning) {
            statusText.setText("Server: Running");
            toggleServerBtn.setText("Stop Server");
            toggleStreamBtn.setEnabled(true);
            String ip = ControlService.getLocalIpAddress();
            urlText.setText("http://" + ip + ":19876");
        } else {
            statusText.setText("Server: Stopped");
            toggleServerBtn.setText("Start Server");
            toggleStreamBtn.setEnabled(false);
            urlText.setText("");
        }

        if (streamRunning) {
            streamStatusText.setText("Stream: Active");
            toggleStreamBtn.setText("Stop Stream");
        } else {
            streamStatusText.setText("Stream: Off");
            toggleStreamBtn.setText("Start Screen Stream");
        }

        if (isAccessibilityEnabled()) {
            accessibilityStatus.setText("Accessibility: Enabled");
            accessibilityStatus.setTextColor(0xFF00AA00);
        } else {
            accessibilityStatus.setText("Accessibility: Not Enabled");
            accessibilityStatus.setTextColor(0xFFFF0000);
        }

        // API key status
        SharedPreferences prefs = getSharedPreferences(LiveConversationService.PREFS_NAME, MODE_PRIVATE);
        String apiKey = prefs.getString(LiveConversationService.PREF_API_KEY, "");
        if (apiKey.isEmpty()) {
            apiKeyStatus.setText("No NVIDIA API key configured");
            apiKeyStatus.setTextColor(0xFFFF4444);
        } else {
            apiKeyStatus.setText("API key configured");
            apiKeyStatus.setTextColor(0xFF4CAF50);
        }

        updateLiveStatus();
    }

    private String truncate(String s, int max) {
        if (s.length() <= max) return s;
        return s.substring(0, max) + "...";
    }
}
