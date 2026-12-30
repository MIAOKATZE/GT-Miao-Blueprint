// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

/** Relative blueprint layer state, scoped to the current placement or physical site. */
final class HologramProjectionLayers {

    static final int ALL = Integer.MAX_VALUE;
    static final HologramProjectionLayers WORLD = new HologramProjectionLayers();

    enum Mode {
        ALL,
        FADE,
        SINGLE
    }

    /** Frozen alongside each view. Its layer is relative to the source, even after a rotation. */
    static final class View {

        static final View FULL = new View(ALL, 0, false);
        final int relative, source;
        final boolean fading;

        private View(int layer, int origin, boolean fading) {
            this.relative = layer;
            this.source = layer == ALL ? ALL : origin + layer;
            this.fading = fading;
        }

        View select(int layer, int origin, boolean fade) {
            if (layer == ALL) return FULL;
            if (relative == layer && source == origin + layer && fading == fade) return this;
            return new View(layer, origin, fade);
        }

        boolean solid(int y) {
            return relative == ALL || y == Integer.MIN_VALUE || y == source || fading && y < source;
        }
    }

    private Object owner;
    private int low, high, selected;
    private Mode mode = Mode.ALL;

    boolean bind(Object identity, int minimum, int maximum) {
        if (identity != owner) {
            owner = identity;
            mode = Mode.ALL;
            selected = maximum;
        }
        low = minimum;
        high = maximum;
        selected = clamp(selected);
        return identity != null && high > low;
    }

    boolean bindCurrent() {
        var local = HologramLocalPlacement.INSTANCE;
        var site = HologramIsoSite.get();
        HologramState state = site != null ? site.displayed() : local.display();
        Object identity = site != null ? site : local.layerIdentity();
        if (state == null || identity == null) return bind(null, 0, 0);
        return bind(identity, state.minY, state.maxY);
    }

    private boolean owns(HologramState state) {
        if (owner == null || state == null) return false;
        var local = HologramLocalPlacement.INSTANCE;
        if (local.display() == state && owner == local.layerIdentity()) return true;
        var site = HologramIsoSite.get();
        return site == owner && state == site.displayed();
    }

    int layer(HologramState state) {
        return owns(state) ? layer() : HologramRenderer.projectionLayer;
    }

    boolean fading(HologramState state) {
        return mode == Mode.FADE && owns(state);
    }

    Mode mode() {
        return mode;
    }

    int layer() {
        return mode == Mode.ALL ? ALL : selected;
    }

    int selected() {
        return selected;
    }

    private int clamp(int value) {
        return Math.max(low, Math.min(high, value));
    }

    void showAll() {
        mode = Mode.ALL;
    }

    void cycle() {
        if (mode == Mode.ALL) {
            mode = Mode.FADE;
            if (selected == high) selected = clamp(high - 1);
        } else mode = mode == Mode.FADE ? Mode.SINGLE : Mode.FADE;
    }

    void command(String key, Integer focus) {
        if ("allLayers".equals(key)) {
            if (mode != Mode.ALL) showAll();
            else {
                if (focus != null) selected = clamp(focus);
                mode = Mode.SINGLE;
            }
            return;
        }
        if (mode == Mode.ALL) {
            if (focus != null) selected = clamp(focus);
            mode = Mode.FADE;
        }
        selected = clamp(selected + ("layerDown".equals(key) ? -1 : 1));
    }

    void seek(double fraction) {
        if (mode == Mode.ALL) mode = Mode.FADE;
        selected = low + (int) Math.round(Math.min(1, Math.max(0, fraction)) * (high - low));
    }

    double fraction() {
        return high <= low ? 0 : (selected - low) / (double) (high - low);
    }
}
