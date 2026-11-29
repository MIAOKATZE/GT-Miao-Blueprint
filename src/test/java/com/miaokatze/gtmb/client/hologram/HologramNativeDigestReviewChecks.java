// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.miaokatze.gtmb.hologram.HologramNativeMaterialDelta;
import com.miaokatze.gtmb.hologram.HologramNativeTargetPlan;
import com.miaokatze.gtmb.testutil.SimpleAssert;

/** Golden legacy identity through server frozen cells and the explicit client review source. */
final class HologramNativeDigestReviewChecks {

    private HologramNativeDigestReviewChecks() {}

    static void run(Block host, int subtype) throws Exception {
        int controllerId = 236;
        int facing = ExtendedFacing.DEFAULT.ordinal();
        var root = new NBTTagCompound();
        root.setBoolean("localStandardController", true);
        root.setBoolean("nativeTargetReady", true);
        root.setLong("nativeTargetRevision", 7);
        root.setInteger("facing", facing);
        root.setInteger("nativeAction", 1);
        var rows = new NBTTagList();
        var serverCells = new ArrayList<HologramNativeTargetPlan.Cell>();
        ItemStack tagged = new ItemStack(host, 3, subtype);
        var nested = new NBTTagCompound();
        nested.setByte("typed", (byte) 1);
        nested.setString("name", "complete-material");
        var list = new NBTTagList();
        list.appendTag(new net.minecraft.nbt.NBTTagString("first"));
        list.appendTag(new net.minecraft.nbt.NBTTagString("second"));
        nested.setTag("list", list);
        nested.setByteArray("bytes", new byte[] { 3, -2, 7 });
        tagged.setTagCompound(nested);
        // Intentionally shuffled, with negative coordinates and equal x/different y/z.
        int[][] positions = { { 2, 0, -3 }, { -1, 2, 0 }, { -1, -2, 4 }, { -1, -2, -4 }, { 3, -3, -5 }, { 3, -3, 5 } };
        for (int i = 0; i < positions.length; i++) {
            var at = positions[i];
            ItemStack stack = i == 3 ? null : tagged.copy();
            if (i == 1) stack.stackSize = 1;
            if (i == 2) stack.getTagCompound()
                .setInteger("typed", 1);
            if (i == 4) stack.setTagCompound(null);
            if (i == 5) stack.setTagCompound(new NBTTagCompound());
            NBTTagCompound display = i == 0 ? null : new NBTTagCompound();
            if (i == 2) {
                display.setInteger("texturePage", 3);
                display.setInteger("textureIndex", 141);
                display.setInteger("color", 7);
            }
            var cell = new HologramNativeTargetPlan.Cell(
                at[0],
                at[1],
                at[2],
                host,
                i,
                stack,
                i,
                display,
                null,
                null,
                null,
                i == 3);
            serverCells.add(cell);
            rows.appendTag(row(cell, false));
        }
        var anchor = new HologramNativeTargetPlan.Cell(
            0,
            0,
            0,
            host,
            0,
            new ItemStack(host, 1, controllerId),
            2,
            null,
            null,
            null,
            null,
            false);
        rows.appendTag(row(anchor, true));
        root.setTag("cells", rows);
        String expected = legacy(controllerId, facing, serverCells);
        var factory = HologramNativeTargetPlan.class
            .getDeclaredMethod("fromSite", int.class, ExtendedFacing.class, List.class, NBTTagCompound.class);
        factory.setAccessible(true);
        try (var server = (HologramNativeTargetPlan) factory
            .invoke(null, controllerId, ExtendedFacing.DEFAULT, serverCells, new NBTTagCompound())) {
            SimpleAssert.that(server.advance(Long.MAX_VALUE), "independent server canonical digest completes");
            SimpleAssert.eq(expected, server.targetDigest(), "shared helper preserves legacy SHA/NBT semantics");
        }
        try (var geometry = (HologramNativeTargetPlan) factory
            .invoke(null, controllerId, ExtendedFacing.DEFAULT, serverCells, new NBTTagCompound())) {
            SimpleAssert.that(
                geometry.advanceGeometry(Long.MAX_VALUE) && geometry.complete(),
                "complete preview geometry does not wait for identity");
            SimpleAssert.eq(null, geometry.targetDigest(), "preview never invents a digest");
            var sorted = HologramNativeTargetPlan.class.getDeclaredField("digestCells");
            sorted.setAccessible(true);
            SimpleAssert.that(
                ((java.util.Map<?, ?>) sorted.get(geometry)).isEmpty(),
                "preview never prepares the full canonical ordering index");
        }
        var state = new HologramState(root);
        var review = new HologramNativeTargetReview(state, new NBTTagCompound());
        SimpleAssert.that(
            !review.ready() && review.targetDigest()
                .isEmpty(),
            "constructor does no complete-target work");
        review.advance(Long.MAX_VALUE, 1);
        SimpleAssert.that(!review.ready(), "one cell budget cannot finish the whole review");
        for (int i = 0; i < 32 && !review.ready(); i++) review.advance(Long.MAX_VALUE, 1);
        SimpleAssert.that(review.ready(), "bounded canonical/material preparation eventually completes");
        SimpleAssert.eq(
            expected,
            review.targetDigest(),
            "client keeps x/y/z order, Count, full nested NBT/types, display null/empty, facing and required air");
        SimpleAssert.that(
            state.data.getString("nativeTargetDigest")
                .isEmpty(),
            "preparation cannot mutate frozen source metadata or invalidate geometry");
        var outside = new HologramNativeTargetPlan.Cell(
            19,
            -3,
            2,
            host,
            0,
            new ItemStack(host, 1, subtype),
            -1,
            null,
            null,
            null,
            null,
            false);
        var oldRows = new NBTTagList();
        var old = row(outside, false);
        old.setTag(
            "actualStack",
            outside.material()
                .writeToNBT(new NBTTagCompound()));
        oldRows.appendTag(old);
        var oldRoot = (NBTTagCompound) root.copy();
        oldRoot.setTag("cells", oldRows);
        var installed = new HologramState(oldRoot);
        var shrinking = new HologramState(root);
        var installedField = HologramState.class.getDeclaredField("installedSite");
        installedField.setAccessible(true);
        installedField.set(shrinking, installed);
        var shrinkingQuote = new HologramNativeTargetReview(shrinking, new NBTTagCompound());
        shrinkingQuote.advance(Long.MAX_VALUE, 1);
        SimpleAssert.that(!shrinkingQuote.ready(), "old-only recovery also obeys the explicit per-cell review budget");
        shrinkingQuote.advance(Long.MAX_VALUE, Integer.MAX_VALUE);
        SimpleAssert.eq(1, shrinkingQuote.removals, "shrinking target includes proved old-only removal/recovery");
        SimpleAssert
            .eq(expected, shrinkingQuote.targetDigest(), "old-only actual footprint never enters desired digest");
        boolean recovered = false;
        var costs = shrinkingQuote.theory.getTagList("rows", 10);
        for (int i = 0; i < costs.tagCount(); i++) if (costs.getCompoundTagAt(i)
            .getString("hatchChange")
            .contains("1")) recovered = true;
        SimpleAssert.that(recovered, "old-only material recovery remains explicitly pending server world verification");
        var withoutProof = new HologramNativeTargetReview(new HologramState(root), new NBTTagCompound());
        withoutProof.advance(Long.MAX_VALUE, Integer.MAX_VALUE);
        SimpleAssert
            .eq(0, withoutProof.removals, "without a frozen installed source the review never guesses old scope");
        var captured = new ArrayList<com.miaokatze.gtmb.hologram.HologramControllerTarget.Cell>();
        for (var cell : serverCells) captured.add(controller(cell, false));
        captured.add(controller(anchor, true));
        var metadata = (NBTTagCompound) root.copy();
        metadata.removeTag("cells");
        var materials = new HologramNativeMaterialDelta.Builder();
        captured.forEach(materials::add);
        var preparation = new HologramState.Preparation(
            new com.miaokatze.gtmb.hologram.HologramControllerTarget.Projection(
                metadata, captured, null, null, materials.seal()));
        while (!preparation.step(2, Long.MAX_VALUE)) {}
        var compactState = preparation.result();
        SimpleAssert.that(
            compactState.compactViewport != null && compactState.localMaterialIndex == null,
            "first native source publication has no whole material preparation barrier");
        var compactReview = new HologramNativeTargetReview(compactState, new NBTTagCompound());
        compactReview.advance(Long.MAX_VALUE, 2);
        SimpleAssert.that(
            compactReview.materialsReady() && !compactReview.ready(),
            "collected material counts are ready by kind while canonical identity remains independently bounded");
        compactReview.advance(Long.MAX_VALUE, Integer.MAX_VALUE);
        SimpleAssert.eq(
            expected,
            compactReview.targetDigest(),
            "compact local-controller source retains exact legacy required-air/display/material identity");
        var cancelled = new HologramNativeTargetReview(state, new NBTTagCompound());
        cancelled.advance(Long.MAX_VALUE, 1);
        cancelled.close();
        cancelled.advance(Long.MAX_VALUE, Integer.MAX_VALUE);
        SimpleAssert.that(
            !cancelled.ready() && cancelled.targetDigest()
                .isEmpty(),
            "cancelled work cannot publish a stale digest");
    }

    private static com.miaokatze.gtmb.hologram.HologramControllerTarget.Cell controller(
        HologramNativeTargetPlan.Cell cell, boolean anchor) {
        return new com.miaokatze.gtmb.hologram.HologramControllerTarget.Cell(
            cell.dx(),
            cell.dy(),
            cell.dz(),
            cell.dx(),
            cell.dy(),
            cell.dz(),
            Block.blockRegistry.getNameForObject(cell.block()),
            Block.blockRegistry.getNameForObject(cell.block()),
            cell.metadata(),
            cell.metadata(),
            cell.block(),
            cell.block(),
            cell.material(),
            cell.material(),
            cell.display(),
            cell.display(),
            anchor,
            false,
            false,
            "satisfied",
            "block",
            "",
            "block",
            "",
            cell.facing(),
            cell.facing(),
            null,
            null,
            0,
            false,
            cell.requiredAir() ? com.miaokatze.gtmb.hologram.HologramControllerTarget.TargetKind.REQUIRED_AIR
                : com.miaokatze.gtmb.hologram.HologramControllerTarget.TargetKind.MATERIAL);
    }

    private static NBTTagCompound row(HologramNativeTargetPlan.Cell cell, boolean anchor) {
        var row = new NBTTagCompound();
        row.setInteger("dx", cell.dx());
        row.setInteger("dy", cell.dy());
        row.setInteger("dz", cell.dz());
        row.setInteger("x", cell.dx());
        row.setInteger("y", cell.dy());
        row.setInteger("z", cell.dz());
        row.setString("id", Block.blockRegistry.getNameForObject(cell.block()));
        row.setString("wantId", Block.blockRegistry.getNameForObject(cell.block()));
        row.setInteger("meta", cell.metadata());
        row.setInteger("wantMeta", cell.metadata());
        row.setInteger("targetFacing", cell.facing());
        row.setInteger("actualFacing", cell.facing());
        row.setBoolean("anchor", anchor);
        row.setBoolean("nativeRequiredAir", cell.requiredAir());
        if (cell.material() != null) row.setTag(
            "targetStack",
            cell.material()
                .writeToNBT(new NBTTagCompound()));
        if (cell.display() != null) row.setTag(
            "targetDisplay",
            cell.display()
                .copy());
        return row;
    }

    /** Frozen copy of the pre-change algorithm, intentionally independent of the production helper. */
    private static String legacy(int id, int facing, List<HologramNativeTargetPlan.Cell> input) throws Exception {
        var cells = new ArrayList<>(input);
        cells.sort(
            java.util.Comparator.comparingInt(HologramNativeTargetPlan.Cell::dx)
                .thenComparingInt(HologramNativeTargetPlan.Cell::dy)
                .thenComparingInt(HologramNativeTargetPlan.Cell::dz));
        var digest = java.security.MessageDigest.getInstance("SHA-256");
        digest.update((id + ":" + facing + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        for (var cell : cells) {
            String value = cell.dx() + ","
                + cell.dy()
                + ","
                + cell.dz()
                + "|"
                + Block.blockRegistry.getNameForObject(cell.block())
                + "|"
                + cell.metadata()
                + "|"
                + (cell.material() == null ? "air"
                    : canonical(
                        cell.material()
                            .writeToNBT(new NBTTagCompound())))
                + "|"
                + cell.facing()
                + "|"
                + cell.requiredAir();
            if (cell.display() != null)
                for (String key : new String[] { "texturePage", "textureIndex", "color" }) value += "|" + key
                    + "="
                    + cell.display()
                        .getInteger(key);
            digest.update((value + "\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest()) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return hex.toString();
    }

    private static String canonical(NBTBase tag) throws Exception {
        if (tag instanceof NBTTagCompound compound) {
            var keys = new ArrayList<String>();
            for (Object key : compound.func_150296_c()) keys.add((String) key);
            Collections.sort(keys);
            String value = "{";
            for (String key : keys) value += key.length() + ":" + key + "=" + canonical(compound.getTag(key)) + ";";
            return value + "}";
        }
        if (tag instanceof NBTTagList list) {
            var field = cpw.mods.fml.relauncher.ReflectionHelper
                .findField(NBTTagList.class, "tagList", "field_74747_a");
            String value = "[";
            for (Object entry : (List<?>) field.get(list)) value += canonical((NBTBase) entry) + ";";
            return value + "]";
        }
        return tag.getId() + ":" + tag;
    }
}
