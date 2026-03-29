package com.openclaw.hands;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

public class ScreenStreamService extends Service {

    private static final String TAG = "OpenClaw-Stream";
    public static volatile boolean isRunning = false;
    private MediaProjection mediaProjection;

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    "openclaw-stream", "Screen Stream",
                    NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        int resultCode = intent.getIntExtra("resultCode", 0);
        Intent data = intent.getParcelableExtra("data");

        if (data == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        Intent notifIntent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, notifIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification notification;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            notification = new Notification.Builder(this, "openclaw-stream")
                    .setContentTitle("OpenClaw Stream")
                    .setContentText("Screen streaming active")
                    .setSmallIcon(android.R.drawable.ic_menu_camera)
                    .setContentIntent(pi)
                    .build();
        } else {
            notification = new Notification.Builder(this)
                    .setContentTitle("OpenClaw Stream")
                    .setContentText("Screen streaming active")
                    .setSmallIcon(android.R.drawable.ic_menu_camera)
                    .setContentIntent(pi)
                    .build();
        }
        startForeground(2, notification);

        MediaProjectionManager mpm = (MediaProjectionManager)
                getSystemService(Context.MEDIA_PROJECTION_SERVICE);
        mediaProjection = mpm.getMediaProjection(resultCode, data);

        ScreenCapture.setMediaProjection(mediaProjection);
        ScreenCapture.init(this);
        isRunning = true;

        Log.i(TAG, "Screen streaming started");
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        ScreenCapture.stopStream();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
