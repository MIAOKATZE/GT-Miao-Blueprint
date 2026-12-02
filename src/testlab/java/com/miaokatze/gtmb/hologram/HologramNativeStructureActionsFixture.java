// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;

import gregtech.api.casing.Casings;
import gregtech.api.enums.ItemList;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.common.blocks.ItemMachines;
import gregtech.common.tileentities.machines.multi.MTEIndustrialExtruder;

/** Installs native fixture bodies only. Replacement and demolition run through the player workstation. */
public final class HologramNativeStructureActionsFixture {

    public static final ExtendedFacing BARE_FACING = ExtendedFacing.EAST_NORMAL_NONE;
    private static final ExtendedFacing FACING = ExtendedFacing.NORTH_NORMAL_NONE;
    private static final ItemList[] EXTRUDER_PORTS = { ItemList.Hatch_Input_Bus_LV, ItemList.Hatch_Output_Bus_LV,
        ItemList.Hatch_Maintenance, ItemList.Hatch_Energy_LV, ItemList.Hatch_Muffler_LV };

    private final WorldServer world;
    private final EntityPlayerMP actor;
    private final HologramFourMachineWorldFixture fixture;
    private final HologramColdEbfFixture furnace;
    private final List<int[]> extruderArea = new ArrayList<>();
    private int[][] members;
    private int[] registeredPort;
    private boolean bareController;

    public HologramNativeStructureActionsFixture(WorldServer world, EntityPlayerMP actor,
        HologramFourMachineWorldFixture fixture) {
        this.world = world;
        this.actor = actor;
        this.fixture = fixture;
        this.furnace = new HologramColdEbfFixture(world);
    }

    public NBTTagCompound stageUnformed() {
        int[] anchor = fixture.anchor();
        require(world.isAirBlock(anchor[0], anchor[1], anchor[2]), "Unformed fixture anchor is occupied");
        bareController = true;
        var controller = fixture.stageController(HologramFourMachineSpec.EBF, BARE_FACING);
        members = new int[][] { anchor };
        fixture.watchWithSentinels(members, "UNFORMED_ACTION_ROW");
        return controller;
    }

    public int[][] stageFormed(HologramFourMachineSpec machine) throws Exception {
        closeBody();
        fixture.resetDemolitionInventory(false);
        fixture.supply(Collections.singletonList(replacement(machine)), false);
        if (machine == HologramFourMachineSpec.EBF) {
            furnace.stage(fixture, actor);
            members = furnace.positions();
            int[] anchor = fixture.anchor();
            registeredPort = new int[] { anchor[0], anchor[1] + 3, anchor[2] };
        } else {
            require(machine == HologramFourMachineSpec.EXTRUDER, "Unknown fixture machine " + machine);
            stageExtruder();
            members = extruderArea.stream()
                .filter(p -> !world.isAirBlock(p[0], p[1], p[2]))
                .toArray(int[][]::new);
        }
        require(members.length > EXTRUDER_PORTS.length, "Native construction prepared an empty body");
        return members;
    }

    public static ItemStack replacement(HologramFourMachineSpec machine) {
        return (machine == HologramFourMachineSpec.EBF ? ItemList.Hatch_Output_LV : ItemList.Hatch_Input_Bus_LV).get(1);
    }

    private void stageExtruder() {
        int[] anchor = fixture.anchor();
        // These offsets come from the native Industrial Extruder construct call. Its definition places the parts.
        List<int[]> area = new ArrayList<>();
        for (int c = 0; c < 4; c++) for (int b = -2; b < 2; b++) for (int a = -8; a <= 0; a++) {
            int[] p = new int[3];
            FACING.getWorldOffset(new int[] { a, b, c }, p);
            for (int axis = 0; axis < 3; axis++) p[axis] += anchor[axis];
            require(world.isAirBlock(p[0], p[1], p[2]), "Extruder fixture footprint is occupied " + Arrays.toString(p));
            area.add(p);
        }
        extruderArea.addAll(area);
        fixture.stageController(HologramFourMachineSpec.EXTRUDER, FACING);
        var base = (BaseMetaTileEntity) world.getTileEntity(anchor[0], anchor[1], anchor[2]);
        var extruder = (MTEIndustrialExtruder) base.getMetaTileEntity();
        extruder.construct(HologramFourMachineSpec.EXTRUDER.registeredController(), false);

        int seeded = 0;
        var casing = Casings.TensionResistantMachineCasing;
        for (int[] p : extruderArea) {
            if (world.getBlock(p[0], p[1], p[2]) != casing.getBlock()
                || world.getBlockMetadata(p[0], p[1], p[2]) != casing.getBlockMeta()) continue;
            placeHatch(p, EXTRUDER_PORTS[seeded].get(1));
            if (seeded == 0) registeredPort = p.clone();
            if (++seeded == EXTRUDER_PORTS.length) break;
        }
        require(
            seeded == EXTRUDER_PORTS.length,
            "Native extruder did not construct five legal tension-resistant positions");
    }

    private void placeHatch(int[] at, ItemStack item) {
        int x = at[0], y = at[1], z = at[2];
        require(world.setBlockToAir(x, y, z), "Native fixture casing could not be vacated");
        require(
            ((ItemMachines) item.getItem())
                .placeBlockAt(item, actor, world, x, y, z, ForgeDirection.UP.ordinal(), .5F, .5F, .5F, 0),
            "Native extruder hatch did not place at " + Arrays.toString(at));
        var hatch = (BaseMetaTileEntity) world.getTileEntity(x, y, z);
        hatch.setFrontFacing(ForgeDirection.UP);
        hatch.setOwnerName(actor.getCommandSenderName());
        hatch.setOwnerUuid(actor.getUniqueID());
        world.markBlockForUpdate(x, y, z);
    }

    public NBTTagCompound audit() throws Exception {
        NBTTagCompound snapshot = new NBTTagCompound();
        snapshot.setTag("controller", fixture.controller());
        if (registeredPort != null) snapshot.setTag(
            "registeredPort",
            HologramFourMachineWorldAudit.cell(world, registeredPort[0], registeredPort[1], registeredPort[2]));
        snapshot.setTag("cells", fixture.cells(members));
        snapshot.setTag("sentinels", fixture.sentinels());
        snapshot.setTag("resources", fixture.resources());
        snapshot.setTag("trace", fixture.worldWrites());
        snapshot.setTag("recovery", fixture.recoveryState());
        return snapshot;
    }

    public NBTTagCompound demolitionBaseline() throws Exception {
        fixture.watchWithSentinels(members, "FORMED_DEMOLITION");
        NBTTagCompound nativeDrops = fixture.expectedDrops(members);
        NBTTagCompound snapshot = audit();
        snapshot.setTag("nativeDropOracle", nativeDrops);
        return snapshot;
    }

    public void closeBody() {
        furnace.close();
        if (bareController) {
            int[] p = fixture.anchor();
            world.setBlockToAir(p[0], p[1], p[2]);
            bareController = false;
        }
        for (int[] p : extruderArea) world.setBlockToAir(p[0], p[1], p[2]);
        extruderArea.clear();
        if (members != null) for (int[] at : members) require(
            world.isAirBlock(at[0], at[1], at[2]) && world.getTileEntity(at[0], at[1], at[2]) == null,
            "Fixture restoration left a block or tile at " + Arrays.toString(at));
        members = null;
        registeredPort = null;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
