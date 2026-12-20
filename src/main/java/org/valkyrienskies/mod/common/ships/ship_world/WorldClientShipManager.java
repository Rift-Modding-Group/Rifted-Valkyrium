package org.valkyrienskies.mod.common.ships.ship_world;

import com.google.common.collect.ImmutableList;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import org.valkyrienskies.mod.client.particle.ShipParticleAnchor;
import org.valkyrienskies.mod.common.ValkyrienSkiesMod;
import org.valkyrienskies.mod.client.render.ShipDynamicLighting;
import org.valkyrienskies.mod.common.config.VSConfig;
import org.valkyrienskies.mod.common.ships.QueryableShipData;
import org.valkyrienskies.mod.common.ships.ShipData;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import org.valkyrienskies.mod.common.util.multithreaded.CalledFromWrongThreadException;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.*;

public class WorldClientShipManager implements IPhysObjectWorld {
    private static final ScopedValue<WorldClientShipManager> PARTICLE_PASS = ScopedValue.newInstance();
    @Nonnull
    public Map<Particle, ShipParticleAnchor> shipParticles = new WeakHashMap<>();
    public ShipDynamicLighting dynamicLighting = new ShipDynamicLighting();
    private final World world;
    private final Map<UUID, PhysicsObject> loadedShips;
    // Use LinkedHashSet as a queue because it preserves order and doesn't allow duplicates
    private final LinkedHashSet<UUID> loadQueue, unloadQueue;
    private final Long2IntOpenHashMap particleLight = new Long2IntOpenHashMap();
    private volatile ImmutableList<PhysicsObject> threadSafeLoadedShips;

    public WorldClientShipManager(World world) {
        this.world = world;
        this.loadedShips = new HashMap<>();
        this.loadQueue = new LinkedHashSet<>();
        this.unloadQueue = new LinkedHashSet<>();
        this.particleLight.defaultReturnValue(-1);
        this.threadSafeLoadedShips = ImmutableList.of();
    }

    private void enforceGameThread() throws CalledFromWrongThreadException {
        if (!Minecraft.getMinecraft().isCallingFromMinecraftThread()) {
            //throw new CalledFromWrongThreadException("Wrong thread calling code: " + Thread.currentThread());
            ValkyrienSkiesMod.LOGGER.warn("Wrong thread calling code: " + Thread.currentThread());
        }
    }

    @Override
    public void tick() {
        this.particleLight.clear();
        this.loadAndUnloadShips();

        for (PhysicsObject physicsObject : getAllLoadedPhysObj()) {
            physicsObject.onTick();
        }

        // Publish the updated transforms to readers outside the client thread.
        this.threadSafeLoadedShips = ImmutableList.copyOf(this.loadedShips.values());
    }

    public void loadAndUnloadShips() {
        if (this.loadQueue.isEmpty() && this.unloadQueue.isEmpty()) return;
        QueryableShipData queryableShipData = QueryableShipData.get(this.world);
        // Load ships queued for loading
        for (final UUID toLoadID : this.loadQueue) {
            if (this.loadedShips.containsKey(toLoadID)) {
                ValkyrienSkiesMod.LOGGER.error("Tried loading a for ship that was already loaded? UUID is\n" + toLoadID);
                continue;
            }
            Optional<ShipData> toLoadOptional = queryableShipData.getShip(toLoadID);
            if (toLoadOptional.isEmpty()) {
                ValkyrienSkiesMod.LOGGER.error("No ship found for UUID:\n" + toLoadID);
                continue;
            }
            ShipData shipData = toLoadOptional.get();

            PhysicsObject physicsObject = new PhysicsObject(this.world, shipData);

            for (final Chunk chunk : physicsObject.getClaimedChunkCache()) {
                chunk.loaded = true;
            }

            physicsObject.getWaterVolume().update(physicsObject);
            this.loadedShips.put(toLoadID, physicsObject);
            if (VSConfig.showAnnoyingDebugOutput) {
                System.out.println("Successfully loaded " + shipData);
            }
        }
        this.loadQueue.clear();

        // Unload ships queued for unloading
        for (final UUID toUnloadID : this.unloadQueue) {
            if (!this.loadedShips.containsKey(toUnloadID)) {
                ValkyrienSkiesMod.LOGGER.error("Tried unloading that isn't loaded? ID is\n" + toUnloadID);
                continue;
            }
            PhysicsObject removedShip = this.loadedShips.get(toUnloadID);
            removedShip.unload();
            this.loadedShips.remove(toUnloadID);
            if (VSConfig.showAnnoyingDebugOutput) {
                System.out.println("Successfully unloaded " + removedShip.getShipData());
            }
        }
        this.unloadQueue.clear();
        this.threadSafeLoadedShips = ImmutableList.copyOf(this.loadedShips.values());
    }

    @Override
    public void onWorldUnload() {
        this.particleLight.clear();
        this.shipParticles.clear();
        for (PhysicsObject physicsObject : this.loadedShips.values()) {
            physicsObject.getPhysicsCollideWith().close();
        }
        this.loadedShips.clear();
        this.threadSafeLoadedShips = ImmutableList.of();
        ShipDynamicLighting.update(this.dynamicLighting, this.world, List.of());
        ShipDynamicLighting.retainChunks(this.dynamicLighting, Set.of());
    }

    @Nullable
    @Override
    public PhysicsObject getPhysObjectFromUUID(@Nonnull UUID shipID) throws CalledFromWrongThreadException {
        if (Minecraft.getMinecraft().isCallingFromMinecraftThread()) {
            return this.loadedShips.get(shipID);
        }
        for (PhysicsObject physicsObject : this.threadSafeLoadedShips) {
            if (shipID.equals(physicsObject.getShipData().getUuid())) {
                return physicsObject;
            }
        }
        return null;
    }

    @Nonnull
    @Override
    public List<PhysicsObject> getPhysObjectsInAABB(@Nonnull AxisAlignedBB toCheck) throws CalledFromWrongThreadException {
        List<PhysicsObject> nearby = new ArrayList<>();
        for (PhysicsObject physicsObject : getAllLoadedPhysObj()) {
            if (toCheck.intersects(physicsObject.getShipBB())) {
                nearby.add(physicsObject);
            }
        }
        return nearby;
    }

    @Nonnull
    @Override
    public Iterable<PhysicsObject> getAllLoadedPhysObj() throws CalledFromWrongThreadException {
        if (Minecraft.getMinecraft().isCallingFromMinecraftThread()) {
            return this.loadedShips.values();
        }
        return threadSafeLoadedShips;
    }

    @Nonnull
    @Override
    public ImmutableList<PhysicsObject> getAllLoadedThreadSafe() {
        return this.threadSafeLoadedShips;
    }

    @Override
    public void queueShipLoad(@Nonnull UUID shipID) {
        this.enforceGameThread();
        this.loadQueue.add(shipID);
    }

    @Override
    public void queueShipUnload(@Nonnull UUID shipID) {
        this.enforceGameThread();
        this.unloadQueue.add(shipID);
    }

    @Nonnull
    @Override
    public World getWorld() {
        return this.world;
    }

    /**
     * Cache raw sky and block levels. Ship transforms and emitted light are evaluated at render time.
     * */
    public int getParticleLight(@Nonnull BlockPos position) {
        // BlockPos packs the height into 12 bits.
        if (position.getY() < -2048 || position.getY() > 2047) return ShipLighting.getWorldLight(this.world, position, 0);
        long key = position.toLong();
        int light = this.particleLight.get(key);
        if (light < 0) {
            light = ShipLighting.getWorldLight(this.world, position, 0);
            this.particleLight.put(key, light);
        }
        return light;
    }

    public static void renderParticles(@Nonnull World world, @Nonnull Runnable render) {
        if (world.isRemote && ValkyrienUtils.notInFakeWorldBlacklist(world) && ValkyrienUtils.getPhysObjWorld(world) instanceof WorldClientShipManager manager) {
            ScopedValue.where(PARTICLE_PASS, manager).run(render);
        }
        else render.run();
    }

    @Nullable
    public static WorldClientShipManager getParticlePass(@Nullable World world) {
        if (!PARTICLE_PASS.isBound()) return null;
        WorldClientShipManager manager = PARTICLE_PASS.get();
        return manager.world == world ? manager : null;
    }
}
