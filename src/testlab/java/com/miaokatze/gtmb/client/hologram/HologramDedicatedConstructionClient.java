// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiDisconnected;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraftforge.common.util.ForgeDirection;

import org.lwjgl.input.Keyboard;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe;
import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.register.ProjectorRegistry;

import cpw.mods.fml.client.FMLClientHandler;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import gregtech.api.metatileentity.BaseMetaTileEntity;

/** Uses the production projector controls and observes their actual dedicated play connection. */
public final class HologramDedicatedConstructionClient {

    private final Minecraft mc = Minecraft.getMinecraft();
    private final String run = System.getProperty("miaotest.host.runId");
    private final HologramFourMachineScreenVisit visit = new HologramFourMachineScreenVisit();
    private HologramFourMachineWireAudit wire;
    private HologramScreen screen;
    private Path output;
    private int arm, phase, begins;
    private boolean connected, terminal;
    private int waitTicks;
    private long openedAt, clickedAt;
    private HologramFourMachineWireAudit.Begin begin;
    private String lastStatus;
    private String guiBlocker;
    private HologramStockNativeWire.Confirmation preparation;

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
                        && arm == 2,
                    "Exact server result or restoration missing " + result);
                finish(null);
                return;
            }
            if (mc.theWorld == null || mc.thePlayer == null || mc.getNetHandler() == null || arm == 2) return;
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
            else if (phase == 3) waitTerminal();
            else awaitWirePreparation();
        } catch (Exception | LinkageError failure) {
            finish(failure);
        }
    }

    private void open() throws Exception {
        Path file = output.resolve("server-" + arm + ".json");
        if (!Files.isRegularFile(file)) return;
        var ready = HologramDedicatedConstructionProbe.read(file);
        require(
            run.equals(
                ready.get("runId")
                    .getAsString())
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
            || HologramClientStockNative.canonicalTool(
                tool.getTagCompound()
                    .getString("gtitHologramToolId"))
                == null) {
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
            if (System.nanoTime() - openedAt > 15_000_000_000L) {
                var state = screen.ui.session.state().data;
                guiBlocker = "Native dedicated BUILD unavailable: " + state.getString("status")
                    + " blocker="
                    + blocker
                    + " ready="
                    + state.getBoolean("nativeTargetReady")
                    + " cells="
                    + screen.ui.session.state().cells.size()
                    + " native="
                    + screen.nativeControllerState()
                        .metadata();
                status(guiBlocker);
                preparation = packet(nextKey());
                mc.displayGuiScreen(null);
                require(HologramNetwork.sendStockNativePrepare(preparation), "Native TCP PREPARE was not sent");
                phase = 4;
            }
            return;
        }
        if (!present("control.1720")) {
            if (present("launcher.3")) click("launcher.3");
            return;
        }
        click("control.1720");
        status("BUILD selected");
        phase = 2;
    }

    private void submit() throws Exception {
        if (mc.currentScreen != screen) return;
        if (!screen.ui.review.materialDialogOpen()) {
            if (present("control.50")) click("control.50");
            else if (present("launcher.8")) click("launcher.8");
            return;
        }
        if (!present("materials.control.55") || !screen.ui.review.materialControlEnabled(55)) {
            status("awaiting material confirmation");
            return;
        }
        begins = wire.beginCount();
        clickedAt = System.nanoTime();
        click("materials.control.55");
        phase = 3;
    }

    private void waitTerminal() throws Exception {
        if (begin == null) begin = wire.beginAfter(begins);
        if (begin == null) return;
        require((begin.sources & 7) == (arm == 0 ? 1 : 2), "Native request sources differ from exclusive test stock");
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
        result.addProperty("entry", guiBlocker == null ? "material-control" : "native-packets");
        if (guiBlocker != null) result.addProperty("guiBlocker", guiBlocker);
        result.addProperty("confirmToTerminalNanos", System.nanoTime() - clickedAt);
        result.addProperty("confirmToSendNanos", begin.time - clickedAt);
        var events = new Gson().toJsonTree(wire.snapshot())
            .getAsJsonArray();
        result.add("events", events);
        HologramDedicatedConstructionProbe.write(output.resolve("client-" + arm + ".json"), result);
        mc.displayGuiScreen(null);
        arm++;
        phase = 0;
        begin = null;
        preparation = null;
        guiBlocker = null;
    }

    private static HologramStockNativeWire.Key nextKey() {
        return new HologramStockNativeWire.Key(UUID.randomUUID(), HologramNetwork.nextConstructionIntentSequence());
    }

    private HologramStockNativeWire.Confirmation packet(HologramStockNativeWire.Key key) {
        var site = screen.stockNativeSite();
        require(site != null, "Native controller or held item changed");
        var controller = site.controller();
        int side = ForgeDirection.NORTH.ordinal();
        var tool = HologramClientStockNative.canonicalTool(
            mc.thePlayer.getHeldItem()
                .getTagCompound()
                .getString("gtitHologramToolId"));
        require(tool != null, "Exact native projector identity required");
        var target = new HologramStockNativeWire.Projection(
            site.controllerId(),
            HologramStockNativeWire.Operation.BUILD,
            Collections.emptyMap(),
            Collections.emptyList(),
            0,
            screen.nativeControllerState()
                .targetRevision());
        return HologramStockNativeWire.Confirmation.projection(
            key,
            mc.thePlayer.dimension,
            tool,
            controller.xCoord,
            controller.yCoord,
            controller.zCoord,
            side,
            mc.thePlayer.inventory.currentItem,
            site.facing(),
            1,
            false,
            false,
            arm == 0 ? 1 : 2,
            target);
    }

    private void awaitWirePreparation() {
        var reply = wire.latest(
            preparation.key()
                .request());
        if (reply == null) return;
        require(reply.phase() == HologramStockNativeWire.Phase.CAPABLE, "Native TCP PREPARE " + reply);
        var request = HologramStockNativeWire.Confirmation.projection(
            nextKey(),
            preparation.dimension(),
            preparation.tool(),
            preparation.x(),
            preparation.y(),
            preparation.z(),
            preparation.side(),
            preparation.slot(),
            preparation.facing(),
            preparation.main(),
            preparation.mainExplicit(),
            preparation.noHatches(),
            preparation.sources(),
            preparation.projection());
        begins = wire.beginCount();
        clickedAt = System.nanoTime();
        require(HologramNetwork.sendStockNativeConfirmation(request), "Native TCP BEGIN was not sent");
        phase = 3;
    }

    private boolean present(String key) {
        return screen.ui.shell.targetBounds(key) != null;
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
            if (guiBlocker != null) result.addProperty("guiBlocker", guiBlocker);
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
