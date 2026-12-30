// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.gen.structure.StructureBoundingBox;

import org.junit.jupiter.api.Test;

class HologramCellPickingTest {

    private static final int[][] POINTS = { { -18, -3, -17 }, { 2, 2, 3 }, { -9, -2, -12 }, { 1, 0, 2 }, { 1, 3, 2 },
        { 3, 2, 3 }, { 2, 2, 4 }, { 0, 1, 0 }, { -25, -3, -17 } };

    private static HologramState draft(String source) {
        NBTTagCompound data = new NBTTagCompound();
        data.setString("session", "unchanged");
        data.setString("libraryLocalId", source);
        data.setBoolean("virtual", true);
        data.setInteger("x", 101);
        data.setInteger("y", -32);
        data.setInteger("z", 300);
        NBTTagList cells = new NBTTagList();
        for (int i = 0; i < POINTS.length; i++) {
            NBTTagCompound c = new NBTTagCompound();
            int[] p = POINTS[i];
            c.setInteger("x", 101 + p[0]);
            c.setInteger("y", -32 + p[1]);
            c.setInteger("z", 300 + p[2]);
            c.setInteger("dx", p[0]);
            c.setInteger("dy", p[1]);
            c.setInteger("dz", p[2]);
            c.setString("wantId", "minecraft:stone");
            c.setInteger("wantMeta", i == 0 || i == 2 || i == 3 || i == 8 ? 0 : 1);
            if (i == 2) c.setString("exactIdentity", "gt:other");
            c.setString("structureId", i < 3 ? "first" : "second");
            c.setString("family", "declared:fixture");
            cells.appendTag(c);
        }
        data.setTag("cells", cells);
        return new HologramState(data);
    }

    @Test
    void sparseReversedAndConsecutiveRanges() {
        HologramState state = draft("a");
        HologramSelection s = new HologramSelection();
        s.pickCell(state, 0, false);
        int version = s.version();
        StructureBoundingBox hover = s.rangeBounds(state, 1);
        assertEquals(version, s.version());
        assertArrayEquals(
            new int[] { 83, -35, 283, 103, -30, 303 },
            new int[] { hover.minX, hover.minY, hover.minZ, hover.maxX, hover.maxY, hover.maxZ });
        s.pickRange(state, 1, false);
        assertArrayEquals(new int[] { 0, 1, 2, 3, 7 }, s.indices());
        s.pickRange(state, 2, false);
        assertArrayEquals(new int[] { 0, 2 }, s.indices());
        s.pickCell(state, 1, false);
        s.pickRange(state, 0, false);
        assertArrayEquals(new int[] { 0, 1, 2, 3, 7 }, s.indices());
        assertNull(s.rangeBounds(state, -1));
    }

    @Test
    void everyOrderedPairAgreesWithTheSparseVolumeOracleAndHover() {
        HologramState state = draft("a");
        HologramSelection s = new HologramSelection();
        for (int a = 0; a < POINTS.length; a++) for (int b = 0; b < POINTS.length; b++) {
            s.pickCell(state, a, false);
            StructureBoundingBox hover = s.rangeBounds(state, b);
            s.pickRange(state, b, false);
            int count = 0;
            for (int i = 0; i < POINTS.length; i++) {
                boolean inside = true;
                for (int axis = 0; axis < 3; axis++)
                    inside &= (POINTS[i][axis] - POINTS[a][axis]) * (POINTS[i][axis] - POINTS[b][axis]) <= 0;
                HologramState.Cell c = state.cells.get(i);
                assertEquals(inside, hover.isVecInside(c.x, c.y, c.z));
                assertEquals(inside, s.contains(i));
                if (inside) count++;
            }
            assertEquals(count, s.size());
        }
    }

    @Test
    void ctrlRemovalSetsAnchorAndCtrlRangeUnions() {
        HologramState state = draft("a");
        HologramSelection s = new HologramSelection();
        s.pickCell(state, 8, false);
        s.pickCell(state, 1, true);
        s.pickCell(state, 1, true);
        assertArrayEquals(new int[] { 8 }, s.indices());
        s.pickRange(state, 3, true);
        assertArrayEquals(new int[] { 8, 1, 3 }, s.indices());
        s.pickRange(state, 3, false);
        assertArrayEquals(new int[] { 1, 3 }, s.indices());
    }

    @Test
    void projectionWideTypeIsExactAndAddIsIdempotent() {
        HologramState state = draft("a");
        HologramSelection s = new HologramSelection();
        s.pickCell(state, 3, false);
        assertArrayEquals(new int[] { 3 }, s.indices()); // no implicit declared family
        s.pickSameType(state, 3, false);
        assertArrayEquals(new int[] { 3, 0, 8 }, s.indices()); // across memberships; exact ID and metadata
        s.pickCell(state, 1, true);
        s.pickSameType(state, 8, true);
        assertArrayEquals(new int[] { 3, 0, 8, 1 }, s.indices());
        s.pickRange(state, 0, false);
        assertArrayEquals(new int[] { 0, 8 }, s.indices());
    }

    @Test
    void firstShiftClearRestoreAndSwitchDraft() {
        HologramState a = draft("a"), b = draft("b");
        HologramSelection s = new HologramSelection();
        s.rangeBounds(a, 8);
        s.pickRange(a, 3, false);
        assertArrayEquals(new int[] { 3 }, s.indices());
        s.pickRange(a, 1, false);
        assertArrayEquals(new int[] { 1, 3 }, s.indices());
        s.load(s.indices(), s.first(), a.cells.size()); // original server ACK, first != anchor
        s.pickRange(a, 3, false);
        assertArrayEquals(new int[] { 3 }, s.indices());
        s.clear();
        assertNull(s.center(a));
        s.load(new int[] { 0, 7 }, 0, a.cells.size()); // restored selection is not a point pick
        s.pickRange(a, 8, true);
        assertArrayEquals(new int[] { 0, 7, 8 }, s.indices());
        assertNull(s.center(b));
        assertEquals(103, s.rangeBounds(b, 1).minX);
        s.pickRange(b, 1, true); // same session and ranks; different draft
        assertArrayEquals(new int[] { 1 }, s.indices());
    }

    @Test
    void centerIsWorldArithmeticMeanAndStableWithoutMembershipChanges() {
        HologramState state = draft("a");
        HologramSelection s = new HologramSelection();
        s.pickRange(state, 0, false);
        s.pickRange(state, 1, false);
        HologramSelection.Center center = s.center(state);
        // Five occupied cells, not the midpoint of the bounding box.
        assertEquals(96.7, center.x, 1e-10);
        assertEquals(-31.9, center.y, 1e-10);
        assertEquals(295.7, center.z, 1e-10);
        s.rangeBounds(state, 8);
        s.retain(state.cells.size());
        s.pickRange(state, 1, false);
        s.load(s.indices(), 0, state.cells.size());
        assertSame(center, s.center(state));
        s.pickCell(state, 8, true);
        assertNotSame(center, s.center(state));
        s.clear();
        assertNull(s.center(state));
    }

    @Test
    void externalClearDropsAnchorButAckOfCtrlToggledEmptyDoesNot() {
        HologramState state = draft("a");
        HologramSelection s = new HologramSelection();
        s.pickCell(state, 0, false);
        s.load(new int[0], -1, state.cells.size());
        s.pickRange(state, 1, false);
        assertArrayEquals(new int[] { 1 }, s.indices());
        s.pickCell(state, 0, false);
        s.pickCell(state, 0, true);
        s.load(new int[0], -1, state.cells.size());
        s.pickRange(state, 1, false);
        assertArrayEquals(new int[] { 0, 1, 2, 3, 7 }, s.indices());
    }

    @Test
    void changingPrimaryAloneDoesNotRecomputeCenter() {
        HologramState state = draft("a");
        HologramSelection s = new HologramSelection();
        s.pickSameType(state, 0, false);
        HologramSelection.Center before = s.center(state);
        s.pickSameType(state, 8, false);
        assertEquals(8, s.first());
        assertSame(before, s.center(state));
    }

    @Test
    void existingDragAndScopedCommandsRemainDistinct() {
        HologramState state = draft("a");
        HologramSelection s = new HologramSelection();
        s.previewClick(state, 0, "", false, false);
        assertArrayEquals(new int[] { 0, 1, 2 }, s.indices());
        s.selectRelated(state, false);
        assertArrayEquals(new int[] { 0 }, s.indices());
        s.box(state, 1, 0, false);
        assertArrayEquals(new int[] { 0, 1, 2, 3, 7 }, s.indices());
        assertEquals(1, s.corner());
        s.all(state);
        HologramSelection.Center center = s.center(state);
        s.all(state);
        assertSame(center, s.center(state));
    }

    @Test
    void sumDoesNotOverflowAtPlayableWorldCoordinates() {
        NBTTagCompound data = new NBTTagCompound();
        NBTTagList cells = new NBTTagList();
        for (int i = 0; i < 100; i++) {
            NBTTagCompound cell = new NBTTagCompound();
            cell.setInteger("x", 29990000 + i);
            cell.setInteger("dx", i);
            cells.appendTag(cell);
        }
        data.setTag("cells", cells);
        HologramState state = new HologramState(data);
        HologramSelection s = new HologramSelection();
        s.all(state);
        assertEquals(29990050.0, s.center(state).x);
    }

    private static HologramState topology(HologramState base, int count, int rank, int dx) {
        NBTTagCompound patch = new NBTTagCompound();
        patch.setBoolean("partial", true);
        patch.setBoolean("topology", true);
        patch.setString("session", base.session);
        patch.setString("generation", base.data.getString("generation"));
        patch.setLong("baseRevision", base.data.getLong("planRevision"));
        patch.setLong("planRevision", base.data.getLong("planRevision") + 1);
        patch.setInteger("baseCellCount", base.cells.size());
        patch.setInteger("cellCount", count);
        NBTTagList rows = new NBTTagList();
        if (rank >= 0) {
            NBTTagCompound c = base.cells.get(rank < base.cells.size() ? rank : 0)
                .tag();
            c.setInteger("index", rank);
            c.setInteger("x", base.data.getInteger("x") + dx);
            c.setInteger("dx", dx);
            rows.appendTag(c);
        }
        patch.setTag("cells", rows);
        return HologramState.apply(base, patch);
    }

    @Test
    void restoringControllerOffsetsPreservesOnlyAnExistingSameDraftPoint() {
        HologramState state = draft("a");
        HologramSelection s = new HologramSelection();
        s.pickCell(state, 0, false);
        s.pickRange(state, 3, false);
        NBTTagCompound metadata = new NBTTagCompound();
        metadata.setInteger("displayRevision", 2);
        HologramState next = state.withMetadata(metadata);
        new HologramControllerSelection(next, s, s.controllerOffsets(state));
        assertEquals(83, s.rangeBounds(next, 2).minX);
        s.pickRange(next, 2, false);
        assertArrayEquals(new int[] { 0, 2 }, s.indices());

        s.pickCell(next, 0, true); // Explicit point stays at 0 although its offset is absent from the selection.
        s.restoreController(next, s.controllerOffsets(next));
        s.pickRange(next, 2, false);
        assertArrayEquals(new int[] { 0, 2 }, s.indices());

        HologramState removed = topology(next, next.cells.size(), 0, 900);
        s.restoreController(removed, s.controllerOffsets(next));
        s.pickRange(removed, 2, false); // The former anchor position no longer exists.
        assertArrayEquals(new int[] { 2 }, s.indices());
        HologramState other = draft("b");
        s.restoreController(other, s.controllerOffsets(removed));
        s.pickRange(other, 1, false);
        assertArrayEquals(new int[] { 1 }, s.indices());
    }

    @Test
    void unrelatedTopologyDoesNotRescanTheSelectionButMovedAndRemovedMembersDo() {
        HologramState state = draft("a");
        HologramSelection s = new HologramSelection();
        s.pickCell(state, 2, false);
        s.pickCell(state, 8, true);
        HologramSelection.Center cached = s.center(state);
        assertEquals(84.5, cached.x);
        for (int i = 0; i < 8; i++) {
            int count = state.cells.size();
            state = topology(state, count + 1, count, 1000 + i);
            if ((i & 1) == 0) s.bindMaterials(state); // Also cover center reads before the next explicit bind.
            s.load(new int[] { 2, 8 }, 2, count + 1);
            assertSame(cached, s.center(state));
        }
        state = topology(state, state.cells.size(), 2, 800);
        HologramSelection.Center moved = s.center(state);
        assertNotSame(cached, moved);
        assertEquals(489.0, moved.x);
        state = topology(state, 8, -1, 0); // rank 8 is in the truncated tail, not changedIndices
        HologramSelection.Center truncated = s.center(state);
        assertNotSame(moved, truncated);
        assertEquals(901.5, truncated.x);
        s.retain(8);
        assertArrayEquals(new int[] { 2 }, s.indices());
    }
}
