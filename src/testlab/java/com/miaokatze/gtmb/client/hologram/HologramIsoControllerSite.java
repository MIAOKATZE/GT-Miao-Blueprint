// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.miaokatze.gtmb.hologram.HologramDecorationVoucher;
import com.miaokatze.gtmb.hologram.HologramMaterials;
import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.gtmb.register.ProjectorRegistry;
import com.miaokatze.miaokatzecore.testlab.LabWorldPolicy;

import gregtech.api.enums.ItemList;
import gregtech.api.metatileentity.BaseMetaTileEntity;

/** The two footprints and two batches come from the carried, edited declaration, never a tutorial surrogate. */
final class HologramIsoControllerSite {

    static final int[] FIRST = { 169, 10, 184 };
    final int[] second;
    final ItemStack ebf = ItemList.Machine_Multi_BlastFurnace.get(1);
    private final MinecraftServer server;
    private final UUID actor;
    private final List<Cell> cells = new ArrayList<>();
    private final List<ItemStack> bill = new ArrayList<>();
    private final LinkedHashMap<Integer, ItemStack> loan = new LinkedHashMap<>();
    private WorldServer world;
    private EntityPlayerMP player;
    private ItemStack tool;
    private boolean lent;

    @com.github.bsideup.jabel.Desugar
    private record Cell(int[] offset, Block block, int meta, ItemStack item) {}

    HologramIsoControllerSite(MinecraftServer server, UUID actor, HologramState display, int[] pivot,
        HologramPreviewPose pose, int[] second) {
        this.server = server;
        this.actor = actor;
        this.second = second.clone();
        require(
            display != null && display.nativeViewport != null
                && display.nativeViewport.placement != null
                && display.cells.size() >= 34
                && display.cells.size() <= 36,
            "Not the bounded native EBF declaration");
        int controllers = 0;
        for (var c : display.cells) {
            if (c.excluded || "minecraft:air".equals(c.wantId)) continue;
            var block = Block.getBlockFromName(c.wantId);
            var item = c.targetStack;
            require(block != null && block != Blocks.air && item != null, "Unpriceable EBF target " + c.index);
            int[] offset = pose.apply(c.dx - pivot[0], c.dy - pivot[1], c.dz - pivot[2]);
            for (int value : offset) require(Math.abs(value) <= 4, "Outside the bounded EBF footprint");
            cells.add(new Cell(offset, block, c.wantMeta, item.copy()));
            if (same(item, ebf)) controllers++;
            var sample = bill.stream()
                .filter(s -> same(s, item))
                .findFirst()
                .orElse(null);
            if (sample == null) {
                sample = item.copy();
                sample.stackSize = 0;
                bill.add(sample);
            }
            sample.stackSize++;
        }
        require(controllers == 1 && cells.size() == 34, "Expected one real EBF and its 33 solid body blocks");
        var occupied = new java.util.HashSet<String>();
        for (int[] anchor : new int[][] { FIRST, second }) for (var c : cells) {
            int[] p = at(anchor, c);
            require(
                p[0] >= 160 && p[0] <= 200
                    && p[2] >= 176
                    && p[2] <= 254
                    && p[1] >= 7
                    && p[1] <= 18
                    && occupied.add(Arrays.toString(p)),
                "Outside the private empty plot or overlapping the other EBF");
        }
    }

    private static boolean same(ItemStack a, ItemStack b) {
        return a != null && b != null && a.isItemEqual(b) && ItemStack.areItemStackTagsEqual(a, b);
    }

    private static int[] at(int[] base, Cell c) {
        return new int[] { base[0] + c.offset[0], base[1] + c.offset[1], base[2] + c.offset[2] };
    }

    private void authority() {
        require(
            "iso-projection".equals(System.getProperty("miaotest.host.profile"))
                && Boolean.getBoolean("miaotest.host.environment")
                && server.isServerRunning()
                && world == server.worldServerForDimension(0)
                && LabWorldPolicy.owns(world)
                && server.getConfigurationManager().playerEntityList.size() == 1
                && server.getConfigurationManager().playerEntityList.contains(player)
                && player.worldObj == world
                && actor.equals(player.getUniqueID())
                && actor.toString()
                    .equals(System.getProperty("miaotest.host.actorUuid"))
                && player.getCommandSenderName()
                    .equals(server.getServerOwner())
                && !player.isDead
                && !player.capabilities.isCreativeMode
                && player.capabilities.allowEdit
                && tool == player.getHeldItem()
                && tool != null
                && tool.getItem() == ProjectorRegistry.projector,
            "Not the original isolated survival host and projector");
    }

    /** Called on the integrated server thread. Save ownership, all sites and all slots are checked before any write. */
    void prepare(int copies) throws Exception {
        require(copies == 1 || copies == 2, "Unexpected number of EBFs");
        world = server.worldServerForDimension(0);
        require(server.getConfigurationManager().playerEntityList.size() == 1, "Expected one host");
        player = (EntityPlayerMP) server.getConfigurationManager().playerEntityList.get(0);
        tool = player.getHeldItem();
        authority();
        var save = world.getSaveHandler()
            .getWorldDirectory()
            .toPath()
            .toRealPath();
        String run = System.getProperty("miaotest.host.runId", "");
        require(
            UUID.fromString(run)
                .toString()
                .equals(run)
                && save.getFileName()
                    .toString()
                    .equals("MiaoHost-" + run)
                && save.equals(
                    Paths.get(System.getProperty("miaotest.host.worldPath"))
                        .toRealPath()),
            "Wrong host save");
        try (var in = Files.newBufferedReader(save.resolve(".miaotest-host-owner.json"), StandardCharsets.UTF_8)) {
            var marker = new JsonParser().parse(in)
                .getAsJsonObject();
            require(
                marker.get("runId")
                    .getAsString()
                    .equals(run)
                    && save.getParent()
                        .equals(
                            Paths.get(
                                marker.get("parent")
                                    .getAsString())
                                .toRealPath()),
                "Wrong owner");
        }
        require(
            HologramMaterials.read(tool).main && HologramMaterials.read(tool).priority == 0,
            "Selected projector must use the existing main inventory first");
        verifyEmpty(FIRST);
        verifyEmpty(second);
        var sources = new HologramMaterials.Context(player, HologramMaterials.read(tool), player.inventory.currentItem);
        for (var sample : bill) require(sources.countLong(sample, 1) == 0, "An existing source owns fixture materials");
        for (var old : player.inventory.mainInventory)
            require(!HologramDecorationVoucher.isVoucher(old), "An existing voucher would change the paid bill");
        int slot = 9;
        for (var sample : bill) for (int left = sample.stackSize * copies; left > 0;) {
            int n = Math.min(left, Math.min(64, sample.getMaxStackSize()));
            while (slot < player.inventory.mainInventory.length && player.inventory.getStackInSlot(slot) != null)
                slot++;
            require(n > 0 && slot < player.inventory.mainInventory.length, "EBF stock does not fit in empty slots");
            ItemStack s = sample.copy();
            s.stackSize = n;
            loan.put(slot++, s);
            left -= n;
        }
        lent = true;
        for (var entry : loan.entrySet()) player.inventory.setInventorySlotContents(
            entry.getKey(),
            entry.getValue()
                .copy());
        sync();
        verifyStock(copies);
    }

    void verifyEmpty(int[] base) {
        authority();
        for (var c : cells) {
            int[] p = at(base, c);
            require(
                world.blockExists(p[0], p[1], p[2]) && world.getBlock(p[0], p[1], p[2]) == Blocks.air
                    && world.getTileEntity(p[0], p[1], p[2]) == null,
                "Build target not loaded air: " + Arrays.toString(p));
        }
    }

    int count(ItemStack[] items, ItemStack sample) {
        int count = 0;
        for (ItemStack item : items) if (same(item, sample)) count += item.stackSize;
        return count;
    }

    boolean inventoryMatches(ItemStack[] items, int copies) {
        for (var sample : bill) if (count(items, sample) != copies * sample.stackSize) return false;
        return true;
    }

    private void verifyStock(int copies) {
        require(
            inventoryMatches(player.inventory.mainInventory, copies),
            "Paid EBF bill differs from actual inventory");
        for (var item : player.inventory.mainInventory)
            require(!HologramDecorationVoucher.isVoucher(item), "Unexpected voucher");
    }

    private boolean matches(World w, int[] p, Cell c) {
        if (!w.blockExists(p[0], p[1], p[2]) || w.getBlock(p[0], p[1], p[2]) != c.block) return false;
        if ("gregtech:gt.blockmachines".equals(Block.blockRegistry.getNameForObject(c.block)))
            return w.getTileEntity(p[0], p[1], p[2]) instanceof BaseMetaTileEntity gt
                && gt.getMetaTileID() == c.item.getItemDamage();
        return w.getBlockMetadata(p[0], p[1], p[2]) == c.meta;
    }

    boolean complete(World w, int[] base) {
        for (var c : cells) if (!matches(w, at(base, c), c)) return false;
        return true;
    }

    JsonObject snapshot(int completed, int supplied) {
        authority();
        require(completed >= 0 && completed <= supplied && supplied <= 2, "Invalid stock witness");
        verifyStock(supplied - completed);
        if (completed >= 1)
            require(complete(world, FIRST), "First EBF including controller does not match server world");
        else verifyEmpty(FIRST);
        if (completed >= 2) require(complete(world, second), "Second EBF does not match server world");
        else verifyEmpty(second);
        JsonObject row = new JsonObject();
        row.addProperty("serverSolidCells", completed * cells.size());
        row.addProperty("controllersInInventory", count(player.inventory.mainInventory, ebf));
        JsonArray materials = new JsonArray();
        for (var sample : bill) {
            JsonObject m = new JsonObject();
            m.addProperty(
                "item",
                net.minecraft.item.Item.itemRegistry.getNameForObject(sample.getItem())
                    .toString());
            m.addProperty("damage", sample.getItemDamage());
            m.addProperty("perEbf", sample.stackSize);
            m.addProperty("inInventory", count(player.inventory.mainInventory, sample));
            materials.add(m);
        }
        row.add("materials", materials);
        return row;
    }

    private void sync() {
        player.inventory.markDirty();
        player.inventoryContainer.detectAndSendChanges();
    }

    void restore(int built) {
        authority();
        require(
            lent && (built == 1 || built == 2) && complete(world, FIRST) && (built == 1 || complete(world, second)),
            "Changed world; leave to owned-save teardown");
        verifyStock(0);
        for (int[] base : built == 1 ? new int[][] { FIRST } : new int[][] { FIRST, second }) for (var c : cells) {
            int[] p = at(base, c);
            require(matches(world, p, c) && world.setBlockToAir(p[0], p[1], p[2]), "Refusing foreign fixture cleanup");
        }
        verifyEmpty(FIRST);
        verifyEmpty(second);
        lent = false;
    }
}
