// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;

import net.minecraft.client.Minecraft;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ScreenShotHelper;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.client.hologram.HologramTestLabKey.Key;
import com.miaokatze.gtmb.hologram.HologramDedicatedAssemblyProbe;
import com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe;
import com.miaokatze.gtmb.hologram.HologramRuntimeMetrics;
import com.miaokatze.gtmb.register.ProjectorRegistry;

import gregtech.api.metatileentity.BaseMetaTileEntity;

/** Drives the registered player's real picker and material dialog across a dedicated Forge connection. */
final class HologramCarriedControllerClient {

    private static final Key[] NUDGE_KEYS = { Key.UP, Key.DOWN, Key.LEFT, Key.RIGHT, Key.UP, Key.DOWN };

    private final Minecraft mc;
    private final Path output;
    private final String run;
    private final JsonObject receipt = new JsonObject();
    private long clickedAt;
    private int damage, expectedCells, nudgeCount, presetStep;
    private int[] secondAnchor;
    private int footprintWidth = 3, footprintHeight = 4;
    private com.google.gson.JsonArray counterSamples;
    private int digitPhoto;
    private Float priorGlow;
    private boolean center, second, centerCancelled, third;
    private HologramCarriedQuickProbe quick;
    private HologramPlacementViewProbe placementView;
    private long loadAt, prepareAt, cancelAt, pickedRevision, readyRevision;
    private HologramState cancelledModel;
    private boolean materialsOpened;
    private int lockedFacing = -1;
    private String draftSession = "";
    private HologramState lockedModel;
    private Object lockedMesh;
    private long meshAtLock, invalidationsAtLock;
    private NBTTagCompound nudgeMetrics;
    private int phase, ticks, phaseStarted;
    private boolean reviewOpened, reviewCaptured, switchTested;
    private boolean hudBeforePhoto;
    private long cancelledReview = -1;
    private long renderedFrames, firstFrame;
    private String requestedFrame = "";
    private int[] anchor;
    private HologramScreen screen;
    private final HologramFourMachineScreenVisit visit = new HologramFourMachineScreenVisit();

    HologramCarriedControllerClient(Minecraft mc, Path output, String run) {
        this.mc = mc;
        this.output = output;
        this.run = run;
    }

    boolean advance() throws Exception {
        ticks++;
        if (phase != 5 && ticks % 5 != 0) return false;
        if (phase == 0 && !Files.isRegularFile(output.resolve("server-0.json"))) return false;
        if (ticks % 100 == 0) {
            var diagnostic = new JsonObject();
            diagnostic.addProperty("runId", run);
            diagnostic.addProperty("phase", phase);
            diagnostic.addProperty(
                "screen",
                mc.currentScreen == null ? "world"
                    : mc.currentScreen.getClass()
                        .getName());
            var published = HologramClient.state;
            if (published != null) {
                var server = published.data;
                diagnostic.addProperty("serverStatus", server.getString("status"));
                diagnostic.addProperty("serverPurpose", server.getString("openPurpose"));
                diagnostic.addProperty("serverOpen", server.getBoolean("open"));
                diagnostic.addProperty("serverReview", server.getBoolean("blueprintAwaitingConfirmation"));
                diagnostic.addProperty("serverJob", server.getInteger("job"));
                diagnostic.addProperty("serverIntent", server.getLong("controllerIntentId"));
                diagnostic.addProperty("serverRevision", server.getLong("planRevision"));
            }
            diagnostic.addProperty("backgroundDetached", HologramBackgroundTasks.detached());
            diagnostic.addProperty("localSubmitting", HologramLocalPlacement.INSTANCE.submitting());
            if (placementView != null) diagnostic.add("placementView", receipt.get("placementView"));
            if (mc.currentScreen instanceof HologramScreen active) {
                var data = active.ui.session.state().data;
                if (phase == 5) {
                    diagnostic.addProperty("editorNotice", active.ui.session.notice);
                    diagnostic.addProperty("canPrepare", active.canPrepareCarriedPlacement());
                    diagnostic.addProperty(
                        "preparing",
                        (Boolean) HologramTestLabUiDiagnostics
                            .readDiagnosticField(active, "carriedPlacementPreparing"));
                    diagnostic.addProperty("carried", HologramLocalPlacement.INSTANCE.carried());
                    diagnostic.addProperty("targetReady", data.getBoolean("nativeTargetReady"));
                    diagnostic.addProperty("backgroundBusy", HologramBackgroundTasks.busy());
                    if (ticks - phaseStarted >= 100 && ticks - phaseStarted < 200) shot("prepare-diagnostics");
                }
                diagnostic.addProperty("materialDialog", active.ui.review.materialDialogOpen());
                diagnostic.addProperty("control55", active.ui.review.materialControlEnabled(55));
                diagnostic.addProperty("confirmation", active.ui.review.confirmation);
                diagnostic.addProperty("confirmedRevision", active.ui.review.confirmedRevision);
                diagnostic.addProperty("sessionRevision", active.ui.session.revision());
                diagnostic.addProperty("editable", active.ui.session.editable());
                diagnostic.addProperty("pendingQuote", active.ui.session.materialReviewPending());
                diagnostic.addProperty(
                    "dialogState",
                    active.ui.review.materialDialogProbeState()
                        .toString());
                diagnostic.addProperty("workspace", data.getString("editorWorkspace"));
                diagnostic.addProperty("status", data.getString("status"));
                diagnostic.addProperty("openPurpose", data.getString("openPurpose"));
                diagnostic.addProperty("reviewNonce", data.getLong("placementReviewNonce"));
                diagnostic
                    .addProperty("blueprintAwaitingConfirmation", data.getBoolean("blueprintAwaitingConfirmation"));
                diagnostic.addProperty("forceReady", data.getBoolean("forcePlacementReady"));
                diagnostic.addProperty("validating", data.getBoolean("placementValidating"));
                diagnostic.addProperty("nbtDrawer", active.ui.nbt.nbtDrawer());
                diagnostic.addProperty("networkDrawer", active.ui.bindings.networkDrawer);
                diagnostic.addProperty("identityDrawer", active.ui.identity.deidentificationDrawer());
                diagnostic.addProperty("aeReview", active.ui.ae.aeReview() != null);
                diagnostic.addProperty("aeNavigation", active.ui.ae.aeReviewNavigation() != null);
                diagnostic.addProperty("libraryDiscard", active.ui.library.discardReview());
                diagnostic.addProperty("libraryOverwrite", active.ui.library.overwriteReview());
                diagnostic.addProperty("presetSaveReview", active.ui.processing.processingPresetSaveReview);
                diagnostic.addProperty("tutorial", active.ui.tutorial.active());
                diagnostic.addProperty(
                    "rootValid",
                    active.panel()
                        .isValid());
                diagnostic.addProperty("renderedFrames", renderedFrames);
                var panels = new com.google.gson.JsonArray();
                for (var panel : active.getScreen()
                    .getPanelManager()
                    .getOpenPanels()) panels.add(new com.google.gson.JsonPrimitive(panel.getName()));
                diagnostic.add("panels", panels);
                if (phase == 6) shot("review-diagnostics");
            }
            HologramDedicatedConstructionProbe.write(output.resolve("carried-client-progress.json"), diagnostic);
            require(
                phaseStarted == 0 || ticks - phaseStarted < 1800,
                "Carried EBF step did not complete " + diagnostic);
        }
        if (mc.currentScreen instanceof HologramScreen active && active.ui.tutorial.active()) {
            HologramMuiProbeInput.key(active, (char) 0, org.lwjgl.input.Keyboard.KEY_ESCAPE);
            return false;
        }
        switch (phase) {
            case 0 -> {
                var held = mc.thePlayer.getHeldItem();
                if (held == null || held.getItem() != ProjectorRegistry.projector || !held.hasTagCompound())
                    return false;
                var ready = HologramDedicatedConstructionProbe.read(output.resolve("server-0.json"));
                anchor = new Gson().fromJson(ready.get("anchor"), int[].class);
                require(mc.theWorld.isAirBlock(anchor[0], anchor[1], anchor[2]), "Field controller already exists");
                receipt.addProperty(
                    "actor",
                    ready.get("actor")
                        .getAsString());
                if ("carried-controller-quick".equals(System.getProperty("gtmb.testlab.dedicatedScenario"))
                    || ready.has("quick") && ready.get("quick")
                        .getAsBoolean())
                    quick = new HologramCarriedQuickProbe(mc, receipt, output);
                center = ready.has("machine") && "center".equals(
                    ready.get("machine")
                        .getAsString());
                counterSamples = ready.getAsJsonArray("counterSamples");
                if (ready.has("footprintWidth")) footprintWidth = ready.get("footprintWidth")
                    .getAsInt();
                if (ready.has("footprintHeight")) footprintHeight = ready.get("footprintHeight")
                    .getAsInt();
                damage = ready.has("controllerDamage") ? ready.get("controllerDamage")
                    .getAsInt() : 1000;
                expectedCells = center ? ready.get("expectedCells")
                    .getAsInt() : 0;
                if (ready.has("secondAnchor"))
                    secondAnchor = new Gson().fromJson(ready.get("secondAnchor"), int[].class);
                receipt.addProperty(
                    "scenario",
                    quick != null ? "carried-controller-quick"
                        : center ? HologramDedicatedConstructionProbe.CARRIED_CENTER
                            : HologramDedicatedConstructionProbe.CARRIED);
                HologramRuntimeMetrics.setEnabled(true);
                receipt.addProperty("runId", run);
                screen = HologramScreen.localWorkspace(held, mc.thePlayer.dimension);
                visit.open(screen, () -> screen.openFrom(mc.currentScreen));
            }
            case 1 -> {
                if (!(mc.currentScreen instanceof HologramScreen active)) return false;
                screen = active;
                screen.ui.workspaces.activateProjection();
            }
            case 2 -> {
                if (!(mc.currentScreen instanceof HologramScreen active)) return false;
                screen = active;
                if (!screen.canChooseController() || !click("picker.choose")) return false;
            }
            case 3 -> {
                var active = HologramControllerPicker.class.getDeclaredField("active");
                active.setAccessible(true);
                var picker = active.get(null);
                if (picker == null) return false;
                Object layout = HologramTestLabUiDiagnostics.readDiagnosticField(picker, "layout");
                var row = (HologramControllerPickerLayout.Row) HologramTestLabUiDiagnostics
                    .readDiagnosticField(layout, "selected");
                if (row == null) return false;
                if (counterSamples != null && !counterPhotos(layout, row)) return false;
                require(
                    row.available == 3 && row.identity.contains("@" + damage + " "),
                    "Unexpected first controller row " + row.identity + " x" + row.available);
                receipt.addProperty("catalogCount", row.available);
                if (!presented("picker")) return false;
                shot("picker");
                if (!click("picker.load")) return false;
                loadAt = System.nanoTime();
            }
            case 4 -> {
                if (!(mc.currentScreen instanceof HologramScreen active)) return false;
                screen = active;
                if (!screen.carriedControllerMode() || !screen.canPrepareCarriedPlacement()) return false;
                var view = screen.ui.session.state();
                long revision = Math.max(1L, view.data.getLong("planRevision"));
                if (draftSession.isEmpty()) {
                    draftSession = view.session;
                    pickedRevision = revision;
                    require(!view.data.getBoolean("presetActive"), "Selection unexpectedly enabled a hatch preset");
                    receipt.addProperty("initialPresetActive", false);
                }
                if (!receipt.has("completeCells")) return false;
                if (!center && !view.data.getBoolean("presetActive")) {
                    if (presetStep == 0) {
                        if (!presented("editing")) return false;
                        if (control(94)) {
                            shot("editing");
                            presetStep++;
                        } else if (!materialsOpened && screen.ui.shell.targetBounds("launcher.4") != null) {
                            HologramMuiProbeInput.nativeTarget(screen, "launcher.4", new LinkedHashMap<>());
                            materialsOpened = true;
                        }
                    } else if (presetStep == 1) {
                        if (screen.ui.config.showCustomHatchPresetWindow()) {
                            if (click("preset.basic")) receipt.addProperty("openedBasePresets", true);
                        } else if (control(1701)) presetStep++;
                    } else if (presetStep == 2 && control(106)) presetStep++;
                    return false;
                }
                if (!center) require(
                    presetStep == 3 && view.data.getInteger("hatchTier") == 1,
                    "Manual LV hatch preset was not adopted");
                readyRevision = Math.max(readyRevision, revision);
                receipt.addProperty("controllerEditRevision", readyRevision);
                if (placementView == null)
                    placementView = new HologramPlacementViewProbe(mc, screen, output, run, receipt);
                if (!placementView.open()) return false;
            }
            case 5 -> {
                if (!placementView.advance()) return false;
                if (prepareAt == 0) prepareAt = placementView.prepareAt();
                if (quick != null) {
                    if (!quick.advance(anchor, second, third)) return false;
                    phase = third ? 13 : 7;
                    phaseStarted = ticks;
                    return false;
                }
                var local = HologramLocalPlacement.INSTANCE;
                if (mc.currentScreen != null || !local.carried()) return false;
                if (!switchTested && !second && !center && !local.locked()) {
                    int originalSlot = mc.thePlayer.inventory.currentItem;
                    int otherSlot = (originalSlot + 1) % 9;
                    mc.thePlayer.inventory.currentItem = otherSlot;
                    local.tick();
                    require(
                        local.active() && !local.activeHeld() && local.worldDisplay(System.nanoTime()) == null,
                        "Switching away did not pause and hide carried placement cleanly");
                    mc.thePlayer.inventory.currentItem = originalSlot;
                    local.tick();
                    require(
                        local.activeHeld() && local.worldDisplay(System.nanoTime()) == local.display(),
                        "Switching back to projector did not resume carried placement");
                    receipt.addProperty("itemSwitchResumed", true);
                    switchTested = true;
                    return false;
                }
                if (!local.locked()) {
                    if (!presented("moving")) return false;
                    long movingAt = System.nanoTime();
                    receipt.addProperty("prepareToWorldNanos", movingAt - prepareAt);
                    placementView.movingFrame(movingAt);
                    shot("moving");
                    local.lock(anchor);
                    return false;
                }
                var witness = MiaoVisonLiteRenderer.lastWorldRenderWitness();
                if (witness == null || witness.state != local.display()
                    || !java.util.Arrays.equals(witness.anchor(), local.anchor())) return false;
                if (lockedModel == null) {
                    lockedModel = local.display();
                    lockedMesh = worldMesh();
                    require(lockedMesh != null, "Lock did not render a resident native mesh");
                    meshAtLock = worldMetric("meshBuilds");
                    invalidationsAtLock = worldMetric("sectionInvalidations");
                    nudgeMetrics = HologramRuntimeMetrics.snapshot();
                    if (!center) {
                        int[] pivot = local.pivot();
                        var controller = lockedModel.regions.at(pivot[0], pivot[1], pivot[2]);
                        require(
                            controller != null && controller.anchor && controller.targetFacing >= 0,
                            "Locked controller has no declared front");
                        var baseFront = net.minecraftforge.common.util.ForgeDirection
                            .getOrientation(controller.targetFacing);
                        int[] rotated = local.previewPose()
                            .apply(baseFront.offsetX, baseFront.offsetY, baseFront.offsetZ);
                        lockedFacing = facingFromVector(rotated);
                        receipt.addProperty("lockedControllerFacing", lockedFacing);
                    }
                    shot("locked");
                }
                require(local.display() == lockedModel && lockedMesh == worldMesh(), "Nudge rebuilt world geometry");
                if (nudgeCount < 20) {
                    nudgeWithKeys(local, nudgeCount++);
                    return false;
                }
                var after = HologramRuntimeMetrics.snapshot();
                long bytes = receivedSnapshotBytes(after) - receivedSnapshotBytes(nudgeMetrics);
                long decodes = after.getCompoundTag("queues")
                    .getLong("paletteSnapshotsDecoded")
                    - nudgeMetrics.getCompoundTag("queues")
                        .getLong("paletteSnapshotsDecoded");
                receipt.addProperty("nudgeCount", nudgeCount);
                receipt.addProperty("nudgeGeometryBytes", bytes);
                receipt.addProperty("nudgeDecodes", decodes);
                long builds = worldMetric("meshBuilds") - meshAtLock;
                long invalidations = worldMetric("sectionInvalidations") - invalidationsAtLock;
                receipt.addProperty("geometryBytesAtLock", receivedSnapshotBytes(nudgeMetrics));
                receipt.addProperty("meshBuildsAtLock", meshAtLock);
                receipt.addProperty("nudgeMeshBuilds", builds);
                receipt.addProperty("nudgeSectionInvalidations", invalidations);
                require(
                    meshAtLock > 0 && builds == 0 && invalidations == 0,
                    "Movement rebuilt or invalidated the resident world model");
                require(
                    bytes == 0 && decodes == 0 && java.util.Arrays.equals(local.anchor(), anchor),
                    "Continuous local placement changed the snapshot or failed to return to its original anchor");
                lockedModel = null;
                lockedMesh = null;
                nudgeCount = 0;
                if (center) {
                    cancelAt = System.nanoTime();
                    local.cancel();
                    require(HologramLocalPlacement.INSTANCE.display() == null, "Cancel kept the world placement");
                    receipt.addProperty("editRestored", true);
                    receipt.addProperty("cancelToEditableNanos", Math.max(1L, System.nanoTime() - cancelAt));
                    receipt.addProperty("cancelToCompleteFrameNanos", Math.max(1L, System.nanoTime() - cancelAt));
                    HologramDedicatedConstructionProbe.write(output.resolve("client-0.json"), receipt);
                    return true;
                }
                local.use(false);
            }
            case 6 -> {
                if (!(mc.currentScreen instanceof HologramLibraryMaterialReviewScreen review)) {
                    if (mc.currentScreen == null && cancelledReview > 0 && HologramLocalPlacement.INSTANCE.locked())
                        HologramLocalPlacement.INSTANCE.use(false);
                    return false;
                }
                if (!reviewCaptured) {
                    shot("review-open");
                    reviewCaptured = true;
                }
                if (!review.localSubmitAvailable()) return false;
                if (cancelledReview < 0) {
                    if (!presented("cancel-review")) return false;
                    cancelledReview = 1;
                    shot("cancel-review");
                    review.localAction(HologramMaterialConfirmationDialog.LocalAction.BACK);
                    receipt.addProperty("cancelledReview", cancelledReview);
                    reviewOpened = reviewCaptured = false;
                    return false;
                }
                if (!presented("materials")) return false;
                long acceptedReview = second ? 3L : 2L;
                if (second) receipt.addProperty("secondReviewNonce", acceptedReview);
                else receipt.addProperty("acceptedReview", acceptedReview);
                shot("materials");
                if (!second && System.getProperty("gtmb.testlab.motionTrace") != null) {
                    HologramPaidMotionTrace.arm();
                    clickedAt = System.nanoTime();
                }
                review.localAction(HologramMaterialConfirmationDialog.LocalAction.SUBMIT);
            }
            case 7 -> {
                if (!(mc.theWorld.getTileEntity(anchor[0], anchor[1], anchor[2]) instanceof BaseMetaTileEntity base)
                    || base.getMetaTileID() != damage) return false;
                if (mc.currentScreen != null) mc.displayGuiScreen(null);
            }
            case 8 -> {
                if (!presented("construction")) return false;
                shot("construction");
            }
            case 9 -> {
                var formed = output.resolve(second ? "server-2.json" : "server-1.json");
                if (!Files.isRegularFile(formed)) return false;
                var state = HologramDedicatedConstructionProbe.read(formed);
                require(
                    run.equals(
                        state.get("runId")
                            .getAsString())
                        && state.get("nativeFormed")
                            .getAsBoolean(),
                    "The native formation signal belongs to another world");
                int visible = 0;
                for (int y = 0; y < footprintHeight; y++) for (int z = 0; z < footprintWidth; z++)
                    for (int x = -footprintWidth / 2; x <= footprintWidth / 2; x++)
                        if (!mc.theWorld.isAirBlock(anchor[0] + x, anchor[1] + y, anchor[2] + z)) visible++;
                if (visible != state.get("physicalBlocks")
                    .getAsInt() || !presented("formed")) return false;
                var placed = (BaseMetaTileEntity) mc.theWorld.getTileEntity(anchor[0], anchor[1], anchor[2]);
                int formedFacing = placed.getFrontFacing()
                    .ordinal();
                if (second && quick != null) require(
                    formedFacing == receipt.get("quickRestoredFacing")
                        .getAsInt(),
                    "Second paid controller differs from the restored preview front");
                if (lockedFacing >= 0) require(formedFacing == lockedFacing, "Placed controller changed front");
                receipt.addProperty("formedControllerFacing", formedFacing);
                shot("formed");
                receipt.addProperty("visiblePhysicalBlocks", visible);
                receipt.addProperty(
                    "formedScreenshot",
                    second ? "screenshots/carried-second-formed.png" : "screenshots/carried-formed.png");
                hudBeforePhoto = mc.gameSettings.hideGUI;
                mc.gameSettings.hideGUI = true;
            }
            case 10 -> {
                // Formation can precede the last mask and section upload. Keep the original phase deadline.
                if (clickedAt != 0 && HologramDedicatedAssemblyProbe.expected()
                    && !HologramPaidMotionTrace.nativeDrained()) return false;
                if (!presented("formed-clean")) return false;
                try {
                    shot("formed-clean");
                } finally {
                    mc.gameSettings.hideGUI = hudBeforePhoto;
                }
                if (clickedAt != 0) {
                    HologramPaidMotionTrace.finish(receipt, clickedAt);
                    clickedAt = 0;
                }
                HologramDedicatedConstructionProbe
                    .write(output.resolve(second ? "client-1.json" : "client-0.json"), receipt);
                if (second && quick != null) {
                    phase = 12;
                    phaseStarted = ticks;
                    return false;
                }
                if (secondAnchor == null || second) return true;
            }
            case 11 -> {
                if (!Files.isRegularFile(output.resolve("server-3.json"))) return false;
                require(
                    run.equals(
                        HologramDedicatedConstructionProbe.read(output.resolve("server-3.json"))
                            .get("runId")
                            .getAsString()),
                    "Second stock belongs to another run");
                anchor = secondAnchor;
                require(mc.theWorld.isAirBlock(anchor[0], anchor[1], anchor[2]), "Second site was occupied");
                var local = HologramLocalPlacement.INSTANCE;
                if (!local.carried() || local.locked() || local.submitting()) return false;
                if (!repeatFromDock(local, "repeat")) return false;
                receipt.addProperty("secondPrepareAttached", true);
                second = true;
                reviewOpened = reviewCaptured = false;
                phase = 5;
                phaseStarted = ticks;
                return false;
            }
            case 12 -> {
                if (!Files.isRegularFile(output.resolve("server-4.json"))) return false;
                var ready = HologramDedicatedConstructionProbe.read(output.resolve("server-4.json"));
                require(
                    run.equals(
                        ready.get("runId")
                            .getAsString()),
                    "Third site belongs to another run");
                var local = HologramLocalPlacement.INSTANCE;
                if (!local.carried() || local.locked() || local.submitting()) return false;
                if (!repeatFromDock(local, "repeat-third")) return false;
                anchor = new Gson().fromJson(ready.get("anchor"), int[].class);
                third = true;
                phase = 5;
                phaseStarted = ticks;
                return false;
            }
            case 13 -> {
                var local = HologramLocalPlacement.INSTANCE;
                if (local.submitting() || HologramBackgroundTasks.busy()) return false;
                require(mc.theWorld.isAirBlock(anchor[0], anchor[1], anchor[2]), "Rejected placement wrote an anchor");
                receipt.addProperty("quickRejectedIntent", 3L);
                receipt.addProperty("quickRejectStatus", "rejected-shortage");
                HologramDedicatedConstructionProbe.write(output.resolve("client-2.json"), receipt);
                return true;
            }
            default -> throw new IllegalStateException("Unknown carried EBF step");
        }
        phase++;
        phaseStarted = ticks;
        return false;
    }

    @SuppressWarnings("unchecked")
    private boolean counterPhotos(Object layout, HologramControllerPickerLayout.Row selected) throws Exception {
        int samples = counterSamples.size() + 1;
        if (digitPhoto >= samples * 2) return true;
        var rows = (java.util.List<HologramControllerPickerLayout.Row>) HologramTestLabUiDiagnostics
            .readDiagnosticField(layout, "matches");
        int sample = digitPhoto / 2;
        int id = sample == samples - 1 ? damage
            : counterSamples.get(sample)
                .getAsJsonObject()
                .get("damage")
                .getAsInt();
        int count = sample == samples - 1 ? 3
            : counterSamples.get(sample)
                .getAsJsonObject()
                .get("count")
                .getAsInt();
        String stage = "count-" + count + ((digitPhoto & 1) == 0 ? "-on" : "-off");
        if (!selected.identity.contains("@" + id + " ")) {
            for (int i = 0; i < rows.size(); i++) {
                if (rows.get(i).identity.contains("@" + id + " ")) {
                    require(click("picker.row." + i), "Cannot select the native counter sample " + id);
                    return false;
                }
            }
            throw new IllegalStateException("Missing counter sample " + id);
        }
        require(selected.available == count, "Catalog did not retain the real controller count " + count);
        if (priorGlow == null) priorGlow = com.miaokatze.miaoui.core.UiClock.glowIntensity();
        com.miaokatze.miaoui.core.UiClock.setGlowIntensity((digitPhoto & 1) == 0 ? 1f : 0f);
        if (!presented(stage)) return false;
        try {
            shot(stage);
            digitPhoto++;
        } finally {
            com.miaokatze.miaoui.core.UiClock.setGlowIntensity(priorGlow);
        }
        return digitPhoto >= samples * 2;
    }

    private boolean control(int id) throws Exception {
        String name = "control." + id;
        if (screen.ui.shell.targetBounds(name) == null) return false;
        HologramMuiProbeInput.nativeTarget(screen, name, new LinkedHashMap<>());
        return true;
    }

    private static Object worldMesh() throws ReflectiveOperationException {
        var field = MiaoVisonLiteRenderer.class.getDeclaredField("nativeWorldMesh");
        field.setAccessible(true);
        return HologramTestLabUiDiagnostics.readDiagnosticField(field.get(null), "mesh");
    }

    private static long worldMetric(String key) throws ReflectiveOperationException {
        var field = MiaoVisonLiteRenderer.class.getDeclaredField("nativeWorldMesh");
        field.setAccessible(true);
        return (Long) HologramTestLabUiDiagnostics.readDiagnosticField(field.get(null), key);
    }

    private static long receivedSnapshotBytes(NBTTagCompound metrics) {
        var network = metrics.getCompoundTag("network");
        return network.getCompoundTag("state")
            .getLong("s2cRxBytes")
            + network.getCompoundTag("fragment")
                .getLong("s2cRxBytes");
    }

    private boolean click(String key) throws Exception {
        return HologramMuiProbeInput.clickNamed(screen, key, new LinkedHashMap<>());
    }

    private static Thread repeatInput;
    private static java.lang.ref.WeakReference<Object> repeatField = new java.lang.ref.WeakReference<>(null);

    static boolean repeatField(Object screen) {
        return repeatInput()
            || screen != null && screen == repeatField.get() && Minecraft.getMinecraft().currentScreen == screen;
    }

    static boolean repeatInput() {
        return repeatInput == Thread.currentThread();
    }

    private boolean repeatFromDock(HologramLocalPlacement local, String stage) {
        require(!local.active() && local.display() == null && !local.locked(), "Completed ghost still active");
        if (!local.canRepeat()) return false;
        if (mc.currentScreen == null) {
            repeatInput = Thread.currentThread();
            try {
                HologramFieldScreen.begin();
                if (HologramFieldScreen.open()) repeatField = new java.lang.ref.WeakReference<>(mc.currentScreen);
            } finally {
                repeatInput = null;
            }
            receipt.addProperty(stage + "PrivateFocus", !org.lwjgl.opengl.Display.isActive());
            return false;
        }
        if (!(mc.currentScreen instanceof HologramFieldScreen field)) return false;
        var dock = HologramDock.INSTANCE;
        var face = dock.face();
        var action = face.repeatable ? HologramDockFace.Action.REPEAT : HologramDockFace.Action.PRIMARY;
        if (!dock.visible() || !(face.repeatable || "REPEAT".equals(face.context))
            || !face.enabled(action)
            || dock.shownHeight() < face.expandedHeight()
            || !presented(stage)) return false;
        int x = dock.x() + face.left(action) + face.width(action) / 2;
        int y = dock.y() + face.top(action) + face.height(action) / 2;
        if (face.hit(x - dock.x(), y - dock.y()) != action) return false;
        shot(stage);
        dock.press(x, y, 0);
        dock.release(x, y, 0);
        if (!local.activeHeld()) return false;
        require(!local.locked() && !local.submitting() && !local.canRepeat(), "Repeat reused a lock or review");
        receipt.addProperty(stage + "Action", action.name());
        receipt.addProperty(stage + "Unlocked", true);
        field.keyTyped((char) 0, org.lwjgl.input.Keyboard.KEY_ESCAPE);
        require(mc.currentScreen == null && local.activeHeld(), "Leaving Field cancelled the next preview");
        return true;
    }

    private void shot(String stage) {
        ScreenShotHelper.saveScreenshot(
            output.toFile(),
            "carried-" + (second ? "second-" : "") + stage + ".png",
            mc.displayWidth,
            mc.displayHeight,
            mc.getFramebuffer());
    }

    private static void nudgeWithKeys(HologramLocalPlacement local, int step) throws ReflectiveOperationException {
        int direction = step % NUDGE_KEYS.length;
        boolean vertical = direction >= 4;
        int[] before = local.anchor()
            .clone();
        try (var arrow = HologramTestLabKey.bind(NUDGE_KEYS[direction]); var alt = HologramTestLabKey.bind(Key.ALT)) {
            alt.set(vertical);
            arrow.set(true);
            local.input(true, false);
            arrow.set(false);
            alt.set(false);
            local.input(true, false);
        }
        int[] after = local.anchor();
        int dy = after[1] - before[1];
        int horizontal = Math.abs(after[0] - before[0]) + Math.abs(after[2] - before[2]);
        require(
            vertical ? dy == (direction == 4 ? 1 : -1) && horizontal == 0 : dy == 0 && horizontal == 1,
            "Native arrow input did not move the locked model by one block at step " + step);
    }

    private static int facingFromVector(int[] v) {
        for (var dir : net.minecraftforge.common.util.ForgeDirection.VALID_DIRECTIONS)
            if (dir.offsetX == v[0] && dir.offsetY == v[1] && dir.offsetZ == v[2]) return dir.ordinal();
        return -1;
    }

    void frame() {
        if (clickedAt != 0) HologramPaidMotionTrace.frame(mc, output, clickedAt);
        renderedFrames++;
        if (placementView != null) placementView.frame(renderedFrames);
        if (loadAt == 0 || !(mc.currentScreen instanceof HologramScreen active)) return;
        if (!active.carriedControllerMode()) return;
        var view = active.ui.session.state();
        if (!receipt.has("firstEditableNanos") && active.canPrepareCarriedPlacement())
            receipt.addProperty("firstEditableNanos", System.nanoTime() - loadAt);
        if (receipt.has("completeCells")) return;
        var drawn = HologramRenderer.editorMaterialPresentation();
        if (drawn == null || drawn.state().cells != view.cells
            || drawn.drawnAtNanos() < loadAt
            || !drawn.complete()
            || !drawn.bodyMaterial()
            || drawn.submittedCells() <= 0) return;
        if (expectedCells > 0 && view.cells.size() != expectedCells) return;
        receipt.addProperty("expectedCells", expectedCells == 0 ? view.cells.size() : expectedCells);
        receipt.addProperty("completeCells", view.cells.size());
        receipt.addProperty("submittedCells", drawn.submittedCells());
        receipt.addProperty("completeFrameNanos", drawn.drawnAtNanos() - loadAt);
        if (center) shot("center-complete");
    }

    private boolean presented(String stage) {
        if (!requestedFrame.equals(stage)) {
            requestedFrame = stage;
            firstFrame = renderedFrames;
        }
        return renderedFrames - firstFrame >= 2;
    }

}
