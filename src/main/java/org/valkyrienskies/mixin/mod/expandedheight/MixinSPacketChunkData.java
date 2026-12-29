package org.valkyrienskies.mixin.mod.expandedheight;

import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.server.SPacketChunkData;
import net.minecraft.world.chunk.Chunk;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.common.compat.WorldHeightCompat;
import org.valkyrienskies.mod.common.ships.chunk_claims.ShipChunkAllocator;

@Mixin(SPacketChunkData.class)
public abstract class MixinSPacketChunkData {
    @Inject(method = "extractChunkData", at = @At("RETURN"))
    private void vs$updateShipSectionMask(
            @NotNull PacketBuffer buffer, @NotNull Chunk chunk, boolean skylight,
            int sections, @NotNull CallbackInfoReturnable<Integer> callback
    ) {
        if (!ShipChunkAllocator.isChunkInShipyard(chunk.x, chunk.z)) return;
        WorldHeightCompat.updateFirstSectionMask(buffer, chunk, ((SPacketChunkData) (Object) this).isFullChunk());
    }
}
