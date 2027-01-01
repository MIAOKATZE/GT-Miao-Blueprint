// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import static com.miaokatze.gtmb.testutil.SimpleAssert.eq;
import static com.miaokatze.gtmb.testutil.SimpleAssert.that;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.common.items.hologram.ItemDecorationVoucher;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintDefinition;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintEdits;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintMigration;
import com.miaokatze.gtmb.register.DecorationVoucherRegistry;

/** Exercise the same pinned source and player inventory used for a real native placement. */
final class HologramProjectionQuoteRegression {

    private HologramProjectionQuoteRegression() {}

    static void run() throws Exception {
        HologramNativeSavedWorldRegression.withConnectedWorld(3, world -> {
            var previous = DecorationVoucherRegistry.voucher;
            var path = Files.createTempFile("gtmb-projection-quote-", ".gtnb");
            try {
                DecorationVoucherRegistry.voucher = new ItemDecorationVoucher();
                String json = "{\"schema\":2,\"controllerType\":\"area\",\"cells\":["
                    + "{\"x\":0,\"y\":0,\"z\":0,\"block\":\"minecraft:stone\",\"item\":\"minecraft:stone\"},"
                    + "{\"x\":1,\"y\":0,\"z\":0,\"block\":\"minecraft:stone\",\"item\":\"minecraft:stone\"},"
                    + "{\"x\":2,\"y\":0,\"z\":0,\"block\":\"minecraft:wool\",\"item\":\"minecraft:wool\",\"metadata\":14,\"damage\":14},"
                    + "{\"x\":3,\"y\":0,\"z\":0,\"block\":\"minecraft:wool\",\"item\":\"minecraft:wool\",\"metadata\":11,\"damage\":11},"
                    + "{\"x\":4,\"y\":0,\"z\":0,\"block\":\"minecraft:stone\",\"item\":\"minecraft:stone\",\"excluded\":true}]}";
                Files.write(path, NativeBlueprintMigration.convert(json.getBytes(StandardCharsets.UTF_8)).bytes);
                try (var source = NativeBlueprintDefinition.open(path)) {
                    var draft = new HologramNativeBlueprintDraft(new NativeBlueprintEdits(source));
                    check(world, HologramNativeLocalConstruction.preparePinned(draft, () -> true, () -> true));
                }
            } finally {
                DecorationVoucherRegistry.voucher = previous;
                Files.deleteIfExists(path);
            }
        });
    }

    private static void check(HologramNativeSavedWorldRegression.ConnectedWorld world,
        HologramNativeLocalConstruction.Prepared prepared) throws Exception {
        var piece = new HologramDecorMaterials.Cost(new ItemStack(Blocks.stone, 2), new ItemStack(Blocks.wool), 1, 4);
        var ledger = new HologramDecorMaterials.ProjectionLedger();
        eq(1L, ledger.charge(piece, 2), "the first fraction consumes one whole raw block");
        eq(0L, ledger.charge(piece, 6), "the same placement shares its prepaid fraction");
        eq(1L, ledger.charge(piece, 1), "a partially covered stack charges only its unpaid fraction");
        eq(1L, new HologramDecorMaterials.ProjectionLedger().charge(piece, 1), "a new copy starts a fresh ledger");
        var resources = new NBTTagList();
        var power = new NBTTagCompound();
        power.setString("kind", "energy");
        power.setString("missingExact", "18446744073709551616");
        resources.appendTag(power);
        that(HologramProjectionQuote.missing(resources), "large exact EU deficits still prevent a green quote");
        var actor = world.nativeActor();
        actor.getHeldItem()
            .getTagCompound()
            .setString(
                HologramSessionKeys.TOOL_ID,
                UUID.randomUUID()
                    .toString());
        actor.inventory.mainInventory[2] = new ItemStack(DecorationVoucherRegistry.voucher, 2);
        var tool = actor.getHeldItem()
            .copy();
        var workspace = HologramWorkspace.find(actor.getUniqueID());
        var fixture = (HologramPlacementFixtureWorld) actor.worldObj;
        int[] anchor = { 8, 64, 8 };
        world.seedStone(8, 64, 8);
        fixture.seed(10, 64, 8, Blocks.wool, 14);
        fixture.seed(11, 64, 8, Blocks.wool, 14); // Wrong colour for the blue target.
        int[] decorated = { 8, 64, 12 };
        world.seedStone(8, 64, 12);
        fixture.seed(10, 64, 12, Blocks.wool, 14);
        fixture.seed(11, 64, 12, Blocks.wool, 11);
        world.arm();
        long reads = fixture.loadReads + fixture.blockReads + fixture.tileReads;
        var moving = quote(actor, prepared, null, 2, true);
        eq(reads, fixture.loadReads + fixture.blockReads + fixture.tileReads, "moving quote ignores the site");
        eq(0, moving.getInteger("matched"), "no implicit aim");
        eq("red", moving.getString("color"), "a voucher cannot cover the stone deficit");
        checkRow(moving, Blocks.stone, 0, 4, 1);

        var plain = quote(actor, prepared, anchor, 2, false);
        eq(2, plain.getInteger("matched"), "count only the matching stone and red wool");
        eq("orange", plain.getString("color"), "vouchers would cover every remaining shortage");
        checkRow(plain, Blocks.stone, 0, 3, 0);
        checkRow(plain, Blocks.wool, 14, 1, 1);
        checkRow(plain, Blocks.wool, 11, 2, 2);

        var selected = quote(actor, prepared, anchor, 2, true);
        eq("green", selected.getString("color"), "both copies are covered");
        eq(2, selected.getInteger("voucherRequired"), "one voucher per covered build");
        eq(2L, selected.getLong("voucherAvailable"), "only observe the two carried vouchers");
        checkRow(selected, Blocks.stone, 0, 3, 0);
        eq(
            1,
            selected.getTagList("rows", 10)
                .tagCount(),
            "waived items cannot reach AE");

        var partlyBuilt = quote(actor, prepared, decorated, 2, true);
        eq(3, partlyBuilt.getInteger("matched"), "all decorations are present at this site");
        eq(1, partlyBuilt.getInteger("voucherRequired"), "only the second copy needs a voucher");
        checkRow(partlyBuilt, Blocks.stone, 0, 3, 0);

        var larger = quote(actor, prepared, anchor, 3, false);
        checkRow(larger, Blocks.stone, 0, 5, 2);
        eq("red", larger.getString("color"), "a larger batch cannot reuse stock or matching blocks");
        var largest = quote(actor, prepared, anchor, Integer.MAX_VALUE, true);
        checkRow(largest, Blocks.stone, 0, 2L * Integer.MAX_VALUE - 1, 2L * Integer.MAX_VALUE - 4);
        eq(Integer.MAX_VALUE, largest.getInteger("voucherRequired"), "large batches keep a signed count");
        eq(
            1,
            largest.getTagList("rows", 10)
                .tagCount(),
            "a missing voucher does not order waived items");

        fixture.unloaded = true;
        try {
            var partial = quote(actor, prepared, anchor, 2, true);
            eq(4L, partial.getLong("unaccounted"), "unloaded cells only affect the locked copy");
            eq("unknown", partial.getString("color"), "missing observations cannot report all materials present");
            checkRow(partial, Blocks.stone, 0, 2, 0);
        } finally {
            fixture.unloaded = false;
        }
        try {
            quote(actor, prepared.bound(() -> false), anchor, 1, false);
            throw new AssertionError("A retired source cannot publish or order a quote");
        } catch (IOException expected) {
            // No owner may reuse an expired preview.
        }
        eq(3, world.stock(), "stock is never reserved");
        eq(2L, HologramDecorationVoucher.available(actor), "no voucher is spent");
        that(
            world.writes() == 0 && !world.pendingPayment()
                && !HologramConstructionJobs.active(actor)
                && HologramWorkspace.find(actor.getUniqueID()) == workspace
                && ItemStack.areItemStacksEqual(tool, actor.getHeldItem()),
            "quotes cannot create a construction intent");
    }

    private static NBTTagCompound quote(EntityPlayerMP actor, HologramNativeLocalConstruction.Prepared prepared,
        int[] anchor, int copies, boolean voucher) throws Exception {
        var quote = new HologramProjectionQuote(
            actor,
            prepared,
            HologramMaterials.read(actor.getHeldItem()),
            anchor,
            new int[0],
            new int[0],
            copies,
            voucher);
        for (int step = 0; step < 100; step++) if (quote.advance(Long.MAX_VALUE)) return quote.result();
        throw new AssertionError("Projection quote did not finish");
    }

    private static void checkRow(NBTTagCompound quote, Block block, int metadata, long required, long missing) {
        var rows = quote.getTagList("rows", 10);
        for (int i = 0; i < rows.tagCount(); i++) {
            var row = rows.getCompoundTagAt(i);
            ItemStack item = HologramMaterialQuote.readItem(row);
            if (item == null || item.getItem() != Item.getItemFromBlock(block) || item.getItemDamage() != metadata)
                continue;
            that(row.getBoolean("availableKnown"), "server inventory is known");
            eq(required, row.getLong("required"), "subtract the locked site only once");
            eq(missing, row.getLong("missing"), "allocate all available stock only once");
            return;
        }
        throw new AssertionError("Missing material " + block + "@" + metadata);
    }
}
