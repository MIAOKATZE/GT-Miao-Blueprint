// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** The existing bounded client preparation worker owns file I/O and detached model indexing. */
final class HologramClientPreparation {

    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(8),
        job -> {
            Thread thread = new Thread(job, "GTMB client model preparation");
            thread.setDaemon(true);
            return thread;
        });

    private HologramClientPreparation() {}

    static final int SYNCHRONOUS_INDEX_ROWS = 8192;

    /** Resolve game-facing descriptors on the client thread, then let one worker own the detached index. */
    static boolean queueIndex(net.minecraft.client.Minecraft client, HologramState.Preparation preparation, long nanos,
        java.util.function.BooleanSupplier current, java.util.function.BiConsumer<HologramState, Throwable> complete) {
        var index = preparation.detachSiteIndex(nanos);
        if (index == null) return true;
        try {
            execute(() -> {
                try {
                    HologramState state = index.finish(current);
                    if (state != null) client.func_152344_a(() -> complete.accept(state, null));
                } catch (RuntimeException | LinkageError failure) {
                    client.func_152344_a(() -> complete.accept(null, failure));
                }
            });
            return true;
        } catch (java.util.concurrent.RejectedExecutionException busy) {
            preparation.resumeUnqueuedSiteIndex();
            return false;
        }
    }

    static void execute(Runnable operation) {
        WORKER.execute(operation);
    }
}
