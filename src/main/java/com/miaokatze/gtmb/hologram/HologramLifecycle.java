// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import net.minecraft.entity.player.EntityPlayerMP;

import com.miaokatze.gtmb.util.ServerTaskScheduler;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.PlayerEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

/** Drives construction exclusively on the server thread. */
public final class HologramLifecycle {

    public static void nativeSiteChanged(net.minecraft.world.World world, int x, int y, int z, boolean notification) {
        HologramNativeProjectionJob.worldChanged(world, x, y, z, false, notification);
    }

    @SubscribeEvent
    public void chunkUnloaded(net.minecraftforge.event.world.ChunkEvent.Unload event) {
        var chunk = event.getChunk();
        HologramNativeProjectionJob.worldChanged(event.world, chunk.xPosition, 0, chunk.zPosition, true, false);
    }

    @SubscribeEvent
    public void worldUnloaded(net.minecraftforge.event.world.WorldEvent.Unload event) {
        if (!event.world.isRemote) HologramNativeProjectionJob.worldUnloaded(event.world);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onServerTickStart(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.START) HologramWorkBudget.startServerTick();
    }

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.START) HologramCutService.startupRecovery();
        if (event.phase == TickEvent.Phase.END) try {
            HologramAeCraftingOrders.tick();
            HologramDemolition.tick();
            HologramService.tick();
            long deadline = System.nanoTime() + Math.max(5_000_000L, HologramWorkBudget.tickNanos());
            HologramPrepaidMaterials
                .tickDeferred(Math.min(deadline, System.nanoTime() + HologramWorkBudget.SLICE_NANOS));
            HologramNetwork.tickStockNativeServer(deadline);
            HologramConstructionJobs.tick(deadline);
            HologramPrivateNativeServer.tickLive();
        } finally {
            HologramWorkBudget.endServerTick();
        }
    }

    @SubscribeEvent
    public void loggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.player instanceof EntityPlayerMP player) {
            HologramWorkspace.revokeActionEndpoint(player);
            HologramDemolition.cancel(player);
            HologramCutService.disconnected(player);
            HologramAeCraftingOrders.cancel(player, "玩家已离线，AE 缺料订单已取消");
            if (!HologramConstructionJobs.active(player)) HologramConstructionJournal.compactSettled(player);
        }
    }

    @SubscribeEvent
    public void loggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.player instanceof EntityPlayerMP player) {
            HologramWorkspace.publishActionEndpoint(player, false);
            HologramAeCraftingOrders.recoverOrphans(player);
            HologramDemolition.resumeRecovery(player);
            recoverPrepaidAfterBinding(player);
        }
    }

    @SubscribeEvent
    public void respawned(PlayerEvent.PlayerRespawnEvent event) {
        if (event.player instanceof EntityPlayerMP player) {
            HologramWorkspace.publishActionEndpoint(player, true);
            HologramDemolition.resumeRecovery(player);
            recoverPrepaidAfterBinding(player);
        }
    }

    private static void recoverPrepaidAfterBinding(EntityPlayerMP player) {
        if (HologramWorkspace.actionPlayer(player.getUniqueID()) == player) recoverPrepaid(player);
        else ServerTaskScheduler.scheduleServerTask(() -> recoverPrepaid(player));
    }

    static void recoverPrepaid(EntityPlayerMP player) {
        if (HologramWorkspace.actionPlayer(player.getUniqueID()) != player) return;
        try {
            HologramPrepaidMaterials.resume(player);
        } catch (RuntimeException | LinkageError failure) {
            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.warn("Prepaid construction recovery retained", failure);
        }
    }

    @SubscribeEvent
    public void changedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (event.player instanceof EntityPlayerMP player && event.fromDim != event.toDim
            && player.dimension == event.toDim) HologramWorkspace.publishActionDimension(player);
    }
}
