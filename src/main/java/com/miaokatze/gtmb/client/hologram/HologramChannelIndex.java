// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntConsumer;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import com.github.bsideup.jabel.Desugar;

import gregtech.common.misc.GTStructureChannels;
import it.unimi.dsi.fastutil.ints.IntArrayList;

/** Client-internal, read-only target decoration. It has no selection, bill or command capability. */
final class HologramChannelIndex {

    private static final int COILS = 16;
    private static final int DIRECT_MEMBERS = 512;

    @Desugar
    private record Material(Item item, int damage, NBTTagCompound tag) {

        static Material of(ItemStack stack) {
            return new Material(stack.getItem(), stack.getItemDamage(), stack.getTagCompound());
        }
    }

    static final class Result {

        private static final BitSet NONE = new BitSet();
        private static final Result EMPTY = new Result(false, true, NONE, NONE);
        private static final Result PREPARING = new Result(false, false, NONE, NONE);
        private final boolean exact, ready;
        private final BitSet all, visible;
        private final int total, visibleCount;

        private Result(boolean exact, boolean ready, BitSet all, BitSet visible) {
            this.exact = exact;
            this.ready = ready;
            this.all = all;
            this.visible = visible;
            total = all.cardinality();
            visibleCount = visible.cardinality();
        }

        BitSet copyVisible() {
            return (BitSet) visible.clone();
        }

        boolean exact() {
            return exact;
        }

        boolean ready() {
            return ready;
        }

        int total() {
            return total;
        }

        int visibleCount() {
            return visibleCount;
        }

        boolean contains(int ordinal) {
            return ordinal >= 0 && all.get(ordinal);
        }

        boolean visible(int ordinal) {
            return ordinal >= 0 && visible.get(ordinal);
        }

        void forEachMatch(IntConsumer consumer) {
            each(all, consumer);
        }

        void forEachVisible(IntConsumer consumer) {
            each(visible, consumer);
        }

        private static void each(BitSet bits, IntConsumer consumer) {
            for (int i = bits.nextSetBit(0); i >= 0; i = bits.nextSetBit(i + 1)) consumer.accept(i);
        }
    }

    private HologramState state;
    private HologramRenderGeometry geometry;
    private String structure;
    private NBTTagCompound owner, capability;
    private Object declarations;

    private List<Integer> members;
    private HologramNativeViewport nativeView;
    private Set<Material> options;
    private BitSet matches;
    private boolean exact;
    // Two cameras may alternate different slices/channels every frame on the same published source.
    private Cached recent, other;

    @Desugar
    private record Cached(NBTTagCompound row, int layer, int view, int filter, Result value) {

        boolean is(NBTTagCompound cap, int slice, int display, int difference) {
            return row == cap && layer == slice && view == display && filter == difference;
        }
    }

    // Large legacy/compact sources have no reverse descriptor-rank table. Warm this once per
    // source, in bounded presentation steps independent of which (if any) option is hovered.
    // Keep rare materials and thin layers sparse. Dense buckets use word-wise unions during a query.
    private static final class Ranks {

        private IntArrayList sparse = new IntArrayList();
        private BitSet dense;

        void add(int rank, int population) {
            if (dense != null) dense.set(rank);
            else {
                sparse.add(rank);
                if (sparse.size() > Math.max(64, population / 32)) {
                    dense = new BitSet();
                    for (int i = 0; i < sparse.size(); i++) dense.set(sparse.getInt(i));
                    sparse = null;
                }
            }
        }

        void include(BitSet target) {
            if (dense != null) target.or(dense);
            else for (int i = 0; i < sparse.size(); i++) target.set(sparse.getInt(i));
        }
    }

    private Map<Material, Ranks> postings;
    private final Map<Integer, Ranks> layers = new HashMap<>();
    private final BitSet visibleRanks = new BitSet(), pendingRanks = new BitSet();
    private final BitSet[] differences = { null, new BitSet(), new BitSet(), new BitSet() };
    private int prepared;

    private void bind(HologramState next) {
        String active = next == null ? "" : next.data.getString("activeStructure");
        Object current = next == null ? null : next.data.getTag("capabilities");
        if (state == next && active.equals(structure) && declarations == current) return;
        if (state != null && next != null
            && active.equals(structure)
            && declarations == current
            && state.cells == next.cells
            && state.regions == next.regions
            && state.structureMembers == next.structureMembers
            && state.nativeViewport == next.nativeViewport
            && state.compactViewport == next.compactViewport
            && state.data.getTag("structures") == next.data.getTag("structures")
            && state.staleCapabilities == next.staleCapabilities
            && state.session.equals(next.session)
            && state.data.getString("generation")
                .equals(next.data.getString("generation"))
            && state.data.getBoolean("virtual") == next.data.getBoolean("virtual")
            && state.data.getBoolean("localStandardController") == next.data.getBoolean("localStandardController")
            && state.data.getInteger("x") == next.data.getInteger("x")
            && state.data.getInteger("y") == next.data.getInteger("y")
            && state.data.getInteger("z") == next.data.getInteger("z")) {
            if (owner == state.data) owner = next.data;
            state = next;
            return;
        }
        declarations = current;
        state = next;
        structure = active;
        owner = null;
        capability = null;
        matches = null;
        recent = other = null;
        postings = null;
        layers.clear();
        visibleRanks.clear();
        pendingRanks.clear();
        for (int i = 1; i < differences.length; i++) differences[i].clear();
        prepared = 0;
        geometry = next == null ? null : new HologramRenderGeometry(next);
        nativeView = next != null && next.nativeViewport != null && next.cells == next.nativeViewport.cells
            ? next.nativeViewport
            : null;
        members = next == null ? Collections.emptyList()
            : next.structureMembers.getOrDefault(active, Collections.emptyList());
        if (next == null) return;
        if (active.isEmpty()) {
            // A whole controller is a single source. Never reinterpret named machines or a
            // virtual overview as an anonymous target.
            if (!next.data.getBoolean("virtual") && next.structureMembers.size() == 1
                && next.structureMembers.containsKey("")) owner = next.data;
        } else {
            var rows = next.data.getTagList("structures", 10);
            for (int i = 0; i < rows.tagCount(); i++) {
                var row = rows.getCompoundTagAt(i);
                if (!active.equals(row.getString("id"))) continue;
                if (owner != null || row.getBoolean("sourceMissing")
                    || row.hasKey("enabled") && !row.getBoolean("enabled")) {
                    owner = null;
                    break;
                }
                owner = row;
            }
        }
    }

    private boolean available() {
        return owner != null && !state.staleCapabilities
            && !members.isEmpty()
            && state.data.getInteger("mode") != 2
            && !state.data.getBoolean("displayPartial")
            && !state.data.getBoolean("capturePending")
            && !state.data.getBoolean("targetClosed")
            && !state.data.getBoolean("localStructureUnavailable")
            && !(state.data.getBoolean("localStandardController")
                && "UNKNOWN".equals(state.data.getString("nativeStage")))
            && (nativeView == null || nativeView.currentProviders());
    }

    private static Set<Material> materials(NBTTagCompound row) {
        var list = row.getTagList("options", 10);
        Set<Material> values = new HashSet<>();
        for (int i = 0; i < list.tagCount(); i++) {
            ItemStack stack = material(list.getCompoundTagAt(i));
            if (stack != null) values.add(Material.of(stack));
        }
        return values;
    }

    static ItemStack material(NBTTagCompound option) {
        return option != null && option.getBoolean("present") && option.hasKey("item", 10)
            ? ItemStack.loadItemStackFromNBT(option.getCompoundTag("item"))
            : null;
    }

    private boolean owns(NBTTagCompound row) {
        if (row == null || !"material".equals(row.getString("kind"))) return false;
        var rows = state.data.getTagList("capabilities", 10);
        for (int i = 0; i < rows.tagCount(); i++) if (rows.getCompoundTagAt(i) == row) return true;
        return false;
    }

    private boolean eligible(HologramState.Cell c) {
        return !c.anchor && !c.excluded
            && !c.sourceMissing
            && !c.missingBlock
            && c.targetStack != null
            && !"removed".equals(c.status)
            && !HologramNativeDifference.removedFromTarget(c)
            && (structure.isEmpty() ? c.structureIds.isEmpty() : c.belongsToStructure(structure));
    }

    private boolean matches(HologramState.Cell c, Set<Material> keys) {
        return eligible(c) && keys.contains(Material.of(c.targetStack));
    }

    private boolean directCompact(int rank) {
        var compact = state.compactViewport;
        if (compact == null || rank >= compact.size()) return false;
        if (compact.ownsRegions(state.regions)) return true;
        var key = HologramRegionCache.key(compact.x(rank), compact.y(rank), compact.z(rank));
        return compact.ownsRegion(key, state.regions.regions.get(key));
    }

    private HologramState.Cell descriptor(int rank) {
        if (directCompact(rank)) return state.compactViewport.descriptorAt(rank);
        if (nativeView != null) try {
            var p = nativeView.geometry.atOrdinal(rank);
            return nativeView.renderDescriptor(rank, p.descriptor);
        } catch (IOException invalid) {
            throw new IllegalStateException("无法读取信道对应坐标", invalid);
        }
        return state.cells.get(rank);
    }

    private int layer(int rank, HologramState.Cell descriptor) {
        if (directCompact(rank)) return state.compactViewport.materialLayer(rank);
        if (nativeView != null) try {
            return nativeView.geometry.atOrdinal(rank).y;
        } catch (IOException invalid) {
            throw new IllegalStateException("无法读取信道对应层", invalid);
        }
        return descriptor.dy;
    }

    /** Verify every offset against this source's own anchor, membership and current target. */
    private BitSet declaration(NBTTagCompound row, Set<Material> keys) {
        if (!GTStructureChannels.HEATING_COIL.get()
            .equals(row.getString("id"))
            || !(state.data.getBoolean("localStandardController")
                || state.data.getBoolean("virtual") && owner != state.data))
            return null;
        int[] offsets = row.getIntArray("coilOffsets");
        if (offsets.length != COILS * 3) return null;
        if (owner != state.data && (!owner.hasKey("x", 3) || !owner.hasKey("y", 3) || !owner.hasKey("z", 3)))
            return null;
        var proven = new BitSet();
        for (int at = 0; at < offsets.length; at += 3) {
            if ((offsets[at] | offsets[at + 1] | offsets[at + 2]) == 0) return null;
            int rank;
            try {
                rank = geometry.ordinalAt(
                    Math.addExact(owner.getInteger("x"), offsets[at]),
                    Math.addExact(owner.getInteger("y"), offsets[at + 1]),
                    Math.addExact(owner.getInteger("z"), offsets[at + 2]));
            } catch (ArithmeticException invalid) {
                return null;
            }
            if (rank < 0 || proven.get(rank) || !matches(descriptor(rank), keys)) return null;
            proven.set(rank);
        }
        return proven;
    }

    /**
     * Advance an unindexed source outside the query, e.g. once per presentation tick. Native
     * variant spans, small membership lists and verified declarations do not need this fallback.
     * No partially indexed count escapes while its cursor is advancing.
     */
    void prepare(HologramState source, int budget) {
        bind(source);
        if (!available() || budget <= 0 || nativeView != null || members.size() <= DIRECT_MEMBERS) return;
        if (postings == null) {
            postings = new HashMap<>();
            var rows = state.data.getTagList("capabilities", 10);
            for (int i = 0; i < rows.tagCount(); i++) {
                var row = rows.getCompoundTagAt(i);
                if (!"material".equals(row.getString("kind"))) continue;
                var keys = materials(row);
                if (declaration(row, keys) == null)
                    for (var key : keys) postings.computeIfAbsent(key, unused -> new Ranks());
            }
            if (postings.isEmpty()) prepared = members.size();
        }
        int end = prepared + Math.min(budget, members.size() - prepared);
        while (prepared < end) {
            int rank = members.get(prepared++);
            var cell = descriptor(rank);
            if (!eligible(cell)) continue;
            var list = postings.get(Material.of(cell.targetStack));
            if (list == null) continue;
            list.add(rank, state.cells.size());
            if (!visible(cell, 0, 0)) continue;
            visibleRanks.set(rank);
            if (!cell.completed() && !"satisfied".equals(cell.status)) pendingRanks.set(rank);
            int category = HologramNativeDifference.category(cell);
            if (category > 0) differences[category].set(rank);
            layers.computeIfAbsent(layer(rank, cell), unused -> new Ranks())
                .add(rank, state.cells.size());
        }
        if (matches == null && prepared == members.size()) capability = null;
    }

    private static boolean visible(HologramState.Cell cell, int view, int difference) {
        return HologramNativeDifference.visible(difference, cell, false)
            && MiaoVisonLiteRenderer.previewVisible(cell, Integer.MAX_VALUE, view, false, false);
    }

    /** Native descriptor spans apply to unchanged ranks; sparse overrides always win. */
    private BitSet nativeMatches(int view, int difference) {
        var bits = new BitSet();
        for (var entry : nativeView.index.variants.entrySet()) {
            var cell = nativeView.renderDescriptor(-1, entry.getKey());
            if (!matches(cell, options) || view >= 0 && !visible(cell, view, difference)) continue;
            var ranks = entry.getValue();
            for (int i = 0; i < ranks.ranges; i++)
                bits.set(ranks.starts[i], ranks.starts[i] + ranks.ends[i] - (i == 0 ? 0 : ranks.ends[i - 1]));
        }
        for (int rank : nativeView.draft.revision()
            .changedSince(null)) {
            var cell = descriptor(rank);
            bits.set(rank, matches(cell, options) && (view < 0 || visible(cell, view, difference)));
        }
        return bits;
    }

    /** The validated native document stores ranks in increasing Y; totals are indexed by band. */
    private void limitNativeLayer(BitSet bits, int y) {
        if (y == Integer.MAX_VALUE || bits.isEmpty()) return;
        int first = 0, count = 0;
        for (var entry : nativeView.index.layers.entrySet()) {
            if (entry.getKey() > y) continue;
            for (int n : entry.getValue()
                .values()) {
                if (entry.getKey() == y) count += n;
                else first += n;
            }
        }
        bits.clear(0, first);
        if (first + count < bits.length()) bits.clear(first + count, bits.length());
    }

    Result query(HologramState source, NBTTagCompound cap, String structureId, int layer, int view) {
        bind(source);
        if (view == 1 || !available() || !structure.equals(structureId) || cap == null) return Result.EMPTY;
        int difference = HologramNativeDifference.filter(source);
        if (recent != null && recent.is(cap, layer, view, difference)) return recent.value();
        if (other != null && other.is(cap, layer, view, difference)) return other.value();
        if (capability != cap) {
            if (!owns(cap)) return Result.EMPTY;
            capability = cap;
            options = materials(cap);
            matches = options.isEmpty() ? new BitSet() : declaration(cap, options);
            exact = matches != null && !matches.isEmpty();
            if (matches == null) {
                if (nativeView != null) matches = nativeMatches(-1, 0);
                else if (members.size() <= DIRECT_MEMBERS) {
                    matches = new BitSet();
                    for (int rank : members) if (matches(descriptor(rank), options)) matches.set(rank);
                } else if (postings != null && prepared == members.size()) {
                    matches = new BitSet();
                    for (var key : options) {
                        var ranks = postings.get(key);
                        if (ranks != null) ranks.include(matches);
                    }
                }
            }
        }
        if (matches == null) return Result.PREPARING;
        BitSet shown;
        if (!exact && nativeView != null && !matches.isEmpty()) {
            shown = nativeMatches(view, difference);
            limitNativeLayer(shown, layer);
        } else if (!exact && postings != null && prepared == members.size()) {
            shown = new BitSet();
            if (layer == Integer.MAX_VALUE) shown.or(matches);
            else {
                Ranks ranks = layers.get(layer);
                if (ranks != null) ranks.include(shown);
                shown.and(matches);
            }
            shown.and(view == 2 ? pendingRanks : visibleRanks);
            if (difference != 0) shown.and(differences[difference]);
        } else {
            shown = new BitSet();
            for (int i = matches.nextSetBit(0); i >= 0; i = matches.nextSetBit(i + 1)) {
                var cell = descriptor(i);
                if ((layer == Integer.MAX_VALUE || layer == layer(i, cell)) && visible(cell, view, difference))
                    shown.set(i);
            }
        }
        other = recent;
        recent = new Cached(cap, layer, view, difference, new Result(exact, true, matches, shown));
        return recent.value();
    }
}
