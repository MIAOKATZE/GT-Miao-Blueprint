// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import com.miaokatze.gtmb.hologram.HologramAssemblyLayout.Change;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Cell;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Frame;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Motion;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Operation;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;

public final class HologramAssemblyWireRegression {

    private static final UUID JOB = UUID.fromString("00000000-0000-4000-8000-abcdef012345");

    public static void main(String[] args) {
        com.miaokatze.gtmb.client.hologram.HologramAssemblyClientRegression.run();
        check(
            HologramAssemblyLayout.origin(101, 100, 102L, java.util.Arrays.asList(102L, -1L)) == 110,
            "ready operator blocked by suspended observer");
        check(
            HologramAssemblyLayout.origin(219, 100, -1L, java.util.Arrays.asList(-1L, 215L)) == 0,
            "operator still warming");
        check(
            HologramAssemblyLayout.origin(219, 100, null, Collections.singletonList(-1L)) == 0,
            "absent operator keeps observer warmup");
        check(
            HologramAssemblyLayout.origin(220, 100, 0L, java.util.Arrays.asList(0L, -1L, 600L)) == 248,
            "timeout and skew cap when operator opted out");
        check(
            HologramAssemblyLayout.origin(101, 100, null, Collections.emptyList()) == 109,
            "empty room has no barrier");
        System.out.println("ASSEMBLY_OPERATOR_CLOCK 5");
        netChanges();
        Set<UUID> visual = new HashSet<>();
        for (int actor = 0; actor < 2; actor++)
            for (int generation = 1; generation <= 12; generation++) for (int dimension : new int[] { -9, 0, 1 })
                for (var operation : new Operation[] { Operation.STRUCTURE, Operation.BLUEPRINT }) {
                    UUID peer = new UUID(93, actor);
                    var id = HologramAssemblyWire.visualJob(peer, JOB, generation, dimension, operation);
                    check(
                        !id.equals(JOB) && visual.add(id),
                        "late generation, actor and dimension cannot claim a new show");
                    check(
                        id.equals(HologramAssemblyWire.visualJob(peer, JOB, generation, dimension, operation)),
                        "same admission, same key");
                }
        check(JOB.equals(HologramAssemblyWire.visualJob(JOB, JOB, 0, 1, Operation.BLUEPRINT)), "unbound fallback");
        check(
            JOB.equals(HologramAssemblyWire.visualJob(JOB, JOB, 7, 1, Operation.REPLACE)),
            "replacement remains authoritative");
        System.out.println("ASSEMBLY_VISUAL_KEYS " + visual.size());
        for (int count : new int[] { 1, 4612, 4613, 7441, 16384, 16385, 160544 }) {
            List<Change> changes = shape(count, false);
            List<Frame> frames = build(changes);
            var contacts = frames.get(0)
                .contacts();
            check(!contacts.isEmpty() && contacts.size() <= 12, "physical terminals");
            Set<Cell> unique = new HashSet<>();
            Set<String> parts = new HashSet<>();
            for (Frame f : frames) {
                check(
                    f.groups() == 1 && f.group() == 0
                        && f.bounds()
                            .equals(f.overall())
                        && f.motion() == Motion.DROP
                        && f.operation() == Operation.BLUEPRINT,
                    "identity");
                check(
                    f.cells()
                        .size() <= 512
                        && !f.cells()
                            .isEmpty(),
                    "bounded pages");
                check(
                    f.startTick() == 0 && f.contactTick() - f.startTick() == 28 && f.endTick() - f.contactTick() == 56,
                    "drop clock");
                check(parts.add(f.group() + "/" + f.chunkX() + "/" + f.chunkZ() + "/" + f.part()), "unique page");
                check(
                    f.part() == 0 ? f.contacts()
                        .equals(contacts)
                        : f.contacts()
                            .isEmpty(),
                    "every watched column can recover the same job terminals");
                roundTrip(f);
                for (Cell c : f.cells()) {
                    check(c.x() >> 4 == f.chunkX() && c.z() >> 4 == f.chunkZ(), "watched chunk only");
                    check(
                        f.bounds()
                            .contains(c.x(), c.y(), c.z()) && unique.add(c),
                        "spatial bounds and no duplicate cells");
                }
            }
            check(unique.size() == count, "all changes covered");
            if (count == 7441) {
                Map<Integer, Integer> original = membership(frames, false);
                Collections.shuffle(changes, new Random(191));
                var shuffled = build(changes);
                check(original.equals(membership(shuffled, false)), "input order");
                check(
                    contacts.equals(
                        shuffled.get(0)
                            .contacts()),
                    "terminal order");
                check(original.equals(membership(build(shape(count, true)), true)), "local facing");
            }
            System.out.println(count + " cells, one impact, " + frames.size() + " network pages");
        }
        var dense = new ArrayList<Change>(65536);
        for (int n = 0; n < 65536; n++) {
            var c = new Cell(n & 15, n >>> 8, n >>> 4 & 15, 5, 0, 0, -1, -1, -1);
            dense.add(new Change(c, c.air()));
        }
        var pages = HologramAssemblyLayout.build(JOB, -1, Operation.AREA_DEMOLISH, dense);
        check(pages.size() == 128, "whole column");
        for (int i = 0; i < pages.size(); i++) {
            Frame f = pages.get(i);
            check(
                f.part() == i && f.groups() == 1
                    && f.group() == 0
                    && f.motion() == Motion.CRUSH
                    && f.startTick() == 0
                    && f.contactTick() == 47,
                "one simultaneous demolition");
            roundTrip(f);
        }
        Cell old = new Cell(-1, 42, 31, 5, 7, 123, 4, 15, 63), added = new Cell(-1, 42, 31, 8, 10, 0, -1, -1, -1);
        List<Frame> replaced = HologramAssemblyLayout
            .build(JOB, -9, Operation.REPLACE, Collections.singleton(new Change(old, added)));
        check(
            replaced.size() == 2 && replaced.get(0)
                .motion() == Motion.CRUSH
                && replaced.get(1)
                    .motion() == Motion.DROP,
            "old then new");
        Frame removed = replaced.get(0);
        check(
            removed.endTick() == removed.contactTick() + 40 && removed.contactTick() == removed.startTick() + 47
                && replaced.get(1)
                    .startTick() == removed.startTick() + 50,
            "replacement clocks");
        check(
            removed.cells()
                .get(0)
                .equals(old)
                && replaced.get(1)
                    .cells()
                    .get(0)
                    .equals(added),
            "both appearances");
        var partial = HologramAssemblyLayout
            .build(JOB, -9, Operation.REPLACE, Collections.singleton(new Change(old, old.air())));
        check(
            partial.size() == 1 && partial.get(0)
                .motion() == Motion.CRUSH,
            "removed only");
        check(build(Collections.emptyList()).isEmpty(), "empty");
        roundTrip(removed);
        var preview = new HologramAssemblyWire.FramePacket(removed);
        preview.preview = true;
        var prepared = Unpooled.buffer();
        preview.toBytes(prepared);
        var restored = new HologramAssemblyWire.FramePacket();
        restored.fromBytes(prepared);
        check(restored.preview && removed.equals(restored.value), "cold preview carries exactly the native fragment");
        prepared.release();
        var shifted = removed.shifted(JOB, -9, 900);
        check(
            shifted.cells() == removed.cells() && shifted.contacts() == removed.contacts()
                && shifted.contactTick() == removed.contactTick() + 900,
            "common clock consumes retained geometry");
        for (long tick : new long[] { -2, -1, 1024 }) {
            var clock = new HologramAssemblyWire.Clock(JOB, -9, tick);
            var wire = Unpooled.buffer();
            new HologramAssemblyWire.ClockPacket(clock).toBytes(wire);
            check(wire.readableBytes() == 29, "clock contains no second geometry payload");
            var decoded = new HologramAssemblyWire.ClockPacket();
            decoded.fromBytes(wire);
            check(clock.equals(decoded.value), "preparation fence, cancellation and common start round-trip");
            wire.release();
        }
        var oldSkin = new Cell(-1, 42, 31, 5, 7, 123, 4, 15, 63, 187);
        var newSkin = new Cell(-1, 42, 31, 5, 7, 123, 4, 15, 63, 14763);
        check(!oldSkin.equals(newSkin), "skin-only change survives net-change coalescing");
        var skinChange = HologramAssemblyLayout
            .build(JOB, 0, Operation.REPLACE, Collections.singleton(new Change(oldSkin, newSkin)));
        roundTrip(skinChange.get(0));
        roundTrip(skinChange.get(1));
        ByteBuf maskBuf = Unpooled.buffer();
        var mask = new HologramAssemblyWire.Mask(JOB, -1, 731, -1, 1, false, Arrays.asList(old, old.air()));
        new HologramAssemblyWire.MaskPacket(mask).toBytes(maskBuf);
        var maskReply = new HologramAssemblyWire.MaskPacket();
        maskReply.fromBytes(maskBuf);
        check(mask.equals(maskReply.value), "mask round trip");
        maskBuf.release();
        List<Cell> emptyArea = new ArrayList<>(512);
        for (int i = 0; i < 512; i++) emptyArea.add(new Cell(i & 15, i >>> 8, i >>> 4 & 15, 0, 0, 0, -1, -1, -1));
        var compact = Unpooled.buffer();
        new HologramAssemblyWire.MaskPacket(new HologramAssemblyWire.Mask(JOB, 0, 0, 0, 0, false, emptyArea))
            .toBytes(compact);
        check(compact.readableBytes() < 1080, "shared appearance for 512 empty cells");
        compact.release();
        ByteBuf invalid = Unpooled.buffer();
        new HologramAssemblyWire.FramePacket(removed).toBytes(invalid);
        invalid.writeByte(0);
        try {
            new HologramAssemblyWire.FramePacket().fromBytes(invalid);
            throw new AssertionError("trailing data");
        } catch (IllegalArgumentException rejected) {
            check(
                rejected.getMessage()
                    .contains("cells"),
                "framing rejection");
        } finally {
            invalid.release();
        }
    }

    private static List<Change> shape(int count, boolean east) {
        List<Change> cells = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int x = i % 64 - 36, z = (i / 64) % 32 - 18, y = i / 2048;
            var c = new Cell(east ? z : x, y, east ? -x : z, 5, i & 15, 0, -1, -1, -1);
            cells.add(new Change(c.air(), c));
        }
        return cells;
    }

    private static List<Frame> build(List<Change> rows) {
        return HologramAssemblyLayout.build(JOB, -1, Operation.BLUEPRINT, rows);
    }

    private static Map<Integer, Integer> membership(List<Frame> frames, boolean east) {
        Map<Integer, Integer> result = new HashMap<>();
        for (Frame f : frames) for (Cell c : f.cells()) {
            int x = east ? -c.z() : c.x(), z = east ? c.x() : c.z();
            result.put(x + 36 + (z + 18) * 64 + c.y() * 2048, f.group());
        }
        return result;
    }

    private static void netChanges() {
        Cell a = new Cell(-17, 64, 16, 1, 0, 0, -1, -1, -1);
        Cell b = a.air(), c = new Cell(-17, 64, 16, 3, 0, 0, -1, -1, -1);
        for (Cell last : new Cell[] { a, c }) {
            var hold = new ArrayList<Cell>();
            var release = new ArrayList<Cell>();
            var edits = new HologramAssemblyLayout.Changes(hold::add);
            edits.changed(a, b);
            edits.changed(b, last);
            var result = edits.freeze(release::add);
            check(hold.equals(Collections.singletonList(a)), "one preimage");
            if (last == a) check(result.isEmpty() && release.equals(hold), "A-B-A releases exactly once");
            else check(result.size() == 1 && result.contains(new Change(a, c)) && release.isEmpty(), "A-B-C keeps A-C");
        }
    }

    private static void roundTrip(Frame frame) {
        var bytes = Unpooled.buffer();
        new HologramAssemblyWire.FramePacket(frame).toBytes(bytes);
        check(bytes.readableBytes() <= 7800, "wire bound");
        var decoded = new HologramAssemblyWire.FramePacket();
        decoded.fromBytes(bytes);
        check(frame.equals(decoded.value) && !bytes.isReadable(), "wire round trip");
        bytes.release();
    }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError(what);
    }
}
