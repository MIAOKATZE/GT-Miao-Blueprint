// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.world.IWorldAccess;
import net.minecraft.world.World;

import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;

/** One camera lease. Changes invalidate the survey; a stationary scene only has a pending deadline. */
final class HologramAutoSlice implements IWorldAccess {

    private World world;
    private long transform = Long.MIN_VALUE, nextSurvey;
    private Object subject;
    private HologramPreviewPose pose;
    private int x, y, z, plane;
    private int[] cutBox;
    private double[] bounds;
    private boolean dirty = true;
    private final Decision decision = new Decision();

    void detach() {
        if (world != null) world.removeWorldAccess(this);
        world = null;
    }

    /** -1 means no change. Never sample the clipped pick ray or treat a mesh revision as new terrain. */
    int update(CameraFrame frame, World level, int current, long now) {
        if (world != level) {
            detach();
            world = level;
            world.addWorldAccess(this);
            dirty = true;
        }
        if (transform != frame.transformRevision() || plane != HologramClient.cameraPlaneY()) {
            transform = frame.transformRevision();
            plane = HologramClient.cameraPlaneY();
            dirty = true;
        }
        var local = HologramLocalPlacement.INSTANCE;
        var display = local.heldPreview(net.minecraft.client.Minecraft.getMinecraft());
        var site = HologramIsoSite.retainedDisplay();
        var cut = HologramCutClient.INSTANCE;
        var box = cut.cameraContext() ? cut.presentedBox() : null;
        Object next = display != null ? display : site != null ? site : HologramClient.localAreaRenderSelection();
        if (next == null) next = cut.cameraContext() ? cut.dockIdentity() : HologramClient.state;
        int[] at = display == null ? null : local.presentedAnchor();
        if (display != null && at == null) return -1;
        if (subject != next || !java.util.Arrays.equals(box, cutBox)
            || at != null && (x != at[0] || y != at[1] || z != at[2] || pose != local.previewPose())) {
            subject = next;
            cutBox = box;
            if (at != null) {
                x = at[0];
                y = at[1];
                z = at[2];
                pose = local.previewPose();
            }
            dirty = true;
        }
        if (dirty) {
            if (now - nextSurvey < 0 && nextSurvey != 0) return -1;
            dirty = false;
            nextSurvey = now + 100_000_000L;
            bounds = at != null ? HologramAdjustPick.bounds(display, at, pose)
                : box != null ? HologramCameraFocus.box(box) : HologramClient.focusBounds();
            if (bounds == null) {
                double cx = frame.pose()
                    .anchorX(),
                    cz = frame.pose()
                        .anchorZ();
                double cy = plane < 0 ? Math.floor(
                    frame.pose()
                        .anchorY())
                    : plane;
                bounds = new double[] { cx - 1, cy, cz - 1, cx + 1, cy + 1, cz + 1 };
            }
            int ceiling = HologramOcclusion.ceiling(frame, world, bounds, current > 0);
            decision.observe(ceiling, current, Math.max(plane + 1, (int) Math.ceil(bounds[4])), now);
        }
        return decision.poll(now);
    }

    static final class Decision {

        private int pending = -1;
        private long due;

        void observe(int proposed, int current, int protectedTop, long now) {
            if (proposed > 0 && proposed < protectedTop) proposed = 0;
            // A new target that crosses an old cut must become visible immediately, even beside unloaded terrain.
            if (current > 0 && current < protectedTop) {
                pending = Math.max(0, proposed);
                due = now;
            } else if (proposed < 0 || proposed == current) {
                pending = -1;
            } else if (proposed != pending) {
                pending = proposed;
                due = now + (proposed == 0 ? 400_000_000L : 200_000_000L);
            }
        }

        int poll(long now) {
            if (pending < 0 || now - due < 0) return -1;
            int result = pending;
            pending = -1;
            return result;
        }
    }

    @Override
    public void markBlockForUpdate(int x, int y, int z) {
        markBlockRangeForRenderUpdate(x, y, z, x, y, z);
    }

    @Override
    public void markBlockForRenderUpdate(int x, int y, int z) {
        markBlockForUpdate(x, y, z);
    }

    @Override
    public void markBlockRangeForRenderUpdate(int x0, int y0, int z0, int x1, int y1, int z1) {
        if (dirty || bounds == null) return;
        int radius = HologramOcclusion.RANGE + 2;
        dirty = y1 >= bounds[4] - 1 && y0 <= bounds[4] + radius
            && x1 >= bounds[0] - radius
            && x0 <= bounds[3] + radius
            && z1 >= bounds[2] - radius
            && z0 <= bounds[5] + radius;
    }

    @Override
    public void playSound(String name, double x, double y, double z, float gain, float pitch) {}

    @Override
    public void playSoundToNearExcept(EntityPlayer player, String name, double x, double y, double z, float gain,
        float pitch) {}

    @Override
    public void spawnParticle(String name, double x, double y, double z, double vx, double vy, double vz) {}

    @Override
    public void onEntityCreate(Entity entity) {}

    @Override
    public void onEntityDestroy(Entity entity) {}

    @Override
    public void playRecord(String name, int x, int y, int z) {}

    @Override
    public void broadcastSound(int kind, int x, int y, int z, int data) {}

    @Override
    public void playAuxSFX(EntityPlayer player, int kind, int x, int y, int z, int data) {}

    @Override
    public void destroyBlockPartially(int id, int x, int y, int z, int stage) {}

    @Override
    public void onStaticEntitiesChanged() {}
}
