// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiCanvas.*;
import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;
import static net.minecraft.client.gui.Gui.*;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import com.miaokatze.gtmb.client.hologram.HologramUiMemory.UiMemory;
import com.miaokatze.gtmb.hologram.HologramLocalBlueprintDocument;
import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;

/** Internal session workflow; composed by the workstation, never part of the mod extension API. */
final class HologramUiSession {

    private final HologramUiModules ui;

    HologramUiSession(HologramUiModules ui) {
        this.ui = ui;
    }

    private HologramState state;
    private HologramLocalBlueprintDocument document;

    boolean localDocument() {
        return document != null && state.data.getBoolean("localBlueprintDocument");
    }

    HologramLocalBlueprintDocument document() {
        return localDocument() ? document : null;
    }

    void installLocalDocument(HologramLocalBlueprintDocument document, HologramState initial) {
        HologramScreen root = ui.host.parent();
        if (root == null || !initial.data.getBoolean("localBlueprintDocument")) return;
        HologramLocalBlueprintDocument previous = root.ui.session.document;
        root.updateState(initial);
        root.ui.session.document = document;
        if (previous != null && previous != document) previous.closeNative();
    }

    void publishLocalDocument(HologramLocalBlueprintDocument document, HologramState next) {
        if (document() != document) return;
        HologramRenderer.localBlueprintPublished(state, next);
        updateState(next);
    }

    void leaveLocalDocument() {
        HologramScreen root = ui.host.parent();
        if (!localDocument() || root == null) return;
        HologramState previous = HologramClient.state;
        if (previous != null && HologramClient.currentSnapshotWorld(ui.host.minecraft().theWorld)) {
            document = null;
            root.updateState(previous);
        } else root.deferAction(
            () -> ui.host.minecraft()
                .displayGuiScreen(null));
    }

    private java.util.function.BiConsumer<String, NBTTagCompound> tutorialSink;
    private final HologramTutorialGeneration tutorialGeneration = new HologramTutorialGeneration();

    Runnable guardTutorialAction(Runnable action) {
        return isTutorial() ? tutorialGeneration.guard(action) : action;
    }

    void invalidateTutorialActions() {
        if (isTutorial()) tutorialGeneration.invalidate();
    }

    /** Detached teaching sessions never enter production command preparation or transport. */
    boolean isTutorial() {
        return tutorialSink != null;
    }

    void initializeIsolated(HologramState snapshot, java.util.function.BiConsumer<String, NBTTagCompound> sink) {
        if (sink == null) throw new IllegalArgumentException("A tutorial requires an isolated command sink");
        tutorialSink = sink;
        state = snapshot;
        ui.bindings.initializeSnapshot(snapshot);
        ui.processing.initializeSnapshot(snapshot);
        ui.library.initializeBrowsing(snapshot);
        ui.preview.initializeSelection(snapshot);
        ui.preview.initializeLayer(snapshot);
        ui.preview.resetCamera();
        ui.config.syncTargetSelectors();
    }

    void isolatedSnapshot(HologramState snapshot) {
        if (!isTutorial()) throw new IllegalStateException("Production snapshots require the normal ACK workflow");
        state = snapshot;
        // Local receipts use the same request-matched attachment lifecycle as received production snapshots.
        ui.textBoxes.acknowledge(snapshot);
        ui.config.syncTargetSelectors();
    }

    private boolean awaitingScan;

    private String notice = "";

    private long sequence;

    private final HologramUiTicket pendingTicket = new HologramUiTicket();
    private final HologramProgress.Tracker commandProgress = new HologramProgress.Tracker();
    private String pendingOperation = "";

    private String openedPurpose = "";

    private long materialReviewSequence = -1, materialReviewRevision = -1;
    private Boolean desiredVoucher;
    private Boolean submittedVoucher;
    private boolean materialRefreshQueued;
    private long libraryTaskToken, libraryTaskSequence = -1, libraryTaskPresetSequence = -1;
    private String libraryTaskSession = "";

    void initialize(HologramState snapshot) {
        state = snapshot;
        ui.bindings.initializeSnapshot(snapshot);
        ui.processing.initializeSnapshot(snapshot);
        ui.library.initializeBrowsing(snapshot);
        ui.memory.initializeTabStore();
        ui.library.initializeTab(snapshot);
        ui.preview.initializeSelection(snapshot);
        UiMemory memory = ui.memory.sessionMemory(snapshot.session);
        if (memory != null) {
            ui.library.restoreInitialUi(memory);
            ui.review.restoreInitialUi(memory);
            ui.preview.restoreInitialUi(memory);
        }
        ui.preview.initializeLayer(snapshot);
        sequence = Math.max(snapshot.data.getLong("uiSequence"), snapshot.data.getLong("materialQuoteSequence"));
        ui.preview.resetCamera();
        ui.config.syncTargetSelectors();
        ui.library.applyOpeningPurpose();
        ui.ae.receiveAeReview();
        ui.identity.offerPlacementDeidentification();
        ui.library.acceptSourceSwitchProposal();
    }

    void updateState(HologramState next) {
        ui.hatchPlacement.targetChanged(next);
        ui.workspaces.acknowledged();
        HologramUiNetworkBindings.SnapshotTransition bindings = ui.bindings.captureSnapshotTransition();
        HologramUiLibrary.SnapshotTransition library = ui.library.prepareSnapshot(next);
        HologramState.Cell previousTarget = selectedCell();
        int previousSelection = ui.preview.selected();
        Integer previousChoice = ui.identity.prepareSnapshot(library.sourceChanged);
        boolean newSession = !state.session.equals(next.session);
        if (newSession) {
            awaitingScan = false;
            ui.textBoxes.reset();
            ui.identity.resetSession();
            ui.memory.rememberUi();
            ui.library.restoreSession(next, library);
            ui.annotations.resetSession();
            ui.preview.resetSession(next);
            pendingTicket.clear();
            commandProgress.clear();
            clearMaterialReviewAction();
            libraryTaskToken = 0;
            libraryTaskSequence = -1;
            libraryTaskPresetSequence = -1;
            libraryTaskSession = "";
        }
        boolean previousModelVisible = workbenchModelVisible();
        boolean nextModelVisible = HologramInputContext.allowsWorkbenchModel(next);
        boolean previousUnverified = nativeStructureUnverified();
        boolean nextUnverified = nativeStructureUnverified(next);
        if (nextModelVisible && !nextUnverified) HologramRenderer.controllerDetailsPublished(state, next);
        else if (previousModelVisible && !previousUnverified) ui.preview.suspendWorkbenchModel();
        state = next;
        if (previousModelVisible != nextModelVisible || previousUnverified != nextUnverified)
            ui.shell.refreshTaskProgress();
        ui.textBoxes.acknowledge(next);
        if (materialReviewSequence >= 0 && revision() != materialReviewRevision) clearMaterialReviewAction();
        ui.library.acceptSourceSwitchProposal();
        ui.config.acknowledgeConfiguration(next);
        ui.processing.acknowledgePreset(next);
        ui.identity.acknowledgeSnapshot(next, previousChoice, library.canonicalSaveAck);
        ui.bindings.acknowledgeSnapshot(next, bindings, library.sourceChanged);
        if (areaImporting()) {
            ui.preview.pauseForImport();
            ui.ae.pauseForImport();
            awaitingScan = false;
            ui.review.pauseForImport();
        }
        // Retain selection before opening-purpose callbacks can inspect cells or persist memory.
        ui.preview.retainSelection(next);
        ui.library.applyOpeningPurpose();
        ui.preview.acknowledgeSelection(next);
        ui.library.acknowledgeSnapshot(next, library, newSession);
        if (!next.data.getCompoundTag("textPlacementAck")
            .getBoolean("pending") && pendingTicket.acknowledge(next.session, next.data.getLong("uiSequence")))
            commandProgress.clear();
        ui.preview.acknowledgeEdits(next);
        ui.review.acknowledgeReview(next);
        ui.preview.syncLayerAndSelection(next);
        ui.config.acknowledgeSelection(next, previousSelection, previousTarget);
        ui.review.acknowledgeScan(next);
        ui.ae.receiveAeReview();
        ui.identity.offerPlacementDeidentification();
        ui.ae.completeAeReviewNavigation();
        ui.preview.drainQueuedEdits();
        ui.ae.acknowledgePreview(next);
        acknowledgeMaterialReview(next.data.getLong("uiSequence"));
    }

    static boolean sameTarget(HologramState.Cell before, HologramState.Cell after) {
        if (before == null || after == null) return before == after;
        if (before.targetFacing != after.targetFacing || before.wantMeta != after.wantMeta
            || !before.wantId.equals(after.wantId)) return false;
        if (before.targetStack == null || after.targetStack == null) return before.targetStack == after.targetStack;
        return before.targetStack.isItemEqual(after.targetStack)
            && ItemStack.areItemStackTagsEqual(before.targetStack, after.targetStack);
    }

    /** An order heartbeat carries no geometry, source selection, material quote or unrelated command ACK. */
    void materialOrderMetadata(HologramState next, long orderCommand) {
        if (!state.session.equals(next.session) || state.cells != next.cells
            || state.data.getLong("planRevision") != next.data.getLong("planRevision")) return;
        state = next;
        if ("orderMissingMaterials".equals(pendingOperation) && pendingTicket.sequence() == orderCommand) {
            if (pendingTicket.acknowledge(next.session, orderCommand)) commandProgress.clear();
        }
        ui.review.acknowledgeReview(next);
    }

    /** Voucher intent is coalesced separately; unrelated controls and the open MUI dialog remain usable. */
    void selectMaterialVoucher(boolean selected) {
        if (!editable()) return;
        desiredVoucher = selected;
        drainMaterialReviewAction();
    }

    boolean materialVoucherSelected() {
        return desiredVoucher != null ? desiredVoucher
            : state.data.getCompoundTag("decorativeVoucher")
                .getBoolean("selected");
    }

    boolean materialReviewPending() {
        return materialReviewSequence >= 0;
    }

    void refreshMaterialReview() {
        if (!editable()) return;
        materialRefreshQueued = true;
        drainMaterialReviewAction();
    }

    void materialQuoteMetadata(HologramState next, long receiptSequence) {
        if (!state.session.equals(next.session) || state.cells != next.cells
            || revision() != next.data.getLong("planRevision")) return;
        state = next;
        if (("orderMissingMaterials".equals(pendingOperation) || "cancelMaterialOrder".equals(pendingOperation))
            && pendingTicket.sequence() == receiptSequence) {
            if (pendingTicket.acknowledge(next.session, receiptSequence)) commandProgress.clear();
        }
        ui.review.acknowledgeMaterialQuote(next);
        acknowledgeMaterialReview(receiptSequence);
    }

    void saveSourceMetadata(HologramState next) {
        if (state.session.equals(next.session) && state.cells == next.cells
            && revision() == next.data.getLong("planRevision")) state = next;
    }

    private void acknowledgeMaterialReview(long receiptSequence) {
        if (materialReviewSequence < 0 || receiptSequence < materialReviewSequence) return;
        materialReviewSequence = -1;
        // A refused intent is reported by the server, not retried forever. Only a newer click is queued.
        if (desiredVoucher != null && desiredVoucher.equals(submittedVoucher)) desiredVoucher = null;
        submittedVoucher = null;
        drainMaterialReviewAction();
    }

    private void drainMaterialReviewAction() {
        if (materialReviewSequence >= 0 || !editable()) return;
        boolean serverSelected = state.data.getCompoundTag("decorativeVoucher")
            .getBoolean("selected");
        String op;
        NBTTagCompound request = new NBTTagCompound();
        if (desiredVoucher != null && desiredVoucher != serverSelected) {
            op = "setDecorativeVoucher";
            request.setBoolean("enabled", desiredVoucher);
        } else {
            desiredVoucher = null;
            if (!materialRefreshQueued) return;
            op = "refreshMaterialQuote";
        }
        materialRefreshQueued = false;
        request.setLong("planRevision", revision());
        request.setLong("placementReviewNonce", state.data.getLong("placementReviewNonce"));
        long before = sequence;
        send(op, request, false);
        if (sequence > before) {
            materialReviewSequence = sequence;
            materialReviewRevision = revision();
            submittedVoucher = "setDecorativeVoucher".equals(op) ? request.getBoolean("enabled") : null;
            notice = "";
        }
    }

    private void clearMaterialReviewAction() {
        materialReviewSequence = -1;
        desiredVoucher = null;
        submittedVoucher = null;
        materialRefreshQueued = false;
    }

    boolean areaImporting() {
        return this.state.data.getBoolean("areaImporting");
    }

    boolean controllerOpening() {
        return state.data.getBoolean("controllerOpening");
    }

    boolean editable() {
        if (state.data.getBoolean("localStandardController")) {
            HologramScreen root = ui.host == null ? null : ui.host.parent();
            return ui.config.targetEditingMode() && editOwnerReady()
                && root != null
                && !root.stockNativePending()
                && root.localConfigurationCurrent(ui)
                && !state.data.getBoolean("capturePending")
                && !state.cells.isEmpty();
        }
        return editOwnerReady() && !this.state.data.getBoolean("capturePending");
    }

    boolean demolitionMode() {
        String mode = state.data.getBoolean("localStandardController") ? "nativeAction" : "mode";
        return state.data.getInteger(mode) == Operation.DEMOLISH.uiIndex();
    }

    boolean workbenchModelVisible() {
        return HologramInputContext.allowsWorkbenchModel(state);
    }

    boolean previewSelectionAvailable() {
        if (!workbenchModelVisible() || nativeStructureUnverified()) return false;
        if (!state.data.getBoolean("localStandardController")) return editable();
        return !state.cells.isEmpty() && !state.data.getBoolean("targetClosed")
            && HologramRenderer.replacementPickReady(state, ui.preview.view());
    }

    boolean nativeStructureUnverified() {
        return nativeStructureUnverified(state);
    }

    private static boolean nativeStructureUnverified(HologramState snapshot) {
        return snapshot.data.getBoolean("localStandardController")
            && "UNKNOWN".equals(snapshot.data.getString("nativeStage"));
    }

    /** Whole native construction may use the sealed target before alternative choices are populated. */
    boolean nativeConstructionEditable(NBTTagCompound settings) {
        if (state.data.getBoolean("localStandardController")) {
            HologramScreen root = ui.host == null ? null : ui.host.parent();
            return editOwnerReady() && root != null
                && root.localConfigurationCurrent(ui)
                && state.data.getBoolean("nativeTargetReady");
        }
        if (editable()) return true;
        HologramScreen root = ui.host == null ? null : ui.host.parent();
        return editOwnerReady() && root != null
            && root.localConfigurationCurrent(ui)
            && HologramPlacementConfirmation.wholeNativeTargetReady(state, settings, root.hasLocalNativeChoices());
    }

    /** Local preferences/declared parameters are not a full-geometry or server-admission operation. */
    boolean configurationEditable() {
        if (state.data.getBoolean("localStandardController")) {
            HologramScreen root = ui.host == null ? null : ui.host.parent();
            return editOwnerReady() && root != null && root.localConfigurationCurrent(ui) && !root.stockNativePending();
        }
        if (editable()) return true;
        HologramScreen root = ui.host == null ? null : ui.host.parent();
        return editOwnerReady() && !controllerOpening()
            && state.data.getBoolean("capturePending")
            && root != null
            && root.localConfigurationCurrent(ui);
    }

    private boolean editOwnerReady() {
        if (ui.library.openingLocalSource() || (localDocument() && ui.library.localBusy())) return false;
        if (HologramBackgroundTasks.busy()) return false;
        int job = this.state.data.getInteger("job");
        return !ui.session.areaImporting() && !this.state.data.getBoolean("targetClosed")
            && !this.state.data.getBoolean("areaSelectionShell")
            && !this.state.data.getBoolean("carriedPreparing")
            && !this.state.data.getBoolean("attachmentPending")
            && !this.state.data.getBoolean("currentPlacementPending")
            && job != 1
            && job != 2
            && pendingTicket.sequence() < 0;
    }

    long revision() {
        return this.state.data.getLong("planRevision");
    }

    boolean selectedNativeEditable() {
        return editable() && selectedCell() != null;
    }

    HologramState.Cell selectedCell() {
        int index = ui.preview.selected();
        if (index < 0 || index >= state.cells.size()) return null;
        HologramScreen root = ui.host == null ? null : ui.host.parent();
        HologramState.Cell known = root == null ? null : root.interactionCell(ui, state, index);
        return known == null ? state.cells.get(index) : known;
    }

    NBTTagCompound cellTag() {
        HologramState.Cell cell = selectedCell();
        return cell == null ? new NBTTagCompound() : cell.inspectionTag();
    }

    java.util.List<String> candidateRoles() {
        HologramState.Cell cell = selectedCell();
        return cell == null ? java.util.Collections.emptyList() : cell.candidateRoles();
    }

    int[] candidateTiers() {
        HologramState.Cell cell = selectedCell();
        return cell == null ? new int[0] : cell.candidateTiers();
    }

    int[] candidateAvailable() {
        HologramState.Cell cell = selectedCell();
        return cell == null ? new int[0] : cell.candidateAvailable();
    }

    int[] hatchFacings() {
        HologramState.Cell cell = selectedCell();
        return cell == null ? new int[0] : cell.hatchFacings();
    }

    String editingReason() {
        if (state.data.getBoolean("attachmentPending")) return projectorOr(
            "native.ui.generating_and_validating_text_or_image_press",
            "正在生成和校验文字或图片；可按 Esc 取消后再编辑。");
        if (this.state.data.getBoolean("targetClosed")) return projectorOr(
            "native.ui.controller_demolished_final_results_are_kept_right",
            "控制器已拆除；保留最终统计，重新右键新控制器开启任务。");
        if (state.data.getBoolean("localStandardController")) {
            if (state.data.getBoolean(HologramStockNativeWire.FORMED_READ_ONLY))
                return projectorOr("native_common.preview.read_only", "只读预览");
            String observation = state.data.getString("nativeObservationReason");
            if (!observation.isEmpty()) return HologramNativeUiText.reason(observation);
        }
        if (pendingTicket.sequence() >= 0)
            return projectorOr("native.ui.wait_for_the_server_response_before_continuing", "等待服务端回执后可操作。");
        if (this.state.data.getBoolean("capturePending"))
            return projectorOr("native.ui.capturing_the_structure_please_wait", "正在采集结构，请稍候。");
        if (this.state.data.getInteger("job") == 1 || this.state.data.getInteger("job") == 2)
            return projectorOr("native.ui.construction_is_running_cancel_it_before_editing", "施工任务中；取消任务后可修改蓝图。");
        if (demolitionMode()) return projectorOr("native.selection.demolition", "拆除模式只查看方块，切换到建造或替换可编辑。");
        return projectorOr("native.ui.the_current_target_does_not_support_this", "当前目标不支持此操作。");
    }

    String phaseName() {
        String phase = this.state.data.getString("phase");
        if (phase.equals("PREPARE")) return projectorOr("native.ui.waiting_for_server_execution", "等待服务端执行");
        if (phase.equals("ACK")) return projectorOr("native.ui.construction_result_received", "已收到施工结果");
        if (phase.equals("GAP")) return projectorOr("native.ui.waiting_for_server_execution", "等待服务端执行");
        return phase;
    }

    void send(String op, NBTTagCompound request, boolean pending) {
        if (tutorialSink != null) {
            tutorialSink.accept(op, request == null ? new NBTTagCompound() : (NBTTagCompound) request.copy());
            return;
        }
        if (controllerOpening()) return;
        if (HologramCarriedEditor.editing(state)) {
            NBTTagCompound config = HologramCarriedEditor.configuration(ui, op, request);
            if (config != null) {
                if (config.hasNoTags()) return;
                op = "configureCarriedController";
                request = config;
            }
        }
        if (ui.library.openingLocalSource() && !"close".equals(op)
            && !"cancelSourceSwitch".equals(op)
            && !"switchEditorWorkspace".equals(op)) return;
        HologramScreen localRoot = ui.host == null ? null : ui.host.parent();
        if (localRoot != null
            && (state.data.getBoolean("localWorkspace") || state.data.getBoolean("localStandardController")
                || localDocument())) {
            if ("close".equals(op)) return;
            if ("switchEditorWorkspace".equals(op) && request != null) {
                localRoot.switchLocalWorkspace(request);
                return;
            }
            if ("cancelSourceSwitch".equals(op)) {
                localRoot.cancelLocalSourceSwitch();
                return;
            }
            if ("clearWorkspace".equals(op) || "discardBlueprint".equals(op)) {
                localRoot.clearLocalWorkspace(request);
                return;
            }
            if ("scan".equals(op) && request != null && request.getBoolean("operationPreflight")) {
                request.setInteger("selected", ui.preview.selected());
                request.setIntArray(
                    "selectedIndices",
                    ui.preview.selection()
                        .indices());
                localRoot.reviewLocalConstruction(request);
                awaitingScan(false);
                return;
            }
            if ("scan".equals(op)) {
                awaitingScan(false);
                return;
            }
            if ("refreshMaterialChoices".equals(op)) {
                ui.config.syncTargetSelectors();
                return;
            }
            if (!localDocument() && !ui.library.localBusy()
                && (HologramLocalControllerEdits.handles(op) || "exportDraft".equals(op) || "addPosition".equals(op))) {
                if (state.data.getBoolean("localStandardController") && HologramLocalControllerEdits.handles(op)
                    && !editable()) {
                    notice(editingReason());
                    return;
                }
                NBTTagCompound prepared = request == null ? new NBTTagCompound() : (NBTTagCompound) request.copy();
                buildOutgoingRequest(
                    op,
                    prepared,
                    ui.preview.selected(),
                    () -> ui.preview.selection()
                        .indices(),
                    state.data.getString("activeStructure"),
                    state.session);
                if (!prepared.hasKey("nativeTargetRevision", 4) && state.data.getBoolean("localStandardController"))
                    prepared.setLong("nativeTargetRevision", state.data.getLong("nativeTargetRevision"));
                if (localRoot.startEditableBlueprint(op, prepared)) return;
            }
        }
        if (state.data.getBoolean("localStandardController")) {
            if (localRoot != null && "clearHatchPreset".equals(op)) {
                localRoot.clearNativePreset();
                return;
            }
            if (localRoot != null && "configure".equals(op) && request != null) {
                if (request.getBoolean("applyHatchPreset")) {
                    if (editable() && localRoot.localMaterialOwnerCurrent(ui)) localRoot.applyNativePreset(request);
                    else notice(
                        projectorOr(
                            "native.ui.the_controller_or_held_projector_changed_reopen",
                            "控制器或手持投影仪已变化，请重新打开结构。"));
                } else if (configurationEditable()) localRoot.refreshLocalController(request);
            }
            return;
        }
        if (state.data.getBoolean("localWorkspace")) {
            if ("configure".equals(op) && request != null) {
                if (!HologramClientMaterialStock.changePreferences(request)) updateState(state.withMetadata(request));
            }
            return;
        }
        if (localDocument() && "configure".equals(op)
            && request != null
            && configurationEditable()
            && HologramClientMaterialStock.changePreferences(request)) return;
        if (localDocument() && ui.library.localBusy()) return;
        if (!ui.diagnostics.captureRenderSmokeAction() && !HologramBackgroundTasks.commandAllowed(op)) return;
        sequence = Math.max(sequence, HologramBackgroundTasks.commandSequence(state.session));
        if ("switchEditorWorkspace".equals(op)) sequence = Math.max(sequence, HologramClient.editorWorkspaceSequence());
        sequence = Math
            .max(sequence, Math.max(state.data.getLong("uiSequence"), state.data.getLong("materialQuoteSequence")));
        if (areaImporting() && !"close".equals(op) && !"cancelAeSave".equals(op) && !"aePreviewClose".equals(op))
            return;
        if (!ui.ae.commandAllowed(op)) return;
        ui.preview.prepareCommand(op);
        NBTTagCompound n = request == null ? new NBTTagCompound() : request;
        // Unversioned editor controls use the displayed plan; reviewed requests retain their explicit revision.
        if (!n.hasKey("planRevision")) n.setLong("planRevision", revision());
        if (state.data.hasKey("sourceRevision", 4)) {
            n.setLong("sourceRevision", state.data.getLong("sourceRevision"));
            n.setLong("semanticPlanRevision", revision());
        }
        ui.processing.prepareCommand(op, n);
        ui.nbt.prepareCommand(op, n);
        ui.library.prepareCommand(n);
        ui.config.prepareCommand(op, n, sequence + 1);
        buildOutgoingRequest(
            op,
            n,
            ui.preview.selected(),
            () -> ui.preview.selection()
                .indices(),
            state.data.getString("activeStructure"),
            state.session,
            state.data.getBoolean("operationScopeLocked"));
        if (HologramBackgroundTasks.libraryTask() && (op.startsWith("saveBlueprint") || "savePreset".equals(op)
            || "updatePreset".equals(op)
            || "exportDraft".equals(op)
            || "confirmAeSave".equals(op))) n.setLong("clientTaskToken", HologramBackgroundTasks.token());
        n.setLong("uiSequence", ++sequence);
        n.setLong("editorWorkspaceEpoch", state.data.getLong("editorWorkspaceEpoch"));
        ui.preview.recordSelectionCommand(op, sequence);
        if (localDocument()) {
            if (!ui.library.editLocalDocument(op, n) && !"close".equals(op))
                notice(projectorOr("native.ui.this_action_is_not_connected_to_the", "当前操作尚未接入本地蓝图工作台"));
            return;
        }
        if (pending) {
            notice = "";
            pendingSequence(sequence);
            pendingOperation = op;
            if (HologramLibraryClient.saveOperation(op) || "confirmAeSave".equals(op)) {
                libraryTaskToken = HologramLibraryClient.INSTANCE.backgroundTaskToken();
                libraryTaskSequence = sequence;
                libraryTaskSession = state.session;
                if (HologramLibraryClient.saveOperation(op)) libraryTaskPresetSequence = sequence;
            }
            String phase = "scan".equals(op) || "processBlueprint".equals(op) ? "analysis"
                : "configure".equals(op) || "settings".equals(op) ? "settings"
                    : op.startsWith("saveBlueprint") ? "library.prepare" : "ack";
            commandProgress.update(state.session + ":" + sequence, phase, 0, 0, "", false, System.nanoTime());
            if (!"orderMissingMaterials".equals(op) && !"cancelMaterialOrder".equals(op)
                && !"refreshMaterialQuote".equals(op)
                && !"setDecorativeVoucher".equals(op)) ui.review.commandPending();
        }
        if (ui.diagnostics.captureRenderSmokeAction())
            ui.diagnostics.capturedRenderSmokeAction((NBTTagCompound) n.copy());
        else {
            HologramBackgroundTasks.command(state.session, sequence, op);
            HologramNetwork.sendAction(n);
        }
    }

    /** Selection arrays are materialized only for server operations that consume them. */
    static NBTTagCompound buildOutgoingRequest(String op, NBTTagCompound request, int selected,
        java.util.function.Supplier<int[]> selection, String structure, String session) {
        return buildOutgoingRequest(op, request, selected, selection, structure, session, false);
    }

    static NBTTagCompound buildOutgoingRequest(String op, NBTTagCompound request, int selected,
        java.util.function.Supplier<int[]> selection, String structure, String session, boolean operationScopeLocked) {
        if (!operationScopeLocked || !"build".equals(op)) {
            if (!request.hasKey("selected")) request.setInteger("selected", selected);
            if (!request.hasKey("selectedIndices") && selectionConsumer(op))
                request.setIntArray("selectedIndices", selection.get());
        }
        if (!request.hasKey("structureId")) request.setString("structureId", structure);
        request.setString("session", session);
        request.setString("op", op);
        return request;
    }

    private static boolean selectionConsumer(String op) {
        // Dispatcher planning/configuration scope, BlueprintEditor geometry, and AuthoringWorkflow NBT/flags.
        return switch (op) {
            case "configure", "build", "start", "scan", "editCopy", "editCut", "editPaste", "editMove", "restoreCell", "rotateCell", "clearPin", "customPin", "sourcePin", "pin", "hatchFacing", "hatchPreset", "clearHatchPreset", "editCellFlags", "editHintArea", "configureBlueprintCellNbt", "editBlueprintCellNbt" -> true;
            default -> false;
        };
    }

    HologramProgress progress() {
        if (controllerOpening()) {
            var reading = ui.host == null ? null : HologramControllerPicker.readingProgress(ui.host.parent());
            return reading != null ? reading : HologramClient.controllerOpen.progress();
        }
        if (HologramBackgroundTasks.busy()) return HologramBackgroundTasks.progress();
        HologramProgress server = HologramClientProgress.view("server", state.session);
        if (server != null && !server.complete) return server;
        if (pendingTicket.sequence() >= 0) {
            HologramProgress transport = modelTransportProgress();
            if (transport != null && !transport.complete) return transport;
        }
        HologramProgress command = commandProgress.view(System.nanoTime());
        // A transport ACK is not a successful world operation. Its authoritative status wins immediately.
        return command != null && !command.complete ? command : null;
    }

    HologramProgress modelTransportProgress() {
        return workbenchModelVisible() && !nativeStructureUnverified() ? HologramClientProgress.view("snapshot", "")
            : null;
    }

    void transportRejected(NBTTagCompound event) {
        rejectTransport(event, HologramProgressView.phase("busy"));
    }

    void transportFailed(NBTTagCompound event, String message) {
        rejectTransport(event, message);
    }

    /** A failed presentation transfer releases its own UI request, never a world/save/order task owner. */
    boolean presentationTransportFailed(NBTTagCompound event, String message) {
        if (!event.getBoolean("transportError") || !(event.getString("errorCode")
            .startsWith("snapshot.") || "attachment.upload".equals(event.getString("errorCode")))
            || !event.hasKey("uiSequence", 4)
            || event.getLong("clientTaskToken") != 0
            || HologramBackgroundTasks.busy()
            || event.getString("session")
                .isEmpty()
            || !state.session.equals(event.getString("session"))
            || pendingTicket.sequence() < 0
            || pendingTicket.sequence() != event.getLong("uiSequence")
            || event.hasKey("planRevision", 4) && event.getLong("planRevision") != revision()) return false;
        int presentation = switch (pendingOperation) {
            case "previewPreset", "editPreset", "choosePlacementPreset", "loadPreset", "switchEditorWorkspace", "confirmProjectionSource" -> 1;
            case "lockVirtual", "unlockVirtual" -> 2;
            case "placeTextBox" -> 3;
            default -> 0;
        };
        if (presentation == 0) return false;
        rejectTransport(event, message);
        if (pendingTicket.sequence() >= 0) return false;
        if (presentation == 1) ui.library.cancelLibraryNavigation();
        if (presentation == 3) ui.textBoxes.uploadFailed();
        pendingOperation = "";
        return true;
    }

    /** Exact terminal owner notification; never sends another cancellation or touches a newer command. */
    void libraryTaskFinished(String taskSession, long taskSequence, long taskToken, String detail) {
        if (taskToken == 0 || taskToken != libraryTaskToken
            || taskSequence != libraryTaskSequence
            || !libraryTaskSession.equals(taskSession)
            || !state.session.equals(taskSession)) return;
        boolean cleared = false;
        if (pendingTicket.sequence() == taskSequence
            && (HologramLibraryClient.saveOperation(pendingOperation) || "confirmAeSave".equals(pendingOperation))) {
            pendingTicket.clear();
            commandProgress.clear();
            pendingOperation = "";
            cleared = true;
        }
        if (libraryTaskPresetSequence >= 0 && ui.library.presetSaveSequence() == libraryTaskPresetSequence) {
            ui.library.rejectCommand(libraryTaskPresetSequence);
            cleared = true;
        }
        libraryTaskToken = 0;
        libraryTaskSequence = -1;
        libraryTaskPresetSequence = -1;
        libraryTaskSession = "";
        if (cleared) {
            notice = detail;
            ui.library.libraryResult(detail);
        }
    }

    private void rejectTransport(NBTTagCompound event, String message) {
        if (!event.hasKey("uiSequence", 4)) return;
        long rejected = event.getLong("uiSequence");
        if (state.session.equals(event.getString("session")) && rejected == materialReviewSequence) {
            clearMaterialReviewAction();
            notice = message;
            return;
        }
        if (!pendingTicket.rejectExact(event.getString("session"), rejected)) return;
        if ("switchEditorWorkspace".equals(pendingOperation)) ui.workspaces.acknowledged();
        commandProgress.clear();
        ui.preview.rejectCommand(rejected, message);
        ui.config.rejectCommand(rejected);
        ui.processing.rejectCommand(rejected);
        ui.library.rejectCommand(rejected);
        awaitingScan = false;
        if (pendingOperation.startsWith("saveBlueprint")) HologramLibraryClient.INSTANCE.failDraftReview(message);
        notice = message;
    }

    boolean awaitingScan() {
        return this.awaitingScan;
    }

    boolean awaitingScan(boolean value) {
        this.awaitingScan = value;
        return value;
    }

    String notice() {
        return this.notice;
    }

    String notice(String value) {
        this.notice = value;
        return value;
    }

    String openedPurpose() {
        return this.openedPurpose;
    }

    String openedPurpose(String value) {
        this.openedPurpose = value;
        return value;
    }

    long pendingSequence() {
        return pendingTicket.sequence();
    }

    long pendingSequence(long value) {
        if (value < 0) pendingTicket.clear();
        else pendingTicket.begin(state.session, value);
        return value;
    }

    long sequence() {
        return this.sequence;
    }

    HologramState state() {
        return this.state;
    }

    NBTTagCompound backgroundUiState() {
        NBTTagCompound state = new NBTTagCompound();
        state.setLong("sequence", sequence);
        state.setString("openedPurpose", openedPurpose);
        return state;
    }

    void restoreBackgroundUiState(NBTTagCompound saved) {
        sequence = Math.max(sequence, saved.getLong("sequence"));
        // Do not restore pending tickets: ownership and progress live outside the disposable screen.
        // No command is issued here, including when the saved ticket already completed while closed.
    }
}
