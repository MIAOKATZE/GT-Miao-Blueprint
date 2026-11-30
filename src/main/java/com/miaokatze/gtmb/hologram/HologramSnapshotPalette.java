// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagByteArray;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagIntArray;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;

/** Snapshot-only exact descriptors. References never contain or invoke game objects. */
public final class HologramSnapshotPalette {

    public static final int VERSION = 2;
    public static final int LEGACY_VERSION = 1;
    public static final String VERSION_KEY = "snapshotPaletteVersion";
    public static final String PALETTE_KEY = "snapshotPalette";
    public static final String REFERENCE_KEY = "snapshotDescriptor";
    public static final String POSITIONS_KEY = "snapshotPositions";
    public static final String REFERENCES_KEY = "snapshotDescriptors";
    private static final int MAX_DESCRIPTORS = 65536;
    private static final long MAX_DESCRIPTOR_BYTES = 16L * 1024 * 1024;
    private static final int RAW_BYTES = 128 * 1024 * 1024;
    private static final long NBT_BYTES = 512L * 1024 * 1024;

    private HologramSnapshotPalette() {}

    /** Wire provenance, rather than coincidentally equal legacy extension field names. */
    public static boolean isPacked(NBTTagCompound root) {
        return root instanceof Packed;
    }

    /** Borrow a sealed snapshot's data and give the caller an independent metadata root. */
    static NBTTagCompound rebindPackedMetadata(NBTTagCompound source) {
        if (!(source instanceof Packed)) throw new IllegalArgumentException("Expected a sealed packed snapshot");
        var result = new Packed();
        for (Object raw : source.func_150296_c()) {
            String key = (String) raw;
            result.setTag(key, source.getTag(key));
        }
        return result;
    }

    public static boolean metadataKey(String key) {
        return VERSION_KEY.equals(key) || PALETTE_KEY.equals(key)
            || POSITIONS_KEY.equals(key)
            || REFERENCES_KEY.equals(key);
    }

    public static boolean metadataKey(NBTTagCompound root, String key) {
        return VERSION_KEY.equals(key) || PALETTE_KEY.equals(key)
            || isCompact(root) && (POSITIONS_KEY.equals(key) || REFERENCES_KEY.equals(key));
    }

    public static boolean isCompact(NBTTagCompound root) {
        return isPacked(root) && root.getInteger(VERSION_KEY) == VERSION;
    }

    /** Captures validated arrays once. Descriptors are frozen owner data and must be treated read-only. */
    public static CompactSource compactSource(NBTTagCompound root) {
        if (!isCompact(root)) throw new IllegalArgumentException("Expected compact snapshot");
        return new CompactSource(root);
    }

    public static int cellCount(NBTTagCompound root) {
        return isCompact(root) ? root.getIntArray(REFERENCES_KEY).length
            : root.getTagList("cells", 10)
                .tagCount();
    }

    public static final class CompactSource {

        private final int[] positions, references;
        private final NBTTagList palette;
        private final int x, y, z;

        private CompactSource(NBTTagCompound root) {
            positions = root.getIntArray(POSITIONS_KEY);
            references = root.getIntArray(REFERENCES_KEY);
            palette = root.getTagList(PALETTE_KEY, 10);
            x = root.getInteger("x");
            y = root.getInteger("y");
            z = root.getInteger("z");
        }

        public int size() {
            return references.length;
        }

        public int descriptorCount() {
            return palette.tagCount();
        }

        public int descriptorIndex(int ordinal) {
            return references[ordinal];
        }

        public NBTTagCompound descriptorAt(int index) {
            return palette.getCompoundTagAt(index);
        }

        public NBTTagCompound descriptor(int ordinal) {
            return descriptorAt(descriptorIndex(ordinal));
        }

        public int dx(int ordinal) {
            return positions[ordinal * 3];
        }

        public int dy(int ordinal) {
            return positions[ordinal * 3 + 1];
        }

        public int dz(int ordinal) {
            return positions[ordinal * 3 + 2];
        }

        public int x(int ordinal) {
            return x + dx(ordinal);
        }

        public int y(int ordinal) {
            return y + dy(ordinal);
        }

        public int z(int ordinal) {
            return z + dz(ordinal);
        }

        /** Editing/export alone materializes the rich row; geometry reads the arrays and dictionary directly. */
        public NBTTagCompound row(int ordinal) {
            NBTTagCompound row = (NBTTagCompound) descriptor(ordinal).copy();
            row.setInteger("x", x(ordinal));
            row.setInteger("y", y(ordinal));
            row.setInteger("z", z(ordinal));
            row.setInteger("dx", dx(ordinal));
            row.setInteger("dy", dy(ordinal));
            row.setInteger("dz", dz(ordinal));
            return row;
        }
    }

    /** Owner-side primitive accumulation, with no per-cell position compounds. */
    static final class CompactBuilder {

        private final Packed root = new Packed();
        private final NBTTagList palette = new NBTTagList();
        private int[] positions, references;
        private final boolean growable;
        private int size;

        CompactBuilder(NBTTagCompound metadata, int capacity) {
            this(metadata, capacity, false);
        }

        CompactBuilder(NBTTagCompound metadata, int capacity, boolean growable) {
            if (!HologramBlueprintLimits.accepts(capacity)) throw new IllegalArgumentException("snapshot cell count");
            this.growable = growable;
            positions = new int[Math.multiplyExact(capacity, 3)];
            references = new int[capacity];
            for (Object name : metadata.func_150296_c()) {
                String key = (String) name;
                if (metadataKey(key) || "cells".equals(key))
                    throw new IllegalArgumentException("snapshot compact metadata collision");
                root.setTag(key, metadata.getTag(key));
            }
        }

        int addDescriptor(NBTTagCompound descriptor) {
            int index = palette.tagCount();
            palette.appendTag(descriptor);
            return index;
        }

        void add(int dx, int dy, int dz, int descriptor) {
            if (size == references.length) {
                if (!growable || !HologramBlueprintLimits.accepts((long) size + 1))
                    throw new IllegalStateException("snapshot cell count");
                int capacity = (int) Math.min(HologramBlueprintLimits.MAX_CELLS, Math.max(16L, size + size / 2L));
                references = Arrays.copyOf(references, capacity);
                positions = Arrays.copyOf(positions, Math.multiplyExact(capacity, 3));
            }
            positions[size * 3] = dx;
            positions[size * 3 + 1] = dy;
            positions[size * 3 + 2] = dz;
            references[size++] = descriptor;
        }

        void setReference(int ordinal, int descriptor) {
            if (ordinal < 0 || ordinal >= size) throw new IndexOutOfBoundsException();
            references[ordinal] = descriptor;
        }

        NBTTagCompound finish() {
            root.setInteger(VERSION_KEY, VERSION);
            root.setTag(PALETTE_KEY, palette);
            root.setIntArray(POSITIONS_KEY, size == references.length ? positions : Arrays.copyOf(positions, size * 3));
            root.setIntArray(REFERENCES_KEY, size == references.length ? references : Arrays.copyOf(references, size));
            return root;
        }
    }

    public static boolean coordinateKey(String key) {
        return "x".equals(key) || "y"
            .equals(key) || "z".equals(key) || "dx".equals(key) || "dy".equals(key) || "dz".equals(key);
    }

    /** The decoder has already validated every reference. Values are shared read-only by the client. */
    public static NBTTagCompound descriptor(NBTTagCompound root, NBTTagCompound row) {
        return isPacked(root) ? root.getTagList(PALETTE_KEY, 10)
            .getCompoundTagAt(row.getInteger(REFERENCE_KEY)) : row;
    }

    /** Frozen input remains intact for the owner's later baseline callback. Nested tags are only read. */
    static NBTTagCompound pack(NBTTagCompound source, BooleanSupplier current) throws IOException {
        return pack(source, current, MAX_DESCRIPTORS, MAX_DESCRIPTOR_BYTES);
    }

    static NBTTagCompound pack(NBTTagCompound source, BooleanSupplier current, int maxDescriptors, long dictionaryBytes)
        throws IOException {
        if (!source.hasKey("cells", 9) || source.getBoolean("partial")
            || "cellDelta".equals(source.getString("snapshotKind"))
            || source.getBoolean("areaSelectionOnly")
            || source.hasKey(VERSION_KEY)
            || source.hasKey(PALETTE_KEY)
            || source.hasKey(POSITIONS_KEY)
            || source.hasKey(REFERENCES_KEY)) return source;
        NBTTagList rows = source.getTagList("cells", 10);
        if (rows.tagCount() < 2 || rows.tagCount() > HologramBlueprintLimits.MAX_CELLS) return source;
        Packed result = new Packed();
        for (Object name : source.func_150296_c()) {
            String key = (String) name;
            if (!"cells".equals(key)) result.setTag(key, source.getTag(key));
        }
        Size logical = baseline(result, current);
        Map<NBTTagCompound, Integer> indices = new HashMap<>();
        List<Size> sizes = new ArrayList<>();
        NBTTagList palette = new NBTTagList(), positions = new NBTTagList();
        long retainedBytes = 0;
        for (int i = 0; i < rows.tagCount(); i++) {
            checkpoint(current);
            NBTTagCompound row = rows.getCompoundTagAt(i);
            if (row.hasKey(REFERENCE_KEY)) return source;
            NBTTagCompound descriptor = new NBTTagCompound(), position = new NBTTagCompound();
            for (Object name : row.func_150296_c()) {
                String key = (String) name;
                (coordinateKey(key) ? position : descriptor).setTag(key, row.getTag(key));
            }
            Integer index = indices.get(descriptor);
            if (index == null) {
                Size size = measure(descriptor, 2, current);
                if (indices.size() >= maxDescriptors || size.bytes > dictionaryBytes - retainedBytes) return source;
                index = indices.size();
                indices.put(descriptor, index);
                sizes.add(size);
                palette.appendTag(descriptor);
                retainedBytes += size.bytes;
            }
            Size positionSize = measure(position, 2, current);
            logical.add(sizes.get(index));
            logical.add(positionSize);
            logical.bytes--; // Merge the two compound payloads, retaining only one end marker/allocation.
            logical.tags--;
            logical.check(RAW_BYTES, NBT_BYTES);
            position.setInteger(REFERENCE_KEY, index);
            positions.appendTag(position);
        }
        result.setInteger(VERSION_KEY, LEGACY_VERSION);
        result.setTag(PALETTE_KEY, palette);
        result.setTag("cells", positions);
        // Unique or tiny rows need not pay an envelope/dictionary overhead.
        return 3 + measure(result, 0, current).bytes < logical.bytes ? result : source;
    }

    static NBTTagCompound admit(NBTTagCompound root, int rawLimit, long nbtLimit) throws IOException {
        Packed result = new Packed();
        for (Object name : root.func_150296_c()) {
            String key = (String) name;
            result.setTag(key, root.getTag(key));
        }
        validate(result, rawLimit, nbtLimit);
        return result;
    }

    public static void validate(NBTTagCompound root) throws IOException {
        if (isPacked(root)) validate(root, RAW_BYTES, NBT_BYTES);
    }

    private static void validate(NBTTagCompound root, int rawLimit, long nbtLimit) throws IOException {
        if (root.hasKey(VERSION_KEY, 3) && root.getInteger(VERSION_KEY) == VERSION) {
            validateCompact(root, rawLimit, nbtLimit, () -> true);
            return;
        }
        if (!root.hasKey(VERSION_KEY, 3) || root.getInteger(VERSION_KEY) != LEGACY_VERSION
            || !compoundList(root, PALETTE_KEY)
            || !compoundList(root, "cells")
            || root.getBoolean("partial")) throw new IOException("snapshot palette envelope");
        NBTTagList palette = root.getTagList(PALETTE_KEY, 10), rows = root.getTagList("cells", 10);
        if (palette.tagCount() > MAX_DESCRIPTORS || rows.tagCount() > HologramBlueprintLimits.MAX_CELLS)
            throw new IOException("snapshot palette count budget");
        List<Size> sizes = new ArrayList<>();
        long dictionaryBytes = 0;
        for (int i = 0; i < palette.tagCount(); i++) {
            NBTTagCompound descriptor = palette.getCompoundTagAt(i);
            for (Object key : descriptor.func_150296_c()) if (coordinateKey((String) key) || REFERENCE_KEY.equals(key))
                throw new IOException("snapshot palette descriptor field");
            Size size = measure(descriptor, 2, () -> true);
            dictionaryBytes += size.bytes;
            if (dictionaryBytes > MAX_DESCRIPTOR_BYTES) throw new IOException("snapshot palette dictionary budget");
            sizes.add(size);
        }
        NBTTagCompound metadata = new NBTTagCompound();
        for (Object name : root.func_150296_c()) {
            String key = (String) name;
            if (!metadataKey(root, key) && !"cells".equals(key)) metadata.setTag(key, root.getTag(key));
        }
        Size logical = baseline(metadata, () -> true);
        for (int i = 0; i < rows.tagCount(); i++) {
            NBTTagCompound row = rows.getCompoundTagAt(i);
            if (!row.hasKey(REFERENCE_KEY, 3)) throw new IOException("snapshot palette reference type");
            int index = row.getInteger(REFERENCE_KEY);
            if (index < 0 || index >= sizes.size()) throw new IOException("snapshot palette reference range");
            Size position = new Size(1, 1);
            for (Object name : row.func_150296_c()) {
                String key = (String) name;
                if (REFERENCE_KEY.equals(key)) continue;
                if (!coordinateKey(key)) throw new IOException("snapshot palette position field");
                position.add(measure(row.getTag(key), 3, () -> true));
                position.bytes += 1 + utf(key);
            }
            logical.add(sizes.get(index));
            logical.add(position);
            logical.bytes--;
            logical.tags--;
            logical.check(rawLimit, nbtLimit);
        }
        logical.check(rawLimit, nbtLimit);
    }

    static void validateCompact(NBTTagCompound root, int rawLimit, long nbtLimit, BooleanSupplier current)
        throws IOException {
        if (!compoundList(root, PALETTE_KEY) || !root.hasKey(POSITIONS_KEY, 11)
            || !root.hasKey(REFERENCES_KEY, 11)
            || root.hasKey("cells")
            || root.getBoolean("partial")) throw new IOException("snapshot compact envelope");
        for (String axis : new String[] { "x", "y", "z" })
            if (!root.hasKey(axis, 3)) throw new IOException("snapshot compact anchor type");
        CompactSource source = new CompactSource(root);
        if (!HologramBlueprintLimits.accepts(source.size()) || source.positions.length != 3L * source.size()
            || source.descriptorCount() > source.size()) throw new IOException("snapshot compact count budget");
        List<Size> sizes = new ArrayList<>();
        long dictionaryBytes = 0;
        for (int i = 0; i < source.descriptorCount(); i++) {
            checkpoint(current);
            NBTTagCompound descriptor = source.descriptorAt(i);
            for (Object name : descriptor.func_150296_c())
                if (coordinateKey((String) name) || REFERENCE_KEY.equals(name))
                    throw new IOException("snapshot compact descriptor field");
            Size size = measure(descriptor, 2, current);
            dictionaryBytes += size.bytes;
            if (dictionaryBytes > rawLimit) throw new IOException("snapshot compact dictionary budget");
            sizes.add(size);
        }
        NBTTagCompound metadata = new NBTTagCompound();
        for (Object name : root.func_150296_c()) {
            String key = (String) name;
            if (!metadataKey(key)) metadata.setTag(key, root.getTag(key));
        }
        Size logical = baseline(metadata, current);
        for (int i = 0; i < source.size(); i++) {
            checkpoint(current);
            int reference = source.descriptorIndex(i);
            if (reference < 0 || reference >= sizes.size()) throw new IOException("snapshot compact reference range");
            for (int axis = 0; axis < 3; axis++) {
                long absolute = (long) (axis == 0 ? source.x : axis == 1 ? source.y : source.z)
                    + source.positions[i * 3 + axis];
                if (absolute < Integer.MIN_VALUE || absolute > Integer.MAX_VALUE)
                    throw new IOException("snapshot compact coordinate range");
            }
            logical.add(sizes.get(reference));
            logical.bytes += 51; // Six named INT fields: x/y/z (8 bytes), dx/dy/dz (9 bytes).
            logical.tags += 6;
            logical.check(rawLimit, nbtLimit);
        }
        logical.check(rawLimit, nbtLimit);
    }

    private static boolean compoundList(NBTTagCompound root, String key) {
        if (!root.hasKey(key, 9)) return false;
        NBTTagList rows = (NBTTagList) root.getTag(key);
        return rows.tagCount() == 0 || rows.func_150303_d() == 10;
    }

    private static Size baseline(NBTTagCompound metadata, BooleanSupplier current) throws IOException {
        Size size = measure(metadata, 0, current);
        size.bytes += 3 + 1 + utf("cells") + 5; // Named root and named compound-list header.
        size.tags++; // The cells list itself; row compounds are counted below.
        return size;
    }

    private static Size measure(NBTBase value, int depth, BooleanSupplier current) throws IOException {
        checkpoint(current);
        if (depth > 512) throw new IOException("snapshot NBT depth");
        Size size = new Size(0, 1);
        switch (value.getId()) {
            case 1:
                size.bytes = 1;
                break;
            case 2:
                size.bytes = 2;
                break;
            case 3:
            case 5:
                size.bytes = 4;
                break;
            case 4:
            case 6:
                size.bytes = 8;
                break;
            case 7:
                size.bytes = 4L + ((NBTTagByteArray) value).func_150292_c().length;
                break;
            case 8:
                size.bytes = utf(((NBTTagString) value).func_150285_a_());
                break;
            case 9:
                NBTTagList list = (NBTTagList) value;
                size.bytes = 5;
                for (NBTBase entry : HologramBlueprintNbt.listEntries(list))
                    size.add(measure(entry, depth + 1, current));
                break;
            case 10:
                NBTTagCompound compound = (NBTTagCompound) value;
                size.bytes = 1;
                for (Object name : compound.func_150296_c()) {
                    String key = (String) name;
                    size.add(measure(compound.getTag(key), depth + 1, current));
                    size.bytes += 1 + utf(key);
                }
                break;
            case 11:
                size.bytes = 4L + 4L * ((NBTTagIntArray) value).func_150302_c().length;
                break;
            default:
                throw new IOException("snapshot NBT type");
        }
        return size;
    }

    /** Modified UTF matches DataOutput.writeUTF, including nulls and UTF-16 surrogate code units. */
    private static int utf(String value) throws IOException {
        int bytes = 0;
        for (int i = 0; i < value.length(); i++) {
            int c = value.charAt(i);
            bytes += c >= 1 && c <= 127 ? 1 : c > 2047 ? 3 : 2;
            if (bytes > 65535) throw new IOException("snapshot NBT UTF length");
        }
        return 2 + bytes;
    }

    private static void checkpoint(BooleanSupplier current) throws IOException {
        if (!current.getAsBoolean()) throw new java.io.InterruptedIOException("snapshot palette encoding retired");
    }

    private static final class Size {

        long bytes, tags;

        Size(long bytes, long tags) {
            this.bytes = bytes;
            this.tags = tags;
        }

        void add(Size value) {
            bytes += value.bytes;
            tags += value.tags;
        }

        void check(long raw, long tracked) throws IOException {
            // Forge 1.7 counts serialized bytes plus four bytes per allocated non-END tag.
            if (bytes > raw || bytes + 4 * tags > tracked) throw new IOException("snapshot logical byte budget");
        }
    }

    private static final class Packed extends NBTTagCompound {

        @Override
        public NBTTagCompound copy() {
            Packed result = new Packed();
            for (Object name : func_150296_c()) {
                String key = (String) name;
                result.setTag(key, getTag(key).copy());
            }
            return result;
        }
    }
}
