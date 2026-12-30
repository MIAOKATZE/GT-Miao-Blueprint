// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.MathHelper;
import net.minecraft.util.Vec3;

import com.miaokatze.miaokatzecore.api.camera.CameraRay;
import com.miaokatze.miaokatzecore.client.camera.CameraOverlay;
import com.miaokatze.miaokatzecore.client.camera.CameraSmoothing;

/** Pick the pixels beneath the loose pointer. Turning the player afterwards never changes the accepted cell. */
final class HologramFieldCursor implements CameraOverlay {

    private static final HologramLocalPlacement LOCAL = HologramLocalPlacement.INSTANCE;
    private static final double HALF_LIFE = .060; // seconds
    private HologramState source;
    private HologramAdjustPick.Pick hit;
    private boolean site;
    final HologramProjectionInput.Stroke stroke = new HologramProjectionInput.Stroke();
    private int px, py;
    private boolean trackingSite, rightDown, turning;
    private int lastX, lastY;
    private HologramState downSource;
    private HologramAdjustPick.Pick downHit;
    private Object downLock;
    private long frameNanos;
    private Vec3 target;
    private Object lock;
    // A local lock with no target waits for this exact displayed projection's queued pick to finish.
    private HologramState localProjection;

    @Override
    public boolean contains(int x, int y) {
        return HologramFieldScreen.open();
    }

    void reset() {
        stroke.cancel();
        hit = null;
        source = null;
        stopTracking();
        endDrag();
    }

    void update(Minecraft mc, HologramState state, int x, int y, CameraRay ray) {
        hit = null;
        source = state;
        px = x;
        py = y;
        site = HologramIsoSite.retainedDisplay() == state;
        if (ray == null || mc.playerController == null
            || (site ? HologramIsoSite.get() == null : state != LOCAL.display() || !LOCAL.carried() || !LOCAL.locked()))
            return;
        double reach = mc.playerController.getBlockReachDistance();
        var origin = Vec3.createVectorHelper(ray.originX(), ray.originY(), ray.originZ());
        var end = origin.addVector(ray.directionX() * reach, ray.directionY() * reach, ray.directionZ() * reach);
        var wall = mc.theWorld.rayTraceBlocks(origin, end);
        double obstacle = wall == null || wall.hitVec == null ? Double.POSITIVE_INFINITY
            : wall.hitVec.distanceTo(Vec3.createVectorHelper(ray.originX(), ray.originY(), ray.originZ()));
        hit = HologramProjectionInput.pick(state, site, ray, reach, obstacle);
    }

    HologramAdjustPick.Pick hover(HologramState state) {
        return source == state ? hit : null;
    }

    @Override
    public void press(int x, int y, int button) {
        if (button == 1) {
            rightDown = true;
            turning = false;
            lastX = x;
            lastY = y;
            downHit = witnessed(x, y) ? hit : null;
            downSource = source;
            downLock = downHit == null ? null : identity(site);
        } else if (button == 0) {
            HologramChoicePanel.INSTANCE.blur();
            if (!witnessed(x, y)) return;
            var player = Minecraft.getMinecraft().thePlayer;
            if (!stroke.begin(
                source,
                site,
                hit,
                x,
                y,
                Math.PI - Math.toRadians(player.rotationYaw),
                Math.toRadians(player.rotationPitch))) select();
        }
    }

    private boolean witnessed(int x, int y) {
        if (hit == null || Math.abs(x - px) > 3 || Math.abs(y - py) > 3) return false;
        var witness = MiaoVisonLiteRenderer.lastWorldRenderWitness();
        return witness != null && witness.state == source
            && witness.lists != 0
            && (site ? source == HologramIsoSite.retainedDisplay()
                : source == LOCAL.display() && java.util.Arrays.equals(witness.anchor(), LOCAL.anchor()));
    }

    private void select() {
        if (HologramProjectionInput.select(source, site, hit)) follow(source, site, hit);
    }

    private static Object identity(boolean site) {
        return site ? HologramIsoSite.get() : LOCAL.dockIdentity();
    }

    /** Both the world pointer and the inset call this after their own pick has been accepted. */
    void follow(HologramState state, boolean site, HologramAdjustPick.Pick picked) {
        var owner = site ? HologramIsoSite.get() : null;
        if (state == null || picked == null) return;
        if (site) {
            var displayed = owner == null ? null : owner.displayed();
            if (displayed == null || displayed != state && !displayed.follows(state)) return;
            state = displayed;
        } else if (state != LOCAL.display() || !LOCAL.locked()) return;
        stopTracking();
        trackingSite = site;
        frameNanos = System.nanoTime();
        if (site) {
            var selection = owner.editor.selection();
            target = target(picked, selection == null ? null : selection.cells, state, null);
            if (target != null) lock = owner;
        } else {
            localProjection = state;
            lock = LOCAL.dockIdentity();
            resolveIfReady();
        }
    }

    private void resolveIfReady() {
        var editor = HologramIsoStructure.INSTANCE;
        var selection = editor.selection();
        if (selection != null && editor.ready()) resolveLocal(editor.state(), selection);
    }

    /** Resolve once, after the declaration restored its selection and applied the queued click. */
    void resolveLocal(HologramState declaration, HologramControllerSelection selection) {
        if (localProjection == null || target != null || selection == null || declaration == null) return;
        int[] anchor = sameLocalLock() ? LOCAL.anchor() : null;
        if (anchor != null)
            target = target(null, selection.cells, declaration, HologramWorldMesh.position(localProjection, anchor));
        if (target == null) stopTracking(); // Empty is final, not another pending pick.
    }

    private boolean sameLocalLock() {
        return localProjection == LOCAL.display() && LOCAL.locked() && lock == LOCAL.dockIdentity();
    }

    static Vec3 target(HologramAdjustPick.Pick picked, HologramSelection selection, HologramState selectedState,
        MiaoVisonLiteRenderer.WorldTransform transform) {
        double x, y, z;
        if (selection == null) {
            x = picked.x + .5;
            y = picked.y + .5;
            z = picked.z + .5;
        } else {
            var center = selection.center(selectedState);
            if (center == null) return null; // Ctrl can remove the last cell; don't follow the deselected hit.
            x = center.x;
            y = center.y;
            z = center.z;
            if (transform != null) {
                // Local preview vertices are controller offsets; the editor center includes its capture origin.
                x -= selectedState.data.getInteger("x");
                y -= selectedState.data.getInteger("y");
                z -= selectedState.data.getInteger("z");
            }
        }
        if (transform == null) return Vec3.createVectorHelper(x, y, z);
        x -= transform.pivot[0] + .5;
        y -= transform.pivot[1] + .5;
        z -= transform.pivot[2] + .5;
        // Same rigid transform as the drawn mesh, without rounding a fractional multi-selection to a cell.
        int[] a = transform.pose.apply(1, 0, 0), b = transform.pose.apply(0, 1, 0), c = transform.pose.apply(0, 0, 1);
        return Vec3.createVectorHelper(
            transform.x + .5 + x * a[0] + y * b[0] + z * c[0],
            transform.y + .5 + x * a[1] + y * b[1] + z * c[1],
            transform.z + .5 + x * a[2] + y * b[2] + z * c[2]);
    }

    void track(Minecraft mc, float partialTicks) {
        if (lock == null) return;
        if (mc.thePlayer == null || (trackingSite ? lock != HologramIsoSite.get()
            : !sameLocalLock() || !HologramIsoStructure.INSTANCE.active())) {
            stopTracking();
            return;
        }
        long now = System.nanoTime();
        if (target == null) resolveIfReady();
        if (target != null) lookAt(mc.thePlayer, partialTicks, (now - frameNanos) * 1e-9, target);
        frameNanos = now;
    }

    static void lookAt(EntityPlayer player, float partialTicks, double dt, Vec3 point) {
        // Forge's player override already includes the vanilla eye-height adjustment.
        Vec3 eye = player.getPosition(partialTicks);
        double dx = point.xCoord - eye.xCoord, dy = point.yCoord - eye.yCoord, dz = point.zCoord - eye.zCoord;
        if (dx * dx + dy * dy + dz * dz < .04) return;
        // The renderer interpolates the endpoints literally. Keep them on the same turn across +/-180.
        float delta = player.rotationYaw - player.prevRotationYaw;
        if (Math.abs(delta) > 180) player.prevRotationYaw = player.rotationYaw - MathHelper.wrapAngleTo180_float(delta);
        float yaw = player.prevRotationYaw + (player.rotationYaw - player.prevRotationYaw) * partialTicks;
        float pitch = player.prevRotationPitch + (player.rotationPitch - player.prevRotationPitch) * partialTicks;
        float wantYaw = dx == 0 && dz == 0 ? yaw : (float) Math.toDegrees(Math.atan2(-dx, dz));
        float wantPitch = (float) Math.toDegrees(Math.atan2(-dy, Math.hypot(dx, dz)));
        float turn = CameraSmoothing.approachAngle(yaw, wantYaw, dt, HALF_LIFE) - yaw;
        float tilt = CameraSmoothing.approach(pitch, wantPitch, dt, HALF_LIFE) - pitch;
        // Like vanilla mouse look, advance both interpolation endpoints and retain its pitch clamp.
        player.setAngles(turn / .15f, -tilt / .15f);
    }

    @Override
    public void drag(int x, int y) {
        stroke.move(x, y);
        if (!rightDown) return;
        int dx = x - lastX, dy = y - lastY;
        if (dx == 0 && dy == 0) return;
        if (!turning) {
            if (Math.hypot(dx, dy) <= 3) return;
            turning = true;
            stopTracking();
        }
        lastX = x;
        lastY = y;
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.currentScreen == null) {
            cancel();
            return;
        }
        float sensitivity = mc.gameSettings.mouseSensitivity * .6f + .2f;
        float gain = sensitivity * sensitivity * sensitivity * 8f;
        mc.thePlayer.setAngles(
            dx * gain * mc.displayWidth / mc.currentScreen.width,
            dy * gain * mc.displayHeight / mc.currentScreen.height * (mc.gameSettings.invertMouse ? 1 : -1));
    }

    @Override
    public void release(int x, int y, int button) {
        if (button == 0) {
            stroke.finish(x, y);
            return;
        }
        if (button != 1 || !rightDown) return;
        drag(x, y); // A fast release may carry the last (or only) movement sample.
        boolean click = !turning && downHit != null
            && hit != null
            && downSource == source
            && downLock != null
            && downLock == identity(site)
            && downHit.x == hit.x
            && downHit.y == hit.y
            && downHit.z == hit.z
            && witnessed(x, y);
        endDrag();
        if (click && !HologramProjectionInput.restoreHatch(hit)) select();
    }

    private void stopTracking() {
        target = null;
        lock = null;
        localProjection = null;
    }

    private void endDrag() {
        rightDown = turning = false;
        downHit = null;
        downSource = null;
        downLock = null;
    }

    @Override
    public void cancel() {
        reset();
    }
}
