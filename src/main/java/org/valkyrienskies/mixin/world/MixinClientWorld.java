package org.valkyrienskies.mixin.world;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.common.config.VSConfig;
import org.valkyrienskies.mod.client.render.ShipDynamicLighting;
import org.valkyrienskies.mod.fixes.FixAccurateRain;

import java.util.HashMap;
import java.util.Map;

/**
 * This class contains the mixins for the World class that are client side only.
 */
@Mixin(World.class)
public class MixinClientWorld {
    /**
     * Cache to fix lag from the {@link VSConfig#accurateRain} setting.
     */
    private final Map<BlockPos, BlockPos> precipitationHeightCache = new HashMap<>();

    @Inject(method = "tick", at = @At("HEAD"))
    private void onPreTick(CallbackInfo ci) {
        precipitationHeightCache.clear();
    }

    /**
     * This is easier to have as an overwrite because there's less laggy hackery to be done then :P
     *
     * @author DaPorkchop_, rubydesic
     */
    @SideOnly(Side.CLIENT)
    @Overwrite
    public BlockPos getPrecipitationHeight(BlockPos input) {
        final World thisAsWorld = (World) ((Object) this);;
        final BlockPos originalHeight = thisAsWorld.getChunk(input).getPrecipitationHeight(input);

        // Only do accurate rain on client side
        if (thisAsWorld.isRemote) {
            // Try to use the precipitationHeightCache
            if (precipitationHeightCache.containsKey(input)) {
                final BlockPos cached = precipitationHeightCache.get(input);
                if (cached != null) {
                    return cached;
                }
            }
            final BlockPos rainPosWithShips = FixAccurateRain.getRainPosFromShips(thisAsWorld, originalHeight);
            precipitationHeightCache.put(input, rainPosWithShips);
            return rainPosWithShips;
        } else {
            precipitationHeightCache.put(input, originalHeight);
            return originalHeight;
        }
    }


    @SideOnly(Side.CLIENT)
    @Inject(method = "getCombinedLight(Lnet/minecraft/util/math/BlockPos;I)I", at = @At("HEAD"), cancellable = true)
    private void preGetCombinedLight(@NotNull BlockPos pos, int lightValue, @NotNull CallbackInfoReturnable<Integer> callback) {
        try {
            int light = ShipDynamicLighting.getWorldCombinedLight((World) (Object) this, pos, lightValue);
            if (light >= 0) callback.setReturnValue(light);
        }
        catch (Exception e) {
            System.err.println("Something just went wrong here, getting default light value instead!");
            e.printStackTrace();
        }
    }
}
