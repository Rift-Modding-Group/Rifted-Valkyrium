package valkyrienwarfare.api;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.joml.Vector3dc;

import javax.annotation.Nullable;
import javax.annotation.ParametersAreNonnullByDefault;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.*;

/**
 * Entry point for common ship operations used by addons.
 */
@ParametersAreNonnullByDefault
public class RiftedValkyriumAPI {
    private static Provider provider = new UnavailableProvider();

    private RiftedValkyriumAPI() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * Installs the mod-side implementation of this API. Addons must not call this method.
     *
     * @param newProvider the implementation supplied by Rifted Valkyrium
     */
    @ApiStatus.Internal
    public static void registerProvider(Provider newProvider) {
        if (!(provider instanceof UnavailableProvider)) {
            throw new IllegalStateException("The Rifted Valkyrium API provider is already registered");
        }

        provider = Objects.requireNonNull(newProvider, "newProvider");
    }

    /**
     * Gets the loaded physics object managing a block in ship space.
     *
     * @param world the world containing the block
     * @param pos the block position to query
     * @return the loaded physics object, or an empty optional when the block is not on a loaded ship
     */
    @NotNull
    public static Optional<IPhysicsEntity> getPhysoManagingBlock(@Nullable World world, @Nullable BlockPos pos) {
        if (world == null || pos == null) return Optional.empty();
        return provider.getPhysoManagingBlock(world, pos);
    }

    /**
     * A simplified version of {@link getPhysoManagingBlock} that is for testing if a given block pos is in the shipyard
     *
     * @param world the world containing the block
     * @param pos the block position to query
     * @return true if the position is in the shipyard, false otherwise or if inputs are invalid
     */
    public static boolean isPosInShipyard(@Nullable World world, @Nullable BlockPos pos) {
        if (world == null || pos == null) return false;
        return provider.isPosInShipyard(pos);
    }

    /**
     * @return configured gravitational acceleration in blocks per second squared as a vector
     * */
    @NotNull
    public static Vector3dc getWorldGravity() {
        return provider.getWorldGravity();
    }

    /**
     * Determine the current ship that a given entity is making contact with.
     * Also takes into account if its riding an entity thats makin contact
     * with a ship.
     * */
    @NotNull
    public static Optional<IShipData> getActiveShipOfEntity(@Nullable Entity entity) {
        if (entity == null) return Optional.empty();
        return provider.getActiveShipOfEntity(entity);
    }

    /**
     * Gets the persistent ship data managing a block in ship space. This can find unloaded ships as
     * well as loaded ones.
     *
     * @param world the world containing the block
     * @param pos the block position to query
     * @return the ship data, or an empty optional when the block is not in ship space
     */
    @NotNull
    public static Optional<IShipData> getShipManagingBlock(@Nullable World world, @Nullable BlockPos pos) {
        if (world == null || pos == null) return Optional.empty();
        return provider.getShipManagingBlock(world, pos);
    }

    /**
     * Queues a new ship for assembly at a block-aligned world position.
     * <p>
     * Eligible blocks connected to {@code initialPosition} are moved into ship space and the
     * physics object is created during the next server-world tick.
     *
     * @param world the server world that will own the ship
     * @param initialPosition the initial world position of the ship as a {@link BlockPos}
     * @return the data for the queued ship, or null if assembly is cancelled
     */
    @Nullable
    public static IShipData createNewShip(WorldServer world, BlockPos initialPosition) {
        return createNewShip(world, initialPosition, new ShipBuildOptions());
    }

    /**
     * Queues a new ship for assembly at a block-aligned world position.
     *
     * @param world the server world that will own the ship
     * @param initialPosition the initial world position of the ship
     * @param shipBuildOptions a {@link ShipBuildOptions} for passing additional settings to the ship
     * @return the data for the queued ship, or null if assembly is cancelled
     */
    @Nullable
    public static IShipData createNewShip(WorldServer world, BlockPos initialPosition, ShipBuildOptions shipBuildOptions) {
        return createNewShip(
                world,
                new Vec3d(initialPosition.getX(), initialPosition.getY(), initialPosition.getZ()),
                null,
                shipBuildOptions
        );
    }

    /**
     * Queues a new ship at an arbitrary world position. The position is independent
     * of any controller, infuser, or other setter block, allowing an item or another addon-defined
     * assembly system to choose it directly. The containing block position is used as the assembly
     * seed.
     * <p>
     * Eligible connected blocks are moved into ship space and the physics object is created during
     * the next server-world tick.
     *
     * @param world the server world that will own the ship
     * @param initialPosition the initial world position of the ship as a {@link Vec3d}
     * @return the data for the queued ship, or null if assembly is cancelled
     */
    @Nullable
    public static IShipData createNewShip(WorldServer world, Vec3d initialPosition) {
        return createNewShip(world, initialPosition, new ShipBuildOptions());
    }

    /**
     * Queues a new ship at an arbitrary world position.
     *
     * @param world the server world that will own the ship
     * @param initialPosition the initial world position of the ship
     * @param shipBuildOptions a {@link ShipBuildOptions} for passing additional settings to the ship
     * @return the data for the queued ship, or null if assembly is cancelled
     */
    @Nullable
    public static IShipData createNewShip(WorldServer world, Vec3d initialPosition, ShipBuildOptions shipBuildOptions) {
        return createNewShip(world, initialPosition, null, shipBuildOptions);
    }

    /**
     * Queues all eligible blocks inside the supplied world-space region for assembly.
     * Disconnected blocks in the region belong to the same ship.
     *
     * @param world the server world that will own the ship
     * @param initialPosition the initial world position of the ship as a {@link BlockPos}
     * @param initialBounds the assembly region, with inclusive minimum and exclusive maximum coordinates
     * @return the data for the queued ship, or null if assembly is cancelled
     */
    @Nullable
    public static IShipData createNewShip(WorldServer world, BlockPos initialPosition, AxisAlignedBB initialBounds) {
        return createNewShip(world, initialPosition, initialBounds, new ShipBuildOptions());
    }

    /**
     * Queues all eligible blocks inside the supplied world-space region for assembly.
     *
     * @param world the server world that will own the ship
     * @param initialPosition the initial world position of the ship
     * @param initialBounds the assembly region, with inclusive minimum and exclusive maximum coordinates
     * @param shipBuildOptions a {@link ShipBuildOptions} for passing additional settings to the ship
     * @return the data for the queued ship, or null if assembly is cancelled
     */
    @Nullable
    public static IShipData createNewShip(
            WorldServer world, BlockPos initialPosition, AxisAlignedBB initialBounds,
            ShipBuildOptions shipBuildOptions
    ) {
        Vec3d position = new Vec3d(initialPosition.getX(), initialPosition.getY(), initialPosition.getZ());
        return createNewShip(world, position, initialBounds, shipBuildOptions);
    }

    /**
     * Queues all eligible blocks inside the supplied world-space region for assembly
     * at an arbitrary position. Disconnected blocks in the region belong to the same ship.
     *
     * @param world the server world that will own the ship
     * @param initialPosition the initial world position of the ship as a {@link Vec3d}
     * @param initialBounds the assembly region, with inclusive minimum and exclusive maximum coordinates
     * @return the data for the queued ship, or null if assembly is cancelled
     */
    @Nullable
    public static IShipData createNewShip(WorldServer world, Vec3d initialPosition, AxisAlignedBB initialBounds) {
        return createNewShip(world, initialPosition, initialBounds, new ShipBuildOptions());
    }

    /**
     * Queues a ship at an arbitrary position. Supplied bounds select every eligible block
     * in that world-space region; absent bounds select blocks connected to the assembly seed.
     *
     * @param world the server world that will own the ship
     * @param initialPosition the initial world position of the ship
     * @param initialBounds the assembly region, with inclusive minimum and exclusive maximum
     *                      coordinates, or null for connected-block assembly
     * @param shipBuildOptions a {@link ShipBuildOptions} for passing additional settings to the ship
     * @return the data for the queued ship, or null if assembly is cancelled
     */
    @Nullable
    public static IShipData createNewShip(
            WorldServer world, Vec3d initialPosition, @Nullable AxisAlignedBB initialBounds,
            ShipBuildOptions shipBuildOptions
    ) {
        return provider.createNewShip(world, initialPosition, initialBounds, shipBuildOptions);
    }

    /**
     * Links an existing ship's bottom center to the bottom center of an entity's hitbox.
     */
    public static void linkShipToEntity(WorldServer world, IShipData shipData, Entity entity) {
        linkShipToEntity(world, shipData, entity, Vec3d.ZERO, ShipEntityDeathBehavior.DETACH);
    }

    /**
     * Links an existing ship to an entity. The offset rotates with the entity's body yaw.
     * Configured build bounds determine the ship's bottom center; otherwise its blocks do.
     * Call this on the owning world's server thread.
     */
    public static void linkShipToEntity(WorldServer world, IShipData shipData, Entity entity, Vec3d offset) {
        linkShipToEntity(world, shipData, entity, offset, ShipEntityDeathBehavior.DETACH);
    }

    public static void linkShipToEntity(WorldServer world, IShipData shipData, Entity entity, ShipEntityDeathBehavior entityDeathBehavior) {
        linkShipToEntity(world, shipData, entity, Vec3d.ZERO, entityDeathBehavior);
    }

    /**
     * Links a ship with an entity-local offset and chooses its behavior when the carrier dies.
     * Call on the owning world's server thread.
     */
    public static void linkShipToEntity(
            WorldServer world, IShipData shipData, Entity entity, Vec3d offset,
            ShipEntityDeathBehavior entityDeathBehavior
    ) {
        linkShipToEntity(world, shipData, entity, offset, entityDeathBehavior, null);
    }

    /**
     * Links to an optional RiftLibrary locator; the offset is then local to that locator.
     * */
    public static void linkShipToEntity(
            WorldServer world, IShipData shipData, Entity entity, Vec3d offset,
            ShipEntityDeathBehavior entityDeathBehavior, @Nullable String locator
    ) {
        provider.linkShipToEntity(world, shipData, entity, offset, entityDeathBehavior, locator);
    }

    /**
     * Traces terrain and other ships while ignoring the ship attached to this carrier.
     * */
    @Nullable
    public static RayTraceResult rayTraceBlocksIgnoringCarrierShip(
            World world, Entity carrier, Vec3d start, Vec3d end,
            boolean stopOnLiquid, boolean ignoreBlocksWithoutBounds, boolean returnLastMiss
    ) {
        return provider.rayTraceBlocksIgnoringCarrierShip(world, carrier, start, end, stopOnLiquid, ignoreBlocksWithoutBounds, returnLastMiss);
    }

    /**
     * Returns a list of ships in the world.
     *
     * @param world the server world to find the ships in
     * @return a non-modifiable list of all ships represented as {@link IShipData} in the world
     * */
    @NotNull
    public static List<IShipData> getAllShips(World world) {
        return provider.getAllShips(world);
    }

    /**
     * Returns a {@link IPhysicsEntity} instance that corresponds to a given {@link IShipData}
     * @param shipData The ship data
     * @return The physics entity, or an empty optional if none could be found
     * */
    public static Optional<IPhysicsEntity> getPhysicsEntity(World world, IShipData shipData) {
        return provider.getPhysicsEntity(world, shipData);
    }

    /**
     * Returns a {@link IShipData} instance that corresponds to a given {@link UUID}
     * @param uuid A {@link UUID}
     * @return The ship data, or an empty optional if none could be found
     * */
    @NotNull
    public static Optional<IShipData> getShipByUUID(World world, UUID uuid) {
        return provider.getShipByUUID(world, uuid);
    }

    /**
     * Returns a {@link List} of {@link IShipData} instances that correspond to a given name
     * @param name A {@link String} that represents a name
     * @return {@link List} of {@link IShipData} instances, can be empty if none are found.
     * */
    @NotNull
    public static List<IShipData> getShipsByName(World world, String name) {
        return provider.getShipsByName(world, name);
    }

    /**
     * Allow for a given entity to be unloaded when a ship they're colliding
     * with also unloads. They will reload again when the ship reloads.
     * Includes subclasses and non-player passengers. Groups containing players stay in the world.
     * A registered passenger riding an unregistered vehicle stays with that vehicle.
     * @param entityClass The class of the entity that should unload and reload along with a ship
     * */
    public static void setEntityUnloadWithShip(Class<? extends Entity> entityClass) {
        provider.setEntityUnloadWithShip(Objects.requireNonNull(entityClass, "entityClass"));
    }

    /**
     * Makes a given entity be pegged to the ship, effectively making them
     * part of a ship. This means no matter what kind of rotations were done
     * on it, it will never fall off or slide off.
     * Includes subclasses. Entities attach when spawned on or brought into contact with a ship.
     * @param entityClass the entity class to keep fixed in ship coordinates
     * */
    public static void setEntityAlignWithShip(Class<? extends Entity> entityClass) {
        setEntityAlignWithShip(entityClass, false);
    }

    /**
     * Aligns an entity with a ship, optionally retaining vanilla collisions and gravity in ship coordinates.
     * Entities that leave the ship's bounds resume movement in world coordinates.
     * Includes subclasses and respects NoGravity. The one-argument overload keeps entities fixed.
     * @param entityClass the entity class to align with ships
     * @param allowCollisionsAndGravity whether aligned entities retain vanilla collisions and gravity
     */
    public static void setEntityAlignWithShip(Class<? extends Entity> entityClass, boolean allowCollisionsAndGravity) {
        provider.setEntityAlignWithShip(Objects.requireNonNull(entityClass, "entityClass"), allowCollisionsAndGravity);
    }

    /**
     * Formats a force magnitude using the next SI unit whenever its absolute value reaches four digits.
     * Useful for people trying to render the amount of force their force applying blocks create in a visible manner.
     * @param magnitude The raw magnitude of a force in Newtons.
     * @return A {@link String} that formats it in the largest possible SI unit.
     */
    @NotNull
    public static String formatMagnitude(double magnitude) {
        return formatMagnitude(magnitude, 0);
    }

    @NotNull
    private static String formatMagnitude(double magnitude, int unitIndex) {
        if ((magnitude <= -1000D || magnitude >= 1000D) && unitIndex < 8) {
            return formatMagnitude(magnitude / 1000D, unitIndex + 1);
        }

        String unit = switch (unitIndex) {
            case 1 -> "kN";
            case 2 -> "MN";
            case 3 -> "GN";
            case 4 -> "TN";
            case 5 -> "PN";
            case 6 -> "EN";
            case 7 -> "ZN";
            case 8 -> "YN";
            default -> "N";
        };
        DecimalFormat magnitudeFormat = new DecimalFormat("0.##", DecimalFormatSymbols.getInstance(Locale.ROOT));
        return magnitudeFormat.format(magnitude) + " " + unit;
    }

    /**
     * Sets the default mass for an exact block state directly in the physics mass registry.
     * Config overrides for the same state take precedence. The default survives config reloads
     * without changing the config.
     *
     * @param blockState the block state that should receive the default mass
     * @param blockMass the default mass category
     */
    public static void setBlockMass(IBlockState blockState, BlockMass blockMass) {
        provider.setBlockMass(blockState, blockMass);
    }

    /**
     * Sets the default mass for a block directly in the physics mass registry. State-specific
     * masses and config overrides for the same block take precedence. The default survives
     * config reloads without changing the config.
     *
     * @param block the block whose states should receive the default mass
     * @param blockMass the default mass category
     */
    public static void setBlockMass(Block block, BlockMass blockMass) {
        provider.setBlockMass(block, blockMass);
    }

    /**
     * Get the mass category of a block state
     *
     * @param blockState A block state
     * @return the corresponding mass category
     * */
    @NotNull
    public static BlockMass getBlockMass(IBlockState blockState) {
        return provider.getBlockMass(blockState);
    }

    /**
     * Get the mass category of a block
     *
     * @param block A block
     * @return the corresponding mass category
     * */
    @NotNull
    public static BlockMass getBlockMass(Block block) {
        return provider.getBlockMass(block);
    }

    /**
     * Internal service contract implemented by Rifted Valkyrium at runtime.
     */
    @ApiStatus.Internal
    public interface Provider {
        @NotNull
        Optional<IPhysicsEntity> getPhysoManagingBlock(World world, BlockPos pos);

        @NotNull
        Optional<IShipData> getShipManagingBlock(World world, BlockPos pos);

        boolean isPosInShipyard(BlockPos pos);

        @NotNull
        Vector3dc getWorldGravity();

        @NotNull
        Optional<IShipData> getActiveShipOfEntity(Entity entity);

        void setBlockMass(IBlockState blockState, BlockMass blockMass);

        void setBlockMass(Block block, BlockMass blockMass);

        @NotNull
        BlockMass getBlockMass(IBlockState blockState);

        @NotNull
        BlockMass getBlockMass(Block block);

        void setEntityUnloadWithShip(Class<? extends Entity> entityClass);

        void setEntityAlignWithShip(Class<? extends Entity> entityClass);

        void setEntityAlignWithShip(Class<? extends Entity> entityClass, boolean allowCollisionsAndGravity);

        @Nullable
        IShipData createNewShip(WorldServer world, Vec3d initialPosition, @Nullable AxisAlignedBB initialBounds, ShipBuildOptions shipBuildOptions);

        void linkShipToEntity(WorldServer world, IShipData shipData, Entity entity, Vec3d offset, ShipEntityDeathBehavior entityDeathBehavior, @Nullable String locator);

        @Nullable
        RayTraceResult rayTraceBlocksIgnoringCarrierShip(
                World world, Entity carrier, Vec3d start, Vec3d end,
                boolean stopOnLiquid, boolean ignoreBlocksWithoutBounds, boolean returnLastMiss
        );

        @NotNull
        List<IShipData> getAllShips(World world);

        @NotNull
        Optional<IPhysicsEntity> getPhysicsEntity(World world, IShipData shipData);

        @NotNull
        Optional<IShipData> getShipByUUID(World world, UUID uuid);

        @NotNull
        List<IShipData> getShipsByName(World world, String name);
    }

    private static class UnavailableProvider implements Provider {
        @Override
        @NotNull
        public Optional<IPhysicsEntity> getPhysoManagingBlock(World world, BlockPos pos) {
            return Optional.empty();
        }

        @Override
        @NotNull
        public Optional<IShipData> getShipManagingBlock(World world, BlockPos pos) {
            return Optional.empty();
        }

        @Override
        public boolean isPosInShipyard(BlockPos pos) {
            return false;
        }

        @Override
        @NotNull
        public Vector3dc getWorldGravity() {
            throw new IllegalStateException("Rifted Valkyrium has not initialized its API provider");
        }

        @Override
        @NotNull
        public Optional<IShipData> getActiveShipOfEntity(Entity entity) {
            return Optional.empty();
        }

        @Override
        public void setBlockMass(IBlockState blockState, BlockMass blockMass) {
            throw new IllegalStateException("Rifted Valkyrium has not initialized its API provider");
        }

        @Override
        public void setBlockMass(Block block, BlockMass blockMass) {
            throw new IllegalStateException("Rifted Valkyrium has not initialized its API provider");
        }

        @Override
        @NotNull
        public BlockMass getBlockMass(IBlockState blockState) {
            throw new IllegalStateException("Rifted Valkyrium has not initialized its API provider");
        }

        @Override
        @NotNull
        public BlockMass getBlockMass(Block block) {
            throw new IllegalStateException("Rifted Valkyrium has not initialized its API provider");
        }

        @Override
        public void setEntityUnloadWithShip(Class<? extends Entity> entityClass) {
            throw new IllegalStateException("Rifted Valkyrium has not initialized its API provider");
        }

        @Override
        public void setEntityAlignWithShip(Class<? extends Entity> entityClass) {
            throw new IllegalStateException("Rifted Valkyrium has not initialized its API provider");
        }

        @Override
        public void setEntityAlignWithShip(Class<? extends Entity> entityClass, boolean allowCollisionsAndGravity) {
            throw new IllegalStateException("Rifted Valkyrium has not initialized its API provider");
        }

        @Override
        @Nullable
        public IShipData createNewShip(WorldServer world, Vec3d initialPosition, @Nullable AxisAlignedBB initialBounds, ShipBuildOptions shipBuildOptions) {
            throw new IllegalStateException("Rifted Valkyrium has not initialized its API provider");
        }

        @Override
        public void linkShipToEntity(WorldServer world, IShipData shipData, Entity entity, Vec3d offset, ShipEntityDeathBehavior entityDeathBehavior, @Nullable String locator) {
            throw new IllegalStateException("Rifted Valkyrium has not initialized its API provider");
        }

        @Override
        @Nullable
        public RayTraceResult rayTraceBlocksIgnoringCarrierShip(
                World world, Entity carrier, Vec3d start, Vec3d end,
                boolean stopOnLiquid, boolean ignoreBlocksWithoutBounds, boolean returnLastMiss
        ) {
            return world.rayTraceBlocks(start, end, stopOnLiquid, ignoreBlocksWithoutBounds, returnLastMiss);
        }

        @Override
        @NotNull
        public List<IShipData> getAllShips(World world) {
            return List.of();
        }

        @Override
        @NotNull
        public Optional<IPhysicsEntity> getPhysicsEntity(World world, IShipData shipData) {
            return Optional.empty();
        }

        @Override
        @NotNull
        public Optional<IShipData> getShipByUUID(World worldServer, UUID uuid) {
            return Optional.empty();
        }

        @Override
        @NotNull
        public List<IShipData> getShipsByName(World worldServer, String name) {
            return List.of();
        }
    }
}
