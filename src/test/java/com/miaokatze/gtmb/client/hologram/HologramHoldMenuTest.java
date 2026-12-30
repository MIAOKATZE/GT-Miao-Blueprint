// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

class HologramHoldMenuTest {

    private HologramHoldMenu menu(int selected) {
        return new HologramHoldMenu(
            Arrays.asList("All", "Input", "Output", "ME", "Steam"),
            selected,
            10,
            20,
            100,
            51,
            0);
    }

    @Test
    void tapCyclesBothWaysOnlyOnTheButton() {
        for (int i = 0; i < 5; i++) {
            assertEquals((i + 1) % 5, menu(i).release(10, 0, 0, true, HologramHoldMenu.HOLD - 1));
            assertEquals((i + 4) % 5, menu(i).release(10, 0, 1, true, 0));
            assertEquals(-1, menu(i).release(10, 20, 0, false, 0));
        }
    }

    @Test
    void holdCommitsHoveredRowAndCancelsOutside() {
        var menu = menu(2);
        long now = HologramHoldMenu.HOLD;
        for (int y = 20; y < 71; y++) assertEquals(1 + (y - 20) / 17, menu.release(109, y, 0, false, now));
        assertEquals(-1, menu.release(9, 20, 0, false, now));
        assertEquals(-1, menu.release(110, 20, 0, false, now));
        assertEquals(-1, menu.release(10, 19, 0, true, now));
        assertEquals(-1, menu.release(10, 71, 0, false, now));
        for (int i = 0; i < 10; i++) menu.scroll(-120);
        assertEquals(4, menu.release(10, 70, 0, false, now));
        for (int i = 0; i < 10; i++) menu.scroll(120);
        assertEquals(0, menu.release(10, 20, 1, false, now));
    }
}
