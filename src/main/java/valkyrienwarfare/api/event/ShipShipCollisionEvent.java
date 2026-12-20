package valkyrienwarfare.api.event;

import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraftforge.fml.common.eventhandler.Event;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import valkyrienwarfare.api.IPhysicsEntity;

import java.util.Objects;

/**
 * Posted on the Forge event bus on the server thread after two ships make contact.
 * Multiple new contacts for the same pair are combined while delivery is pending.
 * Ship order does not indicate which ship caused the impact. This event is informational.
 */
public class ShipShipCollisionEvent extends Event {
    private final IPhysicsEntity firstShip;
    private final IPhysicsEntity secondShip;
    @Nullable
    private final Vec3d contactPoint;

    @ApiStatus.Internal
    public ShipShipCollisionEvent(@NotNull IPhysicsEntity firstShip, @NotNull IPhysicsEntity secondShip, @Nullable Vec3d contactPoint) {
        this.firstShip = Objects.requireNonNull(firstShip, "firstShip");
        this.secondShip = Objects.requireNonNull(secondShip, "secondShip");
        this.contactPoint = contactPoint;
    }

    @NotNull
    public World getWorld() {
        return this.firstShip.getWorld();
    }

    @NotNull
    public IPhysicsEntity getFirstShip() {
        return this.firstShip;
    }

    @NotNull
    public IPhysicsEntity getSecondShip() {
        return this.secondShip;
    }

    /**
     * One world-space contact point, or null if the simulation supplied none.
     * */
    @Nullable
    public Vec3d getContactPoint() {
        return this.contactPoint;
    }
}
