// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.item.ItemStack;
import net.minecraft.util.StringUtils;

import com.miaokatze.gtmb.client.hologram.HologramCustomHatchPresetView.Kind;
import com.miaokatze.gtmb.client.hologram.HologramCustomHatchPresetView.Model;
import com.miaokatze.gtmb.hologram.HologramHatchPolicy;
import com.miaokatze.gtmb.hologram.HologramHatchPreferences;

import gregtech.api.enums.GTValues;
import gregtech.api.enums.HatchElement;
import gregtech.api.metatileentity.implementations.MTEHatch;
import gregtech.common.blocks.ItemMachines;

/** A client snapshot of the registered model choices, shared by search and editing. */
final class HologramHatchPresetCatalog {

    private static final HatchElement[] COMMON = { HatchElement.InputBus, HatchElement.OutputBus,
        HatchElement.InputHatch, HatchElement.OutputHatch, HatchElement.Energy, HatchElement.Dynamo,
        HatchElement.Maintenance, HatchElement.Muffler };

    /** Filter labels only. Optional add-ons inherit their base model's purpose, never its placement rules. */
    static String purpose(ItemStack stack, String declared) {
        var hatch = HologramUiConfiguration.hatchPrototype(stack);
        if (hatch == null) return declared;
        for (Class<?> type = hatch.getClass(); type != MTEHatch.class; type = type.getSuperclass()) {
            String kind = switch (type.getSimpleName()) {
                case "MTEHatchInputME" -> "me_in";
                case "MTEHatchInputBusME" -> "me_bus_in";
                case "MTEHatchOutputME" -> "me_out";
                case "MTEHatchOutputBusME" -> "me_bus_out";
                case "MTEHatchCraftingInputME", "MTEHatchCraftingInputSlave" -> "me_crafting";
                case "MTEHatchPressureSteamInput", "MTESteamInputHatchGeneric", "MTESteamHubInputHatch", "MTEOverpressureTurbineInputHatch" -> "steam_in";
                case "MTESteamOutputHatch", "MTESteamHubOutputHatch", "MTESteamOutputHatchGeneric" -> "steam_out";
                case "MTESteamCoolingHatch" -> "cooling";
                case "MTEGTSRRedstoneHatch" -> "redstone";
                case "WirelessLinkDynamoHatch" -> "wireless";
                case "MTEHatchDynamoMulti" -> "multi_dynamo";
                case "MTEHatchEnergyMulti" -> "multi_energy";
                default -> null;
            };
            if (kind != null) return "gtmb.hologram.projector.native.palette.kind." + kind;
        }
        if (!declared.isEmpty() && !"仓室".equals(declared)) return declared;
        for (HatchElement role : COMMON)
            if (HologramHatchPolicy.matchesHatch(role, hatch)) return role.getDisplayName();
        return declared;
    }

    final List<Kind> common;
    final List<Kind> all;

    HologramHatchPresetCatalog() {
        Map<HatchElement, List<Model>> roles = new EnumMap<>(HatchElement.class);
        for (HatchElement role : COMMON) roles.put(role, new ArrayList<>());
        Map<String, List<Model>> classes = new LinkedHashMap<>();
        List<ItemStack> registeredHatches = HologramHatchPreferences.registered();
        registeredHatches
            .sort(Comparator.comparingInt(stack -> ((MTEHatch) ItemMachines.getMetaTileEntity(stack)).mTier));
        for (ItemStack stack : registeredHatches) {
            if (!(ItemMachines.getMetaTileEntity(stack) instanceof MTEHatch hatch)) continue;
            Model model = model(stack, hatch);
            for (HatchElement role : COMMON) if (HologramHatchPolicy.matchesHatch(role, hatch)) roles.get(role)
                .add(model);
            classes.computeIfAbsent(HologramHatchPreferences.kind(hatch), ignored -> new ArrayList<>())
                .add(model);
        }
        List<Kind> standard = new ArrayList<>();
        for (HatchElement role : COMMON) {
            List<Model> models = roles.get(role);
            standard.add(new Kind(HologramHatchPreferences.kind(role), role.getDisplayName(), models));
        }
        List<Kind> registered = new ArrayList<>();
        for (Map.Entry<String, List<Model>> entry : classes.entrySet()) {
            List<Model> variants = entry.getValue();
            registered.add(
                new Kind(
                    entry.getKey(),
                    variants.get(0)
                        .name(),
                    variants));
        }
        registered.sort(
            Comparator.comparing(Kind::name, String.CASE_INSENSITIVE_ORDER)
                .thenComparing(Kind::id));
        common = Collections.unmodifiableList(standard);
        all = Collections.unmodifiableList(registered);
    }

    static Model model(ItemStack stack, MTEHatch hatch) {
        int tierIndex = hatch.mTier;
        String tier = tierIndex >= 0 && tierIndex < GTValues.VN.length ? GTValues.VN[tierIndex] : "";
        String name = StringUtils.stripControlCodes(stack.getDisplayName());
        if (!tier.isEmpty() && name.startsWith(tier + " ")) name = name.substring(tier.length() + 1);
        return new Model(stack.getItemDamage(), hatch.getMetaName(), name, tier);
    }
}
