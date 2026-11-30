// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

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

    private final HologramWorkspace.ActionEndpoint endpoint;
    private final HologramSession session;
    private final Projection intent;
    private final HologramStockNativeEntry.Submission submission;
    private final BaseMetaTileEntity controller;
    private final MTEEnhancedMultiBlockBase<?> machine;
    private final ExtendedFacing facing;
    private PreparedTarget target;
    private final long started = System.nanoTime();
    private HologramNativeExecutionRows.View execution;
    private HologramNativeExecutionRows.Cursor targetCursor, templateDemandRows;
    private int targetOrdinal = -1;
    private int preparedTotal;
    private HologramMaterials.Context stock;
    private final Map<HologramNativeConstruction.Prepared, Long> templateDemand = new LinkedHashMap<>();
    private Iterator<Map.Entry<HologramNativeConstruction.Prepared, Long>> templateDemandGroups;
    private HologramNativeConstruction.ProjectionCache placements = new HologramNativeConstruction.ProjectionCache();
    private final boolean creative;
    private boolean startedWriting;
    private final HologramPrepaidMaterials.Demand prepaidDemand = new HologramPrepaidMaterials.Demand();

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
        if (!current()) throw new IOException("原生目标准备期间控制器、访问权限或工具已变化。");
    }

    /** Read the material budget from the frozen target. Destination cells are inspected by placement. */
    private void initialize() throws IOException {
        var stage = machine.mMachine ? Stage.FORMED : Stage.UNFORMED;
        if (!allows(intent.operation(), stage)) throw new IOException("当前原生成型状态不能执行此操作。");
        if (!(target.cells instanceof HologramNativeExecutionRows.View rows)) throw new IOException("原生目标缺少已定稿的施工索引。");
        if (!rows.topology()
            .fullHeight(session.y, endpoint.world.getHeight())) throw new IOException("施工目标超出世界高度范围。");
        execution = rows;
        stock = new HologramMaterials.Context(endpoint.player, session.materialSettings, session.slot);
        session.materialContext = stock;
        if (!creative) {
            var upper = session.jobVoucherRequested || target.demand == null ? null
                : target.demand.maximumPayment(rows.size());
            if (upper == null) templateDemandRows = rows.topology()
                .cursor();
            else for (var payment : upper) prepaidDemand.add(payment, payment.stackSize, false);
        }
        targetCursor = rows.topology()
            .cursor();
        targetOrdinal = targetCursor.next();
        preparedTotal = rows.topology()
            .workSize();
        target = null;
    }

    /** A PROBE reads the anchor and native cached metadata. */
    static final class Observation implements AutoCloseable {

        private final HologramStockNativeEntry.Submission submission;
        private final BaseMetaTileEntity controller;
        private boolean closed;
        private ServerObservation result;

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
        }

        boolean advance(long deadline) throws IOException {
            requireCurrent();
            if (result != null) return true;
            if (System.nanoTime() >= deadline) return false;
            var intent = submission.intent;
            var machine = (MTEEnhancedMultiBlockBase<?>) controller.getMetaTileEntity();
            var stage = machine.mMachine ? Stage.FORMED : Stage.UNFORMED;
            var settings = new NBTTagCompound();
            if (stage == Stage.FORMED && HologramFormedStructure.supported(machine)) {
                try {
                    var cached = HologramFormedStructure.current(machine);
                    if (cached.configurationExact()) {
                        settings.setBoolean(HologramStockNativeWire.CACHED_FORMATION_PARAMETERS, true);
                        settings.setInteger("main", cached.main());
                        settings.setTag("channels", cached.channels());
                    }
                } catch (IOException | RuntimeException | LinkageError unavailable) {
                    // A machine without a reliable native revision supplies no inherited parameters.
                }
            }
            requireCurrent();
            result = new ServerObservation(
                controller.getMetaTileID(),
                intent.x(),
                intent.y(),
                intent.z(),
                stage,
                intent.projection()
                    .targetRevision(),
                "",
                settings);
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

        @Override
        public void close() {
            closed = true;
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
        Operation operation, List<HologramNativeTargetPlan.Cell> cells, NBTTagCompound settings,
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
                && operation == next.operation()
                && !cells.isEmpty()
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
        private final NBTTagCompound settings;
        private final Operation operation;
        private HologramLocalControllerCapture capture;
        private PreparedTarget target;
        private NBTTagCompound snapshot;
        private HologramNativeExecutionRows imported;
        private Iterator<HologramNativeTargetPlan.Cell> importCursor;
        private HologramNativeMaterialDelta importedDemand;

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
            HologramStockNativeEntry.requireBuild(operation);
            if (!allows(operation, stage())) throw new IOException("当前原生成型状态不能执行此操作。");
            settings = targetSettings(request);
            if (local != null) {
                if (!matchesOffer(local.settings, request, settings)) throw new IOException("预览与本次提交的原生配置已变化。");
                if (local.cells.isEmpty()) throw new IOException("已定稿预览没有可交接的原生目标。");
                ready(local.cells, local.demand);
            } else {
                capture = new HologramLocalControllerCapture(
                    controller,
                    submission.endpoint.player.dimension,
                    request.side(),
                    submission.projector,
                    settings,
                    request.request()
                        .request()
                        .toString());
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
                || !allows(operation, stage())) throw new IOException("原生目标准备期间控制器或访问权限已变化。");
            if (target != null) return true;
            if (importCursor != null) {
                while (importCursor.hasNext() && System.nanoTime() < deadline) imported.add(
                    importCursor.next()
                        .execution());
                if (importCursor.hasNext()) return false;
                ready(imported.view(), importedDemand);
                imported = null;
                importCursor = null;
                importedDemand = null;
                return true;
            }
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) return false;
            var display = capture.stepTarget(8192, remaining);
            if (display == null) return false;
            var cells = capture.executionCells();
            if (cells.isEmpty()) throw new IOException("原生目标没有可施工范围。");
            snapshot = capture.takeCompactTarget(display, operation);
            ready(cells, display.materialDelta());
            return target != null;
        }

        private Stage stage() {
            return ((MTEEnhancedMultiBlockBase<?>) controller.getMetaTileEntity()).mMachine ? Stage.FORMED
                : Stage.UNFORMED;
        }

        private void ready(List<HologramNativeTargetPlan.Cell> cells, HologramNativeMaterialDelta demand) {
            if (!cells.isEmpty() && !(cells instanceof HologramNativeExecutionRows.View)) {
                // The integrated Java entry also accepts a plain row list. Finalize it during PREPARE.
                imported = new HologramNativeExecutionRows();
                importCursor = cells.iterator();
                importedDemand = demand;
                return;
            }
            target = new PreparedTarget(submission, controller, operation, cells, settings, demand);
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
            imported = null;
            importCursor = null;
            importedDemand = null;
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

    private static NBTTagCompound targetSettings(HologramStockNativeEntry.Intent request) {
        var intent = request.projection();
        var config = intent.configuration();
        config.removeTag("readSiteSettings");
        config.removeTag(HologramStockNativeWire.SITE_DISPLAY_REVISION);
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
        return config;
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

    static boolean allows(Operation operation, Stage stage) {
        return operation == Operation.BUILD && (stage == Stage.CONTROLLER_ONLY || stage == Stage.UNFORMED);
    }

    public boolean current() {
        return submission.current() && !controller.isInvalid()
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

    public HologramSession session() {
        return session;
    }

    public Operation operation() {
        return intent.operation();
    }

    public long startedAt() {
        return started;
    }

    public long total() {
        return preparedTotal;
    }

    public boolean exhausted() {
        return targetOrdinal < 0;
    }

    @Override
    public HologramPrepaidMaterials.Demand prepaidDemand() {
        return creative ? null : prepaidDemand;
    }

    @Override
    public HologramMaterials.Context prepaidStock() {
        return stock;
    }

    @Override
    public boolean requiresFullPrepayment() {
        return false;
    }

    public boolean prepare(long deadline) throws IOException {
        if (!current()) throw new IOException("施工上下文已变化。");
        if (execution == null) initialize();
        if (templateDemandRows != null) {
            while (System.nanoTime() < deadline) {
                int ordinal = templateDemandRows.next();
                if (ordinal < 0) {
                    templateDemandRows = null;
                    templateDemandGroups = templateDemand.entrySet()
                        .iterator();
                    break;
                }
                var descriptor = execution.placement(ordinal);
                if (descriptor != null) templateDemand.merge(placements.get(descriptor), 1L, Long::sum);
            }
            if (templateDemandRows != null) return false;
        }
        if (templateDemandGroups != null) {
            while (templateDemandGroups.hasNext() && System.nanoTime() < deadline) {
                var group = templateDemandGroups.next();
                prepaidDemand.add(session, group.getKey(), group.getValue());
            }
            if (templateDemandGroups.hasNext()) return false;
            templateDemandGroups = null;
            templateDemand.clear();
        }
        if (!current()) throw new IOException("施工上下文已变化。");
        if (HologramStockActionTrace.detailed()) HologramStockActionTrace.checkpoint(
            "build.admitted",
            intent.targetRevision(),
            started,
            "operation=" + intent.operation() + " queued=" + total());
        return true;
    }

    public void before(HologramConstructionJobs.Target cell) throws IOException {
        if (startedWriting) return;
        if (!allows(intent.operation(), machine.mMachine ? Stage.FORMED : Stage.UNFORMED))
            throw new IOException("施工开始前原生成型状态已变化，请重新打开投影仪。");
    }

    public HologramConstructionJobs.Target next(long deadline) throws IOException {
        return next(deadline, null);
    }

    @Override
    public boolean selectsFinalizedRows() {
        return intent.operation() == Operation.BUILD;
    }

    @Override
    public HologramConstructionJobs.Target next(long deadline,
        java.util.function.BooleanSupplier beforeNativeResolution) throws IOException {
        if (exhausted()) return null;
        var rows = execution.topology();
        int ordinal = targetOrdinal;
        var descriptor = execution.placement(ordinal);
        var prepared = descriptor == null ? null : placements.cached(descriptor);
        if (descriptor != null && prepared == null) {
            if (beforeNativeResolution != null && !beforeNativeResolution.getAsBoolean()) return null;
            prepared = placements.get(descriptor);
        }
        boolean nativeMachine = prepared != null
            && prepared.sample.getItem() instanceof gregtech.common.blocks.ItemMachines;
        if (nativeMachine && beforeNativeResolution != null && !beforeNativeResolution.getAsBoolean()) return null;
        boolean controllerCell = nativeMachine && gregtech.common.blocks.ItemMachines
            .getMetaTileEntity(prepared.sample) instanceof MTEEnhancedMultiBlockBase<?>;
        targetOrdinal = targetCursor.next();
        return new HologramConstructionJobs.Target(
            Math.addExact(session.x, rows.x(ordinal)),
            Math.addExact(session.y, rows.y(ordinal)),
            Math.addExact(session.z, rows.z(ordinal)),
            prepared,
            descriptor == null,
            controllerCell);
    }

    public void committed(HologramConstructionJobs.Target cell, boolean changed) {
        // No-op rows do not consume admission: recheck formation until the first actual write.
        if (changed) startedWriting = true;
    }

    public void finished(HologramConstructionJobs.Job job) {
        target = null;
        execution = null;
        targetCursor = null;
        templateDemandRows = null;
        templateDemandGroups = null;
        templateDemand.clear();
        placements = null;
    }
}
