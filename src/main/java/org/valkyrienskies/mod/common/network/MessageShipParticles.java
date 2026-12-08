package org.valkyrienskies.mod.common.network;

import io.netty.buffer.ByteBuf;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.network.PacketBuffer;
import net.minecraft.util.EnumParticleTypes;
import net.minecraft.util.IThreadListener;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3d;
import org.valkyrienskies.mod.client.particle.ShipParticleSpawner;
import org.valkyrienskies.mod.common.ships.ship_world.IPhysObjectWorld;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.ships.ship_world.ShipParticleResolver.ResolvedShip;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import valkyrienwarfare.api.TransformType;

import java.util.UUID;

/**
 * Transmits server particles using a ship-local spawn origin while preserving world-space
 * particle orientation on the client.
 */
public class MessageShipParticles implements IMessage {
    private UUID shipUuid;
    private int particleId;
    private boolean longDistance;
    private boolean directionsLocal;
    private double localX;
    private double localY;
    private double localZ;
    private int count;
    private double xOffset;
    private double yOffset;
    private double zOffset;
    private double particleSpeed;
    private int[] parameters;

    public MessageShipParticles() {}

    public MessageShipParticles(
            @NotNull ResolvedShip resolvedShip, @NotNull EnumParticleTypes particleType, boolean longDistance,
            double x, double y, double z, int count,
            double xOffset, double yOffset, double zOffset,
            double particleSpeed, int... parameters
    ) {
        this.shipUuid = resolvedShip.ship().getUuid();
        this.particleId = particleType.getParticleID();
        this.longDistance = longDistance;
        this.directionsLocal = resolvedShip.localCoordinates();

        Vector3d localPosition = new Vector3d(x, y, z);
        if (!resolvedShip.localCoordinates()) {
            resolvedShip.ship().getShipTransformationManager().getCurrentTickTransform()
                    .transformPosition(localPosition, TransformType.GLOBAL_TO_SUBSPACE);
        }
        this.localX = localPosition.x;
        this.localY = localPosition.y;
        this.localZ = localPosition.z;
        this.count = count;
        this.xOffset = xOffset;
        this.yOffset = yOffset;
        this.zOffset = zOffset;
        this.particleSpeed = particleSpeed;
        this.parameters = parameters.clone();
    }

    @Override
    public void fromBytes(@NotNull ByteBuf buffer) {
        PacketBuffer packetBuffer = new PacketBuffer(buffer);
        this.shipUuid = packetBuffer.readUniqueId();
        this.particleId = packetBuffer.readVarInt();
        this.longDistance = packetBuffer.readBoolean();
        this.directionsLocal = packetBuffer.readBoolean();
        this.localX = packetBuffer.readDouble();
        this.localY = packetBuffer.readDouble();
        this.localZ = packetBuffer.readDouble();
        this.count = packetBuffer.readInt();
        this.xOffset = packetBuffer.readDouble();
        this.yOffset = packetBuffer.readDouble();
        this.zOffset = packetBuffer.readDouble();
        this.particleSpeed = packetBuffer.readDouble();
        int parameterCount = packetBuffer.readVarInt();
        this.parameters = new int[parameterCount];
        for (int index = 0; index < parameterCount; index++) {
            this.parameters[index] = packetBuffer.readVarInt();
        }
    }

    @Override
    public void toBytes(@NotNull ByteBuf buffer) {
        PacketBuffer packetBuffer = new PacketBuffer(buffer);
        packetBuffer.writeUniqueId(this.shipUuid);
        packetBuffer.writeVarInt(this.particleId);
        packetBuffer.writeBoolean(this.longDistance);
        packetBuffer.writeBoolean(this.directionsLocal);
        packetBuffer.writeDouble(this.localX);
        packetBuffer.writeDouble(this.localY);
        packetBuffer.writeDouble(this.localZ);
        packetBuffer.writeInt(this.count);
        packetBuffer.writeDouble(this.xOffset);
        packetBuffer.writeDouble(this.yOffset);
        packetBuffer.writeDouble(this.zOffset);
        packetBuffer.writeDouble(this.particleSpeed);
        packetBuffer.writeVarInt(this.parameters.length);
        for (int parameter : this.parameters) packetBuffer.writeVarInt(parameter);
    }

    public static class Handler implements IMessageHandler<MessageShipParticles, IMessage> {
        @Override
        @Nullable
        @SideOnly(Side.CLIENT)
        public IMessage onMessage(@NotNull MessageShipParticles message, @NotNull MessageContext context) {
            IThreadListener mainThread = Minecraft.getMinecraft();
            mainThread.addScheduledTask(() -> {
                WorldClient world = Minecraft.getMinecraft().world;
                if (world == null) return;

                IPhysObjectWorld physObjectWorld = ValkyrienUtils.getPhysObjWorld(world);
                if (physObjectWorld == null) return;

                PhysicsObject ship = physObjectWorld.getPhysObjectFromUUID(message.shipUuid);
                EnumParticleTypes particleType = EnumParticleTypes.getParticleFromId(message.particleId);
                if (ship == null || particleType == null) return;

                boolean ignoreRange = message.longDistance || particleType.getShouldIgnoreRange();
                if (message.directionsLocal) {
                    if (message.count == 0) {
                        ShipParticleSpawner.spawnLocal(
                                world, ship, message.particleId, ignoreRange,
                                message.localX, message.localY, message.localZ,
                                message.xOffset * message.particleSpeed,
                                message.yOffset * message.particleSpeed,
                                message.zOffset * message.particleSpeed,
                                message.parameters
                        );
                        return;
                    }

                    for (int index = 0; index < message.count; index++) {
                        double offsetX = world.rand.nextGaussian() * message.xOffset;
                        double offsetY = world.rand.nextGaussian() * message.yOffset;
                        double offsetZ = world.rand.nextGaussian() * message.zOffset;
                        double velocityX = world.rand.nextGaussian() * message.particleSpeed;
                        double velocityY = world.rand.nextGaussian() * message.particleSpeed;
                        double velocityZ = world.rand.nextGaussian() * message.particleSpeed;
                        ShipParticleSpawner.spawnLocal(
                                world, ship, message.particleId, ignoreRange,
                                message.localX + offsetX,
                                message.localY + offsetY,
                                message.localZ + offsetZ,
                                velocityX, velocityY, velocityZ,
                                message.parameters
                        );
                    }
                    return;
                }

                Vector3d worldOrigin = new Vector3d(message.localX, message.localY, message.localZ);
                ship.getShipTransformationManager().getRenderTransform()
                        .transformPosition(worldOrigin, TransformType.SUBSPACE_TO_GLOBAL);
                if (message.count == 0) {
                    ShipParticleSpawner.spawnWorld(
                            world, ship, message.particleId, ignoreRange,
                            worldOrigin.x, worldOrigin.y, worldOrigin.z,
                            message.xOffset * message.particleSpeed,
                            message.yOffset * message.particleSpeed,
                            message.zOffset * message.particleSpeed,
                            message.parameters
                    );
                    return;
                }

                for (int index = 0; index < message.count; index++) {
                    double offsetX = world.rand.nextGaussian() * message.xOffset;
                    double offsetY = world.rand.nextGaussian() * message.yOffset;
                    double offsetZ = world.rand.nextGaussian() * message.zOffset;
                    double velocityX = world.rand.nextGaussian() * message.particleSpeed;
                    double velocityY = world.rand.nextGaussian() * message.particleSpeed;
                    double velocityZ = world.rand.nextGaussian() * message.particleSpeed;
                    ShipParticleSpawner.spawnWorld(
                            world, ship, message.particleId, ignoreRange,
                            worldOrigin.x + offsetX,
                            worldOrigin.y + offsetY,
                            worldOrigin.z + offsetZ,
                            velocityX, velocityY, velocityZ,
                            message.parameters
                    );
                }
            });
            return null;
        }
    }
}
