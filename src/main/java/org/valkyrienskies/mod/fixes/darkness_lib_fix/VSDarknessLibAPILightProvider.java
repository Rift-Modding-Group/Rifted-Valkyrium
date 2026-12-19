package org.valkyrienskies.mod.fixes.darkness_lib_fix;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;
import org.jetbrains.annotations.NotNull;
import org.joml.Vector3d;
import org.valkyrienskies.mod.common.compat.WorldHeightCompat;
import org.valkyrienskies.mod.common.ships.ship_world.IPhysObjectWorld;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;

import java.util.List;
import java.util.function.Function;

/**
 * Samples propagated shipyard block light independently of the client's visible lights.
 * */
public class VSDarknessLibAPILightProvider implements Function<EntityPlayer, Integer> {
    @Override
    @NotNull
    public Integer apply(@NotNull EntityPlayer player) {
        World world = player.world;
        IPhysObjectWorld manager = ValkyrienUtils.getPhysObjWorld(world);
        if (manager == null) return 0;

        AxisAlignedBB search = new AxisAlignedBB(
                player.posX, player.posY, player.posZ,
                player.posX, player.posY, player.posZ
        ).grow(15);
        List<PhysicsObject> ships = manager.getPhysObjectsInAABB(search);
        if (ships.isEmpty()) return 0;

        int minimumY = WorldHeightCompat.getMinimumY(world);
        Vector3d local = new Vector3d();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int brightest = 0;
        for (PhysicsObject ship : ships) {
            ship.getShipTransform().getGlobalToSubspace().transformPosition(player.posX, player.posY, player.posZ, local);
            pos.setPos(local.x, Math.max(minimumY, local.y), local.z);
            if (world.isOutsideBuildHeight(pos) || !ship.getChunkClaim().containsBlock(pos) || !world.isBlockLoaded(pos)) continue;

            // Match vanilla neighbor brightness on both logical sides.
            if (world.getBlockState(pos).useNeighborBrightness()) {
                brightest = Math.max(brightest, world.getLightFor(EnumSkyBlock.BLOCK, pos.up()));
                for (EnumFacing side : EnumFacing.Plane.HORIZONTAL) {
                    brightest = Math.max(brightest, world.getLightFor(EnumSkyBlock.BLOCK, pos.offset(side)));
                }
            }
            else {
                brightest = Math.max(brightest, world.getLightFor(EnumSkyBlock.BLOCK, pos));
            }
            if (brightest == 15) break;
        }
        return brightest;
    }
}
