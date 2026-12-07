// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.world.WorldServer;

import com.google.gson.JsonObject;

import appeng.api.AEApi;
import gregtech.api.GregTechAPI;
import gregtech.api.enums.MetaTileEntityIDs;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.common.blocks.ItemMachines;
import gregtech.common.tileentities.machines.multi.MTELargeMolecularAssembler;

/** Compare two real LMA bills against independently captured StructureLib cells and the live voucher policy. */
final class HologramQuickVoucherEvidence {

    static final int SOLID_CELLS = 98;
    static final int LAMPS = 54;
    private final Block lamp = AEApi.instance()
        .definitions()
        .blocks()
        .quartzVibrantGlass()
        .maybeBlock()
        .get();
    private final List<Cell> members = new ArrayList<>();
    private final long policyRevision = DecorationVoucherConfig.revision();
    private final DecorationVoucherConfig.View policy = DecorationVoucherConfig.view();

    @com.github.bsideup.jabel.Desugar
    private record Cell(int x, int y, int z, Block block, int meta, int machine) {}

    static ItemStack controller() {
        int id = MetaTileEntityIDs.LargeMolecularAssembler.ID;
        var machine = GregTechAPI.METATILEENTITIES[id];
        require(machine instanceof MTELargeMolecularAssembler, "Registered molecular assembler differs");
        var stack = machine.getStackForm(1);
        require(
            stack != null && stack.getItem() instanceof ItemMachines
                && stack.getItemDamage() == id
                && !HologramDecorationVoucher.eligible(stack),
            "Controller is missing or voucher eligible");
        return stack;
    }

    void capture(HologramNativeTargetPlan.Cell cell) {
        var item = cell.material();
        if (cell.requiredAir() || item == null) return;
        members.add(
            new Cell(
                cell.dx(),
                cell.dy(),
                cell.dz(),
                cell.block(),
                cell.metadata(),
                item.getItem() instanceof ItemMachines ? item.getItemDamage() : -1));
    }

    boolean covered(ItemStack item) {
        boolean glass = Block.getBlockFromItem(item.getItem()) == lamp && item.getItemDamage() == 0;
        require(HologramDecorationVoucher.eligible(item) == glass, "Unexpected voucher classification for " + item);
        return glass;
    }

    void declaration(JsonObject report) {
        var voucher = HologramDecorationVoucher.stack();
        var glass = new ItemStack(lamp);
        require(
            HologramDecorationVoucher.isVoucher(voucher) && DecorationVoucherConfig.defaults()
                .allows(glass) && HologramDecorationVoucher.covered(lamp, glass),
            "Registered voucher or default AE lamp rule unavailable");
        require(
            members.size() == SOLID_CELLS - 1 && members.stream()
                .filter(cell -> cell.block == lamp && cell.meta == 0)
                .count() == LAMPS,
            "Molecular assembler declaration is not 97 body blocks with 54 vibrant quartz lamps");
        report.addProperty("controllerItem", key(controller()));
        report.addProperty("voucherItem", key(voucher));
        report.addProperty("lampItem", key(glass));
        report.addProperty("defaultLampRule", true);
        report.addProperty("voucherPolicyBefore", policyRevision);
    }

    int verifyWorld(WorldServer world, int x, int y, int z) {
        int glass = 0;
        for (var cell : members) {
            int bx = x + cell.x, by = y + cell.y, bz = z + cell.z;
            require(world.getBlock(bx, by, bz) == cell.block, "Paid body block differs at " + bx + "," + by + "," + bz);
            if (cell.machine >= 0) {
                require(
                    world.getTileEntity(bx, by, bz) instanceof BaseMetaTileEntity tile
                        && tile.getMetaTileID() == cell.machine,
                    "Paid hatch differs at " + bx + "," + by + "," + bz);
            } else {
                require(
                    world.getBlockMetadata(bx, by, bz) == cell.meta,
                    "Paid body metadata differs at " + bx + "," + by + "," + bz);
            }
            if (cell.block == lamp) glass++;
        }
        require(glass == LAMPS, "Native molecular assembler has the wrong number of actual lamps");
        return glass;
    }

    void finish(JsonObject report) {
        require(
            policy == DecorationVoucherConfig.view() && policyRevision == DecorationVoucherConfig.revision(),
            "Voucher policy changed during the quick comparison");
        report.addProperty("voucherPolicyAfter", DecorationVoucherConfig.revision());
    }

    static String key(ItemStack stack) {
        return Item.itemRegistry.getNameForObject(stack.getItem()) + "@" + stack.getItemDamage();
    }

    private static void require(boolean valid, String reason) {
        if (!valid) throw new IllegalStateException(reason);
    }
}
