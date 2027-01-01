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
            HologramControllerSelection.tick(deadline);
            HologramConstructionJobs.tick(deadline);
            HologramPrivateNativeServer.tickLive();
            HologramProjectionRequests.tick(deadline);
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
            HologramAeCraftingOrders.disconnected(player);
            HologramOrderCenter.disconnected(player);
            if (!HologramConstructionJobs.active(player)) HologramConstructionJournal.compactSettled(player);
        }
    }

    @SubscribeEvent
    public void loggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.player instanceof EntityPlayerMP player) {
            HologramWorkspace.publishActionEndpoint(player, false);
            HologramAeCraftingOrders.recoverOrphans(player);
            HologramOrderCenter.changed(player);
            HologramDemolition.resumeRecovery(player);
            recoverPrepaidAfterBinding(player);
        }
    }

    @SubscribeEvent
    public void respawned(PlayerEvent.PlayerRespawnEvent event) {
        if (event.player instanceof EntityPlayerMP player) {
            HologramAeCraftingOrders.disconnected(player);
            HologramOrderCenter.disconnected(player);
            HologramWorkspace.publishActionEndpoint(player, true);
            HologramAeCraftingOrders.resume(player);
            HologramOrderCenter.changed(player);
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
            && player.dimension == event.toDim) {
            HologramAeCraftingOrders.disconnected(player);
            HologramOrderCenter.disconnected(player);
            HologramWorkspace.publishActionDimension(player);
            HologramAeCraftingOrders.resume(player);
            HologramOrderCenter.changed(player);
        }
    }
}
