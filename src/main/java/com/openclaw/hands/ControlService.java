package com.openclaw.hands;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.NetworkInterface;
import java.util.Collections;
import java.util.Enumeration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ControlService extends Service {

    private static final String TAG = "OpenClaw-Control";
    private static final int PORT = 19876;
    public static volatile boolean isRunning = false;

    private ServerSocket serverSocket;
    private ExecutorService executor;

    @Override
    public void onCreate() {
        super.onCreate();
        createNotificationChannel();
        startForeground(1, buildNotification("Starting..."));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        isRunning = true;
        executor = Executors.newCachedThreadPool();
        TTSEngine.init(this);
        new Thread(this::startServer).start();
        return START_STICKY;
    }

    private void startServer() {
        try {
            serverSocket = new ServerSocket();
            serverSocket.setReuseAddress(true);
            serverSocket.bind(new InetSocketAddress("0.0.0.0", PORT));
            Log.i(TAG, "Server started on port " + PORT);
            updateNotification("Listening on port " + PORT);

            while (isRunning && !serverSocket.isClosed()) {
                try {
                    Socket client = serverSocket.accept();
                    executor.submit(() -> handleClient(client));
                } catch (IOException e) {
                    if (isRunning) Log.e(TAG, "Accept error", e);
                }
            }
        } catch (IOException e) {
            Log.e(TAG, "Server error", e);
        }
    }

    private void handleClient(Socket client) {
        try {
            BufferedReader reader = new BufferedReader(new InputStreamReader(client.getInputStream()));
            OutputStream output = client.getOutputStream();

            String requestLine = reader.readLine();
            if (requestLine == null || requestLine.isEmpty()) {
                client.close();
                return;
            }

            Log.d(TAG, "Request: " + requestLine);

            String[] parts = requestLine.split(" ");
            String method = parts[0];
            String path = parts.length > 1 ? parts[1] : "/";

            // Read headers
            int contentLength = 0;
            String line;
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                if (line.toLowerCase().startsWith("content-length:")) {
                    contentLength = Integer.parseInt(line.substring(15).trim());
                }
            }

            // Read body
            String body = "";
            if (contentLength > 0) {
                char[] buf = new char[contentLength];
                reader.read(buf, 0, contentLength);
                body = new String(buf);
            }

            // Handle WebSocket upgrades
            if (method.equals("GET")) {
                if (path.equals("/ws/screen")) {
                    handleWebSocketUpgrade(client, reader, output, "screen");
                    return;
                }
                if (path.equals("/ws/mic")) {
                    handleWebSocketUpgrade(client, reader, output, "mic");
                    return;
                }
            }

            // Route requests
            String response;
            switch (path) {
                case "/":
                    response = htmlResponse(WebPanel.html(getLocalIpAddress(), PORT));
                    break;
                case "/status":
                    response = jsonResponse(200, getStatusJson());
                    break;
                case "/tap":
                    response = handleTap(body);
                    break;
                case "/swipe":
                    response = handleSwipe(body);
                    break;
                case "/type":
                    response = handleType(body);
                    break;
                case "/key":
                    response = handleKey(body);
                    break;
                case "/screenshot":
                    response = handleScreenshot(client, output);
                    return;
                case "/ui-tree":
                    response = handleUITree();
                    break;
                case "/open-app":
                    response = handleOpenApp(body);
                    break;
                case "/shell":
                    response = handleShell(body);
                    break;
                case "/apps":
                    response = handleListApps();
                    break;
                case "/text":
                    response = handleGetText();
                    break;
                case "/click-text":
                    response = handleClickText(body);
                    break;
                case "/speak":
                    response = jsonResponse(200, TTSEngine.speak(body.trim()));
                    break;
                case "/speak-sync":
                    response = jsonResponse(200, TTSEngine.speak(body.trim()));
                    break;
                case "/tts-language":
                    response = jsonResponse(200, TTSEngine.setLanguage(body.trim()));
                    break;
                case "/tts-rate":
                    response = jsonResponse(200, TTSEngine.setRate(Float.parseFloat(body.trim())));
                    break;
                case "/tts-stop":
                    response = jsonResponse(200, TTSEngine.stop());
                    break;
                case "/live-start":
                    response = handleLiveStart(body);
                    break;
                case "/live-stop":
                    response = handleLiveStop();
                    break;
                case "/live-status":
                    response = jsonResponse(200, getLiveStatusJson());
                    break;
                case "/live-ask":
                    response = handleLiveAsk(body);
                    break;
                case "/live-key":
                    response = handleSetApiKey(body);
                    break;
                case "/scroll":
                    response = handleScroll(body);
                    break;
                case "/back":
                    if (OpenClawAccessibilityService.instance != null) {
                        OpenClawAccessibilityService.instance.performKey(4);
                        response = jsonResponse(200, "{\"ok\":true}");
                    } else {
                        response = jsonResponse(503, "{\"error\":\"accessibility not enabled\"}");
                    }
                    break;
                case "/home":
                    if (OpenClawAccessibilityService.instance != null) {
                        OpenClawAccessibilityService.instance.performKey(3);
                        response = jsonResponse(200, "{\"ok\":true}");
                    } else {
                        response = jsonResponse(503, "{\"error\":\"accessibility not enabled\"}");
                    }
                    break;
                case "/recents":
                    if (OpenClawAccessibilityService.instance != null) {
                        OpenClawAccessibilityService.instance.performKey(187);
                        response = jsonResponse(200, "{\"ok\":true}");
                    } else {
                        response = jsonResponse(503, "{\"error\":\"accessibility not enabled\"}");
                    }
                    break;
                case "/notifications":
                    if (OpenClawAccessibilityService.instance != null) {
                        OpenClawAccessibilityService.instance.performGlobalAction(
                                OpenClawAccessibilityService.GLOBAL_ACTION_NOTIFICATIONS);
                        response = jsonResponse(200, "{\"ok\":true}");
                    } else {
                        response = jsonResponse(503, "{\"error\":\"accessibility not enabled\"}");
                    }
                    break;
                default:
                    response = jsonResponse(404, "{\"error\":\"not found\"}");
                    break;
            }

            output.write(response.getBytes("UTF-8"));
            output.flush();
            client.close();
        } catch (Exception e) {
            Log.e(TAG, "Client handler error", e);
            try { client.close(); } catch (IOException ignored) {}
        }
    }

    private String handleTap(String body) {
        try {
            String[] coords = body.split(",");
            int x = Integer.parseInt(coords[0].trim());
            int y = Integer.parseInt(coords[1].trim());
            if (OpenClawAccessibilityService.instance != null) {
                OpenClawAccessibilityService.instance.performTap(x, y);
                return jsonResponse(200, "{\"ok\":true}");
            }
            return jsonResponse(503, "{\"error\":\"accessibility not enabled\"}");
        } catch (Exception e) {
            return jsonResponse(400, "{\"error\":\"" + e.getMessage() + "\"}");
        }
    }

    private String handleSwipe(String body) {
        try {
            String[] parts = body.split(",");
            int x1 = Integer.parseInt(parts[0].trim());
            int y1 = Integer.parseInt(parts[1].trim());
            int x2 = Integer.parseInt(parts[2].trim());
            int y2 = Integer.parseInt(parts[3].trim());
            int duration = parts.length > 4 ? Integer.parseInt(parts[4].trim()) : 300;
            if (OpenClawAccessibilityService.instance != null) {
                OpenClawAccessibilityService.instance.performSwipe(x1, y1, x2, y2, duration);
                return jsonResponse(200, "{\"ok\":true}");
            }
            return jsonResponse(503, "{\"error\":\"accessibility not enabled\"}");
        } catch (Exception e) {
            return jsonResponse(400, "{\"error\":\"" + e.getMessage() + "\"}");
        }
    }

    private String handleType(String body) {
        try {
            if (OpenClawAccessibilityService.instance != null) {
                OpenClawAccessibilityService.instance.performTypeText(body.trim());
                return jsonResponse(200, "{\"ok\":true}");
            }
            return jsonResponse(503, "{\"error\":\"accessibility not enabled\"}");
        } catch (Exception e) {
            return jsonResponse(400, "{\"error\":\"" + e.getMessage() + "\"}");
        }
    }

    private String handleKey(String body) {
        try {
            int keyCode = Integer.parseInt(body.trim());
            if (OpenClawAccessibilityService.instance != null) {
                OpenClawAccessibilityService.instance.performKey(keyCode);
                return jsonResponse(200, "{\"ok\":true}");
            }
            return jsonResponse(503, "{\"error\":\"accessibility not enabled\"}");
        } catch (Exception e) {
            return jsonResponse(400, "{\"error\":\"" + e.getMessage() + "\"}");
        }
    }

    private String handleScreenshot(Socket client, OutputStream output) {
        try {
            byte[] png = ScreenCapture.takeScreenshot();
            if (png != null) {
                String header = "HTTP/1.1 200 OK\r\n" +
                        "Content-Type: image/png\r\n" +
                        "Content-Length: " + png.length + "\r\n" +
                        "Connection: close\r\n\r\n";
                output.write(header.getBytes("UTF-8"));
                output.write(png);
                output.flush();
            } else {
                String resp = jsonResponse(503, "{\"error\":\"screen capture not available\"}");
                output.write(resp.getBytes("UTF-8"));
                output.flush();
            }
            client.close();
        } catch (Exception e) {
            try {
                String resp = jsonResponse(500, "{\"error\":\"" + e.getMessage() + "\"}");
                output.write(resp.getBytes("UTF-8"));
                output.flush();
                client.close();
            } catch (IOException ignored) {}
        }
        return null;
    }

    private String handleUITree() {
        if (OpenClawAccessibilityService.instance != null) {
            String tree = OpenClawAccessibilityService.instance.getUITree();
            return jsonResponse(200, tree);
        }
        return jsonResponse(503, "{\"error\":\"accessibility not enabled\"}");
    }

    private String handleOpenApp(String body) {
        try {
            String packageName = body.trim();
            Intent launchIntent = getPackageManager().getLaunchIntentForPackage(packageName);
            if (launchIntent != null) {
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(launchIntent);
                return jsonResponse(200, "{\"ok\":true}");
            }
            return jsonResponse(404, "{\"error\":\"app not found: " + packageName + "\"}");
        } catch (Exception e) {
            return jsonResponse(400, "{\"error\":\"" + e.getMessage() + "\"}");
        }
    }

    private String handleShell(String body) {
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"sh", "-c", body.trim()});
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append("\n");
            }
            p.waitFor();
            return jsonResponse(200, "{\"output\":\"" + escapeJson(sb.toString().trim()) + "\"}");
        } catch (Exception e) {
            return jsonResponse(500, "{\"error\":\"" + e.getMessage() + "\"}");
        }
    }

    private String handleListApps() {
        try {
            Intent mainIntent = new Intent(Intent.ACTION_MAIN, null);
            mainIntent.addCategory(Intent.CATEGORY_LAUNCHER);
            java.util.List<?> apps = getPackageManager().queryIntentActivities(mainIntent, 0);
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < apps.size(); i++) {
                android.content.pm.ResolveInfo info = (android.content.pm.ResolveInfo) apps.get(i);
                if (i > 0) sb.append(",");
                sb.append("{\"package\":\"").append(info.activityInfo.packageName)
                  .append("\",\"name\":\"").append(escapeJson(info.loadLabel(getPackageManager()).toString()))
                  .append("\"}");
            }
            sb.append("]");
            return jsonResponse(200, sb.toString());
        } catch (Exception e) {
            return jsonResponse(500, "{\"error\":\"" + e.getMessage() + "\"}");
        }
    }

    private String handleGetText() {
        if (OpenClawAccessibilityService.instance != null) {
            String text = OpenClawAccessibilityService.instance.getAllText();
            return jsonResponse(200, "{\"text\":\"" + escapeJson(text) + "\"}");
        }
        return jsonResponse(503, "{\"error\":\"accessibility not enabled\"}");
    }

    private String handleClickText(String body) {
        try {
            String text = body.trim();
            if (OpenClawAccessibilityService.instance != null) {
                boolean ok = OpenClawAccessibilityService.instance.clickByText(text);
                return jsonResponse(200, "{\"clicked\":" + ok + "}");
            }
            return jsonResponse(503, "{\"error\":\"accessibility not enabled\"}");
        } catch (Exception e) {
            return jsonResponse(400, "{\"error\":\"" + e.getMessage() + "\"}");
        }
    }

    private String handleScroll(String body) {
        try {
            String[] parts = body.split(",");
            int x = Integer.parseInt(parts[0].trim());
            int y1 = Integer.parseInt(parts[1].trim());
            int y2 = Integer.parseInt(parts[2].trim());
            int duration = parts.length > 3 ? Integer.parseInt(parts[3].trim()) : 500;
            if (OpenClawAccessibilityService.instance != null) {
                OpenClawAccessibilityService.instance.performSwipe(x, y1, x, y2, duration);
                return jsonResponse(200, "{\"ok\":true}");
            }
            return jsonResponse(503, "{\"error\":\"accessibility not enabled\"}");
        } catch (Exception e) {
            return jsonResponse(400, "{\"error\":\"" + e.getMessage() + "\"}");
        }
    }

    private String handleLiveStart(String body) {
        try {
            android.content.SharedPreferences prefs = getSharedPreferences(
                    LiveConversationService.PREFS_NAME, MODE_PRIVATE);
            String apiKey = prefs.getString(LiveConversationService.PREF_API_KEY, "");
            if (apiKey.isEmpty()) {
                return jsonResponse(400, "{\"error\":\"No API key configured. Set via /live-key\"}");
            }
            Intent intent = new Intent(this, LiveConversationService.class);
            boolean useMagpie = body != null && body.trim().toLowerCase().contains("magpie");
            intent.putExtra("use_magpie_tts", useMagpie);
            startService(intent);
            return jsonResponse(200, "{\"ok\":true,\"mode\":\"" + (useMagpie ? "magpie" : "android") + "\"}");
        } catch (Exception e) {
            return jsonResponse(500, "{\"error\":\"" + e.getMessage() + "\"}");
        }
    }

    private String handleLiveStop() {
        try {
            stopService(new Intent(this, LiveConversationService.class));
            return jsonResponse(200, "{\"ok\":true}");
        } catch (Exception e) {
            return jsonResponse(500, "{\"error\":\"" + e.getMessage() + "\"}");
        }
    }

    private String getLiveStatusJson() {
        return "{\"running\":" + LiveConversationService.isRunning
                + ",\"state\":" + LiveConversationService.currentState
                + ",\"transcript\":\"" + escapeJson(LiveConversationService.lastTranscript) + "\""
                + ",\"response\":\"" + escapeJson(LiveConversationService.lastResponse) + "\""
                + ",\"states\":{\"idle\":0,\"listening\":1,\"thinking\":2,\"speaking\":3}}";
    }

    private String handleLiveAsk(String body) {
        try {
            String text = body.trim();
            if (text.isEmpty()) {
                return jsonResponse(400, "{\"error\":\"empty query\"}");
            }
            // Direct text-to-AI without speech: send text to LLM, speak response
            android.content.SharedPreferences prefs = getSharedPreferences(
                    LiveConversationService.PREFS_NAME, MODE_PRIVATE);
            String apiKey = prefs.getString(LiveConversationService.PREF_API_KEY, "");
            if (apiKey.isEmpty()) {
                return jsonResponse(400, "{\"error\":\"No API key configured\"}");
            }

            NvidiaLLMClient llm = new NvidiaLLMClient(apiKey);
            String response = llm.generateResponse(text);
            TTSEngine.speak(response);
            return jsonResponse(200, "{\"query\":\"" + escapeJson(text)
                    + "\",\"response\":\"" + escapeJson(response) + "\"}");
        } catch (Exception e) {
            return jsonResponse(500, "{\"error\":\"" + e.getMessage() + "\"}");
        }
    }

    private String handleSetApiKey(String body) {
        try {
            String key = body.trim();
            if (key.isEmpty()) {
                return jsonResponse(400, "{\"error\":\"empty key\"}");
            }
            android.content.SharedPreferences prefs = getSharedPreferences(
                    LiveConversationService.PREFS_NAME, MODE_PRIVATE);
            prefs.edit().putString(LiveConversationService.PREF_API_KEY, key).apply();
            return jsonResponse(200, "{\"ok\":true}");
        } catch (Exception e) {
            return jsonResponse(500, "{\"error\":\"" + e.getMessage() + "\"}");
        }
    }

    private void handleWebSocketUpgrade(Socket client, BufferedReader reader,
                                         OutputStream output, String type) {
        try {
            String line;
            String websocketKey = null;
            while ((line = reader.readLine()) != null && !line.isEmpty()) {
                if (line.toLowerCase().startsWith("sec-websocket-key:")) {
                    websocketKey = line.substring(18).trim();
                }
            }

            if (websocketKey == null) {
                client.close();
                return;
            }

            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            byte[] hash = md.digest((websocketKey + "258EAFA5-E914-47DA-95CA-5AB5DC85B711").getBytes("UTF-8"));
            String accept = android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP);

            String response = "HTTP/1.1 101 Switching Protocols\r\n" +
                    "Upgrade: websocket\r\n" +
                    "Connection: Upgrade\r\n" +
                    "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
            output.write(response.getBytes("UTF-8"));
            output.flush();

            if ("screen".equals(type)) {
                Log.i(TAG, "WebSocket connected for screen streaming");
                ScreenCapture.streamToWebSocket(client, output, reader);
            } else if ("mic".equals(type)) {
                Log.i(TAG, "WebSocket connected for mic streaming");
                MicStreamer.streamToWebSocket(client, output, reader);
            }

        } catch (Exception e) {
            Log.e(TAG, "WebSocket upgrade error", e);
            try { client.close(); } catch (IOException ignored) {}
        }
    }

    private String getStatusJson() {
        return "{\"running\":true,\"port\":" + PORT +
                ",\"ip\":\"" + getLocalIpAddress() + "\"" +
                ",\"streaming\":" + ScreenStreamService.isRunning +
                ",\"micStreaming\":" + MicStreamer.isStreaming() +
                ",\"tts\":" + TTSEngine.isInitialized() +
                ",\"accessibility\":" + (OpenClawAccessibilityService.instance != null) +
                ",\"live\":" + LiveConversationService.isRunning +
                ",\"liveState\":" + LiveConversationService.currentState + "}";
    }

    private String jsonResponse(int code, String body) {
        return "HTTP/1.1 " + code + " OK\r\n" +
                "Content-Type: application/json\r\n" +
                "Content-Length: " + body.getBytes().length + "\r\n" +
                "Access-Control-Allow-Origin: *\r\n" +
                "Connection: close\r\n\r\n" + body;
    }

    private String htmlResponse(String html) {
        return "HTTP/1.1 200 OK\r\n" +
                "Content-Type: text/html; charset=utf-8\r\n" +
                "Content-Length: " + html.getBytes().length + "\r\n" +
                "Connection: close\r\n\r\n" + html;
    }

    private String escapeJson(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    public static String getLocalIpAddress() {
        try {
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface iface = interfaces.nextElement();
                Enumeration<java.net.InetAddress> addresses = iface.getInetAddresses();
                while (addresses.hasMoreElements()) {
                    java.net.InetAddress addr = addresses.nextElement();
                    if (!addr.isLoopbackAddress() && addr instanceof java.net.Inet4Address) {
                        return addr.getHostAddress();
                    }
                }
            }
        } catch (Exception e) {}
        return "127.0.0.1";
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    "openclaw-hands", "OpenClaw Hands",
                    NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }
    }

    private Notification buildNotification(String text) {
        Intent intent = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder = new Notification.Builder(this, "openclaw-hands");
        } else {
            builder = new Notification.Builder(this);
        }
        return builder.setContentTitle("OpenClaw Hands")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_menu_share)
                .setContentIntent(pi)
                .build();
    }

    private void updateNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        nm.notify(1, buildNotification(text));
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (IOException ignored) {}
        if (executor != null) executor.shutdownNow();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
