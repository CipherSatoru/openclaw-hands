package com.openclaw.hands;

import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class NvidiaLLMClient {

    private static final String TAG = "Jarvis-LLM";
    private static final String NIM_ENDPOINT = "https://integrate.api.nvidia.com/v1/chat/completions";
    private static final String MODEL = "nvidia/nemotron-3-nano-30b-a3b";

    private final String apiKey;
    private final List<String> conversationHistory = new ArrayList<>();
    private final List<String> sessionLog = new ArrayList<>();
    private String systemPrompt;

    public NvidiaLLMClient(String apiKey) {
        this.apiKey = apiKey;
        this.systemPrompt = OpenClawPersonality.buildSystemPrompt();
    }

    public void logInteraction(String userSaid, String aiResponse) {
        sessionLog.add("- **Sir:** " + userSaid + "\n- **Jarvis:** " + aiResponse);
        conversationHistory.add(userSaid);
        conversationHistory.add(aiResponse);
        while (conversationHistory.size() > 30) {
            conversationHistory.remove(0);
            conversationHistory.remove(0);
        }
    }

    public void saveSessionToOpenClaw(android.content.Context context) {
        if (sessionLog.isEmpty()) return;
        try {
            String date = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
            String time = new SimpleDateFormat("HH:mm", Locale.US).format(new Date());

            StringBuilder entry = new StringBuilder();
            entry.append("\n## Live Session ").append(time).append("\n");
            for (String log : sessionLog) {
                entry.append(log).append("\n");
            }

            // Save locally
            java.io.File dir = new java.io.File(context.getFilesDir(), "sessions");
            dir.mkdirs();
            java.io.FileOutputStream fos = new java.io.FileOutputStream(
                    new java.io.File(dir, date + ".txt"), true);
            fos.write(entry.toString().getBytes(StandardCharsets.UTF_8));
            fos.close();
            Log.i(TAG, "Session saved locally");

            // Try to save to Termux via SSH if available
            trySaveToTermux(entry.toString(), date);
        } catch (Exception e) {
            Log.e(TAG, "Failed to save session", e);
        }
    }

    private void trySaveToTermux(String entry, String date) {
        try {
            // Try common IPs for Termux SSH
            for (String ip : new String[]{"127.0.0.1", "192.168.1.108"}) {
                try {
                    java.net.Socket sock = new java.net.Socket();
                    sock.connect(new java.net.InetSocketAddress(ip, 8022), 2000);
                    sock.close();
                    // Found SSH server - try to write via shell
                    String cmd = "echo '" + entry.replace("'", "'\\''") +
                            "' >> /data/data/com.termux/files/home/.openclaw/.openclaw/workspace/memory/" + date + ".md";
                    // We can't easily exec SSH commands from here, so we save locally
                    Log.d(TAG, "Found Termux at " + ip + " but using local save");
                    break;
                } catch (Exception ignored) {}
            }
        } catch (Exception ignored) {}
    }

    public String generateResponse(String userMessage) {
        try {
            String requestBody = buildRequestBody(userMessage, false);
            URL url = new URL(NIM_ENDPOINT);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("Authorization", "Bearer " + apiKey);
            conn.setDoOutput(true);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(30000);

            OutputStream os = conn.getOutputStream();
            os.write(requestBody.getBytes(StandardCharsets.UTF_8));
            os.flush();

            int code = conn.getResponseCode();
            if (code != 200) {
                return "Forgive me Sir, I'm having trouble thinking right now.";
            }

            String content = parseContent(readStream(conn.getInputStream()));
            if (content.isEmpty()) {
                return "I seem to have lost my train of thought, Sir. Could you repeat that?";
            }

            conversationHistory.add(userMessage);
            conversationHistory.add(content);
            while (conversationHistory.size() > 30) {
                conversationHistory.remove(0);
                conversationHistory.remove(0);
            }
            return content;
        } catch (Exception e) {
            Log.e(TAG, "LLM error", e);
            return "My apologies Sir, I encountered an error. Let me recalibrate.";
        }
    }

    public static List<String> extractTools(String response) {
        List<String> tools = new ArrayList<>();
        try {
            Pattern p = Pattern.compile("\\[TOOL:([^\\]]+)\\]");
            Matcher m = p.matcher(response);
            while (m.find()) tools.add(m.group(1));
        } catch (Exception ignored) {}
        return tools;
    }

    public static String stripTools(String response) {
        try { return response.replaceAll("\\[TOOL:[^\\]]+\\]", "").trim(); }
        catch (Exception e) { return response; }
    }

    private String buildRequestBody(String userMessage, boolean stream) {
        StringBuilder msg = new StringBuilder("[");
        msg.append("{\"role\":\"system\",\"content\":\"").append(escapeJson(systemPrompt)).append("\"}");

        int start = Math.max(0, conversationHistory.size() - 20);
        for (int i = start; i < conversationHistory.size(); i++) {
            msg.append(",{\"role\":\"").append(i % 2 == 0 ? "user" : "assistant")
               .append("\",\"content\":\"").append(escapeJson(conversationHistory.get(i))).append("\"}");
        }
        msg.append(",{\"role\":\"user\",\"content\":\"").append(escapeJson(userMessage)).append("\"}]");

        return "{\"model\":\"" + MODEL + "\",\"messages\":" + msg +
                ",\"temperature\":0.7,\"top_p\":0.9,\"max_tokens\":512,\"stream\":" + stream + "}";
    }

    private String parseContent(String json) {
        try {
            int ci = json.indexOf("\"choices\"");
            if (ci < 0) return "";
            int mi = json.indexOf("\"message\"", ci);
            if (mi < 0) return "";
            int xi = json.indexOf("\"content\"", mi);
            if (xi < 0) return "";
            int start = json.indexOf('"', xi + 10);
            if (start < 0) return "";
            return extractQuoted(json, start + 1);
        } catch (Exception e) { return ""; }
    }

    private String extractQuoted(String json, int start) {
        StringBuilder sb = new StringBuilder();
        for (int i = start; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '\\' && i + 1 < json.length()) {
                char n = json.charAt(i + 1);
                if (n == '"') { sb.append('"'); i++; continue; }
                if (n == 'n') { sb.append('\n'); i++; continue; }
                if (n == '\\') { sb.append('\\'); i++; continue; }
            }
            if (c == '"') break;
            sb.append(c);
        }
        return sb.toString();
    }

    private String readStream(java.io.InputStream is) throws Exception {
        if (is == null) return "";
        BufferedReader r = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = r.readLine()) != null) sb.append(line);
        r.close();
        return sb.toString();
    }

    private String escapeJson(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }
}
