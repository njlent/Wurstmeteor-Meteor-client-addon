package de.njlent.wurstmeteor.util;

import meteordevelopment.meteorclient.MeteorClient;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class HitboxUtils {
    private HitboxUtils() {
    }

    // The server checks reach from the eyes to the closest point of the hitbox, not between entity positions.
    public static double distanceToSqr(Entity entity) {
        Vec3 eyes = MeteorClient.mc.player.getEyePosition();
        AABB box = entity.getBoundingBox();

        double x = Math.clamp(eyes.x, box.minX, box.maxX);
        double y = Math.clamp(eyes.y, box.minY, box.maxY);
        double z = Math.clamp(eyes.z, box.minZ, box.maxZ);
        return eyes.distanceToSqr(x, y, z);
    }
}
