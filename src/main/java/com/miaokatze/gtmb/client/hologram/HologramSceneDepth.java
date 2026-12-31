// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import org.lwjgl.opengl.GL11;

/** Bias only the projected fragments away from terrain. The caller owns the depth and polygon state scope. */
enum HologramSceneDepth {

    LOCAL(GL11.GL_LEQUAL, GL11.GL_LEQUAL, 0),
    WORLD(GL11.GL_LEQUAL, GL11.GL_LESS, 4),
    REVERSED(GL11.GL_GEQUAL, GL11.GL_GREATER, -4);

    private final int layered, strict;
    final int units;

    HologramSceneDepth(int layered, int strict, int units) {
        this.layered = layered;
        this.strict = strict;
        this.units = units;
    }

    static HologramSceneDepth world(int test) {
        return test == GL11.GL_GEQUAL || test == GL11.GL_GREATER ? REVERSED : WORLD;
    }

    int test(boolean strictDepth) {
        return strictDepth ? strict : layered;
    }

    /** Allow equal-depth details within a native layer, or require a strict lead for assembly landings. */
    void apply(boolean strictDepth) {
        GL11.glDepthFunc(test(strictDepth));
        if (this == LOCAL) return;
        GL11.glEnable(GL11.GL_POLYGON_OFFSET_FILL);
        GL11.glPolygonOffset(0, units);
    }
}
