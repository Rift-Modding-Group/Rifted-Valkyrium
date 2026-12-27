package org.valkyrienskies.mixin.mod.riftlib;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.entity.Entity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.ModifyArgs;
import org.spongepowered.asm.mixin.injection.invoke.arg.Args;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.valkyrienskies.mod.common.ships.ship_world.IPhysObjectWorld;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import valkyrienwarfare.api.TransformType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Pseudo
@Mixin(targets = "anightdazingzoroark.riftlib.ray.RiftLibRaySegment", remap = false)
public abstract class MixinRiftLibRaySegment {
    @Shadow @Final
    private Entity rayCreator;

    @Shadow
    private void tryBreakBlock(@NotNull BlockPos pos) {
        throw new AssertionError();
    }

    @Unique
    private Map<BlockPos, RayTraceResult> vs$shipHits = new HashMap<>();

    @WrapOperation(
            method = {"processLine", "isImpactPositionVisible"},
            at = @At(value = "INVOKE", target = "Lanightdazingzoroark/riftlib/ray/RiftLibRaySegment;blocksBetween(Lnet/minecraft/util/math/Vec3d;Lnet/minecraft/util/math/Vec3d;)Ljava/util/List;")
    )
    @NotNull
    protected List<BlockPos> vs$includeShipBlocks(
            @Coerce Object segment, @NotNull Vec3d start, @NotNull Vec3d end,
            @NotNull Operation<List<BlockPos>> original
    ) {
        this.vs$shipHits.clear();
        IPhysObjectWorld manager = ValkyrienUtils.getPhysObjWorld(this.rayCreator.world);
        if (manager == null) return original.call(segment, start, end);
        List<PhysicsObject> ships = manager.getPhysObjectsInAABB(new AxisAlignedBB(start, end).grow(1E-6D));
        if (ships.isEmpty()) return original.call(segment, start, end);

        List<BlockPos> terrain = original.call(segment, start, end);
        for (PhysicsObject ship : ships) {
            if (ship.getShipData().isPeggedTo(this.rayCreator)) continue;
            ShipTransform transform = ship.getShipTransform();
            Vec3d from = transform.transform(start, TransformType.GLOBAL_TO_SUBSPACE);
            Vec3d to = transform.transform(end, TransformType.GLOBAL_TO_SUBSPACE);
            for (BlockPos pos : original.call(segment, from, to)) {
                if (!ship.getChunkClaim().containsBlock(pos) || !this.rayCreator.world.isBlockLoaded(pos) || this.rayCreator.world.isAirBlock(pos)) continue;
                AxisAlignedBB box = this.rayCreator.world.getBlockState(pos).getCollisionBoundingBox(this.rayCreator.world, pos);
                if (box == null) box = new AxisAlignedBB(pos);
                else box = box.offset(pos);
                RayTraceResult hit = box.calculateIntercept(from, to);
                Vec3d point;
                Vec3d normal;
                if (box.contains(from)) {
                    point = start;
                    normal = start.subtract(end);
                }
                else {
                    if (hit == null) continue;
                    point = transform.transform(hit.hitVec, TransformType.SUBSPACE_TO_GLOBAL);
                    normal = transform.rotate(new Vec3d(hit.sideHit.getDirectionVec()), TransformType.SUBSPACE_TO_GLOBAL);
                }
                EnumFacing face = EnumFacing.getFacingFromVector((float) normal.x, (float) normal.y, (float) normal.z);
                this.vs$shipHits.put(pos, new RayTraceResult(point, face, pos));
            }
        }
        if (this.vs$shipHits.isEmpty()) return terrain;

        // Preserve RiftLibrary's terrain traversal order at shared edges and corners.
        List<Map.Entry<BlockPos, Double>> visits = new ArrayList<>(terrain.size() + this.vs$shipHits.size());
        double distance = 0D;
        for (BlockPos pos : terrain) {
            if (!visits.isEmpty()) {
                RayTraceResult entry = new AxisAlignedBB(pos).calculateIntercept(start, end);
                if (entry != null) distance = Math.max(distance, start.squareDistanceTo(entry.hitVec));
            }
            visits.add(Map.entry(pos, distance));
        }
        this.vs$shipHits.forEach((pos, hit) -> visits.add(Map.entry(pos, start.squareDistanceTo(hit.hitVec))));
        visits.sort(Map.Entry.comparingByValue());
        return visits.stream().map(Map.Entry::getKey).toList();
    }

    // Keep the storage address in the hit set, and start the impact on the world side of the surface.
    @ModifyArgs(
            method = "processLine",
            at = @At(value = "INVOKE", target = "Lanightdazingzoroark/riftlib/ray/RiftLibRaySegment$TraceData;<init>(Lnet/minecraft/util/math/Vec3d;Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/util/EnumFacing;)V", ordinal = 0)
    )
    protected void vs$worldImpact(@NotNull Args args) {
        RayTraceResult hit = this.vs$shipHits.get(args.get(1));
        if (hit == null) return;
        Vec3d outside = hit.hitVec.add(new Vec3d(hit.sideHit.getDirectionVec()).scale(1E-5D));
        args.set(0, hit.hitVec);
        args.set(1, new BlockPos(outside).offset(hit.sideHit.getOpposite()));
        args.set(2, hit.sideHit);
    }

    @WrapOperation(
            method = "spreadImpact",
            at = @At(value = "INVOKE", target = "Lanightdazingzoroark/riftlib/ray/RiftLibRaySegment;canImpactContinueThrough(Lnet/minecraft/util/math/BlockPos;)Z")
    )
    protected boolean vs$spreadThroughShipBlocks(
            @Coerce Object segment, @NotNull BlockPos cell, @NotNull Operation<Boolean> original,
            @Local(argsOnly = true) @NotNull Set<BlockPos> hitBlocks
    ) {
        if (!original.call(segment, cell)) return false;
        IPhysObjectWorld manager = ValkyrienUtils.getPhysObjWorld(this.rayCreator.world);
        if (manager == null) return true;
        List<PhysicsObject> ships = manager.getPhysObjectsInAABB(new AxisAlignedBB(cell));
        if (ships.isEmpty()) return true;

        // Collect all ship blocks in the impact cell before breaking any of them.
        List<BlockPos> blocks = new ArrayList<>();
        for (PhysicsObject ship : ships) {
            if (ship.getShipData().isPeggedTo(this.rayCreator)) continue;
            ShipTransform transform = ship.getShipTransform();
            Vec3d center = transform.transform(new Vec3d(cell).add(0.5D, 0.5D, 0.5D), TransformType.GLOBAL_TO_SUBSPACE);
            // The half diagonal bounds a rotated unit cube in every orientation.
            double radius = Math.sqrt(3D) * 0.5D;
            BlockPos min = new BlockPos(center.x - radius, center.y - radius, center.z - radius);
            BlockPos max = new BlockPos(center.x + radius, center.y + radius, center.z + radius);
            for (BlockPos pos : BlockPos.getAllInBoxMutable(min, max)) {
                if (!ship.getChunkClaim().containsBlock(pos)) continue;
                Vec3d point = transform.transform(new Vec3d(pos).add(0.5D, 0.5D, 0.5D), TransformType.SUBSPACE_TO_GLOBAL);
                if (cell.equals(new BlockPos(point)) && this.rayCreator.world.isBlockLoaded(pos) && !this.rayCreator.world.isAirBlock(pos)) {
                    blocks.add(pos.toImmutable());
                }
            }
        }

        boolean passable = true;
        for (BlockPos pos : blocks) {
            hitBlocks.add(pos);
            if (original.call(segment, pos)) this.tryBreakBlock(pos);
            else passable = false;
        }
        return passable;
    }
}
