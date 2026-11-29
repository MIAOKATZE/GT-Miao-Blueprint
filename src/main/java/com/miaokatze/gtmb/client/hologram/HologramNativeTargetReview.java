// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.util.LinkedHashMap;

import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.hologram.HologramMaterialQuote;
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
    private final boolean build, preparesDigest;
    private final LinkedHashMap<Key, Group> groups = new LinkedHashMap<>();
    private final java.util.NavigableMap<Offset, String> digestCells = new java.util.TreeMap<>(
        java.util.Comparator.comparingInt(Offset::x)
            .thenComparingInt(Offset::y)
            .thenComparingInt(Offset::z));
    private final java.util.IdentityHashMap<Object, String> materials = new java.util.IdentityHashMap<>();
    private java.util.Iterator<String> digestCursor;
    private java.util.Iterator<Group> groupCursor;
    private final NBTTagList rows = new NBTTagList();
    private java.security.MessageDigest digest;
    private String targetDigest = "";
    private int cursor, oldCursor, phase;
    private boolean closed;
    int exchanges, turns, unchanged, removals, unknown, conflicts;

    private static final class Group {

        final ItemStack sample;
        long required, recovered;

        Group(ItemStack stack) {
            sample = stack.copy();
            sample.stackSize = 1;
        }
    }

    @Desugar
    private record Key(Item item, int damage, NBTTagCompound tag) {

        static Key of(ItemStack stack) {
            return new Key(
                stack.getItem(),
                stack.getItemDamage(),
                stack.hasTagCompound() ? (NBTTagCompound) stack.getTagCompound()
                    .copy() : null);
        }
    }

    HologramNativeTargetReview(HologramState source, NBTTagCompound settings) {
        this.source = source;
        targetDigest = source.data.getString("nativeTargetDigest");
        preparesDigest = targetDigest.isEmpty();
        removal = source.data.getInteger("nativeAction") == Operation.DEMOLISH.uiIndex();
        build = source.data.getInteger("nativeAction") == Operation.BUILD.uiIndex();
        HologramState actual = source.controllerView(1);
        observed = removal ? actual : source;
        oldOnly = !removal && !build && actual != source ? actual : null;
        desiredLookup = oldOnly == null ? null : new HologramRenderGeometry(source);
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
        return !closed && phase == 3;
    }

    String targetDigest() {
        return targetDigest;
    }

    void close() {
        closed = true;
        digestCells.clear();
        materials.clear();
        groups.clear();
        digestCursor = null;
        groupCursor = null;
        digest = null;
    }

    /** Explicit review is advanced by its existing owner tick, never by paint or a click callback. */
    void advance(long deadline, int maxCells) {
        if (closed || ready()) return;
        int work = 0;
        while (System.nanoTime() < deadline && work++ < maxCells) {
            if (phase == 0) {
                if (cursor < observed.cells.size()) {
                    var cell = observed.cells.get(cursor++);
                    if (!removal && preparesDigest) {
                        if (cell.dx == 0 && cell.dy == 0 && cell.dz == 0) {
                            if (cell.targetStack != null) digest = HologramNativeTargetDigest
                                .begin(cell.targetStack.getItemDamage(), source.data.getInteger("facing"));
                        } else {
                            Object descriptor = source.compactViewport == null ? cell.descriptorIdentity()
                                : source.compactViewport.descriptorAt(cell.index)
                                    .descriptorIdentity();
                            String material = materials.computeIfAbsent(
                                descriptor,
                                ignored -> HologramNativeTargetDigest.material(cell.targetStack));
                            digestCells.put(
                                new Offset(cell.dx, cell.dy, cell.dz),
                                HologramNativeTargetDigest.cell(
                                    cell.dx,
                                    cell.dy,
                                    cell.dz,
                                    cell.wantId,
                                    cell.wantMeta,
                                    material,
                                    cell.targetFacing,
                                    cell.nativeRequiredAir(),
                                    cell.hasDisplay(false) ? cell.display(false) : null));
                        }
                    }
                    observe(cell);
                } else if (oldOnly != null && oldCursor < oldOnly.cells.size()) {
                    var old = oldOnly.cells.get(oldCursor++);
                    if (desiredLookup.ordinalAt(old.x, old.y, old.z) < 0) observeRemoval(old);
                } else {
                    if (!removal && preparesDigest && digest == null) {
                        blocker = projectorOr(
                            "native.ui.complete_target_generation_failed_adjust_the_configuration",
                            "当前完整目标生成失败，请调整配置或重新读取结构。");
                    }
                    digestCursor = digestCells.values()
                        .iterator();
                    phase = 1;
                }
            } else if (phase == 1) {
                if (digestCursor.hasNext()) {
                    String cell = digestCursor.next();
                    if (digest != null) HologramNativeTargetDigest.append(digest, cell);
                    digestCursor.remove();
                } else {
                    if (digest != null) targetDigest = HologramNativeTargetDigest.finish(digest);
                    digest = null;
                    digestCursor = null;
                    materials.clear();
                    groupCursor = groups.values()
                        .iterator();
                    phase = 2;
                }
            } else if (phase == 2) {
                if (groupCursor.hasNext()) {
                    var group = groupCursor.next();
                    var row = HologramMaterialQuote.itemRow(group.sample, group.required, 0);
                    row.setString(
                        "hatchChange",
                        group.recovered > 0
                            ? (projectorOr("native.ui.recovery_pending_world_verification", "待现场核验回收：") + " ")
                                + group.recovered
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
                    groups.clear();
                    groupCursor = null;
                    phase = 3;
                    return;
                }
            }
        }
    }

    private void observe(HologramState.Cell cell) {
        if (removal) {
            observeRemoval(cell);
            return;
        }
        if (cell.anchor || cell.excluded) return;
        if (cell.localObservationMissing()) {
            unknown++;
            return;
        }
        boolean occupied = cell.block(true) != null && cell.block(true) != Blocks.air;
        var old = cell.actualStack;
        var target = cell.targetStack;
        if (target == null) {
            if (occupied && "minecraft:air".equals(cell.wantId)) {
                if (build) conflicts++;
                else {
                    removals++;
                    if (old != null) group(groups, old).recovered++;
                }
            } else if (!"minecraft:air".equals(cell.wantId)) unknown++;
            return;
        }
        boolean same = old != null && old.isItemEqual(target) && ItemStack.areItemStackTagsEqual(old, target);
        if (same) {
            if (cell.targetFacing >= 0 && cell.actualFacing >= 0 && cell.targetFacing != cell.actualFacing) {
                if (build) conflicts++;
                else turns++;
            } else unchanged++;
            return;
        }
        if (build && occupied) {
            conflicts++;
            return;
        }
        exchanges++;
        group(groups, target).required++;
        if (occupied && old != null) group(groups, old).recovered++;
    }

    /** Old-only positions belong to removal/recovery, never to the desired target digest. */
    private void observeRemoval(HologramState.Cell cell) {
        if (cell.anchor || cell.excluded) return;
        if (cell.localObservationMissing()) {
            unknown++;
            return;
        }
        if (cell.block(true) == null || cell.block(true) == Blocks.air) return;
        removals++;
        if (cell.actualStack == null) unknown++;
        else group(groups, cell.actualStack).recovered++;
    }

    private static Group group(LinkedHashMap<Key, Group> groups, ItemStack stack) {
        return groups.computeIfAbsent(Key.of(stack), unused -> new Group(stack));
    }

    String status() {
        if (!ready()) return projectorOr("native.ui.updating_the_complete_target", "正在更新当前完整目标。") + " "
            + (cursor + oldCursor)
            + "/"
            + (observed.cells.size() + (oldOnly == null ? 0 : oldOnly.cells.size()));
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
