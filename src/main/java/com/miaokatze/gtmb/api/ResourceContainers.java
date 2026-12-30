// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.api;

import java.io.IOException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.fluids.Fluid;
import net.minecraftforge.fluids.FluidRegistry;
import net.minecraftforge.fluids.FluidStack;

/** Pure codecs for complete retained fluid-container subtrees. No codec receives a world, inventory or session. */
public final class ResourceContainers {

    private static final int MAX_SLOTS = 512;
    private static final Map<String, FluidCodec> CODECS = new LinkedHashMap<>();
    private static final Map<String, RootCodec> ROOT_CODECS = new LinkedHashMap<>();
    private static long generation;

    private ResourceContainers() {}

    /** Selected native payload identity and location within it; all NBT access returns independent copies. */
    public static final class Context {

        public final String nativeTileId, rootKey, path, name;
        public final int machineId;
        public final boolean fluidContext;
        private final NBTTagCompound container;

        public Context(String nativeTileId, int machineId, String rootKey, String path, String name,
            boolean fluidContext, NBTTagCompound container) {
            if (container == null || nativeTileId == null || rootKey == null || path == null || name == null)
                throw new IllegalArgumentException("complete resource context required");
            this.nativeTileId = nativeTileId;
            this.machineId = machineId;
            this.rootKey = rootKey;
            this.path = path;
            this.name = name;
            this.fluidContext = fluidContext;
            this.container = (NBTTagCompound) container.copy();
        }

        public NBTTagCompound container() {
            return (NBTTagCompound) container.copy();
        }
    }

    /** Physical quantity is a long, independently of FluidStack's integer display amount. */
    public static final class FluidAmount {

        public final long amount;
        private final FluidStack identity;

        public FluidAmount(FluidStack identity, long amount) {
            if (identity == null || identity.getFluid() == null
                || amount < 0
                || FluidRegistry.getFluid(
                    identity.getFluid()
                        .getName())
                    != identity.getFluid())
                throw new IllegalArgumentException("fluid identity and nonnegative quantity required");
            this.identity = identity.copy();
            this.identity.amount = 1;
            this.amount = amount;
        }

        public FluidStack identity() {
            return identity.copy();
        }
    }

    public interface FluidCodec {

        /**
         * Return null when this schema does not apply. A non-null list claims the complete subtree, including empty
         * slots: validate every key/type and reject unknown or unpriced data with IOException. Inputs are disposable;
         * callbacks must not access worlds, mutate live storage, tick devices, perform I/O or authorize placement.
         */
        List<FluidAmount> decode(Context context) throws IOException;
    }

    /** Complete source payload and its selected root fields. No world or inventory access is supplied. */
    public static final class RootContext {

        public final String nativeTileId;
        public final int machineId;
        public final Set<String> selectedRoots;
        private final NBTTagCompound root;
        private final Set<Set<String>> groups = new LinkedHashSet<>();

        private RootContext(NBTTagCompound root, Set<String> selectedRoots) {
            this.root = (NBTTagCompound) root.copy();
            nativeTileId = root.getString("id");
            machineId = root.hasKey("mID", 99) ? root.getInteger("mID") : -1;
            this.selectedRoots = Collections.unmodifiableSet(new LinkedHashSet<>(selectedRoots));
        }

        public NBTTagCompound root() {
            return (NBTTagCompound) root.copy();
        }

        /**
         * Check before decoding an atomic group. Absent optional fields do not need selection. False means the
         * complete group is unselected; a partially selected group is rejected instead of losing its identity/tag.
         */
        public boolean selectedGroup(String... roots) throws IOException {
            Set<String> group = new LinkedHashSet<>(java.util.Arrays.asList(roots));
            groups.add(group);
            return ResourceContainers.selectedGroup(root, selectedRoots, group);
        }
    }

    /**
     * One atomic root-field group and its retained-content bill. Items are physical retained contents, not free
     * templates: native component payment covers them only when the adapter explicitly includes inventory drops.
     */
    public static final class RootClaim {

        public final Set<String> roots;
        /** Exact EU, using the existing blueprint resource Plan unit. */
        public final BigInteger energy;
        private final List<ItemStack> items;
        private final List<FluidAmount> fluids;

        public RootClaim(Iterable<String> roots, List<ItemStack> items, List<FluidAmount> fluids, BigInteger energy) {
            if (roots == null || items == null || fluids == null || energy == null || energy.signum() < 0)
                throw new IllegalArgumentException("Complete root resource group and nonnegative bill required");
            Set<String> names = new LinkedHashSet<>();
            for (String key : roots) {
                if (key == null || key.isEmpty() || key.length() > 256 || !names.add(key))
                    throw new IllegalArgumentException("Invalid or duplicate claimed root field");
            }
            if (names.isEmpty() || names.size() > MAX_SLOTS || items.size() > MAX_SLOTS || fluids.size() > MAX_SLOTS)
                throw new IllegalArgumentException("Root resource group exceeds capacity");
            this.roots = Collections.unmodifiableSet(names);
            this.items = new ArrayList<>();
            for (ItemStack item : items) {
                if (item == null || item.getItem() == null
                    || item.stackSize <= 0
                    || item.getItemDamage() < 0
                    || Item.getItemById(Item.getIdFromItem(item.getItem())) != item.getItem())
                    throw new IllegalArgumentException(
                        "Root resource item requires a registered identity and positive count");
                this.items.add(item.copy());
            }
            this.fluids = new ArrayList<>();
            for (FluidAmount fluid : fluids) {
                if (fluid == null) throw new IllegalArgumentException("Root resource fluid is null");
                this.fluids.add(new FluidAmount(fluid.identity(), fluid.amount));
            }
            this.energy = energy;
        }

        public List<ItemStack> items() {
            List<ItemStack> copy = new ArrayList<>();
            for (ItemStack item : items) copy.add(item.copy());
            return Collections.unmodifiableList(copy);
        }

        public List<FluidAmount> fluids() {
            return Collections.unmodifiableList(fluids);
        }
    }

    public interface RootCodec {

        /**
         * Match an exact reviewed native schema before reading its root. Return null for unrelated/unselected
         * groups. Declare the group with selectedGroup before decoding quantities, including when unselected. A
         * claim owns every named root subtree completely, including configuration fields inside it:
         * validate all types, quantities and fields, or throw IOException. decodeRoots never falls back after a
         * rejection; declaration-only review does not approve resources.
         */
        RootClaim decode(RootContext context) throws IOException;
    }

    /** Additive root-group codec; shares the existing registration catalog and material-cache generation. */
    public static GTMBExtensions.Registration registerRoot(String id, RootCodec codec) {
        if (codec == null) throw new IllegalArgumentException("codec");
        return GTMBExtensions.install(id, "resource-root-group", () -> {
            synchronized (CODECS) {
                ROOT_CODECS.put(id, codec);
                generation++;
            }
            return () -> {
                synchronized (CODECS) {
                    if (ROOT_CODECS.remove(id, codec)) generation++;
                }
            };
        });
    }

    /** Field-group closure only; full schema/quantity approval remains the resource planner's responsibility. */
    public static void validateSelection(NBTTagCompound root, Set<String> selectedRoots) throws IOException {
        if (root == null || selectedRoots == null) throw new IllegalArgumentException("root and selection required");
        for (Set<String> group : declaredGroups(root)) selectedGroup(root, selectedRoots, group);
    }

    /** Read-only, root-isolated review must retain every present companion of the requested atomic group. */
    public static Set<String> resourceCompanions(NBTTagCompound root, String rootKey) {
        if (root == null || rootKey == null) throw new IllegalArgumentException("root and requested field required");
        Set<String> result = new LinkedHashSet<>();
        for (Set<String> group : declaredGroups(root)) if (group.contains(rootKey)) result.addAll(group);
        return Collections.unmodifiableSet(result);
    }

    private static Set<Set<String>> declaredGroups(NBTTagCompound root) {
        List<RootCodec> codecs;
        synchronized (CODECS) {
            if (ROOT_CODECS.isEmpty()) return Collections.emptySet();
            codecs = new ArrayList<>(ROOT_CODECS.values());
        }
        RootContext context = new RootContext(root, Collections.emptySet());
        for (RootCodec codec : codecs) {
            try {
                RootClaim claim = codec.decode(context);
                if (claim != null) context.groups.add(claim.roots);
            } catch (IOException | RuntimeException | LinkageError rejectedSchema) {
                // Inspection must still expose removal controls for malformed native data. Groups declared before
                // decoding remain available; decodeRoots separately preserves every actual resource rejection.
            }
        }
        return context.groups;
    }

    private static boolean selectedGroup(NBTTagCompound root, Set<String> selectedRoots, Set<String> group)
        throws IOException {
        int present = 0, selected = 0;
        for (String key : group) if (root.hasKey(key)) {
            present++;
            if (selectedRoots.contains(key)) selected++;
        }
        if (selected != 0 && selected != present)
            throw new IOException("Root resource field selection is incomplete: " + group);
        return selected != 0;
    }

    /** Plan a payload whose remaining root fields have already been selected. */
    public static List<RootClaim> decodeRoots(NBTTagCompound root) throws IOException {
        if (root == null) throw new IllegalArgumentException("root required");
        synchronized (CODECS) {
            if (ROOT_CODECS.isEmpty()) return Collections.emptyList();
        }
        Set<String> selected = new LinkedHashSet<>();
        for (Object key : root.func_150296_c()) selected.add((String) key);
        return decodeRoots(root, selected);
    }

    public static List<RootClaim> decodeRoots(NBTTagCompound root, Set<String> selectedRoots) throws IOException {
        if (root == null || selectedRoots == null) throw new IllegalArgumentException("root and selection required");
        Map<String, RootCodec> entries;
        synchronized (CODECS) {
            if (ROOT_CODECS.isEmpty()) return Collections.emptyList();
            entries = new LinkedHashMap<>(ROOT_CODECS);
        }
        RootContext context = new RootContext(root, selectedRoots);
        List<RootClaim> result = new ArrayList<>();
        Set<String> claimed = new LinkedHashSet<>();
        for (Map.Entry<String, RootCodec> entry : entries.entrySet()) {
            try {
                RootClaim claim = entry.getValue()
                    .decode(context);
                if (claim == null || !context.selectedGroup(claim.roots.toArray(new String[0]))) continue;
                // Absent optional names are reserved too: two selected groups must never disagree about an
                // optional field's owner when that field appears in another valid payload of the same schema.
                for (String key : claim.roots)
                    if (!claimed.add(key)) throw new IOException("Overlapping root resource claim: " + key);
                result.add(claim);
            } catch (IOException | RuntimeException | LinkageError failure) {
                throw new IOException("Root resource codec rejected: " + entry.getKey(), failure);
            }
        }
        return Collections.unmodifiableList(result);
    }

    /** Register a trusted codec in declaration order. Closing its handle invalidates cached material plans. */
    public static GTMBExtensions.Registration register(String id, FluidCodec codec) {
        if (codec == null) throw new IllegalArgumentException("codec");
        return GTMBExtensions.install(id, "resource-fluid-container", () -> {
            synchronized (CODECS) {
                CODECS.put(id, codec);
                generation++;
            }
            return () -> {
                synchronized (CODECS) {
                    if (CODECS.remove(id, codec)) generation++;
                }
            };
        });
    }

    /** Include in any cache key whose result depends on registered resource codecs. */
    public static long generation() {
        synchronized (CODECS) {
            return generation;
        }
    }

    /** Avoid allocating callback context for unrelated ordinary NBT when no extension is installed. */
    public static boolean hasCodecs() {
        synchronized (CODECS) {
            return !CODECS.isEmpty();
        }
    }

    /** Production inspection entry point; a null result leaves the ordinary strict resource inspector in charge. */
    public static List<FluidAmount> decode(Context context) throws IOException {
        Map<String, FluidCodec> entries;
        synchronized (CODECS) {
            entries = new LinkedHashMap<>(CODECS);
        }
        for (Map.Entry<String, FluidCodec> entry : entries.entrySet()) {
            try {
                List<FluidAmount> result = entry.getValue()
                    .decode(context);
                if (result != null) return checked(result);
            } catch (IOException | RuntimeException | LinkageError failure) {
                throw new IOException(
                    "Resource container codec rejected " + context.path + ": " + entry.getKey(),
                    failure);
            }
        }
        if (context.nativeTileId.equals("blockReservoirTileEntity") && context.path.equals(context.rootKey)
            && (context.name.equals("tank") || context.name.equals("regenTank"))) {
            NBTTagCompound row = context.container;
            if (!row.hasKey("FluidName", 8) || !row.getString("FluidName")
                .equals("water")
                || !row.hasKey("Amount", 3)
                || row.getInteger("Amount") > 2000
                || context.name.equals("regenTank") && row.hasKey("Tag"))
                throw invalid("malformed native EnderIO reservoir water tank");
            FluidAmount water = fluidRecord(row);
            return checked(Collections.singletonList(water));
        }
        String name = context.name.toLowerCase(java.util.Locale.ROOT);
        if (context.fluidContext || name.contains("fluid") || name.contains("tank")) {
            for (Object key : context.container.func_150296_c())
                if (((String) key).startsWith("#")) return numberedFluidSlots(context.container);
        }
        return null;
    }

    /**
     * Exact native numbered-slot codec, reusable by registered adapters regardless of their container's name.
     * Accepts contiguous #0..#N slots containing empty compounds, Forge FluidStack records, or AEFluidStack records
     * written with Count=0 and the real long Cnt. Unknown fields, mixed quantity formats and malformed slots fail.
     * This method reads only; it never rewrites the retained payload or treats a configuration sample as free fluid.
     */
    public static List<FluidAmount> numberedFluidSlots(NBTTagCompound container) throws IOException {
        if (container == null) throw invalid("missing numbered fluid container");
        int count = container.func_150296_c()
            .size();
        if (count > MAX_SLOTS) throw invalid("too many numbered fluid slots");
        for (Object raw : container.func_150296_c()) {
            String key = (String) raw;
            if (!key.matches("#(?:0|[1-9][0-9]{0,2})")) throw invalid("unknown numbered fluid slot " + key);
            int index = Integer.parseInt(key.substring(1));
            if (index >= count || !container.hasKey(key, 10)) throw invalid("noncontiguous or malformed slot " + key);
        }
        List<FluidAmount> result = new ArrayList<>();
        for (int index = 0; index < count; index++) {
            NBTTagCompound row = container.getCompoundTag("#" + index);
            if (row.hasNoTags()) continue;
            result.add(fluidRecord(row));
        }
        return checked(result);
    }

    /**
     * Native split storage: the scalar owns the physical long quantity; the sibling is only the type lock.
     * An omitted scalar means native zero. The complete Forge identity record is checked, including unknown fields,
     * but its display Amount is never charged a second time. No field outside this declared pair is claimed.
     */
    public static FluidAmount splitFluidAmount(NBTTagCompound container, String quantityKey, String identityKey,
        boolean stringIdentity) throws IOException {
        if (container.hasKey(quantityKey) && !container.hasKey(quantityKey, 4))
            throw invalid(quantityKey + " must be a long");
        long amount = container.getLong(quantityKey);
        if (amount < 0) throw invalid(quantityKey + " is negative");
        if (!container.hasKey(identityKey)) {
            if (amount != 0) throw invalid(quantityKey + " has no fluid identity");
            return null;
        }
        FluidStack identity;
        if (stringIdentity) {
            if (!container.hasKey(identityKey, 8)) throw invalid(identityKey + " must be a registry string");
            Fluid fluid = FluidRegistry.getFluid(container.getString(identityKey));
            if (fluid == null) throw invalid(identityKey + " is not registered");
            identity = new FluidStack(fluid, 1);
        } else {
            if (!container.hasKey(identityKey, 10)) throw invalid(identityKey + " must be a Forge fluid record");
            NBTTagCompound record = container.getCompoundTag(identityKey);
            if (!record.hasKey("Amount", 3) || record.hasKey("Cnt"))
                throw invalid(identityKey + " must contain the native Forge display Amount");
            identity = fluidRecord(record).identity();
        }
        return new FluidAmount(identity, amount);
    }

    private static FluidAmount fluidRecord(NBTTagCompound row) throws IOException {
        if (!row.hasKey("FluidName", 8)) throw invalid("fluid name must be a registered string");
        Fluid fluid = FluidRegistry.getFluid(row.getString("FluidName"));
        if (fluid == null) throw invalid("fluid is not registered");
        boolean ae = row.hasKey("Cnt");
        for (Object raw : row.func_150296_c()) {
            String key = (String) raw;
            boolean known = "FluidName".equals(key)
                || (ae
                    ? "Count".equals(key) || "Cnt".equals(key)
                        || "Req".equals(key)
                        || "Craft".equals(key)
                        || "ReqMade".equals(key)
                        || "UsedPercent".equals(key)
                        || "tag".equals(key)
                    : "Amount".equals(key) || "Tag".equals(key));
            if (!known) throw invalid("unknown fluid record field " + key);
        }
        long amount;
        String tagKey;
        if (ae) {
            if (!row.hasKey("Count", 1) || row.getByte("Count") != 0
                || !row.hasKey("Cnt", 4)
                || !row.hasKey("Req", 4)
                || row.getLong("Req") < 0
                || !row.hasKey("Craft", 1)
                || row.getByte("Craft") < 0
                || row.getByte("Craft") > 1) throw invalid("malformed AE long fluid quantity or request metadata");
            if (row.hasKey("ReqMade") && (!row.hasKey("ReqMade", 4) || row.getLong("ReqMade") < 0))
                throw invalid("malformed AE requested-craft quantity");
            if (row.hasKey("UsedPercent")
                && (!row.hasKey("UsedPercent", 5) || !Float.isFinite(row.getFloat("UsedPercent"))
                    || row.getFloat("UsedPercent") < 0))
                throw invalid("malformed AE fluid usage metadata");
            amount = row.getLong("Cnt");
            tagKey = "tag";
        } else {
            if (!row.hasKey("Amount", 3)) throw invalid("Forge fluid amount must be an integer");
            amount = row.getInteger("Amount");
            tagKey = "Tag";
        }
        if (amount < 0) throw invalid("negative physical fluid quantity");
        if (row.hasKey(tagKey) && !row.hasKey(tagKey, 10)) throw invalid("fluid tag must be a compound");
        FluidStack identity = new FluidStack(fluid, 1);
        if (row.hasKey(tagKey, 10)) identity.tag = (NBTTagCompound) row.getCompoundTag(tagKey)
            .copy();
        return new FluidAmount(identity, amount);
    }

    private static List<FluidAmount> checked(List<FluidAmount> result) throws IOException {
        if (result.size() > MAX_SLOTS) throw invalid("too many decoded fluid slots");
        for (FluidAmount fluid : result) if (fluid == null) throw invalid("codec returned a null fluid record");
        return Collections.unmodifiableList(new ArrayList<>(result));
    }

    private static IOException invalid(String reason) {
        return new IOException("Invalid native fluid container: " + reason);
    }
}
