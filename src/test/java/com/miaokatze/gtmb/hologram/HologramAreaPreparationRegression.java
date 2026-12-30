// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.entity.player.PlayerCapabilities;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.IStructureWalker;
import com.gtnewhorizon.structurelib.structure.StructureDefinition;
import com.gtnewhorizon.structurelib.structure.StructureUtility;
import com.miaokatze.gtmb.testutil.SimpleAssert;
import com.mojang.authlib.GameProfile;

/** Native traversal oracle, operation-count stress and detached import ownership; every world write is forbidden. */
final class HologramAreaPreparationRegression {

    static void run() {
        try {
            Field unsafeField = TestSupport.field(sun.misc.Unsafe.class, "theUnsafe");
            sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);
            CountingWorld world = (CountingWorld) unsafe.allocateInstance(CountingWorld.class);
            cursorOracle(world);
            linearStress(world);
            canonicalOwnership();
            workerAdmissionAndCancellation();
            structureIndex();
            stagingOwnership(unsafe, world);
        } catch (Exception failure) {
            throw new AssertionError("area preparation", failure);
        }
    }

    private static void cursorOracle(CountingWorld world) {
        IStructureDefinition<Object> definition = StructureDefinition.<Object>builder()
            .addShape("mixed", new String[][] { { "A A", " AA", "A  " }, { " AA", "A A", " AA" } })
            .addElement('A', StructureUtility.ofBlock(Blocks.stone, 0))
            .build();
        IStructureElement<?>[] elements = definition.getStructureFor("mixed");
        for (ExtendedFacing facing : ExtendedFacing.values()) {
            List<String> expected = new ArrayList<>(), actual = new ArrayList<>();
            definition.iterate("mixed", world, facing, 4, 70, -3, 2, 1, 1, recording(expected));
            HologramStructureCursor cursor = new HologramStructureCursor(elements, 2, 1, 1);
            while (!cursor.advance(world, facing, 4, 70, -3, recording(actual), 2, Long.MAX_VALUE)) {}
            SimpleAssert
                .eq(expected, actual, "persistent cursor preserves native navigation/offsets/facing/unloaded order");
        }
        List<String> actual = new ArrayList<>();
        HologramStructureCursor stopped = new HologramStructureCursor(elements, 0, 0, 0);
        IStructureWalker<Object> stop = new IStructureWalker<Object>() {

            public boolean visit(IStructureElement<Object> element, World w, int x, int y, int z, int a, int b, int c) {
                actual.add("stop");
                return false;
            }
        };
        SimpleAssert.that(
            stopped.advance(world, ExtendedFacing.DEFAULT, 0, 64, 0, stop, 100, Long.MAX_VALUE),
            "native walker rejection finishes the piece without replaying it");
        SimpleAssert.eq(1, actual.size(), "walker rejection cannot execute later declarations");
    }

    private static IStructureWalker<Object> recording(List<String> result) {
        return new IStructureWalker<Object>() {

            public boolean visit(IStructureElement<Object> element, World w, int x, int y, int z, int a, int b, int c) {
                result.add("loaded:" + x + "," + y + "," + z + ":" + a + "," + b + "," + c);
                return true;
            }

            public boolean blockNotLoaded(IStructureElement<Object> element, World w, int x, int y, int z, int a, int b,
                int c) {
                result.add("unloaded:" + x + "," + y + "," + z + ":" + a + "," + b + "," + c);
                return true;
            }
        };
    }

    private static void linearStress(CountingWorld world) {
        String[] rows = new String[256];
        Arrays.fill(rows, new String(new char[512]).replace('\0', 'A'));
        IStructureElement<?>[] elements = StructureDefinition.<Object>builder()
            .addShape("large", new String[][] { rows })
            .addElement('A', StructureUtility.ofBlock(Blocks.stone, 0))
            .build()
            .getStructureFor("large");
        HologramStructureCursor cursor = new HologramStructureCursor(elements, 0, 0, 0);
        int[] visits = { 0 };
        IStructureWalker<Object> count = new IStructureWalker<Object>() {

            public boolean visit(IStructureElement<Object> element, World w, int x, int y, int z, int a, int b, int c) {
                visits[0]++;
                return true;
            }

            public boolean blockNotLoaded(IStructureElement<Object> element, World w, int x, int y, int z, int a, int b,
                int c) {
                visits[0]++;
                return true;
            }
        };
        world.reads = 0;
        int batches = 0;
        do {
            int before = cursor.done(), reads = world.reads;
            cursor.advance(world, ExtendedFacing.DEFAULT, 0, 64, 0, count, 127, Long.MAX_VALUE);
            SimpleAssert.that(
                cursor.done() - before <= 127 && world.reads - reads <= 127,
                "each continuation bounds navigation and world reads independently of the completed prefix");
            batches++;
        } while (cursor.done() < cursor.total());
        SimpleAssert.eq(131072, visits[0], "all cells of the 131072-cell native shape are visited exactly once");
        SimpleAssert.eq(131072, world.reads, "world read complexity stays linear across over one thousand batches");
        SimpleAssert.that(batches > 1000, "stress exercises many real continuation boundaries");
        IStructureElement<?>[] navigation = new IStructureElement<?>[65536];
        Arrays.fill(navigation, StructureUtility.step(0, 1, 0));
        HologramStructureCursor empty = new HologramStructureCursor(navigation, 0, 0, 0);
        empty.advance(world, ExtendedFacing.DEFAULT, 0, 64, 0, count, 127, Long.MAX_VALUE);
        SimpleAssert.eq(127, empty.done(), "navigation-only tails consume the same bounded work budget");
        int before = empty.done();
        empty.advance(world, ExtendedFacing.DEFAULT, 0, 64, 0, count, 127, Long.MIN_VALUE);
        SimpleAssert.eq(before + 1, empty.done(), "an expired time slice yields after at most one atomic operation");
    }

    private static void canonicalOwnership() throws Exception {
        HologramPresets.Preset source = new HologramPresets.Preset();
        source.schema = 2;
        source.deidentificationLevel = 1;
        HologramPresets.Cell plain = HologramPresets.cell(new ItemStack(Blocks.stone), 0, 0, 0, -1, false);
        NBTTagCompound payload = new NBTTagCompound();
        payload.setString("owner", "source-owner");
        payload.setTag("recipe", new ItemStack(Blocks.diamond_block, 7).writeToNBT(new NBTTagCompound()));
        plain.tileNbt = HologramBlueprintNbt.encodeCaptured(payload);
        source.cells.add(plain);
        String original = new com.google.gson.Gson().toJson(source);
        HologramAePolicy.Draft ordinary = HologramAePolicy.sanitize(source);
        HologramPresets.Preset ownedSource = HologramPresets.copy(source);
        List<String> phases = new ArrayList<>();
        HologramAePolicy.Draft owned = HologramAePolicy
            .sanitizeOwned(ownedSource, Collections.emptyMap(), (phase, done, total) -> {
                SimpleAssert.that(done >= 0 && done <= total, "canonical phase counters describe actual bounded units");
                if (phases.isEmpty() || !phase.equals(phases.get(phases.size() - 1))) phases.add(phase);
            });
        SimpleAssert.that(owned.preset == ownedSource, "exclusive DTO ownership removes redundant JSON deep copies");
        SimpleAssert.eq(
            new com.google.gson.Gson().toJson(ordinary.preset),
            new com.google.gson.Gson().toJson(owned.preset),
            "owned canonicalization preserves existing NBT projection and issues exactly");
        SimpleAssert.eq(
            original,
            new com.google.gson.Gson().toJson(source),
            "ordinary callers retain immutable source semantics");
        SimpleAssert.that(
            phases.containsAll(Arrays.asList("identity", "networks", "deidentify", "ae", "report")),
            "canonicalization reports independently completed data passes");
        HologramPresets.Preset network = new HologramPresets.Preset();
        network.cells.add(anchored(1));
        network.cells.add(anchored(2));
        Map<String, String> frozen = new HashMap<>();
        frozen.put("-991/1/64/0/", "same-grid");
        frozen.put("-991/2/64/0/", "same-grid");
        HologramPresets.Preset canonical = HologramAePolicy
            .sanitizeOwned(network, frozen, HologramAePolicy.PreparationProgress.NONE).preset;
        String first = HologramNetworkBindings.group(HologramBlueprintNbt.decode(canonical.cells.get(0).tileNbt));
        String second = HologramNetworkBindings.group(HologramBlueprintNbt.decode(canonical.cells.get(1).tileNbt));
        SimpleAssert
            .eq(first, second, "frozen source grid identity groups distinct anchors without worker world resolution");
        SimpleAssert.that(
            !HologramBlueprintNbt.decode(canonical.cells.get(0).tileNbt)
                .hasKey(HologramNetworkBindings.CAPTURE_ANCHOR),
            "portable results discard live capture anchor metadata");
    }

    private static HologramPresets.Cell anchored(int x) throws Exception {
        HologramPresets.Cell cell = HologramPresets.cell(new ItemStack(Blocks.stone), x, 0, 0, -1, false);
        NBTTagCompound anchor = new NBTTagCompound(), payload = new NBTTagCompound();
        anchor.setInteger("anchorDim", -991);
        anchor.setInteger("anchorX", x);
        anchor.setInteger("anchorY", 64);
        anchor.setInteger("anchorZ", 0);
        payload.setTag(HologramNetworkBindings.CAPTURE_ANCHOR, anchor);
        cell.tileNbt = HologramBlueprintNbt.encodeCaptured(payload);
        return cell;
    }

    private static void workerAdmissionAndCancellation() throws Exception {
        java.util.concurrent.CountDownLatch entered = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.FutureTask<Void> blocker = new java.util.concurrent.FutureTask<>(() -> {
            entered.countDown();
            if (!release.await(5, java.util.concurrent.TimeUnit.SECONDS))
                throw new AssertionError("test worker release timed out");
            return null;
        });
        SimpleAssert.that(HologramAreaPreparation.execute(blocker), "bounded worker accepts one active data task");
        SimpleAssert
            .that(entered.await(5, java.util.concurrent.TimeUnit.SECONDS), "worker task starts away from caller");
        java.util.concurrent.FutureTask<Void> queued = new java.util.concurrent.FutureTask<>(() -> null);
        HologramAreaPreparation preparation = new HologramAreaPreparation();
        try {
            HologramPresets.Preset source = new HologramPresets.Preset();
            source.cells.add(HologramPresets.cell(new ItemStack(Blocks.stone), 0, 0, 0, -1, false));
            String before = new com.google.gson.Gson().toJson(source);
            preparation.captureNetworks(source, 8, Long.MAX_VALUE);
            SimpleAssert.that(preparation.start(source), "one detached area is admitted behind active work");
            SimpleAssert
                .that(HologramAreaPreparation.execute(queued), "only the second bounded queue position is admitted");
            SimpleAssert.that(
                !HologramAreaPreparation.execute(new java.util.concurrent.FutureTask<>(() -> null)),
                "an unbounded number of large area drafts cannot accumulate on the compute worker");
            preparation.cancel();
            HologramAreaPreparation.cancel(queued);
            release.countDown();
            blocker.get(5, java.util.concurrent.TimeUnit.SECONDS);
            SimpleAssert.eq(
                before,
                new com.google.gson.Gson().toJson(source),
                "a cancelled queued canonicalization never mutates or publishes its detached source");
        } finally {
            preparation.cancel();
            HologramAreaPreparation.cancel(queued);
            release.countDown();
            blocker.get(5, java.util.concurrent.TimeUnit.SECONDS);
        }
    }

    private static void structureIndex() {
        HologramPresets.Preset preset = new HologramPresets.Preset();
        CountedStructures structures = new CountedStructures();
        preset.structures = structures;
        for (int i = 0; i < 8192; i++) {
            HologramPresets.Structure structure = new HologramPresets.Structure();
            structure.id = "s" + i;
            structures.add(structure);
        }
        HologramStructureIndex index = new HologramStructureIndex(preset);
        for (int i = 0; i < structures.size(); i++) index.add(i);
        structures.reads = 0;
        for (int i = 0; i < 8192; i++) SimpleAssert.eq(
            Boolean.TRUE,
            index.enabled(preset, Collections.singletonList("s" + i), ""),
            "indexed membership is enabled");
        SimpleAssert.eq(8192, structures.reads, "membership queries scale with memberships instead of all structures");
        structures.get(3).enabled = false;
        SimpleAssert.eq(
            Boolean.FALSE,
            index.enabled(preset, Collections.singletonList("s3"), ""),
            "live enable changes do not require index invalidation");
        SimpleAssert.eq(
            Boolean.FALSE,
            index.enabled(preset, Collections.singletonList("s3"), "s2"),
            "an active structure excludes cells of another membership");
        structures.set(3, new HologramPresets.Structure());
        SimpleAssert.that(
            index.enabled(preset, Collections.singletonList("s3"), "") == null,
            "same-size external list replacement falls back to the authoritative scan");
    }

    @SuppressWarnings("unchecked")
    private static void stagingOwnership(sun.misc.Unsafe unsafe, CountingWorld world) throws Exception {
        EntityPlayerMP player = (EntityPlayerMP) unsafe.allocateInstance(EntityPlayerMP.class);
        player.worldObj = world;
        player.inventory = new InventoryPlayer(player);
        player.capabilities = new PlayerCapabilities();
        player.capabilities.isCreativeMode = true;
        player.inventory.mainInventory[0] = new ItemStack(Blocks.stone);
        var completed = new HologramArea();
        completed.point(1, 0, 64, 0, "replace");
        completed.point(2, 0, 64, 0, "replace");
        completed.begin(world);
        Field cursor = TestSupport.field(HologramArea.class, "blockCursor");
        Field writer = TestSupport.field(HologramArea.class, "writer");
        var section = (HologramAreaBlockCursor) cursor.get(completed);
        section.step((x, y, z) -> true);
        SimpleAssert.that(section.done(), "empty section consumes the complete one-cell selection");
        SimpleAssert.that(!completed.tick(player), "empty section still admits canonicalization asynchronously");
        var work = (java.util.concurrent.FutureTask<?>) TestSupport.field(HologramAreaPreparation.class, "task")
            .get(completed.preparation);
        Object published = work.get(5, java.util.concurrent.TimeUnit.SECONDS);
        SimpleAssert.that(
            completed.tick(player) && completed.blueprint == published
                && completed.preparation == null
                && cursor.get(completed) == null
                && writer.get(completed) == null,
            "captured draft no longer retains worker maps, writer or traversal");
        completed.importing = false;
        completed.cancelImportWork();
        SimpleAssert.that(
            completed.imported && completed.blueprint == published,
            "cleanup after publication does not discard the accepted snapshot");
        UUID identity = UUID.randomUUID();
        for (Field field : net.minecraft.entity.Entity.class.getDeclaredFields()) if (field.getType() == UUID.class) {
            field.setAccessible(true);
            field.set(player, identity);
        }
        for (Field field : EntityPlayer.class.getDeclaredFields()) if (field.getType() == GameProfile.class) {
            field.setAccessible(true);
            field.set(player, new GameProfile(identity, "AreaPreparation"));
        }
        HologramSession previous = new HologramSession(player, 0, 64, 0, false, 2);
        for (int terminal : new int[] { 3, 4, 5 }) {
            previous.virtual = previous.virtualPlacement = previous.virtualLocked = true;
            previous.blueprintSource = "";
            previous.capture = new HologramCapture(null, new ItemStack(Blocks.stone));
            previous.blueprintAwaitingConfirmation = previous.placementReviewIssued = true;
            previous.job = terminal;
            previous.phase = "ACK";
            previous.batchSeq = 9;
            previous.cursor = previous.completed = 17;
            previous.work.add(0);
            HologramAreaWorkflow.retireFinishedPlacement(previous);
            SimpleAssert.that(
                previous.job == 0 && previous.phase.equals("READY")
                    && previous.batchSeq == 10
                    && previous.work.isEmpty()
                    && previous.cursor == 0
                    && previous.completed == 0,
                "a new selection retires the prior terminal job and ACK generation: " + terminal);
            SimpleAssert.that(
                !previous.virtualPlacement && !previous.virtualLocked
                    && !previous.blueprintAwaitingConfirmation
                    && !previous.placementReviewIssued
                    && !HologramAuthoringWorkflow.blueprintHasUnsavedChanges(previous),
                "completed saved placement leaves no old lock, material consent or false unsaved-source prompt");
        }
        previous.uiSequence = 21;
        previous.planRevision = 17;
        previous.blueprintClientTaskToken = 987;
        previous.libraryQuickClientTaskToken = 654;
        previous.main = 3;
        previous.hatchTier = 8;
        previous.materialSettings.me = false;
        previous.retainedNbtKeys = Arrays.asList("recipe");
        previous.channels.setInteger("pipe", 7);
        previous.capture = new HologramCapture(null, new ItemStack(Blocks.stone));
        previous.pins.put(0, new ItemStack(Blocks.dirt));
        HologramArea area = new HologramArea();
        area.blueprint = new HologramPresets.Preset();
        area.blueprint.schema = 2;
        area.minY = 64;
        for (int i = 0; i < 4096; i++)
            area.blueprint.cells.add(HologramPresets.cell(new ItemStack(Blocks.stone), i % 64, 0, i / 64, -1, false));
        HologramSession staged = HologramAreaWorkflow.importStaging(previous, area);
        SimpleAssert.that(
            staged != previous && staged.id.equals(previous.id)
                && staged.blueprintClientTaskToken == 987
                && staged.libraryQuickClientTaskToken == 654
                && staged.uiSequence == 21
                && staged.planRevision == 17,
            "staging preserves exact request identity and tokens");
        SimpleAssert.that(
            staged.main == 3 && staged.hatchTier == 8
                && !staged.materialSettings.me
                && staged.channels.getInteger("pipe") == 7
                && staged.retainedNbtKeys.equals(previous.retainedNbtKeys),
            "staging preserves user configuration instead of silently loading constructor defaults");
        HologramBlueprintProjection.Population population = new HologramBlueprintProjection.Population(staged);
        int batches = 0;
        long done = 0;
        do {
            population.step(17, Long.MAX_VALUE);
            SimpleAssert.that(
                population.completed() - done <= 17,
                "projection work remains bounded through both stable controller-order passes");
            done = population.completed();
            batches++;
        } while (done < population.total());
        SimpleAssert.eq(4096, staged.capture.cells.size(), "budgeted projection retains every imported cell");
        SimpleAssert.that(
            batches > 400 && previous.capture.cells.isEmpty()
                && previous.pins.get(0)
                    .getItem() == net.minecraft.item.Item.getItemFromBlock(Blocks.dirt),
            "partial projection never mutates the original editor or its coordinate choices");
        net.minecraft.network.NetworkManager connection = new net.minecraft.network.NetworkManager(false);
        io.netty.channel.embedded.EmbeddedChannel embedded = new io.netty.channel.embedded.EmbeddedChannel(
            new io.netty.channel.ChannelInboundHandlerAdapter());
        for (Field field : net.minecraft.network.NetworkManager.class.getDeclaredFields())
            if (field.getType() == io.netty.channel.Channel.class) {
                field.setAccessible(true);
                field.set(connection, embedded);
            }
        new net.minecraft.network.NetHandlerPlayServer(null, connection, player);
        HologramSession oldSession = HologramWorkspace.find(identity);
        HologramArea oldArea = HologramWorkspace.AREAS.get(identity);
        try {
            HologramWorkspace.activate(identity, previous);
            HologramWorkspace.AREAS.put(identity, area);
            area.importing = true;
            SimpleAssert
                .that(HologramAreaWorkflow.importOwned(previous, area), "only the live current import may publish");
            HologramArea failed = new HologramArea();
            failed.minY = 64;
            failed.importing = true;
            HologramWorkspace.AREAS.put(identity, failed);
            failedProjectionRetainsEditor(previous, failed);
            HologramWorkspace.AREAS.put(identity, area);
            HologramWorkspace.activate(identity, staged);
            SimpleAssert.that(
                !HologramAreaWorkflow.importOwned(previous, area),
                "an older session cannot publish a late result");
            HologramWorkspace.activate(identity, previous);
            HologramWorkspace.AREAS.put(identity, new HologramArea());
            SimpleAssert
                .that(!HologramAreaWorkflow.importOwned(previous, area), "a replaced selection rejects a late result");
            HologramWorkspace.AREAS.put(identity, area);
            ItemStack held = player.inventory.mainInventory[0];
            player.inventory.mainInventory[0] = new ItemStack(Blocks.dirt);
            SimpleAssert.that(
                !HologramAreaWorkflow.importOwned(previous, area),
                "changing the physical tool rejects completion");
            player.inventory.mainInventory[0] = held;
            var task = new java.util.concurrent.FutureTask<HologramPresets.Preset>(
                () -> { throw new AssertionError("cancelled work ran"); });
            area.preparation = new HologramAreaPreparation();
            TestSupport.field(HologramAreaPreparation.class, "task")
                .set(area.preparation, task);
            area.staging = staged;
            area.population = population;
            area.declarationSessions.put("unfinished", staged);
            previous.areaImportPreviousDirty = true;
            previous.areaImportPreviousSource = "original-draft";
            previous.blueprintDirty = false;
            previous.blueprintSource = "pending-import";
            previous.projectionAreaImportDiscard = true;
            long sequence = previous.areaSelectionSequence;
            HologramService.toggleAreaSelection(player);
            SimpleAssert.that(task.isCancelled(), "selection toggle cancels queued canonicalization");
            SimpleAssert.that(
                !area.importing && !area.imported
                    && !area.selecting
                    && area.preparation == null
                    && area.blueprint == null
                    && area.staging == null
                    && area.population == null
                    && area.declarationSessions.isEmpty(),
                "cancel releases the 4096-cell draft and every unpublished owner");
            SimpleAssert.that(
                previous.blueprintDirty && "original-draft".equals(previous.blueprintSource)
                    && !previous.projectionAreaImportDiscard
                    && previous.pins.size() == 1
                    && HologramWorkspace.find(identity) == previous
                    && previous.areaSelectionSequence == sequence + 1,
                "toggle preserves editor, source, dirty bit and pins; emits one selection receipt");
            area.importing = true;
            SimpleAssert.that(HologramAreaWorkflow.importOwned(previous, area), "fresh generation before disconnect");
            embedded.close();
            SimpleAssert.that(
                !HologramAreaWorkflow.importOwned(previous, area),
                "disconnect cannot activate a completed worker result");
        } finally {
            HologramSnapshotPreparation.cancel(previous);
            embedded.close();
            if (oldArea == null) HologramWorkspace.AREAS.remove(identity);
            else HologramWorkspace.AREAS.put(identity, oldArea);
            if (oldSession != null) HologramWorkspace.activate(identity, oldSession);
            else {
                Field sessions = TestSupport.field(HologramWorkspace.class, "SESSIONS");
                ((Map<UUID, HologramSession>) sessions.get(null)).remove(identity);
            }
        }
        area.staging = staged;
        area.cancelImportWork();
        SimpleAssert.that(
            area.staging == null && previous.pins.size() == 1,
            "cancelling the staged tail discards only unfinished work");
    }

    private static void failedProjectionRetainsEditor(HologramSession previous, HologramArea area) {
        HologramCapture originalCapture = previous.capture;
        ItemStack originalPin = previous.pins.get(0);
        area.blueprint = new HologramPresets.Preset();
        area.blueprint.schema = 2;
        area.blueprint.cells.add(HologramPresets.cell(new ItemStack(Blocks.stone), 0, 0, 0, -1, false));
        HologramPresets.Cell invalid = HologramPresets.cell(new ItemStack(Blocks.wool, 1, 4), 1, 0, 0, -1, false);
        invalid.block = "minecraft:wool";
        invalid.metadata = 3;
        area.blueprint.cells.add(invalid);
        HologramSession rejected = HologramAreaWorkflow.importStaging(previous, area);
        area.staging = rejected;
        area.population = new HologramBlueprintProjection.Population(rejected);
        area.imported = true;
        area.importPhase = "projection";
        for (int tick = 0; tick < 16 && area.importing; tick++) HologramAreaWorkflow.tickImport(previous, area);
        SimpleAssert.that(
            rejected.capture.incomplete && "INVALID_PREFAB_VARIANT".equals(rejected.capture.failure)
                && rejected.capture.cells.size() == 1,
            "the real projection rejects a mismatched subtype after staging one valid cell");
        SimpleAssert.that(
            !area.importing && area.staging == null
                && area.population == null
                && area.planTask == null
                && area.blueprint == null,
            "failed projection discards staging before planning or publication");
        SimpleAssert.that(
            HologramWorkspace.find(previous.player.getUniqueID()) == previous && previous.capture == originalCapture
                && previous.pins.get(0) == originalPin,
            "failed projection preserves the current editor, capture and exact coordinate choice");
        SimpleAssert.eq(
            "区域导入失败：INVALID_PREFAB_VARIANT",
            previous.status,
            "the original editor exposes the projection failure instead of a completed import");
    }

    private static final class CountedStructures extends ArrayList<HologramPresets.Structure> {

        private static final long serialVersionUID = 1L;
        int reads;

        public HologramPresets.Structure get(int index) {
            reads++;
            return super.get(index);
        }
    }

    private static final class CountingWorld extends WorldServer {

        int reads;

        private CountingWorld() {
            super(null, null, "area cursor fixture", 0, null, null);
        }

        public boolean blockExists(int x, int y, int z) {
            reads++;
            return x % 5 != 3;
        }

        public Block getBlock(int x, int y, int z) {
            return Blocks.air;
        }

        public int getBlockMetadata(int x, int y, int z) {
            return 0;
        }

        public TileEntity getTileEntity(int x, int y, int z) {
            return null;
        }

        public long getTotalWorldTime() {
            return 0;
        }

        public int getHeight() {
            return 256;
        }

        public boolean setBlock(int x, int y, int z, Block block, int meta, int flags) {
            throw new AssertionError("area preparation must never write world blocks");
        }
    }
}
