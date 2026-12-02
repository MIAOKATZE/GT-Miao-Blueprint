// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.BiConsumer;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ChunkCoordinates;

import com.github.bsideup.jabel.Desugar;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Stage;

import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.api.metatileentity.implementations.MTEHatch;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.common.tileentities.machines.multi.MTEAbstractMultiFurnace;
import it.unimi.dsi.fastutil.ints.IntArrayList;

/** Native formation evidence. Ordinary checks remember piece names and anchors only. */
public final class HologramFormedStructure {

    // Five ints per port leave room for the other fields in the 1 MiB observation packet.
    private static final int MAX_DISPLAYED_HATCHES = 32768;

    static final String WAITING = "请等机器完成结构检查，再试一次。";
    static final String UNAVAILABLE = "无法确认这台机器的部件范围。";
    static final String CHANGED_FOOTPRINT = "现场结构范围已变化，请重新预览。";

    private static final ThreadLocal<DetachedCheck> DETACHED_CHECK = new ThreadLocal<>();

    @Desugar
    private record DetachedCheck(Object machine, Tracker tracker) {}

    private static final ClassValue<java.util.Optional<Method>> PROVIDER = new ClassValue<>() {

        @Override
        protected java.util.Optional<Method> computeValue(Class<?> type) {
            try {
                Method method = type.getMethod("visitFormedStructure", BiConsumer.class);
                return method.getReturnType() == NBTTagCompound.class && !Modifier.isStatic(method.getModifiers())
                    ? java.util.Optional.of(method)
                    : java.util.Optional.empty();
            } catch (NoSuchMethodException absent) {
                return java.util.Optional.empty();
            }
        }
    };

    @Desugar
    record Observation(Stage stage, NBTTagCompound settings, String reason) {}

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
        private long revision;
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
            overflow = changed.size() > HologramStockNativeWire.MAX_FORMED_PIECES;
        }

        public void finish(boolean formed, ExtendedFacing facing) {
            if (!active) return;
            var previous = recorded;
            if (!formed || overflow || changed == null && matched == 0) recorded = null;
            else if (changed != null) {
                var pieces = new ArrayList<>(changed);
                if (this.facing != facing || !pieces.equals(recorded)) recorded = Collections.unmodifiableList(pieces);
            } else if (matched != recorded.size() || this.facing != facing) {
                recorded = Collections.unmodifiableList(new ArrayList<>(recorded.subList(0, matched)));
            }
            if (recorded != null && recorded != previous) revision++;
            this.facing = facing;
            active = false;
            changed = null;
        }

        List<Piece> pieces(ExtendedFacing orientation) {
            return !active && orientation == facing ? recorded : null;
        }

        long revision(ExtendedFacing orientation) {
            return pieces(orientation) == null ? 0 : revision;
        }

        boolean checked() {
            return !active && facing != null;
        }

        boolean checked(ExtendedFacing orientation) {
            return checked() && orientation == facing;
        }
    }

    private HologramFormedStructure() {}

    /** Binds the original authority to the pieces actually accepted by this single detached check. */
    static void requireSameStockLayout(HologramProjectorSimulation detached, Layout source) throws IOException {
        if (!(detached.context instanceof MTEEnhancedMultiBlockBase<?>machine)) throw new IOException(UNAVAILABLE);
        var previous = DETACHED_CHECK.get();
        var tracker = new Tracker();
        tracker.begin();
        DETACHED_CHECK.set(new DetachedCheck(machine, tracker));
        try {
            boolean formed = detached.checkStructure();
            tracker.finish(formed, machine.getExtendedFacing());
            if (!formed) throw new IOException("现场结构未通过原生成型检查，请重新预览。");
            if (!source.pieces()
                .equals(tracker.pieces(source.facing()))) throw new IOException(CHANGED_FOOTPRINT);
        } finally {
            if (previous == null) DETACHED_CHECK.remove();
            else DETACHED_CHECK.set(previous);
        }
    }

    /** The normal GT check already has its own attached tracker. */
    public static void recordDetachedPiece(Object machine, String name, int a, int b, int c) {
        var check = DETACHED_CHECK.get();
        if (check != null && check.machine() == machine) check.tracker()
            .checked(name, a, b, c);
    }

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

    /** Observes the controller's cached native check without walking or rebuilding the installed machine. */
    static Observation observe(BaseMetaTileEntity controller, MTEEnhancedMultiBlockBase<?> machine) throws IOException {
        if (Recovery.pending(machine)) return null;
        var tracked = tracker(machine);
        if (tracked != null && tracked.active) return null;
        boolean starting = machine.getmStartUpCheck() > 0;
        boolean provider = supported(machine);
        if (machine.mStructureChanged) {
            // A native provider can also finish its own review outside GT's update timer.
            if (provider || starting || machine.mUpdated || machine.getStructureUpdateTime() > 0) return null;
            return new Observation(Stage.UNKNOWN, new NBTTagCompound(), WAITING);
        }
        var facing = machine.getExtendedFacing();
        if (!machine.mMachine) {
            if (starting && (tracked == null || !tracked.checked(facing))) return null;
            return new Observation(Stage.UNFORMED, new NBTTagCompound(), "");
        }
        if (provider) return observeProvider(controller, machine, facing);
        if (tracked == null || !tracked.checked(facing)) return starting ? null : unavailable();
        var pieces = tracked.pieces(facing);
        if (pieces == null || supportedDefinition(machine) == null) return unavailable();
        var settings = new NBTTagCompound();
        if (!announcePieces(settings, pieces, tracked.revision(facing))) return unavailable();
        return formed(controller, machine, settings, false);
    }

    private static Observation observeProvider(BaseMetaTileEntity controller, MTEEnhancedMultiBlockBase<?> machine,
        ExtendedFacing facing) {
        try {
            var proof = readAvailable(machine, null);
            if (proof == null) return null;
            var settings = new NBTTagCompound();
            settings.setInteger("main", proof.main());
            settings.setTag("channels", proof.channels());
            if (proof.configurationExact()) {
                settings.setBoolean(HologramStockNativeWire.CACHED_FORMATION_PARAMETERS, true);
                settings.setLong(HologramStockNativeWire.FORMATION_REVISION, proof.revision());
                return formed(controller, machine, settings, false);
            }
            var definition = supportedDefinition(machine);
            if (definition == null) return unavailable();
            var layout = providedLayout(machine, definition, facing);
            if (layout == null || !proof.sameFormation(layout.proof())) return null;
            if (!announcePieces(settings, layout.pieces(), proof.revision())) return unavailable();
            settings.setBoolean(HologramStockNativeWire.FORMED_READ_ONLY, true);
            return formed(controller, machine, settings, true);
        } catch (IOException unavailable) {
            return unavailable();
        }
    }

    static long revision(MTEEnhancedMultiBlockBase<?> machine, Layout layout) {
        if (layout.proof() != null) return layout.proof()
            .revision();
        var tracked = tracker(machine);
        return tracked == null ? 0 : tracked.revision(layout.facing());
    }

    private static boolean announcePieces(NBTTagCompound settings, List<Piece> pieces, long revision) {
        if (pieces.isEmpty() || pieces.size() > HologramStockNativeWire.MAX_FORMED_PIECES || revision <= 0)
            return false;
        var list = new NBTTagList();
        int bytes = 0;
        for (var piece : pieces) {
            int weight = HologramStockNativeWire.formedPieceWeight(piece.name(), piece.a(), piece.b(), piece.c());
            if (weight == 0 || (bytes += weight) > HologramStockNativeWire.FORMED_PIECE_BYTES) return false;
            var row = new NBTTagCompound();
            row.setString("name", piece.name());
            row.setInteger("a", piece.a());
            row.setInteger("b", piece.b());
            row.setInteger("c", piece.c());
            list.appendTag(row);
        }
        settings.setTag(HologramStockNativeWire.FORMED_PIECES, list);
        settings.setLong(HologramStockNativeWire.FORMATION_REVISION, revision);
        return true;
    }

    private static Observation formed(BaseMetaTileEntity controller, MTEEnhancedMultiBlockBase<?> machine,
        NBTTagCompound settings, boolean readOnly) {
        int coil = coilSetting(machine);
        if (coil > 0) settings.setInteger(HologramStockNativeWire.FORMED_COIL_SETTING, coil);
        registeredHatches(machine, controller, settings);
        settings.setBoolean(HologramStockNativeWire.FORMED_REPLACEMENT_SUPPORTED, !readOnly);
        settings.setBoolean(HologramStockNativeWire.FORMED_DEMOLITION_SUPPORTED, true);
        return new Observation(Stage.FORMED, settings, "");
    }

    private static Observation unavailable() {
        var settings = new NBTTagCompound();
        settings.setBoolean(HologramStockNativeWire.FORMED_READ_ONLY, true);
        settings.setString(HologramStockNativeWire.FORMED_ACTION_REASON, UNAVAILABLE);
        return new Observation(Stage.FORMED, settings, UNAVAILABLE);
    }

    /** Optional GTSR API. Both signals are needed because unknown loaded chunks can outlast recovery grace. */
    private static final class Recovery {

        private static final List<Method> METHODS = methods();

        private static List<Method> methods() {
            Class<?> type;
            try {
                type = Class.forName(
                    "com.miaokatze.gtsr.common.machine.recovery.GtsrStructureRecovery",
                    false,
                    HologramFormedStructure.class.getClassLoader());
            } catch (ClassNotFoundException | LinkageError absent) {
                return Collections.emptyList();
            }
            var result = new ArrayList<Method>(2);
            for (String name : new String[] { "isRecovering", "isUnknownStructurePause" }) {
                try {
                    var method = type.getMethod(name, MTEMultiBlockBase.class);
                    if (method.getReturnType() == boolean.class && Modifier.isStatic(method.getModifiers()))
                        result.add(method);
                } catch (NoSuchMethodException absent) {
                    // Older versions may expose only one of the signals.
                }
            }
            return result;
        }

        private static boolean pending(MTEMultiBlockBase machine) throws IOException {
            try {
                for (var method : METHODS) if (Boolean.TRUE.equals(method.invoke(null, machine))) return true;
                return false;
            } catch (ReflectiveOperationException | LinkageError failure) {
                throw new IOException(UNAVAILABLE, failure);
            }
        }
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

    static Layout layout(MTEEnhancedMultiBlockBase<?> machine) throws IOException {
        if (!machine.mMachine) throw new IOException("机器还没成型。请先补齐结构，再试一次。");
        if (machine.mStructureChanged) throw new IOException(WAITING);
        var definition = supportedDefinition(machine);
        var facing = machine.getExtendedFacing();
        if (definition == null) throw new IOException(UNAVAILABLE);
        if (supported(machine)) {
            Layout result;
            try {
                result = providedLayout(machine, definition, facing);
            } catch (IOException unavailable) {
                throw new IOException(WAITING, unavailable);
            }
            if (result == null) throw new IOException(WAITING);
            if (!result.pieces()
                .isEmpty()) return result;
            throw new IOException(UNAVAILABLE);
        }
        var tracker = tracker(machine);
        var pieces = tracker == null ? null : tracker.pieces(facing);
        if (pieces == null) throw new IOException(tracker != null && tracker.checked(facing) ? UNAVAILABLE : WAITING);
        return new Layout(definition, facing, null, pieces);
    }

    private static IStructureDefinition<?> supportedDefinition(MTEEnhancedMultiBlockBase<?> machine) {
        try {
            var definition = machine.getStructureDefinition();
            return definition != null && HologramStructureCursor.supports(definition) ? definition : null;
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    private static Layout providedLayout(MTEEnhancedMultiBlockBase<?> machine, IStructureDefinition<?> definition,
        ExtendedFacing facing) throws IOException {
        var pieces = new LinkedHashSet<Piece>();
        var proof = readAvailable(machine, (name, origin) -> {
            if (name == null || name.isEmpty()
                || name.length() > 256
                || origin == null
                || pieces.size() >= HologramStockNativeWire.MAX_FORMED_PIECES)
                throw new IllegalArgumentException("Invalid native structure piece");
            pieces.add(new Piece(name, origin.posX, origin.posY, origin.posZ));
        });
        return proof == null ? null
            : new Layout(definition, facing, proof, Collections.unmodifiableList(new ArrayList<>(pieces)));
    }

    private static Proof read(MTEEnhancedMultiBlockBase<?> machine, BiConsumer<String, ChunkCoordinates> visitor)
        throws IOException {
        var proof = readAvailable(machine, visitor);
        if (proof == null) throw new IOException("NATIVE_SITE_FORMATION_UNAVAILABLE");
        return proof;
    }

    private static Proof readAvailable(MTEEnhancedMultiBlockBase<?> machine,
        BiConsumer<String, ChunkCoordinates> visitor) throws IOException {
        var method = PROVIDER.get(machine.getClass())
            .orElseThrow(() -> new IOException("NATIVE_SITE_FORMATION_UNAVAILABLE"));
        Object received;
        try {
            received = method.invoke(machine, (Object) visitor);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            throw new IOException("NATIVE_SITE_FORMATION_PROVIDER_FAILED", failure);
        }
        if (received == null) return null;
        if (!(received instanceof NBTTagCompound result)) throw new IOException("NATIVE_SITE_FORMATION_INVALID_PROOF");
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
