// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;

import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;
import com.miaokatze.gtmb.testutil.SimpleAssert;

import gregtech.api.threads.RunnableMachineUpdate;
import io.netty.buffer.Unpooled;

/** Common queue contracts: request ownership, cancellation, controller ordering and terminal native updates. */
public final class HologramConstructionJobsRegression {

    private HologramConstructionJobsRegression() {}

    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(HologramConstructionJobsRegression.class, args)) return;
        run();
        System.out.println("HologramConstructionJobsRegression PASS");
    }

    public static void run() {
        try {
            Field unsafeField = TestSupport.field(sun.misc.Unsafe.class, "theUnsafe");
            var unsafe = (sun.misc.Unsafe) unsafeField.get(null);
            var world = HologramPlacementFixtureWorld.create(unsafe);
            var player = HologramLibraryServiceRegression.placementPlayer(unsafe, world, "UnifiedConstruction");
            var session = new HologramSession(player, 0, 64, 0, false, 1, false);
            try {
                var source = new Source(
                    session,
                    java.util.Arrays.asList(
                        new HologramConstructionJobs.Target(0, 64, 0, null, true, true),
                        new HologramConstructionJobs.Target(1, 64, 0, null, true, false),
                        new HologramConstructionJobs.Target(2, 64, 0, null, true, false)));
                var request = UUID.randomUUID();
                var first = HologramConstructionJobs.start(request, 1, source);
                SimpleAssert.that(
                    !HologramConstructionJobs.cancel(player, UUID.randomUUID()),
                    "another request cannot cancel this job");
                HologramConstructionJobs.tick(Long.MAX_VALUE);
                SimpleAssert.eq(
                    java.util.Arrays.asList(1, 2, 0),
                    source.order,
                    "controllers follow all body targets in the common queue");
                SimpleAssert.that(
                    first.end == HologramConstructionJobs.End.COMPLETE && source.finishes == 1,
                    "one completed job has exactly one terminal publication");
                try {
                    HologramConstructionJobs.start(request, 1, new Source(session, Collections.emptyList()));
                    throw new AssertionError("a retired request restarted construction");
                } catch (IOException expected) {}
                var cancelled = new Source(session, Collections.emptyList());
                cancelled.waiting = true;
                var second = HologramConstructionJobs.start(UUID.randomUUID(), 2, cancelled);
                HologramConstructionJobs.tick(Long.MAX_VALUE);
                SimpleAssert.that(
                    HologramConstructionJobs.cancel(player, second.request),
                    "the exact accepted request cancels");
                SimpleAssert.that(
                    second.end == HologramConstructionJobs.End.CANCELLED && cancelled.finishes == 1,
                    "cancel removes the common job once, without a paused continuation");
                var changed = new Source(session, Collections.emptyList());
                var third = HologramConstructionJobs.start(UUID.randomUUID(), 3, changed);
                changed.valid = false;
                HologramConstructionJobs.tick(Long.MAX_VALUE);
                SimpleAssert.that(
                    third.end == HologramConstructionJobs.End.CANCELLED && changed.finishes == 1,
                    "source invalidation terminates before any native operation");
                refusedReplacement(unsafe);
                demolitionDestinationPreflight(unsafe, true);
                demolitionDestinationPreflight(unsafe, false);
                updates(session);
                HologramNativeSavedWorldRegression.withOfflineRegistries(() -> {
                    finalizedRows();
                    paidGetterFallback();
                    try {
                        finalizedSelection(unsafe);
                        paidCancellation(unsafe);
                        for (var scenario : ConflictCase.values()) reviewConflict(unsafe, scenario);
                    } catch (IOException | ReflectiveOperationException failure) {
                        throw new AssertionError("finalized selection fixture", failure);
                    }
                    capturedSource(unsafe);
                    for (int mode = 0; mode < 6; mode++) capturedQuote(unsafe, mode);
                    try {
                        legacyFormationBoundary(unsafe);
                    } catch (IOException | ReflectiveOperationException failure) {
                        throw new AssertionError("legacy native formation boundary", failure);
                    }
                    controllerCallbacks(unsafe);
                    admissionClose(unsafe);
                });
            } finally {
                HologramConstructionJobs.stopAll("fixture cleanup");
                player.playerNetServerHandler.netManager.channel()
                    .close();
            }
        } catch (Exception failure) {
            throw new AssertionError("unified construction jobs", failure);
        }
    }

    private static void refusedReplacement(sun.misc.Unsafe unsafe) throws ReflectiveOperationException, IOException {
        var world = HologramPlacementFixtureWorld.create(unsafe);
        var player = HologramLibraryServiceRegression.placementPlayer(unsafe, world, "RefusedReplacement");
        try {
            world.seed(0, 64, 0, Blocks.bedrock, 0);
            world.seed(1, 64, 0, Blocks.stone, 0);
            world.arm();
            var session = new HologramSession(player, 0, 64, 0, false, 1, false);
            var targets = java.util.Arrays.asList(
                new HologramConstructionJobs.Target(0, 64, 0, null, true, false),
                new HologramConstructionJobs.Target(1, 64, 0, null, true, false));
            var source = new Source(session, targets) {

                @Override
                public HologramStockNativeWire.Operation operation() {
                    return HologramStockNativeWire.Operation.REPLACE;
                }

                @Override
                public int destination() {
                    return 0;
                }
            };
            var job = HologramConstructionJobs.start(UUID.randomUUID(), 1, source);
            HologramConstructionJobs.tick(Long.MAX_VALUE);
            SimpleAssert.that(
                job.end == HologramConstructionJobs.End.FAILED && job.blocked == 1
                    && source.cursor == 1
                    && world.writes()
                        .isEmpty()
                    && world.getBlock(1, 64, 0) == Blocks.stone,
                "refused first removal in a replacement leaves all later old parts in place");
            var newCell = new HologramConstructionJobs.Target(
                1,
                64,
                0,
                HologramNativeConstruction.projection(solid(1, 0, 0, 0)),
                false,
                false);
            var addition = new Source(session, Collections.singletonList(newCell)) {

                @Override
                public HologramStockNativeWire.Operation operation() {
                    return HologramStockNativeWire.Operation.REPLACE;
                }

                @Override
                public boolean addition(HologramConstructionJobs.Target cell) {
                    return true;
                }
            };
            var blocked = HologramConstructionJobs.start(UUID.randomUUID(), 2, addition);
            HologramConstructionJobs.tick(Long.MAX_VALUE);
            SimpleAssert.that(
                blocked.end == HologramConstructionJobs.End.FAILED && blocked.completed == 0
                    && blocked.satisfied == 0
                    && world.writes()
                        .isEmpty()
                    && world.getBlock(1, 64, 0) == Blocks.stone,
                "an admitted addition never harvests or claims a matching block placed by someone else");
        } finally {
            player.playerNetServerHandler.netManager.channel()
                .close();
        }
    }

    private static void demolitionDestinationPreflight(sun.misc.Unsafe unsafe, boolean whole)
        throws ReflectiveOperationException, IOException {
        var world = HologramPlacementFixtureWorld.create(unsafe);
        var player = HologramLibraryServiceRegression.placementPlayer(unsafe, world, "DemolitionPreflight");
        var watcher = new net.minecraft.entity.DataWatcher(player);
        watcher.addObject(6, 20.0F);
        Field watched = TestSupport.field(net.minecraft.entity.Entity.class, "dataWatcher");
        watched.set(player, watcher);
        player.capabilities.allowEdit = true;
        player.posY = 64;
        HologramWorkspace.publishActionEndpoint(player, false);
        try {
            world.seed(0, 64, 0, new ClearingBlock(), 0);
            world.seed(1, 64, 0, new ClearingBlock(), 0);
            world.seed(2, 64, 0, new ClearingBlock(), 0);
            if (whole) {
                world.seed(4, 64, 0, new ClearingBlock(), 0);
                world.seed(5, 64, 0, new ClearingBlock(), 0);
            }
            world.arm();
            var session = new HologramSession(player, 0, 64, 0, false, 1, false);
            var recovery = HologramDemolition.recoveryContext(player, session.slot, 0);
            int[] destinationLookups = { 0 };
            boolean[] resume = { false };
            var source = new Source(
                session,
                java.util.Arrays.asList(
                    new HologramConstructionJobs.Target(0, 64, 0, null, true, false),
                    new HologramConstructionJobs.Target(1, 64, 0, null, true, false),
                    new HologramConstructionJobs.Target(2, 64, 0, null, true, true))) {

                @Override
                public boolean wholeMachineDemolition() {
                    return whole;
                }

                @Override
                public HologramMaterials.Context recoveryContext() {
                    return recovery;
                }

                @Override
                public int destination() {
                    destinationLookups[0]++;
                    return 0;
                }

                @Override
                public HologramConstructionJobs.Target next(long deadline) {
                    return cursor > 0 && !resume[0] ? null : super.next(deadline);
                }
            };
            var job = HologramConstructionJobs.start(UUID.randomUUID(), 1, source);
            job.step(Long.MAX_VALUE);
            SimpleAssert.that(job.completed == 1 && !job.terminal, "the fixture yields after its first native write");
            SimpleAssert.eq(whole ? 1 : 2, destinationLookups[0], "the first cell preflights its recovery destination");
            resume[0] = true;
            job.step(Long.MAX_VALUE);
            SimpleAssert.that(
                job.end == HologramConstructionJobs.End.COMPLETE && job.completed == 3,
                "the remaining body and controller finish across the next slice");
            SimpleAssert.eq(
                whole ? 1 : 6,
                destinationLookups[0],
                "whole-machine readiness is checked once, while area removal preflights and transfers each cell");
            if (whole) {
                var interrupted = new Source(
                    session,
                    java.util.Arrays.asList(
                        new HologramConstructionJobs.Target(4, 64, 0, null, true, false),
                        new HologramConstructionJobs.Target(5, 64, 0, null, true, false))) {

                    @Override
                    public HologramStockNativeWire.Operation operation() {
                        return HologramStockNativeWire.Operation.REPLACE;
                    }

                    @Override
                    public boolean formedAction() {
                        return true;
                    }

                    @Override
                    public HologramMaterials.Context recoveryContext() {
                        return recovery;
                    }

                    @Override
                    public int destination() {
                        return 0;
                    }

                    @Override
                    public void before(HologramConstructionJobs.Target cell) throws IOException {
                        if (cell.x == 5) throw new IOException("Second member changed before harvest");
                    }
                };
                var changed = HologramConstructionJobs.start(UUID.randomUUID(), 2, interrupted);
                changed.step(Long.MAX_VALUE);
                SimpleAssert.that(
                    changed.end == HologramConstructionJobs.End.PARTIAL && changed.completed == 1
                        && world.isAirBlock(4, 64, 0)
                        && !world.isAirBlock(5, 64, 0),
                    "a native failure after one real removal reports a partial formed replacement");
            }
        } finally {
            HologramWorkspace.revokeActionEndpoint(player);
            player.playerNetServerHandler.netManager.channel()
                .close();
        }
    }

    private static void finalizedRows() {
        var rows = new HologramNativeExecutionRows();
        rows.add(solid(1, 1, 1, 0));
        rows.add(solid(-17, 1, 1, 0));
        rows.add(solid(1, 0, 0, 0));
        rows.add(solid(0, 0, 0, 0));
        rows.add(solid(-1, 3, 0, 0));
        rows.add(solid(3, 1, -1, 0));
        rows.add(solid(1, -4, 0, 0));
        var view = rows.view();
        var changed = rows.revised(Collections.singletonMap(1, solid(-17, 1, 1, 1)));
        SimpleAssert.that(
            changed.placement(0) == view.placement(0) && changed.placement(1) != changed.placement(0)
                && view.placement(1) == view.placement(0)
                && changed.topology() == view.topology(),
            "ordinary variants share delayed native preparation and sparse revisions retain coordinate order");
        var topology = view.topology();
        SimpleAssert
            .eq(1, topology.ordinalAt(-17, 1, 1), "changed negative chunk member resolves to its frozen ordinal");
        SimpleAssert.eq(-1, topology.ordinalAt(-18, 1, 1), "unowned neighboring bit has no execution ordinal");
        var cursor = topology.cursor();
        for (int expected : new int[] { 4, 5, 1, 0, 2, 6 })
            SimpleAssert.eq(expected, cursor.next(), "finalized dy descending, dz/dx ascending");
        SimpleAssert.eq(-1, cursor.next(), "controller anchor omitted from body cursor");
        SimpleAssert.that(
            topology.x(1) == -17 && topology.y(1) == 1 && topology.z(1) == 1,
            "sparse coordinates retain the declaration ordinal");
        SimpleAssert.eq(6, topology.workSize(), "body size excludes the controller");
        SimpleAssert
            .that(topology.fullHeight(252, 256) && !topology.fullHeight(253, 256), "exact target vertical bounds");
        paidChunkRows(rows);
    }

    private static void paidChunkRows(HologramNativeExecutionRows originalRows) {
        var rows = new HologramNativeExecutionRows();
        for (var row : originalRows.view()) rows.add(paidSolid(row.dx(), row.dy(), row.dz()));
        var paid = new HologramNativeProjectionJob.PaidChunkOrder(rows.view(), -8, -16, key -> 6);
        SimpleAssert
            .that(!paid.advance(Long.MIN_VALUE, () -> true) && paid.cursor() == null, "expired preparation slice");
        int[] slice = { 2 };
        SimpleAssert.that(
            !paid.advance(() -> slice[0]-- > 0, () -> true) && paid.cursor() == null,
            "a slice can stop after staging a nonempty prefix");
        SimpleAssert.that(paid.advance(Long.MAX_VALUE, () -> true), "resumed funded frozen rows complete preparation");
        var cursor = paid.cursor();
        for (int expected : new int[] { 5, 1, 4, 0, 2, 6 })
            SimpleAssert.eq(expected, cursor.getAsInt(), "absolute negative chunk order with native row ties");
        SimpleAssert.eq(-1, cursor.getAsInt(), "chunk order omits the anchor");
        var shortfall = new HologramNativeProjectionJob.PaidChunkOrder(rows.view(), -8, -16, key -> 5);
        SimpleAssert.that(
            shortfall.advance(Long.MAX_VALUE, () -> true) && shortfall.cursor() == null,
            "one short uses original order");

        var tagged = new ItemStack(Blocks.stonebrick);
        tagged.setTagCompound(new net.minecraft.nbt.NBTTagCompound());
        tagged.getTagCompound()
            .setString("fixture", "native tag");
        var variants = java.util.Arrays.asList(
            new HologramNativeTargetPlan.Cell(8, 1, 0, Blocks.stonebrick, 0, tagged, -1, null, null, null, null, false),
            new HologramNativeTargetPlan.Cell(8, 1, 0, Blocks.air, 0, null, -1, null, null, null, null, true),
            new HologramNativeTargetPlan.Cell(
                8,
                1,
                0,
                Blocks.chest,
                0,
                new ItemStack(Blocks.chest),
                -1,
                null,
                null,
                null,
                null,
                false),
            new HologramNativeTargetPlan.Cell(
                8,
                1,
                0,
                Blocks.stonebrick,
                1,
                new ItemStack(Blocks.stonebrick),
                -1,
                null,
                null,
                null,
                null,
                false),
            new HologramNativeTargetPlan.Cell(
                8,
                1,
                0,
                Blocks.stonebrick,
                0,
                new ItemStack(Blocks.stonebrick),
                2,
                null,
                null,
                null,
                null,
                false),
            new HologramNativeTargetPlan.Cell(
                8,
                1,
                0,
                Blocks.pumpkin,
                0,
                new ItemStack(Blocks.pumpkin),
                -1,
                null,
                null,
                null,
                null,
                false),
            paidGetter(1, () -> { throw new AssertionError("unknown block getter must not run"); }));
        for (var variant : variants) {
            var mixed = new HologramNativeExecutionRows();
            mixed.add(paidSolid(-16, 5, 0));
            mixed.add(variant);
            var rejected = new HologramNativeProjectionJob.PaidChunkOrder(mixed.view(), -8, -16, key -> 8);
            SimpleAssert.that(
                rejected.advance(Long.MAX_VALUE, () -> true) && rejected.cursor() == null,
                "one unsupported variant rejects the entire candidate before any unknown getter");
            var original = mixed.view()
                .topology()
                .cursor();
            SimpleAssert.eq(0, original.next(), "fallback retains every original row including candidate prefix");
            SimpleAssert.eq(1, original.next(), "fallback retains the special cell");
        }
    }

    private static void paidGetterFallback() {
        for (Runnable failingGetter : java.util.Arrays.<Runnable>asList(
            () -> { throw new IllegalStateException("unknown native getter"); },
            () -> { throw new NoClassDefFoundError("optional native implementation"); })) {
            var mixed = new HologramNativeExecutionRows();
            mixed.add(paidSolid(-16, 5, 0));
            mixed.add(paidGetter(3, failingGetter));
            mixed.add(paidSolid(8, 1, 0));
            var order = new HologramNativeProjectionJob.PaidChunkOrder(mixed.view(), -8, -16, key -> 3);
            SimpleAssert.that(
                order.advance(() -> true, () -> true, HologramConstructionJobsRegression::exercisePaidGetter)
                    && order.cursor() == null,
                "a native eligibility exception abandons the candidate");
            var original = mixed.view()
                .topology()
                .cursor();
            for (int ordinal : new int[] { 0, 1, 2, -1 })
                SimpleAssert.eq(ordinal, original.next(), "native exception leaves the original cursor intact");
        }
    }

    private static HologramNativeTargetPlan.Cell paidGetter(int y, Runnable body) {
        var block = new Block(Material.rock) {

            @Override
            public Material getMaterial() {
                body.run();
                return super.getMaterial();
            }
        };
        return new HologramNativeTargetPlan.Cell(
            8,
            y,
            0,
            block,
            0,
            new ItemStack(Blocks.stonebrick),
            -1,
            null,
            null,
            null,
            null,
            false);
    }

    private static HologramBlueprintResources.ExactKey exercisePaidGetter(HologramNativeTargetPlan.Cell cell) {
        cell.block()
            .getMaterial();
        return HologramNativeProjectionJob.ordinaryPaidShell(cell);
    }

    private static HologramNativeTargetPlan.Cell solid(int x, int y, int z, int meta) {
        return solid(x, y, z, Blocks.stone, meta);
    }

    private static HologramNativeTargetPlan.Cell paidSolid(int x, int y, int z) {
        return solid(x, y, z, Blocks.stonebrick, 0);
    }

    private static HologramNativeTargetPlan.Cell solid(int x, int y, int z, Block block, int meta) {
        return new HologramNativeTargetPlan.Cell(
            x,
            y,
            z,
            block,
            meta,
            new ItemStack(block, 1, meta),
            -1,
            null,
            null,
            null,
            null,
            false).execution();
    }

    private static void finalizedSelection(sun.misc.Unsafe unsafe) throws ReflectiveOperationException {
        for (int selection = 0; selection < 3; selection++) {
            var world = HologramPlacementFixtureWorld.create(unsafe);
            var player = HologramLibraryServiceRegression
                .placementPlayer(unsafe, world, "FinalizedSelection" + selection);
            try {
                player.posY = 64;
                player.capabilities.allowEdit = player.capabilities.isCreativeMode = true;
                var session = new HologramSession(player, 0, 64, 0, false, 1);
                session.materialContext = new HologramMaterials.Context(player, session.materialSettings, session.slot);
                var target = HologramNativeConstruction.projection(solid(1, 0, 0, 0));
                final int scenario = selection;
                var source = new Source(
                    session,
                    java.util.Arrays.asList(
                        new HologramConstructionJobs.Target(1, 64, 0, target, false, false),
                        new HologramConstructionJobs.Target(2, 64, 0, target, false, false))) {

                    private int currentChecks, committedChecks;

                    @Override
                    public HologramStockNativeWire.Operation operation() {
                        return HologramStockNativeWire.Operation.BUILD;
                    }

                    @Override
                    public boolean selectsFinalizedRows() {
                        return true;
                    }

                    @Override
                    public boolean current() {
                        currentChecks++;
                        return super.current();
                    }

                    @Override
                    public HologramConstructionJobs.Target next(long deadline,
                        java.util.function.BooleanSupplier beforeNativeResolution) {
                        SimpleAssert.eq(
                            committedChecks,
                            currentChecks,
                            "finalized row is selected without another native check");
                        if (scenario != 0) valid = false;
                        if (scenario == 2) {
                            SimpleAssert.that(
                                !beforeNativeResolution.getAsBoolean(),
                                "new descriptor cannot resolve after revocation");
                            return null;
                        }
                        return super.next(deadline);
                    }

                    @Override
                    public void committed(HologramConstructionJobs.Target cell, boolean changed) {
                        super.committed(cell, changed);
                        committedChecks = currentChecks;
                    }
                };
                world.arm();
                var job = HologramConstructionJobs.start(UUID.randomUUID(), 0, source);
                job.step(Long.MAX_VALUE);
                boolean accepted = scenario == 0;
                SimpleAssert
                    .that(
                        job.end
                            == (accepted ? HologramConstructionJobs.End.COMPLETE
                                : HologramConstructionJobs.End.CANCELLED)
                            && job.completed == (accepted ? 2 : 1)
                            && world.getBlock(1, 64, 0) == Blocks.stone
                            && world.getBlock(2, 64, 0) == (accepted ? Blocks.stone : Blocks.air)
                            && !HologramConstructionJournal.pending(player),
                        "same job reuses placement containers and a revoked row neither writes nor opens recovery: "
                            + scenario);
            } catch (IOException failure) {
                throw new AssertionError("finalized selection authority", failure);
            } finally {
                var job = HologramConstructionJobs.find(player);
                if (job != null) HologramConstructionJobs.cancel(player, job.request);
                player.playerNetServerHandler.netManager.channel()
                    .close();
            }
        }
    }

    private static void paidCancellation(sun.misc.Unsafe unsafe) throws ReflectiveOperationException, IOException {
        for (int mode = 0; mode < 3; mode++) {
            boolean probingCancellation = mode == 2;
            int inventory = mode == 1 ? 2 : 3;
            int anchorX = -8, anchorY = 64, anchorZ = -16;
            var world = HologramPlacementFixtureWorld.create(unsafe);
            var player = HologramLibraryServiceRegression.placementPlayer(unsafe, world, "PaidOrder-" + inventory);
            var watcher = new net.minecraft.entity.DataWatcher(player);
            watcher.addObject(6, 20.0F);
            Field watched = TestSupport.field(net.minecraft.entity.Entity.class, "dataWatcher");
            watched.set(player, watcher);
            player.posX = anchorX;
            player.posY = anchorY;
            player.posZ = anchorZ;
            player.capabilities.allowEdit = true;
            player.inventory.mainInventory[1] = new ItemStack(Blocks.stonebrick, inventory);
            var settings = new HologramMaterials.Settings();
            settings.containers = settings.me = false;
            HologramMaterials.write(player.getHeldItem(), settings);
            HologramWorkspace.publishActionEndpoint(player, false);
            var request = UUID.randomUUID();
            try {
                var session = new HologramSession(player, anchorX, anchorY, anchorZ, false, 1);
                session.materialContext = new HologramMaterials.Context(player, session.materialSettings, session.slot);
                var execution = new HologramNativeExecutionRows();
                execution.add(paidSolid(8, 4, 0));
                execution.add(paidSolid(7, 2, 0));
                execution.add(paidSolid(7, 1, 0));
                execution.add(paidSolid(0, 0, 0));
                if (probingCancellation) {
                    execution.add(paidGetter(3, () -> {
                        HologramConstructionJobs.find(player)
                            .step(Long.MAX_VALUE);
                        SimpleAssert
                            .that(HologramConstructionJobs.cancel(player, request), "the getter cancels the live job");
                    }));
                    execution.add(
                        paidGetter(
                            0,
                            () -> {
                                throw new AssertionError("a later native getter ran after reentrant cancellation");
                            }));
                }
                var targets = new ArrayList<HologramConstructionJobs.Target>();
                var demand = new HologramPrepaidMaterials.Demand();
                demand.add(new ItemStack(Blocks.stonebrick), 3, false);
                var prepared = HologramNativeConstruction.projection(paidSolid(8, 4, 0));
                var source = new Source(session, targets) {

                    @Override
                    public HologramStockNativeWire.Operation operation() {
                        return HologramStockNativeWire.Operation.BUILD;
                    }

                    @Override
                    public HologramPrepaidMaterials.Demand prepaidDemand() {
                        return demand;
                    }

                    @Override
                    public HologramMaterials.Context prepaidStock() {
                        return session.materialContext;
                    }

                    @Override
                    public boolean requiresFullPrepayment() {
                        return false;
                    }

                    private HologramNativeProjectionJob.PaidChunkOrder candidate;

                    @Override
                    public boolean preparePaidOrder(HologramPrepaidMaterials prepaid, long deadline,
                        BooleanSupplier authority) {
                        var rows = execution.view()
                            .topology();
                        SimpleAssert.eq((long) inventory, prepaid.reserved(), "the finite balance is reserved once");
                        SimpleAssert.eq(1, prepaid.debitCount(), "one native debit across all preparation slices");
                        if (candidate == null) {
                            candidate = new HologramNativeProjectionJob.PaidChunkOrder(
                                execution.view(),
                                anchorX,
                                anchorZ,
                                prepaid::exactBalance);
                            int[] slice = { 1 };
                            return candidate.advance(() -> slice[0]-- > 0, authority);
                        }
                        boolean ready = probingCancellation
                            ? candidate.advance(
                                () -> System.nanoTime() < deadline,
                                authority,
                                HologramConstructionJobsRegression::exercisePaidGetter)
                            : candidate.advance(deadline, authority);
                        if (!ready) return false;
                        var cursor = candidate.cursor();
                        SimpleAssert.that((cursor != null) == (inventory == 3), "live funded balance selects order");
                        if (cursor == null) cursor = rows.cursor()::next;
                        for (int cell; (cell = cursor.getAsInt()) >= 0;) targets.add(
                            new HologramConstructionJobs.Target(
                                anchorX + rows.x(cell),
                                anchorY + rows.y(cell),
                                anchorZ + rows.z(cell),
                                prepared,
                                false,
                                false));
                        return true;
                    }

                    @Override
                    public void committed(HologramConstructionJobs.Target cell, boolean changed) {
                        SimpleAssert.that(changed, "first selected row is placed natively");
                        SimpleAssert.that(HologramConstructionJobs.cancel(player, request), "cancel exact paid job");
                    }
                };
                world.seed(-1, 65, -16, Blocks.dirt, 0);
                world.arm();
                var job = HologramConstructionJobs.start(request, 0, source);
                job.step(Long.MAX_VALUE);
                SimpleAssert.that(
                    job.end == null && world.writes()
                        .isEmpty() && session.materialContext.count(new ItemStack(Blocks.stonebrick), 64) == 0,
                    "the first paid slice holds the finite stock without changing the world");
                job.step(Long.MAX_VALUE);
                job.step(Long.MAX_VALUE);
                if (probingCancellation) {
                    SimpleAssert.that(
                        job.end == HologramConstructionJobs.End.CANCELLED && job.completed == 0
                            && world.writes()
                                .isEmpty()
                            && !HologramPrepaidJournal.pending(player),
                        "native getter reentry cancels before a world write or an open receipt");
                    SimpleAssert.eq(
                        inventory,
                        session.materialContext.count(new ItemStack(Blocks.stonebrick), 64),
                        "cancelling pending work returns the full reservation");
                    continue;
                }
                boolean reordered = inventory == 3;
                SimpleAssert.that(
                    job.end == HologramConstructionJobs.End.CANCELLED && job.completed == 1,
                    "cancellation preserves exactly one real placement");
                SimpleAssert.eq(
                    reordered ? Blocks.stonebrick : Blocks.air,
                    world.getBlock(-1, 66, -16),
                    "a fully paid job commits its first chunk row");
                SimpleAssert.eq(
                    reordered ? Blocks.air : Blocks.stonebrick,
                    world.getBlock(0, 68, -16),
                    "a short job keeps the old prefix and the other row stays untouched");
                SimpleAssert.eq(Blocks.dirt, world.getBlock(-1, 65, -16), "an unvisited occupied row is untouched");
                SimpleAssert.eq(
                    inventory - 1,
                    session.materialContext.count(new ItemStack(Blocks.stonebrick), 64),
                    "settlement refunds every unused prepaid shell exactly once");
                SimpleAssert
                    .that(!HologramPrepaidJournal.pending(player), "material settlement leaves no open receipt");
            } finally {
                var live = HologramConstructionJobs.find(player);
                if (live != null) HologramConstructionJobs.cancel(player, live.request);
                HologramWorkspace.revokeActionEndpoint(player);
                player.playerNetServerHandler.netManager.channel()
                    .close();
            }
        }
    }

    private enum ConflictCase {
        COMPLETE,
        CANCEL,
        SWITCHED_TOOL,
        CHANGED,
        BEDROCK,
        REFUSED,
        AE_OFFLINE,
        SHORT,
        REOCCUPIED
    }

    private static void answerConflict(net.minecraft.entity.player.EntityPlayerMP player,
        HologramConflictWire.Notice review, int destination) {
        var data = Unpooled.buffer();
        try {
            var answer = new HologramConflictWire.Answer();
            answer.request = review.request();
            answer.nonce = review.nonce();
            answer.destination = destination;
            answer.toBytes(data);
            var reply = new HologramConflictWire.Answer();
            reply.fromBytes(data);
            HologramConflictWire.answer(player, reply.request, reply.nonce, reply.destination);
        } finally {
            data.release();
        }
    }

    /** Sparse saved targets use the real editor adapter, native harvest and placement settlement. */
    private static void reviewConflict(sun.misc.Unsafe unsafe, ConflictCase scenario)
        throws ReflectiveOperationException {
        int available = scenario == ConflictCase.SHORT ? 3 : 4;
        var fixture = new HologramNativeSavedWorldRegression.Fixture(unsafe, available);
        var world = fixture.world;
        var player = fixture.player;
        var previous = HologramConflictWire.sender;
        var notices = new ArrayList<HologramConflictWire.Notice>();
        try {
            fixture.login();
            HologramConflictWire.sender = (owner, notice) -> {
                SimpleAssert.that(owner == player, "conflict notice belongs to the original actor");
                var data = Unpooled.buffer();
                try {
                    new HologramConflictWire.Prompt(notice).toBytes(data);
                    var received = new HologramConflictWire.Prompt();
                    received.fromBytes(data);
                    SimpleAssert.eq(notice, received.notice, "conflict details survive transport");
                    notices.add(received.notice);
                } finally {
                    data.release();
                }
            };
            var s = new HologramSession(player, 0, 64, 0, false, 1);
            s.virtual = s.virtualPlacement = s.virtualLocked = true;
            s.virtualPreset = new HologramPresets.Preset();
            s.virtualPreset.schema = 2;
            s.capture = new HologramCapture(null, new ItemStack(net.minecraft.init.Items.feather));
            // Ascending source order must not cause the lower conflict to be harvested first.
            for (int x : new int[] { 5, 4, 3, 2, 1 }) {
                var cell = new HologramCapture.Cell(null, x, 67 - x, 0);
                cell.block = Blocks.stone;
                cell.userPosition = true;
                cell.blueprintBlock = cell.blueprintItem = "minecraft:stone";
                s.work.add(s.capture.cells.size());
                s.capture.cells.add(cell);
                s.planTargets.add(new ItemStack(Blocks.stone));
            }
            var upper = new ClearingBlock() {

                @Override
                public void harvestBlock(net.minecraft.world.World level,
                    net.minecraft.entity.player.EntityPlayer actor, int x, int y, int z, int metadata) {
                    var drop = new net.minecraft.entity.item.EntityItem(
                        level,
                        x + .5,
                        y + .5,
                        z + .5,
                        new ItemStack(net.minecraft.init.Items.emerald, 2));
                    HologramDemolition.DROPS
                        .spawned(new net.minecraftforge.event.entity.EntityJoinWorldEvent(drop, level) {

                            @Override
                            public boolean isCancelable() {
                                return true;
                            }
                        });
                    SimpleAssert.that(drop.isDead, "a captured native drop cannot remain in the world");
                }
            };
            var middle = new ClearingBlock() {

                @Override
                public boolean removedByPlayer(net.minecraft.world.World level,
                    net.minecraft.entity.player.EntityPlayer actor, int x, int y, int z, boolean harvest) {
                    return scenario != ConflictCase.REFUSED && super.removedByPlayer(level, actor, x, y, z, harvest);
                }
            };
            Block lower = scenario == ConflictCase.BEDROCK ? Blocks.bedrock : new ClearingBlock();
            world.seed(1, 66, 0, upper, 0);
            world.seed(2, 65, 0, middle, 0);
            world.seed(3, 64, 0, lower, 0);
            world.seed(4, 63, 0, Blocks.stone, 0);
            world.seed(2, 64, 0, Blocks.dirt, 0);
            var blocked = s.capture.cells.get(2);
            blocked.status = "blocked";
            SimpleAssert.that(
                HologramPlanPolicy.needsMaterials(s, blocked, 2),
                "the occupied saved target is charged in the pre-placement quote");
            HologramPlacementJobs.begin(s, new net.minecraft.nbt.NBTTagCompound());
            var job = HologramConstructionJobs.find(player);
            SimpleAssert.that(job != null, "conflict-aware captured source admitted " + s.status);
            world.arm();
            for (int i = 0; i < 8 && notices.isEmpty() && !job.terminal; i++) job.step(Long.MAX_VALUE);
            SimpleAssert.eq(1, notices.size(), "one conflict review " + scenario + " " + job.reason);
            var review = notices.get(0);
            SimpleAssert.that(
                review.reason()
                    .isEmpty()
                    && review.request()
                        .equals(job.request)
                    && review.total() == 3
                    && review.removed() == 0,
                "only actual obstructions are selected, excluding matching and air cells");
            HologramConflictWire.answer(player, job.request, UUID.randomUUID(), 0);
            HologramConflictWire.answer(player, UUID.randomUUID(), review.nonce(), 0);
            job.step(Long.MAX_VALUE);
            SimpleAssert.that(
                !job.terminal && notices.size() == 1
                    && world.writes()
                        .isEmpty()
                    && job.prepaid == null
                    && player.inventory.mainInventory[1].stackSize == available,
                "an unrelated answer cannot authorize demolition or reserve supplies");
            if (scenario == ConflictCase.CHANGED) world.setBlockMetadataWithNotify(3, 64, 0, 1, 3);
            if (scenario == ConflictCase.REOCCUPIED)
                world.afterNextBlockWrite = () -> world.setBlock(5, 62, 0, Blocks.dirt, 0, 3);
            boolean cancel = scenario == ConflictCase.CANCEL;
            if (scenario == ConflictCase.SWITCHED_TOOL) player.inventory.currentItem = 1;
            answerConflict(player, review, cancel ? -1 : scenario == ConflictCase.AE_OFFLINE ? 1 : 0);
            answerConflict(player, review, cancel ? 0 : -1);
            for (int i = 0; i < 16 && !job.published(); i++) job.step(Long.MAX_VALUE);
            SimpleAssert.that(
                job.published() && !HologramPrepaidJournal.pending(player)
                    && !HologramConstructionJournal.pending(player),
                "one answer settles once without orphaning a receipt " + scenario + " " + job.reason);
            SimpleAssert.that(
                world.getBlock(2, 64, 0) == Blocks.dirt && !world.writes()
                    .contains("2,64,0")
                    && !world.writes()
                        .contains("4,63,0"),
                "matching and unselected cells remain intact " + scenario);
            int stock = s.materialContext.count(new ItemStack(Blocks.stone), 64);
            SimpleAssert.eq(
                world.getBlock(1, 66, 0) == upper ? 0 : 2,
                s.materialContext.count(new ItemStack(net.minecraft.init.Items.emerald), 64),
                "committed drops survive both successful placement and interrupted demolition exactly once");
            if (scenario == ConflictCase.COMPLETE) {
                SimpleAssert.that(
                    job.end == HologramConstructionJobs.End.COMPLETE && job.completed == 4
                        && job.satisfied == 1
                        && notices.size() == 1
                        && stock == 0,
                    "all conflicts settle before one build using only the four missing shells " + job.reason);
                SimpleAssert.eq(
                    java.util.Arrays.asList("1,66,0", "2,65,0", "3,64,0"),
                    world.writes()
                        .subList(0, 3),
                    "all removals precede placement in descending height");
                for (int x = 1; x <= 5; x++)
                    SimpleAssert.eq(Blocks.stone, world.getBlock(x, 67 - x, 0), "automatic placement " + x);
                return;
            }
            SimpleAssert.that(
                job.end != HologramConstructionJobs.End.COMPLETE && job.completed == 0 && stock == available,
                "a stopped demolition never starts placing or keeps supplies " + scenario);
            if (!cancel) SimpleAssert.that(
                notices.size() == 2 && !notices.get(1)
                    .reason()
                    .isEmpty(),
                "a failed removal reports the obstruction once " + scenario);
            if (scenario == ConflictCase.REFUSED) {
                var refusal = notices.get(1);
                SimpleAssert.that(
                    refusal.removed() == 1 && refusal.x() == 2
                        && refusal.y() == 65
                        && refusal.z() == 0
                        && world.isAirBlock(1, 66, 0)
                        && world.getBlock(2, 65, 0) == middle
                        && world.getBlock(3, 64, 0) == lower,
                    "native refusal stops before touching any later member and reports the actual removal");
            } else if (scenario == ConflictCase.REOCCUPIED) {
                SimpleAssert.eq(Blocks.dirt, world.getBlock(5, 62, 0), "new obstacles never inherit earlier consent");
            } else {
                SimpleAssert.that(
                    world.writes()
                        .isEmpty() && world.getBlock(1, 66, 0) == upper
                        && world.getBlock(2, 65, 0) == middle
                        && world.getBlock(3, 64, 0) == lower,
                    "preflight fails before the first harvest " + scenario);
            }
        } finally {
            var live = HologramConstructionJobs.find(player);
            if (live != null) HologramConstructionJobs.cancel(player, live.request);
            HologramConflictWire.sender = previous;
            fixture.close();
        }
    }

    private static void admissionClose(sun.misc.Unsafe unsafe) {
        try {
            var world = HologramPlacementFixtureWorld.create(unsafe);
            var fake = (net.minecraftforge.common.util.FakePlayer) unsafe
                .allocateInstance(net.minecraftforge.common.util.FakePlayer.class);
            UUID actor = UUID.randomUUID();
            for (Field identity : net.minecraft.entity.Entity.class.getDeclaredFields())
                if (identity.getType() == UUID.class) {
                    identity.setAccessible(true);
                    identity.set(fake, actor);
                }
            for (Field profile : net.minecraft.entity.player.EntityPlayer.class.getDeclaredFields())
                if (profile.getType() == com.mojang.authlib.GameProfile.class) {
                    profile.setAccessible(true);
                    profile.set(fake, new com.mojang.authlib.GameProfile(actor, "DisconnectedBuilder"));
                }
            fake.worldObj = world;
            fake.posY = 64;
            fake.inventory = new net.minecraft.entity.player.InventoryPlayer(fake);
            fake.inventory.mainInventory[0] = new net.minecraft.item.ItemStack(
                new com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector());
            fake.capabilities = new net.minecraft.entity.player.PlayerCapabilities();
            fake.capabilities.allowEdit = true;
            fake.inventoryContainer = new net.minecraft.inventory.ContainerPlayer(fake.inventory, false, fake);
            fake.openContainer = fake.inventoryContainer;
            var seat = new HologramSession(fake, 0, 64, 0, false, 1);
            var source = new Source(
                seat,
                Collections.singletonList(new HologramConstructionJobs.Target(0, 64, 0, null, true, false)));
            var job = HologramConstructionJobs.start(UUID.randomUUID(), 0, source);
            SimpleAssert.that(
                fake.playerNetServerHandler == null && job.current(),
                "a native FakePlayer with containers but no connection is admitted without inventing a network GUI");
            job.step(Long.MAX_VALUE);
            SimpleAssert.that(
                job.end == HologramConstructionJobs.End.COMPLETE && source.finishes == 1,
                "the disconnected actor reaches the real common scheduler and one terminal result");

            var player = closePlayer(unsafe, world, "AdmissionCallbacks");
            try {
                var liveSeat = new HologramSession(player, 0, 64, 0, false, 1);
                var cancelledSource = new Source(liveSeat, Collections.emptyList());
                player.closeAction = () -> {
                    var accepted = HologramConstructionJobs.find(player);
                    SimpleAssert.that(
                        accepted != null && accepted.executing,
                        "native close observes this accepted but non-executable job");
                    cancelledSource.onCurrent = () -> HologramConstructionJobs.cancel(player, accepted.request);
                    HologramConstructionJobs.tick(Long.MAX_VALUE);
                    SimpleAssert.eq(
                        0,
                        cancelledSource.prepares,
                        "a tick reentered from native close cannot prepare or mutate this job");
                };
                UUID cancelledRequest = UUID.randomUUID();
                var cancelled = HologramConstructionJobs.start(cancelledRequest, 100, cancelledSource);
                SimpleAssert.that(
                    cancelled.end == HologramConstructionJobs.End.CANCELLED && !HologramConstructionJobs.active(player)
                        && cancelledSource.finishes == 1
                        && cancelledSource.prepares == 0,
                    "cancellation reentered from the current-source callback is terminal before start returns");
                try {
                    HologramConstructionJobs
                        .start(cancelledRequest, 100, new Source(liveSeat, Collections.emptyList()));
                    throw new AssertionError("the cancelled admission request was replayed");
                } catch (IOException expected) {}
                SimpleAssert.eq(1, player.closes, "replayed acceptance never closes another GUI or starts work");

                var failedSource = new Source(liveSeat, Collections.emptyList());
                var successor = new Source(liveSeat, Collections.emptyList());
                successor.waiting = true;
                final HologramConstructionJobs.Job[] replacement = { null };
                player.failClose = true;
                failedSource.onFinish = () -> {
                    player.failClose = false;
                    try {
                        replacement[0] = HologramConstructionJobs.start(UUID.randomUUID(), 102, successor);
                    } catch (IOException failure) {
                        throw new AssertionError(failure);
                    }
                };
                var failed = HologramConstructionJobs.start(UUID.randomUUID(), 101, failedSource);
                SimpleAssert.that(
                    failed.end == HologramConstructionJobs.End.FAILED && failedSource.finishes == 1
                        && failedSource.prepares == 0
                        && HologramConstructionJobs.find(player) == replacement[0]
                        && replacement[0] != failed
                        && !replacement[0].terminal,
                    "close failure retires only this job and cannot erase a successor installed by its terminal callback");
                HologramConstructionJobs.cancel(player, replacement[0].request);
            } finally {
                var active = HologramConstructionJobs.find(player);
                if (active != null) HologramConstructionJobs.cancel(player, active.request);
                player.playerNetServerHandler.netManager.channel()
                    .close();
            }
        } catch (Exception failure) {
            throw new AssertionError("native close admission boundary", failure);
        }
    }

    static ClosePlayer closePlayer(sun.misc.Unsafe unsafe, HologramPlacementFixtureWorld world, String name)
        throws ReflectiveOperationException {
        var factory = HologramLibraryServiceRegression.class.getDeclaredMethod(
            "player",
            sun.misc.Unsafe.class,
            HologramServiceEditRegression.ReadOnlyWorld.class,
            UUID.class,
            String.class,
            Class.class);
        factory.setAccessible(true);
        var player = (ClosePlayer) factory.invoke(null, unsafe, world, UUID.randomUUID(), name, ClosePlayer.class);
        player.posY = 64;
        player.capabilities.allowEdit = true;
        player.inventoryContainer = new net.minecraft.inventory.ContainerPlayer(player.inventory, false, player);
        player.openContainer = player.inventoryContainer;
        return player;
    }

    static final class ClosePlayer extends net.minecraft.entity.player.EntityPlayerMP {

        int closes;
        boolean failClose;
        Runnable closeAction;

        private ClosePlayer() {
            super(null, null, null, null);
        }

        @Override
        public void closeScreen() {
            closes++;
            Runnable callback = closeAction;
            closeAction = null;
            if (callback != null) callback.run();
            if (failClose) throw new IllegalStateException("fixture native close failure");
        }
    }

    private static void capturedQuote(sun.misc.Unsafe unsafe, int mode) {
        try {
            var world = HologramPlacementFixtureWorld.create(unsafe);
            var player = HologramLibraryServiceRegression.placementPlayer(unsafe, world, "FiniteQuote" + mode);
            player.posY = 64;
            player.capabilities.allowEdit = true;
            player.capabilities.isCreativeMode = mode == 2;
            try {
                var s = new HologramSession(player, 0, 64, 0, false, 1);
                s.virtual = s.virtualPlacement = s.virtualLocked = true;
                s.virtualPreset = new HologramPresets.Preset();
                s.virtualPreset.schema = 2;
                s.materialSettings.main = mode == 1;
                s.materialSettings.containers = false;
                s.materialSettings.me = true;
                s.jobVoucherRequested = mode == 4;
                HologramMaterials.write(s.boundTool, s.materialSettings);
                s.capture = new HologramCapture(
                    null,
                    new net.minecraft.item.ItemStack(net.minecraft.init.Items.feather));
                for (int i = 0; i < (mode == 3 ? 1 : 128); i++) {
                    int x = i % 8 + 1, y = 64 + i / 64, z = i / 8 % 8;
                    var cell = new HologramCapture.Cell(null, x, y, z);
                    cell.block = net.minecraft.init.Blocks.stone;
                    cell.userPosition = true;
                    cell.blueprintBlock = cell.blueprintItem = "minecraft:stone";
                    s.capture.cells.add(cell);
                    s.planTargets.add(new net.minecraft.item.ItemStack(net.minecraft.init.Blocks.stone));
                    s.work.add(i);
                    if (mode == 5) world.seed(x, y, z, net.minecraft.init.Blocks.stone, 0);
                }
                HologramPlacementJobs.begin(s, new net.minecraft.nbt.NBTTagCompound());
                var job = HologramConstructionJobs.find(player);
                SimpleAssert
                    .that(job != null && job.session == s, "finite quote uses the admitted editor adapter " + s.status);
                SimpleAssert.that(!job.source.prepare(0), "deadline before first target cannot finish a quote");
                SimpleAssert.that(job.source.prepare(Long.MAX_VALUE), "finite quote finishes after resumption");
                var demand = job.source.prepaidDemand();
                SimpleAssert.eq(
                    mode == 0,
                    demand != null && !demand.empty(),
                    "only a large exact AE-only build needs a quote: " + mode);
                SimpleAssert.that(
                    world.writes()
                        .isEmpty() && job.prepaid == null,
                    "preparation must not write or withdraw");
            } finally {
                var job = HologramConstructionJobs.find(player);
                if (job != null) HologramConstructionJobs.cancel(player, job.request);
                player.playerNetServerHandler.netManager.channel()
                    .close();
            }
        } catch (Exception failure) {
            throw new AssertionError("finite editor demand", failure);
        }
    }

    private static void capturedSource(sun.misc.Unsafe unsafe) {
        try {
            var world = HologramPlacementFixtureWorld.create(unsafe);
            world.seed(2, 64, 0, new ClearingBlock(), 0);
            world.seed(3, 64, 0, net.minecraft.init.Blocks.dirt, 0);
            world.seed(4, 64, 0, new ClearingBlock(), 0);
            var player = HologramLibraryServiceRegression.placementPlayer(unsafe, world, "ReviewedSource");
            player.posY = 64;
            player.capabilities.allowEdit = true;
            player.capabilities.isCreativeMode = false;
            player.inventory.mainInventory[1] = new net.minecraft.item.ItemStack(net.minecraft.init.Blocks.stone, 3);
            var s = new HologramSession(player, 0, 64, 0, false, 1);
            s.virtual = s.virtualPlacement = s.virtualLocked = true;
            s.virtualPreset = new HologramPresets.Preset();
            s.virtualPreset.schema = 2;
            s.materialSettings.main = true;
            s.materialSettings.containers = s.materialSettings.me = false;
            s.capture = new HologramCapture(null, new net.minecraft.item.ItemStack(net.minecraft.init.Items.feather));
            var cell = new HologramCapture.Cell(null, 1, 64, 0);
            cell.block = net.minecraft.init.Blocks.stone;
            cell.userPosition = true;
            cell.blueprintBlock = cell.blueprintItem = "minecraft:stone";
            s.capture.cells.add(cell);
            s.planTargets.add(new net.minecraft.item.ItemStack(net.minecraft.init.Blocks.stone));
            s.work.add(0);
            try {
                HologramPlacementJobs.begin(s, new net.minecraft.nbt.NBTTagCompound());
                var job = HologramConstructionJobs.find(player);
                SimpleAssert.that(
                    job != null && job.session == s,
                    "reviewed capture enters the sole production scheduler: " + s.status);
                player.inventory.currentItem = 2;
                world.arm();
                HologramConstructionJobs.tick(Long.MAX_VALUE);
                SimpleAssert.that(
                    job.end == HologramConstructionJobs.End.COMPLETE && s.job == 3
                        && world.getBlock(1, 64, 0) == net.minecraft.init.Blocks.stone
                        && player.inventory.mainInventory[1].stackSize == 2
                        && player.inventory.currentItem == 2,
                    "reviewed source uses the native writer once after switching hands, preserving the selected slot");
                player.inventory.currentItem = 0;
                var clear = savedAir(player, 2, 1);
                int beforeRetiredMode = world.writes()
                    .size();
                HologramPlacementJobs.begin(clear, new net.minecraft.nbt.NBTTagCompound());
                SimpleAssert.that(
                    HologramConstructionJobs.find(player) == null && clear.job == 0
                        && clear.status.contains("蓝图仅支持建造")
                        && world.writes()
                            .size() == beforeRetiredMode
                        && world.getBlock(2, 64, 0) instanceof ClearingBlock
                        && world.getBlock(3, 64, 0) == net.minecraft.init.Blocks.dirt
                        && player.inventory.mainInventory[1].stackSize == 2,
                    "saved blueprint replacement mode is refused without world writes or payment");
                player.inventory.currentItem = 0;
                var ignored = savedAir(player, 3, 0);
                int writes = world.writes()
                    .size();
                HologramPlacementJobs.begin(ignored, new net.minecraft.nbt.NBTTagCompound());
                var ignoring = HologramConstructionJobs.find(player);
                SimpleAssert
                    .that(ignoring != null, "mode-zero saved geometry is accepted without adding a clearing mode");
                HologramConstructionJobs.tick(Long.MAX_VALUE);
                SimpleAssert.that(
                    ignoring.end == HologramConstructionJobs.End.COMPLETE && ignoring.completed == 0
                        && world.writes()
                            .size() == writes
                        && world.getBlock(3, 64, 0) == net.minecraft.init.Blocks.dirt,
                    "saved mode-zero air remains geometry and does not remove the existing block");
                var nativeAir = new HologramSession(player, 0, 64, 0, false, 1, false);
                nativeAir.materialSettings.main = true;
                nativeAir.materialSettings.containers = nativeAir.materialSettings.me = false;
                nativeAir.capture = new HologramCapture(
                    null,
                    new net.minecraft.item.ItemStack(net.minecraft.init.Items.feather));
                var required = new HologramCapture.Cell(
                    com.gtnewhorizon.structurelib.structure.StructureUtility.isAir(),
                    4,
                    64,
                    0);
                required.block = net.minecraft.init.Blocks.air;
                nativeAir.capture.cells.add(required);
                nativeAir.planTargets.add(null);
                required.unknown = true;
                SimpleAssert.eq(
                    "protected",
                    HologramPlanPolicy.classify(nativeAir, required, 0),
                    "unknown declarations cannot acquire clearing authority from an air hint");
                required.unknown = false;
                HologramResourcePlanner.refreshPlan(nativeAir);
                SimpleAssert.eq(
                    "blocked",
                    nativeAir.planStatus.get(0),
                    "native required-air build conflicts with an occupied coordinate");
                int beforeRequiredAir = world.writes()
                    .size();
                HologramPlacementJobs.start(nativeAir, new net.minecraft.nbt.NBTTagCompound());
                SimpleAssert.that(
                    HologramConstructionJobs.find(player) == null && nativeAir.job == 0
                        && world.getBlock(4, 64, 0) instanceof ClearingBlock
                        && world.getBlock(3, 64, 0) == net.minecraft.init.Blocks.dirt
                        && world.writes()
                            .size() == beforeRequiredAir
                        && player.inventory.mainInventory[1].stackSize == 2,
                    "required-air build refuses clearing and preserves world blocks and payment");
            } finally {
                var job = HologramConstructionJobs.find(player);
                if (job != null) HologramConstructionJobs.cancel(player, job.request);
                player.playerNetServerHandler.netManager.channel()
                    .close();
            }
        } catch (Exception failure) {
            throw new AssertionError("reviewed capture source", failure);
        }
    }

    private static void legacyFormationBoundary(sun.misc.Unsafe unsafe)
        throws IOException, ReflectiveOperationException {
        var world = HologramPlacementFixtureWorld.create(unsafe);
        var player = HologramLibraryServiceRegression.placementPlayer(unsafe, world, "LegacyFormationGate");
        player.posY = 64;
        player.capabilities.allowEdit = true;
        player.inventory.mainInventory[1] = new net.minecraft.item.ItemStack(net.minecraft.init.Blocks.stone, 3);
        var session = controllerSession(unsafe, world, player);
        try {
            for (boolean formed : new boolean[] { false, true }) {
                session.machine.mMachine = formed;
                for (int mode : new int[] { 0, 1, 2 }) {
                    session.mode = mode;
                    boolean allowed = mode == 0 && !formed;
                    var refusal = HologramPlanPolicy.legacyOperationRefusal(session);
                    SimpleAssert.eq(
                        allowed,
                        refusal.isEmpty(),
                        "legacy build follows cached formation and destructive modes are paused: " + formed
                            + "/"
                            + mode);
                    if (allowed) continue;
                    SimpleAssert.that(
                        refusal.contains(mode == 0 ? "已成型" : "暂不可用"),
                        "legacy refusal explains the current limit: " + refusal);
                    int writes = world.writes()
                        .size();
                    HologramBuildPreparation.directBuild(session, true);
                    SimpleAssert.that(
                        !session.status.isEmpty() && !session.buildAfterCapture,
                        "direct legacy entry refuses before scanning");
                    HologramBuildPreparation.reviewedBuild(session, new net.minecraft.nbt.NBTTagCompound());
                    SimpleAssert.that(
                        !HologramPlanPolicy.constructionAllowed(session),
                        "legacy final admission applies the same refusal");
                    HologramPlacementJobs.begin(session, new net.minecraft.nbt.NBTTagCompound());
                    SimpleAssert.that(
                        HologramConstructionJobs.find(player) == null && session.job == 0
                            && world.writes()
                                .size() == writes
                            && player.inventory.mainInventory[1].stackSize == 3,
                        "legacy job begin refuses without writing or payment: formed=" + formed
                            + ", mode="
                            + mode
                            + ", status="
                            + session.status);
                }
            }
            var machine = session.machine;
            session.machine = null;
            for (int mode : new int[] { 0, 1, 2 }) {
                session.mode = mode;
                SimpleAssert.eq(
                    mode == 0,
                    HologramPlanPolicy.legacyOperationRefusal(session)
                        .isEmpty(),
                    "missing native machine state authorizes only build");
            }
            session.machine = machine;
            var sourceType = Class.forName("com.miaokatze.gtmb.hologram.HologramPlacementJobs$CapturedSource");
            var constructor = sourceType.getDeclaredConstructor(HologramSession.class);
            constructor.setAccessible(true);
            var cell = new HologramConstructionJobs.Target(1, 64, 0, null, true, false);
            session.mode = 0;
            machine.mMachine = false;
            var source = (HologramConstructionJobs.Source) constructor.newInstance(session);
            source.before(cell);
            source.committed(cell, false);
            machine.mMachine = true;
            try {
                source.before(cell);
                throw new AssertionError("matched rows consumed the build formation gate");
            } catch (IOException expected) {}
            machine.mMachine = false;
            source.before(cell);
            source.committed(cell, true);
            machine.mMachine = true;
            source.before(cell);
            SimpleAssert.that(
                source.current(),
                "committed build may form the machine while identity and permissions remain checked");
            session.virtual = true;
            session.mode = 0;
            machine.mMachine = true;
            SimpleAssert.that(
                HologramPlanPolicy.legacyOperationRefusal(session)
                    .isEmpty(),
                "blueprint build never inherits controller formation gating");
        } finally {
            var live = HologramConstructionJobs.find(player);
            if (live != null) HologramConstructionJobs.cancel(player, live.request);
            player.playerNetServerHandler.netManager.channel()
                .close();
        }
    }

    private static void controllerCallbacks(sun.misc.Unsafe unsafe) {
        String thread = Thread.currentThread()
            .getName();
        Thread.currentThread()
            .setName("Server thread");
        try {
            Field bus = net.minecraftforge.common.MinecraftForge.class.getDeclaredField("EVENT_BUS");
            Object base = unsafe.staticFieldBase(bus);
            long offset = unsafe.staticFieldOffset(bus);
            var previous = net.minecraftforge.common.MinecraftForge.EVENT_BUS;
            for (int mutation = 0; mutation < 3; mutation++) {
                var world = HologramPlacementFixtureWorld.create(unsafe);
                var player = HologramLibraryServiceRegression
                    .placementPlayer(unsafe, world, "ControllerBinding" + mutation);
                player.posY = 64;
                player.capabilities.allowEdit = true;
                player.inventory.mainInventory[1] = new net.minecraft.item.ItemStack(
                    net.minecraft.init.Blocks.stone,
                    3);
                var s = controllerSession(unsafe, world, player);
                for (int x = 1; x <= 2; x++) {
                    var cell = new HologramCapture.Cell(
                        com.gtnewhorizon.structurelib.structure.StructureUtility
                            .ofBlock(net.minecraft.init.Blocks.stone, 0),
                        x,
                        64,
                        0);
                    cell.block = net.minecraft.init.Blocks.stone;
                    s.capture.cells.add(cell);
                    s.planTargets.add(new net.minecraft.item.ItemStack(net.minecraft.init.Blocks.stone));
                    s.work.add(x - 1);
                }
                HologramPlacementJobs.begin(s, new net.minecraft.nbt.NBTTagCompound());
                var job = HologramConstructionJobs.find(player);
                SimpleAssert.that(job != null, "physical source admits its original controller: " + s.status);
                int change = mutation;
                int[] callbacks = { 0 };
                unsafe.putObjectVolatile(base, offset, new cpw.mods.fml.common.eventhandler.EventBus() {

                    @Override
                    public boolean post(cpw.mods.fml.common.eventhandler.Event event) {
                        if (event instanceof net.minecraftforge.event.world.BlockEvent.PlaceEvent place
                            && place.player == player) {
                            callbacks[0]++;
                            try {
                                if (change == 0) world.occupants.remove("0,64,0");
                                else if (change == 1) {
                                    Field facing = TestSupport
                                        .field(gregtech.api.metatileentity.BaseMetaTileEntity.class, "mFacing");
                                    facing.set(s.target, net.minecraftforge.common.util.ForgeDirection.EAST);
                                } else {
                                    Field allow = TestSupport.field(s.machine.getClass(), "allow");
                                    allow.setBoolean(s.machine, false);
                                }
                            } catch (ReflectiveOperationException error) {
                                throw new AssertionError(error);
                            }
                        }
                        return false;
                    }
                });
                try {
                    world.arm();
                    HologramConstructionJobs.tick(Long.MAX_VALUE);
                    SimpleAssert.that(
                        callbacks[0] == 1 && job.end == HologramConstructionJobs.End.CANCELLED
                            && world.getBlock(1, 64, 0) == net.minecraft.init.Blocks.air
                            && world.getBlock(2, 64, 0) == net.minecraft.init.Blocks.air
                            && player.inventory.mainInventory[1].stackSize == 3,
                        "controller removal, facing change and native access revocation stop later cells and refund the candidate: "
                            + change
                            + " / "
                            + s.status);
                } finally {
                    unsafe.putObjectVolatile(base, offset, previous);
                    var live = HologramConstructionJobs.find(player);
                    if (live != null) HologramConstructionJobs.cancel(player, live.request);
                    player.playerNetServerHandler.netManager.channel()
                        .close();
                }
            }
        } catch (Exception failure) {
            throw new AssertionError("physical controller callback binding", failure);
        } finally {
            Thread.currentThread()
                .setName(thread);
        }
    }

    private static HologramSession controllerSession(sun.misc.Unsafe unsafe, HologramPlacementFixtureWorld world,
        net.minecraft.entity.player.EntityPlayerMP player) throws ReflectiveOperationException {
        var tileType = Class
            .forName("com.miaokatze.gtmb.hologram.HologramNativeControllerAccessRegression$PrivateController");
        var machineType = Class
            .forName("com.miaokatze.gtmb.hologram.HologramNativeControllerAccessRegression$AccessMachine");
        var tile = (gregtech.api.metatileentity.BaseMetaTileEntity) unsafe.allocateInstance(tileType);
        var machine = (gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase<?>) unsafe
            .allocateInstance(machineType);
        tile.setWorldObj(world);
        tile.yCoord = 64;
        TestSupport.set(
            gregtech.api.metatileentity.BaseMetaTileEntity.class,
            tile,
            "mFacing",
            net.minecraftforge.common.util.ForgeDirection.NORTH);
        TestSupport.set(
            gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase.class,
            machine,
            "mExtendedFacing",
            com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing.DEFAULT);
        Field allow = TestSupport.field(machineType, "allow");
        allow.setBoolean(machine, true);
        machine.setBaseMetaTileEntity(tile);
        world.occupants = new java.util.HashMap<>();
        world.occupants.put("0,64,0", tile);
        world.seed(0, 64, 0, net.minecraft.init.Blocks.stone, 0);
        var session = new HologramSession(player, 0, 64, 0, true, 1);
        session.materialSettings.main = true;
        session.materialSettings.containers = session.materialSettings.me = false;
        session.capture = new HologramCapture(
            machine,
            new net.minecraft.item.ItemStack(net.minecraft.init.Items.feather));
        return session;
    }

    private static HologramSession savedAir(net.minecraft.entity.player.EntityPlayerMP player, int x, int mode) {
        var session = new HologramSession(player, 0, 64, 0, false, 1, false);
        session.mode = mode;
        session.virtual = session.virtualPlacement = session.virtualLocked = true;
        session.virtualPreset = new HologramPresets.Preset();
        session.virtualPreset.schema = 2;
        session.materialSettings.main = true;
        session.materialSettings.containers = session.materialSettings.me = false;
        session.capture = new HologramCapture(null, new net.minecraft.item.ItemStack(net.minecraft.init.Items.feather));
        var cell = new HologramCapture.Cell(null, x, 64, 0);
        cell.block = net.minecraft.init.Blocks.air;
        cell.blueprintBlock = "minecraft:air";
        cell.userPosition = true;
        session.capture.cells.add(cell);
        session.planTargets.add(null);
        session.work.add(0);
        return session;
    }

    private static void updates(HologramSession session) throws Exception {
        try (var queue = GtMachineUpdateTestSupport.open()) {
            Map<net.minecraft.world.World, RunnableMachineUpdate> nativeQueue = queue.handlers;
            var source = new Source(session, Collections.emptyList());
            source.waiting = true;
            var job = HologramConstructionJobs.start(UUID.randomUUID(), 4, source);
            try (var scope = job.updates.open()) {
                HologramMachineUpdateBatch.suppressDuplicate(session.player.worldObj, 1, 64, 0);
            }
            HologramConstructionJobs.tick(Long.MAX_VALUE);
            try (var scope = job.updates.open()) {
                HologramMachineUpdateBatch.suppressDuplicate(session.player.worldObj, 2, 64, 0);
            }
            HologramConstructionJobs.tick(Long.MAX_VALUE);
            SimpleAssert
                .that(nativeQueue.isEmpty(), "native requests from multiple slices remain job-local until termination");
            SimpleAssert.that(
                HologramGtMachineUpdates.isCurrentThreadEnabled(),
                "every yielded slice restores the original thread switch");
            HologramConstructionJobs.cancel(session.player, job.request);
            SimpleAssert.that(
                nativeQueue.containsKey(session.player.worldObj),
                "cancellation flushes the accumulated native requests");
            nativeQueue.clear();
            var failure = new Source(session, Collections.emptyList());
            failure.fail = true;
            var failed = HologramConstructionJobs.start(UUID.randomUUID(), 5, failure);
            try (var scope = failed.updates.open()) {
                HologramMachineUpdateBatch.suppressDuplicate(session.player.worldObj, 3, 64, 0);
            }
            HologramConstructionJobs.tick(Long.MAX_VALUE);
            SimpleAssert.that(
                failed.end == HologramConstructionJobs.End.FAILED && nativeQueue.containsKey(session.player.worldObj),
                "exceptions flush actual native requests through the same terminal boundary");
            SimpleAssert.that(
                HologramGtMachineUpdates.isCurrentThreadEnabled(),
                "exception cleanup restores the native thread switch");
            nativeQueue.clear();
            HologramGtMachineUpdates.setCurrentThreadEnabled(false);
            var disabled = new HologramMachineUpdateBatch.Updates();
            try (var scope = disabled.open()) {
                HologramMachineUpdateBatch.suppressDuplicate(session.player.worldObj, 8, 64, 0);
                disabled.finish();
            }
            SimpleAssert.that(
                !HologramGtMachineUpdates.isCurrentThreadEnabled() && nativeQueue.isEmpty(),
                "an originally disabled caller is never forced on");
            HologramGtMachineUpdates.setCurrentThreadEnabled(true);
            HologramGtMachineUpdates.setMachineUpdateValues(session.player.worldObj, 9, 64, 0);
            SimpleAssert.that(
                nativeQueue.containsKey(session.player.worldObj),
                "unrelated native updates outside the scope remain immediate");
            nativeQueue.clear();
            var preparation = new Source(session, Collections.emptyList());
            preparation.emitUpdates = true;
            preparation.waiting = true;
            var preparing = HologramConstructionJobs.start(UUID.randomUUID(), 6, preparation);
            HologramConstructionJobs.tick(Long.MAX_VALUE);
            SimpleAssert.that(
                nativeQueue.containsKey(session.player.worldObj),
                "source preparation remains outside construction suppression and retains native update behavior");
            nativeQueue.clear();
            HologramConstructionJobs.cancel(session.player, preparing.request);
            SimpleAssert
                .that(nativeQueue.isEmpty(), "preparation requests were not captured and re-flushed at terminal");
        }
    }

    /** A native fixture block without loot/food/chunk services; harvest ordering/drop capture has its own tests. */
    static class ClearingBlock extends net.minecraft.block.Block {

        ClearingBlock() {
            super(net.minecraft.block.material.Material.rock);
            setHardness(1);
            setHarvestLevel("pickaxe", 0);
        }

        @Override
        public void harvestBlock(net.minecraft.world.World world, net.minecraft.entity.player.EntityPlayer player,
            int x, int y, int z, int metadata) {}

        @Override
        public java.util.ArrayList<net.minecraft.item.ItemStack> getDrops(net.minecraft.world.World world, int x, int y,
            int z, int metadata, int fortune) {
            return new java.util.ArrayList<>();
        }
    }

    private static class Source implements HologramConstructionJobs.Source {

        final HologramSession session;
        final List<HologramConstructionJobs.Target> cells;
        final List<Integer> order = new ArrayList<>();
        int cursor, finishes, prepares;
        boolean waiting, emitUpdates, fail, valid = true;
        Runnable onCurrent, onFinish;

        Source(HologramSession session, List<HologramConstructionJobs.Target> cells) {
            this.session = session;
            this.cells = cells;
        }

        public HologramSession session() {
            return session;
        }

        public HologramStockNativeWire.Operation operation() {
            return HologramStockNativeWire.Operation.DEMOLISH;
        }

        public boolean current() {
            Runnable callback = onCurrent;
            onCurrent = null;
            if (callback != null) callback.run();
            return valid;
        }

        public boolean prepare(long deadline) throws IOException {
            prepares++;
            if (emitUpdates && !HologramMachineUpdateBatch.suppressDuplicate(session.player.worldObj, prepares, 64, 0))
                HologramGtMachineUpdates.setMachineUpdateValues(session.player.worldObj, prepares, 64, 0);
            if (fail) throw new IOException("fixture preparation failed");
            return !waiting;
        }

        public HologramConstructionJobs.Target next(long deadline) {
            return cells.get(cursor++);
        }

        public boolean exhausted() {
            return cursor == cells.size();
        }

        public long total() {
            return cells.size();
        }

        public void committed(HologramConstructionJobs.Target cell, boolean changed) {
            order.add(cell.x);
        }

        public void finished(HologramConstructionJobs.Job job) {
            finishes++;
            if (onFinish != null) onFinish.run();
        }
    }
}
