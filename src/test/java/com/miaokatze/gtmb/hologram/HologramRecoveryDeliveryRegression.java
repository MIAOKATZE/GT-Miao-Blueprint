// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

import net.minecraft.entity.DataWatcher;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;
import net.minecraft.util.MathHelper;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;

import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.channel.embedded.EmbeddedChannel;

/** Real persisted receipts and spawn acknowledgements; native ME permissions are covered by opt-in acceptance. */
final class HologramRecoveryDeliveryRegression {

    private HologramRecoveryDeliveryRegression() {}

    static void run() {
        try {
            Fixture ordinary = new Fixture();
            ordinary.context.recoverWorld(Collections.singletonList(ordinary.stack(130)));
            ordinary.context.flushRecovery();
            require(
                ordinary.pending() == 130 && ordinary.world.drops.isEmpty() && !ordinary.context.pendingWorldRecovery(),
                "ordinary recovery stays queued without a demolition delivery flag");

            Fixture demolition = new Fixture();
            demolition.player.inventory.mainInventory[1] = demolition.stack(60);
            ItemStack committedDrop = demolition.stack(130);
            demolition.context.recoverWorldAtPlayer(Collections.singletonList(committedDrop));
            require(demolition.context.pendingWorldRecovery(), "committed demolition receipts remain observable");
            demolition.flushFully();
            require(committedDrop.stackSize == 130, "enqueue does not mutate a committed world-drop identity");
            require(
                demolition.player.inventory.mainInventory[1].stackSize == 64 && demolition.dropped() == 126
                    && demolition.pending() == 0
                    && !demolition.context.pendingWorldRecovery(),
                "the backpack receives four before only the exact remaining 126 are dropped");
            demolition.verifyDrops();
            demolition.context.flushRecovery();
            require(demolition.dropped() == 126, "successful delivery is not replayed");

            Fixture partial = new Fixture();
            partial.world.acceptedSpawns = 1;
            partial.context.recoverWorldAtPlayer(Collections.singletonList(partial.stack(130)));
            for (int attempt = 0; attempt < 4; attempt++) partial.context.flushRecovery();
            require(
                partial.dropped() == 64 && partial.pending() == 66,
                "a rejected spawn retains only the quantity not acknowledged by the world");
            partial.world.acceptedSpawns = Integer.MAX_VALUE;
            partial.flushFully();
            require(partial.dropped() == 130 && partial.pending() == 0, "only the stored remainder is retried");

            Fixture offline = new Fixture();
            offline.world.playerEntities.clear();
            offline.context.recoverWorldAtPlayer(Collections.singletonList(offline.stack(70)));
            offline.context.flushRecovery();
            require(
                offline.dropped() == 0 && offline.pending() == 70,
                "offline players retain real drops in the ledger");
            offline.world.playerEntities.add(offline.player);
            offline.flushFully();
            require(
                offline.dropped() == 70 && offline.pending() == 0,
                "online recovery preserves the demolition policy");

            Fixture moved = new Fixture();
            moved.context.recoverWorldAtPlayer(Collections.singletonList(moved.stack(70)));
            moved.player.worldObj = ordinary.world;
            moved.context.flushRecovery();
            require(moved.dropped() == 0 && moved.pending() == 70, "a stale context cannot spawn in another world");
            moved.player.worldObj = moved.world;
            moved.flushFully();
            require(
                moved.dropped() == 70 && moved.pending() == 0,
                "changing world does not discard committed receipts");

            Fixture callbackFailure = new Fixture();
            callbackFailure.player.inventory.mainInventory[1] = callbackFailure.stack(60);
            callbackFailure.world.failAfterSpawns = 1;
            callbackFailure.context.recoverWorldAtPlayer(Collections.singletonList(callbackFailure.stack(130)));
            boolean failed = false;
            for (int attempt = 0; attempt < 4 && !failed; attempt++) try {
                callbackFailure.context.flushRecovery();
            } catch (IllegalStateException expected) {
                failed = true;
            }
            require(
                failed && callbackFailure.dropped() == 64
                    && callbackFailure.pending() == 62
                    && callbackFailure.player.inventory.mainInventory[1].stackSize == 64,
                "a later spawn failure cannot replay earlier acknowledged inventory or world delivery");
            callbackFailure.world.failAfterSpawns = Integer.MAX_VALUE;
            callbackFailure.flushFully();
            require(
                callbackFailure.dropped() == 126 && callbackFailure.pending() == 0,
                "the next flush offers only real remainder");

            prepaidNativeDrop();
            wholeMachineNativeDrop();
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Recovery delivery regression", failure);
        }
    }

    private static void prepaidNativeDrop() throws ReflectiveOperationException {
        Fixture fixture = new Fixture();
        ItemStack remainder = fixture.stack(130);
        List<Integer> attempted = new ArrayList<>();
        List<Integer> confirmed = new ArrayList<>();
        require(
            fixture.context.dropPrepaidStackAtPlayer(remainder, attempted::add, confirmed::add) == 0
                && attempted.isEmpty()
                && confirmed.isEmpty(),
            "prepaid drop requires an authenticated player endpoint");

        var channel = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
        try {
            bindNativeDropEndpoint(fixture, channel);
            var chunk = fixture.world.dropChunk;
            fixture.world.acceptedSpawns = 1;
            int count = fixture.context.dropPrepaidStackAtPlayer(remainder, amount -> {
                require(fixture.world.drops.isEmpty(), "attempt is recorded before the native spawn");
                attempted.add(amount);
            }, amount -> {
                require(fixture.dropped() == amount && !chunk.isModified, "acknowledge the spawn before marking dirty");
                confirmed.add(amount);
            });
            require(
                count == 64 && remainder.stackSize == 130
                    && chunk.isModified
                    && attempted.equals(Collections.singletonList(64))
                    && confirmed.equals(Collections.singletonList(64)),
                "exactly one legal stack is confirmed and its chunk is marked for saving");
            fixture.verifyDrops();
            remainder.stackSize -= count;
            chunk.isModified = false;

            int rejected = fixture.context.dropPrepaidStackAtPlayer(remainder, attempted::add, confirmed::add);
            require(
                rejected == 0 && remainder.stackSize == 66
                    && fixture.dropped() == 64
                    && !chunk.isModified
                    && attempted.equals(Arrays.asList(64, 64))
                    && confirmed.equals(Arrays.asList(64, 0)),
                "a rejection after successful delivery confirms zero and preserves that success");

            fixture.world.replaceRejectedDrop = true;
            requireUnconfirmedDrop(fixture, remainder, attempted, confirmed);
            require(
                attempted.equals(Arrays.asList(64, 64, 64)) && confirmed.equals(Arrays.asList(64, 0))
                    && fixture.dropped() == 128,
                "a replaced original can have a drop even though the native result cannot confirm delivery");

            fixture.world.acceptedSpawns = Integer.MAX_VALUE;
            fixture.world.onAcceptedDrop = item -> item.getEntityItem()
                .getTagCompound()
                .setString("fixture", "changed");
            requireUnconfirmedDrop(fixture, remainder, attempted, confirmed);
            fixture.world.onAcceptedDrop = Entity::setDead;
            requireUnconfirmedDrop(fixture, remainder, attempted, confirmed);
            require(
                attempted.equals(Arrays.asList(64, 64, 64, 64, 64)) && confirmed.equals(Arrays.asList(64, 0)),
                "a native success cannot confirm changed or dead item entities");
        } finally {
            HologramWorkspace.revokeActionEndpoint(fixture.player);
            channel.close();
        }
    }

    private static void wholeMachineNativeDrop() throws ReflectiveOperationException {
        Fixture fixture = new Fixture();
        var channel = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
        try {
            bindNativeDropEndpoint(fixture, channel);
            fixture.player.inventory.mainInventory[1] = fixture.stack(60);
            var materials = HologramDemolition.recoveryContext(fixture.player, 0, 0);
            materials.recoverWholeMachineAtPlayer(Collections.singletonList(fixture.stack(130)), 0);

            fixture.world.acceptedSpawns = 1;
            for (int attempt = 0; attempt < 4; attempt++) materials.flushRecovery();
            require(
                fixture.dropped() == 64 && fixture.pending() == 62,
                "a confirmed landing and a clean rejection leave only the actual remainder");

            fixture.world.acceptedSpawns = Integer.MAX_VALUE;
            fixture.world.onAcceptedDrop = item -> {
                fixture.world.drops.add(item);
                throw new IllegalStateException("fixture callback failed after accepting the item entity");
            };
            requireRecoveryFailure(materials);
            require(
                fixture.dropped() == 126 && fixture.pending() == 62,
                "the second entity is already present while its unacknowledged amount remains recorded");
            fixture.verifyDrops();

            fixture.world.onAcceptedDrop = null;
            fixture.player.inventory.mainInventory[2] = null;
            var settings = new HologramMaterials.Settings();
            settings.me = settings.containers = false;
            var reattached = new HologramMaterials.Context(fixture.player, settings, 0, -2);
            requireRecoveryFailure(reattached);
            require(
                fixture.dropped() == 126 && fixture.pending() == 62
                    && fixture.player.inventory.mainInventory[1].stackSize == 64
                    && fixture.player.inventory.mainInventory[2] == null,
                "reattaching a receipt cannot replay a possibly accepted landing to the world or a freed slot");

            Fixture afterConfirmation = new Fixture();
            var secondChannel = new EmbeddedChannel(new ChannelInboundHandlerAdapter());
            try {
                bindNativeDropEndpoint(afterConfirmation, secondChannel);
                afterConfirmation.world.failChunkLookup = true;
                var next = HologramDemolition.recoveryContext(afterConfirmation.player, 0, 0);
                next.recoverWholeMachineAtPlayer(Collections.singletonList(afterConfirmation.stack(70)), 0);
                requireRecoveryFailure(next);
                require(
                    afterConfirmation.dropped() == 64 && afterConfirmation.pending() == 6,
                    "a failure after acknowledgement keeps only the untouched tail queued");
                afterConfirmation.world.failChunkLookup = false;
                for (int attempt = 0; attempt < 4; attempt++) next.flushRecovery();
                require(
                    afterConfirmation.dropped() == 70 && afterConfirmation.pending() == 0,
                    "only the untouched tail lands after a confirmed attempt");
            } finally {
                HologramWorkspace.revokeActionEndpoint(afterConfirmation.player);
                secondChannel.close();
            }
        } finally {
            HologramWorkspace.revokeActionEndpoint(fixture.player);
            channel.close();
        }
    }

    private static void requireRecoveryFailure(HologramMaterials.Context materials) {
        for (int attempt = 0; attempt < 4; attempt++) try {
            materials.flushRecovery();
        } catch (IllegalStateException expected) {
            return;
        }
        throw new AssertionError("the fixture did not reach the failed native delivery");
    }

    private static void bindNativeDropEndpoint(Fixture fixture, EmbeddedChannel channel)
        throws ReflectiveOperationException {
        var watcher = new DataWatcher(fixture.player);
        watcher.addObject(6, 20.0F);
        Field watcherField = Entity.class.getDeclaredField("dataWatcher");
        watcherField.setAccessible(true);
        watcherField.set(fixture.player, watcher);
        var network = new NetworkManager(false);
        Field channelField = NetworkManager.class.getDeclaredField("channel");
        channelField.setAccessible(true);
        channelField.set(network, channel);
        new NetHandlerPlayServer(null, network, fixture.player);
        HologramWorkspace.publishActionEndpoint(fixture.player, false);
        fixture.world.dropChunk = new Chunk(
            fixture.world,
            MathHelper.floor_double(fixture.player.posX / 16.0D),
            MathHelper.floor_double(fixture.player.posZ / 16.0D));
    }

    private static void requireUnconfirmedDrop(Fixture fixture, ItemStack item, List<Integer> attempted,
        List<Integer> confirmed) {
        try {
            fixture.context.dropPrepaidStackAtPlayer(item, attempted::add, confirmed::add);
        } catch (IllegalStateException expected) {
            return;
        }
        throw new AssertionError("ambiguous spawn did not retain its in-flight attempt");
    }

    static final class Fixture {

        final EntityPlayerMP player;
        final RecoveryWorld world;
        final HologramMaterials.Context context;

        Fixture() throws ReflectiveOperationException {
            this(RecoveryWorld.class);
        }

        Fixture(Class<? extends RecoveryWorld> worldType) throws ReflectiveOperationException {
            Method factory = HologramRegressionTest.class.getDeclaredMethod("materialPlayer");
            factory.setAccessible(true);
            player = (EntityPlayerMP) factory.invoke(null);
            Field unsafeField = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            unsafeField.setAccessible(true);
            sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);
            world = (RecoveryWorld) unsafe.allocateInstance(worldType);
            Field players = World.class.getDeclaredField("playerEntities");
            players.setAccessible(true);
            players.set(world, new ArrayList<>());
            Field provider = World.class.getDeclaredField("provider");
            provider.setAccessible(true);
            provider.set(world, new net.minecraft.world.WorldProviderSurface());
            world.drops = new ArrayList<>();
            world.acceptedSpawns = Integer.MAX_VALUE;
            world.failAfterSpawns = Integer.MAX_VALUE;
            world.playerEntities.add(player);
            player.worldObj = world;
            player.posX = 21.25;
            player.posY = 64;
            player.posZ = -37.5;
            for (int slot = 1; slot < player.inventory.mainInventory.length; slot++)
                player.inventory.mainInventory[slot] = new ItemStack(Items.stick, 64);
            HologramMaterials.Settings settings = new HologramMaterials.Settings();
            settings.me = settings.containers = false;
            settings.recoveryDestination = 1;
            context = new HologramMaterials.Context(player, settings, 0);
            // Initialize native EntityItem outside the bounded delivery loop.
            new EntityItem(world, player.posX, player.posY, player.posZ, stack(1));
        }

        ItemStack stack(int count) {
            ItemStack stack = new ItemStack(Items.apple, count, 0);
            NBTTagCompound identity = new NBTTagCompound();
            identity.setString("fixture", "exact demolition drop");
            stack.setTagCompound(identity);
            return stack;
        }

        long pending() {
            NBTTagList queue = player.getEntityData()
                .getCompoundTag(EntityPlayer.PERSISTED_NBT_TAG)
                .getTagList("gtmbHologramMaterialRecovery", 10);
            long amount = 0;
            for (int index = 0; index < queue.tagCount(); index++)
                amount += HologramMaterials.recoveryItem(queue.getCompoundTagAt(index)).stackSize;
            return amount;
        }

        int dropped() {
            int amount = 0;
            for (EntityItem drop : world.drops) amount += drop.getEntityItem().stackSize;
            return amount;
        }

        void flushFully() {
            for (int attempt = 0; attempt < 8 && pending() > 0; attempt++) context.flushRecovery();
        }

        void verifyDrops() {
            for (EntityItem drop : world.drops) {
                ItemStack stack = drop.getEntityItem();
                require(
                    stack.stackSize > 0 && stack.stackSize <= stack.getMaxStackSize()
                        && stack.isItemEqual(stack(1))
                        && ItemStack.areItemStackTagsEqual(stack, stack(1)),
                    "world drops preserve exact identity in legal native stacks");
                require(
                    drop.posX == player.posX && drop.posY == player.posY && drop.posZ == player.posZ,
                    "overflow appears at the player's feet");
            }
        }
    }

    static class RecoveryWorld extends WorldServer {

        List<EntityItem> drops;
        int acceptedSpawns;
        int failAfterSpawns;
        Chunk dropChunk;
        boolean replaceRejectedDrop;
        boolean failChunkLookup;
        Consumer<EntityItem> onAcceptedDrop;

        RecoveryWorld() {
            super(null, null, "recovery-delivery", 0, null, null);
        }

        @Override
        public boolean spawnEntityInWorld(Entity entity) {
            require(entity instanceof EntityItem, "recovery spawns actual item entities");
            if (drops.size() >= failAfterSpawns) throw new IllegalStateException("fixture spawn callback failure");
            EntityItem item = (EntityItem) entity;
            if (drops.size() >= acceptedSpawns) {
                if (replaceRejectedDrop) {
                    item.setDead();
                    drops.add(
                        new EntityItem(
                            this,
                            item.posX,
                            item.posY,
                            item.posZ,
                            item.getEntityItem()
                                .copy()));
                }
                return false;
            }
            if (dropChunk != null) dropChunk.addEntity(entity);
            if (onAcceptedDrop != null) onAcceptedDrop.accept(item);
            drops.add(item);
            return true;
        }

        @Override
        public Chunk getChunkFromChunkCoords(int x, int z) {
            if (failChunkLookup) throw new IllegalStateException("fixture failed after native spawn acknowledgement");
            if (dropChunk == null) return super.getChunkFromChunkCoords(x, z);
            require(x == dropChunk.xPosition && z == dropChunk.zPosition, "mark the chunk holding the actual drop");
            return dropChunk;
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
