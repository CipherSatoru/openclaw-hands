package com.openclaw.hands;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;

public class NvidiaASRClient {

    private static final String TAG = "OpenClaw-ASR";

    // NVIDIA NIM endpoint for Nemotron ASR Streaming
    private static final String ASR_HOST = "grpc.nvcf.nvidia.com";
    private static final int ASR_PORT = 443;
    private static final String ASR_FUNCTION_ID = "bb0837de-8c7b-481f-9ec8-ef5663e9c1fa";

    private static final int SAMPLE_RATE = 16000;

    private final String apiKey;
    private GrpcClient grpcClient;
    private GrpcClient.GrpcStream stream;
    private final AtomicBoolean streaming = new AtomicBoolean(false);
    private final BlockingQueue<String> transcriptQueue = new LinkedBlockingQueue<>();
    private Thread readerThread;

    public NvidiaASRClient(String apiKey) {
        this.apiKey = apiKey;
    }

    public void startStreaming() throws IOException {
        grpcClient = new GrpcClient(ASR_HOST, ASR_PORT, apiKey);
        grpcClient.connect();

        Map<String, String> headers = new HashMap<>();
        headers.put("function-id", ASR_FUNCTION_ID);
        headers.put("authorization", "Bearer " + apiKey);

        stream = grpcClient.openStream(
                "/nvidia.riva.asr.RivaSpeechRecognition/StreamingRecognize",
                headers);

        streaming.set(true);

        // Send recognition config
        stream.sendMessage(buildRecognitionConfig());

        // Start reader thread for transcriptions
        readerThread = new Thread(this::readLoop, "asr-reader");
        readerThread.setDaemon(true);
        readerThread.start();

        Log.i(TAG, "ASR streaming started");
    }

    public void sendAudioChunk(byte[] pcmData) throws IOException {
        if (!streaming.get() || stream == null) return;
        stream.sendMessage(buildStreamingRecognizeRequest(pcmData));
    }

    public String pollTranscript() {
        return transcriptQueue.poll();
    }

    public String takeTranscript() throws InterruptedException {
        return transcriptQueue.take();
    }

    public String takeTranscript(long timeoutMs) throws InterruptedException {
        return transcriptQueue.poll(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS);
    }

    public boolean hasTranscript() {
        return !transcriptQueue.isEmpty();
    }

    public void stopStreaming() {
        streaming.set(false);
        try {
            if (stream != null) stream.closeSend();
        } catch (IOException ignored) {}
        if (grpcClient != null) grpcClient.close();
        Log.i(TAG, "ASR streaming stopped");
    }

    private void readLoop() {
        try {
            while (streaming.get()) {
                byte[] response = stream.readMessage();
                if (response == null) break;
                parseTranscriptResponse(response);
            }
        } catch (IOException e) {
            if (streaming.get()) Log.e(TAG, "ASR read error", e);
        }
    }

    private void parseTranscriptResponse(byte[] data) {
        try {
            Map<Integer, Object> msg = ProtobufCodec.decodeMessage(data, 0, data.length);
            // StreamingRecognizeResponse: repeated StreamingRecognitionResult results = 2
            Object resultsObj = msg.get(2);
            if (resultsObj instanceof byte[]) {
                byte[] resultsBytes = (byte[]) resultsObj;
                int[] pos = {0};
                while (pos[0] < resultsBytes.length) {
                    int len = (int) ProtobufCodec.decodeVarint(resultsBytes, pos);
                    Map<Integer, Object> result = ProtobufCodec.decodeMessage(
                            resultsBytes, pos[0], len);
                    pos[0] += len;

                    // StreamingRecognitionResult: repeated SpeechRecognitionAlternative alternatives = 2
                    Object altObj = result.get(2);
                    if (altObj instanceof byte[]) {
                        byte[] altBytes = (byte[]) altObj;
                        int[] apos = {0};
                        while (apos[0] < altBytes.length) {
                            int alen = (int) ProtobufCodec.decodeVarint(altBytes, apos);
                            Map<Integer, Object> alt = ProtobufCodec.decodeMessage(
                                    altBytes, apos[0], alen);
                            apos[0] += alen;

                            String transcript = ProtobufCodec.getString(alt, 1);
                            if (!transcript.isEmpty()) {
                                boolean isFinal = ProtobufCodec.getBool(result, 4);
                                if (isFinal) {
                                    transcriptQueue.offer(transcript);
                                    Log.i(TAG, "Final transcript: " + transcript);
                                } else {
                                    Log.d(TAG, "Interim transcript: " + transcript);
                                }
                            }
                        }
                    }
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Failed to parse ASR response", e);
        }
    }

    private byte[] buildRecognitionConfig() {
        // StreamingRecognizeRequest with config
        ByteArrayOutputStream msg = new ByteArrayOutputStream();

        // Field 2: StreamingRecognitionConfig config
        ByteArrayOutputStream scfg = new ByteArrayOutputStream();

        // Field 1: RecognitionConfig config
        ByteArrayOutputStream rcfg = new ByteArrayOutputStream();
        ProtobufCodec.encodeInt32Field(rcfg, 1, 1);       // encoding = LINEAR16
        ProtobufCodec.encodeInt32Field(rcfg, 2, SAMPLE_RATE); // sample_rate_hertz
        ProtobufCodec.encodeInt32Field(rcfg, 3, 1);       // max_alternatives
        ProtobufCodec.encodeBoolField(rcfg, 4, false);     // profanity_filter
        ProtobufCodec.encodeStringField(rcfg, 6, "en-US"); // language_code
        ProtobufCodec.encodeInt32Field(rcfg, 9, 1);       // audio_channel_count

        byte[] rcfgBytes = rcfg.toByteArray();
        ProtobufCodec.encodeBytesField(scfg, 1, rcfgBytes);

        // Field 3: bool interim_results
        ProtobufCodec.encodeBoolField(scfg, 3, true);

        byte[] scfgBytes = scfg.toByteArray();
        ProtobufCodec.encodeBytesField(msg, 2, scfgBytes);

        return msg.toByteArray();
    }

    private byte[] buildStreamingRecognizeRequest(byte[] audioData) {
        ByteArrayOutputStream msg = new ByteArrayOutputStream();
        ProtobufCodec.encodeBytesField(msg, 3, audioData); // audio_content
        return msg.toByteArray();
    }
}
