// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.main;

import com.miaokatze.gtmb.hologram.HologramLifecycle;
import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.hologram.HologramService;
import com.miaokatze.gtmb.register.ProjectorRegistry;
import com.miaokatze.gtmb.util.ServerTaskScheduler;

import cpw.mods.fml.common.FMLCommonHandler;

/** 专用服务器入口；客户端类只由客户端代理加载。 */
public class CommonProxy {

    /** Common item rendering never links the client task owner on a dedicated server. */
    public boolean hologramTaskBusy() {
        return false;
    }

    private static volatile boolean engineReady;

    public static boolean isEngineReady() {
        return engineReady;
    }

    public void preInit() {
        ProjectorRegistry.registerItem();
        FMLCommonHandler.instance()
            .bus()
            .register(ServerTaskScheduler.INSTANCE);
    }

    public void init() {
        ProjectorRegistry.registerRecipe();
        HologramNetwork.init();
        net.minecraftforge.common.MinecraftForge.EVENT_BUS
            .register(com.miaokatze.gtmb.hologram.HologramDemolition.DROPS);
        HologramLifecycle lifecycle = new HologramLifecycle();
        FMLCommonHandler.instance()
            .bus()
            .register(lifecycle);
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(lifecycle);
        engineReady = true;
    }

    public void postInit() {
        com.miaokatze.gtmb.compat.BlueprintCompatibility.initialize();
    }

    public void serverStopping() {
        try {
            com.miaokatze.gtmb.hologram.HologramNativeLocalConstruction.stopServer();
        } finally {
            com.miaokatze.gtmb.hologram.HologramCutService.clear();
            HologramService.clear();
            ServerTaskScheduler.clear();
        }
    }
}
