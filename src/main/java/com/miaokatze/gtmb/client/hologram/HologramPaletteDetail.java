// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import gregtech.api.enums.GTValues;

/** Per-palette staging. Browsing never calls an editor, sends a packet or consumes a sample. */
final class HologramPaletteDetail {

    enum Page {
        MODELS,
        SAMPLES,
        PRESETS
    }

    enum Kind {
        NONE,
        SAMPLE,
        RESTORE,
        BASIC,
        CUSTOM,
        CLEAR
    }

    Page page = Page.MODELS;
    Kind kind = Kind.NONE;
    int role, tier = -1, chosen = -1;
    boolean downgrade;
    String name;
    private HologramConfigurationPresets account;
    private NBTTagCompound selectedProfile;
    private final Map<Integer, ItemStack> icons = new HashMap<>();
    private final Map<Integer, NBTTagCompound> profiles = new HashMap<>();
    ItemStack sample;
    List<String> names = Collections.emptyList();
    HologramHatchPresetBackend presets;

    void clear() {
        kind = Kind.NONE;
        chosen = -1;
        sample = null;
        name = null;
        selectedProfile = null;
    }

    void reset() {
        clear();
        page = Page.MODELS;
        role = 0;
        tier = -1;
        names = Collections.emptyList();
        presets = null;
        account = null;
        icons.clear();
        profiles.clear();
        downgrade = false;
    }

    void open(Page next, HologramState state, boolean canPreset) {
        clear();
        page = next;
        if (next != Page.PRESETS) return;
        downgrade = state.data.getBoolean("hatchDowngrade");
        icons.clear();
        profiles.clear();
        account = HologramConfigurationPresets.forClient(Minecraft.getMinecraft());
        presets = account == null ? null
            : new HologramHatchPresetBackend(account, p -> canPreset && p != null, p -> {}, p -> {});
        names = presets == null ? Collections.emptyList() : new ArrayList<>(presets.names());
    }

    private NBTTagCompound rowProfile(int i) {
        return profiles.computeIfAbsent(i, row -> presets.profile(names.get(row)));
    }

    ItemStack presetIcon(int i) {
        if (!icons.containsKey(i)) {
            ItemStack icon = null;
            var profile = rowProfile(i);
            if (profile != null) try {
                var values = com.miaokatze.gtmb.hologram.HologramHatchPreferences.available(profile)
                    .values();
                if (!values.isEmpty()) icon = values.iterator()
                    .next();
            } catch (IllegalArgumentException ignored) { /* A removed model has no icon. */ }
            icons.put(i, icon);
        }
        return icons.get(i);
    }

    boolean currentPreset(int i, NBTTagCompound state) {
        var value = rowProfile(i);
        return value != null && state.hasKey("hatchProfile", 10) && value.equals(state.getCompoundTag("hatchProfile"));
    }

    static int maxTier(HologramState state) {
        return state.data.hasKey("hatchTierMax", 3)
            ? Math.min(GTValues.VN.length - 1, state.data.getInteger("hatchTierMax"))
            : -1;
    }

    static ItemStack stack(HologramState state, int row) {
        if (row < 0) return null;
        if (row < 36) return inventory(Minecraft.getMinecraft(), row);
        return source(state, row - 36);
    }

    static ItemStack inventory(Minecraft mc, int row) {
        int slot = HologramPaletteChoices.inventorySlot(row);
        return mc == null || mc.thePlayer == null || slot < 0 ? null : mc.thePlayer.inventory.mainInventory[slot];
    }

    static ItemStack source(HologramState state, int index) {
        var source = state.data.getTagList("materialChoices", 10);
        return index >= 0 && index < source.tagCount() ? ItemStack.loadItemStackFromNBT(source.getCompoundTagAt(index))
            : null;
    }

    static int candidate(HologramState.Cell cell, ItemStack sample) {
        if (cell == null || sample == null) return -1;
        int i = cell.candidateIndex(sample);
        return i >= 0 && HologramLocalControllerEdits.matchesCandidate(cell.candidates.get(i), sample)
            && HologramLocalControllerEdits.canPinNativeTarget(cell, sample) ? i : -1;
    }

    void pickSample(int row, HologramState state) {
        clear();
        if (row < 0) {
            kind = Kind.RESTORE;
            return;
        }
        var picked = stack(state, row);
        if (picked == null) return;
        kind = Kind.SAMPLE;
        chosen = row;
        sample = picked.copy();
    }

    // Preset rows: custom selections first, declared tiers next, then clear.
    void pickPreset(int row, HologramState state) {
        clear();
        if (row >= 0 && row < names.size()) {
            if (presets != null && presets.canApply(names.get(row))) {
                name = names.get(row);
                selectedProfile = rowProfile(row);
                kind = Kind.CUSTOM;
            }
        } else if (row >= names.size() && row <= names.size() + maxTier(state)) {
            kind = Kind.BASIC;
        } else if (row == names.size() + maxTier(state) + 1 && state.data.getBoolean("presetActive")) {
            kind = Kind.CLEAR;
        }
        if (kind != Kind.NONE) chosen = row;
    }

    void writePreset(NBTTagCompound draft, HologramState state, boolean allowed) throws IOException {
        if (!allowed) throw HologramIsoDeclaration.invalidChoice();
        if (kind == Kind.CLEAR) {
            HologramLocalControllerEdits.clearNativePreset(draft);
            return;
        }
        if (kind == Kind.CUSTOM) {
            if (presets == null || account != HologramConfigurationPresets.forClient(Minecraft.getMinecraft())
                || !presets.copyToDraft(name, selectedProfile, draft)) throw HologramIsoDeclaration.invalidChoice();
            return;
        }
        int t = chosen - names.size();
        if (kind != Kind.BASIC || t < 0 || t > maxTier(state)) throw HologramIsoDeclaration.invalidChoice();
        var profile = new NBTTagCompound();
        profile.setInteger("tier", t);
        profile.setBoolean("downgrade", downgrade);
        HologramPaletteChoices.profile(draft, profile, true, true);
    }

    ItemStack verifiedSample(HologramState state) throws IOException {
        if (kind != Kind.SAMPLE || !HologramLocalControllerEdits.matchesCandidate(stack(state, chosen), sample))
            throw HologramIsoDeclaration.invalidChoice();
        return sample;
    }
}
