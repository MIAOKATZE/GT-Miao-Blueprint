// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramLockedProjectionLifetime.Step.*;
import static com.miaokatze.gtmb.hologram.TestSupport.set;
import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.TimeUnit;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.network.NetHandlerPlayClient;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;

import org.junit.jupiter.api.Test;

import com.miaokatze.gtmb.hologram.TestSupport;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintPairStore;

/** Synthetic monotonic times, no real client, rendered frames or world construction. */
public class HologramLockedProjectionLifetimeTest {

    /** Full site fixture uses the same isolated registry loader as the other offline GTMB regressions. */
    public static void main(String[] args) throws Exception {
        if (!com.miaokatze.gtmb.testutil.MinecraftTestBootstrap.enter(HologramLockedProjectionLifetimeTest.class, args))
            return;
        new HologramLockedProjectionLifetimeTest().distantOffHandSiteKeepsOnlyTheOriginalGeometryUntilItsOwnSuccess();
        System.out.println("6C SITE + REPEAT PASS: retained geometry, exact controls, matching completion, fresh aim");
    }

    private static long sec(long seconds) {
        return TimeUnit.SECONDS.toNanos(seconds);
    }

    @Test
    void lookingAtTheGhostEveryFrameDoesNotChangeWarningOrExpiry() {
        var life = new HologramLockedProjectionLifetime();
        long start = Long.MAX_VALUE - sec(30); // Clock wraps while the projection is idle.
        life.start(start);
        for (int i = 0; i < 180; ++i) {
            for (int frame = 0; frame < 60; frame++) assertTrue(life.visible(start + sec(i) + frame));
            assertSame(i == 165 ? WARN : KEEP, life.tick(start + sec(i), false));
        }
        assertFalse(life.visible(start + sec(180)));
        assertFalse(life.interact(start + sec(180)));
        assertSame(RELEASE, life.tick(start + sec(180), true), "opening a late panel cannot resurrect it");
    }

    @Test
    void onlyAGenuineActionRearmsTheWarningAndItCannotRenewAfterRelease() {
        var life = new HologramLockedProjectionLifetime();
        life.start(0);
        assertSame(WARN, life.tick(sec(165), false));
        assertTrue(life.interact(sec(173)));
        assertSame(KEEP, life.tick(sec(180), false));
        assertSame(KEEP, life.tick(sec(338) - 1, false));
        assertSame(WARN, life.tick(sec(338), false));
        assertSame(RELEASE, life.tick(sec(353), false));
        assertFalse(life.interact(sec(354)));
    }

    @Test
    void openPanelPendingReviewOrConstructionSuspendsTheTimerNotTheSourceChecks() {
        var life = new HologramLockedProjectionLifetime();
        life.start(0);
        assertSame(WARN, life.tick(sec(165), false));
        assertSame(KEEP, life.tick(sec(178), true));
        assertTrue(life.visible(sec(7600)));
        assertSame(KEEP, life.tick(sec(7600), false));
        assertSame(WARN, life.tick(sec(7765), false));
        assertSame(RELEASE, life.tick(sec(7780), false));
        life.start(sec(8100));
        life.tick(sec(8101), true);
        life.end(); // explicit release (real invalidation, success, cancellation)
        assertSame(RELEASE, life.tick(sec(8102), true));
    }

    @Test
    void switchingHandsChangesUnlockedDisplayOnlyAndNeverCreatesASecondIntent() throws Exception {
        var local = new HologramLocalPlacement();
        var model = new HologramState(new NBTTagCompound());
        set(local, "display", model);
        assertSame(model, local.worldDisplay(true));
        assertNull(local.worldDisplay(false));
        set(local, "locked", true);
        set(local, "anchor", new int[] { 3, 69, -4 });
        var id = local.dockIdentity();
        for (boolean held : new boolean[] { true, false, false, true }) {
            assertSame(model, local.worldDisplay(held));
            assertArrayEquals(new int[] { 3, 69, -4 }, local.anchor());
            assertSame(id, local.dockIdentity());
        }
        var frozen = new HologramLocalPlacement.Submission(null, model, 0, HologramLocalPlacement.reviewOptions());
        local.finish(frozen, true, false);
        assertNull(local.worldDisplay(true));
        assertNull(local.worldDisplay(false));
        assertFalse(local.locked());
    }

    /** No Minecraft constructor, window, game loop, disk store or network. */
    private static <T> T blank(Class<T> type) throws Exception {
        var unsafe = (sun.misc.Unsafe) TestSupport.field(sun.misc.Unsafe.class, "theUnsafe")
            .get(null);
        return type.cast(unsafe.allocateInstance(type));
    }

    private static final class SiteWorld extends WorldClient {

        boolean loaded;
        TileEntity tile;

        private SiteWorld() {
            super(null, null, 0, null, null);
            throw new AssertionError("no game");
        }

        @Override
        public boolean blockExists(int x, int y, int z) {
            return loaded;
        }

        @Override
        public TileEntity getTileEntity(int x, int y, int z) {
            return tile;
        }
    }

    private static final class Fixture {

        final Minecraft mc = blank(Minecraft.class);
        final SiteWorld world = blank(SiteWorld.class);
        final EntityClientPlayerMP player = blank(EntityClientPlayerMP.class);
        final HologramLocalPlacement local = new HologramLocalPlacement();
        final HologramState model = new HologramState(new NBTTagCompound());
        final HologramLibraryClient.DisplaySource source = new HologramLibraryClient.DisplaySource(
            "id",
            "version",
            null,
            null,
            "id",
            "",
            "",
            "");
        final HologramLockedProjectionLifetime life = (HologramLockedProjectionLifetime) TestSupport
            .get(local, "lifetime");

        Fixture() throws Exception {
            mc.theWorld = world;
            mc.thePlayer = player;
            set(player, "sendQueue", blank(NetHandlerPlayClient.class));
            player.inventory = new InventoryPlayer(player);
            set(local, "world", world);
            set(local, "connection", mc.getNetHandler());
            set(local, "player", player);
            set(local, "locked", true);
            set(local, "anchor", new int[] { 3, 69, -4 });
            set(local, "display", model);
            set(local, "source", source);
            life.start(0);
        }
    }

    @Test
    void retainedPlacementUsesRealDisplayAndNoToolAuthorization() throws Exception {
        var f = new Fixture();
        var review = new HologramLocalPlacement.Submission(
            f.source,
            f.model,
            0,
            HologramLocalPlacement.reviewOptions());
        set(f.local, "toolId", "the-original-tool");
        for (ItemStack held : new ItemStack[] { null, blank(ItemStack.class) }) {
            f.player.inventory.mainInventory[0] = held;
            assertSame(f.model, f.local.worldDisplay(f.mc, sec(4)));
            assertNull(f.local.heldPreview(f.mc));
            assertFalse(review.current(f.local, f.mc), "a visible ghost cannot validate a material review");
        }
        f.mc.currentScreen = blank(HologramLibraryMaterialReviewScreen.class);
        f.local.tick(f.mc, sec(179));
        assertTrue(f.local.active());
        assertSame(f.model, f.local.worldDisplay(f.mc, sec(2000)));
        f.mc.currentScreen = null;
        f.local.tick(f.mc, sec(2000));
        assertSame(f.model, f.local.worldDisplay(f.mc, sec(2179)));
        f.local.tick(f.mc, sec(2180));
        assertFalse(f.local.active());
    }

    @Test
    void deathDimensionWorldDisconnectAndRevokedReceiptBeatPendingReview() throws Exception {
        for (int reason = 0; reason < 5; reason++) {
            var f = new Fixture();
            set(f.local, "queuedReview", true);
            f.local.tick(f.mc, sec(1));
            assertSame(f.model, f.local.worldDisplay(f.mc, sec(1000)));
            switch (reason) {
                case 0 -> f.player.isDead = true;
                case 1 -> f.player.dimension++;
                case 2 -> f.mc.theWorld = blank(SiteWorld.class);
                case 3 -> set(f.player, "sendQueue", null);
                case 4 -> {
                    // A newer catalog watcher must not validate the original, revoked receipt.
                    set(f.source, "nativeReceipt", blank(NativeBlueprintPairStore.Receipt.class));
                    f.source.nativeVersion = NativeBlueprintPairStore.watchTemporary(f.source.nativeReceipt);
                    set(f.local, "installedVersion", (java.util.function.BooleanSupplier) () -> false);
                }
            }
            assertNull(f.local.worldDisplay(f.mc, sec(1000)));
            f.local.tick(f.mc, sec(1000));
            assertFalse(f.local.active());
            assertNull(f.local.anchor());
        }
    }

    @Test
    void anUnloadedSiteIsNotReportedAsRemovedButAReplacedTileIsInvalid() throws Exception {
        var f = new Fixture();
        var site = blank(HologramIsoSite.class);
        set(site, "context", HologramClientStockNative.context(f.mc));
        assertSame(HologramIsoSite.Presence.UNLOADED, site.presence(f.mc));
        var original = blank(gregtech.api.metatileentity.BaseMetaTileEntity.class);
        set(site, "declaration", new HologramClientStockNative.DeclarationSite(original, null, 1, 0));
        f.world.loaded = true;
        assertSame(HologramIsoSite.Presence.INVALID, site.presence(f.mc));
        f.world.loaded = false;
        f.player.dimension++;
        assertSame(HologramIsoSite.Presence.INVALID, site.presence(f.mc));
    }

    private void distantOffHandSiteKeepsOnlyTheOriginalGeometryUntilItsOwnSuccess() throws Exception {
        var f = new Fixture();
        var singleton = TestSupport.field(Minecraft.class, "theMinecraft");
        var oldClient = singleton.get(null);
        var oldCasing = gregtech.api.GregTechAPI.sBlockCasings12;
        var oldMachines = gregtech.api.GregTechAPI.sBlockMachines;
        try {
            singleton.set(null, f.mc);
            // Registry-only Forge has no GT graphical tooltip access transformer (see
            // HologramStockNativeClientRegression).
            var thread = Thread.currentThread();
            String threadName = thread.getName();
            try {
                thread.setName("Server thread");
                Class.forName(
                    "gregtech.api.metatileentity.implementations.MTETooltipMultiBlockBase",
                    true,
                    HologramLockedProjectionLifetimeTest.class.getClassLoader());
            } finally {
                thread.setName(threadName);
            }
            set(
                f.mc,
                "mcResourceManager",
                new net.minecraft.client.resources.SimpleReloadableResourceManager(
                    new net.minecraft.client.resources.data.IMetadataSerializer()));
            if (oldCasing == null)
                gregtech.api.GregTechAPI.sBlockCasings12 = blank(gregtech.common.blocks.BlockCasings12.class);
            if (oldMachines == null) gregtech.api.GregTechAPI.sBlockMachines = net.minecraft.init.Blocks.iron_block;
            checkSite(f, false);
            checkSite(f, true);
            checkRepeat(f);
        } finally {
            gregtech.api.GregTechAPI.sBlockCasings12 = oldCasing;
            gregtech.api.GregTechAPI.sBlockMachines = oldMachines;
            singleton.set(null, oldClient);
        }
    }

    private static void checkRepeat(Fixture f) throws Exception {
        var projector = new ItemStack(new com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector());
        String id = new java.util.UUID(11, 22).toString();
        projector.setTagCompound(new NBTTagCompound());
        projector.getTagCompound()
            .setString("gtitHologramToolId", id);
        f.player.inventory.mainInventory[0] = projector;
        f.player.capabilities = new net.minecraft.entity.player.PlayerCapabilities();
        f.player.capabilities.allowEdit = f.player.capabilities.isCreativeMode = true;
        set(f.local, "toolSlot", 0);
        set(f.local, "toolId", id);
        set(f.local, "library", blank(HologramLibraryClient.class));
        set(f.source, "nativeReceipt", blank(NativeBlueprintPairStore.Receipt.class));
        f.source.nativeVersion = NativeBlueprintPairStore.watchTemporary(f.source.nativeReceipt);
        set(f.local, "installedVersion", f.source.nativeVersion);
        f.model.nativeViewport = blank(HologramNativeViewport.class);
        set(f.model.nativeViewport, "copyable", true);
        var intent = HologramLocalPlacement.reviewOptions();
        intent.setInteger(
            "reviewedSources",
            com.miaokatze.gtmb.hologram.HologramProjectedMainPolicy
                .savedPlacementKey(com.miaokatze.gtmb.hologram.HologramMaterials.read(projector), true));
        var submission = new HologramLocalPlacement.Submission(f.source, f.model, 0, intent);
        f.local.finish(submission, true, true);
        assertNull(f.local.worldDisplay(f.mc, sec(1)));
        assertNull(f.local.anchor());
        assertTrue(f.local.canRepeat(), "a completed valid source is parked, not discarded by the idle clock");
        f.local.repeat();
        assertTrue(f.local.activeHeld());
        assertFalse(f.local.locked(), "repeat needs a fresh position");
        assertFalse(submission.current(f.local, f.mc), "the previous material confirmation cannot be reused");
    }

    private static void checkSite(Fixture f, boolean dismiss) throws Exception {
        var site = blank(HologramIsoSite.class);
        var screen = blank(HologramScreen.class);
        var tile = blank(gregtech.api.metatileentity.BaseMetaTileEntity.class);
        tile.setWorldObj(f.world);
        tile.setMetaTileID((short) 236);
        set(tile, "mFacing", net.minecraftforge.common.util.ForgeDirection.NORTH);
        new gregtech.common.tileentities.machines.multi.MTECokeOven("gtmb_6c_fixture").setBaseMetaTileEntity(tile);
        f.world.loaded = true;
        f.world.tile = tile;
        var binding = HologramClientStockNative.DeclarationSite.read(f.world, tile);
        assertNotNull(binding);
        set(site, "context", HologramClientStockNative.context(f.mc));
        set(site, "declaration", binding);
        set(site, "screen", screen);
        set(site, "lifetime", new HologramLockedProjectionLifetime());
        ((HologramLockedProjectionLifetime) TestSupport.get(site, "lifetime")).start(System.nanoTime());
        var metadata = new NBTTagCompound();
        metadata.setBoolean("localStandardController", true);
        metadata.setBoolean("nativeTargetReady", true);
        for (String key : new String[] { "x", "y", "z", "dimension" }) metadata.setInteger(key, 0);
        metadata.setInteger("facing", binding.facing());
        var target = new HologramState(metadata);
        set(target, "cells", java.util.Collections.singletonList(null)); // Only .isEmpty() participates, no fake draw.
        set(screen, "localControllerTarget", target);
        set(screen, "observedFacing", -1);
        set(screen, "mc", f.mc);
        screen.ui = blank(HologramUiModules.class);
        set(screen.ui, "session", blank(HologramUiSession.class));
        set(screen.ui.session, "state", target);
        var state = blank(HologramNativeControllerState.class);
        set(state, "observed", true);
        set(state, "stage", com.miaokatze.gtmb.hologram.HologramStockNativeWire.Stage.UNFORMED);
        set(state, "reason", "");
        set(screen, "nativeControllerState", state);

        var selected = TestSupport.field(HologramIsoSite.class, "active");
        var previousSite = selected.get(null);
        try {
            selected.set(null, site);
            f.player.posX = 1000;
            assertSame(HologramIsoSite.Presence.PRESENT, site.presence(f.mc));
            for (ItemStack held : new ItemStack[] { null, blank(ItemStack.class) }) {
                f.player.inventory.mainInventory[0] = held;
                assertSame(target, HologramIsoSite.retainedDisplay());
                assertNull(HologramIsoSite.reader());
                assertFalse(site.editable());
            }
            assertFalse(HologramIsoSite.interacted(f.model));
            assertTrue(HologramIsoSite.interacted(target));
            var complete = com.miaokatze.gtmb.hologram.HologramStockNativeWire.Phase.COMPLETE;
            HologramIsoSite.constructionReply(blank(HologramScreen.class), complete);
            HologramIsoSite.constructionReply(screen, com.miaokatze.gtmb.hologram.HologramStockNativeWire.Phase.ACTIVE);
            HologramIsoSite
                .constructionReply(screen, com.miaokatze.gtmb.hologram.HologramStockNativeWire.Phase.STOPPED);
            assertSame(target, HologramIsoSite.retainedDisplay());
            if (dismiss) {
                assertNull(HologramIsoSite.get());
                assertTrue(HologramIsoSite.outOfReach());
                assertTrue(HologramIsoSite.dismiss(), "Esc releases a distant, partially completed preview");
                assertFalse(HologramIsoSite.dismiss(), "next Esc belongs to Minecraft");
            } else HologramIsoSite.constructionReply(screen, complete);
            assertFalse(HologramIsoSite.hasTarget());
            assertNull(HologramIsoSite.retainedDisplay());
        } finally {
            selected.set(null, previousSite);
        }
    }

    @Test
    void realControllerCanLoseReachWithoutChangingItsWorldIdentity() {
        Object handler = new Object(), world = new Object(), actor = new Object();
        var ctx = new HologramClientStockNative.Context(handler, world, actor, 4);
        assertTrue(ctx.same(new HologramClientStockNative.Context(handler, world, actor, 4)));
        assertFalse(HologramIsoSite.near(100, 5)); // Such a player cannot read/edit the physical controller.
        assertFalse(ctx.same(new HologramClientStockNative.Context(handler, world, actor, 5)));
        assertFalse(ctx.same(new HologramClientStockNative.Context(handler, new Object(), actor, 4)));
        assertFalse(ctx.same(new HologramClientStockNative.Context(handler, world, new Object(), 4)));
        assertFalse(ctx.same(null));
    }
}
