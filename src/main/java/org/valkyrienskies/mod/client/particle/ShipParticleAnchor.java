package org.valkyrienskies.mod.client.particle;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEnchantmentTable;
import net.minecraft.client.particle.ParticlePortal;
import org.jetbrains.annotations.NotNull;
import org.joml.Vector3d;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import valkyrienwarfare.api.TransformType;

/**
 * Tracks a particle's translational ship anchor so the particle follows the ship's movement
 * while keeping its orientation and motion in world space.
 */
public class ShipParticleAnchor {
    @NotNull
    private final PhysicsObject ship;
    @NotNull
    private final Vector3d anchorLocal;
    @NotNull
    private final Vector3d anchorWorld;
    private final boolean advanceOnTick;

    public ShipParticleAnchor(@NotNull PhysicsObject ship, boolean advanceOnTick) {
        this.ship = ship;
        this.advanceOnTick = advanceOnTick;
        ShipTransform renderTransform = ship.getShipTransformationManager().getRenderTransform();
        this.anchorLocal = new Vector3d(renderTransform.getCenterCoord());
        this.anchorWorld = new Vector3d(this.anchorLocal);
        renderTransform.transformPosition(this.anchorWorld, TransformType.SUBSPACE_TO_GLOBAL);
    }

    @NotNull
    public Vector3d getRenderOffset(@NotNull Vector3d destination) {
        ShipTransform renderTransform = this.ship.getShipTransformationManager().getRenderTransform();
        renderTransform.transformPosition(destination.set(this.anchorLocal), TransformType.SUBSPACE_TO_GLOBAL);
        return destination.sub(this.anchorWorld);
    }

    @NotNull
    public Vector3d advanceTickOffset(@NotNull Vector3d destination) {
        if (!this.advanceOnTick) return destination.zero();

        ShipTransform renderTransform = this.ship.getShipTransformationManager().getRenderTransform();
        renderTransform.transformPosition(destination.set(this.anchorLocal), TransformType.SUBSPACE_TO_GLOBAL);
        double nextAnchorX = destination.x;
        double nextAnchorY = destination.y;
        double nextAnchorZ = destination.z;
        destination.sub(this.anchorWorld);
        this.anchorWorld.set(nextAnchorX, nextAnchorY, nextAnchorZ);
        return destination;
    }

    public static boolean shouldAdvanceOnTick(@NotNull Particle particle) {
        return !(particle instanceof ParticlePortal) && !(particle instanceof ParticleEnchantmentTable);
    }
}
