package io.github.bric3.idea.syncfix;

import groovy.json.JsonSlurper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public final class Installer {
    static final String AGENT_JAR = "intellij-sync-fix-agent.jar";

    private Installer() {}

    public static void main(String[] args) throws IOException {
        Path home = args[1].isBlank() ? findIdea() : Path.of(args[1]);
        Path contents = home.resolve("Contents");
        home = (Files.isDirectory(contents) ? contents : home).toRealPath();
        Map<?, ?> product = readProduct(home);
        Path options = args[2].isBlank()
                ? defaultOptions(product, System.getProperty("os.name"), Path.of(System.getProperty("user.home")), System.getenv())
                : Path.of(args[2]).toAbsolutePath().normalize();

        SyncFixAgent.prepare(home);
        install(Path.of(args[0]), home, product, options);
        System.out.println("Updated " + options + ". Restart IntelliJ IDEA to enable both fixes.");
    }

    private static Path findIdea() throws IOException {
        for (Path path : List.of(Path.of(System.getProperty("user.home"), "Applications/IntelliJ IDEA.app"),
                Path.of("/Applications/IntelliJ IDEA.app"))) {
            if (Files.isDirectory(path)) return path;
        }
        throw new IOException("Supply the IntelliJ IDEA installation with -PideaHome=/path/to/idea");
    }

    static Map<?, ?> readProduct(Path home) throws IOException {
        Path info = home.resolve("Resources/product-info.json");
        if (!Files.isRegularFile(info)) info = home.resolve("product-info.json");
        var product = (Map<?, ?>) new JsonSlurper().parse(info.toFile(), "UTF-8");
        if (!List.of("IU", "IC").contains(product.get("productCode"))) {
            throw new IOException("Only IntelliJ IDEA (IU or IC) is supported: " + home);
        }
        return product;
    }

    static Path defaultOptions(Map<?, ?> product, String os, Path userHome, Map<String, String> env) throws IOException {
        String selector = (String) product.get("dataDirectoryName");
        if (selector == null || !selector.matches("(?:IntelliJIdea|IdeaIC)[A-Za-z0-9._-]+")) {
            throw new IOException("Unexpected IDEA dataDirectoryName: " + selector);
        }
        Path base;
        String name;
        if (os.startsWith("Mac")) {
            base = userHome.resolve("Library/Application Support");
            name = "idea.vmoptions";
        } else if (os.startsWith("Windows")) {
            base = Path.of(env.getOrDefault("APPDATA", userHome.resolve("AppData/Roaming").toString()));
            name = "idea64.exe.vmoptions";
        } else if (os.startsWith("Linux")) {
            base = Path.of(env.getOrDefault("XDG_CONFIG_HOME", userHome.resolve(".config").toString()));
            name = "idea64.vmoptions";
        } else {
            throw new IOException("Unsupported operating system: " + os);
        }
        return base.resolve("JetBrains").resolve(selector).resolve(name);
    }

    static void install(Path agent, Path home, Map<?, ?> product, Path options) throws IOException {
        options = options.toAbsolutePath().normalize();
        if (options.toFile().getCanonicalFile().toPath().startsWith(home.toRealPath()) || Files.isSymbolicLink(options)) {
            throw new IOException("Use a custom VM options file outside the IDEA installation: " + options);
        }
        Path installedAgent = options.resolveSibling(AGENT_JAR);
        if (Files.isSymbolicLink(installedAgent)) throw new IOException("Agent destination is a symbolic link: " + installedAgent);

        // A new custom file starts with the launcher's defaults, as in Help > Edit Custom VM Options.
        String vmOptionsName = defaultOptions(product, System.getProperty("os.name"),
                Path.of(System.getProperty("user.home")), System.getenv()).getFileName().toString();
        Path defaults = home.resolve("bin").resolve(vmOptionsName);
        if (!Files.exists(options) && !Files.isRegularFile(defaults)) {
            throw new IOException("Create the file with Help > Edit Custom VM Options first: " + options);
        }
        String original = Files.readString(Files.exists(options) ? options : defaults);
        String updated = updateOptions(original, installedAgent, home);
        Files.createDirectories(options.getParent());
        replaceFile(installedAgent, Files.readAllBytes(agent));
        if (!Files.exists(options) || !original.equals(updated)) {
            if (Files.exists(options)) {
                Files.copy(options, options.resolveSibling(options.getFileName() + ".bak"), StandardCopyOption.REPLACE_EXISTING);
            }
            replaceFile(options, updated.getBytes(StandardCharsets.UTF_8));
        }
    }

    static String updateOptions(String original, Path agent, Path home) {
        var lines = new ArrayList<String>();
        for (String line : original.lines().toList()) {
            String option = line.strip();
            if (option.startsWith("\"") && option.endsWith("\"")) option = option.substring(1, option.length() - 1);
            if (option.startsWith("-javaagent:")) {
                String path = option.substring("-javaagent:".length()).split("=", 2)[0].replace('\\', '/');
                if (path.equals(AGENT_JAR) || path.endsWith("/" + AGENT_JAR)) continue;
            }
            lines.add(line);
        }
        lines.add("-javaagent:" + agent + "=" + home);
        return String.join(original.contains("\r\n") ? "\r\n" : "\n", lines)
                + (original.contains("\r\n") ? "\r\n" : "\n");
    }

    private static void replaceFile(Path target, byte[] bytes) throws IOException {
        Path temporary = Files.createTempFile(target.getParent(), ".sync-fix-", ".tmp");
        try {
            Files.write(temporary, bytes);
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
