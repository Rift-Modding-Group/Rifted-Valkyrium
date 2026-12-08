package valkyrienwarfare.api.event;

import net.minecraft.world.World;
import net.minecraftforge.fml.common.eventhandler.Event;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import valkyrienwarfare.api.IPhysicsEntity;

import java.util.Objects;

/**
 * Posted on the Forge event bus on either side when a loaded ship begins unloading from its world,
 * before ship-owned entities, entity tracking, chunks, or client renderers are torn down.
 * This event is not cancellable and does not fire during whole-world unload.
 */
public class ShipUnloadEvent extends Event {
    private final IPhysicsEntity ship;

    @ApiStatus.Internal
    public ShipUnloadEvent(@NotNull IPhysicsEntity ship) {
        this.ship = Objects.requireNonNull(ship, "ship");
    }

    @NotNull
    public World getWorld() {
        return this.ship.getWorld();
    }

    @NotNull
    public IPhysicsEntity getShip() {
        return this.ship;
    }
}
