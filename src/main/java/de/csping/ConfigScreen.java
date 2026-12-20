package de.csping;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.util.tinyfd.TinyFileDialogs;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;

/** Konfigurationsbildschirm (Mod Menu oder F8) mit Live-Vorschau. */
public class ConfigScreen extends Screen {
    private record Label(Component text, int x, int y) {}

    private final Screen parent;
    private final CsPingConfig cfg = CsPingConfig.get();
    private final List<Label> labels = new ArrayList<>();
    private int tab = 0;
    private String pathInput = "";
    private String soundPathInput = "";
    private Component soundStatus = Component.empty();
    private Component textureStatus = Component.empty();
    private EditBox roomBox;
    private int syncStatusY = -1, syncStatusX = 0;

    public ConfigScreen(Screen parent) {
        super(Component.translatable("csping.config.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        labels.clear();
        syncStatusY = -1;
        int cx = width / 2;
        int tabW = 58;
        int x0 = cx - (tabW * 5 + 8) / 2;
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            Button b = Button.builder(Component.translatable("csping.config.tab." + i), btn -> {
                tab = idx;
                rebuildWidgets();
            }).bounds(x0 + i * (tabW + 2), 92, tabW, 20).build();
            b.active = tab != i;
            addRenderableWidget(b);
        }

        int L = cx - 155, R = cx + 5, W = 150;
        int y0 = 118, y1 = 140, y2 = 162, y3 = 184;

        switch (tab) {
            case 0 -> {
                addRenderableWidget(Button.builder(shapeLabel(), b -> {
                    CsPingConfig.Shape[] v = CsPingConfig.Shape.values();
                    cfg.shape = v[(cfg.shape.ordinal() + 1) % v.length];
                    b.setMessage(shapeLabel());
                }).bounds(L, y0, W, 20).build());
                addRenderableWidget(new IntSlider(R, y0, W, 20, "csping.config.size", 12, 64, cfg.markerSize, "px",
                        v -> cfg.markerSize = v));
                colorBox(L, y1, W, "csping.config.color_default", cfg.defaultColor, true);
                colorBox(R, y1, W, "csping.config.color_alarm", cfg.alarmColor, false);
                addRenderableWidget(toggle(L, y2, W, "csping.config.distance", cfg.showDistance,
                        v -> cfg.showDistance = v));
            }
            case 1 -> {
                addRenderableWidget(new IntSlider(L, y0, W, 20, "csping.config.range", 16, 256, cfg.range, "",
                        v -> cfg.range = v));
                addRenderableWidget(new IntSlider(R, y0, W, 20, "csping.config.duration", 1, 30, cfg.durationSeconds, "s",
                        v -> cfg.durationSeconds = v));
                addRenderableWidget(new IntSlider(L, y1, W, 20, "csping.config.doubleclick", 150, 1000, cfg.doubleClickMs, "ms",
                        v -> cfg.doubleClickMs = v));
                addRenderableWidget(toggle(L, y2, W, "csping.config.sound", cfg.soundEnabled, v -> cfg.soundEnabled = v));
                addRenderableWidget(new IntSlider(R, y2, W, 20, "csping.config.volume", 0, 100, cfg.soundVolume, "%",
                        v -> cfg.soundVolume = v));
            }
            case 2 -> {
                addRenderableWidget(toggle(L, y0, W, "csping.config.sync", cfg.syncEnabled, v -> {
                    cfg.syncEnabled = v;
                    CsPingConfig.save();
                    SyncClient.poke();
                }));
                syncStatusX = R;
                syncStatusY = y0 + 6;

                labels.add(new Label(Component.translatable("csping.config.room"), L, y1 + 6));
                roomBox = new EditBox(font, L + 72, y1, W - 72, 20, Component.empty());
                roomBox.setMaxLength(48);
                roomBox.setValue(cfg.roomCode);
                roomBox.setResponder(s -> cfg.roomCode = s.trim());
                addRenderableWidget(roomBox);
                addRenderableWidget(Button.builder(Component.translatable("csping.config.generate"), b -> {
                    String code = SyncClient.randomRoomCode();
                    cfg.roomCode = code;
                    roomBox.setValue(code);
                }).bounds(R, y1, W, 20).build());

                labels.add(new Label(Component.translatable("csping.config.relay"), L, y2 + 6));
                EditBox relay = new EditBox(font, L + 72, y2, 238, 20, Component.empty());
                relay.setMaxLength(200);
                relay.setValue(cfg.relayUrl);
                relay.setResponder(s -> cfg.relayUrl = s.trim());
                addRenderableWidget(relay);

                addRenderableWidget(Button.builder(Component.translatable("csping.config.connect"), b -> {
                    CsPingConfig.save();
                    SyncClient.poke();
                }).bounds(L, y3, W, 20).build());
                addRenderableWidget(toggle(R, y3, W, "csping.config.same_server", cfg.sameServerOnly,
                        v -> cfg.sameServerOnly = v));
            }
            case 3 -> {
                addRenderableWidget(Button.builder(Component.translatable("csping.config.pick"), b -> {
                    String p = pickFile();
                    if (p != null && !p.isBlank()) {
                        pathInput = p;
                        importFrom(p);
                        rebuildWidgets();
                    }
                }).bounds(L, y0, W, 20).build());
                addRenderableWidget(Button.builder(Component.translatable("csping.config.remove"), b -> {
                    CustomTextureManager.remove();
                    if (cfg.shape == CsPingConfig.Shape.CUSTOM) cfg.shape = CsPingConfig.Shape.TRIANGLE;
                    textureStatus = Component.translatable("csping.config.texture_removed");
                }).bounds(R, y0, W, 20).build());

                labels.add(new Label(Component.translatable("csping.config.path_hint"), L, y1 + 6));
                EditBox path = new EditBox(font, L, y2, 240, 20, Component.empty());
                path.setMaxLength(500);
                path.setValue(pathInput);
                path.setResponder(s -> pathInput = s);
                addRenderableWidget(path);
                addRenderableWidget(Button.builder(Component.translatable("csping.config.load"), b -> {
                    importFrom(pathInput);
                }).bounds(L + 244, y2, 66, 20).build());
                labels.add(new Label(Component.translatable("csping.config.pack_hint"), L, y3 + 6));
            }
            default -> {
                addRenderableWidget(Button.builder(Component.translatable("csping.config.pick"), b -> {
                    String p = pickSoundFile();
                    if (p != null && !p.isBlank()) {
                        soundPathInput = p;
                        importSound(p);
                        rebuildWidgets();
                    }
                }).bounds(L, y0, W, 20).build());
                addRenderableWidget(Button.builder(Component.translatable("csping.config.remove"), b -> {
                    CustomSoundManager.remove();
                    soundStatus = Component.translatable("csping.config.sound_removed");
                }).bounds(R, y0, W, 20).build());

                labels.add(new Label(Component.translatable("csping.config.sound_path_hint"), L, y1 + 6));
                EditBox spath = new EditBox(font, L, y2, 240, 20, Component.empty());
                spath.setMaxLength(500);
                spath.setValue(soundPathInput);
                spath.setResponder(s -> soundPathInput = s);
                addRenderableWidget(spath);
                addRenderableWidget(Button.builder(Component.translatable("csping.config.load"), b -> {
                    importSound(soundPathInput);
                }).bounds(L + 244, y2, 66, 20).build());

                addRenderableWidget(Button.builder(Component.translatable("csping.config.test"), b -> PingSounds.play())
                        .bounds(L, y3, W, 20).build());
                labels.add(new Label(Component.translatable("csping.config.sound_hint"), R, y3 + 6));
            }
        }

        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose())
                .bounds(cx - 100, height - 26, 200, 20).build());
    }

    private void colorBox(int x, int y, int w, String key, String value, boolean isDefault) {
        labels.add(new Label(Component.translatable(key), x, y + 6));
        EditBox box = new EditBox(font, x + 72, y, w - 72, 20, Component.empty());
        box.setMaxLength(7);
        box.setValue(value);
        box.setResponder(s -> {
            boolean ok = CsPingConfig.isValidColor(s);
            box.setTextColor(ok ? 0xFFE0E0E0 : 0xFFFF5555);
            if (ok) {
                if (isDefault) cfg.defaultColor = CsPingConfig.normalizeColor(s);
                else cfg.alarmColor = CsPingConfig.normalizeColor(s);
            }
        });
        addRenderableWidget(box);
    }

    private Button toggle(int x, int y, int w, String key, boolean initial, java.util.function.Consumer<Boolean> onChange) {
        boolean[] state = {initial};
        return Button.builder(toggleText(key, initial), b -> {
            state[0] = !state[0];
            b.setMessage(toggleText(key, state[0]));
            onChange.accept(state[0]);
        }).bounds(x, y, w, 20).build();
    }

    private Component toggleText(String key, boolean on) {
        return Component.translatable(key).append(": ").append(Component.translatable(on ? "options.on" : "options.off"));
    }

    private Component shapeLabel() {
        return Component.translatable("csping.config.shape", Component.translatable(cfg.shape.translationKey()));
    }

    private String pickFile() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer filters = stack.mallocPointer(1);
            filters.put(stack.UTF8("*.png")).flip();
            String start = System.getProperty("user.home", "") + File.separator;
            return TinyFileDialogs.tinyfd_openFileDialog("PNG", start, filters, "PNG (*.png)", false);
        } catch (Throwable t) {
            textureStatus = Component.translatable("csping.config.texture_err", String.valueOf(t.getMessage()));
            return null;
        }
    }

    private String pickSoundFile() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            PointerBuffer filters = stack.mallocPointer(2);
            filters.put(stack.UTF8("*.ogg")).put(stack.UTF8("*.wav")).flip();
            String start = System.getProperty("user.home", "") + File.separator;
            return TinyFileDialogs.tinyfd_openFileDialog("Sound", start, filters, "OGG / WAV", false);
        } catch (Throwable t) {
            soundStatus = Component.translatable("csping.config.texture_err", String.valueOf(t.getMessage()));
            return null;
        }
    }

    private void importSound(String rawPath) {
        try {
            String p = rawPath.trim();
            if (p.length() > 1 && p.startsWith("\"") && p.endsWith("\"")) p = p.substring(1, p.length() - 1);
            double sec = CustomSoundManager.importFile(Path.of(p));
            soundStatus = Component.translatable("csping.config.sound_ok", String.format("%.1f", sec));
            PingSounds.play();
        } catch (Throwable e) {
            soundStatus = Component.translatable("csping.config.texture_err", String.valueOf(e.getMessage()));
        }
    }

    private void importFrom(String rawPath) {
        try {
            String p = rawPath.trim();
            if (p.length() > 1 && p.startsWith("\"") && p.endsWith("\"")) p = p.substring(1, p.length() - 1);
            String[] dim = CustomTextureManager.importFile(Path.of(p));
            cfg.shape = CsPingConfig.Shape.CUSTOM;
            textureStatus = Component.translatable("csping.config.texture_ok", dim[0], dim[1]);
        } catch (Exception e) {
            textureStatus = Component.translatable("csping.config.texture_err", String.valueOf(e.getMessage()));
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(g, mouseX, mouseY, partialTick);
        int cx = width / 2;
        g.text(font, title, cx - font.width(title) / 2, 8, 0xFFFFFFFF, true);

        // Live-Vorschau
        int px = cx - 155, pw = 310, py = 22, ph = 62;
        g.fill(px, py, px + pw, py + ph, 0xAA10141A);
        g.outline(px, py, pw, ph, 0xFF555555);
        int size = Math.min(cfg.markerSize, ph - 20);
        String dist = cfg.showDistance ? "42 m" : null;
        MarkerRenderer.drawMarker(g, cfg.shape, px + pw / 4, py + ph / 2 - 4, size, 0xFF000000 | cfg.defaultRgb(), dist);
        MarkerRenderer.drawMarker(g, cfg.shape, px + 3 * pw / 4, py + ph / 2 - 4, size, 0xFF000000 | cfg.alarmRgb(), dist);
        Component a = Component.translatable("csping.config.preview.default");
        Component b = Component.translatable("csping.config.preview.alarm");
        g.text(font, a, px + 4, py + 4, 0xFFAAAAAA, false);
        g.text(font, b, px + pw / 2 + 4, py + 4, 0xFFAAAAAA, false);

        for (Label l : labels) {
            g.text(font, l.text(), l.x(), l.y(), 0xFFCCCCCC, false);
        }
        if (syncStatusY >= 0) {
            String st = SyncClient.status();
            int color = switch (st) {
                case "connected" -> 0xFF55FF55;
                case "error" -> 0xFFFF5555;
                case "connecting" -> 0xFFFFFF55;
                default -> 0xFFCCCCCC;
            };
            Component c = Component.translatable("csping.config.status", Component.translatable("csping.sync.status." + st));
            g.text(font, c, syncStatusX, syncStatusY, color, false);
        }
        if (tab == 2) {
            String err = SyncClient.lastError();
            if (!err.isEmpty() && !SyncClient.status().equals("connected")) {
                int ly = 206;
                for (var line : font.split(Component.literal(err), 310)) {
                    g.text(font, line, cx - 155, ly, 0xFFFF8888, false);
                    ly += 10;
                    if (ly > 226) break;
                }
            } else {
                g.text(font, Component.translatable("csping.config.counters", SyncClient.sent, SyncClient.received),
                        cx - 155, 208, 0xFFAAAAAA, false);
            }
        }
        if (tab == 3 && !textureStatus.getString().isEmpty()) {
            g.text(font, textureStatus, cx - 155, 208, 0xFFFFFF88, false);
        }
        if (tab == 4 && !soundStatus.getString().isEmpty()) {
            g.text(font, soundStatus, cx - 155, 208, 0xFFFFFF88, false);
        }
    }

    @Override
    public void removed() {
        CsPingConfig.save();
        SyncClient.poke();
    }

    @Override
    public void onClose() {
        minecraft.setScreen(parent);
    }

    private static final class IntSlider extends AbstractSliderButton {
        private final String key;
        private final int min, max;
        private final String suffix;
        private final IntConsumer onChange;

        IntSlider(int x, int y, int w, int h, String key, int min, int max, int value, String suffix, IntConsumer onChange) {
            super(x, y, w, h, Component.empty(), (value - min) / (double) (max - min));
            this.key = key;
            this.min = min;
            this.max = max;
            this.suffix = suffix;
            this.onChange = onChange;
            updateMessage();
        }

        private int current() {
            return min + (int) Math.round(value * (max - min));
        }

        @Override
        protected void updateMessage() {
            if (key == null) return;
            setMessage(Component.translatable(key).append(": " + current() + suffix));
        }

        @Override
        protected void applyValue() {
            onChange.accept(current());
        }
    }
}
