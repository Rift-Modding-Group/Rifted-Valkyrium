package org.valkyrienskies.mod.common.item;

import net.minecraft.client.resources.I18n;
import net.minecraft.client.util.ITooltipFlag;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ActionResult;
import net.minecraft.util.EnumActionResult;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.RayTraceResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.util.text.TextComponentTranslation;
import net.minecraft.world.World;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.valkyrienskies.mod.client.VSKeyHandler;
import org.valkyrienskies.mod.common.ValkyrienSkiesMod;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsObject;
import org.valkyrienskies.mod.common.ships.ship_world.PhysicsStickController;
import org.valkyrienskies.mod.common.util.BaseItem;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;
import valkyrienwarfare.api.TransformType;

import javax.annotation.ParametersAreNonnullByDefault;
import java.util.List;
import java.util.UUID;

@ParametersAreNonnullByDefault
public class ItemPhysicsStick extends BaseItem {
    public static String SELECTION_TAG = "PhysicsSelection";
    public static final double REACH = 16D;

    public ItemPhysicsStick() {
        super("physics_stick", false);
        this.setCreativeTab(ValkyrienSkiesMod.RV_DEBUG_TAG);
        this.setMaxStackSize(1);
    }

    @Override
    @NotNull
    public EnumActionResult onItemUseFirst(
            EntityPlayer player, World world, BlockPos pos, EnumFacing facing,
            float hitX, float hitY, float hitZ, EnumHand hand
    ) {
        return this.onItemRightClick(world, player, hand).getType();
    }

    @Override
    @NotNull
    public ActionResult<ItemStack> onItemRightClick(World world, EntityPlayer player, EnumHand hand) {
        ItemStack stack = player.getHeldItem(hand);
        if (!player.isSneaking()) player.setActiveHand(hand);
        if (!world.isRemote) {
            if (!player.isSneaking()) {
                PhysicsObject selected = getSelectedShip(world, stack);
                if (selected != null) {
                    selected.physicsStickController.pendingTap = true;
                    return new ActionResult<>(EnumActionResult.SUCCESS, stack);
                }
            }
            NBTTagCompound tag = stack.getTagCompound();
            if (tag == null) tag = new NBTTagCompound();

            tag.setBoolean("PhysicsAction", true);
            tag.setBoolean("PhysicsSneaking", player.isSneaking());
            stack.setTagCompound(tag);
        }
        return new ActionResult<>(EnumActionResult.SUCCESS, stack);
    }

    @Override
    public void onUpdate(ItemStack stack, World world, Entity entity, int itemSlot, boolean isSelected) {
        if (world.isRemote || !(entity instanceof EntityPlayer player)) return;
        NBTTagCompound tag = stack.getTagCompound();
        if (tag == null) return;
        if (!player.isEntityAlive() || player.isSpectator() || (player.getHeldItemMainhand() != stack && player.getHeldItemOffhand() != stack)) {
            tag.removeTag(SELECTION_TAG);
            tag.removeTag("PhysicsAction");
            tag.removeTag("PhysicsSneaking");
            return;
        }
        PhysicsObject selected = getSelectedShip(world, stack);
        if (selected == null) tag.removeTag(SELECTION_TAG);

        if (!tag.getBoolean("PhysicsAction")) return;
        boolean sneaking = tag.getBoolean("PhysicsSneaking");
        tag.removeTag("PhysicsAction");
        tag.removeTag("PhysicsSneaking");

        if (selected != null) {
            if (!sneaking) return;
            PhysicsStickController.release(selected);
        }

        Vec3d eyes = player.getPositionEyes(1F);
        Vec3d end = eyes.add(player.getLookVec().scale(REACH));
        RayTraceResult hit = world.rayTraceBlocks(eyes, end, false, false, false);
        PhysicsObject ship = null;
        if (hit != null && hit.typeOfHit == RayTraceResult.Type.BLOCK && isWithinReach(eyes, hit.hitVec)) {
            ship = ValkyrienUtils.getPhysoManagingBlock(world, hit.getBlockPos()).orElse(null);
        }
        if (ship == null) {
            player.sendStatusMessage(new TextComponentTranslation("message.valkyrienskies.physics_stick.select_ship"), true);
            return;
        }
        if (sneaking) {
            PhysicsStickController.release(ship);
            boolean enabled = !ship.isPhysicsEnabled();
            ship.setPhysicsEnabled(enabled);
            String message;
            if (enabled) message = "message.valkyrienskies.physics_stick.enabled";
            else message = "message.valkyrienskies.physics_stick.disabled";
            player.sendStatusMessage(new TextComponentTranslation(message), true);
            return;
        }
        if (ship.getShipData().entityAttachment != null || ship.isDeconstructing() || ship.physicsStickController != null) {
            player.sendStatusMessage(new TextComponentTranslation("message.valkyrienskies.physics_stick.unavailable"), true);
            return;
        }

        Vec3d grabPoint = ship.getShipTransform().transform(hit.hitVec, TransformType.GLOBAL_TO_SUBSPACE);
        PhysicsStickController controller = new PhysicsStickController(
                player.getUniqueID(), stack, grabPoint,
                ship.getShipTransform().rotationQuaternion(TransformType.SUBSPACE_TO_GLOBAL),
                hit.hitVec, player.rotationYaw, ship.isPhysicsEnabled(), eyes.distanceTo(hit.hitVec)
        );
        ship.physicsStickController = controller;
        ship.addForceInducer(controller);
        ship.setShipAligningToGrid(false);
        ship.setPhysicsEnabled(true);
        NBTTagCompound selection = new NBTTagCompound();
        selection.setUniqueId("Ship", ship.getUuid());
        selection.setInteger("Dimension", world.provider.getDimension());
        tag.setTag(SELECTION_TAG, selection);
        ValkyrienUtils.playDebugStickSound(player, 1f);
    }

    public static boolean isWithinReach(Vec3d eyes, Vec3d point) {
        return eyes.squareDistanceTo(point) <= REACH * REACH;
    }

    public static boolean isMovingShip(ItemStack stack, int dimension, UUID shipId) {
        if (!(stack.getItem() instanceof ItemPhysicsStick)) return false;
        NBTTagCompound tag = stack.getTagCompound();
        if (tag == null) return false;
        NBTTagCompound selection = tag.getCompoundTag(SELECTION_TAG);
        return selection.hasUniqueId("Ship") && selection.getInteger("Dimension") == dimension
                && shipId.equals(selection.getUniqueId("Ship"));
    }

    @Override
    @SideOnly(Side.CLIENT)
    public void addInformation(ItemStack stack, @Nullable World world, List<String> tooltip, ITooltipFlag flag) {
        tooltip.add(I18n.format("tooltip.valkyrienskies.physics_stick.usage"));
        tooltip.add(I18n.format("tooltip.valkyrienskies.physics_stick.rotation"));
        tooltip.add(I18n.format("tooltip.valkyrienskies.physics_stick.roll", VSKeyHandler.physicsStickRoll.getDisplayName()));
        tooltip.add(I18n.format("tooltip.valkyrienskies.physics_stick.level", VSKeyHandler.physicsStickLevel.getDisplayName()));
    }

    @Override
    public int getMaxItemUseDuration(ItemStack stack) {
        return 72000;
    }

    @Override
    public boolean canContinueUsing(ItemStack oldStack, ItemStack newStack) {
        // Keep the same press active when the server synchronizes the selection tag.
        return newStack.getItem() == this;
    }

    @Override
    public void onPlayerStoppedUsing(ItemStack stack, World world, EntityLivingBase entity, int timeLeft) {
        if (world.isRemote || !(entity instanceof EntityPlayer player)) return;
        PhysicsObject selected = getSelectedShip(world, stack);
        if (selected == null) return;
        PhysicsStickController controller = selected.physicsStickController;
        if (controller.pendingTap && this.getMaxItemUseDuration(stack) - timeLeft < 4) {
            PhysicsStickController.release(selected);
            ValkyrienUtils.playDebugStickSound(player, 0.8f);
        }
        controller.pendingTap = false;
    }

    @Nullable
    public static PhysicsObject getSelectedShip(World world, ItemStack stack) {
        NBTTagCompound tag = stack.getTagCompound();
        if (tag == null) return null;
        NBTTagCompound selection = tag.getCompoundTag(SELECTION_TAG);
        if (!selection.hasUniqueId("Ship") || selection.getInteger("Dimension") != world.provider.getDimension()) return null;
        PhysicsObject ship = ValkyrienUtils.getServerShipManager(world).getPhysObjectFromUUID(selection.getUniqueId("Ship"));
        if (ship == null || ship.physicsStickController == null || ship.physicsStickController.stack != stack) return null;
        return ship;
    }
}
