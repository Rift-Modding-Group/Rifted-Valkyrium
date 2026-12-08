package org.valkyrienskies.mixin.mod.securitycraft;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.compat.SecurityCraftCompat;

@Pseudo
@Mixin(targets = "net.geforcemods.securitycraft.network.server.MountCamera$Handler", remap = false)
public abstract class MixinMountCamera {
    @NotNull
    @WrapOperation(
            method = "lambda$onMessage$0",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/World;getBlockState(Lnet/minecraft/util/math/BlockPos;)Lnet/minecraft/block/state/IBlockState;",
                    remap = true
            )
    )
    private static IBlockState loadShipCameraBlockState(
            @NotNull World world, @NotNull BlockPos pos, @NotNull Operation<IBlockState> original,
            @Local EntityPlayerMP player
    ) {
        if (player.isSpectator() || !SecurityCraftCompat.ensureShipCameraAvailable(world, pos)) {
            return Blocks.AIR.getDefaultState();
        }
        return original.call(world, pos);
    }
}
