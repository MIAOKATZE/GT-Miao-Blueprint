// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram.gtnb;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.SortedSet;
import java.util.TreeSet;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/**
 * Property-based guardrails (Wave 1A) for NativeBlueprintBytes varints, NativeBlueprintJson J1 fidelity
 * and malformed-input rejection, and NativeBlueprintEdits sparse revert/diff symmetry.
 */
class NativeBlueprintCodecAndEditsPropertyTest {

    @Property(tries = 192)
    void onlyProvenMirrorIsHiddenAfterNativeDeletion(@ForAll long generation, @ForAll("safeJsonStrings") String title,
        @ForAll int x, @ForAll("exactJsonNumbers") String numberToken) throws IOException {
        String uuid = new java.util.UUID(generation, ~generation).toString();
        String local = "local_" + uuid;
        var original = new JsonObject();
        original.addProperty("id", local);
        original.addProperty("title", title);
        original.addProperty("x", x);
        original.add(
            "meta",
            NativeBlueprintJson.parse(("{\"n\":" + numberToken + ",\"a\":null}").getBytes(StandardCharsets.UTF_8)));
        String proof = LegacyBlueprintMirror.digest(original, original, local);
        assertEquals(64, proof.length());
        var deleted = java.util.Collections.singleton(proof);

        // Only key order, the bare UUID and the storage wrapper change.
        var clone = new JsonObject();
        clone.add(
            "meta",
            NativeBlueprintJson.parse(("{\"a\":null,\"n\":" + numberToken + "}").getBytes(StandardCharsets.UTF_8)));
        clone.addProperty("x", x);
        clone.addProperty("title", title);
        clone.addProperty("id", uuid.toUpperCase(java.util.Locale.ROOT));
        var wrapper = new JsonObject();
        wrapper.add("blueprint", clone);
        wrapper.addProperty("schema", 1);
        assertTrue(LegacyBlueprintMirror.hidden(wrapper, clone, local, deleted));
        assertFalse(LegacyBlueprintMirror.hidden(wrapper, clone, local, java.util.Collections.emptySet()));
        assertFalse(LegacyBlueprintMirror.hidden(wrapper, clone, uuid + "0", deleted));

        wrapper.add("unknown", com.google.gson.JsonNull.INSTANCE);
        assertFalse(LegacyBlueprintMirror.hidden(wrapper, clone, local, deleted));
        wrapper.remove("unknown");
        clone.addProperty("x", x ^ 1);
        assertFalse(LegacyBlueprintMirror.hidden(wrapper, clone, local, deleted));
        clone.addProperty("x", x);
        clone.getAsJsonObject("meta")
            .remove("a");
        assertFalse(LegacyBlueprintMirror.hidden(wrapper, clone, local, deleted));
    }

    @Property(tries = 200)
    void varintRoundTripsCanonicalValuesAcrossAllBitWidths(@ForAll @IntRange(min = 1, max = 63) int bits,
        @ForAll @LongRange(min = 0L, max = Long.MAX_VALUE) long raw) throws IOException {
        long max = bits == 63 ? Long.MAX_VALUE : (1L << bits) - 1L;
        long[] samples = new long[] { 0L, 1L & max, raw & max, max };
        for (long value : samples) {
            NativeBlueprintBytes.Out out = new NativeBlueprintBytes.Out();
            out.var(value);
            NativeBlueprintBytes.In in = new NativeBlueprintBytes.In(out.toByteArray());
            assertEquals(value, in.var(bits));
            in.end();
        }

        // Negative values must always be rejected by Out.var.
        long negative = raw == 0L ? -1L : -raw;
        NativeBlueprintBytes.Out badOut = new NativeBlueprintBytes.Out();
        assertThrows(IllegalArgumentException.class, () -> badOut.var(negative));
    }

    @Property(tries = 200)
    void varintRejectsOverlongOutOfRangeAndTruncatedEncodings(@ForAll @IntRange(min = 1, max = 62) int bits,
        @ForAll @LongRange(min = 0L, max = 1_000_000L) long delta) {
        long max = (1L << bits) - 1L;

        // 1. Out-of-range value: 2^bits + delta (clamped to non-negative long).
        long over = (1L << bits) + Math.min(delta, Long.MAX_VALUE - (1L << bits));
        NativeBlueprintBytes.Out overOut = new NativeBlueprintBytes.Out();
        overOut.var(over);
        assertThrows(IOException.class, () -> new NativeBlueprintBytes.In(overOut.toByteArray()).var(bits));

        // 2. Non-minimal (overlong with trailing 0x00 byte) encoding when width allows >= 2 bytes.
        if (bits >= 8) {
            long small = delta & ((1L << Math.min(bits - 7, 30)) - 1L);
            NativeBlueprintBytes.Out minimal = new NativeBlueprintBytes.Out();
            minimal.var(small);
            byte[] valid = minimal.toByteArray();
            byte[] padded = Arrays.copyOf(valid, valid.length + 1);
            padded[valid.length - 1] = (byte) (padded[valid.length - 1] | 0x80);
            padded[valid.length] = 0x00;
            assertThrows(IOException.class, () -> new NativeBlueprintBytes.In(padded).var(bits));
        }

        // 3. Exceeding max byte count ((bits + 6) / 7 + 1 bytes).
        int tooMany = (bits + 6) / 7 + 1;
        byte[] longBytes = new byte[tooMany];
        Arrays.fill(longBytes, 0, tooMany - 1, (byte) 0x81);
        longBytes[tooMany - 1] = 0x01;
        assertThrows(IOException.class, () -> new NativeBlueprintBytes.In(longBytes).var(bits));

        // 4. Truncated varint (continuation bit set on final byte).
        NativeBlueprintBytes.Out truncOut = new NativeBlueprintBytes.Out();
        truncOut.var(max);
        byte[] trunc = truncOut.toByteArray();
        trunc[trunc.length - 1] = (byte) (trunc[trunc.length - 1] | 0x80);
        assertThrows(IOException.class, () -> new NativeBlueprintBytes.In(trunc).var(bits));
    }

    @Property(tries = 200)
    void jsonEncodeParsePreservesExactRawNumbersAndExplicitNulls(@ForAll("exactJsonNumbers") String numberToken,
        @ForAll("safeJsonStrings") String textVal, @ForAll boolean flag) throws IOException {
        String raw = "{\"z_flag\":" + flag
            + ",\"nullField\":null"
            + ",\"num\":"
            + numberToken
            + ",\"nested\":{\"innerNull\":null,\"arr\":["
            + numberToken
            + ",null,\""
            + textVal
            + "\"]}"
            + ",\"text\":\""
            + textVal
            + "\"}";
        byte[] input = raw.getBytes(StandardCharsets.UTF_8);

        JsonElement parsed = NativeBlueprintJson.parse(input);
        byte[] encoded = NativeBlueprintJson.encode(parsed);
        JsonElement reparsed = NativeBlueprintJson.parse(encoded);
        byte[] reencoded = NativeBlueprintJson.encode(reparsed);

        // Canonical J1 encoding is idempotent and accepted by canonical().
        assertArrayEquals(encoded, reencoded);
        assertEquals(reparsed, NativeBlueprintJson.canonical(encoded));

        JsonObject root = reparsed.getAsJsonObject();
        // RawNumber token preserved verbatim (no double rounding or zero stripping).
        assertEquals(
            numberToken,
            root.get("num")
                .getAsJsonPrimitive()
                .toString());
        assertEquals(
            numberToken,
            root.getAsJsonObject("nested")
                .getAsJsonArray("arr")
                .get(0)
                .getAsJsonPrimitive()
                .toString());

        // Explicit null fields preserved both in parsed tree and wire bytes.
        assertTrue(root.has("nullField"));
        assertTrue(
            root.get("nullField")
                .isJsonNull());
        assertTrue(
            root.getAsJsonObject("nested")
                .has("innerNull"));
        assertTrue(
            root.getAsJsonObject("nested")
                .get("innerNull")
                .isJsonNull());
        assertTrue(new String(encoded, StandardCharsets.US_ASCII).contains("\"nullField\":null"));
        assertEquals(
            textVal,
            root.get("text")
                .getAsString());
        assertEquals(
            flag,
            root.get("z_flag")
                .getAsBoolean());
    }

    @Property(tries = 200)
    void jsonRejectsDuplicateKeysControlCharsAndExcessDepth(@ForAll("safeJsonKeys") String key,
        @ForAll @IntRange(min = 0, max = 31) int controlCode, @ForAll @IntRange(min = 1, max = 10) int extraDepth) {
        // 1. Duplicate keys at root or nested object must throw IOException.
        byte[] dupRoot = ("{\"" + key + "\":1,\"" + key + "\":2}").getBytes(StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> NativeBlueprintJson.parse(dupRoot));

        byte[] dupNested = ("{\"outer\":{\"" + key + "\":true,\"" + key + "\":false}}")
            .getBytes(StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> NativeBlueprintJson.parse(dupNested));

        // 2. Unescaped ASCII control character inside a JSON string must throw IOException.
        String withCtrl = "{\"k\":\"pre" + (char) controlCode + "post\"}";
        assertThrows(IOException.class, () -> NativeBlueprintJson.parse(withCtrl.getBytes(StandardCharsets.UTF_8)));

        // 3. Nesting beyond NativeBlueprintLimits.DEPTH must throw IOException.
        int depth = NativeBlueprintLimits.DEPTH + extraDepth;
        StringBuilder deep = new StringBuilder(depth * 2 + 2);
        for (int i = 0; i < depth; i++) deep.append('[');
        deep.append('0');
        for (int i = 0; i < depth; i++) deep.append(']');
        assertThrows(
            IOException.class,
            () -> NativeBlueprintJson.parse(
                deep.toString()
                    .getBytes(StandardCharsets.UTF_8)));

        // 4. Trailing token after a valid JSON value must throw IOException.
        byte[] trailing = ("{\"" + key + "\":1} 2").getBytes(StandardCharsets.UTF_8);
        assertThrows(IOException.class, () -> NativeBlueprintJson.parse(trailing));
    }

    /** 5631d547: descriptor sharing is valid only until one selected rank has an independent edit. */
    @Property(tries = 144)
    void materialBatchPreservesIndependentOverridesAndGaps(@ForAll @IntRange(min = 3, max = 19) int count,
        @ForAll @IntRange(min = -32, max = 16) int offset, @ForAll("smallOrdinalPicks") List<Integer> picks)
        throws IOException {
        var cells = new JsonArray();
        for (int i = 0; i < count; i++) {
            var cell = new JsonObject();
            cell.addProperty("x", offset + i * 2);
            cell.addProperty("y", 0);
            cell.addProperty("z", -1);
            cell.addProperty("block", "minecraft:stone");
            cell.addProperty("metadata", 0);
            cell.addProperty("prompt", "original");
            cell.addProperty("excluded", false);
            cells.add(cell);
        }
        var root = new JsonObject();
        root.addProperty("id", "material-property");
        root.addProperty("name", "Material");
        root.add("cells", cells);
        var doc = new JsonObject();
        doc.add("blueprint", root);
        var pair = NativeBlueprintMigration.convert(
            doc.toString()
                .getBytes(StandardCharsets.UTF_8));
        try (var base = NativeBlueprintDefinition.transientDefinition(pair.bytes)) {
            var previous = new NativeBlueprintEdits(base).annotate(new int[] { 1 }, "independent", true);
            int[] selection = new int[picks.size() + 3];
            selection[0] = 0;
            selection[1] = selection[2] = 1;
            for (int i = 0; i < picks.size(); i++) selection[i + 3] = Math.floorMod(picks.get(i), count);
            var selected = new java.util.BitSet();
            for (int i : selection) selected.set(i);
            NativeBlueprintEdits.MaterialChange replace = (descriptor, row) -> {
                var delta = new JsonObject();
                delta.addProperty(
                    "metadata",
                    row.getAsJsonObject("fields")
                        .get("excluded")
                        .getAsBoolean() ? 7 : 3);
                return delta;
            };
            int[] checks = { 0 };
            assertThrows(
                IOException.class,
                () -> previous.replaceMaterials(selection, replace, () -> ++checks[0] < selection.length));
            assertTrue(
                previous == previous.replaceMaterials(selection, (descriptor, row) -> new JsonObject(), () -> true));
            var result = previous.replaceMaterials(selection, replace, () -> true);
            try (var changed = result.source()) {
                for (int i = 0; i < count; i++) {
                    var before = base.spatial()
                        .atOrdinal(i);
                    var after = changed.spatial()
                        .atOrdinal(i);
                    assertEquals(offset + 2 * i, before.x);
                    assertEquals(before.x, after.x);
                    assertEquals(before.y, after.y);
                    assertEquals(before.z, after.z);
                    var fields = changed.spatial()
                        .fields(after.descriptor);
                    assertEquals(
                        i == 1,
                        fields.get("excluded")
                            .getAsBoolean());
                    assertEquals(
                        i == 1 ? "independent" : "original",
                        fields.get("prompt")
                            .getAsString());
                    assertEquals(
                        i == 1 ? 7 : selected.get(i) ? 3 : 0,
                        fields.get("metadata")
                            .getAsInt());
                    assertEquals(
                        0,
                        base.spatial()
                            .fields(before.descriptor)
                            .get("metadata")
                            .getAsInt());
                }
            }
        }
    }

    @Property(tries = 200)
    void sparseEditRevertReturnsMinimalChangedOrdinalsAndSymmetricDiff(
        @ForAll @IntRange(min = 2, max = 8) int cellCount, @ForAll("smallOrdinalPicks") List<Integer> rawEditPicks,
        @ForAll("smallOrdinalPicks") List<Integer> rawRevertPicks, @ForAll("safeJsonStrings") String editedPrompt)
        throws IOException {
        String initialPrompt = "initial_prompt";
        String nextPrompt = editedPrompt.equals(initialPrompt) ? editedPrompt + "_v2" : editedPrompt;

        JsonArray cells = new JsonArray();
        for (int i = 0; i < cellCount; i++) {
            JsonObject cell = new JsonObject();
            cell.addProperty("x", i);
            cell.addProperty("y", 0);
            cell.addProperty("z", 0);
            cell.addProperty("block", "minecraft:stone");
            cell.addProperty("prompt", initialPrompt);
            cell.addProperty("excluded", true);
            cells.add(cell);
        }
        JsonObject bp = new JsonObject();
        bp.addProperty("id", "prop-bp");
        bp.addProperty("name", "Prop Blueprint");
        bp.add("cells", cells);
        JsonObject doc = new JsonObject();
        doc.add("blueprint", bp);

        NativeBlueprintMigration.Result migrated = NativeBlueprintMigration.convert(
            doc.toString()
                .getBytes(StandardCharsets.UTF_8));

        try (NativeBlueprintDefinition def = NativeBlueprintDefinition.transientDefinition(migrated.bytes)) {
            NativeBlueprintEdits base = new NativeBlueprintEdits(def);
            assertTrue(base.isUnchanged());
            assertTrue(
                base.changedOrdinals()
                    .isEmpty());
            assertArrayEquals(new int[0], base.changedSince(base));

            SortedSet<Integer> editSet = new TreeSet<>();
            for (int pick : rawEditPicks) editSet.add(Math.floorMod(pick, cellCount));
            int[] editOrdinals = editSet.stream()
                .mapToInt(Integer::intValue)
                .toArray();

            NativeBlueprintEdits edited = base.annotate(editOrdinals, nextPrompt, false);
            assertEquals(editSet, edited.changedOrdinals());
            for (int ord = 0; ord < cellCount; ord++) {
                assertEquals(editSet.contains(ord), edited.changed(ord));
            }
            // Direct parent/child changedSince symmetry.
            assertArrayEquals(editOrdinals, edited.changedSince(base));
            assertArrayEquals(edited.changedSince(base), base.changedSince(edited));

            // Revert a subset of edited ordinals back to original prompt & excluded flag.
            SortedSet<Integer> revertSet = new TreeSet<>();
            for (int pick : rawRevertPicks) revertSet.add(Math.floorMod(pick, cellCount));
            int[] revertOrdinals = revertSet.stream()
                .mapToInt(Integer::intValue)
                .toArray();

            NativeBlueprintEdits reverted = edited.annotate(revertOrdinals, initialPrompt, true);
            SortedSet<Integer> expectedRemaining = new TreeSet<>(editSet);
            expectedRemaining.removeAll(revertSet);
            assertEquals(expectedRemaining, reverted.changedOrdinals());

            // Symmetry for direct step (edited <-> reverted) and non-adjacent step (base <-> reverted).
            assertArrayEquals(reverted.changedSince(edited), edited.changedSince(reverted));
            assertArrayEquals(reverted.changedSince(base), base.changedSince(reverted));
            assertArrayEquals(
                expectedRemaining.stream()
                    .mapToInt(Integer::intValue)
                    .toArray(),
                reverted.changedSince(base));

            // Reverting everything remaining leaves changedOrdinals empty.
            if (!expectedRemaining.isEmpty()) {
                int[] rest = expectedRemaining.stream()
                    .mapToInt(Integer::intValue)
                    .toArray();
                NativeBlueprintEdits clean = reverted.annotate(rest, initialPrompt, true);
                assertTrue(
                    clean.changedOrdinals()
                        .isEmpty());
                assertFalse(clean.changed(rest[0]));
            }
        }
    }

    @Provide
    Arbitrary<String> exactJsonNumbers() {
        Arbitrary<String> largeInts = Arbitraries.longs()
            .between(9_007_199_254_740_993L, Long.MAX_VALUE)
            .map(v -> Long.toString(v));
        Arbitrary<String> negLargeInts = Arbitraries.longs()
            .between(9_007_199_254_740_993L, Long.MAX_VALUE)
            .map(v -> "-" + v);
        Arbitrary<String> trailingZeroDecimals = Arbitraries.integers()
            .between(-10000, 10000)
            .flatMap(
                whole -> Arbitraries.integers()
                    .between(1, 999)
                    .map(frac -> whole + "." + frac + "00"));
        Arbitrary<String> specialTokens = Arbitraries
            .of("-0", "0.0", "-0.000", "1e10", "1.2300E-15", "9007199254740993", "123456789012345678901234567890");
        return Arbitraries.oneOf(largeInts, negLargeInts, trailingZeroDecimals, specialTokens);
    }

    @Provide
    Arbitrary<String> safeJsonStrings() {
        return Arbitraries.strings()
            .alpha()
            .numeric()
            .withChars('_', '-', ' ')
            .ofMinLength(1)
            .ofMaxLength(20);
    }

    @Provide
    Arbitrary<String> safeJsonKeys() {
        return Arbitraries.strings()
            .withCharRange('a', 'z')
            .withCharRange('0', '9')
            .withChars('_')
            .ofMinLength(1)
            .ofMaxLength(12);
    }

    @Provide
    Arbitrary<List<Integer>> smallOrdinalPicks() {
        return Arbitraries.integers()
            .between(0, 15)
            .list()
            .ofMinSize(1)
            .ofMaxSize(8);
    }
}
