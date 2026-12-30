// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.util.Iterator;

import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;

import com.github.bsideup.jabel.Desugar;
import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;

import gregtech.api.GregTechAPI;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;

/** Observes native preview placements in memory without chunks, lifecycle events, ticks, or a renderer. */
final class HologramNativePreviewWorld extends HologramResourceWorld {

    @Desugar
    record Placement(int x, int y, int z, Block block, int meta, TileEntity tile) {}

    private static final int CHUNK_LIMIT = 30_000_000 >> 4;
    private final Thread owner = Thread.currentThread();
    private final Long2ObjectLinkedOpenHashMap<Placement> placements = new Long2ObjectLinkedOpenHashMap<>();
    private final Long2ObjectLinkedOpenHashMap<TileEntity> tiles = new Long2ObjectLinkedOpenHashMap<>();
    private final java.util.Map<Integer, Integer> hatchCounts = new java.util.LinkedHashMap<>();
    private long writeVersion, countedVersion = -1;
    private long contentHash;
    private final java.util.Map<Long, ItemStack> materials = new java.util.LinkedHashMap<>();
    private final java.util.Set<Long> selectedWrites = new java.util.LinkedHashSet<>();
    private ItemStack selected;
    private final long anchor;
    private final Block controllerBlock;
    private final int controllerMeta;
    private boolean recording = true;
    private boolean hintsOnly;
    private boolean rangeOnly;
    // The browser counts creation of the detached controller as the first world write.
    private boolean changed = true;

    private HologramNativePreviewWorld(TileEntity controller, Block block, int metadata) {
        super(block, metadata);
        anchor = CoordinatePacker.pack(controller.xCoord, controller.yCoord, controller.zCoord);
        controllerBlock = block;
        controllerMeta = metadata;
        tile = controller;
    }

    static HologramNativePreviewWorld open(TileEntity detached) {
        if (!(detached.getWorldObj() instanceof HologramResourceWorld source)
            || source instanceof HologramNativePreviewWorld
            || source.getTileEntity(detached.xCoord, detached.yCoord, detached.zCoord) != detached
            || !packable(detached.xCoord, detached.yCoord, detached.zCoord))
            throw new IllegalArgumentException("LOCAL_NATIVE_PREVIEW_REQUIRES_DETACHED_CONTROLLER");
        Block block = source.getBlock(detached.xCoord, detached.yCoord, detached.zCoord);
        int metadata = source.getBlockMetadata(detached.xCoord, detached.yCoord, detached.zCoord);
        GregTechAPI.addDummyWorld(HologramNativePreviewWorld.class);
        return create(() -> new HologramNativePreviewWorld(detached, block, metadata));
    }

    Iterator<Placement> placements() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("LOCAL_NATIVE_PREVIEW_SCOPE");
        // Iterate the finished footprint even when candidate queries call back into the world.
        freeze();
        return placements.values()
            .iterator();
    }

    void freeze() {
        if (Thread.currentThread() != owner) throw new IllegalStateException("LOCAL_NATIVE_PREVIEW_SCOPE");
        recording = false;
        selected = null;
        selectedWrites.clear();
    }

    boolean edit(boolean value) {
        if (Thread.currentThread() != owner) throw new IllegalStateException("LOCAL_NATIVE_PREVIEW_SCOPE");
        boolean previous = recording;
        recording = value;
        return previous;
    }

    /** Read-only iteration during generation; unlike the finished iterator, it does not freeze writes. */
    Iterator<Placement> currentPlacements() {
        return placements.values()
            .iterator();
    }

    void materialSelected(ItemStack stack, boolean simulate) {
        if (Thread.currentThread() != owner) throw new IllegalStateException("LOCAL_NATIVE_PREVIEW_SCOPE");
        // Finished native candidate queries may inspect the synthetic inventory without editing its snapshot.
        if (!recording) return;
        ItemStack copy = stack.copy();
        copy.stackSize = 1;
        if (simulate) {
            selected = copy;
            selectedWrites.clear();
        } else {
            // StructureLib pays after placement. Bind only writes made during that exact selected item
            // operation, rather than the last visited element (custom constructors need no visits).
            if (!rangeOnly && selected != null && ItemStack.areItemStacksEqual(selected, copy))
                for (long position : selectedWrites) materials.put(position, copy.copy());
            selected = null;
            selectedWrites.clear();
            writeVersion++;
        }
    }

    void rangeOnly(boolean value) {
        if (Thread.currentThread() != owner) throw new IllegalStateException("LOCAL_NATIVE_PREVIEW_SCOPE");
        rangeOnly = value;
        if (value) materials.clear();
    }

    int retainedMaterialCount() {
        return materials.size();
    }

    java.util.Map<Integer, Integer> installedHatches() {
        if (countedVersion != writeVersion) {
            hatchCounts.clear();
            // Only native tile positions participate, never the potentially 160k ordinary casing cells.
            for (TileEntity tile : tiles.values())
                if (tile instanceof gregtech.api.interfaces.tileentity.IGregTechTileEntity gt
                    && gt.getMetaTileEntity() instanceof gregtech.api.metatileentity.implementations.MTEHatch)
                    hatchCounts.merge(gt.getMetaTileID(), 1, Integer::sum);
            countedVersion = writeVersion;
        }
        return hatchCounts;
    }

    ItemStack materialAt(int x, int y, int z) {
        ItemStack value = materials.get(CoordinatePacker.pack(x, y, z));
        return value == null ? null : value.copy();
    }

    int recordedPlacementCount() {
        return placements.size();
    }

    boolean hasPlacement(int x, int y, int z) {
        return packable(x, y, z) && placements.containsKey(CoordinatePacker.pack(x, y, z));
    }

    /** Separate dummy worlds keep creative callbacks from replacing already selected survival blocks or hatches. */
    void retainOnlyAdditionalTo(HologramNativePreviewWorld primary) throws java.io.IOException {
        for (var it = placements.keySet()
            .iterator(); it.hasNext();) {
            if (primary.placements.containsKey(it.nextLong())) it.remove();
        }
        HologramBlueprintLimits.require(1L + primary.placements.size() + placements.size());
    }

    boolean takeChanged() {
        boolean result = changed;
        changed = false;
        return result;
    }

    long contentSignature() {
        return contentHash ^ (0x9e3779b97f4a7c15L * placements.size());
    }

    private static long signature(long position, Block block, int meta) {
        long value = position ^ (0x9e3779b97f4a7c15L * (1L + Block.getIdFromBlock(block)))
            ^ (0x632be59bd9b4e019L * meta);
        value ^= value >>> 30;
        value *= 0xbf58476d1ce4e5b9L;
        return value ^ value >>> 27;
    }

    @Override
    boolean previewChunkExists(int x, int z) {
        return x >= -CHUNK_LIMIT && x < CHUNK_LIMIT && z >= -CHUNK_LIMIT && z < CHUNK_LIMIT;
    }

    @Override
    public boolean blockExists(int x, int y, int z) {
        return y >= 0 && y < getHeight() && previewChunkExists(x >> 4, z >> 4);
    }

    @Override
    public boolean canBlockSeeTheSky(int x, int y, int z) {
        // BlockRenderer's detached preview keeps geometry outside its empty chunks and their height maps.
        return y >= 0;
    }

    @Override
    public boolean checkNoEntityCollision(AxisAlignedBB bounds, Entity excluded) {
        return true;
    }

    @Override
    public Block getBlock(int x, int y, int z) {
        if (!packable(x, y, z)) return Blocks.air;
        long position = CoordinatePacker.pack(x, y, z);
        if (position == anchor) return controllerBlock;
        Placement placement = placements.get(position);
        return placement == null ? Blocks.air : placement.block;
    }

    @Override
    public int getBlockMetadata(int x, int y, int z) {
        if (!packable(x, y, z)) return 0;
        long position = CoordinatePacker.pack(x, y, z);
        if (position == anchor) return controllerMeta;
        Placement placement = placements.get(position);
        return placement == null ? 0 : placement.meta;
    }

    @Override
    public TileEntity getTileEntity(int x, int y, int z) {
        if (!packable(x, y, z)) return null;
        long position = CoordinatePacker.pack(x, y, z);
        if (position == anchor) return tile;
        Placement placement = placements.get(position);
        return placement == null ? null : placement.tile;
    }

    void hintsOnly(boolean value) {
        hintsOnly = value;
    }

    @Override
    public boolean setBlock(int x, int y, int z, Block block, int metadata, int flags) {
        if (hintsOnly) return false;
        long position = writable(x, y, z);
        if (position == anchor) return false;
        Placement previous = placements.get(position);
        if (block == Blocks.air) {
            if (previous == null) return false;
            placements.remove(position);
            contentHash ^= signature(position, previous.block, previous.meta);
            tiles.remove(position);
            writeVersion++;
            materials.remove(position);
            selectedWrites.remove(position);
            changed = true;
            return true;
        }
        if (previous != null && previous.block == block && previous.meta == metadata) {
            if (selected != null && Block.getBlockFromItem(selected.getItem()) == block) selectedWrites.add(position);
            return true;
        }
        if (previous == null && placements.size() >= HologramBlueprintLimits.MAX_CELLS - 1)
            throw new IllegalStateException("LOCAL_NATIVE_PREVIEW_CELL_LIMIT");
        materials.remove(position);
        TileEntity next = block.hasTileEntity(metadata) ? block.createTileEntity(this, metadata) : null;
        put(position, x, y, z, block, metadata, next);
        return true;
    }

    @Override
    public boolean setBlockMetadataWithNotify(int x, int y, int z, int metadata, int flags) {
        if (hintsOnly) return false;
        long position = writable(x, y, z);
        Placement old = placements.get(position);
        if (old == null) return false;
        if (old.meta != metadata) put(position, x, y, z, old.block, metadata, old.tile);
        return true;
    }

    @Override
    public void setTileEntity(int x, int y, int z, TileEntity next) {
        if (hintsOnly) return;
        long position = writable(x, y, z);
        Placement old = placements.get(position);
        if (old != null && old.tile != next) put(position, x, y, z, old.block, old.meta, next);
    }

    @Override
    public void removeTileEntity(int x, int y, int z) {
        setTileEntity(x, y, z, null);
    }

    static boolean packable(int x, int y, int z) {
        // CoordinatePacker stores signed X/Z in 26 bits and signed Y in 12 bits.
        return x == (x << 6 >> 6) && y == (y << 20 >> 20) && z == (z << 6 >> 6);
    }

    private long writable(int x, int y, int z) {
        if (!recording || Thread.currentThread() != owner)
            throw new IllegalStateException("LOCAL_NATIVE_PREVIEW_SCOPE");
        if (!blockExists(x, y, z)) throw new IllegalStateException("LOCAL_NATIVE_PREVIEW_OUT_OF_BOUNDS");
        return CoordinatePacker.pack(x, y, z);
    }

    private void put(long position, int x, int y, int z, Block block, int metadata, TileEntity next) {
        if (next != null) {
            World current = next.getWorldObj();
            if (current != null && current != this)
                throw new IllegalStateException("LOCAL_NATIVE_PREVIEW_FOREIGN_TILE");
            next.setWorldObj(this);
            next.xCoord = x;
            next.yCoord = y;
            next.zCoord = z;
            next.blockMetadata = metadata;
        }
        Placement previous = placements.put(position, new Placement(x, y, z, block, metadata, next));
        if (previous != null) contentHash ^= signature(position, previous.block, previous.meta);
        contentHash ^= signature(position, block, metadata);
        if (next == null) tiles.remove(position);
        else tiles.put(position, next);
        writeVersion++;
        // Preserve identity only for the matching ItemBlock. Side-effect blocks have their own material.
        if (selected != null && Block.getBlockFromItem(selected.getItem()) == block) selectedWrites.add(position);
        else if (!materials.containsKey(position)) selectedWrites.remove(position);
        changed = true;
    }
}
