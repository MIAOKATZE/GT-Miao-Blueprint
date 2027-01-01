// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

/** Local HUD geometry shared by drawing, pointer capture and the offline preview. */
final class HologramDockFace {

    static final int WIDTH = 144, HEIGHT = 144, COLLAPSED_WIDTH = 94, COLLAPSED_HEIGHT = 22;

    enum Action {

        NONE(0, 0, 0, 0),
        HEADER(0, 0, 120, 22),
        FOLD(120, 5, 18, 16),
        LAYER_MODE(7, 0, 85, 17),
        LAYER_ALL(95, 0, 42, 17),
        LAYER_RULER(7, 0, 130, 12),
        PLANE(7, 44, 86, 18),
        LOWER(96, 44, 19, 18),
        RAISE(118, 44, 19, 18),
        FOCUS(7, 65, 41, 18),
        ISO(51, 65, 41, 18),
        TOP(95, 65, 42, 18),
        ROTATE(7, 86, 85, 18),
        SLICE(7, 86, 85, 18),
        UNLOCK(95, 86, 42, 18),
        ADJUST(7, 86, 41, 18),
        SPIN(51, 86, 41, 18),
        REMOVE(95, 86, 42, 18),
        UNDO(7, 44, 41, 18),
        REDO(51, 44, 41, 18),
        SNAP(95, 44, 42, 18),
        COPY(7, 119, 63, 19),
        PASTE(73, 119, 64, 19),
        PRIMARY(7, 119, 130, 19),
        PREVIEW_MATERIALS(88, 119, 49, 19),
        STRUCTURE(7, 141, 41, 18),
        GROUP(51, 141, 41, 18),
        UNGROUP(95, 141, 42, 18),
        CENTER(7, 162, 41, 18),
        CROSSING(51, 162, 41, 18),
        STEP(95, 162, 42, 18),
        REPEAT(7, 141, 130, 18),
        SITE_OVERVIEW(7, 40, 62, 17),
        SITE_DIFFERENCE(73, 40, 64, 17),
        SITE_CHANNEL(7, 60, 62, 17),
        SITE_HATCH(73, 60, 64, 17),
        SITE_GROUP(7, 81, 62, 17),
        SITE_NEXT(73, 81, 64, 17),
        SITE_BACK(7, 101, 34, 17),
        SITE_STEP(44, 101, 34, 17),
        SITE_APPLY(81, 101, 56, 17),
        SITE_LEAVE(7, 123, 47, 17),
        SITE_REVIEW(57, 123, 80, 17);

        final int x, y, w, h;

        Action(int x, int y, int w, int h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }
    }

    private static final Action[] ACTIONS = Action.values();

    boolean field, compactEdit, collapsed, canRotate, canUnlock, canPrimary, slice, emptyDraft;
    boolean adjustable, editing, undo, redo, snap, copy, paste, pending, selected;
    boolean structureAvailable, structureActive, repeatable;
    boolean siteCanEdit, siteCanApply;
    private boolean sitePaletteVisible, siteToolsStale;
    String sitePage = "", siteLine = "", siteDetail = "", siteAux = "", siteNext = "", siteImpactExtent;
    int count, groupSize, tooltipTop;
    String message, step = "1";
    int[] anchor;
    int planeY = -1;
    boolean layers;
    int layer;
    double fraction;
    String mode = "ALL";
    String context = "NONE", toggleKey = "", planeKey = "";
    Action hover = Action.NONE, pressed = Action.NONE;

    int width() {
        return collapsed ? COLLAPSED_WIDTH : WIDTH;
    }

    int height() {
        return collapsed ? COLLAPSED_HEIGHT : expandedHeight();
    }

    void beginSitePage(HologramIsoSite.Page page, String impactExtent) {
        sitePage = page.name();
        siteAux = siteNext = "";
        siteImpactExtent = page == HologramIsoSite.Page.DIFFERENCE ? impactExtent : null;
    }

    int expandedHeight() {
        return baseHeight() + (layers ? 34 : 0);
    }

    int baseHeight() {
        if (field && !canRotate && !"SITE".equals(context)) return repeatable ? 132 : 110;
        if (field && adjustable && editing) return HEIGHT;
        // Keep tabs and the confirmation row stationary when switching site pages.
        if ("SITE".equals(context)) return field ? HEIGHT + 20 : HEIGHT;
        if (adjustable && editing && !compactEdit) return HEIGHT + 42;
        return adjustable || repeatable ? HEIGHT + 21 : HEIGHT;
    }

    String guideKey() {
        if ("SITE".equals(context)) return "guide.site";
        if ("WORKSPACE".equals(context) && !repeatable) return "guide.sitePick";
        if ("MOVING".equals(context)) return "guide.moving";
        if ("LOCKED".equals(context)) {
            if (structureActive) return null; // The structure panel owns its own contextual hint.
            return editing ? "guide.editing" : "guide.locked";
        }
        return repeatable || "REPEAT".equals(context) ? "guide.repeat" : null;
    }

    boolean sliceInHeader() {
        return !collapsed && !field && (canRotate || "SITE".equals(context));
    }

    int left(Action action) {
        if (action == Action.SLICE && sliceInHeader()) return 99;
        if (field && action == Action.SITE_NEXT) return Action.SITE_GROUP.x;
        if (field && action == Action.ISO) return 7;
        return collapsed ? 0 : action.x;
    }

    int top(Action action) {
        if (collapsed || !visible(action)) return 0;
        if (action == Action.LAYER_MODE || action == Action.LAYER_ALL) return baseHeight() - 1;
        if (action == Action.LAYER_RULER) return baseHeight() + 17;
        if (action == Action.SLICE && sliceInHeader()) return Action.FOLD.y;
        if (field && "SITE".equals(context)) return switch (action) {
            case SITE_NEXT, SITE_BACK, SITE_STEP, SITE_APPLY, SITE_LEAVE, SITE_REVIEW -> action.y + 20;
            default -> action.y;
        };
        if (field && !canRotate && !"SITE".equals(context)) {
            if (action == Action.ISO) return 44;
            if (action == Action.PRIMARY) return 82;
            if (action == Action.REPEAT) return 103;
        }
        if (field && editing) {
            if (action == Action.CENTER || action == Action.CROSSING || action == Action.STEP) return 65;
            if (action == Action.STRUCTURE) return 119;
        }
        if (compactEdit && (action == Action.CENTER || action == Action.CROSSING || action == Action.STEP))
            return Action.FOCUS.y;
        return action.y;
    }

    int width(Action action) {
        if (collapsed) return action == Action.FOLD ? COLLAPSED_WIDTH : 0;
        if (!visible(action)) return 0;
        if (sliceInHeader()) {
            if (action == Action.HEADER) return 99;
            if (action == Action.SLICE) return Action.FOLD.w;
        }
        if (field && (action == Action.SITE_GROUP || action == Action.SITE_NEXT)) return Action.PRIMARY.w;
        if (field && action == Action.ISO) return Action.PRIMARY.w;
        if (action == Action.PRIMARY && visible(Action.PREVIEW_MATERIALS))
            return Action.PREVIEW_MATERIALS.x - Action.PRIMARY.x - 3;
        if (action == Action.STRUCTURE && (!editing || field)) return Action.PRIMARY.w;
        if (!canUnlock && (action == Action.ROTATE || action == Action.SLICE)) return Action.PRIMARY.w;
        return action.w;
    }

    int height(Action action) {
        if (collapsed) return action == Action.FOLD ? COLLAPSED_HEIGHT : 0;
        if (action == Action.SLICE && sliceInHeader()) return Action.FOLD.h;
        return visible(action) ? action.h : 0;
    }

    static boolean sitePaletteAction(Action action) {
        return switch (action) {
            case SITE_GROUP, SITE_NEXT, SITE_BACK, SITE_STEP, SITE_APPLY -> true;
            default -> false;
        };
    }

    boolean sitePaletteVisible() {
        return sitePaletteVisible;
    }

    void presentSitePalette(boolean visible) {
        sitePaletteVisible = visible;
        siteToolsStale = false;
    }

    void siteToolsStale() {
        siteToolsStale = true;
    }

    private boolean visible(Action action) {
        if (action == Action.LAYER_MODE || action == Action.LAYER_ALL || action == Action.LAYER_RULER) return layers;
        boolean site = "SITE".equals(context);
        if (action.name()
            .startsWith("SITE_")) {
            if (!site) return false;
            if (sitePaletteAction(action)) return !sitePaletteVisible && !siteToolsStale
                && ("CHANNEL".equals(sitePage) || "HATCH".equals(sitePage));
            return true;
        }
        if (action == Action.SLICE) return !field;
        if (site) return action == Action.HEADER || action == Action.FOLD;
        if (field && !canRotate) return action == Action.HEADER || action == Action.FOLD
            || action == Action.ISO
            || action == Action.PRIMARY
            || action == Action.REPEAT && repeatable;
        if (field && (action == Action.FOCUS || action == Action.TOP || action == Action.PLANE)) return false;
        if (field && editing && switch (action) {
            case FOCUS, TOP, ISO, REMOVE, COPY, PASTE, GROUP, UNGROUP -> true;
            default -> false;
        }) return false;
        switch (action) {
            case PREVIEW_MATERIALS -> {
                return !emptyDraft && !editing
                    && !structureActive
                    && ("MOVING".equals(context) || "LOCKED".equals(context));
            }
            case STRUCTURE -> {
                return adjustable;
            }
            case GROUP, UNGROUP -> {
                return adjustable && editing && !structureActive;
            }
            case REPEAT -> {
                return repeatable && !adjustable;
            }
            case ADJUST, SPIN -> {
                return adjustable;
            }
            case FOCUS, ISO, TOP -> {
                return !editing || !compactEdit;
            }
            case CENTER, CROSSING, STEP -> {
                return adjustable && editing && !structureActive;
            }
            case UNDO, REDO, SNAP, REMOVE, COPY, PASTE -> {
                return editing;
            }
            case LOWER, RAISE, PLANE, PRIMARY -> {
                return !editing;
            }
            case UNLOCK -> {
                return canUnlock && !editing;
            }
            case ROTATE -> {
                return canRotate && !adjustable;
            }
            default -> {}
        }
        return true;
    }

    boolean enabled(Action action) {
        if (width(action) == 0) return false;
        if (field && switch (action) {
            case LOWER, RAISE, PLANE -> !adjustable;
            case COPY, PASTE, GROUP, UNGROUP, REMOVE, SNAP -> true;
            case FOCUS, TOP, SLICE -> !canRotate;
            default -> false;
        }) return false;
        if (structureActive && switch (action) {
            case PRIMARY, UNLOCK, ADJUST, SPIN, ROTATE, COPY, PASTE, REMOVE, UNDO, REDO, SNAP, GROUP, UNGROUP -> true;
            default -> false;
        }) return false;
        return switch (action) {
            case SITE_GROUP, SITE_NEXT, SITE_BACK, SITE_STEP, SITE_REVIEW -> siteCanEdit;
            case SITE_APPLY -> siteCanEdit && siteCanApply;
            case LAYER_ALL -> !"ALL".equals(mode);
            case STRUCTURE -> structureActive || structureAvailable && !pending;
            case GROUP -> groupSize > 1 && !pending;
            case UNGROUP -> groupSize > 1 && !pending;
            case REPEAT -> repeatable;
            case UNDO -> undo;
            case REDO -> redo;
            case CENTER, CROSSING, STEP -> selected && !pending;
            case SNAP -> !pending;
            case SPIN -> !editing || selected && !pending;
            case COPY -> copy;
            case PASTE -> paste;
            case REMOVE -> selected && count > 1 && !pending;
            case UNLOCK -> count <= 1;
            case LOWER -> field || planeY > 0;
            case RAISE -> field || planeY >= 0 && planeY < 255;
            case PRIMARY -> canPrimary;
            default -> true;
        };
    }

    boolean consumeClick(Action released, Object pressedIdentity, Object currentIdentity) {
        Action action = pressed;
        pressed = Action.NONE;
        return action != Action.NONE && action == released
            && enabled(action)
            && pressedIdentity != null
            && pressedIdentity == currentIdentity;
    }

    Action hit(int localX, int localY) {
        if (localX < 0 || localY < 0 || localX >= width() || localY >= height()) return Action.NONE;
        if (collapsed) return Action.FOLD;
        for (Action action : ACTIONS) {
            if (localY >= top(action) && localY < top(action) + height(action)
                && localX >= left(action)
                && localX < left(action) + width(action)) return action;
        }
        return Action.NONE;
    }
}
