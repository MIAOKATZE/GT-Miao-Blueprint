// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.ChatComponentTranslation;
import net.minecraft.world.World;

import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;

/** GTNL-style preparation, site work, one support retry and controller-last execution for every source. */
final class HologramConstructionJobs {

    interface Source {

        HologramSession session();

        Operation operation();

        /** A stock request was already fenced at admission. Do not reconsume its sequence in start(). */
        default long visualSequence() {
            return 0;
        }

        boolean current();

        boolean prepare(long deadline) throws IOException;

        Target next(long deadline) throws IOException;

        /** Only finalized, replayable build rows may be used to review an occupied footprint. */
        default boolean rewindBuildTargets() throws IOException {
            return false;
        }

        /** Only paid rows can release a share of the asset budget rebuilt during conflict review. */
        default void reviewedAssets(it.unimi.dsi.fastutil.longs.LongSet positions) {}

        default HologramPrepaidMaterials.Demand prepaidDemand() {
            return null;
        }

        default HologramMaterials.Context prepaidStock() {
            return null;
        }

        default boolean requiresFullPrepayment() {
            return true;
        }

        default boolean preparePaidOrder(HologramPrepaidMaterials prepaid, long deadline,
            java.util.function.BooleanSupplier beforeNativeResolution) {
            return true;
        }

        default boolean selectsFinalizedRows() {
            return false;
        }

        default Target next(long deadline, java.util.function.BooleanSupplier beforeNativeResolution)
            throws IOException {
            return next(deadline);
        }

        boolean exhausted();

        long total();

        default long alreadySatisfied() {
            return 0;
        }

        default long startedAt() {
            return System.nanoTime();
        }

        default int destination() {
            return -1;
        }

        default HologramMaterials.Context recoveryContext() {
            return null;
        }

        default boolean canReplace() {
            return operation() == Operation.REPLACE;
        }

        default boolean wholeMachineDemolition() {
            return false;
        }

        /** Only an admitted formed machine owns original members and holds drops until settlement. */
        default boolean formedAction() {
            return wholeMachineDemolition();
        }

        default boolean addition(Target cell) {
            return false;
        }

        default boolean readyToWrite(long deadline) throws IOException {
            return true;
        }

        default boolean removalCurrent(Target cell) {
            return current();
        }

        /** Compare the source reviewed for this request with the exact block about to be harvested. */
        default boolean permitsRemoval(Target cell, Block block, int meta, TileEntity tile) {
            return true;
        }

        /** The old block is gone, even if recovery or placement of its replacement subsequently fails. */
        default void removed(Target cell) {}

        default void before(Target cell) throws IOException {}

        default void committed(Target cell, boolean changed) throws IOException {}

        /** Final disposition of a target, after any support retry. */
        default void retired(Target cell) {}

        default void progress(Job job) {}

        void finished(Job job);
    }

    /**
     * Exact single-source captures use the normal paid ledger instead of publishing one external sale per block.
     * A single unsupported cell keeps the entire job on its original source and order. No debit while quoting.
     */
    abstract static class FiniteRows implements Source {

        private final it.unimi.dsi.fastutil.objects.Object2LongLinkedOpenHashMap<HologramNativeConstruction.Prepared> variants = new it.unimi.dsi.fastutil.objects.Object2LongLinkedOpenHashMap<>();
        private HologramPrepaidMaterials.Demand demand;
        private boolean fallback;

        final void consider(HologramNativeConstruction.Prepared target, int x, int y, int z) throws IOException {
            if (fallback || target == null || target.block == Blocks.air) return;
            var s = session();
            var sources = s.materialSettings;
            var world = s.player.worldObj;
            if (total() <= 64 || !s.virtual
                || s.player.capabilities.isCreativeMode
                || s.jobVoucherRequested
                || s.planMissing > 0
                || sources.main
                || sources.containers
                || !sources.me
                || operation() != Operation.BUILD && operation() != Operation.REPLACE
                || !target.deferredShell
                || target.fuzzy
                || target.freeShell
                || target.decoration != null
                || !target.assets.isEmpty()
                || !world.blockExists(x, y, z)) {
                fallback = true;
                variants.clear();
                return;
            }
            if (world.getBlock(x, y, z) != Blocks.air) {
                if (HologramNativeConstruction.matches(s, target, x, y, z)) return;
                if (operation() == Operation.BUILD) {
                    fallback = true;
                    variants.clear();
                    return;
                }
            }
            variants.addTo(target, 1);
        }

        final boolean sealDemand(long deadline) throws IOException {
            while (!variants.isEmpty()) {
                if (System.nanoTime() >= deadline) return false;
                if (!current()) throw new IOException("施工上下文已变化。");
                var row = variants.firstKey();
                if (demand == null) demand = new HologramPrepaidMaterials.Demand();
                demand.add(session(), row, variants.removeFirstLong());
            }
            return true;
        }

        @Override
        public final HologramPrepaidMaterials.Demand prepaidDemand() {
            return demand;
        }

        @Override
        public final HologramMaterials.Context prepaidStock() {
            return session().materialContext;
        }
    }

    static final class Target {

        final int x, y, z;
        final HologramNativeConstruction.Prepared prepared;
        final boolean air, controller;

        Target(int x, int y, int z, HologramNativeConstruction.Prepared prepared, boolean air, boolean controller) {
            this.x = x;
            this.y = y;
            this.z = z;
            this.prepared = prepared;
            this.air = air;
            this.controller = controller;
        }
    }

    enum End {
        COMPLETE,
        PARTIAL,
        CANCELLED,
        INTERRUPTED,
        FAILED,
        RECOVERY_PENDING
    }

    private static final Map<UUID, Job> JOBS = new LinkedHashMap<>();
    private static final Map<Object, Long> SEQUENCES = new WeakHashMap<>();
    private static int round;
    private static boolean ticking;

    private HologramConstructionJobs() {}

    static Job start(UUID request, long sequence, Source source) throws IOException {
        return start(request, sequence, source, false);
    }

    static Job startPrepared(UUID request, long sequence, Source source) throws IOException {
        return start(request, sequence, source, true);
    }

    private static Job start(UUID request, long sequence, Source source, boolean prepared) throws IOException {
        HologramSession seat = source.session();
        EntityPlayerMP player = seat.player;
        Object connection = player.playerNetServerHandler;
        if (sequence > 0 && !retire(connection, sequence)) throw new IOException("施工请求已处理，未重复执行。");
        if (JOBS.size() >= 64) throw new IOException("施工任务已满。");
        if (JOBS.containsKey(player.getUniqueID())) throw new IOException("已有施工任务，请先取消或等待结束。");
        requireNativeControllerAvailable(seat);
        if (HologramPrepaidMaterials.pending(player)) {
            HologramPrepaidMaterials.resume(player);
            if (HologramPrepaidMaterials.pending(player)) throw new IOException("存在待核定或待交付施工记录。");
        }
        if (!prepared && HologramConstructionAuthority.hasKnownRecovery(player))
            throw new IOException("存在待核定或待交付施工记录。");
        if (!source.current()) throw new IOException("施工上下文已变化。");
        // Native source validation may re-enter admission before it returns.
        if (JOBS.size() >= 64) throw new IOException("施工任务已满。");
        if (JOBS.containsKey(player.getUniqueID())) throw new IOException("已有施工任务，请先取消或等待结束。");
        boolean retired = prepared && HologramConstructionAuthority.closePreviousForPreparedJob(player);
        requireNativeControllerAvailable(seat);
        Job job = new Job(request, source, sequence);
        if (JOBS.putIfAbsent(player.getUniqueID(), job) != null) throw new IOException("已有施工任务，请先取消或等待结束。");
        // Register before the native close callback, but do not let a reentrant tick run world work yet.
        job.executing = true;
        boolean closing = false;
        try {
            if (retired && player.playerNetServerHandler != null) {
                try {
                    player.addChatMessage(
                        new ChatComponentTranslation("gtmb.hologram.projector.native.recovery_retired"));
                } catch (RuntimeException unavailable) {
                    com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG
                        .debug("Previous recovery notice unavailable", unavailable);
                }
            }
            if (player.playerNetServerHandler != null && player.openContainer != null
                && player.inventoryContainer != null) {
                closing = true;
                player.closeScreen();
                closing = false;
            }
            if (!job.current()) job.authorityLost("施工上下文已变化，未执行部分已停止。");
        } catch (RuntimeException | LinkageError failure) {
            job.finish(End.FAILED, closing ? "关闭施工界面失败，未开始施工。" : "施工异常，已提交结果保留。");
            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG
                .debug("Construction GUI close failed before world work", failure);
        } finally {
            job.executing = false;
        }
        // This request was accepted into the table. Preserve its one terminal result for its existing caller.
        if (job.terminal) job.publishTerminal(System.nanoTime() + HologramWorkBudget.tickNanos());
        return job;
    }

    private static void requireNativeControllerAvailable(HologramSession seat) throws IOException {
        if (!seat.stockNativePrivate) return;
        for (Job job : JOBS.values()) {
            var other = job.session;
            if (other.stockNativePrivate && job.initialWorld == seat.player.worldObj
                && other.x == seat.x
                && other.y == seat.y
                && other.z == seat.z) throw new IOException("这台机器已有施工，请等它结束再试。");
        }
    }

    static boolean retire(Object connection, long sequence) {
        long seen = SEQUENCES.getOrDefault(connection, 0L);
        if (sequence <= seen) return false;
        SEQUENCES.put(connection, sequence);
        return true;
    }

    static int size() {
        return JOBS.size();
    }

    static boolean active(EntityPlayerMP player) {
        return player != null && JOBS.containsKey(player.getUniqueID());
    }

    static Job find(EntityPlayerMP player) {
        return player == null ? null : JOBS.get(player.getUniqueID());
    }

    static boolean cancel(EntityPlayerMP player, UUID request) {
        return stop(player, request, false);
    }

    static boolean stopByPlayer(EntityPlayerMP player, UUID request) {
        return stop(player, request, true);
    }

    private static boolean stop(EntityPlayerMP player, UUID request, boolean playerStop) {
        Job job = find(player);
        if (job == null || job.player != player || !job.request.equals(request)) return false;
        job.requestStop(job.formedAction && !playerStop ? End.INTERRUPTED : End.CANCELLED, "施工已取消，已提交结果保留。");
        return true;
    }

    static void tick(long deadline) {
        if (ticking || JOBS.isEmpty()) return;
        ticking = true;
        try {
            List<Job> jobs = new ArrayList<>(JOBS.values());
            int start = Math.floorMod(round, jobs.size());
            for (int visited = 0; visited < jobs.size() && (visited == 0 || System.nanoTime() < deadline); visited++) {
                Job job = jobs.get((start + visited) % jobs.size());
                if (JOBS.get(job.player.getUniqueID()) != job) continue;
                long now = System.nanoTime();
                job.step(now + Math.max(1L, (deadline - now) / Math.max(1, jobs.size() - visited)));
            }
            round = (start + 1) % jobs.size();
        } finally {
            ticking = false;
        }
    }

    static void stopAll(String reason) {
        for (Job job : new ArrayList<>(JOBS.values())) {
            job.closing = true;
            if (job.terminal) {
                if (!job.executing) job.publishTerminal(System.nanoTime());
            } else job.requestStop(job.formedAction ? End.INTERRUPTED : End.CANCELLED, reason);
        }
    }

    static final class Job {

        final UUID request;
        final Source source;
        final HologramSession session;
        final EntityPlayerMP player;
        final World initialWorld;
        final HologramMachineUpdateBatch.Updates updates = new HologramMachineUpdateBatch.Updates();
        final HologramNativeConstruction.PlacementScratch placementScratch = new HologramNativeConstruction.PlacementScratch();
        final HologramAssemblyEffects.Site animation;
        final HologramPlacementTiming timing;
        final java.util.function.BooleanSupplier placementAuthority = this::current;
        final java.util.function.BooleanSupplier resolutionAuthority = this::continueWithAuthority;
        final HologramOperationResult result;
        final List<Target> controllers = new ArrayList<>(), retry = new ArrayList<>();
        final boolean wholeMachineDemolition, formedAction;
        private final List<ItemStack> heldDrops;
        private final Map<HologramBlueprintResources.ExactKey, ItemStack> dropStacks;
        private boolean settlingFormedDrops;
        private final HologramWorkspace.ActionEndpoint formedEndpoint;
        final boolean diagnostics = HologramStockActionTrace.detailed();
        final long diagnosticId;
        final long startedAt;
        long prepareCpuNanos, executionCpuNanos, firstWriteNanos, lastWriteNanos;
        long activePrepayNanos;
        int executionSlices;
        long completed, satisfied, blocked;
        private long removedBlocks, placedReplacements;
        int controllerCursor, retryCursor;
        private boolean prepaidReady;
        boolean prepared, ready, executing, terminal, publishing, closing;
        HologramPrepaidMaterials prepaid;
        HologramMaterials.Context recovery;
        HologramBuildConflicts conflicts;
        private End requestedStop;
        private String stopDetail;
        End end;
        String reason = "";

        Job(UUID request, Source source, long sequence) {
            this.request = request;
            this.source = source;
            session = source.session();
            player = session.player;
            initialWorld = player.worldObj;
            wholeMachineDemolition = source.wholeMachineDemolition();
            formedAction = source.formedAction();
            heldDrops = formedAction ? new ArrayList<>() : null;
            dropStacks = formedAction ? new LinkedHashMap<>() : null;
            formedEndpoint = formedAction ? HologramWorkspace.captureActionEndpoint(player.playerNetServerHandler)
                : null;
            diagnosticId = request.getLeastSignificantBits();
            startedAt = source.startedAt();
            var visualOperation = switch (source.operation()) {
                case BUILD -> session.virtual ? HologramAssemblyWire.Operation.BLUEPRINT
                    : HologramAssemblyWire.Operation.STRUCTURE;
                case DEMOLISH -> wholeMachineDemolition ? HologramAssemblyWire.Operation.STRUCTURE_DEMOLISH
                    : HologramAssemblyWire.Operation.AREA_DEMOLISH;
                case REPLACE -> HologramAssemblyWire.Operation.REPLACE;
            };
            timing = HologramPlacementTiming.open(visualOperation.name(), request);
            animation = HologramAssemblyEffects.begin(
                initialWorld,
                player.getUniqueID(),
                request,
                visualOperation,
                sequence > 0 ? sequence : source.visualSequence());
            if (timing != null && animation != null) timing.site(animation.id);
            placementScratch.animation = animation;
            result = HologramOperationResult.start(
                source.operation()
                    .name()
                    .toLowerCase(java.util.Locale.ROOT),
                request,
                startedAt);
            if (diagnostics) HologramStockActionTrace.checkpoint(
                "construction.accepted",
                diagnosticId,
                startedAt,
                "operation=" + source.operation()
                    + " targetCount="
                    + source.total()
                    + " creative="
                    + player.capabilities.isCreativeMode);
        }

        boolean current() {
            return ownsWork() && source.current()
            // Source.current may call native permission/transport code that reenters cancellation.
                && ownsWork();
        }

        private boolean ownsWork() {
            return requestedStop == null && !terminal && JOBS.get(player.getUniqueID()) == this;
        }

        private boolean formedDeliveryCurrent() {
            return !closing && HologramWorkspace.currentActionEndpoint(formedEndpoint)
                && !closing
                && player.isEntityAlive();
        }

        private void authorityLost(String detail) {
            End outcome = formedAction ? formedDeliveryCurrent() ? End.PARTIAL : End.INTERRUPTED : End.CANCELLED;
            finish(outcome, detail);
        }

        private void requestStop(End outcome, String detail) {
            if (terminal) return;
            if (requestedStop == null || outcome == End.INTERRUPTED) {
                requestedStop = outcome;
                stopDetail = detail;
            }
            if (!executing) finish(outcome, detail);
        }

        private boolean continueWithAuthority() {
            if (current()) return true;
            authorityLost("施工已取消，已提交结果保留。");
            return false;
        }

        void step(long deadline) {
            if (executing) return;
            if (terminal) {
                publishTerminal(deadline);
                return;
            }
            executing = true;
            try {
                if (!current()) {
                    authorityLost("施工上下文已变化，未执行部分已停止。");
                    return;
                }
                if (conflicts != null && conflicts.awaitingAnswer()) return;
                if (!ready) {
                    long prepareAt = diagnostics ? System.nanoTime() : 0;
                    try {
                        if (!prepared) {
                            if (!source.prepare(deadline)) return;
                            prepared = true;
                            if (source.operation() == Operation.BUILD && HologramConflictWire.sender != null
                                && source.rewindBuildTargets()) conflicts = new HologramBuildConflicts(this);
                        }
                        if (conflicts != null) {
                            if (!conflicts.prepare(deadline)) return;
                            if (conflicts.empty()) conflicts = null;
                            if (!continueWithAuthority()) return;
                        }
                        var demand = conflicts == null ? source.prepaidDemand() : conflicts.demand;
                        if (demand != null && !demand.empty()) {
                            if (!prepaidReady) {
                                long prepayAt = diagnostics ? System.nanoTime() : 0;
                                try {
                                    if (prepaid == null) prepaid = new HologramPrepaidMaterials(
                                        player,
                                        request,
                                        this::current,
                                        source.prepaidStock(),
                                        demand);
                                    if (!prepaid.advance(
                                        deadline,
                                        demand,
                                        conflicts != null || source.requiresFullPrepayment())) return;
                                    prepaidReady = true;
                                    if (timing != null) timing.prepaid();
                                } finally {
                                    if (diagnostics) activePrepayNanos += System.nanoTime() - prepayAt;
                                }
                                if (diagnostics) HologramStockActionTrace.checkpoint(
                                    "construction.prepaid",
                                    diagnosticId,
                                    startedAt,
                                    "debits=" + prepaid.debitCount()
                                        + " reserved="
                                        + prepaid.reserved()
                                        + " activePrepayUs="
                                        + activePrepayNanos / 1000);
                            }
                        }
                        if (conflicts != null && !conflicts.clear(deadline)) return;
                        if (prepaid != null && !source.preparePaidOrder(prepaid, deadline, resolutionAuthority)) return;
                    } finally {
                        if (diagnostics) prepareCpuNanos += System.nanoTime() - prepareAt;
                    }
                    if (!source.readyToWrite(deadline)) return;
                    if (animation != null) animation.estimate(source.total() - source.alreadySatisfied());
                    ready = true;
                    if (diagnostics) HologramStockActionTrace.checkpoint(
                        "construction.prepared",
                        diagnosticId,
                        startedAt,
                        "targetCount=" + source.total() + " prepareActiveUs=" + prepareCpuNanos / 1000);
                }
                long executeAt = diagnostics ? System.nanoTime() : 0;
                try (var scope = updates.open()) {
                    while (System.nanoTime() < deadline) {
                        // Once the first world write is committed, selecting a cached plain row needs only Job
                        // ownership. The placement transaction performs full checks from its first native step.
                        boolean selectionOnly = completed > 0 && source.selectsFinalizedRows();
                        if (selectionOnly ? !ownsWork() : !current()) {
                            authorityLost(wholeMachineDemolition ? "施工上下文已变化，未执行部分已停止。" : "施工已取消，已提交结果保留。");
                            return;
                        }
                        Target cell;
                        boolean retrying = false;
                        if (!source.exhausted()) {
                            cell = selectionOnly ? source.next(deadline, resolutionAuthority) : source.next(deadline);
                            if (cell == null) {
                                if (!source.exhausted()) return;
                                continue;
                            }
                            if (cell.controller) {
                                if (selectionOnly && !continueWithAuthority()) return;
                                controllers.add(cell);
                                continue;
                            }
                        } else if (retryCursor < retry.size()) {
                            cell = retry.get(retryCursor++);
                            retrying = true;
                        } else if (controllerCursor < controllers.size()) {
                            if (wholeMachineDemolition
                                && (controllers.size() != 1 || removedBlocks != source.total() - 1)) {
                                finish(End.PARTIAL, "施工受阻，已提交结果保留。");
                                return;
                            }
                            cell = controllers.get(controllerCursor++);
                        } else {
                            if (selectionOnly && !continueWithAuthority()) return;
                            finish(
                                !wholeMachineDemolition && blocked == 0 ? End.COMPLETE : End.PARTIAL,
                                !wholeMachineDemolition && blocked == 0 ? "施工完成。" : "施工受阻，已提交结果保留。");
                            return;
                        }
                        if (selectionOnly && (retrying || cell.air || cell.controller || !cell.prepared.simpleIdentity)
                            && !continueWithAuthority()) return;
                        if (conflicts != null) conflicts.placing(cell);
                        var outcome = wholeMachineDemolition ? demolishMember(cell) : operate(cell);
                        if (outcome == HologramNativeConstruction.Outcome.OBSTRUCTED && !wholeMachineDemolition
                            && conflicts == null
                            && !retrying
                            && !cell.controller
                            && source.operation() != Operation.REPLACE) {
                            retry.add(cell);
                            continue;
                        }
                        source.retired(cell);
                        if (wholeMachineDemolition && outcome != HologramNativeConstruction.Outcome.PLACED) {
                            blocked++;
                            finish(End.PARTIAL, "施工受阻，已提交结果保留。");
                            return;
                        }
                        if (outcome == HologramNativeConstruction.Outcome.SATISFIED) satisfied++;
                        else if (outcome == HologramNativeConstruction.Outcome.PLACED) {
                            completed++;
                            if (timing != null) timing.written();
                            if (diagnostics) {
                                lastWriteNanos = System.nanoTime();
                                if (firstWriteNanos == 0) {
                                    firstWriteNanos = lastWriteNanos;
                                    HologramStockActionTrace.checkpoint(
                                        "construction.first_commit",
                                        diagnosticId,
                                        startedAt,
                                        "operation=" + source.operation());
                                }
                            }
                        } else {
                            blocked++;
                            if (HologramConstructionJournal.pending(player)) {
                                finish(End.RECOVERY_PENDING, session.status);
                                return;
                            }
                            if (!current()) {
                                finish(End.CANCELLED, "施工上下文已变化。");
                                return;
                            }
                            if (source.operation() == Operation.REPLACE || conflicts != null) {
                                result.blockedAt(cell.x, cell.y, cell.z);
                                // Never break another old part after a protected removal or a failed replacement.
                                finish(removedBlocks > 0 || completed > 0 ? End.PARTIAL : End.FAILED, "施工受阻，已提交结果保留。");
                                return;
                            }
                            continue;
                        }
                        source.committed(cell, outcome == HologramNativeConstruction.Outcome.PLACED);
                        if (wholeMachineDemolition && cell.controller) {
                            finish(End.COMPLETE, "施工完成。");
                            return;
                        }
                    }
                } finally {
                    if (diagnostics) {
                        executionCpuNanos += System.nanoTime() - executeAt;
                        executionSlices++;
                    }
                }
            } catch (IOException | RuntimeException | LinkageError failure) {
                End outcome;
                if (wholeMachineDemolition) outcome = End.PARTIAL;
                else if (HologramConstructionJournal.pending(player)) outcome = End.RECOVERY_PENDING;
                else if ((formedAction || conflicts != null) && (removedBlocks > 0 || completed > 0))
                    outcome = End.PARTIAL;
                else outcome = End.FAILED;
                finish(outcome, failure.getMessage() == null ? "施工异常，已提交结果保留。" : failure.getMessage());
            } finally {
                if (requestedStop != null && !terminal) finish(requestedStop, stopDetail);
                executing = false;
                if (animation != null) animation.flush();
                if (terminal) publishTerminal(deadline);
                else if (conflicts == null || !conflicts.awaitingAnswer()) source.progress(this);
            }
        }

        private HologramNativeConstruction.Outcome demolishMember(Target cell) throws IOException {
            try {
                var outcome = operate(cell);
                if (outcome != HologramNativeConstruction.Outcome.PLACED) reportBlockedMember(cell, null);
                return outcome;
            } catch (IOException | RuntimeException | LinkageError failure) {
                reportBlockedMember(cell, failure);
                throw failure;
            }
        }

        private void reportBlockedMember(Target cell, Throwable failure) {
            result.blockedAt(cell.x, cell.y, cell.z);
            String block = "unavailable";
            var world = player.worldObj;
            try {
                if (world != null && world.blockExists(cell.x, cell.y, cell.z)) {
                    var current = world.getBlock(cell.x, cell.y, cell.z);
                    block = Block.blockRegistry.getNameForObject(current) + "@"
                        + world.getBlockMetadata(cell.x, cell.y, cell.z);
                }
            } catch (RuntimeException | LinkageError unavailable) {
                // A failed block callback must not replace the original stopping reason.
            }
            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.warn(
                "Whole-machine demolition {} stopped at ({}, {}, {}) in dimension {}, current block {}",
                request,
                cell.x,
                cell.y,
                cell.z,
                session.dimension,
                block,
                failure);
        }

        private HologramNativeConstruction.Outcome operate(Target cell) throws IOException {
            var world = player.worldObj;
            Operation operation = source.operation();
            if (!HologramWorldFlow.worldPosition(cell.x, cell.y, cell.z, world.getHeight())
                || !world.blockExists(cell.x, cell.y, cell.z)) {
                if (operation != Operation.BUILD) throw new IOException("施工区块已卸载。");
                session.status = "目标位置未加载或超出世界边界，已跳过。";
                return HologramNativeConstruction.Outcome.FAILED;
            }
            source.before(cell);
            boolean adjust = conflicts != null && conflicts.adjustment(cell);
            if (!cell.air && operation != Operation.DEMOLISH && !source.canReplace() && !adjust)
                return place(cell, world, true);
            boolean empty = world.getBlock(cell.x, cell.y, cell.z) == Blocks.air
                && world.getTileEntity(cell.x, cell.y, cell.z) == null;
            boolean addition = operation == Operation.REPLACE && source.addition(cell);
            if (addition && !empty) throw new IOException("新增位置已被占用 (" + cell.x + ", " + cell.y + ", " + cell.z + ")。");
            if (operation == Operation.REPLACE && empty
                && !addition
                && !source.permitsRemoval(cell, Blocks.air, 0, null)) throw new IOException("旧方块已经移动，改建已停止。");
            if (cell.air || operation == Operation.DEMOLISH) {
                if (empty) return HologramNativeConstruction.Outcome.SATISFIED;
                if (operation == Operation.BUILD) {
                    session.status = "建造要求此位置为空，未移除已有方块。";
                    return HologramNativeConstruction.Outcome.OBSTRUCTED;
                }
                return remove(cell) ? HologramNativeConstruction.Outcome.PLACED
                    : HologramNativeConstruction.Outcome.FAILED;
            }
            if (adjust && empty) throw new IOException("待转向部件已变化。");
            if (!empty && HologramNativeConstruction.matches(session, cell.prepared, cell.x, cell.y, cell.z))
                return HologramNativeConstruction.Outcome.SATISFIED;
            if (!empty && HologramNativeConstruction.synchronizable(session, cell.prepared, cell.x, cell.y, cell.z)) {
                var before = animation == null ? null : HologramAssemblyEffects.read(world, cell.x, cell.y, cell.z);
                boolean changed = HologramNativeConstruction.synchronize(
                    session,
                    cell.prepared,
                    cell.x,
                    cell.y,
                    cell.z,
                    placementAuthority,
                    afterMutation(cell));
                if (changed) updates.changed(world, cell.x, cell.y, cell.z);
                if (changed && before != null)
                    animation.changed(before, HologramAssemblyEffects.read(world, cell.x, cell.y, cell.z));
                return changed ? HologramNativeConstruction.Outcome.PLACED : HologramNativeConstruction.Outcome.FAILED;
            }
            if (!empty) {
                if (!source.canReplace()) {
                    session.status = "目标被占用，未替换原方块。";
                    return HologramNativeConstruction.Outcome.FAILED;
                }
                if (!remove(cell)) return HologramNativeConstruction.Outcome.FAILED;
            }
            var outcome = place(cell, world, false);
            if (addition && outcome == HologramNativeConstruction.Outcome.SATISFIED)
                throw new IOException("新增位置在放置前已变化 (" + cell.x + ", " + cell.y + ", " + cell.z + ")。");
            if (operation == Operation.REPLACE && outcome == HologramNativeConstruction.Outcome.PLACED)
                placedReplacements++;
            return outcome;
        }

        private java.util.function.BooleanSupplier afterMutation(Target cell) {
            return formedAction ? () -> ownsWork() && source.removalCurrent(cell) && ownsWork() : placementAuthority;
        }

        private HologramNativeConstruction.Outcome place(Target cell, World world, boolean retryOccupied) {
            var outcome = HologramNativeConstruction.place(
                session,
                cell.prepared,
                cell.x,
                cell.y,
                cell.z,
                placementAuthority,
                retryOccupied,
                placementScratch,
                prepaid,
                afterMutation(cell));
            if (outcome == HologramNativeConstruction.Outcome.PLACED) updates.changed(world, cell.x, cell.y, cell.z);
            return outcome;
        }

        private int destination() {
            return conflicts == null ? source.destination() : conflicts.destination();
        }

        boolean remove(Target cell) throws IOException {
            var world = player.worldObj;
            boolean wasMachine = HologramMachineUpdateBatch.machineBlock(world, cell.x, cell.y, cell.z);
            boolean firstRemoval = recovery == null;
            if (firstRemoval) {
                recovery = source.recoveryContext();
                if (recovery == null)
                    recovery = HologramDemolition.recoveryContext(player, session.slot, destination());
            }
            // Formed machine drops remain in this job until delivery reauthenticates the destination at settlement.
            if (firstRemoval || !formedAction) {
                if (!player.capabilities.isCreativeMode) recovery.requireDemolitionDestination(destination());
                if (recovery.recoveryBacklogged()) throw new IOException("回收队列尚未交付。");
            }
            HologramDemolition.Removal removal;
            HologramAssemblyWire.Cell[] original = animation == null ? null : new HologramAssemblyWire.Cell[1];
            try (var selected = new BoundTool(player, session.slot)) {
                removal = HologramDemolition.removeBlock(
                    player,
                    world,
                    cell.x,
                    cell.y,
                    cell.z,
                    this::current,
                    () -> ownsWork() && source.removalCurrent(cell) && ownsWork(),
                    (block, meta, tile) -> {
                        if (conflicts != null && !conflicts.permits(cell, block, meta, tile)) return false;
                        if (!source.permitsRemoval(cell, block, meta, tile)) return false;
                        if (original != null && original[0] == null)
                            original[0] = HologramAssemblyEffects.visual(cell.x, cell.y, cell.z, block, meta, tile);
                        return true;
                    },
                    wholeMachineDemolition,
                    formedAction);
            }
            if (formedAction) holdDrops(removal.drops);
            if (removal.removed) {
                if (original != null && original[0] != null
                    && world.blockExists(cell.x, cell.y, cell.z)
                    && world.getBlock(cell.x, cell.y, cell.z) == Blocks.air)
                    animation.changed(original[0], original[0].air());
                removedBlocks++;
                source.removed(cell);
                updates.removed(world, cell.x, cell.y, cell.z, wasMachine);
            }
            if (!formedAction) recoverImmediately(removal.drops);
            if (removal.failure != null) throw new IOException("原生拆除回调失败，实际掉落已保留。", removal.failure);
            return removal.removed;
        }

        private void holdDrops(List<ItemStack> drops) {
            for (ItemStack drop : drops) {
                if (drop == null || drop.getItem() == null || drop.stackSize <= 0) continue;
                // A few mod items expose a different damage from the metadata stored in their actual drop.
                if (Items.feather.getDamage(drop) != drop.getItemDamage()) {
                    heldDrops.add(drop);
                    continue;
                }
                var held = dropStacks.get(HologramValues.lookupKey(drop));
                if (held != null && drop.stackSize <= Integer.MAX_VALUE - held.stackSize) {
                    held.stackSize += drop.stackSize;
                } else {
                    var group = drop.copy();
                    heldDrops.add(group);
                    dropStacks.put(HologramValues.stackKey(group), group);
                }
            }
        }

        private void recoverImmediately(List<ItemStack> drops) throws IOException {
            recovery.recoverWorldAtPlayer(drops, destination());
            recovery.flushRecovery();
            if (recovery.pendingWorldRecovery()) {
                HologramDemolition.resumeRecovery(player);
                throw new IOException("回收队列尚未交付。");
            }
        }

        void finish(End outcome, String detail) {
            if (terminal) return;
            terminal = true;
            end = requestedStop == null ? outcome : requestedStop;
            String terminalDetail = requestedStop == null ? detail : stopDetail;
            reason = terminalDetail == null ? "" : terminalDetail;
            if (!executing) publishTerminal(System.nanoTime() + HologramWorkBudget.tickNanos());
        }

        private void settleFormedDrops() {
            // Enter once, including for creative or zero-work cancellation. The source will never execute again.
            settlingFormedDrops = true;
            if (end != End.INTERRUPTED && !formedDeliveryCurrent()) end = End.INTERRUPTED;
            if (end != End.INTERRUPTED && !heldDrops.isEmpty()) {
                recovery.recoverFormedDrops(heldDrops, source.destination());
            }
            heldDrops.clear();
            dropStacks.clear();
        }

        private boolean finishFormedDelivery(long deadline) {
            try {
                if (!settlingFormedDrops) settleFormedDrops();
                if (end == End.INTERRUPTED || recovery == null || !recovery.pendingWorldRecovery()) return true;
                if (formedDeliveryCurrent()) {
                    if (System.nanoTime() >= deadline) return false;
                    if (recovery.flushRecoveryUntil(deadline)) return !recovery.pendingWorldRecovery();
                }
            } catch (RuntimeException | LinkageError failure) {
                com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.warn("Formed machine recovery incomplete", failure);
            }
            end = End.RECOVERY_PENDING;
            reason = "回收队列尚未交付。";
            return true;
        }

        boolean published() {
            return terminal && JOBS.get(player.getUniqueID()) != this;
        }

        private void publishTerminal(long deadline) {
            if (publishing || JOBS.get(player.getUniqueID()) != this) return;
            publishing = true;
            if (formedAction && !finishFormedDelivery(deadline)) {
                publishing = false;
                return;
            }
            if (prepaid != null) {
                try {
                    var endpoint = HologramWorkspace.captureActionEndpoint(player.playerNetServerHandler);
                    if (!prepaid.settle(
                        session.slot,
                        endpoint != null && endpoint.player == player && player.isEntityAlive(),
                        () -> !closing && HologramWorkspace.actionPlayer(player.getUniqueID()) == player,
                        deadline)) {
                        publishing = false;
                        return;
                    }
                    if (HologramWorkspace.actionPlayer(player.getUniqueID()) == player) prepaid.report();
                    if (!prepaid.settled()) {
                        end = End.RECOVERY_PENDING;
                        reason = "存在待核定或待交付施工记录。";
                    }
                } catch (RuntimeException | LinkageError failed) {
                    com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG
                        .warn("Prepaid construction settlement retained", failed);
                    end = End.RECOVERY_PENDING;
                    reason = "存在待核定或待交付施工记录。";
                }
            }
            JOBS.remove(player.getUniqueID(), this);
            if (timing != null) timing.finish(end.name(), (int) completed);
            if (animation != null) {
                if (closing) animation.abort();
                else animation.finish();
            }
            if (!closing && prepaid != null && !prepaid.settled()) {
                var successor = HologramWorkspace.actionPlayer(player.getUniqueID());
                if (successor != null && successor != player) HologramLifecycle.recoverPrepaid(successor);
            }
            long updateAt = diagnostics ? System.nanoTime() : 0;
            try {
                updates.finish();
            } finally {
                if (diagnostics) HologramStockActionTrace.checkpoint(
                    "construction.terminal",
                    diagnosticId,
                    startedAt,
                    "result=" + end
                        + " placed="
                        + completed
                        + " removed="
                        + removedBlocks
                        + " placedReplacements="
                        + placedReplacements
                        + " matched="
                        + (satisfied + source.alreadySatisfied())
                        + " blocked="
                        + blocked
                        + " activeWriteUs="
                        + executionCpuNanos / 1000
                        + " writeWallUs="
                        + (lastWriteNanos - firstWriteNanos) / 1000
                        + " finishUpdateUs="
                        + (System.nanoTime() - updateAt) / 1000
                        + " slices="
                        + executionSlices);
                if (recovery != null && recovery.pendingWorldRecovery()) HologramDemolition.resumeRecovery(player);
                if (conflicts != null) conflicts.finished(end, (int) removedBlocks);
                try {
                    source.finished(this);
                } finally {
                    result.finish(
                        player,
                        end == End.COMPLETE ? "success"
                            : end == End.PARTIAL ? "partial" : end == End.CANCELLED ? "cancelled" : "failed",
                        completed,
                        satisfied + source.alreadySatisfied(),
                        blocked,
                        source.total(),
                        end == End.COMPLETE && "施工完成。".equals(reason) ? "" : reason,
                        removedBlocks,
                        placedReplacements);
                }
            }
        }
    }

    /** Native harvest APIs inspect the player's selected stack; retain the admitted tool without moving it. */
    static final class BoundTool implements AutoCloseable {

        private final EntityPlayerMP player;
        private final int previous, selected;

        BoundTool(EntityPlayerMP player, int selected) {
            this.player = player;
            this.previous = player.inventory.currentItem;
            this.selected = selected;
            player.inventory.currentItem = selected;
        }

        public void close() {
            if (player.inventory.currentItem == selected) player.inventory.currentItem = previous;
        }
    }
}
