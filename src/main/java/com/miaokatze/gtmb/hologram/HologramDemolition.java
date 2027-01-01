// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChatComponentText;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.EntityJoinWorldEvent;
import net.minecraftforge.event.world.BlockEvent;

import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;
import com.miaokatze.gtmb.main.GTMiaoBlueprint;
import com.miaokatze.gtmb.register.ProjectorRegistry;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;

/** Confirmed, server-owned area demolition. Every selected upper layer finishes before the next lower layer. */
public final class HologramDemolition {

    public static final DropListener DROPS = new DropListener();
    private static final Map<UUID, Delivery> DELIVERIES = new LinkedHashMap<>();
    private static final ThreadLocal<DropScope> CAPTURE = new ThreadLocal<>();
    private static final ThreadLocal<ToolScope> TOOL = new ThreadLocal<>();
    private static final int UNREADABLE_RETRY_TICKS = 100;
    private static int nextDelivery;

    private HologramDemolition() {}

    /** Compatibility entrypoint: old callers keep AE, backpack, then feet delivery. */
    public static void start(EntityPlayerMP player, HologramAreaSelection selection) throws IOException {
        start(player, selection, -1);
    }

    /** Called on the server thread only: -1 is legacy, 0 selects the backpack, and 1 selects AE. */
    public static void start(EntityPlayerMP player, HologramAreaSelection selection, int destination)
        throws IOException {
        if (destination < -1 || destination > 2) throw new IOException("无效拆除回收目的地");
        if (!connected(player) || player.isDead
            || !(player.worldObj instanceof WorldServer)
            || !player.capabilities.allowEdit
            || !ItemNekoHologramProjector.isProjector(player.getHeldItem())) throw new IOException("请持有猫猫蓝图工具后重试拆除");
        String scopedRefusal = HologramWorkspace.legacyConstructionRefusal(player);
        if (scopedRefusal != null) throw new IOException(scopedRefusal);
        if (active(player)) throw new IOException("拆除正在进行，请先等待完成或取消");
        if (HologramConstructionJobs.size() >= 64) throw new IOException("拆除任务已满，请稍后重试");
        if (busy(HologramWorkspace.find(player.getUniqueID()))
            || busy(HologramWorkspace.AREA_EDITORS.get(player.getUniqueID())))
            throw new IOException("请先完成或取消当前施工、导入或保存任务");
        Map<String, HologramSession> structures = HologramWorkspace.AREA_STRUCTURES.get(player.getUniqueID());
        if (structures != null) for (HologramSession session : structures.values())
            if (busy(session)) throw new IOException("请先完成或取消当前施工、导入或保存任务");
        HologramArea area = HologramWorkspace.AREAS.get(player.getUniqueID());
        if (area != null && area.importing) throw new IOException("请先完成或取消区域导入");
        selection.bounds();
        Cursor cursor = new Cursor(selection.resolvedRegions(), player.worldObj.getHeight());
        HologramMaterials.Context materials = recoveryContext(player, player.inventory.currentItem, destination);
        try {
            if (!player.capabilities.isCreativeMode) materials.requireDemolitionDestination(destination);
        } catch (RuntimeException | LinkageError failure) {
            throw new IOException("无法开始拆除：" + failure.getMessage(), failure);
        }
        var session = new HologramSession(
            player,
            (int) Math.floor(player.posX),
            (int) Math.floor(player.posY),
            (int) Math.floor(player.posZ),
            false,
            1,
            false);
        HologramConstructionJobs.start(UUID.randomUUID(), 0, new AreaSource(session, cursor, materials, destination));
    }

    private static boolean busy(HologramSession session) {
        return session != null && !session.cancelled
            && (session.job == 1 || session.job == 2
                || session.capturePending
                || !session.blueprintSaveReceipt.isEmpty());
    }

    public static boolean active(EntityPlayerMP player) {
        var job = HologramConstructionJobs.find(player);
        return job != null && job.source instanceof AreaSource;
    }

    public static void cancel(EntityPlayerMP player) {
        var job = HologramConstructionJobs.find(player);
        if (job != null && job.source instanceof AreaSource) HologramConstructionJobs.cancel(player, job.request);
    }

    public static void clear() {
        HologramConstructionJobs.stopAll("施工运行时已关闭。");
        DELIVERIES.clear();
        nextDelivery = 0;
    }

    public static void tick() {
        deliverPending();
    }

    private static boolean emptySection(World world, int chunkX, int sectionY, int chunkZ) throws IOException {
        if (!world.getChunkProvider()
            .chunkExists(chunkX, chunkZ)) throw new IOException("选区包含未加载区块，其余方块保留");
        ExtendedBlockStorage[] sections = world.getChunkFromChunkCoords(chunkX, chunkZ)
            .getBlockStorageArray();
        return sectionY >= sections.length || sections[sectionY] == null || sections[sectionY].isEmpty();
    }

    /** Reattach only persisted demolition receipts after login/respawn; no world work is restored. */
    public static void resumeRecovery(EntityPlayerMP player) {
        if (!connected(player) || player.isDead || !HologramMaterials.Context.pendingWorldRecovery(player)) return;
        UUID actor = player.getUniqueID();
        Delivery current = DELIVERIES.get(actor);
        if (current != null && current.player == player && current.world == player.worldObj) return;
        DELIVERIES.put(actor, new Delivery(player, player.worldObj));
    }

    static HologramMaterials.Context recoveryContext(EntityPlayerMP player, int slot, int destination) {
        HologramMaterials.Settings settings = new HologramMaterials.Settings();
        settings.containers = false;
        settings.me = destination != 0 && destination != 2;
        settings.recoveryDestination = 1;
        return new HologramMaterials.Context(player, settings, slot, destination);
    }

    private static void deliverPending() {
        if (DELIVERIES.isEmpty()) return;
        List<Delivery> round = new ArrayList<>(DELIVERIES.values());
        int start = Math.floorMod(nextDelivery, round.size()), visited = 0;
        long tick = HologramWorkBudget.serverTickSerial();
        long deadline = System.nanoTime() + 5_000_000L;
        while (visited < round.size() && (visited == 0 || System.nanoTime() < deadline)) {
            Delivery delivery = round.get((start + visited++) % round.size());
            EntityPlayerMP player = delivery.player;
            if (!connected(player) || player.isDead || !player.worldObj.playerEntities.contains(player)) {
                DELIVERIES.remove(player.getUniqueID(), delivery);
                continue;
            }
            if (player.worldObj != delivery.world) {
                DELIVERIES.remove(player.getUniqueID(), delivery);
                resumeRecovery(player);
                continue;
            }
            // Throttle only automatic reads of bad evidence. An explicit recovery can unblock the next tick.
            if (tick < delivery.retryAt && HologramConstructionJournal.unreadable(player)) continue;
            if (HologramWorkspace.legacyConstructionRefusal(player) != null) {
                if (HologramConstructionJournal.unreadable(player)) delivery.retryAt = tick + UNREADABLE_RETRY_TICKS;
                continue;
            }
            try {
                // Background recovery visits every original receipt policy independently of a finished job's filter.
                if (delivery.materials == null)
                    delivery.materials = recoveryContext(player, player.inventory.currentItem, -2);
                delivery.materials.flushRecovery();
            } catch (RuntimeException | LinkageError failure) {
                DELIVERIES.remove(player.getUniqueID(), delivery);
                GTMiaoBlueprint.LOG.warn("Area demolition recovery delivery failed; receipts retained", failure);
                player.addChatMessage(new ChatComponentText("拆除回收交付失败，剩余物品已保留在玩家回收记录中；重新登录后将继续尝试。"));
                continue;
            }
            if (!delivery.materials.pendingWorldRecovery()) DELIVERIES.remove(player.getUniqueID(), delivery);
        }
        nextDelivery = (start + visited) % round.size();
    }

    private static final class Delivery {

        final EntityPlayerMP player;
        final World world;
        HologramMaterials.Context materials;
        long retryAt;

        Delivery(EntityPlayerMP player, World world) {
            this.player = player;
            this.world = world;
        }
    }

    private static boolean connected(EntityPlayerMP player) {
        return player != null && player.playerNetServerHandler != null
            && player.playerNetServerHandler.netManager != null
            && player.playerNetServerHandler.netManager.isChannelOpen();
    }

    static final class Removal {

        final boolean removed;
        final List<ItemStack> drops;
        final Throwable failure;

        Removal(boolean removed, List<ItemStack> drops, Throwable failure) {
            this.removed = removed;
            this.drops = drops;
            this.failure = failure;
        }
    }

    static boolean canHarvest(EntityPlayerMP player, Block block, int metadata, int x, int y, int z) {
        try (ToolScope tool = new ToolScope(player, block, metadata, x, y, z)) {
            return block.canHarvestBlock(player, metadata);
        }
    }

    /** No precomputed getDrops or sealed TE extraction: native callbacks own every actual drop. */
    static Removal removeBlock(EntityPlayerMP player, World world, int x, int y, int z) throws IOException {
        return removeBlock(player, world, x, y, z, null);
    }

    static Removal removeBlock(EntityPlayerMP player, World world, int x, int y, int z,
        java.util.function.BooleanSupplier ownership) throws IOException {
        return removeBlock(player, world, x, y, z, ownership, ownership);
    }

    /** Native execution can retain its exact permit after its final controller has legitimately become air. */
    static Removal removeBlock(EntityPlayerMP player, World world, int x, int y, int z,
        java.util.function.BooleanSupplier ownership, java.util.function.BooleanSupplier removedOwnership)
        throws IOException {
        return removeBlock(player, world, x, y, z, ownership, removedOwnership, null);
    }

    @FunctionalInterface
    interface ExpectedMember {

        boolean matches(Block block, int metadata, TileEntity tile);
    }

    static Removal removeBlock(EntityPlayerMP player, World world, int x, int y, int z,
        java.util.function.BooleanSupplier ownership, java.util.function.BooleanSupplier removedOwnership,
        ExpectedMember expected) throws IOException {
        return removeBlock(player, world, x, y, z, ownership, removedOwnership, expected, false);
    }

    static Removal removeBlock(EntityPlayerMP player, World world, int x, int y, int z,
        java.util.function.BooleanSupplier ownership, java.util.function.BooleanSupplier removedOwnership,
        ExpectedMember expected, boolean wholeMachine) throws IOException {
        return removeBlock(player, world, x, y, z, ownership, removedOwnership, expected, wholeMachine, wholeMachine);
    }

    static Removal removeBlock(EntityPlayerMP player, World world, int x, int y, int z,
        java.util.function.BooleanSupplier ownership, java.util.function.BooleanSupplier removedOwnership,
        ExpectedMember expected, boolean wholeMachine, boolean formedScope) throws IOException {
        boolean scoped = ownership != null;
        java.util.function.BooleanSupplier stillOwned = scoped ? ownership : () -> true;
        if (!stillOwned.getAsBoolean() || scoped && !world.blockExists(x, y, z))
            return new Removal(false, Collections.emptyList(), null);
        HologramCapture.Cell cell = new HologramCapture.Cell(null, x, y, z);
        Block block = world.getBlock(x, y, z);
        int metadata = world.getBlockMetadata(x, y, z);
        TileEntity tile = world.getTileEntity(x, y, z);
        if (expected != null && !expected.matches(block, metadata, tile))
            return new Removal(false, Collections.emptyList(), null);
        // Permission and source identity are independent: callbacks before removal still require the exact source.
        java.util.function.BooleanSupplier exactSource = () -> (!formedScope || expected == null
            || expected.matches(block, metadata, tile))
            && HologramWorldTransactions.sameWorldCell(world, cell, block, metadata, tile);
        java.util.function.BooleanSupplier sourceOwned = () -> stillOwned.getAsBoolean()
            && (!scoped || exactSource.getAsBoolean()
                && (formedScope || expected == null || expected.matches(block, metadata, tile)));
        java.util.function.BooleanSupplier emptySource = () -> world.blockExists(x, y, z)
            && world.getBlock(x, y, z) == Blocks.air
            && world.getTileEntity(x, y, z) == null;
        java.util.function.BooleanSupplier harvestOwned = () -> removedOwnership != null
            && removedOwnership.getAsBoolean()
            && world.blockExists(x, y, z)
            && (exactSource.getAsBoolean()
                && (formedScope || expected == null || expected.matches(block, metadata, tile))
                || emptySource.getAsBoolean());
        if (!player.capabilities.allowEdit || block.getBlockHardness(world, x, y, z) < 0
            || !world.canMineBlock(player, x, y, z)
            || !player.canPlayerEdit(x, y, z, 1, player.getHeldItem()))
            return new Removal(false, Collections.emptyList(), null);
        try (ToolScope tool = new ToolScope(player, block, metadata, x, y, z);
            DropScope scope = new DropScope(
                world,
                scoped,
                x,
                y,
                z,
                player.capabilities.isCreativeMode,
                formedScope,
                tile)) {
            try {
                BlockEvent.BreakEvent event = new BlockEvent.BreakEvent(x, y, z, world, block, metadata, player);
                if (!sourceOwned.getAsBoolean()) return new Removal(false, scope.items, null);
                boolean canceled = MinecraftForge.EVENT_BUS.post(event);
                boolean intact = exactSource.getAsBoolean();
                if (canceled && intact && (formedScope || sourceOwned.getAsBoolean()))
                    return new Removal(false, scope.items, null);
                if (formedScope) {
                    // Forge can invalidate formation while the confirmed member and job are still current.
                    sourceOwned = () -> removedOwnership != null && removedOwnership.getAsBoolean()
                        && exactSource.getAsBoolean();
                }
                if (!intact || !sourceOwned.getAsBoolean())
                    return new Removal(!formedScope && !intact, scope.items, new IOException("原生拆除检查期间源格或操作上下文发生变化。"));
                ItemStack held = player.getHeldItem();
                if (held != null && held.getItem()
                    .onBlockStartBreak(held, x, y, z, player) || !exactSource.getAsBoolean()
                    || !sourceOwned.getAsBoolean())
                    return new Removal(
                        !formedScope && !exactSource.getAsBoolean(),
                        scope.items,
                        scoped ? new IOException("原生拆除检查被取消或源格发生变化。") : null);
                // Survival demolition keeps the block if the native harvest would destroy it without loot.
                boolean creativeRemoval = wholeMachine && scope.discard;
                if ((!creativeRemoval && !block.canHarvestBlock(player, metadata)) || !sourceOwned.getAsBoolean())
                    return new Removal(
                        scoped && !formedScope && !exactSource.getAsBoolean(),
                        scope.items,
                        scoped ? new IOException("原生采收资格或执行授权已变化。") : null);
                if (held != null && !creativeRemoval) {
                    held.func_150999_a(world, block, x, y, z, player);
                    if (held.stackSize == 0) player.destroyCurrentEquippedItem();
                }
                if (!exactSource.getAsBoolean())
                    return new Removal(!formedScope, scope.items, scoped ? new IOException("原生工具回调改变了源格。") : null);
                if (!sourceOwned.getAsBoolean()) return new Removal(
                    scoped && !formedScope && !exactSource.getAsBoolean(),
                    scope.items,
                    scoped ? new IOException("原生拆除授权已变化。") : null);
                scope.capturing = true;
                block.onBlockHarvested(world, x, y, z, metadata, player);
                if (!exactSource.getAsBoolean()) return new Removal(
                    formedScope ? emptySource.getAsBoolean() : scoped || world.isAirBlock(x, y, z),
                    scope.items,
                    scoped ? new IOException("原生拆除前置回调改变了源格。") : null);
                if (!sourceOwned.getAsBoolean()) return new Removal(
                    formedScope ? emptySource.getAsBoolean() : scoped && !exactSource.getAsBoolean(),
                    scope.items,
                    scoped ? new IOException("原生拆除授权已变化。") : null);
                if (!block.removedByPlayer(world, player, x, y, z, !creativeRemoval)) return new Removal(
                    formedScope ? emptySource.getAsBoolean() : scoped && !exactSource.getAsBoolean(),
                    scope.items,
                    scoped ? new IOException("原生拆除回调拒绝完成，实际变化和掉落保留。") : null);
                // Ordinary blocks remove immediately; GT machines can defer removal until harvestBlock.
                // Only this successful removedByPlayer transition admits original identity or exact empty air.
                if (scoped && !harvestOwned.getAsBoolean()) return new Removal(
                    formedScope ? emptySource.getAsBoolean() : !exactSource.getAsBoolean(),
                    scope.items,
                    new IOException("原生拆除后的授权或源格状态已变化，未继续采收。"));
                block.onBlockDestroyedByPlayer(world, x, y, z, metadata);
                if (scoped && !harvestOwned.getAsBoolean()) return new Removal(
                    formedScope ? emptySource.getAsBoolean() : !exactSource.getAsBoolean(),
                    scope.items,
                    new IOException("原生拆除后的授权或源格状态已变化，未继续采收。"));
                if (!creativeRemoval) block.harvestBlock(world, player, x, y, z, metadata);
                if (!scope.discard) block.dropXpOnBlockBreak(world, x, y, z, event.getExpToDrop());
                return new Removal(
                    formedScope ? emptySource.getAsBoolean() : !exactSource.getAsBoolean(),
                    scope.items,
                    null);
            } catch (RuntimeException | LinkageError failure) {
                // Unknown native callbacks may already change inventories, networks or neighbors. Keep that real
                // outcome and the captured drops; restoring a snapshot here could create a second copy.
                return new Removal(
                    formedScope ? scope.capturing && emptySource.getAsBoolean() : !exactSource.getAsBoolean(),
                    scope.items,
                    failure);
            }
        }
    }

    /** The registered projector gains only the current block's declared Forge tool class during this removal. */
    public static Set<String> toolClasses(ItemStack stack) {
        ToolScope scope = TOOL.get();
        return scope != null && scope.matches(stack) && scope.toolClass != null ? Collections.singleton(scope.toolClass)
            : Collections.emptySet();
    }

    public static int toolHarvestLevel(ItemStack stack, String toolClass) {
        ToolScope scope = TOOL.get();
        return scope != null && scope.matches(stack) && toolClass != null && toolClass.equals(scope.toolClass)
            ? scope.level
            : -1;
    }

    /** Forge falls back to the held item's harvest check for blocks without a declared tool. */
    public static boolean nativeToolCanHarvest(ItemStack stack, Block block) {
        ToolScope scope = TOOL.get();
        if (scope == null || !scope.matches(stack)
            || stack.getItem() != ProjectorRegistry.projector
            || scope.toolClass != null
            || scope.block != block
            || !scope.world.blockExists(scope.x, scope.y, scope.z)
            || scope.world.getBlock(scope.x, scope.y, scope.z) != block
            || scope.world.getBlockMetadata(scope.x, scope.y, scope.z) != scope.metadata
            || block.getHarvestTool(scope.metadata) != null) return false;
        return Items.diamond_pickaxe.canHarvestBlock(block, new ItemStack(Items.diamond_pickaxe));
    }

    public static boolean isNativeToolBreak(EntityPlayer player, ItemStack stack, int x, int y, int z) {
        ToolScope scope = TOOL.get();
        return scope != null && scope.player == player
            && scope.matches(stack)
            && scope.x == x
            && scope.y == y
            && scope.z == z;
    }

    /** Track only the entity created by the exact GT cover callback, including throws into adjacent cells. */
    public static boolean spawnCoverDrop(TileEntity from, World world, Entity item,
        java.util.function.BooleanSupplier spawn) {
        DropScope scope = CAPTURE.get();
        if (scope == null || !scope.wholeMachine || !scope.capturing || scope.world != world)
            return spawn.getAsBoolean();
        Entity previous = scope.coverDrop;
        boolean previousOwned = scope.ownedCoverDrop;
        scope.coverDrop = item;
        scope.ownedCoverDrop = scope.coverSource == from;
        try {
            return spawn.getAsBoolean();
        } finally {
            scope.coverDrop = previous;
            scope.ownedCoverDrop = previousOwned;
        }
    }

    private static final class ToolScope implements AutoCloseable {

        final EntityPlayerMP player;
        final World world;
        final ItemStack stack;
        final Block block;
        final String toolClass;
        final int level, metadata, x, y, z;

        ToolScope(EntityPlayerMP player, Block block, int metadata, int x, int y, int z) {
            if (TOOL.get() != null) throw new IllegalStateException("Nested area demolition tool scope");
            this.player = player;
            world = player.worldObj;
            stack = player.getHeldItem();
            this.block = block;
            this.metadata = metadata;
            toolClass = block.getHarvestTool(metadata);
            level = Math.max(0, block.getHarvestLevel(metadata));
            this.x = x;
            this.y = y;
            this.z = z;
            TOOL.set(this);
        }

        boolean matches(ItemStack candidate) {
            return candidate != null && candidate == stack && player.getHeldItem() == stack && player.worldObj == world;
        }

        @Override
        public void close() {
            TOOL.remove();
        }
    }

    /** Registered once on Forge's bus. Outside the exact synchronous removal scope it is a no-op. */
    public static final class DropListener {

        @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
        public void spawned(EntityJoinWorldEvent event) {
            DropScope scope = CAPTURE.get();
            if (scope == null || event.world != scope.world) return;
            if (event.isCanceled() && !scope.discard || !(event.entity instanceof EntityItem)) return;
            EntityItem item = (EntityItem) event.entity;
            if (!scope.atSource(item)) return;
            ItemStack stack = item.getEntityItem();
            if (stack == null || stack.stackSize <= 0) return;
            if (!scope.discard) scope.items.add(stack.copy());
            event.setCanceled(true);
            // World ignores event cancellation for forceSpawn entities. Leave no live second item in that case.
            ItemStack empty = stack.copy();
            empty.stackSize = 0;
            item.setEntityItemStack(empty);
            item.setDead();
        }
    }

    static final class DropScope implements AutoCloseable {

        final World world;
        final List<ItemStack> items = new ArrayList<>();
        final boolean scoped, discard, wholeMachine;
        final TileEntity coverSource;
        final int x, y, z;
        boolean capturing;
        Entity coverDrop;
        boolean ownedCoverDrop;

        DropScope(World world) {
            this(world, false, 0, 0, 0);
        }

        DropScope(World world, boolean scoped, int x, int y, int z) {
            this(world, scoped, x, y, z, false);
        }

        DropScope(World world, boolean scoped, int x, int y, int z, boolean discard) {
            this(world, scoped, x, y, z, discard, false, null);
        }

        DropScope(World world, boolean scoped, int x, int y, int z, boolean discard, boolean wholeMachine,
            TileEntity coverSource) {
            if (CAPTURE.get() != null) throw new IllegalStateException("Nested area demolition drop capture");
            this.world = world;
            this.scoped = scoped;
            this.discard = discard;
            this.wholeMachine = wholeMachine;
            this.coverSource = coverSource;
            capturing = !wholeMachine;
            this.x = x;
            this.y = y;
            this.z = z;
            CAPTURE.set(this);
        }

        boolean atSource(EntityItem item) {
            if (!capturing) return false;
            // Legacy creative removal suppresses all synchronous drops. Whole-machine jobs use exact cover origin.
            if (item == coverDrop) return ownedCoverDrop;
            return !wholeMachine && discard || !scoped
                || item.posX >= x && item.posX < x + 1
                    && item.posY >= y
                    && item.posY < y + 1
                    && item.posZ >= z
                    && item.posZ < z + 1;
        }

        @Override
        public void close() {
            CAPTURE.remove();
        }
    }

    private static final class AreaSource implements HologramConstructionJobs.Source {

        final HologramSession session;
        final Cursor cursor;
        final HologramMaterials.Context recovery;
        final int destination;
        final World world;
        final ItemStack tool;
        final boolean creative;

        AreaSource(HologramSession session, Cursor cursor, HologramMaterials.Context recovery, int destination) {
            this.session = session;
            this.cursor = cursor;
            this.recovery = recovery;
            this.destination = destination;
            world = session.player.worldObj;
            tool = session.player.getHeldItem();
            creative = session.player.capabilities.isCreativeMode;
        }

        public HologramSession session() {
            return session;
        }

        public HologramStockNativeWire.Operation operation() {
            return HologramStockNativeWire.Operation.DEMOLISH;
        }

        public int destination() {
            return destination;
        }

        public HologramMaterials.Context recoveryContext() {
            return recovery;
        }

        public long total() {
            return cursor.total;
        }

        public long alreadySatisfied() {
            return cursor.emptyCount;
        }

        public boolean current() {
            var player = session.player;
            return connected(player) && !player.isDead
                && player.worldObj == world
                && player.dimension == session.dimension
                && player.capabilities.allowEdit
                && player.capabilities.isCreativeMode == creative
                && player.inventory.getStackInSlot(session.slot) == tool;
        }

        public boolean prepare(long deadline) {
            return true;
        }

        public boolean exhausted() {
            return cursor.done();
        }

        public HologramConstructionJobs.Target next(long deadline) throws IOException {
            while (!cursor.done() && System.nanoTime() < deadline) {
                if (!cursor.step((cx, sy, cz) -> emptySection(world, cx, sy, cz))) continue;
                var tile = world.getTileEntity(cursor.x, cursor.y, cursor.z);
                boolean controller = tile instanceof gregtech.api.interfaces.tileentity.IGregTechTileEntity gt && gt
                    .getMetaTileEntity() instanceof gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase<?>;
                return new HologramConstructionJobs.Target(cursor.x, cursor.y, cursor.z, null, true, controller);
            }
            return null;
        }

        public void finished(HologramConstructionJobs.Job job) {}
    }

    /** Visits disjoint boxes one global Y layer at a time; skips only a clipped empty chunk plane per step. */
    static final class Cursor {

        private final List<HologramAreaSelection.Region> boxes;
        private final int bottom;
        long total, emptyCount;
        private int layer, boxIndex, chunkX, chunkZ, scanX, scanZ, left, right, back, front;
        private boolean boxStarted, planeStarted;
        int x, y, z;

        Cursor(List<HologramAreaSelection.Region> boxes, int height) throws IOException {
            if (boxes.isEmpty()) throw new IOException("减选后没有可拆除区域");
            this.boxes = new ArrayList<>(boxes);
            int minY = height, maxY = -1;
            for (HologramAreaSelection.Region box : boxes) {
                if (box.minY < 0 || box.maxY >= height
                    || box.minX < -30000000
                    || box.maxX >= 30000000
                    || box.minZ < -30000000
                    || box.maxZ >= 30000000) throw new IOException("拆除区域超出世界边界");
                minY = Math.min(minY, box.minY);
                maxY = Math.max(maxY, box.maxY);
                total += (long) (box.maxX - box.minX + 1) * (box.maxY - box.minY + 1) * (box.maxZ - box.minZ + 1);
            }
            bottom = minY;
            layer = maxY;
        }

        boolean done() {
            return layer < bottom;
        }

        boolean step(HologramAreaBlockCursor.Sections sections) throws IOException {
            if (done()) return false;
            HologramAreaSelection.Region box = boxes.get(boxIndex);
            if (layer < box.minY || layer > box.maxY) {
                nextBox();
                return false;
            }
            if (!boxStarted) {
                chunkX = box.minX >> 4;
                chunkZ = box.minZ >> 4;
                boxStarted = true;
            }
            if (!planeStarted) {
                left = Math.max(box.minX, chunkX << 4);
                right = Math.min(box.maxX, (chunkX << 4) + 15);
                back = Math.max(box.minZ, chunkZ << 4);
                front = Math.min(box.maxZ, (chunkZ << 4) + 15);
                if (sections.empty(chunkX, layer >> 4, chunkZ)) {
                    emptyCount += (long) (right - left + 1) * (front - back + 1);
                    nextPlane();
                    return false;
                }
                scanX = left;
                scanZ = back;
                planeStarted = true;
            }
            x = scanX;
            y = layer;
            z = scanZ;
            if (++scanX > right) {
                scanX = left;
                if (++scanZ > front) nextPlane();
            }
            return true;
        }

        private void nextPlane() {
            planeStarted = false;
            HologramAreaSelection.Region box = boxes.get(boxIndex);
            if (++chunkX <= box.maxX >> 4) return;
            chunkX = box.minX >> 4;
            if (++chunkZ > box.maxZ >> 4) nextBox();
        }

        private void nextBox() {
            boxStarted = planeStarted = false;
            if (++boxIndex < boxes.size()) return;
            boxIndex = 0;
            layer--;
        }
    }
}
