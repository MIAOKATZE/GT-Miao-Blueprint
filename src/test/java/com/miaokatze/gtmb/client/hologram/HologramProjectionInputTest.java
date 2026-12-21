// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class HologramProjectionInputTest {

    @Test
    void bothClicksBelongToOneLockAndOnePoint() {
        Object lock = new Object();
        assertTrue(HologramProjectionInput.doubleClick(lock, lock, 1, -2, 3));
        assertFalse(HologramProjectionInput.doubleClick(lock, lock, 1, -2, -4));
        assertFalse(HologramProjectionInput.doubleClick(lock, new Object(), 1, 0, 0));
        assertFalse(HologramProjectionInput.doubleClick(lock, lock, -1, 0, 0));
        assertFalse(HologramProjectionInput.doubleClick(null, null, 0, 0, 0));
    }
}
