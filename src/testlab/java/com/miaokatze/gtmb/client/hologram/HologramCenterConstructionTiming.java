// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;

import org.lwjgl.input.Keyboard;

import com.miaokatze.gtmb.client.hologram.HologramMaterialConfirmationDialog.LocalAction;
import com.miaokatze.gtmb.hologram.HologramCenterNeighborRuntimeProbe;
import com.miaokatze.gtmb.hologram.HologramNativeLocalConstruction.Attempt;
import com.miaokatze.gtmb.hologram.HologramNativeLocalConstruction.Phase;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintPairStore;
import com.miaokatze.gtmb.testlab.costs.FinalizedTargetAudit;

import gregtech.api.metatileentity.BaseMetaTileEntity;

/** Explicit host-only A/B timing of actual center and same-file construction. */
final class HologramCenterConstructionTiming {

    static final String PROFILE = "center-construction-timing";
    private static final String BLUEPRINT = HologramCenterNeighborRuntimeProbe.MEASUREMENT_BLUEPRINT;
    private static final long FORMATION_WAIT_NANOS = 35_000_000_000L;
    private static final long FRAME_WAIT_NANOS = 65_000_000_000L;
    private final Map<String, Object> structure = new LinkedHashMap<>(), blueprint = new LinkedHashMap<>();
    private final HologramClientLibrary originalStore, ownedStore;
    private final Field libraryStore, nativeMesh, blueprintDialog;
    private final HologramCenterNeighborRuntimeProbe center;
    private final int x, y, z, controller, total;
    private final NBTTagCompound options;
    private volatile NativeBlueprintPairStore.Receipt receipt;
    private volatile int requested = 1, prepared, auditRequested, audited;
    private volatile NBTTagCompound audit, formation;
    private volatile long formedAt;
    private HologramScreen screen;
    private HologramFourMachineWireAudit wire;
    private Attempt attempt;
    private int phase, beginBefore, materialVisit;
    private long selectedRevision, materialDrawsBefore, firstPreviewFrame;
    private long[] materialCalls, confirmedCalls;
    private boolean materialEvaluated;
    private long phaseStarted = System.nanoTime(), materialOpened, confirmed, terminalSeen, reopen, fullFrame;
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
        options.setTag("nativeHatchChoices", center.constructionChoices());
        parent.put("centerConstructionTimings", Arrays.asList(structure, blueprint));
        parent.put(
            "constructionTimingScope",
            "Actual non-OP creative native writes in the same owned 5-sector footprint; separate survival regression required for payment");
        parent.put("constructionTimingSourceCells", total);
        parent.put("constructionTimingSourceDigest", evidence.getString("actualCellsDigest"));
        structure.put("kind", "structure");
        blueprint.put("kind", "saved-blueprint");
        blueprint.put("nbtSelection", Arrays.asList("mFacing", "mColor"));
        HologramEditorPreferences.get(Minecraft.getMinecraft().mcDataDir)
            .finish("projection", false);
        libraryStore.set(library, ownedStore);
    }

    void server() throws Exception {
        if (receipt == null) {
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
                audit = center.verifyTimedConstructionWorld(next == 2);
                audited = next;
            }
        }
    }

    boolean client(Minecraft mc) throws Exception {
        require(System.nanoTime() - phaseStarted < 180_000_000_000L, "Center timing stage timed out: " + phase);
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
                if (materialVisit == 0) reportPreview(structure, "configuredFiveSectors");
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
                if (!materialEvaluated || !present("materials.control.55")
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
                // Both arms clear the same originally owned air footprint between native tasks.
                mc.displayGuiScreen(null);
                screen = null;
                requested = 2;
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
                var hit = mc.objectMouseOver;
                try {
                    // Inject the owned coordinate into the same click receiver as other native saved placement tests.
                    mc.objectMouseOver = new MovingObjectPosition(
                        anchor[0],
                        anchor[1] - 1,
                        anchor[2],
                        1,
                        Vec3.createVectorHelper(anchor[0] + .5, anchor[1], anchor[2] + .5));
                    placement.use(false);
                } finally {
                    mc.objectMouseOver = hit;
                }
                require(
                    placement.locked() && Arrays.equals(placement.anchor(), anchor),
                    "Saved center placement did not lock the same footprint");
                blueprint
                    .put("placementStateReadyNanos", System.nanoTime() - (long) blueprint.remove("placementOpenNanos"));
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
                if (!materialEvaluated || !review.localSubmitAvailable() || !frame.ready()) return false;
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
                var open = HologramUiLibrary.class
                    .getDeclaredMethod("sendPresetSwitch", String.class, String.class, boolean.class);
                open.setAccessible(true);
                beginPreview();
                blueprint.put("reopenMode", "saved-blueprint");
                open.invoke(screen.ui.library, "editPreset", BLUEPRINT, false);
            }
            case 13 -> {
                if (fullFrame == 0 && System.nanoTime() - reopen < FRAME_WAIT_NANOS) return false;
                if (audited != 2) return false;
                reportAudit(blueprint);
                finishReopen(blueprint);
                mc.displayGuiScreen(null);
                return true;
            }
            default -> throw new IllegalStateException("Unknown center construction timing phase " + phase);
        }
        phase++;
        phaseStarted = System.nanoTime();
        return false;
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
    }

    private void evaluateFirstMaterialFrame(Map<String, Object> row, NBTTagCompound pane) {
        if (materialEvaluated || !pane.getBoolean("open") || pane.getLong("drawnFrames") <= materialDrawsBefore) return;
        materialEvaluated = true;
        String field = materialVisit == 0 ? "firstMaterialFrame" : "reopenedMaterialFrame";
        var frame = new LinkedHashMap<String, Object>();
        frame.put("firstDrawNanos", System.nanoTime() - materialOpened);
        frame.put("rows", pane.getInteger("rows"));
        frame.put("confirmAvailable", pane.getBoolean("submitAvailable"));
        frame.put("blocker", pane.getString("submitBlocker"));
        row.put(field, frame);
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
        if (gui != screen || fullFrame != 0 || phase != 1 && phase != 2 && phase != 6 && phase != 13) return;
        var state = screen.ui.session.state();
        if (phase == 1 && (!state.data.getBoolean("nativeTargetReady") || state.cells.size() <= 1)) return;
        if (phase == 2 && !fiveSectorsShown()) return;
        if (phase == 6 && (reopenedFormed ? !state.data.getBoolean("nativeSiteSnapshot") : !fiveSectorsShown())) return;
        if (phase == 13 && (state.nativeViewport == null || !receipt.physicalHash.equals(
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
            && render.getInteger("presentedVisibleCellCount") > 0) firstPreviewFrame = System.nanoTime();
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
        if (mc.currentScreen == screen || mc.currentScreen instanceof HologramLibraryMaterialReviewScreen)
            mc.displayGuiScreen(null);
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
