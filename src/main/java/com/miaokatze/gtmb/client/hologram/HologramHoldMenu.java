// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.List;

/** A cycling control owns its pointer from press through release, including a slide over its list. */
final class HologramHoldMenu {

    static final long HOLD = 280_000_000L;
    private static final int ROW = 17;
    private final long start;
    private final int left, top, width, rows;
    final List<String> labels;
    final int current;
    private int offset;
    private long nextScroll;

    HologramHoldMenu(List<String> labels, int current, int left, int top, int width, int height, long now) {
        this.labels = labels;
        this.current = current;
        this.left = left;
        this.top = top;
        this.width = width;
        rows = Math.min(labels.size(), Math.max(1, height / ROW));
        start = now + HOLD;
        nextScroll = start + 280_000_000L;
        offset = clamp(current - rows / 2);
    }

    private int clamp(int first) {
        return Math.max(0, Math.min(first, labels.size() - rows));
    }

    private int hit(int x, int y) {
        if (x < left || x >= left + width || y < top || y >= top + rows * ROW) return -1;
        return offset + (y - top) / ROW;
    }

    int release(int x, int y, int button, boolean onButton, long now) {
        if (now >= start) return hit(x, y);
        return onButton ? Math.floorMod(current + (button == 1 ? -1 : 1), labels.size()) : -1;
    }

    void scroll(int delta) {
        offset = clamp(offset - Integer.signum(delta));
    }

    void draw(int x, int y, long now) {
        if (now < start) return;
        if (now >= nextScroll && x >= left && x < left + width) {
            int dir = y >= top && y < top + 5 ? -1 : y >= top + rows * ROW - 5 ? 1 : 0;
            if (dir != 0) {
                offset = clamp(offset + dir);
                nextScroll = now + 150_000_000L;
            }
        }
        int hover = hit(x, y);
        var skin = HologramEditorTheme.PALETTE;
        HologramEditorTheme.PANEL.draw((float) left - 2, top - 2, width + 4, rows * ROW + 4);
        for (int r = 0; r < rows; r++) {
            int index = offset + r, yy = top + r * ROW;
            boolean active = index == hover;
            HologramEditorNativeTheme.background(true, false, active, index == current)
                .draw((float) left, yy, width, ROW);
            HologramDockPainter.label(
                labels.get(index),
                left + 5,
                yy,
                width - 12,
                ROW,
                index == current ? skin.textOnPrimary() : skin.textOnButton());
        }
        if (rows < labels.size()) {
            int length = rows * ROW;
            int y0 = top + length * offset / labels.size();
            net.minecraft.client.gui.Gui.drawRect(
                left + width - 4,
                y0,
                left + width - 2,
                top + length * (offset + rows) / labels.size(),
                0xffc78f38);
        }
    }
}
