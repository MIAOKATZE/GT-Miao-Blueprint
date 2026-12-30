// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiConsumer;

import net.minecraft.nbt.NBTTagCompound;

import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import com.miaokatze.gtmb.testutil.SimpleAssert;

/**
 * Reproduces Forge 1.7.10 dedicated-server SideTransformer failures where a class declares an unrelated method or field
 * mentioning a stripped {@code @SideOnly(Side.CLIENT)} type, and verifies single-method lookup and safe fallbacks.
 */
public final class HologramSafeReflectionRegression {

    private static final String MISSING_INTERNAL = "com/miaokatze/gtmb/hologram/StrippedClientOnlyType";
    private static final String MISSING_DOT = MISSING_INTERNAL.replace('/', '.');
    private static final String MISSING_DESC = "L" + MISSING_INTERNAL + ";";

    private HologramSafeReflectionRegression() {}

    public static class PublicBase {

        public boolean useTarget(String key) {
            return key != null;
        }
    }

    public interface DefaultCursorInterface {

        default boolean iterateTarget(String key) {
            return key != null;
        }
    }

    public static class InheritedCursorImpl implements DefaultCursorInterface {
    }

    public static class OverridingCursorImpl implements DefaultCursorInterface {

        @Override
        public boolean iterateTarget(String key) {
            return false;
        }
    }

    public static void run() {
        try {
            SyntheticLoader loader = new SyntheticLoader(HologramSafeReflectionRegression.class.getClassLoader());
            verifyFormedProviderLookup(loader);
            verifyInheritedVirtualOwnership(loader);
            verifyInterfaceDefaultOwnership(loader);
            verifySafeEnclosingMethod(loader);
            verifySafeDeclaredFields(loader);
        } catch (Throwable failure) {
            throw new IllegalStateException("Safe reflection regression failed", failure);
        }
    }

    private static void verifyFormedProviderLookup(SyntheticLoader loader) throws Throwable {
        String noProviderName = "com.miaokatze.gtmb.hologram.SyntheticNoProvider";
        Class<?> noProvider = loader
            .define(noProviderName, buildClassWithBrokenMethod(noProviderName, "java/lang/Object", false, false));
        expectLinkageErrorOnGetMethod(noProvider, "visitFormedStructure", BiConsumer.class);

        var absent = HologramSafeReflection
            .findPublicVirtual(noProvider, "visitFormedStructure", NBTTagCompound.class, BiConsumer.class);
        SimpleAssert.eq(HologramSafeReflection.LookupStatus.ABSENT, absent.status, "absent status");

        String withProviderName = "com.miaokatze.gtmb.hologram.SyntheticWithProvider";
        Class<?> withProvider = loader
            .define(withProviderName, buildClassWithBrokenMethod(withProviderName, "java/lang/Object", true, false));
        expectLinkageErrorOnGetMethod(withProvider, "visitFormedStructure", BiConsumer.class);

        var present = HologramSafeReflection
            .findPublicVirtual(withProvider, "visitFormedStructure", NBTTagCompound.class, BiConsumer.class);
        SimpleAssert
            .that(present.isPresent(), "MethodHandles must resolve valid provider despite unrelated client method");
        Object instance = withProvider.getDeclaredConstructor()
            .newInstance();
        Object result = present.handle.invoke(instance, (BiConsumer<?, ?>) null);
        SimpleAssert.that(result instanceof NBTTagCompound, "invoked provider returned NBTTagCompound");
    }

    private static void verifyInheritedVirtualOwnership(SyntheticLoader loader) throws Throwable {
        String baseInternal = PublicBase.class.getName()
            .replace('.', '/');

        String inheritedName = "com.miaokatze.gtmb.hologram.SyntheticInheritedItemBlock";
        Class<?> inherited = loader
            .define(inheritedName, buildClassWithBrokenMethod(inheritedName, baseInternal, false, false));
        expectLinkageErrorOnGetMethod(inherited, "useTarget", String.class);
        Boolean inheritsBase = HologramSafeReflection
            .publicVirtualDeclaredBy(inherited, "useTarget", PublicBase.class, boolean.class, String.class);
        SimpleAssert.eq(Boolean.TRUE, inheritsBase, "inherited method must still be recognized as owned by base");

        String overridingName = "com.miaokatze.gtmb.hologram.SyntheticOverridingItemBlock";
        Class<?> overriding = loader
            .define(overridingName, buildClassWithBrokenMethod(overridingName, baseInternal, false, true));
        expectLinkageErrorOnGetMethod(overriding, "useTarget", String.class);
        Boolean overridesBase = HologramSafeReflection
            .publicVirtualDeclaredBy(overriding, "useTarget", PublicBase.class, boolean.class, String.class);
        SimpleAssert.eq(Boolean.FALSE, overridesBase, "overridden method must not be treated as owned by base");

        Boolean missingAlias = HologramSafeReflection.publicVirtualDeclaredBy(
            inherited,
            "func_77648_a_nonexistent",
            PublicBase.class,
            boolean.class,
            String.class);
        SimpleAssert.eq(null, missingAlias, "missing alias must return null");
    }

    private static void verifyInterfaceDefaultOwnership(SyntheticLoader loader) {
        Boolean inheritsDefault = HologramSafeReflection.publicVirtualDeclaredBy(
            InheritedCursorImpl.class,
            "iterateTarget",
            DefaultCursorInterface.class,
            boolean.class,
            String.class);
        SimpleAssert
            .eq(Boolean.TRUE, inheritsDefault, "inherited interface default method must resolve to interface owner");

        Boolean overridesDefault = HologramSafeReflection.publicVirtualDeclaredBy(
            OverridingCursorImpl.class,
            "iterateTarget",
            DefaultCursorInterface.class,
            boolean.class,
            String.class);
        SimpleAssert.eq(Boolean.FALSE, overridesDefault, "overridden interface default method must return false");

        String brokenImplName = "com.miaokatze.gtmb.hologram.SyntheticBrokenInterfaceImpl";
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(
            Opcodes.V1_8,
            Opcodes.ACC_PUBLIC,
            brokenImplName.replace('.', '/'),
            null,
            "java/lang/Object",
            new String[] { DefaultCursorInterface.class.getName()
                .replace('.', '/') });
        emitDefaultCtor(cw, "java/lang/Object");
        MethodVisitor broken = cw
            .visitMethod(Opcodes.ACC_PUBLIC, "renderBroken", "(" + MISSING_DESC + ")V", null, null);
        broken.visitCode();
        broken.visitInsn(Opcodes.RETURN);
        broken.visitMaxs(0, 2);
        broken.visitEnd();
        cw.visitEnd();
        Class<?> brokenImpl = loader.define(brokenImplName, cw.toByteArray());
        Boolean brokenResult = HologramSafeReflection.publicVirtualDeclaredBy(
            brokenImpl,
            "iterateTarget",
            DefaultCursorInterface.class,
            boolean.class,
            String.class);
        SimpleAssert.eq(Boolean.FALSE, brokenResult, "interface default lookup with LinkageError must fail closed");
    }

    private static void verifySafeEnclosingMethod(SyntheticLoader loader) {
        String hostName = "com.miaokatze.gtmb.hologram.SyntheticEnclosingHost";
        String hostInternal = hostName.replace('.', '/');
        loader.define(hostName, buildClassWithBrokenMethod(hostName, "java/lang/Object", false, false));

        String innerName = "com.miaokatze.gtmb.hologram.SyntheticEnclosingHost$1";
        ClassWriter cw = new ClassWriter(0);
        cw.visit(
            Opcodes.V1_8,
            Opcodes.ACC_PUBLIC | Opcodes.ACC_FINAL,
            innerName.replace('.', '/'),
            null,
            "java/lang/Object",
            null);
        cw.visitOuterClass(hostInternal, "enclosingFactory", "()V");
        emitDefaultCtor(cw, "java/lang/Object");
        cw.visitEnd();
        Class<?> inner = loader.define(innerName, cw.toByteArray());

        SimpleAssert.eq(
            null,
            HologramSafeReflection.safeEnclosingMethod(inner),
            "safeEnclosingMethod must not throw LinkageError when host declares client-only method");
    }

    private static void verifySafeDeclaredFields(SyntheticLoader loader) {
        String fieldHolderName = "com.miaokatze.gtmb.hologram.SyntheticBrokenFieldHolder";
        ClassWriter cw = new ClassWriter(0);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, fieldHolderName.replace('.', '/'), null, "java/lang/Object", null);
        cw.visitField(Opcodes.ACC_PUBLIC, "clientOnlyField", MISSING_DESC, null, null)
            .visitEnd();
        emitDefaultCtor(cw, "java/lang/Object");
        cw.visitEnd();
        Class<?> holder = loader.define(fieldHolderName, cw.toByteArray());

        SimpleAssert.eq(
            0,
            HologramSafeReflection.safeDeclaredFields(holder).length,
            "safeDeclaredFields must return empty array when a field references a stripped client type");
    }

    private static void expectLinkageErrorOnGetMethod(Class<?> type, String name, Class<?>... params) {
        try {
            type.getMethod(name, params);
            throw new AssertionError("Expected LinkageError from Class.getMethod on " + type.getName());
        } catch (NoSuchMethodException unexpected) {
            throw new AssertionError(
                "Expected LinkageError, got NoSuchMethodException on " + type.getName(),
                unexpected);
        } catch (LinkageError expected) {
            // Reproduces dedicated-server SideTransformer failure.
        }
    }

    static byte[] buildClassWithBrokenMethod(String dotName, String superInternal, boolean addProvider,
        boolean overrideUseTarget) {
        String internal = dotName.replace('.', '/');
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES);
        cw.visit(Opcodes.V1_8, Opcodes.ACC_PUBLIC, internal, null, superInternal, null);
        emitDefaultCtor(cw, superInternal);

        // Unrelated method referencing a stripped client-only class (e.g. RenderBlocks / IIconRegister).
        MethodVisitor broken = cw
            .visitMethod(Opcodes.ACC_PUBLIC, "renderBroken", "(" + MISSING_DESC + ")V", null, null);
        broken.visitCode();
        broken.visitInsn(Opcodes.RETURN);
        broken.visitMaxs(0, 2);
        broken.visitEnd();

        if (addProvider) {
            MethodVisitor provider = cw.visitMethod(
                Opcodes.ACC_PUBLIC,
                "visitFormedStructure",
                "(Ljava/util/function/BiConsumer;)Lnet/minecraft/nbt/NBTTagCompound;",
                null,
                null);
            provider.visitCode();
            provider.visitTypeInsn(Opcodes.NEW, "net/minecraft/nbt/NBTTagCompound");
            provider.visitInsn(Opcodes.DUP);
            provider.visitMethodInsn(Opcodes.INVOKESPECIAL, "net/minecraft/nbt/NBTTagCompound", "<init>", "()V", false);
            provider.visitInsn(Opcodes.ARETURN);
            provider.visitMaxs(2, 2);
            provider.visitEnd();
        }

        if (overrideUseTarget) {
            MethodVisitor override = cw
                .visitMethod(Opcodes.ACC_PUBLIC, "useTarget", "(Ljava/lang/String;)Z", null, null);
            override.visitCode();
            override.visitInsn(Opcodes.ICONST_0);
            override.visitInsn(Opcodes.IRETURN);
            override.visitMaxs(1, 2);
            override.visitEnd();
        }

        cw.visitEnd();
        return cw.toByteArray();
    }

    private static void emitDefaultCtor(ClassWriter cw, String superInternal) {
        MethodVisitor ctor = cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null);
        ctor.visitCode();
        ctor.visitVarInsn(Opcodes.ALOAD, 0);
        ctor.visitMethodInsn(Opcodes.INVOKESPECIAL, superInternal, "<init>", "()V", false);
        ctor.visitInsn(Opcodes.RETURN);
        ctor.visitMaxs(1, 1);
        ctor.visitEnd();
    }

    static final class SyntheticLoader extends ClassLoader {

        private final Map<String, Class<?>> defined = new HashMap<>();

        SyntheticLoader(ClassLoader parent) {
            super(parent);
        }

        Class<?> define(String name, byte[] bytes) {
            Class<?> type = defineClass(name, bytes, 0, bytes.length);
            defined.put(name, type);
            return type;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (MISSING_DOT.equals(name)) {
                throw new NoClassDefFoundError("Attempted to load class " + name + " for invalid side SERVER");
            }
            Class<?> existing = defined.get(name);
            if (existing != null) return existing;
            return super.loadClass(name, resolve);
        }
    }
}
