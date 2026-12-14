// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.util.ObjectIntIdentityMap;
import net.minecraft.util.RegistryNamespaced;
import net.minecraft.util.RegistrySimple;
import net.minecraft.world.World;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import com.miaokatze.gtmb.api.CutTransforms;
import com.mojang.authlib.GameProfile;

import cpw.mods.fml.relauncher.ReflectionHelper;
import sun.misc.Unsafe;

/**
 * Unit tests for Stage 1C Batch 2 (#147) EnderStorage soft-dependency integration:
 * damage codec, field whitelist, detached deserialization without touching EnderStorageManager,
 * horizontal D4 transform closure and vertical rejection, private lock protection, and missing-mod safety.
 */
class EnderStorageSoftDependencyTest {

    private static final Unsafe UNSAFE = unsafe();

    private static Class<?> stubBlockClass;
    private static Class<?> stubItemClass;
    private static Class<?> stubTileClass;
    private static Block stubBlock;
    private static Item stubItem;

    private static Unsafe unsafe() {
        try {
            Field field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            return (Unsafe) field.get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Public base class extended at runtime as codechicken.enderstorage.common.TileFrequencyOwner. */
    public static class StubTileBase extends TileEntity {

        int freq;
        String owner = "global";
        byte rot;
        byte ir;
        boolean tank;
        boolean readFromNbtCalled;
        boolean validateCalled;
        boolean setFreqCalled;
        boolean setOwnerCalled;

        public StubTileBase() {}

        @Override
        public void validate() {
            validateCalled = true;
            throw new AssertionError("Detached EnderStorage tile must never call validate()");
        }

        public void setFreq(int freq) {
            setFreqCalled = true;
            throw new AssertionError("Detached EnderStorage tile must never call setFreq() on global manager");
        }

        public void setOwner(String owner) {
            setOwnerCalled = true;
            throw new AssertionError("Detached EnderStorage tile must never call setOwner() on global manager");
        }

        @Override
        public void readFromNBT(NBTTagCompound tag) {
            readFromNbtCalled = true;
            this.xCoord = tag.getInteger("x");
            this.yCoord = tag.getInteger("y");
            this.zCoord = tag.getInteger("z");
            this.freq = tag.getInteger("freq");
            this.owner = tag.hasKey("owner", 8) ? tag.getString("owner") : "global";
            this.rot = tag.getByte("rot");
            if (tank) this.ir = tag.getByte("ir");
        }

        @Override
        public void writeToNBT(NBTTagCompound tag) {
            tag.setString("id", tank ? "Ender Tank" : "Ender Chest");
            tag.setInteger("x", this.xCoord);
            tag.setInteger("y", this.yCoord);
            tag.setInteger("z", this.zCoord);
            tag.setInteger("freq", this.freq);
            tag.setString("owner", this.owner);
            tag.setByte("rot", this.rot);
            if (tank) tag.setByte("ir", this.ir);
        }
    }

    /** Public base class extended at runtime as codechicken.enderstorage.common.BlockEnderStorage. */
    public static class StubBlockBase extends Block {

        public StubBlockBase() {
            super(Material.rock);
        }

        @Override
        public boolean hasTileEntity(int metadata) {
            return metadata == 0 || metadata == 1;
        }

        @Override
        public TileEntity createTileEntity(World world, int metadata) {
            try {
                StubTileBase tile = (StubTileBase) stubTileClass.getDeclaredConstructor()
                    .newInstance();
                tile.tank = (metadata == 1);
                return tile;
            } catch (ReflectiveOperationException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** Public base class extended at runtime as codechicken.enderstorage.common.ItemEnderStorage. */
    public static class StubItemBase extends Item {

        public StubItemBase() {
            super();
        }
    }

    @BeforeAll
    static void setUpStubs() throws Exception {
        stubTileClass = defineStubSubclass(HologramEnderStoragePlacement.TILE_FREQUENCY_OWNER, StubTileBase.class);
        stubBlockClass = defineStubSubclass(HologramEnderStoragePlacement.BLOCK_ENDER_STORAGE, StubBlockBase.class);
        stubItemClass = defineStubSubclass(HologramEnderStoragePlacement.ITEM_ENDER_STORAGE, StubItemBase.class);

        stubBlock = (Block) stubBlockClass.getDeclaredConstructor()
            .newInstance();
        stubItem = (Item) stubItemClass.getDeclaredConstructor()
            .newInstance();
        registerPairedBlockAndItem("gtmb_test:ender_storage_stub", 3980, stubBlock, stubItem);
    }

    private static Class<?> defineStubSubclass(String targetName, Class<?> superClass) {
        String internalName = targetName.replace('.', '/');
        String superInternalName = superClass.getName()
            .replace('.', '/');
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, internalName, null, superInternalName, null);
        MethodVisitor mv = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        mv.visitCode();
        mv.visitVarInsn(Opcodes.ALOAD, 0);
        mv.visitMethodInsn(Opcodes.INVOKESPECIAL, superInternalName, "<init>", "()V", false);
        mv.visitInsn(Opcodes.RETURN);
        mv.visitMaxs(1, 1);
        mv.visitEnd();
        cw.visitEnd();
        byte[] bytecode = cw.toByteArray();
        return new ClassLoader(EnderStorageSoftDependencyTest.class.getClassLoader()) {

            Class<?> define() {
                return defineClass(targetName, bytecode, 0, bytecode.length);
            }
        }.define();
    }

    @SuppressWarnings("unchecked")
    private static void registerPairedBlockAndItem(String registryName, int preferredId, Block block, Item item)
        throws Exception {
        Field mapField = TestSupport.field(RegistrySimple.class, "registryObjects");
        Field intMapField = TestSupport.field(RegistryNamespaced.class, "underlyingIntegerMap");
        Map<Object, Object> blockMap = (Map<Object, Object>) mapField.get(Block.blockRegistry);
        Map<Object, Object> itemMap = (Map<Object, Object>) mapField.get(Item.itemRegistry);
        ObjectIntIdentityMap blockIds = (ObjectIntIdentityMap) intMapField.get(Block.blockRegistry);
        ObjectIntIdentityMap itemIds = (ObjectIntIdentityMap) intMapField.get(Item.itemRegistry);

        int id = preferredId;
        while (blockIds.func_148745_a(id) != null || itemIds.func_148745_a(id) != null) id++;
        blockMap.put(registryName, block);
        blockIds.func_148746_a(block, id);
        itemMap.put(registryName, item);
        itemIds.func_148746_a(item, id);
    }

    private static HologramResourceWorld detachedWorld() throws Exception {
        return (HologramResourceWorld) UNSAFE.allocateInstance(HologramResourceWorld.class);
    }

    private static EntityPlayerMP fakePlayer(String name) throws Exception {
        EntityPlayerMP player = (EntityPlayerMP) UNSAFE.allocateInstance(EntityPlayerMP.class);
        Field profileField = ReflectionHelper.findField(EntityPlayer.class, "gameProfile", "field_146106_i");
        profileField.setAccessible(true);
        profileField.set(player, new GameProfile(UUID.nameUUIDFromBytes(("gtmb:" + name).getBytes()), name));
        return player;
    }

    @Test
    void damageEncodeDecodeCoversChestTankAndBounds() throws IOException {
        int[] sampleFreqs = { 0, 1, 15, 273, 2048, 4095 };
        for (int meta : new int[] { 0, 1 }) {
            for (int freq : sampleFreqs) {
                int damage = HologramEnderStoragePlacement.encodeDamage(meta, freq);
                assertEquals((meta << 12) + freq, damage);
                assertEquals(meta, HologramEnderStoragePlacement.decodeMeta(damage));
                assertEquals(freq, HologramEnderStoragePlacement.decodeFreq(damage));
            }
        }
        assertThrows(IOException.class, () -> HologramEnderStoragePlacement.encodeDamage(-1, 0));
        assertThrows(IOException.class, () -> HologramEnderStoragePlacement.encodeDamage(2, 0));
        assertThrows(IOException.class, () -> HologramEnderStoragePlacement.encodeDamage(0, -1));
        assertThrows(IOException.class, () -> HologramEnderStoragePlacement.encodeDamage(1, 4096));
        assertThrows(IOException.class, () -> HologramEnderStoragePlacement.decodeMeta(-1));
        assertThrows(IOException.class, () -> HologramEnderStoragePlacement.decodeMeta(2 << 12));
        assertThrows(IOException.class, () -> HologramEnderStoragePlacement.decodeFreq(0x2000));
    }

    @Test
    void whitelistFieldsStripInventoryAndRejectInvalidValues() throws IOException {
        assertTrue(HologramEnderStoragePlacement.isAllowedField(0, "freq"));
        assertTrue(HologramEnderStoragePlacement.isAllowedField(0, "owner"));
        assertTrue(HologramEnderStoragePlacement.isAllowedField(0, "rot"));
        assertFalse(HologramEnderStoragePlacement.isAllowedField(0, "ir"));
        assertTrue(HologramEnderStoragePlacement.isAllowedField(1, "ir"));
        assertFalse(HologramEnderStoragePlacement.isAllowedField(0, "Items"));
        assertFalse(HologramEnderStoragePlacement.isAllowedField(1, "FluidName"));

        NBTTagCompound chestRaw = new NBTTagCompound();
        chestRaw.setString("id", "Ender Chest");
        chestRaw.setInteger("x", 10);
        chestRaw.setInteger("y", 64);
        chestRaw.setInteger("z", -5);
        chestRaw.setInteger("freq", 0xABC);
        chestRaw.setString("owner", "global");
        chestRaw.setByte("rot", (byte) 2);
        chestRaw.setByte("ir", (byte) 1);
        chestRaw.setTag("Items", new NBTTagList());
        chestRaw.setString("secret", "leaked");

        NBTTagCompound chestClean = HologramEnderStoragePlacement.sanitizePayload(0, chestRaw);
        assertEquals(0xABC, chestClean.getInteger("freq"));
        assertEquals("global", chestClean.getString("owner"));
        assertEquals((byte) 2, chestClean.getByte("rot"));
        assertFalse(chestClean.hasKey("ir"), "chest payload must not retain tank-only ir field");
        assertFalse(chestClean.hasKey("Items"), "chest payload must never copy channel inventory");
        assertFalse(chestClean.hasKey("secret"), "unknown keys must be stripped");

        NBTTagCompound tankRaw = new NBTTagCompound();
        tankRaw.setString("id", "Ender Tank");
        tankRaw.setInteger("freq", 123);
        tankRaw.setString("owner", "Alice");
        tankRaw.setByte("rot", (byte) 3);
        tankRaw.setByte("ir", (byte) 1);
        tankRaw.setString("FluidName", "lava");

        NBTTagCompound tankClean = HologramEnderStoragePlacement.sanitizePayload(1, tankRaw);
        assertEquals(123, tankClean.getInteger("freq"));
        assertEquals("Alice", tankClean.getString("owner"));
        assertEquals((byte) 3, tankClean.getByte("rot"));
        assertEquals((byte) 1, tankClean.getByte("ir"));
        assertFalse(tankClean.hasKey("FluidName"), "tank payload must never copy channel fluid");

        NBTTagCompound badRot = (NBTTagCompound) chestRaw.copy();
        badRot.setByte("rot", (byte) 4);
        assertThrows(IOException.class, () -> HologramEnderStoragePlacement.sanitizePayload(0, badRot));

        NBTTagCompound badIr = (NBTTagCompound) tankRaw.copy();
        badIr.setByte("ir", (byte) 2);
        assertThrows(IOException.class, () -> HologramEnderStoragePlacement.sanitizePayload(1, badIr));

        NBTTagCompound emptyOwner = (NBTTagCompound) chestRaw.copy();
        emptyOwner.setString("owner", "");
        assertThrows(IOException.class, () -> HologramEnderStoragePlacement.sanitizePayload(0, emptyOwner));
    }

    @Test
    void detachedDeserializationAndMaterialsNeverTouchGlobalStorage() throws Exception {
        HologramNativePlacement.Adapter adapter = HologramNativePlacement.adapter(stubBlock);
        assertInstanceOf(HologramEnderStoragePlacement.class, adapter);
        assertTrue(adapter.requiresPayload());

        NBTTagCompound publicChestTag = new NBTTagCompound();
        publicChestTag.setString("id", "Ender Chest");
        publicChestTag.setInteger("x", 1);
        publicChestTag.setInteger("y", 64);
        publicChestTag.setInteger("z", 2);
        publicChestTag.setInteger("freq", 321);
        publicChestTag.setString("owner", "global");
        publicChestTag.setByte("rot", (byte) 1);
        publicChestTag.setTag("Items", new NBTTagList());

        HologramResourceWorld chestWorld = HologramResourceWorld.create(stubBlock, 0);
        TileEntity chestTile = adapter.create(stubBlock, 0, publicChestTag, chestWorld);
        StubTileBase chestStub = assertInstanceOf(StubTileBase.class, chestTile);
        assertTrue(chestStub.readFromNbtCalled, "detached creation must load via readFromNBT");
        assertFalse(chestStub.validateCalled, "detached creation must never call validate()");
        assertFalse(chestStub.setFreqCalled, "detached creation must never call setFreq()");
        assertFalse(chestStub.setOwnerCalled, "detached creation must never call setOwner()");
        assertEquals(321, chestStub.freq);
        assertEquals("global", chestStub.owner);
        assertEquals((byte) 1, chestStub.rot);

        List<ItemStack> publicMaterials = adapter.materials(stubBlock, 0, chestTile);
        assertEquals(1, publicMaterials.size());
        ItemStack publicStack = publicMaterials.get(0);
        assertEquals(stubItem, publicStack.getItem());
        assertEquals(1, publicStack.stackSize);
        assertEquals(321, publicStack.getItemDamage());
        assertNull(publicStack.getTagCompound(), "public EnderStorage item must have no NBT");

        NBTTagCompound privateTankTag = new NBTTagCompound();
        privateTankTag.setString("id", "Ender Tank");
        privateTankTag.setInteger("freq", 4095);
        privateTankTag.setString("owner", "Alice");
        privateTankTag.setByte("rot", (byte) 3);
        privateTankTag.setByte("ir", (byte) 1);

        HologramResourceWorld tankWorld = HologramResourceWorld.create(stubBlock, 1);
        TileEntity tankTile = adapter.create(stubBlock, 1, privateTankTag, tankWorld);
        StubTileBase tankStub = assertInstanceOf(StubTileBase.class, tankTile);
        assertTrue(tankStub.readFromNbtCalled);
        assertFalse(tankStub.validateCalled);
        assertFalse(tankStub.setFreqCalled);
        assertFalse(tankStub.setOwnerCalled);

        List<ItemStack> privateMaterials = adapter.materials(stubBlock, 1, tankTile);
        assertEquals(1, privateMaterials.size());
        ItemStack privateStack = privateMaterials.get(0);
        assertEquals(stubItem, privateStack.getItem());
        assertEquals((1 << 12) + 4095, privateStack.getItemDamage());
        assertNotNull(privateStack.getTagCompound(), "private EnderStorage item must carry owner NBT");
        assertEquals(
            "Alice",
            privateStack.getTagCompound()
                .getString("owner"));

        ItemStack sampled = HologramArea.serverSample(stubBlock, 1, tankTile);
        assertNotNull(sampled, "HologramArea.serverSample must precapture EnderStorage freq/owner");
        assertEquals((1 << 12) + 4095, sampled.getItemDamage());
        assertNotNull(sampled.getTagCompound());
        assertEquals(
            "Alice",
            sampled.getTagCompound()
                .getString("owner"));
    }

    @Test
    void horizontalD4TransformsAreClosedAndVerticalRotationsThrow() throws IOException {
        // Horizontal quarter turns: 0(S) -> 1(W) -> 2(N) -> 3(E) -> 0(S).
        for (int initial = 0; initial < 4; initial++) {
            NBTTagCompound tag = new NBTTagCompound();
            tag.setString("id", "Ender Tank");
            tag.setInteger("freq", 777);
            tag.setString("owner", "global");
            tag.setByte("rot", (byte) initial);
            tag.setByte("ir", (byte) 1);

            HologramBlockTransforms.Data data = new HologramBlockTransforms.Data(stubBlock, "", 1, tag, null);
            for (int step = 1; step <= 4; step++) {
                data = HologramBlockTransforms.turn(data, false);
                assertEquals((initial + step) & 3, data.tile.getByte("rot") & 0xFF);
                assertEquals(777, data.tile.getInteger("freq"));
                assertEquals("global", data.tile.getString("owner"));
                assertEquals((byte) 1, data.tile.getByte("ir"));
            }
            assertEquals(initial, data.tile.getByte("rot") & 0xFF, "four horizontal quarter turns must be identity");

            final HologramBlockTransforms.Data verticalData = data;
            assertThrows(IOException.class, () -> HologramBlockTransforms.turn(verticalData, true));
        }

        // All 8 horizontal D4 elements (4 Y-rotations x {identity, mirrorX}) act bijectively on {0,1,2,3}.
        int[] horizontalMirrors = { 0, 1, 4, 5 };
        for (int mirror : horizontalMirrors) {
            for (int rotation = 0; rotation < 4; rotation++) {
                CutTransforms.Transform pose = new CutTransforms.Transform(rotation, 0, 0, mirror);
                Set<Integer> image = new HashSet<>();
                for (int rot = 0; rot < 4; rot++) {
                    NBTTagCompound tag = new NBTTagCompound();
                    tag.setString("id", "Ender Chest");
                    tag.setByte("rot", (byte) rot);
                    HologramBlockTransformAdapters.enderStorage(tag, pose);
                    int next = tag.getByte("rot") & 0xFF;
                    assertTrue(next >= 0 && next <= 3);
                    image.add(next);
                }
                assertEquals(4, image.size(), "horizontal D4 element must be a bijection on rot 0..3");
            }
        }

        // Mirror X swaps W(1) <-> E(3), fixes S(0) and N(2).
        CutTransforms.Transform mirrorX = new CutTransforms.Transform(0, 0, 0, 1);
        int[] expectedMirrorX = { 0, 3, 2, 1 };
        for (int rot = 0; rot < 4; rot++) {
            NBTTagCompound tag = new NBTTagCompound();
            tag.setByte("rot", (byte) rot);
            HologramBlockTransformAdapters.enderStorage(tag, mirrorX);
            assertEquals(expectedMirrorX[rot], tag.getByte("rot") & 0xFF);
        }

        // Mirror Z swaps S(0) <-> N(2), fixes W(1) and E(3).
        CutTransforms.Transform mirrorZ = new CutTransforms.Transform(0, 0, 0, 4);
        int[] expectedMirrorZ = { 2, 1, 0, 3 };
        for (int rot = 0; rot < 4; rot++) {
            NBTTagCompound tag = new NBTTagCompound();
            tag.setByte("rot", (byte) rot);
            HologramBlockTransformAdapters.enderStorage(tag, mirrorZ);
            assertEquals(expectedMirrorZ[rot], tag.getByte("rot") & 0xFF);
        }

        // Vertical rotations (turnX, turnZ) and vertical mirror (mirrorY = 2) must throw IOException.
        CutTransforms.Transform[] verticalPoses = { new CutTransforms.Transform(0, 1, 0, 0),
            new CutTransforms.Transform(0, 0, 1, 0), new CutTransforms.Transform(0, 0, 0, 2) };
        for (CutTransforms.Transform vertical : verticalPoses) {
            NBTTagCompound tag = new NBTTagCompound();
            tag.setByte("rot", (byte) 0);
            assertThrows(IOException.class, () -> HologramBlockTransformAdapters.enderStorage(tag, vertical));
        }
    }

    @Test
    void privateLockProtectionAndOwnershipRebindingNeverSilentlyDowngrade() throws Exception {
        EntityPlayerMP bob = fakePlayer("Bob");
        EntityPlayerMP invalidGlobalActor = fakePlayer("global");

        NBTTagCompound publicTag = new NBTTagCompound();
        publicTag.setString("id", "Ender Chest");
        publicTag.setInteger("freq", 10);
        publicTag.setString("owner", "global");
        publicTag.setByte("rot", (byte) 0);

        NBTTagCompound privateTag = new NBTTagCompound();
        privateTag.setString("id", "Ender Chest");
        privateTag.setInteger("freq", 10);
        privateTag.setString("owner", "Alice");
        privateTag.setByte("rot", (byte) 0);

        assertFalse(HologramEnderStoragePlacement.isPrivateOwner(publicTag));
        assertTrue(HologramEnderStoragePlacement.isPrivateOwner(privateTag));

        // Public share floor rejects private locks but allows public locks.
        HologramEnderStoragePlacement
            .rejectPrivatePublicShare(stubBlock, publicTag, HologramDeidentification.PUBLIC_SHARE_FLOOR);
        assertThrows(
            IOException.class,
            () -> HologramEnderStoragePlacement
                .rejectPrivatePublicShare(stubBlock, privateTag, HologramDeidentification.PUBLIC_SHARE_FLOOR));

        HologramEnderStoragePlacement adapter = new HologramEnderStoragePlacement();
        HologramResourceWorld world = HologramResourceWorld.create(stubBlock, 0);

        // Public lock stays "global" even when prepared for actor Bob or null actor.
        StubTileBase publicTile = (StubTileBase) adapter.create(stubBlock, 0, publicTag, world);
        adapter.prepareActor(stubBlock, publicTile, bob);
        assertEquals("global", publicTile.owner);
        adapter.prepareActor(stubBlock, publicTile, null);
        assertEquals("global", publicTile.owner);
        assertFalse(publicTile.setOwnerCalled);

        // Private lock refuses unauthorized rebind, null actor, or "global" actor without downgrading.
        StubTileBase privateTile = (StubTileBase) adapter.create(stubBlock, 0, privateTag, world);
        assertThrows(IOException.class, () -> HologramEnderStoragePlacement.prepareActor(privateTile, bob, false));
        assertEquals("Alice", privateTile.owner, "unauthorized rebind must never downgrade to global");
        assertThrows(IOException.class, () -> adapter.prepareActor(stubBlock, privateTile, null));
        assertEquals("Alice", privateTile.owner, "null actor must never downgrade to global");
        assertThrows(IOException.class, () -> adapter.prepareActor(stubBlock, privateTile, invalidGlobalActor));
        assertEquals("Alice", privateTile.owner, "global actor name must be rejected");

        // Authorized rebind updates private lock to Bob via detached readFromNBT, never setOwner().
        adapter.prepareActor(stubBlock, privateTile, bob);
        assertEquals("Bob", privateTile.owner);
        assertFalse(privateTile.setOwnerCalled, "rebind must never call setOwner() on detached tile");

        // HologramBlueprintOwnership soft check: public stays "global", private rebinds only when authorized.
        NBTTagCompound ownedPublic = HologramBlueprintOwnership.prepare(publicTile, publicTag, bob);
        assertEquals("global", ownedPublic.getString("owner"));
        assertThrows(IOException.class, () -> HologramBlueprintOwnership.prepare(privateTile, privateTag, bob, false));
        assertThrows(IOException.class, () -> HologramBlueprintOwnership.prepare(privateTile, privateTag, null, true));
        NBTTagCompound ownedPrivate = HologramBlueprintOwnership.prepare(privateTile, privateTag, bob);
        assertEquals("Bob", ownedPrivate.getString("owner"));
        assertEquals("Alice", privateTag.getString("owner"), "source NBT must remain unmodified");
    }

    @Test
    void missingEnderStorageModIsSafeWithoutNoClassDefFoundError() throws Exception {
        // Confirm real EnderStorage classes are absent from the test classpath.
        assertThrows(
            ClassNotFoundException.class,
            () -> Class.forName(HologramEnderStoragePlacement.BLOCK_ENDER_STORAGE));

        Block unrelatedBlock = new Block(Material.rock) {};
        Item unrelatedItem = new Item();
        TileEntity unrelatedTile = new TileEntityChest();

        assertFalse(HologramEnderStoragePlacement.isEnderStorageBlock(null));
        assertFalse(HologramEnderStoragePlacement.isEnderStorageBlock(unrelatedBlock));
        assertFalse(HologramEnderStoragePlacement.isEnderStorageItem(null));
        assertFalse(HologramEnderStoragePlacement.isEnderStorageItem(unrelatedItem));
        assertFalse(HologramEnderStoragePlacement.isEnderStorageTile(null));
        assertFalse(HologramEnderStoragePlacement.isEnderStorageTile(unrelatedTile));
        assertFalse(HologramEnderStoragePlacement.isEnderStorageTag(null));
        assertFalse(HologramEnderStoragePlacement.isEnderStorageTag(new NBTTagCompound()));

        assertNull(HologramNativePlacement.adapter(unrelatedBlock));
        NBTTagCompound unrelated = new NBTTagCompound();
        unrelated.setString("id", "Chest");
        assertEquals(unrelated, HologramBlueprintOwnership.prepare(unrelatedTile, unrelated, null));
        HologramArea.serverSample(unrelatedBlock, 0, null);
    }
}
