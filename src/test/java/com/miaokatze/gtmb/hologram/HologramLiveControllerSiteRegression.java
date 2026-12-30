// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.util.Arrays;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.chunk.Chunk;

import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.StructureUtility;
import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;
import com.miaokatze.gtmb.testutil.SimpleAssert;

/** Exercises detached local projections with a live host that rejects structure-member reads. */
public final class HologramLiveControllerSiteRegression {

    public static void main(String[] args) {
        int rc = 0;
        try {
            if (!MinecraftTestBootstrap.enter(HologramLiveControllerSiteRegression.class, args)) return;
            net.minecraft.launchwrapper.Launch.classLoader
                .registerTransformer(HologramNativeSiteEventFixtureTransformer.class.getName());
            verify();
            System.out.println(
                "DetachedControllerProjection PASS: live reads stay at the anchor; native target and selected offers complete");
        } catch (Throwable failure) {
            failure.printStackTrace();
            rc = 1;
        }
        System.exit(rc);
    }

    public static final class Controller extends TileEntity implements IConstructable {

        @Override
        public void construct(ItemStack stack, boolean hints) {
            int[] offsets = { 1, 2, 3, 20 };
            for (int dx : offsets) worldObj.setBlock(xCoord + dx, yCoord, zCoord, Blocks.wool, 3, 3);
        }

        @Override
        public String[] getStructureDescription(ItemStack stack) {
            return new String[0];
        }
    }

    private static final class SiteWorld extends HologramResourceWorld {

        private boolean populated;

        SiteWorld() {
            super(Blocks.stone, 0);
            isRemote = true;
        }

        @Override
        boolean previewChunkExists(int x, int z) {
            return x == 0 && z == 0;
        }

        @Override
        public Chunk getChunkFromChunkCoords(int x, int z) {
            if (!previewChunkExists(x, z)) throw new AssertionError("forced unavailable chunk");
            return new Chunk(this, x, z);
        }

        @Override
        public boolean blockExists(int x, int y, int z) {
            return previewChunkExists(x >> 4, z >> 4);
        }

        private void requireAnchor(int x, int y, int z) {
            if (x != tile.xCoord || y != tile.yCoord || z != tile.zCoord) throw new AssertionError(
                "detached preview requested a live member at " + x + "," + y + "," + z + " populated=" + populated);
        }

        @Override
        public TileEntity getTileEntity(int x, int y, int z) {
            requireAnchor(x, y, z);
            return tile;
        }

        @Override
        public Block getBlock(int x, int y, int z) {
            requireAnchor(x, y, z);
            return Blocks.stone;
        }

        @Override
        public int getBlockMetadata(int x, int y, int z) {
            requireAnchor(x, y, z);
            return 0;
        }
    }

    private static void verifyCandidateRowIsolation() {
        ItemStack source = new ItemStack(Items.stick, 1, 2);
        NBTTagCompound variant = new NBTTagCompound();
        variant.setInteger("variant", 1);
        source.setTagCompound(variant);
        var element = StructureUtility.<Object>ofBlock(Blocks.wool, 3);
        var one = new HologramCapture.Cell(element, 1, 128, 0, new ItemStack(Items.stick), true);
        var two = new HologramCapture.Cell(element, 2, 128, 0, new ItemStack(Items.stick), true);
        var nativeOffers = IStructureElement.BlocksToPlace.create(source);
        HologramNativeStructurePreview.readCandidates(
            one,
            nativeOffers,
            false,
            java.util.Collections::emptyList,
            java.util.Collections::emptyList);
        HologramNativeStructurePreview.readCandidates(
            two,
            nativeOffers,
            false,
            java.util.Collections::emptyList,
            java.util.Collections::emptyList);
        SimpleAssert.that(
            one.candidateComplete && two.candidateComplete && one.candidates.size() == 1,
            "the production native offer reader retains a complete finite declaration");
        SimpleAssert.that(one.x != two.x, "native candidate rows retain their independent coordinates");
        one.candidates.get(0)
            .getTagCompound()
            .setInteger("variant", 9);
        source.getTagCompound()
            .setInteger("variant", 3);
        SimpleAssert.eq(
            1,
            two.candidates.get(0)
                .getTagCompound()
                .getInteger("variant"),
            "candidate inspection and native source mutation cannot alter another published row");
    }

    private static void verify() throws Exception {
        SiteWorld world = HologramResourceWorld.create(SiteWorld::new);
        Controller tile = new Controller();
        tile.setWorldObj(world);
        tile.xCoord = 2;
        tile.yCoord = 64;
        tile.zCoord = 4;
        world.tile = tile;
        SimpleAssert
            .that(HologramLocalControllerCapture.supports(tile), "formal controller route accepts constructable");
        for (boolean populated : new boolean[] { true, false }) {
            world.populated = populated;
            ItemStack tool = new ItemStack(Items.stick, 1);
            NBTTagCompound settings = HologramLocalControllerCapture.toolSettings(tool);
            try (HologramLocalControllerCapture capture = new HologramLocalControllerCapture(
                tile,
                0,
                2,
                tool,
                settings,
                "")) {
                var declared = HologramLocalControllerCapture.class.getDeclaredField("declared");
                declared.setAccessible(true);
                var nativeTarget = HologramLocalControllerCapture.class.getDeclaredField("nativeTarget");
                nativeTarget.setAccessible(true);
                SimpleAssert.that(
                    declared.get(capture) == null && nativeTarget.get(capture) == null,
                    "opening a capture for a frozen UI does not prepare declaration geometry");
                SimpleAssert.that(
                    capture.selectedOffersByOffset(1, 0, 0) == null,
                    "an unprepared option query stays lazy until explicit stepTarget");
                HologramControllerTarget.Projection target = null;
                for (int i = 0; i < 100 && target == null; i++) target = capture.stepTarget(128, 1000000000L);
                SimpleAssert.that(target != null, "formal target phase publishes");
                NBTTagCompound metadata = target.metadata();
                SimpleAssert.eq(
                    5,
                    target.cells()
                        .size(),
                    "four declared rows and a protected controller");
                SimpleAssert.eq(null, target.installedSite(), "detached target carries no installed-site rows");
                SimpleAssert.that(!metadata.hasKey("siteKnown"), "a preview holds no live-world proof");
                SimpleAssert.that(
                    metadata.getBoolean("projectionDataComplete") && !metadata.getBoolean("capturePending"),
                    "published native target is already complete without a whole-machine candidate pass");
                SimpleAssert.that(
                    capture.selectedOffers(
                        target.cells()
                            .get(0)
                            .anchor() ? 1 : 0)
                        != null,
                    "selected cell can lazily browse its declaration");
                var selected = target.cells()
                    .stream()
                    .filter(cell -> !cell.anchor())
                    .findFirst()
                    .get();
                var before = capture.selectedOffersByOffset(selected.dx(), selected.dy(), selected.dz());
                SimpleAssert.that(before != null, "selected frozen coordinates resolve their declaration");
                var targetRows = HologramLocalControllerCapture.class.getDeclaredField("targetCells");
                targetRows.setAccessible(true);
                var reordered = new java.util.ArrayList<>(target.cells());
                java.util.Collections.reverse(reordered);
                targetRows.set(capture, reordered);
                var after = capture.selectedOffersByOffset(selected.dx(), selected.dy(), selected.dz());
                SimpleAssert
                    .eq(before.role(), after.role(), "anchor/row order does not change selected declaration role");
                SimpleAssert
                    .eq(before.chosen(), after.chosen(), "anchor/row order does not change selected native offer");
                SimpleAssert.that(
                    capture.selectedOffersByOffset(999, 0, 0) == null,
                    "unrelated coordinates never inherit another row's offers");
                if (populated) verifyFrozenHatchProfile(selected);
            }
        }
        verifyCandidateRowIsolation();
        verifyLarge();
    }

    private static void verifyFrozenHatchProfile(HologramControllerTarget.Cell baseline) throws Exception {
        int id = 32573;
        var previous = gregtech.api.GregTechAPI.METATILEENTITIES[id];
        String key = "gtmb:frozen_profile_machines";
        var machines = (gregtech.common.blocks.ItemMachines) net.minecraft.item.Item.itemRegistry.getObject(key);
        if (machines == null) {
            int slot = 3897;
            while (slot > 3800
                && (Block.blockRegistry.containsId(slot) || net.minecraft.item.Item.itemRegistry.containsId(slot)))
                slot--;
            if (slot <= 3800) throw new AssertionError("No isolated native profile fixture registry slot");
            Block block = new Block(net.minecraft.block.material.Material.iron) {};
            machines = new gregtech.common.blocks.ItemMachines(block);
            Block.blockRegistry.addObject(slot, key, block);
            net.minecraft.item.Item.itemRegistry.addObject(slot, key, machines);
        }
        Block previousMachines = gregtech.api.GregTechAPI.sBlockMachines;
        try {
            gregtech.api.GregTechAPI.METATILEENTITIES[id] = new gregtech.api.metatileentity.implementations.MTEHatchOutput(
                "frozen_profile_output",
                2,
                new String[0],
                new gregtech.api.interfaces.ITexture[0][][]);
            ItemStack actual = new ItemStack(machines, 7, id);
            gregtech.api.GregTechAPI.sBlockMachines = Block.getBlockFromItem(machines);
            verifyRegisteredHatchDisplay(baseline, id);
            NBTTagCompound tag = new NBTTagCompound();
            tag.setString("callerOwnedState", "unchanged");
            actual.setTagCompound(tag);
            ItemStack original = actual.copy();
            NBTTagCompound options = new NBTTagCompound();
            options.setInteger("hatchTier", 2);
            options.setBoolean("hatchDowngrade", true);
            var profile = HologramLocalControllerCapture.captureNativeHatchProfile(
                Arrays.asList(actual, null, new ItemStack(Blocks.stone), actual.copy()),
                options);
            var entries = profile.getTagList("entries", 10);
            SimpleAssert.eq(1, entries.tagCount(), "native hatch profile groups only existing hatch items");
            SimpleAssert.eq(
                id,
                entries.getCompoundTagAt(0)
                    .getInteger("damage"),
                "profile retains the native hatch identity");
            SimpleAssert.eq(
                2,
                entries.getCompoundTagAt(0)
                    .getInteger("count"),
                "frozen profile counts occupied cells, not borrowed stack sizes");
            SimpleAssert.eq(2, profile.getInteger("tier"), "frozen profile keeps tier option");
            SimpleAssert.that(profile.getBoolean("downgrade"), "frozen profile keeps allowed downgrade option");
            SimpleAssert.that(
                ItemStack.areItemStacksEqual(original, actual),
                "profile construction never mutates actual item state");
            entries.getCompoundTagAt(0)
                .setInteger("count", 99);
            SimpleAssert.eq(
                2,
                HologramLocalControllerCapture.captureNativeHatchProfile(Arrays.asList(actual, actual.copy()), options)
                    .getTagList("entries", 10)
                    .getCompoundTagAt(0)
                    .getInteger("count"),
                "profiles do not retain mutable rows from a prior UI call");
        } finally {
            gregtech.api.GregTechAPI.sBlockMachines = previousMachines;
            gregtech.api.GregTechAPI.METATILEENTITIES[id] = previous;
        }
    }

    private static void verifyRegisteredHatchDisplay(HologramControllerTarget.Cell baseline, int meta) {
        long position = CoordinatePacker.pack(baseline.dx(), baseline.dy(), baseline.dz());
        var registered = HologramLocalControllerCapture.formedHatches(
            new int[] { baseline.dx(), baseline.dy(), baseline.dz(), meta, 5, 0, 0, 0, meta, 5, baseline.dx(),
                baseline.dy() + 1, baseline.dz(), meta, 6 });
        SimpleAssert.eq(1, registered.size(), "a registered hatch must be inside the structure and have a valid face");
        SimpleAssert.that(
            HologramLocalControllerCapture.formedHatches(new int[] { 1, 0, 0, meta })
                .isEmpty(),
            "a truncated observation never publishes a partial hatch");
        var shown = HologramLocalControllerCapture.showFormedHatch(baseline, registered.get(position), null);
        int baseType = gregtech.api.GregTechAPI.METATILEENTITIES[meta].getTileEntityBaseType();
        SimpleAssert.that(baseType != 0, "this output hatch must expose a non-zero native base block");
        SimpleAssert.eq(baseType, shown.meta(), "formed hatch current metadata must match native placement");
        SimpleAssert.eq(baseType, shown.wantMeta(), "formed hatch target metadata must match native placement");
        for (int side = 0; side < 6; side++) {
            var face = HologramLocalControllerCapture
                .showFormedHatch(baseline, new HologramLocalControllerCapture.FormedHatch(meta, side), null);
            SimpleAssert.that(
                face.targetFacing() == side && face.actualFacing() == side
                    && face.meta() == baseType
                    && face.wantMeta() == baseType
                    && face.targetStack()
                        .getItemDamage() == meta,
                "item model, block base and facing are independent on side " + side);
        }
        SimpleAssert.that(
            baseline.targetBlock() == Blocks.wool && baseline.localObservationMissing()
                && shown.x() == baseline.x()
                && shown.y() == baseline.y()
                && shown.z() == baseline.z()
                && shown.kind() == baseline.kind()
                && !shown.localObservationMissing(),
            "the installed hatch view keeps the declared position and leaves original geometry intact");
        SimpleAssert.that(
            shown.actualStack()
                .getItemDamage() == meta && ItemStack.areItemStacksEqual(shown.actualStack(), shown.targetStack())
                && shown.actualFacing() == 5
                && shown.targetFacing() == 5
                && shown.actualDisplay()
                    .getInteger("facing") == 5
                && shown.targetDisplay()
                    .getInteger("facing") == 5
                && !shown.tag()
                    .hasKey("pinScope"),
            "the formed baseline displays the registered model and face without creating a player target choice");
    }

    public static final class LargeController extends TileEntity
        implements com.gtnewhorizon.structurelib.alignment.constructable.ISurvivalConstructable {

        static boolean unsupported, emptyNative;
        private int generated;

        @Override
        public int survivalConstruct(ItemStack signal, int budget,
            com.gtnewhorizon.structurelib.structure.ISurvivalBuildEnvironment env) {
            if (unsupported) return -2;
            if (emptyNative && generated >= 10000) return 0;
            if (generated == 20000) return -1;
            int end = generated + 10000;
            for (int i = generated; i < end; i++) worldObj.setBlock(
                xCoord + i % 100 - 50,
                yCoord + i / 2000 + 1,
                zCoord + (i / 100) % 20 - 10,
                i == 0 ? Blocks.furnace : Blocks.wool,
                i == 0 ? 4 : 3,
                3);
            generated = end;
            return generated == 20000 ? -1 : 10000;
        }

        @Override
        public void construct(ItemStack signal, boolean hints) {
            if (!(worldObj instanceof HologramNativePreviewWorld)) throw new AssertionError("live creative write");
            if (emptyNative) return;
            for (int i = 0; i < 20000; i++) worldObj.setBlock(
                xCoord + i % 100 - 50,
                yCoord + i / 2000 + 1,
                zCoord + (i / 100) % 20 - 10,
                Blocks.brick_block,
                0,
                3);
        }

        @Override
        public String[] getStructureDescription(ItemStack signal) {
            return new String[0];
        }
    }

    private static final class LargeSite extends HologramResourceWorld {

        boolean installed;
        final java.util.Map<Long, Chunk> chunks = new java.util.HashMap<>();

        LargeSite() {
            super(Blocks.stone, 0);
            isRemote = true;
        }

        @Override
        boolean previewChunkExists(int x, int z) {
            return true;
        }

        @Override
        public Chunk getChunkFromChunkCoords(int x, int z) {
            return chunks.computeIfAbsent(((long) x << 32) ^ (z & 0xffffffffL), k -> new Chunk(this, x, z));
        }

        @Override
        public boolean blockExists(int x, int y, int z) {
            return y >= 0 && y < 256;
        }

        private void requireAnchor(int x, int y, int z) {
            if (x != tile.xCoord || y != tile.yCoord || z != tile.zCoord) throw new AssertionError(
                "large detached preview requested a live member at " + x
                    + ","
                    + y
                    + ","
                    + z
                    + " installed="
                    + installed);
        }

        @Override
        public Block getBlock(int x, int y, int z) {
            requireAnchor(x, y, z);
            return Blocks.stone;
        }

        @Override
        public int getBlockMetadata(int x, int y, int z) {
            requireAnchor(x, y, z);
            return 0;
        }

        @Override
        public TileEntity getTileEntity(int x, int y, int z) {
            requireAnchor(x, y, z);
            return tile;
        }

        @Override
        public boolean setBlock(int x, int y, int z, Block block, int meta, int flags) {
            throw new AssertionError("preview wrote a live site");
        }
    }

    private static void verifyLarge() throws Exception {
        LargeSite world = HologramResourceWorld.create(LargeSite::new);
        LargeController tile = new LargeController();
        tile.xCoord = 37;
        tile.yCoord = 64;
        tile.zCoord = -33;
        tile.setWorldObj(world);
        world.tile = tile;
        ItemStack tool = new ItemStack(Items.stick);
        for (int scenario = 0; scenario < 4; scenario++) {
            long start = System.nanoTime();
            world.installed = scenario == 1;
            LargeController.unsupported = scenario == 2;
            LargeController.emptyNative = scenario == 3;
            try (HologramLocalControllerCapture capture = new HologramLocalControllerCapture(
                tile,
                0,
                2,
                tool,
                HologramLocalControllerCapture.toolSettings(tool),
                "")) {
                if (LargeController.emptyNative) {
                    try {
                        for (int i = 0; i < 100; i++) if (capture.stepTarget(607, Long.MAX_VALUE / 2) != null)
                            throw new AssertionError("no native completion, but a prefix was published");
                        throw new AssertionError("stalled machine did not report failure");
                    } catch (java.io.IOException expected) {
                        SimpleAssert.that(
                            "LOCAL_NATIVE_PREVIEW_UNSTABLE".equals(expected.getMessage()),
                            "a non-completing cursor reaches the existing total limit without publishing a prefix");
                    }
                    continue;
                }
                HologramControllerTarget.Projection model = null;
                for (int i = 0; i < 250 && model == null; i++) model = capture.stepTarget(607, Long.MAX_VALUE / 2);
                SimpleAssert.that(model != null, "partial survival prefix must not be published as final");
                SimpleAssert.eq(
                    20001,
                    model.cells()
                        .size(),
                    "20k + independent protected anchor");
                SimpleAssert.eq(null, model.installedSite(), "no live geometry may be attached to a large target");
                int[] visibility = com.miaokatze.gtmb.client.hologram.HologramLargeControllerViewportChecks
                    .verify(model);
                SimpleAssert.eq(20001, visibility[0], "target all regions including far edge");
                boolean[] occupied = new boolean[20000];
                int creativeTargets = 0;
                for (var cell : model.cells()) {
                    if (cell.anchor()) continue;
                    int ordinal = cell.dx() + 50 + 100 * (cell.dz() + 10) + 2000 * (cell.dy() - 1);
                    SimpleAssert.that(
                        ordinal >= 0 && ordinal < occupied.length && !occupied[ordinal],
                        "unique declared coordinate");
                    occupied[ordinal] = true;
                    boolean creative = LargeController.unsupported;
                    if (cell.targetBlock() == Blocks.brick_block) creativeTargets++;
                    SimpleAssert.that(
                        cell.targetBlock()
                            == (creative ? Blocks.brick_block : ordinal == 0 ? Blocks.furnace : Blocks.wool),
                        "a complete native target uses both survival batches or the independent complete creative result");
                    SimpleAssert.that(
                        !cell.missingBlock() && cell.targetStack() != null
                            && cell.targetStack()
                                .getItem() != null,
                        "completed native geometry retains its registered material even after survival reports unsupported");
                }
                SimpleAssert.eq(
                    LargeController.unsupported ? 20000 : 0,
                    creativeTargets,
                    "only explicit unsupported survival selects the complete creative target");
                System.out.println(
                    "LargeController detached target: scenario=" + scenario
                        + " target="
                        + visibility[0]
                        + " regions="
                        + visibility[2]
                        + " creativeTargets="
                        + creativeTargets
                        + " elapsedMs="
                        + (System.nanoTime() - start) / 1_000_000L);
            }
        }
    }

}
