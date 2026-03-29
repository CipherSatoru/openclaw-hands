package com.openclaw.hands;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.util.Log;

import java.io.IOException;
import java.io.OutputStream;
import java.net.Socket;
import java.util.concurrent.atomic.AtomicBoolean;

public class MicStreamer {

    private static final String TAG = "OpenClaw-Mic";
    private static final int SAMPLE_RATE = 16000;
    private static final int CHANNEL = AudioFormat.CHANNEL_IN_MONO;
    private static final int ENCODING = AudioFormat.ENCODING_PCM_16BIT;

    private static AudioRecord audioRecord;
    private static volatile boolean streaming = false;
    private static Thread streamThread;

    public static boolean isStreaming() {
        return streaming;
    }

    public static void streamToWebSocket(Socket client, OutputStream output,
                                          java.io.BufferedReader reader) {
        streaming = true;
        int bufferSize = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL, ENCODING);

        try {
            audioRecord = new AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE, CHANNEL, ENCODING, bufferSize * 2);
            audioRecord.startRecording();

            // Send WAV header first
            byte[] header = createWavHeader(bufferSize);
            sendWsBinary(output, header);

            byte[] buffer = new byte[bufferSize];
            while (streaming && !client.isClosed()) {
                int read = audioRecord.read(buffer, 0, buffer.length);
                if (read > 0) {
                    sendWsBinary(output, java.util.Arrays.copyOf(buffer, read));
                }
                // Check for client disconnect
                if (reader.ready()) {
                    int b = reader.read();
                    if (b == -1) break;
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Mic stream error", e);
        } finally {
            stopStreaming();
            try { client.close(); } catch (IOException ignored) {}
            Log.i(TAG, "Mic stream ended");
        }
    }

    private static void sendWsBinary(OutputStream output, byte[] data) throws IOException {
        int len = data.length;
        byte[] frame;
        if (len <= 125) {
            frame = new byte[2 + len];
            frame[0] = (byte) 0x82;
            frame[1] = (byte) len;
            System.arraycopy(data, 0, frame, 2, len);
        } else if (len <= 65535) {
            frame = new byte[4 + len];
            frame[0] = (byte) 0x82;
            frame[1] = (byte) 126;
            frame[2] = (byte) ((len >> 8) & 0xFF);
            frame[3] = (byte) (len & 0xFF);
            System.arraycopy(data, 0, frame, 4, len);
        } else {
            frame = new byte[10 + len];
            frame[0] = (byte) 0x82;
            frame[1] = (byte) 127;
            for (int i = 0; i < 8; i++) {
                frame[9 - i] = (byte) ((len >> (8 * i)) & 0xFF);
            }
            System.arraycopy(data, 0, frame, 10, len);
        }
        output.write(frame);
        output.flush();
    }

    private static byte[] createWavHeader(int bufferSize) {
        // Minimal WAV header for raw PCM stream info
        byte[] header = new byte[44];
        int totalDataLen = -1; // unknown length for streaming

        header[0] = 'R'; header[1] = 'I'; header[2] = 'F'; header[3] = 'F';
        header[8] = 'W'; header[9] = 'A'; header[10] = 'V'; header[11] = 'E';
        header[12] = 'f'; header[13] = 'm'; header[14] = 't'; header[15] = ' ';

        // Sub-chunk size (16 for PCM)
        header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0;
        // Audio format (1 = PCM)
        header[20] = 1; header[21] = 0;
        // Num channels (1 = mono)
        header[22] = 1; header[23] = 0;
        // Sample rate
        header[24] = (byte) (SAMPLE_RATE & 0xFF);
        header[25] = (byte) ((SAMPLE_RATE >> 8) & 0xFF);
        header[26] = (byte) ((SAMPLE_RATE >> 16) & 0xFF);
        header[27] = (byte) ((SAMPLE_RATE >> 24) & 0xFF);
        // Byte rate (sampleRate * numChannels * bitsPerSample/8)
        int byteRate = SAMPLE_RATE * 1 * 16 / 8;
        header[28] = (byte) (byteRate & 0xFF);
        header[29] = (byte) ((byteRate >> 8) & 0xFF);
        header[30] = (byte) ((byteRate >> 16) & 0xFF);
        header[31] = (byte) ((byteRate >> 24) & 0xFF);
        // Block align (numChannels * bitsPerSample/8)
        header[32] = 2; header[33] = 0;
        // Bits per sample
        header[34] = 16; header[35] = 0;
        // "data"
        header[36] = 'd'; header[37] = 'a'; header[38] = 't'; header[39] = 'a';

        return header;
    }

    public static void stopStreaming() {
        streaming = false;
        if (audioRecord != null) {
            try {
                audioRecord.stop();
                audioRecord.release();
            } catch (Exception ignored) {}
            audioRecord = null;
        }
    }
}
