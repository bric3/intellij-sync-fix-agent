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
val ideaVmOptions = providers.gradleProperty("ideaVmOptions").orElse(providers.environmentVariable("IDEA_VM_OPTIONS"))
val agentJar = tasks.jar.flatMap { it.archiveFile }
val mainOutput = sourceSets.main.map { it.output }
val installer = sourceSets.create("installer") {
    compileClasspath = files(compileClasspath, mainOutput)
    runtimeClasspath = files(runtimeClasspath, mainOutput)
}

dependencies {
    add(installer.implementationConfigurationName, localGroovy())
}

val agentVerification = sourceSets.create("agentVerification") {
    compileClasspath = files(compileClasspath, installer.output, installer.compileClasspath)
    runtimeClasspath = files(runtimeClasspath, installer.output, installer.runtimeClasspath)
}

tasks.register<JavaExec>("install") {
    group = "distribution"
    description = "Builds and installs the agent in IntelliJ IDEA's custom VM options."
    classpath = installer.runtimeClasspath
    mainClass = "io.github.bric3.idea.syncfix.Installer"
    val jar = agentJar
    val installation = ideaHome.orElse("")
    val vmOptions = ideaVmOptions.orElse("")
    inputs.file(jar).withPathSensitivity(PathSensitivity.NONE)
    argumentProviders.add(CommandLineArgumentProvider {
        listOf(jar.get().asFile.path, installation.get(), vmOptions.get())
    })
    javaLauncher = javaToolchains.launcherFor(java.toolchain)
}

val verifyInstaller = tasks.register<JavaExec>("verifyInstaller") {
    group = "verification"
    description = "Checks IDEA installation, option updates and product isolation in temporary directories."
    classpath = agentVerification.runtimeClasspath
    mainClass = "io.github.bric3.idea.syncfix.InstallerCheck"
    javaLauncher = javaToolchains.launcherFor(java.toolchain)
}

val verifyAgent = tasks.register<JavaExec>("verifyAgent") {
    group = "verification"
    description = "Checks agent preflight and fallback against the installed IntelliJ classes."
    classpath = agentVerification.runtimeClasspath
    mainClass = "io.github.bric3.idea.syncfix.AgentCheck"
    val jar = agentJar
    val installation = ideaHome
    onlyIf("the IntelliJ installation was supplied") { installation.isPresent }
    inputs.file(jar).withPathSensitivity(PathSensitivity.NONE)
    argumentProviders.add(CommandLineArgumentProvider { listOf(jar.get().asFile.path, installation.get()) })
    javaLauncher = javaToolchains.launcherFor(java.toolchain)
}

tasks.check {
    dependsOn(verifyAgent, verifyInstaller)
}
