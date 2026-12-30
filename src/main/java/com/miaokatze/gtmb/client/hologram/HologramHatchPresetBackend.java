// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

import net.minecraft.nbt.NBTTagCompound;

import com.miaokatze.gtmb.client.hologram.HologramCustomHatchPresetView.Entry;
import com.miaokatze.gtmb.client.hologram.HologramCustomHatchPresetView.Model;
import com.miaokatze.gtmb.hologram.HologramHatchPreferences;

import gregtech.api.metatileentity.implementations.MTEHatch;
import gregtech.common.blocks.ItemMachines;

final class HologramHatchPresetBackend implements HologramCustomHatchPresetView.Backend {

    private final HologramConfigurationPresets store;
    private final Predicate<NBTTagCompound> mayApply;
    private final Consumer<NBTTagCompound> apply;
    private final Consumer<NBTTagCompound> customApply;

    HologramHatchPresetBackend(HologramConfigurationPresets store, Predicate<NBTTagCompound> mayApply,
        Consumer<NBTTagCompound> apply, Consumer<NBTTagCompound> customApply) {
        this.store = store;
        this.mayApply = mayApply;
        this.apply = apply;
        this.customApply = customApply;
    }

    @Override
    public List<String> names() {
        return store.names();
    }

    @Override
    public Entry get(String name) {
        NBTTagCompound profile = store.get(name);
        if (profile == null) return null;
        if (!HologramHatchPreferences.isSelection(profile)) return new Entry(Collections.emptyMap(), true);
        Map<String, Model> models = new LinkedHashMap<>();
        try {
            for (var choice : HologramHatchPreferences.decode(profile)) {
                var item = HologramHatchPreferences.resolve(choice);
                Model model = item != null && ItemMachines.getMetaTileEntity(item) instanceof MTEHatch hatch
                    ? HologramHatchPresetCatalog.model(item, hatch)
                    : new Model(
                        choice.id(),
                        choice.nativeName(),
                        HologramUiText.projectorOr("native.hatch_presets.missing_model", "缺少型号"),
                        "");
                models.put(choice.kind(), model);
            }
        } catch (IllegalArgumentException unreadable) {
            return new Entry(Collections.emptyMap(), true);
        }
        return new Entry(models, false);
    }

    @Override
    public void save(String previous, String name, Map<String, Model> models) throws IOException {
        String item = HologramHatchPreferences.machineItem();
        List<HologramHatchPreferences.Choice> choices = new ArrayList<>();
        models.forEach(
            (kind, model) -> choices
                .add(new HologramHatchPreferences.Choice(kind, model.id(), item, model.nativeName())));
        try {
            store.save(previous, name, HologramHatchPreferences.encode(choices));
        } catch (IllegalArgumentException invalid) {
            throw new IOException(
                HologramUiText.projectorOr("native.hatch_presets.invalid_selection", "选型表无效，请重新选择仓室。"),
                invalid);
        }
    }

    @Override
    public void rename(String previous, String name) throws IOException {
        store.rename(previous, name);
    }

    @Override
    public void delete(String name) throws IOException {
        store.delete(name);
    }

    @Override
    public boolean canApply(String name) {
        NBTTagCompound profile = store.get(name);
        if (!mayApply.test(profile)) return false;
        try {
            return !HologramHatchPreferences.available(profile)
                .isEmpty();
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    @Override
    public void apply(String name) {
        if (canApply(name)) apply.accept(store.get(name));
    }

    @Override
    public void customApply(String name) {
        if (canApply(name)) customApply.accept(store.get(name));
    }

    @Override
    public boolean canImport() {
        return store.canImport();
    }

    @Override
    public int importLegacy() throws IOException {
        return store.importLegacy();
    }

    /** Read the same account-scoped selection as the full editor, without invoking its screen action. */
    boolean copyToDraft(String name, NBTTagCompound selected, NBTTagCompound draft) {
        var now = store.get(name);
        if (selected == null || !selected.equals(now) || !canApply(name)) return false;
        HologramPaletteChoices.profile(draft, now, false, true);
        return true;
    }

    NBTTagCompound profile(String name) {
        return store.get(name);
    }
}
