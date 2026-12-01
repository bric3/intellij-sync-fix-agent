package io.github.bric3.idea.syncfix;

import java.io.IOException;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.ProtectionDomain;
import java.util.Arrays;
import java.util.Map;
import java.util.jar.JarFile;

public final class SyncFixAgent {
    static final String INDEX_DATA = "com/intellij/workspaceModel/core/fileIndex/impl/LibraryRootFileSetData";
    static final String SOURCE_DATA = "com/intellij/workspaceModel/core/fileIndex/impl/LibrarySourceRootFileSetData";
    static final String KOTLIN_SERVICE =
            "org/jetbrains/kotlin/idea/gradleJava/configuration/KotlinGradleLibraryDataService";
    static final String INDEX_JAR = "lib/intellij.platform.projectModel.impl.jar";
    static final String KOTLIN_JAR = "plugins/Kotlin/lib/modules/kotlin.gradle.gradle-java.jar";
    static final String PROVIDER_JAR = "lib/intellij.platform.externalSystem.impl.jar";
    static final String API_JAR = "lib/intellij.platform.externalSystem.jar";
    static final String PROVIDER_CLASS =
            "com/intellij/openapi/externalSystem/service/project/AbstractIdeModifiableModelsProvider";
    static final String API_CLASS = "com/intellij/openapi/externalSystem/util/ExternalSystemApiUtil";

    private SyncFixAgent() {}

    public static void premain(String installation, Instrumentation instrumentation) {
        try {
            if (installation == null || installation.isBlank()) {
                throw new IllegalArgumentException("pass the IntelliJ installation path after '='");
            }
            var patches = prepare(Path.of(installation));
            instrumentation.addTransformer(new GuardedTransformer(patches));
            System.err.println("[intellij-sync-fix] Preflight passed for both fixes");
        }
        catch (IOException | RuntimeException | LinkageError failure) {
            System.err.println("[intellij-sync-fix] Disabled before class loading. " + failure);
        }
    }

    static Map<String, Patch> prepare(Path installation) throws IOException {
        Path home = appHome(installation);
        String runningHome = System.getProperty("idea.home.path");
        if (runningHome != null && !Files.isSameFile(home, appHome(Path.of(runningHome)))) {
            throw new IOException("The supplied installation differs from idea.home.path");
        }
        byte[] index = read(home, INDEX_JAR, INDEX_DATA);
        byte[] source = read(home, INDEX_JAR, SOURCE_DATA);
        byte[] kotlin = read(home, KOTLIN_JAR, KOTLIN_SERVICE);
        LibraryNameLookup.verifyLookupContract(
                read(home, PROVIDER_JAR, PROVIDER_CLASS), read(home, API_JAR, API_CLASS));
        return Map.of(
                INDEX_DATA, new Patch(index, LibraryRootEquality.rewrite(index, source)),
                KOTLIN_SERVICE, new Patch(kotlin, LibraryNameLookup.rewrite(kotlin)));
    }

    private static Path appHome(Path path) {
        Path contents = path.resolve("Contents");
        return Files.isDirectory(contents) ? contents : path;
    }

    private static byte[] read(Path home, String jarPath, String name) throws IOException {
        try (var jar = new JarFile(home.resolve(jarPath).toFile(), false)) {
            var entry = jar.getJarEntry(name + ".class");
            if (entry == null) throw new IOException("Missing class " + name + " in " + jarPath);
            try (var input = jar.getInputStream(entry)) {
                return input.readAllBytes();
            }
        }
    }

    record Patch(byte[] original, byte[] replacement) {}

    static final class GuardedTransformer implements ClassFileTransformer {
        private final Map<String, Patch> patches;
        private boolean disabled;

        GuardedTransformer(Map<String, Patch> patches) {
            this.patches = patches;
        }

        @Override
        public byte[] transform(ClassLoader loader, String name, Class<?> redefining, ProtectionDomain domain, byte[] bytes) {
            Patch patch = name == null ? null : patches.get(name);
            if (patch == null) return null;

            synchronized (this) {
                if (disabled) return null;
                if (redefining != null || !Arrays.equals(patch.original(), bytes)) {
                    disabled = true;
                    System.err.println("[intellij-sync-fix] Class changed at load time. Kept original bytes for "
                            + name + " and disabled pending fixes");
                    return null;
                }
                System.err.println("[intellij-sync-fix] Applied " + name);
                return patch.replacement().clone();
            }
        }
    }
}
