// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;

import gregtech.api.GregTechAPI;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.common.blocks.ItemMachines;

/** The server owns a detached declaration. Only an explicitly submitted placement acquires world coordinates. */
final class HologramCarriedDraft {

    private final HologramCarriedController descriptor;
    private HologramLocalControllerCapture declaration, editing;
    private NBTTagCompound compact, settings, nextSettings;
    private HologramSnapshotPalette.CompactSource model;
    private final java.util.Map<Integer, NBTTagCompound> changedRows = new java.util.HashMap<>();
    private NBTTagCompound revisedWire;
    private long revision, intent;
    private Review review;
    private boolean quick;

    HologramCarriedDraft(HologramSession s, HologramLocalControllerCapture capture,
        HologramControllerTarget.Projection display) throws IOException {
        descriptor = new HologramCarriedController.Resolver().resolve(s.selectionController);
        if (descriptor == null) throw new IOException("请重新选择控制器。");
        settings = HologramLocalControllerCapture.toolSettings(s.boundTool);
        adopt(s, capture, display);
        s.workspaceTab = "structure";
        s.openPurpose = "carriedStructure";
        s.status = "";
    }

    private void adopt(HologramSession s, HologramLocalControllerCapture capture,
        HologramControllerTarget.Projection display) throws IOException {
        var anchor = capture.carriedAnchor();
        var metadata = display.metadata();
        if (anchor == null || anchor.dx() != 0
            || anchor.dy() != 0
            || anchor.dz() != 0
            || anchor.targetBlock() != descriptor.block()
            || anchor.targetStack() == null
            || anchor.targetStack()
                .getItem() != s.selectionController.getItem()
            || descriptor.metaTileId() >= 0 && !anchor.targetStack()
                .isItemEqual(s.selectionController)
            || metadata.getBoolean("nativeTargetReady") && !metadata.getBoolean("nativeExecutionSupported"))
            throw new IOException("该控制器没有完整的可施工结构。");
        HologramPresets.validateMaterialVariant(descriptor.block(), anchor.wantMeta(), s.selectionController);
        var next = capture.takeCompactTarget(display, HologramStockNativeWire.Operation.BUILD);
        var rows = HologramSnapshotPalette.compactSource(next);
        if (rows.size() < 2) throw new IOException("该控制器没有声明结构方块。");
        if (declaration != null) declaration.close();
        declaration = capture;
        compact = next;
        model = rows;
        changedRows.clear();
        revisedWire = null;
        s.x = compact.getInteger("x");
        s.y = compact.getInteger("y");
        s.z = compact.getInteger("z");
        if (nextSettings != null) settings = nextSettings;
        s.selectionSourceProof = capture.detachedProof();
        s.main = settings.getInteger("main");
        s.mainExplicit = settings.getBoolean("mainExplicit");
        s.channels = settings.getCompoundTag("channels");
        s.hatchTier = settings.getInteger("hatchTier");
        s.hatchDowngrade = settings.getBoolean("hatchDowngrade");
        s.facing = metadata.getInteger("facing");
        s.planRevision++;
        revision++;
    }

    void writeState(HologramSession s, NBTTagCompound state) {
        state.setLong("controllerEditRevision", revision);
        state.setLong("controllerIntentId", intent);
        state.setBoolean("controllerSelectionEditing", !s.virtualPlacement);
        state.setBoolean("controllerSelectionPlacement", true);
        state.setBoolean("virtual", s.virtual);
        state.setBoolean("virtualPlacement", s.virtualPlacement);
        state.setBoolean("virtualLocked", s.virtualLocked);
        state.setBoolean("carriedPreparing", busy());
        state.setBoolean("controllerQuickPending", quick);
        if (quick) {
            state.setBoolean("open", false);
            state.setString("openPurpose", "");
            state.setBoolean("blueprintAwaitingConfirmation", false);
        }
        if (state.getBoolean("workspaceUiOnly")) {
            state.setBoolean("workspaceHasCapture", true);
            state.setBoolean("snapshotPending", false);
        }
        state.setBoolean("presetActive", settings.getBoolean("presetActive"));
        if (settings.hasKey("hatchProfile", 10)) state.setTag(
            "hatchProfile",
            settings.getTag("hatchProfile")
                .copy());
        state.setTag("hatches", settings.getTagList("nativeHatchChoices", 10));
        state.setString("editorWorkspace", "projection");
        state.setString("title", compact.getString("title"));
        state.setBoolean("target", true);
        state.setBoolean("supported", true);
    }

    private NBTTagCompound row(int index) {
        return changedRows.getOrDefault(index, model.descriptor(index));
    }

    /** Reconnection/full resync can ask for the whole model after receiving sparse editor updates. */
    private NBTTagCompound currentWire() {
        if (changedRows.isEmpty()) return compact;
        if (revisedWire == null) {
            var header = HologramSnapshotPalette.rebindPackedMetadata(compact);
            for (String key : new String[] { HologramSnapshotPalette.VERSION_KEY, HologramSnapshotPalette.PALETTE_KEY,
                HologramSnapshotPalette.POSITIONS_KEY, HologramSnapshotPalette.REFERENCES_KEY }) header.removeTag(key);
            var builder = new HologramSnapshotPalette.CompactBuilder(header, model.size());
            var palette = new java.util.HashMap<NBTTagCompound, Integer>();
            for (int i = 0; i < model.size(); i++) {
                int descriptor = palette.computeIfAbsent(row(i), builder::addDescriptor);
                builder.add(model.dx(i), model.dy(i), model.dz(i), descriptor);
            }
            revisedWire = builder.finish();
        }
        return revisedWire;
    }

    void publish(HologramSession s) {
        var ticket = HologramNetwork.reserveOwnedState(s);
        if (ticket == null) return;
        var state = HologramSnapshotPalette.rebindPackedMetadata(currentWire());
        var header = HologramSnapshots.basicState(s);
        for (Object raw : header.func_150296_c()) {
            String key = (String) raw;
            if (!"capabilities".equals(key)) state.setTag(key, header.getTag(key));
        }
        state.setString("openPurpose", "carriedStructure");
        state.setString("workspaceTab", "structure");
        state.setBoolean("localStandardController", false);
        state.setBoolean("structureProjection", false);
        state.setBoolean("nativeTargetSnapshot", false);
        state.setInteger("cellCount", model.size());
        writeState(s, state);
        long selectedRevision = revision;
        HologramNetwork.completeOwnedState(
            ticket,
            state,
            () -> !s.cancelled && selectedRevision == revision && HologramWorkspace.find(s.player.getUniqueID()) == s,
            () -> HologramControllerSelection.published(s, ticket.sequence()));
    }

    boolean failQuick(HologramSession s, String reason) {
        if (!quick) return false;
        s.status = reason;
        edit(s);
        return true;
    }

    boolean quickPending() {
        return quick;
    }

    boolean busy() {
        return review != null || editing != null;
    }

    private void requireStock(HologramSession s) throws IOException {
        var options = s.materialSettings;
        if (!HologramSessionPolicy.valid(s) || s.player.getHeldItem() != s.boundTool
            || !HologramControllerSelection.declarationCurrent(s)
            || !HologramMaterials.matchesSettings(
                s.boundTool,
                options.main,
                options.containers,
                options.me,
                options.priority,
                options.recoveryDestination))
            throw new IOException("投影仪或材料来源已更改，请重新选择控制器。");
        if (!s.player.capabilities.isCreativeMode
            && new HologramMaterials.Context(s.player, options, s.slot).countLong(s.selectionController, 1) != 1)
            throw new IOException("缺少选定的控制器，请补充后再放置。");
    }

    boolean action(HologramSession s, NBTTagCompound action, String op) {
        if (quick && !"cancelBlueprintPlacement".equals(op)) return true;
        if ("quickControllerPlacement".equals(op) && action.hasKey("intentId", 4)
            && action.getLong("intentId") <= intent) return true;
        switch (op) {
            case "prepareControllerPlacement", "reviewControllerPlacement", "quickControllerPlacement", "configureCarriedController", "carriedCellOffers", "cancelBlueprintPlacement" -> {}
            default -> {
                return false;
            }
        }
        if (s.job == 1 || s.job == 2 || !HologramSessionPolicy.valid(s)) return true;
        try {
            if (!action.hasKey("planRevision", 4) || action.getLong("planRevision") != s.planRevision
                || action.hasKey("controllerEditRevision") && action.getLong("controllerEditRevision") != revision)
                throw new IOException("结构设置已更新，请重试。");
            if ("cancelBlueprintPlacement".equals(op)) {
                if (s.virtualPlacement) edit(s);
                return true;
            }
            if (busy()) throw new IOException("正在准备结构，请稍候。");
            if ("reviewControllerPlacement".equals(op) || "quickControllerPlacement".equals(op)) {
                if (!s.virtualPlacement || s.virtualLocked
                    || !action.hasKey("intentId", 4)
                    || action.getLong("intentId") <= intent) return true;
                if (!action.hasKey("controllerEditRevision", 4)) throw new IOException("请重新准备放置。");
                intent = action.getLong("intentId");
                quick = "quickControllerPlacement".equals(op);
                requireStock(s);
                review = new Review(s, action);
                s.virtualLocked = true;
                s.placementValidating = true;
                s.status = "正在核对材料和放置位置。";
                HologramSnapshots.sendUi(s);
                return true;
            }
            if (s.virtualPlacement) return true;
            requireStock(s);
            if ("carriedCellOffers".equals(op)) offers(s, action.getInteger("selected"));
            else if ("configureCarriedController".equals(op)) configure(s, action);
            else {
                s.virtual = s.virtualPlacement = true;
                s.placementReviewNonce++;
                s.planRevision++;
                s.openPurpose = "";
                HologramProjectorWorkflow.libraryCloseUi(s);
                s.status = "";
                HologramSnapshots.sendUi(s);
            }
        } catch (IOException | RuntimeException bad) {
            s.status = bad.getMessage();
            if (quick) edit(s);
            else HologramSnapshots.sendUi(s);
        }
        return true;
    }

    private void offers(HologramSession s, int i) throws IOException {
        if (i < 0 || i >= model.size()) return;
        var row = row(i);
        var result = new NBTTagCompound();
        if (!row.getBoolean("anchor")) {
            var options = compact.getBoolean("nativeTargetReady") ? declaration.selectedPreparedOffers(
                model.dx(i),
                model.dy(i),
                model.dz(i),
                ItemStack.loadItemStackFromNBT(row.getCompoundTag("targetStack"))) : declaration.selectedOffers(i);
            if (options != null) options.writeTo(result);
        }
        var reply = new NBTTagCompound();
        reply.setInteger(HologramControllerSelection.MARKER, 1);
        reply.setLong("id", s.selectionRequestId);
        reply.setLong("catalogId", s.selectionCatalogId);
        reply.setString("session", s.id);
        reply.setInteger("selectedIndex", i);
        reply.setLong("controllerEditRevision", revision);
        reply.setTag("carriedCellOffers", result);
        HologramNetwork
            .sendPresetQuote(HologramWorkspace.captureActionEndpoint(s.player.playerNetServerHandler), reply);
    }

    private void configure(HologramSession s, NBTTagCompound action) throws IOException {
        var candidate = (NBTTagCompound) settings.copy();
        for (String key : new String[] {
            "main", "mainExplicit", "channels", "presetActive", "hatchTier", "hatchDowngrade", "hatchProfile" })
            if (action.hasKey(key)) candidate.setTag(
                key,
                action.getTag(key)
                    .copy());
        if (action.hasKey("hatches")) candidate.setTag(
            "nativeHatchChoices",
            action.getTag("hatches")
                .copy());
        for (String key : new String[] { "mainExplicit", "presetActive", "hatchDowngrade" }) if (candidate.hasKey(key)
            && (!candidate.hasKey(key, 1) || candidate.getByte(key) < 0 || candidate.getByte(key) > 1))
            throw new IOException("请重新选择仓室设置。");
        if (candidate.hasKey("hatchProfile")
            && (!candidate.hasKey("hatchProfile", 10) || candidate.getCompoundTag("hatchProfile")
                .toString()
                .length() > 65536))
            throw new IOException("仓室预设过大，请减少预设内的仓室。");
        if (!HologramLocalControllerCapture.validSettings(candidate) || !candidate.hasKey("channels", 10)
            || candidate.getInteger("hatchTier") < 0
            || candidate.getInteger("hatchTier") >= gregtech.api.enums.GTValues.VN.length
            || candidate.hasKey("nativeHatchChoices") && !candidate.hasKey("nativeHatchChoices", 9))
            throw new IOException("请检查信道和仓室等级。");
        if (candidate.hasKey("nativeHatchChoices", 9)) {
            var supplied = (NBTTagList) candidate.getTag("nativeHatchChoices");
            if (supplied.tagCount() != 0 && supplied.func_150303_d() != 10) throw new IOException("请重新选择仓室。");
        }
        var choices = candidate.getTagList("nativeHatchChoices", 10);
        var hatches = new ArrayList<HologramStockNativeWire.HatchChoice>();
        if (choices.tagCount() > HologramStockNativeWire.MAX_EXPLICIT_CHOICES) throw new IOException("手选仓室过多。");
        for (int i = 0; i < choices.tagCount(); i++) {
            var row = choices.getCompoundTagAt(i);
            if (row.func_150296_c()
                .size() != 5) throw new IOException("请重新选择仓室。");
            for (String key : new String[] { "x", "y", "z", "id", "facing" })
                if (!row.hasKey(key, 3)) throw new IOException("请重新选择仓室和朝向。");
            hatches.add(
                new HologramStockNativeWire.HatchChoice(
                    row.getInteger("x"),
                    row.getInteger("y"),
                    row.getInteger("z"),
                    row.getInteger("id"),
                    row.getInteger("facing")));
        }
        if (!hatches.isEmpty() && (!compact.getBoolean("nativeTargetReady") || !new HologramStockNativeWire.Projection(
            descriptor.metaTileId(),
            HologramStockNativeWire.Operation.BUILD,
            java.util.Collections.emptyMap(),
            hatches,
            0,
            revision).valid())) throw new IOException("请在可用的仓位选择仓室。");
        for (var choice : hatches) {
            var sample = new ItemStack(GregTechAPI.sBlockMachines, 1, choice.id());
            if (!declaration.acceptsHatchChoice(-1, choice.dx(), choice.dy(), choice.dz(), sample))
                throw new IOException("这个位置不能放所选仓室，请从候选列表重新选择。");
            var offered = declaration.selectedPreparedOffers(choice.dx(), choice.dy(), choice.dz(), sample);
            if (offered == null || !offered.allowsRememberedHatch(choice.id(), choice.facing()))
                throw new IOException("请为所选仓室选择可用的朝向。");
        }
        if (candidate.equals(settings)) {
            HologramSnapshots.sendUi(s);
            return;
        }
        if (declaration.canReviseNativePreset() && candidate.getInteger("main") == settings.getInteger("main")
            && candidate.getCompoundTag("channels")
                .equals(settings.getCompoundTag("channels"))) {
            applyHatches(s, candidate);
            return;
        }
        editing = descriptor.open(s.selectionController, candidate, ExtendedFacing.of(ForgeDirection.NORTH));
        editing.publishCarriedTarget(revision + 1);
        nextSettings = candidate;
        HologramSnapshots.sendUi(s);
    }

    private void applyHatches(HologramSession s, NBTTagCompound candidate) throws IOException {
        var patch = declaration.reviseNativePreset(candidate);
        settings = candidate;
        s.hatchTier = settings.getInteger("hatchTier");
        s.hatchDowngrade = settings.getBoolean("hatchDowngrade");
        s.mainExplicit = settings.getBoolean("mainExplicit");
        var rows = patch.getTagList("cells", 10);
        for (int i = 0; i < rows.tagCount(); i++) {
            var updated = rows.getCompoundTagAt(i);
            int index = updated.getInteger("index");
            var value = (NBTTagCompound) updated.copy();
            for (String key : new String[] { "index", "x", "y", "z", "dx", "dy", "dz" }) value.removeTag(key);
            if (value.equals(model.descriptor(index))) changedRows.remove(index);
            else changedRows.put(index, value);
        }
        compact = HologramSnapshotPalette.rebindPackedMetadata(compact);
        compact.setString("presetReason", patch.getString("presetReason"));
        compact.setTag(
            HologramNativeMaterialDelta.SNAPSHOT_KEY,
            declaration.executionDemand()
                .forOperation(HologramStockNativeWire.Operation.BUILD)
                .toTag());
        revisedWire = null;
        revision++;
        patch.setLong("baseRevision", s.planRevision++);
        var metadata = HologramSnapshots.basicState(s);
        for (Object raw : metadata.func_150296_c()) {
            String key = (String) raw;
            if (!"capabilities".equals(key) && !"presetReason".equals(key)) patch.setTag(key, metadata.getTag(key));
        }
        patch.setInteger("cellCount", model.size());
        patch.setBoolean("partial", true);
        patch.setString("snapshotKind", "cellDelta");
        patch
            .setTag(HologramNativeMaterialDelta.SNAPSHOT_KEY, compact.getTag(HologramNativeMaterialDelta.SNAPSHOT_KEY));
        writeState(s, patch);
        var ticket = HologramNetwork.reserveOwnedState(s);
        if (ticket != null) HologramNetwork.completeOwnedState(ticket, patch, () -> !s.cancelled, () -> {});
    }

    boolean advance(HologramSession s) {
        try {
            if (quick
                && (!HologramSessionPolicy.valid(s) || !s.player.capabilities.allowEdit || !s.localPlanError.isEmpty()))
                throw new IOException(s.localPlanError.isEmpty() ? "投影仪或施工权限已更改，请重新准备放置。" : s.localPlanError);
            if (!busy()) return false;
            if (!HologramSessionPolicy.valid(s) || !HologramControllerSelection.declarationCurrent(s))
                throw new IOException("投影仪或控制器已更改，请重新选择。");
            long budget = Math.max(1, HologramWorkBudget.remainingNanos(HologramWorkBudget.SLICE_NANOS));
            if (editing != null) {
                var display = editing.stepTarget(8192, budget);
                if (display == null) return true;
                requireStock(s);
                adopt(s, editing, display);
                editing = null;
                nextSettings = null;
                s.status = "";
                publish(s);
            } else if (review.advance(s, System.nanoTime() + budget)) {
                review = null;
                requireStock(s);
                if (!HologramControllerSelection.controllerReady(s)) throw new IOException(s.status);
                if (!HologramProjectorWorkflow.openPlacementReview(s, s.player) || !s.blueprintAwaitingConfirmation)
                    throw new IOException("当前不能施工，请重新准备放置。");
                if (quick && s.placementReviewIssued && HologramMaterialQuote.cached(s)) finishQuick(s);
            }
        } catch (IOException | RuntimeException | LinkageError bad) {
            if (editing != null) editing.close();
            editing = null;
            nextSettings = null;
            s.status = bad.getMessage() == null ? "结构核对失败，请重新选择。" : bad.getMessage();
            if (s.virtualPlacement) edit(s);
            else HologramSnapshots.sendUi(s);
        }
        return true;
    }

    /** Uses only the server's completed world differential and material quote for this intent. */
    boolean finishQuick(HologramSession s) {
        if (!quick) return false;
        try {
            requireStock(s);
            if (!s.player.capabilities.allowEdit || !s.virtualLocked
                || !s.placementReviewIssued
                || !HologramMaterialQuote.cached(s)) throw new IOException("施工条件已更改，请重新准备放置。");
            s.jobVoucherRequested = !s.player.capabilities.isCreativeMode && HologramMaterialAccess.voucherSupported(s)
                && HologramDecorationVoucher.enabled()
                && s.materialQuoteCache.eligibleDemand > 0
                && HologramDecorationVoucher.available(s.player) > 0;
            HologramMaterialQuote.project(s);
            var approval = new NBTTagCompound();
            approval.setString("session", s.id);
            approval.setLong("planRevision", s.planRevision);
            approval.setLong("placementReviewNonce", s.placementReviewNonce);
            approval.setBoolean("useDecorationVoucher", s.jobVoucherRequested);
            HologramMaterialWorkflow.validateConfirmation(s, approval);
            HologramBuildPreparation.reviewedBuild(s, approval);
            if (s.job != 1) throw new IOException(s.status);
            s.blueprintAwaitingConfirmation = s.placementReviewIssued = s.open = false;
            s.openPurpose = "";
            quick = false;
            HologramSnapshots.sendUi(s);
        } catch (IOException | RuntimeException bad) {
            s.status = bad.getMessage();
            edit(s);
        }
        return true;
    }

    /** Slice preparation can outlive the inventory connection used for the quote. Recount before the first write. */
    void recheckQuickPayment(HologramSession s) throws IOException {
        requireStock(s);
        s.materialContext = new HologramMaterials.Context(s.player, s.materialSettings, s.slot);
        if (s.jobVoucherRequested && HologramDecorationVoucher.available(s.player) == 0) s.jobVoucherRequested = false;
        HologramMaterialQuote.recheck(s);
        if (s.planMissing > 0) throw new IOException("施工材料不足，请补齐后重新放置。");
    }

    void edit(HologramSession s) {
        quick = false;
        review = null;
        HologramDeferredPlanRefresh.cancel(s);
        HologramSnapshotPreparation.cancel(s);
        s.virtual = s.virtualPlacement = s.virtualLocked = false;
        s.capture = null;
        s.virtualPreset = null;
        s.blueprintAwaitingConfirmation = s.placementReviewIssued = s.forcePlacementReady = s.placementValidating = false;
        s.materialQuote = new NBTTagCompound();
        s.materialQuoteCache = null;
        s.materialContext = null;
        s.placementReviewNonce++;
        s.planRevision++;
        s.ae.invalidateReviews();
        s.job = 0;
        s.jobVoucherRequested = s.jobVoucherConsumed = s.controllerVoucherApproved = false;
        s.planTargets.clear();
        s.planFacings.clear();
        HologramResourcePlanner.clearAuthoringQuotes(s);
        s.pins.clear();
        s.coordinatePins.clear();
        s.facingPins.clear();
        s.cellIndices.clear();
        s.indexedCapture = null;
        s.localEdits.invalidate();
        HologramSession.clearPending(s);
        s.facing = compact.getInteger("facing");
        s.x = compact.getInteger("x");
        s.y = compact.getInteger("y");
        s.z = compact.getInteger("z");
        s.open = true;
        s.openPurpose = "carriedStructure";
        s.workspaceTab = "structure";
        HologramSnapshots.sendUi(s);
    }

    private final class Review {

        final HologramPreviewPose pose;
        final int[] recipe;
        final java.util.Map<NBTTagCompound, HologramPresets.Cell> variants = new java.util.IdentityHashMap<>();
        int cursor, anchors;

        Review(HologramSession s, NBTTagCompound request) throws IOException {
            for (String key : new String[] { "x", "y", "z" })
                if (!request.hasKey(key, 3)) throw new IOException("请重新锁定放置位置。");
            int x = request.getInteger("x"), y = request.getInteger("y"), z = request.getInteger("z");
            if (!HologramWorldFlow.worldPosition(x, y, z, s.player.worldObj.getHeight())
                || !s.player.worldObj.blockExists(x, y, z)
                || !HologramSessionPolicy.previewReach(s.player, x, y, z)) throw new IOException("请靠近目标区块，再锁定放置位置。");
            recipe = request.getIntArray("previewPose");
            if (!request.hasKey("previewPose", 11) || recipe.length > HologramPreviewPose.MAX_RECIPE_LENGTH)
                throw new IOException("请重新旋转并锁定预览。");
            var moving = new HologramPreviewPose();
            var facing = ExtendedFacing.byIndex(compact.getInteger("facing"));
            for (int turn : recipe) {
                if (turn < 0 || turn > 1) throw new IOException("无效的旋转方向。");
                moving = moving.turn(turn == 1);
                facing = HologramVirtualTransform.alignment(facing, turn == 1);
            }
            if (recipe.length > 0 && !allows(facing, s)) throw new IOException("控制器不能按这个方向放置。");
            pose = moving;
            s.x = x;
            s.y = y;
            s.z = z;
            s.facing = facing.ordinal();
            s.capture = new HologramCapture(null, HologramSessionPolicy.trigger(s));
            // The common payment planner reads schema and orientation. Authority stays with the detached declaration.
            s.virtualPreset = new HologramPresets.Preset();
            s.virtualPreset.schema = 2;
            s.virtualPreset.name = compact.getString("title");
            s.virtualPreset.controllerFacing = s.facing;
            s.virtualPreset.controllerId = descriptor.metaTileId();
            s.virtualPreset.controllerType = "area";
            s.mode = 0;
            HologramSessionPolicy.clearPlacementSelection(s);
        }

        boolean advance(HologramSession s, long deadline) throws IOException {
            for (; cursor < model.size() && System.nanoTime() < deadline; cursor++) {
                var row = row(cursor);
                if (HologramNativeSourceWater.previewRow(row)) continue;
                var variant = variants.get(row);
                if (variant == null) {
                    variant = variant(s, row);
                    variants.put(row, variant);
                }
                int[] p = pose.apply(model.dx(cursor), model.dy(cursor), model.dz(cursor));
                int x = Math.addExact(s.x, p[0]), y = Math.addExact(s.y, p[1]), z = Math.addExact(s.z, p[2]);
                if (!HologramWorldFlow.worldPosition(x, y, z, s.player.worldObj.getHeight())
                    || !s.player.worldObj.blockExists(x, y, z)) throw new IOException("结构超出世界边界或已加载的区块。");
                boolean anchor = variant.controller;
                if (anchor && (++anchors != 1 || x != s.x || y != s.y || z != s.z))
                    throw new IOException("控制器位置与结构不匹配。");
                var cell = new HologramCapture.Cell(
                    row.getBoolean("nativeRequiredAir")
                        ? com.gtnewhorizon.structurelib.structure.StructureUtility.isAir()
                        : null,
                    x,
                    y,
                    z);
                cell.block = variant.block();
                cell.meta = variant.metadata;
                cell.blueprintBlock = variant.block;
                cell.blueprintItem = variant.item == null ? "" : variant.item;
                cell.blueprintDamage = variant.damage;
                cell.tileNbt = variant.tileNbt;
                cell.itemNbt = variant.itemNbt;
                cell.role = anchor ? "templateController" : "prefab";
                cell.userPosition = true;
                cell.stableIndex = s.capture.cells.size();
                String key = HologramValues.position(cell);
                if (s.capture.positions.put(key, cell) != null) throw new IOException("结构内有重叠的方块。");
                s.capture.cells.add(cell);
                var stack = anchor ? s.selectionController : variant.stack();
                if (stack != null) s.pins.put(cell.stableIndex, stack);
                if (variant.facing >= 0) s.facingPins.put(key, variant.facing);
            }
            if (cursor < model.size()) return false;
            if (anchors != 1) throw new IOException("结构缺少控制器。");
            return true;
        }

        private HologramPresets.Cell variant(HologramSession s, NBTTagCompound row) throws IOException {
            var sample = ItemStack.loadItemStackFromNBT(row.getCompoundTag("targetStack"));
            boolean anchor = row.getBoolean("anchor");
            if (anchor) sample = s.selectionController;
            if (row.getBoolean("iconOnly") || row.getBoolean("missingBlock")
                || sample == null && !row.getBoolean("nativeRequiredAir")
                    && !"minecraft:air".equals(row.getString("wantId")))
                throw new IOException("结构里有无法放置的方块。");
            var cell = sample == null ? new HologramPresets.Cell() : HologramPresets.cell(sample, 0, 0, 0, -1, false);
            cell.tileNbt = "";
            cell.itemNbt = "";
            cell.block = row.getString("wantId");
            cell.metadata = row.getInteger("wantMeta");
            cell.controller = anchor;
            cell.facing = anchor && !(sample.getItem() instanceof ItemMachines) ? -1 : row.getInteger("targetFacing");
            var block = cell.block();
            if (block == null) throw new IOException("结构方块未注册。");
            var display = row.getCompoundTag("targetDisplay");
            if (display.hasKey("nativeTile", 10)) cell.tileNbt = HologramBlueprintNbt
                .encodeCapturedWithSize(block, display.getCompoundTag("nativeTile")).value;
            else if (sample != null && sample.getItem() instanceof ItemMachines
                && (display.hasKey("eRotation") || display.hasKey("eFlip") || display.hasKey("textureIndex"))) {
                    var data = new NBTTagCompound();
                    data.setShort("mID", (short) sample.getItemDamage());
                    if (cell.facing >= 0) data.setShort("mFacing", (short) cell.facing);
                    for (String key : new String[] { "eRotation", "eFlip", "texturePage", "textureIndex" })
                        if (display.hasKey(key)) data.setTag(
                            key,
                            display.getTag(key)
                                .copy());
                    cell.tileNbt = HologramBlueprintNbt.encodeCapturedWithSize(block, data).value;
                }
            if (sample != null && sample.hasTagCompound()
                && (!anchor || sample.getItem() instanceof ItemMachines || !HologramCarriedController.cosmetic(sample)))
                cell.itemNbt = HologramBlueprintNbt.encodeCapturedWithSize(block, sample.getTagCompound()).value;
            for (int turn : recipe) {
                HologramBlockTransforms.turn(cell, turn == 1);
                cell.facing = HologramVirtualTransform.front(cell.facing, turn == 1);
            }
            return cell;
        }
    }

    private boolean allows(ExtendedFacing facing, HologramSession s) {
        if (descriptor.metaTileId() >= 0)
            return GregTechAPI.METATILEENTITIES[descriptor.metaTileId()] instanceof MTEEnhancedMultiBlockBase<?>m
                && m.getAlignmentLimits()
                    .isNewExtendedFacingValid(facing);
        return s.selectionAlignmentLimits != null ? s.selectionAlignmentLimits.isNewExtendedFacingValid(facing)
            : HologramCutTransformMetadata.horizontalController(descriptor.block())
                && facing.getDirection().offsetY == 0
                && facing == ExtendedFacing.of(facing.getDirection());
    }
}
