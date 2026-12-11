package org.valkyrienskies.mod.common.item;

import net.minecraft.client.resources.I18n;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ActionResult;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.valkyrienskies.mod.common.ValkyrienSkiesMod;
import org.valkyrienskies.mod.common.util.BaseItem;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import org.valkyrienskies.mod.common.ships.ShipData;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;

import javax.annotation.ParametersAreNonnullByDefault;
import java.util.List;
import java.util.UUID;

@ParametersAreNonnullByDefault
public class ItemEntityShipLinkerStick extends BaseItem {
    public static final String SELECTED_SHIP = "SelectedShip";
    public static final String SELECTED_DIMENSION = "SelectedDimension";

    public ItemEntityShipLinkerStick() {
        super("entity_ship_linker_stick", false);
        this.setCreativeTab(ValkyrienSkiesMod.RV_DEBUG_TAG);
        this.setMaxStackSize(1);
    }

    @Override
    @NotNull
    public EnumActionResult onItemUseFirst(
            EntityPlayer player, World world, BlockPos pos, EnumFacing facing,
            float hitX, float hitY, float hitZ, EnumHand hand
    ) {
        if (world.isRemote) return EnumActionResult.SUCCESS;
        ShipData ship = ValkyrienUtils.getShipManagingBlock(world, pos).orElse(null);
        if (ship == null) {
            ValkyrienUtils.playDebugStickSound(player, 0.5f);
            return EnumActionResult.FAIL;
        }
        ItemStack stack = player.getHeldItem(hand);
        if (ship.entityAttachment != null) {
            PhysicsObject physicsObject = ValkyrienUtils.getPhysoManagingBlock(world, pos).orElse(null);
            if (physicsObject != null) physicsObject.detachFromEntity();
            else ship.detachFromEntity();
            clearSelection(stack);
            ValkyrienUtils.playDebugStickSound(player, 0.8f);
            return EnumActionResult.SUCCESS;
        }
        if (isSelectedShip(stack, world.provider.getDimension(), ship.getUuid())) {
            return this.onItemRightClick(world, player, hand).getType();
        }
        NBTTagCompound tag = stack.getTagCompound();
        if (tag == null) tag = new NBTTagCompound();
        tag.setUniqueId(SELECTED_SHIP, ship.getUuid());
        tag.setInteger(SELECTED_DIMENSION, world.provider.getDimension());
        stack.setTagCompound(tag);
        ValkyrienUtils.playDebugStickSound(player, 1f);
        return EnumActionResult.SUCCESS;
    }

    @Override
    @NotNull
    public ActionResult<ItemStack> onItemRightClick(World world, EntityPlayer player, EnumHand hand) {
        ItemStack stack = player.getHeldItem(hand);
        NBTTagCompound tag = stack.getTagCompound();
        if (tag == null || !tag.hasUniqueId(SELECTED_SHIP)) return new ActionResult<>(EnumActionResult.PASS, stack);
        if (!world.isRemote) {
            clearSelection(stack);
            ValkyrienUtils.playDebugStickSound(player, 0.8f);
        }
        return new ActionResult<>(EnumActionResult.SUCCESS, stack);
    }

    public static void clearSelection(ItemStack stack) {
        NBTTagCompound tag = stack.getTagCompound();
        if (tag == null) return;
        tag.removeTag(SELECTED_SHIP + "Most");
        tag.removeTag(SELECTED_SHIP + "Least");
        tag.removeTag(SELECTED_DIMENSION);
    }

    public static boolean isSelectedShip(ItemStack stack, int dimension, UUID shipId) {
        if (!(stack.getItem() instanceof ItemEntityShipLinkerStick)) return false;
        NBTTagCompound tag = stack.getTagCompound();
        return tag != null && tag.hasUniqueId(SELECTED_SHIP)
                && tag.getInteger(SELECTED_DIMENSION) == dimension && shipId.equals(tag.getUniqueId(SELECTED_SHIP));
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void addInformation(ItemStack stack, @Nullable World world, List<String> tooltip, ITooltipFlag flag) {
        tooltip.add(I18n.format("tooltip.valkyrienskies.linker.usage"));
    }
}
