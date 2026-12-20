// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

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
            HologramLocalControllerEdits
                .apply(state, state, "pin", request, c -> c, (c, model) -> new int[] { 2 }, changed::add);
            throw new AssertionError("incompatible second facing accepted");
        } catch (IOException expected) {
            SimpleAssert.that(changed.isEmpty(), "rechecking the batch publishes no partial patch");
        }
        HologramLocalControllerEdits.apply(state, state, "pin", request, changed::add);
        SimpleAssert.that(
            changed.size() == 2 && changed.get(0).hatchFacing == 2 && changed.get(1).hatchFacing == 3,
            "each model retains its own proven direction even with reversed option order");
        rows.getCompoundTagAt(1)
            .setTag("candidates", new NBTTagList());
        check = new HologramHatchBatch();
        for (var cell : new HologramState(copy).cells) check.check(cell, hatch, (c, model) -> new int[] { 2, 3 });
        SimpleAssert.that(
            !check.ready() && check.changes == 1 && check.modelConflicts == 1,
            "missing model is distinct from a facing conflict");
    }
}
