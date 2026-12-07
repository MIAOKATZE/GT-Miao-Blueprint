// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

/** The client-side revision and latest known state of formation notices on one native controller tile. */
public interface HologramControllerFormation {

    String MARKER = "gtmb:formed";

    long gtmbFormedRevision();

    default boolean gtmbFormedKnown() {
        return false;
    }

    default boolean gtmbFormed() {
        return false;
    }

    static long revision(Object tile) {
        return tile instanceof HologramControllerFormation formation ? formation.gtmbFormedRevision() : 0;
    }

    static boolean formed(Object tile) {
        return tile instanceof HologramControllerFormation formation && formation.gtmbFormed();
    }

    static boolean known(Object tile) {
        return tile instanceof HologramControllerFormation formation && formation.gtmbFormedKnown();
    }
}
