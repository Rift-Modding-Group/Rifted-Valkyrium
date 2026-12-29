package org.valkyrienskies.mod.common;

import net.minecraftforge.fml.common.Loader;
import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

public class ModMixinConfigPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {}

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        //special case for celeritas 2.6+
        //check class resources before Forge constructs its mod list, without loading renderer classes.
        if (mixinClassName.equals("org.valkyrienskies.mixin.client.renderer.MixinVanillaTerrainCamera")) {
            return getClass().getClassLoader().getResource("org/taumc/celeritas/mixin/core/terrain/RenderGlobalMixin.class") == null;
        }
        return switch (mixinClassName.split("\\.")[4]) {
            case "spongeforge" -> Loader.isModLoaded("spongeforge");
            case "rustic" -> Loader.isModLoaded("rustic");
            case "fairylights" -> Loader.isModLoaded("fairylights");
            case "locks" -> Loader.isModLoaded("locks");
            case "effortlessbuilding" -> Loader.isModLoaded("effortlessbuilding");
            case "malisiscore" -> Loader.isModLoaded("malisiscore");
            case "expandedheight" -> Loader.isModLoaded("expandedheight");
            default -> true;
        };
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}
}
