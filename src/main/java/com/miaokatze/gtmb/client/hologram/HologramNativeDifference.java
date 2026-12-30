// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import net.minecraft.nbt.NBTTagCompound;

import com.miaokatze.gtmb.hologram.HologramStockNativeWire;

final class HologramNativeDifference {

    static final String FILTER = "nativeDifferenceFilter";

    static boolean available(NBTTagCompound data) {
        return data.getInteger("nativeAction") == HologramStockNativeWire.Operation.REPLACE.uiIndex()
            && data.hasKey(HologramStockNativeWire.REPLACEMENT_DIFF, 10)
            && changed(data) > 0;
    }

    static boolean sameTarget(HologramState expected, HologramState drawn) {
        String full = HologramStockNativeWire.REPLACEMENT_FULL;
        return drawn != null && drawn.data.getBoolean(full) == expected.data.getBoolean(full)
            && drawn.cells == expected.cells
            && drawn.session.equals(expected.session)
            && drawn.data.getLong("nativeTargetRevision") == expected.data.getLong("nativeTargetRevision");
    }

    static int changed(NBTTagCompound data) {
        var counts = data.getCompoundTag(HologramStockNativeWire.REPLACEMENT_DIFF);
        return counts.getInteger("removed") + counts.getInteger("added") + counts.getInteger("changed");
    }

    static int filter(HologramState state) {
        return available(state.data) ? state.data.getInteger(FILTER) : 0;
    }

    static String filterLabel(int filter) {
        return switch (filter) {
            case 1 -> projectorOr("native.replace.filter_removed", "待拆");
            case 2 -> projectorOr("native.replace.filter_added", "新增");
            case 3 -> projectorOr("native.replace.filter_changed", "更换");
            default -> projectorOr("native.replace.filter_all", "完整目标");
        };
    }

    static int viewportCount(HologramState state, int view) {
        if (!available(state.data)) return state.cells.size();
        String count = view == 1 ? "sourceCells" : switch (filter(state)) {
            case 1 -> "removed";
            case 2 -> "added";
            case 3 -> "changed";
            default -> "targetCells";
        };
        return state.data.getCompoundTag(HologramStockNativeWire.REPLACEMENT_DIFF)
            .getInteger(count);
    }

    static String viewportCaption(HologramState state, int view) {
        int count = viewportCount(state, view);
        if (!available(state.data)) return projectorOr("native_common.viewport_caption", "等距 · 正交   %s 格", count);
        String scope = view == 1 ? projectorOr("native.replace.site", "现场") : filterLabel(filter(state));
        return projectorOr("native.replace.viewport_caption", "%1$s · %2$s 格", scope, count);
    }

    static int category(HologramState.Cell cell) {
        return switch (cell.status) {
            case HologramStockNativeWire.REPLACEMENT_REMOVE -> 1;
            case HologramStockNativeWire.REPLACEMENT_ADD -> 2;
            case HologramStockNativeWire.REPLACEMENT_CHANGE -> 3;
            default -> 0;
        };
    }

    static boolean visible(int filter, HologramState.Cell cell, boolean current) {
        if (current || cell.anchor) return true;
        return filter == 0 ? !removedFromTarget(cell) : filter == category(cell);
    }

    static boolean removedFromTarget(HologramState.Cell cell) {
        return HologramStockNativeWire.REPLACEMENT_REMOVE.equals(cell.status);
    }

    static boolean renderActual(HologramState.Cell cell, boolean current) {
        // A carried or saved controller anchors a blueprint but has no installed tile. Its machine ID and
        // facing belong to the target stack/display. The blueprint only mirrors block ID and metadata.
        if (cell.anchor && cell.actualStack == null
            && cell.targetStack != null
            && !cell.hasDisplay(true)
            && cell.id.equals(cell.wantId)
            && cell.meta == cell.wantMeta) return false;
        return current || cell.anchor
            || removedFromTarget(cell)
            || cell.status.equals("protected") && cell.actualStack != null;
    }
}
