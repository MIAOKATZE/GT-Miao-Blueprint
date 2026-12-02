// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.world;

import net.minecraft.world.World;

/** Keeps the early World hooks independent of GT and the later dedicated fixture setup. */
public final class FormedCenterWorldWriteTap {

    @FunctionalInterface
    public interface Observer {

        void written(World world, int x, int y, int z);
    }

    private static volatile Observer observer;

    private FormedCenterWorldWriteTap() {}

    public static void observe(Observer next) {
        observer = next;
    }

    public static void record(World world, int x, int y, int z) {
        Observer current = observer;
        if (current != null) current.written(world, x, y, z);
    }
}
