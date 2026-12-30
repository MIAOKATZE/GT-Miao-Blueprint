// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.api.ClientRendering;
import com.miaokatze.gtmb.api.GTMBExtensions;
import com.miaokatze.gtmb.client.compat.botania.BotaniaClientCompatibility;
import com.miaokatze.gtmb.client.compat.cookingforblockheads.CookingForBlockheadsClientCompatibility;
import com.miaokatze.gtmb.client.compat.floodlights.FloodLightsClientCompatibility;
import com.miaokatze.gtmb.hologram.HologramBlueprintArtifact;
import com.miaokatze.gtmb.hologram.HologramBlueprintCompactCodec;
import com.miaokatze.gtmb.hologram.HologramLocalBlueprintDocument;
import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.gtmb.testutil.SimpleAssert;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteSpatialIndex;

/** Validates front-face identity without a GL context or mutable GT prototypes. */
public final class HologramRenderingRegression {

    private HologramRenderingRegression() {}

    public static void run() {
        previewOutlineDensity();
        anchorRenderIdentity();
        problemOutlines();
        outlineSubmissions();
        currentSiteOutlines();
        completePreviewMaterial();
        try {
            HologramPreviewOwnershipRegression.run();
            HologramWorldProjectionMatchRegression.run();
        } catch (Exception failure) {
            throw new AssertionError("native world projection matching", failure);
        }
        occupancyBoundary();
        editorDescriptorOwnership();
        worldRegionCandidates();
        worldIndexPublications();
        localWorldRegionHalo();
        sourceSwitchFence();
        cameraNavigationWhilePreparing();
        nativeRayQuery();
        standardLineBatchBoundary();
        for (int front = 0; front < 6; front++) {
            boolean[] seen = new boolean[6];
            for (int side = 0; side < 6; side++) {
                int source = HologramTextures.inventorySide(front, side);
                SimpleAssert.that(source >= 0 && source < 6, "every world face resolves to an inventory face");
                SimpleAssert.that(!seen[source], "orientation never duplicates or loses an inventory face");
                seen[source] = true;
            }
            SimpleAssert.eq(
                4,
                HologramTextures.inventorySide(front, front),
                "GT inventory WEST front follows the actual world front");
            SimpleAssert
                .eq(5, HologramTextures.inventorySide(front, front ^ 1), "inventory rear remains opposite the front");
        }
        for (int side = 0; side < 6; side++) {
            SimpleAssert
                .eq(side, HologramTextures.inventorySide(-1, side), "old snapshots without orientation remain safe");
        }
        NBTTagCompound cellData = new NBTTagCompound();
        cellData.setInteger("actualFacing", 3);
        cellData.setInteger("targetFacing", 5);
        cellData.setInteger("hatchFacing", 2);
        HologramState.Cell cell = new HologramState.Cell(0, cellData);
        SimpleAssert.eq(3, cell.actualFacing, "current preview retains the actual front");
        SimpleAssert.eq(5, cell.targetFacing, "target preview retains its independent planned front");
    }

    private static void previewOutlineDensity() {
        SimpleAssert.eq(
            0f,
            MiaoVisonLiteRenderer.previewOutlineDensity(1, 1, 1),
            "subpixel default grids do not cover their material");
        SimpleAssert.eq(
            0f,
            MiaoVisonLiteRenderer.previewOutlineDensity(2, 9, 9),
            "two physical pixels is the hidden-grid boundary");
        SimpleAssert.eq(
            .5f,
            MiaoVisonLiteRenderer.previewOutlineDensity(4, 9, 9),
            "four physical pixels gives half default wire opacity");
        SimpleAssert.eq(
            1f,
            MiaoVisonLiteRenderer.previewOutlineDensity(6, 9, 9),
            "six physical pixels restores the existing close view");
        SimpleAssert.eq(
            1f,
            MiaoVisonLiteRenderer.previewOutlineDensity(8, 0, 8),
            "an exactly head-on axis does not suppress a readable top view");
        float small = MiaoVisonLiteRenderer.previewOutlineDensity(3, 4, 5);
        float enlarged = MiaoVisonLiteRenderer.previewOutlineDensity(6, 8, 10);
        SimpleAssert
            .that(small > 0 && enlarged > small, "zoom or framebuffer scaling restores the same cached grid gradually");
        SimpleAssert.eq(
            0f,
            MiaoVisonLiteRenderer.previewOutlineAlpha(false, false),
            "ordinary material wireframes are skipped");
        SimpleAssert.eq(
            0f,
            MiaoVisonLiteRenderer.previewOutlineAlpha(false, false),
            "ordinary cells stay without a wireframe even at close zoom");
        SimpleAssert.eq(
            1f,
            MiaoVisonLiteRenderer.previewOutlineAlpha(true, false),
            "chosen cells keep their full highlight at every zoom");
        SimpleAssert.eq(
            0f,
            MiaoVisonLiteRenderer.previewOutlineAlpha(false, false),
            "related but unselected cells are ordinary cells");
        SimpleAssert.eq(
            0f,
            MiaoVisonLiteRenderer.previewOutlineAlpha(false, false),
            "ordinary explicit air has no automatic wireframe");
        SimpleAssert.eq(
            .45f,
            MiaoVisonLiteRenderer.previewOutlineAlpha(false, true),
            "diagnostic models retain a visible wireframe");
    }

    private static void anchorRenderIdentity() {
        var item = new ItemStack(Blocks.stone).writeToNBT(new NBTTagCompound());
        for (int mask = 0; mask < 4; mask++) {
            var row = new NBTTagCompound();
            row.setBoolean("anchor", true);
            row.setString("id", "minecraft:stone");
            row.setString("wantId", "minecraft:stone");
            row.setTag("targetStack", item);
            if ((mask & 1) != 0) row.setTag("actualStack", item);
            if ((mask & 2) != 0) row.setTag("actualDisplay", new NBTTagCompound());
            var descriptor = new HologramState.DescriptorTemplate(row, true);
            var cell = new HologramState.Cell(-1, descriptor, null, true, 0, 0, 0, 0, 0, 0);
            for (boolean current : new boolean[] { false, true }) SimpleAssert.that(
                HologramNativeDifference.renderActual(cell, current) == (mask != 0),
                "An anchor needs installed visual evidence before it can hide the blueprint's target identity");
        }
    }

    private static void problemOutlines() {
        for (String status : new String[] { "", "pending", "unknown", "unsupported", "missing", "satisfied", "placed",
            "replaced", "removed" }) {
            NBTTagCompound row = boundaryCell(0, 0, 0, "minecraft:stone");
            row.setString("status", status);
            HologramState.Cell cell = new HologramState.Cell(0, row);
            boolean problem = MiaoVisonLiteRenderer.problemOutline(null, cell);
            SimpleAssert.that(!problem, "ordinary site state does not become a problem: " + status);
            SimpleAssert.eq(
                0,
                MiaoVisonLiteRenderer.previewOutlineVertices(false, problem),
                "ordinary UI bounds submit no line vertices: " + status);
            SimpleAssert.eq(
                24,
                MiaoVisonLiteRenderer.previewOutlineVertices(true, problem),
                "selecting an ordinary cell retains all twelve edges: " + status);
        }
        for (String status : new String[] { "occupied", "blocked", "failed", "invalid", "conflict", "protected" }) {
            NBTTagCompound row = boundaryCell(0, 0, 0, "minecraft:stone");
            row.setString("status", status);
            SimpleAssert.that(
                MiaoVisonLiteRenderer.problemOutline(null, new HologramState.Cell(0, row)),
                "real site/job problems retain their outline: " + status);
        }
        NBTTagCompound anchor = boundaryCell(0, 0, 0, "minecraft:stone");
        anchor.setBoolean("anchor", true);
        anchor.setString("status", "protected");
        SimpleAssert.that(
            !MiaoVisonLiteRenderer.problemOutline(null, new HologramState.Cell(0, anchor)),
            "the ordinary protected controller is not a conflicting target");
        for (String flag : new String[] { "sourceMissing", "missingBlock" }) {
            NBTTagCompound missing = boundaryCell(0, 0, 0, "minecraft:stone");
            missing.setString("status", "pending");
            missing.setBoolean(flag, true);
            SimpleAssert.that(
                MiaoVisonLiteRenderer.problemOutline(null, new HologramState.Cell(0, missing)),
                "unavailable sources remain problems even while pending: " + flag);
        }
        NBTTagCompound source = boundarySource("problem-outlines");
        NBTTagList rows = new NBTTagList();
        rows.appendTag(boundaryCell(17, -2, 31, "minecraft:stone"));
        NBTTagCompound unbuilt = boundaryCell(18, -2, 31, "minecraft:stone");
        unbuilt.setString("status", "missing");
        rows.appendTag(unbuilt);
        source.setTag("cells", rows);
        HologramState state = new HologramState(source);
        HologramJobVisuals.bind(state);
        try {
            SimpleAssert.that(
                !MiaoVisonLiteRenderer.problemOutline(state, state.cells.get(1)),
                "an absent site block has no problem outline before a failed receipt");
            NBTTagCompound receipt = new NBTTagCompound();
            receipt.setBoolean("jobDelta", true);
            receipt.setString("session", state.session);
            receipt.setLong("planRevision", state.data.getLong("planRevision"));
            receipt.setLong("batchSeq", 1);
            receipt.setLong("sequence", 1);
            receipt.setIntArray("ackIndices", new int[] { 0 });
            receipt.setIntArray("ackSuccesses", new int[] { 0 });
            NBTTagList statuses = new NBTTagList();
            statuses.appendTag(new net.minecraft.nbt.NBTTagString("placed"));
            receipt.setTag("ackStatuses", statuses);
            HologramJobVisuals.accept(state, receipt);
            SimpleAssert.that(
                MiaoVisonLiteRenderer.problemOutline(state, state.cells.get(0)),
                "failed placement receipts update the outline without changing material geometry");
            int[] actualFailureVertices = { 0 };
            SimpleAssert.eq(
                24,
                MiaoVisonLiteRenderer.emitPreviewOutline(
                    (ax, ay, az, bx, by, bz) -> actualFailureVertices[0] += 2,
                    state,
                    state.cells.get(0),
                    false,
                    true,
                    false,
                    new double[24],
                    1,
                    true),
                "a proven failed execution receipt still highlights the current-site view");
            SimpleAssert.eq(24, actualFailureVertices[0], "real receipt failure reaches the current-site vertex sink");
            receipt.setLong("sequence", 2);
            receipt.setIntArray("ackIndices", new int[] { 1 });
            NBTTagList missingStatuses = new NBTTagList();
            missingStatuses.appendTag(new net.minecraft.nbt.NBTTagString("missing"));
            receipt.setTag("ackStatuses", missingStatuses);
            HologramJobVisuals.accept(state, receipt);
            SimpleAssert.that(
                HologramJobVisuals.failed(state, state.cells.get(1))
                    && MiaoVisonLiteRenderer.problemOutline(state, state.cells.get(1)),
                "a failed missing-material receipt marks an originally missing site block as a problem");
            SimpleAssert.that(
                !HologramJobVisuals.failed(null, state.cells.get(1))
                    && !MiaoVisonLiteRenderer.problemOutline(null, state.cells.get(1)),
                "failed receipt evidence cannot escape its owning snapshot");
            LineTessellator tess = new LineTessellator();
            MiaoVisonLiteRenderer.emitWorldOutline(tess, state.cells.get(0), null);
            var batched = new LineTessellator();
            int limit = MiaoVisonLiteRenderer.previewLineBatchLimit(batched), used = 0;
            int[] offset = { 7, -3, 11 };
            for (int i = 0; i < 341; i++) {
                used = MiaoVisonLiteRenderer.reserveOutline(batched, used, limit);
                MiaoVisonLiteRenderer.emitWorldOutline(batched, state.cells.get(0), (i & 1) == 0 ? offset : null);
            }
            batched.draw();
            SimpleAssert.eq(java.util.Arrays.asList(4080, 4080, 24), batched.batches, "no partial boxes");
            for (int i = 0; i < batched.vertices.size(); i++) {
                var point = batched.vertices.get(i);
                var reference = tess.vertices.get(i % 24);
                for (int axis = 0; axis < 3; axis++) SimpleAssert.that(
                    point[axis] == reference[axis] + ((i / 24 & 1) == 0 ? offset[axis] : 0),
                    "static and moving edges retain order across submissions");
            }
            SimpleAssert.eq(24, tess.vertices.size(), "the real line emitter submits every edge endpoint");
            for (double[] point : tess.vertices) SimpleAssert.that(
                point[0] >= 17 && point[0] <= 18
                    && point[1] >= -2
                    && point[1] <= -1
                    && point[2] >= 31
                    && point[2] <= 32,
                "problem lines retain exact world-space voxel bounds");
        } finally {
            HologramJobVisuals.bind(null);
        }
    }

    /** Exercise the adapters' actual submission boundaries rather than merely rechecking their booleans. */
    private static void outlineSubmissions() {
        double[] points = new double[24];
        for (int i = 0; i < 8; i++) {
            points[i * 3] = i & 1;
            points[i * 3 + 1] = i >> 1 & 1;
            points[i * 3 + 2] = i >> 2;
        }
        LineTessellator tess = new LineTessellator();
        MiaoVisonLiteRenderer.OutlineLines lines = (ax, ay, az, bx, by, bz) -> {
            tess.addVertex(ax, ay, az);
            tess.addVertex(bx, by, bz);
        };
        for (String status : new String[] { "pending", "unknown", "unsupported", "missing", "satisfied" }) {
            NBTTagCompound row = boundaryCell(0, 0, 0, "minecraft:stone");
            row.setString("status", status);
            HologramState.Cell cell = new HologramState.Cell(0, row);
            SimpleAssert.eq(
                0,
                MiaoVisonLiteRenderer.emitPreviewOutline(lines, null, cell, false, true, false, points, 2),
                "ordinary and unresolved UI cells submit no edges: " + status);
            SimpleAssert.eq(0, tess.vertices.size(), "no hidden vertices reach the UI sink: " + status);
            SimpleAssert.eq(
                24,
                MiaoVisonLiteRenderer.emitPreviewOutline(lines, null, cell, false, true, true, points, 2),
                "selection submits the actual UI outline: " + status);
            SimpleAssert.eq(24, tess.vertices.size(), "selection reaches the real UI vertex sink");
            tess.vertices.clear();
        }
        for (String status : new String[] { "occupied", "blocked", "conflict", "protected", "failed" }) {
            NBTTagCompound row = boundaryCell(0, 0, 0, "minecraft:stone");
            row.setString("status", status);
            SimpleAssert.eq(
                24,
                MiaoVisonLiteRenderer
                    .emitPreviewOutline(lines, null, new HologramState.Cell(0, row), false, true, false, points, 2),
                "established conflicts and permission/execution failures submit UI edges: " + status);
            SimpleAssert.eq(24, tess.vertices.size(), "diagnostic edges reach the real UI vertex sink");
            tess.vertices.clear();
        }
        HologramState.Cell ordinary = new HologramState.Cell(0, boundaryCell(0, 0, 0, "minecraft:stone"));
        SimpleAssert.eq(
            0,
            MiaoVisonLiteRenderer.emitPreviewOutline(lines, null, ordinary, false, null, false, points, 2),
            "no model/material result means preparation is pending, not a proved rendering failure");
        SimpleAssert.eq(0, tess.vertices.size(), "pending model inputs do not submit any actual UI edges");
        SimpleAssert.eq(
            24,
            MiaoVisonLiteRenderer.emitPreviewOutline(lines, null, ordinary, false, false, false, points, 2),
            "resolved missing material submits the actual UI diagnostic");
        tess.vertices.clear();
        double[][] box = new double[8][3];
        for (int i = 0; i < 8; i++) System.arraycopy(points, i * 3, box[i], 0, 3);
        for (String id : new String[] { "body", "attachment:test", "hatch" }) {
            SimpleAssert.eq(
                0,
                MiaoVisonLiteRenderer.emitStructureOutline(tess, box, id, "", Collections.emptySet()),
                "ordinary group decoration submits no edges: " + id);
            SimpleAssert.eq(0, tess.vertices.size(), "ordinary group leaves the actual vertex sink empty");
            SimpleAssert.eq(
                24,
                MiaoVisonLiteRenderer.emitStructureOutline(tess, box, id, id, Collections.emptySet()),
                "explicit group selection keeps its actual outline");
            tess.vertices.clear();
        }
        SimpleAssert.eq(
            24,
            MiaoVisonLiteRenderer.emitStructureOutline(tess, box, "body", "", Collections.singleton("body")),
            "proven missing group sources keep their actual diagnostic edges");
        SimpleAssert.eq(24, tess.vertices.size(), "source diagnostic reaches the actual group sink");
    }

    private static void currentSiteOutlines() {
        int[] vertices = { 0 };
        MiaoVisonLiteRenderer.OutlineLines lines = (ax, ay, az, bx, by, bz) -> vertices[0] += 2;
        for (String status : new String[] { "unknown", "unsupported", "occupied", "blocked", "conflict", "protected",
            "failed" }) {
            NBTTagCompound row = boundaryCell(0, 0, 0, "minecraft:stone");
            row.setString("status", status);
            row.setBoolean("sourceMissing", true);
            HologramState.Cell cell = new HologramState.Cell(0, row);
            SimpleAssert.eq(
                0,
                MiaoVisonLiteRenderer
                    .emitPreviewOutline(lines, null, cell, false, true, false, new double[24], 1, true),
                "wrong target/source status cannot frame a valid installed model: " + status);
            SimpleAssert.eq(0, vertices[0], "current-site ordinary sink stays empty");
            SimpleAssert.eq(
                24,
                MiaoVisonLiteRenderer.emitPreviewOutline(lines, null, cell, false, true, true, new double[24], 1, true),
                "selection still emits the actual current-site edges");
            vertices[0] = 0;
        }
        HologramState.Cell normal = new HologramState.Cell(0, boundaryCell(0, 0, 0, "minecraft:stone"));
        SimpleAssert.eq(
            24,
            MiaoVisonLiteRenderer.emitPreviewOutline(lines, null, normal, false, false, false, new double[24], 1, true),
            "a resolved missing resource on the actual site remains a real problem");
        SimpleAssert.eq(24, vertices[0], "actual-site resource failure reaches the vertex sink");
    }

    private static final class LineTessellator extends Tessellator {

        final java.util.List<Integer> batches = new java.util.ArrayList<>();
        int first;

        @Override
        public void startDrawing(int mode) {
            SimpleAssert.eq(org.lwjgl.opengl.GL11.GL_LINES, mode, "outline primitive");
            first = vertices.size();
        }

        @Override
        public int draw() {
            batches.add(vertices.size() - first);
            return vertices.size() - first;
        }

        final java.util.List<double[]> vertices = new java.util.ArrayList<>();

        @Override
        public void addVertex(double x, double y, double z) {
            vertices.add(new double[] { x, y, z });
        }
    }

    private static void occupancyBoundary() {
        HologramSelectionOutline.Occupancy one = (x, y, z) -> x == 0 && y == 0 && z == 0;
        SimpleAssert.eq(
            4095,
            MiaoVisonLiteRenderer.boundaryEdges(0, 0, 0, one),
            "a lone occupied voxel has its twelve real edges");
        HologramSelectionOutline.Occupancy pair = (x, y, z) -> (x == 0 || x == 1) && y == 0 && z == 0;
        SimpleAssert.that(
            (MiaoVisonLiteRenderer.boundaryEdges(0, 0, 0, pair) & 1 << 1) == 0,
            "coplanar neighboring voxels do not add the shared vertical seam");
        HologramSelectionOutline.Occupancy ring = (x, y,
            z) -> y == 0 && x >= 0 && x <= 2 && z >= 0 && z <= 2 && (x != 1 || z != 1);
        SimpleAssert.that(
            (MiaoVisonLiteRenderer.boundaryEdges(0, 0, 0, ring) & 1 << 5) != 0,
            "an inner concave corner around a hole survives instead of becoming a bounding box");
        int original = 0, rotated = 0;
        for (int x = 0; x < 3; x++) for (int z = 0; z < 3; z++) if (ring.contains(x, 0, z)) {
            original += Integer.bitCount(MiaoVisonLiteRenderer.boundaryEdges(x, 0, z, ring));
            rotated += Integer
                .bitCount(MiaoVisonLiteRenderer.boundaryEdges(-z, 0, x, (rx, ry, rz) -> ring.contains(rz, ry, -rx)));
        }
        SimpleAssert.eq(original, rotated, "quarter turns preserve all hole and outer boundary segments");
        NBTTagCompound source = boundarySource("boundary");
        NBTTagList cells = new NBTTagList();
        cells.appendTag(boundaryCell(15, 0, 0, "minecraft:glass"));
        cells.appendTag(boundaryCell(-17, -16, -16, "minecraft:stone"));
        cells.appendTag(boundaryCell(16, 0, 0, "minecraft:stone"));
        cells.appendTag(boundaryCell(-16, -16, -16, "minecraft:glass"));
        source.setTag("cells", cells);
        var state = new HologramState(source);
        var geometry = new HologramRenderGeometry(state);
        SimpleAssert.eq(4, geometry.size(), "solid and transparent cells retain complete source coverage");
        for (var cell : state.cells) SimpleAssert.eq(
            cell.index,
            geometry.ordinalAt(cell.x, cell.y, cell.z),
            "spatial lookup preserves exact ordinals across positive/negative region seams");
        localBoundaryMasks();
    }

    private static void localBoundaryMasks() {
        java.util.Random random = new java.util.Random(793310L);
        for (int[] center : new int[][] { { -17, -17, -17 }, { -16, -16, -16 }, { -1, 0, 15 }, { 15, 16, -16 },
            { 0, -1, -17 }, { 7, -25, 24 } }) {
            for (int axis = 0; axis < 3; axis++) for (int plane = 0; plane < 256; plane++) {
                int occupied = 1 << 13, sourceBit = 0;
                for (int u = -1; u <= 1; u++) for (int v = -1; v <= 1; v++) {
                    if (u == 0 && v == 0) continue;
                    if ((plane & 1 << sourceBit++) == 0) continue;
                    int x = axis == 0 ? 0 : u;
                    int y = axis == 0 ? u : axis == 1 ? 0 : v;
                    int z = axis == 2 ? 0 : v;
                    occupied |= 1 << ((x + 1) * 9 + (y + 1) * 3 + z + 1);
                }
                assertLocalBoundary(center[0], center[1], center[2], occupied);
            }
            for (int sample = 0; sample < 512; sample++)
                assertLocalBoundary(center[0], center[1], center[2], random.nextInt(1 << 27) | 1 << 13);
        }
    }

    private static void editorDescriptorOwnership() {
        String json = "{\"schema\":2,\"blueprint\":{\"schema\":2,\"cells\":["
            + "{\"x\":15,\"y\":0,\"z\":0,\"block\":\"minecraft:stone\"},"
            + "{\"x\":16,\"y\":0,\"z\":0,\"block\":\"minecraft:stone\"}],\"palette\":[]}}";
        try {
            byte[] exact = HologramBlueprintCompactCodec
                .recompress(json.getBytes(StandardCharsets.UTF_8), HologramBlueprintArtifact.MAX_JSON_BYTES);
            var editor = HologramLocalBlueprintDocument.openForEditor(exact, "", () -> true)
                .editor();
            HologramState.Preparation prep = new HologramState.Preparation(
                editor.metadata(),
                true,
                new HologramBlueprintPreview.CompactCells(editor));
            prep.step(1, Long.MAX_VALUE);
            SimpleAssert.that(
                prep.firstDisplay() == null || prep.firstDisplay().plainDisplayExamples.isEmpty(),
                "an incomplete compact index cannot publish partial editable geometry");
            while (!prep.step(2, Long.MAX_VALUE)) {}
            HologramState state = prep.result();
            SimpleAssert.eq(1, state.plainDisplayExamples.size(), "one frozen appearance, even across region seams");
            HologramState.Cell first = state.cells.get(0), second = state.cells.get(1);
            SimpleAssert.that(first.descriptorIdentity() == second.descriptorIdentity(), "same template for topology");
            SimpleAssert.that(
                first.display(false) != second.display(false) && first.hintIcons != second.hintIcons
                    && first.candidates != second.candidates,
                "editor still owns its per-cell mutable values");
            first.display(false)
                .setInteger("test", 7);
            SimpleAssert.that(
                !second.display(false)
                    .hasKey("test"),
                "editing a row cannot modify its neighbor");
        } catch (IOException invalid) {
            throw new AssertionError(invalid);
        }
    }

    private static void assertLocalBoundary(int cx, int cy, int cz, int occupied) {
        java.util.BitSet[] regions = new java.util.BitSet[27];
        for (int dx = -1; dx <= 1; dx++) for (int dy = -1; dy <= 1; dy++) for (int dz = -1; dz <= 1; dz++) {
            int neighbor = (dx + 1) * 9 + (dy + 1) * 3 + dz + 1;
            if ((occupied & 1 << neighbor) == 0) continue;
            int x = cx + dx, y = cy + dy, z = cz + dz;
            int region = ((x >> 4) - (cx >> 4) + 1) * 9 + ((y >> 4) - (cy >> 4) + 1) * 3 + (z >> 4) - (cz >> 4) + 1;
            if (regions[region] == null) regions[region] = new java.util.BitSet();
            regions[region].set(((x & 15) << 8) | ((y & 15) << 4) | (z & 15));
        }
        HologramSelectionOutline.Occupancy cells = (x, y, z) -> {
            int dx = x - cx, dy = y - cy, dz = z - cz;
            return (occupied & 1 << ((dx + 1) * 9 + (dy + 1) * 3 + dz + 1)) != 0;
        };
        int expected = MiaoVisonLiteRenderer.boundaryEdges(cx, cy, cz, cells);
        int[] queried = { 0 };
        int world = MiaoVisonLiteRenderer.BoundaryNeighborhood.worldEdges(cx, cy, cz, (x, y, z) -> {
            int bit = 1 << ((x - cx + 1) * 9 + (y - cy + 1) * 3 + z - cz + 1);
            if ((queried[0] & bit) != 0) throw new AssertionError("repeated world outline occupancy read");
            queried[0] |= bit;
            return cells.contains(x, y, z);
        });
        SimpleAssert.eq(expected, world, "world outline preserves exact per-cell edge ownership");
        SimpleAssert.eq(19, Integer.bitCount(queried[0]), "world outline reads only the center and 18 neighbors");
        SimpleAssert.eq(
            0,
            MiaoVisonLiteRenderer.BoundaryNeighborhood
                .worldEdges(cx, cy, cz, (x, y, z) -> (x != cx || y != cy || z != cz) && cells.contains(x, y, z)),
            "removed center owns no edge even with adjacent occupied cells");
        int local = ((cx & 15) << 8) | ((cy & 15) << 4) | (cz & 15);
        int actual = MiaoVisonLiteRenderer.BoundaryNeighborhood.edges(regions, local);
        SimpleAssert.eq(expected, actual, "all twelve edge positions match the original ownership and crease rule");
    }

    /** A metadata receipt may arrive between any two cooperative world-index slices. No GL context is needed. */
    static void worldIndexPublications() {
        var source = boundarySource("world-source-publication");
        var rows = new NBTTagList();
        for (int i = 0; i < 1000; i++) rows.appendTag(haloRow(i, 0, 0, "minecraft:stone"));
        source.setTag("cells", rows);
        var before = new HologramState(source);
        var transform = new MiaoVisonLiteRenderer.WorldTransform(0, 0, 0, null, new int[3]);
        try (var owner = new HologramWorldMesh()) {
            owner.prepare(before, null, Integer.MAX_VALUE, transform);
            var status = new NBTTagCompound();
            status.setString("status", "metadata-only");
            var after = before.withMetadata(status);
            owner.snapshotChanged(before, after, Collections.emptySet());
            owner.prepare(after, null, Integer.MAX_VALUE, transform);
            SimpleAssert.that(
                owner.pendingSections() == 0 && owner.compilations() == 0,
                "metadata publication retains native source owner without model compilation");
            SimpleAssert.that(
                after.cells == before.cells && after.regions == before.regions,
                "metadata retains original coordinate/index identity");
            owner.jobVisualChanged(after, new int[] { 15 });
            SimpleAssert.that(
                owner.sectionDirty(new HologramRegionCache.Key(0, 0, 0))
                    && owner.sectionDirty(new HologramRegionCache.Key(1, 0, 0))
                    && !owner.sectionDirty(new HologramRegionCache.Key(62, 0, 0)),
                "execution receipt invalidates only its source section and boundary dependency");
            int pending = owner.pendingSections();
            owner.jobVisualChanged(after, new int[] { 15 });
            SimpleAssert.eq(pending, owner.pendingSections(), "repeated event merges bounded section work");
            owner.jobVisualChanged(before, new int[] { 31 });
            SimpleAssert.eq(pending, owner.pendingSections(), "another presentation cannot dirty native source");
        }
    }

    static void localWorldRegionHalo() {
        var source = boundarySource("native-neighbor-scope");
        var rows = new NBTTagList();
        rows.appendTag(haloRow(-1, 15, 15, "minecraft:stone"));
        rows.appendTag(haloRow(0, 15, 15, "minecraft:glass"));
        rows.appendTag(haloRow(0, 16, 15, "minecraft:stone"));
        rows.appendTag(haloRow(0, 16, 16, "minecraft:stone"));
        rows.appendTag(haloRow(256, 2, 2, "minecraft:stone"));
        source.setTag("cells", rows);
        var state = new HologramState(source);
        var geometry = new HologramRenderGeometry(state);
        {
            var access = new HologramBlockAccess(geometry, false);
            SimpleAssert.eq(
                net.minecraft.init.Blocks.stone,
                access.getBlock(-1, 15, 15),
                "negative source section provides native material");
            SimpleAssert.eq(
                net.minecraft.init.Blocks.glass,
                access.getBlock(0, 15, 15),
                "native neighbor access crosses positive/negative section seam with real transparency");
            SimpleAssert.eq(
                net.minecraft.init.Blocks.stone,
                access.getBlock(0, 16, 16),
                "native renderer can query shape dependencies across a three-axis source boundary");
            SimpleAssert.eq(
                net.minecraft.init.Blocks.air,
                access.getBlock(-2, 15, 15),
                "nonmember neighbors use isolated air semantics instead of reading neighboring machines");
        }
        {
            var masked = new HologramBlockAccess(geometry, false, (ordinal, x, y, z, cell) -> ordinal != 1);
            SimpleAssert.eq(
                net.minecraft.init.Blocks.air,
                masked.getBlock(0, 15, 15),
                "a hidden matched neighbor no longer occludes an unmatched world target");
            SimpleAssert.eq(
                net.minecraft.init.Blocks.stone,
                masked.getBlock(-1, 15, 15),
                "independent target remains available when one neighbor is masked");
        }
        int[] visited = { 0 };
        for (var section : geometry.sections()) {
            for (int start = 0; start < geometry.sectionSize(section); start++) {
                int[] one = { 0 };
                geometry.visit(section, start, 1, (ordinal, x, y, z, cell) -> {
                    one[0]++;
                    visited[0]++;
                    SimpleAssert
                        .eq(ordinal, geometry.ordinalAt(x, y, z), "native bounded view retains exact pick ordinal");
                });
                SimpleAssert.eq(1, one[0], "one-cell window consumes exactly its bounded source slice");
            }
        }
        SimpleAssert.eq(state.cells.size(), visited[0], "all source geometry is consumed exactly once");
        try {
            stockDeferredWorldBridges(state);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("native bridge generation ownership", failure);
        }
    }

    private static void stockDeferredWorldBridges(HologramState state) throws ReflectiveOperationException {
        Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        var unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        List<GTMBExtensions.Registration> registrations = new java.util.ArrayList<>();
        try (var owner = new HologramWorldMesh()) {
            var transform = new MiaoVisonLiteRenderer.WorldTransform(0, 0, 0, null, new int[3]);
            for (Class<? extends ClientRendering.Adapter> type : Arrays.asList(
                BotaniaClientCompatibility.class,
                CookingForBlockheadsClientCompatibility.class,
                FloodLightsClientCompatibility.class))
                registrations.add(
                    ClientRendering.register(
                        "gtmb:regression/native-bridge-" + registrations.size(),
                        type.cast(unsafe.allocateInstance(type))));
            owner.prepare(state, null, Integer.MAX_VALUE, transform);
            SimpleAssert.that(
                owner.compilations() == 0,
                "stock native bridge registration accepts source without starting optional renderers");
            try (var ignored = ClientRendering.register("gtmb:regression/native-external", block -> false)) {
                owner.prepare(state, null, Integer.MAX_VALUE, transform);
                SimpleAssert
                    .eq(0L, owner.compilations(), "external adapter generation changes remain render-owner work");
            }
        } finally {
            for (var registration : registrations) registration.close();
        }
    }

    private static NBTTagCompound haloRow(int x, int y, int z, String want) {
        NBTTagCompound row = new NBTTagCompound();
        row.setInteger("x", x);
        row.setInteger("y", y);
        row.setInteger("z", z);
        row.setInteger("dy", y);
        row.setString("id", "minecraft:air");
        row.setString("wantId", want);
        return row;
    }

    private static void worldRegionCandidates() {
        MiaoVisonLiteSpatialIndex<String> regions = new MiaoVisonLiteSpatialIndex<>(16);
        regions.add(16, 0, 0, "east");
        for (int i = 0; i < 48; i++) regions.add(i * 16, 64, i * -16, "distant");
        regions.add(0, -32, 0, "below");
        regions.add(-32, 0, 0, "west");
        SimpleAssert.eq(
            Arrays.asList("east", "below", "west"),
            regions.select(0, 0, 0, 16),
            "distance boundaries preserve original region submission order");
        SimpleAssert.eq(
            Collections.singletonList("east"),
            regions.select(1, 1, 0, 16),
            "the next query excludes regions beyond the distance bounds");
        regions.clear();
        SimpleAssert.that(
            regions.select(0, 0, 0, 16)
                .isEmpty(),
            "retiring the scene drops all indexed regions");

        HologramPreviewPose pose = new HologramPreviewPose().turn(false)
            .turn(true);
        int[] transformed = pose.apply(-17, 5, 32);
        double[] source = pose.inverse(transformed[0], transformed[1], transformed[2]);
        SimpleAssert.that(
            Arrays.equals(new double[] { -17, 5, 32 }, source),
            "local placement culls using the inverse of its exact quarter turns");
    }

    private static void sourceSwitchFence() {
        HologramState state = new HologramState(boundarySource("old"));
        Object world = new Object();
        HologramUiLibrary.LibraryNavigation navigation = new HologramUiLibrary.LibraryNavigation(
            state,
            world,
            "new",
            false,
            true,
            "blueprintEdit",
            0);
        SimpleAssert.that(
            HologramUiPreview.sourceSwitchWaiting(navigation, state, world, true, true, -1),
            "an actual library source transfer pauses its old scene");
        SimpleAssert.that(
            !HologramUiPreview.sourceSwitchWaiting(null, state, world, true, true, 9),
            "an unrelated pending edit does not pause or flash the current scene");
        SimpleAssert.that(
            !HologramUiPreview.sourceSwitchWaiting(navigation, state, world, true, false, -1),
            "a failed or completed wait immediately restores the same source");
        SimpleAssert.that(
            !HologramUiPreview.sourceSwitchWaiting(navigation, state, new Object(), true, true, 9),
            "a stale world cannot retain a scene wait");
        SimpleAssert.that(
            !HologramUiPreview
                .sourceSwitchWaiting(navigation, new HologramState(boundarySource("new")), world, true, true, 9),
            "a new installed session cannot inherit the old wait");
        navigation.cancel();
        SimpleAssert.that(
            !HologramUiPreview.sourceSwitchWaiting(navigation, state, world, true, true, 9),
            "cancelled source navigation cannot freeze a later scene");
    }

    private static void cameraNavigationWhilePreparing() {
        try {
            var source = boundarySource("camera-navigation");
            var cells = new NBTTagList();
            cells.appendTag(boundaryCell(0, 0, 0, "minecraft:stone"));
            source.setTag("cells", cells);
            var state = new HologramState(source);
            var ui = new HologramUiModules(headlessRenderingHost());
            field(HologramUiSession.class, "state").set(ui.session, state);
            field(HologramUiSession.class, "tutorialSink")
                .set(ui.session, (java.util.function.BiConsumer<String, NBTTagCompound>) (operation, request) -> {});
            var renderer = HologramRenderer.editor();
            Object savedDisplay = field(MiaoVisonLiteRenderer.class, "displayedState").get(renderer);
            try (var mesh = new HologramNativeMesh(new HologramRenderGeometry(state), false)) {
                SimpleAssert.that(
                    !mesh.ready() && mesh.compiledCells() == 0,
                    "allocating a source never claims compiled geometry");
                field(MiaoVisonLiteRenderer.class, "displayedState").set(renderer, state);
                SimpleAssert.that(!ui.preview.previewInteractive(), "uncompiled geometry does not admit editing");
                SimpleAssert.that(
                    ui.preview.previewNavigable() && ui.shell.sceneNavigable(),
                    "the current source permits camera navigation before its whole model is resident");
                double zoom = ui.preview.zoom();
                ui.preview.scrollNativeScene(1);
                SimpleAssert.that(ui.preview.zoom() > zoom, "camera wheel remains responsive during preparation");
                SimpleAssert.eq(0L, mesh.compilations(), "camera changes perform no native geometry compilation");
                ui.review.confirmation = true;
                zoom = ui.preview.zoom();
                ui.preview.scrollNativeScene(1);
                SimpleAssert.eq(zoom, ui.preview.zoom(), "modal material review still blocks scene wheel input");
                ui.review.confirmation = false;
                field(MiaoVisonLiteRenderer.class, "displayedState")
                    .set(renderer, new HologramState(boundarySource("other-source")));
                ui.preview.scrollNativeScene(1);
                SimpleAssert.eq(zoom, ui.preview.zoom(), "another source cannot authorize current camera input");
            } finally {
                field(MiaoVisonLiteRenderer.class, "displayedState").set(renderer, savedDisplay);
            }
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("native scene camera admission", failure);
        }
    }

    private static void nativeRayQuery() {
        try {
            var root = boundarySource("native-ray");
            var rows = new NBTTagList();
            rows.appendTag(boundaryCell(0, 0, 0, "minecraft:stone"));
            rows.appendTag(boundaryCell(256, 0, 0, "minecraft:stone"));
            root.setTag("cells", rows);
            var state = new HologramState(root);
            var renderer = new MiaoVisonLiteRenderer(
                new HologramPreviewAssets(),
                MiaoVisonLiteRenderer.View.INTERACTIVE);
            var geometry = new HologramRenderGeometry(state);
            var camera = new HologramEditorCameraFrame(0, 0, 128, 128, 0, 0, 1, 0, 0, 0, 8);
            field(MiaoVisonLiteRenderer.class, "nativeGeometry").set(renderer, geometry);
            field(MiaoVisonLiteRenderer.class, "presentedState").set(renderer, state);
            field(MiaoVisonLiteRenderer.class, "presentedFrame").set(renderer, camera);
            field(MiaoVisonLiteRenderer.class, "visibleLayer").setInt(renderer, Integer.MAX_VALUE);
            var query = MiaoVisonLiteRenderer.class.getDeclaredMethod("nativeHit", int.class, int.class);
            query.setAccessible(true);
            SimpleAssert.eq(
                null,
                query.invoke(renderer, 64, 64),
                "unsubmitted native model cannot authorize picking even when its source and camera exist");
            var base = camera.basis.ray(camera.projection, camera.coordinates.ndcX(64), camera.coordinates.ndcY(64));
            var ray = new com.miaokatze.miaokatzecore.api.camera.CameraRay(
                base.originX() + .5,
                base.originY() + .5,
                base.originZ() + .5,
                base.directionX(),
                base.directionY(),
                base.directionZ());
            double distance = com.miaokatze.miaokatzecore.api.camera.CameraIntersections
                .aabb(ray, 0, 0, 0, 1, 1, 1, 0, Double.MAX_VALUE);
            SimpleAssert.that(Double.isFinite(distance), "the exact orthographic camera ray intersects source bounds");
            SimpleAssert
                .eq(0, geometry.ordinalAt(0, 0, 0), "raw source ray retains the voxel's exact editable ordinal");
            SimpleAssert.eq(null, query.invoke(renderer, -1, 64), "outside viewport cannot select a source voxel");
            SimpleAssert.eq(
                null,
                renderer.pickAdjacentVoxel(64, 64),
                "adjacent placement also rejects geometry before actual submission");
            field(MiaoVisonLiteRenderer.class, "presentedState").set(renderer, null);
            SimpleAssert
                .eq(null, query.invoke(renderer, 64, 64), "released presentation cannot authorize ray selection");
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("native source ray query", failure);
        }
    }

    private static NBTTagCompound boundarySource(String session) {
        NBTTagCompound source = new NBTTagCompound();
        source.setString("session", session);
        source.setString("generation", session);
        source.setBoolean("virtual", true);
        source.setLong("planRevision", 1);
        return source;
    }

    private static java.lang.reflect.Field field(Class<?> type, String name) throws ReflectiveOperationException {
        java.lang.reflect.Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static HologramUiHost headlessRenderingHost() throws ReflectiveOperationException {
        java.lang.reflect.Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        net.minecraft.client.Minecraft client = (net.minecraft.client.Minecraft) unsafe
            .allocateInstance(net.minecraft.client.Minecraft.class);
        HologramScreen parent = (HologramScreen) unsafe.allocateInstance(HologramScreen.class);
        // A real host boundary with a detached inactive client. held("air") observes currentScreen != parent before
        // physical Display/Keyboard polling; no global Minecraft singleton or native renderer is installed.
        return (HologramUiHost) java.lang.reflect.Proxy.newProxyInstance(
            HologramUiHost.class.getClassLoader(),
            new Class<?>[] { HologramUiHost.class },
            (proxy, method, arguments) -> switch (method.getName()) {
            case "minecraft" -> client;
            case "parent" -> parent;
            case "screenWidth" -> HologramScreenLayout.WIDTH;
            case "screenHeight" -> HologramScreenLayout.HEIGHT;
            default -> throw new AssertionError("headless rendering admission requested " + method.getName());
            });
    }

    /**
     * Headless control fixtures explicitly supply the new actual-presentation precondition; no GL success is claimed.
     */
    static Runnable completePresentation(HologramUiModules ui) throws ReflectiveOperationException {
        var renderer = HologramRenderer.editor();
        HologramState state = ui.session.state();
        for (var cell : state.cells)
            if (cell.block(false) != null && cell.block(false) != net.minecraft.init.Blocks.air)
                throw new AssertionError("headless control fixture must have no drawable blocks");
        String[] names = { "nativeMesh", "nativeGeometry", "previewState", "presentedState", "presentedRequest",
            "projectedRequest", "previewSubmitted", "displayedState", "visibleState" };
        Object[] saved = new Object[names.length];
        for (int i = 0; i < names.length; i++) saved[i] = field(MiaoVisonLiteRenderer.class, names[i]).get(renderer);
        var geometry = new HologramRenderGeometry(state);
        var mesh = new HologramNativeMesh(geometry, false);
        mesh.advance(Long.MAX_VALUE, Integer.MAX_VALUE);
        SimpleAssert.that(
            mesh.complete() && mesh.compiledCells() == state.cells.size()
                && mesh.failures()
                    .isEmpty(),
            "empty drawable source is actually consumed before headless control admission");
        Class<?> requestType = Class.forName(MiaoVisonLiteRenderer.class.getName() + "$PreviewRequest");
        var constructor = requestType.getDeclaredConstructors()[0];
        constructor.setAccessible(true);
        var area = ui.canvas.viewport();
        Object request = constructor.newInstance(
            state,
            (int) area.x(),
            (int) area.y(),
            (int) area.width(),
            (int) area.height(),
            ui.preview.yaw,
            ui.preview.pitch,
            ui.preview.zoom(),
            0d,
            0d,
            0d,
            Integer.MAX_VALUE,
            0,
            false,
            false);
        field(MiaoVisonLiteRenderer.class, "nativeMesh").set(renderer, mesh);
        field(MiaoVisonLiteRenderer.class, "nativeGeometry").set(renderer, geometry);
        for (String name : new String[] { "previewState", "presentedState", "displayedState", "visibleState" })
            field(MiaoVisonLiteRenderer.class, name).set(renderer, state);
        for (String name : new String[] { "projectedRequest", "presentedRequest" })
            field(MiaoVisonLiteRenderer.class, name).set(renderer, request);
        field(MiaoVisonLiteRenderer.class, "previewSubmitted").setBoolean(renderer, true);
        return () -> {
            mesh.close();
            try {
                for (int i = 0; i < names.length; i++)
                    field(MiaoVisonLiteRenderer.class, names[i]).set(renderer, saved[i]);
            } catch (ReflectiveOperationException failure) {
                throw new AssertionError("restore headless presentation", failure);
            }
        };
    }

    private static NBTTagCompound boundaryCell(int x, int y, int z, String block) {
        NBTTagCompound cell = new NBTTagCompound();
        cell.setInteger("x", x);
        cell.setInteger("dx", x);
        cell.setInteger("y", y);
        cell.setInteger("dy", y);
        cell.setInteger("z", z);
        cell.setInteger("dz", z);
        cell.setString("wantId", block);
        return cell;
    }

    private static void standardLineBatchBoundary() {
        Tessellator standard = new Tessellator();
        int limit = MiaoVisonLiteRenderer.previewLineBatchLimit(standard);
        SimpleAssert.eq(16368, limit, "only the exact eight-int vanilla layout uses the larger line batch");
        SimpleAssert.eq(
            4092,
            MiaoVisonLiteRenderer.previewLineBatchLimit(new RecordingTessellator()),
            "foreign tessellators retain their existing conservative cap");
        standard.startDrawing(org.lwjgl.opengl.GL11.GL_LINES);
        standard.setColorRGBA_F(.2f, .7f, .8f, .45f);
        for (int vertex = 0; vertex < limit; vertex++) standard.addVertex(vertex, 0, .15);
        try {
            int used = field(Tessellator.class, "rawBufferIndex").getInt(standard),
                capacity = ((int[]) field(Tessellator.class, "rawBuffer").get(standard)).length;
            SimpleAssert.eq(limit * 8, used, "real vanilla line vertices retain their eight-int layout");
            SimpleAssert.that(
                used + 32 <= capacity && capacity <= 0x20000,
                "a real full line batch fits addVertex headroom without crossing the shrinking-buffer threshold");
            SimpleAssert.that(limit % 24 == 0, "the line cap preserves complete boxes and edge pairs");
            Tessellator successor = new Tessellator();
            successor.setTextureUV(.3, .6);
            successor.setBrightness(0xf000f0);
            successor.setNormal(1, 0, 0);
            successor.setColorRGBA_F(1, 0, 0, .1f);
            successor.disableColor();
            successor.startDrawing(org.lwjgl.opengl.GL11.GL_LINES);
            for (String flag : new String[] { "hasTexture", "hasBrightness", "hasNormals", "hasColor",
                "isColorDisabled" })
                SimpleAssert.that(
                    !field(Tessellator.class, flag).getBoolean(successor),
                    "the following legacy pass startDrawing resets its own prior attribute flag: " + flag);
            successor.setColorRGBA_F(.45f, .85f, 1, .72f);
            successor.addVertex(1, 2, 3);
            int[] raw = (int[]) field(Tessellator.class, "rawBuffer").get(successor);
            SimpleAssert.eq(
                field(Tessellator.class, "color").getInt(successor),
                raw[5],
                "the following structure-line pass uses its explicit color, never a previous stream's Tess state");
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("standard line batch boundary", failure);
        }
    }

    private static final class RecordingTessellator extends Tessellator {

        final java.util.List<double[]> vertices = new java.util.ArrayList<>();
        final java.util.List<Integer> batchSizes = new java.util.ArrayList<>();
        int batchStart;
        float red, green, blue, alpha;

        @Override
        public void startDrawing(int mode) {
            SimpleAssert.eq(7, mode, "preview material batches remain quads");
            batchStart = vertices.size();
        }

        @Override
        public int draw() {
            int count = vertices.size() - batchStart;
            SimpleAssert.that(count <= 4092 && count % 4 == 0, "draw boundaries never split a primitive");
            batchSizes.add(count);
            return count;
        }

        @Override
        public void setColorRGBA_F(float red, float green, float blue, float alpha) {
            this.red = red;
            this.green = green;
            this.blue = blue;
            this.alpha = alpha;
        }

        @Override
        public void addVertexWithUV(double x, double y, double z, double u, double v) {
            vertices.add(new double[] { x, y, z, u, v, red, green, alpha });
        }
    }

    @SuppressWarnings("unchecked")
    /** Already-resolved material evidence distinguishes unavailable models from ordinary targets. */
    private static boolean completePreviewMaterial(HologramTextures.Material material) {
        if (material == null || material.geometry.isEmpty()) return false;
        for (HologramGeometry.Surface surface : material.geometry) {
            List<HologramTextures.Sample> samples = material.samples(surface);
            if (samples.isEmpty()) return false;
            for (HologramTextures.Sample sample : samples) {
                if (sample.icon == null) return false;
                String name = sample.icon.getIconName();
                if (name == null || name.isEmpty() || name.equals("missingno") || name.endsWith(":missingno"))
                    return false;
            }
        }
        return true;
    }

    private static void completePreviewMaterial() {
        List<HologramTextures.Sample>[] sides = new List[6];
        for (int side = 0; side < 6; side++) sides[side] = Collections
            .singletonList(new HologramTextures.Sample(new TextureAtlasSprite("minecraft:stone") {}, 0xffffff));
        HologramTextures.Material material = new HologramTextures.Material(
            sides,
            sides,
            HologramGeometry.cube(),
            false,
            false,
            false,
            false);
        SimpleAssert.that(completePreviewMaterial(material), "all cached real material samples permit density fading");
        SimpleAssert.that(!completePreviewMaterial(null), "absent material keeps diagnostic lines");
        SimpleAssert.that(
            completePreviewMaterial(
                new HologramTextures.Material(sides, sides, HologramGeometry.cube(), false, true, false, false)),
            "a successful block-icon fallback is ordinary material, not a rendering failure");
        NBTTagCompound ordinary = new NBTTagCompound();
        ordinary.setString("wantId", "minecraft:stone");
        ordinary.setString("status", "missing");
        HologramState.Cell cell = new HologramState.Cell(0, ordinary);
        HologramTextures.Material fallback = new HologramTextures.Material(
            sides,
            sides,
            HologramGeometry.cube(),
            false,
            true,
            false,
            false);
        boolean problem = MiaoVisonLiteRenderer
            .previewProblemOutline(null, cell, false, completePreviewMaterial(fallback));
        LineTessellator fallbackLines = new LineTessellator();
        SimpleAssert.eq(0, MiaoVisonLiteRenderer.emitPreviewOutline((ax, ay, az, bx, by, bz) -> {
            fallbackLines.addVertex(ax, ay, az);
            fallbackLines.addVertex(bx, by, bz);
        }, null, cell, false, completePreviewMaterial(fallback), false, new double[24], 1),
            "valid fallback samples pass through the actual UI submission boundary without lines");
        SimpleAssert.eq(0, fallbackLines.vertices.size(), "valid icon fallback submits no hidden vertices");
        SimpleAssert.eq(
            0,
            MiaoVisonLiteRenderer.previewOutlineVertices(false, problem),
            "the actual preview draw decision emits no ordinary fallback grid");
        SimpleAssert.eq(
            24,
            MiaoVisonLiteRenderer.previewOutlineVertices(true, problem),
            "the same actual draw decision preserves a selected cell's twelve edges");
        ordinary.setString("status", "occupied");
        SimpleAssert.that(
            MiaoVisonLiteRenderer.previewProblemOutline(
                null,
                new HologramState.Cell(0, ordinary),
                false,
                completePreviewMaterial(fallback)),
            "a real conflict still reaches the preview line emitter");
        sides[0] = Collections
            .singletonList(new HologramTextures.Sample(new TextureAtlasSprite("minecraft:missingno") {}, 0xffffff));
        SimpleAssert
            .that(!completePreviewMaterial(material), "an actual missing atlas icon is not proof of a normal material");
        SimpleAssert.that(
            MiaoVisonLiteRenderer.previewProblemOutline(null, cell, false, completePreviewMaterial(material)),
            "missing atlas samples still reach the actual preview line decision");
        sides[0] = Collections.emptyList();
        SimpleAssert.that(!completePreviewMaterial(material), "unavailable face samples keep diagnostic lines");
    }
}
