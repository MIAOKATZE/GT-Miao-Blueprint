// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.function.BiConsumer;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;
import net.minecraft.nbt.NBTTagCompound;

/** Each generated level has a stripped side-only descriptor as well as optional ordinary overrides. */
class BlueprintIsolationPropertyTest {

    @Property(tries = 128)
    void lookupDoesNotEnumerateUnrelatedClientMethods(
        @ForAll @Size(min = 1, max = 6) List<@IntRange(min = 0, max = 3) Integer> chain) throws Throwable {
        var loader = new HologramSafeReflectionRegression.SyntheticLoader(getClass().getClassLoader());
        Class<?> original = HologramSafeReflectionRegression.PublicBase.class;
        Class<?> current = original, owner = original;
        boolean provider = false;
        int depth = 0;
        for (int flags : chain) {
            String name = "com.miaokatze.gtmb.hologram.DedicatedBound" + depth++;
            current = loader.define(
                name,
                HologramSafeReflectionRegression.buildClassWithBrokenMethod(
                    name,
                    current.getName()
                        .replace('.', '/'),
                    (flags & 1) != 0,
                    (flags & 2) != 0));
            if ((flags & 2) != 0) owner = current;
            provider |= (flags & 1) != 0;
            assertThrows(LinkageError.class, current::getDeclaredMethods);
            var method = HologramSafeReflection.findPublicVirtual(current, "useTarget", boolean.class, String.class);
            assertTrue(method.isPresent());
            Object receiver = current.getConstructor()
                .newInstance();
            assertEquals(owner == original, method.handle.invoke(receiver, "key"));
            assertEquals(
                Boolean.TRUE,
                HologramSafeReflection
                    .publicVirtualDeclaredBy(current, "useTarget", owner, boolean.class, String.class));
            var found = HologramSafeReflection
                .findPublicVirtual(current, "visitFormedStructure", NBTTagCompound.class, BiConsumer.class);
            assertEquals(provider, found.isPresent());
            assertFalse(found.isLinkageFailed());
            if (provider) assertTrue(found.handle.invoke(receiver, (BiConsumer<?, ?>) null) instanceof NBTTagCompound);
        }
    }
}
