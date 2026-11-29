// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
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

    static void execute(Runnable operation) {
        WORKER.execute(operation);
    }
}
