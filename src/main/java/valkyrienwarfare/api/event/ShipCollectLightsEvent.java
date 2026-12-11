package valkyrienwarfare.api.event;

import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.fml.common.eventhandler.Event;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.jetbrains.annotations.ApiStatus;
import org.joml.Matrix4dc;

import javax.annotation.ParametersAreNonnullByDefault;
import java.util.List;
import java.util.Objects;

/**
 * Posted on the client Forge event bus for each loaded ship during light collection,
 * before sources are sorted and limited for rendering. Handlers append lights in world
 * render coordinates to {@link #lights}, with levels from 0 to 15.
 * The matrices convert tick world positions to ship space and ship positions to render
 * world space respectively. Handlers must not modify the chunks or matrices, or retain
 * the event's collection context after dispatch.
 * This event is not cancellable and does not have a result.
 */
@SideOnly(Side.CLIENT)
@ParametersAreNonnullByDefault
public class ShipCollectLightsEvent extends Event {
    public final Iterable<Chunk> chunks;
    public final Matrix4dc tickWorldToShip;
    public final Matrix4dc renderShipToWorld;
    public final float partialTicks;
    public final List<Light> lights;

    @ApiStatus.Internal
    public ShipCollectLightsEvent(
            Iterable<Chunk> chunks, Matrix4dc tickWorldToShip, Matrix4dc renderShipToWorld,
            float partialTicks, List<Light> lights
    ) {
        this.chunks = Objects.requireNonNull(chunks, "chunks");
        this.tickWorldToShip = Objects.requireNonNull(tickWorldToShip, "tickWorldToShip");
        this.renderShipToWorld = Objects.requireNonNull(renderShipToWorld, "renderShipToWorld");
        this.partialTicks = partialTicks;
        this.lights = Objects.requireNonNull(lights, "lights");
    }

    public record Light(double x, double y, double z, int level) {}
}
