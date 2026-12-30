// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import java.util.AbstractList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.RandomAccess;

import net.minecraft.block.Block;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.miaokatze.gtmb.hologram.HologramControllerTarget;
import com.miaokatze.gtmb.hologram.HologramLocalControllerCapture;
import com.miaokatze.gtmb.hologram.HologramSnapshotPalette;

import it.unimi.dsi.fastutil.ints.Int2IntMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

/** One index over existing compact arrays. Positional editor objects are created only on demand. */
final class HologramCompactViewport {

    final Map<HologramRegionCache.Key, HologramNativeViewport.Ranges> sections = new LinkedHashMap<>();
    final List<HologramState.Cell> ordinaryExamples = new java.util.ArrayList<>();
    final Map<String, List<Integer>> memberships = new LinkedHashMap<>();
    final Map<String, int[]> structureBounds = new LinkedHashMap<>();
    final java.util.Set<String> missingStructures = new java.util.HashSet<>();
    final int[] bounds = { Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MIN_VALUE,
        Integer.MIN_VALUE, Integer.MIN_VALUE };
    private final Long2ObjectOpenHashMap<Int2IntOpenHashMap> positions = new Long2ObjectOpenHashMap<>();
    private final Map<HologramRegionCache.Key, Int2IntOpenHashMap> extendedPositions = new LinkedHashMap<>();
    private final List<HologramControllerTarget.Cell> controller;
    private final ControllerRows controllerRows;
    private HologramRegionCache.Key indexedSection;
    private Int2IntOpenHashMap indexedPositions;
    private HologramNativeViewport.Ranges indexedRanks;
    private final HologramSnapshotPalette.CompactSource wire;
    private final HologramBlueprintPreview.CompactCells blueprint;
    private final HologramState.DescriptorTemplate[] templates;
    private final HologramState.Cell[] examples;
    private final Int2IntOpenHashMap blueprintCounts;
    private final Map<Integer, Int2IntOpenHashMap> blueprintLayers;
    private final int anchorX, anchorY, anchorZ;
    private final boolean capacity;
    private int descriptorCursor, cursor, resolvedDescriptors;
    private final HologramNativeViewport.Ranges annotationRanks = new HologramNativeViewport.Ranges();
    private int materialized;

    int materializedCells() {
        synchronized (cache) {
            return materialized;
        }
    }

    int descriptorCount() {
        return controllerRows == null ? resolvedDescriptors : controllerRows.examples.size();
    }

    int unresolvedDescriptors() {
        return templates.length - descriptorCursor;
    }

    List<HologramState.Cell> annotationCells(HologramState state) {
        java.util.Set<Integer> ranks = new java.util.TreeSet<>(annotationRanks);
        for (int i : state.changedIndices) {
            var c = state.cells.get(i);
            if (!c.prompt.isEmpty() || c.quantumNetworkHint()) ranks.add(i);
            else ranks.remove(i);
        }
        List<HologramState.Cell> result = new java.util.ArrayList<>(ranks.size());
        for (int i : ranks) if (i < state.cells.size()) result.add(state.cells.get(i));
        return result;
    }

    private final Map<Integer, HologramState.Cell> cache = new LinkedHashMap<>(128, .75f, true) {

        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, HologramState.Cell> e) {
            return size() > 512;
        }
    };

    HologramCompactViewport(NBTTagCompound source, HologramBlueprintPreview.CompactCells blueprint) {
        this(source, blueprint, null);
    }

    static HologramCompactViewport collect(HologramLocalControllerCapture capture) {
        List<HologramControllerTarget.Cell> rows = new ControllerRows();
        var viewport = new HologramCompactViewport(capture.opening(), null, rows);
        capture.collectTargetRows(rows, viewport::indexRow);
        return viewport;
    }

    HologramCompactViewport(NBTTagCompound source, HologramBlueprintPreview.CompactCells blueprint,
        List<HologramControllerTarget.Cell> controller) {
        this.controller = controller;
        controllerRows = controller == null ? null
            : controller instanceof ControllerRows rows ? rows : new ControllerRows();
        this.blueprint = blueprint;
        blueprintCounts = blueprint == null ? null : new Int2IntOpenHashMap();
        blueprintLayers = blueprint == null ? null : new java.util.HashMap<>();
        wire = blueprint == null && controller == null ? HologramSnapshotPalette.compactSource(source) : null;
        anchorX = wire == null && controller == null ? 0 : source.getInteger("x");
        anchorY = wire == null && controller == null ? 0 : source.getInteger("y");
        anchorZ = wire == null && controller == null ? 0 : source.getInteger("z");
        capacity = blueprint != null && HologramBlueprintPreview.showMeOutputCapacity(source);
        if (size() == 0) {
            bounds[0] = bounds[3] = anchorX;
            bounds[1] = bounds[4] = anchorY;
            bounds[2] = bounds[5] = anchorZ;
        }
        templates = new HologramState.DescriptorTemplate[controller != null ? 0
            : wire == null ? blueprint.materialCount() : wire.descriptorCount()];
        examples = new HologramState.Cell[templates.length];
    }

    int size() {
        return controller != null ? controller.size() : wire == null ? blueprint.size() : wire.size();
    }

    int x(int i) {
        return controllerRows != null ? controllerRows.coordinate(i, 0)
            : wire == null ? blueprint.coordinate(i, 0) : wire.x(i);
    }

    int y(int i) {
        return controllerRows != null ? controllerRows.coordinate(i, 1)
            : wire == null ? blueprint.coordinate(i, 1) : wire.y(i);
    }

    int z(int i) {
        return controllerRows != null ? controllerRows.coordinate(i, 2)
            : wire == null ? blueprint.coordinate(i, 2) : wire.z(i);
    }

    private int descriptor(int i) {
        return controllerRows != null ? controllerRows.references.getInt(i)
            : wire == null ? blueprint.coordinate(i, 3) : wire.descriptorIndex(i);
    }

    boolean step(int work, long nanos) {
        long begin = System.nanoTime();
        int done = 0;
        while (done < work && (done == 0 || System.nanoTime() - begin < nanos)) {
            done++;
            if (descriptorCursor < templates.length) {
                int i = descriptorCursor++;
                if (wire == null && !blueprint.definedMaterial(i)) continue;
                NBTTagCompound row = wire == null ? blueprint.copyMaterial(i) : wire.descriptorAt(i);
                boolean plain = blueprint != null && !row.hasKey("previewTile", 10)
                    && !row.hasKey("previewItemTag", 10);
                if (blueprint != null) try {
                    HologramBlueprintPreview.completeCell(row, capacity);
                } catch (java.io.IOException e) {
                    throw new IllegalArgumentException(e.getMessage(), e);
                }
                templates[i] = new HologramState.DescriptorTemplate(
                    row,
                    true,
                    plain,
                    blueprint != null && !blueprint.editorRows());
                resolvedDescriptors++;
                examples[i] = new HologramState.Cell(-1, templates[i], null, true, 0, 0, 0, 0, 0, 0);
                if (templates[i].plainRenderExample()) ordinaryExamples.add(examples[i]);
            } else if (cursor < size()) indexRow();
            else return true;
        }
        return cursor == size() && descriptorCursor == templates.length;
    }

    private void indexRow() {
        int i = cursor++;
        if (controller != null && controller != controllerRows) controllerRows.add(controller.get(i));
        int x = x(i), y = y(i), z = z(i);
        int rx = x >> 4, ry = y >> 4, rz = z >> 4;
        if (indexedSection == null || indexedSection.x != rx || indexedSection.y != ry || indexedSection.z != rz) {
            indexedSection = new HologramRegionCache.Key(rx, ry, rz);
            indexedPositions = HologramRegionCache.canPack(rx, ry, rz)
                ? positions.computeIfAbsent(CoordinatePacker.pack(rx, ry, rz), unused -> new Int2IntOpenHashMap(4))
                : extendedPositions.computeIfAbsent(indexedSection, unused -> new Int2IntOpenHashMap(4));
            indexedRanks = sections.computeIfAbsent(indexedSection, unused -> new HologramNativeViewport.Ranges());
        }
        int offset = ((x & 15) << 8) | ((y & 15) << 4) | (z & 15);
        if (indexedPositions.put(offset, i + 1) != 0)
            throw new IllegalArgumentException("Duplicate compact coordinates");
        indexedRanks.add(i, 1);
        bounds[0] = Math.min(bounds[0], x);
        bounds[3] = Math.max(bounds[3], x);
        bounds[1] = Math.min(bounds[1], y);
        bounds[4] = Math.max(bounds[4], y);
        bounds[2] = Math.min(bounds[2], z);
        bounds[5] = Math.max(bounds[5], z);
        var example = descriptorAt(i);
        if (example == null) throw new IllegalArgumentException("Missing compact descriptor");
        if (blueprintCounts != null) {
            int material = descriptor(i);
            blueprintCounts.addTo(material, 1);
            blueprintLayers.computeIfAbsent(y - anchorY, unused -> new Int2IntOpenHashMap())
                .addTo(material, 1);
        }
        if (!example.prompt.isEmpty() || example.quantumNetworkHint()) annotationRanks.add(i, 1);
        List<String> ids = example.structureIds.isEmpty() ? Collections.singletonList("") : example.structureIds;
        for (String id : ids) {
            ((HologramNativeViewport.Ranges) memberships
                .computeIfAbsent(id, unused -> new HologramNativeViewport.Ranges())).add(i, 1);
            if (id.isEmpty()) continue;
            int[] b = structureBounds.computeIfAbsent(
                id,
                unused -> new int[] { x - anchorX, y - anchorY, z - anchorZ, x - anchorX, y - anchorY, z - anchorZ });
            b[0] = Math.min(b[0], x - anchorX);
            b[3] = Math.max(b[3], x - anchorX);
            b[1] = Math.min(b[1], y - anchorY);
            b[4] = Math.max(b[4], y - anchorY);
            b[2] = Math.min(b[2], z - anchorZ);
            b[5] = Math.max(b[5], z - anchorZ);
            if (example.sourceMissing) missingStructures.add(id);
        }
    }

    int completed() {
        return cursor;
    }

    int processedWork() {
        return cursor + descriptorCursor;
    }

    HologramState.Cell descriptorAt(int i) {
        return controllerRows == null ? examples[descriptor(i)] : controllerRows.examples.get(descriptor(i));
    }

    /** Exact private document descriptor; display snapshots and controller sources cannot expose retained payloads. */
    NBTTagCompound privateMaterial(int ordinal) {
        return compactMaterial(descriptor(ordinal));
    }

    Int2IntMap materialAmounts(int scope, int layer) {
        if (blueprintCounts == null) return null;
        if (scope != 1) return blueprintCounts;
        var result = blueprintLayers.get(layer);
        return result == null ? it.unimi.dsi.fastutil.ints.Int2IntMaps.EMPTY_MAP : result;
    }

    HologramState.Cell materialExample(int descriptor) {
        return examples[descriptor];
    }

    int materialLayer(int ordinal) {
        return y(ordinal) - anchorY;
    }

    NBTTagCompound compactMaterial(int descriptor) {
        return blueprint == null ? null : blueprint.copyMaterial(descriptor);
    }

    int ordinalAt(int x, int y, int z) {
        int rx = x >> 4, ry = y >> 4, rz = z >> 4;
        var local = HologramRegionCache.canPack(rx, ry, rz) ? positions.get(CoordinatePacker.pack(rx, ry, rz))
            : extendedPositions.get(new HologramRegionCache.Key(rx, ry, rz));
        return local == null ? -1 : local.get(((x & 15) << 8) | ((y & 15) << 4) | (z & 15)) - 1;
    }

    HologramState.Cell cell(int i) {
        synchronized (cache) {
            var c = cache.get(i);
            if (c == null) {
                int x = x(i), y = y(i), z = z(i);
                c = controllerRows != null ? new HologramState.Cell(i, controllerRows.get(i))
                    : new HologramState.Cell(
                        i,
                        templates[descriptor(i)],
                        null,
                        true,
                        x,
                        y,
                        z,
                        x - anchorX,
                        y - anchorY,
                        z - anchorZ);
                cache.put(i, c);
                materialized++;
            }
            return c;
        }
    }

    /** One owned geometry/descriptor table serves the viewport and the capture's positional edit view. */
    private static final class ControllerRows extends AbstractList<HologramControllerTarget.Cell>
        implements RandomAccess {

        private final IntArrayList coordinates = new IntArrayList();
        private final IntArrayList references = new IntArrayList();
        private final Map<Appearance, Integer> dictionary = new LinkedHashMap<>();
        private final List<HologramControllerTarget.Cell> descriptors = new java.util.ArrayList<>();
        private final List<HologramState.Cell> examples = new java.util.ArrayList<>();
        private Appearance recent;
        private int recentReference;

        @Override
        public boolean add(HologramControllerTarget.Cell cell) {
            if (recent == null || !recent.matches(cell)) {
                var appearance = new Appearance(cell);
                Integer reference = dictionary.get(appearance);
                if (reference == null) {
                    reference = descriptors.size();
                    dictionary.put(appearance, reference);
                    descriptors.add(cell);
                    examples.add(new HologramState.Cell(-1, cell));
                }
                recent = appearance;
                recentReference = reference;
            }
            coordinates.add(cell.x());
            coordinates.add(cell.y());
            coordinates.add(cell.z());
            references.add(recentReference);
            modCount++;
            return true;
        }

        int coordinate(int index, int axis) {
            return coordinates.getInt(index * 3 + axis);
        }

        @Override
        public HologramControllerTarget.Cell get(int index) {
            var descriptor = descriptors.get(references.getInt(index));
            return descriptor.at(coordinate(index, 0), coordinate(index, 1), coordinate(index, 2));
        }

        @Override
        public int size() {
            return references.size();
        }
    }

    @com.github.bsideup.jabel.Desugar
    private record Stack(net.minecraft.item.Item item, int damage, int count, NBTTagCompound payload) {

        static Stack of(ItemStack value) {
            return value == null ? null
                : new Stack(value.getItem(), value.getItemDamage(), value.stackSize, value.getTagCompound());
        }

        static boolean matches(Stack sample, ItemStack value) {
            if (sample == null || value == null) return sample == null && value == null;
            return sample.item == value.getItem() && sample.damage == value.getItemDamage()
                && sample.count == value.stackSize
                && Objects.equals(sample.payload, value.getTagCompound());
        }
    }

    @com.github.bsideup.jabel.Desugar
    private record Appearance(String id, String wantId, int meta, int wantMeta, Block actualBlock, Block targetBlock,
        Stack actual, Stack target, NBTTagCompound actualDisplay, NBTTagCompound targetDisplay, boolean anchor,
        boolean iconOnly, boolean missing, String status, String role, String family, String renderKind, String prompt,
        int actualFacing, int targetFacing, String[] hintIcons, int[] hintTint, int hintIndex, boolean unobserved,
        HologramControllerTarget.TargetKind kind) {

        Appearance(HologramControllerTarget.Cell c) {
            this(
                c.id(),
                c.wantId(),
                c.meta(),
                c.wantMeta(),
                c.actualBlock(),
                c.targetBlock(),
                Stack.of(c.actualStack()),
                Stack.of(c.targetStack()),
                c.actualDisplay(),
                c.targetDisplay(),
                c.anchor(),
                c.iconOnly(),
                c.missingBlock(),
                c.status(),
                c.role(),
                c.family(),
                c.renderKind(),
                c.prompt(),
                c.actualFacing(),
                c.targetFacing(),
                c.hintIcons(),
                c.hintTint(),
                c.hintIndex(),
                c.localObservationMissing(),
                c.kind());
        }

        boolean matches(HologramControllerTarget.Cell c) {
            return meta == c.meta() && wantMeta == c.wantMeta()
                && actualBlock == c.actualBlock()
                && targetBlock == c.targetBlock()
                && anchor == c.anchor()
                && iconOnly == c.iconOnly()
                && missing == c.missingBlock()
                && actualFacing == c.actualFacing()
                && targetFacing == c.targetFacing()
                && hintIndex == c.hintIndex()
                && unobserved == c.localObservationMissing()
                && kind == c.kind()
                && Objects.equals(id, c.id())
                && Objects.equals(wantId, c.wantId())
                && Objects.equals(status, c.status())
                && Objects.equals(role, c.role())
                && Objects.equals(family, c.family())
                && Objects.equals(renderKind, c.renderKind())
                && Objects.equals(prompt, c.prompt())
                && Stack.matches(actual, c.actualStack())
                && Stack.matches(target, c.targetStack())
                && Objects.equals(actualDisplay, c.actualDisplay())
                && Objects.equals(targetDisplay, c.targetDisplay())
                && Arrays.equals(hintIcons, c.hintIcons())
                && Arrays.equals(hintTint, c.hintTint());
        }
    }

    final List<HologramState.Cell> cells = new AbstractList<>() {

        public int size() {
            return HologramCompactViewport.this.size();
        }

        public HologramState.Cell get(int i) {
            if (i < 0 || i >= size()) throw new IndexOutOfBoundsException();
            return cell(i);
        }
    };

    private HologramRegionCache regions;

    boolean ownsRegion(HologramRegionCache.Key key, List<HologramState.Cell> cells) {
        return regions != null && regions.regions.get(key) == cells;
    }

    boolean ownsRegions(HologramRegionCache view) {
        return regions == view;
    }

    HologramRegionCache regions() {
        if (regions != null) return regions;
        Map<HologramRegionCache.Key, List<HologramState.Cell>> views = new LinkedHashMap<>();
        sections.forEach((key, ranks) -> views.put(key, new AbstractList<>() {

            public int size() {
                return ranks.size();
            }

            public HologramState.Cell get(int i) {
                return cell(ranks.get(i));
            }
        }));
        return regions = new HologramRegionCache(views, bounds, (x, y, z) -> {
            int i = ordinalAt(x, y, z);
            return i < 0 ? null : cell(i);
        });
    }
}
