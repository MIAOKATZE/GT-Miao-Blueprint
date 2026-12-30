// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandleInfo;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.relauncher.Side;

/**
 * Dedicated-server-safe reflective lookups. On Forge 1.7.10 servers, {@link Class#getMethod} and
 * {@link Class#getEnclosingMethod} enumerate every declared method signature on the target class, which throws
 * {@link LinkageError} if any unrelated method mentions a stripped {@code @SideOnly(Side.CLIENT)} type.
 */
final class HologramSafeReflection {

    private static final Field[] EMPTY_FIELDS = new Field[0];

    private HologramSafeReflection() {}

    static boolean isDedicatedServer() {
        try {
            FMLCommonHandler handler = FMLCommonHandler.instance();
            return handler != null && handler.getSide() == Side.SERVER;
        } catch (RuntimeException | LinkageError offline) {
            return false;
        }
    }

    enum LookupStatus {
        PRESENT,
        ABSENT,
        LINKAGE_FAILED
    }

    static final class ResolvedMethod {

        private static final ResolvedMethod ABSENT = new ResolvedMethod(LookupStatus.ABSENT, null, null);

        final LookupStatus status;
        final MethodHandle handle;
        final Throwable failure;

        private ResolvedMethod(LookupStatus status, MethodHandle handle, Throwable failure) {
            this.status = status;
            this.handle = handle;
            this.failure = failure;
        }

        static ResolvedMethod present(MethodHandle handle) {
            return new ResolvedMethod(LookupStatus.PRESENT, handle, null);
        }

        static ResolvedMethod absent() {
            return ABSENT;
        }

        static ResolvedMethod failed(Throwable failure) {
            return new ResolvedMethod(LookupStatus.LINKAGE_FAILED, null, failure);
        }

        boolean isPresent() {
            return status == LookupStatus.PRESENT;
        }

        boolean isLinkageFailed() {
            return status == LookupStatus.LINKAGE_FAILED;
        }
    }

    /** Resolves a single public instance method by exact descriptor without enumerating unrelated methods. */
    static ResolvedMethod findPublicVirtual(Class<?> type, String name, Class<?> returnType,
        Class<?>... parameterTypes) {
        MethodType signature = MethodType.methodType(returnType, parameterTypes);
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        try {
            return ResolvedMethod.present(lookup.findVirtual(type, name, signature));
        } catch (NoSuchMethodException absent) {
            return ResolvedMethod.absent();
        } catch (IllegalAccessException nonPublicReceiver) {
            try {
                Method method = type.getMethod(name, parameterTypes);
                if (method.getReturnType() != returnType || Modifier.isStatic(method.getModifiers())) {
                    return ResolvedMethod.absent();
                }
                method.setAccessible(true);
                return ResolvedMethod.present(
                    MethodHandles.lookup()
                        .unreflect(method));
            } catch (NoSuchMethodException | IllegalAccessException | SecurityException inaccessible) {
                return ResolvedMethod.absent();
            } catch (LinkageError failure) {
                return ResolvedMethod.failed(failure);
            }
        } catch (LinkageError failure) {
            return ResolvedMethod.failed(failure);
        }
    }

    /** Resolves a single public static method by exact descriptor without enumerating unrelated methods. */
    static ResolvedMethod findPublicStatic(Class<?> type, String name, Class<?> returnType,
        Class<?>... parameterTypes) {
        MethodType signature = MethodType.methodType(returnType, parameterTypes);
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        try {
            return ResolvedMethod.present(lookup.findStatic(type, name, signature));
        } catch (NoSuchMethodException absent) {
            return ResolvedMethod.absent();
        } catch (IllegalAccessException nonPublicReceiver) {
            try {
                Method method = type.getMethod(name, parameterTypes);
                if (method.getReturnType() != returnType || !Modifier.isStatic(method.getModifiers())) {
                    return ResolvedMethod.absent();
                }
                method.setAccessible(true);
                return ResolvedMethod.present(
                    MethodHandles.lookup()
                        .unreflect(method));
            } catch (NoSuchMethodException | IllegalAccessException | SecurityException inaccessible) {
                return ResolvedMethod.absent();
            } catch (LinkageError failure) {
                return ResolvedMethod.failed(failure);
            }
        } catch (LinkageError failure) {
            return ResolvedMethod.failed(failure);
        }
    }

    /**
     * Checks whether a public virtual method resolves to {@code expectedOwner}. Returns {@code null} if the alias does
     * not exist, {@code Boolean.TRUE} if inherited directly from {@code expectedOwner}, and {@code Boolean.FALSE} if
     * overridden or if linkage fails (fail-closed).
     */
    static Boolean publicVirtualDeclaredBy(Class<?> type, String name, Class<?> expectedOwner, Class<?> returnType,
        Class<?>... parameterTypes) {
        if (expectedOwner.isInterface()) {
            // MethodHandles.revealDirect reports the receiver class for inherited interface default methods
            // (REF_invokeVirtual), so interface ownership uses getMethod with fail-closed LinkageError isolation.
            try {
                Method method = type.getMethod(name, parameterTypes);
                return method.getReturnType() == returnType && !Modifier.isStatic(method.getModifiers())
                    && method.getDeclaringClass() == expectedOwner;
            } catch (NoSuchMethodException absent) {
                return null;
            } catch (LinkageError failure) {
                return Boolean.FALSE;
            }
        }
        MethodType signature = MethodType.methodType(returnType, parameterTypes);
        MethodHandles.Lookup lookup = MethodHandles.publicLookup();
        try {
            MethodHandle handle = lookup.findVirtual(type, name, signature);
            MethodHandleInfo info = lookup.revealDirect(handle);
            return info.getDeclaringClass() == expectedOwner;
        } catch (NoSuchMethodException absent) {
            return null;
        } catch (IllegalAccessException | IllegalArgumentException nonPublicOrUnrevealable) {
            try {
                Method method = type.getMethod(name, parameterTypes);
                return method.getReturnType() == returnType && !Modifier.isStatic(method.getModifiers())
                    && method.getDeclaringClass() == expectedOwner;
            } catch (NoSuchMethodException absent) {
                return null;
            } catch (LinkageError failure) {
                return Boolean.FALSE;
            }
        } catch (LinkageError failure) {
            return Boolean.FALSE;
        }
    }

    /** Safely reads enclosing method metadata without letting unrelated client signatures on the host class crash. */
    static Method safeEnclosingMethod(Class<?> type) {
        if (type == null || type.getEnclosingClass() == null) return null;
        try {
            return type.getEnclosingMethod();
        } catch (LinkageError | SecurityException unavailable) {
            return null;
        }
    }

    /** Safely enumerates declared fields, returning an empty array if a field signature references a stripped class. */
    static Field[] safeDeclaredFields(Class<?> type) {
        if (type == null) return EMPTY_FIELDS;
        try {
            return type.getDeclaredFields();
        } catch (LinkageError | SecurityException unavailable) {
            return EMPTY_FIELDS;
        }
    }
}
