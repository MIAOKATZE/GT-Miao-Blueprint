// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

/** Tick orchestration over connected server-owned sessions. Each workflow owns its continuation. */
final class HologramWorkspaceScheduler {

    // Server-thread scratch only. tick() cannot re-enter; never retain player/world references between ticks.
    private static final java.util.List<HologramSession> ROUND = new java.util.ArrayList<>();
    private static final java.util.function.Consumer<HologramSession> COLLECT = ROUND::add;
    private static int nextSession;
    private static int[] candidates = new int[0];
    private static boolean ticking;

    private HologramWorkspaceScheduler() {}

    static void tick() {
        if (ticking || !HologramWorkspace.hasSessions()) return;
        ticking = true;
        long started = HologramRuntimeMetrics.start();
        try {
            HologramWorkspace.snapshot(COLLECT);
            ROUND.removeIf(HologramWorkspace::detachIfOffline);
            runRound(
                ROUND,
                HologramWorkspaceScheduler::tickSession,
                HologramWorkspaceScheduler::continueSession,
                HologramWorkspaceScheduler::potential,
                HologramWorkspaceScheduler::canContinue,
                System::nanoTime,
                HologramWorkBudget.tickNanos());
        } finally {
            ROUND.clear();
            ticking = false;
            HologramRuntimeMetrics.finish(HologramRuntimeMetrics.Activity.WORKSPACE_TICK, started);
        }
    }

    /** Clock/operation ports keep fairness independently testable without fake world transactions. */
    static <T> void runRound(java.util.List<T> sessions, java.util.function.Consumer<T> operation,
        java.util.function.LongSupplier clock, long budget) {
        runRound(sessions, operation, operation, session -> false, clock, budget);
    }

    static <T> void runRound(java.util.List<T> sessions, java.util.function.Consumer<T> operation,
        java.util.function.Consumer<T> continuation, java.util.function.Predicate<T> canContinue,
        java.util.function.LongSupplier clock, long budget) {
        runRound(sessions, operation, continuation, canContinue, canContinue, clock, budget);
    }

    static <T> void runRound(java.util.List<T> sessions, java.util.function.Consumer<T> operation,
        java.util.function.Consumer<T> continuation, java.util.function.Predicate<T> potential,
        java.util.function.Predicate<T> canContinue, java.util.function.LongSupplier clock, long budget) {
        if (sessions.isEmpty()) return;
        int start = Math.floorMod(nextSession, sessions.size()), visited = 0;
        long deadline = clock.getAsLong() + budget;
        HologramWorkBudget.begin(deadline, clock);
        try {
            while (visited < sessions.size() && (visited == 0 || clock.getAsLong() < deadline)) {
                T session = sessions.get((start + visited) % sessions.size());
                visited++;
                HologramWorkBudget.quota(clock.getAsLong() + HologramWorkBudget.SLICE_NANOS);
                operation.accept(session);
            }
            nextSession = (start + visited) % sessions.size();
            // Only seats without work leave the round. Waiting workers can still wake during a peer slice.
            // Subsequent passes only compact the ready set. Store indices, not owner/world references.
            if (visited < sessions.size() || clock.getAsLong() >= deadline) return;
            int count = 0;
            for (int offset = 0; offset < sessions.size(); offset++) {
                int index = (start + offset) % sessions.size();
                if (!potential.test(sessions.get(index))) continue;
                if (candidates.length < sessions.size()) candidates = new int[sessions.size()];
                candidates[count++] = index;
            }
            while (count > 0 && clock.getAsLong() < deadline) {
                int active = 0;
                for (int i = 0; i < count; i++) if (canContinue.test(sessions.get(candidates[i]))) active++;
                if (active == 0) break;
                boolean progressed = false;
                for (int offset = 0; offset < count && clock.getAsLong() < deadline; offset++) {
                    int index = candidates[offset];
                    T session = sessions.get(index);
                    // The previous continuation may revoke this peer or complete its task.
                    if (!canContinue.test(session)) continue;
                    long before = clock.getAsLong();
                    long share = Math.max(1L, (deadline - before) / Math.max(1, active--));
                    HologramWorkBudget.quota(before + share);
                    continuation.accept(session);
                    progressed |= clock.getAsLong() > before;
                    nextSession = (index + 1) % sessions.size();
                }
                if (!progressed || clock.getAsLong() >= deadline) break;
                int ready = 0;
                for (int i = 0; i < count; i++) {
                    int index = candidates[i];
                    if (potential.test(sessions.get(index))) candidates[ready++] = index;
                }
                count = ready;
            }
        } finally {
            if (visited < sessions.size()) nextSession = (start + visited) % sessions.size();
            HologramWorkBudget.end();
        }
    }

    private static boolean canAdvanceImport(HologramArea area) {
        if (!area.importing || "declarations".equals(area.importPhase)) return false;
        return !"canonicalize".equals(area.importPhase) || area.preparation != null && area.preparation.ready();
    }

    private static boolean potential(HologramSession s) {
        if (s.nativeCompactStart != null || s.stockNativePrivate) return false;
        if (s.cancelled || s.libraryWorld != s.player.worldObj) return false;
        HologramArea area = HologramWorkspace.AREAS.get(s.player.getUniqueID());
        // tickSession already checked the live tool and world. Revalidate before any extra slice, not for an idle seat.
        return s.capturePending || s.voucherCoverageTask != null
            || s.attachmentTask != null
            || s.localPlanPending
            || HologramMaterialAccess.hasPendingMaterialChoices(s)
            || (area != null && area.importing)
            || HologramSnapshotPreparation.pending(s);
    }

    private static boolean canContinue(HologramSession s) {
        if (s.nativeCompactStart != null || s.stockNativePrivate
            || s.cancelled
            || s.libraryWorld != s.player.worldObj
            || HologramWorkspace.find(s.player.getUniqueID()) != s
            || !HologramSessionPolicy.tickValid(s)) return false;
        HologramArea area = HologramWorkspace.AREAS.get(s.player.getUniqueID());
        if (s.capturePending) return HologramControllerCapture.canContinue(s);
        if (HologramStructureProjection.canAdvance(s)) return true;
        if (area != null && area.importing) return canAdvanceImport(area) || HologramSnapshotPreparation.canAdvance(s);
        return s.voucherCoverageTask != null || s.attachmentTask != null && s.attachmentTask.ready()
            || s.localPlanPending && s.localPlanError.isEmpty()
            || HologramMaterialAccess.hasPendingMaterialChoices(s)
            || HologramSnapshotPreparation.canAdvance(s);
    }

    private static void continueSession(HologramSession s) {
        if (s.voucherCoverageTask != null) {
            s.voucherCoverageTask.tick();
            s.invalidateControllerCheck();
            return;
        }
        if (s.attachmentTask != null) {
            s.attachmentTask.tick();
            s.invalidateControllerCheck();
            return;
        }
        if (s.capturePending) {
            HologramBuildPreparation.tickPending(s);
            s.invalidateControllerCheck();
            return;
        }
        if (HologramStructureProjection.pending(s)) {
            HologramStructureProjection.tick(s);
            s.invalidateControllerCheck();
            return;
        }
        HologramArea area = HologramWorkspace.AREAS.get(s.player.getUniqueID());
        if (area != null && area.importing) {
            if (canAdvanceImport(area)) {
                HologramAreaWorkflow.tickImport(s, area);
                s.invalidateControllerCheck();
            } else HologramSnapshotPreparation.tick(s);
        } else if (s.localPlanPending && s.localPlanError.isEmpty()) {
            HologramDeferredPlanRefresh.tick(s);
            s.invalidateControllerCheck();
        } else if (HologramMaterialAccess.hasPendingMaterialChoices(s)) {
            HologramMaterialAccess.tickMaterialChoices(s);
        } else HologramSnapshotPreparation.tick(s);
    }

    private static void tickSession(HologramSession s) {
        if (s.stockNativePrivate) return;
        HologramWorkspace.pruneRemovedController(s.player);
        if (HologramWorkspace.find(s.player.getUniqueID()) != s) return;
        if (s.voucherCoverageTask != null) {
            s.voucherCoverageTask.tick();
            s.invalidateControllerCheck();
            return;
        }
        if (s.attachmentTask != null) {
            s.attachmentTask.tick();
            s.invalidateControllerCheck();
            return;
        }
        if (!HologramSessionPolicy.tickValid(s) || s.libraryWorld != s.player.worldObj) {
            HologramDeferredPlanRefresh.suspend(s);
            HologramMaterialAccess.clearPendingMaterialChoices(s);
            HologramProjectorWorkflow.libraryCloseUi(s);
            if (!HologramWorkspace.areaSessionOwned(s)) HologramWorkspace.clearAreaSelection(s);
        }
        if (HologramExecutionReview.tick(s)) {
            s.invalidateControllerCheck();
            return;
        }
        HologramArea area = HologramWorkspace.AREAS.get(s.player.getUniqueID());
        if (area != null && area.importing && !HologramSessionPolicy.valid(s) && HologramWorkspace.areaSessionOwned(s))
            return;
        if (area != null && area.importing) {
            HologramAreaWorkflow.tickImport(s, area);
            s.invalidateControllerCheck();
            // The published selection baseline is independent of the private staging import. Keep
            // its pending UI snapshot moving while preserving the scheduler's shared tick deadline.
            long snapshotDeadline = HologramWorkBudget.deadline(2_000_000L);
            if (HologramWorkspace.find(s.player.getUniqueID()) == s && area.importing
                && !s.capturePending
                && System.nanoTime() < snapshotDeadline) HologramSnapshotPreparation.tick(s);
            return;
        }
        if (s.capturePending) {
            HologramBuildPreparation.tickPending(s);
            s.invalidateControllerCheck();
            return;
        }
        if (s.localPlanPending) {
            if (!s.localPlanError.isEmpty() && HologramSnapshotPreparation.tick(s)) return;
            HologramDeferredPlanRefresh.tick(s);
            s.invalidateControllerCheck();
            return;
        }
        if (HologramMaterialAccess.hasPendingMaterialChoices(s)) {
            HologramMaterialAccess.tickMaterialChoices(s);
        }
        HologramSnapshotPreparation.tick(s);
    }
}
