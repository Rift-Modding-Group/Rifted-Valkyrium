package org.valkyrienskies.mod.common.physics.physx.collision;

import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.SoundEvents;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.MinecraftForge;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3dc;
import org.valkyrienskies.mod.common.physics.BlockSection;
import org.valkyrienskies.mod.common.physics.PhysicsUtils;
import org.valkyrienskies.mod.common.physics.physx.PhysXWorldBackend;
import org.valkyrienskies.mod.common.ships.fluids.ShipWaterVolume;
import org.valkyrienskies.mod.common.ships.ship_world.IPhysObjectWorld;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import valkyrienwarfare.api.IPhysicsEntity;
import valkyrienwarfare.api.event.ShipShipCollisionEvent;
import valkyrienwarfare.api.event.ShipTerrainCollisionEvent;

import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class PhysXCollisionHandler {
    private static final long WATER_SPLASH_COOLDOWN_TICKS = 10L;
    private final Set<PendingContact> pendingContacts = ConcurrentHashMap.newKeySet();
    private final Map<UUID, Long> lastSplashTicks = new ConcurrentHashMap<>();

    public void accept(@NotNull WorldServer world, @NotNull PhysXWorldBackend.CollisionEvent event) {
        BlockSection.BlockData block = event.breakableBlock();
        BlockSection.BlockData liquidBlock = event.liquidBlock();
        // Capture the pre-step hull state before the world thread processes the contact.
        boolean waterContact = liquidBlock != null && liquidBlock.state().getMaterial() == Material.WATER;
        boolean waterEntry = waterContact && !event.ship().hullInLiquid;
        if (waterContact && !waterEntry && block == null) return;

        BlockPos contactPos;
        if (block != null) contactPos = block.pos();
        else if (liquidBlock != null) contactPos = liquidBlock.pos();
        else contactPos = null;
        PendingContact contact = new PendingContact(event.ship(), event.other(), contactPos);
        if (!this.pendingContacts.add(contact)) return;

        //we be goin back to le world thread cos yes
        world.getMinecraftServer().addScheduledTask(() -> {
            this.pendingContacts.remove(contact);
            BlockPos pos = contact.pos();
            IPhysObjectWorld manager = ValkyrienUtils.getPhysObjWorld(world);
            if (manager == null) return;
            PhysicsObject ship = manager.getPhysObjectFromUUID(event.ship().shipUuid);
            if (ship == null) return;

            //splash effects
            if (waterEntry) {
                long currentTick = world.getTotalWorldTime();
                Long previousTick = this.lastSplashTicks.get(event.ship().shipUuid);
                if (previousTick == null || currentTick - previousTick >= WATER_SPLASH_COOLDOWN_TICKS) {
                    Vector3dc linearVelocity = ship.getPhysicsCalculations().getLinearVelocity();
                    double motionX = linearVelocity.x() * 0.05D;
                    double motionY = linearVelocity.y() * 0.05D;
                    double motionZ = linearVelocity.z() * 0.05D;
                    double splashSpeed = Math.sqrt(motionX * motionX * 0.2D + motionY * motionY + motionZ * motionZ * 0.2D);
                    float splashVolume = Math.clamp((float) splashSpeed * 0.9F, 0.0F, 1.0F);
                    AxisAlignedBB shipAabb = ship.getPhysicsTransformAABB();
                    if (motionY < -0.02D && splashVolume > 0.0F && shipAabb != null) {
                        double splashX = (shipAabb.minX + shipAabb.maxX) * 0.5D;
                        double splashZ = (shipAabb.minZ + shipAabb.maxZ) * 0.5D;
                        ShipWaterVolume.FluidSample sample = ShipWaterVolume.fluidSample(
                                world,
                                new BlockPos(splashX, shipAabb.minY, splashZ)
                        );
                        double splashY = sample != null ? sample.maxY() : Math.floor(shipAabb.minY) + 1.0D;
                        double halfWidthX = Math.max(0.5D, (shipAabb.maxX - shipAabb.minX) * 0.5D);
                        double halfWidthZ = Math.max(0.5D, (shipAabb.maxZ - shipAabb.minZ) * 0.5D);
                        double splashWidth = Math.max(halfWidthX, halfWidthZ) * 2.0D;
                        int particleCount = Math.min(200, (int) (1.0D + splashWidth * 20.0D));
                        Random random = world.rand;
                        float pitch = 1f + (random.nextFloat() - random.nextFloat()) * 0.4f;
                        world.playSound(
                                null,
                                splashX, splashY, splashZ,
                                SoundEvents.ENTITY_GENERIC_SPLASH, SoundCategory.BLOCKS,
                                splashVolume, pitch
                        );
                        world.spawnParticle(
                                EnumParticleTypes.WATER_BUBBLE, splashX, splashY, splashZ, particleCount,
                                halfWidthX * 0.5D, 0.1D, halfWidthZ * 0.5D, splashSpeed
                        );
                        world.spawnParticle(
                                EnumParticleTypes.WATER_SPLASH, splashX, splashY, splashZ, particleCount,
                                halfWidthX * 0.5D, 0.1D, halfWidthZ * 0.5D, splashSpeed
                        );
                        this.lastSplashTicks.put(event.ship().shipUuid, currentTick);
                    }
                }
                if (block == null) return;
            }

            //ship x ship collision
            if (event.other() instanceof PhysXShipBody.Identifier other) {
                IPhysicsEntity second = manager.getPhysObjectFromUUID(other.shipUuid);
                if (second != null) {
                    MinecraftForge.EVENT_BUS.post(new ShipShipCollisionEvent(ship, second, event.contactPoint()));
                }
                return;
            }

            IBlockState state = block == null ? null : block.state();
            if (MinecraftForge.EVENT_BUS.post(new ShipTerrainCollisionEvent(ship, event.contactPoint(), pos, state))) return;

            //recheck the terrain after listeners have had a chance to change it
            if (pos == null || !world.isBlockLoaded(pos)) return;

            //block break stuff
            IBlockState currentState = world.getBlockState(pos);
            if (!currentState.equals(state) || !PhysicsUtils.isShipBreakableBlock(currentState)) return;
            IBlockState breakState = PhysicsUtils.getShipReplacementBlock(currentState);
            if (world.destroyBlock(pos, true) && breakState != null) world.setBlockState(pos, breakState);
        });
    }

    private record PendingContact(
            @NotNull PhysXShipBody.Identifier ship, @NotNull AbstractPhysXCollisionObject.Identifier other, @Nullable BlockPos pos
    ) {
        private PendingContact {
            if (other instanceof PhysXShipBody.Identifier second && ship.shipUuid.compareTo(second.shipUuid) > 0) {
                other = ship;
                ship = second;
            }
        }
    }
}
