// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.world;

import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.World;

import com.google.gson.JsonObject;

/** Time inside World.updateLightByType, including nested calls once. Does not time work deferred by a light engine. */
public final class WorldLightCost {

    private static WorldLightCost current;
    private final World world;
    private final Thread owner = Thread.currentThread();
    private final long start = System.nanoTime();
    private final long[] calls = new long[2], nanos = new long[2], values = new long[2];
    private int depth;
    private long since;

    private WorldLightCost(World world) {
        this.world = world;
    }

    public static void begin(World world) {
        if (current != null) throw new IllegalStateException("Lighting windows cannot overlap");
        current = new WorldLightCost(world);
    }

    private boolean accepts(World value) {
        return world == value && Thread.currentThread() == owner;
    }

    public static void enter(World world, EnumSkyBlock type) {
        var t = current;
        if (t == null || !t.accepts(world)) return;
        t.calls[type.ordinal()]++;
        if (t.depth++ == 0) t.since = System.nanoTime();
    }

    public static void leave(World world, EnumSkyBlock type) {
        var t = current;
        if (t != null && t.accepts(world) && --t.depth == 0) t.nanos[type.ordinal()] += System.nanoTime() - t.since;
    }

    public static void value(World world, EnumSkyBlock type) {
        var t = current;
        if (t != null && t.accepts(world)) t.values[type.ordinal()]++;
    }

    public static JsonObject finish() {
        long now = System.nanoTime();
        var t = current;
        current = null;
        if (t == null || t.depth != 0 || t.owner != Thread.currentThread())
            throw new IllegalStateException("Unbalanced lighting diagnostics");
        var data = new JsonObject();
        data.addProperty("elapsed", now - t.start);
        for (var kind : EnumSkyBlock.values()) {
            data.addProperty(kind + "Calls", t.calls[kind.ordinal()]);
            data.addProperty(kind + "Nanos", t.nanos[kind.ordinal()]);
            data.addProperty(kind + "ValueWrites", t.values[kind.ordinal()]);
        }
        return data;
    }
}
