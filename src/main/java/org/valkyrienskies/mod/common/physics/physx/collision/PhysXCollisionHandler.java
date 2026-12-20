package org.valkyrienskies.mod.common.physics.physx.collision;

import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.eventhandler.EventBus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.valkyrienskies.mod.common.physics.BlockSection;
import org.valkyrienskies.mod.common.physics.PhysicsUtils;
import org.valkyrienskies.mod.common.physics.physx.PhysXWorldBackend;
import org.valkyrienskies.mod.common.ships.ship_world.IPhysObjectWorld;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import valkyrienwarfare.api.IPhysicsEntity;
import valkyrienwarfare.api.event.ShipShipCollisionEvent;
import valkyrienwarfare.api.event.ShipTerrainCollisionEvent;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public class PhysXCollisionHandler {
    private final Set<PendingContact> pendingContacts = ConcurrentHashMap.newKeySet();

    public void accept(@NotNull WorldServer world, @NotNull PhysXWorldBackend.CollisionEvent event) {
        BlockSection.BlockData block = event.breakableBlock();
        BlockPos pos = block == null ? null : block.pos();
        PendingContact contact = new PendingContact(event.ship(), event.other(), pos);
        if (!this.pendingContacts.add(contact)) return;

        //we be goin back to le world thread cos yes
        world.getMinecraftServer().addScheduledTask(() -> {
            this.pendingContacts.remove(contact);
            IPhysObjectWorld manager = ValkyrienUtils.getPhysObjWorld(world);
            if (manager == null) return;
            IPhysicsEntity ship = manager.getPhysObjectFromUUID(event.ship().shipUuid);
            if (ship == null) return;

            if (event.other() instanceof PhysXShipBody.Identifier other) {
                IPhysicsEntity second = manager.getPhysObjectFromUUID(other.shipUuid);
                if (second != null) {
                    MinecraftForge.EVENT_BUS.post(new ShipShipCollisionEvent(ship, second, event.contactPoint()));
                }
                return;
            }

            IBlockState state = block == null ? null : block.state();
            if (MinecraftForge.EVENT_BUS.post(new ShipTerrainCollisionEvent(ship, event.contactPoint(), pos, state))) return;

            //recheck the terrain after listeners have had a chance to change it
            if (pos == null || !world.isBlockLoaded(pos)) return;

            //block break stuff
            IBlockState currentState = world.getBlockState(pos);
            if (!currentState.equals(state) || !PhysicsUtils.isShipBreakableBlock(currentState)) return;
            IBlockState breakState = PhysicsUtils.getShipReplacementBlock(currentState);
            if (world.destroyBlock(pos, true) && breakState != null) world.setBlockState(pos, breakState);
        });
    }

    private record PendingContact(
            @NotNull PhysXShipBody.Identifier ship, @NotNull AbstractPhysXCollisionObject.Identifier other, @Nullable BlockPos pos
    ) {
        private PendingContact {
            if (other instanceof PhysXShipBody.Identifier second && ship.shipUuid.compareTo(second.shipUuid) > 0) {
                other = ship;
                ship = second;
            }
        }
    }
}
