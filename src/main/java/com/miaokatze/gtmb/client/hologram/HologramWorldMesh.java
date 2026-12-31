// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.culling.Frustrum;
import net.minecraft.entity.Entity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.miaokatzecore.client.camera.hud.InsetFrustum;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteComposite;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteRenderScope;

/** World projection owner for the same resident native section backend used by UI and captures. */
final class HologramWorldMesh implements AutoCloseable {

    private static final float ACTIVE_ALPHA = .72f;
    private static final long BUILD_NANOS = 3_000_000L;
    private static final int BUILD_CELLS = 256;
    private HologramState state;
    private HologramRenderGeometry geometry;
    private HologramNativeMesh mesh;
    private HologramIsoSiteDifference site;
    private World world;
    private HologramProjectionLayers.View worldLayers = HologramProjectionLayers.View.FULL;
    private final HologramProjectionComposite upper = HologramProjectionComposite.upper();
    private final HologramProjectionComposite insetUpper = HologramProjectionComposite.upper();
    private long registry = -1;
    private MiaoVisonLiteRenderer.WorldTransform transform;
    private final Map<HologramRegionCache.Key, Map<Integer, Problem>> problems = new HashMap<>();
    private final Map<HologramRegionCache.Key, double[]> sectionBounds = new HashMap<>();
    private List<HologramPlacementQueue.Spot> siblings = Collections.emptyList();
    private MiaoVisonLiteRenderer.WorldTransform copiesAt;
    private final List<CopyView> copies = new ArrayList<>();
    private final Set<HologramRegionCache.Key> dirty = new HashSet<>();
    private final Map<HologramRegionCache.Key, BitSet> assemblyHidden = new HashMap<>();
    private HologramRenderGeometry maskedGeometry;
    private MiaoVisonLiteRenderer.WorldTransform maskedPose;
    private long maskedRevision;
    private int[] anchor;
    private int drawnLists;
    private long generation;
    // Unlike generation (a presentation counter), this key stays stable while the primary view moves.
    private long insetRevision;

    long insetRevision() {
        return insetRevision;
    }

    private long meshBuilds, sectionInvalidations;

    private static final class CopyView {

        final MiaoVisonLiteRenderer.WorldTransform position;
        final Map<HologramRegionCache.Key, double[]> bounds = new HashMap<>();
        HologramNativeMesh.SectionFilter visible;

        CopyView(HologramPlacementQueue.Spot s, int[] pivot) {
            position = new MiaoVisonLiteRenderer.WorldTransform(s.x(), s.y(), s.z(), s.pose(), pivot);
        }
    }

    void draw(HologramState next, float partialTicks, int nextLayer) {
        drawnLists = 0;
        Minecraft client = Minecraft.getMinecraft();
        Entity camera = client.renderViewEntity;
        if (client.theWorld == null || camera == null) return;
        boolean moving = next.data.getBoolean("virtual") && next.data.getBoolean("moving");
        if (!moving) anchor = null;
        else if (client.currentScreen == null || next.data.getBoolean("localPreview"))
            anchor = HologramClient.movingAnchor(next);
        else if (world != client.theWorld || !sameGeometry(state, next) || !state.session.equals(next.session))
            anchor = null;
        if (moving && anchor == null) return;
        var position = position(next, anchor);
        prepare(next, client.theWorld, nextLayer, position);
        syncSite(HologramIsoSite.differenceFor(next));
        updateAssemblyVisibility();
        if (!dirty.isEmpty()) {
            insetRevision++;
            sectionInvalidations += dirty.size();
            dirty.forEach(problems::remove);
            mesh.invalidate(dirty, geometry);
            dirty.clear();
        }
        double px = camera.lastTickPosX + (camera.posX - camera.lastTickPosX) * partialTicks;
        double py = camera.lastTickPosY + (camera.posY - camera.lastTickPosY) * partialTicks;
        double pz = camera.lastTickPosZ + (camera.posZ - camera.lastTickPosZ) * partialTicks;
        Frustrum frustum = new Frustrum();
        frustum.setPosition(px, py, pz);
        double range = Math.max(16, client.gameSettings.renderDistanceChunks * 16);
        var local = HologramLocalPlacement.INSTANCE;
        // An assembly mask is baked into shared lists at the active site. Never project its holes elsewhere.
        List<HologramPlacementQueue.Spot> spots = next == local.display() && assemblyHidden.isEmpty() ? local.queue()
            .others() : Collections.emptyList();
        if (siblings != spots || !spots.isEmpty() && copiesAt != transform) {
            insetRevision++;
            siblings = spots;
            copiesAt = transform;
            copies.clear();
            for (var spot : spots) {
                if (coincident(position, spot)) continue;
                if (copies.stream()
                    .noneMatch(copy -> coincident(copy.position, spot))) copies.add(new CopyView(spot, position.pivot));
            }
        }
        var primary = visibility(position, sectionBounds, px, py, pz, range, frustum);
        for (var copy : copies) copy.visible = visibility(copy.position, copy.bounds, px, py, pz, range, frustum);
        if (!mesh.complete()) {
            double[] cameraPoint = localCamera(position, px, py, pz);
            mesh.prioritize(cameraPoint[0], cameraPoint[1], cameraPoint[2]);
            mesh.advance(System.nanoTime() + BUILD_NANOS, BUILD_CELLS, section -> {
                if (primary.visible(section)) return true;
                for (var copy : copies) if (copy.visible.visible(section)) return true;
                return false;
            });
        }
        for (var copy : copies)
            drawInstance(copy.position, copy.visible, px, py, pz, partialTicks, .38f, false, worldLayers);
        drawnLists = drawInstance(position, primary, px, py, pz, partialTicks, ACTIVE_ALPHA, false, worldLayers);
        generation++;
        MiaoVisonLiteRenderer.lastWorldGhosts = mesh.compiledVisibleCells();
        MiaoVisonLiteRenderer.lastWorldGeometry = mesh.compiledVisibleCells();
        MiaoVisonLiteRenderer.lastWorldGTGeometry = mesh.compiledGTCells();
        MiaoVisonLiteRenderer.lastWorldFallback = 0; // Native errors are explicit problems, never a fallback engine.
        MiaoVisonLiteRenderer.lastWorldPlacementOutlineColor = MiaoVisonLiteRenderer.placementOutlineColor(state);
    }

    // A dragged or pasted copy may temporarily be at the same pose. Leave the placement queue intact.
    static boolean coincident(MiaoVisonLiteRenderer.WorldTransform position, HologramPlacementQueue.Spot spot) {
        return position.x == spot.x() && position.y == spot.y()
            && position.z == spot.z()
            && (position.pose == spot.pose() || position.pose != null && java.util.Arrays.equals(
                position.pose.recipe(),
                spot.pose()
                    .recipe()));
    }

    void syncSite(HologramIsoSiteDifference next) {
        if (site != next) {
            site = next;
            if (mesh.compiledCells() > 0) dirty.addAll(geometry.sections());
        }
        if (site != null) site.drainChanges(dirty);
    }

    private static double[] localCamera(MiaoVisonLiteRenderer.WorldTransform transform, double px, double py,
        double pz) {
        HologramPreviewPose pose = transform.pose;
        double sx = px - transform.x, sy = py - transform.y, sz = pz - transform.z;
        if (pose != null) {
            double[] inverse = pose.inverse(sx - .5, sy - .5, sz - .5);
            sx = inverse[0] + .5 + transform.pivot[0];
            sy = inverse[1] + .5 + transform.pivot[1];
            sz = inverse[2] + .5 + transform.pivot[2];
        }
        return new double[] { sx, sy, sz };
    }

    private static HologramNativeMesh.SectionFilter visibility(MiaoVisonLiteRenderer.WorldTransform position,
        Map<HologramRegionCache.Key, double[]> cache, double px, double py, double pz, double range, Frustrum frustum) {
        Map<HologramRegionCache.Key, Boolean> visibility = new HashMap<>();
        return key -> visibility.computeIfAbsent(key, section -> {
            double[] b = cache.computeIfAbsent(section, k -> bounds(position, k));
            double dx = Math.max(b[0] - px, Math.max(0, px - b[3]));
            double dy = Math.max(b[1] - py, Math.max(0, py - b[4]));
            double dz = Math.max(b[2] - pz, Math.max(0, pz - b[5]));
            return dx * dx + dy * dy + dz * dz <= range * range
                && frustum.isBoundingBoxInFrustum(AxisAlignedBB.getBoundingBox(b[0], b[1], b[2], b[3], b[4], b[5]));
        });
    }

    private static boolean inView(InsetFrustum view, MiaoVisonLiteRenderer.WorldTransform position,
        Map<HologramRegionCache.Key, double[]> cache, HologramRegionCache.Key section) {
        double[] b = cache.get(section);
        if (b == null) {
            b = bounds(position, section);
            cache.put(section, b);
        }
        return view.visible(b[0], b[1], b[2]);
    }

    // Reuse the native lists, including sections outside the player's first-person frustum.
    int prepareInset(HologramState source, InsetFrustum view) {
        if (mesh == null || !sameGeometry(state, source) || world != Minecraft.getMinecraft().theWorld) return -1;
        if (!mesh.complete()) mesh.advance(System.nanoTime() + 1_500_000L, BUILD_CELLS, section -> {
            if (inView(view, transform, sectionBounds, section)) return true;
            for (var copy : copies) if (inView(view, copy.position, copy.bounds, section)) return true;
            return false;
        });
        return mesh.compiledCells();
    }

    void drawInset(InsetFrustum view, double x, double y, double z, float partialTicks,
        HologramProjectionLayers.View layers) {
        if (mesh == null || transform == null) return;
        for (var copy : copies) drawInstance(
            copy.position,
            key -> inView(view, copy.position, copy.bounds, key),
            x,
            y,
            z,
            partialTicks,
            .34f,
            true,
            layers);
        drawInstance(
            transform,
            key -> inView(view, transform, sectionBounds, key),
            x,
            y,
            z,
            partialTicks,
            ACTIVE_ALPHA,
            true,
            layers);
    }

    // SDL GPU maps CONSTANT_ALPHA and its inverse to ONE. A uniform RGBA constant gives the same
    // interpolation on every channel, including alpha, with factors supported by both backends.
    static void projectionOpacity(float alpha) {
        GL14.glBlendColor(alpha, alpha, alpha, alpha);
        GL11.glBlendFunc(0x8001 /* GL_CONSTANT_COLOR */, 0x8002 /* GL_ONE_MINUS_CONSTANT_COLOR */);
    }

    private int drawInstance(MiaoVisonLiteRenderer.WorldTransform position,
        HologramNativeMesh.SectionFilter sectionVisible, double px, double py, double pz, float partialTicks,
        float alpha, boolean inset, HologramProjectionLayers.View layers) {
        int lists = 0;
        double[] cameraPoint = localCamera(position, px, py, pz);
        try (MiaoVisonLiteRenderScope ignored = MiaoVisonLiteRenderScope.enter()) {
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glTranslated(-px, -py, -pz);
            GL11.glTranslated(position.x, position.y, position.z);
            if (position.pose != null) HologramLocalPlacement.rotateGl(position.pose, position.pivot);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glEnable(GL11.GL_CULL_FACE);
            GL11.glCullFace(GL11.GL_BACK);
            GL11.glFrontFace(GL11.GL_CCW);
            GL11.glEnable(GL11.GL_ALPHA_TEST);
            GL11.glAlphaFunc(GL11.GL_GREATER, .01f);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            // Leave terrain in front of coincident previews, including mobile copies with no site census.
            // The color pass must still pass at the exact depth written by its own shell.
            var depth = HologramSceneDepth.world(GL11.glGetInteger(GL11.GL_DEPTH_FUNC));
            depth.apply(false);
            // Only the active solid shell occludes its interior. Queued copies stay see-through.
            boolean solidShell = inset || position.same(transform);
            GL11.glDepthMask(solidShell);
            if (solidShell && (layers.fading || layers == HologramProjectionLayers.View.FULL)) {
                // Split lists contain caps between adjacent layers. Settle nearest depth before
                // tinting so a tall column is no darker than a single exposed top. Never replay TESRs.
                GL11.glPushAttrib(GL11.GL_COLOR_BUFFER_BIT);
                try {
                    GL11.glColorMask(false, false, false, false);
                    mesh.draw(0, cameraPoint[0], cameraPoint[1], cameraPoint[2], sectionVisible, layers::solid);
                } finally {
                    GL11.glPopAttrib();
                }
            }
            GL11.glEnable(GL11.GL_BLEND);
            projectionOpacity(alpha);
            for (int pass = 0; pass < 2; pass++) {
                if (pass == 1) {
                    GL11.glDepthMask(false);
                    projectionOpacity(alpha * .68f);
                }
                lists += mesh.draw(pass, cameraPoint[0], cameraPoint[1], cameraPoint[2], sectionVisible, layers::solid);
                mesh.drawDynamic(pass, partialTicks, sectionVisible, tile -> layers.solid(tile.yCoord));
            }
            if (layers.fading && position.same(transform)) lists += drawGhost(
                cameraPoint,
                sectionVisible,
                layers.source,
                partialTicks,
                inset ? insetUpper : upper,
                depth);
            drawProblems(sectionVisible, layers);
            if ((lists > 0 || site != null) && position.same(transform))
                HologramWorldTools.outline(state, layers.relative, inset);
        }
        return lists;
    }

    /** Resolve upper layers against the scene and the active layer, leaving their depths untouched. */
    private int drawGhost(double[] camera, HologramNativeMesh.SectionFilter visible, int sourceLayer,
        float partialTicks, HologramProjectionComposite surface, HologramSceneDepth depth) {
        try (MiaoVisonLiteRenderScope scope = MiaoVisonLiteRenderScope.enter()) {
            if (!surface.beginViewport()) return 0;
            int count = 0;
            for (int pass = 0; pass < 2; pass++) {
                MiaoVisonLiteComposite.nativePass(pass);
                depth.apply(false);
                count += mesh.draw(pass, camera[0], camera[1], camera[2], visible, y -> y > sourceLayer);
                mesh.drawDynamic(pass, partialTicks, visible, tile -> tile.yCoord > sourceLayer);
            }
            surface.composite(scope);
            return count;
        }
    }

    /** Source/pose acceptance is CPU-only. Static compilation remains in the render owner's bounded advance. */
    void prepare(HologramState next, World nextWorld, int nextLayer, MiaoVisonLiteRenderer.WorldTransform position) {
        long adapters = HologramNativeRenderRegistry.generation();
        boolean nextFade = nextLayer != Integer.MAX_VALUE && HologramProjectionLayers.WORLD.fading(next);
        worldLayers = worldLayers.select(nextLayer, next.data.getInteger("y"), nextFade);
        if (mesh == null || world != nextWorld || !sameGeometry(state, next) || registry != adapters) {
            close();
            state = next;
            geometry = new HologramRenderGeometry(next);
            world = nextWorld;
            registry = adapters;
            transform = position;
            mesh = new HologramNativeMesh(
                geometry,
                state.data.getInteger("mode") == 2,
                this::include,
                true,
                ACTIVE_ALPHA,
                false).splitLayers();
            insetRevision++;
            meshBuilds++;
            return;
        }
        if (state != next) snapshotChanged(state, next, java.util.Collections.emptySet());
        if (position.same(transform)) return;
        insetRevision++;
        transform = position;
        sectionBounds.clear();
    }

    HologramNativeMesh.Flight retainFlight(HologramState owner, World currentWorld,
        MiaoVisonLiteRenderer.WorldTransform position) {
        return mesh != null && world == currentWorld
            && state == owner
            && position.same(transform)
            && registry == HologramNativeRenderRegistry.generation()
            && dirty.isEmpty()
            && worldLayers.relative == Integer.MAX_VALUE ? mesh.retainFlight() : null;
    }

    static boolean sameGeometry(HologramState first, HologramState second) {
        return first != null && second != null
            && first.cells == second.cells
            && first.regions == second.regions
            && first.data.getBoolean("virtual") == second.data.getBoolean("virtual")
            && (first.data.getInteger("mode") == 2) == (second.data.getInteger("mode") == 2);
    }

    boolean include(int ordinal, int x, int y, int z, HologramState.Cell cell) {
        HologramRegionCache.Key section = section(x, y, z);
        BitSet hidden = assemblyHidden.get(section);
        if (hidden != null && hidden.get(HologramAssemblyMask.index(x, y, z))) return false;
        Map<Integer, Problem> previous = problems.get(section);
        if (previous != null && previous.remove(ordinal) != null && previous.isEmpty()) problems.remove(section);
        if (cell.anchor && !state.data.getBoolean("virtual")) return false;
        if (site != null) {
            // Compact palettes reuse descriptors. The census is keyed by the actual cell ordinal.
            var kind = site.shown.kind(ordinal);
            if (kind.outline != 0) problems.computeIfAbsent(section, unused -> new LinkedHashMap<>())
                .put(ordinal, new Problem(x, y, z, kind.outline));
            return kind == HologramIsoSiteDifference.Kind.MISSING;
        }
        if (HologramJobVisuals.completed(state, ordinal, cell)) return false;
        if (cell.sourceMissing || cell.missingBlock || HologramJobVisuals.failed(state, ordinal)) {
            problems.computeIfAbsent(section, unused -> new LinkedHashMap<>())
                .put(ordinal, new Problem(x, y, z, 0xe6747a));
        }
        return true;
    }

    static MiaoVisonLiteRenderer.WorldTransform position(HologramState next, int[] anchor) {
        HologramLocalPlacement local = next.data.getBoolean("localPreview") ? HologramLocalPlacement.INSTANCE : null;
        return new MiaoVisonLiteRenderer.WorldTransform(
            anchor == null ? 0 : anchor[0] - next.data.getInteger("x"),
            anchor == null ? 0 : anchor[1] - next.data.getInteger("y"),
            anchor == null ? 0 : anchor[2] - next.data.getInteger("z"),
            local == null ? null : local.previewPose(),
            local == null ? new int[3] : local.pivot());
    }

    static double[] projectionBounds(HologramState state, int[] anchor) {
        int[] b = state.worldBounds();
        return bounds(position(state, anchor), b[0], b[1], b[2], b[3], b[4], b[5]);
    }

    private static double[] bounds(MiaoVisonLiteRenderer.WorldTransform transform, HologramRegionCache.Key section) {
        int x = section.x << 4, y = section.y << 4, z = section.z << 4;
        return bounds(transform, x, y, z, x + 16, y + 16, z + 16);
    }

    static double[] bounds(MiaoVisonLiteRenderer.WorldTransform transform, int x0, int y0, int z0, int x1, int y1,
        int z1) {
        double[] bounds = { Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY };
        for (int corner = 0; corner < 8; corner++) {
            double[] point;
            int x = (corner & 1) == 0 ? x0 : x1, y = (corner & 2) == 0 ? y0 : y1, z = (corner & 4) == 0 ? z0 : z1;
            if (transform.pose == null) point = new double[] { x + transform.x, y + transform.y, z + transform.z };
            else {
                int[] turned = transform.pose.apply(
                    2 * (x - transform.pivot[0]) - 1,
                    2 * (y - transform.pivot[1]) - 1,
                    2 * (z - transform.pivot[2]) - 1);
                point = new double[] { (turned[0] + 1) * .5 + transform.x, (turned[1] + 1) * .5 + transform.y,
                    (turned[2] + 1) * .5 + transform.z };
            }
            for (int axis = 0; axis < 3; axis++) {
                bounds[axis] = Math.min(bounds[axis], point[axis]);
                bounds[axis + 3] = Math.max(bounds[axis + 3], point[axis]);
            }
        }
        return bounds;
    }

    /** The projector may have its own detached geometry at the worksite. Remove only coincident occupied cells. */
    private void updateAssemblyVisibility() {
        long revision = HologramAssemblyAnimation.projectionRevision();
        if (revision == 0) {
            if (!assemblyHidden.isEmpty()) {
                dirty.addAll(assemblyHidden.keySet());
                assemblyHidden.clear();
            }
            maskedRevision = 0;
            maskedGeometry = null;
            maskedPose = null;
            return;
        }
        if (maskedRevision == revision && geometry == maskedGeometry && transform == maskedPose) return;
        maskedRevision = revision;
        maskedPose = transform;
        maskedGeometry = geometry;
        var next = new HashMap<HologramRegionCache.Key, BitSet>();
        for (var key : geometry.sections()) {
            double[] b = sectionBounds.computeIfAbsent(key, k -> bounds(transform, k));
            if (!HologramAssemblyAnimation.previewColumn((int) b[0], (int) b[2], (int) b[3] - 1, (int) b[5] - 1))
                continue;
            BitSet bits = new BitSet();
            geometry.visit(key, 0, geometry.sectionSize(key), (i, x, y, z, cell) -> {
                if (overlaps(transform, x, y, z, HologramAssemblyAnimation::previewCell))
                    bits.set(HologramAssemblyMask.index(x, y, z));
            });
            if (!bits.isEmpty()) next.put(key, bits);
        }
        assemblyHidden.forEach((key, bits) -> { if (!bits.equals(next.get(key))) dirty.add(key); });
        next.forEach((key, bits) -> { if (!bits.equals(assemblyHidden.get(key))) dirty.add(key); });
        assemblyHidden.clear();
        assemblyHidden.putAll(next);
    }

    static boolean overlaps(MiaoVisonLiteRenderer.WorldTransform transform, int x, int y, int z,
        HologramAssemblyField.Occupied occupied) {
        if (transform.pose == null) return occupied.at(x + transform.x, y + transform.y, z + transform.z);
        int[] p = transform.pose.apply(x - transform.pivot[0], y - transform.pivot[1], z - transform.pivot[2]);
        return occupied.at(p[0] + transform.x, p[1] + transform.y, p[2] + transform.z);
    }

    private void drawProblems(HologramNativeMesh.SectionFilter visible, HologramProjectionLayers.View layers) {
        if (problems.isEmpty() && mesh.failures()
            .isEmpty()) return;
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glLineWidth(1.5f);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        Tessellator tess = Tessellator.instance;
        tess.startDrawing(GL11.GL_LINES);
        for (Map.Entry<HologramRegionCache.Key, Map<Integer, Problem>> entry : problems.entrySet())
            if (visible.visible(entry.getKey())) for (Problem problem : entry.getValue()
                .values()) if (layers.solid(problem.y)) problem.draw(tess);
        for (String coordinate : mesh.failures()
            .keySet()) {
            String[] components = coordinate.split(":");
            int x = Integer.parseInt(components[0]), y = Integer.parseInt(components[1]),
                z = Integer.parseInt(components[2]);
            // Missing client geometry says nothing about whether the server can place this block.
            if (layers.solid(y) && visible.visible(section(x, y, z))) new Problem(x, y, z, 0xeab966).draw(tess);
        }
        tess.draw();
    }

    void snapshotChanged(HologramState previous, HologramState next, Set<HologramRegionCache.Key> changed) {
        if (state != previous || mesh == null || !sameGeometry(previous, next) && changed.isEmpty()) return;
        state = next;
        geometry = new HologramRenderGeometry(next);
        dirty.addAll(changed);
        // Metadata-only publications still replace descriptor lookup without discarding resident batches.
        mesh.invalidate(java.util.Collections.emptySet(), geometry);
    }

    void jobVisualChanged(HologramState owner, int[] indices) {
        if (state != owner || geometry == null) return;
        for (int ordinal : indices) {
            int[] position = geometry.position(ordinal);
            boundary(position[0], position[1], position[2]);
        }
    }

    private void boundary(int x, int y, int z) {
        dirty(x >> 4, y >> 4, z >> 4);
        if ((x & 15) == 0) dirty((x >> 4) - 1, y >> 4, z >> 4);
        if ((x & 15) == 15) dirty((x >> 4) + 1, y >> 4, z >> 4);
        if ((y & 15) == 0) dirty(x >> 4, (y >> 4) - 1, z >> 4);
        if ((y & 15) == 15) dirty(x >> 4, (y >> 4) + 1, z >> 4);
        if ((z & 15) == 0) dirty(x >> 4, y >> 4, (z >> 4) - 1);
        if ((z & 15) == 15) dirty(x >> 4, y >> 4, (z >> 4) + 1);
    }

    private void dirty(int x, int y, int z) {
        HologramRegionCache.Key key = new HologramRegionCache.Key(x, y, z);
        if (geometry.sections()
            .contains(key)) dirty.add(key);
    }

    private static HologramRegionCache.Key section(int x, int y, int z) {
        return new HologramRegionCache.Key(x >> 4, y >> 4, z >> 4);
    }

    MiaoVisonLiteRenderer.WorldRenderWitness witness() {
        return mesh == null || drawnLists == 0 ? null
            : new MiaoVisonLiteRenderer.WorldRenderWitness(
                state,
                anchor,
                transform.x,
                transform.y,
                transform.z,
                generation,
                drawnLists);
    }

    int pendingSections() {
        return dirty.size();
    }

    boolean sectionDirty(HologramRegionCache.Key key) {
        return dirty.contains(key);
    }

    int problemCells() {
        int count = 0;
        for (Map<Integer, Problem> section : problems.values()) count += section.size();
        return count;
    }

    long compilations() {
        return mesh == null ? 0 : mesh.compilations();
    }

    @Override
    public void close() {
        upper.close();
        insetUpper.close();
        if (mesh != null) mesh.close();
        mesh = null;
        site = null;
        state = null;
        geometry = null;
        maskedGeometry = null;
        maskedPose = null;
        maskedRevision = 0;
        assemblyHidden.clear();
        world = null;
        transform = null;
        problems.clear();
        sectionBounds.clear();
        siblings = Collections.emptyList();
        copiesAt = null;
        copies.clear();
        dirty.clear();
        drawnLists = 0;
    }

    private static final class Problem {

        final int x, y, z, color;

        Problem(int x, int y, int z, int color) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.color = color;
        }

        void draw(Tessellator tess) {
            tess.setColorRGBA_F((color >>> 16 & 255) / 255f, (color >>> 8 & 255) / 255f, (color & 255) / 255f, .96f);
            for (int axis = 0; axis < 3; axis++) for (int a = 0; a < 2; a++) for (int b = 0; b < 2; b++) {
                double u = a == 0 ? -.018 : 1.018, v = b == 0 ? -.018 : 1.018;
                if (axis == 0) {
                    tess.addVertex(x - .018, y + u, z + v);
                    tess.addVertex(x + 1.018, y + u, z + v);
                }
                if (axis == 1) {
                    tess.addVertex(x + u, y - .018, z + v);
                    tess.addVertex(x + u, y + 1.018, z + v);
                }
                if (axis == 2) {
                    tess.addVertex(x + u, y + v, z - .018);
                    tess.addVertex(x + u, y + v, z + 1.018);
                }
            }
        }
    }
}
