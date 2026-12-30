// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.io.IOException;
import java.util.List;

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
        stage(cell, model, -1, facings, null);
    }

    boolean stage(HologramState.Cell cell, ItemStack model, int requested, Facings facings,
        List<HologramState.Cell> rows) throws IOException {
        if (cell.anchor || HologramPaletteDetail.candidate(cell, model) < 0) {
            modelConflicts++;
            return false;
        }
        boolean same = HologramLocalControllerEdits.matchesCandidate(cell.targetStack, model);
        if (same && requested == -1) {
            matching++;
            return true;
        }
        int face = requested == -1 ? preservedFacing(cell) : requested;
        int[] legal = facings.read(cell, model);
        if (!compatible(legal, face)) {
            facingConflicts++;
            return false;
        }
        if (same && requested == cell.hatchFacing) matching++;
        else {
            changes++;
            if (rows != null) rows.add(
                new HologramState.Cell(
                    cell.index,
                    HologramLocalControllerEdits.hatchPlacementRow(cell, model, face, legal)));
        }
        return true;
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
        if (!new HologramPaletteChoices.Sample().merge(settings, source, selected, model, -1, details, facings, check)
            || !check.ready()) throw new IOException(check.note());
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
