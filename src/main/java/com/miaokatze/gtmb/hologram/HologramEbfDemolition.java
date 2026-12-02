// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.LongHashMap;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;

import com.github.bsideup.jabel.Desugar;
import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.gtnewhorizon.structurelib.structure.StructureDefinition;

import gregtech.api.GregTechAPI;
import gregtech.api.casing.Casings;
import gregtech.api.enums.MetaTileEntityIDs;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.common.blocks.BlockCasings5;
import gregtech.common.tileentities.machines.multi.MTEElectricBlastFurnace;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** The 34 original cells of one formed, standard GT5U electric blast furnace. */
final class HologramEbfDemolition {

    private static final int COILS = 16, TOP_RIM = 8, BOTTOM_RIM = 8, AIR = 2;
    private static final int BODY = COILS + TOP_RIM + BOTTOM_RIM + 1;
    private static final int PREVIEW_LIFETIME_TICKS = 1200;
    static final String EXPIRED = "拆除清单已失效，请重新预览。";

    private final List<Member> members;
    private final long preparedTick = HologramWorkBudget.serverTickSerial();

    private HologramEbfDemolition(List<Member> members) {
        this.members = Collections.unmodifiableList(members);
    }

    static boolean supported(MTEEnhancedMultiBlockBase<?> machine, BaseMetaTileEntity controller) {
        return machine.getClass() == MTEElectricBlastFurnace.class
            && controller.getMetaTileID() == MetaTileEntityIDs.EBF_CONTROLLER.ID;
    }

    static HologramEbfDemolition capture(MTEEnhancedMultiBlockBase<?> machine, BaseMetaTileEntity controller,
        World world) throws IOException {
        requireFormed(machine, controller);
        var furnace = (MTEElectricBlastFurnace) machine;
        if (!(furnace.getStructureDefinition() instanceof StructureDefinition<?>definition)
            || !(GregTechAPI.sBlockCasings5 instanceof BlockCasings5 coils)) throw changed();
        var elements = definition.getStructureFor("main");
        var roles = definition.getElements();
        var coil = roles.get('C');
        var top = roles.get('f');
        var muffler = roles.get('m');
        var bottom = roles.get('b');
        var air = roles.get('-');
        if (elements == null || coil == null
            || top == null
            || muffler == null
            || bottom == null
            || air == null
            || furnace.mCoils == null
            || furnace.mCoils.size() != COILS) throw changed();
        var registeredCoils = new LongOpenHashSet(furnace.mCoils);
        if (registeredCoils.size() != COILS) throw changed();
        var level = furnace.getCoilLevel();
        if (level == null || level.getTier() < 0) throw changed();
        int coilMeta = HologramCoilTiers.metadata(level);
        if (coils.getCoilHeat(coilMeta) != level) throw changed();

        var registeredHatches = new HatchMembership(furnace);
        if (!(world instanceof WorldServer server)) throw unloaded();
        var index = loadedIndex(server);
        var facing = machine.getExtendedFacing();
        var cursor = new HologramStructureCursor(elements, 1, 3, 0);
        var visited = new HashSet<HologramStructureCursor.Offset>();
        var members = new ArrayList<Member>(BODY + 1);
        var anchor = new HologramStructureCursor.Offset(0, 0, 0);
        int topCount = 0, bottomCount = 0, mufflerCount = 0, airCount = 0;
        for (var element : elements) {
            var offset = cursor.declarationOffset(facing);
            if (offset == null) continue;
            if (offset.equals(anchor) || !visited.add(offset)) throw changed();
            if (element == air) {
                airCount++;
                continue;
            }
            var member = read(
                server,
                index,
                controller.xCoord + offset.x(),
                controller.yCoord + offset.y(),
                controller.zCoord + offset.z(),
                false);
            if (element == coil) {
                if (member.block() != coils || member.metadata() != coilMeta
                    || member.tile() != null
                    || !registeredCoils.remove(CoordinatePacker.pack(member.x(), member.y(), member.z())))
                    throw changed();
            } else if (element == top) {
                topCount++;
                if (!member.casing() && !registeredHatches.top.remove(member.metaTile())) throw changed();
            } else if (element == bottom) {
                bottomCount++;
                if (!member.casing() && !registeredHatches.bottom.remove(member.metaTile())
                    && !registeredHatches.top.remove(member.metaTile())) throw changed();
            } else if (element == muffler) {
                mufflerCount++;
                if (!registeredHatches.muffler.remove(member.metaTile())) throw changed();
            } else throw changed();
            members.add(member);
        }
        if (members.size() != BODY || topCount != TOP_RIM
            || bottomCount != BOTTOM_RIM
            || mufflerCount != 1
            || airCount != AIR
            || !registeredCoils.isEmpty()
            || !registeredHatches.empty()) throw changed();
        // StructureLib omits the '~' slot. Add the authenticated controller after every body member.
        var origin = read(server, index, controller.xCoord, controller.yCoord, controller.zCoord, true);
        if (origin.tile() != controller || origin.metaTile() != furnace || origin.block() != GregTechAPI.sBlockMachines)
            throw changed();
        members.add(origin);
        return new HologramEbfDemolition(members);
    }

    static void requireFormed(MTEEnhancedMultiBlockBase<?> machine, BaseMetaTileEntity controller) throws IOException {
        if (!supported(machine, controller)) throw new IOException("这台机器暂不支持整机拆除。");
        if (!machine.mMachine) throw new IOException("高炉还没成型。请先补齐结构，再预览拆除。");
    }

    static BaseMetaTileEntity loadedController(World world, int x, int y, int z) throws IOException {
        if (!(world instanceof WorldServer server)) throw unloaded();
        var origin = read(server, loadedIndex(server), x, y, z, true);
        return origin.tile() instanceof BaseMetaTileEntity base ? base : null;
    }

    void requireOriginalMembers(World world) throws IOException {
        if (!(world instanceof WorldServer server)) throw unloaded();
        var index = loadedIndex(server);
        for (var member : members) {
            if (!member.chunkCurrent(server, index)) throw unloaded();
            if (!member.originalInChunk()) throw changed();
        }
    }

    static LongHashMap loadedIndex(WorldServer server) throws IOException {
        if (server.theChunkProviderServer == null || server.theChunkProviderServer.worldObj != server) throw unloaded();
        var index = server.theChunkProviderServer.loadedChunkHashMap;
        try {
            HologramCutWorld.Edit.requireLiveIndex(index);
        } catch (IOException unavailable) {
            throw unloaded();
        }
        return index;
    }

    private static Member read(WorldServer world, LongHashMap index, int x, int y, int z, boolean controller)
        throws IOException {
        if (!HologramWorldFlow.worldPosition(x, y, z, world.getHeight())) throw changed();
        var chunk = HologramCutWorld.loadedNativeChunk(world, index, x >> 4, z >> 4);
        if (chunk == null) throw unloaded();
        int localX = x & 15, localZ = z & 15;
        var block = chunk.getBlock(localX, y, localZ);
        int metadata = chunk.getBlockMetadata(localX, y, localZ);
        var tile = (TileEntity) chunk.chunkTileEntityMap.get(new ChunkPosition(localX, y, localZ));
        IMetaTileEntity metaTile = null;
        int metaId = -1;
        if (tile != null) {
            if (block != GregTechAPI.sBlockMachines || !(tile instanceof BaseMetaTileEntity base)
                || tile.isInvalid()
                || tile.getWorldObj() != world
                || tile.xCoord != x
                || tile.yCoord != y
                || tile.zCoord != z) throw changed();
            metaTile = base.getMetaTileEntity();
            if (metaTile == null || metaTile.getBaseMetaTileEntity() != base) throw changed();
            metaId = base.getMetaTileID();
        }
        return new Member(x, y, z, chunk, block, metadata, tile, metaTile, metaId, controller);
    }

    private static final class HatchMembership {

        final Set<Object> top = identitySet(), bottom = identitySet(), muffler = identitySet();

        HatchMembership(MTEElectricBlastFurnace machine) {
            top.addAll(machine.mOutputHatches);
            bottom.addAll(machine.mInputHatches);
            bottom.addAll(machine.mInputBusses);
            bottom.addAll(machine.mOutputBusses);
            bottom.addAll(machine.mMaintenanceHatches);
            bottom.addAll(machine.mEnergyHatches);
            bottom.addAll(machine.mDualInputHatches);
            muffler.addAll(machine.mMufflerHatches);
        }

        boolean empty() {
            return top.isEmpty() && bottom.isEmpty() && muffler.isEmpty();
        }

        private static Set<Object> identitySet() {
            return Collections.newSetFromMap(new IdentityHashMap<>());
        }
    }

    @Desugar
    record Member(int x, int y, int z, Chunk chunk, Block block, int metadata, TileEntity tile,
        IMetaTileEntity metaTile, int metaId, boolean controller) {

        private boolean casing() {
            var casing = Casings.HeatProofMachineCasing;
            return tile == null && block == casing.getBlock() && metadata == casing.getBlockMeta();
        }

        boolean chunkCurrent(WorldServer world, LongHashMap index) {
            var provider = world.theChunkProviderServer;
            return provider != null && provider.worldObj == world
                && provider.loadedChunkHashMap == index
                && HologramCutWorld.loadedNativeChunk(world, index, x >> 4, z >> 4) == chunk;
        }

        boolean originalInChunk() {
            return matches(
                chunk.getBlock(x & 15, y, z & 15),
                chunk.getBlockMetadata(x & 15, y, z & 15),
                (TileEntity) chunk.chunkTileEntityMap.get(new ChunkPosition(x & 15, y, z & 15)));
        }

        boolean emptyInChunk() {
            return chunk.getBlock(x & 15, y, z & 15) == Blocks.air
                && chunk.chunkTileEntityMap.get(new ChunkPosition(x & 15, y, z & 15)) == null;
        }

        private boolean matches(Block observed, int observedMeta, TileEntity observedTile) {
            return block == observed && metadata == observedMeta
                && tile == observedTile
                && (tile == null || !tile.isInvalid() && tile.getWorldObj() == chunk.worldObj
                    && tile.xCoord == x
                    && tile.yCoord == y
                    && tile.zCoord == z
                    && tile instanceof BaseMetaTileEntity base
                    && base.getMetaTileEntity() == metaTile
                    && base.getMetaTileID() == metaId
                    && metaTile.getBaseMetaTileEntity() == base);
        }
    }

    List<Member> members() {
        return members;
    }

    boolean expired() {
        return HologramWorkBudget.serverTickSerial() - preparedTick >= PREVIEW_LIFETIME_TICKS;
    }

    NBTTagCompound preview(int destination) {
        var origin = members.get(BODY);
        int[] offsets = new int[members.size() * 3];
        int next = 0;
        for (var member : members) {
            offsets[next++] = member.x() - origin.x();
            offsets[next++] = member.y() - origin.y();
            offsets[next++] = member.z() - origin.z();
        }
        var metadata = new NBTTagCompound();
        metadata.setInteger(HologramStockNativeWire.DEMOLITION_BODY_COUNT, BODY);
        metadata.setInteger(HologramStockNativeWire.DEMOLITION_CONTROLLER_COUNT, 1);
        metadata.setInteger(HologramStockNativeWire.DEMOLITION_DESTINATION, destination);
        metadata.setIntArray(HologramStockNativeWire.DEMOLITION_OFFSETS, offsets);
        return metadata;
    }

    static IOException changed() {
        return new IOException("高炉部件已变化，请等高炉成型后重新预览。");
    }

    private static IOException unloaded() {
        return new IOException("高炉所在区块尚未加载，请走近高炉后重试。");
    }
}
