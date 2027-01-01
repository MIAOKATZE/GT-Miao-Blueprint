// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.miaokatze.gtmb.client.hologram.HologramDockFace.Action;

class HologramDockModesTest {

    @Test
    void monitorUsesTheMainCameraFramingAndOffersOnlyTheFullIsoEntry() {
        HologramIsometricCameraRegression.framing();
        var face = new HologramDockFace();
        face.field = face.canRotate = true;
        for (Action a : new Action[] { Action.FOCUS, Action.TOP, Action.PLANE, Action.SLICE })
            assertEquals(0, face.width(a));
        assertEquals(Action.ISO, face.hit(12, 70));
        assertEquals(Action.ISO, face.hit(130, 70));
    }

    @Test
    void physicalInsetAlwaysFitsTheCoreTarget() {
        assertEquals(85, HologramMiniature.logicalWidth(124, 12));
        for (int factor = 1; factor <= 32; factor++) {
            for (int w = 80; w <= 196; w++) {
                int actual = HologramMiniature.logicalWidth(w, factor);
                assertTrue(actual * factor <= 1024);
                if (w * factor <= 1024) assertEquals(w, actual);
            }
        }
    }

    @Test
    void everyPixelMatchesThePresentedControl() {
        HologramDockFaceRegression.verifyDock();
    }

    @Test
    void precheckUsesTheCurrentProjectionOnceWithoutRequiringALandingPosition() {
        Object projection = new Object();
        var face = new HologramDockFace();
        for (var context : HologramDockActions.Context.values()) {
            face.context = context.name();
            face.canRotate = context.canRotate();
            face.adjustable = face.canUnlock = context == HologramDockActions.Context.LOCKED;
            boolean preview = face.adjustable || context == HologramDockActions.Context.MOVING;
            assertEquals(preview, face.enabled(Action.PREVIEW_MATERIALS));
            if (!preview) continue;
            assertFalse(face.enabled(Action.PRIMARY));
            assertEquals(face.adjustable ? 165 : 144, face.height());
            assertEquals(Action.PRIMARY, face.hit(72, 125));
            assertEquals(Action.NONE, face.hit(87, 125));
            assertEquals(Action.PREVIEW_MATERIALS, face.hit(88, 125));
            assertEquals(Action.PREVIEW_MATERIALS, face.hit(136, 125));
            assertEquals(Action.NONE, face.hit(137, 125));
            face.pressed = Action.PREVIEW_MATERIALS;
            assertTrue(face.consumeClick(face.hit(105, 125), projection, projection));
            assertFalse(face.consumeClick(face.hit(105, 125), projection, projection));
            face.pressed = Action.PREVIEW_MATERIALS;
            assertFalse(face.consumeClick(face.hit(105, 125), projection, new Object()));
            face.pressed = Action.PREVIEW_MATERIALS;
            assertFalse(face.consumeClick(face.hit(72, 125), projection, projection));
        }
    }

    @Test
    void precheckDoesNotReadPendingEditsOrAnEmptyHandedDraft() {
        var face = new HologramDockFace();
        face.context = "LOCKED";
        face.canRotate = face.canUnlock = face.adjustable = true;
        for (int flags = 0; flags < 16; flags++) {
            face.field = face.emptyDraft = (flags & 1) != 0;
            face.structureActive = (flags & 2) != 0;
            face.editing = (flags & 4) != 0;
            face.collapsed = (flags & 8) != 0;
            assertEquals(flags == 0, face.enabled(Action.PREVIEW_MATERIALS));
            assertEquals(flags == 0, face.hit(115, 125) == Action.PREVIEW_MATERIALS);
        }
    }

    @Test
    void nextStepTracksFreshAimLockEditStructureAndRepeat() {
        var face = new HologramDockFace();
        face.context = "CUT_SELECTION";
        assertNull(face.guideKey());
        face.context = "MOVING";
        assertEquals("guide.moving", face.guideKey());
        face.context = "LOCKED";
        assertEquals("guide.locked", face.guideKey());
        face.editing = true;
        assertEquals("guide.editing", face.guideKey());
        face.structureActive = true;
        assertNull(face.guideKey(), "the structure editor draws its own guide");
        face.structureActive = false;
        face.editing = false;
        face.context = "WORKSPACE";
        assertEquals("guide.sitePick", face.guideKey(), "first-time physical controller picking is discoverable");
        face.repeatable = true;
        assertEquals("guide.repeat", face.guideKey());
        assertEquals(Action.REPEAT, face.hit(80, 150));
        face.repeatable = false;
        face.context = "REPEAT";
        assertEquals("guide.repeat", face.guideKey());
        assertEquals(Action.NONE, face.hit(80, 150));
    }

    @Test
    void alignmentNeedsASelectionAndDoesNotStealTheCameraRowOnLargerScreens() {
        var face = new HologramDockFace();
        face.adjustable = face.editing = true;
        for (boolean compact : new boolean[] { true, false }) {
            face.compactEdit = compact;
            int y = compact ? 70 : 170;
            assertEquals(Action.CENTER, face.hit(20, y));
            assertEquals(Action.CROSSING, face.hit(70, y));
            assertEquals(Action.STEP, face.hit(110, y));
            assertEquals(!compact, face.enabled(Action.FOCUS));
            face.selected = false;
            assertFalse(face.enabled(Action.CENTER));
            assertFalse(face.enabled(Action.STEP));
            face.selected = true;
            assertTrue(face.enabled(Action.CROSSING));
            face.pending = true;
            assertFalse(face.enabled(Action.CROSSING));
            assertFalse(face.enabled(Action.STEP));
            face.pending = false;
        }
    }

    @Test
    void structuralInputAndConstructionControlsAreExclusive() {
        var face = new HologramDockFace();
        face.adjustable = face.canUnlock = face.canRotate = face.canPrimary = true;
        assertEquals(Action.STRUCTURE, face.hit(115, 150));
        assertFalse(face.enabled(Action.STRUCTURE));
        face.structureAvailable = true;
        assertTrue(face.enabled(Action.STRUCTURE));
        face.structureActive = true;
        for (Action action : new Action[] { Action.PRIMARY, Action.UNLOCK, Action.ADJUST, Action.SPIN, Action.GROUP,
            Action.UNGROUP, Action.REMOVE, Action.PASTE }) assertFalse(face.enabled(action), action.name());
        assertTrue(face.enabled(Action.STRUCTURE), "the way out stays available");
        assertTrue(face.enabled(Action.FOCUS), "navigation is not construction");
        face.structureActive = false;
        face.editing = face.selected = true;
        face.count = 5;
        assertFalse(face.enabled(Action.GROUP), "copies in the scene need not be selected");
        face.groupSize = 2;
        assertEquals(Action.GROUP, face.hit(70, 150));
        assertEquals(Action.UNGROUP, face.hit(115, 150));
        assertTrue(face.enabled(Action.GROUP));
        assertTrue(face.enabled(Action.UNGROUP));
        face.pending = true;
        assertFalse(face.enabled(Action.STRUCTURE));
        assertFalse(face.enabled(Action.GROUP));
        assertFalse(face.enabled(Action.UNGROUP));
    }

    @Test
    void topGuideRespectsWailaDockAndViewport() {
        assertArrayEquals(new int[] { 210, 40 }, HologramDockGuideBox.place(600, 230, 180, 17, 40, 460, 8, 135, 165));
        assertArrayEquals(new int[] { 56, 8 }, HologramDockGuideBox.place(600, 230, 240, 17, 8, 300, 8, 144, 165));
        assertArrayEquals(new int[] { 288, 8 }, HologramDockGuideBox.place(520, 220, 220, 17, 8, 140, 8, 144, 165));
        assertArrayEquals(new int[] { 20, 34 }, HologramDockGuideBox.place(320, 170, 280, 17, 8, 130, 8, 94, 22));
        assertNull(HologramDockGuideBox.place(320, 120, 300, 17, 40, 120, 10, 144, 110));
    }
}
