package org.valkyrienskies.mixin.network;

import com.google.common.collect.ImmutableList;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.entity.Entity;
import net.minecraft.entity.MoverType;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.play.client.CPacketPlayer;
import net.minecraft.network.play.client.CPacketVehicleMove;
import net.minecraft.network.play.server.SPacketPlayerPosLook;
import net.minecraft.util.Tuple;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.common.capability.VSCapabilityRegistry;
import org.valkyrienskies.mod.common.ValkyrienSkiesMod;
import org.valkyrienskies.mod.common.capability.entity_ship_draggable.IEntityShipDraggable;
import org.valkyrienskies.mod.common.config.VSConfig;
import org.valkyrienskies.mod.common.network.IHasPlayerMovementData;
import org.valkyrienskies.mod.common.network.PlayerMovementData;
import org.valkyrienskies.mod.common.network.MessageShipBedRespawn;
import org.valkyrienskies.mod.common.ships.ShipData;
import org.valkyrienskies.mod.common.ships.chunk_claims.ShipChunkAllocator;
import org.valkyrienskies.mod.common.ships.entity_interaction.EntityDraggable;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsStickController;
import org.valkyrienskies.mod.common.ships.ship_world.IPhysObjectWorld;
import org.valkyrienskies.mod.common.util.VSMath;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import valkyrienwarfare.api.TransformType;

import java.util.*;

@Mixin(value = NetHandlerPlayServer.class)
public abstract class MixinNetHandlerPlayServer {
    private boolean redirectingSetPlayerLocation = false;

    @Shadow
    public EntityPlayerMP player;
    @Shadow
    public double firstGoodX;
    @Shadow
    public double firstGoodY;
    @Shadow
    public double firstGoodZ;
    @Shadow
    public double lastGoodX;
    @Shadow
    public double lastGoodY;
    @Shadow
    public double lastGoodZ;

    @WrapOperation(
            method = "processConfirmTeleport",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/entity/player/EntityPlayerMP;setPositionAndRotation(DDDFF)V"
            )
    )
    private void confirmTeleportInMovingShipFrame(
            @NotNull EntityPlayerMP player, double x, double y, double z, float yaw, float pitch,
            @NotNull Operation<Void> original
    ) {
        Vec3d position = EntityDraggable.getPendingShipTeleportPosition(player);
        if (position != null) {
            x = position.x;
            y = position.y;
            z = position.z;
        }
        original.call(player, x, y, z, yaw, pitch);
        IEntityShipDraggable draggable = player.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (draggable != null && draggable.isPendingShipTeleport()) draggable.clearPendingShipPosition();
    }

    @WrapOperation(
            method = "processPlayer",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/network/NetHandlerPlayServer;setPlayerLocation(DDDFF)V"
            )
    )
    private void resendTeleportInMovingShipFrame(
            @NotNull NetHandlerPlayServer connection, double x, double y, double z, float yaw, float pitch,
            @NotNull Operation<Void> original
    ) {
        Vec3d position = EntityDraggable.getPendingShipTeleportPosition(this.player);
        IEntityShipDraggable draggable = this.player.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (position == null || draggable == null) {
            original.call(connection, x, y, z, yaw, pitch);
            return;
        }
        UUID shipId = draggable.getPendingShipId();
        Vector3dc localPosition = draggable.getPendingShipLocalPosition();
        IPhysObjectWorld manager = ValkyrienUtils.getPhysObjWorld(this.player.world);
        PhysicsObject ship = manager == null ? null : manager.getPhysObjectFromUUID(shipId);
        if (ship == null) {
            draggable.clearPendingShipPosition();
            original.call(connection, x, y, z, yaw, pitch);
            return;
        }
        ValkyrienSkiesMod.physWrapperNetwork.sendTo(
                new MessageShipBedRespawn(
                        this.player.dimension, shipId,
                        new Vector3d(position.x, position.y, position.z),
                        ship.getShipTransform()
                ),
                this.player
        );
        original.call(connection, position.x, position.y, position.z, yaw, pitch);
        draggable.setPendingShipPosition(shipId, localPosition, true);
    }

    /**
     * A ship can move the vehicle after vanilla records its last accepted position. Resolve from
     * the vehicle's actual position so that carrier movement is not applied again by validation.
     */
    @WrapOperation(
            method = "processVehicleMove",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/entity/Entity;move(Lnet/minecraft/entity/MoverType;DDD)V")
    )
    private void validateVehicleFromCurrentPosition(
            Entity vehicle, MoverType moverType, double x, double y, double z, Operation<Void> original,
            @Local(argsOnly = true) CPacketVehicleMove packet
    ) {
        if (EntityDraggable.getActiveShip(vehicle) != null) {
            x = packet.getX() - vehicle.posX;
            y = packet.getY() - vehicle.posY - 1.0E-6D;
            z = packet.getZ() - vehicle.posZ;
        }
        original.call(vehicle, moverType, x, y, z);
    }

    /**
     * Fixes things such that when mods try to teleport players into the ship space, VS will either
     * redirect the teleport or block it. Looking at you SimpleTeleporters mod >:/
     */
    @Inject(method = "setPlayerLocation(DDDFFLjava/util/Set;)V", at = @At("HEAD"), cancellable = true)
    public void onSetPlayerLocation(double x, double y, double z, float yaw, float pitch,
        Set<SPacketPlayerPosLook.EnumFlags> relativeSet, CallbackInfo callbackInfo) {
        IEntityShipDraggable draggable = this.player.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (draggable != null && draggable.isPendingShipTeleport()) draggable.clearPendingShipPosition();
        if (!redirectingSetPlayerLocation) {
            BlockPos pos = new BlockPos(x, y, z);
            // If the player is being teleported to ship space then we have to stop it.
            if (ShipChunkAllocator.isBlockInShipyard(pos)) {
                callbackInfo.cancel();
                redirectingSetPlayerLocation = true;
                World world = player.getEntityWorld();
                Optional<ShipData> ship = ValkyrienUtils.getShipManagingBlock(world, pos);
                if (ship.isPresent()) {
                    Vector3d tpPos = new Vector3d(x, y, z);
                    ship.get()
                        .getShipTransform()
                        .transformPosition(tpPos, TransformType.SUBSPACE_TO_GLOBAL);
                    // Now call this again with the transformed position.
                    // player.sendMessage(new TextComponentString("Transformed the player tp from <"
                    // + x + ":" + y + ":" + z + "> to" + tpPos));
                    NetHandlerPlayServer thisNetHandler = (NetHandlerPlayServer) ((Object) this);
                    thisNetHandler.setPlayerLocation(tpPos.x, tpPos.y, tpPos.z, yaw, pitch, relativeSet);

                    if (VSConfig.showAnnoyingDebugOutput) {
                        System.out.printf(
                            "Player was teleported to %.1f, %.1f, %.1f, redirected to %.1f, %.1f, %.1f\n",
                            x, y, z, tpPos.x, tpPos.y, tpPos.z
                        );
                    }

                }
                else {
                    if (VSConfig.showAnnoyingDebugOutput) {
                        System.out.printf(
                            "Player was teleported to %.1f, %.1f, %.1f, cancelling because no ship found\n",
                            x, y, z
                        );
                    }
                    player.sendMessage(new TextComponentString(
                        "Tried teleporting you to shipyard but there was no ship; teleportation canceled."));
                }
                redirectingSetPlayerLocation = false;
            }
        }
    }

    /**
     * @reason This mixin prevents the server from thinking a player is stuck in blocks; which fixes some player moved wrongly errors.
     */
    @Redirect(
            method = "processPlayer",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/WorldServer;getCollisionBoxes(Lnet/minecraft/entity/Entity;Lnet/minecraft/util/math/AxisAlignedBB;)Ljava/util/List;"
            ))
    private List<AxisAlignedBB> removeStuckInBlockMovementCheck(WorldServer worldServer, Entity entityIn, AxisAlignedBB aabb) {
        IEntityShipDraggable draggable = player.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (draggable == null) throw new RuntimeException("IEntityShipDraggable is not expected to be null!");

        if (draggable.getLastTouchedShip() != null) return ImmutableList.of();
        else return player.getServerWorld().getCollisionBoxes(player, player.getEntityBoundingBox().shrink(0.0625F));
    }

    /**
     * @reason This mixin forces the condition (d11 > 0.0625D) to always be false; which fixes some player moved wrongly errors.
     */
    @ModifyConstant(
            method = "processPlayer",
            constant = @Constant(
                    doubleValue = 0.0625D,
                    ordinal = 1
            ))
    private double allowMovementToBeVeryWrong(double originalConstant) {
        IEntityShipDraggable draggable = player.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (draggable == null) throw new RuntimeException("IEntityShipDraggable is not expected to be null!");

        if (draggable.getLastTouchedShip() != null) return 10;
        else return 0.0625;
    }

    /**
     * This mixin fixes "Player Moved Wrongly" errors.
     *
     * @param packetPlayer The packet the player sent us
     * @param info We can use this to cancel the invocation
     */
    @Inject(
            method = "processPlayer",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/network/play/client/CPacketPlayer;getX(D)D")
    )
    private void preProcessPlayer(CPacketPlayer packetPlayer, CallbackInfo info) {
        // Don't run any of this code on the network thread!
        if (this.player.getServerWorld().isCallingFromMinecraftThread()) {
            // Riding packets already carry the driver's current yaw and pitch. Replacing them
            // with getLook()-derived head angles feeds a delayed orientation back into mounts.
            // Vehicle movement and the normal passenger tick own mounted positions.
            if (this.player.isRiding()) return;

            // This fixes players dying of fall damage when changing dimensions
            if (this.player.isInvulnerableDimensionChange()) {
                return;
            }
            PlayerMovementData addedPlayerMovementData = IHasPlayerMovementData.class.cast(packetPlayer).getPlayerMovementData();
            World world = player.world;

            UUID lastTouchedShipId = addedPlayerMovementData.getLastTouchedShipId();
            int ticksSinceTouchedLastShip = addedPlayerMovementData.getTicksSinceTouchedLastShip();

            if (ticksSinceTouchedLastShip > 40) {
                // If the player hasn't touched the ship in over 40 ticks, then ignore its coordinates relative to that ship.
                IEntityShipDraggable entityShipDraggable = this.player.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
                if (entityShipDraggable != null) {
                    entityShipDraggable.setLastTouchedShip(null);
                    entityShipDraggable.setAddedLinearVelocity(new Vector3d());
                    entityShipDraggable.setAddedYawVelocity(0);
                    entityShipDraggable.setTicksPartOfGround(addedPlayerMovementData.getTicksPartOfGround());
                    entityShipDraggable.setTicksSinceTouchedShip(ticksSinceTouchedLastShip);
                }
                return;
            }

            int ticksPartOfGround = addedPlayerMovementData.getTicksPartOfGround();
            Vector3d playerPosInShip = new Vector3d(addedPlayerMovementData.getPlayerPosInShip());
            Vector3d playerLookInShip = new Vector3d(addedPlayerMovementData.getPlayerLookInShip());

            ShipData lastTouchedShip = null;
            if (lastTouchedShipId != null) {
                PhysicsObject shipObject = ValkyrienUtils.getServerShipManager(world).getPhysObjectFromUUID(lastTouchedShipId);
                if (shipObject == null || PhysicsStickController.isHolding(this.player, lastTouchedShipId)) {
                    IEntityShipDraggable draggable = this.player.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
                    if (draggable != null) EntityDraggable.clearUnloadedShipTracking(draggable, lastTouchedShipId);
                    return;
                }
                lastTouchedShip = shipObject.getShipData();

                // Transform relative movement only while its ship is loaded and ready to carry entities.
                if (shipObject.getTicksSinceShipTeleport() > PhysicsObject.TICKS_SINCE_TELEPORT_TO_START_DRAGGING) {
                    ShipTransform shipTransform = lastTouchedShip.getShipTransform();
                    shipTransform.transformPosition(playerPosInShip, TransformType.SUBSPACE_TO_GLOBAL);
                    shipTransform.transformDirection(playerLookInShip, TransformType.SUBSPACE_TO_GLOBAL);
                }
                else {
                    // Don't move the player relative to the ship until the TicksSinceShipTeleport timer expires.
                    playerPosInShip.set(player.posX, player.posY, player.posZ);
                }
            }

            // Get the player pitch/yaw from the look vector
            Tuple<Double, Double> pitchYawTuple = VSMath.getPitchYawFromVector(playerLookInShip);
            double playerPitchInGlobal = pitchYawTuple.getFirst();
            double playerYawInGlobal = pitchYawTuple.getSecond();

            if (lastTouchedShip != null) {
                packetPlayer.moving = true;
                packetPlayer.rotating = true;

                // Then update the packet values to match the ones above.
                packetPlayer.x = playerPosInShip.x();
                packetPlayer.y = playerPosInShip.y();
                packetPlayer.z = playerPosInShip.z();
                packetPlayer.yaw = (float) playerYawInGlobal;
                packetPlayer.pitch = (float) playerPitchInGlobal;

                // Set the player motion values to tell the NetHandlerPlayServer that the player is allowed to move this fast.
                this.player.motionX = packetPlayer.x - this.firstGoodX;
                this.player.motionY = packetPlayer.y - this.firstGoodY;
                this.player.motionZ = packetPlayer.z - this.firstGoodZ;
            }

            // Update the player draggable
            IEntityShipDraggable entityShipDraggable = this.player.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
            if (entityShipDraggable != null) {
                entityShipDraggable.setLastTouchedShip(lastTouchedShip);
                entityShipDraggable.setAddedLinearVelocity(new Vector3d());
                entityShipDraggable.setAddedYawVelocity(0);
                entityShipDraggable.setTicksPartOfGround(ticksPartOfGround);
                entityShipDraggable.setTicksSinceTouchedShip(ticksSinceTouchedLastShip);
            }
        }
    }
}
