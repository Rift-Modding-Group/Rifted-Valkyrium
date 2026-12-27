package de.fabmax.physxandroid;

import physxandroid.PlatformChecks;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Loads the Android bindings from a mod JAR on a launcher-provided JVM.
 * */
public class Loader {
    private static boolean loaded;

    public static synchronized void load() {
        if (loaded) return;

        String resource = "/jni/arm64-v8a/libPhysXJniBindings_64.so";
        try (InputStream library = Loader.class.getResourceAsStream(resource)) {
            if (library == null) {
                throw new IllegalStateException("Missing PhysX native library " + resource);
            }
            String location = System.getProperty("physxjni.nativeLibLocation", System.getProperty("java.io.tmpdir"));
            Path directory = Files.createTempDirectory(Files.createDirectories(Path.of(location)), "physx-");
            directory.toFile().deleteOnExit();
            Path file = directory.resolve("libPhysXJniBindings_64.so");
            file.toFile().deleteOnExit();
            Files.copy(library, file);
            System.load(file.toAbsolutePath().toString());
            PlatformChecks.setPlatformBit(PlatformChecks.PLATFORM_ANDROID);
            loaded = true;
        }
        catch (IOException exception) {
            throw new UncheckedIOException("Could not extract the Android ARM64 PhysX library", exception);
        }
    }
}
