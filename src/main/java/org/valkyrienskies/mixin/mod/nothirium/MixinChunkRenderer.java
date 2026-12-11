package org.valkyrienskies.mixin.mod.nothirium;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.valkyrienskies.mod.client.compat.NothiriumWaterCompat;

@Pseudo
@Mixin(targets = {
        "meldexun.nothirium.mc.renderer.chunk.ChunkRendererGL20",
        "meldexun.nothirium.mc.renderer.chunk.ChunkRendererGL42",
        "meldexun.nothirium.mc.renderer.chunk.ChunkRendererGL43"
}, remap = false)
public abstract class MixinChunkRenderer {
    @WrapOperation(method = "renderChunks", at = @At(value = "INVOKE", target = "Lmeldexun/renderlib/util/GLShader;use()V"))
    private void retainShipFluidCutouts(@Coerce Object shader, Operation<Void> original) {
        int source = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        original.call(shader);
        NothiriumWaterCompat.copyCutoutUniforms(source, GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM));
    }
}
