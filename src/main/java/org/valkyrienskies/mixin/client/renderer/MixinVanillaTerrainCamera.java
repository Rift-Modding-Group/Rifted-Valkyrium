package org.valkyrienskies.mixin.client.renderer;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.client.renderer.RenderGlobal;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Slice;

@Mixin(RenderGlobal.class)
public abstract class MixinVanillaTerrainCamera {
    @ModifyExpressionValue(
            method = "setupTerrain",
            slice = @Slice(from = @At(value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/ChunkRenderContainer;initialize(DDD)V")),
            at = {
                    @At(value = "FIELD", target = "Lnet/minecraft/entity/Entity;posX:D"),
                    @At(value = "FIELD", target = "Lnet/minecraft/entity/Entity;posY:D"),
                    @At(value = "FIELD", target = "Lnet/minecraft/entity/Entity;posZ:D")
            },
            require = 6,
            allow = 6
    )
    private static double stabilizeTerrainCameraPosition(double coordinate) {
        // Compare at 1/4096-block precision while retaining the exact rendering camera position.
        return Math.rint(coordinate * 4096D) / 4096D;
    }
}
