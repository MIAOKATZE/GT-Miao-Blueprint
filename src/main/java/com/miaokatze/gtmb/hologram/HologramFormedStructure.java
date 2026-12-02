// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.BiConsumer;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.ChunkCoordinates;

import com.github.bsideup.jabel.Desugar;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;

import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.api.metatileentity.implementations.MTEHatch;
import gregtech.common.tileentities.machines.multi.MTEAbstractMultiFurnace;
import it.unimi.dsi.fastutil.ints.IntArrayList;

/** Native formation evidence. Ordinary checks remember piece names and anchors only. */
public final class HologramFormedStructure {

    // Five ints per port leave room for the other fields in the 1 MiB observation packet.
    private static final int MAX_DISPLAYED_HATCHES = 32768;

    static final String WAITING = "请等机器完成结构检查，再试一次。";
    static final String UNAVAILABLE = "无法确认这台机器的部件范围。";

    private static final ClassValue<java.util.Optional<Method>> PROVIDER = new ClassValue<>() {

        @Override
        protected java.util.Optional<Method> computeValue(Class<?> type) {
            try {
                Method method = type.getMethod("visitFormedStructure", BiConsumer.class);
                return method.getReturnType() == NBTTagCompound.class
                    && !java.lang.reflect.Modifier.isStatic(method.getModifiers()) ? java.util.Optional.of(method)
                        : java.util.Optional.empty();
            } catch (NoSuchMethodException absent) {
                return java.util.Optional.empty();
            }
        }
    };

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
    record Piece(String name, int a, int b, int c) {

        boolean matches(String name, int a, int b, int c) {
            return this.a == a && this.b == b && this.c == c && this.name.equals(name);
        }
    }

    @Desugar
    record Layout(IStructureDefinition<?> definition, ExtendedFacing facing, Proof proof, List<Piece> pieces) {

        boolean current(MTEEnhancedMultiBlockBase<?> machine) throws IOException {
            if (!machine.mMachine || machine.mStructureChanged
                || machine.getExtendedFacing() != facing
                || machine.getStructureDefinition() != definition) return false;
            if (proof != null) return proof.sameFormation(HologramFormedStructure.current(machine));
            var tracker = tracker(machine);
            return tracker != null && tracker.pieces(facing) == pieces;
        }
    }

    /** Attached to the native machine instance so unloaded machines retain no external references. */
    public interface Tracked {

        Tracker gtmbFormationTracker();
    }

    public static final class Tracker {

        private List<Piece> recorded;
        private LinkedHashSet<Piece> changed;
        private ExtendedFacing facing;
        private int matched;
        private boolean active, overflow;

        public void begin() {
            active = true;
            overflow = false;
            matched = 0;
            changed = null;
        }

        public void checked(String name, int a, int b, int c) {
            if (!active || overflow) return;
            if (name == null || name.isEmpty() || name.length() > 256) {
                overflow = true;
                return;
            }
            if (changed == null && recorded != null) {
                if (matched > 0 && recorded.get(matched - 1)
                    .matches(name, a, b, c)) return;
                if (matched < recorded.size() && recorded.get(matched)
                    .matches(name, a, b, c)) {
                    matched++;
                    return;
                }
            }
            if (changed == null) {
                changed = new LinkedHashSet<>();
                if (matched > 0) changed.addAll(recorded.subList(0, matched));
            }
            changed.add(new Piece(name, a, b, c));
            overflow = changed.size() > 4096;
        }

        public void finish(boolean formed, ExtendedFacing facing) {
            if (!active) return;
            if (!formed || overflow || changed == null && matched == 0) recorded = null;
            else if (changed != null) {
                var pieces = new ArrayList<>(changed);
                if (this.facing != facing || !pieces.equals(recorded)) recorded = Collections.unmodifiableList(pieces);
            } else if (matched != recorded.size() || this.facing != facing) {
                recorded = Collections.unmodifiableList(new ArrayList<>(recorded.subList(0, matched)));
            }
            this.facing = facing;
            active = false;
            changed = null;
        }

        List<Piece> pieces(ExtendedFacing orientation) {
            return !active && orientation == facing ? recorded : null;
        }

        boolean checked() {
            return !active && facing != null;
        }

        boolean checked(ExtendedFacing orientation) {
            return checked() && orientation == facing;
        }
    }

    private HologramFormedStructure() {}

    static boolean supported(MTEEnhancedMultiBlockBase<?> machine) {
        return PROVIDER.get(machine.getClass())
            .isPresent();
    }

    public static boolean tracksNativeChecks(MTEEnhancedMultiBlockBase<?> machine) {
        return !supported(machine);
    }

    static Proof current(MTEEnhancedMultiBlockBase<?> machine) throws IOException {
        return read(machine, null);
    }

    /** The native furnace base already keeps the accepted coil tier on the controller. */
    static int coilSetting(MTEEnhancedMultiBlockBase<?> machine) {
        if (!machine.mMachine || !(machine instanceof MTEAbstractMultiFurnace<?>furnace)) return 0;
        var level = furnace.getCoilLevel();
        return level == null || level.getTier() < 0 ? 0 : level.getTier() + 1;
    }

    private static Tracker tracker(MTEEnhancedMultiBlockBase<?> machine) {
        return machine instanceof Tracked tracked ? tracked.gtmbFormationTracker() : null;
    }

    /** GT already binds these hatch objects when the machine forms. Opening the workbench reads no world blocks. */
    static void registeredHatches(MTEEnhancedMultiBlockBase<?> machine, BaseMetaTileEntity controller,
        NBTTagCompound settings) {
        var groups = Arrays.<List<?>>asList(
            machine.mInputBusses,
            machine.mOutputBusses,
            machine.mInputHatches,
            machine.mOutputHatches,
            machine.mEnergyHatches,
            machine.mDynamoHatches,
            machine.mMaintenanceHatches,
            machine.mMufflerHatches,
            machine.mDualInputHatches,
            machine.getExoticEnergyHatches(),
            machine.getExoticDynamoHatches(),
            machine.getCryotheumHatches(),
            machine.getPyrotheumHatches());
        var packed = new IntArrayList();
        var seen = Collections.newSetFromMap(new IdentityHashMap<BaseMetaTileEntity, Boolean>());
        for (var group : groups) {
            if (group == null) continue;
            for (Object entry : group) {
                if (!(entry instanceof MTEHatch hatch)
                    || !(hatch.getBaseMetaTileEntity() instanceof BaseMetaTileEntity tile)
                    || tile.isInvalid()
                    || tile.getWorldObj() != controller.getWorldObj()
                    || tile.getMetaTileEntity() != hatch
                    || !seen.add(tile)) continue;
                int id = tile.getMetaTileID(), front = HologramBlockIdentity.front(tile);
                if (id <= 0 || front < 0) continue;
                if (packed.size() >= 5 * MAX_DISPLAYED_HATCHES) {
                    settings.setBoolean("formedHatchesIncomplete", true);
                    break;
                }
                packed.add(tile.xCoord - controller.xCoord);
                packed.add(tile.yCoord - controller.yCoord);
                packed.add(tile.zCoord - controller.zCoord);
                packed.add(id);
                packed.add(front);
            }
        }
        if (!packed.isEmpty()) settings.setIntArray(HologramStockNativeWire.FORMED_HATCHES, packed.toIntArray());
    }

    static String actionReason(MTEEnhancedMultiBlockBase<?> machine) {
        if (supported(machine)) return WAITING;
        var tracker = tracker(machine);
        var facing = machine.getExtendedFacing();
        if (tracker == null || !tracker.checked(facing) || machine.mStructureChanged) return WAITING;
        return tracker.pieces(facing) == null ? UNAVAILABLE : "";
    }

    static Layout layout(MTEEnhancedMultiBlockBase<?> machine) throws IOException {
        if (!machine.mMachine) throw new IOException("机器还没成型。请先补齐结构，再试一次。");
        if (machine.mStructureChanged) throw new IOException(WAITING);
        var definition = machine.getStructureDefinition();
        var facing = machine.getExtendedFacing();
        if (definition == null || !HologramStructureCursor.supports(definition)) throw new IOException(UNAVAILABLE);
        if (supported(machine)) {
            var pieces = new LinkedHashSet<Piece>();
            try {
                Proof proof = read(machine, (name, origin) -> {
                    if (name == null || name.isEmpty()
                        || name.length() > 256
                        || origin == null
                        || pieces.size() >= 4096) throw new IllegalArgumentException("Invalid native structure piece");
                    pieces.add(new Piece(name, origin.posX, origin.posY, origin.posZ));
                });
                if (!pieces.isEmpty())
                    return new Layout(definition, facing, proof, Collections.unmodifiableList(new ArrayList<>(pieces)));
            } catch (IOException unavailable) {
                throw new IOException(WAITING, unavailable);
            }
            throw new IOException(UNAVAILABLE);
        }
        var tracker = tracker(machine);
        var pieces = tracker == null ? null : tracker.pieces(facing);
        if (pieces == null) throw new IOException(tracker != null && tracker.checked(facing) ? UNAVAILABLE : WAITING);
        return new Layout(definition, facing, null, pieces);
    }

    private static Proof read(MTEEnhancedMultiBlockBase<?> machine, BiConsumer<String, ChunkCoordinates> visitor)
        throws IOException {
        var method = PROVIDER.get(machine.getClass())
            .orElseThrow(() -> new IOException("NATIVE_SITE_FORMATION_UNAVAILABLE"));
        Object received;
        try {
            received = method.invoke(machine, (Object) visitor);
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
