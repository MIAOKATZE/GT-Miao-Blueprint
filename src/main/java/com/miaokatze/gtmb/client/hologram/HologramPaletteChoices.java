// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.util.ArrayList;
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
        List<HologramState.Cell> rows = new ArrayList<>();
        int[] ranks = selection.indices();
        if (ranks.length == 0
            || ranks.length > com.miaokatze.gtmb.hologram.HologramStockNativeWire.MAX_EXPLICIT_CHOICES)
            throw HologramIsoDeclaration.invalidChoice();
        for (int rank : ranks) {
            if (rank < 0 || rank >= state.cells.size()) throw HologramIsoDeclaration.invalidChoice();
            var old = state.cells.get(rank);
            var fresh = refresh.read(old);
            int i = HologramPaletteDetail.candidate(fresh, expected);
            if (old.anchor || fresh == null
                || fresh.index != rank
                || fresh.dx != old.dx
                || fresh.dy != old.dy
                || fresh.dz != old.dz
                || i < 0) throw HologramIsoDeclaration.invalidChoice();
            var intent = new NBTTagCompound();
            intent.setInteger("selected", fresh.index);
            intent.setInteger("choiceindex", i);
            rows.add(
                new HologramState.Cell(rank, HologramLocalControllerEdits.selectedRow(fresh, fresh, "pin", intent)));
        }
        HologramLocalControllerEdits.mergeNativeChoices(draft, rows, false);
    }
}
