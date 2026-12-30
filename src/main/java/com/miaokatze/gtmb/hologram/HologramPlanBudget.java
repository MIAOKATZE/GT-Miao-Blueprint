// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.util.function.LongSupplier;

/** Cooperative main-thread slice: both work count and elapsed time must permit the next operation. */
final class HologramPlanBudget {

    private final int limit;
    private final long nanos, started;
    private final LongSupplier clock;
    private int used;

    HologramPlanBudget(int limit, long nanos) {
        this(limit, nanos, System::nanoTime);
    }

    HologramPlanBudget(int limit, long nanos, LongSupplier clock) {
        this.limit = Math.max(0, limit);
        this.nanos = Math.max(0, nanos);
        this.clock = clock;
        started = clock.getAsLong();
    }

    boolean take() {
        if (used >= limit || clock.getAsLong() - started >= nanos) return false;
        used++;
        return true;
    }

    int used() {
        return used;
    }
}
