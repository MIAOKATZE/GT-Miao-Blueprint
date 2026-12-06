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
import com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe;
import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.register.ProjectorRegistry;

import gregtech.api.metatileentity.BaseMetaTileEntity;

/** Drives the registered player's real picker and material dialog across a dedicated Forge connection. */
final class HologramCarriedControllerClient {

    private final Minecraft mc;
    private final Path output;
    private final String run;
    private final JsonObject receipt = new JsonObject();
    private final HologramPendingPositionLock lock = new HologramPendingPositionLock();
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
        if (++ticks % 5 != 0) return false;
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
                receipt.addProperty("scenario", HologramDedicatedConstructionProbe.CARRIED);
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
                require(
                    row.available == 3 && row.identity.contains("@1000"),
                    "Unexpected first EBF row " + row.identity + " x" + row.available);
                receipt.addProperty("catalogCount", row.available);
                if (!presented("picker")) return false;
                shot("picker");
                if (!click("picker.load")) return false;
            }
            case 4 -> {
                var state = HologramClient.state;
                if (mc.currentScreen != null || state == null || !state.data.getBoolean("controllerSelectionPlacement"))
                    return false;
                if (state.data.getBoolean("virtualLocked")) return false;
                if (!presented("moving")) return false;
                shot("moving");
                var request = new NBTTagCompound();
                require(
                    lock.begin(state.data, anchor, HologramBackgroundTasks.commandSequence(state.session), request),
                    "Lock refused");
                send(request);
            }
            case 5 -> {
                var state = HologramClient.state;
                if (state == null || !state.data.getBoolean("virtualLocked")) return false;
                lock.snapshot(state.data);
                if (!presented("locked")) return false;
                shot("locked");
                var request = new NBTTagCompound();
                request.setString("action", "useAir");
                request.setString("session", state.session);
                request.setLong("planRevision", state.data.getLong("planRevision"));
                send(request);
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
                    phase = 4;
                    phaseStarted = ticks;
                    return false;
                }
                long acceptedReview = screen.ui.session.state().data.getLong("placementReviewNonce");
                require(
                    acceptedReview > cancelledReview,
                    "Relocking did not replace the cancelled construction review");
                receipt.addProperty("acceptedReview", acceptedReview);
                if (!presented("materials")) return false;
                shot("materials");
                HologramMuiProbeInput.nativeTarget(screen, "materials.control.55", new LinkedHashMap<>());
            }
            case 7 -> {
                if (!(mc.theWorld.getTileEntity(anchor[0], anchor[1], anchor[2]) instanceof BaseMetaTileEntity base)
                    || base.getMetaTileID() != 1000) return false;
                if (mc.currentScreen != null) mc.displayGuiScreen(null);
            }
            case 8 -> {
                if (!presented("construction")) return false;
                shot("construction");
            }
            case 9 -> {
                var formed = output.resolve("server-1.json");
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
                for (int y = 0; y < 4; y++) for (int z = 0; z < 3; z++) for (int x = -1; x <= 1; x++)
                    if (!mc.theWorld.isAirBlock(anchor[0] + x, anchor[1] + y, anchor[2] + z)) visible++;
                if (visible != state.get("physicalBlocks")
                    .getAsInt() || !presented("formed")) return false;
                shot("formed");
                receipt.addProperty("visiblePhysicalBlocks", visible);
                receipt.addProperty("formedScreenshot", "screenshots/carried-formed.png");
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
                HologramDedicatedConstructionProbe.write(output.resolve("client-0.json"), receipt);
                return true;
            }
            default -> throw new IllegalStateException("Unknown carried EBF step");
        }
        phase++;
        phaseStarted = ticks;
        return false;
    }

    private void send(NBTTagCompound request) {
        HologramClient.stampSemanticRevision(request);
        HologramNetwork.sendAction(request);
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
            "carried-" + stage + ".png",
            mc.displayWidth,
            mc.displayHeight,
            mc.getFramebuffer());
    }

    void frame() {
        renderedFrames++;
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
