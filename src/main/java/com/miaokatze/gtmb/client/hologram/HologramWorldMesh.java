// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ChunkProviderClient;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.culling.Frustrum;
import net.minecraft.entity.Entity;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;
import net.minecraft.world.chunk.EmptyChunk;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.gtmb.hologram.HologramProjectionIdentity;
import com.miaokatze.gtmb.hologram.HologramProjectionIdentity.Site;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteRenderScope;

import gregtech.common.blocks.ItemMachines;

/** World projection owner for the same resident native section backend used by UI and captures. */
final class HologramWorldMesh implements AutoCloseable {

    private static final long BUILD_NANOS = 3_000_000L;
    private static final int BUILD_CELLS = 256;
    private HologramState state;
    private HologramRenderGeometry geometry;
    private HologramNativeMesh mesh;
    private World world;
    private int layer;
    private long registry = -1;
    private MiaoVisonLiteRenderer.WorldTransform transform;
    private final Map<Object, HologramProjectionIdentity.Target> targets = new IdentityHashMap<>();
    private final Map<HologramRegionCache.Key, Set<Integer>> matched = new HashMap<>();
    private final Map<HologramRegionCache.Key, Map<Integer, Problem>> problems = new HashMap<>();
    private final Map<HologramRegionCache.Key, double[]> sectionBounds = new HashMap<>();
    private final Set<HologramRegionCache.Key> dirty = new HashSet<>();
    private final Set<HologramRegionCache.Key> classified = new HashSet<>();
    private final Map<HologramRegionCache.Key, DestinationSection> destinations = new HashMap<>();
    private int matchedCells;
    private int[] anchor;
    private int drawnLists;
    private long generation;
    private long matchQueries;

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
        int ox = anchor == null ? 0 : anchor[0] - next.data.getInteger("x");
        int oy = anchor == null ? 0 : anchor[1] - next.data.getInteger("y");
        int oz = anchor == null ? 0 : anchor[2] - next.data.getInteger("z");
        HologramLocalPlacement local = next.data.getBoolean("localPreview") ? HologramLocalPlacement.INSTANCE : null;
        HologramPreviewPose pose = local == null ? null : local.previewPose();
        MiaoVisonLiteRenderer.WorldTransform position = new MiaoVisonLiteRenderer.WorldTransform(
            ox,
            oy,
            oz,
            pose,
            local == null ? new int[3] : local.pivot());
        destinations.clear();
        prepare(next, client.theWorld, nextLayer, position);
        if (!dirty.isEmpty()) {
            for (HologramRegionCache.Key key : dirty) {
                Set<Integer> old = matched.remove(key);
                if (old != null) matchedCells -= old.size();
                problems.remove(key);
                classified.remove(key);
            }
            mesh.invalidate(dirty, geometry);
            dirty.clear();
        }
        double px = camera.lastTickPosX + (camera.posX - camera.lastTickPosX) * partialTicks;
        double py = camera.lastTickPosY + (camera.posY - camera.lastTickPosY) * partialTicks;
        double pz = camera.lastTickPosZ + (camera.posZ - camera.lastTickPosZ) * partialTicks;
        double sx = px - ox, sy = py - oy, sz = pz - oz;
        if (pose != null) {
            double[] inverse = pose.inverse(sx - .5, sy - .5, sz - .5);
            sx = inverse[0] + .5 + transform.pivot[0];
            sy = inverse[1] + .5 + transform.pivot[1];
            sz = inverse[2] + .5 + transform.pivot[2];
        }
        Frustrum frustum = new Frustrum();
        frustum.setPosition(px, py, pz);
        double range = Math.max(16, client.gameSettings.renderDistanceChunks * 16);
        Map<HologramRegionCache.Key, Boolean> visibility = new HashMap<>();
        HologramNativeMesh.SectionFilter sectionVisible = key -> visibility.computeIfAbsent(key, section -> {
            double[] b = sectionBounds.computeIfAbsent(section, this::bounds);
            double dx = Math.max(b[0] - px, Math.max(0, px - b[3]));
            double dy = Math.max(b[1] - py, Math.max(0, py - b[4]));
            double dz = Math.max(b[2] - pz, Math.max(0, pz - b[5]));
            return dx * dx + dy * dy + dz * dz <= range * range
                && frustum.isBoundingBoxInFrustum(AxisAlignedBB.getBoundingBox(b[0], b[1], b[2], b[3], b[4], b[5]));
        });
        if (!mesh.complete()) {
            mesh.prioritize(sx, sy, sz);
            mesh.advance(System.nanoTime() + BUILD_NANOS, BUILD_CELLS, sectionVisible);
        }
        drawnLists = 0;
        try (MiaoVisonLiteRenderScope ignored = MiaoVisonLiteRenderScope.enter()) {
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glTranslated(-px, -py, -pz);
            GL11.glTranslated(ox, oy, oz);
            if (local != null) local.rotateGl();
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glEnable(GL11.GL_CULL_FACE);
            GL11.glCullFace(GL11.GL_BACK);
            GL11.glFrontFace(GL11.GL_CCW);
            GL11.glEnable(GL11.GL_ALPHA_TEST);
            GL11.glAlphaFunc(GL11.GL_GREATER, .01f);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthMask(false);
            GL11.glEnable(GL11.GL_BLEND);
            GL14.glBlendColor(1, 1, 1, .38f);
            GL11.glBlendFunc(0x8003, 0x8004);
            for (int pass = 0; pass < 2; pass++) {
                drawnLists += mesh.draw(pass, sx, sy, sz, sectionVisible);
                mesh.drawDynamic(pass, partialTicks, sectionVisible);
            }
            drawProblems(sectionVisible);
        }
        generation++;
        MiaoVisonLiteRenderer.lastWorldMatched = matchedCells;
        MiaoVisonLiteRenderer.lastWorldGhosts = mesh.compiledVisibleCells();
        MiaoVisonLiteRenderer.lastWorldGeometry = mesh.compiledVisibleCells();
        MiaoVisonLiteRenderer.lastWorldGTGeometry = mesh.compiledGTCells();
        MiaoVisonLiteRenderer.lastWorldFallback = 0; // Native errors are explicit problems, never a fallback engine.
        MiaoVisonLiteRenderer.lastWorldPlacementOutlineColor = MiaoVisonLiteRenderer.placementOutlineColor(state);
    }

    /** Source/pose acceptance is CPU-only. Static compilation remains in the render owner's bounded advance. */
    void prepare(HologramState next, World nextWorld, int nextLayer, MiaoVisonLiteRenderer.WorldTransform position) {
        long adapters = HologramNativeRenderRegistry.generation();
        if (mesh == null || world != nextWorld
            || !sameGeometry(state, next)
            || layer != nextLayer
            || registry != adapters
            || layer != Integer.MAX_VALUE && state.data.getInteger("y") != next.data.getInteger("y")) {
            close();
            state = next;
            geometry = new HologramRenderGeometry(next);
            world = nextWorld;
            layer = nextLayer;
            registry = adapters;
            transform = position;
            mesh = new HologramNativeMesh(
                geometry,
                state.data.getInteger("mode") == 2,
                this::include,
                true,
                .38f,
                false);
            return;
        }
        if (state != next) snapshotChanged(state, next, java.util.Collections.emptySet());
        if (position.same(transform)) return;
        if (position.pose != transform.pose) targets.clear();
        transform = position;
        sectionBounds.clear();
        // An untouched source section has no GPU lists or destination checks to discard. For a compiled
        // section without visible differences, native air/unloaded sections preserve its existing mask.
        if (state.data.getInteger("mode") != 2) for (HologramRegionCache.Key key : classified) {
            if (matched.containsKey(key) || problems.containsKey(key) || !unchangedInEmptyDestination(key))
                dirty.add(key);
        }
    }

    static boolean sameGeometry(HologramState first, HologramState second) {
        return first != null && second != null
            && first.cells == second.cells
            && first.regions == second.regions
            && first.data.getBoolean("virtual") == second.data.getBoolean("virtual")
            && (first.data.getInteger("mode") == 2) == (second.data.getInteger("mode") == 2);
    }

    private boolean unchangedInEmptyDestination(HologramRegionCache.Key key) {
        int x = key.x << 4, y = key.y << 4, z = key.z << 4;
        int[] start = transform.apply(x, y, z), end = transform.apply(x + 15, y + 15, z + 15);
        for (int sx = Math.min(start[0], end[0]) >> 4; sx <= Math.max(start[0], end[0]) >> 4; sx++)
            for (int sy = Math.min(start[1], end[1]) >> 4; sy <= Math.max(start[1], end[1]) >> 4; sy++)
                for (int sz = Math.min(start[2], end[2]) >> 4; sz <= Math.max(start[2], end[2]) >> 4; sz++)
                    if (destination(new HologramRegionCache.Key(sx, sy, sz)) == DestinationSection.BLOCKS) return false;
        return true;
    }

    private DestinationSection destination(HologramRegionCache.Key key) {
        return destinations.computeIfAbsent(key, position -> {
            if (world == null || !(world.getChunkProvider() instanceof ChunkProviderClient provider)
                || position.y < 0
                || position.y >= 16) return DestinationSection.BLOCKS;
            var chunk = provider.provideChunk(position.x, position.z);
            if (chunk instanceof EmptyChunk) return DestinationSection.UNLOADED;
            var section = chunk.getBlockStorageArray()[position.y];
            return section == null || section.isEmpty() ? DestinationSection.AIR : DestinationSection.BLOCKS;
        });
    }

    boolean include(int ordinal, int x, int y, int z, HologramState.Cell cell) {
        HologramRegionCache.Key section = section(x, y, z);
        classified.add(section);
        Set<Integer> previousMatches = matched.get(section);
        if (previousMatches != null && previousMatches.remove(ordinal)) {
            matchedCells--;
            if (previousMatches.isEmpty()) matched.remove(section);
        }
        Map<Integer, Problem> previousProblems = problems.get(section);
        if (previousProblems != null && previousProblems.remove(ordinal) != null && previousProblems.isEmpty())
            problems.remove(section);
        if (!cell.anchor && layer != Integer.MAX_VALUE && y - state.data.getInteger("y") != layer) return false;
        if (cell.anchor && !state.data.getBoolean("virtual")) return false;
        if (HologramJobVisuals.completed(state, ordinal, cell)) return false;
        boolean removal = state.data.getInteger("mode") == 2;
        HologramProjectionIdentity.Target target = removal ? null : target(cell);
        int[] at = transform.apply(x, y, z);
        Site observation = Site.UNKNOWN;
        if (target != null) {
            matchQueries++;
            observation = switch (destination(section(at[0], at[1], at[2]))) {
                case AIR -> target.inEmptySection();
                case UNLOADED -> Site.UNKNOWN;
                case BLOCKS -> target.observe(world, at[0], at[1], at[2]);
            };
        }
        if (observation == Site.MATCH) {
            if (matched.computeIfAbsent(section, unused -> new HashSet<>())
                .add(ordinal)) matchedCells++;
            return false;
        }
        boolean conflict = observation == Site.CONFLICT;
        String status = HologramJobVisuals.status(state, ordinal, cell);
        boolean problem = MiaoVisonLiteRenderer.problemOutline(state, ordinal, cell, removal);
        boolean siteConflict = !removal && !cell.sourceMissing
            && !cell.missingBlock
            && ("occupied".equals(cell.status) || "blocked".equals(cell.status) || "conflict".equals(cell.status))
            && cell.status.equals(status);
        if (siteConflict && (observation == Site.EMPTY || observation == Site.UNKNOWN && target != null
            || target == null && world != null
                && world.blockExists(at[0], at[1], at[2])
                && world.getBlock(at[0], at[1], at[2]) == Blocks.air))
            problem = false;
        if (conflict || problem) {
            problems.computeIfAbsent(section, unused -> new LinkedHashMap<>())
                .put(ordinal, new Problem(x, y, z, conflict ? 0xe6747a : cell.color()));
        }
        return !"removed".equals(status);
    }

    private HologramProjectionIdentity.Target target(HologramState.Cell cell) {
        Object identity = cell.descriptorIdentity();
        if (targets.containsKey(identity)) return targets.get(identity);
        NBTTagCompound payload = cell.hasDisplayTag(false, "nativeTile", 10) ? cell.display(false)
            .getCompoundTag("nativeTile") : null;
        HologramProjectionIdentity.Target target = HologramProjectionIdentity.target(
            cell.block(false),
            cell.wantMeta,
            cell.targetFacing,
            cell.targetStack,
            cell.sourceClass,
            payload,
            transform.pose,
            cell.targetStack != null && cell.targetStack.getItem() instanceof ItemMachines ? cell.display(false)
                : null);
        targets.put(identity, target);
        return target;
    }

    private double[] bounds(HologramRegionCache.Key section) {
        double[] bounds = { Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY };
        for (int dx = 0; dx <= 16; dx += 16) for (int dy = 0; dy <= 16; dy += 16) for (int dz = 0; dz <= 16; dz += 16) {
            double[] point;
            int x = (section.x << 4) + dx, y = (section.y << 4) + dy, z = (section.z << 4) + dz;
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

    private void drawProblems(HologramNativeMesh.SectionFilter visible) {
        if (problems.isEmpty() && mesh.failures()
            .isEmpty()) return;
        GL11.glDisable(GL11.GL_TEXTURE_2D);
        GL11.glLineWidth(1.25f);
        GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        Tessellator tess = Tessellator.instance;
        tess.startDrawing(GL11.GL_LINES);
        for (Map.Entry<HologramRegionCache.Key, Map<Integer, Problem>> entry : problems.entrySet())
            if (visible.visible(entry.getKey())) for (Problem problem : entry.getValue()
                .values()) problem.draw(tess);
        for (String coordinate : mesh.failures()
            .keySet()) {
            String[] components = coordinate.split(":");
            int x = Integer.parseInt(components[0]), y = Integer.parseInt(components[1]),
                z = Integer.parseInt(components[2]);
            if (visible.visible(section(x, y, z))) new Problem(x, y, z, 0xe6747a).draw(tess);
        }
        tess.draw();
    }

    void snapshotChanged(HologramState previous, HologramState next, Set<HologramRegionCache.Key> changed) {
        if (state != previous || mesh == null
            || !sameGeometry(previous, next) && changed.isEmpty()
            || layer != Integer.MAX_VALUE && previous.data.getInteger("y") != next.data.getInteger("y")) return;
        state = next;
        geometry = new HologramRenderGeometry(next);
        if (previous.cells != next.cells) targets.clear();
        dirty.addAll(changed);
        // Metadata-only publications still replace descriptor lookup without discarding resident batches.
        mesh.invalidate(java.util.Collections.emptySet(), geometry);
    }

    void blockChanged(int x, int y, int z) {
        if (geometry == null || transform == null) return;
        destinations.remove(section(x, y, z));
        int[] at = transform.inverse(x, y, z);
        if (geometry.ordinalAt(at[0], at[1], at[2]) >= 0) boundary(at[0], at[1], at[2]);
    }

    void chunkChanged(int x, int z, int sectionMask) {
        if (geometry == null || transform == null) return;
        for (int sy = 0; sy < 16; sy++) {
            if ((sectionMask & 1 << sy) == 0) continue;
            destinations.remove(new HologramRegionCache.Key(x, sy, z));
            int[] min = { Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE };
            int[] max = { Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE };
            for (int dx = 0; dx <= 15; dx += 15)
                for (int dy = 0; dy <= 15; dy += 15) for (int dz = 0; dz <= 15; dz += 15) {
                    int[] at = transform.inverse((x << 4) + dx, (sy << 4) + dy, (z << 4) + dz);
                    for (int axis = 0; axis < 3; axis++) {
                        min[axis] = Math.min(min[axis], at[axis]);
                        max[axis] = Math.max(max[axis], at[axis]);
                    }
                }
            for (int gx = min[0] >> 4; gx <= max[0] >> 4; gx++) for (int gy = min[1] >> 4; gy <= max[1] >> 4; gy++)
                for (int gz = min[2] >> 4; gz <= max[2] >> 4; gz++) {
                    dirty(gx, gy, gz);
                    dirty(gx - 1, gy, gz);
                    dirty(gx + 1, gy, gz);
                    dirty(gx, gy - 1, gz);
                    dirty(gx, gy + 1, gz);
                    dirty(gx, gy, gz - 1);
                    dirty(gx, gy, gz + 1);
                }
        }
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

    int matchedCells() {
        return matchedCells;
    }

    int problemCells() {
        int count = 0;
        for (Map<Integer, Problem> section : problems.values()) count += section.size();
        return count;
    }

    long matchQueries() {
        return matchQueries;
    }

    int descriptorTargets() {
        return targets.size();
    }

    long compilations() {
        return mesh == null ? 0 : mesh.compilations();
    }

    MiaoVisonLiteRenderer.WorldTransform transform() {
        return transform;
    }

    @Override
    public void close() {
        if (mesh != null) mesh.close();
        mesh = null;
        state = null;
        geometry = null;
        world = null;
        transform = null;
        targets.clear();
        matched.clear();
        problems.clear();
        sectionBounds.clear();
        dirty.clear();
        classified.clear();
        destinations.clear();
        matchedCells = drawnLists = 0;
        matchQueries = 0;
    }

    private enum DestinationSection {
        AIR,
        UNLOADED,
        BLOCKS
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
            tess.setColorRGBA_F((color >>> 16 & 255) / 255f, (color >>> 8 & 255) / 255f, (color & 255) / 255f, .65f);
            for (int axis = 0; axis < 3; axis++) for (int a = 0; a < 2; a++) for (int b = 0; b < 2; b++) {
                if (axis == 0) {
                    tess.addVertex(x, y + a, z + b);
                    tess.addVertex(x + 1, y + a, z + b);
                }
                if (axis == 1) {
                    tess.addVertex(x + a, y, z + b);
                    tess.addVertex(x + a, y + 1, z + b);
                }
                if (axis == 2) {
                    tess.addVertex(x + a, y + b, z);
                    tess.addVertex(x + a, y + b, z + 1);
                }
            }
        }
    }
}
