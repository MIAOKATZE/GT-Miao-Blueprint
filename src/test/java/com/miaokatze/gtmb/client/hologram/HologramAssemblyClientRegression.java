// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.miaokatze.gtmb.client.hologram.HologramAssemblyGeometry.BlockPos;
import com.miaokatze.gtmb.client.hologram.HologramAssemblyGeometry.Path;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Bounds;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Cell;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Frame;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Motion;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Operation;
import com.miaokatze.gtmb.hologram.HologramPreviewPose;

public final class HologramAssemblyClientRegression {

    private static void check(boolean yes, String message) {
        if (!yes) throw new AssertionError(message);
    }

    public static void run() {
        HologramAssemblyLightRegression.verify();
        var claims = new HologramAssemblyAnimation.Claims<Integer>();
        for (int i = 0; i < 32; i++) claims.keep(i, 12000);
        claims.keep(0, 12001);
        for (int i = 0; i < 12000; i++) check(claims.expire(i) == 0, "dormant claims must not walk the map");
        check(
            claims.expire(12000) == 32 && claims.byChunk.size() == 1 && claims.byChunk.containsKey(0),
            "shared expiry must keep an extended replay guard");
        check(claims.expire(12001) == 1 && claims.byChunk.isEmpty(), "final extended guard released");
        claims.keep(-1, 13000);
        claims.byChunk.remove(-1);
        claims.keep(-1, 14000);
        check(claims.expire(13000) == 1 && claims.byChunk.containsKey(-1), "unload cannot retire a later claim");
        claims.clear();
        check(claims.expire(14000) == 0, "dimension reset has no remaining work");
        UUID token = new UUID(11, 12);
        var hidden = new Cell(-17, 66, 15, 1, 0, 0, -1, -1, -1);
        var seen = new Cell(-16, 66, 15, 1, 0, 0, -1, -1, -1);
        HologramAssemblyAnimation.Clip clip = (x, y, z, ex, ey,
            ez) -> x == -16 && y == 64 && z == 0 && ex == 0 && ey == 80 && ez == 16;
        check(
            !HologramAssemblyAnimation.visible(Collections.singletonList(hidden), clip),
            "unseen pending page cannot stall launch");
        check(
            HologramAssemblyAnimation.visible(java.util.Arrays.asList(hidden, seen), clip),
            "visible pending page keeps the barrier");
        check(!HologramAssemblyAnimation.visible(Collections.emptyList(), clip), "empty upload fence is ready");
        check(
            HologramAssemblyAnimation
                .visible(Collections.singletonList(hidden), (x, y, z, ex, ey, ez) -> x == -32 && ex == -16),
            "camera turn re-evaluates hidden pages before ACK");
        check(
            HologramAssemblyApproach.outline(token, 0, Operation.STRUCTURE, Collections.emptyList()) == null,
            "no approved silhouette, no predictive field");
        for (var op : new Operation[] { Operation.BLUEPRINT, Operation.STRUCTURE }) {
            var outline = HologramAssemblyApproach.outline(
                token,
                -9,
                op,
                java.util.Arrays.asList(
                    new Cell(-17, 66, 15, 1, 0, 0, -1, -1, -1),
                    new Cell(-16, 66, 15, 1, 0, 0, -1, -1, -1),
                    new Cell(-16, 67, 15, 1, 0, 0, -1, -1, -1)));
            outline.prepare();
            check(outline.electrodes() > 0, "original traction field available without a world or landing event");
            var square = new java.util.ArrayList<Cell>();
            for (int x = -1; x <= 1; x++)
                for (int z = -1; z <= 1; z++) square.add(new Cell(x, 66, z, 1, 0, 0, -1, -1, -1));
            var field = HologramAssemblyApproach.outline(token, 0, op, square);
            field.prepare();
            check(field.electrodes() >= 3, "near-camera launch must use the layout's multi-port field");
        }
        check(HologramAssemblyApproach.prefix(1_000_000_000L) == 20, "full speed first second");
        check(HologramAssemblyApproach.prefix(2_000_000_000L) < 24, "stalled order waits above ground");
        double previousPrefix = -1;
        for (long elapsed : new long[] { 0, 16_666_667L, 33_333_333L, 66_666_667L, 1_400_000_000L, 12_000_000_000L,
            35_000_000_000L }) {
            double prefix = HologramAssemblyApproach.prefix(elapsed);
            check(prefix > previousPrefix && prefix < 24, "slow confirmation cannot reach contact");
            double height = HologramAssemblyAnimation.lift(-28 + prefix, Motion.DROP);
            if (elapsed > 0) check(height < 108.625, "first active render must move");
            for (int frame = 0; frame <= 28 * 16; frame++) {
                double age = -28 + frame / 16.;
                double shown = HologramAssemblyApproach.reconnect(age, prefix, -28);
                double current = HologramAssemblyAnimation.lift(shown, Motion.DROP);
                check(current <= height && (frame != 0 || current == height), "authority never replays launch");
                check((shown >= 0) == (age >= 0), "never advance contact");
                if (elapsed == 0) check(shown == age, "spectator remains on authority clock");
                height = current;
            }
            check(height == 0 && HologramAssemblyApproach.reconnect(3, prefix, -28) == 3, "unaltered landing and wake");
            previousPrefix = prefix;
        }
        System.out.println("ASSEMBLY_APPROACH prefix=7 poses=3143 renderEvidence=false");
        landingHandoff();
        exteriorGeometry();
        double near = HologramAssemblyAnimation.cameraImpulse(Motion.DROP, .05, 4612, 8);
        check(
            near > .5 && HologramAssemblyAnimation.cameraImpulse(Motion.DROP, .05, 4612, 48) == near / 4,
            "impact recoil attenuates with distance");
        check(
            HologramAssemblyAnimation.cameraImpulse(Motion.CRUSH, 0, 4612, 12) == .94
                && HologramAssemblyAnimation.cameraImpulse(Motion.CRUSH, .28, 4612, 12) == 0
                && HologramAssemblyAnimation.cameraImpulse(Motion.DROP, .46, 4612, 12) == 0,
            "pressure and delivery impulses settle on their original clocks");
        for (Motion motion : Motion.values()) {
            int travel = motion == Motion.DROP ? 28 : 8;
            check(HologramAssemblyAnimation.lift(-travel, motion) == 108.625, "release height " + motion);
            double previous = Double.MAX_VALUE;
            for (int frame = -travel * 4; frame <= 0; frame++) {
                double h = HologramAssemblyAnimation.lift(frame / 4., motion);
                check(h <= previous && 16 * h == Math.rint(16 * h), "quantized vertical flight " + motion);
                previous = h;
            }
            check(previous == 0 && HologramAssemblyAnimation.lift(12, motion) == 0, "contact");
        }
        check(HologramAssemblyAnimation.remaining(-1, Motion.CRUSH) == 1, "pre-pressure");
        check(HologramAssemblyAnimation.remaining(-.001, Motion.CRUSH) == 1, "intact until contact");
        check(HologramAssemblyAnimation.remaining(0, Motion.CRUSH) == 0, "clear entire shell at contact");
        check(HologramAssemblyAnimation.remaining(8, Motion.DROP) == 1, "dropped machine remains whole");

        HologramAssemblyMask.clear();
        int[] pivot = { 80, 20, -36 };
        var pose = new HologramPreviewPose().turn(false)
            .turn(true);
        var transformed = new MiaoVisonLiteRenderer.WorldTransform(-124, 66, 80, pose, pivot);
        int[] at = pose.apply(1, 3, -2);
        HologramAssemblyField.Occupied single = (px, py, pz) -> px == -124 + at[0] && py == 66 + at[1]
            && pz == 80 + at[2];
        check(
            HologramWorldMesh.overlaps(transformed, 81, 23, -38, single),
            "turned locked projection masks the paid position");
        check(!HologramWorldMesh.overlaps(transformed, 80, 23, -38, single), "adjacent occupied ghost stays visible");
        var shifted = new MiaoVisonLiteRenderer.WorldTransform(-123, 66, 80, pose, pivot);
        check(
            !HologramWorldMesh.overlaps(shifted, 81, 23, -38, single),
            "moving the ghost releases its previous overlap");
        var plain = new MiaoVisonLiteRenderer.WorldTransform(-140, 30, 11, null, pivot);
        check(
            HologramWorldMesh.overlaps(plain, 10, 33, -2, (a, b, c) -> a == -130 && b == 63 && c == 9),
            "world translation for unturned blueprints");
        int x = -29_999_999, y = 255, z = 29_999_998;
        AtomicInteger updates = new AtomicInteger();
        HologramAssemblyMask.Invalidate invalid = (x1, y1, z1, x2, y2, z2) -> {
            check(x1 <= x && x2 >= x && y1 <= y && y2 >= y && z1 <= z && z2 >= z, "invalidate actual section");
            updates.incrementAndGet();
        };
        HologramAssemblyMask.change(x, y, z, 1);
        HologramAssemblyMask.change(x, y, z, 1);
        check(!HologramAssemblyMask.hidden(x, y, z), "chunk workers read the previous immutable snapshot");
        HologramAssemblyMask.publish(invalid);
        check(updates.get() == 1 && HologramAssemblyMask.hidden(x, y, z), "two phases share one hidden block");
        check(
            !HologramAssemblyMask.hidden(x, y - 1, z) && !HologramAssemblyMask.hidden(x + 16, y, z),
            "neighbor visibility");
        HologramAssemblyMask.change(x, y, z, -1);
        HologramAssemblyMask.publish(invalid);
        check(updates.get() == 1 && HologramAssemblyMask.hidden(x, y, z), "handoff retains replacement mask");
        HologramAssemblyMask.change(x, y, z, -1);
        HologramAssemblyMask.publish(invalid);
        check(updates.get() == 2 && !HologramAssemblyMask.hidden(x, y, z), "last phase hands terrain back");
        HologramAssemblyMask.clear();
    }

    private static void landingHandoff() {
        Cell low = new Cell(-17, 15, 33, 1, 0, 0, -1, -1, -1);
        Cell high = new Cell(-17, 16, 33, 1, 0, 0, -1, -1, -1);
        long masked = HologramAssemblyLanding.buildSerial();
        try (var first = new HologramAssemblyLanding(java.util.Arrays.asList(low, high))) {
            long firstBuild = HologramAssemblyLanding.buildSerial();
            try (var next = new HologramAssemblyLanding(Collections.singletonList(low))) {
                HologramAssemblyLanding.uploaded(masked, -32, 0, 32);
                check(first.pending() == 3, "an older worker uploaded the still-masked mesh");
                HologramAssemblyLanding.uploaded(firstBuild, -32, 0, 32);
                check(first.pending() == 2 && next.pending() == 1, "overlapping releases wait for their own build");
                HologramAssemblyLanding.realTile(low.x(), low.y(), low.z());
                check(!next.needsTile(low.x(), low.y(), low.z()), "native TESR already drew this frame");
                long installed = HologramAssemblyLanding.uploads();
                HologramAssemblyLanding.uploaded(firstBuild, -32, 0, 32);
                HologramAssemblyLanding.uploaded(masked, -32, 0, 32);
                check(
                    installed == HologramAssemblyLanding.uploads(),
                    "same or stale build does not wake waiting slices");
                for (int frame = 0; frame < 12000; frame++) {
                    HologramAssemblyLanding.beginRenderTick();
                    check(next.pending() == 1 && first.pending() == 2, "unchanged receipts remain independent");
                }
                HologramAssemblyLanding.realTile(low.x() - 1, low.y(), low.z());
                check(!next.needsTile(low.x() - 1, low.y(), low.z()), "new frame can still mark a neighboring TESR");
                check(next.needsTile(low.x(), low.y(), low.z()), "TESR dispatch only acknowledges the current frame");
                HologramAssemblyLanding.uploaded(HologramAssemblyLanding.buildSerial(), -32, 0, 32);
                check(next.pending() == 0, "latest release acknowledged");
            }
            HologramAssemblyLanding.uploaded(firstBuild, -32, 16, 32);
            check(first.pending() == 0, "vertical sections hand off independently");
        }
        for (int round = 0; round < 2; round++) {
            var batch = new java.util.ArrayList<HologramAssemblyLanding>();
            long stale = HologramAssemblyLanding.buildSerial();
            for (int i = 0; i < 2048; i++) {
                var rows = new java.util.ArrayList<Cell>();
                for (int y = 0; y < 4; y++) rows.add(new Cell((i - 300) * 16, y * 16, 0, 1, 0, 0, -1, -1, -1));
                batch.add(new HologramAssemblyLanding(rows));
            }
            check(HologramAssemblyLanding.waitingSections() == 8192, "all native sections own a ticket");
            HologramAssemblyLanding.worldClosed();
            for (int i = 2047; i >= 0; i--) {
                var ticket = batch.get(i);
                int bx = (i - 300) * 16;
                HologramAssemblyLanding.uploaded(stale, bx, 0, 0);
                check(ticket.pending() == 15, "stale batch cannot release any section");
                for (int y = 0; y < 4; y++)
                    HologramAssemblyLanding.uploaded(HologramAssemblyLanding.buildSerial(), bx, y * 16, 0);
                check(ticket.pending() == 0, "exact batch receipt was not released");
                ticket.close();
            }
            check(HologramAssemblyLanding.waitingSections() == 0, "frame drain left a live world section");
            HologramAssemblyLanding.worldClosed();
        }
        try (var reloaded = new HologramAssemblyLanding(Collections.singletonList(high))) {
            check(reloaded.pending() == 2, "clearing blocks does not install the empty terrain result");
            HologramAssemblyLanding.uploaded(HologramAssemblyLanding.buildSerial() - 1, -32, 16, 32);
            check(reloaded.pending() == 2, "an upload from a previous world must not acknowledge a new ticket");
            HologramAssemblyLanding.uploaded(HologramAssemblyLanding.buildSerial(), -32, 16, 32);
            check(reloaded.pending() == 0, "the installed empty terrain result acknowledges the current ticket");
        }
    }

    private static Frame frame(Bounds bounds, Bounds overall) {
        return new Frame(
            new UUID(321, 101),
            0,
            Operation.CUT,
            0,
            1,
            Motion.CRUSH,
            0,
            41,
            81,
            bounds,
            overall,
            bounds.minX() >> 4,
            bounds.minZ() >> 4,
            0,
            Collections.emptyList());
    }

    private static void landingGroundLight(Frame crushFrame, Set<BlockPos> machine) {
        Bounds b = crushFrame.bounds();
        Frame dropFrame = new Frame(
            crushFrame.job(),
            crushFrame.dimension(),
            Operation.BLUEPRINT,
            0,
            1,
            Motion.DROP,
            0,
            41,
            81,
            b,
            b,
            b.minX() >> 4,
            b.minZ() >> 4,
            0,
            Collections.emptyList());
        var scene = new HologramAssemblyField.Occupied() {

            public boolean at(int x, int y, int z) {
                return terrainAt(x, y, z) || isPlannedCell(x, y, z);
            }

            public boolean terrainAt(int x, int y, int z) {
                // An open pit at local (0, 0) and an already-present obstacle at local (4, 4).
                int dx = x - b.minX(), dz = z - b.minZ();
                return y == b.minY() - 1 && (dx != 0 || dz != 0) || y == b.minY() && dx == 4 && dz == 4;
            }

            private boolean isPlannedCell(int x, int y, int z) {
                return machine.contains(new BlockPos(x - b.minX(), y - b.minY(), z - b.minZ()));
            }
        };
        var drop = new HologramAssemblyGeometry(dropFrame, machine, scene);
        var crush = new HologramAssemblyGeometry(crushFrame, machine, scene);
        check(
            drop.receivers.stream()
                .anyMatch(r -> machine.contains(groundCell(r))),
            "airborne destination must receive light inside its future footprint");
        for (var r : drop.receivers) {
            BlockPos tile = groundCell(r);
            check(
                scene.supports(tile.x() + b.minX(), b.minY() - 1, tile.z() + b.minZ())
                    && !scene.terrainAt(tile.x() + b.minX(), b.minY(), tile.z() + b.minZ()),
                "no receiver may be placed over unsupported air or inside real terrain");
        }
        check(
            crush.receivers.stream()
                .noneMatch(r -> machine.contains(groundCell(r))),
            "crush keeps the previous machine-based grounding");
        check(
            drop.floor.stream()
                .map(p -> p.points)
                .collect(java.util.stream.Collectors.toList())
                .equals(
                    crush.floor.stream()
                        .map(p -> p.points)
                        .collect(java.util.stream.Collectors.toList())),
            "the floor paths still route around the original footprint");
    }

    private static BlockPos groundCell(HologramAssemblyGeometry.Receiver r) {
        return new BlockPos(
            (int) r.corner()
                .x(),
            0,
            (int) r.corner()
                .z());
    }

    private static void exteriorGeometry() {
        Bounds bounds = new Bounds(-18, 42, -9, -14, 46, -5);
        Frame frame = frame(bounds, bounds);
        List<BlockPos> west = new ArrayList<>(), east = new ArrayList<>();
        // The closed shell spans the boundary between two watched chunks at world x = -16.
        for (int x = 0; x < 5; x++) for (int y = 0; y < 5; y++) for (int z = 0; z < 5; z++) {
            if (x == 0 || x == 4 || y == 0 || y == 4 || z == 0 || z == 4)
                (x < 2 ? west : east).add(new BlockPos(x, y, z));
        }
        Set<BlockPos> first = new LinkedHashSet<>(west), second = new LinkedHashSet<>(east);
        first.addAll(east);
        second.addAll(west);
        HologramAssemblyField.Occupied air = (x, y, z) -> false;
        HologramAssemblyGeometry a = new HologramAssemblyGeometry(frame, first, air);
        HologramAssemblyGeometry b = new HologramAssemblyGeometry(frame, second, air);
        check(!a.arcs.isEmpty() && !a.electrodes.isEmpty() && !a.walls.isEmpty(), "closed shell has a live exterior");
        check(
            a.floor.isEmpty() && a.runoff.isEmpty() && a.receivers.isEmpty(),
            "empty air cannot receive a ground discharge");
        HologramAssemblyField.Occupied island = (x, y, z) -> y == frame.minY() - 1 && x >= frame.minX() - 3
            && x <= frame.maxX() + 3
            && z >= frame.minZ() - 3
            && z <= frame.maxZ() + 3;
        landingGroundLight(frame, first);
        var grounded = new HologramAssemblyGeometry(frame, first, island);
        check(!grounded.floor.isEmpty() && !grounded.receivers.isEmpty(), "actual platform receives the field");
        for (var paths : java.util.Arrays.asList(grounded.floor, grounded.runoff))
            for (Path path : paths) for (int i = 1; i < path.points.size(); i++) check(
                HologramAssemblyGeometry.clear(
                    path.points.get(i - 1),
                    path.points.get(i),
                    (x, y, z) -> !island.at(x + frame.minX(), y + frame.minY() - 1, z + frame.minZ())),
                "ground channel crossed the platform edge");
        check(
            a.walls.stream()
                .allMatch(w -> w.cap() == 5),
            "sealed cavity has no internal wake faces");
        HologramAssemblyField.Occupied cavity = (x, y, z) -> x > 0 && x < 4 && y > 0 && y < 4 && z > 0 && z < 4;
        for (Path path : a.arcs) for (int i = 1; i < path.points.size(); i++) {
            check(
                HologramAssemblyGeometry.clear(path.points.get(i - 1), path.points.get(i), cavity),
                "exterior arc segment crosses a sealed cavity");
        }
        for (var electrode : a.electrodes) {
            var foot = electrode.foot();
            int x = (int) Math.floor(foot.x() - .25 * HologramAssemblyGeometry.DX[electrode.side()]);
            int z = (int) Math.floor(foot.z() - .25 * HologramAssemblyGeometry.DZ[electrode.side()]);
            check(Math.floor(foot.y()) == 0 && first.contains(new BlockPos(x, 0, z)), "shoe touches a real sole");
        }
        check(a.feet.equals(b.feet) && a.electrodes.equals(b.electrodes), "chunk order changed the grounding");
        check(a.arcs.size() == b.arcs.size(), "chunk order changed exterior path count");
        for (int i = 0; i < a.arcs.size(); i++) {
            Path left = a.arcs.get(i), right = b.arcs.get(i);
            check(
                left.points.equals(right.points) && left.roof == right.roof
                    && left.branch == right.branch
                    && left.seed == right.seed
                    && left.route == right.route,
                "chunk order changed exterior path " + i);
        }

        Bounds deck = new Bounds(-18, 47, -9, -7, 47, -9);
        Frame raised = frame(deck, new Bounds(-18, 42, -9, -7, 50, -9));
        Set<BlockPos> tiles = new LinkedHashSet<>();
        for (int x = 0; x < 12; x++) tiles.add(new BlockPos(x, 0, 0));
        // A different section covers the first five columns while this section hangs above the common floor.
        var floating = new HologramAssemblyGeometry(
            raised,
            tiles,
            (x, y, z) -> x >= -18 && x < -13 && z == -9 && y == 50);
        check(floating.feet.isEmpty() && floating.floor.isEmpty(), "suspended deck must not acquire a shoe");
        check(
            !floating.arcs.isEmpty() && floating.arcs.stream()
                .allMatch(p -> p.roof),
            "deck only energizes its roof");
        check(
            floating.arcs.stream()
                .anyMatch(p -> p.branch == 0),
            "exposed deck has a primary conductor");
        for (Path path : floating.arcs) if (path.branch == 0) {
            var root = path.points.get(0);
            check(root.x() >= 5 && root.x() < 12 && root.y() >= 1, "deck conductor starts on a sky-exposed tile");
        }
    }
}
