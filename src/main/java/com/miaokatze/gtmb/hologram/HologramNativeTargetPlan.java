// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import com.github.bsideup.jabel.Desugar;
import com.gtnewhorizon.structurelib.StructureEvent.StructureElementVisitedEvent;
import com.gtnewhorizon.structurelib.StructureLibAPI;
import com.gtnewhorizon.structurelib.alignment.constructable.ChannelDataAccessor;
import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.IStructureElement;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import gregtech.api.GregTechAPI;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;

/** A native projector run on an owned controller/world. It never reads or edits the player's world. */
public final class HologramNativeTargetPlan implements AutoCloseable {

    @Desugar
    public record Offset(int x, int y, int z) {}

    @Desugar
    public record Cell(int dx, int dy, int dz, Block block, int metadata, ItemStack material, int facing,
        NBTTagCompound display, NBTTagCompound tileData, IStructureElement<?> element, ItemStack trigger,
        boolean requiredAir, boolean executionDetached) {

        public Cell(int dx, int dy, int dz, Block block, int metadata, ItemStack material, int facing,
            NBTTagCompound display, NBTTagCompound tileData, IStructureElement<?> element, ItemStack trigger,
            boolean requiredAir) {
            this(
                dx,
                dy,
                dz,
                block,
                metadata,
                material,
                facing,
                display,
                tileData,
                element,
                trigger,
                requiredAir,
                false);
        }

        public Cell {
            if (executionDetached) {
                material = material == null ? null : material.copy();
                display = display == null ? null : (NBTTagCompound) display.copy();
                tileData = tileData == null ? null : (NBTTagCompound) tileData.copy();
                element = null;
                trigger = null;
            }
        }

        /** Detach an already verified cell without retaining its declaration or synthetic world. */
        public Cell execution() {
            return executionDetached ? this
                : new Cell(
                    dx,
                    dy,
                    dz,
                    block,
                    metadata,
                    material,
                    facing,
                    display,
                    tileData,
                    null,
                    null,
                    requiredAir,
                    true);
        }

        /** Package consumers may compare the owned payload without making a per-cell copy. */
        ItemStack executionMaterial() {
            return material;
        }

        NBTTagCompound executionTileData() {
            return tileData;
        }

        @Override
        public ItemStack material() {
            return executionDetached && material != null ? material.copy() : material;
        }

        @Override
        public NBTTagCompound display() {
            return executionDetached && display != null ? (NBTTagCompound) display.copy() : display;
        }

        @Override
        public NBTTagCompound tileData() {
            return executionDetached && tileData != null ? (NBTTagCompound) tileData.copy() : tileData;
        }
    }

    private BaseMetaTileEntity controller;
    private Object context;
    private HologramNativePreviewWorld world;
    private final ExtendedFacing facing;
    private final ItemStack trigger;
    private HologramNativeStructurePreview nativeRun;
    private final List<Cell> cells = new ArrayList<>();
    private final HologramNativeExecutionRows execution = new HologramNativeExecutionRows();
    private final List<Cell> executionView = execution.view();
    private final java.util.Map<Offset, Integer> presetIndices = new java.util.HashMap<>();
    private java.util.Map<Integer, Cell> revisedPresetCells = Collections.emptyMap();
    private List<Cell> revisedExecution;
    private java.util.function.Consumer<Cell> finalizedRow;
    private HologramChannelTrace.Report channels;
    private IStructureDefinition<?> definition;
    private String failure = "";
    private final NBTTagCompound configuration;
    private HologramNativePreviewItems validation;
    private final java.util.Map<Offset, NBTTagCompound> siteChoices = new java.util.HashMap<>();
    private int phase;
    private boolean closed;
    private final boolean collectExecution;
    private final boolean formedDisplay;
    private boolean executionMaterialsPresent = true;
    private boolean retainedSiteFootprint;
    private java.util.Iterator<HologramNativePreviewWorld.Placement> placementCursor;
    private java.util.Iterator<HologramProjectorSimulation.Position> visitedCursor;
    private int siteBlockCursor;
    private java.util.Iterator<Cell> frozenCursor;
    private final int controllerId;
    private List<Cell> inheritedSite = Collections.emptyList();
    private NBTTagCompound inheritedSettings;
    private java.util.Iterator<Cell> inheritedCursor;
    private final java.util.Set<String> editedSiteChannels = new java.util.HashSet<>();
    private final java.util.IdentityHashMap<IStructureElement<?>, Boolean> editedSiteDomains = new java.util.IdentityHashMap<>();
    private boolean editedSiteMain;
    private final java.util.Map<Offset, Cell> retainedHatches = new java.util.HashMap<>();
    private final java.util.Map<Offset, Cell> retainedChoiceCells = new java.util.HashMap<>();
    private final java.util.Map<Offset, Cell> editedHatches = new java.util.HashMap<>();
    private java.util.Iterator<NBTTagCompound> hatchEditCursor;
    private HologramProjectorSimulation retainedSimulation;
    private HologramNativeStructurePreview declarations;
    private final java.util.Set<String> retainedMaterialChannels = new java.util.HashSet<>();
    private List<Cell> retainedMaterialEdits;
    private java.util.Iterator<Cell> materialEditCursor;
    private boolean requireSameSiteShape;
    private final java.util.Set<Offset> remainingSiteShape = new java.util.HashSet<>();
    private HologramFormedMember topologyAnchor;
    private java.util.Iterator<HologramFormedMember> topologyMembers;
    private java.util.Set<Offset> topologyShellChoices;
    private final java.util.Set<Offset> retainedTiles = new java.util.HashSet<>();
    private boolean topologyProvider;

    private HologramNativeTargetPlan(int id, ExtendedFacing orientation, ItemStack signal, NBTTagCompound config)
        throws IOException {
        this(id, orientation, signal, config, 128, null, null, false);
    }

    private HologramNativeTargetPlan(int id, ExtendedFacing orientation, ItemStack signal, NBTTagCompound config,
        int anchorY, List<HologramFormedStructure.Piece> pieces,
        Long2ObjectMap<HologramLocalControllerCapture.FormedHatch> hatches, boolean topology) throws IOException {
        controllerId = id;
        if (signal == null || signal.getItem() == null
            || orientation == null
            || id < 0
            || id >= GregTechAPI.METATILEENTITIES.length
            || GregTechAPI.METATILEENTITIES[id] == null) throw new IOException("原生控制器或投影参数无效。");
        configuration = (NBTTagCompound) config.copy();
        formedDisplay = pieces != null;
        collectExecution = !topology && !formedDisplay
            && !configuration.getBoolean("footprintOnly")
            && !configuration.getBoolean("rangeOnly");
        NBTTagList choices = configuration.getTagList("nativeHatchChoices", 10);
        for (int index = 0; index < choices.tagCount(); index++) {
            NBTTagCompound row = choices.getCompoundTagAt(index);
            siteChoices.put(new Offset(row.getInteger("x"), row.getInteger("y"), row.getInteger("z")), row);
        }
        validation = formedDisplay ? null
            : new HologramNativePreviewItems(configuration, Collections.emptySet(), Collections::emptyMap);
        facing = orientation;
        trigger = canonicalTrigger(signal);
        nativeRun = openNativePreview(id, facing, trigger, configuration, anchorY, !formedDisplay);
        if (topology) nativeRun.collectTopologyAir();
        if (formedDisplay) nativeRun.useFormedPieces(pieces, hatches);
        controller = (BaseMetaTileEntity) nativeRun.targetController();
        context = nativeRun.targetContext();
        world = nativeRun.targetWorld();
    }

    private static HologramNativeStructurePreview openNativePreview(int id, ExtendedFacing facing, ItemStack signal,
        NBTTagCompound configuration) throws IOException {
        return openNativePreview(id, facing, signal, configuration, 128, true);
    }

    private static HologramNativeStructurePreview openNativePreview(int id, ExtendedFacing facing, ItemStack signal,
        NBTTagCompound configuration, int anchorY, boolean construction) throws IOException {
        NBTTagCompound portable = configuration.getCompoundTag("siteControllerConfiguration");
        BaseMetaTileEntity controller = freshController(id, facing, portable, anchorY);
        Object context = controller.getMetaTileEntity();
        IConstructable constructable = HologramStructureDiscovery.localConstructable(controller, context, facing);
        if (constructable == null) throw new IOException("控制器未提供原生投影流程。");
        if (context instanceof gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase<?>aligned)
            aligned.setExtendedFacing(facing);
        if (context instanceof MTEMultiBlockBase machine) machine.mMachine = false;
        var preview = new HologramNativeStructurePreview(
            controller,
            context,
            constructable,
            false,
            signal,
            () -> freshController(id, facing, portable, anchorY),
            facing,
            construction);
        preview.configure(configuration);
        return preview;
    }

    /** Server-owned, already proved actual cells. This path never constructs an empty machine. */
    private HologramNativeTargetPlan(int id, ExtendedFacing orientation, List<Cell> actual, NBTTagCompound config) {
        controllerId = id;
        facing = orientation;
        configuration = (NBTTagCompound) config.copy();
        formedDisplay = false;
        collectExecution = !configuration.getBoolean("footprintOnly") && !configuration.getBoolean("rangeOnly");
        trigger = canonicalTrigger(Math.max(1, config.getInteger("main")), config.getCompoundTag("channels"));
        validation = null;
        frozenCursor = actual.iterator();
        retainedSiteFootprint = true;
        phase = 7;
    }

    static BaseMetaTileEntity freshController(int id, ExtendedFacing facing) throws IOException {
        return freshController(id, facing, null);
    }

    static BaseMetaTileEntity freshController(int id, ExtendedFacing facing, NBTTagCompound portable)
        throws IOException {
        return freshController(id, facing, portable, 128);
    }

    private static BaseMetaTileEntity freshController(int id, ExtendedFacing facing, NBTTagCompound portable,
        int anchorY) throws IOException {
        HologramResourceWorld initial = HologramResourceWorld.declarations(GregTechAPI.sBlockMachines, 0);
        BaseMetaTileEntity fresh = new BaseMetaTileEntity();
        fresh.setWorldObj(initial);
        fresh.yCoord = anchorY;
        initial.tile = fresh;
        fresh.setInitialValuesAsNBT(null, (short) id);
        Object context = fresh.getMetaTileEntity();
        if (context == null || context == GregTechAPI.METATILEENTITIES[id]) throw new IOException("原生控制器未提供独立实例。");
        HologramDetachedController.orient(fresh, facing);
        if (portable != null && !portable.hasNoTags()) HologramNativeConfiguration.apply(fresh, null, portable);
        if (context instanceof MTEMultiBlockBase machine) machine.mMachine = false;
        return fresh;
    }

    /** Config is copied. A configured target is replayed from empty space, independently of live formation state. */
    public static HologramNativeTargetPlan compile(int controllerId, ExtendedFacing facing, ItemStack trigger,
        NBTTagCompound config) throws IOException {
        HologramNativeTargetPlan plan = begin(controllerId, facing, trigger, config);
        try {
            while (!plan.advance(Long.MAX_VALUE)) {}
            return plan;
        } catch (IOException | RuntimeException | LinkageError failure) {
            plan.close();
            throw failure;
        }
    }

    public static ItemStack canonicalTrigger(int main, NBTTagCompound channels) {
        net.minecraft.item.Item item = StructureLibAPI.getDefaultHologramItem();
        // The offline contract harness does not run mod item registration. Production uses StructureLib's item.
        ItemStack result = new ItemStack(item == null ? net.minecraft.init.Items.feather : item, Math.max(1, main));
        for (Object entry : channels.func_150296_c()) {
            String name = (String) entry;
            if (channels.hasKey(name, 3) && channels.getInteger(name) > 0)
                ChannelDataAccessor.setChannelData(result, name, channels.getInteger(name));
        }
        return result;
    }

    private static ItemStack canonicalTrigger(ItemStack signal) {
        NBTTagCompound channelValues = new NBTTagCompound();
        ChannelDataAccessor.iterateChannelData(signal)
            .forEach(entry -> channelValues.setInteger(entry.getKey(), entry.getValue()));
        return canonicalTrigger(signal.stackSize, channelValues);
    }

    /** Shared client/server merge. Only requested positions/models inherit the trusted site payload. */
    public static NBTTagCompound retainSiteChoices(NBTTagCompound targetSettings, NBTTagCompound siteSettings) {
        NBTTagCompound result = (NBTTagCompound) targetSettings.copy();
        NBTTagList requested = result.getTagList("nativeHatchChoices", 10);
        NBTTagList installed = siteSettings == null ? new NBTTagList()
            : siteSettings.getTagList("nativeHatchChoices", 10);
        boolean sameParameters = siteSettings != null && result.getInteger("main") == siteSettings.getInteger("main")
            && result.getCompoundTag("channels")
                .equals(siteSettings.getCompoundTag("channels"));
        for (int index = 0; index < requested.tagCount(); index++) {
            NBTTagCompound row = requested.getCompoundTagAt(index);
            row.removeTag("item");
            row.removeTag("display");
            row.removeTag("siteNativeAccepted");
            for (int siteIndex = 0; siteIndex < installed.tagCount(); siteIndex++) {
                NBTTagCompound saved = installed.getCompoundTagAt(siteIndex);
                if (saved.getInteger("x") != row.getInteger("x") || saved.getInteger("y") != row.getInteger("y")
                    || saved.getInteger("z") != row.getInteger("z")
                    || saved.getInteger("id") != row.getInteger("id")) continue;
                if (saved.hasKey("item", 10)) row.setTag(
                    "item",
                    saved.getCompoundTag("item")
                        .copy());
                if (sameParameters && saved.hasKey("display", 10)) row.setTag(
                    "display",
                    saved.getCompoundTag("display")
                        .copy());
                if (saved.getBoolean("siteNativeAccepted")) row.setBoolean("siteNativeAccepted", true);
                break;
            }
        }
        result.setTag("nativeHatchChoices", requested);
        if (siteSettings != null && siteSettings.hasKey("siteControllerConfiguration", 10)) result.setTag(
            "siteControllerConfiguration",
            siteSettings.getCompoundTag("siteControllerConfiguration")
                .copy());
        // Only the server's proved baseline can supply inherited concrete site blocks. A numeric
        // signal change invalidates unscoped inherited material choices; explicit target wins.
        result.removeTag("siteActualBlocks");
        if (sameParameters && siteSettings.hasKey("siteActualBlocks", 9)) result.setTag(
            "siteActualBlocks",
            siteSettings.getTagList("siteActualBlocks", 10)
                .copy());
        return result;
    }

    /** Removal/observation use the same completed native footprint as target generation. */
    public static HologramNativeTargetPlan compileFootprint(int controllerId, ExtendedFacing facing, ItemStack trigger)
        throws IOException {
        NBTTagCompound config = new NBTTagCompound();
        config.setBoolean("footprintOnly", true);
        return compile(controllerId, facing, trigger, config);
    }

    public static HologramNativeTargetPlan begin(int controllerId, ExtendedFacing facing, ItemStack trigger,
        NBTTagCompound config) throws IOException {
        try {
            return new HologramNativeTargetPlan(
                controllerId,
                facing,
                trigger,
                config == null ? new NBTTagCompound() : config);
        } catch (RuntimeException | LinkageError failure) {
            throw new IOException("原生目标初始化或配置无效。", failure);
        }
    }

    /** Uses the machine's observed piece names and anchors for display only. */
    static HologramNativeTargetPlan beginFormed(int controllerId, ExtendedFacing facing, int anchorY, ItemStack trigger,
        List<HologramFormedStructure.Piece> pieces, Long2ObjectMap<HologramLocalControllerCapture.FormedHatch> hatches)
        throws IOException {
        var settings = new NBTTagCompound();
        settings.setBoolean("footprintOnly", true);
        settings.setBoolean("rangeOnly", true);
        try {
            return new HologramNativeTargetPlan(
                controllerId,
                facing,
                trigger,
                settings,
                anchorY,
                pieces,
                hatches,
                false);
        } catch (RuntimeException | LinkageError failure) {
            throw new IOException(HologramFormedStructure.UNAVAILABLE, failure);
        }
    }

    /** The trigger declares the new shape. Only independently proved old members may be inherited. */
    static HologramNativeTargetPlan beginTopology(HologramFormedMember anchor, HologramFormedStructure.Layout layout,
        ItemStack trigger, NBTTagCompound effective, Long2ObjectMap<HologramFormedMember> provedMembers)
        throws IOException {
        if (!(anchor.tile() instanceof BaseMetaTileEntity original) || layout.proof() != null && !layout.proof()
            .configurationExact()) throw new IOException(HologramFormedStructure.UNAVAILABLE);
        var config = (NBTTagCompound) effective.copy();
        var portable = new NBTTagCompound();
        HologramNativeConfiguration.capture(original, null, portable);
        config.setTag("siteControllerConfiguration", portable);
        HologramNativeTargetPlan plan;
        try {
            plan = new HologramNativeTargetPlan(
                anchor.metaId(),
                layout.facing(),
                trigger,
                config,
                anchor.y(),
                null,
                null,
                true);
        } catch (RuntimeException | LinkageError failure) {
            throw new IOException("无法准备新的原生结构。", failure);
        }
        plan.topologyAnchor = anchor;
        plan.topologyMembers = provedMembers.values()
            .iterator();
        plan.topologyProvider = layout.proof() != null;
        var shells = config.getTagList(HologramStockNativeWire.REPLACEMENT_CHOICES, 10);
        plan.topologyShellChoices = new java.util.HashSet<>();
        for (int index = 0; index < shells.tagCount(); index++) {
            var shell = shells.getCompoundTagAt(index);
            plan.topologyShellChoices
                .add(new Offset(shell.getInteger("x"), shell.getInteger("y"), shell.getInteger("z")));
        }
        return plan;
    }

    public static HologramNativeTargetPlan begin(int controllerId, ExtendedFacing facing, ItemStack trigger,
        NBTTagCompound config, List<Cell> actual, NBTTagCompound siteSettings) throws IOException {
        if (config == null) config = new NBTTagCompound();
        if (actual != null && !actual.isEmpty()
            && siteSettings != null
            && siteSettings.getBoolean("siteKnown")
            && !siteSettings.getBoolean("siteMainRecovered")
            && config.getInteger("main") == siteSettings.getInteger("main")) {
            if (config.getBoolean("presetActive") != siteSettings.getBoolean("presetActive")
                || !config.getCompoundTag("hatchProfile")
                    .equals(siteSettings.getCompoundTag("hatchProfile"))) {
                HologramNativeTargetPlan plan = begin(controllerId, facing, trigger, config);
                plan.adoptSite(actual, siteSettings);
                plan.requireSameSiteShape = true;
                return plan;
            }
            HologramNativeTargetPlan plan = new HologramNativeTargetPlan(controllerId, facing, actual, config);
            try {
                plan.controller = freshController(
                    controllerId,
                    facing,
                    config.getCompoundTag("siteControllerConfiguration"));
                plan.context = plan.controller.getMetaTileEntity();
                IConstructable constructable = HologramStructureDiscovery
                    .localConstructable(plan.controller, plan.context, facing);
                if (constructable == null) throw new IOException("控制器未提供原生投影流程。");
                plan.retainedSimulation = new HologramProjectorSimulation(
                    plan.controller,
                    plan.context,
                    constructable,
                    plan.trigger,
                    null,
                    facing,
                    true);
                plan.retainedSimulation.configure(config);
                plan.world = plan.retainedSimulation.world;
                plan.controller.setWorldObj(plan.world);
                plan.adoptSite(actual, siteSettings);
                NBTTagList choices = config.getTagList("nativeHatchChoices", 10);
                if (choices.tagCount() > 128) throw new IOException("现场仓室采用项超过限制。");
                for (int i = 0; i < choices.tagCount(); i++) {
                    NBTTagCompound row = choices.getCompoundTagAt(i);
                    plan.siteChoices
                        .put(new Offset(row.getInteger("x"), row.getInteger("y"), row.getInteger("z")), row);
                }
                // A client snapshot has no executable elements. Keep the native declaration runner
                // for edits and facing/offers, without collecting a second target from that world.
                if (cpw.mods.fml.common.FMLCommonHandler.instance()
                    .getEffectiveSide()
                    .isClient()) {
                    NBTTagCompound declarations = (NBTTagCompound) config.copy();
                    declarations.removeTag("nativeHatchChoices");
                    declarations.removeTag("hatchProfile");
                    declarations.removeTag("siteActualBlocks");
                    declarations.setBoolean("presetActive", false);
                    declarations.setBoolean("rangeOnly", true);
                    if (trigger == null || trigger.getItem() == null) throw new IOException("原生投影参数无效。");
                    plan.declarations = openNativePreview(
                        controllerId,
                        facing,
                        canonicalTrigger(trigger),
                        declarations);
                    plan.phase = 10;
                } else plan.phase = 8;
                return plan;
            } catch (IOException | RuntimeException | LinkageError broken) {
                plan.close();
                throw broken;
            }
        }
        HologramNativeTargetPlan plan = begin(controllerId, facing, trigger, config);
        plan.adoptSite(actual, siteSettings);
        if (actual != null && !actual.isEmpty()
            && siteSettings != null
            && siteSettings.getBoolean("siteKnown")
            && config.getInteger("main") == siteSettings.getInteger("main")
            && config.getCompoundTag("channels")
                .equals(siteSettings.getCompoundTag("channels"))
            && (config.getBoolean("presetActive") != siteSettings.getBoolean("presetActive")
                || !config.getCompoundTag("hatchProfile")
                    .equals(siteSettings.getCompoundTag("hatchProfile"))
                || !config.getTagList("nativeHatchChoices", 10)
                    .equals(siteSettings.getTagList("nativeHatchChoices", 10))))
            plan.requireSameSiteShape = true;
        return plan;
    }

    private void adoptSite(List<Cell> actual, NBTTagCompound siteSettings) {
        inheritedSite = actual == null ? Collections.emptyList() : actual;
        inheritedSettings = siteSettings == null ? null : (NBTTagCompound) siteSettings.copy();
        if (inheritedSettings == null || !inheritedSettings.getBoolean("siteKnown"))
            inheritedSite = Collections.emptyList();
        inheritedCursor = inheritedSite.iterator();
        if (inheritedSettings != null) {
            editedSiteMain = configuration.getInteger("main") != inheritedSettings.getInteger("main");
            NBTTagCompound before = inheritedSettings.getCompoundTag("channels"),
                after = configuration.getCompoundTag("channels");
            java.util.Set<String> names = new java.util.HashSet<>();
            for (Object name : before.func_150296_c()) names.add((String) name);
            for (Object name : after.func_150296_c()) names.add((String) name);
            for (String name : names)
                if (!java.util.Objects.equals(before.getTag(name), after.getTag(name))) editedSiteChannels.add(name);
        }
    }

    public boolean ready() {
        return phase == 6;
    }

    void collectFinalizedRows(java.util.function.Consumer<Cell> consumer) {
        if (phase == 6 || !cells.isEmpty() || finalizedRow != null)
            throw new IllegalStateException("Native rows already collected");
        finalizedRow = java.util.Objects.requireNonNull(consumer);
    }

    /** Advances only the current request, on its original logical thread, using the caller's deadline. */
    public boolean advance(long deadline) throws IOException {
        if (ready()) return true;
        if (closed) throw new IOException("原生目标已取消。");
        try {
            while (System.nanoTime() < deadline) {
                switch (phase) {
                    case 10 -> {
                        if (!declarations.advance(deadline)) return false;
                        if (!configuration.getBoolean("footprintOnly")) declarations.checkTargetStructure();
                        phase = 8;
                    }
                    case 8 -> {
                        if (inheritedCursor.hasNext()) seedRetainedCell(inheritedCursor.next());
                        else {
                            inheritedCursor = null;
                            if (declarations != null) {
                                declarations.close();
                                declarations = null;
                            }
                            if (!retainedMaterialChannels.containsAll(editedSiteChannels)) {
                                beginGuardedTemplate();
                                continue;
                            }
                            if (retainedMaterialEdits == null) beginRetainedHatchEdits();
                            else {
                                materialEditCursor = retainedMaterialEdits.iterator();
                                retainedMaterialEdits = null;
                                phase = 11;
                            }
                        }
                    }
                    case 11 -> {
                        if (materialEditCursor.hasNext()) editRetainedMaterial(materialEditCursor.next());
                        else {
                            materialEditCursor = null;
                            beginRetainedHatchEdits();
                        }
                    }
                    case 9 -> {
                        if (hatchEditCursor.hasNext()) editRetainedHatch(hatchEditCursor.next());
                        else {
                            hatchEditCursor = null;
                            retainedSimulation.checkStructure();
                            inheritedSite = Collections.emptyList();
                            phase = 7;
                        }
                    }
                    case 7 -> {
                        if (frozenCursor.hasNext()) {
                            Cell cell = frozenCursor.next();
                            if (cell.dx() == 0 && cell.dy() == 0 && cell.dz() == 0) continue;
                            if (!editedHatches.isEmpty())
                                cell = editedHatches.getOrDefault(new Offset(cell.dx(), cell.dy(), cell.dz()), cell);
                            appendCell(cell);
                        } else {
                            frozenCursor = null;
                            phase = 4;
                        }
                    }
                    case 0 -> {
                        if (!nativeRun.advance(deadline)) return false;
                        channels = nativeRun.channels();
                        definition = nativeRun.definition();
                        controller = (BaseMetaTileEntity) nativeRun.targetController();
                        context = nativeRun.targetContext();
                        world = nativeRun.targetWorld();
                        phase++;
                    }
                    case 1 -> {
                        if (!applySiteBlocks(deadline)) return false;
                        if (topologyAnchor != null) {
                            if (!inheritTopologyMembers(deadline)) return false;
                            boolean formed = topologyProvider && nativeRun.hasNativePreset()
                                ? nativeRun.hasRequiredPresetHatches()
                                : nativeRun.checkTargetStructure();
                            if (!formed) throw new IOException("新结构未通过原生检查，请调整结构或仓室。");
                            topologyAnchor = null;
                            topologyMembers = null;
                            topologyShellChoices = null;
                        } else if (!configuration.getBoolean("footprintOnly")) nativeRun.checkTargetStructure();
                        placementCursor = nativeRun.placements();
                        phase++;
                    }
                    case 2 -> {
                        if (placementCursor.hasNext()) {
                            var placed = placementCursor.next();
                            snapshot(placed.x(), placed.y(), placed.z(), placed);
                        } else {
                            placementCursor = null;
                            visitedCursor = nativeRun.visitedPositions();
                            phase++;
                        }
                    }
                    case 3 -> {
                        if (visitedCursor.hasNext()) {
                            var p = visitedCursor.next();
                            if (!world.hasPlacement(p.x(), p.y(), p.z())) snapshot(p.x(), p.y(), p.z(), null);
                        } else {
                            visitedCursor = null;
                            if (requireSameSiteShape && !remainingSiteShape.isEmpty())
                                throw new IOException("当前主尺寸尚未恢复，新目标会改变现场形状；请先明确主尺寸。");
                            phase++;
                        }
                    }
                    case 4 -> {
                        if (cells.isEmpty()) throw new IOException("原生流程未提供可构建的完整结构足迹。");
                        if (validation != null) validation.requireConfiguredChoices(Collections.emptyList());
                        if (nativeRun != null) nativeRun.close();
                        finalizedRow = null;
                        phase = 6;
                        return true;
                    }
                    default -> throw new IllegalStateException("LOCAL_NATIVE_TARGET_STAGE");
                }
            }
            return false;
        } catch (RuntimeException | LinkageError broken) {
            close();
            throw new IOException("原生投影流程无法生成完整目标。", broken);
        } catch (IOException broken) {
            close();
            throw broken;
        }
    }

    @Override
    public void close() {
        closed = true;
        if (nativeRun != null) nativeRun.close();
        if (retainedSimulation != null) retainedSimulation.close();
        retainedSimulation = null;
        if (declarations != null) declarations.close();
        declarations = null;
        nativeRun = null;
        world = null;
        controller = null;
        context = null;
        placementCursor = null;
        visitedCursor = null;
        frozenCursor = null;
        inheritedCursor = null;
        inheritedSite = Collections.emptyList();
        inheritedSettings = null;
        topologyAnchor = null;
        topologyMembers = null;
        topologyShellChoices = null;
        retainedTiles.clear();
        editedSiteDomains.clear();
        retainedHatches.clear();
        retainedChoiceCells.clear();
        editedHatches.clear();
        hatchEditCursor = null;
        materialEditCursor = null;
        retainedMaterialEdits = null;
        retainedMaterialChannels.clear();
        remainingSiteShape.clear();
        finalizedRow = null;
        if (!ready()) execution.clear();
    }

    private boolean inheritTopologyMembers(long deadline) throws IOException {
        while (topologyMembers.hasNext() && System.nanoTime() < deadline) {
            var member = topologyMembers.next();
            if (member.controller() || member.block() == Blocks.air) continue;
            int dx = member.x() - topologyAnchor.x(), dy = member.y() - topologyAnchor.y(),
                dz = member.z() - topologyAnchor.z();
            int x = controller.xCoord + dx, y = controller.yCoord + dy, z = controller.zCoord + dz;
            if (!world.hasPlacement(x, y, z) || nativeRun.optionalWaterAt(x, y, z)) continue;
            if (member.tile() == null && world.getBlock(x, y, z) == member.block()
                && world.getBlockMetadata(x, y, z) == member.metadata()) continue;
            var offset = new Offset(dx, dy, dz);
            if (siteChoices.containsKey(offset) || topologyShellChoices.contains(offset)) continue;
            if (nativeRun.inheritTopologyMember(x, y, z, member)) retainedTiles.add(offset);
        }
        return !topologyMembers.hasNext();
    }

    private boolean applySiteBlocks(long deadline) throws IOException {
        var inherited = configuration.getTagList("siteActualBlocks", 10);
        if (configuration.getBoolean("footprintOnly")) return true;
        boolean recording = world.edit(true);
        boolean updates = gregtech.api.threads.RunnableMachineUpdate.isCurrentThreadEnabled();
        try {
            gregtech.api.threads.RunnableMachineUpdate.setCurrentThreadEnabled(false);
            while (siteBlockCursor < inherited.tagCount() && System.nanoTime() < deadline) {
                var row = inherited.getCompoundTagAt(siteBlockCursor++);
                int x = Math.addExact(controller.xCoord, row.getInteger("x"));
                int y = Math.addExact(controller.yCoord, row.getInteger("y"));
                int z = Math.addExact(controller.zCoord, row.getInteger("z"));
                Block block = Block.getBlockFromName(row.getString("block"));
                int meta = row.getInteger("meta");
                if (block == null || block == Blocks.air
                    || meta < 0
                    || meta > 15
                    || block.hasTileEntity(meta)
                    || world.isAirBlock(x, y, z)
                    || world.getTileEntity(x, y, z) != null
                    || nativeRun.elementAt(x, y, z) == null) throw new IOException("现场方块采用项不属于已证明的普通原生位置。");
                world.setBlock(x, y, z, block, meta, 0);
                @SuppressWarnings("unchecked")
                IStructureElement<Object> element = (IStructureElement<Object>) nativeRun.elementAt(x, y, z);
                if (!element.check(context, world, x, y, z)) throw new IOException("现场方块未被原生位置接受。");
            }
            if (siteBlockCursor != inherited.tagCount()) return false;
            while (inheritedCursor != null && inheritedCursor.hasNext() && System.nanoTime() < deadline) {
                Cell actual = inheritedCursor.next();
                if (requireSameSiteShape && (actual.dx() != 0 || actual.dy() != 0 || actual.dz() != 0))
                    remainingSiteShape.add(new Offset(actual.dx(), actual.dy(), actual.dz()));
                if (actual.dx() == 0 && actual.dy() == 0 && actual.dz() == 0 || actual.block() == Blocks.air
                    || actual.block()
                        .hasTileEntity(actual.metadata()))
                    continue;
                int x = Math.addExact(controller.xCoord, actual.dx()),
                    y = Math.addExact(controller.yCoord, actual.dy()),
                    z = Math.addExact(controller.zCoord, actual.dz());
                if (world.isAirBlock(x, y, z) || world.getTileEntity(x, y, z) != null) continue;
                IStructureElement<?> element = nativeRun.elementAt(x, y, z);
                if (element != null && editedSiteDomain(element)) continue;
                if (world.getBlock(x, y, z) == actual.block() && world.getBlockMetadata(x, y, z) == actual.metadata())
                    continue;
                if (element == null) throw new IOException("原生声明无法证明未编辑现场材料的位置，已保留原目标。");
                if (actual.material() != null) world.materialSelected(actual.material(), true);
                world.setBlock(x, y, z, actual.block(), actual.metadata(), 0);
                if (actual.material() != null) world.materialSelected(actual.material(), false);
                @SuppressWarnings("unchecked")
                IStructureElement<Object> checked = (IStructureElement<Object>) element;
                if (!checked.check(context, world, x, y, z)) throw new IOException("未编辑的现场材料未被新原生位置接受。");
            }
            if (inheritedCursor != null && inheritedCursor.hasNext()) return false;
            inheritedCursor = null;
            inheritedSite = Collections.emptyList();
            return true;
        } finally {
            gregtech.api.threads.RunnableMachineUpdate.setCurrentThreadEnabled(updates);
            world.edit(recording);
        }
    }

    private boolean editedSiteDomain(IStructureElement<?> element) {
        Boolean cached = editedSiteDomains.get(element);
        if (cached != null) return cached;
        java.util.Collection<String> channels = element.getChannels();
        boolean edited = false;
        if (channels != null) for (String channel : channels) {
            if (editedSiteChannels.contains(channel) || editedSiteMain && !configuration.getCompoundTag("channels")
                .hasKey(channel, 3)) {
                edited = true;
                break;
            }
        }
        if (editedSiteMain && (channels == null || channels.isEmpty())) edited = true;
        editedSiteDomains.put(element, edited);
        return edited;
    }

    /** Explicit edits may use one ordinary native generation, but an unknown main must not shrink its site. */
    private void beginGuardedTemplate() throws IOException {
        HologramNativeTargetPlan generated = begin(controllerId, facing, trigger, configuration);
        retainedSimulation.close();
        retainedSimulation = null;
        controller = generated.controller;
        context = generated.context;
        world = generated.world;
        nativeRun = generated.nativeRun;
        validation = generated.validation;
        generated.nativeRun = null;
        inheritedCursor = inheritedSite.iterator();
        frozenCursor = null;
        retainedSiteFootprint = false;
        retainedHatches.clear();
        retainedChoiceCells.clear();
        editedHatches.clear();
        retainedMaterialChannels.clear();
        retainedMaterialEdits = null;
        requireSameSiteShape = true;
        phase = 0;
    }

    private void beginRetainedHatchEdits() {
        hatchEditCursor = siteChoices.values()
            .iterator();
        phase = 9;
    }

    /** The proved footprint is seeded once, within advance's existing per-cell deadline. */
    private void seedRetainedCell(Cell cell) throws IOException {
        if (cell.dx() == 0 && cell.dy() == 0 && cell.dz() == 0 || cell.block() == Blocks.air) return;
        int x = Math.addExact(controller.xCoord, cell.dx()), y = Math.addExact(controller.yCoord, cell.dy()),
            z = Math.addExact(controller.zCoord, cell.dz());
        ItemStack material = cell.material();
        if (material != null) world.materialSelected(material, true);
        try {
            world.setBlock(x, y, z, cell.block(), cell.metadata(), 0);
        } finally {
            if (material != null) world.materialSelected(material, false);
        }
        IStructureElement<?> element = cell.element();
        if (element == null && declarations != null) element = declarations.elementAt(x, y, z);
        if (element != null) {
            var p = new HologramProjectorSimulation.Position(x, y, z);
            retainedSimulation.elements.put(p, element);
            retainedSimulation.signals.put(p, trigger);
            if (!editedSiteChannels.isEmpty()) {
                var declaredChannels = element.getChannels();
                if (declaredChannels != null) retainedMaterialChannels.addAll(declaredChannels);
                if (!cell.block()
                    .hasTileEntity(cell.metadata()) && editedSiteDomain(element)) {
                    if (retainedMaterialEdits == null) retainedMaterialEdits = new ArrayList<>();
                    retainedMaterialEdits.add(cell);
                }
            }
        }
        if (HologramCellPolicy.hatchTier(material) == Integer.MAX_VALUE) {
            if (!siteChoices.isEmpty()) {
                Offset at = new Offset(cell.dx(), cell.dy(), cell.dz());
                if (siteChoices.containsKey(at)) retainedChoiceCells.put(at, cell);
            }
            return;
        }
        if (retainedHatches.size() >= 128) throw new IOException("现场仓室超过限制。");
        BaseMetaTileEntity hatch = new BaseMetaTileEntity();
        hatch.setWorldObj(world);
        hatch.xCoord = x;
        hatch.yCoord = y;
        hatch.zCoord = z;
        hatch.setInitialValuesAsNBT(null, (short) material.getItemDamage());
        hatch.setFrontFacing(net.minecraftforge.common.util.ForgeDirection.getOrientation(cell.facing()));
        if (hatch.getMetaTileEntity() == null || hatch.getFrontFacing()
            .ordinal() != cell.facing()) throw new IOException("现场仓室无法建立独立的原生方向实例。");
        world.setTileEntity(x, y, z, hatch);
        retainedHatches.put(
            new Offset(cell.dx(), cell.dy(), cell.dz()),
            new Cell(
                cell.dx(),
                cell.dy(),
                cell.dz(),
                cell.block(),
                cell.metadata(),
                material,
                cell.facing(),
                cell.display(),
                cell.tileData(),
                element,
                trigger,
                cell.requiredAir()));
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private void editRetainedMaterial(Cell previous) throws IOException {
        var p = new HologramProjectorSimulation.Position(
            controller.xCoord + previous.dx(),
            controller.yCoord + previous.dy(),
            controller.zCoord + previous.dz());
        IStructureElement element = retainedSimulation.elements.get(p);
        var offered = retainedSimulation.probe.query(element, p, trigger);
        if (offered == null || offered.getStacks() == null) throw new IOException("原生材料域没有提供确定的替换材料。");
        ItemStack material = null;
        for (ItemStack stack : offered.getStacks())
            if (stack != null && HologramCellPolicy.hatchTier(stack) == Integer.MAX_VALUE) {
                material = stack;
                break;
            }
        if (material == null || !retainedSimulation.probe.place(material, p)
            || !element.check(context, world, p.x(), p.y(), p.z())) throw new IOException("新材料未被现场原生位置接受。");
        Offset at = new Offset(previous.dx(), previous.dy(), previous.dz());
        editedHatches.put(
            at,
            new Cell(
                previous.dx(),
                previous.dy(),
                previous.dz(),
                world.getBlock(p.x(), p.y(), p.z()),
                world.getBlockMetadata(p.x(), p.y(), p.z()),
                material.copy(),
                -1,
                null,
                null,
                element,
                trigger,
                false));
    }

    @SuppressWarnings("unchecked")
    private void editRetainedHatch(NBTTagCompound row) throws IOException {
        Offset at = new Offset(row.getInteger("x"), row.getInteger("y"), row.getInteger("z"));
        Cell previous = retainedHatches.get(at);
        if (previous == null) previous = retainedChoiceCells.get(at);
        if (previous == null) throw new IOException("所选仓室不属于完整现场足迹。");
        boolean existingHatch = HologramCellPolicy.hatchTier(previous.material()) != Integer.MAX_VALUE;
        boolean changedModel = !existingHatch || previous.material()
            .getItemDamage() != row.getInteger("id");
        int direction = row.hasKey("facing", 3) ? row.getInteger("facing") : previous.facing();
        if (direction < 0) direction = previous.facing();
        if (direction == previous.facing() && !changedModel) return;
        if (direction > 5) throw new IOException("仓室方向无效。");
        int x = controller.xCoord + at.x(), y = controller.yCoord + at.y(), z = controller.zCoord + at.z();
        var p = new HologramProjectorSimulation.Position(x, y, z);
        IStructureElement<?> element = retainedSimulation.elements.get(p);
        if (element == null && changedModel) throw new IOException("此仓室位置缺少新型号的原生声明证明。");
        if (!existingHatch && retainedHatches.size() >= 128) throw new IOException("现场仓室超过限制。");
        ItemStack material = previous.material();
        if (changedModel) {
            material = new ItemStack(GregTechAPI.sBlockMachines, 1, row.getInteger("id"));
            if (HologramCellPolicy.hatchTier(material) == Integer.MAX_VALUE
                || !retainedSimulation.probe.place(material, new HologramProjectorSimulation.Position(x, y, z)))
                throw new IOException("所选仓室型号无法原生放置。");
        }
        BaseMetaTileEntity hatch = (BaseMetaTileEntity) world.getTileEntity(x, y, z);
        if (direction < 0) direction = hatch.getFrontFacing()
            .ordinal();
        hatch.setFrontFacing(net.minecraftforge.common.util.ForgeDirection.getOrientation(direction));
        if (hatch.getFrontFacing()
            .ordinal() != direction) throw new IOException("仓室原生接口拒绝此方向。");
        if (element == null) {
            if (cpw.mods.fml.common.FMLCommonHandler.instance()
                .getEffectiveSide()
                .isServer()) throw new IOException("服务端缺少此仓室的原生位置证明。");
        } else if (!((IStructureElement<Object>) element).check(context, world, x, y, z))
            throw new IOException("仓室新方向未被现场原生位置接受。");
        NBTTagCompound display = changedModel ? HologramDisplaySnapshot.projection(hatch)
            : previous.display() == null ? null
                : (NBTTagCompound) previous.display()
                    .copy();
        if (display != null) display.setInteger("facing", direction);
        NBTTagCompound data = changedModel || previous.tileData() == null ? null
            : (NBTTagCompound) previous.tileData()
                .copy();
        if (data != null && data.hasKey("mFacing")) data.setByte("mFacing", (byte) direction);
        Cell edited = new Cell(
            previous.dx(),
            previous.dy(),
            previous.dz(),
            world.getBlock(x, y, z),
            world.getBlockMetadata(x, y, z),
            material,
            direction,
            display,
            data,
            element,
            previous.trigger(),
            previous.requiredAir());
        editedHatches.put(at, edited);
        retainedHatches.put(at, edited);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private void snapshot(int x, int y, int z, HologramNativePreviewWorld.Placement placement) throws IOException {
        Offset offset = new Offset(x - controller.xCoord, y - controller.yCoord, z - controller.zCoord);
        Cell cell = readTargetCell(x, y, z, offset, siteChoices.get(offset), placement, true);
        if (cell == null) return;
        if (nativeRun.hasNativePreset() && nativeRun.hatchSlotAt(x, y, z))
            presetIndices.put(new Offset(cell.dx(), cell.dy(), cell.dz()), cells.size());
        if (validation != null) validation.recordConfiguredChoice(cell);
        appendCell(cell);
        HologramBlueprintLimits.require(1L + cells.size());
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private Cell readTargetCell(int x, int y, int z, Offset p, NBTTagCompound site,
        HologramNativePreviewWorld.Placement placement, boolean initial) throws IOException {
        if (p.x() == 0 && p.y() == 0 && p.z() == 0) return null;
        boolean footprintOnly = configuration.getBoolean("footprintOnly");
        Block block = placement == null ? world.getBlock(x, y, z) : placement.block();
        int meta = placement == null ? world.getBlockMetadata(x, y, z) : placement.meta();
        if (nativeRun.optionalWaterAt(x, y, z)) return null;
        TileEntity tile = placement == null ? world.getTileEntity(x, y, z) : placement.tile();
        // The native session retains declarations for position-specific editing. Ordinary finalized rows can
        // also be the immutable execution rows because they do not carry native tile or resolver state.
        boolean shareExecution = initial && finalizedRow != null && collectExecution && tile == null && site == null;
        IStructureElement element = !shareExecution || block == Blocks.air ? nativeRun.elementAt(x, y, z) : null;
        if (block == Blocks.air) {
            var declaredAir = nativeRun.topologyAirAt(x, y, z);
            if (declaredAir != null) element = declaredAir;
        }
        if (formedDisplay && element == null) return null;
        boolean air = block == Blocks.air && element != null
            && element.check(context, world, x, y, z)
            && HologramElementCatalog.nativeAir(element);
        if (block == Blocks.air && !air) return null;
        if (initial && requireSameSiteShape && !remainingSiteShape.remove(p))
            throw new IOException("当前主尺寸尚未恢复，新目标会改变现场形状；请先明确主尺寸。");
        ItemStack item = air ? null : world.materialAt(x, y, z);
        int direction = -1;
        NBTTagCompound display = null, data = null;
        if (tile != null) {
            if (!footprintOnly && !retainedTiles.contains(p)) {
                data = new NBTTagCompound();
                tile.writeToNBT(data);
                display = HologramDisplaySnapshot.projection(tile);
            }
            if (tile instanceof IGregTechTileEntity gt) {
                if (item == null) item = new ItemStack(block, 1, gt.getMetaTileID());
                direction = gt.getFrontFacing()
                    .ordinal();
            }
        }
        if (!air && item == null) {
            item = HologramBlockIdentity.materialStack(block, meta);
            if (item != null
                && item.getItem() instanceof com.gtnewhorizon.structurelib.structure.ISpecialItemBlock special)
                item.setItemDamage(special.getItemMetaFromBlockMeta(block, meta));
        }
        if (!footprintOnly && site != null
            && site.hasKey("display", 10)
            && tile instanceof IGregTechTileEntity gt
            && gt.getMetaTileID() == site.getInteger("id")) {
            var generated = display;
            display = (NBTTagCompound) site.getCompoundTag("display")
                .copy();
            if (generated != null && nativeRun.hasNativePreset())
                for (String key : new String[] { "texturePage", "textureIndex" })
                    if (generated.hasKey(key, 3)) display.setInteger(key, generated.getInteger(key));
            display.setInteger("facing", direction);
            if (data != null) for (String name : new String[] { "texturePage", "textureIndex", "color" })
                if (display.hasKey(name, 3)) data.setInteger(name, display.getInteger(name));
        }
        return new Cell(
            p.x(),
            p.y(),
            p.z(),
            block,
            meta,
            item,
            direction,
            display,
            data,
            shareExecution ? null : element,
            shareExecution ? null : nativeRun.triggerAt(x, y, z),
            air,
            shareExecution);
    }

    private void appendCell(Cell cell) {
        cells.add(cell);
        if (collectExecution) execution.add(cell.execution());
        if (!cell.requiredAir && (cell.material == null || cell.material.getItem() == null))
            executionMaterialsPresent = false;
        if (finalizedRow != null) finalizedRow.accept(cell);
    }

    boolean executionMaterialsPresent() {
        return !formedDisplay && executionMaterialsPresent;
    }

    String selectionResult(NBTTagCompound settings) {
        var profile = settings.getCompoundTag("hatchProfile");
        return nativeRun != null && HologramHatchPreferences.applyingProfile(settings)
            ? nativeRun.selectionResult(profile)
            : "";
    }

    void installedHatchSource(java.util.function.Function<Offset, HologramProjectorProbe.InstalledHatch> source) {
        if (nativeRun != null) nativeRun.installedHatchSource(source);
    }

    boolean retainsProvedSiteFootprint() {
        return complete() && retainsSiteWhileCollecting();
    }

    boolean retainsSiteWhileCollecting() {
        return retainedSiteFootprint || requireSameSiteShape;
    }

    /** Existing mixin seams delegate into the shared native runner. */
    static void piece(IStructureDefinition<?> definition, Object context, ItemStack trigger, World world) {
        HologramNativeStructurePreview.piece(definition, context, trigger, world);
    }

    static void piece(Object context, ItemStack signal) {
        HologramNativeStructurePreview.piece(context, signal);
    }

    static boolean consumesHint(World world) {
        return HologramNativeStructurePreview.consumesHint(world);
    }

    static String position(int x, int y, int z) {
        return x + "," + y + "," + z;
    }

    public List<Cell> cells() {
        return revisedPresetCells.isEmpty() ? Collections.unmodifiableList(cells)
            : replaceCells(cells, revisedPresetCells);
    }

    /** The already collected, immutable execution rows survive closing their private simulation. */
    public List<Cell> executionCells() {
        return complete() ? revisedExecution == null ? executionView : revisedExecution : Collections.emptyList();
    }

    boolean canRevisePreset() {
        return complete() && !closed && nativeRun != null && nativeRun.hasNativePreset() && !presetIndices.isEmpty();
    }

    void revisePreset(NBTTagCompound settings, java.util.function.Consumer<java.util.Map<Integer, Cell>> install)
        throws IOException {
        var requested = new java.util.HashMap<Offset, NBTTagCompound>();
        var pins = settings.getTagList("nativeHatchChoices", 10);
        for (int i = 0; i < pins.tagCount(); i++) {
            var pin = pins.getCompoundTagAt(i);
            requested.put(new Offset(pin.getInteger("x"), pin.getInteger("y"), pin.getInteger("z")), pin);
        }
        nativeRun.reviseNativePreset(settings, positions -> {
            java.util.Map<Integer, Cell> changed = new java.util.LinkedHashMap<>();
            java.util.Map<Integer, Cell> next = new java.util.HashMap<>(revisedPresetCells);
            for (var at : positions) {
                var offset = new Offset(
                    at.x() - controller.xCoord,
                    at.y() - controller.yCoord,
                    at.z() - controller.zCoord);
                Integer index = presetIndices.get(offset);
                if (index == null) throw new IOException("原生仓室更新改变了已定稿的结构范围。");
                Cell cell = readTargetCell(at.x(), at.y(), at.z(), offset, requested.get(offset), null, false);
                if (cell == null || cell.requiredAir()) throw new IOException("原生仓室更新改变了已定稿的结构范围。");
                changed.put(index, cell);
                var original = cells.get(index);
                if (cell.block() == original.block() && cell.metadata() == original.metadata()
                    && cell.facing() == original.facing()
                    && ItemStack.areItemStacksEqual(cell.material(), original.material())
                    && java.util.Objects.equals(cell.tileData(), original.tileData())) next.remove(index);
                else next.put(index, cell);
            }
            install.accept(changed);
            revisedPresetCells = Collections.unmodifiableMap(next);
            if (collectExecution) {
                java.util.Map<Integer, Cell> detached = new java.util.HashMap<>();
                next.forEach((index, cell) -> detached.put(index, cell.execution()));
                revisedExecution = detached.isEmpty() ? null : execution.revised(detached);
            }
        });
    }

    private static List<Cell> replaceCells(List<Cell> base, java.util.Map<Integer, Cell> replacements) {
        return Collections.unmodifiableList(new java.util.AbstractList<Cell>() {

            @Override
            public Cell get(int index) {
                Cell replacement = replacements.get(index);
                return replacement == null ? base.get(index) : replacement;
            }

            @Override
            public int size() {
                return base.size();
            }
        });
    }

    String diagnostics() {
        return nativeRun == null ? "retainedSite=true cells=" + cells.size()
            : nativeRun.diagnostics() + " cells=" + cells.size() + " nativeSlots=" + presetIndices.size();
    }

    public java.util.Set<Offset> footprint() {
        java.util.Set<Offset> result = new java.util.LinkedHashSet<>();
        for (Cell cell : cells) result.add(new Offset(cell.dx(), cell.dy(), cell.dz()));
        return Collections.unmodifiableSet(result);
    }

    public boolean nativeFormed() {
        return context instanceof MTEMultiBlockBase machine && machine.mMachine;
    }

    public boolean complete() {
        return ready() && failure.isEmpty();
    }

    public String failure() {
        return failure;
    }

    NBTTagCompound configuration() {
        return (NBTTagCompound) configuration.copy();
    }

    IStructureDefinition<?> definition() {
        return definition;
    }

    IStructureElement<?> elementAtOffset(int dx, int dy, int dz) {
        return nativeRun == null ? null
            : nativeRun.elementAt(controller.xCoord + dx, controller.yCoord + dy, controller.zCoord + dz);
    }

    boolean retainedTileAt(int dx, int dy, int dz) {
        return !retainedTiles.isEmpty() && retainedTiles.contains(new Offset(dx, dy, dz));
    }

    int facingMask(int dx, int dy, int dz, ItemStack sample) throws IOException {
        if (controller == null || HologramCellPolicy.hatchTier(sample) == Integer.MAX_VALUE) return 0;
        if (nativeRun == null) {
            var p = new HologramProjectorSimulation.Position(
                controller.xCoord + dx,
                controller.yCoord + dy,
                controller.zCoord + dz);
            if (retainedSimulation.elements.containsKey(p)) return retainedSimulation.probe.facingMask(p, sample);
            Cell previous = retainedHatches.get(new Offset(dx, dy, dz));
            if (previous == null || !HologramValues.sameMaterial(previous.material(), sample)) return 0;
            BaseMetaTileEntity hatch = (BaseMetaTileEntity) world
                .getTileEntity(controller.xCoord + dx, controller.yCoord + dy, controller.zCoord + dz);
            int mask = 0;
            for (net.minecraftforge.common.util.ForgeDirection direction : net.minecraftforge.common.util.ForgeDirection.VALID_DIRECTIONS)
                if (hatch.getMetaTileEntity()
                    .isFacingValid(direction)) mask |= 1 << direction.ordinal();
            return mask;
        }
        return nativeRun.facingMask(controller.xCoord + dx, controller.yCoord + dy, controller.zCoord + dz, sample);
    }

    Object context() {
        return context;
    }

    TileEntity controller() {
        return controller;
    }

    HologramChannelTrace.Report channels() {
        return channels;
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    List<ItemStack> offers(Cell cell) {
        if (nativeRun == null) {
            var p = new HologramProjectorSimulation.Position(
                controller.xCoord + cell.dx(),
                controller.yCoord + cell.dy(),
                controller.zCoord + cell.dz());
            IStructureElement<?> element = retainedSimulation.elements.get(p);
            if (element != null) return retainedSimulation.probe.selectedOffers(element, p, trigger);
            Cell installed = retainedHatches.get(new Offset(cell.dx(), cell.dy(), cell.dz()));
            if (installed == null || installed.material() == null) return Collections.emptyList();
            return Collections.singletonList(
                installed.material()
                    .copy());
        }
        if (cell.executionDetached()) return offersAtOffset(cell.dx(), cell.dy(), cell.dz());
        return nativeRun.nativeOffers(
            cell.element(),
            controller.xCoord + cell.dx(),
            controller.yCoord + cell.dy(),
            controller.zCoord + cell.dz(),
            cell.trigger());
    }

    List<ItemStack> offersAtOffset(int dx, int dy, int dz) {
        if (nativeRun == null) return Collections.emptyList();
        int x = controller.xCoord + dx, y = controller.yCoord + dy, z = controller.zCoord + dz;
        return nativeRun.nativeOffers(nativeRun.elementAt(x, y, z), x, y, z, nativeRun.triggerAt(x, y, z));
    }

    boolean acceptsHatchChoice(int dx, int dy, int dz, ItemStack stack) {
        if (nativeRun != null) return nativeRun.acceptsHatchChoice(dx, dy, dz, stack);
        if (retainedSimulation == null) return false;
        var p = new HologramProjectorSimulation.Position(
            controller.xCoord + dx,
            controller.yCoord + dy,
            controller.zCoord + dz);
        return retainedSimulation.probe.selectedOffers(retainedSimulation.elements.get(p), p, trigger)
            .stream()
            .anyMatch(candidate -> HologramValues.sameMaterial(candidate, stack));
    }

    ItemStack defaultCasingAt(int dx, int dy, int dz) {
        return nativeRun == null ? null : nativeRun.defaultCasingAt(dx, dy, dz);
    }

    Set<Offset> hatchPlacementCandidates(ItemStack stack) {
        if (nativeRun != null) return nativeRun.hatchPlacementCandidates(stack);
        return retainedSimulation == null ? Collections.emptySet()
            : retainedSimulation.probe.hatchPlacementCandidates(stack);
    }

    /** Compatibility event seam for detached contracts; production has one shared listener. */
    public static final class Listener {

        @SubscribeEvent
        public void visit(StructureElementVisitedEvent event) {
            new HologramNativeStructurePreview.VisitedListener().elementVisited(event);
        }
    }
}
