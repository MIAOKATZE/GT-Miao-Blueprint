// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderBlocks;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.MinecraftForgeClient;

import org.lwjgl.opengl.GL11;

import com.gtnewhorizon.gtnhlib.client.renderer.TessellatorManager;
import com.miaokatze.gtmb.hologram.HologramAnimationConfig;
import com.miaokatze.gtmb.hologram.HologramBlueprintOwnership;
import com.miaokatze.gtmb.hologram.HologramStockActionTrace;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteDisplayList;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteRenderScope;

import cpw.mods.fml.client.registry.ISimpleBlockRenderingHandler;
import cpw.mods.fml.client.registry.RenderingRegistry;
import cpw.mods.fml.relauncher.ReflectionHelper;

/**
 * Render-thread-owned resident native sections. Geometry is in section-local block coordinates, independent of
 * viewport matrices. Only unfinished slices compile; camera changes touch the transparent subset alone.
 */
final class HologramNativeMesh implements AutoCloseable {

    interface CellFilter {

        boolean visible(int ordinal, int x, int y, int z, HologramState.Cell descriptor);
    }

    interface SectionFilter {

        boolean visible(HologramRegionCache.Key section);
    }

    static final class Marker {

        final int ordinal, x, y, z;
        final HologramState.Cell cell;

        Marker(Entry entry) {
            ordinal = entry.ordinal;
            x = entry.x;
            y = entry.y;
            z = entry.z;
            cell = entry.cell;
        }
    }

    private static final int CELLS_PER_BATCH = 1024;
    private static final Field HANDLERS = ReflectionHelper.findField(RenderingRegistry.class, "blockRenderers");
    private static final Field WORLD_PASS = ReflectionHelper.findField(ForgeHooksClient.class, "worldRenderPass");
    private static final Field DRAWING = ReflectionHelper.findField(Tessellator.class, "isDrawing", "field_78415_z");
    private static final Field VERTICES = ReflectionHelper.findField(Tessellator.class, "vertexCount", "field_78406_i");
    private static final ClassValue<Boolean> DEFAULT_OPAQUE_PASS = new ClassValue<>() {

        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                if (type.getMethod("canRenderInPass", int.class)
                    .getDeclaringClass() != Block.class) return false;
                // The original Forge predicate delegates to the vanilla pass accessor, whose default is zero.
                // Keep every override on the live two-pass path, including launchers exposing SRG names.
                boolean vanillaAccessor = false;
                for (String name : new String[] { "getRenderBlockPass", "func_149701_w" }) {
                    try {
                        if (type.getMethod(name)
                            .getDeclaringClass() != Block.class) return false;
                        vanillaAccessor = true;
                    } catch (NoSuchMethodException ignored) {
                        // The other runtime namespace can supply this method.
                    }
                }
                return vanillaAccessor;
            } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
                return false;
            }
        }
    };
    private boolean strictMaterials;
    private java.util.function.BiConsumer<int[], Integer> captureCasing;

    void captureCasing(java.util.function.BiConsumer<int[], Integer> consumer) {
        captureCasing = consumer;
    }

    private int[] materialWitness;
    private final Thread owner = Thread.currentThread();
    private final boolean current;
    private final CellFilter filter;
    private final float nodeOpacity;
    private final boolean editorOverlays;
    private final Map<HologramRegionCache.Key, Section> sections = new LinkedHashMap<>();
    // Only an already drawn section gets a successor. At most one unpublished replacement per key.
    private final Map<HologramRegionCache.Key, Section> rebuilding = new LinkedHashMap<>();
    private final ArrayDeque<Section> pending = new ArrayDeque<>();
    private boolean splitByLayer;
    private final Entry[] entryScratch = new Entry[CELLS_PER_BATCH];
    private final List<Entry> batchEntries = new ArrayList<>(CELLS_PER_BATCH);
    private final Map<String, String> failures = new LinkedHashMap<>();
    private final List<Batch> alphaOrder = new ArrayList<>();
    private final Set<Section> dynamicSections = new java.util.LinkedHashSet<>();
    private List<Marker> markerCache;
    private List<Marker> problemCache;
    private HologramRenderGeometry geometry;
    private HologramBlockAccess access;
    private int compiledCells;
    private int compiledVisibleCells, compiledNativeCells, compiledGTCells, residentBatches;
    private long compilations;
    private long sectionOrder;
    private boolean alphaDirty = true, closed;
    private double cameraX = Double.NaN, cameraY, cameraZ;
    private int priorityX = Integer.MIN_VALUE, priorityY, priorityZ;
    private long traceStart, advanceNanos, recordNanos;
    private int recordedPasses, skippedAlphaPasses, recordedSlices;

    HologramNativeMesh(HologramRenderGeometry geometry, boolean current) {
        this(geometry, current, (ordinal, x, y, z, descriptor) -> true);
    }

    HologramNativeMesh(HologramRenderGeometry geometry, boolean current, CellFilter filter) {
        this(geometry, current, filter, true);
    }

    HologramNativeMesh(HologramRenderGeometry geometry, boolean current, CellFilter filter, boolean keepAllNeighbors) {
        this(geometry, current, filter, keepAllNeighbors, .96f, true);
    }

    HologramNativeMesh(HologramRenderGeometry geometry, boolean current, CellFilter filter, boolean keepAllNeighbors,
        float nodeOpacity, boolean editorOverlays) {
        this.geometry = geometry;
        this.current = current;
        this.filter = filter;
        this.nodeOpacity = nodeOpacity;
        this.editorOverlays = editorOverlays;
        access = new HologramBlockAccess(geometry, current, keepAllNeighbors ? null : filter);
        for (HologramRegionCache.Key key : geometry.sections()) {
            Section section = new Section(key, sectionOrder++);
            sections.put(key, section);
            pending.add(section);
        }
    }

    /** World previews can change layers without invalidating geometry or replaying native block factories. */
    HologramNativeMesh splitLayers() {
        requireOwner();
        if (compiledCells != 0) throw new IllegalStateException("Layer policy must precede native compilation");
        splitByLayer = true;
        access.exposeLayerFaces();
        return this;
    }

    void requireCaptureMaterials() {
        requireOwner();
        if (compiledCells != 0) throw new IllegalStateException("Capture policy must precede native compilation");
        strictMaterials = true;
    }

    /** The caller retains its existing time/cell budget. No work occurs when every section is resident. */
    int advance(long deadlineNanos, int maximumCells) {
        return advance(deadlineNanos, maximumCells, section -> true);
    }

    int advance(long deadlineNanos, int maximumCells, SectionFilter visible) {
        requireOwner();
        long began = pending.isEmpty() || !HologramStockActionTrace.detailed() ? 0 : System.nanoTime();
        if (began != 0 && traceStart == 0) traceStart = began;
        int consumed = 0;
        int skipped = 0;
        while (!pending.isEmpty() && consumed < maximumCells && System.nanoTime() < deadlineNanos) {
            Section section = pending.peek();
            if (!visible.visible(section.key)) {
                pending.addLast(pending.removeFirst());
                if (++skipped >= pending.size()) break;
                continue;
            }
            skipped = 0;
            int size = geometry.sectionSize(section.key);
            int count = Math.min(CELLS_PER_BATCH, Math.min(size - section.offset, maximumCells - consumed));
            if (count <= 0) {
                publish(pending.remove());
                continue;
            }
            try {
                geometry.visit(section.key, section.offset, count, this::acceptEntry);
                if (splitByLayer) compileLayers(section);
                else compile(section, batchEntries);
            } finally {
                for (Entry entry : batchEntries) entry.release();
                batchEntries.clear();
            }
            section.offset += count;
            compiledCells += count;
            consumed += count;
            if (section.offset >= size) publish(pending.remove());
        }
        if (began != 0) {
            long finished = System.nanoTime();
            advanceNanos += finished - began;
            if (pending.isEmpty()) HologramStockActionTrace.checkpoint(
                "render.mesh.recorded",
                Integer.toUnsignedLong(System.identityHashCode(this)),
                traceStart,
                "slices=" + recordedSlices
                    + " passes="
                    + recordedPasses
                    + " alphaSkipped="
                    + skippedAlphaPasses
                    + " residentLists="
                    + residentBatches
                    + " visibleCells="
                    + compiledVisibleCells
                    + " recordMs="
                    + recordNanos / 1_000_000.0
                    + " advanceMs="
                    + advanceNanos / 1_000_000.0
                    + " betweenAdvanceMs="
                    + (finished - traceStart - advanceNanos) / 1_000_000.0);
        }
        return consumed;
    }

    private void acceptEntry(int ordinal, int x, int y, int z, HologramState.Cell descriptor) {
        if (!filter.visible(ordinal, x, y, z, descriptor)) return;
        int index = batchEntries.size();
        Entry entry = entryScratch[index];
        if (entry == null) entryScratch[index] = entry = new Entry(ordinal, x, y, z, descriptor);
        else entry.set(ordinal, x, y, z, descriptor);
        batchEntries.add(entry);
    }

    void prioritize(double x, double y, double z) {
        int sx = (int) Math.floor(x / 16), sy = (int) Math.floor(y / 16), sz = (int) Math.floor(z / 16);
        if (sx == priorityX && sy == priorityY && sz == priorityZ) return;
        priorityX = sx;
        priorityY = sy;
        priorityZ = sz;
        if (pending.size() < 2) return;
        List<Section> order = new ArrayList<>(pending);
        order.sort(Comparator.comparingDouble(section -> {
            double dx = section.x + 8 - x, dy = section.y + 8 - y, dz = section.z + 8 - z;
            return dx * dx + dy * dy + dz * dz;
        }));
        pending.clear();
        pending.addAll(order);
    }

    private static int layerOf(Entry entry) {
        return entry.cell.anchor ? Integer.MIN_VALUE : entry.y;
    }

    private void compileLayers(Section section) {
        batchEntries.sort(Comparator.comparingInt(HologramNativeMesh::layerOf));
        for (int start = 0; start < batchEntries.size();) {
            int y = layerOf(batchEntries.get(start));
            int end = start + 1;
            while (end < batchEntries.size() && layerOf(batchEntries.get(end)) == y) end++;
            compile(section, batchEntries.subList(start, end));
            start = end;
        }
    }

    private void compile(Section section, List<Entry> entries) {
        List<LinkNodes> nodes = Collections.emptyList();
        int previousVisible = section.visible;
        boolean alpha = false;
        for (Entry entry : entries) {
            if (strictMaterials && (entry.cell.missingBlock || entry.cell.sourceMissing))
                fail(entry, new IllegalStateException("Blueprint material unavailable: " + entry.cell.wantId));
            if (editorOverlays
                && MiaoVisonLiteRenderer.problemOutline(geometry.state, entry.ordinal, entry.cell, current))
                section.problemMarkers.add(new Marker(entry));
            boolean useActual = actual(entry.cell);
            Block block = entry.cell.block(useActual);
            if (block == null || block == Blocks.air || (!current && entry.cell.status.equals("removed"))) continue;
            entry.block = block;
            entry.metadata = useActual ? entry.cell.meta : entry.cell.wantMeta;
            entry.opaqueOnly = DEFAULT_OPAQUE_PASS.get(block.getClass());
            alpha |= !entry.opaqueOnly;
            if (entry.cell.hasDisplayTag(useActual, "gt.covers", 9)) {
                List<HologramLinkNodePreview.Node> visual = HologramLinkNodePreview.prepare(entry.cell, useActual);
                if (!visual.isEmpty()) {
                    if (nodes.isEmpty()) nodes = new ArrayList<>();
                    nodes.add(new LinkNodes(entry, visual));
                }
            }
            section.visible++;
            compiledVisibleCells++;
            net.minecraft.item.ItemStack stack = useActual ? entry.cell.actualStack : entry.cell.targetStack;
            if (stack != null && stack.getItem() instanceof gregtech.common.blocks.ItemMachines) {
                section.gtCells++;
                compiledGTCells++;
            }
            // These small semantic overlays retain descriptor identity, with independent primitive coordinates.
            if (editorOverlays && (entry.cell.anchor || entry.cell.role.equals("controller")
                || entry.cell.role.contains("interface")
                || hatch(entry.cell.actualStack)
                || hatch(entry.cell.targetStack))) section.markers.add(new Marker(entry));
            if (HologramBlueprintOwnership.hasEffectiveTileEntity(block, entry.metadata)
                || block.getRenderType() >= 42) {
                section.nativeCells++;
                compiledNativeCells++;
            }
        }
        if (section.visible != previousVisible) {
            recordPasses(section, entries, nodes, alpha || !nodes.isEmpty());
        }
        compilations++;
        markerCache = null;
        problemCache = null;
    }

    private void recordPasses(Section section, List<Entry> entries, List<LinkNodes> nodes, boolean alpha) {
        long began = traceStart == 0 ? 0 : System.nanoTime();
        try {
            Tessellator tess = Tessellator.instance;
            var caller = captureCaller(tess, entries);
            if (caller == null) return;
            record(section, entries, 0, Collections.emptyList(), tess, caller);
            if (alpha) {
                // The caller snapshot was restored after the opaque list. A backend that uses a different
                // Tessellator for the next list still needs a snapshot of that instance.
                if (tess != Tessellator.instance) {
                    tess = Tessellator.instance;
                    caller = captureCaller(tess, entries);
                    if (caller == null) return;
                }
                record(section, entries, 1, nodes, tess, caller);
            }
        } finally {
            if (began != 0) {
                recordNanos += System.nanoTime() - began;
                recordedSlices++;
                if (!alpha) skippedAlphaPasses++;
            }
        }
    }

    private MiaoVisonLiteRenderScope.ClientTessState captureCaller(Tessellator tess, List<Entry> entries) {
        try {
            return new MiaoVisonLiteRenderScope.ClientTessState(tess);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            for (Entry entry : entries) fail(entry, failure);
            return null;
        }
    }

    /** Replay only a discarded pass, after closing its list and restoring all caller state. */
    private void record(Section section, List<Entry> entries, int pass, List<LinkNodes> nodes, Tessellator tess,
        MiaoVisonLiteRenderScope.ClientTessState caller) {
        Throwable failure = tryRecord(section, entries, pass, nodes, tess, caller);
        if (failure == null) return;
        if (entries.size() == 1) {
            fail(entries.get(0), failure);
            return;
        }
        int mid = entries.size() / 2;
        List<Entry> left = entries.subList(0, mid);
        int split = 0;
        // Node decorations were appended in entry order. Each belongs to exactly one retry.
        while (split < nodes.size() && left.contains(nodes.get(split).entry)) split++;
        replay(section, left, pass, nodes.subList(0, split));
        replay(section, entries.subList(mid, entries.size()), pass, nodes.subList(split, nodes.size()));
    }

    private void replay(Section section, List<Entry> entries, int pass, List<LinkNodes> nodes) {
        Tessellator tess = Tessellator.instance;
        var caller = captureCaller(tess, entries);
        if (caller != null) record(section, entries, pass, nodes, tess, caller);
    }

    /** The original handler emits to the shared native batch, just as it does while compiling terrain. */
    private Throwable tryRecord(Section section, List<Entry> entries, int pass, List<LinkNodes> nodes, Tessellator tess,
        MiaoVisonLiteRenderScope.ClientTessState caller) {
        MiaoVisonLiteDisplayList list = null;
        int oldPass = MinecraftForgeClient.getRenderPass(), oldWorldPass = ForgeHooksClient.getWorldRenderPass();
        boolean retained = false, recordingCells = false;
        MiaoVisonLiteRenderScope scope = MiaoVisonLiteRenderScope.enter();
        try {
            if (traceStart != 0) recordedPasses++;
            WORLD_PASS.setInt(null, pass);
            ForgeHooksClient.setRenderPass(pass);
            prepareTexture();
            RenderBlocks renderer = null;
            recordingCells = true;
            for (Entry entry : entries) {
                Block block = entry.block;
                if (block == null || pass == 1 && entry.opaqueOnly) continue;
                if (!entry.adapterResolved) {
                    entry.adapter = HologramEnderStoragePreviewAdapter.isEnderStorageBlock(block)
                        ? HologramEnderStoragePreviewAdapter.INSTANCE
                        : HologramNativeRenderRegistry.adapter(block);
                    entry.adapterResolved = true;
                }
                var adapter = entry.adapter;
                int meta = entry.metadata;
                if (adapter != null && adapter.invisible(block, meta)) continue;
                // Some handlers set shared renderer state in this predicate. Call it in the actual pass,
                // immediately before consumption, instead of sorting entries into a second set of lists.
                if (!block.canRenderInPass(pass)) continue;
                if (list == null) {
                    recordingCells = false;
                    list = beginList(section);
                    recordingCells = true;
                    // Angelica's list recorder can supply a different Tessellator from the caller.
                    tess = Tessellator.instance;
                    renderer = renderer(access);
                }
                if (adapter != null && adapter.doubleSided(block)) {
                    finishQuads(tess);
                    GL11.glPushAttrib(GL11.GL_ENABLE_BIT);
                    try {
                        GL11.glDisable(GL11.GL_CULL_FACE);
                        beginQuads(tess);
                        render(section, entry, block, meta, adapter, renderer);
                        finishQuads(tess);
                    } finally {
                        GL11.glPopAttrib();
                    }
                } else {
                    if (!DRAWING.getBoolean(tess)) beginQuads(tess);
                    render(section, entry, block, meta, adapter, renderer);
                }
            }
            if (list != null) finishQuads(tess);
            if (!nodes.isEmpty()) {
                if (list == null) {
                    recordingCells = false;
                    list = beginList(section);
                    recordingCells = true;
                    tess = Tessellator.instance;
                }
                for (LinkNodes relief : nodes) {
                    GL11.glPushMatrix();
                    try {
                        tess.setTranslation(0, 0, 0);
                        GL11.glTranslated(relief.entry.x, relief.entry.y, relief.entry.z);
                        HologramLinkNodePreview.draw(relief.nodes, nodeOpacity);
                    } finally {
                        GL11.glPopMatrix();
                    }
                }
            }
            recordingCells = false;
            if (list != null) {
                GL11.glPopMatrix();
                list.finish();
                var batch = new Batch(section, pass, list, splitByLayer ? layerOf(entries.get(0)) : Integer.MIN_VALUE);
                section.batches.add(batch);
                if (pass == 1 && !section.staged) {
                    alphaOrder.add(batch);
                    alphaDirty = true;
                }
                residentBatches++;
                retained = true;
            }
            return null;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            TessellatorManager.discardTessellator(tess);
            if (recordingCells) return failure;
            // Allocation, context and list finalization failures are independent of the block renderer.
            for (Entry entry : entries) fail(entry, failure);
            return null;
        } finally {
            try {
                if (!retained && list != null) list.close();
            } finally {
                try {
                    restore(caller, oldPass, oldWorldPass);
                } finally {
                    scope.close();
                }
            }
        }
    }

    private static MiaoVisonLiteDisplayList beginList(Section section) {
        MiaoVisonLiteDisplayList list = MiaoVisonLiteDisplayList.allocate();
        if (list == null) throw new IllegalStateException("Native section display-list allocation failed");
        try {
            list.begin();
            GL11.glPushMatrix();
            GL11.glTranslated(-section.x, -section.y, -section.z);
            return list;
        } catch (RuntimeException | LinkageError failure) {
            list.close();
            throw failure;
        }
    }

    private static void beginQuads(Tessellator tess) {
        tess.startDrawingQuads();
        tess.setTranslation(0, 0, 0);
        tess.setBrightness(0xf000f0);
        tess.setColorOpaque_F(1, 1, 1);
    }

    private void finishQuads(Tessellator tess) throws IllegalAccessException {
        if (!DRAWING.getBoolean(tess)) return;
        if (strictMaterials || captureCasing != null && MinecraftForgeClient.getRenderPass() == 0) {
            int count = VERTICES.getInt(tess);
            if (count > 0) {
                try {
                    materialWitness = HologramVertexData.read(tess, count, materialWitness);
                    if (captureCasing != null && MinecraftForgeClient.getRenderPass() == 0)
                        captureCasing.accept(materialWitness, count);
                    if (strictMaterials) validateMaterials(count);
                } catch (IllegalAccessException | RuntimeException unsupportedFormat) {
                    if (strictMaterials) throw unsupportedFormat;
                    // Renderers may extend the tessellator format. Their original draw is still valid.
                    captureCasing = null;
                    com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG
                        .debug("Assembly casing UV unavailable", unsupportedFormat);
                }
            }
        }
        tess.draw();
    }

    private void validateMaterials(int count) {
        var absent = Minecraft.getMinecraft()
            .getTextureMapBlocks()
            .getAtlasSprite("missingno");
        for (int first = 0; first + 3 < count; first += 4) {
            double u = 0, v = 0;
            for (int at = first * 8; at < (first + 4) * 8; at += 8) {
                u += Float.intBitsToFloat(materialWitness[at + 3]) * .25;
                v += Float.intBitsToFloat(materialWitness[at + 4]) * .25;
            }
            if (u > absent.getMinU() + 1e-6 && u < absent.getMaxU() - 1e-6
                && v > absent.getMinV() + 1e-6
                && v < absent.getMaxV() - 1e-6)
                throw new IllegalStateException("Native blueprint batch uses missing atlas material");
        }
    }

    private void render(Section section, Entry entry, Block block, int meta,
        HologramNativeRenderRegistry.Adapter adapter, RenderBlocks renderer) throws ReflectiveOperationException {
        float minX = (float) block.getBlockBoundsMinX(), minY = (float) block.getBlockBoundsMinY(),
            minZ = (float) block.getBlockBoundsMinZ(), maxX = (float) block.getBlockBoundsMaxX(),
            maxY = (float) block.getBlockBoundsMaxY(), maxZ = (float) block.getBlockBoundsMaxZ();
        HologramNativeRenderRegistry.RenderScope scope = null;
        HologramAeNativeRender.CableContext cable = null;
        boolean boundEnderSpec = false;
        HologramEnderStoragePreviewAdapter.PreviewSpec previousEnderSpec = null;
        access.bindBlock(entry.x, entry.y, entry.z, block, meta);
        try {
            IBlockAccess view = access;
            boolean needsTile = adapter == null ? HologramBlueprintOwnership.hasEffectiveTileEntity(block, meta)
                : adapter.requiresTile(block, meta);
            TileEntity tile = needsTile ? access.getTileEntity(entry.x, entry.y, entry.z) : null;
            if (needsTile && tile == null) throw new IllegalStateException(
                "Native tile unavailable: " + access.failure(entry.x, entry.y, entry.z));
            boolean dynamic = tile != null && TileEntityRendererDispatcher.instance.getSpecialRenderer(tile) != null;
            if (dynamic) {
                section.dynamic.put(key(entry.x, entry.y, entry.z), tile);
                if (!section.staged) dynamicSections.add(section);
            }
            ISimpleBlockRenderingHandler registered = null;
            if (adapter != null) {
                if (adapter == HologramEnderStoragePreviewAdapter.INSTANCE) {
                    previousEnderSpec = HologramEnderStoragePreviewAdapter
                        .bind(HologramEnderStoragePreviewAdapter.fromCell(entry.cell, actual(entry.cell)));
                    boundEnderSpec = true;
                }
                registered = adapter.renderer(block, handler(block));
                scope = adapter.renderScope(block, tile, registered);
                if (scope != null) {
                    view = scope.access();
                    renderer = renderer(view);
                }
            }
            if (tile != null) cable = HologramAeNativeRender.cableContext(block, tile);
            if (registered != null) {
                block.setBlockBoundsBasedOnState(view, entry.x, entry.y, entry.z);
                renderer.setRenderBoundsFromBlock(block);
            }
            boolean rendered = registered == null ? renderer.renderBlockByRenderType(block, entry.x, entry.y, entry.z)
                : registered.renderWorldBlock(view, entry.x, entry.y, entry.z, block, block.getRenderType(), renderer);
            if (!rendered && block.getRenderType() < 0
                && !dynamic
                && (adapter == null || !adapter.allowsEmptyGeometry(block, meta, view, entry.x, entry.y, entry.z)))
                throw new IllegalStateException("Native renderer has no static geometry");
        } finally {
            try {
                if (boundEnderSpec) HologramEnderStoragePreviewAdapter.restore(previousEnderSpec);
            } finally {
                try {
                    if (cable != null) cable.close();
                } finally {
                    try {
                        if (scope != null) scope.close();
                    } finally {
                        try {
                            MiaoVisonLiteRenderScope.releaseNativeContext(block);
                            block.setBlockBounds(minX, minY, minZ, maxX, maxY, maxZ);
                        } finally {
                            access.releaseBlock();
                        }
                    }
                }
            }
        }
    }

    private static RenderBlocks renderer(IBlockAccess access) {
        RenderBlocks renderer = new RenderBlocks(access);
        renderer.enableAO = false;
        renderer.renderAllFaces = false;
        return renderer;
    }

    @SuppressWarnings("unchecked")
    private static ISimpleBlockRenderingHandler handler(Block block) throws ReflectiveOperationException {
        return ((Map<Integer, ISimpleBlockRenderingHandler>) HANDLERS.get(RenderingRegistry.instance()))
            .get(block.getRenderType());
    }

    private boolean actual(HologramState.Cell cell) {
        return HologramNativeDifference.renderActual(cell, current);
    }

    private static boolean hatch(net.minecraft.item.ItemStack stack) {
        if (stack == null || !(stack.getItem() instanceof gregtech.common.blocks.ItemMachines)) return false;
        int id = stack.getItemDamage();
        return id >= 0 && id < gregtech.api.GregTechAPI.METATILEENTITIES.length
            && gregtech.api.GregTechAPI.METATILEENTITIES[id] instanceof gregtech.api.metatileentity.implementations.MTEHatch;
    }

    /**
     * Retain only already compiled lists. Never build, sample tiles, sort alpha or walk a large preview on
     * click.
     */
    Flight retainFlight() {
        requireOwner();
        // Never drop a handful of sections from a larger blueprint. Unfinished or oversized views
        // use the server's complete net change set once it is ready.
        if (current || residentBatches == 0 || !complete() || !HologramAnimationConfig.direct(compiledVisibleCells))
            return null;
        Flight flight = new Flight();
        for (Section section : sections.values()) {
            for (Batch batch : section.batches) {
                batch.owners++;
                flight.batches.add(batch);
            }
        }
        return flight.batches.isEmpty() ? null : flight;
    }

    static final class Flight implements AutoCloseable {

        private final List<Batch> batches = new ArrayList<>(8);

        HologramRegionCache.Key firstSection() {
            return batches.get(0).section.key;
        }

        int draw() {
            prepareTexture();
            for (int pass = 0; pass <= 1; pass++) for (Batch batch : batches) if (batch.pass == pass) batch.draw();
            return batches.size();
        }

        @Override
        public void close() {
            for (Batch batch : batches) batch.close();
            batches.clear();
        }
    }

    /** Camera coordinates are in the caller's untransformed block space. Opaque batches never change here. */
    int draw(int pass, double x, double y, double z) {
        return draw(pass, x, y, z, section -> true);
    }

    int draw(int pass, double x, double y, double z, SectionFilter visible) {
        return draw(pass, x, y, z, visible, layer -> true);
    }

    int draw(int pass, double x, double y, double z, SectionFilter visible, java.util.function.IntPredicate layers) {
        requireOwner();
        if (pass == 1 && alphaOrder.isEmpty()) return 0;
        boolean cameraChanged = x != cameraX || y != cameraY || z != cameraZ;
        if (pass == 1 && (alphaDirty || cameraChanged)) {
            alphaOrder.sort(
                Comparator.comparingDouble((Batch batch) -> batch.distance(x, y, z))
                    .reversed()
                    .thenComparingLong(batch -> batch.section.order));
            cameraX = x;
            cameraY = y;
            cameraZ = z;
            alphaDirty = false;
        }
        int drawn = 0;
        try (MiaoVisonLiteRenderScope ignored = MiaoVisonLiteRenderScope.enter()) {
            prepareTexture();
            if (pass == 1) for (Batch batch : alphaOrder) {
                if (layers.test(batch.layer) && visible.visible(batch.section.key)) {
                    batch.draw();
                    drawn++;
                }
            }
            else for (Section section : sections.values()) for (Batch batch : section.batches)
                if (batch.pass == pass && layers.test(batch.layer) && visible.visible(section.key)) {
                    batch.draw();
                    drawn++;
                }
        }
        return drawn;
    }

    /** Optional native TESRs run only on the detached visual tiles admitted by the existing native factories. */
    void drawDynamic(int pass, float partialTicks) {
        drawDynamic(pass, partialTicks, section -> true);
    }

    void drawDynamic(int pass, float partialTicks, SectionFilter visible) {
        drawDynamic(pass, partialTicks, visible, tile -> true);
    }

    void drawDynamic(int pass, float partialTicks, SectionFilter visible,
        java.util.function.Predicate<TileEntity> renderTile) {
        requireOwner();
        TileEntityRendererDispatcher dispatcher = TileEntityRendererDispatcher.instance;
        for (Section section : dynamicSections) for (TileEntity tile : section.dynamic.values()) {
            if (!visible.visible(section.key) || !renderTile.test(tile)) continue;
            if (failures.containsKey(key(tile.xCoord, tile.yCoord, tile.zCoord))) continue;
            net.minecraft.world.World oldWorld = dispatcher.field_147550_f;
            net.minecraft.entity.EntityLivingBase oldCamera = dispatcher.field_147551_g;
            int oldPass = MinecraftForgeClient.getRenderPass(), oldWorldPass = ForgeHooksClient.getWorldRenderPass();
            MiaoVisonLiteRenderScope.ClientTessState tess = null;
            MiaoVisonLiteRenderScope scope = MiaoVisonLiteRenderScope.enter();
            try {
                ForgeHooksClient.setRenderPass(pass);
                WORLD_PASS.setInt(null, pass);
                if (!tile.shouldRenderInPass(pass)) continue;
                TileEntitySpecialRenderer renderer = dispatcher.getSpecialRenderer(tile);
                if (renderer == null) continue;
                tess = new MiaoVisonLiteRenderScope.ClientTessState(Tessellator.instance);
                dispatcher.field_147550_f = tile.getWorldObj();
                dispatcher.field_147551_g = null;
                prepareTexture();
                int light = access.getLightBrightnessForSkyBlocks(tile.xCoord, tile.yCoord, tile.zCoord, 0);
                OpenGlHelper.setLightmapTextureCoords(OpenGlHelper.lightmapTexUnit, light & 0xffff, light >>> 16);
                renderer.renderTileEntityAt(tile, tile.xCoord, tile.yCoord, tile.zCoord, partialTicks);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                failures.put(
                    key(tile.xCoord, tile.yCoord, tile.zCoord),
                    "TESR " + failure.getClass()
                        .getSimpleName() + ": " + failure.getMessage());
            } finally {
                dispatcher.field_147550_f = oldWorld;
                dispatcher.field_147551_g = oldCamera;
                try {
                    restore(tess, oldPass, oldWorldPass);
                } finally {
                    try {
                        MiaoVisonLiteRenderScope
                            .releaseNativeContext(access.getBlock(tile.xCoord, tile.yCoord, tile.zCoord));
                    } finally {
                        scope.close();
                    }
                }
            }
        }
    }

    private void retire(Section old) {
        pending.remove(old);
        dynamicSections.remove(old);
        compiledCells -= old.offset;
        compiledVisibleCells -= old.visible;
        compiledNativeCells -= old.nativeCells;
        compiledGTCells -= old.gtCells;
        residentBatches -= old.batches.size();
        old.close();
    }

    private void publish(Section section) {
        if (!section.staged) return;
        rebuilding.remove(section.key);
        section.staged = false;
        var old = sections.put(section.key, section);
        alphaOrder.removeIf(batch -> batch.section == old);
        retire(old);
        for (var batch : section.batches) if (batch.pass == 1) alphaOrder.add(batch);
        if (!section.dynamic.isEmpty()) dynamicSections.add(section);
        alphaDirty = true;
        markerCache = problemCache = null;
    }

    void invalidate(Set<HologramRegionCache.Key> dirty, HologramRenderGeometry replacement) {
        requireOwner();
        geometry = replacement;
        access.replaceGeometry(replacement, dirty);
        if (dirty.isEmpty()) return;
        traceStart = advanceNanos = recordNanos = 0;
        recordedSlices = recordedPasses = skippedAlphaPasses = 0;
        for (HologramRegionCache.Key key : dirty) {
            Section superseded = rebuilding.remove(key);
            if (superseded != null) retire(superseded);
            Section old = sections.get(key);
            boolean exists = replacement.sections()
                .contains(key);
            if (old != null && (!exists || old.batches.isEmpty() && old.dynamic.isEmpty())) {
                sections.remove(key);
                alphaOrder.removeIf(batch -> batch.section == old);
                retire(old);
            }
            if (exists) {
                Section next = new Section(key, sectionOrder++);
                if (sections.containsKey(key)) {
                    pending.remove(old);
                    next.staged = true;
                    rebuilding.put(key, next);
                } else sections.put(key, next);
                pending.add(next);
            }
        }
        failures.keySet()
            .removeIf(position -> {
                String[] xyz = position.split(":");
                return dirty.contains(
                    new HologramRegionCache.Key(
                        Integer.parseInt(xyz[0]) >> 4,
                        Integer.parseInt(xyz[1]) >> 4,
                        Integer.parseInt(xyz[2]) >> 4));
            });
        alphaDirty = true;
        markerCache = null;
        problemCache = null;
    }

    boolean complete() {
        return pending.isEmpty();
    }

    HologramBlockAccess access() {
        return access;
    }

    CellFilter visibility() {
        return filter;
    }

    boolean ready() {
        return residentBatches > 0 || complete() && failures.isEmpty();
    }

    int compiledCells() {
        return compiledCells;
    }

    int compiledVisibleCells() {
        return compiledVisibleCells;
    }

    int compiledNativeCells() {
        return compiledNativeCells;
    }

    int compiledGTCells() {
        return compiledGTCells;
    }

    List<Marker> markers() {
        if (markerCache != null) return markerCache;
        List<Marker> result = new ArrayList<>();
        for (Section section : sections.values()) result.addAll(section.markers);
        markerCache = Collections.unmodifiableList(result);
        return markerCache;
    }

    List<Marker> problems() {
        if (problemCache != null) return problemCache;
        List<Marker> result = new ArrayList<>();
        for (Section section : sections.values()) result.addAll(section.problemMarkers);
        problemCache = Collections.unmodifiableList(result);
        return problemCache;
    }

    long compilations() {
        return compilations;
    }

    String failure(int x, int y, int z) {
        return failures.getOrDefault(key(x, y, z), "");
    }

    Map<String, String> failures() {
        return Collections.unmodifiableMap(failures);
    }

    private void fail(Entry entry, Throwable failure) {
        failures.put(
            key(entry.x, entry.y, entry.z),
            failure.getClass()
                .getSimpleName() + ": "
                + failure.getMessage());
    }

    private static String key(int x, int y, int z) {
        return x + ":" + y + ":" + z;
    }

    private static void restore(MiaoVisonLiteRenderScope.ClientTessState caller, int pass, int worldPass) {
        try {
            if (caller != null) caller.restore();
        } catch (IllegalAccessException failure) {
            throw new IllegalStateException("Cannot restore native Tessellator state", failure);
        } finally {
            ForgeHooksClient.setRenderPass(pass);
            try {
                WORLD_PASS.setInt(null, worldPass);
            } catch (IllegalAccessException failure) {
                throw new IllegalStateException("Cannot restore native Forge pass", failure);
            }
        }
    }

    private static void prepareTexture() {
        OpenGlHelper.setActiveTexture(OpenGlHelper.defaultTexUnit);
        OpenGlHelper.setClientActiveTexture(OpenGlHelper.defaultTexUnit);
        GL11.glEnable(GL11.GL_TEXTURE_2D);
        GL11.glMatrixMode(GL11.GL_TEXTURE);
        GL11.glLoadIdentity();
        GL11.glMatrixMode(GL11.GL_MODELVIEW);
        Minecraft.getMinecraft()
            .getTextureManager()
            .bindTexture(TextureMap.locationBlocksTexture);
        GL11.glColor4f(1, 1, 1, 1);
    }

    private void requireOwner() {
        if (owner != Thread.currentThread() || closed) throw new IllegalStateException("Native mesh owner unavailable");
    }

    @Override
    public void close() {
        if (closed) return;
        requireOwner();
        for (Section section : sections.values()) section.close();
        sections.clear();
        for (Section staged : rebuilding.values()) staged.close();
        rebuilding.clear();
        pending.clear();
        alphaOrder.clear();
        dynamicSections.clear();
        failures.clear();
        access.close();
        closed = true;
    }

    private static final class Entry {

        int ordinal, x, y, z;
        HologramState.Cell cell;
        Block block;
        int metadata;
        HologramNativeRenderRegistry.Adapter adapter;
        boolean opaqueOnly, adapterResolved;

        Entry(int ordinal, int x, int y, int z, HologramState.Cell cell) {
            set(ordinal, x, y, z, cell);
        }

        void set(int ordinal, int x, int y, int z, HologramState.Cell cell) {
            this.ordinal = ordinal;
            this.x = x;
            this.y = y;
            this.z = z;
            this.cell = cell;
        }

        void release() {
            cell = null;
            block = null;
            adapter = null;
            adapterResolved = false;
        }
    }

    private static final class Section implements AutoCloseable {

        final HologramRegionCache.Key key;
        final long order;
        final int x, y, z;
        final List<Batch> batches = new ArrayList<>();
        final List<Marker> markers = new ArrayList<>();
        final List<Marker> problemMarkers = new ArrayList<>();
        final Map<String, TileEntity> dynamic = new LinkedHashMap<>();
        int offset, visible, nativeCells, gtCells;
        boolean staged;

        Section(HologramRegionCache.Key key, long order) {
            this.key = key;
            this.order = order;
            x = key.x << 4;
            y = key.y << 4;
            z = key.z << 4;
        }

        @Override
        public void close() {
            for (Batch batch : batches) batch.close();
            batches.clear();
            markers.clear();
            problemMarkers.clear();
            dynamic.clear();
        }
    }

    private static final class LinkNodes {

        final Entry entry;
        final List<HologramLinkNodePreview.Node> nodes;

        LinkNodes(Entry entry, List<HologramLinkNodePreview.Node> nodes) {
            this.entry = entry;
            this.nodes = nodes;
        }
    }

    private static final class Batch implements AutoCloseable {

        final Section section;
        final int pass;
        final MiaoVisonLiteDisplayList commands;
        int owners = 1;

        final int layer;

        Batch(Section section, int pass, MiaoVisonLiteDisplayList commands, int layer) {
            this.layer = layer;
            this.section = section;
            this.pass = pass;
            this.commands = commands;
        }

        double distance(double x, double y, double z) {
            double dx = section.x + 8 - x, dy = section.y + 8 - y, dz = section.z + 8 - z;
            return dx * dx + dy * dy + dz * dz;
        }

        void draw() {
            GL11.glPushMatrix();
            try {
                GL11.glTranslated(section.x, section.y, section.z);
                commands.draw();
            } finally {
                GL11.glPopMatrix();
            }
        }

        @Override
        public void close() {
            if (--owners == 0) commands.close();
        }
    }
}
