// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;

import com.miaokatze.miaokatzecore.api.camera.GridAlignment;

/** A displayed anchor is not necessarily the minimum corner of a rotated or grouped projection. */
final class HologramProjectionHud {

    private Object source, pose, siblings, selection;
    private int x, y, z;

    /** Siblings, selection and pose are immutable snapshots; a freshly copied, equal anchor is not a change. */
    boolean changed(Object source, Object pose, Object siblings, Object selection, int[] at) {
        if (source == null || at == null) {
            boolean had = this.source != null;
            this.source = this.pose = this.siblings = this.selection = null;
            return had;
        }
        if (this.source == source && this.pose == pose
            && this.siblings == siblings
            && this.selection == selection
            && x == at[0]
            && y == at[1]
            && z == at[2]) return false;
        this.source = source;
        this.pose = pose;
        this.siblings = siblings;
        this.selection = selection;
        x = at[0];
        y = at[1];
        z = at[2];
        return true;
    }

    /** Composes only when geometry, input binding, language, or the visible step changes. */
    static List<String> rows(String hint, boolean compact, boolean editing, String key, Size size, int[] at,
        int completed, BiFunction<String, String, String> text) {
        List<String> rows = new ArrayList<>(5);
        String action = switch (hint) {
            case "guide.moving" -> compact ? text.apply("lock", "Ctrl+left-click: lock")
                : text.apply("moving", "Ctrl+left-click to lock, or choose Lock position in the sidebar.");
            case "guide.locked" -> compact ? text.apply("review", "Ctrl+left-click: check materials")
                : text.apply("locked", "Ctrl+left-click or choose Check materials in the sidebar.");
            case "guide.editing" -> compact
                ? text.apply("finish", "Finish adjusting, then Ctrl+left-click: check materials")
                : text.apply("editing", "Shift+click to add · Ctrl+G to group · Ctrl+Shift+G to ungroup");
            case "guide.sitePick" -> text.apply("sitePick", "Click an installed controller to inspect it in place.");
            case "guide.site" -> text.apply("site", "Choose a channel to set its tier, or a hatch to swap.");
            default -> text.apply("repeat", "Choose Place again in the sidebar to start a fresh preview.");
        };
        rows.add(action);
        rows.add(
            key != null ? text.apply("return", "%s: return to normal view")
                .replace("%s", key) : text.apply("returnEsc", "Esc: leave the current tool, then return"));
        if (!compact && editing)
            rows.add(text.apply("finish", "Finish adjusting, then Ctrl+left-click: check materials"));
        if (size != null && at != null) {
            addSize(rows, size, compact, text);
            rows.add(targetLine(completed, at, text));
        }
        return rows;
    }

    static void addSize(List<String> rows, Size size, boolean compact, BiFunction<String, String, String> text) {
        String blocks = String
            .format(java.util.Locale.ROOT, text.apply("dimensions", "Size (X×Y×Z): %d×%d×%d"), size.x, size.y, size.z);
        String chunks = String
            .format(java.util.Locale.ROOT, text.apply("chunks", "Chunks (X×Z): %d×%d"), size.chunksX, size.chunksZ);
        if (compact) {
            rows.add(blocks);
            rows.add(chunks);
        } else rows.add(blocks + " · " + chunks);
    }

    static String targetLine(int completed, int[] at, BiFunction<String, String, String> text) {
        return completed > 0
            ? String.format(
                java.util.Locale.ROOT,
                text.apply("next", "Next: copy %d at %d, %d, %d"),
                completed + 1,
                at[0],
                at[1],
                at[2])
            : String.format(java.util.Locale.ROOT, text.apply("target", "Target: %d, %d, %d"), at[0], at[1], at[2]);
    }

    /** A successful first-person lock gets one short nudge; changing projection never inherits the offer. */
    static final class FirstLockHint {

        private Object owner;
        private long until;
        private boolean offered;

        void confirmed(Object projection, boolean firstPerson, boolean inCamera, long now) {
            if (offered || projection == null || !firstPerson || inCamera) return;
            owner = projection;
            offered = true;
            until = now + 6_000_000_000L;
        }

        boolean active(long now) {
            if (owner != null && now - until >= 0) clear();
            return owner != null;
        }

        boolean visible(Object projection, long now) {
            return active(now) && owner.equals(projection);
        }

        void clear() {
            owner = null;
        }
    }

    static final class Size {

        final int x, y, z, chunksX, chunksZ;

        Size(int x, int y, int z, int chunksX, int chunksZ) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.chunksX = chunksX;
            this.chunksZ = chunksZ;
        }
    }

    static Size measure(double[] bounds) {
        if (bounds == null) return null;
        // Minecraft block faces are integral. A face exactly on a chunk edge does not enter the next chunk.
        int x = (int) Math.floor(bounds[0]), y = (int) Math.floor(bounds[1]), z = (int) Math.floor(bounds[2]);
        int endX = (int) Math.ceil(bounds[3]), endY = (int) Math.ceil(bounds[4]), endZ = (int) Math.ceil(bounds[5]);
        if (endX <= x || endY <= y || endZ <= z) return null;
        return new Size(endX - x, endY - y, endZ - z, GridAlignment.span(x, endX, 16), GridAlignment.span(z, endZ, 16));
    }
}
