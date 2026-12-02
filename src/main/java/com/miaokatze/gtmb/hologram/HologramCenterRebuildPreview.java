// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.WorldServer;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;

import gregtech.api.GregTechAPI;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.api.metatileentity.implementations.MTEHatch;

/** Compares two native templates. Neither their cells nor the formation parameters authorize construction. */
public final class HologramCenterRebuildPreview implements AutoCloseable {

    private static final String CENTER = "com.miaokatze.gtsr.common.machine.orecenter.MTEMineralIntegrationCenter";
    static final String SECTORS = "ore_center_sectors";
    static final int SOURCE_SECTORS = 6, TARGET_SECTORS = 5;
    private static final int MAX_PORTS = 64;
    public static final String KNOWN_PORTS = "centerRebuildKnownPorts";
    public static final String DIFF_FILTER = "centerRebuildFilter";
    private static final List<String> PORT_ROLES = Arrays
        .asList("itemInput", "itemOutput", "fluidInput", "fluidOutput", "energyInput", "exoticEnergyInput");
    private static final String UNAVAILABLE = "矿物中心的现场已变化，请重新打开投影仪。";

    private final int controller, x, y, z, main, unverifiedPorts;
    private final ExtendedFacing facing;
    private final NBTTagCompound formation;
    private final HologramNativeTargetSnapshot compact;
    private final Map<HologramNativeTargetPlan.Offset, HologramNativeTargetPlan.Cell> remaining = new HashMap<>();
    private final HashSet<HologramNativeTargetPlan.Offset> knownPorts = new HashSet<>();
    private HologramNativeTargetPlan source, destination;
    private Iterator<HologramNativeTargetPlan.Cell> sourceOnly;
    private int removed, added, changed, unknownPortCandidates;
    private NBTTagCompound snapshot;

    static long sourceRevision(MTEEnhancedMultiBlockBase<?> machine, HologramFormedStructure.Proof proof) {
        return CENTER.equals(
            machine.getClass()
                .getName())
            && machine.mMachine
            && eligible(proof) ? proof.revision() : 0;
    }

    static boolean eligible(HologramFormedStructure.Proof proof) {
        return proof.configurationExact() && proof.portCount() >= 0
            && proof.portCount() <= MAX_PORTS
            && proof.channels()
                .getInteger(SECTORS) == SOURCE_SECTORS;
    }

    static NBTTagCompound readProof(BaseMetaTileEntity controller, long expected) throws IOException {
        var machine = (MTEEnhancedMultiBlockBase<?>) controller.getMetaTileEntity();
        if (expected <= 0 || !machine.mMachine
            || !CENTER.equals(
                machine.getClass()
                    .getName()))
            throw new IOException(UNAVAILABLE);
        var proof = HologramFormedStructure.current(machine);
        if (sourceRevision(machine, proof) != expected) throw new IOException(UNAVAILABLE);
        var metadata = new NBTTagCompound();
        metadata.setLong(HologramStockNativeWire.CENTER_REBUILD_SOURCE_REVISION, proof.revision());
        metadata.setInteger("centerRebuildSourceSectors", SOURCE_SECTORS);
        metadata.setInteger("centerRebuildTargetSectors", TARGET_SECTORS);
        metadata.setInteger("centerRebuildSourcePortCount", proof.portCount());
        metadata.setInteger("main", proof.main());
        metadata.setTag(
            "siteChannels",
            proof.channels()
                .copy());
        metadata.setTag(KNOWN_PORTS, readKnownPorts(controller, machine, proof.portCount()));
        if (!proof.sameFormation(HologramFormedStructure.current(machine))) throw new IOException(UNAVAILABLE);
        return metadata;
    }

    private static NBTTagList readKnownPorts(BaseMetaTileEntity anchor, MTEEnhancedMultiBlockBase<?> machine,
        int portCount) throws IOException {
        List<List<? extends MTEHatch>> sources = Arrays.asList(
            machine.mInputBusses,
            machine.mOutputBusses,
            machine.mInputHatches,
            machine.mOutputHatches,
            machine.mEnergyHatches,
            machine.getExoticEnergyHatches());
        if (portCount < 0 || portCount > MAX_PORTS) throw new IOException(UNAVAILABLE);
        int remaining = portCount;
        for (var bound : sources) {
            if (bound == null || bound.size() > remaining) throw new IOException(UNAVAILABLE);
            remaining -= bound.size();
        }
        var rows = new NBTTagList();
        var recorded = new HashSet<HologramNativeTargetPlan.Offset>();
        if (!(anchor.getWorld() instanceof WorldServer world) || world.theChunkProviderServer == null
            || world.theChunkProviderServer.worldObj != world) return rows;
        var loaded = world.theChunkProviderServer.loadedChunkHashMap;
        for (int role = 0; role < PORT_ROLES.size(); role++) {
            for (var hatch : sources.get(role)) {
                if (hatch == null || !hatch.isValid()) continue;
                var tile = hatch.getBaseMetaTileEntity();
                if (tile.getWorld() != world) continue;
                int x = tile.getXCoord(), y = tile.getYCoord(), z = tile.getZCoord();
                var at = new HologramNativeTargetPlan.Offset(x - anchor.xCoord, y - anchor.yCoord, z - anchor.zCoord);
                int meta = tile.getMetaTileID(), facing = tile.getFrontFacing()
                    .ordinal();
                if (!validPort(at, meta, facing)) continue;
                var chunk = HologramCutWorld.loadedNativeChunk(world, loaded, x >> 4, z >> 4);
                if (chunk == null || chunk.chunkTileEntityMap.get(new ChunkPosition(x & 15, y, z & 15)) != tile
                    || !recorded.add(at)) continue;
                var row = new NBTTagCompound();
                row.setInteger("x", at.x());
                row.setInteger("y", at.y());
                row.setInteger("z", at.z());
                row.setInteger("meta", meta);
                row.setInteger("facing", facing);
                row.setString("role", PORT_ROLES.get(role));
                rows.appendTag(row);
            }
        }
        return rows;
    }

    public static boolean validKnownPorts(NBTTagCompound proof) {
        if (!proof.hasKey("centerRebuildSourcePortCount", 3) || !(proof.getTag(KNOWN_PORTS) instanceof NBTTagList rows))
            return false;
        int total = proof.getInteger("centerRebuildSourcePortCount");
        if (total < 0 || total > MAX_PORTS
            || rows.tagCount() > total
            || rows.tagCount() > 0 && rows.func_150303_d() != 10) return false;
        var positions = new HashSet<HologramNativeTargetPlan.Offset>();
        for (int index = 0; index < rows.tagCount(); index++) {
            var row = rows.getCompoundTagAt(index);
            if (row.func_150296_c()
                .size() != 6 || !row.hasKey("x", 3)
                || !row.hasKey("y", 3)
                || !row.hasKey("z", 3)
                || !row.hasKey("meta", 3)
                || !row.hasKey("facing", 3)
                || !row.hasKey("role", 8)
                || !PORT_ROLES.contains(row.getString("role"))) return false;
            var at = portOffset(row);
            if (!validPort(at, row.getInteger("meta"), row.getInteger("facing")) || !positions.add(at)) return false;
        }
        return true;
    }

    private static boolean validPort(HologramNativeTargetPlan.Offset at, int meta, int facing) {
        return (at.x() != 0 || at.y() != 0 || at.z() != 0) && Math.abs((long) at.x()) <= 4096
            && Math.abs((long) at.y()) <= 4096
            && Math.abs((long) at.z()) <= 4096
            && meta > 0
            && meta < GregTechAPI.METATILEENTITIES.length
            && GregTechAPI.METATILEENTITIES[meta] instanceof MTEHatch
            && facing >= 0
            && facing < 6;
    }

    private static HologramNativeTargetPlan.Offset portOffset(NBTTagCompound row) {
        return new HologramNativeTargetPlan.Offset(row.getInteger("x"), row.getInteger("y"), row.getInteger("z"));
    }

    public HologramCenterRebuildPreview(int controller, int x, int y, int z, ExtendedFacing facing, long targetRevision,
        NBTTagCompound proof) {
        this.controller = controller;
        this.x = x;
        this.y = y;
        this.z = z;
        this.facing = facing;
        formation = (NBTTagCompound) proof.copy();
        main = proof.getInteger("main");
        var installed = proof.getTagList(KNOWN_PORTS, 10);
        for (int index = 0; index < installed.tagCount(); index++)
            knownPorts.add(portOffset(installed.getCompoundTagAt(index)));
        unverifiedPorts = proof.getInteger("centerRebuildSourcePortCount") - knownPorts.size();
        compact = new HologramNativeTargetSnapshot(targetRevision, x, y, z);
    }

    public boolean advance(long deadline) throws IOException {
        if (snapshot != null) return true;
        if (System.nanoTime() >= deadline) return false;
        if (source == null) {
            source = template(SOURCE_SECTORS);
            source.collectFinalizedRows(cell -> remaining.put(offset(cell), cell));
        }
        if (!source.advance(deadline)) return false;
        if (destination == null) {
            destination = template(TARGET_SECTORS);
            destination.collectFinalizedRows(cell -> append(remaining.remove(offset(cell)), cell));
        }
        if (!destination.advance(deadline)) return false;
        if (sourceOnly == null) sourceOnly = remaining.values()
            .iterator();
        while (sourceOnly.hasNext() && System.nanoTime() < deadline) append(sourceOnly.next(), null);
        if (sourceOnly.hasNext()) return false;
        if (removed == 0) throw new IOException(UNAVAILABLE);
        appendAnchor();

        NBTTagCompound metadata = snapshotMetadata(formation);
        metadata.setInteger("centerRebuildRemovedCells", removed);
        metadata.setInteger("centerRebuildAddedCells", added);
        metadata.setInteger("centerRebuildChangedCells", changed);
        metadata.setInteger("centerRebuildUnknownPorts", unverifiedPorts);
        metadata.setInteger("centerRebuildUnknownPortCandidates", unknownPortCandidates);
        metadata.setBoolean("mainExplicit", true);
        metadata.setTag("channels", channels(TARGET_SECTORS));
        metadata.setString(
            "generation",
            java.util.UUID.randomUUID()
                .toString());
        snapshot = compact.finish(
            metadata,
            new HologramNativeMaterialDelta.Summary(Collections.emptyList(), 0, 0, 0, 0, unverifiedPorts, 0));
        return true;
    }

    static NBTTagCompound snapshotMetadata(NBTTagCompound proof) {
        NBTTagCompound metadata = (NBTTagCompound) proof.copy();
        metadata.setBoolean("centerRebuildPreview", true);
        metadata.setInteger(DIFF_FILTER, 0);
        metadata.setBoolean("nativeExecutionSupported", false);
        metadata.setBoolean("nativeTargetReady", false);
        metadata.setBoolean("controllerTargetOnly", true);
        return metadata;
    }

    private HologramNativeTargetPlan template(int sectors) throws IOException {
        var config = new NBTTagCompound();
        var channels = channels(sectors);
        config.setBoolean("templateComparison", true);
        config.setInteger("main", main);
        config.setTag("channels", channels);
        return HologramNativeTargetPlan
            .begin(controller, facing, HologramNativeTargetPlan.canonicalTrigger(main, channels), config);
    }

    private NBTTagCompound channels(int sectors) {
        var channels = (NBTTagCompound) formation.getCompoundTag("siteChannels")
            .copy();
        channels.setInteger(SECTORS, sectors);
        return channels;
    }

    private void append(HologramNativeTargetPlan.Cell before, HologramNativeTargetPlan.Cell after) {
        var at = offset(after == null ? before : after);
        boolean port = unverifiedPorts > 0 && !knownPorts.contains(at)
            && (source.nativePortCandidate(at) || destination.nativePortCandidate(at));
        if (port) unknownPortCandidates++;
        boolean from = before != null && before.block() != Blocks.air;
        boolean to = after != null && after.block() != Blocks.air;
        if (!from && !to) return;
        String status;
        if (from && !to) {
            removed++;
            status = "center_remove";
        } else if (!from) {
            added++;
            status = "center_add";
        } else if (before.block() != after.block() || before.metadata() != after.metadata()
            || !ItemStack.areItemStacksEqual(before.material(), after.material())) {
                changed++;
                status = "center_change";
            } else return;

        // Old-only rows display their declared shell with a removal label. No row carries observed world data.
        var model = to ? after : before;
        var block = model.block();
        compact.append(
            new HologramControllerTarget.Cell(
                x + at.x(),
                y + at.y(),
                z + at.z(),
                at.x(),
                at.y(),
                at.z(),
                "",
                String.valueOf(Block.blockRegistry.getNameForObject(block)),
                0,
                model.metadata(),
                null,
                block,
                null,
                !port ? model.material() : null,
                null,
                null,
                false,
                false,
                false,
                status,
                "block",
                "block",
                "block",
                "",
                -1,
                -1,
                null,
                null,
                -1,
                port,
                HologramControllerTarget.TargetKind.MATERIAL));
    }

    private void appendAnchor() {
        Block block = GregTechAPI.sBlockMachines;
        String id = String.valueOf(Block.blockRegistry.getNameForObject(block));
        ItemStack item = new ItemStack(block, 1, controller);
        int direction = facing.getDirection()
            .ordinal();
        compact.append(
            new HologramControllerTarget.Cell(
                x,
                y,
                z,
                0,
                0,
                0,
                id,
                id,
                0,
                0,
                block,
                block,
                item,
                item,
                null,
                null,
                true,
                false,
                false,
                "center_keep",
                "controller",
                "controller",
                "block",
                "",
                direction,
                direction,
                null,
                null,
                -1,
                false,
                HologramControllerTarget.TargetKind.MATERIAL));
    }

    public static boolean showsDifference(int filter, boolean anchor, String status) {
        return filter == 0 || anchor || switch (filter) {
            case 1 -> "center_remove".equals(status);
            case 2 -> "center_add".equals(status);
            case 3 -> "center_change".equals(status);
            default -> false;
        };
    }

    private static HologramNativeTargetPlan.Offset offset(HologramNativeTargetPlan.Cell cell) {
        return new HologramNativeTargetPlan.Offset(cell.dx(), cell.dy(), cell.dz());
    }

    public NBTTagCompound snapshot() {
        return snapshot;
    }

    @Override
    public void close() {
        if (source != null) source.close();
        if (destination != null) destination.close();
        remaining.clear();
    }
}
