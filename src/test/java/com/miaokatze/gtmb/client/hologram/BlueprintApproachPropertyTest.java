// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;

class BlueprintApproachPropertyTest {

    @Property(tries = 300)
    void handoffNeverReversesOrTakesTheContactTick(@ForAll @LongRange(min = 0, max = 35000000000L) long delay,
        @ForAll @IntRange(min = 0, max = 28000) int step) {
        double advanced = HologramAssemblyApproach.prefix(delay);
        assertTrue(advanced >= 0 && advanced < 12);
        assertEquals(-28 + advanced, HologramAssemblyApproach.reconnect(-28, advanced));
        double age = -step / 1000.;
        double actual = HologramAssemblyApproach.reconnect(age, advanced);
        if (step > 0) assertTrue(actual < 0);
        assertTrue(actual >= age);
        assertTrue(actual < HologramAssemblyApproach.reconnect(age + .001, advanced));
        assertEquals(0.0, HologramAssemblyApproach.reconnect(0, advanced));
    }
}
