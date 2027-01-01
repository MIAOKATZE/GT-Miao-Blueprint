// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.world.World;

import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintSpatialView;
import com.miaokatze.gtmb.util.ServerTaskScheduler;

/** In-process single-player construction. Neither the stored definition nor an execution frame goes on the wire. */
public final class HologramNativeLocalConstruction {

    private static final java.util.Set<Attempt> PENDING = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private HologramNativeLocalConstruction() {}

    static boolean active(EntityPlayerMP player) {
        return HologramConstructionJobs.active(player);
    }

    public enum Phase {
        PREPARING,
        EXECUTING,
        COMPLETE,
        CANCELLED,
        FAILED
    }

    public static final class Result {

        public final Phase phase;
        public final int placed, satisfied, total;
        public final long sequence;
        public final String detail;
        public final boolean controllerRemaining;

        private Result(Phase phase, int placed, int satisfied, int total, long sequence, String detail,
            boolean controllerRemaining) {
            this.phase = phase;
            this.placed = placed;
            this.satisfied = satisfied;
            this.total = total;
            this.sequence = sequence;
            this.detail = detail;
            this.controllerRemaining = controllerRemaining;
        }
    }

    public static final class Attempt {

        public final UUID id;
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private final HologramOperationResult feedback;
        private final long started = System.nanoTime();
        private boolean executionAccepted;
        private volatile Supplier<EntityPlayerMP> feedbackPlayer;
        private volatile boolean admitted;

        boolean admitted() {
            return admitted;
        }

        private volatile Result result = new Result(Phase.PREPARING, 0, 0, 0, 0, "", false);
        private final long intent;
        private com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintDefinition.Lease fileLease;

        private synchronized void release() {
            if (fileLease != null) {
                fileLease.close();
                fileLease = null;
            }
        }

        public Attempt(long intent) {
            this(intent, UUID.randomUUID());
        }

        Attempt(long intent, UUID id) {
            this.intent = intent;
            this.id = id;
            feedback = HologramOperationResult.start("build", id);
        }

        public Result result() {
            return result;
        }

        public boolean cancelled() {
            return cancelled.get();
        }

        public boolean stop() {
            Phase current = result.phase;
            return (current == Phase.PREPARING || current == Phase.EXECUTING) && cancelled.compareAndSet(false, true);
        }

        void finishResult(EntityPlayerMP player, Phase phase, int placed, int satisfied, int total) {
            if (executionAccepted) return;
            feedback.finish(
                player,
                phase == Phase.COMPLETE ? "success" : phase == Phase.CANCELLED ? "cancelled" : "failed",
                placed,
                satisfied,
                0,
                total);
        }

        private void publish(Phase phase, int placed, int satisfied, int total, String detail) {
            publish(phase, placed, satisfied, total, detail, false);
        }

        private void publish(Phase phase, int placed, int satisfied, int total, String detail,
            boolean controllerRemaining) {
            result = new Result(phase, placed, satisfied, total, result.sequence + 1, detail, controllerRemaining);
            if (phase == Phase.COMPLETE || phase == Phase.CANCELLED || phase == Phase.FAILED) {
                PENDING.remove(this);
                release();
                Supplier<EntityPlayerMP> owner = feedbackPlayer;
                if (owner != null) ServerTaskScheduler
                    .scheduleServerTask(() -> finishResult(owner.get(), phase, placed, satisfied, total));
            }
        }
    }

    /** FIFO and retained source refer to one pinned, immutable file revision. */
    public static final class Prepared {

        final NativeBlueprintSpatialView source;
        final BooleanSupplier currentVersion;
        final Map<Long, HologramNativeBlueprintDraft.Execution> targets;
        private final int total;
        final HologramNativeBlueprintDraft draft;

        private Prepared(NativeBlueprintSpatialView source, BooleanSupplier currentVersion,
            Map<Long, HologramNativeBlueprintDraft.Execution> targets, int total, HologramNativeBlueprintDraft draft) {
            this.draft = draft;
            this.source = source;
            this.currentVersion = currentVersion;
            this.targets = targets;
            this.total = total;
        }

        public Prepared bound(BooleanSupplier owner) {
            return new Prepared(source, owner, targets, total, draft);
        }
    }

    /** Authenticated cache pins refer to a server-owned validated native file, never to a client source path. */
    static Prepared preparePinned(HologramNativeBlueprintDraft draft, BooleanSupplier version, BooleanSupplier current)
        throws IOException {
        var source = draft.space();
        var targets = new CollectedTargets(draft);
        for (var usage : source.counts()
            .entrySet()) {
            if (!current.getAsBoolean()) throw new IOException("施工已取消");
            long descriptor = usage.getKey();
            var wrapper = source.wrapper(descriptor);
            var cell = draft.placementShape(descriptor, wrapper);
            if (!draft.includesPlacement(cell, cell.memberships())) continue;
            if (cell.block == null || cell.count != 1) throw new IOException("原生蓝图包含无方块身份或数量不正确的目标");
            targets.add(descriptor, draft.execution(wrapper, cell), usage.getValue());
        }
        return targets.finish()
            .bound(version);
    }

    /** Collect exactly the executable descriptors already used by the verified viewport's material bill. */
    public static final class CollectedTargets {

        private final HologramNativeBlueprintDraft draft;
        private Map<Long, HologramNativeBlueprintDraft.Execution> targets = new LinkedHashMap<>();
        private int total;

        public CollectedTargets(HologramNativeBlueprintDraft draft) throws IOException {
            this.draft = draft;
            if (!draft.revision()
                .source()
                .allowsGeometryMutation()
                || !draft.revision()
                    .isUnchanged())
                throw new IOException("原生蓝图语义不可用于施工");
            var header = draft.header();
            if (header.schema != 2 || header.controllerId != -1
                || header.controllerFacing != null && header.controllerFacing != -1
                || header.controllerType != null && !header.controllerType.isEmpty()
                    && !"area".equals(header.controllerType)
                || meaningful(header.semanticNbt)) throw new IOException("此原生蓝图含当前原生施工不支持的整图规则；未放置或扣料");
            HologramBlueprintProcessing.validateReceipt(header);
        }

        public void collect(long descriptor, HologramNativeBlueprintDraft.Descriptor resolved, int count)
            throws IOException {
            if (!resolved.included) return;
            if (!resolved.execution.defined()) throw new IOException("原生蓝图包含无方块身份或数量不正确的目标");
            add(descriptor, resolved.execution, count);
        }

        private void add(long descriptor, HologramNativeBlueprintDraft.Execution execution, int count) {
            targets.put(descriptor, execution);
            total = Math.addExact(total, count);
        }

        public Prepared finish() throws IOException {
            if (total == 0) throw new IOException("此蓝图没有可施工目标");
            var source = draft.space();
            var header = draft.header();
            if (header.aeIssues != null) for (var issue : header.aeIssues) if ("blocker".equals(issue.severity)) {
                var point = source.atPosition(issue.x, issue.y, issue.z);
                if (point != null && targets.containsKey(point.descriptor))
                    throw new IOException("AE 蓝图仍有未处理的净化问题；请修正对应标记后保存");
            }
            var complete = java.util.Collections.unmodifiableMap(targets);
            targets = null;
            return new Prepared(source, () -> false, complete, total, draft);
        }
    }

    private static boolean meaningful(String value) {
        return value != null && !value.isEmpty();
    }

    public static void submit(Attempt attempt, Prepared prepared, Supplier<EntityPlayerMP> player, String toolId,
        int dimension, int[] anchor, int[] recipe, int reviewedSources, boolean voucher) {
        submit(attempt, prepared, player, toolId, dimension, anchor, recipe, reviewedSources, voucher, new int[0]);
    }

    public static void submit(Attempt attempt, Prepared prepared, Supplier<EntityPlayerMP> player, String toolId,
        int dimension, int[] anchor, int[] recipe, int reviewedSources, boolean voucher, int[] choices) {
        submit(attempt, prepared, player, toolId, dimension, anchor, recipe, reviewedSources, voucher, choices, false);
    }

    public static void submit(Attempt attempt, Prepared prepared, Supplier<EntityPlayerMP> player, String toolId,
        int dimension, int[] anchor, int[] recipe, int reviewedSources, boolean voucher, int[] choices,
        boolean strictPayment) {
        attempt.feedbackPlayer = player;
        if (!HologramSavedBindingChoices.valid(choices)) {
            attempt.publish(Phase.FAILED, 0, 0, prepared.total, "量子终端槽位选择无效");
            return;
        }
        int[] fixedAnchor = anchor.clone(), fixedPose = recipe.clone(), fixedChoices = choices.clone();
        synchronized (attempt) {
            if (attempt.fileLease != null || attempt.result().phase != Phase.PREPARING) return;
            try {
                attempt.fileLease = prepared.source.definition()
                    .retain();
                PENDING.add(attempt);
            } catch (IllegalStateException stale) {
                attempt.publish(Phase.FAILED, 0, 0, prepared.total, "已保存源已释放");
                return;
            }
        }
        ServerTaskScheduler.scheduleServerTask(() -> {
            if (attempt.cancelled.get() || !PENDING.contains(attempt)) {
                attempt.publish(Phase.CANCELLED, 0, 0, prepared.total, "施工已取消");
                return;
            }
            try {
                admit(
                    attempt,
                    prepared,
                    player.get(),
                    toolId,
                    dimension,
                    fixedAnchor,
                    fixedPose,
                    reviewedSources,
                    voucher,
                    fixedChoices,
                    strictPayment);
            } catch (IOException | RuntimeException | LinkageError invalid) {
                attempt.publish(
                    Phase.FAILED,
                    0,
                    0,
                    prepared.total,
                    invalid instanceof IOException ? invalid.getMessage() : "无法开始原生蓝图施工");
            }
        });
    }

    private static void admit(Attempt attempt, Prepared prepared, EntityPlayerMP player, String toolId, int dimension,
        int[] anchor, int[] recipe, int reviewedSources, boolean voucher, int[] bindingSlots, boolean strictPayment)
        throws IOException {
        if (player == null || player.worldObj == null
            || player.worldObj.isRemote
            || player.dimension != dimension
            || player.isDead
            || !player.capabilities.allowEdit
            || player.playerNetServerHandler == null
            || attempt.intent <= 0
            || anchor.length != 3
            || recipe.length > HologramPreviewPose.MAX_RECIPE_LENGTH
            || toolId == null
            || toolId.isEmpty()) throw new IOException("原生施工上下文已变化");
        World world = player.worldObj;
        ItemStack held = player.getHeldItem();
        if (!ItemNekoHologramProjector.isProjector(held) || !toolId.equals(toolId(held)))
            throw new IOException("请手持确认施工时的投影仪");
        if (!HologramWorldFlow.worldPosition(anchor[0], anchor[1], anchor[2], world.getHeight()))
            throw new IOException("施工锚点超出世界边界");
        if (!world.blockExists(anchor[0], anchor[1], anchor[2])) throw new IOException("施工锚点所在区块未加载");
        HologramPreviewPose pose = new HologramPreviewPose();
        for (int axis : recipe) {
            if (axis != 0 && axis != 1) throw new IOException("无效施工方向");
            pose = pose.turn(axis == 1);
        }
        var frame = prepared.source.definition()
            .frame();
        for (long dx : new long[] { frame.minX, frame.minX + frame.sizeX - 1 })
            for (long dy : new long[] { frame.minY, frame.minY + frame.sizeY - 1 })
                for (long dz : new long[] { frame.minZ, frame.minZ + frame.sizeZ - 1 }) {
                    int[] p = pose.apply(
                        boundedOffset(dx, frame.anchorX),
                        boundedOffset(dy, frame.anchorY),
                        boundedOffset(dz, frame.anchorZ));
                    if (!HologramWorldFlow.worldPosition(
                        Math.addExact(anchor[0], p[0]),
                        Math.addExact(anchor[1], p[1]),
                        Math.addExact(anchor[2], p[2]),
                        world.getHeight())) throw new IOException("原生蓝图施工范围超出世界边界");
                }
        var endpoint = HologramWorkspace.captureActionEndpoint(player.playerNetServerHandler);

        final boolean creative = player.capabilities.isCreativeMode;
        var settings = HologramMaterials.read(held);
        var configured = HologramProjectedMainPolicy.captureSaved(settings, creative);
        if (!HologramWorkspace.currentActionEndpoint(endpoint) || configured == null
            || reviewedSources != HologramProjectedMainPolicy.savedPlacementKey(settings, creative))
            throw new IOException("施工权限或材料来源不可用");
        var scope = configured.selectedScope();
        // Creative keeps the selected discount policy while the transaction leaves ordinary stock untouched.
        if (creative) scope.main = scope.containers = scope.me = false;
        var tx = new HologramSession(player, anchor[0], anchor[1], anchor[2], false, 1);
        if (!toolId.equals(toolId(player.getHeldItem())) || !configured.configuredToolMatches(player.getHeldItem()))
            throw new IOException("材料来源或投影仪已变化");
        tx.materialSettings = scope;
        tx.jobVoucherRequested = voucher;
        tx.virtual = tx.virtualPlacement = tx.virtualLocked = true;
        tx.job = 1;
        tx.executionRequestId = attempt.id.toString();
        tx.virtualPreset = prepared.draft.header();
        tx.placementDeidentificationChosen = tx.virtualPreset.deidentificationChosen;
        var stock = new HologramMaterials.Context(player, scope, tx.slot);
        tx.materialContext = stock;
        // The file supplies the prepayment ceiling. Only a completed placement commits its cost.
        if (tx.jobVoucherRequested && !HologramDecorationVoucher.enabled()) throw new IOException("装饰抵用券不可用，未开始施工");
        if (!HologramWorkspace.currentActionEndpoint(endpoint) || attempt.cancelled.get()
            || player.capabilities.isCreativeMode != creative
            || !toolId.equals(toolId(player.getHeldItem()))
            || player.dimension != dimension
            || !configured.configuredToolMatches(player.getHeldItem())) throw new IOException("原生施工上下文已变化");
        if (!prepared.currentVersion.getAsBoolean()) throw new IOException("蓝图已更新，请重新打开材料页");
        if (HologramConstructionAuthority.competingWork(player)) throw new IOException("已有施工或编辑任务");
        var job = HologramConstructionJobs.startPrepared(
            attempt.id,
            attempt.intent,
            new Source(
                attempt,
                prepared,
                endpoint,
                tx,
                configured,
                stock,
                toolId,
                anchor,
                pose,
                recipe,
                bindingSlots,
                creative,
                strictPayment));
        attempt.executionAccepted = true;
        if (job.terminal) return;
        attempt.publish(Phase.PREPARING, 0, 0, prepared.total, "正在核对原生施工目标");
    }

    static HologramNativeConstruction.Prepared resolve(HologramSession tx,
        HologramNativeBlueprintDraft.Execution execution, int[] recipe, int[] bindingSlots) throws IOException {
        var cell = execution.mutableCell();
        Block block = cell.block();
        ItemStack sample = cell.stack();
        if (block == null || sample == null || cell.missing()) throw new IOException(
            "服务端缺少注册的施工材料：" + cell.block
                + " / "
                + cell.item
                + (block == null ? "（无方块）" : sample == null ? "（无物品）" : "（无设备子型）"));
        for (int turn : recipe) {
            boolean vertical = turn == 1;
            if (!cell.tileNbt.isEmpty()
                && HologramBlockTransformLittleTiles.needsNeighbours(block, HologramBlueprintNbt.decode(cell.tileNbt)))
                throw new IOException("该原生组合方块的跨坐标旋转尚未核对，请保存为目标方向后施工");
            HologramBlockTransforms.turn(cell, vertical, null, true);
            cell.facing = HologramVirtualTransform.front(cell.facing, vertical);
        }
        var tile = HologramExecutionEligibility.payload(cell.tileNbt);
        var item = HologramExecutionEligibility.payload(cell.itemNbt);
        if (HologramDeidentification.level(tx.virtualPreset) == 0
            && (HologramCellPolicy.foreignBlueprintPayloadOwner(tx, block, tile)
                || HologramCellPolicy.foreignBlueprintPayloadOwner(tx, block, item)))
            throw new IOException("0 级蓝图包含其他玩家所有权；请先完成去标识");
        if (HologramAeBlueprint.supports(block, tile)
            && HologramAeBlueprint.analyze(block, cell.metadata, tile).blocking)
            throw new IOException("AE 附件存在未处理的净化问题");
        int group = HologramSavedBindingChoices.requiredGroup(tile);
        if (group != 0 && !tx.networkBindings.holds("q" + group)) {
            int slot = HologramSavedBindingChoices.slot(bindingSlots, group);
            if (slot >= 0) tx.networkBindings.select(tx.player, "q" + group, slot); // authentic server inventory,
                                                                                    // world, authority.
        }
        HologramNetworkBindings.validate(tile, tx.player, tx.networkBindings);
        if (HologramNativePlacement.supported(block, tile)) {
            ItemStack exact = HologramNativePlacement.sample(block, cell.metadata, tile);
            if (exact != null) sample = exact;
        }
        boolean aliasedItem = HologramLittleTilesMaterialAliases.applyItem(block, item);
        if (item != null) sample.setTagCompound(HologramBlueprintNbt.nativePayload(item));
        return HologramNativeConstruction.saved(
            tx,
            block,
            cell.metadata,
            sample,
            cell.facing,
            HologramBlueprintNbt.nativePlacementSource(block, tile),
            aliasedItem ? HologramBlueprintNbt.nativePlacementSource(null, item) : item,
            HologramNativeConstruction.geometry(sample, cell.facing, tile));
    }

    private static int boundedOffset(long coordinate, int origin) throws IOException {
        long offset = coordinate - origin;
        if (offset <= Integer.MIN_VALUE || offset > Integer.MAX_VALUE) throw new IOException("原生蓝图超出此施工方式的坐标范围");
        return (int) offset;
    }

    private static String toolId(ItemStack item) {
        return item == null || !item.hasTagCompound() ? ""
            : item.getTagCompound()
                .getString(HologramSessionKeys.TOOL_ID);
    }

    static boolean controllerOriginAllowed(EntityPlayerMP player, World world, int x, int y, int z, ItemStack sample) {
        return player != null && world != null
            && world.blockExists(x, y, z)
            && world.canMineBlock(player, x, y, z)
            && (sample == null || player.canPlayerEdit(x, y, z, 1, sample.copy()));
    }

    /** Compatibility test driver; production drives the common queue exactly once per server tick. */
    static void tick(long deadline) {
        HologramConstructionJobs.tick(deadline);
    }

    public static void stopServer() {
        HologramPrepaidMaterials.stopDeferred();
        HologramConstructionJobs.stopAll("世界已关闭");
        for (Attempt pending : PENDING) {
            pending.stop();
            pending.release();
        }
        PENDING.clear();
        HologramPrivateNativeServer.stopLive();
        HologramPrepaidMaterials.retryUnsaved();
    }

    static String refusal(String status, String fallback) {
        if (status == null) return fallback;
        return switch (status) {
            case "施工凭据已变化或目标未加载。", "目标位置未加载或超出世界边界，已跳过。", "建造目标被占用，未修改原方块。", "当前无权修改目标，或世界正在恢复。", "目标位置不满足原生放置条件。", "权限检查后施工凭据或材料已变化。", "封存设备必须提供完整原件，本格未施工。", "装饰抵用券不足，本格未施工。", "所选材料来源不足，本格未施工。", "装饰材料不足，本格未施工。", "覆盖板材料不足，本格未施工。", "设备资产材料不足，本格未施工。", "设备源质不足，本格未施工。", "付款期间施工条件已变化。", "原生放置未提供世界变更凭据。", "原生放置后的身份、朝向或配置与目标不符。", "原生碰撞检查拒绝施工。", "原生物品拒绝放置。", "该原生目标没有可用的物品放置接口。", "领地或模组保护取消放置，本格已还原。", "保护事件后施工权限或付款库存已变化。" -> status;
            default -> fallback;
        };
    }

    private static final class Source implements HologramConstructionJobs.Source {

        final Attempt attempt;
        final Prepared prepared;
        final HologramWorkspace.ActionEndpoint endpoint;
        final HologramSession tx;
        final HologramProjectedMainPolicy.Snapshot configured;
        final HologramMaterials.Context stock;
        final String toolId;
        final int[] anchor, recipe, bindingSlots;
        final HologramPreviewPose pose;
        NativeBlueprintSpatialView.Cursor cursor;
        NativeBlueprintSpatialView.Cursor demandCursor;
        final int frameX, frameY, frameZ;
        final int[] rotated = new int[3];
        final Map<Long, HologramNativeConstruction.Prepared> samples = new HashMap<>();
        final java.util.Set<Long> controllers = new java.util.HashSet<>();
        final Iterator<Map.Entry<Long, HologramNativeBlueprintDraft.Execution>> unresolved;
        final EntityPlayerMP player;
        final boolean creative, strictPayment;
        final long voucherRulesRevision;
        boolean demandPrepared, ready, controllersChecked;
        private it.unimi.dsi.fastutil.longs.LongSet reviewedAssets;
        ItemStack controllerSample;
        final HologramPrepaidMaterials.Demand prepaidDemand = new HologramPrepaidMaterials.Demand();

        Source(Attempt attempt, Prepared prepared, HologramWorkspace.ActionEndpoint endpoint, HologramSession tx,
            HologramProjectedMainPolicy.Snapshot configured, HologramMaterials.Context stock, String toolId,
            int[] anchor, HologramPreviewPose pose, int[] recipe, int[] bindingSlots, boolean creative,
            boolean strictPayment) {
            this.attempt = attempt;
            this.prepared = prepared;
            this.endpoint = endpoint;
            this.tx = tx;
            this.configured = configured;
            this.stock = stock;
            this.toolId = toolId;
            this.anchor = anchor;
            this.pose = pose;
            this.recipe = recipe;
            this.bindingSlots = bindingSlots;
            this.creative = creative;
            this.strictPayment = strictPayment;
            voucherRulesRevision = tx.jobVoucherRequested ? DecorationVoucherConfig.revision() : 0;
            player = endpoint.player;
            unresolved = prepared.targets.entrySet()
                .iterator();
            cursor = prepared.source.cursor();
            var frame = prepared.source.definition()
                .frame();
            frameX = frame.anchorX;
            frameY = frame.anchorY;
            frameZ = frame.anchorZ;
        }

        public HologramSession session() {
            return tx;
        }

        public com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation operation() {
            return com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation.BUILD;
        }

        public long startedAt() {
            return attempt.started;
        }

        public long total() {
            return prepared.total;
        }

        public boolean current() {
            if (attempt.cancelled.get() || !HologramWorkspace.currentActionEndpoint(endpoint)) return false;
            ItemStack bound = player.inventory.getStackInSlot(tx.slot);
            return !attempt.cancelled.get() && !player.isDead
                && player.capabilities.allowEdit
                && player.capabilities.isCreativeMode == creative
                && (!tx.jobVoucherRequested || HologramDecorationVoucher.enabled()
                    && voucherRulesRevision == DecorationVoucherConfig.revision())
                && bound == tx.boundTool
                && bound != null
                && bound.getItem() == tx.tool
                && toolId.equals(toolId(bound))
                && configured.configuredToolMatches(bound);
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
            return strictPayment;
        }

        public boolean prepare(long deadline) throws IOException {
            while (unresolved.hasNext() && System.nanoTime() < deadline) {
                if (!current()) throw new IOException("施工上下文已变化。");
                var row = unresolved.next();
                var target = resolve(tx, row.getValue(), recipe, bindingSlots);
                samples.put(row.getKey(), target);
                if (row.getValue()
                    .controller()) {
                    controllers.add(row.getKey());
                    if (controllerSample == null && target.sample != null) controllerSample = target.sample.copy();
                }
            }
            if (unresolved.hasNext()) return false;
            if (!controllersChecked && !controllers.isEmpty()) {
                var scan = prepared.source.cursor();
                World world = player.worldObj;
                int neededControllers = 0;
                while (scan.hasNext()) {
                    scan.advance();
                    long desc = scan.descriptor();
                    if (!controllers.contains(desc)) continue;
                    var target = samples.get(desc);
                    if (target == null) continue;
                    position(scan.x(), scan.y(), scan.z());
                    int cx = rotated[0], cy = rotated[1], cz = rotated[2];
                    if (!world.blockExists(cx, cy, cz)) throw new IOException("控制器所在区块未加载。");
                    if (HologramNativeConstruction.matches(tx, target, cx, cy, cz)) continue;
                    if (world.getBlock(cx, cy, cz) != net.minecraft.init.Blocks.air
                        || world.getTileEntity(cx, cy, cz) != null) {
                        if (HologramConflictWire.sender == null) throw new IOException("控制器位置已被占用，本次施工已停止。");
                        // Occupied cells are authorized by the conflict review. An in-place turn needs no spare.
                        if (HologramNativeConstruction.synchronizable(tx, target, cx, cy, cz)) continue;
                    } else if (!controllerOriginAllowed(player, world, cx, cy, cz, target.sample))
                        throw new IOException("控制器位置无放置权限，本次施工已停止。");
                    neededControllers++;
                }
                if (!creative && neededControllers > 0
                    && controllerSample != null
                    && stock.countLong(controllerSample, neededControllers) < neededControllers)
                    throw new IOException("缺少选定的控制器，请补充后再放置。");
                controllersChecked = true;
            }
            if (!demandPrepared && !creative) {
                if (demandCursor == null) demandCursor = prepared.source.cursor();
                while (demandCursor.hasNext() && System.nanoTime() < deadline) {
                    if (!current()) throw new IOException("施工上下文已变化。");
                    int count = demandCursor.advanceSpan();
                    var target = samples.get(demandCursor.descriptor());
                    prepaidDemand.add(tx, target, count);
                    if (target != null) for (var cost : target.assets.entrySet()) tx.pendingAssetBudget
                        .merge(cost.getKey(), Math.multiplyExact(cost.getValue(), count), Math::addExact);
                }
                if (demandCursor.hasNext()) return false;
                demandCursor = null;
                demandPrepared = true;
            }
            if (!prepared.currentVersion.getAsBoolean()) throw new IOException("蓝图已更新，请重新打开材料页");
            if (!ready) {
                ready = true;
                attempt.admitted = true;
                attempt.publish(Phase.EXECUTING, 0, 0, prepared.total, "开始原生蓝图施工");
            }
            return true;
        }

        @Override
        public boolean rewindBuildTargets() throws IOException {
            if (!prepared.currentVersion.getAsBoolean()) throw new IOException("蓝图已更新，请重新打开材料页");
            cursor = prepared.source.cursor();
            return true;
        }

        public boolean exhausted() {
            return !cursor.hasNext();
        }

        public HologramConstructionJobs.Target next(long deadline) throws IOException {
            while (cursor.hasNext() && System.nanoTime() < deadline) {
                cursor.advance();
                var target = samples.get(cursor.descriptor());
                if (target == null) continue;
                position(cursor.x(), cursor.y(), cursor.z());
                return new HologramConstructionJobs.Target(
                    rotated[0],
                    rotated[1],
                    rotated[2],
                    target,
                    false,
                    controllers.contains(cursor.descriptor()));
            }
            return null;
        }

        private void position(int x, int y, int z) {
            pose.apply(
                Math.subtractExact(x, frameX),
                Math.subtractExact(y, frameY),
                Math.subtractExact(z, frameZ),
                rotated);
            for (int axis = 0; axis < 3; axis++) rotated[axis] = Math.addExact(anchor[axis], rotated[axis]);
        }

        public void before(HologramConstructionJobs.Target cell) throws IOException {
            // Already satisfied cells need no voucher. A requested voucher is mandatory at the first cell that uses it.
            if (!creative && !tx.jobVoucherConsumed
                && HologramNativeConstruction.usesVoucher(tx, cell.prepared)
                && HologramDecorationVoucher.available(player) == 0
                && !HologramNativeConstruction.matches(tx, cell.prepared, cell.x, cell.y, cell.z))
                throw new IOException("装饰抵用券不足，本格未施工。");
        }

        @Override
        public void reviewedAssets(it.unimi.dsi.fastutil.longs.LongSet positions) {
            reviewedAssets = positions;
        }

        public void retired(HologramConstructionJobs.Target cell) {
            if (creative || cell.prepared.assets.isEmpty()) return;
            if (reviewedAssets != null
                && !reviewedAssets.remove(com.gtnewhorizon.gtnhlib.util.CoordinatePacker.pack(cell.x, cell.y, cell.z)))
                return;
            for (var cost : cell.prepared.assets.entrySet()) {
                long remaining = tx.pendingAssetBudget.getOrDefault(cost.getKey(), 0L) - cost.getValue();
                if (remaining <= 0) tx.pendingAssetBudget.remove(cost.getKey());
                else tx.pendingAssetBudget.put(cost.getKey(), remaining);
            }
            stock.assetsCommitted(cell.prepared.assets);
        }

        public void progress(HologramConstructionJobs.Job job) {
            attempt.publish(
                ready ? Phase.EXECUTING : Phase.PREPARING,
                (int) job.completed,
                (int) job.satisfied,
                prepared.total,
                "原生蓝图施工中");
        }

        public void finished(HologramConstructionJobs.Job job) {
            // The generic partial-result line is misleading if no block was accepted. Only relay known
            // stock refusals, never raw mod exceptions or the contents of a private blueprint.
            String detail = job.reason;
            if (job.end == HologramConstructionJobs.End.PARTIAL && job.completed == 0
                && job.satisfied == 0
                && job.blocked > 0) detail = refusal(tx.status, detail);
            boolean remaining = false;
            if (job.end == HologramConstructionJobs.End.COMPLETE && controllerSample != null) {
                remaining = creative || HologramWorkspace.currentActionEndpoint(endpoint) && !player.isDead
                    && new HologramMaterials.Context(player, tx.materialSettings, tx.slot)
                        .countLong(controllerSample, 1) == 1;
            }
            attempt.publish(
                job.end == HologramConstructionJobs.End.COMPLETE ? Phase.COMPLETE
                    : job.end == HologramConstructionJobs.End.CANCELLED ? Phase.CANCELLED : Phase.FAILED,
                (int) job.completed,
                (int) job.satisfied,
                prepared.total,
                detail,
                remaining);
        }
    }
}
