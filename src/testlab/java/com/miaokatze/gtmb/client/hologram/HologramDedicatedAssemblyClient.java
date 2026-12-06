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
    private final Set<String> captured = new HashSet<>();
    private final Map<String, Landing> landings = new LinkedHashMap<>();
    private final ArrayList<Long> frameGaps = new ArrayList<>();
    private long sequence, previousFrame, frames, observedFrames, maximumParts;
    private long fieldFrames, postFrames, wakeFrames, floorFrames;
    private long areaLandingFrames, areaLandingGapFrames;
    private int activePeak, settleTicks, cameraTicks;
    private String role = "operator";
    private boolean areaReady, replayReady, done;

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
        require(
            HologramAnimationConfig.enabled() == HologramDedicatedAssemblyProbe.expected(),
            "Windows client did not load the selected animation configuration");
        live = this;
    }

    boolean advance() throws Exception {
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
        write(output.resolve("client-90.json"), receipt);
        close();
        return true;
    }

    void frame() {
        if (done || mc.theWorld == null || mc.thePlayer == null || mc.currentScreen != null) return;
        frames++;
        long now = System.nanoTime();
        var view = HologramAssemblyAnimation.lastDraw();
        if (view == null || view.sequence() == sequence) {
            previousFrame = now;
            return;
        }
        sequence = view.sequence();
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
        previousFrame = now;
        if (performanceOnly || !visible && !landingGap) return;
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
        if (!"gtmb".equals(location.getResourceDomain())) return;
        String name = location.getResourcePath();
        if (!name.startsWith("assembly.charge") && !name.startsWith("assembly.impact")) return;
        var event = new JsonObject();
        event.addProperty("role", fixture.role);
        event.addProperty("asset", name);
        event.addProperty("registered", handler.getSound(location) != null);
        event.addProperty("worldTick", fixture.mc.theWorld.getTotalWorldTime());
        event.addProperty("x", sound.getXPosF());
        event.addProperty("y", sound.getYPosF());
        event.addProperty("z", sound.getZPosF());
        fixture.sounds.add(event);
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
        mc.gameSettings.hideGUI = hudBefore;
        if (live == this) live = null;
    }
}
