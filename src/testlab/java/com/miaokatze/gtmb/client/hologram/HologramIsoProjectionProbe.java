// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.nio.file.Path;
import java.util.Arrays;

import net.minecraft.client.Minecraft;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.google.gson.JsonObject;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;

/** Private integrated viaduct. Drive the production controls and observe the last presented Core frame. */
public final class HologramIsoProjectionProbe implements AutoCloseable {

    private static Thread renderOwner;
    private final HologramIsometricCamera camera = HologramIsometricCamera.INSTANCE;
    private final HologramLocalPlacement local = HologramLocalPlacement.INSTANCE;
    private final JsonObject receipt;
    private long opened, settled;
    private Path output;
    private NBTTagList rows;
    private int stage, ticks;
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

    public String advance() throws Exception {
        require(++ticks < 500, "ISO timeout in stage " + stage);
        var frame = WorldCameraHooks.frame();
        if (stage == 0) {
            var rendered = MiaoVisonLiteRenderer.lastWorldRenderWitness();
            if (ticks < 40 || rendered == null || rendered.state != local.display() || rendered.lists == 0) return null;
            require(Arrays.equals(anchor, rendered.anchor()), "Incorrect starting placement");
            stage++;
            return "before";
        }
        if (stage == 1) {
            receipt.addProperty("syntheticRenderFocus", true);
            renderOwner = Thread.currentThread();
            camera.open();
            require(camera.active() && camera.entering(), "Missing animated ISO entry");
            opened = System.nanoTime();
            stage++;
            return null;
        }
        if (stage == 2) {
            require(camera.active() && camera.entering(), "Missed the in-flight ISO frame");
            require(camera.pickFrame() == null, "Placement accepted during ISO entry");
            if (frame == null || System.nanoTime() - opened < 300_000_000L) return null;
            observe(frame, "rise");
            stage++;
            return "rise";
        }
        if (stage == 3) {
            if (camera.entering() || frame == null || !frame.pickReady()) return null;
            var pose = frame.pose();
            if (Math.abs(pose.pitchDegrees() - 35.26439) > .001) return null;
            require(Math.abs(Math.IEEEremainder(pose.yawDegrees() - 45, 90)) < .001, "Not diagonal");
            settledScale = scale(frame);
            require(settledScale > 0 && settledScale <= 12, "Invalid fit scale");
            var center = frame.project(anchor[0] + 16.5, anchor[1] + 12, anchor[2] + 6.5);
            receipt.addProperty("showcaseCenterX", center.ndcX());
            receipt.addProperty("showcaseCenterY", center.ndcY());
            require(
                Math.abs(center.ndcX()) < .25 && Math.abs(center.ndcY()) < .30 && Math.abs(center.ndcZ()) <= 1,
                "Locked showcase outside center of ISO frame");
            observe(frame, "settled");
            settled = System.nanoTime();
            stage++;
            return "settled";
        }
        if (stage == 4) {
            if (System.nanoTime() - settled < 1_500_000_000L || frame == null) return null;
            var pose = frame.pose();
            targetX = pose.anchorX() + 1;
            camera.controls()
                .panWorld(1, 0, 0);
            camera.controls()
                .zoom(1.25);
            camera.controls()
                .rotate(-pose.yawDegrees(), 0);
            stage++;
            return "recorded";
        }
        if (stage == 5) {
            if (frame == null || Math.abs(
                frame.pose()
                    .yawDegrees())
                > .001) return null;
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
            stage++;
            return null;
        }
        if (stage == 6) {
            if (frame == null || Math.abs(
                frame.pose()
                    .yawDegrees() - 180)
                > .001) return null;
            observe(frame, "south");
            nudge(anchor[2]);
            camera.close();
            stage++;
            return null;
        }
        if (stage == 7) {
            if (frame != null || camera.active() || WorldCameraHooks.orthographicActive()) return null;
            require(local.locked() && Arrays.equals(anchor, local.anchor()), "ISO exit damaged the lock");
            stage++;
            ticks = 0;
        }
        if (ticks < 10) return null;
        if (stage++ == 8) return "exit";
        HologramShowcaseExport.write(rows, output);
        if (furnaceFailure != null) throw furnaceFailure;
        return "done";
    }

    private void nudge(int expectedZ) throws Exception {
        var client = Minecraft.getMinecraft();
        boolean original = client.inGameHasFocus;
        try (var up = HologramTestLabKey.bind(HologramTestLabKey.Key.UP)) {
            client.inGameHasFocus = true;
            up.set(false);
            local.input(true, false);
            up.set(true);
            local.input(true, false);
            up.set(false);
            local.input(true, false);
        } finally {
            client.inGameHasFocus = original;
        }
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
    public void close() {
        renderOwner = null;
        if (installed) {
            camera.close();
            local.clear();
            installed = false;
        }
    }
}
