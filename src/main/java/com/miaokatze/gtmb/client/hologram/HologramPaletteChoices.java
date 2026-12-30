// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;
import java.util.function.IntUnaryOperator;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Offset;

import gregtech.api.enums.GTValues;

/** Original candidate indices, not positions in the filtered list. The editor supplies its own eligibility mask. */
final class HologramPaletteChoices {

    final List<String> roles = new ArrayList<>();
    private final List<Integer> visible = new ArrayList<>();
    private final List<String> tags;
    private final int[] tiers;

    HologramPaletteChoices(HologramState.Cell cell, IntUnaryOperator next) {
        this(
            cell == null ? Collections.emptyList() : cell.candidateRoles(),
            cell == null ? new int[0] : cell.candidateTiers(),
            cell == null ? from -> -1 : next,
            projectorOr("native.ui.all_types", "全部类型"));
    }

    HologramPaletteChoices(List<String> tags, int[] tiers, IntUnaryOperator next, String all) {
        this.tags = tags;
        this.tiers = tiers;
        roles.add(all);
        for (int i = next.applyAsInt(0); i >= 0; i = next.applyAsInt(i + 1)) {
            visible.add(i);
            String tag = tag(i);
            if (!tag.isEmpty() && !roles.contains(tag)) roles.add(tag);
        }
    }

    private String tag(int index) {
        return index < tags.size() ? tags.get(index) : "";
    }

    private boolean matches(int index, int role) {
        int r = Math.floorMod(role, roles.size());
        return r == 0 || roles.get(r)
            .equals(tag(index));
    }

    List<Integer> filter(int role, int tier) {
        List<Integer> result = new ArrayList<>();
        for (int i : visible) if (matches(i, role) && (tier < 0 || i < tiers.length && tiers[i] == tier)) result.add(i);
        return result;
    }

    List<Integer> tiers(int role) {
        List<Integer> levels = new ArrayList<>();
        for (int i : visible) if (matches(i, role) && i < tiers.length && tiers[i] >= 0 && !levels.contains(tiers[i]))
            levels.add(tiers[i]);
        Collections.sort(levels);
        return levels;
    }

    static String tierName(int tier) {
        return tier >= 0 && tier < GTValues.VN.length ? GTValues.VN[tier] : projectorOr("native.ui.fixed", "固定");
    }

    static String label(ItemStack stack, HologramState.Cell cell, int i, boolean nativeController) {
        String name = stack.getDisplayName();
        if (nativeController && i >= 0) {
            int[] tiers = cell.candidateTiers();
            if (i < tiers.length && tiers[i] >= 0) {
                String tier = tierName(tiers[i]);
                if (!name.endsWith("(" + tier + ")")) return "[" + tier + "] " + name;
            }
        }
        return name;
    }

    static int inventorySlot(int row) {
        return row >= 0 && row < 36 ? row < 27 ? row + 9 : row - 27 : -1;
    }

    /** A screen submits a configure intent. A world palette mutates only an owned draft copy. */
    static void copyPreset(NBTTagCompound settings, NBTTagCompound target) {
        for (String key : new String[] { "presetActive", "hatchTier", "hatchDowngrade", "hatchProfile" })
            if (settings.hasKey(key)) target.setTag(
                key,
                settings.getTag(key)
                    .copy());
    }

    static void profile(NBTTagCompound config, NBTTagCompound profile, boolean basic, boolean draft) {
        config.setInteger("hatchTier", profile.getInteger("tier"));
        config.setBoolean("hatchDowngrade", profile.getBoolean("downgrade"));
        config.removeTag("hatchProfile");
        if (!basic) config.setTag("hatchProfile", profile.copy());
        if (draft) {
            config.setBoolean("presetActive", true);
            config.removeTag("applyHatchPreset");
        } else config.setBoolean("applyHatchPreset", true);
    }

    static void restore(NBTTagCompound draft, HologramState state, HologramSelection selection,
        HologramLocalControllerEdits.DeclarationDetails refresh) throws java.io.IOException {
        restore(draft, state, selection, refresh, offset -> null);
    }

    static void restore(NBTTagCompound draft, HologramState state, HologramSelection selection,
        HologramLocalControllerEdits.DeclarationDetails refresh, Function<Offset, ItemStack> casing)
        throws java.io.IOException {
        List<HologramState.Cell> changed = new ArrayList<>();
        int[] ranks = selection.indices();
        if (ranks.length == 0
            || ranks.length > com.miaokatze.gtmb.hologram.HologramStockNativeWire.MAX_EXPLICIT_CHOICES)
            throw HologramIsoDeclaration.invalidChoice();
        for (int rank : ranks) {
            if (rank < 0 || rank >= state.cells.size()) throw HologramIsoDeclaration.invalidChoice();
            var old = state.cells.get(rank);
            var fresh = refresh.read(old);
            if (old.anchor || fresh == null
                || fresh.index != rank
                || fresh.dx != old.dx
                || fresh.dy != old.dy
                || fresh.dz != old.dz) throw HologramIsoDeclaration.invalidChoice();
            changed.add(fresh);
        }
        // On a preset, leave a casing override at optional positions just like the full editor.
        // Without a preset, removing the selected pins is enough to return to the declaration.
        if (draft.getBoolean("presetActive"))
            HologramLocalControllerEdits.mergeNativeChoices(draft, changed, true, casing);
        else HologramLocalControllerEdits.mergeNativeChoices(draft, changed, true);
    }

    /** Material samples use the same declaration rows as the full-screen pin action. Merge all or none. */
    static void material(NBTTagCompound draft, HologramState state, HologramSelection selection, ItemStack expected,
        HologramLocalControllerEdits.DeclarationDetails refresh) throws java.io.IOException {
        if (HologramLocalControllerEdits.isNativeHatch(expected)
            || !new Sample().merge(draft, state, selection, expected, -1, refresh, null))
            throw HologramIsoDeclaration.invalidChoice();
    }

    /** One sample transaction per editor. Failed candidates are ranks in this selection and this snapshot only. */
    static final class Sample {

        private final BitSet conflicts = new BitSet();
        private Object snapshot;
        private int selectionVersion;

        void clear() {
            snapshot = null;
            conflicts.clear();
        }

        BitSet incompatible(HologramState state, HologramSelection selection) {
            if (state == null || selection == null
                || snapshot != state.identity
                || selectionVersion != selection.version()) clear();
            return (BitSet) conflicts.clone();
        }

        boolean edit(NBTTagCompound draft, HologramState state, HologramSelection selection,
            HologramPaletteDetail detail, ItemStack stack, int facing, boolean presets,
            HologramLocalControllerEdits.DeclarationDetails details, HologramHatchBatch.Facings facings,
            Function<Offset, ItemStack> casing) throws java.io.IOException {
            if (detail == null || detail.kind == HologramPaletteDetail.Kind.SAMPLE) {
                if (selection != null && merge(draft, state, selection, stack, facing, details, facings)) return true;
                if (detail != null) throw HologramIsoDeclaration.invalidChoice();
                return false;
            }
            switch (detail.kind) {
                case BASIC, CUSTOM, CLEAR -> detail.writePreset(draft, state, presets);
                case RESTORE -> {
                    if (selection == null) return false;
                    restore(draft, state, selection, details, casing);
                }
                default -> {
                    return false;
                }
            }
            return true;
        }

        boolean merge(NBTTagCompound draft, HologramState state, HologramSelection selected, ItemStack stack, int face,
            HologramLocalControllerEdits.DeclarationDetails refresh, HologramHatchBatch.Facings facings)
            throws java.io.IOException {
            return merge(draft, state, selected, stack, face, refresh, facings, new HologramHatchBatch());
        }

        boolean merge(NBTTagCompound draft, HologramState state, HologramSelection selected, ItemStack stack, int face,
            HologramLocalControllerEdits.DeclarationDetails refresh, HologramHatchBatch.Facings facings,
            HologramHatchBatch batch) throws java.io.IOException {
            clear();
            if (selected == null || selected.size() == 0
                || selected.size() > com.miaokatze.gtmb.hologram.HologramStockNativeWire.MAX_EXPLICIT_CHOICES
                || stack == null
                || stack.getItem() == null) return false;
            boolean hatch = HologramLocalControllerEdits.isNativeHatch(stack);
            var rows = new ArrayList<HologramState.Cell>();
            for (int index : selected.indices()) {
                if (index < 0 || index >= state.cells.size()) return false;
                var old = state.cells.get(index);
                var cell = old.anchor || old.excluded || HologramNativeDifference.removedFromTarget(old) ? null
                    : refresh.read(old);
                if (cell == null || cell.index != index
                    || cell.dx != old.dx
                    || cell.dy != old.dy
                    || cell.dz != old.dz
                    || cell.x != old.x
                    || cell.y != old.y
                    || cell.z != old.z
                    || cell.anchor
                    || cell.excluded
                    || HologramNativeDifference.removedFromTarget(cell)) {
                    conflicts.set(index);
                    continue;
                }
                if (hatch) {
                    if (face < -1 || face > 5 || !batch.stage(cell, stack, face, facings, rows)) conflicts.set(index);
                } else {
                    int choice = HologramPaletteDetail.candidate(cell, stack);
                    if (choice < 0 || face != -1) {
                        conflicts.set(index);
                        continue;
                    }
                    var request = new NBTTagCompound();
                    request.setInteger("selected", index);
                    request.setInteger("choiceindex", choice);
                    rows.add(
                        new HologramState.Cell(
                            index,
                            HologramLocalControllerEdits.selectedRow(cell, cell, "pin", request)));
                }
            }
            if (!conflicts.isEmpty()) {
                snapshot = state.identity;
                selectionVersion = selected.version();
                return false;
            }
            if (!rows.isEmpty()) HologramLocalControllerEdits.mergeNativeChoices(draft, rows, false);
            return true;
        }
    }
}
