// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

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
final class HologramHatchPlacement {

    private final HologramUiModules ui;
    private HologramHatchPlacementDraft draft;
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
        selected = index;
        error = "";
        refreshCompatibility();
    }

    private boolean local() {
        return ui.session.state().data.getBoolean("localStandardController");
    }

    private boolean accepts(HologramState.Cell cell, ItemStack stack) throws IOException {
        return local() ? ui.host.parent()
            .acceptsHatchPlacement(cell, stack) : cell.candidateIndex(stack) >= 0;
    }

    void pick(int index) {
        if (!active()) return;
        if (selected < 0) {
            error = projectorOr("native.hatch_presets.placement_select", "先在右侧选择仓室。");
            return;
        }
        try {
            HologramState previous = draft.preview();
            draft.pick(index, models.get(selected), this::accepts);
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
        if (!error.isEmpty()) return error;
        if (!active() || draft.staged()
            .isEmpty()) return projectorOr("native.hatch_presets.placement_hint", "选仓室，再点外壳");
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
            var choices = draft.checkedChoices(ui.session.state(), this::accepts);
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
