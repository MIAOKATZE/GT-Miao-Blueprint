// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.concurrent.TimeUnit;

import net.minecraft.nbt.NBTTagCompound;

/** Correlated preparation activity. Repeated heartbeats have a finite stall allowance. */
final class HologramSavePreparationProgress {

    private static final long STALL_NANOS = TimeUnit.MINUTES.toNanos(10);
    private final HologramProgress.Tracker tracker = new HologramProgress.Tracker();
    private String phase = "", detail = "";
    private long done = -1, total = -1, advancedAt;
    private final java.util.Map<String, Long> completed = new java.util.HashMap<>();

    boolean receive(NBTTagCompound event, long task, String session, long sequence, long revision, long now) {
        String nextPhase = event.getString("phase");
        if (task <= 0 || event.getLong("clientTaskToken") != task
            || !session.equals(event.getString("session"))
            || sequence != event.getLong("uiSequence")
            || revision != event.getLong("planRevision")
            || !(nextPhase.startsWith("snapshot.") || nextPhase.equals("library.prepare"))) return false;
        long nextDone = event.getLong("done"), nextTotal = event.getLong("total");
        String nextDetail = event.getString("detail");
        if (nextDone < 0 || nextTotal < 0 || nextTotal > 0 && nextDone > nextTotal) return false;
        if (phase.equals(nextPhase) && detail.equals(nextDetail) && nextTotal == total && nextDone < done) return false;
        String stage = nextPhase + ":" + nextDetail;
        Long previous = completed.get(stage);
        if (previous != null && nextDone < previous) return false;
        if (previous == null && completed.size() >= 32) return false;
        if (advancedAt != 0 && now - advancedAt > STALL_NANOS) return false;
        if (previous == null || nextDone > previous) advancedAt = now;
        completed.put(stage, nextDone);
        phase = nextPhase;
        detail = nextDetail;
        done = nextDone;
        total = nextTotal;
        tracker.update("save:" + task, phase, detail, done, total, event.getString("unit"), false, now);
        return true;
    }

    HologramProgress view(long now) {
        return tracker.view(now);
    }

    boolean stalled(long now) {
        return advancedAt != 0 && now - advancedAt > STALL_NANOS;
    }

    void clear() {
        tracker.clear();
        phase = detail = "";
        done = total = -1;
        advancedAt = 0;
        completed.clear();
    }
}
