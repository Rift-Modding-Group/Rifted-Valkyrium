package org.valkyrienskies.mixin.entity;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import net.minecraft.block.material.Material;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.common.capability.VSCapabilityRegistry;
import org.valkyrienskies.mod.common.ValkyrienSkiesMod;
import org.valkyrienskies.mod.common.capability.anchored_mount.IShipAnchoredMount;
import org.valkyrienskies.mod.common.capability.anchored_mount.ImplCapabilityShipAnchoredMount;
import org.valkyrienskies.mod.common.capability.entity_ship_draggable.IEntityShipDraggable;
import org.valkyrienskies.mod.common.ships.pathfinding.ShipPath;
import org.valkyrienskies.mod.common.ships.pathfinding.ShipPathfinder;
import org.valkyrienskies.mod.common.ships.ShipData;
import org.valkyrienskies.mod.common.ships.entity_interaction.EntityDraggable;
import org.valkyrienskies.mod.common.network.MessageShipBedRespawn;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import valkyrienwarfare.api.TransformType;

@Mixin(EntityLivingBase.class)
public class MixinEntityLivingBase {
    @Shadow
    protected int newPosRotationIncrements;

    @Inject(method = "getLook", at = @At("HEAD"), cancellable = true)
    private void usePlayerCameraDirection(float partialTicks, @NotNull CallbackInfoReturnable<Vec3d> callback) {
        if ((Object) this instanceof EntityPlayer player) {
            callback.setReturnValue(ValkyrienUtils.getPlayerLook(player, partialTicks));
        }
    }

    @WrapOperation(method = "attemptTeleport", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;isBlockLoaded(Lnet/minecraft/util/math/BlockPos;)Z"))
    private boolean findShipTeleportLanding(
            @NotNull World world, @NotNull BlockPos target, @NotNull Operation<Boolean> original,
            @Share("teleportLanding") @NotNull LocalRef<ShipPath.Waypoint> landing
    ) {
        if (!original.call(world, target)) return false;
        if (world.isRemote) return true;
        EntityLivingBase entity = (EntityLivingBase) (Object) this;
        ShipPathfinder.TeleportResult result = ShipPathfinder.findTeleportLanding(entity, entity.getPositionVector());
        if (!result.handled()) return true;
        landing.set(result.landing());
        return result.landing() != null;
    }

    @WrapOperation(method = "attemptTeleport", at = @At(value = "INVOKE", target = "Lnet/minecraft/block/material/Material;blocksMovement()Z"))
    private boolean useShipTeleportLanding(
            @NotNull Material material, @NotNull Operation<Boolean> original,
            @Share("teleportLanding") @NotNull LocalRef<ShipPath.Waypoint> landing
    ) {
        ShipPath.Waypoint destination = landing.get();
        if (destination == null) return original.call(material);
        EntityLivingBase entity = (EntityLivingBase) (Object) this;
        entity.posY = destination.worldPosition(entity.width).y;
        return true;
    }

    @WrapOperation(method = "attemptTeleport", at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/EntityLivingBase;setPositionAndUpdate(DDD)V"))
    private void placePlayerBeforeShipTeleportSync(
            @NotNull EntityLivingBase entity, double x, double y, double z, @NotNull Operation<Void> original
    ) {
        if (entity instanceof EntityPlayerMP) entity.setPosition(x, y, z);
        else original.call(entity, x, y, z);
    }

    @Inject(method = "attemptTeleport", at = @At("RETURN"))
    private void updateShipAfterTeleport(
            @NotNull CallbackInfoReturnable<Boolean> callback,
            @Share("teleportLanding") @NotNull LocalRef<ShipPath.Waypoint> landing
    ) {
        EntityLivingBase entity = (EntityLivingBase) (Object) this;
        if (entity.world.isRemote) return;
        ShipPath.Waypoint destination = landing.get();
        ShipData ship = null;
        if (callback.getReturnValueZ()) {
            EntityDraggable.clearShipTracking(entity);
            if (destination != null && destination.ship() != null) {
                ship = destination.ship();
                EntityDraggable.startTrackingShip(entity, ship);
            }
        }
        else if (entity instanceof EntityPlayerMP) ship = EntityDraggable.getActiveShip(entity);
        if (entity instanceof EntityPlayerMP player) {
            Vector3d position = new Vector3d(player.posX, player.posY, player.posZ);
            if (ship != null) {
                ValkyrienSkiesMod.physWrapperNetwork.sendTo(new MessageShipBedRespawn(
                        player.dimension, ship.getUuid(), position, ship.getShipTransform()), player);
            }
            player.setPositionAndUpdate(position.x, position.y, position.z);
            IEntityShipDraggable draggable = player.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
            if (ship != null && draggable != null) {
                ship.getShipTransform().transformPosition(position, TransformType.GLOBAL_TO_SUBSPACE);
                draggable.setPendingShipPosition(ship.getUuid(), position, true);
            }
        }
    }

    /**
     * Gives death experience the same moving frame as the entity before the orb enters the world.
     */
    @WrapOperation(
            method = "onDeathUpdate",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/World;spawnEntity(Lnet/minecraft/entity/Entity;)Z"
            )
    )
    private boolean spawnDeathExperienceOnShip(
            World world,
            Entity spawnedEntity,
            Operation<Boolean> original
    ) {
        if (!world.isRemote && spawnedEntity instanceof EntityXPOrb) {
            EntityDraggable.copyShipTracking((EntityLivingBase) (Object) this, spawnedEntity);
        }
        return original.call(world, spawnedEntity);
    }

    @WrapOperation(method = "onLivingUpdate", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/entity/EntityLivingBase;collideWithNearbyEntities()V"))
    private void collideWithWorldEntities(@NotNull EntityLivingBase entity, @NotNull Operation<Void> original) {
        if (!entity.world.isRemote && ImplCapabilityShipAnchoredMount.allowsCollisionsAndGravity(entity.getClass())) {
            IShipAnchoredMount anchor = entity.getCapability(VSCapabilityRegistry.VS_SHIP_ANCHORED_MOUNT, null);
            if (anchor != null && anchor.isTickingInShipSpace()) {
                PhysicsObject ship = ValkyrienUtils.getPhysoManagingBlock(entity.world, anchor.getLocalAnchorBlock()).orElse(null);
                if (ship != null) {
                    ImplCapabilityShipAnchoredMount.collideInWorldSpace(entity, ship, anchor, () -> original.call(entity));
                    return;
                }
            }
        }
        original.call(entity);
    }

    @Inject(method = "onLivingUpdate", at = @At("HEAD"))
    private void suppressVanillaLerpDuringShipLocalMovement(CallbackInfo callbackInfo) {
        EntityLivingBase entity = (EntityLivingBase) (Object) this;
        if (EntityDraggable.isUsingShipLocalMovement(entity)) {
            this.newPosRotationIncrements = 0;
        }
    }

    /**
     * This mixin allows players to breathe underwater when they're in an air pocket.
     */
    @Inject(method = "canBreatheUnderwater", at = @At("HEAD"), cancellable = true)
    private void onPreCanBreatheUnderwater(CallbackInfoReturnable<Boolean> cir) {
        EntityLivingBase thisEntity = (EntityLivingBase) ((Object) this);
        IEntityShipDraggable entityShipDraggable = thisEntity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (entityShipDraggable == null || !entityShipDraggable.getInAirPocket()) return;

        cir.setReturnValue(true);
    }

    /**
     * Selects a ship-local exit and places the rider in the ship's current frame.
     */
    @Inject(method = "dismountEntity", at = @At("HEAD"), cancellable = true)
    private void dismountFromShipAnchoredSeat(@Nullable Entity mountedEntity, @NotNull CallbackInfo ci) {
        EntityLivingBase thisEntity = (EntityLivingBase) (Object) this;
        if (thisEntity.world.isRemote || mountedEntity == null) return;

        IShipAnchoredMount anchoredMount = mountedEntity.getCapability(VSCapabilityRegistry.VS_SHIP_ANCHORED_MOUNT, null);
        if (anchoredMount == null || (!anchoredMount.isAnchoredToShip() && !anchoredMount.tryAnchorMount(mountedEntity))) return;

        BlockPos localAnchorBlock = anchoredMount.getLocalAnchorBlock();
        World world = mountedEntity.world;
        PhysicsObject mountedShip = ValkyrienUtils.getPhysoManagingBlock(world, localAnchorBlock).orElse(null);
        if (mountedShip == null) return;

        //vanilla dismount, but ship friendly for anchored entities
        Vec3d localMountPosition = anchoredMount.getLocalMountPos();
        double riderY = localMountPosition.y + mountedEntity.getMountedYOffset() + thisEntity.getYOffset();
        Vec3d localDismountPos = localMountPosition.add(0D, mountedEntity.height, 0D);
        EnumFacing forward = mountedEntity.getAdjustedHorizontalFacing();
        if (forward != null) {
            EnumFacing sideways = forward.rotateY();
            int[][] offsets = {{0, 1}, {0, -1}, {-1, 1}, {-1, -1}, {1, 1}, {1, -1}, {-1, 0}, {1, 0}, {0, 1}};
            double centerX = Math.floor(localMountPosition.x) + 0.5D;
            double centerZ = Math.floor(localMountPosition.z) + 0.5D;
            double halfWidth = thisEntity.width / 2D;
            AxisAlignedBB riderBounds = new AxisAlignedBB(
                    centerX - halfWidth, localMountPosition.y, centerZ - halfWidth,
                    centerX + halfWidth, Math.floor(localMountPosition.y) + thisEntity.height, centerZ + halfWidth
            );

            for (int[] offset : offsets) {
                double offsetX = forward.getXOffset() * offset[0] + sideways.getXOffset() * offset[1];
                double offsetZ = forward.getZOffset() * offset[0] + sideways.getZOffset() * offset[1];
                double x = centerX + offsetX;
                double z = centerZ + offsetZ;
                AxisAlignedBB candidateBounds = riderBounds.offset(offsetX, 0D, offsetZ);
                if (!world.collidesWithAnyBlock(candidateBounds)) {
                    BlockPos supportingBlock = new BlockPos(x, riderY, z);
                    if (world.getBlockState(supportingBlock).isSideSolid(world, supportingBlock, EnumFacing.UP)) {
                        localDismountPos = new Vec3d(x, riderY + 1D, z);
                        break;
                    }

                    supportingBlock = new BlockPos(x, riderY - 1D, z);
                    if (world.getBlockState(supportingBlock).isSideSolid(world, supportingBlock, EnumFacing.UP)
                            || world.getBlockState(supportingBlock).getMaterial() == Material.WATER
                    ) {
                        localDismountPos = new Vec3d(x, riderY + 1D, z);
                    }
                }
                else {
                    BlockPos supportingBlock = new BlockPos(x, riderY + 1D, z);
                    if (!world.collidesWithAnyBlock(candidateBounds.offset(0D, 1D, 0D))
                            && world.getBlockState(supportingBlock).isSideSolid(world, supportingBlock, EnumFacing.UP)
                    ) {
                        localDismountPos = new Vec3d(x, riderY + 2D, z);
                    }
                }
            }
        }

        Vector3d dismountPos = new Vector3d(localDismountPos.x, localDismountPos.y, localDismountPos.z);
        mountedShip.getShipTransform().transformPosition(dismountPos, TransformType.SUBSPACE_TO_GLOBAL);

        thisEntity.motionX = 0D;
        thisEntity.motionY = 0D;
        thisEntity.motionZ = 0D;
        thisEntity.fallDistance = 0f;
        EntityDraggable.applyDismountOrientation(thisEntity, mountedShip.getShipTransform());
        if (thisEntity instanceof EntityPlayerMP player) {
            ValkyrienSkiesMod.physWrapperNetwork.sendTo(
                    new MessageShipBedRespawn(player.dimension, mountedShip.getUuid(), dismountPos, mountedShip.getShipTransform()),
                    player
            );
            player.setPosition(dismountPos.x, dismountPos.y, dismountPos.z);
        }
        else thisEntity.setPositionAndUpdate(dismountPos.x, dismountPos.y, dismountPos.z);
        thisEntity.prevPosX = thisEntity.lastTickPosX = dismountPos.x;
        thisEntity.prevPosY = thisEntity.lastTickPosY = dismountPos.y;
        thisEntity.prevPosZ = thisEntity.lastTickPosZ = dismountPos.z;

        IEntityShipDraggable draggable = thisEntity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (draggable != null) {
            draggable.clearPendingShipPosition();
            if (draggable.getShipLocalMovementData() != null) draggable.getShipLocalMovementData().clear();
            draggable.setLastTouchedShip(mountedShip.getShipData());
            draggable.setTicksSinceTouchedShip(0);
            draggable.setTicksPartOfGround(0);
            draggable.setAddedLinearVelocity(new Vector3d());
            draggable.setAddedYawVelocity(0);
        }
        ci.cancel();
    }
}
