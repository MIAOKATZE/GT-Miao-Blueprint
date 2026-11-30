// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.common.util.ForgeDirection;

import com.miaokatze.gtmb.hologram.HologramNativePlacement;
import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.gtmb.hologram.HologramProjectionIdentity;
import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;

import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.common.blocks.ItemMachines;
import gregtech.common.covers.Cover;

/** Exercises the renderer's real coordinate mask, native event queues and region refresh without a GL context. */
public final class HologramWorldProjectionMatchRegression {

    private HologramWorldProjectionMatchRegression() {}

    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(HologramWorldProjectionMatchRegression.class, args)) return;
        run();
        System.out.println("GTMB_WORLD_PROJECTION_MATCH_PASS events, sections, pose, GT facing, retained NBT boundary");
    }

    static void run() throws Exception {
        Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        unsafeField.setAccessible(true);
        sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);
        Field singleton = null;
        for (Field field : Minecraft.class.getDeclaredFields())
            if (Modifier.isStatic(field.getModifiers()) && field.getType() == Minecraft.class) singleton = field;
        if (singleton == null) throw new AssertionError("Minecraft singleton missing");
        singleton.setAccessible(true);
        Object previous = singleton.get(null);
        Minecraft client = (Minecraft) unsafe.allocateInstance(Minecraft.class);
        FixtureWorld world = (FixtureWorld) unsafe.allocateInstance(FixtureWorld.class);
        world.blocks = new HashMap<>();
        world.metas = new HashMap<>();
        client.theWorld = world;
        singleton.set(null, client);
        try {
            ordinaryEvents(world);
            duplicateEvents(world);
            movingPose(world);
            gtIdentity(world, unsafe);
            nativePayload(world);
            unresolvedIsNotFailure(world);
        } finally {
            MiaoVisonLiteRenderer.releaseWorld();
            singleton.set(null, previous);
        }
    }

    private static void ordinaryEvents(FixtureWorld world) throws Exception {
        HologramState state = state(false, 15, 16, 64);
        install(state, new MiaoVisonLiteRenderer.WorldTransform(0, 0, 0, null, new int[3]));
        var mesh = helper();
        check(visible(state, 0) && visible(state, 1) && visible(state, 2), "unbuilt cells remain visible");
        long queries = mesh.matchQueries();
        int reads = world.reads;
        mesh.prepare(state, world, Integer.MAX_VALUE, mesh.transform());
        check(
            world.reads == reads && mesh.matchQueries() == queries && mesh.compilations() == 0,
            "unchanged preparation performs no idle world query or compilation");
        HologramClient.nativeTileChanged((net.minecraft.world.World) null, 15, 64, 0);
        check(mesh.pendingSections() == 0, "a packet without the active world cannot dirty projection");
        world.put(15, 64, 0, Blocks.stone, 0);
        HologramClient.nativeTileChanged(world, 15, 64, 0);
        MiaoVisonLiteRenderer.worldBlockChanged(15, 64, 0);
        int dirty = mesh.pendingSections();
        check(world.reads == reads && mesh.matchQueries() == queries, "events queue changes without world scans");
        check(
            mesh.sectionDirty(new HologramRegionCache.Key(0, 4, 0))
                && !mesh.sectionDirty(new HologramRegionCache.Key(1, 4, 0))
                && !mesh.sectionDirty(new HologramRegionCache.Key(4, 4, 0)),
            "only the intersecting section receives destination match work");
        MiaoVisonLiteRenderer.worldBlockChanged(15, 64, 0);
        check(mesh.pendingSections() == dirty, "duplicate native events merge into the same dirty work");
        check(
            !visible(state, 0) && visible(state, 1) && visible(state, 2),
            "external placement hides exactly its matching target");
        world.put(15, 64, 0, Blocks.air, 0);
        MiaoVisonLiteRenderer.worldBlockChanged(15, 64, 0);
        check(visible(state, 0), "external removal restores target despite stale satisfied snapshot status");
        world.put(15, 64, 0, Blocks.dirt, 0);
        MiaoVisonLiteRenderer.worldBlockChanged(15, 64, 0);
        check(visible(state, 0), "a wrong replacement remains visible");
        var problems = (Map<?, ?>) field(HologramWorldMesh.class, "problems").get(mesh);
        check(
            problems.containsKey(new HologramRegionCache.Key(0, 4, 0)),
            "native include records a real conflict for the world overlay");
        world.put(15, 64, 0, Blocks.air, 0);
        MiaoVisonLiteRenderer.worldBlockChanged(15, 64, 0);
        check(
            visible(state, 0) && mesh.problemCells() == 0,
            "external conflict removal clears its stale semantic outline");
        world.put(15, 64, 0, Blocks.stone, 0);
        MiaoVisonLiteRenderer.worldChunkChanged(0, 0, 1 << 4);
        check(
            mesh.sectionDirty(new HologramRegionCache.Key(0, 4, 0))
                && !mesh.sectionDirty(new HologramRegionCache.Key(4, 4, 0)),
            "S21/S26 data queues relevant sections without touching distant targets");
        check(!visible(state, 0), "received section data uses the same exact world matching gate");
        world.unloaded = true;
        MiaoVisonLiteRenderer.worldChunkChanged(0, 0, 0xffff);
        check(visible(state, 0), "unloaded chunk cannot prove target match");
        world.unloaded = false;
        check(
            state.cells.size() == 3 && state.regions.at(64, 64, 0) != null,
            "world changes retain complete immutable UI/picking source");
        MiaoVisonLiteRenderer.releaseWorld();
        MiaoVisonLiteRenderer.worldChunkChanged(0, 0, 0xffff);
        MiaoVisonLiteRenderer.worldBlockChanged(15, 64, 0);
        check(mesh.pendingSections() == 0 && mesh.descriptorTargets() == 0, "world teardown drops all owned work");
        world.blocks.clear();
    }

    private static void movingPose(FixtureWorld world) throws Exception {
        HologramState state = state(true, 15);
        HologramPreviewPose pose = new HologramPreviewPose().turn(false)
            .turn(true);
        var transform = new MiaoVisonLiteRenderer.WorldTransform(100, 70, -30, pose, new int[] { 2, 64, -1 });
        int[] at = transform.apply(15, 64, 0);
        check(
            Arrays.equals(new int[] { 15, 64, 0 }, transform.inverse(at[0], at[1], at[2])),
            "translated/rotated authored pivot is reversible");
        world.put(15, 64, 0, Blocks.stone, 0);
        install(state, transform);
        check(visible(state, 0), "source-position match cannot hide a moved target");
        world.put(at[0], at[1], at[2], Blocks.stone, 0);
        MiaoVisonLiteRenderer.worldBlockChanged(at[0], at[1], at[2]);
        check(!visible(state, 0), "matching uses final rotated destination");
        var next = new MiaoVisonLiteRenderer.WorldTransform(101, 70, -30, pose, new int[] { 2, 64, -1 });
        helper().prepare(state, world, Integer.MAX_VALUE, next);
        check(visible(state, 0), "moving anchor invalidates former matching identity");
        var mesh = helper();
        mesh.prepare(state, world, Integer.MAX_VALUE, transform, true);
        long queries = mesh.matchQueries();
        long compilations = mesh.compilations();
        int reads = world.reads;
        for (var follow : Arrays.asList(
            next,
            transform,
            new MiaoVisonLiteRenderer.WorldTransform(100, 70, -30, pose.turn(false), new int[] { 2, 64, -1 }))) {
            mesh.prepare(state, world, Integer.MAX_VALUE, follow, true);
            MiaoVisonLiteRenderer.worldBlockChanged(at[0], at[1], at[2]);
            MiaoVisonLiteRenderer.worldChunkChanged(at[0] >> 4, at[2] >> 4, 1 << (at[1] >> 4));
            check(visible(state, 0) && mesh.pendingSections() == 0, "free following neither matches nor queues a site");
        }
        check(
            world.reads == reads && mesh.matchQueries() == queries && mesh.compilations() == compilations,
            "free translation and rotation through occupied terrain preserve the source mesh");
        Object unmasked = activeSection(mesh, 0);
        mesh.prepare(state, world, Integer.MAX_VALUE, transform, false);
        check(!visible(state, 0) && mesh.matchedCells() == 1, "explicit lock uses the occupied rotated destination");
        Object section = activeSection(mesh, 0);
        MiaoVisonLiteRenderer.worldChunkChanged(at[0] >> 4, at[2] >> 4, 1 << (at[1] >> 4));
        check(
            !visible(state, 0) && activeSection(mesh, 0) == section,
            "repeated section evidence preserves the existing mask's native mesh");
        int[] nudged = next.apply(15, 64, 0);
        world.put(nudged[0], nudged[1], nudged[2], Blocks.stone, 0);
        mesh.prepare(state, world, Integer.MAX_VALUE, next, false);
        check(
            !visible(state, 0) && activeSection(mesh, 0) == section,
            "locked nudge with the same exact visibility keeps the current native section");
        mesh.prepare(state, world, Integer.MAX_VALUE, next, true);
        check(
            visible(state, 0) && mesh.matchedCells() == 0 && activeSection(mesh, 0) == unmasked,
            "unlock restores the same source geometry without keeping the precise site mask");
        check(
            state.cells.size() == 1 && state.regions.at(15, 64, 0) != null,
            "world masking leaves full UI/picking index intact");
        world.blocks.clear();
    }

    private static void duplicateEvents(FixtureWorld world) throws Exception {
        HologramState original = state(false, 15, 15);
        NBTTagCompound source = (NBTTagCompound) original.data.copy();
        var rows = new NBTTagList();
        rows.appendTag(
            original.cells.get(0)
                .tag());
        var second = original.cells.get(1)
            .tag();
        second.setString("wantId", "minecraft:glass");
        rows.appendTag(second);
        source.setTag("cells", rows);
        HologramState state = new HologramState(source);
        install(state, new MiaoVisonLiteRenderer.WorldTransform(0, 0, 0, null, new int[3]));
        check(visible(state, 0) && visible(state, 1), "overlapping targets preserve independent ordinal identity");
        world.put(15, 64, 0, Blocks.stone, 0);
        MiaoVisonLiteRenderer.worldBlockChanged(15, 64, 0);
        check(
            !visible(state, 0) && visible(state, 1) && helper().matchedCells() == 1,
            "matching stone hides only its own row while overlapping unmatched glass remains");
        world.put(15, 64, 0, Blocks.air, 0);
        MiaoVisonLiteRenderer.worldBlockChanged(15, 64, 0);
        check(visible(state, 0) && visible(state, 1), "removal restores both target rows");
        world.blocks.clear();
    }

    private static void gtIdentity(FixtureWorld world, sun.misc.Unsafe unsafe) throws Exception {
        FixtureGt tile = (FixtureGt) unsafe.allocateInstance(FixtureGt.class);
        field(gregtech.api.metatileentity.CoverableTileEntity.class, "covers").set(tile, new Cover[6]);
        tile.id = 42;
        tile.front = ForgeDirection.NORTH;
        world.tile = tile;
        world.put(3, 64, 0, Blocks.stone, 0);
        ItemStack stack = new ItemStack(new ItemMachines(Blocks.stone), 1, 42);
        var target = HologramProjectionIdentity.target(Blocks.stone, 0, 2, stack, "", null, null);
        check(target.matches(world, 3, 64, 0), "same GT identity and required facing match");
        tile.front = ForgeDirection.SOUTH;
        check(!target.matches(world, 3, 64, 0), "same GT ID with a different facing stays visible");
        tile.front = ForgeDirection.NORTH;
        tile.id = 43;
        check(!target.matches(world, 3, 64, 0), "different GT identity stays visible");
        tile.id = 42;
        NBTTagCompound payload = new NBTTagCompound();
        payload.setString("unsynchronizedInventory", "server-only contents");
        payload.setString("unsynchronizedConfiguration", "server-only configuration");
        var retained = HologramProjectionIdentity.target(Blocks.stone, 0, 2, stack, "", payload, null);
        check(
            retained.matches(world, 3, 64, 0),
            "same GT model is visually hidden even when inventory and business configuration are unsynchronized");
        HologramState model = state(false, 3);
        HologramState.Cell cell = model.cells.get(0);
        field(HologramState.Cell.class, "targetStack").set(cell, stack);
        field(HologramState.Cell.class, "targetFacing").setInt(cell, 2);
        cell.display(false)
            .setTag("nativeTile", payload);
        install(model, new MiaoVisonLiteRenderer.WorldTransform(0, 0, 0, null, new int[3]));
        check(
            !visible(model, 0),
            "the real native mesh filter hides existing GT model despite server-only business NBT");
        MiaoVisonLiteRenderer.releaseWorld();
        NBTTagCompound visual = new NBTTagCompound();
        visual.setInteger("color", 4);
        var colored = HologramProjectionIdentity.target(Blocks.stone, 0, 2, stack, "", payload, null, visual);
        check(!colored.matches(world, 3, 64, 0), "a known different GT visual color keeps its projection");
        HologramPreviewPose pose = new HologramPreviewPose().turn(false);
        var rotated = HologramProjectionIdentity.target(Blocks.stone, 0, 2, stack, "gregtech.fixture", null, pose);
        int[] north = pose.apply(0, 0, -1);
        tile.front = ForgeDirection.getOrientation(north[0] < 0 ? 4 : north[0] > 0 ? 5 : north[2] < 0 ? 2 : 3);
        check(
            rotated != null && rotated.matches(world, 3, 64, 0),
            "GT orientation uses the same cube pose as its destination");
        world.tile = null;
    }

    private static void nativePayload(FixtureWorld world) {
        world.put(6, 64, 0, Blocks.chest, 2);
        NBTTagCompound inventory = new NBTTagCompound();
        inventory.setString("Items", "inventory unavailable on client");
        var chest = HologramProjectionIdentity.target(Blocks.chest, 2, -1, null, "", inventory, null);
        check(chest.matches(world, 6, 64, 0), "a fixed chest model hides independently of its inventory NBT");
        Block block = new Block(Material.rock) {

            @Override
            public boolean hasTileEntity(int metadata) {
                return true;
            }
        };
        HologramNativePlacement.Adapter adapter = new HologramNativePlacement.Adapter() {

            public boolean supports(Block candidate) {
                return candidate == block;
            }

            public TileEntity create(Block candidate, int metadata, NBTTagCompound payload,
                net.minecraft.world.World detached) {
                ConfigTile tile = new ConfigTile();
                tile.config = payload.getInteger("config");
                return tile;
            }

            public List<ItemStack> materials(Block candidate, int metadata, TileEntity tile) {
                return java.util.Collections.emptyList();
            }
        };
        HologramNativePlacement.register("gtmb:projection_fixture", adapter);
        try {
            ConfigTile actual = new ConfigTile();
            actual.config = 7;
            world.tile = actual;
            world.put(6, 64, 0, block, 0);
            NBTTagCompound payload = new NBTTagCompound();
            actual.writeToNBT(payload);
            var target = HologramProjectionIdentity.target(block, 0, -1, null, "", payload, null);
            check(target.matches(world, 6, 64, 0), "native adapter compares a retained special-block payload");
            actual.config = 8;
            check(!target.matches(world, 6, 64, 0), "same special block with different retained NBT stays visible");
            var absent = HologramProjectionIdentity.target(block, 0, -1, null, "", null, null);
            check(!absent.matches(world, 6, 64, 0), "missing native payload never proves a special tile configured");
        } finally {
            HologramNativePlacement.unregister("gtmb:projection_fixture", adapter);
            world.tile = null;
        }
    }

    private static void unresolvedIsNotFailure(FixtureWorld world) throws Exception {
        for (String status : new String[] { "unknown", "unsupported" }) {
            var data = state(false, 31).fullData();
            data.getTagList("cells", 10)
                .getCompoundTagAt(0)
                .setString("status", status);
            var source = new HologramState(data);
            world.blocks.clear();
            install(source, new MiaoVisonLiteRenderer.WorldTransform(0, 0, 0, null, new int[3]));
            check(
                visible(source, 0) && helper().problemCells() == 0,
                "unresolved native target is not a proven model/world failure: " + status);
            world.put(31, 64, 0, Blocks.dirt, 0);
            MiaoVisonLiteRenderer.worldBlockChanged(31, 64, 0);
            check(
                visible(source, 0) && helper().problemCells() == 1,
                "actual occupied conflict retains its semantic problem independently of readiness");
            world.put(31, 64, 0, Blocks.air, 0);
            MiaoVisonLiteRenderer.worldBlockChanged(31, 64, 0);
            check(visible(source, 0) && helper().problemCells() == 0, "cleared live conflict removes its old outline");
        }
        world.blocks.clear();
    }

    private static HologramState state(boolean virtual, int... xs) {
        NBTTagCompound source = new NBTTagCompound();
        source.setString("session", "projection-match-fixture");
        source.setBoolean("virtual", virtual);
        NBTTagList cells = new NBTTagList();
        for (int x : xs) {
            NBTTagCompound cell = new NBTTagCompound();
            cell.setInteger("x", x);
            cell.setInteger("y", 64);
            cell.setString("id", "minecraft:air");
            cell.setString("wantId", "minecraft:stone");
            cell.setString("status", "satisfied"); // stale snapshots must not override current world evidence
            cells.appendTag(cell);
        }
        source.setTag("cells", cells);
        return new HologramState(source);
    }

    private static void install(HologramState state, MiaoVisonLiteRenderer.WorldTransform transform) throws Exception {
        MiaoVisonLiteRenderer.releaseWorld();
        helper().prepare(state, Minecraft.getMinecraft().theWorld, Integer.MAX_VALUE, transform);
    }

    private static HologramWorldMesh helper() throws Exception {
        return (HologramWorldMesh) field(MiaoVisonLiteRenderer.class, "nativeWorldMesh").get(null);
    }

    private static boolean visible(HologramState state, int index) throws Exception {
        helper().advanceMatching(Long.MAX_VALUE, Integer.MAX_VALUE);
        var cell = state.cells.get(index);
        return helper().include(index, cell.x, cell.y, cell.z, cell);
    }

    private static Object activeSection(HologramWorldMesh world, int sectionX) throws Exception {
        var nativeMesh = field(HologramWorldMesh.class, "mesh").get(world);
        return ((Map<?, ?>) field(HologramNativeMesh.class, "sections").get(nativeMesh))
            .get(new HologramRegionCache.Key(sectionX, 4, 0));
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static void check(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private static final class FixtureWorld extends WorldClient {

        Map<String, Block> blocks;
        Map<String, Integer> metas;
        TileEntity tile;
        boolean unloaded;
        int reads;

        FixtureWorld() {
            super(null, null, 0, null, null);
        }

        void put(int x, int y, int z, Block block, int metadata) {
            blocks.put(x + ":" + y + ":" + z, block);
            metas.put(x + ":" + y + ":" + z, metadata);
        }

        @Override
        public boolean blockExists(int x, int y, int z) {
            return !unloaded;
        }

        @Override
        public Block getBlock(int x, int y, int z) {
            reads++;
            return blocks.getOrDefault(x + ":" + y + ":" + z, Blocks.air);
        }

        @Override
        public int getBlockMetadata(int x, int y, int z) {
            return metas.getOrDefault(x + ":" + y + ":" + z, 0);
        }

        @Override
        public TileEntity getTileEntity(int x, int y, int z) {
            return tile;
        }
    }

    private static final class FixtureGt extends BaseMetaTileEntity {

        int id;
        ForgeDirection front;

        @Override
        public int getMetaTileID() {
            return id;
        }

        @Override
        public ForgeDirection getFrontFacing() {
            return front;
        }

        @Override
        public byte getColorization() {
            return -1;
        }
    }

    private static final class ConfigTile extends TileEntity {

        int config;

        @Override
        public void writeToNBT(NBTTagCompound tag) {
            tag.setString("id", "gtmb.projection_fixture");
            tag.setInteger("config", config);
        }
    }

    private static final class OutlineTessellator extends Tessellator {

        int vertices;

        @Override
        public void addVertex(double x, double y, double z) {
            vertices++;
        }
    }
}
