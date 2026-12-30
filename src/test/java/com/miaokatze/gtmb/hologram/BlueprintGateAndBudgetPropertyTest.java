// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;

/**
 * Property-based guardrails (Wave 1A) for HologramRequestGate lease conservation and generation fencing,
 * HologramPlanBudget monotonic cap/timeout, and HologramWorkBudget tickNanos clamping under clock skew.
 */
class BlueprintGateAndBudgetPropertyTest {

    @Property(tries = 200)
    void requestGateConservesLeasesEnforcesCapsAndIsIdempotentOnDoubleClose(
        @ForAll @IntRange(min = 1, max = 5) int perOwner, @ForAll @IntRange(min = 1, max = 14) int maximum,
        @ForAll("gateOps") List<int[]> ops) {
        HologramRequestGate gate = new HologramRequestGate(perOwner, maximum);
        Object[] owners = new Object[] { new Object(), new Object(), new Object(), new Object() };
        int[] ownerCounts = new int[owners.length];
        List<HologramRequestGate.Lease> activeLeases = new ArrayList<>();
        List<Integer> leaseOwners = new ArrayList<>();
        int expectedGlobal = 0;

        for (int[] op : ops) {
            int kind = op[0];
            int idx = op[1];
            if (kind == 0) {
                // Acquire for owner
                int ownerIdx = idx % owners.length;
                boolean shouldSucceed = ownerCounts[ownerIdx] < perOwner && expectedGlobal < maximum;
                HologramRequestGate.Lease lease = gate.acquire(owners[ownerIdx]);
                if (shouldSucceed) {
                    assertNotNull(lease);
                    assertTrue(lease.active());
                    ownerCounts[ownerIdx]++;
                    expectedGlobal++;
                    activeLeases.add(lease);
                    leaseOwners.add(ownerIdx);
                } else {
                    assertNull(lease);
                }
            } else if (kind == 1 && !activeLeases.isEmpty()) {
                // Close an active lease twice to verify idempotency
                int pos = idx % activeLeases.size();
                HologramRequestGate.Lease lease = activeLeases.remove(pos);
                int ownerIdx = leaseOwners.remove(pos);
                assertTrue(lease.active());
                lease.close();
                assertFalse(lease.active());
                ownerCounts[ownerIdx]--;
                expectedGlobal--;
                assertEquals(expectedGlobal, gate.size());
                // Second close must be a complete no-op
                lease.close();
                assertFalse(lease.active());
                assertEquals(expectedGlobal, gate.size());
            } else if (kind == 2) {
                // Clear resets active counts and invalidates all outstanding leases
                gate.clear();
                for (HologramRequestGate.Lease stale : activeLeases) {
                    assertFalse(stale.active());
                }
                activeLeases.clear();
                leaseOwners.clear();
                for (int i = 0; i < ownerCounts.length; i++) ownerCounts[i] = 0;
                expectedGlobal = 0;
            }
            assertTrue(gate.size() >= 0 && gate.size() <= maximum);
            assertEquals(expectedGlobal, gate.size());
        }

        // Clean up remaining leases and verify conservation back to zero
        for (HologramRequestGate.Lease lease : activeLeases) {
            lease.close();
            lease.close();
        }
        assertEquals(0, gate.size());
    }

    @Property(tries = 200)
    void requestGateGenerationFencingBlocksStaleCloseAfterClear(@ForAll @IntRange(min = 1, max = 4) int perOwner,
        @ForAll @IntRange(min = 1, max = 10) int gen0Count, @ForAll @IntRange(min = 1, max = 10) int gen1Count) {
        int maximum = Math.max(gen0Count, gen1Count) + 2;
        HologramRequestGate gate = new HologramRequestGate(perOwner, maximum);
        Object[] owners = new Object[] { new Object(), new Object(), new Object() };

        List<HologramRequestGate.Lease> gen0 = new ArrayList<>();
        for (int i = 0; i < gen0Count; i++) {
            HologramRequestGate.Lease lease = gate.acquire(owners[i % owners.length]);
            if (lease != null) gen0.add(lease);
        }
        assertEquals(gen0.size(), gate.size());

        gate.clear();
        assertEquals(0, gate.size());
        for (HologramRequestGate.Lease stale : gen0) {
            assertFalse(stale.active());
        }

        List<HologramRequestGate.Lease> gen1 = new ArrayList<>();
        for (int i = 0; i < gen1Count; i++) {
            HologramRequestGate.Lease lease = gate.acquire(owners[i % owners.length]);
            if (lease != null) gen1.add(lease);
        }
        assertEquals(gen1.size(), gate.size());

        // Closing stale gen-0 leases (even repeatedly) must never decrement gen-1 count or deactivate gen-1 leases.
        for (HologramRequestGate.Lease stale : gen0) {
            stale.close();
            stale.close();
        }
        assertEquals(gen1.size(), gate.size());
        for (HologramRequestGate.Lease live : gen1) {
            assertTrue(live.active());
        }

        for (HologramRequestGate.Lease live : gen1) {
            live.close();
        }
        assertEquals(0, gate.size());
    }

    @Property(tries = 200)
    void planBudgetIsMonotonicAndStopsOnLimitOrTimeout(@ForAll @IntRange(min = -5, max = 32) int rawLimit,
        @ForAll @LongRange(min = -50L, max = 2000L) long rawNanos,
        @ForAll @LongRange(min = -1_000_000L, max = 1_000_000L) long startTime,
        @ForAll("stepDelays") List<Long> delays) {
        AtomicLong clock = new AtomicLong(startTime);
        HologramPlanBudget budget = new HologramPlanBudget(rawLimit, rawNanos, clock::get);
        int effectiveLimit = Math.max(0, rawLimit);
        long effectiveNanos = Math.max(0L, rawNanos);

        assertEquals(0, budget.used());
        int prevUsed = 0;
        boolean exhausted = false;

        for (long step : delays) {
            long now = clock.addAndGet(step);
            long elapsed = now - startTime;
            boolean expected = prevUsed < effectiveLimit && elapsed < effectiveNanos;
            boolean taken = budget.take();
            assertEquals(expected, taken);

            int afterUsed = budget.used();
            assertTrue(afterUsed >= prevUsed);
            assertTrue(afterUsed <= effectiveLimit);
            assertEquals(expected ? prevUsed + 1 : prevUsed, afterUsed);

            if (exhausted) {
                assertFalse(taken);
            }
            if (!taken) {
                exhausted = true;
            }
            prevUsed = afterUsed;
        }
    }

    @Property(tries = 200)
    void workBudgetTickNanosClampsWithinBoundsIncludingClockSkew(
        @ForAll @LongRange(min = -1_000_000_000_000L, max = 1_000_000_000_000L) long started,
        @ForAll @LongRange(min = -100_000_000L, max = 100_000_000L) long deltaA,
        @ForAll @LongRange(min = -100_000_000L, max = 100_000_000L) long deltaB) {
        long nowA = started + deltaA;
        long resultA = HologramWorkBudget.tickNanos(started, nowA);

        assertTrue(resultA >= HologramWorkBudget.MIN_PROGRESS_NANOS);
        assertTrue(resultA <= HologramWorkBudget.TICK_WORK_TARGET_NANOS);

        if (deltaA <= 0L) {
            // Clock skew (now < started) or zero elapsed keeps full target budget.
            assertEquals(HologramWorkBudget.TICK_WORK_TARGET_NANOS, resultA);
        } else if (deltaA >= HologramWorkBudget.TICK_WORK_TARGET_NANOS - HologramWorkBudget.MIN_PROGRESS_NANOS) {
            assertEquals(HologramWorkBudget.MIN_PROGRESS_NANOS, resultA);
        } else {
            assertEquals(HologramWorkBudget.TICK_WORK_TARGET_NANOS - deltaA, resultA);
        }

        // Monotonicity: larger elapsed time never yields a larger remaining tick budget.
        long lo = Math.min(deltaA, deltaB);
        long hi = Math.max(deltaA, deltaB);
        assertTrue(
            HologramWorkBudget.tickNanos(started, started + lo) >= HologramWorkBudget.tickNanos(started, started + hi));
    }

    @Provide
    Arbitrary<List<int[]>> gateOps() {
        Arbitrary<int[]> op = Combinators
            .combine(
                Arbitraries.frequencyOf(
                    net.jqwik.api.Tuple.of(5, Arbitraries.just(0)),
                    net.jqwik.api.Tuple.of(4, Arbitraries.just(1)),
                    net.jqwik.api.Tuple.of(1, Arbitraries.just(2))),
                Arbitraries.integers()
                    .between(0, 31))
            .as((kind, idx) -> new int[] { kind, idx });
        return op.list()
            .ofMinSize(1)
            .ofMaxSize(32);
    }

    @Provide
    Arbitrary<List<Long>> stepDelays() {
        return Arbitraries.longs()
            .between(0L, 250L)
            .list()
            .ofMinSize(1)
            .ofMaxSize(40);
    }
}
