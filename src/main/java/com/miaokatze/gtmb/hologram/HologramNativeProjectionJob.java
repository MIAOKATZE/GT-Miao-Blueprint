// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.ToLongFunction;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.WorldServer;

import com.github.bsideup.jabel.Desugar;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.gtnewhorizon.structurelib.structure.ICustomBlockSetting;
import com.gtnewhorizon.structurelib.structure.ISpecialItemBlock;
import com.miaokatze.gtmb.hologram.HologramBlueprintResources.ExactKey;
import com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Cell;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Projection;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.ServerObservation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Stage;

import gregtech.api.GregTechAPI;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectRBTreeMap;

/** Constructs or replaces only the rows proved by the native preparation. */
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
    private final HologramNativeReplacementPlan replacement;
    private Iterator<HologramFormedMember> replacementValidation, paidReplacementValidation;
    private PreparedTarget target;
    private final long started = System.nanoTime();
    private HologramNativeExecutionRows.View execution;
    private IntSupplier targetCursor;
    private HologramNativeExecutionRows.Cursor templateDemandRows;
    private PaidChunkOrder paidOrder;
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
        replacement = prepared.replacement;
        if (replacement != null) {
            replacement.requireSmallPlanCurrent();
            replacementValidation = replacement.originals()
                .iterator();
            if (replacement.topologyChange()) paidReplacementValidation = replacement.originals()
                .iterator();
        }
        if (!current()) throw new IOException("原生目标准备期间控制器、访问权限或工具已变化。");
    }

    /** Read the material budget from the frozen target. Destination cells are inspected by placement. */
    private void initialize() throws IOException {
        if (!allows(intent.operation(), machine)) throw new IOException("当前原生成型状态不能执行此操作。");
        if (!(target.cells instanceof HologramNativeExecutionRows.View rows)) throw new IOException("原生目标缺少已定稿的施工索引。");
        if (!rows.topology()
            .fullHeight(session.y, endpoint.world.getHeight())) throw new IOException("施工目标超出世界高度范围。");
        execution = rows;
        stock = new HologramMaterials.Context(endpoint.player, session.materialSettings, session.slot);
        session.materialContext = stock;
        if (!creative && !rows.isEmpty()) {
            var upper = session.jobVoucherRequested || target.demand == null ? null
                : target.demand.maximumPayment(rows.size());
            if (upper == null) templateDemandRows = rows.topology()
                .cursor();
            else for (var payment : upper) prepaidDemand.add(payment, payment.stackSize, false);
        }
        if (replacement != null && replacement.topologyChange()) {
            // The delta contains the required prior removals followed by native placement order.
            targetCursor = new IntSupplier() {

                private int next;

                @Override
                public int getAsInt() {
                    return next < rows.size() ? next++ : -1;
                }
            };
        } else targetCursor = rows.topology()
            .cursor()::next;
        targetOrdinal = targetCursor.getAsInt();
        preparedTotal = rows.topology()
            .workSize();
        target = null;
    }

    /** A PROBE reads the anchor and native cached metadata. */
    static final class Observation implements AutoCloseable {

        private static final int RETRY_TICKS = 10;
        private final HologramStockNativeEntry.Submission submission;
        private final BaseMetaTileEntity controller;
        private final MTEEnhancedMultiBlockBase<?> machine;
        private boolean closed;
        private long nextCheck;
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
            machine = (MTEEnhancedMultiBlockBase<?>) controller.getMetaTileEntity();
        }

        boolean readyAt(long tick) {
            return tick >= nextCheck;
        }

        boolean advance(long deadline) throws IOException {
            requireCurrent();
            if (result != null) return true;
            if (System.nanoTime() >= deadline) return false;
            var intent = submission.intent;
            var observation = HologramFormedStructure.observe(controller, machine);
            if (observation == null) {
                nextCheck = HologramWorkBudget.serverTickSerial() + RETRY_TICKS;
                return false;
            }
            requireCurrent();
            result = new ServerObservation(
                controller.getMetaTileID(),
                intent.x(),
                intent.y(),
                intent.z(),
                observation.stage(),
                intent.projection()
                    .targetRevision(),
                observation.reason(),
                observation.settings());
            return true;
        }

        private void requireCurrent() throws IOException {
            if (closed || !submission.current()) throw new IOException("原生观察请求已变化。");
            var intent = submission.intent;
            if (submission.inventory.currentItem != intent.slot()) throw new IOException("手持投影仪已变化，请重新打开。");
            if (controller.getMetaTileEntity() != machine || controller(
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
        HologramNativeMaterialDelta demand, HologramNativeReplacementPlan replacement,
        HologramNativeDemolitionPlan demolition) {

        boolean matches(HologramStockNativeEntry.Submission submission, BaseMetaTileEntity actual) {
            return actual == controller && matchesConfirmation(submission)
                && (operation == Operation.REPLACE ? replacement != null && !replacement.expired()
                    : operation == Operation.BUILD && !cells.isEmpty())
                && allows(operation, (MTEEnhancedMultiBlockBase<?>) actual.getMetaTileEntity());
        }

        boolean matchesConfirmation(HologramStockNativeEntry.Submission submission) {
            var p = publisher.intent;
            var n = submission.intent;
            var old = p.projection();
            var next = n.projection();
            return publisher.endpoint == submission.endpoint && publisher.projector == submission.projector
                && publisher.inventory == submission.inventory
                && publisher.slots == submission.slots
                && p.x() == n.x()
                && p.y() == n.y()
                && p.z() == n.z()
                && p.slot() == n.slot()
                && p.side() == n.side()
                && p.facing() == n.facing()
                && old.controller() == next.controller()
                && old.targetRevision() == next.targetRevision()
                && (operation != Operation.DEMOLISH || old.destination() == next.destination())
                && (publisher == submission && operation == Operation.BUILD || n.request()
                    .sequence()
                    > p.request()
                        .sequence())
                && operation == next.operation()
                && submission.current();
        }

        void requireDemolitionConfirmation(HologramStockNativeEntry.Submission submission) throws IOException {
            var request = submission.intent;
            var projection = request.projection();
            if (demolition == null || demolition.expired()
                || !matchesConfirmation(submission)
                || publisher.intent.projection()
                    .destination() != projection.destination()
                || publisher.intent.sources() != request.sources())
                throw new IOException(HologramNativeDemolitionPlan.EXPIRED);
            var actual = HologramNativeProjectionJob
                .controller(submission.endpoint, projection, request.x(), request.y(), request.z(), request.facing());
            if (actual != controller
                || !demolition.formationCurrent((MTEEnhancedMultiBlockBase<?>) actual.getMetaTileEntity()))
                throw HologramFormedMember.changed();
            if (!(submission.endpoint.world instanceof WorldServer world)) throw HologramFormedMember.unloaded();
            demolition.requireSmallPlanCurrent(world, HologramFormedMember.loadedIndex(world));
        }

        void requireReplacementFresh() throws IOException {
            if (operation != Operation.REPLACE || replacement == null || replacement.expired())
                throw new IOException(HologramNativeReplacementPlan.EXPIRED);
        }

        int cellCount() {
            if (replacement != null) return replacement.guardCount();
            return demolition == null ? cells.size()
                : demolition.members()
                    .size();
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
        private final boolean emitSnapshot;
        private HologramFormedActionPreparation formed;
        private HologramLocalControllerCapture capture;
        private PreparedTarget target;
        private NBTTagCompound snapshot;
        private HologramNativeExecutionRows imported;
        private Iterator<HologramNativeTargetPlan.Cell> importCursor;
        private HologramNativeMaterialDelta importedDemand;

        Preparation(HologramStockNativeEntry.Submission submission, TargetOffer local) throws IOException {
            this(submission, local, true);
        }

        Preparation(HologramStockNativeEntry.Submission submission, TargetOffer local, boolean emitSnapshot)
            throws IOException {
            this.submission = submission;
            this.emitSnapshot = emitSnapshot;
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
            if (!allows(operation, machine())) throw new IOException("机器成型状态已变化，请重新打开投影仪。");
            settings = targetSettings(request);
            if (operation != Operation.BUILD) {
                formed = new HologramFormedActionPreparation(controller, machine(), request, settings);
                return;
            }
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
                || !allows(operation, machine())) throw new IOException("原生目标准备期间控制器或访问权限已变化。");
            if (target != null) return true;
            if (formed != null) {
                if (!formed.advance(deadline)) return false;
                snapshot = formed.snapshot();
                target = new PreparedTarget(
                    submission,
                    controller,
                    operation,
                    formed.rows(),
                    formed.replacement() == null ? settings
                        : formed.replacement()
                            .settings(),
                    formed.materialDemand(),
                    formed.replacement(),
                    formed.demolition());
                return true;
            }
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
            if (emitSnapshot) snapshot = capture.takeCompactTarget(display, operation);
            ready(cells, display.materialDelta());
            return target != null;
        }

        private Stage stage() {
            return machine().mMachine ? Stage.FORMED : Stage.UNFORMED;
        }

        private MTEEnhancedMultiBlockBase<?> machine() {
            return (MTEEnhancedMultiBlockBase<?>) controller.getMetaTileEntity();
        }

        private void ready(List<HologramNativeTargetPlan.Cell> cells, HologramNativeMaterialDelta demand) {
            if (!cells.isEmpty() && !(cells instanceof HologramNativeExecutionRows.View)) {
                // The integrated Java entry also accepts a plain row list. Finalize it during PREPARE.
                imported = new HologramNativeExecutionRows();
                importCursor = cells.iterator();
                importedDemand = demand;
                return;
            }
            target = new PreparedTarget(submission, controller, operation, cells, settings, demand, null, null);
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
            if (target != null && target.demolition != null) {
                metadata = target.demolition.preview(
                    request.projection()
                        .destination());
            } else if (target != null && target.replacement != null) {
                metadata.setLong(HologramStockNativeWire.FORMATION_REVISION, target.replacement.formationRevision());
                metadata.setTag(HologramStockNativeWire.REPLACEMENT_DIFF, target.replacement.difference());
            }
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
            if (formed != null) formed.close();
            formed = null;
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
        for (String option : new String[] { "presetActive", "hatchTier", "hatchDowngrade", "hatchProfile",
            HologramStockNativeWire.REPLACEMENT_CHOICES })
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
        config.removeTag(HologramStockNativeWire.USE_DECORATION_VOUCHER);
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
        if (!HologramWorkspace.currentActionEndpoint(endpoint)) throw new IOException("原生控制器、位置或朝向已变化。");
        boolean formedOperation = intent.operation() != Operation.BUILD;
        var observed = formedOperation ? HologramFormedMember.loadedController(endpoint.world, x, y, z)
            : endpoint.world.blockExists(x, y, z) && endpoint.world.getBlock(x, y, z) == GregTechAPI.sBlockMachines
                ? endpoint.world.getTileEntity(x, y, z)
                : null;
        if (!(observed instanceof BaseMetaTileEntity tile) || tile.isInvalid()
            || tile.getMetaTileID() != intent.controller()
            || !(tile.getMetaTileEntity() instanceof MTEEnhancedMultiBlockBase<?>machine)
            || machine.getExtendedFacing()
                .ordinal() != facing)
            throw new IOException("原生控制器、位置或朝向已变化。");
        if (!controllerAccessAllowed(endpoint.player, tile, machine))
            throw new IOException("你没有访问此控制器的权限，请由机主解除锁定或授权后重试。");
        var current = formedOperation ? HologramFormedMember.loadedController(endpoint.world, x, y, z)
            : endpoint.world.getTileEntity(x, y, z);
        if (current != tile || tile.isInvalid()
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
        return operation == Operation.BUILD ? stage == Stage.CONTROLLER_ONLY || stage == Stage.UNFORMED
            : stage == Stage.FORMED && (operation == Operation.REPLACE || operation == Operation.DEMOLISH);
    }

    static boolean allows(Operation operation, MTEEnhancedMultiBlockBase<?> machine) {
        return allows(operation, machine.mMachine ? Stage.FORMED : Stage.UNFORMED);
    }

    public boolean current() {
        return controllerCurrent() && (startedWriting || replacement == null || replacement.formationCurrent(machine));
    }

    private boolean controllerCurrent() {
        return submission.current() && !controller.isInvalid()
            && controllerLoaded()
            && (replacement == null || machine.getMaxProgresstime() <= 0 && !controller.isActive())
            && controller.getMetaTileID() == intent.controller()
            && controller.getMetaTileEntity() == machine
            && machine.getExtendedFacing() == facing
            && controllerAccessAllowed(endpoint.player, controller, machine)
            && controllerLoaded()
            && controller.getMetaTileEntity() == machine
            && controller.getMetaTileID() == intent.controller()
            && machine.getExtendedFacing() == facing
            && endpoint.player.worldObj == endpoint.world
            && endpoint.player.dimension == session.dimension
            && submission.contextRefusal() == null;
    }

    private boolean controllerLoaded() {
        return replacement != null ? replacement.controllerCurrent()
            : endpoint.world.getTileEntity(session.x, session.y, session.z) == controller
                && endpoint.world.getBlock(session.x, session.y, session.z) == GregTechAPI.sBlockMachines;
    }

    @Override
    public long visualSequence() {
        return submission.intent.request()
            .sequence();
    }

    public HologramSession session() {
        return session;
    }

    public Operation operation() {
        return intent.operation();
    }

    @Override
    public int destination() {
        return operation() == Operation.REPLACE ? session.materialSettings.recoveryDestination : -1;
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
    public boolean rewindBuildTargets() {
        if (operation() != Operation.BUILD) return false;
        targetCursor = execution.topology()
            .cursor()::next;
        targetOrdinal = targetCursor.getAsInt();
        return true;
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
    public boolean formedAction() {
        return replacement != null;
    }

    @Override
    public boolean requiresFullPrepayment() {
        return operation() == Operation.REPLACE;
    }

    public boolean prepare(long deadline) throws IOException {
        if (!current()) throw new IOException("施工上下文已变化。");
        if (execution == null) initialize();
        if (replacementValidation != null) {
            if (!checkGuards(replacementValidation, deadline)) return false;
            replacementValidation = null;
        }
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
                var topology = execution.topology();
                if (descriptor != null && (replacement == null || replacement.needsMaterial(
                    session.x + topology.x(ordinal),
                    session.y + topology.y(ordinal),
                    session.z + topology.z(ordinal)))) templateDemand.merge(placements.get(descriptor), 1L, Long::sum);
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

    private boolean checkGuards(Iterator<HologramFormedMember> guards, long deadline) throws IOException {
        while (guards.hasNext() && System.nanoTime() < deadline) {
            var member = guards.next();
            var player = session.player;
            replacement.requireGuard(member, player);
            if (!replacement.topologyChange()) continue;
            var action = replacement.action(member.x(), member.y(), member.z());
            if (action == HologramNativeReplacementPlan.Action.RETAIN) continue;
            boolean harvest = action == HologramNativeReplacementPlan.Action.REMOVE
                || action == HologramNativeReplacementPlan.Action.REPLACE;
            if (!player.capabilities.allowEdit
                || !endpoint.world.canMineBlock(player, member.x(), member.y(), member.z())
                || harvest && (member.block()
                    .getBlockHardness(endpoint.world, member.x(), member.y(), member.z()) < 0
                    || !player.canPlayerEdit(member.x(), member.y(), member.z(), 1, player.getHeldItem()))) {
                throw HologramNativeReplacementPlan.at(member, "无法在这里改建，请检查区域权限和原方块。");
            }
            if (action != HologramNativeReplacementPlan.Action.REMOVE) {
                int ordinal = execution.topology()
                    .ordinalAt(member.x() - session.x, member.y() - session.y, member.z() - session.z);
                if (ordinal < 0 || execution.placement(ordinal) == null)
                    throw HologramNativeReplacementPlan.at(member, "该格缺少原生放置目标。");
                var target = placements.get(execution.placement(ordinal));
                if (!player.canPlayerEdit(member.x(), member.y(), member.z(), 1, target.sample.copy()))
                    throw HologramNativeReplacementPlan.at(member, "你没有权限在这里放置目标部件。");
            }
        }
        return !guards.hasNext();
    }

    @Override
    public boolean readyToWrite(long deadline) throws IOException {
        if (paidReplacementValidation == null) return true;
        if (!current()) throw HologramFormedMember.changed();
        if (!checkGuards(paidReplacementValidation, deadline)) return false;
        paidReplacementValidation = null;
        if (!current()) throw HologramFormedMember.changed();
        return true;
    }

    @Override
    public boolean preparePaidOrder(HologramPrepaidMaterials prepaid, long deadline, BooleanSupplier authority) {
        if (intent.operation() != Operation.BUILD || session.jobVoucherRequested
            || execution.revised()
            || !session.pendingAssetBudget.isEmpty()) {
            traceOrder("rows");
            return true;
        }
        if (paidOrder == null) paidOrder = new PaidChunkOrder(execution, session.x, session.z, prepaid::exactBalance);
        if (!paidOrder.advance(deadline, authority)) return false;
        var ordered = paidOrder.cursor();
        if (ordered != null) {
            targetCursor = ordered;
            targetOrdinal = targetCursor.getAsInt();
        }
        paidOrder = null;
        traceOrder(ordered == null ? "rows" : "chunks");
        return true;
    }

    private void traceOrder(String mode) {
        HologramStockActionTrace.event("construction.order", submission.intent.request(), mode);
    }

    /** Uses the frozen body rows only. Each bucket keeps the original top-down order. */
    static final class PaidChunkOrder {

        private final HologramNativeExecutionRows.View execution;
        private final HologramNativeExecutionRows.Topology topology;
        private final HologramNativeExecutionRows.Cursor rows;
        private final int anchorX, anchorZ;
        private final ToLongFunction<ExactKey> balance;
        private final Map<Cell, Remaining> variants = new IdentityHashMap<>();
        private final Map<ExactKey, Remaining> stock = new HashMap<>();
        private final Long2ObjectRBTreeMap<IntArrayList> chunks = new Long2ObjectRBTreeMap<>();
        private boolean complete, rejected;

        PaidChunkOrder(HologramNativeExecutionRows.View execution, int anchorX, int anchorZ,
            ToLongFunction<ExactKey> balance) {
            this.execution = execution;
            topology = execution.topology();
            rows = topology.cursor();
            this.anchorX = anchorX;
            this.anchorZ = anchorZ;
            this.balance = balance;
        }

        boolean advance(long deadline, BooleanSupplier authority) {
            return advance(() -> System.nanoTime() < deadline, authority);
        }

        boolean advance(BooleanSupplier withinBudget, BooleanSupplier authority) {
            return advance(withinBudget, authority, HologramNativeProjectionJob::ordinaryPaidShell);
        }

        boolean advance(BooleanSupplier withinBudget, BooleanSupplier authority, Function<Cell, ExactKey> qualify) {
            while (!complete && withinBudget.getAsBoolean()) {
                int ordinal = rows.next();
                if (ordinal < 0) {
                    complete = true;
                    break;
                }
                var descriptor = execution.placement(ordinal);
                var remaining = variants.get(descriptor);
                if (remaining == null) {
                    if (!authority.getAsBoolean()) return false;
                    try {
                        var key = qualify.apply(descriptor);
                        if (key != null)
                            remaining = stock.computeIfAbsent(key, exact -> new Remaining(balance.applyAsLong(exact)));
                    } catch (RuntimeException | LinkageError unknown) {
                        // Eligibility may call native getters that the original placement order never needs.
                    }
                    if (!authority.getAsBoolean()) return false;
                    if (remaining != null) variants.put(descriptor, remaining);
                }
                if (remaining == null || remaining.count == 0) {
                    rejected = true;
                    complete = true;
                    break;
                }
                remaining.count--;
                int x = Math.addExact(anchorX, topology.x(ordinal)) >> 4;
                int z = Math.addExact(anchorZ, topology.z(ordinal)) >> 4;
                long key = (long) z << 32 | Integer.toUnsignedLong(x ^ Integer.MIN_VALUE);
                chunks.computeIfAbsent(key, ignored -> new IntArrayList())
                    .add(ordinal);
            }
            return complete;
        }

        IntSupplier cursor() {
            if (!complete || rejected) return null;
            var entries = chunks.values()
                .iterator();
            return new IntSupplier() {

                private IntArrayList cells;
                private int next;

                @Override
                public int getAsInt() {
                    if (cells == null || next == cells.size()) {
                        if (!entries.hasNext()) return -1;
                        cells = entries.next();
                        next = 0;
                    }
                    return cells.getInt(next++);
                }
            };
        }

        private static final class Remaining {

            long count;

            Remaining(long count) {
                this.count = count;
            }
        }
    }

    /** Only reviewed structure shells qualify; an unknown block may react to the new order through native callbacks. */
    static ExactKey ordinaryPaidShell(Cell cell) {
        if (cell == null || cell.executionTileData() != null
            || cell.facing() != -1
            || !reviewedPaidShell(HologramBlockIdentity.key(cell.block(), cell.metadata()))) return null;
        var block = cell.block();
        var sample = cell.executionMaterial();
        if (sample == null || sample.hasTagCompound()
            || !(sample.getItem() instanceof ItemBlock item)
            || item != Item.getItemFromBlock(block)
            || item instanceof ISpecialItemBlock
            || block instanceof ICustomBlockSetting
            || !HologramNativeConstruction.inheritsVanillaItemUse(item.getClass())
            || Items.feather.getDamage(sample) != cell.metadata()
            || item.getMetadata(sample.getItemDamage()) != cell.metadata()
            || block.hasTileEntity(cell.metadata())) return null;
        return HologramValues.stackKey(sample);
    }

    private static boolean reviewedPaidShell(String key) {
        return switch (key) {
            case "chisel:factoryblock@0", "chisel:factoryblock@3", "chisel:factoryblock@4", "chisel:factoryblock@6", "chisel:factoryblock@9", "chisel:factoryblock@13", "chisel:factoryblock2@1", "chisel:laboratoryblock@0", "chisel:laboratoryblock@7", "chisel:laboratoryblock@11", "chisel:stonebricksmooth@5", "chisel:stonebricksmooth@12", "chisel:brickCustom@2", "chisel:tyrian@7", "chisel:tyrian@14", "chisel:technical@7", "chisel:sandstone@13", "chisel:concrete@1", "chisel:concrete@7" -> true;
            case "gregtech:gt.blockcasings2@15", "gregtech:gt.blockcasings3@10", "gregtech:gt.blockcasings3@15", "gregtech:gt.blockcasings4@0", "gtsr:TungstenSteelGearbox@0", "bartworks:BW_TieredGlass@2", "appliedenergistics2:tile.BlockQuartzChiseled@0", "minecraft:glowstone@0", "minecraft:stonebrick@0", "minecraft:stained_glass@9" -> true;
            case "tectech:gt.godforgecasing@0", "tectech:gt.godforgecasing@1", "tectech:gt.godforgecasing@2", "tectech:gt.godforgecasing@3", "tectech:gt.godforgecasing@4", "tectech:gt.godforgecasing@5", "tectech:tile.spatiallyTranscendentGravitationalLens@0" -> true;
            default -> false;
        };
    }

    public void before(HologramConstructionJobs.Target cell) throws IOException {
        if (replacement != null) {
            var original = replacement.original(cell.x, cell.y, cell.z);
            if (original == null) throw HologramFormedMember.changed();
            replacement.requireGuard(original, session.player);
            replacement.requireIdleCoil(original);
            if (cell.prepared != null)
                HologramNativeConstruction.requireReplaceAccess(session, cell.prepared, cell.x, cell.y, cell.z);
            replacement.requireGuard(original, session.player);
            if (!startedWriting) {
                long stamp = System.nanoTime();
                replacement.requireFirstWrite();
                if (HologramStockActionTrace.detailed()) HologramStockActionTrace.checkpoint(
                    "replacement.first_write_guard",
                    submission.intent.request()
                        .request()
                        .getLeastSignificantBits(),
                    stamp,
                    "guards=" + replacement.guardCount());
            }
            return;
        }
        if (startedWriting) return;
        if (!allows(intent.operation(), machine.mMachine ? Stage.FORMED : Stage.UNFORMED))
            throw new IOException("施工开始前原生成型状态已变化，请重新打开投影仪。");
    }

    @Override
    public boolean permitsRemoval(HologramConstructionJobs.Target cell, Block block, int meta, TileEntity tile) {
        if (replacement != null) {
            var original = replacement.original(cell.x, cell.y, cell.z);
            var action = replacement.action(cell.x, cell.y, cell.z);
            return (action == HologramNativeReplacementPlan.Action.REMOVE
                || action == HologramNativeReplacementPlan.Action.REPLACE) && replacement.current(original)
                && original.block() == block
                && original.metadata() == meta
                && original.tile() == tile
                && original.accessAllowed(session.player);
        }
        return true;
    }

    @Override
    public boolean addition(HologramConstructionJobs.Target cell) {
        return replacement != null
            && replacement.action(cell.x, cell.y, cell.z) == HologramNativeReplacementPlan.Action.ADD;
    }

    @Override
    public boolean removalCurrent(HologramConstructionJobs.Target cell) {
        // Native removedByPlayer may clear formation before the exact cleared cell is harvested.
        return controllerCurrent();
    }

    @Override
    public void removed(HologramConstructionJobs.Target cell) {
        if (operation() == Operation.REPLACE) startedWriting = true;
    }

    public HologramConstructionJobs.Target next(long deadline) throws IOException {
        return next(deadline, null);
    }

    @Override
    public boolean selectsFinalizedRows() {
        return intent.operation() == Operation.BUILD;
    }

    @Override
    public HologramConstructionJobs.Target next(long deadline, BooleanSupplier beforeNativeResolution)
        throws IOException {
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
        if (replacement != null && rows.x(ordinal) == 0 && rows.y(ordinal) == 0 && rows.z(ordinal) == 0)
            throw new IOException("替换目标包含控制器自身，请重新预览。");
        boolean controllerCell = replacement == null && nativeMachine
            && gregtech.common.blocks.ItemMachines
                .getMetaTileEntity(prepared.sample) instanceof MTEEnhancedMultiBlockBase<?>;
        targetOrdinal = targetCursor.getAsInt();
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
        replacementValidation = paidReplacementValidation = null;
        targetCursor = null;
        paidOrder = null;
        templateDemandRows = null;
        templateDemandGroups = null;
        templateDemand.clear();
        placements = null;
    }
}
