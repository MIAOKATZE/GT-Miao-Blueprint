// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import com.google.gson.JsonObject;

/** Counters owned by one cold preview mesh on the client render thread. Read at the two material boundaries. */
public final class HologramColdOpenMeshMetrics {

    private static HologramColdOpenMeshMetrics lastDraw;
    private long advanceNanos, recordNanos, opaqueDrawNanos, alphaDrawNanos, visitedSections, emptySections;
    private long opaqueBatches, alphaBatches, opaqueCalls;
    private int compiledCells;
    private boolean hasOpaqueBatch;

    public void visitSection() {
        visitedSections++;
        emptySections++;
        hasOpaqueBatch = false;
    }

    public void opaqueBatch() {
        if (!hasOpaqueBatch) {
            emptySections--;
            hasOpaqueBatch = true;
        }
    }

    public void finishDraw(int pass, long elapsed, int batches, int cells, long advance, long record) {
        if (pass == 0) {
            opaqueDrawNanos += elapsed;
            opaqueBatches += batches;
            opaqueCalls++;
        } else {
            alphaDrawNanos += elapsed;
            alphaBatches += batches;
        }
        compiledCells = cells;
        advanceNanos = advance;
        recordNanos = record;
        lastDraw = this;
    }

    public static JsonObject snapshot() {
        JsonObject result = new JsonObject();
        var mesh = lastDraw;
        if (mesh == null) return result;
        result.addProperty("meshId", System.identityHashCode(mesh));
        result.addProperty("compiledCells", mesh.compiledCells);
        result.addProperty("advanceNanos", mesh.advanceNanos);
        result.addProperty("recordNanos", mesh.recordNanos);
        result.addProperty("opaqueDrawNanos", mesh.opaqueDrawNanos);
        result.addProperty("alphaDrawNanos", mesh.alphaDrawNanos);
        result.addProperty("opaqueCalls", mesh.opaqueCalls);
        result.addProperty("visitedSections", mesh.visitedSections);
        result.addProperty("emptyOpaqueSections", mesh.emptySections);
        result.addProperty("opaqueBatches", mesh.opaqueBatches);
        result.addProperty("alphaBatches", mesh.alphaBatches);
        return result;
    }
}
