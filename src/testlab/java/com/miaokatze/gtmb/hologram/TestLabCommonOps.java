// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.Teleporter;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.EmptyChunk;

/** Shared assertion, reflection, encoding, and NBT boilerplate helpers for TestLab probes and smokes. */
public final class TestLabCommonOps {

    private TestLabCommonOps() {}

    /** Restore the real Backhand-expanded slots in place. The container already owns the installed layout. */
    public static final class BorrowedSlots {

        private final EntityPlayerMP actor;
        private final ItemStack[] savedMain, savedArmor;

        public BorrowedSlots(EntityPlayerMP actor) {
            this.actor = actor;
            var main = actor.inventory.mainInventory;
            var armor = actor.inventory.armorInventory;
            savedMain = copy(main, new ItemStack[main.length]);
            savedArmor = copy(armor, new ItemStack[armor.length]);
        }

        private static ItemStack[] copy(ItemStack[] source, ItemStack[] result) {
            for (int i = 0; i < source.length; i++) result[i] = source[i] == null ? null : source[i].copy();
            return result;
        }

        public void restore() {
            // A native transaction may have rebuilt the backing arrays since admission. The invariant is
            // the layout and container installed across THIS restoration, not object identity over a whole game.
            var container = actor.inventoryContainer;
            var main = actor.inventory.mainInventory;
            var armor = actor.inventory.armorInventory;
            require(
                main.length == savedMain.length && armor.length == savedArmor.length,
                "Fixture slot layout changed");
            copy(savedMain, main);
            copy(savedArmor, armor);
            actor.inventory.markDirty();
            require(
                actor.inventoryContainer == container && actor.inventory.mainInventory == main
                    && actor.inventory.armorInventory == armor,
                "Slot restoration replaced the installed inventory layout");
        }
    }

    /** Change dimension without spawning a portal in the registered test save. */
    public static void transfer(EntityPlayerMP player, final WorldServer target, final double x, final double y,
        final double z) {
        if (player.dimension != target.provider.dimensionId) MinecraftServer.getServer()
            .getConfigurationManager()
            .transferPlayerToDimension(player, target.provider.dimensionId, new Teleporter(target) {

                @Override
                public void placeInPortal(net.minecraft.entity.Entity entity, double ox, double oy, double oz,
                    float yaw) {
                    entity.setLocationAndAngles(x, y, z, entity.rotationYaw, entity.rotationPitch);
                }
            });
        player.playerNetServerHandler.setPlayerLocation(x, y, z, player.rotationYaw, player.rotationPitch);
    }

    /** Resolve the actual 3x3 pad before the first fixture write. EmptyChunk can acknowledge a lost write. */
    public static void requirePlatform(WorldServer world, int x, int z) {
        for (int cx = (x - 1) >> 4; cx <= (x + 1) >> 4; cx++) for (int cz = (z - 1) >> 4; cz <= (z + 1) >> 4; cz++) {
            Chunk chunk = world.theChunkProviderServer.loadChunk(cx, cz);
            require(
                chunk != null && !(chunk instanceof EmptyChunk)
                    && chunk.isChunkLoaded
                    && chunk.xPosition == cx
                    && chunk.zPosition == cz,
                "Actor platform chunk did not load natively");
        }
    }

    public static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    public static IllegalStateException fail(String message) {
        return new IllegalStateException(message);
    }

    public static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        for (Class<?> current = owner; current != null; current = current.getSuperclass()) {
            try {
                Field f = current.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchFieldException(owner.getName() + "#" + name);
    }

    public static Object field(Object owner, String name) throws ReflectiveOperationException {
        return field(owner.getClass(), name).get(owner);
    }

    public static Object get(Object owner, String name) throws ReflectiveOperationException {
        return field(owner.getClass(), name).get(owner);
    }

    public static Object get(Class<?> owner, Object target, String name) throws ReflectiveOperationException {
        return field(owner, name).get(target);
    }

    public static void set(Object owner, String name, Object value) throws ReflectiveOperationException {
        field(owner.getClass(), name).set(owner, value);
    }

    public static void set(Class<?> owner, Object target, String name, Object value)
        throws ReflectiveOperationException {
        field(owner, name).set(target, value);
    }

    public static Method method(Class<?> owner, String name, Class<?>... parameters) throws NoSuchMethodException {
        for (Class<?> current = owner; current != null; current = current.getSuperclass()) {
            try {
                Method m = current.getDeclaredMethod(name, parameters);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {}
        }
        throw new NoSuchMethodException(owner.getName() + "#" + name);
    }

    public static Object invoke(Class<?> owner, Object receiver, String name, Object... arguments) throws Exception {
        for (Method candidate : owner.getDeclaredMethods()) {
            if (!candidate.getName()
                .equals(name) || candidate.getParameterCount() != arguments.length) continue;
            candidate.setAccessible(true);
            try {
                return candidate.invoke(receiver, arguments);
            } catch (InvocationTargetException failure) {
                if (failure.getCause() instanceof Exception) throw (Exception) failure.getCause();
                if (failure.getCause() instanceof Error) throw (Error) failure.getCause();
                throw failure;
            }
        }
        throw new NoSuchMethodException(owner.getName() + "#" + name + "/" + arguments.length);
    }

    public static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) result.append(String.format("%02x", b & 0xFF));
        return result.toString();
    }

    public static NBTTagCompound snapshot(TileEntity tile) {
        NBTTagCompound tag = new NBTTagCompound();
        tile.writeToNBT(tag);
        return tag;
    }
}
