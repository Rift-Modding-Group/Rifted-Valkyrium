package org.valkyrienskies.mod.common.util;

import net.minecraft.block.Block;
import net.minecraft.block.BlockHorizontal;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLiving;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.projectile.EntityFireball;
import net.minecraft.init.SoundEvents;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.server.SPacketSoundEffect;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.Tuple;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.apache.commons.lang3.tuple.ImmutablePair;
import org.jetbrains.annotations.NotNull;
import org.joml.Matrix4dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.mod.common.ValkyrienSkiesMod;
import org.valkyrienskies.mod.common.annotation.LegacyContent;
import org.valkyrienskies.mod.common.capability.VSCapabilityRegistry;
import org.valkyrienskies.mod.common.capability.VSWorldDataCapability;
import org.valkyrienskies.mod.common.capability.anchored_mount.IShipAnchoredMount;
import org.valkyrienskies.mod.common.capability.anchored_mount.ImplCapabilityShipAnchoredMount;
import org.valkyrienskies.mod.common.capability.ship_world.IShipWorld;
import org.valkyrienskies.mod.common.entity.EntityMountable;
import org.valkyrienskies.mod.common.network.MessageOarShip;
import org.valkyrienskies.mod.common.physics.BlockPhysicsDetails;
import org.valkyrienskies.mod.common.ships.QueryableShipData;
import org.valkyrienskies.mod.common.ships.ShipData;
import org.valkyrienskies.mod.common.ships.fluids.ShipWaterVolume;
import org.valkyrienskies.mod.common.ships.block_relocation.BlockFinder;
import org.valkyrienskies.mod.common.ships.chunk_claims.ShipChunkAllocator;
import org.valkyrienskies.mod.common.ships.entity_interaction.EntityShipMountData;
import org.valkyrienskies.mod.common.ships.entity_interaction.EntityDraggable;
import org.valkyrienskies.mod.common.ships.ship_transform.CoordinateSpaceType;
import org.valkyrienskies.mod.common.ships.ship_world.IPhysObjectWorld;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.ships.ship_world.WorldServerShipManager;
import org.valkyrienskies.mod.common.config.VSConfig;
import valkyrienwarfare.api.*;
import valkyrienwarfare.api.event.ShipFluidSupportEvent;

import javax.annotation.Nullable;
import javax.annotation.ParametersAreNonnullByDefault;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.ToIntFunction;

/**
 * This class contains various helper functions for Valkyrien Skies.
 */
@ParametersAreNonnullByDefault
public final class ValkyrienUtils {
    private ValkyrienUtils() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * The liver of this mod. Returns the PhysicsObject that managed the given pos in the given
     * world.
     *
     * @param world The World we are in
     * @param pos   A BlockPos within the physics object space.
     * @return The PhysicsObject that owns the chunk at pos within the given world.
     */
    @NotNull
    public static Optional<PhysicsObject> getPhysoManagingBlock(@Nullable World world, @Nullable BlockPos pos) {
        return RiftedValkyriumAPI.getPhysoManagingBlock(world, pos).map(PhysicsObject.class::cast);
    }

    /**
     * Get ship data from a given position as an Optional.
     * */
    @NotNull
    public static Optional<ShipData> getShipManagingBlock(@Nullable World world, @Nullable BlockPos pos) {
        return RiftedValkyriumAPI.getShipManagingBlock(world, pos).map(ShipData.class::cast);
    }

    /**
     * If the given AxisAlignedBB is in ship space, then this will return that AxisAlignedBB
     * transformed to global space. Otherwise it just returns the input AxisAlignedBB.
     */
    @NotNull
    public static AxisAlignedBB getAABBInGlobal(AxisAlignedBB axisAlignedBB, @Nullable World world, @Nullable BlockPos pos) {
        Optional<PhysicsObject> physicsObject = ValkyrienUtils.getPhysoManagingBlock(world, pos);
        if (physicsObject.isPresent()) {
            // We're in a physics object; convert the bounding box to a polygon; put its coordinates
            // in global space, and then return the bounding box that encloses all the points.
            TransformedAABB bbAsPoly = new TransformedAABB(axisAlignedBB, physicsObject.get()
                    .getShipTransformationManager()
                    .getRenderTransform(), TransformType.SUBSPACE_TO_GLOBAL);
            return bbAsPoly.getEnclosedAABB();
        }
        else return axisAlignedBB;
    }

    /**
     * Resolves a fixed mount's block position in ship coordinates.
     */
    @Nullable
    public static BlockPos getShipAnchoredPosition(Entity entity) {
        IShipAnchoredMount mount = ImplCapabilityShipAnchoredMount.getAlignedMount(entity);
        if (mount == null || mount.isTickingInShipSpace() || !mount.isAnchoredToShip() && !mount.tryAnchorMount(entity)) return null;
        return mount.getLocalAnchorBlock();
    }

    @NotNull
    public static Vec3d getPlayerLook(EntityPlayer player, float partialTicks) {
        float pitch = player.prevRotationPitch + (player.rotationPitch - player.prevRotationPitch) * partialTicks;
        float yaw = player.prevRotationYaw + (player.rotationYaw - player.prevRotationYaw) * partialTicks;
        Vec3d direction = Vec3d.fromPitchYaw(pitch, yaw);
        EntityShipMountData mount = getMountedShipAndPos(player);
        if (mount.isMounted()) {
            return mount.mountedShip().getShipTransformationManager().getRenderTransform()
                    .rotate(direction, TransformType.SUBSPACE_TO_GLOBAL);
        }
        return direction;
    }

    @NotNull
    public static EntityShipMountData getMountedShipAndPos(Entity entity) {
        if (!entity.isRiding() && ImplCapabilityShipAnchoredMount.isAlignedEntity(entity.getClass())) {
            IShipAnchoredMount anchor = entity.getCapability(VSCapabilityRegistry.VS_SHIP_ANCHORED_MOUNT, null);
            if (anchor != null && anchor.isTickingInShipSpace()) return new EntityShipMountData();
            if (anchor != null && (anchor.isAnchoredToShip() || anchor.tryAnchorMount(entity))) {
                Optional<PhysicsObject> ship = getPhysoManagingBlock(entity.world, anchor.getLocalAnchorBlock());
                if (ship.isPresent()) return new EntityShipMountData(ship.get(), anchor.getLocalMountPos());
            }
        }

        EntityShipMountData sleepingPlayerMount = getSleepingPlayerShipAndPos(entity);
        if (sleepingPlayerMount.isMounted()) {
            return sleepingPlayerMount;
        }

        Entity ridingEntity = entity.getRidingEntity();
        if (ridingEntity instanceof EntityMountable mountable) {
            Optional<PhysicsObject> mountedShip = mountable.getMountedShip();
            if (mountedShip.isPresent()) {
                return new EntityShipMountData(mountedShip.get(), mountable.getMountPos());
            }
        }

        return getAnchoredMountShipAndPos(entity);
    }

    /**
     * position of player on ship when sleepin on bed attached to it
     * */
    @NotNull
    public static EntityShipMountData getSleepingPlayerShipAndPos(Entity entity) {
        if (!(entity instanceof EntityPlayer player) || !player.isPlayerSleeping() || player.bedLocation == null) {
            return new EntityShipMountData();
        }

        Optional<PhysicsObject> mountedShip = getPhysoManagingBlock(player.world, player.bedLocation);
        if (mountedShip.isEmpty()) return new EntityShipMountData();

        IBlockState state = player.world.isBlockLoaded(player.bedLocation) ? player.world.getBlockState(player.bedLocation) : null;
        boolean isBed = state != null && state.getBlock().isBed(state, player.world, player.bedLocation, player);
        EnumFacing facing = isBed && state.getBlock() instanceof BlockHorizontal ? state.getValue(BlockHorizontal.FACING) : null;

        double offsetX = facing == null ? 0.5D : 0.5D + facing.getXOffset() * 0.4D;
        double offsetZ = facing == null ? 0.5D : 0.5D + facing.getZOffset() * 0.4D;
        Vec3d localSleepingPosition = new Vec3d(
                player.bedLocation.getX() + offsetX,
                player.bedLocation.getY() + 0.6875D,
                player.bedLocation.getZ() + offsetZ
        );
        return new EntityShipMountData(mountedShip.get(), localSleepingPosition);
    }

    /**
     * Resolves a rider's position using its carrier's passenger placement in ship coordinates.
     */
    @NotNull
    public static EntityShipMountData getAnchoredMountShipAndPos(Entity entity) {
        Entity ridingEntity = entity.getRidingEntity();
        if (ridingEntity == null) return new EntityShipMountData();

        IShipAnchoredMount anchoredMount = ImplCapabilityShipAnchoredMount.getAlignedMount(ridingEntity);
        EntityShipMountData carrierMountData;
        if (anchoredMount != null && (anchoredMount.isAnchoredToShip() || anchoredMount.tryAnchorMount(ridingEntity))) {
            Optional<PhysicsObject> mountedShip = getPhysoManagingBlock(ridingEntity.world, anchoredMount.getLocalAnchorBlock());
            if (mountedShip.isEmpty()) return new EntityShipMountData();
            carrierMountData = new EntityShipMountData(mountedShip.get(), anchoredMount.getLocalMountPos());
        }
        else carrierMountData = getMountedShipAndPos(ridingEntity);
        if (!carrierMountData.isMounted()) return new EntityShipMountData();

        PhysicsObject mountedShip = carrierMountData.mountedShip();
        Vec3d localPassengerPosition = EntityDraggable.getShipLocalPassengerPosition(
                ridingEntity, entity, carrierMountData.mountPos(),
                mountedShip.getShipTransformationManager().getCurrentTickTransform()
        );
        return new EntityShipMountData(mountedShip, localPassengerPosition);
    }

    public static void fixEntityToShip(Entity toFix, Vector3dc posInLocal, PhysicsObject mountingShip) {
        World world = mountingShip.getWorld();
        EntityMountable entityMountable = new EntityMountable(world, JOML.toMinecraft(posInLocal),
                CoordinateSpaceType.SUBSPACE_COORDINATES, mountingShip.getReferenceBlockPos());
        world.spawnEntity(entityMountable);
        toFix.startRiding(entityMountable);
    }

    @NotNull
    private static VSWorldDataCapability getWorldDataCapability(World world) {
        VSWorldDataCapability worldData = world.getCapability(VSCapabilityRegistry.VS_WORLD_DATA, null);
        if (worldData == null) {
            // I hate it when other mods add their custom worlds without calling the forge world
            // load events, so I don't feel bad crashing the game here. Although we could also get
            // away with just adding the capability to world instead of crashing.
            throw new IllegalStateException("World " + world + " doesn't have an VSWorldDataCapability. This is wrong!");
        }

        return worldData;
    }

    public static boolean notInFakeWorldBlacklist(World world) {
        for (String worldname : VSConfig.fakeDimensionBlacklist) {
            if (world.toString().contains(worldname)) {
                return false;
            }
        }
        return true;
    }

    /**
     * This method basically grabs the {@link VSWorldDataCapability} capability from the world
     * and then returns the {@link QueryableShipData} associated with it
     *
     * @param world The world we are getting the QueryableShipData from
     * @return The QueryableShipData corresponding to the given world
     */
    @NotNull
    public static QueryableShipData getQueryableData(World world) {
        return getWorldDataCapability(world).get().getQueryableShipData();
    }

    /**
     * This method basically grabs the {@link VSWorldDataCapability} capability from the world
     * and then returns the {@link ShipChunkAllocator} associated with it
     *
     * @param world The world we are getting the QueryableShipData from
     * @return The QueryableShipData corresponding to the given world
     */
    @NotNull
    public static ShipChunkAllocator getShipChunkAllocator(World world) {
        return getWorldDataCapability(world).get().getShipChunkAllocator();
    }

    @NotNull
    public static WorldServerShipManager getServerShipManager(World world) {
        IShipWorld shipWorld = world.getCapability(VSCapabilityRegistry.VS_SHIP_WORLD, null);
        if (shipWorld == null) {
            throw new RuntimeException("IShipWorld doesn't appear to exist!");
        }
        return (WorldServerShipManager) shipWorld.getManager();
    }

    /**
     * Queues a new ship for assembly at a block-aligned world position.
     *
     * @return the queued ship data, or null if assembly is cancelled
     * @deprecated use {@link RiftedValkyriumAPI#createNewShip(WorldServer, BlockPos)}
     */
    @Deprecated
    @Nullable
    public static ShipData createNewShip(World world, BlockPos initialPosition) {
        if (!(world instanceof WorldServer serverWorld)) {
            throw new IllegalStateException("Cannot create a ship outside a server world: " + world);
        }

        return (ShipData) RiftedValkyriumAPI.createNewShip(serverWorld, initialPosition);
    }

    /**
     * Queues a new ship at an arbitrary world position without requiring a controller block.
     *
     * @return the queued ship data, or null if assembly is cancelled
     * @deprecated use {@link RiftedValkyriumAPI#createNewShip(WorldServer, Vec3d)}
     */
    @Deprecated
    @Nullable
    public static ShipData createNewShip(World world, Vector3dc initialPosition) {
        if (!(world instanceof WorldServer serverWorld)) {
            throw new IllegalStateException("Cannot create a ship outside a server world: " + world);
        }

        Vec3d position = new Vec3d(initialPosition.x(), initialPosition.y(), initialPosition.z());
        return (ShipData) RiftedValkyriumAPI.createNewShip(serverWorld, position);
    }

    @NotNull
    public static Iterable<PhysicsObject> getPhysosLoadedInWorld(World world) {
        IShipWorld shipWorld = world.getCapability(VSCapabilityRegistry.VS_SHIP_WORLD, null);
        if (shipWorld == null) {
            throw new RuntimeException("IShipWorld doesn't appear to exist!");
        }
        return shipWorld.getManager().getAllLoadedPhysObj();
    }

    /**
     * Exclusively used by the physics infuser to assemble ships.
     * @deprecated use {@link RiftedValkyriumAPI#createNewShip(WorldServer, Vec3d)}
     */
    @Deprecated
    @LegacyContent
    public static void assembleShipAsOrderedByPlayer(
            World worldIn, @Nullable EntityPlayerMP creator,
            BlockPos physicsInfuserPos, BlockFinder.BlockFinderType blockFinderType
    ) {
        if (worldIn.isRemote) {
            throw new IllegalStateException("This method cannot be invoked on client side!");
        }
        if (!(worldIn instanceof WorldServer)) {
            throw new IllegalStateException("The world " + worldIn + " wasn't an instance of WorldServer");
        }

        ShipBlockBlacklist blockBlacklist = switch (blockFinderType) {
            case FIND_ALLOWED_BLOCKS -> {
                Set<IBlockState> blacklist = new HashSet<>();
                for (String blockId : VSConfig.shipSpawnDetectorBlacklist) {
                    try {
                        ImmutablePair<String, Integer> blockNameAndMeta = getRegistryNameAndMeta(blockId, -1);
                        Block block = Block.getBlockFromName(blockNameAndMeta.getLeft());
                        if (block == null) continue;

                        for (IBlockState state : block.getBlockState().getValidStates()) {
                            if (blockNameAndMeta.getRight() < 0 || block.getMetaFromState(state) == blockNameAndMeta.getRight()) {
                                blacklist.add(state);
                            }
                        }
                    }
                    catch (IllegalArgumentException exception) {
                        ValkyrienSkiesMod.LOGGER.warn(
                                "Ignoring shipSpawnDetectorBlacklist entry '{}'; invalid block selector", blockId
                        );
                    }
                }
                yield (world, position, state) -> blacklist.contains(state);
            }
            case FIND_ALL_BLOCKS -> (candidateWorld, position, state) ->
                    BlockPhysicsDetails.blocksToNotPhysicsInfuse.contains(state.getBlock());
            case FIND_SINGLE_BLOCK -> (candidateWorld, position, state) -> true;
        };
        RiftedValkyriumAPI.createNewShip(
                (WorldServer) worldIn, physicsInfuserPos,
                new ShipBuildOptions().setShipBlockBlacklist(blockBlacklist)
        );
    }

    @Nullable
    public static IPhysObjectWorld getPhysObjWorld(@Nullable World world) {
        if (world == null) return null;
        IShipWorld shipWorld = world.getCapability(VSCapabilityRegistry.VS_SHIP_WORLD, null);
        if (shipWorld == null) return null;
        return shipWorld.getManager();
    }

    /**
     * Applies the given transform matrix to the position/velocity/look of the given entity.
     * @param transform The transform matrix to be applied.
     * @param entity The entity that will be transformed.
     */
    public static void transformEntity(final Matrix4dc transform, final Entity entity, final boolean transformEntityBoundingBox) {
        Vec3d entityLookMc = entity.getLook(1.0F);

        Vector3d entityPos = new Vector3d(entity.posX, entity.posY, entity.posZ);
        Vector3d entityLook = new Vector3d(entityLookMc.x, entityLookMc.y, entityLookMc.z);
        Vector3d entityMotion = new Vector3d(entity.motionX, entity.motionY, entity.motionZ);

        if (entity instanceof EntityFireball ball) {
            entityMotion.x = ball.accelerationX;
            entityMotion.y = ball.accelerationY;
            entityMotion.z = ball.accelerationZ;
        }

        transform.transformPosition(entityPos);
        transform.transformDirection(entityLook);
        transform.transformDirection(entityMotion);

        entityLook.normalize();

        // This is correct, works properly when tested with cows
        if (entity instanceof EntityLiving living) {
            living.rotationYawHead = entity.rotationYaw;
            living.prevRotationYawHead = entity.rotationYaw;
        }

        // Get the player pitch/yaw from the look vector
        final Tuple<Double, Double> pitchYawTuple = VSMath.getPitchYawFromVector(new Vector3d(entityLook.x, entityLook.y, entityLook.z));
        entity.rotationPitch = pitchYawTuple.getFirst().floatValue();
        entity.rotationYaw = pitchYawTuple.getSecond().floatValue();

        if (entity instanceof EntityFireball ball) {
            ball.accelerationX = entityMotion.x;
            ball.accelerationY = entityMotion.y;
            ball.accelerationZ = entityMotion.z;
        }

        entity.motionX = entityMotion.x;
        entity.motionY = entityMotion.y;
        entity.motionZ = entityMotion.z;

        if (transformEntityBoundingBox) {
            // Transform the bounding box too
            final AxisAlignedBB oldBB = entity.getEntityBoundingBox();
            final TransformedAABB newBBPoly = new TransformedAABB(oldBB, transform);
            final AxisAlignedBB newBB = newBBPoly.getEnclosedAABB();

            final double oldBBSize = (oldBB.maxX - oldBB.minX) * (oldBB.maxY - oldBB.minY) * (oldBB.maxZ - oldBB.minZ);
            final double newBBSize = (newBB.maxX - newBB.minX) * (newBB.maxY - newBB.minY) * (newBB.maxZ - newBB.minZ);
            final double scaleFactor = Math.pow(oldBBSize / newBBSize, 1.0 / 3.0);

            // Scale the bounding box such that the new bounding box is the same size as the old bounding box.
            final AxisAlignedBB newBBScaled = newBB.grow(
                    (scaleFactor - 1) * (newBB.maxX - newBB.minX) / 2.0,
                    (scaleFactor - 1) * (newBB.maxY - newBB.minY) / 2.0,
                    (scaleFactor - 1) * (newBB.maxZ - newBB.minZ) / 2.0
            );

            entity.setPosition(entityPos.x, entityPos.y, entityPos.z);
            entity.setEntityBoundingBox(newBBScaled);
        }
        else {
            // Just use the regular bounding box
            entity.setPosition(entityPos.x, entityPos.y, entityPos.z);
        }
    }

    /**
     * Used for bad code that tries reading tile entities from a non game thread. But hey it works (mostly).
     */
    @Nullable
    public static TileEntity getTileEntitySafe(World world, BlockPos pos) {
        return world.getChunk(pos).getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK);
    }

    /**
     * the good ol reliable
     * */
    public static boolean itemStackMatchesString(ItemStack itemStack, String string) {
        ResourceLocation itemResource = Item.REGISTRY.getNameForObject(itemStack.getItem());
        if (itemResource == null) return false;

        ImmutablePair<String, Integer> stackNameAndMeta = getRegistryNameAndMeta(string, 0);
        String testedStackName = itemResource.toString();

        //if metadata is negative, presume wildcard
        if (stackNameAndMeta.getRight() < 0) return testedStackName.equals(stackNameAndMeta.getLeft());
        else return testedStackName.equals(stackNameAndMeta.getLeft()) && itemStack.getMetadata() == stackNameAndMeta.getRight();
    }

    /**
     * Checks whether a block registry name matches a block selector. Metadata in the selector is
     * ignored because a {@link Block} does not represent a particular state.
     */
    public static boolean blockMatchesString(Block block, String string) {
        ResourceLocation blockResource = Block.REGISTRY.getNameForObject(block);
        if (blockResource == null) return false;

        ImmutablePair<String, Integer> blockNameAndMeta = getRegistryNameAndMeta(string, -1);
        return blockResource.toString().equals(blockNameAndMeta.getLeft());
    }

    /**
     * Checks whether a block state matches a {@code namespace:block[:metadata]} selector. Omitting
     * metadata, or using a negative value, matches every state of the block.
     */
    public static boolean blockMatchesString(IBlockState blockState, String string) {
        Block block = blockState.getBlock();
        if (!blockMatchesString(block, string)) return false;

        ImmutablePair<String, Integer> blockNameAndMeta = getRegistryNameAndMeta(string, -1);
        return blockNameAndMeta.getRight() < 0 || block.getMetaFromState(blockState) == blockNameAndMeta.getRight();
    }

    @NotNull
    public static ImmutablePair<String, Integer> getRegistryNameAndMeta(String string, int defaultMetadata) {
        int firstColonIndex = string.indexOf(":");
        int secondColonIndex = string.indexOf(":", firstColonIndex + 1);

        if (secondColonIndex < 0) return new ImmutablePair<>(string, defaultMetadata);

        String itemId = string.substring(0, secondColonIndex);
        int metadata = Integer.parseInt(string.substring(secondColonIndex + 1));

        return new ImmutablePair<>(itemId, metadata);
    }

    /**
     * play debug stick sfx
     * */
    public static void playDebugStickSound(EntityPlayer player, float pitch) {
        if (!(player instanceof EntityPlayerMP serverPlayer)) return;
        serverPlayer.connection.sendPacket(new SPacketSoundEffect(
                SoundEvents.UI_BUTTON_CLICK, player.getSoundCategory(),
                player.posX, player.posY, player.posZ, 0.5f, pitch
        ));
    }

    /**
     * Checks source-space fluid supply through mod handlers, with a vanilla liquid fallback.
     */
    public static boolean isLiquidFlowSupported(World world, BlockPos origin, IBlockState state) {
        ShipFluidSupportEvent event = new ShipFluidSupportEvent(world, origin, state);
        MinecraftForge.EVENT_BUS.post(event);
        if (event.getResult() != Event.Result.DEFAULT) return event.getResult() == Event.Result.ALLOW;
        if (!(state.getBlock() instanceof BlockLiquid)) return true;
        return isLiquidFlowSupported(
                origin,
                pos -> {
                    if (world.isOutsideBuildHeight(pos)) return -1;
                    if (!world.isBlockLoaded(pos, false)) return -2;
                    IBlockState neighbor = world.getBlockState(pos);
                    if (neighbor.getMaterial() != state.getMaterial() || !(neighbor.getBlock() instanceof BlockLiquid)) return -1;
                    return neighbor.getValue(BlockLiquid.LEVEL);
                },
                (pos, side) -> true
        );
    }

    /**
     * Follows horizontal and upward fluid connections to a source, visiting each cell once.
     * The lookup returns a vanilla liquid level, -1 for an empty or incompatible cell, or -2
     * for unavailable terrain. Flow bordering unavailable supply is retained until it can be checked.
     * The connection predicate checks whether the current cell can receive fluid from that side.
     */
    public static boolean isLiquidFlowSupported(BlockPos origin, ToIntFunction<BlockPos> levelAt, BiPredicate<BlockPos, EnumFacing> canReceiveFrom) {
        int originLevel = levelAt.applyAsInt(origin);
        if (originLevel == 0 || originLevel == -2) return true;
        if (originLevel < 0) return false;

        Set<BlockPos> visited = new HashSet<>();
        ArrayDeque<BlockPos> pending = new ArrayDeque<>();
        BlockPos start = origin.toImmutable();
        visited.add(start);
        pending.add(start);
        while (!pending.isEmpty()) {
            BlockPos pos = pending.remove();
            for (EnumFacing side : EnumFacing.values()) {
                if (side == EnumFacing.DOWN) continue;
                BlockPos neighbor = pos.offset(side);
                if (visited.contains(neighbor)) continue;
                int level = levelAt.applyAsInt(neighbor);
                if (level == -1 || !canReceiveFrom.test(pos, side)) continue;
                if (level == 0 || level == -2) return true;
                if (level > 0) {
                    visited.add(neighbor);
                    pending.add(neighbor);
                }
            }
        }
        return false;
    }

    /**
     * Allows ship fluid to fall as far as the lowest non-fluid hull block.
     * */
    public static boolean canFlowDown(World world, BlockPos sourcePos) {
        PhysicsObject ship = getPhysoManagingBlock(world, sourcePos).orElse(null);
        if (ship == null) return getShipManagingBlock(world, sourcePos).isEmpty();
        return ShipWaterVolume.canFlowDown(ship, sourcePos);
    }

    /**
     * Oaring helper
     * */
    @SideOnly(Side.CLIENT)
    public static void tryOaringShip(Minecraft minecraft) {
        if (!minecraft.inGameHasFocus || minecraft.currentScreen != null || minecraft.player == null
                || minecraft.world == null || minecraft.playerController == null
                || minecraft.player.isSpectator() || minecraft.player.isHandActive() || minecraft.player.isRowingBoat()
                || minecraft.objectMouseOver == null || minecraft.objectMouseOver.typeOfHit != RayTraceResult.Type.MISS
        ) {
            return;
        }

        //see if we can oar based on available items or if item is coolin down
        ItemStack heldItem = minecraft.player.getHeldItemMainhand();
        if (heldItem.isEmpty() || minecraft.player.getCooldownTracker().hasCooldown(heldItem.getItem()) || VSConfig.oaringItems == null) return;
        boolean canOar = false;
        for (String configuredItem : VSConfig.oaringItems) {
            if (ValkyrienUtils.itemStackMatchesString(heldItem, configuredItem)) {
                canOar = true;
                break;
            }
        }
        if (!canOar) return;

        //determine if we hittin water
        double reachDistance = minecraft.playerController.getBlockReachDistance();
        Vec3d eyePosition = minecraft.player.getPositionEyes(1f);
        Vec3d traceEnd = eyePosition.add(minecraft.player.getLook(1f).scale(reachDistance));

        //note: the liquid hit result used here is only for makin
        //particle and sound effects and testing if water is hit
        RayTraceResult liquidHit = minecraft.world.rayTraceBlocks(eyePosition, traceEnd, true, false, false);
        if (liquidHit == null || liquidHit.typeOfHit != RayTraceResult.Type.BLOCK
                || minecraft.world.getBlockState(liquidHit.getBlockPos()).getMaterial() != Material.WATER
                || RiftedValkyriumAPI.isPosInShipyard(minecraft.world, liquidHit.getBlockPos())
        ) {
            return;
        }

        //send
        ValkyrienSkiesMod.physWrapperNetwork.sendToServer(new MessageOarShip(
                minecraft.player, reachDistance, liquidHit.hitVec.x, liquidHit.hitVec.y, liquidHit.hitVec.z
        ));
    }
}
