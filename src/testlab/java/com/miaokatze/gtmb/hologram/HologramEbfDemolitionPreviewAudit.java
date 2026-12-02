// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import gregtech.common.tileentities.machines.multi.MTEElectricBlastFurnace;

/** Passive checkpoint for the server's explicit member walk. */
public final class HologramEbfDemolitionPreviewAudit {

    private static final AtomicInteger CAPTURES = new AtomicInteger();
    private static final int[][] EMPTY = new int[0][];
    private static volatile int[][] latest = EMPTY;

    public static void captureStarted() {
        latest = EMPTY;
        CAPTURES.incrementAndGet();
    }

    public static void captureFinished(List<?> members) {
        var controller = (HologramFormedMember) members.get(members.size() - 1);
        if (!(controller.metaTile() instanceof MTEElectricBlastFurnace)) return;
        var positions = new int[members.size()][];
        for (int i = 0; i < positions.length; i++) {
            var member = (HologramFormedMember) members.get(i);
            positions[i] = new int[] { member.x(), member.y(), member.z() };
        }
        latest = positions;
    }

    public static int[][] membersAt(int[] controller) {
        var positions = latest;
        if (positions.length == 0 || !Arrays.equals(positions[positions.length - 1], controller)) return EMPTY;
        return Arrays.stream(positions)
            .map(int[]::clone)
            .toArray(int[][]::new);
    }

    public static int captures() {
        return CAPTURES.get();
    }

    public static long serverTick() {
        return HologramWorkBudget.serverTickSerial();
    }

    private HologramEbfDemolitionPreviewAudit() {}
}
