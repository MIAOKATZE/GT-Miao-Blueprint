// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.network.play.server.S21PacketChunkData;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import com.google.gson.JsonObject;
import com.miaokatze.miaokatzecore.api.camera.CameraPose;
import com.miaokatze.miaokatzecore.api.camera.OrthographicProjection;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;
import com.miaokatze.miaokatzecore.client.camera.WorldCameras;
import com.miaokatze.miaokatzecore.testlab.LabWorldPolicy;

/** Private integrated cathedral. Drive the production controls and observe the last presented Core frame. */
public final class HologramIsoProjectionProbe implements AutoCloseable {

    private static final String SURVEY = "gtmb:testlab-survey";
    private static Thread renderOwner;
    private WorldCameras.Lease survey;
    private final HologramIsometricCamera camera = HologramIsometricCamera.INSTANCE;
    private final HologramLocalPlacement local = HologramLocalPlacement.INSTANCE;
    private final JsonObject receipt;
    private long opened, settled, returning, returned;
    private float originalYaw, originalPitch;
    private boolean originalFocus;
    private final HologramIsoOwnerProbe owners = new HologramIsoOwnerProbe();
    private HologramIsoNavigation navigation;
    private HologramIsoPanelProbe panel;
    private HologramIsoAdjustProbe adjust;
    private HologramIsoRepeatProbe repeat;
    private Path output;
    private NBTTagList rows;

    private enum Stage {
        PREVIEW,
        OPEN,
        RISE,
        SETTLE,
        HOLD,
        DESCEND,
        RESTORE,
        END,
        DIRECT,
        NAVIGATE,
        COMMANDS,
        NORTH,
        SOUTH,
        OWNERS,
        PANEL,
        ADJUST,
        REPEAT,
        FINISH
    }

    private Stage stage = Stage.PREVIEW;
    private int ticks;
    private int[] anchor;
    private boolean installed;
    private double targetX, settledScale;
    private Exception furnaceFailure;

    public HologramIsoProjectionProbe(JsonObject receipt) {
        this.receipt = receipt;
    }

    public static boolean rendering() {
        return renderOwner == Thread.currentThread();
    }

    public static boolean inputFocused() {
        if (!rendering()) return false;
        var mc = Minecraft.getMinecraft();
        return mc.currentScreen == null && mc.inGameHasFocus;
    }

    static void editFocus(boolean enabled) {
        if (enabled) Minecraft.getMinecraft().inGameHasFocus = true;
        renderOwner = enabled ? Thread.currentThread() : null;
    }

    private void focus() {
        var client = Minecraft.getMinecraft();
        originalFocus = client.inGameHasFocus;
        client.inGameHasFocus = true;
        renderOwner = Thread.currentThread();
    }

    /** The host owns and deletes this new flat save. Populate its scenery before moving the actor into town. */
    public static void prepareStreets(WorldServer world, EntityPlayerMP player, int x, int y, int z) throws Exception {
        require(
            "iso-projection".equals(System.getProperty("miaotest.host.profile")) && LabWorldPolicy.owns(world)
                && player.worldObj == world
                && player.getUniqueID()
                    .toString()
                    .equals(System.getProperty("miaotest.host.actorUuid")),
            "Expected a private ISO test world");
        var source = Paths.get(System.getProperty("gtmb.testlab.paris.streets"));
        long bytes = Files.size(source);
        require(bytes > 0 && bytes <= 7 * 600_000 && bytes % 7 == 0, "Invalid street fixture size");
        var records = ByteBuffer.wrap(Files.readAllBytes(source));
        var chunks = new Chunk[16][16];
        int updated = 0;
        while (records.hasRemaining()) {
            int dx = records.getShort(), by = records.get() & 255, dz = records.getShort();
            int id = records.get() & 255, meta = records.get() & 255;
            require(dx >= -96 && dx < 160 && dz >= -80 && dz < 176 && by >= 4 && meta < 16, "Invalid street cell");
            require(dx < 0 || dx >= 41 || dz < 0 || dz >= 79 || by < y, "Street occupies the cathedral plot");
            Block block = Block.getBlockById(id);
            require(
                block != null && block != Blocks.air && !block.hasTileEntity(meta),
                "Unexpected scenery block " + id);
            int bx = x + dx, bz = z + dz, i = (dx + 96) >> 4, j = (dz + 80) >> 4;
            Chunk chunk = chunks[i][j];
            if (chunk == null) {
                chunk = world.theChunkProviderServer.loadChunk(bx >> 4, bz >> 4);
                require(chunk != null && chunk.isChunkLoaded, "Street chunk did not load");
                chunks[i][j] = chunk;
                updated++;
            }
            var sections = chunk.getBlockStorageArray();
            var section = sections[by >> 4];
            if (section == null) sections[by >> 4] = section = new ExtendedBlockStorage(by & ~15, true);
            section.func_150818_a(bx & 15, by & 15, bz & 15, block);
            section.setExtBlockMetadata(bx & 15, by & 15, bz & 15, meta);
        }
        for (var column : chunks) for (var chunk : column) {
            if (chunk == null) continue;
            chunk.generateSkylightMap();
            chunk.setChunkModified();
            if (world.getPlayerManager()
                .isPlayerWatchingChunk(player, chunk.xPosition, chunk.zPosition))
                player.playerNetServerHandler.sendPacket(new S21PacketChunkData(chunk, true, 65535));
        }
        System.out.println("GTMB_ISO streets cells=" + bytes / 7 + " chunks=" + updated);
    }

    public static boolean streetsReady(int x, int y, int z) {
        var client = Minecraft.getMinecraft();
        var player = client.thePlayer;
        if (Math.abs(player.posX - (x + 52.5)) > .1 || Math.abs(player.posZ - (z + 123.5)) > .1) return false;
        for (int dx = -76; dx <= 116; dx += 16) for (int dz = -61; dz <= 158; dz += 16) {
            if (client.theWorld.isAirBlock(x + dx, 4, z + dz)) return false;
        }
        for (int dx = 0; dx < 41; dx++) for (int dz = 0; dz < 79; dz++) for (int dy = 0; dy < 57; dy++)
            require(client.theWorld.isAirBlock(x + dx, y + dy, z + dz), "Cathedral site is not empty");
        return true;
    }

    public void survey(int x, int y, int z) {
        var pose = new CameraPose(x + 20.5, y + 5, z + 46, 341, 48);
        focus();
        survey = WorldCameras.tryAcquire(SURVEY, Minecraft.getMinecraft().theWorld, 1, new WorldCameras.Source() {

            @Override
            public WorldCameras.View sample(float partialTicks, int width, int height) {
                double scale = Math.min(width / 173.0, height / 99.0);
                return new WorldCameras.View(pose, OrthographicProjection.scaled(width, height, scale, 256), true);
            }

            @Override
            public WorldCameras.Options options() {
                return new WorldCameras.Options(true, true, true, true, false, false, WorldCameras.MovementPolicy.ALL);
            }
        }, () -> {});
        require(survey != null, "Survey camera unavailable");
    }

    public void verifySurvey() {
        var frame = WorldCameraHooks.frame(SURVEY, Minecraft.getMinecraft().theWorld);
        require(frame != null && survey.active(), "Empty site survey not presented");
        receipt.addProperty("surveyScale", scale(frame));
    }

    public void start(Path out, int x, int y, int z) throws Exception {
        var client = Minecraft.getMinecraft();
        require(
            "iso-projection".equals(System.getProperty("miaotest.host.profile")) && client.isIntegratedServerRunning()
                && HologramClient.projectorWorld()
                && !camera.active()
                && !local.active(),
            "Expected an idle projector on the private test site");
        try {
            HologramFurnaceProjectionProbe.verify();
            receipt.addProperty("furnace", true);
        } catch (Exception failure) {
            // Keep the independent camera observations even when the native block renderer fails.
            receipt.addProperty("furnace", false);
            receipt.addProperty("furnaceError", failure.toString());
            furnaceFailure = failure;
        }
        installShowcase(out, x, y, z);
    }

    /** Test fixture only. Both gallery chapters use the same cathedral declaration and lock. */
    void installShowcase(Path out, int x, int y, int z) {
        output = out.resolve("showcase");
        rows = HologramShowcase.build();
        var data = new NBTTagCompound();
        data.setString("session", "showcase-" + System.getProperty("miaotest.host.runId"));
        data.setInteger("dimension", 0);
        data.setInteger("x", 0);
        data.setInteger("y", 0);
        data.setInteger("z", 0);
        data.setBoolean("virtual", true);
        data.setLong("planRevision", 1);
        data.setTag("cells", rows);
        var source = new HologramLibraryClient.DisplaySource("iso", "", null, null, "", "", "", "");
        source.state = new HologramState(data);
        require(
            !source.state.cells.isEmpty() && source.state.cells.size() == rows.tagCount(),
            "Missing showcase cells");
        receipt.addProperty("showcaseCells", rows.tagCount());
        installed = true;
        local.install(HologramLibraryClient.INSTANCE, source);
        anchor = new int[] { x, y, z };
        local.lock(anchor);
        require(local.locked() && HologramClient.cameraEligible(), "Local projection must allow ISO");
    }

    public void observeZoom() {
        if (navigation != null) navigation.observeZoom();
    }

    public String advance() throws Exception {
        require(++ticks < 2600, "ISO timeout in stage " + stage);
        var frame = WorldCameraHooks.frame();
        var client = Minecraft.getMinecraft();
        if (stage == Stage.PREVIEW) {
            var rendered = MiaoVisonLiteRenderer.lastWorldRenderWitness();
            int distance = Minecraft.getMinecraft().gameSettings.renderDistanceChunks;
            int geometry = rendered == null || rendered.state != local.display() ? 0 : rendered.geometry;
            if (ticks % 100 == 0) System.out
                .println("GTMB_ISO geometry=" + geometry + "/" + rows.tagCount() + " renderDistance=" + distance);
            if (ticks < 100 || geometry != rows.tagCount() || rendered.lists == 0 || distance < 12) return null;
            receipt.addProperty("renderDistance", distance);
            receipt.addProperty("projectedGeometry", rendered.geometry);
            require(Arrays.equals(anchor, rendered.anchor()), "Incorrect starting placement");
            stage = Stage.OPEN;
            return "before";
        }
        if (stage == Stage.OPEN) {
            receipt.addProperty("syntheticRenderFocus", true);
            focus();
            originalYaw = client.thePlayer.rotationYaw;
            originalPitch = client.thePlayer.rotationPitch;
            camera.openFromKey();
            require(camera.active() && camera.transitioning(), "Missing animated ISO entry");
            opened = System.nanoTime();
            stage = Stage.RISE;
            return null;
        }
        if (stage == Stage.RISE) {
            require(camera.active() && camera.transitioning(), "Missed the in-flight ISO frame");
            require(
                camera.pickFrame() == null && (frame == null || !frame.pickReady()),
                "Placement accepted during ISO entry");
            if (frame == null || System.nanoTime() - opened < 300_000_000L) return null;
            observe(frame, "rise");
            stage = Stage.SETTLE;
            return "rise";
        }
        if (stage == Stage.SETTLE) {
            if (camera.transitioning() || frame == null || !frame.pickReady()) return null;
            var pose = frame.pose();
            if (Math.abs(pose.pitchDegrees() - 35.26439) > .001) return null;
            require(Math.abs(Math.IEEEremainder(pose.yawDegrees() - 45, 90)) < .001, "Not diagonal");
            settledScale = scale(frame);
            require(settledScale > 0 && settledScale <= 12, "Invalid fit scale");
            var center = frame.project(anchor[0] + 20.5, anchor[1] + 28.5, anchor[2] + 39.5);
            receipt.addProperty("showcaseCenterX", center.ndcX());
            receipt.addProperty("showcaseCenterY", center.ndcY());
            require(
                Math.abs(center.ndcX()) < .25 && Math.abs(center.ndcY()) < .30 && Math.abs(center.ndcZ()) <= 1,
                "Locked showcase outside center of ISO frame");
            observe(frame, "settled");
            settled = System.nanoTime();
            stage = Stage.HOLD;
            return "settled";
        }
        if (stage == Stage.HOLD) {
            if (System.nanoTime() - settled < 1_200_000_000L || frame == null) return null;
            returning = System.nanoTime();
            camera.closeFromKey();
            require(
                !camera.active() && camera.transitioning() && WorldCameraHooks.frame() == null,
                "ISO return must immediately release the lease and pick frame");
            stage = Stage.DESCEND;
            return null;
        }
        if (stage == Stage.DESCEND) {
            require(
                !camera.active() && camera.transitioning() && frame == null && camera.blocksWorldInput(),
                "Missing non-interactive ISO return");
            if (System.nanoTime() - returning < 250_000_000L) return null;
            receipt.addProperty("descentMs", (System.nanoTime() - opened) / 1_000_000L);
            stage = Stage.RESTORE;
            return "descent";
        }
        if (stage == Stage.RESTORE) {
            if (camera.transitioning() || WorldCameraHooks.orthographicActive()) return null;
            returned = System.nanoTime();
            receipt.addProperty("returnDurationMs", (returned - returning) / 1_000_000L);
            stage = Stage.END;
            return null;
        }
        if (stage == Stage.END) {
            if (System.nanoTime() - returned < 650_000_000L) return null;
            require(
                frame == null && !camera.active()
                    && !camera.blocksWorldInput()
                    && client.gameSettings.thirdPersonView == 0
                    && client.renderViewEntity == client.thePlayer
                    && Math.abs(client.thePlayer.rotationYaw - originalYaw) < .001
                    && Math.abs(client.thePlayer.rotationPitch - originalPitch) < .001,
                "First-person orientation was not restored");
            require(local.locked() && Arrays.equals(anchor, local.anchor()), "ISO return damaged the lock");
            receipt.addProperty("restoredYaw", originalYaw);
            receipt.addProperty("restoredPitch", originalPitch);
            stage = Stage.DIRECT;
            return "recorded";
        }
        if (stage == Stage.DIRECT) {
            camera.open();
            require(camera.active() && !camera.transitioning(), "Programmatic camera open animated");
            stage = Stage.NAVIGATE;
            return null;
        }
        if (stage == Stage.NAVIGATE) {
            require(!camera.transitioning(), "Delayed programmatic entry");
            if (frame == null || !frame.pickReady()) return null;
            if (navigation == null) {
                navigation = new HologramIsoNavigation(receipt, anchor, frame);
                return "navigation";
            }
            String shot = navigation.advance(frame);
            if ("navigated".equals(shot)) {
                navigation.close();
                navigation = null;
                stage = Stage.COMMANDS;
            }
            return shot;
        }
        if (stage == Stage.COMMANDS) {
            if (frame == null || !frame.pickReady()) return null;
            var pose = frame.pose();
            targetX = pose.anchorX() + 1;
            settledScale = scale(frame);
            camera.controls()
                .panWorld(1, 0, 0);
            camera.controls()
                .zoom(1.25);
            camera.controls()
                .rotate(-pose.yawDegrees(), 0);
            stage = Stage.NORTH;
            return null;
        }
        if (stage == Stage.NORTH) {
            if (frame == null || Math.abs(
                Math.IEEEremainder(
                    frame.pose()
                        .yawDegrees(),
                    360))
                > .001 || scale(frame) <= settledScale) return null;
            require(
                Math.abs(
                    frame.pose()
                        .anchorX() - targetX)
                    < .001 && scale(frame) > settledScale,
                "Pan / zoom failed");
            observe(frame, "north");
            nudge(anchor[2] - 1);
            camera.controls()
                .rotate(180, 0);
            stage = Stage.SOUTH;
            return null;
        }
        if (stage == Stage.SOUTH) {
            if (frame == null || Math.abs(
                Math.IEEEremainder(
                    frame.pose()
                        .yawDegrees() - 180,
                    360))
                > .001) return null;
            observe(frame, "south");
            nudge(anchor[2]);
            camera.close();
            require(!camera.active() && !camera.transitioning(), "Programmatic camera close animated");
            receipt.addProperty("directOpenCloseInstant", true);
            stage = Stage.OWNERS;
            return null;
        }
        if (stage == Stage.OWNERS) {
            if (!owners.advance(receipt)) return null;
            require(local.locked() && Arrays.equals(anchor, local.anchor()), "ISO exit damaged the lock");
            local.clear();
            HologramHatchDragProbe.verify(output.getParent());
            receipt.addProperty("hatchDrag", true);
            if (furnaceFailure != null) throw furnaceFailure;
            HologramShowcaseExport.writeAndInstall(rows, output);
            local.lock(anchor);
            require(local.locked() && local.display().nativeViewport != null, "Missing native cathedral");
            camera.open();
            stage = Stage.PANEL;
            return null;
        }
        if (stage == Stage.PANEL) {
            if (panel == null) {
                if (frame == null || !frame.pickReady() || !HologramDock.INSTANCE.visible()) return null;
                var info = new JsonObject();
                receipt.add("panel", info);
                panel = new HologramIsoPanelProbe(info, anchor);
                return null;
            }
            String shot = panel.advance(frame);
            if ("panelDone".equals(shot)) {
                panel.close();
                panel = null;
                stage = Stage.ADJUST;
            }
            return shot;
        }
        if (stage == Stage.ADJUST) {
            if (adjust == null) {
                var info = new JsonObject();
                receipt.add("adjust", info);
                adjust = new HologramIsoAdjustProbe(info);
                return "adjust";
            }
            String shot = adjust.advance(frame);
            if ("adjustDone".equals(shot)) {
                adjust.close();
                adjust = null;
                stage = Stage.REPEAT;
            }
            return shot;
        }
        if (stage == Stage.REPEAT) {
            if (repeat == null) {
                repeat = new HologramIsoRepeatProbe(receipt);
                return "repeat";
            }
            String shot = repeat.advance(frame);
            if ("repeatDone".equals(shot)) stage = Stage.FINISH;
            return shot;
        }
        return "done";
    }

    private void nudge(int expectedZ) throws Exception {
        HologramIsoNavigation.tap(HologramTestLabKey.Key.UP);
        require(Arrays.equals(local.anchor(), new int[] { anchor[0], anchor[1], expectedZ }), "ISO nudge direction");
    }

    private static double scale(CameraFrame frame) {
        return frame.scaledWidth() / (frame.projection()
            .halfWidth() * 2);
    }

    private void observe(CameraFrame frame, String label) {
        var pose = frame.pose();
        var row = new JsonObject();
        row.addProperty("ms", (System.nanoTime() - opened) / 1_000_000L);
        row.addProperty("yaw", pose.yawDegrees());
        row.addProperty("pitch", pose.pitchDegrees());
        row.addProperty("scale", scale(frame));
        row.addProperty("anchorY", pose.anchorY());
        receipt.add(label, row);
        System.out.println("GTMB_ISO " + label + " " + row);
    }

    @Override
    public void close() throws Exception {
        if (repeat != null) {
            repeat.close();
            repeat = null;
        }
        if (adjust != null) {
            adjust.close();
            adjust = null;
        }
        if (panel != null) {
            panel.close();
            panel = null;
        }
        if (rendering()) {
            Minecraft.getMinecraft().inGameHasFocus = originalFocus;
            renderOwner = null;
        }
        owners.close();
        if (survey != null) {
            survey.close();
            survey = null;
        }
        if (installed) {
            camera.close();
            local.clear();
            installed = false;
        }
        if (navigation != null) {
            navigation.close();
            navigation = null;
        }
    }
}
