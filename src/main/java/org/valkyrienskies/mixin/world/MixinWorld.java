package org.valkyrienskies.mixin.world;

import com.google.common.base.Predicate;
import com.google.common.collect.Lists;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.*;
import net.minecraft.world.IWorldEventListener;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.CapabilityDispatcher;
import org.joml.Vector3d;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.Interface.Remap;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.common.capability.VSCapabilityRegistry;
import org.valkyrienskies.mod.common.capability.anchored_mount.IShipAnchoredMount;
import org.valkyrienskies.mod.common.capability.anchored_mount.ImplCapabilityShipAnchoredMount;
import org.valkyrienskies.mod.common.capability.ship_world.IShipWorld;
import org.valkyrienskies.mod.common.config.VSConfig;
import org.valkyrienskies.mod.common.config.VSConfig.ExplosionMode;
import org.valkyrienskies.mod.common.ships.entity_interaction.EntityCollisionInjector;
import org.valkyrienskies.mod.common.ships.entity_interaction.EntityDraggable;
import org.valkyrienskies.mod.common.ships.fluids.ShipWaterVolume;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.valkyrienskies.mod.common.ships.ship_world.IHasShipManager;
import org.valkyrienskies.mod.common.ships.ship_world.IPhysObjectWorld;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.util.TransformedAABB;
import org.valkyrienskies.mod.common.util.VSMath;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import org.valkyrienskies.mod.fixes.MixinWorldIntrinsicMethods;
import valkyrienwarfare.api.TransformType;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

// TODO: This class is horrible
//       Who cares lol ~Tri0de
//       Well I don't care at least xd ~Zoroark
@Mixin(value = World.class, priority = 2018)
@Implements({
        @Interface(iface = MixinWorldIntrinsicMethods.class, prefix = "vs$", remap = Remap.NONE),
        @Interface(iface = IHasShipManager.class, prefix = "legacy$", remap = Remap.NONE)
})
public abstract class MixinWorld {
    private static final double MAX_ENTITY_RADIUS_ALT = 2;
    private static final double BOUNDING_BOX_EDGE_LIMIT = 120000000;
    private static final double BOUNDING_BOX_SIZE_LIMIT = 120000000;

    @Shadow
    protected List<IWorldEventListener> eventListeners;

    @Unique
    private CapabilityDispatcher vs$shipDispatcher;
    @Unique
    private IShipWorld vs$shipWorld;

    //-----legacy stuff starts here-----
    /**
     * Bridges integrations compiled against the former world-backed ship manager to its
     * capability-backed replacement.
     */
    public IPhysObjectWorld legacy$getManager() {
        World world = (World) ((Object) this);
        IShipWorld shipWorld = world.getCapability(VSCapabilityRegistry.VS_SHIP_WORLD, null);
        if (shipWorld == null || shipWorld.getManager() == null) {
            throw new IllegalStateException("Cannot access the ship manager before its world capability is initialized");
        }
        return shipWorld.getManager();
    }

    /**
     * Bridges the legacy manager initializer to the ship-world capability.
     */
    public void legacy$setManager(Function<World, IPhysObjectWorld> managerSupplier) {
        World world = (World) ((Object) this);
        IShipWorld shipWorld = world.getCapability(VSCapabilityRegistry.VS_SHIP_WORLD, null);
        if (shipWorld == null) {
            throw new IllegalStateException("Cannot initialize the ship manager without its world capability");
        }
        shipWorld.setManager(managerSupplier.apply(world));
    }
    //-----legacy stuff ends here-----

    @WrapOperation(
            method = "updateEntityWithOptionalForce",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/entity/Entity;onUpdate()V"
            )
    )
    private void tickAlignedEntityInShipSpace(@NotNull Entity entity, @NotNull Operation<Void> original) {
        Runnable tickAction = () -> {
            if (!entity.world.isRemote && !entity.isRiding() && ImplCapabilityShipAnchoredMount.allowsCollisionsAndGravity(entity.getClass())) {
                IShipAnchoredMount anchor = entity.getCapability(VSCapabilityRegistry.VS_SHIP_ANCHORED_MOUNT, null);
                if (anchor != null && (anchor.isAnchoredToShip() || anchor.tryAnchorMount(entity))) {
                    PhysicsObject ship = ValkyrienUtils.getPhysoManagingBlock(entity.world, anchor.getLocalAnchorBlock()).orElse(null);
                    if (ship != null) {
                        ImplCapabilityShipAnchoredMount.tickAlignedEntity(entity, ship, anchor, () -> original.call(entity));
                        return;
                    }
                }
            }
            original.call(entity);
        };

        if (entity instanceof EntityLivingBase) ShipWaterVolume.runWithMaskedEntityFluidReads(tickAction);
        else tickAction.run();
    }

    private static boolean isBoundingBoxTooLarge(AxisAlignedBB alignedBB) {
        if ((alignedBB.maxX - alignedBB.minX) * (alignedBB.maxY - alignedBB.minY) * (alignedBB.maxZ
            - alignedBB.minZ) > BOUNDING_BOX_SIZE_LIMIT) {
            return true;
        }
        if (alignedBB.maxX - alignedBB.minX > BOUNDING_BOX_EDGE_LIMIT ||
            alignedBB.maxY - alignedBB.minY > BOUNDING_BOX_EDGE_LIMIT ||
            alignedBB.maxZ - alignedBB.minZ > BOUNDING_BOX_EDGE_LIMIT) {
            return true;
        }
        return alignedBB.maxX > Integer.MAX_VALUE || alignedBB.maxX < Integer.MIN_VALUE
            || alignedBB.minX > Integer.MAX_VALUE || alignedBB.minX < Integer.MIN_VALUE
            || alignedBB.maxY > Integer.MAX_VALUE || alignedBB.maxY < Integer.MIN_VALUE
            || alignedBB.minY > Integer.MAX_VALUE || alignedBB.minY < Integer.MIN_VALUE
            || alignedBB.maxZ > Integer.MAX_VALUE || alignedBB.maxZ < Integer.MIN_VALUE
            || alignedBB.minZ > Integer.MAX_VALUE || alignedBB.minZ < Integer.MIN_VALUE;
    }

    /**
     * This is easier to have as an overwrite because there's less laggy hackery to be done then :P
     *
     * @author DaPorkchop_
     */
    @Overwrite
    public void spawnParticle(
            int particleID, boolean ignoreRange, double x, double y, double z,
            double xSpeed, double ySpeed, double zSpeed, int... parameters
    ) {
        BlockPos pos = new BlockPos(x, y, z);
        World thisWorld = (World) ((Object) this);
        Optional<PhysicsObject> physicsObject = ValkyrienUtils.getPhysoManagingBlock(thisWorld, pos);

        //the client particle pipeline needs the original
        //ship-space position so it can retain
        //ownership through creation and range checks
        //server listeners still expect world space.
        if (physicsObject.isPresent() && !thisWorld.isRemote) {
            Vector3d newPosVec = new Vector3d(x, y, z);
            physicsObject.get().getShipTransformationManager()
                .getCurrentTickTransform()
                .transformPosition(newPosVec, TransformType.SUBSPACE_TO_GLOBAL);
            x = newPosVec.x;
            y = newPosVec.y;
            z = newPosVec.z;
        }
        for (IWorldEventListener eventListener : this.eventListeners) {
            eventListener.spawnParticle(particleID, ignoreRange, x, y, z, xSpeed, ySpeed, zSpeed, parameters);
        }
    }

    @Shadow
    public IBlockState getBlockState(BlockPos pos) {
        return null;
    }

    @Shadow
    protected abstract boolean isChunkLoaded(int x, int z, boolean allowEmpty);

    @Shadow
    public abstract Chunk getChunk(int chunkX, int chunkZ);

    /**
     * Prevents the game from freezing by limiting the size of collision queries.
     */
    @Inject(method = "getCollisionBoxes(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/AxisAlignedBB;ZLjava/util/List;)Z", at = @At("HEAD"), cancellable = true)
    private void preGetCollisionBoxes(
            @Nullable Entity entityIn, AxisAlignedBB aabb, boolean p_191504_3_,
            @Nullable List<AxisAlignedBB> outList, CallbackInfoReturnable<Boolean> callbackInfo
    ) {
        double deltaX = Math.abs(aabb.maxX - aabb.minX);
        double deltaY = Math.abs(aabb.maxY - aabb.minY);
        double deltaZ = Math.abs(aabb.maxZ - aabb.minZ);
        if (Math.max(deltaX, Math.max(deltaY, deltaZ)) > 99999D) {
            System.err.println(entityIn + "\ntried going extremely fast during the collision step");
            new Exception().printStackTrace();
            callbackInfo.setReturnValue(Boolean.FALSE);
            callbackInfo.cancel();
        }
    }

    private <T extends Entity> List<T> getEntitiesWithinAABBOriginal(Class<? extends T> clazz,
        AxisAlignedBB aabb,
        @Nullable Predicate<? super T> filter) {
        int i = MathHelper.floor((aabb.minX - MAX_ENTITY_RADIUS_ALT) / 16.0D);
        int j = MathHelper.ceil((aabb.maxX + MAX_ENTITY_RADIUS_ALT) / 16.0D);
        int k = MathHelper.floor((aabb.minZ - MAX_ENTITY_RADIUS_ALT) / 16.0D);
        int l = MathHelper.ceil((aabb.maxZ + MAX_ENTITY_RADIUS_ALT) / 16.0D);
        List<T> list = Lists.newArrayList();

        for (int i1 = i; i1 < j; ++i1) {
            for (int j1 = k; j1 < l; ++j1) {
                if (this.isChunkLoaded(i1, j1, true)) {
                    this.getChunk(i1, j1)
                        .getEntitiesOfTypeWithinAABB(clazz, aabb, list, filter);
                }
            }
        }

        return list;
    }

    private List<Entity> getEntitiesInAABBexcludingOriginal(@Nullable Entity entityIn,
        AxisAlignedBB boundingBox,
        @Nullable Predicate<? super Entity> predicate) {
        List<Entity> list = Lists.newArrayList();
        int i = MathHelper.floor((boundingBox.minX - MAX_ENTITY_RADIUS_ALT) / 16.0D);
        int j = MathHelper.floor((boundingBox.maxX + MAX_ENTITY_RADIUS_ALT) / 16.0D);
        int k = MathHelper.floor((boundingBox.minZ - MAX_ENTITY_RADIUS_ALT) / 16.0D);
        int l = MathHelper.floor((boundingBox.maxZ + MAX_ENTITY_RADIUS_ALT) / 16.0D);

        if (isBoundingBoxTooLarge(boundingBox)) {
            new Exception("Tried getting entities from giant bounding box of " + boundingBox)
                .printStackTrace();
            return list;
        }
        for (int i1 = i; i1 <= j; ++i1) {
            for (int j1 = k; j1 <= l; ++j1) {
                if (this.isChunkLoaded(i1, j1, true)) {
                    this.getChunk(i1, j1)
                        .getEntitiesWithinAABBForEntity(entityIn, boundingBox, list,
                            predicate);
                }
            }
        }

        return list;
    }

    /**
     * @author thebest108
     */
    @Overwrite
    public <T extends Entity> List<T> getEntitiesWithinAABB(Class<? extends T> clazz,
        AxisAlignedBB aabb, @Nullable Predicate<? super T> filter) {
        List<T> toReturn = this.getEntitiesWithinAABBOriginal(clazz, aabb, filter);
        BlockPos pos = new BlockPos((aabb.minX + aabb.maxX) / 2D, (aabb.minY + aabb.maxY) / 2D,
            (aabb.minZ + aabb.maxZ) / 2D);
        World thisWorld = (World) ((Object) this);
        Optional<PhysicsObject> physicsObject = ValkyrienUtils.getPhysoManagingBlock(thisWorld, pos);

        if (physicsObject.isPresent()) {
            TransformedAABB poly = new TransformedAABB(aabb, physicsObject.get()
                .getShipTransformationManager()
                .getCurrentTickTransform(),
                TransformType.SUBSPACE_TO_GLOBAL);
            aabb = poly.getEnclosedAABB();// .contract(.3D);
            toReturn.addAll(this.getEntitiesWithinAABBOriginal(clazz, aabb, filter));
        }
        return toReturn;
    }

    /**
     * aa
     *
     * @author xd
     */
    @Overwrite
    public List<Entity> getEntitiesInAABBexcluding(@Nullable Entity entityIn,
        AxisAlignedBB boundingBox, @Nullable Predicate<? super Entity> predicate) {
        if (isBoundingBoxTooLarge(boundingBox)) {
            new Exception("Tried getting entities from giant bounding box of " + boundingBox)
                .printStackTrace();
            return new ArrayList<>();
        }

        List<Entity> toReturn = this
            .getEntitiesInAABBexcludingOriginal(entityIn, boundingBox, predicate);

        BlockPos pos = new BlockPos((boundingBox.minX + boundingBox.maxX) / 2D,
            (boundingBox.minY + boundingBox.maxY) / 2D, (boundingBox.minZ + boundingBox.maxZ) / 2D);

        World thisWorld = (World) ((Object) this);
        Optional<PhysicsObject> physicsObject = ValkyrienUtils.getPhysoManagingBlock(thisWorld, pos);

        if (physicsObject.isPresent()) {
            TransformedAABB poly = new TransformedAABB(boundingBox, physicsObject.get()
                .getShipTransformationManager()
                .getCurrentTickTransform(),
                TransformType.SUBSPACE_TO_GLOBAL);
            boundingBox = poly.getEnclosedAABB();
            IShipAnchoredMount anchor = entityIn == null ? null : entityIn.getCapability(VSCapabilityRegistry.VS_SHIP_ANCHORED_MOUNT, null);
            if (anchor == null || !anchor.isTickingInShipSpace()) boundingBox = boundingBox.shrink(.3D);

            if (isBoundingBoxTooLarge(boundingBox)) {
                new Exception("Tried getting entities from giant bounding box of " + boundingBox)
                    .printStackTrace();
                return new ArrayList<>();
            }

            toReturn
                .addAll(this.getEntitiesInAABBexcludingOriginal(entityIn, boundingBox, predicate));
        }
        return toReturn;
    }

    // This is a forge method not vanilla, so we don't remap this.
    @Shadow(remap = false)
    public abstract Iterator<Chunk> getPersistentChunkIterable(Iterator<Chunk> chunkIterator);

    @Intrinsic(displace = true)
    public Iterator<Chunk> vs$getPersistentChunkIterable(Iterator<Chunk> chunkIterator) {
        ArrayList<Chunk> persistentChunks = new ArrayList<>();
        while (chunkIterator.hasNext()) {
            Chunk chunk = chunkIterator.next();
            persistentChunks.add(chunk);
        }
        Iterator<Chunk> replacementIterator = persistentChunks.iterator();

        return getPersistentChunkIterable(replacementIterator);
    }

    @Inject(method = "rayTraceBlocks(Lnet/minecraft/util/math/Vec3d;Lnet/minecraft/util/math/Vec3d;ZZZ)Lnet/minecraft/util/math/RayTraceResult;", at = @At("HEAD"), cancellable = true)
    private void preRayTraceBlocks(Vec3d vec31, Vec3d vec32, boolean stopOnLiquid,
        boolean ignoreBlockWithoutBoundingBox,
        boolean returnLastUncollidableBlock, CallbackInfoReturnable<RayTraceResult> callbackInfo
    ) {
        World thisWorld = (World) ((Object) this);
        IShipWorld shipWorld = thisWorld.getCapability(VSCapabilityRegistry.VS_SHIP_WORLD, null);
        if (shipWorld == null || !shipWorld.getShouldInterceptRayTrace()) return;

        callbackInfo.setReturnValue(shipWorld.rayTraceBlocksIgnoreShip(
                thisWorld, vec31, vec32, stopOnLiquid,
                ignoreBlockWithoutBoundingBox, returnLastUncollidableBlock,
                shipWorld.getDontInterceptShip().get()
        ));
    }

    private static final RayTraceResult DUMMY_RAYTRACE_RESULT = new RayTraceResult(Vec3d.ZERO, EnumFacing.DOWN);

    /**
     * Use Bresenham's tracing algorithm instead of raytracing for getBlockDensity, makes it way faster
     */
    @Redirect(
        method = "getBlockDensity",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/World;rayTraceBlocks(Lnet/minecraft/util/math/Vec3d;Lnet/minecraft/util/math/Vec3d;)Lnet/minecraft/util/math/RayTraceResult;"
        )
    )
    private RayTraceResult rayTraceBlocksForGetBlockDensity(World world, Vec3d start, Vec3d end) {
        //get IShipWorld
        World thisWorld = (World) ((Object) this);
        IShipWorld shipWorld = thisWorld.getCapability(VSCapabilityRegistry.VS_SHIP_WORLD, null);
        if (shipWorld == null) return null;

        if (VSConfig.explosionMode == ExplosionMode.VANILLA) {
            // Vanilla raytrace, ignore ships and perform the function like normal
            shipWorld.setShouldInterceptRayTrace(false);
            RayTraceResult result = rayTraceBlocks(start, end);
            shipWorld.setShouldInterceptRayTrace(true);
            return result;
        } 
        else if (VSConfig.explosionMode == ExplosionMode.SLOW_VANILLA) {
            // Vanilla raytrace, include ships and perform the function like normal
            return rayTraceBlocks(start, end);
        }

        Predicate<BlockPos> canCollide = pos -> {
            IBlockState blockState = world.getBlockState(pos);
            return blockState.getBlock().canCollideCheck(blockState, false);
        };

        // Get all the blocks between start and end
        List<BlockPos> blocks = VSMath.generateLineBetween(start, end, BlockPos::new);
        // Whether or not this ray trace hit a block that was collidable.
        boolean collided = blocks.stream().anyMatch(canCollide);

        if (shipWorld.getManager() != null) {
            List<PhysicsObject> nearbyShips = shipWorld.getManager().getPhysObjectsInAABB(
                new AxisAlignedBB(start.x, start.y, start.z, end.x, end.y, end.z)
            );

            for (PhysicsObject obj : nearbyShips) {
                Vec3d transformedStart = obj.transformVector(start, TransformType.GLOBAL_TO_SUBSPACE);
                Vec3d transformedEnd = obj.transformVector(end, TransformType.GLOBAL_TO_SUBSPACE);

                // Transform the raytrace into ship space and check whether or not it hit a block
                List<BlockPos> physoBlocks = VSMath.generateLineBetween(transformedStart, transformedEnd, BlockPos::new);
                collided |= physoBlocks.stream().anyMatch(canCollide);
            }
        }

        // The method only checks if the return object is null, so we don't need any
        // important information in the ray trace result.
        return collided ? DUMMY_RAYTRACE_RESULT : null;
    }

    /**
     * A shadow of the method getBlockDensity() uses to do ray-tracing.
     */
    @Shadow
    public abstract RayTraceResult rayTraceBlocks(Vec3d start, Vec3d end);

    @Shadow
    public abstract boolean checkBlockCollision(AxisAlignedBB axisAlignedBB);

    /**
     * This mixin fixes players getting kicked for flying when they're standing on the ground.
     */
    @Inject(method = "checkBlockCollision", at = @At("HEAD"), cancellable = true)
    public void postCheckBlockCollision(final AxisAlignedBB axisAlignedBB, final CallbackInfoReturnable<Boolean> callbackInfoReturnable) {
        //get IShipWorld
        World thisWorld = (World) ((Object) this);
        IShipWorld shipWorld = thisWorld.getCapability(VSCapabilityRegistry.VS_SHIP_WORLD, null);
        if (shipWorld == null) return;

        // If there wasn't a collision in the world, then check if there is a collision in ships
        final List<PhysicsObject> physObjectsInAABB = shipWorld.getManager().getPhysObjectsInAABB(axisAlignedBB);
        for (final PhysicsObject physicsObject : physObjectsInAABB) {
            final ShipTransform shipTransform = physicsObject.getShipTransform();
            final AxisAlignedBB aabbInShipSpace = new TransformedAABB(axisAlignedBB, shipTransform.getGlobalToSubspace()).getEnclosedAABB();
            final boolean collisionInShip = this.checkBlockCollision(aabbInShipSpace);
            if (collisionInShip) {
                callbackInfoReturnable.setReturnValue(true);
                return;
            }
        }
    }

    // Keep ship-local placement and spawning clear of the ship's own carrier.
    @WrapOperation(
            method = "checkNoEntityCollision(Lnet/minecraft/util/math/AxisAlignedBB;Lnet/minecraft/entity/Entity;)Z",
            at = @At(value = "FIELD", target = "Lnet/minecraft/entity/Entity;preventEntitySpawning:Z")
    )
    private boolean checkShipCarrierObstruction(
            @NotNull Entity entity, @NotNull Operation<Boolean> original,
            @Local(argsOnly = true) @NotNull AxisAlignedBB bounds
    ) {
        if (!original.call(entity)) return false;

        World world = (World) (Object) this;
        PhysicsObject ship = ValkyrienUtils.getPhysoManagingBlock(world, new BlockPos(VSMath.getCenter(bounds))).orElse(null);
        return ship == null || ship.getShipData().entityAttachment == null
                || !ship.getShipData().entityAttachment.entityUuid().equals(entity.getUniqueID());
    }

    //boats r weird
    @Nullable
    @WrapOperation(
            method = "getCollisionBoxes(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/AxisAlignedBB;)Ljava/util/List;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/Entity;getCollisionBoundingBox()Lnet/minecraft/util/math/AxisAlignedBB;")
    )
    private AxisAlignedBB keepShipBoatTopContact(
            @NotNull Entity collisionEntity, @NotNull Operation<AxisAlignedBB> original,
            @Local(argsOnly = true) @Nullable Entity movingEntity
    ) {
        AxisAlignedBB collisionBox = original.call(collisionEntity);
        if (collisionBox != null && movingEntity != null) {
            IShipAnchoredMount anchor = movingEntity.getCapability(VSCapabilityRegistry.VS_SHIP_ANCHORED_MOUNT, null);
            if (anchor != null && anchor.isTickingInShipSpace()) {
                return ImplCapabilityShipAnchoredMount.getCollisionBoxInShipSpace(collisionBox, movingEntity, collisionEntity);
            }
        }
        if (collisionBox == null || movingEntity == null || !(collisionEntity instanceof EntityBoat) || EntityDraggable.getActiveShip(collisionEntity) == null) {
            return collisionBox;
        }

        return EntityCollisionInjector.getBoatCollisionBox(collisionBox, movingEntity.getEntityBoundingBox());
    }
    @Nullable
    @WrapOperation(method = "getCollisionBoxes(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/AxisAlignedBB;)Ljava/util/List;",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/Entity;getCollisionBox(Lnet/minecraft/entity/Entity;)Lnet/minecraft/util/math/AxisAlignedBB;"))
    private AxisAlignedBB getShipLocalEntityCollisionBox(@NotNull Entity movingEntity, @NotNull Entity collisionEntity, @NotNull Operation<AxisAlignedBB> original) {
        return ImplCapabilityShipAnchoredMount.getCollisionBoxInShipSpace(original.call(movingEntity, collisionEntity), movingEntity, collisionEntity);
    }

    // Transient ship providers keep one instance for the lifetime of their dispatcher.
    @WrapOperation(
            method = "getCapability",
            at = @At(value = "INVOKE", target = "Lnet/minecraftforge/common/capabilities/CapabilityDispatcher;getCapability(Lnet/minecraftforge/common/capabilities/Capability;Lnet/minecraft/util/EnumFacing;)Ljava/lang/Object;"),
            remap = false,
            require = 0
    )
    @Nullable
    private Object reuseShipCapability(
            CapabilityDispatcher dispatcher, Capability<?> capability,
            @Nullable EnumFacing facing, Operation<Object> original
    ) {
        if (facing != null || capability == null || capability != VSCapabilityRegistry.VS_SHIP_WORLD) {
            return original.call(dispatcher, capability, facing);
        }

        if (vs$shipDispatcher != dispatcher || vs$shipWorld == null) {
            vs$shipWorld = (IShipWorld) original.call(dispatcher, capability, null);
            vs$shipDispatcher = dispatcher;
        }
        return vs$shipWorld;
    }
}
