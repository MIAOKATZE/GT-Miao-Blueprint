// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.ForgeDirection;

import org.lwjgl.input.Keyboard;

import com.miaokatze.gtmb.hologram.HologramControllerFormation;
import com.miaokatze.gtmb.hologram.HologramEbfDemolitionPreviewAudit;
import com.miaokatze.gtmb.hologram.HologramEbfSharedCoilFixture;
import com.miaokatze.gtmb.hologram.HologramFourMachineWorldFixture;
import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;

public final class HologramEbfDemolitionPreviewProbe implements AutoCloseable {

    static final String PROFILE = "ebf-demolition-preview";
    static final String PASSED = "ebfDemolitionPreviewPassed";

    private static final String ACTION = "control.1722";
    private static final String BACK = "control.1731";
    private static final int WORLD_FRAME_SAMPLE = 4;
    private static final long PREVIEW_TICKS = 1200;
    private static final HologramStockNativeWire.Operation DEMOLISH = HologramStockNativeWire.Operation.DEMOLISH;

    private enum Step {
        CLOSE_SETUP_FOR_GAP,
        BREAK_FOR_GHOST,
        WAIT_UNFORMED,
        OPEN_UNFORMED,
        CHECK_UNFORMED,
        CHECK_LIVE_GHOST,
        RESTORE_SOURCE,
        WAIT_FORMATION_NOTICE,
        CHECK_RETIRED_GHOST,
        STAGING,
        WAIT_FORMED,
        CLOSE_SETUP,
        OPEN,
        CHECK_OPEN,
        SELECT_ACTION,
        CHECK_PREVIEW,
        CHECK_EXPIRED,
        GO_BACK,
        CLOSE_WORKBENCH,
        CHECK_CLOSED_WORLD,
        CHECK_UNCHANGED
    }

    private final HologramFourMachineWorldFixture fixture;
    private final HologramEbfSharedCoilFixture pair;
    private final HologramFourMachineWireAudit wire;
    private final Path output;
    private final Map<String, Object> report = new LinkedHashMap<>();
    private final HologramFourMachineScreenVisit screenVisit = new HologramFourMachineScreenVisit();
    private final List<Map<String, Object>> previews = new ArrayList<>();
    private final List<Map<String, Object>> inputs = new ArrayList<>();
    private final boolean originalWorldPreview = HologramClient.worldPreview;
    private CompletableFuture<NBTTagCompound> pending;
    private HologramScreen screen;
    private Step step = Step.CLOSE_SETUP_FOR_GAP;
    private NBTTagCompound before;
    private int initialPhase, eventStart, capturesBefore, beginsBefore;
    private int preparedSources, preparedSide;
    private int worldFrames, worldFrameStart;
    private long worldDrawStart, previewTick;
    private boolean neighbor, actionDockPressed, modelDrawn, previewDrawn;
    private boolean workbenchCaptured;
    private boolean tutorialExitPending;
    private UUID negativeRequest;
    private HologramStockNativeWire.ServerObservation preview;
    private int formedWorldFrames;
    private int[][] sourcePositions;
    private TileEntity formationTile;
    private HologramState formationTarget;
    private long formationRevision;
    private boolean formWithWorkbenchOpen;

    HologramEbfDemolitionPreviewProbe(HologramFourMachineWorldFixture fixture, HologramEbfSharedCoilFixture pair,
        HologramFourMachineWireAudit wire, Path output, Map<String, Object> parent) {
        this.fixture = fixture;
        this.pair = pair;
        this.wire = wire;
        this.output = output;
        parent.put("demolitionPreview", report);
        report.put("previews", previews);
        report.put("inputs", inputs);
        HologramClient.worldPreview = true;
        MinecraftForge.EVENT_BUS.register(this);
    }

    boolean verifyInitialUnformed(Minecraft mc, HologramScreen setup) throws Exception {
        report.put("initialUnformedPhase", initialPhase);
        if (initialPhase == 0) {
            screen = setup;
            require(
                !screen.nativeActionSelectionBlocker(DEMOLISH)
                    .isEmpty(),
                "Unformed workbench enabled demolition");
            var request = confirmation(
                mc,
                0,
                screen.nativeControllerState()
                    .targetRevision(),
                0,
                ForgeDirection.NORTH.ordinal());
            require(HologramNetwork.sendStockNativePrepare(request), "Unformed PREPARE was not sent");
            negativeRequest = request.key()
                .request();
            initialPhase++;
        }
        if (initialPhase == 1) {
            var refusal = refusal(negativeRequest, "没成型");
            if (refusal == null) return false;
            report.put("unformedRefusal", refusal);
            report.put("unformedConfirmationBlocked", true);
            initialPhase++;
        }
        return screen == mc.currentScreen;
    }

    HologramScreen screen() {
        return screen;
    }

    String progressPhase(boolean initial) {
        report.put("modelDrawn", modelDrawn);
        report.put("previewDrawn", previewDrawn);
        report.put("worldFramesSinceSample", worldFrames - worldFrameStart);
        report.put("worldDrawsSinceSample", HologramRenderer.worldDrawCalls() - worldDrawStart);
        if (formationTile != null) {
            report.put("previousFormationRevision", formationRevision);
            report.put("currentFormationRevision", HologramControllerFormation.revision(formationTile));
        }
        var witness = MiaoVisonLiteRenderer.lastWorldRenderWitness();
        report.put("lastWorldSubmittedLists", witness == null ? 0 : witness.lists);
        if (step == Step.SELECT_ACTION && screen != null) {
            report.put("demolitionActionVisible", HologramMuiProbeInput.nativeVisibleWidget(screen, ACTION) != null);
            report.put("demolitionActionBlocker", screen.nativeActionSelectionBlocker(DEMOLISH));
            report.put("structureLauncherBounds", screen.ui.shell.targetBounds("launcher.3"));
            report.put("demolitionActionBounds", screen.ui.shell.targetBounds(ACTION));
            report.put("modalPresent", screen.ui.shell.hasModalPanel());
        }
        if (step == Step.CHECK_EXPIRED)
            report.put("observedPreviewAgeTicks", HologramEbfDemolitionPreviewAudit.serverTick() - previewTick);
        return initial ? "UNFORMED_" + initialPhase : (neighbor ? "SOUTH_" : "NORTH_") + step.name();
    }

    void stage(int[][] positions, HologramScreen setup) {
        screen = setup;
        screenVisit.open(screen, () -> {});
        sourcePositions = positions;
    }

    boolean advance(Minecraft mc) throws Exception {
        report.put("step", step.name());
        report.put("controller", neighbor ? "SOUTH" : "NORTH");
        if (screen == mc.currentScreen && screen.ui.tutorial.active()) {
            modelDrawn = false;
            if (screenVisit.takeTutorialExit(screen, true)) {
                tutorialExitPending = true;
                report.put(
                    "tutorialBeforeExit",
                    screen.ui.tutorial.diagnosticState()
                        .toString());
                HologramMuiProbeInput.key(screen, (char) 0, Keyboard.KEY_ESCAPE);
            }
            return false;
        }
        if (tutorialExitPending && screen == mc.currentScreen) {
            report.put(
                "tutorialAfterExit",
                screen.ui.tutorial.diagnosticState()
                    .toString());
            tutorialExitPending = false;
        }
        switch (step) {
            case CLOSE_SETUP_FOR_GAP -> {
                closeWorkbench();
                if (mc.currentScreen != null) return false;
            }
            case BREAK_FOR_GHOST -> pending = fixture
                .request(() -> pair.removeSourceCasingForProjection(sourcePositions));
            case WAIT_UNFORMED -> {
                if (!waitForNaturalFormation(false)) return false;
            }
            case OPEN_UNFORMED -> {
                modelDrawn = false;
                if (!openWorkbench(mc, false)) return false;
            }
            case CHECK_UNFORMED -> {
                var state = screen.ui.session.state().data;
                if (!modelDrawn || !"UNFORMED".equals(state.getString("nativeStage"))
                    || !state.getBoolean("nativeTargetReady")
                    || !state.getBoolean("projectionDataComplete")) return false;
                var site = screen.stockNativeSite();
                require(site != null, "Missing the reopened unformed native controller");
                formationTile = site.controller();
                formationTarget = screen.ui.session.state();
                formationRevision = HologramControllerFormation.revision(formationTile);
                if (formWithWorkbenchOpen) {
                    step = Step.RESTORE_SOURCE;
                    return false;
                }
                startWorldSample();
                closeWorkbench();
            }
            case CHECK_LIVE_GHOST -> {
                if (mc.currentScreen != null || HologramRenderer.worldDrawCalls() == worldDrawStart) return false;
                var witness = MiaoVisonLiteRenderer.lastWorldRenderWitness();
                if (witness == null || witness.state != formationTarget
                    || witness.moving
                    || witness.lists <= 0
                    || witness.anchorX != formationTile.xCoord
                    || witness.anchorY != formationTile.yCoord
                    || witness.anchorZ != formationTile.zCoord) return false;
                report.put("ghostDrawsBeforeNaturalFormation", HologramRenderer.worldDrawCalls() - worldDrawStart);
                report.put("ghostSubmittedListsBeforeNaturalFormation", witness.lists);
            }
            case RESTORE_SOURCE -> pending = fixture.request(pair::restoreSourceCasingForProjection);
            case WAIT_FORMATION_NOTICE -> {
                if (!waitForNaturalFormation(true)) return false;
                long received = HologramControllerFormation.revision(formationTile);
                if (received <= formationRevision) return false;
                require(
                    mc.theWorld.getTileEntity(formationTile.xCoord, formationTile.yCoord, formationTile.zCoord)
                        == formationTile,
                    "Signal replaced the original client tile instead of expiring its ghost");
                report.put(formWithWorkbenchOpen ? "openViewFormationSignal" : "closedViewFormationSignal", received);
                if (formWithWorkbenchOpen) {
                    require(
                        mc.currentScreen == screen
                            && "UNFORMED".equals(screen.ui.session.state().data.getString("nativeStage")),
                        "The second signal did not reach the still-open unformed view");
                    closeWorkbench();
                } else require(mc.currentScreen == null, "Natural formation reopened the workbench");
                startWorldSample();
            }
            case CHECK_RETIRED_GHOST -> {
                if (mc.currentScreen != null || worldFrames - worldFrameStart < WORLD_FRAME_SAMPLE) return false;
                requireZeroWorldDraws(formWithWorkbenchOpen ? "closing a stale unformed view" : "natural formation");
                report.put(formWithWorkbenchOpen ? "staleViewClosedWorldDraws" : "naturalFormationWorldDraws", 0);
                if (!formWithWorkbenchOpen) {
                    formWithWorkbenchOpen = true;
                    step = Step.BREAK_FOR_GHOST;
                    return false;
                }
                pending = fixture.request(() -> {
                    pair.stageOppositeNeighbor(sourcePositions);
                    return null;
                });
            }
            case STAGING -> {
                if (!pending.isDone()) return false;
                pending.join();
                pending = fixture.request(pair::armPreviewWhenFormed);
            }
            case WAIT_FORMED -> {
                if (!pending.isDone()) return false;
                before = pending.join();
                if (before == null) {
                    pending = fixture.request(pair::armPreviewWhenFormed);
                    return false;
                }
                report.put("sharedNativeCoils", before.getInteger("sharedCoilCount"));
                report.put("before", before.toString());
                beginsBefore = wire.beginCount();
            }
            case CLOSE_SETUP -> closeWorkbench();
            case OPEN -> {
                if (!pending.isDone()) return false;
                pending.join();
                modelDrawn = false;
                previewDrawn = false;
                workbenchCaptured = false;
                actionDockPressed = false;
                eventStart = wire.eventCount();
                capturesBefore = HologramEbfDemolitionPreviewAudit.captures();
                startWorldSample();
                if (mc.currentScreen != null || !openWorkbench(mc, neighbor)) return false;
            }
            case CHECK_OPEN -> {
                var state = screen.ui.session.state().data;
                if (!modelDrawn || worldFrames - worldFrameStart < WORLD_FRAME_SAMPLE
                    || !state.getBoolean("nativeTargetReady")
                    || !"FORMED".equals(state.getString("nativeStage"))) return false;
                require(
                    HologramEbfDemolitionPreviewAudit.captures() == capturesBefore,
                    "Ordinary formed right click walked demolition members");
                requireZeroWorldDraws("formed workbench");
                formedWorldFrames = worldFrames - worldFrameStart;
            }
            case SELECT_ACTION -> {
                if (!present(ACTION)) {
                    if (!actionDockPressed && present("launcher.3")) {
                        click("launcher.3");
                        actionDockPressed = true;
                    }
                    return false;
                }
                if (!screen.nativeActionSelectionBlocker(DEMOLISH)
                    .isEmpty()) return false;
                startWorldSample();
                click(ACTION);
            }
            case CHECK_PREVIEW -> {
                var reply = demolitionReply();
                if (reply == null) return false;
                require(
                    reply.phase() == HologramStockNativeWire.Phase.CAPABLE && reply.observation() != null,
                    "Formed demolition PREPARE was refused: " + reply.reason());
                if (!previewDrawn || worldFrames - worldFrameStart < WORLD_FRAME_SAMPLE) return false;
                var ui = screen.smokeDemolitionPreview();
                require(
                    ui.getBoolean("open") && ui.getBoolean("ready")
                        && ui.getBoolean("canConfirm")
                        && !ui.getString("scope")
                            .isEmpty(),
                    "Actual preview dialog did not expose its ready scope and confirmation control");
                var server = reply.observation()
                    .siteSettings();
                for (String key : Arrays.asList(
                    HologramStockNativeWire.DEMOLITION_BODY_COUNT,
                    HologramStockNativeWire.DEMOLITION_CONTROLLER_COUNT,
                    HologramStockNativeWire.DEMOLITION_DESTINATION))
                    require(
                        ui.hasKey(key, 3) && ui.getInteger(key) == server.getInteger(key),
                        "Actual preview dialog disagreed with the native reply: " + key);
                requireZeroWorldDraws("demolition preview");
                preview = reply.observation();
                verifyMembers(preview);
                previewTick = HologramEbfDemolitionPreviewAudit.serverTick();
                negativeRequest = null;
                if (!neighbor) step = Step.CHECK_EXPIRED;
            }
            case CHECK_EXPIRED -> {
                long elapsed = HologramEbfDemolitionPreviewAudit.serverTick() - previewTick;
                if (elapsed < PREVIEW_TICKS) return false;
                if (negativeRequest == null) {
                    var request = confirmation(
                        mc,
                        preview.siteSettings()
                            .getInteger(HologramStockNativeWire.DEMOLITION_DESTINATION),
                        preview.targetRevision(),
                        preparedSources,
                        preparedSide);
                    require(HologramNetwork.sendStockNativeConfirmation(request), "Expired BEGIN was not sent");
                    negativeRequest = request.key()
                        .request();
                    return false;
                }
                String refusal = refusal(negativeRequest, "拆除清单已失效");
                if (refusal == null) return false;
                report.put("expiredConfirmation", refusal);
                report.put("expiredConfirmationAgeTicks", elapsed);
            }
            case GO_BACK -> {
                if (present(BACK)) click(BACK);
                else require(neighbor && !screen.ui.shell.hasModalPanel(), "Preview lost its ordinary Back button");
            }
            case CLOSE_WORKBENCH -> {
                if (screen.ui.shell.hasModalPanel()) return false;
                requireZeroWorldDraws("after closing the confirmation");
                startWorldSample();
                closeWorkbench();
            }
            case CHECK_CLOSED_WORLD -> {
                if (mc.currentScreen != null || worldFrames - worldFrameStart < WORLD_FRAME_SAMPLE) return false;
                requireZeroWorldDraws("closed workbench");
                previews.get(previews.size() - 1)
                    .put("closedWorldFrames", worldFrames - worldFrameStart);
                pending = fixture.request(pair::previewSnapshot);
            }
            case CHECK_UNCHANGED -> {
                if (!pending.isDone()) return false;
                verifyUnchanged(pending.join());
                if (neighbor) {
                    require(
                        wire.beginCount() == beginsBefore + 1 && !wire.admitted(negativeRequest),
                        "The preview run submitted an unexpected execution request");
                    report.put("ordinaryRightClickCaptureCalls", 0);
                    report.put("previewWorldWrites", 0);
                    report.put("previewActorInventoryChanged", false);
                    return true;
                }
                neighbor = true;
                pending = fixture.request(() -> {
                    pair.standAtNeighbor();
                    return null;
                });
                step = Step.OPEN;
                return false;
            }
        }
        step = Step.values()[step.ordinal() + 1];
        return false;
    }

    private boolean waitForNaturalFormation(boolean expectedFormed) {
        if (!pending.isDone()) return false;
        var result = pending.join();
        if (result == null) {
            pending = fixture.request(() -> pair.projectionFormation(expectedFormed));
            return false;
        }
        return result.getBoolean("naturalFormed") == expectedFormed;
    }

    private void verifyMembers(HologramStockNativeWire.ServerObservation result) {
        var data = result.siteSettings();
        int[] origin = pair.controllerPosition(neighbor);
        require(
            Arrays.equals(origin, new int[] { result.x(), result.y(), result.z() }),
            "Demolition preview belongs to a different furnace");
        require(
            data.func_150296_c()
                .size() == 3 && data.getInteger(HologramStockNativeWire.DEMOLITION_BODY_COUNT) == 33
                && data.getInteger(HologramStockNativeWire.DEMOLITION_CONTROLLER_COUNT) == 1
                && data.hasKey(HologramStockNativeWire.DEMOLITION_DESTINATION, 3),
            "The demolition reply must carry only the body count, controller count and destination");
        int[][] members = HologramEbfDemolitionPreviewAudit.membersAt(origin);
        require(
            members.length == 34 && Arrays.equals(members[33], origin),
            "Server did not retain the controller last");
        var actual = new LinkedHashSet<List<Integer>>();
        for (int[] p : members)
            require(actual.add(Arrays.asList(p[0], p[1], p[2])), "Server repeated a demolition member");
        var expected = new LinkedHashSet<List<Integer>>();
        for (int[] p : pair.memberPositions(neighbor)) expected.add(Arrays.asList(p[0], p[1], p[2]));
        require(
            actual.equals(expected),
            "Preview members differ from the independent fixture: " + actual + " / " + expected);
        require(
            HologramEbfDemolitionPreviewAudit.captures() == capturesBefore + 1,
            "Explicit preview did not perform exactly one member walk");
        var proof = new LinkedHashMap<String, Object>();
        proof.put("facing", neighbor ? "SOUTH" : "NORTH");
        proof.put("bodyCells", 33);
        proof.put("controllerCells", 1);
        proof.put("destination", data.getInteger(HologramStockNativeWire.DEMOLITION_DESTINATION));
        proof.put("coordinates", actual);
        proof.put("workbenchModelDrawn", true);
        proof.put("formedWorldFrames", formedWorldFrames);
        proof.put("previewWorldFrames", worldFrames - worldFrameStart);
        proof.put("worldProjectionDraws", 0);
        previews.add(proof);
    }

    private void verifyUnchanged(NBTTagCompound after) {
        require(
            before.getTag("cells")
                .equals(after.getTag("cells"))
                && before.getTag("inventory")
                    .equals(after.getTag("inventory"))
                && before.getTag("looseItems")
                    .equals(after.getTag("looseItems"))
                && before.getInteger("selectedSlot") == after.getInteger("selectedSlot"),
            "Preview changed native members, actor inventory, selected projector or ground items");
        var writes = after.getCompoundTag("worldWrites");
        require(
            writes.getBoolean("complete") && writes.getTagList("writes", 10)
                .tagCount() == 0 && after.getBoolean("recoveryClear"),
            "Preview wrote to the observed world or left recovery work");
        report.put("unchanged", after.toString());
    }

    private HologramStockNativeWire.Reply demolitionReply() {
        var events = wire.snapshot();
        UUID explicit = null;
        for (var event : events.subList(eventStart, events.size())) {
            if (!"C2S".equals(event.get("direction"))
                || !Integer.valueOf(HologramStockNativeWire.Command.PREPARE.ordinal())
                    .equals(event.get("nativeCommand"))
                || !Integer.valueOf(DEMOLISH.wireId())
                    .equals(event.get("nativeOperation")))
                continue;
            require(explicit == null, "One demolition action sent multiple PREPARE requests");
            explicit = UUID.fromString((String) event.get("request"));
            preparedSources = (Integer) event.get("sources");
            preparedSide = (Integer) event.get("side");
        }
        return explicit == null ? null : wire.latest(explicit);
    }

    private String refusal(UUID request, String expected) {
        var reply = wire.latest(request);
        if (reply == null) return null;
        require(
            reply.phase() == HologramStockNativeWire.Phase.REFUSED && reply.placed() == 0
                && reply.reason()
                    .contains(expected),
            "Wrong demolition refusal: " + reply);
        return reply.reason();
    }

    private HologramStockNativeWire.Confirmation confirmation(Minecraft mc, int destination, long revision, int sources,
        int side) {
        var site = screen.stockNativeSite();
        require(site != null, "Missing exact native controller site");
        var tool = HologramClientStockNative.canonicalTool(
            mc.thePlayer.getHeldItem()
                .getTagCompound()
                .getString("gtitHologramToolId"));
        require(tool != null, "Missing real held projector identity");
        var tile = site.controller();
        return HologramStockNativeWire.Confirmation.projection(
            new HologramStockNativeWire.Key(UUID.randomUUID(), HologramNetwork.nextConstructionIntentSequence()),
            mc.thePlayer.dimension,
            tool,
            tile.xCoord,
            tile.yCoord,
            tile.zCoord,
            side,
            mc.thePlayer.inventory.currentItem,
            site.facing(),
            1,
            false,
            false,
            sources,
            new HologramStockNativeWire.Projection(
                site.controllerId(),
                DEMOLISH,
                Collections.emptyMap(),
                Collections.emptyList(),
                destination,
                revision));
    }

    private void startWorldSample() {
        worldFrameStart = worldFrames;
        worldDrawStart = HologramRenderer.worldDrawCalls();
    }

    private void requireZeroWorldDraws(String visit) {
        require(
            HologramClient.worldPreview && HologramRenderer.worldDrawCalls() == worldDrawStart,
            "Native ghost geometry submitted during " + visit);
    }

    private boolean openWorkbench(Minecraft mc, boolean second) throws Exception {
        int[] p = pair.controllerPosition(second);
        ForgeDirection front = second ? ForgeDirection.SOUTH : ForgeDirection.NORTH;
        double standX = p[0] + front.offsetX * 4 + .5, standZ = p[2] + front.offsetZ * 4 + .5;
        if (mc.theWorld.getTileEntity(p[0], p[1], p[2]) == null || Math.abs(mc.thePlayer.posX - standX) > .75
            || Math.abs(mc.thePlayer.posZ - standZ) > .75) return false;
        var hit = mc.objectMouseOver;
        try {
            screen = HologramColdOpenTiming.nativeControllerClick(mc, p[0], p[1], p[2], front.ordinal(), ignored -> {});
        } finally {
            mc.objectMouseOver = hit;
        }
        screenVisit.open(screen, () -> {});
        return true;
    }

    private void closeWorkbench() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.currentScreen == screen) mc.displayGuiScreen(null);
    }

    private boolean present(String key) {
        return screen.ui.shell.targetBounds(key) != null;
    }

    private void click(String key) throws Exception {
        Map<String, Object> input = new LinkedHashMap<>();
        HologramMuiProbeInput.nativeTarget(screen, key, input);
        require(Boolean.TRUE.equals(input.get("widgetEnabled")), "Disabled demolition probe target " + key);
        inputs.add(input);
    }

    void guiPost(GuiScreen gui, long frame) throws Exception {
        if (gui != screen || initialPhase != 2 || step == Step.STAGING || step == Step.WAIT_FORMED) return;
        if (screen.ui.tutorial.active()) return;
        if (step == Step.CHECK_PREVIEW) {
            var confirmation = screen.smokeDemolitionPreview();
            if (!previewDrawn && present(BACK) && confirmation.getBoolean("ready")) {
                require(
                    confirmation.getInteger(HologramStockNativeWire.DEMOLITION_BODY_COUNT) == 33
                        && confirmation.getInteger(HologramStockNativeWire.DEMOLITION_CONTROLLER_COUNT) == 1
                        && HologramRenderer.previewDisplayState() == null
                        && HologramRenderer.editorMaterialPresentation() == null,
                    "Demolition confirmation did not draw the exact counts with a blank viewport");
                captureScreen(neighbor ? "demolition-preview-south.png" : "demolition-preview-north.png", frame);
                previewDrawn = true;
            }
            return;
        }
        var display = HologramRenderer.previewDisplayState();
        if (display == null || display.identity != screen.ui.session.state().identity) return;
        var rendered = HologramRenderer.editor()
            .lessonInspection(display);
        if (!rendered.getBoolean("snapshotPresented") || rendered.getInteger("presentedVisibleCellCount") <= 0) return;
        modelDrawn = true;
        if (step == Step.SELECT_ACTION && !workbenchCaptured) {
            captureScreen(neighbor ? "demolition-workbench-south.png" : "demolition-workbench-north.png", frame);
            workbenchCaptured = true;
        }
    }

    private void captureScreen(String image, long frame) throws Exception {
        var mc = Minecraft.getMinecraft();
        Files.createDirectories(output.resolve("screenshots"));
        ScreenShotHelper.saveScreenshot(output.toFile(), image, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        require(
            Files.isRegularFile(
                output.resolve("screenshots")
                    .resolve(image)),
            "Preview screenshot was not written");
        report.put(image, frame);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void worldPost(RenderWorldLastEvent event) {
        worldFrames++;
    }

    @Override
    public void close() {
        MinecraftForge.EVENT_BUS.unregister(this);
        HologramClient.worldPreview = originalWorldPreview;
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }
}
