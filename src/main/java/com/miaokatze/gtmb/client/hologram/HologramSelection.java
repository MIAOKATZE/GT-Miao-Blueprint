// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import net.minecraft.world.gen.structure.StructureBoundingBox;

/** Client selection only; server actions carry explicit indices and validate every edit. */
public final class HologramSelection {

    private HologramState materialState;
    private HologramNativeViewport nativeOwner;
    private HologramNativeViewport.Selection nativeMaterials;
    private HologramLocalMaterialIndex materialIndex;
    private HologramLocalMaterialIndex.Selection materialSelection;
    private HologramLocalMaterialIndex.Result materialResult;
    private final Indices indices = new Indices();

    private final class Indices extends LinkedHashSet<Integer> {

        /** The same cells in a different primary order have identical totals and center. */
        void reorder(Collection<Integer> picked) {
            super.clear();
            for (Integer i : picked) super.add(i);
        }

        @Override
        public boolean add(Integer index) {
            if (!super.add(index)) return false;
            changeMaterial(index, 1);
            return true;
        }

        @Override
        public boolean remove(Object value) {
            if (!super.remove(value)) return false;
            changeMaterial((Integer) value, -1);
            return true;
        }

        @Override
        public void clear() {
            if (!isEmpty()) centerIdentity = null;
            super.clear();
            if (materialSelection != null) materialSelection.clear();
            if (nativeMaterials != null) nativeMaterials.clear();
        }

        @Override
        public boolean removeAll(java.util.Collection<?> values) {
            boolean changed = false;
            for (Object value : values) changed |= remove(value);
            return changed;
        }

        @Override
        public boolean removeIf(java.util.function.Predicate<? super Integer> predicate) {
            boolean changed = false;
            java.util.Iterator<Integer> iterator = iterator();
            while (iterator.hasNext()) {
                int index = iterator.next();
                if (predicate.test(index)) {
                    changeMaterial(index, -1);
                    iterator.remove();
                    changed = true;
                }
            }
            return changed;
        }
    }

    void bindMaterials(HologramState state) {
        if (materialState != null && materialState != state) {
            if (!HologramDraftNameMemory.sameSource(materialState.data, state.data)) clear();
            else {
                if (!sameCoordinates(materialState, state))
                    pointAnchor = materialState.matchingIndex(state, pointAnchor);
                if (!carryCenter(state)) centerIdentity = null;
            }
        }
        materialState = state;
        if (materialIndex == state.localMaterialIndex && nativeOwner == state.nativeViewport) return;
        nativeOwner = state.nativeViewport;
        nativeMaterials = nativeOwner == null ? null : nativeOwner.new Selection();
        if (nativeMaterials != null)
            for (int index : indices) if (index >= 0 && index < state.cells.size()) nativeMaterials.change(index, 1);
        materialIndex = state.localMaterialIndex;
        materialSelection = materialIndex == null ? null : materialIndex.new Selection();
        if (materialSelection != null) for (int index : indices)
            if (index >= 0 && index < state.cells.size()) materialSelection.change(state.cells.get(index), 1);
        finishMaterials();
    }

    private void changeMaterial(int index, int delta) {
        centerIdentity = null;
        if (nativeMaterials != null && index >= 0 && index < materialState.cells.size())
            nativeMaterials.change(index, delta);
        if (materialSelection != null && index >= 0 && index < materialState.cells.size())
            materialSelection.change(materialState.cells.get(index), delta);
    }

    private void finishMaterials() {
        materialResult = nativeMaterials != null ? nativeMaterials.result()
            : materialSelection == null ? null : materialSelection.result();
    }

    HologramLocalMaterialIndex.Result materialResult(HologramState state) {
        return (nativeOwner != null && nativeOwner == state.nativeViewport && nativeOwner.currentProviders()
            || materialIndex != null && materialIndex == state.localMaterialIndex && materialIndex.current())
                ? materialResult
                : null;
    }

    private final java.util.BitSet selectedBits = new java.util.BitSet();
    private int selectedBitsVersion = -1;
    private int corner = -1;
    // A restored primary or a drag corner is not an explicit point pick.
    private int pointAnchor = -1;
    // Snapshot identity is an opaque token; the centroid cache does not pin a retired projection.
    private Object centerIdentity;
    private Center center;
    private String clickedStructureId = "";
    private int version, mobilityVersion = -1;
    private HologramState mobilityState;
    private boolean mobility;
    private HologramState relatedState;
    private int relatedVersion = -1;
    private Set<Integer> related = java.util.Collections.emptySet();
    private final java.util.BitSet relatedBits = new java.util.BitSet();
    private boolean relatedAvailable;

    int version() {
        return version;
    }

    public void clear() {
        version++;
        indices.clear();
        pointAnchor = corner = -1;
        clickedStructureId = "";
        finishMaterials();
    }

    public void click(int index, boolean additive) {
        version++;
        if (!additive && (index < 0 || size() != 1 || !indices.contains(index))) clear();
        clickedStructureId = "";
        if (index < 0) return;
        if (additive && indices.contains(index)) indices.remove(index);
        else indices.add(index);
        pointAnchor = corner = index;
        finishMaterials();
    }

    /** One projection rank, never a structure edge or implicit family. Ctrl toggles just this cell. */
    void pickCell(HologramState state, int index, boolean additive) {
        bindMaterials(state);
        click(valid(state, index) ? index : -1, additive);
    }

    /** T matches exact effective identity throughout the supplied projection; Ctrl+T is a union, not a toggle. */
    void pickSameType(HologramState state, int index, boolean additive) {
        bindMaterials(state);
        if (!valid(state, index)) {
            if (!additive) clear();
            return;
        }
        HologramState.Cell source = state.cells.get(index);
        Set<Integer> matches = new LinkedHashSet<>();
        matches.add(index);
        for (HologramState.Cell cell : state.cells) if (sameType(source, cell)) matches.add(cell.index);
        setPicked(matches, additive);
        pointAnchor = corner = index;
    }

    /** Repeated ranges use the last explicit hit, even if Ctrl toggled that hit out of the selection. */
    void pickRange(HologramState state, int index, boolean additive) {
        bindMaterials(state);
        if (!valid(state, index)) return;
        if (!valid(state, pointAnchor)) pointAnchor = index;
        box(state, pointAnchor, index, additive);
    }

    /** Inclusive world block coordinates; querying a Shift hover never chooses an anchor or changes selection. */
    StructureBoundingBox rangeBounds(HologramState state, int index) {
        if (!valid(state, index)) return null;
        int from = pointAnchor;
        if (from >= 0 && materialState != null && materialState != state) {
            if (!HologramDraftNameMemory.sameSource(materialState.data, state.data)) from = -1;
            else if (!sameCoordinates(materialState, state)) from = materialState.matchingIndex(state, from);
        }
        HologramState.Cell b = state.cells.get(index), a = valid(state, from) ? state.cells.get(from) : b;
        return new StructureBoundingBox(
            Math.min(a.x, b.x),
            Math.min(a.y, b.y),
            Math.min(a.z, b.z),
            Math.max(a.x, b.x),
            Math.max(a.y, b.y),
            Math.max(a.z, b.z));
    }

    private static boolean valid(HologramState state, int index) {
        return index >= 0 && index < state.cells.size();
    }

    private static boolean sameCoordinates(HologramState before, HologramState after) {
        return before.cells == after.cells || after.follows(before) && !after.topologyChanged;
    }

    /** Immutable world-space center of the selected cell centers, not the midpoint of their bounds. */
    static final class Center {

        final double x, y, z;

        Center(double x, double y, double z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    private boolean carryCenter(HologramState state) {
        if (centerIdentity == state.identity) return true;
        if (centerIdentity == null) return false;
        boolean sharedCells = materialState != null && centerIdentity == materialState.identity
            && state.cells == materialState.cells;
        if (!sharedCells) {
            if (state.parentIdentity != centerIdentity) return false;
            if (state.topologyChanged) {
                // Changes list additions/replacements; removed tail ranks appear only in the previous cells.
                for (int i : state.changedIndices) if (indices.contains(i)) return false;
                for (HologramState.Cell old : state.changedPreviousCells)
                    if (old.index >= state.cells.size() && indices.contains(old.index)) return false;
            }
        }
        centerIdentity = state.identity;
        return true;
    }

    Center center(HologramState state) {
        if (centerIdentity == state.identity) return center;
        if (indices.isEmpty() || materialState != null && materialState != state
            && !HologramDraftNameMemory.sameSource(materialState.data, state.data)) return null;
        if (carryCenter(state)) return center;
        long x = 0, y = 0, z = 0;
        int count = 0;
        for (int index : indices) if (valid(state, index)) {
            HologramState.Cell cell = state.cells.get(index);
            x += cell.x;
            y += cell.y;
            z += cell.z;
            count++;
        }
        center = count == 0 ? null
            : new Center(.5 + (double) x / count, .5 + (double) y / count, .5 + (double) z / count);
        centerIdentity = state.identity;
        return center;
    }

    void load(int[] supplied, int primary, int size) {
        Set<Integer> loaded = new LinkedHashSet<>();
        for (int index : supplied) if (index >= 0 && index < size) loaded.add(index);
        if (loaded.isEmpty() && primary >= 0 && primary < size) loaded.add(primary);
        if (pointAnchor >= size || loaded.isEmpty() && !indices.isEmpty()) pointAnchor = -1;
        setPicked(loaded, false);
        corner = first();
    }

    void box(HologramState state, int from, int to, boolean additive) {
        bindMaterials(state);
        if (from < 0 || to < 0 || from >= state.cells.size() || to >= state.cells.size()) return;
        HologramState.Cell a = state.cells.get(from), b = state.cells.get(to);
        java.util.List<Integer> matched = new java.util.ArrayList<>();
        for (Map.Entry<HologramRegionCache.Key, java.util.List<HologramState.Cell>> entry : state.regions.regions
            .entrySet()) {
            HologramRegionCache.Key key = entry.getKey();
            if ((key.x << 4) > Math.max(a.x, b.x) || (key.x << 4) + 15 < Math.min(a.x, b.x)
                || (key.y << 4) > Math.max(a.y, b.y)
                || (key.y << 4) + 15 < Math.min(a.y, b.y)
                || (key.z << 4) > Math.max(a.z, b.z)
                || (key.z << 4) + 15 < Math.min(a.z, b.z)) continue;
            for (HologramState.Cell cell : entry.getValue())
                if (inside(cell.dx, cell.dy, cell.dz, a.dx, a.dy, a.dz, b.dx, b.dy, b.dz)) matched.add(cell.index);
        }
        java.util.Collections.sort(matched);
        setPicked(matched, additive);
        corner = from;
    }

    private void setPicked(Collection<Integer> picked, boolean additive) {
        version++; // The explicit anchor or clicked group can change even with identical members.
        clickedStructureId = "";
        if (additive) {
            if (!indices.addAll(picked)) return;
        } else {
            if (indices.size() == picked.size()) {
                java.util.Iterator<Integer> old = indices.iterator();
                boolean ordered = true;
                for (int i : picked) if (old.next() != i) {
                    ordered = false;
                    break;
                }
                if (ordered) return;
                if (indices.containsAll(picked)) {
                    indices.reorder(picked);
                    return;
                }
            }
            indices.clear();
            indices.addAll(picked);
        }
        finishMaterials();
    }

    /** Inclusive world-space volume, independent of camera angle and visible faces. */
    public static boolean inside(int x, int y, int z, int ax, int ay, int az, int bx, int by, int bz) {
        return x >= Math.min(ax, bx) && x <= Math.max(ax, bx)
            && y >= Math.min(ay, by)
            && y <= Math.max(ay, by)
            && z >= Math.min(az, bz)
            && z <= Math.max(az, bz);
    }

    void structure(HologramState state, String id, boolean additive) {
        bindMaterials(state);
        if (!additive) pointAnchor = corner = -1;
        setPicked(
            id.isEmpty() ? java.util.Collections.emptyList()
                : state.structureMembers.getOrDefault(id, java.util.Collections.emptyList()),
            additive);
        clickedStructureId = knownStructure(state, id) ? id : "";
    }

    /** Grade families expand only on explicit T input, inside the clicked structure. */
    void previewClick(HologramState state, int index, String outline, boolean sameType, boolean additive) {
        bindMaterials(state);
        if (index >= 0 && index < state.cells.size()) for (String group : state.cells.get(index).structureIds)
            if (com.miaokatze.gtmb.hologram.HologramTextBox.isAttachmentId(group)) {
                structure(state, group, additive);
                return;
            }
        if (!outline.isEmpty() && knownStructure(state, outline)) {
            structure(state, outline, additive);
            return;
        }
        if (index < 0 || index >= state.cells.size()) {
            if (!additive) clear();
            return;
        }
        HologramState.Cell clicked = state.cells.get(index);
        if (!sameType && (HologramNativeDifference.removedFromTarget(clicked) || clicked.family.isEmpty()
            || gradeFamilyId(clicked.family))) {
            click(index, additive);
            return;
        }
        String active = state.data.getString("activeStructure");
        String scope = clicked.belongsToStructure(active) ? active : clicked.structureId;
        if (!additive) pointAnchor = -1;
        Set<Integer> matched = new LinkedHashSet<>();
        matched.add(index);
        for (int member : state.structureMembers.getOrDefault(scope, java.util.Collections.emptyList())) {
            HologramState.Cell cell = state.cells.get(member);
            boolean matches = sameType ? gradeFamily(clicked) ? relatedGrade(clicked, cell) : sameType(clicked, cell)
                : clicked.family.equals(cell.family);
            if (matches) matched.add(cell.index);
        }
        if (additive && indices.containsAll(matched)) {
            version++;
            clickedStructureId = "";
            indices.removeAll(matched);
            finishMaterials();
        } else setPicked(matched, additive);
        corner = index;
    }

    /** Existing hatch targets keep their independent device identity when casing grades are selected. */
    private static boolean gradeFamily(HologramState.Cell cell) {
        return !HologramNativeDifference.removedFromTarget(cell) && !"gregtech:gt.blockmachines".equals(cell.wantId)
            && gradeFamilyId(cell.family);
    }

    private static boolean gradeFamilyId(String family) {
        return family.equals("coil") || family.startsWith("tiered:")
            || family.startsWith("frame:")
            || family.startsWith("glass:");
    }

    private static boolean relatedGrade(HologramState.Cell source, HologramState.Cell cell) {
        return gradeFamily(cell) && source.family.equals(cell.family);
    }

    /** Cached per selection and immutable snapshot; drawing never scans the structure per face. */
    Set<Integer> related(HologramState state) {
        if (relatedState == state && relatedVersion == version) return related;
        relatedState = state;
        relatedVersion = version;
        Set<Integer> matches = new LinkedHashSet<>();
        related = java.util.Collections.unmodifiableSet(matches);
        relatedBits.clear();
        relatedAvailable = false;
        int primary = first();
        if (primary < 0 || primary >= state.cells.size()) return related;
        HologramState.Cell source = state.cells.get(primary);
        if (!gradeFamily(source)) return related;
        String active = state.data.getString("activeStructure");
        String scope = source.belongsToStructure(active) ? active : source.structureId;
        for (int member : state.structureMembers.getOrDefault(scope, java.util.Collections.emptyList())) {
            HologramState.Cell cell = state.cells.get(member);
            if (relatedGrade(source, cell)) {
                matches.add(member);
                relatedBits.set(member);
            }
        }
        relatedAvailable = !indices.containsAll(related);
        return related;
    }

    boolean relatedContains(HologramState state, int index) {
        related(state);
        return index >= 0 && relatedBits.get(index);
    }

    boolean canSelectRelated(HologramState state) {
        related(state);
        return relatedAvailable;
    }

    /** Shared by the scene widget and by both world input adapters. */
    boolean command(HologramState state, String command) {
        switch (command) {
            case "selectAll" -> all(state);
            case "sameType", "sameTypeAdd" -> {
                if (first() < 0) return false;
                selectRelated(state, "sameTypeAdd".equals(command));
            }
            case "clearSelection" -> clear();
            default -> {
                return false;
            }
        }
        return true;
    }

    /** Only offsets cross declaration boundaries. Native file ranks are local to a single capture. */
    int[] controllerOffsets(HologramState state) {
        int[] xyz = new int[size() * 3];
        int n = 0;
        for (int index : indices) {
            if (index < 0 || index >= state.cells.size()) continue;
            var cell = state.cells.get(index);
            if (cell.anchor || cell.excluded) continue;
            xyz[n++] = cell.dx;
            xyz[n++] = cell.dy;
            xyz[n++] = cell.dz;
        }
        return n == xyz.length ? xyz : java.util.Arrays.copyOf(xyz, n);
    }

    void restoreController(HologramState state, int[] xyz) {
        bindMaterials(state);
        Set<Integer> restored = new LinkedHashSet<>();
        for (int i = 0; i + 2 < xyz.length; i += 3) {
            var cell = HologramIsoDeclaration.selectedAt(state, xyz[i], xyz[i + 1], xyz[i + 2]);
            if (cell != null && !cell.excluded) restored.add(cell.index);
        }
        // Restoring offsets is not a new pick. bindMaterials already remapped or discarded the explicit point.
        setPicked(restored, false);
        corner = first();
    }

    void selectRelated(HologramState state, boolean additive) {
        previewClick(state, first(), "", true, additive);
    }

    static boolean sameType(HologramState.Cell a, HologramState.Cell b) {
        if (HologramNativeDifference.removedFromTarget(a) || HologramNativeDifference.removedFromTarget(b))
            return HologramNativeDifference.removedFromTarget(a) && HologramNativeDifference.removedFromTarget(b)
                && a.id.equals(b.id)
                && a.meta == b.meta
                && sameActualIdentity(a.actualStack, b.actualStack);
        if (!a.exactIdentity.isEmpty() || !b.exactIdentity.isEmpty())
            return !a.exactIdentity.isEmpty() && a.exactIdentity.equals(b.exactIdentity);
        // Native GT machines share a block and metadata. Their item damage identifies the actual hatch.
        return a.wantId.equals(b.wantId) && a.wantMeta == b.wantMeta
            && sameActualIdentity(a.targetStack, b.targetStack);
    }

    private static boolean sameActualIdentity(net.minecraft.item.ItemStack a, net.minecraft.item.ItemStack b) {
        return a == null || b == null ? a == b
            : a.isItemEqual(b) && net.minecraft.item.ItemStack.areItemStackTagsEqual(a, b);
    }

    /** A structure member moves only as part of a complete selected structure, including shared walls. */
    boolean movable(HologramState state) {
        if (mobilityState == state && mobilityVersion == version) return mobility;
        mobilityState = state;
        mobilityVersion = version;
        mobility = computeMovable(state);
        return mobility;
    }

    private boolean computeMovable(HologramState state) {
        if (indices.isEmpty()) return false;
        Set<String> complete = new LinkedHashSet<>();
        Map<String, Integer> total = new LinkedHashMap<>(), chosen = new LinkedHashMap<>();
        state.structureMembers.forEach((id, members) -> total.put(id, members.size()));
        for (int index : indices) {
            if (index < 0 || index >= state.cells.size()) return false;
            for (String id : state.cells.get(index).structureIds) chosen.put(id, chosen.getOrDefault(id, 0) + 1);
        }
        for (String id : chosen.keySet()) if (chosen.get(id)
            .equals(total.get(id)) && knownStructure(state, id)) complete.add(id);
        for (int index : indices) {
            HologramState.Cell cell = state.cells.get(index);
            if (cell.structureIds.isEmpty()) continue;
            boolean covered = false;
            for (String id : cell.structureIds) if (complete.contains(id)) covered = true;
            if (!covered) return false;
        }
        return true;
    }

    /** Prefer the clicked edge's group when the shared first cell has another primary ID. */
    String structureId(HologramState state, String activeStructure, int primaryCell) {
        if (!clickedStructureId.isEmpty() && !knownStructure(state, clickedStructureId)) clickedStructureId = "";
        if (!clickedStructureId.isEmpty()) return clickedStructureId;
        if (knownStructure(state, activeStructure)) return activeStructure;
        if (primaryCell >= 0 && primaryCell < state.cells.size()) {
            String primary = state.cells.get(primaryCell).structureId;
            if (knownStructure(state, primary)) return primary;
        }
        return "";
    }

    private static boolean knownStructure(HologramState state, String id) {
        if (id.isEmpty()) return false;
        if (state.data.hasKey("structures")) {
            boolean declared = false;
            net.minecraft.nbt.NBTTagList structures = state.data.getTagList("structures", 10);
            for (int i = 0; i < structures.tagCount(); i++) {
                if (id.equals(
                    structures.getCompoundTagAt(i)
                        .getString("id"))) {
                    declared = true;
                    break;
                }
            }
            if (!declared) return false;
        }
        return !state.structureMembers.getOrDefault(id, java.util.Collections.emptyList())
            .isEmpty();
    }

    void retain(int size) {
        version++;
        indices.removeIf(i -> i < 0 || i >= size);
        if (corner >= size) corner = -1;
        if (pointAnchor >= size) pointAnchor = -1;
        if (indices.isEmpty()) clickedStructureId = "";
        finishMaterials();
    }

    void all(HologramState state) {
        bindMaterials(state);
        // The anonymous membership is the native lazy range [0, cell count); no cell decoding or second set.
        setPicked(
            HologramState.anonymousMembers(state.cells.size())
                .getOrDefault("", java.util.Collections.emptyList()),
            false);
        pointAnchor = -1;
        corner = first();
    }

    public boolean contains(int index) {
        if (index >= com.miaokatze.gtmb.hologram.HologramBlueprintLimits.MAX_CELLS) return indices.contains(index);
        if (selectedBitsVersion != version) {
            selectedBits.clear();
            for (int selected : indices) if (selected < com.miaokatze.gtmb.hologram.HologramBlueprintLimits.MAX_CELLS)
                selectedBits.set(selected);
            selectedBitsVersion = version;
        }
        return index >= 0 && selectedBits.get(index);
    }

    public int size() {
        return indices.size();
    }

    public int corner() {
        return corner;
    }

    public int first() {
        return indices.isEmpty() ? -1
            : indices.iterator()
                .next();
    }

    public int[] indices() {
        int[] result = new int[indices.size()];
        int at = 0;
        for (int index : indices) result[at++] = index;
        return result;
    }

    /** Owner-thread cursors cancel on version change; they need no complete positional copy. */
    java.util.Iterator<Integer> indexCursor() {
        return java.util.Collections.unmodifiableSet(indices)
            .iterator();
    }

    /** Memory reads can race a replacement snapshot; never dereference a retired index. */
    int[] positions(HologramState state) {
        int[] result = new int[indices.size() * 3];
        int at = 0;
        for (int index : indices) {
            if (index < 0 || index >= state.cells.size()) continue;
            HologramState.Cell cell = state.cells.get(index);
            result[at++] = cell.x;
            result[at++] = cell.y;
            result[at++] = cell.z;
        }
        return java.util.Arrays.copyOf(result, at);
    }
}
