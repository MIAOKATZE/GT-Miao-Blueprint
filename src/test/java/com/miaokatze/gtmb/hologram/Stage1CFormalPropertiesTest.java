// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.zip.CRC32;
import java.util.zip.Deflater;
import java.util.zip.GZIPOutputStream;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;
import net.jqwik.api.lifecycle.BeforeContainer;
import net.minecraft.block.Block;
import net.minecraft.block.BlockAir;
import net.minecraft.block.BlockChest;
import net.minecraft.block.BlockHopper;
import net.minecraft.block.BlockStone;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.ObjectIntIdentityMap;
import net.minecraft.util.RegistryNamespaced;
import net.minecraft.util.RegistrySimple;
import net.minecraft.world.World;

import com.miaokatze.gtmb.api.ClientRendering;
import com.miaokatze.gtmb.api.CutTransforms;
import com.miaokatze.gtmb.hologram.HologramBlueprintResources.ExactKey;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintNbt;

import gtPlusPlus.core.block.base.BasicBlock;
import gtPlusPlus.core.block.base.BlockBaseModular;

/**
 * Stage 1C Batch 1 formal property & regression suite covering:
 * #146 GT++ inert frame tile-entity exemption,
 * ①② hopper/vanilla UNREPRESENTABLE transform guards across all 48 octahedral poses,
 * ⑤ quantity/overflow guards in HologramPrepaidMaterials & HologramMaterialReservations,
 * ⑥ strict single-member GZIP boundaries,
 * ⑦ chest vs. trapped_chest parity without cross-payment.
 */
class Stage1CFormalPropertiesTest {

    private static final List<CutTransforms.Transform> ALL_48_TRANSFORMS = buildAll48Transforms();
    private static sun.misc.Unsafe unsafe;
    private static Item testItem;
    private static Item sensorItem;
    private static Block chestBlock;
    private static Block trappedChestBlock;
    private static Item chestItem;
    private static Item trappedChestItem;

    private static List<CutTransforms.Transform> buildAll48Transforms() {
        Map<String, CutTransforms.Transform> map = new LinkedHashMap<>();
        for (int rot = 0; rot < 4; rot++) {
            for (int tx = 0; tx < 4; tx++) {
                for (int tz = 0; tz < 4; tz++) {
                    for (int m = 0; m < 8; m++) {
                        CutTransforms.Transform t = new CutTransforms.Transform(rot, tx, tz, m);
                        map.putIfAbsent(Arrays.toString(t.matrix()), t);
                    }
                }
            }
        }
        return Collections.unmodifiableList(new ArrayList<>(map.values()));
    }

    @BeforeContainer
    @SuppressWarnings("unchecked")
    static void initPlainJvmRegistries() throws Exception {
        Field unsafeField = TestSupport.field(sun.misc.Unsafe.class, "theUnsafe");
        unsafe = (sun.misc.Unsafe) unsafeField.get(null);

        Field mapField = TestSupport.field(RegistrySimple.class, "registryObjects");
        Map<Object, Object> blockMap = (Map<Object, Object>) mapField.get(Block.blockRegistry);
        Field idMapField = TestSupport.field(RegistryNamespaced.class, "underlyingIntegerMap");
        ObjectIntIdentityMap blockIds = (ObjectIntIdentityMap) idMapField.get(Block.blockRegistry);

        ensureBlock(blockMap, blockIds, 0, "minecraft:air", BlockAir.class);
        ensureBlock(blockMap, blockIds, 1, "minecraft:stone", BlockStone.class);
        chestBlock = ensureBlock(blockMap, blockIds, 54, "minecraft:chest", BlockChest.class);
        trappedChestBlock = ensureBlock(blockMap, blockIds, 146, "minecraft:trapped_chest", BlockChest.class);
        ensureBlock(blockMap, blockIds, 154, "minecraft:hopper", BlockHopper.class);

        ensureItem("minecraft:feather", 288, Item.class);
        testItem = ensureItem("gtmb:stage1c_test_item", 29200, Item.class);
        testItem.setMaxStackSize(64);
        sensorItem = ensureItem("gtmb:stage1c_sensor_card", 29201, loadOrStubSensorCardClass());

        chestItem = ensureBlockItem(chestBlock, "minecraft:chest", 54);
        trappedChestItem = ensureBlockItem(trappedChestBlock, "minecraft:trapped_chest", 146);
    }

    private static Block ensureBlock(Map<Object, Object> blockMap, ObjectIntIdentityMap blockIds, int id, String name,
        Class<? extends Block> type) throws Exception {
        Block block = (Block) blockMap.get(name);
        if (block == null) {
            block = (Block) unsafe.allocateInstance(type);
            blockMap.put(name, block);
        }
        if (block instanceof net.minecraft.block.BlockContainer) {
            TestSupport.field(Block.class, "isBlockContainer")
                .setBoolean(block, true);
        }
        if (block instanceof net.minecraft.block.ITileEntityProvider) {
            TestSupport.field(Block.class, "isTileProvider")
                .setBoolean(block, true);
        }
        if (blockIds.func_148747_b(block) < 0) {
            blockIds.func_148746_a(block, id);
        }
        return block;
    }

    @SuppressWarnings("unchecked")
    private static Item ensureBlockItem(Block block, String name, int defaultId) throws Exception {
        Item existing = Item.getItemFromBlock(block);
        if (existing != null) return existing;
        int id = Block.getIdFromBlock(block);
        if (id < 0) id = defaultId;
        ItemBlock item = (ItemBlock) unsafe.allocateInstance(ItemBlock.class);
        Field blockField = TestSupport.field(ItemBlock.class, "field_150939_a");
        blockField.set(item, block);
        bindItemRegistry(item, name, id);
        return item;
    }

    @SuppressWarnings("unchecked")
    private static Item ensureItem(String name, int id, Class<?> itemClass) throws Exception {
        Object existing = Item.itemRegistry.getObject(name);
        if (existing instanceof Item) return (Item) existing;
        Item instance = (Item) unsafe.allocateInstance(itemClass);
        bindItemRegistry(instance, name, id);
        return instance;
    }

    @SuppressWarnings("unchecked")
    private static void bindItemRegistry(Item instance, String name, int id) throws Exception {
        Field delegateField = TestSupport.field(Item.class, "delegate");
        delegateField.set(instance, new cpw.mods.fml.common.registry.RegistryDelegate<Item>() {

            @Override
            public Item get() {
                return instance;
            }

            @Override
            public String name() {
                return name;
            }

            @Override
            public Class<Item> type() {
                return Item.class;
            }
        });
        Field mapField = TestSupport.field(RegistrySimple.class, "registryObjects");
        Map<Object, Object> itemMap = (Map<Object, Object>) mapField.get(Item.itemRegistry);
        itemMap.put(name, instance);
        Field idMapField = TestSupport.field(RegistryNamespaced.class, "underlyingIntegerMap");
        ObjectIntIdentityMap itemIds = (ObjectIntIdentityMap) idMapField.get(Item.itemRegistry);
        if (itemIds.func_148745_a(id) == null) {
            itemIds.func_148746_a(instance, id);
        }
    }

    private static Class<?> loadOrStubSensorCardClass() {
        String name = "shedar.mods.ic2.nuclearcontrol.items.ItemCardReactorSensorLocation";
        try {
            return Class.forName(name);
        } catch (Throwable unavailable) {
            org.objectweb.asm.ClassWriter cw = new org.objectweb.asm.ClassWriter(0);
            cw.visit(
                org.objectweb.asm.Opcodes.V1_8,
                org.objectweb.asm.Opcodes.ACC_PUBLIC,
                name.replace('.', '/'),
                null,
                "net/minecraft/item/Item",
                null);
            cw.visitEnd();
            byte[] bytecode = cw.toByteArray();
            return new ClassLoader(Stage1CFormalPropertiesTest.class.getClassLoader()) {

                Class<?> define() {
                    return defineClass(name, bytecode, 0, bytecode.length);
                }
            }.define();
        }
    }

    // =========================================================================
    // #146 GT++ inert frame tile-entity exemption
    // =========================================================================

    @Example
    void gtppInertFrameExemptsOnlyExactFrameMetaZero() throws Exception {
        Field provider = TestSupport.field(Block.class, "isTileProvider");

        BlockBaseModular frame = (BlockBaseModular) unsafe.allocateInstance(BlockBaseModular.class);
        frame.blockType = BasicBlock.BlockTypes.FRAME;
        provider.setBoolean(frame, true);

        assertFalse(HologramFrameSupport.hasEffectiveTileEntity(null, 0));
        assertFalse(HologramFrameSupport.hasEffectiveTileEntity(Blocks.stone, 0));
        assertTrue(frame.hasTileEntity(0));
        assertTrue(HologramFrameSupport.inertFrameBlock(frame, 0));
        assertFalse(
            HologramFrameSupport.hasEffectiveTileEntity(frame, 0),
            "Exact GT++ BlockBaseModular FRAME meta 0 must not be treated as having an effective TileEntity");
        for (int meta = 1; meta < 16; meta++) {
            assertTrue(
                HologramFrameSupport.hasEffectiveTileEntity(frame, meta),
                "Non-zero meta on GT++ frame must remain protected as a tile entity");
        }

        BlockBaseModular standard = (BlockBaseModular) unsafe.allocateInstance(BlockBaseModular.class);
        standard.blockType = BasicBlock.BlockTypes.STANDARD;
        provider.setBoolean(standard, true);
        assertTrue(
            HologramFrameSupport.hasEffectiveTileEntity(standard, 0),
            "Non-frame BlockBaseModular must keep effective TileEntity protection");

        TileFrameSubclass subclass = (TileFrameSubclass) unsafe.allocateInstance(TileFrameSubclass.class);
        subclass.blockType = BasicBlock.BlockTypes.FRAME;
        provider.setBoolean(subclass, true);
        assertTrue(
            HologramFrameSupport.hasEffectiveTileEntity(subclass, 0),
            "Subclass of BlockBaseModular must keep effective TileEntity protection");
    }

    @Property(tries = 200)
    void gtppInertFrameDecisionAndMultiChainConsistency(@ForAll @IntRange(min = 0, max = 15) int meta,
        @ForAll("blockTypes") BasicBlock.BlockTypes blockType, @ForAll boolean tileProvider,
        @ForAll boolean useSubclass) throws Exception {
        Field provider = TestSupport.field(Block.class, "isTileProvider");
        BlockBaseModular block = useSubclass ? (TileFrameSubclass) unsafe.allocateInstance(TileFrameSubclass.class)
            : (BlockBaseModular) unsafe.allocateInstance(BlockBaseModular.class);
        block.blockType = blockType;
        provider.setBoolean(block, tileProvider);

        boolean expectedInert = !useSubclass && meta == 0 && blockType == BasicBlock.BlockTypes.FRAME;
        boolean rawHasTile = block.hasTileEntity(meta);
        boolean expectedEffective = rawHasTile && !expectedInert;

        assertEquals(expectedInert, HologramFrameSupport.inertFrameBlock(block, meta));
        assertEquals(expectedEffective, HologramFrameSupport.hasEffectiveTileEntity(block, meta));
        assertEquals(
            expectedEffective,
            HologramBlueprintOwnership.hasEffectiveTileEntity(block, meta),
            "Client/API bridge must match HologramFrameSupport.hasEffectiveTileEntity");

        ClientRendering.Adapter defaultClientAdapter = candidate -> true;
        assertEquals(
            expectedEffective,
            defaultClientAdapter.requiresTile(block, meta),
            "ClientRendering.Adapter.requiresTile must agree with HologramFrameSupport.hasEffectiveTileEntity");
        if (expectedInert) {
            assertFalse(
                defaultClientAdapter.requiresTile(block, meta),
                "GT++ inert frame meta 0 must never require a TileEntity on client preview");
        }
        assertFalse(HologramBlueprintOwnership.hasEffectiveTileEntity(null, meta));
        assertFalse(HologramBlueprintOwnership.hasEffectiveTileEntity(Blocks.stone, meta));
    }

    @Provide
    Arbitrary<BasicBlock.BlockTypes> blockTypes() {
        return Arbitraries.of(BasicBlock.BlockTypes.values());
    }

    private static final class TileFrameSubclass extends BlockBaseModular {

        private TileFrameSubclass() {
            super("test", "test", net.minecraft.block.material.Material.iron, BasicBlock.BlockTypes.FRAME, 0, 0);
        }

        @Override
        public TileEntity createNewTileEntity(World world, int meta) {
            return new TileEntity();
        }
    }

    // =========================================================================
    // ①② Exhaustive 48 transforms x 16 metadata for Hopper + meta 2 X90 guard
    // =========================================================================

    @Example
    void hopperExhaustive48TransformsBy16MetaNeverProducesUpOrMutatesOnUnrepresentable() {
        assertEquals(48, ALL_48_TRANSFORMS.size(), "Signed permutation group must have 48 elements");
        for (CutTransforms.Transform pose : ALL_48_TRANSFORMS) {
            int up = pose.direction(1);
            for (int meta = 0; meta < 16; meta++) {
                int face = meta & 7;
                boolean expectedRepresentable = up == 1 && face < 6 && face != 1 && pose.direction(face) != 1;

                int strictResult = HologramCutTransformMetadata
                    .placementMetadata(Blocks.hopper, "minecraft:hopper", meta, pose);
                CutTransforms.State nonStrictState = new CutTransforms.State(
                    Blocks.hopper,
                    meta,
                    null,
                    0,
                    0,
                    0,
                    0,
                    0,
                    0);
                int applyResult = HologramCutTransformMetadata.applyResult(nonStrictState, pose);

                CutTransforms.State applyState = new CutTransforms.State(Blocks.hopper, meta, null, 0, 0, 0, 0, 0, 0);
                boolean applied = HologramCutTransformMetadata.apply(applyState, pose);

                CutTransforms.State dirState = new CutTransforms.State(Blocks.hopper, meta, null, 0, 0, 0, 0, 0, 0);
                boolean dirApplied = HologramCutTransformDirections.apply(dirState, pose);

                if (expectedRepresentable) {
                    int expectedMeta = (meta & ~7) | pose.direction(face);
                    assertEquals(expectedMeta, strictResult);
                    assertEquals(expectedMeta, applyResult);
                    assertEquals(expectedMeta, nonStrictState.metadata);
                    assertTrue(applied);
                    assertEquals(expectedMeta, applyState.metadata);
                    assertTrue(dirApplied);
                    assertEquals(expectedMeta, dirState.metadata);
                    assertTrue((expectedMeta & 7) != 1, "Hopper must never point UP");
                } else {
                    assertEquals(HologramCutTransformMetadata.UNREPRESENTABLE, strictResult);
                    assertEquals(HologramCutTransformMetadata.UNREPRESENTABLE, applyResult);
                    assertEquals(meta, nonStrictState.metadata, "UNREPRESENTABLE must not mutate state.metadata");
                    assertFalse(applied, "apply() must not report UNREPRESENTABLE as true");
                    assertEquals(meta, applyState.metadata, "apply() must not mutate state.metadata on reject");
                    assertFalse(dirApplied, "Directions.apply() must not report UNREPRESENTABLE as true");
                    assertEquals(meta, dirState.metadata, "Directions.apply() must not mutate state.metadata");
                }
            }
        }
    }

    @Example
    void hopperMeta2VerticalX90ThrowsIoExceptionWithoutMutatingMetadata() throws IOException {
        HologramBlockTransforms.Data data = new HologramBlockTransforms.Data(Blocks.hopper, "", 2, null, null);
        assertThrows(IOException.class, () -> HologramBlockTransforms.turn(data, true));
        assertEquals(2, data.metadata, "Failed X90 turn must leave data.metadata untouched");

        HologramBlockTransforms.Data horizontal = HologramBlockTransforms.turn(data, false);
        assertEquals(HologramCutTransformDirections.Y90.direction(2), horizontal.metadata);
        assertTrue((horizontal.metadata & 7) != 1);
    }

    // =========================================================================
    // ⑤ Quantity & overflow guards (jqwik >= 200 tries)
    // =========================================================================

    @Property(tries = 200)
    void prepaidMaterialsRejectsNegativesAndGuardsTruncationAndOverflow(
        @ForAll @LongRange(min = Long.MIN_VALUE, max = -1L) long negativeLong,
        @ForAll @IntRange(min = Integer.MIN_VALUE, max = -1) int negativeInt,
        @ForAll @LongRange(min = 1L, max = 1_000_000L) long positiveDelta) throws Exception {
        ItemStack sample = new ItemStack(testItem, 1, 0);

        // Demand.add rejects negative quantities & cells and guards overflow
        HologramPrepaidMaterials.Demand demand = new HologramPrepaidMaterials.Demand();
        assertThrows(IllegalArgumentException.class, () -> demand.add(sample, negativeLong, false));
        assertThrows(IllegalArgumentException.class, () -> demand.add(sample, negativeLong, true));
        assertThrows(IllegalArgumentException.class, () -> demand.add(null, null, negativeLong));
        demand.add(sample, Long.MAX_VALUE, false);
        assertThrows(ArithmeticException.class, () -> demand.add(sample, positiveDelta, false));

        // Construct an isolated HologramPrepaidMaterials instance with a known balance via Unsafe
        HologramPrepaidMaterials prepaid = (HologramPrepaidMaterials) unsafe
            .allocateInstance(HologramPrepaidMaterials.class);
        Map<ExactKey, Object> balance = new LinkedHashMap<>();
        Field balanceField = TestSupport.field(HologramPrepaidMaterials.class, "balance");
        balanceField.set(prepaid, balance);
        Field receiptField = TestSupport.field(HologramPrepaidMaterials.class, "receipt");
        receiptField.set(prepaid, new NBTTagCompound());

        Class<?> quantityClass = Class.forName("com.miaokatze.gtmb.hologram.HologramPrepaidMaterials$Quantity");
        Constructor<?> quantityCtor = quantityClass.getDeclaredConstructor(ItemStack.class, long.class);
        quantityCtor.setAccessible(true);
        long largeStock = (long) Integer.MAX_VALUE + positiveDelta;
        balance.put(HologramValues.stackKey(sample), quantityCtor.newInstance(sample.copy(), largeStock));

        HologramPrepaidMaterials.Cell cell = prepaid.cell(Collections.emptyMap(), Collections.emptyMap(), 0, 0, 0);

        // Cell.count rejects negative limit and returns 0 for limit == 0
        assertThrows(IllegalArgumentException.class, () -> cell.count(sample, negativeLong));
        assertEquals(0L, cell.count(sample, 0L));

        // Cell.take rejects negative stackSize / negative count (including Integer.MIN_VALUE)
        ItemStack negativeStack = new ItemStack(testItem, negativeInt, 0);
        assertThrows(IllegalArgumentException.class, () -> cell.take(negativeStack, false, true));
        assertThrows(IllegalArgumentException.class, () -> cell.take(ignored -> true, negativeInt, true, true, true));
        assertTrue(cell.take(new ItemStack(testItem, 0, 0), false, false));

        // Cell.hold rejects negative count (including Integer.MIN_VALUE) without crediting balance
        Method hold = TestSupport.method(HologramPrepaidMaterials.Cell.class, "hold", ItemStack.class, int.class);
        InvocationTargetException holdEx = assertThrows(
            InvocationTargetException.class,
            () -> hold.invoke(cell, sample, negativeInt));
        assertTrue(holdEx.getCause() instanceof IllegalArgumentException);

        // allocate rejects negative count, returns 0 for 0, and caps selection entries cleanly at Integer.MAX_VALUE
        Method allocate = TestSupport.method(
            HologramPrepaidMaterials.class,
            "allocate",
            Map.class,
            Predicate.class,
            long.class,
            Map.class,
            Map.class,
            Map.class);
        InvocationTargetException allocNeg = assertThrows(
            InvocationTargetException.class,
            () -> allocate.invoke(null, balance, (Predicate<ItemStack>) s -> true, negativeLong, null, null, null));
        assertTrue(allocNeg.getCause() instanceof IllegalArgumentException);
        assertEquals(0L, allocate.invoke(null, balance, (Predicate<ItemStack>) s -> true, 0L, null, null, null));

        Map<ItemStack, Integer> selection = new LinkedHashMap<>();
        long allocated = (Long) allocate
            .invoke(null, balance, (Predicate<ItemStack>) s -> true, largeStock, null, null, selection);
        assertEquals(Integer.MAX_VALUE, allocated, "Selection allocation must match capped Integer.MAX_VALUE");
        assertEquals(
            Integer.MAX_VALUE,
            selection.values()
                .iterator()
                .next()
                .intValue());
    }

    @Property(tries = 200)
    void materialReservationsGuardsNegativesOverflowAndAtomicCommit(
        @ForAll @LongRange(min = Long.MIN_VALUE, max = -1L) long negativeAmount,
        @ForAll @LongRange(min = 1L, max = 10_000L) long initialBudget,
        @ForAll @LongRange(min = 1L, max = 10_000L) long extraAmount) {
        ItemStack coordA = coordinateCard(1, 2, 3, "absolute");
        ItemStack coordB = coordinateCard(4, 5, 6, "absolute");
        ExactKey keyA = HologramValues.stackKey(coordA);
        ExactKey keyB = HologramValues.stackKey(coordB);

        Map<ExactKey, Long> pending = new LinkedHashMap<>();
        pending.put(keyA, initialBudget);
        pending.put(keyB, initialBudget);

        long stockLevel = initialBudget * 2L + extraAmount;
        HologramMaterialReservations reservations = new HologramMaterialReservations(
            pending,
            (sample, strict) -> stockLevel);

        // Negative extracted / allowance / selection.extracted must throw IllegalArgumentException
        assertThrows(IllegalArgumentException.class, () -> reservations.extracted(coordA, negativeAmount));
        HologramMaterialReservations.Selection sel = reservations.selection(Collections.emptyMap(), coordA, false);
        assertThrows(IllegalArgumentException.class, () -> sel.allowance(coordA, negativeAmount));
        assertEquals(0L, sel.allowance(coordA, 0L));
        assertThrows(IllegalArgumentException.class, () -> sel.extracted(coordA, negativeAmount));

        // Selection.extracted overflow protection
        long beforeAllowance = sel.allowance(coordA, stockLevel);
        assertTrue(beforeAllowance >= 0L);
        sel.extracted(coordA, Long.MAX_VALUE);
        assertThrows(ArithmeticException.class, () -> sel.extracted(coordA, extraAmount));

        // Stock decrement clamps safely to 0 without underflow
        reservations.extracted(coordA, Long.MAX_VALUE);
        HologramMaterialReservations.Selection afterDrain = reservations
            .selection(Collections.emptyMap(), coordA, false);
        assertEquals(0L, afterDrain.allowance(coordA, stockLevel));

        // Atomic committed(): entry #1 valid, entry #2 negative -> must throw and leave budget completely intact
        Map<ExactKey, Long> badBatch = new LinkedHashMap<>();
        badBatch.put(keyA, initialBudget);
        badBatch.put(keyB, negativeAmount);
        reservations.invalidateStock();
        long allowanceBeforeBadCommit = reservations.selection(Collections.emptyMap(), coordA, false)
            .allowance(coordA, stockLevel);
        assertThrows(IllegalArgumentException.class, () -> reservations.committed(badBatch));
        long allowanceAfterBadCommit = reservations.selection(Collections.emptyMap(), coordA, false)
            .allowance(coordA, stockLevel);
        assertEquals(
            allowanceBeforeBadCommit,
            allowanceAfterBadCommit,
            "Failed committed() batch must leave reservation budget completely unchanged");

        // Atomic committed(): entry #1 valid, entry #2 exceeds budget -> underflow throws and leaves budget intact
        Map<ExactKey, Long> overBatch = new LinkedHashMap<>();
        overBatch.put(keyA, initialBudget);
        overBatch.put(keyB, initialBudget + extraAmount);
        assertThrows(IllegalStateException.class, () -> reservations.committed(overBatch));
        assertEquals(
            allowanceBeforeBadCommit,
            reservations.selection(Collections.emptyMap(), coordA, false)
                .allowance(coordA, stockLevel));
    }

    private static ItemStack coordinateCard(int x, int y, int z, String mode) {
        ItemStack stack = new ItemStack(sensorItem, 1, 0);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setInteger("x", x);
        tag.setInteger("y", y);
        tag.setInteger("z", z);
        tag.setString(HologramCoordinatePolicies.PAYMENT, mode);
        stack.setTagCompound(tag);
        return stack;
    }

    // =========================================================================
    // ⑥ Strict single-member GZIP boundaries (jqwik >= 200 tries)
    // =========================================================================

    @Property(tries = 200)
    void strictGunzipRejectsMultiMemberTrailingGarbageTruncationAndBadTrailer(@ForAll("smallPayloads") byte[] payload,
        @ForAll("nonEmptyGarbage") byte[] garbage, @ForAll @IntRange(min = 0, max = 3) int crcByteOffset,
        @ForAll @IntRange(min = 0, max = 3) int isizeByteOffset) throws IOException {
        byte[] valid = gzip(payload);

        // 1. Valid single-member round-trip
        byte[] decoded = NativeBlueprintNbt.gunzip(valid, valid.length, payload.length, payload.length);
        assertArrayEquals(payload, decoded);

        // 2. Multi-member concatenated GZIP must be rejected
        byte[] multiMember = concat(valid, valid);
        assertThrows(
            IOException.class,
            () -> NativeBlueprintNbt.gunzip(multiMember, multiMember.length + 64, payload.length * 2 + 64, -1));
        String b64Multi = Base64.getEncoder()
            .encodeToString(multiMember);
        assertThrows(IOException.class, () -> HologramBlueprintNbt.expandedBytes(b64Multi));

        // 3. Trailing garbage after valid GZIP must be rejected
        byte[] trailing = concat(valid, garbage);
        assertThrows(
            IOException.class,
            () -> NativeBlueprintNbt.gunzip(trailing, trailing.length + 64, payload.length + 64, -1));
        assertThrows(IOException.class, () -> HologramSnapshotCodec.decode(trailing));

        // 4. Truncated stream (missing last byte or mid-stream) must be rejected
        int cut = Math.max(1, valid.length - 1);
        byte[] truncated = Arrays.copyOf(valid, cut);
        assertThrows(
            IOException.class,
            () -> NativeBlueprintNbt.gunzip(truncated, valid.length + 64, payload.length + 64, -1));

        // 5. Corrupted CRC32 trailer byte must be rejected
        byte[] badCrc = valid.clone();
        badCrc[badCrc.length - 8 + crcByteOffset] ^= 0x5A;
        assertThrows(
            IOException.class,
            () -> NativeBlueprintNbt.gunzip(badCrc, badCrc.length + 64, payload.length + 64, -1));

        // 6. Corrupted ISIZE trailer byte must be rejected
        byte[] badIsize = valid.clone();
        badIsize[badIsize.length - 4 + isizeByteOffset] ^= 0x3C;
        assertThrows(
            IOException.class,
            () -> NativeBlueprintNbt.gunzip(badIsize, badIsize.length + 64, payload.length + 64, -1));

        // 7. Budget / expectedExpanded mismatch must be rejected
        if (payload.length > 0) {
            assertThrows(
                IOException.class,
                () -> NativeBlueprintNbt.gunzip(valid, valid.length, payload.length - 1, -1));
            assertThrows(
                IOException.class,
                () -> NativeBlueprintNbt.gunzip(valid, valid.length, payload.length + 1, payload.length + 1));
        }
        if (valid.length > 0) {
            assertThrows(
                IOException.class,
                () -> NativeBlueprintNbt.gunzip(valid, valid.length - 1, payload.length + 1, -1));
        }
    }

    @Provide
    Arbitrary<byte[]> smallPayloads() {
        return Arbitraries.bytes()
            .array(byte[].class)
            .ofMinSize(0)
            .ofMaxSize(256);
    }

    @Provide
    Arbitrary<byte[]> nonEmptyGarbage() {
        return Arbitraries.bytes()
            .array(byte[].class)
            .ofMinSize(1)
            .ofMaxSize(32);
    }

    private static byte[] gzip(byte[] raw) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(out)) {
            gz.write(raw);
        }
        return out.toByteArray();
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    @Property(tries = 200)
    void snapshotCodecRejectsTrailingBytesAfterValidNbtRoot(@ForAll("smallPayloads") byte[] payload,
        @ForAll("nonEmptyGarbage") byte[] trailingBytes) throws IOException {
        NBTTagCompound root = new NBTTagCompound();
        root.setByteArray("payload", payload);
        root.setInteger("len", payload.length);

        ByteArrayOutputStream rawOut = new ByteArrayOutputStream();
        try (DataOutputStream dos = new DataOutputStream(rawOut)) {
            CompressedStreamTools.write(root, dos);
        }
        byte[] validRaw = rawOut.toByteArray();
        assertEquals(root, HologramSnapshotCodec.decode(gzip(validRaw)));

        byte[] pollutedRaw = concat(validRaw, trailingBytes);
        byte[] pollutedGzip = gzip(pollutedRaw);
        assertThrows(
            IOException.class,
            () -> HologramSnapshotCodec.decode(pollutedGzip),
            "HologramSnapshotCodec must reject trailing bytes after decompressed NBT root");
    }

    @Property(tries = 200)
    void strictGunzipSupportsLegacyRfc1952HeaderFlagsAndRejectsBadHeaderCrcOrReservedFlags(
        @ForAll("smallPayloads") byte[] payload, @ForAll @IntRange(min = 0, max = 15) int flagMask,
        @ForAll("nonEmptyGarbage") byte[] extraField, @ForAll @IntRange(min = 1, max = 7) int reservedBits)
        throws IOException {
        boolean hasExtra = (flagMask & 1) != 0;
        boolean hasName = (flagMask & 2) != 0;
        boolean hasComment = (flagMask & 4) != 0;
        boolean hasHcrc = (flagMask & 8) != 0;

        byte[] legacy = buildLegacyGzip(payload, hasExtra ? extraField : null, hasName, hasComment, hasHcrc);
        byte[] decoded = NativeBlueprintNbt.gunzip(legacy, legacy.length, payload.length, payload.length);
        assertArrayEquals(payload, decoded, "Valid RFC 1952 legacy GZIP headers must decode cleanly");

        if (hasHcrc) {
            int hcrcOffset = legacyHeaderLengthBeforeHcrc(hasExtra ? extraField.length : -1, hasName, hasComment);
            byte[] badHcrc = legacy.clone();
            badHcrc[hcrcOffset] ^= 0x01;
            assertThrows(
                IOException.class,
                () -> NativeBlueprintNbt.gunzip(badHcrc, badHcrc.length, payload.length, payload.length),
                "Corrupted FHCRC must be rejected");
        }

        byte[] reservedFlagged = legacy.clone();
        reservedFlagged[3] = (byte) ((reservedFlagged[3] & 0xFF) | (reservedBits << 5));
        assertThrows(
            IOException.class,
            () -> NativeBlueprintNbt.gunzip(reservedFlagged, reservedFlagged.length, payload.length, payload.length),
            "Reserved GZIP header flag bits must be rejected");
    }

    private static int legacyHeaderLengthBeforeHcrc(int extraLen, boolean hasName, boolean hasComment) {
        int len = 10;
        if (extraLen >= 0) len += 2 + extraLen;
        if (hasName) len += "legacy.nbt".length() + 1;
        if (hasComment) len += "stage1c".length() + 1;
        return len;
    }

    private static byte[] buildLegacyGzip(byte[] payload, byte[] extra, boolean hasName, boolean hasComment,
        boolean hasHcrc) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int flags = 0;
        if (hasHcrc) flags |= 2;
        if (extra != null) flags |= 4;
        if (hasName) flags |= 8;
        if (hasComment) flags |= 16;

        out.write(31);
        out.write(139);
        out.write(8);
        out.write(flags);
        out.write(new byte[] { 0, 0, 0, 0, 0, (byte) 255 });
        if (extra != null) {
            out.write(extra.length & 0xFF);
            out.write((extra.length >>> 8) & 0xFF);
            out.write(extra);
        }
        if (hasName) {
            out.write("legacy.nbt".getBytes(StandardCharsets.US_ASCII));
            out.write(0);
        }
        if (hasComment) {
            out.write("stage1c".getBytes(StandardCharsets.US_ASCII));
            out.write(0);
        }
        if (hasHcrc) {
            CRC32 hcrc = new CRC32();
            byte[] header = out.toByteArray();
            hcrc.update(header, 0, header.length);
            int v = (int) hcrc.getValue() & 0xFFFF;
            out.write(v & 0xFF);
            out.write((v >>> 8) & 0xFF);
        }

        Deflater deflater = new Deflater(Deflater.DEFAULT_COMPRESSION, true);
        try {
            deflater.setInput(payload);
            deflater.finish();
            byte[] buf = new byte[1024];
            while (!deflater.finished()) {
                int n = deflater.deflate(buf);
                if (n > 0) out.write(buf, 0, n);
            }
        } finally {
            deflater.end();
        }
        CRC32 crc = new CRC32();
        crc.update(payload);
        long c = crc.getValue();
        long size = payload.length & 0xFFFFFFFFL;
        for (int i = 0; i < 4; i++) out.write((int) ((c >>> (8 * i)) & 0xFF));
        for (int i = 0; i < 4; i++) out.write((int) ((size >>> (8 * i)) & 0xFF));
        return out.toByteArray();
    }

    // =========================================================================
    // ⑦ Chest vs. Trapped Chest parity (no cross-payment)
    // =========================================================================

    @Example
    void chestAndTrappedChestHaveParityAndRejectCrossPayment() throws Exception {
        Method requireSavedChest = TestSupport.method(
            HologramExecutionEligibility.class,
            "requireSavedChest",
            Block.class,
            int.class,
            ItemStack.class,
            NBTTagCompound.class);

        TileEntityChest chestTile = new TileEntityChest();
        NBTTagCompound chestTag = new NBTTagCompound();
        chestTile.writeToNBT(chestTag);
        if (!chestTag.hasKey("Items", 9)) chestTag.setTag("Items", new NBTTagList());

        ItemStack plainShell = new ItemStack(chestItem, 1, 0);
        ItemStack trappedShell = new ItemStack(trappedChestItem, 1, 0);

        for (int meta = 2; meta <= 5; meta++) {
            final int side = meta;
            // Matching pairs succeed
            assertDoesNotThrow(() -> invokeChecked(requireSavedChest, chestBlock, side, plainShell, chestTag));
            assertDoesNotThrow(() -> invokeChecked(requireSavedChest, trappedChestBlock, side, trappedShell, chestTag));

            // Cross-payment MUST fail
            assertThrows(
                IOException.class,
                () -> invokeChecked(requireSavedChest, chestBlock, side, trappedShell, chestTag));
            assertThrows(
                IOException.class,
                () -> invokeChecked(requireSavedChest, trappedChestBlock, side, plainShell, chestTag));
        }

        // Invalid orientations rejected for both chest types
        for (int badMeta : new int[] { 0, 1, 6, 7 }) {
            assertThrows(
                IOException.class,
                () -> invokeChecked(requireSavedChest, chestBlock, badMeta, plainShell, chestTag));
            assertThrows(
                IOException.class,
                () -> invokeChecked(requireSavedChest, trappedChestBlock, badMeta, trappedShell, chestTag));
        }
    }

    @Property(tries = 200)
    void chestAndTrappedChestFormalPropertiesCoverDoubleChestInventoryOverstackCrossPaymentAndRollback(
        @ForAll boolean trapped, @ForAll @IntRange(min = 2, max = 5) int validMeta,
        @ForAll @IntRange(min = 0, max = 15) int anyMeta, @ForAll @IntRange(min = 0, max = 4) int slotCount,
        @ForAll @IntRange(min = 1, max = 64) int validStackSize,
        @ForAll @IntRange(min = 65, max = 127) int overStackSize, @ForAll boolean withCustomName) throws Exception {
        Method requireSavedChest = TestSupport.method(
            HologramExecutionEligibility.class,
            "requireSavedChest",
            Block.class,
            int.class,
            ItemStack.class,
            NBTTagCompound.class);

        Block targetBlock = trapped ? trappedChestBlock : chestBlock;
        ItemStack matchingShell = new ItemStack(trapped ? trappedChestItem : chestItem, 1, 0);
        ItemStack wrongShell = new ItemStack(trapped ? chestItem : trappedChestItem, 1, 0);

        // 1. Double-chest parity: two adjacent halves of the same chest kind with valid non-empty inventories pass.
        NBTTagCompound leftHalf = buildChestTag(slotCount, validStackSize, withCustomName ? "LeftHalf" : null);
        NBTTagCompound rightHalf = buildChestTag(slotCount, validStackSize, withCustomName ? "RightHalf" : null);
        assertDoesNotThrow(() -> invokeChecked(requireSavedChest, targetBlock, validMeta, matchingShell, leftHalf));
        assertDoesNotThrow(() -> invokeChecked(requireSavedChest, targetBlock, validMeta, matchingShell, rightHalf));

        // 2. Cross-kind payment rejection (chest <-> trapped_chest) never mutates inputs.
        NBTTagCompound leftSnapshot = (NBTTagCompound) leftHalf.copy();
        assertThrows(
            IOException.class,
            () -> invokeChecked(requireSavedChest, targetBlock, validMeta, wrongShell, leftHalf));
        assertEquals(leftSnapshot, leftHalf, "Failed cross-payment check must leave chest NBT untouched");

        // 3. Over-stacked (>64) and zero/negative stack entries must be rejected.
        NBTTagCompound overStacked = buildChestTag(1, 1, null);
        overStacked.getTagList("Items", 10)
            .getCompoundTagAt(0)
            .setByte("Count", (byte) overStackSize);
        assertThrows(
            IOException.class,
            () -> invokeChecked(requireSavedChest, targetBlock, validMeta, matchingShell, overStacked));

        NBTTagCompound nonPositiveStack = buildChestTag(1, 1, null);
        nonPositiveStack.getTagList("Items", 10)
            .getCompoundTagAt(0)
            .setByte("Count", (byte) 0);
        assertThrows(
            IOException.class,
            () -> invokeChecked(requireSavedChest, targetBlock, validMeta, matchingShell, nonPositiveStack));

        // 4. Unauthorized/unadapted NBT keys and tagged/damaged shells must be rejected.
        NBTTagCompound unauthorizedState = (NBTTagCompound) leftHalf.copy();
        unauthorizedState.setString("Lock", "AdminOnly");
        assertThrows(
            IOException.class,
            () -> invokeChecked(requireSavedChest, targetBlock, validMeta, matchingShell, unauthorizedState));

        ItemStack taggedShell = matchingShell.copy();
        NBTTagCompound shellTag = new NBTTagCompound();
        shellTag.setString("owner", "Alice");
        taggedShell.setTagCompound(shellTag);
        assertThrows(
            IOException.class,
            () -> invokeChecked(requireSavedChest, targetBlock, validMeta, taggedShell, leftHalf));

        ItemStack damagedShell = new ItemStack(matchingShell.getItem(), 1, 1);
        assertThrows(
            IOException.class,
            () -> invokeChecked(requireSavedChest, targetBlock, validMeta, damagedShell, leftHalf));

        // 5. Invalid orientation rejected for anyMeta outside [2, 5].
        if (anyMeta < 2 || anyMeta > 5) {
            assertThrows(
                IOException.class,
                () -> invokeChecked(requireSavedChest, targetBlock, anyMeta, matchingShell, leftHalf));
        }

        // 6. Failure rollback on chest reservation budget: failed commit batch leaves reservations intact.
        ExactKey matchingKey = HologramValues.stackKey(matchingShell);
        ExactKey wrongKey = HologramValues.stackKey(wrongShell);
        Map<ExactKey, Long> pending = new LinkedHashMap<>();
        pending.put(matchingKey, 2L);
        pending.put(wrongKey, 1L);
        HologramMaterialReservations reservations = new HologramMaterialReservations(pending, (s, strict) -> 10L);
        long before = reservations.selection(Collections.emptyMap(), matchingShell, false)
            .allowance(matchingShell, 10L);
        Map<ExactKey, Long> failedCommit = new LinkedHashMap<>();
        failedCommit.put(matchingKey, 2L);
        failedCommit.put(wrongKey, 5L); // exceeds budget -> must roll back whole commit
        assertThrows(IllegalStateException.class, () -> reservations.committed(failedCommit));
        assertEquals(
            before,
            reservations.selection(Collections.emptyMap(), matchingShell, false)
                .allowance(matchingShell, 10L),
            "Failed chest reservation commit must roll back without deducting matching chest budget");
    }

    private static NBTTagCompound buildChestTag(int slotCount, int stackSize, String customName) {
        TileEntityChest tile = new TileEntityChest();
        if (customName != null) tile.func_145976_a(customName);
        for (int slot = 0; slot < slotCount; slot++) {
            tile.setInventorySlotContents(slot, new ItemStack(testItem, stackSize, 0));
        }
        NBTTagCompound tag = new NBTTagCompound();
        tile.writeToNBT(tag);
        if (!tag.hasKey("Items", 9)) tag.setTag("Items", new NBTTagList());
        return tag;
    }

    private static void invokeChecked(Method method, Object... args) throws Exception {
        try {
            method.invoke(null, args);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception) throw (Exception) e.getCause();
            throw e;
        }
    }
}
