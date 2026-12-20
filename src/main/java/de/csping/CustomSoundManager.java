package de.csping;

import org.lwjgl.stb.STBVorbis;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.libc.LibCStdlib;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.Clip;
import javax.sound.sampled.FloatControl;
import javax.sound.sampled.LineEvent;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Eigener Ping-Sound (.ogg oder .wav) aus config/csping/custom_ping.(ogg|wav).
 * Wird selbst dekodiert und direkt abgespielt -> kein Resource-Reload noetig.
 * Faellt etwas aus, wird automatisch der eingebaute Sound benutzt.
 */
public final class CustomSoundManager {
    private static final long MAX_BYTES = 5L * 1024 * 1024;
    private static final double MAX_SECONDS = 10.0;
    private static final ExecutorService EXEC = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "csping-sound");
        t.setDaemon(true);
        return t;
    });

    private static volatile byte[] pcm;
    private static volatile AudioFormat format;

    private CustomSoundManager() {}

    public static boolean isLoaded() {
        return pcm != null && format != null;
    }

    private static Path file(String ext) {
        return CsPingConfig.dir().resolve("custom_ping." + ext);
    }

    /** Kopiert die Datei nach config/csping/ und laedt sie. Gibt die Laenge in Sekunden zurueck. */
    public static double importFile(Path src) throws IOException {
        String name = src.getFileName() == null ? "" : src.getFileName().toString().toLowerCase();
        String ext = name.endsWith(".ogg") ? "ogg" : name.endsWith(".wav") ? "wav" : null;
        if (ext == null) throw new IOException("Nur .ogg oder .wav");
        if (!Files.isRegularFile(src)) throw new IOException("Datei nicht gefunden");
        if (Files.size(src) > MAX_BYTES) throw new IOException("Datei groesser als 5 MB");

        byte[] data = Files.readAllBytes(src);
        Decoded d = decode(data, ext); // wirft bei ungueltigen Dateien
        double seconds = d.pcm().length / (double) (d.format().getFrameSize() * d.format().getSampleRate());
        if (seconds > MAX_SECONDS) throw new IOException("Laenger als " + (int) MAX_SECONDS + " Sekunden");

        Files.createDirectories(CsPingConfig.dir());
        Files.deleteIfExists(file("ogg"));
        Files.deleteIfExists(file("wav"));
        Files.write(file(ext), data);
        pcm = d.pcm();
        format = d.format();
        return seconds;
    }

    public static void remove() {
        try {
            Files.deleteIfExists(file("ogg"));
            Files.deleteIfExists(file("wav"));
        } catch (IOException ignored) {
        }
        pcm = null;
        format = null;
    }

    public static void loadFromDisk() {
        pcm = null;
        format = null;
        for (String ext : new String[]{"ogg", "wav"}) {
            Path f = file(ext);
            if (!Files.isRegularFile(f)) continue;
            try {
                Decoded d = decode(Files.readAllBytes(f), ext);
                pcm = d.pcm();
                format = d.format();
                return;
            } catch (Throwable t) {
                System.err.println("[csping] Eigener Sound konnte nicht geladen werden: " + t);
            }
        }
    }

    /** @return false, wenn kein eigener Sound vorhanden ist (dann Standard-Sound abspielen). */
    public static boolean play(float volume) {
        byte[] data = pcm;
        AudioFormat f = format;
        if (data == null || f == null) return false;
        EXEC.execute(() -> {
            try {
                Clip clip = AudioSystem.getClip();
                clip.open(f, data, 0, data.length);
                if (clip.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
                    FloatControl gain = (FloatControl) clip.getControl(FloatControl.Type.MASTER_GAIN);
                    float db = (float) (20.0 * Math.log10(Math.max(volume, 0.0001f)));
                    gain.setValue(Math.max(gain.getMinimum(), Math.min(gain.getMaximum(), db)));
                }
                clip.addLineListener(e -> {
                    if (e.getType() == LineEvent.Type.STOP) clip.close();
                });
                clip.start();
            } catch (Throwable ignored) {
                // Audio-Geraet nicht verfuegbar -> still ignorieren
            }
        });
        return true;
    }

    private record Decoded(byte[] pcm, AudioFormat format) {}

    private static Decoded decode(byte[] data, String ext) throws IOException {
        return ext.equals("ogg") ? decodeOgg(data) : decodeWav(data);
    }

    private static Decoded decodeWav(byte[] data) throws IOException {
        try (AudioInputStream in = AudioSystem.getAudioInputStream(new ByteArrayInputStream(data))) {
            AudioFormat base = in.getFormat();
            AudioFormat target = new AudioFormat(AudioFormat.Encoding.PCM_SIGNED, base.getSampleRate(), 16,
                    base.getChannels(), base.getChannels() * 2, base.getSampleRate(), false);
            try (AudioInputStream conv = AudioSystem.getAudioInputStream(target, in)) {
                return new Decoded(conv.readAllBytes(), target);
            }
        } catch (javax.sound.sampled.UnsupportedAudioFileException | IllegalArgumentException e) {
            throw new IOException("Ungueltige oder nicht unterstuetzte WAV-Datei");
        }
    }

    private static Decoded decodeOgg(byte[] data) throws IOException {
        ByteBuffer buf = MemoryUtil.memAlloc(data.length);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            buf.put(data).flip();
            IntBuffer channels = stack.mallocInt(1);
            IntBuffer rate = stack.mallocInt(1);
            ShortBuffer samples = STBVorbis.stb_vorbis_decode_memory(buf, channels, rate);
            if (samples == null) throw new IOException("Ungueltige OGG-Datei");
            try {
                byte[] out = new byte[samples.remaining() * 2];
                ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(samples);
                int ch = channels.get(0);
                AudioFormat f = new AudioFormat(rate.get(0), 16, ch, true, false);
                return new Decoded(out, f);
            } finally {
                LibCStdlib.free(samples);
            }
        } finally {
            MemoryUtil.memFree(buf);
        }
    }
}
