// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.main;

import com.miaokatze.gtmb.client.hologram.HologramClient;

public final class ClientProxy extends CommonProxy {

    private static com.miaokatze.gtmb.api.GTMBExtensions.Registration carpentersRenderer;

    @Override
    public boolean hologramTaskBusy() {
        return com.miaokatze.gtmb.client.hologram.HologramBackgroundTasks.busy();
    }

    @Override
    public void preInit() {
        super.preInit();
        com.miaokatze.gtmb.client.hologram.HologramEditorNativeTheme.install();
        com.miaokatze.gtmb.hologram.HologramLibraryFacade
            .configureClientGameDirectory(net.minecraft.client.Minecraft.getMinecraft().mcDataDir.toPath());
    }

    @Override
    public void init() {
        super.init();
        com.miaokatze.gtmb.hologram.HologramNativeStructurePreview.install();
        HologramClient.install();
        com.miaokatze.gtmb.client.hologram.HologramConflictDialog.install();
        com.miaokatze.gtmb.client.hologram.HologramOrderClient.install();
        com.miaokatze.gtmb.client.hologram.HologramAssemblyAnimation.install();
        com.miaokatze.gtmb.client.hologram.HologramClientRemoteNativePlacement.install();
        com.miaokatze.gtmb.client.hologram.HologramClientStockNative.install();
        if (cpw.mods.fml.common.Loader.isModLoaded("CarpentersBlocks"))
            carpentersRenderer = com.miaokatze.gtmb.client.compat.carpenters.CarpentersClientCompatibility.install();
        if (cpw.mods.fml.common.Loader.isModLoaded("cookingforblockheads"))
            com.miaokatze.gtmb.client.compat.cookingforblockheads.CookingForBlockheadsClientCompatibility.initialize();
        com.miaokatze.gtmb.client.compat.botania.BotaniaClientCompatibility.initialize();
        com.miaokatze.gtmb.client.compat.extrautilities.ExtraUtilitiesClientCompatibility.initialize();
        com.miaokatze.gtmb.client.compat.floodlights.FloodLightsClientCompatibility.initialize();
        com.miaokatze.gtmb.client.compat.storagedrawers.StorageDrawersClientCompatibility.initialize();
    }
}
