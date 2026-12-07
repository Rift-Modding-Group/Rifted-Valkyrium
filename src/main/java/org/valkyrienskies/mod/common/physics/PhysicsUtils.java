package org.valkyrienskies.mod.common.physics;

import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.MaterialLiquid;
import net.minecraft.block.state.IBlockState;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import org.apache.commons.lang3.tuple.ImmutablePair;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.valkyrienskies.mod.common.config.VSConfig;
import org.valkyrienskies.mod.common.util.ValkyrienUtils;

import java.util.Map;
import java.util.Objects;

import static org.valkyrienskies.mod.common.util.ValkyrienUtils.getRegistryNameAndMeta;

public class PhysicsUtils {
    public static boolean isLiquid(IBlockState state) {
        return state.getBlock() instanceof BlockLiquid || state.getMaterial() instanceof MaterialLiquid;
    }

    public static boolean isShipBreakableBlock(@NotNull IBlockState blockState) {
        for (String identifier : VSConfig.blockBreakDetailsMap.keySet()) {
            if (ValkyrienUtils.blockMatchesString(blockState, identifier)) return true;
        }
        return false;
    }

    @Nullable
    public static IBlockState getShipReplacementBlock(@NotNull IBlockState blockState) {
        return VSConfig.blockBreakDetailsMap.entrySet().stream()
                .filter(entry -> ValkyrienUtils.blockMatchesString(blockState, entry.getKey()))
                .map(Map.Entry::getValue)
                .map(PhysicsUtils::getBlockStateFromString)
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
    }

    @Nullable
    private static IBlockState getBlockStateFromString(@NotNull String string) {
        ImmutablePair<String, Integer> nameAndMeta =  getRegistryNameAndMeta(string.trim(), 0);

        ResourceLocation registryName = new ResourceLocation(nameAndMeta.getLeft());
        if (!ForgeRegistries.BLOCKS.containsKey(registryName)) return null;

        Block block = ForgeRegistries.BLOCKS.getValue(registryName);
        int metadata = nameAndMeta.getRight();
        if (block == null || metadata < 0 || metadata > 15) return null;

        return block.getStateFromMeta(metadata);
    }
}
