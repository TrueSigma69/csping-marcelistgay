package de.csping;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Laedt config/csping/custom_marker.png dynamisch; Fallback: Resource-Pack-Textur. */
public final class CustomTextureManager {
    public static final Identifier DYNAMIC_ID = Identifier.fromNamespaceAndPath("csping", "dynamic/custom_marker");
    public static final Identifier PACK_ID = Identifier.fromNamespaceAndPath("csping", "textures/gui/custom_marker.png");
    private static final long MAX_BYTES = 5L * 1024 * 1024;

    private static boolean loaded;
    private static int width = 64, height = 64;

    private CustomTextureManager() {}

    public static Path file() {
        return CsPingConfig.dir().resolve("custom_marker.png");
    }

    public static Identifier textureId() {
        return loaded ? DYNAMIC_ID : PACK_ID;
    }

    public static int texWidth() {
        return loaded ? width : 64;
    }

    public static int texHeight() {
        return loaded ? height : 64;
    }

    public static boolean hasCustomFile() {
        return loaded;
    }

    /** Kopiert die gewaehlte PNG nach config/csping/ und laedt sie sofort. */
    public static String[] importFile(Path src) throws IOException {
        String name = src.getFileName() == null ? "" : src.getFileName().toString().toLowerCase();
        if (!name.endsWith(".png")) throw new IOException("Nur .png-Dateien");
        if (!Files.isRegularFile(src)) throw new IOException("Datei nicht gefunden");
        if (Files.size(src) > MAX_BYTES) throw new IOException("Datei groesser als 5 MB");

        int w, h;
        try (InputStream in = Files.newInputStream(src); NativeImage test = NativeImage.read(in)) {
            w = test.getWidth();
            h = test.getHeight();
        }
        if (w > 1024 || h > 1024) throw new IOException("Maximal 1024x1024 Pixel");

        Files.createDirectories(file().getParent());
        Files.copy(src, file(), StandardCopyOption.REPLACE_EXISTING);
        loadFromDisk();
        return new String[]{String.valueOf(w), String.valueOf(h)};
    }

    public static void remove() {
        try {
            Files.deleteIfExists(file());
        } catch (IOException ignored) {
        }
        run(CustomTextureManager::unload);
    }

    public static void loadFromDisk() {
        run(() -> {
            unload();
            Path f = file();
            if (!Files.isRegularFile(f)) return;
            try (InputStream in = Files.newInputStream(f)) {
                NativeImage img = NativeImage.read(in);
                width = img.getWidth();
                height = img.getHeight();
                DynamicTexture tex = new DynamicTexture(() -> "csping custom marker", img);
                Minecraft.getInstance().getTextureManager().register(DYNAMIC_ID, tex);
                tex.upload();
                loaded = true;
            } catch (Exception e) {
                System.err.println("[csping] Eigene Textur konnte nicht geladen werden: " + e);
            }
        });
    }

    private static void unload() {
        if (loaded) {
            Minecraft.getInstance().getTextureManager().release(DYNAMIC_ID);
            loaded = false;
        }
    }

    private static void run(Runnable r) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.isSameThread()) r.run();
        else mc.execute(r);
    }
}
