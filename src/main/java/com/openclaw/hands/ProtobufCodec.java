package com.openclaw.hands;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public class ProtobufCodec {

    public static final int WIRETYPE_VARINT = 0;
    public static final int WIRETYPE_FIXED64 = 1;
    public static final int WIRETYPE_LENGTH_DELIMITED = 2;
    public static final int WIRETYPE_FIXED32 = 5;

    public static byte[] encodeVarint(long value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        encodeVarintTo(out, value);
        return out.toByteArray();
    }

    public static void encodeVarintTo(ByteArrayOutputStream out, long value) {
        while ((value & ~0x7FL) != 0) {
            out.write((int) ((value & 0x7F) | 0x80));
            value >>>= 7;
        }
        out.write((int) value);
    }

    public static void encodeTagTo(ByteArrayOutputStream out, int fieldNumber, int wireType) {
        encodeVarintTo(out, (fieldNumber << 3) | wireType);
    }

    public static void encodeInt32Field(ByteArrayOutputStream out, int field, int value) {
        if (value == 0) return;
        encodeTagTo(out, field, WIRETYPE_VARINT);
        encodeVarintTo(out, value);
    }

    public static void encodeBoolField(ByteArrayOutputStream out, int field, boolean value) {
        if (!value) return;
        encodeTagTo(out, field, WIRETYPE_VARINT);
        encodeVarintTo(out, value ? 1 : 0);
    }

    public static void encodeFloatField(ByteArrayOutputStream out, int field, float value) {
        if (value == 0f) return;
        encodeTagTo(out, field, WIRETYPE_FIXED32);
        int bits = Float.floatToRawIntBits(value);
        out.write(bits & 0xFF);
        out.write((bits >> 8) & 0xFF);
        out.write((bits >> 16) & 0xFF);
        out.write((bits >> 24) & 0xFF);
    }

    public static void encodeStringField(ByteArrayOutputStream out, int field, String value) {
        if (value == null || value.isEmpty()) return;
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        encodeTagTo(out, field, WIRETYPE_LENGTH_DELIMITED);
        encodeVarintTo(out, bytes.length);
        out.write(bytes, 0, bytes.length);
    }

    public static void encodeBytesField(ByteArrayOutputStream out, int field, byte[] value) {
        if (value == null || value.length == 0) return;
        encodeTagTo(out, field, WIRETYPE_LENGTH_DELIMITED);
        encodeVarintTo(out, value.length);
        out.write(value, 0, value.length);
    }

    public static void encodeMessageField(ByteArrayOutputStream out, int field, byte[] message) {
        if (message == null || message.length == 0) return;
        encodeTagTo(out, field, WIRETYPE_LENGTH_DELIMITED);
        encodeVarintTo(out, message.length);
        out.write(message, 0, message.length);
    }

    public static long decodeVarint(byte[] buf, int[] pos) {
        long result = 0;
        int shift = 0;
        while (pos[0] < buf.length) {
            byte b = buf[pos[0]++];
            result |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) return result;
            shift += 7;
        }
        return result;
    }

    public static int decodeFixed32(byte[] buf, int[] pos) {
        int val = (buf[pos[0]] & 0xFF)
                | ((buf[pos[0] + 1] & 0xFF) << 8)
                | ((buf[pos[0] + 2] & 0xFF) << 16)
                | ((buf[pos[0] + 3] & 0xFF) << 24);
        pos[0] += 4;
        return val;
    }

    public static Map<Integer, Object> decodeMessage(byte[] buf, int offset, int length) {
        Map<Integer, Object> fields = new LinkedHashMap<>();
        int[] pos = {offset};
        int end = offset + length;
        while (pos[0] < end) {
            long tag = decodeVarint(buf, pos);
            int fieldNum = (int) (tag >> 3);
            int wireType = (int) (tag & 0x07);
            switch (wireType) {
                case WIRETYPE_VARINT:
                    fields.put(fieldNum, decodeVarint(buf, pos));
                    break;
                case WIRETYPE_FIXED32:
                    fields.put(fieldNum, Float.intBitsToFloat(decodeFixed32(buf, pos)));
                    break;
                case WIRETYPE_LENGTH_DELIMITED:
                    int len = (int) decodeVarint(buf, pos);
                    byte[] data = new byte[len];
                    System.arraycopy(buf, pos[0], data, 0, len);
                    pos[0] += len;
                    fields.put(fieldNum, data);
                    break;
                default:
                    return fields;
            }
        }
        return fields;
    }

    @SuppressWarnings("unchecked")
    public static String getString(Map<Integer, Object> fields, int field) {
        Object v = fields.get(field);
        if (v instanceof byte[]) return new String((byte[]) v, StandardCharsets.UTF_8);
        return "";
    }

    @SuppressWarnings("unchecked")
    public static int getInt32(Map<Integer, Object> fields, int field) {
        Object v = fields.get(field);
        if (v instanceof Long) return ((Long) v).intValue();
        return 0;
    }

    @SuppressWarnings("unchecked")
    public static boolean getBool(Map<Integer, Object> fields, int field) {
        Object v = fields.get(field);
        if (v instanceof Long) return ((Long) v) != 0;
        return false;
    }

    @SuppressWarnings("unchecked")
    public static float getFloat(Map<Integer, Object> fields, int field) {
        Object v = fields.get(field);
        if (v instanceof Float) return (Float) v;
        return 0f;
    }

    @SuppressWarnings("unchecked")
    public static byte[] getBytes(Map<Integer, Object> fields, int field) {
        Object v = fields.get(field);
        if (v instanceof byte[]) return (byte[]) v;
        return new byte[0];
    }

    @SuppressWarnings("unchecked")
    public static List<Map<Integer, Object>> getRepeatedMessage(Map<Integer, Object> fields, int field) {
        List<Map<Integer, Object>> result = new ArrayList<>();
        Object v = fields.get(field);
        if (v instanceof byte[]) {
            byte[] data = (byte[]) v;
            int[] pos = {0};
            while (pos[0] < data.length) {
                int len = (int) decodeVarint(data, pos);
                Map<Integer, Object> msg = decodeMessage(data, pos[0], len);
                pos[0] += len;
                result.add(msg);
            }
        }
        return result;
    }
}
