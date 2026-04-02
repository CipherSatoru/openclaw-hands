package com.openclaw.hands;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

public class NvidiaTTSClient {

    private static final String TAG = "OpenClaw-MagpieTTS";

    // NVIDIA NIM endpoint for Magpie TTS Flow
    private static final String TTS_HOST = "grpc.nvcf.nvidia.com";
    private static final int TTS_PORT = 443;
    private static final String TTS_FUNCTION_ID = "e40c50fc-40b4-4a6e-bf36-2d9f5d9b7c3a";

    private static final int SAMPLE_RATE = 22050;

    private final String apiKey;
    private GrpcClient grpcClient;

    public NvidiaTTSClient(String apiKey) {
        this.apiKey = apiKey;
    }

    public byte[] synthesize(String text) throws IOException {
        grpcClient = new GrpcClient(TTS_HOST, TTS_PORT, apiKey);
        grpcClient.connect();

        Map<String, String> headers = new HashMap<>();
        headers.put("function-id", TTS_FUNCTION_ID);
        headers.put("authorization", "Bearer " + apiKey);

        byte[] request = buildTTSRequest(text);
        byte[] response = grpcClient.unaryCall(
                "/nvidia.riva.tts.RivaSpeechSynthesis/Synthesize",
                headers, request);

        grpcClient.close();

        return parseAudioResponse(response);
    }

    public void synthesizeAndPlay(Context context, String text) throws IOException {
        byte[] audioData = synthesize(text);
        if (audioData != null && audioData.length > 0) {
            playAudio(context, audioData);
        }
    }

    private byte[] buildTTSRequest(String text) {
        ByteArrayOutputStream msg = new ByteArrayOutputStream();

        // SynthesizeSpeechRequest:
        // string text = 1
        ProtobufCodec.encodeStringField(msg, 1, text);

        // AudioConfig audio_config = 3
        ByteArrayOutputStream acfg = new ByteArrayOutputStream();
        ProtobufCodec.encodeInt32Field(acfg, 1, 1);          // encoding = LINEAR16
        ProtobufCodec.encodeInt32Field(acfg, 2, SAMPLE_RATE); // sample_rate_hertz
        ProtobufCodec.encodeFloatField(acfg, 4, 1.0f);       // volume
        byte[] acfgBytes = acfg.toByteArray();
        ProtobufCodec.encodeBytesField(msg, 3, acfgBytes);

        // string language_code = 6
        ProtobufCodec.encodeStringField(msg, 6, "en-US");

        return msg.toByteArray();
    }

    private byte[] parseAudioResponse(byte[] data) {
        try {
            Map<Integer, Object> msg = ProtobufCodec.decodeMessage(data, 0, data.length);

            // SynthesizeSpeechResponse: AudioContent audio = 1
            Object audioObj = msg.get(1);
            if (audioObj instanceof byte[]) {
                byte[] audioBytes = (byte[]) audioObj;
                // Parse AudioContent: bytes data = 1
                Map<Integer, Object> audioContent = ProtobufCodec.decodeMessage(
                        audioBytes, 0, audioBytes.length);
                return ProtobufCodec.getBytes(audioContent, 1);
            }

            // Fallback: if the response has raw audio at field 1
            return ProtobufCodec.getBytes(msg, 1);
        } catch (Exception e) {
            Log.e(TAG, "Failed to parse TTS response", e);
            return new byte[0];
        }
    }

    private void playAudio(Context context, byte[] pcmData) {
        try {
            int minBufSize = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT);

            AudioTrack track = new AudioTrack(
                    new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build(),
                    new AudioFormat.Builder()
                            .setSampleRate(SAMPLE_RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build(),
                    Math.max(minBufSize, pcmData.length),
                    AudioTrack.MODE_STREAM,
                    0);

            track.play();
            track.write(pcmData, 0, pcmData.length);

            // Wait for playback to finish
            long durationMs = (long) (pcmData.length / 2.0 / SAMPLE_RATE * 1000);
            Thread.sleep(durationMs + 100);

            track.stop();
            track.release();

            Log.i(TAG, "Played " + pcmData.length + " bytes (" + durationMs + "ms)");
        } catch (Exception e) {
            Log.e(TAG, "Audio playback error", e);
        }
    }

}
