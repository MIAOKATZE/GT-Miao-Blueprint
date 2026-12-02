// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;

import gregtech.api.GregTechAPI;
import gregtech.api.enums.HeatingCoilLevel;
import gregtech.api.enums.ItemList;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.common.blocks.BlockCasings5;
import gregtech.common.blocks.ItemMachines;

/** Installs a fixed north-facing furnace before the first workbench of a fresh client JVM is opened. */
public final class HologramColdEbfFixture {

    private final List<int[]> placed = new ArrayList<>();
    private WorldServer world;

    public HologramColdEbfFixture(WorldServer world) {
        this.world = world;
    }

    void reopenOwned(WorldServer next) {
        world = next;
    }

    public void stage(HologramFourMachineWorldFixture fixture, EntityPlayerMP actor) {
        stage(fixture, actor, false);
    }

    void stage(HologramFourMachineWorldFixture fixture, EntityPlayerMP actor, boolean powered) {
        int[] anchor = fixture.anchor();
        ItemList[] bottomPorts = { ItemList.Hatch_Input_LV, ItemList.Hatch_Input_Bus_LV, ItemList.Hatch_Output_Bus_LV,
            ItemList.Hatch_Maintenance, powered ? ItemList.Hatch_Energy_MV : ItemList.Hatch_Energy_LV };
        int bottom = 0;
        for (int dy = 0; dy < 4; dy++) for (int dz = 0; dz < 3; dz++) for (int dx = -1; dx <= 1; dx++) {
            int x = anchor[0] + dx, y = anchor[1] + dy, z = anchor[2] + dz;
            if (!world.isAirBlock(x, y, z)) throw new IllegalStateException("Cold EBF footprint is occupied");
            if (dy == 0 && dx == 0 && dz == 0 || (dy == 1 || dy == 2) && dx == 0 && dz == 1) continue;
            placed.add(new int[] { x, y, z });
            ItemList port = null;
            if (dy == 0 && bottom < bottomPorts.length) port = bottomPorts[bottom++];
            else if (dy == 3 && dz == 1 && dx == 0) port = ItemList.Hatch_Muffler_LV;
            else if (dy == 3 && dz == 0 && dx == 0) port = ItemList.Hatch_Output_LV;
            if (port != null) {
                ItemStack item = port.get(1);
                ForgeDirection side = dy == 3 ? ForgeDirection.UP : ForgeDirection.DOWN;
                if (!((ItemMachines) item.getItem())
                    .placeBlockAt(item, actor, world, x, y, z, side.ordinal(), .5F, .5F, .5F, 0))
                    throw new IllegalStateException("Cold EBF hatch placement failed");
                var tile = (BaseMetaTileEntity) world.getTileEntity(x, y, z);
                tile.setFrontFacing(side);
                tile.setOwnerName(actor.getCommandSenderName());
                tile.setOwnerUuid(actor.getUniqueID());
            } else {
                boolean ring = dy == 1 || dy == 2;
                if (!world.setBlock(
                    x,
                    y,
                    z,
                    ring ? GregTechAPI.sBlockCasings5 : GregTechAPI.sBlockCasings1,
                    ring ? BlockCasings5.getMetaFromCoilHeat(HeatingCoilLevel.LV) : 11,
                    3)) throw new IllegalStateException("Cold EBF body placement failed");
            }
        }
        placed.add(anchor);
        fixture.stageController(HologramFourMachineSpec.EBF, ExtendedFacing.NORTH_NORMAL_NONE);
        if (placed.size() != 34) throw new IllegalStateException("Incorrect cold EBF footprint");
    }

    public void close() {
        for (int i = placed.size() - 1; i >= 0; i--) {
            int[] p = placed.get(i);
            world.setBlockToAir(p[0], p[1], p[2]);
        }
        placed.clear();
    }

    public int[][] positions() {
        return placed.stream()
            .map(int[]::clone)
            .toArray(int[][]::new);
    }
}
