package de.njlent.wurstmeteor.mixin;

import de.njlent.wurstmeteor.modules.misc.AutoDisenchantModule;
import de.njlent.wurstmeteor.modules.misc.ChestSearchModule;
import de.njlent.wurstmeteor.modules.misc.EnchantmentHelperModule;
import meteordevelopment.meteorclient.systems.modules.Modules;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.GrindstoneScreen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.world.inventory.AbstractContainerMenu;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(AbstractContainerScreen.class)
public abstract class AbstractContainerScreenMixin extends Screen {
    @Shadow
    @Final
    protected int imageWidth;

    @Shadow
    @Final
    protected AbstractContainerMenu menu;

    @Shadow
    protected int leftPos;

    @Shadow
    protected int topPos;

    protected AbstractContainerScreenMixin(Component title) {
        super(title);
    }

    @Inject(method = "init", at = @At("TAIL"))
    private void wurstmeteor$addButtons(CallbackInfo ci) {
        if (Modules.get() == null) return;

        if ((Object) this instanceof GrindstoneScreen screen) {
            Button button = Modules.get().get(AutoDisenchantModule.class).createButton(screen, leftPos + imageWidth, topPos);
            if (button != null) addRenderableWidget(button);
        }

        Button scan = Modules.get().get(ChestSearchModule.class).createScanButton(menu, leftPos + imageWidth, topPos);
        if (scan != null) addRenderableWidget(scan);
    }

    @Inject(method = "extractSlots", at = @At("TAIL"))
    private void wurstmeteor$highlightSlots(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        if (Modules.get() != null) Modules.get().get(ChestSearchModule.class).renderContainer(graphics, menu, leftPos, topPos);
    }

    @Inject(method = "extractRenderState", at = @At("TAIL"))
    private void wurstmeteor$renderEnchantmentHelper(GuiGraphicsExtractor context, CallbackInfo ci) {
        if (Modules.get() == null) return;

        EnchantmentHelperModule module = Modules.get().get(EnchantmentHelperModule.class);
        if (module == null || !module.isActive()) return;

        module.renderPanel((AbstractContainerScreen<?>) (Object) this, context, context.mouseX(), context.mouseY());
    }

    @Inject(method = "mouseClicked", at = @At("HEAD"), cancellable = true)
    private void wurstmeteor$clickEnchantmentHelper(MouseButtonEvent event, boolean doubleClick, CallbackInfoReturnable<Boolean> cir) {
        if (Modules.get() == null) return;

        EnchantmentHelperModule module = Modules.get().get(EnchantmentHelperModule.class);
        if (module == null || !module.isActive()) return;

        if (module.handlePanelClick((AbstractContainerScreen<?>) (Object) this, event.x(), event.y(), event.button())) {
            cir.setReturnValue(true);
        }
    }
}
