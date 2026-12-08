package org.valkyrienskies.mod.common.compat;

import net.geforcemods.securitycraft.blockentities.SecurityCameraBlockEntity;
import net.geforcemods.securitycraft.entity.camera.SecurityCamera;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import org.jetbrains.annotations.NotNull;
import org.joml.Vector3d;
import org.valkyrienskies.mod.common.capability.VSCapabilityRegistry;
import org.valkyrienskies.mod.common.capability.anchored_mount.IShipAnchoredMount;
import org.valkyrienskies.mod.common.ships.ShipData;
import org.valkyrienskies.mod.common.ships.ShipEntityAttachment;
import org.valkyrienskies.mod.common.ships.chunk_claims.ShipChunkAllocator;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.valkyrienskies.mod.common.ships.ship_world.IPhysObjectWorld;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.ships.ship_world.WorldServerShipManager;
import org.valkyrienskies.mod.common.util.TransformedAABB;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import valkyrienwarfare.api.ShipEntityDeathBehavior;
import valkyrienwarfare.api.TransformType;
import valkyrienwarfare.api.event.ShipBlockRelocationEvent;
import valkyrienwarfare.api.event.ShipUnloadEvent;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

public class SecurityCraftCompat {
    @NotNull
    public static BlockPos getCameraBlockPos(@NotNull Entity camera, @NotNull BlockPos fallback) {
        IShipAnchoredMount anchor = camera.getCapability(VSCapabilityRegistry.VS_SHIP_ANCHORED_MOUNT, null);
        if (anchor != null && anchor.isAnchoredToShip()) return anchor.getLocalAnchorBlock();
        return fallback;
    }

    /**
     * Loads a distant ship before mounting one of its cameras, while keeping ships unloaded by absent carriers unavailable.
     */
    public static boolean ensureShipCameraAvailable(@NotNull World world, @NotNull BlockPos pos) {
        if (!ShipChunkAllocator.isBlockInShipyard(pos)) return true;
        if (!(world instanceof WorldServer serverWorld)) return false;

        IPhysObjectWorld physObjectWorld = ValkyrienUtils.getPhysObjWorld(serverWorld);
        if (!(physObjectWorld instanceof WorldServerShipManager shipManager)) return false;

        ShipData shipData = ValkyrienUtils.getShipManagingBlock(serverWorld, pos).orElse(null);
        if (shipData == null) return false;

        ShipEntityAttachment attachment = shipData.entityAttachment;
        if (attachment != null && attachment.entityDeathBehavior() == ShipEntityDeathBehavior.UNLOAD) {
            Entity carrier = serverWorld.getEntityFromUuid(attachment.entityUuid());
            if (carrier == null && !shipData.entityCarrierDead) {
                Vector3d attachmentPos = new Vector3d(shipData.getEntityAttachmentPoint());
                shipData.getShipTransform().transformPosition(attachmentPos, TransformType.SUBSPACE_TO_GLOBAL);
                BlockPos carrierPos = new BlockPos(attachmentPos.x, attachmentPos.y, attachmentPos.z);
                if (!serverWorld.isBlockLoaded(carrierPos)) serverWorld.getChunk(carrierPos);
                carrier = serverWorld.getEntityFromUuid(attachment.entityUuid());
                if (carrier == null) {
                    BlockPos shipPos = new BlockPos(shipData.getShipTransform().getShipPositionVec3d());
                    if ((shipPos.getX() >> 4) != (carrierPos.getX() >> 4) || (shipPos.getZ() >> 4) != (carrierPos.getZ() >> 4)) {
                        if (!serverWorld.isBlockLoaded(shipPos)) serverWorld.getChunk(shipPos);
                        carrier = serverWorld.getEntityFromUuid(attachment.entityUuid());
                    }
                }
            }
            if (carrier == null || !carrier.isEntityAlive()) return false;
            shipData.entityCarrierDead = false;
        }

        if (shipManager.getPhysObjectFromUUID(shipData.getUuid()) != null) return true;

        if (attachment != null) {
            Entity carrier = serverWorld.getEntityFromUuid(attachment.entityUuid());
            if (carrier != null && !carrier.isDead) {
                ShipTransform transform = attachment.createTransform(
                        carrier, shipData.getEntityAttachmentPoint(), shipData.getShipTransform().getCenterCoord()
                );
                shipData.setShipTransform(transform);
                shipData.setPrevTickShipTransform(transform);
                if (shipData.blockPositions != null) {
                    AxisAlignedBB localBounds = shipData.blockPositions.makeAABB();
                    if (localBounds != null) {
                        shipData.setShipBB(new TransformedAABB(localBounds.expand(1D, 1D, 1D), transform,
                                TransformType.SUBSPACE_TO_GLOBAL).getEnclosedAABB());
                    }
                }
            }
        }

        shipManager.loadShipImmediately(shipData);
        return true;
    }

    /**
     * Dismounts viewers when an anchored ship camera's ship is no longer loaded on the server.
     */
    public static boolean stopCameraIfShipUnloaded(@NotNull Entity camera) {
        if (camera.world.isRemote || !(camera instanceof SecurityCamera securityCamera)) return false;
        IShipAnchoredMount anchor = camera.getCapability(VSCapabilityRegistry.VS_SHIP_ANCHORED_MOUNT, null);
        if (anchor == null || !anchor.isAnchoredToShip()) return false;
        if (ValkyrienUtils.getPhysoManagingBlock(camera.world, anchor.getLocalAnchorBlock()).isPresent()) return false;

        if (camera.world instanceof WorldServer serverWorld) {
            stopCameraViewers(serverWorld, securityCamera);
        }
        else if (!securityCamera.isDead) {
            securityCamera.setDead();
        }
        return true;
    }

    /**
     * Dismounts all players viewing cameras anchored to a ship before its chunks unload.
     */
    @SubscribeEvent
    public static void stopViewingCamerasOnShip(@NotNull ShipUnloadEvent event) {
        if (!(event.getWorld() instanceof WorldServer serverWorld)) return;
        if (!(event.getShip() instanceof PhysicsObject ship)) return;
        for (Entity entity : new ArrayList<>(serverWorld.loadedEntityList)) {
            if (entity.isDead || !(entity instanceof SecurityCamera securityCamera)) continue;
            IShipAnchoredMount anchor = entity.getCapability(VSCapabilityRegistry.VS_SHIP_ANCHORED_MOUNT, null);
            if (anchor == null || !anchor.isAnchoredToShip()) continue;
            if (!ship.getChunkClaim().containsBlock(anchor.getLocalAnchorBlock())) continue;
            stopCameraViewers(serverWorld, securityCamera);
        }
    }

    private static void stopCameraViewers(@NotNull WorldServer serverWorld, @NotNull SecurityCamera securityCamera) {
        for (EntityPlayer player : new ArrayList<>(serverWorld.playerEntities)) {
            if (player instanceof EntityPlayerMP serverPlayer && serverPlayer.getSpectatingEntity() == securityCamera) {
                securityCamera.stopViewing(serverPlayer);
            }
        }
        if (!securityCamera.isDead) securityCamera.setDead();
    }

    @SubscribeEvent
    public static void onBlockRelocation(@NotNull ShipBlockRelocationEvent.PreCopied event) {
        World world = event.getWorld();
        if (world.isRemote) return;
        MinecraftServer server = world.getMinecraftServer();
        if (server == null) return;

        Map<BlockPos, BlockPos> cameras = new HashMap<>();
        for (BlockPos source : event.getSourceBlocks()) {
            if (world.getTileEntity(source) instanceof SecurityCameraBlockEntity) {
                cameras.put(source, source.add(event.getOffset()));
            }
        }
        if (cameras.isEmpty()) return;

        event.afterRelocation(() -> {
            SecurityCraftCameraMonitorRelocations relocations = SecurityCraftCameraMonitorRelocations.get(world);
            if (relocations == null) return;
            relocations.record(world.provider.getDimension(), cameras);
            for (EntityPlayerMP player : server.getPlayerList().getPlayers()) {
                boolean changed = false;
                for (int slot = 0; slot < player.inventory.getSizeInventory(); slot++) {
                    ItemStack stack = player.inventory.getStackInSlot(slot);
                    changed |= relocations.updateMonitor(stack);
                }
                if (changed) player.inventoryContainer.detectAndSendChanges();
            }
        });
    }
}
