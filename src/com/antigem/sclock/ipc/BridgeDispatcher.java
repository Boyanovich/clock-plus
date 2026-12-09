package com.antigem.sclock.ipc;

import android.content.Context;
import android.content.Intent;

import com.antigem.sclock.BridgeConfig;

import org.json.JSONObject;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Shared asynchronous dispatcher for bridge commands coming from either
 * {@link BridgeReceiver} or the silent {@link BridgeWakeActivity} fallback.
 */
final class BridgeDispatcher {
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor();
    private static final int MAX_SEEN_IDS = 128;
    private static final LinkedHashSet<String> SEEN_REQ_IDS = new LinkedHashSet<>();

    private BridgeDispatcher() {}

    static boolean isValid(Intent intent) {
        if (intent == null) return false;
        String token = intent.getStringExtra("token");
        String cmd = intent.getStringExtra("cmd");
        return BridgeConfig.BRIDGE_TOKEN.equals(token) && cmd != null;
    }

    private static synchronized boolean markSeenIfNew(String reqId) {
        if (reqId == null || reqId.isEmpty()) return true;
        if (SEEN_REQ_IDS.contains(reqId)) return false;
        SEEN_REQ_IDS.add(reqId);
        while (SEEN_REQ_IDS.size() > MAX_SEEN_IDS) {
            Iterator<String> it = SEEN_REQ_IDS.iterator();
            if (!it.hasNext()) break;
            it.next();
            it.remove();
        }
        return true;
    }

    static void dispatch(Context context, Intent intent, Runnable onComplete) {
        if (!isValid(intent)) {
            if (onComplete != null) onComplete.run();
            return;
        }
        final String reqId = intent.getStringExtra("req_id");
        if (!markSeenIfNew(reqId)) {
            if (onComplete != null) onComplete.run();
            return;
        }
        final String cmd = intent.getStringExtra("cmd");
        final String payload = intent.getStringExtra("payload");
        final int port = intent.getIntExtra("port", -1);
        final Context appCtx = context.getApplicationContext();

        EXEC.execute(() -> {
            try {
                JSONObject res;
                try {
                    res = CommandHandler.handle(appCtx, cmd, payload);
                } catch (Throwable t) {
                    res = new JSONObject();
                    try {
                        res.put("ok", false);
                        res.put("error", t.getClass().getSimpleName() + ": " + t.getMessage());
                    } catch (Throwable ignored) {}
                }
                if (port > 1024 && port < 65536) {
                    sendReply(port, res.toString());
                }
            } finally {
                if (onComplete != null) onComplete.run();
            }
        });
    }

    private static void sendReply(int port, String body) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("http://127.0.0.1:" + port + "/reply");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(1500);
            conn.setReadTimeout(1500);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
            conn.getResponseCode();
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
