// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.nio.FloatBuffer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.entity.Entity;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.AxisAlignedBB;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

/** Read-only bounded overlay of local selection geometry or the last authoritative server mirror. */
final class HologramAreaOverlay {

    static final class RenderWitness {

        final HologramState state;
        private final int[] cursor;
        private final int[] points;
        final int pendingCorner, cornerCount, labelCount, surfaceFaceCount, surfaceBatchCount;
        final int surfaceHatchBatchCount, surfaceHatchLineCount;
        final float surfaceHatchWidth, surfaceHatchAlpha;
        final long serial;
        final boolean localSelection, inheritedAlphaTest, alphaTest, orthographic;
        final float inheritedAlphaReference;

        RenderWitness(HologramState state, int[] cursor, int[] points, int pendingCorner, int cornerCount,
            int labelCount, boolean localSelection, boolean inheritedAlphaTest, float inheritedAlphaReference,
            boolean alphaTest, int drawnSurfaceFaces) {
            this.state = state;
            this.cursor = cursor == null ? null : cursor.clone();
            this.points = points.clone();
            this.pendingCorner = pendingCorner;
            this.cornerCount = cornerCount;
            this.labelCount = labelCount;
            this.serial = ++renderSerial;
            this.localSelection = localSelection;
            this.inheritedAlphaTest = inheritedAlphaTest;
            this.inheritedAlphaReference = inheritedAlphaReference;
            this.alphaTest = alphaTest;
            surfaceFaceCount = drawnSurfaceFaces;
            surfaceBatchCount = surfaceFaceCount == 0 ? 0 : surfaceLists.size();
            surfaceHatchBatchCount = surfaceFaceCount == 0 ? 0 : hatchLists.size();
            surfaceHatchLineCount = surfaceFaceCount == 0 ? 0 : hatchLineCount;
            surfaceHatchWidth = lastHatchWidth;
            surfaceHatchAlpha = .8f;
            orthographic = Math.abs(CORNER_PROJECTION.get(15)) > .5;
        }

        int[] cursor() {
            return cursor == null ? null : cursor.clone();
        }

        int[] points() {
            return points.clone();
        }
    }

    private static RenderWitness lastRenderWitness;
    private static long renderSerial;
    private static int[] outlineVertices, outlineCursor;
    private static boolean outlineClosed;
    private static int outlineAxis = -1;
    private static long polygonStartFlashUntil;
    private static java.util.List<int[]> outline = java.util.Collections.emptyList();
    private static final float CORNER_TEXT_SCALE = 1.5f;
    private static final FloatBuffer CORNER_MODELVIEW = BufferUtils.createFloatBuffer(16);
    private static final FloatBuffer CORNER_PROJECTION = BufferUtils.createFloatBuffer(16);
    private static final FloatBuffer CORNER_BILLBOARD = BufferUtils.createFloatBuffer(16);
    private static final FloatBuffer SURFACE_MODELVIEW = BufferUtils.createFloatBuffer(16);
    private static final FloatBuffer SURFACE_PROJECTION = BufferUtils.createFloatBuffer(16);
    private static java.util.List<HologramSelectionSurface.Box> surfaceBoxes = java.util.Collections.emptyList();
    private static java.util.List<HologramSelectionSurface.Face> surfaceFaces = java.util.Collections.emptyList();
    private static HologramSelectionSurface.Builder surfaceBuilder;
    static final int MAX_SURFACE_LISTS = 256;
    static final int MAX_HATCH_TILES = 256;
    static final int MAX_HATCH_VERTICES = 262_144;
    static final int MAX_HATCH_BYTES = 8 * 1024 * 1024;
    private static final int HATCH_BYTES_PER_VERTEX = 32;
    private static final java.util.ArrayDeque<SurfaceBatch> surfaceLists = new java.util.ArrayDeque<>();
    private static final java.util.LinkedHashMap<HatchTileKey, HatchBatch> hatchLists = new java.util.LinkedHashMap<>(
        64,
        0.75f,
        true);
    private static java.util.List<HologramSelectionSurface.Face> hatchFaces = java.util.Collections.emptyList();
    private static HologramSelectionSurface.Hatch hatchBuilder;
    private static int hatchUploaded;
    private static int hatchFaceChunk;
    private static int hatchLineCount;
    private static int hatchAllocatedLists;
    private static int hatchAllocatedVertices;
    private static int hatchAllocatedBytes;
    private static float lastHatchWidth;
    private static final double[] HATCH_CLIP_SCRATCH = new double[19];
    private static final double[] HATCH_TRANSFORM_CACHE = new double[19];
    private static boolean hatchTransformValid;
    private static final double[] SURFACE_VIEW_SCRATCH = new double[7];
    private static int surfaceUploaded;
    private static double surfaceOriginX, surfaceOriginY, surfaceOriginZ;
    private static java.util.List<int[]> surfaceFootprintOutline;
    private static HologramSelectionSurface.PlanarBuilder surfaceFootprintBuilder;
    private static java.util.List<HologramSelectionSurface.PlanarRect> surfaceFootprint = java.util.Collections
        .emptyList();

    private HologramAreaOverlay() {}

    static int surfaceListCount() {
        return surfaceLists.size();
    }

    static int hatchListCount() {
        return hatchAllocatedLists;
    }

    static int hatchVertexCount() {
        return hatchAllocatedVertices;
    }

    static int hatchByteCount() {
        return hatchAllocatedBytes;
    }

    static RenderWitness lastRenderWitness() {
        return lastRenderWitness;
    }

    static void clearRenderWitness() {
        lastRenderWitness = null;
    }

    static void flashPolygonStart() {
        polygonStartFlashUntil = System.nanoTime() + 1_500_000_000L;
    }

    static void render(HologramState state, float partialTicks) {
        render(state, partialTicks, HologramClient.areaProjectorWorld() ? HologramClient.areaSelectionAnchor() : null);
    }

    static void render(HologramState state, float partialTicks, int[] cursor) {
        renderSelection(state, state.data, partialTicks, cursor);
    }

    static void renderSelection(HologramState state, NBTTagCompound selection, float partialTicks, int[] cursor) {
        Minecraft mc = Minecraft.getMinecraft();
        Entity camera = mc.renderViewEntity;
        int[] points = selection.getIntArray("areaPoints");
        lastRenderWitness = null;
        if (camera == null) return;
        double px = camera.lastTickPosX + (camera.posX - camera.lastTickPosX) * partialTicks;
        double py = camera.lastTickPosY + (camera.posY - camera.lastTickPosY) * partialTicks;
        double pz = camera.lastTickPosZ + (camera.posZ - camera.lastTickPosZ) * partialTicks;
        boolean inheritedAlphaTest = GL11.glIsEnabled(GL11.GL_ALPHA_TEST);
        float inheritedAlphaReference = GL11.glGetFloat(GL11.GL_ALPHA_TEST_REF);
        CORNER_PROJECTION.clear();
        GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, CORNER_PROJECTION);
        GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
        try {
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            // WorldLast normally inherits GREATER .1: every faint fill/hatch fragment is otherwise discarded.
            GL11.glDisable(GL11.GL_ALPHA_TEST);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_FOG);
            GL11.glDisable(GL11.GL_TEXTURE_2D);
            GL11.glDisable(GL11.GL_DEPTH_TEST);
            GL11.glDepthMask(false);
            GL11.glLineWidth(2);
            boolean alphaTest = GL11.glIsEnabled(GL11.GL_ALPHA_TEST);
            NBTTagList regions = selection.getTagList("areaRegions", 10);
            int drawnSurfaceFaces = drawSurface(selection, cursor, px, py, pz);
            drawPolygon(selection, cursor, px, py, pz);
            for (int i = 0; i < regions.tagCount(); i++) {
                NBTTagCompound region = regions.getCompoundTagAt(i);
                boolean current = selection.hasKey("areaCurrentRegion", 3)
                    && i == selection.getInteger("areaCurrentRegion");
                GL11.glLineWidth(current ? 4 : 2);
                if ("subtract".equals(region.getString("mode"))) GL11.glColor4f(1, .35f, .35f, current ? 1 : .8f);
                else GL11.glColor4f(.35f, .85f, 1, current ? 1 : .8f);
                draw(
                    region.getInteger("minX"),
                    region.getInteger("minY"),
                    region.getInteger("minZ"),
                    region.getInteger("maxX"),
                    region.getInteger("maxY"),
                    region.getInteger("maxZ"),
                    px,
                    py,
                    pz);
            }
            // A completed box is already part of areaRegions (including red subtraction boxes).
            if (points.length >= 3 && (points.length < 6 || regions.tagCount() == 0)) {
                GL11.glLineWidth(2);
                int bx = points[0], by = points[1], bz = points[2];
                if (points.length >= 6) {
                    bx = points[3];
                    by = points[4];
                    bz = points[5];
                } else if (cursor != null) {
                    bx = cursor[0];
                    by = cursor[1];
                    bz = cursor[2];
                }
                if ("subtract".equals(selection.getString("areaPointMode"))) GL11.glColor4f(1, .35f, .35f, .85f);
                else GL11.glColor4f(.35f, .85f, 1, .85f);
                draw(points[0], points[1], points[2], bx, by, bz, px, py, pz);
            }
            // Draw last so the live red target remains legible on confirmed regions and the pending cyan box.
            if (cursor != null && showTarget(HologramIsometricCamera.INSTANCE.active(), HologramClient.controlHeld())) {
                GL11.glLineWidth(3);
                GL11.glColor4f(1, .15f, .15f, 1);
                draw(cursor[0], cursor[1], cursor[2], cursor[0], cursor[1], cursor[2], px, py, pz);
            }
            int[] corners = { 0, 0 };
            if (selection.getBoolean("areaContinuous"))
                corners = drawPolygonVertices(selection.getIntArray("areaPolygon"), px, py, pz);
            else corners = drawCorners(selection, points, px, py, pz);
            lastRenderWitness = new RenderWitness(
                state,
                cursor,
                points,
                selection.getInteger("areaPendingCorner"),
                corners[0],
                corners[1],
                state == null || selection != state.data,
                inheritedAlphaTest,
                inheritedAlphaReference,
                alphaTest,
                drawnSurfaceFaces);
        } finally {
            GL11.glPopAttrib();
        }
    }

    static boolean showTarget(boolean isometric, boolean control) {
        return !isometric || control;
    }

    /** Left/right identity comes from the snapshot, including a right corner chosen before the left one. */
    static int cornerMask(NBTTagCompound selection) {
        if (selection.getBoolean("areaContinuous")) return 0;
        int length = selection.getIntArray("areaPoints").length;
        if (length == 6) return 3;
        int pending = selection.getInteger("areaPendingCorner");
        return length == 3 && (pending == 1 || pending == 2) ? 1 << (pending - 1) : 0;
    }

    private static final class SurfaceBatch {

        final int list, axis, normal;
        final long plane;

        SurfaceBatch(int list, HologramSelectionSurface.Face face) {
            this.list = list;
            axis = face.axis;
            normal = face.normal;
            plane = face.plane;
        }
    }

    private static final class HatchTileKey {

        final int axis, normal, chunk;
        final long plane, u0, u1, v0, v1;
        private final int hash;

        HatchTileKey(HologramSelectionSurface.Face face, int chunk) {
            axis = face.axis;
            normal = face.normal;
            plane = face.plane;
            u0 = face.u0;
            u1 = face.u1;
            v0 = face.v0;
            v1 = face.v1;
            this.chunk = chunk;
            int h = axis;
            h = 31 * h + normal;
            h = 31 * h + Long.hashCode(plane);
            h = 31 * h + Long.hashCode(u0);
            h = 31 * h + Long.hashCode(u1);
            h = 31 * h + Long.hashCode(v0);
            h = 31 * h + Long.hashCode(v1);
            h = 31 * h + chunk;
            hash = h;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) return true;
            if (!(other instanceof HatchTileKey key)) return false;
            return axis == key.axis && normal == key.normal
                && chunk == key.chunk
                && plane == key.plane
                && u0 == key.u0
                && u1 == key.u1
                && v0 == key.v0
                && v1 == key.v1;
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }

    private static final class HatchBatch {

        final int list, lines, vertices, bytes;

        HatchBatch(int list, int lines, int vertices, int bytes) {
            this.list = list;
            this.lines = lines;
            this.vertices = vertices;
            this.bytes = bytes;
        }
    }

    private static void evictSurfaceListsToCapacity(int maxSize) {
        while (surfaceLists.size() > maxSize) {
            SurfaceBatch evicted = surfaceLists.pollFirst();
            if (evicted != null && evicted.list != 0) GL11.glDeleteLists(evicted.list, 1);
        }
    }

    private static void addSurfaceBatch(SurfaceBatch batch) {
        evictSurfaceListsToCapacity(MAX_SURFACE_LISTS - 1);
        surfaceLists.addLast(batch);
    }

    private static void putHatchBatch(HatchTileKey key, HatchBatch batch) {
        HatchBatch replaced = hatchLists.remove(key);
        if (replaced != null) releaseHatchBatch(replaced);
        if (batch.vertices > MAX_HATCH_VERTICES || batch.bytes > MAX_HATCH_BYTES) {
            if (batch.list != 0) GL11.glDeleteLists(batch.list, 1);
            hatchLineCount = Math.max(0, hatchLineCount - batch.lines);
            return;
        }
        java.util.Iterator<java.util.Map.Entry<HatchTileKey, HatchBatch>> it = hatchLists.entrySet()
            .iterator();
        while (it.hasNext() && (hatchAllocatedLists + 1 > MAX_HATCH_TILES
            || hatchAllocatedVertices + batch.vertices > MAX_HATCH_VERTICES
            || hatchAllocatedBytes + batch.bytes > MAX_HATCH_BYTES)) {
            HatchBatch evicted = it.next()
                .getValue();
            it.remove();
            releaseHatchBatch(evicted);
        }
        hatchLists.put(key, batch);
        hatchAllocatedLists++;
        hatchAllocatedVertices += batch.vertices;
        hatchAllocatedBytes += batch.bytes;
    }

    private static void releaseHatchBatch(HatchBatch batch) {
        if (batch.list != 0) GL11.glDeleteLists(batch.list, 1);
        hatchAllocatedLists = Math.max(0, hatchAllocatedLists - 1);
        hatchAllocatedVertices = Math.max(0, hatchAllocatedVertices - batch.vertices);
        hatchAllocatedBytes = Math.max(0, hatchAllocatedBytes - batch.bytes);
        hatchLineCount = Math.max(0, hatchLineCount - batch.lines);
    }

    private static int drawSurface(NBTTagCompound selection, int[] cursor, double px, double py, double pz) {
        long started = System.nanoTime();
        if (selection.getBoolean("areaContinuous") && selection.getBoolean("areaPolygonClosed")) {
            int[] vertices = selection.getIntArray("areaPolygon");
            int axis = selection.getInteger("areaPolygonHeightAxis");
            if (vertices.length >= 9 && axis >= 0 && axis <= 2) {
                updatePolygonOutline(vertices, cursor, true, axis);
                if (outline != surfaceFootprintOutline) {
                    surfaceFootprintOutline = outline;
                    surfaceFootprintBuilder = new HologramSelectionSurface.PlanarBuilder(outline);
                    surfaceFootprint = java.util.Collections.emptyList();
                    discardSurface();
                }
                if (surfaceFootprintBuilder != null) {
                    surfaceFootprintBuilder.advance(Math.max(0, 1_500_000L - (System.nanoTime() - started)));
                    if (!surfaceFootprintBuilder.complete()) return 0;
                    surfaceFootprint = surfaceFootprintBuilder.rectangles();
                    surfaceFootprintBuilder = null;
                }
            }
        }
        java.util.List<HologramSelectionSurface.Box> boxes = HologramSelectionSurface
            .boxes(selection, cursor, surfaceFootprint);
        if (!boxes.equals(surfaceBoxes)) {
            discardSurface();
            surfaceBoxes = boxes;
            surfaceBuilder = new HologramSelectionSurface.Builder(boxes);
            // An obsolete mesh must not fill a newly subtracted region while its replacement is being built.
            if (!boxes.isEmpty()) {
                surfaceOriginX = boxes.get(0).low[0];
                surfaceOriginY = boxes.get(0).low[1];
                surfaceOriginZ = boxes.get(0).low[2];
            }
        }
        if (surfaceBuilder != null) {
            surfaceBuilder.advance(Math.max(0, 1_500_000L - (System.nanoTime() - started)));
            if (surfaceBuilder.complete()) {
                surfaceFaces = surfaceBuilder.faces();
                surfaceBuilder = null;
            }
        }
        if (surfaceFaces.isEmpty()) return 0;
        // Upload small chunks under the same frame budget. Steady-state rendering never resubmits every vertex in Java.
        while (surfaceUploaded < surfaceFaces.size() && System.nanoTime() - started < 1_500_000L) {
            HologramSelectionSurface.Face first = surfaceFaces.get(surfaceUploaded);
            evictSurfaceListsToCapacity(MAX_SURFACE_LISTS - 1);
            int list = GL11.glGenLists(1);
            if (list == 0) return 0;
            int end = surfaceUploaded + 1;
            while (end < Math.min(surfaceFaces.size(), surfaceUploaded + 32) && surfaceFaces.get(end).axis == first.axis
                && surfaceFaces.get(end).plane == first.plane) end++;
            GL11.glNewList(list, GL11.GL_COMPILE);
            surfaceTriangles(surfaceUploaded, end, surfaceOriginX, surfaceOriginY, surfaceOriginZ);
            GL11.glEndList();
            addSurfaceBatch(new SurfaceBatch(list, first));
            surfaceUploaded = end;
        }
        if (surfaceUploaded != surfaceFaces.size()) return 0;
        double[] view = surfaceView(px, py, pz);
        updateHatch(view, px, py, pz);
        while (hatchUploaded < hatchFaces.size() && System.nanoTime() - started < 1_500_000L) {
            HologramSelectionSurface.Face face = hatchFaces.get(hatchUploaded);
            if (hatchBuilder == null) {
                hatchBuilder = new HologramSelectionSurface.Hatch(face);
                hatchFaceChunk = 0;
            }
            int list = GL11.glGenLists(1);
            if (list == 0) break;
            int linesBefore = hatchLineCount;
            GL11.glNewList(list, GL11.GL_COMPILE);
            boolean complete = surfaceLines(face, hatchBuilder, surfaceOriginX, surfaceOriginY, surfaceOriginZ);
            GL11.glEndList();
            int batchLines = hatchLineCount - linesBefore;
            int batchVertices = batchLines * 2;
            int batchBytes = batchVertices * HATCH_BYTES_PER_VERTEX;
            putHatchBatch(
                new HatchTileKey(face, hatchFaceChunk++),
                new HatchBatch(list, batchLines, batchVertices, batchBytes));
            if (complete) {
                hatchBuilder = null;
                hatchFaceChunk = 0;
                hatchUploaded++;
            }
        }
        GL11.glPushAttrib(GL11.GL_ENABLE_BIT | GL11.GL_POLYGON_BIT | GL11.GL_CURRENT_BIT | GL11.GL_LINE_BIT);
        int matrixMode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        GL11.glPushMatrix();
        try {
            GL11.glTranslated(surfaceOriginX - px, surfaceOriginY - py, surfaceOriginZ - pz);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_FOG);
            GL11.glEnable(GL11.GL_CULL_FACE);
            GL11.glCullFace(GL11.GL_BACK);
            GL11.glFrontFace(GL11.GL_CCW);
            GL11.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_FILL);
            GL11.glColor4f(.35f, .85f, 1, .025f);
            for (SurfaceBatch batch : surfaceLists) GL11.glCallList(batch.list);
            // Match the cyan box outline's line submission, width and opacity. Both projections use this path.
            lastHatchWidth = selection.getBoolean("areaContinuous") ? 3
                : selection.hasKey("areaCurrentRegion", 3) && selection.getInteger("areaCurrentRegion") >= 0 ? 4 : 2;
            GL11.glLineWidth(lastHatchWidth);
            GL11.glColor4f(.35f, .85f, 1, .8f);
            for (HatchBatch batch : hatchLists.values()) GL11.glCallList(batch.list);
        } finally {
            GL11.glPopMatrix();
            GL11.glMatrixMode(matrixMode);
            GL11.glPopAttrib();
        }
        return surfaceFaces.size();
    }

    static void discardSurface() {
        surfaceBoxes = null;
        surfaceBuilder = null;
        surfaceFaces = java.util.Collections.emptyList();
        for (SurfaceBatch batch : surfaceLists) if (batch.list != 0) GL11.glDeleteLists(batch.list, 1);
        surfaceLists.clear();
        surfaceUploaded = 0;
        discardHatch();
    }

    static void discardHatch() {
        for (HatchBatch batch : hatchLists.values()) if (batch.list != 0) GL11.glDeleteLists(batch.list, 1);
        hatchLists.clear();
        hatchFaces = java.util.Collections.emptyList();
        hatchUploaded = 0;
        hatchFaceChunk = 0;
        hatchLineCount = 0;
        hatchAllocatedLists = 0;
        hatchAllocatedVertices = 0;
        hatchAllocatedBytes = 0;
        hatchBuilder = null;
        hatchTransformValid = false;
    }

    private static void updateHatch(double[] view, double px, double py, double pz) {
        double[] clip = HATCH_CLIP_SCRATCH;
        java.util.Arrays.fill(clip, 0, 16, 0.0);
        for (int column = 0; column < 4; column++) for (int row = 0; row < 4; row++) for (int k = 0; k < 4; k++)
            clip[column * 4 + row] += SURFACE_PROJECTION.get(k * 4 + row) * SURFACE_MODELVIEW.get(column * 4 + k);
        clip[16] = px;
        clip[17] = py;
        clip[18] = pz;
        if (hatchTransformValid && java.util.Arrays.equals(clip, HATCH_TRANSFORM_CACHE)) return;
        java.util.List<HologramSelectionSurface.Face> visible = new java.util.ArrayList<>();
        for (HologramSelectionSurface.Face face : surfaceFaces) {
            // Lines do not participate in GL face culling. Select exterior-facing CSG faces explicitly.
            if (view != null) {
                double facing = view[6] == 0 ? view[face.axis + 3] : view[face.axis] - face.plane;
                if (facing * face.normal <= 1e-8) continue;
            }
            HologramSelectionSurface.Face window = HologramSelectionSurface.hatchWindow(face, clip, px, py, pz);
            if (window != null) visible.add(window);
        }
        boolean same = visible.size() == hatchFaces.size();
        for (int i = 0; same && i < visible.size(); i++) {
            HologramSelectionSurface.Face a = visible.get(i), b = hatchFaces.get(i);
            same = a.axis == b.axis && a.normal == b.normal
                && a.plane == b.plane
                && a.u0 == b.u0
                && a.u1 == b.u1
                && a.v0 == b.v0
                && a.v1 == b.v1;
        }
        if (!same) {
            discardHatch();
            hatchFaces = visible;
        }
        System.arraycopy(clip, 0, HATCH_TRANSFORM_CACHE, 0, 19);
        hatchTransformValid = true;
    }

    private static void surfaceTriangles(int start, int end, double px, double py, double pz) {
        GL11.glBegin(GL11.GL_TRIANGLES);
        for (int index = start; index < end; index++) {
            HologramSelectionSurface.Face face = surfaceFaces.get(index);
            surfaceVertex(face, face.u0, face.v0, px, py, pz);
            surfaceVertex(face, face.normal > 0 ? face.u1 : face.u0, face.normal > 0 ? face.v0 : face.v1, px, py, pz);
            surfaceVertex(face, face.u1, face.v1, px, py, pz);
            surfaceVertex(face, face.u0, face.v0, px, py, pz);
            surfaceVertex(face, face.u1, face.v1, px, py, pz);
            surfaceVertex(face, face.normal > 0 ? face.u0 : face.u1, face.normal > 0 ? face.v1 : face.v0, px, py, pz);
        }
        GL11.glEnd();
    }

    private static boolean surfaceLines(HologramSelectionSurface.Face face, HologramSelectionSurface.Hatch hatch,
        double px, double py, double pz) {
        Tessellator tess = Tessellator.instance;
        tess.startDrawing(GL11.GL_LINES);
        boolean complete = false;
        for (int i = 0; i < 512; i++) {
            double[] line = hatch.next();
            if (line == null) {
                complete = true;
                break;
            }
            surfaceLineVertex(tess, face, line[0], line[1], px, py, pz);
            surfaceLineVertex(tess, face, line[2], line[3], px, py, pz);
            hatchLineCount++;
        }
        tess.draw();
        return complete;
    }

    private static void surfaceLineVertex(Tessellator tess, HologramSelectionSurface.Face face, double u, double v,
        double px, double py, double pz) {
        double plane = face.plane + face.normal * .002;
        tess.addVertex(
            (face.axis == 0 ? plane : face.axis == 1 ? v : u) - px,
            (face.axis == 1 ? plane : face.axis == 2 ? v : u) - py,
            (face.axis == 2 ? plane : face.axis == 0 ? v : u) - pz);
    }

    private static void surfaceVertex(HologramSelectionSurface.Face face, double u, double v, double px, double py,
        double pz) {
        double plane = face.plane + face.normal * .001;
        GL11.glVertex3d(
            (face.axis == 0 ? plane : face.axis == 1 ? v : u) - px,
            (face.axis == 1 ? plane : face.axis == 2 ? v : u) - py,
            (face.axis == 2 ? plane : face.axis == 0 ? v : u) - pz);
    }

    /** Invert the current affine view, rather than assuming player position or an unrotated isometric camera. */
    private static double[] surfaceView(double px, double py, double pz) {
        SURFACE_MODELVIEW.clear();
        SURFACE_PROJECTION.clear();
        GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, SURFACE_MODELVIEW);
        GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, SURFACE_PROJECTION);
        double a = SURFACE_MODELVIEW.get(0), b = SURFACE_MODELVIEW.get(4), c = SURFACE_MODELVIEW.get(8);
        double d = SURFACE_MODELVIEW.get(1), e = SURFACE_MODELVIEW.get(5), f = SURFACE_MODELVIEW.get(9);
        double g = SURFACE_MODELVIEW.get(2), h = SURFACE_MODELVIEW.get(6), i = SURFACE_MODELVIEW.get(10);
        double determinant = a * (e * i - f * h) - b * (d * i - f * g) + c * (d * h - e * g);
        if (!Double.isFinite(determinant) || Math.abs(determinant) < 1e-12) return null;
        double x = SURFACE_MODELVIEW.get(12), y = SURFACE_MODELVIEW.get(13), z = SURFACE_MODELVIEW.get(14);
        double[] view = SURFACE_VIEW_SCRATCH;
        view[0] = px - ((e * i - f * h) * x + (c * h - b * i) * y + (b * f - c * e) * z) / determinant;
        view[1] = py - ((f * g - d * i) * x + (a * i - c * g) * y + (c * d - a * f) * z) / determinant;
        view[2] = pz - ((d * h - e * g) * x + (b * g - a * h) * y + (a * e - b * d) * z) / determinant;
        view[3] = (b * f - c * e) / determinant;
        view[4] = (c * d - a * f) / determinant;
        view[5] = (a * e - b * d) / determinant;
        view[6] = Math.abs(SURFACE_PROJECTION.get(15)) > .5 ? 0 : 1;
        for (int idx = 0; idx < 7; idx++) if (!Double.isFinite(view[idx])) return null;
        return view;
    }

    private static final class CornerLabel {

        final String text;
        final double viewX, viewY, viewZ, screenX, screenY, worldScale;
        final int width, height;
        double left, top;

        CornerLabel(String text, double viewX, double viewY, double viewZ, double screenX, double screenY,
            double worldScale, int width, int height) {
            this.text = text;
            this.viewX = viewX;
            this.viewY = viewY;
            this.viewZ = viewZ;
            this.screenX = screenX;
            this.screenY = screenY;
            this.worldScale = worldScale;
            this.width = width;
            this.height = height;
        }
    }

    /** Only the snapshot's editable corners are marked; history and the next-box gesture need no extra state. */
    private static int[] drawCorners(NBTTagCompound selection, int[] points, double px, double py, double pz) {
        if (cornerMask(selection) == 0) return new int[] { 0, 0 };
        int pending = selection.getInteger("areaPendingCorner");
        Minecraft mc = Minecraft.getMinecraft();
        FontRenderer font = mc.fontRenderer;
        ScaledResolution resolution = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight);
        int width = resolution.getScaledWidth(), height = resolution.getScaledHeight();
        CORNER_MODELVIEW.clear();
        CORNER_PROJECTION.clear();
        GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, CORNER_MODELVIEW);
        GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, CORNER_PROJECTION);
        CornerLabel[] labels = new CornerLabel[2];
        for (int i = 0; i < points.length; i += 3) {
            int button = points.length == 3 ? pending - 1 : i / 3;
            GL11.glLineWidth(6);
            GL11.glColor4f(.75f, .2f, 1, 1);
            draw(points[i], points[i + 1], points[i + 2], points[i], points[i + 1], points[i + 2], px, py, pz, .025);
            labels[button] = cornerLabel(
                font,
                button,
                points[i] + .5 - px,
                points[i + 1] + .5 - py,
                points[i + 2] + .5 - pz,
                width,
                height);
        }
        HologramWorldGuide.RenderWitness guide = HologramWorldGuide.lastRenderWitness();
        int topInset = guide == null ? 8 : guide.top + guide.height + 8;
        for (int i = 0; i < labels.length; i++) {
            CornerLabel label = labels[i];
            if (label == null || label.width > width - 8 || label.height > height - topInset - 4) {
                labels[i] = null;
                continue;
            }
            label.left = Math.max(4, Math.min(width - label.width - 4, label.screenX - label.width / 2.0));
            label.top = Math
                .max(topInset, Math.min(height - label.height - 4, label.screenY + (i == 0 ? -label.height - 10 : 10)));
        }
        CornerLabel left = labels[0], right = labels[1];
        if (left != null && right != null
            && left.left < right.left + right.width
            && right.left < left.left + left.width
            && left.top < right.top + right.height
            && right.top < left.top + left.height) {
            // Coincident blocks and nearby projected corners retain two distinct button labels.
            if (left.top + left.height + 6 + right.height <= height - 4) right.top = left.top + left.height + 6;
            else if (left.top - right.height - 6 >= topInset) right.top = left.top - right.height - 6;
            else if (left.left + left.width + 6 + right.width <= width - 4) right.left = left.left + left.width + 6;
            else right.left = Math.max(4, left.left - right.width - 6);
        }
        int matrixMode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        try {
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glDisable(GL11.GL_FOG);
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            // FontRenderer enables alpha testing internally; do not inherit a terrain cutout threshold for glyphs.
            GL11.glAlphaFunc(GL11.GL_GREATER, .01f);
            GL11.glColor4f(1, 1, 1, 1);
            for (CornerLabel label : labels) if (label != null) drawCornerLabel(font, label);
        } finally {
            GL11.glMatrixMode(matrixMode);
        }
        return new int[] { points.length / 3, (labels[0] == null ? 0 : 1) + (labels[1] == null ? 0 : 1) };
    }

    private static CornerLabel cornerLabel(FontRenderer font, int button, double x, double y, double z, int width,
        int height) {
        double vx = CORNER_MODELVIEW.get(0) * x + CORNER_MODELVIEW.get(4) * y
            + CORNER_MODELVIEW.get(8) * z
            + CORNER_MODELVIEW.get(12);
        double vy = CORNER_MODELVIEW.get(1) * x + CORNER_MODELVIEW.get(5) * y
            + CORNER_MODELVIEW.get(9) * z
            + CORNER_MODELVIEW.get(13);
        double vz = CORNER_MODELVIEW.get(2) * x + CORNER_MODELVIEW.get(6) * y
            + CORNER_MODELVIEW.get(10) * z
            + CORNER_MODELVIEW.get(14);
        double cx = CORNER_PROJECTION.get(0) * vx + CORNER_PROJECTION.get(4) * vy
            + CORNER_PROJECTION.get(8) * vz
            + CORNER_PROJECTION.get(12);
        double cy = CORNER_PROJECTION.get(1) * vx + CORNER_PROJECTION.get(5) * vy
            + CORNER_PROJECTION.get(9) * vz
            + CORNER_PROJECTION.get(13);
        double cz = CORNER_PROJECTION.get(2) * vx + CORNER_PROJECTION.get(6) * vy
            + CORNER_PROJECTION.get(10) * vz
            + CORNER_PROJECTION.get(14);
        double cw = CORNER_PROJECTION.get(3) * vx + CORNER_PROJECTION.get(7) * vy
            + CORNER_PROJECTION.get(11) * vz
            + CORNER_PROJECTION.get(15);
        if (!(cw > 0) || !Double.isFinite(cw) || Math.abs(cx) > cw || Math.abs(cy) > cw || Math.abs(cz) > cw)
            return null;
        double pixelsPerUnit = Math.abs(CORNER_PROJECTION.get(0)) * width / (2 * cw);
        if (!(pixelsPerUnit > 0) || !Double.isFinite(pixelsPerUnit)) return null;
        String text = "\u00a7l" + HologramClient.text(
            button == 2 ? "selectionCorner.start" : button == 0 ? "selectionCorner.left" : "selectionCorner.right",
            button == 2 ? "Start" : button == 0 ? "Left click" : "Right click");
        return new CornerLabel(
            text,
            vx,
            vy,
            vz,
            (cx / cw + 1) * width / 2,
            (1 - cy / cw) * height / 2,
            CORNER_TEXT_SCALE / pixelsPerUnit,
            (int) Math.ceil((font.getStringWidth(text) + 8) * CORNER_TEXT_SCALE),
            (int) Math.ceil((font.FONT_HEIGHT + 6) * CORNER_TEXT_SCALE));
    }

    private static void drawCornerLabel(FontRenderer font, CornerLabel label) {
        CORNER_BILLBOARD.clear();
        for (int i = 0; i < 16; i++) CORNER_BILLBOARD.put(i, 0);
        CORNER_BILLBOARD.put(0, (float) label.worldScale);
        CORNER_BILLBOARD.put(5, (float) -label.worldScale);
        CORNER_BILLBOARD.put(10, (float) label.worldScale);
        CORNER_BILLBOARD.put(12, (float) label.viewX);
        CORNER_BILLBOARD.put(13, (float) label.viewY);
        CORNER_BILLBOARD.put(14, (float) label.viewZ);
        CORNER_BILLBOARD.put(15, 1);
        GL11.glPushMatrix();
        try {
            // Read the actual WorldLast transform, including Core's current virtual camera, instead of player angles.
            GL11.glLoadMatrix(CORNER_BILLBOARD);
            int x = (int) Math.round((label.left - label.screenX) / CORNER_TEXT_SCALE);
            int y = (int) Math.round((label.top - label.screenY) / CORNER_TEXT_SCALE);
            int width = (int) Math.ceil(label.width / CORNER_TEXT_SCALE);
            Gui.drawRect(x, y, x + width, y + font.FONT_HEIGHT + 6, 0xCC160C22);
            GL11.glEnable(GL11.GL_BLEND);
            GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            font.drawStringWithShadow(label.text, x + 4, y + 3, 0xE0B0FF);
        } finally {
            GL11.glPopMatrix();
        }
    }

    private static void draw(int ax, int ay, int az, int bx, int by, int bz, double px, double py, double pz) {
        draw(ax, ay, az, bx, by, bz, px, py, pz, .002);
    }

    private static void draw(int ax, int ay, int az, int bx, int by, int bz, double px, double py, double pz,
        double expansion) {
        AxisAlignedBB box = AxisAlignedBB
            .getBoundingBox(
                Math.min(ax, bx),
                Math.min(ay, by),
                Math.min(az, bz),
                Math.max(ax, bx) + 1D,
                Math.max(ay, by) + 1D,
                Math.max(az, bz) + 1D)
            .expand(expansion, expansion, expansion)
            .getOffsetBoundingBox(-px, -py, -pz);
        RenderGlobal.drawOutlinedBoundingBox(box, -1);
    }

    private static void drawPolygon(NBTTagCompound selection, int[] cursor, double px, double py, double pz) {
        if (!selection.getBoolean("areaContinuous")) return;
        int[] vertices = selection.getIntArray("areaPolygon");
        if (vertices.length < 3) return;
        boolean closed = selection.getBoolean("areaPolygonClosed");
        boolean subtract = "subtract".equals(selection.getString("areaPolygonMode"));
        GL11.glColor4f(subtract ? 1 : .35f, subtract ? .35f : .85f, subtract ? .35f : 1, 1);
        GL11.glLineWidth(3);
        int axis = selection.hasKey("areaPolygonHeightAxis", 3) ? selection.getInteger("areaPolygonHeightAxis") : 1;
        if (axis < 0 || axis > 2) return;
        int base = vertices[axis];
        int height = selection.getBoolean("areaPolygonHeightChosen") ? selection.getInteger("areaPolygonHeight")
            : closed && cursor != null ? cursor[axis] : base;
        updatePolygonOutline(vertices, cursor, closed, axis);
        java.util.Map<Long, Integer> corners = new java.util.HashMap<>();
        GL11.glBegin(GL11.GL_LINES);
        for (int[] edge : outline) {
            for (int level : new int[] { Math.min(base, height), Math.max(base, height) + 1 }) {
                polygonVertex(axis, edge[0], edge[1], level, px, py, pz);
                polygonVertex(axis, edge[2], edge[3], level, px, py, pz);
            }
            for (int i : new int[] { 0, 2 }) {
                long key = (long) edge[i] << 32 | edge[i + 1] & 0xffffffffL;
                corners.put(key, corners.getOrDefault(key, 0) | (edge[0] == edge[2] ? 1 : 2));
            }
        }
        corners.forEach((key, directions) -> {
            if (directions != 3) return;
            int x = (int) (key >> 32), z = (int) (long) key;
            polygonVertex(axis, x, z, Math.min(base, height), px, py, pz);
            polygonVertex(axis, x, z, Math.max(base, height) + 1, px, py, pz);
        });
        GL11.glEnd();
        int[] lock = selection.getIntArray("areaPolygonHeightPoint");
        if (closed && selection.getBoolean("areaPolygonHeightChosen") && lock.length == 3) {
            int u = axis == 0 ? 1 : 0, v = axis == 2 ? 1 : 2;
            GL11.glColor4f(subtract ? 1 : .35f, subtract ? .35f : .85f, subtract ? .35f : 1, 1);
            GL11.glLineWidth(5);
            GL11.glBegin(GL11.GL_LINES);
            polygonVertex(axis, lock[u] + .5, lock[v] + .5, Math.min(base, height), px, py, pz);
            polygonVertex(axis, lock[u] + .5, lock[v] + .5, Math.max(base, height) + 1, px, py, pz);
            GL11.glEnd();
        }
    }

    private static void updatePolygonOutline(int[] vertices, int[] cursor, boolean closed, int axis) {
        int[] planarCursor = closed ? null : cursor;
        if (!java.util.Arrays.equals(vertices, outlineVertices) || !java.util.Arrays.equals(planarCursor, outlineCursor)
            || closed != outlineClosed
            || axis != outlineAxis) {
            outlineVertices = vertices.clone();
            outlineCursor = planarCursor == null ? null : planarCursor.clone();
            outlineClosed = closed;
            outlineAxis = axis;
            outline = HologramSelectionOutline.polygon(vertices, planarCursor, closed, axis);
        }
    }

    private static int[] drawPolygonVertices(int[] vertices, double px, double py, double pz) {
        long remaining = polygonStartFlashUntil - System.nanoTime();
        boolean flash = remaining > 0 && remaining / 150_000_000L % 2 == 0;
        for (int i = 0; i < vertices.length; i += 3) {
            if (i == 0) {
                GL11.glLineWidth(flash ? 6 : 4);
                GL11.glColor4f(flash ? 1 : .75f, flash ? .45f : .2f, 1, 1);
            } else {
                GL11.glLineWidth(4);
                GL11.glColor4f(1, .55f, .1f, 1);
            }
            draw(
                vertices[i],
                vertices[i + 1],
                vertices[i + 2],
                vertices[i],
                vertices[i + 1],
                vertices[i + 2],
                px,
                py,
                pz);
        }
        if (vertices.length < 3) return new int[] { 0, 0 };
        Minecraft mc = Minecraft.getMinecraft();
        ScaledResolution resolution = new ScaledResolution(mc, mc.displayWidth, mc.displayHeight);
        int width = resolution.getScaledWidth(), height = resolution.getScaledHeight();
        CORNER_MODELVIEW.clear();
        CORNER_PROJECTION.clear();
        GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, CORNER_MODELVIEW);
        GL11.glGetFloat(GL11.GL_PROJECTION_MATRIX, CORNER_PROJECTION);
        CornerLabel label = cornerLabel(
            mc.fontRenderer,
            2,
            vertices[0] + .5 - px,
            vertices[1] + .5 - py,
            vertices[2] + .5 - pz,
            width,
            height);
        HologramWorldGuide.RenderWitness guide = HologramWorldGuide.lastRenderWitness();
        int topInset = guide == null ? 8 : guide.top + guide.height + 8;
        if (label == null || label.width > width - 8 || label.height > height - topInset - 4)
            return new int[] { vertices.length / 3, 0 };
        label.left = Math.max(4, Math.min(width - label.width - 4, label.screenX - label.width / 2.0));
        label.top = Math.max(topInset, Math.min(height - label.height - 4, label.screenY - label.height - 10));
        int matrixMode = GL11.glGetInteger(GL11.GL_MATRIX_MODE);
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        try {
            GL11.glDisable(GL11.GL_CULL_FACE);
            GL11.glEnable(GL11.GL_TEXTURE_2D);
            GL11.glAlphaFunc(GL11.GL_GREATER, .01f);
            GL11.glColor4f(1, 1, 1, 1);
            drawCornerLabel(mc.fontRenderer, label);
        } finally {
            GL11.glMatrixMode(matrixMode);
        }
        return new int[] { vertices.length / 3, 1 };
    }

    private static void polygonVertex(int axis, double u, double v, double height, double px, double py, double pz) {
        GL11.glVertex3d(
            (axis == 0 ? height : u) - px,
            (axis == 1 ? height : axis == 0 ? u : v) - py,
            (axis == 2 ? height : v) - pz);
    }
}
