package com.openclaw.hands;

import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

public class GrpcClient {

    private static final String TAG = "OpenClaw-gRPC";

    private final String host;
    private final int port;
    private final String apiKey;

    private SSLSocket socket;
    private InputStream in;
    private OutputStream out;
    private final AtomicBoolean connected = new AtomicBoolean(false);
    private final AtomicInteger streamIdCounter = new AtomicInteger(3);

    public GrpcClient(String host, int port, String apiKey) {
        this.host = host;
        this.port = port;
        this.apiKey = apiKey;
    }

    public void connect() throws IOException {
        SSLContext ctx;
        try {
            ctx = SSLContext.getInstance("TLS");
            ctx.init(null, null, null);
        } catch (Exception e) {
            throw new IOException("SSL init failed: " + e.getMessage(), e);
        }
        SSLSocketFactory factory = ctx.getSocketFactory();

        socket = (SSLSocket) factory.createSocket();
        socket.connect(new InetSocketAddress(host, port), 15000);
        socket.setTcpNoDelay(true);

        String protocol = socket.getApplicationProtocol();
        if (protocol == null || !"h2".equals(protocol)) {
            Log.w(TAG, "ALPN h2 not negotiated, got: " + protocol + ". Attempting anyway.");
        }

        in = socket.getInputStream();
        out = socket.getOutputStream();

        // HTTP/2 client connection preface
        out.write("PRI * HTTP/2.0\r\n\r\nSM\r\n\r\n".getBytes(StandardCharsets.US_ASCII));

        // Send SETTINGS frame (empty)
        writeFrame(0x04, 0, 0, new byte[0]);

        // Read server SETTINGS
        readFrame();

        // Send SETTINGS ACK
        writeFrame(0x04, 0x01, 0, new byte[0]);

        connected.set(true);
        Log.i(TAG, "Connected to " + host + ":" + port);
    }

    public byte[] unaryCall(String method, Map<String, String> headers, byte[] message) throws IOException {
        if (!connected.get()) connect();

        int streamId = streamIdCounter.getAndAdd(2);

        // Send HEADERS frame
        ByteArrayOutputStream hBlock = encodeHeaders(method, headers);
        writeFrame(0x01, 0x04, streamId, hBlock.toByteArray());

        // Send DATA frame with gRPC message
        byte[] grpcData = encodeGrpcFrame(message);
        writeFrame(0x00, 0x01, streamId, grpcData);

        // Read response
        ByteArrayOutputStream responseBuf = new ByteArrayOutputStream();
        Map<String, String> respHeaders = null;

        while (true) {
            Frame frame = readFrame();
            if (frame == null) break;

            if (frame.streamId == streamId) {
                if (frame.type == 0x01) { // HEADERS
                    respHeaders = decodeHeaders(frame.payload);
                } else if (frame.type == 0x00) { // DATA
                    byte[] payload = frame.payload;
                    if (payload.length > 5) {
                        responseBuf.write(payload, 5, payload.length - 5);
                    }
                } else if (frame.type == 0x03) { // RST_STREAM
                    Log.w(TAG, "RST_STREAM received");
                    break;
                }
            }

            if ((frame.flags & 0x01) != 0 && frame.streamId == streamId) break; // END_STREAM
        }

        return responseBuf.toByteArray();
    }

    public GrpcStream openStream(String method, Map<String, String> headers) throws IOException {
        if (!connected.get()) connect();

        int streamId = streamIdCounter.getAndAdd(2);
        ByteArrayOutputStream hBlock = encodeHeaders(method, headers);
        writeFrame(0x01, 0x04, streamId, hBlock.toByteArray());

        return new GrpcStream(streamId);
    }

    public class GrpcStream {
        public final int streamId;

        GrpcStream(int streamId) {
            this.streamId = streamId;
        }

        public void sendMessage(byte[] message) throws IOException {
            byte[] grpcData = encodeGrpcFrame(message);
            writeFrame(0x00, 0x00, streamId, grpcData);
        }

        public void closeSend() throws IOException {
            writeFrame(0x00, 0x01, streamId, new byte[0]); // END_STREAM
        }

        public byte[] readMessage() throws IOException {
            while (true) {
                Frame frame = readFrame();
                if (frame == null) return null;

                if (frame.streamId == streamId) {
                    if (frame.type == 0x00 && frame.payload.length > 5) {
                        return Arrays.copyOfRange(frame.payload, 5, frame.payload.length);
                    }
                    if (frame.type == 0x01) {
                        // HEADERS on response stream - read more
                        continue;
                    }
                    if ((frame.flags & 0x01) != 0) return null; // END_STREAM
                }
            }
        }
    }

    private ByteArrayOutputStream encodeHeaders(String path, Map<String, String> extraHeaders) throws IOException {
        ByteArrayOutputStream hBlock = new ByteArrayOutputStream();

        encodeHeader(hBlock, ":method", "POST");
        encodeHeader(hBlock, ":path", path);
        encodeHeader(hBlock, ":authority", host);
        encodeHeader(hBlock, ":scheme", "https");
        encodeHeader(hBlock, "content-type", "application/grpc");
        encodeHeader(hBlock, "te", "trailers");
        encodeHeader(hBlock, "grpc-accept-encoding", "identity");
        encodeHeader(hBlock, "user-agent", "openclaw-hands/1.0");

        if (extraHeaders != null) {
            for (Map.Entry<String, String> e : extraHeaders.entrySet()) {
                encodeHeader(hBlock, e.getKey(), e.getValue());
            }
        }

        return hBlock;
    }

    private void encodeHeader(ByteArrayOutputStream out, String name, String value) {
        // Indexed name (literal value, no huffman)
        int index;
        switch (name) {
            case ":method": index = 2; break;
            case ":path": index = 4; break;
            case ":authority": index = 1; break;
            case ":scheme": index = 6; break;
            case "content-type": index = 31; break;
            default: index = 0; break;
        }

        byte[] nameBytes = name.getBytes(StandardCharsets.US_ASCII);
        byte[] valueBytes = value.getBytes(StandardCharsets.UTF_8);

        if (index > 0) {
            // Literal Header Field with Incremental Indexing — Indexed Name
            out.write(0x00 | 0x40 | index); // 01xxxxxx
        } else {
            // Literal Header Field — New Name
            out.write(0x40); // 01000000
            writeHpackInt(out, nameBytes.length);
            out.write(nameBytes, 0, nameBytes.length);
        }
        writeHpackInt(out, valueBytes.length);
        out.write(valueBytes, 0, valueBytes.length);
    }

    private void writeHpackInt(ByteArrayOutputStream out, int value) {
        if (value < 127) {
            out.write(value);
        } else {
            out.write(0x7F);
            value -= 127;
            while (value >= 128) {
                out.write((value & 0x7F) | 0x80);
                value >>= 7;
            }
            out.write(value);
        }
    }

    private Map<String, String> decodeHeaders(byte[] payload) {
        java.util.LinkedHashMap<String, String> headers = new java.util.LinkedHashMap<>();
        int[] pos = {0};
        while (pos[0] < payload.length) {
            int b = payload[pos[0]] & 0xFF;
            if ((b & 0x80) != 0) {
                // Indexed Header Field
                pos[0]++;
            } else {
                if (pos[0] + 1 < payload.length) pos[0]++;
                int nameLen = readHpackInt(payload, pos);
                String name = new String(payload, pos[0], nameLen, StandardCharsets.US_ASCII);
                pos[0] += nameLen;
                int valLen = readHpackInt(payload, pos);
                String value = new String(payload, pos[0], valLen, StandardCharsets.UTF_8);
                pos[0] += valLen;
                headers.put(name, value);
            }
        }
        return headers;
    }

    private int readHpackInt(byte[] buf, int[] pos) {
        int b = buf[pos[0]++] & 0xFF;
        int value = b & 0x7F;
        if (value < 127) return value;
        int shift = 0;
        while (pos[0] < buf.length) {
            b = buf[pos[0]++] & 0xFF;
            value += (b & 0x7F) << shift;
            if ((b & 0x80) == 0) break;
            shift += 7;
        }
        return value;
    }

    private byte[] encodeGrpcFrame(byte[] message) {
        byte[] frame = new byte[5 + message.length];
        frame[0] = 0; // no compression
        int len = message.length;
        frame[1] = (byte) ((len >> 24) & 0xFF);
        frame[2] = (byte) ((len >> 16) & 0xFF);
        frame[3] = (byte) ((len >> 8) & 0xFF);
        frame[4] = (byte) (len & 0xFF);
        System.arraycopy(message, 0, frame, 5, len);
        return frame;
    }

    private void writeFrame(int type, int flags, int streamId, byte[] payload) throws IOException {
        int len = payload.length;
        byte[] header = new byte[9];
        header[0] = (byte) ((len >> 16) & 0xFF);
        header[1] = (byte) ((len >> 8) & 0xFF);
        header[2] = (byte) (len & 0xFF);
        header[3] = (byte) (type & 0xFF);
        header[4] = (byte) (flags & 0xFF);
        header[5] = (byte) ((streamId >> 24) & 0xFF);
        header[6] = (byte) ((streamId >> 16) & 0xFF);
        header[7] = (byte) ((streamId >> 8) & 0xFF);
        header[8] = (byte) (streamId & 0xFF);
        synchronized (out) {
            out.write(header);
            if (len > 0) out.write(payload);
            out.flush();
        }
    }

    private Frame readFrame() throws IOException {
        byte[] header = new byte[9];
        if (readFully(header) < 9) return null;

        int len = ((header[0] & 0xFF) << 16) | ((header[1] & 0xFF) << 8) | (header[2] & 0xFF);
        int type = header[3] & 0xFF;
        int flags = header[4] & 0xFF;
        int streamId = ((header[5] & 0xFF) << 24) | ((header[6] & 0xFF) << 16)
                | ((header[7] & 0xFF) << 8) | (header[8] & 0xFF);

        byte[] payload = new byte[len];
        if (len > 0) readFully(payload);

        // Handle PING
        if (type == 0x06) {
            writeFrame(0x06, 0x01, 0, payload); // PING ACK
            return readFrame();
        }

        // Handle WINDOW_UPDATE - just consume
        if (type == 0x08) {
            return readFrame();
        }

        Frame frame = new Frame();
        frame.type = type;
        frame.flags = flags;
        frame.streamId = streamId;
        frame.payload = payload;
        return frame;
    }

    private int readFully(byte[] buf) throws IOException {
        int totalRead = 0;
        while (totalRead < buf.length) {
            int read = in.read(buf, totalRead, buf.length - totalRead);
            if (read < 0) return totalRead;
            totalRead += read;
        }
        return totalRead;
    }

    private static class Frame {
        int type;
        int flags;
        int streamId;
        byte[] payload;
    }

    public void close() {
        connected.set(false);
        try { if (socket != null) socket.close(); } catch (IOException ignored) {}
    }

    public boolean isConnected() {
        return connected.get() && socket != null && !socket.isClosed();
    }
}
