// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;

import com.github.bsideup.jabel.Desugar;
import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;

import gregtech.api.GregTechAPI;
import gregtech.api.enums.HeatingCoilLevel;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.common.blocks.BlockCasings5;
import gregtech.common.data.GTCoilTracker;
import gregtech.common.misc.GTStructureChannels;
import gregtech.common.tileentities.machines.multi.MTEElectricBlastFurnace;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** Authority captured from the formed native EBF for one coil setting change. */
final class HologramEbfCoilReplacement {

    private static final int COILS = 16;
    private static final String CHANNEL = GTStructureChannels.HEATING_COIL.get();
    private static final List<String> COIL_DECLARATION = Collections.singletonList("GT5U.structure.heating_coil");

    private final MTEElectricBlastFurnace machine;
    private final World world;
    private final int x, y, z, oldMetadata, newMetadata;
    private final BlockCasings5 block;
    private final HeatingCoilLevel oldLevel;
    private final Set<HologramStructureCursor.Offset> positions;
    private final LongOpenHashSet packedCoils;
    private final LongOpenHashSet neighboringAnchors;

    private HologramEbfCoilReplacement(MTEElectricBlastFurnace machine, World world, int x, int y, int z,
        BlockCasings5 block, HeatingCoilLevel oldLevel, HeatingCoilLevel newLevel,
        Set<HologramStructureCursor.Offset> positions) {
        this.machine = machine;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.block = block;
        this.oldLevel = oldLevel;
        oldMetadata = HologramCoilTiers.metadata(oldLevel);
        newMetadata = HologramCoilTiers.metadata(newLevel);
        this.positions = positions;
        packedCoils = new LongOpenHashSet(COILS);
        for (var offset : positions)
            packedCoils.add(CoordinatePacker.pack(x + offset.x(), y + offset.y(), z + offset.z()));
        neighboringAnchors = count() == 0 ? null : possibleNeighboringAnchors(machine.getExtendedFacing());
    }

    /** Ordinary observation reads only the controller's formed bit and cached scalar, even on a remote server. */
    static int formedSetting(MTEEnhancedMultiBlockBase<?> machine) {
        if (machine.getClass() != MTEElectricBlastFurnace.class || !machine.mMachine) return 0;
        var level = ((MTEElectricBlastFurnace) machine).getCoilLevel();
        return level == null || level.getTier() < 0 ? 0 : level.getTier() + 1;
    }

    static HeatingCoilLevel requestedLevel(HologramStockNativeEntry.Intent request) throws IOException {
        var projection = request.projection();
        Integer setting = projection.channels()
            .get(CHANNEL);
        if (setting == null || !HologramCoilTiers.valid(setting)
            || projection.channels()
                .size() != 1
            || !projection.hatches()
                .isEmpty()
            || !projection.configuration()
                .hasNoTags()
            || request.main() != 1
            || request.mainExplicit()
            || request.noHatches()) throw new IOException("请重新打开投影仪，只选要换的线圈档位。");
        return HologramCoilTiers.level(setting);
    }

    static HologramEbfCoilReplacement capture(MTEEnhancedMultiBlockBase<?> machine, World world, int x, int y, int z,
        HeatingCoilLevel target) throws IOException {
        if (formedSetting(machine) == 0 || !(GregTechAPI.sBlockCasings5 instanceof BlockCasings5 coils))
            throw changed();
        var furnace = (MTEElectricBlastFurnace) machine;
        var proof = new HologramEbfCoilReplacement(
            furnace,
            world,
            x,
            y,
            z,
            coils,
            furnace.getCoilLevel(),
            target,
            declaredPositions(furnace));
        if (coils.getCoilHeat(proof.oldMetadata) != proof.oldLevel || coils.getCoilHeat(proof.newMetadata) != target
            || coils.hasTileEntity(proof.newMetadata)) throw changed();
        proof.requireIntact();
        proof.requireUnshared();
        return proof;
    }

    private LongOpenHashSet possibleNeighboringAnchors(ExtendedFacing mounted) {
        var otherOffsets = new HashSet<HologramStructureCursor.Offset>();
        int[] abc = new int[3], xyz = new int[3];
        // Every neighboring EBF is the same piece. Include all rotations and flips, even restricted ones.
        for (var offset : positions) {
            mounted.getOffsetABC(new int[] { offset.x(), offset.y(), offset.z() }, abc);
            for (var candidate : ExtendedFacing.VALUES) {
                candidate.getWorldOffset(abc, xyz);
                otherOffsets.add(new HologramStructureCursor.Offset(xyz[0], xyz[1], xyz[2]));
            }
        }
        int height = world.getHeight();
        var anchors = new LongOpenHashSet();
        for (var offset : positions) for (var other : otherOffsets) {
            int nx = x + offset.x() - other.x(), ny = y + offset.y() - other.y(), nz = z + offset.z() - other.z();
            if (HologramWorldFlow.worldPosition(nx, ny, nz, height)) anchors.add(CoordinatePacker.pack(nx, ny, nz));
        }
        anchors.remove(CoordinatePacker.pack(x, y, z));
        return anchors;
    }

    void requireUnshared() throws IOException {
        if (neighboringAnchors == null) return;
        if (running()) throw new IOException("请等高炉完成当前配方，再换线圈档位。");
        var tracker = GTCoilTracker.getTracker(world);
        if (tracker != null) {
            var coils = packedCoils.iterator();
            while (coils.hasNext())
                if (tracker.activeBlocks.get(coils.nextLong()) > 0) throw new IOException("这些线圈正在运行，请等使用它们的设备停机。");
        }
        if (!(world instanceof WorldServer server) || server.theChunkProviderServer == null
            || server.theChunkProviderServer.worldObj != server) throw neighboringChunksUnavailable();
        var index = server.theChunkProviderServer.loadedChunkHashMap;
        try {
            HologramCutWorld.Edit.requireLiveIndex(index);
        } catch (IOException unavailable) {
            throw neighboringChunksUnavailable();
        }
        var chunks = new Long2ObjectOpenHashMap<Chunk>();
        var candidates = neighboringAnchors.iterator();
        while (candidates.hasNext()) {
            long candidate = candidates.nextLong();
            int nx = CoordinatePacker.unpackX(candidate), ny = CoordinatePacker.unpackY(candidate),
                nz = CoordinatePacker.unpackZ(candidate);
            int cx = nx >> 4, cz = nz >> 4;
            long key = ChunkCoordIntPair.chunkXZ2Int(cx, cz);
            var chunk = chunks.get(key);
            if (chunk == null) {
                chunk = HologramCutWorld.loadedNativeChunk(server, index, cx, cz);
                if (chunk == null) throw neighboringChunksUnavailable();
                chunks.put(key, chunk);
            }
            var tile = chunk.chunkTileEntityMap.get(new ChunkPosition(nx & 15, ny, nz & 15));
            if (!(tile instanceof BaseMetaTileEntity base) || base.isInvalid()
                || !(base.getMetaTileEntity() instanceof MTEElectricBlastFurnace other)
                || other.getClass() != MTEElectricBlastFurnace.class) continue;
            if (other == machine || !other.mMachine) continue;
            if (other.mCoils == null || other.mCoils.size() != COILS) throw changed();
            var members = other.mCoils.iterator();
            while (members.hasNext())
                if (packedCoils.contains(members.nextLong())) throw new IOException("两台高炉共用这些线圈。请先把两台高炉分开。");
        }
    }

    boolean running() {
        if (count() == 0) return false;
        var base = machine.getBaseMetaTileEntity();
        return machine.getMaxProgresstime() > 0 || base != null && base.isActive();
    }

    private static IOException neighboringChunksUnavailable() {
        return new IOException("无法检查高炉周边的区块。请走近高炉后重试。");
    }

    private static Set<HologramStructureCursor.Offset> declaredPositions(MTEElectricBlastFurnace machine)
        throws IOException {
        var elements = machine.getStructureDefinition()
            .getStructureFor("main");
        // Native EBF checkPiece/buildPiece anchor. The cursor interprets StructureLib navigation and facing.
        var cursor = new HologramStructureCursor(elements, 1, 3, 0);
        var positions = new LinkedHashSet<HologramStructureCursor.Offset>(COILS);
        IStructureElement<MTEElectricBlastFurnace> coil = null;
        for (var element : elements) {
            var offset = cursor.declarationOffset(machine.getExtendedFacing());
            if (offset == null || !COIL_DECLARATION.equals(element.getDescription(machine))) continue;
            if (coil == null) coil = element;
            if (element != coil || offset.equals(new HologramStructureCursor.Offset(0, 0, 0)) || !positions.add(offset))
                throw changed();
        }
        if (positions.size() != COILS) throw changed();
        return positions;
    }

    void requireIntact() throws IOException {
        if (!formationMatches() || machine.mCoils == null || machine.mCoils.size() != COILS) throw changed();
        var registered = new LongOpenHashSet(machine.mCoils);
        if (registered.size() != COILS) throw changed();
        for (var offset : positions) {
            int wx = Math.addExact(x, offset.x()), wy = Math.addExact(y, offset.y()), wz = Math.addExact(z, offset.z());
            if (!registered.remove(CoordinatePacker.pack(wx, wy, wz)) || !hasOriginal(wx, wy, wz)) throw changed();
        }
    }

    boolean belongsTo(MTEEnhancedMultiBlockBase<?> machine) {
        return this.machine == machine;
    }

    boolean formationMatches() {
        return machine.mMachine && machine.getCoilLevel() == oldLevel;
    }

    boolean hasOriginal(int wx, int wy, int wz) {
        return HologramWorldFlow.worldPosition(wx, wy, wz, world.getHeight()) && world.blockExists(wx, wy, wz)
            && world.getBlock(wx, wy, wz) == block
            && world.getBlockMetadata(wx, wy, wz) == oldMetadata
            && !block.hasTileEntity(oldMetadata)
            && world.getTileEntity(wx, wy, wz) == null;
    }

    boolean expectedOld(HologramConstructionJobs.Target cell, Block observedBlock, int observedMeta,
        TileEntity observedTile) {
        return count() != 0 && observedBlock == block
            && observedMeta == oldMetadata
            && observedTile == null
            && positions.contains(new HologramStructureCursor.Offset(cell.x - x, cell.y - y, cell.z - z));
    }

    int formedSetting() {
        return oldLevel.getTier() + 1;
    }

    int count() {
        return oldMetadata == newMetadata ? 0 : COILS;
    }

    Publication publish(long revision) throws IOException {
        var rows = new HologramNativeExecutionRows();
        var demand = new HologramNativeMaterialDelta.Builder();
        var snapshot = new HologramNativeTargetSnapshot(revision, x, y, z);
        int count = count();
        int[] offsets = new int[count * 3];
        var oldItem = HologramBlockIdentity.materialStack(block, oldMetadata);
        var newItem = HologramBlockIdentity.materialStack(block, newMetadata);
        Object name = Block.blockRegistry.getNameForObject(block);
        if (oldItem == null || newItem == null || name == null) throw changed();
        String id = name.toString();
        if (count == 0) demand.change(false, block, oldItem, -1, id, block, newItem, -1, COILS);
        else {
            int next = 0;
            for (var offset : positions) {
                offsets[next++] = offset.x();
                offsets[next++] = offset.y();
                offsets[next++] = offset.z();
                rows.add(
                    new HologramNativeTargetPlan.Cell(
                        offset.x(),
                        offset.y(),
                        offset.z(),
                        block,
                        newMetadata,
                        newItem,
                        -1,
                        null,
                        null,
                        null,
                        null,
                        false));
                var cell = display(offset, id, oldItem, newItem);
                demand.add(cell);
                demand.addExecutionMaterial(false, newItem);
                snapshot.append(cell);
            }
        }
        var budget = demand.seal();
        var metadata = new NBTTagCompound();
        metadata.setBoolean("nativeTargetReady", true);
        metadata.setBoolean("nativeExecutionSupported", true);
        return new Publication(
            rows.view(),
            budget,
            snapshot.finish(metadata, budget.forOperation(Operation.REPLACE)),
            offsets);
    }

    private HologramControllerTarget.Cell display(HologramStructureCursor.Offset offset, String id, ItemStack oldItem,
        ItemStack newItem) {
        return new HologramControllerTarget.Cell(
            x + offset.x(),
            y + offset.y(),
            z + offset.z(),
            offset.x(),
            offset.y(),
            offset.z(),
            id,
            id,
            oldMetadata,
            newMetadata,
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
            CHANNEL,
            "block",
            "",
            -1,
            -1,
            null,
            null,
            -1,
            false,
            HologramControllerTarget.TargetKind.MATERIAL);
    }

    static IOException changed() {
        return new IOException("电力高炉的线圈已变化，请重新读取现场。");
    }

    @Desugar
    record Publication(HologramNativeExecutionRows.View rows, HologramNativeMaterialDelta demand,
        NBTTagCompound snapshot, int[] offsets) {}
}
