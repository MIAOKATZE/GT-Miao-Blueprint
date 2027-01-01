// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.network.INetHandler;
import net.minecraft.tileentity.TileEntityChest;

import com.gtnewhorizon.structurelib.StructureLib;
import com.gtnewhorizon.structurelib.alignment.constructable.IMultiblockInfoContainer;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintPairStore;
import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;
import com.miaokatze.gtmb.testutil.SimpleAssert;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.networking.security.PlayerSource;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IItemList;
import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import cpw.mods.fml.relauncher.Side;
import io.netty.buffer.Unpooled;

/**
 * Exercises the converged carried-controller pipeline: read-only catalog, grounded native blueprint, and strict
 * construction.
 */
public final class HologramControllerSelectionRegression {

    private static final int VARIANTS = 100;
    private static final long LARGE = (long) Integer.MAX_VALUE + 37;
    private static final String LATE_NAME = "Controller after 96";
    private static final String CARRIED_NAME = "The carried controller";

    private HologramControllerSelectionRegression() {}

    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(HologramControllerSelectionRegression.class, args)) return;
        HologramNativeSavedWorldRegression.withConnectedWorld(0, HologramControllerSelectionRegression::check);
        System.out.println("PASS carried controller selection");
    }

    private static void check(HologramNativeSavedWorldRegression.ConnectedWorld world) throws Exception {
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
        var wire = createWire(actor);
        var me = new Stock(actor);
        Path tempDir = Files.createTempDirectory("gtmb-carried-regression");
        try {
            channel.set(null, wire);
            trigger.set(null, Items.stick);
            IMultiblockInfoContainer
                .registerTileClass(TileEntityChest.class, new HologramLocalBlueprintStructureRegression.Source(false));
            try (var terminal = new HologramProjectedMeFixture(actor, () -> me.allowed, me::monitor)) {
                actor.inventory.mainInventory[3] = actor.inventory.mainInventory[2].copy();
                checkCatalog(world, wire, tool, me, original);
            }
            actor.inventory.mainInventory[2] = null;
            actor.inventory.mainInventory[3] = null;
            checkTemplate(world, wire, tool);
            checkStrictWireCodec();
            checkGroundedCarriedConstruction(world, tool, tempDir);
        } finally {
            HologramNetwork.clearServerQueues();
            HologramControllerSelection.reset();
            HologramWorkspace.clear();
            channel.set(null, previousChannel);
            trigger.set(null, previousTrigger);
            if (previous == null) IMultiblockInfoContainer.MULTIBLOCK_MAP.remove(declaration);
            else IMultiblockInfoContainer.MULTIBLOCK_MAP.put(declaration, previous);
            try (var files = Files.list(tempDir)) {
                for (Path p : files.toArray(Path[]::new)) Files.deleteIfExists(p);
            }
            Files.deleteIfExists(tempDir);
        }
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
                        icon.hasTagCompound() && icon.getTagCompound()
                            .getCompoundTag("display")
                            .hasKey("color"),
                        "read-only catalog preserves exact controller NBT for client-local preview");
                    lateIndex = index;
                }
            }
        }
        SimpleAssert.that(
            next == VARIANTS + 1 && lateIndex >= 96 && wire.replies.size() >= 4,
            "duplicate terminals do not multiply rows and later pages still carry searchable identity");
        SimpleAssert.that(
            HologramControllerSelection.cancel(3, tool, actor.inventory.currentItem, actor.dimension, 1),
            "cancel uses registered action");
        world.serverQueue();
        SimpleAssert.that(
            HologramWorkspace.find(actor.getUniqueID()) == original && world.writes() == 0
                && !world.pendingPayment()
                && me.debits == 0
                && actor.inventory.mainInventory[4].stackSize == 1,
            "listing and cancellation leave the old projection and stock intact");
    }

    private static void checkTemplate(HologramNativeSavedWorldRegression.ConnectedWorld world, Wire wire, String tool)
        throws Exception {
        var actor = world.nativeActor();
        clearInventorySlots(actor);
        list(world, wire, 4, tool);
        SimpleAssert.eq(
            0,
            wire.last()
                .getTagList("rows", 10)
                .tagCount(),
            "empty stock stays empty");
        for (int amount : new int[] { 0, 1, 64, Integer.MAX_VALUE }) {
            ItemStack icon = new ItemStack(Blocks.chest, amount, 0).setStackDisplayName("NEI");
            icon.getTagCompound()
                .setTag(HologramRecovery.TAG, new NBTTagCompound());
            var template = HologramCarriedController.template(icon);
            SimpleAssert.that(
                template != null && template.isItemEqual(icon) && template.stackSize == 1 && !template.hasTagCompound(),
                "only the machine identity enters a projection");
            SimpleAssert.that(icon.stackSize == amount && icon.hasTagCompound(), "the viewer owns its icon");
            if (amount == 0) checkControllerOrder(actor, template);
        }
        checkControllerOrder(actor, new ItemStack(Blocks.chest, 4, 0).setStackDisplayName(CARRIED_NAME));
        for (ItemStack unsupported : new ItemStack[] { null, new ItemStack(Items.stick), new ItemStack(Blocks.stone),
            new ItemStack(Blocks.chest, 1, net.minecraftforge.oredict.OreDictionary.WILDCARD_VALUE) })
            SimpleAssert.that(HologramCarriedController.template(unsupported) == null, "reject non-controller icons");
        SimpleAssert.that(
            countBlock(actor, Blocks.chest) == 0 && !world.pendingPayment() && world.writes() == 0,
            "templates do not supply items, spend stock or place blocks");
    }

    private static void checkControllerOrder(EntityPlayerMP actor, ItemStack controller) throws Exception {
        var build = HologramStockNativeWire.Operation.BUILD;
        try (var preview = HologramCarriedController
            .openLocal(controller, actor.getHeldItem(), null, ExtendedFacing.NORTH_NORMAL_NONE)) {
            HologramControllerTarget.Projection target = null;
            for (int i = 0; i < 100 && target == null; i++) target = preview.stepTarget(1, 1_000_000_000L);
            SimpleAssert.that(target != null && target.materialDelta() != null, "empty stock permits material review");
            var order = target.materialDelta()
                .forOperation(build)
                .toTag()
                .getTagList("rows", 10);
            int controllers = 0;
            for (int i = 0; i < order.tagCount(); i++) {
                var row = order.getCompoundTagAt(i);
                var item = HologramMaterialQuote.readItem(row);
                if (item == null || !controller.isItemEqual(item)) continue;
                controllers++;
                SimpleAssert.that(ItemStack.areItemStackTagsEqual(controller, item), "use the selected controller NBT");
                SimpleAssert.eq(1L, row.getLong("required"), "one controller per build");
                SimpleAssert.eq(1L, row.getLong("missing"), "a missing controller is orderable");
                SimpleAssert.eq(0L, row.getLong("voucherWaivable"), "the controller cannot be waived");
            }
            SimpleAssert.eq(1, controllers, "controller appears exactly once across incremental capture");
            var installed = new HologramNativeMaterialDelta.Builder();
            installed.addTarget(preview.carriedAnchor(), 1);
            SimpleAssert.that(
                installed.seal()
                    .forOperation(build)
                    .rows()
                    .isEmpty(),
                "installed anchors stay excluded");
        }
    }

    private static void checkStrictWireCodec() {
        for (boolean voucher : new boolean[] { false, true }) {
            for (boolean strict : new boolean[] { false, true }) {
                var sent = new HologramPrivateNativeWire.Request();
                sent.op = HologramPrivateNativeWire.BEGIN;
                sent.id = UUID.randomUUID();
                sent.tool = UUID.randomUUID();
                sent.dimension = 0;
                sent.x = 12;
                sent.y = 65;
                sent.z = -8;
                sent.sources = 7;
                sent.voucher = voucher;
                sent.strictPayment = strict;
                sent.intent = 42L;
                var buf = Unpooled.buffer();
                try {
                    sent.toBytes(buf);
                    var received = new HologramPrivateNativeWire.Request();
                    received.fromBytes(buf);
                    SimpleAssert.eq(voucher, received.voucher, "voucher bit round-trips");
                    SimpleAssert.eq(strict, received.strictPayment, "strictPayment bit round-trips");
                } finally {
                    buf.release();
                }
            }
        }
    }

    private static void checkGroundedCarriedConstruction(HologramNativeSavedWorldRegression.ConnectedWorld world,
        String tool, Path tempDir) throws Exception {
        var actor = world.nativeActor();
        actor.capabilities.isCreativeMode = false;
        actor.capabilities.allowEdit = true;
        var sources = HologramMaterials.read(actor.getHeldItem());
        sources.main = true;
        sources.containers = false;
        sources.me = false;
        HologramMaterials.write(actor.getHeldItem(), sources);
        int reviewedSources = HologramProjectedMainPolicy.savedPlacementKey(sources, false);

        // Build a synthetic carried structure whose base sits at dy = -1 (like Reinforced Blast Furnace)
        // beneath a controller at dy = 0. Grounded encoding must set anchorY = -1 so nothing sinks into the floor.
        ItemStack controllerStack = new ItemStack(Blocks.iron_block);
        List<NBTTagCompound> rows = new ArrayList<>();
        NBTTagCompound ctrlRow = new NBTTagCompound();
        ctrlRow.setBoolean("anchor", true);
        ctrlRow.setInteger("dx", 0);
        ctrlRow.setInteger("dy", 0);
        ctrlRow.setInteger("dz", 0);
        ctrlRow.setString("wantId", "minecraft:iron_block");
        ctrlRow.setInteger("wantMeta", 0);
        ctrlRow.setInteger("targetFacing", 2);
        ctrlRow.setTag("targetStack", controllerStack.writeToNBT(new NBTTagCompound()));
        rows.add(ctrlRow);
        for (int dx = -1; dx <= 1; dx++) {
            NBTTagCompound baseRow = new NBTTagCompound();
            baseRow.setInteger("dx", dx);
            baseRow.setInteger("dy", -1);
            baseRow.setInteger("dz", 0);
            baseRow.setString("wantId", "minecraft:stone");
            baseRow.setInteger("wantMeta", 0);
            baseRow.setTag("targetStack", new ItemStack(Blocks.stone).writeToNBT(new NBTTagCompound()));
            rows.add(baseRow);
        }
        NBTTagCompound data = new NBTTagCompound();
        data.setString("title", "Carried Grounded Test");
        var encoded = HologramLocalBlueprintInputs
            .encodeCarriedController(data, rows.size(), rows::get, controllerStack, () -> true);
        var receipt = NativeBlueprintPairStore.writeTemporary(
            tempDir,
            "carried_grounded",
            encoded.bytes,
            com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintPng.blankPreview());

        try (var def = NativeBlueprintPairStore
            .openExact(receipt.source, receipt.png, receipt.physicalHash, receipt.pngHash, null, null)) {
            SimpleAssert.eq(
                -1,
                def.frame().anchorY,
                "grounded carried blueprint sets anchorY = minY (-1) to prevent floor occlusion");
            var draft = new HologramNativeBlueprintDraft(
                new com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintEdits(def));
            var prepared = HologramNativeLocalConstruction
                .preparePinned(draft, NativeBlueprintPairStore.watchTemporary(receipt), () -> true);

            // 1) Missing controller -> refused before writing any block or consuming any stone.
            clearInventorySlots(actor);
            actor.inventory.mainInventory[5] = new ItemStack(Blocks.stone, 3);
            int writesBefore = world.writes();
            var missingCtrl = runNative(world, prepared, tool, new int[] { 20, 64, 20 }, reviewedSources);
            SimpleAssert.eq(
                HologramNativeLocalConstruction.Phase.FAILED,
                missingCtrl.phase,
                "missing controller fails strict carried placement");
            SimpleAssert.eq(writesBefore, world.writes(), "missing controller writes zero blocks");
            SimpleAssert.eq(3, countBlock(actor, Blocks.stone), "missing controller debits zero body stock");

            // 2) Missing body material -> refused before writing controller or any block.
            clearInventorySlots(actor);
            actor.inventory.mainInventory[4] = controllerStack.copy();
            actor.inventory.mainInventory[5] = new ItemStack(Blocks.stone, 2);
            var missingBody = runNative(world, prepared, tool, new int[] { 20, 64, 20 }, reviewedSources);
            SimpleAssert.eq(
                HologramNativeLocalConstruction.Phase.FAILED,
                missingBody.phase,
                "missing body material fails strict carried placement");
            SimpleAssert.eq(writesBefore, world.writes(), "missing body material writes zero blocks");
            SimpleAssert.eq(1, countBlock(actor, Blocks.iron_block), "missing body material keeps controller intact");
            SimpleAssert.eq(2, countBlock(actor, Blocks.stone), "missing body material keeps stone intact");
            SimpleAssert.that(
                !world.pendingPayment() && !HologramPrepaidMaterials.pending(actor),
                "missingBody left pending payment: detail=" + missingBody.detail
                    + " status="
                    + HologramPrepaidMaterials.status(actor));

            // 3) Full stock with 2 controllers -> builds cleanly at y=64 (base) & y=65 (controller), reports
            // controllerRemaining=true.
            world.arm();
            clearInventorySlots(actor);
            actor.inventory.mainInventory[4] = controllerStack.copy();
            actor.inventory.mainInventory[4].stackSize = 2;
            actor.inventory.mainInventory[5] = new ItemStack(Blocks.stone, 6);
            var first = runNative(world, prepared, tool, new int[] { 20, 64, 20 }, reviewedSources);
            SimpleAssert.eq(
                HologramNativeLocalConstruction.Phase.COMPLETE,
                first.phase,
                "first grounded carried build completes cleanly: " + first.detail
                    + " status="
                    + HologramPrepaidMaterials.status(actor));
            SimpleAssert
                .eq(true, first.controllerRemaining, "first build reports remaining controller for continuous mode");
            SimpleAssert.eq(
                Blocks.stone,
                actor.worldObj.getBlock(19, 64, 20),
                "base sits on anchor y=64 rather than sinking into y=63");
            SimpleAssert.eq(Blocks.iron_block, actor.worldObj.getBlock(20, 65, 20), "controller sits cleanly at y=65");
            SimpleAssert.eq(1, countBlock(actor, Blocks.iron_block), "first build deducts exactly one controller");
            SimpleAssert.eq(3, countBlock(actor, Blocks.stone), "first build deducts exact body stock");

            // 4) Second continuous placement consumes final controller -> completes with controllerRemaining=false.
            var second = runNative(world, prepared, tool, new int[] { 30, 64, 20 }, reviewedSources);
            SimpleAssert.eq(
                HologramNativeLocalConstruction.Phase.COMPLETE,
                second.phase,
                "second continuous carried build completes cleanly: " + second.detail);
            SimpleAssert.eq(
                false,
                second.controllerRemaining,
                "second build reports no remaining controllers so placement exits cleanly");
            SimpleAssert.eq(
                Blocks.iron_block,
                actor.worldObj.getBlock(30, 65, 20),
                "second controller placed at second anchor");
            SimpleAssert.eq(0, countBlock(actor, Blocks.iron_block), "final controller consumed");
            SimpleAssert.eq(0, countBlock(actor, Blocks.stone), "remaining body stock consumed");
        }
    }

    private static void clearInventorySlots(EntityPlayerMP actor) {
        for (int i = 0; i < actor.inventory.mainInventory.length; i++)
            if (i != actor.inventory.currentItem) actor.inventory.mainInventory[i] = null;
    }

    private static int countBlock(EntityPlayerMP actor, net.minecraft.block.Block block) {
        int total = 0;
        var expected = net.minecraft.item.Item.getItemFromBlock(block);
        for (ItemStack stack : actor.inventory.mainInventory)
            if (stack != null && stack.getItem() == expected) total += stack.stackSize;
        return total;
    }

    private static HologramNativeLocalConstruction.Result runNative(
        HologramNativeSavedWorldRegression.ConnectedWorld world, HologramNativeLocalConstruction.Prepared prepared,
        String tool, int[] anchor, int reviewedSources) {
        var attempt = new HologramNativeLocalConstruction.Attempt(HologramNetwork.nextConstructionIntentSequence());
        HologramNativeLocalConstruction.submit(
            attempt,
            prepared,
            world::nativeActor,
            tool,
            world.nativeActor().dimension,
            anchor,
            new int[0],
            reviewedSources,
            false,
            new int[0],
            true);
        world.serverQueue();
        for (int i = 0; i < 40; i++) {
            var phase = attempt.result().phase;
            if (phase == HologramNativeLocalConstruction.Phase.COMPLETE
                || phase == HologramNativeLocalConstruction.Phase.FAILED
                || phase == HologramNativeLocalConstruction.Phase.CANCELLED) break;
            HologramNativeLocalConstruction.tick(Long.MAX_VALUE);
        }
        return attempt.result();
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
        return wire;
    }

    private static final class Wire extends SimpleNetworkWrapper {

        MessageContext context;
        EntityPlayerMP actor;
        List<NBTTagCompound> replies;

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
            if (owner != actor) return;
            if (message instanceof HologramNetwork.State) {
                var state = new HologramNetwork.State();
                copy(message, state);
                if (state.tag.hasKey(HologramControllerSelection.MARKER)) replies.add(state.tag);
            }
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
