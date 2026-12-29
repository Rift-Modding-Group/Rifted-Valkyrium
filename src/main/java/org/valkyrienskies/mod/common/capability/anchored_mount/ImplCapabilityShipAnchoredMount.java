package org.valkyrienskies.mod.common.capability.anchored_mount;

import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.math.MathHelper;
import org.joml.Vector3d;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.valkyrienskies.mod.common.capability.VSCapabilityRegistry;
import org.valkyrienskies.mod.common.util.TransformedAABB;
import org.valkyrienskies.mod.common.entity.EntityMountable;
import org.valkyrienskies.mod.common.capability.entity_ship_draggable.ShipLocalEntityMovementData;
import org.valkyrienskies.mod.common.ships.ShipData;
import org.valkyrienskies.mod.common.ships.entity_interaction.EntityDraggable;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import org.valkyrienskies.mod.common.util.multithreaded.CalledFromWrongThreadException;
import valkyrienwarfare.api.TransformType;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

public class ImplCapabilityShipAnchoredMount implements IShipAnchoredMount {
    private static volatile AlignmentRegistry alignment = new AlignmentRegistry(Map.of());

    //-----static helpers for dealing with aligned entities-----
    public static synchronized void registerAlignedEntity(@NotNull Class<? extends Entity> entityClass, boolean allowCollisionsAndGravity) {
        // Publish a fresh registry so previously resolved subclasses inherit registration changes.
        Map<Class<? extends Entity>, Boolean> registrations = new HashMap<>(alignment.registrations);
        registrations.put(Objects.requireNonNull(entityClass, "entityClass"), allowCollisionsAndGravity);
        alignment = new AlignmentRegistry(Map.copyOf(registrations));
    }

    public static boolean allowsCollisionsAndGravity(@NotNull Class<? extends Entity> entityClass) {
        return Boolean.TRUE.equals(alignment.get(entityClass));
    }

    public static boolean isAlignedEntity(@NotNull Class<? extends Entity> entityClass) {
        return alignment.get(entityClass) != null;
    }

    /**
     * Runs the vanilla tick against ship blocks, then restores the entity to the world.
     * */
    public static void tickAlignedEntity(
            @NotNull Entity entity, @NotNull PhysicsObject ship,
            @NotNull IShipAnchoredMount anchor, @NotNull Runnable tick
    ) {
        tickAlignedEntity(entity, ship, anchor, tick, true);
    }

    public static void tickAlignedEntity(
            @NotNull Entity entity, @NotNull PhysicsObject ship,
            @NotNull IShipAnchoredMount anchor, @NotNull Runnable tick, boolean resetTickHistory
    ) {
        ShipTransform transform = ship.getShipTransformationManager().getCurrentTickTransform();
        ShipTransform previousTransform = ship.getPrevTickShipTransform();
        Vec3d position = anchor.getLocalMountPos();
        transformPose(entity, transform, previousTransform, TransformType.GLOBAL_TO_SUBSPACE);
        entity.setPosition(position.x, position.y, position.z);
        if (resetTickHistory) {
            entity.prevPosX = entity.lastTickPosX = position.x;
            entity.prevPosY = entity.lastTickPosY = position.y;
            entity.prevPosZ = entity.lastTickPosZ = position.z;
        }
        anchor.setTickingInShipSpace(true);
        try {
            tick.run();
        }
        catch (RuntimeException | Error failure) {
            anchor.setTickingInShipSpace(false);
            transformPose(entity, transform, previousTransform, TransformType.SUBSPACE_TO_GLOBAL);
            throw failure;
        }
        anchor.setTickingInShipSpace(false);
        Vec3d movedPosition = new Vec3d(entity.posX, entity.posY, entity.posZ);
        anchor.setAnchorMountData(movedPosition, new BlockPos(movedPosition));
        boolean remainsOnShip = intersectsShipBounds(ship.getShipData(), entity.getEntityBoundingBox());
        transformPose(entity, transform, previousTransform, TransformType.SUBSPACE_TO_GLOBAL);
        if (!remainsOnShip) {
            Vec3d previousWorldPosition = previousTransform.transform(movedPosition, TransformType.SUBSPACE_TO_GLOBAL);
            entity.motionX += entity.posX - previousWorldPosition.x;
            entity.motionY += entity.posY - previousWorldPosition.y;
            entity.motionZ += entity.posZ - previousWorldPosition.z;
            detachEntity(entity, anchor, transform);
            entity.isAirBorne = true;
            entity.velocityChanged = true;
        }
    }

    private static boolean intersectsShipBounds(@NotNull ShipData ship, @NotNull AxisAlignedBB entityBounds) {
        AxisAlignedBB bounds = ship.shipBounds;
        if (bounds == null) {
            // Retain alignment until the server updates tracking when local bounds are unavailable.
            if (ship.getBlockPositions() == null) return true;
            bounds = ship.getBlockPositions().makeAABB();
            if (bounds != null) bounds = bounds.expand(1D, 1D, 1D);
        }
        return bounds != null && bounds.grow(0.001D).intersects(entityBounds);
    }

    public static void transformPose(
            @NotNull Entity entity, @NotNull ShipTransform transform,
            @NotNull ShipTransform previousTransform, @NotNull TransformType direction
    ) {
        Vec3d position = transform.transform(new Vec3d(entity.posX, entity.posY, entity.posZ), direction);
        Vec3d previousPosition = previousTransform.transform(new Vec3d(entity.prevPosX, entity.prevPosY, entity.prevPosZ), direction);
        Vec3d lastTickPosition = previousTransform.transform(new Vec3d(entity.lastTickPosX, entity.lastTickPosY, entity.lastTickPosZ), direction);
        Vector3d velocity = new Vector3d(entity.motionX, entity.motionY, entity.motionZ);
        transform.transformDirection(velocity, direction);
        entity.setPosition(position.x, position.y, position.z);
        entity.prevPosX = previousPosition.x;
        entity.prevPosY = previousPosition.y;
        entity.prevPosZ = previousPosition.z;
        entity.lastTickPosX = lastTickPosition.x;
        entity.lastTickPosY = lastTickPosition.y;
        entity.lastTickPosZ = lastTickPosition.z;
        entity.motionX = velocity.x;
        entity.motionY = velocity.y;
        entity.motionZ = velocity.z;
    }

    @Nullable
    public static AxisAlignedBB getCollisionBoxInShipSpace(
            @Nullable AxisAlignedBB box, @Nullable Entity movingEntity, @NotNull Entity collisionEntity
    ) {
        if (box == null || movingEntity == null) return box;
        IShipAnchoredMount anchor = getAlignedMount(movingEntity);
        if (anchor == null || !anchor.isTickingInShipSpace()) return box;
        IShipAnchoredMount otherAnchor = getAlignedMount(collisionEntity);
        if (otherAnchor != null && otherAnchor.isTickingInShipSpace()) return box;
        PhysicsObject ship = ValkyrienUtils.getPhysoManagingBlock(movingEntity.world, anchor.getLocalAnchorBlock()).orElse(null);
        if (ship == null) return box;
        if (otherAnchor != null && otherAnchor.isAnchoredToShip()) {
            PhysicsObject otherShip = ValkyrienUtils.getPhysoManagingBlock(collisionEntity.world, otherAnchor.getLocalAnchorBlock()).orElse(null);
            if (otherShip == ship) {
                Vec3d local = otherAnchor.getLocalMountPos();
                return box.offset(local.x - collisionEntity.posX, local.y - collisionEntity.posY, local.z - collisionEntity.posZ);
            }
        }
        return new TransformedAABB(box, ship.getShipTransformationManager().getCurrentTickTransform(), TransformType.GLOBAL_TO_SUBSPACE).getEnclosedAABB();
    }

    public static void collideInWorldSpace(
            @NotNull Entity entity, @NotNull PhysicsObject ship,
            @NotNull IShipAnchoredMount anchor, @NotNull Runnable collision
    ) {
        ShipTransform transform = ship.getShipTransformationManager().getCurrentTickTransform();
        ShipTransform previousTransform = ship.getPrevTickShipTransform();
        Vec3d localPosition = entity.getPositionVector();
        AxisAlignedBB localBounds = entity.getEntityBoundingBox();
        transformPose(entity, transform, previousTransform, TransformType.SUBSPACE_TO_GLOBAL);
        Vec3d worldPosition = entity.getPositionVector();
        anchor.setTickingInShipSpace(false);
        try {
            collision.run();
        }
        catch (RuntimeException | Error failure) {
            restoreCollisionFrame(entity, transform, previousTransform, localPosition, worldPosition, localBounds);
            anchor.setTickingInShipSpace(true);
            throw failure;
        }
        restoreCollisionFrame(entity, transform, previousTransform, localPosition, worldPosition, localBounds);
        anchor.setTickingInShipSpace(true);
    }

    /**
     * Restores exact local geometry and applies only movement performed during world-space collisions.
     * */
    private static void restoreCollisionFrame(
            @NotNull Entity entity, @NotNull ShipTransform transform,
            @NotNull ShipTransform previousTransform, @NotNull Vec3d localPosition,
            @NotNull Vec3d worldPosition, @NotNull AxisAlignedBB localBounds
    ) {
        Vec3d movement = transform.rotate(entity.getPositionVector().subtract(worldPosition), TransformType.GLOBAL_TO_SUBSPACE);
        transformPose(entity, transform, previousTransform, TransformType.GLOBAL_TO_SUBSPACE);
        entity.setPosition(localPosition.x + movement.x, localPosition.y + movement.y, localPosition.z + movement.z);
        if (movement.x == 0D && movement.y == 0D && movement.z == 0D) entity.setEntityBoundingBox(localBounds);
        else entity.setEntityBoundingBox(localBounds.offset(movement));
    }

    public static void detachEntity(@NotNull Entity entity, @NotNull IShipAnchoredMount anchor, @NotNull ShipTransform transform) {
        anchor.clearAnchorMountData();
        float worldYaw = (float) ShipLocalEntityMovementData.transformYaw(transform, entity.rotationYaw, TransformType.SUBSPACE_TO_GLOBAL);
        Vec3d look = transform.rotate(Vec3d.fromPitchYaw(entity.rotationPitch, entity.rotationYaw), TransformType.SUBSPACE_TO_GLOBAL);
        float worldPitch = (float) Math.toDegrees(Math.atan2(-look.y, Math.sqrt(look.x * look.x + look.z * look.z)));
        entity.prevRotationYaw += MathHelper.wrapDegrees(worldYaw - entity.rotationYaw);
        entity.prevRotationPitch += worldPitch - entity.rotationPitch;
        entity.rotationYaw = worldYaw;
        entity.rotationPitch = worldPitch;
        if (entity instanceof EntityLivingBase living) {
            living.rotationYawHead = (float) ShipLocalEntityMovementData.transformYaw(transform, living.rotationYawHead, TransformType.SUBSPACE_TO_GLOBAL);
            living.prevRotationYawHead = (float) ShipLocalEntityMovementData.transformYaw(transform, living.prevRotationYawHead, TransformType.SUBSPACE_TO_GLOBAL);
            living.renderYawOffset = (float) ShipLocalEntityMovementData.transformYaw(transform, living.renderYawOffset, TransformType.SUBSPACE_TO_GLOBAL);
            living.prevRenderYawOffset = (float) ShipLocalEntityMovementData.transformYaw(transform, living.prevRenderYawOffset, TransformType.SUBSPACE_TO_GLOBAL);
        }
        EntityDraggable.clearShipTracking(entity);
    }

    //-----normal stuff here on out-----
    @NotNull
    private Vec3d localMountPos = Vec3d.ZERO;
    @NotNull
    private BlockPos localAnchorBlock = BlockPos.ORIGIN;
    private boolean anchoredToShip = false;
    private boolean tickingInShipSpace;

    @Override
    public boolean isAnchoredToShip() {
        return this.anchoredToShip;
    }

    @Override
    public @NotNull Vec3d getLocalMountPos() {
        return this.localMountPos;
    }

    @Override
    public @NotNull BlockPos getLocalAnchorBlock() {
        return this.localAnchorBlock;
    }

    @Override
    public void setAnchorMountData(@NotNull Vec3d localMountPos, @NotNull BlockPos localAnchorBlock) {
        this.localMountPos = localMountPos;
        this.localAnchorBlock = localAnchorBlock.toImmutable();
        this.anchoredToShip = true;
    }

    @Override
    public boolean tryAnchorMount(@NotNull Entity entity) {
        if (entity instanceof EntityMountable || entity.isRiding()) return false;
        if (this.anchoredToShip) return true;

        Boolean allowCollisionsAndGravity = alignment.get(entity.getClass());
        if (allowCollisionsAndGravity == null) return false;

        try {
            Vec3d rawEntityPos = new Vec3d(entity.posX, entity.posY, entity.posZ);

            //fast path for new seats spawned in shipyard/subspace coordinates
            BlockPos possibleLocalAnchor = new BlockPos(entity.posX, entity.posY, entity.posZ);
            Optional<PhysicsObject> shipAtLocalPos = ValkyrienUtils.getPhysoManagingBlock(entity.world, possibleLocalAnchor);
            if (shipAtLocalPos.isPresent()) {
                if (shipAtLocalPos.get().getShipData().isPeggedTo(entity)) return false;
                setAnchorMountData(rawEntityPos, possibleLocalAnchor);
                return true;
            }

            ShipData carryingShip = EntityDraggable.getActiveShip(entity);
            if (carryingShip == null) return false;

            Vec3d localPosition = carryingShip.getShipTransform().transform(rawEntityPos, TransformType.GLOBAL_TO_SUBSPACE);
            if (allowCollisionsAndGravity) {
                AxisAlignedBB localBounds = entity.getEntityBoundingBox().offset(
                        localPosition.x - entity.posX, localPosition.y - entity.posY, localPosition.z - entity.posZ);
                if (!intersectsShipBounds(carryingShip, localBounds)) return false;
            }
            this.setAnchorMountData(localPosition, new BlockPos(localPosition));
            if (!entity.world.isRemote) {
                float localYaw = (float) ShipLocalEntityMovementData.transformYaw(
                        carryingShip.getShipTransform(), entity.rotationYaw, TransformType.GLOBAL_TO_SUBSPACE
                );
                float yawChange = localYaw - entity.rotationYaw;
                entity.rotationYaw = localYaw;
                entity.prevRotationYaw += yawChange;
                if (entity instanceof EntityLivingBase living) {
                    living.rotationYawHead += yawChange;
                    living.prevRotationYawHead += yawChange;
                    living.renderYawOffset += yawChange;
                    living.prevRenderYawOffset += yawChange;
                }
            }
            return true;
        }
        catch (CalledFromWrongThreadException ignored) {
            return false;
        }
    }

    @Override
    public boolean isTickingInShipSpace() {
        return this.tickingInShipSpace;
    }

    @Override
    public void setTickingInShipSpace(boolean tickingInShipSpace) {
        this.tickingInShipSpace = tickingInShipSpace;
    }

    @Override
    public void clearAnchorMountData() {
        this.anchoredToShip = false;
        this.tickingInShipSpace = false;
    }

    @Nullable
    public static IShipAnchoredMount getAlignedMount(@Nullable Entity entity) {
        if (entity == null || !isAlignedEntity(entity.getClass())) return null;
        return entity.getCapability(VSCapabilityRegistry.VS_SHIP_ANCHORED_MOUNT, null);
    }

    // Each class inherits its nearest registration. False denotes a fixed seat, null an unregistered class.
    private static class AlignmentRegistry extends ClassValue<Boolean> {
        private final Map<Class<? extends Entity>, Boolean> registrations;

        private AlignmentRegistry(@NotNull Map<Class<? extends Entity>, Boolean> registrations) {
            this.registrations = registrations;
        }

        @Override
        @Nullable
        protected Boolean computeValue(@NotNull Class<?> type) {
            for (Class<?> current = type; current != null; current = current.getSuperclass()) {
                Boolean registered = registrations.get(current);
                if (registered != null) return registered;
            }
            return null;
        }
    }
}
