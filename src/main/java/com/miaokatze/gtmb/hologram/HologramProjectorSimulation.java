// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
// Independently implemented against native APIs; stage organization references GTNL
// ea917993f634158bc65945b7a58d69257936712c.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.stats.StatBase;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChunkCoordinates;
import net.minecraft.util.IChatComponent;
import net.minecraft.world.World;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.common.util.ForgeDirection;

import com.github.bsideup.jabel.Desugar;
import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.gtnewhorizon.structurelib.StructureEvent.StructureElementVisitedEvent;
import com.gtnewhorizon.structurelib.StructureLibAPI;
import com.gtnewhorizon.structurelib.alignment.constructable.ChannelDataAccessor;
import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.gtnewhorizon.structurelib.alignment.constructable.ISurvivalConstructable;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.ISurvivalBuildEnvironment;
import com.mojang.authlib.GameProfile;

import gregtech.api.GregTechAPI;
import gregtech.api.interfaces.INEIPreviewModifier;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.api.threads.RunnableMachineUpdate;
import gregtech.common.tileentities.machines.multi.beamcrafting.MTELargeHadronCollider;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import tectech.thing.metaTileEntity.multi.godforge.MTEForgeOfGods;

/** One setup -> build -> probe -> apply -> collect pipeline, shared by native targets and detached previews. */
final class HologramProjectorSimulation implements AutoCloseable {

    @Desugar
    record Position(int x, int y, int z) {}

    /** A native controller may advertise editable optional ports over a construct(false) template. */
    @Desugar
    record NativePreset(int slotLimit, int casingTexture, List<ItemStack> requiredModels) {

        private static final ClassValue<HologramSafeReflection.ResolvedMethod> ACCESSOR = new ClassValue<>() {

            @Override
            protected HologramSafeReflection.ResolvedMethod computeValue(Class<?> type) {
                return HologramSafeReflection
                    .findPublicVirtual(type, "getProjectionHatchPreset", NBTTagCompound.class, ItemStack.class);
            }
        };

        static NativePreset read(Object controller, ItemStack trigger) {
            var resolved = ACCESSOR.get(controller.getClass());
            if (!resolved.isPresent()) return null;
            try {
                var nativeRules = (NBTTagCompound) resolved.handle.invoke(controller, trigger.copy());
                if (nativeRules == null || !nativeRules.getBoolean("directConstruct")
                    || !nativeRules.hasKey("slotLimit", 3)
                    || !nativeRules.hasKey("casingTexture", 3)) return null;
                int limit = nativeRules.getInteger("slotLimit"), texture = nativeRules.getInteger("casingTexture");
                if (limit < 1 || limit > HologramBlueprintLimits.MAX_CELLS || texture < 0) return null;
                var rows = nativeRules.getTagList("requiredHatchModels", 10);
                if (rows.tagCount() < 1 || rows.tagCount() > limit) return null;
                List<ItemStack> required = new ArrayList<>(rows.tagCount());
                for (int i = 0; i < rows.tagCount(); i++) {
                    ItemStack model = ItemStack.loadItemStackFromNBT(rows.getCompoundTagAt(i));
                    if (HologramCellPolicy.hatchTier(model) == Integer.MAX_VALUE) return null;
                    required.add(model);
                }
                return new NativePreset(limit, texture, java.util.Collections.unmodifiableList(required));
            } catch (Throwable unavailable) {
                if (unavailable instanceof VirtualMachineError error) throw error;
                return null;
            }
        }
    }

    private enum Stage {
        BUILD,
        REQUIRED,
        PROBE,
        APPLY,
        MATERIALS,
        COLLECT,
        DONE
    }

    private static final ThreadLocal<HologramProjectorSimulation> ACTIVE = new ThreadLocal<>();
    private static boolean installed;
    TileEntity controller;
    Object context;
    HologramNativePreviewWorld world;
    HologramNativePreviewItems items = new HologramNativePreviewItems();
    final HologramProjectorProbe probe;
    final Map<Position, IStructureElement<?>> elements = new LinkedHashMap<>();
    final Map<Position, ItemStack> signals = new LinkedHashMap<>();
    final Set<Position> optionalWater = new LinkedHashSet<>();
    private Map<Position, IStructureElement<?>> topologyAir;
    private final java.util.IdentityHashMap<IStructureElement<?>, Boolean> airKinds = new java.util.IdentityHashMap<>();
    final NBTTagList description = new NBTTagList();
    final ItemStack trigger;
    final HologramNativeStructurePreview.ControllerFactory factory;
    final ExtendedFacing facing;
    final boolean construction;
    IStructureDefinition<?> definition;
    NativePreset nativePreset;
    HologramChannelTrace.Report channels;
    int rounds, nativeResult = Integer.MIN_VALUE;
    int replayNativeResult = Integer.MIN_VALUE;
    private IConstructable constructable;
    private World baseWorld;
    private Stage stage = Stage.BUILD;
    private ItemStack pieceSignal;
    private ItemStack piecePublishedSignal;
    private Actor actor;
    private ISurvivalBuildEnvironment environment;
    private int replayRounds;
    int survivalCalls, constructCalls, replayCalls;
    private final long[] stageNanos = new long[Stage.values().length];
    private long firstStepNanos;
    private boolean requiredCheckPending = true;
    private HologramNativePreviewItems replaySource, previousItems;
    private boolean creative, started, instrumented, limitExceeded;
    private Iterator<HologramFormedStructure.Piece> formedPieces;
    private Long2ObjectMap<HologramLocalControllerCapture.FormedHatch> formedHatches;
    private IStructureElement<?>[] formedElements;
    private HologramStructureCursor formedCursor;
    private NBTTagCompound config = new NBTTagCompound();
    private final Thread owner = Thread.currentThread();

    HologramProjectorSimulation(TileEntity tile, Object context, IConstructable constructable, ItemStack trigger,
        HologramNativeStructurePreview.ControllerFactory factory, ExtendedFacing facing, boolean construction) {
        install();
        this.trigger = trigger.copy();
        this.factory = factory;
        this.facing = facing;
        this.construction = construction;
        setup(tile, context, constructable);
        probe = new HologramProjectorProbe(this);
    }

    static synchronized void install() {
        if (!installed) {
            MinecraftForge.EVENT_BUS.register(new HologramNativeStructurePreview.VisitedListener());
            installed = true;
        }
    }

    void configure(NBTTagCompound settings) {
        config = (NBTTagCompound) settings.copy();
        world.rangeOnly(option("rangeOnly"));
    }

    void collectTopologyAir() {
        topologyAir = new java.util.HashMap<>();
    }

    IStructureElement<?> topologyAirAt(Position position) {
        return topologyAir == null ? null : topologyAir.get(position);
    }

    void useFormedPieces(List<HologramFormedStructure.Piece> pieces,
        Long2ObjectMap<HologramLocalControllerCapture.FormedHatch> hatches) throws IOException {
        if (pieces.isEmpty() || !(context instanceof MTEEnhancedMultiBlockBase<?>machine))
            throw new IOException(HologramFormedStructure.UNAVAILABLE);
        definition = machine.getStructureDefinition();
        if (definition == null || !HologramStructureCursor.supports(definition))
            throw new IOException(HologramFormedStructure.UNAVAILABLE);
        formedPieces = pieces.iterator();
        formedHatches = hatches;
    }

    boolean option(String name) {
        return config.getBoolean(name);
    }

    private void setup(TileEntity tile, Object target, IConstructable nativeConstructable) {
        controller = tile;
        context = target;
        constructable = nativeConstructable;
        nativePreset = construction ? NativePreset.read(target, trigger) : null;
        baseWorld = tile.getWorldObj();
        world = HologramNativePreviewWorld.open(tile);
        world.rangeOnly(option("rangeOnly"));
        items.bind(world);
        actor = null;
        environment = null;
        pieceSignal = trigger.copy();
        piecePublishedSignal = publishedSignal(pieceSignal);
        tile.setWorldObj(baseWorld);
    }

    Actor actor() {
        if (actor == null) actor = new Actor(world);
        return actor;
    }

    private ISurvivalBuildEnvironment environment() {
        if (environment == null) environment = ISurvivalBuildEnvironment.create(items, actor());
        return environment;
    }

    ItemStack probeSignal(ItemStack original) {
        ItemStack copy = original.copy();
        if (construction || controller instanceof IGregTechTileEntity)
            ChannelDataAccessor.setChannelData(copy, "gt_hatch", 1);
        return copy;
    }

    boolean step(long deadline) throws IOException {
        if (owner != Thread.currentThread() || stage == Stage.DONE)
            throw new IllegalStateException("LOCAL_NATIVE_PREVIEW_SCOPE");
        if (System.nanoTime() >= deadline) return false;
        boolean updates = RunnableMachineUpdate.isCurrentThreadEnabled(),
            instrument = !StructureLibAPI.isInstrumentEnabled();
        HologramProjectorSimulation previous = ACTIVE.get();
        HologramChannelTrace.Scope trace = HologramChannelTrace.begin(context);
        boolean details = HologramStockActionTrace.detailed();
        if (details && firstStepNanos == 0L) firstStepNanos = System.nanoTime();
        try {
            if (updates) RunnableMachineUpdate.setCurrentThreadEnabled(false);
            if (instrument) StructureLibAPI.enableInstrument(this);
            instrumented = instrument;
            ACTIVE.set(this);
            controller.setWorldObj(world);
            do {
                Stage working = stage;
                long started = details ? System.nanoTime() : 0L;
                try {
                    switch (working) {
                        case BUILD -> {
                            if (formedPieces != null) {
                                if (buildFormedPieces(deadline)) stage = Stage.COLLECT;
                            } else if (buildRound()) stage = option("rangeOnly") ? Stage.COLLECT : Stage.PROBE;
                        }
                        case REQUIRED -> {
                            if (probe.fillRequiredSpots(deadline)) {
                                requiredCheckPending = probe.requiredFilled();
                                stage = Stage.BUILD;
                            }
                        }
                        case PROBE -> {
                            if (probe.discover(deadline)) stage = Stage.APPLY;
                        }
                        case APPLY -> {
                            if (probe.apply(config, deadline)) stage = Stage.MATERIALS;
                        }
                        case MATERIALS -> {
                            if (probe.applyMaterialChoices(config, deadline)) stage = Stage.COLLECT;
                        }
                        case COLLECT -> {
                            collect();
                            stage = Stage.DONE;
                        }
                        default -> {}
                    }
                } finally {
                    if (details) stageNanos[working.ordinal()] += System.nanoTime() - started;
                }
                if (limitExceeded) throw new IOException("LOCAL_NATIVE_PREVIEW_CELL_LIMIT");
            } while (stage != Stage.DONE && System.nanoTime() < deadline);
            if (details && stage == Stage.DONE) HologramStockActionTrace.checkpoint(
                "target.simulation",
                0,
                firstStepNanos,
                "construct=" + constructCalls
                    + " survival="
                    + survivalCalls
                    + " replay="
                    + replayCalls
                    + " buildNs="
                    + stageNanos[Stage.BUILD.ordinal()]
                    + " requiredNs="
                    + stageNanos[Stage.REQUIRED.ordinal()]
                    + " probeNs="
                    + stageNanos[Stage.PROBE.ordinal()]
                    + " presetNs="
                    + stageNanos[Stage.APPLY.ordinal()]
                    + " collectNs="
                    + stageNanos[Stage.COLLECT.ordinal()]
                    + " placements="
                    + world.recordedPlacementCount());
            return stage == Stage.DONE;
        } finally {
            HologramChannelTrace.Report report = HologramChannelTrace.end(trace);
            if (report.context == context)
                channels = channels == null ? report : HologramChannelTrace.merge(channels, report);
            if (previous == null) ACTIVE.remove();
            else ACTIVE.set(previous);
            if (instrument) StructureLibAPI.disableInstrument();
            if (RunnableMachineUpdate.isCurrentThreadEnabled() != updates)
                RunnableMachineUpdate.setCurrentThreadEnabled(updates);
            controller.setWorldObj(baseWorld);
        }
    }

    /** Walk only the confirmed pieces of the detached controller. Native placement supplies their appearance. */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    private boolean buildFormedPieces(long deadline) throws IOException {
        while (System.nanoTime() < deadline) {
            if (formedCursor == null || formedCursor.done() == formedCursor.total()) {
                if (!formedPieces.hasNext()) return true;
                var piece = formedPieces.next();
                formedElements = definition.getStructureFor(piece.name());
                if (formedElements == null || formedElements.length == 0)
                    throw new IOException(HologramFormedStructure.UNAVAILABLE);
                formedCursor = new HologramStructureCursor(formedElements, piece.a(), piece.b(), piece.c());
            }
            IStructureElement element = formedElements[formedCursor.done()];
            var offset = formedCursor.declarationOffset(facing);
            if (offset == null || offset.x() == 0 && offset.y() == 0 && offset.z() == 0) continue;
            var position = new Position(
                controller.xCoord + offset.x(),
                controller.yCoord + offset.y(),
                controller.zCoord + offset.z());
            if (!world.blockExists(position.x(), position.y(), position.z()))
                throw new IOException(HologramFormedStructure.UNAVAILABLE);
            recordElement(position, element);
            if (limitExceeded) throw new IOException("LOCAL_NATIVE_PREVIEW_CELL_LIMIT");
            var hatch = formedHatches.get(CoordinatePacker.pack(offset.x(), offset.y(), offset.z()));
            if (hatch == null) element.placeBlock(context, world, position.x(), position.y(), position.z(), trigger);
            else placeFormedHatch(position, hatch);
        }
        return false;
    }

    /** A registered hatch is visible even when its declaration only checks a part already in place. */
    private void placeFormedHatch(Position position, HologramLocalControllerCapture.FormedHatch hatch)
        throws IOException {
        if (!probe.place(new ItemStack(GregTechAPI.sBlockMachines, 1, hatch.meta()), position)
            || !(world.getTileEntity(position.x(), position.y(), position.z()) instanceof IGregTechTileEntity tile)
            || tile.getMetaTileID() != hatch.meta()) throw new IOException(HologramFormedStructure.UNAVAILABLE);
        tile.setFrontFacing(ForgeDirection.getOrientation(hatch.facing()));
        if (HologramBlockIdentity.front(tile) != hatch.facing())
            throw new IOException(HologramFormedStructure.UNAVAILABLE);
    }

    private boolean buildRound() throws IOException {
        if (++rounds > 2000) throw new IOException("LOCAL_NATIVE_PREVIEW_UNSTABLE");
        if (!started) {
            started = true;
            if (!construction && controller instanceof IGregTechTileEntity
                && context instanceof INEIPreviewModifier modifier) modifier.onPreviewConstruct(trigger.copy());
        }
        if (!creative && !useDirectConstruct() && constructable instanceof ISurvivalConstructable survival) {
            world.takeChanged();
            survivalCalls++;
            nativeResult = survival.survivalConstruct(probeSignal(trigger), 4096, environment());
            boolean changed = world.takeChanged();
            if (changed) requiredCheckPending = true;
            if (construction && nativeResult == 0 && !changed && requiredCheckPending) stage = Stage.REQUIRED;
            if (!construction && controller instanceof IGregTechTileEntity
                && context instanceof INEIPreviewModifier
                && !changed) {
                ((INEIPreviewModifier) context).onPreviewStructureComplete(trigger.copy());
                return true;
            }
            if (context instanceof MTELargeHadronCollider && nativeResult < 0) return colliderComplete(nativeResult);
            if (nativeResult == -1) return true;
            if (nativeResult == -2) {
                if (factory == null || facing == null) throw new IOException("LOCAL_NATIVE_PREVIEW_INCOMPLETE");
                TileEntity fresh = factory.create();
                Object target = HologramStructureDiscovery.context(fresh);
                IConstructable full = HologramStructureDiscovery.localConstructable(fresh, target, facing);
                if (fresh == controller || target == context || full == null)
                    throw new IOException("LOCAL_NATIVE_PREVIEW_COMPLETION_SCOPE");
                controller.setWorldObj(baseWorld);
                elements.clear();
                signals.clear();
                optionalWater.clear();
                if (topologyAir != null) topologyAir.clear();
                setup(fresh, target, full);
                controller.setWorldObj(world);
                creative = true;
                constructCalls++;
                constructable.construct(trigger.copy(), false);
                return true;
            }
            if (nativeResult < -2) throw new IOException("LOCAL_NATIVE_PREVIEW_RESULT:" + nativeResult);
            // StructureLib reports placements, not internal progress. A native constructor may
            // spend many zero-write rounds verifying an already complete target before returning -1.
            // Only its return code establishes completion; the existing total budget bounds failure.
            return false;
        }
        constructCalls++;
        constructable.construct(trigger.copy(), false);
        if (!construction && controller instanceof IGregTechTileEntity
            && context instanceof INEIPreviewModifier modifier) modifier.onPreviewStructureComplete(trigger.copy());
        return true;
    }

    // GT5u sums -1 for the body and each completed module. Creative construction omits the beam ports.
    private boolean colliderComplete(int result) {
        return result == -1 - Math.max(1, Math.min(4, trigger.stackSize));
    }

    boolean useDirectConstruct() {
        // The Forge's survival return counts its rings but ignores the shaft. Its construct declares the full target.
        return nativePreset != null || construction && context instanceof MTEForgeOfGods;
    }

    void beginReplay(HologramNativePreviewItems source) {
        if (replaySource != null) throw new IllegalStateException("LOCAL_NATIVE_PREVIEW_REPLAY_ACTIVE");
        previousItems = items;
        replaySource = source;
        items = source;
        items.bind(world);
        environment = null;
        replayRounds = 0;
        replayNativeResult = Integer.MIN_VALUE;
        if (context instanceof MTEMultiBlockBase machine) {
            machine.clearHatches();
            machine.mMachine = false;
        }
    }

    boolean replayStep() throws IOException {
        boolean done = false;
        try {
            if (++replayRounds > 2000) throw new IOException("LOCAL_NATIVE_PREVIEW_UNSTABLE");
            if (constructable instanceof ISurvivalConstructable survival && !creative) {
                world.takeChanged();
                replayCalls++;
                int result = survival.survivalConstruct(trigger.copy(), 4096, environment());
                replayNativeResult = result;
                boolean changed = world.takeChanged();
                if (context instanceof MTELargeHadronCollider && result < 0) return done = colliderComplete(result);
                if (result == -1) return done = true;
                if (result == 0 && !changed && items.selectingHatches()) return done = true;
                if (result == -2) {
                    constructCalls++;
                    constructable.construct(trigger.copy(), false);
                    return done = true;
                }
                if (result < -2) throw new IOException("LOCAL_NATIVE_PREVIEW_RESULT:" + result);
                return false;
            }
            constructCalls++;
            constructable.construct(trigger.copy(), false);
            return done = true;
        } finally {
            if (done) endReplay();
        }
    }

    private void endReplay() {
        if (replaySource == null) return;
        items = previousItems;
        previousItems = null;
        replaySource = null;
        environment = null;
    }

    private void collect() throws IOException {
        if (formedPieces == null) try {
            IStructureDefinition<?> supplied = constructable.getStructureDefinition();
            if (supplied != null) definition = supplied;
        } catch (RuntimeException | LinkageError ignored) {}
        if (!option("rangeOnly") && !HologramSafeReflection.isDedicatedServer()) try {
            String[] lines = constructable.getStructureDescription(trigger.copy());
            if (lines != null) for (int n = 0; n < Math.min(32, lines.length); n++) if (lines[n] != null)
                description.appendTag(new NBTTagString(lines[n].substring(0, Math.min(512, lines[n].length()))));
        } catch (RuntimeException | LinkageError ignored) {}
        if (world.recordedPlacementCount() == 0 && elements.isEmpty())
            throw new IOException("LOCAL_NATIVE_PREVIEW_EMPTY");
    }

    boolean checkStructure() {
        if (!(context instanceof MTEMultiBlockBase machine) || !(controller instanceof IGregTechTileEntity tile))
            return false;
        World old = controller.getWorldObj();
        controller.setWorldObj(world);
        boolean updates = RunnableMachineUpdate.isCurrentThreadEnabled();
        try {
            if (updates) RunnableMachineUpdate.setCurrentThreadEnabled(false);
            machine.clearHatches();
            return machine.checkStructure(true, tile);
        } finally {
            if (RunnableMachineUpdate.isCurrentThreadEnabled() != updates)
                RunnableMachineUpdate.setCurrentThreadEnabled(updates);
            controller.setWorldObj(old);
        }
    }

    ItemStack signalAt(Position p) {
        return signals.getOrDefault(p, trigger)
            .copy();
    }

    private ItemStack publishedSignal(ItemStack signal) {
        ItemStack copy = signal.copy();
        if (construction) {
            NBTTagCompound channels = trigger.hasTagCompound() ? trigger.getTagCompound()
                .getCompoundTag("channels") : new NBTTagCompound();
            if (channels.hasKey("gt_hatch", 3))
                ChannelDataAccessor.setChannelData(copy, "gt_hatch", channels.getInteger("gt_hatch"));
            else ChannelDataAccessor.unsetChannelData(copy, "gt_hatch");
        }
        return copy;
    }

    static void piece(IStructureDefinition<?> definition, Object target, ItemStack signal, World world) {
        HologramProjectorSimulation simulation = ACTIVE.get();
        if (simulation != null && simulation.formedPieces == null
            && simulation.context == target
            && (world == null || simulation.world == world)) {
            if (definition != null) simulation.definition = definition;
            if (signal != null) {
                simulation.pieceSignal = signal.copy();
                ItemStack published = simulation.publishedSignal(signal);
                if (!ItemStack.areItemStacksEqual(simulation.piecePublishedSignal, published))
                    simulation.requiredCheckPending = true;
                simulation.piecePublishedSignal = published;
            }
        }
    }

    static boolean consumesHint(World world) {
        HologramProjectorSimulation active = ACTIVE.get();
        return active != null && active.world == world;
    }

    static void visited(StructureElementVisitedEvent event) {
        HologramProjectorSimulation active = ACTIVE.get();
        if (active == null || active.formedPieces != null
            || active.world != event.getWorld()
            || active.owner != Thread.currentThread()
            || active.instrumented && event.getInstrumentIdentifier() != active) return;
        active.recordElement(new Position(event.getX(), event.getY(), event.getZ()), event.getElement());
    }

    private void recordElement(Position p, IStructureElement<?> element) {
        if (elements.size() >= HologramBlueprintLimits.MAX_CELLS && !elements.containsKey(p)) {
            limitExceeded = true;
            return;
        }
        IStructureElement<?> previousElement = elements.put(p, element);
        if (formedPieces != null) return;
        // A native post-placement check may revisit an explicitly empty slot with a broader check declaration.
        if (topologyAir != null && previousElement != element && explicitAir(element)) topologyAir.put(p, element);
        // Signals are owned immutable declarations; readers receive copies via signalAt. A large
        // repeated native walk must not allocate one compound/NBT tree per visit and round.
        if (!option("rangeOnly")) signals.put(p, piecePublishedSignal);
        // Compare channel payloads once per native piece above, not once per coordinate and round.
        if (previousElement != element) requiredCheckPending = true;
        if (nativePreset == null || stage != Stage.BUILD) items.position(
            HologramNativeTargetPlan
                .position(p.x() - controller.xCoord, p.y() - controller.yCoord, p.z() - controller.zCoord),
            probe.casingAt(p),
            probe.hatchSlot(p),
            probe.keepsShell(p));
    }

    private boolean explicitAir(IStructureElement<?> element) {
        Boolean known = airKinds.get(element);
        if (known != null) return known;
        var stability = new HologramElementCatalog.AirStability();
        boolean air = HologramElementCatalog.nativeAir(element, stability);
        if (stability.reusable) airKinds.put(element, air);
        return air;
    }

    @Override
    public void close() {
        endReplay();
        controller.setWorldObj(baseWorld);
        actor = null;
        environment = null;
        formedPieces = null;
        formedCursor = null;
        formedElements = null;
        formedHatches = null;
    }

    static final class Actor extends EntityPlayer {

        Actor(World world) {
            super(world, new GameProfile(UUID.fromString("1e62d1da-8b3b-45ec-8dd4-350a8616544b"), "[GTMB Projector]"));
        }

        @Override
        public void addChatMessage(IChatComponent message) {}

        @Override
        public void addStat(StatBase stat, int amount) {}

        @Override
        public void openGui(Object mod, int id, World world, int x, int y, int z) {}

        @Override
        public void travelToDimension(int dimension) {}

        @Override
        public boolean canCommandSenderUseCommand(int level, String command) {
            return false;
        }

        @Override
        public ChunkCoordinates getPlayerCoordinates() {
            return new ChunkCoordinates(0, 0, 0);
        }
    }
}
