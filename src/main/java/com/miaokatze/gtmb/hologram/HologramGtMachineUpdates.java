// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;

import net.minecraft.world.World;

/** Bridges GT 2.9.0-2.9.2 static RunnableMachineUpdate and GT 2.9.3+ GTMod.proxy.getRunnableUpdateManager(). */
public final class HologramGtMachineUpdates {

    private static final String MANAGER_CLASS = "gregtech.api.threads.RunnableUpdateManager";
    private static final String LEGACY_CLASS = "gregtech.api.threads.RunnableMachineUpdate";
    private static final String GT_MOD_CLASS = "gregtech.GTMod";
    private static final String GT_PROXY_CLASS = "gregtech.common.GTProxy";

    private HologramGtMachineUpdates() {}

    public static boolean usesManager() {
        return Binding.INSTANCE.managerApi;
    }

    public static Object currentManagerOrNull() {
        Binding binding = Binding.INSTANCE;
        return binding.managerApi ? currentManager(binding) : null;
    }

    public static boolean isEnabled() {
        Binding binding = Binding.INSTANCE;
        try {
            if (!binding.managerApi) return (boolean) binding.isEnabled.invokeExact();
            Object manager = currentManager(binding);
            return manager != null && (boolean) binding.isEnabled.invokeExact(manager);
        } catch (Throwable failure) {
            throw propagate(failure);
        }
    }

    public static void setEnabled(boolean enabled) {
        Binding binding = Binding.INSTANCE;
        try {
            if (!binding.managerApi) {
                binding.setEnabled.invokeExact(enabled);
                return;
            }
            Object manager = currentManager(binding);
            if (manager != null) binding.setEnabled.invokeExact(manager, enabled);
        } catch (Throwable failure) {
            throw propagate(failure);
        }
    }

    public static boolean isCurrentThreadEnabled() {
        Binding binding = Binding.INSTANCE;
        try {
            if (!binding.managerApi) return (boolean) binding.isCurrentThreadEnabled.invokeExact();
            Object manager = currentManager(binding);
            return manager != null && (boolean) binding.isCurrentThreadEnabled.invokeExact(manager);
        } catch (Throwable failure) {
            throw propagate(failure);
        }
    }

    public static void setCurrentThreadEnabled(boolean enabled) {
        Binding binding = Binding.INSTANCE;
        try {
            if (!binding.managerApi) {
                binding.setCurrentThreadEnabled.invokeExact(enabled);
                return;
            }
            Object manager = currentManager(binding);
            if (manager != null) binding.setCurrentThreadEnabled.invokeExact(manager, enabled);
        } catch (Throwable failure) {
            throw propagate(failure);
        }
    }

    public static void setMachineUpdateValues(World world, int x, int y, int z) {
        Binding binding = Binding.INSTANCE;
        try {
            if (!binding.managerApi) {
                binding.setMachineUpdateValues.invokeExact(world, x, y, z);
                return;
            }
            Object manager = currentManager(binding);
            if (manager != null) binding.setMachineUpdateValues.invokeExact(manager, world, x, y, z);
        } catch (Throwable failure) {
            throw propagate(failure);
        }
    }

    public static void endTick() {
        Binding binding = Binding.INSTANCE;
        try {
            if (!binding.managerApi) {
                binding.endTick.invokeExact();
                return;
            }
            Object manager = currentManager(binding);
            if (manager != null) binding.endTick.invokeExact(manager);
        } catch (Throwable failure) {
            throw propagate(failure);
        }
    }

    private static Object currentManager(Binding binding) {
        try {
            Object proxy = binding.getProxy.invokeExact();
            return proxy == null ? null : binding.getManager.invokeExact(proxy);
        } catch (Throwable failure) {
            throw propagate(failure);
        }
    }

    private static RuntimeException propagate(Throwable failure) {
        if (failure instanceof RuntimeException runtime) return runtime;
        if (failure instanceof Error error) throw error;
        return new IllegalStateException("GregTech machine update invocation failed", failure);
    }

    private static final class Binding {

        static final Binding INSTANCE = resolve();

        final boolean managerApi;
        final MethodHandle getProxy;
        final MethodHandle getManager;
        final MethodHandle isEnabled;
        final MethodHandle setEnabled;
        final MethodHandle isCurrentThreadEnabled;
        final MethodHandle setCurrentThreadEnabled;
        final MethodHandle setMachineUpdateValues;
        final MethodHandle endTick;

        private Binding(boolean managerApi, MethodHandle getProxy, MethodHandle getManager, MethodHandle isEnabled,
            MethodHandle setEnabled, MethodHandle isCurrentThreadEnabled, MethodHandle setCurrentThreadEnabled,
            MethodHandle setMachineUpdateValues, MethodHandle endTick) {
            this.managerApi = managerApi;
            this.getProxy = getProxy;
            this.getManager = getManager;
            this.isEnabled = isEnabled;
            this.setEnabled = setEnabled;
            this.isCurrentThreadEnabled = isCurrentThreadEnabled;
            this.setCurrentThreadEnabled = setCurrentThreadEnabled;
            this.setMachineUpdateValues = setMachineUpdateValues;
            this.endTick = endTick;
        }

        private static Binding resolve() {
            ClassLoader loader = HologramGtMachineUpdates.class.getClassLoader();
            MethodHandles.Lookup lookup = MethodHandles.publicLookup();
            Class<?> managerClass = findClass(MANAGER_CLASS, loader);
            if (managerClass != null) {
                try {
                    Class<?> gtModClass = Class.forName(GT_MOD_CLASS, false, loader);
                    Class<?> gtProxyClass = Class.forName(GT_PROXY_CLASS, false, loader);
                    MethodHandle getProxy = lookup.findStaticGetter(gtModClass, "proxy", gtProxyClass)
                        .asType(MethodType.methodType(Object.class));
                    MethodHandle getManager = lookup
                        .findVirtual(gtProxyClass, "getRunnableUpdateManager", MethodType.methodType(managerClass))
                        .asType(MethodType.methodType(Object.class, Object.class));
                    MethodHandle isEnabled = lookup
                        .findVirtual(managerClass, "isEnabled", MethodType.methodType(boolean.class))
                        .asType(MethodType.methodType(boolean.class, Object.class));
                    MethodHandle setEnabled = lookup
                        .findVirtual(managerClass, "setEnabled", MethodType.methodType(void.class, boolean.class))
                        .asType(MethodType.methodType(void.class, Object.class, boolean.class));
                    MethodHandle isCurrentThreadEnabled = lookup
                        .findVirtual(managerClass, "isCurrentThreadEnabled", MethodType.methodType(boolean.class))
                        .asType(MethodType.methodType(boolean.class, Object.class));
                    MethodHandle setCurrentThreadEnabled = lookup
                        .findVirtual(
                            managerClass,
                            "setCurrentThreadEnabled",
                            MethodType.methodType(void.class, boolean.class))
                        .asType(MethodType.methodType(void.class, Object.class, boolean.class));
                    MethodHandle setMachineUpdateValues = lookup
                        .findVirtual(
                            managerClass,
                            "setMachineUpdateValues",
                            MethodType.methodType(void.class, World.class, int.class, int.class, int.class))
                        .asType(
                            MethodType
                                .methodType(void.class, Object.class, World.class, int.class, int.class, int.class));
                    MethodHandle endTick = lookup
                        .findVirtual(managerClass, "endTick", MethodType.methodType(void.class))
                        .asType(MethodType.methodType(void.class, Object.class));
                    return new Binding(
                        true,
                        getProxy,
                        getManager,
                        isEnabled,
                        setEnabled,
                        isCurrentThreadEnabled,
                        setCurrentThreadEnabled,
                        setMachineUpdateValues,
                        endTick);
                } catch (ReflectiveOperationException failure) {
                    throw new IllegalStateException(
                        "Failed to bind GregTech 2.9.3+ RunnableUpdateManager via GTMod.proxy.getRunnableUpdateManager()",
                        failure);
                }
            }
            try {
                Class<?> legacyClass = Class.forName(LEGACY_CLASS, false, loader);
                MethodHandle isEnabled = lookup
                    .findStatic(legacyClass, "isEnabled", MethodType.methodType(boolean.class));
                MethodHandle setEnabled = lookup
                    .findStatic(legacyClass, "setEnabled", MethodType.methodType(void.class, boolean.class));
                MethodHandle isCurrentThreadEnabled = lookup
                    .findStatic(legacyClass, "isCurrentThreadEnabled", MethodType.methodType(boolean.class));
                MethodHandle setCurrentThreadEnabled = lookup.findStatic(
                    legacyClass,
                    "setCurrentThreadEnabled",
                    MethodType.methodType(void.class, boolean.class));
                MethodHandle setMachineUpdateValues = lookup.findStatic(
                    legacyClass,
                    "setMachineUpdateValues",
                    MethodType.methodType(void.class, World.class, int.class, int.class, int.class));
                MethodHandle endTick = lookup.findStatic(legacyClass, "endTick", MethodType.methodType(void.class));
                return new Binding(
                    false,
                    null,
                    null,
                    isEnabled,
                    setEnabled,
                    isCurrentThreadEnabled,
                    setCurrentThreadEnabled,
                    setMachineUpdateValues,
                    endTick);
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException(
                    "Unsupported GregTech machine update API: neither RunnableUpdateManager nor legacy RunnableMachineUpdate static methods were found",
                    failure);
            }
        }

        private static Class<?> findClass(String name, ClassLoader loader) {
            try {
                return Class.forName(name, false, loader);
            } catch (ClassNotFoundException missing) {
                return null;
            }
        }
    }
}
