// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.entity.player.PlayerCapabilities;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.stats.StatBase;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.gen.ChunkProviderServer;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.BlockSnapshot;
import net.minecraftforge.event.world.BlockEvent;

import org.apache.commons.lang3.tuple.Pair;

import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.gtnewhorizon.structurelib.structure.AutoPlaceEnvironment;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.StructureUtility;
import com.miaokatze.gtmb.client.hologram.HologramEbfCoilClientWireCheck;
import com.miaokatze.gtmb.testutil.SimpleAssert;
import com.mojang.authlib.GameProfile;

import cpw.mods.fml.common.eventhandler.Event;
import cpw.mods.fml.common.eventhandler.EventBus;
import gregtech.api.GregTechAPI;
import gregtech.api.enums.HeatingCoilLevel;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.util.GTStructureUtility;
import gregtech.common.blocks.BlockCasings5;
import gregtech.common.data.GTCoilTracker;
import gregtech.common.tileentities.machines.multi.MTEElectricBlastFurnace;

/** Actual native factories must remain constructible while unknown callbacks retain no placement authority. */
final class HologramNativeAdmissionRegression {

    private HologramNativeAdmissionRegression() {}

    static void run() {
        try {
            nativeFurnace();
            nativeTieredAndKnownChain();
            nativeOutputContract();
            failedPlacementRollsBack();
            unknownAndDisplayOnly();
            for (var result : LampRollback.values()) cancelledLamp(result);
        } catch (ReflectiveOperationException | IOException failure) {
            throw new AssertionError("native construction declaration admission", failure);
        }
    }

    private static void nativeFurnace() throws ReflectiveOperationException, IOException {
        Block previousCasing = GregTechAPI.sBlockCasings1, previousCoil = GregTechAPI.sBlockCasings5;
        try {
            if (GregTechAPI.sBlockCasings1 == null) GregTechAPI.sBlockCasings1 = Blocks.wool;
            String key = "gtmb:native_admission_coil";
            Block registered = (Block) Block.blockRegistry.getObject(key);
            BlockCasings5 coil = registered instanceof BlockCasings5 ? (BlockCasings5) registered : null;
            if (coil == null) {
                coil = (BlockCasings5) unsafe().allocateInstance(BlockCasings5.class);
                Field delegate = TestSupport.field(Block.class, "delegate");
                delegate.set(
                    coil,
                    ((cpw.mods.fml.common.registry.FMLControlledNamespacedRegistry) Block.blockRegistry)
                        .getDelegate(coil, Block.class));
                coil.stepSound = Blocks.iron_block.stepSound;
                int id = 3900;
                while (Block.getBlockById(id) != null && Block.getBlockById(id) != Blocks.air
                    || Item.getItemById(id) != null) id--;
                Block.blockRegistry.addObject(id, key, coil);
                Item.itemRegistry.addObject(id, key, new ItemBlock(coil) {

                    @Override
                    public int getMetadata(int damage) {
                        return damage;
                    }
                });
            }
            GregTechAPI.sBlockCasings5 = coil;
            MTEElectricBlastFurnace furnace = new MTEElectricBlastFurnace("native_admission_ebf");
            HologramSession session = session();
            session.machine = furnace;
            IStructureElement<?> coilElement = null, casingElement = null;
            ItemStack casingTarget = null;
            int coilCells = 0;
            for (IStructureElement<?> element : furnace.getStructureDefinition()
                .getStructureFor("main")) {
                if (element.isNavigating() || element == StructureUtility.isAir()) continue;
                if (HologramCellPolicy.factory(element, "ofCoil", new java.util.IdentityHashMap<>(), 0)) {
                    coilElement = element;
                    coilCells++;
                } else if (casingElement == null) {
                    HologramCasingFallback.Target fallback = HologramCasingFallback
                        .resolve(element, new ItemStack(Items.feather));
                    if (fallback != null) {
                        casingElement = element;
                        casingTarget = new ItemStack(fallback.block, 1, fallback.meta);
                    }
                }
            }
            SimpleAssert.eq(16, coilCells, "the real industrial blast furnace retains its sixteen native coil cells");
            SimpleAssert.that(casingElement != null, "the real industrial blast furnace exposes its native casing");
            HologramCapture.Cell casing = use(session, casingElement, casingTarget);
            SimpleAssert.eq(null, HologramSourcePolicy.constructionFailure(session), "native EBF casing is admitted");
            place(session, casing, casingTarget);

            ItemStack coilTarget = new ItemStack(coil, 1, 0);
            HologramCapture.Cell coilCell = use(session, coilElement, coilTarget);
            HologramCellPolicy.declaredCandidates(session, coilCell);
            SimpleAssert.that(!coilCell.candidateComplete, "native coil alternatives intentionally remain partial");
            SimpleAssert
                .eq(null, HologramSourcePolicy.constructionFailure(session), "partial native EBF coil is admitted");
            SimpleAssert.eq(null, HologramSourcePolicy.targetFailure(session, coilCell, 0), "the exact coil is proved");
            place(session, coilCell, coilTarget);
            formedCoilReplacement(furnace, coil);
        } finally {
            GregTechAPI.sBlockCasings1 = previousCasing;
            GregTechAPI.sBlockCasings5 = previousCoil;
        }
    }

    private static void formedCoilReplacement(MTEElectricBlastFurnace furnace, BlockCasings5 coil)
        throws ReflectiveOperationException, IOException {
        var world = (Scene) unsafe().allocateInstance(Scene.class);
        world.placed = coil;
        int x = 6, y = 64, z = 9;
        var provider = World.class.getDeclaredField("provider");
        provider.setAccessible(true);
        provider.set(world, new WorldProviderSurface());
        world.theChunkProviderServer = new ChunkProviderServer(world, null, null);
        var chunk = new Chunk(world, 0, 0);
        chunk.isChunkLoaded = true;
        world.theChunkProviderServer.loadedChunkHashMap.add(ChunkCoordIntPair.chunkXZ2Int(0, 0), chunk);
        var level = HeatingCoilLevel.LV;
        furnace.setCoilLevel(level);
        SimpleAssert
            .eq(0, HologramFormedStructure.coilSetting(furnace), "an unformed furnace has no proved coil setting");
        furnace.mMachine = true;
        SimpleAssert.eq(1, HologramFormedStructure.coilSetting(furnace), "native cached tier before any members exist");
        var positions = seedCoilMembers(furnace, x, y, z);
        var originalPositions = new java.util.HashSet<>(positions);
        var targetLevel = HeatingCoilLevel.MV;
        var proof = HologramEbfCoilReplacement.capture(furnace, world, x, y, z);
        var publication = coilSnapshot(coil, positions, level, targetLevel, 1, x, y, z);
        var wireRows = roundTripCoilTarget(publication, 1, x, y, z);
        SimpleAssert.eq(16, publication.rows.size(), "replacing coils publishes sixteen executable rows");
        SimpleAssert.eq(48, publication.offsets.length, "the preview supplies sixteen offset triples");
        for (int ordinal = 0; ordinal < wireRows.size(); ordinal++) {
            var cell = publication.rows.get(ordinal);
            SimpleAssert.that(
                positions.remove(new HologramStructureCursor.Offset(cell.dx(), cell.dy(), cell.dz())),
                "a published row is an exact native coil and appears only once");
            SimpleAssert.eq(1, cell.metadata(), "the new coil is the selected native block metadata");
            SimpleAssert.that(
                wireRows.x(ordinal) == x + cell.dx() && wireRows.y(ordinal) == y + cell.dy()
                    && wireRows.z(ordinal) == z + cell.dz(),
                "the decoded row is at the same world cell as execution");
            SimpleAssert.that(
                !wireRows.descriptor(ordinal)
                    .getBoolean("anchor"),
                "no controller row enters the diff");
        }
        SimpleAssert.that(positions.isEmpty(), "every native coil has a replacement row");
        var payment = publication.demand.maximumPayment(16);
        SimpleAssert.eq(1, payment.size(), "replacement payment is one exact material group");
        SimpleAssert.eq(16, payment.get(0).stackSize, "replacement demand covers the exact sixteen coils");
        var summary = publication.demand.forOperation(HologramStockNativeWire.Operation.REPLACE);
        SimpleAssert.eq(16, summary.exchanges(), "preview counts only changed coil cells");
        SimpleAssert.eq(
            16L,
            summary.rows()
                .stream()
                .mapToLong(HologramNativeMaterialDelta.Row::recovered)
                .sum(),
            "preview counts the replaced coil item");
        requireUnsharedCoils(furnace, world, chunk, proof, x, y, z);

        var nothing = coilSnapshot(coil, originalPositions, level, level, 2, x, y, z);
        SimpleAssert.eq(0, roundTripCoilTarget(nothing, 2, x, y, z).size(), "zero-change compact receipt round trips");
        SimpleAssert.that(
            nothing.rows.isEmpty() && nothing.offsets.length == 0
                && nothing.demand.forOperation(HologramStockNativeWire.Operation.REPLACE)
                    .rows()
                    .isEmpty(),
            "retaining the original level publishes neither work nor materials");

        var cell = publication.rows.get(0);
        int wx = x + cell.dx(), wy = y + cell.dy(), wz = z + cell.dz();
        furnace.mMachine = false;
        SimpleAssert.that(proof.hasOriginal(wx, wy, wz), "old coil identity is independent of native formation");
        world.metadata = 1;
        SimpleAssert.that(!proof.hasOriginal(wx, wy, wz), "another coil tier cannot pass as the old member");
        world.metadata = 0;
        world.placed = Blocks.stone;
        SimpleAssert.that(!proof.hasOriginal(wx, wy, wz), "another block cannot pass as the old member");
        world.placed = coil;
        furnace.mMachine = true;
        long original = furnace.mCoils.getLong(0);
        furnace.mCoils.set(0, furnace.mCoils.getLong(1));
        refusesChangedCoils(proof);
        furnace.mCoils.set(0, CoordinatePacker.pack(x, y, z));
        refusesChangedCoils(proof);
        furnace.mCoils.set(0, original);
        world.unloaded = true;
        refusesChangedCoils(proof);
        world.unloaded = false;
        world.metadata = 1;
        refusesChangedCoils(proof);
    }

    private static final class CoilSnapshot {

        final HologramNativeExecutionRows.View rows;
        final HologramNativeMaterialDelta demand;
        final NBTTagCompound snapshot;
        final int[] offsets;

        CoilSnapshot(HologramNativeExecutionRows.View rows, HologramNativeMaterialDelta demand, NBTTagCompound snapshot,
            int[] offsets) {
            this.rows = rows;
            this.demand = demand;
            this.snapshot = snapshot;
            this.offsets = offsets;
        }
    }

    /** Native declaration fixture for the shared compact snapshot and material ledger. */
    private static CoilSnapshot coilSnapshot(Block block, Set<HologramStructureCursor.Offset> positions,
        HeatingCoilLevel oldLevel, HeatingCoilLevel desired, long revision, int x, int y, int z) {
        var rows = new HologramNativeExecutionRows();
        var delta = new HologramNativeMaterialDelta.Builder();
        var snapshot = new HologramNativeTargetSnapshot(revision, x, y, z);
        int oldMeta = HologramCoilTiers.metadata(oldLevel), newMeta = HologramCoilTiers.metadata(desired);
        var oldItem = HologramBlockIdentity.materialStack(block, oldMeta);
        var newItem = HologramBlockIdentity.materialStack(block, newMeta);
        String id = Block.blockRegistry.getNameForObject(block);
        int[] offsets = new int[oldMeta == newMeta ? 0 : positions.size() * 3];
        int next = 0;
        if (offsets.length > 0) for (var p : positions) {
            offsets[next++] = p.x();
            offsets[next++] = p.y();
            offsets[next++] = p.z();
            rows.add(
                new HologramNativeTargetPlan.Cell(
                    p.x(),
                    p.y(),
                    p.z(),
                    block,
                    newMeta,
                    newItem,
                    -1,
                    null,
                    null,
                    null,
                    null,
                    false));
            var cell = new HologramControllerTarget.Cell(
                x + p.x(),
                y + p.y(),
                z + p.z(),
                p.x(),
                p.y(),
                p.z(),
                id,
                id,
                oldMeta,
                newMeta,
                block,
                block,
                oldItem,
                newItem,
                null,
                null,
                false,
                false,
                false,
                "replace",
                "block",
                "heating_coil",
                "block",
                "",
                -1,
                -1,
                null,
                null,
                -1,
                false,
                HologramControllerTarget.TargetKind.MATERIAL);
            delta.add(cell);
            delta.addExecutionMaterial(false, newItem);
            snapshot.append(cell);
        }
        var demand = delta.seal();
        var metadata = new NBTTagCompound();
        metadata.setBoolean("nativeTargetReady", true);
        metadata.setBoolean("nativeExecutionSupported", true);
        return new CoilSnapshot(
            rows.view(),
            demand,
            snapshot.finish(metadata, demand.forOperation(HologramStockNativeWire.Operation.REPLACE)),
            offsets);
    }

    private static HologramSnapshotPalette.CompactSource roundTripCoilTarget(CoilSnapshot target, long revision, int x,
        int y, int z) throws IOException, ReflectiveOperationException {
        var envelope = (NBTTagCompound) target.snapshot.copy();
        var request = new HologramStockNativeWire.Key(UUID.randomUUID(), revision);
        var settings = new NBTTagCompound();
        settings.setInteger(HologramStockNativeWire.FORMED_COIL_SETTING, 1);
        settings.setInteger(HologramStockNativeWire.COIL_REPLACEMENT_COUNT, target.rows.size());
        settings.setIntArray(HologramStockNativeWire.COIL_REPLACEMENT_OFFSETS, target.offsets);
        var observation = new HologramStockNativeWire.ServerObservation(
            1,
            x,
            y,
            z,
            HologramStockNativeWire.Stage.FORMED,
            revision,
            "",
            settings);
        var reply = new HologramStockNativeWire.Reply(
            request,
            HologramStockNativeWire.Phase.CAPABLE,
            0,
            "",
            observation);
        envelope.setString(
            "session",
            request.request()
                .toString());
        envelope.setTag(HologramNetwork.NATIVE_SITE_REPLY, HologramStockNativeWire.writeReply(reply));
        byte[] encoded = HologramSnapshotCodec.compressPacked(envelope);
        SimpleAssert
            .that(encoded.length < HologramSnapshotAssembly.CHUNK_BYTES, "the coil target fits one snapshot part");
        var decoded = HologramSnapshotCodec.decode(encoded);
        var received = HologramStockNativeWire.readReply(decoded.getCompoundTag(HologramNetwork.NATIVE_SITE_REPLY));
        SimpleAssert.eq(reply, received, "the compact PREPARE payload carries its exact CAPABLE receipt");
        SimpleAssert.that(
            decoded.getInteger("x") == x && decoded.getInteger("y") == y && decoded.getInteger("z") == z,
            "the decoded compact anchor matches the native request");
        if (target.offsets.length != 0) HologramEbfCoilClientWireCheck.verify(decoded, received, 2);
        var rows = HologramSnapshotPalette.compactSource(decoded);
        SimpleAssert.eq(target.rows.size(), rows.size(), "the compact payload has exactly the execution rows");

        envelope.removeTag("x");
        refusesMalformedCompactAnchor(envelope);
        envelope.setString("x", Integer.toString(x));
        refusesMalformedCompactAnchor(envelope);
        var wrongAnchor = new NBTTagCompound();
        wrongAnchor.setInteger("x", x + 1);
        try {
            new HologramNativeTargetSnapshot(revision, x, y, z)
                .finish(wrongAnchor, target.demand.forOperation(HologramStockNativeWire.Operation.REPLACE));
            throw new AssertionError("target metadata overrode its captured anchor");
        } catch (IllegalArgumentException rejected) {}
        return rows;
    }

    private static void refusesMalformedCompactAnchor(NBTTagCompound envelope) throws IOException {
        try {
            HologramSnapshotCodec.compressPacked(envelope);
            throw new AssertionError("the snapshot codec accepted a missing or mistyped compact anchor");
        } catch (IOException rejected) {
            if (!"snapshot compact anchor type".equals(rejected.getMessage())) throw rejected;
        }
    }

    private static java.util.Set<HologramStructureCursor.Offset> seedCoilMembers(MTEElectricBlastFurnace furnace, int x,
        int y, int z) {
        furnace.mCoils.clear();
        var elements = furnace.getStructureDefinition()
            .getStructureFor("main");
        var cursor = new HologramStructureCursor(elements, 1, 3, 0);
        var positions = new java.util.HashSet<HologramStructureCursor.Offset>();
        for (var element : elements) {
            var offset = cursor.declarationOffset(furnace.getExtendedFacing());
            if (offset != null && HologramCellPolicy.factory(element, "ofCoil", new java.util.IdentityHashMap<>(), 0)) {
                positions.add(offset);
                furnace.mCoils.add(CoordinatePacker.pack(x + offset.x(), y + offset.y(), z + offset.z()));
            }
        }
        return positions;
    }

    private static void requireUnsharedCoils(MTEElectricBlastFurnace furnace, Scene world, Chunk chunk,
        HologramEbfCoilReplacement proof, int x, int y, int z) throws ReflectiveOperationException, IOException {
        var other = new MTEElectricBlastFurnace("native_admission_second_ebf");
        other.mMachine = true;
        other.setCoilLevel(HeatingCoilLevel.LV);
        var tile = (BaseMetaTileEntity) unsafe().allocateInstance(BaseMetaTileEntity.class);
        tile.setWorldObj(world);
        other.setBaseMetaTileEntity(tile);
        int[] step = new int[3];
        furnace.getExtendedFacing()
            .getWorldOffset(new int[] { 1, 0, 0 }, step);
        var separated = new ChunkPosition(x + 3 * step[0], y + 3 * step[1], z + 3 * step[2]);
        seedCoilMembers(other, separated.chunkPosX, separated.chunkPosY, separated.chunkPosZ);
        chunk.chunkTileEntityMap.put(separated, tile);
        proof.requireUnshared();
        chunk.chunkTileEntityMap.remove(separated);

        var shared = new ChunkPosition(x + 2 * step[0], y + 2 * step[1], z + 2 * step[2]);
        seedCoilMembers(other, shared.chunkPosX, shared.chunkPosY, shared.chunkPosZ);
        chunk.chunkTileEntityMap.put(shared, tile);
        refuseSharedCoils(proof, "两台高炉共用这些线圈");
        SimpleAssert.eq(0, world.writes, "the stopped wallsharing EBF is refused without a world write");
        chunk.chunkTileEntityMap.remove(shared);

        var lease = GTCoilTracker.activate(other, other.mCoils);
        SimpleAssert.that(lease != null, "native running coil lease was installed");
        try {
            refuseSharedCoils(proof, "这些线圈正在运行");
        } finally {
            GTCoilTracker.deactivate(lease);
        }
        furnace.mMaxProgresstime = 20;
        refuseSharedCoils(proof, "请等高炉完成当前配方");
        furnace.mMaxProgresstime = 0;
        chunk.isChunkLoaded = false;
        refuseSharedCoils(proof, "无法检查高炉周边的区块");
        chunk.isChunkLoaded = true;
        proof.requireUnshared();
    }

    private static void refuseSharedCoils(HologramEbfCoilReplacement proof, String prefix) {
        try {
            proof.requireUnshared();
            throw new AssertionError("the replacement proof accepted a coil sharing risk: " + prefix);
        } catch (IOException rejected) {
            SimpleAssert.that(
                rejected.getMessage()
                    .startsWith(prefix),
                "coil sharing reason: " + rejected.getMessage());
        }
    }

    private static void refusesChangedCoils(HologramEbfCoilReplacement proof) {
        try {
            proof.requireIntact();
            throw new AssertionError("the replacement proof accepted a changed coil site");
        } catch (IOException rejected) {}
    }

    private static void nativeTieredAndKnownChain() throws ReflectiveOperationException {
        IStructureElement<Object> tiered = StructureUtility.ofBlocksTiered(
            (block, meta) -> { throw new AssertionError("tier extractor must not run during GTMB construction"); },
            Arrays.asList(Pair.of(Blocks.stone, 0), Pair.of(Blocks.dirt, 0)),
            -1,
            (context, tier) -> { throw new AssertionError("native tier setter must not run"); },
            context -> { throw new AssertionError("native tier getter must not run"); });
        HologramSession session = session();
        ItemStack stone = new ItemStack(Blocks.stone);
        HologramCapture.Cell cell = use(session, tiered, stone);
        HologramCellPolicy.declaredCandidates(session, cell);
        SimpleAssert.that(!cell.candidateComplete, "tiered construction outputs are not exhaustive acceptance");
        SimpleAssert.eq(null, HologramSourcePolicy.targetFailure(session, cell, 0), "a declared tier can be placed");
        place(session, cell, stone);

        Unknown unknown = new Unknown();
        IStructureElement<Object> fixed = StructureUtility.onElementPass(
            context -> { throw new AssertionError("native element-pass callback must not run"); },
            StructureUtility.ofBlock(Blocks.stone, 0));
        cell = use(session, StructureUtility.ofChain(unknown, fixed), stone);
        HologramCellPolicy.declaredCandidates(session, cell);
        SimpleAssert.that(!cell.candidateComplete, "an unknown OR branch keeps the complete flag false");
        SimpleAssert.eq(null, HologramSourcePolicy.targetFailure(session, cell, 0), "the known OR branch proves stone");
        place(session, cell, stone);
        SimpleAssert.eq(0, unknown.calls, "construction never enters the unknown OR branch");
        SimpleAssert.eq(1, unknown.outputReads, "an unavailable native output is read once and remains unknown");

        IStructureElement<Object> differentHint = StructureUtility.ofBlock(Blocks.stone, 0, Blocks.dirt, 0);
        cell = use(session, differentHint, new ItemStack(Blocks.dirt));
        SimpleAssert.that(
            HologramSourcePolicy.targetFailure(session, cell, 0) != null,
            "a visual hint alone cannot authorize the different advertised block");
    }

    private static void unknownAndDisplayOnly() throws ReflectiveOperationException {
        HologramSession session = session();
        ItemStack stone = new ItemStack(Blocks.stone);
        Unknown unknown = new Unknown();
        IStructureElement<Object> fixed = StructureUtility.ofBlock(Blocks.stone, 0);
        IStructureElement<Object> display = GTStructureUtility.triggerItemTransform(
            trigger -> { throw new AssertionError("unknown trigger transform must not run"); },
            fixed);
        for (IStructureElement<?> element : Arrays.asList(
            unknown,
            display,
            StructureUtility.onlyIf(context -> false, fixed),
            StructureUtility.defer(context -> { throw new IllegalStateException("native output unavailable"); }))) {
            HologramCapture.Cell cell = use(session, element, stone);
            cell.unknown = true;
            if (element == display) {
                SimpleAssert.eq(
                    1,
                    HologramCellPolicy.declaredCandidates(session, cell)
                        .size(),
                    "display candidates remain visible");
            }
            SimpleAssert.eq(
                null,
                HologramSourcePolicy.constructionFailure(session),
                "unknown defaults do not block safe cells");
            SimpleAssert
                .eq("protected", HologramPlanPolicy.classify(session, cell, 0), "unproved defaults stay protected");
            Scene world = (Scene) session.player.worldObj;
            int writes = world.writes;
            session.player.inventory.mainInventory[1] = new ItemStack(Blocks.stone, 2);
            SimpleAssert.eq(
                "protected",
                HologramPlanPolicy.classify(session, cell, 0),
                "unknown declarations do not enter the common writer queue");
            SimpleAssert.eq(writes, world.writes, "unknown cell never writes the world");
            SimpleAssert
                .eq(2, session.player.inventory.mainInventory[1].stackSize, "unknown cell never consumes materials");
            session.pins.put(0, stone);
            String failure = HologramSourcePolicy.constructionFailure(session);
            SimpleAssert
                .eq("SOURCE_DECLARATION_UNVERIFIED", failure, "explicit unproved material still rejects the plan");
            String message = HologramSourcePolicy.failureMessage(session, failure);
            SimpleAssert.that(
                message.contains("0, 64, 0") && message.contains("施工声明"),
                "rejection explains the affected position and cause");
        }
        for (IStructureElement<?> chain : Arrays
            .asList(StructureUtility.ofChain(display, fixed), StructureUtility.ofChain(fixed, display))) {
            HologramCapture.Cell cell = use(session, chain, stone);
            SimpleAssert.eq(
                null,
                HologramSourcePolicy.targetFailure(session, cell, 0),
                "display-only traversal cannot hide a known OR proof");
        }
        SimpleAssert.eq(0, unknown.calls, "unknown callbacks are not invoked by admission, planning or transactions");
        SimpleAssert.eq(1, unknown.outputReads, "admission reuses the cached unavailable native output");
    }

    private static void nativeOutputContract() throws ReflectiveOperationException {
        HologramSession session = session();
        ItemStack stone = new ItemStack(Blocks.stone);
        NativeOutput output = new NativeOutput();
        HologramCapture.Cell cell = use(session, output, stone);
        SimpleAssert.eq(
            1,
            HologramCellPolicy.declaredCandidates(session, cell)
                .size(),
            "public native output is visible");
        SimpleAssert.that(!cell.candidateComplete, "public native output retains its advisory enumeration boundary");
        SimpleAssert
            .eq(null, HologramSourcePolicy.targetFailure(session, cell, 0), "its exact native target is admitted");
        place(session, cell, stone);
        SimpleAssert.eq(1, output.outputReads, "material reads and construction reuse one contextual output");
        SimpleAssert.eq(0, output.calls, "public material reads never call structure checks, hints or placement");
    }

    private static void failedPlacementRollsBack() throws ReflectiveOperationException {
        HologramSession session = session();
        ItemStack stone = new ItemStack(Blocks.stone);
        HologramCapture.Cell cell = use(session, StructureUtility.ofBlock(Blocks.stone, 0), stone);
        session.player.inventory.mainInventory[1] = new ItemStack(Blocks.stone, 2);
        Scene world = (Scene) session.player.worldObj;
        world.rewriteNextPlacement = true;
        SimpleAssert.that(!write(session, cell), "an unexpected installed material fails the existing identity check");
        SimpleAssert.that(world.isAirBlock(0, 64, 0), "failed native item placement restores the original air");
        SimpleAssert.eq(2, world.writes, "the transaction performs a real placement and a rollback");
        SimpleAssert.eq(2, session.player.inventory.mainInventory[1].stackSize, "rollback returns the paid material");
    }

    private enum LampRollback {
        INTACT,
        REPLACED,
        NEIGHBOR_CHANGED
    }

    private static void cancelledLamp(LampRollback result) throws ReflectiveOperationException, IOException {
        boolean neighbor = result == LampRollback.NEIGHBOR_CHANGED;
        boolean replaced = result == LampRollback.REPLACED;
        var unsafe = unsafe();
        try (var fixture = new HologramNativeSavedWorldRegression.Fixture(unsafe, 0)) {
            var player = fixture.player;
            var world = fixture.world;
            var session = new HologramSession(player, 0, 64, 0, false, 2);
            session.materialSettings.containers = session.materialSettings.me = false;
            session.materialContext = new HologramMaterials.Context(player, session.materialSettings, 0);
            var lamp = new ItemStack(Blocks.redstone_lamp);
            player.inventory.mainInventory[1] = lamp.copy();
            var cell = new HologramNativeTargetPlan.Cell(
                0,
                0,
                0,
                Blocks.redstone_lamp,
                0,
                lamp,
                -1,
                null,
                null,
                null,
                null,
                false);
            var target = HologramNativeConstruction.projection(cell);
            world.seed(1, 64, 0, Blocks.wool, 3);
            world.arm();
            world.afterNextBlockWrite = () -> {
                // Power changes the just-placed lamp in the same Forge capture.
                world.setBlock(0, 64, 0, Blocks.lit_redstone_lamp, 0, 2);
                if (neighbor) world.setBlock(1, 64, 0, Blocks.dirt, 0, 2);
            };
            var bus = MinecraftForge.class.getDeclaredField("EVENT_BUS");
            var base = unsafe.staticFieldBase(bus);
            long offset = unsafe.staticFieldOffset(bus);
            var prior = MinecraftForge.EVENT_BUS;
            var veto = new EventBus() {

                boolean cancelled;

                @Override
                public boolean post(Event event) {
                    if (!(event instanceof BlockEvent.MultiPlaceEvent place) || place.player != player)
                        return prior.post(event);
                    var snapshots = place.getReplacedBlockSnapshots();
                    SimpleAssert.eq(neighbor ? 3 : 2, snapshots.size(), "all native writes reach protection");
                    SimpleAssert.eq(
                        Blocks.air,
                        snapshots.get(0)
                            .getReplacedBlock(),
                        "original air");
                    SimpleAssert.eq(
                        Blocks.redstone_lamp,
                        snapshots.get(1)
                            .getReplacedBlock(),
                        "intermediate lamp");
                    SimpleAssert.eq(Blocks.lit_redstone_lamp, place.placedBlock, "powered lamp before veto");
                    world.afterNextBlockWrite = () -> {
                        if (neighbor) {
                            SimpleAssert.eq(3, world.getBlockMetadata(1, 64, 0), "neighbor restored first");
                            // A later restore callback invalidates a previously restored cell.
                            world.afterNextBlockWrite = () -> world.setBlockMetadataWithNotify(1, 64, 0, 4, 2);
                        } else {
                            SimpleAssert.eq(Blocks.redstone_lamp, world.getBlock(0, 64, 0), "restore unlit lamp first");
                            if (replaced)
                                world.afterNextBlockWrite = () -> world.setBlock(0, 64, 0, Blocks.stone, 0, 2);
                        }
                    };
                    try {
                        // The headless bootstrap has no FML cancelability transformer.
                        TestSupport.set(event, "isCanceled", true);
                    } catch (ReflectiveOperationException failure) {
                        throw new AssertionError(failure);
                    }
                    cancelled = event.isCanceled();
                    return cancelled;
                }
            };
            unsafe.putObjectVolatile(base, offset, veto);
            try {
                var outcome = HologramNativeConstruction.place(session, target, 0, 64, 0, () -> true);
                SimpleAssert.eq(HologramNativeConstruction.Outcome.FAILED, outcome, "veto rejects placement");
                SimpleAssert.that(veto.cancelled, "multi-place veto ran: " + session.status);
                SimpleAssert.eq(
                    neighbor ? 6 : replaced ? 5 : 4,
                    world.writes()
                        .size(),
                    "every snapshot is restored");
                SimpleAssert.eq(replaced ? Blocks.stone : Blocks.air, world.getBlock(0, 64, 0), "final lamp cell");
                SimpleAssert.eq(Blocks.wool, world.getBlock(1, 64, 0), "neighbor block remains intact");
                SimpleAssert.eq(neighbor ? 4 : 3, world.getBlockMetadata(1, 64, 0), "neighbor final metadata");
                boolean mismatch = result != LampRollback.INTACT;
                SimpleAssert.eq(mismatch, session.stopTick, "suspend only on a real mismatch: " + session.status);
                SimpleAssert.eq(mismatch, HologramConstructionJournal.pending(player), "retain only failed rollback");
                SimpleAssert.eq(1, fixture.stock(), "no lamp consumed after veto");
            } finally {
                unsafe.putObjectVolatile(base, offset, prior);
                HologramConstructionJournal.clear(player);
            }
        }
    }

    private static HologramCapture.Cell use(HologramSession session, IStructureElement<?> element, ItemStack target) {
        session.capture = new HologramCapture(session.machine, new ItemStack(Items.feather));
        HologramCapture.Cell cell = new HologramCapture.Cell(element, 0, 64, 0);
        cell.block = Block.getBlockFromItem(target.getItem());
        cell.meta = target.getItemDamage();
        session.capture.cells.add(cell);
        session.pins.clear();
        session.planTargets.clear();
        session.planTargets.add(target.copy());
        Scene world = (Scene) session.player.worldObj;
        world.placed = null;
        return cell;
    }

    private static void place(HologramSession session, HologramCapture.Cell cell, ItemStack target) {
        Scene world = (Scene) session.player.worldObj;
        world.placed = null;
        session.player.inventory.mainInventory[1] = target.copy();
        session.player.inventory.mainInventory[1].stackSize = 2;
        SimpleAssert.eq(
            "pending",
            HologramPlanPolicy.classify(session, cell, 0),
            "the native target reaches actual planned work");
        SimpleAssert.that(write(session, cell), "the native material transaction commits: " + session.status);
        SimpleAssert.eq("placed", cell.status, "the actual native target is placed rather than silently skipped");
        SimpleAssert
            .eq(Block.getBlockFromItem(target.getItem()), world.placed, "world retains the proved block identity");
        SimpleAssert.eq(
            1,
            session.player.inventory.mainInventory[1].stackSize,
            "successful native construction consumes exactly one item");
        SimpleAssert.that(
            HologramCellPolicy.targetMatches(session, cell, 0, world.placed, world.metadata),
            "placed identity passes the existing replay check");
    }

    private static boolean write(HologramSession session, HologramCapture.Cell cell) {
        try {
            ItemStack sample = HologramCellPolicy.targetFor(session, cell, 0);
            var target = HologramNativeConstruction.projection(
                new HologramNativeTargetPlan.Cell(
                    0,
                    0,
                    0,
                    HologramCellPolicy.targetPreviewBlock(session, cell, sample),
                    HologramCellPolicy.targetPreviewMeta(session, cell, sample),
                    sample,
                    -1,
                    null,
                    null,
                    cell.element,
                    null,
                    false));
            var outcome = HologramNativeConstruction.place(session, target, cell.x, cell.y, cell.z, () -> true);
            if (outcome == HologramNativeConstruction.Outcome.PLACED) cell.status = "placed";
            return outcome == HologramNativeConstruction.Outcome.PLACED
                || outcome == HologramNativeConstruction.Outcome.SATISFIED;
        } catch (java.io.IOException failure) {
            throw new AssertionError("native writer target preparation", failure);
        }
    }

    private static HologramSession session() throws ReflectiveOperationException {
        EntityPlayerMP player = (EntityPlayerMP) unsafe().allocateInstance(PlacementPlayer.class);
        UUID identity = UUID.fromString("c73dd758-17c3-432d-8d4c-eb1c66baa1a6");
        for (Field field : EntityPlayer.class.getDeclaredFields()) if (field.getType() == GameProfile.class) {
            field.setAccessible(true);
            field.set(player, new GameProfile(identity, "NativeAdmission"));
        }
        for (Field field : Entity.class.getDeclaredFields()) if (field.getType() == UUID.class) {
            field.setAccessible(true);
            field.set(player, identity);
        }
        Scene world = (Scene) unsafe().allocateInstance(Scene.class);
        Field provider = TestSupport.field(World.class, "provider");
        provider.set(world, new WorldProviderSurface());
        world.capturedBlockSnapshots = new ArrayList<>();
        Field observers = TestSupport.field(World.class, "worldAccesses");
        observers.set(world, new ArrayList<>());
        player.worldObj = world;
        player.inventory = new InventoryPlayer(player);
        player.capabilities = new PlayerCapabilities();
        player.capabilities.allowEdit = true;
        player.inventory.mainInventory[0] = new ItemStack(Items.feather);
        HologramSession session = new HologramSession(player, 0, 64, 0, false, 2);
        session.materialSettings.containers = session.materialSettings.me = false;
        session.materialContext = new HologramMaterials.Context(player, session.materialSettings, 0);
        return session;
    }

    private static sun.misc.Unsafe unsafe() throws ReflectiveOperationException {
        Field field = TestSupport.field(sun.misc.Unsafe.class, "theUnsafe");
        return (sun.misc.Unsafe) field.get(null);
    }

    private static class Unknown implements IStructureElement<Object> {

        int calls, outputReads;

        public boolean check(Object context, World world, int x, int y, int z) {
            calls++;
            throw new AssertionError("unknown check callback");
        }

        public boolean spawnHint(Object context, World world, int x, int y, int z, ItemStack trigger) {
            calls++;
            throw new AssertionError("unknown hint callback");
        }

        public boolean placeBlock(Object context, World world, int x, int y, int z, ItemStack trigger) {
            calls++;
            throw new AssertionError("unknown placement callback");
        }

        public BlocksToPlace getBlocksToPlace(Object context, World world, int x, int y, int z, ItemStack trigger,
            AutoPlaceEnvironment environment) {
            outputReads++;
            throw new IllegalStateException("native material output unavailable");
        }
    }

    private static final class NativeOutput extends Unknown {

        @Override
        public BlocksToPlace getBlocksToPlace(Object context, World world, int x, int y, int z, ItemStack trigger,
            AutoPlaceEnvironment environment) {
            outputReads++;
            for (boolean simulate : new boolean[] { true, false }) SimpleAssert.that(
                environment.getSource()
                    .take(
                        stack -> { throw new AssertionError("declaration read executed an inventory predicate"); },
                        simulate,
                        1)
                    .isEmpty(),
                "declaration environments expose an empty read-only item source");
            return BlocksToPlace.create(Blocks.stone, 0);
        }
    }

    static final class PlacementPlayer extends EntityPlayerMP {

        private PlacementPlayer() {
            super(null, null, null, null);
        }

        @Override
        public void addStat(StatBase statistic, int amount) {
            // Native ItemBlock statistics have no server statistics store in this detached fixture.
        }
    }

    private static final class Scene extends WorldServer {

        Block placed;
        int metadata, writes;
        boolean rewriteNextPlacement, unloaded;

        private Scene() {
            super(null, null, "native-admission", 0, null, null);
        }

        public boolean blockExists(int x, int y, int z) {
            return !unloaded;
        }

        public int getHeight() {
            return 256;
        }

        public long getTotalWorldTime() {
            return 0;
        }

        public Block getBlock(int x, int y, int z) {
            return placed == null ? Blocks.air : placed;
        }

        public int getBlockMetadata(int x, int y, int z) {
            return metadata;
        }

        public TileEntity getTileEntity(int x, int y, int z) {
            return null;
        }

        public boolean canMineBlock(EntityPlayer player, int x, int y, int z) {
            return true;
        }

        public boolean isAirBlock(int x, int y, int z) {
            return placed == null || placed == Blocks.air;
        }

        public boolean canPlaceEntityOnSide(Block block, int x, int y, int z, boolean replace, int side, Entity entity,
            ItemStack stack) {
            return true;
        }

        public void playSoundEffect(double x, double y, double z, String sound, float volume, float pitch) {}

        public void removeTileEntity(int x, int y, int z) {
            // This fixture contains ordinary blocks only; rollback still calls the real recovery boundary.
        }

        public boolean setBlock(int x, int y, int z, Block block, int meta, int flags) {
            if (captureBlockSnapshots) capturedBlockSnapshots
                .add(new BlockSnapshot(this, x, y, z, getBlock(x, y, z), getBlockMetadata(x, y, z), flags));
            placed = rewriteNextPlacement ? Blocks.dirt : block;
            rewriteNextPlacement = false;
            metadata = meta;
            writes++;
            return true;
        }

        @Override
        public void markAndNotifyBlock(int x, int y, int z, Chunk chunk, Block old, Block placed, int flags) {
            // No real chunks/listeners exist; the writer still owns snapshot and Forge-event settlement.
        }

        public boolean setBlockMetadataWithNotify(int x, int y, int z, int meta, int flags) {
            metadata = meta;
            return true;
        }
    }
}
