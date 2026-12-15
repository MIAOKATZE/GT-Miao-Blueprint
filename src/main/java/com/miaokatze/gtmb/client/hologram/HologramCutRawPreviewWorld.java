// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.function.BiConsumer;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.miaokatze.gtmb.hologram.HologramBlueprintOwnership;

import gregtech.api.GregTechAPI;

/** Local raw cut cells, never a registered dimension, ticking world, or wrapper around the live client world. */
final class HologramCutRawPreviewWorld extends HologramDetachedClientWorld {

    final it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap<Cell> cells = new it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap<>();
    private BiConsumer<Cell, Throwable> failure;
    private final it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap renderMetadata = new it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap();
    private boolean released;
    private boolean loadingTile;

    private HologramCutRawPreviewWorld(BiConsumer<Cell, Throwable> failure) {
        super("GTMB raw cut preview");
        this.failure = failure;
    }

    HologramCutRawPreviewWorld(NBTTagCompound entry, BiConsumer<Cell, Throwable> failure) {
        this(failure);
        NBTTagList rows = entry.getTagList("cells", 10);
        for (int i = 0; i < rows.tagCount(); i++) {
            Cell cell = new Cell(rows.getCompoundTagAt(i));
            add(cell);
        }
    }

    HologramCutRawPreviewWorld(HologramCutModel model, BiConsumer<Cell, Throwable> failure) {
        this(failure);
        for (int i = 0; i < model.cellCount(); i++) {
            int packed = model.position(i), layer = packed / model.sx;
            Cell cell = new Cell(model.appearance(i), packed % model.sx, layer / model.sz, layer % model.sz);
            add(cell);
        }
    }

    // Also used by detached native probes whose neighbor chains are wider than the clipboard protocol.
    static long key(int x, int y, int z) {
        return CoordinatePacker.pack(x, y, z);
    }

    private void add(Cell cell) {
        long id = key(cell.x, cell.y, cell.z);
        if (CoordinatePacker.unpackX(id) != cell.x || CoordinatePacker.unpackY(id) != cell.y
            || CoordinatePacker.unpackZ(id) != cell.z)
            throw new IllegalArgumentException("Cut coordinate outside native range");
        cells.put(id, cell);
    }

    Cell cell(int x, int y, int z) {
        var c = cells.get(key(x, y, z));
        return c != null && c.x == x && c.y == y && c.z == z ? c : null;
    }

    @Override
    public Block getBlock(int x, int y, int z) {
        Cell cell = cell(x, y, z);
        return cell == null || cell.block == null ? Blocks.air : cell.block;
    }

    @Override
    public int getBlockMetadata(int x, int y, int z) {
        Cell cell = cell(x, y, z);
        if (cell == null) return 0;
        return renderMetadata.isEmpty() ? cell.meta : renderMetadata.getOrDefault(key(x, y, z), cell.meta);
    }

    @Override
    public TileEntity getTileEntity(int x, int y, int z) {
        Cell cell = cell(x, y, z);
        // Neighbor invalidation during native decoding may only see completed
        // tiles, never start another decode or expose a half-loaded instance.
        if (loadingTile) return cell == null || cell.loading ? null : cell.tile;
        if (released || cell == null || cell.attempted || cell.loading) return cell == null ? null : cell.tile;
        if (cell.block == null || cell.block == Blocks.air) return null;
        if (HologramEnderStoragePreviewAdapter.isEnderStorageBlock(cell.block)) return null;
        if (cell.appearance != null) {
            int id = cell.appearance.machineId();
            if (id <= 0 || cell.block != GregTechAPI.sBlockMachines
                || id >= GregTechAPI.METATILEENTITIES.length
                || GregTechAPI.METATILEENTITIES[id] == null) return null;
        } else if (!cell.raw.hasKey("tile", 10)
            && !HologramBlueprintOwnership.hasEffectiveTileEntity(cell.block, cell.meta)) return null;
        cell.loading = true;
        loadingTile = true;
        try {
            if (cell.appearance == null) {
                cell.tile = HologramCutRawPreviewFactory.create(this, cell);
            } else {
                HologramCutModel.Appearance appearance = cell.appearance;
                NBTTagCompound visual = new NBTTagCompound();
                visual.setInteger("color", appearance.color());
                visual.setInteger("connections", appearance.connections());
                cell.tile = HologramNativeTiles.createGtVisual(
                    cell.block,
                    cell.meta,
                    appearance.machineId(),
                    appearance.facing(),
                    visual,
                    this,
                    x,
                    y,
                    z);
            }
            if (cell.tile == null) throw new IllegalStateException("Native tile factory returned null");
        } catch (Throwable invalid) {
            if (invalid instanceof VirtualMachineError) throw (VirtualMachineError) invalid;
            if (invalid instanceof ThreadDeath) throw (ThreadDeath) invalid;
            if (cell.tile != null) cell.tile.setWorldObj(null);
            cell.tile = null;
            failure.accept(cell, invalid);
        } finally {
            loadingTile = false;
            cell.loading = false;
            cell.attempted = true;
        }
        return cell.tile;
    }

    @Override
    public boolean blockExists(int x, int y, int z) {
        return cell(x, y, z) != null;
    }

    @Override
    public boolean isAirBlock(int x, int y, int z) {
        return getBlock(x, y, z) == Blocks.air;
    }

    @Override
    public BiomeGenBase getBiomeGenForCoords(int x, int z) {
        return BiomeGenBase.plains;
    }

    @Override
    public int getLightBrightnessForSkyBlocks(int x, int y, int z, int minimum) {
        return 0xf000f0;
    }

    @Override
    public float getLightBrightness(int x, int y, int z) {
        return 1;
    }

    @Override
    public boolean isSideSolid(int x, int y, int z, ForgeDirection side, boolean fallback) {
        return getBlock(x, y, z).isSideSolid(this, x, y, z, side);
    }

    @Override
    public boolean setBlockMetadataWithNotify(int x, int y, int z, int meta, int flags) {
        // Native cover renderers may temporarily impersonate their skin's metadata. This is a disposable overlay.
        if (flags != 4 || !blockExists(x, y, z)) return false;
        renderMetadata.put(key(x, y, z), meta);
        return true;
    }

    @Override
    public void addTileEntity(TileEntity tile) {}

    @Override
    public void func_147448_a(java.util.Collection<TileEntity> tiles) {}

    void endRender() {
        renderMetadata.clear();
    }

    void release() {
        released = true;
        // invalidate/onChunkUnload dispatch native lifecycle callbacks. None ran on admission, none run on disposal.
        for (Cell cell : cells.values()) {
            if (cell.tile != null) cell.tile.setWorldObj(null);
            cell.tile = null;
        }
        cells.clear();
        renderMetadata.clear();
        failure = (cell, error) -> {};
    }

    static final class Cell {

        final NBTTagCompound raw;
        final int x, y, z, meta;
        final Block block;
        final HologramCutModel.Appearance appearance;
        TileEntity tile;
        NBTTagCompound factoryPayload;
        NBTTagList partReaderInputs;
        String nativeClass = "", factoryPayloadKind = "";
        int nativeReaderCalls;
        boolean nativeReaderCompleted;
        boolean attempted, loading, staticFailed, dynamicFailed;

        Cell(NBTTagCompound row) {
            raw = (NBTTagCompound) row.copy();
            x = raw.getInteger("x");
            y = raw.getInteger("y");
            z = raw.getInteger("z");
            meta = raw.getInteger("meta");
            block = Block.getBlockFromName(raw.getString("block"));
            appearance = null;
        }

        Cell(HologramCutModel.Appearance appearance, int x, int y, int z) {
            this.appearance = appearance;
            this.x = x;
            this.y = y;
            this.z = z;
            block = appearance.block();
            meta = appearance.meta();
            raw = null;
        }

        String blockKey() {
            return appearance == null ? raw.getString("block") : appearance.key();
        }
    }
}
