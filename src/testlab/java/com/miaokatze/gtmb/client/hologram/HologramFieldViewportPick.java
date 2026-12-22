// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.MovingObjectPosition;

import com.google.gson.JsonObject;

/** Positive control for the same physical mouse tested negatively inside the inset. No direct pick or edit calls. */
final class HologramFieldViewportPick implements AutoCloseable {

    private final Minecraft mc = Minecraft.getMinecraft();
    private final HologramIsoSite site;
    private final HologramState state;
    private final HologramFieldInput input;
    private final HologramFieldReadback read;
    private HologramFieldScreen panel;
    private final JsonObject row = new JsonObject();
    private final float yaw, pitch, prevYaw, prevPitch;
    private final MovingObjectPosition hit;
    private final Entity pointed;
    private final NBTTagCompound data;
    private final int slot, prior;
    private int rank = -1, x, y, z;
    private boolean queued, closed;

    HologramFieldViewportPick(HologramIsoSite site, HologramFieldInput input, HologramFieldReadback read) {
        this.site = site;
        this.state = site.displayed();
        this.input = input;
        this.read = read;
        var actor = mc.thePlayer;
        slot = actor.inventory.currentItem;
        yaw = actor.rotationYaw;
        pitch = actor.rotationPitch;
        prevYaw = actor.prevRotationYaw;
        prevPitch = actor.prevRotationPitch;
        hit = mc.objectMouseOver;
        pointed = mc.pointedEntity;
        data = (NBTTagCompound) state.data.copy();
        var selected = site.editor.selectedCell();
        prior = selected == null ? -1 : selected.index;
    }

    void open(int key) throws Exception {
        var actor = mc.thePlayer;
        var eye = actor.getPosition(1f);
        var geometry = new HologramRenderGeometry(state);
        // A faces east. Aim at an independently identified, in-reach front cell, not at the controller itself.
        for (int dy : new int[] { 3, 2, 1 }) for (int dz : new int[] { 1, -1, 0 }) {
            int cx = site.x, cy = site.y + dy, cz = site.z + dz;
            int candidate = geometry.ordinalAt(cx, cy, cz);
            if (candidate < 0 || candidate == prior || state.cells.get(candidate).anchor) continue;
            double dx = cx + .5 - eye.xCoord, h = cy + .5 - eye.yCoord, depth = cz + .5 - eye.zCoord;
            actor.prevRotationYaw = actor.rotationYaw = (float) Math.toDegrees(Math.atan2(-dx, depth));
            actor.prevRotationPitch = actor.rotationPitch = (float) Math
                .toDegrees(Math.atan2(-h, Math.hypot(dx, depth)));
            mc.entityRenderer.getMouseOver(1f);
            var ray = HologramProjectionInput.aim(mc, state, true);
            if (ray == null || ray.x != cx || ray.y != cy || ray.z != cz) continue;
            rank = candidate;
            x = cx;
            y = cy;
            z = cz;
            row.addProperty("distance", ray.distance);
            row.addProperty("priorRank", prior);
            row.addProperty("expectedRank", rank);
            row.addProperty("x", x);
            row.addProperty("y", y);
            row.addProperty("z", z);
            input.key(key, true); // The click follows only after the open panel has been rendered.
            return;
        }
        throw new IllegalStateException("No independently reachable front cell for the Field viewport click");
    }

    boolean ready() throws Exception {
        if (!read.foreground() || HologramIsoSite.get() != site || !read.presented(state)) return false;
        panel = read.owner();
        var selected = site.editor.selectedCell();
        require((selected == null ? -1 : selected.index) == prior, "Opening Field auto-selected the viewport target");
        // The real cursor's ray is computed while rendering, before its next mouse press.
        input.pointer(panel.width / 2, panel.height / 2, -1, false, 0);
        return true;
    }

    JsonObject click() throws Exception {
        var screen = panel;
        require(
            screen != null && read.foreground() && read.owner() == screen && site == HologramIsoSite.get(),
            "Field lost the original viewport/site");
        int px = screen.width / 2, py = screen.height / 2;
        require(
            !((HologramMiniature) read.mini()).contains(px, py) && !HologramDock.INSTANCE.contains(px, py),
            "Viewport click must be in clear central space, not a panel");
        if (!queued) {
            row.addProperty("mouseX", px);
            row.addProperty("mouseY", py);
            row.addProperty("screenWidth", screen.width);
            row.addProperty("screenHeight", screen.height);
            row.addProperty("pressNs", System.nanoTime());
            input.queueMask(px, py, "attack");
            queued = true;
            return null;
        }
        if (!input.maskDelivered("attack")) return null;
        var selected = site.editor.selectedCell();
        require(
            selected != null && selected.index == rank
                && selected.x == x
                && selected.y == y
                && selected.z == z
                && site.page == HologramIsoSite.Page.HATCH
                && site.displayed() == state
                && data.equals(state.data)
                && mc.thePlayer.inventory.currentItem == slot,
            "Transparent Field click missed its cell or edited the draft");
        row.addProperty("selectedRank", selected.index);
        row.addProperty("selectedSlot", slot);
        row.addProperty("drainedNs", System.nanoTime());
        input.click(px, py);
        require(
            read.foreground() && read.owner() == screen
                && site.editor.selectedCell() == null
                && site.displayed() == state
                && data.equals(state.data),
            "Second click did not clear only the selection");
        row.addProperty("deselectedInPlace", true);
        return row;
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        var actor = mc.thePlayer;
        actor.rotationYaw = yaw;
        actor.rotationPitch = pitch;
        actor.prevRotationYaw = prevYaw;
        actor.prevRotationPitch = prevPitch;
        mc.objectMouseOver = hit;
        mc.pointedEntity = pointed;
    }
}
