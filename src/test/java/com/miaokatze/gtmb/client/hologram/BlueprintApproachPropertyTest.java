// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;
import net.jqwik.api.constraints.Size;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.chunk.NibbleArray;

import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Cell;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Command;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Key;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Phase;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Reply;

class BlueprintApproachPropertyTest {

    @Property(tries = 360)
    void formedDisplayOnlyIgnoresPublicationIdentity(@ForAll int x, @ForAll int z,
        @ForAll @IntRange(min = 1, max = 6) int sectors, @ForAll @IntRange(min = 1, max = 500) int revision) {
        NBTTagCompound source = new NBTTagCompound();
        source.setBoolean(HologramStockNativeWire.CACHED_FORMATION_PARAMETERS, true);
        source.setLong(HologramStockNativeWire.FORMATION_REVISION, revision);
        source.setInteger("main", 1);
        NBTTagCompound channels = new NBTTagCompound();
        channels.setInteger("ore_center_sectors", sectors);
        source.setTag("channels", channels);
        source.setInteger("x", x);
        source.setInteger("z", z);
        assertTrue(HologramFormedPresentation.eligible(source));
        var original = HologramFormedPresentation.inputs(source);
        for (String key : new String[] { "session", "generation", "status" }) source.setString(key, "new");
        assertEquals(original, HologramFormedPresentation.inputs(source));
        for (String key : new String[] { "x", "z", "side", "facing", "main", "dimension", "nativeFormationRevision" }) {
            var other = (NBTTagCompound) source.copy();
            other.setInteger(key, source.getInteger(key) + 1);
            assertTrue(!original.equals(HologramFormedPresentation.inputs(other)));
        }
        channels.setInteger("ore_center_sectors", sectors % 6 + 1);
        assertTrue(!original.equals(HologramFormedPresentation.inputs(source)));
        for (String key : new String[] { HologramStockNativeWire.CACHED_FORMATION_PARAMETERS,
            HologramStockNativeWire.FORMATION_REVISION, "main" }) {
            var other = (NBTTagCompound) source.copy();
            other.removeTag(key);
            assertTrue(!HologramFormedPresentation.eligible(other));
        }
        source.setBoolean(HologramStockNativeWire.FORMED_READ_ONLY, true);
        assertTrue(!HologramFormedPresentation.eligible(source));
    }

    @Property(tries = 300)
    void handoffNeverReversesOrTakesTheContactTick(@ForAll @LongRange(min = 0, max = 35000000000L) long delay,
        @ForAll @IntRange(min = 1, max = 28000) int left, @ForAll @IntRange(min = 0, max = 28000) int step) {
        double advanced = HologramAssemblyApproach.prefix(delay);
        assertTrue(advanced >= 0 && advanced < 24);
        if (delay <= 1000000000L) assertEquals(delay / 50000000., advanced);
        double start = -left / 1000.;
        assertEquals(
            Math.max(start, -28 + advanced),
            HologramAssemblyApproach.reconnect(start, advanced, start),
            1e-10);
        double age = -Math.min(left, step) / 1000.;
        double actual = HologramAssemblyApproach.reconnect(age, advanced, start);
        if (step > 0) assertTrue(actual < 0);
        assertTrue(actual >= age);
        assertTrue(actual < HologramAssemblyApproach.reconnect(age + .001, advanced, start));
        assertEquals(0.0, HologramAssemblyApproach.reconnect(0, advanced, start));
    }

    @Property(tries = 256)
    void pendingClearsOnlyOnInstalledPostReleaseBuild(@ForAll @IntRange(min = -65, max = 65) int x,
        @ForAll @IntRange(min = -65, max = 65) int z, @ForAll @IntRange(min = 0, max = 255) int y,
        @ForAll @Size(min = 1, max = 40) List<@IntRange(min = 0, max = 11) Integer> events) {
        int other = y ^ 128;
        var c = new Cell(x, y, z, 1, 0, 0, -1, -1, -1);
        var d = new Cell(x, other, z, 1, 0, 0, -1, -1, -1);
        long stale = HologramAssemblyLanding.buildSerial();
        try (var first = new HologramAssemblyLanding(Arrays.asList(c, d, c))) {
            long middle = HologramAssemblyLanding.buildSerial();
            try (var second = new HologramAssemblyLanding(Collections.singletonList(c))) {
                long latest = HologramAssemblyLanding.buildSerial();
                int local = 1 << (y >> 4), remote = 1 << (other >> 4);
                int a = local | remote, b = local;
                for (int e : events) {
                    int shift = e % 2 == 0 ? 0 : 16;
                    boolean high = e % 4 >= 2;
                    long ticket = e < 4 ? stale : e < 8 ? middle : latest;
                    HologramAssemblyLanding.uploaded(ticket, (x & ~15) + shift, (high ? other : y) & ~15, z & ~15);
                    if (shift == 0 && e >= 4) a &= ~(high ? remote : local);
                    if (shift == 0 && !high && e >= 8) b = 0;
                    assertEquals(a, first.pending());
                    assertEquals(b, second.pending());
                }
                HologramAssemblyLanding.uploaded(latest, x, y, z);
                HologramAssemblyLanding.uploaded(latest, x, other, z);
                assertEquals(0, first.pending());
                assertEquals(0, second.pending());
            }
        }
    }

    @Property(tries = 256)
    void nativeNibblePairSurvivesSectionAndColumnEdges(@ForAll @IntRange(min = -33, max = 33) int x,
        @ForAll @IntRange(min = 0, max = 255) int y, @ForAll @IntRange(min = -33, max = 33) int z,
        @ForAll @IntRange(min = 0, max = 15) int low, @ForAll @IntRange(min = 0, max = 15) int high) {
        var n = new NibbleArray(4096, 4);
        int pair = x & 14;
        n.set(pair, y & 15, z & 15, low);
        n.set(pair + 1, y & 15, z & 15, high);
        int index = HologramAssemblyMask.index(x, y, z);
        assertEquals(n.get(x & 15, y & 15, z & 15), HologramAssemblyLight.nibble(n.data, index, 0));
        assertEquals(n.get((x & 15) ^ 1, y & 15, z & 15), HologramAssemblyLight.nibble(n.data, index ^ 1, 0));
        assertEquals(15, HologramAssemblyLight.nibble(null, index, 15));
        assertEquals(0, HologramAssemblyLight.nibble(null, index, 0));
    }

    @Property(tries = 200)
    void claimsAreExactlyTheUnexpiredLatestLeaseForEachChunk(
        @ForAll @Size(min = 1, max = 60) List<@IntRange(min = 0, max = 63) Integer> ops) {
        var actual = new HologramAssemblyAnimation.Claims<Integer>();
        Map<Integer, Long> expected = new HashMap<>();
        long tick = 0;
        for (int op : ops) {
            int key = op % 8;
            if (op < 40) {
                long until = tick + 1 + op / 8;
                actual.keep(key, until);
                expected.merge(key, until, Math::max);
            } else if (op < 48) {
                actual.byChunk.remove(key);
                expected.remove(key);
            } else if (op < 62) tick += 1 + (op - 48) % 4;
            else {
                actual.clear();
                expected.clear();
            }
            long now = tick;
            actual.expire(now);
            expected.values()
                .removeIf(deadline -> deadline <= now);
            assertEquals(expected.keySet(), actual.byChunk.keySet());
        }
        actual.expire(tick + 6);
        assertTrue(actual.byChunk.isEmpty());
    }

    @Property(tries = 200)
    void detachedAcceptedIntentDoesNotCrossReconnectOrGeneration(
        @ForAll @Size(min = 1, max = 24) List<@IntRange(min = 0, max = 10) Integer> actions) {
        var commands = new ArrayList<Command>();
        var flow = HologramStockNativeClientRegression.flow(commands, true);
        var context = new HologramClientStockNative.Context(new Object(), new Object(), new Object(), -7);
        int[] started = { 0 };
        var terminals = new ArrayList<Reply>();
        var owner = new HologramClientStockNative.Owner(
            new Object(),
            () -> true,
            () -> false,
            s -> {},
            terminals::add,
            () -> true,
            () -> started[0]++);
        var intent = HologramStockNativeClientRegression.flowIntent(7);
        var key = intent.key();
        assertTrue(flow.submit(intent, context, owner, 0));
        boolean accepted = false, done = false, retired = false;
        int now = 1;
        for (int a : actions) {
            if (a == 0) flow.close(owner.view(), context);
            else if (a == 1 || a == 2) {
                flow.receive(
                    new Reply(key, a == 1 ? Phase.ACCEPTED : Phase.ACTIVE, a == 1 ? 0 : 1, ""),
                    context.handler(),
                    context,
                    now);
                if (!done && !retired) accepted = true;
            } else if (a == 3) {
                flow.receive(new Reply(key, Phase.STOPPED, 1, "cancelled"), context.handler(), context, now);
                if (!retired) done = true;
            } else if (a == 4) {
                flow.receive(
                    new Reply(new Key(key.request(), 6), Phase.ACTIVE, 1, ""),
                    context.handler(),
                    context,
                    now);
            } else if (a == 5) {
                flow.receive(new Reply(key, Phase.ACTIVE, 1, ""), new Object(), context, now);
            } else if (a == 6) flow.receive(new Reply(key, Phase.CAPABLE, 0, ""), context.handler(), context, now);
            else {
                var changed = new HologramClientStockNative.Context(
                    a == 7 ? new Object() : context.handler(),
                    a == 8 ? new Object() : context.world(),
                    a == 9 ? new Object() : context.player(),
                    a == 10 ? 3 : context.dimension());
                flow.receive(new Reply(key, Phase.ACTIVE, 1, ""), changed.handler(), changed, now);
                retired = true;
            }
            now++;
            assertEquals(accepted ? 1 : 0, started[0]);
            assertEquals(done ? 1 : 0, terminals.size());
            assertEquals(!done && !retired, flow.pendingHere(context));
            assertEquals(Collections.singletonList(Command.BEGIN), commands);
        }
    }
}
