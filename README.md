# IntelliJ Gradle sync fix agent

This Java agent applies two IntelliJ IDEA fixes at class load time. It checks the installed platform and Kotlin plugin bytecode against the shapes it knows how to patch. The build number can change as long as those checks pass. Both reproducer projects were verified on `IU-263.8311.100`.

## What the fixes do

- **WorkspaceFileIndex.** Includes the fix proposed in [JetBrains/intellij-community#3787](https://github.com/JetBrains/intellij-community/pull/3787). On Gradle reload, the library-root contributor creates fresh metadata when it re-registers an existing root. IntelliJ used object identity to compare that metadata and scanned unchanged roots again. The agent adds value equality to `LibraryRootFileSetData`, comparing the library ID and the concrete class so binary and source roots stay distinct. In the tracer benchmark this removed the repeat scan of about five million JAR entries. A separate test confirmed that IntelliJ still indexed a newly added JAR.
- **Kotlin Gradle import.** Includes the fix proposed in [JetBrains/intellij-community#3788](https://github.com/JetBrains/intellij-community/pull/3788). `KotlinGradleLibraryDataService.postProcess` calls `findIdeLibrary` for every imported library. Each call enumerates the project library table. The agent builds one name map when the import first needs a lookup. It uses the same effective library name and keeps the first match. On `dd-trace-java` the measured service time fell from about 11 seconds to 52-142 ms.

With both fixes, median warm reloads in an isolated `dd-trace-java` checkout went from 45.9 to 22.5 seconds after a one-JAR dependency edit and from 78.0 to 51.6 seconds after a private Kotlin function edit in `buildSrc`. The agent changes IntelliJ's import and indexing code. Gradle still accounted for 46.1 seconds in the patched `buildSrc` median. [Benchmark and raw timings](../intellij-community/sync-performance-reports/edit-triggered-reloads/README.md)

## Install

Use JDK 25 to build and install the agent:

```sh
./gradlew install
```

On macOS this finds `~/Applications/IntelliJ IDEA.app`, then `/Applications/IntelliJ IDEA.app`. For another location, including Toolbox installations, Linux and Windows, supply the installation directory:

```sh
./gradlew install -PideaHome="/absolute/path/to/IntelliJ IDEA.app"
```

The installer accepts only IntelliJ IDEA (product code `IU` or `IC`) and checks that both bytecode fixes apply before changing files. It copies the agent JAR beside IDEA's custom VM options, then adds or updates its `-javaagent` line. Other JVM options and agents are preserved. An existing options file is backed up as `<filename>.bak` when its contents change. Re-running `install` updates the installed JAR and leaves one flag for this agent. The copy survives `./gradlew clean`.

The default custom VM options locations use the selected installation's configuration directory name:

| OS | Custom VM options |
| --- | --- |
| macOS | `~/Library/Application Support/JetBrains/<version>/idea.vmoptions` |
| Linux | `${XDG_CONFIG_HOME:-~/.config}/JetBrains/<version>/idea64.vmoptions` |
| Windows | `%APPDATA%\JetBrains\<version>\idea64.exe.vmoptions` |

For example, `<version>` is `IntelliJIdea2026.3`. If the file does not exist, the installer copies IDEA's default options first. Installation files remain unchanged. For a custom location, pass `-PideaVmOptions="/absolute/path/to/custom.vmoptions"`, pointing to the file IDEA uses under **Help > Edit Custom VM Options**. The installer also honours `IDEA_VM_OPTIONS`. See [JetBrains' VM options documentation](https://www.jetbrains.com/help/idea/tuning-the-ide.html#configure-jvm-options).

Restart IDEA with JBR 25 or newer. The option applies to all projects in that IDEA version. Open a Gradle project and reload it. Look for `[intellij-sync-fix] Preflight passed for both fixes` and an `Applied` line for each of `LibraryRootFileSetData` and `KotlinGradleLibraryDataService`. The agent writes to standard error. Check `idea.log` or the launcher output.

## Build and verify

```sh
./gradlew build -PideaHome="/absolute/path/to/IntelliJ IDEA.app"
```

The build checks the installer using temporary directories and verifies both rewrites against the selected IDEA installation. It also verifies that the agent accepts a repacked Kotlin class and skips both fixes when the lookup changes. Without `-PideaHome`, the installation-specific agent checks are skipped.

The output is `build/libs/intellij-sync-fix-agent.jar`. The agent has no runtime dependencies. To build the JAR alone, run `./gradlew assemble`. To enable it manually, open **Help > Edit Custom VM Options**, add the following line with absolute paths and restart IDEA. Keep the JAR outside `build/` so cleaning the project cannot remove it.

```text
-javaagent:/absolute/path/to/intellij-sync-fix-agent.jar=/absolute/path/to/IntelliJ IDEA.app
```

## Fallback and risks

- **IDE or plugin update.** Preflight checks the structure and code of the binary and source root classes. It checks the code of Kotlin's `postProcess` and the external-system methods that define library enumeration and name matching. The signatures ignore line numbers, debug metadata and constant-pool layout. The Kotlin check also ignores unrelated methods. If a required class moves or a signature changes, the agent logs `Disabled before class loading` and IDEA proceeds without either fix.
- **Different bytes at load time.** The transformer compares the bytes it receives for each target class with the bytes checked at startup. If they differ, it leaves that class and pending classes alone. An already transformed class remains active in that JVM. A restart is required to clear it.
- **Behavioural regression.** The checks establish that the agent is patching the expected classes. An indexing regression could leave stale results, and a library lookup regression could affect Kotlin library classification. The tests cover a newly added JAR and a large library import. The proposed source patches have yet to be tested in a full IntelliJ source build.
- **Agent JAR moved or unreadable.** The JVM may refuse to start before the agent can run its fallback. Remove the VM option in the config file if the IDE cannot open.

To roll back, remove the `-javaagent` line from the custom VM options and restart IDEA. If IDEA cannot open, edit the custom file directly. The default macOS path for 2026.3 is `~/Library/Application Support/JetBrains/IntelliJIdea2026.3/idea.vmoptions`. The agent rewrites classes in memory and leaves the installation JARs intact.

## Licence

All source code in this repository is licensed under the [Mozilla Public License 2.0](LICENSE).
