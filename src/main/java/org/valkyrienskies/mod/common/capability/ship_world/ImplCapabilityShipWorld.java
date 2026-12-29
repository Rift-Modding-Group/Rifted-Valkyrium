package org.valkyrienskies.mod.common.capability.ship_world;

import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.jetbrains.annotations.NotNull;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.valkyrienskies.mod.common.ships.entity_interaction.EntityDraggable;
import org.valkyrienskies.mod.common.ships.ship_world.IPhysObjectWorld;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.ships.ship_world.ShipLighting;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import valkyrienwarfare.api.TransformType;

import java.util.List;

public class ImplCapabilityShipWorld implements IShipWorld {
    //---old iworldvs stuff---
    private final ThreadLocal<PhysicsObject> dontInterceptShip = ThreadLocal.withInitial(() -> null);
    private boolean shouldInterceptRayTrace = true;

    //---ship manager stuff---
    private IPhysObjectWorld manager = null;
    private final ShipLighting lighting = new ShipLighting();
    private final EntityDraggable entityDragger = new EntityDraggable();

    //-----originally from IWorldVS-----
    @Override
    public void excludeShipFromRayTracer(PhysicsObject entity) {
        if (this.dontInterceptShip.get() != null) {
            throw new IllegalStateException("excluded ship is already set!");
        }
        this.dontInterceptShip.set(entity);
    }

    @Override
    public void unexcludeShipFromRayTracer(PhysicsObject entity) {
        if (this.dontInterceptShip.get() != entity) {
            throw new IllegalStateException("must exclude the same ship!");
        }
        this.dontInterceptShip.remove();
    }

    @Override
    public RayTraceResult rayTraceBlocksIgnoreShip(
            World world, Vec3d vec31, Vec3d vec32, boolean stopOnLiquid,
            boolean ignoreBlockWithoutBoundingBox, boolean returnLastUncollidableBlock, PhysicsObject toIgnore
    ) {
        boolean wasIntercepting = this.shouldInterceptRayTrace;
        this.shouldInterceptRayTrace = false;
        RayTraceResult vanillaTrace = world.rayTraceBlocks(
                vec31, vec32, stopOnLiquid,
                ignoreBlockWithoutBoundingBox, returnLastUncollidableBlock
        );

        IPhysObjectWorld physObjectWorld = null;
        if (ValkyrienUtils.notInFakeWorldBlacklist(world)) {
            physObjectWorld = this.manager;
        }

        if (physObjectWorld == null) {
            this.shouldInterceptRayTrace = wasIntercepting;
            return vanillaTrace;
        }

        AxisAlignedBB playerRangeBB = new AxisAlignedBB(
                vec31.x, vec31.y, vec31.z,
                vec32.x, vec32.y, vec32.z
        );

        List<PhysicsObject> nearbyShips = physObjectWorld.getPhysObjectsInAABB(playerRangeBB);
        double worldResultDistFromPlayer = 420000000D;
        if (vanillaTrace != null && vanillaTrace.hitVec != null) {
            worldResultDistFromPlayer = vanillaTrace.hitVec.distanceTo(vec31);
        }

        for (PhysicsObject wrapper : nearbyShips) {
            if (wrapper == toIgnore) continue;
            ShipTransform shipTransform = wrapper.getShipTransformationManager().getRenderTransform();
            Vec3d playerEyesPos = shipTransform.transform(vec31, TransformType.GLOBAL_TO_SUBSPACE);
            Vec3d playerEyesReachAdded = shipTransform.transform(vec32, TransformType.GLOBAL_TO_SUBSPACE);
            RayTraceResult resultInShip = world.rayTraceBlocks(
                    playerEyesPos, playerEyesReachAdded,
                    stopOnLiquid, ignoreBlockWithoutBoundingBox, returnLastUncollidableBlock
            );
            if (resultInShip != null && resultInShip.hitVec != null
                    && resultInShip.typeOfHit == RayTraceResult.Type.BLOCK) {
                double shipResultDistFromPlayer = resultInShip.hitVec.distanceTo(playerEyesPos);
                if (shipResultDistFromPlayer < worldResultDistFromPlayer) {
                    worldResultDistFromPlayer = shipResultDistFromPlayer;
                    // The hitVec must ALWAYS be in global coordinates.
                    resultInShip.hitVec = shipTransform
                            .transform(resultInShip.hitVec, TransformType.SUBSPACE_TO_GLOBAL);
                    vanillaTrace = resultInShip;
                }
            }
        }

        this.shouldInterceptRayTrace = wasIntercepting;
        return vanillaTrace;
    }

    @Override
    public RayTraceResult rayTraceBlocksInShip(
            World world, Vec3d vec31, Vec3d vec32, boolean stopOnLiquid,
            boolean ignoreBlockWithoutBoundingBox, boolean returnLastUncollidableBlock, PhysicsObject toUse
    ) {
        boolean wasIntercepting = this.shouldInterceptRayTrace;
        this.shouldInterceptRayTrace = false;

        ShipTransform shipTransform = toUse.getShipTransformationManager().getRenderTransform();

        Vec3d traceStart = shipTransform.transform(vec31,
                TransformType.GLOBAL_TO_SUBSPACE);
        Vec3d traceEnd = shipTransform.transform(vec32,
                TransformType.GLOBAL_TO_SUBSPACE);

        RayTraceResult resultInShip = world.rayTraceBlocks(
                traceStart, traceEnd,
                stopOnLiquid, ignoreBlockWithoutBoundingBox, returnLastUncollidableBlock
        );
        if (resultInShip != null && resultInShip.hitVec != null && resultInShip.typeOfHit == RayTraceResult.Type.BLOCK) {
            // The hitVec must ALWAYS be in global coordinates.
            resultInShip.hitVec = shipTransform
                    .transform(resultInShip.hitVec, TransformType.SUBSPACE_TO_GLOBAL);
            this.shouldInterceptRayTrace = wasIntercepting;
            return resultInShip;
        }

        this.shouldInterceptRayTrace = wasIntercepting;
        return null;
    }

    @Override
    public boolean getShouldInterceptRayTrace() {
        return this.shouldInterceptRayTrace;
    }

    @Override
    public void setShouldInterceptRayTrace(boolean value) {
        this.shouldInterceptRayTrace = value;
    }
    @Override
    public ThreadLocal<PhysicsObject> getDontInterceptShip() {
        return this.dontInterceptShip;
    }

    //-----originally from IHasShipManager-----
    @Override
    public IPhysObjectWorld getManager() {
        return this.manager;
    }

    @Override
    public void setManager(IPhysObjectWorld physObjectWorld) {
        this.manager = physObjectWorld;
    }

    @Override
    @NotNull
    public ShipLighting getLighting() {
        return this.lighting;
    }

    @Override
    @NotNull
    public EntityDraggable getEntityDragger() {
        return this.entityDragger;
    }
}
