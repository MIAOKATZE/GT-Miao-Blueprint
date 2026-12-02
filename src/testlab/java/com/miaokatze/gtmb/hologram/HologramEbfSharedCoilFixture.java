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
import gregtech.api.enums.HeatingCoilLevel;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.common.blocks.BlockCasings5;
import gregtech.common.blocks.ItemMachines;
import gregtech.common.tileentities.machines.multi.MTEElectricBlastFurnace;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** Owned server-thread fixture for two naturally formed furnaces with a common coil wall. */
public final class HologramEbfSharedCoilFixture {

    private final WorldServer world;
    private final EntityPlayerMP actor;
    private final HologramFourMachineWorldFixture fixture;
    private final ChunkCoordinates first, second;
    private final LinkedHashSet<ChunkCoordinates> ownedNeighbor = new LinkedHashSet<>();
    private final LinkedHashSet<ChunkCoordinates> watched = new LinkedHashSet<>();
    private NBTTagCompound before;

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
        second = reflected(first);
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
        }
        watched.add(first);
        var donor = new LinkedHashSet<>(watched);
        for (var cell : donor) {
            var reflected = reflected(cell);
            watched.add(reflected);
            if (!cell.equals(first) && !cell.equals(reflected)) placeMirrored(cell, reflected);
        }
        placeMirrored(first, second);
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
            if (target.equals(second)) furnace(second).setExtendedFacing(
                ExtendedFacing.of(
                    facing,
                    furnace(first).getExtendedFacing()
                        .getRotation(),
                    Flip.HORIZONTAL));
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

    public void restoreNeighbor() {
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

    private ChunkCoordinates reflected(ChunkCoordinates source) {
        return new ChunkCoordinates(2 * (first.posX + 1) - source.posX, source.posY, source.posZ);
    }

    private static void require(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }
}
