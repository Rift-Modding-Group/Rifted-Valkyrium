package org.valkyrienskies.mixin.client.particle;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.particle.Particle;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.world.World;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.valkyrienskies.mod.common.ships.ship_world.IPhysObjectWorld;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.util.TransformedAABB;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import valkyrienwarfare.api.TransformType;

import java.util.ArrayList;
import java.util.List;

/**
 * Adds nearby ship block collision boxes to world-space particle movement checks.
 */
@Mixin(Particle.class)
public abstract class MixinParticle {
    @WrapOperation(
            method = "move",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/World;getCollisionBoxes(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/AxisAlignedBB;)Ljava/util/List;"
            )
    )
    @NotNull
    private List<AxisAlignedBB> addShipCollisionBoxes(
            @NotNull World world, @Nullable Entity entity, @NotNull AxisAlignedBB queryBox,
            @NotNull Operation<List<AxisAlignedBB>> original
    ) {
        List<AxisAlignedBB> boxes = original.call(world, entity, queryBox);
        IPhysObjectWorld physObjectWorld = ValkyrienUtils.getPhysObjWorld(world);
        if (physObjectWorld == null) return boxes;

        List<AxisAlignedBB> combinedBoxes = null;
        for (PhysicsObject ship : physObjectWorld.getAllLoadedPhysObj()) {
            AxisAlignedBB shipBounds = ship.getShipBB();
            if (shipBounds == null || !queryBox.intersects(shipBounds)) continue;

            ShipTransform transform = ship.getShipTransformationManager().getRenderTransform();
            AxisAlignedBB localQuery = new TransformedAABB(
                    queryBox, transform, TransformType.GLOBAL_TO_SUBSPACE
            ).getEnclosedAABB();
            List<AxisAlignedBB> localBoxes = world.getCollisionBoxes(null, localQuery);
            if (localBoxes.isEmpty()) continue;

            if (combinedBoxes == null) combinedBoxes = new ArrayList<>(boxes);
            for (AxisAlignedBB localBox : localBoxes) {
                combinedBoxes.add(
                        new TransformedAABB(localBox, transform, TransformType.SUBSPACE_TO_GLOBAL).getEnclosedAABB()
                );
            }
        }
        return combinedBoxes == null ? boxes : combinedBoxes;
    }
}
