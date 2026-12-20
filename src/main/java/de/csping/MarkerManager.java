package de.csping;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Verwaltet lokale und synchronisierte Marker (nur Render-Thread). */
public final class MarkerManager {
    private static final List<Marker> MARKERS = new ArrayList<>();
    private static Marker own;
    private static long lastPlaceMs;

    private MarkerManager() {}

    public static void tick(Minecraft mc) {
        if (mc.level == null || mc.player == null) {
            clear();
            return;
        }
        long now = System.currentTimeMillis();
        MARKERS.removeIf(m -> m.expiresAt() <= now);
        if (own != null && own.expiresAt() <= now) own = null;
    }

    public static void clear() {
        MARKERS.clear();
        own = null;
    }

    public static List<Marker> visible(Minecraft mc) {
        List<Marker> out = new ArrayList<>();
        if (mc.level == null) return out;
        String dim = dimension(mc.level);
        for (Marker m : MARKERS) {
            if (m.dim.equals(dim)) out.add(m);
        }
        return out;
    }

    /** Mittelklick: neuer Marker oder (Doppelklick) Alarm. */
    public static void onPingKey(Minecraft mc) {
        LocalPlayer p = mc.player;
        Level level = mc.level;
        if (p == null || level == null) return;
        CsPingConfig cfg = CsPingConfig.get();
        long now = System.currentTimeMillis();

        if (own != null && !own.alarm && own.expiresAt() > now && now - lastPlaceMs <= cfg.doubleClickMs) {
            own.alarm = true;
            own.createdMs = now;
            own.durationMs = cfg.durationSeconds * 1000L;
            lastPlaceMs = 0;
            PingSounds.play();
            SyncClient.send(toJson("alarm", own, mc));
            return;
        }

        Vec3 t = TargetFinder.find(p, level, cfg.range);
        if (own != null) MARKERS.remove(own);
        Marker m = new Marker(UUID.randomUUID().toString(), p.getName().getString(), p.getUUID().toString(),
                dimension(level), t.x, t.y, t.z, now, cfg.durationSeconds * 1000L, false, true);
        MARKERS.add(m);
        own = m;
        lastPlaceMs = now;
        PingSounds.play();
        SyncClient.send(toJson("marker", m, mc));
    }

    /** Nachricht eines Freundes (bereits entschluesselt), laeuft auf dem Render-Thread. */
    public static void onRemote(JsonObject o) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || mc.player == null) return;
        try {
            if (CsPingConfig.get().sameServerOnly && !serverKey(mc).equals(str(o, "server"))) return;
            String senderId = str(o, "sid");
            if (senderId.equals(mc.player.getUUID().toString())) return;
            String type = str(o, "type");
            String id = str(o, "id");
            if (id.isEmpty() || id.length() > 64) return;
            long now = System.currentTimeMillis();

            if ("marker".equals(type)) {
                double x = num(o, "x"), y = num(o, "y"), z = num(o, "z");
                long dur = (long) Math.max(1000, Math.min(30000, num(o, "dur")));
                String name = str(o, "sender");
                if (name.length() > 32) name = name.substring(0, 32);
                String dim = str(o, "dim");
                if (dim.isEmpty() || dim.length() > 64) return;
                MARKERS.removeIf(m -> !m.local && m.ownerId.equals(senderId));
                MARKERS.add(new Marker(id, name, senderId, dim, x, y, z, now, dur, false, false));
                PingSounds.play();
            } else if ("alarm".equals(type)) {
                for (Marker m : MARKERS) {
                    if (!m.local && m.id.equals(id)) {
                        m.alarm = true;
                        m.createdMs = now;
                        PingSounds.play();
                        break;
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // ungueltige Nachricht -> ignorieren
        }
    }

    private static JsonObject toJson(String type, Marker m, Minecraft mc) {
        JsonObject o = new JsonObject();
        o.addProperty("type", type);
        o.addProperty("id", m.id);
        o.addProperty("sid", m.ownerId);
        o.addProperty("sender", m.ownerName);
        o.addProperty("server", serverKey(mc));
        o.addProperty("dim", m.dim);
        o.addProperty("x", m.x);
        o.addProperty("y", m.y);
        o.addProperty("z", m.z);
        o.addProperty("dur", m.durationMs);
        return o;
    }

    private static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : "";
    }

    private static double num(JsonObject o, String k) {
        double v = o.get(k).getAsDouble();
        if (!Double.isFinite(v) || Math.abs(v) > 3.0E7) throw new IllegalArgumentException();
        return v;
    }

    public static String serverKey(Minecraft mc) {
        ServerData s = mc.getCurrentServer();
        if (s == null) return "singleplayer";
        String ip = s.ip.toLowerCase(Locale.ROOT).trim();
        return ip.endsWith(":25565") ? ip.substring(0, ip.length() - 6) : ip;
    }

    /** "minecraft:overworld" aus ResourceKey[minecraft:dimension / minecraft:overworld]. */
    public static String dimension(Level level) {
        String s = level.dimension().toString();
        int i = s.indexOf(" / ");
        int j = s.lastIndexOf(']');
        return (i >= 0 && j > i) ? s.substring(i + 3, j) : s;
    }
}
