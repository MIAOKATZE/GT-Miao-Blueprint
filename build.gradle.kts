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
// A complete replacement variant, never an addon to the ordinary Core jar.
val testlabSourceSet = sourceSets.create("testlab") {
    compileClasspath += sourceSets.main.get().output + sourceSets.main.get().compileClasspath
    runtimeClasspath += output + compileClasspath + sourceSets.main.get().runtimeClasspath
}
configurations.named(testlabSourceSet.implementationConfigurationName) { extendsFrom(configurations.implementation.get()) }
configurations.named(testlabSourceSet.compileOnlyConfigurationName) { extendsFrom(configurations.compileOnly.get()) }
configurations.named(testlabSourceSet.annotationProcessorConfigurationName) { extendsFrom(configurations.annotationProcessor.get()) }
sourceSets.test {
    compileClasspath += testlabSourceSet.output
    runtimeClasspath += testlabSourceSet.output
}
val testlabJar = tasks.register<Jar>("testlabJar") {
    group = "build"
    description = "Complete opt-in testlab replacement; do not install alongside the ordinary jar."
    archiveClassifier.set("testlab-dev")
    with(tasks.jar.get())
    from(testlabSourceSet.output)
    manifest.from(tasks.jar.get().manifest)
    manifest.attributes(
        "Miaokatze-Testlab-Variant" to "replacement",
        "FMLCorePlugin" to "com.miaokatze.gtmb.testlab.world.GtmbFormedCenterWorldEarlyMixinLoader",
        "FMLCorePluginContainsFMLMod" to "true",
        "ForceLoadAsMod" to "true"
    )
}
// RFG 2.x creates and fully configures this task through its reobf<JarTaskName> rule.
tasks.named<com.gtnewhorizons.retrofuturagradle.mcp.ReobfuscatedJar>("reobfTestlabJar") {
    archiveClassifier.set("testlab")
    referenceClasspath.from(testlabSourceSet.compileClasspath)
    val productionReobf = tasks.named<com.gtnewhorizons.retrofuturagradle.mcp.ReobfuscatedJar>("reobfJar")
    extraSrgFiles.from(productionReobf.map { it.extraSrgFiles })
    extraSrgEntries.addAll(productionReobf.flatMap { it.extraSrgEntries })
}

tasks.withType<Test>().configureEach {
    useJUnitPlatform()
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
    failOnNoDiscoveredTests = false
    include("**/*Test.class")
    exclude("**/HologramRegressionTest*.class")
}

val hologramTestClasspath = sourceSets.getByName("test").runtimeClasspath +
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
    "runConstructionSoundRegression" to "com.miaokatze.gtmb.hologram.HologramConstructionSoundRegression",
    "runNativeSiteSnapshotRegression" to "com.miaokatze.gtmb.hologram.HologramNativeSiteSnapshotRegression",
    "runNativeTopologyRegression" to "com.miaokatze.gtmb.hologram.HologramNativeTopologyRegression",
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

// Exercise the shipped SRG ABI: development classpaths cannot witness inherited MCP-name gaps.
abstract class ReleaseGuiBridgeArguments : CommandLineArgumentProvider {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val normalJar: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val srgRuntime: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val forgeRuntime: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val muiRuntime: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val coreRuntime: RegularFileProperty

    override fun asArguments(): Iterable<String> = listOf(
        normalJar.get().asFile.absolutePath,
        srgRuntime.get().asFile.absolutePath,
        forgeRuntime.get().asFile.absolutePath,
        muiRuntime.get().asFile.absolutePath,
        coreRuntime.get().asFile.absolutePath
    )
}

val releaseGuiBridgeAsm = configurations.detachedConfiguration(dependencies.create("org.ow2.asm:asm:9.8"))
val releaseGuiMuiRuntime = configurations.detachedConfiguration(
    dependencies.create("com.github.GTNewHorizons:ModularUI2:${packVersion("ModularUI2")}")
).apply { isTransitive = false }
// Use the SRG sibling of the exact Core dev dependency, including explicit candidate builds.
val releaseGuiCore = extra["gtmbCoreArtifact"]!!
val releaseGuiCoreRuntime = if (releaseGuiCore is File) {
    files(releaseGuiCore.resolveSibling(releaseGuiCore.name.removeSuffix("-dev.jar") + ".jar"))
} else {
    configurations.detachedConfiguration(dependencies.create(releaseGuiCore.toString().removeSuffix(":dev")))
        .apply { isTransitive = false }
}
val releaseGuiNormalJar = tasks.named<com.gtnewhorizons.retrofuturagradle.mcp.ReobfuscatedJar>("reobfJar").flatMap { it.archiveFile }
val releaseGuiSrgRuntime = layout.buildDirectory.file("rfg/srg_merged_minecraft.jar")
val releaseGuiForgeRuntime = layout.buildDirectory.file("rfg/recompiled_minecraft-1.7.10.jar")
tasks.register<JavaExec>("runReleaseGuiBridgeTest") {
    group = "verification"
    systemProperty("gtmb.fixture.mui2Version", packVersion("ModularUI2").substringBefore("-1.7.10"))
    description = "Verifies the normal projector UI ABI against the pinned normal MUI2 and SRG runtimes."
    dependsOn("reobfJar", "compileTestJava")
    mainClass = "com.miaokatze.gtmb.client.hologram.HologramV016ReleaseGuiBridgeProbe"
    // No main output/development engine is available to the isolated target loader.
    classpath = sourceSets.getByName("test").output + releaseGuiBridgeAsm
    argumentProviders.add(objects.newInstance(ReleaseGuiBridgeArguments::class.java).apply {
        normalJar.set(releaseGuiNormalJar)
        srgRuntime.set(releaseGuiSrgRuntime)
        forgeRuntime.set(releaseGuiForgeRuntime)
        muiRuntime.set(layout.file(providers.provider { releaseGuiMuiRuntime.singleFile }))
        coreRuntime.set(layout.file(releaseGuiCoreRuntime.elements.map { it.single().asFile }))
    })
}
tasks.named("check") { dependsOn("runReleaseGuiBridgeTest") }

val hologramCoexistence = providers.gradleProperty("hologramCoexistence").isPresent
val hologramExtendedCompatibility = providers.gradleProperty("hologramExtendedCompatibility").isPresent
val hologramAeDeepCompatibility = providers.gradleProperty("hologramAeDeepCompatibility").isPresent
if (hologramAeDeepCompatibility) {
    require(listOf("hologramSmoke", "hologramCoexistence", "hologramClientSmoke", "hologramInteractionServer", "hologramInteractionClient")
        .any { providers.gradleProperty(it).isPresent }) {
        "-PhologramAeDeepCompatibility requires a hologram smoke/interaction run property."
    }
    extensions.configure<com.gtnewhorizons.retrofuturagradle.MinecraftExtension>("minecraft") {
        if (providers.gradleProperty("hologramClientSmoke").isPresent)
            extraRunJvmArguments.add("-Dgtmb.hologram.aeClientSmoke=true")
        if (providers.gradleProperty("hologramInteractionServer").isPresent || providers.gradleProperty("hologramInteractionClient").isPresent)
            extraRunJvmArguments.add("-Dgtmb.hologram.aeRealInteractionSmoke=true")
    }
}
if (hologramExtendedCompatibility) {
    require(listOf(
        "hologramSmoke", "hologramCompatibilitySmoke", "hologramCoexistence", "hologramClientSmoke",
        "hologramInteractionServer", "hologramInteractionClient"
    ).any { providers.gradleProperty(it).isPresent }) {
        "-PhologramExtendedCompatibility requires a hologram smoke/interaction run property."
    }
    extensions.configure<com.gtnewhorizons.retrofuturagradle.MinecraftExtension>("minecraft") {
        extraRunJvmArguments.add("-Dgtmb.hologram.extendedCompatibilitySmoke=true")
    }
}
val smokeRoot = layout.buildDirectory.dir(if (hologramCoexistence) "hologram-coexistence/smoke" else "hologram-smoke")
val interactionRoot = layout.buildDirectory.dir(if (hologramCoexistence) "hologram-coexistence/interaction" else "hologram-interaction")
if (providers.gradleProperty("hologramLibrarySocketSmoke").isPresent) {
    require(providers.gradleProperty("hologramInteractionServer").isPresent ||
        providers.gradleProperty("hologramInteractionClient").isPresent) {
        "-PhologramLibrarySocketSmoke requires an interaction server or client run."
    }
    extensions.configure<com.gtnewhorizons.retrofuturagradle.MinecraftExtension>("minecraft") {
        extraRunJvmArguments.add("-Dgtmb.hologram.librarySocketSmoke=true")
        extraRunJvmArguments.add("-Dgtmb.hologram.libraryReceiptDir=" + interactionRoot.get().dir("receipts").asFile.absolutePath)
    }
}
val hologramReferenceServer = providers.gradleProperty("hologramReferenceServer").isPresent
val hologramReferenceClient = providers.gradleProperty("hologramReferenceClient").isPresent
val referenceRoot = layout.buildDirectory.dir("hologram-reference")
if (hologramReferenceServer || hologramReferenceClient) {
    require(!(hologramReferenceServer && hologramReferenceClient) && !hologramCoexistence &&
        !hologramExtendedCompatibility && !hologramAeDeepCompatibility &&
        listOf("hologramSmoke", "hologramCompatibilitySmoke", "hologramClientSmoke", "hologramInteractionServer",
            "hologramInteractionClient").none { providers.gradleProperty(it).isPresent }) {
        "Machine reference capture must run alone in its dedicated profile."
    }
    extensions.configure<com.gtnewhorizons.retrofuturagradle.MinecraftExtension>("minecraft") {
        extraRunJvmArguments.add(if (hologramReferenceServer) "-Dgtmb.hologram.referenceServer=true"
            else "-Dgtmb.hologram.referenceClient=true")
        extraRunJvmArguments.add("-Dgtmb.hologram.referenceStateDir=" + referenceRoot.get().dir("server").asFile.absolutePath)
    }
    tasks.named<JavaExec>(if (hologramReferenceServer) "runServer" else "runClient") {
        dependsOn("compileTestJava")
        classpath += sourceSets["test"].output
        workingDir(referenceRoot.map { it.dir(if (hologramReferenceServer) "server" else "client") })
        if (hologramReferenceClient) args("--width", "1400", "--height", "1100")
    }
}

if (hologramCoexistence) {
    extensions.configure<com.gtnewhorizons.retrofuturagradle.MinecraftExtension>("minecraft") {
        extraRunJvmArguments.add("-Dgtmb.hologram.coexistSmoke=true")
    }
}

if (providers.gradleProperty("hologramSmoke").isPresent ||
    hologramCoexistence && !providers.gradleProperty("hologramInteractionServer").isPresent &&
    !providers.gradleProperty("hologramInteractionClient").isPresent &&
    !providers.gradleProperty("hologramClientSmoke").isPresent) {
    extensions.configure<com.gtnewhorizons.retrofuturagradle.MinecraftExtension>("minecraft") {
        extraRunJvmArguments.add("-Dgtmb.hologram.smoketest=true")
    }
    tasks.named<JavaExec>("runServer") {
        dependsOn("compileTestJava")
        classpath += sourceSets["test"].output
        workingDir(smokeRoot.map { it.dir("server") })
    }
}

if (providers.gradleProperty("hologramCompatibilitySmoke").isPresent) {
    extensions.configure<com.gtnewhorizons.retrofuturagradle.MinecraftExtension>("minecraft") {
        extraRunJvmArguments.add("-Dgtmb.hologram.compatibilitySmoke=true")
    }
    tasks.named<JavaExec>("runServer") {
        workingDir(layout.buildDirectory.dir("hologram-compat/server"))
    }
}

if (providers.gradleProperty("hologramClientSmoke").isPresent) {
    extensions.configure<com.gtnewhorizons.retrofuturagradle.MinecraftExtension>("minecraft") {
        extraRunJvmArguments.add("-Dgtmb.hologram.clientSmoke=true")
        extraRunJvmArguments.add("-Dgtmb.hologram.clientState=" + smokeRoot.get().file("server/hologram-client-state.nbt").asFile.absolutePath)
    }
    tasks.named<JavaExec>("runClient") {
        if (hologramAeDeepCompatibility) {
            dependsOn("compileTestJava")
            classpath += sourceSets["test"].output
        }
        workingDir(smokeRoot.map { it.dir("client") })
        args("--width", "1100", "--height", "800")
    }
}

if (providers.gradleProperty("hologramInteractionServer").isPresent) {
    extensions.configure<com.gtnewhorizons.retrofuturagradle.MinecraftExtension>("minecraft") {
        extraRunJvmArguments.add("-Dgtmb.hologram.interactionServer=true")
        extraRunJvmArguments.add("-Dgtmb.hologram.interactionReceiptDir=" + interactionRoot.get().dir("receipts").asFile.absolutePath)
    }
    tasks.named<JavaExec>("runServer") {
        workingDir(interactionRoot.map { it.dir("server") })
    }
}

if (providers.gradleProperty("hologramInteractionClient").isPresent) {
    extensions.configure<com.gtnewhorizons.retrofuturagradle.MinecraftExtension>("minecraft") {
        extraRunJvmArguments.add("-Dgtmb.hologram.realInteractionSmoke=true")
        extraRunJvmArguments.add("-Dgtmb.hologram.renderDiagnostics=true")
        extraRunJvmArguments.add("-Dgtmb.hologram.interactionAddress=127.0.0.1:25581")
        extraRunJvmArguments.add("-Dgtmb.hologram.interactionReceiptDir=" + interactionRoot.get().dir("receipts").asFile.absolutePath)
    }
    tasks.named<JavaExec>("runClient") {
        workingDir(interactionRoot.map { it.dir("client") })
        args("--width", "1280", "--height", "800")
    }
}

// Existing isolated development profiles can see the same opt-in implementation classes.
if (providers.gradlePropertiesPrefixedBy("hologram").get().isNotEmpty() || providers.gradleProperty("testlab").isPresent) {
    tasks.withType<JavaExec>().matching { it.name == "runClient" || it.name == "runServer" }.configureEach {
        dependsOn(testlabSourceSet.classesTaskName)
        classpath += testlabSourceSet.output
    }
}

val testlabSourceCommit = providers.exec { commandLine("git", "rev-parse", "HEAD") }.standardOutput.asText.map { it.trim() }
val testlabSourceDirty = providers.exec { commandLine("git", "status", "--porcelain", "--untracked-files=normal") }.standardOutput.asText.map { it.isNotBlank().toString() }
tasks.withType<Jar>().configureEach {
    manifest.attributes("Miaokatze-Source-Commit" to testlabSourceCommit.get(), "Miaokatze-Source-Dirty" to testlabSourceDirty.get())
}
if (providers.gradleProperty("skipTestlabJar").orNull?.toBoolean() != true) {
    tasks.named("assemble") { dependsOn("reobfTestlabJar") }
}

tasks.register<JavaExec>("runTestlabContracts") {
    group = "verification"
    dependsOn("compileTestJava")
    mainClass = "com.miaokatze.gtmb.testlab.TestLabContracts"
    classpath = tasks.named<JavaExec>("runHologramTest").get().classpath
    val scratchDir = layout.buildDirectory.dir("testlab-contracts")
    workingDir(scratchDir)
    doFirst { scratchDir.get().asFile.mkdirs() }
}
val compileProductionTestlabIsolation = tasks.register<JavaCompile>("compileProductionTestlabIsolation") {
    source("src/test/java/com/miaokatze/gtmb/client/hologram/HologramProductionTestlabIsolation.java")
    classpath = sourceSets.main.get().output + sourceSets.main.get().compileClasspath
    destinationDirectory.set(layout.buildDirectory.dir("classes/java/productionTestlabIsolation"))
    options.annotationProcessorPath = tasks.compileJava.get().options.annotationProcessorPath
    options.isFork = tasks.compileJava.get().options.isFork
    options.forkOptions.jvmArgs = tasks.compileJava.get().options.forkOptions.jvmArgs
    sourceCompatibility = "8"
    targetCompatibility = "8"
    options.encoding = "UTF-8"
}
tasks.register<JavaExec>("runProductionTestlabIsolation") {
    group = "verification"
    dependsOn(compileProductionTestlabIsolation)
    mainClass = "com.miaokatze.gtmb.client.hologram.HologramProductionTestlabIsolation"
    // Materialize file paths so filtering the optional output also removes its task dependencies.
    classpath = files(
        listOf(compileProductionTestlabIsolation.get().destinationDirectory.get().asFile) +
            tasks.named<JavaExec>("runHologramTest").get().classpath.files.filter { it !in testlabSourceSet.output.files && it !in sourceSets.test.get().output.files }
    )
}

tasks.named("check") { dependsOn("runTestlabContracts", "runProductionTestlabIsolation") }

// Package and verify the project-specific code and independent-asset licenses.
apply(from = "gradle/licensing.gradle.kts")

// Standalone data codec: no Minecraft bootstrap or testlab renderer is needed.
tasks.register<JavaExec>("runNativeBlueprintCodecTest") {
    group = "verification"
    mainClass = "com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintCodecRegression"
    classpath = sourceSets.test.get().runtimeClasspath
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

tasks.named<JavaExec>("runLittleTilesCompatibilityRegression") {
    classpath += configurations.detachedConfiguration(
        dependencies.create("com.github.GTNewHorizons:LittleTiles:${packVersion("LittleTiles")}:dev")
    ).apply { isTransitive = false }
}
