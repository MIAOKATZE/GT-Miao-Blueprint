// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Collections;
import java.util.Map;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.AlphaChars;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.LongRange;
import net.jqwik.api.constraints.StringLength;
import net.minecraft.block.Block;
import net.minecraft.block.ITileEntityProvider;
import net.minecraft.block.material.Material;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import org.junit.jupiter.api.Test;

import appeng.api.networking.IGridNode;
import appeng.api.util.AECableType;
import appeng.api.util.DimensionalCoord;
import appeng.me.helpers.AENetworkProxy;
import appeng.me.helpers.IGridProxyable;
import cpw.mods.fml.relauncher.ReflectionHelper;
import gregtech.api.GregTechAPI;
import gregtech.api.interfaces.ITexture;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEHatchInputBus;
import sun.misc.Unsafe;

/** Stage 1A regression & property gate for public blueprint AE2 IGridProxyable identity sanitization. */
class BlueprintPublicIdentitySanitizationPropertyTest {

    private static final Unsafe UNSAFE = unsafe();

    private static Unsafe unsafe() {
        try {
            Field field = Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            return (Unsafe) field.get(null);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Concrete MetaTileEntity subclass implementing IGridProxyable (allocated via Unsafe, no world/grid init). */
    static final class ConcreteProxyableMetaTile extends MTEHatchInputBus implements IGridProxyable {

        private ConcreteProxyableMetaTile() {
            super("stage1a_proxyable", 0, new String[0], (ITexture[][][]) null);
        }

        @Override
        public AENetworkProxy getProxy() {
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

    /** Concrete MetaTileEntity subclass overriding getProxy() without directly implementing IGridProxyable. */
    static final class ConcreteGetProxyMetaTile extends MTEHatchInputBus {

        private ConcreteGetProxyMetaTile() {
            super("stage1a_get_proxy", 0, new String[0], (ITexture[][][]) null);
        }

        @Override
        public AENetworkProxy getProxy() {
            return null;
        }
    }

    /** Standalone 1.7.10 TileEntity implementing IGridProxyable (never instantiated by detection). */
    static final class StandaloneProxyableTile extends TileEntity implements IGridProxyable {

        @Override
        public AENetworkProxy getProxy() {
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

    /** Standalone ITileEntityProvider Block whose TileEntity implements IGridProxyable. */
    static final class StandaloneProxyableBlock extends Block implements ITileEntityProvider {

        StandaloneProxyableBlock() {
            super(Material.iron);
        }

        @Override
        public TileEntity createNewTileEntity(World world, int meta) {
            throw new AssertionError("Static detection must never instantiate TileEntity on worker thread");
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Class<?>> tileEntityNameToClassMap() throws Exception {
        Field field = ReflectionHelper.findField(TileEntity.class, "nameToClassMap", "field_145855_i");
        return (Map<String, Class<?>>) field.get(null);
    }

    private static Block ensureMachinesBlock() {
        if (GregTechAPI.sBlockMachines == null) {
            GregTechAPI.sBlockMachines = new Block(Material.iron) {};
        }
        return GregTechAPI.sBlockMachines;
    }

    @SuppressWarnings("unchecked")
    private static String ensureRegisteredMachinesBlockName() throws Exception {
        Block machines = ensureMachinesBlock();
        String existing = Block.blockRegistry.getNameForObject(machines);
        if (existing != null && !existing.isEmpty()) return existing;
        String name = "gtmb:stage1a_canonical_machines";
        Field intMapField = TestSupport.field(net.minecraft.util.RegistryNamespaced.class, "underlyingIntegerMap");
        net.minecraft.util.ObjectIntIdentityMap intMap = (net.minecraft.util.ObjectIntIdentityMap) intMapField
            .get(Block.blockRegistry);
        Field inverseField = TestSupport.field(net.minecraft.util.RegistryNamespaced.class, "field_148758_b");
        java.util.Map<Object, Object> inverse = (java.util.Map<Object, Object>) inverseField.get(Block.blockRegistry);
        Field simpleField = TestSupport.field(net.minecraft.util.RegistrySimple.class, "registryObjects");
        java.util.Map<Object, Object> registryMap = (java.util.Map<Object, Object>) simpleField
            .get(Block.blockRegistry);
        for (int id = 4080; id >= 1; id--) {
            if (Block.blockRegistry.getObjectById(id) == null) {
                intMap.func_148746_a(machines, id);
                inverse.put(machines, name);
                registryMap.put(name, machines);
                return name;
            }
        }
        throw new IllegalStateException("No free block registry slot for stage1a canonical test");
    }

    private static HologramPresets.Cell makeMachineCell(String blockName, int mId, int x, NBTTagCompound tileTag)
        throws IOException {
        HologramPresets.Cell cell = new HologramPresets.Cell();
        cell.block = blockName;
        cell.damage = mId;
        cell.count = 1;
        cell.x = x;
        cell.y = 0;
        cell.z = 0;
        cell.facing = -1;
        cell.tileNbt = HologramBlueprintNbt.encodeCanonical(tileTag);
        return cell;
    }

    private static HologramPresets.Preset makeCanonicalPreset(HologramPresets.Cell placedCell,
        HologramPresets.Cell paletteCell) {
        HologramPresets.Preset preset = new HologramPresets.Preset();
        preset.schema = 2;
        preset.id = "stage1a_public_canonical";
        preset.name = "Stage 1A Canonical";
        preset.deidentificationLevel = 0;
        preset.deidentificationVersion = 0;
        preset.cells.add(placedCell);
        if (paletteCell != null) preset.palette.add(paletteCell);
        return preset;
    }

    private static IMetaTileEntity installMetaTile(int mId, Class<?> type) throws Exception {
        ensureMachinesBlock();
        IMetaTileEntity previous = GregTechAPI.METATILEENTITIES[mId];
        GregTechAPI.METATILEENTITIES[mId] = (IMetaTileEntity) UNSAFE.allocateInstance(type);
        return previous;
    }

    private static NBTTagCompound makeLma14101Tag(int playerId, long secKey, long gridId, boolean connected) {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setInteger("mID", 14101);
        tag.setInteger("ownerId", playerId);
        tag.setLong("ownerID", secKey);
        NBTTagCompound outer = new NBTTagCompound();
        if (connected) {
            NBTTagCompound inner = new NBTTagCompound();
            inner.setInteger("p", playerId);
            inner.setLong("k", secKey);
            inner.setLong("g", gridId);
            outer.setTag("proxy", inner);
        }
        tag.setTag("proxy", outer);
        // Nested ItemStack recipe must survive untouched.
        NBTTagCompound recipeItem = new NBTTagCompound();
        recipeItem.setShort("id", (short) 1);
        recipeItem.setByte("Count", (byte) 4);
        recipeItem.setShort("Damage", (short) 0);
        NBTTagCompound itemTag = new NBTTagCompound();
        itemTag.setString("ownerName", "keep-in-recipe");
        itemTag.setString("proxy", "keep-in-recipe");
        recipeItem.setTag("tag", itemTag);
        tag.setTag("encodedRecipe", recipeItem);
        return tag;
    }

    private static NBTTagCompound makeFlatProxyTag(int mId, int playerId, long secKey, long gridId) {
        NBTTagCompound tag = new NBTTagCompound();
        if (mId > 0) tag.setInteger("mID", mId);
        NBTTagCompound proxy = new NBTTagCompound();
        proxy.setInteger("p", playerId);
        proxy.setLong("k", secKey);
        proxy.setLong("g", gridId);
        tag.setTag("proxy", proxy);
        tag.setString("keptConfig", "fluid-mode-1");
        return tag;
    }

    @Test
    void lma14101NestedProxyIsSanitizedWithoutWipingRecipes() throws Exception {
        IMetaTileEntity prev = installMetaTile(14101, ConcreteProxyableMetaTile.class);
        try {
            NBTTagCompound connected = makeLma14101Tag(37, 81L, 99L, true);
            assertTrue(
                HologramNetworkSchemas.removeExternalReferences(GregTechAPI.sBlockMachines, 14101, connected),
                "14101 IGridProxyable host must have proxy.proxy.{p,k,g} removed");
            assertFalse(connected.hasKey("proxy"), "proxy must be stripped from 14101");
            assertEquals(
                "keep-in-recipe",
                connected.getCompoundTag("encodedRecipe")
                    .getCompoundTag("tag")
                    .getString("proxy"),
                "nested recipe ItemStack must remain untouched");

            // Direct Deidentification level 6 must also strip 14101 proxy.proxy.{p,k,g}.
            NBTTagCompound deidTag = makeLma14101Tag(37, 81L, 99L, true);
            HologramDeidentification.project(deidTag, 6);
            assertFalse(deidTag.hasKey("proxy"), "Deidentification L6 must strip 14101 proxy");
            assertEquals(
                3,
                deidTag.getTag("ownerId")
                    .getId(),
                "Int ownerId type must be preserved");
            assertEquals(0, deidTag.getInteger("ownerId"), "Int ownerId value must be cleared");
            assertEquals(
                4,
                deidTag.getTag("ownerID")
                    .getId(),
                "Long ownerID type must be preserved");
            assertEquals(0L, deidTag.getLong("ownerID"), "Long ownerID value must be cleared");
        } finally {
            GregTechAPI.METATILEENTITIES[14101] = prev;
        }
    }

    @Test
    void yottaHatch32015AndGetProxyOverrideAreSanitized() throws Exception {
        IMetaTileEntity prev32015 = installMetaTile(32015, ConcreteProxyableMetaTile.class);
        IMetaTileEntity prevHatch = installMetaTile(31001, ConcreteGetProxyMetaTile.class);
        try {
            NBTTagCompound tag = makeFlatProxyTag(32015, 12, 345L, 678L);
            assertTrue(
                HologramNetworkSchemas.removeExternalReferences(GregTechAPI.sBlockMachines, 32015, tag),
                "32015 IGridProxyable host must have proxy.{p,k,g} removed");
            assertFalse(tag.hasKey("proxy"), "proxy must be stripped from 32015");
            assertEquals("fluid-mode-1", tag.getString("keptConfig"), "unrelated config must survive");

            NBTTagCompound hatchTag = makeFlatProxyTag(31001, 7, 88L, 99L);
            assertTrue(
                HologramNetworkSchemas.removeExternalReferences(GregTechAPI.sBlockMachines, 31001, hatchTag),
                "getProxy()-overriding MetaTileEntity must have proxy.{p,k,g} removed");
            assertFalse(hatchTag.hasKey("proxy"));
        } finally {
            GregTechAPI.METATILEENTITIES[32015] = prev32015;
            GregTechAPI.METATILEENTITIES[31001] = prevHatch;
        }
    }

    @Test
    void essentiaOutputHatchMeBlockTEContainerIndex3IsSanitizedAndNon3IsIgnored() throws Exception {
        Class<?> containerClass;
        try {
            containerClass = Class.forName("goodgenerator.blocks.regularBlock.BlockTEContainer");
        } catch (ClassNotFoundException | LinkageError optionalAbsent) {
            return; // Optional GoodGenerator or transitive Thaumcraft API absent on classpath.
        }
        Field indexField = containerClass.getDeclaredField("index");
        indexField.setAccessible(true);

        Block essentiaHatch = (Block) UNSAFE.allocateInstance(containerClass);
        indexField.setInt(essentiaHatch, 3);
        NBTTagCompound tag3 = makeFlatProxyTag(0, 42, 1001L, 2002L);
        assertTrue(
            HologramNetworkSchemas.sanitizeExternalReferencesStrict(essentiaHatch, 0, tag3),
            "BlockTEContainer index 3 (EssentiaOutputHatch_ME) must be recognized and sanitized");
        assertFalse(tag3.hasKey("proxy"));
        assertEquals("fluid-mode-1", tag3.getString("keptConfig"));

        Block otherContainer = (Block) UNSAFE.allocateInstance(containerClass);
        indexField.setInt(otherContainer, 2);
        NBTTagCompound tag2 = makeFlatProxyTag(0, 42, 1001L, 2002L);
        assertFalse(
            HologramNetworkSchemas.sanitizeExternalReferencesStrict(otherContainer, 0, tag2),
            "BlockTEContainer with index != 3 must not be treated as EssentiaOutputHatch_ME");
        assertTrue(tag2.hasKey("proxy"));
    }

    @Test
    void unknownProxyFormatOnGridProxyableHostIsRejectedInStrictPublicMode() throws Exception {
        IMetaTileEntity prev = installMetaTile(14101, ConcreteProxyableMetaTile.class);
        try {
            NBTTagCompound malformed = new NBTTagCompound();
            malformed.setInteger("mID", 14101);
            NBTTagCompound unknownProxy = new NBTTagCompound();
            unknownProxy.setString("customGridToken", "secret-token-xyz");
            malformed.setTag("proxy", unknownProxy);
            NBTTagCompound snapshot = (NBTTagCompound) malformed.copy();
            assertThrows(
                IOException.class,
                () -> HologramNetworkSchemas
                    .sanitizeExternalReferencesStrict(GregTechAPI.sBlockMachines, 14101, malformed),
                "unknown proxy format must be rejected for public sharing");
            assertEquals(snapshot, malformed, "rejected payload must preserve original");
        } finally {
            GregTechAPI.METATILEENTITIES[14101] = prev;
        }
    }

    @Test
    void unrelatedBlockWithProxyFieldOrForgedIdIsNotFalselyTreatedAsGridProxyable() {
        Block ordinary = new Block(Material.rock) {};
        NBTTagCompound forged = makeFlatProxyTag(0, 11, 22L, 33L);
        forged.setString("id", "EssentiaOutputHatch_ME");
        assertFalse(
            HologramNetworkSchemas.removeExternalReferences(ordinary, 0, forged),
            "untrusted NBT id alone must never classify an ordinary block as EssentiaOutputHatch_ME");
        assertTrue(forged.hasKey("proxy"), "unrelated same-name proxy field must remain untouched");
    }

    @Test
    void serverLibraryCanonicalEnforcesPublicFloorAndSanitizesCellsAndPalette() throws Exception {
        IMetaTileEntity prev14101 = installMetaTile(14101, ConcreteProxyableMetaTile.class);
        IMetaTileEntity prev32015 = installMetaTile(32015, ConcreteProxyableMetaTile.class);
        try {
            String blockName = ensureRegisteredMachinesBlockName();

            NBTTagCompound lmaTag = makeLma14101Tag(37, 81L, 99L, true);
            lmaTag.setString("ownerName", "alice");
            lmaTag.setString("mOwnerName", "alice");

            NBTTagCompound yottaTag = makeFlatProxyTag(32015, 12, 345L, 678L);
            yottaTag.setString("owner", "bob");
            yottaTag.setString("ownerUUID", "11111111-2222-3333-4444-555555555555");

            HologramPresets.Preset source = makeCanonicalPreset(
                makeMachineCell(blockName, 14101, 0, lmaTag),
                makeMachineCell(blockName, 32015, 1, yottaTag));
            assertEquals(0, source.deidentificationLevel, "uploader self-reports level 0");

            HologramPresets.Preset canonical = HologramServerLibrary.canonical(source);
            assertEquals(
                HologramDeidentification.PUBLIC_SHARE_FLOOR,
                canonical.deidentificationLevel,
                "canonical must enforce public deidentification floor 6");

            NBTTagCompound sanitizedCell = HologramBlueprintNbt.decode(canonical.cells.get(0).tileNbt);
            assertFalse(sanitizedCell.hasKey("proxy"), "cells 14101 proxy must be stripped");
            assertEquals(0, sanitizedCell.getInteger("ownerId"), "cells 14101 ownerId must be cleared");
            assertEquals(0L, sanitizedCell.getLong("ownerID"), "cells 14101 ownerID must be cleared");
            assertEquals("", sanitizedCell.getString("ownerName"), "cells 14101 ownerName must be cleared");
            assertEquals("", sanitizedCell.getString("mOwnerName"), "cells 14101 mOwnerName must be cleared");
            assertEquals(
                "keep-in-recipe",
                sanitizedCell.getCompoundTag("encodedRecipe")
                    .getCompoundTag("tag")
                    .getString("proxy"),
                "nested recipe ItemStack must survive canonicalization");

            NBTTagCompound sanitizedPalette = HologramBlueprintNbt.decode(canonical.palette.get(0).tileNbt);
            assertFalse(sanitizedPalette.hasKey("proxy"), "palette 32015 proxy must be stripped");
            assertEquals("", sanitizedPalette.getString("owner"), "palette 32015 owner must be cleared");
            assertEquals("", sanitizedPalette.getString("ownerUUID"), "palette 32015 ownerUUID must be cleared");
            assertEquals("fluid-mode-1", sanitizedPalette.getString("keptConfig"), "unrelated config must survive");
        } finally {
            GregTechAPI.METATILEENTITIES[14101] = prev14101;
            GregTechAPI.METATILEENTITIES[32015] = prev32015;
        }
    }

    @Test
    void serverLibraryCanonicalRejectsUnknownProxyFormatWithoutMutatingInput() throws Exception {
        IMetaTileEntity prev14101 = installMetaTile(14101, ConcreteProxyableMetaTile.class);
        try {
            String blockName = ensureRegisteredMachinesBlockName();

            NBTTagCompound malformed = new NBTTagCompound();
            malformed.setInteger("mID", 14101);
            NBTTagCompound unknownProxy = new NBTTagCompound();
            unknownProxy.setString("customGridToken", "secret-token-xyz");
            malformed.setTag("proxy", unknownProxy);

            HologramPresets.Preset source = makeCanonicalPreset(makeMachineCell(blockName, 14101, 0, malformed), null);
            String originalTileNbt = source.cells.get(0).tileNbt;
            int originalLevel = source.deidentificationLevel;

            assertThrows(
                IOException.class,
                () -> HologramServerLibrary.canonical(source),
                "canonical must reject unknown proxy format with IOException");
            assertEquals(originalLevel, source.deidentificationLevel, "rejected input level must remain unchanged");
            assertEquals(originalTileNbt, source.cells.get(0).tileNbt, "rejected input tileNbt must remain unchanged");
            assertEquals(
                "secret-token-xyz",
                HologramBlueprintNbt.decode(source.cells.get(0).tileNbt)
                    .getCompoundTag("proxy")
                    .getString("customGridToken"),
                "rejected input proxy payload must remain intact");
        } finally {
            GregTechAPI.METATILEENTITIES[14101] = prev14101;
        }
    }

    @Property(tries = 200)
    void lma14101SanitizationIsIdempotentAcrossRandomIdentities(@ForAll @IntRange(min = 1, max = 100000) int playerId,
        @ForAll @LongRange(min = 1L, max = 1000000000L) long secKey,
        @ForAll @LongRange(min = 1L, max = 1000000000L) long gridId, @ForAll boolean connected) throws Exception {
        IMetaTileEntity prev = installMetaTile(14101, ConcreteProxyableMetaTile.class);
        try {
            NBTTagCompound tag = makeLma14101Tag(playerId, secKey, gridId, connected);
            HologramNetworkSchemas.sanitizeExternalReferencesStrict(GregTechAPI.sBlockMachines, 14101, tag);
            assertFalse(tag.hasKey("proxy"));
            NBTTagCompound afterFirst = (NBTTagCompound) tag.copy();
            boolean secondChanged = HologramNetworkSchemas
                .sanitizeExternalReferencesStrict(GregTechAPI.sBlockMachines, 14101, tag);
            assertFalse(secondChanged, "second sanitization pass must be a no-op");
            assertEquals(afterFirst, tag, "sanitization must be idempotent");

            NBTTagCompound deidTag = makeLma14101Tag(playerId, secKey, gridId, connected);
            HologramDeidentification.project(deidTag, 6);
            assertFalse(deidTag.hasKey("proxy"), "Deidentification L6 must strip 14101 proxy");
            assertEquals(
                3,
                deidTag.getTag("ownerId")
                    .getId(),
                "Int ownerId type must be preserved");
            assertEquals(0, deidTag.getInteger("ownerId"));
            assertEquals(
                4,
                deidTag.getTag("ownerID")
                    .getId(),
                "Long ownerID type must be preserved");
            assertEquals(0L, deidTag.getLong("ownerID"));
            assertEquals(
                "keep-in-recipe",
                deidTag.getCompoundTag("encodedRecipe")
                    .getCompoundTag("tag")
                    .getString("proxy"));
        } finally {
            GregTechAPI.METATILEENTITIES[14101] = prev;
        }
    }

    @Property(tries = 200)
    void serverLibraryCanonicalEnforcesPublicFloorAcrossRandomLowLevels(
        @ForAll @IntRange(min = 0, max = 5) int selfReportedLevel,
        @ForAll @IntRange(min = 1, max = 100000) int playerId,
        @ForAll @LongRange(min = 1L, max = 1000000000L) long secKey,
        @ForAll @LongRange(min = 1L, max = 1000000000L) long gridId, @ForAll boolean connected) throws Exception {
        IMetaTileEntity prev14101 = installMetaTile(14101, ConcreteProxyableMetaTile.class);
        IMetaTileEntity prev32015 = installMetaTile(32015, ConcreteProxyableMetaTile.class);
        try {
            String blockName = ensureRegisteredMachinesBlockName();

            NBTTagCompound lmaTag = makeLma14101Tag(playerId, secKey, gridId, connected);
            lmaTag.setString("ownerName", "player_" + playerId);
            lmaTag.setString("mOwnerName", "player_" + playerId);

            NBTTagCompound yottaTag = makeFlatProxyTag(32015, playerId, secKey, gridId);
            yottaTag.setString("owner", "bob_" + playerId);
            yottaTag.setString("ownerUUID", "11111111-2222-3333-4444-555555555555");

            HologramPresets.Preset source = makeCanonicalPreset(
                makeMachineCell(blockName, 14101, 0, lmaTag),
                makeMachineCell(blockName, 32015, 1, yottaTag));
            source.deidentificationLevel = selfReportedLevel;

            HologramPresets.Preset canonical = HologramServerLibrary.canonical(source);
            assertTrue(
                canonical.deidentificationLevel >= HologramDeidentification.PUBLIC_SHARE_FLOOR,
                "canonical must enforce public floor 6 even when uploader reports " + selfReportedLevel);

            NBTTagCompound sanitizedCell = HologramBlueprintNbt.decode(canonical.cells.get(0).tileNbt);
            assertFalse(sanitizedCell.hasKey("proxy"));
            assertEquals(0, sanitizedCell.getInteger("ownerId"));
            assertEquals(0L, sanitizedCell.getLong("ownerID"));
            assertEquals("", sanitizedCell.getString("ownerName"));
            assertEquals("", sanitizedCell.getString("mOwnerName"));
            assertEquals(
                "keep-in-recipe",
                sanitizedCell.getCompoundTag("encodedRecipe")
                    .getCompoundTag("tag")
                    .getString("proxy"));

            NBTTagCompound sanitizedPalette = HologramBlueprintNbt.decode(canonical.palette.get(0).tileNbt);
            assertFalse(sanitizedPalette.hasKey("proxy"));
            assertEquals("", sanitizedPalette.getString("owner"));
            assertEquals("", sanitizedPalette.getString("ownerUUID"));
            assertEquals("fluid-mode-1", sanitizedPalette.getString("keptConfig"));
        } finally {
            GregTechAPI.METATILEENTITIES[14101] = prev14101;
            GregTechAPI.METATILEENTITIES[32015] = prev32015;
        }
    }

    @Property(tries = 200)
    void paletteNetworkBindingsAndAePolicySanitizeAllSensitiveFields(@ForAll @IntRange(min = -10, max = 10) int dim,
        @ForAll @IntRange(min = -1000, max = 1000) int ax, @ForAll @IntRange(min = 1, max = 250) int ay,
        @ForAll @IntRange(min = -1000, max = 1000) int az, @ForAll @IntRange(min = 1, max = 100000) int playerId,
        @ForAll @LongRange(min = 1L, max = 1000000000L) long secKey) throws Exception {
        IMetaTileEntity prev32015 = installMetaTile(32015, ConcreteProxyableMetaTile.class);
        try {
            String blockName = ensureRegisteredMachinesBlockName();

            NBTTagCompound plainCell = new NBTTagCompound();
            plainCell.setInteger("mID", 1);

            NBTTagCompound paletteAnchorTag = makeFlatProxyTag(32015, playerId, secKey, secKey + 1L);
            NBTTagCompound captureAnchor = new NBTTagCompound();
            captureAnchor.setInteger("anchorDim", dim);
            captureAnchor.setInteger("anchorX", ax);
            captureAnchor.setInteger("anchorY", ay);
            captureAnchor.setInteger("anchorZ", az);
            paletteAnchorTag.setTag(HologramNetworkBindings.CAPTURE_ANCHOR, captureAnchor);
            paletteAnchorTag.setString("GTSWN_IncorporationIdentity", "inc-" + playerId);

            NBTTagCompound panelTag = new NBTTagCompound();
            panelTag.setString("id", "gtswn.network_info_panel");
            NBTTagCompound panelProxy = new NBTTagCompound();
            panelProxy.setInteger("p", playerId);
            panelTag.setTag("proxy", panelProxy);
            panelTag.setLong("lastAESampleTick", secKey);

            NBTTagCompound extenderTag = new NBTTagCompound();
            extenderTag.setString("id", "gtswn.network_info_panel_extender");
            extenderTag.setInteger("coreX", ax);
            extenderTag.setInteger("coreY", ay);
            extenderTag.setInteger("coreZ", az);
            extenderTag.setBoolean("partOfScreen", true);

            HologramPresets.Preset preset = makeCanonicalPreset(
                makeMachineCell(blockName, 1, 0, plainCell),
                makeMachineCell(blockName, 32015, 0, paletteAnchorTag));
            preset.palette.add(makeMachineCell(blockName, 1, 1, panelTag));
            preset.palette.add(makeMachineCell(blockName, 1, 2, extenderTag));

            HologramAePolicy.Draft draft = HologramAePolicy.sanitizeOwned(
                preset,
                Collections.emptyMap(),
                Collections.emptyMap(),
                HologramAePolicy.PreparationProgress.NONE);
            assertTrue(
                draft.preset.deidentificationLevel >= 1,
                "palette identity boundary must elevate deidentificationLevel >= 1");

            NBTTagCompound p0 = HologramBlueprintNbt.decode(draft.preset.palette.get(0).tileNbt);
            assertFalse(p0.hasKey("proxy"), "palette proxy must be stripped");
            assertFalse(p0.hasKey(HologramNetworkBindings.CAPTURE_ANCHOR), "palette CAPTURE_ANCHOR must be stripped");
            assertFalse(
                p0.hasKey("GTSWN_IncorporationIdentity"),
                "palette GTSWN_IncorporationIdentity must be stripped");

            NBTTagCompound p1 = HologramBlueprintNbt.decode(draft.preset.palette.get(1).tileNbt);
            assertFalse(p1.hasKey("proxy"), "palette info panel proxy must be stripped");
            assertFalse(p1.hasKey("lastAESampleTick"), "palette info panel lastAESampleTick must be stripped");

            NBTTagCompound p2 = HologramBlueprintNbt.decode(draft.preset.palette.get(2).tileNbt);
            assertFalse(p2.hasKey("coreX"), "palette extender coreX must be stripped");
            assertFalse(p2.hasKey("coreY"), "palette extender coreY must be stripped");
            assertFalse(p2.hasKey("coreZ"), "palette extender coreZ must be stripped");
            assertFalse(p2.hasKey("partOfScreen"), "palette extender partOfScreen must be stripped");
        } finally {
            GregTechAPI.METATILEENTITIES[32015] = prev32015;
        }
    }

    @Property(tries = 30)
    void declaredPublicLevelDoesNotExemptOwnerWithoutProxy(@ForAll @IntRange(min = 6, max = 10) int level,
        @ForAll boolean paletteOnly, @ForAll @IntRange(min = 1, max = 100000) int playerId) throws Exception {
        IMetaTileEntity prev = installMetaTile(14101, ConcreteProxyableMetaTile.class);
        try {
            String block = ensureRegisteredMachinesBlockName();
            NBTTagCompound raw = makeLma14101Tag(playerId, 123L, 456L, false);
            raw.removeTag("proxy");
            raw.removeTag("ownerId");
            raw.removeTag("ownerID");
            HologramPresets.Cell cell = makeMachineCell(block, 14101, 0, raw);
            HologramPresets.Cell palette = makeMachineCell(block, 14101, 1, raw);
            raw.setString("ownerName", "legacy_" + playerId);
            (paletteOnly ? palette : cell).tileNbt = HologramBlueprintNbt.encodeCanonical(raw);
            HologramPresets.Preset legacy = makeCanonicalPreset(cell, palette);
            legacy.id = "public_11111111-2222-3333-4444-555555555555";
            legacy.deidentificationLevel = level;
            legacy.deidentificationVersion = HologramDeidentification.VERSION;
            HologramBlueprintVersions.stampSaved(legacy);
            byte[] stored = HologramBlueprintCompactCodec
                .encodeEnvelope(legacy, "11111111-2222-3333-4444-555555555555", "uploader");
            HologramPresets.Preset before = HologramBlueprintSharing
                .decodeStored(HologramBlueprintCompactCodec.publicShare(stored));
            NBTTagCompound original = HologramBlueprintNbt
                .decode((paletteOnly ? before.palette : before.cells).get(0).tileNbt);
            assertEquals("legacy_" + playerId, original.getString("ownerName"));
            byte[] downloaded = HologramServerLibrary.sanitizePublicDownloadJson(stored);
            HologramPresets.Preset result = HologramBlueprintSharing.decodeStored(downloaded);
            NBTTagCompound clean = HologramBlueprintNbt
                .decode((paletteOnly ? result.palette : result.cells).get(0).tileNbt);
            assertEquals("", clean.getString("ownerName"));
            // The portable codec may normalize numeric registry IDs. Recipe-owned NBT must remain intact.
            assertEquals(
                original.getCompoundTag("encodedRecipe")
                    .getTag("tag"),
                clean.getCompoundTag("encodedRecipe")
                    .getTag("tag"));
            assertFalse(HologramServerLibrary.needsPublicResanitization(result));
        } finally {
            GregTechAPI.METATILEENTITIES[14101] = prev;
        }
    }

    @Property(tries = 200)
    void legacyPublicDownloadAndUpgradeResanitizeLowLevelBlueprints(@ForAll @IntRange(min = 0, max = 5) int legacyLevel,
        @ForAll @IntRange(min = 1, max = 100000) int playerId,
        @ForAll @LongRange(min = 1L, max = 1000000000L) long secKey,
        @ForAll @LongRange(min = 1L, max = 1000000000L) long gridId) throws Exception {
        IMetaTileEntity prev14101 = installMetaTile(14101, ConcreteProxyableMetaTile.class);
        IMetaTileEntity prev32015 = installMetaTile(32015, ConcreteProxyableMetaTile.class);
        try {
            String blockName = ensureRegisteredMachinesBlockName();

            NBTTagCompound lmaTag = makeLma14101Tag(playerId, secKey, gridId, true);
            lmaTag.setString("ownerName", "legacy_" + playerId);
            NBTTagCompound yottaTag = makeFlatProxyTag(32015, playerId, secKey, gridId);
            yottaTag.setString("owner", "legacy_pal_" + playerId);

            HologramPresets.Preset legacy = makeCanonicalPreset(
                makeMachineCell(blockName, 14101, 0, lmaTag),
                makeMachineCell(blockName, 32015, 1, yottaTag));
            legacy.id = "public_11111111-2222-3333-4444-555555555555";
            legacy.deidentificationLevel = legacyLevel;
            legacy.deidentificationVersion = HologramDeidentification.VERSION;
            HologramBlueprintVersions.stampSaved(legacy);

            byte[] storedBytes = HologramBlueprintCompactCodec
                .encodeEnvelope(legacy, "11111111-2222-3333-4444-555555555555", "uploader");

            // 1. Public download path must re-sanitize legacy low-level / dirty disk bytes.
            byte[] downloadedJson = HologramServerLibrary.sanitizePublicDownloadJson(storedBytes);
            HologramPresets.Preset downloaded = HologramBlueprintSharing.decodeStored(downloadedJson);
            assertTrue(
                downloaded.deidentificationLevel >= HologramDeidentification.PUBLIC_SHARE_FLOOR,
                "downloaded legacy public blueprint must enforce floor 6");
            NBTTagCompound dlCell = HologramBlueprintNbt.decode(downloaded.cells.get(0).tileNbt);
            NBTTagCompound dlPalette = HologramBlueprintNbt.decode(downloaded.palette.get(0).tileNbt);
            assertFalse(dlCell.hasKey("proxy"), "downloaded cell proxy must be stripped");
            assertEquals("", dlCell.getString("ownerName"), "downloaded cell ownerName must be cleared");
            assertFalse(dlPalette.hasKey("proxy"), "downloaded palette proxy must be stripped");
            assertEquals("", dlPalette.getString("owner"), "downloaded palette owner must be cleared");

            // 2. Public upgrade path must re-run canonical() and never stamp unsanitized bytes as current.
            byte[] upgradedBytes = HologramBlueprintUpgrade
                .migrate(storedBytes, HologramBlueprintArtifact.MAX_JSON_BYTES, () -> true, true);
            assertFalse(upgradedBytes == storedBytes, "unsanitized public blueprint must be rewritten during upgrade");
            HologramPresets.Preset upgraded = HologramBlueprintSharing
                .decodeStored(HologramBlueprintCompactCodec.publicShare(upgradedBytes));
            assertTrue(
                upgraded.deidentificationLevel >= HologramDeidentification.PUBLIC_SHARE_FLOOR,
                "upgraded public blueprint must enforce floor 6");
            assertFalse(
                HologramBlueprintNbt.decode(upgraded.cells.get(0).tileNbt)
                    .hasKey("proxy"),
                "upgraded cell proxy must be stripped");
            assertFalse(
                HologramBlueprintNbt.decode(upgraded.palette.get(0).tileNbt)
                    .hasKey("proxy"),
                "upgraded palette proxy must be stripped");

            // 3. Public share export workflow must ignore low client-supplied deidentificationLevel.
            NBTTagCompound shareRequest = new NBTTagCompound();
            shareRequest.setBoolean("publicShare", true);
            shareRequest.setInteger("deidentificationLevel", legacyLevel);
            assertTrue(
                HologramLibraryWorkflow.effectiveExportDeidentificationLevel(shareRequest, legacy)
                    >= HologramDeidentification.PUBLIC_SHARE_FLOOR,
                "public share export must enforce floor 6");
        } finally {
            GregTechAPI.METATILEENTITIES[14101] = prev14101;
            GregTechAPI.METATILEENTITIES[32015] = prev32015;
        }
    }

    @Property(tries = 200)
    void blueprintNbtRewritePreservesNumericOwnerTypesAndCleansNestedNonRecipeSubtrees(
        @ForAll @IntRange(min = 1, max = 100000) int intOwner,
        @ForAll @LongRange(min = 1L, max = 1000000000L) long longOwner,
        @ForAll @IntRange(min = 1, max = 30000) int shortOwner, @ForAll @IntRange(min = 1, max = 120) int byteOwner) {
        NBTTagCompound root = new NBTTagCompound();
        root.setInteger("ownerId", intOwner);
        root.setLong("ownerID", longOwner);
        root.setShort("owner_id", (short) shortOwner);
        root.setString("ownerName", "alice_" + intOwner);

        NBTTagCompound nested = new NBTTagCompound();
        nested.setByte("ownerId", (byte) byteOwner);
        nested.setIntArray("ownerUUID", new int[] { intOwner, shortOwner, byteOwner, 7 });
        nested.setString("mOwnerName", "nested_" + intOwner);
        root.setTag("subModule", nested);

        NBTTagCompound recipeItem = new NBTTagCompound();
        recipeItem.setShort("id", (short) 1);
        recipeItem.setByte("Count", (byte) 4);
        recipeItem.setShort("Damage", (short) 0);
        NBTTagCompound recipeTag = new NBTTagCompound();
        recipeTag.setString("ownerName", "keep-in-recipe");
        recipeTag.setInteger("ownerId", intOwner);
        recipeItem.setTag("tag", recipeTag);
        root.setTag("encodedRecipe", recipeItem);

        HologramBlueprintNbt.rewrite(root, null, "", false, false);

        assertEquals(
            3,
            root.getTag("ownerId")
                .getId(),
            "int ownerId tag type must stay NBTTagInt");
        assertEquals(0, root.getInteger("ownerId"));
        assertEquals(
            4,
            root.getTag("ownerID")
                .getId(),
            "long ownerID tag type must stay NBTTagLong");
        assertEquals(0L, root.getLong("ownerID"));
        assertEquals(
            2,
            root.getTag("owner_id")
                .getId(),
            "short owner_id tag type must stay NBTTagShort");
        assertEquals((short) 0, root.getShort("owner_id"));
        assertEquals("", root.getString("ownerName"));

        NBTTagCompound nestedAfter = root.getCompoundTag("subModule");
        assertEquals(
            1,
            nestedAfter.getTag("ownerId")
                .getId(),
            "nested byte ownerId tag type must stay NBTTagByte");
        assertEquals((byte) 0, nestedAfter.getByte("ownerId"));
        assertEquals(
            11,
            nestedAfter.getTag("ownerUUID")
                .getId(),
            "nested int[] ownerUUID tag type must stay NBTTagIntArray");
        assertTrue(java.util.Arrays.equals(new int[] { 0, 0, 0, 0 }, nestedAfter.getIntArray("ownerUUID")));
        assertEquals("", nestedAfter.getString("mOwnerName"));

        NBTTagCompound recipeAfter = root.getCompoundTag("encodedRecipe")
            .getCompoundTag("tag");
        assertEquals("keep-in-recipe", recipeAfter.getString("ownerName"), "recipe ItemStack must remain untouched");
        assertEquals(intOwner, recipeAfter.getInteger("ownerId"), "recipe ItemStack ownerId must remain untouched");
    }

    @Property(tries = 200)
    void unknownProxyFormatIsRejectedWithoutMutationAcrossGtAndStandaloneHosts(
        @ForAll @AlphaChars @StringLength(min = 3, max = 20) String keySuffix,
        @ForAll @AlphaChars @StringLength(min = 3, max = 20) String secretValue) throws Exception {
        String unknownKey = "x_" + keySuffix;
        IMetaTileEntity prev14101 = installMetaTile(14101, ConcreteProxyableMetaTile.class);
        Map<String, Class<?>> tileMap = tileEntityNameToClassMap();
        String standaloneTileId = "gtmb.stage1a.standalone_proxyable";
        Class<?> prevTile = tileMap.put(standaloneTileId, StandaloneProxyableTile.class);
        try {
            String blockName = ensureRegisteredMachinesBlockName();

            // 1. GT mID host with unknown proxy format
            NBTTagCompound gtMalformed = new NBTTagCompound();
            gtMalformed.setInteger("mID", 14101);
            NBTTagCompound unknownProxy = new NBTTagCompound();
            unknownProxy.setString(unknownKey, secretValue);
            gtMalformed.setTag("proxy", unknownProxy);

            HologramPresets.Preset source = makeCanonicalPreset(
                makeMachineCell(blockName, 14101, 0, gtMalformed),
                null);
            String originalEncoded = source.cells.get(0).tileNbt;

            assertEquals(
                1,
                HologramBlueprintProcessing.minimumLevel(source),
                "minimumLevel must detect unknown proxy format on IGridProxyable host as >= 1");
            assertThrows(
                IOException.class,
                () -> HologramServerLibrary.canonical(source),
                "canonical must reject unknown proxy format");
            assertEquals(originalEncoded, source.cells.get(0).tileNbt, "rejected input must remain unmutated");

            // 2. Standalone IGridProxyable TileEntity host (no mID) with unknown proxy format
            Block standaloneBlock = new StandaloneProxyableBlock();
            NBTTagCompound standaloneTag = new NBTTagCompound();
            standaloneTag.setString("id", standaloneTileId);
            standaloneTag.setTag("proxy", unknownProxy.copy());
            NBTTagCompound standaloneSnapshot = (NBTTagCompound) standaloneTag.copy();

            assertTrue(
                HologramNetworkSchemas.isGridProxyableHost(standaloneBlock, 0, standaloneTag),
                "standalone ITileEntityProvider with IGridProxyable TileEntity must be detected");
            assertThrows(
                IOException.class,
                () -> HologramNetworkSchemas.sanitizeExternalReferencesStrict(standaloneBlock, 0, standaloneTag),
                "standalone host unknown proxy must be rejected in strict mode");
            assertEquals(standaloneSnapshot, standaloneTag, "standalone rejected payload must remain unmutated");

            String projectedStandalone = HologramDeidentification
                .project(standaloneBlock, HologramBlueprintNbt.encodeCanonical(standaloneTag), 6);
            assertTrue(
                HologramBlueprintNbt.decode(projectedStandalone)
                    .hasKey("proxy"),
                "Deidentification must not silently delete unknown proxy on mID-less IGridProxyable host");

            // 3. Ordinary non-TE block with forged standaloneTileId must NOT be classified as IGridProxyable
            Block ordinary = new Block(Material.rock) {};
            NBTTagCompound forged = makeFlatProxyTag(0, 11, 22L, 33L);
            forged.setString("id", standaloneTileId);
            assertFalse(
                HologramNetworkSchemas.isGridProxyableHost(ordinary, 0, forged),
                "ordinary block with forged TileEntity id must never be trusted");
        } finally {
            GregTechAPI.METATILEENTITIES[14101] = prev14101;
            if (prevTile == null) tileMap.remove(standaloneTileId);
            else tileMap.put(standaloneTileId, prevTile);
        }
    }
}
