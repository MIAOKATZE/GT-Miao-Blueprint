// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraft.client.resources.IResourceManager;

/** One render-thread view owns its nodes and releases any attached layer at the same boundary. */
final class HologramPreviewAssets {

    static final HologramPreviewAssets EDITOR = new HologramPreviewAssets();
    private static HologramPreviewAssets active = EDITOR;

    private static volatile long resourceGeneration;

    interface Layer {

        void clear();
    }

    Layer layer;
    final HologramLinkNodePreview.Cache linkNodes = new HologramLinkNodePreview.Cache();

    static void install(IResourceManager resources) {
        if (resources instanceof IReloadableResourceManager manager) manager.registerReloadListener(ignored -> {
            resourceGeneration++;
            HologramRenderer.release();
        });
    }

    static long resourceGeneration() {
        return resourceGeneration;
    }

    static HologramPreviewAssets active() {
        return active;
    }

    Scope enter() {
        Scope scope = new Scope(active);
        active = this;
        return scope;
    }

    void clear() {
        try (Scope ignored = enter()) {
            if (layer != null) {
                layer.clear();
                layer = null;
            }
            HologramLinkNodePreview.begin();
        }
    }

    static final class Scope implements AutoCloseable {

        private final HologramPreviewAssets previous;

        private Scope(HologramPreviewAssets previous) {
            this.previous = previous;
        }

        @Override
        public void close() {
            active = previous;
        }
    }
}
