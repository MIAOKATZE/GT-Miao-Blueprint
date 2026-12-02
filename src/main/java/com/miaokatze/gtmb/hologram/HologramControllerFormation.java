// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

/** The client-side revision of positive formation notices on one native controller tile. */
public interface HologramControllerFormation {

    String MARKER = "gtmb:formed";

    long gtmbFormedRevision();

    static long revision(Object tile) {
        return tile instanceof HologramControllerFormation formation ? formation.gtmbFormedRevision() : 0;
    }
}
