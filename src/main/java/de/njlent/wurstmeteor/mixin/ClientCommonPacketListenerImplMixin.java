package de.njlent.wurstmeteor.mixin;

import de.njlent.wurstmeteor.modules.misc.KickForensicsModule;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.DisconnectionDetails;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientCommonPacketListenerImpl.class)
public abstract class ClientCommonPacketListenerImplMixin {
    // Meteor deactivates all modules when the world is unloaded, so this has to run before that.
    @Inject(method = "onDisconnect", at = @At("HEAD"))
    private void wurstmeteor$reportKick(DisconnectionDetails details, CallbackInfo ci) {
        if (Modules.get() != null) Modules.get().get(KickForensicsModule.class).onDisconnected(details.reason());
    }
}
