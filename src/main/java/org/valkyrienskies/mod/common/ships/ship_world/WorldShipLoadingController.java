package org.valkyrienskies.mod.common.ships.ship_world;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.server.management.PlayerChunkMapEntry;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.MinecraftForge;
import org.jetbrains.annotations.NotNull;
import org.valkyrienskies.mod.common.ValkyrienSkiesMod;
import org.valkyrienskies.mod.common.config.VSConfig;
import org.valkyrienskies.mod.common.network.ShipIndexDataMessage;
import org.valkyrienskies.mod.common.ships.QueryableShipData;
import org.valkyrienskies.mod.common.ships.ShipData;
import org.valkyrienskies.mod.common.ships.ShipEntityAttachment;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.valkyrienskies.mod.common.util.TransformedAABB;
import valkyrienwarfare.api.TransformType;
import valkyrienwarfare.api.ShipEntityDeathBehavior;
import valkyrienwarfare.api.event.ShipChunkSentEvent;

import java.util.*;

/**
 * This class is responsible determining which ships will be loaded/unloaded.
 *
 * It also keeps track of which players are watching a ship, and sending update packets to players.
 */
public class WorldShipLoadingController {

    private final WorldServerShipManager shipManager;
    private Map<ShipData, Set<EntityPlayerMP>> shipToWatchingPlayers;

    WorldShipLoadingController(WorldServerShipManager shipManager) {
        this.shipManager = shipManager;
        this.shipToWatchingPlayers = new HashMap<>();
    }

    /**
     * Tells the WorldServerShipManager which ships to load/unload/load in background.
     */
    void determineLoadAndUnload() {
        for (ShipData data : QueryableShipData.get(shipManager.getWorld())) {
            ShipTransform transform = data.getShipTransform();
            ShipEntityAttachment attachment = data.entityAttachment;
            if (attachment != null && attachment.entityDeathBehavior() == ShipEntityDeathBehavior.UNLOAD) {
                Entity carrier = this.shipManager.getWorld().getEntityFromUuid(attachment.entityUuid());
                if (carrier == null || !carrier.isEntityAlive()) {
                    if (this.shipManager.getPhysObjectFromUUID(data.getUuid()) != null) {
                        this.shipManager.queueShipUnload(data.getUuid());
                    }
                    continue;
                }
                data.entityCarrierDead = false;
            }
            if (data.entityCarrierDead && attachment != null && attachment.entityDeathBehavior() != ShipEntityDeathBehavior.DETACH) {
                if (this.shipManager.getPhysObjectFromUUID(data.getUuid()) == null) {
                    this.shipManager.queueShipLoad(data.getUuid());
                }
                continue;
            }
            if (attachment != null) {
                Entity carrier = this.shipManager.getWorld().getEntityFromUuid(attachment.entityUuid());
                if (carrier != null && !carrier.isDead) {
                    transform = attachment.createTransform(carrier, data.getEntityAttachmentPoint(), transform.getCenterCoord());
                    if (this.shipManager.getPhysObjectFromUUID(data.getUuid()) == null) {
                        data.setShipTransform(transform);
                        data.setPrevTickShipTransform(transform);
                        if (data.blockPositions != null) {
                            AxisAlignedBB localBounds = data.blockPositions.makeAABB();
                            if (localBounds != null) {
                                data.setShipBB(new TransformedAABB(localBounds.expand(1, 1, 1), transform,
                                        TransformType.SUBSPACE_TO_GLOBAL).getEnclosedAABB());
                            }
                        }
                    }
                }
            }
            Vec3d shipPos = transform.getShipPositionVec3d();
            if (shipManager.getPhysObjectFromUUID(data.getUuid()) == null) {
                if (existsPlayerWithinDistanceXZ(shipManager.getWorld(), shipPos, VSConfig.SHIP_LOADING_SETTINGS.loadDistance)) {
                    shipManager.queueShipLoad(data.getUuid());
                } else {
                    if (VSConfig.SHIP_LOADING_SETTINGS.permanentlyLoaded ||
                        existsPlayerWithinDistanceXZ(shipManager.getWorld(), shipPos, VSConfig.SHIP_LOADING_SETTINGS.loadBackgroundDistance)) {
                        shipManager.queueShipLoadBackground(data.getUuid());
                    }
                }
            } else {
                if (!VSConfig.SHIP_LOADING_SETTINGS.permanentlyLoaded &&
                    !existsPlayerWithinDistanceXZ(shipManager.getWorld(), shipPos, VSConfig.SHIP_LOADING_SETTINGS.unloadDistance)) {
                    shipManager.queueShipUnload(data.getUuid());
                }
            }
        }
    }

    /**
     * Send ship updates to clients.
     */
    public void sendUpdatesToPlayers(@NotNull Collection<Chunk> relitSourceChunks) {
        // First get an updated watching players map
        Map<ShipData, Set<EntityPlayerMP>> newWatching = updateWatchingPlayers();
        // Then send updates to players based on the old watching map and new watching map
        sendUpdatesPackets(shipToWatchingPlayers, newWatching);

        // Deliver the replacement hull and its load instruction before clearing terrain on clients.
        for (Chunk sourceChunk : relitSourceChunks) {
            PlayerChunkMapEntry entry = this.shipManager.getWorld().getPlayerChunkMap().getEntry(sourceChunk.x, sourceChunk.z);
            if (entry == null || !entry.isSentToPlayers()) continue;
            entry.update();
            ShipLighting.sendChunkLighting(sourceChunk, entry::sendPacket);
        }

        // Then update the watching map
        shipToWatchingPlayers = newWatching;
        // Then update the watching player map of the ship chunks
        for (PhysicsObject ship : shipManager.getAllLoadedPhysObj()) {
            ship.getWatchingPlayers().clear();
            ship.getWatchingPlayers().addAll(shipToWatchingPlayers.get(ship.getShipData()));
        }
    }

    /**
     * Determine which ships are watched by which players.
     */
    private Map<ShipData, Set<EntityPlayerMP>> updateWatchingPlayers() {
        Map<ShipData, Set<EntityPlayerMP>> newWatching = new HashMap<>();
        // Copy the old watching to the new, making sure not to copy data from ships that got unloaded.
        for (PhysicsObject ship : shipManager.getAllLoadedPhysObj()) {
            ShipData shipData = ship.getShipData();
            if (shipToWatchingPlayers.containsKey(shipData)) {
                Set<EntityPlayerMP> oldWatchingPlayers = shipToWatchingPlayers.get(shipData);
                Set<EntityPlayerMP> newWatchingPlayers = new HashSet<>();
                // Do this to prevent players who left the game from propagating to future watching maps.
                for (EntityPlayer player : shipManager.getWorld().playerEntities) {
                    if (oldWatchingPlayers.contains(player)) {
                        newWatchingPlayers.add((EntityPlayerMP) player);
                    }
                }
                newWatching.put(shipData, newWatchingPlayers);
            } else {
                newWatching.put(shipData, new HashSet<>());
            }
        }

        // Remove players that aren't watching anymore, and add new watching players
        for (PhysicsObject ship : shipManager.getAllLoadedPhysObj()) {
            Vec3d shipPos = ship.getShipTransform().getShipPositionVec3d();
            // Remove players further than the unwatch distance
            newWatching.get(ship.getShipData()).removeIf(watcher -> !isPlayerWithinDistanceXZ(watcher, shipPos, VSConfig.SHIP_LOADING_SETTINGS.unwatchDistance));

            // Add players closer than the watch distance
            for (EntityPlayer player : shipManager.getWorld().playerEntities) {
                if (isPlayerWithinDistanceXZ(player, shipPos, VSConfig.SHIP_LOADING_SETTINGS.watchDistance)) {
                    newWatching.get(ship.getShipData()).add((EntityPlayerMP) player);
                }
            }
        }

        return newWatching;
    }

    /**
     * Send load/unload/update packets accordingly.
     */
    private void sendUpdatesPackets(Map<ShipData, Set<EntityPlayerMP>> oldWatching, Map<ShipData, Set<EntityPlayerMP>> newWatching) {
        // First send the update packets
        // Create a map for every player to the ship data updates it will receive
        Map<EntityPlayerMP, List<ShipData>> updatesMap = new HashMap<>();
        shipManager.getWorld().playerEntities.forEach((player) -> updatesMap.put((EntityPlayerMP) player, new ArrayList<>()));

        for (PhysicsObject ship : shipManager.getAllLoadedPhysObj()) {
            ShipData shipData = ship.getShipData();
            Set<EntityPlayerMP> currentWatchers = newWatching.get(shipData);
            currentWatchers.forEach((player) -> updatesMap.get(player).add(shipData));
        }

        Map<EntityPlayerMP, ShipIndexDataMessage> playerPacketMap = new HashMap<>();
        Map<EntityPlayerMP, List<PhysicsObject>> playerShipLoads = new HashMap<>();

        // Then send those updates
        updatesMap.forEach((player, updates) -> {
            ShipIndexDataMessage indexDataMessage = new ShipIndexDataMessage();
            indexDataMessage.setDimensionID(shipManager.getWorld().provider.getDimension());
            if (!updates.isEmpty()) {
                indexDataMessage.addData(updates);
            }
            playerPacketMap.put(player, indexDataMessage);
        });

        // Only new watchers need the ship chunks and a load instruction.
        for (PhysicsObject ship : shipManager.getAllLoadedPhysObj()) {
            ShipData shipData = ship.getShipData();
            Set<EntityPlayerMP> newWatchers = new HashSet<>(newWatching.get(shipData));
            if (oldWatching.containsKey(shipData)) {
                newWatchers.removeAll(oldWatching.get(shipData));
            }
            for (EntityPlayerMP player : newWatchers) {
                playerShipLoads.computeIfAbsent(player, ignored -> new ArrayList<>()).add(ship);
            }
        }

        // Then add ship unloads to the packets
        for (ShipData shipData : oldWatching.keySet()) {
            Set<EntityPlayerMP> removedWatchers = new HashSet<>(oldWatching.get(shipData));
            if (newWatching.containsKey(shipData)) {
                removedWatchers.removeAll(newWatching.get(shipData));
            }
            for (EntityPlayerMP player : removedWatchers) {
                // Handles the case of players who left the world/dimension. Basically just prevents crashes with
                // BetterPortals.
                if (!playerPacketMap.containsKey(player)) {
                    playerPacketMap.put(player, new ShipIndexDataMessage());
                    playerPacketMap.get(player).setDimensionID(this.shipManager.getWorld().provider.getDimension());
                }
                playerPacketMap.get(player).addUnloadUUID(shipData.getUuid());
            }
        }

        // Register claims before sending the distant shipyard chunks.
        playerPacketMap.forEach((player, packet) -> {
            if (!player.hasDisconnected()) {
                ValkyrienSkiesMod.physWrapperNetwork.sendTo(packet, player);
            }
        });

        // Activate new ships once all their chunks are populated.
        playerShipLoads.forEach((player, ships) -> {
            if (player.hasDisconnected()) return;
            ShipIndexDataMessage loads = new ShipIndexDataMessage();
            loads.setDimensionID(this.shipManager.getWorld().provider.getDimension());
            for (PhysicsObject ship : ships) {
                for (Chunk chunk : ship.getClaimedChunkCache()) {
                    ShipLighting.sendChunkLighting(chunk, player.connection::sendPacket);
                    MinecraftForge.EVENT_BUS.post(new ShipChunkSentEvent(chunk, player));
                    this.shipManager.getWorld().getEntityTracker().sendLeashedEntitiesInChunk(player, chunk);
                }
                loads.addLoadUUID(ship.getUuid());
            }
            ValkyrienSkiesMod.physWrapperNetwork.sendTo(loads, player);
        });
    }

    /**
     * Returns true if the player or their active spectating viewpoint is within distance of pos in XZ.
     */
    public static boolean isPlayerWithinDistanceXZ(@NotNull EntityPlayer player, @NotNull Vec3d pos, double distance) {
        double maxDistanceSq = distance * distance;
        double xDif = player.posX - pos.x;
        double zDif = player.posZ - pos.z;
        if ((xDif * xDif + zDif * zDif) < maxDistanceSq) return true;
        if (player instanceof EntityPlayerMP serverPlayer) {
            Entity viewpoint = serverPlayer.getSpectatingEntity();
            if (viewpoint != serverPlayer && !viewpoint.isDead && viewpoint.world == serverPlayer.world) {
                double viewXDif = viewpoint.posX - pos.x;
                double viewZDif = viewpoint.posZ - pos.z;
                return (viewXDif * viewXDif + viewZDif * viewZDif) < maxDistanceSq;
            }
        }
        return false;
    }

    /**
     * Returns true if there exists a player within world that is within distance of pos, only using XZ coordinates.
     */
    private static boolean existsPlayerWithinDistanceXZ(World world, Vec3d pos, double distance) {
        for (EntityPlayer player : world.playerEntities) {
            if (isPlayerWithinDistanceXZ(player, pos, distance)) {
                return true;
            }
        }
        return false;
    }

}
