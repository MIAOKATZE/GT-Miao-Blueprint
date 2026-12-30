// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

import com.miaokatze.gtmb.client.hologram.HologramDockFace.Action;
import com.miaokatze.gtmb.client.hologram.HologramProjectionLayers.Mode;

class HologramProjectionLayersTest {

    @Test
    void relativeLayersSurvivePoseChangesButNeverCrossProjects() {
        Object project = new Object();
        var layers = new HologramProjectionLayers();
        assertTrue(layers.bind(project, -3, 5));
        assertEquals(Mode.ALL, layers.mode());
        layers.cycle();
        assertEquals(Mode.FADE, layers.mode());
        assertEquals(4, layers.layer());
        layers.seek(0);
        assertEquals(-3, layers.layer());
        layers.cycle();
        layers.bind(project, -1, 6);
        assertEquals(Mode.SINGLE, layers.mode());
        assertEquals(-1, layers.layer());
        layers.bind(new Object(), -1, 6);
        assertEquals(Integer.MAX_VALUE, layers.layer());
        assertFalse(layers.bind(null, 0, 0));
    }

    @Test
    void insetFiltersTheSharedListsWithoutChangingTheWorldOrAnAlreadyPresentedFrame() {
        var world = new HologramProjectionLayers();
        var miniature = new HologramProjectionLayers();
        Object placement = new Object();
        assertTrue(world.bind(placement, -5, 5));
        assertTrue(miniature.bind(placement, -5, 5));
        var full = HologramProjectionLayers.View.FULL;
        for (int base = -150; base <= 300; base += 3) {
            miniature.seek(.3);
            var selected = full.select(miniature.layer(), base, miniature.mode() == Mode.FADE);
            assertEquals(-2, selected.relative);
            assertSame(selected, selected.select(-2, base, true));
            assertSame(full, full.select(world.layer(), base, false));
            miniature.cycle();
            var single = selected.select(miniature.layer(), base, false);
            for (int y = base - 5; y <= base + 5; y++) {
                assertTrue(full.solid(y));
                assertEquals(y <= base - 2, selected.solid(y));
                assertEquals(y == base - 2, single.solid(y));
            }
            assertTrue(single.solid(Integer.MIN_VALUE));
            miniature.showAll();
            assertSame(full, single.select(miniature.layer(), base, false));
        }
    }

    @Test
    void rulerRoundTripsEveryLayerAndClampsOutOfBoundsDrags() {
        var layers = new HologramProjectionLayers();
        for (int count = 1; count <= 255; count++) {
            assertTrue(layers.bind(new Object(), -93, count - 93));
            for (int i = -1; i <= count + 1; i++) {
                layers.seek(i / (double) count);
                assertEquals(Math.max(0, Math.min(count, i)) - 93, layers.layer());
                int previous = layers.layer();
                layers.seek(layers.fraction());
                assertEquals(previous, layers.layer());
            }
            layers.command("allLayers", null);
            assertEquals(Mode.ALL, layers.mode());
            layers.command("allLayers", -92);
            assertEquals(Mode.SINGLE, layers.mode());
            assertEquals(-92, layers.layer());
            layers.command("layerDown", null);
            assertEquals(-93, layers.layer());
        }
    }

    @Test
    void layerToolsDoNotCoverTheConstructionActions() {
        for (String context : new String[] { "MOVING", "LOCKED", "SITE" }) for (int flags = 0; flags < 8; flags++) {
            var face = new HologramDockFace();
            face.context = context;
            face.field = (flags & 1) != 0;
            face.adjustable = context.equals("LOCKED");
            face.editing = face.adjustable && (flags & 2) != 0;
            face.compactEdit = (flags & 4) != 0;
            face.canRotate = !context.equals("SITE");
            int height = face.expandedHeight();
            assertEquals(0, face.width(Action.LAYER_MODE));
            face.layers = true;
            assertFalse(face.enabled(Action.LAYER_ALL));
            face.mode = "FADE";
            assertTrue(face.enabled(Action.LAYER_ALL));
            assertEquals(height + 34, face.expandedHeight());
            for (Action action : new Action[] { Action.LAYER_MODE, Action.LAYER_ALL, Action.LAYER_RULER }) {
                int top = face.top(action);
                assertEquals(action, face.hit(face.left(action) + 1, top + 1));
                assertTrue(top + face.height(action) <= face.expandedHeight());
            }
        }
    }
}
