package org.valkyrienskies.mod.common.ships.ship_world;

import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;

import java.util.Optional;

/**
 * Resolves ship-local particle coordinates using the owning chunk claim
 * */
public class ShipParticleResolver {
    @Nullable
    public static ResolvedShip resolve(@NotNull World world, double x, double y, double z) {
        Optional<PhysicsObject> localShip = ValkyrienUtils.getPhysoManagingBlock(world, new BlockPos(x, y, z));
        if (localShip.isPresent()) return new ResolvedShip(localShip.get(), true);

        return null;
    }

    public record ResolvedShip(@NotNull PhysicsObject ship, boolean localCoordinates) {}
}
