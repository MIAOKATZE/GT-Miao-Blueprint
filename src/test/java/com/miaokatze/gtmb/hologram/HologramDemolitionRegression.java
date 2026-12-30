// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.entity.player.PlayerCapabilities;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.stats.StatBase;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.world.GameRules;
import net.minecraft.world.World;
import net.minecraft.world.WorldProviderSurface;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.world.BlockEvent;

import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;
import com.miaokatze.gtmb.register.ProjectorRegistry;
import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;
import com.miaokatze.gtmb.testutil.SimpleAssert;

import cpw.mods.fml.common.eventhandler.Event;
import cpw.mods.fml.common.eventhandler.EventBus;
import gregtech.api.GregTechAPI;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.CommonBaseMetaTileEntity;
import gregtech.api.metatileentity.CommonMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEHatchInputBus;
import gregtech.common.blocks.BlockMachines;
import gregtech.common.blocks.ItemMachines;
import gregtech.common.tileentities.machines.multi.MTEVacuumFreezer;

/** Exact geometry, real vanilla chest callbacks, native failure receipts and Forge capture/permission boundaries. */
public final class HologramDemolitionRegression {

    private HologramDemolitionRegression() {}

    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(HologramDemolitionRegression.class, args)) return;
        run();
        System.out.println("HologramDemolitionRegression PASS");
    }

    public static void run() {
        try {
            geometry();
            nativePreviewConfirmation();
            Field field = TestSupport.field(sun.misc.Unsafe.class, "theUnsafe");
            sun.misc.Unsafe unsafe = (sun.misc.Unsafe) field.get(null);
            resultReceipts(unsafe);
            Scene world = scene(unsafe);
            Player player = (Player) unsafe.allocateInstance(Player.class);
            player.worldObj = world;
            player.inventory = new InventoryPlayer(player);
            player.capabilities = new PlayerCapabilities();
            player.inventory.mainInventory[0] = new ItemStack(Items.diamond_pickaxe);
            player.edit = true;
            EventBus originalBus = MinecraftForge.EVENT_BUS;
            Guard guard = new Guard(originalBus);
            Field busField = MinecraftForge.class.getDeclaredField("EVENT_BUS");
            Object busBase = unsafe.staticFieldBase(busField);
            long busOffset = unsafe.staticFieldOffset(busField);
            unsafe.putObject(busBase, busOffset, guard);
            try {
                captureIsolation(unsafe, world);
                wholeMachineCoverOrigin(world);
                protection(world, player, guard);
                chest(world, player);
                nativeFailure(world, player);
                creativeDrops(world, player);
                boundToolSelection(world, player);
                vanillaHarvestFallback(world, player, guard);
                scopedHarvestPhases(world, player, guard);
                formationAdmissionEndsAtFirstBreakEvent(world, player, guard);
                declaredToolLifecycle(world, player, guard);
                Thread thread = Thread.currentThread();
                String previousName = thread.getName();
                try (AutoCloseable nativeScope = HologramDemolitionDestinationRegression.nativeClassScope()) {
                    thread.setName("Server thread");
                    nativeGtHatches(unsafe, world, player);
                } finally {
                    thread.setName(previousName);
                }
            } finally {
                unsafe.putObject(busBase, busOffset, originalBus);
            }
        } catch (Exception failure) {
            throw new AssertionError("area demolition", failure);
        }
    }

    private static void nativePreviewConfirmation() {
        var body = new HologramFormedMember(11, 64, 20, null, Blocks.stone, 0, null, null, -1, -1, false);
        var controller = new HologramFormedMember(10, 64, 20, null, Blocks.iron_block, 0, null, null, 1, 2, true);
        var plan = new HologramNativeDemolitionPlan(Arrays.asList(body, controller), null);
        for (int destination = 0; destination <= 2; destination++) {
            var preview = plan.preview(destination);
            SimpleAssert.that(
                preview.func_150296_c()
                    .size() == 3 && preview.hasKey(HologramStockNativeWire.DEMOLITION_BODY_COUNT, 3)
                    && preview.getInteger(HologramStockNativeWire.DEMOLITION_BODY_COUNT) == 1
                    && preview.hasKey(HologramStockNativeWire.DEMOLITION_CONTROLLER_COUNT, 3)
                    && preview.getInteger(HologramStockNativeWire.DEMOLITION_CONTROLLER_COUNT) == 1
                    && preview.hasKey(HologramStockNativeWire.DEMOLITION_DESTINATION, 3)
                    && preview.getInteger(HologramStockNativeWire.DEMOLITION_DESTINATION) == destination,
                "native demolition preview carries only the two counts and the confirmation destination");
        }
        SimpleAssert.that(
            plan.members()
                .get(1) == controller,
            "the server retains the controller as the last member");
    }

    private static void geometry() throws IOException {
        HologramAreaSelection selection = new HologramAreaSelection();
        selection.point(1, -17, 14, 15);
        selection.point(2, -15, 17, 17);
        selection.point(1, -16, 13, 15, "add");
        selection.point(2, -14, 18, 16, "add");
        selection.point(1, -16, 15, 15, "subtract");
        selection.point(2, -16, 16, 16, "subtract");
        HologramDemolition.Cursor cursor = new HologramDemolition.Cursor(selection.resolvedRegions(), 256);
        Set<String> expected = new HashSet<>(), actual = new HashSet<>();
        for (int y = 13; y <= 18; y++) for (int x = -17; x <= -14; x++)
            for (int z = 15; z <= 17; z++) if (selection.contains(x, y, z)) expected.add(x + "," + y + "," + z);
        int previous = Integer.MAX_VALUE, steps = 0;
        while (!cursor.done()) {
            SimpleAssert.that(++steps < 1000, "bounded cursor completes disjoint masks");
            if (!cursor.step((cx, sy, cz) -> false)) continue;
            SimpleAssert.that(cursor.y <= previous, "every global upper layer precedes every lower layer");
            previous = cursor.y;
            SimpleAssert.that(actual.add(cursor.x + "," + cursor.y + "," + cursor.z), "overlap never demolishes twice");
        }
        SimpleAssert
            .eq(expected, actual, "add/subtract masks visit exactly the selected cells across chunk boundaries");
        SimpleAssert.eq(
            (long) expected.size(),
            cursor.total,
            "demolition terminal total includes the exact disjoint selection");
        HologramDemolition.Cursor skipped = new HologramDemolition.Cursor(selection.resolvedRegions(), 256);
        Set<String> nonempty = new HashSet<>();
        while (!skipped.done())
            if (skipped.step((cx, sy, cz) -> sy == 1)) nonempty.add(skipped.x + "," + skipped.y + "," + skipped.z);
        expected.removeIf(key -> Integer.parseInt(key.split(",")[1]) >= 16);
        SimpleAssert.eq(
            skipped.total - nonempty.size(),
            skipped.emptyCount,
            "empty section planes count as already satisfied without visiting every air cell");
        SimpleAssert.eq(expected, nonempty, "clipped empty sections skip only their own selected planes");
        HologramDemolition.Cursor unloaded = new HologramDemolition.Cursor(selection.resolvedRegions(), 256);
        boolean rejected = false;
        try {
            while (!unloaded.done()) unloaded.step((cx, sy, cz) -> { throw new IOException("unloaded"); });
        } catch (IOException expectedFailure) {
            rejected = true;
        }
        SimpleAssert.that(rejected && !unloaded.done(), "missing chunk stops before advancing any cell in that plane");
        HologramAreaSelection invalid = new HologramAreaSelection();
        invalid.point(1, 0, -1, 0);
        invalid.point(2, 0, 1, 0);
        rejected = false;
        try {
            new HologramDemolition.Cursor(invalid.resolvedRegions(), 256);
        } catch (IOException expectedFailure) {
            rejected = true;
        }
        SimpleAssert.that(rejected, "invalid world height is rejected before task admission");
    }

    private static void resultReceipts(sun.misc.Unsafe unsafe) throws Exception {
        ReceiptPlayer first = (ReceiptPlayer) unsafe.allocateInstance(ReceiptPlayer.class);
        first.actor = UUID.randomUUID();
        ReceiptPlayer second = (ReceiptPlayer) unsafe.allocateInstance(ReceiptPlayer.class);
        second.actor = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        var result = HologramOperationResult.start("build", request, System.nanoTime() - 1_000_000_000L);
        result.finish(first, "success", 3, 2, 0, 5);
        result.finish(first, "failed", 0, 0, 5, 5);
        SimpleAssert
            .eq(1, first.receipts, "a job-owned receipt emits exactly once across repeated terminal publication");
        HologramOperationResult.start("build", request)
            .finish(second, "success", 3, 2, 0, 5);
        SimpleAssert.eq(1, second.receipts, "independent jobs emit independent localized receipts");
        HologramOperationResult.start("demolish", UUID.randomUUID())
            .finish(first, "cancelled", 1, 0, 0, 5);
        SimpleAssert.eq(2, first.receipts, "a distinct cancelled operation emits its own terminal receipt");
        var interrupted = HologramOperationResult.start("replace", UUID.randomUUID());
        interrupted.finish(first, "failed", 0, 0, 0, 16, "", 1, 0);
        interrupted.finish(first, "failed", 0, 0, 0, 16, "", 0, 0);
        SimpleAssert.eq(3, first.receipts, "interrupted replacement reports once");
        var replacement = first.last.getSiblings()
            .stream()
            .filter(net.minecraft.util.ChatComponentTranslation.class::isInstance)
            .map(net.minecraft.util.ChatComponentTranslation.class::cast)
            .filter(part -> "gtmb.hologram.result.replacement".equals(part.getKey()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("missing count of removed and placed parts"));
        SimpleAssert.that(
            java.util.Arrays.equals(replacement.getFormatArgs(), new Object[] { 1L, 0L }),
            "a harvested old part is reported even when the new part could not be placed");
        var blocked = HologramOperationResult.start("demolish", UUID.randomUUID());
        blocked.blockedAt(-12, 83, 4);
        blocked.finish(first, "partial", 7, 0, 1, 34, "施工受阻，已提交结果保留。");
        blocked.finish(first, "partial", 7, 0, 1, 34);
        SimpleAssert.eq(4, first.receipts, "a blocked demolition reports the coordinate in one terminal message");
        var coordinate = first.last.getSiblings()
            .stream()
            .filter(net.minecraft.util.ChatComponentTranslation.class::isInstance)
            .map(net.minecraft.util.ChatComponentTranslation.class::cast)
            .filter(part -> "gtmb.hologram.result.blocked_at".equals(part.getKey()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("missing blocked demolition coordinate"));
        SimpleAssert.that(
            java.util.Arrays.equals(coordinate.getFormatArgs(), new Object[] { "-12, 83, 4" }),
            "the localized receipt carries one string with the original XYZ coordinate");
    }

    private static Scene scene(sun.misc.Unsafe unsafe) throws Exception {
        Scene scene = (Scene) unsafe.allocateInstance(Scene.class);
        Field random = TestSupport.field(World.class, "rand");
        random.set(scene, new Random(1));
        Field providerField = TestSupport.field(World.class, "provider");
        WorldProviderSurface provider = new WorldProviderSurface();
        provider.worldObj = scene;
        providerField.set(scene, provider);
        scene.rules = new GameRules();
        scene.mine = true;
        return scene;
    }

    private static void captureIsolation(sun.misc.Unsafe unsafe, Scene world) throws Exception {
        EntityItem outside = new EntityItem(world, 0, 64, 0, new ItemStack(Items.diamond, 3));
        SimpleAssert.that(
            !MinecraftForge.EVENT_BUS.post(joinEvent(outside, world)),
            "ordinary drops outside scope stay native");
        try (HologramDemolition.DropScope scope = new HologramDemolition.DropScope(world)) {
            Scene other = scene(unsafe);
            EntityItem foreign = new EntityItem(other, 0, 64, 0, new ItemStack(Items.diamond));
            SimpleAssert
                .that(!MinecraftForge.EVENT_BUS.post(joinEvent(foreign, other)), "another world is never captured");
            EntityJoinWorldEvent canceled = joinEvent(outside, world);
            canceled.setCanceled(true);
            MinecraftForge.EVENT_BUS.post(canceled);
            SimpleAssert.eq(0, scope.items.size(), "previously canceled drops are not fabricated as refunds");
            Throwable[] error = { null };
            Thread thread = new Thread(() -> {
                try {
                    SimpleAssert.that(
                        !MinecraftForge.EVENT_BUS.post(joinEvent(outside, world)),
                        "another thread is never captured");
                } catch (Throwable failure) {
                    error[0] = failure;
                }
            });
            thread.start();
            thread.join();
            if (error[0] != null) throw new AssertionError(error[0]);
            EntityItem forced = new EntityItem(world, 0, 64, 0, new ItemStack(Items.emerald, 7));
            forced.forceSpawn = true;
            SimpleAssert.that(
                MinecraftForge.EVENT_BUS.post(joinEvent(forced, world)),
                "actual scoped native drops are captured");
            SimpleAssert.eq(7, scope.items.get(0).stackSize, "captured actual count remains intact");
            SimpleAssert.that(
                forced.isDead && forced.getEntityItem().stackSize == 0,
                "forceSpawn cannot keep a second live item");
        }
        SimpleAssert.that(
            !MinecraftForge.EVENT_BUS.post(joinEvent(outside, world)),
            "capture always ends with the native callback scope");
        try (var discard = new HologramDemolition.DropScope(world, true, 0, 64, 0, true)) {
            EntityItem cover = new EntityItem(world, 1.1, 64, 0, new ItemStack(Items.emerald));
            cover.forceSpawn = true;
            var canceled = joinEvent(cover, world);
            canceled.setCanceled(true);
            MinecraftForge.EVENT_BUS.post(canceled);
            SimpleAssert.that(
                cover.isDead && cover.getEntityItem().stackSize == 0 && discard.items.isEmpty(),
                "creative also destroys canceled forceSpawn side drops without inventing recovery");
        }
    }

    private static void wholeMachineCoverOrigin(Scene world) {
        TileEntity source = new TileEntity(), neighbor = new TileEntity();
        try (var scope = new HologramDemolition.DropScope(world, true, 0, 64, 0, false, true, source)) {
            EntityItem permissionDrop = new EntityItem(world, 0.5, 64.5, 0.5, new ItemStack(Items.apple));
            SimpleAssert.that(
                !MinecraftForge.EVENT_BUS.post(joinEvent(permissionDrop, world)),
                "a drop from a permission callback precedes native collection");
            scope.capturing = true;
            EntityItem foreign = new EntityItem(world, 0.5, 64.5, 0.5, new ItemStack(Items.diamond));
            SimpleAssert.that(
                HologramDemolition.spawnCoverDrop(
                    neighbor,
                    world,
                    foreign,
                    () -> !MinecraftForge.EVENT_BUS.post(joinEvent(foreign, world))),
                "a different GT tile's cover stays in the world even if it lands in the source cell");
            ItemStack cover = new ItemStack(Items.emerald, 2);
            cover.setTagCompound(new NBTTagCompound());
            cover.getTagCompound()
                .setString("coverData", "preserve");
            EntityItem adjacent = new EntityItem(world, 1.5, 64.5, 0.5, cover);
            SimpleAssert.that(
                !HologramDemolition.spawnCoverDrop(
                    source,
                    world,
                    adjacent,
                    () -> !MinecraftForge.EVENT_BUS.post(joinEvent(adjacent, world))),
                "the exact GT cover is caught across the source cell boundary");
            SimpleAssert.eq(1, scope.items.size(), "only the exact cover is collected");
            SimpleAssert.that(
                ItemStack.areItemStacksEqual(cover, scope.items.get(0)),
                "cover count and tag data match the native entity");
        }
        try (var scope = new HologramDemolition.DropScope(world, true, 0, 64, 0, true, true, source)) {
            scope.capturing = true;
            EntityItem cover = new EntityItem(world, 1.5, 64.5, 0.5, new ItemStack(Items.emerald));
            int liveItems = world.liveItems;
            SimpleAssert.that(
                !HologramDemolition.spawnCoverDrop(source, world, cover, () -> world.spawnEntityInWorld(cover))
                    && cover.isDead
                    && scope.items.isEmpty()
                    && world.liveItems == liveItems,
                "creative whole-machine removal discards the exact GT cover even across the source cell boundary");
        }
    }

    private static void protection(Scene world, Player player, Guard guard) throws IOException {
        world.block = Blocks.bedrock;
        HologramDemolition.Removal result = HologramDemolition.removeBlock(player, world, 0, 64, 0);
        SimpleAssert.that(
            !result.removed && world.block == Blocks.bedrock,
            "hardness -1 survives even direct server invocation");
        world.block = Blocks.stone;
        world.mine = false;
        SimpleAssert.that(
            !HologramDemolition.removeBlock(player, world, 0, 64, 0).removed,
            "spawn/world mining protection is honored");
        world.mine = true;
        player.edit = false;
        SimpleAssert.that(
            !HologramDemolition.removeBlock(player, world, 0, 64, 0).removed,
            "player edit permission is honored");
        player.edit = true;
        guard.cancel = true;
        result = HologramDemolition.removeBlock(player, world, 0, 64, 0);
        SimpleAssert.that(
            !result.removed && result.drops.isEmpty() && world.block == Blocks.stone,
            "Forge cancellation retains original block and creates no drops");
        guard.cancel = false;
        world.block = Blocks.chest;
        world.metadata = 2;
        TileEntityChest laterChest = new TileEntityChest();
        world.tile = laterChest;
        TileEntityChest reviewedChest = new TileEntityChest();
        result = HologramDemolition.removeBlock(
            player,
            world,
            0,
            64,
            0,
            () -> true,
            () -> true,
            (block, meta, tile) -> block == Blocks.chest && meta == 2 && tile == reviewedChest);
        SimpleAssert.that(
            !result.removed && result.drops.isEmpty() && world.block == Blocks.chest && world.tile == laterChest,
            "a different tile installed after review survives even when its block and metadata match");
    }

    private static void chest(Scene world, Player player) throws IOException {
        world.block = Blocks.chest;
        world.metadata = 2;
        TileEntityChest chest = new TileEntityChest();
        world.tile = chest;
        ItemStack cargo = new ItemStack(Items.diamond, 57);
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString("native-cargo", "箱内完整 NBT");
        cargo.setTagCompound(tag);
        chest.setInventorySlotContents(3, cargo);
        chest.setWorldObj(world);
        HologramDemolition.Removal result = HologramDemolition.removeBlock(player, world, 0, 64, 0);
        SimpleAssert.that(
            result.removed && result.failure == null && world.block == Blocks.air && world.tile == null,
            "real vanilla chest is demolished through native lifecycle");
        int diamonds = 0, shells = 0;
        for (ItemStack drop : result.drops) {
            if (drop.getItem() == Items.diamond) {
                diamonds += drop.stackSize;
                SimpleAssert.eq(tag, drop.getTagCompound(), "native chest split stacks retain exact cargo NBT");
            } else
                if (drop.getItem() == net.minecraft.item.Item.getItemFromBlock(Blocks.chest)) shells += drop.stackSize;
                else throw new AssertionError("unexpected fabricated chest drop");
        }
        SimpleAssert.eq(57, diamonds, "all native chest contents captured exactly once");
        SimpleAssert.eq(1, shells, "native chest shell captured exactly once");
        SimpleAssert.eq(0, world.liveItems, "captured chest contents do not remain at source coordinates");
    }

    private static void nativeFailure(Scene world, Player player) throws IOException {
        world.block = new FailingBlock();
        world.metadata = 0;
        world.tile = new TileEntityChest();
        HologramDemolition.Removal result = HologramDemolition.removeBlock(player, world, 0, 64, 0);
        SimpleAssert.that(
            result.removed && result.failure != null && world.block == Blocks.air,
            "unknown TE native failure keeps actual changed world instead of duplicating a restored source");
        SimpleAssert
            .eq(1, result.drops.size(), "drops generated before a native failure remain owned by the recovery result");
        SimpleAssert.eq(11, result.drops.get(0).stackSize, "partial native failure retains the actual generated count");
        EntityItem later = new EntityItem(world, 0, 64, 0, new ItemStack(Items.diamond));
        SimpleAssert.that(
            !MinecraftForge.EVENT_BUS.post(joinEvent(later, world)),
            "exception never leaks capture to later world activity");
    }

    private static void creativeDrops(Scene world, Player player) throws IOException {
        player.capabilities.isCreativeMode = true;
        try {
            world.block = Blocks.chest;
            world.metadata = 2;
            TileEntityChest chest = new TileEntityChest();
            chest.setInventorySlotContents(1, new ItemStack(Items.diamond, 57));
            chest.setWorldObj(world);
            world.tile = chest;
            var result = HologramDemolition.removeBlock(player, world, 0, 64, 0);
            SimpleAssert.that(
                result.removed && result.failure == null && world.tile == null,
                "creative still executes native chest removal");
            SimpleAssert.that(
                result.drops.isEmpty() && world.liveItems == 0,
                "creative native shell and inventory entities never become refunds or live drops");
            world.block = new FailingBlock();
            world.tile = new TileEntityChest();
            result = HologramDemolition.removeBlock(player, world, 0, 64, 0);
            SimpleAssert.that(
                result.removed && result.failure != null && result.drops.isEmpty() && world.liveItems == 0,
                "creative callback failure cannot turn already spawned cargo into recovery");
            EntityItem later = new EntityItem(world, 0, 64, 0, new ItemStack(Items.diamond));
            SimpleAssert.that(
                !MinecraftForge.EVENT_BUS.post(joinEvent(later, world)),
                "creative suppression ends with its exact synchronous operation");
        } finally {
            player.capabilities.isCreativeMode = false;
        }
    }

    private static void boundToolSelection(Scene world, Player player) throws IOException {
        ItemStack admitted = player.inventory.mainInventory[0];
        player.inventory.mainInventory[1] = new ItemStack(Items.apple);
        player.inventory.currentItem = 1;
        try {
            world.block = Blocks.chest;
            world.metadata = 2;
            var chest = new TileEntityChest();
            chest.setWorldObj(world);
            world.tile = chest;
            try (var selected = new HologramConstructionJobs.BoundTool(player, 0)) {
                SimpleAssert.that(
                    player.getHeldItem() == admitted,
                    "native harvest sees the admitted original tool after a hand switch");
                var removal = HologramDemolition.removeBlock(player, world, 0, 64, 0);
                SimpleAssert.that(
                    removal.removed && removal.failure == null,
                    "native harvest remains real after changing hand");
            }
            SimpleAssert.eq(1, player.inventory.currentItem, "native action restores the player's original selection");
            try (var selected = new HologramConstructionJobs.BoundTool(player, 0)) {
                player.inventory.currentItem = 2;
            }
            SimpleAssert.eq(2, player.inventory.currentItem, "a callback's independent selection is never overwritten");
            player.inventory.currentItem = 1;
            try {
                try (var selected = new HologramConstructionJobs.BoundTool(player, 0)) {
                    throw new IOException("fixture callback");
                }
            } catch (IOException expected) {}
            SimpleAssert.eq(1, player.inventory.currentItem, "exception cleanup restores the original selected slot");
            SimpleAssert.that(
                player.inventory.mainInventory[0] == admitted,
                "selection adaptation never moves or copies the admitted tool");
        } finally {
            player.inventory.currentItem = 0;
            player.inventory.mainInventory[1] = null;
        }
    }

    private static void scopedHarvestPhases(Scene world, Player player, Guard guard) throws IOException {
        for (String scenario : new String[] { "immediate", "deferred", "removedForeign", "destroyedForeign",
            "removedForeignTile", "revoked", "nativeFailure", "falseAir", "falseForeign", "falseDrops" }) {
            boolean[] authority = { true };
            ScopedHarvestBlock source = new ScopedHarvestBlock(scenario, authority);
            world.block = source;
            world.metadata = 3;
            world.tile = null;
            world.liveItems = 0;
            HologramDemolition.Removal result = HologramDemolition.removeBlock(
                player,
                world,
                0,
                64,
                0,
                () -> authority[0] && world.block == source && world.metadata == 3 && world.tile == null,
                () -> authority[0]);
            boolean completed = scenario.equals("immediate") || scenario.equals("deferred")
                || scenario.equals("nativeFailure");
            if (completed) {
                SimpleAssert.that(
                    result.removed && world.block == Blocks.air && world.tile == null,
                    "the scoped native removal retains its expected empty result: " + scenario);
                SimpleAssert.eq(
                    1,
                    source.harvests,
                    "native harvest runs exactly once after the legitimate transition: " + scenario);
                SimpleAssert.that(
                    result.drops.size() == 1 && result.drops.get(0)
                        .getItem() == Items.apple && result.drops.get(0).stackSize == 3 && world.liveItems == 0,
                    "only the three actual native-emitted items are captured once: " + scenario);
                SimpleAssert.that(
                    (result.failure != null) == scenario.equals("nativeFailure"),
                    "a failure after native drops preserves both real receipts and the failure");
            } else {
                SimpleAssert.eq(
                    0,
                    source.harvests,
                    "revoked authority or a foreign post-removal cell cannot be harvested: " + scenario);
                SimpleAssert.that(
                    result.failure != null,
                    "interrupted native removal cannot be misreported as complete: " + scenario);
                if (scenario.equals("falseDrops")) SimpleAssert.that(
                    result.drops.size() == 1 && result.drops.get(0)
                        .getItem() == Items.apple && result.drops.get(0).stackSize == 2,
                    "a false native result preserves its actual emitted drops exactly once");
                else SimpleAssert
                    .that(result.drops.isEmpty(), "refused native harvest cannot fabricate a refund: " + scenario);
                SimpleAssert.that(
                    result.removed != scenario.equals("falseDrops"),
                    "a false or interrupted callback reports the actual changed source identity: " + scenario);
                if (!scenario.equals("revoked") && !scenario.equals("falseAir")) SimpleAssert.that(
                    world.block != Blocks.air || world.tile != null,
                    "the foreign block or TE remains untouched by the old source's harvest: " + scenario);
                SimpleAssert.that(
                    source.destroyed == (scenario.equals("destroyedForeign") ? 1 : 0),
                    "foreign identity is checked before and after onBlockDestroyedByPlayer: " + scenario);
            }
        }
        ScopedHarvestBlock source = new ScopedHarvestBlock("immediate", new boolean[] { true });
        world.block = source;
        world.metadata = 3;
        world.tile = null;
        guard.toolCheck = () -> world.block = Blocks.air;
        try {
            var result = HologramDemolition.removeBlock(player, world, 0, 64, 0, () -> true, () -> true);
            SimpleAssert.that(
                result.removed && source.removals == 0 && source.harvests == 0 && result.drops.isEmpty(),
                "air installed by a pre-removal BreakEvent is never mistaken for this removal's authorized transition");
        } finally {
            guard.toolCheck = null;
        }
    }

    private static void vanillaHarvestFallback(Scene world, Player player, Guard guard) throws IOException {
        Block stoneBrick = Blocks.stonebrick;
        SimpleAssert.eq(null, stoneBrick.getHarvestTool(0), "Forge stone bricks use the native item fallback");
        int originalLevel = stoneBrick.getHarvestLevel(0);
        ItemStack previousHeld = player.getHeldItem();
        ItemNekoHologramProjector registered = ProjectorRegistry.projector;
        ItemNekoHologramProjector projector = new ItemNekoHologramProjector();
        ItemStack held = new ItemStack(projector);
        world.block = stoneBrick;
        world.metadata = 0;
        world.tile = null;
        ProjectorRegistry.projector = projector;
        try {
            player.inventory.mainInventory[0] = new ItemStack(Items.diamond_pickaxe);
            SimpleAssert
                .that(stoneBrick.canHarvestBlock(player, 0), "the actual vanilla pickaxe harvests stone bricks");
            player.inventory.mainInventory[0] = held;
            SimpleAssert
                .that(!stoneBrick.canHarvestBlock(player, 0), "ordinary mining grants the projector no ability");
            Runnable checkExactScope = () -> {
                SimpleAssert.that(
                    projector.canHarvestBlock(stoneBrick, held) && !projector.canHarvestBlock(stoneBrick, held.copy())
                        && !projector.canHarvestBlock(Blocks.cobblestone, held),
                    "only the identical held stack and live target get the Forge item fallback");
            };
            guard.toolCheck = checkExactScope;
            guard.refuseHarvest = true;
            var refused = HologramDemolition.removeBlock(
                player,
                world,
                0,
                64,
                0,
                () -> true,
                () -> true,
                (block, meta, tile) -> block == stoneBrick && meta == 0 && tile == null,
                true);
            SimpleAssert.that(
                !refused.removed && refused.drops.isEmpty() && world.block == stoneBrick,
                "the native Forge HarvestCheck can still deny stone brick harvesting");

            guard.refuseHarvest = false;
            // A Forge subscriber can give this same block an explicit requirement after the scope opens.
            guard.toolCheck = () -> stoneBrick.setHarvestLevel("shovel", 1, 0);
            refused = HologramDemolition.removeBlock(
                player,
                world,
                0,
                64,
                0,
                () -> true,
                () -> true,
                (block, meta, tile) -> block == stoneBrick && meta == 0 && tile == null,
                true);
            SimpleAssert.that(
                !refused.removed && refused.drops.isEmpty() && world.block == stoneBrick,
                "a native harvest tool declared inside BreakEvent prevents fallback and keeps the source");
            stoneBrick.setHarvestLevel(null, originalLevel, 0);

            guard.toolCheck = checkExactScope;
            var removed = HologramDemolition.removeBlock(
                player,
                world,
                0,
                64,
                0,
                () -> true,
                () -> true,
                (block, meta, tile) -> block == stoneBrick && meta == 0 && tile == null,
                true);
            SimpleAssert.that(
                removed.removed && removed.failure == null
                    && world.block == Blocks.air
                    && removed.drops.size() == 1
                    && ItemStack.areItemStacksEqual(new ItemStack(stoneBrick), removed.drops.get(0)),
                "survival whole-machine removal collects the one real stone brick drop");
            SimpleAssert.that(!projector.canHarvestBlock(stoneBrick, held), "the Forge item fallback ends at removal");
        } finally {
            stoneBrick.setHarvestLevel(null, originalLevel, 0);
            guard.toolCheck = null;
            guard.refuseHarvest = false;
            player.inventory.mainInventory[0] = previousHeld;
            ProjectorRegistry.projector = registered;
        }
    }

    private static void declaredToolLifecycle(Scene world, Player player, Guard guard) throws Exception {
        List<String> lifecycle = new ArrayList<>();
        TrackingProjector projector = new TrackingProjector(lifecycle);
        ItemStack held = new ItemStack(projector);
        NBTTagCompound configuration = new NBTTagCompound();
        configuration.setBoolean("gtitHologramAreaSelecting", true);
        held.setTagCompound(configuration);
        player.inventory.mainInventory[0] = held;
        DeclaredToolBlock block = new DeclaredToolBlock(lifecycle);
        world.block = block;
        world.metadata = 7;
        world.tile = null;
        SimpleAssert
            .eq(-1, projector.getHarvestLevel(held, "cutter"), "ordinary held projector gains no harvest power");
        SimpleAssert
            .that(projector.onBlockStartBreak(held, 0, 64, 0, player), "ordinary selection still blocks mining");
        lifecycle.clear();
        guard.toolCheck = () -> {
            lifecycle.add("event");
            SimpleAssert.eq(held, player.getHeldItem(), "BreakEvent sees the original held projector identity");
            SimpleAssert.that(
                projector.getToolClasses(held)
                    .contains("cutter"),
                "actual metadata selects its tool class");
            SimpleAssert.eq(12, projector.getHarvestLevel(held, "cutter"), "declared high harvest level is adapted");
            SimpleAssert
                .eq(-1, projector.getHarvestLevel(held.copy(), "cutter"), "a copied stack gains no scoped ability");
            Throwable[] otherThread = { null };
            Thread reader = new Thread(() -> {
                try {
                    SimpleAssert
                        .eq(-1, projector.getHarvestLevel(held, "cutter"), "other threads gain no harvest power");
                } catch (Throwable failure) {
                    otherThread[0] = failure;
                }
            });
            reader.start();
            try {
                reader.join();
            } catch (InterruptedException failure) {
                throw new AssertionError(failure);
            }
            if (otherThread[0] != null) throw new AssertionError(otherThread[0]);
        };
        try {
            HologramDemolition.Removal result = HologramDemolition.removeBlock(player, world, 0, 64, 0);
            SimpleAssert.that(result.removed && result.failure == null, "declared tool follows native removal");
            List<String> expected = new ArrayList<>();
            Collections.addAll(
                expected,
                "event",
                "item-start",
                "can-harvest",
                "item-destroyed",
                "harvested",
                "removed",
                "destroyed",
                "harvest");
            SimpleAssert.eq(expected, lifecycle, "Forge block and item hooks run in native order");
            SimpleAssert
                .eq(-1, projector.getHarvestLevel(held, "cutter"), "normal mining remains unchanged after scope");
            SimpleAssert.eq(configuration, held.getTagCompound(), "tool scope does not write projector configuration");

            lifecycle.clear();
            block.refuse = true;
            world.block = block;
            world.metadata = 7;
            result = HologramDemolition.removeBlock(player, world, 0, 64, 0);
            SimpleAssert.that(!result.removed && world.block == block, "custom harvest rejection preserves the block");
            SimpleAssert.that(!lifecycle.contains("removed"), "a refused native harvest never removes without drops");

            player.capabilities.isCreativeMode = true;
            try {
                guard.cancel = true;
                result = HologramDemolition.removeBlock(
                    player,
                    world,
                    0,
                    64,
                    0,
                    () -> true,
                    () -> true,
                    (source, meta, tile) -> source == block && meta == 7 && tile == null,
                    true);
                SimpleAssert.that(
                    !result.removed && world.block == block,
                    "Forge can still cancel creative whole-machine demolition");

                guard.cancel = false;
                lifecycle.clear();
                result = HologramDemolition.removeBlock(
                    player,
                    world,
                    0,
                    64,
                    0,
                    () -> true,
                    () -> true,
                    (source, meta, tile) -> source == block && meta == 7 && tile == null,
                    true);
                SimpleAssert.that(
                    result.removed && result.failure == null && result.drops.isEmpty() && world.block == Blocks.air,
                    "creative whole-machine demolition removes the source without harvest eligibility or drops");
                SimpleAssert.eq(
                    Arrays.asList("event", "item-start", "harvested", "removed", "destroyed"),
                    lifecycle,
                    "creative demolition runs the native break callbacks without tool wear or the harvest callback");
            } finally {
                guard.cancel = false;
                player.capabilities.isCreativeMode = false;
            }
            block.refuse = false;
            projector.fail = true;
            world.block = block;
            world.metadata = 7;
            result = HologramDemolition.removeBlock(player, world, 0, 64, 0);
            SimpleAssert.that(
                !result.removed && result.failure != null && result.drops.size() == 1,
                "tool callback failure keeps real emitted drops and the actual unchanged source");
            SimpleAssert.eq(-1, projector.getHarvestLevel(held, "cutter"), "tool failure always closes harvest scope");
        } finally {
            guard.toolCheck = null;
            player.inventory.mainInventory[0] = new ItemStack(Items.diamond_pickaxe);
        }
    }

    /** Real GT block and tile callbacks; only registry setup, MTE allocation and world storage are fixtures. */
    @SuppressWarnings("unchecked")
    private static void nativeGtHatches(sun.misc.Unsafe unsafe, Scene world, Player player) throws Exception {
        String name = "gtmb:regression_native_demolition_machine";
        BlockMachines machines = Block.blockRegistry.containsKey(name)
            ? (BlockMachines) Block.blockRegistry.getObject(name)
            : null;
        if (machines == null) {
            machines = (BlockMachines) unsafe.allocateInstance(BlockMachines.class);
            Block vanillaDefaults = new VanillaBlockDefaults();
            // Copy every real vanilla callback ThreadLocal initializer skipped by Unsafe, including silk checks,
            // harvesters and Forge drop capture. The fixture does not replace any native GT/block callback.
            for (Field initialized : Block.class.getDeclaredFields())
                if (!java.lang.reflect.Modifier.isStatic(initialized.getModifiers())
                    && ThreadLocal.class.isAssignableFrom(initialized.getType())) {
                        initialized.setAccessible(true);
                        initialized.set(machines, initialized.get(vanillaDefaults));
                    }
            Field delegate = TestSupport.field(Block.class, "delegate");
            delegate.set(
                machines,
                ((cpw.mods.fml.common.registry.FMLControlledNamespacedRegistry) Block.blockRegistry)
                    .getDelegate(machines, Block.class));
            Field material = TestSupport.field(Block.class, "blockMaterial");
            material.set(machines, Material.iron);
            machines.setHardness(1);
            int blockId = 4094;
            while (Block.blockRegistry.containsId(blockId) || Item.itemRegistry.containsId(blockId)) blockId--;
            Block.blockRegistry.addObject(blockId, name, machines);
            Item.itemRegistry.addObject(blockId, name, new ItemMachines(machines));
        }
        Field temporaryField = TestSupport.field(BlockMachines.class, "mTemporaryTileEntity");
        ThreadLocal<Object> temporary = (ThreadLocal<Object>) temporaryField.get(null);
        Object previousTemporary = temporary.get();
        Block previousMachines = GregTechAPI.sBlockMachines;
        ItemStack previousHeld = player.getHeldItem();
        try (GtMachineUpdateTestSupport.Scope ignored = GtMachineUpdateTestSupport.open()) {
            boolean updates = HologramGtMachineUpdates.isCurrentThreadEnabled();
            GregTechAPI.sBlockMachines = machines;
            HologramGtMachineUpdates.setCurrentThreadEnabled(false);
            player.inventory.mainInventory[0] = new ItemStack(new ItemNekoHologramProjector());
            try {
                BaseMetaTileEntity first = nativeHatch(unsafe, world, 0, null);
                world.block = machines;
                world.metadata = 0;
                world.tile = first;
                HologramDemolition.Removal firstResult = HologramDemolition.removeBlock(player, world, 0, 64, 0);
                ItemStack empty = nativeMachineDrop(firstResult);
                BaseMetaTileEntity second = nativeHatch(unsafe, world, 193, null);
                world.block = machines;
                world.metadata = 0;
                world.tile = second;
                HologramDemolition.Removal secondResult = HologramDemolition.removeBlock(player, world, 193, 64, -21);
                ItemStack elsewhere = nativeMachineDrop(secondResult);
                SimpleAssert.that(
                    ItemStack.areItemStackTagsEqual(empty, elsewhere),
                    "two real empty GT input buses at different coordinates have equal native item NBT");
                ItemStack[] recovered = new ItemStack[3];
                recovered[1] = empty.copy();
                ItemStack additional = elsewhere.copy();
                HologramMaterials.insertRecovery(recovered, 0, 64, additional);
                SimpleAssert.eq(
                    2,
                    recovered[1].stackSize,
                    "real native GT input bus drops stack through ordinary inventory insertion");
                SimpleAssert.eq(0, additional.stackSize, "the second native bus needs no extra slot");

                ItemStack cargo = new ItemStack(Items.diamond, 57);
                NBTTagCompound cargoNbt = new NBTTagCompound();
                cargoNbt.setString("native-cargo", "原生 GT 仓室内容物完整 NBT");
                cargo.setTagCompound(cargoNbt);
                BaseMetaTileEntity loaded = nativeHatch(unsafe, world, -51, cargo);
                world.block = machines;
                world.metadata = 0;
                world.tile = loaded;
                HologramDemolition.Removal loadedResult = HologramDemolition.removeBlock(player, world, -51, 64, -21);
                ItemStack loadedShell = nativeMachineDrop(loadedResult);
                int diamonds = 0;
                for (ItemStack drop : loadedResult.drops) if (drop.getItem() == Items.diamond) {
                    diamonds += drop.stackSize;
                    SimpleAssert
                        .eq(cargoNbt, drop.getTagCompound(), "real GT native inventory drops preserve exact item NBT");
                }
                SimpleAssert.eq(57, diamonds, "real GT block break drops every cargo item exactly once");
                SimpleAssert
                    .eq(2, loadedResult.drops.size(), "real GT cargo is independent of its single machine shell");
                SimpleAssert.that(
                    loaded.getStackInSlot(0) == null && world.tile == null,
                    "real GT breakBlock clears the delivered inventory and removes its tile");
                SimpleAssert.that(
                    ItemStack.areItemStackTagsEqual(empty, loadedShell),
                    "ordinary GT bus contents are native independent drops rather than sealed full-TE payload");

                BaseMetaTileEntity configured = nativeHatch(unsafe, world, 71, null);
                Field color = TestSupport.field(CommonBaseMetaTileEntity.class, "mColor");
                color.setByte(configured, (byte) 5);
                world.block = machines;
                world.metadata = 0;
                world.tile = configured;
                ItemStack colored = nativeMachineDrop(HologramDemolition.removeBlock(player, world, 71, 64, -21));
                SimpleAssert.eq(
                    (byte) 5,
                    colored.getTagCompound()
                        .getByte("mColor"),
                    "GT native retained configuration survives");
                SimpleAssert.that(
                    !ItemStack.areItemStackTagsEqual(empty, colored),
                    "different legitimate native item NBT never force-merges");
                BaseMetaTileEntity creative = nativeHatch(unsafe, world, 92, new ItemStack(Items.diamond, 57));
                world.block = machines;
                world.metadata = 0;
                world.tile = creative;
                player.capabilities.isCreativeMode = true;
                try {
                    var result = HologramDemolition.removeBlock(player, world, 92, 64, -21);
                    SimpleAssert.that(
                        result.removed && result.failure == null && world.tile == null,
                        "creative preserves real GT delayed harvestBlock removal");
                    SimpleAssert.that(
                        result.drops.isEmpty() && world.liveItems == 0 && creative.getStackInSlot(0) == null,
                        "real GT creative shell and cargo are consumed without delivery or source entities");

                    BaseMetaTileEntity wholeHatch = nativeHatch(unsafe, world, 93, new ItemStack(Items.diamond, 57));
                    world.block = machines;
                    world.metadata = 0;
                    world.tile = wholeHatch;
                    result = HologramDemolition.removeBlock(
                        player,
                        world,
                        93,
                        64,
                        -21,
                        () -> true,
                        () -> true,
                        (source, meta, tile) -> source == GregTechAPI.sBlockMachines && meta == 0 && tile == wholeHatch,
                        true);
                    SimpleAssert.that(
                        result.removed && result.failure == null
                            && result.drops.isEmpty()
                            && world.liveItems == 0
                            && world.block == Blocks.air
                            && world.tile == null
                            && wholeHatch.getStackInSlot(0) == null,
                        "native creative removal clears the exact GT hatch and its contents without spawning drops");

                    BaseMetaTileEntity controller = new BaseMetaTileEntity();
                    // The native freezer builds its casing definition on demand.
                    new MTEVacuumFreezer("demolition_regression_freezer").setBaseMetaTileEntity(controller);
                    controller.setMetaTileID((short) 1000);
                    controller.setWorldObj(world);
                    controller.xCoord = 94;
                    controller.yCoord = 64;
                    controller.zCoord = -21;
                    world.block = machines;
                    world.metadata = 0;
                    world.tile = controller;
                    result = HologramDemolition.removeBlock(
                        player,
                        world,
                        94,
                        64,
                        -21,
                        () -> true,
                        () -> true,
                        (source, meta, tile) -> source == GregTechAPI.sBlockMachines && meta == 0 && tile == controller,
                        true);
                    SimpleAssert.that(
                        result.removed && result.failure == null
                            && result.drops.isEmpty()
                            && world.liveItems == 0
                            && world.block == Blocks.air
                            && world.tile == null,
                        "native creative removal fully clears the exact GT controller without spawning drops");
                } finally {
                    player.capabilities.isCreativeMode = false;
                }
            } finally {
                player.inventory.mainInventory[0] = previousHeld;
                GregTechAPI.sBlockMachines = previousMachines;
                HologramGtMachineUpdates.setCurrentThreadEnabled(updates);
                if (previousTemporary == null) temporary.remove();
                else temporary.set(previousTemporary);
            }
        }
    }

    private static BaseMetaTileEntity nativeHatch(sun.misc.Unsafe unsafe, Scene world, int x, ItemStack cargo)
        throws Exception {
        BaseMetaTileEntity tile = new BaseMetaTileEntity();
        MTEHatchInputBus hatch = (MTEHatchInputBus) unsafe.allocateInstance(MTEHatchInputBus.class);
        Field inventory = TestSupport.field(CommonMetaTileEntity.class, "mInventory");
        inventory.set(hatch, new ItemStack[] { cargo, null });
        hatch.setBaseMetaTileEntity(tile);
        tile.setMetaTileID((short) 28);
        tile.setWorldObj(world);
        tile.xCoord = x;
        tile.yCoord = 64;
        tile.zCoord = -21;
        return tile;
    }

    private static ItemStack nativeMachineDrop(HologramDemolition.Removal result) {
        if (result.failure != null) throw new AssertionError("real native GT removal failed", result.failure);
        SimpleAssert.that(result.removed, "real native GT harvest removes its source");
        ItemStack machine = null;
        for (ItemStack drop : result.drops) if (drop.getItem() instanceof ItemMachines) {
            SimpleAssert.that(machine == null && drop.stackSize == 1, "exactly one native GT machine item is emitted");
            machine = drop;
            SimpleAssert
                .that(!HologramRecovery.hasSeal(drop), "new demolition drops never receive GTMB sealed TE data");
            SimpleAssert.eq(28, drop.getItemDamage(), "native machine item keeps the actual hatch ID");
        }
        SimpleAssert.that(machine != null, "actual GT setItemNBT/getDrops path produces its native machine item");
        return machine;
    }

    /**
     * Raw JVM lacks FML's event transformer/default constructors. Only listener logic and the bus's boolean
     * cancellation contract are exercised here; a native Forge run must verify actual listener registration.
     */
    /** GTSR can revoke the cached formation synchronously while Forge still sees the original member. */
    private static void formationAdmissionEndsAtFirstBreakEvent(Scene world, Player player, Guard guard)
        throws IOException {
        ItemStack heldMaterial = player.inventory.getStackInSlot(6);
        ItemStack replacementMaterial = new ItemStack(Items.diamond, 5);
        player.inventory.setInventorySlotContents(6, replacementMaterial);
        try {
            for (String scenario : new String[] { "stale-before-event", "cancelled", "same-class-te", "owner-revoked",
                "event-revokes-formation-only" }) {
                boolean[] formed = { !scenario.equals("stale-before-event") };
                boolean[] owns = { true };
                int[] events = { 0 };
                var shell = new ScopedHarvestBlock("immediate", owns);
                var original = new TileEntityChest();
                var different = new TileEntityChest();
                world.block = shell;
                world.metadata = 3;
                world.tile = original;
                world.liveItems = 0;
                guard.cancel = scenario.equals("cancelled");
                guard.toolCheck = () -> {
                    events[0]++;
                    SimpleAssert.that(formed[0], "the exact formed source is checked before posting Forge BreakEvent");
                    formed[0] = false;
                    if (scenario.equals("same-class-te")) world.tile = different;
                    if (scenario.equals("owner-revoked")) owns[0] = false;
                };
                var result = HologramDemolition.removeBlock(
                    player,
                    world,
                    0,
                    64,
                    0,
                    () -> owns[0] && formed[0],
                    () -> owns[0],
                    (block, meta, tile) -> block == shell && meta == 3 && tile == original,
                    true);
                SimpleAssert.eq(
                    scenario.equals("stale-before-event") ? 0 : 1,
                    events[0],
                    "Forge runs once only after formed admission");
                SimpleAssert.that(
                    player.inventory.getStackInSlot(6) == replacementMaterial && replacementMaterial.stackSize == 5
                        && world.liveItems == 0,
                    "harvesting consumes no replacement prepayment and duplicates no ground drops");
                if (scenario.equals("event-revokes-formation-only")) {
                    SimpleAssert.that(
                        result.removed && result.failure == null
                            && world.block == Blocks.air
                            && world.tile == null
                            && shell.removals == 1
                            && shell.harvests == 1,
                        "BreakEvent invalidated only the formation proof; the original member must still be harvested");
                    SimpleAssert.that(
                        result.drops.size() == 1 && result.drops.get(0)
                            .getItem() == Items.apple && result.drops.get(0).stackSize == 3,
                        "only the three actually emitted old items are held once for terminal recovery");
                } else {
                    SimpleAssert.that(
                        !result.removed && result.drops.isEmpty()
                            && world.block == shell
                            && world.tile == (scenario.equals("same-class-te") ? different : original)
                            && shell.removals == 0
                            && shell.harvests == 0,
                        "formation invalidation cannot mask cancellation, expired admission, replacement or owner loss: "
                            + scenario);
                }
            }
        } finally {
            guard.cancel = false;
            guard.toolCheck = null;
            player.inventory.setInventorySlotContents(6, heldMaterial);
        }
    }

    private static final class Guard extends EventBus {

        boolean cancel, refuseHarvest;
        Runnable toolCheck;
        final EventBus original;

        Guard(EventBus original) {
            this.original = original;
        }

        @Override
        public boolean post(Event event) {
            if (event instanceof EntityJoinWorldEvent) {
                HologramDemolition.DROPS.spawned((EntityJoinWorldEvent) event);
                return event.isCanceled();
            }
            if (event instanceof PlayerEvent.HarvestCheck harvest && refuseHarvest) harvest.success = false;
            if (event instanceof BlockEvent.BreakEvent && toolCheck != null) toolCheck.run();
            return event instanceof BlockEvent.BreakEvent && cancel || original.post(event);
        }
    }

    private static final class TrackingProjector extends ItemNekoHologramProjector {

        final List<String> lifecycle;
        boolean fail;

        TrackingProjector(List<String> lifecycle) {
            this.lifecycle = lifecycle;
        }

        @Override
        public boolean onBlockStartBreak(ItemStack stack, int x, int y, int z, EntityPlayer player) {
            lifecycle.add("item-start");
            return super.onBlockStartBreak(stack, x, y, z, player);
        }

        @Override
        public boolean onBlockDestroyed(ItemStack stack, World world, Block block, int x, int y, int z,
            EntityLivingBase player) {
            lifecycle.add("item-destroyed");
            if (fail) {
                world.spawnEntityInWorld(new EntityItem(world, x, y, z, new ItemStack(Items.diamond)));
                throw new IllegalStateException("native tool callback failure after a real drop");
            }
            return false;
        }
    }

    private static final class VanillaBlockDefaults extends Block {

        VanillaBlockDefaults() {
            super(Material.iron);
        }
    }

    private static final class ScopedHarvestBlock extends Block {

        final String scenario;
        final boolean[] authority;
        int removals, destroyed, harvests;

        ScopedHarvestBlock(String scenario, boolean[] authority) {
            super(Material.wood);
            this.scenario = scenario;
            this.authority = authority;
        }

        @Override
        public boolean canHarvestBlock(EntityPlayer player, int metadata) {
            return true;
        }

        @Override
        public boolean removedByPlayer(World world, EntityPlayer player, int x, int y, int z, boolean harvest) {
            removals++;
            Scene scene = (Scene) world;
            if (!scenario.equals("deferred") && !scenario.equals("falseDrops")) world.setBlockToAir(x, y, z);
            if (scenario.equals("falseDrops"))
                world.spawnEntityInWorld(new EntityItem(world, x + .5, y + .5, z + .5, new ItemStack(Items.apple, 2)));
            if (scenario.equals("removedForeign") || scenario.equals("falseForeign")) scene.block = Blocks.gold_block;
            if (scenario.equals("removedForeignTile")) scene.tile = new TileEntityChest();
            if (scenario.equals("revoked")) authority[0] = false;
            return !scenario.startsWith("false");
        }

        @Override
        public void onBlockDestroyedByPlayer(World world, int x, int y, int z, int metadata) {
            destroyed++;
            if (scenario.equals("destroyedForeign")) {
                ((Scene) world).block = Blocks.gold_block;
                ((Scene) world).tile = new TileEntityChest();
            }
        }

        @Override
        public void harvestBlock(World world, EntityPlayer player, int x, int y, int z, int metadata) {
            harvests++;
            if (scenario.equals("deferred")) world.setBlockToAir(x, y, z);
            world.spawnEntityInWorld(new EntityItem(world, x + .5, y + .5, z + .5, new ItemStack(Items.apple, 3)));
            if (scenario.equals("nativeFailure"))
                throw new IllegalStateException("actual drops emitted before failure");
        }
    }

    private static final class DeclaredToolBlock extends Block {

        final List<String> lifecycle;
        boolean refuse;

        DeclaredToolBlock(List<String> lifecycle) {
            super(Material.iron);
            this.lifecycle = lifecycle;
        }

        @Override
        public String getHarvestTool(int metadata) {
            return metadata == 7 ? "cutter" : "wrench";
        }

        @Override
        public int getHarvestLevel(int metadata) {
            return 12;
        }

        @Override
        public boolean canHarvestBlock(EntityPlayer player, int metadata) {
            lifecycle.add("can-harvest");
            return !refuse && super.canHarvestBlock(player, metadata);
        }

        @Override
        public void onBlockHarvested(World world, int x, int y, int z, int metadata, EntityPlayer player) {
            lifecycle.add("harvested");
        }

        @Override
        public boolean removedByPlayer(World world, EntityPlayer player, int x, int y, int z, boolean harvest) {
            lifecycle.add("removed");
            SimpleAssert
                .that(harvest != player.capabilities.isCreativeMode, "native removal receives its harvest mode");
            return harvest || super.removedByPlayer(world, player, x, y, z, false);
        }

        @Override
        public void onBlockDestroyedByPlayer(World world, int x, int y, int z, int metadata) {
            lifecycle.add("destroyed");
        }

        @Override
        public void harvestBlock(World world, EntityPlayer player, int x, int y, int z, int metadata) {
            lifecycle.add("harvest");
            world.setBlockToAir(x, y, z);
        }
    }

    private static EntityJoinWorldEvent joinEvent(Entity entity, World world) {
        return new EntityJoinWorldEvent(entity, world) {

            @Override
            public boolean isCancelable() {
                return true;
            }
        };
    }

    private static final class FailingBlock extends Block {

        FailingBlock() {
            super(Material.wood);
        }

        @Override
        public void breakBlock(World world, int x, int y, int z, Block block, int metadata) {
            world.spawnEntityInWorld(new EntityItem(world, x, y, z, new ItemStack(Items.emerald, 11)));
            throw new IllegalStateException("native failure after real contents were emitted");
        }
    }

    private static final class Player extends EntityPlayerMP {

        boolean edit;

        private Player() {
            super(null, null, null, null);
        }

        @Override
        public boolean canPlayerEdit(int x, int y, int z, int side, ItemStack stack) {
            return edit;
        }

        @Override
        public void addStat(StatBase stat, int count) {}

        @Override
        public void addExhaustion(float amount) {}

        @Override
        public boolean isSneaking() {
            return false;
        }
    }

    private static final class ReceiptPlayer extends EntityPlayerMP {

        UUID actor;
        int receipts;
        net.minecraft.util.IChatComponent last;

        private ReceiptPlayer() {
            super(null, null, null, null);
        }

        @Override
        public UUID getUniqueID() {
            return actor;
        }

        @Override
        public void addChatMessage(net.minecraft.util.IChatComponent component) {
            SimpleAssert.that(
                component instanceof net.minecraft.util.ChatComponentTranslation,
                "terminal chat remains localized until it reaches the client");
            last = component;
            receipts++;
        }
    }

    private static final class Scene extends WorldServer {

        Block block;
        int metadata, liveItems;
        TileEntity tile;
        boolean mine;
        GameRules rules;

        private Scene() {
            super(null, null, "demolition fixture", 0, null, null);
        }

        @Override
        public boolean blockExists(int x, int y, int z) {
            return true;
        }

        @Override
        public Block getBlock(int x, int y, int z) {
            return block;
        }

        @Override
        public int getBlockMetadata(int x, int y, int z) {
            return metadata;
        }

        @Override
        public TileEntity getTileEntity(int x, int y, int z) {
            return tile;
        }

        @Override
        public Chunk getChunkFromBlockCoords(int x, int z) {
            return null;
        }

        @Override
        public void removeTileEntity(int x, int y, int z) {
            tile = null;
        }

        @Override
        public boolean canMineBlock(EntityPlayer player, int x, int y, int z) {
            return mine;
        }

        @Override
        public GameRules getGameRules() {
            return rules;
        }

        @Override
        public void func_147453_f(int x, int y, int z, Block block) {}

        @Override
        public boolean setBlock(int x, int y, int z, Block next, int meta, int flags) {
            Block old = block;
            int previous = metadata;
            block = next;
            metadata = meta;
            old.breakBlock(this, x, y, z, old, previous);
            tile = null;
            return true;
        }

        @Override
        public boolean spawnEntityInWorld(Entity entity) {
            if (MinecraftForge.EVENT_BUS.post(joinEvent(entity, this)) && !entity.forceSpawn) return false;
            if (entity instanceof EntityItem && !entity.isDead && ((EntityItem) entity).getEntityItem().stackSize > 0)
                liveItems++;
            return true;
        }
    }
}
