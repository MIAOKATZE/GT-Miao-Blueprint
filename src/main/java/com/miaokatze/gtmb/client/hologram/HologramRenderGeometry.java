// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.util.Set;

/** Read-only view over the source's existing spatial index. No duplicate blueprint document or XYZ array. */
final class HologramRenderGeometry {

    interface Visitor {

        void cell(int ordinal, int x, int y, int z, HologramState.Cell descriptor);
    }

    final HologramState state;
    private final Set<HologramRegionCache.Key> sectionMask;
    private final boolean directCompact;

    HologramRenderGeometry(HologramState state) {
        this(state, null);
    }

    HologramRenderGeometry(HologramState state, Set<HologramRegionCache.Key> sectionMask) {
        this.state = state;
        this.sectionMask = sectionMask;
        directCompact = state.compactViewport != null && state.compactViewport.ownsRegions(state.regions);
    }

    private boolean compactSection(HologramRegionCache.Key key) {
        return directCompact
            || state.compactViewport != null && state.compactViewport.ownsRegion(key, state.regions.regions.get(key));
    }

    Set<HologramRegionCache.Key> sections() {
        return sectionMask == null ? state.regions.regions.keySet() : sectionMask;
    }

    int sectionSize(HologramRegionCache.Key section) {
        if (compactSection(section)) {
            var ranks = state.compactViewport.sections.get(section);
            return ranks == null ? 0 : ranks.size();
        }
        if (state.nativeViewport != null) {
            var ranks = state.nativeViewport.index.regions.get(section);
            return ranks == null ? 0 : ranks.size();
        }
        var cells = state.regions.regions.get(section);
        return cells == null ? 0 : cells.size();
    }

    void visit(HologramRegionCache.Key section, int start, int limit, Visitor visitor) {
        var nativeView = state.nativeViewport;
        int end = (int) Math.min((long) sectionSize(section), (long) start + limit);
        if (compactSection(section)) {
            var view = state.compactViewport;
            var ranks = view.sections.get(section);
            for (int i = start; i < end; i++) {
                int rank = ranks.get(i);
                visitor.cell(rank, view.x(rank), view.y(rank), view.z(rank), view.descriptorAt(rank));
            }
        } else if (nativeView != null) {
            var ranks = nativeView.index.regions.get(section);
            if (ranks != null) ranks.visit(section, start, end, nativeView, visitor);
        } else {
            var cells = state.regions.regions.get(section);
            for (int i = start; i < end; i++) {
                var c = cells.get(i);
                visitor.cell(c.index, c.x, c.y, c.z, c);
            }
        }
    }

    HologramState.Cell at(int x, int y, int z) {
        return at(x, y, z, null);
    }

    HologramState.Cell at(int x, int y, int z, HologramNativeMesh.CellFilter visibility) {
        HologramState.Cell value;
        int ordinal;
        if (state.compactViewport != null) {
            if (directCompact || compactSection(HologramRegionCache.key(x, y, z))) {
                ordinal = state.compactViewport.ordinalAt(x, y, z);
                if (ordinal < 0) return null;
                value = state.compactViewport.descriptorAt(ordinal);
                return visibility == null || visibility.visible(ordinal, x, y, z, value) ? value : null;
            }
        }
        if (state.nativeViewport != null) {
            return state.nativeViewport.renderAt(x, y, z, visibility);
        } else {
            value = state.regions.at(x, y, z);
            if (value == null) return null;
            ordinal = value.index;
        }
        return visibility == null || visibility.visible(ordinal, x, y, z, value) ? value : null;
    }

    int ordinalAt(int x, int y, int z) {
        if (directCompact || compactSection(HologramRegionCache.key(x, y, z)))
            return state.compactViewport.ordinalAt(x, y, z);
        if (state.nativeViewport == null) {
            var c = state.regions.at(x, y, z);
            return c == null ? -1 : c.index;
        }
        try {
            var p = state.nativeViewport.geometry.atPosition(x, y, z);
            return p == null ? -1 : p.ordinal;
        } catch (IOException e) {
            throw new IllegalStateException("无法读取原生蓝图页", e);
        }
    }

    int[] bounds() {
        return state.regions.bounds();
    }

    int size() {
        return state.cells.size();
    }

    HologramState.Cell editable(int ordinal) {
        return state.cells.get(ordinal);
    }

    int[] position(int ordinal) {
        if (state.compactViewport != null && !state.topologyChanged) return new int[] {
            state.compactViewport.x(ordinal), state.compactViewport.y(ordinal), state.compactViewport.z(ordinal) };
        if (state.nativeViewport != null) try {
            var p = state.nativeViewport.geometry.atOrdinal(ordinal);
            return new int[] { p.x, p.y, p.z };
        } catch (IOException e) {
            throw new IllegalStateException("无法读取原生蓝图页", e);
        }
        var c = state.cells.get(ordinal);
        return new int[] { c.x, c.y, c.z };
    }
}
