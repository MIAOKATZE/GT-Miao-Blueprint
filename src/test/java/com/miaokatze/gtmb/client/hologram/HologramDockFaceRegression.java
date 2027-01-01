// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import com.miaokatze.gtmb.client.hologram.HologramDockFace.Action;
import com.miaokatze.gtmb.testutil.SimpleAssert;

/** Compare every HUD pixel against the rectangles used by the painter, including disabled controls. */
public final class HologramDockFaceRegression {

    private HologramDockFaceRegression() {}

    public static void run() {
        HologramAdjustPickRegression.run();
        verifyDock();
    }

    static void verifyDock() {
        for (int flags = 0; flags < 8; flags++) {
            var preview = new HologramDockFace();
            preview.field = (flags & 1) != 0;
            preview.layers = (flags & 2) != 0;
            preview.adjustable = preview.canUnlock = (flags & 4) != 0;
            preview.context = preview.canUnlock ? "LOCKED" : "MOVING";
            preview.canRotate = true;
            verifyPixels(preview, preview.width(), preview.height());
        }
        HologramDockFace face = new HologramDockFace();
        face.context = "SITE";
        for (var page : HologramIsoSite.Page.values()) {
            face.beginSitePage(page, null);
            for (boolean field : new boolean[] { false, true }) {
                face.field = field;
                verifyPixels(face, face.width(), face.height());
                if (field && face.width(Action.SITE_GROUP) > 0) {
                    SimpleAssert.eq(130, face.width(Action.SITE_GROUP), "full group name");
                    SimpleAssert.eq(130, face.width(Action.SITE_NEXT), "full candidate name");
                }
            }
        }
        face.field = false;
        face.context = "NONE";
        for (int flags = 0; flags < 8; flags++) {
            face.collapsed = (flags & 1) != 0;
            face.canRotate = (flags & 2) != 0;
            face.canUnlock = (flags & 4) != 0;
            geometry(face);
            availability(face);
            face.repeatable = true;
            geometry(face);
            face.repeatable = false;
            if (face.canRotate && face.canUnlock) {
                face.adjustable = true;
                geometry(face);
                face.editing = true;
                geometry(face);
                face.compactEdit = true;
                geometry(face);
                face.compactEdit = false;
                face.structureAvailable = face.structureActive = true;
                face.editing = false;
                geometry(face);
                face.adjustable = face.structureActive = face.structureAvailable = false;
            }
        }
    }

    private static void geometry(HologramDockFace face) {
        int w = face.width(), h = face.height();
        SimpleAssert.eq(face.collapsed ? 94 : 144, w, "dock width");
        SimpleAssert.eq(
            face.collapsed ? 22
                : face.editing && !face.compactEdit ? 186 : face.adjustable || face.repeatable ? 165 : 144,
            h,
            "dock height");
        if (!face.collapsed && !face.adjustable) {
            Action main = face.canRotate ? Action.ROTATE : Action.SLICE;
            SimpleAssert.eq(face.canUnlock ? 85 : 130, face.width(main), "vacant unlock space reused");
            SimpleAssert.eq(face.canUnlock ? Action.UNLOCK : main, face.hit(115, 95), "right end of the turn row");
        }
        verifyPixels(face, w, h);
        face.field = true;
        verifyPixels(face, face.width(), face.height());
        face.field = false;
    }

    private static void verifyPixels(HologramDockFace face, int w, int h) {
        if (!face.field && !face.collapsed) {
            SimpleAssert.that(face.enabled(Action.SLICE), "x-ray remains reachable in every isometric mode");
            if (face.canRotate || "SITE".equals(face.context))
                SimpleAssert.eq(Action.SLICE, face.hit(108, 13), "x-ray beside fold button");
        }
        Action[][] pixels = new Action[h][w];
        for (Action action : Action.values()) {
            int left = face.left(action), top = face.top(action);
            int right = left + face.width(action), bottom = top + face.height(action);
            SimpleAssert.that(left >= 0 && top >= 0 && right <= w && bottom <= h, "control within HUD");
            for (int y = top; y < bottom; y++) {
                for (int x = left; x < right; x++) {
                    SimpleAssert.that(pixels[y][x] == null, "control rectangles never overlap");
                    pixels[y][x] = action;
                }
            }
        }
        for (int y = -1; y <= h; y++) {
            for (int x = -1; x <= w; x++) {
                Action expected = x < 0 || y < 0 || x >= w || y >= h ? null : pixels[y][x];
                Action hit = face.hit(x, y);
                SimpleAssert.eq(expected == null ? Action.NONE : expected, hit, "hit follows drawn rectangle");
                if (face.collapsed && x >= 0 && y >= 0 && x < w && y < h)
                    SimpleAssert.eq(Action.FOLD, hit, "entire compact strip expands");
            }
        }
    }

    private static void availability(HologramDockFace face) {
        for (int level = -1; level <= 255; level++) {
            face.planeY = level;
            for (boolean ready : new boolean[] { false, true }) {
                face.canPrimary = ready;
                for (Action action : Action.values()) {
                    boolean available = switch (action) {
                        case NONE, ADJUST, SPIN, UNDO, REDO, SNAP, REMOVE, COPY, PASTE, STRUCTURE, GROUP, UNGROUP, CENTER, CROSSING, STEP, REPEAT, PREVIEW_MATERIALS -> false;
                        case SITE_OVERVIEW, SITE_DIFFERENCE, SITE_CHANNEL, SITE_HATCH, SITE_GROUP, SITE_NEXT, SITE_BACK, SITE_STEP, SITE_APPLY, SITE_LEAVE, SITE_REVIEW -> false;
                        case LAYER_MODE, LAYER_RULER, LAYER_ALL -> face.layers;
                        case FOLD -> true;
                        case LOWER -> level > 0;
                        case RAISE -> level >= 0 && level < 255;
                        case SLICE -> true;
                        case ROTATE -> face.canRotate;
                        case UNLOCK -> face.canUnlock;
                        case PRIMARY -> ready;
                        default -> true;
                    };
                    if (face.collapsed) available = action == Action.FOLD;
                    SimpleAssert.eq(available, face.enabled(action), action.name());
                }
            }
        }
    }
}
