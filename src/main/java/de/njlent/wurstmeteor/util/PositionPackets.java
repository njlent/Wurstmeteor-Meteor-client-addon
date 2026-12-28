package de.njlent.wurstmeteor.util;

import meteordevelopment.meteorclient.MeteorClient;
import net.minecraft.client.Minecraft;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;

public final class PositionPackets {
    private PositionPackets() {
    }

    /** Tells the server that the player is in the air, the given distance above the real position. */
    public static void sendOffset(double yOffset) {
        sendOffset(yOffset, false);
    }

    private static void sendOffset(double yOffset, boolean onGround) {
        Minecraft mc = MeteorClient.mc;
        if (mc.player == null || mc.getConnection() == null) return;

        mc.getConnection().send(new ServerboundMovePlayerPacket.Pos(
            mc.player.getX(),
            mc.player.getY() + yOffset,
            mc.player.getZ(),
            onGround,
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

    /**
     * Resets the fall distance and also the falling speed on the server, by landing and jumping again without damage.
     * The server simulates the fall of players that stand on something it doesn't know about. The player gets faster and
     * faster and touches blocks further and further below, although the position is set back every tick.
     */
    public static void resetFall() {
        sendOffset(0.0);
        sendOffset(0.01);
        sendOffset(0.0, true);
        sendOffset(0.01);
    }
}
