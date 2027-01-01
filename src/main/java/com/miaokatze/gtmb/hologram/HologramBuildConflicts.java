// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.BitSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import com.github.bsideup.jabel.Desugar;
import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.miaokatze.gtmb.hologram.HologramConstructionJobs.End;
import com.miaokatze.gtmb.hologram.HologramConstructionJobs.Job;
import com.miaokatze.gtmb.hologram.HologramConstructionJobs.Target;

import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** One BUILD request retains ownership throughout review, native removal, recovery and placement. */
final class HologramBuildConflicts {

    private enum Stage {
        SURVEY,
        WAIT,
        VERIFY,
        COST,
        PAY,
        VALIDATE,
        REMOVE,
        RECHECK,
        PLACE
    }

    @Desugar
    private record Mark(Target cell, Block block, int meta, TileEntity tile, Object machine, int front, boolean turn) {

        boolean matches(Block current, int metadata, TileEntity actual) {
            return current == block && meta == metadata
                && actual == tile
                && (actual == null || !actual.isInvalid())
                && (!(actual instanceof IGregTechTileEntity gt)
                    || gt.getMetaTileEntity() == machine && HologramBlockIdentity.front(gt) == front);
        }

        boolean accessible(EntityPlayerMP player) {
            if (!HologramFormedMember.accessAllowed(tile, player)) return false;
            return !(machine instanceof MTEEnhancedMultiBlockBase<?>controller)
                || tile instanceof BaseMetaTileEntity base
                    && HologramNativeProjectionJob.controllerAccessAllowed(player, base, controller);
        }
    }

    private final Job job;
    private final World world;
    private final EntityPlayerMP player;
    private final Long2ObjectOpenHashMap<Mark> marks = new Long2ObjectOpenHashMap<>();
    private final TreeMap<Integer, ArrayDeque<Mark>> layers = new TreeMap<>();
    private final BitSet matched = new BitSet();
    private final LongOpenHashSet assetCells = new LongOpenHashSet();
    private final HologramBlueprintResources.Accumulator extra = new HologramBlueprintResources.Accumulator();
    private final Map<HologramNativeConstruction.Prepared, Long> costs = new LinkedHashMap<>();
    final HologramPrepaidMaterials.Demand demand = new HologramPrepaidMaterials.Demand();
    private Stage stage = Stage.SURVEY;
    private UUID nonce;
    private int turns, destination, index, seen;
    private long expires;
    private Target first, at;
    private Mark removing;
    private Iterator<Mark> validation;
    private Iterator<Map.Entry<HologramNativeConstruction.Prepared, Long>> requirements;
    private boolean needsVoucher, declined;
    private String reason = "changed";

    HologramBuildConflicts(Job job) {
        this.job = job;
        world = job.initialWorld;
        player = job.player;
    }

    boolean empty() {
        return marks.isEmpty();
    }

    int destination() {
        return destination;
    }

    boolean awaitingAnswer() {
        return stage == Stage.WAIT && HologramWorkBudget.serverTickSerial() < expires;
    }

    void answer(UUID proof, int selected) {
        if (job.terminal || !awaitingAnswer() || !nonce.equals(proof) || selected < -1 || selected > 2) return;
        stage = Stage.VERIFY;
        if (selected < 0) {
            declined = true;
            HologramConstructionJobs.stopByPlayer(player, job.request);
        } else if (player.inventory.currentItem != job.session.slot || player.getHeldItem() != job.session.boundTool) {
            job.finish(End.FAILED, "手持终端已变化，请重新核对。");
        } else destination = selected;
    }

    boolean prepare(long deadline) throws IOException {
        if (stage == Stage.SURVEY) {
            if (!scan(deadline)) return false;
            if (empty()) return true;
            stage = Stage.WAIT;
            nonce = UUID.randomUUID();
            expires = HologramWorkBudget.serverTickSerial() + HologramNativeDemolitionPlan.PREVIEW_LIFETIME_TICKS;
            at = first;
            send("", 0);
            return false;
        }
        if (stage == Stage.WAIT) {
            if (!awaitingAnswer()) throw refused("timeout", "拆除确认已过期，请重新核对。");
            return false;
        }
        if (stage == Stage.VERIFY) {
            if (!scan(deadline)) return false;
            at = first;
            if (turns < marks.size()) {
                reason = "recovery";
                job.recovery = HologramDemolition.recoveryContext(player, job.session.slot, destination);
                if (!player.capabilities.isCreativeMode) job.recovery.requireDemolitionDestination(destination);
                if (job.recovery.recoveryBacklogged()) throw refused("recovery", "回收队列尚未交付。");
            }
            reason = "materials";
            // The original upper bound also contains installed machines. Only new cells can spend prepaid assets.
            job.session.pendingAssetBudget.clear();
            job.session.materialContext.resetAssetReservations();
            job.source.reviewedAssets(assetCells);
            requirements = costs.entrySet()
                .iterator();
            stage = Stage.COST;
        }
        if (stage == Stage.COST) {
            while (requirements.hasNext()) {
                if (System.nanoTime() >= deadline) return false;
                var row = requirements.next();
                demand.add(job.session, row.getKey(), row.getValue(), true);
                for (var cost : row.getKey().assets.entrySet()) job.session.pendingAssetBudget
                    .merge(cost.getKey(), Math.multiplyExact(cost.getValue(), row.getValue()), Math::addExact);
            }
            requirements = null;
            costs.clear();
            checkResources();
            stage = Stage.PAY;
        }
        return true;
    }

    /** Walk the immutable placement rows, never a rectangular selection. Rewind before handing back to BUILD. */
    private boolean scan(long deadline) throws IOException {
        while (!job.source.exhausted()) {
            if (System.nanoTime() >= deadline) return false;
            Target cell = job.source.next(deadline);
            if (cell == null) {
                if (!job.source.exhausted()) return false;
                break;
            }
            at = cell;
            if (!world.blockExists(cell.x, cell.y, cell.z)) {
                if (stage != Stage.SURVEY) throw refused("changed", "施工区块已卸载。");
            } else inspect(cell);
            index++;
        }
        if (stage != Stage.SURVEY && seen != marks.size()) throw refused("changed", "施工范围已变化。");
        index = seen = 0;
        if (!job.source.rewindBuildTargets() || !job.current()) throw refused("changed", "施工上下文已变化。");
        return true;
    }

    private void inspect(Target cell) throws IOException {
        int x = cell.x, y = cell.y, z = cell.z;
        Block block = world.getBlock(x, y, z);
        if (stage == Stage.SURVEY && block == Blocks.air) return;
        boolean empty = block == Blocks.air && world.getTileEntity(x, y, z) == null;
        boolean same = !empty && !cell.air && HologramNativeConstruction.matches(job.session, cell.prepared, x, y, z);
        long key = CoordinatePacker.pack(x, y, z);
        if (stage == Stage.SURVEY) {
            if (same) {
                matched.set(index);
                return;
            }
            TileEntity tile = world.getTileEntity(x, y, z);
            Object machine = tile instanceof IGregTechTileEntity gt ? gt.getMetaTileEntity() : null;
            int front = tile instanceof IGregTechTileEntity gt ? HologramBlockIdentity.front(gt) : -1;
            boolean turn = machine != null && !cell.air
                && HologramNativeConstruction.synchronizable(job.session, cell.prepared, x, y, z);
            var mark = new Mark(cell, block, world.getBlockMetadata(x, y, z), tile, machine, front, turn);
            if (marks.put(key, mark) != null) throw refused("changed", "施工目标重复。");
            if (first == null) first = cell;
            if (turn) turns++;
            else {
                // Match area demolition: all ordinary layers top down, then actual controllers last.
                int layer = machine instanceof MTEEnhancedMultiBlockBase<?> ? world.getHeight() - y : -y;
                layers.computeIfAbsent(layer, ignored -> new ArrayDeque<>())
                    .addLast(mark);
            }
            return;
        }
        Mark mark = marks.get(key);
        if (mark != null) seen++;
        boolean clearing = mark != null && (stage == Stage.VERIFY || mark.turn);
        if (same != matched.get(index) || (!same && empty == clearing)) throw refused("changed", "现场与已确认的拆除清单不符。");
        if (same) return;
        if (clearing) {
            validate(mark);
            if (mark.turn) return;
        }
        if (cell.air) return;
        if (!HologramNativeLocalConstruction.controllerOriginAllowed(player, world, x, y, z, cell.prepared.sample))
            throw refused("protected", "你没有权限在这里放置目标方块。");
        if (stage == Stage.VERIFY) reserve(key, cell.prepared);
    }

    private void reserve(long position, HologramNativeConstruction.Prepared target) throws IOException {
        for (var cost : target.resources.essentia) extra.addEssentia(cost);
        if (player.capabilities.isCreativeMode) {
            if (HologramRecovery.hasSeal(target.sample)) extra.addItem(target.sample);
            return;
        }
        if (!target.assets.isEmpty()) assetCells.add(position);
        costs.merge(target, 1L, Math::addExact);
        for (var fluid : target.resources.fluids) extra.addFluid(fluid);
        extra.plan.energy = extra.plan.energy.add(target.resources.energy);
        for (var item : target.resources.items)
            if (HologramGtswnPlacementMaterials.supplyKind(item) >= 0) extra.addItem(item);
        needsVoucher |= HologramNativeConstruction.usesVoucher(job.session, target);
    }

    private void checkResources() throws IOException {
        if (needsVoucher && HologramDecorationVoucher.available(player) == 0)
            throw refused("materials", "装饰抵用券不足，已停止。");
        var plan = extra.plan;
        if (plan.items.isEmpty() && plan.fluids.isEmpty() && plan.essentia.isEmpty() && plan.energy.signum() == 0)
            return;
        String missing = plan.missing(job.session.materialContext);
        if (missing != null) throw refused("materials", missing);
    }

    /** First prove the complete paid set is still removable. Only real harvest posts a Forge break event. */
    boolean clear(long deadline) throws IOException {
        if (stage == Stage.PAY) {
            checkResources();
            reason = "changed";
            validation = marks.values()
                .iterator();
            stage = Stage.VALIDATE;
        }
        if (stage == Stage.VALIDATE) {
            while (validation.hasNext()) {
                if (System.nanoTime() >= deadline) return false;
                var mark = validation.next();
                at = mark.cell;
                validate(mark);
            }
            validation = null;
            stage = Stage.REMOVE;
        }
        if (stage == Stage.REMOVE) {
            try (var scope = job.updates.open()) {
                while (!layers.isEmpty()) {
                    if (System.nanoTime() >= deadline) return false;
                    var row = layers.firstEntry()
                        .getValue();
                    removing = row.removeFirst();
                    if (row.isEmpty()) layers.pollFirstEntry();
                    at = removing.cell;
                    validate(removing);
                    job.source.before(at);
                    reason = "failed";
                    if (!job.current() || !job.remove(at)) throw refused("protected", "不能拆除该方块。");
                    if (!job.current() || !world.blockExists(at.x, at.y, at.z)
                        || world.getBlock(at.x, at.y, at.z) != Blocks.air
                        || world.getTileEntity(at.x, at.y, at.z) != null) throw refused("changed", "拆除后现场已变化。");
                    removing = null;
                }
            }
            stage = Stage.RECHECK;
        }
        if (stage == Stage.RECHECK) {
            if (!scan(deadline)) return false;
            checkResources();
            stage = Stage.PLACE;
        }
        return true;
    }

    private void validate(Mark mark) throws IOException {
        Target cell = mark.cell;
        int x = cell.x, y = cell.y, z = cell.z;
        if (!job.current() || !world.blockExists(x, y, z)
            || !mark.matches(world.getBlock(x, y, z), world.getBlockMetadata(x, y, z), world.getTileEntity(x, y, z)))
            throw refused("changed", "待拆方块已变化。");
        if (!job.session.virtual && x == job.session.x && y == job.session.y && z == job.session.z
            || !mark.accessible(player)
            || !player.capabilities.allowEdit
            || !world.canMineBlock(player, x, y, z)
            || world.captureBlockSnapshots
            || world.restoringBlockSnapshots) throw refused("protected", "目标方块受到保护。");
        if (!cell.air) {
            if (HologramNativeConstruction.matches(job.session, cell.prepared, x, y, z)
                || mark.turn != HologramNativeConstruction.synchronizable(job.session, cell.prepared, x, y, z))
                throw refused("changed", "待拆部件状态已变化。");
            if (!player.canPlayerEdit(x, y, z, 1, cell.prepared.sample.copy()))
                throw refused("protected", "你没有权限在这里放置目标方块。");
        }
        if (mark.turn) return;
        try (var held = new HologramConstructionJobs.BoundTool(player, job.session.slot)) {
            if (mark.block.getBlockHardness(world, x, y, z) < 0
                || !player.canPlayerEdit(x, y, z, 1, player.getHeldItem())
                || !HologramDemolition.canHarvest(player, mark.block, mark.meta, x, y, z))
                throw refused("protected", "目标方块不可拆除。");
        }
    }

    boolean permits(Target cell, Block block, int meta, TileEntity tile) {
        return removing != null && removing.cell == cell
            && removing.matches(block, meta, tile)
            && removing.accessible(player);
    }

    boolean adjustment(Target cell) throws IOException {
        if (turns == 0) return false;
        var mark = marks.get(CoordinatePacker.pack(cell.x, cell.y, cell.z));
        if (mark == null || !mark.turn) return false;
        validate(mark);
        return true;
    }

    void placing(Target cell) {
        at = cell;
        reason = "placement";
    }

    private IOException refused(String key, String detail) {
        reason = key;
        return new IOException(detail);
    }

    void finished(End outcome, int removed) {
        if (nonce == null || outcome == End.COMPLETE || declined || job.closing) return;
        try {
            if (outcome == End.CANCELLED || outcome == End.INTERRUPTED) reason = "dismiss";
            else if (outcome == End.RECOVERY_PENDING || job.recovery != null && job.recovery.pendingWorldRecovery())
                reason = "recovery";
            if (at != null && !"dismiss".equals(reason)) job.result.blockedAt(at.x, at.y, at.z);
            send(reason, removed);
        } catch (RuntimeException | LinkageError disconnected) {
            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.debug("Cannot deliver stopped build notice", disconnected);
        }
    }

    private void send(String key, int removed) {
        Target point = "materials".equals(key) || "recovery".equals(key) || "timeout".equals(key) ? first : at;
        HologramConflictWire.sender.accept(
            player,
            new HologramConflictWire.Notice(
                job.request,
                nonce,
                job.session.dimension,
                marks.size() - turns,
                removed,
                point.x,
                point.y,
                point.z,
                key,
                turns));
    }
}
