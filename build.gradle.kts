plugins {
    id("com.gtnewhorizons.gtnhconvention")
}

// Shared with dependencies.gradle, including isolated normal-library ABI fixtures.
val gtmbPackVersions = extra["gtmbPackVersions"] as Map<*, *>
fun packVersion(name: String): String = gtmbPackVersions[name] as String

// Blueprint metadata needs the release version independently of the Git-derived build version.
extensions.configure<com.gtnewhorizons.retrofuturagradle.MinecraftExtension>("minecraft") {
    injectedTags.put("RELEASE_VERSION", providers.gradleProperty("RELEASE_VERSION"))
}

// 手写回归由 JavaExec 运行，不通过 JUnit 发现。
tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
    failOnNoDiscoveredTests = false
    include("**/*Test.class")
    exclude("**/HologramRegressionTest*.class")
}

val gtmbTestSources = extensions.getByType<SourceSetContainer>().getByName("test")
val hologramTestClasspath = gtmbTestSources.runtimeClasspath +
    configurations.detachedConfiguration(
        dependencies.create("com.github.GTNewHorizons:NotEnoughItems:${packVersion("NotEnoughItems")}:dev"),
        dependencies.create("com.github.GTNewHorizons:CodeChickenCore:1.4.24:dev"),
        dependencies.create("com.github.GTNewHorizons:ForgeMultipart:${packVersion("ForgeMultipart")}:dev"),
        dependencies.create("org.lwjgl.lwjgl:lwjgl:2.9.4-nightly-20150209"),
        dependencies.create("org.lwjgl.lwjgl:lwjgl_util:2.9.4-nightly-20150209"),
        dependencies.create("com.github.GTNewHorizons:waila:1.19.37:dev"),
        dependencies.create("curse.maven:ic2-242638:2353971"),
        dependencies.create("org.joml:joml:1.10.8"),
        dependencies.create("xyz.wagyourtail.jvmdowngrader:jvmdowngrader-java-api:1.3.5:downgraded-8"),
        dependencies.create("com.github.GTNewHorizons:ForestryMC:4.11.42:dev"),
        dependencies.create("com.github.GTNewHorizons:Nuclear-Control:2.7.17:dev"),
        dependencies.create("curse.maven:minefactory-reloaded-66672:2366150")
    ).apply { isTransitive = false }

// The headless controller fixtures link the same Minecraft / GT tile signatures as the JavaExec suite.
tasks.named<Test>("test") { classpath = hologramTestClasspath }

tasks.register<JavaExec>("runHologramTest") {
    group = "verification"
    description = "Runs independent projector, blueprint, resources, rotation, rendering and packet regressions."
    mainClass = "com.miaokatze.gtmb.hologram.HologramRegressionTest"
    // GT's modern interface fixture needs ASM newer than Forge's bundled ASM 5.
    classpath = configurations.detachedConfiguration(dependencies.create("org.ow2.asm:asm:9.8")) + hologramTestClasspath
    val scratchDir = layout.buildDirectory.dir("hologram-test")
    workingDir(scratchDir)
    doFirst { scratchDir.get().asFile.mkdirs() }
}

// Real Backpack save API fixture; this dependency graph never enters the production jar or runtime.
val backpackMaterialFixture = configurations.detachedConfiguration(
    dependencies.create("com.github.GTNewHorizons:Minecraft-Backpack-Mod:2.6.18-GTNH:dev"),
    dependencies.create("com.github.GTNewHorizons:inventory-tweaks:1.7.1:dev"),
    dependencies.create("net.xonich.mc:NoHotbarNeeded:0.0.6:dev")
).apply { isTransitive = false }
tasks.register<JavaExec>("runBackpackMaterialTest") {
    group = "verification"
    dependsOn("compileTestJava")
    mainClass = "com.miaokatze.gtmb.hologram.HologramBackpackMaterialRegression"
    classpath = backpackMaterialFixture + hologramTestClasspath
    val scratch = layout.buildDirectory.dir("backpack-material-test")
    workingDir(scratch)
    doFirst { scratch.get().asFile.mkdirs() }
}

tasks.named("check") { dependsOn("runHologramTest", "runBackpackMaterialTest") }

// The saved actor and recovery file, never static test state, cross these process boundaries.
val restartStages = listOf("Write", "Resume", "Replay")
restartStages.forEachIndexed { index, stage ->
    tasks.register<JavaExec>("runPrepaidRestart$stage") {
        group = "verification"
        if (index > 0) dependsOn("runPrepaidRestart" + restartStages[index - 1])
        classpath = tasks.named<JavaExec>("runHologramTest").get().classpath
        mainClass = "com.miaokatze.gtmb.hologram.HologramPrepaidRestartRegression"
        args(stage)
        val scratch = layout.buildDirectory.dir("prepaid-restart")
        workingDir(scratch)
        doFirst { scratch.get().asFile.mkdirs() }
    }
}
tasks.named("check") { dependsOn("runPrepaidRestartReplay") }

mapOf(
    "runQuestInjectionRegression" to "com.miaokatze.gtmb.crossmod.bq.QuestInjectionRegression",
    "runHatchBarRegression" to "com.miaokatze.gtmb.client.hologram.HologramHatchBarRegression",
    "runHatchSourcesRegression" to "com.miaokatze.gtmb.hologram.HologramHatchBarSourcesRegression",
    "runHatchTrayRegression" to "com.miaokatze.gtmb.client.hologram.HologramHatchTrayTest",
    "runConstructionSoundRegression" to "com.miaokatze.gtmb.hologram.HologramConstructionSoundRegression",
    "runNativeSiteSnapshotRegression" to "com.miaokatze.gtmb.hologram.HologramNativeSiteSnapshotRegression",
    "runNativeTopologyRegression" to "com.miaokatze.gtmb.hologram.HologramNativeTopologyRegression",
    "runPaletteDetailRegression" to "com.miaokatze.gtmb.client.hologram.HologramPaletteDetailRegression",
    "runCompactViewportRegression" to "com.miaokatze.gtmb.client.hologram.HologramCompactViewportRegression",
    "runProjectorLocalizationTest" to "com.miaokatze.gtmb.client.hologram.HologramProjectorLocalizationRegression",
    "runUnsavedPlacementRegression" to "com.miaokatze.gtmb.hologram.HologramUnsavedPlacementRegression",
    "runAttachmentSnapshotRegression" to "com.miaokatze.gtmb.hologram.HologramAttachmentSnapshotRegression",
    "runCookingCompatibilityTest" to "com.miaokatze.gtmb.compat.cookingforblockheads.CookingForBlockheadsRegression",
    "runCookingModelTest" to "com.miaokatze.gtmb.client.compat.cookingforblockheads.CookingForBlockheadsModelRegression",
    "runBotaniaModelTest" to "com.miaokatze.gtmb.client.compat.botania.BotaniaModelRegression",
    "runFloodLightsModelTest" to "com.miaokatze.gtmb.client.compat.floodlights.FloodLightsModelRegression",
    "runStorageDrawersModelTest" to "com.miaokatze.gtmb.client.compat.storagedrawers.StorageDrawersModelRegression",
    "runInvisibleModelTest" to "com.miaokatze.gtmb.client.hologram.NativeInvisibleRegression",
    "runStorageCompatibilityTest" to "com.miaokatze.gtmb.hologram.StorageContainerCompatibilityRegression",
    "runMeOutputDisplayTest" to "com.miaokatze.gtmb.client.hologram.HologramMeOutputDisplayRegression",
    "runStockFacingDispatchTest" to "com.miaokatze.gtmb.client.hologram.HologramStockFacingDispatchRegression",
    "runLiveControllerSiteTest" to "com.miaokatze.gtmb.hologram.HologramLiveControllerSiteRegression",
    "runDistantSiteExitRegression" to "com.miaokatze.gtmb.client.hologram.HologramLockedProjectionLifetimeTest",
    "runCarriedMaterialTest" to "com.miaokatze.gtmb.hologram.HologramMaterialStockRegression",
    "runControllerSelectionRegression" to "com.miaokatze.gtmb.hologram.HologramControllerSelectionRegression",
    "runAssemblyWireRegression" to "com.miaokatze.gtmb.hologram.HologramAssemblyWireRegression",
    "runMaterialNamesTest" to "com.miaokatze.gtmb.client.hologram.HologramMaterialNamesRegression",
    "runNativeFirstSaveTest" to "com.miaokatze.gtmb.client.hologram.HologramNativeViewportRegression",
    "runNativeLibraryConversionTest" to "com.miaokatze.gtmb.client.hologram.HologramLibraryNativeConversionRegression",
    "runNativeRendererReleaseTest" to "com.miaokatze.gtmb.client.hologram.HologramNativeRendererReleaseRegression",
    "runProjectionDiscardUiRegression" to "com.miaokatze.gtmb.client.hologram.HologramLibraryAdminUiRegression",
    "runPlacementReviewContextRegression" to "com.miaokatze.gtmb.client.hologram.HologramPlacementReviewContextRegression",
    "runEnderIoCapabilitiesRegression" to "com.miaokatze.gtmb.hologram.HologramEnderIoCapabilitiesRegression",
    "runBwMaterialCompatibilityRegression" to "com.miaokatze.gtmb.hologram.HologramBwMaterialCompatibilityRegression",
    "runAeTerminalCapabilitiesRegression" to "com.miaokatze.gtmb.hologram.HologramAeTerminalCapabilitiesRegression",
    "runLittleTilesCompatibilityRegression" to "com.miaokatze.gtmb.hologram.HologramLittleTilesCompatibilityRegression"
).forEach { (taskName, entryPoint) ->
    tasks.register<JavaExec>(taskName) {
        group = "verification"
        mainClass = entryPoint
        classpath = tasks.named<JavaExec>("runHologramTest").get().classpath
        val scratchDir = layout.buildDirectory.dir(taskName)
        workingDir(scratchDir)
        doFirst { scratchDir.get().asFile.mkdirs() }
    }
    tasks.named("check") { dependsOn(taskName) }
}

tasks.register<JavaExec>("runLargeLiteralCaptureRegression") {
    group = "verification"
    mainClass = "com.miaokatze.gtmb.hologram.HologramLargeLiteralCaptureRegression"
    classpath = tasks.named<JavaExec>("runHologramTest").get().classpath
    val scratchDir = layout.buildDirectory.dir("runLargeLiteralCaptureRegression")
    workingDir(scratchDir)
    doFirst { scratchDir.get().asFile.mkdirs() }
}

// Uses a separately supplied, SRG→MCP remapped copy of Allen's installed Ztones JAR, only in the fixture JVM.
tasks.register<JavaExec>("runMixedZtonesSavedPlacementRegression") {
    group="verification"
    dependsOn("compileTestJava")
    mainClass="com.miaokatze.gtmb.hologram.HologramMixedZtonesPlacementRegression"
    classpath=tasks.named<JavaExec>("runHologramTest").get().classpath
    providers.gradleProperty("gtmbFixtureZtonesDevJar").orNull?.let { classpath+=files(it) }
    providers.gradleProperty("gtmbFixtureExtraUtilitiesDevJar").orNull?.let {
        classpath+=files(it)
        systemProperty("gtmb.mixedExtraUtilities","true")
    }
    providers.gradleProperty("gtmbFixtureMixedSource").orNull?.let{systemProperty("gtmb.mixedZtonesSource",it)}
    val scratchDir=layout.buildDirectory.dir("runMixedZtonesSavedPlacementRegression")
    workingDir(scratchDir)
    doFirst {check(project.hasProperty("gtmbFixtureZtonesDevJar")&&project.hasProperty("gtmbFixtureMixedSource"))
        scratchDir.get().asFile.mkdirs() }
}

// The unsaved-placement contract exercises the native LittleTiles host, including mixed-material geometry.
tasks.named<JavaExec>("runUnsavedPlacementRegression") {
    classpath += configurations.detachedConfiguration(
        dependencies.create("com.github.GTNewHorizons:LittleTiles:${packVersion("LittleTiles")}:dev")
    ).apply { isTransitive = false }
}

tasks.register<JavaExec>("runSnapshotAeTaskRegression") {
    group = "verification"
    description = "Checks P0a complete AE reports and real test-instrumented decoder calls in an isolated JVM."
    dependsOn("compileTestJava")
    mainClass = "com.miaokatze.gtmb.hologram.HologramSnapshotAeTaskRegression"
    classpath = tasks.named<JavaExec>("runHologramTest").get().classpath
    val scratchDir = layout.buildDirectory.dir("hologram-ae-task-test")
    workingDir(scratchDir)
    doFirst { scratchDir.get().asFile.mkdirs() }
}

tasks.named("check") { dependsOn("runSnapshotAeTaskRegression") }

tasks.register<JavaExec>("runEmptyPayloadRegression") {
    group = "verification"
    description = "Checks task-local empty payload facts, shared budgets and actual strict decoder counts."
    dependsOn("compileTestJava")
    mainClass = "com.miaokatze.gtmb.hologram.HologramEmptyPayloadRegression"
    classpath = tasks.named<JavaExec>("runHologramTest").get().classpath
    val scratchDir = layout.buildDirectory.dir("hologram-empty-payload-test")
    workingDir(scratchDir)
    doFirst { scratchDir.get().asFile.mkdirs() }
}

tasks.named("check") { dependsOn("runEmptyPayloadRegression") }

tasks.register<JavaExec>("runPreviewUvRegression") {
    group = "verification"
    description = "Checks live submission UV snapshots against original getters, including actual getter counts."
    dependsOn("compileTestJava")
    mainClass = "com.miaokatze.gtmb.client.hologram.HologramPreviewUvRegression"
    classpath = tasks.named<JavaExec>("runHologramTest").get().classpath
    val scratchDir = layout.buildDirectory.dir("hologram-preview-uv-test")
    workingDir(scratchDir)
    doFirst { scratchDir.get().asFile.mkdirs() }
}

tasks.named("check") { dependsOn("runPreviewUvRegression") }

tasks.register<JavaExec>("runBlueprintValidationBenchmark") {
    group = "verification"
    description = "Measures production validation reuse at 50k, 100k and 1m streamed cells; not a live-world benchmark."
    dependsOn("compileTestJava")
    mainClass = "com.miaokatze.gtmb.hologram.HologramBlueprintValidationCacheRegression"
    classpath = tasks.named<JavaExec>("runHologramTest").get().classpath
    maxHeapSize = "4g"
    val scratchDir = layout.buildDirectory.dir("hologram-validation-benchmark")
    workingDir(scratchDir)
    doFirst { scratchDir.get().asFile.mkdirs() }
}

// The common service and native adapters need more heap for Checkstyle's complete syntax trees.
tasks.withType<org.gradle.api.plugins.quality.Checkstyle>().configureEach {
    maxHeapSize = "2g"
}

val sourceCommit = providers.exec { commandLine("git", "rev-parse", "HEAD") }.standardOutput.asText.map { it.trim() }
val sourceDirty = providers.exec { commandLine("git", "status", "--porcelain", "--untracked-files=normal") }.standardOutput.asText.map { it.isNotBlank().toString() }
tasks.withType<Jar>().configureEach {
    manifest.attributes("Miaokatze-Source-Commit" to sourceCommit.get(), "Miaokatze-Source-Dirty" to sourceDirty.get())
}
// Package and verify the project-specific code and independent-asset licenses.
apply(from = "gradle/licensing.gradle.kts")

// Standalone data codec: no Minecraft bootstrap is needed.
tasks.register<JavaExec>("runNativeBlueprintCodecTest") {
    group = "verification"
    mainClass = "com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintCodecRegression"
    classpath = gtmbTestSources.runtimeClasspath
    dependsOn(tasks.named("testClasses"))
    systemProperty("java.awt.headless", "true")
}

tasks.register<JavaExec>("runCutPackRegression") {
    group = "verification"
    description = "Exercises CUT, paste, protection and region readback with the pack's real owner-thread chunk index."
    mainClass = "com.miaokatze.gtmb.hologram.HologramCutProtectionRegression"
    classpath = tasks.named<JavaExec>("runHologramTest").get().classpath +
        configurations.detachedConfiguration(dependencies.create("com.github.GTNewHorizons:Hodgepodge:${packVersion("Hodgepodge")}:dev"))
            .apply { isTransitive = false }
    systemProperty("gtmb.fixture.packCut", "true")
    val scratchDir = layout.buildDirectory.dir("runCutPackRegression")
    workingDir(scratchDir)
    doFirst { scratchDir.get().asFile.mkdirs() }
}

// Isolated platform graphs inspect the same production output; none enters compilation.
apply(from = "gradle/gtnh-compatibility.gradle")

tasks.named<JavaExec>("runQuestInjectionRegression") {
    classpath += configurations.detachedConfiguration(
        dependencies.create("com.github.GTNewHorizons:BetterQuesting:${packVersion("BetterQuesting")}:dev")
    ).apply { isTransitive = false }
}

tasks.named<JavaExec>("runLittleTilesCompatibilityRegression") {
    classpath += configurations.detachedConfiguration(
        dependencies.create("com.github.GTNewHorizons:LittleTiles:${packVersion("LittleTiles")}:dev")
    ).apply { isTransitive = false }
}
