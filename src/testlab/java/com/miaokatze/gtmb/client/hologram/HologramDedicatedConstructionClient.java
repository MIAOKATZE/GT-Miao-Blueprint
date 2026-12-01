// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiDisconnected;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.IChatComponent;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.ForgeDirection;

import org.lwjgl.input.Keyboard;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe;
import com.miaokatze.gtmb.hologram.HologramDedicatedPreviewSpec;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.register.ProjectorRegistry;
import com.miaokatze.miaokatzecore.api.recipe.RecipeRegistration;

import cpw.mods.fml.client.FMLClientHandler;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import gregtech.api.metatileentity.BaseMetaTileEntity;

/** Uses the production projector controls and observes their actual dedicated play connection. */
public final class HologramDedicatedConstructionClient {

    private static final String[] SOURCE_KEYS = { "materialMain", "materialContainers", "materialMe" };
    private final Minecraft mc = Minecraft.getMinecraft();
    private final String run = System.getProperty("miaotest.host.runId");
    private final HologramFourMachineScreenVisit visit = new HologramFourMachineScreenVisit();
    private HologramFourMachineWireAudit wire;
    private HologramColdOpenTiming coldOpen;
    private HologramScreen screen;
    private Path output;
    private int arm, phase, sourcePhase, begins, expectedSources;
    private boolean connected, terminal, expectCancellation;
    private ChatComponentTranslation cancellationChat, settlementChat;
    private int waitTicks;
    private long openedAt, clickedAt;
    private HologramFourMachineWireAudit.Begin begin;
    private String lastStatus;

    public static void install() {
        if (!Boolean.getBoolean(HologramDedicatedConstructionProbe.PROFILE)) return;
        var fixture = new HologramDedicatedConstructionClient();
        FMLCommonHandler.instance()
            .bus()
            .register(fixture);
        if (HologramDedicatedConstructionProbe.sampleCount() > HologramDedicatedConstructionProbe.SAMPLE_COUNT)
            MinecraftForge.EVENT_BUS.register(fixture);
    }

    @SubscribeEvent
    public void chat(ClientChatReceivedEvent event) {
        if (!expectCancellation || !(event.message instanceof ChatComponentTranslation translation)) return;
        if (translation.getKey()
            .equals("gtmb.hologram.result.prepaid")) {
            settlementChat = translation;
            return;
        }
        if (translation.getKey()
            .equals("gtmb.hologram.result.detail")
            && translation.getFormatArgs()[0] instanceof ChatComponentTranslation summary) translation = summary;
        if (translation.getKey()
            .equals("gtmb.hologram.result.summary")) cancellationChat = translation;
    }

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent event) {
        if (terminal || event.phase != TickEvent.Phase.END) return;
        try {
            if (output == null) output = HologramDedicatedConstructionProbe.directory();
            if (Files.exists(output.resolve("stop.json"))) throw new IllegalStateException("Owned host requested stop");
            if (!connected) {
                if (Boolean.getBoolean(HologramDedicatedPreviewSpec.ENABLED) && !RecipeRegistration.isComplete())
                    return;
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
                        && arm == HologramDedicatedConstructionProbe.sampleCount(),
                    "Exact server result or restoration missing " + result);
                finish(null);
                return;
            }
            if (mc.theWorld == null || mc.thePlayer == null
                || mc.getNetHandler() == null
                || arm == HologramDedicatedConstructionProbe.sampleCount()) return;
            if (Boolean.getBoolean(HologramDedicatedPreviewSpec.ENABLED)) {
                if (coldOpen == null) coldOpen = new HologramColdOpenTiming(mc, output, run);
                if (coldOpen.advance()) arm++;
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

    private void open() throws Exception {
        Path file = output.resolve("server-" + arm + ".json");
        if (!Files.isRegularFile(file)) return;
        var ready = HologramDedicatedConstructionProbe.read(file);
        expectedSources = ready.get("sources")
            .getAsInt();
        expectCancellation = ready.get("cancelAfterOne")
            .getAsBoolean();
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
        if (!selectSources()) return;
        if (!present("control.1720")) {
            if (present("launcher.3")) click("launcher.3");
            return;
        }
        click("control.1720");
        status("BUILD selected");
        phase = 2;
    }

    private boolean selectSources() throws Exception {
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
            if (!present("control.86")) return false;
            var config = screen.ui.config;
            for (int i = 0; i < SOURCE_KEYS.length; i++) {
                if ((expectedSources & (1 << i)) == 0 || config.sourceEnabled(SOURCE_KEYS[i])) continue;
                click("control." + (84 + i));
                return false;
            }
            for (int i = 0; i < SOURCE_KEYS.length; i++) {
                if ((expectedSources & (1 << i)) != 0 || !config.sourceEnabled(SOURCE_KEYS[i])) continue;
                click("control." + (84 + i));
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
        require((begin.sources & 7) == expectedSources, "Native request sources differ from finite test stock");
        var reply = wire.latest(begin.request);
        if (reply == null || reply.phase() == HologramStockNativeWire.Phase.ACTIVE
            || reply.phase() == HologramStockNativeWire.Phase.ACCEPTED) return;
        var expectedPhase = expectCancellation ? HologramStockNativeWire.Phase.STOPPED
            : HologramStockNativeWire.Phase.COMPLETE;
        require(reply.phase() == expectedPhase, "Native terminal " + reply);
        if (expectCancellation && (cancellationChat == null || settlementChat == null)) return;
        var result = new JsonObject();
        result.addProperty("runId", run);
        result.addProperty("request", begin.request.toString());
        result.addProperty("begins", wire.beginCount() - begins);
        result.addProperty("sources", begin.sources & 7);
        result.addProperty("placed", reply.placed());
        result.addProperty("entry", "material-control");
        result.addProperty("confirmToTerminalNanos", System.nanoTime() - clickedAt);
        result.addProperty("confirmToSendNanos", begin.time - clickedAt);
        if (expectCancellation) {
            var summary = cancellationChat.getFormatArgs();
            var settlement = settlementChat.getFormatArgs();
            require(
                summary[1] instanceof ChatComponentTranslation outcome && outcome.getKey()
                    .equals("gtmb.hologram.result.outcome.cancelled")
                    && chatNumber(summary[2]) == 1
                    && chatNumber(settlement[0]) == 1
                    && chatNumber(settlement[1]) + chatNumber(settlement[2]) + chatNumber(settlement[3]) == 32
                    && chatNumber(settlement[4]) == 0
                    && chatNumber(settlement[5]) == 0,
                "Native cancellation or material settlement chat differs");
            result.addProperty("summaryChat", cancellationChat.getUnformattedText());
            result.addProperty("settlementChat", settlementChat.getUnformattedText());
        }
        var events = new Gson().toJsonTree(wire.snapshot())
            .getAsJsonArray();
        result.add("events", events);
        HologramDedicatedConstructionProbe.write(output.resolve("client-" + arm + ".json"), result);
        mc.displayGuiScreen(null);
        arm++;
        phase = 0;
        sourcePhase = 0;
        begin = null;
    }

    private static long chatNumber(Object argument) {
        String text = argument instanceof IChatComponent component ? component.getUnformattedText()
            : argument.toString();
        return Long.parseLong(text);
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
        if (HologramDedicatedConstructionProbe.sampleCount() > HologramDedicatedConstructionProbe.SAMPLE_COUNT)
            MinecraftForge.EVENT_BUS.unregister(this);
        if (coldOpen != null) try {
            coldOpen.close();
        } catch (Exception closing) {
            if (failure == null) failure = closing;
            else failure.addSuppressed(closing);
        }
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
        // Preview completion runs inside ClientTickEvent. Let the main loop disconnect after its final frame.
        if (coldOpen == null && mc.theWorld != null) {
            mc.theWorld.sendQuittingDisconnectingPacket();
            mc.loadWorld(null);
        }
        mc.shutdown();
    }
}
