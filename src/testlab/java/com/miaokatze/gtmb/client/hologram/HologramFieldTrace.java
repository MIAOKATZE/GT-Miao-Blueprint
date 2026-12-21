// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * Test-only clock. Render ENDs and raster invalidations are different quantities.
 * No GL readback, I/O or allocation on the timing hot path. One instance per run.
 */
final class HologramFieldTrace {

    static final String[] WINDOWS = { "collapsed-idle", "collapsed-drag", "expanded-idle", "expanded-drag" };
    static final int MIN_INTERVALS = 32;
    private final String mode;
    private final JsonObject trace;
    private final JsonArray windows = new JsonArray(), marks = new JsonArray();
    private final long[] times = new long[4096], redraws = new long[times.length], terrain = new long[times.length];
    private int window, count, motions;
    private boolean measuring;

    HologramFieldTrace(String mode, String runId, JsonObject trace) {
        if (!("capture".equals(mode) || "timing".equals(mode)) || runId == null || runId.isEmpty())
            throw new IllegalArgumentException("Not a 5D measurement run");
        this.mode = mode;
        this.trace = trace;
        trace.addProperty("v", 3);
        trace.addProperty("mode", mode);
        trace.addProperty("runId", runId);
        trace.add("windows", windows);
        trace.add("marks", marks);
    }

    void mark(String stage) {
        JsonObject row = new JsonObject();
        row.addProperty("name", stage);
        row.addProperty("ns", System.nanoTime());
        marks.add(row);
    }

    void begin(String name) {
        if (!"timing".equals(mode) || measuring || window >= WINDOWS.length || !name.equals(WINDOWS[window]))
            throw new IllegalStateException("Unexpected timing window " + name);
        count = motions = 0;
        measuring = true;
    }

    boolean measuring() {
        return measuring;
    }

    void deliveredDrag() {
        if (!measuring || !WINDOWS[window].endsWith("-drag"))
            throw new IllegalStateException("Drag outside measured drag window");
        motions++;
    }

    /** Actual engine redraw serial (not number of GUI draws); sample at every RenderTick END. */
    void render(long now, long redraw, long changedTerrain) {
        if (!measuring) return;
        if (count >= times.length || redraw < 0
            || (count > 0 && (now <= times[count - 1] || redraw < redraws[count - 1])))
            throw new IllegalStateException("Invalid or overflowing raw render timeline");
        times[count] = now;
        terrain[count] = changedTerrain;
        redraws[count++] = redraw;
    }

    boolean enough() {
        return count > MIN_INTERVALS && times[count - 1] - times[0] >= 1_000_000_000L
            && (!WINDOWS[window].endsWith("-drag") || motions >= 4);
    }

    void end(boolean loading) {
        if (!measuring || !enough()) throw new IllegalStateException("Incomplete timing window");
        measuring = false;
        JsonObject row = new JsonObject();
        row.addProperty("name", loading ? "expanded-loading" : WINDOWS[window++]);
        row.addProperty("dragEvents", motions);
        JsonArray ns = new JsonArray(), raster = new JsonArray();
        for (int i = 0; i < count; i++) {
            ns.add(new com.google.gson.JsonPrimitive(times[i]));
            raster.add(new com.google.gson.JsonPrimitive(redraws[i]));
        }
        if ("expanded-idle".equals(
            row.get("name")
                .getAsString())) {
            JsonArray changes = new JsonArray();
            for (int i = 0; i < count; i++) changes.add(new com.google.gson.JsonPrimitive(terrain[i]));
            row.add("terrainSerial", changes);
        }
        row.add("renderNs", ns);
        row.add("redrawSerial", raster);
        if (loading) trace.add("unfold", row);
        else windows.add(row);
    }

    void finish(int rgbaFrames) {
        if (measuring || ("timing".equals(mode) ? window != WINDOWS.length || rgbaFrames != 0 : rgbaFrames <= 0))
            throw new IllegalStateException("Mixing recording with timing, or missing evidence");
        trace.addProperty("rgbaFrames", rgbaFrames);
    }
}
