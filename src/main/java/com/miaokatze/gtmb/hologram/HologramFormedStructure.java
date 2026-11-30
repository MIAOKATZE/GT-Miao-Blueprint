// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.BiConsumer;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ChunkCoordinates;

import com.github.bsideup.jabel.Desugar;

import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;

/** Optional machine-owned formation result, using StructureLib's own piece names and A/B/C anchors. */
final class HologramFormedStructure {

    private static final ClassValue<java.util.Optional<Method>> PROVIDER = new ClassValue<>() {

        @Override
        protected java.util.Optional<Method> computeValue(Class<?> type) {
            try {
                return java.util.Optional.of(type.getMethod("visitFormedStructure", BiConsumer.class));
            } catch (NoSuchMethodException absent) {
                return java.util.Optional.empty();
            }
        }
    };

    private static final ClassValue<java.util.Optional<Method>> STATE = new ClassValue<>() {

        @Override
        protected java.util.Optional<Method> computeValue(Class<?> type) {
            try {
                Method method = type.getMethod("getFormedStructureState");
                return method.getReturnType() == long.class
                    && !java.lang.reflect.Modifier.isStatic(method.getModifiers()) ? java.util.Optional.of(method)
                        : java.util.Optional.empty();
            } catch (NoSuchMethodException absent) {
                return java.util.Optional.empty();
            }
        }
    };

    @Desugar
    record Piece(String name, int a, int b, int c) {}

    @Desugar
    record Proof(int main, NBTTagCompound channels, long revision, int portCount, boolean configurationExact,
        NBTTagCompound requiredChannels, int members) {

        boolean sameFormation(Proof other) {
            return revision == other.revision && main == other.main
                && channels.equals(other.channels)
                && portCount == other.portCount
                && configurationExact == other.configurationExact
                && requiredChannels.equals(other.requiredChannels);
        }
    }

    @Desugar
    record Layout(Proof proof, List<Piece> pieces) {}

    private HologramFormedStructure() {}

    static boolean supported(MTEEnhancedMultiBlockBase<?> machine) {
        return PROVIDER.get(machine.getClass())
            .isPresent();
    }

    /** A native readiness hint can schedule an observation but supplies no structure or authorization. */
    static long state(MTEEnhancedMultiBlockBase<?> machine) {
        try {
            var method = STATE.get(machine.getClass());
            return method.isPresent() && supported(machine) ? (long) method.get()
                .invoke(machine) : 0;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError invalid) {
            return 0;
        }
    }

    static Layout layout(MTEEnhancedMultiBlockBase<?> machine) throws IOException {
        var pieces = new LinkedHashSet<Piece>();
        Proof proof = read(machine, (name, origin) -> {
            if (name == null || name.isEmpty()
                || name.length() > 256
                || origin == null
                || pieces.size() >= HologramBlueprintLimits.MAX_CELLS
                || !pieces.add(new Piece(name, origin.posX, origin.posY, origin.posZ)))
                throw new IllegalArgumentException("NATIVE_SITE_FORMATION_INVALID_PIECE");
        });
        if (pieces.isEmpty()) throw new IOException("NATIVE_SITE_FORMATION_EMPTY");
        return new Layout(proof, new ArrayList<>(pieces));
    }

    static Proof current(MTEEnhancedMultiBlockBase<?> machine) throws IOException {
        return read(machine, null);
    }

    private static Proof read(MTEEnhancedMultiBlockBase<?> machine, BiConsumer<String, ChunkCoordinates> visitor)
        throws IOException {
        var method = PROVIDER.get(machine.getClass())
            .orElseThrow(() -> new IOException("NATIVE_SITE_FORMATION_UNAVAILABLE"));
        if (method.getReturnType() != NBTTagCompound.class
            || java.lang.reflect.Modifier.isStatic(method.getModifiers()))
            throw new IOException("NATIVE_SITE_FORMATION_INVALID_PROVIDER");
        Object received;
        try {
            received = method.invoke(machine, visitor);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            throw new IOException("NATIVE_SITE_FORMATION_PROVIDER_FAILED", failure);
        }
        if (!(received instanceof NBTTagCompound result)) throw new IOException("NATIVE_SITE_FORMATION_UNAVAILABLE");
        var channels = result.getCompoundTag("channels");
        if (!result.hasKey("main", 3) || !result.hasKey("channels", 10)
            || !result.hasKey("revision", 4)
            || result.getLong("revision") <= 0
            || result.getInteger("main") < 1
            || result.getInteger("main") > 64
            || !HologramSessionPolicy.validChannels(channels))
            throw new IOException("NATIVE_SITE_FORMATION_INVALID_PROOF");
        int ports = result.hasKey("portCount", 3) ? result.getInteger("portCount") : -1;
        int members = result.hasKey("members", 3) ? result.getInteger("members") : 0;
        if (ports < -1 || ports > 128 || !HologramBlueprintLimits.accepts(members))
            throw new IOException("NATIVE_SITE_FORMATION_INVALID_PROOF");
        return new Proof(
            result.getInteger("main"),
            (NBTTagCompound) channels.copy(),
            result.getLong("revision"),
            ports,
            !result.hasKey("configurationExact", 1) || result.getBoolean("configurationExact"),
            (NBTTagCompound) result.getCompoundTag("requiredChannels")
                .copy(),
            members);
    }
}
