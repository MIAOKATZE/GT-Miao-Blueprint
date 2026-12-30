// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.Collections;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import com.miaokatze.gtmb.hologram.HologramControllerTarget.TargetKind;
import com.miaokatze.gtmb.hologram.HologramNativeReplacementPlan.Action;
import com.miaokatze.gtmb.hologram.HologramNativeReplacementPlan.Difference;
import com.miaokatze.gtmb.hologram.HologramNativeReplacementPlan.GuardSet;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Key;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Phase;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Reply;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.ServerObservation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Stage;
import com.miaokatze.gtmb.testutil.SimpleAssert;

/** Frozen live occupancies and the compact authority of the same prepared replacement. */
final class HologramFormedReplacementRegression {

    private HologramFormedReplacementRegression() {}

    static void run() {
        try {
            frozenOccupancies();
            compactUnion();
        } catch (ReflectiveOperationException | IOException failure) {
            throw new AssertionError("formed replacement guards and compact union", failure);
        }
    }

    private static void frozenOccupancies() throws ReflectiveOperationException, IOException {
        var field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        var world = HologramLoadedFixtureWorld.create((sun.misc.Unsafe) field.get(null), 0, 0);
        var chunks = HologramFormedMember.loadedIndex(world);
        var anchor = HologramFormedMember.read(world, chunks, 0, 64, 0, true);
        var section = new ExtendedBlockStorage(64, false);
        anchor.chunk()
            .getBlockStorageArray()[4] = section;
        section.func_150818_a(2, 0, 0, Blocks.wool);
        section.setExtBlockMetadata(2, 0, 0, 9);
        section.func_150818_a(3, 0, 0, Blocks.brick_block);
        var newAir = HologramFormedMember.read(world, chunks, 1, 64, 0, false);
        var sourceOnly = HologramFormedMember.read(world, chunks, 2, 64, 0, false);
        var outsideRetain = HologramFormedMember.read(world, chunks, 3, 64, 0, false);
        var requiredAir = HologramFormedMember.read(world, chunks, 4, 64, 0, false);
        var guards = new GuardSet();
        guards.add(newAir, Action.ADD, true);
        guards.add(sourceOnly, Action.REMOVE, false);
        guards.add(outsideRetain, Action.RETAIN, true);
        guards.add(requiredAir, Action.RETAIN, true);
        var plan = new HologramNativeReplacementPlan(
            null,
            anchor,
            world,
            chunks,
            guards,
            null,
            new Difference(2, 3, 1, 1, 0),
            new NBTTagCompound(),
            10,
            true);
        SimpleAssert.that(
            plan.guardCount() == 5 && plan.action(1, 64, 0) == Action.ADD
                && plan.action(2, 64, 0) == Action.REMOVE
                && plan.action(3, 64, 0) == Action.RETAIN
                && plan.action(5, 64, 0) == null
                && plan.needsMaterial(1, 64, 0)
                && !plan.needsMaterial(2, 64, 0)
                && !plan.needsMaterial(3, 64, 0),
            "only approved edits have actions and only an actual addition needs material");
        SimpleAssert.that(
            HologramStockNativeWire.validReplacementDiff(plan.difference()),
            "an existing exact outside occupant increases the target without an ADD");
        plan.requireSmallPlanCurrent();
        plan.requireOutsideOccupancies();
        section.setExtBlockMetadata(2, 0, 0, 10);
        SimpleAssert.that(!plan.current(sourceOnly), "a remove guard protects exact raw source metadata");
        plan.requireOutsideOccupancies(); // The independent first-write pass visits only the target outside the old
                                          // shape.
        for (int x : new int[] { 1, 3, 4 }) {
            section.func_150818_a(x, 0, 0, Blocks.obsidian);
            try {
                plan.requireOutsideOccupancies();
                throw new AssertionError("first write accepted a changed outside occupancy");
            } catch (IOException rejected) {
                SimpleAssert.that(
                    rejected.getMessage()
                        .contains("(" + x + ", 64, 0)"),
                    "report the exact obstruction");
            }
            SimpleAssert
                .eq(Blocks.obsidian, world.getBlock(x, 64, 0), "guard inspection never harvests an obstruction");
            section.func_150818_a(x, 0, 0, x == 3 ? Blocks.brick_block : Blocks.air);
        }
    }

    private static void compactUnion() throws IOException {
        var counts = new Difference(68_001, 68_001, 9_000, 9_000, 9_000).tag();
        var metadata = new NBTTagCompound();
        metadata.setTag(HologramStockNativeWire.REPLACEMENT_DIFF, counts);
        metadata.setBoolean(HologramStockNativeWire.REPLACEMENT_FULL, true);
        var observed = new NBTTagCompound();
        observed.setTag(HologramStockNativeWire.REPLACEMENT_DIFF, counts);
        observed.setLong(HologramStockNativeWire.FORMATION_REVISION, 12);
        var key = new Key(UUID.randomUUID(), 8);
        var reply = new Reply(
            key,
            Phase.CAPABLE,
            0,
            "",
            new ServerObservation(1000, 0, 64, 0, Stage.FORMED, 7, "", observed));
        var control = HologramStockNativeWire.writeReply(reply);
        SimpleAssert
            .eq(reply, HologramStockNativeWire.readReply(control), "typed replacement totals retain their revision");
        SimpleAssert.that(
            CompressedStreamTools.compress(control).length < 512 && !control.hasKey("cells"),
            "the reply for a large topology contains counts and no geometry");
        var forged = (NBTTagCompound) counts.copy();
        forged.setInteger("added", 9_001);
        SimpleAssert.that(!HologramStockNativeWire.validReplacementDiff(forged), "contradictory scope counts fail");
        forged = (NBTTagCompound) counts.copy();
        forged.setLong("changed", 9_000);
        SimpleAssert.that(!HologramStockNativeWire.validReplacementDiff(forged), "counts require exact wire types");
        SimpleAssert.that(
            !HologramStockNativeWire.validFormationSettings(Stage.UNFORMED, observed),
            "an unformed site cannot publish a replacement contrast");
        SimpleAssert.that(
            !new HologramStockNativeWire.Projection(
                1000,
                Operation.REPLACE,
                Collections.emptyMap(),
                Collections.emptyList(),
                0,
                7,
                obsoleteProjection()).valid(),
            "retired center requests have no authority");

        var snapshot = new HologramNativeTargetSnapshot(7, 0, 64, 0);
        var builder = new HologramNativeMaterialDelta.Builder();
        int rows = 77_001;
        for (int index = 0; index < rows; index++) {
            var action = index == 0 || index > 27_000 ? Action.RETAIN
                : index <= 9_000 ? Action.REMOVE : index <= 18_000 ? Action.ADD : Action.REPLACE;
            var cell = visual(index, action);
            builder.addReplacement(cell, action);
            if (action != Action.RETAIN) builder.addExecutionMaterial(action == Action.REMOVE, cell.targetStack());
            snapshot.append(cell);
        }
        var material = builder.seal();
        var ledger = material.forOperation(Operation.REPLACE);
        SimpleAssert.that(
            ledger.exchanges() == 18_000 && ledger.removals() == 9_000
                && ledger.unchanged() == 50_000
                && ledger.rows()
                    .stream()
                    .mapToLong(HologramNativeMaterialDelta.Row::required)
                    .sum() == 18_000
                && ledger.rows()
                    .stream()
                    .mapToLong(HologramNativeMaterialDelta.Row::recovered)
                    .sum() == 18_000,
            "payment and predicted recovery follow actual action rather than the full preview size");
        var full = snapshot.finish(metadata, ledger);
        full.setTag(HologramNetwork.NATIVE_SITE_REPLY, control);
        full.setString(
            "session",
            key.request()
                .toString());
        var read = HologramSnapshotCodec.decode(HologramSnapshotCodec.compressPacked(full));
        var ownership = HologramSnapshotPalette.compactSource(read);
        SimpleAssert.that(
            !read.hasKey("cells") && read.getBoolean(HologramStockNativeWire.REPLACEMENT_FULL)
                && ownership.size() == rows
                && ownership.descriptorCount() == 5
                && read.getIntArray(HologramSnapshotPalette.POSITIONS_KEY).length == 3 * rows
                && (long) rows * 4 * Integer.BYTES > 1024 * 1024
                && read.getLong("nativeTargetRevision") == 7,
            "more than a MiB of compact geometry uses the authorized snapshot and shared descriptors");
    }

    private static NBTTagCompound obsoleteProjection() {
        var result = new NBTTagCompound();
        result.setLong("centerRebuildSourceRevision", 12);
        return result;
    }

    private static HologramControllerTarget.Cell visual(int index, Action action) {
        Block existing = action == Action.ADD ? Blocks.air : Blocks.stone;
        Block target = action == Action.REMOVE ? Blocks.air
            : action == Action.RETAIN ? Blocks.stone : Blocks.brick_block;
        int x = index & 511, z = index >> 9;
        return new HologramControllerTarget.Cell(
            x,
            64,
            z,
            x,
            0,
            z,
            Block.blockRegistry.getNameForObject(existing),
            Block.blockRegistry.getNameForObject(target),
            0,
            0,
            existing,
            target,
            HologramBlockIdentity.materialStack(existing, 0),
            HologramBlockIdentity.materialStack(target, 0),
            null,
            null,
            index == 0,
            false,
            false,
            switch (action) {
            case ADD -> HologramStockNativeWire.REPLACEMENT_ADD;
            case REMOVE -> HologramStockNativeWire.REPLACEMENT_REMOVE;
            case REPLACE -> HologramStockNativeWire.REPLACEMENT_CHANGE;
            default -> "ok";
            },
            "",
            "",
            "block",
            "",
            -1,
            -1,
            null,
            null,
            -1,
            false,
            target == Blocks.air ? TargetKind.REQUIRED_AIR : TargetKind.MATERIAL);
    }
}
