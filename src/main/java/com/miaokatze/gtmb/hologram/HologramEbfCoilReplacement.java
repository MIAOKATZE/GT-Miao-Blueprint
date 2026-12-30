// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;

import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureElement;

import gregtech.api.GregTechAPI;
import gregtech.api.enums.HeatingCoilLevel;
import gregtech.api.interfaces.IHeatingCoil;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.common.blocks.BlockCasings5;
import gregtech.common.data.GTCoilTracker;
import gregtech.common.tileentities.machines.multi.MTEElectricBlastFurnace;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** Protects the active and shared coils of the native EBF during common replacement. */
final class HologramEbfCoilReplacement {

    private static final int COILS = 16;
    private static final List<String> COIL_DECLARATION = Collections.singletonList("GT5U.structure.heating_coil");

    private final MTEElectricBlastFurnace machine;
    private final World world;
    private final int x, y, z, oldMetadata;
    private final BlockCasings5 block;
    private final HeatingCoilLevel oldLevel;
    private final Set<HologramStructureCursor.Offset> positions;
    private final LongOpenHashSet packedCoils;
    private final LongOpenHashSet neighboringAnchors;

    private HologramEbfCoilReplacement(MTEElectricBlastFurnace machine, World world, int x, int y, int z,
        BlockCasings5 block, HeatingCoilLevel oldLevel, Set<HologramStructureCursor.Offset> positions) {
        this.machine = machine;
        this.world = world;
        this.x = x;
        this.y = y;
        this.z = z;
        this.block = block;
        this.oldLevel = oldLevel;
        oldMetadata = HologramCoilTiers.metadata(oldLevel);
        this.positions = positions;
        packedCoils = new LongOpenHashSet(COILS);
        for (var offset : positions)
            packedCoils.add(CoordinatePacker.pack(x + offset.x(), y + offset.y(), z + offset.z()));
        neighboringAnchors = possibleNeighboringAnchors(machine.getExtendedFacing());
    }

    static HologramEbfCoilReplacement guardChangedMember(MTEEnhancedMultiBlockBase<?> machine, World world,
        HologramFormedMember anchor, HologramFormedMember member, Block target, int targetMeta) throws IOException {
        if (machine.getClass() != MTEElectricBlastFurnace.class || !(member.block() instanceof IHeatingCoil))
            return null;
        if (!(target instanceof IHeatingCoil coil) || target.hasTileEntity(targetMeta)) throw changed();
        var targetLevel = coil.getCoilHeat(targetMeta);
        if (targetLevel == null || targetLevel.getTier() < 0) throw changed();
        return capture(machine, world, anchor.x(), anchor.y(), anchor.z());
    }

    static HologramEbfCoilReplacement capture(MTEEnhancedMultiBlockBase<?> machine, World world, int x, int y, int z)
        throws IOException {
        if (machine.getClass() != MTEElectricBlastFurnace.class || HologramFormedStructure.coilSetting(machine) == 0
            || !(GregTechAPI.sBlockCasings5 instanceof BlockCasings5 coils)) throw changed();
        var furnace = (MTEElectricBlastFurnace) machine;
        var proof = new HologramEbfCoilReplacement(
            furnace,
            world,
            x,
            y,
            z,
            coils,
            furnace.getCoilLevel(),
            declaredPositions(furnace));
        if (coils.getCoilHeat(proof.oldMetadata) != proof.oldLevel) throw changed();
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

    private boolean running() {
        var base = machine.getBaseMetaTileEntity();
        return machine.getMaxProgresstime() > 0 || base != null && base.isActive();
    }

    private static IOException neighboringChunksUnavailable() {
        return new IOException("无法检查高炉周边的区块。请走近高炉后重试。");
    }

    /** Optional local display evidence only. Never admits a replacement or consults live coil state. */
    static int[] previewOffsets(Object context) {
        if (context == null || context.getClass() != MTEElectricBlastFurnace.class) return null;
        try {
            int[] result = new int[COILS * 3];
            int i = 0;
            for (var offset : declaredPositions((MTEElectricBlastFurnace) context)) {
                result[i++] = offset.x();
                result[i++] = offset.y();
                result[i++] = offset.z();
            }
            return result;
        } catch (IOException | RuntimeException | LinkageError unavailable) {
            return null;
        }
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

    private static IOException changed() {
        return new IOException("电力高炉的线圈已变化，请重新读取现场。");
    }
}
