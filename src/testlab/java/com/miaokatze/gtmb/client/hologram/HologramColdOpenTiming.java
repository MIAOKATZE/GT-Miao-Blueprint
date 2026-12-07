// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.LongConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.ScreenShotHelper;
import net.minecraft.util.Vec3;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.client.event.MouseEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.ForgeDirection;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe;
import com.miaokatze.gtmb.hologram.HologramDedicatedPreviewSpec;
import com.miaokatze.gtmb.hologram.HologramRuntimeMetrics;
import com.miaokatze.gtmb.register.ProjectorRegistry;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import gregtech.api.metatileentity.BaseMetaTileEntity;

/** Times a native right-click and observes the exact workbench after real GUI drawing. */
public final class HologramColdOpenTiming {

    private static final String SCREENSHOT_NAME = "gtmb-cold-open-complete.png";
    private static Thread inputOwner;
    private static boolean ownedSyntheticSneak;

    private final Minecraft mc;
    private final Path output;
    private final String run;
    private final HologramDedicatedPreviewSpec spec;
    private final HologramPreviewThresholdWitness model;
    private final JsonObject receipt = new JsonObject();
    private final List<Long> beforeModel = new ArrayList<>(), afterModel = new ArrayList<>();
    private HologramScreen screen;
    private Object recording;
    private Throwable drawFailure;
    private long start, cpuStart, previousDraw, window, first, complete;
    private int settledTicks;
    private boolean registered = true;

    HologramColdOpenTiming(Minecraft mc, Path output, String run) {
        this.mc = mc;
        this.output = output;
        this.run = run;
        spec = HologramDedicatedPreviewSpec.selected();
        model = new HologramPreviewThresholdWitness(spec.expectedCells);
        MinecraftForge.EVENT_BUS.register(this);
    }

    public static boolean ownedSyntheticFocus() {
        return inputOwner == Thread.currentThread() || HologramCarriedTurnProbe.samplingInput();
    }

    public static boolean ownedSyntheticSneak() {
        return ownedSyntheticFocus() && ownedSyntheticSneak;
    }

    static void useProjectorInAir(Minecraft mc) {
        require(inputOwner == null && mc.currentScreen == null, "A world input is already active");
        var player = mc.thePlayer;
        float pitch = player.rotationPitch;
        inputOwner = Thread.currentThread();
        try {
            player.rotationPitch = -90;
            mc.entityRenderer.getMouseOver(1);
            var hit = mc.objectMouseOver;
            require(
                hit == null || hit.typeOfHit == net.minecraft.util.MovingObjectPosition.MovingObjectType.MISS,
                "Look into the sky before using the projector");
            player.getHeldItem()
                .useItemRightClick(mc.theWorld, player);
        } finally {
            player.rotationPitch = pitch;
            mc.entityRenderer.getMouseOver(1);
            inputOwner = null;
        }
    }

    static boolean stopPlacementByNativeMouse() throws Exception {
        return nativeRightMouse(true);
    }

    static boolean nativeRightMouse(boolean sneak) throws Exception {
        require(inputOwner == null, "A private desktop click is already active");
        var event = new MouseEvent();
        var button = MouseEvent.class.getDeclaredField("button");
        var pressed = MouseEvent.class.getDeclaredField("buttonstate");
        button.setAccessible(true);
        pressed.setAccessible(true);
        button.setInt(event, 1);
        pressed.setBoolean(event, true);
        inputOwner = Thread.currentThread();
        ownedSyntheticSneak = sneak;
        try {
            MinecraftForge.EVENT_BUS.post(event);
            return event.isCanceled();
        } finally {
            ownedSyntheticSneak = false;
            inputOwner = null;
        }
    }

    boolean advance() throws Exception {
        if (start == 0) {
            open();
            return false;
        }
        if (drawFailure != null) throw new IllegalStateException("Cold preview draw witness failed", drawFailure);
        require(mc.currentScreen == screen, "Timed screen lost ownership");
        if (complete == 0) {
            require(System.nanoTime() - start < 150_000_000_000L, "Complete native preview did not arrive");
            return false;
        }
        writeGaps(receipt, "BeforeModel", beforeModel);
        writeGaps(receipt, "AfterModel", afterModel);
        receipt.add("materialFrames", new Gson().toJsonTree(model.receipt(0, 0)));
        writeTrace();
        close();
        HologramDedicatedConstructionProbe.write(output.resolve("client-0.json"), receipt);
        mc.displayGuiScreen(null);
        return true;
    }

    private void open() throws Exception {
        if (mc.currentScreen != null) return;
        Path file = output.resolve("server-0.json");
        if (!Files.isRegularFile(file)) return;
        var ready = HologramDedicatedConstructionProbe.read(file);
        var actor = mc.thePlayer.getUniqueID()
            .toString();
        require(
            run.equals(
                ready.get("runId")
                    .getAsString())
                && actor.equals(
                    ready.get("actor")
                        .getAsString())
                && spec.scenario.equals(
                    ready.get("scenario")
                        .getAsString())
                && ready.get("previewOnly")
                    .getAsBoolean()
                && spec.expectedCells == ready.get("expectedPreviewCells")
                    .getAsInt(),
            "Cold preview fixture identity differs");
        require(
            !mc.getNetHandler()
                .getNetworkManager()
                .isLocalChannel(),
            "Cold preview requires a real TCP client");
        var anchor = ready.getAsJsonArray("anchor");
        int x = anchor.get(0)
            .getAsInt(),
            y = anchor.get(1)
                .getAsInt(),
            z = anchor.get(2)
                .getAsInt();
        var tile = mc.theWorld.getTileEntity(x, y, z);
        var held = mc.thePlayer.getHeldItem();
        if (!(tile instanceof BaseMetaTileEntity base) || base.getMetaTileID() != ready.get("metaId")
            .getAsInt()
            || base.getMetaTileEntity() == null
            || held == null
            || held.getItem() != ProjectorRegistry.projector
            || !held.hasTagCompound()
            || HologramClientStockNative.canonicalTool(
                held.getTagCompound()
                    .getString("gtitHologramToolId"))
                == null
            || mc.thePlayer.inventory.currentItem != ready.get("slot")
                .getAsInt()) {
            settledTicks = 0;
            return;
        }
        if (++settledTicks < 30) return;
        var declaration = HologramClientStockNative.DeclarationSite.read(mc.theWorld, tile);
        require(declaration != null, "Missing native controller declaration");
        if (spec == HologramDedicatedPreviewSpec.CENTER)
            HologramControllerPreferences.remember(declaration, HologramDedicatedPreviewSpec.centerSettings(), null);
        HologramEditorPreferences.get(mc.mcDataDir)
            .finish("projection", false);
        HologramRuntimeMetrics.setEnabled(true);
        HologramRuntimeMetrics.reset();
        if (Boolean.getBoolean("gtmb.testlab.profilePreview")) startRecording();
        receipt.addProperty("runId", run);
        receipt.addProperty("actor", actor);
        receipt.addProperty("scenario", spec.scenario);
        receipt.addProperty("previewOnly", true);
        receipt.addProperty("nativeTcp", true);
        receipt.addProperty(
            "sourceConfiguration",
            spec == HologramDedicatedPreviewSpec.CENTER ? "remembered six sectors, no earlier preview" : "default");
        receipt.addProperty("nativeMousePath", "Forge MouseEvent + PlayerControllerMP.onPlayerRightClick");
        receipt.addProperty("privateFocusGateSimulated", true);
        receipt.addProperty("initialWorldSettlingTicks", settledTicks);
        receipt.addProperty("displayWidth", mc.displayWidth);
        receipt.addProperty("displayHeight", mc.displayHeight);
        receipt.addProperty("clockAnchorEpochMillis", System.currentTimeMillis());
        receipt.addProperty("clockAnchorNanos", System.nanoTime());

        screen = nativeControllerClick(mc, x, y, z, ForgeDirection.NORTH.ordinal(), at -> {
            cpuStart = ManagementFactory.getThreadMXBean()
                .getCurrentThreadCpuTime();
            start = at;
            model.start(at);
        });
        long returned = System.nanoTime();
        receipt.addProperty("openedNanos", start);
        receipt.addProperty("clickReturnNanos", returned - start);
        receipt.addProperty("clickCpuNanos", cpuElapsed());
        receipt.add("clickActivities", activities());
    }

    /** Both native scenarios use the same input path and scope its simulated private-desktop focus to the press. */
    static HologramScreen nativeControllerClick(Minecraft mc, int x, int y, int z, int side, LongConsumer pressedAt)
        throws ReflectiveOperationException {
        var hit = Vec3.createVectorHelper(x + .5, y + .5, z);
        mc.objectMouseOver = new MovingObjectPosition(x, y, z, side, hit);
        var event = new MouseEvent();
        int button = mc.gameSettings.keyBindUseItem.getKeyCode() + 100;
        require(button >= 0 && button < 16, "Invalid mouse binding for the native projector click");
        var mouseButton = MouseEvent.class.getDeclaredField("button");
        var pressed = MouseEvent.class.getDeclaredField("buttonstate");
        mouseButton.setAccessible(true);
        pressed.setAccessible(true);
        mouseButton.setInt(event, button);
        pressed.setBoolean(event, true);
        require(inputOwner == null, "A native controller click is already active");
        inputOwner = Thread.currentThread();
        try {
            pressedAt.accept(System.nanoTime());
            MinecraftForge.EVENT_BUS.post(event);
            require(!event.isCanceled(), "Native right click was cancelled");
            mc.playerController
                .onPlayerRightClick(mc.thePlayer, mc.theWorld, mc.thePlayer.getHeldItem(), x, y, z, side, hit);
        } finally {
            inputOwner = null;
        }
        require(mc.currentScreen instanceof HologramScreen, "Native click did not open the GTMB workbench");
        return (HologramScreen) mc.currentScreen;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void guiPost(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (screen == null || event.gui != screen || complete != 0 || drawFailure != null) return;
        long now = System.nanoTime();
        try {
            observeFrame(now);
        } catch (Exception | LinkageError failure) {
            drawFailure = failure;
        }
    }

    private void observeFrame(long now) throws Exception {
        if (window == 0) {
            window = now;
            receipt.addProperty("windowNanos", now - start);
            receipt.addProperty("windowCpuNanos", cpuElapsed());
            receipt.add("windowActivities", activities());
        }
        if (previousDraw != 0) (first == 0 ? beforeModel : afterModel).add(now - previousDraw);
        previousDraw = now;
        var state = screen.ui.session.state();
        int main = state.data.getInteger("main");
        int sectors = state.data.getCompoundTag("channels")
            .getInteger(HologramDedicatedPreviewSpec.SECTOR_CHANNEL);
        if (state.cells.size() != spec.expectedCells || !state.data.getBoolean("nativeTargetReady")
            || spec == HologramDedicatedPreviewSpec.CENTER && (main != HologramDedicatedPreviewSpec.CENTER_MAIN
                || sectors != HologramDedicatedPreviewSpec.CENTER_SECTORS))
            return;
        require(
            screen.localControllerStandard() && screen.ui.preview.allLayers() && screen.ui.preview.view() == 0,
            "Cold preview must show the normal complete target view on all layers");
        model.observe(state, HologramRenderer.editorMaterialPresentation());
        if (model.sawMaterial() && first == 0) {
            first = now;
            receipt.addProperty("firstModelNanos", now - start);
            receipt.addProperty("firstModelCpuNanos", cpuElapsed());
            receipt.add("meshFirst", HologramColdOpenMeshMetrics.snapshot());
        }
        if (!model.sawComplete()) return;
        complete = now;
        receipt.addProperty("completeNanos", now - start);
        receipt.addProperty("completeCpuNanos", cpuElapsed());
        receipt.addProperty("previewCells", spec.expectedCells);
        receipt.addProperty("main", main);
        receipt.addProperty("sectorCount", sectors);
        receipt.addProperty("allLayers", true);
        receipt.addProperty("view", 0);
        receipt.add("meshComplete", HologramColdOpenMeshMetrics.snapshot());
        receipt.add("completeActivities", activities());
        if (recording != null) recording.getClass()
            .getMethod("stop")
            .invoke(recording);
        ScreenShotHelper
            .saveScreenshot(output.toFile(), SCREENSHOT_NAME, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        String relativeScreenshot = "screenshots/" + SCREENSHOT_NAME;
        require(
            Files.isRegularFile(output.resolve(relativeScreenshot))
                && Files.size(output.resolve(relativeScreenshot)) > 0,
            "Complete frame screenshot was not written");
        receipt.addProperty("screenshot", relativeScreenshot);
    }

    static void writeGaps(JsonObject receipt, String phase, List<Long> gaps) {
        Collections.sort(gaps);
        int count = gaps.size();
        receipt.addProperty("guiGapCount" + phase, count);
        receipt.addProperty("maxGuiFrameGap" + phase + "Nanos", count == 0 ? 0 : gaps.get(count - 1));
        int percentile = (int) Math.ceil(count * .95);
        receipt.addProperty("p95GuiFrameGap" + phase + "Nanos", count == 0 ? 0 : gaps.get(percentile - 1));
    }

    private void writeTrace() {
        var trace = new JsonArray();
        var marks = HologramRuntimeMetrics.snapshot()
            .getTagList("loadStages", 10);
        for (int i = 0; i < marks.tagCount(); i++) {
            var mark = marks.getCompoundTagAt(i);
            long at = mark.getLong("atNanos");
            if (at < start || !screen.ui.session.state().session.equals(mark.getString("session"))) continue;
            var entry = new JsonObject();
            String stage = mark.getString("stage");
            entry.addProperty("stage", stage);
            entry.addProperty("nanos", at - start);
            entry.addProperty("count", mark.getLong("count"));
            trace.add(entry);
            if ("CLIENT_CONTROLLER_TARGET".equals(stage) && !receipt.has("targetInstallNanos"))
                receipt.addProperty("targetInstallNanos", at - start);
        }
        receipt.add("trace", trace);
    }

    private long cpuElapsed() {
        return ManagementFactory.getThreadMXBean()
            .getCurrentThreadCpuTime() - cpuStart;
    }

    private static JsonObject activities() {
        var data = HologramRuntimeMetrics.snapshot()
            .getCompoundTag("activity");
        var result = new JsonObject();
        for (Object name : data.func_150296_c()) {
            var row = data.getCompoundTag((String) name);
            if (row.getLong("calls") == 0) continue;
            var sample = new JsonObject();
            for (String field : new String[] { "calls", "totalNanos", "maxNanos" })
                sample.addProperty(field, row.getLong(field));
            result.add((String) name, sample);
        }
        return result;
    }

    private void startRecording() throws Exception {
        Class<?> config = Class.forName("jdk.jfr.Configuration");
        Object settings = config.getMethod("getConfiguration", String.class)
            .invoke(null, "profile");
        Class<?> type = Class.forName("jdk.jfr.Recording");
        recording = type.getConstructor(config)
            .newInstance(settings);
        type.getMethod("start")
            .invoke(recording);
    }

    void close() throws Exception {
        if (registered) MinecraftForge.EVENT_BUS.unregister(this);
        registered = false;
        if (recording == null) return;
        var active = recording;
        recording = null;
        try {
            if (complete == 0) active.getClass()
                .getMethod("stop")
                .invoke(active);
            active.getClass()
                .getMethod("dump", Path.class)
                .invoke(active, output.resolve("cold-open.jfr"));
        } finally {
            active.getClass()
                .getMethod("close")
                .invoke(active);
        }
    }
}
