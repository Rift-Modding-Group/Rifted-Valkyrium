package org.valkyrienskies.mod.common.ships.ship_world;

import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityFallingBlock;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.play.server.SPacketBlockBreakAnim;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.IWorldEventListener;
import net.minecraft.world.World;
import org.joml.Vector3d;
import org.valkyrienskies.mod.client.render.ShipDynamicLighting;
import org.valkyrienskies.mod.common.capability.VSCapabilityRegistry;
import org.valkyrienskies.mod.common.capability.anchored_mount.IShipAnchoredMount;
import org.valkyrienskies.mod.common.capability.anchored_mount.ImplCapabilityShipAnchoredMount;
import org.valkyrienskies.mod.common.capability.entity_ship_draggable.IEntityShipDraggable;
import org.valkyrienskies.mod.common.capability.entity_ship_draggable.ImplCapabilityEntityShipDraggable;
import org.valkyrienskies.mod.common.capability.ship_world.IShipWorld;
import org.valkyrienskies.mod.common.ships.entity_interaction.EntityDraggable;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import valkyrienwarfare.api.TransformType;

import javax.annotation.Nullable;
import javax.annotation.ParametersAreNonnullByDefault;
import java.util.Optional;

@ParametersAreNonnullByDefault
public class VSWorldEventListener implements IWorldEventListener {
    private final World worldObj;

    public VSWorldEventListener(World world) {
        worldObj = world;
    }

    @Override
    public void notifyBlockUpdate(World worldIn, BlockPos pos, IBlockState oldState, IBlockState newState, int flags) {
        ValkyrienUtils.getPhysoManagingBlock(worldIn, pos).ifPresent(ship -> ship.getWaterVolume().onBlockUpdate(pos, oldState, newState));
        //is here for nothirium compat
        if (worldIn.isRemote) {
            ShipDynamicLighting.invalidate(worldIn, pos);
            Optional<PhysicsObject> physicsObject = ValkyrienUtils.getPhysoManagingBlock(worldIn, pos);
            physicsObject.ifPresent(ship -> ship.getShipRenderer().updateRange(
                    pos.getX() - 1,
                    pos.getY() - 1,
                    pos.getZ() - 1,
                    pos.getX() + 1,
                    pos.getY() + 1,
                    pos.getZ() + 1,
                    oldState
            ));
            return;
        }
        if (oldState == newState || oldState.equals(newState)) return;
        IShipWorld shipWorld = worldIn.getCapability(VSCapabilityRegistry.VS_SHIP_WORLD, null);
        if (shipWorld != null) shipWorld.getManager().invalidateBlockSectionAt(pos);
    }

    @Override
    public void notifyLightSet(BlockPos pos) {
        if (!this.worldObj.isRemote) return;
        ShipDynamicLighting.invalidate(this.worldObj, pos);
        //is here as part of initiative to ensure that upon restarting world or
        //turning off and on, hanging lights still glow on assembled ships
        Optional<PhysicsObject> physicsObject = ValkyrienUtils.getPhysoManagingBlock(this.worldObj, pos);
        physicsObject.ifPresent(ship -> ship.getShipRenderer().updateRange(
                pos.getX() - 1,
                pos.getY() - 1,
                pos.getZ() - 1,
                pos.getX() + 1,
                pos.getY() + 1,
                pos.getZ() + 1,
                null
        ));
    }

    @Override
    public void markBlockRangeForRenderUpdate(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        if (!this.worldObj.isRemote) return;

        // Stored fluid changes rebuild every layer, including adjacent fluid faces.
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int chunkX = (minX - 1) >> 4; chunkX <= (maxX + 1) >> 4; chunkX++) {
            for (int chunkZ = (minZ - 1) >> 4; chunkZ <= (maxZ + 1) >> 4; chunkZ++) {
                pos.setPos(chunkX << 4, minY, chunkZ << 4);
                PhysicsObject ship = ValkyrienUtils.getPhysoManagingBlock(this.worldObj, pos).orElse(null);
                if (ship == null || ship.getShipRenderer() == null) continue;
                ShipDynamicLighting.invalidate(this.worldObj, pos);

                ship.getWaterVolume().markFluidDirty(
                        Math.max(minX, chunkX << 4), minY, Math.max(minZ, chunkZ << 4),
                        Math.min(maxX, (chunkX << 4) + 15), maxY, Math.min(maxZ, (chunkZ << 4) + 15));
                ship.getShipRenderer().updateRange(
                        Math.max(minX - 1, chunkX << 4), minY - 1, Math.max(minZ - 1, chunkZ << 4),
                        Math.min(maxX + 1, (chunkX << 4) + 15), maxY + 1, Math.min(maxZ + 1, (chunkZ << 4) + 15),
                        null
                );
            }
        }
    }

    @Override
    public void playSoundToAllNearExcept(
            @Nullable EntityPlayer player, SoundEvent soundIn,
            SoundCategory category, double x,double y, double z, float volume, float pitch
    ) {}

    @Override
    public void playRecord(SoundEvent soundIn, BlockPos pos) {

    }

    @Override
    public void spawnParticle(
            int particleID, boolean ignoreRange, double x, double y, double z,
            double xSpeed, double ySpeed, double zSpeed, int... parameters
    ) {}

    @Override
    public void onEntityAdded(Entity entity) {
        // This is really only here because Sponge doesn't call the entity join event for some reason :/
        // So I basically just copied the event code here as well.
        World world = this.worldObj;
        BlockPos posAt = new BlockPos(entity);

        IShipAnchoredMount mount = ImplCapabilityShipAnchoredMount.getAlignedMount(entity);
        if (mount != null) mount.tryAnchorMount(entity);

        IShipWorld shipWorld = world.getCapability(VSCapabilityRegistry.VS_SHIP_WORLD, null);
        IEntityShipDraggable draggable = entity.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null);
        if (shipWorld != null && draggable != null) {
            EntityDraggable dragger = shipWorld.getEntityDragger();
            if (draggable instanceof ImplCapabilityEntityShipDraggable impl) impl.bind(entity, dragger);
            if (EntityDraggable.needsMovement(entity, draggable)) dragger.track(entity);
        }

        Optional<PhysicsObject> physicsObject = ValkyrienUtils.getPhysoManagingBlock(world, posAt);
        if (!this.worldObj.isRemote && physicsObject.isPresent() && !(entity instanceof EntityFallingBlock)) {
            PhysicsObject spawningShip = physicsObject.get();
            BlockPos rawPosBeforeTransform = new BlockPos(entity.posX, entity.posY, entity.posZ);
            world.getChunk(rawPosBeforeTransform.getX() >> 4, rawPosBeforeTransform.getZ() >> 4).removeEntity(entity);
            if (mount != null && mount.isAnchoredToShip()) {
                Vec3d position = spawningShip.transformVector(mount.getLocalMountPos(), TransformType.SUBSPACE_TO_GLOBAL);
                entity.setPosition(position.x, position.y, position.z);
            }
            else {
                spawningShip.getShipTransformationManager().getCurrentTickTransform()
                        .transform(entity, TransformType.SUBSPACE_TO_GLOBAL, false);
            }
            BlockPos rawPosAfterTransform = new BlockPos(entity.posX, entity.posY, entity.posZ);
            world.getChunk(rawPosAfterTransform.getX() >> 4, rawPosAfterTransform.getZ() >> 4).addEntity(entity);
            EntityDraggable.startTrackingShip(entity, spawningShip.getShipData());
        }
    }

    @Override
    public void onEntityRemoved(Entity entityIn) {
        IShipWorld capability = this.worldObj.getCapability(VSCapabilityRegistry.VS_SHIP_WORLD, null);
        if (capability != null) capability.getEntityDragger().untrack(entityIn);
        if (entityIn.getCapability(VSCapabilityRegistry.VS_ENTITY_SHIP_DRAGGABLE, null) instanceof ImplCapabilityEntityShipDraggable draggable) {
            draggable.bind(null, null);
        }
        if (this.worldObj.isRemote || !entityIn.isDead || entityIn.dimension != this.worldObj.provider.getDimension()) return;
        if (entityIn instanceof EntityPlayer player && player.getHealth() > 0f) return;

        IPhysObjectWorld shipWorld = ValkyrienUtils.getPhysObjWorld(this.worldObj);
        if (shipWorld instanceof WorldServerShipManager manager) manager.onCarrierDeath(entityIn);
    }

    @Override
    public void broadcastSound(int soundID, BlockPos pos, int data) {}

    @Override
    public void playEvent(EntityPlayer player, int type, BlockPos blockPosIn, int data) {}

    @Override
    public void sendBlockBreakProgress(int breakerId, BlockPos pos, int progress) {
        if (this.worldObj.isRemote) return;

        for (EntityPlayer entityplayermp : this.worldObj.playerEntities) {
            if (entityplayermp != null && entityplayermp.getEntityId() != breakerId) {
                Vector3d posVector = new Vector3d(pos.getX(), pos.getY(), pos.getZ());

                Optional<PhysicsObject> physicsObject = ValkyrienUtils
                        .getPhysoManagingBlock(this.worldObj, pos);

                physicsObject.ifPresent(object -> object
                        .getShipTransformationManager()
                        .getCurrentTickTransform()
                        .transformPosition(posVector, TransformType.SUBSPACE_TO_GLOBAL));

                double d0 = posVector.x - entityplayermp.posX;
                double d1 = posVector.y - entityplayermp.posY;
                double d2 = posVector.z - entityplayermp.posZ;

                if (d0 * d0 + d1 * d1 + d2 * d2 < 1024.0D) {
                    ((EntityPlayerMP) entityplayermp).connection.sendPacket(new SPacketBlockBreakAnim(breakerId, pos, progress));
                }
            }
        }
    }

    @Override
    public void spawnParticle(
            int p_190570_1_, boolean p_190570_2_, boolean p_190570_3_,
            double p_190570_4_,
            double p_190570_6_, double p_190570_8_, double p_190570_10_, double p_190570_12_,
            double p_190570_14_,
            int... p_190570_16_
    ) {}
}
