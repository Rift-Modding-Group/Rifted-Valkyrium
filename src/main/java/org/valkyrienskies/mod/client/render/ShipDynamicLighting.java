package org.valkyrienskies.mod.client.render;

import net.minecraft.block.state.IBlockState;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import org.jetbrains.annotations.NotNull;
import org.joml.Vector3d;
import org.valkyrienskies.mod.common.ships.chunk_claims.ShipChunkAllocator;
import org.valkyrienskies.mod.common.ships.fluids.ShipWaterVolume;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.valkyrienskies.mod.common.ships.ship_world.IPhysObjectWorld;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.ships.ship_world.ShipLighting;
import org.valkyrienskies.mod.common.ships.ship_world.WorldClientShipManager;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import valkyrienwarfare.api.TransformType;
import valkyrienwarfare.api.event.ShipCollectLightsEvent.Light;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Helps out in lights coming from ships spreading to the world, clientside
 */
public class ShipDynamicLighting {
    public static int MAX_SHADER_LIGHTS = 32;
    private final Map<Chunk, List<Light>> sources = new HashMap<>();
    private final Set<Long> dirtyChunks = new HashSet<>();
    public volatile List<Light> lights = List.of();

    @NotNull
    public static List<Light> collect(
            @NotNull ShipDynamicLighting lighting, @NotNull World world,
            @NotNull Iterable<Chunk> chunks, @NotNull ShipTransform transform
    ) {
        List<Light> lights = new ArrayList<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (Chunk chunk : chunks) {
            if (chunk == null || chunk.isEmpty()) continue;
            List<Light> local = lighting.sources.get(chunk);
            boolean dirty = lighting.dirtyChunks.remove(ChunkPos.asLong(chunk.x, chunk.z));
            if (local == null || dirty) {
                local = new ArrayList<>();
                for (ExtendedBlockStorage section : chunk.getBlockStorageArray()) {
                    if (section == null || section.isEmpty()) continue;
                    for (int y = 0; y < 16; y++) {
                        for (int z = 0; z < 16; z++) {
                            for (int x = 0; x < 16; x++) {
                                IBlockState state = section.get(x, y, z);
                                pos.setPos((chunk.x << 4) + x, section.getYLocation() + y, (chunk.z << 4) + z);
                                int level = Math.clamp(state.getLightValue(world, pos), 0, 15);
                                if (level > 0) local.add(new Light(pos.getX() + .5D, pos.getY() + .5D, pos.getZ() + .5D, level));
                            }
                        }
                    }
                }
                lighting.sources.put(chunk, List.copyOf(local));
            }
            for (Light light : local) {
                Vector3d global = transform.getSubspaceToGlobal().transformPosition(new Vector3d(light.x(), light.y(), light.z()));
                lights.add(new Light(global.x, global.y, global.z, light.level()));
            }
        }
        return lights;
    }

    public static void invalidate(@NotNull World world, @NotNull BlockPos pos) {
        if (world.isRemote && ShipChunkAllocator.isBlockInShipyard(pos)
                && ValkyrienUtils.getPhysObjWorld(world) instanceof WorldClientShipManager manager) {
            manager.dynamicLighting.dirtyChunks.add(ChunkPos.asLong(pos.getX() >> 4, pos.getZ() >> 4));
        }
    }

    public static void update(@NotNull ShipDynamicLighting lighting, @NotNull World world, @NotNull List<Light> lights) {
        if (world.isRemote) lighting.lights = List.copyOf(lights);
    }

    public static void retainChunks(@NotNull ShipDynamicLighting lighting, @NotNull Set<Chunk> chunks) {
        lighting.sources.keySet().retainAll(chunks);
        lighting.dirtyChunks.clear();
    }

    /**
     * Returns -1 to leave lighting to the world when ship lighting is unavailable.
     * */
    public static int getWorldCombinedLight(@NotNull World world, @NotNull BlockPos pos, int minimumBlockLight) {
        WorldClientShipManager pass = WorldClientShipManager.getParticlePass(world);
        IPhysObjectWorld ships = pass;
        if (ships == null) {
            if (!ValkyrienUtils.notInFakeWorldBlacklist(world)) return -1;
            ships = ValkyrienUtils.getPhysObjWorld(world);
            if (ships == null) return -1;
        }

        int terrain = pass == null ? ShipLighting.getWorldLight(world, pos, 0) : pass.getParticleLight(pos);
        int sky = terrain >> 20 & 15;
        int block = Math.max(terrain >> 4 & 15, minimumBlockLight);
        int x = pos.getX(), y = pos.getY(), z = pos.getZ();
        boolean shipyard = ShipChunkAllocator.isBlockInShipyard(pos);
        if (shipyard) {
            PhysicsObject localShip = ValkyrienUtils.getPhysoManagingBlock(world, pos).orElse(null);
            if (localShip != null) {
                int ambient = ShipLighting.getWorldLight(world, localShip, new Vector3d(x + .5, y + .5, z + .5));
                // Ship meshes retain local sky. The draw-time lightmap applies world ambient.
                return sky << 20 | Math.max(block, ambient >> 4 & 15) << 4;
            }
        }

        int skyLimit = 15;
        BlockPos.MutableBlockPos sample = null;
        List<PhysicsObject> loaded = ships.getAllLoadedThreadSafe();
        for (PhysicsObject ship : loaded) {
            if (!ship.getShipBB().intersects(x - 2, y - 2, z - 2, x + 2, y + 2, z + 2)) continue;
            ShipTransform transform = ship.getShipTransformationManager().getRenderTransform();
            Vector3d local = new Vector3d(x + .5, y + .5, z + .5);
            transform.transformPosition(local, TransformType.GLOBAL_TO_SUBSPACE);
            // The world center already supplied terrain light. Masked cells also sample the hull corners.
            if (sky < 15) {
                ShipWaterVolume.Snapshot volume = ship.getWaterVolume().getSnapshot();
                if (volume.isMasked(local.x, local.y, local.z)) {
                    sky = Math.max(sky, ShipLighting.getWorldSkyLight(world, transform, volume));
                }
            }

            int minX = (int) Math.floor(local.x);
            int minY = (int) Math.floor(local.y);
            int minZ = (int) Math.floor(local.z);
            if (sample == null) sample = new BlockPos.MutableBlockPos();
            int shipSky = 0;
            for (int corner = 0; corner < 8; corner++) {
                sample.setPos(minX + (corner >> 2), minY + (corner >> 1 & 1), minZ + (corner & 1));
                if (world.getBlockState(sample).isFullBlock()) continue;
                int light = pass == null ? ShipLighting.getWorldLight(world, sample, 0) : pass.getParticleLight(sample);
                block = Math.max(block, light >> 4 & 15);
                shipSky = Math.max(shipSky, light >> 20 & 15);
                if (shipSky == 15 && block >= 15) break;
            }
            skyLimit = Math.min(skyLimit, shipSky);
        }

        int packed = sky * skyLimit / 15 << 20 | block << 4;
        if (world.isRemote && !shipyard && ships instanceof WorldClientShipManager client) {
            return getCombinedLight(client.dynamicLighting, x + .5, y + .5, z + .5, packed);
        }
        return packed;
    }

    public static int getCombinedLight(@NotNull World world, @NotNull BlockPos pos, int packedLight) {
        if (!world.isRemote || ShipChunkAllocator.isBlockInShipyard(pos)) return packedLight;
        if (ValkyrienUtils.getPhysObjWorld(world) instanceof WorldClientShipManager manager) {
            return getCombinedLight(manager.dynamicLighting, pos.getX() + .5D, pos.getY() + .5D, pos.getZ() + .5D, packedLight);
        }
        return packedLight;
    }

    public static int getCombinedLight(@NotNull ShipDynamicLighting lighting, double x, double y, double z, int packedLight) {
        int block = packedLight & 65535;
        for (Light light : lighting.lights) {
            double dx = x - light.x();
            double dy = y - light.y();
            double dz = z - light.z();
            double distanceSquared = dx * dx + dy * dy + dz * dz;
            if (distanceSquared >= light.level() * light.level()) continue;
            block = Math.max(block, (int) ((light.level() - Math.sqrt(distanceSquared)) * 16D));
        }
        return packedLight & 0xFFFF0000 | block;
    }
}
