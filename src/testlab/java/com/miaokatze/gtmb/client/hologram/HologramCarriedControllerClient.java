// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;

import net.minecraft.client.Minecraft;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ScreenShotHelper;

import com.cleanroommc.modularui.api.widget.IWidget;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.client.hologram.HologramTestLabKey.Key;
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
    private int damage, expectedCells, nudgeCount, presetStep;
    private int[] secondAnchor;
    private int footprintWidth = 3, footprintHeight = 4;
    private com.google.gson.JsonArray counterSamples;
    private int digitPhoto;
    private Float priorGlow;
    private boolean center, second, centerCancelled, third;
    private HologramCarriedQuickProbe quick;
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
    private boolean reviewOpened, reviewCaptured;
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
            if (mc.currentScreen instanceof HologramScreen active) {
                var data = active.ui.session.state().data;
                diagnostic.addProperty("materialDialog", active.ui.review.materialDialogOpen());
                diagnostic.addProperty("control55", active.ui.review.materialControlEnabled(55));
                diagnostic.addProperty("confirmation", active.ui.review.confirmation());
                diagnostic.addProperty("confirmedRevision", active.ui.review.confirmedRevision());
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
                diagnostic.addProperty("networkDrawer", active.ui.bindings.networkDrawer());
                diagnostic.addProperty("identityDrawer", active.ui.identity.deidentificationDrawer());
                diagnostic.addProperty("aeReview", active.ui.ae.aeReview() != null);
                diagnostic.addProperty("aeNavigation", active.ui.ae.aeReviewNavigation() != null);
                diagnostic.addProperty("libraryDiscard", active.ui.library.discardReview());
                diagnostic.addProperty("libraryOverwrite", active.ui.library.overwriteReview());
                diagnostic.addProperty("presetSaveReview", active.ui.processing.processingPresetSaveReview());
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
                var state = HologramClient.state;
                if (!HologramCarriedEditor.editing(state)) return false;
                if (!(mc.currentScreen instanceof HologramScreen)) {
                    if (mc.currentScreen == null && (second || centerCancelled || cancelledReview >= 0)) {
                        if (second) receipt.addProperty("detachedBeforeSecondOpen", HologramBackgroundTasks.detached());
                        HologramColdOpenTiming.useProjectorInAir(mc);
                        if (mc.currentScreen instanceof HologramScreen editor && !editor.ui.workspaces.projection())
                            editor.ui.workspaces.activateProjection();
                    }
                    return false;
                }
                screen = (HologramScreen) mc.currentScreen;
                if (!HologramCarriedEditor.canPrepare(screen.ui)) return false;
                var view = screen.ui.session.state();
                long revision = view.data.getLong("controllerEditRevision");
                if (draftSession.isEmpty()) {
                    draftSession = state.session;
                    pickedRevision = revision;
                    require(!view.data.getBoolean("presetActive"), "Selection unexpectedly enabled a hatch preset");
                    receipt.addProperty("initialPresetActive", false);
                }
                require(draftSession.equals(state.session), "Inventory draft was replaced");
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
                    presetStep == 3 && revision > pickedRevision && view.data.getInteger("hatchTier") == 1,
                    "Manual LV hatch preset was not adopted");
                if (readyRevision != 0) require(readyRevision == revision, "Reusable inventory draft changed");
                readyRevision = revision;
                receipt.addProperty("controllerEditRevision", revision);
                if (centerCancelled) {
                    if (!receipt.has("cancelToEditableNanos") || !receipt.has("cancelToCompleteFrameNanos"))
                        return false;
                    require(HologramLocalPlacement.INSTANCE.display() == null, "Cancel kept the world placement");
                    receipt.addProperty("editRestored", true);
                    HologramDedicatedConstructionProbe.write(output.resolve("client-0.json"), receipt);
                    return true;
                }
                if (second) {
                    require(!HologramBackgroundTasks.detached(), "Previous job still owns the second editor");
                    receipt.addProperty("secondPrepareAttached", true);
                }
                if (!click("picker.prepare")) return false;
                prepareAt = System.nanoTime();
            }
            case 5 -> {
                if (quick != null) {
                    if (!quick.advance(anchor, second, third)) return false;
                    phase = third ? 13 : 7;
                    phaseStarted = ticks;
                    return false;
                }
                var local = HologramLocalPlacement.INSTANCE;
                if (mc.currentScreen != null || !local.carried()) return false;
                var state = HologramClient.state;
                require(state.data.getLong("controllerEditRevision") == readyRevision, "World model lost its draft");
                if (!local.locked()) {
                    if (!presented("moving")) return false;
                    require(
                        local.display().cells == state.cells && local.display().regions == state.regions,
                        "World projection copied draft geometry");
                    receipt.addProperty("prepareToWorldNanos", System.nanoTime() - prepareAt);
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
                        lockedFacing = controller.targetFacing;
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
                    cancelledModel = local.display();
                    cancelAt = System.nanoTime();
                    local.cancel();
                    centerCancelled = true;
                    phase = 4;
                    phaseStarted = ticks;
                    return false;
                }
                local.use(false);
            }
            case 6 -> {
                if (!(mc.currentScreen instanceof HologramScreen active)) return false;
                screen = active;
                if (!reviewCaptured) {
                    shot("review-open");
                    reviewCaptured = true;
                }
                require(
                    !screen.ui.identity.deidentificationDrawer() && !screen.ui.identity.hasPlacementIdentityChoices(),
                    "A carried controller offered identity editing reserved for an authored blueprint");
                if (!screen.ui.review.materialDialogOpen() && !screen.ui.review.confirmation() && !reviewOpened) {
                    for (String key : new String[] { "control.50", "launcher.8" }) {
                        if (screen.ui.shell.targetBounds(key) != null) {
                            HologramMuiProbeInput.nativeTarget(screen, key, new LinkedHashMap<>());
                            reviewOpened = true;
                            break;
                        }
                    }
                    return false;
                }
                if (!screen.ui.review.materialDialogOpen() || !screen.ui.review.materialControlEnabled(55))
                    return false;
                if (cancelledReview < 0) {
                    if (!presented("cancel-review")) return false;
                    cancelledReview = screen.ui.session.state().data.getLong("placementReviewNonce");
                    shot("cancel-review");
                    HologramMuiProbeInput.nativeTarget(screen, "materials.control.54", new LinkedHashMap<>());
                    receipt.addProperty("cancelledReview", cancelledReview);
                    reviewOpened = reviewCaptured = false;
                    phase = 4;
                    phaseStarted = ticks;
                    return false;
                }
                if (!presented("materials")) return false;
                long acceptedReview = screen.ui.session.state().data.getLong("placementReviewNonce");
                require(
                    acceptedReview > cancelledReview,
                    "Relocking did not replace the cancelled construction review");
                if (second) {
                    require(
                        acceptedReview > receipt.get("acceptedReview")
                            .getAsLong(),
                        "Second construction reused the paid review");
                    receipt.addProperty("secondReviewNonce", acceptedReview);
                }
                receipt.addProperty("acceptedReview", acceptedReview);
                shot("materials");
                HologramMuiProbeInput.nativeTarget(screen, "materials.control.55", new LinkedHashMap<>());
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
                if (!presented("formed-clean")) return false;
                try {
                    shot("formed-clean");
                } finally {
                    mc.gameSettings.hideGUI = hudBeforePhoto;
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
                second = true;
                reviewOpened = reviewCaptured = false;
                phase = 4;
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
                anchor = new Gson().fromJson(ready.get("anchor"), int[].class);
                third = true;
                phase = 4;
                phaseStarted = ticks;
                return false;
            }
            case 13 -> {
                var state = HologramClient.state;
                if (!HologramCarriedEditor.editing(state)
                    || state.data.getLong("controllerIntentId") <= receipt.get("quickLockedSkipIntent")
                        .getAsLong())
                    return false;
                require(mc.theWorld.isAirBlock(anchor[0], anchor[1], anchor[2]), "Rejected placement wrote an anchor");
                receipt.addProperty("quickRejectedIntent", state.data.getLong("controllerIntentId"));
                receipt.addProperty("quickRejectStatus", state.data.getString("status"));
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
        var widgets = new ArrayDeque<IWidget>();
        widgets.addAll(
            screen.getScreen()
                .getPanelManager()
                .getOpenPanels());
        while (!widgets.isEmpty()) {
            IWidget widget = widgets.removeFirst();
            if (key.equals(widget.getName()) && screen.ui.shell.nativeWidgetBounds(widget) != null) {
                HologramMuiProbeInput.nativeAttachedWidget(screen, key, widget, new LinkedHashMap<>());
                return true;
            }
            widgets.addAll(widget.getChildren());
        }
        return false;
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

    void frame() {
        renderedFrames++;
        if (loadAt == 0 || !(mc.currentScreen instanceof HologramScreen active)) return;
        var view = active.ui.session.state();
        if (!HologramCarriedEditor.editing(view)) return;
        if (!receipt.has("firstEditableNanos") && HologramCarriedEditor.canPrepare(active.ui))
            receipt.addProperty("firstEditableNanos", System.nanoTime() - loadAt);
        if (cancelAt > 0) {
            if (!draftSession.equals(view.session) || view.cells != cancelledModel.cells
                || view.data.getLong("controllerEditRevision") != readyRevision) return;
            if (!receipt.has("cancelToEditableNanos") && HologramCarriedEditor.canPrepare(active.ui))
                receipt.addProperty("cancelToEditableNanos", System.nanoTime() - cancelAt);
            if (receipt.has("cancelToCompleteFrameNanos")) return;
        } else if (receipt.has("completeCells")) return;
        var drawn = HologramRenderer.editorMaterialPresentation();
        if (drawn == null || drawn.state().cells != view.cells
            || drawn.drawnAtNanos() < Math.max(cancelAt, loadAt)
            || !drawn.complete()
            || !drawn.bodyMaterial()
            || drawn.submittedCells() <= 0) return;
        if (expectedCells > 0 && view.cells.size() != expectedCells) return;
        if (cancelAt > 0) {
            receipt.addProperty("cancelToCompleteFrameNanos", drawn.drawnAtNanos() - cancelAt);
            return;
        }
        var timing = HologramControllerPicker.lastTiming();
        if (timing != null && view.session.equals(timing.session())) {
            receipt.addProperty("selectionToDecodedNanos", timing.selectionToDecodedNanos());
            receipt.addProperty("decodedToIndexReadyNanos", timing.decodedToIndexReadyNanos());
            receipt.addProperty("indexReadyToInstallAckNanos", timing.indexReadyToInstallAckNanos());
            receipt.addProperty("backgroundIndex", timing.backgroundIndex());
        }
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

    private static void require(boolean accepted, String message) {
        if (!accepted) throw new IllegalStateException(message);
    }
}
