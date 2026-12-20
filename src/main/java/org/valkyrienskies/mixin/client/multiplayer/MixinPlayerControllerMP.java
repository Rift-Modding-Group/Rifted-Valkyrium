package org.valkyrienskies.mixin.client.multiplayer;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.multiplayer.PlayerControllerMP;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemBlockSpecial;
import net.minecraft.item.ItemDoor;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import org.jetbrains.annotations.NotNull;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.valkyrienskies.mod.common.capability.entity_backup.RestorableEntityBackup;
import org.valkyrienskies.mod.common.ships.ShipData;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import valkyrienwarfare.api.TransformType;

/**
 * Exists to fix that long standing bug where blocks that rotate based on player look direction
 * only change to correct direction after a small delay
 * */
@Mixin(PlayerControllerMP.class)
public abstract class MixinPlayerControllerMP {
    @NotNull
    @WrapOperation(
            method = "processRightClickBlock",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/item/ItemStack;onItemUse(Lnet/minecraft/entity/player/EntityPlayer;Lnet/minecraft/world/World;Lnet/minecraft/util/math/BlockPos;Lnet/minecraft/util/EnumHand;Lnet/minecraft/util/EnumFacing;FFF)Lnet/minecraft/util/EnumActionResult;"
            ),
            require = 2
    )
    private EnumActionResult predictShipPlacement(
            @NotNull ItemStack stack, @NotNull EntityPlayer player, @NotNull World world, @NotNull BlockPos pos,
            @NotNull EnumHand hand, @NotNull EnumFacing face, float hitX, float hitY, float hitZ,
            @NotNull Operation<EnumActionResult> original
    ) throws Exception {
        Item item = stack.getItem();
        ShipData ship = null;
        if (item instanceof ItemBlock || item instanceof ItemBlockSpecial || item instanceof ItemDoor) {
            ship = ValkyrienUtils.getShipManagingBlock(world, pos).orElse(null);
        }
        if (ship == null) return original.call(stack, player, world, pos, hand, face, hitX, hitY, hitZ);

        RestorableEntityBackup backup = new RestorableEntityBackup(player);
        AxisAlignedBB bounds = player.getEntityBoundingBox();
        double motionX = player.motionX;
        double motionY = player.motionY;
        double motionZ = player.motionZ;
        try (AutoCloseable restore = () -> {
            backup.restoreEntityFromBackup(player);
            player.setEntityBoundingBox(bounds);
            player.motionX = motionX;
            player.motionY = motionY;
            player.motionZ = motionZ;
        }) {
            ship.getShipTransform().transform(player, TransformType.GLOBAL_TO_SUBSPACE, true);
            return original.call(stack, player, world, pos, hand, face, hitX, hitY, hitZ);
        }
    }
}
