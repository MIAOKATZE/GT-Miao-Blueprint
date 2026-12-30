// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramAssemblyGeometry.clamp;
import static com.miaokatze.gtmb.client.hologram.HologramAssemblyGeometry.noise;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.client.hologram.HologramAssemblyGeometry.BlockPos;
import com.miaokatze.gtmb.client.hologram.HologramAssemblyGeometry.Electrode;
import com.miaokatze.gtmb.client.hologram.HologramAssemblyGeometry.P;
import com.miaokatze.gtmb.client.hologram.HologramAssemblyGeometry.Path;
import com.miaokatze.gtmb.client.hologram.HologramAssemblyGeometry.Wall;
import com.miaokatze.gtmb.hologram.HologramAssemblyContacts;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Cell;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Contact;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Frame;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Motion;

/** Contact-relative world-space assembly field, shared by all packet pages for one motion and group. */
final class HologramAssemblyField {

    @FunctionalInterface
    interface Occupied {

        boolean at(int worldX, int worldY, int worldZ);

        default boolean terrainAt(int x, int y, int z) {
            return at(x, y, z);
        }

        default boolean supports(int x, int y, int z) {
            return at(x, y, z);
        }
    }

    private static final long DRAW_PREPARE_BUDGET_NANOS = 4_000_000L;
    private final Frame frame;
    private final Occupied scene;
    private final Standby network;
    final HologramAssemblyCasing casing = new HologramAssemblyCasing();
    private final Set<BlockPos> cells = new HashSet<>();
    private HologramAssemblyGeometry geometry;
    private boolean rimLinked;
    private Map<Long, List<Wall>> rimStarts, rimEnds;
    private int rimBuildIndex, rimLinkIndex;
    private long lastPrepareGeometryNanos, lastPrepareLinkRimNanos, lastPrepareCasingSelectNanos;
    private final Map<Integer, List<FlightPiece>> flightBands = new HashMap<>();
    private final List<List<Wall>> rims = new ArrayList<>();
    private final Map<Wall, Wall> next = new HashMap<>(), previous = new HashMap<>();
    private static final HologramAssemblyFieldDraw draw = HologramAssemblyFieldDraw.INSTANCE;
    private final boolean crush;
    private P eye;
    private int wakeFaces, floorFaces, arcFaces;
    int casingFaces, receiverFaces;

    int electrodes() {
        return geometry == null ? 0 : geometry.electrodes.size();
    }

    int wakeFaces() {
        return wakeFaces;
    }

    int floorFaces() {
        return floorFaces;
    }

    int arcFaces() {
        return arcFaces;
    }

    HologramAssemblyField(Frame frame, Occupied scene) {
        this(frame, scene, null);
    }

    HologramAssemblyField(Frame frame, Occupied scene, Standby network) {
        this.frame = frame;
        this.network = network;
        this.scene = scene;
        crush = frame.motion() == Motion.CRUSH;
        for (int i = 0; i < 4; i++) rims.add(new ArrayList<>());
    }

    void add(List<Cell> added) {
        boolean changed = false;
        for (Cell c : added) if (c.blockId() != 0) changed |= cells.add(local(c));
        if (changed) invalidate();
    }

    void remove(List<Cell> removed) {
        boolean changed = false;
        for (Cell c : removed) changed |= cells.remove(local(c));
        if (changed) invalidate();
    }

    private BlockPos local(Cell c) {
        return new BlockPos(c.x() - frame.minX(), c.y() - frame.minY(), c.z() - frame.minZ());
    }

    void invalidate() {
        if (geometry != null) {
            geometry.close();
            geometry = null;
        }
        rimLinked = false;
        rimStarts = null;
        rimEnds = null;
        rimBuildIndex = 0;
        rimLinkIndex = 0;
        casing.resetSelection();
        flightBands.clear();
        next.clear();
        previous.clear();
        for (List<Wall> rim : rims) rim.clear();
    }

    void close() {
        invalidate();
        casing.clear();
        cells.clear();
    }

    boolean ready() {
        return geometry != null && geometry.isComplete() && rimLinked && casing.isSelected(geometry);
    }

    long lastPrepareGeometryNanos() {
        return lastPrepareGeometryNanos;
    }

    long lastPrepareLinkRimNanos() {
        return lastPrepareLinkRimNanos;
    }

    long lastPrepareCasingSelectNanos() {
        return lastPrepareCasingSelectNanos;
    }

    void prepare() {
        prepare(Long.MAX_VALUE);
    }

    boolean prepare(long deadline) {
        lastPrepareGeometryNanos = 0L;
        lastPrepareLinkRimNanos = 0L;
        lastPrepareCasingSelectNanos = 0L;
        if (geometry == null) {
            long t0 = System.nanoTime();
            geometry = new HologramAssemblyGeometry(
                frame,
                cells,
                scene,
                network == null ? null : network.contacts(frame));
            rimLinked = false;
            rimStarts = null;
            rimEnds = null;
            rimBuildIndex = 0;
            rimLinkIndex = 0;
            lastPrepareGeometryNanos += System.nanoTime() - t0;
        }
        if (!geometry.isComplete()) {
            long t0 = System.nanoTime();
            boolean done = geometry.advance(deadline);
            long now = System.nanoTime();
            lastPrepareGeometryNanos += now - t0;
            if (!done) return false;
            if (deadline != Long.MAX_VALUE && now >= deadline) return false;
        }
        if (!rimLinked) {
            long t0 = System.nanoTime();
            boolean done = linkRim(deadline);
            long now = System.nanoTime();
            lastPrepareLinkRimNanos += now - t0;
            if (!done) return false;
            if (deadline != Long.MAX_VALUE && now >= deadline) return false;
        }
        long t0 = System.nanoTime();
        boolean selected = casing.select(frame, geometry, deadline);
        lastPrepareCasingSelectNanos += System.nanoTime() - t0;
        return selected;
    }

    int draw(double ageTicks, double lift, double remaining, double cameraX, double cameraY, double cameraZ) {
        return draw(
            ageTicks,
            lift,
            remaining,
            cameraX,
            cameraY,
            cameraZ,
            System.nanoTime() + DRAW_PREPARE_BUDGET_NANOS);
    }

    int draw(double ageTicks, double lift, double remaining, double cameraX, double cameraY, double cameraZ,
        long deadline) {
        wakeFaces = floorFaces = arcFaces = casingFaces = receiverFaces = 0;
        if (cells.isEmpty() || ageTicks < (crush ? -41 : -28) || ageTicks >= (crush ? 40 : 48)) return 0;
        if (!ready() && !prepare(deadline)) return 0;
        if (!ready()) return 0;
        eye = new P(cameraX - frame.minX(), cameraY - frame.minY(), cameraZ - frame.minZ());
        draw.begin();
        double age = ageTicks / 20, rate = crush ? 3.5 : 1, seconds = age + 1.40 / rate;
        if (seconds > 0 && seconds < 1.40 / rate + .60) {
            double lower = crush ? liftAt(seconds * rate) : Math.max(0, lift);
            double upper = liftAt((seconds - .60) * rate);
            if (upper > lower) {
                wake(lower, upper, seconds);
                wakeFaces = draw.faces();
                flight(lower, upper, seconds, rate);
            }
        }
        if (crush && age > -2.05 && age < .10) exterior(age);
        int beforeSkin = draw.faces();
        casing.draw(frame, geometry, eye, age, crush ? 0 : lift, remaining, crush);
        casingFaces = draw.faces() - beforeSkin;
        if (!crush && age < 0) traction(age, lift);
        if (!crush && age < .68) bodyArcs(age, lift);
        arcFaces = draw.faces() - wakeFaces - casingFaces;
        boolean pressure = crush && age > -.40 && age < .10;
        if (pressure) pressure(age);
        int start = draw.faces();
        groundLight(age);
        receiverFaces = draw.faces() - start;
        floor(ageTicks);
        floorFaces = draw.faces() - start;
        int submitted = draw.finish(eye, rate, pressure);
        if (submitted == 0) wakeFaces = floorFaces = arcFaces = casingFaces = receiverFaces = 0;
        return submitted;
    }

    private static double liftAt(double seconds) {
        double t = Math.max(0, Math.min(1.4, seconds));
        return Math.round(16 * (1.4 - t) * (16 + 44 * (1.4 + t))) / 16.0;
    }

    private void wake(double lower, double upper, double seconds) {
        for (Wall w : geometry.walls) {
            double lo = w.cap() + lower, hi = w.cap() + upper;
            if (w.neighbor() != HologramAssemblyGeometry.AIR) {
                if (w.cap() > w.neighbor()) lo = Math.max(lo, w.neighbor() + upper);
                else hi = Math.min(hi, w.neighbor() + lower);
            }
            if (hi <= lo) continue;
            boolean back = ((w.side() < 2 ? eye.x() : eye.z()) - w.plane()) * ((w.side() & 1) == 0 ? -1 : 1) < 0;
            double alpha = w.seed() >= 2048 ? .10
                : (w.neighbor() == HologramAssemblyGeometry.AIR ? 1 : .54) * (back ? .24 : 1);
            double u = w.side() == 0 || w.side() == 3 ? 0 : 1;
            P a = w.point(u, lo), b = w.point(1 - u, lo);
            draw.face(a, b.minus(a), new P(0, hi - lo, 0), 13, w.seed(), alpha, seconds, w.cap());
        }
    }

    private void exterior(double age) {
        double charge = age + 2.05, fade = clamp((.10 - age) / .10);
        int tick = (int) Math.floor(charge * 20 + .000001);
        for (Path p : geometry.arcs) {
            double delay = p.route * .16 + (p.roof ? .11 : 0) + (p.branch > 0 ? .49 : 0);
            double advance = clamp((charge - delay) / (.81 + p.route * .11)), front = advance * p.length;
            double pulse = (tick * .074 + noise(p.seed, 87)) % 1, echo = 1 - (tick * .053 + noise(p.seed, 51)) % 1;
            List<Stroke> run = new ArrayList<>();
            for (int j = 1; j < p.points.size() && p.station[j - 1] < front; j++) {
                double start = p.station[j - 1], end = p.station[j], u = (start + Math.min(end, front)) * .5 / p.length;
                double ret = Math.exp(-Math.abs(u - echo) * 18),
                    strike = Math.exp(-Math.abs(u - (age + .22) / .29) * 13);
                double packet = Math.max(Math.exp(-Math.abs(u - pulse) * 12), strike),
                    pilot = advance < 1 ? clamp(1 - (advance - u) / .16) : 0;
                double flicker = .5 + .5 * Math.cos(tick * .87 + u * 15 + p.seed),
                    bank = .5 + .5 * Math.sin(u * 19 + noise(p.seed, 17) * 7);
                double heat = clamp(.20 + .23 * bank + .20 * flicker + .68 * packet + .36 * ret + .40 * pilot);
                double alpha = fade * clamp(charge * 4)
                    * (.13 + .22 * bank * flicker + .85 * packet + .38 * ret + .36 * pilot)
                    * (p.branch > 0 ? .72 : 1);
                double taper = (p.branch > 0 ? 1 - .76 * u : 1) * (1 - .57 * pilot);
                double width = Math.max(.040, Math.min(.32, p.reach * .051)) * taper
                    * (p.branch > 0 ? .65 : 1)
                    * (.47 + .22 * bank + .68 * packet + .37 * ret + .25 * pilot);
                P a = p.points.get(j - 1), b = p.points.get(j);
                if (front < end) b = a.mix(b, clamp((front - start) / (end - start)));
                stroke(eye, run, a, b, width, heat, alpha, p.branch > 0 ? .45 : .88, p.seed + 43 * j, age);
            }
            ribbons(run);
        }
    }

    @Desugar
    record Stroke(P a, P b, P side, double width, double halo, double heat, double alpha, double hot, int key,
        double age) {}

    private static void stroke(P eye, List<Stroke> run, P a, P b, double width, double heat, double alpha, double hot,
        int seed, double age) {
        P ray = eye.minus(a.mix(b, .5));
        double depth = ray.length(), visibility = clamp((depth - .62) / 2.1),
            limit = Math.max(.002, depth * (.0077 + .0042 * hot));
        if (alpha * visibility < .026) return;
        double core = width * limit / Math.hypot(width, limit);
        run.add(
            new Stroke(
                a,
                b,
                ray.cross(b.minus(a))
                    .unit(),
                core,
                core * (2.05 + 1.20 * heat + hot),
                heat,
                Math.min(1, alpha) * visibility,
                hot,
                Math.floorMod(seed, 3071),
                age));
    }

    private static void ribbons(List<Stroke> run) {
        for (int i = 0; i < run.size(); i++) {
            Stroke s = run.get(i), left = i == 0 ? null : run.get(i - 1),
                right = i + 1 == run.size() ? null : run.get(i + 1);
            if (left != null && !left.b.equals(s.a)) left = null;
            if (right != null && !right.a.equals(s.b)) right = null;
            if (s.width > .016 && s.heat > .15) draw.strip(
                s.a,
                s.b,
                join(s, left, true),
                join(s, right, true),
                9,
                s.key,
                s.alpha * (.09 + .23 * s.heat + .10 * s.hot),
                s.age,
                s.heat);
            draw.strip(s.a, s.b, join(s, left, false), join(s, right, false), 8, s.key, s.alpha, s.age, s.heat);
        }
    }

    private static P join(Stroke s, Stroke other, boolean halo) {
        double width = halo ? s.halo : s.width;
        if (other == null) return s.side.mul(width * .49);
        P sum = s.side.plus(other.side);
        P side = sum.length() < .15 ? s.side : sum.unit();
        double miter = Math.max(.72, Math.abs(side.dot(s.side)));
        return side.mul(.5 * (width + (halo ? other.halo : other.width)) / miter);
    }

    private static P rimPoint(Wall edge, double distance) {
        double t = edge.side() == 0 || edge.side() == 3 ? distance : 1 - distance;
        return edge.point(t, edge.cap());
    }

    private boolean linkRim(long deadline) {
        if (rimStarts == null) {
            rimStarts = new HashMap<>();
            rimEnds = new HashMap<>();
            rimBuildIndex = 0;
            rimLinkIndex = 0;
        }
        int total = geometry.rim.size();
        while (rimBuildIndex < total) {
            Wall w = geometry.rim.get(rimBuildIndex++);
            rims.get(w.side())
                .add(w);
            rimStarts.computeIfAbsent(rimKey(rimPoint(w, 0)), k -> new ArrayList<>())
                .add(w);
            rimEnds.computeIfAbsent(rimKey(rimPoint(w, 1)), k -> new ArrayList<>())
                .add(w);
            if ((rimBuildIndex & 255) == 0 && deadline != Long.MAX_VALUE && System.nanoTime() >= deadline) return false;
        }
        while (rimLinkIndex < total) {
            Wall w = geometry.rim.get(rimLinkIndex++);
            link(next, w, rimStarts.get(rimKey(rimPoint(w, 1))));
            link(previous, w, rimEnds.get(rimKey(rimPoint(w, 0))));
            if ((rimLinkIndex & 255) == 0 && deadline != Long.MAX_VALUE && System.nanoTime() >= deadline) return false;
        }
        rimStarts = null;
        rimEnds = null;
        rimBuildIndex = 0;
        rimLinkIndex = 0;
        rimLinked = true;
        return true;
    }

    private static long rimKey(P p) {
        return (long) (int) p.x() << 32 | ((int) p.z() & 0xffffffffL);
    }

    private static void link(Map<Wall, Wall> target, Wall edge, List<Wall> options) {
        if (options == null) return;
        Wall best = null;
        for (Wall w : options) if (Math.abs(w.cap() - edge.cap()) <= 1
            && (best == null || Math.abs(best.cap() - edge.cap()) > Math.abs(w.cap() - edge.cap()))) best = w;
        if (best != null) target.put(edge, best);
    }

    @Desugar
    record Knot(P p, double cap, double d, double y, double out) {}

    @Desugar
    record FlightPiece(P a, P b, double lift, double gauge, double delay, double life, double hot, int key, int branch,
        int line) {}

    private void flight(double low, double high, double seconds, double rate) {
        double size = Math.cbrt(Math.max(1, geometry.volume)), spacing = Math.min(8.5, 4.7 + size * .22);
        double scale = Math.min(3.7, .45 + size * .28);
        int first = Math.max(0, (int) Math.floor(low / spacing) - 1);
        int last = Math.min(first + 4, (int) Math.min(Math.ceil(high / spacing) + 1, Math.ceil(108.64 / spacing)));
        List<Stroke> run = new ArrayList<>();
        for (int band = first; band <= last; band++) {
            final int altitude = band;
            List<FlightPiece> pieces = flightBands.computeIfAbsent(
                band,
                b -> flightBand(altitude, spacing, scale, Math.min(4, (int) Math.ceil(size / 3.5))));
            int line = -1;
            for (FlightPiece s : pieces) {
                if (s.line != line) {
                    ribbons(run);
                    run.clear();
                    line = s.line;
                }
                if (s.lift < low || s.lift > high || s.lift > 108.64) continue;
                double fallen = 108.64 - s.lift, speed = 16 * rate;
                double passed = 2 * fallen / (speed + Math.sqrt(speed * speed + 176 * rate * rate * fallen));
                double age = seconds - passed - s.delay;
                if (age < 0 || age >= s.life) continue;
                double flash = Math.max(Math.exp(-age * 17), .60 * Math.exp(-Math.abs(age - .096) * 33));
                double heat = clamp(.38 + .73 * flash),
                    alpha = s.hot * clamp((s.life - age) / .087) * (.58 + .42 * flash);
                stroke(
                    eye,
                    run,
                    s.a,
                    s.b,
                    Math.min(.235, .086 + .040 * scale) * s.gauge * (.70 + .56 * flash),
                    heat,
                    alpha,
                    s.branch == 0 ? heat * .8 : 0,
                    s.key,
                    0);
            }
            ribbons(run);
            run.clear();
        }
    }

    private static double fn(int seed, int key) {
        int n = seed * 0x85ebca6b ^ (key + 1) * 0x9e3779b1;
        n = (n ^ (n >>> 16)) * 0x7feb352d;
        return Integer.toUnsignedLong(n ^ (n >>> 15)) * 0x1.0p-32;
    }

    private static double broken(double t, int bands, int seed) {
        double p = t * bands;
        int i = (int) Math.floor(p);
        return 2 * ((1 - (p - i)) * fn(seed, i) + (p - i) * fn(seed, i + 1)) - 1;
    }

    private Knot knot(Wall edge, double offset, Electrode electrode, boolean shoe, double origin, double d, double y,
        double out) {
        P p;
        int side;
        if (electrode != null) {
            p = shoe ? electrode.foot() : electrode.pole();
            side = electrode.side();
            p = p.add(HologramAssemblyGeometry.DZ[side] * d, 0, -HologramAssemblyGeometry.DX[side] * d);
        } else {
            double along = offset + d;
            for (int i = 0; i < 16; i++) {
                if (along < 0 && previous.containsKey(edge)) {
                    edge = previous.get(edge);
                    along++;
                } else if (along > 1 && next.containsKey(edge)) {
                    edge = next.get(edge);
                    along--;
                } else break;
            }
            p = rimPoint(edge, clamp(along));
            side = edge.side();
        }
        return new Knot(
            new P(
                p.x() + HologramAssemblyGeometry.DX[side] * out,
                origin + y,
                p.z() + HologramAssemblyGeometry.DZ[side] * out),
            p.y(),
            d,
            y,
            out);
    }

    private List<FlightPiece> flightBand(int band, double spacing, double baseScale, int sites) {
        List<FlightPiece> pieces = new ArrayList<>();
        for (int site = 0; site < sites; site++) {
            int seed = geometry.seed + 313 * band + 197 * site, side = ((band + (geometry.seed >>> 1)) & 3) ^ site;
            List<Wall> edges = rims.get(side);
            if (edges.isEmpty()) continue;
            Wall edge = edges.get((int) (fn(seed, 2) * edges.size()));
            double offset = .12 + .76 * fn(seed, 3);
            Electrode electrode = null;
            if (site != sites - 1 || (sites != 4 && band % 3 != 1))
                for (Electrode e : geometry.electrodes) if (e.side() == side && (electrode == null || e.pole()
                    .y()
                    < electrode.pole()
                        .y()))
                    electrode = e;
            boolean shoe = electrode != null && site == 2;
            double cap = electrode == null ? edge.cap() : (shoe ? electrode.foot() : electrode.pole()).y();
            double origin = cap + (band + .16 + .58 * fn(seed, 4)) * spacing,
                scale = baseScale * (.85 + .28 * fn(seed, 5));
            double span = scale * (.71 + .68 * fn(seed, 6)) * (fn(seed, 7) > .5 ? 1 : -1),
                drop = scale * (.93 + .68 * fn(seed, 8));
            if (crush && origin + 2 * drop < geometry.roof) continue;
            double hot = site == 0 ? .99 : .82 + .16 * fn(seed, 9);
            List<Knot> main = new ArrayList<>();
            for (int i = 0; i <= 16; i++) {
                double t = (i + (i > 0 && i < 16 ? (fn(seed, 12 + i) - .5) * .54 : 0)) / 16, e = Math.sin(Math.PI * t);
                double bend = broken(t, 5, seed + 70), rattle = broken(t, 11, seed + 90);
                main.add(
                    knot(
                        edge,
                        offset,
                        electrode,
                        shoe,
                        origin,
                        span * (t - (electrode != null ? 0 : .4) + e * (.25 * bend + .087 * rattle)),
                        drop * (.48 - t + e * (.16 * broken(t, 6, seed + 104) + .065 * rattle)),
                        .037 + scale
                            * ((electrode != null ? 1.31 * t + .21 * e : 0) + e * (.13 + .15 * bend + .055 * rattle))));
            }
            for (int branch = 0; branch < 3; branch++) {
                List<Knot> knots = main;
                if (branch > 0) {
                    int f = branch - 1, n = f == 0 ? 8 : 6;
                    Knot root = main.get(f == 0 ? 5 + (int) (fn(seed, 38) * 3) : 10 + (int) (fn(seed, 40) * 3));
                    knots = new ArrayList<>();
                    knots.add(root);
                    double fork = scale * (.54 + .48 * fn(seed, 46 + f));
                    for (int j = 1; j <= n; j++) {
                        double t = (double) j / n, jog = broken(t, 5, seed + 150 + f);
                        knots.add(
                            knot(
                                edge,
                                offset,
                                electrode,
                                shoe,
                                origin,
                                root.d + span * (f == 0 ? -.54 : .35) * t + fork * jog * .17,
                                root.y + fork * (f == 0 ? -.62 : .45) * t + fork * jog * .2,
                                root.out + fork * (f == 0 ? .48 : -.17) * t));
                    }
                }
                for (int j = 1; j < knots.size(); j++) {
                    Knot a = knots.get(j - 1), b = knots.get(j);
                    double u = (j - .5) / (knots.size() - 1);
                    P start = a.p, end = b.p;
                    if (crush && Math.min(start.y(), end.y()) < geometry.roof) {
                        if (Math.max(start.y(), end.y()) <= geometry.roof) continue;
                        P cut = start.mix(end, (geometry.roof - start.y()) / (end.y() - start.y()));
                        if (start.y() < geometry.roof) start = cut;
                        else end = cut;
                    }
                    double gauge = branch == 0 ? .58 + .42 * Math.pow(Math.sin(Math.PI * u), .68)
                        : (branch == 1 ? .73 : .48) * (1 - .78 * u);
                    pieces.add(
                        new FlightPiece(
                            start,
                            end,
                            .5 * (a.p.y() - a.cap + b.p.y() - b.cap),
                            gauge,
                            .003 + u * .034 + branch * .011,
                            .168 + .041 * fn(seed, 77) + .038 * (1 - u),
                            hot,
                            (int) (fn(seed, j + 100 * branch) * 3000) + 17,
                            branch,
                            site * 3 + branch));
                }
            }
        }
        return pieces;
    }

    private void traction(double age, double lift) {
        double elapsed = age + 1.40;
        if (elapsed <= 0 || lift <= 0) return;
        double strength = smooth(elapsed / .44);
        double radius = Math.max(.85, Math.min(18, Math.cbrt(geometry.volume) * .64));
        for (int i = 0; i < geometry.electrodes.size(); i++) {
            Electrode e = geometry.electrodes.get(i);
            P a = e.foot();
            int key = geometry.seed + i * 197, s = e.side(),
                n = Math.min(56, Math.max(16, (int) Math.ceil(22 + radius * 3 + a.distance(e.pole()) * .55)));
            double reach = Math.min(radius * .67, .76 + a.distance(e.pole()) * .40 + radius * .21)
                * (.79 + .39 * fn(key, 104));
            double fieldDepth = radius * (2.50 + .65 * fn(key, 402)),
                catchLift = Math.min(29, Math.max(10, fieldDepth));
            double delay = fn(key, 401) * .23, sec = Math.max(0, elapsed - delay * .39), grow = clamp(sec / .60);
            double approach = clamp(1 - (lift - catchLift) / (42 + fieldDepth * .57));
            double extent = grow * (2 - grow) * (.17 + .13 * clamp(sec / .97) + .70 * smooth(approach));
            if (extent < .0001) continue;
            P upper = e.pole()
                .add(0, Math.min(catchLift, lift), 0);
            double seating = clamp((catchLift - lift) / catchLift),
                tension = smooth((age + .51) / .24) * clamp(seating * 2.85);
            double stroke = Math.min(clamp((age + .30) / .30), clamp(seating * 1.65)), slack = 1 - tension;
            double bow = Math.min(reach, a.distance(upper) * .38) * (.074 + .926 * slack * slack);
            double caliber = Math.min(1, Math.max(.42, reach * .41)),
                front = 1 - clamp((stroke - .033 * delay) / (1 - .033 * delay));
            int nx = HologramAssemblyGeometry.DX[s], nz = HologramAssemblyGeometry.DZ[s];
            double radial = (e.pole()
                .x() - a.x()) * nx
                + (e.pole()
                    .z() - a.z()) * nz;
            double lip = Math.min(radius * .55, .18 + radius * .075 + Math.max(0, radial) * .21),
                hand = fn(key, 121) < .5 ? -1 : 1;
            List<Stroke> run = new ArrayList<>();
            P prev = a, fork = null;
            double prior = 0, forkAt = 0;
            for (int j = 1; j <= n; j++) {
                double u = Math.min(extent, (j + (j < n ? (fn(key, 130 + j) - .5) * .54 : 0)) / n);
                if (u <= prior) break;
                double env = Math.sin(Math.PI * u), nick = env * (2 * fn(key, 380 + j) - 1);
                double out = bow * env
                    * (.89 + .33 * broken(u, 5, key + 207)
                        + .24 * broken(u, 12, key + 218)
                        + .085 * (fn(key, 280 + j) - .5))
                    + lip * Math.max(0, 1 - Math.abs(u - .86) / .14)
                    + nick * .051 * caliber;
                double side = bow * env * (.48 * hand + .69 * broken(u, 6, key + 247) + .23 * broken(u, 14, key + 260))
                    + nick * (.14 + .072 * slack) * caliber;
                P p = u == 1 ? upper
                    : a.mix(upper, u)
                        .add(
                            nx * out + nz * side,
                            -env * Math.min(.16 * a.distance(upper), reach * .70) * slack,
                            nz * out - nx * side);
                double middle = (prior + u) * .5, pilot = clamp(1 - Math.abs(extent - middle) / .12) * slack;
                double bite = extent >= 1 ? (1 - .6 * stroke) * Math.max(0, 1 - Math.abs(.98 - middle) / .14) : 0,
                    gap = middle - front;
                double packet = stroke > 0 ? Math.exp(-Math.abs(gap) / (gap < 0 ? .053 : .117)) : 0;
                double flick = .5 + .5 * Math.cos(Math.floor(elapsed * 20) * .86 + middle * 9.7 + key * .19);
                double body = .39 + .31 * flick + .14,
                    heat = clamp(body * .78 + .60 * pilot + .74 * bite + 1.7 * packet + .14 * tension);
                double alpha = strength * (.86 + .14 * seating)
                    * clamp(body + .42 * pilot + .71 * bite + 1.68 * packet);
                double width = caliber * .128
                    * (1 + .26 * tension + 1.9 * packet + .78 * bite)
                    * (.79 + .27 * fn(key, 459 + j));
                stroke(eye, run, prev, p, width, heat, alpha, .60 + .40 * packet, key + j * 41 + 271, age);
                prev = p;
                prior = u;
                if (fork == null && u >= .16 + delay) {
                    fork = p;
                    forkAt = u;
                }
            }
            ribbons(run);
            P shell = e.pole()
                .add(0, lift, 0);
            double capture = smooth((catchLift + 40 - lift) / 40);
            if (capture > 0 && shell.distance(prev) > .07) {
                run.clear();
                P origin = shell, tip = prev;
                double reachDown = .14 + .86 * capture;
                for (int j = 1; j <= 12; j++) {
                    double u = j / 12. * reachDown;
                    double bend = Math.sin(Math.PI * u) * Math.min(2, shell.distance(tip) * .15);
                    P knot = shell.mix(tip, u)
                        .add(
                            nx * bend * (.6 + .5 * broken(u, 7, key + 37)) + nz * bend * .58 * broken(u, 9, key + 17),
                            0,
                            nz * bend * (.6 + .5 * broken(u, 7, key + 37)) - nx * bend * .58 * broken(u, 9, key + 17));
                    stroke(
                        eye,
                        run,
                        origin,
                        knot,
                        .11 + .07 * capture,
                        .62 + .37 * capture,
                        (.35 + .58 * capture) * (1 - .35 * u),
                        .83,
                        key + j * 29,
                        age);
                    origin = knot;
                }
                ribbons(run);
            }
            if (fork != null && extent > forkAt + .025 && stroke < .83) {
                run.clear();
                prev = fork;
                double limit = clamp((extent - forkAt) * 3.8);
                for (int j = 1; j <= 5; j++) {
                    double u = Math.min(j / 5., limit), along = reach * (.45 * u + .08 * Math.sin(u * 13)),
                        side = hand * reach * (.35 * u + .11 * Math.sin(u * 8));
                    P tip = fork.add(nx * along + nz * side, reach * .85 * u, nz * along - nx * side);
                    stroke(
                        eye,
                        run,
                        prev,
                        tip,
                        caliber * .065 * (1 - .7 * u),
                        .7,
                        strength * (.55 - .38 * stroke),
                        .38,
                        key + j * 13,
                        age);
                    prev = tip;
                    if (u == limit) break;
                }
                ribbons(run);
            }
        }
    }

    private static double smooth(double value) {
        double t = clamp(value);
        return t * t * (3 - 2 * t);
    }

    static double current(double age, boolean crush, int index) {
        double buildup = smooth((age + (crush ? 2.05 : 1.4)) / .45);
        double tick = age * 20 - index * .47, pilot = .5 + .5 * Math.cos(tick * .81 + index * 1.9);
        double strike = Math.exp(-Math.abs(tick) * .39), echo = Math.exp(-Math.abs(tick - 10) * .47);
        double sustain = age < 0 ? .25 + .32 * pilot * pilot : .20 * Math.exp(-age * 3);
        return clamp(buildup * (sustain + .94 * strike + .78 * echo));
    }

    private void groundLight(double age) {
        for (var r : geometry.receivers) {
            double light = current(age, crush, r.electrode());
            if (light > .035) draw.ground(r.corner(), r.shoe(), r.radius(), light, geometry.seed + r.electrode());
        }
    }

    private void bodyArcs(double age, double lift) {
        for (Path p : geometry.arcs) {
            if (!p.roof) continue;
            double power = current(age, false, p.route);
            List<Stroke> run = new ArrayList<>();
            for (int j = 1; j < p.points.size(); j++) {
                double u = p.station[j] / p.length;
                double wave = .5 + .5 * Math.cos(u * 14 - age * 19 + p.seed);
                double heat = power * (.26 + .74 * wave * wave);
                stroke(
                    eye,
                    run,
                    p.points.get(j - 1)
                        .add(0, lift, 0),
                    p.points.get(j)
                        .add(0, lift, 0),
                    (.075 + .14 * heat) * Math.min(1.45, .6 + p.reach * .18),
                    heat,
                    .34 * power + .72 * heat,
                    .82,
                    p.seed + j * 31,
                    age);
            }
            ribbons(run);
        }
    }

    private void floor(double ticks) {
        if (!crush && ticks < 5) floorCircuit(ticks + 24, false, 1 - smooth(ticks / 5));
        if (ticks >= 0) floorCircuit(ticks, true, 1);
        double t = crush ? ticks * 1.2 : ticks;
        if (t < 0 || t >= 48) return;
        if (!crush && t < 25) {
            double mass = Math.min(1.62, .83 + .053 * Math.cbrt(geometry.volume));
            for (int i = 0; i < Math.min(4, geometry.electrodes.size()); i++) {
                double tick = Math.floor(t) - (i == 0 ? 0 : 1 + i % 2);
                Electrode electrode = geometry.electrodes.get(i);
                if (tick >= 0 && geometry.grounded.contains(electrode.foot())) shoeImpact(electrode, tick, mass, i);
            }
        }
        for (Path p : geometry.runoff)
            plateChannel(p, t, p.length / p.transit, p.gauge, crush ? 1 - smooth((ticks - 34) / 5) : 1);
        if (t < 27 && !geometry.feet.isEmpty() && geometry.grounded.contains(geometry.feet.get(0))) {
            P p = geometry.feet.get(0);
            double power = (.48 + .44 * Math.exp(-t * .42) + .50 * Math.exp(-Math.abs(t - 10.4) * .60))
                * clamp((27 - t) / 12);
            double size = Math.min(1.14, Math.cbrt(geometry.volume / 1230.));
            int key = Math.floorMod(geometry.seed, 3071);
            draw.face(
                p.add(-.88 * size, 0, -.88 * size),
                new P(1.76 * size, 0, 0),
                new P(0, 0, 1.76 * size),
                1.28,
                key,
                power,
                t,
                0);
            draw.face(
                p.add(-.40 * size, 0, .008),
                new P(.8 * size, 0, 0),
                new P(0, .3 * size, 0),
                1.40,
                key,
                power,
                t,
                0);
            draw.face(
                p.add(.008, 0, -.40 * size),
                new P(0, 0, .8 * size),
                new P(0, .3 * size, 0),
                1.40,
                key,
                .73 * power,
                t,
                0);
        }
    }

    private void shoeImpact(Electrode electrode, double t, double mass, int index) {
        P shoe = electrode.foot();
        int side = electrode.shoeSide(), seed = geometry.seed + 97 * index, key = Math.floorMod(seed, 3071);
        P normal = new P(HologramAssemblyGeometry.DX[side], 0, HologramAssemblyGeometry.DZ[side]);
        P tangent = new P(normal.z(), 0, -normal.x());
        double load = index == 0 ? 1 : .67 + .14 * noise(seed, 152), width = .94 + .30 * mass;
        draw.face(
            shoe.plus(tangent.mul(-width / 2))
                .minus(normal.mul(.04)),
            tangent.mul(width),
            normal.mul(.38),
            5,
            key,
            load * .91 * clamp((22 - t) / 11),
            t,
            0);
        double surge = 1 - Math.exp(-t * .28), travel = (.18 + 3.48 * surge) * mass;
        double span = 1.03 + (.65 + 3 * surge) * mass, skew = (noise(seed, 208) - .5) * .78;
        if (t < 12) {
            double height = (.37 + .18 * mass) * (1 - .039 * t), depth = (.38 + .74 * surge) * mass;
            double curve = (.10 + .58 * surge) * mass;
            for (int j = 0; j < 3; j++) {
                double u = j * 2. / 3 - 1, v = (j + 1) * 2. / 3 - 1;
                P a = shoe.plus(tangent.mul(travel * skew + u * span / 2))
                    .plus(normal.mul(travel - curve * (u * u + .23 * u)));
                P b = shoe.plus(tangent.mul(travel * skew + v * span / 2))
                    .plus(normal.mul(travel - curve * (v * v + .23 * v)));
                draw.face(
                    a,
                    b.minus(a),
                    normal.mul(-depth)
                        .add(0, height, 0),
                    3,
                    key,
                    load * .96 * clamp((12 - t) / 5.5),
                    t / 12,
                    j + 1);
            }
        }
        if (t >= 2 && t < 23) {
            double settle = clamp((t - 1) / 3) * clamp((23 - t) / 12), w = (1.18 + .097 * t) * mass;
            double d = (.34 + .093 * t) * mass;
            draw.face(
                shoe.plus(tangent.mul(d * skew - w / 2))
                    .plus(normal.mul(d)),
                tangent.mul(w),
                normal.mul(-.65)
                    .add(0, .25 - .005 * t, 0),
                3,
                key + 79,
                load * settle * .54,
                t / 23,
                0);
        }
        for (int i = 0; i < (index == 0 ? 3 : 2); i++) {
            double age = t - 3 - (int) (noise(seed, i + 311) * 3), vy = .175 + .14 * noise(seed, i + 344),
                stop = vy / .030;
            if (age < 0 || age > stop + 4) continue;
            double air = Math.min(age, stop), roll = Math.max(0, age - stop);
            double dist = (.22 + (.24 + .16 * noise(seed, i + 370)) * air + .12 * roll) * mass;
            double cross = (noise(seed, i + 318) - .5) * (.84 + .90 * dist);
            P center = shoe.plus(normal.mul(dist))
                .plus(tangent.mul(cross))
                .add(0, air * (vy - .030 * air) + Math.max(0, roll * (.08 - .039 * roll)), 0);
            double angle = noise(seed, i + 395) * Math.PI + (.15 + .12 * noise(seed, i + 400)) * air;
            double c = Math.cos(angle), s = Math.sin(angle);
            double w = (2 + (int) (noise(seed, i + 394) * 3.5)) / 16.,
                h = (1 + (int) (noise(seed, i + 397) * 2.5)) / 16.;
            double d = (2 + (int) (noise(seed, i + 399) * 2.5)) / 16.;
            P a = new P(w * c, 0, w * s), b = new P(-d * s, 0, d * c), rise = new P(0, h, 0);
            P corner = center.minus(
                a.plus(b)
                    .mul(.5)),
                ray = eye.minus(center);
            double alpha = load * clamp((stop + 4 - age) / 3), light = .62 + .34 * noise(seed, i + 463);
            draw.face(ray.y() > h / 2 ? corner.plus(rise) : corner, a, b, 4, key + i, alpha, 0, light);
            draw.face(ray.dot(a) > 0 ? corner.plus(a) : corner, b, rise, 4, key + i, alpha, 0, light * .62);
            draw.face(ray.dot(b) > 0 ? corner.plus(b) : corner, a, rise, 4, key + i, alpha, 0, light * .46);
        }
    }

    private void floorCircuit(double age, boolean returning, double strength) {
        if (age <= 0 || age >= 40) return;
        double mainSpeed = 1;
        for (Path p : geometry.floor) {
            boolean main = p.branch == 0;
            if (main) mainSpeed = p.length / 24;
            // A short tributary remains attached to its original knot in both directions.
            double delay = returning && !main ? 24 - p.delay : p.delay;
            plateChannel(
                p,
                age,
                mainSpeed * (main ? 1 : .55),
                main ? 1.20 : .58,
                strength * clamp((40 - age) / 11),
                returning && main,
                delay);
        }
    }

    private void plateChannel(Path p, double age, double speed, double gauge, double power) {
        plateChannel(p, age, speed, gauge, power, false, p.delay);
    }

    private void plateChannel(Path p, double age, double speed, double gauge, double power, boolean reverse,
        double delay) {
        double head = (age - delay) * speed;
        if (head <= 0 || speed <= 0) return;
        double strength = power * clamp((47.7 - age) / 6.4);
        P tip = null;
        double lag = 0;
        for (int j = 1; j < p.points.size(); j++) {
            int start = reverse ? p.points.size() - j : j - 1, end = reverse ? start - 1 : j;
            double from = reverse ? p.length - p.station[start] : p.station[start],
                to = reverse ? p.length - p.station[end] : p.station[end];
            if (from >= head || to <= from) break;
            double u = clamp((head - from) / (to - from)), since = (head - .5 * (from + Math.min(to, head))) / speed;
            double charge = Math.exp(-.42 * since), fleck = noise(p.seed, (int) Math.floor(.95 * to) + 121);
            double pulse = .5 + .5 * Math.cos(to * 1.9 - age * .34);
            double tail = (.54 + .21 * fleck + .13 * pulse) * (.75 + .25 * gauge)
                * Math.exp(-.006 * since)
                * clamp((47.8 - 2.8 * (1 - fleck) - age) / 4.8);
            double alpha = strength * clamp(.94 * charge + tail), w = (.43 + .16 * charge) * gauge * Math.sqrt(p.reach);
            P a = p.points.get(start)
                .add(0, .016, 0),
                b = a.mix(
                    p.points.get(end)
                        .add(0, .016, 0),
                    u);
            double nose = Math.max(.07, clamp((head - (from + u * (to - from))) / .24)),
                neck = Math.max(.07, clamp((head - from) / .24));
            P left = p.plateSides[start].mul(w * neck), right = p.plateSides[start].mix(p.plateSides[end], u)
                .mul(w * nose);
            int key = Math.floorMod(p.seed, 3071);
            draw.strip(a, b, left, right, 12, key, alpha, since, charge);
            double h = (.046 + .013 * charge) * gauge;
            draw.quad(a, b, b.add(0, h * nose, 0), a.add(0, h * neck, 0), 1.0625, key, alpha * .94, since, charge);
            tip = b;
            lag = Math.max(0, (head - to) / speed);
        }
        if (tip != null && lag < 3.5) {
            double r = .55 + .44 * gauge;
            draw.face(
                tip.add(-r, -.023, -r),
                new P(2 * r, 0, 0),
                new P(0, 0, 2 * r),
                1.17,
                Math.floorMod(p.seed, 3071),
                strength * .94 * Math.exp(-lag),
                0,
                1);
        }
    }

    private void pressure(double age) {
        double w = (frame.maxX() - frame.minX() + 1) * 1.12, d = (frame.maxZ() - frame.minZ() + 1) * 1.12,
            h = frame.maxY() - frame.minY() + 1;
        double approach = clamp((age + .40) / .35), collapse = clamp((age + .05) / .12);
        double y = h + h * (.48 * (1 - approach * approach) - .98 * collapse);
        double x = (frame.maxX() - frame.minX() + 1 - w) / 2, z = (frame.maxZ() - frame.minZ() + 1 - d) / 2;
        double strength = clamp((age + .40) / .16) * clamp((.10 - age) / .05);
        int key = Math.floorMod(geometry.seed, 3071);
        draw.face(new P(x, y, z), new P(w, 0, 0), new P(0, 0, d), 15, key, strength, age, collapse);
        double collar = clamp((age + .24) / .12) * clamp((.045 - age) / .08), band = Math.min(5, h * .22);
        for (int j = 0; j < 12 && collar > 0; j++) {
            double a = j * Math.PI / 6, b = (j + 1) * Math.PI / 6, m = (a + b) / 2, cx = x + w / 2, cz = z + d / 2;
            double facing = Math.cos(m) * (eye.x() - cx) / w + Math.sin(m) * (eye.z() - cz) / d;
            if (facing <= 0) continue;
            P start = new P(cx + .48 * w * Math.cos(a), y - .86 * band, cz + .48 * d * Math.sin(a));
            draw.face(
                start,
                new P(.48 * w * (Math.cos(b) - Math.cos(a)), 0, .48 * d * (Math.sin(b) - Math.sin(a))),
                new P(0, band, 0),
                16,
                key,
                collar * strength * Math.min(1, facing * 1.4),
                age,
                collapse);
        }
    }

    /** One low-voltage circuit per job. Pending mask positions already describe the later landing sectors. */
    static final class Standby {

        @Desugar
        private record Port(P face, P foot, P node, int side) {}

        @Desugar
        private record Link(Port a, Port b, List<P> points, boolean feed, int seed) {}

        private final Occupied occupied;
        private final Supplier<? extends Iterable<Cell>> members;
        private List<Link> links;
        private List<Contact> fixed;

        void bind(List<Contact> stations) {
            if (!stations.isEmpty() && !stations.equals(fixed)) {
                fixed = stations;
                invalidate();
            }
        }

        private final List<Electrode> contacts = new ArrayList<>();

        List<Electrode> contacts(Frame f) {
            if (links == null) prepare(f);
            P offset = new P(f.overallMinX() - f.minX(), f.overallMinY() - f.minY(), f.overallMinZ() - f.minZ());
            List<Electrode> local = new ArrayList<>(contacts.size());
            for (Electrode e : contacts) local.add(
                new Electrode(
                    e.pole()
                        .plus(offset),
                    e.foot()
                        .plus(offset),
                    e.side(),
                    e.shoeSide()));
            return local;
        }

        Standby(Occupied occupied, Supplier<? extends Iterable<Cell>> members) {
            this.occupied = occupied;
            this.members = members;
        }

        void invalidate() {
            links = null;
        }

        int draw(Frame firstDrop, Iterable<Frame> drops, double now, double x, double y, double z) {
            long first = firstDrop.startTick(), last = firstDrop.contactTick();
            boolean finalGroup = firstDrop.group() == firstDrop.groups() - 1;
            for (Frame f : drops) if (f.motion() == Motion.DROP) {
                first = Math.min(first, f.startTick());
                last = Math.max(last, f.contactTick());
                finalGroup |= f.group() == f.groups() - 1;
            }
            double fade = finalGroup ? 1 - clamp((now - last) / 12) : 1;
            if (now < first || fade <= 0) return 0;
            if (links == null) prepare(firstDrop);
            if (links.isEmpty()) return 0;
            P eye = new P(x - firstDrop.overallMinX(), y - firstDrop.overallMinY(), z - firstDrop.overallMinZ());
            draw.begin();
            double seconds = now / 20;
            for (Link link : links) {
                double active = 0;
                for (Frame f : drops) if (f.motion() == Motion.DROP && now >= f.startTick()
                    && now < f.contactTick()
                    && (owns(firstDrop, f, link.a.face) || owns(firstDrop, f, link.b.face)))
                    active = Math.max(active, clamp((now - f.startTick()) / 6));
                List<Stroke> run = new ArrayList<>();
                for (int j = 1; j < link.points.size(); j++) {
                    double u = (j - .5) / (link.points.size() - 1.0);
                    double pulse = .5 + .5
                        * Math.cos(2 * Math.PI * (seconds * (link.feed ? 1.42 : .98) - u * .89 + fn(link.seed, 7)));
                    double flash = Math.pow(pulse, 6);
                    double alpha = fade * ((link.feed ? .12 : .23) + .20 * flash
                        + active * (link.feed ? .43 : .18) * (.38 + .62 * flash));
                    stroke(
                        eye,
                        run,
                        link.points.get(j - 1),
                        link.points.get(j),
                        (link.feed ? .092 : .12) * (.91 + .39 * flash + .38 * active),
                        .36 + .36 * flash + .22 * active,
                        alpha,
                        .34 * flash,
                        link.seed + j * 19,
                        0);
                }
                ribbons(run);
            }
            return draw.finish(eye, 1, false);
        }

        private static boolean owns(Frame base, Frame f, P face) {
            double x = base.overallMinX() + face.x(), y = base.overallMinY() + face.y(),
                z = base.overallMinZ() + face.z();
            return x >= f.minX() && x <= f.maxX() + 1
                && y >= f.minY()
                && y <= f.maxY() + 1
                && z >= f.minZ()
                && z <= f.maxZ() + 1;
        }

        private void prepare(Frame f) {
            links = new ArrayList<>();
            contacts.clear();
            List<Contact> sites = fixed != null ? fixed : HologramAssemblyContacts.select(members.get(), f.overall());
            List<Port> feet = new ArrayList<>(), rim = new ArrayList<>();
            for (Contact c : sites) {
                Port roof = port(f, c.x(), c.y(), c.z(), c.side());
                Port foot = port(f, c.footX(), f.overallMinY(), c.footZ(), c.shoeSide());
                if (!feet.contains(foot)) feet.add(foot);
                if (!rim.contains(roof)) rim.add(roof);
                contacts.add(new Electrode(roof.face, foot.foot, c.side(), c.shoeSide()));
                connect(f, foot, roof, foot.node, roof.node, false);
            }
            for (int i = 0; i < feet.size(); i++) {
                Port a = feet.get(i), b = feet.get((i + 1) % feet.size());
                connect(f, a, a, a.foot, a.node, true);
                if (i > 0 || feet.size() > 2) connect(f, a, b, a.node, b.node, false);
            }
            for (int i = 0; i < rim.size(); i++) if (i > 0 || rim.size() > 2) {
                Port a = rim.get(i), b = rim.get((i + 1) % rim.size());
                connect(f, a, b, a.node, b.node, false);
            }
        }

        private static Port port(Frame f, int x, int y, int z, int side) {
            int nx = HologramAssemblyGeometry.DX[side], nz = HologramAssemblyGeometry.DZ[side];
            double cx = x - f.overallMinX() + .5, cz = z - f.overallMinZ() + .5;
            return new Port(
                new P(cx + nx * .501, y - f.overallMinY() + .78, cz + nz * .501),
                new P(cx + nx * .62, .022, cz + nz * .62),
                new P(cx + nx * 1.13, .82, cz + nz * 1.13),
                side);
        }

        private boolean open(Frame f, P a, P b) {
            // Contacts are at most a few blocks apart here. Test every crossed native voxel, including short corner
            // cuts.
            return HologramAssemblyGeometry
                .clear(a, b, (x, y, z) -> occupied.at(f.overallMinX() + x, f.overallMinY() + y, f.overallMinZ() + z));
        }

        private void connect(Frame f, Port a, Port b, P from, P to, boolean feed) {
            double span = from.distance(to);
            if (span < .012 || span > 48 || !open(f, from, to)) return;
            int key = (feed ? 2344 : 137) + links.size() * (feed ? 31 : 91);
            int count = Math.min(22, Math.max(4, (int) Math.ceil(span * 2.2)));
            P d = to.minus(from), side = new P(-d.z(), 0, d.x()).unit();
            List<P> points = new ArrayList<>();
            points.add(from);
            for (int j = 1; j < count; j++) {
                double u = (j + (fn(key, j + 5) - .5) * .55) / count,
                    amp = Math.sin(Math.PI * u) * Math.min(1, span * .27);
                double lateral = amp * (.46 * Math.sin(u * 9 + key) + .54 * (fn(key, j + 78) - .5));
                P p = from.mix(to, u)
                    .plus(side.mul(lateral))
                    .add(0, amp * (.07 + .16 * fn(key, j + 34)), 0);
                if (open(f, points.get(points.size() - 1), p) && open(f, p, to)) points.add(p);
            }
            points.add(to);
            links.add(new Link(a, b, points, feed, key));
        }
    }
}
