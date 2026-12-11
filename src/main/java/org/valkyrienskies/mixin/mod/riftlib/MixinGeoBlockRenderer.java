package org.valkyrienskies.mixin.mod.riftlib;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.jetbrains.annotations.NotNull;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.ships.ship_world.ShipLighting;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;

//apply ocean ambient to the local sky component while retaining block and emissive light when on a ship
@Pseudo
@Mixin(targets = "anightdazingzoroark.riftlib.renderers.geo.GeoBlockRenderer", remap = false)
public abstract class MixinGeoBlockRenderer {
    @WrapOperation(
            method = "render",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/World;getCombinedLight(Lnet/minecraft/util/math/BlockPos;I)I",
                    remap = true
            )
    )
    private int useShipAmbientLight(@NotNull World world, @NotNull BlockPos pos, int minimumLight, Operation<Integer> original) {
        int light = original.call(world, pos, minimumLight);
        PhysicsObject ship = ValkyrienUtils.getPhysoManagingBlock(world, pos).orElse(null);
        if (ship == null) return light;
        int ambient = ShipLighting.getWorldLight(world, ship, new Vector3d(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5));
        return ShipLighting.attenuateSkyLight(light, ambient >> 20 & 15);
    }
}
