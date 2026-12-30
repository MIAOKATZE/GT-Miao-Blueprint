// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.io.IOException;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Offset;
import com.miaokatze.gtmb.hologram.HologramPreviewHatchFacings;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;

/** Sparse preview edits against one immutable structure target. */
final class HologramHatchPlacementDraft {

    @FunctionalInterface
    interface Acceptance {

        boolean accepts(HologramState.Cell cell, ItemStack model) throws IOException;

        default int[] facings(HologramState.Cell cell, ItemStack model) throws IOException {
            return HologramPreviewHatchFacings.forCandidate(cell.tag(), model);
        }
    }

    private final HologramState opening;
    private final Map<Integer, ItemStack> choices = new LinkedHashMap<>();
    private final BitSet casings = new BitSet(), staged = new BitSet();
    private HologramState preview;

    HologramHatchPlacementDraft(HologramState opening) {
        this.opening = this.preview = opening;
        String structure = opening.data.getString("activeStructure");
        for (var cell : opening.cells) {
            if (casing(cell) && (structure.isEmpty() || cell.belongsToStructure(structure))) casings.set(cell.index);
        }
    }

    private static boolean casing(HologramState.Cell cell) {
        return !cell.anchor && cell.targetStack != null
            && cell.targetStack.getItem() instanceof ItemBlock
            && !HologramLocalControllerEdits.isNativeHatch(cell.targetStack)
            && !HologramNativeDifference.removedFromTarget(cell);
    }

    boolean matches(HologramState target) {
        if (opening == target) return true;
        if (!opening.session.equals(target.session) || opening.cells.size() != target.cells.size()) return false;
        for (String key : new String[] { "generation", "activeStructure", "editorWorkspace", "editorWorkspaceEpoch",
            "planRevision", "nativeTargetRevision", "nativeAction" }) {
            if (!java.util.Objects.equals(opening.data.getTag(key), target.data.getTag(key))) return false;
        }
        return !target.data.getBoolean("capturePending") && !target.data.getBoolean("targetClosed");
    }

    BitSet casings() {
        return casings;
    }

    BitSet compatible(ItemStack model, Set<Offset> declarations) {
        BitSet result = new BitSet();
        for (var offset : declarations) {
            var cell = opening.regions.at(
                opening.data.getInteger("x") + offset.x(),
                opening.data.getInteger("y") + offset.y(),
                opening.data.getInteger("z") + offset.z());
            if (cell != null && casings.get(cell.index)) result.set(cell.index);
        }
        if (!opening.data.getBoolean("localStandardController")) {
            for (int i = casings.nextSetBit(0); i >= 0; i = casings.nextSetBit(i + 1)) if (opening.cells.get(i)
                .candidateIndex(model) >= 0) result.set(i);
        }
        return result;
    }

    BitSet staged() {
        return staged;
    }

    HologramState preview() {
        return preview;
    }

    void pick(int index, ItemStack model, Acceptance proof) throws IOException {
        pick(index, model, -1, proof);
    }

    void pick(int index, ItemStack model, int facing, Acceptance proof) throws IOException {
        if (index < 0 || !casings.get(index))
            throw new IOException(projectorOr("native.hatch_presets.placement_casing", "请选择外壳。"));
        if (!choices.containsKey(index) && choices.size() >= HologramStockNativeWire.MAX_EXPLICIT_CHOICES)
            throw new IOException(projectorOr("native.selection.total_limit", "最多可以手动更改 128 格。"));
        if (HologramLocalControllerEdits.matchesCandidate(choices.get(index), model)
            && (facing == -1 || preview.cells.get(index).hatchFacing == facing)) return;
        var cell = opening.cells.get(index);
        NBTTagList rows = new NBTTagList();
        rows.appendTag(checkedRow(cell, model, facing, proof));
        preview = HologramLocalControllerEdits
            .applySelectedRows(preview, rows, preview.data.getLong("planRevision") + 1);
        choices.put(index, model.copy());
        staged.set(index);
    }

    List<HologramState.Cell> checkedChoices(HologramState current, Acceptance proof) throws IOException {
        if (!matches(current)) throw new IOException(projectorOr("native.ui.the_structure_target_changed", "结构目标已变化"));
        List<HologramState.Cell> result = new ArrayList<>(choices.size());
        for (var choice : choices.entrySet()) {
            var cell = current.cells.get(choice.getKey());
            int facing = preview.cells.get(cell.index).hatchFacing;
            result.add(new HologramState.Cell(cell.index, checkedRow(cell, choice.getValue(), facing, proof)));
        }
        return result;
    }

    private static NBTTagCompound checkedRow(HologramState.Cell cell, ItemStack model, int facing, Acceptance proof)
        throws IOException {
        if (!casing(cell) || !HologramLocalControllerEdits.isNativeHatch(model) || !proof.accepts(cell, model))
            throw new IOException(projectorOr("native.hatch_presets.placement_invalid", "这个外壳不能放所选仓室。"));
        return HologramLocalControllerEdits
            .hatchPlacementRow(cell, model, facing, facing == -1 ? null : proof.facings(cell, model));
    }
}
