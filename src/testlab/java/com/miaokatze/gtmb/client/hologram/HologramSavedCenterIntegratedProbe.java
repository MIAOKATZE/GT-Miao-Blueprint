// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.coordinates;
import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.read;
import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.stream.Stream;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Vec3;
import net.minecraftforge.common.util.ForgeDirection;

import org.lwjgl.input.Keyboard;

import com.google.common.hash.Hashing;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.hologram.HologramFourMachineWorldFixture;
import com.miaokatze.gtmb.hologram.HologramService;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.register.ProjectorRegistry;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import gregtech.api.GregTechAPI;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEHatch;

/** The same native closed .99 save used by the TCP test, replayed through an owned integrated world. */
public final class HologramSavedCenterIntegratedProbe {

    private final Minecraft mc;
    private final Path save, output;
    private final String run;
    private final UUID actor;
    private final JsonObject seed, result = new JsonObject();
    private final int[] anchor;
    private final HologramFourMachineScreenVisit visit = new HologramFourMachineScreenVisit();
    private final CountDownLatch restored = new CountDownLatch(1);
    private HologramFourMachineWorldFixture fixture;
    private NBTTagCompound restoration;
    private HologramFourMachineWireAudit wire;
    private HologramScreen screen;
    private Field nativeMesh;
    private volatile String tool;
    private String nativeProof;
    private volatile long proofAt;
    private long clickedAt, openedAt, firstFrameAt;
    private volatile boolean stop;
    private volatile boolean clientJoined;
    private volatile Throwable failure;
    private boolean pendingSeen, closed;

    public static HologramSavedCenterIntegratedProbe prepare(Object minecraft, Path requestedSave, Path output,
        String run, String checkpoint, String receiptSha) throws Exception {
        Path save = requestedSave.toRealPath();
        Path owner = save.resolve(".miaotest-host-owner.json");
        require(
            save.equals(
                requestedSave.toAbsolutePath()
                    .normalize())
                && save.getFileName()
                    .toString()
                    .equals("MiaoHost-" + UUID.fromString(run))
                && Files.isRegularFile(owner, LinkOption.NOFOLLOW_LINKS)
                && read(owner).get("runId")
                    .getAsString()
                    .equals(run)
                && read(owner).get("parent")
                    .getAsString()
                    .equals(
                        save.getParent()
                            .toString()),
            "Exact new integrated save ownership required");
        try (Stream<Path> files = Files.list(save)) {
            require(files.allMatch(owner::equals), "The integrated destination already has world data");
        }
        Path source = Paths.get(checkpoint)
            .toRealPath();
        Path receiptFile = source.resolve("receipt.json");
        require(
            Files.isRegularFile(receiptFile, LinkOption.NOFOLLOW_LINKS) && digest(receiptFile).equals(receiptSha),
            "Native seed receipt SHA-256 differs");
        JsonObject receipt = read(receiptFile);
        JsonObject files = receipt.getAsJsonObject("files");
        require(
            files.has("level.dat") && files.entrySet()
                .size() > 1,
            "Native seed receipt has no saved terrain");
        UUID.fromString(
            receipt.get("seedRun")
                .getAsString());
        JsonObject seed = receipt.getAsJsonObject("center");
        var probe = new HologramSavedCenterIntegratedProbe((Minecraft) minecraft, save, output, run, seed);
        boolean hasRegion = false;
        for (var entry : files.entrySet()) {
            String relative = entry.getKey();
            boolean region = relative.matches("region/r\\.-?\\d+\\.-?\\d+\\.mca");
            require(
                region || relative.equals("level.dat") || relative.equals("uid.dat"),
                "Unexpected seeded save file");
            Path input = source.resolve(relative);
            require(
                Files.isRegularFile(input, LinkOption.NOFOLLOW_LINKS) && input.toRealPath()
                    .equals(input)
                    && digest(input).equals(
                        entry.getValue()
                            .getAsString()),
                "Native seed file does not match its receipt: " + relative);
            hasRegion |= region;
        }
        require(hasRegion, "Native seed receipt has no region");
        for (var entry : files.entrySet()) {
            Path destination = save.resolve(entry.getKey());
            Files.createDirectories(destination.getParent());
            Files.copy(source.resolve(entry.getKey()), destination);
            require(
                digest(destination).equals(
                    entry.getValue()
                        .getAsString()),
                "Copied seed SHA-256 differs");
        }
        probe.result.addProperty(
            "seedRun",
            receipt.get("seedRun")
                .getAsString());
        probe.result.addProperty("seedReceiptSha256", receiptSha);
        probe.result.add("seedFiles", files);
        // Vanilla starts with the controller loaded. The real pending screen admits outer chunks next.
        probe.mc.gameSettings.renderDistanceChunks = 3;
        FMLCommonHandler.instance()
            .bus()
            .register(probe);
        return probe;
    }

    private HologramSavedCenterIntegratedProbe(Minecraft mc, Path save, Path output, String run, JsonObject seed) {
        this.mc = mc;
        this.save = save;
        this.output = output;
        this.run = run;
        this.seed = seed;
        actor = UUID.fromString(System.getProperty("miaotest.host.actorUuid"));
        anchor = coordinates(seed.getAsJsonArray("anchor"));
        result.addProperty("runId", run);
        result.addProperty("actor", actor.toString());
        result.addProperty("ownedSave", save.toString());
        result.add("anchor", new Gson().toJsonTree(anchor));
    }

    private static String digest(Path path) throws Exception {
        return com.google.common.io.Files.asByteSource(path.toFile())
            .hash(Hashing.sha256())
            .toString();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public synchronized void serverTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || restored.getCount() == 0) return;
        try {
            if (stop) {
                restoreActor();
                return;
            }
            var server = MinecraftServer.getServer();
            if (server == null || server != mc.getIntegratedServer() || server.isDedicatedServer()) return;
            var world = server.worldServerForDimension(0);
            var players = server.getConfigurationManager().playerEntityList;
            if (players.isEmpty()) return;
            EntityPlayerMP player = players.get(0);
            require(
                players.size() == 1 && player != null
                    && player.getUniqueID()
                        .equals(actor)
                    && player.worldObj == world
                    && world.getSaveHandler()
                        .getWorldDirectory()
                        .toPath()
                        .toRealPath()
                        .equals(save),
                "Only the sole actor in the exact saved integrated world can load the fixture");
            if (fixture == null) {
                if (!clientJoined) return;
                fixture = new HologramFourMachineWorldFixture(
                    world,
                    player,
                    actor,
                    output.resolve("four-machine-actor-recovery.snbt"));
                fixture.prepare(false);
                var projector = player.getHeldItem();
                HologramService.initializeHeldProjectorIdentity(player, world, fixture.toolSlot(), projector);
                var held = projector.getTagCompound();
                held.setInteger("gtitHologramMain", 1);
                String identity = held.getString("gtitHologramToolId");
                require(
                    HologramClientStockNative.canonicalTool(identity) != null,
                    "Native held projector identity missing");
                player.inventoryContainer.detectAndSendChanges();
                player.playerNetServerHandler.setPlayerLocation(
                    anchor[0] + .5,
                    anchor[1],
                    anchor[2] + seed.get("actorStandingZ")
                        .getAsInt() + .5,
                    0F,
                    0F);
                world.getPlayerManager()
                    .updatePlayerPertinentChunks(player);
                tool = identity;
            }
            if (proofAt == 0 && world.blockExists(anchor[0], anchor[1], anchor[2])
                && world.getTileEntity(anchor[0], anchor[1], anchor[2]) instanceof BaseMetaTileEntity tile
                && tile.getMetaTileEntity() != null) {
                var machine = tile.getMetaTileEntity();
                if (machine.getClass()
                    .getMethod("visitFormedStructure", BiConsumer.class)
                    .invoke(machine, (Object) null) instanceof NBTTagCompound proof) {
                    nativeProof = proof.toString();
                    proofAt = System.nanoTime();
                }
            }
        } catch (Exception | LinkageError invalid) {
            failure = invalid;
            restoreActor();
        }
    }

    public boolean tickClient() {
        if (restored.getCount() == 0) return true;
        if (stop) return false;
        if (mc.theWorld != null && mc.thePlayer != null && actor.equals(mc.thePlayer.getUniqueID()))
            clientJoined = true;
        try {
            if (screen == null) open();
            else observe();
        } catch (Exception | LinkageError invalid) {
            failure = invalid;
            stop = true;
        }
        return false;
    }

    private void open() throws Exception {
        if (tool == null || mc.theWorld == null
            || mc.thePlayer == null
            || mc.getNetHandler() == null
            || mc.currentScreen != null
            || mc.thePlayer.dimension != 0
            || !actor.equals(mc.thePlayer.getUniqueID())) return;
        var held = mc.thePlayer.getHeldItem();
        if (held == null || held.getItem() != ProjectorRegistry.projector
            || !held.hasTagCompound()
            || !tool.equals(
                held.getTagCompound()
                    .getString("gtitHologramToolId"))
            || !mc.theWorld.blockExists(anchor[0], anchor[1], anchor[2])
            || !(mc.theWorld.getTileEntity(anchor[0], anchor[1], anchor[2]) instanceof BaseMetaTileEntity tile)
            || tile.getMetaTileID() != seed.get("controllerId")
                .getAsInt()
            || tile.getMetaTileEntity() == null) return;
        require(proofAt == 0, "Native proof preceded first possible right-click; this sample is a ready reload");
        ForgeDirection face = tile.getFrontFacing();
        wire = new HologramFourMachineWireAudit(mc);
        nativeMesh = HologramRenderer.editor()
            .getClass()
            .getDeclaredField("nativeMesh");
        nativeMesh.setAccessible(true);
        clickedAt = System.nanoTime();
        mc.playerController.onPlayerRightClick(
            mc.thePlayer,
            mc.theWorld,
            held,
            anchor[0],
            anchor[1],
            anchor[2],
            face.ordinal(),
            Vec3.createVectorHelper(
                anchor[0] + .5 + face.offsetX * .5,
                anchor[1] + .5 + face.offsetY * .5,
                anchor[2] + .5 + face.offsetZ * .5));
        boolean rightClick = mc.currentScreen instanceof HologramScreen opened && opened.localControllerStandard();
        if (rightClick) {
            screen = (HologramScreen) mc.currentScreen;
            visit.open(screen, () -> {});
        } else {
            require(mc.currentScreen == null, "Right-click opened an unexpected screen");
            screen = HologramScreen.localController(tile, mc.thePlayer.dimension, face.ordinal());
            visit.open(screen, () -> screen.openFrom(null));
        }
        openedAt = System.nanoTime();
        result.addProperty("clickedNanos", clickedAt);
        result.addProperty("openedNanos", openedAt);
        result.addProperty("realRightClick", rightClick);
        result.addProperty(
            "input",
            rightClick ? "PlayerControllerMP.onPlayerRightClick"
                : "production controller-open handler on private desktop");
    }

    private void observe() throws Exception {
        require(mc.currentScreen == screen, "Saved center left the original screen before review completed");
        var state = screen.ui.session.state();
        var data = state.data;
        if (data.getBoolean(HologramStockNativeWire.SITE_REVIEW_PENDING)) {
            pendingSeen = true;
            mc.gameSettings.renderDistanceChunks = 16;
            require(state.cells.isEmpty() && !data.getBoolean("nativeTargetReady"), "Unproved save produced a target");
            for (var action : HologramStockNativeWire.Operation.values()) require(
                !screen.nativeActionBlocker(action)
                    .isEmpty(),
                "Unproved save left an action available");
        }
        if (screen.ui.tutorial.active() && visit.takeTutorialExit(screen, true))
            HologramMuiProbeInput.key(screen, (char) 0, Keyboard.KEY_ESCAPE);
        int cells = state.cells.size();
        int sectors = data.getCompoundTag("channels")
            .getInteger("ore_center_sectors");
        require(cells == 0 || sectors == 6, "Unsafe template appeared before native proof");
        require(System.nanoTime() - openedAt < TimeUnit.SECONDS.toNanos(60), "The original screen did not resolve");
        if (proofAt == 0 || cells == 0) return;
        require(openedAt < proofAt && pendingSeen, "There was no naturally pending first opening");
        require(
            cells == 160544 && data.getInteger("main") == 6
                && data.getBoolean("siteKnown")
                && data.getBoolean("siteFormationProvider"),
            "Incorrect native site result " + sectors + "/" + data.getInteger("main") + "/" + cells);
        if (!data.getBoolean("nativeTargetReady")) return;
        var shown = HologramRenderer.previewDisplayState();
        if (shown == null || shown.cells.size() != cells
            || shown.identity != state.controllerView(0).identity && shown.identity != state.controllerView(1).identity)
            return;
        var editor = HologramRenderer.editor();
        if (firstFrameAt == 0 && editor.lessonInspection(shown)
            .getBoolean("snapshotPresented")) firstFrameAt = System.nanoTime();
        var mesh = (HologramNativeMesh) nativeMesh.get(editor);
        if (firstFrameAt == 0 || mesh == null
            || !mesh.complete()
            || mesh.compiledCells() != cells
            || !mesh.failures()
                .isEmpty()
            || !editor.previewMeshReady(shown)) return;
        long completeAt = System.nanoTime();
        verifyHatches(state);
        var exchanges = wire.snapshot();
        long observations = exchanges.stream()
            .filter(
                row -> Integer.valueOf(HologramStockNativeWire.Command.PROBE.ordinal())
                    .equals(row.get("nativeCommand"))
                    && String.valueOf(row.get("payload"))
                        .contains("readSiteSettings:1b"))
            .count();
        require(
            observations == 2 && wire.beginCount() == 0
                && wire.failure()
                    .isEmpty(),
            "Expected one pending site request and one follow-up observation, with no construction");
        result.add("wire", new Gson().toJsonTree(exchanges));
        result.addProperty("reviewPendingSeen", pendingSeen);
        result.addProperty("nativeProofNanos", proofAt);
        result.addProperty("nativeProof", nativeProof);
        result.addProperty("sectors", sectors);
        result.addProperty("main", data.getInteger("main"));
        result.addProperty("cells", cells);
        result.addProperty("firstFrameNanos", firstFrameAt - clickedAt);
        result.addProperty("completeFrameNanos", completeAt - clickedAt);
        result.addProperty("savedCenterPassed", true);
        stop = true;
    }

    private void verifyHatches(HologramState state) {
        int[] paintAt = coordinates(seed.getAsJsonArray("measurementPaintOffset"));
        int expectedPaint = seed.get("measurementPaintAfter")
            .getAsInt();
        int hatches = 0;
        boolean painted = false;
        for (var cell : state.cells) {
            var item = cell.targetStack;
            if (cell.anchor || item == null || item.getItem() != Item.getItemFromBlock(GregTechAPI.sBlockMachines))
                continue;
            int id = item.getItemDamage();
            if (id < 0 || id >= GregTechAPI.METATILEENTITIES.length
                || !(GregTechAPI.METATILEENTITIES[id] instanceof MTEHatch)) continue;
            require(cell.targetFacing >= 0 && cell.targetFacing < 6, "Unresolved native hatch facing");
            hatches++;
            if (cell.dx == paintAt[0] && cell.dy == paintAt[1] && cell.dz == paintAt[2]) {
                var display = cell.display(false);
                painted = display.getInteger("color") == expectedPaint;
            }
        }
        require(hatches == 7 && painted, "Incorrect installed hatch count, facing or paint NBT");
        result.addProperty("hatches", hatches);
        result.addProperty("paintedNativeHatch", true);
    }

    private void restoreActor() {
        try {
            if (fixture != null) restoration = fixture.restore();
        } catch (Exception | LinkageError invalid) {
            if (failure == null) failure = invalid;
            else failure.addSuppressed(invalid);
        } finally {
            restored.countDown();
        }
    }

    public void close() throws Exception {
        if (closed) return;
        closed = true;
        stop = true;
        synchronized (this) {
            if (fixture == null && restored.getCount() != 0) restoreActor();
        }
        try {
            require(restored.await(10, TimeUnit.SECONDS), "The owned server did not acknowledge actor restoration");
        } finally {
            FMLCommonHandler.instance()
                .bus()
                .unregister(this);
            if (wire != null) wire.close();
        }
    }

    public JsonObject report() {
        boolean clean = restored.getCount() == 0
            && (fixture == null || restoration != null && !restoration.getBoolean("cleanupPending")
                && restoration.getCompoundTag("recoveryGuard")
                    .getBoolean("clear")
                && (restoration.getBoolean("inventoryAndSlotRestored")
                    && restoration.getBoolean("positionAndRotationRestored")
                    || restoration.getBoolean("originalStateUnchanged")));
        result.addProperty("restored", clean);
        result.addProperty("recoveryClear", clean);
        result.addProperty("cleanupPending", !clean);
        if (restoration != null) result.addProperty("nativeRestoreReceipt", restoration.toString());
        if (failure != null) result.addProperty("error", failure.toString());
        return result;
    }

    public Throwable failure() {
        if (failure == null && (!result.has("savedCenterPassed") || !report().get("restored")
            .getAsBoolean())) return new IllegalStateException("The owned saved-center check did not finish cleanly");
        return failure;
    }
}
