// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

/** Position the paper guide without painting over the draggable input surface. All dimensions are scaled GUI pixels. */
final class HologramDockGuideBox {

    private HologramDockGuideBox() {}

    static int[] place(int screenW, int screenH, int w, int h, int top, int dockX, int dockY, int dockW, int dockH) {
        int margin = 4, left = (screenW - w) / 2;
        if (left < 0 || top < 0 || top + h > screenH) return null;
        if (left + w + margin <= dockX || left >= dockX + dockW + margin
            || top + h + margin <= dockY
            || top >= dockY + dockH + margin) return new int[] { left, top };
        if (dockX - margin - w >= margin) return new int[] { dockX - margin - w, top };
        if (dockX + dockW + margin + w <= screenW - margin) return new int[] { dockX + dockW + margin, top };
        int below = dockY + dockH + margin;
        return below + h <= screenH - margin ? new int[] { left, below } : null;
    }
}
