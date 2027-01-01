// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.LongHashMap;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.WorldProvider;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraft.world.chunk.storage.RegionFileCache;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraft.world.storage.ThreadedFileIOBase;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.world.ChunkDataEvent;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;

/** Direct section replacement deliberately bypasses Block.breakBlock, placement hooks, and inventory drops. */
final class HologramCutWorld {

    private HologramCutWorld() {}

    static Chunk loadedNativeChunk(WorldServer world, LongHashMap index, int x, int z) {
        Object value = index.getValueByKey(ChunkCoordIntPair.chunkXZ2Int(x, z));
        if (!(value instanceof Chunk chunk) || chunk.getClass() != Chunk.class
            || !chunk.isChunkLoaded
            || chunk.worldObj != world
            || chunk.xPosition != x
            || chunk.zPosition != z) return null;
        return chunk;
    }

    /** Original live objects are parked, never torn down, while Forge inspects a reversible installation. */
    static final class Edit {

        final WorldServer world;
        final int x, y, z;
        final NBTTagCompound before;
        final List<BlockSnapshot> snapshots = new ArrayList<>();
        private final List<TileEntity> originalTiles = new ArrayList<>();
        private final List<Boolean> originalLoaded = new ArrayList<>();
        private final Set<TileEntity> originalIdentities = Collections.newSetFromMap(new IdentityHashMap<>());
        private final List<TileEntity> candidates = new ArrayList<>();
        private final List<NBTTagCompound> candidateStates = new ArrayList<>();
        private final ChunkProviderServer provider;
        private final WorldProvider worldProvider;
        private final AnvilChunkLoader loader;
        private final LongHashMap loadedChunks;
        private final Map<Long, BoundChunk> originalChunks = new LinkedHashMap<>();
        private final List<BoundChunk> cellChunks = new ArrayList<>();
        private final List<Block> originalBlocks = new ArrayList<>();
        private final Map<BoundChunk, Map<Integer, ExtendedBlockStorage>> originalSections = new IdentityHashMap<>();
        private final Map<BoundChunk, Map<Integer, ExtendedBlockStorage>> stagedSections = new IdentityHashMap<>();
        private boolean staged;
        private NBTTagCompound stagedEntry;

        private static final class BoundChunk {

            final int x, z;
            final Chunk chunk;
            final ExtendedBlockStorage[] sections;
            final Map<ChunkPosition, TileEntity> tiles;

            BoundChunk(int x, int z, Chunk chunk) {
                this.x = x;
                this.z = z;
                this.chunk = chunk;
                sections = chunk.getBlockStorageArray();
                tiles = chunk.chunkTileEntityMap;
            }
        }

        private void verifyProvider() throws IOException {
            if (world.theChunkProviderServer != provider || world.provider != worldProvider
                || provider.worldObj != world
                || provider.currentChunkLoader != loader
                || provider.loadedChunkHashMap != loadedChunks) throw new IOException("剪切原区块提供器或存储已变化；暂存已保留");
        }

        private Chunk loadedChunk(int x, int z) {
            return loadedNativeChunk(world, loadedChunks, x, z);
        }

        private BoundChunk bindChunk(int x, int z) throws IOException {
            long key = ChunkCoordIntPair.chunkXZ2Int(x, z);
            BoundChunk known = originalChunks.get(key);
            if (known != null) return known;
            verifyProvider();
            Chunk chunk = loadedChunk(x, z);
            if (chunk == null) throw new IOException("剪切原区块未加载或不是可验证的原生区块；暂存已保留");
            BoundChunk bound = new BoundChunk(x, z, chunk);
            originalChunks.put(key, bound);
            return bound;
        }

        private void verifyChunkSlot(BoundChunk bound) throws IOException {
            Chunk now = loadedChunk(bound.x, bound.z);
            if (now != bound.chunk || now.getBlockStorageArray() != bound.sections
                || now.chunkTileEntityMap != bound.tiles) throw new IOException("剪切原区块或方块实体存储已变化；暂存已保留");
        }

        private void verifyBoundChunks(Map<BoundChunk, Map<Integer, ExtendedBlockStorage>> expected)
            throws IOException {
            // Bound owner-thread index only: these reads neither load a chunk nor call a mutable World override.
            verifyProvider();
            for (BoundChunk bound : originalChunks.values()) verifyChunkSlot(bound);
            for (Map.Entry<BoundChunk, Map<Integer, ExtendedBlockStorage>> chunk : expected.entrySet())
                for (Map.Entry<Integer, ExtendedBlockStorage> section : chunk.getValue()
                    .entrySet()) {
                        ExtendedBlockStorage now = chunk.getKey().sections[section.getKey()];
                        if (now != section.getValue() || now != null && now.getClass() != ExtendedBlockStorage.class)
                            throw new IOException("剪切原区段已变化；暂存已保留");
                    }
        }

        private static void rememberSection(Map<BoundChunk, Map<Integer, ExtendedBlockStorage>> expected,
            BoundChunk bound, int y) {
            Map<Integer, ExtendedBlockStorage> sections = expected
                .computeIfAbsent(bound, ignored -> new LinkedHashMap<>());
            if (!sections.containsKey(y)) sections.put(y, bound.sections[y]);
        }

        /**
         * The final transaction fence needs a direct, non-loading, owner-thread slot lookup. GTNH replaces
         * ChunkProviderServer's vanilla table with Hodgepodge's primitive map. Its server variant serves a stale
         * snapshot OFF thread; only the constructing thread reads its actual backing. Unknown overrides must not
         * run callbacks between the slot check and a live section write.
         */
        static void requireLiveIndex(LongHashMap index) throws IOException {
            if (index == null) throw new IOException("剪切区块索引不可用");
            Class<?> type = index.getClass();
            if (type == LongHashMap.class) return;
            String fast = "com.mitchej123.hodgepodge.util.FastUtilLongHashMap";
            Class<?> base = type.getName()
                .equals("com.mitchej123.hodgepodge.util.ServerThreadLongHashMap") ? type.getSuperclass() : type;
            if (!base.getName()
                .equals(fast)) throw new IOException("剪切无法验证当前区块索引：" + type.getName());
            try {
                java.lang.reflect.Field owner = base.getDeclaredField("ownerThread");
                owner.setAccessible(true);
                if (owner.get(index) != Thread.currentThread()) throw new IOException("剪切必须在区块索引所属线程执行；暂存已保留");
            } catch (ReflectiveOperationException | SecurityException unavailable) {
                throw new IOException("剪切无法确认区块索引所属线程；暂存已保留", unavailable);
            }
        }

        Edit(WorldServer world, NBTTagCompound shape, int x, int y, int z) throws IOException {
            HologramCutEntry.validate(shape);
            HologramCutEntry
                .bounds(x, y, z, shape.getInteger("sizeX"), shape.getInteger("sizeY"), shape.getInteger("sizeZ"));
            this.world = world;
            provider = world.theChunkProviderServer;
            worldProvider = world.provider;
            if (provider == null || worldProvider == null
                || !(provider.currentChunkLoader instanceof AnvilChunkLoader anvil))
                throw new IOException("剪切需要可验证存盘的原生 Anvil 世界");
            loader = anvil;
            loadedChunks = provider.loadedChunkHashMap;
            requireLiveIndex(loadedChunks);
            this.x = x;
            this.y = y;
            this.z = z;
            verifyProvider();
            // Existing explicit preparation only; all edit authority and staging checks below use loaded backing.
            HologramCutChunks.loadWithLightNeighbors(world, x, z, shape.getInteger("sizeX"), shape.getInteger("sizeZ"));
            verifyProvider();
            before = HologramCutEntry.directory(shape);
            before.setInteger("dimension", world.provider.dimensionId);
            before.setInteger("x", x);
            before.setInteger("y", y);
            before.setInteger("z", z);
            NBTTagList cells = new NBTTagList();
            NBTTagList selected = shape.getTagList("cells", 10);
            Set<TileEntity> loaded = Collections.newSetFromMap(new IdentityHashMap<>());
            for (Object tile : world.loadedTileEntityList) loaded.add((TileEntity) tile);
            int blocks = 0;
            for (int i = 0; i < selected.tagCount(); i++) {
                NBTTagCompound position = selected.getCompoundTagAt(i);
                int px = x + position.getInteger("x"), py = y + position.getInteger("y"),
                    pz = z + position.getInteger("z");
                BoundChunk bound = bindChunk(px >> 4, pz >> 4);
                cellChunks.add(bound);
                rememberSection(originalSections, bound, py >> 4);
                Block block = bound.chunk.getBlock(px & 15, py, pz & 15);
                int metadata = bound.chunk.getBlockMetadata(px & 15, py, pz & 15);
                TileEntity tile = bound.tiles.get(new ChunkPosition(px & 15, py, pz & 15));
                originalBlocks.add(block);
                boolean expectsTile = HologramFrameSupport.hasEffectiveTileEntity(block, metadata);
                if (expectsTile != (tile != null))
                    throw new IOException(expectsTile ? "原方块实体尚未完整加载，原方块与暂存已保留" : "原方块不应携带方块实体，原方块与暂存已保留");
                NBTTagCompound data = null;
                if (tile != null) {
                    data = new NBTTagCompound();
                    tile.writeToNBT(data);
                }
                NBTTagCompound cell = new NBTTagCompound();
                cell.setInteger("x", position.getInteger("x"));
                cell.setInteger("y", position.getInteger("y"));
                cell.setInteger("z", position.getInteger("z"));
                cell.setString("block", Block.blockRegistry.getNameForObject(block));
                cell.setInteger("meta", metadata);
                if (data != null) cell.setTag("tile", data.copy());
                cells.appendTag(cell);
                if (block != Blocks.air) blocks++;
                snapshots.add(new BlockSnapshot(world, px, py, pz, block, metadata, data));
                originalTiles.add(tile);
                if (tile != null) originalIdentities.add(tile);
                originalLoaded.add(tile != null && loaded.contains(tile));
            }
            before.setInteger("blocks", blocks);
            before.setTag("cells", cells);
            requireOriginalBacking();
        }

        void verifyOriginal() throws IOException {
            verifyParkedOriginal();
            requireOriginalBacking();
        }

        /** Synchronous cached proof after the last virtual transport or protection check. */
        void requireOriginalBacking() throws IOException {
            verifyBoundChunks(originalSections);
            verifyPhysical(before, originalTiles);
        }

        private void verifyParkedOriginal() throws IOException {
            NBTTagList cells = before.getTagList("cells", 10);
            for (int i = 0; i < originalTiles.size(); i++) {
                NBTTagCompound cell = cells.getCompoundTagAt(i);
                TileEntity tile = originalTiles.get(i);
                if (tile != null
                    && (tile.isInvalid() || tile.getWorldObj() != world
                        || tile.xCoord != x + cell.getInteger("x")
                        || tile.yCoord != y + cell.getInteger("y")
                        || tile.zCoord != z + cell.getInteger("z"))
                    || !sameNbt(tileState(tile), cell.hasKey("tile", 10) ? cell.getCompoundTag("tile") : null))
                    throw new IOException("保护回调改变了原方块实体内容，操作已停止");
            }
        }

        /** Cached vanilla objects only: no overridable World/provider query from here. */
        private void verifyPhysical(NBTTagCompound expected, List<TileEntity> tiles) throws IOException {
            NBTTagList cells = expected.getTagList("cells", 10);
            for (int i = 0; i < cells.tagCount(); i++) {
                NBTTagCompound cell = cells.getCompoundTagAt(i);
                int px = x + cell.getInteger("x"), py = y + cell.getInteger("y"), pz = z + cell.getInteger("z");
                BoundChunk bound = cellChunks.get(i);
                TileEntity tile = tiles.get(i);
                if (bound.chunk.getBlock(px & 15, py, pz & 15) != Block.getBlockFromName(cell.getString("block"))
                    || bound.chunk.getBlockMetadata(px & 15, py, pz & 15) != cell.getInteger("meta")
                    || bound.tiles.get(new ChunkPosition(px & 15, py, pz & 15)) != tile
                    || tile != null && (tile.xCoord != px || tile.yCoord != py || tile.zCoord != pz))
                    throw new IOException("保护回调改变了剪切原格或方块实体，操作已停止");
            }
        }

        @FunctionalInterface
        interface Fence {

            void require() throws IOException;
        }

        void stage(NBTTagCompound entry) throws IOException {
            stage(entry, () -> {}, () -> {});
        }

        /** Native readers run before installing anything; their callbacks cannot transfer staging authority. */
        void stage(NBTTagCompound entry, Fence fence, Fence pureFence) throws IOException {
            fence.require();
            verifyBoundChunks(originalSections);
            stagedEntry = HologramBwMaterialCompatibility.forRestoration(entry);
            NBTTagList cells = stagedEntry.getTagList("cells", 10);
            Block[] blocks = new Block[cells.tagCount()];
            Set<TileEntity> unique = Collections.newSetFromMap(new IdentityHashMap<>());
            for (int i = 0; i < cells.tagCount(); i++) {
                NBTTagCompound cell = cells.getCompoundTagAt(i);
                Block block = Block.getBlockFromName(cell.getString("block"));
                if (block == null) throw new IOException("原方块模组未加载");
                blocks[i] = block;
                int meta = cell.getInteger("meta");
                boolean hasTileTag = cell.hasKey("tile", 10);
                boolean expectsTile = HologramFrameSupport.hasEffectiveTileEntity(block, meta);
                if (expectsTile != hasTileTag)
                    throw new IOException(expectsTile ? "剪切记录缺少原始方块实体，原方块与暂存已保留" : "剪切记录为无方块实体方块携带了多余方块实体载荷，原方块与暂存已保留");
                TileEntity candidate = null;
                if (hasTileTag) {
                    NBTTagCompound payload = HologramCutEntry.relocatedTile(
                        cell,
                        x + cell.getInteger("x"),
                        y + cell.getInteger("y"),
                        z + cell.getInteger("z"));
                    candidate = "savedMultipart".equals(payload.getString("id")) ? createTile(world, payload)
                        : HologramCutTiles.create(world, block, meta, payload);
                    if (candidate == null || originalIdentities.contains(candidate)
                        || world.loadedTileEntityList.contains(candidate)
                        || !unique.add(candidate)
                        || candidate.getWorldObj() != world
                        || candidate.isInvalid()
                        || candidate.xCoord != payload.getInteger("x")
                        || candidate.yCoord != payload.getInteger("y")
                        || candidate.zCoord != payload.getInteger("z"))
                        throw new IOException("原生方块实体不能安全地准备可撤销放置，原方块与暂存已保留");
                }
                fence.require();
                candidates.add(candidate);
            }
            for (int i = 0; i < candidates.size(); i++) {
                // A native writer can export mutable tags or consume a one-shot flag. Prove repeatability
                // on the detached tile, before parking any original or exposing a candidate to Forge.
                candidateStates.add(readCandidate(i, true));
                if (candidates.get(i) != null) {
                    fence.require();
                    verifyCandidate(i);
                }
                fence.require();
            }
            verifyOriginal();
            fence.require(); // Last virtual transport read; a synchronous callback cannot swap a bound slot unseen.
            requireOriginalBacking();
            pureFence.require();
            staged = true;
            world.loadedTileEntityList.removeIf(originalIdentities::contains);
            rewriteBoundCells(cells, blocks);
        }

        private void rewriteBoundCells(NBTTagList cells, Block[] blocks) throws IOException {
            boolean staging = blocks != null;
            for (int i = 0; i < cells.tagCount(); i++) {
                NBTTagCompound cell = cells.getCompoundTagAt(i);
                int px = x + cell.getInteger("x"), py = y + cell.getInteger("y"), pz = z + cell.getInteger("z");
                BoundChunk bound = cellChunks.get(i);
                ChunkPosition target = new ChunkPosition(px & 15, py, pz & 15);
                verifyProvider();
                verifyChunkSlot(bound);
                bound.tiles.remove(target);
                ExtendedBlockStorage written = writeSection(
                    worldProvider,
                    bound.chunk,
                    bound.sections,
                    px,
                    py,
                    pz,
                    staging ? blocks[i] : originalBlocks.get(i),
                    cell.getInteger("meta"));
                verifyWrittenSection(bound, py >> 4, written);
                if (staging) {
                    // Earlier selected air can leave a null section before a later selected cell allocates it.
                    stagedSections.computeIfAbsent(bound, ignored -> new LinkedHashMap<>())
                        .put(py >> 4, written);
                    TileEntity candidate = candidates.get(i);
                    if (candidate != null) {
                        bound.tiles.put(target, candidate);
                        world.loadedTileEntityList.add(candidate);
                    }
                } else {
                    TileEntity original = originalTiles.get(i);
                    if (original != null) bound.tiles.put(target, original);
                }
            }
        }

        private NBTTagCompound readCandidate(int i, boolean snapshot) throws IOException {
            TileEntity candidate = candidates.get(i);
            if (candidate == null) return null;
            NBTTagCompound cell = stagedEntry.getTagList("cells", 10)
                .getCompoundTagAt(i);
            String block = cell.getString("block");
            try {
                if (candidate.isInvalid() || candidate.getWorldObj() != world)
                    throw new IOException("暂存方块 " + block + " 已失效，请联系管理员查看日志。");
                NBTTagCompound state = tileState(candidate);
                if (candidate.isInvalid() || candidate.getWorldObj() != world
                    || candidate.xCoord != x + cell.getInteger("x")
                    || candidate.yCoord != y + cell.getInteger("y")
                    || candidate.zCoord != z + cell.getInteger("z"))
                    throw new IOException("读取暂存方块 " + block + " 时位置或状态发生变化，请联系管理员查看日志。");
                return snapshot ? (NBTTagCompound) state.copy() : state;
            } catch (RuntimeException | LinkageError failure) {
                throw new IOException("无法读取暂存方块 " + block + " 的完整状态。暂存已保留，请联系管理员查看日志。", failure);
            }
        }

        private void verifyCandidate(int i) throws IOException {
            NBTTagCompound expected = candidateStates.get(i), actual = readCandidate(i, false);
            if (sameNbt(expected, actual)) return;
            String block = stagedEntry.getTagList("cells", 10)
                .getCompoundTagAt(i)
                .getString("block");
            // Only the outer message is sent to the player. Reuse the two observed states for server diagnostics.
            throw new IOException(
                staged ? "放置检查期间 " + block + " 的数据发生变化，请联系管理员核对现场。" : "暂存方块 " + block + " 两次读取的数据不一致，已停止放置并保留暂存。",
                new IOException("Cut candidate cell " + i + " " + firstNbtDifference(expected, actual)));
        }

        void verifyStaged(NBTTagCompound entry) throws IOException {
            for (int i = 0; i < candidates.size(); i++) verifyCandidate(i);
            verifyBoundChunks(stagedSections);
            verifyPhysical(stagedEntry, candidates);
        }

        /** Restoration, even for a current permit, requires exact ownership of all temporary cells. */
        void restoreOwned(NBTTagCompound entry) throws IOException {
            if (!staged) {
                verifyOriginal();
                return;
            }
            verifyParkedOriginal();
            verifyStaged(entry);
            Set<TileEntity> loaded = Collections.newSetFromMap(new IdentityHashMap<>());
            for (Object tile : world.loadedTileEntityList) loaded.add((TileEntity) tile);
            for (TileEntity parked : originalIdentities)
                if (loaded.contains(parked)) throw new IOException("原方块实体的加载状态已变化，原日志已保留");
            for (TileEntity candidate : candidates)
                if (candidate != null && !loaded.contains(candidate)) throw new IOException("候选方块实体的加载状态已变化，原日志已保留");
            verifyBoundChunks(stagedSections);
            verifyPhysical(stagedEntry, candidates);
            restorePrepared();
        }

        /** Restore exact original live tile instances; no lifecycle/readiness/tick callback was dispatched. */
        private void restorePrepared() throws IOException {
            Set<TileEntity> removed = Collections.newSetFromMap(new IdentityHashMap<>());
            removed.addAll(originalIdentities);
            removed.addAll(candidates);
            NBTTagList cells = before.getTagList("cells", 10);
            rewriteBoundCells(cells, null);
            world.loadedTileEntityList.removeIf(removed::contains);
            for (int i = 0; i < originalTiles.size(); i++)
                if (originalLoaded.get(i)) world.loadedTileEntityList.add(originalTiles.get(i));
            for (Map.Entry<BoundChunk, Map<Integer, ExtendedBlockStorage>> chunk : originalSections.entrySet())
                for (Map.Entry<Integer, ExtendedBlockStorage> section : chunk.getValue()
                    .entrySet()) {
                        ExtendedBlockStorage[] sections = chunk.getKey().sections;
                        int index = section.getKey();
                        if (section.getValue() == null && sections[index] != null && sections[index].isEmpty())
                            sections[index] = null;
                    }
            staged = false;
        }

        private void verifyWrittenSection(BoundChunk bound, int index, ExtendedBlockStorage written)
            throws IOException {
            // Vanilla section mutation can call mod Block code. If it detached the section, stop subsequent writes.
            verifyProvider();
            verifyChunkSlot(bound);
            if (bound.sections[index] != written) throw new IOException("剪切写入期间原区段已变化，原日志已保留");
        }

        private static NBTTagCompound tileState(TileEntity tile) {
            if (tile == null) return null;
            NBTTagCompound state = new NBTTagCompound();
            tile.writeToNBT(state);
            return state;
        }
    }

    private static ExtendedBlockStorage writeSection(WorldProvider provider, Chunk chunk,
        ExtendedBlockStorage[] sections, int x, int y, int z, Block block, int metadata) {
        int index = y >> 4;
        ExtendedBlockStorage section = sections[index];
        if (section == null && block != Blocks.air)
            sections[index] = section = new ExtendedBlockStorage(index << 4, !provider.hasNoSky);
        if (section != null) {
            section.func_150818_a(x & 15, y & 15, z & 15, block);
            section.setExtBlockMetadata(x & 15, y & 15, z & 15, metadata);
        }
        chunk.setChunkModified();
        return section;
    }

    enum Recovery {
        COMMIT,
        ROLLBACK,
        VERIFY_RESTORED
    }

    /** Never release a stored copy just because removing the temporary blocks could have recreated the old site. */
    static NBTTagCompound recoveryChanges(WorldServer world, NBTTagCompound before, NBTTagCompound candidate, int x,
        int y, int z, boolean candidateAir, Recovery mode) throws IOException {
        boolean rollback = mode != Recovery.COMMIT;
        before = HologramBwMaterialCompatibility.forRestoration(before);
        candidate = HologramBwMaterialCompatibility.forRestoration(candidate);
        HologramCutEntry.validate(before);
        HologramCutEntry.validate(candidate);
        for (String size : new String[] { "sizeX", "sizeY", "sizeZ" })
            if (before.getInteger(size) != candidate.getInteger(size)) throw new IOException("剪切恢复前后图范围不一致，原记录已保留");
        HologramCutEntry
            .bounds(x, y, z, before.getInteger("sizeX"), before.getInteger("sizeY"), before.getInteger("sizeZ"));
        HologramCutChunks.loadWithLightNeighbors(world, x, z, before.getInteger("sizeX"), before.getInteger("sizeZ"));
        NBTTagList original = before.getTagList("cells", 10), prepared = candidate.getTagList("cells", 10);
        if (original.tagCount() != prepared.tagCount()) throw new IOException("剪切恢复前后图选区不一致，原记录已保留");
        NBTTagCompound desired = rollback ? before : candidate;
        NBTTagCompound changes = HologramCutEntry.directory(desired);
        NBTTagList cells = new NBTTagList();
        for (int i = 0; i < original.tagCount(); i++) {
            NBTTagCompound oldCell = original.getCompoundTagAt(i), newCell = prepared.getCompoundTagAt(i);
            for (String coordinate : new String[] { "x", "y", "z" })
                if (oldCell.getInteger(coordinate) != newCell.getInteger(coordinate))
                    throw new IOException("剪切恢复前后图坐标不一致，原记录已保留");
            int px = x + oldCell.getInteger("x"), py = y + oldCell.getInteger("y"), pz = z + oldCell.getInteger("z");
            boolean isBefore = matchesCell(world, oldCell, px, py, pz, false);
            boolean isCandidate = matchesCell(world, newCell, px, py, pz, candidateAir);
            if (!isBefore && !isCandidate)
                throw new IOException("剪切恢复发现前后图之外的现场变化，已阻止覆盖并保留日志 at [" + px + "," + py + "," + pz + "]");
            if (mode == Recovery.ROLLBACK && !isCandidate || mode == Recovery.VERIFY_RESTORED && !isBefore)
                throw new IOException("无法确认临时放置的方块是否已安全撤回，暂存仍锁定。请联系管理员核对现场。");
            if (rollback ? !isBefore : !isCandidate) cells.appendTag((rollback ? oldCell : newCell).copy());
        }
        if (cells.tagCount() == 0) return null;
        changes.setInteger("selectionVersion", 1);
        changes.setInteger("selectedCells", cells.tagCount());
        changes.setTag("cells", cells);
        return changes;
    }

    private static boolean matchesCell(WorldServer world, NBTTagCompound cell, int x, int y, int z, boolean air)
        throws IOException {
        if (world.getBlock(x, y, z) != (air ? Blocks.air : Block.getBlockFromName(cell.getString("block")))
            || world.getBlockMetadata(x, y, z) != (air ? 0 : cell.getInteger("meta"))) return false;
        TileEntity tile = attachedTile(world, x, y, z);
        if ((tile != null) != (!air && cell.hasKey("tile", 10))) return false;
        if (tile == null) return true;
        if (tile.isInvalid() || tile.getWorldObj() != world || tile.xCoord != x || tile.yCoord != y || tile.zCoord != z)
            return false;
        NBTTagCompound live = new NBTTagCompound();
        try {
            tile.writeToNBT(live);
        } catch (RuntimeException | LinkageError failure) {
            throw new IOException("剪切恢复无法核对原生方块实体，原记录已保留", failure);
        }
        return sameNbt(live, HologramCutEntry.relocatedTile(cell, x, y, z));
    }

    @FunctionalInterface
    interface MultipartFactory {

        TileEntity create(WorldServer world, NBTTagCompound tag) throws IOException;
    }

    static volatile MultipartFactory multipartFactoryOverride;

    /** FMP registers a loading carrier, so its own factory must build the live composite. No payload is rewritten. */
    static TileEntity createTile(WorldServer world, NBTTagCompound tag) throws IOException {
        if (!"savedMultipart".equals(tag.getString("id"))) return HologramCutTiles.create(
            world,
            world.getBlock(tag.getInteger("x"), tag.getInteger("y"), tag.getInteger("z")),
            world.getBlockMetadata(tag.getInteger("x"), tag.getInteger("y"), tag.getInteger("z")),
            tag);
        MultipartFactory override = multipartFactoryOverride;
        if (override != null) return override.create(world, tag);
        try {
            Object loader = Class.forName("codechicken.multipart.handler.MultipartSaveLoad$")
                .getField("MODULE$")
                .get(null);
            java.lang.reflect.Method getter = loader.getClass()
                .getMethod("loadingWorld");
            java.lang.reflect.Method setter = loader.getClass()
                .getMethod("loadingWorld_$eq", net.minecraft.world.World.class);
            Object previous = getter.invoke(loader);
            try {
                return (TileEntity) Class.forName("codechicken.multipart.MultipartHelper")
                    .getMethod("createTileFromNBT", net.minecraft.world.World.class, NBTTagCompound.class)
                    .invoke(null, world, tag);
            } finally {
                setter.invoke(loader, previous);
            }
        } catch (ReflectiveOperationException | LinkageError failure) {
            throw new IOException("原生 multipart 工厂不可用，完整剪切记录已保留", failure);
        }
    }

    static void loadMultipart(TileEntity tile) throws ReflectiveOperationException {
        tile.getClass()
            .getMethod("onChunkLoad")
            .invoke(tile);
    }

    static void describeMultipart(WorldServer world, TileEntity tile) throws ReflectiveOperationException {
        Class.forName("codechicken.multipart.MultipartHelper")
            .getMethod("sendDescPacket", net.minecraft.world.World.class, TileEntity.class)
            .invoke(null, world, tile);
    }

    /** Resume ordinary native scheduling/neighbor physics only after the raw transaction is durable. */
    static void notifyCommitted(WorldServer world, NBTTagCompound entry, int ox, int oy, int oz, boolean air) {
        NBTTagList cells = entry.getTagList("cells", 10);
        if (!air) for (int i = 0; i < cells.tagCount(); i++) {
            NBTTagCompound cell = cells.getCompoundTagAt(i);
            int x = ox + cell.getInteger("x"), y = oy + cell.getInteger("y"), z = oz + cell.getInteger("z");
            Block block = Block.getBlockFromName(cell.getString("block"));
            if (block == null || block == Blocks.air || world.getBlock(x, y, z) != block) continue;
            try {
                block.onBlockAdded(world, x, y, z);
            } catch (RuntimeException failure) {
                com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.warn("Native post-cut placement callback failed", failure);
            }
        }
        // Chest and similar placement callbacks choose a default orientation. The captured orientation wins.
        if (!air) for (int i = 0; i < cells.tagCount(); i++) {
            NBTTagCompound cell = cells.getCompoundTagAt(i);
            int x = ox + cell.getInteger("x"), y = oy + cell.getInteger("y"), z = oz + cell.getInteger("z");
            if (world.getBlock(x, y, z) == Block.getBlockFromName(cell.getString("block"))) {
                restoreMetadata(world, x, y, z, cell.getInteger("meta"));
            }
        }
        Set<Chunk> chunks = new LinkedHashSet<>();
        for (int i = 0; i < cells.tagCount(); i++) {
            NBTTagCompound cell = cells.getCompoundTagAt(i);
            int x = ox + cell.getInteger("x"), y = oy + cell.getInteger("y"), z = oz + cell.getInteger("z");
            try {
                Block block = world.getBlock(x, y, z);
                world.markBlockForUpdate(x, y, z);
                world.notifyBlockChange(x, y, z, block);
                if (block.hasComparatorInputOverride()) world.func_147453_f(x, y, z, block);
                if (!air && "savedMultipart".equals(
                    cell.getCompoundTag("tile")
                        .getString("id"))) {
                    TileEntity tile = attachedTile(world, x, y, z);
                    if (tile != null) describeMultipart(world, tile);
                }
            } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
                com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.warn("Native post-cut neighbor callback failed", failure);
            }
            chunks.add(world.getChunkFromChunkCoords(x >> 4, z >> 4));
        }
        // Keep the newly scheduled native block ticks with the ordinary world save, without replaying a committed move.
        for (Chunk chunk : chunks) try {
            world.theChunkProviderServer.currentChunkLoader.saveChunk(world, chunk);
        } catch (Exception failure) {
            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG
                .warn("Post-cut physics save deferred to ordinary world save", failure);
        }
    }

    private static final List<java.lang.reflect.Field> WORLD_EXTRA_TILE_LISTS = findWorldExtraTileLists();

    private static List<java.lang.reflect.Field> findWorldExtraTileLists() {
        List<java.lang.reflect.Field> fields = new ArrayList<>();
        for (String name : new String[] { "addedTileEntityList", "field_147484_a", "field_147483_b" }) {
            try {
                java.lang.reflect.Field field = net.minecraft.world.World.class.getDeclaredField(name);
                field.setAccessible(true);
                if (List.class.isAssignableFrom(field.getType())) fields.add(field);
            } catch (ReflectiveOperationException | SecurityException ignored) {}
        }
        return Collections.unmodifiableList(fields);
    }

    private static final class OwnedCell {

        final int x, y, z;
        final Chunk chunk;
        final ChunkPosition position;
        Block expectedBlock;
        int expectedMeta;
        TileEntity expectedTile;
        boolean tileOptional;
        boolean metadataMutable;
        ExtendedBlockStorage expectedSection;

        OwnedCell(int x, int y, int z, Chunk chunk) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.chunk = chunk;
            this.position = new ChunkPosition(x & 15, y, z & 15);
        }
    }

    private static final class MountedTile {

        final Chunk chunk;
        final ChunkPosition position;
        final TileEntity tile;

        MountedTile(Chunk chunk, ChunkPosition position, TileEntity tile) {
            this.chunk = chunk;
            this.position = position;
            this.tile = tile;
        }
    }

    private static void detachTilesFromWorld(WorldServer world, Set<TileEntity> targets) {
        if (targets.isEmpty()) return;
        if (world.loadedTileEntityList != null) world.loadedTileEntityList.removeIf(targets::contains);
        for (java.lang.reflect.Field field : WORLD_EXTRA_TILE_LISTS) {
            try {
                Object value = field.get(world);
                if (value instanceof List<?>) ((List<?>) value).removeIf(targets::contains);
            } catch (IllegalAccessException | RuntimeException ignored) {}
        }
    }

    private static Set<TileEntity> snapshotWorldTiles(WorldServer world) {
        Set<TileEntity> snapshot = Collections.newSetFromMap(new IdentityHashMap<>());
        if (world.loadedTileEntityList != null) {
            for (Object tile : world.loadedTileEntityList)
                if (tile instanceof TileEntity) snapshot.add((TileEntity) tile);
        }
        for (java.lang.reflect.Field field : WORLD_EXTRA_TILE_LISTS) {
            try {
                Object value = field.get(world);
                if (value instanceof List<?>) {
                    for (Object tile : (List<?>) value) if (tile instanceof TileEntity) snapshot.add((TileEntity) tile);
                }
            } catch (IllegalAccessException | RuntimeException ignored) {}
        }
        return snapshot;
    }

    private static void recordExternalSideEffect(List<String> effects, String detail) {
        if (effects.size() < 8 && !effects.contains(detail)) effects.add(detail);
    }

    private static void detectCellSideEffects(List<OwnedCell> ownedCells, List<String> externalSideEffects) {
        detectCellSideEffects(ownedCells, externalSideEffects, false);
    }

    private static void detectCellSideEffects(List<OwnedCell> ownedCells, List<String> externalSideEffects,
        boolean allowRemovedTile) {
        for (OwnedCell owned : ownedCells) {
            ExtendedBlockStorage section = owned.chunk.getBlockStorageArray()[owned.y >> 4];
            Block actualBlock = owned.chunk.getBlock(owned.x & 15, owned.y, owned.z & 15);
            int actualMeta = owned.chunk.getBlockMetadata(owned.x & 15, owned.y, owned.z & 15);
            TileEntity actualTile = owned.chunk.chunkTileEntityMap.get(owned.position);
            boolean sectionMismatch = section != owned.expectedSection;
            boolean blockMismatch = actualBlock != owned.expectedBlock;
            boolean metaMismatch = !owned.metadataMutable && actualMeta != owned.expectedMeta;
            boolean tileMismatch = (owned.tileOptional || allowRemovedTile)
                ? (actualTile != null && actualTile != owned.expectedTile)
                : (actualTile != owned.expectedTile);
            if (sectionMismatch || blockMismatch || metaMismatch || tileMismatch) {
                recordExternalSideEffect(
                    externalSideEffects,
                    "[" + owned.x
                        + ","
                        + owned.y
                        + ","
                        + owned.z
                        + "] block="
                        + Block.blockRegistry.getNameForObject(actualBlock)
                        + ":"
                        + actualMeta
                        + " tile="
                        + (actualTile == null ? "null"
                            : actualTile.getClass()
                                .getSimpleName()));
            }
        }
    }

    private static void detectUnexpectedWorldTiles(WorldServer world, Set<TileEntity> baseline, Set<TileEntity> allowed,
        List<String> externalSideEffects) {
        if (world.loadedTileEntityList != null) {
            for (Object obj : world.loadedTileEntityList) {
                if (obj instanceof TileEntity) {
                    TileEntity tile = (TileEntity) obj;
                    if (!baseline.contains(tile) && (allowed == null || !allowed.contains(tile))) {
                        recordExternalSideEffect(
                            externalSideEffects,
                            "loadedTileEntityList+" + tile.getClass()
                                .getSimpleName() + "@[" + tile.xCoord + "," + tile.yCoord + "," + tile.zCoord + "]");
                    }
                }
            }
        }
        for (java.lang.reflect.Field field : WORLD_EXTRA_TILE_LISTS) {
            try {
                Object value = field.get(world);
                if (value instanceof List<?>) {
                    for (Object obj : (List<?>) value) {
                        if (obj instanceof TileEntity) {
                            TileEntity tile = (TileEntity) obj;
                            if (!baseline.contains(tile) && (allowed == null || !allowed.contains(tile))) {
                                recordExternalSideEffect(
                                    externalSideEffects,
                                    field.getName() + "+"
                                        + tile.getClass()
                                            .getSimpleName()
                                        + "@["
                                        + tile.xCoord
                                        + ","
                                        + tile.yCoord
                                        + ","
                                        + tile.zCoord
                                        + "]");
                            }
                        }
                    }
                }
            } catch (IllegalAccessException | RuntimeException ignored) {}
        }
    }

    private static void addSuppressedBounded(Throwable target, Throwable suppressed) {
        if (suppressed != null && suppressed != target && target.getSuppressed().length < 8)
            target.addSuppressed(suppressed);
    }

    private static IOException freezeException(String prefix, List<String> effects, Throwable cause) {
        String detail = String.join("; ", effects);
        return cause == null ? new IOException(prefix + ": " + detail) : new IOException(prefix + ": " + detail, cause);
    }

    private static void detachAndInvalidateMounted(WorldServer world, List<MountedTile> mountedTiles,
        Set<TileEntity> mountedTileSet, List<OwnedCell> ownedCells, Throwable primary) {
        for (MountedTile mounted : mountedTiles) {
            if (mounted.chunk.chunkTileEntityMap.get(mounted.position) == mounted.tile) {
                mounted.chunk.chunkTileEntityMap.remove(mounted.position);
                mounted.chunk.setChunkModified();
            }
        }
        if (ownedCells != null) {
            for (OwnedCell owned : ownedCells) {
                if (owned.expectedTile != null && mountedTileSet.contains(owned.expectedTile)) {
                    owned.expectedTile = null;
                    owned.tileOptional = false;
                }
            }
        }
        detachTilesFromWorld(world, mountedTileSet);
        try {
            for (int i = mountedTiles.size() - 1; i >= 0; i--) {
                try {
                    mountedTiles.get(i).tile.invalidate();
                } catch (RuntimeException | LinkageError cleanupFailure) {
                    addSuppressedBounded(primary, cleanupFailure);
                }
            }
        } finally {
            detachTilesFromWorld(world, mountedTileSet);
        }
    }

    static void apply(WorldServer world, NBTTagCompound entry, int ox, int oy, int oz, boolean air) throws IOException {
        apply(world, entry, ox, oy, oz, air, null);
    }

    static void apply(WorldServer world, NBTTagCompound entry, int ox, int oy, int oz, boolean air,
        NBTTagCompound rollbackBefore) throws IOException {
        entry = HologramBwMaterialCompatibility.forRestoration(entry);
        HologramCutEntry.validate(entry);
        HologramCutEntry
            .bounds(ox, oy, oz, entry.getInteger("sizeX"), entry.getInteger("sizeY"), entry.getInteger("sizeZ"));
        if (!(world.theChunkProviderServer.currentChunkLoader instanceof AnvilChunkLoader))
            throw new IOException("剪切需要可验证存盘的 Anvil 世界");
        Map<Long, NBTTagCompound> rollbackCellsByPos = null;
        if (rollbackBefore != null) {
            NBTTagCompound normalizedBefore = HologramBwMaterialCompatibility.forRestoration(rollbackBefore);
            NBTTagList beforeList = normalizedBefore.getTagList("cells", 10);
            rollbackCellsByPos = new LinkedHashMap<>();
            for (int i = 0; i < beforeList.tagCount(); i++) {
                NBTTagCompound cell = beforeList.getCompoundTagAt(i);
                rollbackCellsByPos.put(
                    tileKey(ox + cell.getInteger("x"), oy + cell.getInteger("y"), oz + cell.getInteger("z")),
                    cell);
            }
        }
        NBTTagList cells = entry.getTagList("cells", 10);
        HologramCutChunks.loadWithLightNeighbors(world, ox, oz, entry.getInteger("sizeX"), entry.getInteger("sizeZ"));
        List<TileEntity> tiles = new ArrayList<>();
        // Read every original NBT before touching the destination. Only root xyz are relocated.
        for (int i = 0; i < cells.tagCount(); i++) {
            NBTTagCompound cell = cells.getCompoundTagAt(i);
            Block block = Block.getBlockFromName(cell.getString("block"));
            if (block == null) throw new IOException("原方块模组未加载");
            int meta = cell.getInteger("meta");
            boolean hasTileTag = cell.hasKey("tile", 10);
            if (!air) {
                boolean expectsTile = HologramFrameSupport.hasEffectiveTileEntity(block, meta);
                if (expectsTile != hasTileTag)
                    throw new IOException(expectsTile ? "剪切记录缺少原始方块实体，记录已保留" : "剪切记录为无方块实体方块携带了多余方块实体载荷，记录已保留");
            }
            TileEntity tile = null;
            if (!air && hasTileTag) {
                NBTTagCompound payload = HologramCutEntry.relocatedTile(
                    cell,
                    ox + cell.getInteger("x"),
                    oy + cell.getInteger("y"),
                    oz + cell.getInteger("z"));
                tile = "savedMultipart".equals(payload.getString("id")) ? createTile(world, payload)
                    : HologramCutTiles.create(world, block, meta, payload);
                if (tile == null) throw new IOException("原方块实体无法读取，记录已保留");
            }
            tiles.add(tile);
        }
        HologramCutLighting lighting = new HologramCutLighting();
        List<TileEntity> previousOrder = new ArrayList<>();
        Set<TileEntity> previousTiles = Collections.newSetFromMap(new IdentityHashMap<>());
        List<OwnedCell> ownedCells = new ArrayList<>(cells.tagCount());
        // Remove every old host from lookup before any native teardown can re-enter a neighboring lookup.
        for (int i = 0; i < cells.tagCount(); i++) {
            NBTTagCompound cell = cells.getCompoundTagAt(i);
            int x = ox + cell.getInteger("x"), y = oy + cell.getInteger("y"), z = oz + cell.getInteger("z");
            Chunk chunk = world.getChunkFromChunkCoords(x >> 4, z >> 4);
            lighting.capture(chunk);
            TileEntity previous = chunk.chunkTileEntityMap.remove(new ChunkPosition(x & 15, y, z & 15));
            if (previous != null) {
                chunk.setChunkModified();
                if (previousTiles.add(previous)) previousOrder.add(previous);
            }
            ownedCells.add(new OwnedCell(x, y, z, chunk));
        }
        // Vanilla replaces the block before teardown. Keep the whole selection air while old networks disconnect:
        // a reentrant native getter must not create an empty host from either an old or a new destination block.
        for (int i = 0; i < ownedCells.size(); i++) {
            OwnedCell owned = ownedCells.get(i);
            ExtendedBlockStorage[] sections = owned.chunk.getBlockStorageArray();
            if (sections[owned.y >> 4] != null) {
                sections[owned.y >> 4].func_150818_a(owned.x & 15, owned.y & 15, owned.z & 15, Blocks.air);
                sections[owned.y >> 4].setExtBlockMetadata(owned.x & 15, owned.y & 15, owned.z & 15, 0);
                owned.chunk.setChunkModified();
            }
            owned.expectedBlock = Blocks.air;
            owned.expectedMeta = 0;
            owned.expectedTile = null;
            owned.expectedSection = sections[owned.y >> 4];
        }
        // Detach old TEs from world lists BEFORE invalidate() so reentrant callbacks never observe stale entries.
        detachTilesFromWorld(world, previousTiles);
        Set<TileEntity> loadedBeforeTeardown = snapshotWorldTiles(world);
        List<String> teardownSideEffects = new ArrayList<>();
        IOException teardownFailure = null;
        try {
            for (TileEntity previous : previousOrder) {
                try {
                    previous.invalidate();
                } catch (RuntimeException | LinkageError failure) {
                    if (teardownFailure == null) teardownFailure = new IOException("原生方块实体拆卸失败，完整剪切记录已保留", failure);
                    else addSuppressedBounded(teardownFailure, failure);
                }
                detectCellSideEffects(ownedCells, teardownSideEffects);
                detectUnexpectedWorldTiles(world, loadedBeforeTeardown, previousTiles, teardownSideEffects);
            }
        } finally {
            detachTilesFromWorld(world, previousTiles);
        }
        if (!teardownSideEffects.isEmpty()) {
            finishLightingAndSync(world, ownedCells, lighting, "Post-teardown-freeze");
            throw freezeException("原生方块实体拆卸期间检测到外部副作用，已冻结并保留对账日志", teardownSideEffects, teardownFailure);
        }
        if (teardownFailure != null) {
            if (!air && rollbackCellsByPos != null) {
                rollbackOwnedCells(world, ownedCells, rollbackCellsByPos, lighting, teardownFailure);
            } else {
                finishLightingAndSync(world, ownedCells, lighting, "Post-teardown-failure");
            }
            throw teardownFailure;
        }
        // Old callbacks have finished before any replacement tile is attached; teardown cannot remove a new host.
        Set<TileEntity> loadedBeforeMount = snapshotWorldTiles(world);
        List<MountedTile> mountedTiles = new ArrayList<>();
        Set<TileEntity> mountedTileSet = Collections.newSetFromMap(new IdentityHashMap<>());
        List<String> mountSideEffects = new ArrayList<>();
        try {
            if (!air) for (int i = 0; i < cells.tagCount(); i++) {
                NBTTagCompound cell = cells.getCompoundTagAt(i);
                OwnedCell owned = ownedCells.get(i);
                ExtendedBlockStorage[] sections = owned.chunk.getBlockStorageArray();
                Block replacement = Block.getBlockFromName(cell.getString("block"));
                int meta = cell.getInteger("meta");
                if (sections[owned.y >> 4] == null && replacement != Blocks.air) {
                    ExtendedBlockStorage created = new ExtendedBlockStorage(
                        (owned.y >> 4) << 4,
                        !world.provider.hasNoSky);
                    sections[owned.y >> 4] = created;
                    lighting.sectionCreated(owned.chunk, owned.y >> 4);
                    for (OwnedCell peer : ownedCells) {
                        if (peer.chunk == owned.chunk && (peer.y >> 4) == (owned.y >> 4)
                            && peer.expectedSection == null) {
                            peer.expectedSection = created;
                        }
                    }
                }
                if (sections[owned.y >> 4] != null) {
                    sections[owned.y >> 4].func_150818_a(owned.x & 15, owned.y & 15, owned.z & 15, replacement);
                    sections[owned.y >> 4].setExtBlockMetadata(owned.x & 15, owned.y & 15, owned.z & 15, meta);
                    owned.chunk.setChunkModified();
                }
                owned.expectedBlock = replacement;
                owned.expectedMeta = meta;
                owned.expectedSection = sections[owned.y >> 4];
                TileEntity tile = tiles.get(i);
                if (tile != null) {
                    owned.metadataMutable = true;
                    owned.expectedTile = tile;
                    owned.tileOptional = true;
                    if (mountedTileSet.add(tile)) mountedTiles.add(new MountedTile(owned.chunk, owned.position, tile));
                    tile.setWorldObj(world);
                    owned.chunk.addTileEntity(tile);
                    owned.tileOptional = false;
                    detectCellSideEffects(ownedCells, mountSideEffects, true);
                    detectUnexpectedWorldTiles(world, loadedBeforeMount, mountedTileSet, mountSideEffects);
                    if (!mountSideEffects.isEmpty()) {
                        IOException frozen = freezeException("剪切写入挂接期间检测到外部副作用，已冻结并保留对账日志", mountSideEffects, null);
                        detachAndInvalidateMounted(world, mountedTiles, mountedTileSet, ownedCells, frozen);
                        finishLightingAndSync(world, ownedCells, lighting, "Post-mount-freeze");
                        throw frozen;
                    }
                }
            }
            // Native loading must finish before serialization: AE defers its saved node NBT until onReady.
            // All blocks/tiles are attached first, so each part sees the complete restored structure.
            for (int i = 0; i < tiles.size(); i++) {
                TileEntity tile = tiles.get(i);
                if (tile == null) continue;
                if ("savedMultipart".equals(
                    cells.getCompoundTagAt(i)
                        .getCompoundTag("tile")
                        .getString("id")))
                    loadMultipart(tile);
                else HologramCutTiles.ready(tile);
                detectCellSideEffects(ownedCells, mountSideEffects, true);
                detectUnexpectedWorldTiles(world, loadedBeforeMount, mountedTileSet, mountSideEffects);
                if (!mountSideEffects.isEmpty()) {
                    IOException frozen = freezeException("剪切写入初始化期间检测到外部副作用，已冻结并保留对账日志", mountSideEffects, null);
                    detachAndInvalidateMounted(world, mountedTiles, mountedTileSet, ownedCells, frozen);
                    finishLightingAndSync(world, ownedCells, lighting, "Post-ready-freeze");
                    throw frozen;
                }
            }
            // Native initialization can rewrite metadata (for example an AE host's transient powered bit).
            // Commit the captured raw state first; ordinary native updates resume after the durable commit.
            for (int i = 0; i < cells.tagCount(); i++) {
                NBTTagCompound cell = cells.getCompoundTagAt(i);
                restoreMetadata(
                    world,
                    ox + cell.getInteger("x"),
                    oy + cell.getInteger("y"),
                    oz + cell.getInteger("z"),
                    air ? 0 : cell.getInteger("meta"));
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            IOException primary = new IOException("原生方块实体加载失败，完整剪切记录已保留", failure);
            List<String> externalSideEffects = new ArrayList<>();
            detectCellSideEffects(ownedCells, externalSideEffects);
            detectUnexpectedWorldTiles(world, loadedBeforeMount, mountedTileSet, externalSideEffects);
            detachAndInvalidateMounted(world, mountedTiles, mountedTileSet, ownedCells, primary);
            detectCellSideEffects(ownedCells, externalSideEffects);
            detectUnexpectedWorldTiles(world, loadedBeforeMount, null, externalSideEffects);
            if (!externalSideEffects.isEmpty()) {
                finishLightingAndSync(world, ownedCells, lighting, "Post-mount-freeze");
                throw freezeException("剪切写入初始化失败且检测到外部副作用，已冻结并保留对账日志", externalSideEffects, primary);
            }
            if (rollbackCellsByPos != null) {
                rollbackOwnedCells(world, ownedCells, rollbackCellsByPos, lighting, primary);
            } else {
                finishLightingAndSync(world, ownedCells, lighting, "Post-mount-failure");
            }
            throw primary;
        }
        finishLightingAndSync(world, ownedCells, lighting, "Post-cut");
    }

    private static void finishLightingAndSync(WorldServer world, List<OwnedCell> ownedCells,
        HologramCutLighting lighting, String phase) {
        try {
            if (world != null && world.provider != null) {
                try {
                    lighting.finish(world);
                } catch (RuntimeException | LinkageError failure) {
                    com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.warn("{} lighting finish failed", phase, failure);
                }
            }
            if (world != null) {
                for (OwnedCell owned : ownedCells) {
                    try {
                        world.func_147451_t(owned.x, owned.y, owned.z);
                    } catch (RuntimeException | LinkageError failure) {
                        com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG
                            .warn("{} light update failed at [{},{},{}]", phase, owned.x, owned.y, owned.z, failure);
                    }
                    try {
                        world.markBlockForUpdate(owned.x, owned.y, owned.z);
                    } catch (RuntimeException | LinkageError failure) {
                        com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG
                            .warn("{} block update failed at [{},{},{}]", phase, owned.x, owned.y, owned.z, failure);
                    }
                }
            }
        } finally {
            lighting.complete();
        }
    }

    private static void rollbackOwnedCells(WorldServer world, List<OwnedCell> ownedCells,
        Map<Long, NBTTagCompound> rollbackCellsByPos, HologramCutLighting lighting, IOException primary)
        throws IOException {
        List<NBTTagCompound> beforeCells = new ArrayList<>(ownedCells.size());
        List<Block> beforeBlocks = new ArrayList<>(ownedCells.size());
        List<TileEntity> beforeTiles = new ArrayList<>(ownedCells.size());
        try {
            for (int i = 0; i < ownedCells.size(); i++) {
                OwnedCell owned = ownedCells.get(i);
                NBTTagCompound beforeCell = rollbackCellsByPos.get(tileKey(owned.x, owned.y, owned.z));
                if (beforeCell == null)
                    throw new IOException("回滚快照缺少坐标 [" + owned.x + "," + owned.y + "," + owned.z + "]");
                Block beforeBlock = Block.getBlockFromName(beforeCell.getString("block"));
                if (beforeBlock == null) throw new IOException("回滚原方块模组未加载: " + beforeCell.getString("block"));
                int beforeMeta = beforeCell.getInteger("meta");
                boolean hasTileTag = beforeCell.hasKey("tile", 10);
                boolean expectsTile = HologramFrameSupport.hasEffectiveTileEntity(beforeBlock, beforeMeta);
                if (expectsTile != hasTileTag) throw new IOException(
                    expectsTile ? "回滚原方块缺少方块实体载荷 at [" + owned.x + "," + owned.y + "," + owned.z + "]"
                        : "回滚无方块实体方块携带了多余方块实体载荷 at [" + owned.x + "," + owned.y + "," + owned.z + "]");
                TileEntity beforeTile = null;
                if (hasTileTag) {
                    NBTTagCompound payload = HologramCutEntry.relocatedTile(beforeCell, owned.x, owned.y, owned.z);
                    beforeTile = "savedMultipart".equals(payload.getString("id")) ? createTile(world, payload)
                        : HologramCutTiles.create(world, beforeBlock, beforeMeta, payload);
                    if (beforeTile == null)
                        throw new IOException("回滚原方块实体无法读取 at [" + owned.x + "," + owned.y + "," + owned.z + "]");
                }
                beforeCells.add(beforeCell);
                beforeBlocks.add(beforeBlock);
                beforeTiles.add(beforeTile);
            }
        } catch (IOException | RuntimeException | LinkageError prepFailure) {
            finishLightingAndSync(world, ownedCells, lighting, "Post-rollback-prep-failure");
            addSuppressedBounded(primary, prepFailure);
            throw new IOException("剪切写入失败且无法准备回滚补偿，已冻结并保留对账日志", primary);
        }
        List<MountedTile> rollbackMounted = new ArrayList<>();
        Set<TileEntity> rollbackMountedSet = Collections.newSetFromMap(new IdentityHashMap<>());
        try {
            // Reverse-order compensation strictly over confirmed-owned cells.
            for (int i = ownedCells.size() - 1; i >= 0; i--) {
                OwnedCell owned = ownedCells.get(i);
                List<String> drift = new ArrayList<>();
                detectCellSideEffects(Collections.singletonList(owned), drift);
                if (!drift.isEmpty()) throw freezeException("回滚补偿期间检测到外部副作用，已冻结并保留对账日志", drift, null);
                NBTTagCompound beforeCell = beforeCells.get(i);
                Block beforeBlock = beforeBlocks.get(i);
                int beforeMeta = beforeCell.getInteger("meta");
                ExtendedBlockStorage[] sections = owned.chunk.getBlockStorageArray();
                if (sections[owned.y >> 4] == null && beforeBlock != Blocks.air) {
                    ExtendedBlockStorage created = new ExtendedBlockStorage(
                        (owned.y >> 4) << 4,
                        !world.provider.hasNoSky);
                    sections[owned.y >> 4] = created;
                    lighting.sectionCreated(owned.chunk, owned.y >> 4);
                    for (OwnedCell peer : ownedCells) {
                        if (peer.chunk == owned.chunk && (peer.y >> 4) == (owned.y >> 4)
                            && peer.expectedSection == null) {
                            peer.expectedSection = created;
                        }
                    }
                }
                if (sections[owned.y >> 4] != null) {
                    sections[owned.y >> 4].func_150818_a(owned.x & 15, owned.y & 15, owned.z & 15, beforeBlock);
                    sections[owned.y >> 4].setExtBlockMetadata(owned.x & 15, owned.y & 15, owned.z & 15, beforeMeta);
                    owned.chunk.setChunkModified();
                }
                TileEntity beforeTile = beforeTiles.get(i);
                if (beforeTile != null) {
                    if (rollbackMountedSet.add(beforeTile))
                        rollbackMounted.add(new MountedTile(owned.chunk, owned.position, beforeTile));
                    beforeTile.setWorldObj(world);
                    owned.chunk.addTileEntity(beforeTile);
                }
            }
            for (int i = ownedCells.size() - 1; i >= 0; i--) {
                TileEntity beforeTile = beforeTiles.get(i);
                if (beforeTile == null) continue;
                if ("savedMultipart".equals(
                    beforeCells.get(i)
                        .getCompoundTag("tile")
                        .getString("id")))
                    loadMultipart(beforeTile);
                else HologramCutTiles.ready(beforeTile);
            }
            for (int i = ownedCells.size() - 1; i >= 0; i--) {
                OwnedCell owned = ownedCells.get(i);
                restoreMetadata(
                    world,
                    owned.x,
                    owned.y,
                    owned.z,
                    beforeCells.get(i)
                        .getInteger("meta"));
            }
            finishLightingAndSync(world, ownedCells, lighting, "Post-rollback");
        } catch (IOException | ReflectiveOperationException | RuntimeException | LinkageError rollbackFailure) {
            detachAndInvalidateMounted(world, rollbackMounted, rollbackMountedSet, null, primary);
            addSuppressedBounded(primary, rollbackFailure);
            throw new IOException("剪切写入失败且回滚补偿中断，已冻结并保留对账日志", primary);
        } finally {
            lighting.complete();
        }
    }

    private static void restoreMetadata(WorldServer world, int x, int y, int z, int metadata) {
        Chunk chunk = world.getChunkFromChunkCoords(x >> 4, z >> 4);
        ExtendedBlockStorage section = chunk.getBlockStorageArray()[y >> 4];
        if (section != null) section.setExtBlockMetadata(x & 15, y & 15, z & 15, metadata);
        TileEntity tile = attachedTile(world, x, y, z);
        if (tile != null) tile.updateContainingBlockInfo();
        chunk.setChunkModified();
    }

    /**
     * I/O verification only: serialize live tiles once through the installed native chunk writer. Its final payload
     * becomes a detached snapshot, checked against real region bytes after the native I/O queue drains.
     */
    static void saveAndVerify(WorldServer world, NBTTagCompound entry, int ox, int oy, int oz, boolean air)
        throws Exception {
        entry = HologramBwMaterialCompatibility.forRestoration(entry);
        HologramCutChunks.load(world, ox, oz, entry.getInteger("sizeX"), entry.getInteger("sizeZ"));
        AnvilChunkLoader loader = (AnvilChunkLoader) world.theChunkProviderServer.currentChunkLoader;
        Set<Chunk> chunks = new LinkedHashSet<>();
        NBTTagList cells = entry.getTagList("cells", 10);
        Map<Long, TileEntity> liveTiles = new LinkedHashMap<>();
        boolean diagnostics = Boolean.getBoolean("gtmb.cutDiskDiagnostics");
        Map<Long, NBTTagCompound> before = diagnostics ? new LinkedHashMap<>() : null;
        for (int i = 0; i < cells.tagCount(); i++) {
            NBTTagCompound cell = cells.getCompoundTagAt(i);
            int x = ox + cell.getInteger("x"), y = oy + cell.getInteger("y"), z = oz + cell.getInteger("z");
            TileEntity live = selectedTile(world, x, y, z, cell, air);
            if (live != null) {
                liveTiles.put(tileKey(x, y, z), live);
                if (diagnostics) {
                    NBTTagCompound saved = new NBTTagCompound();
                    live.writeToNBT(saved);
                    before.put(tileKey(x, y, z), (NBTTagCompound) saved.copy());
                }
            }
            chunks
                .add(world.getChunkFromChunkCoords((ox + cell.getInteger("x")) >> 4, (oz + cell.getInteger("z")) >> 4));
        }
        NativeSaveSnapshot snapshot = new NativeSaveSnapshot(world);
        MinecraftForge.EVENT_BUS.register(snapshot);
        try {
            for (Chunk chunk : chunks) snapshot.save(loader, chunk, liveTiles);
        } finally {
            MinecraftForge.EVENT_BUS.unregister(snapshot);
        }
        ThreadedFileIOBase.threadedIOInstance.waitForFinish();
        Map<Long, SavedChunk> disk = new LinkedHashMap<>();
        Set<String> regions = new LinkedHashSet<>();
        DiskReader reader = new DiskReader(loader.chunkSaveLocation);
        for (Chunk chunk : chunks) {
            SavedChunk saved = reader.read(world, chunk.xPosition, chunk.zPosition);
            disk.put(key(chunk.xPosition, chunk.zPosition), saved);
            regions.add("r." + (chunk.xPosition >> 5) + "." + (chunk.zPosition >> 5) + ".mca");
        }
        for (int i = 0; i < cells.tagCount(); i++) {
            NBTTagCompound cell = cells.getCompoundTagAt(i);
            int x = ox + cell.getInteger("x"), y = oy + cell.getInteger("y"), z = oz + cell.getInteger("z");
            long position = tileKey(x, y, z);
            TileEntity live = selectedTile(world, x, y, z, cell, air);
            if (live != liveTiles.get(position))
                throw new IOException("剪切方块实体在存盘期间被替换 at [" + x + "," + y + "," + z + "]");
            snapshot.verifyPresence(x, y, z, live);
            SavedChunk saved = disk.get(key(x >> 4, z >> 4));
            try {
                saved.verifyCell(x, y, z, cell, air, snapshot.tile(x, y, z));
            } catch (IOException failure) {
                if (!diagnostics) throw failure;
                throw new IOException(
                    failure.getMessage() + " pre/native="
                        + firstNbtDifference(before.get(position), snapshot.tile(x, y, z))
                        + " pre/disk="
                        + firstNbtDifference(before.get(position), saved.tiles.get(position)),
                    failure);
            }
        }
        for (String name : regions) try (RandomAccessFile region = new RandomAccessFile(
            new java.io.File(new java.io.File(loader.chunkSaveLocation, "region"), name),
            "rw")) {
                region.getFD()
                    .sync();
            }
    }

    static TileEntity selectedTile(WorldServer world, int x, int y, int z, NBTTagCompound cell, boolean air)
        throws IOException {
        // The native getter may create an empty default tile. Verification must observe the attached original.
        TileEntity live = attachedTile(world, x, y, z);
        boolean required = !air && cell.hasKey("tile", 10);
        if (required != (live != null)) throw new IOException(
            "剪切方块实体覆盖不完整 at [" + x
                + ","
                + y
                + ","
                + z
                + "] expectedPresent="
                + required
                + " actualPresent="
                + (live != null));
        if (live != null && (live.getWorldObj() != world || live.xCoord != x
            || live.yCoord != y
            || live.zCoord != z
            || live.isInvalid())) throw new IOException("剪切方块实体世界或坐标无效 at [" + x + "," + y + "," + z + "]");
        return live;
    }

    private static TileEntity attachedTile(WorldServer world, int x, int y, int z) {
        return world.getChunkFromChunkCoords(x >> 4, z >> 4).chunkTileEntityMap
            .get(new ChunkPosition(x & 15, y, z & 15));
    }

    /** Capture this exact native save; missing events or selected live tiles never authorize consumption. */
    public static final class NativeSaveSnapshot {

        private final WorldServer world;
        private final Thread thread = Thread.currentThread();
        private final Map<Long, NBTTagCompound> tiles = new LinkedHashMap<>();
        private final Set<Long> nativePositions = new LinkedHashSet<>();
        private Chunk activeChunk;
        private NBTTagCompound root;

        NativeSaveSnapshot(WorldServer world) {
            this.world = world;
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public void onSave(ChunkDataEvent.Save event) {
            if (Thread.currentThread() == thread && event.world == world && event.getChunk() == activeChunk)
                root = event.getData();
        }

        void save(AnvilChunkLoader loader, Chunk chunk, Map<Long, TileEntity> expected) throws Exception {
            activeChunk = chunk;
            root = null;
            try {
                loader.saveChunk(world, chunk);
                if (root == null) throw new IOException(
                    "剪切原生存盘事件未捕获，记录已保留 at chunk [" + chunk.xPosition + "," + chunk.zPosition + "]");
                // Keep the event's reference until saveChunk returns: later handlers may edit its final payload.
                NBTTagCompound level = root.getCompoundTag("Level");
                if (!root.hasKey("Level", 10) || !level.hasKey("xPos", 3)
                    || !level.hasKey("zPos", 3)
                    || level.getInteger("xPos") != chunk.xPosition
                    || level.getInteger("zPos") != chunk.zPosition) throw new IOException("剪切原生存盘区块坐标无效，记录已保留");
                NBTTagList saved = tileList(level);
                for (int index = 0; index < saved.tagCount(); index++) {
                    NBTTagCompound tile = saved.getCompoundTagAt(index);
                    long key = tileKey(tile.getInteger("x"), tile.getInteger("y"), tile.getInteger("z"));
                    nativePositions.add(key);
                    if (!expected.containsKey(key)) continue;
                    TileEntity live = expected.get(key);
                    if (!tile.hasKey("x", 3) || !tile.hasKey("y", 3)
                        || !tile.hasKey("z", 3)
                        || !tile.hasKey("id", 8)
                        || tile.getString("id")
                            .isEmpty()
                        || tile.getInteger("x") != live.xCoord
                        || tile.getInteger("y") != live.yCoord
                        || tile.getInteger("z") != live.zCoord
                        || (live.xCoord >> 4) != chunk.xPosition
                        || (live.zCoord >> 4) != chunk.zPosition)
                        throw new IOException(
                            "剪切原生存盘实体坐标或类型无效 at [" + live.xCoord + "," + live.yCoord + "," + live.zCoord + "]");
                    if (tiles.put(key, (NBTTagCompound) tile.copy()) != null) throw new IOException(
                        "剪切原生存盘实体坐标重复 at [" + live.xCoord + "," + live.yCoord + "," + live.zCoord + "]");
                }
                for (Map.Entry<Long, TileEntity> entry : expected.entrySet()) {
                    TileEntity live = entry.getValue();
                    if ((live.xCoord >> 4) != chunk.xPosition || (live.zCoord >> 4) != chunk.zPosition) continue;
                    if (live.getWorldObj() != world || live.isInvalid()
                        || attachedTile(world, live.xCoord, live.yCoord, live.zCoord) != live)
                        throw new IOException(
                            "剪切方块实体在存盘期间被替换 at [" + live.xCoord + "," + live.yCoord + "," + live.zCoord + "]");
                    if (!tiles.containsKey(entry.getKey())) throw new IOException(
                        "剪切原生存盘遗漏方块实体 at [" + live.xCoord + "," + live.yCoord + "," + live.zCoord + "]");
                }
            } finally {
                activeChunk = null;
                root = null;
            }
        }

        void verifyPresence(int x, int y, int z, TileEntity live) throws IOException {
            if (nativePositions.contains(tileKey(x, y, z)) != (live != null)) throw new IOException(
                "剪切原生存盘实体覆盖不一致 at [" + x + "," + y + "," + z + "] expectedPresent=" + (live != null));
        }

        NBTTagCompound tile(int x, int y, int z) {
            return tiles.get(tileKey(x, y, z));
        }
    }

    private static NBTTagList tileList(NBTTagCompound level) throws IOException {
        if (!level.hasKey("TileEntities", 9)) throw new IOException("剪切存盘实体列表缺失，记录已保留");
        NBTTagList tiles = (NBTTagList) level.getTag("TileEntities");
        if (tiles.tagCount() > 0 && tiles.func_150303_d() != 10) throw new IOException("剪切存盘实体列表类型无效，记录已保留");
        return tiles;
    }

    /** Bounded structural diagnostics: paths and tag types only, never inventory/identity/string values. */
    static String firstNbtDifference(net.minecraft.nbt.NBTBase expected, net.minecraft.nbt.NBTBase actual) {
        return firstNbtDifference(expected, actual, "$", 0);
    }

    private static String firstNbtDifference(net.minecraft.nbt.NBTBase expected, net.minecraft.nbt.NBTBase actual,
        String path, int depth) {
        if (sameNbt(expected, actual)) return "equal";
        String reason = "value";
        if (expected == null || actual == null) reason = "missing";
        else if (expected.getId() != actual.getId()) reason = "type";
        else if (depth >= 32) reason = "depth-limit";
        else if (expected instanceof NBTTagCompound) {
            NBTTagCompound first = (NBTTagCompound) expected, second = (NBTTagCompound) actual;
            Set<String> keys = new TreeSet<>();
            for (Object key : first.func_150296_c()) keys.add((String) key);
            for (Object key : second.func_150296_c()) keys.add((String) key);
            for (String key : keys) {
                String next = path + "/" + diagnosticKey(key);
                String difference = firstNbtDifference(first.getTag(key), second.getTag(key), next, depth + 1);
                if (!"equal".equals(difference)) return difference;
            }
        } else if (expected instanceof NBTTagList) {
            NBTTagList first = (NBTTagList) expected.copy(), second = (NBTTagList) actual.copy();
            if (first.tagCount() != second.tagCount()) reason = "length";
            else for (int index = 0; first.tagCount() > 0; index++) {
                String difference = firstNbtDifference(
                    first.removeTag(0),
                    second.removeTag(0),
                    path + "[" + index + "]",
                    depth + 1);
                if (!"equal".equals(difference)) return difference;
            }
        }
        return "path=" + (path.length() <= 160 ? path : path.substring(0, 157) + "...")
            + " expectedType="
            + (expected == null ? "missing" : expected.getId())
            + " actualType="
            + (actual == null ? "missing" : actual.getId())
            + " reason="
            + reason;
    }

    private static String diagnosticKey(String key) {
        String bounded = key.length() <= 48 ? key : key.substring(0, 45) + "...";
        return bounded.replaceAll("[^A-Za-z0-9_:.-]", "?");
    }

    /** Native floating-point writers canonicalize NaN; 1.7 tag.equals rejects its own valid roundtrip. */
    static boolean sameNbt(net.minecraft.nbt.NBTBase first, net.minecraft.nbt.NBTBase second) {
        if (first == second) return true;
        if (first == null || second == null || first.getId() != second.getId()) return false;
        if (first instanceof net.minecraft.nbt.NBTTagFloat)
            return Float.floatToIntBits(((net.minecraft.nbt.NBTTagFloat) first).func_150288_h())
                == Float.floatToIntBits(((net.minecraft.nbt.NBTTagFloat) second).func_150288_h());
        if (first instanceof net.minecraft.nbt.NBTTagDouble)
            return Double.doubleToLongBits(((net.minecraft.nbt.NBTTagDouble) first).func_150286_g())
                == Double.doubleToLongBits(((net.minecraft.nbt.NBTTagDouble) second).func_150286_g());
        if (first instanceof NBTTagCompound) {
            NBTTagCompound a = (NBTTagCompound) first, b = (NBTTagCompound) second;
            if (!a.func_150296_c()
                .equals(b.func_150296_c())) return false;
            for (Object key : a.func_150296_c())
                if (!sameNbt(a.getTag((String) key), b.getTag((String) key))) return false;
            return true;
        }
        if (first instanceof NBTTagList) {
            NBTTagList a = (NBTTagList) first.copy(), b = (NBTTagList) second.copy();
            if (a.tagCount() != b.tagCount()) return false;
            for (int index = a.tagCount() - 1; index >= 0; index--)
                if (!sameNbt(a.removeTag(index), b.removeTag(index))) return false;
            return true;
        }
        return first.equals(second);
    }

    /** Raw tile bytes and native block decoding must describe the same on-disk chunk. */
    static final class SavedChunk {

        final Chunk blocks;
        final NBTTagCompound level;
        private final Map<Long, NBTTagCompound> tiles = new LinkedHashMap<>();
        private final Set<Long> duplicateTiles = new LinkedHashSet<>();

        SavedChunk(Chunk blocks, NBTTagCompound level) throws IOException {
            this.blocks = blocks;
            this.level = level;
            NBTTagList savedTiles = tileList(level);
            for (int t = 0; t < savedTiles.tagCount(); t++) {
                NBTTagCompound tile = savedTiles.getCompoundTagAt(t);
                long key = tileKey(tile.getInteger("x"), tile.getInteger("y"), tile.getInteger("z"));
                if (tiles.put(key, tile) != null) duplicateTiles.add(key);
            }
        }

        void verifyCell(int x, int y, int z, NBTTagCompound cell, boolean air, NBTTagCompound expectedTile)
            throws IOException {
            Block expectedBlock = air ? Blocks.air : Block.getBlockFromName(cell.getString("block"));
            Block actualBlock = blocks.getBlock(x & 15, y, z & 15);
            int expectedMetadata = air ? 0 : cell.getInteger("meta");
            int actualMetadata = blocks.getBlockMetadata(x & 15, y, z & 15);
            if (actualBlock != expectedBlock || actualMetadata != expectedMetadata) throw new IOException(
                "剪切世界方块未完整存盘 at [" + x
                    + ","
                    + y
                    + ","
                    + z
                    + "] expected="
                    + Block.blockRegistry.getNameForObject(expectedBlock)
                    + ":"
                    + expectedMetadata
                    + " actual="
                    + Block.blockRegistry.getNameForObject(actualBlock)
                    + ":"
                    + actualMetadata);
            long position = tileKey(x, y, z);
            if (duplicateTiles.contains(position))
                throw new IOException("剪切存盘实体坐标重复 at [" + x + "," + y + "," + z + "]");
            NBTTagCompound tile = tiles.get(position);
            if (!sameNbt(expectedTile, tile)) throw new IOException(
                "方块实体存盘读回与本次世界快照不一致，记录已保留 at [" + x
                    + ","
                    + y
                    + ","
                    + z
                    + "]"
                    + " native/disk="
                    + firstNbtDifference(expectedTile, tile));
        }
    }

    /**
     * Read real region bytes, then use Forge's block-only native decoder. A fresh loader has no queued save NBT to
     * mistake for disk. The inherited decoder includes installed storage codecs (for example extended IDs/metadata),
     * but does not call loadEntities, fire ChunkDataEvent.Load, or attach this detached chunk to the world.
     */
    static final class DiskReader extends AnvilChunkLoader {

        DiskReader(java.io.File directory) {
            super(directory);
        }

        SavedChunk read(WorldServer world, int x, int z) throws IOException {
            NBTTagCompound root;
            try (DataInputStream input = RegionFileCache.getChunkInputStream(chunkSaveLocation, x, z)) {
                if (input == null) throw new IOException("剪切世界存盘失败");
                root = CompressedStreamTools.read(input);
            }
            NBTTagCompound level = root.getCompoundTag("Level");
            // Reject relocation before the native loader can repair a mismatched chunk in memory.
            if (!root.hasKey("Level", 10) || !level.hasKey("Sections", 9)
                || !level.hasKey("xPos", 3)
                || !level.hasKey("zPos", 3)
                || level.getInteger("xPos") != x
                || level.getInteger("zPos") != z) throw new IOException("剪切世界存盘区块坐标或数据无效，记录已保留");
            // Native data-fixers may edit their input. Preserve the exact raw disk tile NBT for comparison.
            Chunk blocks = super.checkedReadChunkFromNBT(world, x, z, (NBTTagCompound) root.copy());
            if (blocks == null || !blocks.isAtLocation(x, z)) throw new IOException("剪切世界存盘区块无法原生读回，记录已保留");
            return new SavedChunk(blocks, level);
        }
    }

    private static long key(int x, int z) {
        return ((long) x << 32) ^ (z & 0xffffffffL);
    }

    static long tileKey(int x, int y, int z) {
        return ((x & 0x3ffffffL) << 34) | ((z & 0x3ffffffL) << 8) | (y & 255L);
    }
}
