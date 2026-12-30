// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import net.minecraft.nbt.NBTTagCompound;

/**
 * Two copies of the observed EBF planning geometry. Never instantiates live transport or touches its static active
 * owner.
 */
final class HologramEditorCutListLesson
    implements HologramCutStorageBrowserView.Selection, HologramCutStoragePreviewView {

    private final List<NBTTagCompound> directory = new ArrayList<>();
    private final Map<String, NBTTagCompound> examples = new LinkedHashMap<>();
    private HologramCutStorageBrowserView browser;
    private HologramEditorCutWorkspace workspace;
    private HologramCutRawPreviewSession renderer;
    private NBTTagCompound raw, dragCamera;
    private String selected = "", notice = "剪切练习 · 选择一条记录";
    private int refreshes;
    private boolean closed;
    private final Runnable place;
    private final BooleanSupplier canPlace;

    HologramEditorCutListLesson() {
        place = null;
        canPlace = () -> false;
        try {
            HologramState sample = new HologramState(HologramEditorTutorialSamples.planning(false));
            observedExample("tutorial-cut-a", "电力高炉 · 采集规划", 1, sample);
            observedExample("tutorial-cut-b", "电力高炉 · 同一规划副本", 2, sample);
        } catch (java.io.IOException error) {
            throw new IllegalStateException("电力高炉教学样例不可用", error);
        }
        select("tutorial-cut-a");
    }

    HologramEditorCutListLesson(NBTTagCompound retained, Runnable place, BooleanSupplier canPlace) {
        this.place = place;
        this.canPlace = canPlace;
        NBTTagCompound entry = (NBTTagCompound) retained.copy();
        entry.setString("id", "tutorial-retained-cut");
        entry.setLong("sequence", 1);
        directory.add((NBTTagCompound) entry.copy());
        examples.put("tutorial-retained-cut", entry);
        select("tutorial-retained-cut");
    }

    private void observedExample(String id, String name, long sequence, HologramState state) {
        NBTTagCompound entry = HologramEditorTutorialGeometry.raw(state);
        entry.setString("id", id);
        entry.setString("name", name);
        entry.setLong("sequence", sequence);
        directory.add((NBTTagCompound) entry.copy());
        examples.put(id, entry);
    }

    HologramEditorCutWorkspace prepareWorkspace(HologramUiModules ui) {
        if (closed) throw new IllegalStateException("A retired teaching cut list cannot reopen");
        if (workspace != null) return workspace;
        workspace = new HologramEditorCutWorkspace(ui, this, this, this::refresh, place, canPlace);
        workspace.build();
        browser = workspace.browser();
        return workspace;
    }

    public List<NBTTagCompound> entries() {
        return directory;
    }

    public String selected() {
        return selected;
    }

    public void select(String id) {
        if (closed || selected.equals(id) || !examples.containsKey(id)) return;
        if (renderer != null) renderer.release();
        selected = id;
        raw = (NBTTagCompound) examples.get(id)
            .copy();
        renderer = new HologramCutRawPreviewSession();
        renderer.update(raw);
    }

    public HologramCutRawPreviewSession renderer() {
        return renderer;
    }

    public NBTTagCompound raw() {
        return raw;
    }

    public String notice() {
        if (renderer != null && !renderer.diagnostics()
            .isEmpty()) return renderer.diagnostics()
                .get(0);
        return notice;
    }

    private void refresh() {
        if (closed) return;
        refreshes++;
        notice = "已刷新剪切列表";
    }

    void beginOrbit() {
        if (closed || browser == null) return;
        dragCamera = browser.camera.cameraState();
    }

    void orbit(float x, float y) {
        if (closed || dragCamera == null) return;
        browser.camera.restoreCamera(dragCamera);
        browser.camera.orbitBy(x, y);
    }

    NBTTagCompound snapshot() {
        NBTTagCompound state = new NBTTagCompound();
        state.setString("selected", selected);
        state.setInteger("refreshes", refreshes);
        state.setBoolean("closed", closed);
        state.setString("notice", notice);
        state.setInteger("rows", directory.size());
        state.setInteger(
            "cells",
            raw == null ? 0
                : raw.getTagList("cells", 10)
                    .tagCount());
        if (browser != null) {
            state.setTag("camera", browser.camera.cameraState());
            if (browser.list.isValid() && browser.list.getScrollData() != null) state.setInteger(
                "scroll",
                browser.list.getScrollData()
                    .getScroll());
        }
        return state;
    }

    void restore(NBTTagCompound state) {
        if (closed) throw new IllegalStateException("A retired teaching cut list cannot restore");
        select(state.getString("selected"));
        refreshes = state.getInteger("refreshes");
        closed = state.getBoolean("closed");
        notice = state.getString("notice");
        dragCamera = null;
        browser.setEnabled(!closed);
        browser.camera.restoreCamera(state.getCompoundTag("camera"));
        if (browser.list.isValid() && browser.list.getScrollData() != null) browser.list.getScrollData()
            .scrollTo(browser.list.getScrollArea(), state.getInteger("scroll"));
    }

    void close() {
        if (closed) return;
        closed = true;
        if (browser != null) browser.setEnabled(false);
        if (workspace != null) workspace.close();
        workspace = null;
        if (renderer != null) renderer.release();
        renderer = null;
        raw = null;
        dragCamera = null;
        if (browser != null) browser.camera.releaseTarget();
    }
}
