// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.Set;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.world.World;

import com.github.bsideup.jabel.Desugar;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Projection;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.ServerObservation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Stage;

import gregtech.api.GregTechAPI;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;

/** Native construct output is the sole structure definition. No factory/class/profile recognition is used here. */
final class HologramNativeProjectionJob implements HologramConstructionJobs.Source {

    enum State {
        ACTIVE,
        COMPLETE,
        STOPPED,
        RECOVERY_PENDING
    }

    private static final class Baseline {

        final java.lang.ref.WeakReference<World> world;
        final int x, y, z, facing, id;
        final List<HologramNativeTargetPlan.Offset> offsets;
        NBTTagCompound siteSettings = new NBTTagCompound();
        List<HologramNativeTargetPlan.Cell> siteCells = java.util.Collections.emptyList();
        HologramLocalControllerCapture.PriorCellLookup priorCells;
        NBTTagCompound siteRecovery;
        CompletedSite completion;
        HologramNativeSitePlan.ReadSet readSet;
        java.util.UUID displayActor;
        String displayTool;
        long displayRevision;

        Baseline(BaseMetaTileEntity controller, List<HologramNativeTargetPlan.Offset> offsets) {
            world = new java.lang.ref.WeakReference<>(controller.getWorldObj());
            x = controller.xCoord;
            y = controller.yCoord;
            z = controller.zCoord;
            id = controller.getMetaTileID();
            facing = ((MTEEnhancedMultiBlockBase<?>) controller.getMetaTileEntity()).getExtendedFacing()
                .ordinal();
            this.offsets = offsets;
        }

        boolean matches(BaseMetaTileEntity controller) {
            return world.get() == controller.getWorldObj() && x == controller.xCoord
                && y == controller.yCoord
                && z == controller.zCoord
                && id == controller.getMetaTileID()
                && controller.getMetaTileEntity() instanceof MTEEnhancedMultiBlockBase<?>machine
                && machine.getExtendedFacing()
                    .ordinal() == facing;
        }
    }

    private static final Map<BaseMetaTileEntity, Baseline> BASELINES = new java.util.WeakHashMap<>();
    private static final Map<World, Baseline> WATCHED_SITES = new java.util.WeakHashMap<>();
    private static volatile boolean watchedSitesPresent;
    private static long nextDisplayRevision;
    private static final int BASELINE_CELLS = 1_000_000;

    static synchronized void clearBaselines() {
        BASELINES.clear();
        WATCHED_SITES.clear();
        watchedSitesPresent = false;
    }

    static synchronized void worldUnloaded(World world) {
        BASELINES.entrySet()
            .removeIf(entry -> entry.getValue().world.get() == world);
        WATCHED_SITES.remove(world);
        watchedSitesPresent = !WATCHED_SITES.isEmpty();
    }

    static void worldChanged(World world, int x, int y, int z, boolean column, boolean notification) {
        if (world.isRemote) return;
        HologramNativeSitePlan.displayWorldChanged(world, x, y, z, column, notification);
        if (!watchedSitesPresent) return;
        synchronized (HologramNativeProjectionJob.class) {
            var baseline = WATCHED_SITES.get(world);
            if (baseline == null) return;
            var completion = baseline.completion;
            boolean relevant;
            if (baseline.readSet != null) {
                relevant = baseline.readSet.changed(world, x, y, z, column, notification);
            } else if (column) relevant = completion.columns.contains(columnKey(x, z));
            else if (x == baseline.x && y == baseline.y && z == baseline.z) relevant = !notification;
            else {
                var member = completion.member(x - baseline.x, y - baseline.y, z - baseline.z);
                relevant = member != null && (!notification || !completion.matchesMember(world, member, x, y, z));
            }
            if (!relevant) return;
            WATCHED_SITES.remove(world);
            watchedSitesPresent = !WATCHED_SITES.isEmpty();
            // Keep the previous range for restoration, while rejecting stale display and action admission.
            baseline.siteSettings.setBoolean("siteKnown", false);
            baseline.displayRevision = 0;
        }
    }

    private static long columnKey(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    /** Same rows admitted to construction. The completed result owns no strong world or controller reference. */
    private static final class CompletedSite {

        final it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<HologramNativeTargetPlan.Cell> cells = new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();
        final it.unimi.dsi.fastutil.longs.LongOpenHashSet columns = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        final List<HologramNativeTargetPlan.Cell> hatches = new ArrayList<>();
        final List<HologramNativeTargetPlan.Cell> target;
        final java.util.UUID actor;
        private HologramNativeSiteSnapshot building;
        NBTTagCompound snapshot;
        int occupied;

        CompletedSite(BaseMetaTileEntity controller, List<HologramNativeTargetPlan.Cell> target, long revision,
            java.util.UUID actor) {
            this.target = target;
            this.actor = actor;
            building = new HologramNativeSiteSnapshot(controller, target.size(), revision);
            columns.add(columnKey(controller.xCoord >> 4, controller.zCoord >> 4));
        }

        boolean add(BaseMetaTileEntity controller, HologramNativeTargetPlan.Cell cell) {
            var stack = cell.material();
            boolean hatch = stack != null && stack.getItem() instanceof gregtech.common.blocks.ItemMachines
                && gregtech.common.blocks.ItemMachines
                    .getMetaTileEntity(stack) instanceof gregtech.api.metatileentity.implementations.MTEHatch;
            if (cell.tileData() != null && !hatch
                || !HologramNativePreviewWorld.packable(cell.dx(), cell.dy(), cell.dz())) return false;
            if (hatch) hatches.add(cell);
            if (!cell.requiredAir()) occupied++;
            cells.put(com.gtnewhorizon.gtnhlib.util.CoordinatePacker.pack(cell.dx(), cell.dy(), cell.dz()), cell);
            columns.add(columnKey((controller.xCoord + cell.dx()) >> 4, (controller.zCoord + cell.dz()) >> 4));
            building.append(cell);
            return true;
        }

        void complete(BaseMetaTileEntity controller, NBTTagCompound settings) throws IOException {
            NBTTagCompound portable = new NBTTagCompound();
            HologramNativeConfiguration.capture(controller, null, portable);
            settings.setTag("siteControllerConfiguration", portable);
            settings.setBoolean(
                "siteControllerCopyRequiresPlayer",
                controller.getMetaTileEntity() instanceof gregtech.api.interfaces.IDataCopyable);
            settings.setBoolean("siteKnown", true);
            settings.setBoolean("siteMainRecovered", true);
            settings.setBoolean("siteInheritedParameters", false);
            settings.setBoolean("presetActive", false);
            settings.setBoolean("noHatches", false);
            settings.setInteger("hatchTier", -1);
            settings.removeTag("hatchProfile");
            settings.setInteger("siteNonAir", occupied);
            var choices = new NBTTagList();
            var world = controller.getWorldObj();
            for (var cell : hatches) {
                if (!matchesMember(
                    world,
                    cell,
                    controller.xCoord + cell.dx(),
                    controller.yCoord + cell.dy(),
                    controller.zCoord + cell.dz()))
                    throw new IOException("Installed hatch no longer matches the target");
                var material = cell.material();
                var row = new NBTTagCompound();
                row.setInteger("x", cell.dx());
                row.setInteger("y", cell.dy());
                row.setInteger("z", cell.dz());
                row.setInteger("id", material.getItemDamage());
                row.setInteger("facing", cell.facing());
                row.setBoolean("siteNativeAccepted", true);
                row.setTag("item", material.writeToNBT(new NBTTagCompound()));
                var display = cell.display();
                if (display != null) row.setTag("display", display);
                choices.appendTag(row);
            }
            settings.setTag("nativeHatchChoices", choices);
            snapshot = building.finish(settings);
            building = null;
        }

        boolean matches(BaseMetaTileEntity controller, NBTTagCompound settings) throws IOException {
            var state = HologramOreCenterSiteAccess.read(controller);
            var channels = settings.getCompoundTag("channels");
            int sectors = channels.hasKey("ore_center_sectors", 3) ? channels.getInteger("ore_center_sectors") : 1;
            if (!state.includesPortCount() || state.main() != settings.getInteger("main")
                || state.sectorCount() != sectors
                || state.ports() != hatches.size()
                || !HologramNativeConfiguration
                    .matches(controller, null, settings.getCompoundTag("siteControllerConfiguration")))
                return false;
            var world = controller.getWorldObj();
            for (var cell : hatches) {
                int x = controller.xCoord + cell.dx(), y = controller.yCoord + cell.dy(),
                    z = controller.zCoord + cell.dz();
                if (!matchesMember(world, cell, x, y, z)) return false;
            }
            return true;
        }

        HologramNativeTargetPlan.Cell member(int dx, int dy, int dz) {
            return HologramNativePreviewWorld.packable(dx, dy, dz)
                ? cells.get(com.gtnewhorizon.gtnhlib.util.CoordinatePacker.pack(dx, dy, dz))
                : null;
        }

        boolean matchesMember(World world, HologramNativeTargetPlan.Cell cell, int x, int y, int z) {
            if (!world.blockExists(x, y, z) || world.getBlock(x, y, z) != cell.block()
                || world.getBlockMetadata(x, y, z) != cell.metadata()) return false;
            if (!cell.block()
                .hasTileEntity(cell.metadata())) return true;
            var material = cell.material();
            if (!(world.getTileEntity(x, y, z) instanceof BaseMetaTileEntity tile) || tile.isInvalid()
                || material == null
                || tile.getMetaTileID() != material.getItemDamage()
                || tile.getFrontFacing()
                    .ordinal() != cell.facing())
                return false;
            var desired = cell.display();
            if (desired != null && desired.hasKey("color", 3) && desired.getInteger("color") != tile.getColorization())
                return false;
            try {
                return HologramValues.same(material, HologramGtNativeItemState.sample(cell.block(), tile));
            } catch (RuntimeException | LinkageError unavailable) {
                return false;
            }
        }

        NBTTagCompound display(long revision) {
            var display = HologramSnapshotPalette.rebindPackedMetadata(snapshot);
            display.setLong("nativeTargetRevision", revision);
            display.setString("generation", "native-completed:" + revision);
            display.setBoolean("siteFromCompletedTarget", true);
            return display;
        }

        void subtract(HologramNativeMaterialDelta.Builder recovery, int dx, int dy, int dz) {
            var cell = member(dx, dy, dz);
            if (cell != null) recovery.remove(false, cell.block(), cell.material(), -1);
        }
    }

    private final HologramWorkspace.ActionEndpoint endpoint;
    private final HologramSession session;
    private final Projection intent;
    private final HologramStockNativeEntry.Submission submission;
    private final BaseMetaTileEntity controller;
    private final MTEEnhancedMultiBlockBase<?> machine;
    private final ExtendedFacing facing;
    private PreparedTarget target;
    private CompletedSite completion;
    private NBTTagCompound completedSettings;
    private final long started = System.nanoTime();
    private boolean initialized;
    private boolean synchronizesHistory;
    private Baseline previous;
    private List<HologramNativeTargetPlan.Offset> targetOffsets = Collections.emptyList();
    private List<HologramNativeTargetPlan.Offset> oldOnlyOffsets = Collections.emptyList();
    private Set<HologramNativeTargetPlan.Offset> newMembers;
    private final PriorityQueue<HologramNativeTargetPlan.Cell> work = new PriorityQueue<>(
        Comparator.comparingInt(HologramNativeTargetPlan.Cell::dy)
            .reversed()
            .thenComparingInt(HologramNativeTargetPlan.Cell::dz)
            .thenComparingInt(HologramNativeTargetPlan.Cell::dx));
    private int preparePhase, prepareCursor;
    private long preparedTotal;
    private HologramMaterials.Context stock, recovery;
    private final Map<HologramBlueprintResources.ExactKey, ItemStack> funding = new LinkedHashMap<>();
    private HologramNativeConstruction.ProjectionCache placements = new HologramNativeConstruction.ProjectionCache();
    private final boolean creative;
    private int next;
    private boolean anchorRemoved, startedWriting;
    private boolean voucherNeeded;
    private boolean exactFunding;
    private Iterator<ItemStack> upperBoundRows, fundRows;
    private Iterator<HologramNativeTargetPlan.Cell> fallbackRows;

    HologramNativeProjectionJob(HologramWorkspace.ActionEndpoint endpoint, HologramSession session, Projection intent,
        int encodedFacing, boolean creative, HologramStockNativeEntry.Submission submission, PreparedTarget prepared)
        throws IOException {
        this.endpoint = endpoint;
        this.session = session;
        this.intent = intent;
        this.submission = submission;
        this.creative = creative;
        target = prepared;
        controller = controller(endpoint, intent, session.x, session.y, session.z, encodedFacing);
        if (!prepared.matches(submission, controller)) throw new IOException("当前原生目标已变化，请重新打开或应用配置。");
        machine = (MTEEnhancedMultiBlockBase<?>) controller.getMetaTileEntity();
        facing = machine.getExtendedFacing();
        requirePortableConfiguration();
        if (!current()) throw new IOException("原生目标准备期间控制器、访问权限或工具已变化。");
    }

    /** Preparation uses the existing job budget; native checks remain indivisible server callbacks. */
    private boolean initialize(long deadline) throws IOException {
        while (System.nanoTime() < deadline) {
            requirePortableConfiguration();
            if (!current()) throw new IOException("施工上下文已变化。");
            switch (preparePhase) {
                case 0 -> {
                    previous = target.site;
                    synchronizesHistory = intent.operation() != Operation.BUILD;
                    if (!allows(intent.operation(), machine.mMachine ? Stage.FORMED : Stage.UNFORMED))
                        throw new IOException("当前原生成型状态不能执行此操作。");
                    if (intent.operation() != Operation.DEMOLISH) {
                        completedSettings = (NBTTagCompound) target.settings.copy();
                        targetOffsets = new ArrayList<>(target.cells.size());
                        completedSettings.setInteger("siteFootprintCells", target.cells.size());
                        if (HologramOreCenterSiteAccess.stablePorts(machine)) completion = new CompletedSite(
                            controller,
                            target.cells,
                            intent.targetRevision(),
                            endpoint.player.getUniqueID());
                    }
                    if (intent.operation() == Operation.REPLACE) {
                        newMembers = new HashSet<>();
                        oldOnlyOffsets = new ArrayList<>();
                    } else if (intent.operation() == Operation.DEMOLISH && previous != null) {
                        oldOnlyOffsets = previous.offsets;
                    }
                    stock = new HologramMaterials.Context(endpoint.player, session.materialSettings, session.slot);
                    session.materialContext = stock;
                    recovery = HologramDemolition.recoveryContext(endpoint.player, session.slot, intent.destination());
                    if (!creative && intent.operation() != Operation.DEMOLISH) {
                        var upper = session.jobVoucherRequested || target.demand == null ? null
                            : target.demand.maximumPayment(target.cells.size());
                        if (upper == null) exactFunding = true;
                        else upperBoundRows = upper.iterator();
                    }
                    preparePhase++;
                }
                case 1 -> {
                    if (intent.operation() != Operation.DEMOLISH) {
                        var cells = target.cells;
                        while (prepareCursor < cells.size() && System.nanoTime() < deadline) {
                            var cell = cells.get(prepareCursor++);
                            var offset = offset(cell);
                            targetOffsets.add(offset);
                            if (newMembers != null) newMembers.add(offset);
                            addWork(cell);
                            if (completion != null && !completion.add(controller, cell)) completion = null;
                        }
                        if (prepareCursor < cells.size()) return false;
                    }
                    target = null;
                    prepareCursor = 0;
                    preparePhase++;
                }
                case 2 -> {
                    if (synchronizesHistory && previous != null) {
                        var old = previous.offsets;
                        while (prepareCursor < old.size() && System.nanoTime() < deadline) {
                            var offset = old.get(prepareCursor++);
                            // Existing target positions take precedence over proved old removal rows.
                            if (newMembers != null) {
                                if (newMembers.contains(offset)) continue;
                                oldOnlyOffsets.add(offset);
                            }
                            addWork(air(offset));
                        }
                        if (prepareCursor < old.size()) return false;
                    }
                    newMembers = null;
                    preparePhase++;
                }
                case 3 -> {
                    var stage = machine.mMachine ? Stage.FORMED : Stage.UNFORMED;
                    if (!allows(intent.operation(), stage)) throw new IOException("当前结构状态不能执行此操作：" + stage);
                    targetOffsets = Collections.unmodifiableList(targetOffsets);
                    oldOnlyOffsets = Collections.unmodifiableList(oldOnlyOffsets);
                    preparedTotal = work.size() + (intent.operation() == Operation.DEMOLISH ? 1 : 0);
                    initialized = true;
                    return true;
                }
                default -> throw new IOException("原生准备阶段无效。");
            }
        }
        return false;
    }

    private void addWork(HologramNativeTargetPlan.Cell cell) throws IOException {
        if (cell.dx() == 0 && cell.dy() == 0 && cell.dz() == 0) return;
        if (exactFunding) fund(cell);
        else requireLoaded(session.x + cell.dx(), session.y + cell.dy(), session.z + cell.dz());
        work.add(cell.execution());
    }

    private void requireLoaded(int x, int y, int z) throws IOException {
        if (!endpoint.world.blockExists(x, y, z)) throw new IOException("施工范围包含未加载区块。");
    }

    private void keepRecoveryFootprint() throws IOException {
        var targets = targetOffsets;
        var oldOnly = oldOnlyOffsets;
        List<HologramNativeTargetPlan.Offset> restoration;
        if (targets.isEmpty()) restoration = oldOnly;
        else if (oldOnly.isEmpty()) restoration = targets;
        else restoration = new AbstractList<>() {

            @Override
            public int size() {
                return targets.size() + oldOnly.size();
            }

            @Override
            public HologramNativeTargetPlan.Offset get(int index) {
                return index < targets.size() ? targets.get(index) : oldOnly.get(index - targets.size());
            }
        };
        // Interrupted replacements must keep the union, including newly touched positions, until success.
        synchronized (HologramNativeProjectionJob.class) {
            if (previous != null
                && (cachedBaseline(controller) != previous || !previous.siteSettings.getBoolean("siteKnown")))
                throw new IOException("现场已变化，请重新读取后确认。");
            BASELINES.remove(controller);
            Baseline retained = baseline(controller, restoration, true);
            if (previous != null) retained.siteSettings = (NBTTagCompound) previous.siteSettings.copy();
        }
        oldOnlyOffsets = Collections.emptyList();
        previous = null;
    }

    private static HologramNativeTargetPlan.Offset offset(HologramNativeTargetPlan.Cell cell) {
        return new HologramNativeTargetPlan.Offset(cell.dx(), cell.dy(), cell.dz());
    }

    private static HologramNativeTargetPlan.Cell air(HologramNativeTargetPlan.Offset offset) {
        return new HologramNativeTargetPlan.Cell(
            offset.x(),
            offset.y(),
            offset.z(),
            Blocks.air,
            0,
            null,
            -1,
            null,
            null,
            null,
            null,
            true);
    }

    /** A PROBE owns only its footprint run, and releases it at every terminal boundary. */
    static final class Observation implements AutoCloseable {

        private final HologramStockNativeEntry.Submission submission;
        private final BaseMetaTileEntity controller;
        private HologramNativeSitePlan site;
        private NBTTagCompound siteSettings = new NBTTagCompound();
        private boolean siteRead;
        private boolean closed;
        private ServerObservation result;
        private NBTTagCompound frozenSnapshot;
        private Baseline proved;

        Observation(HologramStockNativeEntry.Submission submission) throws IOException {
            this.submission = submission;
            var intent = submission.intent;
            controller = controller(
                submission.endpoint,
                intent.projection(),
                intent.x(),
                intent.y(),
                intent.z(),
                intent.facing());
            boolean formed = ((MTEEnhancedMultiBlockBase<?>) controller.getMetaTileEntity()).mMachine;
            siteRead = formed && intent.projection()
                .configuration()
                .getBoolean("readSiteSettings");
            if (siteRead) {
                var requested = intent.projection()
                    .configuration();
                requested.setInteger("main", intent.main());
                var channels = new NBTTagCompound();
                intent.projection()
                    .channels()
                    .forEach(channels::setInteger);
                requested.setTag("channels", channels);
                long revision = intent.projection()
                    .targetRevision();
                long knownDisplay = requested.getLong(HologramStockNativeWire.SITE_DISPLAY_REVISION);
                requested.removeTag(HologramStockNativeWire.SITE_DISPLAY_REVISION);
                var paints = new NBTTagList();
                var retained = retainedBaseline(controller, submission, knownDisplay, paints);
                var completed = retained == null ? completedBaseline(controller, submission) : null;
                if (retained != null) {
                    proved = retained;
                    siteSettings = (NBTTagCompound) retained.siteSettings.copy();
                    siteSettings.setBoolean(HologramStockNativeWire.SITE_DISPLAY_RETAINED, true);
                    siteSettings.setLong(HologramStockNativeWire.SITE_DISPLAY_REVISION, retained.displayRevision);
                    siteSettings.setLong(HologramStockNativeWire.SITE_DISPLAY_BASE, knownDisplay);
                    if (paints.tagCount() > 0) siteSettings.setTag(HologramStockNativeWire.SITE_DISPLAY_PAINTS, paints);
                    for (String metric : new String[] { "siteNativeCalls", "siteNativeCaptureCalls", "siteUniqueCells",
                        "siteCellReads", "siteTileNbtCaptures", "siteNativeCaptureNanos", "siteAcceptanceNanos" })
                        siteSettings.setLong(metric, 0);
                    siteSettings.setLong("siteTileNbtCaptures", paints.tagCount());
                } else if (completed != null) {
                    proved = completed;
                    siteSettings = (NBTTagCompound) completed.siteSettings.copy();
                    siteSettings.setBoolean("siteFromCompletedTarget", true);
                    frozenSnapshot = completed.completion.display(revision);
                    if (submission.toolId.equals(completed.displayTool)) {
                        siteSettings.setLong(HologramStockNativeWire.SITE_DISPLAY_REVISION, completed.displayRevision);
                        frozenSnapshot
                            .setLong(HologramStockNativeWire.SITE_DISPLAY_REVISION, completed.displayRevision);
                    }
                } else site = HologramNativeSitePlan.beginDisplay(controller, requested, revision);
            }
        }

        boolean advance(long deadline) throws IOException {
            if (closed) throw new IOException("原生观察请求已关闭。");
            requireCurrent();
            if (result != null) return true;
            if (System.nanoTime() >= deadline) return false;
            var intent = submission.intent;
            var machine = (MTEEnhancedMultiBlockBase<?>) controller.getMetaTileEntity();
            if (!machine.mMachine || !siteRead) {
                // Native formation is a cached field, not a request to run another machine check.
                var planning = new NBTTagCompound();
                if (!machine.mMachine) {
                    planning.setInteger("main", intent.main());
                    var channels = new NBTTagCompound();
                    intent.projection()
                        .channels()
                        .forEach(channels::setInteger);
                    planning.setTag("channels", channels);
                    planning.setBoolean("sitePlanning", true);
                    planning.setBoolean("siteReadSkipped", true);
                }
                if (site != null) {
                    site.close();
                    site = null;
                }
                result = new ServerObservation(
                    intent.projection()
                        .controller(),
                    intent.x(),
                    intent.y(),
                    intent.z(),
                    machine.mMachine ? Stage.FORMED : Stage.UNFORMED,
                    intent.projection()
                        .targetRevision(),
                    "",
                    planning);
                return true;
            }
            if (site != null) {
                if (!site.advance(deadline)) return false;
                siteSettings = retainProvedSettings(controller, site.settings());
                if (siteSettings.getBoolean("siteKnown")) {
                    siteSettings.setBoolean("presetActive", false);
                    siteSettings.setInteger("hatchTier", -1);
                    siteSettings.removeTag("hatchProfile");
                    requireCurrent();
                    frozenSnapshot = site.takeDisplaySnapshot(siteSettings);
                    proved = rememberProvedSite(
                        controller,
                        siteSettings,
                        site.siteCells(),
                        frozenSnapshot,
                        site.takePriorCellLookup(),
                        submission);
                }
                site.close();
                site = null;
            }
            requireCurrent();
            var stage = machine.mMachine ? Stage.FORMED : Stage.UNFORMED;
            if (siteRead && proved == null) rememberSite(controller, java.util.Collections.emptyList(), siteSettings);
            // A state-only observation may read a requested target, but cannot turn it into old removal scope.
            result = new ServerObservation(
                intent.projection()
                    .controller(),
                intent.x(),
                intent.y(),
                intent.z(),
                stage,
                intent.projection()
                    .targetRevision(),
                "",
                siteSettings);
            if (site != null) {
                site.close();
                site = null;
            }
            return true;
        }

        private void requireCurrent() throws IOException {
            if (closed || !submission.current()) throw new IOException("原生观察请求已变化。");
            var intent = submission.intent;
            if (controller(
                submission.endpoint,
                intent.projection(),
                intent.x(),
                intent.y(),
                intent.z(),
                intent.facing()) != controller) throw new IOException("原生观察期间控制器或访问权限已变化。");
        }

        ServerObservation result() {
            return result;
        }

        NBTTagCompound snapshot() {
            return frozenSnapshot;
        }

        HologramStockNativeEntry.Submission submission() {
            return submission;
        }

        PreparedTarget finalizedSite() throws IOException {
            var actual = cachedBaseline(controller);
            if (proved == null || actual != proved || !siteStillProved(controller, actual))
                throw new IOException("现场范围尚未被原生流程完整证明，不能替换或拆除。");
            return new PreparedTarget(
                submission,
                controller,
                Operation.REPLACE,
                actual,
                actual.siteCells,
                actual.siteSettings,
                null);
        }

        public void close() {
            if (closed) return;
            closed = true;
            if (site != null) {
                site.close();
                site = null;
            }
            // The send path takes ownership before the ingress lease retires.
            frozenSnapshot = null;
        }
    }

    /** A publication can be consumed by one authenticated action; client packets supply no execution rows. */
    @Desugar
    record TargetOffer(List<HologramNativeTargetPlan.Cell> cells, NBTTagCompound settings,
        HologramNativeMaterialDelta demand) {

        TargetOffer {
            settings = (NBTTagCompound) settings.copy();
        }
    }

    @Desugar
    record PreparedTarget(HologramStockNativeEntry.Submission publisher, BaseMetaTileEntity controller,
        Operation operation, Baseline site, List<HologramNativeTargetPlan.Cell> cells, NBTTagCompound settings,
        HologramNativeMaterialDelta demand) {

        boolean matches(HologramStockNativeEntry.Submission submission, BaseMetaTileEntity actual) {
            var p = publisher.intent;
            var n = submission.intent;
            var old = p.projection();
            var next = n.projection();
            return publisher.endpoint == submission.endpoint && publisher.projector == submission.projector
                && publisher.inventory == submission.inventory
                && publisher.slots == submission.slots
                && actual == controller
                && p.x() == n.x()
                && p.y() == n.y()
                && p.z() == n.z()
                && p.slot() == n.slot()
                && p.side() == n.side()
                && p.facing() == n.facing()
                && old.controller() == next.controller()
                && old.targetRevision() == next.targetRevision()
                && n.request()
                    .sequence()
                    > p.request()
                        .sequence()
                && (operation == next.operation()
                    || operation == Operation.REPLACE && next.operation() == Operation.DEMOLISH)
                && (next.operation() == Operation.DEMOLISH || !cells.isEmpty())
                && (site == null || siteStillProved(actual, site))
                && submission.current()
                && allows(
                    next.operation(),
                    ((MTEEnhancedMultiBlockBase<?>) actual.getMetaTileEntity()).mMachine ? Stage.FORMED
                        : Stage.UNFORMED);
        }

        int main() {
            return Math.max(1, settings.getInteger("main"));
        }
    }

    /** Owned logical-server work. Uses the same native producer as the integrated host's preview. */
    static final class Preparation implements AutoCloseable {

        private final HologramStockNativeEntry.Submission submission;
        private final BaseMetaTileEntity controller;
        private final Baseline site;
        private final NBTTagCompound settings;
        private final Operation operation;
        private HologramLocalControllerCapture capture;
        private PreparedTarget target;
        private NBTTagCompound snapshot;

        Preparation(HologramStockNativeEntry.Submission submission, TargetOffer local) throws IOException {
            this.submission = submission;
            var request = submission.intent;
            var projection = request.projection();
            operation = projection.operation();
            controller = controller(
                submission.endpoint,
                projection,
                request.x(),
                request.y(),
                request.z(),
                request.facing());
            if (!allows(operation, stage())) throw new IOException("当前原生成型状态不能执行此操作。");
            site = operation == Operation.BUILD ? null : cachedBaseline(controller);
            if (operation != Operation.BUILD && (site == null || !site.siteSettings.getBoolean("siteKnown")))
                throw new IOException("请先完整读取现场配置，再替换或拆除。");
            settings = targetSettings(request, site);
            if (operation == Operation.DEMOLISH) ready(Collections.emptyList(), null);
            else if (local != null) {
                if (!matchesOffer(local.settings, request, settings)) throw new IOException("预览与本次提交的原生配置已变化。");
                if (!local.cells.isEmpty()) ready(local.cells, local.demand);
                else if (sameSiteTarget(site, projection, request.main(), request.noHatches()))
                    ready(site.siteCells, null);
                else throw new IOException("已定稿预览没有可交接的原生目标。");
            } else
                if (sameSiteTarget(site, projection, request.main(), request.noHatches())) ready(site.siteCells, null);
                else {
                    capture = new HologramLocalControllerCapture(
                        controller,
                        submission.endpoint.player.dimension,
                        request.side(),
                        submission.projector,
                        settings,
                        request.request()
                            .request()
                            .toString());
                    if (site != null) {
                        capture.adoptSite(site.siteCells, site.siteSettings);
                        if (site.priorCells != null) capture.adoptSiteRecovery(site.siteRecovery, site.priorCells);
                    }
                    capture.publishCompactTarget(projection.targetRevision());
                }
        }

        boolean advance(long deadline) throws IOException {
            var request = submission.intent;
            if (!submission.current()
                || controller(
                    submission.endpoint,
                    request.projection(),
                    request.x(),
                    request.y(),
                    request.z(),
                    request.facing()) != controller
                || !allows(operation, stage())
                || site != null && (site != cachedBaseline(controller) || !site.siteSettings.getBoolean("siteKnown")))
                throw new IOException("原生目标准备期间现场或访问权限已变化。");
            if (target != null) return true;
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) return false;
            var display = capture.stepTarget(8192, remaining);
            if (display == null) return false;
            var cells = capture.executionCells();
            if (cells.isEmpty()) throw new IOException("原生目标没有可施工范围。");
            snapshot = capture.takeCompactTarget(display, operation);
            ready(cells, display.materialDelta());
            return true;
        }

        private Stage stage() {
            return ((MTEEnhancedMultiBlockBase<?>) controller.getMetaTileEntity()).mMachine ? Stage.FORMED
                : Stage.UNFORMED;
        }

        private void ready(List<HologramNativeTargetPlan.Cell> cells, HologramNativeMaterialDelta demand) {
            settings.setBoolean("siteKnown", true);
            target = new PreparedTarget(submission, controller, operation, site, cells, settings, demand);
        }

        PreparedTarget target() {
            return target;
        }

        NBTTagCompound snapshot() {
            return snapshot;
        }

        ServerObservation observation() {
            var request = submission.intent;
            var metadata = new NBTTagCompound();
            if (site != null && target != null && target.cells == site.siteCells)
                metadata.setBoolean("preparedFromSite", true);
            return new ServerObservation(
                controller.getMetaTileID(),
                request.x(),
                request.y(),
                request.z(),
                stage(),
                request.projection()
                    .targetRevision(),
                "",
                metadata);
        }

        @Override
        public void close() {
            if (capture == null) return;
            capture.close();
            capture = null;
        }
    }

    private static boolean matchesOffer(NBTTagCompound offered, HologramStockNativeEntry.Intent request,
        NBTTagCompound settings) {
        if (offered.getInteger("main") != request.main() || offered.getBoolean("mainExplicit") != request.mainExplicit()
            || offered.getBoolean("noHatches") != request.noHatches()
            || !offered.getCompoundTag("channels")
                .equals(settings.getCompoundTag("channels")))
            return false;
        for (String option : new String[] { "presetActive", "hatchTier", "hatchDowngrade", "hatchProfile" })
            if (!java.util.Objects.equals(offered.getTag(option), settings.getTag(option))) return false;
        NBTTagList offeredChoices = offered.getTagList("nativeHatchChoices", 10);
        if (offeredChoices.tagCount() != request.projection()
            .hatches()
            .size()) return false;
        var choices = new java.util.HashSet<>(
            request.projection()
                .hatches());
        for (int i = 0; i < offeredChoices.tagCount(); i++) {
            var row = offeredChoices.getCompoundTagAt(i);
            if (!choices.remove(
                new HologramStockNativeWire.HatchChoice(
                    row.getInteger("x"),
                    row.getInteger("y"),
                    row.getInteger("z"),
                    row.getInteger("id"),
                    row.hasKey("facing", 3) ? row.getInteger("facing") : -1)))
                return false;
        }
        return choices.isEmpty();
    }

    private static NBTTagCompound targetSettings(HologramStockNativeEntry.Intent request, Baseline site) {
        var intent = request.projection();
        var config = intent.configuration();
        config.removeTag("readSiteSettings");
        config.setInteger("main", request.main());
        config.setBoolean("mainExplicit", request.mainExplicit());
        config.setBoolean("noHatches", request.noHatches());
        var channels = new NBTTagCompound();
        intent.channels()
            .forEach(channels::setInteger);
        config.setTag("channels", channels);
        var choices = new NBTTagList();
        for (var choice : intent.hatches()) {
            var row = new NBTTagCompound();
            row.setInteger("x", choice.dx());
            row.setInteger("y", choice.dy());
            row.setInteger("z", choice.dz());
            row.setInteger("id", choice.id());
            row.setInteger("facing", choice.facing());
            choices.appendTag(row);
        }
        config.setTag("nativeHatchChoices", choices);
        return HologramNativeTargetPlan.retainSiteChoices(config, site == null ? null : site.siteSettings);
    }

    private static BaseMetaTileEntity controller(HologramWorkspace.ActionEndpoint endpoint, Projection intent, int x,
        int y, int z, int facing) throws IOException {
        if (!HologramWorkspace.currentActionEndpoint(endpoint) || !endpoint.world.blockExists(x, y, z)
            || endpoint.world.getBlock(x, y, z) != GregTechAPI.sBlockMachines
            || !(endpoint.world.getTileEntity(x, y, z) instanceof BaseMetaTileEntity tile)
            || tile.isInvalid()
            || tile.getMetaTileID() != intent.controller()
            || !(tile.getMetaTileEntity() instanceof MTEEnhancedMultiBlockBase<?>machine)
            || machine.getExtendedFacing()
                .ordinal() != facing)
            throw new IOException("原生控制器、位置或朝向已变化。");
        if (!controllerAccessAllowed(endpoint.player, tile, machine))
            throw new IOException("你没有访问此控制器的权限，请由机主解除锁定或授权后重试。");
        if (endpoint.world.getTileEntity(x, y, z) != tile || tile.isInvalid()
            || tile.getMetaTileEntity() != machine
            || tile.getMetaTileID() != intent.controller()
            || machine.getExtendedFacing()
                .ordinal() != facing)
            throw new IOException("权限核对期间控制器已变化，请重新读取。");
        return tile;
    }

    /** The same native access rules used by the preset quote, independent of operator/creative privileges. */
    static boolean controllerAccessAllowed(EntityPlayerMP player, BaseMetaTileEntity tile,
        MTEEnhancedMultiBlockBase<?> machine) {
        if (player == null || player.isDead
            || player.capabilities == null
            || !player.capabilities.allowEdit
            || tile == null
            || tile.isInvalid()
            || machine == null
            || tile.getMetaTileEntity() != machine
            || machine.getBaseMetaTileEntity() != tile
            || !machine.isAccessAllowed(player)) return false;
        if (tile.privateAccess()) {
            var actor = player.getUniqueID();
            boolean ownerId = actor != null && actor.equals(tile.getOwnerUuid());
            boolean ownerName = player.getCommandSenderName() != null && player.getCommandSenderName()
                .equals(tile.getOwnerName());
            if (!ownerId && !ownerName) return false;
        }
        return !tile.isInvalid() && tile.getMetaTileEntity() == machine && machine.getBaseMetaTileEntity() == tile;
    }

    private static synchronized Baseline baseline(BaseMetaTileEntity controller,
        List<HologramNativeTargetPlan.Offset> offsets) {
        return baseline(controller, offsets, false);
    }

    private static Baseline baseline(BaseMetaTileEntity controller, List<HologramNativeTargetPlan.Offset> offsets,
        boolean frozen) {
        BASELINES.entrySet()
            .removeIf(
                entry -> entry.getKey()
                    .isInvalid());
        var old = cachedBaseline(controller);
        if (old != null) return old;
        int retained = BASELINES.values()
            .stream()
            .mapToInt(saved -> saved.offsets.size())
            .sum();
        while (!BASELINES.isEmpty() && (BASELINES.size() >= 128 || retained + offsets.size() > BASELINE_CELLS)) {
            var entry = BASELINES.entrySet()
                .iterator()
                .next();
            retained -= entry.getValue().offsets.size();
            BASELINES.remove(entry.getKey());
        }
        var saved = new Baseline(
            controller,
            frozen ? offsets : java.util.Collections.unmodifiableList(new ArrayList<>(offsets)));
        if (offsets.size() <= BASELINE_CELLS) BASELINES.put(controller, saved);
        return saved;
    }

    private static synchronized Baseline cachedBaseline(BaseMetaTileEntity controller) {
        var saved = BASELINES.get(controller);
        if (saved == null) return null;
        if (controller.isInvalid() || !saved.matches(controller)) {
            BASELINES.remove(controller);
            return null;
        }
        return saved;
    }

    static synchronized void rememberSite(BaseMetaTileEntity controller, List<HologramNativeTargetPlan.Offset> offsets,
        NBTTagCompound settings) {
        Baseline old = cachedBaseline(controller);
        java.util.Set<HologramNativeTargetPlan.Offset> history = new java.util.LinkedHashSet<>();
        if (settings.getBoolean("siteKnown")) history.addAll(offsets);
        else if (old != null) history.addAll(old.offsets);
        BASELINES.remove(controller);
        Baseline saved = baseline(controller, new ArrayList<>(history));
        saved.siteSettings = (NBTTagCompound) settings.copy();
    }

    private static synchronized Baseline rememberProvedSite(BaseMetaTileEntity controller, NBTTagCompound settings,
        List<HologramNativeTargetPlan.Cell> cells, NBTTagCompound snapshot, HologramNativeSitePlan.ReadSet prior,
        HologramStockNativeEntry.Submission submission) {
        // A successful observation owns unique, frozen rows. Coordinates are needed as Offset objects only
        // when a construction operation actually consumes the footprint.
        List<HologramNativeTargetPlan.Offset> coordinates = new java.util.AbstractList<>() {

            @Override
            public int size() {
                return cells.size();
            }

            @Override
            public HologramNativeTargetPlan.Offset get(int index) {
                var cell = cells.get(index);
                return new HologramNativeTargetPlan.Offset(cell.dx(), cell.dy(), cell.dz());
            }
        };
        BASELINES.remove(controller);
        Baseline saved = baseline(controller, coordinates, true);
        saved.siteCells = cells;
        saved.siteSettings = (NBTTagCompound) settings.copy();
        saved.priorCells = prior;
        saved.readSet = prior;
        if (prior != null && prior.center != null && cachedBaseline(controller) == saved) {
            saved.displayActor = submission.endpoint.actor;
            saved.displayTool = submission.toolId;
            saved.displayRevision = ++nextDisplayRevision;
            settings.setLong(HologramStockNativeWire.SITE_DISPLAY_REVISION, saved.displayRevision);
            snapshot.setLong(HologramStockNativeWire.SITE_DISPLAY_REVISION, saved.displayRevision);
            watch(controller, saved);
        }
        if (snapshot != null && prior != null) {
            saved.siteRecovery = new NBTTagCompound();
            for (String key : new String[] { "siteOccupied", "nativeSiteRecoveryRows", "nativeSiteRecoveryUnknown" })
                if (snapshot.hasKey(key)) saved.siteRecovery.setTag(
                    key,
                    snapshot.getTag(key)
                        .copy());
        }
        return saved;
    }

    private static boolean sameSiteTarget(Baseline site, Projection requested, int main, boolean noHatches) {
        if (site == null || site.siteCells.isEmpty()
            || !site.siteSettings.getBoolean("siteKnown")
            || main != site.siteSettings.getInteger("main")) return false;
        var channels = new NBTTagCompound();
        requested.channels()
            .forEach(channels::setInteger);
        if (!channels.equals(site.siteSettings.getCompoundTag("channels"))) return false;
        var config = requested.configuration();
        if (noHatches != site.siteSettings.getBoolean("noHatches")
            || config.getBoolean("presetActive") != site.siteSettings.getBoolean("presetActive")
            || config.getBoolean("hatchDowngrade") != site.siteSettings.getBoolean("hatchDowngrade")
            || (config.hasKey("hatchTier", 3) ? config.getInteger("hatchTier") : -1)
                != (site.siteSettings.hasKey("hatchTier", 3) ? site.siteSettings.getInteger("hatchTier") : -1)
            || !config.getCompoundTag("hatchProfile")
                .equals(site.siteSettings.getCompoundTag("hatchProfile")))
            return false;
        var installed = site.siteSettings.getTagList("nativeHatchChoices", 10);
        if (installed.tagCount() != requested.hatches()
            .size()) return false;
        for (var hatch : requested.hatches()) {
            boolean found = false;
            for (int i = 0; i < installed.tagCount(); i++) {
                var row = installed.getCompoundTagAt(i);
                if (row.getInteger("x") == hatch.dx() && row.getInteger("y") == hatch.dy()
                    && row.getInteger("z") == hatch.dz()
                    && row.getInteger("id") == hatch.id()
                    && row.getInteger("facing") == hatch.facing()) {
                    found = true;
                    break;
                }
            }
            if (!found) return false;
        }
        return true;
    }

    static synchronized NBTTagCompound retainProvedSettings(BaseMetaTileEntity controller, NBTTagCompound observed)
        throws IOException {
        Baseline cached = cachedBaseline(controller);
        if (observed.getBoolean("siteKnown") || cached == null || !cached.siteSettings.getBoolean("siteKnown"))
            return observed;
        if (!HologramNativeConfiguration
            .matches(controller, null, cached.siteSettings.getCompoundTag("siteControllerConfiguration")))
            return observed;
        NBTTagCompound retained = (NBTTagCompound) cached.siteSettings.copy();
        retained.setBoolean("siteDamaged", true);
        // History can supply a display/restoration baseline, never override a fresh failed proof.
        retained.setBoolean("siteKnown", false);
        retained.setInteger("siteUnknown", observed.getInteger("siteUnknown"));
        for (String key : new String[] { "siteNativeCalls", "siteUniqueCells", "siteCellReads", "siteTileNbtCaptures",
            "siteNativeCaptureCalls", "siteNativeCaptureNanos", "siteGeometryNanos", "siteGeometryNativeCalls",
            "siteAcceptanceNanos", "siteMainCandidates", "siteSizeSearchCandidates", "siteFixedParameterConfigurations",
            "siteLastCandidateFailure" }) if (observed.hasKey(key))
                retained.setTag(
                    key,
                    observed.getTag(key)
                        .copy());
        return retained;
    }

    static synchronized NBTTagCompound provedSettings(BaseMetaTileEntity controller) throws IOException {
        Baseline cached = cachedBaseline(controller);
        if (cached == null || !cached.siteSettings.getBoolean("siteKnown")) return null;
        NBTTagCompound configuration = cached.siteSettings.getCompoundTag("siteControllerConfiguration");
        if (!HologramNativeConfiguration.matches(controller, null, configuration)) return null;
        return (NBTTagCompound) cached.siteSettings.copy();
    }

    static synchronized List<HologramNativeTargetPlan.Offset> provedHistory(BaseMetaTileEntity controller) {
        Baseline cached = cachedBaseline(controller);
        return cached == null ? java.util.Collections.emptyList() : cached.offsets;
    }

    static synchronized int provedTargetSize(BaseMetaTileEntity controller) {
        Baseline cached = cachedBaseline(controller);
        if (cached == null) return 0;
        if (!cached.siteSettings.getBoolean("siteKnown")) return cached.offsets.size();
        int cells = cached.siteSettings.getInteger("siteFootprintCells");
        return cells > 0 ? cells : cached.offsets.size();
    }

    static synchronized boolean portableConfigurationChanged(BaseMetaTileEntity controller) throws IOException {
        Baseline cached = cachedBaseline(controller);
        return cached != null && cached.siteSettings.hasKey("siteControllerConfiguration", 10)
            && !HologramNativeConfiguration
                .matches(controller, null, cached.siteSettings.getCompoundTag("siteControllerConfiguration"));
    }

    static synchronized void rememberConstructedTarget(BaseMetaTileEntity controller,
        List<HologramNativeTargetPlan.Offset> target, NBTTagCompound settings, boolean synchronizesHistory) {
        Baseline history = cachedBaseline(controller);
        var retained = target;
        if (!synchronizesHistory && history != null && history.offsets != target) {
            var restored = new java.util.LinkedHashSet<>(target);
            restored.addAll(history.offsets);
            retained = Collections.unmodifiableList(new ArrayList<>(restored));
        }
        BASELINES.remove(controller);
        baseline(controller, retained, true).siteSettings = settings == null ? new NBTTagCompound()
            : (NBTTagCompound) settings.copy();
    }

    private static synchronized void keepCompletedSite(BaseMetaTileEntity controller, CompletedSite completion,
        NBTTagCompound settings, List<HologramNativeTargetPlan.Offset> targetOffsets) throws IOException {
        if (completion == null) return;
        NBTTagCompound settled = (NBTTagCompound) settings.copy();
        completion.complete(controller, settled);
        // Native formation and the cheap port/configuration read must agree on reentry before this can authorize.
        settled.setBoolean("siteKnown", false);
        BASELINES.remove(controller);
        var baseline = baseline(controller, java.util.Collections.unmodifiableList(targetOffsets), true);
        baseline.siteSettings = settled;
        baseline.siteCells = completion.target;
        baseline.completion = completion;
        baseline.priorCells = completion::subtract;
        baseline.siteRecovery = completion.snapshot;
        baseline.displayActor = completion.actor;
        baseline.displayRevision = ++nextDisplayRevision;
        watch(controller, baseline);
    }

    private static void watch(BaseMetaTileEntity controller, Baseline baseline) {
        var previous = WATCHED_SITES.put(controller.getWorldObj(), baseline);
        if (previous != null && previous != baseline) {
            previous.siteSettings.setBoolean("siteKnown", false);
            previous.displayRevision = 0;
        }
        watchedSitesPresent = true;
    }

    private static synchronized Baseline retainedBaseline(BaseMetaTileEntity controller,
        HologramStockNativeEntry.Submission submission, long revision, NBTTagList paints) {
        if (revision <= 0) return null;
        var site = WATCHED_SITES.get(controller.getWorldObj());
        if (site == null || site != cachedBaseline(controller)
            || site.displayRevision != revision
            || !submission.endpoint.actor.equals(site.displayActor)
            || !submission.toolId.equals(site.displayTool)) return null;
        try {
            if (site.readSet == null) return siteStillProved(controller, site) ? site : null;
            if (!site.siteSettings.getBoolean("siteKnown") || !HologramNativeConfiguration
                .matches(controller, null, site.siteSettings.getCompoundTag("siteControllerConfiguration")))
                return null;
            var changes = site.readSet.currentPaints(controller);
            if (changes == null) return null;
            if (!changes.isEmpty()) return refreshSitePaint(controller, site, changes, paints);
            return WATCHED_SITES.get(controller.getWorldObj()) == site ? site : null;
        } catch (IOException | RuntimeException | LinkageError invalid) {
            return null;
        }
    }

    private static Baseline refreshSitePaint(BaseMetaTileEntity controller, Baseline previous,
        Map<Integer, HologramNativeTargetPlan.Cell> changes, NBTTagList paints) {
        if (WATCHED_SITES.get(controller.getWorldObj()) != previous || cachedBaseline(controller) != previous)
            return null;
        var next = new Baseline(controller, previous.offsets);
        next.readSet = previous.readSet.painted(changes);
        next.priorCells = next.readSet;
        next.siteCells = next.readSet.cells;
        next.siteSettings = (NBTTagCompound) previous.siteSettings.copy();
        next.siteRecovery = previous.siteRecovery;
        next.displayActor = previous.displayActor;
        next.displayTool = previous.displayTool;
        next.displayRevision = ++nextDisplayRevision;
        var hatches = next.siteSettings.getTagList("nativeHatchChoices", 10);
        for (var changed : changes.values()) {
            var patch = new NBTTagCompound();
            patch.setInteger("x", controller.xCoord + changed.dx());
            patch.setInteger("y", controller.yCoord + changed.dy());
            patch.setInteger("z", controller.zCoord + changed.dz());
            patch.setInteger(
                "color",
                changed.display()
                    .getInteger("color"));
            paints.appendTag(patch);
            for (int i = 0; i < hatches.tagCount(); i++) {
                var choice = hatches.getCompoundTagAt(i);
                if (choice.getInteger("x") == changed.dx() && choice.getInteger("y") == changed.dy()
                    && choice.getInteger("z") == changed.dz()) {
                    choice.setTag(
                        "display",
                        changed.display()
                            .copy());
                    break;
                }
            }
        }
        BASELINES.put(controller, next);
        watch(controller, next);
        return next;
    }

    private static synchronized Baseline completedBaseline(BaseMetaTileEntity controller,
        HologramStockNativeEntry.Submission submission) {
        var site = WATCHED_SITES.get(controller.getWorldObj());
        if (site == null || site.completion == null
            || site != cachedBaseline(controller)
            || !submission.endpoint.actor.equals(site.displayActor)) return null;
        try {
            if (site.completion.matches(controller, site.siteSettings)
                && site == WATCHED_SITES.get(controller.getWorldObj())) {
                if (site.displayTool == null) site.displayTool = submission.toolId;
                site.siteSettings.setBoolean("siteKnown", true);
                return site;
            }
        } catch (IOException | RuntimeException | LinkageError invalid) {
            // The complete target remains available after native formation has settled. Cold observation owns proof.
        }
        site.siteSettings.setBoolean("siteKnown", false);
        return null;
    }

    private static synchronized boolean siteStillProved(BaseMetaTileEntity controller, Baseline site) {
        if (site == null || site != cachedBaseline(controller) || !site.siteSettings.getBoolean("siteKnown"))
            return false;
        try {
            if (site.readSet != null && site.readSet.center != null)
                return WATCHED_SITES.get(controller.getWorldObj()) == site
                    && HologramNativeConfiguration
                        .matches(controller, null, site.siteSettings.getCompoundTag("siteControllerConfiguration"))
                    && site.readSet.displayCurrent(controller);
            return site.completion == null
                || site.completion.matches(controller, site.siteSettings) && site == cachedBaseline(controller);
        } catch (IOException | RuntimeException | LinkageError invalid) {
            return false;
        }
    }

    /** Only the native callback is timed; a slow third-party check cannot be preempted safely. */
    private static void checkNativeStructure(MTEEnhancedMultiBlockBase<?> machine, BaseMetaTileEntity controller) {
        long started = System.nanoTime();
        try {
            machine.checkStructure(true, controller);
        } finally {
            long elapsed = System.nanoTime() - started;
            if (elapsed >= 50_000_000L) com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.info(
                "Native structure check boundary controller={} at={},{},{} elapsedMs={}",
                controller.getMetaTileID(),
                controller.xCoord,
                controller.yCoord,
                controller.zCoord,
                elapsed / 1_000_000L);
        }
    }

    static boolean allows(Operation operation, Stage stage) {
        return operation == Operation.BUILD ? stage == Stage.CONTROLLER_ONLY || stage == Stage.UNFORMED
            : stage == Stage.FORMED;
    }

    private boolean executionCurrent() {
        return submission.current();
    }

    private void requirePortableConfiguration() throws IOException {
        if (intent.operation() == Operation.BUILD) return;
        if (portableConfigurationChanged(controller)) throw new IOException("现场控制器的原生便携配置已变化，请重新读取后确认。");
    }

    private boolean portableConfigurationCurrent() {
        if (intent.operation() == Operation.BUILD) return true;
        try {
            return !portableConfigurationChanged(controller);
        } catch (IOException invalid) {
            return false;
        }
    }

    public boolean current() {
        if (anchorRemoved && intent.operation() == Operation.DEMOLISH) return executionCurrent();
        return executionCurrent() && !controller.isInvalid()
            && portableConfigurationCurrent()
            && endpoint.world.getTileEntity(session.x, session.y, session.z) == controller
            && endpoint.world.getBlock(session.x, session.y, session.z) == GregTechAPI.sBlockMachines
            && controller.getMetaTileID() == intent.controller()
            && controller.getMetaTileEntity() == machine
            && machine.getExtendedFacing() == facing
            && controllerAccessAllowed(endpoint.player, controller, machine)
            && endpoint.world.getTileEntity(session.x, session.y, session.z) == controller
            && controller.getMetaTileEntity() == machine
            && controller.getMetaTileID() == intent.controller()
            && machine.getExtendedFacing() == facing
            && endpoint.player.worldObj == endpoint.world
            && endpoint.player.dimension == session.dimension
            && submission.contextRefusal() == null;
    }

    /** Used only after the successful native removal of the final whole-structure controller. */
    private boolean removalCurrent(boolean anchor) {
        return current() || anchor && intent.operation() == Operation.DEMOLISH
            && work.isEmpty()
            && executionCurrent()
            && endpoint.world.blockExists(session.x, session.y, session.z)
            && endpoint.world.getBlock(session.x, session.y, session.z) == Blocks.air
            && endpoint.world.getTileEntity(session.x, session.y, session.z) == null;
    }

    public HologramSession session() {
        return session;
    }

    public Operation operation() {
        return intent.operation();
    }

    public int destination() {
        return intent.destination();
    }

    public HologramMaterials.Context recoveryContext() {
        return recovery;
    }

    public long startedAt() {
        return started;
    }

    public long total() {
        return preparedTotal;
    }

    public boolean exhausted() {
        return next >= total();
    }

    public boolean removalCurrent(HologramConstructionJobs.Target cell) {
        return removalCurrent(cell.x == session.x && cell.y == session.y && cell.z == session.z);
    }

    public boolean prepare(long deadline) throws IOException {
        if (!initialized && !initialize(deadline)) return false;
        if (upperBoundRows != null && !checkFundingUpperBound(deadline)) return false;
        if (fallbackRows != null) {
            while (fallbackRows.hasNext() && System.nanoTime() < deadline) fund(fallbackRows.next());
            if (fallbackRows.hasNext()) return false;
            fallbackRows = null;
        }
        if (fundRows == null) fundRows = funding.values()
            .iterator();
        while (fundRows.hasNext() && System.nanoTime() < deadline) {
            var item = fundRows.next();
            if (!creative && stock.count(item, item.stackSize) < item.stackSize)
                throw new IOException("所选材料来源不足，未开始修改结构。");
            if (!current()) throw new IOException("施工上下文已变化。");
        }
        if (fundRows.hasNext()) return false;
        if (voucherNeeded && HologramDecorationVoucher.available(endpoint.player) == 0)
            throw new IOException("装饰抵用券不足，本格未施工。");
        if (!creative && intent.operation() != Operation.BUILD)
            recovery.requireDemolitionDestination(intent.destination());
        if (previous != null && !siteStillProved(controller, previous)) throw new IOException("现场已变化，请重新读取后确认。");
        if (!current()) throw new IOException("施工上下文已变化。");
        keepRecoveryFootprint();
        return true;
    }

    private boolean checkFundingUpperBound(long deadline) throws IOException {
        while (upperBoundRows.hasNext() && System.nanoTime() < deadline) {
            var item = upperBoundRows.next();
            boolean enough = stock.count(item, item.stackSize) >= item.stackSize;
            if (!current()) throw new IOException("施工上下文已变化。");
            if (!enough) {
                // The site may already supply enough target cells. Only live comparison can reject it.
                upperBoundRows = null;
                fallbackRows = work.iterator();
                return true;
            }
        }
        if (upperBoundRows.hasNext()) return false;
        upperBoundRows = null;
        return true;
    }

    private void fund(HologramNativeTargetPlan.Cell cell) throws IOException {
        int x = session.x + cell.dx(), y = session.y + cell.dy(), z = session.z + cell.dz();
        requireLoaded(x, y, z);
        var material = cell.material();
        if (cell.requiredAir() || material == null) return;
        var prepared = placements.get(cell);
        if (HologramNativeConstruction.matches(session, prepared, x, y, z)
            || canReplace() && HologramNativeConstruction.synchronizable(session, prepared, x, y, z)) return;
        if (HologramNativeConstruction.usesVoucher(session, prepared)) {
            voucherNeeded = true;
            return;
        }
        ItemStack item = HologramEssentia.shellMaterial(prepared.sample);
        var tag = item.getTagCompound();
        if (tag != null && tag.hasNoTags() && !HologramCoordinatePolicies.reviewedCoordinateItem(item)) {
            // The normal source predicate treats empty and absent tag compounds as the same payment.
            item = item.copy();
            item.setTagCompound(null);
        }
        var aggregate = funding.get(HologramValues.lookupKey(item));
        if (aggregate == null) {
            aggregate = item.copy();
            aggregate.stackSize = 0;
            funding.put(HologramValues.stackKey(item), aggregate);
        }
        aggregate.stackSize = Math.addExact(aggregate.stackSize, 1);
    }

    public void before(HologramConstructionJobs.Target cell) throws IOException {
        if (startedWriting) return;
        if (!allows(intent.operation(), machine.mMachine ? Stage.FORMED : Stage.UNFORMED))
            throw new IOException("施工开始前原生成型状态已变化，请重新扫描。");
    }

    public HologramConstructionJobs.Target next(long deadline) throws IOException {
        if (exhausted()) return null;
        next++;
        var cell = work.poll();
        if (cell == null) {
            if (intent.operation() != Operation.DEMOLISH) return null;
            return new HologramConstructionJobs.Target(session.x, session.y, session.z, null, true, true);
        }
        var prepared = cell.requiredAir() || intent.operation() == Operation.DEMOLISH ? null : placements.get(cell);
        boolean controllerCell = prepared != null
            && prepared.sample.getItem() instanceof gregtech.common.blocks.ItemMachines
            && gregtech.common.blocks.ItemMachines
                .getMetaTileEntity(prepared.sample) instanceof MTEEnhancedMultiBlockBase<?>;
        return new HologramConstructionJobs.Target(
            session.x + cell.dx(),
            session.y + cell.dy(),
            session.z + cell.dz(),
            prepared,
            cell.requiredAir(),
            controllerCell);
    }

    public void committed(HologramConstructionJobs.Target cell, boolean changed) {
        // No-op rows do not consume admission: recheck formation until the first actual write.
        if (changed) startedWriting = true;
        if (intent.operation() == Operation.DEMOLISH && cell.x == session.x
            && cell.y == session.y
            && cell.z == session.z) anchorRemoved = true;
    }

    public void finished(HologramConstructionJobs.Job job) {
        try {
            if (job.end != HologramConstructionJobs.End.COMPLETE) return;
            boolean center = HologramOreCenterSiteAccess.stablePorts(machine);
            if (intent.operation() != Operation.DEMOLISH && !controller.isInvalid() && !center)
                checkNativeStructure(machine, controller);
            synchronized (HologramNativeProjectionJob.class) {
                if (intent.operation() != Operation.DEMOLISH && !controller.isInvalid()) {
                    if (center) completedSettings.setBoolean("siteKnown", false);
                    rememberConstructedTarget(controller, targetOffsets, completedSettings, synchronizesHistory);
                    if (center && !HologramConstructionAuthority.hasKnownRecovery(endpoint.player)) {
                        try {
                            keepCompletedSite(controller, completion, completedSettings, targetOffsets);
                        } catch (IOException | RuntimeException | LinkageError unavailable) {
                            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG
                                .debug("Completed center does not provide a reusable installed snapshot", unavailable);
                        }
                    }
                } else BASELINES.remove(controller);
            }
        } finally {
            target = null;
            work.clear();
            newMembers = null;
            oldOnlyOffsets = Collections.emptyList();
            previous = null;
            targetOffsets = Collections.emptyList();
            placements = null;
            funding.clear();
            upperBoundRows = null;
            fallbackRows = null;
            fundRows = null;
            completion = null;
        }
    }
}
