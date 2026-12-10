package org.valkyrienskies.mod.client.particle;

import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.entity.Entity;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.world.World;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.valkyrienskies.mod.common.ships.ShipData;
import org.valkyrienskies.mod.common.ships.entity_interaction.EntityDraggable;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.valkyrienskies.mod.common.ships.ship_world.IPhysObjectWorld;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.ships.ship_world.ShipParticleResolver;
import org.valkyrienskies.mod.common.ships.ship_world.ShipParticleResolver.ResolvedShip;
import org.valkyrienskies.mod.common.ships.ship_world.WorldClientShipManager;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import valkyrienwarfare.api.TransformType;

import java.util.Collections;
import java.util.Map;

/**
 * Spawns particles associated with moving ships while preserving vanilla visibility settings.
 */
public class ShipParticleSpawner {
    @NotNull
    public static Map<Particle, ShipParticleAnchor> getShipParticles(@Nullable World world) {
        if (ValkyrienUtils.getPhysObjWorld(world) instanceof WorldClientShipManager manager) {
            return manager.shipParticles;
        }
        return Collections.emptyMap();
    }

    @SuppressWarnings("BooleanMethodIsAlwaysInverted")
    public static boolean spawnForEntity(
            @NotNull Entity source, @NotNull EnumParticleTypes particleType,
            double x, double y, double z, double xSpeed, double ySpeed, double zSpeed,
            int... parameters
    ) {
        if (!source.world.isRemote) return false;

        ShipData shipData = EntityDraggable.getActiveShip(source);
        IPhysObjectWorld physObjectWorld = ValkyrienUtils.getPhysObjWorld(source.world);
        if (shipData == null || physObjectWorld == null) return false;

        PhysicsObject ship = physObjectWorld.getPhysObjectFromUUID(shipData.getUuid());
        if (ship == null) return false;

        spawn(
                source.world, ship, particleType.getParticleID(), particleType.getShouldIgnoreRange(),
                false, false,
                x, y, z, xSpeed, ySpeed, zSpeed, parameters
        );
        return true;
    }

    @NotNull
    public static SpawnResult spawnIfShip(
            @NotNull World world, int particleId, boolean ignoreRange, boolean minimiseParticleLevel,
            double x, double y, double z, double xSpeed, double ySpeed, double zSpeed,
            int... parameters
    ) {
        if (!world.isRemote) return new SpawnResult(false, null);

        ResolvedShip resolvedShip = ShipParticleResolver.resolve(world, x, y, z);
        if (resolvedShip == null) return new SpawnResult(false, null);

        Particle particle = spawn(
                world, resolvedShip.ship(), particleId, ignoreRange,
                minimiseParticleLevel, resolvedShip.localCoordinates(),
                x, y, z, xSpeed, ySpeed, zSpeed, parameters
        );
        return new SpawnResult(true, particle);
    }

    @Nullable
    public static Particle spawnLocal(
            @NotNull World world, @NotNull PhysicsObject ship, int particleId, boolean ignoreRange,
            double x, double y, double z, double xSpeed, double ySpeed, double zSpeed, int... parameters
    ) {
        return spawn(
                world, ship, particleId, ignoreRange, false, true,
                x, y, z, xSpeed, ySpeed, zSpeed, parameters
        );
    }

    @Nullable
    public static Particle spawnWorld(
            @NotNull World world, @NotNull PhysicsObject ship, int particleId, boolean ignoreRange,
            double x, double y, double z, double xSpeed, double ySpeed, double zSpeed, int... parameters
    ) {
        return spawn(
                world, ship, particleId, ignoreRange, false, false,
                x, y, z, xSpeed, ySpeed, zSpeed, parameters
        );
    }

    public static void transformToWorld(
            @NotNull PhysicsObject ship, int particleId, @NotNull Vector3d position, @NotNull Vector3d velocity
    ) {
        ShipTransform renderTransform = ship.getShipTransformationManager().getRenderTransform();
        renderTransform.transformPosition(position, TransformType.SUBSPACE_TO_GLOBAL);
        EnumParticleTypes particleType = EnumParticleTypes.getParticleFromId(particleId);
        boolean transformVelocity = particleType == null || switch (particleType) {
            case NOTE, REDSTONE, SPELL_MOB, SPELL_MOB_AMBIENT -> false;
            default -> true;
        };
        if (transformVelocity) {
            renderTransform.transformDirection(velocity, TransformType.SUBSPACE_TO_GLOBAL);
        }
    }

    @Nullable
    private static Particle spawn(
            @NotNull World world, @NotNull PhysicsObject ship, int particleId,
            boolean ignoreRange, boolean minimiseParticleLevel, boolean localCoordinates,
            double x, double y, double z, double xSpeed, double ySpeed, double zSpeed,
            int... parameters
    ) {
        if (!world.isRemote) return null;
        if (!(ValkyrienUtils.getPhysObjWorld(world) instanceof WorldClientShipManager manager)) return null;

        Minecraft minecraft = Minecraft.getMinecraft();
        Entity camera = minecraft.getRenderViewEntity();
        if (camera == null || minecraft.effectRenderer == null) return null;

        ShipTransform renderTransform = ship.getShipTransformationManager().getRenderTransform();
        Vector3d worldPosition = new Vector3d(x, y, z);
        if (localCoordinates) renderTransform.transformPosition(worldPosition, TransformType.SUBSPACE_TO_GLOBAL);

        int particleLevel = minecraft.gameSettings.particleSetting;
        if (minimiseParticleLevel && particleLevel == 2 && world.rand.nextInt(10) == 0) particleLevel = 1;
        if (particleLevel == 1 && world.rand.nextInt(3) == 0) particleLevel = 2;

        double distanceX = camera.posX - worldPosition.x;
        double distanceY = camera.posY - worldPosition.y;
        double distanceZ = camera.posZ - worldPosition.z;
        double distanceSquared = distanceX * distanceX + distanceY * distanceY + distanceZ * distanceZ;
        if (!ignoreRange && (distanceSquared > 1024D || particleLevel > 1)) return null;

        Vector3d spawnPosition = new Vector3d(x, y, z);
        Vector3d spawnVelocity = new Vector3d(xSpeed, ySpeed, zSpeed);
        if (localCoordinates) transformToWorld(ship, particleId, spawnPosition, spawnVelocity);
        Particle particle = minecraft.effectRenderer.spawnEffectParticle(
                particleId,
                spawnPosition.x, spawnPosition.y, spawnPosition.z,
                spawnVelocity.x, spawnVelocity.y, spawnVelocity.z,
                parameters
        );
        if (particle != null) {
            manager.shipParticles.put(
                    particle, new ShipParticleAnchor(ship, ShipParticleAnchor.shouldAdvanceOnTick(particle))
            );
        }
        return particle;
    }

    public record SpawnResult(boolean handled, @Nullable Particle particle) {}
}
