// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;

import net.minecraft.item.ItemStack;

import com.gtnewhorizon.structurelib.structure.IStructureElement;

/**
 * Extension point for declaration-only adapters. Adapters must read immutable declaration data and return an
 * equivalent StructureLib declaration. They must never invoke check, adders, pass/fail callbacks, placement,
 * arbitrary deferred factories, or mutate a controller/world. Registration alone grants no placement authority:
 * the returned declaration still passes through the usual candidate and shared-cell intersection rules.
 */
public final class HologramDeclarationAdapters {

    private static final Map<IStructureElement<?>, Declaration> DECLARATIONS = new WeakHashMap<>();
    private static final Map<IStructureElement<?>, Declaration> RESOLVED = new WeakHashMap<>();
    private static final Map<IStructureElement<?>, Long> VERSIONS = new WeakHashMap<>();
    private static final Map<Class<?>, Function<IStructureElement<?>, Declaration>> READERS = new ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicLong GENERATION = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong READER_GENERATION = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong MODIFICATIONS = new java.util.concurrent.atomic.AtomicLong();
    private static final ThreadLocal<Scope> OBSERVING = new ThreadLocal<>();

    private HologramDeclarationAdapters() {}

    /** A backing declaration and an optional reviewed, context-free trigger projection. */
    public static final class Declaration {

        private final Supplier<IStructureElement<?>> source;
        private final Function<ItemStack, ItemStack> signal;
        /** Whether the backing can establish placement/material-channel facts, beyond an advisory preview. */
        final boolean backingAuthority;
        final boolean previewMaterialOptions;
        private IStructureElement<?> backing;

        public Declaration(IStructureElement<?> backing) {
            this(() -> backing, null);
        }

        public Declaration(Supplier<IStructureElement<?>> source, Function<ItemStack, ItemStack> signal) {
            this(source, signal, true);
        }

        Declaration(Supplier<IStructureElement<?>> source, Function<ItemStack, ItemStack> signal,
            boolean backingAuthority) {
            this(source, signal, backingAuthority, false);
        }

        Declaration(Supplier<IStructureElement<?>> source, Function<ItemStack, ItemStack> signal,
            boolean backingAuthority, boolean previewMaterialOptions) {
            if (source == null) throw new IllegalArgumentException("Missing declaration reader");
            this.source = source;
            this.signal = signal;
            this.backingAuthority = backingAuthority;
            this.previewMaterialOptions = previewMaterialOptions;
        }

        synchronized IStructureElement<?> backing() {
            if (backing == null) backing = source.get();
            return backing;
        }

        ItemStack trigger(ItemStack original) {
            // An adapter never receives the machine's mutable trigger instance.
            return signal == null || original == null ? original : signal.apply(original.copy());
        }
    }

    /** Register a declaration produced by a reviewed factory, without evaluating that factory's callbacks. */
    public static void register(IStructureElement<?> element, Declaration declaration) {
        if (element == null || declaration == null) throw new IllegalArgumentException("Missing declaration");
        synchronized (DECLARATIONS) {
            if (DECLARATIONS.containsKey(element)) GENERATION.incrementAndGet();
            DECLARATIONS.put(element, declaration);
            RESOLVED.remove(element);
            VERSIONS.put(element, MODIFICATIONS.incrementAndGet());
        }
    }

    /**
     * Register an adapter for an exact wrapper class. Subclasses are deliberately excluded: they may change
     * structural acceptance or carry private NBT requirements. The reader must obey this class's read-only contract.
     */
    public static <E extends IStructureElement<?>> void registerReader(Class<E> type, Function<E, Declaration> reader) {
        if (type == null || reader == null) throw new IllegalArgumentException("Missing declaration reader");
        synchronized (DECLARATIONS) {
            READERS.put(type, element -> reader.apply(type.cast(element)));
            RESOLVED.clear();
            READER_GENERATION.incrementAndGet();
            GENERATION.incrementAndGet();
        }
    }

    /** Scoped exact-class reader for the public API. Removal invalidates all derived declaration caches. */
    public static <E extends IStructureElement<?>> AutoCloseable registerScopedReader(Class<E> type,
        Function<E, Declaration> reader) {
        if (type == null || reader == null) throw new IllegalArgumentException("Missing declaration reader");
        Function<IStructureElement<?>, Declaration> bridge = element -> reader.apply(type.cast(element));
        synchronized (DECLARATIONS) {
            if (READERS.putIfAbsent(type, bridge) != null)
                throw new IllegalArgumentException("Reader already registered");
            RESOLVED.clear();
            READER_GENERATION.incrementAndGet();
            GENERATION.incrementAndGet();
        }
        return () -> {
            synchronized (DECLARATIONS) {
                if (READERS.remove(type, bridge)) {
                    RESOLVED.clear();
                    READER_GENERATION.incrementAndGet();
                    GENERATION.incrementAndGet();
                }
            }
        };
    }

    static long generation() {
        return GENERATION.get();
    }

    /** Unlike the interpretation cache generation, includes first-time element registrations. */
    static long admissionGeneration() {
        return MODIFICATIONS.get() + READER_GENERATION.get();
    }

    /** Reader lifecycle is global; element registrations only expire interpretations that actually read that key. */
    static final class Bindings {

        private final long readers = READER_GENERATION.get();
        private final Map<IStructureElement<?>, Long> elements = new WeakHashMap<>();
        private long checked = MODIFICATIONS.get();
        private boolean changed;

        String validityFailure() {
            return validityFailure(true);
        }

        String validityFailure(boolean refresh) {
            if (changed || readers != READER_GENERATION.get()) return "SOURCE_DECLARATIONS_CHANGED";
            long current = MODIFICATIONS.get();
            if (checked == current) return null;
            if (!refresh) return "SOURCE_DECLARATIONS_CHANGED";
            synchronized (DECLARATIONS) {
                for (Map.Entry<IStructureElement<?>, Long> entry : elements.entrySet()) if (entry.getValue()
                    .longValue() != VERSIONS.getOrDefault(entry.getKey(), 0L)) {
                        changed = true;
                        return "SOURCE_DECLARATIONS_CHANGED";
                    }
                checked = current;
            }
            return null;
        }

        private void read(IStructureElement<?> element, long version) {
            Long previous = elements.putIfAbsent(element, version);
            if (previous != null && previous.longValue() != version) changed = true;
        }

        void inherit(Bindings from) {
            from.elements.forEach(this::read);
            if (from.validityFailure() != null) changed = true;
        }

        void replay() {
            for (Scope scope = OBSERVING.get(); scope != null; scope = scope.previous) {
                if (scope.bindings == this) continue;
                scope.bindings.inherit(this);
            }
        }
    }

    static Scope observe(Bindings bindings) {
        Scope scope = new Scope(bindings, OBSERVING.get());
        OBSERVING.set(scope);
        return scope;
    }

    static final class Scope implements AutoCloseable {

        private final Bindings bindings;
        private final Scope previous;

        private Scope(Bindings bindings, Scope previous) {
            this.bindings = bindings;
            this.previous = previous;
        }

        @Override
        public void close() {
            if (previous == null) OBSERVING.remove();
            else OBSERVING.set(previous);
        }
    }

    static Declaration declaration(IStructureElement<?> element) {
        if (element == null) return null;
        synchronized (DECLARATIONS) {
            long version = VERSIONS.getOrDefault(element, 0L);
            for (Scope scope = OBSERVING.get(); scope != null; scope = scope.previous)
                scope.bindings.read(element, version);
            Declaration known = DECLARATIONS.get(element);
            if (known != null) return known;
            known = RESOLVED.get(element);
            if (known != null) return known;
            Function<IStructureElement<?>, Declaration> reader = READERS.get(element.getClass());
            if (reader == null) return null;
            known = reader.apply(element);
            if (known != null) RESOLVED.put(element, known);
            return known;
        }
    }
}
