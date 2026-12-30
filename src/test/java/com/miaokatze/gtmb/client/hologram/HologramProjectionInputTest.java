// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class HologramProjectionInputTest {

    @org.junit.jupiter.api.Test
    void edgeEditOnlyInvalidatesSectionsInTheConnectedTextureHalo() {
        var keys = new java.util.HashSet<HologramRegionCache.Key>();
        HologramRegionCache.affect(keys, -7, 5, 5);
        org.junit.jupiter.api.Assertions.assertEquals(1, keys.size());
        HologramRegionCache.affect(keys, -1, 0, 15);
        org.junit.jupiter.api.Assertions.assertEquals(8, keys.size());
        org.junit.jupiter.api.Assertions.assertTrue(keys.contains(new HologramRegionCache.Key(0, -1, 1)));
    }

    @Test
    void bothClicksBelongToOneLockAndOnePoint() {
        Object lock = new Object();
        assertTrue(HologramProjectionInput.doubleClick(lock, lock, 1, -2, 3));
        assertFalse(HologramProjectionInput.doubleClick(lock, lock, 1, -2, -4));
        assertFalse(HologramProjectionInput.doubleClick(lock, new Object(), 1, 0, 0));
        assertFalse(HologramProjectionInput.doubleClick(lock, lock, -1, 0, 0));
        assertFalse(HologramProjectionInput.doubleClick(null, null, 0, 0, 0));
    }

    @org.junit.jupiter.api.Test
    void firstPersonUsesControllerReachAndNeverSelectsThroughRealObstacles() {
        org.junit.jupiter.api.Assertions
            .assertEquals(4.5, HologramProjectionInput.reach(4.5, Double.POSITIVE_INFINITY));
        org.junit.jupiter.api.Assertions.assertEquals(2.125, HologramProjectionInput.reach(5, 2.125));
        org.junit.jupiter.api.Assertions.assertEquals(0, HologramProjectionInput.reach(Double.NaN, 5));
        org.junit.jupiter.api.Assertions.assertEquals(0, HologramProjectionInput.reach(4, -1));
    }
}
