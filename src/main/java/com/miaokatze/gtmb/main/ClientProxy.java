// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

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
