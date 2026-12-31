// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import net.minecraft.block.Block;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.chunk.IChunkProvider;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.miaokatze.gtmb.hologram.HologramControllerTarget;
import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;
import com.miaokatze.gtmb.testutil.SimpleAssert;

import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;

/** A world projection draws the target and applies explicit execution receipts without sampling its destination. */
public final class HologramWorldProjectionMatchRegression {

    private HologramWorldProjectionMatchRegression() {}

    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(HologramWorldProjectionMatchRegression.class, args)) return;
        run();
        System.out.println("GTMB_WORLD_PROJECTION_TARGET_ONLY_PASS");
    }

    public static void assertNativeControllerFacing(HologramControllerTarget.Projection local, NBTTagCompound compact,
        ExtendedFacing facing) {
        var workbench = new HologramState.Preparation(local);
        SimpleAssert.that(workbench.step(64, Long.MAX_VALUE), "local workbench prepares the target viewport");
        for (HologramState state : new HologramState[] { workbench.result(), new HologramState(compact) }) {
            int x = state.data.getInteger("x"), y = state.data.getInteger("y"), z = state.data.getInteger("z");
            var geometry = new HologramRenderGeometry(state);
            var anchor = geometry.at(x, y, z);
            SimpleAssert.that(anchor != null && anchor.anchor, "the native target has a controller anchor");
            var access = new HologramBlockAccess(geometry, false);
            var tile = access.getTileEntity(x, y, z);
            SimpleAssert.that(tile instanceof BaseMetaTileEntity, "GT anchor is renderable");
            var base = (BaseMetaTileEntity) tile;
            SimpleAssert
                .eq(facing.getDirection(), base.getFrontFacing(), "native model uses the live controller front");
            var machine = (MTEEnhancedMultiBlockBase<?>) base.getMetaTileEntity();
            SimpleAssert
                .eq(facing, machine.getExtendedFacing(), "native model keeps the live controller rotation and flip");

            try (var world = new HologramWorldMesh()) {
                world.prepare(
                    state,
                    null,
                    Integer.MAX_VALUE,
                    new MiaoVisonLiteRenderer.WorldTransform(0, 0, 0, null, new int[3]));
                SimpleAssert.that(
                    !world.include(anchor.index, x, y, z, anchor),
                    "live controller is visible through its own model");
            }
        }
    }

    static void run() throws ReflectiveOperationException {
        var access = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        access.setAccessible(true);
        var unsafe = (sun.misc.Unsafe) access.get(null);
        var world = (UnreadableWorld) unsafe.allocateInstance(UnreadableWorld.class);
        compareSite((SiteWorld) unsafe.allocateInstance(SiteWorld.class));
        var state = target();
        var first = new MiaoVisonLiteRenderer.WorldTransform(0, 0, 0, null, new int[3]);
        var moved = new MiaoVisonLiteRenderer.WorldTransform(
            100,
            6,
            -30,
            new HologramPreviewPose().turn(false),
            new int[3]);
        try (var mesh = new HologramWorldMesh()) {
            HologramJobVisuals.bind(state);
            mesh.prepare(state, world, Integer.MAX_VALUE, first);
            SimpleAssert.that(visible(mesh, state, 0) && visible(mesh, state, 1), "target cells are visible");
            SimpleAssert.eq(0, mesh.problemCells(), "old site status does not draw a collision");
            mesh.prepare(state, world, Integer.MAX_VALUE, moved);
            SimpleAssert.that(visible(mesh, state, 0) && visible(mesh, state, 1), "anchor and pose do not sample");
            SimpleAssert.eq(0, mesh.pendingSections(), "moving retains immutable target sections");

            var receipt = new NBTTagCompound();
            receipt.setBoolean("jobDelta", true);
            receipt.setString("session", state.session);
            receipt.setLong("batchSeq", 1);
            receipt.setLong("sequence", 1);
            receipt.setIntArray("ackIndices", new int[] { 0, 1 });
            receipt.setIntArray("ackSuccesses", new int[] { 1, 0 });
            var statuses = new NBTTagList();
            statuses.appendTag(new NBTTagString("placed"));
            statuses.appendTag(new NBTTagString("blocked"));
            receipt.setTag("ackStatuses", statuses);
            mesh.jobVisualChanged(state, HologramJobVisuals.accept(state, receipt));
            SimpleAssert
                .that(!visible(mesh, state, 0) && visible(mesh, state, 1), "only a completed receipt hides a cell");
            SimpleAssert.eq(1, mesh.problemCells(), "a failed transaction can mark its actual coordinate");
            SimpleAssert.eq(2, mesh.pendingSections(), "boundary receipts invalidate both existing sections");
        } finally {
            HologramJobVisuals.bind(null);
        }
    }

    private static boolean visible(HologramWorldMesh mesh, HologramState state, int ordinal) {
        var cell = state.cells.get(ordinal);
        return mesh.include(ordinal, cell.x, cell.y, cell.z, cell);
    }

    private static void compareSite(SiteWorld world) {
        var state = target();
        state.data.setBoolean("virtual", false);
        var diff = new HologramIsoSiteDifference();
        var origin = new MiaoVisonLiteRenderer.WorldTransform(0, 0, 0, null, new int[3]);
        try (var mesh = new HologramWorldMesh()) {
            mesh.prepare(state, world, Integer.MAX_VALUE, origin);
            world.block = Blocks.bedrock;
            for (int i = 0; i < 4 && !diff.covers(state); i++) diff.step(world, state);
            SimpleAssert.that(diff.covers(state) && !diff.covers(target()), "bind only the complete local scan");
            mesh.syncSite(diff);
            SimpleAssert.that(!visible(mesh, state, 0) && visible(mesh, state, 1), "real obstacle and empty neighbor");
            SimpleAssert.eq(1, mesh.problemCells(), "conflict has an outline without a duplicate face");
            for (Block block : new Block[] { Blocks.bedrock, Blocks.stone, null, Blocks.air, Blocks.bedrock }) {
                boolean changed = block != world.block;
                world.block = block;
                for (int i = 0; i < 24; i++) diff.step(world, state);
                var sections = new java.util.HashSet<HologramRegionCache.Key>();
                diff.drainChanges(sections);
                SimpleAssert.eq(changed ? 1 : 0, sections.size(), "only changed classifications rebuild");
                if (changed)
                    SimpleAssert.that(sections.contains(HologramRegionCache.key(15, 64, 0)), "changed section");
                sections.clear();
                diff.drainChanges(sections);
                SimpleAssert.that(sections.isEmpty(), "consume changes once for both views");
                SimpleAssert.that(visible(mesh, state, 0) == (block == Blocks.air), "only air displays the ghost");
                SimpleAssert.eq(
                    block == null || block == Blocks.bedrock ? 1 : 0,
                    mesh.problemCells(),
                    "outline follows result");
            }
        }
    }

    private static final class SiteWorld extends WorldClient {

        Block block;

        SiteWorld() {
            super(null, null, 0, null, null);
        }

        @Override
        public boolean blockExists(int x, int y, int z) {
            return x != 15 || block != null;
        }

        @Override
        public Block getBlock(int x, int y, int z) {
            return x == 15 ? block : Blocks.air;
        }

        @Override
        public int getBlockMetadata(int x, int y, int z) {
            return 0;
        }
    }

    private static HologramState target() {
        var snapshot = new NBTTagCompound();
        snapshot.setString("session", "projection-target-only");
        snapshot.setBoolean("virtual", true);
        var rows = new NBTTagList();
        for (int x : new int[] { 15, 16 }) {
            var row = new NBTTagCompound();
            row.setInteger("x", x);
            row.setInteger("y", 64);
            row.setString("id", "minecraft:air");
            row.setString("wantId", "minecraft:stone");
            row.setString("status", "occupied");
            rows.appendTag(row);
        }
        snapshot.setTag("cells", rows);
        return new HologramState(snapshot);
    }

    private static final class UnreadableWorld extends WorldClient {

        UnreadableWorld() {
            super(null, null, 0, null, null);
        }

        @Override
        public IChunkProvider getChunkProvider() {
            throw new AssertionError("Projection queried destination chunks");
        }

        @Override
        public boolean blockExists(int x, int y, int z) {
            throw new AssertionError("Projection checked a destination cell");
        }

        @Override
        public Block getBlock(int x, int y, int z) {
            throw new AssertionError("Projection read a real block");
        }

        @Override
        public int getBlockMetadata(int x, int y, int z) {
            throw new AssertionError("Projection read real metadata");
        }

        @Override
        public TileEntity getTileEntity(int x, int y, int z) {
            throw new AssertionError("Projection read a real tile");
        }
    }
}
