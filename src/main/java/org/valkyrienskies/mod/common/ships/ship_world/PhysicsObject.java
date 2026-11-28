package org.valkyrienskies.mod.common.ships.ship_world;

import gnu.trove.map.hash.TLongObjectHashMap;
import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.play.server.SPacketEntityTeleport;
import net.minecraft.network.play.server.SPacketChunkData;
import net.minecraft.network.play.server.SPacketUnloadChunk;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.server.management.PlayerChunkMapEntry;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.BlockPos.MutableBlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.jetbrains.annotations.NotNull;
import org.joml.Quaterniondc;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.mod.client.render.PhysObjectRenderManager;
import org.valkyrienskies.mod.common.ValkyrienSkiesMod;
import org.valkyrienskies.mod.common.capability.VSCapabilityRegistry;
import org.valkyrienskies.mod.common.capability.ship_world.IShipWorld;
import org.valkyrienskies.mod.common.capability.entity_ship_draggable.IEntityShipDraggable;
import org.valkyrienskies.mod.common.config.VSConfig;
import org.valkyrienskies.mod.common.physics.PhysicsCalculations;
import org.valkyrienskies.mod.common.physics.BlockSectionList;
import org.valkyrienskies.mod.common.physics.physx.IPhysicsBlockController;
import org.valkyrienskies.mod.common.ships.ShipData;
import org.valkyrienskies.mod.common.ships.fluids.ShipWaterVolume;
import org.valkyrienskies.mod.common.ships.fluids.ShipBlockIgnition;
import org.valkyrienskies.mod.common.ships.ShipEntityAttachment;
import org.valkyrienskies.mod.common.ships.block_relocation.MoveBlocks;
import org.valkyrienskies.mod.common.ships.block_relocation.BlockRelocation;
import org.valkyrienskies.mod.common.ships.chunk_claims.ClaimedChunkCacheController;
import org.valkyrienskies.mod.common.ships.chunk_claims.VSChunkClaim;
import org.valkyrienskies.mod.common.ships.entity_interaction.EntityDraggable;
import org.valkyrienskies.mod.common.ships.entity_interaction.ShipEntityUnloading;
import org.valkyrienskies.mod.common.ships.interpolation.ITransformInterpolator;
import org.valkyrienskies.mod.common.ships.interpolation.SimpleEMATransformInterpolator;
import org.valkyrienskies.mod.common.ships.physics_data.ShipInertiaData;
import org.valkyrienskies.mod.common.ships.physics_data.ShipPhysicsData;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransformationManager;
import org.valkyrienskies.mod.common.util.TransformedAABB;
import org.valkyrienskies.mod.common.util.datastructures.IBlockPosSetAABB;
import valkyrienwarfare.api.IPhysicsEntity;
import valkyrienwarfare.api.IShipMaintenanceProvider;
import valkyrienwarfare.api.TransformType;
import valkyrienwarfare.api.IShipForcesInducer;
import valkyrienwarfare.api.event.ShipBlockDataLoadEvent;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The heart and soul of this mod.
 */
public class PhysicsObject implements IPhysicsEntity {
    // Before we start dragging entities with the ship, Wait this number of ticks after a ship has been teleported using "/vs tp-ship-to" commands.
    public static int TICKS_SINCE_TELEPORT_TO_START_DRAGGING = 50;

    // region Fields
    private final List<EntityPlayerMP> watchingPlayers;
    private final Set<IPhysicsBlockController> physicsControllers;
    private final Set<IPhysicsBlockController> physicsControllersImmutable;
    private volatile List<IShipForcesInducer> forceInducers;
    private final Set<IShipMaintenanceProvider> maintenanceProviders;
    private final PhysObjectRenderManager shipRenderer;
    /**
     * Just a random block position in the ship. Used to correct floating point errors and keep
     * track of the ship.
     */
    private final BlockPos referenceBlockPos;
    private final ShipTransformationManager shipTransformationManager;
    private final PhysicsCalculations physicsCalculations;

    /**
     * A continuously updating cache of entities and chunks to perform collisions with
     * */
    private final BlockSectionList physicsCollideWith;

    /**
     * Used for faster memory access to the Chunks this object 'owns'
     */
    private final ClaimedChunkCacheController claimedChunkCache;

    private final World world;

    /**
     * Please never manually update this
     */
    private final ShipData shipData;

    /**
     * Used by the client to smoothly interpolate the ShipTransform sent by the server, so that clients see smooth ship
     * movement.
     */
    private final ITransformInterpolator transformInterpolator;

    /**
     * If true, this ship will slowly realign itself with the world, ignoring the normal rules of physics
     */
    private boolean shipAligningToGrid;

    /**
     * This determines if a ship is trying to deconstruct, and how it will deconstruct.
     */
    @Nonnull
    private DeconstructState deconstructState;

    // If (forceToUseShipDataTransform == true) then reset the physics transform to the ShipData transform.
    private boolean forceToUseShipDataTransform;

    // Used to prevent players from thinking they're on a ship if this ship just got teleported.
    private int ticksSinceShipTeleport;

    // Published after each terrain collision scan.
    private volatile boolean physicsReady;

    // helps out a ton in water sealing
    private final ShipWaterVolume waterVolume = new ShipWaterVolume();

    @Nullable
    public volatile ShipTransform entityAttachmentTransform;

    @Nullable
    private Entity entityPeggedTo;

    @Nullable
    public PhysicsStickController physicsStickController;

    // endregion

    // region Methods

    /**
     * Creates a new PhysicsObject.
     *
     * @param world            The world this object exists in.
     * @param initial          The ShipData this PhysicsObject will be created with
     */
    PhysicsObject(World world, ShipData initial) {
        // QueryableShipData.get(world).registerUpdateListener(this::shipDataUpdateListener);
        this.world = world;
        this.shipData = initial;
        if (!world.isRemote && initial.entityAttachment != null) {
            Entity carrier = this.getEntityPeggedTo();
            if (carrier != null) {
                ShipTransform transform = initial.entityAttachment.createTransform(carrier,
                        initial.getEntityAttachmentPoint(), initial.getShipTransform().getCenterCoord());
                initial.setShipTransform(transform);
                initial.setPrevTickShipTransform(transform);
            }
        }
        this.referenceBlockPos = this.getShipData().getChunkClaim().getRegionCenter();
        this.watchingPlayers = new ArrayList<>();
        this.physicsControllers = ConcurrentHashMap.newKeySet();
        this.physicsControllersImmutable = Collections.unmodifiableSet(this.physicsControllers);
        this.forceInducers = List.of();
        this.maintenanceProviders = ConcurrentHashMap.newKeySet();
        this.claimedChunkCache = new ClaimedChunkCacheController(this);
        MinecraftForge.EVENT_BUS.post(new ShipBlockDataLoadEvent(this.world, this.getBlockPositions(), null));
        this.shipTransformationManager = new ShipTransformationManager(this, this.getShipData().getShipTransform());
        this.physicsCalculations = new PhysicsCalculations(this);
        this.physicsCollideWith = new BlockSectionList();
        this.shipAligningToGrid = false;
        this.deconstructState = DeconstructState.NOT_DECONSTRUCTING;
        this.forceToUseShipDataTransform = false;
        this.ticksSinceShipTeleport = TICKS_SINCE_TELEPORT_TO_START_DRAGGING + 1; // Anything larger than TICKS_SINCE_TELEPORT_TO_START_DRAGGING works
        this.physicsReady = false;
        if (initial.entityAttachment != null) this.entityAttachmentTransform = initial.getShipTransform();

        // Note how this is last.
        if (world.isRemote) {
            this.shipRenderer = new PhysObjectRenderManager(this, this.referenceBlockPos);
            this.transformInterpolator = new SimpleEMATransformInterpolator(initial.getShipTransform(), initial.getShipBB(), .5);
        }
        else {
            this.shipRenderer = null;
            this.getShipTransformationManager().updateShipTransform(this.getShipData().getShipTransform());
            this.getShipTransformationManager().updatePhysicsTransform();
            this.getShipTransformationManager().updateShipBoundingBox();
            this.transformInterpolator = null;
        }
    }

    void onTick() {
        if (!this.world.isRemote) {
            boolean forceToUseShipDataTransformLocalCopy = this.forceToUseShipDataTransform;
            this.forceToUseShipDataTransform = false;
            if (forceToUseShipDataTransformLocalCopy && this.shipData.entityAttachment == null) {
                ShipTransform forcedTransform = this.shipData.getShipTransform();

                // This is BAD! Race condition! But I don't think this will cause any problems (I hope).
                this.getShipTransformationManager().setPrevPhysicsTransform(forcedTransform);
                this.getShipTransformationManager().setCurrentPhysicsTransform(forcedTransform);
                this.getShipTransformationManager().setPrevTickTransform(forcedTransform);
                this.getShipTransformationManager().setCurrentTickTransform(forcedTransform);
            }

            this.ticksSinceShipTeleport++;

            ShipTransform physicsTransform = this.getShipTransformationManager().getCurrentPhysicsTransform();
            ShipEntityAttachment attachment = this.shipData.entityAttachment;
            if (attachment != null) {
                ShipTransform previousTransform = this.shipTransformationManager.getCurrentTickTransform();
                physicsTransform = previousTransform;
                Entity carrier = this.getEntityPeggedTo();
                if (carrier != null) {
                    physicsTransform = attachment.createTransform(carrier, this.shipData.getEntityAttachmentPoint(),
                            this.getInertiaData().getGameTickCenterOfMass());
                }

                Vector3d previousCenter = new Vector3d(physicsTransform.getCenterCoord());
                previousTransform.transformPosition(previousCenter, TransformType.SUBSPACE_TO_GLOBAL);
                Vector3d velocity = new Vector3d(
                        physicsTransform.getPosX(), physicsTransform.getPosY(), physicsTransform.getPosZ()
                ).sub(previousCenter).mul(20D);
                Quaterniond rotationChange = physicsTransform.rotationQuaternion(TransformType.SUBSPACE_TO_GLOBAL)
                        .mul(previousTransform.rotationQuaternion(TransformType.SUBSPACE_TO_GLOBAL).conjugate());
                double yawChange = MathHelper.wrapDegrees(Math.toDegrees(2D * Math.atan2(rotationChange.y, rotationChange.w)));
                this.getPhysicsData().setLinearVelocity(velocity);
                this.getPhysicsData().setAngularVelocity(new Vector3d(0D, Math.toRadians(yawChange) * 20D, 0D));
                this.entityAttachmentTransform = physicsTransform;
            }
            this.getShipTransformationManager().updateShipTransform(physicsTransform);
            this.getShipTransformationManager().updateShipBoundingBox();
            // Copy the current and prev transforms into ShipData
            this.getShipData().setShipTransform(this.getShipTransformationManager().getCurrentTickTransform());
            this.getShipData().setPrevTickShipTransform(this.getShipTransformationManager().getPrevTickTransform());

            this.physicsReady = this.physicsCollideWith.onUpdate(this.world, this.getPhysicsTransformAABB());
        }
        else {
            ShipTransform attachedTransform = null;
            ShipEntityAttachment attachment = this.shipData.entityAttachment;
            Entity carrier = this.getEntityPeggedTo();
            if (attachment != null && carrier != null) {
                attachedTransform = attachment.createTransform(
                        carrier, this.shipData.getEntityAttachmentPoint(),
                        this.getInertiaData().getGameTickCenterOfMass()
                );
            }
            this.transformInterpolator.tickTransformInterpolator(attachedTransform);
            ShipTransform newTransform = this.transformInterpolator.getCurrentTickTransform();
            AxisAlignedBB newAABB = this.transformInterpolator.getCurrentAABB();

            this.shipData.setPrevTickShipTransform(this.shipData.getShipTransform());
            this.shipData.setShipTransform(newTransform);
            this.shipData.setShipBB(newAABB);

            this.shipTransformationManager.updateShipTransform(newTransform);
        }
        this.waterVolume.update(this);
        ShipBlockIgnition.tick(this);
    }

    // endregion

    // region More Methods
    /*
     * Encapsulation code past here.
     */

    @Nullable
    public Entity getEntityPeggedTo() {
        ShipEntityAttachment attachment = this.shipData.entityAttachment;
        if (attachment == null) {
            this.entityPeggedTo = null;
            return null;
        }
        if (this.world instanceof WorldServer serverWorld) {
            this.entityPeggedTo = serverWorld.getEntityFromUuid(attachment.entityUuid());
        } else if (this.entityPeggedTo == null
                || !attachment.entityUuid().equals(this.entityPeggedTo.getUniqueID())
                || this.world.getEntityByID(this.entityPeggedTo.getEntityId()) != this.entityPeggedTo) {
            this.entityPeggedTo = null;
            for (Entity entity : this.world.loadedEntityList) {
                if (attachment.entityUuid().equals(entity.getUniqueID())) {
                    this.entityPeggedTo = entity;
                    break;
                }
            }
        }
        if (this.entityPeggedTo == null || this.entityPeggedTo.isDead) return null;
        return this.entityPeggedTo;
    }

    // ===== Keep track of all Node Processors in a concurrent Set =====
    public void onSetTileEntity(BlockPos pos, TileEntity tileentity) {
        if (tileentity instanceof IPhysicsBlockController) {
            this.physicsControllers.add((IPhysicsBlockController) tileentity);
        }
    }

    public void onRemoveTileEntity(BlockPos pos) {
        this.physicsControllers.removeIf(next -> next.getNodePos().equals(pos));
    }

    // Do not allow anything external to modify the physics controllers Set.
    public Set<IPhysicsBlockController> getPhysicsControllersInShip() {
        return this.physicsControllersImmutable;
    }

    @Override
    public synchronized boolean addForceInducer(IShipForcesInducer forceInducer) {
        if (this.world.isRemote) {
            throw new IllegalStateException("Force inducers can only be registered on server-side ships");
        }
        if (this.forceInducers.contains(forceInducer)) return false;

        List<IShipForcesInducer> updatedInducers = new ArrayList<>(this.forceInducers);
        updatedInducers.add(forceInducer);
        updatedInducers.sort((forceInducerA, forceInducerB) -> {
            if (forceInducerA.applyForceLate() == forceInducerB.applyForceLate()) return 0;
            else if (forceInducerA.applyForceLate() && !forceInducerB.applyForceLate()) return 1;
            else return -1;
        });
        this.forceInducers = List.copyOf(updatedInducers);
        return true;
    }

    @Override
    public synchronized boolean removeForceInducer(IShipForcesInducer forceInducer) {
        if (!this.forceInducers.contains(forceInducer)) return false;

        List<IShipForcesInducer> updatedInducers = new ArrayList<>(this.forceInducers);
        boolean removed = updatedInducers.remove(forceInducer);
        this.forceInducers = List.copyOf(updatedInducers);
        return removed;
    }

    @Override
    public synchronized void clearForceInducers() {
        this.forceInducers = List.of();
    }

    @Override
    public boolean addMaintenanceProvider(@NotNull IShipMaintenanceProvider provider) {
        if (this.world.isRemote) {
            throw new IllegalStateException("Maintenance providers can only be registered on server-side ships");
        }
        return this.maintenanceProviders.add(provider);
    }

    @Override
    public boolean removeMaintenanceProvider(@NotNull IShipMaintenanceProvider provider) {
        return this.maintenanceProviders.remove(provider);
    }

    @Override
    public boolean hasActiveMaintenanceProvider() {
        for (IShipMaintenanceProvider provider : this.maintenanceProviders) {
            try {
                if (provider.canMaintainShip()) return true;
            }
            catch (RuntimeException exception) {
                this.maintenanceProviders.remove(provider);
                ValkyrienSkiesMod.LOGGER.error("Removing maintenance provider that failed for ship " + this.getUuid(), exception);
            }
        }
        return false;
    }

    /**
     * Invokes addon force callbacks on the physics thread.
     */
    public void applyForceInducers() {
        for (IShipForcesInducer forceInducer : this.forceInducers) {
            try {
                forceInducer.applyForces(this.physicsCalculations);
            }
            catch (RuntimeException exception) {
                this.removeForceInducer(forceInducer);
                ValkyrienSkiesMod.LOGGER.error(
                        "Removing force inducer that failed for ship " + this.getUuid(), exception
                );
            }
        }
    }

    /**
     * Returns true if this ship is aligned close enough to the grid that it is allowed to
     * deconstruct back to the world.
     */
    public boolean shouldShipBeDestroyed() {
        if (this.getBlockPositions().isEmpty()) {
            return true;
        }
        if (this.deconstructState.deconstructShip) {
            if (this.deconstructState.mustBeAlignedBeforeDeconstruct && !this.isShipAlignedToWorld()) return false;
            if (this.deconstructState.copyBlocks) {
                ShipTransform transform = this.getShipTransformationManager().getCurrentTickTransform();
                BlockPos centerDifference = new BlockPos(
                    Math.round(this.getCenterCoord().x() - transform.getPosX()),
                    Math.round(this.getCenterCoord().y() - transform.getPosY()),
                    Math.round(this.getCenterCoord().z() - transform.getPosZ())
                );
                for (BlockPos source : this.getBlockPositions()) {
                    if (this.world.isOutsideBuildHeight(source.subtract(centerDifference))) {
                        this.deconstructState = DeconstructState.NOT_DECONSTRUCTING;
                        this.shipAligningToGrid = false;
                        ValkyrienSkiesMod.LOGGER.warn("Ship disassembly canceled because a destination exceeds the world build height: {}", this.getUuid());
                        return false;
                    }
                }
            }
            return true;
        }
        return false;
    }

    public boolean isShipAlignedToWorld() {
        // The quaternion with the ship's orientation
        Quaterniondc shipQuat = this.getShipTransformationManager().getCurrentTickTransform().rotationQuaternion(TransformType.SUBSPACE_TO_GLOBAL);

        // Only allow a ship to be deconstructed if the angle between the grid and its orientation is less than half a degree.
        return Math.toDegrees(shipQuat.angle()) < 2;
    }

    public void destroyShip() {
        PhysicsStickController.release(this);
        this.physicsReady = false;
        this.maintenanceProviders.clear();
        //copy all the blocks from the ship to the world
        if (!this.getBlockPositions().isEmpty()) {
            if (this.deconstructState.copyBlocks) {
                MutableBlockPos newPos = new MutableBlockPos();

                ShipTransform currentTransform = this.getShipTransformationManager().getCurrentTickTransform();
                Vector3dc position = new Vector3d(currentTransform.getPosX(), currentTransform.getPosY(), currentTransform.getPosZ());

                BlockPos centerDifference = new BlockPos(
                        Math.round(this.getCenterCoord().x() - position.x()),
                        Math.round(this.getCenterCoord().y() - position.y()),
                        Math.round(this.getCenterCoord().z() - position.z())
                );

                this.waterVolume.update(this);
                ShipWaterVolume.Snapshot waterSnapshot = this.waterVolume.getSnapshot();
                Runnable restoreCapabilities = BlockRelocation.prepare(
                        this.world, this.getBlockPositions(),
                        BlockPos.ORIGIN.subtract(centerDifference), false
                );

                TLongObjectHashMap<Chunk> changedChunks = MoveBlocks.copyBlocksToWorld(
                        this.world, this.getBlockPositions(),
                        this.claimedChunkCache, centerDifference, waterSnapshot
                );

                Collection<Chunk> relitChunks = ShipLighting.relightWorldChunks(this.world, changedChunks.valueCollection());
                for (BlockPos oldPos : this.getBlockPositions()) {
                    newPos.setPos(oldPos.getX() - centerDifference.getX(), oldPos.getY() - centerDifference.getY(), oldPos.getZ() - centerDifference.getZ());
                    if (!this.world.isOutsideBuildHeight(newPos)) this.world.checkLightFor(EnumSkyBlock.BLOCK, newPos);
                }

                // Deliver completed terrain and lighting before removing the ship's client chunks.
                WorldServer serverWorld = (WorldServer) this.world;
                for (Chunk chunk : relitChunks) {
                    PlayerChunkMapEntry entry = serverWorld.getPlayerChunkMap().getEntry(chunk.x, chunk.z);
                    if (entry == null || !entry.isSentToPlayers()) continue;
                    entry.update();
                    int sectionMask = 0;
                    int sectionCount = Math.min(chunk.getBlockStorageArray().length, Integer.SIZE);
                    for (int section = 0; section < sectionCount; section++) {
                        if (chunk.getBlockStorageArray()[section] != null) sectionMask |= 1 << section;
                    }
                    // Partial chunk packets retain allocated air sections carrying propagated light.
                    int fullChunkSectionMask = -1 >>> (Integer.SIZE - sectionCount);
                    if (sectionMask == fullChunkSectionMask) {
                        entry.sendPacket(new SPacketChunkData(chunk, sectionMask & ~1));
                        entry.sendPacket(new SPacketChunkData(chunk, 1));
                    }
                    else if (sectionMask != 0) entry.sendPacket(new SPacketChunkData(chunk, sectionMask));
                }

                restoreCapabilities.run();
                BlockRelocation.relocatePlayerBeds(serverWorld, this.getChunkClaim()::containsBlock,
                        BlockPos.ORIGIN.subtract(centerDifference));

                //the blocks discard the ship's remaining rotation when they return to the world grid
                //project associated entities through that same transform so their contact points still line up
                for (Entity entity : this.world.loadedEntityList) {
                    if (entity.isDead) continue;

                    IEntityShipDraggable draggable = entity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
                    if (draggable == null) continue;

                    ShipData touchedShip = draggable.getLastTouchedShip();
                    if (draggable.getTicksSinceTouchedShip() >= VSConfig.ticksToStickToShip) continue;
                    if (touchedShip == null || !touchedShip.getUuid().equals(this.shipData.getUuid())) continue;

                    Vector3d deconstructedPosition = new Vector3d(entity.posX, entity.posY, entity.posZ);
                    currentTransform.transformPosition(deconstructedPosition, TransformType.GLOBAL_TO_SUBSPACE);
                    deconstructedPosition.sub(centerDifference.getX(), centerDifference.getY(), centerDifference.getZ());

                    entity.setPosition(deconstructedPosition.x, deconstructedPosition.y, deconstructedPosition.z);
                    entity.prevPosX = deconstructedPosition.x;
                    entity.prevPosY = deconstructedPosition.y;
                    entity.prevPosZ = deconstructedPosition.z;
                    entity.lastTickPosX = deconstructedPosition.x;
                    entity.lastTickPosY = deconstructedPosition.y;
                    entity.lastTickPosZ = deconstructedPosition.z;

                    draggable.setLastTouchedShip(null);
                    draggable.setTicksSinceTouchedShip(VSConfig.ticksToStickToShip);
                    draggable.setTicksPartOfGround(0);
                    draggable.setAddedLinearVelocity(new Vector3d());
                    draggable.setAddedYawVelocity(0D);
                    draggable.clearPendingShipPosition();

                    if (entity instanceof EntityPlayerMP player) {
                        player.connection.setPlayerLocation(
                                deconstructedPosition.x,
                                deconstructedPosition.y,
                                deconstructedPosition.z,
                                player.rotationYaw,
                                player.rotationPitch
                        );
                    }
                    serverWorld.getEntityTracker().sendToTracking(entity, new SPacketEntityTeleport(entity));
                }
            }
        }

        //send the ship chunk unloads after the replacement block updates
        //clients keep colliding with the ship until its static world blocks have arrived,
        //so entities remain at their last world-space position during teardown
        List<EntityPlayerMP> watchersCopy = List.copyOf(this.getWatchingPlayers());
        for (ChunkPos chunkPos : this.getChunkClaim()) {
            SPacketUnloadChunk unloadPacket = new SPacketUnloadChunk(chunkPos.x, chunkPos.z);
            for (EntityPlayerMP watchingPlayer : watchersCopy) {
                watchingPlayer.connection.sendPacket(unloadPacket);
            }
        }
        this.getWatchingPlayers().clear();

        //delete all the old ship chunks
        this.getClaimedChunkCache().deleteShipChunksFromWorld();
    }

    public Vector3dc getCenterCoord() {
        return this.getShipData().getShipTransform().getCenterCoord();
    }

    // region VS API Functions
    @Override
    @NotNull
    public Vec3d rotateVector(@NotNull Vec3d vector, @NotNull TransformType transformType) {
        if (this.world.isRemote) return this.shipTransformationManager.getRenderTransform().rotate(vector, transformType);
        IShipWorld shipWorld = this.world.getCapability(VSCapabilityRegistry.VS_SHIP_WORLD, null);
        if (shipWorld != null && shipWorld.getManager() instanceof WorldServerShipManager manager && manager.isPhysicsThread()) {
            return this.shipTransformationManager.getCurrentPhysicsTransform().rotate(vector, transformType);
        }
        return this.shipTransformationManager.getCurrentTickTransform().rotate(vector, transformType);
    }

    @Override
    @NotNull
    public Vec3d transformVector(@NotNull Vec3d vector, @NotNull TransformType transformType) {
        if (this.world.isRemote) return this.shipTransformationManager.getRenderTransform().transform(vector, transformType);
        IShipWorld shipWorld = this.world.getCapability(VSCapabilityRegistry.VS_SHIP_WORLD, null);
        if (shipWorld != null && shipWorld.getManager() instanceof WorldServerShipManager manager && manager.isPhysicsThread()) {
            return this.shipTransformationManager.getCurrentPhysicsTransform().transform(vector, transformType);
        }
        return this.shipTransformationManager.getCurrentTickTransform().transform(vector, transformType);
    }

    // endregion

    /**
     * Gets the chunk at chunkX and chunkZ.
     *
     * @see ClaimedChunkCacheController#getChunkAt(int, int)
     */
    public Chunk getChunkAt(int chunkX, int chunkZ) {
        return this.claimedChunkCache.getChunkAt(chunkX, chunkZ);
    }

    public AxisAlignedBB getShipBoundingBox() {
        return this.getShipData().getShipBB();
    }

    public void setShipBoundingBox(AxisAlignedBB shipBoundingBox) {
        this.getShipData().setShipBB(shipBoundingBox);
    }

    public void unload() {
        PhysicsStickController.release(this);
        this.physicsReady = false;
        if (!this.world.isRemote) ShipEntityUnloading.unload(this.world, this.shipData);
        for (Entity entity : this.world.loadedEntityList) {
            IEntityShipDraggable draggable = entity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
            if (draggable != null) EntityDraggable.clearUnloadedShipTracking(draggable, this.shipData.getUuid());
        }
        this.maintenanceProviders.clear();
        this.watchingPlayers.clear();
        this.physicsCollideWith.close();
        if (!this.getWorld().isRemote) {
            ChunkProviderServer provider = (ChunkProviderServer) this.getWorld().getChunkProvider();
            for (ChunkPos chunkPos : this.getChunkClaim()) {
                provider.queueUnload(this.claimedChunkCache.getChunkAt(chunkPos.x, chunkPos.z));
            }
        }
        else {
            ChunkProviderClient provider = (ChunkProviderClient) this.getWorld().getChunkProvider();
            for (ChunkPos chunkPos : this.getChunkClaim()) {
                provider.unloadChunk(chunkPos.x, chunkPos.z);
            }
            this.getShipRenderer().killRenderers();
        }
    }

    /**
     * We allow a ship to be loaded by the client before all the chunks have arrived. So this handles behavior
     * when a ship chunk arrives for an already loaded ship.
     */
    @SideOnly(Side.CLIENT)
    public void updateChunk(@Nonnull Chunk chunk) {
        if (!this.getChunkClaim().containsChunk(chunk.x, chunk.z)) {
            throw new IllegalStateException("Ship " + this.getShipData() + " does not contain chunk " + chunk);
        }
        if (this.claimedChunkCache == null) {
            throw new IllegalStateException("Claimed chunk cache was null for ship " + this.getShipData());
        }
        if (this.shipRenderer == null) {
            throw new IllegalStateException("Ship renderer was null for ship " + this.getShipData());
        }
        this.claimedChunkCache.updateChunk(chunk);
        this.waterVolume.markDirty();
        MinecraftForge.EVENT_BUS.post(new ShipBlockDataLoadEvent(this.world, this.getBlockPositions(), chunk));
        this.shipRenderer.updateChunk(chunk);
    }

    public enum DeconstructState {
        NOT_DECONSTRUCTING(false, false, false),
        DECONSTRUCT_NORMAL(true, true, true),
        DECONSTRUCT_IMMEDIATE_NO_COPY(true, false, false);

        private final boolean deconstructShip;
        private final boolean copyBlocks;
        private final boolean mustBeAlignedBeforeDeconstruct;

        DeconstructState(boolean deconstructShip, boolean copyBlocks, boolean mustBeAlignedBeforeDeconstruct) {
            this.deconstructShip = deconstructShip;
            this.copyBlocks = copyBlocks;
            this.mustBeAlignedBeforeDeconstruct = mustBeAlignedBeforeDeconstruct;
        }

        public boolean isDeconstructShip() {
            return this.deconstructShip;
        }

        public boolean isCopyBlocks() {
            return this.copyBlocks;
        }

        public boolean isMustBeAlignedBeforeDeconstruct() {
            return this.mustBeAlignedBeforeDeconstruct;
        }
    }

    public AxisAlignedBB getPhysicsTransformAABB() {
        return this.getPhysicsTransformAABB(this.getShipTransformationManager().getCurrentPhysicsTransform());
    }

    @Nullable
    public AxisAlignedBB getPhysicsTransformAABB(@Nonnull ShipTransform transform) {
        AxisAlignedBB subspaceBB = this.getBlockPositions().makeAABB();
        if (subspaceBB == null) {
            // The aabbMaker didn't know what the aabb was, just don't update the aabb for now.
            return null;
        }
        // Expand subspaceBB by 1 to fit the block grid.
        subspaceBB = subspaceBB.expand(1, 1, 1);
        // Now transform the subspaceBB to world coordinates
        TransformedAABB largerPoly = new TransformedAABB(subspaceBB, transform,
                TransformType.SUBSPACE_TO_GLOBAL);
        // Set the ship AABB to that of the polygon and return.
        return largerPoly.getEnclosedAABB();
    }

    /**
     * Reports whether the latest terrain collision scan completed. The physics backend
     * installs the scan's colliders before allowing the ship to move within its range.
     */
    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public boolean isPhysicsReady() {
        return this.physicsReady && this.physicsCollideWith.getCollisionSnapshot().isReadyFor(this.getPhysicsTransformAABB());
    }

    /**
     * A thread safe way of accessing tile entities within a ship. Not guaranteed to provide the most up to do tile.
     */
    @SuppressWarnings("unused") // This is used by vs-control >.<
    @Nullable
    public TileEntity getShipTile(@Nonnull BlockPos pos) {
        Chunk chunk = this.claimedChunkCache.getChunkAt(pos.getX() >> 4, pos.getZ() >> 4);
        if (chunk != null) {
            return chunk.getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK);
        } else {
            return null;
        }
    }

    public List<EntityPlayerMP> getWatchingPlayers() {
        return this.watchingPlayers;
    }

    public PhysObjectRenderManager getShipRenderer() {
        return this.shipRenderer;
    }

    public BlockPos getReferenceBlockPos() {
        return this.referenceBlockPos;
    }

    public ShipTransformationManager getShipTransformationManager() {
        return this.shipTransformationManager;
    }

    public PhysicsCalculations getPhysicsCalculations() {
        return this.physicsCalculations;
    }

    public BlockSectionList getPhysicsCollideWith() {
        return this.physicsCollideWith;
    }

    public ClaimedChunkCacheController getClaimedChunkCache() {
        return this.claimedChunkCache;
    }

    public World getWorld() {
        return this.world;
    }

    public ShipData getShipData() {
        return this.shipData;
    }

    public ITransformInterpolator getTransformInterpolator() {
        return this.transformInterpolator;
    }

    public boolean isShipAligningToGrid() {
        return this.shipAligningToGrid;
    }

    public void setShipAligningToGrid(boolean shipAligningToGrid) {
        this.shipAligningToGrid = shipAligningToGrid;
    }

    @Nonnull
    public DeconstructState getDeconstructState() {
        return this.deconstructState;
    }

    public void setDeconstructState(@Nonnull DeconstructState deconstructState) {
        this.deconstructState = deconstructState;
    }

    public void setForceToUseShipDataTransform(boolean forceToUseShipDataTransform) {
        this.forceToUseShipDataTransform = forceToUseShipDataTransform;
    }

    public int getTicksSinceShipTeleport() {
        return this.ticksSinceShipTeleport;
    }

    public void setTicksSinceShipTeleport(int ticksSinceShipTeleport) {
        this.ticksSinceShipTeleport = ticksSinceShipTeleport;
    }

    public VSChunkClaim getChunkClaim() {
        return this.shipData.getChunkClaim();
    }

    public UUID getUuid() {
        return this.shipData.getUuid();
    }

    public ShipTransform getShipTransform() {
        return this.shipData.getShipTransform();
    }

    public ShipTransform getPrevTickShipTransform() {
        return this.shipData.getPrevTickShipTransform();
    }

    public AxisAlignedBB getShipBB() {
        return this.shipData.getShipBB();
    }

    public ShipPhysicsData getPhysicsData() {
        return this.shipData.getPhysicsData();
    }

    public ShipInertiaData getInertiaData() {
        return this.shipData.getInertiaData();
    }

    public ShipWaterVolume getWaterVolume() {
        return this.waterVolume;
    }

    public IBlockPosSetAABB getBlockPositions() {
        return this.shipData.getBlockPositions();
    }

    public boolean isPhysicsEnabled() {
        return this.shipData.isPhysicsEnabled();
    }

    public void setPhysicsEnabled(boolean value) {
        this.shipData.setPhysicsEnabled(value);
    }

    public void detachFromEntity() {
        this.shipData.detachFromEntity();
        this.entityAttachmentTransform = null;
        this.physicsCalculations.setForceToUseGameTransform(true);
        this.setForceToUseShipDataTransform(true);
    }

    @NotNull
    public String getName() {
        return this.shipData.getName();
    }

    //-----misc IShipData boilerplate-----
    public void setDeconstruct(boolean value) {
        this.deconstructState = value ? DeconstructState.DECONSTRUCT_NORMAL : DeconstructState.NOT_DECONSTRUCTING;
    }

    public boolean isDeconstructing() {
        return this.deconstructState == DeconstructState.DECONSTRUCT_NORMAL;
    }
}
