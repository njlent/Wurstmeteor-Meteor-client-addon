package de.njlent.wurstmeteor.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import de.njlent.wurstmeteor.modules.misc.ChestSearchModule;
import meteordevelopment.meteorclient.renderer.Renderer3D;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.systems.modules.render.StorageESP;
import meteordevelopment.meteorclient.utils.render.color.Color;
import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = StorageESP.class, remap = false)
public abstract class StorageESPMixin {
    @Shadow
    @Final
    private Color lineColor;

    @Shadow
    @Final
    private Color sideColor;

    @Inject(method = "getBlockEntityColor", at = @At("TAIL"))
    private void wurstmeteor$recolorRecorded(BlockEntity blockEntity, CallbackInfo ci) {
        Color color = Modules.get().get(ChestSearchModule.class).getStorageColor(blockEntity.getBlockPos());
        if (color == null) return;

        int fillOpacity = sideColor.a;
        lineColor.set(color);
        sideColor.set(color).a(fillOpacity);
    }

    @WrapWithCondition(method = "onRender", at = @At(value = "INVOKE", target = "Lmeteordevelopment/meteorclient/renderer/Renderer3D;line(DDDDDDLmeteordevelopment/meteorclient/utils/render/color/Color;)V"))
    private boolean wurstmeteor$hideRecordedTracers(Renderer3D renderer, double x1, double y1, double z1, double x2, double y2, double z2, Color color, @Local BlockEntity blockEntity) {
        return !Modules.get().get(ChestSearchModule.class).hidesTracer(blockEntity.getBlockPos());
    }
}
