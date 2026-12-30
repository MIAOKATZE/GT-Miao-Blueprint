// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.util.Collections;

import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.testutil.SimpleAssert;

public final class HologramHatchPlacementDraftRegression {

    private HologramHatchPlacementDraftRegression() {}

    public static void verify(ItemStack energy, ItemStack muffler) throws IOException {
        NBTTagCompound snapshot = new NBTTagCompound();
        snapshot.setString("session", "manual-hatch-fixture");
        snapshot.setLong("planRevision", 42);
        NBTTagList rows = new NBTTagList();
        for (int i = 0; i < 4; i++) {
            NBTTagCompound row = new NBTTagCompound();
            row.setInteger("dx", i);
            row.setString("wantId", "minecraft:stone");
            row.setTag("targetStack", new ItemStack(Blocks.stone).writeToNBT(new NBTTagCompound()));
            NBTTagList candidates = new NBTTagList();
            if (i < 2) candidates.appendTag(energy.writeToNBT(new NBTTagCompound()));
            if (i == 2) candidates.appendTag(muffler.writeToNBT(new NBTTagCompound()));
            row.setTag("candidates", candidates);
            if (i == 0) row.setByteArray("candidateFacingMasks", new byte[] { 12 });
            rows.appendTag(row);
        }
        snapshot.setTag("cells", rows);
        HologramState target = new HologramState(snapshot);
        HologramHatchPlacementDraft draft = new HologramHatchPlacementDraft(target);
        HologramHatchPlacementDraft.Acceptance acceptance = (cell, model) -> cell.candidateIndex(model) >= 0;
        SimpleAssert.eq(
            4,
            draft.casings()
                .cardinality(),
            "all four casings are highlighted");
        SimpleAssert.eq(
            2,
            draft.compatible(energy, Collections.emptySet())
                .cardinality(),
            "only two accept energy");
        draft.pick(0, energy, acceptance);
        draft.pick(0, energy, 2, acceptance);
        draft.pick(0, energy, 3, acceptance);
        draft.pick(0, energy, acceptance);
        SimpleAssert.eq(3, draft.preview().cells.get(0).targetFacing, "short click preserves the latest drag");
        try {
            draft.pick(0, energy, 4, acceptance);
            throw new AssertionError("undeclared hatch facing accepted");
        } catch (IOException expected) {
            SimpleAssert.eq(3, draft.preview().cells.get(0).hatchFacing, "invalid direction leaves the draft alone");
        }
        draft.pick(1, energy, acceptance);
        draft.pick(2, muffler, acceptance);
        try {
            draft.pick(3, energy, acceptance);
            throw new AssertionError("an incompatible casing was staged");
        } catch (IOException expected) {
            SimpleAssert.eq(
                3,
                draft.staged()
                    .cardinality(),
                "rejecting a pick preserves the previous staged changes");
        }
        var accepted = draft.checkedChoices(target, acceptance);
        SimpleAssert.eq(
            3,
            HologramLocalControllerEdits.nativeChoice(accepted.get(0))
                .getInteger("facing"),
            "the final batch carries the manually selected face");
        SimpleAssert.eq(3, accepted.size(), "the draft produces one mixed batch");
        SimpleAssert.eq(
            energy.getItemDamage(),
            draft.preview().cells.get(1).targetStack.getItemDamage(),
            "the draft projection shows the second copy before confirmation");
        SimpleAssert.eq(
            Blocks.stone,
            target.cells.get(0)
                .block(false),
            "editing the draft never replaces the live plan");
        SimpleAssert
            .eq(42L, target.data.getLong("planRevision"), "cancel can discard the draft without a new revision");
        NBTTagCompound newer = new NBTTagCompound();
        newer.setLong("planRevision", 43);
        SimpleAssert.that(!draft.matches(target.withMetadata(newer)), "a later plan invalidates the draft");

        int last = 19_999;
        NBTTagList largeRows = new NBTTagList();
        for (int i = 0; i <= last; i++) {
            var row = (NBTTagCompound) rows.getCompoundTagAt(i == last ? 0 : 3)
                .copy();
            row.setInteger("dx", i % 50);
            row.setInteger("dy", i / 2500);
            row.setInteger("dz", i / 50 % 50);
            largeRows.appendTag(row);
        }
        snapshot.setTag("cells", largeRows);
        var large = new HologramHatchPlacementDraft(new HologramState(snapshot));
        SimpleAssert.eq(
            last + 1,
            large.casings()
                .cardinality(),
            "large preview keeps the full casing mask");
        SimpleAssert.that(
            large.compatible(energy, Collections.emptySet())
                .get(last),
            "the final casing is addressable in the compatibility mask");
        large.pick(last, energy, acceptance);
        SimpleAssert.eq(
            1,
            large.staged()
                .cardinality(),
            "a far casing contributes only one sparse edit");
        SimpleAssert.that(
            large.staged()
                .get(last),
            "the far casing receives the planned hatch");
    }
}
