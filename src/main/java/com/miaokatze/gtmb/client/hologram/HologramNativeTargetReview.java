// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;
import static com.miaokatze.gtmb.hologram.HologramNativeMaterialDelta.SNAPSHOT_KEY;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.hologram.HologramControllerMaterialCounts;
import com.miaokatze.gtmb.hologram.HologramNativeMaterialDelta;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;

/** Presents the already collected material groups without accessing the target's cells. */
final class HologramNativeTargetReview {

    final NBTTagCompound theory;
    final boolean targetOnly;
    final String blocker;
    final int exchanges, turns, unchanged, removals, unknown, conflicts;
    private final NBTTagCompound difference;

    HologramNativeTargetReview(HologramState source) {
        targetOnly = source.data.getBoolean("controllerTargetOnly");
        Operation action = Operation.fromUiIndex(source.data.getInteger("nativeAction"));
        Operation operation = targetOnly && action != Operation.DEMOLISH ? Operation.BUILD : action;
        difference = operation == Operation.REPLACE && source.data.hasKey(HologramStockNativeWire.REPLACEMENT_DIFF, 10)
            ? source.data.getCompoundTag(HologramStockNativeWire.REPLACEMENT_DIFF)
            : null;
        if (operation == Operation.DEMOLISH) theory = null;
        else if (source.data.hasKey(SNAPSHOT_KEY, 10)) {
            var collected = source.data.getCompoundTag(SNAPSHOT_KEY);
            theory = (NBTTagCompound) collected.copy();
        } else if (source.nativeMaterialDelta != null && operation != null)
            theory = source.nativeMaterialDelta.forOperation(operation)
                .toTag();
        else if (!targetOnly && source.data.hasKey("nativeSiteRecoveryRows", 9))
            theory = installedMaterials(source).toTag();
        else theory = null;
        if (theory != null) {
            exchanges = theory.getInteger("exchanges");
            turns = theory.getInteger("turns");
            unchanged = theory.getInteger("unchanged");
            removals = theory.getInteger("removals");
            unknown = theory.getInteger("unaccounted");
            conflicts = theory.getInteger("conflicts");
            NBTTagList rows = theory.getTagList("rows", 10);
            for (int i = 0; i < rows.tagCount(); i++) {
                var row = rows.getCompoundTagAt(i);
                long recovered = row.getLong("recovered");
                if (targetOnly) continue;
                row.setString(
                    "hatchChange",
                    recovered > 0
                        ? projectorOr("native.ui.recovery_pending_world_verification", "待现场核验回收：") + " " + recovered
                        : projectorOr("native.ui.calculated_from_the_complete_target", "按当前完整目标核算"));
            }
        } else exchanges = turns = unchanged = removals = unknown = conflicts = 0;
        blocker = !targetOnly && conflicts > 0
            ? operation == Operation.REPLACE ? projectorOr("native.replace.conflicts", "请先清理挡住目标的 %1$s 格方块。", conflicts)
                : projectorOr("native.ui.build_conflicts", "建造目标与现场有 %1$s 格冲突；建造不会拆除或替换已有方块。", conflicts)
            : "";
    }

    boolean ready() {
        return theory != null;
    }

    private static HologramNativeMaterialDelta.Summary installedMaterials(HologramState installed) {
        return new HologramNativeMaterialDelta.Summary(
            java.util.Collections.emptyList(),
            0,
            0,
            installed.data.getInteger("siteOccupied"),
            0,
            installed.data.getInteger("nativeSiteRecoveryUnknown"),
            0);
    }

    static void changeMaterial(HologramNativeMaterialDelta.Builder builder, HologramState state,
        HologramState.Cell cell, int amount) {
        if (cell.anchor || cell.excluded
            || HologramControllerMaterialCounts.sourceWater(
                cell.capturedNativeTarget(),
                state.data.getInteger("x"),
                state.data.getInteger("y"),
                state.data.getInteger("z")))
            return;
        boolean targetOnly = state.data.getBoolean("controllerTargetOnly");
        builder.change(
            !targetOnly && cell.localObservationMissing(),
            targetOnly ? null : cell.block(true),
            targetOnly ? null : cell.actualStack,
            targetOnly ? -1 : cell.actualFacing,
            cell.wantId,
            cell.block(false),
            cell.targetStack,
            cell.targetFacing,
            amount);
    }

    String status() {
        if (!ready())
            return projectorOr("native.ui.this_source_has_not_supplied_material_totals", "当前来源尚未提供材料汇总，请重新读取结构");
        if (targetOnly)
            return unknown == 0 ? projectorOr("native.ui.target_material_cell_count", "目标材料覆盖 %1$s 格。", exchanges)
                : projectorOr(
                    "native.ui.target_material_cell_count_incomplete",
                    "已统计 %1$s 格，另有 %2$s 格没有材料样本。",
                    exchanges,
                    unknown);
        String summary = difference != null
            ? projectorOr(
                "native.replace.changes",
                "拆 %1$s · 加 %2$s · 换 %3$s",
                difference.getInteger("removed"),
                difference.getInteger("added"),
                difference.getInteger("changed"))
            : (projectorOr("native.ui.complete_target_update", "完整目标：需更新") + " ") + exchanges
                + (" " + projectorOr("native.ui.cells_turn", "格，转向") + " ")
                + turns
                + (" " + projectorOr("native.ui.cells_leave", "格，相同") + " ")
                + unchanged
                + (" " + projectorOr("native.ui.matching_cells_unchanged", "格不动。"));
        if (unknown > 0)
            summary += " " + unknown + (" " + projectorOr("native.ui.cells_have_not_been_calculated", "格尚未核算。"));
        if (!blocker.isEmpty()) summary += " " + blocker;
        return summary
            + (" " + projectorOr("native.ui.the_server_verifies_payment_recovery_and_protection", "核对本次用料和可回收的部件。"));
    }
}
