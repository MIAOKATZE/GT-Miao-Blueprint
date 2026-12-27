// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import net.minecraft.block.BlockSlab;
import net.minecraft.block.BlockStairs;
import net.minecraft.client.Minecraft;
import net.minecraft.util.Vec3;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.miaokatze.miaokatzecore.api.camera.CameraRay;
import com.miaokatze.miaokatzecore.api.camera.VoxelRay;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;
import com.miaokatze.miaokatzecore.client.camera.slice.SliceBackend;
import com.miaokatze.miaokatzecore.client.camera.slice.SliceMeshes;

/** Real client physics, native camera controls and observations from the displayed frame only. */
final class HologramMotionProbe {

    final String name;
    private final Minecraft mc = Minecraft.getMinecraft();
    private final HologramIsometricCamera camera = HologramIsometricCamera.INSTANCE;
    private final int dx, dz, length;
    private final double startX, startZ, foot, heading;
    private final JsonArray samples = new JsonArray();
    private final JsonObject result = new JsonObject();
    private int part, ticks, elapsed;
    private boolean rolling;
    private double anchorX, anchorY, anchorZ, yaw = 45, pitch = 35.264389682754654;
    private double px, py, pz;
    private double peak;

    HologramMotionProbe(String name, int dx, int dz, int length, JsonObject editor) {
        this.name = name;
        this.dx = dx;
        this.dz = dz;
        this.length = length;
        heading = Math.toDegrees(Math.atan2(dz, dx));
        var p = mc.thePlayer;
        startX = anchorX = p.posX;
        startZ = anchorZ = p.posZ;
        foot = p.boundingBox.minY;
        anchorY = p.posY - (p.yOffset - 1.62F);
        camera.controls()
            .resetView();
        camera.controls()
            .zoom("nether".equals(name) ? 1.28 : 1.68);
        result.addProperty("dx", dx);
        result.addProperty("dz", dz);
        result.addProperty("length", length);
        result.addProperty("dimension", p.dimension);
        result.addProperty("foot", foot);
        result.add("samples", samples);
        editor.add(name, result);
    }

    void start() {
        rolling = true;
    }

    private double along(double x, double z) {
        return dx * (x - startX) + dz * (z - startZ);
    }

    boolean move() {
        var player = mc.thePlayer;
        double s = along(player.posX, player.posZ);
        require(
            camera.active() && player.isEntityAlive() && ++elapsed < 535,
            "Motion stalled: " + name + " part=" + part + " s=" + s + " foot=" + player.boundingBox.minY);
        require(
            Math.abs((player.posX - startX) * dz - (player.posZ - startZ) * dx) < .3
                && Math.abs(player.boundingBox.minY - foot) < 5,
            "Player left the test path");
        peak = Math.max(peak, player.boundingBox.minY - foot);
        int wait = part == 0 ? 24 : part == 2 ? 44 : part == 4 ? 76 : 32;
        double target = part == 1 ? length : part == 3 ? length * .5 : 0;
        double speed = 0;
        if ((part & 1) == 0 ? ++ticks >= wait : Math.abs(s - target) < .025) {
            ticks = 0;
            part++;
        } else if ((part & 1) == 1) {
            speed = Math.max(-.17, Math.min(.17, target - s));
        }
        // The production ISO view captures WASD. Supply horizontal velocity only. Vertical movement,
        // gravity, stairs, collisions, position packets and limb animation remain vanilla.
        player.motionX = dx * speed;
        player.motionZ = dz * speed;
        if (speed != 0) player.rotationYaw = (float) (heading + (speed > 0 ? -90 : 90));
        if (part < 7) return false;
        require(
            Math.abs(s) < .08 && Math.abs(player.boundingBox.minY - foot) < .08 && samples.size() > 120,
            "Incomplete return");
        require("stairs".equals(name) ? Math.abs(peak - 4) < .1 : peak < .1, "Wrong route height " + peak);
        result.addProperty("peak", peak);
        result.addProperty("ticks", elapsed);
        result.addProperty("returned", true);
        return true;
    }

    private static double ease(double v) {
        double u = Math.max(0, Math.min(1, v));
        return u * u * (3 - 2 * u);
    }

    void render(float partial) {
        var p = mc.thePlayer;
        px = p.lastTickPosX + (p.posX - p.lastTickPosX) * partial;
        pz = p.lastTickPosZ + (p.posZ - p.lastTickPosZ) * partial;
        py = p.lastTickPosY + (p.posY - p.lastTickPosY) * partial - p.yOffset;
        double a = along(px, pz);
        double angle = 26, tilt = "nether".equals(name) ? 57 : 59;
        if (part == 2) angle -= 63 * ease((ticks + partial - 5) / 33);
        if (part == 3) angle = -37 + 65 * ease(2 * (1 - a / length));
        if (part == 4) {
            double u = ease((ticks + partial - 8) / 58);
            angle = 28 + 119 * u;
            tilt += 26 * Math.sin(Math.PI * u);
        }
        if (part == 5) {
            double u = ease(1 - 2 * a / length);
            angle = 147 - 121 * u;
            if ("roofs".equals(name)) tilt += 29 * Math.sin(Math.PI * u);
        }
        double b = foot + 1.6 + (py - foot) * .56;
        var controls = camera.controls();
        controls.panWorld(px - anchorX, b - anchorY, pz - anchorZ);
        controls.rotate(heading + angle - yaw, tilt - pitch);
        yaw = heading + angle;
        pitch = tilt;
        anchorX = px;
        anchorY = b;
        anchorZ = pz;
    }

    private static Vec3 vec(CameraRay ray, double t) {
        return Vec3.createVectorHelper(
            ray.originX() + ray.directionX() * t,
            ray.originY() + ray.directionY() * t,
            ray.originZ() + ray.directionZ() * t);
    }

    // Independent LOS check, starting at the interpolated subject. Do not classify transparent
    // glass as a wall. Test actual stair/slab collision faces rather than using a full cube.
    private int obstruction(CameraFrame f, double y) {
        var w = mc.theWorld;
        var basis = f.basis();
        var ray = new CameraRay(px, y, pz, -basis.forwardX(), -basis.forwardY(), -basis.forwardZ());
        var slice = f.displayedSlice();
        double high = slice.hasUpper() ? slice.maximumY() : w.getHeight();
        if (high <= y) return -1;
        var hit = VoxelRay.<Integer>trace(
            ray,
            0,
            Math.min(160, (high - y) / ray.directionY()),
            w::blockExists,
            (x, b, z, from, to) -> {
                if (!slice.containsBlock(x, b, z)) return null;
                var block = w.getBlock(x, b, z);
                if (block.isOpaqueCube()) return b + 1;
                if ((block instanceof BlockStairs || block instanceof BlockSlab)
                    && block.collisionRayTrace(w, x, b, z, vec(ray, from - 1e-6), vec(ray, to + 1e-6)) != null)
                    return 1001 + b;
                return null;
            });
        if (!hit.available) return -2;
        return hit.hit == null ? 0 : hit.hit;
    }

    void observe(long now) {
        if (!rolling) return;
        var f = WorldCameraHooks.frame();
        require(
            f != null && f.sliceSupported()
                && !f.requestedSlice()
                    .enabled(),
            "Missing automatic camera");
        var cut = f.displayedSlice();
        var point = f.basis()
            .project(f.projection(), px, py + 1, pz);
        require(Math.abs(point.ndcX()) < .5 && Math.abs(point.ndcY()) < .65, "Subject out of view");
        var row = new JsonArray();
        row.add(new JsonPrimitive(now));
        row.add(new JsonPrimitive(part));
        row.add(new JsonPrimitive(Math.round(along(px, pz) * 1000)));
        row.add(new JsonPrimitive(Math.round((mc.thePlayer.boundingBox.minY - foot) * 1000)));
        row.add(
            new JsonPrimitive(
                Math.round(
                    f.pose()
                        .yawDegrees() * 10)));
        row.add(
            new JsonPrimitive(
                Math.round(
                    f.pose()
                        .pitchDegrees() * 10)));
        row.add(new JsonPrimitive(cut.hasUpper() ? cut.maximumY() : -1));
        row.add(
            new JsonPrimitive(
                cut.cutaway()
                    .size()));
        row.add(
            new JsonPrimitive(
                cut.cutaway()
                    .hashCode()));
        row.add(new JsonPrimitive(obstruction(f, py + 1.55)));
        row.add(new JsonPrimitive(obstruction(f, py + .85)));
        row.add(new JsonPrimitive(SliceBackend.automaticSurveys()));
        row.add(new JsonPrimitive(SliceMeshes.scheduledRebuilds()));
        row.add(new JsonPrimitive(f.sliceRevision()));
        row.add(new JsonPrimitive((int) Math.floor(mc.thePlayer.boundingBox.minY) + 1));
        row.add(new JsonPrimitive(Math.round((py - foot) * 1000)));
        samples.add(row);
    }
}
