package com.openclaw.hands;

import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.WindowManager;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.ByteBuffer;

public class ScreenCapture {

    private static final String TAG = "OpenClaw-Screen";
    private static MediaProjection mediaProjection;
    private static VirtualDisplay virtualDisplay;
    private static ImageReader imageReader;
    private static int screenWidth, screenHeight, screenDensity;
    private static volatile boolean streaming = false;

    public static void setMediaProjection(MediaProjection projection) {
        mediaProjection = projection;
    }

    public static void init(android.content.Context context) {
        WindowManager wm = (WindowManager) context.getSystemService(android.content.Context.WINDOW_SERVICE);
        DisplayMetrics metrics = new DisplayMetrics();
        wm.getDefaultDisplay().getRealMetrics(metrics);
        screenWidth = metrics.widthPixels;
        screenHeight = metrics.heightPixels;
        screenDensity = metrics.densityDpi;

        // Scale down for streaming performance
        if (screenWidth > 720) {
            int newHeight = (int) ((float) 720 / screenWidth * screenHeight);
            screenWidth = 720;
            screenHeight = newHeight;
        }

        imageReader = ImageReader.newInstance(screenWidth, screenHeight,
                PixelFormat.RGBA_8888, 2);

        if (mediaProjection != null) {
            virtualDisplay = mediaProjection.createVirtualDisplay(
                    "OpenClawStream",
                    screenWidth, screenHeight, screenDensity,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    imageReader.getSurface(), null, null);
            Log.i(TAG, "Virtual display created: " + screenWidth + "x" + screenHeight);
        }
    }

    public static byte[] takeScreenshot() {
        try {
            if (imageReader == null) return null;
            Image image = imageReader.acquireLatestImage();
            if (image == null) {
                // Try to capture a frame
                Thread.sleep(100);
                image = imageReader.acquireLatestImage();
            }
            if (image == null) return null;

            Image.Plane[] planes = image.getPlanes();
            ByteBuffer buffer = planes[0].getBuffer();
            int pixelStride = planes[0].getPixelStride();
            int rowStride = planes[0].getRowStride();
            int rowPadding = rowStride - pixelStride * screenWidth;

            Bitmap bitmap = Bitmap.createBitmap(
                    screenWidth + rowPadding / pixelStride,
                    screenHeight,
                    Bitmap.Config.ARGB_8888);
            bitmap.copyPixelsFromBuffer(buffer);

            // Crop to actual screen size
            Bitmap cropped = Bitmap.createBitmap(bitmap, 0, 0, screenWidth, screenHeight);
            if (cropped != bitmap) bitmap.recycle();

            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            cropped.compress(Bitmap.CompressFormat.JPEG, 70, baos);
            cropped.recycle();
            image.close();

            return baos.toByteArray();
        } catch (Exception e) {
            Log.e(TAG, "Screenshot error", e);
            return null;
        }
    }

    public static void streamToWebSocket(Socket client, OutputStream output,
                                          java.io.BufferedReader reader) throws IOException {
        streaming = true;
        byte[] frameHeader = new byte[10];

        try {
            while (streaming && !client.isClosed()) {
                byte[] jpeg = takeScreenshot();
                if (jpeg == null) {
                    Thread.sleep(50);
                    continue;
                }

                // Send as WebSocket binary frame
                int len = jpeg.length;
                byte[] frame;
                if (len <= 125) {
                    frame = new byte[2 + len];
                    frame[0] = (byte) 0x82; // binary frame, final
                    frame[1] = (byte) len;
                    System.arraycopy(jpeg, 0, frame, 2, len);
                } else if (len <= 65535) {
                    frame = new byte[4 + len];
                    frame[0] = (byte) 0x82;
                    frame[1] = (byte) 126;
                    frame[2] = (byte) ((len >> 8) & 0xFF);
                    frame[3] = (byte) (len & 0xFF);
                    System.arraycopy(jpeg, 0, frame, 4, len);
                } else {
                    frame = new byte[10 + len];
                    frame[0] = (byte) 0x82;
                    frame[1] = (byte) 127;
                    for (int i = 0; i < 8; i++) {
                        frame[9 - i] = (byte) ((len >> (8 * i)) & 0xFF);
                    }
                    System.arraycopy(jpeg, 0, frame, 10, len);
                }

                output.write(frame);
                output.flush();

                // ~15 FPS
                Thread.sleep(66);

                // Check for close frame
                if (reader.ready()) {
                    int b = reader.read();
                    if (b == -1) break;
                }
            }
        } catch (InterruptedException e) {
            Log.i(TAG, "Stream interrupted");
        } catch (IOException e) {
            Log.i(TAG, "Stream ended: " + e.getMessage());
        } finally {
            streaming = false;
            try { client.close(); } catch (IOException ignored) {}
            Log.i(TAG, "WebSocket stream ended");
        }
    }

    public static void stopStream() {
        streaming = false;
        if (virtualDisplay != null) {
            virtualDisplay.release();
            virtualDisplay = null;
        }
        if (imageReader != null) {
            imageReader.close();
            imageReader = null;
        }
        if (mediaProjection != null) {
            mediaProjection.stop();
            mediaProjection = null;
        }
    }

    public static boolean isStreaming() {
        return streaming;
    }
}
