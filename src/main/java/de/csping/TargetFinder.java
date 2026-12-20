package de.csping;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

/** Zielpunkt per schrittweiser Abtastung (kein Raycast). */
public final class TargetFinder {
    private static final double STEP = 0.5;

    private TargetFinder() {}

    public static Vec3 find(LocalPlayer player, Level level, double range) {
        Vec3 eye = player.getEyePosition(1.0f);
        Vec3 dir = player.getLookAngle();
        for (double d = STEP; d <= range; d += STEP) {
            Vec3 pos = eye.add(dir.scale(d));
            if (!level.getBlockState(BlockPos.containing(pos)).isAir()) {
                return pos;
            }
        }
        return eye.add(dir.scale(range));
    }
}
