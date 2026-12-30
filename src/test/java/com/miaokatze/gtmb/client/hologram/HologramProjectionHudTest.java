// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HologramProjectionHudTest {

    private static int[] read(double... halfOpen) {
        var s = HologramProjectionHud.measure(halfOpen);
        return new int[] { s.x, s.y, s.z, s.chunksX, s.chunksZ };
    }

    @Test
    void exactlyOneChunkOnEitherSideOfZero() {
        assertArrayEquals(new int[] { 16, 2, 16, 1, 1 }, read(-16, 5, 16, 0, 7, 32));
        assertArrayEquals(new int[] { 16, 2, 16, 1, 1 }, read(0, 5, -16, 16, 7, 0));
    }

    @Test
    void sameSizeAtANewLandingCanOccupyMoreChunks() {
        assertArrayEquals(new int[] { 16, 1, 16, 1, 1 }, read(0, 64, 0, 16, 65, 16));
        assertArrayEquals(new int[] { 16, 1, 16, 2, 2 }, read(-1, 64, 1, 15, 65, 17));
    }

    @Test
    void worldAxesAfterQuarterTurnAndSparseGroupAreNotSourceDimensions() {
        assertArrayEquals(new int[] { 3, 9, 20, 1, 2 }, read(16, 4, 0, 19, 13, 20));
        assertArrayEquals(new int[] { 20, 9, 3, 2, 1 }, read(16, 4, 0, 36, 13, 3));
        assertArrayEquals(new int[] { 50, 9, 34, 5, 3 }, read(-17, 4, -16, 33, 13, 18));
    }

    @Test
    void everySmallIntervalAgreesWithCountingTouchedBlockColumns() {
        for (int x = -34; x <= 34; x++) for (int z = -19; z <= 19; z++) for (int n = 1; n <= 23; n++) {
            java.util.Set<Integer> xx = new java.util.HashSet<>(), zz = new java.util.HashSet<>();
            for (int d = 0; d < n; d++) {
                xx.add(Math.floorDiv(x + d, 16));
                zz.add(Math.floorDiv(z + d, 16));
            }
            assertArrayEquals(new int[] { n, 1, n, xx.size(), zz.size() }, read(x, 0, z, x + n, 1, z + n));
        }
    }

    @Test
    void noOrEmptyProjectionHasNoReadout() {
        assertNull(HologramProjectionHud.measure(null));
        assertNull(HologramProjectionHud.measure(new double[] { 0, 1, 0, 0, 2, 5 }));
        assertNull(HologramProjectionHud.measure(new double[] { 0, 1, 0, 5, 1, 5 }));
    }

    @Test
    void foldedGuideKeepsTheRealReturnKeyAndTheActionForThisStage() {
        for (boolean compact : new boolean[] { true, false }) {
            var s = HologramProjectionHud.measure(new double[] { -1, 4, 8, 15, 5, 24 });
            var moving = HologramProjectionHud
                .rows("guide.moving", compact, false, "F8", s, new int[] { 2, 4, 9 }, 0, (k, v) -> v);
            assertTrue(
                moving.get(0)
                    .contains("Ctrl+left-click")
                    && moving.get(0)
                        .contains("lock"));
            assertTrue(
                moving.get(1)
                    .contains("F8"));
            assertTrue(
                moving.stream()
                    .anyMatch(l -> l.contains("16×1×16")));
            assertTrue(
                moving.stream()
                    .anyMatch(l -> l.contains("2×2")));
            assertEquals("Target: 2, 4, 9", moving.get(moving.size() - 1));
            var locked = HologramProjectionHud
                .rows("guide.locked", compact, false, "F8", s, new int[] { -19, 6, 2 }, 1, (k, v) -> v);
            String review = locked.get(0);
            assertTrue(
                review.contains("Ctrl+left-click") && review.toLowerCase(java.util.Locale.ROOT)
                    .contains("check materials"));
            assertEquals("Next: copy 2 at -19, 6, 2", locked.get(locked.size() - 1));
            var editing = HologramProjectionHud
                .rows("guide.editing", compact, true, "F8", s, new int[] { 1, 2, 3 }, 0, (k, v) -> v);
            assertTrue(
                editing.stream()
                    .anyMatch(l -> l.contains("Ctrl+left-click") && l.contains("Finish adjusting")));
        }
    }

    @Test
    void noCoordinatesOrSizesLeakIntoTheIdleRepeatCardAndUnboundKeysUseEscape() {
        var idle = HologramProjectionHud.rows("guide.repeat", true, false, null, null, null, 2, (k, v) -> v);
        assertEquals(2, idle.size());
        assertTrue(
            idle.get(1)
                .startsWith("Esc:"));
        assertFalse(
            idle.toString()
                .contains("Next:"));
    }

    @Test
    void firstPersonOfferDoesNotFireForIsoOrThirdPersonNorTransferOrRepeat() {
        var hint = new HologramProjectionHud.FirstLockHint();
        Object a = new Object(), b = new Object();
        hint.confirmed(a, true, true, 10);
        hint.confirmed(a, false, false, 10);
        assertFalse(hint.active(10));
        hint.confirmed(a, true, false, 20);
        assertTrue(hint.visible(a, 20));
        assertFalse(hint.visible(b, 20));
        assertTrue(hint.visible(a, 6_000_000_019L));
        assertFalse(hint.visible(a, 6_000_000_020L));
        hint.clear();
        hint.confirmed(b, true, false, 7_000_000_000L);
        assertFalse(hint.active(7_000_000_000L));
    }

    @Test
    void cacheObservesWholeSelectionPoseSourceAndLandingNotFreshAnchorArrays() {
        var cache = new HologramProjectionHud();
        Object projection = new Object(), pose = new Object(), turned = new Object();
        Object copies = new Object(), group = new Object(), otherGroup = new Object();
        int[] a = { 8, 64, -16 };
        assertTrue(cache.changed(projection, pose, null, null, a));
        for (int frame = 0; frame < 1000; frame++) assertFalse(cache.changed(projection, pose, null, null, a.clone()));
        assertTrue(cache.changed(projection, turned, null, null, a));
        assertTrue(cache.changed(projection, turned, copies, group, a));
        assertTrue(cache.changed(projection, turned, copies, otherGroup, a));
        assertTrue(cache.changed(projection, turned, new Object(), otherGroup, a));
        assertTrue(cache.changed(projection, turned, null, null, new int[] { -16, 65, 8 }));
        assertTrue(cache.changed(new Object(), turned, null, null, a));
        assertTrue(cache.changed(projection, turned, null, null, null));
        assertFalse(cache.changed(null, null, null, null, null));
        assertTrue(cache.changed(projection, pose, null, null, a));
    }
}
