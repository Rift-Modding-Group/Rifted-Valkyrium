package org.valkyrienskies.mixin.client.particle;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.particle.IParticleFactory;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleManager;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.valkyrienskies.mod.client.particle.ShipParticleAnchor;
import org.valkyrienskies.mod.client.particle.ShipParticleSpawner;
import org.valkyrienskies.mod.common.ships.ship_transform.ShipTransform;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.ships.ship_world.ShipParticleResolver;
import org.valkyrienskies.mod.common.ships.ship_world.ShipParticleResolver.ResolvedShip;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import valkyrienwarfare.api.TransformType;

import java.util.Map;
import java.util.Optional;
import java.util.WeakHashMap;

/**
 * Anchors ship particles to the ship's translational position while simulating and orienting
 * their motion in world space.
 */
@Mixin(ParticleManager.class)
public abstract class MixinParticleManager {

    @Unique
    @NotNull
    private Map<Particle, ShipParticleAnchor> shipParticles = new WeakHashMap<>();
    @Unique
    @NotNull
    private Vector3d renderPosition = new Vector3d();

    @WrapOperation(
            method = "spawnEffectParticle",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/particle/IParticleFactory;createParticle(ILnet/minecraft/world/World;DDDDDD[I)Lnet/minecraft/client/particle/Particle;"
            )
    )
    @Nullable
    private Particle createParticleInShipFrame(
            @NotNull IParticleFactory factory, int particleId, @NotNull World world,
            double x, double y, double z,
            double xSpeed, double ySpeed, double zSpeed,
            int[] parameters, @NotNull Operation<Particle> original
    ) {
        ResolvedShip resolvedShip = ShipParticleResolver.resolve(world, x, y, z);
        if (resolvedShip == null) {
            return original.call(factory, particleId, world, x, y, z, xSpeed, ySpeed, zSpeed, parameters);
        }

        Vector3d position = new Vector3d(x, y, z);
        Vector3d velocity = new Vector3d(xSpeed, ySpeed, zSpeed);
        if (resolvedShip.localCoordinates()) {
            ShipParticleSpawner.transformToWorld(resolvedShip.ship(), particleId, position, velocity);
        }

        Particle particle = original.call(
                factory, particleId, world,
                position.x, position.y, position.z,
                velocity.x, velocity.y, velocity.z,
                parameters
        );
        if (particle != null) {
            this.shipParticles.put(
                    particle,
                    new ShipParticleAnchor(resolvedShip.ship(), ShipParticleAnchor.shouldAdvanceOnTick(particle))
            );
        }
        return particle;
    }

    @Inject(method = "addEffect", at = @At("HEAD"), cancellable = true)
    public void preAddEffect(@Nullable Particle effect, @NotNull CallbackInfo callbackInfoReturnable) {
        if (effect == null) {
            callbackInfoReturnable.cancel();
            return;
        }
        if (this.shipParticles.containsKey(effect)) return;

        BlockPos pos = new BlockPos(effect.posX, effect.posY, effect.posZ);
        Optional<PhysicsObject> physicsObject = ValkyrienUtils.getPhysoManagingBlock(effect.world, pos);
        if (physicsObject.isPresent()) {
            PhysicsObject ship = physicsObject.get();
            ShipTransform renderTransform = ship.getShipTransformationManager().getRenderTransform();
            Vector3d position = new Vector3d(effect.posX, effect.posY, effect.posZ);
            Vector3d previousPosition = new Vector3d(effect.prevPosX, effect.prevPosY, effect.prevPosZ);
            Vector3d velocity = new Vector3d(effect.motionX, effect.motionY, effect.motionZ);
            renderTransform.transformPosition(position, TransformType.SUBSPACE_TO_GLOBAL);
            renderTransform.transformPosition(previousPosition, TransformType.SUBSPACE_TO_GLOBAL);
            renderTransform.transformDirection(velocity, TransformType.SUBSPACE_TO_GLOBAL);
            effect.setPosition(position.x, position.y, position.z);
            effect.prevPosX = previousPosition.x;
            effect.prevPosY = previousPosition.y;
            effect.prevPosZ = previousPosition.z;
            effect.motionX = velocity.x;
            effect.motionY = velocity.y;
            effect.motionZ = velocity.z;
            this.shipParticles.put(effect, new ShipParticleAnchor(ship, ShipParticleAnchor.shouldAdvanceOnTick(effect)));
            return;
        }

        PhysicsObject worldShip = ShipParticleResolver.findWorldShip(effect.world, effect.posX, effect.posY, effect.posZ);
        if (worldShip == null) return;

        this.shipParticles.put(effect, new ShipParticleAnchor(worldShip, ShipParticleAnchor.shouldAdvanceOnTick(effect)));
    }

    @Inject(method = "tickParticle", at = @At("HEAD"))
    private void advanceShipParticlePosition(@NotNull Particle particle, @NotNull CallbackInfo callbackInfo) {
        ShipParticleAnchor anchor = this.shipParticles.get(particle);
        if (anchor == null) return;

        Vector3d tickDelta = anchor.advanceTickOffset(this.renderPosition);
        if (tickDelta.lengthSquared() == 0D) return;

        particle.prevPosX += tickDelta.x;
        particle.prevPosY += tickDelta.y;
        particle.prevPosZ += tickDelta.z;
        particle.posX += tickDelta.x;
        particle.posY += tickDelta.y;
        particle.posZ += tickDelta.z;
        particle.setBoundingBox(particle.getBoundingBox().offset(tickDelta.x, tickDelta.y, tickDelta.z));
    }

    @Inject(method = "clearEffects", at = @At("HEAD"))
    private void clearShipParticles(@Nullable World world, @NotNull CallbackInfo callbackInfo) {
        this.shipParticles.clear();
    }

    /**
     * Layer-three particles render before vanilla refreshes the shared particle camera position.
     * Refresh it here so entity particles, including item pickup effects, use this render frame.
     */
    @Inject(method = "renderLitParticles", at = @At("HEAD"))
    private void updateLitParticleCameraPosition(
            @NotNull Entity camera, float partialTicks, @NotNull CallbackInfo callbackInfo
    ) {
        Particle.interpPosX = camera.lastTickPosX + (camera.posX - camera.lastTickPosX) * partialTicks;
        Particle.interpPosY = camera.lastTickPosY + (camera.posY - camera.lastTickPosY) * partialTicks;
        Particle.interpPosZ = camera.lastTickPosZ + (camera.posZ - camera.lastTickPosZ) * partialTicks;
    }

    @Redirect(
        method = {"renderParticles", "renderLitParticles"},
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/particle/Particle;renderParticle(Lnet/minecraft/client/renderer/BufferBuilder;Lnet/minecraft/entity/Entity;FFFFFF)V"
        )
    )
    private void renderParticleInWorld(
            @NotNull Particle particle, BufferBuilder buffer, Entity camera, float partialTicks,
            float rotationX, float rotationZ, float rotationYZ, float rotationXY, float rotationXZ
    ) {
        ShipParticleAnchor anchor = this.shipParticles.get(particle);
        if (anchor == null) {
            particle.renderParticle(buffer, camera, partialTicks, rotationX, rotationZ, rotationYZ, rotationXY, rotationXZ);
            return;
        }

        Vector3d renderOffset = anchor.getRenderOffset(this.renderPosition);
        double offsetX = renderOffset.x;
        double offsetY = renderOffset.y;
        double offsetZ = renderOffset.z;
        double basePrevPosX = particle.prevPosX;
        double basePrevPosY = particle.prevPosY;
        double basePrevPosZ = particle.prevPosZ;
        double basePosX = particle.posX;
        double basePosY = particle.posY;
        double basePosZ = particle.posZ;
        particle.prevPosX = basePrevPosX + offsetX;
        particle.prevPosY = basePrevPosY + offsetY;
        particle.prevPosZ = basePrevPosZ + offsetZ;
        particle.posX = basePosX + offsetX;
        particle.posY = basePosY + offsetY;
        particle.posZ = basePosZ + offsetZ;
        particle.renderParticle(buffer, camera, partialTicks, rotationX, rotationZ, rotationYZ, rotationXY, rotationXZ);

        particle.prevPosX = basePrevPosX;
        particle.prevPosY = basePrevPosY;
        particle.prevPosZ = basePrevPosZ;
        particle.posX = basePosX;
        particle.posY = basePosY;
        particle.posZ = basePosZ;
    }
}
