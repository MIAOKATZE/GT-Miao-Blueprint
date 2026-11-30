// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab.costs;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLongArray;

/** Passive call counters installed only by the owned five-sector comparison profile. */
public final class FinalizedTargetAudit {

    public enum Call {
        STRUCTURE_PLAN,
        STRUCTURE_MATERIAL_SUMMARY,
        LEGACY_STRUCTURE_DIGEST,
        BLUEPRINT_PREPARED,
        BLUEPRINT_DESCRIPTOR_RESOLVED,
        STRUCTURE_FUNDING_CELL,
        STRUCTURE_FUNDING_BOUND
    }

    private static final Call[] CALLS = Call.values();
    private static final AtomicLongArray COUNTS = new AtomicLongArray(CALLS.length);

    private FinalizedTargetAudit() {}

    public static void observe(Call call) {
        COUNTS.incrementAndGet(call.ordinal());
    }

    public static long[] snapshot() {
        var result = new long[CALLS.length];
        for (int i = 0; i < result.length; i++) result[i] = COUNTS.get(i);
        return result;
    }

    public static Map<String, Long> differences(long[] before, long[] after) {
        var result = new LinkedHashMap<String, Long>();
        for (Call call : CALLS) result.put(call.name(), after[call.ordinal()] - before[call.ordinal()]);
        return result;
    }
}
