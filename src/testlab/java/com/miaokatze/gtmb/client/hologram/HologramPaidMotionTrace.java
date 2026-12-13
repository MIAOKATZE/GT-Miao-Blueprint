// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.nio.file.Path;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.util.ScreenShotHelper;

import org.lwjgl.opengl.Display;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Motion;

/**
 * Opt-in render-END witnesses. A submitted draw is not proof of coverage in the viewport; inspect capture separately.
 */
public final class HologramPaidMotionTrace {

    private static HologramPaidMotionTrace active;
    private final boolean overhead = "overhead".equals(System.getProperty("gtmb.testlab.motionTrace"));
    private final boolean capture = overhead || "capture".equals(System.getProperty("gtmb.testlab.motionTrace"));
    private net.minecraft.entity.Entity camera;
    private float pitch, previousPitch;
    private boolean lookingUp;
    private final JsonObject summary = new JsonObject();
    private final JsonArray timeline = new JsonArray(), phases = new JsonArray();
    private long last, worst, sequence;
    private int count, prefix, authoritative, free, still;
    private boolean contact;
    private int fallbackPeak, waitingPeak;
    private boolean drained;
    private final it.unimi.dsi.fastutil.longs.LongArrayList gaps = new it.unimi.dsi.fastutil.longs.LongArrayList();
    private int nativeFrames, firstReceipt = -1, lastLanding = -1;
    private UUID request, job;
    private double progress;

    static void arm() {
        camera(null, false);
        active = System.getProperty("gtmb.testlab.motionTrace") == null ? null : new HologramPaidMotionTrace();
    }

    public static void draw(UUID request, UUID job, double progress) {
        if (active == null) return;
        active.request = request;
        active.job = job;
        active.progress = progress;
    }

    public static void phase(UUID request, String name, long at) {
        if (active == null) return;
        JsonObject event = new JsonObject();
        event.addProperty("request", String.valueOf(request));
        event.addProperty("phase", name);
        event.addProperty("at", at);
        active.phases.add(event);
    }

    // Separate picture-only run: point the render camera at the high hull for the first ten frames.
    // Restore before any receipt, tick or assembly checks. Never count this view as a normal timing sample.
    static void camera(Minecraft mc, boolean start) {
        var t = active;
        if (t == null || !t.overhead) return;
        if (t.camera != null) {
            t.camera.rotationPitch = t.pitch;
            t.camera.prevRotationPitch = t.previousPitch;
            t.camera = null;
        }
        if (!start) return;
        t.lookingUp = t.count < 10 && mc.currentScreen == null && mc.renderViewEntity != null;
        if (t.lookingUp) {
            var lens = t.camera = mc.renderViewEntity;
            t.pitch = lens.rotationPitch;
            t.previousPitch = lens.prevRotationPitch;
            lens.rotationPitch = lens.prevRotationPitch = -85;
        }
    }

    static void frame(Minecraft mc, Path output, long clickedAt) {
        if (active != null) active.observe(mc, output, clickedAt);
    }

    private void observe(Minecraft mc, Path output, long clickedAt) {
        long now = System.nanoTime();
        worst = Math.max(worst, now - (last == 0 ? clickedAt : last));
        if (last > 0) gaps.add(now - last);
        last = now;
        count++;
        boolean world = mc.currentScreen == null && mc.theWorld != null && Display.isVisible();
        var view = HologramAssemblyAnimation.lastDraw();
        boolean fresh = view != null && view.sequence() != sequence;
        if (fresh) sequence = view.sequence();
        boolean moving = progress > 0 && world;
        if (moving) prefix++;
        boolean visible = fresh && world && (view.drawnBatches() > 0 || view.fieldFaces() > 0);
        if (visible) authoritative++;
        if (world) free++;
        boolean impact = visible && view.ageTicks() >= 0 && !contact;
        contact |= impact;
        if (moving || fresh) still = 0;
        else if (world && contact) still++;
        boolean released = world && contact
            && !HologramAssemblyAnimation.rendering()
            && !HologramAssemblyMask.hasLightSnapshots()
            && !HologramAssemblyLight.active();
        int fallbacks = HologramAssemblyAnimation.fallbackPieces();
        int waiting = HologramAssemblyLanding.waitingSections();
        fallbackPeak = Math.max(fallbackPeak, fallbacks);
        waitingPeak = Math.max(waitingPeak, waiting);
        nativeFrames = released && waiting == 0 ? nativeFrames + 1 : 0;
        if (fresh && view.terrainReadyParts() > 0 && firstReceipt < 0) firstReceipt = count;
        if (fresh && view.landedBatches() > 0) lastLanding = count;
        boolean photograph = capture
            && (moving && (prefix <= 2 || overhead && count == 10) || visible && authoritative == 1
                || impact
                || nativeFrames == 3);
        if (count <= 10 || moving && prefix <= 3
            || visible && authoritative <= 3
            || impact
            || still == 3
            || nativeFrames == 3
            || count == firstReceipt
            || fresh && view.ageTicks() >= -1 && view.ageTicks() <= 1 && view.group() == 0) {
            var row = new JsonObject();
            row.addProperty("frame", count);
            if (overhead) row.addProperty("overhead", lookingUp);
            row.addProperty("nativeQuiet", nativeFrames);
            row.addProperty("fallbacks", fallbacks);
            row.addProperty("waiting", waiting);
            row.addProperty("uploads", HologramAssemblyLanding.uploads());
            row.addProperty("worldTick", mc.theWorld == null ? -1 : mc.theWorld.getTotalWorldTime());
            row.addProperty("world", world);
            row.addProperty("visible", Display.isVisible());
            row.addProperty("active", Display.isActive());
            row.addProperty(
                "screen",
                mc.currentScreen == null ? ""
                    : mc.currentScreen.getClass()
                        .getSimpleName());
            row.addProperty("elapsedNanos", now - clickedAt);
            if (progress > 0) {
                row.addProperty("advance", progress);
                row.addProperty("lift", HologramAssemblyAnimation.lift(-28 + progress, Motion.DROP));
            }
            if (fresh) {
                row.addProperty(
                    "authority",
                    view.job()
                        .toString());
                row.addProperty("group", view.group());
                row.addProperty("age", view.ageTicks());
                row.addProperty("geometry", view.drawnBatches());
                row.addProperty("field", view.fieldFaces());
                row.addProperty("terrainReady", view.terrainReadyParts());
                row.addProperty("landed", view.landedBatches());
            }
            if (photograph) {
                String name = "paid-motion-" + count + ".png";
                ScreenShotHelper
                    .saveScreenshot(output.toFile(), name, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
                row.addProperty("capture", name);
                row.addProperty("captureNanos", System.nanoTime() - now);
            }
            timeline.add(row);
            if (nativeFrames == 3 && !drained) {
                var marker = new JsonObject();
                marker.addProperty("runId", System.getProperty("miaotest.host.runId"));
                marker.addProperty("request", String.valueOf(request));
                marker.addProperty("job", String.valueOf(job));
                marker.add("frame", row);
                try {
                    com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe
                        .write(output.resolve("client-88.json"), marker);
                } catch (Exception error) {
                    throw new IllegalStateException("Native landing witness could not be written", error);
                }
                drained = true;
            }
        }
        progress = 0;
    }

    static boolean nativeDrained() {
        return active != null && active.drained && active.nativeFrames >= 3;
    }

    static void finish(JsonObject result, long clickedAt) {
        camera(null, false);
        var t = active;
        active = null;
        if (t == null) return;
        var r = t.summary;
        r.addProperty("capture", t.capture);
        r.addProperty("overhead", t.overhead);
        r.addProperty("clickedAt", clickedAt);
        r.addProperty("request", String.valueOf(t.request));
        r.addProperty("job", String.valueOf(t.job));
        r.addProperty("frames", t.count);
        r.addProperty("worldFrames", t.free);
        r.addProperty("prefixFrames", t.prefix);
        r.addProperty("authorityFrames", t.authoritative);
        r.addProperty("contact", t.contact);
        r.addProperty("quietFrames", t.still);
        r.addProperty("nativeQuietFrames", t.nativeFrames);
        r.addProperty("firstTerrainReadyFrame", t.firstReceipt);
        r.addProperty("lastLandingFrame", t.lastLanding);
        r.addProperty("worstGapNanos", t.worst);
        r.addProperty("maxFallbacks", t.fallbackPeak);
        r.addProperty("maxWaiting", t.waitingPeak);
        long[] gaps = t.gaps.toLongArray();
        java.util.Arrays.sort(gaps);
        r.addProperty("frameIntervals", gaps.length);
        if (gaps.length > 0) {
            r.addProperty("gapP50", gaps[(gaps.length - 1) / 2]);
            r.addProperty("gapP95", gaps[(int) Math.ceil(gaps.length * .95) - 1]);
            r.addProperty("gapMax", gaps[gaps.length - 1]);
        }
        r.add("timeline", t.timeline);
        r.add("phases", t.phases);
        result.add("motion", r);
    }
}
