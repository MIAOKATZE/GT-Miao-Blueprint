// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.minecraft.block.Block;
import net.minecraft.block.BlockAir;
import net.minecraft.block.material.Material;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.config.Configuration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.miaokatze.gtmb.hologram.HologramOrderTeleport.Spot;

import cpw.mods.fml.relauncher.FMLInjectionData;
import sun.misc.Unsafe;

class HologramOrderTeleportPropertyTest {

    @Test
    void serverSettingDefaultsOnAndRejectsDisabledRequestsBeforeTravel(@TempDir Path home) throws Exception {
        Field directory = TestSupport.field(FMLInjectionData.class, "minecraftHome");
        Field setting = TestSupport.field(HologramOrderTeleport.class, "allowed");
        Object previous = directory.get(null);
        boolean allowed = HologramOrderTeleport.enabled();
        try {
            directory.set(null, home.toFile());
            File file = home.resolve("config/gtmb/server-orders.cfg")
                .toFile();
            HologramOrderTeleport.configure(file);
            assertTrue(HologramOrderTeleport.enabled());
            Configuration config = new Configuration(file);
            config.get("orders", "allowTeleport", true)
                .set(false);
            config.save();
            HologramOrderTeleport.configure(file);
            assertFalse(HologramOrderTeleport.enabled());
            assertEquals("orders.return.disabled", HologramOrderTeleport.returnTo(null, -1, 0, 64, 0, 0, 0));
        } finally {
            setting.setBoolean(null, allowed);
            directory.set(null, previous);
        }
    }

    @Property(tries = 64)
    void preservesSafeFractionalPositionAcrossChunkSeams(@ForAll @IntRange(min = -29000000, max = 29000000) int x,
        @ForAll @IntRange(min = -29000000, max = 29000000) int z) throws Exception {
        Floor scene = Floor.create();
        Spot origin = new Spot(x + .125, 64, z + .875);
        assertEquals(origin, HologramOrderTeleport.landing(scene, scene.player, origin.x(), origin.y(), origin.z()));
    }

    @Test
    void blockedOriginUsesNearbySupportButNeverCrossesTheSearchRadius() throws Exception {
        Floor scene = Floor.create();
        scene.wall = true;
        Spot safe = HologramOrderTeleport.landing(scene, scene.player, -.125, 64, .5);
        assertEquals(new Spot(.5, 64, .5), safe);
        scene.ground = 58;
        assertNull(HologramOrderTeleport.landing(scene, scene.player, -.125, 64, .5));
    }

    @Test
    void rejectsUnsafeAndUnloadedDestinations() throws Exception {
        Floor scene = Floor.create();
        for (Material hazard : new Material[] { Material.fire, Material.water, Material.lava, Material.portal,
            Material.cactus, Material.web }) {
            scene.hazard = new Block(hazard) {};
            assertNull(HologramOrderTeleport.landing(scene, scene.player, -1, 64, -1));
        }
        scene.hazard = null;
        scene.occupied = true;
        assertNull(HologramOrderTeleport.landing(scene, scene.player, -1, 64, -1));
        scene.occupied = false;
        scene.unloaded = true;
        assertNull(HologramOrderTeleport.landing(scene, scene.player, -1, 64, -1));
        scene.unloaded = false;
        for (double x : new double[] { Double.NaN, Double.POSITIVE_INFINITY, -30_000_001, 30_000_000 }) {
            assertNull(HologramOrderTeleport.landing(scene, scene.player, x, 64, -1));
        }
    }

    /** Keep vanilla collision checks, replacing only the storage and the entity index. */
    private static final class Floor extends WorldServer {

        private static final Block AIR = new BlockAir() {}, ROCK = new Block(Material.rock) {};
        EntityPlayerMP player;
        int ground;
        boolean wall, occupied, unloaded;
        Block hazard;

        private Floor() {
            super(null, null, "fixture", 0, null, null);
        }

        static Floor create() throws ReflectiveOperationException {
            Unsafe unsafe = (Unsafe) TestSupport.field(Unsafe.class, "theUnsafe")
                .get(null);
            Floor scene = (Floor) unsafe.allocateInstance(Floor.class);
            TestSupport.field(World.class, "collidingBoundingBoxes")
                .set(scene, new ArrayList<AxisAlignedBB>());
            scene.ground = 63;
            scene.player = (EntityPlayerMP) unsafe.allocateInstance(EntityPlayerMP.class);
            scene.player.width = .6f;
            scene.player.height = 1.8f;
            return scene;
        }

        @Override
        public int getHeight() {
            return 256;
        }

        @Override
        public boolean blockExists(int x, int y, int z) {
            return !unloaded;
        }

        @Override
        public Block getBlock(int x, int y, int z) {
            if (unloaded) throw new AssertionError("probed an unloaded chunk");
            if (hazard != null && y == ground) return hazard;
            return y <= ground || wall && x == -1 ? ROCK : AIR;
        }

        @Override
        public List<Entity> getEntitiesWithinAABBExcludingEntity(Entity excluded, AxisAlignedBB box) {
            return Collections.emptyList();
        }

        @Override
        public boolean checkNoEntityCollision(AxisAlignedBB box, Entity except) {
            return !occupied;
        }
    }
}
