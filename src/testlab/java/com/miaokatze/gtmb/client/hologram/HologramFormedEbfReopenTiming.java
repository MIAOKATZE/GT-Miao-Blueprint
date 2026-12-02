// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.init.Blocks;
import net.minecraft.util.ScreenShotHelper;

import org.lwjgl.input.Keyboard;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;
import com.miaokatze.gtmb.main.GTMiaoBlueprint;
import com.miaokatze.gtmb.register.ProjectorRegistry;

import gregtech.api.metatileentity.BaseMetaTileEntity;

/** Measures the exact post-formation right-click on the already owned test fixture. */
final class HologramFormedEbfReopenTiming implements HologramFourMachineRuntimeProbe.FormedReopen {

    private static final int FORMATION_SETTLE_TICKS = 30;
    private static final int WIDTH = 1280, HEIGHT = 720, FPS = 30;
    private static final int EXPECTED_VISIBLE_CELLS = 34, EXPECTED_AIR_CELLS = 2;
    private static final int EXPECTED_DECLARATIONS = EXPECTED_VISIBLE_CELLS + EXPECTED_AIR_CELLS;
    private static final String PNG = "gtmb-formed-ebf-reopen-complete.png";
    private static final String DIAGNOSTICS = "gtmb-formed-ebf-reopen-timing.json";

    private final Minecraft mc;
    private final Path output;
    private final HologramScreen starting;
    private final int x, y, z, side, slot, previousFps;
    private final BaseMetaTileEntity controller;
    private final HologramPreviewThresholdWitness model = new HologramPreviewThresholdWitness(EXPECTED_DECLARATIONS);
    private final JsonObject receipt = new JsonObject();
    private final List<Long> beforeModel = new ArrayList<>(), afterModel = new ArrayList<>();
    private HologramScreen shown;
    private HologramState countedState;
    private int declaredBlocks, declaredAir, requiredAir, anchors;
    private boolean diagnosticsWritten;
    private long closedAt = -1, start, previousDraw, first, complete;

    HologramFormedEbfReopenTiming(Minecraft mc, Path output, HologramScreen starting, int[] anchor, int side, int slot,
        int controllerId) {
        this.mc = mc;
        this.output = output;
        this.starting = starting;
        x = anchor[0];
        y = anchor[1];
        z = anchor[2];
        this.side = side;
        this.slot = slot;
        if (!(mc.theWorld.getTileEntity(x, y, z) instanceof BaseMetaTileEntity base)
            || base.getMetaTileID() != controllerId)
            throw new IllegalStateException("Formed EBF controller not loaded");
        controller = base;
        previousFps = mc.gameSettings.limitFramerate;
        mc.gameSettings.limitFramerate = FPS;
        receipt.addProperty("nativeMousePath", "Forge MouseEvent + PlayerControllerMP.onPlayerRightClick");
        receipt.addProperty("milestoneClock", "GuiScreenEvent.DrawScreenEvent.Post");
        receipt.addProperty("privateFocusGateSimulated", true);
        receipt.addProperty("firstWorkbenchInJvm", starting == null);
        receipt.addProperty("initialWorldSettlingTicks", FORMATION_SETTLE_TICKS);
        receipt.addProperty("expectedDeclaredCells", EXPECTED_DECLARATIONS);
        receipt.addProperty("expectedRequiredAirCells", EXPECTED_AIR_CELLS);
        receipt.addProperty("expectedVisibleCells", EXPECTED_VISIBLE_CELLS);
        receipt.addProperty("diagnostics", DIAGNOSTICS);
    }

    @Override
    public boolean advance() throws Exception {
        require(
            mc.theWorld != null && mc.thePlayer != null && mc.theWorld.getTileEntity(x, y, z) == controller,
            "Formed EBF controller or world changed during measurement");
        if (shown != null) {
            require(mc.currentScreen == shown, "Timed formed workbench lost ownership");
            return complete != 0;
        }
        if (starting != null && mc.currentScreen == starting) {
            HologramMuiProbeInput.key(starting, (char) 0, Keyboard.KEY_ESCAPE);
            return false;
        }
        require(mc.currentScreen == null, "Unexpected screen before measured EBF world click");
        long tick = mc.theWorld.getTotalWorldTime();
        if (closedAt < 0) closedAt = tick;
        if (tick - closedAt < FORMATION_SETTLE_TICKS) return false;
        require(
            mc.displayWidth == WIDTH && mc.displayHeight == HEIGHT && mc.gameSettings.limitFramerate == FPS,
            "Measured private desktop dimensions or FPS limit differ");
        require(
            mc.thePlayer.inventory.currentItem == slot && mc.thePlayer.getHeldItem() != null
                && mc.thePlayer.getHeldItem()
                    .getItem() == ProjectorRegistry.projector,
            "Owned projector is not held");
        var originalHit = mc.objectMouseOver;
        try {
            shown = HologramColdOpenTiming.nativeControllerClick(mc, x, y, z, side, at -> {
                start = at;
                model.start(at);
            });
        } finally {
            mc.objectMouseOver = originalHit;
        }
        require(shown != starting, "The world click reused the fixture's previous workbench object");
        receipt.addProperty("clickReturnNanos", System.nanoTime() - start);
        receipt.addProperty("displayWidth", mc.displayWidth);
        receipt.addProperty("displayHeight", mc.displayHeight);
        receipt.addProperty("frameLimit", FPS);
        return false;
    }

    @Override
    public void guiPost(GuiScreen gui, long frame) throws Exception {
        if (shown == null || shown != gui || complete != 0) return;
        long now = System.nanoTime();
        long priorDraw = previousDraw;
        if (priorDraw == 0) {
            receipt.addProperty("windowNanos", now - start);
            receipt.addProperty("windowFrame", frame);
        } else(first == 0 ? beforeModel : afterModel).add(now - priorDraw);
        previousDraw = now;
        var state = shown.ui.session.state();
        var data = state.data;
        int view = shown.ui.preview.view();
        boolean allLayers = shown.ui.preview.allLayers();
        boolean tutorial = shown.ui.tutorial.active();
        var action = shown.nativeControllerState()
            .action();
        var material = HologramRenderer.editorMaterialPresentation();
        boolean sameFrame = material != null && material.state() == state
            && material.drawnAtNanos() >= start
            && material.drawnAtNanos() > priorDraw;
        var inspection = HologramRenderer.editor()
            .lessonInspection(state);
        int visible = inspection.getInteger("presentedVisibleCellCount");
        countDeclarations(state);
        var observation = new JsonObject();
        observation.addProperty("guiFrame", frame);
        observation.addProperty("elapsedNanos", now - start);
        observation.addProperty("stage", data.getString("nativeStage"));
        observation.addProperty("targetReady", data.getBoolean("nativeTargetReady"));
        observation.addProperty("capturePending", data.getBoolean("capturePending"));
        observation.addProperty("displayPartial", data.getBoolean("displayPartial"));
        observation.addProperty("targetRevision", data.getLong("nativeTargetRevision"));
        observation.addProperty("session", state.session);
        observation.addProperty("generation", data.getString("generation"));
        observation.addProperty("tutorialActive", tutorial);
        observation.addProperty("localController", shown.localControllerStandard());
        observation.addProperty("action", action.name());
        observation.addProperty("view", view);
        observation.addProperty("layer", shown.ui.preview.layer());
        observation.addProperty("allLayers", allLayers);
        observation.addProperty("main", data.getInteger("main"));
        observation.addProperty(
            "channels",
            data.getCompoundTag("channels")
                .toString());
        observation.addProperty("presetActive", data.getBoolean("presetActive"));
        observation.addProperty("declaredCells", state.cells.size());
        observation.addProperty("declaredBlockCells", declaredBlocks);
        observation.addProperty("declaredAirCells", declaredAir);
        observation.addProperty("nativeRequiredAirCells", requiredAir);
        observation.addProperty("anchorCells", anchors);
        observation.addProperty("snapshotPresented", inspection.getBoolean("snapshotPresented"));
        observation.addProperty("visibleCells", visible);
        observation.addProperty("sameFrameMaterial", sameFrame);
        if (material != null) {
            observation.addProperty("materialSerial", material.serial());
            observation.addProperty("materialComplete", material.complete());
            observation.addProperty("bodyMaterial", material.bodyMaterial());
            observation.addProperty("submittedDeclarations", material.submittedCells());
        }
        receipt.add("lastFrame", observation);
        require(!tutorial, "A tutorial obscured the measured workbench: " + observation);
        if (first == 0 && sameFrame && material.bodyMaterial()) {
            first = now;
            receipt.addProperty("firstModelNanos", first - start);
            receipt.addProperty("firstModelDrawnAtNanos", material.drawnAtNanos());
            receipt.addProperty("firstModelFrame", frame);
            receipt.addProperty("firstModelCells", visible);
            receipt.addProperty("firstModelSubmittedDeclarations", material.submittedCells());
        }
        if (!data.getBoolean("nativeTargetReady") || !"FORMED".equals(data.getString("nativeStage"))
            || data.getBoolean("capturePending")
            || data.getBoolean("displayPartial")
            || !sameFrame
            || !material.complete()) return;
        require(
            shown.localControllerStandard() && allLayers
                && view == 0
                && action == Operation.BUILD
                && state.cells.size() == EXPECTED_DECLARATIONS
                && declaredBlocks == EXPECTED_VISIBLE_CELLS
                && declaredAir == EXPECTED_AIR_CELLS
                && requiredAir == EXPECTED_AIR_CELLS
                && anchors == 1
                && material.submittedCells() == EXPECTED_DECLARATIONS
                && visible == EXPECTED_VISIBLE_CELLS
                && inspection.getBoolean("snapshotPresented")
                && material.bodyMaterial(),
            "Completed formed EBF frame disagreed with the native structure and full-view requirements: "
                + observation);
        model.observe(state, material);
        require(
            model.sawComplete(),
            "Native material witness did not accept the complete formed frame: " + observation);
        complete = now;
        receipt.addProperty("completeNanos", complete - start);
        receipt.addProperty("completeModelDrawnAtNanos", material.drawnAtNanos());
        receipt.addProperty("completeFrame", frame);
        receipt.addProperty("previewCells", visible);
        receipt.addProperty("declaredCells", state.cells.size());
        receipt.addProperty("main", data.getInteger("main"));
        receipt.addProperty(
            "channels",
            data.getCompoundTag("channels")
                .toString());
        receipt.addProperty("presetActive", data.getBoolean("presetActive"));
        receipt.add("materialFrames", new Gson().toJsonTree(model.receipt(0, 0)));
        HologramColdOpenTiming.writeGaps(receipt, "BeforeModel", beforeModel);
        HologramColdOpenTiming.writeGaps(receipt, "AfterModel", afterModel);
        Files.createDirectories(output.resolve("screenshots"));
        ScreenShotHelper.saveScreenshot(output.toFile(), PNG, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        require(
            Files.isRegularFile(
                output.resolve("screenshots")
                    .resolve(PNG)),
            "Missing actual complete-frame PNG");
        receipt.addProperty("screenshot", "screenshots/" + PNG);
    }

    private void countDeclarations(HologramState state) {
        if (countedState == state) return;
        countedState = state;
        declaredBlocks = declaredAir = requiredAir = anchors = 0;
        for (var cell : state.cells) {
            if (cell.anchor) anchors++;
            var block = cell.block(false);
            if (block == Blocks.air) {
                declaredAir++;
                if (cell.inspectionTag()
                    .getBoolean("nativeRequiredAir")) requiredAir++;
            } else if (block != null) declaredBlocks++;
        }
    }

    @Override
    public JsonObject receipt() {
        return receipt;
    }

    @Override
    public void close() {
        mc.gameSettings.limitFramerate = previousFps;
        if (diagnosticsWritten) return;
        diagnosticsWritten = true;
        HologramColdOpenTiming.writeGaps(receipt, "BeforeModel", beforeModel);
        HologramColdOpenTiming.writeGaps(receipt, "AfterModel", afterModel);
        try {
            Files.write(
                output.resolve(DIAGNOSTICS),
                receipt.toString()
                    .getBytes(StandardCharsets.UTF_8));
        } catch (IOException failure) {
            GTMiaoBlueprint.LOG.warn("Could not write formed EBF timing diagnostics: {}", receipt, failure);
        }
    }
}
