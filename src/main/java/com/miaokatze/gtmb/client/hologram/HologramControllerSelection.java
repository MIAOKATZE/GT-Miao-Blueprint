// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

/** Adapts controller-relative world hits to the same selection operations as the blueprint scene. */
final class HologramControllerSelection {

    private final HologramState state;
    final HologramSelection cells;
    private int[] offsets;
    private final HologramChannelIndex channels = new HologramChannelIndex();
    private HologramChannelIndex.Result scope;
    private int scopeVersion = -1, layer;
    private int[] edges = new int[0];

    HologramChannelIndex.Result scope() {
        return scope;
    }

    int layer(int at, String command) {
        int step;
        switch (command) {
            case "allLayers" -> {
                if (at != Integer.MAX_VALUE) {
                    return Integer.MAX_VALUE;
                }
                step = 0;
            }
            case "layerDown" -> step = -1;
            case "layerUp" -> step = 1;
            default -> {
                return at;
            }
        }
        if (at == Integer.MAX_VALUE) at = primary() == null ? state.maxY : primary().dy;
        return Math.min(state.maxY, Math.max(state.minY, at + step));
    }

    boolean multi() {
        return cells.size() > 1;
    }

    int uniqueChannel() {
        var cell = primary();
        return cell == null || cells.size() != 1 ? -1
            : HologramChannelShortcut.uniqueMaterial(state.data.getTagList("capabilities", 10), cell.targetStack);
    }

    /** Cache the same exterior edges as the blueprint viewport. No mesh recompilation on hover. */
    int[] outlines(net.minecraft.nbt.NBTTagCompound channel, int slice) {
        if (channel != null) channels.prepare(state, 128);
        var next = channel == null ? null
            : channels.query(state, channel, state.data.getString("activeStructure"), slice, 0);
        if (next == scope && layer == slice && scopeVersion == cells.version()) return edges;
        scopeVersion = cells.version();
        layer = slice;
        scope = next;
        var ranks = new java.util.BitSet();
        if (scope != null) scope.forEachVisible(ranks::set);
        else {
            for (int index : cells.indices()) ranks.set(index);
            for (int index : cells.related(state)) ranks.set(index);
        }
        var geometry = new HologramRenderGeometry(state);
        HologramSelectionOutline.Occupancy occupied = (x, y, z) -> {
            if (slice != Integer.MAX_VALUE && y - state.data.getInteger("y") != slice) return false;
            int rank = geometry.ordinalAt(x, y, z);
            return rank >= 0 && ranks.get(rank);
        };
        var out = new it.unimi.dsi.fastutil.ints.IntArrayList();
        for (int rank = ranks.nextSetBit(0); rank >= 0; rank = ranks.nextSetBit(rank + 1)) {
            var c = state.cells.get(rank);
            int mask = MiaoVisonLiteRenderer.BoundaryNeighborhood.worldEdges(c.x, c.y, c.z, occupied);
            if (mask == 0) continue;
            out.add(c.dx);
            out.add(c.dy);
            out.add(c.dz);
            out.add(mask);
        }
        return edges = out.toIntArray();
    }

    HologramControllerSelection(HologramState state, HologramSelection selection, int[] seed) {
        this.state = state;
        cells = selection;
        cells.restoreController(state, seed);
        offsets = cells.controllerOffsets(state);
    }

    int[] offsets() {
        return offsets;
    }

    HologramState.Cell primary() {
        int rank = cells.first();
        return rank >= 0 && rank < state.cells.size() ? state.cells.get(rank) : null;
    }

    boolean command(String command) {
        if (!cells.command(state, command)) return false;
        changed();
        return true;
    }

    void clear() {
        cells.clear();
        changed();
    }

    void pick(int rank, boolean same, boolean additive) {
        if (same) cells.pickSameType(state, rank, additive);
        else cells.pickCell(state, rank, additive);
        changed();
    }

    void range(int rank, boolean additive) {
        cells.pickRange(state, rank, additive);
        changed();
    }

    void box(int from, int to, boolean additive) {
        cells.box(state, from, to, additive);
        changed();
    }

    private void changed() {
        // Controller anchors are valid authoring references but cannot be edited as hatch targets.
        offsets = cells.controllerOffsets(state);
        if (offsets.length / 3 != cells.size()) cells.restoreController(state, offsets);
    }
}
