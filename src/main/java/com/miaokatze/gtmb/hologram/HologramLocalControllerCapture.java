// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.World;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.EmptyChunk;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.gtnewhorizon.structurelib.StructureLibAPI;
import com.gtnewhorizon.structurelib.alignment.IAlignment;
import com.gtnewhorizon.structurelib.alignment.IAlignmentProvider;
import com.gtnewhorizon.structurelib.alignment.constructable.ChannelDataAccessor;
import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.gtnewhorizon.structurelib.alignment.constructable.IMultiblockInfoContainer;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.miaokatze.gtmb.api.StructureSources;

import gregtech.api.GregTechAPI;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.common.blocks.ItemMachines;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

/** Read-only declaration and loaded client data for the original workbench. */
public final class HologramLocalControllerCapture implements AutoCloseable {

    private final Thread owner = Thread.currentThread();
    private final TileEntity tile;
    private final World world;
    private final int dimension, x, y, z, side;
    private final Object liveContext;
    private final Block controllerBlock;
    private final int controllerMeta;
    private final int controllerId;
    private final ExtendedFacing facing;
    private final String title;
    private final String session, generation;
    private NBTTagList rows;
    private List<HologramControllerTarget.Cell> targetCells;
    private final Map<Integer, HologramControllerTarget.Cell> editedPresetRows = new HashMap<>();
    private final java.util.Set<Integer> nativeHatchRows = new java.util.LinkedHashSet<>();
    private List<HologramControllerTarget.Cell> indexedTargetRows;
    private Runnable targetRowIndex;
    private int targetCellCount;
    private HologramNativeMaterialDelta.Builder materialDelta;
    private HologramNativeMaterialDelta executionDemand;
    private HologramNativeMaterialDelta.Builder priorRecovery;
    private PriorCellLookup priorSite;
    private long compactTargetRevision;
    private HologramNativeTargetSnapshot compactTarget;
    private int sitePresent, siteUnknown, siteHatches, siteMissing, siteDifferent, siteMatching;
    private boolean targetPublished;
    private HologramNativePresetIndex presetIndex;
    private final Map<IStructureElement<?>, Map<HologramBlueprintResources.ExactKey, Integer>> facingMasks = new IdentityHashMap<>();
    private final HologramLocalControllerSite site = new HologramLocalControllerSite();
    private HologramInstalledControllerShape installedShape;
    private List<HologramControllerTarget.Cell> installedCells;
    private it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<HologramControllerTarget.Cell> installedOverlap;
    private HologramControllerTarget.Cell previewAnchor;
    private int installedNonAir, installedUnknown, installedHatches;
    private final NBTTagCompound settings;
    private final ItemStack trigger;
    private final boolean alreadyDetached;
    private final boolean nativeWorkflow;
    private MTEEnhancedMultiBlockBase<?> detached;
    private TileEntity detachedTile;
    private Object detachedContext;
    private HologramCapture capture;
    private HologramNativeStructurePreview nativePreview;
    private HologramNativeTargetPlan nativeTarget;
    private List<HologramNativeTargetPlan.Cell> adoptedSite = java.util.Collections.emptyList();
    private NBTTagCompound adoptedSiteSettings;
    private HologramNativeHatchChooser sourceCandidates;
    private final HologramDeclarationAdapters.Bindings presetDeclarations = new HologramDeclarationAdapters.Bindings();
    private Iterator<HologramCapture.Cell> declared;
    private Iterator<HologramNativePreviewWorld.Placement> nativePlacements;
    private HologramChannelTrace.Report report;
    private NBTTagList publishedCapabilities;
    private boolean geometryReady;
    private final Long2ObjectOpenHashMap<Chunk> clientChunks = new Long2ObjectOpenHashMap<>();
    private boolean borrowingClientChunks;
    private final long openedAt = System.nanoTime();
    private StructureSources.ReadSet reuseProof;
    private boolean complete;

    /** Class/registration check only; resolving a constructable belongs to the detached source. */
    public static boolean supports(TileEntity tile) {
        return HologramStructureDiscovery.supportsLocal(tile);
    }

    public static long formedStructureState(TileEntity tile) {
        return HologramStructureDiscovery.context(tile) instanceof MTEEnhancedMultiBlockBase<?>machine
            ? HologramFormedStructure.state(machine)
            : 0;
    }

    public HologramLocalControllerCapture(TileEntity tile, int dimension, int side) {
        this(tile, dimension, side, null, toolSettings(null), "");
    }

    public HologramLocalControllerCapture(TileEntity tile, int dimension, int side, ItemStack tool,
        NBTTagCompound settings, String session) {
        this(tile, dimension, side, tool, settings, session, null);
    }

    public HologramLocalControllerCapture(TileEntity tile, int dimension, int side, ItemStack tool,
        NBTTagCompound settings, String session, List<HologramNativeTargetPlan.Cell> actual,
        NBTTagCompound siteSettings) {
        this(tile, dimension, side, tool, settings, session);
        adoptSite(actual, siteSettings);
    }

    /** Attach the already frozen site without preparing geometry or copying its potentially large cell list. */
    public void adoptSite(List<HologramNativeTargetPlan.Cell> actual, NBTTagCompound siteSettings) {
        if (Thread.currentThread() != owner || complete
            || geometryReady
            || nativeTarget != null
            || capture != null
            || nativePreview != null
            || declared != null
            || nativePlacements != null)
            throw new IllegalStateException("Native site must be adopted before declaration preparation");
        adoptedSite = actual == null ? java.util.Collections.emptyList() : actual;
        adoptedSiteSettings = siteSettings == null ? null : (NBTTagCompound) siteSettings.copy();
    }

    @FunctionalInterface
    public interface PriorCellLookup {

        void subtract(HologramNativeMaterialDelta.Builder recovery, int dx, int dy, int dz);
    }

    /** A proved site's existing recovery groups are reduced against the next result during its normal collection. */
    public void adoptSiteRecovery(NBTTagCompound installedSnapshot, PriorCellLookup lookup) {
        if (geometryReady || targetPublished
            || lookup == null
            || installedSnapshot == null
            || !installedSnapshot.hasKey("nativeSiteRecoveryRows", 9)) return;
        priorRecovery = HologramNativeMaterialDelta.Builder.installedRecovery(installedSnapshot);
        priorSite = lookup;
    }

    private HologramLocalControllerCapture(TileEntity tile, int dimension, int side, ItemStack tool,
        NBTTagCompound settings, String session, ExtendedFacing detachedFacing) {
        this.tile = tile;
        this.world = tile.getWorldObj();
        this.dimension = dimension;
        this.x = tile.xCoord;
        this.y = tile.yCoord;
        this.z = tile.zCoord;
        this.side = side;
        this.session = session.isEmpty() ? "local-controller:" + UUID.randomUUID() : session;
        generation = session.isEmpty() ? this.session : "local-controller:" + UUID.randomUUID();
        this.settings = (NBTTagCompound) settings.copy();
        alreadyDetached = detachedFacing != null;
        liveContext = HologramStructureDiscovery.context(tile);
        controllerBlock = world == null || !world.blockExists(x, y, z) ? Blocks.air : world.getBlock(x, y, z);
        controllerMeta = controllerBlock == Blocks.air ? 0 : world.getBlockMetadata(x, y, z);
        controllerId = tile instanceof IGregTechTileEntity gt ? gt.getMetaTileID() : -1;
        nativeWorkflow = !alreadyDetached && controllerId >= 0
            && HologramStructureDiscovery.constructable(
                tile,
                liveContext,
                side) instanceof com.gtnewhorizon.structurelib.alignment.constructable.ISurvivalConstructable;
        this.trigger = nativeWorkflow
            ? HologramNativeTargetPlan
                .canonicalTrigger(this.settings.getInteger("main"), this.settings.getCompoundTag("channels"))
            : previewTrigger(tool, this.settings);
        facing = alreadyDetached ? detachedFacing
            : nativeWorkflow ? nativeFacing(tile, liveContext, side) : facing(tile, liveContext, side);
        title = liveContext instanceof MTEEnhancedMultiBlockBase<?>machine ? machine.getLocalName()
            : controllerBlock.getLocalizedName();
    }

    /** A file-owned controller uses the same preview execution and coordinate conversion as a live target. */
    static HologramLocalControllerCapture forBlueprint(Block block, int meta, int id, String sourceClass,
        ExtendedFacing orientation, NBTTagCompound controllerState, NBTTagCompound settings) throws IOException {
        if (block == null || block == Blocks.air || id >= GregTechAPI.METATILEENTITIES.length)
            throw new IOException("来源控制器未注册");
        Object prototype = id < 0 ? null : GregTechAPI.METATILEENTITIES[id];
        if (id >= 0 && prototype == null) throw new IOException("来源控制器未注册");
        int anchorY = previewAnchorY(prototype);
        HologramResourceWorld memory = HologramResourceWorld.declarations(block, meta);
        TileEntity copy = block.createTileEntity(memory, meta);
        if (copy == null || copy.getWorldObj() != null && copy.getWorldObj() != memory)
            throw new IOException("来源方块无法创建独立控制器");
        copy.setWorldObj(memory);
        copy.xCoord = 0;
        copy.yCoord = anchorY;
        copy.zCoord = 0;
        copy.blockMetadata = meta;
        memory.tile = copy;

        NBTTagCompound owned = controllerState == null ? new NBTTagCompound() : (NBTTagCompound) controllerState.copy();
        owned.setInteger("x", 0);
        owned.setInteger("y", anchorY);
        owned.setInteger("z", 0);
        if (id >= 0) {
            if (!(copy instanceof BaseMetaTileEntity base)) throw new IOException("来源控制器身份不匹配");
            if (!sourceClass.isEmpty() && !sourceClass.equals(
                prototype.getClass()
                    .getName()))
                throw new IOException("来源控制器身份不匹配");
            String failure = StructureSources.sourceFailure(prototype.getClass());
            if (failure != null) throw new IOException(failure);
            StructureSources.PolicyBinding policy = StructureSources.policy(prototype.getClass());
            base.setInitialValuesAsNBT(
                controllerState == null || policy != null && policy.freshControllerOnly() ? null : owned,
                (short) id);
            Object context = HologramStructureDiscovery.context(copy);
            if (context == prototype || context == null || context.getClass() != prototype.getClass())
                throw new IOException("来源控制器无法创建独立实例");
            if (base.getFrontFacing() != orientation.getDirection()) base.setFrontFacing(orientation.getDirection());
        } else {
            if (copy instanceof IGregTechTileEntity || sourceClass.isEmpty()
                || !sourceClass.equals(
                    copy.getClass()
                        .getName()))
                throw new IOException("来源控制器身份不匹配");
            String failure = StructureSources.sourceFailure(copy.getClass());
            if (failure != null) throw new IOException(failure);
            if (controllerState != null) copy.readFromNBT(owned);
        }
        if (copy.getWorldObj() != memory || copy.xCoord != 0 || copy.yCoord != anchorY || copy.zCoord != 0)
            throw new IOException("来源控制器的独立坐标已变化");
        IAlignment alignment = alignment(copy, HologramStructureDiscovery.context(copy));
        if (alignment != null && alignment.getExtendedFacing() != orientation
            && !alignment.checkedSetExtendedFacing(orientation)) throw new IOException("无法恢复来源控制器的朝向");
        return new HologramLocalControllerCapture(
            copy,
            0,
            orientation.getDirection()
                .ordinal(),
            null,
            settings,
            "",
            orientation);
    }

    /** The native tool stack count is a physical signal, not a previous GTMB planning value. */
    public static int defaultMainSignal(ItemStack tool) {
        return tool == null ? 1 : Math.max(1, tool.stackSize);
    }

    /** New workspaces inherit only physical StructureLib inputs, not a previous GTMB workspace. */
    public static NBTTagCompound toolSettings(ItemStack tool) {
        NBTTagCompound settings = new NBTTagCompound();
        int main = defaultMainSignal(tool);
        NBTTagCompound channels = new NBTTagCompound();
        if (tool != null) ChannelDataAccessor.iterateChannelData(tool)
            .forEach(entry -> { if (entry.getValue() > 0) channels.setInteger(entry.getKey(), entry.getValue()); });
        settings.setInteger("main", main);
        settings.setBoolean("mainExplicit", main != 1);
        settings.setTag("channels", channels);
        return settings;
    }

    public static boolean validSettings(NBTTagCompound settings) {
        return settings.hasKey("main", 3) && settings.getInteger("main") > 0
            && HologramSessionPolicy.validChannels(settings.getCompoundTag("channels"));
    }

    static ItemStack previewTrigger(ItemStack tool, NBTTagCompound settings) {
        ItemStack trigger = tool == null ? new ItemStack(StructureLibAPI.getDefaultHologramItem(), 1)
            : new ItemStack(tool.getItem(), 1, tool.getItemDamage());
        NBTTagCompound copied = new NBTTagCompound();
        if (tool != null && tool.hasTagCompound()) {
            NBTTagCompound held = tool.getTagCompound();
            for (Object key : held.func_150296_c()) {
                String name = (String) key;
                if (!HologramSessionKeys.DRAFT.equals(name)) copied.setTag(
                    name,
                    held.getTag(name)
                        .copy());
            }
        }
        trigger.setTagCompound(copied);
        ChannelDataAccessor.wipeChannelData(trigger);
        trigger.stackSize = settings.getInteger("main");
        NBTTagCompound channels = settings.getCompoundTag("channels");
        for (Object key : channels.func_150296_c()) {
            String name = (String) key;
            ChannelDataAccessor.setChannelData(trigger, name, channels.getInteger(name));
        }
        if (!trigger.hasTagCompound()) trigger.setTagCompound(new NBTTagCompound());
        trigger.getTagCompound()
            .setInteger("gtitHologramMain", trigger.stackSize);
        trigger.getTagCompound()
            .setBoolean("gtitHologramMainExplicit", settings.getBoolean("mainExplicit"));
        return trigger;
    }

    public boolean matches(World current, int dimension) {
        return controllerContextMatches(current, dimension)
            && (installedShape == null || installedShape.matches(liveContext));
    }

    public boolean controllerContextMatches(World current, int dimension) {
        return current == world && current != null
            && (current.isRemote || compactTargetRevision > 0)
            && this.dimension == dimension
            && !tile.isInvalid()
            && current.blockExists(x, y, z)
            && current.getTileEntity(x, y, z) == tile
            && HologramStructureDiscovery.context(tile) == liveContext
            && (!(tile instanceof IGregTechTileEntity gt) || gt.getMetaTileID() == controllerId)
            && (nativeWorkflow ? nativeFacing(tile, liveContext, side) : facing(tile, liveContext, side)) == facing;
    }

    /** A header has the existing projection shape but no server session identity or receipts. */
    public NBTTagCompound opening() {
        NBTTagCompound state = header(false);
        state.setBoolean("capturePending", true);
        state.setTag("capabilities", shellCapabilities());
        return state;
    }

    public NBTTagCompound unavailable(String status) {
        NBTTagCompound state = header(false);
        state.setBoolean("supported", false);
        state.setBoolean("localStructureUnavailable", true);
        state.setString("status", status);
        state.setTag("capabilities", shellCapabilities());
        return state;
    }

    /** The owning world thread advances the native declaration walk or the row conversion work. */
    public NBTTagCompound step(int maxRows, long maxNanos) throws IOException {
        return stepRows(maxRows, maxNanos, false) ? finish(rows) : null;
    }

    /** Final native placements can be shown before material alternatives have been evaluated. */
    public HologramControllerTarget.Projection stepTarget(int maxRows, long maxNanos) throws IOException {
        if (!stepRows(maxRows, maxNanos, true)) return null;
        targetPublished = true;
        NBTTagCompound metadata = header();
        metadata.setBoolean("projectionDataComplete", true);
        metadata.setTag("capabilities", readyCapabilities());
        if (!alreadyDetached && nativeTarget == null) site.publish(metadata);
        if (nativePreview != null) metadata.setTag("structureDescription", nativePreview.description());
        publishInstalledSite(metadata);
        if (!alreadyDetached) {
            if (HologramStockActionTrace.detailed() && nativeTarget != null) HologramStockActionTrace.checkpoint(
                "target.capture",
                0,
                openedAt,
                "generation=" + generation
                    + " source="
                    + metadata.getString("sourceClass")
                    + " preset="
                    + settings.getBoolean("presetActive")
                    + " "
                    + nativeTarget.diagnostics());
            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.info(
                "Controller preview stage=capture generation={} source={} declaredPieces={} survivalPasses={} lastSurvivalResult={} creativeDisplayOnly={} targetWithAnchor={} observedNonAir={} unknown={} elapsedMs={}",
                generation,
                metadata.getString("sourceClass"),
                capture == null ? -1 : capture.pieces.size(),
                nativePreview == null ? 0 : nativePreview.passes(),
                nativePreview == null || nativePreview.nativeResult() == Integer.MIN_VALUE ? "n/a"
                    : Integer.toString(nativePreview.nativeResult()),
                nativePreview == null ? 0 : nativePreview.extraDisplayCells(),
                targetCellCount,
                metadata.getInteger("siteOccupied"),
                metadata.getInteger("siteUnknown"),
                (System.nanoTime() - openedAt) / 1_000_000L);
        }
        if (installedCells != null) com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.info(
            "Controller preview stage=installed-site generation={} nativeGroups={} declared={} observedNonAir={} unknown={}",
            generation,
            installedShape.groups(),
            installedCells.size(),
            installedNonAir,
            installedUnknown);
        if (materialDelta != null && priorRecovery != null) {
            materialDelta.includeOldOnly(priorRecovery);
            priorRecovery = null;
            priorSite = null;
        }
        executionDemand = materialDelta == null ? null : materialDelta.seal();
        return new HologramControllerTarget.Projection(metadata, targetCells, null, installedCells, executionDemand);
    }

    /** Dedicated-server publication writes the existing compact snapshot during normal row collection. */
    public void publishCompactTarget(long revision) {
        if (revision <= 0 || geometryReady || !nativeWorkflow || world == null || world.isRemote)
            throw new IllegalArgumentException("Invalid compact native target publication");
        compactTargetRevision = revision;
    }

    public NBTTagCompound takeCompactTarget(HologramControllerTarget.Projection projection,
        HologramStockNativeWire.Operation operation) {
        if (!targetPublished || compactTarget == null || projection.materialDelta() == null)
            throw new IllegalStateException("Compact native target is not finalized");
        var target = compactTarget;
        compactTarget = null;
        return target.finish(
            projection.metadata(),
            projection.materialDelta()
                .forOperation(operation));
    }

    public List<HologramNativeTargetPlan.Cell> executionCells() {
        return targetPublished && nativeTarget != null ? nativeTarget.executionCells()
            : java.util.Collections.emptyList();
    }

    public HologramNativeMaterialDelta executionDemand() {
        return targetPublished ? executionDemand : null;
    }

    public boolean canReviseNativePreset() {
        return targetPublished && executionDemand != null
            && targetCells != null
            && nativeTarget != null
            && nativeTarget.canRevisePreset();
    }

    /** Changes only finalized optional-hatch rows. Previously offered execution lists stay immutable. */
    public NBTTagCompound reviseNativePreset(NBTTagCompound candidate) throws IOException {
        checkStep(1, 1);
        if (!canReviseNativePreset()) throw new IOException("当前原生仓室预设尚未就绪。");
        NBTTagList rows = new NBTTagList();
        nativeTarget.revisePreset(candidate, changed -> {
            var revised = HologramNativeMaterialDelta.Builder
                .revisePrepared(executionDemand, nativeTarget.executionCells(), changed);
            var viewChanges = new LinkedHashMap<Integer, HologramControllerTarget.Cell>();
            changed.forEach((index, cell) -> {
                var base = targetCells.get(index);
                var before = editedPresetRows.getOrDefault(index, base);
                var after = target(cell);
                if (before.wantId()
                    .equals(after.wantId()) && before.wantMeta() == after.wantMeta()
                    && before.targetFacing() == after.targetFacing()
                    && ItemStack.areItemStacksEqual(before.targetStack(), after.targetStack())
                    && java.util.Objects.equals(before.targetDisplay(), after.targetDisplay())
                    && before.status()
                        .equals(after.status()))
                    return;
                var row = after.tag();
                row.setInteger("index", index);
                rows.appendTag(row);
                revised.add(before, -1);
                revised.add(after);
                viewChanges.put(index, after);
            });
            viewChanges.forEach((index, after) -> {
                observeCollectedCell(editedPresetRows.getOrDefault(index, targetCells.get(index)), -1);
                observeCollectedCell(after, 1);
                editedPresetRows.put(index, after);
                trackNativeHatch(index, after.targetStack());
            });
            executionDemand = revised.seal();
        });
        var patch = new NBTTagCompound();
        patch.setTag("cells", rows);
        patch.setInteger("siteOccupied", sitePresent);
        patch.setInteger("siteNonAir", sitePresent);
        patch.setInteger("siteUnknown", siteUnknown);
        patch.setInteger("siteHatches", siteHatches);
        patch.setInteger("siteMissing", siteMissing);
        patch.setInteger("siteDifferent", siteDifferent);
        patch.setInteger("siteMatching", siteMatching);
        patch.setInteger("siteMatchingSolid", Math.max(0, sitePresent - siteDifferent));
        return patch;
    }

    /** Lets the local viewport index the same rows as they are finalized by this capture. */
    public void collectTargetRows(List<HologramControllerTarget.Cell> output, Runnable index) {
        if (indexedTargetRows != null || targetCells != null
            || targetPublished
            || rows != null
            || compactTargetRevision != 0
            || !output.isEmpty()) throw new IllegalStateException("Target row collection already started");
        indexedTargetRows = output;
        targetRowIndex = java.util.Objects.requireNonNull(index);
    }

    private boolean stepRows(int maxRows, long maxNanos, boolean targetOnly) throws IOException {
        checkStep(maxRows, maxNanos);
        if (targetPublished) throw new IllegalStateException("Local controller target already published");
        if (targetOnly) {
            if (rows != null) throw new IllegalStateException("Local controller capture needs full rows");
            if (targetCells == null) {
                targetCells = indexedTargetRows == null ? new ArrayList<>() : indexedTargetRows;
                if (nativeWorkflow) materialDelta = new HologramNativeMaterialDelta.Builder();
                if (!nativeWorkflow && !alreadyDetached && world.isRemote)
                    presetIndex = new HologramNativePresetIndex(liveContext);
                if (!nativeWorkflow && !alreadyDetached && world.isRemote) {
                    installedShape = HologramInstalledControllerShape.read(liveContext, trigger);
                    if (installedShape != null) {
                        installedCells = new ArrayList<>();
                        installedOverlap = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
                    }
                }
            }
        } else {
            if (targetCells != null) throw new IllegalStateException("Local controller capture needs target cells");
            if (rows == null) rows = new NBTTagList();
        }
        long started = System.nanoTime();
        if (declared == null && nativePlacements == null) {
            long geometry = HologramRuntimeMetrics.start();
            try {
                if (!prepareGeometry(started + maxNanos, targetOnly)) return false;
                geometryReady = true;
            } finally {
                HologramRuntimeMetrics.finish(HologramRuntimeMetrics.Activity.LOCAL_CONTROLLER_GEOMETRY, geometry);
            }
        }
        long rowStart = HologramRuntimeMetrics.start();
        int work = 0;
        try {
            while (hasNext() && work < maxRows && (work == 0 || System.nanoTime() - started < maxNanos)) {
                HologramCapture.Cell cell = declared != null ? declared.next()
                    : targetOnly ? nativePreview.targetCell(nativePlacements.next())
                        : nativePreview.cell(nativePlacements.next());
                appendCell(cell, targetOnly);
                work++;
            }
        } finally {
            HologramRuntimeMetrics.finish(HologramRuntimeMetrics.Activity.LOCAL_CONTROLLER_ROWS, rowStart);
        }
        if (hasNext()) return false;
        if ((nativePlacements != null || nativeTarget != null) && previewAnchor == null)
            appendCell(anchor(), targetOnly);
        if (installedShape == null) return true;
        // Reuse the overlapping observations. Only the installed declaration contributes extra SITE rows.
        long deadline = started + maxNanos;
        for (; installedShape.hasNext() && work < maxRows && System.nanoTime() < deadline; work++) {
            var offset = installedShape.next(facing);
            if (offset == null || offset.x() == 0 && offset.y() == 0 && offset.z() == 0) continue;
            int bx = Math.addExact(x, offset.x()), by = Math.addExact(y, offset.y()), bz = Math.addExact(z, offset.z());
            HologramControllerTarget.Cell current = HologramNativePreviewWorld.packable(bx, by, bz)
                ? installedOverlap.get(CoordinatePacker.pack(bx, by, bz))
                : null;
            if (current == null) {
                HologramCapture.Cell cell = new HologramCapture.Cell(
                    null,
                    detachedTile.xCoord + offset.x(),
                    detachedTile.yCoord + offset.y(),
                    detachedTile.zCoord + offset.z(),
                    null,
                    true);
                current = target(cell, true);
            }
            if (current.localObservationMissing()) installedUnknown++;
            else if (current.actualBlock() != Blocks.air) {
                installedNonAir++;
                if (current.actualDisplay() != null && current.actualDisplay()
                    .hasKey("siteHatchTier", 3)) installedHatches++;
            }
            installedCells.add(current);
            if (!HologramBlueprintLimits.accepts(installedCells.size() + 1L))
                throw new IOException("LOCAL_NATIVE_PREVIEW_CELL_LIMIT");
        }
        if (installedShape.hasNext()) return false;
        if (previewAnchor != null) installedCells.add(previewAnchor);
        installedOverlap = null;
        return true;
    }

    /** The capability report depends on the declaration, not on rendering or candidate rows. */
    public NBTTagList readyCapabilities() {
        if (Thread.currentThread() != owner) throw new IllegalArgumentException("Invalid local capability owner");
        if (!geometryReady || complete) return null;
        if (publishedCapabilities == null)
            publishedCapabilities = capabilities(nativePreview == null ? report : nativePreview.channels());
        return (NBTTagList) publishedCapabilities.copy();
    }

    /** Old profile shape; reads only the initial sparse hatch index and the supplied exact edits. */
    public NBTTagCompound captureNativeHatchProfile(Map<Integer, ItemStack> overrides, NBTTagCompound options)
        throws IOException {
        checkStep(1, 1);
        if (nativeTarget != null) {
            var indices = new java.util.LinkedHashSet<>(nativeHatchRows);
            indices.addAll(overrides.keySet());
            List<ItemStack> items = new ArrayList<>(indices.size());
            for (int index : indices) {
                ItemStack item = overrides.containsKey(index) ? overrides.get(index) : targetRow(index).targetStack();
                if (HologramCellPolicy.hatchTier(item) != Integer.MAX_VALUE) items.add(item);
            }
            return captureNativeHatchProfile(items, options);
        }
        if (!targetPublished || presetIndex == null) throw new IOException("当前仓室尚未就绪。");
        return presetIndex.captureProfile(
            overrides,
            options,
            index -> targetCells.get(index)
                .actualStack());
    }

    /** Build the existing sparse profile from already-owned actual/edited hatch items; never prepare geometry. */
    public static NBTTagCompound captureNativeHatchProfile(Iterable<ItemStack> items, NBTTagCompound options) {
        NBTTagCompound profile = new NBTTagCompound();
        profile.setInteger("tier", options.getInteger("hatchTier"));
        profile.setBoolean("downgrade", options.getBoolean("hatchDowngrade"));
        Map<HologramBlueprintResources.ExactKey, NBTTagCompound> entries = new LinkedHashMap<>();
        for (ItemStack item : items) {
            if (HologramCellPolicy.hatchTier(item) == Integer.MAX_VALUE) continue;
            var key = HologramValues.stackKey(item);
            NBTTagCompound row = entries.get(key);
            if (row == null) {
                row = new NBTTagCompound();
                row.setString("role", "native_hatch");
                row.setString(
                    "item",
                    String.valueOf(net.minecraft.item.Item.itemRegistry.getNameForObject(item.getItem())));
                row.setInteger("damage", item.getItemDamage());
                entries.put(key, row);
            }
            row.setInteger("count", row.getInteger("count") + 1);
        }
        NBTTagList rows = new NBTTagList();
        entries.values()
            .forEach(rows::appendTag);
        profile.setTag("entries", rows);
        return profile;
    }

    /** A frozen UI snapshot need not share this lazily generated declaration's anchor placement or row order. */
    public NativeOffers selectedOffersByOffset(int dx, int dy, int dz) throws IOException {
        return selectedOffersByOffset(-1, dx, dy, dz);
    }

    public NativeOffers selectedOffersByOffset(int likelyIndex, int dx, int dy, int dz) throws IOException {
        checkStep(1, 1);
        if (!targetPublished || targetCells == null) return null;
        if (likelyIndex >= 0 && likelyIndex < targetCells.size()) {
            var row = targetRow(likelyIndex);
            if (row.dx() == dx && row.dy() == dy && row.dz() == dz) return selectedOffers(likelyIndex);
        }
        for (int index = 0; index < targetCells.size(); index++) {
            var cell = targetCells.get(index);
            if (cell.dx() == dx && cell.dy() == dy && cell.dz() == dz) return selectedOffers(index);
        }
        return null;
    }

    /** Resolve the requested position in the captured native declaration; no candidate NBT is made here. */
    public NativeOffers selectedOffers(int index) throws IOException {
        checkStep(1, 1);
        if (!targetPublished || index < 0 || index >= targetCells.size()) return null;
        HologramControllerTarget.Cell target = targetRow(index);
        if (target.anchor()) return null;
        if (nativeTarget != null) {
            var nativeRows = nativeTarget.cells();
            var likely = index < nativeRows.size() ? nativeRows.get(index) : null;
            HologramNativeTargetPlan.Cell material = likely != null && likely.dx() == target.dx()
                && likely.dy() == target.dy()
                && likely.dz() == target.dz() ? likely : nativeTargetCell(target.dx(), target.dy(), target.dz());
            if (material == null) return null;
            HologramCapture.Cell cell = nativeCaptureCell(material);
            cell.candidates = nativeTarget.offers(material);
            cell.candidateComplete = false;
            cell.candidateBoundary = "原生自动建造候选；配置后将重新生成完整目标";
            return nativeOffers(
                cell,
                target.targetStack(),
                nativeTarget.facingMask(target.dx(), target.dy(), target.dz(), target.targetStack()));
        }
        HologramCapture.Cell cell = capture != null ? declaredCaptureCell(target.dx(), target.dy(), target.dz())
            : nativePreview.candidateCell(
                target.dx() + detachedTile.xCoord,
                target.dy() + detachedTile.yCoord,
                target.dz() + detachedTile.zCoord,
                target.role());
        if (cell == null) return null;
        if (capture != null && cell.candidates == null) {
            if (sourceCandidates == null) {
                HologramNativePreviewItems items = new HologramNativePreviewItems();
                sourceCandidates = new HologramNativeHatchChooser(items::catalog, () -> (element, x, y, z, signal) -> {
                    @SuppressWarnings("rawtypes")
                    var nativeElement = (com.gtnewhorizon.structurelib.structure.IStructureElement) element;
                    return nativeElement.getBlocksToPlace(
                        detachedContext,
                        detachedTile.getWorldObj(),
                        x,
                        y,
                        z,
                        signal,
                        com.gtnewhorizon.structurelib.structure.AutoPlaceEnvironment.fromLegacy(
                            items,
                            new HologramProjectorSimulation.Actor(detachedTile.getWorldObj()),
                            message -> {}));
                });
            }
            try (var observing = HologramDeclarationAdapters.observe(presetDeclarations)) {
                cell.candidates = sourceCandidates.offers(cell.element, cell.x, cell.y, cell.z, cell.elementTrigger);
                // Individual declaration positives do not assert an exhaustive native catalog or global quota.
                cell.candidateComplete = false;
                cell.candidateBoundary = "仅列出本格已证明的声明候选";
            }
        }
        return nativeOffers(cell, target.targetStack());
    }

    private HologramCapture.Cell declaredCaptureCell(int dx, int dy, int dz) {
        int cx = detachedTile.xCoord + dx, cy = detachedTile.yCoord + dy, cz = detachedTile.zCoord + dz;
        for (HologramCapture.Cell cell : capture.cells) if (cell.x == cx && cell.y == cy && cell.z == cz) return cell;
        return null;
    }

    private HologramCapture.Cell nativeCaptureCell(HologramNativeTargetPlan.Cell value) {
        HologramCapture.Cell cell = new HologramCapture.Cell(
            value.element(),
            detachedTile.xCoord + value.dx(),
            detachedTile.yCoord + value.dy(),
            detachedTile.zCoord + value.dz(),
            value.trigger(),
            true);
        cell.block = value.block();
        cell.meta = value.metadata();
        cell.previewStack = value.material();
        cell.previewFacing = value.facing();
        cell.targetDisplay = value.display();
        cell.role = HologramCellPolicy.hatchTier(cell.previewStack) == Integer.MAX_VALUE ? "block" : "hatch";
        cell.renderKind = cell.previewStack != null && cell.previewStack.getItem() instanceof ItemMachines ? "item"
            : "block";
        return cell;
    }

    private HologramNativeTargetPlan.Cell nativeTargetCell(int dx, int dy, int dz) {
        if (nativeTarget != null) for (var cell : nativeTarget.cells())
            if (cell.dx() == dx && cell.dy() == dy && cell.dz() == dz) return cell;
        return null;
    }

    private static final class NativeClassOffers {

        private final List<ItemStack> stacks;
        private final List<String> roles;
        private final Map<HologramBlueprintResources.ExactKey, Integer> selectedByMaterial = new HashMap<>();
        private final int[] tiers;
        private final byte[] facingMasks;

        NativeClassOffers(List<ItemStack> stacks, List<String> roles, int[] tiers, byte[] facingMasks) {
            List<ItemStack> frozen = new ArrayList<>(stacks.size());
            for (ItemStack stack : stacks) {
                selectedByMaterial.put(new HologramBlueprintResources.ExactKey(stack, null), frozen.size());
                frozen.add(stack.copy());
            }
            this.stacks = new java.util.AbstractList<>() {

                @Override
                public ItemStack get(int index) {
                    return frozen.get(index)
                        .copy();
                }

                @Override
                public int size() {
                    return frozen.size();
                }
            };
            this.roles = java.util.Collections.unmodifiableList(new ArrayList<>(roles));
            this.tiers = tiers.clone();
            this.facingMasks = facingMasks.clone();
        }
    }

    /** The chosen material and any actual-facing proof belong to this use of the declared category. */
    public static final class NativeOffers {

        private final NativeClassOffers options;
        private final String role, boundary;
        private final int chosen, facingMask, nativeCount;
        private final boolean complete;

        NativeOffers(NativeClassOffers options, String role, int chosen, int facingMask, boolean complete,
            String boundary, int nativeCount) {
            this.options = options;
            this.role = role;
            this.chosen = chosen;
            this.facingMask = facingMask;
            this.complete = complete;
            this.boundary = boundary;
            this.nativeCount = nativeCount;
        }

        /** Verify one remembered hatch against the freshly evaluated declaration and its actual facing mask. */
        public boolean allowsRememberedHatch(int metaId, int direction) {
            ItemStack material = new ItemStack(GregTechAPI.sBlockMachines, 1, metaId);
            Integer choice = options.selectedByMaterial.get(new HologramBlueprintResources.ExactKey(material, null));
            return choice != null && (direction == -1
                || direction >= 0 && direction < 6 && (options.facingMasks[choice] & (1 << direction)) != 0);
        }

        public List<ItemStack> candidates() {
            return options.stacks;
        }

        public List<String> roles() {
            return options.roles;
        }

        public int[] tiers() {
            return options.tiers.clone();
        }

        public int[] hatchFacings() {
            return HologramPreviewHatchFacings.directions(facingMask);
        }

        public String role() {
            return role;
        }

        public int chosen() {
            return chosen;
        }

        public boolean complete() {
            return complete;
        }

        public String boundary() {
            return boundary;
        }

        /** Serialize only at an actual patch/export/legacy snapshot boundary. */
        public void writeTo(NBTTagCompound row) {
            NBTTagList choices = new NBTTagList(), labels = new NBTTagList();
            for (ItemStack stack : options.stacks) choices.appendTag(stack.writeToNBT(new NBTTagCompound()));
            for (String label : options.roles) labels.appendTag(new NBTTagString(label));
            row.setTag("candidates", choices);
            row.setTag("candidateRoles", labels);
            row.setIntArray("candidateTiers", tiers());
            for (byte mask : options.facingMasks) if (mask != 0) {
                row.setByteArray("candidateFacingMasks", options.facingMasks.clone());
                break;
            }
            if (facingMask != 0) {
                row.setIntArray("hatchFacings", hatchFacings());
                if (!row.hasKey("hatchFacing", 3)) row.setInteger("hatchFacing", -1);
            }
            row.setString("role", role);
            row.setInteger("chosenChoice", chosen);
            row.setBoolean("candidateComplete", complete);
            if (nativeCount >= 0) row.setInteger("nativeCandidateCount", nativeCount);
            row.setString("candidateBoundary", boundary);
        }
    }

    private void checkStep(int maxRows, long maxNanos) throws IOException {
        if (Thread.currentThread() != owner || maxRows <= 0 || maxNanos <= 0)
            throw new IllegalArgumentException("Invalid local controller capture step");
        if (complete) throw new IllegalStateException("Local controller model already published");
        if (!supports(tile) || liveContext == null || facing == null)
            throw new IOException("LOCAL_DECLARATION_UNAVAILABLE");
        String boundary = nativeWorkflow ? null : StructureSources.sourceFailure(liveContext.getClass());
        if (boundary != null) throw new IOException(boundary);
        if (!alreadyDetached
            && !(targetPublished ? controllerContextMatches(world, dimension) : matches(world, dimension)))
            throw new IOException("LOCAL_CONTROLLER_CHANGED");
        if (capture != null && declared != null) {
            String reason = capture.sourceValidityFailure();
            if (reason != null) throw new IOException(reason);
        }
    }

    private NBTTagCompound finish(NBTTagList resultRows) {
        NBTTagCompound state = header();
        if (!alreadyDetached) site.publish(state);
        publishInstalledSite(state);
        state.setBoolean("projectionDataComplete", true);
        state.setTag("cells", resultRows);
        if (nativePreview != null) {
            state.setTag("structureDescription", nativePreview.description());
            report = nativePreview.channels();
        }
        long capabilityStart = HologramRuntimeMetrics.start();
        try {
            state.setTag("capabilities", publishedCapabilities == null ? capabilities(report) : publishedCapabilities);
        } finally {
            HologramRuntimeMetrics
                .finish(HologramRuntimeMetrics.Activity.LOCAL_CONTROLLER_CAPABILITIES, capabilityStart);
        }
        if (alreadyDetached && capture != null
            && capture.sourceResolution.status == StructureSources.Status.READY
            && capture.sourceResolution.hasObservedReadSet()) {
            StructureSources.ReadSet source = capture.sourceResolution.validityProof();
            HologramDeclarationAdapters.Bindings declarations = capture.declarationBindings;
            reuseProof = () -> {
                String failure = source.invalidReason();
                return failure == null ? declarations.validityFailure() : failure;
            };
        }
        close();
        return state;
    }

    StructureSources.ReadSet reuseProof() {
        return reuseProof;
    }

    @Override
    public void close() {
        complete = true;
        capture = null;
        detached = null;
        detachedTile = null;
        detachedContext = null;
        declared = null;
        nativePlacements = null;
        if (nativePreview != null) nativePreview.close();
        nativePreview = null;
        if (nativeTarget != null) nativeTarget.close();
        nativeTarget = null;
        adoptedSite = java.util.Collections.emptyList();
        adoptedSiteSettings = null;
        if (sourceCandidates != null) sourceCandidates.clear();
        sourceCandidates = null;
        report = null;
        publishedCapabilities = null;
        rows = null;
        targetCells = null;
        indexedTargetRows = null;
        targetRowIndex = null;
        materialDelta = null;
        executionDemand = null;
        priorRecovery = null;
        priorSite = null;
        compactTarget = null;
        installedShape = null;
        installedCells = null;
        installedOverlap = null;
        previewAnchor = null;
        facingMasks.clear();
        presetIndex = null;
    }

    private boolean hasNext() {
        return declared != null ? declared.hasNext() : nativePlacements.hasNext();
    }

    private boolean prepareGeometry(long deadline, boolean targetOnly) throws IOException {
        if (nativeWorkflow) {
            if (nativeTarget == null) {
                nativeTarget = HologramNativeTargetPlan
                    .begin(controllerId, facing, trigger, settings, adoptedSite, adoptedSiteSettings);
                nativeTarget.executionAnchor(x, z);
                if (targetOnly) {
                    if (compactTargetRevision > 0)
                        compactTarget = new HologramNativeTargetSnapshot(compactTargetRevision);
                    nativeTarget.collectFinalizedRows(this::appendFinalizedTarget);
                }
            }
            borrowingClientChunks = targetOnly && !alreadyDetached
                && world.isRemote
                && "net.minecraft.client.multiplayer.WorldClient".equals(
                    world.getClass()
                        .getName());
            try {
                if (!nativeTarget.advance(deadline)) return false;
            } finally {
                borrowingClientChunks = false;
                clientChunks.clear();
            }
            detachedTile = nativeTarget.controller();
            detachedContext = nativeTarget.context();
            report = nativeTarget.channels();
            declared = targetOnly ? java.util.Collections.emptyIterator()
                : nativeTarget.cells()
                    .stream()
                    .map(this::nativeCaptureCell)
                    .iterator();
            return true;
        }
        if (nativePreview == null && liveContext instanceof MTEEnhancedMultiBlockBase<?>
            && StructureSources.hasSource(liveContext.getClass())) {
            if (detached == null) detached = alreadyDetached ? (MTEEnhancedMultiBlockBase<?>) liveContext
                : HologramDetachedController.create(controllerId, facing);
            detachedTile = (TileEntity) detached.getBaseMetaTileEntity();
            detachedContext = detached;
            capture = HologramCapture
                .collectLocalProjection(detached, trigger, facing, capture, Math.max(1, deadline - System.nanoTime()));
            if (capture.pending) return false;
            if (!capture.incomplete && capture.cells.size() > 1) {
                declared = capture.cells.iterator();
                report = capture.channelReport;
                return true;
            }
            throw new IOException(capture.failure.isEmpty() ? "LOCAL_DECLARATION_UNAVAILABLE" : capture.failure);
        }
        if (nativePreview == null) {
            detachedTile = alreadyDetached ? tile : createNativeController();
            detachedContext = HologramStructureDiscovery.context(detachedTile);
            IConstructable constructable = HologramStructureDiscovery
                .localConstructable(detachedTile, detachedContext, facing);
            if (constructable == null) throw new IOException("LOCAL_DECLARATION_UNAVAILABLE");
            boolean structureCompat = controllerId < 0 && IMultiblockInfoContainer.contains(detachedTile.getClass());
            nativePreview = new HologramNativeStructurePreview(
                detachedTile,
                detachedContext,
                constructable,
                structureCompat,
                previewTrigger(null, settings),
                this::createNativeController,
                facing,
                true);
        }
        if (!nativePreview.advance(deadline)) return false;
        nativePlacements = nativePreview.placements();
        return true;
    }

    private TileEntity createNativeController() throws IOException {
        HologramResourceWorld memory = HologramResourceWorld.declarations(controllerBlock, controllerMeta);
        TileEntity copy = controllerBlock.createTileEntity(memory, controllerMeta);
        if (copy == null) try {
            copy = tile.getClass()
                .getDeclaredConstructor()
                .newInstance();
        } catch (ReflectiveOperationException failure) {
            throw new IOException("LOCAL_NATIVE_CONTROLLER_UNAVAILABLE", failure);
        }
        if (copy == tile || copy.getClass() != tile.getClass()
            || copy.getWorldObj() != null && copy.getWorldObj() != memory)
            throw new IOException("LOCAL_NATIVE_CONTROLLER_UNAVAILABLE");
        copy.setWorldObj(memory);
        copy.xCoord = 0;
        copy.yCoord = previewAnchorY(liveContext);
        copy.zCoord = 0;
        copy.blockMetadata = controllerMeta;
        memory.tile = copy;
        if (controllerId >= 0) {
            if (!(copy instanceof BaseMetaTileEntity gt)) throw new IOException("LOCAL_NATIVE_CONTROLLER_UNAVAILABLE");
            gt.setInitialValuesAsNBT(null, (short) controllerId);
            Object context = HologramStructureDiscovery.context(copy);
            if (context == null || context == liveContext
                || context.getClass() != liveContext.getClass()
                || controllerId >= GregTechAPI.METATILEENTITIES.length
                || context == GregTechAPI.METATILEENTITIES[controllerId])
                throw new IOException("LOCAL_NATIVE_CONTROLLER_UNAVAILABLE");
            if (gt.getFrontFacing() != facing.getDirection()) gt.setFrontFacing(facing.getDirection());
        }
        Object context = HologramStructureDiscovery.context(copy);
        IAlignment alignment = alignment(copy, context);
        if (alignment != null && alignment.getExtendedFacing() != facing && !alignment.checkedSetExtendedFacing(facing))
            throw new IOException("LOCAL_NATIVE_CONTROLLER_FACING_UNAVAILABLE");
        return copy;
    }

    private static int previewAnchorY(Object context) {
        return HologramBlockRendererPreview.required(context) ? HologramBlockRendererPreview.CONTROLLER_Y : 128;
    }

    public static int liveOrientation(TileEntity tile, int side) {
        if (tile == null || tile.isInvalid()) return -1;
        ExtendedFacing pose = nativeFacing(tile, HologramStructureDiscovery.context(tile), side);
        return pose == null ? -1 : pose.ordinal();
    }

    private static ExtendedFacing facing(TileEntity tile, Object context, int side) {
        // Critical's alignment getter binds state to its host. Read the base orientation on the live controller.
        if (HologramBlockRendererPreview.required(context) && tile instanceof IGregTechTileEntity gt)
            return ExtendedFacing.of(gt.getFrontFacing());
        IAlignment alignment = alignment(tile, context);
        if (alignment != null) return alignment.getExtendedFacing();
        if (tile instanceof IGregTechTileEntity gt) return ExtendedFacing.of(gt.getFrontFacing());
        ForgeDirection direction = ForgeDirection.getOrientation(side);
        return direction == ForgeDirection.UNKNOWN ? ExtendedFacing.DEFAULT : ExtendedFacing.of(direction);
    }

    private static ExtendedFacing nativeFacing(TileEntity tile, Object context, int side) {
        IAlignment alignment = alignment(tile, context);
        return alignment == null ? ExtendedFacing.of(ForgeDirection.getOrientation(side))
            : alignment.getExtendedFacing();
    }

    private static IAlignment alignment(TileEntity tile, Object context) {
        if (context instanceof IAlignment aligned) return aligned;
        if (tile instanceof IAlignment aligned) return aligned;
        if (tile instanceof IAlignmentProvider provider) return provider.getAlignment();
        return context instanceof IAlignmentProvider provider ? provider.getAlignment() : null;
    }

    private HologramCapture.Cell anchor() {
        HologramCapture.Cell cell = new HologramCapture.Cell(
            null,
            detachedTile.xCoord,
            detachedTile.yCoord,
            detachedTile.zCoord,
            null,
            true);
        cell.anchor = true;
        cell.block = controllerBlock;
        cell.meta = controllerMeta;
        cell.role = "controller";
        cell.actualFacing = facing.getDirection()
            .ordinal();
        cell.actualStack = controllerId >= 0 ? new ItemStack(GregTechAPI.sBlockMachines, 1, controllerId)
            : HologramBlockIdentity.materialStack(controllerBlock, controllerMeta);
        cell.actualDisplay = HologramDisplaySnapshot.projection(detachedTile);
        return cell;
    }

    private NBTTagList capabilities(HologramChannelTrace.Report report) {
        HologramCapabilities.Result capabilities = (nativeTarget != null
            ? HologramCapabilities.describeNative(detachedContext, trigger, report, nativeTarget.definition())
            : HologramCapabilities.describe(detachedContext, trigger, report)
                .withNativeDefinition(
                    nativePreview != null ? nativePreview.definition() : capture == null ? null : capture.definition))
                        .withSavedChannels(settings.getCompoundTag("channels"));
        return capabilities.toNBT();
    }

    private NBTTagList shellCapabilities() {
        return HologramCapabilities.describe(null, trigger, null)
            .withSavedChannels(settings.getCompoundTag("channels"))
            .toNBT();
    }

    private NBTTagCompound header() {
        return header(true);
    }

    private NBTTagCompound header(boolean publishTarget) {
        NBTTagCompound state = new NBTTagCompound();
        state.setString("session", session);
        state.setString("generation", generation);
        state.setString("editorWorkspace", "projection");
        state.setString("workspaceTab", "structure");
        state.setString("openPurpose", "controllerStructure");
        state.setBoolean("localStandardController", true);
        state.setBoolean("structureProjection", true);
        state.setBoolean("target", true);
        state.setBoolean("supported", true);
        state.setBoolean("keepController", true);
        state.setBoolean("quotesIncomplete", true);
        boolean ready = publishTarget && nativeTarget != null && nativeTarget.complete();
        state.setBoolean("nativeTargetReady", ready);
        state.setBoolean(
            "nativeExecutionSupported",
            nativeWorkflow && ready
                && (!settings.hasKey("siteKnown") || settings.getBoolean("siteKnown")
                    || settings.getBoolean("siteExplicitTarget"))
                && nativeTarget.executionMaterialsPresent());
        if (ready) {
            state.setBoolean("siteTargetFootprintRetained", nativeTarget.retainsProvedSiteFootprint());
            state.setBoolean(
                "siteFormed",
                liveContext instanceof gregtech.api.metatileentity.implementations.MTEMultiBlockBase machine
                    && machine.mMachine);
            state.setInteger("siteNonAir", sitePresent);
            state.setInteger("siteUnknown", siteUnknown);
            state.setInteger("siteOccupied", sitePresent);
            state.setInteger("siteHatches", siteHatches);
            state.setInteger("siteMissing", siteMissing);
            state.setInteger("siteDifferent", siteDifferent);
            state.setInteger("siteMatching", siteMatching);
            state.setInteger("siteMatchingSolid", Math.max(0, sitePresent - siteDifferent));
        }
        for (Object raw : settings.func_150296_c()) {
            String key = (String) raw;
            if (key.startsWith("site") && !state.hasKey(key)) state.setTag(
                key,
                settings.getTag(key)
                    .copy());
        }
        if (settings.hasKey("siteUnknown", 3)) state
            .setInteger("siteUnknown", Math.max(state.getInteger("siteUnknown"), settings.getInteger("siteUnknown")));
        if (settings.getBoolean("siteKnown")) state.setTag(
            "siteChannels",
            settings.getCompoundTag("channels")
                .copy());
        state.setInteger("dimension", dimension);
        state.setInteger("x", x);
        state.setInteger("y", y);
        state.setInteger("z", z);
        state.setInteger("side", side);
        state.setInteger("selected", -1);
        // Voltage labels come from the client GT registry, not the structure's material channels.
        state.setInteger("hatchTierMax", gregtech.api.enums.GTValues.VN.length - 1);
        for (String key : new String[] { "main", "mode", "scope", "layer", "materialPriority" })
            state.setInteger(key, settings.getInteger(key));
        for (String key : new String[] { "mainExplicit", "noHatches", "materialMain", "materialContainers",
            "materialMe" }) if (settings.hasKey(key)) state.setBoolean(key, settings.getBoolean(key));
        state.setTag(
            "channels",
            settings.getCompoundTag("channels")
                .copy());
        state.setString("title", title);
        if (liveContext != null) {
            Class<?> source = liveContext.getClass();
            state.setString("sourceClass", source.getName());
            state.setString("sourceMod", HologramSessionPolicy.sourceMod(source));
        }
        if (facing != null) {
            state.setInteger("facing", facing.ordinal());
            state.setIntArray("facings", new int[] { facing.ordinal() });
        }
        return state;
    }

    private void appendFinalizedTarget(HologramNativeTargetPlan.Cell cell) {
        if (targetCellCount == 0 && nativeTarget.retainsSiteWhileCollecting()) {
            priorRecovery = null;
            priorSite = null;
        }
        if (materialDelta != null) materialDelta.addExecutionMaterial(cell.requiredAir(), cell.executionMaterial());
        appendTarget(target(cell), null);
    }

    private void appendCell(HologramCapture.Cell cell, boolean targetOnly) {
        HologramControllerTarget.Cell target = target(cell);
        if (targetOnly) appendTarget(target, cell.element);
        else {
            NBTTagCompound row = target.tag();
            if (!cell.anchor) writeCandidates(row, cell, target.targetStack());
            rows.appendTag(row);
        }
    }

    private void appendTarget(HologramControllerTarget.Cell target, IStructureElement<?> element) {
        if (target.anchor()) previewAnchor = target;
        int index = targetCellCount++;
        if (compactTarget == null) {
            targetCells.add(target);
            if (nativeTarget != null) trackNativeHatch(index, target.targetStack());
            if (targetRowIndex != null) targetRowIndex.run();
        } else compactTarget.append(target);
        if (materialDelta != null && !target.anchor()) {
            materialDelta.add(target);
            if (priorRecovery != null) priorSite.subtract(priorRecovery, target.dx(), target.dy(), target.dz());
            observeCollectedCell(target);
        }
        if (presetIndex != null) presetIndex.record(element, target, index);
        if (installedOverlap != null && HologramNativePreviewWorld.packable(target.x(), target.y(), target.z()))
            installedOverlap.put(CoordinatePacker.pack(target.x(), target.y(), target.z()), target);
    }

    private HologramControllerTarget.Cell targetRow(int index) {
        return editedPresetRows.getOrDefault(index, targetCells.get(index));
    }

    private void trackNativeHatch(int index, ItemStack stack) {
        if (HologramCellPolicy.hatchTier(stack) != Integer.MAX_VALUE) nativeHatchRows.add(index);
        else if (!nativeHatchRows.isEmpty()) nativeHatchRows.remove(index);
    }

    private void observeCollectedCell(HologramControllerTarget.Cell cell) {
        observeCollectedCell(cell, 1);
    }

    private void observeCollectedCell(HologramControllerTarget.Cell cell, int amount) {
        if (cell.localObservationMissing()) siteUnknown += amount;
        else if (cell.actualBlock() != null && cell.actualBlock() != Blocks.air) {
            sitePresent += amount;
            if (HologramCellPolicy.hatchTier(cell.actualStack()) != Integer.MAX_VALUE) siteHatches += amount;
        }
        switch (cell.status()) {
            case "missing" -> siteMissing += amount;
            case "occupied" -> siteDifferent += amount;
            case "satisfied" -> siteMatching += amount;
            default -> {}
        }
    }

    private void publishInstalledSite(NBTTagCompound state) {
        if (installedCells == null) return;
        state.setInteger("siteNativeGroups", installedShape.groups());
        state.setInteger("siteNativeOccupied", installedNonAir);
        state.setInteger("siteNativeUnknown", installedUnknown);
        state.setInteger("siteNativeHatches", installedHatches);
    }

    private HologramControllerTarget.Cell target(HologramCapture.Cell cell) {
        return target(cell, false);
    }

    private HologramControllerTarget.Cell target(HologramCapture.Cell cell, boolean installedOnly) {
        return target(cell, null, installedOnly);
    }

    private HologramControllerTarget.Cell target(HologramNativeTargetPlan.Cell cell) {
        return target(null, cell, false);
    }

    private HologramControllerTarget.Cell target(HologramCapture.Cell cell, HologramNativeTargetPlan.Cell nativeCell,
        boolean installedOnly) {
        boolean finalized = nativeCell != null;
        boolean anchor = !finalized && cell.anchor;
        int dx = finalized ? nativeCell.dx() : cell.x - detachedTile.xCoord;
        int dy = finalized ? nativeCell.dy() : cell.y - detachedTile.yCoord;
        int dz = finalized ? nativeCell.dz() : cell.z - detachedTile.zCoord;
        int bx = Math.addExact(x, dx), by = Math.addExact(y, dy), bz = Math.addExact(z, dz);
        boolean hinted = !finalized && cell.block == null && cell.renderHint != null;
        Block block = finalized ? nativeCell.block() : hinted ? cell.renderHint.block : cell.block;
        int wantMeta = finalized ? nativeCell.metadata() : hinted ? cell.renderHint.metadata : cell.meta;
        String registeredTarget = block == null ? null : Block.blockRegistry.getNameForObject(block);
        String wantId = block == null ? "" : String.valueOf(registeredTarget);
        Block hint = StructureLibAPI.getBlockHint();
        ItemStack previewStack = finalized ? nativeCell.material() : anchor ? cell.actualStack : cell.previewStack;
        ItemStack target = previewStack;
        if (!anchor && target == null
            && (finalized || !cell.nativeSourceWater)
            && block != null
            && block != hint
            && block != Blocks.air) target = HologramBlockIdentity.materialStack(block, wantMeta);
        int targetFacing = finalized ? nativeCell.facing() : anchor ? cell.actualFacing : cell.previewFacing;
        Block actualBlock = anchor ? block : Blocks.air;
        String id = anchor ? wantId : "minecraft:air";
        int meta = anchor ? wantMeta : 0;
        int actualFacing = anchor ? targetFacing : -1;
        ItemStack actual = anchor && target != null ? target.copy() : null;
        NBTTagCompound actualDisplay = anchor ? cell.actualDisplay : null;
        NBTTagCompound targetDisplay = finalized ? nativeCell.display()
            : !anchor ? cell.targetDisplay : actualDisplay == null ? null : (NBTTagCompound) actualDisplay.copy();
        boolean observationMissing = false;
        boolean hatch = false;
        boolean gtIdentityMissing = false;
        if (!alreadyDetached && world.isRemote) {
            long observation = HologramRuntimeMetrics.start();
            try {
                Chunk chunk = loadedChunk(bx, by, bz);
                observationMissing = chunk == null || chunk instanceof EmptyChunk;
                if (!observationMissing && !(finalized && borrowingClientChunks && emptySection(chunk, bx, by, bz))) {
                    actualBlock = world.getBlock(bx, by, bz);
                    meta = world.getBlockMetadata(bx, by, bz);
                    id = Block.blockRegistry.getNameForObject(actualBlock);
                    TileEntity current = actualBlock.hasTileEntity(meta) ? world.getTileEntity(bx, by, bz) : null;
                    if (current instanceof IGregTechTileEntity gt && !current.isInvalid()
                        && current.getWorldObj() == world
                        && current.xCoord == bx
                        && current.yCoord == by
                        && current.zCoord == bz
                        && gt.getMetaTileEntity() != null) {
                        hatch = gt.getMetaTileEntity() instanceof gregtech.api.metatileentity.implementations.MTEHatch;
                        actual = HologramGtNativeItemState.sample(actualBlock, gt);
                        actualFacing = gt.getFrontFacing()
                            .ordinal();
                        actualDisplay = HologramDisplaySnapshot.projection(current);
                        if (gt
                            .getMetaTileEntity() instanceof gregtech.api.metatileentity.implementations.MTEHatch installed)
                            actualDisplay.setInteger("siteHatchTier", installed.mTier);
                    } else {
                        gtIdentityMissing = actualBlock == GregTechAPI.sBlockMachines;
                        actual = gtIdentityMissing ? null : HologramBlockIdentity.materialStack(actualBlock, meta);
                    }
                }
            } finally {
                HologramRuntimeMetrics.finish(HologramRuntimeMetrics.Activity.LOCAL_CONTROLLER_WORLD, observation);
            }
        }
        boolean unknown = !finalized && cell.unknown;
        String status = anchor ? "protected" : unknown ? "unsupported" : "missing";
        if (nativeTarget != null && !anchor) {
            boolean same = !observationMissing && !gtIdentityMissing && actualBlock == block && meta == wantMeta;
            if (same && target != null && target.getItem() instanceof ItemMachines)
                same = actual != null && actual.getItemDamage() == target.getItemDamage()
                    && actualFacing == targetFacing;
            status = same ? "satisfied"
                : observationMissing || gtIdentityMissing ? "unknown"
                    : actualBlock == Blocks.air ? "missing" : "occupied";
        } else if (!installedOnly && !alreadyDetached && world.isRemote && !anchor) {
            status = site.observe(
                cell.element,
                observationMissing || gtIdentityMissing,
                actualBlock,
                meta,
                actual,
                actualFacing,
                block,
                wantMeta,
                target,
                targetFacing,
                unknown || block == hint,
                hatch);
        }
        if (installedOnly) {
            wantId = "minecraft:air";
            block = Blocks.air;
            wantMeta = 0;
            registeredTarget = "minecraft:air";
            status = "siteOnly";
        }
        int[] hintTint = null;
        if (!finalized && cell.hintTint != null) {
            hintTint = new int[cell.hintTint.length];
            for (int i = 0; i < hintTint.length; i++) hintTint[i] = cell.hintTint[i];
        }
        return new HologramControllerTarget.Cell(
            bx,
            by,
            bz,
            dx,
            dy,
            dz,
            id,
            wantId,
            meta,
            wantMeta,
            id == null || id.isEmpty() || "null".equals(id) ? null : actualBlock,
            registeredTarget == null ? null : block,
            actual,
            target,
            actualDisplay,
            targetDisplay,
            anchor,
            !finalized && cell.iconOnly,
            unknown || block == hint,
            status,
            finalized ? HologramCellPolicy.hatchTier(previewStack) == Integer.MAX_VALUE ? "block" : "hatch" : cell.role,
            finalized ? "" : cell.family,
            target != null && target.getItem() instanceof ItemMachines ? "item" : finalized ? "block" : cell.renderKind,
            anchor || finalized ? "" : cell.prompt,
            actualFacing,
            targetFacing,
            finalized || cell.hintIcons == null ? null : cell.hintIcons.clone(),
            hintTint,
            finalized ? -1 : cell.hintIndex,
            observationMissing || gtIdentityMissing,
            !finalized && cell.nativeSourceWater ? HologramControllerTarget.TargetKind.MACHINE_SOURCE_WATER
                : nativeWorkflow && !installedOnly && block == Blocks.air
                    ? HologramControllerTarget.TargetKind.REQUIRED_AIR
                    : HologramControllerTarget.TargetKind.MATERIAL);
    }

    private void writeCandidates(NBTTagCompound row, HologramCapture.Cell cell, ItemStack material) {
        nativeOffers(cell, material).writeTo(row);
    }

    private NativeOffers nativeOffers(HologramCapture.Cell cell, ItemStack material) {
        return nativeOffers(cell, material, -1);
    }

    /** Six-face proof is requested only by selectedOffers, for its current model at this position. */
    private NativeOffers nativeOffers(HologramCapture.Cell cell, ItemStack material, int selectedFacingMask) {
        List<ItemStack> candidates = cell.candidates == null ? java.util.Collections.emptyList() : cell.candidates;
        int nativeFacingMask = nativeTarget == null ? -1
            : selectedFacingMask >= 0 ? selectedFacingMask : facingMask(cell, material);
        NativeClassOffers options;
        {
            List<String> roles = new ArrayList<>(candidates.size());
            int[] tiers = new int[candidates.size()];
            byte[] masks = new byte[candidates.size()];
            for (int index = 0; index < candidates.size(); index++) {
                ItemStack candidate = candidates.get(index);
                roles.add(HologramCellPolicy.candidateRole(cell, candidate));
                int tier = HologramCellPolicy.hatchTier(candidate);
                tiers[index] = tier == Integer.MAX_VALUE ? -1 : tier;
                if (tier != Integer.MAX_VALUE) masks[index] = (byte) (nativeFacingMask >= 0
                    ? (HologramValues.sameMaterial(material, candidate) ? nativeFacingMask : 0)
                    : facingMask(cell, candidate));
            }
            options = new NativeClassOffers(candidates, roles, tiers, masks);
        }
        int chosen = material == null ? -1
            : options.selectedByMaterial.getOrDefault(HologramBlueprintResources.ExactKey.borrowed(material), -1);
        int mask = chosen < 0 ? (HologramCellPolicy.hatchTier(material) == Integer.MAX_VALUE ? 0
            : nativeFacingMask >= 0 ? nativeFacingMask : facingMask(cell, material)) : options.facingMasks[chosen];
        return new NativeOffers(
            options,
            cell.role,
            chosen,
            mask,
            cell.candidateComplete,
            cell.candidateBoundary,
            cell.nativeCandidateCount);
    }

    private int facingMask(HologramCapture.Cell cell, ItemStack sample) {
        if (nativeTarget != null) {
            var target = nativeTargetCell(
                cell.x - detachedTile.xCoord,
                cell.y - detachedTile.yCoord,
                cell.z - detachedTile.zCoord);
            if (target != null && target.facing() >= 0 && HologramValues.sameMaterial(target.material(), sample))
                return 1 << target.facing();
            return 0; // A different model gets its facing from the next complete native replay.
        }
        if (cell.element == null) return 0;
        Map<HologramBlueprintResources.ExactKey, Integer> masks = facingMasks
            .computeIfAbsent(cell.element, ignored -> new HashMap<>());
        Integer present = masks.get(HologramBlueprintResources.ExactKey.borrowed(sample));
        if (present != null) return present;
        int mask = HologramPreviewHatchFacings
            .mask(HologramCellPolicy.previewHatchFacings(cell, sample, detachedContext, facing));
        masks.put(new HologramBlueprintResources.ExactKey(sample, null), mask);
        return mask;
    }

    private Chunk loadedChunk(int bx, int by, int bz) {
        if (by < 0 || by >= world.getHeight()) return null;
        int cx = bx >> 4, cz = bz >> 4;
        if (borrowingClientChunks) {
            long key = ChunkCoordIntPair.chunkXZ2Int(cx, cz);
            Chunk known = clientChunks.get(key);
            if (known != null) return known;
            Chunk chunk = loadChunk(cx, cz);
            if (chunk != null && !(chunk instanceof EmptyChunk)) clientChunks.put(key, chunk);
            return chunk;
        }
        return loadChunk(cx, cz);
    }

    private Chunk loadChunk(int cx, int cz) {
        return world.getChunkProvider()
            .chunkExists(cx, cz) ? world.getChunkFromChunkCoords(cx, cz) : null;
    }

    private static boolean emptySection(Chunk chunk, int x, int y, int z) {
        var sections = chunk.getBlockStorageArray();
        int index = y >> 4;
        if (index >= sections.length) return false;
        var section = sections[index];
        return section == null || section.isEmpty() && section.getExtBlockMetadata(x & 15, y & 15, z & 15) == 0;
    }
}
