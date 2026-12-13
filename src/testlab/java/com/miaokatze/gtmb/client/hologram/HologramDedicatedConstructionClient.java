// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiDisconnected;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.util.IChatComponent;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.ForgeDirection;

import org.lwjgl.input.Keyboard;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.hologram.HologramDedicatedAssemblyProbe;
import com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe;
import com.miaokatze.gtmb.hologram.HologramDedicatedPerformance;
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

    private static final long PAID_SETTLE_NANOS = 2_000_000_000L;
    private static final long PAID_SETTLE_TIMEOUT_NANOS = 10_000_000_000L;
    private static final int PAID_SETTLE_FRAMES = 3;
    private static final String[] SOURCE_KEYS = { "materialMain", "materialContainers", "materialMe" };
    private static UUID completedRequest;
    private static long nativeCompleteAt;
    private final boolean integrated;
    private final HologramDedicatedPreviewSpec paidTarget;
    private final ArrayList<Long> frameGaps = new ArrayList<>();
    private long previousFrameAt, firstFrameAfterComplete;
    private final boolean performanceOnly = HologramDedicatedPerformance.enabled();
    private final ArrayList<Long> worldFrameGaps = new ArrayList<>();
    private HologramDedicatedPerformance.HeapWindow constructionHeap, worldHeap;
    private HologramAssemblyTrafficAudit assemblyTraffic;
    private long firstVisibleSectionsAt, worldStartedAt, worldLastFrameAt, worldFinishedAt;
    private long worldMaxGap, worldMaxGapAt;
    private JsonObject worldInitialCamera;
    private JsonObject pendingPaidReceipt;
    private long firstCaptureAt, lastSettledFrameAt;
    private int settledRenderFrames;
    private int[][] visibleSections;
    private final Minecraft mc = Minecraft.getMinecraft();
    private final String run = System.getProperty("miaotest.host.runId");
    private final HologramFourMachineScreenVisit visit = new HologramFourMachineScreenVisit();
    private HologramFourMachineWireAudit wire;
    private HologramColdOpenTiming coldOpen;
    private HologramDedicatedColdCenterClient coldCenter;
    private HologramDedicatedTopologyClient topology;
    private HologramCarriedControllerClient carried;
    private HologramDedicatedAssemblyClient assembly;
    private HologramDedicatedCenterDemolitionClient demolition;
    private HologramScreen screen;
    private Path output;
    private int arm, phase, sourcePhase, begins, expectedSources;
    private boolean connected, terminal, expectCancellation;
    private int connectionAttempts, mainMenuTicks;
    private ChatComponentTranslation cancellationChat, settlementChat;
    private int waitTicks;
    private long openedAt, clickedAt;
    private HologramFourMachineWireAudit.Begin begin;
    private String lastStatus;

    private HologramDedicatedConstructionClient(boolean integrated) {
        this.integrated = integrated;
        connected = integrated;
        paidTarget = integrated ? HologramDedicatedPreviewSpec.CENTER
            : Boolean.getBoolean(HologramDedicatedConstructionProbe.PAID_CONSTRUCTION)
                ? HologramDedicatedPreviewSpec.selected()
                : null;
    }

    public static void install() {
        if (Boolean.getBoolean(HologramDedicatedConstructionProbe.PROFILE)) register(false);
    }

    static void installIntegrated() {
        register(true);
    }

    private static void register(boolean integrated) {
        var fixture = new HologramDedicatedConstructionClient(integrated);
        FMLCommonHandler.instance()
            .bus()
            .register(fixture);
        if (forgeEvents()) MinecraftForge.EVENT_BUS.register(fixture);
    }

    private static boolean forgeEvents() {
        return HologramDedicatedConstructionProbe.sampleCount() > HologramDedicatedConstructionProbe.SAMPLE_COUNT
            || !HologramDedicatedConstructionProbe.formedAction()
                .isEmpty();
    }

    @SubscribeEvent
    public void formedCenterDraw(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (terminal) return;
        try {
            if (topology != null) topology.draw(event.gui);
            if (demolition != null) demolition.draw(event.gui);
            else if (coldCenter != null) coldCenter.draw(event.gui);
        } catch (Exception | LinkageError failure) {
            finish(failure);
        }
    }

    public static void observedClientPhase(String kind, UUID request, String phase, long at) {
        HologramPaidMotionTrace.phase(request, phase, at);
        if ("structure".equals(kind) && "complete_seen".equals(phase)) {
            completedRequest = request;
            nativeCompleteAt = System.nanoTime();
        }
    }

    @SubscribeEvent
    public void frame(TickEvent.RenderTickEvent event) {
        HologramPaidMotionTrace.camera(mc, event.phase == TickEvent.Phase.START);
        if (!terminal && assembly != null && event.phase == TickEvent.Phase.END) {
            try {
                assembly.frame();
            } catch (Exception | LinkageError failure) {
                finish(failure);
            }
        }
        if (!terminal && carried != null && event.phase == TickEvent.Phase.END) carried.frame();
        if (terminal || paidTarget == null || event.phase != TickEvent.Phase.END || clickedAt == 0) return;
        HologramPaidMotionTrace.frame(mc, output, clickedAt);
        if (pendingPaidReceipt != null) {
            if (mc.theWorld != null && mc.currentScreen == null) {
                settledRenderFrames++;
                lastSettledFrameAt = System.nanoTime();
            }
            return;
        }
        long now = System.nanoTime();
        if (firstFrameAfterComplete != 0) {
            if (performanceOnly && firstVisibleSectionsAt != 0
                && worldFinishedAt == 0
                && mc.theWorld != null
                && mc.currentScreen == null) samplePaidWorld(now);
            return;
        }
        if (previousFrameAt != 0) frameGaps.add(now - previousFrameAt);
        previousFrameAt = now;
        if (nativeCompleteAt >= clickedAt) {
            firstFrameAfterComplete = now;
            if (performanceOnly) constructionHeap.finish();
        } else if (performanceOnly) constructionHeap.sample();
    }

    private void samplePaidWorld(long now) {
        if (worldStartedAt == 0) {
            worldStartedAt = now;
            worldLastFrameAt = now;
            worldInitialCamera = paidCamera();
            worldHeap.start();
            return;
        }
        long gap = now - worldLastFrameAt;
        worldFrameGaps.add(gap);
        if (gap > worldMaxGap) {
            worldMaxGap = gap;
            worldMaxGapAt = now - worldStartedAt;
        }
        worldLastFrameAt = now;
        if (now - worldStartedAt >= HologramDedicatedPerformance.WORLD_WINDOW_NANOS) {
            worldHeap.finish();
            worldFinishedAt = now;
        } else worldHeap.sample();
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
                if ((paidTarget != null || HologramDedicatedConstructionProbe.carried()
                    || HologramDedicatedAssemblyProbe.enabled()
                    || Boolean.getBoolean(HologramDedicatedPreviewSpec.ENABLED)) && !RecipeRegistration.isComplete())
                    return;
                if (mc.currentScreen == null || !(mc.currentScreen instanceof GuiMainMenu || mc.currentScreen.getClass()
                    .getName()
                    .equals("lumien.custommainmenu.gui.GuiCustom"))) return;
                if ((HologramDedicatedConstructionProbe.carried() || HologramDedicatedAssemblyProbe.enabled())
                    && ++mainMenuTicks < 120) return;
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
                connectionAttempts++;
                connected = true;
                return;
            }
            if (mc.currentScreen instanceof GuiDisconnected
                && (HologramDedicatedConstructionProbe.carried() || HologramDedicatedAssemblyProbe.enabled())
                && connectionAttempts == 1
                && carried == null
                && mc.theWorld == null
                && !Files.exists(output.resolve("server-0.json"))
                && !Files.exists(output.resolve("server-result.json"))) {
                var retry = new JsonObject();
                retry.addProperty("runId", run);
                retry.addProperty("reason", "First connection closed before the fixture or player world opened");
                HologramDedicatedConstructionProbe.write(output.resolve("prelogin-retry.json"), retry);
                connected = false;
                mainMenuTicks = 0;
                mc.displayGuiScreen(new GuiMainMenu());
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
                if (HologramDedicatedConstructionProbe.formedDemolition())
                    require(demolition != null && demolition.published(), "Missing the native demolition receipt");
                if (HologramDedicatedConstructionProbe.formedAction()
                    .startsWith("cold"))
                    require(coldCenter != null && coldCenter.published(), "Missing cold center observations");
                if (!HologramDedicatedConstructionProbe.formedTopologyAction()
                    .isEmpty())
                    require(topology != null && topology.published(), "Missing the native topology client receipts");
                finish(null);
                return;
            }
            if (mc.theWorld == null || mc.thePlayer == null || mc.getNetHandler() == null) return;
            if (HologramDedicatedAssemblyProbe.enabled()) {
                if (assembly == null) assembly = new HologramDedicatedAssemblyClient(mc, output, run);
                if (assembly.advance(assemblyTraffic) && HologramDedicatedAssemblyProbe.area()) arm = 1;
                if (HologramDedicatedAssemblyProbe.area()) return;
            }
            if (HologramDedicatedConstructionProbe.carried()) {
                if (carried == null) carried = new HologramCarriedControllerClient(mc, output, run);
                if (arm == 0 && carried.advance()) arm++;
                return;
            }
            if (arm == HologramDedicatedConstructionProbe.sampleCount()) {
                var topologyAction = HologramDedicatedConstructionProbe.formedTopologyAction();
                if (!topologyAction.isEmpty()) {
                    if (topology == null)
                        topology = new HologramDedicatedTopologyClient(mc, output, run, wire, topologyAction);
                    topology.advance();
                    return;
                }
                if (HologramDedicatedConstructionProbe.formedDemolition()) {
                    if (demolition == null) demolition = new HologramDedicatedCenterDemolitionClient(
                        mc,
                        output,
                        run,
                        wire,
                        HologramDedicatedConstructionProbe.formedAction(),
                        integrated);
                    demolition.advance();
                } else if (HologramDedicatedConstructionProbe.formedAction()
                    .startsWith("cold")) {
                        if (coldCenter == null) coldCenter = new HologramDedicatedColdCenterClient(
                            mc,
                            output,
                            run,
                            wire,
                            HologramDedicatedConstructionProbe.formedAction());
                        coldCenter.advance();
                    }
                return;
            }
            if (Boolean.getBoolean(HologramDedicatedPreviewSpec.ENABLED)) {
                if (coldOpen == null) coldOpen = new HologramColdOpenTiming(mc, output, run);
                if (coldOpen.advance()) arm++;
                return;
            }
            if ((phase != 3 || paidTarget == null) && ++waitTicks % 3 != 0) return;
            if (wire == null) wire = new HologramFourMachineWireAudit(mc, integrated);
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
        int controller = 1000;
        if (paidTarget != null) {
            require(
                ready.get("paidConstruction")
                    .getAsBoolean()
                    && paidTarget.scenario.equals(
                        ready.get("scenario")
                            .getAsString())
                    && ready.get("expectedPlaced")
                        .getAsInt() == paidTarget.expectedCells - 1
                    && expectedSources == 4
                    && !expectCancellation,
                "Full construction fixture mismatch");
            visibleSections = new Gson().fromJson(ready.get("visibleSections"), int[][].class);
            require(visibleSections != null && visibleSections.length > 0, "No nearby paid section witnesses");
            controller = ready.get("metaId")
                .getAsInt();
        }
        if (!(tile instanceof BaseMetaTileEntity machine) || machine.getMetaTileID() != controller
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
        if (paidTarget == HologramDedicatedPreviewSpec.CENTER) {
            var declaration = HologramClientStockNative.DeclarationSite.read(mc.theWorld, tile);
            require(declaration != null, "Missing native controller declaration for six-sector construction");
            HologramControllerPreferences.remember(declaration, HologramDedicatedPreviewSpec.centerSettings(), null);
        }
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
            if (System.nanoTime() - openedAt > (paidTarget == null ? 40_000_000_000L : 240_000_000_000L)) {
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
        if (paidTarget != null) {
            var state = screen.ui.session.state();
            require(
                state.cells.size() == paidTarget.expectedCells,
                "Unexpected paid construction target size: " + state.cells.size());
            if (paidTarget == HologramDedicatedPreviewSpec.CENTER) require(
                state.data.getInteger("main") == HologramDedicatedPreviewSpec.CENTER_MAIN
                    && state.data.getCompoundTag("channels")
                        .getInteger(HologramDedicatedPreviewSpec.SECTOR_CHANNEL)
                        == HologramDedicatedPreviewSpec.CENTER_SECTORS,
                "Six-sector construction configuration differs");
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
        if (performanceOnly) {
            constructionHeap = new HologramDedicatedPerformance.HeapWindow();
            worldHeap = new HologramDedicatedPerformance.HeapWindow();
            assemblyTraffic = new HologramAssemblyTrafficAudit();
            constructionHeap.start();
        }
        HologramPaidMotionTrace.arm();
        clickedAt = System.nanoTime();
        click("materials.control.55");
        phase = 3;
    }

    private void waitTerminal() throws Exception {
        if (pendingPaidReceipt != null) {
            finishPaidPictures();
            return;
        }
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
        if (paidTarget != null) {
            require(reply.placed() == paidTarget.expectedCells - 1, "Incomplete paid construction");
            if (firstFrameAfterComplete == 0 || !begin.request.equals(completedRequest)) return;
            for (var cell : visibleSections) {
                if (mc.theWorld.blockExists(cell[0], cell[1], cell[2])
                    && net.minecraft.block.Block.getIdFromBlock(mc.theWorld.getBlock(cell[0], cell[1], cell[2]))
                        == cell[3]
                    && mc.theWorld.getBlockMetadata(cell[0], cell[1], cell[2]) == cell[4]) continue;
                require(System.nanoTime() - nativeCompleteAt < 30_000_000_000L, "Visible paid section did not arrive");
                return;
            }
            if (performanceOnly) {
                if (firstVisibleSectionsAt == 0) {
                    firstVisibleSectionsAt = System.nanoTime();
                    mc.displayGuiScreen(null);
                }
                if (worldFinishedAt == 0) return;
            }
        }
        var result = new JsonObject();
        result.addProperty("runId", run);
        result.addProperty("request", begin.request.toString());
        result.addProperty("begins", wire.beginCount() - begins);
        result.addProperty("sources", begin.sources & 7);
        result.addProperty("placed", reply.placed());
        result.addProperty("entry", "material-control");
        result.addProperty(
            "confirmToTerminalNanos",
            (paidTarget == null ? System.nanoTime() : nativeCompleteAt) - clickedAt);
        if (paidTarget != null) {
            result.addProperty(
                "actor",
                mc.thePlayer.getUniqueID()
                    .toString());
            result.addProperty("scenario", paidTarget.scenario);
            result.addProperty("visibleSections", visibleSections.length);
            firstCaptureAt = System.nanoTime();
            result.addProperty(
                "confirmToVisibleSectionsNanos",
                (performanceOnly ? firstVisibleSectionsAt : firstCaptureAt) - clickedAt);
            if (performanceOnly) result.add("performance", performanceReceipt());
            result.addProperty("screenshot", savePaidPicture("gtmb-paid-complete.png"));
            if (paidTarget == HologramDedicatedPreviewSpec.FORGE) result.add("firstCaptureCamera", paidCamera());
            result.addProperty("confirmToFirstFrameAfterCompleteNanos", firstFrameAfterComplete - clickedAt);
            result.addProperty("frameIntervals", frameGaps.size());
            Collections.sort(frameGaps);
            int count = frameGaps.size();
            result.addProperty("p95FrameGapNanos", count == 0 ? 0 : frameGaps.get((int) Math.ceil(count * .95) - 1));
            result.addProperty("maxFrameGapNanos", count == 0 ? 0 : frameGaps.get(count - 1));
        }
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
        if (paidTarget == HologramDedicatedPreviewSpec.FORGE) {
            // Keep the receipt frozen and the native site alive until the supplementary frame is saved.
            pendingPaidReceipt = result;
            return;
        }
        publishSample(result);
    }

    private JsonObject performanceReceipt() {
        var world = new JsonObject();
        Collections.sort(worldFrameGaps);
        int count = worldFrameGaps.size();
        world.addProperty("scope", "First unobstructed world frame after visible committed cells");
        world.addProperty("durationNanos", worldFinishedAt - worldStartedAt);
        world.addProperty("windowNanos", HologramDedicatedPerformance.WORLD_WINDOW_NANOS);
        world.addProperty("confirmToStartNanos", worldStartedAt - clickedAt);
        world.addProperty("frameIntervals", count);
        world.addProperty("p95FrameGapNanos", worldFrameGaps.get((int) Math.ceil(count * .95) - 1));
        world.addProperty("maxFrameGapNanos", worldMaxGap);
        world.addProperty("maxFrameGapAtNanos", worldMaxGapAt);
        world.add("initialCamera", worldInitialCamera);
        world.add("finalCamera", paidCamera());
        world.add("heap", worldHeap.receipt());
        var result = new JsonObject();
        result.add("confirmationToCompleteFrameHeap", constructionHeap.receipt());
        result.add("postCompleteWorld", world);
        return result;
    }

    private void finishPaidPictures() throws Exception {
        var result = pendingPaidReceipt;
        long settledDelay = lastSettledFrameAt - firstCaptureAt;
        if (settledDelay >= PAID_SETTLE_NANOS && settledRenderFrames >= PAID_SETTLE_FRAMES
            && mc.currentScreen == null) {
            try {
                result.addProperty("settledScreenshot", savePaidPicture("gtmb-paid-settled.png"));
                result.addProperty("firstCaptureToSettledFrameNanos", settledDelay);
                result.addProperty("settledRenderFrames", settledRenderFrames);
                result.add("settledCamera", paidCamera());
            } catch (Exception | LinkageError failure) {
                result.addProperty("settledScreenshotError", failure.toString());
            }
        } else {
            if (System.nanoTime() - firstCaptureAt < PAID_SETTLE_TIMEOUT_NANOS) return;
            result.addProperty("settledScreenshotError", "No stable native world frame within ten seconds");
        }
        pendingPaidReceipt = null;
        publishSample(result);
    }

    private String savePaidPicture(String name) throws Exception {
        ScreenShotHelper.saveScreenshot(output.toFile(), name, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        String image = "screenshots/" + name;
        Path file = output.resolve(image);
        require(Files.isRegularFile(file) && Files.size(file) > 0, "Missing paid world frame " + image);
        return image;
    }

    private JsonObject paidCamera() {
        var camera = mc.renderViewEntity == null ? mc.thePlayer : mc.renderViewEntity;
        var pose = new JsonObject();
        pose.addProperty("x", camera.posX);
        pose.addProperty("y", camera.posY);
        pose.addProperty("z", camera.posZ);
        pose.addProperty("yaw", camera.rotationYaw);
        pose.addProperty("pitch", camera.rotationPitch);
        pose.addProperty("thirdPersonView", mc.gameSettings.thirdPersonView);
        return pose;
    }

    private void publishSample(JsonObject result) throws Exception {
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
        if (assembly != null) assembly.close();
        if (forgeEvents()) MinecraftForge.EVENT_BUS.unregister(this);
        // The isolated client shuts down without the usual next disconnected client tick.
        // Retire only this fixture's free continuous-placement ghost, never a live submission.
        if (!integrated && carried != null) try {
            var ghost = HologramLocalPlacement.INSTANCE;
            if (ghost.carried() && !ghost.submitting()) ghost.cancel();
        } catch (RuntimeException closing) {
            if (failure == null) failure = closing;
            else failure.addSuppressed(closing);
        }
        if (coldOpen != null) try {
            coldOpen.close();
        } catch (Exception closing) {
            if (failure == null) failure = closing;
            else failure.addSuppressed(closing);
        }
        try {
            if (wire != null) wire.close();
            if (assemblyTraffic != null) assemblyTraffic.close();
            var result = new JsonObject();
            result.addProperty("runId", run);
            result.addProperty("passed", failure == null);
            result.addProperty("transport", integrated ? "integrated" : "dedicated-tcp");
            HologramPaidMotionTrace.finish(result, clickedAt);
            result.addProperty("verifiedSamples", arm);
            if (HologramDedicatedConstructionProbe.carried())
                result.addProperty("connectionAttempts", connectionAttempts);
            result.add("artifact", HologramDedicatedConstructionProbe.artifact());
            if (failure != null) result.addProperty("error", failure.toString());
            if (failure != null && wire != null) result.add("events", new Gson().toJsonTree(wire.snapshot()));
            if (failure != null && demolition != null) result.add("formedCenterDemolition", demolition.diagnostics());
            if (failure != null && coldCenter != null) result.add("coldOpen", coldCenter.diagnostics());
            if (failure != null && topology != null) result.add("formedTopology", topology.diagnostics());
            HologramDedicatedConstructionProbe.write(output.resolve("client-result.json"), result);
        } catch (Exception problem) {
            if (failure != null) failure.addSuppressed(problem);
            else failure = problem;
        }
        if (failure != null) com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.error("Owned GTMB TCP client failed", failure);
        if (integrated) {
            FMLCommonHandler.instance()
                .bus()
                .unregister(this);
            return; // The registered integrated owner verifies business restoration before leaving.
        }
        // Preview completion runs inside ClientTickEvent. Let the main loop disconnect after its final frame.
        if (coldOpen == null && paidTarget == null && mc.theWorld != null) {
            mc.theWorld.sendQuittingDisconnectingPacket();
            mc.loadWorld(null);
        }
        mc.shutdown();
    }
}
