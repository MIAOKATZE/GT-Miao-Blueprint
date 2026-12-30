// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Frame;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Motion;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;

/** Sparse integer-cuboid counterpart of the workbench exterior, wake and floor-route profiles. */
final class HologramAssemblyGeometry {

    static final int[] DX = { -1, 1, 0, 0, 0, 0 }, DZ = { 0, 0, -1, 1, 0, 0 }, DY = { 0, 0, 0, 0, -1, 1 };
    static final double EPS = .0001;

    @Desugar
    record BlockPos(int x, int y, int z) {

        BlockPos next(int side) {
            return new BlockPos(x + DX[side], y + DY[side], z + DZ[side]);
        }
    }

    @Desugar
    record P(double x, double y, double z) {

        P add(double dx, double dy, double dz) {
            return new P(x + dx, y + dy, z + dz);
        }

        P plus(P o) {
            return add(o.x, o.y, o.z);
        }

        P minus(P o) {
            return add(-o.x, -o.y, -o.z);
        }

        P mul(double k) {
            return new P(x * k, y * k, z * k);
        }

        P mix(P b, double t) {
            return add((b.x - x) * t, (b.y - y) * t, (b.z - z) * t);
        }

        P cross(P b) {
            return new P(y * b.z - z * b.y, z * b.x - x * b.z, x * b.y - y * b.x);
        }

        double dot(P b) {
            return x * b.x + y * b.y + z * b.z;
        }

        double length() {
            return Math.sqrt(dot(this));
        }

        P unit() {
            double n = length();
            return n < 1e-9 ? new P(1, 0, 0) : mul(1 / n);
        }

        double distance(P p) {
            return minus(p).length();
        }
    }

    @Desugar
    record Wall(int side, double plane, double lo, double hi, int cap, int neighbor, int seed) {

        P point(double t, double y) {
            return side < 2 ? new P(plane, y, lo + (hi - lo) * t) : new P(lo + (hi - lo) * t, y, plane);
        }
    }

    static final int AIR = Integer.MIN_VALUE;

    static final class Path {

        final List<P> points;
        final double[] station;
        final double length, reach;
        final int seed, route, branch;
        final boolean roof;
        double delay, transit, gauge;
        P[] plateSides;

        Path(List<P> points, double reach, int seed, int route, int branch, boolean roof) {
            this.points = points;
            this.reach = reach;
            this.seed = seed;
            this.route = route;
            this.branch = branch;
            this.roof = roof;
            station = new double[points.size()];
            for (int i = 1; i < station.length; i++) station[i] = station[i - 1] + points.get(i)
                .distance(points.get(i - 1));
            length = station[station.length - 1];
        }
    }

    private static final Comparator<BlockPos> ORDER = Comparator.comparingInt(BlockPos::x)
        .thenComparingInt(BlockPos::z)
        .thenComparingInt(BlockPos::y);
    final List<Wall> walls = new ArrayList<>(), rim = new ArrayList<>();
    final List<Path> arcs = new ArrayList<>(), floor = new ArrayList<>();
    final List<Path> runoff = new ArrayList<>();

    @Desugar
    record Receiver(P corner, P shoe, int electrode, double radius) {}

    final List<Receiver> receivers = new ArrayList<>();
    final Set<P> grounded = new HashSet<>();
    private final Long2ByteOpenHashMap floorTiles = new Long2ByteOpenHashMap();
    final List<P> feet = new ArrayList<>();

    @Desugar
    record Electrode(P pole, P foot, int side, int shoeSide) {

        Electrode(P pole, P foot, int side) {
            this(pole, foot, side, side);
        }
    }

    private enum Stage {
        SORT_AND_SKY,
        WAKE_AND_COMPONENTS,
        REGIONS,
        RUNOFF_AND_RECEIVERS,
        DONE,
        CANCELLED
    }

    private static final class RegionBuildState {

        final List<BlockPos> region;
        final int index, available;
        final List<BlockPos> roofs = new ArrayList<>();
        final List<P> chosen = new ArrayList<>();
        final Set<Integer> sides = new HashSet<>();
        final List<Electrode> contacts = new ArrayList<>();
        int scanIndex;
        int x0 = Integer.MAX_VALUE, z0 = Integer.MAX_VALUE, y0 = Integer.MAX_VALUE;
        int x1 = Integer.MIN_VALUE, y1 = Integer.MIN_VALUE, z1 = Integer.MIN_VALUE;
        boolean initialized;
        int budget;
        double reach;
        int electrodeStep;
        int phase;
        int roofCursor;
        int footCursor;
        BlockPos tile;
        int side;
        double rank;
        Electrode contact;
        P pole, top, foot;
        double bestFoot;

        RegionBuildState(List<BlockPos> region, int index, int available) {
            this.region = region;
            this.index = index;
            this.available = available;
        }
    }

    final List<Electrode> electrodes = new ArrayList<>();
    final int seed, roof, volume;
    private Frame frame;
    private HologramAssemblyField.Occupied scene;
    private Set<BlockPos> solids;
    private final Map<Long, Integer> caps = new HashMap<>();
    private Stage stage = Stage.SORT_AND_SKY;
    private List<Electrode> shared;
    private List<BlockPos> ordered;
    private int sortCapsIndex, skyIndex;
    private Set<Long> sky;
    private List<Wall> wakeInteriors;
    private int wakeIndex;
    private boolean wakeBuilt;
    private Set<BlockPos> componentLeft;
    private ArrayDeque<BlockPos> componentQueue;
    private List<BlockPos> currentComponent;
    private int componentScanIndex;
    private List<List<BlockPos>> components;
    private int componentIndex;
    private int builtElectrodes;
    private int electrodeLimit;
    private RegionBuildState regionState;
    private int runoffStep;
    private Set<P> litShoes;
    private int receiverElectrodeIndex;
    private int floorPlateIndex, runoffPlateIndex;

    HologramAssemblyGeometry(Frame frame, Set<BlockPos> cells, HologramAssemblyField.Occupied scene) {
        this(frame, cells, scene, null);
        advance(Long.MAX_VALUE);
    }

    HologramAssemblyGeometry(Frame frame, Set<BlockPos> cells, HologramAssemblyField.Occupied scene,
        List<Electrode> shared) {
        this.frame = frame;
        this.scene = scene;
        solids = cells;
        this.shared = shared;
        seed = frame.job()
            .hashCode() + 317
            + frame.group() * 197;
        roof = frame.overallMaxY() + 1 - frame.minY();
        volume = cells.size();
    }

    private static boolean expired(long deadline) {
        return deadline != Long.MAX_VALUE && System.nanoTime() >= deadline;
    }

    boolean isComplete() {
        return stage == Stage.DONE;
    }

    boolean advance(long deadline) {
        if (stage == Stage.DONE) return true;
        if (stage == Stage.CANCELLED) return false;
        while (stage != Stage.DONE) {
            switch (stage) {
                case SORT_AND_SKY:
                    if (!stepSortAndSky(deadline)) return false;
                    stage = Stage.WAKE_AND_COMPONENTS;
                    break;
                case WAKE_AND_COMPONENTS:
                    if (!stepWakeAndComponents(deadline)) return false;
                    stage = Stage.REGIONS;
                    break;
                case REGIONS:
                    if (regionState == null && componentIndex < components.size() && builtElectrodes < electrodeLimit) {
                        regionState = new RegionBuildState(
                            components.get(componentIndex++),
                            builtElectrodes,
                            electrodeLimit - builtElectrodes);
                    }
                    if (regionState != null) {
                        if (!buildRegion(regionState, sky, shared, deadline)) return false;
                        builtElectrodes += regionState.chosen.size();
                        regionState = null;
                    }
                    if (regionState == null
                        && (componentIndex >= components.size() || builtElectrodes >= electrodeLimit)) {
                        components = null;
                        sky = null;
                        shared = null;
                        stage = Stage.RUNOFF_AND_RECEIVERS;
                    }
                    break;
                case RUNOFF_AND_RECEIVERS:
                    if (!stepRunoffAndReceivers(deadline)) return false;
                    stage = Stage.DONE;
                    return true;
                default:
                    return false;
            }
            if (expired(deadline)) return false;
        }
        return true;
    }

    void cancel() {
        stage = Stage.CANCELLED;
        shared = null;
        ordered = null;
        sky = null;
        wakeInteriors = null;
        componentLeft = null;
        componentQueue = null;
        currentComponent = null;
        components = null;
        regionState = null;
        litShoes = null;
        frame = null;
        scene = null;
        solids = null;
        walls.clear();
        rim.clear();
        arcs.clear();
        floor.clear();
        runoff.clear();
        receivers.clear();
        grounded.clear();
        floorTiles.clear();
        feet.clear();
        electrodes.clear();
        caps.clear();
    }

    void close() {
        cancel();
    }

    private boolean stepSortAndSky(long deadline) {
        if (ordered == null) {
            ordered = new ArrayList<>(solids);
            ordered.sort(ORDER);
            sortCapsIndex = 0;
            skyIndex = 0;
            sky = new HashSet<>();
            if (expired(deadline)) return false;
        }
        int total = ordered.size();
        while (sortCapsIndex < total) {
            BlockPos p = ordered.get(sortCapsIndex++);
            caps.merge(column(p.x, p.z), p.y + 1, Math::max);
            if ((sortCapsIndex & 511) == 0 && expired(deadline)) return false;
        }
        while (skyIndex < total) {
            BlockPos p = ordered.get(skyIndex++);
            long key = column(p.x, p.z);
            if (caps.get(key) != p.y + 1) {
                if ((skyIndex & 255) == 0 && expired(deadline)) return false;
                continue;
            }
            boolean exposed = true;
            for (int y = p.y + 1; y < roof; y++) if (occupied(p.x, y, p.z)) {
                exposed = false;
                break;
            }
            if (exposed) sky.add(key);
            if ((skyIndex & 255) == 0 && expired(deadline)) return false;
        }
        return true;
    }

    private boolean stepWakeAndComponents(long deadline) {
        if (!wakeBuilt) {
            if (!buildWake(ordered, sky, deadline)) return false;
            wakeBuilt = true;
            if (expired(deadline)) return false;
        }
        if (components == null) {
            components = new ArrayList<>();
            componentLeft = new HashSet<>(solids);
            componentQueue = new ArrayDeque<>();
            currentComponent = null;
            componentScanIndex = 0;
        }
        int ops = 0;
        while (true) {
            while (currentComponent != null && !componentQueue.isEmpty()) {
                BlockPos p = componentQueue.remove();
                currentComponent.add(p);
                for (int s = 0; s < 6; s++) {
                    BlockPos q = p.next(s);
                    if (componentLeft.remove(q)) componentQueue.add(q);
                }
                if ((++ops & 255) == 0 && expired(deadline)) return false;
            }
            if (currentComponent != null) {
                components.add(currentComponent);
                currentComponent = null;
            }
            if (componentScanIndex >= ordered.size()) break;
            BlockPos start = ordered.get(componentScanIndex++);
            if (componentLeft.remove(start)) {
                currentComponent = new ArrayList<>();
                componentQueue.add(start);
            } else if ((++ops & 511) == 0 && expired(deadline)) {
                return false;
            }
        }
        components.sort(
            Comparator.<List<BlockPos>>comparingInt(List::size)
                .reversed());
        ordered = null;
        componentLeft = null;
        componentQueue = null;
        currentComponent = null;
        componentIndex = 0;
        builtElectrodes = 0;
        electrodeLimit = shared == null ? 8 : Math.max(8, shared.size());
        return true;
    }

    private boolean stepRunoffAndReceivers(long deadline) {
        while (runoffStep < 5) {
            if (electrodes.isEmpty() || (runoffStep >= 2 && electrodes.size() < 2)) {
                runoffStep = 5;
                break;
            }
            buildRunoffStep(runoffStep++);
            if (expired(deadline)) return false;
        }
        if (litShoes == null) {
            litShoes = new HashSet<>();
            receiverElectrodeIndex = 0;
        }
        double radius = Math.min(4.6, 1.45 + Math.cbrt(volume) * .17);
        while (receiverElectrodeIndex < electrodes.size()) {
            int i = receiverElectrodeIndex++;
            P shoe = electrodes.get(i).foot;
            if (!grounded.contains(shoe) || !litShoes.add(shoe)) continue;
            int y = (int) Math.floor(shoe.y);
            for (int x = (int) Math.floor(shoe.x - radius); x < shoe.x + radius; x++)
                for (int z = (int) Math.floor(shoe.z - radius); z < shoe.z + radius; z++) {
                    if (Math.hypot(x + .5 - shoe.x, z + .5 - shoe.z) > radius + .71 || receiverBlocked(x, y, z))
                        continue;
                    receivers.add(new Receiver(new P(x, y + .008, z), shoe, i, radius));
                }
            if (expired(deadline)) return false;
        }
        while (floorPlateIndex < floor.size()) {
            cachePlateSides(floor.get(floorPlateIndex++));
            if (expired(deadline)) return false;
        }
        while (runoffPlateIndex < runoff.size()) {
            cachePlateSides(runoff.get(runoffPlateIndex++));
            if (expired(deadline)) return false;
        }
        litShoes = null;
        return true;
    }

    private static long column(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    boolean exposed(int x, int y, int z, int side) {
        return solids != null && scene != null
            && frame != null
            && solids.contains(new BlockPos(x, y, z))
            && !occupied(x + DX[side], y + DY[side], z + DZ[side]);
    }

    private boolean occupied(int x, int y, int z) {
        return solids.contains(new BlockPos(x, y, z)) || scene.at(x + frame.minX(), y + frame.minY(), z + frame.minZ());
    }

    private boolean buildWake(List<BlockPos> ordered, Set<Long> sky, long deadline) {
        // The native fragments are unit cubes. Equal neighbouring column tops merge into one interior slit strip.
        if (wakeInteriors == null) {
            wakeInteriors = new ArrayList<>();
            wakeIndex = 0;
        }
        int total = ordered.size();
        while (wakeIndex < total) {
            BlockPos p = ordered.get(wakeIndex++);
            long key = column(p.x, p.z);
            if (!sky.contains(key) || p.y + 1 != caps.get(key)) {
                if ((wakeIndex & 255) == 0 && expired(deadline)) return false;
                continue;
            }
            for (int s = 0; s < 4; s++) {
                int x = p.x + DX[s], z = p.z + DZ[s];
                int neighbor = caps.getOrDefault(column(x, z), AIR);
                if (neighbor == p.y + 1 || (neighbor == AIR && occupied(x, p.y, z))) continue;
                int plane = s < 2 ? p.x + (s % 2) : p.z + (s % 2), along = s < 2 ? p.z : p.x;
                Wall w = new Wall(s, plane, along, along + 1, p.y + 1, neighbor, wallSeed(plane, along, s));
                walls.add(w);
                if (neighbor == AIR) rim.add(w);
            }
            wakeInteriors.add(new Wall(3, p.z + .5, p.x, p.x + 1, p.y + 1, AIR, 2048 + wallSeed(p.z, p.x, 3)));
            if ((wakeIndex & 255) == 0 && expired(deadline)) return false;
        }
        wakeInteriors.sort(
            Comparator.comparingDouble(Wall::plane)
                .thenComparingDouble(Wall::lo));
        Wall run = null;
        for (Wall w : wakeInteriors) {
            if (run != null && run.plane == w.plane && run.hi == w.lo && run.cap == w.cap)
                run = new Wall(3, run.plane, run.lo, w.hi, run.cap, AIR, run.seed);
            else {
                if (run != null) walls.add(run);
                run = w;
            }
        }
        if (run != null) walls.add(run);
        wakeInteriors = null;
        return true;
    }

    private int wallSeed(int plane, int along, int side) {
        int base = side < 2 ? frame.minX() : frame.minZ(), tangent = side < 2 ? frame.minZ() : frame.minX();
        int h = ((plane + base) * 16 * 0x9e3779b1) ^ ((along + tangent) * 0x85ebca77);
        return ((h ^ (h >>> 16)) & 255) * 4 + side;
    }

    static double clamp(double v) {
        return Math.max(0, Math.min(1, v));
    }

    static double noise(int seed, int i) {
        int h = (seed + 17) * 0x85ebca6b ^ (i + 31) * 0xc2b2ae35;
        h = (h ^ (h >>> 16)) * 0x7feb352d;
        return Integer.toUnsignedLong(h ^ (h >>> 15)) * 0x1.0p-32;
    }

    private static P port(BlockPos p, int s, double y) {
        return new P(p.x + .5 + DX[s] * (.5 + EPS), y, p.z + .5 + DZ[s] * (.5 + EPS));
    }

    private static P out(P p, int s, double radial, double along, double dy) {
        return p.add(DX[s] * radial + DZ[s] * along, dy, DZ[s] * radial - DX[s] * along);
    }

    private static double minDistance(List<P> chosen, P target) {
        double min = 1e9;
        for (int i = 0; i < chosen.size(); i++) {
            double d = target.distance(chosen.get(i));
            if (d < min) min = d;
        }
        return min;
    }

    private boolean buildRegion(RegionBuildState st, Set<Long> sky, List<Electrode> shared, long deadline) {
        int regionSize = st.region.size();
        while (st.scanIndex < regionSize) {
            BlockPos p = st.region.get(st.scanIndex++);
            st.x0 = Math.min(st.x0, p.x);
            st.z0 = Math.min(st.z0, p.z);
            st.y0 = Math.min(st.y0, p.y);
            st.x1 = Math.max(st.x1, p.x + 1);
            st.z1 = Math.max(st.z1, p.z + 1);
            st.y1 = Math.max(st.y1, p.y + 1);
            if (sky.contains(column(p.x, p.z)) && caps.get(column(p.x, p.z)) == p.y + 1) st.roofs.add(p);
            if ((st.scanIndex & 511) == 0 && expired(deadline)) return false;
        }
        if (!st.initialized) {
            if (st.roofs.isEmpty()) return true;
            double bulk = Math.cbrt(regionSize), longAxis = Math.max(st.x1 - st.x0, st.z1 - st.z0),
                shortAxis = Math.min(st.x1 - st.x0, st.z1 - st.z0);
            double slender = Math.max(0, Math.log(longAxis / Math.max(shortAxis, bulk)) / Math.log(2));
            st.budget = Math
                .min(st.available, Math.max(1, (int) Math.ceil(Math.pow(bulk / 5.3, 1.15) + .74 * slender - .29)));
            st.reach = Math.min(
                6,
                Math.max(.20, .15 * Math.min(longAxis, 2 * bulk) + .09 * Math.min(st.y1 - st.y0, longAxis * 1.8)));
            if (shared != null) {
                Set<BlockPos> candidates = new HashSet<>(st.roofs);
                for (Electrode e : shared) if (candidates.contains(owner(e))) st.contacts.add(e);
                st.budget = Math.min(st.available, st.contacts.isEmpty() ? 1 : st.contacts.size());
            }
            st.initialized = true;
            st.electrodeStep = 0;
            st.phase = 0;
            st.roofCursor = 0;
        }
        while (st.electrodeStep < st.budget) {
            int id = st.index + st.electrodeStep, salt = seed + 97 * id;
            if (st.phase == 0) {
                if (st.roofCursor == 0) {
                    st.tile = null;
                    st.side = 0;
                    st.rank = -Double.MAX_VALUE;
                    st.contact = st.electrodeStep < st.contacts.size() ? st.contacts.get(st.electrodeStep) : null;
                }
                if (st.contact == null) {
                    int roofCount = st.roofs.size();
                    while (st.roofCursor < roofCount) {
                        BlockPos p = st.roofs.get(st.roofCursor++);
                        for (int s = 0; s < 4; s++) {
                            if (occupied(p.x + DX[s], p.y, p.z + DZ[s])) continue;
                            P pole = port(p, s, p.y + .78);
                            double space = minDistance(st.chosen, pole);
                            if (space < st.reach * 1.10) continue;
                            double edge = s == 0 ? p.x - st.x0
                                : s == 1 ? st.x1 - 1 - p.x : s == 2 ? p.z - st.z0 : st.z1 - 1 - p.z;
                            double score = (pole.y - st.y0) / (st.y1 - st.y0) - edge / Math.max(1, st.reach)
                                + Math.min(1.8, space / st.reach)
                                - (st.sides.contains(s) ? 1.55 : 0)
                                + .03 * noise(salt, p.hashCode() * 4 + s);
                            if (score > st.rank) {
                                st.rank = score;
                                st.tile = p;
                                st.side = s;
                            }
                        }
                        if ((st.roofCursor & 127) == 0 && expired(deadline)) return false;
                    }
                } else {
                    st.tile = owner(st.contact);
                    st.side = st.contact.side;
                }
                if (st.tile == null) {
                    st.phase = 1;
                    st.roofCursor = 0;
                } else {
                    st.phase = 2;
                    st.footCursor = 0;
                    st.pole = port(st.tile, st.side, st.tile.y + .78);
                    st.top = new P(st.tile.x + .5, st.tile.y + 1 + EPS, st.tile.z + .5);
                    st.foot = null;
                    st.bestFoot = Double.MAX_VALUE;
                }
            }
            if (st.phase == 1) {
                // A deck surrounded by taller adjacent groups can have only a sky-visible top.
                int roofCount = st.roofs.size();
                while (st.roofCursor < roofCount) {
                    BlockPos p = st.roofs.get(st.roofCursor++);
                    P top = new P(p.x + .5, p.y + 1, p.z + .5);
                    double d = minDistance(st.chosen, top);
                    if (d > st.rank && d >= st.reach * 1.2) {
                        st.tile = p;
                        st.rank = d;
                    }
                    if ((st.roofCursor & 255) == 0 && expired(deadline)) return false;
                }
                if (st.tile == null) break;
                st.phase = 2;
                st.footCursor = 0;
                st.pole = port(st.tile, st.side, st.tile.y + .78);
                st.top = new P(st.tile.x + .5, st.tile.y + 1 + EPS, st.tile.z + .5);
                st.foot = null;
                st.bestFoot = Double.MAX_VALUE;
            }
            if (st.phase == 2) {
                if (shared == null && st.y0 + frame.minY() == frame.overallMinY()) {
                    while (st.footCursor < regionSize) {
                        BlockPos p = st.region.get(st.footCursor++);
                        if (p.y == st.y0 && !occupied(p.x + DX[st.side], p.y, p.z + DZ[st.side])) {
                            P f = out(port(p, st.side, st.y0 + .013), st.side, .12, 0, 0);
                            double distance = f.distance(st.pole);
                            if (distance < st.bestFoot) {
                                st.bestFoot = distance;
                                st.foot = f;
                            }
                        }
                        if ((st.footCursor & 511) == 0 && expired(deadline)) return false;
                    }
                }
                st.phase = 3;
            }
            if (st.phase == 3) {
                P pole = st.pole, top = st.top, foot = st.foot;
                int side = st.side;
                double reach = st.reach;
                Electrode contact = st.contact;
                if (contact != null) {
                    pole = contact.pole;
                    foot = contact.foot;
                }
                int shoeSide = contact == null ? side : contact.shoeSide;
                double turn = noise(salt, 2) < .5 ? -1 : 1;
                int before = arcs.size();
                if (foot != null) {
                    double high = pole.y - foot.y;
                    P rimPoint = out(pole, side, .72 * reach, 0, 0);
                    P wing = out(pole, side, 1.42 * reach, .62 * turn * reach, -.35 * high);
                    P knee = out(pole.mix(foot, .52), side, .53 * reach, .24 * turn * reach, -.08 * high);
                    P ankle = out(foot, shoeSide, 1.06 * reach, -.41 * turn * reach, .20 * high);
                    P toe = out(foot, shoeSide, .31 * reach, 0, .042);
                    boolean main = addArc(reach, salt, id, 0, false, pole, rimPoint, wing, knee, ankle, toe, foot);
                    if (main) addArc(
                        reach * .72,
                        salt + 311,
                        id,
                        1,
                        false,
                        wing,
                        out(wing, side, .06 * reach, .96 * turn * reach, -.08 * high),
                        out(wing, side, .46 * reach, .96 * turn * reach, -.25 * high));
                    if (!main && shared != null) {
                        // An overhanging shoulder may hide the direct descent. Keep both terminals and try the outer
                        // edge.
                        for (int extra = 1; extra <= 3 && !main; extra++) {
                            double distance = reach * extra;
                            P upper = out(pole, side, distance, 0, .18 * reach);
                            P lower = out(foot, shoeSide, distance, 0, .08);
                            P middle = new P(lower.x, upper.y + .3 * reach, lower.z);
                            main = addArc(reach, salt, id, 0, false, pole, upper, middle, lower, toe, foot);
                        }
                    }
                    if (main || shared != null) {
                        roofBridge(top, rimPoint, side, reach, salt + 653, id);
                        if (!feet.contains(foot)) {
                            if (onFloor(foot)) {
                                grounded.add(foot);
                                buildFloor(foot, shoeSide, reach, turn, salt, id, st.x1 - st.x0, st.z1 - st.z0);
                            }
                            feet.add(foot);
                        }
                        electrodes.add(new Electrode(pole, foot, side, shoeSide));
                    }
                }
                if (before == arcs.size()) {
                    // Stay on a real tile when the group has a roof and no grounded shoe.
                    P end = top.add(.37 * DZ[side], 0, .37 * DX[side]);
                    double span = 0;
                    for (BlockPos p : st.roofs) {
                        P q = new P(p.x + .5, p.y + 1 + EPS, p.z + .5);
                        double d = q.distance(top);
                        if (d < 2.6 * reach && d > span) {
                            end = q;
                            span = d;
                        }
                    }
                    roofBridge(top, end, side, reach, salt, id);
                }
                st.chosen.add(pole);
                st.sides.add(side);
                st.electrodeStep++;
                st.phase = 0;
                st.roofCursor = 0;
                if (st.electrodeStep < st.budget && expired(deadline)) return false;
            }
        }
        return true;
    }

    private static BlockPos owner(Electrode e) {
        return new BlockPos(
            (int) Math.floor(e.pole.x - DX[e.side] * .02),
            (int) Math.floor(e.pole.y),
            (int) Math.floor(e.pole.z - DZ[e.side] * .02));
    }

    private void roofBridge(P a, P b, int side, double reach, int salt, int id) {
        double high = Math.max(a.y, b.y), offset = Math.min(reach * .39, a.distance(b) * .23);
        P ridge = out(a.mix(b, .46), side, 0, offset, 0);
        for (P sample : new P[] { a, ridge, b }) {
            int cap = caps.getOrDefault(column((int) Math.floor(sample.x), (int) Math.floor(sample.z)), AIR);
            high = Math.max(high, cap);
        }
        if (high - a.y > reach * 2 + .35) return;
        ridge = new P(ridge.x, high + reach * .21, ridge.z);
        if (addArc(
            reach,
            salt,
            id,
            0,
            true,
            a,
            new P(a.x, high + reach * .32, a.z),
            ridge,
            new P(b.x, high + reach * .42, b.z),
            b)) addArc(reach * .65, salt + 168, id, 1, true, ridge, out(ridge, side, 0, .88 * reach, .17 * reach));
    }

    private boolean addArc(double reach, int salt, int route, int branch, boolean roof, P... guide) {
        List<P> points = new ArrayList<>();
        points.add(guide[0]);
        for (int k = 1; k < guide.length; k++) {
            P a = guide[k - 1], b = guide[k];
            double length = a.distance(b);
            if (!clear(a, b)) return false;
            int count = Math.min(24, (int) Math.ceil(length / (.20 + .155 * reach)));
            double jitter = Math.min(reach * .18, length * .15);
            for (int j = 1; j < count; j++) {
                int key = 103 * k + 7 * j;
                P p = a.mix(b, (j - .28 + .56 * noise(salt, key)) / count)
                    .add(
                        jitter * (2 * noise(salt, key + 1) - 1),
                        jitter * (2 * noise(salt, key + 2) - 1),
                        jitter * (2 * noise(salt, key + 3) - 1));
                if (p.y >= 0 && clear(points.get(points.size() - 1), p) && clear(p, b)) points.add(p);
            }
            if (length > EPS) points.add(b);
        }
        if (points.size() < 2) return false;
        arcs.add(new Path(points, reach, salt, route, branch, roof));
        return true;
    }

    /** Exact grid traversal, biased into the open interval so a conductor can start on the casing. */
    private boolean clear(P a, P b) {
        return clear(a, b, this::occupied);
    }

    static boolean clear(P a, P b, HologramAssemblyField.Occupied occupied) {
        P delta = b.minus(a);
        double len = delta.length();
        if (len < 4 * EPS) return true;
        P start = a.plus(delta.mul(EPS / len)), end = b.minus(delta.mul(EPS / len));
        int x = (int) Math.floor(start.x), y = (int) Math.floor(start.y), z = (int) Math.floor(start.z);
        int ex = (int) Math.floor(end.x), ey = (int) Math.floor(end.y), ez = (int) Math.floor(end.z);
        int sx = Double.compare(delta.x, 0), sy = Double.compare(delta.y, 0), sz = Double.compare(delta.z, 0);
        double ux = sx == 0 ? Double.POSITIVE_INFINITY : 1 / Math.abs(delta.x);
        double uy = sy == 0 ? Double.POSITIVE_INFINITY : 1 / Math.abs(delta.y);
        double uz = sz == 0 ? Double.POSITIVE_INFINITY : 1 / Math.abs(delta.z);
        double tx = sx == 0 ? ux : Math.abs(x + (sx > 0 ? 1 : 0) - start.x) * ux;
        double ty = sy == 0 ? uy : Math.abs(y + (sy > 0 ? 1 : 0) - start.y) * uy;
        double tz = sz == 0 ? uz : Math.abs(z + (sz > 0 ? 1 : 0) - start.z) * uz;
        while (true) {
            if (occupied.at(x, y, z)) return false;
            if (x == ex && y == ey && z == ez) return true;
            double t = Math.min(
                x == ex ? Double.POSITIVE_INFINITY : tx,
                Math.min(y == ey ? Double.POSITIVE_INFINITY : ty, z == ez ? Double.POSITIVE_INFINITY : tz));
            if (x != ex && tx <= t) {
                x += sx;
                tx += ux;
            }
            if (y != ey && ty <= t) {
                y += sy;
                ty += uy;
            }
            if (z != ez && tz <= t) {
                z += sz;
                tz += uz;
            }
        }
    }

    private void buildFloor(P shoe, int side, double reach, double turn, int salt, int id, double width, double depth) {
        double span = Math.max(2, Math.min(18, (side < 2 ? depth : width) * .57));
        for (int attempt = 0; attempt < 4; attempt++) {
            double d = (attempt / 2 + 1) * Math.max(1.1, .78 * reach), along = turn * (attempt % 2 == 0 ? 1 : -1);
            P a = out(shoe, side, d, along * span, 0), b = out(shoe, side, d * 1.32, along * .31 * span, 0);
            P knee = out(shoe, side, .32, 0, 0);
            List<P> knots = new ArrayList<>();
            knots.add(a);
            if (!route(knots, b) || !route(knots, knee) || !route(knots, shoe)) continue;
            Path main = metalTrace(knots, salt, id, 0);
            floor.add(main);
            for (int f = 0; f < 2; f++) {
                int j = 1;
                while (j + 1 < main.station.length && main.station[j] < (f == 0 ? .34 : .64) * main.length) j++;
                P p = main.points.get(j), dir = p.minus(main.points.get(j - 1))
                    .unit();
                double r = Math.min(3, .12 * main.length), sign = f == 0 ? 1 : -1;
                List<P> branch = new ArrayList<>();
                branch.add(p);
                for (double[] turnPoint : new double[][] { { .32, .33 }, { .55, .31 }, { .89, .70 } }) branch.add(
                    p.add(
                        r * (dir.x * turnPoint[0] - dir.z * turnPoint[1] * sign),
                        0,
                        r * (dir.z * turnPoint[0] + dir.x * turnPoint[1] * sign)));
                List<P> fork = new ArrayList<>();
                fork.add(p);
                if (route(fork, branch.get(1)) && route(fork, branch.get(2)) && route(fork, branch.get(3))) {
                    Path line = metalTrace(fork, salt + j, id, 1);
                    line.delay = main.station[j] / (main.length / 24);
                    floor.add(line);
                }
            }
            break;
        }
    }

    private Path metalTrace(List<P> guide, int salt, int id, int branch) {
        List<P> points = new ArrayList<>();
        points.add(guide.get(0));
        double station = 0;
        for (int i = 1; i < guide.size(); i++) {
            P a = guide.get(i - 1), b = guide.get(i), dir = b.minus(a)
                .unit();
            int n = Math.max(1, (int) Math.ceil(a.distance(b) / .32));
            for (int j = 1; j <= n; j++) {
                P p = a.mix(b, (double) j / n);
                if (j < n) {
                    double tooth = .095 * Math.sin(1.91 * station + .39 * salt)
                        + .061 * Math.sin(7.1 * station + .73 * salt)
                        + .035 * Math.sin(31.7 * j + 11.6 * i + salt);
                    P q = p.add(-dir.z * tooth, 0, dir.x * tooth);
                    q = Math.abs(dir.x) > Math.abs(dir.z) ? q.add(0, 0, .45 * (Math.round(p.z) - p.z))
                        : q.add(.45 * (Math.round(p.x) - p.x), 0, 0);
                    if (floorClear(points.get(points.size() - 1), q) && floorClear(q, a.mix(b, (j + 1.0) / n))) p = q;
                }
                station += points.get(points.size() - 1)
                    .distance(p);
                points.add(p);
            }
        }
        return new Path(points, 1, salt, id, branch, false);
    }

    private static void cachePlateSides(Path p) {
        p.plateSides = new P[p.points.size()];
        for (int i = 0; i < p.plateSides.length; i++) {
            P a = p.points.get(Math.max(0, i - 1)), b = p.points.get(Math.min(p.points.size() - 1, i + 1));
            p.plateSides[i] = new P(a.z - b.z, 0, b.x - a.x).unit();
        }
    }

    private void buildRunoffStep(int step) {
        // Original dev10 etched floor channels, in block units along the genuine shoe's tangent and normal.
        double size = Math.min(1.14, Math.cbrt(volume / 1230.));
        Electrode first = electrodes.get(0);
        switch (step) {
            case 0:
                runoff(
                    first,
                    size,
                    0,
                    8,
                    1,
                    seed,
                    new double[][] { { 0, 0 }, { -.0625, .625 }, { .0625, 1 }, { .1875, 1.3125 }, { 0, 1.9375 },
                        { .0625, 2.75 }, { -.0625, 3.0625 }, { .125, 3.6875 }, { 0, 4.5625 }, { .125, 4.9375 },
                        { .4375, 5.0625 }, { .125, 5.5625 }, { 0, 6 }, { .3125, 6.0625 }, { .1875, 6.5 },
                        { .125, 7.0625 }, { .0625, 7.5 }, { .4375, 7.9375 }, { .125, 8.0625 }, { .3125, 8.625 },
                        { .3125, 9.0625 }, { .5625, 9.5625 } });
                break;
            case 1:
                runoff(
                    first,
                    size,
                    7.7,
                    27,
                    .93,
                    seed + 401,
                    new double[][] { { .5625, 9.5625 }, { .52, 10.5 }, { .95, 11.03 }, { .91, 12.8 }, { .07, 13.94 },
                        { -.12, 15.07 }, { -.96, 16.01 }, { -1.09, 18.8 }, { -2.01, 19.84 }, { -2.03, 21.9 },
                        { -3.76, 23.90 } });
                break;
            case 2:
                runoff(
                    electrodes.get(1),
                    size,
                    4.4,
                    32,
                    1.06,
                    seed + 489,
                    new double[][] { { 0, 0 }, { -.80, .08 }, { -1.03, .93 }, { -2.15, .98 }, { -3.45, 1.06 },
                        { -4.18, 1.91 }, { -6.04, 2.02 }, { -7.61, 1.94 }, { -8.16, 2.89 }, { -10.94, 3.02 },
                        { -12.05, 3.95 }, { -14.79, 4.05 }, { -16.08, 3.93 }, { -17.03, 4.91 }, { -19.80, 5.03 },
                        { -21.28, 4.76 } });
                break;
            case 3:
                runoff(
                    electrodes.get(electrodes.size() / 2),
                    size,
                    7.3,
                    28,
                    .98,
                    seed + 713,
                    new double[][] { { 0, 0 }, { .76, .08 }, { .98, .76 }, { 1.85, 1.01 }, { 1.98, 2.98 },
                        { 2.44, 3.39 }, { 2.57, 4.90 }, { 2.92, 5.13 }, { 2.86, 6.01 }, { 2.08, 6.99 }, { 2.17, 7.61 },
                        { 2.73, 8.05 }, { 2.55, 8.39 }, { 2.86, 8.89 } });
                break;
            case 4:
                runoff(
                    first,
                    size,
                    10.4,
                    16.8,
                    .87,
                    seed + 611,
                    new double[][] { { .125, 7.0625 }, { -.63, 7.11 }, { -1.01, 7.48 }, { -1.96, 7.29 },
                        { -2.29, 7.86 }, { -3.94, 7.75 }, { -4.18, 8.31 }, { -6.47, 8.56 } });
                break;
            default:
                break;
        }
    }

    private void runoff(Electrode shoe, double size, double delay, double transit, double gauge, int salt,
        double[][] knots) {
        if (!grounded.contains(shoe.foot)) return;
        List<P> points = new ArrayList<>();
        for (double[] k : knots) {
            P p = out(shoe.foot, shoe.shoeSide, size * k[1], size * k[0], 0);
            if (points.isEmpty()) {
                if (!onFloor(p)) return;
                points.add(p);
            } else {
                P a = points.get(points.size() - 1);
                if (!onFloor(p)) continue;
                List<P> detour = new ArrayList<>();
                detour.add(a);
                if (!route(detour, p)) break;
                for (int i = 1; i < detour.size(); i++)
                    channel(points, detour.get(i - 1), detour.get(i), salt, points.size() * 181, 5);
            }
        }
        if (points.size() < 2) return;
        Path path = new Path(points, size, salt, 0, 0, false);
        path.delay = delay;
        path.transit = transit;
        path.gauge = gauge;
        runoff.add(path);
    }

    private boolean onFloor(P p) {
        return !floorBlocked((int) Math.floor(p.x), (int) Math.floor(p.y), (int) Math.floor(p.z));
    }

    private boolean floorClear(P a, P b) {
        return clear(a, b, this::floorBlocked);
    }

    private boolean receiverBlocked(int x, int y, int z) {
        if (frame.motion() != Motion.DROP) return floorBlocked(x, y, z);
        // The floor receives the light now. The descending mesh will occlude it in the depth buffer on arrival.
        int wx = frame.minX() + x, wy = frame.minY() + y, wz = frame.minZ() + z;
        return scene.terrainAt(wx, wy, wz) || !scene.supports(wx, wy - 1, wz);
    }

    private boolean floorBlocked(int x, int y, int z) {
        // All plate paths occupy the one floor plane at the job's sole height.
        long key = column(x, z);
        byte state = floorTiles.get(key);
        if (state == 0) {
            boolean open = !occupied(x, y, z)
                && scene.supports(frame.minX() + x, frame.minY() + y - 1, frame.minZ() + z);
            state = (byte) (open ? 1 : -1);
            floorTiles.put(key, state);
        }
        return state < 0;
    }

    @Desugar
    private record Step(P p, Step parent, double cost, double estimate) {}

    /** Plate-centre routing from the workbench. Only build a detour when the original segment crosses a plinth. */
    private boolean route(List<P> knots, P to) {
        P from = knots.get(knots.size() - 1);
        if (floorClear(from, to)) {
            knots.add(to);
            return true;
        }
        int y = (int) Math.floor(from.y), fx = (int) Math.floor(from.x), fz = (int) Math.floor(from.z);
        int tx = (int) Math.floor(to.x), tz = (int) Math.floor(to.z);
        if (floorBlocked(fx, y, fz) || floorBlocked(tx, y, tz)) return false;
        int pad = Math.min(12, 3 + (int) Math.ceil(from.distance(to) * .5));
        int x0 = Math.min(fx, tx) - pad, x1 = Math.max(fx, tx) + pad, z0 = Math.min(fz, tz) - pad,
            z1 = Math.max(fz, tz) + pad;
        PriorityQueue<Step> open = new PriorityQueue<>(
            Comparator.comparingDouble(Step::estimate)
                .thenComparingDouble(n -> n.p.x)
                .thenComparingDouble(n -> n.p.z));
        Map<Long, Double> best = new HashMap<>();
        P first = new P(fx + .5, from.y, fz + .5);
        if (!floorClear(from, first)) return false;
        open.add(new Step(first, null, 0, first.distance(to)));
        best.put(column(fx, fz), 0.);
        while (!open.isEmpty()) {
            Step here = open.remove();
            int hx = (int) Math.floor(here.p.x), hz = (int) Math.floor(here.p.z);
            if (here.cost > best.get(column(hx, hz))) continue;
            if (floorClear(here.p, to)) {
                ArrayDeque<P> path = new ArrayDeque<>();
                for (Step step = here; step != null; step = step.parent) path.addFirst(step.p);
                path.addLast(to);
                P anchor = from, previous = from;
                for (P point : path) {
                    if (!floorClear(anchor, point)) {
                        knots.add(previous);
                        anchor = previous;
                    }
                    previous = point;
                }
                knots.add(to);
                return true;
            }
            for (int side = 0; side < 4; side++) {
                int x = hx + DX[side], z = hz + DZ[side];
                long key = column(x, z);
                double cost = here.cost + 1;
                if (x < x0 || x > x1
                    || z < z0
                    || z > z1
                    || cost >= best.getOrDefault(key, Double.POSITIVE_INFINITY)
                    || floorBlocked(x, y, z)) continue;
                P next = new P(x + .5, from.y, z + .5);
                best.put(key, cost);
                open.add(new Step(next, here, cost, cost + next.distance(to)));
            }
        }
        return false;
    }

    private void channel(List<P> out, P a, P b, int salt, int key, int depth) {
        double span = a.distance(b);
        if (depth == 0 || span < .13) {
            if (span > .003) out.add(b);
            return;
        }
        P center = a.mix(b, .36 + .27 * noise(salt, key));
        double shift = Math.min(.31, span * .18);
        P m = center.add(shift * (2 * noise(salt, key + 1) - 1), 0, shift * (2 * noise(salt, key + 3) - 1));
        if (!floorClear(a, m) || !floorClear(m, b)) m = center;
        channel(out, a, m, salt, key + 17, depth - 1);
        channel(out, m, b, salt, key + 59, depth - 1);
    }
}
