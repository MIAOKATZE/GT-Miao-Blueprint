// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.util.concurrent.atomic.AtomicInteger;

/** Passive checkpoint for the server's explicit member walk. */
public final class HologramEbfDemolitionPreviewAudit {

    private static final AtomicInteger CAPTURES = new AtomicInteger();

    public static void captureStarted() {
        CAPTURES.incrementAndGet();
    }

    public static int captures() {
        return CAPTURES.get();
    }

    public static long serverTick() {
        return HologramWorkBudget.serverTickSerial();
    }

    private HologramEbfDemolitionPreviewAudit() {}
}
