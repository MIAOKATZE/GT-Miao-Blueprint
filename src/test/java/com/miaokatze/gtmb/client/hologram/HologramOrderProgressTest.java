// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

class HologramOrderProgressTest {

    @Property
    void onlyTheCompletionReceiptCanShowOneHundred(@ForAll long done, @ForAll long total) {
        int value = HologramOrderClient.percent(done, total, false);
        assertTrue(value >= 0 && value <= 99);
        if (done <= 0 || total <= 0) assertEquals(0, value);
        assertEquals(100, HologramOrderClient.percent(done, total, true));
    }
}
