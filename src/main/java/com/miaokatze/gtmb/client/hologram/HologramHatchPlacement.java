// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.hologram.HologramStockNativeWire;

import gregtech.api.metatileentity.implementations.MTEHatch;
import gregtech.common.blocks.ItemMachines;

/** Owns the temporary right-dock selection and the draft sent to the existing structure renderer. */
final class HologramHatchPlacement implements HologramHatchPlacementDraft.Acceptance {

    private final HologramUiModules ui;
    private HologramHatchPlacementDraft draft;
    private HologramHatchDrag drag;
    private List<ItemStack> models = Collections.emptyList();
    private BitSet compatible = new BitSet();
    private int selected = -1, previousView;
    private String error = "";

    HologramHatchPlacement(HologramUiModules ui) {
        this.ui = ui;
    }

    boolean begin(Map<Integer, ItemStack> available) {
        HologramState target = ui.session.state();
        if (active() || !ui.config.presetEditingMode()
            || !ui.session.editable()
            || available.isEmpty()
            || target.cells.isEmpty()
            || target.data.getBoolean("virtual")
            || target.data.getBoolean("capturePending")) return false;
        draft = new HologramHatchPlacementDraft(target);
        if (draft.casings()
            .isEmpty()) {
            draft = null;
            ui.session.notice = projectorOr("native.hatch_presets.placement_unavailable", "结构预览中没有外壳。");
            return false;
        }
        models = new ArrayList<>(available.values());
        previousView = ui.preview.view();
        ui.preview.view(0);
        ui.shell.openHatchPlacement(
            HologramHatchPlacementPane.build(
                models.stream()
                    .map(
                        stack -> HologramHatchPresetCatalog
                            .model(stack, (MTEHatch) ItemMachines.getMetaTileEntity(stack))
                            .label())
                    .collect(Collectors.toList()),
                () -> selected,
                this::choose,
                this::status,
                () -> active() && !draft.staged()
                    .isEmpty(),
                ui.host.parent()::deferAction,
                this::apply,
                this::cancel));
        return true;
    }

    boolean active() {
        return draft != null;
    }

    void targetChanged(HologramState target) {
        if (active() && !draft.matches(target)) {
            cancel();
            ui.session.notice = projectorOr("native.ui.the_structure_target_changed", "结构目标已变化");
        }
    }

    void refreshCompatibility() {
        if (!active() || selected < 0) return;
        ItemStack model = models.get(selected);
        compatible = draft.compatible(
            model,
            local() ? ui.host.parent()
                .hatchPlacementCandidates(model) : Collections.emptySet());
    }

    private void choose(int index) {
        if (!active() || selected == index) return;
        cancelDrag();
        selected = index;
        error = "";
        refreshCompatibility();
    }

    private boolean local() {
        return ui.session.state().data.getBoolean("localStandardController");
    }

    @Override
    public boolean accepts(HologramState.Cell cell, ItemStack stack) throws IOException {
        return local() ? ui.host.parent()
            .acceptsHatchPlacement(cell, stack) : cell.candidateIndex(stack) >= 0;
    }

    @Override
    public int[] facings(HologramState.Cell cell, ItemStack model) throws IOException {
        return local() ? ui.host.parent()
            .hatchPlacementFacings(cell, model) : HologramHatchPlacementDraft.Acceptance.super.facings(cell, model);
    }

    boolean press(int index, int x, int y) {
        cancelDrag();
        if (!active() || selected < 0
            || index < 0
            || !draft.casings()
                .get(index)
            || !ui.session.editable()) return false;
        try {
            // The highlight is only an abbreviated offer list. A manual pick proves the exact model and slot.
            var cell = ui.session.state().cells.get(index);
            var model = models.get(selected);
            if (!accepts(cell, model)) return false;
            int[] legal = facings(cell, model);
            if (legal.length == 0) return false;
            drag = new HologramHatchDrag(index, x, y, ui.preview.yaw, ui.preview.pitch, legal);
            error = "";
            return true;
        } catch (IOException unavailable) {
            error = unavailable.getMessage();
            return false;
        }
    }

    boolean dragging() {
        return drag != null;
    }

    void move(int x, int y) {
        if (drag != null) drag.update(x, y);
    }

    void release(int x, int y) {
        HologramHatchDrag pending = drag;
        cancelDrag();
        if (pending == null || !ui.session.editable()
            || !ui.session.previewSelectionAvailable()
            || !ui.canvas.inViewport(x, y)
            || ui.preview.previewBlockedAt(x, y)) return;
        int facing = pending.update(x, y);
        if (facing != HologramHatchDrag.CANCEL) pick(pending.index, facing);
    }

    void cancelDrag() {
        drag = null;
    }

    void drawDrag() {
        if (drag == null) return;
        drag.draw();
        if (drag.facing() != HologramHatchDrag.CLICK)
            ui.canvas.sceneText(status(), 8, 8, 200, drag.facing() < 0 ? 0xffaa90 : 0xffd469);
    }

    void pick(int index) {
        pick(index, -1);
    }

    private void pick(int index, int facing) {
        if (!active()) return;
        if (selected < 0) {
            error = projectorOr("native.hatch_presets.placement_select", "先在右侧选择仓室。");
            return;
        }
        try {
            HologramState previous = draft.preview();
            draft.pick(index, models.get(selected), facing, this);
            HologramState updated = draft.preview();
            if (updated != previous) HologramRenderer.editor()
                .reopenPreviewPatch(previous, updated, updated, 0);
            error = "";
        } catch (IOException failure) {
            error = failure.getMessage();
        }
    }

    void prepareRenderer(MiaoVisonLiteRenderer renderer) {
        renderer.hatchPlacement = draft;
        renderer.hatchCompatibility = compatible;
    }

    HologramState display(HologramState base) {
        return active() ? draft.preview() : base;
    }

    private String status() {
        if (drag != null && drag.facing() == HologramHatchDrag.CANCEL)
            return projectorOr("native.hatch_presets.placement_unclear", "方向不明确，松开取消");
        if (drag != null && drag.facing() >= 0) return projectorOr(
            "native.hatch_presets.placement_drag",
            "朝向 %s · 松开放置",
            ui.config.directionName(drag.facing()));
        if (!error.isEmpty()) return error;
        if (!active() || draft.staged()
            .isEmpty()) return projectorOr("native.hatch_presets.placement_hint", "点外壳放置，拖动定向");
        return HologramUiText.projector(
            "native.hatch_presets.placement_count",
            draft.staged()
                .cardinality());
    }

    private void apply() {
        if (!active() || draft.staged()
            .isEmpty()) return;
        try {
            if (!ui.session.editable()) throw new IOException(ui.session.editingReason());
            var choices = draft.checkedChoices(ui.session.state(), this);
            var settings = ui.config.configuration();
            boolean nativeController = local();
            if (nativeController) {
                HologramLocalControllerEdits.mergeNativeChoices(settings, choices, false);
            } else {
                NBTTagList rows = new NBTTagList();
                for (var cell : choices) {
                    var row = HologramLocalControllerEdits.nativeChoice(cell);
                    row.setInteger("index", cell.index);
                    rows.appendTag(row);
                }
                settings.setTag(HologramStockNativeWire.HATCH_PLACEMENT_CHOICES, rows);
                settings.setLong("planRevision", ui.session.revision());
            }
            cancel();
            if (nativeController) ui.host.parent()
                .refreshLocalController(settings);
            else ui.session.send("configure", settings, true);
        } catch (IOException failure) {
            error = failure.getMessage();
        }
    }

    boolean cancel() {
        if (!active()) return false;
        cancelDrag();
        draft = null;
        selected = -1;
        models = Collections.emptyList();
        compatible.clear();
        error = "";
        ui.preview.view(previousView);
        ui.shell.closeHatchPlacement();
        return true;
    }
}
