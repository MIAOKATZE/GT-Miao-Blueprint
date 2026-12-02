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
import java.util.concurrent.CompletableFuture;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.ForgeDirection;

import org.lwjgl.input.Keyboard;

import com.miaokatze.gtmb.hologram.HologramEbfDemolitionExecutionAudit;
import com.miaokatze.gtmb.hologram.HologramEbfDemolitionExecutionFixture;
import com.miaokatze.gtmb.hologram.HologramFourMachineWorldFixture;
import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Phase;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.PlayerEvent;
import gregtech.api.metatileentity.BaseMetaTileEntity;

public final class HologramEbfDemolitionExecutionProbe implements AutoCloseable {

    static final String PROFILE = "ebf-demolition-run";
    static final String PASSED = "ebfDemolitionExecutionPassed";
    static final String DISCONNECT_PROFILE = "ebf-demolition-disconnect";
    static final String DISCONNECT_PASSED = "ebfDemolitionDisconnectPassed";
    private static final int CASE_HOLD = 7, TOTAL = 34, WORLD_FRAME_SAMPLE = 4;

    private enum Scenario {

        COMPLETE(0, 1, TOTAL),
        COMPLETE_UNCUT(0, -1, TOTAL),
        RUNNING(0, 1, TOTAL),
        STOP(0, CASE_HOLD, CASE_HOLD),
        ZERO(0, 0, 0),
        PROTECTED(0, CASE_HOLD, CASE_HOLD),
        REPLACED(0, CASE_HOLD, CASE_HOLD),
        SNEAKING_AE(1, 1, TOTAL),
        CREATIVE(0, 1, TOTAL),
        BACKPACK(2, 1, TOTAL),
        AE_UNAVAILABLE(1, 0, 0),
        BACKPACK_UNAVAILABLE(2, 0, 0),
        INVENTORY_OVERFLOW(0, 1, TOTAL),
        BACKPACK_OVERFLOW(2, 1, TOTAL),
        AE_OVERFLOW(1, 1, TOTAL),
        DISCONNECT(0, CASE_HOLD, CASE_HOLD);

        final int destination, holdAt, removed;

        Scenario(int destination, int holdAt, int removed) {
            this.destination = destination;
            this.holdAt = holdAt;
            this.removed = removed;
        }

        boolean unavailable() {
            return this == AE_UNAVAILABLE || this == BACKPACK_UNAVAILABLE;
        }

        boolean overflow() {
            return this == INVENTORY_OVERFLOW || this == BACKPACK_OVERFLOW || this == AE_OVERFLOW;
        }
    }

    private enum Step {
        STAGE,
        WAIT_STAGE,
        ARM,
        WAIT_FORMED,
        OPEN,
        SELECT,
        PREVIEW,
        CONFIRM,
        HOLD,
        CUT_POINT,
        APPLY_CONTROL,
        WAIT_RESULT,
        SETTLED,
        REPEAT_STOP,
        VERIFY_STABLE
    }

    private final HologramFourMachineWorldFixture fixture;
    private final HologramEbfDemolitionExecutionFixture nativeFixture;
    private final HologramFourMachineWireAudit wire;
    private final Path output;
    private final Map<String, Object> report = new LinkedHashMap<>();
    private final List<Map<String, Object>> completed = new ArrayList<>();
    private final HologramFourMachineScreenVisit screenVisit = new HologramFourMachineScreenVisit();
    private final boolean originalWorldPreview = HologramClient.worldPreview;
    private Scenario scenario = Scenario.COMPLETE;
    private Step step = Step.STAGE;
    private CompletableFuture<Void> staged;
    private CompletableFuture<Boolean> formed;
    private CompletableFuture<Boolean> running;
    private CompletableFuture<NBTTagCompound> audit;
    private CompletableFuture<NBTTagCompound> lastBodyAudit;
    private NBTTagCompound before, oracle, terminal;
    private int[][] ordered;
    private HologramScreen screen;
    private HologramFourMachineWireAudit.Begin begin;
    private HologramStockNativeWire.Reply result;
    private long worldDrawStart, caseStarted = System.nanoTime(), confirmAt, resumedAt;
    private long demolitionClickedAt, confirmableFrameAt;
    private int worldFrames, frameAtClose, beginsBefore;
    private int repeatEventStart;
    private boolean openedDock, modelDrawn, previewDrawn, changedDestination;
    private boolean tutorialExitPending;
    private volatile boolean disconnectRequested, serverActorLoggedOut, serverRejoined;
    private Object originalConnection, originalClientWorld;
    private long reloginTick;
    private String publishedProgress = "";

    HologramEbfDemolitionExecutionProbe(HologramFourMachineWorldFixture fixture,
        HologramEbfDemolitionExecutionFixture nativeFixture, HologramFourMachineWireAudit wire, Path output,
        Map<String, Object> parent) {
        this.fixture = fixture;
        this.nativeFixture = nativeFixture;
        this.wire = wire;
        this.output = output;
        if (DISCONNECT_PROFILE.equals(System.getProperty("miaotest.host.profile"))) {
            scenario = Scenario.DISCONNECT;
            FMLCommonHandler.instance()
                .bus()
                .register(this);
        }
        parent.put(scenario == Scenario.DISCONNECT ? "ebfDemolitionDisconnect" : "ebfDemolitionExecution", report);
        report.put("completedCases", completed);
        report.put("confirmableFrameTimingIncludesClientScheduling", true);
        report
            .put("deliveryTimingBoundary", "Native recovery flush returned with the terminal world-drop ledger clear");
        if (scenario != Scenario.DISCONNECT) report.put("uninterruptedTimingCase", Scenario.COMPLETE_UNCUT.name());
        HologramClient.worldPreview = true;
        MinecraftForge.EVENT_BUS.register(this);
    }

    boolean advance(Minecraft mc) throws Exception {
        report.put("scenario", scenario.name());
        report.put("step", step.name());
        require(
            System.nanoTime() - caseStarted < (scenario == Scenario.DISCONNECT ? 180L : 100L) * 1_000_000_000L,
            "Execution scenario exceeded its deadline: " + scenario + " / " + step);
        if (screen != null && screen == mc.currentScreen && screen.ui.tutorial.active()) {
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
            case STAGE -> stage();
            case WAIT_STAGE -> {
                if (!staged.isDone()) return false;
                staged.join();
            }
            case ARM -> formed = fixture.request(nativeFixture::armWhenFormed);
            case WAIT_FORMED -> {
                if (!formed.isDone()) return false;
                if (!formed.join()) {
                    step = Step.ARM;
                    return false;
                }
                worldDrawStart = HologramRenderer.worldDrawCalls();
            }
            case OPEN -> {
                var held = mc.thePlayer.getHeldItem();
                int[] p = fixture.anchor();
                if (held == null || !held.hasTagCompound()
                    || HologramClientStockNative.canonicalTool(
                        held.getTagCompound()
                            .getString("gtitHologramToolId"))
                        == null
                    || !(mc.theWorld.getTileEntity(p[0], p[1], p[2]) instanceof BaseMetaTileEntity base)
                    || base.getMetaTileID() != 1000
                    || base.getMetaTileEntity() == null) return false;
                var oldHit = mc.objectMouseOver;
                try {
                    screen = HologramColdOpenTiming
                        .nativeControllerClick(mc, p[0], p[1], p[2], ForgeDirection.NORTH.ordinal(), ignored -> {});
                    screenVisit.open(screen, () -> {});
                } finally {
                    mc.objectMouseOver = oldHit;
                }
            }
            case SELECT -> {
                if (!modelDrawn || !screen.nativeActionSelectionBlocker(HologramStockNativeWire.Operation.DEMOLISH)
                    .isEmpty()) return false;
                if (!present("control.1722")) {
                    if (!openedDock && present("launcher.3")) {
                        click("launcher.3");
                        openedDock = true;
                    }
                    return false;
                }
                demolitionClickedAt = System.nanoTime();
                click("control.1722");
            }
            case PREVIEW -> {
                var preview = screen.smokeDemolitionPreview();
                if (!preview.getBoolean("ready") || confirmableFrameAt == 0) return false;
                if (preview.getInteger("destination") != scenario.destination) {
                    require(!changedDestination, "The real destination selector did not change");
                    click("control." + (1732 + scenario.destination));
                    changedDestination = true;
                    return false;
                }
                if (!preview.getBoolean("canConfirm") || !previewDrawn) return false;
                if (scenario == Scenario.RUNNING) {
                    if (running == null) running = fixture.request(nativeFixture::prepareLiveRecipe);
                    if (!running.isDone()) return false;
                    if (!running.join()) {
                        running = null;
                        return false;
                    }
                }
                require(
                    preview.getInteger(HologramStockNativeWire.DEMOLITION_BODY_COUNT) == TOTAL - 1
                        && preview.getInteger(HologramStockNativeWire.DEMOLITION_CONTROLLER_COUNT) == 1
                        && preview.getInteger(HologramStockNativeWire.DEMOLITION_DESTINATION) == scenario.destination,
                    "Confirmation did not match the prepared demolition scope and recovery destination");
                audit = fixture.request(() -> {
                    ordered = nativeFixture.preparedMembers();
                    boolean sneaking = scenario == Scenario.SNEAKING_AE;
                    nativeFixture.sneaking(sneaking);
                    oracle = nativeFixture.oracle(ordered, scenario.removed, sneaking);
                    return nativeFixture.snapshot();
                });
            }
            case CONFIRM -> {
                if (!audit.isDone()) return false;
                before = audit.join();
                require(before.getBoolean("formed"), "Furnace was unformed before the real Confirm click");
                if (scenario == Scenario.RUNNING)
                    require(before.getBoolean("active"), "Native recipe was not running at confirmation");
                require(HologramRenderer.worldDrawCalls() == worldDrawStart, "Workbench projected into the world");
                HologramEbfDemolitionExecutionAudit.arm(scenario.holdAt, scenario == Scenario.COMPLETE);
                HologramEbfDemolitionExecutionAudit.watchSettlement(fixture.actorId());
                beginsBefore = wire.beginCount();
                confirmAt = System.nanoTime();
                click("control.1730");
            }
            case HOLD -> {
                begin = wire.beginAfter(beginsBefore);
                var reply = begin == null ? null : wire.latest(begin.request);
                require(reply == null || reply.phase() != Phase.REFUSED, "Native confirmation was refused: " + reply);
                if (begin == null || !wire.admitted(begin.request)
                    || mc.currentScreen != null
                    || scenario.holdAt >= 0 && !HologramEbfDemolitionExecutionAudit.held(scenario.holdAt)) return false;
                require(
                    begin.operation == HologramStockNativeWire.Operation.DEMOLISH.wireId()
                        && begin.destination == scenario.destination,
                    "Real confirmation started a different job");
                frameAtClose = worldFrames;
                if (scenario.holdAt < 0) {
                    step = Step.WAIT_RESULT;
                    return false;
                }
                audit = fixture.request(nativeFixture::snapshot);
            }
            case CUT_POINT -> {
                if (!audit.isDone() || worldFrames - frameAtClose < WORLD_FRAME_SAMPLE) return false;
                var checkpoint = audit.join();
                verifyNoRefund(checkpoint);
                verifyCells(checkpoint, scenario.holdAt, false);
                require(
                    HologramRenderer.worldDrawCalls() == worldDrawStart,
                    "Active demolition projected into the world");
                report.put("cutPointFormed", checkpoint.getBoolean("formed"));
                if (scenario == Scenario.COMPLETE && checkpoint.getBoolean("formed")) {
                    audit = fixture.request(nativeFixture::snapshot);
                    return false;
                }
                report.put("lastCutPoint", checkpoint.toString());
            }
            case APPLY_CONTROL -> {
                switch (scenario) {
                    case DISCONNECT -> {
                        require(
                            oracle.getTagList("items", 10)
                                .tagCount() > 0,
                            "Disconnect cut point has no native drops");
                        originalConnection = mc.getNetHandler();
                        originalClientWorld = mc.theWorld;
                        require(
                            originalConnection != null && originalClientWorld != null,
                            "Missing original connection");
                        report.put("removedBeforeDisconnect", scenario.holdAt);
                        disconnectRequested = true;
                        mc.theWorld.sendQuittingDisconnectingPacket();
                    }
                    case STOP, ZERO -> require(
                        HologramColdOpenTiming.stopPlacementByNativeMouse(),
                        "Real shift-right-click was not processed by native placement controls");
                    case PROTECTED, REPLACED -> {
                        staged = fixture.request(() -> {
                            nativeFixture.obstruct(ordered[scenario.holdAt], scenario == Scenario.REPLACED);
                            return null;
                        });
                    }
                    default -> {}
                }
            }
            case WAIT_RESULT -> {
                if (scenario == Scenario.DISCONNECT) {
                    if (!serverRejoined || mc.thePlayer == null || mc.theWorld == null || mc.getNetHandler() == null)
                        return false;
                    require(
                        serverActorLoggedOut && mc.getNetHandler() != originalConnection
                            && mc.theWorld != originalClientWorld
                            && fixture.actorId()
                                .equals(mc.thePlayer.getUniqueID()),
                        "The same actor did not log out and reconnect on a new native connection");
                    report.put("serverObservedLogout", true);
                    report.put("newConnectionSameActor", true);
                    audit = fixture.request(nativeFixture::snapshot);
                    break;
                }
                if (!staged.isDone()) return false;
                staged.join();
                if (scenario.holdAt >= 0 && resumedAt == 0 && scenario != Scenario.STOP && scenario != Scenario.ZERO) {
                    resumedAt = System.nanoTime();
                    if (scenario == Scenario.COMPLETE) HologramEbfDemolitionExecutionAudit.arm(TOTAL - 1);
                    else HologramEbfDemolitionExecutionAudit.resume();
                }
                if (scenario == Scenario.COMPLETE) {
                    if (!HologramEbfDemolitionExecutionAudit.held(TOTAL - 1)) return false;
                    if (lastBodyAudit == null) lastBodyAudit = fixture.request(nativeFixture::snapshot);
                    if (!lastBodyAudit.isDone()) return false;
                    var lastBody = lastBodyAudit.join();
                    verifyNoRefund(lastBody);
                    verifyCells(lastBody, TOTAL - 1, false);
                    report.put("beforeControllerRemoval", lastBody.toString());
                    HologramEbfDemolitionExecutionAudit.resume();
                }
                result = wire.latest(begin.request);
                if (result == null || result.phase() == Phase.ACCEPTED || result.phase() == Phase.ACTIVE) return false;
                require(
                    result.phase() == (scenario.removed == TOTAL ? Phase.COMPLETE : Phase.STOPPED)
                        && result.placed() == scenario.removed,
                    "Unexpected real demolition terminal reply: " + result);
                audit = fixture.request(nativeFixture::snapshot);
            }
            case SETTLED -> {
                if (!audit.isDone()) return false;
                terminal = audit.join();
                if (scenario == Scenario.DISCONNECT) {
                    verifyAfterReconnect(terminal);
                    reloginTick = terminal.getCompoundTag("resources")
                        .getLong("worldTick");
                    break;
                }
                if (!terminal.getCompoundTag("recovery")
                    .getBoolean("clear")) {
                    audit = fixture.request(nativeFixture::snapshot);
                    return false;
                }
                verifyWorldAndDelivery(terminal);
                if (scenario != Scenario.STOP && scenario != Scenario.ZERO) return nextCase();
            }
            case REPEAT_STOP -> {
                if (scenario == Scenario.DISCONNECT) {
                    audit = fixture.request(nativeFixture::snapshot);
                } else {
                    repeatEventStart = wire.eventCount();
                    require(
                        HologramNetwork.sendStockNativeControl(result.key(), HologramStockNativeWire.Command.STOP),
                        "Repeated exact STOP was not sent");
                    audit = null;
                }
            }
            case VERIFY_STABLE -> {
                if (scenario == Scenario.DISCONNECT) {
                    if (!audit.isDone()) return false;
                    var later = audit.join();
                    verifyAfterReconnect(later);
                    if (later.getCompoundTag("resources")
                        .getLong("worldTick") - reloginTick < 40) {
                        audit = fixture.request(nativeFixture::snapshot);
                        return false;
                    }
                    report.put("recoveryClearAfterReconnect", true);
                    report.put("noAdditionalWritesOrDelivery", true);
                    report.put("demolitionClickToConfirmableFrameNanos", confirmableFrameAt - demolitionClickedAt);
                    report.put("postLoginSample", later.toString());
                    report.put("discardedNativeDropsOracle", oracle.toString());
                    return true;
                }
                var events = wire.snapshot();
                if (events.subList(repeatEventStart, events.size())
                    .stream()
                    .noneMatch(
                        event -> "S2C".equals(event.get("direction")) && begin.request.toString()
                            .equals(event.get("request"))))
                    return false;
                if (audit == null) audit = fixture.request(nativeFixture::snapshot);
                if (!audit.isDone()) return false;
                verifyWorldAndDelivery(audit.join());
                return nextCase();
            }
        }
        step = Step.values()[step.ordinal() + 1];
        return false;
    }

    void publishProgress() throws Exception {
        Step current = step == Step.ARM ? Step.WAIT_FORMED : step;
        Object cutPointFormed = report.get("cutPointFormed");
        String marker = scenario + "/" + current + "/" + cutPointFormed;
        if (marker.equals(publishedProgress)) return;
        publishedProgress = marker;
        var state = new LinkedHashMap<String, Object>();
        state.put("scenario", scenario.name());
        state.put("step", current.name());
        state.put(
            "completed",
            completed.stream()
                .map(row -> row.get("case"))
                .collect(java.util.stream.Collectors.toList()));
        state.put("cutPointFormed", cutPointFormed);
        state.put("beginCount", wire.beginCount());
        if (begin != null) state.put("request", begin.request.toString());
        Files.write(
            output.resolve("gtmb-ebf-demolition-progress.json"),
            new com.google.gson.GsonBuilder().setPrettyPrinting()
                .create()
                .toJson(state)
                .getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private void stage() {
        report.remove("cutPointFormed");
        begin = null;
        HologramEbfDemolitionExecutionAudit.arm(-1);
        staged = fixture.request(() -> {
            nativeFixture.stage(
                scenario == Scenario.CREATIVE,
                scenario.destination,
                scenario.unavailable(),
                scenario.overflow(),
                scenario == Scenario.RUNNING);
            return null;
        });
    }

    private boolean nextCase() {
        var row = new LinkedHashMap<String, Object>();
        row.put("case", scenario.name());
        row.put(
            "phase",
            result.phase()
                .name());
        row.put("reason", result.reason());
        row.put("removed", result.placed());
        row.put("destination", scenario.destination);
        row.put("demolitionClickToConfirmableFrameNanos", confirmableFrameAt - demolitionClickedAt);
        row.put("testCutPointsEnabled", scenario.holdAt >= 0);
        row.put("terminalNanos", System.nanoTime() - confirmAt);
        row.put("elapsedAfterReleaseNanos", resumedAt == 0 ? 0 : System.nanoTime() - resumedAt);
        row.put("worldRenderFrames", worldFrames - frameAtClose);
        recordHarvestTiming(row);
        row.put("snapshot", terminal.toString());
        row.put("oracle", oracle.toString());
        completed.add(row);
        if (scenario.ordinal() == Scenario.DISCONNECT.ordinal() - 1) return true;
        scenario = Scenario.values()[scenario.ordinal() + 1];
        step = Step.STAGE;
        caseStarted = System.nanoTime();
        resumedAt = 0;
        demolitionClickedAt = 0;
        confirmableFrameAt = 0;
        openedDock = false;
        modelDrawn = false;
        previewDrawn = false;
        changedDestination = false;
        return false;
    }

    private void recordHarvestTiming(Map<String, Object> row) {
        var writes = terminal.getCompoundTag("trace")
            .getTagList("writes", 10);
        long first = 0, last = 0, firstTick = 0, lastTick = 0;
        for (int i = 0; i < writes.tagCount(); i++) {
            var write = writes.getCompoundTagAt(i);
            if (!"minecraft:air".equals(write.getString("block"))) continue;
            if (first == 0) {
                first = write.getLong("writeNanos");
                firstTick = write.getLong("worldTick");
            }
            last = write.getLong("writeNanos");
            lastTick = write.getLong("worldTick");
        }
        var settled = HologramEbfDemolitionExecutionAudit.settlement();
        require(settled != null && settled.nanos >= last, "Missing native terminal settlement timing");
        if (first > 0) {
            if (scenario.holdAt >= 0) {
                row.put("firstToLastWriteNanosIncludingTestHolds", last - first);
                row.put("firstToLastWriteWorldTicksIncludingTestHolds", lastTick - firstTick);
            } else {
                row.put("firstToLastWriteNanos", last - first);
                row.put("firstToLastWriteWorldTicks", lastTick - firstTick);
            }
            row.put("lastWriteToSettlementNanos", settled.nanos - last);
            row.put("lastWriteToSettlementWorldTicks", settled.worldTick - lastTick);
            boolean expectsDelivery = scenario != Scenario.CREATIVE && oracle.getTagList("items", 10)
                .tagCount() > 0;
            if (expectsDelivery) {
                var delivered = HologramEbfDemolitionExecutionAudit.delivery();
                require(
                    delivered != null && delivered.nanos >= last && delivered.worldTick >= lastTick,
                    "Missing native recovery delivery timing");
                row.put("lastWriteToDeliveryNanos", delivered.nanos - last);
                row.put("lastWriteToDeliveryWorldTicks", delivered.worldTick - lastTick);
            }
        }
    }

    private void verifyNoRefund(NBTTagCompound snapshot) {
        var old = before.getCompoundTag("resources");
        var cut = snapshot.getCompoundTag("resources");
        require(
            inventoryDelta(old, cut).isEmpty() && delta(old, cut, "looseItems").isEmpty(),
            "Demolition delivered items to inventory or ground before terminal settlement");
        require(
            delta(old.getCompoundTag("ae"), cut.getCompoundTag("ae"), "items").isEmpty(),
            "Demolition delivered to AE before terminal settlement");
        require(delta(before, snapshot, "backpack").isEmpty(), "Demolition delivered to Backpack before settlement");
    }

    private void verifyWorldAndDelivery(NBTTagCompound snapshot) {
        verifyCells(snapshot, scenario.removed, scenario == Scenario.REPLACED);
        require(snapshot.getBoolean("looseSentinelPresent"), "Captured an unrelated pre-existing item entity");
        require(HologramRenderer.worldDrawCalls() == worldDrawStart, "Terminal demolition projected into the world");
        var old = before.getCompoundTag("resources");
        var now = snapshot.getCompoundTag("resources");
        var expected = scenario == Scenario.CREATIVE ? Collections.emptyMap()
            : HologramFourMachineRuntimeProbe.readCounts(oracle.getTagList("items", 10));
        var main = inventoryDelta(old, now);
        var ae = delta(old.getCompoundTag("ae"), now.getCompoundTag("ae"), "items");
        var bag = delta(before, snapshot, "backpack");
        var ground = delta(old, now, "looseItems");
        var stores = Arrays.asList(main, ae, bag);
        for (int destination = 0; destination < stores.size(); destination++)
            if (destination != scenario.destination) require(
                stores.get(destination)
                    .isEmpty(),
                "Demolition paid into a nonselected destination " + destination);
        var accepted = stores.get(scenario.destination);
        if (scenario.overflow()) {
            require(!ground.isEmpty() && !accepted.isEmpty(), "Native destination did not accept a partial batch");
            ground.forEach((item, count) -> accepted.merge(item, count, Long::sum));
        } else require(ground.isEmpty(), "Unplanned loose drops escaped the selected destination");
        require(
            accepted.equals(expected),
            "Exact native NBT drops differed from the oracle: " + accepted + " / " + expected);
        if (scenario == Scenario.PROTECTED)
            require(snapshot.getInteger("deniedBreaks") == 1, "Forge BreakEvent was not vetoed exactly once");
    }

    private void verifyAfterReconnect(NBTTagCompound snapshot) {
        verifyNoRefund(snapshot);
        verifyCells(snapshot, scenario.removed, false);
        require(
            snapshot.getCompoundTag("recovery")
                .getBoolean("clear"),
            "Disconnect left native construction, journal or recovery active after login");
    }

    private static Map<NBTTagCompound, Long> delta(NBTTagCompound old, NBTTagCompound now, String key) {
        var result = HologramFourMachineRuntimeProbe.readCounts(now.getTagList(key, 10));
        HologramFourMachineRuntimeProbe.readCounts(old.getTagList(key, 10))
            .forEach((item, amount) -> result.merge(item, -amount, Long::sum));
        result.values()
            .removeIf(amount -> amount == 0);
        return result;
    }

    private static Map<NBTTagCompound, Long> inventoryDelta(NBTTagCompound old, NBTTagCompound now) {
        return HologramFourMachineRuntimeProbe.difference(
            HologramFourMachineRuntimeProbe.inventoryCounts(old),
            HologramFourMachineRuntimeProbe.inventoryCounts(now));
    }

    private void verifyCells(NBTTagCompound snapshot, int removed, boolean replaced) {
        var initial = HologramFourMachineRuntimeProbe.actualCells(before);
        var actual = HologramFourMachineRuntimeProbe.actualCells(snapshot);
        require(
            actual.keySet()
                .equals(initial.keySet()),
            "A watched native member is missing from the audit");
        boolean reopened = scenario == Scenario.DISCONNECT && serverRejoined;
        var removedPositions = new LinkedHashSet<String>();
        for (int i = 0; i < removed; i++) removedPositions.add(Arrays.toString(ordered[i]));
        String changed = replaced ? Arrays.toString(ordered[removed]) : "";
        for (var cell : actual.entrySet()) {
            var value = cell.getValue();
            var key = cell.getKey();
            if (removedPositions.contains(key)) {
                require(
                    "minecraft:air".equals(value.getString("block")) && value.getString("tileClass")
                        .isEmpty(),
                    "Committed member or tile was not removed at " + key);
            } else if (changed.equals(key)) {
                require("minecraft:cobblestone".equals(value.getString("block")), "Replacement member was removed");
            } else {
                var original = initial.get(key);
                for (String field : reopened
                    ? Arrays.asList("block", "metadata", "tileClass", "front", "nativeInventory")
                    : Arrays.asList("block", "metadata", "liveTileIdentity", "front", "nativeInventory"))
                    require(
                        java.util.Objects.equals(original.getTag(field), value.getTag(field)),
                        "An untouched furnace member or native inventory changed at " + key + " field " + field);
            }
        }
        var trace = snapshot.getCompoundTag("trace");
        require(trace.getBoolean("complete"), "Passive world writer evidence was incomplete");
        var writes = trace.getTagList("writes", 10);
        var removals = new ArrayList<String>();
        for (int i = 0; i < writes.tagCount(); i++) {
            var row = writes.getCompoundTagAt(i);
            if ("minecraft:air".equals(row.getString("block")))
                removals.add(Arrays.toString(row.getIntArray("position")));
        }
        if (reopened) require(writes.tagCount() == 0, "The original demolition wrote into the reopened world");
        else require(removals.equals(new ArrayList<>(removedPositions)), "Native removals diverged from preview order");
    }

    boolean disconnectRequested() {
        return disconnectRequested;
    }

    boolean serverActorLoggedOut() {
        return serverActorLoggedOut;
    }

    void rejoined() {
        HologramEbfDemolitionExecutionAudit.resume();
        serverRejoined = true;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void actorLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (disconnectRequested && !serverRejoined
            && fixture.actorId()
                .equals(event.player.getUniqueID()))
            serverActorLoggedOut = true;
    }

    private boolean present(String key) {
        return screen.ui.shell.targetBounds(key) != null;
    }

    private void click(String key) throws Exception {
        var event = new LinkedHashMap<String, Object>();
        HologramMuiProbeInput.nativeTarget(screen, key, event);
        require(Boolean.TRUE.equals(event.get("widgetEnabled")), "Disabled execution control " + key);
    }

    void guiPost(GuiScreen gui) throws Exception {
        if (screen == null || gui != screen || screen.ui.tutorial.active()) return;
        if (demolitionClickedAt == 0) {
            if (modelDrawn) return;
            var displayed = HologramRenderer.previewDisplayState();
            if (displayed == null || displayed.identity != screen.ui.session.state().identity) return;
            var rendered = HologramRenderer.editor()
                .lessonInspection(displayed);
            modelDrawn = rendered.getBoolean("snapshotPresented")
                && rendered.getInteger("presentedVisibleCellCount") > 0;
            return;
        }
        var modal = screen.smokeDemolitionPreview();
        if (demolitionClickedAt != 0 && confirmableFrameAt == 0
            && modal.getBoolean("ready")
            && modal.getBoolean("canConfirm")
            && present("control.1730")) confirmableFrameAt = System.nanoTime();
        if (previewDrawn || !modal.getBoolean("ready") || modal.getInteger("destination") != scenario.destination)
            return;
        require(
            modal.getInteger(HologramStockNativeWire.DEMOLITION_BODY_COUNT) == TOTAL - 1
                && modal.getInteger(HologramStockNativeWire.DEMOLITION_CONTROLLER_COUNT) == 1
                && HologramRenderer.previewDisplayState() == null
                && HologramRenderer.editorMaterialPresentation() == null,
            "Demolition confirmation did not draw the exact counts with a blank viewport");
        var mc = Minecraft.getMinecraft();
        String file = "ebf-execution-" + scenario.name()
            .toLowerCase(java.util.Locale.ROOT) + ".png";
        Files.createDirectories(output.resolve("screenshots"));
        ScreenShotHelper.saveScreenshot(output.toFile(), file, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        require(
            Files.isRegularFile(
                output.resolve("screenshots")
                    .resolve(file)),
            "Execution preview screenshot missing");
        previewDrawn = true;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void worldPost(RenderWorldLastEvent event) {
        worldFrames++;
    }

    @Override
    public void close() {
        HologramEbfDemolitionExecutionAudit.resume();
        HologramEbfDemolitionExecutionAudit.watchSettlement(null);
        if (scenario == Scenario.DISCONNECT) FMLCommonHandler.instance()
            .bus()
            .unregister(this);
        MinecraftForge.EVENT_BUS.unregister(this);
        HologramClient.worldPreview = originalWorldPreview;
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }
}
