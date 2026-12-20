package de.csping;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Pattern;

/** Alle Einstellungen, gespeichert in config/csping.json. */
public class CsPingConfig {
    public enum Shape {
        TRIANGLE, DIAMOND, CIRCLE, CHEVRON, CUSTOM;

        public String translationKey() {
            return "csping.shape." + name().toLowerCase(Locale.ROOT);
        }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Pattern HEX = Pattern.compile("^#?[0-9a-fA-F]{6}$");
    private static CsPingConfig instance;

    public Shape shape = Shape.TRIANGLE;
    public String defaultColor = "#FFD83A";
    public String alarmColor = "#FF2A2A";
    public int markerSize = 28;
    public boolean showDistance = true;
    public int range = 128;
    public int durationSeconds = 6;
    public int doubleClickMs = 400;
    public boolean soundEnabled = true;
    public int soundVolume = 80; // Prozent

    public boolean syncEnabled = false;
    public String roomCode = "";
    public String relayUrl = "ntfy.sh";
    public boolean sameServerOnly = false;

    public static synchronized CsPingConfig get() {
        if (instance == null) {
            load();
        }
        return instance;
    }

    public static Path path() {
        return FabricLoader.getInstance().getConfigDir().resolve("csping.json");
    }

    public static Path dir() {
        return FabricLoader.getInstance().getConfigDir().resolve("csping");
    }

    public static synchronized void load() {
        CsPingConfig loaded = null;
        Path p = path();
        if (Files.isRegularFile(p)) {
            try (Reader r = Files.newBufferedReader(p)) {
                loaded = GSON.fromJson(r, CsPingConfig.class);
            } catch (Exception e) {
                System.err.println("[csping] Config konnte nicht gelesen werden: " + e);
            }
        }
        instance = loaded != null ? loaded : new CsPingConfig();
        instance.sanitize();
        save();
    }

    public static synchronized void save() {
        if (instance == null) return;
        instance.sanitize();
        try {
            Files.createDirectories(path().getParent());
            try (Writer w = Files.newBufferedWriter(path())) {
                GSON.toJson(instance, w);
            }
        } catch (IOException e) {
            System.err.println("[csping] Config konnte nicht gespeichert werden: " + e);
        }
    }

    private void sanitize() {
        if (shape == null) shape = Shape.TRIANGLE;
        if (!isValidColor(defaultColor)) defaultColor = "#FFD83A";
        if (!isValidColor(alarmColor)) alarmColor = "#FF2A2A";
        defaultColor = normalizeColor(defaultColor);
        alarmColor = normalizeColor(alarmColor);
        markerSize = clamp(markerSize, 12, 64);
        range = clamp(range, 16, 256);
        durationSeconds = clamp(durationSeconds, 1, 30);
        doubleClickMs = clamp(doubleClickMs, 150, 1000);
        soundVolume = clamp(soundVolume, 0, 100);
        if (roomCode == null) roomCode = "";
        if (relayUrl == null || relayUrl.isBlank() || relayUrl.equals("ws://localhost:8787")) relayUrl = "ntfy.sh";
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }

    public static boolean isValidColor(String s) {
        return s != null && HEX.matcher(s.trim()).matches();
    }

    public static String normalizeColor(String s) {
        String t = s.trim();
        if (t.startsWith("#")) t = t.substring(1);
        return "#" + t.toUpperCase(Locale.ROOT);
    }

    public int defaultRgb() {
        return parse(defaultColor);
    }

    public int alarmRgb() {
        return parse(alarmColor);
    }

    private static int parse(String s) {
        try {
            return Integer.parseInt(s.replace("#", ""), 16) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            return 0xFFFFFF;
        }
    }
}
