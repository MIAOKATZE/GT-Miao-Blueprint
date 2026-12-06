// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import com.miaokatze.gtmb.testutil.SimpleAssert;

/** Checks client handoff with the exact selection receipt and complete model in either order. */
public final class HologramControllerPickerPublicationRegression {

    private HologramControllerPickerPublicationRegression() {}

    public static void run() {
        var installed = new java.util.concurrent.atomic.AtomicInteger();
        var snapshotFirst = new HologramControllerPickerPublication(5);
        SimpleAssert.that(
            snapshotFirst.hold(5, "new", true, installed::incrementAndGet) && installed.get() == 0,
            "an early full model stays staged");
        snapshotFirst.accepted("new");
        SimpleAssert.that(
            snapshotFirst.matches(5, "new") && installed.get() == 1,
            "its matching receipt releases the staged model exactly once");
        snapshotFirst.accepted("new");
        SimpleAssert.eq(1, installed.get(), "a repeated receipt cannot reinstall the staged model");

        var receiptFirst = new HologramControllerPickerPublication(9);
        receiptFirst.accepted("newer");
        SimpleAssert.that(
            receiptFirst.hold(5, "new", true, installed::incrementAndGet)
                && receiptFirst.hold(9, "foreign", true, installed::incrementAndGet)
                && receiptFirst.hold(9, "newer", false, installed::incrementAndGet)
                && !receiptFirst.hold(9, "newer", true, installed::incrementAndGet),
            "the receipt admits only the complete model for its request and session");

        var cancelled = new HologramControllerPickerPublication(11);
        SimpleAssert.that(
            cancelled.hold(11, "abandoned", true, installed::incrementAndGet),
            "the pending model waits for a receipt");
        cancelled.discard();
        cancelled.accepted("abandoned");
        SimpleAssert.that(
            !cancelled.matches(11, "abandoned") && !cancelled.acknowledged()
                && cancelled.hold(11, "abandoned", true, installed::incrementAndGet)
                && installed.get() == 1,
            "a discarded selection cannot install a late model or receipt");
    }
}
