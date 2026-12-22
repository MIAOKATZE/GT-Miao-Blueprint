// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;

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
    private final long[] times = new long[16384], redraws = new long[times.length];
    private final InsetFrame[] insetFrames;
    private int window, count, motions;
    private boolean measuring;

    HologramFieldTrace(String mode, String runId, JsonObject trace) {
        if (!("capture".equals(mode) || "timing".equals(mode)) || runId == null || runId.isEmpty())
            throw new IllegalArgumentException("Not a 5D measurement run");
        this.mode = mode;
        this.trace = trace;
        trace.addProperty("v", 6);
        trace.addProperty("mode", mode);
        trace.addProperty("runId", runId);
        trace.add("windows", windows);
        trace.add("marks", marks);
        if ("timing".equals(mode)) {
            insetFrames = new InsetFrame[times.length];
            for (int i = 0; i < times.length; i++) insetFrames[i] = new InsetFrame();
            JsonArray columns = new JsonArray();
            for (String key : InsetFrame.COLUMNS) columns.add(new JsonPrimitive(key));
            trace.add("insetColumns", columns);
        } else insetFrames = null;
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

    InsetFrame nextInsetFrame() {
        if (!measuring || count >= times.length) throw new IllegalStateException("Missing timing slot");
        return insetFrames[count];
    }

    /** Actual engine redraw serial (not number of GUI draws); sample at every RenderTick END. */
    void render(long now, long redraw) {
        if (!measuring) return;
        if (count >= times.length || redraw < 0
            || (count > 0 && (now <= times[count - 1] || redraw < redraws[count - 1])))
            throw new IllegalStateException("Invalid or overflowing raw render timeline");
        times[count] = now;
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
            ns.add(new JsonPrimitive(times[i]));
            raster.add(new JsonPrimitive(redraws[i]));
        }
        JsonArray frames = new JsonArray();
        for (int i = 0; i < count; i++) frames.add(insetFrames[i].json());
        row.add("insetFrames", frames);
        row.add("renderNs", ns);
        row.add("redrawSerial", raster);
        if (loading) trace.add("unfold", row);
        else windows.add(row);
    }

    /** Compact receipt row; allocation/serialization occurs outside the measured frame path. */
    static final class InsetFrame {

        private static final String[] COLUMNS = { "insetSerial", "sourceSerial", "frames", "view", "scene", "terrain",
            "meshRevision", "compiledCells", "sections", "failedSections", "newSections", "blocks", "lighting", "tiles",
            "yawRad", "pitchRad", "span", "centerX", "centerY", "centerZ", "ceiling", "sharedDraws", "sharedSections",
            "targetSerial", "bufferWidth", "bufferHeight", "openReady", "settled", "presentations" };
        long insetSerial, sourceSerial, frames, view, scene, terrain, meshRevision, compiledCells, sections,
            failedSections, newSections, blocks, lighting, tiles;
        long sharedDraws, targetSerial, presentations;
        int sharedSections, bufferWidth, bufferHeight;
        boolean openReady, settled;
        String missing;
        double yaw, pitch, span, x, y, z, ceiling;

        JsonElement json() {
            if (missing != null) {
                var absent = new JsonObject();
                absent.addProperty("missing", missing);
                if (presentations >= 0) absent.addProperty("presentations", presentations);
                return absent;
            }
            JsonArray row = new JsonArray();
            for (long n : new long[] { insetSerial, sourceSerial, frames, view, scene, terrain, meshRevision,
                compiledCells, sections, failedSections, newSections, blocks, lighting, tiles })
                row.add(new JsonPrimitive(n));
            for (double n : new double[] { yaw, pitch, span, x, y, z }) row.add(new JsonPrimitive(n));
            row.add(new JsonPrimitive(Double.toString(ceiling)));
            row.add(new JsonPrimitive(sharedDraws));
            row.add(new JsonPrimitive(sharedSections));
            row.add(new JsonPrimitive(targetSerial));
            row.add(new JsonPrimitive(bufferWidth));
            row.add(new JsonPrimitive(bufferHeight));
            row.add(new JsonPrimitive(openReady));
            row.add(new JsonPrimitive(settled));
            row.add(new JsonPrimitive(presentations));
            return row;
        }
    }

    void finish(int rgbaFrames) {
        if (measuring || ("timing".equals(mode) ? window != WINDOWS.length || rgbaFrames != 0 : rgbaFrames <= 0))
            throw new IllegalStateException("Mixing recording with timing, or missing evidence");
        trace.addProperty("rgbaFrames", rgbaFrames);
    }
}
