// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.inventory.GuiContainerCreative;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.common.MinecraftForge;

import org.lwjgl.input.Keyboard;

import com.miaokatze.gtmb.client.hologram.HologramMaterialConfirmationDialog.LocalAction;
import com.miaokatze.gtmb.hologram.HologramCenterNeighborRuntimeProbe;
import com.miaokatze.gtmb.hologram.HologramNativeLocalConstruction.Attempt;
import com.miaokatze.gtmb.hologram.HologramNativeLocalConstruction.Phase;
import com.miaokatze.gtmb.hologram.HologramNativeTargetPlan;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintPairStore;
import com.miaokatze.gtmb.testlab.costs.FinalizedTargetAudit;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import gregtech.api.GregTechAPI;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEHatch;
import gregtech.api.metatileentity.implementations.MTEHatchInput;
import gregtech.api.metatileentity.implementations.MTEHatchInputBus;
import gregtech.api.metatileentity.implementations.MTEHatchOutput;
import gregtech.api.metatileentity.implementations.MTEHatchOutputBus;

/** Explicit host-only A/B timing of actual center and same-file construction. */
final class HologramCenterConstructionTiming {

    static final String PROFILE = "center-construction-timing";
    private static final String BLUEPRINT = HologramCenterNeighborRuntimeProbe.MEASUREMENT_BLUEPRINT;
    private static final long FORMATION_WAIT_NANOS = 35_000_000_000L;
    private static final long FRAME_WAIT_NANOS = 65_000_000_000L;
    private static final boolean CANDIDATE_TIMING = Boolean.getBoolean("gtmb.testlab.centerCandidateTiming");
    private static final boolean PRESET_CONSTRUCTION = Boolean.getBoolean("gtmb.testlab.centerPresetConstruction");
    private static final boolean PROJECTION_WITNESS = CANDIDATE_TIMING
        && Boolean.getBoolean("gtmb.testlab.centerProjectionWitness");
    private static final String GTSR_2_1_92_SHA256 = "71ec9b27baefd3cef063c27286b9d4aa01d6473dc8140f1fb8d7c3c64d1f767b";
    private final Map<String, Object> structure = new LinkedHashMap<>(), blueprint = new LinkedHashMap<>();
    private final HologramClientLibrary originalStore, ownedStore;
    private final Field libraryStore, nativeMesh, blueprintDialog;
    private final HologramCenterNeighborRuntimeProbe center;
    private final int x, y, z, controller, total;
    private final NBTTagCompound options;
    private final Map<String, Object> fixedWindow;
    private final Map<String, Object> observedWindow = new LinkedHashMap<>();
    private volatile NativeBlueprintPairStore.Receipt receipt;
    private volatile int requested = 1, prepared, auditRequested, audited;
    private volatile NBTTagCompound audit, formation;
    private volatile java.util.List<HologramNativeTargetPlan.Cell> selectedPreset;
    private volatile long formedAt;
    private HologramScreen screen;
    private GuiScreen inventory;
    private HologramState installedView, lockedBlueprint;
    private FollowingWitness followingWitness;
    private int[] lockedBlueprintAnchor;
    private long lockedAt, previousWorldFrame;
    private HologramFourMachineWireAudit wire;
    private Attempt attempt;
    private int phase, beginBefore, materialVisit;
    private long selectedRevision, materialDrawsBefore, firstPreviewFrame;
    private long[] materialCalls, confirmedCalls;
    private boolean materialEvaluated;
    private long phaseStarted = System.nanoTime(), materialOpened, confirmed, terminalSeen, reopen, fullFrame;
    private long materialConfirmable;
    private long presetRevision;
    private boolean guideExited, reopenedFormed, fallbackConfigured;

    HologramCenterConstructionTiming(Path ownedSave, HologramCenterNeighborRuntimeProbe center, NBTTagCompound evidence,
        Map<String, Object> parent) throws Exception {
        require(
            PROFILE.equals(System.getProperty("miaotest.host.profile"))
                && Boolean.getBoolean("miaotest.host.environment"),
            "Exact owned construction timing profile required");
        this.center = center;
        x = evidence.getInteger("anchorX");
        y = evidence.getInteger("anchorY");
        z = evidence.getInteger("anchorZ");
        controller = evidence.getInteger("controllerId");
        total = evidence.getInteger("actualCellCount") + 1;
        require(total == 136393, "Expected the complete five-sector fixture");
        if (CANDIDATE_TIMING) {
            String expectedSha = PRESET_CONSTRUCTION ? System.getenv("GTMB_TESTLAB_GTSR_SHA256") : GTSR_2_1_92_SHA256;
            require(
                expectedSha != null && expectedSha.equals(evidence.getString("loadedJarSHA256")),
                "Candidate timing requires its declared GTSR runtime");
        }
        fixedWindow = CANDIDATE_TIMING ? HologramCenterFirstFrameTiming.window(Minecraft.getMinecraft()) : null;
        if (fixedWindow != null) parent.put("constructionTimingWindow", fixedWindow);
        if (fixedWindow != null) parent.put("constructionTimingWindowEvents", observedWindow);
        Path storePath = Files.createDirectory(ownedSave.resolve("ct"));
        ownedStore = new HologramClientLibrary(storePath);
        var library = HologramLibraryClient.INSTANCE;
        originalStore = library.privateStore();
        libraryStore = field(library.getClass(), "store");
        nativeMesh = field(
            HologramRenderer.editor()
                .getClass(),
            "nativeMesh");
        blueprintDialog = field(HologramLibraryMaterialReviewScreen.class, "dialog");
        options = new NBTTagCompound();
        options.setInteger("main", 1);
        options.setBoolean("mainExplicit", true);
        var channels = new NBTTagCompound();
        channels.setInteger("ore_center_sectors", 5);
        options.setTag("channels", channels);
        options.setTag(
            "nativeHatchChoices",
            PRESET_CONSTRUCTION ? new net.minecraft.nbt.NBTTagList() : center.constructionChoices());
        parent.put(
            "scope",
            "Five-sector mineral center and same-source file: real preview, native construction and recovery");
        parent.put(
            "input",
            "Real MUI actions and world rendering on a private desktop, actual non-OP creative construction");
        parent.put("centerConstructionTimings", Arrays.asList(structure, blueprint));
        parent.put(
            "constructionTimingScope",
            "Actual non-OP creative native writes in the same owned 5-sector footprint; separate survival regression required for payment");
        parent.put("constructionTimingSourceCells", total);
        parent.put("constructionTimingSourceDigest", evidence.getString("actualCellsDigest"));
        parent.put("constructionTimingGtsrSHA256", evidence.getString("loadedJarSHA256"));
        if (CANDIDATE_TIMING) parent.put("constructionTimingInitialSite", evidence.toString());
        structure.put("kind", "structure");
        blueprint.put("kind", "saved-blueprint");
        blueprint.put("nbtSelection", Arrays.asList("mFacing", "mColor"));
        HologramEditorPreferences.get(Minecraft.getMinecraft().mcDataDir)
            .finish("projection", false);
        libraryStore.set(library, ownedStore);
    }

    void server() throws Exception {
        if (receipt == null && !PRESET_CONSTRUCTION) {
            String base = System.getenv("GTMB_TESTLAB_CENTER_BLUEPRINT_DIR");
            if (base == null) receipt = center.constructionMeasurementBlueprint(ownedStore.directory());
            else {
                var frozen = NativeBlueprintPairStore.receipt(Paths.get(base), BLUEPRINT);
                require(
                    frozen != null && frozen.physicalHash.equals(System.getenv("GTMB_TESTLAB_CENTER_BLUEPRINT_SHA")),
                    "Expected the exact fixture archived from the baseline");
                receipt = NativeBlueprintPairStore.publish(
                    ownedStore.directory(),
                    BLUEPRINT,
                    NativeBlueprintPairStore.readRegular(frozen.source, 1_048_576),
                    NativeBlueprintPairStore.readRegular(frozen.png, 1_048_576),
                    null,
                    null,
                    () -> true);
                require(receipt.physicalHash.equals(frozen.physicalHash), "Archived blueprint bytes changed");
                center.expectConstructionBlueprintPaint();
                blueprint.put("sameAsBaselineFile", true);
            }
        }
        int next = requested;
        if (next != prepared) {
            formedAt = 0;
            formation = null;
            if (center.prepareConstructionTiming(next == 1, System.nanoTime() + 5_000_000L)) prepared = next;
        } else {
            if (next == 1 && auditRequested == 1 && formedAt == 0) {
                formation = center.timedCenterStatus();
                if (formation.getBoolean("exactSite")) formedAt = System.nanoTime();
            }
            if (auditRequested == next && audited != next) {
                if (PRESET_CONSTRUCTION && next == 1) center.useMeasuredPreset(selectedPreset);
                audit = center.verifyTimedConstructionWorld(next == 2);
                audited = next;
            }
            if (PRESET_CONSTRUCTION && next == 1 && formedAt != 0 && audited == 1 && receipt == null)
                receipt = center.constructionMeasurementBlueprint(ownedStore.directory());
        }
    }

    boolean client(Minecraft mc) throws Exception {
        if (System.nanoTime() - phaseStarted >= 180_000_000_000L) {
            var state = screen == null ? null : screen.ui.session.state();
            throw new IllegalStateException(
                "Center timing stage " + phase
                    + " timed out"
                    + (state == null ? ""
                        : " cells=" + state.cells.size()
                            + " native="
                            + screen.nativeControllerState()
                                .metadata()
                            + " target="
                            + state.data.getString("nativeTargetReason")
                            + " notice="
                            + screen.ui.session.notice()));
        }
        if (mc.thePlayer == null || mc.theWorld == null || !mc.thePlayer.capabilities.isCreativeMode) return false;
        switch (phase) {
            case 0 -> {
                if (prepared != 1) return false;
                if (wire == null) wire = new HologramFourMachineWireAudit(mc);
                if (!openController(mc, null)) return false;
            }
            case 1 -> {
                if (!centerTargetReady() || fullFrame == 0) return false;
                reportPreview(structure, "coldDefault");
                if (PRESET_CONSTRUCTION) {
                    require(centerPresetPorts().isEmpty(), "Default center included optional ports");
                    beginPreview();
                    configureFiveSectors();
                    phase = 28;
                    phaseStarted = System.nanoTime();
                    return false;
                }
                if (CANDIDATE_TIMING) {
                    require(centerPresetPorts().isEmpty(), "Default center included optional ports");
                    structure.put("unconfiguredOptionalPorts", 0);
                    phase = 17;
                    return false;
                }
                beginPreview();
                configureFiveSectors();
            }
            case 2 -> {
                if (!centerTargetReady() || screen.ui.session.state().cells.size() != total
                    || fullFrame == 0
                    || screen.ui.review.materialDialogOpen()
                    || !screen.nativeActionBlocker(HologramStockNativeWire.Operation.BUILD)
                        .isEmpty())
                    return false;
                if (materialVisit == 0 && !PRESET_CONSTRUCTION) reportPreview(structure, "configuredFiveSectors");
                if (!present("control.50")) {
                    if (present("launcher.8")) click("launcher.8");
                    return false;
                }
                if (materialVisit == 0) selectedRevision = screen.nativeControllerState()
                    .targetRevision();
                require(
                    selectedRevision == screen.nativeControllerState()
                        .targetRevision(),
                    "Reopening material review changed the finalized structure revision");
                beginMaterial(
                    screen.ui.review.materialDialogProbeState()
                        .getLong("drawnFrames"));
                click("control.50");
            }
            case 3 -> {
                var material = screen.ui.review.localMaterials();
                if (material != null && material.visible()
                    .getTagList("rows", 10)
                    .tagCount() > 0)
                    structure.putIfAbsent("materialRowsVisibleNanos", System.nanoTime() - materialOpened);
                if (!materialEvaluated || CANDIDATE_TIMING && materialConfirmable == 0
                    || !present("materials.control.55")
                    || !screen.ui.review.materialControlEnabled(55)) return false;
                if (materialVisit == 0) {
                    if (!present("materials.control.54")) return false;
                    click("materials.control.54");
                    materialVisit++;
                    phase = 2;
                    return false;
                }
                structure.put("materialReadyNanos", System.nanoTime() - materialOpened);
                beginBefore = wire.beginCount();
                confirmed = System.nanoTime();
                confirmedCalls = FinalizedTargetAudit.snapshot();
                click("materials.control.55");
            }
            case 4 -> {
                var begin = wire.beginAfter(beginBefore);
                if (begin == null) return false;
                require(
                    wire.beginCount() == beginBefore + 1
                        && begin.operation == HologramStockNativeWire.Operation.BUILD.wireId(),
                    "Expected one real BUILD request for the observed center");
                structure.put("protocol", begin.version);
                structure.put("confirmedTargetRevision", selectedRevision);
                structure.put("wireTargetRevision", begin.targetRevision);
                structure.put("legacyDigestOnWire", begin.hasDigest);
                structure.put("targetConfigurationRepeatedOnBegin", begin.hasTargetConfiguration);
                structure.put("confirmToBeginNanos", begin.time - confirmed);
                require(begin.targetRevision == selectedRevision, "BEGIN used a different structure revision");
                var reply = wire.latest(begin.request);
                if (reply == null || reply.phase() != HologramStockNativeWire.Phase.COMPLETE
                    && reply.phase() != HologramStockNativeWire.Phase.REFUSED
                    && reply.phase() != HologramStockNativeWire.Phase.STOPPED) return false;
                finishWrites(
                    structure,
                    reply.phase()
                        .name(),
                    reply.placed(),
                    total - 1,
                    begin.request.toString());
                auditRequested = 1;
            }
            case 5 -> {
                if (audited != 1 || mc.currentScreen != null) return false;
                long formed = formedAt;
                if (PRESET_CONSTRUCTION) {
                    require(
                        formed != 0 || System.nanoTime() - terminalSeen < FORMATION_WAIT_NANOS,
                        "Center built with the actual preset never reached native formation: " + formation);
                    if (receipt == null) return false;
                }
                if (formed == 0 && System.nanoTime() - terminalSeen < FORMATION_WAIT_NANOS) return false;
                if (!openController(mc, structure)) return false;
                reopenedFormed = formed != 0;
                structure.put("reopenMode", reopenedFormed ? "formed-site" : "unformed-target");
                structure.put("nativeFormationObserved", reopenedFormed);
                structure.put("lastNativeFormation", String.valueOf(formation));
                if (reopenedFormed)
                    structure.put("lastWriteToFormedNanos", formed - center.constructionWriteTimes()[1]);
                else structure.put("formationObservationLimitNanos", FORMATION_WAIT_NANOS);
                reportAudit(structure);
            }
            case 6 -> {
                if (fullFrame == 0 && System.nanoTime() - reopen < FRAME_WAIT_NANOS) {
                    if (!reopenedFormed && !fallbackConfigured && centerTargetReady()) {
                        fallbackConfigured = true;
                        if (!fiveSectorsShown()) {
                            structure.put("reopenConfigurationNanos", System.nanoTime() - reopen);
                            configureFiveSectors();
                        }
                    }
                    return false;
                }
                finishReopen(structure);
                reportReopenSite();
                if (PROJECTION_WITNESS && reopenedFormed && fullFrame != 0) {
                    installedView = screen.ui.session.state()
                        .controllerView(1);
                    require(installedView.cells.size() == total, "Formed center has no preserved installed view");
                    var settings = screen.ui.config.configuration();
                    settings.getCompoundTag("channels")
                        .setInteger("ore_center_sectors", 4);
                    presetRevision = screen.nativeControllerState()
                        .targetRevision();
                    screen.refreshLocalController(settings);
                    phase = 25;
                    phaseStarted = System.nanoTime();
                    return false;
                }
                return advanceToBlueprint(mc);
            }
            case 7 -> {
                if (prepared != 2 || mc.currentScreen != null || mc.theWorld.getTileEntity(x, y, z) != null)
                    return false;
                blueprint.put("placementOpenNanos", System.nanoTime());
                require(
                    HologramLibraryClient.INSTANCE.previewLocal(BLUEPRINT, true, receipt),
                    "Saved center did not enter the normal placement flow");
                blueprint.put("fileSha256", receipt.physicalHash);
                materialVisit = 0;
            }
            case 8 -> {
                var placement = HologramLocalPlacement.INSTANCE;
                if (!placement.active() || placement.display().nativeViewport == null) return false;
                var frame = placement.display().nativeViewport.geometry.definition()
                    .frame();
                int[] anchor = { x + frame.anchorX, y + frame.anchorY, z + frame.anchorZ };
                if (PROJECTION_WITNESS) {
                    if (followingWitness == null) {
                        followingWitness = new FollowingWitness(mc, placement.display(), anchor);
                        MinecraftForge.EVENT_BUS.register(followingWitness);
                    }
                    if (!followingWitness.advance()) return false;
                    followingWitness.close();
                }
                lockBlueprintAt(mc, placement, anchor);
                require(
                    placement.locked() && Arrays.equals(placement.anchor(), anchor),
                    "Saved center placement did not lock the same footprint");
                blueprint
                    .put("placementStateReadyNanos", System.nanoTime() - (long) blueprint.remove("placementOpenNanos"));
                if (PROJECTION_WITNESS) {
                    lockedBlueprint = placement.display();
                    lockedBlueprintAnchor = anchor;
                    lockedAt = System.nanoTime();
                    phase = 23;
                    phaseStarted = System.nanoTime();
                    return false;
                }
                beginMaterial(0);
                placement.use(false);
            }
            case 9 -> {
                if (materialVisit == 1) {
                    if (mc.currentScreen != null) return false;
                    var placement = HologramLocalPlacement.INSTANCE;
                    require(placement.locked(), "Reopening material review released the saved placement anchor");
                    beginMaterial(0);
                    placement.use(false);
                    materialVisit++;
                    return false;
                }
                if (!(mc.currentScreen instanceof HologramLibraryMaterialReviewScreen review)) return false;
                var frame = review.localFrame();
                if (frame == null) return false;
                if (frame.rows()
                    .getTagList("rows", 10)
                    .tagCount() > 0)
                    blueprint.putIfAbsent("materialRowsVisibleNanos", System.nanoTime() - materialOpened);
                if (!materialEvaluated || CANDIDATE_TIMING && materialConfirmable == 0
                    || !review.localSubmitAvailable()
                    || !frame.ready()) return false;
                if (materialVisit == 0) {
                    review.localAction(LocalAction.BACK);
                    materialVisit++;
                    return false;
                }
                blueprint.put("materialReadyNanos", System.nanoTime() - materialOpened);
                confirmed = System.nanoTime();
                confirmedCalls = FinalizedTargetAudit.snapshot();
                review.localAction(LocalAction.SUBMIT);
            }
            case 10 -> {
                if (attempt == null) {
                    attempt = activeAttempt();
                    if (attempt != null) blueprint.put("confirmToLocalAttemptNanos", System.nanoTime() - confirmed);
                }
                if (attempt == null) return false;
                var result = attempt.result();
                if (result.phase == Phase.PREPARING || result.phase == Phase.EXECUTING) return false;
                blueprint.put("terminalDetail", result.detail);
                finishWrites(blueprint, result.phase.name(), result.placed, total, attempt.id.toString());
                auditRequested = 2;
            }
            case 11 -> {
                if (mc.currentScreen != null) return false;
                screen = HologramScreen.localWorkspace(mc.thePlayer.getHeldItem(), mc.thePlayer.dimension);
                guideExited = false;
                screen.openFrom(null);
            }
            case 12 -> {
                if (mc.currentScreen != screen || exitGuide()) return false;
                beginPreview();
                blueprint.put("reopenMode", "saved-blueprint");
                openSavedBlueprint();
            }
            case 13 -> {
                if (fullFrame == 0 && System.nanoTime() - reopen < FRAME_WAIT_NANOS) return false;
                if (audited != 2) return false;
                reportAudit(blueprint);
                finishReopen(blueprint);
                mc.displayGuiScreen(null);
                return true;
            }
            case 14 -> {
                if (prepared != 2 || mc.currentScreen != null) return false;
                screen = HologramScreen.localWorkspace(mc.thePlayer.getHeldItem(), mc.thePlayer.dimension);
                guideExited = false;
                screen.openFrom(null);
            }
            case 15 -> {
                if (mc.currentScreen != screen || exitGuide()) return false;
                beginPreview();
                openSavedBlueprint();
            }
            case 16 -> {
                if (fullFrame == 0) return false;
                reportPreview(blueprint, "coldFile");
                mc.displayGuiScreen(null);
                screen = null;
                phase = 7;
                phaseStarted = System.nanoTime();
                return false;
            }
            case 17 -> {
                if (!present("control.94")) {
                    if (present("launcher.4")) click("launcher.4");
                    return false;
                }
                click("control.94");
            }
            case 18 -> {
                if (!present("control.1701")) return false;
                click("control.1701");
            }
            case 19 -> {
                if (!present("control.106")) return false;
                if (PRESET_CONSTRUCTION) beginPreview();
                presetRevision = screen.nativeControllerState()
                    .targetRevision();
                click("control.106");
            }
            case 20 -> {
                if (!centerTargetReady() || screen.nativeControllerState()
                    .targetRevision() == presetRevision || !screen.ui.session.state().data.getBoolean("presetActive"))
                    return false;
                if (PRESET_CONSTRUCTION && fullFrame == 0) return false;
                require(
                    screen.ui.session.state().data.getInteger("hatchTier") == 1,
                    "Center basic preset did not carry the selected LV tier");
                var ports = centerPresetPorts();
                require(
                    ports.keySet()
                        .containsAll(Arrays.asList("input-bus", "input-hatch", "output-bus", "output-hatch")),
                    "Center preset did not produce its four required material ports: " + ports);
                structure.put("lvPresetPorts", ports);
                if (PRESET_CONSTRUCTION) {
                    var expected = new java.util.ArrayList<HologramNativeTargetPlan.Cell>();
                    for (var cell : screen.ui.session.state().cells) if (!cell.anchor) expected.add(
                        new HologramNativeTargetPlan.Cell(
                            cell.dx,
                            cell.dy,
                            cell.dz,
                            cell.block(false),
                            cell.wantMeta,
                            cell.targetStack,
                            cell.targetFacing,
                            null,
                            null,
                            null,
                            null,
                            false));
                    selectedPreset = java.util.Collections.unmodifiableList(expected);
                    reportPreview(structure, "selectedPreset");
                    phase = 2;
                    phaseStarted = System.nanoTime();
                    return false;
                }
                if (!present("control.94")) {
                    if (present("launcher.4")) click("launcher.4");
                    return false;
                }
                click("control.94");
            }
            case 21 -> {
                if (!present("control.107")) return false;
                presetRevision = screen.nativeControllerState()
                    .targetRevision();
                click("control.107");
            }
            case 22 -> {
                if (!centerTargetReady() || screen.nativeControllerState()
                    .targetRevision() == presetRevision || screen.ui.session.state().data.getBoolean("presetActive"))
                    return false;
                require(centerPresetPorts().isEmpty(), "Clearing center preset left optional ports in the target");
                structure.put("clearedOptionalPorts", 0);
                beginPreview();
                configureFiveSectors();
                phase = 2;
                phaseStarted = System.nanoTime();
                return false;
            }
            case 23 -> {
                var witness = lockedBlueprintWorldFrame();
                if (witness == null) return false;
                blueprint.put("placementLockToFirstWorldDrawNanos", System.nanoTime() - lockedAt);
                previousWorldFrame = witness.generation;
                inventory = new GuiInventory(mc.thePlayer);
                mc.displayGuiScreen(inventory);
            }
            case 24 -> {
                var witness = lockedBlueprintWorldFrame();
                require(
                    mc.currentScreen instanceof GuiInventory || mc.currentScreen instanceof GuiContainerCreative,
                    "The ordinary inventory action did not open the native inventory");
                inventory = mc.currentScreen; // Vanilla redirects creative players to GuiContainerCreative.
                require(
                    HologramLocalPlacement.INSTANCE.locked()
                        && Arrays.equals(lockedBlueprintAnchor, HologramLocalPlacement.INSTANCE.anchor()),
                    "Opening ordinary inventory revoked the saved-blueprint projection");
                if (witness == null || witness.generation <= previousWorldFrame) return false;
                blueprint.put("placementWorldDrawWhileInventoryOpen", true);
                blueprint.put("placementWorldDrawLists", witness.lists);
                mc.displayGuiScreen(null);
                beginMaterial(0);
                HologramLocalPlacement.INSTANCE.use(false);
                phase = 9;
                phaseStarted = System.nanoTime();
                return false;
            }
            case 25 -> {
                var model = screen.ui.session.state();
                var target = model.controllerView(0);
                if (!centerTargetReady() || presetRevision == screen.nativeControllerState()
                    .targetRevision()
                    || model.data.getCompoundTag("channels")
                        .getInteger("ore_center_sectors") != 4
                    || target.cells.size() >= total
                    || !rendering(target)) return false;
                require(
                    model.controllerView(1).cells == installedView.cells,
                    "Editing the formed target replaced its separately witnessed installed model");
                structure.put("formedChangedPreviewCells", target.cells.size());
                structure.put("formedInstalledPreviewCells", installedView.cells.size());
                screen.ui.preview.view(1);
            }
            case 26 -> {
                if (!rendering(
                    screen.ui.session.state()
                        .controllerView(1)))
                    return false;
                require(
                    screen.selectNativeAction(HologramStockNativeWire.Operation.REPLACE.uiIndex()),
                    "Formed center cannot select replacement after target edit");
            }
            case 27 -> {
                if (!rendering(
                    screen.ui.session.state()
                        .controllerView(0)))
                    return false;
                structure.put("formedReplacementUsesConfiguredView", true);
                return advanceToBlueprint(mc);
            }
            case 28 -> {
                if (!centerTargetReady() || fullFrame == 0 || !fiveSectorsShown()) return false;
                require(centerPresetPorts().isEmpty(), "Unconfigured five-sector plan included optional ports");
                reportPreview(structure, "configuredFiveSectors");
                phase = 17;
                phaseStarted = System.nanoTime();
                return false;
            }
            default -> throw new IllegalStateException("Unknown center construction timing phase " + phase);
        }
        phase++;
        phaseStarted = System.nanoTime();
        return false;
    }

    private boolean advanceToBlueprint(Minecraft mc) {
        // Both arms clear the same originally owned air footprint between native tasks.
        mc.displayGuiScreen(null);
        screen = null;
        requested = 2;
        phase = CANDIDATE_TIMING ? 14 : 7;
        phaseStarted = System.nanoTime();
        return false;
    }

    private MiaoVisonLiteRenderer.WorldRenderWitness lockedBlueprintWorldFrame() {
        var witness = MiaoVisonLiteRenderer.lastWorldRenderWitness();
        return witness != null && witness.state == lockedBlueprint
            && witness.lists > 0
            && witness.anchorX == lockedBlueprintAnchor[0]
            && witness.anchorY == lockedBlueprintAnchor[1]
            && witness.anchorZ == lockedBlueprintAnchor[2] ? witness : null;
    }

    private static MovingObjectPosition ownedHit(int x, int y, int z) {
        return new MovingObjectPosition(x, y - 1, z, 1, Vec3.createVectorHelper(x + .5, y, z + .5));
    }

    private static void lockBlueprintAt(Minecraft mc, HologramLocalPlacement placement, int[] anchor) {
        var hit = mc.objectMouseOver;
        try {
            // Route the exact owned fixture coordinate through the normal saved-placement receiver.
            mc.objectMouseOver = ownedHit(anchor[0], anchor[1], anchor[2]);
            placement.use(false);
        } finally {
            mc.objectMouseOver = hit;
        }
    }

    public final class FollowingWitness {

        private final Minecraft mc;
        private final HologramState source;
        private final int[] origin;
        private final int[] displacements = { 0, 17, 17, -17, 0 };
        private final List<Map<String, Object>> frames = new ArrayList<>();
        private final Map<Object, List<?>> resident = new LinkedHashMap<>();
        private final HologramWorldMesh worldMesh;
        private final Field worldNative, sections, batches;
        private final long[] beforeCalls;
        private MovingObjectPosition previousHit;
        private RenderWorldLastEvent replacingAim;
        private Object mesh;
        private int step;
        private long previousGeneration, queries, compilations;
        private boolean registered = true;

        FollowingWitness(Minecraft mc, HologramState source, int[] origin) throws Exception {
            this.mc = mc;
            this.source = source;
            this.origin = origin;
            worldMesh = (HologramWorldMesh) field(MiaoVisonLiteRenderer.class, "nativeWorldMesh").get(null);
            worldNative = field(HologramWorldMesh.class, "mesh");
            sections = field(HologramNativeMesh.class, "sections");
            batches = field(Class.forName(HologramNativeMesh.class.getName() + "$Section"), "batches");
            beforeCalls = FinalizedTargetAudit.snapshot();
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void beginAim(RenderWorldLastEvent event) {
            if (step >= displacements.length) return;
            replacingAim = event;
            previousHit = mc.objectMouseOver;
            mc.objectMouseOver = ownedHit(origin[0] + displacements[step], origin[1], origin[2]);
        }

        @SubscribeEvent(priority = EventPriority.LOWEST)
        public void endAim(RenderWorldLastEvent event) {
            if (replacingAim == event) restoreAim();
        }

        boolean advance() throws Exception {
            var witness = MiaoVisonLiteRenderer.lastWorldRenderWitness();
            if (witness == null || witness.state != source
                || witness.generation <= previousGeneration
                || witness.anchorX != origin[0] + displacements[step]
                || witness.anchorY != origin[1]
                || witness.anchorZ != origin[2]
                || witness.lists == 0) return false;
            require(!HologramLocalPlacement.INSTANCE.locked(), "Following witness ran after placement lock");
            var current = worldNative.get(worldMesh);
            if (step == 0) {
                mesh = current;
                queries = worldMesh.matchQueries();
                compilations = worldMesh.compilations();
                require(queries == 0, "Initial free placement matched destination");
            }
            require(
                mesh == current && queries == worldMesh.matchQueries() && worldMesh.pendingSections() == 0,
                "A saved-blueprint follow frame queried/rebuilt the destination");
            var currentSections = (Map<?, ?>) sections.get(mesh);
            for (var entry : resident.entrySet()) {
                var active = currentSections.get(entry.getKey());
                require(
                    active != null && ((List<?>) batches.get(active)).containsAll(entry.getValue()),
                    "Motion dropped existing blueprinted GPU commands from " + entry.getKey());
            }
            for (var entry : currentSections.entrySet()) {
                var commands = (List<?>) batches.get(entry.getValue());
                if (!commands.isEmpty()) resident.put(entry.getKey(), new ArrayList<>(commands));
            }
            var evidence = new LinkedHashMap<String, Object>();
            evidence.put("anchor", Arrays.toString(witness.anchor()));
            evidence.put("naturalGeneration", witness.generation);
            evidence.put("drawLists", witness.lists);
            evidence.put("residentSections", resident.size());
            evidence.put("newlyVisibleCompiles", worldMesh.compilations() - compilations);
            evidence.put("matchQueries", worldMesh.matchQueries());
            evidence.put(
                "rotation",
                Arrays.toString(
                    HologramLocalPlacement.INSTANCE.previewPose()
                        .recipe()));
            frames.add(evidence);
            previousGeneration = witness.generation;
            compilations = worldMesh.compilations();
            step++;
            if (step == 2) HologramLocalPlacement.INSTANCE.turn(false);
            if (step == 4) for (int turn = 0; turn < 3; turn++) HologramLocalPlacement.INSTANCE.turn(false);
            if (step < displacements.length) return false;
            var differences = FinalizedTargetAudit.differences(beforeCalls, FinalizedTargetAudit.snapshot());
            require(
                differences.values()
                    .stream()
                    .noneMatch(count -> count != 0),
                "Free follow rebuilt file or materials");
            blueprint.put("freeFollowingFrames", frames);
            blueprint.put("freeFollowingPreparationCalls", differences);
            return true;
        }

        private void restoreAim() {
            if (replacingAim == null) return;
            mc.objectMouseOver = previousHit;
            replacingAim = null;
            previousHit = null;
        }

        void close() {
            if (!registered) return;
            restoreAim();
            MinecraftForge.EVENT_BUS.unregister(this);
            registered = false;
        }
    }

    private boolean rendering(HologramState expected) {
        var state = HologramRenderer.previewDisplayState();
        return state != null && state.identity == expected.identity
            && HologramRenderer.editor()
                .lessonInspection(state)
                .getBoolean("snapshotPresented");
    }

    private boolean openController(Minecraft mc, Map<String, Object> row) {
        if (!(mc.theWorld.getTileEntity(x, y, z) instanceof BaseMetaTileEntity tile)
            || tile.getMetaTileID() != controller
            || tile.getMetaTileEntity() == null) return false;
        beginPreview();
        guideExited = false;
        if (HologramClient.worldInputFocused()) {
            mc.playerController.onPlayerRightClick(
                mc.thePlayer,
                mc.theWorld,
                mc.thePlayer.getHeldItem(),
                x,
                y,
                z,
                2,
                Vec3.createVectorHelper(x + .5, y + .5, z));
            if (mc.currentScreen instanceof HologramScreen opened && opened.localControllerStandard()) {
                screen = opened;
                if (row != null) row.put("reopenInput", "ordinary PlayerControllerMP right-click");
                return true;
            }
        }
        screen = HologramScreen.localController(tile, mc.thePlayer.dimension, 2);
        screen.openFrom(mc.currentScreen);
        if (row != null) row.put("reopenInput", "production controller-open handler on private desktop");
        return true;
    }

    private void configureFiveSectors() {
        var configured = screen.ui.config.configuration();
        for (String key : new String[] { "main", "mainExplicit", "channels", "nativeHatchChoices" }) configured.setTag(
            key,
            options.getTag(key)
                .copy());
        screen.refreshLocalController(configured);
    }

    private Map<String, Integer> centerPresetPorts() {
        var ports = new LinkedHashMap<String, Integer>();
        var positions = new HashSet<HologramNativeTargetPlan.Offset>();
        for (var cell : screen.ui.session.state().cells) {
            var stack = cell.targetStack;
            if (cell.anchor || stack == null || stack.getItem() != Item.getItemFromBlock(GregTechAPI.sBlockMachines))
                continue;
            int id = stack.getItemDamage();
            if (id < 0 || id >= GregTechAPI.METATILEENTITIES.length
                || !(GregTechAPI.METATILEENTITIES[id] instanceof MTEHatch hatch)) continue;
            require(
                positions.add(new HologramNativeTargetPlan.Offset(cell.dx, cell.dy, cell.dz)) && cell.targetFacing >= 0
                    && cell.targetFacing < 6,
                "Center preset produced an unresolved port position or facing");
            String role = hatch instanceof MTEHatchInputBus ? "input-bus"
                : hatch instanceof MTEHatchInput ? "input-hatch"
                    : hatch instanceof MTEHatchOutputBus ? "output-bus"
                        : hatch instanceof MTEHatchOutput ? "output-hatch"
                            : hatch.getClass()
                                .getSimpleName();
            ports.merge(role, 1, Integer::sum);
        }
        require(positions.size() <= 64, "Center preset exceeded the GTSR .92 port limit");
        return ports;
    }

    private void openSavedBlueprint() throws ReflectiveOperationException {
        var open = HologramUiLibrary.class
            .getDeclaredMethod("sendPresetSwitch", String.class, String.class, boolean.class);
        open.setAccessible(true);
        open.invoke(screen.ui.library, "editPreset", BLUEPRINT, false);
    }

    private boolean fiveSectorsShown() {
        var state = screen.ui.session.state();
        return state.cells.size() == total && state.data.getBoolean("nativeTargetReady")
            && state.data.getCompoundTag("channels")
                .getInteger("ore_center_sectors") == 5;
    }

    private boolean centerTargetReady() throws Exception {
        return !exitGuide() && screen.ui.session.state().data.getBoolean("nativeTargetReady");
    }

    private boolean exitGuide() throws Exception {
        if (!screen.ui.tutorial.active()) return false;
        if (!guideExited) {
            HologramMuiProbeInput.key(screen, (char) 0, Keyboard.KEY_ESCAPE);
            guideExited = true;
        }
        return true;
    }

    private boolean present(String element) {
        return screen.ui.shell.targetBounds(element) != null;
    }

    private void click(String element) throws Exception {
        HologramMuiProbeInput.nativeTarget(screen, element, new LinkedHashMap<>());
    }

    private void beginMaterial(long oldDraws) {
        materialOpened = System.nanoTime();
        if (materialVisit == 0) {
            materialCalls = FinalizedTargetAudit.snapshot();
            var row = phase == 2 ? structure : blueprint;
            row.put(
                "countersBeforeFirstMaterial",
                FinalizedTargetAudit.differences(new long[materialCalls.length], materialCalls));
        }
        materialDrawsBefore = oldDraws;
        materialEvaluated = false;
        materialConfirmable = 0;
    }

    private void evaluateFirstMaterialFrame(Map<String, Object> row, NBTTagCompound pane) {
        if (!pane.getBoolean("open") || pane.getLong("drawnFrames") <= materialDrawsBefore) return;
        long elapsed = System.nanoTime() - materialOpened;
        if (!materialEvaluated) {
            materialEvaluated = true;
            String field = materialVisit == 0 ? "firstMaterialFrame" : "reopenedMaterialFrame";
            var frame = new LinkedHashMap<String, Object>();
            frame.put("firstDrawNanos", elapsed);
            frame.put("rows", pane.getInteger("rows"));
            frame.put("confirmAvailable", pane.getBoolean("submitAvailable"));
            frame.put("blocker", pane.getString("submitBlocker"));
            row.put(field, frame);
        }
        if (materialConfirmable == 0 && pane.getInteger("rows") > 0 && pane.getBoolean("submitAvailable")) {
            materialConfirmable = elapsed;
            checkWindow();
            row.put(
                materialVisit == 0 ? "firstMaterialConfirmableNanos" : "reopenedMaterialConfirmableNanos",
                materialConfirmable);
        }
    }

    private void beginPreview() {
        reopen = System.nanoTime();
        firstPreviewFrame = fullFrame = 0;
    }

    private void reportPreview(Map<String, Object> row, String prefix) {
        row.put(prefix + "ToFirstVisibleNanos", firstPreviewFrame - reopen);
        row.put(prefix + "ToCompleteFrameNanos", fullFrame - reopen);
        row.put(prefix + "Cells", screen.ui.session.state().cells.size());
    }

    void guiPost(GuiScreen gui) throws Exception {
        if (phase == 3 && gui == screen) {
            evaluateFirstMaterialFrame(structure, screen.ui.review.materialDialogProbeState());
            return;
        }
        if (phase == 9 && gui instanceof HologramLibraryMaterialReviewScreen review) {
            var dialog = (HologramMaterialConfirmationDialog) blueprintDialog.get(review);
            if (dialog != null) evaluateFirstMaterialFrame(blueprint, dialog.probeState(null));
            return;
        }
        if (gui != screen || fullFrame != 0
            || phase != 1 && phase != 2
                && phase != 6
                && phase != 13
                && phase != 16
                && (!PRESET_CONSTRUCTION || phase != 20 && phase != 28))
            return;
        var state = screen.ui.session.state();
        if (phase == 1 && (!state.data.getBoolean("nativeTargetReady") || state.cells.size() <= 1)) return;
        if (phase == 2 && !fiveSectorsShown()) return;
        if (phase == 20 && (!state.data.getBoolean("presetActive") || screen.nativeControllerState()
            .targetRevision() == presetRevision || !centerTargetReady())) return;
        if (phase == 28 && !fiveSectorsShown()) return;
        if (phase == 6 && (reopenedFormed ? !state.data.getBoolean("nativeSiteSnapshot") : !fiveSectorsShown())) return;
        if ((phase == 13 || phase == 16) && (state.nativeViewport == null || !receipt.physicalHash.equals(
            state.nativeViewport.geometry.definition()
                .revision())))
            return;
        var displayed = HologramRenderer.previewDisplayState();
        int expectedCells = phase == 1 ? state.cells.size() : total;
        if (displayed == null || displayed.cells.size() != expectedCells
            || displayed.identity != state.controllerView(0).identity
                && displayed.identity != state.controllerView(1).identity)
            return;
        var render = HologramRenderer.editor()
            .lessonInspection(displayed);
        if (firstPreviewFrame == 0 && render.getBoolean("snapshotPresented")
            && render.getInteger("presentedVisibleCellCount") > 0) {
            firstPreviewFrame = System.nanoTime();
            checkWindow();
        }
        var mesh = (HologramNativeMesh) nativeMesh.get(HologramRenderer.editor());
        if (mesh == null || !mesh.complete()
            || mesh.compiledCells() != expectedCells
            || firstPreviewFrame == 0
            || !mesh.failures()
                .isEmpty()
            || !HologramRenderer.editor()
                .previewMeshReady(displayed))
            return;
        fullFrame = System.nanoTime();
        checkWindow();
    }

    private void checkWindow() {
        if (fixedWindow == null) return;
        var current = HologramCenterFirstFrameTiming.window(Minecraft.getMinecraft());
        observedWindow.put(phase + "." + materialVisit + "." + (fullFrame == 0 ? "first" : "complete"), current);
        for (String key : new String[] { "framebufferWidth", "framebufferHeight", "windowWidth", "windowHeight",
            "guiScale", "frameLimit", "vsync" })
            require(
                java.util.Objects.equals(fixedWindow.get(key), current.get(key)),
                "Fixed candidate window setting " + key
                    + " changed from "
                    + fixedWindow.get(key)
                    + " to "
                    + current.get(key));
    }

    private void finishWrites(Map<String, Object> row, String terminalPhase, int terminalPlaced, int expected,
        String request) {
        terminalSeen = System.nanoTime();
        long[] observed = center.constructionWriteTimes();
        row.put("request", request);
        row.put("terminalPhase", terminalPhase);
        row.put("expectedWrites", expected);
        row.put("terminalPlaced", terminalPlaced);
        row.put("observedWrites", observed[2]);
        boolean ordered = observed[0] >= confirmed && observed[1] >= observed[0] && terminalSeen >= observed[1];
        row.put(
            "allWritesObserved",
            "COMPLETE".equals(terminalPhase) && terminalPlaced == expected && observed[2] == expected && ordered);
        if (ordered) {
            row.put("confirmToFirstWriteNanos", observed[0] - confirmed);
            row.put("firstToLastWriteNanos", observed[1] - observed[0]);
            row.put("lastWriteToTerminalSeenNanos", terminalSeen - observed[1]);
        }
        long[] firstCalls = center.firstWriteTargetCalls();
        if (ordered && materialCalls != null && confirmedCalls != null && firstCalls != null) {
            row.put("openReviewThroughConfirmCalls", FinalizedTargetAudit.differences(materialCalls, confirmedCalls));
            row.put("confirmToFirstWriteCalls", FinalizedTargetAudit.differences(confirmedCalls, firstCalls));
        }
    }

    private void finishReopen(Map<String, Object> row) {
        row.put("completeFrameObserved", fullFrame != 0);
        if (fullFrame == 0) {
            row.put("frameObservationLimitNanos", FRAME_WAIT_NANOS);
            var state = screen.ui.session.state();
            row.put("lastClientCells", state.cells.size());
            row.put("lastClientTargetReady", state.data.getBoolean("nativeTargetReady"));
            row.put("lastClientSiteSnapshot", state.data.getBoolean("nativeSiteSnapshot"));
            row.put(
                "lastClientChannels",
                state.data.getCompoundTag("channels")
                    .toString());
            return;
        }
        row.put("reopenToCompleteFrameNanos", fullFrame - reopen);
        row.put("reopenToFirstVisibleNanos", firstPreviewFrame - reopen);
        long lastWrite = center.constructionWriteTimes()[1];
        if (lastWrite != 0) row.put("lastWriteToCompleteReopenNanos", fullFrame - lastWrite);
        row.put("completeFrameCells", total);
    }

    private void reportReopenSite() {
        if (!CANDIDATE_TIMING || screen == null || wire == null) return;
        var selected = new HashSet<String>();
        var observed = new java.util.ArrayList<Map<?, ?>>();
        for (var event : wire.snapshot()) {
            if (!(event.get("nanoTime") instanceof Long time) || time < reopen) continue;
            if ("C2S".equals(event.get("direction")) && Integer.valueOf(HologramStockNativeWire.Command.PROBE.ordinal())
                .equals(event.get("nativeCommand"))
                && Integer.valueOf(controller)
                    .equals(event.get("controller"))
                && Integer.valueOf(x)
                    .equals(event.get("x"))
                && Integer.valueOf(y)
                    .equals(event.get("y"))
                && Integer.valueOf(z)
                    .equals(event.get("z"))
                && event.get("request") instanceof String request) selected.add(request);
            if ("S2C".equals(event.get("direction")) && selected.contains(event.get("request"))
                && event.get("serverObservation") instanceof Map<?, ?>observation) observed.add(observation);
        }
        var state = screen.ui.session.state();
        var adopted = state.controllerView(1).data;
        var reopened = new LinkedHashMap<String, Object>();
        boolean formationProvider = state.data.getBoolean("siteFormationProvider")
            || adopted.getBoolean("siteFormationProvider");
        reopened.put("nativeFormationProvider", formationProvider);
        for (String measure : new String[] { "siteNativeCalls", "siteCellReads", "siteTileNbtCaptures" }) {
            if (adopted.hasKey(measure, 99)) reopened.put(measure, adopted.getLong(measure));
            else if (state.data.hasKey(measure, 99)) reopened.put(measure, state.data.getLong(measure));
        }
        reopened.put("nativeProbeReplies", observed);
        structure.put("reopenFormedSiteWitness", reopened);
        require(
            reopenedFormed && formationProvider
                && adopted.getBoolean("siteKnown")
                && adopted.getBoolean("nativeSiteSnapshot"),
            "The construction was not read as an exact site from its native formation provider");
        var choices = adopted.getTagList("nativeHatchChoices", 10);
        long expectedHatches = PRESET_CONSTRUCTION ? selectedPreset.stream()
            .filter(
                cell -> cell.material() != null && cell.material()
                    .getItem() == Item.getItemFromBlock(GregTechAPI.sBlockMachines))
            .count()
            : center.constructionChoices()
                .tagCount();
        require(choices.tagCount() == expectedHatches, "Formed site did not carry every native hatch choice");
        for (int i = 0; i < choices.tagCount(); i++) {
            var row = choices.getCompoundTagAt(i);
            ItemStack item = ItemStack.loadItemStackFromNBT(row.getCompoundTag("item"));
            require(
                item != null && item.getItemDamage() == row.getInteger("id"),
                "Completed target omitted native portable item identity for a hatch");
        }
        reopened.put("nativeHatchItemChoices", choices.tagCount());
    }

    private void reportAudit(Map<String, Object> row) {
        int checked = audit.getInteger("checkedCells"), wrong = audit.getInteger("mismatchedCells");
        row.put("verifiedWorldCells", checked - wrong);
        row.put("worldMismatchedCells", wrong);
        if (audit.hasKey("selectedNativeHatchColorRetained", 1))
            row.put("selectedNativeHatchColorRetained", audit.getBoolean("selectedNativeHatchColorRetained"));
        row.put("worldAudit", audit.toString());
    }

    boolean passed() {
        return correct(structure) && correct(blueprint)
            && (!CANDIDATE_TIMING || blueprint.containsKey("coldFileToCompleteFrameNanos"))
            && (!PROJECTION_WITNESS || Boolean.TRUE.equals(blueprint.get("placementWorldDrawWhileInventoryOpen"))
                && Boolean.TRUE.equals(structure.get("formedReplacementUsesConfiguredView")))
            && Boolean.TRUE.equals(blueprint.get("selectedNativeHatchColorRetained"))
            && (HologramStockNativeWire.VERSION < 11 || finalizedFlowPassed());
    }

    boolean finalizedFlowPassed() {
        return HologramStockNativeWire.VERSION >= 11 && instantAndReused(structure)
            && instantAndReused(blueprint)
            && calledBeforeReview(structure, FinalizedTargetAudit.Call.STRUCTURE_PLAN)
            && calledBeforeReview(structure, FinalizedTargetAudit.Call.STRUCTURE_MATERIAL_SUMMARY)
            && calledBeforeReview(blueprint, FinalizedTargetAudit.Call.BLUEPRINT_DESCRIPTOR_RESOLVED)
            && Boolean.FALSE.equals(structure.get("legacyDigestOnWire"))
            && Boolean.FALSE.equals(structure.get("targetConfigurationRepeatedOnBegin"));
    }

    private static boolean calledBeforeReview(Map<String, Object> row, FinalizedTargetAudit.Call call) {
        return row.get("countersBeforeFirstMaterial") instanceof Map<?, ?>counts
            && counts.get(call.name()) instanceof Long count
            && count > 0;
    }

    private static boolean instantAndReused(Map<String, Object> row) {
        for (String key : new String[] { "firstMaterialFrame", "reopenedMaterialFrame" }) {
            if (!(row.get(key) instanceof Map<?, ?>frame) || !Boolean.TRUE.equals(frame.get("confirmAvailable"))
                || !(frame.get("rows") instanceof Integer rows)
                || rows <= 0) return false;
        }
        for (String key : new String[] { "openReviewThroughConfirmCalls", "confirmToFirstWriteCalls" }) {
            if (!(row.get(key) instanceof Map<?, ?>counts) || counts.isEmpty()) return false;
            for (Object count : counts.values()) if (!Long.valueOf(0)
                .equals(count)) return false;
        }
        return true;
    }

    private boolean correct(Map<String, Object> row) {
        return Boolean.TRUE.equals(row.get("allWritesObserved"))
            && Boolean.TRUE.equals(row.get("completeFrameObserved"))
            && Integer.valueOf(total)
                .equals(row.get("verifiedWorldCells"));
    }

    boolean close(Minecraft mc) throws Exception {
        if (followingWitness != null) followingWitness.close();
        if (attempt == null) attempt = activeAttempt();
        if (attempt != null
            && (attempt.result().phase == Phase.PREPARING || attempt.result().phase == Phase.EXECUTING)) {
            attempt.stop();
            return false;
        }
        if (wire != null) {
            wire.close();
            wire = null;
        }
        var library = HologramLibraryClient.INSTANCE;
        if (libraryStore.get(library) == ownedStore) {
            HologramLocalPlacement.INSTANCE.clear();
            libraryStore.set(library, originalStore);
        }
        require(libraryStore.get(library) == originalStore, "Measurement library owner changed");
        if (mc.currentScreen == screen || mc.currentScreen == inventory
            || mc.currentScreen instanceof HologramLibraryMaterialReviewScreen) mc.displayGuiScreen(null);
        return true;
    }

    private static Attempt activeAttempt() throws ReflectiveOperationException {
        Object active = field(HologramClientNativePlacement.class, "active").get(null);
        return active == null ? null : (Attempt) field(active.getClass(), "attempt").get(active);
    }

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
