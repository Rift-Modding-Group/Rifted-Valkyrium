package org.valkyrienskies.mixin.mod.nothirium;

import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.client.compat.NothiriumWaterCompat;

@Pseudo
@Mixin(targets = "meldexun.nothirium.mc.util.ResourceSupplier", remap = false)
public abstract class MixinResourceSupplier {
    @Shadow
    @Final
    private ResourceLocation file;

    @Inject(method = "get()Ljava/lang/String;", at = @At("RETURN"), cancellable = true)
    private void addShipFluidCutouts(CallbackInfoReturnable<String> callback) {
        if (!this.file.getNamespace().equals("nothirium")) return;
        String path = this.file.getPath();
        if (!path.equals("shaders/chunk_vert.glsl") && !path.equals("shaders/chunk_frag.glsl")) return;
        callback.setReturnValue(NothiriumWaterCompat.patchShader(callback.getReturnValue(), path.equals("shaders/chunk_vert.glsl")));
    }
}
