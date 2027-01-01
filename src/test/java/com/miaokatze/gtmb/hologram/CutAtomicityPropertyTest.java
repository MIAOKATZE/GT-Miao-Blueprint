// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import net.jqwik.api.ForAll;
import net.jqwik.api.GenerationMode;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.lifecycle.BeforeContainer;
import net.minecraft.block.Block;
import net.minecraft.block.BlockAir;
import net.minecraft.block.material.Material;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ObjectIntIdentityMap;
import net.minecraft.util.RegistryNamespaced;
import net.minecraft.util.RegistrySimple;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.AnvilChunkLoader;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.util.ForgeDirection;

import appeng.api.networking.IGridNode;
import appeng.api.util.AECableType;
import appeng.api.util.DimensionalCoord;
import appeng.me.helpers.AENetworkProxy;
import appeng.me.helpers.IGridProxyable;
import appeng.tile.AEBaseTile;
import cpw.mods.fml.relauncher.ReflectionHelper;
import gtPlusPlus.core.block.base.BasicBlock;
import gtPlusPlus.core.block.base.BlockBaseModular;

/**
 * Property-based atomicity guardrails (Phase 1B) covering X/Y reentrant teardown, mount / loadMultipart /
 * k-th ready / metadata-restore / lighting failure injection, bidirectional TE/NBT validation,
 * normal-return mount/ready side-effect freezing, rollback lighting & client sync, paste teardown rollback,
 * AEBaseTile.onReady() post-invalidation guard, unapproved recovery rollback, and non-consumption of consumeId.
 */
class CutAtomicityPropertyTest {

    private static final String BLOCK_A_NAME = "gtmb_test:atomicity_block_a";
    private static final String BLOCK_B_NAME = "gtmb_test:atomicity_block_b";
    private static final String BLOCK_C_NAME = "gtmb_test:atomicity_block_c";
    private static final String BLOCK_TARGET_NAME = "gtmb_test:atomicity_block_target";
    private static final String BLOCK_SOLID_NAME = "gtmb_test:atomicity_block_solid";
    private static final String BLOCK_INERT_FRAME_NAME = "gtmb_test:atomicity_inert_frame";
    private static final String TILE_ID_TRACKED = "gtmb_test_atomicity_tracked_tile";

    private static Block blockA;
    private static Block blockB;
    private static Block blockC;
    private static Block blockTarget;
    private static Block blockSolid;
    private static Block blockInertFrame;
    private static Path sharedAnvilDir;
    private static Path sharedStorageRoot;
    private static sun.misc.Unsafe unsafe;

    @BeforeContainer
    @SuppressWarnings("unchecked")
    static void initRegistries() throws Exception {
        Field unsafeField = TestSupport.field(sun.misc.Unsafe.class, "theUnsafe");
        unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        sharedAnvilDir = Files.createTempDirectory("gtmb-anvil-shared-");
        sharedStorageRoot = Files.createTempDirectory("gtmb-cut-atomicity-shared-");

        ensureBlockRegistered(0, "minecraft:air", BlockAir.class);
        blockA = ensureCustomBlock(2041, BLOCK_A_NAME, true);
        blockB = ensureCustomBlock(2042, BLOCK_B_NAME, true);
        blockC = ensureCustomBlock(2043, BLOCK_C_NAME, true);
        blockTarget = ensureCustomBlock(2044, BLOCK_TARGET_NAME, true);
        blockSolid = ensureCustomBlock(2045, BLOCK_SOLID_NAME, false);
        blockInertFrame = ensureInertFrameBlock(2046, BLOCK_INERT_FRAME_NAME);

        Map<String, Class<?>> nameToClass = (Map<String, Class<?>>) ReflectionHelper
            .findField(TileEntity.class, "nameToClassMap", "field_145855_i")
            .get(null);
        Map<Class<?>, String> classToName = (Map<Class<?>, String>) ReflectionHelper
            .findField(TileEntity.class, "classToNameMap", "field_145853_j")
            .get(null);
        nameToClass.put(TILE_ID_TRACKED, TrackedTile.class);
        classToName.put(TrackedTile.class, TILE_ID_TRACKED);
        classToName.put(ReentrantTile.class, TILE_ID_TRACKED);
    }

    private static Block ensureInertFrameBlock(int id, String name) throws Exception {
        Block existing = (Block) Block.blockRegistry.getObject(name);
        if (existing != null) {
            ensureBlockIdAndInverse(id, name, existing);
            return existing;
        }
        BlockBaseModular frame = (BlockBaseModular) unsafe.allocateInstance(BlockBaseModular.class);
        frame.blockType = BasicBlock.BlockTypes.FRAME;
        TestSupport.field(Block.class, "isTileProvider")
            .setBoolean(frame, true);
        ensureBlockIdAndInverse(id, name, frame);
        return frame;
    }

    @SuppressWarnings("unchecked")
    private static Block ensureBlockRegistered(int id, String name, Class<? extends Block> type) throws Exception {
        Block existing = (Block) Block.blockRegistry.getObject(name);
        if (existing == null) {
            Block created = (Block) unsafe.allocateInstance(type);
            ensureBlockIdAndInverse(id, name, created);
            return created;
        }
        ensureBlockIdAndInverse(id, name, existing);
        return existing;
    }

    private static Block ensureCustomBlock(int id, String name, boolean hasTile) throws Exception {
        Block existing = (Block) Block.blockRegistry.getObject(name);
        if (existing != null) {
            ensureBlockIdAndInverse(id, name, existing);
            return existing;
        }
        TestTileBlock block = (TestTileBlock) unsafe.allocateInstance(TestTileBlock.class);
        block.tileBearing = hasTile;
        ensureBlockIdAndInverse(id, name, block);
        return block;
    }

    @SuppressWarnings("unchecked")
    private static void ensureBlockIdAndInverse(int id, String name, Block block) throws Exception {
        Field intMapField = TestSupport.field(RegistryNamespaced.class, "underlyingIntegerMap");
        ObjectIntIdentityMap intMap = (ObjectIntIdentityMap) intMapField.get(Block.blockRegistry);
        if (Block.getIdFromBlock(block) < 0 || Block.getBlockById(id) == null) {
            intMap.func_148746_a(block, id);
        }
        Field inverseField = TestSupport.field(RegistryNamespaced.class, "field_148758_b");
        Map<Object, Object> inverse = (Map<Object, Object>) inverseField.get(Block.blockRegistry);
        if (!inverse.containsKey(block)) {
            inverse.put(block, name);
        }
        Field simpleField = TestSupport.field(RegistrySimple.class, "registryObjects");
        Map<Object, Object> registryMap = (Map<Object, Object>) simpleField.get(Block.blockRegistry);
        if (!registryMap.containsKey(name)) {
            registryMap.put(name, block);
        }
    }

    // -------------------------------------------------------------------------
    // 1. X/Y Reentrancy: normal return, throw, and delete C back to air (exhaustive over small finite domains)
    // -------------------------------------------------------------------------

    @Property(generation = GenerationMode.EXHAUSTIVE)
    void reentrantTeardownWritingExternalCAndReturningNormallyFreezes(@ForAll @IntRange(min = 0, max = 3) int metaC)
        throws Exception {
        TestWorld world = TestWorld.create();
        int ox = 16, oy = 64, oz = 16;
        ExternalTile externalC = new ExternalTile("ext-normal");

        ReentrantTile teX = new ReentrantTile("old-X");
        ReentrantTile teY = new ReentrantTile("old-Y");
        world.place(ox, oy, oz, blockA, 1, teX, true);
        world.place(ox + 1, oy, oz, blockB, 2, teY, true);

        teX.onInvalidate = () -> {
            // Verify old TEs were already detached BEFORE invalidate() ran.
            assertFalse(world.loadedTileEntityList.contains(teX));
            assertFalse(world.loadedTileEntityList.contains(teY));
            assertFalse(
                world.extraTileList()
                    .contains(teX));
            assertFalse(
                world.extraTileList()
                    .contains(teY));
            assertNull(world.attachedTile(ox, oy, oz));
            assertNull(world.attachedTile(ox + 1, oy, oz));
            // Write external block C + new TE_C into Y and return normally.
            world.place(ox + 1, oy, oz, blockC, metaC, externalC, false);
        };

        NBTTagCompound target = twoCellEntry(BLOCK_TARGET_NAME, 3, "new-0", BLOCK_TARGET_NAME, 4, "new-1");
        NBTTagCompound before = twoCellEntry(BLOCK_A_NAME, 1, "old-X", BLOCK_B_NAME, 2, "old-Y");

        IOException frozen = assertThrows(
            IOException.class,
            () -> HologramCutWorld.apply(world, target, ox, oy, oz, false, before));
        assertTrue(
            frozen.getMessage()
                .contains("外部副作用")
                || frozen.getMessage()
                    .contains("冻结"));

        // Must NOT blindly overwrite external C or restore A/B over C.
        assertSame(blockC, world.getBlock(ox + 1, oy, oz));
        assertEquals(metaC, world.getBlockMetadata(ox + 1, oy, oz));
        assertSame(externalC, world.attachedTile(ox + 1, oy, oz));
        assertFalse(externalC.isInvalid());
        assertFalse(world.loadedTileEntityList.contains(teX));
        assertFalse(world.loadedTileEntityList.contains(teY));
        assertFalse(
            world.extraTileList()
                .contains(teX));
        assertFalse(
            world.extraTileList()
                .contains(teY));
    }

    @Property(generation = GenerationMode.EXHAUSTIVE)
    void reentrantTeardownWritingExternalCAndThrowingFreezes(@ForAll @IntRange(min = 0, max = 3) int metaC)
        throws Exception {
        TestWorld world = TestWorld.create();
        int ox = 32, oy = 64, oz = 32;
        ExternalTile externalC = new ExternalTile("ext-throw");

        ReentrantTile teX = new ReentrantTile("old-X");
        ReentrantTile teY = new ReentrantTile("old-Y");
        world.place(ox, oy, oz, blockA, 1, teX, true);
        world.place(ox + 1, oy, oz, blockB, 2, teY, true);

        teX.onInvalidate = () -> {
            world.place(ox + 1, oy, oz, blockC, metaC, externalC, false);
            throw new IllegalStateException("injected teardown throw after writing C");
        };

        NBTTagCompound target = twoCellEntry(BLOCK_TARGET_NAME, 3, "new-0", BLOCK_TARGET_NAME, 4, "new-1");
        NBTTagCompound before = twoCellEntry(BLOCK_A_NAME, 1, "old-X", BLOCK_B_NAME, 2, "old-Y");

        IOException frozen = assertThrows(
            IOException.class,
            () -> HologramCutWorld.apply(world, target, ox, oy, oz, false, before));
        assertNotNull(frozen.getCause());

        // External C + TE_C at Y must remain intact; no blind overwrite or A/B restore.
        assertSame(blockC, world.getBlock(ox + 1, oy, oz));
        assertEquals(metaC, world.getBlockMetadata(ox + 1, oy, oz));
        assertSame(externalC, world.attachedTile(ox + 1, oy, oz));
        assertFalse(externalC.isInvalid());
    }

    @Property(generation = GenerationMode.EXHAUSTIVE)
    void reentrantTeardownWritingCThenDeletingCToAirFreezes(@ForAll boolean deleteInSecondTe) throws Exception {
        TestWorld world = TestWorld.create();
        int ox = 48, oy = 64, oz = 48;
        ExternalTile externalC = new ExternalTile("ext-delete");

        ReentrantTile teX = new ReentrantTile("old-X");
        ReentrantTile teY = new ReentrantTile("old-Y");
        world.place(ox, oy, oz, blockA, 1, teX, true);
        world.place(ox + 1, oy, oz, blockB, 2, teY, true);

        if (deleteInSecondTe) {
            // X writes C + TE_C to Y; Y subsequently deletes C back to air.
            teX.onInvalidate = () -> world.place(ox + 1, oy, oz, blockC, 1, externalC, false);
            teY.onInvalidate = () -> {
                world.clearToAir(ox + 1, oy, oz);
                world.loadedTileEntityList.remove(externalC);
            };
        } else {
            // X writes C + TE_C to Y and deletes C back to air leaving externalC in world list.
            teX.onInvalidate = () -> {
                world.place(ox + 1, oy, oz, blockC, 1, externalC, false);
                world.clearToAir(ox + 1, oy, oz);
            };
        }

        NBTTagCompound target = twoCellEntry(BLOCK_TARGET_NAME, 3, "new-0", BLOCK_TARGET_NAME, 4, "new-1");
        NBTTagCompound before = twoCellEntry(BLOCK_A_NAME, 1, "old-X", BLOCK_B_NAME, 2, "old-Y");

        assertThrows(IOException.class, () -> HologramCutWorld.apply(world, target, ox, oy, oz, false, before));

        // Frozen: must NOT blindly overwrite Y with target block or restore A/B.
        assertSame(Blocks.air, world.getBlock(ox + 1, oy, oz));
        assertNull(world.attachedTile(ox + 1, oy, oz));
        assertSame(Blocks.air, world.getBlock(ox, oy, oz));
        assertNull(world.attachedTile(ox, oy, oz));
    }

    // -------------------------------------------------------------------------
    // 2. Mount failure injection
    // -------------------------------------------------------------------------

    @Property(tries = 200)
    void mountFailureDetachesAllMountedTilesAndRollsBackInReverseOrder(@ForAll @IntRange(min = 2, max = 6) int count,
        @ForAll @IntRange(min = 0, max = 5) int rawFailIdx, @ForAll @IntRange(min = 0, max = 15) int beforeMeta,
        @ForAll @IntRange(min = 0, max = 15) int targetMeta) throws Exception {
        int failIdx = rawFailIdx % count;
        TestWorld world = TestWorld.create();
        int ox = 64, oy = 64, oz = 64;

        NBTTagCompound before = multiCellEntry(count, BLOCK_A_NAME, beforeMeta, "before-");
        for (int i = 0; i < count; i++) {
            TrackedTile oldTile = new TrackedTile();
            oldTile.label = "before-" + i;
            world.place(ox + i, oy, oz, blockA, beforeMeta, oldTile, true);
        }

        NBTTagCompound target = multiCellEntry(count, BLOCK_TARGET_NAME, targetMeta, "target-");
        target.getTagList("cells", 10)
            .getCompoundTagAt(failIdx)
            .getCompoundTag("tile")
            .setBoolean("failOnValidate", true);
        if (failIdx > 0) {
            target.getTagList("cells", 10)
                .getCompoundTagAt(0)
                .getCompoundTag("tile")
                .setBoolean("failOnInvalidate", true);
        }

        List<TrackedTile> createdTargets = new ArrayList<>();
        TrackedTile.creationObserver = tile -> { if (tile.label.startsWith("target-")) createdTargets.add(tile); };
        try {
            IOException failure = assertThrows(
                IOException.class,
                () -> HologramCutWorld.apply(world, target, ox, oy, oz, false, before));
            if (failIdx > 0) {
                assertTrue(failure.getSuppressed().length >= 1, "invalidate cleanup exception must be suppressed");
            }
        } finally {
            TrackedTile.creationObserver = null;
        }

        // Zero half-initialized target tiles remain in chunk or world lists, and all mounted ones were invalidated.
        for (int i = 0; i <= failIdx; i++) {
            TrackedTile mounted = createdTargets.get(i);
            assertTrue(mounted.isInvalid(), "mounted target tile " + i + " must be invalidated");
            assertFalse(world.loadedTileEntityList.contains(mounted));
            assertFalse(
                world.extraTileList()
                    .contains(mounted));
        }

        // All cells rolled back to rollbackBefore (blockA, beforeMeta, live before-* tile).
        for (int i = 0; i < count; i++) {
            assertSame(blockA, world.getBlock(ox + i, oy, oz));
            assertEquals(beforeMeta, world.getBlockMetadata(ox + i, oy, oz));
            TileEntity restored = world.attachedTile(ox + i, oy, oz);
            assertTrue(restored instanceof TrackedTile);
            assertEquals("before-" + i, ((TrackedTile) restored).label);
            assertFalse(restored.isInvalid());
            assertTrue(world.loadedTileEntityList.contains(restored));
        }
    }

    // -------------------------------------------------------------------------
    // 3. loadMultipart failure injection
    // -------------------------------------------------------------------------

    @Property(tries = 200)
    void loadMultipartFailureDetachesAllMountedAndRollsBack(@ForAll @IntRange(min = 2, max = 6) int count,
        @ForAll @IntRange(min = 0, max = 5) int rawMpIdx, @ForAll @IntRange(min = 0, max = 15) int beforeMeta)
        throws Exception {
        int mpIdx = rawMpIdx % count;
        TestWorld world = TestWorld.create();
        int ox = 80, oy = 64, oz = 80;
        NBTTagCompound before = multiCellEntry(count, BLOCK_A_NAME, beforeMeta, "before-mp-");
        for (int i = 0; i < count; i++) {
            TrackedTile oldTile = new TrackedTile();
            oldTile.label = "before-mp-" + i;
            world.place(ox + i, oy, oz, blockA, beforeMeta, oldTile, true);
        }

        NBTTagCompound target = multiCellEntry(count, BLOCK_TARGET_NAME, 2, "target-mp-");
        target.getTagList("cells", 10)
            .getCompoundTagAt(mpIdx)
            .getCompoundTag("tile")
            .setString("id", "savedMultipart");

        List<TileEntity> mountedTargets = new ArrayList<>();
        TrackedTile.creationObserver = tile -> { if (tile.label.startsWith("target-mp-")) mountedTargets.add(tile); };
        HologramCutWorld.multipartFactoryOverride = (w, tag) -> {
            FailingMultipartTile mp = new FailingMultipartTile();
            mp.setWorldObj(w);
            mp.xCoord = tag.getInteger("x");
            mp.yCoord = tag.getInteger("y");
            mp.zCoord = tag.getInteger("z");
            mountedTargets.add(mp);
            return mp;
        };
        try {
            assertThrows(IOException.class, () -> HologramCutWorld.apply(world, target, ox, oy, oz, false, before));
        } finally {
            HologramCutWorld.multipartFactoryOverride = null;
            TrackedTile.creationObserver = null;
        }

        assertEquals(count, mountedTargets.size());
        for (TileEntity targetTile : mountedTargets) {
            assertTrue(targetTile.isInvalid(), "every mounted tile including failing multipart must be invalidated");
            assertFalse(world.loadedTileEntityList.contains(targetTile));
            assertFalse(
                world.extraTileList()
                    .contains(targetTile));
        }
        for (int i = 0; i < count; i++) {
            assertSame(blockA, world.getBlock(ox + i, oy, oz));
            assertEquals(beforeMeta, world.getBlockMetadata(ox + i, oy, oz));
            TileEntity restored = world.attachedTile(ox + i, oy, oz);
            assertTrue(restored instanceof TrackedTile);
            assertEquals("before-mp-" + i, ((TrackedTile) restored).label);
            assertFalse(restored.isInvalid());
        }
    }

    // -------------------------------------------------------------------------
    // 4. k-th HologramCutTiles.ready failure injection (rollback & external freeze)
    // -------------------------------------------------------------------------

    @Property(tries = 200)
    void kthReadyFailureDetachesAllIncludingKthNoDoubleInitAndRollsBackOrFreezes(
        @ForAll @IntRange(min = 2, max = 6) int count, @ForAll @IntRange(min = 0, max = 5) int rawK,
        @ForAll boolean injectExternalSideEffect, @ForAll @IntRange(min = 0, max = 15) int targetMeta)
        throws Exception {
        int k = rawK % count;
        TestWorld world = TestWorld.create();
        int ox = 96, oy = 64, oz = 96;
        ExternalTile externalC = new ExternalTile("ext-ready");

        NBTTagCompound before = multiCellEntry(count, BLOCK_A_NAME, 1, "before-r-");
        for (int i = 0; i < count; i++) {
            TrackedTile oldTile = new TrackedTile();
            oldTile.label = "before-r-" + i;
            world.place(ox + i, oy, oz, blockA, 1, oldTile, true);
        }

        NBTTagCompound target = multiCellEntry(count, BLOCK_TARGET_NAME, targetMeta, "target-r-");
        List<TrackedTile> targetTiles = new ArrayList<>();
        Map<TileEntity, AtomicInteger> readyCounts = new IdentityHashMap<>();

        TrackedTile.creationObserver = tile -> { if (tile.label.startsWith("target-r-")) targetTiles.add(tile); };
        HologramCutTiles.readyHook = tile -> {
            int calls = readyCounts.computeIfAbsent(tile, ignored -> new AtomicInteger())
                .incrementAndGet();
            assertEquals(1, calls, "tile must never be double-initialized");
            if (tile instanceof TrackedTile && ("target-r-" + k).equals(((TrackedTile) tile).label)) {
                if (injectExternalSideEffect) {
                    world.place(ox, oy, oz, blockC, 3, externalC, false);
                }
                throw new IllegalStateException("injected ready failure at k=" + k);
            }
        };
        try {
            assertThrows(IOException.class, () -> HologramCutWorld.apply(world, target, ox, oy, oz, false, before));
        } finally {
            HologramCutTiles.readyHook = null;
            TrackedTile.creationObserver = null;
        }

        assertEquals(count, targetTiles.size());
        for (int i = 0; i < count; i++) {
            TrackedTile t = targetTiles.get(i);
            assertTrue(t.isInvalid(), "mounted tile " + i + " (including k=" + k + ") must be invalidated");
            assertFalse(world.loadedTileEntityList.contains(t));
            assertFalse(
                world.extraTileList()
                    .contains(t));
            int calls = readyCounts.getOrDefault(t, new AtomicInteger())
                .get();
            assertEquals(i <= k ? 1 : 0, calls, "ready count mismatch for tile " + i);
        }

        if (injectExternalSideEffect) {
            // Frozen: external block C + TE_C at cell 0 must NOT be overwritten.
            assertSame(blockC, world.getBlock(ox, oy, oz));
            assertEquals(3, world.getBlockMetadata(ox, oy, oz));
            assertSame(externalC, world.attachedTile(ox, oy, oz));
            assertFalse(externalC.isInvalid());
        } else {
            // Rolled back cleanly to rollbackBefore.
            for (int i = 0; i < count; i++) {
                assertSame(blockA, world.getBlock(ox + i, oy, oz));
                assertEquals(1, world.getBlockMetadata(ox + i, oy, oz));
                TileEntity restored = world.attachedTile(ox + i, oy, oz);
                assertTrue(restored instanceof TrackedTile);
                assertEquals("before-r-" + i, ((TrackedTile) restored).label);
                assertFalse(restored.isInvalid());
            }
        }
    }

    // -------------------------------------------------------------------------
    // 5. restoreMetadata failure injection
    // -------------------------------------------------------------------------

    @Property(tries = 200)
    void restoreMetadataFailureDetachesAllMountedAndRollsBack(@ForAll @IntRange(min = 2, max = 6) int count,
        @ForAll @IntRange(min = 0, max = 5) int rawFailIdx, @ForAll @IntRange(min = 0, max = 15) int beforeMeta,
        @ForAll @IntRange(min = 0, max = 15) int targetMeta) throws Exception {
        int failIdx = rawFailIdx % count;
        TestWorld world = TestWorld.create();
        int ox = 112, oy = 64, oz = 112;

        NBTTagCompound before = multiCellEntry(count, BLOCK_A_NAME, beforeMeta, "before-m-");
        for (int i = 0; i < count; i++) {
            TrackedTile oldTile = new TrackedTile();
            oldTile.label = "before-m-" + i;
            world.place(ox + i, oy, oz, blockA, beforeMeta, oldTile, true);
        }

        NBTTagCompound target = multiCellEntry(count, BLOCK_TARGET_NAME, targetMeta, "target-m-");
        target.getTagList("cells", 10)
            .getCompoundTagAt(failIdx)
            .getCompoundTag("tile")
            .setBoolean("failOnUpdateContainingBlockInfo", true);

        List<TrackedTile> targetTiles = new ArrayList<>();
        TrackedTile.creationObserver = tile -> { if (tile.label.startsWith("target-m-")) targetTiles.add(tile); };
        try {
            assertThrows(IOException.class, () -> HologramCutWorld.apply(world, target, ox, oy, oz, false, before));
        } finally {
            TrackedTile.creationObserver = null;
        }

        assertEquals(count, targetTiles.size());
        for (TrackedTile t : targetTiles) {
            assertTrue(t.isInvalid());
            assertFalse(world.loadedTileEntityList.contains(t));
            assertFalse(
                world.extraTileList()
                    .contains(t));
        }
        for (int i = 0; i < count; i++) {
            assertSame(blockA, world.getBlock(ox + i, oy, oz));
            assertEquals(beforeMeta, world.getBlockMetadata(ox + i, oy, oz));
            TileEntity restored = world.attachedTile(ox + i, oy, oz);
            assertTrue(restored instanceof TrackedTile);
            assertEquals("before-m-" + i, ((TrackedTile) restored).label);
            assertFalse(restored.isInvalid());
        }
    }

    // -------------------------------------------------------------------------
    // 6. Lighting failure injection (exhaustive over 2^3 boolean combinations)
    // -------------------------------------------------------------------------

    @Property(generation = GenerationMode.EXHAUSTIVE)
    void lightingFailureDoesNotAbortLandedWriteAndCompletesLighting(@ForAll boolean failLightUpdate,
        @ForAll boolean failBlockUpdate, @ForAll boolean failVerticalDirty) throws Exception {
        TestWorld world = TestWorld.create();
        world.provider.hasNoSky = false;
        world.failLightUpdate = failLightUpdate;
        world.failBlockUpdate = failBlockUpdate;
        world.failVerticalDirty = failVerticalDirty;

        int ox = 128, oy = 64, oz = 128;
        NBTTagCompound before = twoCellEntry(BLOCK_A_NAME, 1, "before-l-0", BLOCK_A_NAME, 1, "before-l-1");
        world.place(ox, oy, oz, blockA, 1, new TrackedTile("before-l-0"), true);
        world.place(ox + 1, oy, oz, blockA, 1, new TrackedTile("before-l-1"), true);

        Chunk chunk = world.getChunkFromChunkCoords(ox >> 4, oz >> 4);
        chunk.heightMapMinimum = 999;

        NBTTagCompound target = twoCellEntry(BLOCK_TARGET_NAME, 5, "target-l-0", BLOCK_TARGET_NAME, 6, "target-l-1");
        HologramCutWorld.apply(world, target, ox, oy, oz, false, before);

        // Landed write must remain intact and lighting.complete() must have normalized heightMapMinimum.
        assertSame(blockTarget, world.getBlock(ox, oy, oz));
        assertEquals(5, world.getBlockMetadata(ox, oy, oz));
        assertSame(blockTarget, world.getBlock(ox + 1, oy, oz));
        assertEquals(6, world.getBlockMetadata(ox + 1, oy, oz));
        TileEntity t0 = world.attachedTile(ox, oy, oz);
        TileEntity t1 = world.attachedTile(ox + 1, oy, oz);
        assertTrue(t0 instanceof TrackedTile && "target-l-0".equals(((TrackedTile) t0).label) && !t0.isInvalid());
        assertTrue(t1 instanceof TrackedTile && "target-l-1".equals(((TrackedTile) t1).label) && !t1.isInvalid());
        assertTrue(chunk.heightMapMinimum <= 256, "lighting.complete() must run in finally");
    }

    // -------------------------------------------------------------------------
    // 7. End-to-end consumeId protection on failure via HologramCutService.recover (exhaustive over boolean)
    // -------------------------------------------------------------------------

    @Property(generation = GenerationMode.EXHAUSTIVE)
    @SuppressWarnings("unchecked")
    void failedApplyNeverConsumesEntryIdInDurableJournal(@ForAll boolean failInTeardownReentrancy) throws Exception {
        TestWorld world = TestWorld.create();
        int dim = 7771;
        world.provider.dimensionId = dim;
        int ox = 144, oy = 64, oz = 144;

        Path tempRoot = Files.createTempDirectory("gtmb-cut-atomicity-");
        UUID owner = UUID.randomUUID();
        String consumeId = UUID.randomUUID()
            .toString();
        String requestId = UUID.randomUUID()
            .toString();

        NBTTagCompound before = twoCellEntry(BLOCK_A_NAME, 1, "srv-old-0", BLOCK_B_NAME, 2, "srv-old-1");
        NBTTagCompound target = twoCellEntry(BLOCK_TARGET_NAME, 3, "srv-new-0", BLOCK_TARGET_NAME, 4, "srv-new-1");
        target.setString("id", consumeId);
        target.setLong("sequence", 1L);

        ReentrantTile oldX = new ReentrantTile("srv-old-0");
        ReentrantTile oldY = new ReentrantTile("srv-old-1");
        world.place(ox, oy, oz, blockA, 1, oldX, true);
        world.place(ox + 1, oy, oz, blockB, 2, oldY, true);

        ExternalTile externalC = new ExternalTile("srv-ext-C");
        if (failInTeardownReentrancy) {
            oldX.onInvalidate = () -> world.place(ox + 1, oy, oz, blockC, 1, externalC, false);
        }

        HologramCutStorage storage = new HologramCutStorage(tempRoot, owner);
        NBTTagCompound state = storage.load();
        state.getTagList("entries", 10)
            .appendTag(target.copy());
        NBTTagCompound req = new NBTTagCompound();
        req.setString("id", requestId);
        state.getTagList("requests", 10)
            .appendTag(req);

        NBTTagCompound pending = new NBTTagCompound();
        pending.setTag("entry", target.copy());
        pending.setTag("before", before.copy());
        pending.setInteger("dimension", dim);
        pending.setInteger("x", ox);
        pending.setInteger("y", oy);
        pending.setInteger("z", oz);
        pending.setBoolean("air", false);
        pending.setString("consumeId", consumeId);
        storage.markPending(pending, "paste", requestId, true);
        state.setTag("pending", pending);
        storage.save(state);

        Field worldsField = TestSupport.field(DimensionManager.class, "worlds");
        Map<Integer, WorldServer> worlds = (Map<Integer, WorldServer>) worldsField.get(null);
        WorldServer previousWorld = worlds.put(dim, world);
        if (!failInTeardownReentrancy) {
            HologramCutTiles.readyHook = tile -> {
                if (tile instanceof TrackedTile && "srv-new-1".equals(((TrackedTile) tile).label)) {
                    throw new IllegalStateException("injected service-level ready failure");
                }
            };
        }
        try {
            assertThrows(IOException.class, () -> HologramCutService.recover(storage, state));
        } finally {
            HologramCutTiles.readyHook = null;
            if (previousWorld == null) worlds.remove(dim);
            else worlds.put(dim, previousWorld);
        }

        // Durable journal must STILL contain pending AND the unconsumed entry (consumeId not consumed).
        NBTTagCompound reloaded = storage.load();
        assertTrue(reloaded.hasKey("pending", 10), "pending journal must remain on failure");
        assertNotNull(HologramCutService.find(reloaded, consumeId), "consumeId must NOT be consumed on failure");
        assertNotNull(HologramCutService.find(state, consumeId), "in-memory state must NOT consume consumeId");
        if (failInTeardownReentrancy) {
            assertSame(blockC, world.getBlock(ox + 1, oy, oz));
            assertSame(externalC, world.attachedTile(ox + 1, oy, oz));
        }
    }

    // -------------------------------------------------------------------------
    // 8. Bidirectional effective-TE / tile-NBT validation
    // -------------------------------------------------------------------------

    @Property(tries = 200)
    void bidirectionalTileNbtValidationRejectsMismatchedPayloadsBeforeWrite(
        @ForAll @IntRange(min = 1, max = 5) int count, @ForAll @IntRange(min = 0, max = 4) int rawBadIdx,
        @ForAll @IntRange(min = 0, max = 2) int mismatchKind, @ForAll @IntRange(min = 0, max = 15) int meta)
        throws Exception {
        int badIdx = rawBadIdx % count;
        TestWorld world = TestWorld.create();
        int ox = 160, oy = 64, oz = 160;

        NBTTagCompound before = multiCellEntry(count, BLOCK_A_NAME, 1, "bi-before-");
        List<TrackedTile> originals = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            TrackedTile oldTile = new TrackedTile("bi-before-" + i);
            originals.add(oldTile);
            world.place(ox + i, oy, oz, blockA, 1, oldTile, true);
        }

        NBTTagCompound target = multiCellEntry(count, BLOCK_TARGET_NAME, meta, "bi-target-");
        NBTTagCompound badCell = target.getTagList("cells", 10)
            .getCompoundTagAt(badIdx);
        if (mismatchKind == 0) {
            // Effective-TE block missing required tile NBT payload.
            badCell.removeTag("tile");
        } else if (mismatchKind == 1) {
            // Non-TE block carrying stray tile NBT payload.
            badCell.setString("block", BLOCK_SOLID_NAME);
        } else {
            // GT++ inert frame (hasTileEntity(0) == true, hasEffectiveTileEntity(0) == false) carrying stray tile NBT.
            badCell.setString("block", BLOCK_INERT_FRAME_NAME);
            badCell.setInteger("meta", 0);
        }

        assertThrows(IOException.class, () -> HologramCutWorld.apply(world, target, ox, oy, oz, false, before));

        // Rejected before touching the world: all original blocks and TEs remain completely intact.
        for (int i = 0; i < count; i++) {
            assertSame(blockA, world.getBlock(ox + i, oy, oz));
            assertEquals(1, world.getBlockMetadata(ox + i, oy, oz));
            assertSame(originals.get(i), world.attachedTile(ox + i, oy, oz));
            assertFalse(
                originals.get(i)
                    .isInvalid());
            assertTrue(world.loadedTileEntityList.contains(originals.get(i)));
        }
    }

    // -------------------------------------------------------------------------
    // 9. Normal-return reentrant side-effect detection during mount / loadMultipart / ready
    // -------------------------------------------------------------------------

    @Property(tries = 200)
    void normalReturnMountAndReadySideEffectsFreezeWithoutRestoreMetadata(@ForAll @IntRange(min = 2, max = 5) int count,
        @ForAll @IntRange(min = 0, max = 4) int rawTriggerIdx, @ForAll @IntRange(min = 0, max = 2) int phase,
        @ForAll boolean silentWorldTileOnly) throws Exception {
        int triggerIdx = rawTriggerIdx % count;
        int victimIdx = (triggerIdx + 1) % count;
        TestWorld world = TestWorld.create();
        int ox = 176, oy = 64, oz = 176;
        ExternalTile externalC = new ExternalTile("silent-ext");

        NBTTagCompound before = multiCellEntry(count, BLOCK_A_NAME, 1, "sr-before-");
        for (int i = 0; i < count; i++) {
            world.place(ox + i, oy, oz, blockA, 1, new TrackedTile("sr-before-" + i), true);
        }

        NBTTagCompound target = multiCellEntry(count, BLOCK_TARGET_NAME, 2, "sr-target-");
        if (phase == 2) {
            target.getTagList("cells", 10)
                .getCompoundTagAt(triggerIdx)
                .getCompoundTag("tile")
                .setString("id", "savedMultipart");
        }

        Runnable injectSideEffect = () -> {
            if (silentWorldTileOnly) {
                externalC.setWorldObj(world);
                externalC.xCoord = ox + victimIdx;
                externalC.yCoord = oy;
                externalC.zCoord = oz;
                world.loadedTileEntityList.add(externalC);
            } else {
                world.place(ox + victimIdx, oy, oz, blockC, 3, externalC, false);
            }
        };

        List<TileEntity> mountedTargets = new ArrayList<>();
        TrackedTile.creationObserver = tile -> { if (tile.label.startsWith("sr-target-")) mountedTargets.add(tile); };
        if (phase == 0) {
            TrackedTile.validateHook = tile -> {
                if (("sr-target-" + triggerIdx).equals(tile.label)) injectSideEffect.run();
            };
        } else if (phase == 1) {
            HologramCutTiles.readyHook = tile -> {
                if (tile instanceof TrackedTile && ("sr-target-" + triggerIdx).equals(((TrackedTile) tile).label)) {
                    injectSideEffect.run();
                }
            };
        } else {
            HologramCutWorld.multipartFactoryOverride = (w, tag) -> {
                SilentSideEffectMultipartTile mp = new SilentSideEffectMultipartTile(injectSideEffect);
                mp.setWorldObj(w);
                mp.xCoord = tag.getInteger("x");
                mp.yCoord = tag.getInteger("y");
                mp.zCoord = tag.getInteger("z");
                mountedTargets.add(mp);
                return mp;
            };
        }

        try {
            IOException frozen = assertThrows(
                IOException.class,
                () -> HologramCutWorld.apply(world, target, ox, oy, oz, false, before));
            assertTrue(
                frozen.getMessage()
                    .contains("外部副作用")
                    || frozen.getMessage()
                        .contains("冻结"));
        } finally {
            TrackedTile.validateHook = null;
            HologramCutTiles.readyHook = null;
            HologramCutWorld.multipartFactoryOverride = null;
            TrackedTile.creationObserver = null;
        }

        // Every mounted target tile must be invalidated, detached, and must NOT have reached restoreMetadata.
        int expectedMounted = phase == 0 ? triggerIdx + 1 : count;
        assertEquals(count, mountedTargets.size());
        for (int i = 0; i < expectedMounted; i++) {
            TileEntity t = mountedTargets.get(i);
            assertTrue(t.isInvalid(), "mounted tile " + i + " must be invalidated on silent side-effect freeze");
            assertFalse(world.loadedTileEntityList.contains(t));
            assertFalse(
                world.extraTileList()
                    .contains(t));
            if (t instanceof TrackedTile) {
                assertFalse(
                    ((TrackedTile) t).updateContainingBlockInfoCalled,
                    "restoreMetadata must not run after silent side-effect freeze");
            }
        }
        if (!silentWorldTileOnly) {
            assertSame(blockC, world.getBlock(ox + victimIdx, oy, oz));
            assertEquals(3, world.getBlockMetadata(ox + victimIdx, oy, oz));
            assertSame(externalC, world.attachedTile(ox + victimIdx, oy, oz));
            assertFalse(externalC.isInvalid());
        } else {
            assertTrue(world.loadedTileEntityList.contains(externalC));
            assertFalse(externalC.isInvalid());
        }
    }

    // -------------------------------------------------------------------------
    // 10. Rollback lighting & client block update sync
    // -------------------------------------------------------------------------

    @Property(tries = 200)
    void rollbackAndTeardownFailureRefreshLightingAndClientUpdates(@ForAll @IntRange(min = 1, max = 5) int count,
        @ForAll @IntRange(min = 0, max = 4) int rawFailIdx, @ForAll boolean failInTeardown,
        @ForAll boolean failLightingHook) throws Exception {
        int failIdx = rawFailIdx % count;
        TestWorld world = TestWorld.create();
        world.provider.hasNoSky = false;
        world.failVerticalDirty = failLightingHook;
        int ox = 192, oy = 64, oz = 192;

        NBTTagCompound before = multiCellEntry(count, BLOCK_A_NAME, 1, "rl-before-");
        for (int i = 0; i < count; i++) {
            ReentrantTile oldTile = new ReentrantTile("rl-before-" + i);
            if (failInTeardown && i == failIdx) {
                oldTile.onInvalidate = () -> { throw new IllegalStateException("pure teardown failure"); };
            }
            world.place(ox + i, oy, oz, blockA, 1, oldTile, true);
        }

        Chunk chunk = world.getChunkFromChunkCoords(ox >> 4, oz >> 4);
        chunk.heightMapMinimum = 999;
        world.blockUpdates.clear();

        NBTTagCompound target = multiCellEntry(count, BLOCK_TARGET_NAME, 2, "rl-target-");
        if (!failInTeardown) {
            HologramCutTiles.readyHook = tile -> {
                if (tile instanceof TrackedTile && ("rl-target-" + failIdx).equals(((TrackedTile) tile).label)) {
                    throw new IllegalStateException("pure ready failure");
                }
            };
        }
        try {
            assertThrows(IOException.class, () -> HologramCutWorld.apply(world, target, ox, oy, oz, false, before));
        } finally {
            HologramCutTiles.readyHook = null;
        }

        // Lighting normalized and every rolled-back cell received markBlockForUpdate.
        assertTrue(chunk.heightMapMinimum <= 256, "rollback must finish and complete lighting");
        for (int i = 0; i < count; i++) {
            assertTrue(
                world.blockUpdates.contains(new ChunkPosition(ox + i, oy, oz)),
                "rollback must call markBlockForUpdate for cell " + i);
            assertSame(blockA, world.getBlock(ox + i, oy, oz));
            TileEntity restored = world.attachedTile(ox + i, oy, oz);
            assertTrue(restored instanceof TrackedTile);
            assertEquals("rl-before-" + i, ((TrackedTile) restored).label);
            assertFalse(restored.isInvalid());
        }
    }

    // -------------------------------------------------------------------------
    // 11. Paste teardown pure-exception rollback (prevents recoveryChanges deadlock)
    // -------------------------------------------------------------------------

    @Property(tries = 200)
    void pasteTeardownPureExceptionRollsBackToBeforeForRecovery(@ForAll @IntRange(min = 1, max = 5) int count,
        @ForAll @IntRange(min = 0, max = 4) int rawFailIdx, @ForAll @IntRange(min = 0, max = 15) int beforeMeta)
        throws Exception {
        int failIdx = rawFailIdx % count;
        TestWorld world = TestWorld.create();
        int ox = 208, oy = 64, oz = 208;

        NBTTagCompound before = multiCellEntry(count, BLOCK_A_NAME, beforeMeta, "td-before-");
        for (int i = 0; i < count; i++) {
            ReentrantTile oldTile = new ReentrantTile("td-before-" + i);
            if (i == failIdx) {
                oldTile.onInvalidate = () -> { throw new IllegalStateException("pure paste teardown exception"); };
            }
            world.place(ox + i, oy, oz, blockA, beforeMeta, oldTile, true);
        }

        NBTTagCompound target = multiCellEntry(count, BLOCK_TARGET_NAME, 3, "td-target-");
        assertThrows(IOException.class, () -> HologramCutWorld.apply(world, target, ox, oy, oz, false, before));

        // Rolled back to before (never left as air), and recoveryChanges() stays unblocked.
        for (int i = 0; i < count; i++) {
            assertSame(blockA, world.getBlock(ox + i, oy, oz));
            assertEquals(beforeMeta, world.getBlockMetadata(ox + i, oy, oz));
            TileEntity restored = world.attachedTile(ox + i, oy, oz);
            assertTrue(restored instanceof TrackedTile);
            assertEquals("td-before-" + i, ((TrackedTile) restored).label);
            assertFalse(restored.isInvalid());
            assertTrue(world.loadedTileEntityList.contains(restored));
        }
        NBTTagCompound changes = HologramCutWorld
            .recoveryChanges(world, before, target, ox, oy, oz, false, HologramCutWorld.Recovery.COMMIT);
        assertNotNull(changes);
        assertEquals(
            count,
            changes.getTagList("cells", 10)
                .tagCount());
    }

    // -------------------------------------------------------------------------
    // 12. HologramCutTiles.ready() post-hook and post-AEBaseTile.onReady() invalidation guard (exhaustive)
    // -------------------------------------------------------------------------

    @Property(generation = GenerationMode.EXHAUSTIVE)
    void readyGuardsProxyAfterHookAndAeOnReadyInvalidation(@ForAll boolean preInvalid, @ForAll boolean invalidateInHook,
        @ForAll boolean invalidateInAeOnReady) {
        SelfInvalidatingAeTile tile = new SelfInvalidatingAeTile(invalidateInAeOnReady);
        if (preInvalid) tile.invalidate();
        AtomicInteger hookCalls = new AtomicInteger();
        HologramCutTiles.readyHook = t -> {
            hookCalls.incrementAndGet();
            if (invalidateInHook) t.invalidate();
        };
        try {
            HologramCutTiles.ready(tile);
        } finally {
            HologramCutTiles.readyHook = null;
        }

        if (preInvalid) {
            assertEquals(0, hookCalls.get());
            assertFalse(tile.onReadyCalled);
            assertFalse(tile.getProxyCalled);
        } else if (invalidateInHook) {
            assertEquals(1, hookCalls.get());
            assertFalse(tile.onReadyCalled, "AEBaseTile.onReady() must be skipped if readyHook invalidated the tile");
            assertFalse(tile.getProxyCalled, "getProxy() must be skipped if readyHook invalidated the tile");
        } else if (invalidateInAeOnReady) {
            assertEquals(1, hookCalls.get());
            assertTrue(tile.onReadyCalled);
            assertFalse(tile.getProxyCalled, "getProxy() must be skipped if AEBaseTile.onReady() invalidated the tile");
        } else {
            assertEquals(1, hookCalls.get());
            assertTrue(tile.onReadyCalled);
            assertTrue(tile.getProxyCalled);
        }
    }

    // -------------------------------------------------------------------------
    // 13. Unapproved recovery (approved == false) rollback prevents bare replacement blocks
    // -------------------------------------------------------------------------

    @Property(tries = 200)
    @SuppressWarnings("unchecked")
    void unapprovedRecoveryFailureRollsBackToCandidateWithoutBareBlocks(@ForAll @IntRange(min = 1, max = 4) int count,
        @ForAll @IntRange(min = 0, max = 3) int rawFailIdx, @ForAll @IntRange(min = 0, max = 15) int candMeta,
        @ForAll @IntRange(min = 0, max = 15) int origMeta) throws Exception {
        int failIdx = rawFailIdx % count;
        TestWorld world = TestWorld.create();
        int dim = 7772;
        world.provider.dimensionId = dim;
        int ox = 224, oy = 64, oz = 224;

        UUID owner = UUID.randomUUID();
        String requestId = UUID.randomUUID()
            .toString();

        NBTTagCompound orig = multiCellEntry(count, BLOCK_A_NAME, origMeta, "unapp-orig-");
        NBTTagCompound candidate = multiCellEntry(count, BLOCK_TARGET_NAME, candMeta, "unapp-cand-");
        for (int i = 0; i < count; i++) {
            world.place(ox + i, oy, oz, blockTarget, candMeta, new TrackedTile("unapp-cand-" + i), true);
        }

        HologramCutStorage storage = new HologramCutStorage(sharedStorageRoot, owner);
        NBTTagCompound state = storage.load();
        NBTTagCompound pending = new NBTTagCompound();
        pending.setTag("entry", orig.copy());
        pending.setTag("candidate", candidate.copy());
        pending.setInteger("dimension", dim);
        pending.setInteger("x", ox);
        pending.setInteger("y", oy);
        pending.setInteger("z", oz);
        pending.setBoolean("air", false);
        storage.markPending(pending, "paste", requestId, false);
        state.setTag("pending", pending);
        storage.save(state);

        Field worldsField = TestSupport.field(DimensionManager.class, "worlds");
        Map<Integer, WorldServer> worlds = (Map<Integer, WorldServer>) worldsField.get(null);
        WorldServer previousWorld = worlds.put(dim, world);
        HologramCutTiles.readyHook = tile -> {
            if (tile instanceof TrackedTile && ("unapp-orig-" + failIdx).equals(((TrackedTile) tile).label)) {
                throw new IllegalStateException("injected unapproved recovery ready failure");
            }
        };
        try {
            assertThrows(IOException.class, () -> HologramCutService.recover(storage, state));
        } finally {
            HologramCutTiles.readyHook = null;
            if (previousWorld == null) worlds.remove(dim);
            else worlds.put(dim, previousWorld);
        }

        // World must roll back to candidate (zero bare blockA without TEs), and recoveryChanges remains unblocked.
        for (int i = 0; i < count; i++) {
            assertSame(blockTarget, world.getBlock(ox + i, oy, oz));
            assertEquals(candMeta, world.getBlockMetadata(ox + i, oy, oz));
            TileEntity restored = world.attachedTile(ox + i, oy, oz);
            assertTrue(restored instanceof TrackedTile);
            assertEquals("unapp-cand-" + i, ((TrackedTile) restored).label);
            assertFalse(restored.isInvalid());
            assertTrue(world.loadedTileEntityList.contains(restored));
        }
        NBTTagCompound retryChanges = HologramCutWorld
            .recoveryChanges(world, orig, candidate, ox, oy, oz, false, HologramCutWorld.Recovery.ROLLBACK);
        assertNotNull(retryChanges);
        assertEquals(
            count,
            retryChanges.getTagList("cells", 10)
                .tagCount());
    }

    enum InventoryChange {
        NONE,
        DETACHED_WRITE,
        DURING_PLACEMENT
    }

    @Property(generation = GenerationMode.EXHAUSTIVE)
    void candidateInventoryNeverRewritesItsOwnEvidence(@ForAll InventoryChange change,
        @ForAll @IntRange(min = 0, max = 1) int offset) throws Exception {
        TestWorld world = TestWorld.create();
        int x = 15 + offset;
        TrackedTile original = new TrackedTile("original");
        world.place(x, 64, 0, blockA, 1, original, false);
        NBTTagCompound target = multiCellEntry(2, BLOCK_TARGET_NAME, 2, "candidate-");
        NBTTagCompound tile = target.getTagList("cells", 10)
            .getCompoundTagAt(offset)
            .getCompoundTag("tile");
        NBTTagCompound inventory = new NBTTagCompound();
        inventory.setString("item", "private-before");
        tile.setTag("inventory", inventory);
        tile.setBoolean("unstable", change == InventoryChange.DETACHED_WRITE);
        NBTTagCompound untouched = (NBTTagCompound) target.copy();
        HologramCutWorld.Edit edit = new HologramCutWorld.Edit(world, target, 15, 64, 0);
        IOException failure = null;
        if (change == InventoryChange.DETACHED_WRITE) {
            failure = assertThrows(IOException.class, () -> edit.stage(target));
            edit.restoreOwned(target);
        } else {
            edit.stage(target);
            TrackedTile candidate = (TrackedTile) world.attachedTile(x, 64, 0);
            if (change == InventoryChange.DURING_PLACEMENT) {
                candidate.inventory.setString("item", "private-after");
                assertThrows(IOException.class, () -> edit.verifyStaged(target));
                failure = assertThrows(IOException.class, () -> edit.restoreOwned(target));
                assertSame(candidate, world.attachedTile(x, 64, 0));
                assertEquals("private-after", candidate.inventory.getString("item"));
            } else {
                edit.verifyStaged(target);
                edit.restoreOwned(target);
            }
        }
        if (failure != null) {
            assertTrue(
                failure.getMessage()
                    .contains(BLOCK_TARGET_NAME));
            assertFalse(
                failure.getMessage()
                    .contains("inventory"));
            String diagnostic = failure.getCause()
                .getMessage();
            assertTrue(diagnostic.contains("path=$/inventory/item"));
            assertFalse(diagnostic.contains("private-"));
        }
        if (change != InventoryChange.DURING_PLACEMENT) {
            assertSame(original, world.attachedTile(x, 64, 0));
            assertTrue(world.loadedTileEntityList.contains(original));
            assertEquals(1, world.loadedTileEntityList.size());
            assertSame(Blocks.air, world.getBlock(16 - offset, 64, 0));
        }
        assertEquals(untouched, target);
    }

    // -------------------------------------------------------------------------
    // Helpers & Test Fixtures
    // -------------------------------------------------------------------------

    private static NBTTagCompound twoCellEntry(String block0, int meta0, String label0, String block1, int meta1,
        String label1) {
        NBTTagCompound entry = new NBTTagCompound();
        entry.setInteger("sizeX", 2);
        entry.setInteger("sizeY", 1);
        entry.setInteger("sizeZ", 1);
        entry.setInteger("selectionVersion", 1);
        entry.setInteger("selectedCells", 2);
        NBTTagList cells = new NBTTagList();
        cells.appendTag(tileCell(0, 0, 0, block0, meta0, label0));
        cells.appendTag(tileCell(1, 0, 0, block1, meta1, label1));
        entry.setTag("cells", cells);
        return entry;
    }

    private static NBTTagCompound multiCellEntry(int count, String blockName, int meta, String labelPrefix) {
        NBTTagCompound entry = new NBTTagCompound();
        entry.setInteger("sizeX", count);
        entry.setInteger("sizeY", 1);
        entry.setInteger("sizeZ", 1);
        entry.setInteger("selectionVersion", 1);
        entry.setInteger("selectedCells", count);
        NBTTagList cells = new NBTTagList();
        for (int i = 0; i < count; i++) {
            cells.appendTag(tileCell(i, 0, 0, blockName, meta, labelPrefix + i));
        }
        entry.setTag("cells", cells);
        return entry;
    }

    private static NBTTagCompound tileCell(int x, int y, int z, String blockName, int meta, String label) {
        NBTTagCompound cell = new NBTTagCompound();
        cell.setInteger("x", x);
        cell.setInteger("y", y);
        cell.setInteger("z", z);
        cell.setString("block", blockName);
        cell.setInteger("meta", meta);
        NBTTagCompound tile = new NBTTagCompound();
        tile.setString("id", TILE_ID_TRACKED);
        tile.setInteger("x", x);
        tile.setInteger("y", y);
        tile.setInteger("z", z);
        tile.setString("label", label);
        cell.setTag("tile", tile);
        return cell;
    }

    public static final class TestTileBlock extends Block {

        boolean tileBearing;

        private TestTileBlock() {
            super(Material.rock);
        }

        @Override
        public boolean hasTileEntity(int metadata) {
            return tileBearing;
        }
    }

    public static class TrackedTile extends TileEntity {

        static volatile java.util.function.Consumer<TrackedTile> creationObserver;
        static volatile java.util.function.Consumer<TrackedTile> validateHook;

        String label = "";
        NBTTagCompound inventory;
        boolean unstable;
        int writes;
        boolean failOnValidate;
        boolean failOnInvalidate;
        boolean failOnUpdateContainingBlockInfo;
        boolean updateContainingBlockInfoCalled;

        public TrackedTile() {}

        TrackedTile(String label) {
            this.label = label;
        }

        @Override
        public void readFromNBT(NBTTagCompound tag) {
            super.readFromNBT(tag);
            label = tag.getString("label");
            if (tag.hasKey("inventory", 10)) inventory = tag.getCompoundTag("inventory");
            unstable = tag.getBoolean("unstable");
            failOnValidate = tag.getBoolean("failOnValidate");
            failOnInvalidate = tag.getBoolean("failOnInvalidate");
            failOnUpdateContainingBlockInfo = tag.getBoolean("failOnUpdateContainingBlockInfo");
            java.util.function.Consumer<TrackedTile> observer = creationObserver;
            if (observer != null) observer.accept(this);
        }

        @Override
        public void writeToNBT(NBTTagCompound tag) {
            super.writeToNBT(tag);
            tag.setString("id", TILE_ID_TRACKED);
            tag.setString("label", label);
            if (inventory != null) {
                if (unstable && ++writes == 2) inventory.setString("item", "private-after");
                tag.setTag("inventory", inventory); // Deliberately export a mutable child by reference.
            }
        }

        @Override
        public void validate() {
            super.validate();
            java.util.function.Consumer<TrackedTile> hook = validateHook;
            if (hook != null) hook.accept(this);
            if (failOnValidate) throw new IllegalStateException("injected validate failure for " + label);
        }

        @Override
        public void invalidate() {
            super.invalidate();
            if (failOnInvalidate) throw new IllegalStateException("injected invalidate failure for " + label);
        }

        @Override
        public void updateContainingBlockInfo() {
            updateContainingBlockInfoCalled = true;
            super.updateContainingBlockInfo();
            if (failOnUpdateContainingBlockInfo)
                throw new IllegalStateException("injected restoreMetadata failure for " + label);
        }
    }

    public static final class ReentrantTile extends TrackedTile {

        Runnable onInvalidate;

        ReentrantTile(String label) {
            super(label);
        }

        @Override
        public void invalidate() {
            super.invalidate();
            if (onInvalidate != null) onInvalidate.run();
        }
    }

    public static final class ExternalTile extends TileEntity {

        final String marker;

        ExternalTile(String marker) {
            this.marker = marker;
        }
    }

    public static final class FailingMultipartTile extends TileEntity {

        public void onChunkLoad() {
            throw new IllegalStateException("injected loadMultipart failure");
        }
    }

    public static final class SilentSideEffectMultipartTile extends TileEntity {

        private final Runnable sideEffect;

        SilentSideEffectMultipartTile(Runnable sideEffect) {
            this.sideEffect = sideEffect;
        }

        public void onChunkLoad() {
            if (sideEffect != null) sideEffect.run();
        }
    }

    public static final class SelfInvalidatingAeTile extends AEBaseTile implements IGridProxyable {

        private final boolean invalidateInOnReady;
        boolean onReadyCalled;
        boolean getProxyCalled;

        SelfInvalidatingAeTile(boolean invalidateInOnReady) {
            this.invalidateInOnReady = invalidateInOnReady;
        }

        @Override
        public void onReady() {
            onReadyCalled = true;
            if (invalidateInOnReady) invalidate();
        }

        @Override
        public AENetworkProxy getProxy() {
            getProxyCalled = true;
            return null;
        }

        @Override
        public DimensionalCoord getLocation() {
            return null;
        }

        @Override
        public void gridChanged() {}

        @Override
        public IGridNode getGridNode(ForgeDirection dir) {
            return null;
        }

        @Override
        public AECableType getCableConnectionType(ForgeDirection dir) {
            return AECableType.NONE;
        }

        @Override
        public void securityBreak() {}
    }

    private static final class TestWorld extends WorldServer {

        boolean failLightUpdate;
        boolean failBlockUpdate;
        boolean failVerticalDirty;
        List<ChunkPosition> blockUpdates;

        private TestWorld() {
            super(null, null, "cut atomicity fixture", 0, null, null);
        }

        @SuppressWarnings("unchecked")
        static TestWorld create() throws Exception {
            TestWorld world = (TestWorld) unsafe.allocateInstance(TestWorld.class);
            TestSupport.set(World.class, world, "provider", new WorldProviderSurface());
            world.provider.hasNoSky = true;
            world.loadedTileEntityList = new ArrayList<>();
            world.blockUpdates = new ArrayList<>();
            setExtraTileList(world, new ArrayList<>());
            AnvilChunkLoader loader = new AnvilChunkLoader(sharedAnvilDir.toFile());
            world.theChunkProviderServer = new ChunkProviderServer(world, loader, null) {

                @Override
                public Chunk loadChunk(int x, int z) {
                    return world.getChunkFromChunkCoords(x, z);
                }

                @Override
                public boolean chunkExists(int x, int z) {
                    return world.fixtureLoaded(x, z) != null;
                }
            };
            TestSupport.set(World.class, world, "chunkProvider", world.theChunkProviderServer);
            return world;
        }

        private static void setExtraTileList(WorldServer world, List<TileEntity> list) {
            for (String name : new String[] { "addedTileEntityList", "field_147484_a", "field_147483_b" }) {
                try {
                    Field f = World.class.getDeclaredField(name);
                    f.setAccessible(true);
                    f.set(world, list);
                } catch (ReflectiveOperationException ignored) {}
            }
        }

        @SuppressWarnings("unchecked")
        List<TileEntity> extraTileList() {
            for (String name : new String[] { "addedTileEntityList", "field_147484_a", "field_147483_b" }) {
                try {
                    Field f = World.class.getDeclaredField(name);
                    f.setAccessible(true);
                    Object v = f.get(this);
                    if (v instanceof List<?>) return (List<TileEntity>) v;
                } catch (ReflectiveOperationException ignored) {}
            }
            return Collections.emptyList();
        }

        Chunk fixtureLoaded(int x, int z) {
            return (Chunk) theChunkProviderServer.loadedChunkHashMap.getValueByKey(ChunkCoordIntPair.chunkXZ2Int(x, z));
        }

        @Override
        public Chunk getChunkFromChunkCoords(int x, int z) {
            Chunk loaded = fixtureLoaded(x, z);
            if (loaded == null) {
                loaded = new Chunk(this, x, z);
                loaded.isChunkLoaded = true;
                theChunkProviderServer.loadedChunkHashMap.add(ChunkCoordIntPair.chunkXZ2Int(x, z), loaded);
            }
            return loaded;
        }

        @Override
        public Block getBlock(int x, int y, int z) {
            return getChunkFromChunkCoords(x >> 4, z >> 4).getBlock(x & 15, y, z & 15);
        }

        @Override
        public int getBlockMetadata(int x, int y, int z) {
            return getChunkFromChunkCoords(x >> 4, z >> 4).getBlockMetadata(x & 15, y, z & 15);
        }

        TileEntity attachedTile(int x, int y, int z) {
            return getChunkFromChunkCoords(x >> 4, z >> 4).chunkTileEntityMap.get(new ChunkPosition(x & 15, y, z & 15));
        }

        void place(int x, int y, int z, Block block, int meta, TileEntity tile, boolean alsoInExtraList) {
            Chunk chunk = getChunkFromChunkCoords(x >> 4, z >> 4);
            ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
            if (sections[y >> 4] == null && block != Blocks.air) {
                sections[y >> 4] = new ExtendedBlockStorage(y & ~15, !provider.hasNoSky);
            }
            if (sections[y >> 4] != null) {
                sections[y >> 4].func_150818_a(x & 15, y & 15, z & 15, block);
                sections[y >> 4].setExtBlockMetadata(x & 15, y & 15, z & 15, meta);
            }
            if (tile != null) {
                tile.setWorldObj(this);
                tile.xCoord = x;
                tile.yCoord = y;
                tile.zCoord = z;
                tile.validate();
                chunk.chunkTileEntityMap.put(new ChunkPosition(x & 15, y, z & 15), tile);
                if (!loadedTileEntityList.contains(tile)) loadedTileEntityList.add(tile);
                if (alsoInExtraList) {
                    List<TileEntity> extra = extraTileList();
                    if (!extra.contains(tile)) extra.add(tile);
                }
            }
        }

        void clearToAir(int x, int y, int z) {
            Chunk chunk = getChunkFromChunkCoords(x >> 4, z >> 4);
            chunk.chunkTileEntityMap.remove(new ChunkPosition(x & 15, y, z & 15));
            ExtendedBlockStorage[] sections = chunk.getBlockStorageArray();
            if (sections[y >> 4] != null) {
                sections[y >> 4].func_150818_a(x & 15, y & 15, z & 15, Blocks.air);
                sections[y >> 4].setExtBlockMetadata(x & 15, y & 15, z & 15, 0);
            }
        }

        @Override
        public void markBlocksDirtyVertical(int x, int z, int y1, int y2) {
            if (failVerticalDirty) throw new IllegalStateException("injected markBlocksDirtyVertical failure");
        }

        @Override
        public boolean func_147451_t(int x, int y, int z) {
            if (failLightUpdate) throw new IllegalStateException("injected func_147451_t failure");
            return false;
        }

        @Override
        public void markBlockForUpdate(int x, int y, int z) {
            if (blockUpdates != null) blockUpdates.add(new ChunkPosition(x, y, z));
            if (failBlockUpdate) throw new IllegalStateException("injected markBlockForUpdate failure");
        }
    }
}
