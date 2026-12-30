// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;

import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.IStructureElementChain;
import com.gtnewhorizon.structurelib.structure.StructureUtility;
import com.miaokatze.gtmb.api.Declarations;

import gregtech.api.util.HatchElementBuilder;

/** Bounded inspection of reviewed StructureLib/GT wrappers; never invokes element check or machine callbacks. */
final class HologramElementCatalog {

    private HologramElementCatalog() {}

    /** Only the actual air declaration through authoritative transparent wrappers proves required empty space. */
    static boolean nativeAir(IStructureElement<?> element) {
        return nativeAir(element, null);
    }

    static final class AirStability {

        boolean reusable = true;
    }

    static boolean nativeAir(IStructureElement<?> element, AirStability stability) {
        IdentityHashMap<IStructureElement<?>, Boolean> seen = new IdentityHashMap<>();
        for (int depth = 0; element != null && depth <= 12; depth++) {
            if (seen.put(element, Boolean.TRUE) != null) return false;
            if (element == StructureUtility.isAir()) return true;
            try {
                HologramDeclarationAdapters.Declaration declaration = HologramDeclarationAdapters.declaration(element);
                if (stability != null && (declaration != null || HologramDeclarationWrappers.isLazy(element)
                    || element instanceof gregtech.api.util.GTStructureUtility.ProxyStructureElement<?, ?>))
                    stability.reusable = false;
                if (declaration != null && !declaration.backingAuthority) return false;
                element = HologramDeclarationWrappers.backing(element);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError invalid) {
                if (stability != null) stability.reusable = false;
                return false;
            }
        }
        return false;
    }

    /** A pure contract can be inherited only through an explicitly transparent declaration wrapper. */
    static Declarations.PureElement<?> pure(IStructureElement<?> element) {
        IdentityHashMap<IStructureElement<?>, Boolean> seen = new IdentityHashMap<>();
        for (int depth = 0; element != null && depth <= 12; depth++) {
            if (seen.put(element, Boolean.TRUE) != null) return null;
            if (element instanceof Declarations.PureElement) return (Declarations.PureElement<?>) element;
            try {
                HologramDeclarationAdapters.Declaration declaration = HologramDeclarationAdapters.declaration(element);
                if (declaration != null && !declaration.backingAuthority) return null;
                element = HologramDeclarationWrappers.backing(element);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError invalid) {
                return null;
            }
        }
        return null;
    }

    static String hatchRole(IStructureElement<?> element) {
        for (IStructureElement<?> part : parts(element)) {
            Declarations.PureElement<?> declaration = pure(part);
            if (declaration != null) return declaration.role();
            Method method = HologramDeclarationWrappers.factory(part.getClass());
            if (method != null && method.getDeclaringClass() == HatchElementBuilder.class
                && "build".equals(method.getName())) return "hatch";
        }
        return "block";
    }

    static List<IStructureElement<?>> parts(IStructureElement<?> root) {
        return parts(root, true);
    }

    /** Material-channel facts may omit advisory backing edges while retaining the native chain's own children. */
    static List<IStructureElement<?>> parts(IStructureElement<?> root, boolean includeAdvisoryBacking) {
        List<IStructureElement<?>> result = new ArrayList<>();
        visit(root, 0, new IdentityHashMap<>(), result, includeAdvisoryBacking);
        return result;
    }

    private static void visit(IStructureElement<?> element, int depth, IdentityHashMap<Object, Boolean> seen,
        List<IStructureElement<?>> result, boolean includeAdvisoryBacking) {
        if (element == null || depth > 12 || seen.size() >= 128 || seen.put(element, Boolean.TRUE) != null) return;
        result.add(element);
        try {
            HologramDeclarationAdapters.Declaration projection = includeAdvisoryBacking ? null
                : HologramDeclarationAdapters.declaration(element);
            if (includeAdvisoryBacking || projection == null || projection.backingAuthority) {
                visit(HologramDeclarationWrappers.backing(element), depth + 1, seen, result, includeAdvisoryBacking);
                visit(
                    HologramDeclarationWrappers.alternativesBacking(element),
                    depth + 1,
                    seen,
                    result,
                    includeAdvisoryBacking);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ignored) {}
        if (element instanceof IStructureElementChain) {
            IStructureElement<?>[] children = ((IStructureElementChain<?>) element).fallbacks();
            if (children != null && children.length <= 64) for (IStructureElement<?> child : children)
                visit(child, depth + 1, seen, result, includeAdvisoryBacking);
        }
    }
}
