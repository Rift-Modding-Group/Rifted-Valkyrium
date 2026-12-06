package org.valkyrienskies.mixin.tileentity;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.entity.Entity;
import net.minecraft.entity.MoverType;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityPiston;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.Vec3d;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.capability.VSCapabilityRegistry;
import org.valkyrienskies.mod.common.capability.anchored_mount.IShipAnchoredMount;
import org.valkyrienskies.mod.common.capability.anchored_mount.ImplCapabilityShipAnchoredMount;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import valkyrienwarfare.api.TransformType;

//mostly to allow pistons to push entities pegged to ships
@Mixin(TileEntityPiston.class)
public class MixinTileEntityPiston {
    @Unique
    @Nullable
    private PhysicsObject pushingShip;

    @WrapMethod(method = "moveCollidedEntities")
    private void pushEntitiesInShipSpace(float progress, @NotNull Operation<Void> original) {
        TileEntity piston = (TileEntity) (Object) this;
        this.pushingShip = ValkyrienUtils.getPhysoManagingBlock(piston.getWorld(), piston.getPos()).orElse(null);
        try {
            original.call(progress);
        }
        catch (RuntimeException | Error failure) {
            this.pushingShip = null;
            throw failure;
        }
        this.pushingShip = null;
    }

    @Unique
    private boolean movesWithPiston(@NotNull Entity entity) {
        if (this.pushingShip == null || !ImplCapabilityShipAnchoredMount.allowsCollisionsAndGravity(entity.getClass())) return false;
        IShipAnchoredMount anchor = entity.getCapability(VSCapabilityRegistry.VS_SHIP_ANCHORED_MOUNT, null);
        return anchor != null && anchor.isAnchoredToShip()
                && ValkyrienUtils.getPhysoManagingBlock(entity.world, anchor.getLocalAnchorBlock()).orElse(null) == this.pushingShip;
    }

    @WrapOperation(
            method = {"moveCollidedEntities", "fixEntityWithinPistonBase"},
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/entity/Entity;getEntityBoundingBox()Lnet/minecraft/util/math/AxisAlignedBB;"
            )
    )
    private AxisAlignedBB getEntityBoundsInPistonSpace(@NotNull Entity entity, @NotNull Operation<AxisAlignedBB> original) {
        AxisAlignedBB bounds = original.call(entity);
        if (!this.movesWithPiston(entity)) return bounds;
        IShipAnchoredMount anchor = entity.getCapability(VSCapabilityRegistry.VS_SHIP_ANCHORED_MOUNT, null);
        if (anchor == null || anchor.isTickingInShipSpace()) return bounds;
        Vec3d local = anchor.getLocalMountPos();
        return bounds.offset(local.x - entity.posX, local.y - entity.posY, local.z - entity.posZ);
    }

    @WrapOperation(
            method = {"moveCollidedEntities", "fixEntityWithinPistonBase"},
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/entity/Entity;move(Lnet/minecraft/entity/MoverType;DDD)V"
            )
    )
    private void moveEntityWithPiston(
            @NotNull Entity entity, @NotNull MoverType type, double x, double y, double z,
            @NotNull Operation<Void> original
    ) {
        if (this.movesWithPiston(entity)) {
            IShipAnchoredMount anchor = entity.getCapability(VSCapabilityRegistry.VS_SHIP_ANCHORED_MOUNT, null);
            if (anchor != null && !anchor.isTickingInShipSpace()) {
                ImplCapabilityShipAnchoredMount.tickAlignedEntity(
                        entity, this.pushingShip, anchor,
                        () -> original.call(entity, type, x, y, z), false
                );
                return;
            }
        }
        original.call(entity, type, x, y, z);
    }

    @Unique
    private boolean setSlimeVelocity(@NotNull Entity entity, int axis, double value) {
        if (!this.movesWithPiston(entity)) return false;
        IShipAnchoredMount anchor = entity.getCapability(VSCapabilityRegistry.VS_SHIP_ANCHORED_MOUNT, null);
        if (anchor == null || anchor.isTickingInShipSpace()) return false;

        Vector3d velocity = new Vector3d(entity.motionX, entity.motionY, entity.motionZ);
        this.pushingShip.getShipTransform().transformDirection(velocity, TransformType.GLOBAL_TO_SUBSPACE);
        switch (axis) {
            case 0 -> velocity.x = value;
            case 1 -> velocity.y = value;
            case 2 -> velocity.z = value;
            default -> throw new IllegalArgumentException("Unknown piston axis: " + axis);
        }
        this.pushingShip.getShipTransform().transformDirection(velocity, TransformType.SUBSPACE_TO_GLOBAL);
        entity.motionX = velocity.x;
        entity.motionY = velocity.y;
        entity.motionZ = velocity.z;
        return true;
    }

    @WrapOperation(method = "moveCollidedEntities", at = @At(value = "FIELD", target = "Lnet/minecraft/entity/Entity;motionX:D"))
    private void setSlimeVelocityX(@NotNull Entity entity, double value, @NotNull Operation<Void> original) {
        if (!this.setSlimeVelocity(entity, 0, value)) original.call(entity, value);
    }

    @WrapOperation(method = "moveCollidedEntities", at = @At(value = "FIELD", target = "Lnet/minecraft/entity/Entity;motionY:D"))
    private void setSlimeVelocityY(@NotNull Entity entity, double value, @NotNull Operation<Void> original) {
        if (!this.setSlimeVelocity(entity, 1, value)) original.call(entity, value);
    }

    @WrapOperation(method = "moveCollidedEntities", at = @At(value = "FIELD", target = "Lnet/minecraft/entity/Entity;motionZ:D"))
    private void setSlimeVelocityZ(@NotNull Entity entity, double value, @NotNull Operation<Void> original) {
        if (!this.setSlimeVelocity(entity, 2, value)) original.call(entity, value);
    }
}