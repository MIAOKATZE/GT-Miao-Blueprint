// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import java.util.BitSet;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;

import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;
import com.miaokatze.gtmb.testutil.SimpleAssert;

/** Exercise the terrain renderer's native sky and block nibbles independently of GL or a running game. */
public final class HologramAssemblyLightRegression {

    private HologramAssemblyLightRegression() {}

    static void verify() {
        try {
            main(new String[0]);
        } catch (Exception failure) {
            throw new AssertionError("native assembly terrain light", failure);
        }
    }

    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(HologramAssemblyLightRegression.class, args)) return;
        try {
            tunnel(false);
            tunnel(true);
            twoSurfacesAndRoof();
            invalidateOnce();
            System.out
                .println("PASS native assembly light: torch before-image, no-sky, roof change, split-height remesh");
        } finally {
            HologramAssemblyMask.clear();
        }
    }

    private static void invalidateOnce() throws Exception {
        HologramAssemblyMask.clear();
        var world = LightWorld.create(false);
        world.section(65)
            .setExtBlocklightValue(4, 1, 7, 12);
        HologramAssemblyLight.retain(world, 0, 0);
        HologramAssemblyLight.retain(world, 1, 0);
        var index = HologramAssemblyLight.class.getDeclaredField("published");
        index.setAccessible(true);
        var initial = index.get(null);
        for (int i = 0; i < 64; i++) HologramAssemblyLight.external(-33, 0);
        if (initial != index.get(null)) throw new AssertionError("unrelated light updates cloned the index");
        SimpleAssert.eq(pack(0, 12), HologramAssemblyLight.sample(0, 4, 65, 7, 0), "far update keeps snapshot");
        HologramAssemblyLight.external(16, 0);
        var invalidated = index.get(null);
        for (int i = 0; i < 64; i++) HologramAssemblyLight.external(16, 0);
        if (invalidated != index.get(null)) throw new AssertionError("duplicate invalidation cloned the index");
        SimpleAssert.eq(0, HologramAssemblyLight.sample(0, 4, 65, 7, 0), "adjacent change restores real light");
        HologramAssemblyLight.publish(world);
        if (!world.invalidatedY.get(65)) throw new AssertionError("first invalidation lost the touched section");
        HologramAssemblyLight.release(0, 0);
        if (!HologramAssemblyLight.active()) throw new AssertionError("shared owner was released");
        HologramAssemblyLight.release(1, 0);
        if (HologramAssemblyLight.active()) throw new AssertionError("light leak after final release");
    }

    private static int pack(int sky, int block) {
        return sky << 20 | block << 4;
    }

    private static void tunnel(boolean noSky) throws Exception {
        HologramAssemblyMask.clear();
        var world = LightWorld.create(noSky);
        int sky = noSky ? 0 : 3;
        // Adjacent odd/even X occupy the two nibbles of one native array byte.
        var section = world.section(65);
        section.setExtBlocklightValue(4, 1, 7, 12);
        section.setExtBlocklightValue(5, 1, 7, 1);
        if (!noSky) {
            section.setExtSkylightValue(4, 1, 7, sky);
            section.setExtSkylightValue(5, 1, 7, 2);
        }
        HologramAssemblyLight.retain(world, 0, 0);
        section.setExtBlocklightValue(4, 1, 7, 0);
        section.setExtBlocklightValue(5, 1, 7, 13);
        if (!noSky) section.setExtSkylightValue(4, 1, 7, 0);
        SimpleAssert.eq(
            pack(sky, 12),
            HologramAssemblyLight.sample(pack(0, 0), 4, 65, 7, 0),
            "new occluder cannot cast a premature shadow into the torchlit tunnel");
        SimpleAssert.eq(
            pack(sky, 14),
            HologramAssemblyLight.sample(pack(0, 14), 4, 65, 7, 14),
            "the block's native brightness minimum still applies");
        SimpleAssert.eq(
            pack(noSky ? 0 : 2, 1),
            HologramAssemblyLight.sample(pack(noSky ? 0 : 15, 13), 5, 65, 7, 0),
            "incoming lamp and roof removal cannot brighten the held image before release");
        world.skylightSubtracted = 11;
        SimpleAssert.eq(
            pack(noSky ? 0 : 15, 0),
            HologramAssemblyLight.sample(0, 4, 112, 7, 0),
            "empty section uses the native sky nibble; night tint belongs to the renderer lightmap");
        HologramAssemblyLight.release(0, 0);
        SimpleAssert.eq(
            pack(0, 0),
            HologramAssemblyLight.sample(0, 4, 65, 7, 0),
            "released tunnel follows the current native light");
    }

    private static void twoSurfacesAndRoof() throws Exception {
        HologramAssemblyMask.clear();
        var world = LightWorld.create(false);
        world.solid(0, 63, 0);
        world.solid(2, 95, 0);
        for (int x : new int[] { 0, 2 }) {
            HologramAssemblyMask.change(x, 135, 0, 1, world);
            world.solid(x, 135, 0);
        }
        HologramAssemblyMask.publish(world);
        SimpleAssert.eq(pack(15, 0), HologramAssemblyMask.terrainLight(0, 0, 64, 0), "first exposed surface");
        SimpleAssert.eq(pack(15, 0), HologramAssemblyMask.terrainLight(0, 2, 96, 0), "second exposed surface");
        SimpleAssert.that(
            world.invalidatedY.get(64) && world.invalidatedY.get(96),
            "separate surface heights both schedule real terrain render rebuilds");

        world.invalidatedY.clear();
        world.solid(0, 100, 0);
        HologramAssemblyMask.terrainChanged(0, 100, 0);
        HologramAssemblyMask.publish(world);
        SimpleAssert.eq(
            pack(3, 9),
            HologramAssemblyMask.terrainLight(pack(3, 9), 0, 65, 0),
            "external roof replaces the earlier sky exposure while the incoming structure stays hidden");
        SimpleAssert.that(
            world.invalidatedY.get(64),
            "the earlier ground surface is rebuilt when the real roof changes its illumination");
        SimpleAssert
            .that(HologramAssemblyMask.hidden(0, 135, 0), "a lighting change does not release the unpaid visual");
        for (int x : new int[] { 0, 2 }) HologramAssemblyMask.change(x, 135, 0, -1, world);
        HologramAssemblyMask.publish(world);
        SimpleAssert.eq(
            pack(1, 4),
            HologramAssemblyMask.terrainLight(pack(1, 4), 2, 96, 0),
            "terrain uses current native lighting after handoff");
    }

    /** Vanilla chunk storage and heights, with loaded bounds and the renderer's dirty regions under test control. */
    private static final class LightWorld extends WorldServer {

        private Chunk chunk;
        private BitSet invalidatedY;

        private LightWorld() {
            super(null, null, "assembly-light", 0, null, null);
        }

        static LightWorld create(boolean noSky) throws Exception {
            var field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            var world = (LightWorld) ((sun.misc.Unsafe) field.get(null)).allocateInstance(LightWorld.class);
            var provider = new WorldProviderSurface();
            provider.hasNoSky = noSky;
            var nativeProvider = World.class.getDeclaredField("provider");
            nativeProvider.setAccessible(true);
            nativeProvider.set(world, provider);
            world.chunk = new Chunk(world, 0, 0);
            world.invalidatedY = new BitSet(256);
            return world;
        }

        ExtendedBlockStorage section(int y) {
            var sections = chunk.getBlockStorageArray();
            if (sections[y >> 4] == null) sections[y >> 4] = new ExtendedBlockStorage(y & ~15, !provider.hasNoSky);
            return sections[y >> 4];
        }

        void solid(int x, int y, int z) {
            section(y).func_150818_a(x & 15, y & 15, z & 15, Blocks.stone);
            int index = (z & 15) << 4 | (x & 15);
            chunk.heightMap[index] = Math.max(chunk.heightMap[index], y + 1);
        }

        @Override
        public Chunk getChunkFromChunkCoords(int x, int z) {
            if (x != 0 || z != 0) throw new AssertionError("light audit requested an unloaded chunk");
            return chunk;
        }

        @Override
        public boolean blockExists(int x, int y, int z) {
            return x >> 4 == 0 && z >> 4 == 0 && y >= 0 && y < 256;
        }

        @Override
        public Block getBlock(int x, int y, int z) {
            return chunk.getBlock(x & 15, y, z & 15);
        }

        @Override
        public int getHeightValue(int x, int z) {
            return chunk.getHeightValue(x & 15, z & 15);
        }

        @Override
        public void markBlockRangeForRenderUpdate(int x1, int y1, int z1, int x2, int y2, int z2) {
            invalidatedY.set(Math.max(0, y1), Math.min(256, y2 + 1));
        }
    }
}
