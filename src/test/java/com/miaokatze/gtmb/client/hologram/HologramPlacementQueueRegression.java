// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;

import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import com.miaokatze.gtmb.client.hologram.HologramPlacementQueue.Spot;
import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.gtmb.hologram.HologramRecovery;
import com.miaokatze.gtmb.testutil.SimpleAssert;

final class HologramPlacementQueueRegression {

    private HologramPlacementQueueRegression() {}

    static void run() throws ReflectiveOperationException {
        NBTTagCompound row = new NBTTagCompound();
        SimpleAssert.that(HologramPlacementQueue.copyable(row), "ordinary descriptor");
        NBTTagCompound item = new NBTTagCompound();
        item.setTag(HologramRecovery.TAG, new NBTTagCompound());
        row.setTag("previewItemTag", item);
        SimpleAssert.that(!HologramPlacementQueue.copyable(row), "never duplicate a sealed item");
        row.removeTag("previewItemTag");
        row.setBoolean("missingBlock", true);
        SimpleAssert.that(!HologramPlacementQueue.copyable(row), "unresolved payload fails closed");
        for (boolean carried : new boolean[] { false, true }) settle(carried);
    }

    private static void settle(boolean carried) throws ReflectiveOperationException {
        var local = new HologramLocalPlacement();
        var display = new HologramState(new NBTTagCompound());
        set(local, "display", display);
        set(local, "locked", true);
        if (carried) set(local, "continuousController", new ItemStack(Blocks.stone));
        var pose = new HologramPreviewPose();
        local.adjust(new Spot(-10, 64, 0, pose));
        var second = new Spot(0, 64, 0, pose.turn(false));
        var third = new Spot(10, 64, 0, pose);
        var entries = new ArrayList<>(Arrays.asList(second, third));
        var beforeEdit = frozen(local);
        local.queue()
            .setOthers(entries);
        entries.clear();
        second.anchor()[0] = 123;
        try {
            local.queue()
                .setOthers(Collections.nCopies(HologramPlacementQueue.MAX, third));
            throw new AssertionError("active placement also counts towards the limit");
        } catch (IllegalArgumentException expected) {
            SimpleAssert.eq(
                2,
                local.queue()
                    .others()
                    .size(),
                "failed edit keeps prior snapshot");
        }
        local.finish(beforeEdit, true, true);
        var first = frozen(local);
        local.finish(first, false);
        SimpleAssert.eq(
            -10,
            local.spot()
                .x(),
            "stale completion and failure cannot advance");
        set(local, "submitting", true);
        local.finish(first, true, carried);
        local.finish(first, true, carried);
        SimpleAssert.eq(second, local.spot(), "exactly one completion consumes one spot and retains orientation");
        SimpleAssert.eq(1, local.completed(), "old completion ignored");
        SimpleAssert.that(local.locked() && !local.submitting(), "next spot waits for explicit review");
        local.finish(frozen(local), true, false);
        if (!carried) {
            SimpleAssert.eq(third, local.spot(), "ordinary blueprints do not require controller stock");
            local.finish(frozen(local), true, false);
        }
        SimpleAssert.that(
            !local.active() && local.queue()
                .others()
                .isEmpty(),
            "exhaustion retires all siblings");
    }

    private static HologramLocalPlacement.Submission frozen(HologramLocalPlacement local)
        throws ReflectiveOperationException {
        var generation = HologramLocalPlacement.class.getDeclaredField("lockGeneration");
        generation.setAccessible(true);
        return new HologramLocalPlacement.Submission(
            null,
            local.display(),
            generation.getLong(local),
            HologramLocalPlacement.reviewOptions());
    }

    private static void set(HologramLocalPlacement local, String name, Object value)
        throws ReflectiveOperationException {
        var field = HologramLocalPlacement.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(local, value);
    }
}
