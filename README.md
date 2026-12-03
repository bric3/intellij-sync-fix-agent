# IntelliJ Gradle sync fix agent

This Java agent uses the JDK Class-File API (`java.lang.classfile`) to apply two IntelliJ IDEA fixes at class load time.

- [IJPL-263540](https://youtrack.jetbrains.com/issue/IJPL-263540) compares library roots by library ID and root type. IDEA can skip indexing unchanged roots on Gradle reloads. In `dd-trace-java`, this eliminated a repeat scan of about five million JAR entries. [Upstream PR #3787](https://github.com/JetBrains/intellij-community/pull/3787)
- [KTIJ-41326](https://youtrack.jetbrains.com/issue/KTIJ-41326) indexes project libraries by name once per Kotlin Gradle import. This avoids rebuilding the library table array for every lookup. In `dd-trace-java`, Kotlin post-import time fell from about 11 seconds to 52-142 ms. [Upstream PR #3788](https://github.com/JetBrains/intellij-community/pull/3788)

With both fixes, median warm reloads in `dd-trace-java` fell from 45.9 to 22.5 seconds after a dependency edit and from 78.0 to 51.6 seconds after a `buildSrc` edit.

## Install

Use JDK 25 and run the Gradle Wrapper.

```sh
./gradlew install
```

On macOS this looks for `IntelliJ IDEA.app` in `~/Applications` and `/Applications`. For other locations, including Toolbox, pass `-PideaHome="/path/to/idea"`. On Windows, use `gradlew.bat`.

The installer checks both fixes against IDEA's installed classes, copies the JAR beside the custom VM options file, and adds or updates its `-javaagent` option. It backs up changed options to `<filename>.bak`. If IDEA uses a custom options path, pass `-PideaVmOptions="/path/to/custom.vmoptions"` or set `IDEA_VM_OPTIONS`.

Restart IDEA with JBR 25 or newer. After a Gradle reload, look for `[intellij-sync-fix]` messages in `idea.log` or the launcher output. Both fixes were verified on IDEA `IU-263.8311.100`.

## Build and verify

`./gradlew build` produces `build/libs/intellij-sync-fix-agent.jar` and runs the installer checks. It requires neither IDEA sources nor an IDEA installation. Add `-PideaHome="/path/to/idea"` to check bytecode compatibility. To build just the JAR, run `./gradlew assemble`.

## Roll back

Remove the agent's `-javaagent` line in **Help > Edit Custom VM Options** and restart IDEA. If IDEA fails to start, edit the [custom VM options file](https://www.jetbrains.com/help/idea/tuning-the-ide.html#locate-the-jvm-options-file) directly. A startup bytecode mismatch disables both fixes. A mismatch during class loading disables pending fixes. Restarting clears any fix already applied in memory.

Licensed under [MPL 2.0](LICENSE).
