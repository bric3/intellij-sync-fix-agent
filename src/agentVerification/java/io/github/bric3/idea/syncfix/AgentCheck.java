package io.github.bric3.idea.syncfix;

import java.io.File;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.constant.ConstantDescs;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

public final class AgentCheck {
    public static void main(String[] args) throws Exception {
        Path agent = Path.of(args[0]);
        Path home = Path.of(args[1]);
        if (Files.isDirectory(home.resolve("Contents"))) home = home.resolve("Contents");
        var patches = SyncFixAgent.prepare(home);
        if (patches.size() != 2) throw new AssertionError("Expected both rewrites");

        var guard = new SyncFixAgent.GuardedTransformer(patches);
        var root = patches.get(SyncFixAgent.INDEX_DATA);
        var kotlin = patches.get(SyncFixAgent.KOTLIN_SERVICE);
        if (!Arrays.equals(root.replacement(), guard.transform(null, SyncFixAgent.INDEX_DATA, null, null, root.original()))) {
            throw new AssertionError("Known class did not get the replacement");
        }
        guard = new SyncFixAgent.GuardedTransformer(patches);
        if (guard.transform(null, SyncFixAgent.KOTLIN_SERVICE, null, null, new byte[0]) != null
                || guard.transform(null, SyncFixAgent.INDEX_DATA, null, null, root.original()) != null) {
            throw new AssertionError("An incompatible runtime class should disable pending rewrites");
        }

        runVm(agent, home, home, true);

        Path changed = Files.createTempDirectory("intellij-sync-fix-changed-");
        for (String file : List.of(SyncFixAgent.INDEX_JAR, SyncFixAgent.PROVIDER_JAR, SyncFixAgent.API_JAR)) {
            Path link = changed.resolve(file);
            Files.createDirectories(link.getParent());
            Files.createSymbolicLink(link, home.resolve(file).toAbsolutePath());
        }

        var repack = ClassFile.of(ClassFile.ConstantPoolSharingOption.NEW_POOL,
                ClassFile.DebugElementsOption.DROP_DEBUG, ClassFile.LineNumbersOption.DROP_LINE_NUMBERS);
        byte[] compatibleKotlin = repack.transformClass(repack.parse(kotlin.original()),
                ClassTransform.endHandler(builder -> builder.withMethodBody(
                        "unrelatedMethod", ConstantDescs.MTD_void, ClassFile.ACC_PRIVATE, code -> code.return_())));
        writeKotlinJar(changed, compatibleKotlin);
        runVm(agent, home, changed, true);

        var classFile = ClassFile.of();
        byte[] changedKotlin = classFile.transformClass(classFile.parse(compatibleKotlin),
                ClassTransform.transformingMethodBodies(method -> method.methodName().equalsString("postProcess"),
                        (code, element) -> {
                            if (element instanceof InvokeInstruction call && call.name().equalsString("findIdeLibrary")) {
                                code.pop2().aconst_null();
                            } else {
                                code.with(element);
                            }
                        }));
        writeKotlinJar(changed, changedKotlin);
        runVm(agent, home, changed, false);
        System.out.println("Both fixes applied with unchanged and repacked classes. Neither loaded after the lookup changed.");
    }

    private static void writeKotlinJar(Path home, byte[] service) throws IOException {
        Path path = home.resolve(SyncFixAgent.KOTLIN_JAR);
        Files.createDirectories(path.getParent());
        try (var jar = new JarOutputStream(Files.newOutputStream(path))) {
            jar.putNextEntry(new JarEntry(SyncFixAgent.KOTLIN_SERVICE + ".class"));
            jar.write(service);
        }
    }

    private static void runVm(Path agent, Path classpathHome, Path probeHome, boolean expectApplied)
            throws IOException, InterruptedException {
        var classpath = new ArrayList<>(List.of(System.getProperty("java.class.path")));
        classpath.add(probeHome.resolve(SyncFixAgent.KOTLIN_JAR).toString());
        for (String relative : List.of("lib", "plugins/Kotlin/lib", "plugins/Kotlin/lib/modules")) {
            classpath.add(classpathHome.resolve(relative + "/*").toString());
        }
        var vm = new ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin/java").toString(),
                "-Xverify:all", "-javaagent:" + agent + "=" + probeHome,
                "-cp", String.join(File.pathSeparator, classpath),
                Probe.class.getName(), Boolean.toString(expectApplied)).inheritIO().start();
        if (vm.waitFor() != 0) throw new AssertionError("Agent launch failed with " + probeHome);
    }

    public static final class Probe {
        public static void main(String[] args) throws Exception {
            boolean patched = Boolean.parseBoolean(args[0]);
            var root = Class.forName(SyncFixAgent.INDEX_DATA.replace('/', '.'));
            var kotlin = Class.forName(SyncFixAgent.KOTLIN_SERVICE.replace('/', '.'));
            boolean hasRootFix = Arrays.stream(root.getDeclaredMethods()).anyMatch(method -> method.getName().equals("equals"));
            boolean hasLookupFix = Arrays.stream(kotlin.getDeclaredMethods())
                    .anyMatch(method -> method.getName().equals("buildLibraryNameIndex"));
            if (hasRootFix != patched || hasLookupFix != patched) {
                throw new AssertionError("Expected both optimisations enabled=" + patched);
            }
            if (patched) {
                var idType = Class.forName("com.intellij.platform.workspace.jps.entities.LibraryId");
                var source = Class.forName(SyncFixAgent.SOURCE_DATA.replace('/', '.'));
                var binaryConstructor = root.getConstructor(idType);
                Object binary = binaryConstructor.newInstance((Object) null);
                Object otherBinary = binaryConstructor.newInstance((Object) null);
                Object sources = source.getConstructor(idType).newInstance((Object) null);
                if (!binary.equals(otherBinary) || binary.hashCode() != otherBinary.hashCode()
                        || binary.equals(sources) || sources.equals(binary)) {
                    throw new AssertionError("Expected equal binary roots and distinct source roots");
                }
            }
        }
    }
}
