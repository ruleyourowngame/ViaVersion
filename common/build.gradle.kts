plugins {
    `java-test-fixtures`
}

dependencies {
    testFixturesImplementation(rootProject.libs.guava)
    testFixturesImplementation(rootProject.libs.netty)
    api(projects.viaversionApi)
    api(rootProject.libs.text) {
        exclude("com.google.code.gson", "gson")
        exclude("com.viaversion", "nbt")
    }

    // Note: If manually starting tests doesn't work for you in IJ, change 'Gradle -> Run Tests Using' to 'IntelliJ IDEA'
    testImplementation(rootProject.libs.netty)
    testImplementation(rootProject.libs.guava)
    testImplementation(rootProject.libs.snakeYaml)
    testImplementation(rootProject.libs.bundles.junit)
    testRuntimeOnly(rootProject.libs.platformLauncher)
}

val testNettyVersion = providers.gradleProperty("testNettyVersion")
if (testNettyVersion.isPresent) {
    configurations.named("testRuntimeClasspath") {
        resolutionStrategy.eachDependency {
            if (requested.group == "io.netty" && requested.name == "netty-all") {
                useVersion(testNettyVersion.get())
            }
        }
    }
}

java {
    withJavadocJar()
}

tasks.register<JavaExec>("benchmarkFieldForwarding") {
    group = "verification"
    description = "Measures packet-field transforms, allocation and worst-case CPU"
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.viaversion.viaversion.common.protocol.PacketFieldForwardingBenchmark")
    val version = providers.gradleProperty("benchmarkJavaVersion").getOrElse("25").toInt()
    javaLauncher.set(javaToolchains.launcherFor {
        languageVersion.set(org.gradle.jvm.toolchain.JavaLanguageVersion.of(version))
    })
    jvmArgs("-XX:+UseZGC")
    if (version >= 25) jvmArgs("-XX:+UseCompactObjectHeaders", "--sun-misc-unsafe-memory-access=allow")
    val baseline = providers.gradleProperty("fieldBaselineClasses")
    if (baseline.isPresent) {
        val directory = file(baseline.get())
        require(directory.resolve("com/viaversion/viaversion/protocol/packet/PacketWrapperImpl.class").isFile) {
            "fieldBaselineClasses must contain the compiled baseline production classes"
        }
        classpath = files(directory) + classpath
    }
}

tasks.register<JavaExec>("benchmarkPipelineLinks") {
    group = "verification"
    description = "Measures predecessor context lookups with and without public name snapshots"
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.viaversion.viaversion.util.PipelineLookupBenchmark")
}

tasks.register<JavaExec>("benchmarkAdaptiveFields") {
    group = "verification"
    description = "Measures particle-shaped field storage and common float reads"
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.viaversion.viaversion.common.protocol.AdaptiveFieldAllocationBenchmark")
}

tasks.register<JavaExec>("benchmarkUniformPalette") {
    group = "verification"
    description = "Measures allocations for fresh uniform chunk palettes across protocol remaps"
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.viaversion.viaversion.api.type.types.chunk.UniformPaletteAllocationBenchmark")
}

tasks.register<JavaExec>("benchmarkItemHashing") {
    group = "verification"
    description = "Measures allocations for item and data component hashing on clientbound inventory paths"
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.viaversion.viaversion.common.hash.ItemHashAllocationBenchmark")
}

tasks.register<JavaExec>("benchmarkModernTranslation") {
    group = "verification"
    description = "Measures entity data, 1.8 chunk, packet buffer and packet type allocation on modern-to-old translation"
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.viaversion.viaversion.common.protocol.ModernTranslationAllocationBenchmark")
    val version = providers.gradleProperty("benchmarkJavaVersion").getOrElse("25").toInt()
    javaLauncher.set(javaToolchains.launcherFor {
        languageVersion.set(org.gradle.jvm.toolchain.JavaLanguageVersion.of(version))
    })
    if (version >= 25) jvmArgs("-XX:+UseCompactObjectHeaders", "--sun-misc-unsafe-memory-access=allow")
    // Extra JVM arguments separated by spaces, e.g. a CompileCommand modelling a call production does not inline
    providers.gradleProperty("benchmarkJvmArgs").orNull?.let { jvmArgs(it.split(" ")) }
    // Comma-separated production class directories of a baseline build, put ahead of this build's classes
    val baseline = providers.gradleProperty("modernBaselineClasses")
    if (baseline.isPresent) {
        classpath = files(baseline.get().split(",")) + classpath
    }
}

tasks.named<Jar>("sourcesJar") {
    from(project(":viaversion-api").sourceSets.main.get().allSource)
}

// Task to quickly test/debug code changes using https://github.com/ViaVersion/ViaProxy
// For further instructions see the ViaProxy repository README
val prepareViaProxyFiles = tasks.register<Copy>("prepareViaProxyFiles") {
    description = "Prepares the ViaProxy run dir for the runViaProxy task"
    dependsOn(project.tasks.shadowJar)

    from(project.tasks.shadowJar.map { it.archiveFile.get().asFile })
    into(layout.projectDirectory.dir("run/jars"))

    val projectName = project.name
    rename { "${projectName}.jar" }
}

val cleanupViaProxyFiles = tasks.register<Delete>("cleanupViaProxyFiles") {
    description = "Deletes ViaProxy logs and the compiled project jar from its jars dir"
    delete(
        layout.projectDirectory.file("run/jars/${project.name}.jar"),
        layout.projectDirectory.dir("run/logs")
    )
}

val viaProxyConfiguration: Configuration = configurations.create("viaProxyConfiguration") {
    dependencies.add(rootProject.libs.viaProxy.get().copy().setTransitive(false))
}

tasks.register<JavaExec>("runViaProxy") {
    description = "Runs ViaProxy locally"
    dependsOn(prepareViaProxyFiles)
    finalizedBy(cleanupViaProxyFiles)

    mainClass.set("net.raphimc.viaproxy.ViaProxy")
    classpath = viaProxyConfiguration
    workingDir = layout.projectDirectory.dir("run").asFile
    jvmArgs = listOf("-DskipUpdateCheck", "-Dviaproxy.gui.autoStart")

    if (System.getProperty("viaproxy.disableBackwardsPlatforms") != null) {
        jvmArgs("-Dviaproxy.enableViaBackwards=false", "-Dviaproxy.enableViaRewind=false")
    }
    if (System.getProperty("viaproxy.disableExtraPlatforms") != null) {
        jvmArgs("-Dviaproxy.enableViaBedrock=false", "-Dviaproxy.enableViaLegacy=false", "-Dviaproxy.enableViaAprilFools=false")
    }
}
