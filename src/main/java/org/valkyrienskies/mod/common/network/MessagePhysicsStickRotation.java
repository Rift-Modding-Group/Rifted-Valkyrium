package org.valkyrienskies.mod.common.network;

import io.netty.buffer.ByteBuf;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.EnumHand;
import net.minecraftforge.fml.common.network.simpleimpl.IMessage;
import net.minecraftforge.fml.common.network.simpleimpl.IMessageHandler;
import net.minecraftforge.fml.common.network.simpleimpl.MessageContext;
import org.jetbrains.annotations.Nullable;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsStickController;

import javax.annotation.ParametersAreNonnullByDefault;

@ParametersAreNonnullByDefault
public class MessagePhysicsStickRotation implements IMessage {
    private float yaw;
    private float pitch;
    private float roll;
    @Nullable
    private EnumHand levelHand;

    public MessagePhysicsStickRotation() {}

    public MessagePhysicsStickRotation(float yaw, float pitch, float roll) {
        this.yaw = yaw;
        this.pitch = pitch;
        this.roll = roll;
    }

    public MessagePhysicsStickRotation(EnumHand levelHand) {
        this.levelHand = levelHand;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        this.yaw = buf.readFloat();
        this.pitch = buf.readFloat();
        this.roll = buf.isReadable() ? buf.readFloat() : 0F;
        this.levelHand = null;
        if (buf.isReadable()) this.levelHand = buf.readBoolean() ? EnumHand.OFF_HAND : EnumHand.MAIN_HAND;
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeFloat(this.yaw);
        buf.writeFloat(this.pitch);
        buf.writeFloat(this.roll);
        if (this.levelHand != null) buf.writeBoolean(this.levelHand == EnumHand.OFF_HAND);
    }

    public static class Handler implements IMessageHandler<MessagePhysicsStickRotation, IMessage> {
        @Override
        @Nullable
        public IMessage onMessage(MessagePhysicsStickRotation message, MessageContext context) {
            EntityPlayerMP player = context.getServerHandler().player;
            player.getServerWorld().addScheduledTask(() -> {
                if (message.levelHand != null) PhysicsStickController.level(player, message.levelHand);
                else PhysicsStickController.rotate(player, message.yaw, message.pitch, message.roll);
            });
            return null;
        }
    }
}
