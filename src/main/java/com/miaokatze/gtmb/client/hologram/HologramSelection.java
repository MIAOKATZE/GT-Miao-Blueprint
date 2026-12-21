// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** Client selection only; server actions carry explicit indices and validate every edit. */
public final class HologramSelection {

    private HologramState materialState;
    private HologramNativeViewport nativeOwner;
    private HologramNativeViewport.Selection nativeMaterials;
    private HologramLocalMaterialIndex materialIndex;
    private HologramLocalMaterialIndex.Selection materialSelection;
    private HologramLocalMaterialIndex.Result materialResult;
    private final Set<Integer> indices = new LinkedHashSet<Integer>() {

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
    };

    void bindMaterials(HologramState state) {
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
        corner = -1;
        clickedStructureId = "";
        finishMaterials();
    }

    public void click(int index, boolean additive) {
        version++;
        if (!additive) clear();
        clickedStructureId = "";
        if (index < 0) return;
        if (additive && indices.contains(index)) indices.remove(index);
        else indices.add(index);
        corner = index;
        finishMaterials();
    }

    void load(int[] supplied, int primary, int size) {
        clear();
        for (int index : supplied) if (index >= 0 && index < size) indices.add(index);
        if (indices.isEmpty() && primary >= 0 && primary < size) indices.add(primary);
        corner = indices.isEmpty() ? -1 : first();
        finishMaterials();
    }

    void box(HologramState state, int from, int to, boolean additive) {
        bindMaterials(state);
        if (from < 0 || to < 0 || from >= state.cells.size() || to >= state.cells.size()) return;
        HologramState.Cell a = state.cells.get(from), b = state.cells.get(to);
        version++;
        clickedStructureId = "";
        if (!additive) indices.clear();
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
        indices.addAll(matched);
        corner = from;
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
        version++;
        if (!additive) clear();
        if (!id.isEmpty()) indices.addAll(state.structureMembers.getOrDefault(id, java.util.Collections.emptyList()));
        clickedStructureId = knownStructure(state, id) ? id : "";
        finishMaterials();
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
        if (!additive) clear();
        version++;
        clickedStructureId = "";
        Set<Integer> matched = new LinkedHashSet<>();
        matched.add(index);
        for (int member : state.structureMembers.getOrDefault(scope, java.util.Collections.emptyList())) {
            HologramState.Cell cell = state.cells.get(member);
            boolean matches = sameType ? gradeFamily(clicked) ? relatedGrade(clicked, cell) : sameType(clicked, cell)
                : clicked.family.equals(cell.family);
            if (matches) matched.add(cell.index);
        }
        if (additive && indices.containsAll(matched)) indices.removeAll(matched);
        else indices.addAll(matched);
        corner = index;
        finishMaterials();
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
        clear();
        bindMaterials(state);
        for (int i = 0; i + 2 < xyz.length; i += 3) {
            var cell = HologramIsoDeclaration.selectedAt(state, xyz[i], xyz[i + 1], xyz[i + 2]);
            if (cell != null && !cell.excluded) indices.add(cell.index);
        }
        corner = first();
        finishMaterials();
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
        return a.wantId.equals(b.wantId) && a.wantMeta == b.wantMeta;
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
        if (indices.isEmpty()) clickedStructureId = "";
        finishMaterials();
    }

    void all(HologramState state) {
        bindMaterials(state);
        clear();
        for (HologramState.Cell cell : state.cells) indices.add(cell.index);
        corner = first();
        finishMaterials();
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
