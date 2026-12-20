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
        PRIMARY(7, 119, 130, 19);

        final int x, y, w, h;

        Action(int x, int y, int w, int h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }
    }

    private static final Action[] ACTIONS = Action.values();

    boolean collapsed, canRotate, canUnlock, canPrimary, slice;
    boolean adjustable, editing, undo, redo, snap, copy, paste, pending, selected;
    int count;
    String message;
    int[] anchor;
    int planeY = -1;
    String context = "NONE", toggleKey = "", planeKey = "";
    Action hover = Action.NONE, pressed = Action.NONE;

    int width() {
        return collapsed ? COLLAPSED_WIDTH : WIDTH;
    }

    int height() {
        return collapsed ? COLLAPSED_HEIGHT : HEIGHT;
    }

    int left(Action action) {
        return collapsed ? 0 : action.x;
    }

    int top(Action action) {
        return collapsed ? 0 : action.y;
    }

    int width(Action action) {
        if (collapsed) return action == Action.FOLD ? COLLAPSED_WIDTH : 0;
        if (!visible(action)) return 0;
        if (!canUnlock && (action == Action.ROTATE || action == Action.SLICE)) return Action.PRIMARY.w;
        return action.w;
    }

    int height(Action action) {
        if (collapsed) return action == Action.FOLD ? COLLAPSED_HEIGHT : 0;
        return visible(action) ? action.h : 0;
    }

    private boolean visible(Action action) {
        switch (action) {
            case ADJUST, SPIN -> {
                return adjustable;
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
        return action != (canRotate ? Action.SLICE : Action.ROTATE);
    }

    boolean enabled(Action action) {
        if (width(action) == 0) return false;
        return switch (action) {
            case UNDO -> undo;
            case REDO -> redo;
            case SNAP -> !pending;
            case SPIN -> !editing || selected && !pending;
            case COPY -> copy;
            case PASTE -> paste;
            case REMOVE -> selected && count > 1 && !pending;
            case UNLOCK -> count <= 1;
            case LOWER -> planeY > 0;
            case RAISE -> planeY >= 0 && planeY < 255;
            case PRIMARY -> canPrimary;
            default -> true;
        };
    }

    Action hit(int localX, int localY) {
        if (localX < 0 || localY < 0 || localX >= width() || localY >= height()) return Action.NONE;
        if (collapsed) return Action.FOLD;
        for (Action action : ACTIONS) {
            if (localY >= action.y && localY < action.y + action.h
                && localX >= action.x
                && localX < action.x + width(action)) return action;
        }
        return Action.NONE;
    }
}
