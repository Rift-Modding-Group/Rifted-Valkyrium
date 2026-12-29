package org.valkyrienskies.mod.common.ships.entity_interaction;

import it.unimi.dsi.fastutil.objects.ReferenceLinkedOpenHashSet;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.item.EntityXPOrb;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.projectile.EntityFireball;
import net.minecraft.util.Tuple;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.mod.common.capability.VSCapabilityRegistry;
import org.valkyrienskies.mod.common.capability.VSWorldDataCapability;
import org.valkyrienskies.mod.common.capability.anchored_mount.IShipAnchoredMount;
import org.valkyrienskies.mod.common.capability.anchored_mount.ImplCapabilityShipAnchoredMount;
import org.valkyrienskies.mod.common.capability.entity_ship_draggable.IEntityShipDraggable;
import org.valkyrienskies.mod.common.capability.entity_ship_draggable.ShipLocalEntityMovementData;
import org.valkyrienskies.mod.common.capability.ship_world.IShipWorld;
import org.valkyrienskies.mod.common.config.VSConfig;
import org.valkyrienskies.mod.common.entity.EntityMountable;
import org.valkyrienskies.mod.common.ships.ShipData;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.valkyrienskies.mod.common.ships.ship_world.IPhysObjectWorld;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.util.VSMath;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import valkyrienwarfare.api.TransformType;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * This class handles the logic of moving entities with the ships they're interacting with.
 * Includes entities on ships and entities pushed by ships.
 */
public class EntityDraggable {
    private final ReferenceLinkedOpenHashSet<Entity> tracked = new ReferenceLinkedOpenHashSet<>();
    private long tick;

    /**
     * Snapshot ship contacts before moving carriers. Movement can spawn or remove entities.
     */
    public static void tickAddedVelocityForWorld(@NotNull World world) {
        IShipWorld shipWorld = world.getCapability(VSCapabilityRegistry.VS_SHIP_WORLD, null);
        if (shipWorld == null) return;
        EntityDraggable dragger = shipWorld.getEntityDragger();
        for (EntityPlayer player : world.playerEntities) {
            if (player.isPlayerSleeping()) dragger.track(player);
        }
        if (dragger.tracked.isEmpty()) return;

        List<Entity> candidates = new ArrayList<>(dragger.tracked);
        for (int i = 0; i < candidates.size(); i++) {
            Entity entity = candidates.get(i);
            if (entity.isDead || entity.world != world) {
                dragger.tracked.remove(entity);
                continue;
            }
            if (entity.isBeingRidden()) {
                for (Entity passenger : entity.getPassengers()) {
                    if (dragger.tracked.add(passenger)) candidates.add(passenger);
                }
            }
            // Resolve standing contact before the boat moves out from under its occupants.
            if (entity instanceof EntityBoat boat) {
                ShipData boatShip = getActiveShip(boat);
                if (boatShip == null) continue;
                AxisAlignedBB box = boat.getCollisionBoundingBox();
                if (box == null) continue;
                AxisAlignedBB top = new AxisAlignedBB(box.minX, box.maxY - 0.001D, box.minZ,
                        box.maxX, box.maxY + 0.001D, box.maxZ);
                for (Entity supported : world.getEntitiesWithinAABBExcludingEntity(boat, top)) {
                    if (supported.isDead || !supported.onGround || supported.isRiding() || boatShip.ignoresCollisionWith(supported)) continue;
                    if (Math.abs(supported.getEntityBoundingBox().minY - box.maxY) > 0.001D) continue;
                    IEntityShipDraggable contact = supported.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
                    if (contact == null) continue;
                    if (dragger.tracked.add(supported)) candidates.add(supported);
                    contact.setLastTouchedShip(boatShip);
                    contact.setTicksSinceTouchedShip(0);
                    contact.setTicksPartOfGround(0);
                }
            }
        }

        for (Entity entity : candidates) {
            if (!dragger.tracked.contains(entity) || entity.isDead || entity.world != world) continue;
            IEntityShipDraggable draggable = entity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
            if (draggable == null) {
                dragger.tracked.remove(entity);
                continue;
            }
            try {
                addEntityVelocityFromShipBelow(entity, draggable);
            }
            catch (Exception e) {
                e.printStackTrace();
            }
            if (!needsMovement(entity, draggable)) dragger.tracked.remove(entity);
        }
    }

    /**
     * Boats are weird.
     * This finds the ship carrying a boat that an entity is on top of. This is sampled before
     * ordinary movement as well as before carrier movement, since a move can walk off the boat.
     */
    @Nullable
    public static ShipData getShipFromBoatBelow(@NotNull Entity entity) {
        if (entity.isDead || entity.isRiding() || !entity.onGround) return null;

        double supportEpsilon = 0.001D;
        AxisAlignedBB entityBox = entity.getEntityBoundingBox();
        AxisAlignedBB supportSearch = new AxisAlignedBB(
                entityBox.minX, entityBox.minY - supportEpsilon, entityBox.minZ,
                entityBox.maxX, entityBox.minY + supportEpsilon, entityBox.maxZ
        );
        for (EntityBoat boat : entity.world.getEntitiesWithinAABB(EntityBoat.class, supportSearch)) {
            AxisAlignedBB boatBox = boat.getCollisionBoundingBox();
            if (boatBox == null || Math.abs(entityBox.minY - boatBox.maxY) > supportEpsilon) continue;
            if (entityBox.maxX <= boatBox.minX || entityBox.minX >= boatBox.maxX
                    || entityBox.maxZ <= boatBox.minZ || entityBox.minZ >= boatBox.maxZ) continue;

            ShipData boatShip = getActiveShip(boat);
            if (boatShip != null && !boatShip.ignoresCollisionWith(entity)) return boatShip;
        }
        return null;
    }

    /**
     * Returns the loaded ship currently carrying a server-authoritative entity, if one exists.
     */
    @Nullable
    public static ShipData getActiveShip(@NotNull Entity entity) {
        if (entity.isRiding()) return null;

        IEntityShipDraggable draggable = entity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (draggable == null) return null;

        ShipData carryingShip = draggable.getLastTouchedShip();
        if (carryingShip == null || carryingShip.ignoresCollisionWith(entity)
                || draggable.getTicksSinceTouchedShip() >= VSConfig.ticksToStickToShip) return null;

        IPhysObjectWorld physObjectWorld = ValkyrienUtils.getPhysObjWorld(entity.world);
        if (physObjectWorld == null) return null;

        PhysicsObject physicsObject = physObjectWorld.getPhysObjectFromUUID(carryingShip.getUuid());
        return physicsObject == null ? null : physicsObject.getShipData();
    }

    /**
     * Starts moving a newly spawned entity in the coordinate frame of a ship. The entity's own
     * motion remains relative to the ship, while the draggable capability supplies carrier motion.
     */
    public static boolean startTrackingShip(@NotNull Entity entity, @NotNull ShipData ship) {
        // EntityMountable already derives its position from the ship every tick.
        // Generic dragging would apply the ship transform a second time to it and its passengers.
        if (entity instanceof EntityMountable || ship.ignoresCollisionWith(entity)) return false;

        IEntityShipDraggable draggable = entity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (draggable == null) return false;

        draggable.setLastTouchedShip(ship);
        draggable.setTicksSinceTouchedShip(0);
        draggable.setTicksPartOfGround(0);
        draggable.setAddedLinearVelocity(new Vector3d());
        draggable.setAddedYawVelocity(0D);
        return true;
    }

    public static void clearShipTracking(@NotNull Entity entity) {
        IEntityShipDraggable draggable = entity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (draggable == null) return;
        draggable.setLastTouchedShip(null);
        draggable.setTicksSinceTouchedShip(VSConfig.ticksToStickToShip);
        draggable.setTicksPartOfGround(0);
        draggable.setTicksAirPocket(0);
        draggable.setAddedLinearVelocity(new Vector3d());
        draggable.setAddedYawVelocity(0D);
        draggable.clearPendingShipPosition();
        if (draggable.getShipLocalMovementData() != null) draggable.getShipLocalMovementData().clear();
        draggable.setRenderRelativeMovement(null);
    }

    /**
     * Resolves unacknowledged teleport destinations against the ship's latest transform.
     */
    @Nullable
    public static Vec3d getPendingShipTeleportPosition(@NotNull Entity entity) {
        IEntityShipDraggable draggable = entity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (draggable == null || !draggable.isPendingShipTeleport()) return null;
        UUID shipId = draggable.getPendingShipId();
        Vector3dc localPosition = draggable.getPendingShipLocalPosition();
        IPhysObjectWorld manager = ValkyrienUtils.getPhysObjWorld(entity.world);
        if (shipId == null || localPosition == null || manager == null) return null;
        PhysicsObject ship = manager.getPhysObjectFromUUID(shipId);
        if (ship == null || ship.getShipData().isPeggedTo(entity)) return null;
        Vector3d position = new Vector3d(localPosition);
        ship.getShipData().getShipTransform().transformPosition(position, TransformType.SUBSPACE_TO_GLOBAL);
        return new Vec3d(position.x, position.y, position.z);
    }

    /**
     * Releases only contact, restoration, and interpolation state belonging to an unloaded ship.
     * */
    public static void clearUnloadedShipTracking(@NotNull IEntityShipDraggable draggable, @NotNull UUID shipId) {
        ShipData touchedShip = draggable.getLastTouchedShip();
        if (touchedShip != null && shipId.equals(touchedShip.getUuid())) {
            draggable.setLastTouchedShip(null);
            draggable.setTicksSinceTouchedShip(VSConfig.ticksToStickToShip);
            draggable.setTicksPartOfGround(0);
            draggable.setAddedLinearVelocity(new Vector3d());
            draggable.setAddedYawVelocity(0D);
            draggable.setRenderRelativeMovement(null);
            draggable.setTicksAirPocket(0);
        }
        if (shipId.equals(draggable.getPendingShipId())) draggable.clearPendingShipPosition();

        ShipLocalEntityMovementData movementData = draggable.getShipLocalMovementData();
        if (movementData != null && shipId.equals(movementData.getShipUuid())) {
            movementData.clear();
            draggable.setRenderRelativeMovement(null);
        }
    }

    /**
     * Copies the active ship coordinate frame from an entity to another entity it spawned.
     * Helps out with XP orbs from dead mobs and thrown/dropped items by other entities.
     */
    public static void copyShipTracking(@NotNull Entity source, @NotNull Entity spawnedEntity) {
        ShipData sourceShip = getActiveShip(source);
        if (sourceShip == null || !startTrackingShip(spawnedEntity, sourceShip)) return;

        IEntityShipDraggable sourceDraggable = source.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        IEntityShipDraggable spawnedDraggable = spawnedEntity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (sourceDraggable == null || spawnedDraggable == null) return;

        spawnedDraggable.setTicksSinceTouchedShip(sourceDraggable.getTicksSinceTouchedShip());
        spawnedDraggable.setAddedLinearVelocity(new Vector3d(sourceDraggable.getAddedLinearVelocity()));
    }

    /**
     * Returns whether this client entity is currently driven by a server ship-local movement stream.
     */
    public static boolean isUsingShipLocalMovement(@NotNull Entity entity) {
        IEntityShipDraggable draggable = entity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (draggable == null) return false;

        ShipLocalEntityMovementData movementData = draggable.getShipLocalMovementData();
        return movementData != null && movementData.isActive();
    }

    /**
     * Returns movement across the deck, excluding the ship's own translation and rotation.
     * Is here as part of RiftLibrary compat due to how its speed helper functions
     * calculate the movement speed of an entity.
     * */
    @Nullable
    public static Vector3dc getShipRelativeMovement(@NotNull Entity entity) {
        IEntityShipDraggable draggable = entity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (draggable == null) return null;
        if (draggable.getRenderRelativeMovement() != null) return draggable.getRenderRelativeMovement();

        ShipLocalEntityMovementData movementData = draggable.getShipLocalMovementData();
        Vector3d movement;
        if (movementData != null && movementData.isActive() && movementData.isInitialized()) {
            movement = movementData.getRelativeMovement();
        }
        else {
            ShipData ship = getActiveShip(entity);
            if (ship == null) return null;

            movement = new Vector3d(
                    entity.posX - entity.prevPosX,
                    entity.posY - entity.prevPosY,
                    entity.posZ - entity.prevPosZ
            ).sub(draggable.getAddedLinearVelocity());
            ship.getPrevTickShipTransform().transformDirection(movement, TransformType.GLOBAL_TO_SUBSPACE);
        }
        // Transform roundoff must not make a stationary entity satisfy an animation's isMoving() > 0 check.
        if (Math.abs(movement.x) < 1E-7D) movement.x = 0D;
        if (Math.abs(movement.y) < 1E-7D) movement.y = 0D;
        if (Math.abs(movement.z) < 1E-7D) movement.z = 0D;
        return movement;
    }

    /**
     * Adds the ship below velocity to entity.
     */
    private static void addEntityVelocityFromShipBelow(@NotNull Entity entity, @NotNull IEntityShipDraggable draggable) {
        ShipData trackedShip = draggable.getLastTouchedShip();
        if (trackedShip != null && trackedShip.ignoresCollisionWith(entity)) {
            draggable.setLastTouchedShip(null);
            draggable.setTicksSinceTouchedShip(VSConfig.ticksToStickToShip);
            draggable.setAddedLinearVelocity(new Vector3d());
            draggable.setAddedYawVelocity(0D);
            draggable.clearPendingShipPosition();
            ShipLocalEntityMovementData movementData = draggable.getShipLocalMovementData();
            if (movementData != null) movementData.clear();
        }

        //make sure entities ridin on another entity thats on a ship get dragged along too
        if (entity.isRiding()) {
            EntityShipMountData mountData = ValkyrienUtils.getMountedShipAndPos(entity);
            ShipData ridingShip;
            if (mountData.isMounted()) ridingShip = mountData.mountedShip().getShipData();
            else ridingShip = getActiveShip(entity.getLowestRidingEntity());

            draggable.setLastTouchedShip(ridingShip);
            draggable.setTicksSinceTouchedShip(ridingShip == null ? VSConfig.ticksToStickToShip : 0);
            draggable.setTicksPartOfGround(0);
            draggable.setAddedLinearVelocity(new Vector3d());
            draggable.setAddedYawVelocity(0D);
            draggable.clearPendingShipPosition();
            ShipLocalEntityMovementData movementData = draggable.getShipLocalMovementData();
            if (movementData != null) movementData.clear();
            return;
        }

        //now drag the entity along ship
        UUID pendingShipId = draggable.getPendingShipId();
        Vector3dc pendingLocalPosition = draggable.getPendingShipLocalPosition();
        if (pendingShipId != null && pendingLocalPosition != null && !draggable.isPendingShipTeleport()) {
            VSWorldDataCapability worldData = entity.world.getCapability(VSCapabilityRegistry.VS_WORLD_DATA, null);
            if (worldData == null) return;

            ShipData pendingShip = worldData.get().getQueryableShipData().getShip(pendingShipId).orElse(null);
            if (pendingShip == null && entity.world.isRemote) return;
            if (pendingShip == null || pendingShip.isPeggedTo(entity)) draggable.clearPendingShipPosition();
            else {
                Vector3d worldPosition = new Vector3d(pendingLocalPosition);
                pendingShip.getShipTransform().transformPosition(worldPosition, TransformType.SUBSPACE_TO_GLOBAL);
                entity.setPosition(worldPosition.x, worldPosition.y, worldPosition.z);
                entity.prevPosX = worldPosition.x;
                entity.prevPosY = worldPosition.y;
                entity.prevPosZ = worldPosition.z;
                entity.lastTickPosX = worldPosition.x;
                entity.lastTickPosY = worldPosition.y;
                entity.lastTickPosZ = worldPosition.z;
                entity.motionX = 0D;
                entity.motionY = 0D;
                entity.motionZ = 0D;
                entity.fallDistance = 0f;
                entity.onGround = true;

                IPhysObjectWorld physObjectWorld = ValkyrienUtils.getPhysObjWorld(entity.world);
                PhysicsObject physicsObject = physObjectWorld == null
                        ? null : physObjectWorld.getPhysObjectFromUUID(pendingShipId);
                if (physicsObject != null) {
                    draggable.clearPendingShipPosition();
                }

                draggable.setLastTouchedShip(pendingShip);
                draggable.setTicksSinceTouchedShip(0);
                draggable.setTicksPartOfGround(0);
                draggable.setAddedLinearVelocity(new Vector3d());
                draggable.setAddedYawVelocity(0D);
                return;
            }
        }

        IShipAnchoredMount anchoredMount = ImplCapabilityShipAnchoredMount.getAlignedMount(entity);
        boolean anchoredToShip = anchoredMount != null && (anchoredMount.isAnchoredToShip() || anchoredMount.tryAnchorMount(entity));
        ShipLocalEntityMovementData shipLocalMovementData = draggable.getShipLocalMovementData();
        // Fixed seats retain ship-local facing; their riders' camera and look transforms supply ship rotation.
        if (anchoredToShip && shipLocalMovementData != null && shipLocalMovementData.isActive()) {
            if (entity.world.isRemote && ImplCapabilityShipAnchoredMount.allowsCollisionsAndGravity(entity.getClass())) {
                shipLocalMovementData.advance();
                Vector3d localPosition = shipLocalMovementData.getRelativePosition(1D);
                anchoredMount.setAnchorMountData(
                        new Vec3d(localPosition.x, localPosition.y, localPosition.z),
                        new BlockPos(localPosition.x, localPosition.y, localPosition.z)
                );
            }
            else shipLocalMovementData.clear();
        }
        if (!anchoredToShip && entity.world.isRemote && shipLocalMovementData != null && shipLocalMovementData.isActive()) {
            if (entity.isRiding() || entity.canPassengerSteer()) {
                shipLocalMovementData.clear();
            }
            else {
                IPhysObjectWorld physObjectWorld = ValkyrienUtils.getPhysObjWorld(entity.world);
                PhysicsObject physicsObject = physObjectWorld == null || shipLocalMovementData.getShipUuid() == null
                        ? null : physObjectWorld.getPhysObjectFromUUID(shipLocalMovementData.getShipUuid());
                if (physicsObject == null) return;

                if (physicsObject.getShipData().ignoresCollisionWith(entity)) {
                    shipLocalMovementData.clear();
                    return;
                }

                ShipTransform currentShipTransform = physicsObject.getShipTransformationManager().getCurrentTickTransform();
                shipLocalMovementData.initializeIfNeeded(currentShipTransform,
                        physicsObject.getShipTransformationManager().getPrevTickTransform(), entity);

                Vector3d oldWorldPosition = new Vector3d(entity.posX, entity.posY, entity.posZ);
                float oldYaw = entity.rotationYaw;
                float oldHeadYaw = entity.getRotationYawHead();
                shipLocalMovementData.advance();
                Vector3d worldPosition = shipLocalMovementData.getWorldPosition(currentShipTransform, 1D);
                entity.setPosition(worldPosition.x, worldPosition.y, worldPosition.z);
                double worldYaw = shipLocalMovementData.getWorldYaw(currentShipTransform, 1D);
                entity.rotationYaw = oldYaw + MathHelper.wrapDegrees((float) (worldYaw - oldYaw));
                entity.rotationPitch = (float) shipLocalMovementData.getPitch(1D);
                double worldHeadYaw = shipLocalMovementData.getWorldHeadYaw(currentShipTransform, 1D);
                entity.onGround = shipLocalMovementData.isOnGround();
                float yawMovement = MathHelper.wrapDegrees(entity.rotationYaw - oldYaw);

                if (entity instanceof EntityLivingBase livingEntity) {
                    livingEntity.rotationYawHead = oldHeadYaw + MathHelper.wrapDegrees((float) (worldHeadYaw - oldHeadYaw));
                    Vector3d relativeMovement = shipLocalMovementData.getRelativeMovement();
                    if (livingEntity instanceof EntityLiving && relativeMovement.x * relativeMovement.x + relativeMovement.z * relativeMovement.z > 2.5E-7D) {
                        livingEntity.renderYawOffset = entity.rotationYaw;
                    }
                    else livingEntity.renderYawOffset += yawMovement;

                    float targetLimbSwingAmount = (float) Math.sqrt(
                            relativeMovement.x * relativeMovement.x + relativeMovement.z * relativeMovement.z
                    ) * 4f;
                    targetLimbSwingAmount = Math.min(targetLimbSwingAmount, 1f);
                    float correctedLimbSwingAmount = livingEntity.prevLimbSwingAmount
                            + (targetLimbSwingAmount - livingEntity.prevLimbSwingAmount) * 0.4f;
                    livingEntity.limbSwing += correctedLimbSwingAmount - livingEntity.limbSwingAmount;
                    livingEntity.limbSwingAmount = correctedLimbSwingAmount;
                }

                // The mount's interpolation can undo steering performed by updatePassenger earlier
                // this tick. Sharing that correction with its riders feeds delayed server angles
                // back into mouse input. Only the ship's own rotation should carry passengers along.
                ShipTransform previousShipTransform = physicsObject.getPrevTickShipTransform();
                float shipYawMovement = MathHelper.wrapDegrees((float) (
                        shipLocalMovementData.getWorldYaw(currentShipTransform, 0D)
                                - shipLocalMovementData.getWorldYaw(previousShipTransform, 0D)
                ));
                updatePassengersAfterCarrierMovement(entity, shipYawMovement);

                if (shipLocalMovementData.hasVelocity()) {
                    Vector3d worldVelocity = shipLocalMovementData.getWorldVelocity(currentShipTransform);
                    entity.setVelocity(worldVelocity.x, worldVelocity.y, worldVelocity.z);
                }

                draggable.setLastTouchedShip(physicsObject.getShipData());
                draggable.setTicksSinceTouchedShip(0);
                draggable.setAddedLinearVelocity(worldPosition.sub(oldWorldPosition, new Vector3d()));
                draggable.setAddedYawVelocity(shipYawMovement);
                return;
            }
        }

        ShipData touchedShip = draggable.getLastTouchedShip();
        if (touchedShip != null) {
            IPhysObjectWorld physObjectWorld = ValkyrienUtils.getPhysObjWorld(entity.world);
            if (physObjectWorld == null || physObjectWorld.getPhysObjectFromUUID(touchedShip.getUuid()) == null) {
                if (!entity.world.isRemote) {
                    Vector3d localPosition = new Vector3d(entity.posX, entity.posY, entity.posZ);
                    touchedShip.getShipTransform().transformPosition(localPosition, TransformType.GLOBAL_TO_SUBSPACE);
                    draggable.setPendingShipPosition(touchedShip.getUuid(), localPosition, false);
                }
                draggable.setLastTouchedShip(null);
            }
        }

        //For chairs from other mods
        boolean snapAnchorPosition = draggable.getLastTouchedShip() == null;
        if (anchoredToShip) {
            Optional<PhysicsObject> mountedShip = ValkyrienUtils.getPhysoManagingBlock(entity.world, anchoredMount.getLocalAnchorBlock());
            if (mountedShip.isPresent()) {
                PhysicsObject physicsObject = mountedShip.get();
                Vector3d localMountPosition = new Vector3d(
                        anchoredMount.getLocalMountPos().x,
                        anchoredMount.getLocalMountPos().y,
                        anchoredMount.getLocalMountPos().z
                );
                Vector3d globalMountPosition = new Vector3d(localMountPosition);
                physicsObject.getShipTransformationManager().getCurrentTickTransform()
                        .transformPosition(globalMountPosition, TransformType.SUBSPACE_TO_GLOBAL);
                entity.setPosition(globalMountPosition.x, globalMountPosition.y, globalMountPosition.z);
                Vector3d previousGlobalMountPosition = new Vector3d(localMountPosition);
                physicsObject.getPrevTickShipTransform()
                        .transformPosition(previousGlobalMountPosition, TransformType.SUBSPACE_TO_GLOBAL);
                if (snapAnchorPosition) {
                    entity.prevPosX = previousGlobalMountPosition.x;
                    entity.prevPosY = previousGlobalMountPosition.y;
                    entity.prevPosZ = previousGlobalMountPosition.z;
                }
                if (!ImplCapabilityShipAnchoredMount.allowsCollisionsAndGravity(entity.getClass())) {
                    entity.lastTickPosX = previousGlobalMountPosition.x;
                    entity.lastTickPosY = previousGlobalMountPosition.y;
                    entity.lastTickPosZ = previousGlobalMountPosition.z;
                    entity.motionX = 0D;
                    entity.motionY = 0D;
                    entity.motionZ = 0D;
                    entity.fallDistance = 0F;
                    entity.onGround = true;
                }

                updatePassengersAfterCarrierMovement(entity, 0F);

                draggable.setLastTouchedShip(physicsObject.getShipData());
                draggable.setTicksSinceTouchedShip(0);
                draggable.setTicksPartOfGround(0);
                draggable.setAddedLinearVelocity(new Vector3d(globalMountPosition).sub(
                        entity.lastTickPosX,
                        entity.lastTickPosY,
                        entity.lastTickPosZ
                ));
                draggable.setAddedYawVelocity(0);
                return;
            }
        }

        //fix to ensure players sleeping on beds on ships stay in place
        EntityShipMountData sleepingPlayerMountData = ValkyrienUtils.getSleepingPlayerShipAndPos(entity);
        if (sleepingPlayerMountData.isMounted()) {
            Vector3dc oldPosition = new Vector3d(entity.posX, entity.posY, entity.posZ);
            Vector3d globalSleepingPosition = new Vector3d(
                    sleepingPlayerMountData.mountPos().x,
                    sleepingPlayerMountData.mountPos().y,
                    sleepingPlayerMountData.mountPos().z
            );
            sleepingPlayerMountData.mountedShip().getShipTransformationManager()
                    .getCurrentTickTransform()
                    .transformPosition(globalSleepingPosition, TransformType.SUBSPACE_TO_GLOBAL);
            entity.setPosition(globalSleepingPosition.x, globalSleepingPosition.y, globalSleepingPosition.z);

            entity.motionX = 0D;
            entity.motionY = 0D;
            entity.motionZ = 0D;

            Vector3dc shipAddedVelocity = globalSleepingPosition.sub(oldPosition, new Vector3d());
            draggable.setLastTouchedShip(sleepingPlayerMountData.mountedShip().getShipData());
            draggable.setTicksSinceTouchedShip(0);
            draggable.setTicksPartOfGround(0);
            draggable.setAddedLinearVelocity(shipAddedVelocity);
            draggable.setAddedYawVelocity(0);
            return;
        }

        ShipData lastShipTouchedPlayer = draggable.getLastTouchedShip();
        int oldTicksSinceTouchedShip = draggable.getTicksSinceTouchedShip();
        Vector3dc oldVelocityAdded = draggable.getAddedLinearVelocity();
        double oldYawVelocityAdded = draggable.getAddedYawVelocity();
        boolean transferCarrierVelocityToDroppedEntity = false;

        if (lastShipTouchedPlayer == null || oldTicksSinceTouchedShip >= VSConfig.ticksToStickToShip) {
            if (entity.onGround) {
                // Ground contact absorbs residual carrier motion after ship contact expires.
                draggable.setAddedLinearVelocity(new Vector3d());
                draggable.setAddedYawVelocity(0);
            }
            else if ((entity instanceof EntityItem || entity instanceof EntityXPOrb) && lastShipTouchedPlayer != null) {
                draggable.setLastTouchedShip(null);
                transferCarrierVelocityToDroppedEntity = true;
            }
            else if (entity instanceof EntityPlayer player) {
                if (player.isCreative() && player.capabilities.isFlying) {
                    // If the player is flying, then slow down their added velocity significantly every tick
                    Vector3dc newVelocityAdded = oldVelocityAdded.mul(0.95D, new Vector3d());
                    double newYawVelocityAdded = oldYawVelocityAdded * 0.95D * 0.95D;

                    draggable.setAddedLinearVelocity(newVelocityAdded);
                    draggable.setAddedYawVelocity(newYawVelocityAdded);
                }
                else {
                    // Otherwise only slow down their added velocity slightly every tick
                    Vector3dc newVelocityAdded = oldVelocityAdded.mul(0.99D, new Vector3d());
                    double newYawVelocityAdded = oldYawVelocityAdded * 0.95D;

                    draggable.setAddedLinearVelocity(newVelocityAdded);
                    draggable.setAddedYawVelocity(newYawVelocityAdded);
                }
            }
        }
        else {
            Vector3dc oldPosition = new Vector3d(entity.posX, entity.posY, entity.posZ);

            Matrix4d betweenTransform = ShipTransform.createTransform(
                    lastShipTouchedPlayer.getPrevTickShipTransform(), lastShipTouchedPlayer.getShipTransform()
            );
            // Compute displacement without transformEntity's orientation side effects: resetting a
            // living mount's head to its body yaw feeds the previous facing back into rider steering.
            Vector3dc transformedPosition = betweenTransform.transformPosition(oldPosition, new Vector3d());
            Vector3dc addedVelocity = transformedPosition.sub(oldPosition, new Vector3d());
            Vector3d transformedMotion = betweenTransform.transformDirection(
                    new Vector3d(entity.motionX, entity.motionY, entity.motionZ)
            );
            entity.motionX = transformedMotion.x;
            entity.motionY = transformedMotion.y;
            entity.motionZ = transformedMotion.z;
            if (entity instanceof EntityFireball fireball) {
                Vector3d transformedAcceleration = betweenTransform.transformDirection(
                        new Vector3d(fireball.accelerationX, fireball.accelerationY, fireball.accelerationZ)
                );
                fireball.accelerationX = transformedAcceleration.x;
                fireball.accelerationY = transformedAcceleration.y;
                fireball.accelerationZ = transformedAcceleration.z;
            }

            // Ignore the pitch, calculate the look vector using only the yaw
            Vector3d newLookYawVec;
            if (entity instanceof EntityLivingBase && !(entity instanceof EntityPlayer)) {
                newLookYawVec = new Vector3d(
                        -MathHelper.sin(-entity.getRotationYawHead() * 0.017453292F - (float) Math.PI),
                        0,
                        -MathHelper.cos(-entity.getRotationYawHead() * 0.017453292F - (float) Math.PI));
            }
            else {
                newLookYawVec = new Vector3d(
                        -MathHelper.sin(-entity.rotationYaw * 0.017453292F - (float) Math.PI),
                        0,
                        -MathHelper.cos(-entity.rotationYaw * 0.017453292F - (float) Math.PI));
            }

            // Transform the player look vector
            betweenTransform.transformDirection(newLookYawVec);

            // Calculate the yaw of the transformed player look vector
            Tuple<Double, Double> newPlayerLookYawOnly = VSMath.getPitchYawFromVector(newLookYawVec);

            double wrappedYaw = MathHelper.wrapDegrees(newPlayerLookYawOnly.getSecond());
            double wrappedRotYaw;
            // We do this because entity.getLook() is calculated differently for EntityLivingBase, it uses
            // rotationYawHead instead of just rotationYaw.

            // if (entity instanceof EntityLivingBase && !(entity instanceof EntityPlayerSP)) {
            // [Changed because EntityPlayerSP is a 'client' class]
            if (entity instanceof EntityLivingBase && !(entity instanceof EntityPlayer)) {
                wrappedRotYaw = MathHelper.wrapDegrees(entity.getRotationYawHead());
            }
            else {
                wrappedRotYaw = MathHelper.wrapDegrees(entity.rotationYaw);
            }
            double yawDif = wrappedYaw - wrappedRotYaw;
            if (Math.abs(yawDif) > 180D) {
                if (yawDif < 0) yawDif += 360D;
                else yawDif -= 360D;
            }
            yawDif %= 360D;
            double threshold = .1D;
            if (Math.abs(yawDif) < threshold) {
                yawDif = 0D;
            }
            draggable.setAddedLinearVelocity(addedVelocity);
            draggable.setAddedYawVelocity(yawDif);
        }

        // Only run this code if we are adding extra velocity. This code is relatively expensive, so we don't want to run
        // it unless we have to.
        if (draggable.getAddedLinearVelocity().lengthSquared() > 0) {
            // Now that we've determined the added velocity, move the entity forward by that amount
            boolean originallySneaking = entity.isSneaking();
            entity.setSneaking(false);

            // The added velocity vector of the player, except we have made sure that it won't push the player inside of a
            // solid block.
            Vector3dc addedVelocityNoNoClip = applyAddedVelocity(draggable.getAddedLinearVelocity(), entity);
            draggable.setAddedLinearVelocity(addedVelocityNoNoClip);

            entity.setSneaking(originallySneaking);
        }

        if (transferCarrierVelocityToDroppedEntity) {
            Vector3dc transferredVelocity = draggable.getAddedLinearVelocity();
            entity.motionX += transferredVelocity.x();
            entity.motionY += transferredVelocity.y();
            entity.motionZ += transferredVelocity.z();
            entity.velocityChanged = true;
            draggable.setAddedLinearVelocity(new Vector3d());
            draggable.setAddedYawVelocity(0D);
        }

        // Add the yaw velocity to the player as well, because its possible for addedVelocity=0 and yawVel != 0
        double addedYawVelocity = draggable.getAddedYawVelocity();
        float appliedYawMovement = 0F;
        if (addedYawVelocity != 0) {
            entity.rotationYaw += (float) addedYawVelocity;
            appliedYawMovement = (float) addedYawVelocity;
            if (entity instanceof EntityLivingBase livingEntity) {
                livingEntity.rotationYawHead += appliedYawMovement;
                livingEntity.renderYawOffset += appliedYawMovement;
            }
        }

        if (!entity.getPassengers().isEmpty() && (draggable.getAddedLinearVelocity().lengthSquared() > 0D || appliedYawMovement != 0F)) {
            updatePassengersAfterCarrierMovement(entity, appliedYawMovement);
        }
    }

    /**
     * Repositions every rider in a carrier hierarchy and applies the carrier's ship-induced yaw exactly once.
     */
    private static void updatePassengersAfterCarrierMovement(@NotNull Entity carrier, float yawMovement) {
        for (Entity passenger : carrier.getPassengers()) {
            passenger.rotationYaw += yawMovement;
            if (passenger instanceof EntityLivingBase livingPassenger) {
                livingPassenger.rotationYawHead += yawMovement;
                livingPassenger.renderYawOffset += yawMovement;
            }
            EntityShipMountData mountData = ValkyrienUtils.getMountedShipAndPos(passenger);
            if (mountData.isMounted() && mountData.mountedShip() != null && mountData.mountPos() != null) {
                Vec3d worldPosition = mountData.mountedShip().transformVector(mountData.mountPos(), TransformType.SUBSPACE_TO_GLOBAL);
                passenger.setPosition(worldPosition.x, worldPosition.y, worldPosition.z);
            }
            else updatePassengerPosition(carrier, passenger, true);
            updatePassengersAfterCarrierMovement(passenger, yawMovement);
        }
    }

    /**
     * Carries a fixed mount's ship-local view into world space before the dismount position is synchronized.
     */
    public static void applyDismountOrientation(@NotNull EntityLivingBase rider, @NotNull ShipTransform transform) {
        Vec3d direction = transform.rotate(Vec3d.fromPitchYaw(rider.rotationPitch, rider.rotationYaw), TransformType.SUBSPACE_TO_GLOBAL);
        rider.rotationYaw = rider.prevRotationYaw = (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
        rider.rotationPitch = rider.prevRotationPitch = (float) Math.toDegrees(Math.atan2(-direction.y, Math.hypot(direction.x, direction.z)));
        rider.rotationYawHead = rider.prevRotationYawHead = rider.rotationYaw;
        rider.renderYawOffset = rider.prevRenderYawOffset = rider.rotationYaw;
    }

    /**
     * Computes the render-time entity position after interpolating its non-ship movement in the ship's frame.
     */
    public static Vector3d getShipAdjustedRenderPosition(
            Vector3dc previousPosition,
            Vector3dc currentPosition,
            Vector3dc addedShipMovement,
            ShipTransform previousShipTransform,
            ShipTransform renderShipTransform,
            double partialTicks
    ) {
        double entityMovementX = currentPosition.x() - addedShipMovement.x() - previousPosition.x();
        double entityMovementY = currentPosition.y() - addedShipMovement.y() - previousPosition.y();
        double entityMovementZ = currentPosition.z() - addedShipMovement.z() - previousPosition.z();

        Vector3d renderPosition = new Vector3d(previousPosition).add(
                entityMovementX * partialTicks,
                entityMovementY * partialTicks,
                entityMovementZ * partialTicks
        );
        previousShipTransform.transformPosition(renderPosition, TransformType.GLOBAL_TO_SUBSPACE);
        renderShipTransform.transformPosition(renderPosition, TransformType.SUBSPACE_TO_GLOBAL);
        return renderPosition;
    }

    /**
     * Evaluates carrier-defined passenger offsets in ship space and restores both entities afterward.
     */
    @NotNull
    public static Vec3d getShipLocalPassengerPosition(
            @NotNull Entity carrier, @NotNull Entity passenger, @NotNull Vec3d localCarrierPosition,
            @NotNull ShipTransform shipTransform
    ) {
        Vec3d carrierPosition = new Vec3d(carrier.posX, carrier.posY, carrier.posZ);
        AxisAlignedBB carrierBounds = carrier.getEntityBoundingBox();
        Vec3d passengerPosition = new Vec3d(passenger.posX, passenger.posY, passenger.posZ);
        AxisAlignedBB passengerBounds = passenger.getEntityBoundingBox();
        Vec3d localPassengerPosition = shipTransform.transform(passengerPosition, TransformType.GLOBAL_TO_SUBSPACE);
        carrier.setPosition(localCarrierPosition.x, localCarrierPosition.y, localCarrierPosition.z);
        passenger.setPosition(localPassengerPosition.x, localPassengerPosition.y, localPassengerPosition.z);

        updatePassengerPosition(carrier, passenger, true);
        Vec3d position = new Vec3d(passenger.posX, passenger.posY, passenger.posZ);

        carrier.setPosition(carrierPosition.x, carrierPosition.y, carrierPosition.z);
        carrier.setEntityBoundingBox(carrierBounds);
        passenger.setPosition(passengerPosition.x, passengerPosition.y, passengerPosition.z);
        passenger.setEntityBoundingBox(passengerBounds);
        return position;
    }

    /**
     * Updates a rider's position while preserving its orientation. Tick-time repositioning also preserves the
     * carrier's orientation; rendering may retain steering from the callback until the render backup is restored.
     */
    public static void updatePassengerPosition(@NotNull Entity carrier, @NotNull Entity passenger, boolean preserveCarrierRotation) {
        float carrierRotationYaw = carrier.rotationYaw;
        float carrierRotationPitch = carrier.rotationPitch;
        float carrierPreviousRotationYaw = carrier.prevRotationYaw;
        float carrierPreviousRotationPitch = carrier.prevRotationPitch;
        EntityLivingBase livingCarrier = carrier instanceof EntityLivingBase livingEntity ? livingEntity : null;
        float carrierRenderYawOffset = livingCarrier == null ? 0f : livingCarrier.renderYawOffset;
        float carrierPreviousRenderYawOffset = livingCarrier == null ? 0f : livingCarrier.prevRenderYawOffset;
        float carrierRotationYawHead = livingCarrier == null ? 0f : livingCarrier.rotationYawHead;
        float carrierPreviousRotationYawHead = livingCarrier == null ? 0f : livingCarrier.prevRotationYawHead;

        float rotationYaw = passenger.rotationYaw;
        float rotationPitch = passenger.rotationPitch;
        float previousRotationYaw = passenger.prevRotationYaw;
        float previousRotationPitch = passenger.prevRotationPitch;
        EntityLivingBase livingPassenger = passenger instanceof EntityLivingBase livingEntity ? livingEntity : null;
        float renderYawOffset = livingPassenger == null ? 0f : livingPassenger.renderYawOffset;
        float previousRenderYawOffset = livingPassenger == null ? 0f : livingPassenger.prevRenderYawOffset;
        float rotationYawHead = livingPassenger == null ? 0f : livingPassenger.rotationYawHead;
        float previousRotationYawHead = livingPassenger == null ? 0f : livingPassenger.prevRotationYawHead;

        carrier.updatePassenger(passenger);

        if (preserveCarrierRotation) {
            carrier.rotationYaw = carrierRotationYaw;
            carrier.rotationPitch = carrierRotationPitch;
            carrier.prevRotationYaw = carrierPreviousRotationYaw;
            carrier.prevRotationPitch = carrierPreviousRotationPitch;
            if (livingCarrier != null) {
                livingCarrier.renderYawOffset = carrierRenderYawOffset;
                livingCarrier.prevRenderYawOffset = carrierPreviousRenderYawOffset;
                livingCarrier.rotationYawHead = carrierRotationYawHead;
                livingCarrier.prevRotationYawHead = carrierPreviousRotationYawHead;
            }
        }
        else {
            // The rider already has its frame orientation. Interpolating from the mount's delayed
            // server orientation a second time would reintroduce visual steering lag.
            carrier.prevRotationYaw = carrier.rotationYaw;
            carrier.prevRotationPitch = carrier.rotationPitch;
            if (livingCarrier != null) {
                livingCarrier.prevRenderYawOffset = livingCarrier.renderYawOffset;
                livingCarrier.prevRotationYawHead = livingCarrier.rotationYawHead;
            }
        }

        passenger.rotationYaw = rotationYaw;
        passenger.rotationPitch = rotationPitch;
        passenger.prevRotationYaw = previousRotationYaw;
        passenger.prevRotationPitch = previousRotationPitch;
        if (livingPassenger != null) {
            livingPassenger.renderYawOffset = renderYawOffset;
            livingPassenger.prevRenderYawOffset = previousRenderYawOffset;
            livingPassenger.rotationYawHead = rotationYawHead;
            livingPassenger.prevRotationYawHead = previousRotationYawHead;
        }
    }

    /**
     * Moves entity forward by addedVelocity, making sure not to clip through blocks
     * @param addedVelocity The velocity added to this entity by the ship they've touched
     * @param entity The entity to be moved
     * @return The vector that the entity actually moved, after detecting collisions with blocks in the world.
     */
    public static Vector3dc applyAddedVelocity(Vector3dc addedVelocity, Entity entity) {
        double x = addedVelocity.x();
        double y = addedVelocity.y();
        double z = addedVelocity.z();

        if (entity.isInWeb) {
            entity.isInWeb = false;
            x *= 0.25D;
            y *= 0.05000000074505806D;
            z *= 0.25D;
            entity.motionX = 0.0D;
            entity.motionY = 0.0D;
            entity.motionZ = 0.0D;
        }

        double d2 = x;
        double d3 = y;
        double d4 = z;

        AxisAlignedBB potentialCrashBB = entity.getEntityBoundingBox().offset(x, y, z);

        // TODO: This is a band aid not a solution
        if (potentialCrashBB.getAverageEdgeLength() > 999999) {
            // The player went too fast, something is wrong.
            System.err.println("Entity with ID " + entity.getEntityId()
                    + " went way too fast! Reseting its position.");
            return new Vector3d();
        }

        List<AxisAlignedBB> list1 = getCarrierCollisionBoxes(entity, potentialCrashBB);
        AxisAlignedBB axisalignedbb = entity.getEntityBoundingBox();

        if (y != 0.0D) {
            int k = 0;

            for (int l = list1.size(); k < l; ++k) {
                y = list1.get(k).calculateYOffset(entity.getEntityBoundingBox(), y);
            }

            entity.setEntityBoundingBox(
                    entity.getEntityBoundingBox().offset(0.0D, y, 0.0D));
        }

        if (x != 0.0D) {
            int j5 = 0;

            for (int l5 = list1.size(); j5 < l5; ++j5) {
                x = list1.get(j5).calculateXOffset(entity.getEntityBoundingBox(), x);
            }

            if (x != 0.0D) {
                entity.setEntityBoundingBox(entity.getEntityBoundingBox().offset(x, 0.0D, 0.0D));
            }
        }

        if (z != 0.0D) {
            int k5 = 0;

            for (int i6 = list1.size(); k5 < i6; ++k5) {
                z = list1.get(k5).calculateZOffset(entity.getEntityBoundingBox(), z);
            }

            if (z != 0.0D) {
                entity.setEntityBoundingBox(entity.getEntityBoundingBox().offset(0.0D, 0.0D, z));
            }
        }

        boolean flag = entity.onGround || d3 != y && d3 < 0.0D;

        if (entity.stepHeight > 0.0F && flag && (d2 != x || d4 != z)) {
            double d14 = x;
            double d6 = y;
            double d7 = z;
            AxisAlignedBB axisalignedbb1 = entity.getEntityBoundingBox();
            entity.setEntityBoundingBox(axisalignedbb);
            y = entity.stepHeight;
            List<AxisAlignedBB> list = getCarrierCollisionBoxes(entity, entity.getEntityBoundingBox().offset(d2, y, d4));
            AxisAlignedBB axisalignedbb2 = entity.getEntityBoundingBox();
            AxisAlignedBB axisalignedbb3 = axisalignedbb2.offset(d2, 0.0D, d4);
            double d8 = y;
            int j1 = 0;

            for (int k1 = list.size(); j1 < k1; ++j1) {
                d8 = list.get(j1).calculateYOffset(axisalignedbb3, d8);
            }

            axisalignedbb2 = axisalignedbb2.offset(0.0D, d8, 0.0D);
            double d18 = d2;
            int l1 = 0;

            for (int i2 = list.size(); l1 < i2; ++l1) {
                d18 = list.get(l1).calculateXOffset(axisalignedbb2, d18);
            }

            axisalignedbb2 = axisalignedbb2.offset(d18, 0.0D, 0.0D);
            double d19 = d4;
            int j2 = 0;

            for (int k2 = list.size(); j2 < k2; ++j2) {
                d19 = list.get(j2).calculateZOffset(axisalignedbb2, d19);
            }

            axisalignedbb2 = axisalignedbb2.offset(0.0D, 0.0D, d19);
            AxisAlignedBB axisalignedbb4 = entity.getEntityBoundingBox();
            double d20 = y;
            int l2 = 0;

            for (int i3 = list.size(); l2 < i3; ++l2) {
                d20 = list.get(l2).calculateYOffset(axisalignedbb4, d20);
            }

            axisalignedbb4 = axisalignedbb4.offset(0.0D, d20, 0.0D);
            double d21 = d2;
            int j3 = 0;

            for (int k3 = list.size(); j3 < k3; ++j3) {
                d21 = list.get(j3).calculateXOffset(axisalignedbb4, d21);
            }

            axisalignedbb4 = axisalignedbb4.offset(d21, 0.0D, 0.0D);
            double d22 = d4;
            int l3 = 0;

            for (int i4 = list.size(); l3 < i4; ++l3) {
                d22 = list.get(l3).calculateZOffset(axisalignedbb4, d22);
            }

            axisalignedbb4 = axisalignedbb4.offset(0.0D, 0.0D, d22);
            double d23 = d18 * d18 + d19 * d19;
            double d9 = d21 * d21 + d22 * d22;

            if (d23 > d9) {
                x = d18;
                z = d19;
                y = -d8;
                entity.setEntityBoundingBox(axisalignedbb2);
            } else {
                x = d21;
                z = d22;
                y = -d20;
                entity.setEntityBoundingBox(axisalignedbb4);
            }

            int j4 = 0;

            for (int k4 = list.size(); j4 < k4; ++j4) {
                y = list.get(j4).calculateYOffset(entity.getEntityBoundingBox(), y);
            }

            entity.setEntityBoundingBox(
                    entity.getEntityBoundingBox().offset(0.0D, y, 0.0D));

            if (d14 * d14 + d7 * d7 >= x * x + z * z) {
                x = d14;
                y = d6;
                z = d7;
                entity.setEntityBoundingBox(axisalignedbb1);
            }
        }

        entity.resetPositionToBB();
        return new Vector3d(x, y, z);
    }

    /**
     * Gets collision boxes for ship carrier movement without resolving against entities carried by
     * the same ship. Their relative positions do not change during this movement; ordinary entity
     * movement continues to use all vanilla entity collisions.
     */
    @NotNull
    private static List<AxisAlignedBB> getCarrierCollisionBoxes(@NotNull Entity entity, @NotNull AxisAlignedBB movementArea) {
        List<AxisAlignedBB> collisionBoxes = entity.world.getCollisionBoxes(entity, movementArea);
        ShipData activeShip = getActiveShip(entity);
        if (activeShip == null) return collisionBoxes;

        List<Entity> nearbyEntities = entity.world.getEntitiesWithinAABBExcludingEntity(entity, movementArea.grow(0.25D));
        for (Entity nearbyEntity : nearbyEntities) {
            if (nearbyEntity.isDead) continue;

            ShipData nearbyShip = getActiveShip(nearbyEntity);
            if (nearbyShip == null || !activeShip.getUuid().equals(nearbyShip.getUuid())) continue;

            AxisAlignedBB nearbyCollisionBox = nearbyEntity.getCollisionBoundingBox();
            if (nearbyCollisionBox != null) {
                collisionBoxes.removeIf(nearbyCollisionBox::equals);
                //boars are dumb
                if (nearbyEntity instanceof EntityBoat) {
                    AxisAlignedBB boatCollisionBox = EntityCollisionInjector.getBoatCollisionBox(nearbyCollisionBox, entity.getEntityBoundingBox());
                    collisionBoxes.removeIf(boatCollisionBox::equals);
                }
            }

            AxisAlignedBB entityCollisionBox = entity.getCollisionBox(nearbyEntity);
            if (entityCollisionBox != null) collisionBoxes.removeIf(entityCollisionBox::equals);
        }
        return collisionBoxes;
    }

    public void advanceTick() {
        this.tick++;
    }

    public long getTick() {
        return this.tick;
    }

    public void track(@NotNull Entity entity) {
        this.tracked.add(entity);
    }

    public void untrack(@NotNull Entity entity) {
        this.tracked.remove(entity);
    }

    public static boolean needsMovement(@NotNull Entity entity, @NotNull IEntityShipDraggable draggable) {
        ShipLocalEntityMovementData movement = draggable.getShipLocalMovementData();
        if (draggable.getLastTouchedShip() != null || draggable.getPendingShipId() != null
                || movement != null && movement.isActive() || entity instanceof EntityMountable
                || draggable.getAddedLinearVelocity().lengthSquared() > 0D || draggable.getAddedYawVelocity() != 0D) {
            return true;
        }
        IShipAnchoredMount mount = ImplCapabilityShipAnchoredMount.getAlignedMount(entity);
        return mount != null && mount.isAnchoredToShip();
    }
}
