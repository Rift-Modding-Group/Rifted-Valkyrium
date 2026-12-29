package org.valkyrienskies.mixin.entity;

import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityBoat;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.DamageSource;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.capabilities.CapabilityDispatcher;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.valkyrienskies.mod.common.capability.VSCapabilityRegistry;
import org.valkyrienskies.mod.common.capability.anchored_mount.IShipAnchoredMount;
import org.valkyrienskies.mod.common.capability.anchored_mount.ImplCapabilityShipAnchoredMount;
import org.valkyrienskies.mod.common.capability.entity_ship_draggable.IEntityShipDraggable;
import org.valkyrienskies.mod.common.capability.ship_world.IShipWorld;
import org.valkyrienskies.mod.common.config.VSConfig;
import org.valkyrienskies.mod.common.ships.ShipData;
import org.valkyrienskies.mod.common.ships.entity_interaction.EntityDraggable;
import org.valkyrienskies.mod.common.ships.chunk_claims.ShipChunkAllocator;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.ships.fluids.ShipWaterVolume;
import org.valkyrienskies.mod.common.ships.entity_interaction.EntityShipMountData;
import org.valkyrienskies.mod.common.util.JOML;
import org.valkyrienskies.mod.common.util.TransformedAABB;
import org.valkyrienskies.mod.common.util.ValkyrienNBTUtils;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import valkyrienwarfare.api.TransformType;

import javax.annotation.Nullable;
import java.util.Optional;
import java.util.UUID;

@Mixin(Entity.class)
public abstract class MixinEntity {
    @Shadow
    public float rotationYaw;
    @Shadow
    public float rotationPitch;
    @Shadow
    public float prevRotationYaw;
    @Shadow
    public float prevRotationPitch;
    @Shadow
    public World world;
    @Shadow
    public double posX;
    @Shadow
    public double posY;
    @Shadow
    public double posZ;

    private Vector3d searchVector = null;

    @Unique
    private CapabilityDispatcher vs$shipDispatcher;
    @Unique
    private IEntityShipDraggable vs$draggable;
    @Unique
    private IShipAnchoredMount vs$anchoredMount;

    /**
     * Runs only after a successful dismount, including dismounts initiated by other mods.
     * Vanilla and the vehicle retain control of placement; the rider keeps the carrier's ship frame.
     */
    @Inject(method = "removePassenger", at = @At("RETURN"))
    private void retainShipOnDismount(Entity passenger, CallbackInfo callbackInfo) {
        Entity carrier = (Entity) (Object) this;
        ShipData ship = EntityDraggable.getActiveShip(carrier.getLowestRidingEntity());
        if (ship == null || !EntityDraggable.startTrackingShip(passenger, ship)) return;

        IEntityShipDraggable draggable = passenger.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (draggable != null && draggable.getShipLocalMovementData() != null) {
            draggable.getShipLocalMovementData().clear();
        }
        // Riding movement packets may have left the carrier displacement in the rider's motion.
        passenger.motionX = 0D;
        passenger.motionY = 0D;
        passenger.motionZ = 0D;
        passenger.fallDistance = 0F;
    }

    /**
     * This is easier to have as an overwrite because there's less laggy hackery to be done then :P
     *
     * @author DaPorkchop_
     */
    @Overwrite
    public Vec3d getLook(float partialTicks) {
        Vec3d original;
        if (partialTicks == 1f) original = this.getVectorForRotation(this.rotationPitch, this.rotationYaw);
        else {
            float f = this.prevRotationPitch + (this.rotationPitch - this.prevRotationPitch) * partialTicks;
            float f1 = this.prevRotationYaw + (this.rotationYaw - this.prevRotationYaw) * partialTicks;
            original = this.getVectorForRotation(f, f1);
        }

        Entity thisEntity = (Entity) ((Object) this);
        EntityShipMountData mountData = ValkyrienUtils.getMountedShipAndPos(thisEntity);
        if (mountData.isMounted()) {
            return mountData.mountedShip()
                .getShipTransformationManager()
                .getRenderTransform()
                .rotate(original, TransformType.SUBSPACE_TO_GLOBAL);
        }
        else return original;
    }

    /**
     * This is public in order to fix #437
     *
     * @author asdf
     */
    @Overwrite
    public final Vec3d getVectorForRotation(float pitch, float yaw) {
        // BEGIN VANILLA CODE
        float f = MathHelper.cos(-yaw * 0.017453292F - (float) Math.PI);
        float f1 = MathHelper.sin(-yaw * 0.017453292F - (float) Math.PI);
        float f2 = -MathHelper.cos(-pitch * 0.017453292F);
        float f3 = MathHelper.sin(-pitch * 0.017453292F);
        Vec3d vanilla = new Vec3d(f1 * f2, f3, f * f2);
        // END VANILLA CODE

        Entity thisEntity = (Entity) ((Object) this);
        EntityShipMountData mountData = ValkyrienUtils.getMountedShipAndPos(thisEntity);
        if (mountData.isMounted()) {
            return mountData.mountedShip()
                .getShipTransformationManager()
                .getRenderTransform()
                .rotate(vanilla, TransformType.SUBSPACE_TO_GLOBAL);
        }
        else return vanilla;
    }

    /*
    @Shadow
    public abstract void move(MoverType type, double x, double y, double z);
     */

    /**
     * This is easier to have as an overwrite because there's less laggy hackery to be done then :P
     *
     * @author DaPorkchop_
     */
    @Overwrite
    public double getDistanceSq(double x, double y, double z) {
        double d0 = this.posX - x;
        double d1 = this.posY - y;
        double d2 = this.posZ - z;
        double vanilla = d0 * d0 + d1 * d1 + d2 * d2;
        if (vanilla < 64.0D) {
            return vanilla;
        } else {
            Optional<PhysicsObject> physicsObject = ValkyrienUtils
                .getPhysoManagingBlock(world, new BlockPos(x, y, z));
            if (physicsObject.isPresent()) {
                Vector3d posVec = new Vector3d(x, y, z);
                physicsObject.get()
                    .getShipTransformationManager()
                    .getCurrentTickTransform()
                    .transformPosition(posVec, TransformType.SUBSPACE_TO_GLOBAL);
                posVec.x -= this.posX;
                posVec.y -= this.posY;
                posVec.z -= this.posZ;
                if (vanilla > posVec.lengthSquared()) {
                    return posVec.lengthSquared();
                }
            }
        }
        return vanilla;
    }

    /**
     * This is easier to have as an overwrite because there's less laggy hackery to be done then :P
     *
     * @author DaPorkchop_
     */
    @Overwrite
    public double getDistanceSq(BlockPos pos) {
        double vanilla = pos.getDistance((int) posX, (int) posY, (int) posZ);
        if (vanilla < 64.0D) {
            return vanilla;
        } else {
            Optional<PhysicsObject> physicsObject = ValkyrienUtils.getPhysoManagingBlock(world, pos);
            if (physicsObject.isPresent()) {
                Vector3d posVec = new Vector3d(pos.getX() + .5D, pos.getY() + .5D, pos.getZ() + .5D);
                physicsObject.get()
                    .getShipTransformationManager()
                    .getCurrentTickTransform()
                    .transformPosition(posVec, TransformType.SUBSPACE_TO_GLOBAL);
                posVec.x -= this.posX;
                posVec.y -= this.posY;
                posVec.z -= this.posZ;
                if (vanilla > posVec.lengthSquared()) {
                    return posVec.lengthSquared();
                }
            }
        }
        return vanilla;
    }

    @Redirect(method = "createRunningParticles", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/math/MathHelper;floor(D)I", ordinal = 0))
    private int runningParticlesFirstFloor(double d) {
        Entity thisEntity = (Entity) ((Object) this);
        ShipData lastTouchedShip = EntityDraggable.getActiveShip(thisEntity);
        if (lastTouchedShip == null) {
            searchVector = null;
            return MathHelper.floor(d);
        }
        else {
            searchVector = new Vector3d(this.posX, this.posY - 0.20000000298023224D, this.posZ);
            lastTouchedShip.getShipTransform().transformPosition(searchVector, TransformType.GLOBAL_TO_SUBSPACE);
            return MathHelper.floor(searchVector.x);
        }
    }

    @Redirect(method = "createRunningParticles", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/math/MathHelper;floor(D)I", ordinal = 1))
    private int runningParticlesSecondFloor(double d) {
        if (searchVector == null) {
            return MathHelper.floor(d);
        } else {
            return MathHelper.floor(searchVector.y);
        }
    }

    @Redirect(method = "createRunningParticles", at = @At(value = "INVOKE", target = "Lnet/minecraft/util/math/MathHelper;floor(D)I", ordinal = 2))
    public int runningParticlesThirdFloor(double d) {
        if (searchVector == null) {
            return MathHelper.floor(d);
        } else {
            return MathHelper.floor(searchVector.z);
        }
    }

    @Shadow
    public float getEyeHeight() {
        return 0.0f;
    }

    @Shadow public abstract World getEntityWorld();

    @Shadow public abstract boolean isInWater();

    @Shadow public boolean inWater;

    @Inject(method = "getPositionEyes(F)Lnet/minecraft/util/math/Vec3d;", at = @At("HEAD"), cancellable = true)
    private void getPositionEyesInject(float partialTicks, CallbackInfoReturnable<Vec3d> callbackInfo) {
        Entity thisEntity = (Entity) ((Object) this);
        EntityShipMountData mountData = ValkyrienUtils.getMountedShipAndPos(thisEntity);

        if (mountData.isMounted()) {
            Vector3d playerPosition = JOML.convert(mountData.mountPos());
            mountData.mountedShip()
                .getShipTransformationManager()
                .getRenderTransform()
                .transformPosition(playerPosition, TransformType.SUBSPACE_TO_GLOBAL);

            Vector3d playerEyes = new Vector3d(0, this.getEyeHeight(), 0);
            // Remove the original position added for the player's eyes
            // RotationMatrices.doRotationOnly(wrapper.wrapping.coordTransform.lToWTransform,
            // playerEyes);
            mountData.mountedShip()
                .getShipTransformationManager()
                .getCurrentTickTransform()
                .transformDirection(playerEyes, TransformType.SUBSPACE_TO_GLOBAL);
            // Add the new rotate player eyes to the position
            playerPosition.add(playerEyes);
            callbackInfo.setReturnValue(JOML.toMinecraft(playerPosition));
            callbackInfo.cancel(); // return the value, as opposed to the default one
        }
    }

    /**
     * This mixin removes the water slowdown effect when the player is in an air bubble.
     */
    @Inject(method = "handleWaterMovement", at = @At("HEAD"), cancellable = true)
    private void handleWaterMovement(CallbackInfoReturnable<Boolean> cir) {
        Entity thisEntity = (Entity) ((Object) this);
        IEntityShipDraggable entityShipDraggable = thisEntity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (entityShipDraggable == null || !entityShipDraggable.getInAirPocket()) return;

        this.inWater = false;
        cir.setReturnValue(false);
    }

    /**
     * This mixin removes the rendering effect when under water, and removes the drown bar on the gui.
     */
    @WrapOperation(
            method = "isInsideOfMaterial",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getBlockState(Lnet/minecraft/util/math/BlockPos;)Lnet/minecraft/block/state/IBlockState;"),
            require = 0
    )
    private IBlockState maskOceanAtEyes(World world, BlockPos pos, Operation<IBlockState> original) {
        IBlockState state = original.call(world, pos);
        Entity entity = (Entity) (Object) this;
        if (ShipWaterVolume.isFluid(state)
                && ShipWaterVolume.isWorldFluidMasked(world, entity.posX, entity.posY + entity.getEyeHeight(), entity.posZ)) {
            return Blocks.AIR.getDefaultState();
        }
        return state;
    }

    @WrapOperation(
            method = "doBlockCollisions",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/World;getBlockState(Lnet/minecraft/util/math/BlockPos;)Lnet/minecraft/block/state/IBlockState;"),
            require = 0
    )
    private IBlockState maskSealedFluidCollisions(World world, BlockPos pos, Operation<IBlockState> original) {
        IBlockState state = original.call(world, pos);
        Entity entity = (Entity) (Object) this;
        if (ShipWaterVolume.isFluid(state) && ShipWaterVolume.isWorldFluidMasked(world, entity.getEntityBoundingBox(), pos)) {
            return Blocks.AIR.getDefaultState();
        }
        return state;
    }

    @Inject(method = "isInsideOfMaterial", at = @At("HEAD"), cancellable = true)
    private void onPreIsInsideOfMaterial(Material materialIn, CallbackInfoReturnable<Boolean> cir) {
        Entity thisEntity = (Entity) ((Object) this);
        IEntityShipDraggable entityShipDraggable = thisEntity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (materialIn != Material.WATER) return;
        boolean pumped = entityShipDraggable != null && entityShipDraggable.getInAirPocket();
        if (pumped || ShipWaterVolume.isDry(thisEntity.world, thisEntity.posX, thisEntity.posY + thisEntity.getEyeHeight(), thisEntity.posZ)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "isInsideOfMaterial", at = @At("RETURN"), cancellable = true)
    private void detectShipFluidAtEyes(Material material, CallbackInfoReturnable<Boolean> callback) {
        if (callback.getReturnValueZ() || !ShipWaterVolume.isFluidMaterial(material)) return;
        Entity entity = (Entity) (Object) this;
        if (entity.getRidingEntity() instanceof EntityBoat) return;
        IEntityShipDraggable draggable = entity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (material == Material.WATER && draggable != null && draggable.getInAirPocket()) return;

        Vec3d eyes = new Vec3d(entity.posX, entity.posY + entity.getEyeHeight(), entity.posZ);
        AxisAlignedBB eyeBounds = new AxisAlignedBB(eyes.x, eyes.y, eyes.z, eyes.x, eyes.y, eyes.z).grow(0.001D);
        if (ShipChunkAllocator.isBlockInShipyard(new BlockPos(eyes))) return;
        IShipWorld shipWorld = entity.world.getCapability(VSCapabilityRegistry.VS_SHIP_WORLD, null);
        if (shipWorld == null || shipWorld.getManager() == null) return;

        for (PhysicsObject ship : shipWorld.getManager().getPhysObjectsInAABB(eyeBounds)) {
            if (ship.getShipData().ignoresCollisionWith(entity)) continue;
            ShipTransform transform = ship.getShipTransform();
            double originalX = entity.posX;
            double originalY = entity.posY;
            double originalZ = entity.posZ;
            AxisAlignedBB originalBounds = entity.getEntityBoundingBox();
            double originalMotionX = entity.motionX;
            double originalMotionY = entity.motionY;
            double originalMotionZ = entity.motionZ;
            double eyeHeight = entity.getEyeHeight();
            Vector3d localPosition = new Vector3d(originalX, originalY + eyeHeight, originalZ);
            transform.transformPosition(localPosition, TransformType.GLOBAL_TO_SUBSPACE);
            Vector3d localMotion = new Vector3d(originalMotionX, originalMotionY, originalMotionZ);
            transform.transformDirection(localMotion, TransformType.GLOBAL_TO_SUBSPACE);

            entity.posX = localPosition.x;
            entity.posY = localPosition.y - eyeHeight;
            entity.posZ = localPosition.z;
            entity.setEntityBoundingBox(new TransformedAABB(originalBounds, transform, TransformType.GLOBAL_TO_SUBSPACE).getEnclosedAABB());
            entity.motionX = localMotion.x;
            entity.motionY = localMotion.y;
            entity.motionZ = localMotion.z;

            boolean inShipFluid = entity.isInsideOfMaterial(material);

            Vector3d impulse = new Vector3d(entity.motionX, entity.motionY, entity.motionZ).sub(localMotion);
            transform.transformDirection(impulse, TransformType.SUBSPACE_TO_GLOBAL);
            entity.posX = originalX;
            entity.posY = originalY;
            entity.posZ = originalZ;
            entity.setEntityBoundingBox(originalBounds);
            entity.motionX = originalMotionX + impulse.x;
            entity.motionY = originalMotionY + impulse.y;
            entity.motionZ = originalMotionZ + impulse.z;
            if (inShipFluid) {
                callback.setReturnValue(true);
                break;
            }
        }
    }

    /**
     * This mixin removes the effect lava has on movement.
     */
    @Inject(method = "isInLava", at = @At("HEAD"), cancellable = true)
    private void onPreIsInLava(CallbackInfoReturnable<Boolean> cir) {
        Entity thisEntity = (Entity) ((Object) this);
        IEntityShipDraggable entityShipDraggable = thisEntity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (entityShipDraggable == null || !entityShipDraggable.getInAirPocket()) return;

        cir.setReturnValue(false);
    }

    @Inject(method = "isEntityInvulnerable", at = @At("HEAD"), cancellable = true)
    private void isEntityInvulnerable(DamageSource damageSource, CallbackInfoReturnable<Boolean> cir) {
        if (VSConfig.noFallDamageOnShip && damageSource == DamageSource.FALL) {
            Entity thisEntity = (Entity) ((Object) this);
            IEntityShipDraggable draggable = thisEntity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);

            //make sure nonplayer entities take fall damage when falling from a ship
            //while also not taking fall damage when falling onto a ship
            if (draggable != null && draggable.getLastTouchedShip() != null && draggable.getTicksSinceTouchedShip() == 0) {
                cir.setReturnValue(true);
            }
        }
    }

    /**
     * This is to update entities associated with chairs from other mods to ensure that
     * ship coordinates get translated to world coordinates for the passenger
     * */
    @Inject(method = "onUpdate", at = @At("HEAD"))
    private void preUpdateShipAnchoredMount(CallbackInfo callbackInfo) {
        Entity thisEntity = (Entity) ((Object) this);

        IShipAnchoredMount mount = ImplCapabilityShipAnchoredMount.getAlignedMount(thisEntity);
        if (mount == null || mount.isTickingInShipSpace()) return;
        if (!mount.isAnchoredToShip() && !mount.tryAnchorMount(thisEntity)) return;

        Optional<PhysicsObject> mountedShip = ValkyrienUtils.getPhysoManagingBlock(thisEntity.world, mount.getLocalAnchorBlock());
        if (mountedShip.isEmpty()) return;

        IShipWorld shipWorld = thisEntity.world.getCapability(VSCapabilityRegistry.VS_SHIP_WORLD, null);
        if (shipWorld != null) shipWorld.getEntityDragger().track(thisEntity);
        Vec3d globalMountPos = mountedShip.get().transformVector(mount.getLocalMountPos(), TransformType.SUBSPACE_TO_GLOBAL);
        thisEntity.setPosition(globalMountPos.x, globalMountPos.y, globalMountPos.z);

        for (Entity passenger : thisEntity.getPassengers()) {
            EntityShipMountData passengerMount = ValkyrienUtils.getAnchoredMountShipAndPos(passenger);
            if (passengerMount.isMounted()) {
                Vec3d position = passengerMount.mountedShip().transformVector(passengerMount.mountPos(), TransformType.SUBSPACE_TO_GLOBAL);
                passenger.setPosition(position.x, position.y, position.z);
            }
        }
    }

    /**
     * Make entities associated with chairs from other mods return their position in ship coordinates
     * */
    @Inject(method = "getPosition", at = @At("HEAD"), cancellable = true)
    private void getShipAnchoredMountPosition(CallbackInfoReturnable<BlockPos> callbackInfo) {
        Entity thisEntity = (Entity) ((Object) this);
        BlockPos anchor = ValkyrienUtils.getShipAnchoredPosition(thisEntity);
        if (anchor != null) callbackInfo.setReturnValue(anchor);
    }

    /**
     * Mostly to help out in making position on ship persistent
     */
    @Inject(method = "writeToNBT", at = @At("RETURN"))
    private void saveShipPosition(NBTTagCompound compound, CallbackInfoReturnable<NBTTagCompound> callbackInfo) {
        Entity entity = (Entity) (Object) this;
        if (entity.world == null || entity.world.isRemote) return;

        UUID shipId = null;
        Vector3d localPosition = null;

        //get from entity thats collidin w ship
        IEntityShipDraggable entityDraggable = entity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (entityDraggable != null) {
            Vector3dc pendingLocalPosition = entityDraggable.getPendingShipLocalPosition();
            if (entityDraggable.getPendingShipId() != null && pendingLocalPosition != null) {
                shipId = entityDraggable.getPendingShipId();
                localPosition = new Vector3d(pendingLocalPosition);
            }
        }

        //get from entity thats on a modded chair entity
        if (shipId == null) {
            Entity rootCarrier = entity;
            Entity ridingEntity = rootCarrier.getRidingEntity();
            while (ridingEntity != null) {
                rootCarrier = ridingEntity;
                ridingEntity = rootCarrier.getRidingEntity();
            }
            ShipData carryingShip = EntityDraggable.getActiveShip(rootCarrier);
            if (carryingShip == null) return;

            shipId = carryingShip.getUuid();
            localPosition = new Vector3d(entity.posX, entity.posY, entity.posZ);
            carryingShip.getShipTransform().transformPosition(localPosition, TransformType.GLOBAL_TO_SUBSPACE);
        }

        NBTTagCompound shipPosition = new NBTTagCompound();
        shipPosition.setUniqueId("Ship", shipId);
        IShipAnchoredMount anchor = ImplCapabilityShipAnchoredMount.getAlignedMount(entity);
        if (anchor != null && anchor.isAnchoredToShip()) {
            Vec3d anchorPosition = anchor.getLocalMountPos();
            localPosition.set(anchorPosition.x, anchorPosition.y, anchorPosition.z);
            shipPosition.setLong("Anchor", anchor.getLocalAnchorBlock().toLong());
        }
        ValkyrienNBTUtils.writeShipPosition(shipPosition, localPosition);
        compound.setTag("VSShipPosition", shipPosition);
    }

    /**
     * same here lol
     */
    @Inject(method = "readFromNBT", at = @At("RETURN"))
    private void restoreShipPosition(NBTTagCompound compound, CallbackInfo callbackInfo) {
        Entity entity = (Entity) (Object) this;
        if (entity.world == null || entity.world.isRemote || !compound.hasKey("VSShipPosition", 10)) {
            return;
        }

        NBTTagCompound shipPosition = compound.getCompoundTag("VSShipPosition");
        if (!shipPosition.hasUniqueId("Ship")) return;

        if (shipPosition.hasKey("Anchor", 4) && ImplCapabilityShipAnchoredMount.isAlignedEntity(entity.getClass())) {
            IShipAnchoredMount anchor = entity.getCapability(VSCapabilityRegistry.VS_SHIP_ANCHORED_MOUNT, null);
            if (anchor != null) {
                anchor.setAnchorMountData(
                        new Vec3d(shipPosition.getDouble("X"), shipPosition.getDouble("Y"), shipPosition.getDouble("Z")),
                        BlockPos.fromLong(shipPosition.getLong("Anchor"))
                );
            }
        }

        IEntityShipDraggable draggable = entity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (draggable == null) return;

        draggable.setPendingShipPosition(
                shipPosition.getUniqueId("Ship"),
                new Vector3d(shipPosition.getDouble("X"), shipPosition.getDouble("Y"), shipPosition.getDouble("Z")),
                false
        );
    }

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
        if (facing != null || capability == null || (capability != VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE
                && capability != VSCapabilityRegistry.VS_SHIP_ANCHORED_MOUNT)) {
            return original.call(dispatcher, capability, facing);
        }

        if (this.vs$shipDispatcher != dispatcher) {
            this.vs$draggable = null;
            this.vs$anchoredMount = null;
            this.vs$shipDispatcher = dispatcher;
        }
        if (capability == VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE) {
            if (this.vs$draggable == null) this.vs$draggable = (IEntityShipDraggable) original.call(dispatcher, capability, null);
            return this.vs$draggable;
        }
        if (this.vs$anchoredMount == null) this.vs$anchoredMount = (IShipAnchoredMount) original.call(dispatcher, capability, null);
        return this.vs$anchoredMount;
    }
}
