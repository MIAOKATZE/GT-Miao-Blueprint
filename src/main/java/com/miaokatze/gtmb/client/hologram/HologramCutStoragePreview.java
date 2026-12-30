// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.StatCollector;

/** The live browser draws the scoped appearance model for its accepted directory row. */
final class HologramCutStoragePreview implements HologramCutStoragePreviewView {

    private static HologramCutStoragePreview active;
    final HologramCutStoragePreviewState state = new HologramCutStoragePreviewState();
    private HologramCutRawPreviewSession renderer;
    private boolean visible = true;
    private final Object world = Minecraft.getMinecraft().theWorld;
    private final Object connection = Minecraft.getMinecraft()
        .getNetHandler();

    HologramCutStoragePreview() {
        if (active != null) active.close();
        active = this;
    }

    void select(String id) {
        String previous = state.selected();
        if (!state.select(id)) return;
        releaseRenderer();
        if (id.isEmpty()) HologramCutClient.INSTANCE.closeStorageModel(previous);
        else if (visible) HologramCutClient.INSTANCE.requestModel(id);
    }

    void visible(boolean value) {
        if (visible == value) return;
        visible = value;
        if (value) HologramCutClient.INSTANCE.requestModel(state.selected());
        else {
            releaseRenderer();
            HologramCutClient.INSTANCE.closeStorageModel(state.selected());
        }
    }

    void tick(boolean ignoredMayRequest) {
        Minecraft mc = Minecraft.getMinecraft();
        if (world == null || world != mc.theWorld || connection != mc.getNetHandler()) close();
    }

    /** Claim legacy browser IDs without reading their raw data or reusing their progress. */
    static boolean receive(NBTTagCompound reply) {
        return reply.getString("requestId")
            .startsWith(HologramCutStoragePreviewState.PREFIX);
    }

    void retry() {
        state.retry();
        HologramCutClient.INSTANCE.retryModel(state.selected());
    }

    @Override
    public HologramCutModel model() {
        return active == this && visible ? HologramCutClient.INSTANCE.model(state.selected()) : null;
    }

    public HologramCutRawPreviewSession renderer() {
        if (model() == null) {
            releaseRenderer();
            return null;
        }
        if (renderer == null) renderer = HologramCutRawPreview.newSession();
        return renderer;
    }

    public NBTTagCompound raw() {
        return null;
    }

    HologramProgress progress() {
        return null;
    }

    public String notice() {
        if (state.selected()
            .isEmpty()) return "";
        HologramCutClient.ClipBounds bounds = HologramCutClient.INSTANCE.clipboardBounds(state.selected());
        if (bounds == null) return text("unverified_bounds");
        if (model() != null) return bounds.sx + " × " + bounds.sy + " × " + bounds.sz;
        if (HologramCutClient.INSTANCE.modelTimedOut(state.selected())) return text("timeout");
        return format("bounds_only", bounds.sx, bounds.sy, bounds.sz);
    }

    void close() {
        String id = state.selected();
        state.close();
        releaseRenderer();
        if (active == this) {
            active = null;
            HologramCutClient.INSTANCE.closeStorageModel(id);
        }
    }

    private void releaseRenderer() {
        if (renderer == null) return;
        renderer.release();
        renderer = null;
    }

    static String selectedModelEntry() {
        return active == null || !active.visible ? "" : active.state.selected();
    }

    static void invalidate() {
        if (active != null) active.close();
    }

    /** An acknowledged directory can consume a row while a recipe viewer temporarily hides this panel. */
    static void directoryChanged(java.util.List<NBTTagCompound> summaries) {
        if (active == null || active.state.selected()
            .isEmpty()) return;
        for (NBTTagCompound summary : summaries) if (active.state.selected()
            .equals(summary.getString("id"))) return;
        active.select("");
    }

    static String text(String key) {
        return HologramClient.text("cut.storage." + key, key);
    }

    static String format(String key, Object... args) {
        return StatCollector.translateToLocalFormatted("gtmb.hologram.cut.storage." + key, args);
    }
}
