// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.function.LongConsumer;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.WorldServer;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.client.hologram.HologramDockFace.Action;
import com.miaokatze.gtmb.hologram.HologramMaterials;
import com.miaokatze.gtmb.hologram.HologramService;
import com.miaokatze.gtmb.hologram.TestLabCommonOps;
import com.miaokatze.miaokatzecore.api.camera.HeightSlice;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.CameraSettings.Automatic;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;
import com.miaokatze.miaokatzecore.client.camera.hud.CameraHudLayout;
import com.miaokatze.miaokatzecore.client.camera.hud.MinimapBounds;
import com.miaokatze.miaokatzecore.client.camera.slice.SliceBackend;
import com.miaokatze.miaokatzecore.client.camera.slice.SliceMeshes;
import com.miaokatze.miaokatzecore.testlab.LabWorldPolicy;

/** Optional chapter of the registered private ISO world. Never runs in a normal client. */
public final class HologramCutawayProbe implements AutoCloseable, LongConsumer {

    private final Minecraft mc = Minecraft.getMinecraft();
    private final HologramIsometricCamera camera = HologramIsometricCamera.INSTANCE;
    private final HologramLocalPlacement local = HologramLocalPlacement.INSTANCE;
    private final HologramProjectionLayers layers = HologramProjectionLayers.WORLD;
    private final MinimapBounds minimap = new MinimapBounds();
    private final boolean previousFocus = mc.inGameHasFocus;
    private final boolean factory = "1".equals(System.getenv("GTMB_TESTLAB_CUTAWAY_FACTORY"));
    private final JsonObject report;
    private final JsonArray frames = new JsonArray();
    private final UUID actor;
    private final long[] gaps = new long[4096];
    private int samples, turns;
    private long first, previous, initialSurveys, initialRebuilds, settledAt, scheduled = -1;
    private final int dimension, x, y, z;
    private static final int STAIRS = 10, ROOMS = 11, MOUTH = 12, FINISH = 13;
    private final boolean filming = "1".equals(System.getenv("GTMB_TESTLAB_MOTION"));
    private HologramMotionProbe motion;
    private final HologramNetherSurvey nether = new HologramNetherSurvey();
    private final List<Placed> fixture = new ArrayList<>();
    private volatile int request, built = -1;
    private int step;
    private long since = System.nanoTime(), builds, surveys;
    private HologramIsoPointer pointer;
    private HologramFieldReadback inset;
    private float oldYaw, oldPitch;
    private Class<?> engineering;
    private boolean factoryActive, factoryResumed;
    private HologramPlacementQueue.Spot spot;

    public HologramCutawayProbe(JsonObject receipt) throws Exception {
        require(
            "cutaway".equals(System.getenv("GTMB_TESTLAB_ISO_EDITOR_ONLY"))
                && "iso-projection".equals(System.getProperty("miaotest.host.profile"))
                && Boolean.getBoolean("miaotest.host.environment")
                && mc.isIntegratedServerRunning()
                && mc.currentScreen == null
                && HologramClient.projectorWorld(),
            "Private ISO case only");
        report = receipt;
        report.add("frames", frames);
        actor = UUID.fromString(System.getProperty("miaotest.host.actorUuid"));
        require(actor.equals(mc.thePlayer.getUniqueID()), "Unexpected client actor");
        dimension = mc.thePlayer.dimension;
        x = (int) Math.floor(mc.thePlayer.posX);
        y = (int) Math.floor(mc.thePlayer.boundingBox.minY);
        z = (int) Math.floor(mc.thePlayer.posZ);
        report.addProperty("origin", x + "/" + y + "/" + z);
        HologramIsoProjectionProbe.editFocus(true);
        pointer = new HologramIsoPointer(report);
        if (factory) engineering = Class.forName("com.miaokatze.gtswn.client.engineering.EngineeringModeController");
    }

    private static final class Placed {

        final int x, y, z;
        final Block block;

        Placed(int x, int y, int z, Block block) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.block = block;
        }
    }

    private void place(WorldServer w, int dx, int dy, int dz, Block block) {
        place(w, dx, dy, dz, block, 0);
    }

    private void place(WorldServer w, int dx, int dy, int dz, Block block, int meta) {
        int px = x + dx, py = y + dy, pz = z + dz;
        require(
            w.blockExists(px, py, pz) && w.getBlock(px, py, pz) == Blocks.air && w.getTileEntity(px, py, pz) == null,
            "Test site occupied " + px + "/" + py + "/" + pz);
        require(w.setBlock(px, py, pz, block, meta, 2), "Could not stage cutaway");
        fixture.add(new Placed(px, py, pz, block));
    }

    public void serverTick(boolean stopping) {
        if (!stopping && built == request || stopping && fixture.isEmpty() && !nether.away()) return;
        var server = MinecraftServer.getServer();
        var users = server.getConfigurationManager().playerEntityList;
        var world = server.worldServerForDimension(dimension);
        require(server.isSinglePlayer() && users.size() == 1 && LabWorldPolicy.owns(world), "Foreign fixture world");
        var player = (EntityPlayerMP) users.get(0);
        require(actor.equals(player.getUniqueID()) && !player.capabilities.isCreativeMode, "Lost private actor");
        if (stopping || request == HologramNetherSurvey.RETURN) {
            nether.back(player, world);
        } else if (request >= HologramNetherSurvey.LOW && request <= HologramNetherSurvey.WALK) {
            require(fixture.isEmpty(), "Restore the plot before leaving");
            if (nether.visit(request, player, world)) built = request;
            return;
        }
        require(player.worldObj == world, "Lost private world");
        if (stopping || request == 3 || request == 2 || request == ROOMS || request == MOUTH || request == FINISH) {
            for (int i = fixture.size() - 1; i >= 0; i--) {
                Placed p = fixture.get(i);
                if (!stopping && request == 2 && p.y != y + 6) continue;
                require(
                    world.getBlock(p.x, p.y, p.z) == p.block && world.getTileEntity(p.x, p.y, p.z) == null,
                    "Foreign change in fixture");
                require(world.setBlock(p.x, p.y, p.z, Blocks.air, 0, 2), "Failed to clear roof");
                fixture.remove(i);
            }
        }
        if (stopping) return;
        if (request == 0) {
            HologramService
                .initializeHeldProjectorIdentity(player, world, player.inventory.currentItem, player.getHeldItem());
            player.inventoryContainer.detectAndSendChanges();
        } else if (request == STAIRS || request == ROOMS) {
            require(filming && fixture.isEmpty(), "Unexpected motion scene");
            TestLabCommonOps.transfer(player, world, x - 9.5, y, z + .5);
            HologramMotionFixture
                .build(request == STAIRS, (a, b, c, block, meta) -> place(world, a, b, c, block, meta));
        } else if (request == MOUTH) {
            require(filming && fixture.isEmpty(), "Unexpected cliff scene");
            TestLabCommonOps.transfer(player, world, x - 9.5, y, z + .5);
            // Unlike the Nether, this control has open sky. Test both acquisition and release.
            for (int dx = -3; dx <= 17; dx++) for (int dz = -14; dz <= 14; dz++) {
                for (int dy = 7; dy <= 13; dy++)
                    place(world, dx, dy, dz, dy == 7 && dx == -3 ? Blocks.stonebrick : Blocks.stone);
                if (Math.abs(dz) == 6) for (int dy = 0; dy < 7; dy++)
                    place(world, dx, dy, dz, dy == 2 && (dx + 3) % 5 == 0 ? Blocks.glowstone : Blocks.stone);
            }
        } else if (request == FINISH) {
            TestLabCommonOps.transfer(player, world, x + .5, y, z + .5);
        } else if (request == 1) {
            for (int dx = -5; dx <= 12; dx++) for (int dz = -5; dz <= 5; dz++) {
                place(world, dx, 4, dz, dx > 5 ? Blocks.brick_block : Blocks.planks);
                if ((dx == -5 || dx == 5 || dx == 12) && (Math.abs(dz) == 5 || dx == 5))
                    for (int dy = 0; dy < 4; dy++) place(world, dx, dy, dz, dy == 2 ? Blocks.glowstone : Blocks.log);
            }
            for (int dx = -3; dx <= 3; dx++)
                place(world, dx, 0, 3, dx == 0 ? Blocks.crafting_table : Blocks.quartz_block);
        } else if (request == 5) {
            for (int dx = -5; dx < 5; dx++)
                for (int dz = -5; dz <= 5; dz++) place(world, dx, 6, dz, Blocks.brick_block);
        } else if (request == 2) {
            for (int dx = -17; dx <= 17; dx++) for (int dz = -17; dz <= 17; dz++)
                for (int dy = 8; dy <= 15; dy++) place(world, dx, dy, dz, Blocks.stone);
        } else if (request == 4) {
            for (int dx = -14; dx <= 8; dx++) for (int dz = -14; dz <= 8; dz++) place(world, dx, 9, dz, Blocks.planks);
        }
        built = request;
    }

    private CameraFrame frame() {
        return factoryActive ? WorldCameraHooks.frame() : camera.navigationFrame();
    }

    private String next(String shot) {
        if (shot != null) {
            var row = new JsonObject();
            row.addProperty("shot", shot);
            var f = frame();
            if (f != null) {
                row.addProperty("owner", f.ownerId());
                row.addProperty(
                    "manual",
                    f.requestedSlice()
                        .enabled());
                row.addProperty(
                    "policy",
                    WorldCameraHooks.settings()
                        .automatic()
                        .name());
                var cut = f.displayedSlice()
                    .cutaway();
                row.addProperty("windows", cut.size());
                row.addProperty("dimension", mc.thePlayer.dimension);
                row.addProperty(
                    "automatic",
                    f.displayedSlice()
                        .automatic());
                if (f.displayedSlice()
                    .hasUpper())
                    row.addProperty(
                        "upper",
                        f.displayedSlice()
                            .maximumY());
                row.addProperty("surveys", SliceBackend.automaticSurveys());
                row.addProperty("transform", f.transformRevision());
                row.addProperty(
                    "chunks",
                    mc.theWorld.getChunkProvider()
                        .getLoadedChunkCount());
                row.addProperty(
                    "mode",
                    layers.mode()
                        .name());
                row.addProperty("compilations", MiaoVisonLiteRenderer.nativeWorldMesh.compilations());
            }
            frames.add(row);
        }
        step++;
        since = System.nanoTime();
        return shot;
    }

    private void click() throws Exception {
        pointer.event(0, true, 0);
        require(WorldCameraHooks.pointerCaptured(), "Missed control " + step);
        pointer.event(0, false, 0);
        require(!WorldCameraHooks.pointerCaptured(), "Pointer leak " + step);
    }

    private void gear(CameraFrame frame) throws Exception {
        var bounds = CameraHudLayout.settingsBounds(
            frame.scaledWidth(),
            frame.scaledHeight(),
            minimap.sample(frame.scaledWidth(), frame.scaledHeight()));
        pointer.gui(frame, bounds.x() + bounds.width() / 2, bounds.y() + bounds.height() / 2);
        click();
    }

    // The factory sidebar consumes Forge events after Core has declined world navigation.
    private void factoryClick(CameraFrame f, int y) throws Exception {
        double scale = (double) Class.forName("com.miaokatze.gtswn.client.engineering.EngineeringHud")
            .getMethod("scale", int.class, int.class)
            .invoke(null, f.scaledWidth(), f.scaledHeight());
        pointer.gui(f, 150 * scale, y * scale);
        pointer.worldButton(true);
        pointer.worldButton(false);
        require(!WorldCameraHooks.pointerCaptured(), "Factory click leaked capture");
    }

    private void settingsClick(int px, int py) {
        var screen = (HologramSettingsScreen) mc.currentScreen;
        var area = screen.panel()
            .getArea();
        HologramMuiProbeInput.click(screen, area.x + px, area.y + py, 0);
    }

    private void project() {
        var blocks = new HologramShowcaseBlocks();
        for (int i = -3; i <= 3; i++) for (int j = -3; j <= 3; j++) {
            blocks.put(i, 0, j, "minecraft:stonebrick", 0);
            if (i >= 2 && j >= 2) blocks.put(i, 6, j, "minecraft:stained_glass", 3);
            else blocks.put(i, 6, j, "minecraft:quartz_block", 0);
            boolean pillar = Math.abs(i) == 3 && Math.abs(j) == 3;
            for (int k = 1; k < 6; k++) {
                if (pillar) blocks.put(i, k, j, "minecraft:iron_block", 0);
                if (Math.abs(i) <= 1 && Math.abs(j) <= 1 && k <= 3)
                    blocks.put(i, k, j, k == 3 ? "minecraft:gold_block" : "minecraft:lapis_block", 0);
            }
        }
        var data = new NBTTagCompound();
        data.setBoolean("virtual", true);
        data.setString("session", "cutaway-" + System.getProperty("miaotest.host.runId"));
        data.setLong("planRevision", 1);
        data.setInteger("dimension", dimension);
        data.setTag("cells", blocks.rows());
        var source = new HologramLibraryClient.DisplaySource("iso", "", null, null, "", "", "", "");
        source.state = new HologramState(data);
        local.install(HologramLibraryClient.INSTANCE, source);
        local.lock(new int[] { x - 5, y, z - 3 });
        spot = local.spot();
        camera.focusTarget();
    }

    private boolean has(CameraFrame frame, boolean roof) {
        var shown = frame.displayedSlice();
        return shown.automatic() && (roof ? shown.cutaway()
            .size() > 0 : shown.hasUpper());
    }

    private void composite(String field) throws ReflectiveOperationException {
        var surface = (HologramProjectionComposite) HologramFieldReadback.field(HologramWorldMesh.class, field)
            .get(MiaoVisonLiteRenderer.nativeWorldMesh);
        var out = new NBTTagCompound();
        surface.inspect(out);
        var result = new JsonObject();
        for (String key : new String[] { "PixelChecks", "TranslucentChecks", "PixelMismatches", "DepthCopyChecks",
            "DepthCopyMismatches", "SceneDepthChecks", "SceneDepthMismatches", "DepthCopyGlErrors",
            "VisibleBackgroundPixels" }) {
            long count = out.getLong("ghost" + key);
            result.addProperty(key, count);
            boolean zero = key.endsWith("Mismatches") || key.endsWith("Errors");
            require(
                zero ? count == 0 : count > 0,
                field + " " + key + "=" + count + " " + out.getString("ghostFailure"));
        }
        report.add(field + "Composite", result);
    }

    private void bluePick(CameraFrame f) {
        var at = local.anchor();
        var pixel = f.project(at[0] + .5, at[1] + 3.5, at[2] + .5);
        var ray = HologramAdjust.interval(
            f,
            (int) ((pixel.ndcX() + 1) * f.scaledWidth() / 2),
            (int) ((1 - pixel.ndcY()) * f.scaledHeight() / 2));
        var hit = HologramProjectionInput.pick(local.display(), false, ray);
        require(hit != null && hit.y == 3, "Upper ghost stole the active layer");
        require(spot.equals(local.spot()) && !local.submitting(), "Layer change mutated placement");
        require(
            MiaoVisonLiteRenderer.nativeWorldMesh.compilations() == builds && builds > 0,
            "Layer rebuilt native lists");
    }

    public void renderMotion(float partial) {
        if (motion != null) motion.render(partial);
    }

    @Override
    public void accept(long now) {
        if (motion != null) motion.observe(now);
        if (first == 0) return;
        if (previous != 0 && samples < gaps.length) gaps[samples++] = now - previous;
        previous = now;
    }

    // Same stationary and out-and-back yaw path, same scene and zoom. Never include screenshot I/O.
    private boolean measured(String name) {
        long now = System.nanoTime();
        if (first == 0) {
            // A full-screen cut schedules invisible boundary chunks too. Measure after that first drain.
            long count = SliceMeshes.scheduledRebuilds();
            if (scheduled != count) {
                scheduled = count;
                settledAt = now;
                return false;
            }
            if (now - settledAt < 500_000_000L) return false;
            begin(now);
            return false;
        }
        if (turns == 0) {
            if (now - first < 1_500_000_000L) return false;
            record(name + "Static");
            begin(now);
        }
        if (turns < 40) {
            camera.controls()
                .rotate(turns < 20 ? 2 : -2, 0);
            turns++;
            return false;
        }
        if (turns == 40) {
            record(name + "Turn");
            first = now;
            turns++;
            return false;
        }
        if (now - first < 850_000_000L) return false;
        first = 0;
        scheduled = -1;
        turns = 0;
        return true;
    }

    private void begin(long now) {
        samples = 0;
        previous = 0;
        initialSurveys = SliceBackend.automaticSurveys();
        initialRebuilds = SliceMeshes.scheduledRebuilds();
        first = now;
    }

    private void record(String name) {
        if (samples < 2) throw new IllegalStateException("No rendered frame intervals " + name);
        Arrays.sort(gaps, 0, samples);
        var row = new JsonObject();
        row.addProperty("frames", samples);
        row.addProperty("medianMs", gaps[(samples - 1) / 2] / 1e6);
        row.addProperty("p95Ms", gaps[(samples * 95 - 1) / 100] / 1e6);
        row.addProperty("surveys", SliceBackend.automaticSurveys() - initialSurveys);
        row.addProperty("scheduled", SliceMeshes.scheduledRebuilds() - initialRebuilds);
        row.addProperty("lastAffected", SliceMeshes.affectedSections());
        report.add(name, row);
    }

    public String advance() throws Exception {
        long ms = (System.nanoTime() - since) / 1_000_000L;
        if (ms > (filming || step >= 33 ? 120_000 : 32_000)) throw new IllegalStateException(
            "Cutaway step " + step
                + " stalled, world="
                + built
                + " active="
                + camera.active()
                + " gui="
                + mc.currentScreen
                + " frame="
                + frame()
                + " shots="
                + frames);
        if (filming) return advanceMotion(ms);
        if (ms < 650 || request != built) return null;
        if (step >= 33) return netherStep(ms);
        if (step >= 29) return insetStep();
        if (step == 0) {
            if (!HologramLibraryClient
                .canonicalProjectorId(HologramLibraryClient.projectorId(mc.thePlayer.getHeldItem()))) return null;
            camera.open();
            require(camera.active(), "Camera acquisition failed");
            return next(null);
        }
        if (step == 3 || step == 4) {
            require(mc.currentScreen instanceof HologramSettingsScreen && camera.active(), "Lost settings or camera");
            if (step == 3) return next("settings");
            settingsClick(40, 57);
            settingsClick(248, 143);
            settingsClick(54, 190);
            return next(null);
        }
        if (mc.currentScreen != null) return null;
        HologramIsoProjectionProbe.editFocus(true);
        if (step == 14 && !factoryActive) {
            if (camera.transitioning()) return null;
            if (!factory) {
                step = 18;
                request = 3;
                since = System.nanoTime();
                return null;
            }
            engineering.getMethod("open")
                .invoke(null);
            factoryActive = Boolean.TRUE.equals(
                engineering.getMethod("isActive")
                    .invoke(null));
            require(factoryActive, "Engineering view acquisition failed");
            since = System.nanoTime();
            return null;
        }
        if (step == 18) {
            if (mc.theWorld.getBlock(x, y + 4, z) != Blocks.air) return null;
            camera.open();
            return next(null);
        }
        var f = frame();
        if (f == null || !f.pickReady() || !factoryActive && !HologramDock.INSTANCE.visible()) return null;
        require(f.sliceSupported(), "No Angelica cutaway support " + f.sliceUnavailableReason());
        if (step == 1) {
            camera.controls()
                .resetView();
            camera.controls()
                .rotate(0, 20);
            camera.controls()
                .zoom(1.5);
            return next(null);
        }
        if (step == 2) {
            require(
                !f.displayedSlice()
                    .enabled(),
                "Open sky clipped");
            var shot = next("open");
            gear(f);
            return shot;
        }
        if (step == 5) {
            require(
                camera.settings()
                    .automatic() == Automatic.TERRAIN,
                "Automatic preference not applied");
            require(
                HologramMaterials.read(mc.thePlayer.getHeldItem()).recoveryDestination == 1,
                "Recovery not applied");
            request = 1;
            return next(null);
        }
        if (step == 6) {
            if (mc.theWorld.getBlock(x, y + 4, z) != Blocks.planks || ms < 1400) return null;
            require(
                !f.displayedSlice()
                    .enabled(),
                "Terrain policy removed house");
            var shot = next("house-solid");
            camera.applyVisibility(Automatic.TERRAIN_AND_ROOFS, false);
            return shot;
        }
        if (step == 7) {
            if (!has(f, true) || ms < 2000) return null;
            require(
                !has(f, false) && !f.requestedSlice()
                    .enabled(),
                "Thin roof misclassified");
            var cut = f.displayedSlice()
                .cutaway();
            require(
                cut.hides(x, y + 4, z) && !cut.hides(x + 7, y + 4, z)
                    && !cut.hides(x, y, z)
                    && !cut.hides(x + 5, y + 3, z),
                "Crossed wall or floor boundary");
            surveys = SliceBackend.automaticSurveys();
            return next("house-fade");
        }
        if (step == 8) {
            if (ms < 1050) return null;
            if (built == 5) {
                var cut = f.displayedSlice()
                    .cutaway();
                if (ms < 1800 || !cut.hides(x, y + 6, z)) return null;
                require(
                    cut.size() == 2 && !has(f, false) && cut.hides(x, y + 4, z),
                    "Separated roofs merged into rock");
                request = 2;
                return next("house-double");
            }
            report.addProperty("steadySurveys", SliceBackend.automaticSurveys() - surveys);
            report.addProperty("steadyTransform", f.transformRevision());
            report.addProperty(
                "steadyChunks",
                mc.theWorld.getChunkProvider()
                    .getLoadedChunkCount());
            require(SliceBackend.automaticSurveys() == surveys, "Roof survey never settled");
            request = 5;
            since = System.nanoTime();
            return null;
        }
        if (step == 9) {
            if (!has(f, true) || !has(f, false) || ms < 2000) return null;
            var slice = f.displayedSlice();
            require(
                slice.maximumY() == y + 8 && !slice.containsBlock(x + 1024, y + 8, z + 1024)
                    && slice.containsBlock(x + 1024, y + 7, z + 1024),
                "Terrain cut has a perimeter");
            if (!measured("automatic")) return null;
            var shot = next("combined");
            camera.applyVisibility(Automatic.OFF, false);
            return shot;
        }
        if (step == 10) {
            if (f.displayedSlice()
                .enabled()) return null;
            if (ms < 1600 || !measured("disabled")) return null;
            var shot = next("mountain-solid");
            camera.applyVisibility(Automatic.TERRAIN, false);
            return shot;
        }
        if (step == 11) {
            if (!has(f, false) || ms < 1350) return null;
            require(!has(f, true), "Basic mode faded a thin roof");
            var shot = next("mountain-clear");
            camera.controls()
                .requestSlice(HeightSlice.below(y + 4, 1));
            return shot;
        }
        if (step == 12) {
            if (!f.displayedSlice()
                .hasUpper() || ms < 1100) return null;
            require(
                f.displayedSlice()
                    .cutaway()
                    .size() == 0,
                "Manual did not supersede automatic");
            var shot = next("manual");
            camera.applyVisibility(Automatic.TERRAIN_AND_ROOFS, false);
            return shot;
        }
        if (step == 13) {
            if (!has(f, true) || !has(f, false)) return null;
            camera.close();
            return next(null);
        }
        if (step == 14) {
            if (!"gtswn:engineering".equals(f.ownerId()) || !has(f, false) || ms < 1400) return null;
            require(!has(f, true), "Factory cleared thin roof");
            require(HologramWorldGuide.lastRenderWitness() == null, "Projector guide covered the factory HUD");
            var shot = next("factory");
            gear(f);
            return shot;
        }
        if (step == 15) {
            factoryClick(f, 79);
            return next(null);
        }
        if (step == 16) {
            var shot = next("factory-settings");
            factoryClick(f, 108);
            return shot;
        }
        if (step == 17) {
            if (!factoryResumed) {
                if (f.displayedSlice()
                    .enabled()
                    || WorldCameraHooks.settings()
                        .automatic() != Automatic.OFF)
                    return null;
                factoryClick(f, 108);
                factoryResumed = true;
                since = System.nanoTime();
                return null;
            }
            if (!has(f, false) || WorldCameraHooks.settings()
                .automatic() != Automatic.TERRAIN) return null;
            report.addProperty("factoryToggled", true);
            gear(f);
            engineering.getMethod("close")
                .invoke(null);
            factoryActive = false;
            request = 3;
            return next(null);
        }
        if (step == 19) {
            project();
            return next(null);
        }
        if (step == 20) {
            if (HologramDock.INSTANCE.face().collapsed) {
                pointer.dockPoint(f, Action.FOLD);
                click();
                since = System.nanoTime();
                return null;
            }
            if (!HologramDock.INSTANCE.face().layers || ms < 1600) return null;
            camera.controls()
                .zoom(1.8);
            return next(null);
        }
        if (step == 21) {
            builds = MiaoVisonLiteRenderer.nativeWorldMesh.compilations();
            if (builds <= 0) return null;
            var shot = next("blueprint-all");
            var pt = pointer.dockPoint(f, Action.LAYER_RULER);
            pointer.event(0, true, 0);
            pointer.gui(f, pt[0] + 38, pt[1]);
            pointer.event(-1, false, 0);
            pointer.gui(f, pt[0], pt[1]);
            pointer.event(0, false, 0);
            require(layers.layer() == 3 && layers.mode() == HologramProjectionLayers.Mode.FADE, "Ruler release");
            pointer.event(-1, false, 120);
            require(layers.layer() == 4, "Wheel missed layer control");
            pointer.event(-1, false, -120);
            return shot;
        }
        if (step == 22) {
            composite("upper");
            bluePick(f);
            var shot = next("blueprint-fade");
            camera.controls()
                .requestSlice(HeightSlice.below(y + 2, 1));
            return shot;
        }
        if (step == 23) {
            if (!f.displayedSlice()
                .hasUpper()) return null;
            bluePick(f);
            var shot = next("blueprint-world-cut");
            pointer.dockPoint(f, Action.LAYER_MODE);
            click();
            return shot;
        }
        if (step == 24) {
            bluePick(f);
            require(layers.mode() == HologramProjectionLayers.Mode.SINGLE, "Expected single layer");
            var shot = next("blueprint-single");
            pointer.dockPoint(f, Action.LAYER_ALL);
            click();
            return shot;
        }
        if (step == 25) {
            require(
                layers.mode() == HologramProjectionLayers.Mode.ALL && f.requestedSlice()
                    .enabled(),
                "World layer changed");
            require(MiaoVisonLiteRenderer.nativeWorldMesh.compilations() == builds, "Restore recompiled");
            require(spot.equals(local.spot()), "Moved projection");
            camera.applyVisibility(Automatic.TERRAIN_AND_ROOFS, false);
            request = 4;
            return next("blueprint-world-all");
        }
        if (!has(f, true) || ms < 1000) return null;
        if (step == 26) {
            var shot = next("blueprint-auto-all");
            layers.seek(.5);
            return shot;
        }
        bluePick(f);
        if (step == 27) {
            var shot = next("blueprint-auto-fade");
            layers.cycle();
            return shot;
        }
        require(layers.mode() == HologramProjectionLayers.Mode.SINGLE, "Automatic changed blueprint layer");
        var shot = next("blueprint-auto-single");
        camera.close();
        request = 3;
        return shot;
    }

    private String insetStep() throws Exception {
        var player = mc.thePlayer;
        if (step == 29) {
            if (camera.transitioning() || mc.theWorld.getBlock(x, y + 9, z) != Blocks.air) return null;
            require(layers.mode() == HologramProjectionLayers.Mode.ALL, "ISO view leaked into first person");
            inset = new HologramFieldReadback();
            oldYaw = player.rotationYaw;
            oldPitch = player.rotationPitch;
            player.rotationYaw = player.prevRotationYaw = 121;
            player.rotationPitch = player.prevRotationPitch = -15;
            return next(null);
        }
        if (!inset.visible(local.display()) || !inset.settled(inset.sharedMini())) return null;
        var mini = (HologramMiniature) inset.sharedMini();
        if (step == 30) {
            var shot = next("inset-all");
            mini.layers.seek(.5);
            return shot;
        }
        var shown = (HologramProjectionLayers.View) HologramFieldReadback
            .field(HologramMiniature.class, "displayedLayers")
            .get(mini);
        if (step == 31) {
            composite("insetUpper");
            require(
                shown.relative == 3 && shown.fading && layers.mode() == HologramProjectionLayers.Mode.ALL,
                "Miniature fade leaked into world projection");
            var shot = next("inset-fade");
            mini.layers.cycle();
            return shot;
        }
        require(
            shown.relative == 3 && !shown.fading
                && layers.layer(local.display()) == Integer.MAX_VALUE
                && spot.equals(local.spot()),
            "Inset layer leaked into the main world");
        report.addProperty("insetIndependent", true);
        return next("inset-single");
    }

    private String advanceMotion(long ms) {
        if (request != built || mc.thePlayer == null || mc.currentScreen != null) return null;
        var player = mc.thePlayer;
        require(actor.equals(player.getUniqueID()), "Wrong motion actor");
        HologramIsoProjectionProbe.editFocus(true);
        if (step == 0) {
            if (ms < 700
                || !HologramLibraryClient.canonicalProjectorId(HologramLibraryClient.projectorId(player.getHeldItem())))
                return null;
            request = HologramNetherSurvey.WALK;
            return next(null);
        }
        if (request == HologramNetherSurvey.RETURN || request == FINISH) {
            if (player.dimension != dimension || !HologramClient.projectorWorld()
                || Math.abs(player.posX - x - .5) > .25
                || Math.abs(player.posZ - z - .5) > .25
                || ms < 900) return null;
            if (request == FINISH) {
                require(fixture.isEmpty() && !nether.away(), "Motion scene was not restored");
                report.addProperty("verified", true);
                return "done";
            }
            report.addProperty("netherReturned", true);
            request = STAIRS;
            step = 0;
            return next(null);
        }
        boolean cave = request == HologramNetherSurvey.WALK;
        if (step == 1) {
            int a = cave ? nether.walkX : x - 10, b = cave ? nether.walkZ : z;
            if (ms < 1000 || camera.transitioning()
                || !HologramClient.projectorWorld()
                || player.dimension != (cave ? -1 : dimension)
                || Math.abs(player.posX - a - .5) > .12
                || Math.abs(player.posZ - b - .5) > .12
                || !player.onGround) return null;
            if (!cave && mc.theWorld.getBlock(x, y + (request == STAIRS ? 9 : 7), z) == Blocks.air) return null;
            camera.open();
            camera.applyVisibility(Automatic.TERRAIN_AND_ROOFS, false);
            return next(null);
        }
        if (step == 2) {
            if (ms < 850 || frame() == null) return null;
            motion = cave ? new HologramMotionProbe("nether", nether.walkDX, nether.walkDZ, nether.walkLength, report)
                : new HologramMotionProbe(
                    request == STAIRS ? "stairs" : request == ROOMS ? "roofs" : "mouth",
                    1,
                    0,
                    20,
                    report);
            if (cave) {
                report.addProperty("low", nether.walkLow);
                report.addProperty("high", nether.walkHigh);
            }
            return next(null);
        }
        if (step == 3) {
            if (ms < (cave ? 5200 : 2500) || frame() == null) return null;
            require(
                frame().sliceSupported() && !frame().requestedSlice()
                    .enabled(),
                "Automatic slice required");
            motion.start();
            next(null);
            return "roll-" + motion.name;
        }
        if (step == 4) {
            if (!motion.move()) return null;
            motion = null;
            next(null);
            return "cut";
        }
        require(step == 5, "Motion state");
        if (ms < 300) return null;
        camera.close();
        request = cave ? HologramNetherSurvey.RETURN : request == STAIRS ? ROOMS : request == ROOMS ? MOUTH : FINISH;
        step = 0;
        return next(null);
    }

    private String netherStep(long ms) {
        var player = mc.thePlayer;
        if (mc.currentScreen != null || !actor.equals(player.getUniqueID())) return null;
        if (step == 33) {
            player.rotationYaw = player.prevRotationYaw = oldYaw;
            player.rotationPitch = player.prevRotationPitch = oldPitch;
            inset = null;
            local.clear();
            request = HologramNetherSurvey.LOW;
            return next(null);
        }
        if (step == 38 || step == 43) {
            camera.close();
            request = step == 38 ? HologramNetherSurvey.OPEN : HologramNetherSurvey.RETURN;
            return next(null);
        }
        if (step == 44) {
            if (player.dimension != dimension || !HologramClient.projectorWorld()) return null;
            require(Math.abs(player.posX - x - .5) < 1 && Math.abs(player.posZ - z - .5) < 1, "Return coordinates");
            report.addProperty("netherReturned", true);
            report.addProperty("verified", true);
            return "done";
        }
        boolean second = step >= 39;
        var s = nether.spot(second);
        if (player.dimension != -1 || mc.theWorld.provider.dimensionId != -1
            || Math.abs(player.posX - s.x - .5) > .1
            || Math.abs(player.posZ - s.z - .5) > .1
            || mc.theWorld.getBlock(s.x, s.y - 1, s.z) != Blocks.netherrack) return null;
        var name = second ? "nether-open" : "nether-low";
        HologramIsoProjectionProbe.editFocus(true);
        if (step == 34 || step == 39) {
            if (!HologramClient.projectorWorld() || camera.transitioning()) return null;
            require(player.inventory.currentItem == nether.slot, "Nether tool slot");
            report.addProperty(name, s.x + "/" + s.y + "/" + s.z + " clearance=" + s.clearance);
            camera.open();
            camera.applyVisibility(Automatic.OFF, false);
            return next(null);
        }
        var f = frame();
        if (f == null || !f.pickReady()) return null;
        require(
            f.sliceSupported() && !f.requestedSlice()
                .enabled(),
            "Nether requires an automatic camera");
        if (step == 35 || step == 40) {
            camera.controls()
                .resetView();
            camera.controls()
                .rotate(0, 20);
            camera.controls()
                .zoom(.8);
            return next(null);
        }
        if (step == 36 || step == 41) {
            if (f.displayedSlice()
                .enabled() || ms < 5500) return null;
            var shot = next(name + "-solid");
            camera.applyVisibility(Automatic.TERRAIN_AND_ROOFS, false);
            return shot;
        }
        if (!has(f, false) || ms < 4000) return null;
        var shown = f.displayedSlice();
        require(
            shown.maximumY() > s.y + 1 && shown.containsBlock(s.x, s.y - 1, s.z)
                && !shown.containsBlock(s.x + 200, shown.maximumY(), s.z + 200),
            "Incomplete Nether slice or player below cut");
        return next(name + "-clear");
    }

    @Override
    public void close() throws Exception {
        try {
            if (factoryActive) engineering.getMethod("close")
                .invoke(null);
            if (mc.currentScreen instanceof HologramSettingsScreen) mc.displayGuiScreen(null);
            if (inset != null && mc.thePlayer != null) {
                mc.thePlayer.rotationYaw = mc.thePlayer.prevRotationYaw = oldYaw;
                mc.thePlayer.rotationPitch = mc.thePlayer.prevRotationPitch = oldPitch;
            }
            camera.close();
            local.clear();
            if (pointer != null) pointer.close();
        } finally {
            HologramIsoProjectionProbe.editFocus(false);
            mc.inGameHasFocus = previousFocus;
        }
    }
}
