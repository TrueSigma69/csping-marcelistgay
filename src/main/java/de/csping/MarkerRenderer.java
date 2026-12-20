package de.csping;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/**
 * Zeichnet Marker als HUD-Overlay (Projektion Welt -> Bildschirm per Blickwinkel + FOV).
 * Sichtbar auch durch Waende; ausserhalb des Bildes werden sie an den Rand geklemmt.
 * Hinweis: Die Projektion nutzt die Spielerperspektive (3rd-Person-Kamera wird nicht beruecksichtigt).
 */
public final class MarkerRenderer {
    private MarkerRenderer() {}

    private record Cam(Vec3 eye, Vec3 fwd, Vec3 right, Vec3 up, double tan, double aspect) {}

    private record Proj(int x, int y, boolean onScreen, double dist) {}

    private static Cam cam(Minecraft mc, LocalPlayer player, float pt, int w, int h) {
        Vec3 eye = player.getEyePosition(pt);
        Vec3 fwd = player.getViewVector(pt);
        double yaw = Math.toRadians(player.getViewYRot(pt));
        Vec3 right = new Vec3(-Math.cos(yaw), 0, -Math.sin(yaw));
        Vec3 up = right.cross(fwd);
        double tan = Math.tan(Math.toRadians(mc.options.fov().get()) / 2.0);
        return new Cam(eye, fwd, right, up, tan, (double) w / (double) h);
    }

    private static Proj project(Cam c, Marker m, int w, int h) {
        Vec3 rel = new Vec3(m.x - c.eye().x, m.y - c.eye().y, m.z - c.eye().z);
        double dz = rel.dot(c.fwd()), dx = rel.dot(c.right()), dy = rel.dot(c.up());
        double nx, ny;
        if (dz > 0.05) {
            nx = dx / (dz * c.tan() * c.aspect());
            ny = dy / (dz * c.tan());
        } else {
            double len = Math.hypot(dx, dy);
            if (len < 1.0E-4) { dx = 0; dy = -1; len = 1; }
            nx = dx / len * 10;
            ny = dy / len * 10;
        }
        double s = Math.max(Math.abs(nx) / 0.92, Math.abs(ny) / 0.88);
        boolean on = dz > 0.05 && s <= 1;
        if (s > 1) { nx /= s; ny /= s; }
        return new Proj((int) (w / 2.0 + nx * w / 2.0), (int) (h / 2.0 - ny * h / 2.0), on, rel.length());
    }

    /** true, wenn ein Marker das Vanilla-Fadenkreuz in der Bildmitte verdeckt -> Fadenkreuz wird ausgeblendet. */
    public static boolean coversCrosshair(int w, int h, float pt) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return false;
        List<Marker> list = MarkerManager.visible(mc);
        if (list.isEmpty()) return false;
        CsPingConfig cfg = CsPingConfig.get();
        Cam c = cam(mc, player, pt, w, h);
        long now = System.currentTimeMillis();
        int reach = (int) (cfg.markerSize * 0.65) + 4;
        for (Marker m : list) {
            if (m.expiresAt() <= now) continue;
            Proj p = project(c, m, w, h);
            if (p.onScreen() && Math.abs(p.x() - w / 2) <= reach && Math.abs(p.y() - h / 2) <= reach) return true;
        }
        return false;
    }

    public static void renderHud(GuiGraphicsExtractor g, DeltaTracker dt) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) return;
        List<Marker> list = MarkerManager.visible(mc);
        if (list.isEmpty()) return;

        CsPingConfig cfg = CsPingConfig.get();
        float pt = dt.getGameTimeDeltaPartialTick(false);
        int w = g.guiWidth(), h = g.guiHeight();
        Cam c = cam(mc, player, pt, w, h);
        long now = System.currentTimeMillis();

        for (Marker m : list) {
            long remaining = m.expiresAt() - now;
            if (remaining <= 0) continue;
            Proj p = project(c, m, w, h);

            float alpha = remaining < 1000 ? remaining / 1000f : 1f;
            int rgb = m.alarm ? cfg.alarmRgb() : cfg.defaultRgb();
            int size = cfg.markerSize;
            if (m.alarm) size = (int) (size * (1.0 + 0.12 * Math.sin(now / 120.0)));
            int argb = (Math.max(8, (int) (alpha * 255)) << 24) | rgb;

            String dist = cfg.showDistance ? (int) p.dist() + " m" : null;
            String label;
            if (!m.local) label = dist != null ? m.ownerName + " · " + dist : m.ownerName;
            else label = dist;

            drawMarker(g, cfg.shape, p.x(), p.y(), size, argb, label);
        }
    }

    /** Wird auch von der Live-Vorschau im Config-Screen benutzt. */
    public static void drawMarker(GuiGraphicsExtractor g, CsPingConfig.Shape shape, int cx, int cy,
                                  int size, int argb, String label) {
        Font font = Minecraft.getInstance().font;
        int alphaBits = argb & 0xFF000000;

        if (shape == CsPingConfig.Shape.CUSTOM) {
            g.blit(RenderPipelines.GUI_TEXTURED, CustomTextureManager.textureId(),
                    cx - size / 2, cy - size / 2, 0f, 0f, size, size,
                    CustomTextureManager.texWidth(), CustomTextureManager.texHeight(),
                    CustomTextureManager.texWidth(), CustomTextureManager.texHeight());
        } else {
            int black = alphaBits;
            int[][] offs = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
            for (int[] o : offs) fillShape(g, shape, cx + o[0], cy + o[1], size, black);
            fillShape(g, shape, cx, cy, size, argb);
            if (shape == CsPingConfig.Shape.TRIANGLE && size >= 16) {
                float sc = size / 28f;
                int tw = font.width("!");
                g.pose().pushMatrix();
                g.pose().translate((float) cx, cy - size / 2f + size * 0.40f);
                g.pose().scale(sc, sc);
                g.text(font, "!", -tw / 2, 0, alphaBits | 0x000000, false);
                g.pose().popMatrix();
            }
        }

        if (label != null && !label.isEmpty()) {
            int tw = font.width(label);
            g.text(font, label, cx - tw / 2, cy + size / 2 + 4, alphaBits | 0xFFFFFF, true);
        }
    }

    private static void fillShape(GuiGraphicsExtractor g, CsPingConfig.Shape shape, int cx, int cy, int size, int c) {
        switch (shape) {
            case TRIANGLE -> {
                int top = cy - size / 2;
                for (int r = 0; r < size; r++) {
                    int half = (int) Math.round((r + 1) * (size / 2.0) / size);
                    g.fill(cx - half, top + r, cx + half, top + r + 1, c);
                }
            }
            case DIAMOND -> {
                int half = size / 2;
                for (int dy = -half; dy <= half; dy++) {
                    int wd = half - Math.abs(dy);
                    g.fill(cx - wd, cy + dy, cx + wd + 1, cy + dy + 1, c);
                }
            }
            case CIRCLE -> {
                int r = size / 2;
                int rin = r - Math.max(2, size / 8);
                for (int dy = -r; dy <= r; dy++) {
                    int xo = (int) Math.round(Math.sqrt(Math.max(0, r * r - dy * dy)));
                    if (Math.abs(dy) < rin) {
                        int xi = (int) Math.round(Math.sqrt(Math.max(0, rin * rin - dy * dy)));
                        g.fill(cx - xo, cy + dy, cx - xi, cy + dy + 1, c);
                        g.fill(cx + xi, cy + dy, cx + xo, cy + dy + 1, c);
                    } else {
                        g.fill(cx - xo, cy + dy, cx + xo, cy + dy + 1, c);
                    }
                }
                int t = Math.max(1, size / 14);
                g.fill(cx - rin, cy - t / 2, cx - rin / 2, cy - t / 2 + t, c);
                g.fill(cx + rin / 2, cy - t / 2, cx + rin, cy - t / 2 + t, c);
                g.fill(cx - t / 2, cy - rin, cx - t / 2 + t, cy - rin / 2, c);
                g.fill(cx - t / 2, cy + rin / 2, cx - t / 2 + t, cy + rin, c);
                g.fill(cx - t, cy - t, cx + t + 1, cy + t + 1, c);
            }
            case CHEVRON -> {
                int wd = size, hh = size * 3 / 5, t = Math.max(3, size / 5);
                int top = cy - hh / 2;
                for (int i = 0; i < hh; i++) {
                    int hw = wd / 2 - i * (wd / 2) / hh;
                    g.fill(cx - hw, top + i, cx - hw + t, top + i + 1, c);
                    g.fill(cx + hw - t, top + i, cx + hw, top + i + 1, c);
                }
            }
            default -> {
            }
        }
    }
}
