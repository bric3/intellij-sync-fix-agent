plugins {
    java
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

tasks.jar {
    from("LICENSE") {
        into("META-INF")
    }
    manifest {
        attributes["Premain-Class"] = "io.github.bric3.idea.syncfix.SyncFixAgent"
    }
}

val ideaHome = providers.gradleProperty("ideaHome")
val installer by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}

dependencies {
    add(installer.implementationConfigurationName, localGroovy())
}

val agentVerification by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output + installer.output + installer.compileClasspath
    runtimeClasspath += sourceSets.main.get().output + installer.output + installer.runtimeClasspath
}

val install by tasks.registering(JavaExec::class) {
    group = "distribution"
    description = "Builds and installs the agent in IntelliJ IDEA's custom VM options."
    classpath = installer.runtimeClasspath
    mainClass = "io.github.bric3.idea.syncfix.Installer"
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(tasks.jar.get().archiveFile.get().asFile.path, ideaHome.orElse("").get(),
            providers.gradleProperty("ideaVmOptions").orElse(providers.environmentVariable("IDEA_VM_OPTIONS")).orElse("").get())
    })
    javaLauncher = javaToolchains.launcherFor(java.toolchain)
    dependsOn(tasks.jar)
}

val verifyInstaller by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Checks IDEA installation, option updates and product isolation in temporary directories."
    classpath = agentVerification.runtimeClasspath
    mainClass = "io.github.bric3.idea.syncfix.InstallerCheck"
    javaLauncher = javaToolchains.launcherFor(java.toolchain)
}

val verifyAgent by tasks.registering(JavaExec::class) {
    group = "verification"
    description = "Checks agent preflight and fallback against the installed IntelliJ classes."
    onlyIf("the IntelliJ installation was supplied") { ideaHome.isPresent }

    classpath = agentVerification.runtimeClasspath
    mainClass = "io.github.bric3.idea.syncfix.AgentCheck"
    argumentProviders.add(CommandLineArgumentProvider { listOf(tasks.jar.get().archiveFile.get().asFile.path, ideaHome.get()) })
    javaLauncher = javaToolchains.launcherFor(java.toolchain)

    dependsOn(tasks.jar)
}

tasks.check {
    dependsOn(verifyAgent, verifyInstaller)
}
