package de.csping;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/**
 * Client-zu-Client-Sync. Zwei Transporte:
 *  - ntfy-kompatibler Dienst (Standard "ntfy.sh"): Empfang per HTTPS-Stream, Senden per HTTPS-POST. Kein eigener Server noetig.
 *  - eigener WebSocket-Relay (Adresse beginnt mit ws:// oder wss://, siehe relay/server.js).
 * Nachrichten sind mit AES-GCM verschluesselt; der Schluessel wird aus dem Raum-Code abgeleitet.
 * Ohne aktiven Sync passiert nichts -> reiner Lokalbetrieb.
 */
public final class SyncClient {
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();
    private static final ScheduledExecutorService EXEC = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "csping-sync");
        t.setDaemon(true);
        return t;
    });
    private static final SecureRandom RANDOM = new SecureRandom();

    private static volatile WebSocket socket;
    private static volatile Stream<String> ntfyStream;
    private static volatile boolean ntfyActive;
    private static volatile int generation;
    private static volatile String activeKey = "";
    private static volatile String status = "off";
    private static volatile String lastError = "";
    private static volatile boolean connecting;
    private static volatile SecretKeySpec aesKey;
    private static volatile boolean ntfyMode;
    private static volatile String ntfyUrl = "";
    public static volatile int sent;
    public static volatile int received;

    private SyncClient() {}

    public static void init() {
        EXEC.scheduleWithFixedDelay(SyncClient::safeMaintain, 1, 5, TimeUnit.SECONDS);
    }

    public static void poke() {
        EXEC.execute(SyncClient::safeMaintain);
    }

    public static String status() {
        return status;
    }

    public static String lastError() {
        return lastError;
    }

    public static String randomRoomCode() {
        String chars = "abcdefghijkmnpqrstuvwxyz23456789";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 16; i++) sb.append(chars.charAt(RANDOM.nextInt(chars.length())));
        return sb.toString();
    }

    private static String describe(Throwable t) {
        StringBuilder sb = new StringBuilder();
        int n = 0;
        while (t != null && n < 3) {
            if (sb.length() > 0) sb.append(" <- ");
            sb.append(t.getClass().getSimpleName());
            if (t.getMessage() != null) sb.append(": ").append(t.getMessage());
            t = t.getCause();
            n++;
        }
        return sb.toString();
    }

    private static void safeMaintain() {
        try {
            maintain();
        } catch (Throwable t) {
            status = "error";
            lastError = describe(t);
        }
    }

    private static boolean isConnected() {
        if (ntfyMode) return ntfyActive;
        WebSocket ws = socket;
        return ws != null && !ws.isInputClosed() && !ws.isOutputClosed();
    }

    private static void maintain() throws Exception {
        CsPingConfig c = CsPingConfig.get();
        String room = c.roomCode.trim();
        String url = c.relayUrl.trim();
        if (!c.syncEnabled || room.isEmpty() || url.isEmpty()) {
            closeAll();
            connecting = false;
            activeKey = "";
            status = c.syncEnabled ? "noroom" : "off";
            return;
        }
        String key = url + "|" + room;
        if (key.equals(activeKey) && isConnected()) {
            WebSocket ws = socket;
            if (!ntfyMode && ws != null) ws.sendPing(ByteBuffer.allocate(0));
            return;
        }
        if (connecting && key.equals(activeKey)) return;
        closeAll();
        connect(url, room, key);
    }

    private static void connect(String url, String room, String key) throws Exception {
        activeKey = key;
        connecting = true;
        status = "connecting";
        aesKey = new SecretKeySpec(sha256(("csping-key-v1:" + room).getBytes(StandardCharsets.UTF_8)), "AES");
        String roomId = hex(sha256(("csping-room-v1:" + room).getBytes(StandardCharsets.UTF_8)));
        boolean customRelay = url.regionMatches(true, 0, "ws://", 0, 5) || url.regionMatches(true, 0, "wss://", 0, 6);

        if (customRelay) {
            ntfyMode = false;
            HTTP.newWebSocketBuilder()
                    .connectTimeout(Duration.ofSeconds(8))
                    .buildAsync(URI.create(url), new Listener())
                    .whenComplete((ws, err) -> {
                        connecting = false;
                        if (err != null) {
                            status = "error";
                            lastError = describe(err);
                            return;
                        }
                        socket = ws;
                        JsonObject join = new JsonObject();
                        join.addProperty("t", "join");
                        join.addProperty("room", roomId);
                        ws.sendText(join.toString(), true);
                        status = "connected";
                        lastError = "";
                    });
            return;
        }

        ntfyMode = true;
        String host = url.replaceFirst("(?i)^(https?|ntfy|wss?)://", "").replaceAll("/+$", "");
        ntfyUrl = "https://" + host + "/csping" + roomId.substring(0, 48);
        final int gen = ++generation;
        final String streamUrl = ntfyUrl + "/json";
        Thread t = new Thread(() -> {
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create(streamUrl))
                        .timeout(Duration.ofSeconds(20))
                        .header("Accept", "application/x-ndjson")
                        .GET().build();
                HttpResponse<Stream<String>> resp = HTTP.send(req, HttpResponse.BodyHandlers.ofLines());
                if (gen != generation) {
                    resp.body().close();
                    return;
                }
                if (resp.statusCode() != 200) {
                    status = "error";
                    lastError = "HTTP " + resp.statusCode();
                    resp.body().close();
                    return;
                }
                ntfyStream = resp.body();
                ntfyActive = true;
                connecting = false;
                status = "connected";
                lastError = "";
                resp.body().forEach(line -> {
                    if (gen == generation) handle(line);
                });
            } catch (Throwable e) {
                if (gen == generation) {
                    status = "error";
                    lastError = describe(e);
                }
            } finally {
                if (gen == generation) {
                    ntfyActive = false;
                    connecting = false;
                    if (!"error".equals(status)) status = "disconnected";
                }
            }
        }, "csping-ntfy");
        t.setDaemon(true);
        t.start();
    }

    private static void closeAll() {
        generation++;
        ntfyActive = false;
        Stream<String> s = ntfyStream;
        ntfyStream = null;
        if (s != null) {
            try {
                s.close();
            } catch (Exception ignored) {
            }
        }
        WebSocket ws = socket;
        socket = null;
        if (ws != null) {
            try {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye");
            } catch (Exception ignored) {
            }
        }
    }

    /** Sendet ein Marker-Event an alle Freunde im Raum (No-Op ohne Verbindung). */
    public static void send(JsonObject payload) {
        if (!isConnected()) return;
        SecretKeySpec k = aesKey;
        if (k == null) return;
        String text = payload.toString();
        boolean viaNtfy = ntfyMode;
        String url = ntfyUrl;
        WebSocket ws = socket;
        EXEC.execute(() -> {
            try {
                String d = encrypt(k, text);
                if (viaNtfy) {
                    HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                            .timeout(Duration.ofSeconds(10))
                            .header("Cache", "no")
                            .POST(HttpRequest.BodyPublishers.ofString(d))
                            .build();
                    HTTP.sendAsync(req, HttpResponse.BodyHandlers.discarding()).whenComplete((r, e) -> {
                        if (e != null) lastError = describe(e);
                        else if (r.statusCode() >= 300) lastError = "HTTP " + r.statusCode();
                        else sent++;
                    });
                } else if (ws != null) {
                    JsonObject out = new JsonObject();
                    out.addProperty("t", "msg");
                    out.addProperty("d", d);
                    ws.sendText(out.toString(), true).join();
                    sent++;
                }
            } catch (Exception e) {
                lastError = describe(e);
            }
        });
    }

    private static void handle(String raw) {
        try {
            JsonObject outer = JsonParser.parseString(raw).getAsJsonObject();
            String d;
            if (outer.has("event")) { // ntfy-Format
                if (!"message".equals(outer.get("event").getAsString())) return;
                d = outer.get("message").getAsString();
            } else { // eigener Relay
                if (!"msg".equals(outer.get("t").getAsString())) return;
                d = outer.get("d").getAsString();
            }
            JsonObject inner = JsonParser.parseString(decrypt(aesKey, d)).getAsJsonObject();
            received++;
            Minecraft.getInstance().execute(() -> MarkerManager.onRemote(inner));
        } catch (Exception ignored) {
            // falscher Schluessel / kaputte Nachricht -> ignorieren
        }
    }

    private static final class Listener implements WebSocket.Listener {
        private final StringBuilder buf = new StringBuilder();

        @Override
        public void onOpen(WebSocket ws) {
            ws.request(1);
        }

        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence data, boolean last) {
            if (buf.length() + data.length() > 16384) {
                buf.setLength(0);
            } else {
                buf.append(data);
                if (last) {
                    String s = buf.toString();
                    buf.setLength(0);
                    handle(s);
                }
            }
            ws.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket ws, int code, String reason) {
            if (socket == ws) {
                socket = null;
                status = "disconnected";
            }
            return null;
        }

        @Override
        public void onError(WebSocket ws, Throwable error) {
            if (socket == ws) {
                socket = null;
                status = "error";
                lastError = describe(error);
            }
        }
    }

    // ---- Krypto ----
    private static byte[] sha256(byte[] in) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(in);
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    private static String encrypt(SecretKeySpec key, String plain) throws Exception {
        byte[] iv = new byte[12];
        RANDOM.nextBytes(iv);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, iv));
        byte[] ct = c.doFinal(plain.getBytes(StandardCharsets.UTF_8));
        byte[] all = new byte[iv.length + ct.length];
        System.arraycopy(iv, 0, all, 0, iv.length);
        System.arraycopy(ct, 0, all, iv.length, ct.length);
        return Base64.getEncoder().encodeToString(all);
    }

    private static String decrypt(SecretKeySpec key, String b64) throws Exception {
        byte[] all = Base64.getDecoder().decode(b64);
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, all, 0, 12));
        return new String(c.doFinal(all, 12, all.length - 12), StandardCharsets.UTF_8);
    }
}
