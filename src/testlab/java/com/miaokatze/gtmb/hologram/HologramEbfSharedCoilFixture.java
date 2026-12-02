// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.util.LinkedHashSet;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ChunkCoordinates;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.alignment.enumerable.Flip;

import gregtech.api.GregTechAPI;
import gregtech.api.casing.Casings;
import gregtech.api.enums.HeatingCoilLevel;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEHatch;
import gregtech.common.blocks.BlockCasings5;
import gregtech.common.blocks.ItemMachines;
import gregtech.common.tileentities.machines.multi.MTEElectricBlastFurnace;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** Owned server-thread fixture for two naturally formed furnaces with a common coil wall. */
public final class HologramEbfSharedCoilFixture {

    private final WorldServer world;
    private final EntityPlayerMP actor;
    private final HologramFourMachineWorldFixture fixture;
    private final ChunkCoordinates first;
    private ChunkCoordinates second;
    private ExtendedFacing secondFacing = ExtendedFacing
        .of(ForgeDirection.NORTH, ExtendedFacing.NORTH_NORMAL_NONE.getRotation(), Flip.HORIZONTAL);
    private final LinkedHashSet<ChunkCoordinates> ownedNeighbor = new LinkedHashSet<>();
    private final LinkedHashSet<ChunkCoordinates> watched = new LinkedHashSet<>();
    private final LinkedHashSet<ChunkCoordinates> sourceMembers = new LinkedHashSet<>();
    private final LinkedHashSet<ChunkCoordinates> neighborMembers = new LinkedHashSet<>();
    private NBTTagCompound before;
    private ChunkCoordinates missingProjectionCasing;

    public HologramEbfSharedCoilFixture(WorldServer world, EntityPlayerMP actor,
        HologramFourMachineWorldFixture fixture) {
        require(
            world != null && actor != null
                && actor.worldObj == world
                && fixture.actorId()
                    .equals(actor.getUniqueID()),
            "Shared EBF fixture must use the owned survival actor");
        this.world = world;
        this.actor = actor;
        this.fixture = fixture;
        int[] anchor = fixture.anchor();
        first = new ChunkCoordinates(anchor[0], anchor[1], anchor[2]);
        second = translated(first);
    }

    public void stageNeighbor(int[][] nativePositions) {
        var firstFurnace = furnace(first);
        require(
            idleLv(firstFurnace) && firstFurnace.getExtendedFacing() == ExtendedFacing.NORTH_NORMAL_NONE,
            "Expected a naturally formed idle north-facing LV donor");
        for (var position : nativePositions) {
            var cell = new ChunkCoordinates(position[0], position[1], position[2]);
            require(Math.abs(cell.posX - first.posX) <= 1, "Native EBF body no longer fits the common wall");
            watched.add(cell);
            if (!world.isAirBlock(cell.posX, cell.posY, cell.posZ)) sourceMembers.add(cell);
        }
        watched.add(first);
        sourceMembers.add(first);
        var donor = new LinkedHashSet<>(watched);
        for (var cell : donor) {
            var target = translated(cell);
            watched.add(target);
            if (sourceMembers.contains(cell)) neighborMembers.add(target);
            if (!cell.equals(first) && !cell.equals(target)) placeMirrored(cell, target);
        }
        placeMirrored(first, second);
    }

    /** Move the neighbor's front to the other side, preserving the original shared side wall. */
    public void stageOppositeNeighbor(int[][] nativePositions) {
        secondFacing = ExtendedFacing.SOUTH_NORMAL_NONE;
        second = translated(first);
        stageNeighbor(nativePositions);
    }

    private void placeMirrored(ChunkCoordinates source, ChunkCoordinates target) {
        require(
            world.blockExists(target.posX, target.posY, target.posZ)
                && world.isAirBlock(target.posX, target.posY, target.posZ),
            "Neighbor footprint must begin empty");
        var block = world.getBlock(source.posX, source.posY, source.posZ);
        var tile = world.getTileEntity(source.posX, source.posY, source.posZ);
        if (block.isAir(world, source.posX, source.posY, source.posZ)) return;
        ownedNeighbor.add(target);
        if (tile instanceof BaseMetaTileEntity original) {
            var item = new ItemStack(GregTechAPI.sBlockMachines, 1, original.getMetaTileID());
            ForgeDirection facing = original.getFrontFacing();
            if (facing == ForgeDirection.EAST || facing == ForgeDirection.WEST) facing = facing.getOpposite();
            if (target.equals(second)) facing = secondFacing.getDirection();
            int side = facing.ordinal();
            require(
                ((ItemMachines) item.getItem())
                    .placeBlockAt(item, actor, world, target.posX, target.posY, target.posZ, side, .5F, .5F, .5F, 0),
                "Native GT item did not place the mirrored part");
            var placed = (BaseMetaTileEntity) world.getTileEntity(target.posX, target.posY, target.posZ);
            require(placed != null && placed.getMetaTileID() == original.getMetaTileID(), "Mirrored GT tile differs");
            placed.setOwnerName(actor.getCommandSenderName());
            placed.setOwnerUuid(actor.getUniqueID());
            placed.setFrontFacing(facing);
            placed.disableWorking();
            if (target.equals(second)) furnace(second).setExtendedFacing(secondFacing);
            world.markBlockForUpdate(target.posX, target.posY, target.posZ);
        } else {
            int metadata = world.getBlockMetadata(source.posX, source.posY, source.posZ);
            require(
                tile == null && world.setBlock(target.posX, target.posY, target.posZ, block, metadata, 3),
                "Cannot mirror a live native EBF member");
        }
    }

    public NBTTagCompound armWhenFormed() throws Exception {
        if (!idleLv(furnace(first)) || !idleLv(furnace(second))) return null;
        var nativeCoils = commonCoils();
        require(nativeCoils.size() == 6, "Native EBF memberships must share six coil positions");
        var supply = new ItemStack(
            GregTechAPI.sBlockCasings5,
            16,
            BlockCasings5.getMetaFromCoilHeat(HeatingCoilLevel.MV));
        var key = HologramFourMachineWorldAudit.identity(supply);
        require(
            !HologramFourMachineWorldAudit.inventory(actor)
                .containsKey(key),
            "The actor already had the target coils");
        fixture.supply(java.util.Collections.singletonList(supply), false);
        require(
            HologramFourMachineWorldAudit.inventory(actor)
                .getOrDefault(key, 0L) == 16L,
            "Shared coil refusal needs all sixteen real target coils in finite inventory");
        fixture.watchWithSentinels(points(), "EBF_SHARED_COILS");
        before = snapshot();
        return (NBTTagCompound) before.copy();
    }

    public NBTTagCompound verifyRefusal() throws Exception {
        require(
            before != null && idleLv(furnace(first)) && idleLv(furnace(second)),
            "Both furnaces must remain formed and idle");
        NBTTagCompound after = snapshot();
        require(before.equals(after), "Shared coil attempt changed native members or actor inventory: " + after);
        var writes = fixture.worldWrites();
        require(
            writes.getBoolean("complete") && "EBF_SHARED_COILS".equals(writes.getString("action"))
                && writes.getTagList("writes", 10)
                    .tagCount() == 0,
            "Shared coil attempt wrote to the observed world");
        require(
            fixture.recoveryState()
                .getBoolean("clear"),
            "Failed operation left native recovery work");
        after.setTag("worldWrites", writes);
        return after;
    }

    public NBTTagCompound armPreviewWhenFormed() throws Exception {
        if (!idleLv(furnace(first)) || !idleLv(furnace(second))) return null;
        require(commonCoils().size() == 6, "Native EBF members must share six coil positions");
        require(
            furnace(second).getExtendedFacing() == secondFacing && sourceMembers.size() == 34
                && neighborMembers.size() == 34,
            "Unexpected formed EBF facings or member counts");
        var sourceHatches = hatchLayout(sourceMembers, first);
        var neighborHatches = hatchLayout(neighborMembers, second);
        require(
            sourceHatches.size() >= 6 && neighborHatches.size() == sourceHatches.size()
                && !sourceHatches.equals(neighborHatches),
            "Expected two distinct live native hatch layouts");
        fixture.watchWithSentinels(points(), "EBF_DEMOLITION_PREVIEW");
        var result = previewSnapshot();
        result.setString("northHatches", sourceHatches.toString());
        result.setString("southHatches", neighborHatches.toString());
        return result;
    }

    public NBTTagCompound removeSourceCasingForProjection(int[][] nativePositions) {
        require(missingProjectionCasing == null && idleLv(furnace(first)), "Expected an intact source EBF");
        var casing = Casings.HeatProofMachineCasing;
        for (var point : nativePositions) {
            int x = point[0], y = point[1], z = point[2];
            if (world.getBlock(x, y, z) != casing.getBlock()
                || world.getBlockMetadata(x, y, z) != casing.getBlockMeta()) continue;
            require(
                world.getTileEntity(x, y, z) == null && world.setBlockToAir(x, y, z),
                "Could not remove the owned EBF casing");
            missingProjectionCasing = new ChunkCoordinates(x, y, z);
            return projectionFormation(false);
        }
        throw new IllegalStateException("Source EBF had no removable original casing");
    }

    public NBTTagCompound restoreSourceCasingForProjection() {
        if (missingProjectionCasing != null) {
            var position = missingProjectionCasing;
            var casing = Casings.HeatProofMachineCasing;
            require(
                world.isAirBlock(position.posX, position.posY, position.posZ) && world
                    .setBlock(position.posX, position.posY, position.posZ, casing.getBlock(), casing.getBlockMeta(), 3),
                "Could not restore the original EBF casing");
            missingProjectionCasing = null;
        }
        return projectionFormation(true);
    }

    public NBTTagCompound projectionFormation(boolean expectedFormed) {
        if (furnace(first).mMachine != expectedFormed) return null;
        var result = new NBTTagCompound();
        result.setBoolean("naturalFormed", expectedFormed);
        result.setLong("serverTick", HologramWorkBudget.serverTickSerial());
        return result;
    }

    public boolean bothFormed() {
        return idleLv(furnace(first)) && idleLv(furnace(second)) && commonCoils().size() == 6;
    }

    public NBTTagCompound previewSnapshot() throws Exception {
        var result = snapshot();
        result.setTag("worldWrites", fixture.worldWrites());
        result.setBoolean(
            "recoveryClear",
            fixture.recoveryState()
                .getBoolean("clear"));
        return result;
    }

    public int[] controllerPosition(boolean neighbor) {
        return coordinates(neighbor ? second : first);
    }

    public int[][] memberPositions(boolean neighbor) {
        return (neighbor ? neighborMembers : sourceMembers).stream()
            .map(HologramEbfSharedCoilFixture::coordinates)
            .toArray(int[][]::new);
    }

    public void standAtNeighbor() {
        fixture.standAtController(controllerPosition(true), secondFacing.getDirection());
    }

    private LinkedHashSet<String> hatchLayout(LinkedHashSet<ChunkCoordinates> members, ChunkCoordinates controller) {
        var hatches = new LinkedHashSet<String>();
        for (var cell : members)
            if (world.getTileEntity(cell.posX, cell.posY, cell.posZ) instanceof BaseMetaTileEntity base
                && base.getMetaTileEntity() instanceof MTEHatch)
                hatches.add(
                    (cell.posX - controller.posX) + ","
                        + (cell.posY - controller.posY)
                        + ","
                        + (cell.posZ - controller.posZ)
                        + "="
                        + base.getMetaTileID());
        return hatches;
    }

    public void restoreNeighbor() {
        if (missingProjectionCasing != null) restoreSourceCasingForProjection();
        if (ownedNeighbor.isEmpty()) return;
        fixture.watchWithSentinels(new int[0][], "SHARED_COIL_FIXTURE_RESTORE");
        for (var cell : ownedNeighbor) require(
            world.setBlockToAir(cell.posX, cell.posY, cell.posZ) || world.isAirBlock(cell.posX, cell.posY, cell.posZ),
            "Mirrored fixture could not restore its owned cell");
        ownedNeighbor.clear();
    }

    private NBTTagCompound snapshot() {
        var result = new NBTTagCompound();
        var cells = fixture.cells(points());
        for (int i = 0; i < cells.tagCount(); i++) cells.getCompoundTagAt(i)
            .removeTag("worldTick");
        result.setTag("cells", cells);
        result.setTag("inventory", actor.inventory.writeToNBT(new NBTTagList()));
        result.setInteger("selectedSlot", actor.inventory.currentItem);
        result.setTag(
            "looseItems",
            HologramFourMachineWorldAudit
                .counts(HologramFourMachineWorldAudit.looseItems(world, first.posX, first.posY, first.posZ)));
        result.setString(
            "sourceCoilLevel",
            furnace(first).getCoilLevel()
                .name());
        result.setString(
            "neighborCoilLevel",
            furnace(second).getCoilLevel()
                .name());
        result.setInteger("sharedCoilCount", commonCoils().size());
        return result;
    }

    private int[][] points() {
        return watched.stream()
            .map(cell -> new int[] { cell.posX, cell.posY, cell.posZ })
            .toArray(int[][]::new);
    }

    private LongOpenHashSet commonCoils() {
        var own = furnace(first).mCoils;
        var neighbor = furnace(second).mCoils;
        require(
            own != null && neighbor != null && own.size() == 16 && neighbor.size() == 16,
            "Both formation results must name their 16 actual coil positions");
        var common = new LongOpenHashSet(own);
        common.retainAll(neighbor);
        return common;
    }

    private MTEElectricBlastFurnace furnace(ChunkCoordinates position) {
        var tile = world.getTileEntity(position.posX, position.posY, position.posZ);
        if (tile instanceof BaseMetaTileEntity base && base.getMetaTileEntity() instanceof MTEElectricBlastFurnace ebf)
            return ebf;
        throw new IllegalStateException("Missing live native EBF at " + position);
    }

    private static boolean idleLv(MTEElectricBlastFurnace furnace) {
        return furnace.mMachine && furnace.getCoilLevel() == HeatingCoilLevel.LV
            && furnace.getMaxProgresstime() == 0
            && !furnace.getBaseMetaTileEntity()
                .isActive();
    }

    private ChunkCoordinates translated(ChunkCoordinates source) {
        int z = source.posZ;
        if (secondFacing == ExtendedFacing.SOUTH_NORMAL_NONE && source.posY == first.posY
            && source.posX == first.posX
            && (z == first.posZ || z == first.posZ + 2)) z = 2 * (first.posZ + 1) - z;
        return new ChunkCoordinates(2 * (first.posX + 1) - source.posX, source.posY, z);
    }

    private static int[] coordinates(ChunkCoordinates point) {
        return new int[] { point.posX, point.posY, point.posZ };
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }
}
