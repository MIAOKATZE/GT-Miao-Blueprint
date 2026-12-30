// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;

/** Recorded host cells, independent of empty bounding space, payload bytes and attachment microvoxels. */
public final class HologramBlueprintLimits {

    public static final int MAX_CELLS = 999_999;

    /** Bounded, packed single-file admission; never a per-packet or raw legacy DTO limit. */
    public static final int LOCAL_CELLS = 4_000_000;
    public static final int LOCAL_FILE_BYTES = 128 * 1024 * 1024;
    // Arithmetically counted, never materialized as an expanded JSON tree.
    static final long LOCAL_LOGICAL_BYTES = 1024L * 1024 * 1024;

    public static boolean acceptsLocal(long cells) {
        return cells >= 0 && cells <= LOCAL_CELLS;
    }

    static void requireLocal(long cells) throws IOException {
        if (!acceptsLocal(cells)) throw new IOException("Local blueprint exceeds four million cells");
    }

    private HologramBlueprintLimits() {}

    /** Explicit air and excluded records still own coordinates and retained blueprint data. */
    public static boolean accepts(long cells) {
        return cells >= 0 && cells <= MAX_CELLS;
    }

    static void require(long cells) throws IOException {
        if (!accepts(cells)) throw new IOException("蓝图实际记录格数须小于一百万，请拆分蓝图");
    }
}
