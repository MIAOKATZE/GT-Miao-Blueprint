// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.Collections;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.alignment.constructable.ChannelDataAccessor;
import com.gtnewhorizon.structurelib.alignment.constructable.ISurvivalConstructable;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.alignment.enumerable.Flip;
import com.gtnewhorizon.structurelib.alignment.enumerable.Rotation;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.IStructureElementCheckOnly;
import com.gtnewhorizon.structurelib.structure.IStructureElementNoPlacement;
import com.gtnewhorizon.structurelib.structure.ISurvivalBuildEnvironment;
import com.miaokatze.gtmb.client.hologram.HologramWorldProjectionMatchRegression;
import com.miaokatze.gtmb.testutil.SimpleAssert;

import gregtech.api.GregTechAPI;
import gregtech.api.interfaces.INEIPreviewModifier;
import gregtech.api.interfaces.ITexture;
import gregtech.api.interfaces.metatileentity.IMetaTileEntity;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.api.util.MultiblockTooltipBuilder;

/** Real compiler coverage for custom cursor constructors without a definition or visit events. */
final class HologramNativeTargetPlanRegression {

    private static final int ID = 32666;

    static void run() {
        Thread thread = Thread.currentThread();
        String previousName = thread.getName();
        // Native GTUtility.isClient uses FML's effective thread side, not FMLRelaunchLog's bootstrap side.
        thread.setName("Server thread");
        try {
            SimpleAssert.eq(
                cpw.mods.fml.relauncher.Side.SERVER,
                cpw.mods.fml.common.FMLCommonHandler.instance()
                    .getEffectiveSide(),
                "native target fixtures execute with FML's actual server-thread semantics");
            HologramNativeSavedWorldRegression.withOfflineRegistries(() -> {
                try {
                    verify();
                    verifyIncompleteCapture();
                    verifyDedicatedCapture();
                    verifyRawChoices();
                    verifyWater();
                } catch (IOException | ReflectiveOperationException failure) {
                    throw new AssertionError("native target generation", failure);
                }
            });
        } catch (Exception failure) {
            throw new AssertionError("native target registry fixture", failure);
        } finally {
            thread.setName(previousName);
        }
    }

    private static HologramNativeTargetPlan compile(boolean footprint) throws IOException {
        ItemStack trigger = HologramNativeTargetPlan.canonicalTrigger(1, new NBTTagCompound());
        return footprint ? HologramNativeTargetPlan.compileFootprint(ID, ExtendedFacing.DEFAULT, trigger)
            : HologramNativeTargetPlan.compile(ID, ExtendedFacing.DEFAULT, trigger, new NBTTagCompound());
    }

    static void verifyAdoptedSiteMaterial() throws IOException {
        Block previousBlock = GregTechAPI.sBlockMachines;
        IMetaTileEntity previous = GregTechAPI.METATILEENTITIES[ID];
        try {
            GregTechAPI.sBlockMachines = Blocks.iron_block;
            prototype(ID, new Controller(13));
            var shellChannel = new NBTTagCompound();
            shellChannel.setInteger("shell", 1);
            var signal = HologramNativeTargetPlan.canonicalTrigger(1, shellChannel);
            var initial = HologramNativeTargetPlan.compile(ID, ExtendedFacing.DEFAULT, signal, new NBTTagCompound());
            var original = initial.cells()
                .stream()
                .filter(cell -> cell.block() == Blocks.wool)
                .findFirst()
                .orElseThrow(() -> new AssertionError("native wool declaration missing from target"));
            SimpleAssert.that(original.element() != null, "adopted material fixture recorded a real native element");
            SimpleAssert.eq(Blocks.wool, Block.getBlockFromName("minecraft:wool"), "native wool registry identity");
            var adopted = new NBTTagCompound();
            var choices = new net.minecraft.nbt.NBTTagList();
            var row = new NBTTagCompound();
            row.setInteger("x", original.dx());
            row.setInteger("y", original.dy());
            row.setInteger("z", original.dz());
            row.setString("block", "minecraft:wool");
            row.setInteger("meta", 7);
            choices.appendTag(row);
            adopted.setTag("siteActualBlocks", choices);
            var target = HologramNativeTargetPlan.compile(ID, ExtendedFacing.DEFAULT, signal, adopted);
            var material = target.cells()
                .stream()
                .filter(cell -> cell.block() == Blocks.wool)
                .findFirst()
                .orElseThrow(() -> new AssertionError("adopted wool missing from target"));
            SimpleAssert.eq(7, material.metadata(), "native any-meta cell adopts the installed material");
            SimpleAssert.eq(
                7,
                material.material()
                    .getItemDamage(),
                "actual material reaches payment identity");
            var executable = target.executionCells()
                .stream()
                .filter(cell -> cell.block() == Blocks.wool)
                .findFirst()
                .orElseThrow(() -> new AssertionError("adopted wool missing from execution"));
            SimpleAssert.eq(7, executable.metadata(), "the proved material reaches the execution target");
            SimpleAssert.eq(
                7,
                executable.material()
                    .getItemDamage(),
                "the exact material pays for the execution row");
            SimpleAssert.that(
                executable.element() == null && executable.trigger() == null,
                "execution rows have no declaration or synthetic trigger");
            executable.material()
                .setItemDamage(10);
            SimpleAssert.eq(
                7,
                executable.material()
                    .getItemDamage(),
                "inspection cannot change construction payment");
            verifyDetachedCell();
            verifyTypedSiteMaterial(original, signal);
            row.setString("block", "minecraft:stone");
            try {
                HologramNativeTargetPlan.compile(ID, ExtendedFacing.DEFAULT, signal, adopted);
                throw new AssertionError("native wool declaration must reject unrelated site block");
            } catch (IOException expected) {
                SimpleAssert.that(expected.getMessage() != null, "invalid site material fails explicitly");
            }
        } finally {
            GregTechAPI.METATILEENTITIES[ID] = previous;
            GregTechAPI.sBlockMachines = previousBlock;
        }
    }

    private static void verifyDetachedCell() {
        var material = new ItemStack(Blocks.wool, 1, 7);
        var payload = new NBTTagCompound();
        payload.setInteger("facing", 3);
        material.setTagCompound(payload);
        var captured = new HologramNativeTargetPlan.Cell(
            0,
            1,
            0,
            Blocks.wool,
            7,
            material,
            3,
            payload,
            payload,
            null,
            material,
            false);
        var execution = captured.execution();
        payload.setInteger("facing", 4);
        execution.display()
            .setInteger("facing", 5);
        SimpleAssert.eq(3, execution.facing(), "the detached value keeps the native orientation");
        SimpleAssert.eq(
            3,
            execution.display()
                .getInteger("facing"),
            "the display tag is owned and read-only");
        SimpleAssert.eq(
            3,
            execution.tileData()
                .getInteger("facing"),
            "the placement tag is owned and read-only");
        SimpleAssert.eq(
            3,
            execution.material()
                .getTagCompound()
                .getInteger("facing"),
            "the exact item payload is owned and read-only");
        SimpleAssert.that(execution == execution.execution(), "already detached cells are reused");
    }

    private static void verifyTypedSiteMaterial(HologramNativeTargetPlan.Cell original, ItemStack signal)
        throws IOException {
        var actual = new HologramNativeTargetPlan.Cell(
            original.dx(),
            original.dy(),
            original.dz(),
            Blocks.wool,
            7,
            new ItemStack(Blocks.wool, 1, 7),
            -1,
            null,
            null,
            original.element(),
            signal,
            false);
        var site = new NBTTagCompound();
        site.setBoolean("siteKnown", true);
        site.setBoolean("siteMainRecovered", true);
        site.setInteger("main", 1);
        var originalChannels = new NBTTagCompound();
        originalChannels.setInteger("shell", 1);
        site.setTag("channels", originalChannels);
        site.setBoolean("mainExplicit", true); // An old preference is not a new size edit.
        for (boolean recovered : new boolean[] { true, false }) {
            site.setBoolean("siteMainRecovered", recovered);
            for (String channel : new String[] { "", "unrelated", "shell" }) {
                var requested = (NBTTagCompound) site.copy();
                var channels = (NBTTagCompound) originalChannels.copy();
                if (!channel.isEmpty()) channels.setInteger(channel, 2);
                requested.setTag("channels", channels);
                try (var retained = HologramNativeTargetPlan.begin(
                    ID,
                    ExtendedFacing.DEFAULT,
                    HologramNativeTargetPlan.canonicalTrigger(1, channels),
                    requested,
                    java.util.Collections.singletonList(actual),
                    site)) {
                    SimpleAssert.that(retained.advance(Long.MAX_VALUE), "typed actual material edit completes");
                    SimpleAssert.eq(
                        1,
                        retained.cells()
                            .size(),
                        "typed baseline keeps exact footprint");
                    var material = retained.cells()
                        .get(0);
                    int expected = channel.equals("shell") ? 0 : 7;
                    SimpleAssert
                        .eq(expected, material.metadata(), "only the explicitly edited native material domain changes");
                    SimpleAssert.eq(
                        expected,
                        material.material()
                            .getItemDamage(),
                        "retained material reaches exact payment identity");
                }
            }
        }
        verifyDetachedSiteChannels(actual, site);
        var outsideDefaultShape = new HologramNativeTargetPlan.Cell(
            actual.dx() + 1,
            actual.dy(),
            actual.dz(),
            Blocks.wool,
            7,
            actual.material(),
            -1,
            null,
            null,
            actual.element(),
            signal,
            false);
        var requested = (NBTTagCompound) site.copy();
        var channels = (NBTTagCompound) originalChannels.copy();
        channels.setInteger("unrelated", 2);
        requested.setTag("channels", channels);
        try (var guarded = HologramNativeTargetPlan.begin(
            ID,
            ExtendedFacing.DEFAULT,
            HologramNativeTargetPlan.canonicalTrigger(1, channels),
            requested,
            java.util.Arrays.asList(actual, outsideDefaultShape),
            site)) {
            try {
                guarded.advance(Long.MAX_VALUE);
                throw new AssertionError("unknown main must not silently shrink an actual larger shape");
            } catch (IOException expected) {
                SimpleAssert.that(
                    expected.getMessage()
                        .contains("主尺寸"),
                    "shape guard reports the missing main evidence");
            }
        }
    }

    private static void verifyDetachedSiteChannels(HologramNativeTargetPlan.Cell actual, NBTTagCompound site)
        throws IOException {
        Thread thread = Thread.currentThread();
        String previousName = thread.getName();
        thread.setName("Client thread");
        try {
            SimpleAssert.that(
                cpw.mods.fml.common.FMLCommonHandler.instance()
                    .getEffectiveSide()
                    .isClient(),
                "detached target edits use the client declaration runner");
            var requested = (NBTTagCompound) site.copy();
            var channels = requested.getCompoundTag("channels");
            channels.setInteger("shell", 2);
            var detached = actual.execution();
            try (var retained = HologramNativeTargetPlan.begin(
                ID,
                ExtendedFacing.DEFAULT,
                HologramNativeTargetPlan.canonicalTrigger(1, channels),
                requested,
                java.util.Collections.singletonList(detached),
                site)) {
                SimpleAssert.that(retained.advance(Long.MAX_VALUE), "client edit resolves the missing native element");
                SimpleAssert.eq(
                    1,
                    retained.executionCells()
                        .size(),
                    "only the final retained target is published");
                SimpleAssert.eq(
                    0,
                    retained.executionCells()
                        .get(0)
                        .metadata(),
                    "native channel updates the final cell");
                SimpleAssert.eq(7, detached.metadata(), "the original site snapshot remains immutable");
            }
        } finally {
            thread.setName(previousName);
        }
    }

    private static void verify() throws IOException {
        Block previousBlock = GregTechAPI.sBlockMachines;
        IMetaTileEntity previous = GregTechAPI.METATILEENTITIES[ID];
        try {
            GregTechAPI.sBlockMachines = Blocks.iron_block;
            prototype(ID, new Controller(0));
            HologramNativeTargetPlan target = compile(false);
            SimpleAssert.eq(null, target.definition(), "custom constructor needs no definition");
            SimpleAssert.eq(
                2,
                target.cells()
                    .size(),
                "unvisited real writes form the complete target");
            Controller built = (Controller) target.context();
            SimpleAssert.eq(134, built.passes, "long read-only native verification reaches -1 without default replay");
            SimpleAssert.eq(0, built.started + built.completed, "ordinary targets never run NEI hooks");
            for (var cell : target.cells()) {
                SimpleAssert.eq(null, cell.element(), "custom targets retain optional element absence");
                SimpleAssert.that(!cell.requiredAir(), "sparse unvisited blank space is never required air");
                SimpleAssert.eq(
                    cell.dx() == 1 ? "replacement" : "second",
                    cell.material()
                        .getTagCompound()
                        .getString("nativeMaterial"),
                    "exact material NBT follows the write coordinate, including same-coordinate replacement");
            }
            var detachedRows = target.executionCells();
            SimpleAssert.eq(
                target.cells()
                    .size(),
                detachedRows.size(),
                "one published row for every final write");
            SimpleAssert.that(detachedRows == target.executionCells(), "confirmation reuses the published list");
            try {
                detachedRows.clear();
                throw new AssertionError("the finalized execution list is mutable");
            } catch (UnsupportedOperationException expected) {}
            var footprint = compile(true);
            SimpleAssert.eq(target.footprint(), footprint.footprint(), "footprint reuses completed native output");
            SimpleAssert.that(
                footprint.executionCells()
                    .isEmpty(),
                "footprint-only runs publish no execution data");
            SimpleAssert.that(
                !target.footprint()
                    .contains(new HologramNativeTargetPlan.Offset(7, 0, 0)),
                "hint-only writes cannot become destruction authority");

            prototype(ID, new Controller(1));
            HologramNativeTargetPlan creative = compile(false);
            SimpleAssert.eq(
                1,
                creative.cells()
                    .size(),
                "unsupported survival prefix is discarded");
            SimpleAssert.eq(
                Blocks.gold_block,
                creative.cells()
                    .get(0)
                    .block(),
                "fresh creative result is selected");
            SimpleAssert.eq(0, ((Controller) creative.context()).passes, "creative fallback owns a new controller");

            for (int mode : new int[] { 2, 3, 4, 10 }) {
                prototype(ID, new Controller(mode));
                Controller.nativeCalls = 0;
                try {
                    compile(false);
                    throw new AssertionError("accepted incomplete/invalid native mode " + mode);
                } catch (IOException expected) {
                    if (mode == 2 || mode == 10) SimpleAssert.eq(
                        2000,
                        Controller.nativeCalls,
                        "non-completing and self-removing constructors retain the existing total-call limit");
                    SimpleAssert.that(
                        !com.gtnewhorizon.structurelib.StructureLibAPI.isInstrumentEnabled(),
                        "failed generation restores the instrument scope");
                }
            }

            prototype(ID, new Controller(0));
            HologramResourceWorld base = HologramResourceWorld.declarations(Blocks.iron_block, 0);
            BaseMetaTileEntity tile = new BaseMetaTileEntity();
            tile.setWorldObj(base);
            tile.yCoord = 128;
            base.tile = tile;
            tile.setInitialValuesAsNBT(null, (short) ID);
            Controller context = (Controller) tile.getMetaTileEntity();
            try (var preview = new HologramNativeStructurePreview(
                tile,
                context,
                context,
                false,
                HologramNativeTargetPlan.canonicalTrigger(1, new NBTTagCompound()))) {
                SimpleAssert.that(preview.advance(Long.MAX_VALUE), "NEI-only completion creates display geometry");
                SimpleAssert.eq(1, context.started, "NEI start runs once");
                SimpleAssert.eq(1, context.completed, "NEI completion runs once");
                SimpleAssert.eq(
                    1,
                    context.passes,
                    "NEI finishes its native hook lifecycle without an extra unchanged survival pass");
                var shown = preview.placements();
                SimpleAssert.eq(
                    Blocks.glass,
                    shown.next()
                        .block(),
                    "completion creates the entire display geometry");
                SimpleAssert.that(!shown.hasNext(), "NEI examples never enter ordinary target generation");
                SimpleAssert.eq(base, tile.getWorldObj(), "display restores the detached base world");
            }
        } finally {
            GregTechAPI.sBlockMachines = previousBlock;
            GregTechAPI.METATILEENTITIES[ID] = previous;
        }
    }

    private static void verifyIncompleteCapture() throws IOException, ReflectiveOperationException {
        Block oldBlock = GregTechAPI.sBlockMachines;
        IMetaTileEntity old = GregTechAPI.METATILEENTITIES[ID];
        HologramResourceWorld world = HologramResourceWorld.declarations(Blocks.iron_block, 0);
        try {
            GregTechAPI.sBlockMachines = Blocks.iron_block;
            prototype(ID, new Controller(2));
            BaseMetaTileEntity tile = new BaseMetaTileEntity();
            tile.setWorldObj(world);
            tile.yCoord = 128;
            world.tile = tile;
            tile.setInitialValuesAsNBT(null, (short) ID);
            world.isRemote = true;
            ItemStack tool = new ItemStack(net.minecraft.init.Items.stick);
            try (var capture = new HologramLocalControllerCapture(
                tile,
                0,
                2,
                tool,
                HologramLocalControllerCapture.toolSettings(tool),
                "incomplete-target")) {
                SimpleAssert.eq(null, capture.stepTarget(1, 1), "first native stage remains pending");
                var field = HologramLocalControllerCapture.class.getDeclaredField("nativeTarget");
                field.setAccessible(true);
                var plan = (HologramNativeTargetPlan) field.get(capture);
                SimpleAssert.that(plan != null && !plan.ready(), "the native plan has not finished");
                SimpleAssert.that(
                    plan.executionCells()
                        .isEmpty(),
                    "an incomplete plan publishes no execution cells");
                assertUnavailableTarget(capture.opening());
                assertUnavailableTarget(capture.unavailable("fixture pending failure"));
                try {
                    capture.stepTarget(1, Long.MAX_VALUE / 2);
                    throw new AssertionError("non-completing native target became ready");
                } catch (IOException expected) {
                    SimpleAssert.eq("LOCAL_NATIVE_PREVIEW_UNSTABLE", expected.getMessage(), "original total limit");
                }
                assertUnavailableTarget(capture.unavailable("fixture native failure"));
                capture.close();
                assertUnavailableTarget(capture.unavailable("fixture cancelled target"));
            }
        } finally {
            world.isRemote = false;
            GregTechAPI.sBlockMachines = oldBlock;
            GregTechAPI.METATILEENTITIES[ID] = old;
        }
    }

    private static void assertUnavailableTarget(NBTTagCompound state) {
        SimpleAssert.that(!state.getBoolean("nativeTargetReady"), "pending/failed/cancelled target is not ready");
        SimpleAssert.that(!state.getBoolean("nativeExecutionSupported"), "empty cells never authorize execution");
    }

    private static void verifyDedicatedCapture() throws IOException {
        Block oldBlock = GregTechAPI.sBlockMachines;
        IMetaTileEntity old = GregTechAPI.METATILEENTITIES[ID];
        var world = HologramResourceWorld.declarations(Blocks.iron_block, 0);
        try {
            GregTechAPI.sBlockMachines = Blocks.iron_block;
            prototype(ID, new Controller(0));
            var tile = new BaseMetaTileEntity();
            tile.setWorldObj(world);
            tile.yCoord = 128;
            world.tile = tile;
            tile.setInitialValuesAsNBT(null, (short) ID);
            try (var capture = new HologramLocalControllerCapture(tile, 0, 2)) {
                SimpleAssert.that(!capture.matches(world, 0), "local-only capture still requires a client world");
                capture.publishCompactTarget(1);
                SimpleAssert.that(capture.matches(world, 0), "native publication uses the authoritative server world");
                SimpleAssert.that(!capture.matches(world, 1), "publication retains dimension ownership");
                SimpleAssert.eq(null, capture.stepTarget(1, 1), "dedicated capture can advance native planning");
                world.tile = null;
                SimpleAssert.that(!capture.matches(world, 0), "publication still rejects a replaced controller");
            }
        } finally {
            GregTechAPI.sBlockMachines = oldBlock;
            GregTechAPI.METATILEENTITIES[ID] = old;
        }
    }

    private static void verifyWater() throws IOException {
        Block oldBlock = GregTechAPI.sBlockMachines;
        IMetaTileEntity old = GregTechAPI.METATILEENTITIES[ID];
        try {
            GregTechAPI.sBlockMachines = Blocks.iron_block;
            prototype(ID, new Controller(7));
            var target = compile(false);
            SimpleAssert.that(
                target.cells()
                    .stream()
                    .noneMatch(cell -> cell.dx() == 1),
                "actual native air acceptance excludes optional structure water");
            SimpleAssert.that(
                target.cells()
                    .stream()
                    .anyMatch(cell -> cell.dx() == 2 && cell.block() == Blocks.water)
                    && target.cells()
                        .stream()
                        .anyMatch(cell -> cell.dx() == 3 && cell.block() == Blocks.water),
                "required literal water and raw water without air evidence remain in the geometry");
        } finally {
            GregTechAPI.sBlockMachines = oldBlock;
            GregTechAPI.METATILEENTITIES[ID] = old;
        }
    }

    private static void visited(World world, int x,
        com.gtnewhorizon.structurelib.structure.IStructureElement<?> element) {
        try {
            var constructor = com.gtnewhorizon.structurelib.StructureEvent.StructureElementVisitedEvent.class
                .getDeclaredConstructor(
                    World.class,
                    int.class,
                    int.class,
                    int.class,
                    int.class,
                    int.class,
                    int.class,
                    com.gtnewhorizon.structurelib.structure.IStructureElement.class);
            constructor.setAccessible(true);
            new HologramNativeStructurePreview.VisitedListener()
                .elementVisited(constructor.newInstance(world, x, 128, 0, x, 0, 0, element));
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }

    private static void prototype(int id, IMetaTileEntity prototype) {
        // Mirror MetaTileEntity's native registration constructor while retaining clone constructors for the fixture.
        BaseMetaTileEntity base = new BaseMetaTileEntity();
        prototype.setBaseMetaTileEntity(base);
        base.setMetaTileID((short) id);
        GregTechAPI.METATILEENTITIES[id] = prototype;
    }

    private static final int RAW_ID = 32660, PORT_ID = 32661, REJECT_ID = 32662, MUFFLER_ID = 32663;

    private static void verifyFormedPieces(Block block) throws IOException {
        var old = GregTechAPI.METATILEENTITIES[RAW_ID];
        prototype(RAW_ID, new Controller(15));
        try {
            for (var facing : new ExtendedFacing[] { ExtendedFacing.of(ForgeDirection.WEST),
                ExtendedFacing.of(ForgeDirection.UP, Rotation.CLOCKWISE, Flip.HORIZONTAL) }) {
                var world = HologramResourceWorld.declarations(block, 0);
                world.isRemote = true;
                var tile = new BaseMetaTileEntity();
                tile.yCoord = 180;
                world.tile = tile;
                tile.setWorldObj(world);
                tile.setInitialValuesAsNBT(null, (short) RAW_ID);
                tile.setFrontFacing(facing.getDirection());
                var controller = (Controller) tile.getMetaTileEntity();
                SimpleAssert.that(controller.checkedSetExtendedFacing(facing), "fixture accepts the observed facing");
                controller.mMachine = true;

                var pieces = new NBTTagList();
                pieces.appendTag(formedPiece("shell", -1, -150, 0));
                pieces.appendTag(formedPiece("shell", -7, -150, 1));
                pieces.appendTag(formedPiece("legacy_port", -8, -150, 1));
                int[] hatch = new int[3];
                facing.getWorldOffset(new int[] { 8, 150, -1 }, hatch);
                var observation = new NBTTagCompound();
                observation.setTag(HologramStockNativeWire.FORMED_PIECES, pieces);
                observation.setLong(HologramStockNativeWire.FORMATION_REVISION, 17);
                boolean readOnly = facing.getDirection() == ForgeDirection.UP;
                observation.setBoolean(HologramStockNativeWire.FORMED_READ_ONLY, readOnly);
                int main = readOnly ? 6 : 4;
                int tint = readOnly ? 3 : 2;
                observation.setInteger("main", main);
                var knownChannels = new NBTTagCompound();
                knownChannels.setInteger("shell_tint", tint);
                observation.setTag("channels", knownChannels);
                observation.setIntArray(
                    HologramStockNativeWire.FORMED_HATCHES,
                    new int[] { hatch[0], hatch[1], hatch[2], PORT_ID, ForgeDirection.EAST.ordinal() });
                var settings = new NBTTagCompound();
                settings.setInteger("main", 1);
                var defaults = new NBTTagCompound();
                defaults.setInteger("ore_center_sectors", 1);
                settings.setTag("channels", defaults);
                try (var capture = new HologramLocalControllerCapture(
                    tile,
                    0,
                    ForgeDirection.DOWN.ordinal(),
                    null,
                    settings,
                    "formed-pieces",
                    observation)) {
                    var view = capture.stepTarget(64, 30_000_000_000L);
                    SimpleAssert.that(view != null, "the confirmed pieces complete in the existing local capture");
                    SimpleAssert.eq(
                        4,
                        view.cells()
                            .size(),
                        "two gapped shell parts, one check-only hatch and the anchor");
                    int[] first = new int[3], last = new int[3];
                    facing.getWorldOffset(new int[] { 1, 150, 0 }, first);
                    facing.getWorldOffset(new int[] { 7, 150, -1 }, last);
                    SimpleAssert.that(
                        view.cells()
                            .stream()
                            .anyMatch(cell -> formedShellAt(cell, first, main + tint))
                            && view.cells()
                                .stream()
                                .anyMatch(cell -> formedShellAt(cell, last, main + tint)),
                        "confirmed gapped pieces retain alignment and material from the observed main and channel");
                    SimpleAssert.that(
                        view.cells()
                            .stream()
                            .anyMatch(
                                cell -> formedAt(cell, hatch) && cell.targetStack() != null
                                    && cell.targetStack()
                                        .getItemDamage() == PORT_ID
                                    && cell.targetFacing() == ForgeDirection.EAST.ordinal()),
                        "a check-only piece retains the observed hatch and its facing");
                    SimpleAssert.eq(
                        17L,
                        view.metadata()
                            .getLong(HologramStockNativeWire.FORMATION_REVISION),
                        "the read-only preview retains the observed revision");
                    SimpleAssert.eq(
                        readOnly,
                        view.metadata()
                            .getBoolean(HologramStockNativeWire.FORMED_READ_ONLY),
                        "ordinary tracked pieces and inexact provider pieces remain distinguishable");
                    SimpleAssert.that(
                        capture.executionCells()
                            .isEmpty() && capture.executionDemand() == null
                            && !view.metadata()
                                .getBoolean("nativeExecutionSupported")
                            && !view.metadata()
                                .hasKey(HologramStockNativeWire.FORMED_PIECES),
                        "formation presentation cannot provide execution data or writable configuration");
                    if (!readOnly) SimpleAssert.that(
                        capture.selectedOffersByOffset(first[0], first[1], first[2]) != null,
                        "an observed stock part still has its addressable native declaration");
                    SimpleAssert.that(
                        world.getTileEntity(0, 180, 0) == tile && controller.mMachine,
                        "the original controller is untouched");
                }
            }
        } finally {
            GregTechAPI.METATILEENTITIES[RAW_ID] = old;
        }
    }

    private static NBTTagCompound formedPiece(String name, int a, int b, int c) {
        var piece = new NBTTagCompound();
        piece.setString("name", name);
        piece.setInteger("a", a);
        piece.setInteger("b", b);
        piece.setInteger("c", c);
        return piece;
    }

    private static boolean formedAt(HologramControllerTarget.Cell cell, int[] offset) {
        return cell.dx() == offset[0] && cell.dy() == offset[1] && cell.dz() == offset[2];
    }

    private static boolean formedShellAt(HologramControllerTarget.Cell cell, int[] offset, int meta) {
        return formedAt(cell, offset) && cell.targetBlock() == Blocks.wool && cell.wantMeta() == meta;
    }

    private static void verifyControllerFacing(Block block) throws IOException {
        for (ExtendedFacing facing : new ExtendedFacing[] { ExtendedFacing.of(ForgeDirection.WEST),
            ExtendedFacing.of(ForgeDirection.UP, Rotation.CLOCKWISE, Flip.HORIZONTAL) }) {
            var world = HologramResourceWorld.declarations(block, 0);
            var tile = new BaseMetaTileEntity();
            tile.setWorldObj(world);
            tile.yCoord = 128;
            world.tile = tile;
            tile.setInitialValuesAsNBT(null, (short) RAW_ID);
            tile.setFrontFacing(facing.getDirection());
            Controller controller = (Controller) tile.getMetaTileEntity();
            SimpleAssert.that(controller.checkedSetExtendedFacing(facing), "test controller accepts the live pose");
            SimpleAssert.that(!controller.mMachine, "orientation is captured before the structure is formed");

            int clickedSide = ForgeDirection.DOWN.ordinal();
            HologramControllerTarget.Projection local;
            world.isRemote = true;
            try (var capture = new HologramLocalControllerCapture(tile, 0, clickedSide)) {
                local = capture.stepTarget(64, 30_000_000_000L);
                SimpleAssert.that(local != null, "unformed controller publishes a local target");
            }

            NBTTagCompound compact;
            world.isRemote = false;
            try (var capture = new HologramLocalControllerCapture(tile, 0, clickedSide)) {
                capture.publishCompactTarget(1);
                var remote = capture.stepTarget(64, 30_000_000_000L);
                SimpleAssert.that(remote != null, "unformed controller publishes a compact target");
                compact = capture.takeCompactTarget(remote, HologramStockNativeWire.Operation.BUILD);
                controller.setExtendedFacing(facing.with(Rotation.UPSIDE_DOWN));
                SimpleAssert.that(!capture.matches(world, 0), "a rotation invalidates the previously captured pose");
            }
            HologramWorldProjectionMatchRegression.assertNativeControllerFacing(local, compact, facing);
        }
    }

    private static void verifyRawChoices() throws IOException, ReflectiveOperationException {
        Block oldBlock = GregTechAPI.sBlockMachines;
        java.util.Map<Class<?>, String> nativeNames;
        java.util.Map<String, Class<?>> nativeClasses;
        String fixtureName = "gtmb_native_target_fixture";
        boolean addedMapping;
        try {
            @SuppressWarnings("unchecked")
            var names = (java.util.Map<Class<?>, String>) cpw.mods.fml.relauncher.ReflectionHelper
                .findField(net.minecraft.tileentity.TileEntity.class, "classToNameMap", "field_145853_j")
                .get(null);
            @SuppressWarnings("unchecked")
            var classes = (java.util.Map<String, Class<?>>) cpw.mods.fml.relauncher.ReflectionHelper
                .findField(net.minecraft.tileentity.TileEntity.class, "nameToClassMap", "field_145855_i")
                .get(null);
            nativeNames = names;
            nativeClasses = classes;
            addedMapping = !names.containsKey(BaseMetaTileEntity.class);
            if (addedMapping) {
                var mapping = net.minecraft.tileentity.TileEntity.class
                    .getDeclaredMethod("addMapping", Class.class, String.class);
                mapping.setAccessible(true);
                mapping.invoke(null, BaseMetaTileEntity.class, fixtureName);
            }
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("native tile registry fixture", failure);
        }
        IMetaTileEntity oldId = GregTechAPI.METATILEENTITIES[ID], oldController = GregTechAPI.METATILEENTITIES[RAW_ID],
            oldPort = GregTechAPI.METATILEENTITIES[PORT_ID], oldReject = GregTechAPI.METATILEENTITIES[REJECT_ID],
            oldMuffler = GregTechAPI.METATILEENTITIES[MUFFLER_ID];
        try {
            Block block = new Block(net.minecraft.block.material.Material.iron) {

                @Override
                public boolean hasTileEntity(int meta) {
                    return true;
                }

                @Override
                public net.minecraft.tileentity.TileEntity createTileEntity(World world, int meta) {
                    return new BaseMetaTileEntity();
                }
            };
            Block.blockRegistry.addObject(4061, "gtmb:projector_raw_fixture", block);
            net.minecraft.item.Item.itemRegistry
                .addObject(4061, "gtmb:projector_raw_fixture", new gregtech.common.blocks.ItemMachines(block));
            GregTechAPI.sBlockMachines = block;
            prototype(RAW_ID, new Controller(6));
            prototype(
                PORT_ID,
                new gregtech.api.metatileentity.implementations.MTEHatchOutput(
                    "raw_port",
                    1,
                    new String[0],
                    new ITexture[0][][]));
            prototype(
                REJECT_ID,
                new gregtech.api.metatileentity.implementations.MTEHatchEnergy(
                    "raw_reject",
                    1,
                    new String[0],
                    new ITexture[0][][]));
            prototype(
                MUFFLER_ID,
                new gregtech.api.metatileentity.implementations.MTEHatchMuffler(
                    "required_muffler",
                    1,
                    new String[0],
                    new ITexture[0][][]));
            com.miaokatze.gtmb.client.hologram.HologramPaletteDetailRegression
                .carriedPreset(new ItemStack(block, 1, RAW_ID));
            verifyFormedPieces(block);
            verifyControllerFacing(block);
            NBTTagCompound channels = new NBTTagCompound();
            channels.setInteger("ore_center_sectors", 5);
            ItemStack signal = HologramNativeTargetPlan.canonicalTrigger(4, channels);
            HologramNativeTargetPlan raw = HologramNativeTargetPlan
                .compile(RAW_ID, ExtendedFacing.DEFAULT, signal, new NBTTagCompound());
            SimpleAssert.that(
                raw.cells()
                    .stream()
                    .anyMatch(cell -> cell.dx() == 7),
                "raw constructor receives sector five independently of main four");
            SimpleAssert.that(
                raw.cells()
                    .stream()
                    .allMatch(cell -> cell.element() == null),
                "raw geometry and hatch seeds need no visited element");
            SimpleAssert.that(
                raw.cells()
                    .stream()
                    .noneMatch(
                        cell -> com.gtnewhorizon.structurelib.alignment.constructable.ChannelDataAccessor
                            .hasSubChannel(cell.trigger(), "gt_hatch")),
                "discovery hatch opt-in never leaks into published native target signals");
            SimpleAssert.that(
                raw.cells()
                    .stream()
                    .filter(cell -> cell.dx() == 1)
                    .allMatch(cell -> cell.block() == Blocks.stone),
                "NEI seed is restored to the exact native default casing");
            verifyRawPresetSelection(signal, channels);
            verifyRepeatedPresetSlots(signal);
            verifyShellsDuringNativeReplay(signal);
            var singleton = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            singleton.setAccessible(true);
            var requirements = new java.util.LinkedHashMap<gregtech.api.interfaces.IHatchElement<?>, Integer>();
            requirements.put(gregtech.api.enums.HatchElement.Energy, 2);
            requirements.put(gregtech.api.enums.HatchElement.Muffler, 1);
            HologramSemanticSafetyRegression.verifyManualHatchPlacement(
                (sun.misc.Unsafe) singleton.get(null),
                requirements,
                new Controller(6),
                new ItemStack(block, 1, REJECT_ID),
                new ItemStack(block, 1, MUFFLER_ID));
            NBTTagCompound config = new NBTTagCompound(), choice = new NBTTagCompound();
            choice.setInteger("x", 1);
            choice.setInteger("id", PORT_ID);
            choice.setInteger("facing", -1);
            net.minecraft.nbt.NBTTagList choices = new net.minecraft.nbt.NBTTagList();
            choices.appendTag(choice);
            config.setTag("nativeHatchChoices", choices);
            var accepted = HologramNativeTargetPlan.compile(RAW_ID, ExtendedFacing.DEFAULT, signal, config);
            SimpleAssert.that(
                accepted.cells()
                    .stream()
                    .anyMatch(
                        cell -> cell.dx() == 1 && cell.material()
                            .getItemDamage() == PORT_ID),
                "raw native replay retains the positively tested selected hatch");
            choice.setInteger("facing", ForgeDirection.EAST.ordinal());
            var rotatedRaw = HologramNativeTargetPlan.compile(RAW_ID, ExtendedFacing.DEFAULT, signal, config);
            SimpleAssert.that(
                rotatedRaw.cells()
                    .stream()
                    .anyMatch(cell -> cell.dx() == 1 && cell.facing() == ForgeDirection.EAST.ordinal()),
                "raw native replay retains an explicit hatch rotation");
            prototype(RAW_ID, new Controller(9));
            try {
                HologramNativeTargetPlan.compile(RAW_ID, ExtendedFacing.DEFAULT, signal, config);
                throw new AssertionError("raw in-place model replacement kept stale paid material authority");
            } catch (IOException expected) {}
            prototype(RAW_ID, new Controller(6));
            choice.setInteger("facing", -1);
            choice.setInteger("id", REJECT_ID);
            try {
                HologramNativeTargetPlan.compile(RAW_ID, ExtendedFacing.DEFAULT, signal, config);
                throw new AssertionError("raw illegal hatch survived replay");
            } catch (IOException expected) {}
            prototype(RAW_ID, new Controller(12));
            choice.setInteger("id", PORT_ID);
            choice.setInteger("facing", -1);
            try {
                HologramNativeTargetPlan.compile(RAW_ID, ExtendedFacing.DEFAULT, signal, config);
                throw new AssertionError("creative-only raw hatch without a native seed was accepted");
            } catch (IOException expected) {}
            choice.setBoolean("siteNativeAccepted", true);
            try {
                HologramNativeTargetPlan.compile(RAW_ID, ExtendedFacing.DEFAULT, signal, config);
                throw new AssertionError("old site proof bypassed this raw replay's missing native -1 acceptance");
            } catch (IOException expected) {}
            choice.removeTag("siteNativeAccepted");
            prototype(RAW_ID, new Controller(11));
            choice.setInteger("id", PORT_ID);
            choice.setInteger("facing", ForgeDirection.SOUTH.ordinal());
            try (var directional = HologramNativeTargetPlan.compile(RAW_ID, ExtendedFacing.DEFAULT, signal, config)) {
                SimpleAssert.eq(
                    (1 << ForgeDirection.NORTH.ordinal()) | (1 << ForgeDirection.SOUTH.ordinal()),
                    directional.facingMask(1, 0, 0, new ItemStack(block, 1, PORT_ID)),
                    "selected position proves native legal directions without a declaration adapter");
                SimpleAssert.that(
                    directional.cells()
                        .stream()
                        .anyMatch(cell -> cell.dx() == 1 && cell.facing() == ForgeDirection.SOUTH.ordinal()),
                    "explicit direction is applied after the native constructor resets its default");
            }
            choice.setInteger("facing", ForgeDirection.UP.ordinal());
            try {
                HologramNativeTargetPlan.compile(RAW_ID, ExtendedFacing.DEFAULT, signal, config);
                throw new AssertionError("native coordinate rejected UP but the selected hatch rotated anyway");
            } catch (IOException expected) {}
            choice.setInteger("facing", -1);
            try (var restored = HologramNativeTargetPlan.compile(RAW_ID, ExtendedFacing.DEFAULT, signal, config)) {
                SimpleAssert.that(
                    restored.cells()
                        .stream()
                        .anyMatch(cell -> cell.dx() == 1 && cell.facing() == ForgeDirection.NORTH.ordinal()),
                    "restoring direction uses the native default");
            }
            prototype(RAW_ID, new Controller(8));
            var required = HologramNativeTargetPlan
                .compile(RAW_ID, ExtendedFacing.DEFAULT, signal, new NBTTagCompound());
            SimpleAssert.that(
                required.cells()
                    .stream()
                    .anyMatch(
                        cell -> cell.material() != null && cell.material()
                            .getItemDamage() == MUFFLER_ID),
                "EBF native Muffler.newAny remains mandatory without an optional-hatch preset");
            SimpleAssert.that(
                ((Controller) required.context()).passes <= 3,
                "required native muffler does not stall on zero placement rounds");
            NBTTagCompound preset = new NBTTagCompound();
            preset.setBoolean("presetActive", true);
            preset.setInteger("hatchTier", 1);
            prototype(ID, new Controller(0));
            var unformed = HologramNativeTargetPlan.compile(
                ID,
                ExtendedFacing.DEFAULT,
                HologramNativeTargetPlan.canonicalTrigger(1, new NBTTagCompound()),
                preset);
            SimpleAssert.that(
                !unformed.nativeFormed() && !unformed.cells()
                    .isEmpty(),
                "unformed diagnostics do not erase valid target geometry");
            verifyFrozenCasingChoices(block);
        } finally {
            GregTechAPI.sBlockMachines = oldBlock;
            GregTechAPI.METATILEENTITIES[ID] = oldId;
            GregTechAPI.METATILEENTITIES[RAW_ID] = oldController;
            GregTechAPI.METATILEENTITIES[PORT_ID] = oldPort;
            GregTechAPI.METATILEENTITIES[REJECT_ID] = oldReject;
            GregTechAPI.METATILEENTITIES[MUFFLER_ID] = oldMuffler;
            if (addedMapping) {
                nativeNames.remove(BaseMetaTileEntity.class);
                nativeClasses.remove(fixtureName);
            }
        }
    }

    private static void verifyRawPresetSelection(ItemStack signal, NBTTagCompound channels) throws IOException {
        NBTTagCompound settings = new NBTTagCompound();
        settings.setBoolean("presetActive", true);
        settings.setInteger("hatchTier", 1);
        settings.setTag(
            "hatchProfile",
            HologramHatchPreferences.encode(
                java.util.Arrays.asList(
                    new HologramHatchPreferences.Choice(
                        "role.OutputHatch",
                        PORT_ID,
                        HologramHatchPreferences.machineItem(),
                        "raw_port"),
                    new HologramHatchPreferences.Choice(
                        "role.Energy",
                        REJECT_ID,
                        HologramHatchPreferences.machineItem(),
                        "raw_reject"))));
        for (int sectors : new int[] { 2, 5 }) {
            NBTTagCompound resized = (NBTTagCompound) channels.copy();
            resized.setInteger("ore_center_sectors", sectors);
            var trigger = HologramNativeTargetPlan.canonicalTrigger(signal.stackSize, resized);
            try (var compiled = HologramNativeTargetPlan.compile(RAW_ID, ExtendedFacing.DEFAULT, trigger, settings)) {
                SimpleAssert.that(
                    compiled.cells()
                        .stream()
                        .anyMatch(cell -> cell.dx() == 2 + sectors),
                    "the same hatch preset retains each structure's native dimensions");
                SimpleAssert.that(
                    compiled.cells()
                        .stream()
                        .anyMatch(
                            cell -> cell.dx() == 1 && cell.material() != null
                                && cell.material()
                                    .getItemDamage() == PORT_ID),
                    "the selected raw hatch survives the native output port check");
                SimpleAssert.eq(
                    HologramHatchPreferences.RESULT_PREFIX + "0 1",
                    compiled.selectionResult(settings),
                    "an unsupported model is reported without discarding the compatible one");
            }
        }
        try (var retained = HologramNativeTargetPlan.begin(RAW_ID, ExtendedFacing.DEFAULT, signal, settings)) {
            retained.installedHatchSource(
                at -> at.x() == 1 && at.y() == 0 && at.z() == 0 ? new HologramProjectorProbe.InstalledHatch(
                    new ItemStack(GregTechAPI.sBlockMachines, 1, PORT_ID),
                    ForgeDirection.EAST.ordinal()) : null);
            while (!retained.advance(Long.MAX_VALUE)) {}
            SimpleAssert.that(
                retained.cells()
                    .stream()
                    .anyMatch(
                        cell -> cell.dx() == 1 && cell.material() != null
                            && cell.material()
                                .getItemDamage() == PORT_ID
                            && cell.facing() == ForgeDirection.EAST.ordinal()),
                "the preset retains the installed native model and facing");
        }
        var restored = withShell(settings, new HologramNativeTargetPlan.Offset(1, 0, 0), "minecraft:stone", 0);
        try (var target = HologramNativeTargetPlan.compile(RAW_ID, ExtendedFacing.DEFAULT, signal, restored)) {
            SimpleAssert.eq(0L, selectedPorts(target), "a raw optional hatch restores to its proved casing");
            var cell = target.executionCells()
                .stream()
                .filter(row -> row.dx() == 1)
                .findFirst()
                .orElseThrow(AssertionError::new);
            SimpleAssert.eq(Blocks.stone, cell.block(), "the raw default casing is also the execution cell");
            SimpleAssert.that(
                target.offersAtOffset(1, 0, 0)
                    .stream()
                    .anyMatch(candidate -> Block.getBlockFromItem(candidate.getItem()) == Blocks.stone),
                "a raw native position exposes its legal casing as a choice");
        }
    }

    private static void verifyFrozenCasingChoices(Block machines) throws IOException {
        prototype(RAW_ID, new Controller(14));
        prototype(
            REJECT_ID,
            new gregtech.api.metatileentity.implementations.MTEHatchOutput(
                "frozen_upgraded_output",
                2,
                new String[0],
                new ITexture[0][][]));
        ItemStack signal = HologramNativeTargetPlan.canonicalTrigger(1, new NBTTagCompound());
        java.util.List<HologramNativeTargetPlan.Cell> actual = new java.util.ArrayList<>();
        try (var generated = HologramNativeTargetPlan
            .compile(RAW_ID, ExtendedFacing.DEFAULT, signal, new NBTTagCompound())) {
            SimpleAssert.eq(
                2,
                generated.cells()
                    .size(),
                "native optional-hatch fixture has two casing positions");
            for (var cell : generated.cells()) {
                int meta = actual.isEmpty() ? 7 : 11;
                SimpleAssert.eq(Blocks.wool, cell.block(), "native default optional position is a casing");
                actual.add(
                    new HologramNativeTargetPlan.Cell(
                        cell.dx(),
                        cell.dy(),
                        cell.dz(),
                        Blocks.wool,
                        meta,
                        new ItemStack(Blocks.wool, 1, meta),
                        -1,
                        null,
                        null,
                        cell.element(),
                        signal,
                        false));
            }
        }
        var site = new NBTTagCompound();
        site.setBoolean("siteKnown", true);
        site.setInteger("main", 1);
        var at = actual.get(0);
        try (var target = frozenTarget(actual, site, new net.minecraft.nbt.NBTTagList())) {
            var offers = target.offers(
                target.cells()
                    .get(0));
            SimpleAssert.that(
                offers.stream()
                    .anyMatch(stack -> stack.getItemDamage() == PORT_ID),
                "ordinary frozen casing exposes its native hatch offers");
            var world = (HologramNativePreviewWorld) target.controller()
                .getWorldObj();
            int x = target.controller().xCoord + at.dx(), y = target.controller().yCoord + at.dy(),
                z = target.controller().zCoord + at.dz();
            ItemStack material = world.materialAt(x, y, z)
                .copy();
            SimpleAssert.that(
                target.facingMask(at.dx(), at.dy(), at.dz(), new ItemStack(machines, 1, PORT_ID)) != 0,
                "ordinary frozen casing proves candidate hatch directions before selection");
            SimpleAssert.eq(Blocks.wool, world.getBlock(x, y, z), "candidate proof restores casing block");
            SimpleAssert.eq(7, world.getBlockMetadata(x, y, z), "candidate proof restores casing metadata");
            SimpleAssert.eq(null, world.getTileEntity(x, y, z), "candidate proof removes its temporary hatch");
            SimpleAssert.that(
                ItemStack.areItemStacksEqual(material, world.materialAt(x, y, z)),
                "candidate proof restores exact paid material");
        }
        var choice = new NBTTagCompound();
        choice.setInteger("x", at.dx());
        choice.setInteger("y", at.dy());
        choice.setInteger("z", at.dz());
        choice.setInteger("id", PORT_ID);
        choice.setInteger("facing", -1);
        var choices = new net.minecraft.nbt.NBTTagList();
        choices.appendTag(choice);
        java.util.List<HologramNativeTargetPlan.Cell> installed;
        int originalFacing;
        try (var added = frozenTarget(actual, site, choices)) {
            var hatch = added.cells()
                .get(0);
            SimpleAssert.eq(
                PORT_ID,
                hatch.material()
                    .getItemDamage(),
                "frozen casing accepts a native placed hatch");
            SimpleAssert.that(
                hatch.facing() >= 0 && hatch.facing() < 6,
                "automatic casing-to-hatch uses the native placed facing");
            SimpleAssert.eq(
                11,
                added.cells()
                    .get(1)
                    .metadata(),
                "adding a hatch preserves the other mixed casing");
            installed = new java.util.ArrayList<>(added.cells());
            originalFacing = hatch.facing();
        }
        var installedSite = (NBTTagCompound) site.copy();
        installedSite.setTag("nativeHatchChoices", choices.copy());
        choice.setInteger("id", REJECT_ID);
        try (var upgraded = frozenTarget(installed, installedSite, choices)) {
            SimpleAssert.eq(
                REJECT_ID,
                upgraded.cells()
                    .get(0)
                    .material()
                    .getItemDamage(),
                "frozen installed hatch accepts a native new model");
            SimpleAssert.eq(
                11,
                upgraded.cells()
                    .get(1)
                    .metadata(),
                "model replacement preserves unrelated casing");
        }
        choice.setInteger("id", PORT_ID);
        choice.setInteger("facing", (originalFacing + 1) % 6);
        try (var rotated = frozenTarget(installed, installedSite, choices)) {
            SimpleAssert.eq(
                (originalFacing + 1) % 6,
                rotated.cells()
                    .get(0)
                    .facing(),
                "frozen native hatch rotates without changing its model");
            SimpleAssert.eq(
                PORT_ID,
                rotated.cells()
                    .get(0)
                    .material()
                    .getItemDamage(),
                "rotation keeps exact native model");
            SimpleAssert.eq(
                11,
                rotated.cells()
                    .get(1)
                    .metadata(),
                "rotation preserves unrelated casing");
        }
        try (var returned = frozenTarget(actual, site, new net.minecraft.nbt.NBTTagList())) {
            SimpleAssert.eq(
                Blocks.wool,
                returned.cells()
                    .get(0)
                    .block(),
                "removing an added choice returns the original casing");
            SimpleAssert.eq(
                7,
                returned.cells()
                    .get(0)
                    .metadata(),
                "return retains the actual mixed casing material");
            SimpleAssert.eq(
                11,
                returned.cells()
                    .get(1)
                    .metadata(),
                "return preserves the other actual casing");
        }
        SimpleAssert.eq(
            Blocks.wool,
            actual.get(0)
                .block(),
            "native edits never mutate the adopted source cells");
    }

    private static void verifyRepeatedPresetSlots(ItemStack signal) throws IOException {
        ItemStack model = new ItemStack(GregTechAPI.sBlockMachines, 1, PORT_ID);
        NBTTagCompound config = new NBTTagCompound();
        config.setBoolean("presetActive", true);
        config.setInteger("hatchTier", 1);
        config.setTag(
            "hatchProfile",
            HologramHatchPreferences.encode(
                java.util.Collections.singletonList(
                    new HologramHatchPreferences.Choice(
                        "role.OutputHatch",
                        PORT_ID,
                        HologramHatchPreferences.machineItem(),
                        "raw_port"))));

        var installed = new java.util.HashMap<Integer, Integer>();
        var source = new HologramNativePreviewItems(config, java.util.Collections.emptySet(), () -> installed);
        source.position("1:0:0");
        SimpleAssert.that(
            source.takeOne(model, true) && source.takeOne(model, true),
            "native probes at one position do not consume its allocation");
        installed.put(PORT_ID, 1);
        SimpleAssert.that(source.takeOne(model, false), "StructureLib can confirm the already placed hatch");
        source.position("2:0:0");
        SimpleAssert.that(!source.takeOne(model, true), "the same model is unavailable at the next free port");

        prototype(RAW_ID, new Controller(16));
        try (var plan = HologramNativeTargetPlan.compile(RAW_ID, ExtendedFacing.DEFAULT, signal, config)) {
            SimpleAssert.eq(1L, selectedPorts(plan), "a native requirement of two still auto-places one exact model");
            SimpleAssert.eq(
                HologramHatchPreferences.RESULT_PREFIX + "1 0",
                plan.selectionResult(config),
                "the second missing requirement is reported");
            NBTTagList rows = new NBTTagList();
            for (int x : new int[] { 1, 2 }) {
                NBTTagCompound row = new NBTTagCompound();
                row.setInteger("x", x);
                row.setInteger("y", 0);
                row.setInteger("z", 0);
                row.setInteger("id", PORT_ID);
                row.setInteger("facing", -1);
                rows.appendTag(row);
            }
            NBTTagCompound manual = (NBTTagCompound) config.copy();
            manual.setTag("nativeHatchChoices", rows);
            SimpleAssert.that(
                plan.reviseChoices(manual, config, ignored -> {}),
                "native slot adapter accepts manual overrides");
            SimpleAssert.eq(2L, selectedPorts(plan), "the native adapter retains both explicit positions");
            SimpleAssert
                .that(plan.reviseChoices(config, manual, ignored -> {}), "native slot adapter restores the profile");
            SimpleAssert.eq(1L, selectedPorts(plan), "recomputing a preset restores surplus optional casings");
        }
        var shell = new HologramNativeTargetPlan.Offset(1, 0, 0);
        var manualShell = withShell(config, shell, "minecraft:wool", 7);
        try (var plan = HologramNativeTargetPlan.compile(RAW_ID, ExtendedFacing.DEFAULT, signal, manualShell)) {
            var casing = plan.executionCells()
                .stream()
                .filter(cell -> cell.dx() == 1)
                .findFirst()
                .orElseThrow(AssertionError::new);
            SimpleAssert.eq(7, casing.metadata(), "a native-provider slot keeps the exact manual casing");
            SimpleAssert.eq(1L, selectedPorts(plan), "the automatic model uses another compatible slot");
            SimpleAssert.eq(
                0,
                plan.defaultCasingAt(1, 0, 0)
                    .getItemDamage(),
                "the default casing remains the native baseline after a manual edit");
        }
        prototype(RAW_ID, new Controller(6));
    }

    private static void verifyShellsDuringNativeReplay(ItemStack signal) throws IOException {
        prototype(RAW_ID, new Controller(17));
        try {
            NBTTagCompound preset = new NBTTagCompound();
            preset.setBoolean("presetActive", true);
            preset.setInteger("hatchTier", 1);
            preset.setTag(
                "hatchProfile",
                HologramHatchPreferences.encode(
                    Collections.singletonList(
                        new HologramHatchPreferences.Choice(
                            "role.OutputHatch",
                            PORT_ID,
                            HologramHatchPreferences.machineItem(),
                            "raw_port"))));
            var sampleWorld = HologramResourceWorld.declarations(GregTechAPI.sBlockMachines, 0);
            var sampleTile = new BaseMetaTileEntity();
            sampleTile.yCoord = 128;
            sampleTile.setWorldObj(sampleWorld);
            sampleWorld.tile = sampleTile;
            sampleTile.setInitialValuesAsNBT(null, (short) RAW_ID);
            sampleWorld.isRemote = true;
            var previousReject = GregTechAPI.METATILEENTITIES[REJECT_ID];
            try {
                prototype(
                    REJECT_ID,
                    new gregtech.api.metatileentity.implementations.MTEHatchOutput(
                        "sample_upgraded_output",
                        2,
                        new String[0],
                        new ITexture[0][][]));
                com.miaokatze.gtmb.client.hologram.HologramSampleReplacementRegression.declared(
                    new ItemStack(GregTechAPI.sBlockMachines, 1, RAW_ID),
                    sampleTile,
                    preset.getCompoundTag("hatchProfile"),
                    PORT_ID,
                    new ItemStack(GregTechAPI.sBlockMachines, 1, REJECT_ID));
            } finally {
                GregTechAPI.METATILEENTITIES[REJECT_ID] = previousReject;
            }
            HologramNativeTargetPlan.Offset optional, required;
            try (var stocked = HologramNativeTargetPlan.compile(RAW_ID, ExtendedFacing.DEFAULT, signal, preset)) {
                optional = hatchOffset(stocked, PORT_ID);
                required = hatchOffset(stocked, MUFFLER_ID);
                SimpleAssert.eq(
                    null,
                    stocked.defaultCasingAt(required.x(), required.y(), required.z()),
                    "a native hatch-only position has no casing to restore");
            }
            var replace = withShell(preset, optional, "minecraft:wool", 7);
            try (var edited = HologramNativeTargetPlan.compile(RAW_ID, ExtendedFacing.DEFAULT, signal, replace)) {
                var row = edited.executionCells()
                    .stream()
                    .filter(cell -> cell.dx() == optional.x() && cell.dy() == optional.y() && cell.dz() == optional.z())
                    .findFirst()
                    .orElseThrow(AssertionError::new);
                SimpleAssert.eq(Blocks.wool, row.block(), "the native replay does not refill the chosen casing");
                SimpleAssert.eq(7, row.metadata(), "final execution adopts the same casing variant");
                SimpleAssert.eq(required, hatchOffset(edited, MUFFLER_ID), "required hatch survives a casing choice");
            }
            var clear = withShell(new NBTTagCompound(), optional, "minecraft:wool", 7);
            try (var defaults = HologramNativeTargetPlan.compile(RAW_ID, ExtendedFacing.DEFAULT, signal, clear)) {
                SimpleAssert
                    .eq(0L, selectedPorts(defaults), "native default rebuild removes all optional preset hatches");
                SimpleAssert
                    .eq(required, hatchOffset(defaults, MUFFLER_ID), "default rebuild keeps the mandatory hatch");
            }
            try (var invalid = HologramNativeTargetPlan
                .compile(RAW_ID, ExtendedFacing.DEFAULT, signal, withShell(preset, required, "minecraft:wool", 7))) {
                throw new AssertionError("A casing replaced a mandatory native hatch");
            } catch (IOException expected) {
                SimpleAssert.that(
                    expected.getMessage()
                        .contains("外壳"),
                    "the native rejection explains the invalid shell");
            }
        } finally {
            prototype(RAW_ID, new Controller(6));
        }
    }

    private static HologramNativeTargetPlan.Offset hatchOffset(HologramNativeTargetPlan plan, int meta) {
        var row = plan.cells()
            .stream()
            .filter(
                cell -> cell.material() != null && cell.material()
                    .getItem() instanceof gregtech.common.blocks.ItemMachines
                    && cell.material()
                        .getItemDamage() == meta)
            .findFirst()
            .orElseThrow(AssertionError::new);
        return new HologramNativeTargetPlan.Offset(row.dx(), row.dy(), row.dz());
    }

    private static NBTTagCompound withShell(NBTTagCompound settings, HologramNativeTargetPlan.Offset offset,
        String item, int meta) {
        var result = (NBTTagCompound) settings.copy();
        var row = new NBTTagCompound();
        row.setInteger("x", offset.x());
        row.setInteger("y", offset.y());
        row.setInteger("z", offset.z());
        row.setString("item", item);
        row.setInteger("meta", meta);
        var choices = new NBTTagList();
        choices.appendTag(row);
        result.setTag(HologramStockNativeWire.REPLACEMENT_CHOICES, choices);
        return result;
    }

    private static long selectedPorts(HologramNativeTargetPlan plan) {
        return plan.cells()
            .stream()
            .filter(
                cell -> cell.material() != null && cell.material()
                    .getItem() instanceof gregtech.common.blocks.ItemMachines
                    && cell.material()
                        .getItemDamage() == PORT_ID)
            .count();
    }

    private static HologramNativeTargetPlan frozenTarget(java.util.List<HologramNativeTargetPlan.Cell> cells,
        NBTTagCompound site, net.minecraft.nbt.NBTTagList choices) throws IOException {
        var config = (NBTTagCompound) site.copy();
        config.setTag("nativeHatchChoices", choices.copy());
        HologramNativeTargetPlan target = HologramNativeTargetPlan.begin(
            RAW_ID,
            ExtendedFacing.DEFAULT,
            HologramNativeTargetPlan.canonicalTrigger(1, config.getCompoundTag("channels")),
            config,
            cells,
            site);
        try {
            target.advance(Long.MAX_VALUE);
            return target;
        } catch (IOException | RuntimeException | LinkageError failure) {
            target.close();
            throw failure;
        }
    }

    public static final class Controller extends MTEEnhancedMultiBlockBase<Controller>
        implements ISurvivalConstructable, INEIPreviewModifier {

        static int nativeCalls;
        final int mode;
        int passes, started, completed;
        private IStructureDefinition<Controller> mufflerDefinition;

        Controller(int mode) {
            super("gtmb_native_target_fixture");
            this.mode = mode;
        }

        public NBTTagCompound getProjectionHatchPreset(ItemStack ignored) {
            if (mode != 16) return null;
            NBTTagCompound preset = new NBTTagCompound();
            preset.setBoolean("directConstruct", true);
            preset.setInteger("slotLimit", 3);
            preset.setInteger("casingTexture", 11);
            NBTTagList required = new NBTTagList();
            for (int i = 0; i < 2; i++) required
                .appendTag(new ItemStack(GregTechAPI.sBlockMachines, 1, PORT_ID).writeToNBT(new NBTTagCompound()));
            preset.setTag("requiredHatchModels", required);
            return preset;
        }

        @Override
        public IStructureDefinition<Controller> getStructureDefinition() {
            if (mode == 15) {
                if (mufflerDefinition == null) mufflerDefinition = IStructureDefinition.<Controller>builder()
                    .addShape("shell", new String[][] { { "s" } })
                    .addShape("legacy_port", new String[][] { { "h" } })
                    .addElement('s', new IStructureElementNoPlacement<Controller>() {

                        @Override
                        public boolean check(Controller machine, World world, int x, int y, int z) {
                            return world.getBlock(x, y, z) == Blocks.wool;
                        }

                        @Override
                        public boolean spawnHint(Controller machine, World world, int x, int y, int z,
                            ItemStack signal) {
                            return false;
                        }

                        @Override
                        public boolean placeBlock(Controller machine, World world, int x, int y, int z,
                            ItemStack signal) {
                            SimpleAssert.that(
                                !ChannelDataAccessor.hasSubChannel(signal, "ore_center_sectors"),
                                "an unobserved layout channel does not inherit the tool default");
                            int color = signal.stackSize + ChannelDataAccessor.getChannelData(signal, "shell_tint");
                            return world.setBlock(x, y, z, Blocks.wool, color, 0);
                        }
                    })
                    .addElement(
                        'h',
                        (IStructureElementCheckOnly<Controller>) (machine, world, x, y,
                            z) -> world.getTileEntity(x, y, z) instanceof IGregTechTileEntity hatch
                                && hatch.getMetaTileID() == PORT_ID)
                    .build();
                return mufflerDefinition;
            }
            if (mode != 8 && mode != 13) return null;
            if (mufflerDefinition == null)
                mufflerDefinition = com.gtnewhorizon.structurelib.structure.StructureDefinition.<Controller>builder()
                    .addShape("required_muffler", new String[][] { { "m" } })
                    .addElement(
                        'm',
                        mode == 13
                            ? com.gtnewhorizon.structurelib.structure.StructureUtility.withChannel(
                                "shell",
                                com.gtnewhorizon.structurelib.structure.StructureUtility.ofBlockAnyMeta(Blocks.wool))
                            : gregtech.api.enums.HatchElement.Muffler.<Controller>newAny(11, 2))
                    .build();
            return mufflerDefinition;
        }

        @Override
        public int survivalConstruct(ItemStack signal, int budget, ISurvivalBuildEnvironment env) {
            if (mode == 15) throw new AssertionError("Observed pieces must not run the trigger constructor");
            passes++;
            nativeCalls++;
            if (started > 0) return 0;
            World world = getBaseMetaTileEntity().getWorld();
            if (mode == 14 || mode == 17) {
                var element = com.gtnewhorizon.structurelib.structure.StructureUtility.ofChain(
                    gregtech.api.enums.HatchElement.OutputHatch.<Controller>newAny(11, 2),
                    com.gtnewhorizon.structurelib.structure.StructureUtility.<Controller>ofBlockAnyMeta(Blocks.wool));
                for (int x : new int[] { 1, 2 }) {
                    visited(world, x, element);
                    if (!world.isAirBlock(x, 128, 0)) continue;
                    ItemStack hatch = new ItemStack(GregTechAPI.sBlockMachines, 1, PORT_ID);
                    if (mode == 17 && passes > 1
                        && env.getSource()
                            .takeOne(hatch, true)) {
                        placeHatch(world, x, PORT_ID);
                        SimpleAssert.that(
                            env.getSource()
                                .takeOne(hatch, false),
                            "the native replay commits the placement");
                    } else world.setBlock(x, 128, 0, Blocks.wool, 0, 2);
                }
                if (mode == 17) {
                    visited(world, 3, gregtech.api.enums.HatchElement.Muffler.<Controller>newAny(11, 2));
                    if (world.isAirBlock(3, 128, 0)) placeHatch(world, 3, MUFFLER_ID);
                }
                return -1;
            }
            if (mode == 8 || mode == 13) {
                // Use StructureLib's actual V2 walker: it owns definition/piece/offset/facing in the element env.
                return getStructureDefinition().survivalBuild(
                    this,
                    signal,
                    "required_muffler",
                    world,
                    getExtendedFacing(),
                    1,
                    128,
                    0,
                    0,
                    0,
                    0,
                    budget,
                    env,
                    false);
            }
            if (mode == 7) {
                world.setBlock(1, 128, 0, Blocks.water, 0, 2);
                world.setBlock(2, 128, 0, Blocks.water, 0, 2);
                world.setBlock(3, 128, 0, Blocks.water, 0, 2);
                var water = com.gtnewhorizon.structurelib.structure.StructureUtility
                    .<Controller>ofBlock(Blocks.water, 0);
                visited(
                    world,
                    1,
                    com.gtnewhorizon.structurelib.structure.StructureUtility
                        .ofChain(water, com.gtnewhorizon.structurelib.structure.StructureUtility.<Controller>isAir()));
                visited(world, 2, water);
                return -1;
            }
            if (mode == 11) {
                world.setBlock(1, 128, 0, GregTechAPI.sBlockMachines, 0, 2);
                var port = (IGregTechTileEntity) world.getTileEntity(1, 128, 0);
                port.setInitialValuesAsNBT(null, (short) PORT_ID);
                port.setFrontFacing(ForgeDirection.NORTH);
                visited(
                    world,
                    1,
                    new com.gtnewhorizon.structurelib.structure.IStructureElementNoPlacement<Controller>() {

                        @Override
                        public boolean check(Controller context, World owned, int x, int y, int z) {
                            return owned.getTileEntity(x, y, z) instanceof IGregTechTileEntity hatch
                                && hatch.getMetaTileID() == PORT_ID
                                && (hatch.getFrontFacing() == ForgeDirection.NORTH
                                    || hatch.getFrontFacing() == ForgeDirection.SOUTH);
                        }

                        @Override
                        public boolean spawnHint(Controller context, World owned, int x, int y, int z,
                            ItemStack trigger) {
                            return false;
                        }
                    });
                return -1;
            }
            if (mode == 10) {
                world.setBlock(1, 128, 0, Blocks.stone, 0, 2);
                world.setBlockToAir(1, 128, 0);
                return 1;
            }
            if (mode == 6 || mode == 9) {
                var tile = world.getTileEntity(1, 128, 0);
                if (!(tile instanceof IGregTechTileEntity gt) || gt.getMetaTileID() != PORT_ID)
                    world.setBlock(1, 128, 0, Blocks.stone, 0, 2);
                if (mode == 9 && tile instanceof IGregTechTileEntity gt && gt.getMetaTileID() == PORT_ID)
                    gt.setInitialValuesAsNBT(null, (short) REJECT_ID);
                int sectors = com.gtnewhorizon.structurelib.alignment.constructable.ChannelDataAccessor
                    .getChannelData(signal, "ore_center_sectors");
                world.setBlock(sectors + 2, 128, 0, Blocks.stone, 0, 2);
                return -1;
            }
            if (mode == 2) return 0;
            if (mode == 12) return -2;
            if (mode == 3) return -3;
            if (mode == 4) throw new IllegalStateException("fixture failure");
            if (mode == 1) {
                world.setBlock(9, 128, 0, Blocks.stone, 0, 3);
                return -2;
            }
            if (passes == 1) {
                place(env, world, 1, "first");
                place(env, world, 2, "second");
                return 2;
            }
            if (passes <= 133) return 0;
            world.setBlockToAir(1, 128, 0);
            place(env, world, 1, "replacement");
            return -1;
        }

        private static void placeHatch(World world, int x, int id) {
            world.setBlock(x, 128, 0, GregTechAPI.sBlockMachines, 0, 2);
            var hatch = (IGregTechTileEntity) world.getTileEntity(x, 128, 0);
            hatch.setInitialValuesAsNBT(null, (short) id);
            hatch.setFrontFacing(ForgeDirection.NORTH);
        }

        private static void place(ISurvivalBuildEnvironment env, World world, int x, String label) {
            ItemStack material = new ItemStack(Blocks.stone, 1, 0);
            NBTTagCompound tag = new NBTTagCompound();
            tag.setString("nativeMaterial", label);
            material.setTagCompound(tag);
            SimpleAssert.that(
                env.getSource()
                    .takeOne(material, true),
                "native source simulates the exact item");
            world.setBlock(x, 128, 0, Blocks.stone, 0, 3);
            SimpleAssert.that(
                env.getSource()
                    .takeOne(material, false),
                "native source confirms the exact item");
        }

        @Override
        public void construct(ItemStack signal, boolean hints) {
            if (mode == 15) throw new AssertionError("Observed pieces must not run the trigger constructor");
            if (mode == 16) {
                World world = getBaseMetaTileEntity().getWorld();
                var element = com.gtnewhorizon.structurelib.structure.StructureUtility.ofChain(
                    gregtech.api.enums.HatchElement.OutputHatch.<Controller>newAny(11, 2),
                    com.gtnewhorizon.structurelib.structure.StructureUtility.<Controller>ofBlockAnyMeta(Blocks.wool));
                for (int x = 1; x <= 3; x++) {
                    world.setBlock(x, 128, 0, Blocks.wool, 0, 2);
                    visited(world, x, element);
                }
                return;
            }
            if (mode == 12) {
                World world = getBaseMetaTileEntity().getWorld();
                // A creative constructor may refuse an installed tile and return void without replacing it.
                if (world.getTileEntity(1, 128, 0) == null) world.setBlock(1, 128, 0, Blocks.stone, 0, 2);
                return;
            }
            if (mode == 6 || mode == 7 || mode == 8 || mode == 9 || mode == 13 || mode == 14 || mode == 17) return;
            getBaseMetaTileEntity().getWorld()
                .setBlock(hints ? 7 : 3, 128, 0, hints ? Blocks.glass : Blocks.gold_block, 0, 3);
        }

        @Override
        public void onPreviewConstruct(ItemStack signal) {
            started++;
        }

        @Override
        public void onPreviewStructureComplete(ItemStack signal) {
            completed++;
            if (mode == 6 || mode == 9) {
                World world = getBaseMetaTileEntity().getWorld();
                world.setBlock(1, 128, 0, GregTechAPI.sBlockMachines, 0, 2);
                BaseMetaTileEntity port = (BaseMetaTileEntity) world.getTileEntity(1, 128, 0);
                port.setInitialValuesAsNBT(null, (short) PORT_ID);
                return;
            }
            getBaseMetaTileEntity().getWorld()
                .setBlock(8, 128, 0, Blocks.glass, 0, 3);
        }

        @Override
        public boolean checkStructure(boolean reset, IGregTechTileEntity tile) {
            return mMachine = false;
        }

        @Override
        protected MultiblockTooltipBuilder createTooltip() {
            return new MultiblockTooltipBuilder();
        }

        @Override
        public IMetaTileEntity newMetaEntity(IGregTechTileEntity tile) {
            return new Controller(mode);
        }

        @Override
        public ITexture[] getTexture(IGregTechTileEntity tile, ForgeDirection side, ForgeDirection front, int color,
            boolean active, boolean redstone) {
            return new ITexture[0];
        }
    }
}
