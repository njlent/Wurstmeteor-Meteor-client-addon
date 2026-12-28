package de.njlent.wurstmeteor.mixin;

import de.njlent.wurstmeteor.modules.combat.ArrowDmgModule;
import de.njlent.wurstmeteor.modules.combat.MaceDmgModule;
import de.njlent.wurstmeteor.modules.misc.AntiDropModule;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MultiPlayerGameMode.class)
public class MultiPlayerGameModeMixin {
    @Inject(method = "attack", at = @At("TAIL"))
    private void wurstmeteor$afterAttack(Player player, Entity entity, CallbackInfo ci) {
        if (Modules.get() == null) return;

        MaceDmgModule maceDmg = Modules.get().get(MaceDmgModule.class);
        if (maceDmg != null && maceDmg.isActive()) maceDmg.afterAttack();
    }

    @Inject(method = "releaseUsingItem", at = @At("HEAD"))
    private void wurstmeteor$beforeReleaseUsingItem(Player player, CallbackInfo ci) {
        if (Modules.get() == null) return;

        ArrowDmgModule arrowDmg = Modules.get().get(ArrowDmgModule.class);
        if (arrowDmg != null && arrowDmg.isActive()) arrowDmg.onReleaseUsingItem();
    }

    @Inject(method = "handleContainerInput", at = @At("HEAD"), cancellable = true)
    private void wurstmeteor$blockProtectedThrow(int containerId, int slotId, int button, ContainerInput input, Player player, CallbackInfo ci) {
        if (input != ContainerInput.THROW || player == null || Modules.get() == null) return;

        AntiDropModule antiDrop = Modules.get().get(AntiDropModule.class);
        if (antiDrop == null || !antiDrop.isActive()) return;

        AbstractContainerMenu menu = player.containerMenu;
        if (menu == null || menu.containerId != containerId) return;
        if (slotId < 0 || slotId >= menu.slots.size()) {
            ItemStack carried = menu.getCarried();
            if (antiDrop.shouldBlock(carried)) {
                antiDrop.warnBlocked(carried);
                ci.cancel();
            }

            return;
        }

        Slot slot = menu.slots.get(slotId);
        if (antiDrop.shouldBlock(slot.getItem())) {
            antiDrop.warnBlocked(slot.getItem());
            ci.cancel();
        }
    }

    // Vanilla removes the stack locally before sending the packet, so blocking only the packet would desync the inventory.
    @Inject(method = "dropItem", at = @At("HEAD"), cancellable = true)
    private void wurstmeteor$blockProtectedHotbarDrop(LocalPlayer player, boolean fullStack, CallbackInfo ci) {
        if (player == null || Modules.get() == null) return;

        AntiDropModule antiDrop = Modules.get().get(AntiDropModule.class);
        if (antiDrop == null || !antiDrop.isActive()) return;

        ItemStack held = player.getMainHandItem();
        if (antiDrop.shouldBlock(held)) {
            antiDrop.warnBlocked(held);
            ci.cancel();
        }
    }

    @Inject(method = "handleCreativeModeItemDrop", at = @At("HEAD"), cancellable = true)
    private void wurstmeteor$blockProtectedCreativeDrop(ItemStack itemStack, CallbackInfo ci) {
        if (Modules.get() == null) return;

        AntiDropModule antiDrop = Modules.get().get(AntiDropModule.class);
        if (antiDrop == null || !antiDrop.isActive()) return;

        if (antiDrop.shouldBlock(itemStack)) {
            antiDrop.warnBlocked(itemStack);
            ci.cancel();
        }
    }
}
