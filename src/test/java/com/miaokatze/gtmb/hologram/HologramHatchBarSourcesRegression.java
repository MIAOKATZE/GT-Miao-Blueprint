// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.hologram;

import static com.miaokatze.gtmb.testutil.SimpleAssert.eq;
import static com.miaokatze.gtmb.testutil.SimpleAssert.that;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;

import appeng.api.config.Actionable;
import appeng.api.networking.security.PlayerSource;
import appeng.api.storage.data.IAEItemStack;

/** Stock-only lookup against the native actor, real carried terminal registry and a detached AE monitor. */
public final class HologramHatchBarSourcesRegression {

    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(HologramHatchBarSourcesRegression.class, args)) return;
        HologramNativeSavedWorldRegression.withConnectedWorld(6, world -> {
            EntityPlayerMP player = world.nativeActor();
            ItemStack stone = new ItemStack(Blocks.stone);
            ItemStack tagged = stone.copy();
            tagged.setTagCompound(TestSupport.nbtString("variant", "tagged"));
            NBTTagList requested = new NBTTagList();
            requested.appendTag(HologramMaterialQuote.itemRow(stone, 1, 0));
            requested.appendTag(HologramMaterialQuote.itemRow(tagged, 1, 0));
            NBTTagList identities = HologramMaterialStockWire.requestedItems(requested);
            boolean[] permission = { true };
            int[] reads = { 0 };
            long[] units = { 9 };
            try (HologramProjectedMeFixture me = new HologramProjectedMeFixture(
                player,
                () -> permission[0],
                (p, m, a) -> {
                    eq("extractItems", m.getName(), "no enumeration of the AE monitor");
                    eq(Actionable.SIMULATE, a[1], "never spends from this monitor");
                    that(
                        permission[0] && a[2] instanceof PlayerSource && ((PlayerSource) a[2]).player == player,
                        "only a permitted actor may query its bound monitor");
                    IAEItemStack sample = (IAEItemStack) a[0];
                    that(
                        sample.getItemStack()
                            .isItemEqual(stone),
                        "only requested identities queried");
                    reads[0]++;
                    if (sample.getItemStack()
                        .hasTagCompound()) return null;
                    return sample.copy()
                        .setStackSize(Math.min(units[0], sample.getStackSize()));
                })) {
                HologramMaterials.Settings sources = new HologramMaterials.Settings();
                sources.containers = false;
                NBTTagList legacy = quote(player, sources, identities, false);
                int oldReads = reads[0];
                NBTTagList enhanced = quote(player, sources, identities, true);
                eq(oldReads, reads[0] - oldReads, "identical AE simulation count with and without breakdown");
                that(
                    oldReads > 0 && !legacy.getCompoundTagAt(0)
                        .hasKey("stockSources"),
                    "plain quote contract");
                NBTTagCompound row = enhanced.getCompoundTagAt(0);
                NBTTagCompound details = row.getCompoundTag("stockSources");
                eq(
                    legacy.getCompoundTagAt(0)
                        .getLong("available"),
                    row.getLong("available"),
                    "same aggregate");
                eq(15L, row.getLong("available"), "six carried plus nine authorized ME");
                that(
                    details.getLong("main") == 6 && details.getLong("ae") == 9
                        && details.getBoolean("aeAccessible")
                        && !details.hasKey("containers")
                        && !details.hasKey("prepaid"),
                    "only counted sources reported");
                NBTTagCompound zero = enhanced.getCompoundTagAt(1)
                    .getCompoundTag("stockSources");
                that(
                    zero.hasKey("main", 4) && zero.getLong("main") == 0
                        && zero.hasKey("ae", 4)
                        && zero.getLong("ae") == 0
                        && zero.getBoolean("aeAccessible"),
                    "exact tagged sample: known zero");
                units[0] = 3_000_000_000L;
                NBTTagCompound largeMe = quote(player, sources, identities, true).getCompoundTagAt(0);
                eq(3_000_000_006L, largeMe.getLong("available"), "native long stock not truncated to int");
                eq(
                    units[0],
                    largeMe.getCompoundTag("stockSources")
                        .getLong("ae"),
                    "64-bit AE contribution");
                int beforeDenied = reads[0];
                permission[0] = false;
                unavailable(quote(player, sources, identities, true).getCompoundTagAt(0), "denied extraction");
                permission[0] = true;
                player.inventory.mainInventory[2] = null;
                unavailable(quote(player, sources, identities, true).getCompoundTagAt(0), "terminal disconnected");
                eq(beforeDenied, reads[0], "denied/disconnected monitor was never queried");
                sources.me = false;
                NBTTagCompound disabled = quote(player, sources, identities, true).getCompoundTagAt(0)
                    .getCompoundTag("stockSources");
                that(!disabled.hasKey("aeAccessible") && !disabled.hasKey("ae"), "disabled source not queried");
                NBTTagList large = new NBTTagList();
                for (int i = 0; i <= HologramMaterialStockWire.MAX_SOURCE_ROWS; i++) {
                    tagged.getTagCompound()
                        .setInteger("sequence", i);
                    large.appendTag(HologramMaterialQuote.itemRow(tagged, 1, 0));
                }
                sources.main = false;
                NBTTagList wide = quote(player, sources, HologramMaterialStockWire.requestedItems(large), true);
                that(
                    wide.tagCount() == 37 && wide.getCompoundTagAt(0)
                        .getBoolean("availableKnown")
                        && !wide.getCompoundTagAt(36)
                            .hasKey("stockSources"),
                    "larger ordinary bill keeps legacy reply size");
                that(
                    world.stock() == 6 && world.writes() == 0 && !world.pendingPayment() && me.modulates == 0,
                    "no deduction, order, world write or payment");
                System.out.println(
                    "PASS main 6 + AE 9 = 15; 64-bit AE 3000000000; exact tagged zero; "
                        + "denied/disconnected zero reads; disabled unknown; same AE simulations ("
                        + oldReads
                        + "); no mutations.");
            }
        });
    }

    private static NBTTagList quote(EntityPlayerMP player, HologramMaterials.Settings settings, NBTTagList identities,
        boolean breakdown) {
        return HologramMaterialStockWire
            .quoteItems(identities, new HologramMaterials.Context(player, settings), breakdown);
    }

    private static void unavailable(NBTTagCompound row, String condition) {
        NBTTagCompound detail = row.getCompoundTag("stockSources");
        that(
            row.getLong("available") == 6 && detail.getLong("main") == 6
                && detail.hasKey("aeAccessible", 1)
                && !detail.getBoolean("aeAccessible")
                && !detail.hasKey("ae"),
            condition + ": local retained, AE unknown");
    }
}
