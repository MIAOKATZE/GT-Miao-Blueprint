// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.HashMap;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;
import net.minecraft.world.biome.BiomeGenBase;
import net.minecraftforge.common.util.ForgeDirection;

import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Cell;

/** Isolated, bounded render snapshot. Never exposes a live world or a live tile entity to renderers. */
final class HologramBlockAccess implements IBlockAccess {

    private HologramRegionCache.Lookup cells;
    private final boolean current;
    private final HologramNativeMesh.CellFilter neighborFilter;
    private final Map<String, TileEntity> tiles = new HashMap<>();
    private final Map<String, String> failures = new HashMap<>();
    private final java.util.Set<String> loaded = new java.util.HashSet<>();
    private final java.util.Set<String> topologyPrepared = new java.util.HashSet<>();
    private final Map<HologramRegionCache.Key, java.util.Set<String>> loadedSections = new HashMap<>();
    private boolean preparingTopology;
    private boolean loadingTile;
    private HologramRenderWorld renderWorld;
    private Block renderingBlock;
    private boolean layerFaces;

    void exposeLayerFaces() {
        layerFaces = true;
    }

    private int renderingX, renderingY, renderingZ, renderingMetadata;

    @FunctionalInterface
    interface AssemblyCells {

        Cell at(int x, int y, int z);
    }

    private World lightWorld;
    private int originX, originZ;
    private AssemblyCells assemblyCells;
    private boolean stationaryAssembly;

    void assemblyEnvironment(World world, int x, int z, AssemblyCells neighbors, boolean stationary) {
        stationaryAssembly = stationary;
        lightWorld = world;
        originX = x;
        originZ = z;
        assemblyCells = neighbors;
    }

    private Cell assemblyNeighbor(int x, int y, int z) {
        return assemblyCells == null || y < 0 || y >= 256 ? null : assemblyCells.at(originX + x, y, originZ + z);
    }

    private boolean naturalNeighbor(int x, int y, int z) {
        return stationaryAssembly && lightWorld != null
            && y >= 0
            && y < 256
            && !HologramAssemblyMask.hidden(originX + x, y, originZ + z);
    }

    private boolean neighborRead;
    private int neighborX, neighborY, neighborZ;
    private HologramState.Cell neighbor;

    HologramBlockAccess(HologramState state) {
        this(state, false);
    }

    HologramBlockAccess(HologramState state, boolean current) {
        this.current = current;
        neighborFilter = null;
        cells = state.regions::at;
    }

    /** Native geometry supplies descriptor identity independently of the queried position. */
    HologramBlockAccess(HologramRenderGeometry geometry, boolean current) {
        this(geometry, current, null);
    }

    HologramBlockAccess(HologramRenderGeometry geometry, boolean current,
        HologramNativeMesh.CellFilter neighborFilter) {
        this.current = current;
        this.neighborFilter = neighborFilter;
        cells = lookup(geometry);
    }

    private HologramRegionCache.Lookup lookup(HologramRenderGeometry geometry) {
        return neighborFilter == null ? geometry::at : (x, y, z) -> geometry.at(x, y, z, neighborFilter);
    }

    private static String key(int x, int y, int z) {
        return x + ":" + y + ":" + z;
    }

    /** Native RenderBlocks asks for the same coordinate whose block and metadata were already selected. */
    void bindBlock(int x, int y, int z, Block block, int metadata) {
        renderingX = x;
        renderingY = y;
        renderingZ = z;
        renderingBlock = block;
        renderingMetadata = metadata;
    }

    void releaseBlock() {
        renderingBlock = null;
        neighborRead = false;
        neighbor = null;
    }

    private boolean isRendering(int x, int y, int z) {
        return renderingBlock != null && x == renderingX && y == renderingY && z == renderingZ;
    }

    private HologramState.Cell neighborAt(int x, int y, int z) {
        if (renderingBlock == null) return cells.at(x, y, z);
        // Connected textures can read a neighbor's block and then its metadata at the same position.
        if (neighborRead && x == neighborX && y == neighborY && z == neighborZ) return neighbor;
        neighbor = cells.at(x, y, z);
        neighborX = x;
        neighborY = y;
        neighborZ = z;
        neighborRead = true;
        return neighbor;
    }

    public Block getBlock(int x, int y, int z) {
        if (isRendering(x, y, z)) return renderingBlock;
        HologramState.Cell cell = neighborAt(x, y, z);
        if (cell == null) {
            Cell adjacent = assemblyNeighbor(x, y, z);
            if (adjacent != null) return Block.getBlockById(adjacent.blockId());
            return naturalNeighbor(x, y, z) ? lightWorld.getBlock(originX + x, y, originZ + z) : Blocks.air;
        }
        Block block = cell.block(actual(cell));
        // Keep the vertical cap of each opaque layer available when the adjacent layer is hidden.
        if (layerFaces && renderingBlock != null
            && x == renderingX
            && z == renderingZ
            && y != renderingY
            && block != null
            && block.isOpaqueCube()
            && renderingBlock.isOpaqueCube()) return Blocks.air;
        return block == null ? Blocks.air : block;
    }

    public int getBlockMetadata(int x, int y, int z) {
        if (isRendering(x, y, z)) return renderingMetadata;
        HologramState.Cell cell = neighborAt(x, y, z);
        if (cell == null) {
            Cell adjacent = assemblyNeighbor(x, y, z);
            if (adjacent != null) return adjacent.meta();
            return naturalNeighbor(x, y, z) ? lightWorld.getBlockMetadata(originX + x, y, originZ + z) : 0;
        }
        return actual(cell) ? cell.meta : cell.wantMeta;
    }

    public TileEntity getTileEntity(int x, int y, int z) {
        String key = key(x, y, z);
        // Native NBT readers can invalidate all six neighbors. A connected picture
        // must not recursively deserialize the entire surface on the Java stack.
        // Only completed neighbors are visible during hydration; unvisited cells
        // remain eligible for their own later render request.
        if (loadingTile) return tiles.get(key);
        try {
            if (loaded.contains(key)) {
                TileEntity tile = tiles.get(key);
                if (tile != null) prepareTopology(key, tile);
                return tile;
            }
            loaded.add(key);
            loadedSections
                .computeIfAbsent(
                    new HologramRegionCache.Key(x >> 4, y >> 4, z >> 4),
                    unused -> new java.util.HashSet<>())
                .add(key);
            HologramState.Cell cell = cells.at(x, y, z);
            if (cell == null) return null;
            boolean actual = actual(cell);
            if (renderWorld == null) renderWorld = new HologramRenderWorld(this);
            TileEntity tile;
            loadingTile = true;
            try {
                tile = HologramNativeTiles.createVisual(cell, actual, renderWorld, x, y, z);
            } finally {
                loadingTile = false;
            }
            if (tile != null) {
                tiles.put(key, tile);
                prepareTopology(key, tile);
            }
            return tile;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            tiles.remove(key);
            topologyPrepared.remove(key);
            if (Boolean.getBoolean("gtmb.hologram.extendedCompatibilitySmoke")) unavailable.printStackTrace();
            Throwable cause = unavailable;
            while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
            failures.put(
                key,
                cause.getClass()
                    .getSimpleName() + ": "
                    + cause.getMessage());
            return null;
        }
    }

    /** Hydrate at most immediate neighbors, then prepare each cached tile when it is requested for rendering. */
    private void prepareTopology(String key, TileEntity tile) throws ReflectiveOperationException {
        if (preparingTopology || topologyPrepared.contains(key)) return;
        // Ordinary native hosts must remain independent of optional AE client class loading.
        String host = getBlock(tile.xCoord, tile.yCoord, tile.zCoord).getClass()
            .getName();
        boolean cable = host.equals("appeng.block.networking.BlockCableBus");
        if (host.equals("codechicken.multipart.BlockMultipart")) for (Object part : (java.util.List<?>) tile.getClass()
            .getMethod("jPartList")
            .invoke(tile))
            if (part.getClass()
                .getName()
                .equals("appeng.fmp.CableBusPart")) cable = true;
        if (cable) {
            preparingTopology = true;
            try {
                HologramAeNativeRender.prepareTopology(tile, this);
            } finally {
                preparingTopology = false;
            }
        }
        topologyPrepared.add(key);
    }

    String failure(int x, int y, int z) {
        return failures.getOrDefault(key(x, y, z), "");
    }

    boolean contains(int x, int y, int z) {
        return cells.at(x, y, z) != null || assemblyNeighbor(x, y, z) != null;
    }

    void close() {
        // Admission never runs validate/join; disposal must not dispatch removal/grid hooks either.
        for (TileEntity tile : tiles.values()) tile.setWorldObj(null);
        tiles.clear();
        loaded.clear();
        topologyPrepared.clear();
        failures.clear();
        loadedSections.clear();
        renderWorld = null;
    }

    void replaceGeometry(HologramRenderGeometry geometry, java.util.Set<HologramRegionCache.Key> dirty) {
        cells = lookup(geometry);
        for (HologramRegionCache.Key section : dirty) {
            java.util.Set<String> keys = loadedSections.remove(section);
            if (keys == null) continue;
            for (String position : keys) {
                TileEntity tile = tiles.remove(position);
                if (tile != null) tile.setWorldObj(null);
                loaded.remove(position);
                topologyPrepared.remove(position);
                failures.remove(position);
            }
        }
    }

    private boolean actual(HologramState.Cell cell) {
        return HologramNativeDifference.renderActual(cell, current);
    }

    public int getLightBrightnessForSkyBlocks(int x, int y, int z, int minimum) {
        if (lightWorld == null) return 0xf000f0;
        int wx = originX + x, wz = originZ + z;
        return HologramAssemblyMask.terrainLight(
            lightWorld.getLightBrightnessForSkyBlocks(wx, y, wz, minimum),
            wx,
            y,
            wz,
            minimum,
            getBlock(x, y, z).getUseNeighborBrightness());
    }

    public int isBlockProvidingPowerTo(int x, int y, int z, int side) {
        return 0;
    }

    public boolean isAirBlock(int x, int y, int z) {
        return getBlock(x, y, z) == Blocks.air;
    }

    public BiomeGenBase getBiomeGenForCoords(int x, int z) {
        return lightWorld == null ? BiomeGenBase.plains : lightWorld.getBiomeGenForCoords(originX + x, originZ + z);
    }

    float brightness(int x, int y, int z) {
        if (lightWorld == null) return 1;
        int packed = getLightBrightnessForSkyBlocks(x, y, z, 0);
        int level = Math.max((packed >>> 4) & 15, ((packed >>> 20) & 15) - lightWorld.skylightSubtracted);
        return lightWorld.provider.lightBrightnessTable[level];
    }

    public int getHeight() {
        return 256;
    }

    public boolean extendedLevelsInChunkCache() {
        return false;
    }

    public boolean isSideSolid(int x, int y, int z, ForgeDirection side, boolean fallback) {
        return getBlock(x, y, z).isSideSolid(this, x, y, z, side);
    }
}
