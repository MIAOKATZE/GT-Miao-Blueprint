// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import gregtech.api.GregTechAPI;
import gregtech.common.blocks.ItemMachines;
import tectech.thing.CustomItemList;

/** The two complete native preview targets, opened on controller-only fixtures. */
public enum HologramDedicatedPreviewSpec {

    FORGE("forge-full", "tectech.thing.metaTileEntity.multi.godforge.MTEForgeOfGods", 7_561),
    CENTER("center-full", "com.miaokatze.gtsr.common.machine.orecenter.MTEMineralIntegrationCenter",
        oneSector() ? 46_947 : 160_544);

    public static final String ENABLED = "gtmb.testlab.previewOnly";
    public static final String SCENARIO = "gtmb.testlab.dedicatedScenario";
    public static final String SECTOR_CHANNEL = "ore_center_sectors";
    public static final int CENTER_SECTORS = oneSector() ? 1 : 6;
    public static final int CENTER_MAIN = 6;

    public final String scenario;
    final String controllerClass;
    public final int expectedCells;

    HologramDedicatedPreviewSpec(String scenario, String controllerClass, int expectedCells) {
        this.scenario = scenario;
        this.controllerClass = controllerClass;
        this.expectedCells = expectedCells;
    }

    private static boolean oneSector() {
        return "cold-one".equals(System.getProperty("gtmb.testlab.formedAction"));
    }

    public static HologramDedicatedPreviewSpec selected() {
        String configured = System.getProperty(SCENARIO, "");
        for (var spec : values()) if (spec.scenario.equals(configured)) return spec;
        throw new IllegalArgumentException("Unknown dedicated cold preview scenario " + configured);
    }

    int controllerId() throws ReflectiveOperationException {
        ItemStack item = this == FORGE ? CustomItemList.Machine_Multi_ForgeOfGods.get(1) : centerController();
        if (item == null || !(item.getItem() instanceof ItemMachines))
            throw new IllegalStateException("Missing registered native controller item " + controllerClass);
        int id = item.getItemDamage();
        if (id <= 0 || id >= GregTechAPI.METATILEENTITIES.length)
            throw new IllegalStateException("Invalid native controller ID " + id + " for " + controllerClass);
        var controller = GregTechAPI.METATILEENTITIES[id];
        if (controller == null || !controllerClass.equals(
            controller.getClass()
                .getName()))
            throw new IllegalStateException("Registered native controller item differs from " + controllerClass);
        return id;
    }

    private static ItemStack centerController() throws ReflectiveOperationException {
        Class<?> items = Class.forName("com.miaokatze.gtsr.common.api.enums.GTSRItemList");
        Object entry = items.getField("OreIntegrationCenter")
            .get(null);
        return (ItemStack) items.getMethod("get", int.class)
            .invoke(entry, 1);
    }

    public static NBTTagCompound centerSettings() {
        var settings = new NBTTagCompound();
        settings.setInteger("main", CENTER_MAIN);
        settings.setBoolean("mainExplicit", true);
        var channels = new NBTTagCompound();
        channels.setInteger(SECTOR_CHANNEL, CENTER_SECTORS);
        settings.setTag("channels", channels);
        return settings;
    }
}
