package de.njlent.wurstmeteor.mixin;

import io.netty.channel.ChannelFutureListener;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundClientTickEndPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Connection.class)
public abstract class ConnectionMixin {
    @Unique
    private boolean wurstmeteor$sentPositionThisTick;

    // Since Minecraft 26.3, servers disconnect players who send more than one position packet per client tick.
    // Modules like MaceDmg need several, so end the client tick early whenever another one is about to be sent.
    @Inject(method = "doSendPacket(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;Z)V", at = @At("HEAD"))
    private void wurstmeteor$separatePositionPackets(Packet<?> packet, ChannelFutureListener listener, boolean flush, CallbackInfo ci) {
        if (packet instanceof ServerboundClientTickEndPacket) {
            wurstmeteor$sentPositionThisTick = false;
            return;
        }

        if (!(packet instanceof ServerboundMovePlayerPacket move) || !move.hasPosition()) return;

        if (wurstmeteor$sentPositionThisTick) sendPacket(ServerboundClientTickEndPacket.INSTANCE, null, false);
        wurstmeteor$sentPositionThisTick = true;
    }

    @Shadow
    private void sendPacket(Packet<?> packet, ChannelFutureListener listener, boolean flush) {
    }
}
