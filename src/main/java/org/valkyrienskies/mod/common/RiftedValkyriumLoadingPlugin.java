package org.valkyrienskies.mod.common;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import net.minecraft.launchwrapper.IClassTransformer;
import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin;
import net.minecraftforge.fml.relauncher.IFMLLoadingPlugin.MCVersion;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

@MCVersion("1.12.2")
public class RiftedValkyriumLoadingPlugin implements IFMLLoadingPlugin {
    @Override
    @Nullable
    public String[] getASMTransformerClass() {
        if (System.getProperty("os.name", "").equalsIgnoreCase("Android")
                || System.getProperty("java.vendor", "").toLowerCase(Locale.ROOT).contains("android")
                || System.getenv("ANDROID_ROOT") != null || Files.exists(Path.of("/system/bin/linker64"))
        ) {
            return new String[]{AndroidPhysXTransformer.class.getName()};
        }
        return null;
    }

    @Override
    @Nullable
    public String getModContainerClass() {
        return null;
    }

    @Override
    @Nullable
    public String getSetupClass() {
        return null;
    }

    @Override
    public void injectData(Map<String, Object> map) {}

    @Override
    @Nullable
    public String getAccessTransformerClass() {
        return null;
    }

    public static class AndroidPhysXTransformer implements IClassTransformer {
        @Override
        public byte @Nullable [] transform(String name, @NotNull String transformedName, byte @Nullable [] basicClass) {
            if (basicClass == null || !transformedName.startsWith("org.valkyrienskies.mod.common.physics.physx.")) {
                return basicClass;
            }

            // Android JNI symbols use the physxandroid package throughout the binding API.
            ClassWriter writer = new ClassWriter(0);
            new ClassReader(basicClass).accept(new ClassRemapper(writer, new Remapper(Opcodes.ASM9) {
                @Override
                public @NotNull String map(@NotNull String type) {
                    return type.startsWith("physx/") ? "physxandroid/" + type.substring(6) : type;
                }
            }), 0);
            return writer.toByteArray();
        }
    }
}
