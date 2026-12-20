package de.csping;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

public class CsPingClient implements ClientModInitializer {
    public static final String MOD_ID = "csping";

    private static final KeyMapping.Category CATEGORY =
            KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "main"));

    private static KeyMapping pingKey;
    private static KeyMapping configKey;

    @Override
    public void onInitializeClient() {
        CsPingConfig.load();

        pingKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.csping.ping", InputConstants.Type.MOUSE, GLFW.GLFW_MOUSE_BUTTON_MIDDLE, CATEGORY));
        configKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.csping.config", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_F8, CATEGORY));

        ClientLifecycleEvents.CLIENT_STARTED.register(mc -> {
            CustomTextureManager.loadFromDisk();
            CustomSoundManager.loadFromDisk();
        });

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (configKey.consumeClick()) {
                mc.setScreen(new ConfigScreen(mc.screen));
            }
            while (pingKey.consumeClick()) {
                MarkerManager.onPingKey(mc);
            }
            MarkerManager.tick(mc);
        });

        // Vanilla-Fadenkreuz ausblenden, solange ein Marker darueber liegt
        HudElementRegistry.replaceElement(VanillaHudElements.CROSSHAIR, original -> (g, dt) -> {
            if (!MarkerRenderer.coversCrosshair(g.guiWidth(), g.guiHeight(), dt.getGameTimeDeltaPartialTick(false))) {
                original.extractRenderState(g, dt);
            }
        });
        // Marker werden direkt nach dem Fadenkreuz gezeichnet (also darueber)
        HudElementRegistry.attachElementAfter(VanillaHudElements.CROSSHAIR,
                Identifier.fromNamespaceAndPath(MOD_ID, "markers"), MarkerRenderer::renderHud);

        SyncClient.init();
    }
}
