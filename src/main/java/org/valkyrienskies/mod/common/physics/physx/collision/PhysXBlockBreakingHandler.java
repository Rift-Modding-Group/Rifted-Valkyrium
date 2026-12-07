package org.valkyrienskies.mod.common.physics.physx.collision;

import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import org.jetbrains.annotations.Nullable;
import org.valkyrienskies.mod.common.physics.BlockSection;
import org.valkyrienskies.mod.common.physics.PhysicsUtils;
import org.valkyrienskies.mod.common.physics.physx.PhysXWorldBackend;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public class PhysXBlockBreakingHandler implements Consumer<PhysXWorldBackend.CollisionEvent> {
    private final Set<BreakRequest> pendingBreaks = ConcurrentHashMap.newKeySet();

    @Override
    public void accept(PhysXWorldBackend.CollisionEvent event) {
        if (event.first() instanceof PhysXShipBody.Identifier && event.second() instanceof PhysXBlockSectionBody.Identifier terrain) {
            this.handleCollision(terrain, event.secondBlock());
        }
        else if (event.second() instanceof PhysXShipBody.Identifier && event.first() instanceof PhysXBlockSectionBody.Identifier terrain) {
            this.handleCollision(terrain, event.firstBlock());
        }
    }

    private void handleCollision(PhysXBlockSectionBody.Identifier terrain, @Nullable BlockSection.BlockData block) {
        if (block == null) return;

        if (!(terrain.getWorld() instanceof WorldServer world)) {
            return;
        }

        BlockPos pos = block.pos();
        BreakRequest request = new BreakRequest(world, pos);

        //block duplicate requests
        if (!this.pendingBreaks.add(request)) return;

        world.getMinecraftServer().addScheduledTask(() -> {
            this.pendingBreaks.remove(request);

            if (!world.isBlockLoaded(pos)) return;

            IBlockState currentState = world.getBlockState(pos);

            if (!currentState.equals(block.state())) return;
            if (!PhysicsUtils.isShipBreakableBlock(currentState)) return;

            //todo: allow events to handle this further
            //will be tricky tho as this aint le main game thread
            IBlockState breakState = PhysicsUtils.getShipReplacementBlock(currentState);
            world.destroyBlock(pos, true);
            if (breakState != null) world.setBlockState(pos, breakState);
        });
    }

    private record BreakRequest(WorldServer world, BlockPos pos) {}
}