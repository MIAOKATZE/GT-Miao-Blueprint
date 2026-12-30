// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

final class HologramDimensionRulersTest {

    @Test
    void everyVisibleScaleIsOutsideTheInclusiveBoxFromEitherHemisphere() {
        var rulers = new HologramDimensionRulers(new int[] { -17, 2, -3, 13, 15, 27 });
        assertEquals("X 31", rulers.edges[0].label);
        assertEquals("Y 14", rulers.edges[1].label);
        assertEquals("Z 31", rulers.edges[2].label);
        int visible = 0;
        for (int angle = 0; angle < 360; angle += 5) {
            for (int pitch = -90; pitch <= 90; pitch += 15) {
                var frame = new HologramEditorCameraFrame(
                    9,
                    7,
                    640,
                    300,
                    Math.toRadians(angle),
                    Math.toRadians(pitch),
                    rulers.fit(640, 300, 31),
                    -2,
                    8.5,
                    12,
                    31);
                for (var edge : rulers.edges) edge.halfWidth = 15;
                rulers.layout(frame, -2, 8.5, 12);
                for (var edge : rulers.edges) {
                    if (edge.compact) continue;
                    visible++;
                    double nearest = Double.POSITIVE_INFINITY;
                    for (int i = 0; i < 8; i++) {
                        var p = frame.project(
                            (i & 1) == 0 ? -17.5 : 13.5,
                            (i & 2) == 0 ? 1.5 : 15.5,
                            (i & 4) == 0 ? -3.5 : 27.5);
                        nearest = Math.min(nearest, (edge.x - p[0]) * edge.nx + (edge.y - p[1]) * edge.ny);
                    }
                    assertEquals(10, nearest, 1e-6);
                }
            }
        }
        assertTrue(visible > 1800);
    }

    @Test
    void singleLayerAndEdgeOnOrOffScreenAxesKeepReadouts() {
        var rulers = new HologramDimensionRulers(new int[] { 0, 0, 0, 9, 0, 9 });
        assertEquals("Y 1", rulers.edges[1].label);
        for (var e : rulers.edges) e.halfWidth = 13;
        rulers.layout(new HologramEditorCameraFrame(0, 0, 400, 300, 0, 0, 1, 0, 0, 0, 10), 0, 0, 0);
        assertTrue(rulers.edges[2].compact);
        rulers.layout(new HologramEditorCameraFrame(0, 0, 400, 300, .8, .6, 3, 200, 0, 0, 10), 0, 0, 0);
        for (var e : rulers.edges) assertTrue(e.compact);
    }
}
