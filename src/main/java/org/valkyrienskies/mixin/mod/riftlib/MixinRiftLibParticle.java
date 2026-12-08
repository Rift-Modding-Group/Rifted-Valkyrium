package org.valkyrienskies.mixin.mod.riftlib;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.World;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.client.particle.ShipParticleAnchor;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.ships.ship_world.ShipParticleResolver;
import org.valkyrienskies.mod.common.ships.ship_world.ShipParticleResolver.ResolvedShip;
import valkyrienwarfare.api.TransformType;

/**
 * Anchors RiftLibrary particles spawned on a ship to the ship's translational position
 * while simulating and rendering their motion in world-space orientation.
 */
@Pseudo
@Mixin(targets = "anightdazingzoroark.riftlib.particle.RiftLibParticle", remap = false)
public abstract class MixinRiftLibParticle {
    @Shadow
    @Final
    @Nullable
    private World world;

    @Shadow
    private double x;

    @Shadow
    private double y;

    @Shadow
    private double z;

    @Shadow
    private double prevX;

    @Shadow
    private double prevY;

    @Shadow
    private double prevZ;

    @Shadow
    private double velX;

    @Shadow
    private double velY;

    @Shadow
    private double velZ;

    @Unique
    @Nullable
    private PhysicsObject valkyrienskies$ship;

    @Unique
    @Nullable
    private ShipParticleAnchor valkyrienskies$anchor;

    @Unique
    private boolean valkyrienskies$transformInitialVelocity;

    @Unique
    private boolean valkyrienskies$renderingInWorld;

    @Unique
    private double valkyrienskies$baseX;

    @Unique
    private double valkyrienskies$baseY;

    @Unique
    private double valkyrienskies$baseZ;

    @Unique
    private double valkyrienskies$basePrevX;

    @Unique
    private double valkyrienskies$basePrevY;

    @Unique
    private double valkyrienskies$basePrevZ;

    @Unique
    @NotNull
    private Vector3d valkyrienskies$transformed = new Vector3d();

    @Inject(method = "setPosition", at = @At("RETURN"))
    private void anchorInitialPositionToShip(double x, double y, double z, @NotNull CallbackInfo callbackInfo) {
        this.valkyrienskies$ship = null;
        this.valkyrienskies$anchor = null;
        this.valkyrienskies$transformInitialVelocity = false;
        if (this.world == null) return;

        ResolvedShip resolvedShip = ShipParticleResolver.resolve(this.world, x, y, z);
        if (resolvedShip == null) return;

        this.valkyrienskies$ship = resolvedShip.ship();
        this.valkyrienskies$anchor = new ShipParticleAnchor(resolvedShip.ship(), true);
        if (!resolvedShip.localCoordinates()) return;

        ShipTransform renderTransform = resolvedShip.ship().getShipTransformationManager().getRenderTransform();
        renderTransform.transformPosition(
            this.valkyrienskies$transformed.set(x, y, z),
            TransformType.SUBSPACE_TO_GLOBAL
        );
        this.x = this.prevX = this.valkyrienskies$transformed.x;
        this.y = this.prevY = this.valkyrienskies$transformed.y;
        this.z = this.prevZ = this.valkyrienskies$transformed.z;
        this.valkyrienskies$transformInitialVelocity = true;
    }

    @Inject(method = "initializeVelocity(Lnet/minecraft/util/math/Vec3d;)V", at = @At("RETURN"))
    private void orientInitialVelocityInWorld(@Nullable Vec3d direction, @NotNull CallbackInfo callbackInfo) {
        PhysicsObject ship = this.valkyrienskies$ship;
        if (ship == null || !this.valkyrienskies$transformInitialVelocity) return;

        ship.getShipTransformationManager().getRenderTransform().transformDirection(
            this.valkyrienskies$transformed.set(this.velX, this.velY, this.velZ),
            TransformType.SUBSPACE_TO_GLOBAL
        );
        this.velX = this.valkyrienskies$transformed.x;
        this.velY = this.valkyrienskies$transformed.y;
        this.velZ = this.valkyrienskies$transformed.z;
        this.valkyrienskies$transformInitialVelocity = false;
    }

    @Inject(method = "update(Lnet/minecraft/util/math/Vec3d;)V", at = @At("HEAD"))
    private void advanceShipParticlePosition(@Nullable Vec3d emitterMovement, @NotNull CallbackInfo callbackInfo) {
        ShipParticleAnchor anchor = this.valkyrienskies$anchor;
        if (anchor == null) return;

        Vector3d tickDelta = anchor.advanceTickOffset(this.valkyrienskies$transformed);
        if (tickDelta.lengthSquared() == 0D) return;

        this.prevX += tickDelta.x;
        this.prevY += tickDelta.y;
        this.prevZ += tickDelta.z;
        this.x += tickDelta.x;
        this.y += tickDelta.y;
        this.z += tickDelta.z;
    }

    @Inject(method = "renderParticle", at = @At("HEAD"))
    private void applyShipRenderTranslation(
            @NotNull BufferBuilder buffer, @NotNull Entity cameraEntity, float partialTicks,
            @NotNull CallbackInfo callbackInfo
    ) {
        ShipParticleAnchor anchor = this.valkyrienskies$anchor;
        if (anchor == null) return;

        this.valkyrienskies$baseX = this.x;
        this.valkyrienskies$baseY = this.y;
        this.valkyrienskies$baseZ = this.z;
        this.valkyrienskies$basePrevX = this.prevX;
        this.valkyrienskies$basePrevY = this.prevY;
        this.valkyrienskies$basePrevZ = this.prevZ;

        Vector3d renderOffset = anchor.getRenderOffset(this.valkyrienskies$transformed);
        this.prevX = this.valkyrienskies$basePrevX + renderOffset.x;
        this.prevY = this.valkyrienskies$basePrevY + renderOffset.y;
        this.prevZ = this.valkyrienskies$basePrevZ + renderOffset.z;
        this.x = this.valkyrienskies$baseX + renderOffset.x;
        this.y = this.valkyrienskies$baseY + renderOffset.y;
        this.z = this.valkyrienskies$baseZ + renderOffset.z;
        this.valkyrienskies$renderingInWorld = true;
    }

    @Inject(method = "renderParticle", at = @At("RETURN"))
    private void restoreParticlePosition(
            @NotNull BufferBuilder buffer, @NotNull Entity cameraEntity, float partialTicks,
            @NotNull CallbackInfo callbackInfo
    ) {
        if (!this.valkyrienskies$renderingInWorld) return;

        this.x = this.valkyrienskies$baseX;
        this.y = this.valkyrienskies$baseY;
        this.z = this.valkyrienskies$baseZ;
        this.prevX = this.valkyrienskies$basePrevX;
        this.prevY = this.valkyrienskies$basePrevY;
        this.prevZ = this.valkyrienskies$basePrevZ;
        this.valkyrienskies$renderingInWorld = false;
    }
}
