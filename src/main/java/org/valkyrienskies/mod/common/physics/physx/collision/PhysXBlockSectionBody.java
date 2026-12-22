package org.valkyrienskies.mod.common.physics.physx.collision;

import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.jetbrains.annotations.NotNull;
import org.valkyrienskies.mod.common.physics.BlockSection;
import org.valkyrienskies.mod.common.physics.GreedyBlockMerger;
import org.valkyrienskies.mod.common.physics.PhysicsUtils;
import org.valkyrienskies.mod.common.physics.physx.PhysXActor;
import org.valkyrienskies.mod.common.physics.physx.PhysXActorUtil;
import physx.JavaNativeRef;
import physx.NativeObject;
import physx.common.PxTransform;
import physx.physics.*;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * For block sections, which are just a group of blocks.
 */
public class PhysXBlockSectionBody extends AbstractPhysXCollisionObject<PhysXBlockSectionBody.Identifier> {
    @NotNull
    private final PxMaterial blockMaterial;
    @NotNull
    private final List<AxisAlignedBB> liquidBoxes = new ArrayList<>();
    private final Map<BlockPos, JavaNativeRef<BlockSection.BlockData>> breakableBlockReferences = new HashMap<>();

    public PhysXBlockSectionBody(
            @NotNull PhysXBlockSectionBody.Identifier identifier, @NotNull PxPhysics physics, @NotNull PxScene scene,
            @NotNull World world, @NotNull PxMaterial blockMaterial,
            @NotNull List<BlockSection.BlockData> blocks
    ) {
        super(identifier, physics, scene, () -> {
            //anchor the static actor at this section's block-aligned origin.
            PxTransform actorTransform = PhysXActorUtil.createTransform(identifier.getOriginX(), identifier.getOriginY(), identifier.getOriginZ());
            PxRigidStatic toReturn = physics.createRigidStatic(actorTransform);
            actorTransform.destroy();
            return toReturn;
        });
        this.blockMaterial = blockMaterial;

        // Merge compatible blocks to minimize shape count, keeping breakable
        // and non-full blocks separate for precise collision handling.
        GreedyBlockMerger mergeableLiquidBlocks = new GreedyBlockMerger();
        GreedyBlockMerger mergeableWaterBlocks = new GreedyBlockMerger();
        GreedyBlockMerger mergeableSolidBlocks = new GreedyBlockMerger();
        Map<BlockPos, BlockSection.BlockData> waterBlocksByPos = new HashMap<>();
        List<BlockSection.BlockData> separateBlocks = new ArrayList<>();
        for (BlockSection.BlockData block : blocks) {
            boolean breakable = PhysicsUtils.isShipBreakableBlock(block.state());

            if (block.liquid()) {
                mergeableLiquidBlocks.add(block.pos());
                if (breakable) {
                    separateBlocks.add(block);
                }
                else if (block.state().getMaterial() == Material.WATER) {
                    mergeableWaterBlocks.add(block.pos());
                    waterBlocksByPos.put(block.pos(), block);
                }
            }
            else if (breakable) {
                separateBlocks.add(block);
            }
            else if (mergeableSolidBlocks.isMergeableFullBlock(block.state())) {
                mergeableSolidBlocks.add(block.pos());
            }
            else {
                separateBlocks.add(block);
            }
        }

        mergeableLiquidBlocks.forEachMergedBlockBox((box, mergedBlocks) -> this.liquidBoxes.add(box));

        //attach merged water boxes as trigger shapes so liquid entry fires collision events.
        mergeableWaterBlocks.forEachMergedBlockBox((box, mergedBlocks) -> {
            BlockSection.BlockData representative = mergedBlocks.isEmpty() ? null : waterBlocksByPos.get(mergedBlocks.get(0));
            this.attachBoxShape(box, representative, true);
        });

        //attach merged full-block boxes as solid collision shapes.
        mergeableSolidBlocks.forEachMergedBlockBox((box, mergedBlocks) -> this.attachBoxShape(box, null, false));

        for (BlockSection.BlockData block : separateBlocks) {
            boolean breakable = PhysicsUtils.isShipBreakableBlock(block.state());

            if (block.liquid()) {
                if (breakable) this.attachBoxShape(new AxisAlignedBB(block.pos()), block, true);
                continue;
            }

            List<AxisAlignedBB> boxes = getCollisionBoxes(world, block.pos(), block.state(), false);
            if (boxes.isEmpty() && breakable) {
                this.attachBoxShape(new AxisAlignedBB(block.pos()), block, true);
            }
            else {
                for (AxisAlignedBB box : boxes) {
                    this.attachBoxShape(box, breakable ? block : null, false);
                }
            }
        }
    }

    public boolean isLiquidBlockIntersecting(@NotNull AxisAlignedBB box) {
        for (AxisAlignedBB liquidBox : this.liquidBoxes) {
            if (box.intersects(liquidBox)) return true;
        }
        return false;
    }

    public boolean hasLiquidBlocks() {
        return !this.liquidBoxes.isEmpty();
    }

    private void attachBoxShape(@NotNull AxisAlignedBB worldBox, @Nullable BlockSection.BlockData breakableBlock, boolean trigger) {
        PxShape shape = this.createBoxShape(worldBox, this.blockMaterial);
        if (shape == null) return;

        PhysXActor.SOLID.setFilter(shape);

        if (trigger) {
            shape.setFlag(PxShapeFlagEnum.eSIMULATION_SHAPE, false);
            shape.setFlag(PxShapeFlagEnum.eTRIGGER_SHAPE, true);
            shape.setFlag(PxShapeFlagEnum.eSCENE_QUERY_SHAPE, false);
        }

        double centerX = (worldBox.minX + worldBox.maxX) * 0.5D - this.identifier.getOriginX();
        double centerY = (worldBox.minY + worldBox.maxY) * 0.5D - this.identifier.getOriginY();
        double centerZ = (worldBox.minZ + worldBox.maxZ) * 0.5D - this.identifier.getOriginZ();

        PxTransform localPose = PhysXActorUtil.createTransform(centerX, centerY, centerZ);
        shape.setLocalPose(localPose);
        localPose.destroy();

        if (breakableBlock != null) {
            JavaNativeRef<BlockSection.BlockData> reference = this.breakableBlockReferences.computeIfAbsent(
                    breakableBlock.pos(),
                    pos -> new JavaNativeRef<>(breakableBlock)
            );
            shape.setUserData(reference);
        }
        this.addShape(shape);
    }

    @NotNull
    public World getWorld() {
        return this.identifier.world;
    }

    @Nullable
    public static BlockSection.BlockData getBreakableBlock(@NotNull PxShape shape) {
        NativeObject data = shape.getUserData();
        if (data == null || data.getAddress() == 0L) return null;

        JavaNativeRef<BlockSection.BlockData> reference = JavaNativeRef.fromNativeObject(data);
        return reference.get();
    }

    //---static helpers---
    public static List<AxisAlignedBB> getCollisionBoxes(World world, BlockPos pos, IBlockState state, boolean forceFullBlock) {
        List<AxisAlignedBB> boxes = new ArrayList<>();
        if (!forceFullBlock) {
            try {
                state.addCollisionBoxToList(world, pos, new AxisAlignedBB(pos), boxes, null, false);
            }
            catch (Throwable ignored) {
                boxes.clear();
            }
        }
        if (boxes.isEmpty()) {
            AxisAlignedBB fallback = getFallbackCollisionBox(world, pos, state, forceFullBlock);
            if (fallback != null) boxes.add(fallback);
        }
        return boxes;
    }

    @Nullable
    private static AxisAlignedBB getFallbackCollisionBox(World world, BlockPos pos, IBlockState state, boolean forceFullBlock) {
        if (forceFullBlock) return new AxisAlignedBB(pos);

        try {
            AxisAlignedBB local = state.getCollisionBoundingBox(world, pos);
            if (local != null) return local.offset(pos);
        }
        catch (Throwable ignored) {
            if (state.getMaterial().blocksMovement()) return new AxisAlignedBB(pos);
        }

        return null;
    }

    //---other classes---
    public static final class Identifier extends AbstractPhysXCollisionObject.Identifier {
        @NotNull
        private final World world;
        private final int sectionX;
        private final int sectionY;
        private final int sectionZ;
        private final int contentsHash;

        public Identifier(@NotNull World world, int sectionX, int sectionY, int sectionZ, int contentsHash) {
            this.world = world;
            this.sectionX = sectionX;
            this.sectionY = sectionY;
            this.sectionZ = sectionZ;
            this.contentsHash = contentsHash;
        }

        private int getOriginX() {
            return this.sectionX << 4;
        }

        private int getOriginY() {
            return this.sectionY << 4;
        }

        private int getOriginZ() {
            return this.sectionZ << 4;
        }

        @Override
        public boolean equals(Object object) {
            if (this == object) return true;
            if (!(object instanceof Identifier that)) return false;
            return this.world == that.world
                    && this.sectionX == that.sectionX
                    && this.sectionY == that.sectionY
                    && this.sectionZ == that.sectionZ
                    && this.contentsHash == that.contentsHash;
        }

        @Override
        public int hashCode() {
            int result = System.identityHashCode(this.world);
            result = 31 * result + this.sectionX;
            result = 31 * result + this.sectionY;
            result = 31 * result + this.sectionZ;
            result = 31 * result + this.contentsHash;
            return result;
        }

        @NotNull
        public World getWorld() {
            return this.world;
        }
    }
}
