// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.hologram.HologramPreviewHatchFacings;
import com.miaokatze.gtmb.testutil.SimpleAssert;

final class HologramHatchBatchRegression {

    private HologramHatchBatchRegression() {}

    static void run(NBTTagCompound source, NBTTagCompound request, ItemStack hatch) throws IOException {
        for (int mask = 0; mask < 64; mask++) {
            int[] legal = new int[Integer.bitCount(mask)];
            for (int i = 0, j = 0; i < 6; i++) if ((mask & 1 << i) != 0) legal[j++] = i;
            for (int face = -1; face < 6; face++) SimpleAssert.that(
                HologramHatchBatch.compatible(legal, face) == (face < 0 ? mask != 0 : (mask & 1 << face) != 0),
                "automatic and pinned facings require a positive proof");
        }
        NBTTagCompound copy = (NBTTagCompound) source.copy();
        NBTTagList rows = copy.getTagList("cells", 10);
        ItemStack previous = hatch.copy();
        previous.setTagCompound(new NBTTagCompound());
        previous.getTagCompound()
            .setByte("mColor", (byte) 3);
        for (int i = 0; i < 2; i++) {
            NBTTagCompound row = rows.getCompoundTagAt(i);
            row.setTag("targetStack", previous.writeToNBT(new NBTTagCompound()));
            row.setInteger("targetFacing", 2 + i);
        }
        HologramState state = new HologramState(copy);
        HologramHatchBatch check = new HologramHatchBatch();
        for (var cell : state.cells) check.check(cell, hatch, (c, model) -> new int[] { 2 });
        SimpleAssert.that(
            !check.ready() && check.changes == 1 && check.facingConflicts == 1,
            "one conflicting face blocks both cells");
        List<HologramState.Cell> changed = new ArrayList<>();
        try {
            changed.addAll(
                HologramLocalControllerEdits
                    .editedCells(state, state, "pin", request, c -> c, (c, model) -> new int[] { 2 }));
            throw new AssertionError("incompatible second facing accepted");
        } catch (IOException expected) {
            SimpleAssert.that(changed.isEmpty(), "rechecking the batch publishes no partial patch");
        }
        changed.addAll(
            HologramLocalControllerEdits.editedCells(
                state,
                state,
                "pin",
                request,
                c -> c,
                (c, model) -> HologramPreviewHatchFacings.forCandidate(c.tag(), model)));
        SimpleAssert.that(
            changed.size() == 2 && changed.get(0).hatchFacing == 2 && changed.get(1).hatchFacing == 3,
            "each model retains its own proven direction even with reversed option order");
        HologramSelection selected = new HologramSelection();
        selected.load(new int[] { 0, 1 }, 0, 2);
        var settings = new NBTTagCompound();
        try {
            HologramHatchBatch.merge(settings, state, selected, hatch, c -> c, (c, model) -> new int[] { 2 });
            throw new AssertionError("world selection silently dropped an incompatible facing");
        } catch (IOException expected) {
            SimpleAssert.that(settings.hasNoTags(), "conflicts retain the original world declaration");
        }
        HologramHatchBatch.merge(settings, state, selected, hatch, c -> c, (c, model) -> new int[] { 2, 3 });
        var planned = settings.getTagList("nativeHatchChoices", 10);
        SimpleAssert.eq(2, planned.tagCount(), "merge all world hatches once");
        var mixed = (NBTTagCompound) copy.copy();
        mixed.getTagList("cells", 10)
            .getCompoundTagAt(0)
            .setTag("targetStack", hatch.writeToNBT(new NBTTagCompound()));
        var one = new NBTTagCompound();
        HologramHatchBatch.merge(one, new HologramState(mixed), selected, hatch, c -> c, (c, model) -> new int[] { 3 });
        SimpleAssert.eq(
            1,
            one.getTagList("nativeHatchChoices", 10)
                .tagCount(),
            "a matching primary cannot hide a change");
        rows.getCompoundTagAt(1)
            .setTag("candidates", new NBTTagList());
        check = new HologramHatchBatch();
        for (var cell : new HologramState(copy).cells) check.check(cell, hatch, (c, model) -> new int[] { 2, 3 });
        SimpleAssert.that(
            !check.ready() && check.changes == 1 && check.modelConflicts == 1,
            "missing model is distinct from a facing conflict");
    }
}
