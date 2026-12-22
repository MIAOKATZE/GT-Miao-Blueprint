// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;
import net.minecraft.util.MathHelper;
import net.minecraft.util.Vec3;

import com.miaokatze.miaokatzecore.api.camera.CameraRay;
import com.miaokatze.miaokatzecore.client.camera.CameraOverlay;

/** Pick the pixels beneath the loose pointer. Turning the player afterwards never changes the accepted cell. */
final class HologramFieldCursor implements CameraOverlay {

    private static final HologramLocalPlacement LOCAL = HologramLocalPlacement.INSTANCE;
    private HologramState source;
    private HologramAdjustPick.Pick hit;
    private boolean site;
    private int px, py;
    private Vec3 target;
    private Object lock;

    @Override
    public boolean contains(int x, int y) {
        return HologramFieldScreen.open();
    }

    void reset() {
        hit = null;
        source = null;
        lock = null;
        target = null;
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
        if (button != 0 && button != 1 || Math.abs(x - px) > 3 || Math.abs(y - py) > 3 || hit == null) return;
        var witness = MiaoVisonLiteRenderer.lastWorldRenderWitness();
        if (witness == null || witness.state != source
            || witness.lists == 0
            || (site ? source != HologramIsoSite.retainedDisplay()
                : source != LOCAL.display() || !java.util.Arrays.equals(witness.anchor(), LOCAL.anchor())))
            return;
        if (!HologramProjectionInput.select(source, site, hit)) return;
        lock = site ? HologramIsoSite.get() : LOCAL.dockIdentity();
        if (site) target = Vec3.createVectorHelper(hit.x + .5, hit.y + .5, hit.z + .5);
        else {
            int[] pivot = HologramLocalPlacement.localPivot(source), anchor = LOCAL.anchor();
            var delta = LOCAL.previewPose()
                .apply(hit.x - pivot[0], hit.y - pivot[1], hit.z - pivot[2]);
            target = Vec3.createVectorHelper(
                anchor[0] - source.data.getInteger("x") + pivot[0] + delta[0] + .5,
                anchor[1] - source.data.getInteger("y") + pivot[1] + delta[1] + .5,
                anchor[2] - source.data.getInteger("z") + pivot[2] + delta[2] + .5);
        }
    }

    void track(Minecraft mc) {
        if (target == null) return;
        if (lock == null || lock != (site ? HologramIsoSite.get() : LOCAL.dockIdentity())
            || !site && !HologramIsoStructure.INSTANCE.active()) {
            target = null;
            return;
        }
        var player = mc.thePlayer;
        var eye = player.getPosition(1f);
        double dx = target.xCoord - eye.xCoord, dy = target.yCoord - eye.yCoord, dz = target.zCoord - eye.zCoord;
        if (dx * dx + dy * dy + dz * dz < .04) return;
        float yaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
        float pitch = (float) Math.toDegrees(Math.atan2(-dy, Math.hypot(dx, dz)));
        player.rotationYaw += approach(MathHelper.wrapAngleTo180_float(yaw - player.rotationYaw));
        player.rotationPitch += approach(pitch - player.rotationPitch);
    }

    static float approach(float diff) {
        return Math.abs(diff) < .3f ? diff : MathHelper.clamp_float(diff * .5f, -15f, 15f);
    }
}
