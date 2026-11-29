// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
    private static final int BASELINE_CELLS = 1_000_000;

    static synchronized void clearBaselines() {
        BASELINES.clear();
    }

    static synchronized void worldUnloaded(World world) {
        BASELINES.entrySet()
            .removeIf(entry -> entry.getValue().world.get() == world);
    }

    private final HologramWorkspace.ActionEndpoint endpoint;
    private final HologramSession session;
    private final Projection intent;
    private final HologramStockNativeEntry.Submission submission;
    private final BaseMetaTileEntity controller;
    private final MTEEnhancedMultiBlockBase<?> machine;
    private final ExtendedFacing facing;
    private PreparedTarget target;
    private NBTTagCompound completedSettings;
    private final long started = System.nanoTime();
    private boolean initialized;
    private boolean synchronizesHistory;
    private Baseline previous;
    private List<HologramNativeTargetPlan.Offset> baselineOffsets, operationOffsets;
    private List<HologramNativeTargetPlan.Offset> targetOffsets = new ArrayList<>();
    private final java.util.TreeMap<HologramNativeTargetPlan.Offset, HologramNativeTargetPlan.Cell> union = new java.util.TreeMap<>(
        Comparator.comparingInt(HologramNativeTargetPlan.Offset::y)
            .reversed()
            .thenComparingInt(HologramNativeTargetPlan.Offset::z)
            .thenComparingInt(HologramNativeTargetPlan.Offset::x));
    private java.util.Iterator<HologramNativeTargetPlan.Cell> unionRows;
    private int preparePhase, prepareCursor;
    private long preparedTotal;
    private HologramMaterials.Context stock, recovery;
    private List<HologramNativeTargetPlan.Cell> work = java.util.Collections.emptyList();
    private final Map<HologramBlueprintResources.ExactKey, ItemStack> funding = new LinkedHashMap<>();
    private HologramNativeConstruction.ProjectionCache placements = new HologramNativeConstruction.ProjectionCache();
    private final boolean creative;
    private int next;
    private boolean anchorRemoved, startedWriting;
    private boolean voucherNeeded;
    private java.util.Iterator<ItemStack> fundRows;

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
                    if (intent.operation() != Operation.DEMOLISH)
                        completedSettings = (NBTTagCompound) target.settings.copy();
                    baselineOffsets = previous == null ? targetOffsets : previous.offsets;
                    preparePhase = 2;
                }
                case 2 -> {
                    if (intent.operation() != Operation.DEMOLISH) {
                        var cells = target.cells;
                        while (prepareCursor < cells.size() && System.nanoTime() < deadline) {
                            var cell = cells.get(prepareCursor++);
                            var offset = offset(cell);
                            targetOffsets.add(offset);
                            union.put(offset, cell.execution());
                        }
                        if (prepareCursor < cells.size()) return false;
                        completedSettings.setInteger("siteFootprintCells", targetOffsets.size());
                    }
                    target = null;
                    prepareCursor = 0;
                    preparePhase++;
                }
                case 3 -> {
                    while (synchronizesHistory && prepareCursor < baselineOffsets.size()
                        && System.nanoTime() < deadline) {
                        var offset = baselineOffsets.get(prepareCursor++);
                        // Only a formed replacement/demolition owns the proved old removal scope.
                        union.computeIfAbsent(offset, HologramNativeProjectionJob::air);
                    }
                    if (synchronizesHistory && prepareCursor < baselineOffsets.size()) return false;
                    preparePhase++;
                }
                case 4 -> {
                    if (!current()) throw new IOException("施工上下文已变化。");
                    var stage = machine.mMachine ? Stage.FORMED : Stage.UNFORMED;
                    if (!allows(intent.operation(), stage)) throw new IOException("当前结构状态不能执行此操作：" + stage);
                    baseline(controller, baselineOffsets);
                    stock = new HologramMaterials.Context(endpoint.player, session.materialSettings, session.slot);
                    session.materialContext = stock;
                    recovery = HologramDemolition.recoveryContext(endpoint.player, session.slot, intent.destination());
                    work = new ArrayList<>();
                    operationOffsets = previous == null ? targetOffsets : new ArrayList<>();
                    unionRows = union.values()
                        .iterator();
                    preparePhase++;
                }
                case 5 -> {
                    while (unionRows.hasNext() && System.nanoTime() < deadline) {
                        var cell = unionRows.next();
                        if (operationOffsets != targetOffsets) operationOffsets.add(offset(cell));
                        if (cell.dx() != 0 || cell.dy() != 0 || cell.dz() != 0) {
                            fund(cell);
                            work.add(cell);
                        }
                        unionRows.remove();
                    }
                    if (unionRows.hasNext()) return false;
                    unionRows = null;
                    // An interrupted replacement may have touched new-only positions. Keep their union until success.
                    synchronized (HologramNativeProjectionJob.class) {
                        BASELINES.remove(controller);
                        java.util.Set<HologramNativeTargetPlan.Offset> restoration = new java.util.LinkedHashSet<>(
                            operationOffsets);
                        if (previous != null && !synchronizesHistory) restoration.addAll(previous.offsets);
                        Baseline retained = baseline(controller, new ArrayList<>(restoration));
                        if (previous != null) retained.siteSettings = (NBTTagCompound) previous.siteSettings.copy();
                    }
                    operationOffsets = null;
                    previous = null;
                    baselineOffsets = null;
                    preparedTotal = work.size() + (intent.operation() == Operation.DEMOLISH ? 1 : 0);
                    initialized = true;
                    return true;
                }
                default -> throw new IOException("原生准备阶段无效。");
            }
        }
        return false;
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
                site = HologramNativeSitePlan.beginDisplay(
                    controller,
                    requested,
                    intent.projection()
                        .targetRevision());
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
                    rememberProvedSite(
                        controller,
                        siteSettings,
                        site.siteCells(),
                        frozenSnapshot,
                        site.takePriorCellLookup());
                }
                site.close();
                site = null;
            }
            requireCurrent();
            var stage = machine.mMachine ? Stage.FORMED : Stage.UNFORMED;
            if (siteRead && frozenSnapshot == null)
                rememberSite(controller, java.util.Collections.emptyList(), siteSettings);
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
            if (frozenSnapshot == null || actual == null || !actual.siteSettings.getBoolean("siteKnown"))
                throw new IOException("现场范围尚未被原生流程完整证明，不能替换或拆除。");
            return new PreparedTarget(
                submission,
                controller,
                Operation.REPLACE,
                actual,
                actual.siteCells,
                actual.siteSettings);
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
    record TargetOffer(List<HologramNativeTargetPlan.Cell> cells, NBTTagCompound settings) {

        TargetOffer {
            settings = (NBTTagCompound) settings.copy();
        }
    }

    @Desugar
    record PreparedTarget(HologramStockNativeEntry.Submission publisher, BaseMetaTileEntity controller,
        Operation operation, Baseline site, List<HologramNativeTargetPlan.Cell> cells, NBTTagCompound settings) {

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
                && (site == null || site == cachedBaseline(actual))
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
            if (operation == Operation.DEMOLISH) ready(java.util.Collections.emptyList());
            else if (local != null) {
                if (!matchesOffer(local.settings, request, settings)) throw new IOException("预览与本次提交的原生配置已变化。");
                if (!local.cells.isEmpty()) ready(local.cells);
                else if (sameSiteTarget(site, projection, request.main())) ready(site.siteCells);
                else throw new IOException("已定稿预览没有可交接的原生目标。");
            } else if (sameSiteTarget(site, projection, request.main())) ready(site.siteCells);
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
                || site != null && site != cachedBaseline(controller)) throw new IOException("原生目标准备期间现场或访问权限已变化。");
            if (target != null) return true;
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) return false;
            var display = capture.stepTarget(8192, remaining);
            if (display == null) return false;
            var cells = capture.executionCells();
            if (cells.isEmpty()) throw new IOException("原生目标没有可施工范围。");
            snapshot = capture.takeCompactTarget(display, operation);
            ready(cells);
            return true;
        }

        private Stage stage() {
            return ((MTEEnhancedMultiBlockBase<?>) controller.getMetaTileEntity()).mMachine ? Stage.FORMED
                : Stage.UNFORMED;
        }

        private void ready(List<HologramNativeTargetPlan.Cell> cells) {
            settings.setBoolean("siteKnown", true);
            target = new PreparedTarget(submission, controller, operation, site, cells, settings);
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

    private static synchronized void rememberProvedSite(BaseMetaTileEntity controller, NBTTagCompound settings,
        List<HologramNativeTargetPlan.Cell> cells, NBTTagCompound snapshot,
        HologramLocalControllerCapture.PriorCellLookup prior) {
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
        if (snapshot != null && prior != null) {
            saved.siteRecovery = new NBTTagCompound();
            for (String key : new String[] { "siteOccupied", "nativeSiteRecoveryRows", "nativeSiteRecoveryUnknown" })
                if (snapshot.hasKey(key)) saved.siteRecovery.setTag(
                    key,
                    snapshot.getTag(key)
                        .copy());
        }
    }

    private static boolean sameSiteTarget(Baseline site, Projection requested, int main) {
        if (site == null || site.siteCells.isEmpty()
            || !site.siteSettings.getBoolean("siteKnown")
            || main != site.siteSettings.getInteger("main")) return false;
        var channels = new NBTTagCompound();
        requested.channels()
            .forEach(channels::setInteger);
        if (!channels.equals(site.siteSettings.getCompoundTag("channels"))) return false;
        var config = requested.configuration();
        if (config.getBoolean("presetActive") != site.siteSettings.getBoolean("presetActive")) return false;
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
        java.util.Set<HologramNativeTargetPlan.Offset> restored = new java.util.LinkedHashSet<>(target);
        if (history != null && !synchronizesHistory) restored.addAll(history.offsets);
        BASELINES.remove(controller);
        baseline(controller, new ArrayList<>(restored)).siteSettings = settings == null ? new NBTTagCompound()
            : (NBTTagCompound) settings.copy();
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
            && next >= work.size()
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
        return true;
    }

    private void fund(HologramNativeTargetPlan.Cell cell) throws IOException {
        int x = session.x + cell.dx(), y = session.y + cell.dy(), z = session.z + cell.dz();
        if (!endpoint.world.blockExists(x, y, z)) throw new IOException("施工范围包含未加载区块。");
        if (creative || intent.operation() == Operation.DEMOLISH || cell.requiredAir() || cell.material() == null)
            return;
        var prepared = placements.get(cell);
        if (HologramNativeConstruction.matches(session, prepared, x, y, z)) return;
        if (HologramNativeConstruction.usesVoucher(session, prepared)) {
            voucherNeeded = true;
            return;
        }
        ItemStack item = cell.material();
        var id = HologramValues.stackKey(item);
        var aggregate = funding.get(id);
        if (aggregate == null) {
            aggregate = item.copy();
            aggregate.stackSize = 0;
            funding.put(id, aggregate);
        }
        aggregate.stackSize = Math.addExact(aggregate.stackSize, 1);
    }

    public void before(HologramConstructionJobs.Target cell) throws IOException {
        if (startedWriting) return;
        if (!allows(intent.operation(), machine.mMachine ? Stage.FORMED : Stage.UNFORMED))
            throw new IOException("施工开始前原生成型状态已变化，请重新扫描。");
    }

    public HologramConstructionJobs.Target next(long deadline) throws IOException {
        if (next >= work.size()) {
            if (intent.operation() != Operation.DEMOLISH || next++ > work.size()) return null;
            return new HologramConstructionJobs.Target(session.x, session.y, session.z, null, true, true);
        }
        var cell = work.get(next++);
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
            if (intent.operation() != Operation.DEMOLISH && !controller.isInvalid())
                checkNativeStructure(machine, controller);
            synchronized (HologramNativeProjectionJob.class) {
                if (intent.operation() != Operation.DEMOLISH && !controller.isInvalid()) {
                    rememberConstructedTarget(controller, targetOffsets, completedSettings, synchronizesHistory);
                } else BASELINES.remove(controller);
            }
        } finally {
            target = null;
            work = java.util.Collections.emptyList();
            union.clear();
            unionRows = null;
            baselineOffsets = null;
            operationOffsets = null;
            previous = null;
            targetOffsets = java.util.Collections.emptyList();
            placements = null;
            funding.clear();
            fundRows = null;
        }
    }
}
