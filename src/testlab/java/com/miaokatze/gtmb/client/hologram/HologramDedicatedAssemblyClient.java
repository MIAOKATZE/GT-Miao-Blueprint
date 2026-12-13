// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.read;
import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;
import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.write;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.audio.ISound;
import net.minecraft.client.audio.SoundHandler;
import net.minecraft.init.Blocks;
import net.minecraft.util.ScreenShotHelper;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.hologram.HologramAnimationConfig;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Motion;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Operation;
import com.miaokatze.gtmb.hologram.HologramDedicatedAssemblyProbe;
import com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe;

/** Samples the actual world frame after the renderer and correlates its job with the outgoing wire. */
public final class HologramDedicatedAssemblyClient implements AutoCloseable {

    private static HologramDedicatedAssemblyClient live;
    private final Minecraft mc;
    private final Path output;
    private final String run;
    private final boolean hudBefore;
    private final boolean performanceOnly = "center-full".equals(System.getProperty("gtmb.testlab.dedicatedScenario"))
        && System.getProperty("gtmb.testlab.formedAction") == null;
    private final JsonArray shots = new JsonArray();
    private final JsonArray sounds = new JsonArray();
    private final JsonArray otherMovieSounds = new JsonArray();
    private final JsonObject movieCameras = new JsonObject();
    private final JsonArray sceneFrameGaps = new JsonArray();
    private long scenePrevious;
    private final Set<String> captured = new HashSet<>();
    private final Map<String, Landing> landings = new LinkedHashMap<>();
    private final ArrayList<Long> frameGaps = new ArrayList<>();
    private long sequence, previousFrame, frames, observedFrames, maximumParts;
    private long fieldFrames, postFrames, wakeFrames, floorFrames;
    private long areaLandingFrames, areaLandingGapFrames;
    private int activePeak, settleTicks, cameraTicks;
    private String role = "operator";
    private boolean areaReady, replayReady, done;
    private final boolean trace = HologramDedicatedAssemblyProbe.dev10()
        && System.getProperty("gtmb.testlab.motionTrace") != null;
    private final JsonArray handoff = new JsonArray();
    private HologramAssemblyMovie movie;
    private boolean cameraFixed;
    private final java.nio.FloatBuffer projection = org.lwjgl.BufferUtils.createFloatBuffer(16);
    private final java.nio.FloatBuffer modelview = org.lwjgl.BufferUtils.createFloatBuffer(16);
    private final java.nio.IntBuffer viewport = org.lwjgl.BufferUtils.createIntBuffer(16);
    private final java.nio.FloatBuffer projected = org.lwjgl.BufferUtils.createFloatBuffer(3);
    private double actualFov, markX, markY, markZ, pixelX, pixelY;

    public static boolean fixedDev10Camera() {
        return live != null && live.cameraFixed;
    }

    @cpw.mods.fml.common.eventhandler.SubscribeEvent(priority = cpw.mods.fml.common.eventhandler.EventPriority.HIGHEST)
    public void measureCamera(net.minecraftforge.client.event.RenderWorldLastEvent event) {
        if (!cameraFixed) return;
        projection.clear();
        modelview.clear();
        viewport.clear();
        projected.clear();
        org.lwjgl.opengl.GL11.glGetFloat(org.lwjgl.opengl.GL11.GL_PROJECTION_MATRIX, projection);
        org.lwjgl.opengl.GL11.glGetFloat(org.lwjgl.opengl.GL11.GL_MODELVIEW_MATRIX, modelview);
        org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_VIEWPORT, viewport);
        actualFov = Math.toDegrees(2 * Math.atan(1.0 / projection.get(5)));
        var eye = mc.renderViewEntity;
        float pt = event.partialTicks;
        double x = eye.lastTickPosX + (eye.posX - eye.lastTickPosX) * pt;
        double y = eye.lastTickPosY + (eye.posY - eye.lastTickPosY) * pt;
        double z = eye.lastTickPosZ + (eye.posZ - eye.lastTickPosZ) * pt;
        if (org.lwjgl.util.glu.GLU.gluProject(
            (float) (markX - x),
            (float) (markY - y),
            (float) (markZ - z),
            modelview,
            projection,
            viewport,
            projected)) {
            pixelX = projected.get(0);
            pixelY = mc.displayHeight - projected.get(1);
        }
    }

    private final float originalFov;

    private static final class Landing {

        private final String role;
        private long frames, gaps;

        private Landing(String role) {
            this.role = role;
        }
    }

    HologramDedicatedAssemblyClient(Minecraft mc, Path output, String run) {
        this.mc = mc;
        this.output = output;
        this.run = run;
        hudBefore = mc.gameSettings.hideGUI;
        originalFov = mc.gameSettings.fovSetting;
        require(
            HologramAnimationConfig.enabled() == HologramDedicatedAssemblyProbe.expected(),
            "Windows client did not load the selected animation configuration");
        live = this;
    }

    boolean advance(HologramAssemblyTrafficAudit traffic) throws Exception {
        if (done) return true;
        if (!areaReady && HologramDedicatedAssemblyProbe.area()) {
            var path = output.resolve("server-2.json");
            if (!Files.isRegularFile(path)) return false;
            var ready = read(path);
            check(ready);
            if (Math.abs(
                mc.thePlayer.posX - ready.get("x")
                    .getAsDouble())
                > .25
                || Math.abs(
                    mc.thePlayer.posZ - ready.get("z")
                        .getAsDouble())
                    > .25)
                return false;
            if (mc.theWorld.getBlock(
                ready.get("floorX")
                    .getAsInt(),
                ready.get("floorY")
                    .getAsInt(),
                ready.get("floorZ")
                    .getAsInt())
                != Blocks.stone || ++cameraTicks < 16) return false;
            if (HologramDedicatedAssemblyProbe.dev10()) {
                mc.gameSettings.fovSetting = 62;
                cameraFixed = true;
                markX = ready.get("originX")
                    .getAsDouble() - 2.5;
                markY = ready.get("originY")
                    .getAsDouble() + 4;
                markZ = ready.get("originZ")
                    .getAsDouble() + 13.5;
                net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(this);
                mc.gameSettings.hideGUI = true;
                if (Boolean.getBoolean("gtmb.testlab.captureMovie")) movie = new HologramAssemblyMovie(output);
            }
            areaReady = true;
            acknowledge("client-2.json");
        }
        if (!replayReady && Files.isRegularFile(output.resolve("server-89.json"))) {
            check(read(output.resolve("server-89.json")));
            if (mc.thePlayer.getHeldItem() == null && mc.currentScreen == null) {
                role = "observer-replay";
                replayReady = true;
                mc.gameSettings.hideGUI = true;
                acknowledge("client-89.json");
            }
        }
        var marker = output.resolve("server-90.json");
        if (!Files.isRegularFile(marker)) return false;
        check(read(marker));
        if (++settleTicks < 8) return false;
        done = true;
        var receipt = new JsonObject();
        receipt.addProperty("runId", run);
        receipt.addProperty("animationEnabled", HologramAnimationConfig.enabled());
        receipt.addProperty("frames", frames);
        if (trace) receipt.add("handoff", handoff);
        receipt.addProperty("effectFrames", observedFrames);
        receipt.addProperty("fieldFrames", fieldFrames);
        receipt.addProperty("postFrames", postFrames);
        receipt.addProperty("wakeFrames", wakeFrames);
        receipt.addProperty("floorFrames", floorFrames);
        receipt.addProperty("areaLandingFrames", areaLandingFrames);
        receipt.addProperty("areaLandingGapFrames", areaLandingGapFrames);
        var landingProof = new JsonObject();
        landings.forEach((job, landing) -> {
            var proof = new JsonObject();
            proof.addProperty("role", landing.role);
            proof.addProperty("frames", landing.frames);
            proof.addProperty("gaps", landing.gaps);
            landingProof.add(job, proof);
        });
        receipt.add("replacementLanding", landingProof);
        receipt.addProperty("activeGroupPeak", activePeak);
        receipt.addProperty("receivedPartsPeak", maximumParts);
        receipt.addProperty("receivedUniqueParts", HologramAssemblyAnimation.receivedParts());
        receipt.addProperty("receivedDuplicateParts", HologramAssemblyAnimation.duplicateParts());
        Collections.sort(frameGaps);
        receipt.addProperty("frameGapSamples", frameGaps.size());
        if (!frameGaps.isEmpty()) {
            receipt.addProperty("frameGapP95Nanos", frameGaps.get((int) Math.ceil(frameGaps.size() * .95) - 1));
            receipt.addProperty("frameGapMaxNanos", frameGaps.get(frameGaps.size() - 1));
        }
        receipt.add("screenshots", shots);
        receipt.add("sounds", sounds);
        if (movie != null) receipt.add("otherMovieSounds", otherMovieSounds);
        if (HologramDedicatedAssemblyProbe.dev10()) {
            receipt.add("sceneFrameGaps", sceneFrameGaps);
            receipt.add("movieCameras", movieCameras);
        }
        if (traffic != null) receipt.add("animationTraffic", traffic.receipt());
        write(output.resolve("client-90.json"), receipt);
        close();
        return true;
    }

    void frame() throws java.io.IOException {
        if (done || mc.theWorld == null || mc.thePlayer == null || mc.currentScreen != null) return;
        frames++;
        long now = System.nanoTime();
        if (movie != null) movie.frame(mc, role, now, actualFov, pixelX, pixelY);
        if (areaReady && HologramDedicatedAssemblyProbe.dev10()) {
            if (scenePrevious != 0 && "operator".equals(role)) {
                var sample = new JsonArray();
                sample.add(new com.google.gson.JsonPrimitive(mc.theWorld.getTotalWorldTime()));
                sample.add(new com.google.gson.JsonPrimitive(now - scenePrevious));
                sceneFrameGaps.add(sample);
            }
            scenePrevious = now;
        }
        var view = HologramAssemblyAnimation.lastDraw();
        if (view == null || view.sequence() == sequence) {
            previousFrame = now;
            return;
        }
        sequence = view.sequence();
        if (HologramDedicatedAssemblyProbe.dev10()) {
            var key = role + "/" + view.operation();
            if (!movieCameras.has(key)) {
                var pose = new JsonObject();
                pose.addProperty("x", mc.thePlayer.posX);
                pose.addProperty("y", mc.thePlayer.posY);
                pose.addProperty("z", mc.thePlayer.posZ);
                pose.addProperty("yaw", mc.thePlayer.rotationYaw);
                pose.addProperty("pitch", mc.thePlayer.rotationPitch);
                pose.addProperty("fov", mc.gameSettings.fovSetting);
                pose.addProperty("effectiveVerticalFov", actualFov);
                var projectionMatrix = new JsonArray();
                var modelviewMatrix = new JsonArray();
                for (int i = 0; i < 16; i++) {
                    projectionMatrix.add(new com.google.gson.JsonPrimitive(projection.get(i)));
                    modelviewMatrix.add(new com.google.gson.JsonPrimitive(modelview.get(i)));
                }
                pose.add("worldProjection", projectionMatrix);
                pose.add("worldModelview", modelviewMatrix);
                pose.addProperty("landmarkWorldX", markX);
                pose.addProperty("landmarkWorldY", markY);
                pose.addProperty("landmarkWorldZ", markZ);
                pose.addProperty("landmarkScreenX", pixelX);
                pose.addProperty("landmarkScreenY", pixelY);
                pose.addProperty("width", mc.displayWidth);
                pose.addProperty("height", mc.displayHeight);
                pose.addProperty("held", mc.thePlayer.getHeldItem() != null);
                movieCameras.add(key, pose);
            }
        }
        double age = view.ageTicks();
        boolean dropContact = view.motion() == Motion.DROP && age >= 0 && age <= 4;
        boolean towerDrop = view.motion() == Motion.DROP && view.operation() == Operation.REPLACE
            && "shape-tower".equals(HologramDedicatedConstructionProbe.formedAction());
        boolean landingGap = dropContact && view.landedBatches() == 0 && view.terrainReadyParts() == 0;
        if (dropContact && HologramDedicatedAssemblyProbe.area()) {
            areaLandingFrames++;
            if (landingGap) areaLandingGapFrames++;
        }
        if (dropContact && towerDrop) {
            var landing = landings.computeIfAbsent(
                view.job()
                    .toString(),
                ignored -> new Landing(role));
            landing.frames++;
            if (landingGap) landing.gaps++;
        }
        boolean visible = view.drawnBatches() > 0 || view.fieldFaces() > 0
            || view.standbyFaces() > 0
            || view.postApplied();
        if (visible) {
            if (previousFrame != 0) frameGaps.add(now - previousFrame);
            observedFrames++;
            if (view.fieldFaces() > 0 || view.standbyFaces() > 0) fieldFrames++;
            if (view.postApplied()) postFrames++;
            if (view.wakeFaces() > 0) wakeFrames++;
            if (view.floorFaces() > 0) floorFrames++;
            activePeak = Math.max(activePeak, view.activeGroups());
            maximumParts = Math.max(maximumParts, view.receivedParts());
        }
        if (trace && view.group() == 0 && age >= -4 && age <= 6) {
            var sample = new JsonObject();
            sample.addProperty("role", role);
            sample.addProperty(
                "job",
                view.job()
                    .toString());
            sample.addProperty(
                "operation",
                view.operation()
                    .name());
            sample.addProperty(
                "motion",
                view.motion()
                    .name());
            sample.addProperty("frame", frames);
            sample.addProperty("at", now);
            sample.addProperty("age", age);
            sample.addProperty("gap", landingGap);
            sample.addProperty("batches", view.drawnBatches());
            sample.addProperty("terrainReady", view.terrainReadyParts());
            sample.addProperty("landed", view.landedBatches());
            sample.addProperty("uploads", HologramAssemblyLanding.uploads());
            sample.addProperty("field", view.fieldFaces());
            sample.addProperty("wake", view.wakeFaces());
            sample.addProperty("post", view.postApplied());
            handoff.add(sample);
        }
        previousFrame = now;
        if (performanceOnly
            || HologramDedicatedAssemblyProbe.dev10()
                && (!trace || !"capture".equals(System.getProperty("gtmb.testlab.motionTrace")) || view.group() != 0)
            || !visible && !landingGap) return;
        String phase;
        if (age < -3) phase = "approach";
        else if (towerDrop && age < 0 && view.lift() > 0 && view.lift() <= 4 && view.drawnBatches() > 0)
            phase = "low-approach";
        else if (!towerDrop && age >= -1.6 && age <= -.2 && view.motion() == Motion.DROP && view.drawnBatches() > 0)
            phase = "low-approach";
        else if (age < 0 && view.drawnBatches() > 0) phase = "pre-contact";
        else if (landingGap) phase = "contact-gap";
        else if (age >= 0 && age <= 4 && view.postApplied()) phase = "contact";
        else if (age > 4 && view.drawnBatches() == 0 && (view.wakeFaces() > 0 || view.floorFaces() > 0))
            phase = age >= 20 ? "settling" : "field-afterglow";
        else return;
        String name = "assembly-" + role
            + "-"
            + view.operation()
                .name()
                .toLowerCase(Locale.ROOT)
            + "-"
            + view.motion()
                .name()
                .toLowerCase(Locale.ROOT)
            + "-"
            + view.job()
            + "-"
            + phase;
        if (!captured.add(name)) return;
        var camera = new JsonObject();
        camera.addProperty("x", mc.thePlayer.posX);
        camera.addProperty("y", mc.thePlayer.posY);
        camera.addProperty("z", mc.thePlayer.posZ);
        camera.addProperty("yaw", mc.thePlayer.rotationYaw);
        camera.addProperty("pitch", mc.thePlayer.rotationPitch);
        ScreenShotHelper
            .saveScreenshot(output.toFile(), name + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
        var shot = new JsonObject();
        shot.addProperty("role", role);
        shot.addProperty(
            "job",
            view.job()
                .toString());
        shot.addProperty(
            "operation",
            view.operation()
                .name());
        shot.addProperty(
            "motion",
            view.motion()
                .name());
        shot.addProperty("group", view.group());
        shot.addProperty("phase", phase);
        shot.addProperty("ageTicks", view.ageTicks());
        shot.addProperty("cells", view.cells());
        shot.addProperty("drawnBatches", view.drawnBatches());
        shot.addProperty("lift", view.lift());
        shot.addProperty("landedBatches", view.landedBatches());
        shot.addProperty("terrainReadyParts", view.terrainReadyParts());
        shot.addProperty("postApplied", view.postApplied());
        shot.addProperty("fieldFaces", view.fieldFaces());
        shot.addProperty("standbyFaces", view.standbyFaces());
        shot.addProperty("wakeFaces", view.wakeFaces());
        shot.addProperty("floorFaces", view.floorFaces());
        shot.addProperty("heldItem", mc.thePlayer.getHeldItem() != null);
        shot.addProperty("image", "screenshots/" + name + ".png");
        shot.add("camera", camera);
        shots.add(shot);
    }

    /** Actual SoundHandler input, before the private Testlab desktop applies mute or uses the sound device. */
    public static void soundAccepted(SoundHandler handler, ISound sound) {
        var fixture = live;
        if (fixture == null || fixture.done || fixture.mc.theWorld == null || sound == null) return;
        var location = sound.getPositionedSoundLocation();
        String name = location.getResourcePath();
        boolean assembly = "gtmb".equals(location.getResourceDomain())
            && (name.startsWith("assembly.charge") || name.startsWith("assembly.impact"));
        if (!assembly && fixture.movie == null) return;
        var event = new JsonObject();
        event.addProperty("role", fixture.role);
        event.addProperty("asset", assembly ? name : location.toString());
        event.addProperty("volume", sound.getVolume());
        event.addProperty("pitch", sound.getPitch());
        event.addProperty("nano", System.nanoTime());
        event.addProperty("registered", handler.getSound(location) != null);
        event.addProperty("worldTick", fixture.mc.theWorld.getTotalWorldTime());
        event.addProperty("x", sound.getXPosF());
        event.addProperty("y", sound.getYPosF());
        event.addProperty("z", sound.getZPosF());
        (assembly ? fixture.sounds : fixture.otherMovieSounds).add(event);
    }

    private void acknowledge(String name) throws Exception {
        var proof = new JsonObject();
        proof.addProperty("runId", run);
        proof.addProperty("spectatorEmptyHand", "observer-replay".equals(role) && mc.thePlayer.getHeldItem() == null);
        write(output.resolve(name), proof);
    }

    private void check(JsonObject value) {
        require(
            run.equals(
                value.get("runId")
                    .getAsString()),
            "Assembly marker belongs to another run");
    }

    @Override
    public void close() {
        if (cameraFixed) net.minecraftforge.common.MinecraftForge.EVENT_BUS.unregister(this);
        if (movie != null) movie.close();
        mc.gameSettings.fovSetting = originalFov;
        mc.gameSettings.hideGUI = hudBefore;
        if (live == this) live = null;
    }
}
