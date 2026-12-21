// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.io.IOException;
import java.util.ArrayList;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import com.miaokatze.gtmb.hologram.HologramStockNativeWire;

/** Probe only the requested model at explicitly selected positions. Never narrow a submitted batch. */
final class HologramHatchBatch {

    @FunctionalInterface
    interface Facings {

        int[] read(HologramState.Cell cell, ItemStack model) throws IOException;
    }

    int changes, matching, modelConflicts, facingConflicts;

    void check(HologramState.Cell cell, ItemStack model, Facings facings) throws IOException {
        if (cell.anchor || !HologramLocalControllerEdits.canPinNativeTarget(cell, model)
            || cell.candidateIndex(model) < 0) modelConflicts++;
        else if (HologramLocalControllerEdits.matchesCandidate(cell.targetStack, model)) matching++;
        else if (!compatible(facings.read(cell, model), preservedFacing(cell))) facingConflicts++;
        else changes++;
    }

    /** Refresh each offer by position. Only merge into the private draft after the entire selection passes. */
    static void merge(NBTTagCompound settings, HologramState source, HologramSelection selected, ItemStack model,
        HologramLocalControllerEdits.DeclarationDetails details, Facings facings) throws IOException {
        int limit = HologramStockNativeWire.MAX_EXPLICIT_CHOICES;
        if (selected.size() > limit)
            throw new IOException(projectorOr("native.selection.selection_limit", "每次最多修改 %s 格，请缩小选区。", limit));
        if (selected.size() < 2 || !HologramLocalControllerEdits.isNativeHatch(model))
            throw HologramIsoDeclaration.invalidChoice();
        var check = new HologramHatchBatch();
        var rows = new ArrayList<HologramState.Cell>();
        for (int index : selected.indices()) {
            var before = source.cells.get(index);
            var cell = details.read(before);
            if (cell == null || cell.index != index
                || cell.x != before.x
                || cell.y != before.y
                || cell.z != before.z
                || HologramNativeDifference.removedFromTarget(cell)) throw HologramIsoDeclaration.invalidChoice();
            check.check(cell, model, (target, stack) -> {
                int[] legal = facings.read(target, stack);
                int facing = preservedFacing(target);
                if (compatible(legal, facing)) rows.add(
                    new HologramState.Cell(
                        target.index,
                        HologramLocalControllerEdits.hatchPlacementRow(target, stack, facing, legal)));
                return legal;
            });
        }
        if (!check.ready()) throw new IOException(check.note());
        HologramLocalControllerEdits.mergeNativeChoices(settings, rows, false);
    }

    static int preservedFacing(HologramState.Cell cell) {
        if (!HologramLocalControllerEdits.isNativeHatch(cell.targetStack)) return -1;
        return cell.hatchFacing >= 0 ? cell.hatchFacing : cell.targetFacing;
    }

    static boolean compatible(int[] legal, int facing) {
        for (int direction : legal)
            if (direction >= 0 && direction < 6 && (facing == -1 || direction == facing)) return true;
        return false;
    }

    boolean ready() {
        return changes > 0 && modelConflicts == 0 && facingConflicts == 0;
    }

    String note() {
        if (modelConflicts + facingConflicts > 0) return projectorOr(
            "native.selection.batch_blocked",
            "可用 %s 格，型号不符 %s 格，朝向受限 %s 格。全部保留，请重选。",
            changes + matching,
            modelConflicts,
            facingConflicts);
        if (changes == 0) return projectorOr("native.selection.batch_same", "所选 %s 格已是此型号。", matching);
        return projectorOr("native.selection.batch_ready", "可换 %s 格，原型号 %s 格。再点 ✓ 确认。", changes, matching);
    }
}
