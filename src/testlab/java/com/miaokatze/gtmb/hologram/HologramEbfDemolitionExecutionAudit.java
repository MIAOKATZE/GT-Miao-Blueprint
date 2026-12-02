// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.util.UUID;

import net.minecraft.entity.player.EntityPlayerMP;

/** Test-only, per-run cut point at a cursor between two real native harvests. */
public final class HologramEbfDemolitionExecutionAudit {

    private static volatile int holdAt = -1;
    private static volatile int reached = -1;
    private static volatile boolean drainFirst;
    private static volatile UUID watchedActor;
    private static volatile boolean settlementStarted;
    private static volatile ServerStamp settlement, delivery;

    public static final class ServerStamp {

        public final long nanos, worldTick;

        private ServerStamp(EntityPlayerMP player) {
            nanos = System.nanoTime();
            worldTick = player.worldObj.getTotalWorldTime();
        }
    }

    public static void arm(int cell) {
        arm(cell, false);
    }

    public static void arm(int cell, boolean drainFirstRemoval) {
        reached = -1;
        drainFirst = drainFirstRemoval;
        holdAt = cell;
    }

    public static boolean pause(int next) {
        if (next != holdAt) return false;
        if (drainFirst && next == 1 && reached != next) {
            // Submit the first removal's queued native updates before waiting for its GT recheck.
            try (var ignored = HologramMachineUpdateBatch.pauseForDrain()) {}
        }
        reached = next;
        return true;
    }

    public static boolean held(int next) {
        return reached == next;
    }

    public static void resume() {
        holdAt = -1;
    }

    public static void watchSettlement(UUID actor) {
        settlement = null;
        delivery = null;
        settlementStarted = false;
        watchedActor = actor;
    }

    public static void settlementEntered(EntityPlayerMP player) {
        if (player.getUniqueID()
            .equals(watchedActor)) settlementStarted = true;
    }

    public static void settlementReturned(EntityPlayerMP player) {
        if (settlementStarted && player.getUniqueID()
            .equals(watchedActor)) settlement = new ServerStamp(player);
    }

    /** The first real recovery flush returning with the terminal job's world-drop ledger clear. */
    public static void recoveryFlushed(EntityPlayerMP player) {
        if (settlementStarted && delivery == null
            && player.getUniqueID()
                .equals(watchedActor)
            && !HologramMaterials.Context.pendingWorldRecovery(player)) delivery = new ServerStamp(player);
    }

    public static ServerStamp settlement() {
        return settlement;
    }

    public static ServerStamp delivery() {
        return delivery;
    }

    private HologramEbfDemolitionExecutionAudit() {}
}
