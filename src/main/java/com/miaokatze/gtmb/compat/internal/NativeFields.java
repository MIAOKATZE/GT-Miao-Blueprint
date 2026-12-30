// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.compat.internal;

import java.lang.reflect.Field;

/** Internal lookup for audited native schemas; subclasses take precedence and missing fields fail closed. */
public final class NativeFields {

    private NativeFields() {}

    public static Field find(Class<?> type, String name) throws NoSuchFieldException {
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            try {
                Field field = current.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException absent) {} catch (LinkageError failure) {
                NoSuchFieldException wrapped = new NoSuchFieldException(name);
                wrapped.initCause(failure);
                throw wrapped;
            }
        }
        throw new NoSuchFieldException(name);
    }

    public static Object get(Object source, String name) throws ReflectiveOperationException {
        return NativeFields.find(source.getClass(), name)
            .get(source);
    }

    public static void set(Object source, String name, Object value) throws ReflectiveOperationException {
        NativeFields.find(source.getClass(), name)
            .set(source, value);
    }

    public static Object call(Object source, String name, Class<?>[] parameters, Object... arguments)
        throws ReflectiveOperationException {
        try {
            return source.getClass()
                .getMethod(name, parameters)
                .invoke(source, arguments);
        } catch (LinkageError failure) {
            NoSuchMethodException wrapped = new NoSuchMethodException(name);
            wrapped.initCause(failure);
            throw wrapped;
        }
    }
}
