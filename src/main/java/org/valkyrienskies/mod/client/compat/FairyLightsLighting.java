package org.valkyrienskies.mod.client.compat;

import com.pau101.fairylights.server.capability.CapabilityHandler;
import com.pau101.fairylights.server.fastener.Fastener;
import com.pau101.fairylights.server.fastener.connection.type.Connection;
import com.pau101.fairylights.server.fastener.connection.type.hanginglights.ConnectionHangingLights;
import com.pau101.fairylights.server.fastener.connection.type.hanginglights.Light;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.joml.Vector3d;
import valkyrienwarfare.api.event.ShipCollectLightsEvent;

import javax.annotation.ParametersAreNonnullByDefault;

@ParametersAreNonnullByDefault
public class FairyLightsLighting {
    @SubscribeEvent
    public static void collectLights(ShipCollectLightsEvent event) {
        float partialTicks = event.partialTicks;
        for (Chunk chunk : event.chunks) {
            if (chunk == null || !chunk.getWorld().isRemote) continue;

            for (TileEntity tile : chunk.getTileEntityMap().values()) {
                if (tile.isInvalid()) continue;

                Fastener<?> fastener = tile.getCapability(CapabilityHandler.FASTENER_CAP, null);
                if (fastener == null) continue;

                for (Connection connection : fastener.getConnections().values()) {
                    if (!(connection instanceof ConnectionHangingLights strand) || !strand.isOrigin()
                            || strand.getCatenary() == null || !strand.getDestination().isLoaded(chunk.getWorld())
                    ) {
                        continue;
                    }

                    Vec3d anchor = fastener.getConnectionPoint();
                    Vector3d renderAnchor = new Vector3d(anchor.x, anchor.y, anchor.z);
                    event.tickWorldToShip.transformPosition(renderAnchor);
                    event.renderShipToWorld.transformPosition(renderAnchor);
                    Light[] current = strand.getFeatures();
                    Light[] previous = strand.getPrevFeatures();
                    for (int i = 0; i < Math.min(current.length, previous.length); i++) {
                        int level = Math.clamp(Math.round(current[i].getBrightness(partialTicks) * 15f), 0, 15);
                        if (level == 0) continue;

                        Vec3d point = previous[i].getPoint().scale(1D - partialTicks)
                                .add(current[i].getPoint().scale(partialTicks)).scale(1D / 16D);
                        event.lights.add(new ShipCollectLightsEvent.Light(
                                renderAnchor.x + point.x,
                                renderAnchor.y + point.y,
                                renderAnchor.z + point.z, level
                        ));
                    }
                }
            }
        }
    }
}
