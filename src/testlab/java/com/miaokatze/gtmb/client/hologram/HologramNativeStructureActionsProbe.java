// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramFourMachineRuntimeProbe.actualCells;
import static com.miaokatze.gtmb.client.hologram.HologramFourMachineRuntimeProbe.difference;
import static com.miaokatze.gtmb.client.hologram.HologramFourMachineRuntimeProbe.inventoryCounts;
import static com.miaokatze.gtmb.client.hologram.HologramFourMachineRuntimeProbe.readCounts;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import org.lwjgl.input.Keyboard;

import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.google.gson.GsonBuilder;
import com.gtnewhorizon.structurelib.alignment.IAlignment;
import com.miaokatze.gtmb.hologram.HologramFourMachineSpec;
import com.miaokatze.gtmb.hologram.HologramFourMachineWorldAudit;
import com.miaokatze.gtmb.hologram.HologramFourMachineWorldFixture;
import com.miaokatze.gtmb.hologram.HologramMaterialQuote;
import com.miaokatze.gtmb.hologram.HologramNativeStructureActionsFixture;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Command;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Phase;
import com.miaokatze.gtmb.register.ProjectorRegistry;
import com.miaokatze.miaokatzecore.api.testlab.ArtifactIdentity;

import gregtech.api.GregTechAPI;
import gregtech.api.casing.Casings;
import gregtech.api.metatileentity.BaseMetaTileEntity;

/** The exact structure configuration route with one native shell change per formed machine. */
final class HologramNativeStructureActionsProbe {

    private enum Step {
        OPEN_BARE,
        BARE_ROW,
        BARE_DISABLED,
        BARE_SELECT_CASING,
        BARE_OPEN_CANDIDATES,
        BARE_CANDIDATES,
        STAGE_FORMED,
        WAIT_FORMED,
        OPEN_FORMED,
        FORMED_ROW,
        SELECT_CASING,
        PICK_CANDIDATE,
        APPLY_CANDIDATE,
        REVIEW_REPLACEMENT,
        CONFIRM_REPLACEMENT,
        VERIFY_REPLACEMENT,
        REOPEN_FORMED,
        DEMOLITION_ROW,
        REVIEW_DEMOLITION,
        CONFIRM_DEMOLITION,
        VERIFY_DEMOLITION,
        DONE
    }

    private static final List<String> ROW = Arrays.asList("control.1720", "control.1721", "control.1722");
    private static final List<HologramFourMachineSpec> MACHINES = Arrays
        .asList(HologramFourMachineSpec.EBF, HologramFourMachineSpec.EXTRUDER);
    private static final String AIR = String.valueOf(Block.blockRegistry.getNameForObject(Blocks.air));
    private static final long STEP_TIMEOUT = TimeUnit.SECONDS.toNanos(35);
    private static final double[][] FACE_POINTS = { { 0, 0, 0 }, { 0, .48, 0 }, { 0, -.48, 0 }, { .48, 0, 0 },
        { -.48, 0, 0 }, { 0, 0, .48 }, { 0, 0, -.48 } };

    private final Path save, output;
    private final UUID actorId;
    private final Map<String, Object> report = new LinkedHashMap<>();
    private final List<Map<String, Object>> input = new ArrayList<>();
    private final Map<String, Object> frames = new LinkedHashMap<>();
    private final Map<String, Object> results = new LinkedHashMap<>();
    private volatile HologramFourMachineWorldFixture fixture;
    private HologramNativeStructureActionsFixture bodies;
    private volatile boolean ready;
    private volatile boolean preparingReward;
    private CompletableFuture<NBTTagCompound> audit, cleanup;
    private CompletableFuture<int[][]> staging;
    private HologramFourMachineWireAudit wire;
    private HologramScreen screen;
    private Step step = Step.OPEN_BARE;
    private long entered = System.nanoTime(), frame, minFrame, confirmedRevision;
    private int machineIndex, disabledIndex, openingWireIndex, beginOrdinal;
    private boolean tutorialExit, requestedCandidateRoles;
    private int[][] members;
    private int[] chosenPosition;
    private int awaitingCandidatePage = -1;
    private NBTTagCompound before, dropOracle, formedPort;
    private String capture;

    HologramNativeStructureActionsProbe(Path save, Path output, UUID actorId, Map<String, Object> parent) {
        require(
            Boolean.getBoolean("miaotest.host.environment")
                && "native-structure-actions".equals(System.getProperty("miaotest.host.profile")),
            "Exact isolated native structure actions profile required");
        this.save = save;
        this.output = output;
        this.actorId = actorId;
        report.put("schema", "gtmb-native-structure-actions-v1");
        report.put("runId", System.getProperty("miaotest.host.runId"));
        report.put(
            "artifact",
            ArtifactIdentity.capture(getClass())
                .asMap());
        report.put(
            "coreArtifact",
            ArtifactIdentity.capture(ArtifactIdentity.class)
                .asMap());
        report.put(
            "nativeGTArtifact",
            ArtifactIdentity.capture(GregTechAPI.class)
                .asMap());
        report.put("input", input);
        report.put("frames", frames);
        report.put("cases", results);
        parent.put("fourMachineRuntime", report);
    }

    void server(WorldServer world) throws Exception {
        if (fixture == null) {
            if (world.playerEntities.size() != 1 || !(world.playerEntities.get(0) instanceof EntityPlayerMP actor))
                return;
            require(
                world.getSaveHandler()
                    .getWorldDirectory()
                    .toPath()
                    .toRealPath()
                    .equals(save),
                "Wrong native save");
            fixture = new HologramFourMachineWorldFixture(
                world,
                actor,
                actorId,
                output.resolve("native-structure-actions-actor.txt"));
            bodies = new HologramNativeStructureActionsFixture(world, actor, fixture);
            fixture.prepare(false);
            preparingReward = true;
        }
        fixture.tick(world);
        if (!preparingReward || !fixture.settleControllerReward()) return;
        preparingReward = false;
        var bare = bodies.stageUnformed();
        require(!bare.getBoolean("naturalFormed"), "The bare controller fixture started formed");
        ready = true;
    }

    boolean client(Minecraft mc) throws Exception {
        if (step == Step.DONE) return true;
        require(
            System.nanoTime() - entered < STEP_TIMEOUT,
            "Native structure actions timed out at " + step + " for " + machine().key + ": " + report.get("lastUi"));
        if (!ready || mc.thePlayer == null || mc.theWorld == null) return false;
        if (wire == null) wire = new HologramFourMachineWireAudit(mc);
        if (screen != null && mc.currentScreen == screen) {
            if (screen.ui.tutorial.active()) {
                if (!tutorialExit && frame > 0) {
                    tutorialExit = true;
                    escape();
                }
                return false;
            }
            if (frame <= minFrame || capture != null) return false;
        }
        switch (step) {
            case OPEN_BARE -> {
                if (openController(mc)) advance(Step.BARE_ROW);
            }
            case BARE_ROW -> {
                if (!rowReady("UNFORMED")) return false;
                verifyRenderedBareController(mc);
                beginOrdinal = wire.beginCount();
                openingWireIndex = wire.eventCount();
                screenshot("unformed-ebf-structure-actions");
                advance(Step.BARE_DISABLED);
            }
            case BARE_DISABLED -> {
                require(
                    wire.beginCount() == beginOrdinal && wire.snapshot()
                        .stream()
                        .skip(openingWireIndex)
                        .noneMatch(
                            event -> event.get("nativeCommand") instanceof Integer command
                                && command == Command.PREPARE.ordinal()),
                    "Unformed disabled action sent actual construction work");
                require(
                    screen.nativeControllerState()
                        .action() == Operation.BUILD && !screen.ui.shell.hasModalPanel(),
                    "Unformed action changed the mode or opened a modal");
                if (disabledIndex < 2) {
                    var evidence = input(ROW.get(++disabledIndex));
                    HologramMuiProbeInput.nativeDisabledTarget(screen, ROW.get(disabledIndex), evidence);
                    minFrame = frame;
                    return false;
                }
                if (!click(ROW.get(0))) return false;
                advance(Step.BARE_SELECT_CASING);
            }
            case BARE_SELECT_CASING -> {
                if (!targetReady("UNFORMED") || !modelDrawn() || !pickVisibleCasing()) return false;
                advance(Step.BARE_OPEN_CANDIDATES);
            }
            case BARE_OPEN_CANDIDATES -> {
                if (!openCandidates()) return false;
                advance(Step.BARE_CANDIDATES);
            }
            case BARE_CANDIDATES -> {
                if (!selectedPositionMatches() || !screen.ui.shell.hasModalPanel()
                    || screen.ui.shell.targetBounds("config.candidate.row.0") == null) return false;
                var hatch = newHatch();
                if (screen.ui.session.selectedCell().candidates.stream()
                    .noneMatch(item -> sameItem(hatch, item))) return false;
                require(
                    wire.beginCount() == beginOrdinal && screen.nativeControllerState()
                        .action() == Operation.BUILD,
                    "Previewing build candidates unexpectedly started work");
                if (!saveFrame("unformed-ebf-casing-candidates")) return false;
                results.put("unformedEbfCasing", chosenPosition.clone());
                audit = fixture.request(bodies::audit);
                advance(Step.STAGE_FORMED);
            }
            case STAGE_FORMED -> {
                if (audit != null) {
                    if (!audit.isDone()) return false;
                    var unformed = audit.join();
                    require(
                        !unformed.getCompoundTag("controller")
                            .getBoolean("naturalFormed")
                            && unformed.getCompoundTag("trace")
                                .getTagList("writes", 10)
                                .tagCount() == 0,
                        "Disabled actions affected the bare native site");
                    results.put("unformedEbf", unformed.toString());
                    audit = null;
                }
                if (!closeEditor(mc)) return false;
                staging = fixture.request(() -> bodies.stageFormed(machine()));
                advance(Step.WAIT_FORMED);
            }
            case WAIT_FORMED -> {
                if (!staging.isDone()) return false;
                members = staging.join();
                var snapshot = auditWhenReady();
                if (snapshot == null || !formed(snapshot)) return false;
                formedPort = snapshot.getCompoundTag("registeredPort");
                require(
                    formedPort.getInteger("metaTileId") == newHatch().getItemDamage(),
                    "Formed fixture is missing its native registered hatch");
                advance(Step.OPEN_FORMED);
            }
            case OPEN_FORMED -> {
                if (openController(mc)) advance(Step.FORMED_ROW);
            }
            case FORMED_ROW -> {
                if (!rowReady("FORMED")) return false;
                require(
                    wire.snapshot()
                        .stream()
                        .skip(openingWireIndex)
                        .noneMatch(event -> Boolean.TRUE.equals(event.get("siteSnapshot"))),
                    "An ordinary controller open fetched the formed site snapshot before an action");
                verifyRenderedFormedPort(mc);
                if (!saveFrame(machine().key + "-formed-structure-actions")) return false;
                if (!click(ROW.get(1))) return false;
                advance(Step.SELECT_CASING);
            }
            case SELECT_CASING -> {
                if (!targetReady("FORMED") || screen.nativeControllerState()
                    .action() != Operation.REPLACE || !modelDrawn()) return false;
                require(!screen.ui.shell.hasModalPanel(), "Replace opened a modal before the player selected a casing");
                if (!pickVisibleCasing()) return false;
                advance(Step.PICK_CANDIDATE);
            }
            case PICK_CANDIDATE -> {
                if (!openCandidates()) return false;
                requestedCandidateRoles = false;
                awaitingCandidatePage = -1;
                advance(Step.APPLY_CANDIDATE);
            }
            case APPLY_CANDIDATE -> {
                if (!selectCandidate()) return false;
                advance(Step.REVIEW_REPLACEMENT);
            }
            case REVIEW_REPLACEMENT -> {
                if (screen.ui.shell.hasModalPanel()) {
                    click("config.candidates.close");
                    return false;
                }
                if (!replacementReady()) return false;
                if (!ensureDock(8) || !click("control.50")) return false;
                audit = fixture.request(() -> {
                    fixture.watchWithSentinels(members, "FORMED_CASING_REPLACEMENT");
                    return bodies.audit();
                });
                advance(Step.CONFIRM_REPLACEMENT);
            }
            case CONFIRM_REPLACEMENT -> {
                if (!audit.isDone() || !screen.ui.review.materialDialogOpen()) return false;
                var quote = screen.ui.review.materialDialogProbeState();
                if (quote.getLong("drawnFrames") <= 0) return false;
                if (screen.ui.review.nativeRecoveryDestination() != 0) {
                    click("materials.control.252");
                    return false;
                }
                if (!screen.ui.review.materialControlEnabled(55) || !replacementQuoteReady()
                    || !saveFrame(machine().key + "-replacement-confirm")) return false;
                before = audit.join();
                audit = null;
                results.put(machine().key + "ReplacementMaterialPane", quote.toString());
                beginOrdinal = wire.beginCount();
                confirmedRevision = screen.nativeControllerState()
                    .targetRevision();
                if (!click("materials.control.55")) return false;
                advance(Step.VERIFY_REPLACEMENT);
            }
            case VERIFY_REPLACEMENT -> {
                var terminal = complete(Operation.REPLACE);
                if (terminal == null) return false;
                var after = auditWhenReady();
                if (after == null || !settled(after) || !formed(after)) return false;
                verifyReplacement(after, terminal);
                advance(Step.REOPEN_FORMED);
            }
            case REOPEN_FORMED -> {
                if (!closeEditor(mc) || !openController(mc)) return false;
                advance(Step.DEMOLITION_ROW);
            }
            case DEMOLITION_ROW -> {
                if (!rowReady("FORMED") || !click(ROW.get(2))) return false;
                advance(Step.REVIEW_DEMOLITION);
            }
            case REVIEW_DEMOLITION -> {
                var preview = screen.smokeDemolitionPreview();
                if (!preview.getBoolean("open") || !preview.getBoolean("ready") || !preview.getBoolean("canConfirm"))
                    return false;
                if (preview.getInteger("destination") != 0) {
                    click("control.1732");
                    return false;
                }
                if (!saveFrame(machine().key + "-demolition-confirm")) return false;
                int[][] reviewed = demolitionMembers(preview);
                results.put(machine().key + "DemolitionPane", preview.toString());
                audit = fixture.request(() -> {
                    fixture.watchWithSentinels(members, "FORMED_DEMOLITION");
                    dropOracle = fixture.expectedDrops(reviewed);
                    return bodies.audit();
                });
                advance(Step.CONFIRM_DEMOLITION);
            }
            case CONFIRM_DEMOLITION -> {
                if (!audit.isDone()) return false;
                before = audit.join();
                audit = null;
                beginOrdinal = wire.beginCount();
                confirmedRevision = screen.nativeControllerState()
                    .targetRevision();
                if (!click("control.1730")) return false;
                advance(Step.VERIFY_DEMOLITION);
            }
            case VERIFY_DEMOLITION -> {
                var terminal = complete(Operation.DEMOLISH);
                if (terminal == null) return false;
                var after = auditWhenReady();
                if (after == null || !settled(after)) return false;
                verifyDemolition(after, terminal);
                require(
                    wire.failure()
                        .isEmpty(),
                    wire.failure());
                if (machineIndex + 1 == MACHINES.size()) {
                    report.put("nativeStructureActionsPassed", true);
                    advance(Step.DONE);
                    return true;
                }
                machineIndex++;
                advance(Step.STAGE_FORMED);
            }
            case DONE -> throw new AssertionError("Already terminal");
        }
        return false;
    }

    private boolean openController(Minecraft mc) throws ReflectiveOperationException {
        int[] at = fixture.anchor();
        var held = mc.thePlayer.getHeldItem();
        if (!(mc.theWorld.getTileEntity(at[0], at[1], at[2]) instanceof BaseMetaTileEntity base)
            || base.getMetaTileEntity() == null
            || base.getMetaTileID() != machine().controllerId
            || mc.thePlayer.inventory.currentItem != fixture.toolSlot()
            || held == null
            || held.getItem() != ProjectorRegistry.projector
            || !held.hasTagCompound()
            || HologramClientStockNative.canonicalTool(
                held.getTagCompound()
                    .getString("gtitHologramToolId"))
                == null)
            return false;
        require(mc.currentScreen == null, "Expected the native world before right click");
        openingWireIndex = wire.eventCount();
        var hit = mc.objectMouseOver;
        ForgeDirection side = step == Step.OPEN_BARE ? HologramNativeStructureActionsFixture.BARE_FACING.getDirection()
            : ForgeDirection.NORTH;
        try {
            screen = HologramColdOpenTiming
                .nativeControllerClick(mc, at[0], at[1], at[2], side.ordinal(), ignored -> {});
        } finally {
            mc.objectMouseOver = hit;
        }
        frame = minFrame = 0;
        tutorialExit = false;
        var event = input("vanilla-controller-right-click");
        event.put("position", at);
        event.put("side", side.name());
        event.put("controller", base.getMetaTileID());
        event.put("clientSide", "PlayerControllerMP.onPlayerRightClick");
        return true;
    }

    private boolean closeEditor(Minecraft mc) throws Exception {
        if (mc.currentScreen == null) {
            screen = null;
            return true;
        }
        require(mc.currentScreen == screen, "Competing GUI replaced the native workbench");
        if (screen.ui.review.materialDialogOpen() && screen.ui.review.materialControlEnabled(54))
            click("materials.control.54");
        else escape();
        return false;
    }

    private void escape() {
        input("native-escape");
        HologramMuiProbeInput.key(screen, (char) 0, Keyboard.KEY_ESCAPE);
        minFrame = frame;
    }

    private boolean rowReady(String stage) throws Exception {
        if (!targetReady(stage) || !modelDrawn() || !ensureDock(3)) return false;
        List<int[]> row = new ArrayList<>();
        Object nativeParent = null;
        for (String name : ROW) {
            var widget = HologramMuiProbeInput.nativeVisibleWidget(screen, name);
            if (widget == null) return false;
            if (nativeParent == null) nativeParent = widget.getParent();
            require(widget.getParent() == nativeParent, "The three native actions do not share their actual row");
            row.add(screen.ui.shell.nativeWidgetBounds(widget));
        }
        int[] build = row.get(0), replace = row.get(1), demolish = row.get(2);
        require(
            build[1] == replace[1] && replace[1] == demolish[1]
                && build[3] == replace[3]
                && replace[3] == demolish[3]
                && build[0] + build[2] <= replace[0]
                && replace[0] + replace[2] <= demolish[0],
            "Native action controls are not aligned left to right");
        int[] source = screen.ui.shell.targetBounds("properties.source");
        require(source != null && source[1] + source[3] <= build[1], "Action row is outside Source and Channels");
        boolean formed = "FORMED".equals(stage);
        List<Boolean> active = ROW.stream()
            .map(name -> screen.ui.shell.targetBounds(name) != null)
            .collect(Collectors.toList());
        if (!active.equals(Arrays.asList(!formed, formed, formed))) return false;
        Map<String, Object> layout = new LinkedHashMap<>();
        layout.put("bounds", row);
        layout.put("source", source);
        layout.put("enabled", active);
        results.put(machine().key + "/" + step + "/row", layout);
        return true;
    }

    private boolean ensureDock(int index) throws Exception {
        if (screen.ui.shell.dockExpanded() && screen.ui.shell.dockPage() == index) return true;
        click("launcher." + index);
        return false;
    }

    private boolean targetReady(String stage) {
        var data = screen.ui.session.state().data;
        return frame > minFrame && stage.equals(data.getString("nativeStage"))
            && data.getBoolean("nativeTargetReady")
            && !data.getBoolean("capturePending");
    }

    private boolean modelDrawn() {
        var display = HologramRenderer.previewDisplayState();
        return display != null && display.identity == screen.ui.session.state().identity
            && HologramRenderer.editor()
                .previewMeshReady(display)
            && HologramRenderer.editor()
                .lessonInspection(display)
                .getBoolean("snapshotPresented");
    }

    private void verifyRenderedBareController(Minecraft mc) throws ReflectiveOperationException {
        int[] anchor = fixture.anchor();
        var facing = HologramNativeStructureActionsFixture.BARE_FACING;
        var rendered = renderedNativeTile(anchor);
        var live = mc.theWorld.getTileEntity(anchor[0], anchor[1], anchor[2]);
        require(
            live instanceof BaseMetaTileEntity worldTile && worldTile.getFrontFacing() == facing.getDirection(),
            "The real controller has not synchronized its east face");
        require(
            rendered != live && rendered.getFrontFacing() == facing.getDirection()
                && rendered.getMetaTileEntity() instanceof IAlignment model
                && model.getExtendedFacing() == facing,
            "The rendered unformed controller did not inherit the live east front and extended facing");
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("position", anchor);
        evidence.put(
            "front",
            facing.getDirection()
                .name());
        evidence.put("extendedFacing", facing.name());
        evidence.put("detachedTileAlreadyRendered", true);
        evidence.put("naturalGuiFrame", frame);
        results.put("unformedEbfRenderedController", evidence);
    }

    private void verifyRenderedFormedPort(Minecraft mc) throws ReflectiveOperationException {
        int[] at = formedPort.getIntArray("position");
        var rendered = renderedNativeTile(at);
        var worldTile = mc.theWorld.getTileEntity(at[0], at[1], at[2]);
        require(
            rendered != worldTile && rendered.getMetaTileID() == formedPort.getInteger("metaTileId")
                && rendered.getFrontFacing()
                    .ordinal() == formedPort.getInteger("front"),
            "The ordinary formed preview did not draw the registered native port and its facing");
        Map<String, Object> evidence = new LinkedHashMap<>();
        evidence.put("position", at);
        evidence.put("metaTileId", rendered.getMetaTileID());
        evidence.put(
            "front",
            rendered.getFrontFacing()
                .name());
        evidence.put("naturalGuiFrame", frame);
        results.put(machine().key + "RenderedRegisteredPort", evidence);
    }

    private static BaseMetaTileEntity renderedNativeTile(int[] position) throws ReflectiveOperationException {
        var mesh = HologramTestLabUiDiagnostics.readDiagnosticField(HologramRenderer.editor(), "nativeMesh");
        require(mesh != null, "The workbench did not render a native mesh");
        Object access = HologramTestLabUiDiagnostics.readDiagnosticField(mesh, "access");
        var tiles = (Map<?, ?>) HologramTestLabUiDiagnostics.readDiagnosticField(access, "tiles");
        Object tile = tiles.get(position[0] + ":" + position[1] + ":" + position[2]);
        require(
            tile instanceof BaseMetaTileEntity,
            "The existing GT model was not drawn at " + Arrays.toString(position));
        return (BaseMetaTileEntity) tile;
    }

    private boolean pickVisibleCasing() {
        if (!(screen.ui.shell.scene() instanceof HologramEditorSceneWidget scene) || !scene.editFrameReady()
            || !screen.ui.preview.previewInteractive()) return false;
        ItemStack shell = oldCasing();
        Block casing = Block.getBlockFromItem(shell.getItem());
        var world = screen.minecraft().theWorld;
        for (var cell : screen.ui.session.state().cells) {
            if (cell.anchor || machine() == HologramFourMachineSpec.EBF && cell.dy != 3
                || !sameItem(shell, cell.actualStack) && !sameItem(shell, cell.targetStack)) continue;
            if (step == Step.SELECT_CASING && (world.getBlock(cell.x, cell.y, cell.z) != casing
                || world.getBlockMetadata(cell.x, cell.y, cell.z) != shell.getItemDamage())) continue;
            int[] point = visiblePoint(cell, scene);
            if (point == null) continue;
            chosenPosition = new int[] { cell.x, cell.y, cell.z };
            var event = input("viewport");
            event.put("pointer", point);
            event.put("nativePickedIndex", cell.index);
            event.put("expectedWorldPosition", chosenPosition);
            HologramMuiProbeInput.click(screen, point[0], point[1], 0);
            minFrame = frame;
            return true;
        }
        throw new IllegalStateException("No native rendered " + machine().key + " casing could be picked");
    }

    private int[] visiblePoint(HologramState.Cell cell, HologramEditorSceneWidget scene) {
        int[] clip = screen.ui.shell.nativeWidgetBounds(scene);
        for (double[] face : FACE_POINTS) {
            double[] p = HologramRenderer.project(cell.dx + face[0], cell.dy + face[1], cell.dz + face[2]);
            for (int dx : new int[] { 0, -3, 3 }) for (int dy : new int[] { 0, -3, 3 }) {
                int x = (int) Math.round(p[0]) + dx, y = (int) Math.round(p[1]) + dy;
                if (HologramRenderer.pick(x, y) != cell.index || !HologramRenderer.pickStructure(x, y)
                    .isEmpty()) continue;
                int[] point = screen.ui.shell.sceneToScreen(x, y);
                if (point == null || !HologramEbfHatchClickLedger.inside(clip, point[0], point[1])) continue;
                int[] local = screen.ui.shell.sceneLocalPoint(point[0], point[1]);
                if (local == null || HologramRenderer.pick(local[0], local[1]) != cell.index) continue;
                var mui = screen.getScreen();
                mui.getContext()
                    .updateState(point[0], point[1], 0);
                mui.onFrameUpdate();
                for (var hit : scene.getPanel()
                    .getHovering()) if (hit.getElement() == scene) return point;
            }
        }
        return null;
    }

    private boolean selectedPositionMatches() {
        var selected = screen.ui.session.selectedCell();
        return selected != null && chosenPosition[0] == selected.x
            && chosenPosition[1] == selected.y
            && chosenPosition[2] == selected.z;
    }

    private boolean openCandidates() throws Exception {
        require(selectedPositionMatches(), "The actual viewport click did not select the recorded casing");
        return ensureDock(0) && click("control.95");
    }

    private boolean selectCandidate() throws Exception {
        if (!selectedPositionMatches() || !screen.ui.shell.hasModalPanel()) return false;
        var cell = screen.ui.session.selectedCell();
        var hatch = newHatch();
        int candidateIndex = -1;
        for (int index = 0; index < cell.candidates.size(); index++) if (sameItem(hatch, cell.candidates.get(index))) {
            candidateIndex = index;
            break;
        }
        if (candidateIndex < 0) return false;
        var config = screen.ui.config;
        String modal = screen.ui.shell.tutorialModalIdentity();
        int offset = config.hatchOffset();
        int filteredIndex = config.filteredHatches()
            .indexOf(candidateIndex);
        int row = filteredIndex - offset;
        if (modal.startsWith("gtmb_editor_configuration_candidates") && row >= 0 && row < 5) {
            if (!saveFrame(machine().key + "-casing-candidates")) return false;
            return click("config.candidate.row." + row);
        }
        var tags = screen.ui.session.candidateRoles();
        require(candidateIndex < tags.size(), "The native material has no candidate role");
        int role = config.hatchRoles()
            .indexOf(tags.get(candidateIndex));
        require(role > 0, "The native hatch role is absent from the actual candidate selector");
        if (modal.startsWith("gtmb_editor_configuration_roles")) {
            int roleRow = role - config.nativeRoleOffset();
            require(roleRow >= 0 && roleRow < 7, "Expected native hatch role on the actual type page");
            if (config.nativeHatchRole() != role) click("config.role.row." + roleRow);
            return false;
        }
        if (!modal.startsWith("gtmb_editor_configuration_candidates")) return false;
        if (config.nativeHatchRole() != role) {
            if (!requestedCandidateRoles) requestedCandidateRoles = click("control.97");
            return false;
        }
        if (filteredIndex < 0) {
            if (config.nativeHatchTier() >= 0) click("control.98");
            return false;
        }
        if (offset == awaitingCandidatePage) return false;
        clickCandidatePage(row >= 5, filteredIndex, offset);
        awaitingCandidatePage = offset;
        return false;
    }

    private void clickCandidatePage(boolean next, int filteredIndex, int offset) throws Exception {
        IWidget rows = HologramMuiProbeInput.nativeVisibleWidget(screen, "config.candidate.row.0");
        while (rows != null && !"config.candidates.rows".equals(rows.getName()))
            rows = rows.hasParent() ? rows.getParent() : null;
        require(rows != null && rows.hasParent(), "The actual candidate list is missing");
        List<IWidget> contents = rows.getParent()
            .getChildren();
        int rowIndex = contents.indexOf(rows);
        require(rowIndex >= 0 && rowIndex + 1 < contents.size(), "The candidate pager is not next to its list");
        var pager = contents.get(rowIndex + 1)
            .getChildren();
        require(
            pager.size() == 3 && pager.get(0) instanceof ButtonWidget && pager.get(2) instanceof ButtonWidget,
            "The actual candidate pager did not have its two navigation buttons");
        String key = next ? "candidate-pager-next" : "candidate-pager-previous";
        var evidence = input(key);
        evidence.put("pageOffsetBefore", offset);
        evidence.put("filteredDesiredOrdinal", filteredIndex);
        evidence.put(
            "filteredCandidateCount",
            screen.ui.config.filteredHatches()
                .size());
        HologramMuiProbeInput.nativeAttachedWidget(screen, key, pager.get(next ? 2 : 0), evidence);
        minFrame = frame;
    }

    private boolean replacementReady() {
        if (!targetReady("FORMED") || screen.nativeControllerState()
            .action() != Operation.REPLACE) return false;
        var hatch = newHatch();
        return screen.ui.session.state().cells.stream()
            .anyMatch(
                cell -> cell.x == chosenPosition[0] && cell.y == chosenPosition[1]
                    && cell.z == chosenPosition[2]
                    && sameItem(hatch, cell.targetStack));
    }

    private boolean replacementQuoteReady() {
        var review = screen.ui.review.localFrame();
        if (review == null || !review.ready()) return false;
        var rows = review.rows()
            .getTagList("rows", 10);
        ItemStack hatch = newHatch(), shell = oldCasing();
        boolean suppliesNewPart = false, returnsOriginalCasing = false;
        for (int index = 0; index < rows.tagCount(); index++) {
            var row = rows.getCompoundTagAt(index);
            var item = HologramMaterialQuote.readItem(row);
            if (sameItem(hatch, item)) suppliesNewPart = "1".equals(HologramMaterialReview.amount(row, "required"));
            if (sameItem(shell, item)) returnsOriginalCasing = row.getLong("recovered") == 1;
        }
        require(
            suppliesNewPart && returnsOriginalCasing,
            "Material review does not quote one hatch and one original casing");
        results.put(machine().key + "ReplacementMaterialRows", rows.toString());
        return true;
    }

    private int[][] demolitionMembers(NBTTagCompound preview) {
        int[] offsets = preview.getIntArray(HologramStockNativeWire.DEMOLITION_OFFSETS), anchor = fixture.anchor();
        require(offsets.length == 3 * members.length, "Demolition proof count differs from the native fixture body");
        int[][] reviewed = new int[members.length][3];
        for (int index = 0; index < reviewed.length; index++)
            for (int axis = 0; axis < 3; axis++) reviewed[index][axis] = anchor[axis] + offsets[index * 3 + axis];
        require(
            coordinates(reviewed).equals(coordinates(members)),
            "Native demolition proof includes a different site");
        return reviewed;
    }

    private HologramStockNativeWire.Reply complete(Operation expected) {
        var begin = wire.beginAfter(beginOrdinal);
        if (begin == null) return null;
        require(
            wire.beginCount() == beginOrdinal + 1 && begin.operation == expected.wireId()
                && begin.destination == 0
                && confirmedRevision > 0
                && begin.targetRevision == confirmedRevision,
            "Unexpected action, recovery destination or target revision in actual BEGIN");
        var reply = wire.latest(begin.request);
        if (reply == null || reply.phase() == Phase.ACCEPTED || reply.phase() == Phase.ACTIVE) return null;
        require(reply.phase() == Phase.COMPLETE, "Real " + expected + " did not complete: " + reply);
        results.put(machine().key + "/" + expected + "/request", begin.request.toString());
        return reply;
    }

    private NBTTagCompound auditWhenReady() {
        if (audit == null) audit = fixture.request(bodies::audit);
        if (!audit.isDone()) return null;
        var result = audit.join();
        audit = null;
        return result;
    }

    private void verifyReplacement(NBTTagCompound after, HologramStockNativeWire.Reply terminal) {
        var old = actualCells(before);
        var current = actualCells(after);
        String changed = Arrays.toString(chosenPosition);
        var oldCasing = old.get(changed);
        var newBlock = current.get(changed);
        require(
            oldCasing != null && oldCasing.getString("tileClass")
                .isEmpty(),
            "Viewport action selected a native hatch instead of a casing");
        var hatch = newHatch();
        require(
            newBlock != null && newBlock.getInteger("metaTileId") == hatch.getItemDamage(),
            "The clicked casing did not change to the chosen LV hatch");
        require(
            old.keySet()
                .equals(current.keySet()),
            "The actual machine footprint moved");
        for (var entry : old.entrySet()) if (!entry.getKey()
            .equals(changed))
            require(
                stable(entry.getValue()).equals(stable(current.get(entry.getKey()))),
                "Replacement changed another native member " + entry.getKey());
        require(
            writePositions(after).equals(Collections.singleton(changed)) && terminal.placed() == 1,
            "Replacement did not write exactly the clicked casing coordinate");
        Map<NBTTagCompound, Long> expected = new LinkedHashMap<>();
        expected.put(HologramFourMachineWorldAudit.identity(hatch), -1L);
        expected.put(HologramFourMachineWorldAudit.identity(oldCasing()), 1L);
        require(
            inventoryDelta(after).equals(expected),
            "Expected one hatch paid and one original casing returned: " + inventoryDelta(after));
        requireGroundUnchanged(after);
        results.put(machine().key + "ReplacementWorld", after.toString());
    }

    private void verifyDemolition(NBTTagCompound after, HologramStockNativeWire.Reply terminal) {
        require(
            terminal.placed() == members.length && writePositions(after).equals(coordinates(members)),
            "Actual demolition did not remove precisely the reviewed members");
        require(
            actualCells(after).values()
                .stream()
                .allMatch(
                    cell -> AIR.equals(cell.getString("block")) && cell.getString("tileClass")
                        .isEmpty()),
            "A native member or tile remains after demolition");
        var expected = readCounts(dropOracle.getTagList("items", 10));
        require(
            !expected.isEmpty() && inventoryDelta(after).equals(expected),
            "Settled inventory does not match the independent native drop oracle: actual=" + inventoryDelta(after)
                + ", expected="
                + expected);
        requireGroundUnchanged(after);
        results.put(machine().key + "DemolitionWorld", after.toString());
        results.put(machine().key + "DemolitionOracle", dropOracle.toString());
    }

    private Map<NBTTagCompound, Long> inventoryDelta(NBTTagCompound after) {
        return difference(
            inventoryCounts(before.getCompoundTag("resources")),
            inventoryCounts(after.getCompoundTag("resources")));
    }

    private void requireGroundUnchanged(NBTTagCompound after) {
        require(
            readCounts(
                before.getCompoundTag("resources")
                    .getTagList("looseItems", 10)).equals(
                        readCounts(
                            after.getCompoundTag("resources")
                                .getTagList("looseItems", 10))),
            "Inventory destination left loose resources on the ground");
    }

    private static Set<String> writePositions(NBTTagCompound snapshot) {
        var trace = snapshot.getCompoundTag("trace");
        require(trace.getBoolean("complete"), trace.getString("failure"));
        var result = new LinkedHashSet<String>();
        var writes = trace.getTagList("writes", 10);
        for (int index = 0; index < writes.tagCount(); index++) result.add(
            Arrays.toString(
                writes.getCompoundTagAt(index)
                    .getIntArray("position")));
        return result;
    }

    private static Set<String> coordinates(int[][] places) {
        var result = new LinkedHashSet<String>();
        for (int[] place : places) result.add(Arrays.toString(place));
        return result;
    }

    private static NBTTagCompound stable(NBTTagCompound cell) {
        var result = (NBTTagCompound) cell.copy();
        result.removeTag("worldTick");
        return result;
    }

    private ItemStack oldCasing() {
        if (machine() == HologramFourMachineSpec.EBF) return new ItemStack(GregTechAPI.sBlockCasings1, 1, 11);
        var shell = Casings.TensionResistantMachineCasing;
        return new ItemStack(shell.getBlock(), 1, shell.getBlockMeta());
    }

    private ItemStack newHatch() {
        return HologramNativeStructureActionsFixture.replacement(machine());
    }

    private static boolean sameItem(ItemStack first, ItemStack second) {
        return first != null && second != null && first.isItemEqual(second);
    }

    private static boolean formed(NBTTagCompound audit) {
        return audit.getCompoundTag("controller")
            .getBoolean("naturalFormed");
    }

    private static boolean settled(NBTTagCompound audit) {
        return audit.getCompoundTag("recovery")
            .getBoolean("clear");
    }

    private HologramFourMachineSpec machine() {
        return MACHINES.get(machineIndex);
    }

    private boolean click(String key) throws Exception {
        if (screen.ui.shell.targetBounds(key) == null) return false;
        HologramMuiProbeInput.nativeTarget(screen, key, input(key));
        minFrame = frame;
        return true;
    }

    private Map<String, Object> input(String key) {
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("step", step.name());
        row.put("machine", machine().key);
        row.put("control", key);
        row.put("mostRecentNaturalGuiFrame", frame);
        input.add(row);
        return row;
    }

    private void advance(Step next) {
        step = next;
        entered = System.nanoTime();
        report.put("step", step.name());
        report.put("currentMachine", machine().key);
    }

    private void screenshot(String name) {
        capture = name;
    }

    private boolean saveFrame(String name) {
        if (frames.containsKey(name)) return true;
        screenshot(name);
        return false;
    }

    void guiPost(GuiScreen gui, long sequence) throws Exception {
        if (gui != screen) return;
        frame = sequence;
        var data = screen.ui.session.state().data;
        Map<String, Object> observation = new LinkedHashMap<>();
        observation.put("stage", data.getString("nativeStage"));
        observation.put("ready", data.getBoolean("nativeTargetReady"));
        observation.put(
            "mode",
            screen.nativeControllerState()
                .action()
                .name());
        observation.put("selected", screen.ui.preview.selected());
        observation.put("dock", screen.ui.shell.dockPage());
        observation.put("modal", screen.ui.shell.tutorialModalIdentity());
        observation.put("targetRevision", data.getLong("nativeTargetRevision"));
        observation.put("replacementCells", data.getInteger("nativeReplacementCount"));
        observation.put("targetReason", data.getString("nativeTargetReason"));
        observation.put("notice", screen.ui.session.notice());
        report.put("lastUi", observation);
        if (capture == null) return;
        Files.createDirectories(output.resolve("screenshots"));
        String name = capture + ".png";
        Minecraft mc = Minecraft.getMinecraft();
        ScreenShotHelper.saveScreenshot(output.toFile(), name, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        require(
            Files.isRegularFile(
                output.resolve("screenshots")
                    .resolve(name)),
            "Natural GUI frame screenshot missing");
        Map<String, Object> screenshot = new LinkedHashMap<>();
        screenshot.put("frame", frame);
        screenshot.put("file", "screenshots/" + name);
        frames.put(capture, screenshot);
        capture = null;
    }

    void fail(String failure) throws Exception {
        preparingReward = false;
        report.putIfAbsent("failure", failure);
        report.put("passed", false);
        if (wire != null) report.put("wire", wire.snapshot());
        write();
    }

    boolean finish(Minecraft mc) throws Exception {
        var context = HologramClientStockNative.context(mc);
        if (HologramClientStockNative.OWNER.pendingHere(context)) {
            HologramClientStockNative.OWNER.cancelHere(context, System.nanoTime());
            return false;
        }
        if (fixture == null) return true;
        if (!closeEditor(mc)) return false;
        if (cleanup == null) cleanup = fixture.request(() -> {
            if (fixture.recoveryState()
                .getBoolean("clear")) bodies.closeBody();
            return fixture.restore();
        });
        if (!cleanup.isDone()) return false;
        var restoration = cleanup.join();
        boolean pending = restoration.getBoolean("cleanupPending");
        boolean clear = restoration.getCompoundTag("recoveryGuard")
            .getBoolean("clear");
        report.put("restoration", restoration.toString());
        report.put("restored", !pending && restoration.getBoolean("inventoryAndSlotRestored"));
        report.put("cleanupPending", pending);
        report.put("recoveryClear", clear);
        if (pending && !fixture.preparationBlocked()) {
            cleanup = null;
            return false;
        }
        if (wire != null) {
            report.put("wire", wire.snapshot());
            wire.close();
        }
        report.put(
            "passed",
            !report.containsKey("failure") && step == Step.DONE
                && Boolean.TRUE.equals(report.get("restored"))
                && clear);
        write();
        return true;
    }

    private void write() throws Exception {
        Files.write(
            output.resolve("gtmb-native-structure-actions.json"),
            new GsonBuilder().setPrettyPrinting()
                .create()
                .toJson(report)
                .getBytes(StandardCharsets.UTF_8));
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
