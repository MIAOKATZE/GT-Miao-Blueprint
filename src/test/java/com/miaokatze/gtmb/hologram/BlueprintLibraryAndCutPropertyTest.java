// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * Property-based guardrails (Phase 4) locking lossless serialization round-trips, snapshot flow control,
 * cut-protection bounds, library permissions, and malformed-input rejection without booting Minecraft.
 */
class BlueprintLibraryAndCutPropertyTest {

    @Property(tries = 200)
    void snapshotCodecRoundTripPreservesArbitraryCompound(@ForAll @IntRange(min = -100000, max = 100000) int intVal,
        @ForAll @LongRange(min = -1000000L, max = 1000000L) long longVal, @ForAll("safeShortStrings") String textVal,
        @ForAll("smallBytes") byte[] bytePayload, @ForAll("smallInts") int[] intPayload) throws IOException {
        NBTTagCompound root = new NBTTagCompound();
        root.setInteger("intVal", intVal);
        root.setLong("longVal", longVal);
        root.setString("textVal", textVal);
        root.setByteArray("bytePayload", bytePayload);
        root.setIntArray("intPayload", intPayload);
        NBTTagCompound nested = new NBTTagCompound();
        nested.setBoolean("flag", (intVal & 1) == 0);
        nested.setString("label", textVal);
        root.setTag("nested", nested);

        byte[] encoded = HologramSnapshotCodec.compress(root);
        NBTTagCompound decoded = HologramSnapshotCodec.decode(encoded);

        assertEquals(root, decoded);
        assertArrayEquals(bytePayload, decoded.getByteArray("bytePayload"));
        assertArrayEquals(intPayload, decoded.getIntArray("intPayload"));
    }

    @Property(tries = 200)
    void snapshotCodecRejectsCorruptedTruncatedAndTrailingPayloads(@ForAll("safeShortStrings") String label,
        @ForAll @IntRange(min = 1, max = 255) int xorMask, @ForAll @IntRange(min = 0, max = 255) int extraByte)
        throws IOException {
        NBTTagCompound root = new NBTTagCompound();
        root.setString("label", label);
        root.setInteger("count", label.length());
        byte[] valid = HologramSnapshotCodec.compress(root);

        // Truncated prefix must always fail.
        int cut = Math.max(1, valid.length / 2);
        byte[] truncated = Arrays.copyOf(valid, cut);
        assertThrows(IOException.class, () -> HologramSnapshotCodec.decode(truncated));

        // Non-compound NBT root inside a valid GZIP stream must fail.
        java.io.ByteArrayOutputStream nonCompound = new java.io.ByteArrayOutputStream();
        try (java.util.zip.GZIPOutputStream gz = new java.util.zip.GZIPOutputStream(nonCompound)) {
            gz.write(1); // TAG_Byte instead of TAG_Compound (10)
            gz.write(extraByte);
        }
        assertThrows(IOException.class, () -> HologramSnapshotCodec.decode(nonCompound.toByteArray()));

        // Corrupted payload byte inside GZIP body/trailer must fail.
        byte[] corrupted = Arrays.copyOf(valid, valid.length);
        int idx = Math.min(corrupted.length - 1, Math.max(10, corrupted.length - 5));
        corrupted[idx] = (byte) (corrupted[idx] ^ xorMask);
        assertThrows(IOException.class, () -> HologramSnapshotCodec.decode(corrupted));

        // Invalid GTSP palette header version must fail.
        byte[] badPalette = new byte[] { 0x47, 0x54, 0x53, 0x50, 0x00, 0x00, 0x00, 0x7f, 0x1f, (byte) 0x8b };
        assertThrows(IOException.class, () -> HologramSnapshotCodec.decode(badPalette));
    }

    @Property(tries = 200)
    void snapshotFlowControlCreditNeverDuplicatesOrLeaks(@ForAll @LongRange(min = 1L, max = 100000L) long generation,
        @ForAll @LongRange(min = 0L, max = 50000L) long offeredAt,
        @ForAll @LongRange(min = 1L, max = 100000L) long seqA, @ForAll @IntRange(min = 1, max = 1048576) int validBytes,
        @ForAll @IntRange(min = -1000, max = 0) int nonPositiveBytes) {
        HologramSnapshotFlowControl fc = new HologramSnapshotFlowControl(generation, offeredAt);
        assertFalse(fc.ready());
        assertFalse(fc.negotiate(generation + 1, true));
        assertTrue(fc.negotiate(generation, true));
        assertTrue(fc.ready());

        assertThrows(IllegalArgumentException.class, () -> fc.begin(seqA, nonPositiveBytes, offeredAt));
        assertThrows(
            IllegalArgumentException.class,
            () -> fc.begin(seqA, HologramSnapshotAssembly.MAX_BYTES + 1, offeredAt));

        assertTrue(fc.begin(seqA, validBytes, offeredAt));
        assertFalse(fc.ready());
        // Same sequence is idempotent; a different sequence is blocked until consumed.
        assertTrue(fc.begin(seqA, validBytes, offeredAt + 1));
        assertFalse(fc.begin(seqA + 1, validBytes, offeredAt + 1));

        // Wrong generation or wrong sequence cannot consume credit.
        assertFalse(fc.consume(generation + 1, seqA));
        assertFalse(fc.consume(generation, seqA + 1));
        assertTrue(fc.consume(generation, seqA));
        assertTrue(fc.consumed(generation, seqA));
        assertTrue(fc.ready());
        // Duplicate consume never creates extra credit.
        assertFalse(fc.consume(generation, seqA));
        assertTrue(fc.begin(seqA + 1, validBytes, offeredAt + 2));
    }

    @Property(tries = 200)
    void cutReplyCodecRoundTripPreservesValidStateAndEntries(
        @ForAll @LongRange(min = 1L, max = 0x0000ffffffffffffL) long serial, @ForAll boolean success,
        @ForAll boolean withBounds, @ForAll @IntRange(min = 0, max = 6) int entryCount,
        @ForAll("validCutCodes") String code, @ForAll("validCutNames") String entryName,
        @ForAll @IntRange(min = 1, max = 64) int sx, @ForAll @IntRange(min = 1, max = 64) int sy,
        @ForAll @IntRange(min = 1, max = 64) int sz) throws IOException {
        long markedSeq = HologramCutReplyCodec.markSequence(serial);
        assertTrue(HologramCutReplyCodec.marked(markedSeq));
        assertEquals(serial, markedSeq & 0x0000ffffffffffffL);

        NBTTagCompound reply = new NBTTagCompound();
        reply.setString("action", "state");
        reply.setString(
            "requestId",
            UUID.randomUUID()
                .toString());
        reply.setBoolean("success", success);
        reply.setString("code", code);
        reply.setString("message", "ok-" + code);
        NBTTagList entries = new NBTTagList();
        for (int i = 0; i < entryCount; i++) {
            NBTTagCompound row = new NBTTagCompound();
            row.setString(
                "id",
                UUID.randomUUID()
                    .toString());
            if (!entryName.isEmpty()) row.setString("name", entryName);
            row.setLong("sequence", serial + i);
            row.setInteger("x", i * 16);
            row.setInteger("y", 64);
            row.setInteger("z", -i * 16);
            row.setInteger("dimension", 0);
            row.setInteger("sizeX", sx);
            row.setInteger("sizeY", sy);
            row.setInteger("sizeZ", sz);
            row.setInteger("blocks", sx * sy * sz);
            row.setInteger("selectedCells", sx * sy * sz);
            entries.appendTag(row);
        }
        reply.setTag("entries", entries);
        if (success && withBounds) {
            HologramCutProtocol.writeBoundsProof(reply, UUID.randomUUID());
        }

        byte[] encoded = HologramCutReplyCodec.encode(reply);
        assertTrue(HologramCutReplyCodec.fitsFrame(encoded.length));
        NBTTagCompound decoded = HologramCutReplyCodec.decode(encoded);
        assertEquals(reply, decoded);
        if (success && withBounds) {
            assertEquals(HologramCutProtocol.boundsProof(reply), HologramCutProtocol.boundsProof(decoded));
        }
    }

    @Property(tries = 200)
    void cutReplyCodecRejectsMalformedEnvelopesUnknownKeysAndBadBytes(@ForAll("validCutCodes") String code,
        @ForAll @IntRange(min = 2, max = 127) int badBoolByte, @ForAll @IntRange(min = 1, max = 255) int xorMask)
        throws IOException {
        NBTTagCompound valid = new NBTTagCompound();
        valid.setString("action", "state");
        valid.setString(
            "requestId",
            UUID.randomUUID()
                .toString());
        valid.setBoolean("success", true);
        valid.setString("code", code);

        // Unknown root key must be rejected.
        NBTTagCompound unknownKey = (NBTTagCompound) valid.copy();
        unknownKey.setString("unexpectedField", "x");
        assertThrows(IOException.class, () -> HologramCutReplyCodec.encode(unknownKey));

        // Non-canonical requestId must be rejected.
        NBTTagCompound badReqId = (NBTTagCompound) valid.copy();
        badReqId.setString(
            "requestId",
            UUID.randomUUID()
                .toString()
                .toUpperCase(java.util.Locale.ROOT));
        assertThrows(IOException.class, () -> HologramCutReplyCodec.encode(badReqId));

        // Non-boolean byte (not 0 or 1) for success must be rejected.
        NBTTagCompound badBool = (NBTTagCompound) valid.copy();
        badBool.setByte("success", (byte) badBoolByte);
        assertThrows(IOException.class, () -> HologramCutReplyCodec.encode(badBool));

        // Corrupted CRC32 trailer or truncated bytes must be rejected by decode.
        byte[] encoded = HologramCutReplyCodec.encode(valid);
        byte[] badCrc = Arrays.copyOf(encoded, encoded.length);
        badCrc[badCrc.length - 6] = (byte) (badCrc[badCrc.length - 6] ^ xorMask);
        assertThrows(IOException.class, () -> HologramCutReplyCodec.decode(badCrc));
        assertThrows(IOException.class, () -> HologramCutReplyCodec.decode(Arrays.copyOf(encoded, encoded.length - 1)));
    }

    @Property(tries = 200)
    void cutEntryBoundsAndVolumeEnforceWorldAndProtocolLimits(@ForAll @IntRange(min = -29999000, max = 29999000) int x,
        @ForAll @IntRange(min = -29999000, max = 29999000) int z, @ForAll @IntRange(min = 1, max = 64) int sx,
        @ForAll @IntRange(min = 1, max = 64) int sy, @ForAll @IntRange(min = 1, max = 64) int sz,
        @ForAll @IntRange(min = 0, max = 192) int y) throws IOException {
        assertEquals(sx * sy * sz, HologramCutEntry.volume(sx, sy, sz));
        HologramCutEntry.bounds(x, y, z, sx, sy, sz);

        // Non-positive dimensions or side > MAX_SIDE must throw.
        assertThrows(IOException.class, () -> HologramCutEntry.volume(0, sy, sz));
        assertThrows(IOException.class, () -> HologramCutEntry.volume(sx, -sy, sz));
        assertThrows(IOException.class, () -> HologramCutEntry.volume(HologramCutProtocol.MAX_SIDE + 1, 1, 1));

        // Volume exceeding MAX_CELLS (262144 = 64^3) must throw.
        assertThrows(IOException.class, () -> HologramCutEntry.volume(65, 64, 64));

        // World Y bounds [0, 256] and X/Z bounds [-30000000, 30000000] must be enforced.
        assertThrows(IOException.class, () -> HologramCutEntry.bounds(x, -1, z, sx, sy, sz));
        assertThrows(IOException.class, () -> HologramCutEntry.bounds(x, 257 - sy, z, sx, sy, sz));
        assertThrows(IOException.class, () -> HologramCutEntry.bounds(-30000001, y, z, sx, sy, sz));
        assertThrows(IOException.class, () -> HologramCutEntry.bounds(30000001 - sx, y, z, sx, sy, sz));
    }

    @Property(tries = 200)
    void cutNamingSanitizesValidNamesAndRejectsControlOrOverlong(@ForAll("validCutNames") String validName,
        @ForAll @IntRange(min = 0, max = 3) int padLeft, @ForAll @IntRange(min = 0, max = 3) int padRight,
        @ForAll("controlChars") char badChar) throws IOException {
        StringBuilder padded = new StringBuilder();
        for (int i = 0; i < padLeft; i++) padded.append(' ');
        padded.append(validName);
        for (int i = 0; i < padRight; i++) padded.append(' ');

        String checked = HologramCutNaming.checkedName(padded.toString());
        assertEquals(validName, checked);
        assertEquals(checked, HologramCutNaming.checkedName(checked));
        assertTrue(checked.length() <= HologramCutNaming.MAX_LENGTH);

        // Injecting ISO control char or Minecraft formatting section sign interior to name must throw.
        String withBadChar = "a" + validName.substring(0, Math.min(validName.length(), 10)) + badChar + "x";
        assertThrows(IOException.class, () -> HologramCutNaming.checkedName(withBadChar));

        // Overlong (> 64 chars after trim) must throw.
        StringBuilder overlong = new StringBuilder(HologramCutNaming.MAX_LENGTH + 1);
        for (int i = 0; i <= HologramCutNaming.MAX_LENGTH; i++) overlong.append('a');
        assertThrows(IOException.class, () -> HologramCutNaming.checkedName(overlong.toString()));
    }

    @Property(tries = 200)
    void libraryPermissionsNbtAndJsonRoundTripIsLossless(@ForAll @IntRange(min = 1, max = 1000) int defaultQuota,
        @ForAll @IntRange(min = 0, max = 4) int extraGroups, @ForAll boolean defaultPublish,
        @ForAll boolean defaultDownload, @ForAll @IntRange(min = 1, max = 1000) int customQuota) throws IOException {
        List<HologramLibraryPermissions.Group> groups = new ArrayList<>();
        groups.add(
            new HologramLibraryPermissions.Group(
                HologramLibraryPermissions.DEFAULT,
                "default_group",
                defaultPublish,
                defaultDownload,
                defaultQuota,
                Collections.emptyList()));
        List<UUID> assigned = new ArrayList<>();
        for (int i = 0; i < extraGroups; i++) {
            UUID m1 = UUID.randomUUID();
            UUID m2 = UUID.randomUUID();
            assigned.add(m1);
            assigned.add(m2);
            groups.add(
                new HologramLibraryPermissions.Group(
                    "team_" + i,
                    "Team " + i,
                    (i & 1) == 0,
                    true,
                    Math.max(1, (customQuota + i) % 1000 + 1),
                    Arrays.asList(m1, m2)));
        }
        HologramLibraryPermissions original = new HologramLibraryPermissions(groups);

        // NBT round-trip
        HologramLibraryPermissions fromNbt = HologramLibraryPermissions.read(original.tag());
        assertEquals(original.groups.size(), fromNbt.groups.size());

        // JSON round-trip
        HologramLibraryPermissions fromJson = HologramLibraryPermissions.json(original.json());
        assertEquals(original.groups.size(), fromJson.groups.size());

        for (int i = 0; i < original.groups.size(); i++) {
            HologramLibraryPermissions.Group a = original.groups.get(i);
            HologramLibraryPermissions.Group b = fromNbt.groups.get(i);
            HologramLibraryPermissions.Group c = fromJson.groups.get(i);
            assertEquals(a.id, b.id);
            assertEquals(a.id, c.id);
            assertEquals(a.name, b.name);
            assertEquals(a.name, c.name);
            assertEquals(a.publish, b.publish);
            assertEquals(a.publish, c.publish);
            assertEquals(a.download, b.download);
            assertEquals(a.download, c.download);
            assertEquals(a.quota, b.quota);
            assertEquals(a.quota, c.quota);
            assertEquals(a.members, b.members);
            assertEquals(a.members, c.members);
        }

        // Effective resolution: assigned members hit their group; unassigned hit default.
        for (int i = 0; i < extraGroups; i++) {
            assertEquals("team_" + i, fromJson.effective(assigned.get(i * 2)).id);
            assertEquals("team_" + i, fromNbt.effective(assigned.get(i * 2 + 1)).id);
        }
        assertEquals(HologramLibraryPermissions.DEFAULT, fromJson.effective(UUID.randomUUID()).id);
    }

    @Property(tries = 200)
    void libraryPermissionsRejectsDuplicateMembersMissingDefaultAndBadQuotas(
        @ForAll @IntRange(min = -500, max = 0) int lowQuota, @ForAll @IntRange(min = 1001, max = 5000) int highQuota) {
        UUID shared = UUID.randomUUID();
        HologramLibraryPermissions.Group def = new HologramLibraryPermissions.Group(
            HologramLibraryPermissions.DEFAULT,
            "Default",
            true,
            true,
            10,
            Collections.emptyList());

        // Missing default group
        assertThrows(
            IOException.class,
            () -> new HologramLibraryPermissions(
                Collections.singletonList(
                    new HologramLibraryPermissions.Group(
                        "builders",
                        "Builders",
                        true,
                        true,
                        10,
                        Collections.emptyList()))));

        // Non-empty default group
        assertThrows(
            IOException.class,
            () -> new HologramLibraryPermissions(
                Collections.singletonList(
                    new HologramLibraryPermissions.Group(
                        HologramLibraryPermissions.DEFAULT,
                        "Default",
                        true,
                        true,
                        10,
                        Collections.singletonList(shared)))));

        // Duplicate member across two groups
        assertThrows(
            IOException.class,
            () -> new HologramLibraryPermissions(
                Arrays.asList(
                    def,
                    new HologramLibraryPermissions.Group(
                        "g1",
                        "Group 1",
                        true,
                        true,
                        10,
                        Collections.singletonList(shared)),
                    new HologramLibraryPermissions.Group(
                        "g2",
                        "Group 2",
                        true,
                        true,
                        10,
                        Collections.singletonList(shared)))));

        // Out-of-range quotas
        assertThrows(
            IOException.class,
            () -> new HologramLibraryPermissions(
                Collections.singletonList(
                    new HologramLibraryPermissions.Group(
                        HologramLibraryPermissions.DEFAULT,
                        "Default",
                        true,
                        true,
                        lowQuota,
                        Collections.emptyList()))));
        assertThrows(
            IOException.class,
            () -> new HologramLibraryPermissions(
                Collections.singletonList(
                    new HologramLibraryPermissions.Group(
                        HologramLibraryPermissions.DEFAULT,
                        "Default",
                        true,
                        true,
                        highQuota,
                        Collections.emptyList()))));

        // Uppercase UUID rejected
        assertThrows(
            IOException.class,
            () -> HologramLibraryPermissions.uuid(
                shared.toString()
                    .toUpperCase(java.util.Locale.ROOT)));
    }

    @Property(tries = 200)
    void blueprintContentHashIgnoresDescriptiveFieldsAndProtocolEnforcesChunkBounds(
        @ForAll("safeShortStrings") String nameA, @ForAll("safeShortStrings") String nameB,
        @ForAll @IntRange(min = 1, max = 32) int width, @ForAll @IntRange(min = 1, max = 32) int height,
        @ForAll @IntRange(min = 1, max = 32) int length,
        @ForAll @IntRange(min = 1, max = HologramLibraryProtocol.CHUNK_BYTES * 3) int totalBytes) throws IOException {
        String idA = UUID.randomUUID()
            .toString();
        String idB = UUID.randomUUID()
            .toString();
        byte[] docA = buildBlueprintJson(
            idA,
            nameA,
            UUID.randomUUID()
                .toString(),
            1000L,
            width,
            height,
            length);
        byte[] docB = buildBlueprintJson(
            idB,
            nameB,
            UUID.randomUUID()
                .toString(),
            9999L,
            width,
            height,
            length);

        String hashA = HologramBlueprintContentHash.of(docA, idA);
        String hashB = HologramBlueprintContentHash.of(docB, idB);
        assertEquals(64, hashA.length());
        assertEquals(hashA, hashB);

        // Structural change must change the content hash.
        byte[] docC = buildBlueprintJson(
            idA,
            nameA,
            UUID.randomUUID()
                .toString(),
            1000L,
            width + 1,
            height,
            length);
        assertNotEquals(hashA, HologramBlueprintContentHash.of(docC, idA));

        // Mismatched publicId or malformed JSON must throw.
        assertThrows(IOException.class, () -> HologramBlueprintContentHash.of(docA, idB));
        assertThrows(
            IOException.class,
            () -> HologramBlueprintContentHash.of("{not-json".getBytes(StandardCharsets.UTF_8)));

        // Library protocol header and chunk bounds
        String transferId = UUID.randomUUID()
            .toString();
        HologramLibraryProtocol.header(transferId, totalBytes, hashA);
        int expectedLen = Math.min(HologramLibraryProtocol.CHUNK_BYTES, totalBytes);
        HologramLibraryProtocol.chunk(totalBytes, 0, 0, 0, expectedLen);
        assertThrows(IOException.class, () -> HologramLibraryProtocol.chunk(totalBytes, 0, 0, 1, expectedLen));
        assertThrows(IOException.class, () -> HologramLibraryProtocol.chunk(totalBytes, 0, 0, 0, expectedLen + 1));
        assertThrows(IOException.class, () -> HologramLibraryProtocol.header("not-a-uuid", totalBytes, hashA));
    }

    private static byte[] buildBlueprintJson(String id, String name, String authorUuid, long createdAt, int w, int h,
        int l) {
        JsonObject bp = new JsonObject();
        bp.addProperty("id", id);
        bp.addProperty("name", name);
        bp.addProperty("authorUuid", authorUuid);
        bp.addProperty("authorName", "author-" + name);
        bp.addProperty("createdAt", createdAt);
        bp.addProperty("width", w);
        bp.addProperty("height", h);
        bp.addProperty("length", l);
        bp.add("cells", new JsonArray());
        JsonObject wrapper = new JsonObject();
        wrapper.add("blueprint", bp);
        return wrapper.toString()
            .getBytes(StandardCharsets.UTF_8);
    }

    @Provide
    Arbitrary<String> safeShortStrings() {
        return Arbitraries.strings()
            .alpha()
            .numeric()
            .withChars('_', '-', ' ')
            .ofMinLength(1)
            .ofMaxLength(24);
    }

    @Provide
    Arbitrary<String> validCutNames() {
        return Arbitraries.strings()
            .alpha()
            .numeric()
            .withChars('_', '-')
            .ofMinLength(0)
            .ofMaxLength(32);
    }

    @Provide
    Arbitrary<String> validCutCodes() {
        return Arbitraries.strings()
            .withCharRange('a', 'z')
            .withCharRange('0', '9')
            .withChars('_')
            .ofMinLength(1)
            .ofMaxLength(20);
    }

    @Provide
    Arbitrary<Character> controlChars() {
        return Arbitraries.of('\u0000', '\n', '\r', '\t', '\u001f', '\u007f', '\u00a7');
    }

    @Provide
    Arbitrary<byte[]> smallBytes() {
        return Arbitraries.bytes()
            .array(byte[].class)
            .ofMinSize(0)
            .ofMaxSize(32);
    }

    @Provide
    Arbitrary<int[]> smallInts() {
        return Arbitraries.integers()
            .between(-1000, 1000)
            .array(int[].class)
            .ofMinSize(0)
            .ofMaxSize(16);
    }
}
