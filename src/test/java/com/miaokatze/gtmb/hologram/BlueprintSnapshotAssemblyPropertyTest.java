// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Arrays;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;

/**
 * Property-based guardrails (Wave 1A) for HologramSnapshotAssembly and HologramLibrarySnapshotAssembly:
 * lossless chunked reassembly, 1-bit SHA-256 rejection, supersede/stale/out-of-order rejection,
 * inactivity timeout expiry, and post-completion replay protection.
 */
class BlueprintSnapshotAssemblyPropertyTest {

    private static final long SNAPSHOT_TIMEOUT_NS = 30_000_000_000L;

    @Property(tries = 200)
    void snapshotAssemblyLosslessReassemblyAndReplayProtection(
        @ForAll @LongRange(min = 1L, max = 100_000L) long seq,
        @ForAll @IntRange(min = 0, max = 2) int fullChunks,
        @ForAll @IntRange(min = 1, max = 512) int tailSize,
        @ForAll byte seed,
        @ForAll @LongRange(min = 0L, max = 1_000_000_000L) long baseTime) {
        int total = fullChunks * HologramSnapshotAssembly.CHUNK_BYTES + tailSize;
        byte[] payload = patternedBytes(total, seed);
        HologramSnapshotAssembly assembly = new HologramSnapshotAssembly();

        byte[] assembled = feedSnapshot(assembly, seq, payload, baseTime, 1_000_000L);
        assertNotNull(assembled);
        assertArrayEquals(payload, assembled);

        // Post-completion replay protection: sequence == newest and stale sequence < newest must be rejected.
        byte[] firstChunk = Arrays.copyOfRange(payload, 0, Math.min(HologramSnapshotAssembly.CHUNK_BYTES, total));
        assertNull(assembly.accept(seq, total, 0, firstChunk, baseTime + 10_000_000L));
        assertNull(assembly.accept(seq - 1, total, 0, firstChunk, baseTime + 20_000_000L));

        // A strictly newer sequence succeeds cleanly.
        byte[] nextPayload = patternedBytes(tailSize, (byte) (seed ^ 0x5a));
        byte[] nextAssembled = assembly.accept(seq + 1, nextPayload.length, 0, nextPayload, baseTime + 30_000_000L);
        assertArrayEquals(nextPayload, nextAssembled);
    }

    @Property(tries = 200)
    void snapshotAssemblyRejectsSupersedeOutOfOrderAndTimeout(
        @ForAll @LongRange(min = 1L, max = 100_000L) long seq,
        @ForAll @IntRange(min = 1, max = 512) int tailSize,
        @ForAll byte seed,
        @ForAll @LongRange(min = 0L, max = 1_000_000_000L) long t0,
        @ForAll @LongRange(min = 1L, max = 5_000_000_000L) long extraTimeout) {
        int twoChunkTotal = HologramSnapshotAssembly.CHUNK_BYTES + tailSize;
        byte[] payload = patternedBytes(twoChunkTotal, seed);
        byte[] c0 = Arrays.copyOfRange(payload, 0, HologramSnapshotAssembly.CHUNK_BYTES);
        byte[] c1 = Arrays.copyOfRange(payload, HologramSnapshotAssembly.CHUNK_BYTES, twoChunkTotal);

        // 1. Out-of-order chunk (duplicate index 0 instead of 1) returns null and clears state.
        HologramSnapshotAssembly outOfOrder = new HologramSnapshotAssembly();
        assertNull(outOfOrder.accept(seq, twoChunkTotal, 0, c0, t0));
        assertNull(outOfOrder.accept(seq, twoChunkTotal, 0, c0, t0 + 100L));
        assertNull(outOfOrder.accept(seq, twoChunkTotal, 1, c1, t0 + 200L));

        // 2. Newer sequence starting at index != 0 is rejected; starting at index 0 supersedes cleanly.
        HologramSnapshotAssembly supersede = new HologramSnapshotAssembly();
        assertNull(supersede.accept(seq, twoChunkTotal, 0, c0, t0));
        assertNull(supersede.accept(seq + 1, twoChunkTotal, 1, c1, t0 + 100L));
        byte[] small = patternedBytes(tailSize, (byte) (seed + 1));
        assertArrayEquals(small, supersede.accept(seq + 2, small.length, 0, small, t0 + 200L));

        // 3. Inactivity timeout expiry via accept() and via expire().
        HologramSnapshotAssembly timedOut = new HologramSnapshotAssembly();
        assertNull(timedOut.accept(seq, twoChunkTotal, 0, c0, t0));
        assertNull(timedOut.accept(seq, twoChunkTotal, 1, c1, t0 + SNAPSHOT_TIMEOUT_NS + extraTimeout));

        HologramSnapshotAssembly expired = new HologramSnapshotAssembly();
        assertNull(expired.accept(seq, twoChunkTotal, 0, c0, t0));
        expired.expire(t0 + SNAPSHOT_TIMEOUT_NS + extraTimeout);
        assertNull(expired.accept(seq, twoChunkTotal, 1, c1, t0 + SNAPSHOT_TIMEOUT_NS + extraTimeout + 1L));
    }

    @Property(tries = 200)
    void librarySnapshotAssemblyLosslessReassemblyAndOneBitFlipSha256Rejection(
        @ForAll @LongRange(min = 1L, max = 100_000L) long seq,
        @ForAll @IntRange(min = 0, max = 2) int fullChunks,
        @ForAll @IntRange(min = 1, max = 512) int tailSize,
        @ForAll byte seed,
        @ForAll @IntRange(min = 0, max = 65535) int rawFlipPos,
        @ForAll @IntRange(min = 0, max = 7) int flipBit,
        @ForAll @LongRange(min = 0L, max = 1_000_000_000L) long baseTime) {
        int total = fullChunks * HologramLibraryProtocol.CHUNK_BYTES + tailSize;
        byte[] payload = patternedBytes(total, seed);
        byte[] hash = HologramLibraryProtocol.digest().digest(payload);

        HologramLibrarySnapshotAssembly assembly = new HologramLibrarySnapshotAssembly();
        byte[] assembled = feedLibrary(assembly, seq, payload, hash, baseTime, 1_000_000L);
        assertNotNull(assembled);
        assertArrayEquals(payload, assembled);

        // Post-completion replay protection: sequence == newest and stale sequence < newest must be rejected.
        byte[] firstChunk = Arrays.copyOfRange(payload, 0, Math.min(HologramLibraryProtocol.CHUNK_BYTES, total));
        assertNull(assembly.accept(seq, total, 0, firstChunk, hash, baseTime + 10_000_000L));
        assertNull(assembly.accept(seq - 1, total, 0, firstChunk, hash, baseTime + 20_000_000L));

        // 1-bit flip in payload must be rejected by SHA-256 verification.
        byte[] corrupted = payload.clone();
        int flipPos = Math.floorMod(rawFlipPos, total);
        corrupted[flipPos] = (byte) (corrupted[flipPos] ^ (1 << flipBit));
        assertNull(feedLibrary(assembly, seq + 1, corrupted, hash, baseTime + 30_000_000L, 1_000_000L));

        // 1-bit flip in expected hash must also be rejected.
        byte[] badHash = hash.clone();
        badHash[flipPos % 32] = (byte) (badHash[flipPos % 32] ^ (1 << flipBit));
        assertNull(feedLibrary(assembly, seq + 2, payload, badHash, baseTime + 40_000_000L, 1_000_000L));
    }

    @Property(tries = 200)
    void librarySnapshotAssemblyRejectsStaleSupersedeOutOfOrderAndTimeout(
        @ForAll @LongRange(min = 1L, max = 100_000L) long seq,
        @ForAll @IntRange(min = 1, max = 512) int tailSize,
        @ForAll byte seed,
        @ForAll @LongRange(min = 0L, max = 1_000_000_000L) long t0,
        @ForAll @LongRange(min = 1L, max = 5_000_000_000L) long extraTimeout) {
        int twoChunkTotal = HologramLibraryProtocol.CHUNK_BYTES + tailSize;
        byte[] payload = patternedBytes(twoChunkTotal, seed);
        byte[] hash = HologramLibraryProtocol.digest().digest(payload);
        byte[] c0 = Arrays.copyOfRange(payload, 0, HologramLibraryProtocol.CHUNK_BYTES);
        byte[] c1 = Arrays.copyOfRange(payload, HologramLibraryProtocol.CHUNK_BYTES, twoChunkTotal);

        // 1. Out-of-order chunk clears active transfer.
        HologramLibrarySnapshotAssembly outOfOrder = new HologramLibrarySnapshotAssembly();
        assertNull(outOfOrder.accept(seq, twoChunkTotal, 0, c0, hash, t0));
        assertNull(outOfOrder.accept(seq, twoChunkTotal, 0, c0, hash, t0 + 100L));
        assertNull(outOfOrder.accept(seq, twoChunkTotal, 1, c1, hash, t0 + 200L));

        // 2. Explicit supersede() cancels in-flight transfer and blocks seq <= superseded.
        HologramLibrarySnapshotAssembly superseded = new HologramLibrarySnapshotAssembly();
        assertNull(superseded.accept(seq, twoChunkTotal, 0, c0, hash, t0));
        superseded.supersede(seq + 1);
        assertNull(superseded.accept(seq, twoChunkTotal, 1, c1, hash, t0 + 100L));
        assertNull(superseded.accept(seq + 1, twoChunkTotal, 0, c0, hash, t0 + 200L));
        // Strictly newer sequence after supersede completes cleanly.
        assertArrayEquals(payload, feedLibrary(superseded, seq + 2, payload, hash, t0 + 300L, 100L));

        // 3. Inactivity timeout expiry rejects late chunk.
        HologramLibrarySnapshotAssembly timedOut = new HologramLibrarySnapshotAssembly();
        assertNull(timedOut.accept(seq, twoChunkTotal, 0, c0, hash, t0));
        assertNull(
            timedOut.accept(
                seq,
                twoChunkTotal,
                1,
                c1,
                hash,
                t0 + HologramLibraryProtocol.TIMEOUT_NANOS + extraTimeout));
    }

    private static byte[] feedSnapshot(HologramSnapshotAssembly assembly, long seq, byte[] payload, long t0,
        long stepNs) {
        int total = payload.length;
        int chunkSize = HologramSnapshotAssembly.CHUNK_BYTES;
        int count = (total - 1) / chunkSize + 1;
        byte[] result = null;
        for (int i = 0; i < count; i++) {
            int start = i * chunkSize;
            int end = Math.min(total, start + chunkSize);
            byte[] slice = Arrays.copyOfRange(payload, start, end);
            byte[] out = assembly.accept(seq, total, i, slice, t0 + i * stepNs);
            if (i < count - 1) {
                assertNull(out);
            } else {
                result = out;
            }
        }
        return result;
    }

    private static byte[] feedLibrary(HologramLibrarySnapshotAssembly assembly, long seq, byte[] payload, byte[] hash,
        long t0, long stepNs) {
        int total = payload.length;
        int chunkSize = HologramLibraryProtocol.CHUNK_BYTES;
        int count = (total - 1) / chunkSize + 1;
        byte[] result = null;
        for (int i = 0; i < count; i++) {
            int start = i * chunkSize;
            int end = Math.min(total, start + chunkSize);
            byte[] slice = Arrays.copyOfRange(payload, start, end);
            byte[] out = assembly.accept(seq, total, i, slice, hash, t0 + i * stepNs);
            if (i < count - 1) {
                assertNull(out);
            } else {
                result = out;
            }
        }
        return result;
    }

    private static byte[] patternedBytes(int size, byte seed) {
        byte[] data = new byte[size];
        Arrays.fill(data, seed);
        if (size > 0) data[0] = (byte) (seed ^ 0x13);
        if (size > 1) data[size / 2] = (byte) (seed ^ 0x5c);
        if (size > 2) data[size - 1] = (byte) (seed ^ 0xa7);
        return data;
    }
}
