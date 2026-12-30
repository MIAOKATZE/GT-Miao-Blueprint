// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

/** Retires delayed native callbacks when teaching playback restores or closes its graph. */
final class HologramTutorialGeneration {

    private long generation;

    long current() {
        return generation;
    }

    boolean isCurrent(long expected) {
        return generation == expected;
    }

    void invalidate() {
        generation++;
    }

    Runnable guard(Runnable action) {
        final long expected = generation;
        return () -> { if (isCurrent(expected)) action.run(); };
    }
}
