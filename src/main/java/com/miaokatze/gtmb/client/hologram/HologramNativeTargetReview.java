// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.hologram.HologramControllerMaterialCounts;
import com.miaokatze.gtmb.hologram.HologramMaterialQuote;
import com.miaokatze.gtmb.hologram.HologramNativeMaterialDelta;
import com.miaokatze.gtmb.hologram.HologramNativeTargetDigest;
import com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Offset;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;

/** Full-target estimate from captured world observations. The server owns admission, recovery and net payment. */
final class HologramNativeTargetReview {

    final NBTTagCompound theory = new NBTTagCompound();
    final boolean removal;
    String blocker = "";
    private final HologramState source, observed, oldOnly;
    private final HologramRenderGeometry desiredLookup;
    private final Operation operation;
    private final HologramNativeMaterialDelta collected;
    private HologramNativeMaterialDelta.Builder differences;
    private final boolean installedSnapshot;
    private final java.util.NavigableMap<Offset, String> digestCells = new java.util.TreeMap<>(
        java.util.Comparator.comparingInt(Offset::x)
            .thenComparingInt(Offset::y)
            .thenComparingInt(Offset::z));
    private final java.util.IdentityHashMap<Object, String> materials = new java.util.IdentityHashMap<>();
    private java.util.Iterator<String> digestCursor;
    private java.util.Iterator<HologramNativeMaterialDelta.Row> groupCursor;
    private final NBTTagList rows = new NBTTagList();
    private java.security.MessageDigest digest;
    private String targetDigest = "";
    private int cursor, oldCursor, digestPosition;
    private boolean closed;
    private boolean materialsReady, digestReady;
    int exchanges, turns, unchanged, removals, unknown, conflicts;

    HologramNativeTargetReview(HologramState source, NBTTagCompound settings) {
        this.source = source;
        targetDigest = source.data.getString("nativeTargetDigest");
        removal = source.data.getInteger("nativeAction") == Operation.DEMOLISH.uiIndex();
        boolean build = source.data.getInteger("nativeAction") == Operation.BUILD.uiIndex();
        operation = removal ? Operation.DEMOLISH : build ? Operation.BUILD : Operation.REPLACE;
        digestReady = removal || !targetDigest.isEmpty();
        HologramState actual = source.controllerView(1);
        observed = removal ? actual : source;
        oldOnly = !removal && !build && actual != source
            && !source.data.getBoolean("siteTargetFootprintRetained") ? actual : null;
        desiredLookup = oldOnly == null ? null : new HologramRenderGeometry(source);
        collected = removal ? null : source.nativeMaterialDelta;
        installedSnapshot = oldOnly == null && observed.data.getBoolean("nativeSiteSnapshot")
            && observed.data.hasKey("nativeSiteRecoveryRows", 9);
        differences = installedSnapshot ? null : collected == null ? new HologramNativeMaterialDelta.Builder()
            : oldOnly == null ? null : new HologramNativeMaterialDelta.Builder(collected);
    }

    boolean current(HologramState state) {
        return source.cells == state.cells && source.session.equals(state.session)
            && source.controllerView(1).cells == state.controllerView(1).cells
            && source.data.getLong("nativeTargetRevision") == state.data.getLong("nativeTargetRevision")
            && source.data.getInteger("nativeAction") == state.data.getInteger("nativeAction")
            && source.data.getString("generation")
                .equals(state.data.getString("generation"))
            && !state.data.getBoolean("targetClosed");
    }

    boolean ready() {
        return !closed && materialsReady && digestReady;
    }

    boolean materialsReady() {
        return !closed && materialsReady;
    }

    String targetDigest() {
        return targetDigest;
    }

    void close() {
        closed = true;
        digestCells.clear();
        materials.clear();
        differences = null;
        digestCursor = null;
        groupCursor = null;
        digest = null;
    }

    /** Explicit review is advanced by its existing owner tick, never by paint or a click callback. */
    void advance(long deadline, int maxCells) {
        if (closed || ready()) return;
        int work = 0;
        while (System.nanoTime() < deadline && work++ < maxCells) {
            if (!materialsReady) {
                if (!installedSnapshot && collected == null && cursor < observed.cells.size()) {
                    var cell = observed.cells.get(cursor++);
                    if (removal) observeRemoval(cell);
                    else {
                        changeMaterial(differences, observed, cell, 1);
                        if (!digestReady) {
                            addDigestCell(cell);
                            digestPosition++;
                        }
                    }
                } else if (oldOnly != null && oldCursor < oldOnly.cells.size()) {
                    var old = oldOnly.cells.get(oldCursor++);
                    if (desiredLookup.ordinalAt(old.x, old.y, old.z) < 0) observeRemoval(old);
                } else if (groupCursor == null) {
                    var summary = installedSnapshot ? installedMaterials()
                        : (differences == null ? collected : differences.seal()).forOperation(operation);
                    differences = null;
                    exchanges = summary.exchanges();
                    turns = summary.turns();
                    unchanged = summary.unchanged();
                    removals = summary.removals();
                    unknown = summary.unknown();
                    conflicts = summary.conflicts();
                    groupCursor = summary.rows().iterator();
                } else if (groupCursor.hasNext()) {
                    var group = groupCursor.next();
                    var row = HologramMaterialQuote.itemRow(group.sample(), group.required(), 0);
                    if (group.waivable() > 0) row.setLong("voucherWaivable", group.waivable());
                    row.setString(
                        "hatchChange",
                        group.recovered() > 0
                            ? (projectorOr("native.ui.recovery_pending_world_verification", "待现场核验回收：") + " ")
                                + group.recovered()
                            : projectorOr("native.ui.calculated_from_the_complete_target", "按当前完整目标核算"));
                    rows.appendTag(row);
                } else {
                    if (conflicts > 0) blocker = projectorOr(
                        "native.ui.build_conflicts",
                        "建造目标与现场有 %1$s 格冲突；建造不会拆除或替换已有方块。",
                        conflicts);
                    theory.setTag("rows", rows);
                    theory.setInteger("unaccounted", unknown);
                    theory.setBoolean("nativeTargetDelta", true);
                    groupCursor = null;
                    materialsReady = true;
                }
            } else if (digestReady) return;
            else if (digestPosition < observed.cells.size()) addDigestCell(observed.cells.get(digestPosition++));
            else if (digestCursor == null) digestCursor = digestCells.values().iterator();
            else if (digestCursor.hasNext()) {
                String cell = digestCursor.next();
                if (digest != null) HologramNativeTargetDigest.append(digest, cell);
                digestCursor.remove();
            } else {
                if (digest != null) targetDigest = HologramNativeTargetDigest.finish(digest);
                else blocker = projectorOr(
                    "native.ui.complete_target_generation_failed_adjust_the_configuration",
                    "当前完整目标生成失败，请调整配置或重新读取结构。");
                digest = null;
                digestCursor = null;
                materials.clear();
                digestReady = true;
            }
        }
    }

    private HologramNativeMaterialDelta.Summary installedMaterials() {
        int occupied = observed.data.getInteger("siteOccupied");
        if (!removal) return new HologramNativeMaterialDelta.Summary(
            java.util.Collections.emptyList(), 0, 0, occupied, 0, observed.data.getInteger("nativeSiteRecoveryUnknown"), 0);
        NBTTagList sourceRows = observed.data.getTagList("nativeSiteRecoveryRows", 10);
        var recovered = new java.util.ArrayList<HologramNativeMaterialDelta.Row>(sourceRows.tagCount());
        for (int index = 0; index < sourceRows.tagCount(); index++) {
            NBTTagCompound row = sourceRows.getCompoundTagAt(index);
            ItemStack stack = ItemStack.loadItemStackFromNBT(row.getCompoundTag("item"));
            if (stack != null) recovered.add(new HologramNativeMaterialDelta.Row(stack, 0, row.getLong("recovered"), 0));
        }
        return new HologramNativeMaterialDelta.Summary(
            recovered, 0, 0, 0, occupied, observed.data.getInteger("nativeSiteRecoveryUnknown"), 0);
    }

    private void addDigestCell(HologramState.Cell cell) {
        if (cell.dx == 0 && cell.dy == 0 && cell.dz == 0) {
            if (cell.targetStack != null)
                digest = HologramNativeTargetDigest.begin(cell.targetStack.getItemDamage(), source.data.getInteger("facing"));
            return;
        }
        Object descriptor = source.compactViewport == null ? cell.descriptorIdentity()
            : source.compactViewport.descriptorAt(cell.index).descriptorIdentity();
        String material = materials.computeIfAbsent(descriptor, ignored -> HologramNativeTargetDigest.material(cell.targetStack));
        digestCells.put(
            new Offset(cell.dx, cell.dy, cell.dz),
            HologramNativeTargetDigest.cell(
                cell.dx, cell.dy, cell.dz, cell.wantId, cell.wantMeta, material,
                cell.targetFacing, cell.nativeRequiredAir(), cell.hasDisplay(false) ? cell.display(false) : null));
    }

    static void changeMaterial(HologramNativeMaterialDelta.Builder builder, HologramState state,
        HologramState.Cell cell, int amount) {
        if (cell.anchor || cell.excluded
            || HologramControllerMaterialCounts.sourceWater(
                cell.capturedNativeTarget(), state.data.getInteger("x"), state.data.getInteger("y"), state.data.getInteger("z")))
            return;
        builder.change(
            cell.localObservationMissing(), cell.block(true), cell.actualStack, cell.actualFacing,
            cell.wantId, cell.block(false), cell.targetStack, cell.targetFacing, amount);
    }

    /** Old-only positions belong to removal/recovery, never to the desired target digest. */
    private void observeRemoval(HologramState.Cell cell) {
        if (cell.anchor || cell.excluded) return;
        differences.remove(cell.localObservationMissing(), cell.block(true), cell.actualStack);
    }

    String status() {
        if (!materialsReady()) {
            int cells = (collected == null && !installedSnapshot ? observed.cells.size() : 0)
                + (oldOnly == null ? 0 : oldOnly.cells.size());
            String message = projectorOr("native.ui.updating_the_complete_target", "正在更新当前完整目标。");
            return cells == 0 ? message : message + " " + (cursor + oldCursor) + "/" + cells;
        }
        String summary = removal
            ? (projectorOr("native.ui.whole_structure_demolition_preview", "整机拆除预览：") + " ") + removals
                + (" " + projectorOr("native.ui.world_blocks", "个现场方块。"))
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
            + (" " + projectorOr("native.ui.the_server_verifies_payment_recovery_and_protection", "实际扣料、回收与保护由服务器核验。"));
    }
}
