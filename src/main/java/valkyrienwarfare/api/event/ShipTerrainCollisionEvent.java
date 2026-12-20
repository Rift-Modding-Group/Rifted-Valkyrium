package valkyrienwarfare.api.event;

import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.eventhandler.Cancelable;
import net.minecraftforge.fml.common.eventhandler.Event;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import valkyrienwarfare.api.IPhysicsEntity;

import java.util.Objects;

/**
 * Posted on the Forge event bus on the server thread when a ship makes contact with terrain,
 * including trigger overlaps with configured breakable blocks. Pending contacts are combined
 * per ship and terrain section, with a separate event for each breakable block.
 * <p>
 * Call {@code event.setCanceled(true)} to prevent block destruction and replacement for this contact.
 * The simulation has already resolved the physical response.
 */
@Cancelable
public class ShipTerrainCollisionEvent extends Event {
    private final IPhysicsEntity ship;
    @Nullable
    private final Vec3d contactPoint;
    @Nullable
    private final BlockPos terrainPos;
    @Nullable
    private final IBlockState terrainState;

    @ApiStatus.Internal
    public ShipTerrainCollisionEvent(
            @NotNull IPhysicsEntity ship, @Nullable Vec3d contactPoint,
            @Nullable BlockPos terrainPos, @Nullable IBlockState terrainState
    ) {
        this.ship = Objects.requireNonNull(ship, "ship");
        this.contactPoint = contactPoint;
        this.terrainPos = terrainPos == null ? null : terrainPos.toImmutable();
        this.terrainState = terrainState;
    }

    @NotNull
    public World getWorld() {
        return this.ship.getWorld();
    }

    @NotNull
    public IPhysicsEntity getShip() {
        return this.ship;
    }

    /**
     * One world-space contact point, or null for triggers and contacts without a reported point.
     * */
    @Nullable
    public Vec3d getContactPoint() {
        return this.contactPoint;
    }

    /**
     * World position of the terrain block. Currently available only for configured breakable blocks.
     * */
    @Nullable
    public BlockPos getTerrainPos() {
        return this.terrainPos;
    }

    /**
     * Terrain block state at simulation time, or null when {@link #getTerrainPos()} is null.
     * */
    @Nullable
    public IBlockState getTerrainState() {
        return this.terrainState;
    }
}
