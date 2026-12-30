// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.client.hologram.HologramAssemblyGeometry.Electrode;
import com.miaokatze.gtmb.client.hologram.HologramAssemblyGeometry.P;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Frame;

/** The native terrain renderer supplies the four oriented atlas coordinates, including CTM variants. */
final class HologramAssemblyCasing {

    @Desugar
    private record Face(int x, int y, int z, int side, int u0, int t0, int u1, int t1) {}

    @Desugar
    private record Panel(P corner, P across, P rise, float[] uv, Face patch, int side, int seed, double spread,
        double poleLight, double shoeLight, int electrode) {}

    private final Map<Face, float[]> faces = new HashMap<>();
    private final List<Face> captured = new ArrayList<>();
    private final List<Panel> panels = new ArrayList<>();
    private HologramAssemblyGeometry selected;
    private int selectedCount;

    void clear() {
        faces.clear();
        captured.clear();
        panels.clear();
        selected = null;
        selectedCount = 0;
    }

    void resetSelection() {
        panels.clear();
        selected = null;
        selectedCount = 0;
    }

    boolean isSelected(HologramAssemblyGeometry geo) {
        return geo != null && selected == geo && selectedCount == captured.size();
    }

    private static double value(int[] vertices, int at) {
        return Float.intBitsToFloat(vertices[at]);
    }

    void add(int[] v, int count, int ox, int oz) {
        // The optional sheen must never retain a second unbounded copy of the native hull.
        for (int i = 0; i + 3 < count && captured.size() < 1 << 16; i += 4) {
            int a = i * 8, b = a + 8, c = a + 16, d = a + 24;
            double x = value(v, a), y = value(v, a + 1), z = value(v, a + 2);
            double ax = value(v, b) - x, ay = value(v, b + 1) - y, az = value(v, b + 2) - z;
            double bx = value(v, d) - x, by = value(v, d + 1) - y, bz = value(v, d + 2) - z;
            double nx = ay * bz - az * by, ny = az * bx - ax * bz, nz = ax * by - ay * bx;
            double magnitude = Math.max(Math.abs(nx), Math.max(Math.abs(ny), Math.abs(nz)));
            if (magnitude < .00001) continue;
            int side = nx < -.999 * magnitude ? 0
                : nx > .999 * magnitude ? 1
                    : nz < -.999 * magnitude ? 2 : nz > .999 * magnitude ? 3 : ny > .999 * magnitude ? 5 : -1;
            if (side < 0) continue;
            int dx = HologramAssemblyGeometry.DX[side], dz = HologramAssemblyGeometry.DZ[side];
            int cx = (int) Math.floor(.5 * (x + value(v, c)) - .001 * dx);
            int cy = (int) Math.floor(.5 * (y + value(v, c + 1)) - (side == 5 ? .001 : 0));
            int cz = (int) Math.floor(.5 * (z + value(v, c + 2)) - .001 * dz);
            int u0 = 256, u1 = 0, t0 = 256, t1 = 0;
            for (int j = a; j <= d; j += 8) {
                double rx = value(v, j) - cx, ry = value(v, j + 1) - cy, rz = value(v, j + 2) - cz;
                double depth = side < 2 ? rx : side < 4 ? rz : ry;
                if (Math.abs(depth - (side == 5 ? 1 : side % 2)) > .002) {
                    u1 = -1;
                    break;
                }
                int u = lane(side, rx, rz), t = (int) Math.round(256 * (side == 5 ? rz : ry));
                u0 = Math.min(u0, u);
                u1 = Math.max(u1, u);
                t0 = Math.min(t0, t);
                t1 = Math.max(t1, t);
            }
            if (u0 < 0 || t0 < 0 || u1 > 256 || t1 > 256 || u1 <= u0 || t1 <= t0) continue;
            Face face = new Face(ox + cx, cy, oz + cz, side, u0, t0, u1, t1);
            if (faces.containsKey(face)) continue;
            float[] uv = new float[8];
            int corners = 0;
            for (int j = a; j <= d; j += 8) {
                int u = lane(side, value(v, j) - cx, value(v, j + 2) - cz),
                    t = (int) Math.round(256 * (side == 5 ? value(v, j + 2) - cz : value(v, j + 1) - cy));
                if ((u != u0 && u != u1) || (t != t0 && t != t1)) break;
                int corner = t == t0 ? (u == u0 ? 0 : 1) : (u == u0 ? 3 : 2);
                uv[2 * corner] = (float) value(v, j + 3);
                uv[2 * corner + 1] = (float) value(v, j + 4);
                corners |= 1 << corner;
            }
            if (corners == 15) {
                faces.put(face, uv);
                captured.add(face);
            }
        }
    }

    private static int lane(int side, double rx, double rz) {
        return (int) Math.round(256 * (side == 0 ? rz : side == 1 ? 1 - rz : side == 2 ? 1 - rx : rx));
    }

    void draw(Frame f, HologramAssemblyGeometry geo, P eye, double age, double lift, double remaining, boolean crush) {
        if (remaining <= 0 || age > 1.25 || faces.isEmpty()) return;
        if (selected != geo || selectedCount != faces.size()) select(f, geo);
        double fade = crush ? Math.min(1, (age + 2.05) * 2.5)
            : Math.min(1, (age + 1.40) * 4) * (1 - HologramAssemblyGeometry.clamp((age - .30) / .95));
        if (fade <= 0) return;
        double cap = (f.maxY() - f.minY() + 1) * remaining;
        for (Panel p : panels) {
            P a = p.corner.add(0, lift, 0);
            int s = p.side;
            double facing = s == 5 ? eye.y() - a.y()
                : (eye.x() - a.x()) * HologramAssemblyGeometry.DX[s]
                    + (eye.z() - a.z()) * HologramAssemblyGeometry.DZ[s];
            if (facing <= 0 || p.corner.y() + p.rise.y() > cap + .005) continue;
            double light = HologramAssemblyField.current(age, crush, p.electrode)
                * Math.max(p.poleLight, p.shoeLight / (1 + lift * .32));
            double phase = Math.min(1.25, Math.max(0, age + .26));
            double reflection = .52
                + .48 * Math.cos(.71 * a.x() + .43 * a.z() - .60 * p.corner.y() - 1.25 * phase + (s < 2 ? .85 : 0));
            double alpha = s == 5 ? .82 * light : Math.max(light * .83, fade * (.25 + .66 * reflection) * p.spread);
            HologramAssemblyFieldDraw.INSTANCE.casing(
                a,
                p.across,
                p.rise,
                p.uv,
                p.patch.u0,
                p.patch.t0,
                p.patch.u1,
                p.patch.t1,
                s == 5 ? 6 : 7,
                p.seed,
                alpha,
                1,
                2 + ((int) Math.floor(p.corner.y()) + f.minY() - f.overallMinY()) % 2,
                light);
        }
    }

    void select(Frame f, HologramAssemblyGeometry geo) {
        select(f, geo, Long.MAX_VALUE);
    }

    boolean select(Frame f, HologramAssemblyGeometry geo, long deadline) {
        if (geo == null || !geo.isComplete()) return false;
        if (selected != geo) {
            selected = geo;
            selectedCount = 0;
            panels.clear();
        }
        double spread = Math.min(7, 1.8 + .32 * Math.cbrt(geo.volume));
        int processed = 0;
        for (; selectedCount < captured.size(); selectedCount++) {
            if (deadline != Long.MAX_VALUE && processed > 0 && (processed & 63) == 0 && System.nanoTime() >= deadline)
                return false;
            processed++;
            Face face = captured.get(selectedCount);
            int x = face.x - f.minX(), y = face.y - f.minY(), z = face.z - f.minZ(), s = face.side;
            int nx = HologramAssemblyGeometry.DX[s], nz = HologramAssemblyGeometry.DZ[s];
            if (!geo.exposed(x, y, z, s)) continue;
            P center = new P(x + .5 + .5 * nx, y + (s == 5 ? 1 : .5), z + .5 + .5 * nz);
            double near = Double.POSITIVE_INFINITY, poleLight = 0, shoeLight = 0;
            int selectedElectrode = 0;
            for (int i = 0; i < geo.electrodes.size(); i++) {
                Electrode e = geo.electrodes.get(i);
                double t = HologramAssemblyGeometry.clamp(
                    (center.y() - e.foot()
                        .y()) / Math.max(
                            .5,
                            e.pole()
                                .y()
                                - e.foot()
                                    .y()));
                double d = center.distance(
                    e.foot()
                        .mix(e.pole(), t));
                if (d >= near) continue;
                near = d;
                selectedElectrode = i;
                poleLight = Math.exp(-.47 * center.distance(e.pole()));
                shoeLight = Math.exp(-.47 * center.distance(e.foot()));
            }
            if (near > spread && !geo.electrodes.isEmpty()) continue;
            if (geo.electrodes.isEmpty()) near = spread * .70;
            if (s == 5 && Math.max(poleLight, shoeLight) < .07) continue;
            P across = s == 5 ? new P(1, 0, 0) : new P(nz, 0, -nx), rise = s == 5 ? new P(0, 0, 1) : new P(0, 1, 0);
            P corner = center.minus(
                across.plus(rise)
                    .mul(.5))
                .add(nx / 512., s == 5 ? 1 / 512. : 0, nz / 512.);
            panels.add(
                new Panel(
                    corner.plus(across.mul(face.u0 / 256.))
                        .plus(rise.mul(face.t0 / 256.)),
                    across.mul((face.u1 - face.u0) / 256.),
                    rise.mul((face.t1 - face.t0) / 256.),
                    faces.get(face),
                    face,
                    s,
                    13 * (x + f.minX() - f.overallMinX()) + 7 * (z + f.minZ() - f.overallMinZ()),
                    .9 - .53 * (near / spread) * (near / spread),
                    poleLight,
                    shoeLight,
                    selectedElectrode));
        }
        return true;
    }
}
