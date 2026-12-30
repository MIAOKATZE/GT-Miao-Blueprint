// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.Tessellator;

import org.lwjgl.opengl.GL11;

/** Screen-space measurements of the full plan. Slices and selections do not change its footprint. */
final class HologramDimensionRulers {

    static final class Edge {

        final int count;
        final String label;
        final int color;
        double x, y, dx, dy, nx, ny, length;
        int labelX, labelY, halfWidth;
        boolean compact;

        Edge(int axis, int count) {
            this.count = count;
            label = "XYZ".charAt(axis) + " " + count;
            color = HologramGizmo.COLORS[axis];
        }

        void layout(double[][] corners, int bit, HologramEditorCameraFrame frame) {
            dx = corners[bit][0] - corners[0][0];
            dy = corners[bit][1] - corners[0][1];
            length = Math.hypot(dx, dy);
            compact = true;
            if (length < halfWidth * 2 + 12) return;
            // Outward screen normal: left for height, down for both footprint dimensions.
            double sign = (bit == 2 ? dy : dx) < 0 ? -1 : 1;
            nx = -dy * sign / length;
            ny = dx * sign / length;
            double support = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < 8; i++) {
                if ((i & bit) != 0) continue;
                double distance = nx * corners[i][0] + ny * corners[i][1];
                if (distance <= support) continue;
                support = distance;
                x = corners[i][0] + nx * 10;
                y = corners[i][1] + ny * 10;
            }
            labelX = (int) Math.round(x + dx / 2);
            labelY = (int) Math.round(y + dy / 2);
            var view = frame.coordinates;
            compact = !view.contains(labelX - halfWidth, labelY - 8) || !view.contains(labelX + halfWidth, labelY + 8)
                || !view.contains(x, y)
                || !view.contains(x + dx, y + dy);
        }

        void draw(Tessellator t) {
            t.setColorOpaque_I(color);
            t.addVertex(x, y, 0);
            t.addVertex(x + dx, y + dy, 0);
            tick(t, 0, 4);
            tick(t, count, 4);
            int stride = 1;
            while (stride * length / count < 6 || count / stride > 48) stride *= 2;
            for (int i = stride; i < count; i += stride) tick(t, i, i / stride % 5 == 0 ? 3 : 1.5);
        }

        private void tick(Tessellator t, int cell, double size) {
            double tx = x + dx * cell / count, ty = y + dy * cell / count;
            t.addVertex(tx - nx * size, ty - ny * size, 0);
            t.addVertex(tx + nx * size, ty + ny * size, 0);
        }
    }

    final Edge[] edges = new Edge[3];
    private final double[][] corners = new double[8][3];
    private final double diagonal;

    HologramDimensionRulers(int[] bounds) {
        double squared = 0;
        for (int i = 0; i < 3; i++) {
            int count = bounds[i + 3] - bounds[i] + 1;
            edges[i] = new Edge(i, count);
            squared += (double) count * count;
        }
        diagonal = Math.sqrt(squared);
    }

    // Keep the same world scale throughout a rotation, with space for the labels at reset zoom.
    double fit(int width, int height, double extent) {
        int side = Math.min(width, height);
        double available = Math.max(side * .6, side - 48);
        return Math.min(1, available * extent / (diagonal * side * HologramEditorCameraFrame.FILL));
    }

    void layout(HologramEditorCameraFrame frame, double cx, double cy, double cz) {
        for (int i = 0; i < 8; i++) {
            frame.project(
                cx + ((i & 1) == 0 ? -.5 : .5) * edges[0].count,
                cy + ((i & 2) == 0 ? -.5 : .5) * edges[1].count,
                cz + ((i & 4) == 0 ? -.5 : .5) * edges[2].count,
                corners[i]);
        }
        for (int i = 0; i < 3; i++) {
            Edge edge = edges[i];
            edge.layout(corners, 1 << i, frame);
            for (int j = 0; j < i; j++) {
                Edge other = edges[j];
                if (!other.compact && Math.abs(edge.labelX - other.labelX) < edge.halfWidth + other.halfWidth + 3
                    && Math.abs(edge.labelY - other.labelY) < 16) edge.compact = true;
            }
        }
    }

    void prepare(FontRenderer font, HologramEditorCameraFrame frame, double cx, double cy, double cz) {
        for (Edge e : edges) e.halfWidth = (font.getStringWidth(e.label) + 1) / 2 + 4;
        layout(frame, cx, cy, cz);
    }

    void draw(FontRenderer font, HologramEditorCameraFrame frame, int factor) {
        var view = frame.coordinates;
        GL11.glDisable(GL11.GL_DEPTH_TEST);
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glLineWidth(Math.max(1, factor * .7f));
        Tessellator t = Tessellator.instance;
        t.startDrawing(GL11.GL_LINES);
        for (Edge e : edges) if (!e.compact) e.draw(t);
        t.draw();
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        int fallback = (int) view.x() + 8;
        for (Edge e : edges) {
            int x = e.labelX, y = e.labelY;
            if (e.compact) {
                x = fallback + e.halfWidth;
                y = (int) (view.y() + view.height()) - 14;
                fallback += e.halfWidth * 2 + 3;
            }
            Gui.drawRect(x - e.halfWidth, y - 7, x + e.halfWidth, y + 6, 0xee101a21);
            font.drawStringWithShadow(e.label, x - e.halfWidth + 4, y - 4, e.color);
        }
    }
}
