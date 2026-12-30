// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.function.BiConsumer;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;
import net.minecraft.nbt.NBTTagCompound;

/** Optional integration contracts must hold without a live client or a registered quantum network. */
class BlueprintIsolationPropertyTest {

    @Property(tries = 396)
    void quantumAttributionRequiresTypedBoundedText(@ForAll @IntRange(min = 0, max = 65) int length,
        @ForAll @IntRange(min = 0, max = 5) int variant) {
        NBTTagCompound raw = new NBTTagCompound();
        String id = "cdf90139-63c0-4e89-905e-20833e0683a2";
        String name = String.join("", java.util.Collections.nCopies(length, "猫"));
        if (variant == 1) {
            raw.setInteger("placerName", length);
            raw.setTag("placerUUID", new NBTTagCompound());
        } else if (variant >= 2) {
            raw.setString("placerName", variant == 4 ? name + (char) 127 : variant == 5 ? name + (char) 31 : name);
            raw.setString(
                "placerUUID",
                variant == 2 ? ""
                    : variant == 3 ? id : variant == 4 ? id.toUpperCase(java.util.Locale.ROOT) : "0-0-0-0-0");
        }
        NBTTagCompound before = (NBTTagCompound) raw.copy();
        boolean ordinary = variant == 2 || variant == 3;
        assertEquals(ordinary && length <= 64, HologramNetworkBindings.validOwnerField(raw, "placerName", false));
        assertEquals(ordinary, HologramNetworkBindings.validOwnerField(raw, "placerUUID", true));
        assertEquals(before, raw);
    }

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
