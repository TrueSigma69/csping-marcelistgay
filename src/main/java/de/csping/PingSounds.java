package de.csping;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;

public final class PingSounds {
    public static final Identifier ID = Identifier.fromNamespaceAndPath("csping", "ping");
    // Bewusst nicht in die Registry eingetragen: so bleibt die Mod auf Vanilla-Servern unsichtbar.
    private static final SoundEvent PING = SoundEvent.createVariableRangeEvent(ID);

    private PingSounds() {}

    public static void play() {
        CsPingConfig cfg = CsPingConfig.get();
        if (!cfg.soundEnabled || cfg.soundVolume <= 0) return;
        Minecraft mc = Minecraft.getInstance();
        if (CustomSoundManager.isLoaded()) {
            float master = mc.options.getSoundSourceVolume(SoundSource.MASTER);
            if (CustomSoundManager.play(cfg.soundVolume / 100f * master)) return;
        }
        mc.getSoundManager().play(SimpleSoundInstance.forUI(PING, 1.0f, cfg.soundVolume / 100f));
    }
}
