package com.openclaw.hands;

import android.app.Activity;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    private static final int REQUEST_MEDIA_PROJECTION = 1001;
    private static final int REQUEST_OVERLAY_PERMISSION = 1002;

    private TextView statusText, urlText, streamStatusText, accessibilityStatus;
    private Button toggleServerBtn, toggleStreamBtn, accessibilityBtn;
    private boolean serverRunning = false;
    private boolean streamRunning = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusText = (TextView) findViewById(R.id.statusText);
        urlText = (TextView) findViewById(R.id.urlText);
        streamStatusText = (TextView) findViewById(R.id.streamStatusText);
        accessibilityStatus = (TextView) findViewById(R.id.accessibilityStatus);
        toggleServerBtn = (Button) findViewById(R.id.toggleServerBtn);
        toggleStreamBtn = (Button) findViewById(R.id.toggleStreamBtn);
        accessibilityBtn = (Button) findViewById(R.id.accessibilityBtn);

        toggleServerBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { toggleServer(); }
        });
        toggleStreamBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { toggleStream(); }
        });
        accessibilityBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { openAccessibilitySettings(); }
        });

        updateUI();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateUI();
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

    private void updateUI() {
        serverRunning = ControlService.isRunning;
        streamRunning = ScreenStreamService.isRunning;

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
    }
}
