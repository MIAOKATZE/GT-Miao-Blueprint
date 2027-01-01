// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

/**
 * Property-based guardrails (Wave 1A) for HologramAreaSelection undo/redo invertibility, bounds/cap,
 * and contains equivalence, plus HologramMaterialStockWire bitmask bijection and strict envelope gating.
 */
class BlueprintAreaSelectionAndStockWirePropertyTest {

    @Property(tries = 256)
    void nativePlacementAcceptsOnlyExactNegotiatedFields(@ForAll boolean ordinary,
        @ForAll @IntRange(min = 0, max = 7) int mask, @ForAll @IntRange(min = 0, max = 5) int side,
        @ForAll @IntRange(min = 0, max = 8) int slot, @ForAll @IntRange(min = 0, max = 2) int priority) {
        NBTTagCompound intent = new NBTTagCompound();
        intent.setString("action", ordinary ? "nativeOrdinaryPlace" : "useBlock");
        if (!ordinary) intent.setBoolean("nativeCompactPlace", true);
        intent.setString("placementRequestId", "00000000-0000-0000-0000-000000000001");
        for (String key : new String[] { "x", "y", "z", "controller", "facing", "main" }) intent.setInteger(key, 1);
        intent.setInteger("side", side);
        intent.setInteger("slot", slot);
        intent.setInteger("materialPriority", priority);
        intent.setTag("channels", new NBTTagCompound());
        intent.setBoolean("materialMain", true);
        intent.setBoolean("materialContainers", false);
        intent.setBoolean("materialMe", false);
        intent.setBoolean("mainExplicit", false);
        intent.setBoolean("noHatches", true);
        var required = new ArrayList<>(intent.func_150296_c());
        String[] optional = { "clientSnapshotProtocol", "clientSnapshotPalette", "clientSnapshotFlow" };
        int[] versions = { 1, 2, 1 };
        for (int i = 0; i < optional.length; i++) {
            if ((mask & 1 << i) != 0) intent.setInteger(optional[i], versions[i]);
        }
        NBTTagCompound before = (NBTTagCompound) intent.copy();
        assertTrue(HologramCompactNativeRequest.valid(intent));
        assertEquals(before, intent);
        for (Object key : required) {
            NBTTagCompound partial = (NBTTagCompound) intent.copy();
            partial.removeTag((String) key);
            assertFalse(HologramCompactNativeRequest.valid(partial), (String) key);
        }
        for (int i = 0; i < optional.length; i++) {
            NBTTagCompound other = (NBTTagCompound) intent.copy();
            other.setInteger(optional[i], versions[i] + 1);
            assertFalse(HologramCompactNativeRequest.valid(other));
            other.setString(optional[i], Integer.toString(versions[i]));
            assertFalse(HologramCompactNativeRequest.valid(other));
        }
        intent.setInteger("other", 1);
        assertFalse(HologramCompactNativeRequest.valid(intent));
    }

    @Property(tries = 200)
    void areaSelectionUndoRedoIsExactInverseAndMutationClearsRedo(@ForAll("boxCommands") List<int[]> commands,
        @ForAll @IntRange(min = 1, max = 6) int undoSteps) throws IOException {
        HologramAreaSelection sel = new HologramAreaSelection();
        List<NBTTagCompound> history = new ArrayList<>();
        history.add(sel.snapshot());

        for (int i = 0; i < commands.size(); i++) {
            int[] c = commands.get(i);
            String mode = i == 0 ? "replace" : (c[6] == 0 ? "add" : "subtract");
            sel.point(1, c[0], c[1], c[2], mode);
            history.add(sel.snapshot());
            sel.point(2, c[3], c[4], c[5], mode);
            history.add(sel.snapshot());
        }

        int maxUndo = Math.min(undoSteps, history.size() - 1);
        NBTTagCompound beforeUndo = sel.snapshot();

        // Undo k steps and check each intermediate state matches recorded history.
        for (int k = 1; k <= maxUndo; k++) {
            sel.undoRegion();
            assertEquals(history.get(history.size() - 1 - k), sel.snapshot());
        }

        // Redo k steps must be the exact inverse of undo.
        for (int k = maxUndo - 1; k >= 0; k--) {
            sel.redoRegion();
            assertEquals(history.get(history.size() - 1 - k), sel.snapshot());
        }
        assertEquals(beforeUndo, sel.snapshot());

        // Undo once, perform a new mutation -> redo stack must be cleared (redoRegion is a no-op).
        sel.undoRegion();
        sel.point(1, 42, 42, 42, "add");
        NBTTagCompound afterMutation = sel.snapshot();
        sel.redoRegion();
        assertEquals(afterMutation, sel.snapshot());
    }

    @Property(tries = 200)
    void areaSelectionEnforcesBoundsCapAndContainsEquivalence(@ForAll("smallBoxes") List<int[]> boxes,
        @ForAll("samplePoints") List<int[]> probes) throws IOException {
        HologramAreaSelection sel = new HologramAreaSelection();
        for (int i = 0; i < boxes.size(); i++) {
            int[] b = boxes.get(i);
            String mode = i == 0 ? "replace" : (b[6] == 0 ? "add" : "subtract");
            sel.point(1, b[0], b[1], b[2], mode);
            sel.point(2, b[3], b[4], b[5], mode);
        }

        assertTrue(sel.regions.size() <= 128);
        for (HologramAreaSelection.Region r : sel.regions) {
            assertTrue(r.minX <= r.maxX);
            assertTrue(r.minY <= r.maxY);
            assertTrue(r.minZ <= r.maxZ);
        }

        List<HologramAreaSelection.Region> resolved = sel.resolvedRegions();
        for (int[] p : probes) {
            int x = p[0], y = p[1], z = p[2];
            boolean actual = sel.contains(x, y, z);

            // Independent constructive mask evaluation over sel.regions.
            boolean ref = false;
            for (HologramAreaSelection.Region r : sel.regions) {
                boolean inside = x >= r.minX && x <= r.maxX && y >= r.minY && y <= r.maxY && z >= r.minZ && z <= r.maxZ;
                if (inside) ref = !"subtract".equals(r.mode);
            }
            assertEquals(ref, actual);

            // Disjoint positive resolvedRegions must agree on every point (at most 1 containing box).
            int hits = 0;
            for (HologramAreaSelection.Region r : resolved) {
                if (r.contains(x, y, z)) hits++;
            }
            assertTrue(hits <= 1);
            assertEquals(actual, hits == 1);
        }

        // Verify 128-region cap is strictly enforced.
        HologramAreaSelection capped = new HologramAreaSelection();
        for (int i = 0; i < 128; i++) {
            String mode = i == 0 ? "replace" : "add";
            capped.point(1, i, 0, 0, mode);
            capped.point(2, i, 0, 0, mode);
        }
        assertEquals(128, capped.regions.size());
        assertThrows(IOException.class, () -> capped.beginNext("add"));
        assertThrows(IOException.class, () -> capped.point(1, 200, 0, 0, "add"));
        assertEquals(128, capped.regions.size());
    }

    @Property(tries = 200)
    void stockWireDecodeMaskIsBijectionWithinValidBounds(@ForAll @IntRange(min = -64, max = 256) int mask) {
        int priority = (mask >>> 3) & 3;
        int recovery = (mask >>> 5) & 3;
        boolean expectedValid = mask >= 0 && mask < 128 && priority <= 2 && recovery <= 2;

        HologramMaterials.Settings decoded = HologramMaterialStockWire.decode(mask);
        if (!expectedValid) {
            assertNull(decoded);
        } else {
            assertNotNull(decoded);
            assertEquals((mask & 1) != 0, decoded.main);
            assertEquals((mask & 2) != 0, decoded.containers);
            assertEquals((mask & 4) != 0, decoded.me);
            assertEquals(priority, decoded.priority);
            assertEquals(recovery, decoded.recoveryDestination);
            assertTrue(decoded.priority >= 0 && decoded.priority <= 2);
            assertTrue(decoded.recoveryDestination >= 0 && decoded.recoveryDestination <= 2);

            int reencoded = (decoded.main ? 1 : 0) | (decoded.containers ? 2 : 0)
                | (decoded.me ? 4 : 0)
                | (decoded.priority << 3)
                | (decoded.recoveryDestination << 5);
            assertEquals(mask, reencoded);
        }
    }

    @Property(tries = 200)
    void stockWireValidEnforcesStrictEnvelopeGate(@ForAll @LongRange(min = 1L, max = 1_000_000L) long id,
        @ForAll @IntRange(min = 0, max = 8) int slot, @ForAll @IntRange(min = -100, max = 100) int dimension,
        @ForAll("validSourceMasks") int sourcesMask, @ForAll("validOperations") String operation,
        @ForAll @IntRange(min = 0, max = 5) int itemCount) {
        boolean mustBeEmptyItems = "sources".equals(operation) || "preferences".equals(operation)
            || "cancelOrder".equals(operation);
        int validItems = mustBeEmptyItems ? 0 : itemCount;
        String toolUuid = UUID.randomUUID()
            .toString();

        NBTTagCompound valid = buildEnvelope(id, toolUuid, slot, dimension, sourcesMask, operation, validItems);
        assertTrue(HologramMaterialStockWire.valid(valid));

        // 1. Null tag rejected.
        assertFalse(HologramMaterialStockWire.valid(null));

        // 2. Root key count != 10 rejected (extra key and missing key).
        NBTTagCompound extraKey = (NBTTagCompound) valid.copy();
        extraKey.setInteger("extra", 1);
        assertFalse(HologramMaterialStockWire.valid(extraKey));

        NBTTagCompound missingKey = (NBTTagCompound) valid.copy();
        missingKey.removeTag("order");
        assertFalse(HologramMaterialStockWire.valid(missingKey));

        // 3. Non-positive id rejected.
        NBTTagCompound badId = (NBTTagCompound) valid.copy();
        badId.setLong("id", 0L);
        assertFalse(HologramMaterialStockWire.valid(badId));

        // 4. Non-canonical (uppercase) or malformed UUID rejected.
        NBTTagCompound upperUuid = (NBTTagCompound) valid.copy();
        upperUuid.setString("tool", toolUuid.toUpperCase(Locale.ROOT));
        assertFalse(HologramMaterialStockWire.valid(upperUuid));

        NBTTagCompound badUuid = (NBTTagCompound) valid.copy();
        badUuid.setString("tool", "not-a-uuid");
        assertFalse(HologramMaterialStockWire.valid(badUuid));

        // 5. Slot outside [0, 8] rejected.
        NBTTagCompound lowSlot = (NBTTagCompound) valid.copy();
        lowSlot.setInteger("slot", -1);
        assertFalse(HologramMaterialStockWire.valid(lowSlot));

        NBTTagCompound highSlot = (NBTTagCompound) valid.copy();
        highSlot.setInteger("slot", 9);
        assertFalse(HologramMaterialStockWire.valid(highSlot));

        // 6. Invalid sources bitmask rejected.
        NBTTagCompound badMask = (NBTTagCompound) valid.copy();
        badMask.setInteger("sources", 128);
        assertFalse(HologramMaterialStockWire.valid(badMask));

        NBTTagCompound badPriorityMask = (NBTTagCompound) valid.copy();
        badPriorityMask.setInteger("sources", 3 << 3);
        assertFalse(HologramMaterialStockWire.valid(badPriorityMask));

        // 7. Unknown operation rejected.
        NBTTagCompound badOp = (NBTTagCompound) valid.copy();
        badOp.setString("operation", "deleteAll");
        assertFalse(HologramMaterialStockWire.valid(badOp));

        // 8. Non-empty items on settings or cancellation requests are rejected.
        if (mustBeEmptyItems) {
            NBTTagCompound nonEmpty = buildEnvelope(id, toolUuid, slot, dimension, sourcesMask, operation, 1);
            assertFalse(HologramMaterialStockWire.valid(nonEmpty));
        }

        // 9. Items exceeding MAX_ROWS (1024) rejected.
        NBTTagCompound tooManyItems = buildEnvelope(
            id,
            toolUuid,
            slot,
            dimension,
            sourcesMask,
            "stock",
            HologramMaterialStockWire.MAX_ROWS + 1);
        assertFalse(HologramMaterialStockWire.valid(tooManyItems));
    }

    @Property(tries = 126)
    void projectionOrdersAreBoundToTheCheckedBill(@ForAll boolean locked, @ForAll boolean voucher,
        @ForAll @IntRange(min = 1) int copies) {
        String tool = UUID.randomUUID()
            .toString();
        String sha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
        NBTTagCompound request = buildEnvelope(1, tool, 0, 0, 7, "stock", 0);
        var p = new NBTTagCompound();
        request.setTag("projection", p);
        p.setString(
            "source",
            UUID.randomUUID()
                .toString());
        p.setString("sha", sha);
        p.setIntArray("anchor", locked ? new int[] { 2, 3, 4 } : new int[0]);
        p.setIntArray("pose", new int[] { 1, 0 });
        p.setIntArray("bindings", new int[0]);
        p.setBoolean("voucher", voucher);
        p.setBoolean("preview", true);
        p.setInteger("copies", copies);
        assertTrue(HologramMaterialStockWire.valid(request));
        p.setInteger("copies", 0);
        assertFalse(HologramMaterialStockWire.valid(request));
        p.setInteger("copies", copies);
        p.setBoolean("preview", false);
        assertEquals(locked && copies == 1, HologramMaterialStockWire.valid(request));
        p.setInteger("copies", 1);
        assertEquals(locked, HologramMaterialStockWire.valid(request));
        p.setBoolean("preview", true);
        p.setInteger("copies", copies);
        request.setString("operation", "order");
        assertFalse(HologramMaterialStockWire.valid(request));
        var snapshot = new NBTTagCompound();
        snapshot.setString(
            "id",
            UUID.randomUUID()
                .toString());
        snapshot.setString("kind", "structure");
        snapshot.setString("name", "controller");
        snapshot.setTag("icon", new NBTTagCompound());
        snapshot.setString("sha", sha);
        snapshot.setInteger("x", locked ? 2 : 0);
        snapshot.setInteger("y", locked ? 3 : 0);
        snapshot.setInteger("z", locked ? 4 : 0);
        snapshot.setBoolean("locked", locked);
        snapshot.setBoolean("voucher", voucher);
        snapshot.setBoolean("previewOnly", true);
        snapshot.setInteger("previewCopies", copies);
        request.setTag("snapshot", snapshot);
        assertTrue(HologramMaterialStockWire.valid(request));
        for (String flag : new String[] { "locked", "voucher", "previewOnly" }) {
            snapshot.setBoolean(flag, !snapshot.getBoolean(flag));
            assertFalse(HologramMaterialStockWire.valid(request));
            snapshot.setBoolean(flag, !snapshot.getBoolean(flag));
        }
        snapshot.setInteger("previewCopies", copies == 1 ? 2 : 1);
        assertFalse(HologramMaterialStockWire.valid(request));
        snapshot.setInteger("previewCopies", copies);
        assertTrue(HologramMaterialStockWire.valid(request));
        var other = (NBTTagCompound) request.copy();
        other.getCompoundTag("projection")
            .setIntArray("pose", new int[] { 2 });
        assertFalse(HologramMaterialStockWire.valid(other));
        other = (NBTTagCompound) request.copy();
        other.removeTag("projection");
        assertFalse(HologramMaterialStockWire.valid(other));
        var forged = new NBTTagList();
        forged.appendTag(new NBTTagCompound());
        request.setTag("items", forged);
        assertFalse(HologramMaterialStockWire.valid(request));
    }

    private static NBTTagCompound buildEnvelope(long id, String tool, int slot, int dimension, int sources,
        String operation, int itemCount) {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("action", "serverRules");
        tag.setInteger(HologramMaterialStockWire.MARKER, 1);
        tag.setLong("id", id);
        tag.setString("tool", tool);
        tag.setInteger("slot", slot);
        tag.setInteger("dimension", dimension);
        tag.setInteger("sources", sources);
        tag.setString("operation", operation);
        NBTTagList items = new NBTTagList();
        for (int i = 0; i < itemCount; i++) {
            NBTTagCompound row = new NBTTagCompound();
            row.setLong("required", i + 1L);
            items.appendTag(row);
        }
        tag.setTag("items", items);
        tag.setString("order", "");
        return tag;
    }

    @Provide
    Arbitrary<List<int[]>> boxCommands() {
        Arbitrary<int[]> box = Combinators.combine(
            Arbitraries.integers()
                .between(-20, 20),
            Arbitraries.integers()
                .between(0, 40),
            Arbitraries.integers()
                .between(-20, 20),
            Arbitraries.integers()
                .between(-20, 20),
            Arbitraries.integers()
                .between(0, 40),
            Arbitraries.integers()
                .between(-20, 20),
            Arbitraries.integers()
                .between(0, 1))
            .as((x1, y1, z1, x2, y2, z2, m) -> new int[] { x1, y1, z1, x2, y2, z2, m });
        return box.list()
            .ofMinSize(1)
            .ofMaxSize(6);
    }

    @Provide
    Arbitrary<List<int[]>> smallBoxes() {
        Arbitrary<int[]> box = Combinators.combine(
            Arbitraries.integers()
                .between(-6, 6),
            Arbitraries.integers()
                .between(-6, 6),
            Arbitraries.integers()
                .between(-6, 6),
            Arbitraries.integers()
                .between(-6, 6),
            Arbitraries.integers()
                .between(-6, 6),
            Arbitraries.integers()
                .between(-6, 6),
            Arbitraries.integers()
                .between(0, 1))
            .as((x1, y1, z1, x2, y2, z2, m) -> new int[] { x1, y1, z1, x2, y2, z2, m });
        return box.list()
            .ofMinSize(1)
            .ofMaxSize(5);
    }

    @Provide
    Arbitrary<List<int[]>> samplePoints() {
        Arbitrary<int[]> pt = Combinators.combine(
            Arbitraries.integers()
                .between(-8, 8),
            Arbitraries.integers()
                .between(-8, 8),
            Arbitraries.integers()
                .between(-8, 8))
            .as((x, y, z) -> new int[] { x, y, z });
        return pt.list()
            .ofMinSize(8)
            .ofMaxSize(24);
    }

    @Provide
    Arbitrary<Integer> validSourceMasks() {
        return Combinators.combine(
            Arbitraries.integers()
                .between(0, 7),
            Arbitraries.integers()
                .between(0, 2),
            Arbitraries.integers()
                .between(0, 2))
            .as((flags, prio, rec) -> flags | (prio << 3) | (rec << 5));
    }

    @Provide
    Arbitrary<String> validOperations() {
        return Arbitraries.of("stock", "order", "cancelOrder", "sources", "preferences");
    }
}
