package de.njlent.wurstmeteor.util;

import meteordevelopment.meteorclient.MeteorClient;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

public final class PositionPackets {
    private PositionPackets() {
    }

    /** Tells the server that the player is in the air, the given distance above the real position. */
    public static void sendOffset(double yOffset) {
        Minecraft mc = MeteorClient.mc;
        if (mc.player == null || mc.getConnection() == null) return;

        mc.getConnection().send(new ServerboundMovePlayerPacket.Pos(
            mc.player.getX(),
            mc.player.getY() + yOffset,
            mc.player.getZ(),
            false,
            mc.player.horizontalCollision
        ));
    }

    /**
     * Makes the server forget how far the player has fallen, so that the next packet on the ground deals no fall damage.
     * The server resets the fall distance whenever the player moves up, so it has to know the current position already.
     */
    public static void resetFallDistance() {
        sendOffset(0.01);
        sendOffset(0.0);
    }
}
