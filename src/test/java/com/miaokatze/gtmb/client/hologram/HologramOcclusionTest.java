// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.miaokatze.miaokatzecore.api.camera.CameraBasis;
import com.miaokatze.miaokatzecore.api.camera.CameraPose;
import com.miaokatze.miaokatzecore.api.camera.OrthographicProjection;

class HologramOcclusionTest {

    private static final OrthographicProjection VIEW = new OrthographicProjection(48, 32, 256, .05, 512);
    private static final HologramLoadedRayTrace.Loaded LOADED = (x, y, z) -> true;

    private static CameraBasis looking(double yaw, double pitch) {
        return new CameraBasis(new CameraPose(.5, 64.5, .5, yaw, pitch));
    }

    private static int survey(CameraBasis basis, double[] target, boolean sliced,
        HologramAssemblyField.Occupied solid) {
        return HologramOcclusion.ceiling(basis, VIEW, target, sliced, 256, LOADED, solid);
    }

    @Test
    void removesTheLowestOverheadObstructionWithoutClippingTheTarget() {
        double[] target = { -11, 51, -16, 12, 78, 18 };
        for (int pitch : new int[] { 15, 35, 60, 90 }) for (int yaw = -180; yaw < 180; yaw += 15) {
            var basis = looking(yaw, pitch);
            assertEquals(0, survey(basis, target, false, (x, y, z) -> y < 78));
            assertEquals(78, survey(basis, target, false, (x, y, z) -> true));
            assertEquals(84, survey(basis, target, false, (x, y, z) -> y == 84 || y == 89));
            assertEquals(84, survey(basis, target, true, (x, y, z) -> y == 84 || y == 89));
        }
    }

    @Test
    void mountainInFrontOfTheCameraButNotBehindTheSubject() {
        HologramAssemblyField.Occupied slope = (x, y, z) -> z >= 8 && y <= z + 66;
        assertTrue(survey(looking(0, 35), null, false, slope) >= 65);
        assertEquals(0, survey(looking(180, 35), null, false, slope));
        assertEquals(0, survey(looking(0, 90), null, false, slope));
        assertEquals(0, survey(looking(30, 15), null, false, (x, y, z) -> x == -37 && z == 64));
    }

    @Test
    void requiresABroadRoofToStartAndHysteresisToStop() {
        var overhead = looking(0, 90);
        for (int covered = 0; covered <= 9; covered++) {
            int count = covered;
            HologramAssemblyField.Occupied roof = (x, y, z) -> y == 70 && (x + 1) * 3 + z + 1 < count;
            assertEquals(count >= 5 ? 70 : 0, survey(overhead, null, false, roof));
            assertEquals(count >= 3 ? 70 : 0, survey(overhead, null, true, roof));
        }
    }

    @Test
    void neverReadsPastAnUnloadedGapOrThroughAnUnloadedOrigin() {
        for (int gap : new int[] { 64, 69 }) {
            int result = HologramOcclusion
                .ceiling(looking(0, 90), VIEW, null, false, 256, (x, y, z) -> y != gap, (x, y, z) -> {
                    assertTrue(y < gap);
                    return y == 70;
                });
            assertEquals(-1, result);
        }
        assertEquals(
            70,
            HologramOcclusion
                .ceiling(looking(0, 90), VIEW, null, false, 256, (x, y, z) -> x >= 0, (x, y, z) -> y == 70));
    }

    @Test
    void respectsTheViewportNearPlaneWorldAndWorkBudget() {
        var overhead = looking(0, 90);
        double[] outside = { 100, 50, 2, 101, 68, 4 };
        assertEquals(
            0,
            HologramOcclusion.ceiling(
                overhead,
                VIEW,
                outside,
                false,
                256,
                (x, y, z) -> { throw new AssertionError("Off-screen terrain read"); },
                (x, y, z) -> true));
        var shortView = new OrthographicProjection(10, 10, 3, .05, 512);
        assertEquals(0, HologramOcclusion.ceiling(overhead, shortView, null, false, 256, LOADED, (x, y, z) -> y > 68));
        assertEquals(0, HologramOcclusion.ceiling(overhead, VIEW, null, false, 65, LOADED, (x, y, z) -> true));
        for (int pitch : new int[] { 15, 35, 90 }) {
            int[] reads = { 0 };
            assertEquals(0, survey(looking(40, pitch), null, false, (x, y, z) -> {
                reads[0]++;
                return y >= 65 + HologramOcclusion.RANGE;
            }));
            assertTrue(reads[0] > 0 && reads[0] <= 9 * (3 + Math.ceil(Math.sqrt(3) * HologramOcclusion.RANGE)));
        }
    }

    @Test
    void stableVotesPublishOnceAndAChangedTargetCannotStayClipped() {
        var decision = new HologramAutoSlice.Decision();
        decision.observe(85, 0, 74, 0);
        decision.observe(0, 0, 74, 100_000_000L);
        assertEquals(-1, decision.poll(300_000_000L));
        decision.observe(85, 0, 74, 400_000_000L);
        decision.observe(85, 0, 74, 500_000_000L);
        assertEquals(-1, decision.poll(599_999_999L));
        assertEquals(85, decision.poll(600_000_000L));
        assertEquals(-1, decision.poll(700_000_000L));
        decision.observe(0, 85, 74, 800_000_000L);
        assertEquals(-1, decision.poll(1_100_000_000L));
        decision.observe(-1, 85, 74, 1_100_000_000L);
        assertEquals(-1, decision.poll(1_300_000_000L));
        decision.observe(0, 85, 74, 1_400_000_000L);
        assertEquals(0, decision.poll(1_800_000_000L));
        decision.observe(-1, 85, 89, 2_000_000_000L);
        assertEquals(0, decision.poll(2_000_000_000L));
        decision.observe(98, 85, 89, 2_100_000_000L);
        assertEquals(98, decision.poll(2_100_000_000L));
    }
}
