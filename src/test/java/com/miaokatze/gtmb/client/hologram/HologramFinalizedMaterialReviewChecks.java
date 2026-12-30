// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import com.miaokatze.gtmb.hologram.HologramNativeMaterialDelta;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;
import com.miaokatze.gtmb.testutil.SimpleAssert;

final class HologramFinalizedMaterialReviewChecks {

    private HologramFinalizedMaterialReviewChecks() {}

    /** Offline callers with hand-authored row fixtures publish a summary like a completed native capture. */
    static HologramState withMaterials(HologramState source) {
        var operation = Operation.fromUiIndex(source.data.getInteger("nativeAction"));
        var collected = new HologramNativeMaterialDelta.Builder();
        for (var cell : source.cells) {
            if (operation != Operation.DEMOLISH) HologramNativeTargetReview.changeMaterial(collected, source, cell, 1);
            else if (!cell.anchor && !cell.excluded)
                collected.remove(cell.localObservationMissing(), cell.block(true), cell.actualStack);
        }
        return withMaterials(
            source,
            collected.seal()
                .forOperation(operation));
    }

    private static HologramState withMaterials(HologramState source, HologramNativeMaterialDelta.Summary summary) {
        var published = new NBTTagCompound();
        published.setTag(HologramNativeMaterialDelta.SNAPSHOT_KEY, summary.toTag());
        return source.withMetadata(published);
    }

    static void run() {
        var data = new NBTTagCompound();
        data.setBoolean("localStandardController", true);
        data.setBoolean("nativeTargetReady", true);
        data.setInteger("nativeAction", Operation.BUILD.uiIndex());
        var unprepared = new HologramState(data);
        SimpleAssert.that(
            !new HologramLocalMaterialReview(unprepared, new NBTTagCompound()).ready(),
            "No material summary means unresolved, not an empty final estimate");
        var collected = new HologramNativeMaterialDelta.Builder();
        // Deliberately keep the separate display rows empty. The pane must use the published groups.
        collected
            .change(false, Blocks.air, null, -1, "minecraft:stone", Blocks.stone, new ItemStack(Blocks.stone), -1, 3);
        var finalized = withMaterials(
            unprepared,
            collected.seal()
                .forOperation(Operation.BUILD));
        for (int attempt = 0; attempt < 2; attempt++) {
            var review = new HologramLocalMaterialReview(finalized, new NBTTagCompound());
            SimpleAssert.that(
                review.ready() && review.current(finalized, 0)
                    && review.visible()
                        .getTagList("rows", 10)
                        .getCompoundTagAt(0)
                        .getLong("required") == 3,
                "Both initial and repeated material reviews can submit the already published material groups immediately");
            review.close();
        }
    }
}
