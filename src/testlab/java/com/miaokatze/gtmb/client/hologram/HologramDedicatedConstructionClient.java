// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.SCENARIO;
import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.SOURCE_CASES;
import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.STOCK_AFTER_CENTER;
import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;
import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.sourceMask;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiDisconnected;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.item.Item;
import net.minecraft.util.Vec3;
import net.minecraftforge.common.util.ForgeDirection;

import org.lwjgl.input.Keyboard;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.register.ProjectorRegistry;

import cpw.mods.fml.client.FMLClientHandler;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import gregtech.api.GregTechAPI;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEHatch;

/** Uses the production projector controls and observes their actual dedicated play connection. */
public final class HologramDedicatedConstructionClient {

    private static final String[] SOURCE_SETTINGS = { "materialMain", "materialContainers", "materialMe" };
    private static final String[] SOURCE_CONTROLS = { "control.84", "control.85", "control.86" };

    private final Minecraft mc = Minecraft.getMinecraft();
    private final String run = System.getProperty("miaotest.host.runId");
    private final HologramFourMachineScreenVisit visit = new HologramFourMachineScreenVisit();
    private HologramFourMachineWireAudit wire;
    private HologramScreen screen;
    private Path output;
    private int arm, phase, sourcePhase, begins;
    private boolean connected, terminal;
    private boolean centerComplete;
    private long centerConnectedAt;
    private int waitTicks;
    private long openedAt, clickedAt;
    private long materialRequestedAt;
    private long materialDrawsBefore, materialFirstDrawAt;
    private long preparesBeforeMaterial;
    private boolean confirmReadyOnFirstDraw;
    private String firstMaterialBlocker;
    private long centerOpenedAt, centerFirstFrame;
    private boolean pendingSeen, wrongTemplateSeen, centerObservationWritten;
    private boolean centerRealRightClick;
    private boolean outerChunksRequested;
    private int[] paintOffset;
    private int paintValue;
    private java.lang.reflect.Field nativeMesh;
    private HologramFourMachineWireAudit.Begin begin;
    private String lastStatus;

    public static void install() {
        if (Boolean.getBoolean(HologramDedicatedConstructionProbe.PROFILE)) FMLCommonHandler.instance()
            .bus()
            .register(new HologramDedicatedConstructionClient());
    }

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent event) {
        if (terminal || event.phase != TickEvent.Phase.END) return;
        try {
            if (output == null) output = HologramDedicatedConstructionProbe.directory();
            if (Files.exists(output.resolve("stop.json"))) throw new IllegalStateException("Owned host requested stop");
            if (!connected) {
                if (mc.currentScreen == null || !(mc.currentScreen instanceof GuiMainMenu || mc.currentScreen.getClass()
                    .getName()
                    .equals("lumien.custommainmenu.gui.GuiCustom"))) return;
                require(mc.theWorld == null && !mc.isIntegratedServerRunning(), "Existing client world");
                var port = Integer.getInteger("miaotest.host.port");
                require(port != null && port > 1024 && port <= 65535, "Owned local TCP port required");
                require(
                    run.equals(
                        HologramDedicatedConstructionProbe.read(output.resolve("owner.json"))
                            .get("runId")
                            .getAsString()),
                    "Client evidence owner mismatch");
                var forge = FMLClientHandler.instance();
                forge.setupServerList();
                forge.connectToServer(mc.currentScreen, new ServerData("Owned GTMB placement", "127.0.0.1:" + port));
                connected = true;
                return;
            }
            require(
                !(mc.currentScreen instanceof GuiDisconnected),
                "Native connection disconnected " + mc.currentScreen);
            var serverResult = output.resolve("server-result.json");
            if (Files.isRegularFile(serverResult)) {
                var result = HologramDedicatedConstructionProbe.read(serverResult);
                require(
                    run.equals(
                        result.get("runId")
                            .getAsString())
                        && result.get("passed")
                            .getAsBoolean()
                        && result.get("restored")
                            .getAsBoolean()
                        && (!(SCENARIO.equals("stock") || STOCK_AFTER_CENTER) || arm == SOURCE_CASES),
                    "Exact server result or restoration missing " + result);
                finish(null);
                return;
            }
            if (mc.theWorld == null || mc.thePlayer == null || mc.getNetHandler() == null || arm == SOURCE_CASES)
                return;
            if (!SCENARIO.equals("stock") && !centerComplete) {
                if (!SCENARIO.equals("center-seed")) observeCenter();
                if (STOCK_AFTER_CENTER && centerObservationWritten
                    && Files.isRegularFile(output.resolve("server-center-complete.json"))) {
                    mc.displayGuiScreen(null);
                    screen = null;
                    wire.close();
                    wire = null;
                    centerComplete = true;
                }
                return;
            }
            if (++waitTicks % 3 != 0) return;
            if (wire == null) wire = new HologramFourMachineWireAudit(mc, false);
            if (phase != 0 && mc.currentScreen == screen && screen.ui.tutorial.active()) {
                status("structure tutorial");
                if (visit.takeTutorialExit(screen, true))
                    HologramMuiProbeInput.key(screen, (char) 0, Keyboard.KEY_ESCAPE);
                return;
            }
            if (phase == 0) open();
            else if (phase == 1) review();
            else if (phase == 2) submit();
            else waitTerminal();
        } catch (Exception | LinkageError failure) {
            finish(failure);
        }
    }

    private void observeCenter() throws Exception {
        if (centerObservationWritten) return;
        if (centerConnectedAt == 0) {
            var online = new JsonObject();
            online.addProperty("runId", run);
            online.addProperty(
                "actor",
                mc.thePlayer.getUniqueID()
                    .toString());
            HologramDedicatedConstructionProbe.write(output.resolve("center-player-online.json"), online);
            centerConnectedAt = System.nanoTime();
        }
        if (screen == null) {
            require(
                System.nanoTime() - centerConnectedAt < 60_000_000_000L,
                "The client did not receive the owned center and selected tool: " + lastStatus);
            var open = output.resolve("center-open.json");
            if (!Files.isRegularFile(open)) return;
            var input = HologramDedicatedConstructionProbe.read(open);
            require(
                run.equals(
                    input.get("runId")
                        .getAsString()),
                "Center input belongs to another test run");
            var p = HologramDedicatedConstructionProbe.coordinates(input.getAsJsonArray("anchor"));
            var tile = mc.theWorld.getTileEntity(p[0], p[1], p[2]);
            var tool = mc.thePlayer.getHeldItem();
            if (!(tile instanceof BaseMetaTileEntity machine) || machine.getMetaTileEntity() == null
                || machine.getMetaTileID() != input.get("controllerId")
                    .getAsInt()) {
                status(
                    "awaiting saved center tile at actor chunk "
                        + (net.minecraft.util.MathHelper.floor_double(mc.thePlayer.posX) >> 4)
                        + "/"
                        + (net.minecraft.util.MathHelper.floor_double(mc.thePlayer.posZ) >> 4));
                return;
            }
            if (mc.thePlayer.inventory.currentItem != input.get("slot")
                .getAsInt() || tool == null
                || tool.getItem() != ProjectorRegistry.projector
                || !tool.hasTagCompound()
                || !input.get("tool")
                    .getAsString()
                    .equals(
                        tool.getTagCompound()
                            .getString("gtitHologramToolId"))) {
                status(
                    "awaiting identified projector in the saved center fixture, selected slot "
                        + mc.thePlayer.inventory.currentItem);
                return;
            }
            paintOffset = HologramDedicatedConstructionProbe
                .coordinates(input.getAsJsonArray("measurementPaintOffset"));
            paintValue = input.get("measurementPaintAfter")
                .getAsInt();
            nativeMesh = HologramRenderer.editor()
                .getClass()
                .getDeclaredField("nativeMesh");
            nativeMesh.setAccessible(true);
            wire = new HologramFourMachineWireAudit(mc, false);
            var previous = mc.currentScreen;
            var face = machine.getFrontFacing();
            centerOpenedAt = System.currentTimeMillis();
            openedAt = System.nanoTime();
            mc.playerController.onPlayerRightClick(
                mc.thePlayer,
                mc.theWorld,
                tool,
                p[0],
                p[1],
                p[2],
                face.ordinal(),
                Vec3.createVectorHelper(
                    p[0] + .5 + face.offsetX * .5,
                    p[1] + .5 + face.offsetY * .5,
                    p[2] + .5 + face.offsetZ * .5));
            if (mc.currentScreen instanceof HologramScreen opened && opened.localControllerStandard()) {
                screen = opened;
                centerRealRightClick = true;
                visit.open(screen, () -> {});
            } else {
                screen = HologramScreen.localController(tile, 0, face.ordinal());
                visit.open(screen, () -> screen.openFrom(previous));
            }
            return;
        }
        require(mc.currentScreen == screen, "Center test left the original screen");
        if (screen.ui.tutorial.active()) {
            if (visit.takeTutorialExit(screen, true)) HologramMuiProbeInput.key(screen, (char) 0, Keyboard.KEY_ESCAPE);
            return;
        }
        var state = screen.ui.session.state();
        var data = state.data;
        if (data.getBoolean("siteReviewPending")) {
            pendingSeen = true;
            require(state.cells.isEmpty() && !data.getBoolean("nativeTargetReady"), "Unproved site published a target");
        }
        int sectors = data.getCompoundTag("channels")
            .getInteger("ore_center_sectors");
        int main = data.getInteger("main");
        int cells = state.cells.size();
        wrongTemplateSeen |= cells > 0 && sectors <= 1;
        boolean reference = SCENARIO.equals("center-baseline");
        require(
            System.nanoTime() - openedAt < 60_000_000_000L,
            "Saved center never reached the required screen state: " + sectors
                + "/"
                + main
                + " cells="
                + cells
                + " "
                + data);
        if (!outerChunksRequested && (reference ? wrongTemplateSeen : pendingSeen)) {
            var openWitness = new JsonObject();
            openWitness.addProperty("runId", run);
            openWitness.addProperty("epochMillis", System.currentTimeMillis());
            HologramDedicatedConstructionProbe
                .write(output.resolve("center-open-before-outer-chunks.json"), openWitness);
            outerChunksRequested = true;
        }
        var ready = output.resolve("center-proof-ready.json");
        if (!Files.isRegularFile(ready)) return;
        long proofAt = HologramDedicatedConstructionProbe.read(ready)
            .get("epochMillis")
            .getAsLong();
        boolean correct = sectors == 6 && main == 6
            && cells == 160544
            && data.getBoolean("siteKnown")
            && data.getBoolean("siteFormationProvider")
            && data.getBoolean("nativeTargetReady");
        if (!correct && (!reference || !wrongTemplateSeen || System.currentTimeMillis() - proofAt < 2000)) {
            return;
        }
        int ports = 0;
        boolean paint = false;
        if (correct) {
            var displayed = HologramRenderer.previewDisplayState();
            if (displayed == null || displayed.cells.size() != cells
                || displayed.identity != state.controllerView(0).identity
                    && displayed.identity != state.controllerView(1).identity)
                return;
            var editor = HologramRenderer.editor();
            if (centerFirstFrame == 0 && editor.lessonInspection(displayed)
                .getBoolean("snapshotPresented")) centerFirstFrame = System.nanoTime();
            var mesh = (HologramNativeMesh) nativeMesh.get(editor);
            if (mesh == null || centerFirstFrame == 0
                || !mesh.complete()
                || mesh.compiledCells() != cells
                || !mesh.failures()
                    .isEmpty()
                || !editor.previewMeshReady(displayed)) return;
            for (var cell : state.cells) {
                var item = cell.targetStack;
                if (cell.anchor || item == null || item.getItem() != Item.getItemFromBlock(GregTechAPI.sBlockMachines))
                    continue;
                int id = item.getItemDamage();
                if (id < 0 || id >= GregTechAPI.METATILEENTITIES.length
                    || !(GregTechAPI.METATILEENTITIES[id] instanceof MTEHatch)) continue;
                require(cell.targetFacing >= 0 && cell.targetFacing < 6, "Native site has an unresolved hatch facing");
                ports++;
                if (cell.dx == paintOffset[0] && cell.dy == paintOffset[1] && cell.dz == paintOffset[2]) {
                    var display = cell.display(false);
                    paint = display.getInteger("color") == paintValue;
                }
            }
            require(
                ports == 7 && paint,
                "Unexpected actual hatch count or selected painted NBT: " + ports + "/" + paint);
        }
        require(
            centerOpenedAt < proofAt,
            "Controller proof preceded the first open; this is a ready reload, not the gate");
        if (!reference)
            require(pendingSeen && !wrongTemplateSeen, "Pending old save showed a template or skipped pending");
        var result = new JsonObject();
        result.addProperty("runId", run);
        result.addProperty("openedEpochMillis", centerOpenedAt);
        result.addProperty("proofEpochMillis", proofAt);
        result.addProperty("naturalPendingSeen", pendingSeen);
        result.addProperty("wrongTemplateSeen", wrongTemplateSeen);
        result.addProperty("correctSameScreen", correct);
        result.addProperty("realRightClick", centerRealRightClick);
        result.addProperty("sectors", sectors);
        result.addProperty("main", main);
        result.addProperty("cells", cells);
        result.addProperty("hatches", ports);
        result.addProperty("paintedNativeHatch", paint);
        if (correct) {
            result.addProperty("naturalFirstFrameNanos", centerFirstFrame - openedAt);
            result.addProperty("naturalCompleteFrameNanos", System.nanoTime() - openedAt);
        }
        var events = wire.snapshot();
        long reads = events.stream()
            .filter(
                row -> Integer.valueOf(HologramStockNativeWire.Command.PREPARE.ordinal())
                    .equals(row.get("nativeCommand"))
                    && String.valueOf(row.get("payload"))
                        .contains("readSiteSettings:1b"))
            .count();
        if (!reference) require(reads == 2, "Expected initial and single ready-edge PREPARE, got " + reads);
        result.addProperty("siteReadRequests", reads);
        result.add("wire", new Gson().toJsonTree(events));
        HologramDedicatedConstructionProbe.write(output.resolve("center-client-observation.json"), result);
        centerObservationWritten = true;
    }

    private void open() throws Exception {
        Path file = output.resolve("server-" + arm + ".json");
        if (!Files.isRegularFile(file)) return;
        var ready = HologramDedicatedConstructionProbe.read(file);
        require(
            run.equals(
                ready.get("runId")
                    .getAsString())
                && ready.get("sources")
                    .getAsInt() == sourceMask(arm)
                && mc.thePlayer.getUniqueID()
                    .toString()
                    .equals(
                        ready.get("actor")
                            .getAsString()),
            "Fixture actor mismatch");
        var p = ready.getAsJsonArray("anchor");
        var tile = mc.theWorld.getTileEntity(
            p.get(0)
                .getAsInt(),
            p.get(1)
                .getAsInt(),
            p.get(2)
                .getAsInt());
        var tool = mc.thePlayer.getHeldItem();
        if (!(tile instanceof BaseMetaTileEntity machine) || machine.getMetaTileID() != 1000
            || machine.getMetaTileEntity() == null) {
            status("awaiting controller tile");
            return;
        }
        if (tool == null || tool.getItem() != ProjectorRegistry.projector
            || !tool.hasTagCompound()
            || !ready.get("tool")
                .getAsString()
                .equals(
                    tool.getTagCompound()
                        .getString("gtitHologramToolId"))) {
            status("awaiting identified tool");
            return;
        }
        require(
            mc.thePlayer.inventory.currentItem == ready.get("slot")
                .getAsInt(),
            "Fixture tool slot differs");
        screen = HologramScreen.localController(tile, 0, ForgeDirection.NORTH.ordinal());
        var previous = mc.currentScreen;
        visit.open(screen, () -> screen.openFrom(previous));
        openedAt = System.nanoTime();
        status("structure screen opened");
        phase = 1;
    }

    private void review() throws Exception {
        if (mc.currentScreen != screen) return;
        var blocker = screen.nativeActionBlocker(HologramStockNativeWire.Operation.BUILD);
        if (!blocker.isEmpty()) {
            status("awaiting BUILD: " + blocker);
            if (System.nanoTime() - openedAt > 40_000_000_000L) {
                var state = screen.ui.session.state().data;
                throw new IllegalStateException(
                    "Native dedicated BUILD unavailable: " + state.getString("status")
                        + " blocker="
                        + blocker
                        + " ready="
                        + state.getBoolean("nativeTargetReady")
                        + " cells="
                        + screen.ui.session.state().cells.size()
                        + " native="
                        + screen.nativeControllerState()
                            .metadata());
            }
            return;
        }
        if (!selectExclusiveSource()) return;
        if (!present("control.1720")) {
            if (present("launcher.3")) click("launcher.3");
            return;
        }
        click("control.1720");
        status("BUILD selected");
        phase = 2;
    }

    private boolean selectExclusiveSource() throws Exception {
        if (sourcePhase == 0) {
            if (!present("control.78")) {
                if (present("launcher.4")) click("launcher.4");
                return false;
            }
            click("control.78");
            sourcePhase++;
            return false;
        }
        if (sourcePhase == 1) {
            if (!present(SOURCE_CONTROLS[arm])) return false;
            var config = screen.ui.config;
            if (!config.sourceEnabled(SOURCE_SETTINGS[arm])) {
                click(SOURCE_CONTROLS[arm]);
                return false;
            }
            for (int other = 0; other < SOURCE_SETTINGS.length; other++) {
                if (other == arm || !config.sourceEnabled(SOURCE_SETTINGS[other])) continue;
                click(SOURCE_CONTROLS[other]);
                return false;
            }
            click("config.sources.close");
            sourcePhase++;
            return false;
        }
        return !screen.ui.shell.hasModalPanel();
    }

    private void submit() throws Exception {
        if (mc.currentScreen != screen) return;
        if (!screen.ui.review.materialDialogOpen()) {
            if (present("control.50")) {
                materialDrawsBefore = screen.ui.review.materialDialogProbeState()
                    .getLong("drawnFrames");
                preparesBeforeMaterial = prepareCommands();
                materialRequestedAt = System.nanoTime();
                click("control.50");
            } else if (present("launcher.8")) click("launcher.8");
            return;
        }
        if (materialFirstDrawAt == 0 || !present("materials.control.55")
            || !screen.ui.review.materialControlEnabled(55)) {
            status(
                "awaiting material confirmation: " + screen.ui.review.materialDialogProbeState()
                    .getString("submitBlocker"));
            require(
                materialRequestedAt == 0 || System.nanoTime() - materialRequestedAt < 30_000_000_000L,
                "Native material confirmation never enabled: " + lastStatus);
            return;
        }
        begins = wire.beginCount();
        clickedAt = System.nanoTime();
        click("materials.control.55");
        phase = 3;
    }

    @SubscribeEvent
    public void render(TickEvent.RenderTickEvent event) {
        if (terminal || event.phase != TickEvent.Phase.END
            || materialRequestedAt == 0
            || materialFirstDrawAt != 0
            || screen == null
            || mc.currentScreen != screen) return;
        var pane = screen.ui.review.materialDialogProbeState();
        if (!pane.getBoolean("open") || pane.getLong("drawnFrames") <= materialDrawsBefore) return;
        materialFirstDrawAt = System.nanoTime();
        confirmReadyOnFirstDraw = pane.getBoolean("submitAvailable");
        firstMaterialBlocker = pane.getString("submitBlocker");
    }

    private void waitTerminal() throws Exception {
        if (begin == null) begin = wire.beginAfter(begins);
        if (begin == null) return;
        require((begin.sources & 7) == sourceMask(arm), "Native request sources differ from exclusive test stock");
        var reply = wire.latest(begin.request);
        if (reply == null || reply.phase() == HologramStockNativeWire.Phase.ACTIVE
            || reply.phase() == HologramStockNativeWire.Phase.ACCEPTED) return;
        require(reply.phase() == HologramStockNativeWire.Phase.COMPLETE, "Native terminal " + reply);
        var result = new JsonObject();
        result.addProperty("runId", run);
        result.addProperty("request", begin.request.toString());
        result.addProperty("begins", wire.beginCount() - begins);
        result.addProperty("sources", begin.sources & 7);
        result.addProperty("placed", reply.placed());
        result.addProperty("entry", "material-control");
        result.addProperty("confirmReadyOnFirstDraw", confirmReadyOnFirstDraw);
        result.addProperty("firstMaterialDrawNanos", materialFirstDrawAt - materialRequestedAt);
        result.addProperty("firstMaterialBlocker", firstMaterialBlocker);
        result.addProperty("materialOpenToConfirmNanos", clickedAt - materialRequestedAt);
        result.addProperty("additionalMaterialPrepares", prepareCommands() - preparesBeforeMaterial);
        result.addProperty("confirmToTerminalNanos", System.nanoTime() - clickedAt);
        result.addProperty("confirmToSendNanos", begin.time - clickedAt);
        var events = new Gson().toJsonTree(wire.snapshot())
            .getAsJsonArray();
        result.add("events", events);
        HologramDedicatedConstructionProbe.write(output.resolve("client-" + arm + ".json"), result);
        mc.displayGuiScreen(null);
        arm++;
        phase = 0;
        sourcePhase = 0;
        materialRequestedAt = 0;
        materialFirstDrawAt = 0;
        begin = null;
    }

    private boolean present(String key) {
        return screen.ui.shell.targetBounds(key) != null;
    }

    private long prepareCommands() {
        int wanted = HologramStockNativeWire.Command.PREPARE.ordinal();
        return wire.snapshot()
            .stream()
            .filter(
                row -> Integer.valueOf(wanted)
                    .equals(row.get("nativeCommand")))
            .count();
    }

    private void status(String current) {
        if (current.equals(lastStatus)) return;
        lastStatus = current;
        com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.info("Owned GTMB TCP arm {} {}", arm, current);
    }

    private void click(String key) throws Exception {
        HologramMuiProbeInput.nativeTarget(screen, key, new LinkedHashMap<>());
    }

    private void finish(Throwable failure) {
        terminal = true;
        try {
            if (wire != null) wire.close();
            var result = new JsonObject();
            result.addProperty("runId", run);
            result.addProperty("passed", failure == null);
            result.addProperty("verifiedSamples", arm);
            result.add("artifact", HologramDedicatedConstructionProbe.artifact());
            if (failure != null) result.addProperty("error", failure.toString());
            if (failure != null && wire != null) result.add("events", new Gson().toJsonTree(wire.snapshot()));
            HologramDedicatedConstructionProbe.write(output.resolve("client-result.json"), result);
        } catch (Exception problem) {
            if (failure != null) failure.addSuppressed(problem);
            else failure = problem;
        }
        if (failure != null) com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.error("Owned GTMB TCP client failed", failure);
        if (mc.theWorld != null) {
            mc.theWorld.sendQuittingDisconnectingPacket();
            mc.loadWorld(null);
        }
        mc.shutdown();
    }
}
