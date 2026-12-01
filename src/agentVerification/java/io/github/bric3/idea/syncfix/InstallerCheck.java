package io.github.bric3.idea.syncfix;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.Map;

public final class InstallerCheck {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("sync-fix-installer-");
        try {
            Path home = Files.createDirectories(root.resolve("IntelliJ IDEA/Contents"));
            Path userHome = root.resolve("user");
            Path agent = root.resolve(Installer.AGENT_JAR);
            Files.writeString(agent, "first agent");
            Path info = Files.createDirectories(home.resolve("Resources")).resolve("product-info.json");
            Files.writeString(info, """
                    {"productCode":"IU", "dataDirectoryName":"IntelliJIdea2026.3"}
                    """);
            var product = Installer.readProduct(home);
            Path mac = Installer.defaultOptions(product, "Mac OS X", userHome, Map.of());
            check(mac.equals(userHome.resolve("Library/Application Support/JetBrains/IntelliJIdea2026.3/idea.vmoptions")),
                    "macOS config path");
            check(Installer.defaultOptions(product, "Linux", userHome, Map.of("XDG_CONFIG_HOME", root.resolve("xdg").toString()))
                    .equals(root.resolve("xdg/JetBrains/IntelliJIdea2026.3/idea64.vmoptions")), "Linux XDG config path");
            check(Installer.defaultOptions(product, "Windows 11", userHome, Map.of("APPDATA", root.resolve("roaming").toString()))
                    .equals(root.resolve("roaming/JetBrains/IntelliJIdea2026.3/idea64.exe.vmoptions")), "Windows config path");

            Path options = Installer.defaultOptions(product, System.getProperty("os.name"), userHome, Map.of());
            Path defaults = Files.createDirectories(home.resolve("bin")).resolve(options.getFileName());
            String original = "# Keep my options\r\n-Xmx4g\r\n-javaagent:/other/agent.jar=keep\r\n";
            Files.writeString(defaults, original);
            Installer.install(agent, home, product, options);
            Path installed = options.resolveSibling(Installer.AGENT_JAR);
            String expected = original + "-javaagent:" + installed + "=" + home + "\r\n";
            check(Files.readString(options).equals(expected), "copy defaults, preserve options and add the agent");
            check(Files.readString(installed).equals("first agent"), "copy the agent outside build/");

            Installer.install(agent, home, product, options);
            check(Files.readString(options).equals(expected), "reinstall is idempotent");
            check(!Files.exists(options.resolveSibling(options.getFileName() + ".bak")), "unchanged file needs no backup");

            String stale = original + "-javaagent:/old/" + Installer.AGENT_JAR + "=/old/idea\r\n"
                    + "\"-javaagent:C:\\old\\" + Installer.AGENT_JAR + "=C:\\idea\"\r\n";
            Files.writeString(options, stale);
            Files.writeString(agent, "second agent");
            Installer.install(agent, home, product, options);
            check(Files.readString(options).equals(expected), "replace old paths and remove duplicate flags");
            check(Files.readString(options.resolveSibling(options.getFileName() + ".bak")).equals(stale), "back up custom options");
            check(Files.readString(installed).equals("second agent"), "update installed agent");
            check(Files.readString(defaults).equals(original), "installation defaults are unchanged");

            try {
                Installer.install(agent, home, product, defaults);
                throw new AssertionError("Must reject installation VM options");
            } catch (IOException expectedFailure) {
                check(expectedFailure.getMessage().contains("custom VM options"), "reject installation paths");
            }
            Files.writeString(info, "{\"productCode\":\"PY\", \"dataDirectoryName\":\"PyCharm2026.3\"}");
            try {
                Installer.readProduct(home);
                throw new AssertionError("Must reject other JetBrains products");
            } catch (IOException expectedFailure) {
                check(expectedFailure.getMessage().contains("Only IntelliJ IDEA"), "product isolation");
            }
            System.out.println("Installer checks passed: config paths, preserved options, updates, backups and IDEA-only validation.");
        } finally {
            try (var paths = Files.walk(root)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
