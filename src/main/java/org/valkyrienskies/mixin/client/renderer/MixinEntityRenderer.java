package org.valkyrienskies.mixin.client.renderer;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityPlayerSP;
import net.minecraft.item.ItemStack;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.ActiveRenderInfo;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.passive.EntityAnimal;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.event.EntityViewRenderEvent;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.lwjgl.opengl.GL11;
import valkyrienwarfare.api.TransformType;
import valkyrienwarfare.api.RiftedValkyriumAPI;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.NotNull;
import org.valkyrienskies.mod.client.EventsClient;
import org.valkyrienskies.mod.client.VSKeyHandler;
import org.valkyrienskies.mod.common.item.ItemPhysicsStick;
import org.valkyrienskies.mod.client.entity_position.EntityRenderStateBackup;
import org.valkyrienskies.mod.client.render.ShipWaterRenderer;
import org.valkyrienskies.mod.common.capability.VSCapabilityRegistry;
import org.valkyrienskies.mod.common.capability.anchored_mount.IShipAnchoredMount;
import org.valkyrienskies.mod.common.capability.anchored_mount.ImplCapabilityShipAnchoredMount;
import org.valkyrienskies.mod.common.capability.entity_ship_draggable.IEntityShipDraggable;
import org.valkyrienskies.mod.common.capability.entity_ship_draggable.ShipLocalEntityMovementData;
import org.valkyrienskies.mod.common.capability.ship_pilot.IShipPilot;
import org.valkyrienskies.mod.common.capability.ship_world.IShipWorld;
import org.valkyrienskies.mod.common.ships.ShipData;
import org.valkyrienskies.mod.common.ships.entity_interaction.EntityDraggable;
import org.valkyrienskies.mod.common.ships.entity_interaction.EntityShipMountData;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.valkyrienskies.mod.common.ships.ship_world.IPhysObjectWorld;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.util.JOML;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * This used to be one giant overwrite, and has now been cleaned up to be a mess of various mixins.
 * <p>
 * This uses member variables to store things that would be local and can't be due to the fact that
 * we're not using an overwrite, however it shouldn't be an issue since rendering is single-threaded
 * anyway.
 *
 * @author DaPorkchop_
 */
@Mixin(EntityRenderer.class)
public abstract class MixinEntityRenderer {
    @Unique
    private ShipWaterRenderer shipWaterRenderer = new ShipWaterRenderer();

    @Shadow
    @Final
    public Minecraft mc;

    @Shadow
    public float thirdPersonDistancePrev;

    @Shadow
    public boolean cloudFog;

    @Unique
    private final Map<Entity, EntityRenderStateBackup> renderStateBackups = new IdentityHashMap<>();

    @Inject(
            method = "updateCameraAndRender",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/profiler/Profiler;endSection()V",
                    ordinal = 0,
                    shift = At.Shift.AFTER
            )
    )
    private void prepareShipEntityRenderStates(float partialTicks, long nanoTime, CallbackInfo callbackInfo) {
        this.restoreRenderStates();

        World world = this.mc.world;
        if (world == null) return;

        double renderPartialTicks = Math.clamp(partialTicks, 0D, 1D);
        for (PhysicsObject wrapper : ValkyrienUtils.getPhysosLoadedInWorld(world)) {
            wrapper.getShipTransformationManager().updateRenderTransform(renderPartialTicks);
        }

        IPhysObjectWorld physObjectWorld = ValkyrienUtils.getPhysObjWorld(world);
        if (physObjectWorld == null) return;
        List<Entity> renderPassengerCarriers = new ArrayList<>();

        // First compute every desired render state without mutating an entity. Some render paths inspect other entities,
        // so applying a temporary state during this loop would make the result depend on loaded-entity iteration order.
        for (Entity entity : world.getLoadedEntityList()) {
            IEntityShipDraggable draggable = entity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
            if (draggable == null) continue;

            Vector3dc previousPosition = new Vector3d(entity.lastTickPosX, entity.lastTickPosY, entity.lastTickPosZ);
            Vector3d renderPosition;
            ShipLocalEntityMovementData movementData = draggable.getShipLocalMovementData();
            IShipAnchoredMount anchoredMount = ImplCapabilityShipAnchoredMount.getAlignedMount(entity);
            if (movementData != null && anchoredMount != null
                    && !ImplCapabilityShipAnchoredMount.allowsCollisionsAndGravity(entity.getClass())
                    && (anchoredMount.isAnchoredToShip() || anchoredMount.tryAnchorMount(entity))) {
                // Keep late movement packets from applying world-space facing to a fixed seat during rendering.
                movementData.clear();
            }
            ShipTransform shipLocalRenderTransform = null;
            EntityShipMountData mountData = ValkyrienUtils.getMountedShipAndPos(entity);

            //skip anything thats riding another entity thats on le ship and not attached to it
            //think horses and other normal vehicles
            if (entity.isRiding() && !mountData.isMounted()) continue;

            if (mountData.isMounted()) {
                if (mountData.mountPos() == null) continue;

                // Mounted entities already have an exact ship-local position, so they do not use dragging velocity.
                renderPosition = new Vector3d(
                        mountData.mountPos().x,
                        mountData.mountPos().y,
                        mountData.mountPos().z
                );
                if (!entity.isRiding() && ImplCapabilityShipAnchoredMount.allowsCollisionsAndGravity(entity.getClass())
                        && movementData != null && movementData.isInitialized()
                        && mountData.mountedShip().getUuid().equals(movementData.getShipUuid())) {
                    renderPosition = movementData.getRelativePosition(renderPartialTicks);
                }
                mountData.mountedShip().getShipTransformationManager().getRenderTransform()
                        .transformPosition(renderPosition, TransformType.SUBSPACE_TO_GLOBAL);
            }
            else if (movementData != null && movementData.isActive()) {
                if (!movementData.isInitialized() || movementData.getShipUuid() == null) continue;

                PhysicsObject shipPhysicsObject = physObjectWorld.getPhysObjectFromUUID(movementData.getShipUuid());
                if (shipPhysicsObject == null) continue;

                shipLocalRenderTransform = shipPhysicsObject.getShipTransformationManager().getRenderTransform();
                renderPosition = movementData.getWorldPosition(shipLocalRenderTransform, renderPartialTicks);
            }
            else {
                ShipData carryingShip = EntityDraggable.getActiveShip(entity);
                if (carryingShip == null) continue;

                PhysicsObject shipPhysicsObject = physObjectWorld.getPhysObjectFromUUID(carryingShip.getUuid());
                if (shipPhysicsObject == null) {
                    draggable.setLastTouchedShip(null);
                    continue;
                }

                ShipTransform previousShipTransform = shipPhysicsObject.getPrevTickShipTransform();
                ShipTransform renderShipTransform = shipPhysicsObject.getShipTransformationManager().getRenderTransform();
                Vector3dc currentPosition = new Vector3d(entity.posX, entity.posY, entity.posZ);
                renderPosition = EntityDraggable.getShipAdjustedRenderPosition(
                        previousPosition,
                        currentPosition,
                        draggable.getAddedLinearVelocity(),
                        previousShipTransform,
                        renderShipTransform,
                        renderPartialTicks
                );
            }

            EntityRenderStateBackup renderStateBackup = new EntityRenderStateBackup(
                    entity, renderPosition, renderPartialTicks
            );
            if (movementData != null && shipLocalRenderTransform != null) {
                renderStateBackup.setShipLocalRotation(
                        movementData.getWorldYaw(shipLocalRenderTransform, renderPartialTicks),
                        movementData.getPitch(renderPartialTicks),
                        movementData.getWorldHeadYaw(shipLocalRenderTransform, renderPartialTicks)
                );
            }
            this.renderStateBackups.put(entity, renderStateBackup);

            if (!entity.getPassengers().isEmpty()) renderPassengerCarriers.add(entity);
        }

        for (EntityRenderStateBackup renderStateBackup : this.renderStateBackups.values()) {
            renderStateBackup.apply();
        }

        Set<Entity> positionedEntities = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Entity carrier : renderPassengerCarriers) {
            Entity ridingAncestor = carrier.getRidingEntity();
            boolean hasAdjustedAncestor = false;
            while (ridingAncestor != null) {
                if (this.renderStateBackups.containsKey(ridingAncestor)) {
                    hasAdjustedAncestor = true;
                    break;
                }
                ridingAncestor = ridingAncestor.getRidingEntity();
            }
            if (hasAdjustedAncestor || !positionedEntities.add(carrier)) continue;

            EntityRenderStateBackup carrierBackup = this.renderStateBackups.get(carrier);
            this.updateRenderPassengers(
                    carrier,
                    positionedEntities,
                    carrierBackup.getRenderYawAdjustment(),
                    renderPartialTicks
            );
        }
    }

    @Inject(method = "updateCameraAndRender", at = @At("RETURN"))
    private void restoreShipEntityRenderStates(float partialTicks, long nanoTime, CallbackInfo callbackInfo) {
        this.restoreRenderStates();
    }

    //was in RenderGlobal, but moved here for nothirium compat
    @WrapOperation(
            method = "renderWorldPass",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/RenderGlobal;renderBlockLayer(Lnet/minecraft/util/BlockRenderLayer;DILnet/minecraft/entity/Entity;)I"
            )
    )
    private int renderShipBlockLayer(
            RenderGlobal renderGlobal, BlockRenderLayer blockLayer, double partialTicks,
            int pass, Entity entity, Operation<Integer> original, @Local ICamera camera
    ) {
        RenderHelper.disableStandardItemLighting();

        IPhysObjectWorld physObjectWorld = ValkyrienUtils.getPhysObjWorld(this.mc.world);
        if (physObjectWorld == null) {
            throw new IllegalStateException("Could not get ship manager from world!");
        }
        ShipWaterRenderer.begin(this.shipWaterRenderer, physObjectWorld, camera, entity, partialTicks);
        for (PhysicsObject physicsObject : physObjectWorld.getAllLoadedPhysObj()) {
            GL11.glPushMatrix();
            if (physicsObject.getShipRenderer().shouldRender(camera)) {
                physicsObject.getShipRenderer().renderBlockLayer(blockLayer, partialTicks, pass, camera);
            }
            GL11.glPopMatrix();
        }

        GlStateManager.resetColor();
        ShipWaterRenderer.clipWorldFluids(this.shipWaterRenderer);
        int rendered = original.call(renderGlobal, blockLayer, partialTicks, pass, entity);
        ShipWaterRenderer.end(this.shipWaterRenderer);
        return rendered;
    }

    @WrapOperation(
            method = "updateFogColor",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/block/Block;getFogColor(Lnet/minecraft/world/World;Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/block/state/IBlockState;Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/Vec3d;F)Lnet/minecraft/util/math/Vec3d;")
    )
    private Vec3d getShipAwareFogColor(
            Block block, World world, BlockPos pos, IBlockState state, Entity entity,
            Vec3d color, float partialTicks, Operation<Vec3d> original,
            @Local(ordinal = 0) IBlockState cameraState
    ) {
        return original.call(cameraState.getBlock(), world, pos, cameraState, entity, color, partialTicks);
    }

    @Unique
    private void updateRenderPassengers(Entity carrier, Set<Entity> positionedEntities, float inheritedYawAdjustment, double partialTicks) {
        for (Entity passenger : carrier.getPassengers()) {
            if (!positionedEntities.add(passenger)) continue;

            EntityRenderStateBackup passengerBackup = this.renderStateBackups.get(passenger);
            boolean needsCarrierPosition = passengerBackup == null;
            if (needsCarrierPosition) {
                passengerBackup = new EntityRenderStateBackup(
                        passenger,
                        new Vector3d(passenger.posX, passenger.posY, passenger.posZ),
                        partialTicks
                );
                this.renderStateBackups.put(passenger, passengerBackup);
            }

            float passengerYawAdjustment;
            if (passengerBackup.hasShipLocalRotation()) {
                passengerYawAdjustment = passengerBackup.getRenderYawAdjustment();
            }
            else {
                passengerYawAdjustment = inheritedYawAdjustment;
                passengerBackup.applyYawAdjustment(passengerYawAdjustment);
            }

            if (needsCarrierPosition) {
                // Ordinary riders have no independent ship render state, so derive their exact frame position from the
                // already-adjusted carrier. Apply yaw first because horse offsets depend on the rider's body orientation.
                // Fixed mounts were precomputed above and must retain their rotated offset.
                EntityDraggable.updatePassengerPosition(carrier, passenger, false);
                passengerBackup.snapPositionToCurrent();
            }
            this.updateRenderPassengers(passenger, positionedEntities, passengerYawAdjustment, partialTicks);
        }
    }

    @Unique
    private void restoreRenderStates() {
        for (EntityRenderStateBackup renderStateBackup : this.renderStateBackups.values()) {
            renderStateBackup.restore();
        }
        this.renderStateBackups.clear();
    }

    @WrapOperation(method = "orientCamera", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/WorldClient;rayTraceBlocks(Lnet/minecraft/util/math/Vec3d;Lnet/minecraft/util/math/Vec3d;)Lnet/minecraft/util/math/RayTraceResult;"))
    @Nullable
    private RayTraceResult traceCameraPastCarrierShip(
            @NotNull WorldClient world, @NotNull Vec3d start, @NotNull Vec3d end,
            @NotNull Operation<RayTraceResult> original
    ) {
        Entity viewer = Minecraft.getMinecraft().getRenderViewEntity();
        if (viewer == null) return original.call(world, start, end);
        return RiftedValkyriumAPI.rayTraceBlocksIgnoringCarrierShip(world, viewer, start, end, false, false, false);
    }

    @Inject(method = "orientCamera", at = @At("HEAD"), cancellable = true)
    private void orientCamera(float partialTicks, CallbackInfo ci) {
        EntityShipMountData mountData = ValkyrienUtils.getMountedShipAndPos(mc.getRenderViewEntity());
        if (mountData.mountedShip() == null) {
            // Do nothing. We don't want to mess with camera code unless we have to.
            return;
        }
        else {
            // Take over the camera orientation entirely. Don't let anything else touch it.
            ci.cancel();
        }
        Entity entity = this.mc.getRenderViewEntity();

        Vector3d eyeVector = new Vector3d(0, entity.getEyeHeight(), 0);

        if (entity instanceof EntityLivingBase && ((EntityLivingBase) entity).isPlayerSleeping()) {
            eyeVector.y += .7D;
        }

        double d0 = entity.prevPosX + (entity.posX - entity.prevPosX) * partialTicks;
        double d1 = entity.prevPosY + (entity.posY - entity.prevPosY) * partialTicks;
        double d2 = entity.prevPosZ + (entity.posZ - entity.prevPosZ) * partialTicks;

        // Probably overkill, but this should 100% fix the crash in issue #78
        if (mountData.isMounted()) {
            final ShipTransform renderTransform = mountData.mountedShip().getShipTransformationManager().getRenderTransform();

            renderTransform.transformDirection(eyeVector, TransformType.SUBSPACE_TO_GLOBAL);

            Vector3d playerPosition = JOML.convert(mountData.mountPos());

            renderTransform.transformPosition(playerPosition, TransformType.SUBSPACE_TO_GLOBAL);

            d0 = playerPosition.x;
            d1 = playerPosition.y;
            d2 = playerPosition.z;
        }

        d0 += eyeVector.x;
        d1 += eyeVector.y;
        d2 += eyeVector.z;

        if (entity instanceof EntityLivingBase entityLivingBase && entityLivingBase.isPlayerSleeping()) {
            //            f = (float)((double)f + 1.0D);
            //            GlStateManager.translate(0.0F, 0.3F, 0.0F);

            if (!this.mc.gameSettings.debugCamEnable) {
                //VS code starts here
                if (mountData.isMounted()) {
                    Vector3d playerPosInLocal = JOML.convert(mountData.mountPos());

                    playerPosInLocal.sub(.5D, .6875, .5);
                    playerPosInLocal.round();

                    BlockPos bedPos = new BlockPos(playerPosInLocal.x, playerPosInLocal.y, playerPosInLocal.z);
                    IBlockState state = this.mc.world.getBlockState(bedPos);

                    Block block = state.getBlock();

                    float angleYaw = 0;

                    if (block != null && block.isBed(state, entity.world, bedPos, entity)) {
                        angleYaw = block.getBedDirection(state, entity.world, bedPos).getHorizontalIndex() * 90;
                        angleYaw += 180;
                    }

                    entity.rotationYaw = entity.prevRotationYaw = angleYaw;

                    entity.rotationPitch = entity.prevRotationPitch = 0;

                }
                else {
                    BlockPos blockpos = new BlockPos(entity);
                    IBlockState iblockstate = this.mc.world.getBlockState(blockpos);

                    ForgeHooksClient.orientBedCamera(this.mc.world, blockpos, iblockstate, entity);
                    GlStateManager.rotate(entity.prevRotationYaw + (entity.rotationYaw - entity.prevRotationYaw) * partialTicks + 180.0F, 0.0F, -1.0F, 0.0F);
                    GlStateManager.rotate(entity.prevRotationPitch + (entity.rotationPitch - entity.prevRotationPitch) * partialTicks, -1.0F, 0.0F, 0.0F);
                }

            }
        }
        else if (this.mc.gameSettings.thirdPersonView > 0) {
            double d3 = this.thirdPersonDistancePrev + (4.0F - this.thirdPersonDistancePrev) * partialTicks;

            IShipPilot shipPilot = this.mc.player.getCapability(VSCapabilityRegistry.VS_SHIP_PILOT, null);

            if (shipPilot.isPilotingShip()) {
                //TODO: Make this number scale with the Ship
                d3 = 15D;
            }

            if (this.mc.gameSettings.debugCamEnable) {
                GlStateManager.translate(0.0F, 0.0F, (float) (-d3));
            } else {
                float f1 = entity.rotationYaw;
                float f2 = entity.rotationPitch;

                if (this.mc.gameSettings.thirdPersonView == 2) {
                    f2 += 180.0F;
                }

                double d4 = -MathHelper.sin(f1 * 0.017453292F) * MathHelper.cos(f2 * 0.017453292F) * d3;
                double d5 = MathHelper.cos(f1 * 0.017453292F) * MathHelper.cos(f2 * 0.017453292F) * d3;
                double d6 = (-MathHelper.sin(f2 * 0.017453292F)) * d3;

                for (int i = 0; i < 8; ++i) {
                    float f3 = (i & 1) * 2 - 1;
                    float f4 = (i >> 1 & 1) * 2 - 1;
                    float f5 = (i >> 2 & 1) * 2 - 1;
                    f3 = f3 * 0.1F;
                    f4 = f4 * 0.1F;
                    f5 = f5 * 0.1F;

                    IShipPilot pilotNew = this.mc.player.getCapability(VSCapabilityRegistry.VS_SHIP_PILOT, null);
                    IShipWorld shipWorld = this.mc.world.getCapability(VSCapabilityRegistry.VS_SHIP_WORLD, null);

                    if (pilotNew != null && shipWorld != null) {
                        shipWorld.excludeShipFromRayTracer(pilotNew.getPilotedShip());
                    }

                    // RayTraceResult raytraceresult = EntityMoveInjectionMethods.rayTraceBlocksIgnoreShip(Minecraft.getMinecraft().world, new Vec3d(d0 + f3, d1 + f4, d2 + f5), new Vec3d(d0 - d4 + f3 + f5, d1 - d6 + f4, d2 - d5 + f5), false, false, false, pilot.getPilotedShip());
                    RayTraceResult raytraceresult = RiftedValkyriumAPI.rayTraceBlocksIgnoringCarrierShip(this.mc.world, entity,
                            new Vec3d(d0 + (double)f3, d1 + (double)f4, d2 + (double)f5),
                            new Vec3d(d0 - d4 + (double)f3 + (double)f5, d1 - d6 + (double)f4, d2 - d5 + (double)f5),
                            false, false, false);

                    if (pilotNew != null && shipWorld != null) {
                        shipWorld.unexcludeShipFromRayTracer(pilotNew.getPilotedShip());
                    }

                    if (raytraceresult != null) {
                        double d7 = raytraceresult.hitVec.distanceTo(new Vec3d(d0, d1, d2));

                        if (d7 < d3) d3 = d7;
                    }
                }

                if (this.mc.gameSettings.thirdPersonView == 2) {
                    GlStateManager.rotate(180.0F, 0.0F, 1.0F, 0.0F);
                }

                GlStateManager.rotate(entity.rotationPitch - f2, 1.0F, 0.0F, 0.0F);
                GlStateManager.rotate(entity.rotationYaw - f1, 0.0F, 1.0F, 0.0F);
                GlStateManager.translate(0.0F, 0.0F, (float) (-d3));
                GlStateManager.rotate(f1 - entity.rotationYaw, 0.0F, 1.0F, 0.0F);
                GlStateManager.rotate(f2 - entity.rotationPitch, 1.0F, 0.0F, 0.0F);
            }
        } else {
            GlStateManager.translate(0.0F, 0.0F, 0.05F);
        }

        if (!this.mc.gameSettings.debugCamEnable) {
            float yaw = entity.prevRotationYaw + (entity.rotationYaw - entity.prevRotationYaw) * partialTicks + 180.0F;
            float pitch = entity.prevRotationPitch + (entity.rotationPitch - entity.prevRotationPitch) * partialTicks;
            float roll = 0.0F;
            if (entity instanceof EntityAnimal entityanimal) {
                yaw = entityanimal.prevRotationYawHead + (entityanimal.rotationYawHead - entityanimal.prevRotationYawHead) * partialTicks + 180.0F;
            }
            IBlockState state = ActiveRenderInfo.getBlockStateAtEntityViewpoint(this.mc.world, entity, partialTicks);
            EntityRenderer thisEntityRenderer = (EntityRenderer)((Object) this);
            EntityViewRenderEvent.CameraSetup event = new EntityViewRenderEvent.CameraSetup(thisEntityRenderer, entity, state, partialTicks, yaw, pitch, roll);
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(event);
            GlStateManager.rotate(event.getRoll(), 0.0F, 0.0F, 1.0F);
            GlStateManager.rotate(event.getPitch(), 1.0F, 0.0F, 0.0F);
            GlStateManager.rotate(event.getYaw(), 0.0F, 1.0F, 0.0F);
        }

        if (mountData.isMounted()) {
            final ShipTransform renderTransform = mountData.mountedShip().getShipTransformationManager().getRenderTransform();

            Quaterniond orientationQuat = renderTransform.rotationQuaternion(TransformType.SUBSPACE_TO_GLOBAL);

            Vector3dc radians = orientationQuat.getEulerAnglesXYZ(new Vector3d());

            float moddedPitch = (float) Math.toDegrees(radians.x());
            float moddedYaw = (float) Math.toDegrees(radians.y());
            float moddedRoll = (float) Math.toDegrees(radians.z());

            GlStateManager.rotate(-moddedRoll, 0.0F, 0.0F, 1.0F);
            GlStateManager.rotate(-moddedYaw, 0.0F, 1.0F, 0.0F);
            GlStateManager.rotate(-moddedPitch, 1.0F, 0.0F, 0.0F);
        }


        GlStateManager.translate(-eyeVector.x, -eyeVector.y, -eyeVector.z);
        d0 = entity.prevPosX + (entity.posX - entity.prevPosX) * partialTicks + eyeVector.x;
        d1 = entity.prevPosY + (entity.posY - entity.prevPosY) * partialTicks + eyeVector.y;
        d2 = entity.prevPosZ + (entity.posZ - entity.prevPosZ) * partialTicks + eyeVector.z;
        this.cloudFog = this.mc.renderGlobal.hasCloudFog(d0, d1, d2, partialTicks);
    }

    @WrapOperation(
            method = "updateCameraAndRender",
            at = {
                    //for 0.7.14
                    @At(value = "INVOKE", target = "Lnet/minecraft/client/entity/EntityPlayerSP;turn(FF)V"),
                    //and newer clrm versions
                    @At(
                            value = "INVOKE", remap = false,
                            target = "Lcom/cleanroommc/client/input/InputHooks;onMouseTurn(Lnet/minecraft/client/entity/EntityPlayerSP;FF)V"
                    )
            }
    )
    private void rotateHeldShip(@NotNull EntityPlayerSP player, float yaw, float pitch, @NotNull Operation<Void> turn) {
        ItemStack stack = player.getActiveItemStack();
        if (this.mc.gameSettings.keyBindUseItem.isKeyDown() && stack.getItem() instanceof ItemPhysicsStick
                && stack.getSubCompound(ItemPhysicsStick.SELECTION_TAG) != null) {
            if (VSKeyHandler.physicsStickRoll.isKeyDown()) {
                EventsClient.stickRoll += yaw * 0.15f;
            }
            else {
                EventsClient.stickYaw += yaw * 0.15f;
                EventsClient.stickPitch += pitch * 0.15f;
            }
            return;
        }
        turn.call(player, yaw, pitch);
    }
}
