// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.INetHandler;
import net.minecraft.tileentity.TileEntityChest;

import com.gtnewhorizon.structurelib.StructureLib;
import com.gtnewhorizon.structurelib.alignment.constructable.IMultiblockInfoContainer;
import com.miaokatze.gtmb.client.hologram.HologramControllerPickerPublicationRegression;
import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;
import com.miaokatze.gtmb.testutil.SimpleAssert;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.networking.security.PlayerSource;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import cpw.mods.fml.common.gameevent.TickEvent;
import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import cpw.mods.fml.relauncher.Side;
import io.netty.buffer.Unpooled;

/** Exercises the carried selector's authenticated wire with detached native declarations and storage. */
public final class HologramControllerSelectionRegression {

    private static final int VARIANTS = 100;
    private static final long LARGE = (long) Integer.MAX_VALUE + 37;
    private static final String LATE_NAME = "Controller after 96";
    private static final String CARRIED_NAME = "The carried controller";

    private HologramControllerSelectionRegression() {}

    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(HologramControllerSelectionRegression.class, args)) return;
        HologramControllerPickerPublicationRegression.run();
        HologramNativeSavedWorldRegression.withConnectedWorld(
            5,
            world -> HologramNativeSavedWorldRegression.withConnectedWorld(0, other -> check(world, other)));
        System.out.println("PASS carried controller selection");
    }

    private static void check(HologramNativeSavedWorldRegression.ConnectedWorld world,
        HologramNativeSavedWorldRegression.ConnectedWorld other) throws Exception {
        var actor = world.nativeActor();
        var original = HologramWorkspace.create(actor, 0, 64, 0, false, 2);
        original.virtual = true;
        HologramWorkspace.activate(actor.getUniqueID(), original);
        var held = actor.getHeldItem();
        String tool = HologramSession.ensureToolId(actor, held);
        var sources = HologramMaterials.read(held);
        sources.me = true;
        HologramMaterials.write(held, sources);
        actor.inventory.mainInventory[4] = new ItemStack(Blocks.chest).setStackDisplayName(CARRIED_NAME);

        var declaration = TileEntityChest.class.getCanonicalName();
        var previous = IMultiblockInfoContainer.MULTIBLOCK_MAP.get(declaration);
        var trigger = field(StructureLib.class, "itemConstructableTrigger");
        Object previousTrigger = trigger.get(null);
        var channel = field(HologramNetwork.class, "channel");
        Object previousChannel = channel.get(null);
        var executor = field(HologramSnapshotEncoding.class, "executor");
        Object previousExecutor = executor.get(null);
        Queue<Runnable> encoding = new ArrayDeque<>();
        var wire = createWire(actor);
        var secondWire = createWire(other.nativeActor());
        wire.encoding = secondWire.encoding = encoding;
        wire.peer = secondWire;
        secondWire.peer = wire;
        var me = new Stock(actor);
        try (var terminal = new HologramProjectedMeFixture(actor, () -> me.allowed, me::monitor)) {
            channel.set(null, wire);
            executor.set(null, (Executor) encoding::add);
            trigger.set(null, Items.stick);
            IMultiblockInfoContainer
                .registerTileClass(TileEntityChest.class, new HologramLocalBlueprintStructureRegression.Source(false));
            actor.inventory.mainInventory[3] = actor.inventory.mainInventory[2].copy();
            checkCatalog(world, wire, tool, me, original);
            checkCancelledPublication(world, other, wire, tool, original, channel);
            checkPlacement(world, wire, tool, me, original);
            checkQuick(world, wire, me);
            System.out.println(
                "PASS carried quick construction: ordinary and voucher debits, stale intents, permission loss, stock races, and draft reuse");
        } finally {
            HologramNetwork.clearServerQueues();
            HologramControllerSelection.reset();
            HologramWorkspace.clear();
            executor.set(null, previousExecutor);
            channel.set(null, previousChannel);
            trigger.set(null, previousTrigger);
            if (previous == null) IMultiblockInfoContainer.MULTIBLOCK_MAP.remove(declaration);
            else IMultiblockInfoContainer.MULTIBLOCK_MAP.put(declaration, previous);
        }
    }

    private static void checkCancelledPublication(HologramNativeSavedWorldRegression.ConnectedWorld world,
        HologramNativeSavedWorldRegression.ConnectedWorld other, Wire wire, String tool, HologramSession original,
        Field channel) throws Exception {
        var second = other.nativeActor();
        second.inventory.mainInventory[4] = new ItemStack(Blocks.chest);
        var secondOriginal = HologramWorkspace.create(second, 0, 64, 0, false, 2);
        secondOriginal.virtual = true;
        HologramWorkspace.activate(second.getUniqueID(), secondOriginal);
        String secondTool = HologramSession.ensureToolId(second, second.getHeldItem());
        long firstEpoch = original.editorWorkspaceEpoch, secondEpoch = secondOriginal.editorWorkspaceEpoch;
        list(world, wire, 4, tool);
        String firstTarget = select(world, wire, tool, 4, 5);
        channel.set(null, wire.peer);
        list(other, wire.peer, 4, secondTool);
        String secondTarget = select(other, wire.peer, secondTool, 4, 5);
        cancel(other, secondTool, 4, 6);
        install(other, secondTool, 4, 5, 7, secondTarget);
        SimpleAssert.that(
            HologramWorkspace.find(second.getUniqueID()) == secondOriginal
                && secondOriginal.editorWorkspaceEpoch == secondEpoch
                && HologramWorkspace.find(
                    world.nativeActor()
                        .getUniqueID())
                    != original,
            "cancel and a late installation receipt restore only their own old projection");
        channel.set(null, wire);
        cancel(world, tool, 4, 6);
        install(world, tool, 4, 5, 7, firstTarget);
        SimpleAssert.that(
            HologramWorkspace.find(
                world.nativeActor()
                    .getUniqueID())
                == original && original.editorWorkspaceEpoch == firstEpoch
                && HologramWorkspace.find(second.getUniqueID()) == secondOriginal
                && world.writes() == 0
                && other.writes() == 0,
            "both canceled candidates retain their original projection and reject late installation");

        list(world, wire, 8, tool);
        firstTarget = select(world, wire, tool, 8, 9);
        channel.set(null, wire.peer);
        list(other, wire.peer, 8, secondTool);
        secondTarget = select(other, wire.peer, secondTool, 8, 9);
        var secondSettings = HologramMaterials.read(second.getHeldItem());
        secondSettings.main = false;
        HologramMaterials.write(second.getHeldItem(), secondSettings);
        install(other, secondTool, 8, 9, 10, secondTarget);
        SimpleAssert.that(
            !wire.peer.last()
                .getBoolean("installed") && wire.peer.last()
                    .hasKey("statusKey"),
            "installation is rejected when its source preferences have changed");

        channel.set(null, wire);
        var first = world.nativeActor();
        var controller = first.inventory.mainInventory[4];
        first.inventory.mainInventory[4] = null;
        install(world, tool, 8, 9, 10, firstTarget);
        SimpleAssert.that(
            !wire.last()
                .getBoolean("installed") && wire.last()
                    .hasKey("statusKey"),
            "installation is rejected when its controller stock has disappeared");
        first.inventory.mainInventory[4] = controller;
        openPrevious(world, original, firstEpoch, wire);
        channel.set(null, wire.peer);
        openPrevious(other, secondOriginal, secondEpoch, wire.peer);
        channel.set(null, wire);
    }

    private static void openPrevious(HologramNativeSavedWorldRegression.ConnectedWorld world, HologramSession previous,
        long epoch, Wire wire) {
        wire.openedSession = "";
        var use = new NBTTagCompound();
        use.setString("action", "useAir");
        action(world, use);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!previous.id.equals(wire.openedSession) && System.nanoTime() < deadline) advanceWire(wire);
        SimpleAssert.that(
            HologramWorkspace.find(
                world.nativeActor()
                    .getUniqueID())
                == previous && previous.id.equals(wire.openedSession)
                && previous.editorWorkspaceEpoch == epoch
                && world.writes() == 0
                && !world.pendingPayment(),
            "the restored projection still opens on the original epoch without world changes or payment");
    }

    private static void checkCatalog(HologramNativeSavedWorldRegression.ConnectedWorld world, Wire wire, String tool,
        Stock me, HologramSession original) {
        var actor = world.nativeActor();
        list(world, wire, 1, tool);
        int next = 0;
        int lateIndex = -1;
        for (var page : wire.replies) {
            var rows = page.getTagList("rows", 10);
            SimpleAssert.eq(next, page.getInteger("offset"), "page offset is continuous");
            SimpleAssert.that(rows.tagCount() <= 32, "each server page is bounded");
            for (int i = 0; i < rows.tagCount(); i++) {
                var row = rows.getCompoundTagAt(i);
                int index = next++;
                SimpleAssert.eq(index, row.getInteger("index"), "controller identity survives pagination");
                var icon = ItemStack.loadItemStackFromNBT(row.getCompoundTag("item"));
                if (index == 0) {
                    SimpleAssert.eq(3L, row.getLong("available"), "main stock and one physical AE network aggregate");
                }
                if (LATE_NAME.equals(icon.getDisplayName())) {
                    SimpleAssert.that(index >= 96, "named candidate is available after the old catalog cap");
                    SimpleAssert.eq(LARGE, row.getLong("available"), "wire preserves the exact long count");
                    SimpleAssert.that(
                        !icon.getTagCompound()
                            .getCompoundTag("display")
                            .hasKey("color"),
                        "catalog icon excludes private payment data");
                    lateIndex = index;
                }
            }
        }
        SimpleAssert.that(
            next == VARIANTS + 1 && lateIndex >= 96 && wire.replies.size() >= 4,
            "duplicate terminals do not multiply rows and later pages still carry searchable identity");
        me.allowed = false;
        SimpleAssert.that(
            HologramControllerSelection.select(2, tool, actor.inventory.currentItem, actor.dimension, 1, lateIndex),
            "late row selection uses registered action");
        world.serverQueue();
        SimpleAssert.eq(
            "controller_selection.missing",
            wire.last()
                .getString("statusKey"),
            "revoked extraction authority makes the previously listed controller unavailable");
        SimpleAssert.that(
            HologramControllerSelection.cancel(3, tool, actor.inventory.currentItem, actor.dimension, 1),
            "cancel uses registered action");
        world.serverQueue();
        SimpleAssert.that(
            HologramWorkspace.find(actor.getUniqueID()) == original && world.writes() == 0
                && !world.pendingPayment()
                && me.debits == 0
                && actor.inventory.mainInventory[4].stackSize == 1,
            "listing, declined selection and cancellation leave the old projection and stock intact");
    }

    private static void checkPlacement(HologramNativeSavedWorldRegression.ConnectedWorld world, Wire wire, String tool,
        Stock me, HologramSession original) {
        var actor = world.nativeActor();
        list(world, wire, 11, tool);
        SimpleAssert.that(
            wire.replies.size() == 1 && wire.last()
                .getTagList("rows", 10)
                .tagCount() == 1
                && wire.last()
                    .getTagList("rows", 10)
                    .getCompoundTagAt(0)
                    .getLong("available") == 1,
            "revoked AE authority leaves only the same candidate held in the inventory");
        String selectedSession = select(world, wire, tool, 11, 12);
        var session = HologramWorkspace.find(actor.getUniqueID());
        SimpleAssert.that(
            session.id.equals(selectedSession) && session != original
                && session.selectionController != null
                && !session.virtualPlacement
                && session.capture == null
                && wire.projection.getBoolean("controllerSelectionEditing")
                && HologramSnapshotPalette.isCompact(wire.projection),
            "the selected native model opens in the editor without probing a placement site");
        action(world, request(session, "prepareControllerPlacement"));
        SimpleAssert
            .that(!session.virtualPlacement && world.writes() == 0, "a provisional draft cannot start placement");
        install(world, tool, 11, 12, 13, selectedSession);
        SimpleAssert.that(
            wire.last()
                .getBoolean("installed"),
            "the matching complete snapshot acknowledges installation");
        int replies = wire.replies.size();
        install(world, tool, 11, 12, 13, selectedSession);
        SimpleAssert.that(
            wire.replies.size() == replies + 1 && wire.last()
                .getBoolean("installed"),
            "an identical installation retry returns the same acceptance without republishing");
        var model = HologramSnapshotPalette.compactSource(wire.projection);
        int anchors = 0;
        for (int i = 0; i < model.size(); i++) if (model.descriptor(i)
            .getBoolean("anchor")) anchors++;
        SimpleAssert.eq(1, anchors, "one native controller anchors the shared model");
        var controller = actor.inventory.mainInventory[4];
        var prepare = request(session, "prepareControllerPlacement");
        actor.inventory.mainInventory[4] = null;
        action(world, prepare);
        SimpleAssert.that(!session.virtualPlacement && world.writes() == 0, "prepare checks the selected exact item");
        actor.inventory.mainInventory[4] = controller;
        action(world, prepare);
        SimpleAssert.that(
            session.virtualPlacement && !session.virtualLocked && session.capture == null,
            "preparing the world preview does not inspect the world or rebuild the target");
        action(world, request(session, "confirmBlueprintPlacement"));
        SimpleAssert.that(
            session.job == 0 && world.writes() == 0 && !world.pendingPayment(),
            "unreviewed placement cannot spend materials");
        var old = review(world, session, wire, 1, 0, new int[0]);
        action(world, request(session, "cancelBlueprintPlacement"));
        action(world, old);
        SimpleAssert.that(
            !session.virtualPlacement && session.capture == null
                && !session.placementReviewIssued
                && session.job == 0
                && world.writes() == 0
                && controllerCount(actor) == 1,
            "cancel returns to the same draft and revokes its review");
        controller.stackSize = 3;
        action(world, request(session, "prepareControllerPlacement"));
        var confirm = review(world, session, wire, 2, 0, new int[] { 0 });
        int facing = com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing.values()[session.facing]
            .getDirection()
            .ordinal();
        int controllerRows = 0;
        var materialRows = wire.materialReview.getTagList("rows", 10);
        for (int i = 0; i < materialRows.tagCount(); i++) {
            var row = materialRows.getCompoundTagAt(i);
            var quoted = ItemStack.loadItemStackFromNBT(row.getCompoundTag("item"));
            if (!HologramValues.same(quoted, controller)) continue;
            controllerRows++;
            SimpleAssert.eq(1L, row.getLong("required"), "the reviewed structure requires one exact controller");
        }
        SimpleAssert.that(
            controllerRows == 1 && session.planMissing == 0 && controllerCount(actor) == 3,
            "the full material review for one structure accepts three held controllers and one set of blocks");
        actor.inventory.mainInventory[4] = null;
        confirm.setBoolean("forceExplicit", true);
        action(world, confirm);
        SimpleAssert.that(
            session.job == 0 && world.writes() == 0 && !world.pendingPayment() && world.stock() == 5,
            "force placement cannot proceed if the selected controller is gone");

        actor.inventory.mainInventory[4] = controller;
        action(world, request(session, "cancelBlueprintPlacement"));
        action(world, request(session, "prepareControllerPlacement"));
        var approved = review(world, session, wire, 3, 0, new int[] { 0 });
        ((HologramPlacementFixtureWorld) actor.worldObj).armWithTiles();
        action(world, approved);
        action(world, approved);
        SimpleAssert.that(
            session.job == 1,
            "the locked and reviewed request starts actual paid construction: " + session.status);
        for (int frame = 0; frame < 200 && session.job == 1; frame++) HologramConstructionJobs.tick(Long.MAX_VALUE);
        var placed = actor.worldObj.getTileEntity(0, 64, 0);
        SimpleAssert.that(
            session.job == 0 && !session.virtualPlacement
                && session.capture == null
                && world.at(0, 64, 0, Blocks.chest)
                && placed instanceof TileEntityChest chest
                && CARRIED_NAME.equals(chest.getInventoryName())
                && actor.worldObj.getBlockMetadata(0, 64, 0) == facing
                && world.writes() == 6
                && world.stock() == 0
                && controllerCount(actor) == 2
                && !world.pendingPayment(),
            "one structure uses exactly one of three controllers and five construction blocks: " + session.status
                + "; writes="
                + world.writes()
                + ", stones="
                + world.stock()
                + ", controllers="
                + controllerCount(actor)
                + ", journal="
                + world.pendingPayment()
                + HologramConstructionJournal.scopedStatus(
                    actor,
                    HologramConstructionJournal.owner(actor)
                        .getCompoundTag(HologramConstructionJournal.KEY)));
        action(world, approved);
        SimpleAssert.that(
            world.writes() == 6 && controllerCount(actor) == 2 && !world.pendingPayment(),
            "a repeated request cannot debit or write again");

        actor.inventory.mainInventory[1] = new ItemStack(Blocks.stone, 5);
        action(world, request(session, "prepareControllerPlacement"));
        var second = review(world, session, wire, 4, 8, new int[0]);
        action(world, approved);
        SimpleAssert.that(session.job == 0 && world.writes() == 6, "the previous site's approval cannot pay again");
        action(world, second);
        for (int frame = 0; frame < 200 && session.job == 1; frame++) HologramConstructionJobs.tick(Long.MAX_VALUE);
        SimpleAssert.that(
            session.job == 0 && !session.virtualPlacement
                && world.at(8, 64, 0, Blocks.chest)
                && world.writes() == 12
                && world.stock() == 0
                && controllerCount(actor) == 1
                && !world.pendingPayment(),
            "the same draft builds at another anchor and charges a second complete set: " + session.status);
    }

    private static void checkQuick(HologramNativeSavedWorldRegression.ConnectedWorld world, Wire wire, Stock me)
        throws Exception {
        var actor = world.nativeActor();
        var session = HologramWorkspace.find(actor.getUniqueID());
        var oldVoucher = com.miaokatze.gtmb.register.DecorationVoucherRegistry.voucher;
        var voucher = new com.miaokatze.gtmb.common.items.hologram.ItemDecorationVoucher();
        var view = field(DecorationVoucherConfig.class, "current");
        var oldRules = view.get(null);
        var empty = java.util.Collections.<String>emptyList();
        // This declaration has five identical shells; a server can explicitly allow this block.
        var allowed = new DecorationVoucherConfig.View(
            true,
            empty,
            java.util.Collections.singleton("minecraft:stone"),
            empty,
            empty,
            empty,
            empty);
        try {
            view.set(null, allowed);
            com.miaokatze.gtmb.register.DecorationVoucherRegistry.voucher = voucher;
            var controller = actor.inventory.mainInventory[4];
            controller.stackSize = 6;
            actor.inventory.mainInventory[5] = new ItemStack(voucher, 2);
            var first = quick(world, session, wire, 5, 16);
            action(world, first);
            awaitQuick(session, wire);
            SimpleAssert.that(
                session.job == 1 && session.jobVoucherRequested,
                "quick admits the eligible voucher: " + session.status);
            finishJob(session);
            SimpleAssert.that(
                world.writes() == 18 && world.at(16, 64, 0, Blocks.chest)
                    && controllerCount(actor) == 5
                    && HologramDecorationVoucher.available(actor) == 1
                    && world.stock() == 0
                    && !world.pendingPayment(),
                "five covered changes consume one voucher and one exact named controller: " + session.status);
            action(world, first);
            SimpleAssert.that(
                !session.virtualPlacement && world.writes() == 18 && HologramDecorationVoucher.available(actor) == 1,
                "completed intent replay cannot consume a second voucher");

            actor.inventory.mainInventory[5] = null;
            actor.inventory.mainInventory[1] = new ItemStack(Blocks.stone, 5);
            var second = quick(world, session, wire, 6, 24);
            awaitQuick(session, wire);
            SimpleAssert.that(
                session.job == 1 && !session.jobVoucherRequested,
                "without a voucher the ordinary ledger is used");
            finishJob(session);
            SimpleAssert.that(
                world.at(24, 64, 0, Blocks.chest) && world.writes() == 24
                    && world.stock() == 0
                    && controllerCount(actor) == 4
                    && !world.pendingPayment(),
                "a second quick placement pays the full price");

            actor.inventory.mainInventory[1] = new ItemStack(Blocks.stone, 4);
            quick(world, session, wire, 7, 32);
            awaitQuick(session, wire);
            SimpleAssert.that(
                session.job == 0 && !session.virtualPlacement
                    && world.writes() == 24
                    && world.stock() == 4
                    && controllerCount(actor) == 4
                    && !world.pendingPayment()
                    && session.status.contains("补齐"),
                "quick ignores the forged force flag and rejects insufficient stock");

            actor.inventory.mainInventory[5] = new ItemStack(voucher, 2);
            quick(world, session, wire, 8, 32);
            awaitQuick(session, wire);
            SimpleAssert.that(session.job == 1, "voucher initially covers the shortfall");
            actor.inventory.mainInventory[5] = null;
            finishJob(session);
            SimpleAssert.that(
                world.writes() == 24 && world.stock() == 4 && controllerCount(actor) == 4 && !world.pendingPayment(),
                "a removed voucher with insufficient substitutes stops before the controller is placed");

            actor.inventory.mainInventory[5] = new ItemStack(voucher, 1);
            actor.inventory.mainInventory[1] = new ItemStack(Blocks.stone, 5);
            quick(world, session, wire, 9, 32);
            awaitQuick(session, wire);
            actor.inventory.mainInventory[5] = null;
            finishJob(session);
            SimpleAssert.that(
                world.writes() == 30 && world.stock() == 0 && controllerCount(actor) == 3 && !world.pendingPayment(),
                "a removed voucher falls back to all five ordinary shells: " + session.status);

            checkQuickDenials(world, wire, session, me, second);

            actor.worldObj.setBlock(-24, 64, 0, Blocks.furnace, 0, 3);
            int occupied = world.writes();
            quick(world, session, wire, 14, -24);
            awaitQuick(session, wire);
            SimpleAssert.that(
                world.writes() == occupied && world.at(-24, 64, 0, Blocks.furnace)
                    && controllerCount(actor) == 3
                    && world.stock() == 4
                    && !session.status.isEmpty()
                    && !world.pendingPayment(),
                "an unrelated machine at the anchor neither pays for nor becomes the requested controller");

            // Existing matching shells need neither a voucher nor materials. Only the controller is missing.
            var model = HologramSnapshotPalette.compactSource(wire.projection);
            for (int i = 0; i < model.size(); i++) if (!model.descriptor(i)
                .getBoolean("anchor"))
                actor.worldObj.setBlock(48 + model.dx(i), 64 + model.dy(i), model.dz(i), Blocks.stone, 0, 3);
            int before = world.writes();
            actor.inventory.mainInventory[5] = new ItemStack(voucher, 2);
            quick(world, session, wire, 15, 48);
            awaitQuick(session, wire);
            SimpleAssert
                .that(session.job == 1 && !session.jobVoucherRequested, "matched shells have no eligible demand");
            finishJob(session);
            SimpleAssert.that(
                world.writes() == before + 1 && world.at(48, 64, 0, Blocks.chest)
                    && HologramDecorationVoucher.available(actor) == 2
                    && world.stock() == 4
                    && controllerCount(actor) == 2
                    && !world.pendingPayment(),
                "a carried controller remains payable while matched decorative blocks leave both held vouchers intact");

            var fixture = (HologramPlacementFixtureWorld) actor.worldObj;
            before = world.writes();
            actor.inventory.mainInventory[1] = new ItemStack(Blocks.stone, 5);
            quick(world, session, wire, 16, 56);
            awaitQuick(session, wire);
            fixture.afterNextBlockWrite = () -> actor.inventory.mainInventory[5] = null;
            finishJob(session);
            SimpleAssert.that(
                world.writes() == before + 6 && world.stock() == 0
                    && controllerCount(actor) == 1
                    && !world.pendingPayment(),
                "losing the voucher after the controller write reprices all outstanding decorated shells");

            before = world.writes();
            actor.inventory.mainInventory[1] = new ItemStack(Blocks.stone, 4);
            actor.inventory.mainInventory[5] = new ItemStack(voucher, 1);
            quick(world, session, wire, 17, -16);
            awaitQuick(session, wire);
            fixture.afterNextBlockWrite = () -> actor.inventory.mainInventory[5] = null;
            finishJob(session);
            SimpleAssert.that(
                world.writes() == before + 1 && world.at(-16, 64, 0, Blocks.chest)
                    && world.stock() == 4
                    && controllerCount(actor) == 0
                    && !world.pendingPayment()
                    && session.status.contains("已放置 1 格")
                    && session.status.contains("普通材料不足"),
                "insufficient replacement shells stop at the already paid controller without spending the remaining stock");
            actor.inventory.mainInventory[4] = new ItemStack(Blocks.chest).setStackDisplayName(CARRIED_NAME);
            action(world, request(session, "prepareControllerPlacement"));
            SimpleAssert.that(
                session.virtualPlacement && !session.virtualLocked
                    && session.capture == null
                    && world.writes() == before + 1,
                "the paid partial job returns its reusable edit draft");
            action(world, request(session, "cancelBlueprintPlacement"));
        } finally {
            com.miaokatze.gtmb.register.DecorationVoucherRegistry.voucher = oldVoucher;
            view.set(null, oldRules);
        }
    }

    private static void checkQuickDenials(HologramNativeSavedWorldRegression.ConnectedWorld world, Wire wire,
        HologramSession s, Stock me, NBTTagCompound previous) {
        var actor = world.nativeActor();
        var fixture = (HologramPlacementFixtureWorld) actor.worldObj;
        actor.inventory.mainInventory[1] = new ItemStack(Blocks.stone, 5);
        action(world, request(s, "prepareControllerPlacement"));
        action(world, previous);
        SimpleAssert
            .that(s.virtualPlacement && !s.virtualLocked && s.job == 0, "old intent cannot lock a fresh preview");
        action(world, request(s, "cancelBlueprintPlacement"));
        quick(world, s, wire, 10, 40);
        fixture.denyMine = true;
        awaitQuick(s, wire);
        fixture.denyMine = false;
        SimpleAssert.that(
            world.writes() == 30 && world.stock() == 5
                && controllerCount(actor) == 3
                && !world.pendingPayment()
                && !s.virtualPlacement,
            "lost world permission is checked by the native plan");

        quick(world, s, wire, 11, 24);
        awaitQuick(s, wire);
        SimpleAssert.that(
            world.writes() == 30 && world.stock() == 5
                && controllerCount(actor) == 3
                && !world.pendingPayment()
                && !s.virtualPlacement,
            "an existing controller cannot be overwritten");

        var saved = actor.inventory.mainInventory[4];
        me.allowed = true;
        actor.inventory.mainInventory[4] = null;
        int debits = me.debits;
        quick(world, s, wire, 12, 40);
        me.allowed = false;
        awaitQuick(s, wire);
        SimpleAssert.that(
            world.writes() == 30 && world.stock() == 5
                && me.debits == debits
                && !s.virtualPlacement
                && !world.pendingPayment(),
            "revoking access to the selected ME controller prevents the job");
        actor.inventory.mainInventory[4] = saved;

        quick(world, s, wire, 13, 40);
        awaitQuick(s, wire);
        SimpleAssert.that(s.job == 1, "new estimate was admitted before subsequent inventory contention");
        actor.inventory.mainInventory[1].stackSize = 4;
        finishJob(s);
        SimpleAssert.that(
            world.writes() == 30 && world.stock() == 4
                && controllerCount(actor) == 3
                && !world.pendingPayment()
                && !s.virtualPlacement,
            "stock lost during native preparation cannot leave a partial structure");
    }

    private static NBTTagCompound quick(HologramNativeSavedWorldRegression.ConnectedWorld world,
        HologramSession session, Wire wire, long intent, int x) {
        ((HologramPlacementFixtureWorld) world.nativeActor().worldObj).advanceClock();
        action(world, request(session, "prepareControllerPlacement"));
        var submit = request(session, "quickControllerPlacement");
        submit.setLong("controllerEditRevision", wire.projection.getLong("controllerEditRevision"));
        submit.setLong("intentId", intent);
        submit.setInteger("x", x);
        submit.setInteger("y", 64);
        submit.setInteger("z", 0);
        submit.setIntArray("previewPose", new int[0]);
        submit.setBoolean("forceExplicit", true);
        submit.setBoolean("allowEmptyCache", true);
        submit.setBoolean("useDecorationVoucher", false);
        wire.materialReview = null;
        action(world, submit);
        SimpleAssert.that(
            session.virtualLocked && session.carriedDraft.quickPending(),
            "the wire accepted quick intent " + intent + ": " + session.status);
        return submit;
    }

    private static void awaitQuick(HologramSession s, Wire wire) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (s.virtualPlacement && s.job == 0 && System.nanoTime() < deadline) advanceWire(wire);
        SimpleAssert.that(
            (s.job == 1 || !s.virtualPlacement) && wire.materialReview == null,
            "quick completes its own quote without opening material review: " + s.status + ", " + s.localPlanError);
    }

    private static void finishJob(HologramSession s) {
        for (int frame = 0; frame < 200 && s.job == 1; frame++) HologramConstructionJobs.tick(Long.MAX_VALUE);
        SimpleAssert
            .that(s.job == 0 && !s.virtualPlacement, "finished job returns the editable selection: " + s.status);
    }

    private static NBTTagCompound review(HologramNativeSavedWorldRegression.ConnectedWorld world,
        HologramSession session, Wire wire, long intent, int x, int[] pose) {
        var use = request(session, "reviewControllerPlacement");
        use.setInteger("x", x);
        use.setInteger("y", 64);
        use.setInteger("z", 0);
        use.setLong("controllerEditRevision", wire.projection.getLong("controllerEditRevision"));
        use.setLong("intentId", intent);
        use.setIntArray("previewPose", pose);
        wire.materialReview = null;
        action(world, use);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while ((wire.materialReview == null
            || wire.materialReview.getLong("placementReviewNonce") != session.placementReviewNonce)
            && session.localPlanError.isEmpty()
            && System.nanoTime() < deadline) advanceWire(wire);
        var quote = wire.materialReview;
        SimpleAssert.that(
            session.placementReviewIssued && session.localPlanError.isEmpty()
                && quote != null
                && session.id.equals(quote.getString("session"))
                && quote.getLong("placementReviewNonce") == session.placementReviewNonce,
            "the actual plan provided a material review: " + session.status);
        var result = request(session, "confirmBlueprintPlacement");
        result.setLong("planRevision", quote.getLong("planRevision"));
        result.setLong("placementReviewNonce", quote.getLong("placementReviewNonce"));
        return result;
    }

    private static void action(HologramNativeSavedWorldRegression.ConnectedWorld world, NBTTagCompound tag) {
        HologramNetwork.sendAction(tag);
        world.serverQueue();
    }

    private static int controllerCount(EntityPlayerMP actor) {
        var stack = actor.inventory.mainInventory[4];
        return stack == null ? 0 : stack.stackSize;
    }

    private static NBTTagCompound request(HologramSession session, String op) {
        var tag = new NBTTagCompound();
        tag.setString("session", session.id);
        tag.setString("op", op);
        tag.setLong("planRevision", session.planRevision);
        tag.setLong("placementReviewNonce", session.placementReviewNonce);
        return tag;
    }

    private static String select(HologramNativeSavedWorldRegression.ConnectedWorld world, Wire wire, String tool,
        long catalog, long request) {
        var actor = world.nativeActor();
        wire.projection = null;
        SimpleAssert.that(
            HologramControllerSelection.select(request, tool, actor.inventory.currentItem, actor.dimension, catalog, 0),
            "select routes through the authenticated selector");
        world.serverQueue();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while ((!wire.last()
            .getBoolean("selected") || wire.projection == null) && !wire.last()
                .hasKey("statusKey")
            && System.nanoTime() < deadline) advanceWire(wire);
        String session = wire.last()
            .getString("session");
        SimpleAssert.that(
            wire.last()
                .getBoolean("selected") && wire.projection != null
                && !session.isEmpty()
                && session.equals(wire.projection.getString("session"))
                && wire.projection.getLong("selectionRequestId") == request
                && wire.last()
                    .getLong("snapshotSequence") == wire.projectionSequence,
            "the selected response and decoded full model carry the same session and request: " + wire.last());
        return session;
    }

    private static void advanceWire(Wire wire) {
        ((HologramPlacementFixtureWorld) wire.actor.worldObj).advanceClock();
        HologramControllerSelection.tick(Long.MAX_VALUE);
        HologramWorkspaceScheduler.tick();
        while (!wire.encoding.isEmpty()) wire.encoding.remove()
            .run();
        var tick = new TickEvent.ServerTickEvent(TickEvent.Phase.END);
        wire.transport.tick(tick);
        wire.sendFlowControls();
        wire.peer.sendFlowControls();
        com.miaokatze.gtmb.util.ServerTaskScheduler.INSTANCE.onServerTick(tick);
        LockSupport.parkNanos(100_000L);
    }

    private static void cancel(HologramNativeSavedWorldRegression.ConnectedWorld world, String tool, long catalog,
        long request) {
        var actor = world.nativeActor();
        SimpleAssert.that(
            HologramControllerSelection.cancel(request, tool, actor.inventory.currentItem, actor.dimension, catalog),
            "cancel uses the chooser wire");
        world.serverQueue();
    }

    private static void install(HologramNativeSavedWorldRegression.ConnectedWorld world, String tool, long catalog,
        long selection, long request, String session) {
        var actor = world.nativeActor();
        SimpleAssert.that(
            HologramControllerSelection
                .installed(request, tool, actor.inventory.currentItem, actor.dimension, catalog, selection, session),
            "the rendered model sends the matching installation receipt");
        world.serverQueue();
    }

    private static void list(HologramNativeSavedWorldRegression.ConnectedWorld world, Wire wire, long id, String tool) {
        var actor = world.nativeActor();
        wire.replies.clear();
        SimpleAssert.that(
            HologramControllerSelection.list(id, tool, actor.inventory.currentItem, actor.dimension),
            "directory starts through the authenticated selector");
        world.serverQueue();
        for (int frame = 0; frame < 200 && (wire.replies.isEmpty() || !wire.last()
            .getBoolean("complete")); frame++) HologramControllerSelection.tick(Long.MAX_VALUE);
        SimpleAssert.that(
            !wire.replies.isEmpty() && wire.last()
                .getBoolean("complete"),
            "server finishes the directory");
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        var field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Wire createWire(EntityPlayerMP actor) throws ReflectiveOperationException {
        var unsafe = (sun.misc.Unsafe) field(sun.misc.Unsafe.class, "theUnsafe").get(null);
        var wire = (Wire) unsafe.allocateInstance(Wire.class);
        var ctor = MessageContext.class.getDeclaredConstructor(INetHandler.class, Side.class);
        ctor.setAccessible(true);
        wire.context = ctor.newInstance(actor.playerNetServerHandler, Side.SERVER);
        wire.actor = actor;
        wire.replies = new ArrayList<>();
        wire.assembly = new HologramSnapshotAssembly();
        wire.transport = new HologramNetwork.TransportTicks();
        wire.flowControls = new ArrayDeque<>();
        wire.openedSession = "";
        return wire;
    }

    private static final class Wire extends SimpleNetworkWrapper {

        MessageContext context;
        EntityPlayerMP actor;
        Wire peer;
        List<NBTTagCompound> replies;
        HologramSnapshotAssembly assembly;
        HologramNetwork.TransportTicks transport;
        Queue<Runnable> encoding;
        Queue<NBTTagCompound> flowControls;
        long flowGeneration;
        String openedSession;
        NBTTagCompound projection;
        long projectionSequence;
        NBTTagCompound materialReview;

        Wire() {
            super("gtmb_controller_selection_fixture");
        }

        @Override
        public void sendToServer(IMessage message) {
            var request = new HologramNetwork.Action();
            copy(message, request);
            new HologramNetwork.ServerHandler().onMessage(request, context);
        }

        @Override
        public void sendTo(IMessage message, EntityPlayerMP owner) {
            if (owner != actor) {
                SimpleAssert
                    .that(peer != null && peer.actor == owner, "selector response needs an authenticated owner");
                peer.sendTo(message, owner);
                return;
            }
            if (message instanceof HologramNetwork.State) {
                var state = new HologramNetwork.State();
                copy(message, state);
                if (state.tag.hasKey(HologramControllerSelection.MARKER)) replies.add(state.tag);
                else observeState(state.tag, 0);
            } else if (message instanceof HologramNetwork.Fragment) {
                acceptFragment(message);
            }
        }

        private void acceptFragment(IMessage message) {
            var buffer = Unpooled.buffer();
            try {
                message.toBytes(buffer);
                long sequence = buffer.readLong();
                int total = buffer.readInt(), index = buffer.readInt(), length = buffer.readInt();
                byte[] piece = new byte[length];
                buffer.readBytes(piece);
                byte[] completed = assembly.accept(sequence, total, index, piece, System.nanoTime());
                if (completed == null) return;
                observeState(HologramSnapshotCodec.decode(completed), sequence);
                var consumed = new NBTTagCompound();
                consumed.setString("op", "snapshotConsumed");
                consumed.setLong("snapshotFlowGeneration", flowGeneration);
                consumed.setLong("transportSequence", sequence);
                consumed.setBoolean("success", true);
                flowControls.add(consumed);
            } catch (IOException invalid) {
                throw new AssertionError("controller selection snapshot", invalid);
            } finally {
                buffer.release();
            }
        }

        private void observeState(NBTTagCompound state, long sequence) {
            if (state.getBoolean("controllerSelectionPlacement") && HologramSnapshotPalette.isCompact(state)
                && state.hasKey("selectionRequestId", 4)) {
                projection = state;
                projectionSequence = sequence;
            }
            if (state.getBoolean("progressOnly")) state = state.getCompoundTag("progress");
            if (state.getBoolean("workspaceUiOnly") && state.getBoolean("open"))
                openedSession = state.getString("session");
            if ("offer".equals(state.getString("snapshotFlowStatus"))) {
                flowGeneration = state.getLong("snapshotFlowGeneration");
                var ready = new NBTTagCompound();
                ready.setString("op", "snapshotFlow");
                ready.setLong("snapshotFlowGeneration", flowGeneration);
                ready.setBoolean("ready", true);
                flowControls.add(ready);
            }
            var quote = state.getCompoundTag("materialQuote");
            if (quote.getBoolean("complete") && state.getBoolean("blueprintAwaitingConfirmation"))
                materialReview = quote;
        }

        void sendFlowControls() {
            while (!flowControls.isEmpty()) sendToServer(new HologramNetwork.Action(flowControls.remove()));
        }

        NBTTagCompound last() {
            return replies.get(replies.size() - 1);
        }

        private static void copy(IMessage sent, IMessage received) {
            var buffer = Unpooled.buffer();
            try {
                sent.toBytes(buffer);
                received.fromBytes(buffer);
            } finally {
                buffer.release();
            }
        }
    }

    private static final class Stock {

        final EntityPlayerMP player;
        final List<IAEItemStack> entries = new ArrayList<>();
        boolean allowed = true;
        int debits;

        Stock(EntityPlayerMP player) {
            this.player = player;
            var storage = AEApi.instance()
                .storage();
            entries.add(
                storage.createItemStack(player.inventory.mainInventory[4])
                    .setStackSize(2));
            for (int i = 1; i <= VARIANTS; i++) {
                var item = new ItemStack(Blocks.chest)
                    .setStackDisplayName(i == VARIANTS ? LATE_NAME : "Controller " + i);
                item.getTagCompound()
                    .getCompoundTag("display")
                    .setInteger("color", i);
                entries.add(
                    storage.createItemStack(item)
                        .setStackSize(i == VARIANTS ? LARGE : 1));
            }
        }

        Object monitor(Object proxy, Method method, Object[] args) {
            if (!allowed) throw new AssertionError("Denied network inventory access");
            if ("getStorageList".equals(method.getName())) {
                return Proxy.newProxyInstance(
                    getClass().getClassLoader(),
                    new Class<?>[] { IItemList.class },
                    (index, operation, arguments) -> {
                        if ("iterator".equals(operation.getName())) return entries.iterator();
                        if ("toArray".equals(operation.getName())) return entries.toArray(new IAEItemStack[0]);
                        throw new AssertionError(operation.getName());
                    });
            }
            if (!"extractItems".equals(method.getName())) throw new AssertionError(method.getName());
            SimpleAssert.that(
                args[2] instanceof PlayerSource source && source.player == player,
                "native inventory simulation retains authenticated player source");
            var wanted = (IAEItemStack) args[0];
            for (var entry : entries) if (entry.equals(wanted)) {
                long count = Math.min(entry.getStackSize(), wanted.getStackSize());
                if (count == 0) return null;
                if (args[1] == Actionable.MODULATE) {
                    debits++;
                    entry.setStackSize(entry.getStackSize() - count);
                }
                return entry.copy()
                    .setStackSize(count);
            }
            return null;
        }
    }
}
