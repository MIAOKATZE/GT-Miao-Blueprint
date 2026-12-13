// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.testlab.world;

import java.lang.management.ManagementFactory;
import java.util.TreeMap;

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
    private long draining;
    private final long[] drains = new long[2], drainNanos = new long[2], inside = new long[2], peak = new long[2],
        queued = new long[2];
    private static java.lang.reflect.Method size;

    public static void drain(World world, EnumSkyBlock type, Object queue) {
        var t = current;
        if (t == null || !t.accepts(world)) return;
        if (t.draining != 0) throw new IllegalStateException("Nested propagation");
        int key = type.ordinal();
        // This class is optional and not a compile dependency. Resolve its public count only in the owned fixture.
        try {
            if (size == null) size = queue.getClass()
                .getMethod("size");
            int n = (Integer) size.invoke(queue);
            t.peak[key] = Math.max(n, t.peak[key]);
            t.queued[key] += n;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
        t.drains[key]++;
        t.draining = System.nanoTime();
    }

    public static void drained(World world, EnumSkyBlock type) {
        var t = current;
        if (t == null || !t.accepts(world)) return;
        long delta = System.nanoTime() - t.draining;
        t.draining = 0;
        t.drainNanos[type.ordinal()] += delta;
        if (t.depth > 0) t.inside[type.ordinal()] += delta;
    }

    private long since;
    private volatile boolean stop;
    private Thread sampler;
    private final TreeMap<String, Integer> stack = new TreeMap<>(), active = new TreeMap<>(), outside = new TreeMap<>();
    private final com.sun.management.ThreadMXBean meter = (com.sun.management.ThreadMXBean) ManagementFactory
        .getThreadMXBean();
    private final long bytes = meter.getThreadAllocatedBytes(owner.getId());

    /** Sample one owned server thread; never hold or read a block, player, or world on the observer. */
    public static void beginPaid(World world) {
        begin(world);
        var t = current;
        t.sampler = new Thread(t::sample, "GTMB paid server samples");
        t.sampler.setDaemon(true);
        t.sampler.start();
    }

    private void sample() {
        while (!stop && owner.isAlive() && System.nanoTime() - start < 120_000_000_000L) {
            try {
                Thread.sleep(3);
            } catch (InterruptedException done) {
                return;
            }
            var frames = owner.getStackTrace();
            String leaf = "outside job";
            for (StackTraceElement f : frames) {
                if (!f.getClassName()
                    .startsWith("com.miaokatze.gtmb.hologram.")) continue;
                leaf = f.getClassName()
                    .substring(
                        f.getClassName()
                            .lastIndexOf('.') + 1)
                    + "."
                    + f.getMethodName()
                    + ":"
                    + f.getLineNumber();
                break;
            }
            stack.merge(leaf, 1, Integer::sum);
            if (frames.length > 0) {
                var f = frames[0];
                (leaf.equals("outside job") ? outside : active)
                    .merge(f.getClassName() + "." + f.getMethodName(), 1, Integer::sum);
            }
        }
    }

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
        if (t == null || t.depth != 0 || t.draining != 0 || t.owner != Thread.currentThread())
            throw new IllegalStateException("Unbalanced lighting diagnostics");
        var data = new JsonObject();
        data.addProperty("elapsed", now - t.start);
        data.addProperty("serverThreadAllocatedBytes", t.meter.getThreadAllocatedBytes(t.owner.getId()) - t.bytes);
        if (t.sampler != null) {
            t.stop = true;
            try {
                t.sampler.join(500);
            } catch (InterruptedException done) {
                Thread.currentThread()
                    .interrupt();
            }
            if (t.sampler.isAlive()) throw new IllegalStateException("Diagnostic sample window did not close");
            var samples = new JsonObject();
            t.stack.forEach(samples::addProperty);
            data.add("sampledFrames", samples);
            var activeLeaf = new JsonObject();
            var otherLeaf = new JsonObject();
            t.active.forEach(activeLeaf::addProperty);
            t.outside.forEach(otherLeaf::addProperty);
            data.add("jobLeaf", activeLeaf);
            data.add("otherLeaf", otherLeaf);
        }
        for (var kind : EnumSkyBlock.values()) {
            data.addProperty(kind + "Calls", t.calls[kind.ordinal()]);
            data.addProperty(kind + "Nanos", t.nanos[kind.ordinal()]);
            data.addProperty(kind + "ValueWrites", t.values[kind.ordinal()]);
            int k = kind.ordinal();
            data.addProperty(kind + "Drains", t.drains[k]);
            data.addProperty(kind + "DrainNanos", t.drainNanos[k]);
            data.addProperty(kind + "DrainInsideWorldNanos", t.inside[k]);
            data.addProperty(kind + "PeakAtDrain", t.peak[k]);
            data.addProperty(kind + "QueuedAtDrain", t.queued[k]);
        }
        return data;
    }
}
