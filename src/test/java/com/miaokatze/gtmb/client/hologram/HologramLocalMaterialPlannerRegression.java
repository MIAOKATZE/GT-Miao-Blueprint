// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.hologram.HologramControllerMaterialCounts;
import com.miaokatze.gtmb.hologram.HologramControllerTarget;
import com.miaokatze.gtmb.testutil.SimpleAssert;

public final class HologramLocalMaterialPlannerRegression {

    private HologramLocalMaterialPlannerRegression() {}

    public static void run() {
        NBTTagCompound voucherRow = new NBTTagCompound();
        voucherRow.setLong("required", 9);
        SimpleAssert
            .that(!HologramMaterialConfirmationDialog.voucherEligible(voucherRow), "No unsupported voucher badge");
        voucherRow.setLong("voucherWaivable", 4);
        SimpleAssert.that(
            HologramMaterialConfirmationDialog.voucherEligible(voucherRow) && voucherRow.getLong("required") == 9,
            "Unselected voucher advertises eligibility without discounting stock");
        capturedNativeMaterials();
        privateCompactPricing();
        mixedSourceShortfall();
        HologramState repeated = state(123_369, 0);
        NBTTagCompound config = configuration();
        HologramLocalMaterialReview review = new HologramLocalMaterialReview(repeated, config);
        ItemStack[] stock = { new ItemStack(Blocks.stone, 3), new ItemStack(Blocks.stone, 7) };
        SimpleAssert.that(review.ready(), "opening a whole native review reads the already finalized groups");
        reviews(review, stock, 0, 64);
        SimpleAssert.that(
            review.ready() && review.visible()
                .getTagList("rows", 10)
                .tagCount() == 1,
            "the normal target collection produces one exact grouped material row");
        HologramSelection selected = new HologramSelection();
        selected.bindMaterials(repeated);
        selected.click(1, false);
        selected.click(2, true);
        SimpleAssert.that(
            selected.materialResult(repeated) == null && repeated.localMaterialIndex == null,
            "coordinate selection does not reintroduce eager whole-target material pricing");
        var blueprintFlags = new NBTTagCompound();
        blueprintFlags.setBoolean("localStandardController", false);
        HologramState blueprint = repeated.withMetadata(blueprintFlags);
        var selectedConfig = configuration();
        selectedConfig.setInteger("scope", 2);
        selectedConfig.setIntArray("selectedIndices", new int[] { 1, 2 });
        var selectedQuote = new HologramLocalMaterialReview(blueprint, selectedConfig, selected);
        SimpleAssert.that(!selectedQuote.ready(), "compact selection quote starts without synchronous pricing");
        reviews(selectedQuote, stock, 0, 20);
        SimpleAssert.eq(
            "2",
            HologramMaterialReview.amount(
                selectedQuote.visible()
                    .getTagList("rows", 10)
                    .getCompoundTagAt(0),
                "required"),
            "explicit selected compact quote includes exactly its frozen ordinals");
        selected.click(1, true);
        SimpleAssert.that(selected.contains(2) && !selected.contains(1), "deselection retires only its coordinate");
        selected.clear();
        SimpleAssert.eq(0, selected.size(), "clearing selection changes no frozen quote or whole target");
        SimpleAssert.eq(
            "2",
            HologramMaterialReview.amount(
                selectedQuote.visible()
                    .getTagList("rows", 10)
                    .getCompoundTagAt(0),
                "required"),
            "later visual selection cannot silently shrink the open frozen quote");
        selectedQuote.close();
        reviews(review, stock, 0, 20);
        NBTTagCompound row = review.visible()
            .getTagList("rows", 10)
            .getCompoundTagAt(0);
        SimpleAssert.that(
            review.ready() && "123369".equals(HologramMaterialReview.amount(row, "required"))
                && row.getBoolean("availableKnown")
                && row.getLong("available") == 7
                && "123362".equals(row.getString("missingExact")),
            "repeated exact stack totals and protected slot");

        HologramLocalMaterialReview cancelled = new HologramLocalMaterialReview(repeated, config);
        NBTTagCompound pending = new NBTTagCompound();
        pending.setBoolean("capturePending", true);
        pending.setBoolean("nativeTargetReady", false);
        HologramState recapturing = repeated.withMetadata(pending);
        SimpleAssert.that(
            recapturing.cells == repeated.cells && !cancelled.current(recapturing, 0),
            "a recapture shell with the same geometry immediately retires the old material scope");
        pending.setBoolean("capturePending", false);
        pending.setString("generation", "another-local-capture");
        SimpleAssert.that(
            !cancelled.current(repeated.withMetadata(pending), 0),
            "identical visible rows do not authorize a different local capture generation");
        cancelled.close();
        cancelled.tick(stock, 0);
        SimpleAssert.that(!cancelled.ready(), "retired review cannot publish or regain readiness");

        for (int style = 1; style <= 2; style++) {
            HologramLocalMaterialReview mixed = new HologramLocalMaterialReview(state(129, style), config);
            reviews(mixed, stock, 0, 20);
            var rows = mixed.visible()
                .getTagList("rows", 10);
            SimpleAssert.that(
                mixed.ready() && rows.tagCount() >= 2
                    && !mixed.visible()
                        .getBoolean("complete"),
                "mixed material/metadata and tagged-device paths remain descriptive, never authoritative");
            for (int i = 0; i < rows.tagCount(); i++) {
                NBTTagCompound candidate = rows.getCompoundTagAt(i);
                ItemStack exact = com.miaokatze.gtmb.hologram.HologramMaterialQuote.readItem(candidate);
                if (exact != null && exact.hasTagCompound()) SimpleAssert.that(
                    !candidate.getBoolean("availableKnown") || candidate.getLong("available") == 0,
                    "an untagged backpack stack cannot be counted as exact tagged stock");
            }
            mixed.close();
            mixed.refresh(stock, 0);
            mixed.tick(stock, 0);
            SimpleAssert.that(!mixed.current(repeated, 0), "a closed pane cannot regain ownership");
        }
    }

    private static void mixedSourceShortfall() {
        NBTTagCompound config = configuration();
        config.setBoolean("materialMe", true);
        HologramLocalMaterialReview review = new HologramLocalMaterialReview(state(2, 0), config);
        HologramMaterialReview model = new HologramMaterialReview();
        String unknown = HologramUiText.projectorOr("native.ui.unknown", "未知");
        ItemStack[] backpack = { new ItemStack(Blocks.stone, 32), new ItemStack(Blocks.stone, 2), null };

        review.refresh(backpack, 0);
        model.updateLocal(review.visible());
        SimpleAssert.eq("2", model.row(0).required, "mixed-source review requires two items");
        SimpleAssert.eq(unknown, model.row(0).available, "complete stock waits for the other sources");
        SimpleAssert.eq("0", model.row(0).missing, "known backpack stock covers the demand");

        backpack[2] = new ItemStack(Blocks.dirt);
        review.refresh(backpack, 0);
        review.refreshSources();
        model.updateLocal(review.visible());
        SimpleAssert.eq("0", model.row(0).missing, "refreshes retain the exact covered shortfall");

        backpack[1].stackSize = 1;
        review.refresh(backpack, 0);
        model.updateLocal(review.visible());
        SimpleAssert.eq(unknown, model.row(0).missing, "a real deficit waits for the other sources");

        review.refresh(null, 0);
        model.updateLocal(review.visible());
        SimpleAssert.eq(unknown, model.row(0).available, "unobserved inventory stays unknown");
        SimpleAssert.eq(unknown, model.row(0).missing, "unobserved inventory cannot prove coverage");
        review.close();
    }

    private static void capturedNativeMaterials() {
        HologramState geometry = state(6, 2, true);
        HologramLocalMaterialReview captured = new HologramLocalMaterialReview(geometry, configuration(), null, true);
        captured.advance(Long.MAX_VALUE, Integer.MAX_VALUE);
        captured.tick(new ItemStack[] { new ItemStack(Blocks.chest, 40), new ItemStack(Blocks.chest, 2) }, 0);
        NBTTagList rows = captured.visible()
            .getTagList("rows", 10);
        boolean chest = false;
        for (int i = 0; i < rows.tagCount(); i++) {
            NBTTagCompound row = rows.getCompoundTagAt(i);
            ItemStack item = com.miaokatze.gtmb.hologram.HologramMaterialQuote.readItem(row);
            if (item == null || item.getItem() != net.minecraft.item.Item.getItemFromBlock(Blocks.chest)) continue;
            chest = row.getBoolean("availableKnown") && row.getLong("available") == 2
                && "3".equals(HologramMaterialReview.amount(row, "required"))
                && "1".equals(row.getString("missingExact"));
        }
        SimpleAssert.that(
            captured.ready() && captured.current(geometry, 0)
                && chest
                && !captured.visible()
                    .getBoolean("complete"),
            "opening before candidate browsing uses the same exact material rows, not a separate summary");
        NBTTagCompound ready = new NBTTagCompound();
        ready.setBoolean("capturePending", false);
        ready.setBoolean("projectionDataComplete", true);
        HologramState settled = geometry.withMetadata(ready);
        SimpleAssert.that(
            captured.current(settled, 0) && geometry.localMaterialIndex == settled.localMaterialIndex,
            "unchanged geometry metadata retains the same ledger and pane");
        NBTTagCompound stale = new NBTTagCompound();
        stale.setString("generation", "other-capture");
        SimpleAssert.that(
            !captured.current(settled.withMetadata(stale), 0) && captured.current(settled, 1),
            "another controller generation retires the pane while a visual layer change leaves its full target intact");

        NBTTagCompound change = settled.cells.get(0)
            .tag();
        change.setString("wantId", "minecraft:stone");
        change.setTag("targetStack", new ItemStack(Blocks.stone).writeToNBT(new NBTTagCompound()));
        change.setInteger("index", 0);
        NBTTagList edits = new NBTTagList();
        edits.appendTag(change);
        NBTTagCompound patch = new NBTTagCompound();
        patch.setBoolean("partial", true);
        patch.setString("session", settled.session);
        patch.setString("generation", settled.data.getString("generation"));
        patch.setInteger("cellCount", settled.cells.size());
        patch.setLong("baseRevision", 1);
        patch.setLong("planRevision", 2);
        patch.setTag("cells", edits);
        HologramState edited = HologramState.apply(settled, patch);
        var tally = edited.controllerMaterialCounts;
        SimpleAssert.that(
            !captured.current(edited, 0) && tally.total() == 6
                && tally.unlisted() == 3
                && tally.rows()
                    .get(0)
                    .cells() == 2
                && tally.rows()
                    .get(1)
                    .cells() == 1
                && "minecraft:stone".equals(
                    tally.rows()
                        .get(1)
                        .identity()
                        .registry()),
            "point target replacement uses exactly one decrement/increment and retires the older pane");
        NBTTagCompound recapture = new NBTTagCompound();
        recapture.setBoolean("capturePending", true);
        SimpleAssert.that(
            edited.withMetadata(recapture).controllerMaterialCounts == null,
            "a recapture shell cannot serve the old geometry's list");
    }

    private static void privateCompactPricing() {
        try {
            var tile = new NBTTagCompound();
            tile.setString("id", "Chest");
            var inventory = new NBTTagList();
            var stored = new ItemStack(Blocks.dirt, 3).writeToNBT(new NBTTagCompound());
            stored.setByte("Slot", (byte) 0);
            inventory.appendTag(stored);
            tile.setTag("Items", inventory);
            var cell = new com.google.gson.JsonObject();
            cell.addProperty("x", 0);
            cell.addProperty("y", 0);
            cell.addProperty("z", 0);
            cell.addProperty("block", "minecraft:chest");
            cell.addProperty("item", "minecraft:chest");
            cell.addProperty("count", 1);
            var encode = com.miaokatze.gtmb.hologram.HologramBlueprintNbt.class
                .getDeclaredMethod("encodeCanonical", NBTTagCompound.class);
            encode.setAccessible(true);
            cell.addProperty("tileNbt", (String) encode.invoke(null, tile));
            var cells = new com.google.gson.JsonArray();
            cells.add(cell);
            var blueprint = new com.google.gson.JsonObject();
            blueprint.addProperty("schema", 2);
            blueprint.add("cells", cells);
            var json = new com.google.gson.JsonObject();
            json.addProperty("schema", 2);
            json.add("blueprint", blueprint);
            byte[] packed = com.miaokatze.gtmb.hologram.HologramBlueprintCompactCodec.recompress(
                json.toString()
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8),
                com.miaokatze.gtmb.hologram.HologramBlueprintArtifact.MAX_JSON_BYTES);
            var editor = com.miaokatze.gtmb.hologram.HologramLocalBlueprintDocument
                .openForEditor(packed, "", () -> true)
                .editor();
            var preparation = new HologramState.Preparation(
                editor.metadata(),
                true,
                new HologramBlueprintPreview.CompactCells(editor));
            while (!preparation.step(2, Long.MAX_VALUE)) {}
            var source = preparation.result();
            SimpleAssert.that(source.localMaterialIndex == null, "private compact source has no eager pricing index");
            int materialized = source.compactViewport.materializedCells();
            var quote = new HologramLocalMaterialReview(source, configuration());
            SimpleAssert.that(!quote.ready(), "private compact quote starts only on explicit review");
            reviews(quote, null, -1, 20);
            boolean shell = false, payload = false;
            var rows = quote.visible()
                .getTagList("rows", 10);
            for (int i = 0; i < rows.tagCount(); i++) {
                var row = rows.getCompoundTagAt(i);
                ItemStack item = com.miaokatze.gtmb.hologram.HologramMaterialQuote.readItem(row);
                if (item == null) continue;
                if (item.getItem() == net.minecraft.item.Item.getItemFromBlock(Blocks.chest))
                    shell = "1".equals(HologramMaterialReview.amount(row, "required"));
                if (item.getItem() == net.minecraft.item.Item.getItemFromBlock(Blocks.dirt))
                    payload = "3".equals(HologramMaterialReview.amount(row, "required"));
            }
            SimpleAssert.that(
                quote.ready() && shell && payload,
                "explicit compact review prices origin cell and complete private inventory, not sanitized appearance");
            SimpleAssert.eq(
                materialized,
                source.compactViewport.materializedCells(),
                "compact whole-source pricing consumes the descriptor counts, without materializing a positional cell");
            quote.close();
            var reused = new HologramLocalMaterialReview(source, configuration());
            reviews(reused, null, -1, 20);
            SimpleAssert.that(
                reused.ready() && reused.current(source, 0),
                "reopening the compact inspector uses the same immutable descriptor counts");
            var excluded = source.cells.get(0)
                .tag();
            excluded.setInteger("index", 0);
            excluded.setBoolean("excluded", true);
            var editedRows = new NBTTagList();
            editedRows.appendTag(excluded);
            var edit = new NBTTagCompound();
            edit.setTag("cells", editedRows);
            var editedQuote = new HologramLocalMaterialReview(source.withMetadata(edit), configuration());
            reviews(editedQuote, null, -1, 20);
            SimpleAssert.that(
                editedQuote.ready() && editedQuote.visible()
                    .getTagList("rows", 10)
                    .tagCount() == 0,
                "the legacy editor subtracts the excluded replacement from the original descriptor totals");
            var changed = new NBTTagCompound();
            changed.setLong("planRevision", source.data.getLong("planRevision") + 1);
            SimpleAssert
                .that(!reused.current(source.withMetadata(changed), 0), "new revision retires private compact quote");
            var cancelled = new HologramLocalMaterialReview(source, configuration());
            cancelled.advance(Long.MAX_VALUE, 1);
            cancelled.close();
            cancelled.advance(Long.MAX_VALUE, Integer.MAX_VALUE);
            SimpleAssert.that(!cancelled.ready(), "cancelled compact preparation cannot publish its estimate");
            var policies = new NBTTagCompound();
            policies.setBoolean("retainNbt", false);
            var selective = new HologramLocalMaterialReview(source.withMetadata(policies), configuration());
            reviews(selective, null, -1, 20);
            SimpleAssert.that(
                selective.ready() && selective.visible()
                    .getInteger("unaccounted") == 1,
                "selective private NBT policies remain explicitly unaccounted until server placement review");
        } catch (java.io.IOException | ReflectiveOperationException failure) {
            throw new AssertionError("private compact material source", failure);
        }
    }

    static int reviews(HologramLocalMaterialReview review, ItemStack[] stock, int slot, int limit) {
        int ticks = 0;
        review.tick(stock, slot);
        while (!review.ready() && ticks < limit) {
            review.advance(Long.MAX_VALUE, 8192);
            review.tick(stock, slot);
            ticks++;
        }
        return ticks;
    }

    static NBTTagCompound configuration() {
        NBTTagCompound config = new NBTTagCompound();
        config.setBoolean("materialMain", true);
        config.setBoolean("materialContainers", false);
        config.setBoolean("materialMe", false);
        return config;
    }

    static HologramState state(int count, int style) {
        return state(count, style, false);
    }

    static HologramState state(int count, int style, boolean captureCounts) {
        HologramControllerMaterialCounts.Builder tally = captureCounts ? new HologramControllerMaterialCounts.Builder()
            : null;
        var nativeMaterials = new com.miaokatze.gtmb.hologram.HologramNativeMaterialDelta.Builder();
        List<HologramControllerTarget.Cell> cells = new ArrayList<>(count);
        Block[] blocks = { Blocks.stone, Blocks.wool, Blocks.stained_glass, Blocks.chest };
        String[] ids = { "minecraft:stone", "minecraft:wool", "minecraft:stained_glass", "minecraft:chest" };
        NBTTagCompound metadata = new NBTTagCompound();
        metadata.setString("session", "controlled-local-material-planner");
        metadata.setBoolean("localStandardController", true);
        metadata.setLong("nativeTargetRevision", 1);
        metadata.setBoolean("nativeTargetReady", true);
        metadata.setLong("planRevision", 1);
        metadata.setBoolean("capturePending", captureCounts);
        metadata.setString("generation", "local-capture-one");
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("display", "owned sample retaining NBT");
        ItemStack[][] items = new ItemStack[blocks.length][16];
        for (int row = 0; row < items.length; row++)
            for (int damage = 0; damage < 16; damage++) items[row][damage] = new ItemStack(blocks[row], 1, damage);
        for (int i = 0; i < count; i++) {
            int block = style == 0 ? 0 : style == 1 ? (i % 97 == 0 ? 3 : i % 3) : i % 2 == 0 ? 3 : 0;
            int damage = block == 0 || block == 3 ? 0 : i / 3 % 16;
            ItemStack item = items[block][damage];
            if (style == 2 && i % 2 == 1) {
                item = item.copy();
                item.setTagCompound(tag);
            }
            int x = 1 + i % 64, y = i / 64 % 32, z = i / 2048;
            HologramControllerTarget.Cell cell = new HologramControllerTarget.Cell(
                x,
                y,
                z,
                x,
                y,
                z,
                "minecraft:air",
                ids[block],
                0,
                damage,
                Blocks.air,
                blocks[block],
                null,
                item,
                null,
                null,
                false,
                false,
                false,
                "",
                "",
                "sample",
                "",
                "",
                -1,
                -1,
                null,
                null,
                -1,
                false,
                HologramControllerTarget.TargetKind.MATERIAL);
            cells.add(cell);
            nativeMaterials.add(cell);
            if (tally != null) tally.add(cell, 0, 0, 0);
        }
        HologramState.Preparation preparation = new HologramState.Preparation(
            new HologramControllerTarget.Projection(
                metadata,
                cells,
                tally == null ? null : tally.seal(),
                null,
                nativeMaterials.seal()));
        while (!preparation.step(8192, Long.MAX_VALUE)) {
            // Exercise the same frozen structure representation as the local native controller.
        }
        return preparation.result();
    }
}
