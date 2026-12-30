// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;

import net.minecraft.nbt.NBTTagCompound;

/** Shared reflection, assertion, IO-rejection, and NBT boilerplate helpers for hologram tests. */
public final class TestSupport {

    private TestSupport() {}

    @FunctionalInterface
    public interface IoAction {

        void run() throws Exception;
    }

    public static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    public static Field field(Class<?> type, String name) throws NoSuchFieldException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Field f = current.getDeclaredField(name);
                f.setAccessible(true);
                return f;
            } catch (NoSuchFieldException ignored) {}
        }
        throw new NoSuchFieldException(type.getName() + "#" + name);
    }

    public static Object get(Object instance, String name) throws ReflectiveOperationException {
        return field(instance.getClass(), name).get(instance);
    }

    public static Object get(Class<?> owner, Object instance, String name) throws ReflectiveOperationException {
        return field(owner, name).get(instance);
    }

    public static void set(Object instance, String name, Object value) throws ReflectiveOperationException {
        field(instance.getClass(), name).set(instance, value);
    }

    public static void set(Class<?> owner, Object instance, String name, Object value)
        throws ReflectiveOperationException {
        field(owner, name).set(instance, value);
    }

    public static Method method(Class<?> type, String name, Class<?>... parameters) throws NoSuchMethodException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Method m = current.getDeclaredMethod(name, parameters);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {}
        }
        throw new NoSuchMethodException(type.getName() + "#" + name);
    }

    public static Method engineMethod(String name, Class<?>... parameters) throws ReflectiveOperationException {
        Method m = HologramEngineInspection.declaredMethod(name, parameters);
        m.setAccessible(true);
        return m;
    }

    public static IOException expectIo(IoAction action) throws Exception {
        return expectIo(action, "expected IOException");
    }

    public static IOException expectIo(IoAction action, String label) throws Exception {
        try {
            action.run();
        } catch (IOException expected) {
            return expected;
        }
        throw new AssertionError(label);
    }

    public static IOException expectIo(Method method, Object... arguments) throws Exception {
        try {
            method.invoke(null, arguments);
        } catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof IOException) return (IOException) failure.getCause();
            throw failure;
        }
        throw new AssertionError("expected IOException from " + method.getName());
    }

    public static void reject(IoAction action, String message) throws Exception {
        expectIo(action, message);
    }

    public static NBTTagCompound nbtString(String key, String value) {
        NBTTagCompound tag = new NBTTagCompound();
        tag.setString(key, value);
        return tag;
    }
}
