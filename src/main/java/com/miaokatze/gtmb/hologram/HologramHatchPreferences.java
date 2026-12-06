// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.github.bsideup.jabel.Desugar;

import gregtech.api.GregTechAPI;
import gregtech.api.enums.HatchElement;
import gregtech.api.interfaces.IHatchElement;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEHatch;
import gregtech.common.blocks.ItemMachines;

/** A reusable model selection. Quantities belong to the structure that consumes it. */
public final class HologramHatchPreferences {

    private static final String VERSION = "selectionVersion";
    private static final String ROLE = "role.", CLASS = "class.";
    public static final String RESULT_PREFIX = "HATCH_SELECTION_RESULT ";
    static final int MAX_TYPES = 128;
    static final int MAX_MODELS = 512;

    private HologramHatchPreferences() {}

    @Desugar
    public record Choice(String kind, int id, String item, String nativeName) {}

    public static boolean isSelection(NBTTagCompound profile) {
        return profile.hasKey(VERSION);
    }

    public static String kind(HatchElement role) {
        return ROLE + role.name();
    }

    public static String kind(MTEHatch hatch) {
        return CLASS + hatch.getClass()
            .getName();
    }

    public static String machineItem() {
        if (GregTechAPI.sBlockMachines == null) return "";
        Item item = Item.getItemFromBlock(GregTechAPI.sBlockMachines);
        if (item == null) return "";
        String name = Item.itemRegistry.getNameForObject(item);
        return name == null ? "" : name;
    }

    public static List<ItemStack> registered() {
        List<ItemStack> hatches = new ArrayList<>();
        if (GregTechAPI.sBlockMachines == null) return hatches;
        for (int id = 0; id < GregTechAPI.METATILEENTITIES.length; id++) {
            if (GregTechAPI.METATILEENTITIES[id] instanceof MTEHatch)
                hatches.add(new ItemStack(GregTechAPI.sBlockMachines, 1, id));
        }
        return hatches;
    }

    public static NBTTagCompound encode(Collection<Choice> choices) {
        NBTTagCompound result = new NBTTagCompound();
        result.setInteger(VERSION, 1);
        NBTTagList models = new NBTTagList();
        for (Choice choice : choices) {
            NBTTagCompound row = new NBTTagCompound();
            row.setString("kind", choice.kind());
            row.setInteger("id", choice.id());
            row.setString("item", choice.item());
            row.setString("nativeName", choice.nativeName());
            models.appendTag(row);
        }
        result.setTag("models", models);
        decode(result);
        return result;
    }

    public static List<Choice> decode(NBTTagCompound profile) {
        if (!profile.hasKey(VERSION, 3) || profile.getInteger(VERSION) != 1
            || !profile.hasKey("models", 9)
            || profile.func_150296_c()
                .size() != 2)
            throw invalid();
        NBTTagList rows = profile.getTagList("models", 10);
        if (rows.tagCount() > MAX_TYPES || !profile.getTag("models")
            .equals(rows)) throw invalid();
        Set<String> kinds = new HashSet<>();
        List<Choice> choices = new ArrayList<>(rows.tagCount());
        for (int i = 0; i < rows.tagCount(); i++) {
            NBTTagCompound row = rows.getCompoundTagAt(i);
            Choice choice = new Choice(
                row.getString("kind"),
                row.getInteger("id"),
                row.getString("item"),
                row.getString("nativeName"));
            if (row.func_150296_c()
                .size() != 4 || !row.hasKey("id", 3)
                || choice.id() < 0
                || choice.id() > Short.MAX_VALUE
                || !validText(choice.kind())
                || !validText(choice.item())
                || !validText(choice.nativeName())
                || !(choice.kind()
                    .startsWith(ROLE)
                    || choice.kind()
                        .startsWith(CLASS))
                || !kinds.add(choice.kind())) throw invalid();
            choices.add(choice);
        }
        return choices;
    }

    static Map<Integer, ItemStack> available(NBTTagCompound profile) {
        Map<Integer, ItemStack> result = new LinkedHashMap<>();
        for (Choice choice : decode(profile)) {
            ItemStack sample = resolve(choice);
            if (sample != null) result.putIfAbsent(choice.id(), sample);
        }
        return result;
    }

    public static ItemStack resolve(Choice choice) {
        int id = choice.id();
        if (id < 0 || id >= GregTechAPI.METATILEENTITIES.length
            || !(GregTechAPI.METATILEENTITIES[id] instanceof MTEHatch hatch)
            || !choice.nativeName()
                .equals(hatch.getMetaName())
            || !choice.item()
                .equals(machineItem()))
            return null;
        if (choice.kind()
            .startsWith(ROLE)) {
            HatchElement role;
            try {
                role = HatchElement.valueOf(
                    choice.kind()
                        .substring(ROLE.length()));
            } catch (IllegalArgumentException unavailable) {
                return null;
            }
            if (!HologramHatchPolicy.matchesHatch(role, hatch)) return null;
        } else if (!kind(hatch).equals(choice.kind())) return null;
        return new ItemStack(GregTechAPI.sBlockMachines, 1, id);
    }

    /** Compare the actual GT roles of a required model and a selected model. */
    static boolean sameFamily(ItemStack base, ItemStack sample) {
        var original = ItemMachines.getMetaTileEntity(base);
        var selected = ItemMachines.getMetaTileEntity(sample);
        if (original == null || selected == null) return false;
        if (original.getClass()
            .isInstance(selected)) return true;
        for (HatchElement role : HatchElement.values()) {
            if (HologramHatchPolicy.matchesHatch(role, original) && HologramHatchPolicy.matchesHatch(role, selected))
                return true;
        }
        return false;
    }

    static int desiredCount(Map<IHatchElement<?>, Integer> remaining, ItemStack sample, boolean alreadyPresent) {
        IMetaTileEntity tile = ItemMachines.getMetaTileEntity(sample);
        if (tile == null) return 0;
        boolean required = false;
        int count = 0;
        for (var row : remaining.entrySet()) {
            int credit = credit(row.getKey(), tile);
            if (credit == 0) continue;
            required = true;
            count = Math.max(count, (row.getValue() + credit - 1) / credit);
        }
        return required ? count : alreadyPresent ? 0 : 1;
    }

    static void credit(Map<IHatchElement<?>, Integer> remaining, ItemStack sample, int count) {
        IMetaTileEntity tile = ItemMachines.getMetaTileEntity(sample);
        if (tile != null) remaining.replaceAll((role, needed) -> Math.max(0, needed - credit(role, tile) * count));
    }

    static String result(NBTTagCompound profile, Collection<Integer> installed, int missing) {
        Set<Integer> skipped = new HashSet<>();
        for (Choice choice : decode(profile))
            if (resolve(choice) == null || !installed.contains(choice.id())) skipped.add(choice.id());
        return RESULT_PREFIX + missing + " " + skipped.size();
    }

    private static int credit(IHatchElement<?> role, IMetaTileEntity tile) {
        return HologramHatchPolicy.contribution(role, tile);
    }

    private static boolean validText(String value) {
        return !value.isEmpty() && value.length() <= 256;
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("仓室选型表无效，请重新选择仓室。");
    }
}
