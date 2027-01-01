// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigInteger;

import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;

class HologramProjectionQuotePropertyTest {

    @Property
    void subtractExistingCellsOnlyOnceAcrossAllCopies(@ForAll @IntRange(min = 1) int copies,
        @ForAll @IntRange(min = 0) int total, @ForAll @IntRange(min = 0) int installed) {
        int present = Math.min(total, installed);
        long expected = BigInteger.valueOf(total)
            .multiply(BigInteger.valueOf(copies))
            .subtract(BigInteger.valueOf(present))
            .longValueExact();
        assertEquals(expected, HologramProjectionQuote.quantity(copies, total, total - present));
    }

    @Example
    void invalidQuantitiesCannotCreateZeroOrNegativeOrders() {
        assertThrows(IllegalArgumentException.class, () -> HologramProjectionQuote.quantity(0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> HologramProjectionQuote.quantity(1, 1, -1));
        assertThrows(IllegalArgumentException.class, () -> HologramProjectionQuote.quantity(1, 1, 2));
    }

    @Property
    void voucherOnlyChangesTheSelectedBill(@ForAll boolean selected, @ForAll boolean plainShort,
        @ForAll boolean discountedShort) {
        String expected = selected ? discountedShort ? "red" : "green"
            : !plainShort ? "green" : discountedShort ? "red" : "orange";
        assertEquals(expected, HologramProjectionQuote.color(selected, plainShort, discountedShort, 0));
        String partial = HologramProjectionQuote.color(selected, plainShort, discountedShort, 1);
        assertNotEquals("green", partial);
        assertNotEquals("orange", partial);
    }
}
