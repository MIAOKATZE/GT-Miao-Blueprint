// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.security.MessageDigest;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;

/** Shared assertion, reflection, encoding, and NBT boilerplate helpers for TestLab probes and smokes. */
public final class TestLabCommonOps {

    private TestLabCommonOps() {}

    public static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    public static void requireAssert(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static void requireIo(boolean condition, String message) throws IOException {
        if (!condition) throw new IOException(message);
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

    public static String sha256Hex(byte[] bytes) throws Exception {
        return hex(
            MessageDigest.getInstance("SHA-256")
                .digest(bytes));
    }

    public static NBTTagCompound snapshot(TileEntity tile) {
        NBTTagCompound tag = new NBTTagCompound();
        tile.writeToNBT(tag);
        return tag;
    }
}
