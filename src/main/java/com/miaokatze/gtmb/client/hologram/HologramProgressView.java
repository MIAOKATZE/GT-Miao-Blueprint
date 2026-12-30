// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.util.StatCollector;

import codegt.mui2.v7.modules.V8ControlSurfaces;
import codegt.mui2.v7.modules.V8ControlSurfaces.Surface;

/** One compact style for panels; HUDs use the same factual summary without taking another row of buttons. */
final class HologramProgressView {

    private HologramProgressView() {}

    static String phase(String phase) {
        String key = "gtmb.hologram.progress."
            + (phase.startsWith("localPlan.") ? "area.detail." + phase.substring("localPlan.".length()) : phase);
        String value = StatCollector.translateToLocal(key);
        return key.equals(value) ? phase.replace('.', ' ') : value;
    }

    static String summary(HologramProgress value, long now) {
        if (value == null) return "";
        return phaseLabel(value) + " · " + metric(value, now);
    }

    private static String phaseLabel(HologramProgress value) {
        return phase(value.phase) + (value.detail.isEmpty() ? ""
            : " · "
                + phase((value.phase.startsWith("snapshot.") ? "snapshot.detail." : "area.detail.") + value.detail));
    }

    private static String metric(HologramProgress value, long now) {
        String elapsed = value.elapsedSeconds(now) + "s";
        if (value.percent() < 0) return elapsed;
        String detail = detail(value);
        return (detail.isEmpty() ? "" : detail + " · ") + value.percent() + "% · " + elapsed;
    }

    static String detail(HologramProgress value) {
        if (value == null || value.total == 0) return "";
        if ("bytes".equals(value.unit))
            return HologramLibraryClient.bytes(value.done) + " / " + HologramLibraryClient.bytes(value.total);
        return value.done + " / " + value.total + " " + phase("unit." + value.unit);
    }

    static void draw(FontRenderer font, HologramProgress value, int x, int y, int width, int barHeight) {
        draw(font, value, x, y, width, barHeight, true);
    }

    static void draw(FontRenderer font, HologramProgress value, int x, int y, int width, int barHeight,
        boolean darkSurface) {
        if (value == null || width < 40) return;
        long now = System.nanoTime();
        String metric = metric(value, now);
        draw(font, value, x, y, width, barHeight, darkSurface, now, metric);
    }

    /** A fixed-height header lane: shorten the metric before it can overlap the neighbouring task. */
    static void drawCompact(FontRenderer font, HologramProgress value, int x, int y, int width, int barHeight) {
        if (value == null || width < 2) return;
        long now = System.nanoTime();
        String metric = metric(value, now);
        if (font.getStringWidth(metric) > width / 2)
            metric = value.percent() >= 0 ? value.percent() + "%" : value.elapsedSeconds(now) + "s";
        if (font.getStringWidth(metric) > width) metric = "";
        draw(font, value, x, y, width, barHeight, false, now, metric);
    }

    private static void draw(FontRenderer font, HologramProgress value, int x, int y, int width, int barHeight,
        boolean darkSurface, long now, String metric) {
        int metricWidth = font.getStringWidth(metric);
        String label = font.trimStringToWidth(phaseLabel(value), Math.max(0, width - metricWidth - 8));
        font.drawString(label, x, y, HologramEditorTheme.textColor(0xb9d5d4, darkSurface));
        font.drawString(metric, x + width - metricWidth, y, HologramEditorTheme.textColor(0xf2dca5, darkSurface));
        if (barHeight < 1) return;
        int top = y + font.FONT_HEIGHT + 3;
        var skin = HologramEditorTheme.SKIN;
        var palette = HologramEditorTheme.PALETTE;
        if (value.percent() >= 0) {
            int fill = value.percent() == 100 ? palette.statusOnline() : palette.progressA();
            V8ControlSurfaces
                .progressBar(skin, x, top, width, barHeight, value.percent() / 100f, fill, palette.progressB());
        } else {
            V8ControlSurfaces.texture(skin, Surface.PROGRESS_TRACK)
                .draw((float) x, top, width, barHeight);
            int innerWidth = Math.max(0, width - 4);
            int segment = Math.min(innerWidth, Math.max(8, innerWidth / 5)), travel = innerWidth - segment;
            long position = travel == 0 ? 0 : Math.max(0, now - value.startedAt) / 10000000L % (travel * 2L);
            int offset = (int) (position > travel ? travel * 2L - position : position);
            int inset = barHeight >= 6 ? 2 : 1;
            Gui.drawRect(
                x + 2 + offset,
                top + inset,
                x + 2 + offset + segment,
                top + barHeight - inset,
                palette.progressA());
        }
    }
}
