// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.util.List;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

/** Authenticated, rate-limited protocol dispatch into explicit domain workflows. */
final class HologramActionDispatcher {

    static final String REOPEN_NATIVE_OPERATION = "请重新打开投影仪，使用当前的结构或蓝图施工入口。";

    private HologramActionDispatcher() {}

    static void handle(EntityPlayerMP player, NBTTagCompound action) {
        if (HologramWorkspace.stockNativePrivate(player)) return;
        String requested = action.getString("op");
        if (switch (requested) {
            case "pause", "resume" -> true;
            default -> false;
        }) {
            HologramSession owner = HologramWorkspace.find(player.getUniqueID());
            if (ownsAction(owner, player, action)) {
                owner.status = "旧版施工入口已退役，请使用当前结构或保存蓝图施工入口。";
                HologramSnapshots.sendUi(owner);
            }
            return;
        }
        if (switch (requested) {
            case "savePreset", "updatePreset", "saveBlueprint", "saveBlueprintAs", "saveBlueprintReplace", "exportDraft", "confirmAeSave" -> true;
            case "exportBlueprint" -> HologramLibraryFacade.enabled();
            default -> false;
        }) {
            HologramSession owner = HologramWorkspace.find(player.getUniqueID());
            if (ownsAction(owner, player, action)) HologramLibraryFacade.refuseServerDraftSave(player, action);
            return;
        }
        if (switch (requested) {
            case "build", "start", "native", "confirmBlueprintPlacement", "placeCurrentBlueprint", "orderMissingMaterials" -> true;
            default -> false;
        }) {
            HologramSession owner = HologramWorkspace.find(player.getUniqueID());
            if (owner != null && owner.player == player
                && !owner.cancelled
                && owner.id.equals(action.getString("session"))
                && (!action.hasKey("editorWorkspaceEpoch") || action.hasKey("editorWorkspaceEpoch", 4)
                    && action.getLong("editorWorkspaceEpoch") == owner.editorWorkspaceEpoch)
                && HologramWorkspace.refuseLegacyConstruction(owner, action)) return;
        }
        if (HologramLibraryFacade.enabled()) {
            boolean publicSwitch = switch (requested) {
                case "previewPreset", "editPreset", "choosePlacementPreset" -> HologramPresetWorkflow
                    .publicLibraryId(action.getString("presetId"));
                default -> false;
            };
            boolean resync = "requestFullSnapshot".equals(requested);
            if (publicSwitch || resync) {
                // Do not inspect an unowned source, or let these reads retire even a stale physical projection.
                HologramSession owner = HologramWorkspace.find(player.getUniqueID());
                if (!ownsAction(owner, player, action)) return;
                if (publicSwitch || owner.libraryInitialSnapshot
                    || owner.virtualPreset != null && HologramPresetWorkflow.publicLibraryId(owner.virtualPreset.id)) {
                    HologramPresetWorkflow.refusePublicHydration(player);
                    return;
                }
            }
        }
        HologramWorkspace.pruneRemovedController(player);
        HologramSession s = HologramWorkspace.find(player.getUniqueID());
        if (!ownsAction(s, player, action)) return;
        if (s.selectionPublication != null && !"requestFullSnapshot".equals(requested)) return;
        if (!"requestFullSnapshot".equals(requested)) HologramNativeReadyPlacement.cancel(s);
        if ("dismissOperationReview".equals(action.getString("op"))) {
            if (HologramSessionPolicy.currentTool(s) != null && action.hasKey("reviewSequence", 4)
                && action.getLong("reviewSequence") == s.operationReviewSequence
                && HologramStructureProjection.dismissOperationReview(s)) HologramSnapshots.sendUi(s);
            return;
        }
        if ("leaveControllerProjection".equals(action.getString("op"))) {
            if (HologramEditorWorkspaceRegistry.physicalProjection(s) && HologramSessionPolicy.currentTool(s) != null
                && HologramEditorWorkspaceRegistry.idle(s))
                HologramWorkspace.retireFieldProjection(s, "已切换功能，原控制器现场规划已清除");
            return;
        }
        if ("cancelAttachment".equals(action.getString("op"))) {
            if (!HologramAttachmentUpload.cancellationMatches(s, action)) return;
            boolean cancelled = HologramAttachmentUpload.cancel(s, action);
            if (s.attachmentTask != null && s.attachmentTask.matchesCancellation(action)) {
                s.attachmentTask.cancel("附加对象处理已取消，原工作区保留");
                cancelled = true;
            }
            // Also fence an encoder whose first fragment has not reached the server yet.
            if (cancelled || s.attachmentTask == null && s.uiSequence <= action.getLong("attachmentUiSequence")) {
                s.uiSequence = Math.max(s.uiSequence, action.getLong("uiSequence"));
                HologramTextWorkflow.acknowledgeCancellation(s, action.getLong("textRequest"));
            }
            return;
        }
        if (HologramDemolition.active(player) && !"close".equals(action.getString("op"))
            && !"requestFullSnapshot".equals(action.getString("op"))) {
            HologramBusyReplies.reject(player, action, HologramBusyReplies.Kind.ACTION);
            return;
        }
        // Each action gets fresh material connections only if it actually queries or changes materials.
        s.materialContext = null;
        if (action.getInteger("clientSnapshotProtocol") == 1) s.cellDeltaProtocol = true;
        if (action.hasKey("clientSnapshotPalette", 3)
            && action.getInteger("clientSnapshotPalette") == HologramSnapshotPalette.VERSION)
            s.snapshotPaletteProtocol = true;
        if ("requestFullSnapshot".equals(action.getString("op"))) {
            long tick = player.worldObj.getTotalWorldTime();
            long controllerRequest = action.getLong("controllerOpenId");
            boolean controller = controllerRequest > 0 && controllerRequest == s.controllerOpenId;
            if (controller && controllerRequest != s.controllerResyncId || s.snapshotResyncTick == Long.MIN_VALUE
                || tick - s.snapshotResyncTick >= 20) {
                if (controller) {
                    s.controllerResyncId = controllerRequest;
                    s.openPurpose = "controllerStructure";
                }
                s.snapshotResyncTick = tick;
                s.localEdits.invalidate();
                if (s.carriedDraft != null) s.carriedDraft.publish(s);
                else HologramSnapshots.send(s);
            }
            return;
        }
        if ("ackBlueprintSaved".equals(action.getString("op"))) {
            if (HologramLibraryWorkflow.acknowledgeBlueprintSave(s, action)) HologramSnapshots.send(s);
            return;
        }
        if (s.attachmentTask != null) {
            String operation = action.getString("op");
            if ("cancelAttachment".equals(operation) || "cancel".equals(operation)
                || "clearWorkspace".equals(operation)) {
                s.attachmentTask.cancel("附加对象处理已取消，原工作区保留");
                if ("cancelAttachment".equals(operation)) return;
            } else if (!"close".equals(operation)) {
                HologramSnapshots.sendUi(s);
                return;
            }
        }
        // Closing/lightweight commands do not own the full snapshot's presentation sequence.
        boolean presentationSequence = action.hasKey("uiSequence") && !"close".equals(action.getString("op"))
            && !HologramMaterialWorkflow.lightweight(action.getString("op"));
        if (presentationSequence && !action.hasKey("uiSequence", 99)) return;
        long now = player.worldObj.getTotalWorldTime();
        if (s.actionTick != now) {
            s.actionTick = now;
            s.actionCount = 0;
        }
        if (s.actionCount++ >= 8) return;
        if (presentationSequence) s.uiSequence = action.getLong("uiSequence");
        String op = action.getString("op");
        if (s.selectionController != null && !HologramControllerSelection.acceptsOperation(op)) {
            s.status = "请从结构选择窗重新选型，或先取消这次放置。";
            HologramSnapshots.sendUi(s);
            return;
        }
        if (s.carriedDraft != null && s.carriedDraft.action(s, action, op)) return;
        if (s.selectionController != null && "cancelBlueprintPlacement".equals(op)) {
            HologramWorldPlacementWorkflow.unlockWorldPosition(player, action);
            return;
        }
        if (s.selectionController != null && "rotateVirtual".equals(op)
            && (s.localPlanPending || !action.hasKey("planRevision", 4)
                || action.getLong("planRevision") != s.planRevision)) {
            HologramSnapshots.sendUi(s);
            return;
        }
        if (retiredSiteAction(s, op)) {
            s.forcePlacementReady = false;
            s.status = REOPEN_NATIVE_OPERATION;
            HologramSnapshots.sendUi(s);
            return;
        }
        if (!s.executionRequestId.isEmpty() && HologramExecutionReview.handle(s, action, op)) return;
        if ("captureIntent".equals(op) && HologramSessionPolicy.valid(s) && !s.virtual && s.job != 1 && s.job != 2) {
            String intent = action.getString("intent");
            if (!"NEW_TEMPLATE".equals(intent) && !"LIVE_SNAPSHOT".equals(intent)) return;
            s.captureIntent = com.miaokatze.gtmb.api.StructureSources.CaptureIntent.valueOf(intent);
            HologramBuildPreparation.scan(s);
            HologramSnapshots.send(s);
            return;
        }
        if (s.capture != null && HologramSourcePolicy.requiresFence(s)
            && !"scan".equals(op)
            && !"close".equals(op)
            && !"cancel".equals(op)
            && !"cancelAeSave".equals(op)
            && !"cancelMaterialOrder".equals(op)
            && !"aePreviewClose".equals(op)
            && !"clearWorkspace".equals(op)) {
            if (!s.capture.sourceCurrent() || !action.hasKey("sourceRevision", 4)
                || !action.hasKey("semanticPlanRevision", 4)
                || action.getLong("sourceRevision") != com.miaokatze.gtmb.api.StructureSources.revision()
                || action.getLong("semanticPlanRevision") != s.planRevision) {
                s.forcePlacementReady = false;
                s.status = "结构语义或规划已变化，请重新采集后重试";
                HologramSnapshots.send(s);
                return;
            }
        }
        if (s.emptyProjection && !("switchEditorWorkspace".equals(op) || "close".equals(op))) {
            s.status = "右击控制器开启投影模式";
            HologramSnapshots.send(s);
            return;
        }
        if ("switchEditorWorkspace".equals(op)) {
            HologramEditorWorkspaceRegistry.switchWorkspace(s, action);
            return;
        }
        if ("confirmProjectionSource".equals(op)) {
            HologramEditorWorkspaceRegistry.confirmProjectionSource(s, action);
            return;
        }
        if ("placeTextBox".equals(op)) {
            HologramTextWorkflow.apply(s, action);
            return;
        }
        if ("clearWorkspace".equals(op) && HologramSessionPolicy.valid(s)
            && s.job != 1
            && s.job != 2
            && !HologramAeCraftingOrders.active(player)) {
            if (HologramEditorWorkspaceRegistry.physicalProjection(s)) {
                if (!HologramEditorWorkspaceRegistry.allowProjectionSource(s, action, "clearWorkspace", "")) {
                    HologramSnapshots.send(s);
                    return;
                }
                HologramSession empty = new HologramSession(player, s.x, s.y, s.z, false, s.side);
                empty.virtual = true;
                empty.emptyProjection = true;
                empty.open = true;
                empty.openPurpose = "workspaceClear";
                empty.workspaceTab = "structure";
                empty.status = "右击控制器开启投影模式";
                HologramWorkspace.PresentationTransition transition = HologramWorkspace.preparePresentation(s, empty);
                if (transition == null) return;
                transition.discardProjection = true;
                if (HologramWorkspace.activatePresentation(transition)) HologramSnapshots.send(empty);
                return;
            }
            if (HologramAuthoringWorkflow.blueprintHasUnsavedChanges(s)
                && !HologramAuthoringWorkflow.sourceSwitchConfirmed(s, action)) {
                NBTTagCompound clear = (NBTTagCompound) action.copy();
                clear.setString("op", "clearWorkspace");
                HologramAuthoringWorkflow.requestSourceSwitch(s, clear, null, null, null);
                HologramSnapshots.send(s);
                return;
            }
            HologramDeferredPlanRefresh.cancel(s);
            HologramSession.cancelCaptureRetry(s);
            HologramWorkspace.clearAreaSelection(s);
            if (player.getHeldItem() != null && player.getHeldItem()
                .hasTagCompound()) {
                player.getHeldItem()
                    .getTagCompound()
                    .removeTag(HologramSessionKeys.DRAFT);
                player.getHeldItem()
                    .getTagCompound()
                    .removeTag(HologramSessionKeys.SELECTED_PRESET);
            }
            s.cancelled = true;
            HologramSession empty = HologramWorkspace
                .create(player, (int) player.posX, (int) player.posY, (int) player.posZ, false, 1);
            empty.virtual = true;
            empty.open = true;
            empty.openPurpose = "workspaceClear";
            empty.workspaceTab = s.workspaceTab;
            empty.status = "工作区已清空，可框选区域、载入蓝图或新建文字";
            HologramWorkspace.activate(player.getUniqueID(), empty);
            HologramSnapshots.send(empty);
            return;
        }
        if (HologramMaterialWorkflow.action(s, action, op)) return;
        HologramLibraryWorkflow.captureClientTaskToken(s, action);
        if ("refreshPresetLibrary".equals(op)) {
            if (HologramSessionPolicy.valid(s)) HologramLibraryWorkflow.refreshPresetLibrary(s);
            return;
        }
        if ("discardBlueprint".equals(op)) {
            HologramLibraryWorkflow.discardBlueprint(s, action);
            return;
        }
        if ("cancelSourceSwitch".equals(op)) {
            if (HologramWorkspace.areaSessionOwned(s)
                || "switchEditorWorkspace".equals(s.pendingSourceAction.getString("op"))
                || "confirmProjectionSource".equals(s.pendingSourceAction.getString("op"))
                || HologramEditorWorkspaceRegistry.physicalProjection(s)
                    && "importArea".equals(s.pendingSourceAction.getString("op")))
                HologramAuthoringWorkflow.cancelSourceSwitch(s, action);
            HologramSnapshots.send(s);
            return;
        }
        if ("openController".equals(op) || "importArea".equals(op) && action.hasKey("sourceSwitchNonce", 8)) {
            HologramAuthoringWorkflow.confirmSourceSwitch(s, action);
            return;
        }
        if ("close".equals(op)) HologramAuthoringWorkflow.clearSourceSwitch(s);
        boolean runningControl = (s.job == 1 || s.job == 2 || HologramAeCraftingOrders.active(player))
            && ("close".equals(op) || "pause".equals(op) || "resume".equals(op) || "cancel".equals(op));
        boolean closingSave = "close".equals(op) && !s.blueprintSaveReceipt.isEmpty();
        if (!(closingSave ? HologramSessionPolicy.saveValid(s)
            : runningControl ? HologramSessionPolicy.jobValid(s) : HologramSessionPolicy.valid(s))) {
            if (!HologramWorkspace.areaSessionOwned(s)) HologramWorkspace.clearAreaSelection(s);
            s.job = 4;
            HologramSession.cancelCaptureRetry(s);
            HologramSession.clearPending(s);
            s.status = "目标、世界、维度或持有工具已变化";
            HologramSnapshots.send(s);
            return;
        }
        if ("refreshMaterialChoices".equals(op)) {
            // Browsing the catalog must not deliver pending construction recovery into the player's inventory.
            HologramMaterialAccess
                .refreshMaterialChoices(s, new HologramMaterials.Context(s.player, s.materialSettings, s.slot));
            HologramSnapshots.sendMaterialChoices(s);
            return;
        }
        if (HologramDeferredPlanRefresh.blocksAction(s, op)) {
            HologramSnapshots.send(s);
            return;
        }
        if ("placeCurrentBlueprint".equals(op) || "choosePlacementPreset".equals(op)) {
            s.status = "请先保存为原生蓝图，再从客户端蓝图库选择施工";
            HologramSnapshots.sendUi(s);
            return;
        }
        if ("rotateBlueprint".equals(op)) {
            try {
                HologramBlueprintRotation.rotate(s, action);
            } catch (java.io.IOException invalid) {
                s.status = "整图转向被拒绝：" + invalid.getMessage();
            }
            HologramSnapshots.send(s);
            return;
        }
        // Geometry can compact indices. Never interpret an old client selection in the new index domain.
        boolean scanScope = "scan".equals(op) && s.job != 1
            && s.job != 2
            && (action.hasKey("scope") || action.hasKey("layer"));
        boolean operationPreflight = "scan".equals(op) && action.hasKey("operationPreflight");
        if (operationPreflight && !action.hasKey("operationPreflight", 1)) {
            s.status = "施工预检参数无效，当前计划未修改";
            HologramSnapshots.send(s);
            return;
        }
        if (("editMove".equals(op) || HologramBlueprintEditor.isPlanningEdit(op) || scanScope || operationPreflight)
            && (!action.hasKey("planRevision", 4) || action.getLong("planRevision") != s.planRevision)) {
            s.status = "蓝图计划已更新，请重新选择编辑目标";
            HologramSnapshots.send(s);
            return;
        }
        if (scanScope && (action.hasKey("scope")
            && (!action.hasKey("scope", 3) || action.getInteger("scope") < 0 || action.getInteger("scope") > 3)
            || action.hasKey("layer") && (!action.hasKey("layer", 3) || action.getInteger("layer") < -128
                || action.getInteger("layer") > 128))) {
            s.status = "扫描范围参数无效，当前范围未修改";
            HologramSnapshots.send(s);
            return;
        }
        if ("editDelete".equals(op)) {
            try {
                HologramBlueprintEditor.deleteBlueprintCells(s, action);
            } catch (java.io.IOException failure) {
                s.status = "蓝图删除被拒绝：" + failure.getMessage();
            }
            HologramSnapshots.send(s);
            return;
        }
        if (HologramAuthoringWorkflow.changesBlueprintSource(op)
            && !HologramAuthoringWorkflow.allowBlueprintDiscard(s, action, op, action.getString("presetId"))) {
            HologramSnapshots.send(s);
            return;
        }
        if ("undoAreaSelection".equals(op)) {
            HologramAreaWorkflow.undoAreaSelection(player, action);
            return;
        }
        if (HologramSessionPolicy.blockedByAreaImport(s)) {
            if ("close".equals(op) || "cancel".equals(op) || "areaCancel".equals(op))
                HologramAreaWorkflow.cancelAreaImport(s);
            else if ("cancelAeSave".equals(op)) s.ae.review = null;
            else if ("aePreviewClose".equals(op)) s.ae.preview = null;
            else if ("aePreviewEdit".equals(op))
                s.ae.result(action.getLong("editSeq"), false, "ae.import.busy", s.planRevision);
            // Publish the read-only old draft without AE edits, recovery flush, disk writes or construction.
            HologramSnapshots.send(s);
            return;
        }
        if ("close".equals(op)) {
            if (closingSave) {
                s.open = false;
                s.libraryUiActive = false;
                HologramSnapshots.sendUi(s);
                return;
            }
            HologramAuthoringWorkflow.clearSourceSwitch(s);
            HologramStructureProjection.dismissOperationReview(s);
            s.libraryQuickToken = "";
            HologramProjectorWorkflow.dismissPresetBrowse(s);
            HologramProjectorWorkflow.libraryCloseUi(s);
            s.settingsOnly = false;
            s.forcePlacementReady = false;
            if (!runningControl) HologramDraftPersistence.persist(s);
            HologramSnapshots.sendUi(s);
            return;
        }
        if (!("confirmAeSave".equals(op) || "cancelAeSave".equals(op)
            || "aePreviewOpen".equals(op)
            || "aePreviewEdit".equals(op)
            || "aePreviewClose".equals(op)
            || "close".equals(op))) s.ae.invalidateReviews();
        if (HologramAuthoringWorkflow.aeAction(s, action, op)) {
            if ("aePreviewEdit".equals(op) && s.ae.ack != null && s.ae.ack.getBoolean("accepted"))
                HologramAuthoringWorkflow.blueprintEdited(s, "nbt");
            HologramSnapshots.send(s);
            return;
        }
        if (s.job != 1 && s.job != 2 && HologramAuthoringWorkflow.processingAction(s, action, op)) {
            HologramDraftPersistence.persist(s);
            HologramSnapshots.send(s);
            return;
        }
        boolean construction = "build".equals(op) || "start".equals(op)
            || "native".equals(op)
            || "confirmBlueprintPlacement".equals(op);
        if (construction && s.virtual
            && s.virtualPreset != null
            && !(s.selectionController != null && "confirmBlueprintPlacement".equals(op))) {
            s.forcePlacementReady = false;
            s.status = "此旧蓝图只保留预览和编辑；请在客户端保存原生版本后施工";
            HologramSnapshots.sendUi(s);
            return;
        }
        if (construction && (!action.hasKey("planRevision", 4) || action.getLong("planRevision") != s.planRevision)) {
            s.forcePlacementReady = false;
            s.status = "确认计划已更新，请重新核对材料与位置";
            HologramSnapshots.send(s);
            return;
        }
        boolean lockedScope = construction && HologramStructureProjection.requiresLockedScope(s);
        if (lockedScope && s.job != 1
            && s.job != 2
            && !HologramStructureProjection.allowLockedConfirmation(s, action, op)) {
            HologramSnapshots.send(s);
            return;
        }
        if (operationPreflight && action.hasKey("nativeOperationOpenId")) {
            if (s.job != 1 && s.job != 2 && validNativeOperationOptions(s, action)) {
                HologramSession bound = s;
                try {
                    HologramNativeOperationChoices inputs = HologramNativeOperationChoices.read(s, action);
                    HologramStructureProjection.requestOperationReview(bound, () -> {
                        if (!configure(bound, action, true)) return false;
                        bound.nativeOperationInputs = inputs;
                        return true;
                    });
                } catch (java.io.IOException invalid) {
                    s.status = invalid.getMessage();
                } finally {
                    s.nativeOperationInputs = null;
                }
            } else s.status = "原生操作目标或参数已变化，请重新打开控制器";
            HologramSnapshots.send(s);
            return;
        }
        if (s.job != 1 && s.job != 2
            && !"selectStructure".equals(op)
            && !"configure".equals(op)
            && (HologramBlueprintEditor.isPlanningEdit(op) || construction || "scan".equals(op))) {
            String active = s.virtual ? s.blueprintActiveStructure : s.areaStructureId;
            if (action.hasKey("structureId", 8) && !active.equals(action.getString("structureId"))) {
                s.status = "结构选择已变化，请重新选择编辑目标";
                HologramSnapshots.send(s);
                return;
            }
            if (!lockedScope && action.hasKey("selected", 3)) {
                int selected = action.getInteger("selected");
                if (selected < -1 || (s.capture != null && selected >= s.capture.cells.size())) return;
                s.selected = selected;
            }
            if (!lockedScope && action.hasKey("selectedIndices", 11)) {
                s.selectedIndices.clear();
                for (int index : action.getIntArray("selectedIndices"))
                    if (s.capture != null && index >= 0 && index < s.capture.cells.size()) s.selectedIndices.add(index);
            }
            if (scanScope) {
                if (action.hasKey("scope", 3)) s.scope = action.getInteger("scope");
                if (action.hasKey("layer", 3)) s.layer = action.getInteger("layer");
            }
        }
        if (construction && s.job != 1 && s.job != 2 && HologramStructureProjection.showing(s)) {
            HologramStructureProjection.requestOperationReview(s);
            HologramSnapshots.send(s);
            return;
        }
        if (construction && s.job != 1 && s.job != 2 && !HologramStructureProjection.prepareOperation(s)) {
            HologramSnapshots.send(s);
            return;
        }
        if (s.job != 1 && s.job != 2 && HologramAuthoringWorkflow.unchangedBlueprintAction(s, action, op)) {
            HologramSnapshots.sendUi(s);
            return;
        }
        if (!"build".equals(op) && !"start".equals(op) && !"confirmBlueprintPlacement".equals(op))
            s.forcePlacementReady = false;
        if (HologramBlueprintEditor.isPlanningEdit(op) && !"hatchPreset".equals(op)
            && !"clearHatchPreset".equals(op)
            && s.capture != null
            && s.selected >= 0
            && s.selected < s.capture.cells.size()
            && !HologramSessionPolicy.editableStructureCell(s, s.capture.cells.get(s.selected))) {
            s.status = "该格属于其他结构，请先切换结构";
            HologramSnapshots.send(s);
            return;
        }
        if ("rotateCell".equals(op) && HologramTextWorkflow.rotateSelected(s, action)) return;
        HologramEditState beforeEdit = HologramBlueprintEditor.isPlanningEdit(op) && !"editCopy".equals(op)
            && s.job != 1
            && s.job != 2
                ? new HologramEditState(
                    s,
                    HologramLocalPlanRefresh.sparseOperation(s, op) ? HologramLocalPlanRefresh.selected(s, action)
                        : null)
                : null;
        if (s.virtual && beforeEdit != null
            && !HologramBlueprintEditor.isCellEdit(op)
            && !"hatchPreset".equals(op)
            && !"clearHatchPreset".equals(op)
            && s.capture != null) {
            int selected = action.hasKey("selected", 3) ? action.getInteger("selected") : s.selected;
            if (selected >= 0 && selected < s.capture.cells.size())
                s.virtualEdited.add(HologramValues.position(s.capture.cells.get(selected)));
        }
        if (s.job != 1 && s.job != 2 && "selectStructure".equals(op)) {
            if (action.hasKey("virtualOnly") && (!action.hasKey("virtualOnly", 1) || action.getBoolean("virtualOnly")))
                HologramAreaWorkflow.selectVirtualStructure(s, action);
            else s = HologramAreaWorkflow.selectAreaStructure(s, action.getString("structureId"));
            HologramSnapshots.send(s);
            return;
        }
        if (s.job != 1 && s.job != 2 && "previewPreset".equals(op)) {
            HologramSession previewSource = s;
            String previewId = action.getString("presetId");
            s = HologramPresetWorkflow.editPreset(s, previewId);
            if (s != previewSource && s.virtualPreset != null && previewId.equals(s.virtualPreset.id)) {
                s.openPurpose = "blueprintBrowse";
                s.blueprintEditing = false;
            }
            s.blueprintPreview = true;
            s.open = true;
            HologramSnapshots.send(s);
            return;
        }
        if ("importBlueprint".equals(op) && HologramEditorWorkspaceRegistry.physicalProjection(s)) {
            HologramSession imported = HologramWorkspace.create(player, s.x, s.y, s.z, false, s.side);
            imported.virtual = true;
            HologramWorkspace.PresentationTransition transition = HologramWorkspace.preparePresentation(s, imported);
            if (transition != null && HologramAuthoringWorkflow.blueprintAction(imported, action, op)
                && imported.virtualPreset != null
                && imported.capture != null
                && HologramWorkspace.activatePresentation(transition)) {
                imported.open = true;
                HologramSnapshots.send(imported);
            } else {
                s.status = imported.status;
                HologramSnapshots.send(s);
            }
            return;
        }
        if (s.job != 1 && s.job != 2 && HologramAuthoringWorkflow.blueprintAction(s, action, op)) {
            HologramDraftPersistence.persist(s);
            HologramSnapshots.send(s);
            return;
        }
        if ("settings".equals(op) && s.job != 1 && s.job != 2) {
            HologramActionDispatcher.applySettings(s, action);
        } else if ("savePreset".equals(op) && s.job != 1 && s.job != 2) {
            HologramPresetWorkflow.savePreset(s, action.getString("name"));
        } else if ("loadPreset".equals(op) && s.job != 1 && s.job != 2) {
            HologramPresetWorkflow.loadPreset(s, action.getString("presetId"));
        } else if ("dismissPresetBrowse".equals(op)) {
            HologramProjectorWorkflow.dismissPresetBrowse(s);
            HologramProjectorWorkflow.libraryCloseUi(s);
        } else if ("editPreset".equals(op) && s.job != 1 && s.job != 2) {
            s = HologramPresetWorkflow.editPreset(s, action.getString("presetId"));
        } else if ("updatePreset".equals(op) && s.job != 1 && s.job != 2) {
            HologramPresetWorkflow.saveVirtualPreset(s, action.getString("name"), true);
        } else if ("resetDraft".equals(op) && s.job != 1 && s.job != 2) {
            HologramActionDispatcher.resetDraft(s);
        } else if ("calibrateCurrent".equals(op) && s.job != 1 && s.job != 2) {
            HologramBuildPreparation.calibrateCurrent(s);
        } else if ("rotateVirtual".equals(op)) {
            HologramWorldPlacementWorkflow.rotateVirtual(s, action.getBoolean("vertical"));
        } else if ("lockVirtual".equals(op)) {
            HologramWorldPlacementWorkflow.lockVirtual(player, s.x, s.y, s.z, s.side);
        } else if (HologramBlueprintEditor.isCellEdit(op) || "editUndo".equals(op) || "editRedo".equals(op)) {
            HologramBlueprintEditor.edit(s, action, op);
        } else if ("cancel".equals(op)) {
            HologramArea area = HologramWorkspace.AREAS.get(player.getUniqueID());
            if (area != null) area.importing = false;
            s.job = 4;
            HologramSession.cancelCaptureRetry(s);
            HologramSession.clearPending(s);
            s.status = "已取消";
        } else if ("scan".equals(op) && s.job != 1 && s.job != 2) {
            // A newly accepted server scan owns session/uiSequence, not a completed library save's token.
            s.blueprintClientTaskToken = 0;
            if (operationPreflight && action.getBoolean("operationPreflight")
                && HologramEditorWorkspaceRegistry.physicalProjection(s))
                HologramStructureProjection.requestOperationReview(s);
            else HologramBuildPreparation.scan(s);
        } else if ("configure".equals(op) && s.job != 1 && s.job != 2) {
            if (!configure(s, action)) {
                HologramSnapshots.send(s);
                return;
            }
        } else if ("build".equals(op) && s.job != 1 && s.job != 2) {
            // A valid confirmation has its own sequence; keep a stock/permission refusal in this review.
            if (lockedScope) s.operationReviewSequence = s.uiSequence;
            HologramBuildPreparation.reviewedBuild(s, action);
        } else if ("removePosition".equals(op) && s.job != 1 && s.job != 2) {
            int index = action.getInteger("selected");
            if (s.capture != null && index >= 0 && index < s.capture.cells.size()) {
                HologramCapture.Cell cell = s.capture.cells.get(index);
                s.coordinatePins.remove(HologramValues.position(cell));
                s.manualPositions.remove(HologramValues.position(cell));
                s.pins.remove(index);
                if (s.autoTargets.containsKey(index))
                    s.suppressedAuto.add(HologramValues.position(s.capture.cells.get(index)));
                HologramBuildPreparation.scan(s);
                s.status = "位置覆盖已清除，已恢复结构默认目标";
            }
        } else if ("addPosition".equals(op) && s.job != 1 && s.job != 2) {
            HologramBlueprintEditor.addPosition(s, action);
        } else if ("start".equals(op) && s.job != 1 && s.job != 2) {
            if (s.virtual && (!s.virtualPlacement || !s.virtualLocked || s.mode == 2))
                s.status = "请先放置蓝图并右击确定位置，虚拟预设不能拆除";
            else if (s.capturePending) s.status = "正在采集完整结构，请等待自动重试回执";
            else if (s.capture == null || s.capture.incomplete) s.status = "该机器无法完整安全采集，请使用原版提示或搭建";
            else if (!HologramSessionPolicy.wholeBlueprintPlacement(s) && (s.scope == 2 || s.scope == 3)
                && (s.selected < 0 || s.selected >= s.capture.cells.size())) s.status = "请先选择施工范围的结构格";
            else if (!HologramSessionPolicy.wholeBlueprintPlacement(s) && s.scope == 3
                && s.capture.cells.get(s.selected).family.isEmpty()) s.status = "选中格没有安全同族适配，请使用单格范围";
            else if (!s.virtual && s.machine.getExtendedFacing()
                .ordinal() != s.facing) {
                    HologramBuildPreparation.scan(s);
                    s.status = "控制器朝向已变化，请重新确认计划";
                } else if (action.getLong("planRevision") != s.planRevision) s.status = "确认计划已过期，请重新核对差分";
            else if (!HologramPlanPolicy.planCurrent(s)) {
                HologramResourcePlanner.refreshPlan(s);
                s.status = "现场已变化，请重新确认更新后的差分";
            } else {
                if (!HologramPlanPolicy.constructionAllowed(s)) {
                    HologramSnapshots.send(s);
                    return;
                }
                if (!s.virtual) s.jobVoucherRequested = false;
                HologramPlacementJobs.start(s, action);
            }
        } else if ("native".equals(op) && s.job != 1 && s.job != 2) {
            if (s.mode == 0) HologramBuildPreparation.reviewedBuild(s, action);
            else s.status = "原版搭建只用于建造模式";
        } else if ("hints".equals(op)) {
            s.hints = true;
            s.status = "显示原版结构提示";
        } else if (("customPin".equals(op) || "clearPin".equals(op)) && s.job != 1 && s.job != 2) {
            int index = action.getInteger("selected");
            if (s.capturePending || s.capture == null || index < 0 || index >= s.capture.cells.size())
                s.status = "请先选择完整采集中的结构格";
            else if ("clearPin".equals(op)) {
                HologramBlueprintEditor.edit(s, action, "restoreCell");
            } else {
                int slot = action.getInteger("inventorySlot");
                ItemStack sample = slot < 0 || slot >= player.inventory.mainInventory.length ? null
                    : player.inventory.mainInventory[slot];
                HologramCapture.Cell cell = s.capture.cells.get(index);
                if (s.mode == 2) s.status = "拆除模式不接受建造目标，请先切换模式";
                else if (!expectedSampleMatches(action, sample)) s.status = "库存样本已变化，请重新选择；选区未修改";
                else if (sample == null || sample.stackSize < 1 || cell.anchor) s.status = "库存样本或目标格无效";
                else if (!HologramCellPolicy.acceptableSample(s, cell, sample)) s.status = "该库存物品不是可放置方块或有效 GT 机器";
                else {
                    ItemStack pin = sample.copy();
                    pin.stackSize = 1;
                    try {
                        HologramBlueprintEditor.pinSelection(s, action, index, pin);
                        s.status = "库存样本已应用到所选 " + s.selectedIndices.size() + " 格；点击施工才扣材料";
                    } catch (java.io.IOException rejected) {
                        s.status = rejected.getMessage();
                    }
                }
            }
        } else if ("sourcePin".equals(op) && s.job != 1 && s.job != 2) {
            int index = action.getInteger("selected"), choice = action.getInteger("choice");
            if (s.capturePending || s.capture == null
                || s.capture.incomplete
                || index < 0
                || index >= s.capture.cells.size()
                || choice < 0
                || choice >= s.materialChoices.size()) {
                s.status = "来源目录或目标位置已失效，请重新选择";
            } else {
                HologramCapture.Cell cell = s.capture.cells.get(index);
                ItemStack pin = s.materialChoices.get(choice)
                    .copy();
                pin.stackSize = 1;
                if (s.mode == 2) s.status = "拆除模式不接受建造目标";
                else if (!expectedSampleMatches(action, pin)) s.status = "来源目录已变化，请重新选择样本；选区未修改";
                else if (!HologramCellPolicy.acceptableSample(s, cell, pin)) s.status = "该来源物品不是有效放置目标";
                else if (!HologramMaterialAccess.materialSource(s)
                    .takeOne(pin, true)) s.status = "来源物品已不可用，请刷新后重选";
                else {
                    try {
                        HologramBlueprintEditor.pinSelection(s, action, index, pin);
                        s.status = "来源样本已应用到所选 " + s.selectedIndices.size() + " 格；点击施工才扣材料";
                    } catch (java.io.IOException rejected) {
                        s.status = rejected.getMessage();
                    }
                }
            }
        } else if ("hatchPreset".equals(op) && s.job != 1 && s.job != 2) {
            int tier = action.getInteger("tier");
            if (tier < 0 || tier >= gregtech.api.enums.GTValues.VN.length || s.capture == null || s.capture.incomplete)
                s.status = "电压等级或完整结构无效";
            else {
                s.allocationsFrozen = false;
                s.frozenAutoTargets.clear();
                s.hatchTier = tier;
                s.hatchDowngrade = action.getBoolean("downgrade");
                s.presetEnabled = true;
                s.presetPaused = false;
                s.scope = 0;
                s.noHatches = false;
                s.suppressedAuto.clear();
                for (HologramCapture.Cell cell : s.capture.cells) cell.candidates = null;
                HologramResourcePlanner.refreshPlan(s);
                s.status = s.presetReason;
            }
        } else if ("clearHatchPreset".equals(op) && s.job != 1 && s.job != 2) {
            s.allocationsFrozen = false;
            s.frozenAutoTargets.clear();
            s.presetEnabled = false;
            s.presetPaused = true;
            s.autoTargets.clear();
            s.suppressedAuto.clear();
            HologramResourcePlanner.refreshPlan(s);
            s.status = "整机预设已撤销，已有仓室与手选目标保留";
        } else if ("hatchFacing".equals(op) && s.job != 1 && s.job != 2) {
            int index = action.getInteger("selected"), direction = action.getInteger("facing");
            if (s.capture == null || index < 0 || index >= s.capture.cells.size()) s.status = "请先选择仓室格";
            else {
                HologramCapture.Cell cell = s.capture.cells.get(index);
                boolean legal = direction == -1;
                for (int allowed : HologramCellPolicy
                    .legalFacings(s, cell, HologramCellPolicy.targetFor(s, cell, index)))
                    if (allowed == direction) legal = true;
                if (cell.anchor || !legal) s.status = "控制器受保护，或该仓室不支持所选方向";
                else {
                    HologramResourcePlanner.freezeAllocations(s);
                    if (direction == -1) s.facingPins.remove(HologramValues.position(cell));
                    else s.facingPins.put(HologramValues.position(cell), direction);
                    HologramBlueprintEditor.refreshEdited(s, java.util.Collections.singleton(index));
                    s.status = direction == -1 ? "已恢复自动朝向" : "仓室朝向已指定，施工时生效";
                }
            }
        } else if ("pin".equals(op) && s.job != 1 && s.job != 2) {
            if (s.capturePending) {
                s.status = "正在采集中，请等待完整结构后选择具体目标";
                HologramSnapshots.send(s);
                return;
            }
            int index = action.getInteger("selected"),
                choice = action.hasKey("choiceindex") ? action.getInteger("choiceindex") : action.getInteger("choice");
            if (s.capture != null && index >= 0 && index < s.capture.cells.size()) {
                List<ItemStack> options = HologramCellPolicy.candidates(s, s.capture.cells.get(index));
                if (choice >= 0 && choice < options.size()) {
                    HologramCapture.Cell cell = s.capture.cells.get(index);
                    ItemStack chosen = options.get(choice);
                    if (cell.anchor) s.status = "控制器始终受保护";
                    else if (s.mode == 2) s.status = "拆除模式不接受建造目标";
                    else {
                        try {
                            HologramBlueprintEditor.pinSelection(s, action, index, chosen);
                            s.status = "目标已指定；点击施工才会扣材料并放置";
                        } catch (java.io.IOException invalid) {
                            s.status = invalid.getMessage();
                        }
                    }
                }
            }
        } else if (s.job == 2 && ("scan".equals(op) || "configure".equals(op) || "native".equals(op)))
            s.status = "暂停任务保留进度；请先取消再改变配置或重新扫描";
        if (s.job != 1 && s.job != 2
            && ("configure".equals(op) || "customPin".equals(
                op) || "sourcePin".equals(op) || "pin".equals(op) || "addPosition".equals(op) || "clearPin".equals(op)))
            HologramMaterialAccess.refreshMaterialChoices(s);
        if (beforeEdit != null && !beforeEdit.sameAs(beforeEdit.current(s))) {
            HologramBlueprintEditor.remember(s.undoEdits, beforeEdit);
            s.redoEdits.clear();
            if (!HologramStructureProjection.showing(s) && (beforeEdit.sparseIndices == null
                || !HologramLocalPlanRefresh.editedSource(s, beforeEdit.sparseIndices)))
                HologramAuthoringWorkflow.blueprintEdited(s, "geometry");
        }
        HologramDraftPersistence.persist(s);
        HologramSnapshots.send(s);
    }

    private static boolean ownsAction(HologramSession s, EntityPlayerMP player, NBTTagCompound action) {
        return s != null && s.player == player
            && !s.cancelled
            && s.id.equals(action.getString("session"))
            && (!action.hasKey("editorWorkspaceEpoch") || action.hasKey("editorWorkspaceEpoch", 4)
                && action.getLong("editorWorkspaceEpoch") == s.editorWorkspaceEpoch);
    }

    /** Old clients omit the proof. New clients bind the chosen sample, while the server still owns the target. */
    private static boolean expectedSampleMatches(NBTTagCompound action, ItemStack actual) {
        if (!action.hasKey("expectedSample")) return true;
        return action.hasKey("expectedSample", 10)
            && HologramValues.same(ItemStack.loadItemStackFromNBT(action.getCompoundTag("expectedSample")), actual);
    }

    private static boolean validNativeOperationOptions(HologramSession s, NBTTagCompound action) {
        if (!action.getBoolean("operationPreflight") || !action.hasKey("nativeOperationOpenId", 4)
            || s.controllerOpenId <= 0
            || action.getLong("nativeOperationOpenId") != s.controllerOpenId
            || !action.hasKey("mode", 3)
            || action.getInteger("mode") < 0
            || action.getInteger("mode") > 2
            || action.getInteger("mode") == 0 && !action.hasKey(HologramNativeOperationChoices.KEY, 9)
            || !action.hasKey("main", 3)
            || !action.hasKey("channels", 10)
            || !action.hasKey("noHatches", 1)
            || !action.hasKey("facing", 3)
            || !action.hasKey("scope", 3)
            || !action.hasKey("layer", 3)
            || !action.hasKey("selected", 3)
            || !action.hasKey("selectedIndices", 11)
            || action.hasKey("hatchProfile")
            || action.hasKey("applyHatchPreset")
            || action.hasKey(HologramStockNativeWire.HATCH_PLACEMENT_CHOICES)
            || !HologramEditorWorkspaceRegistry.physicalProjection(s)
            || s.capture == null) return false;
        int max = s.capture.cells.size(), selected = action.getInteger("selected");
        int[] indices = action.getIntArray("selectedIndices");
        if (selected < -1 || selected >= max
            || indices.length > max
            || action.getInteger("scope") >= 2 && selected < 0 && indices.length == 0
            || action.getInteger("scope") == 3 && selected < 0) return false;
        for (int index : indices) if (index < 0 || index >= max) return false;
        return true;
    }

    /** Explicit Area authoring is a source read. The former construction review used it as a destination read. */
    private static boolean retiredSiteAction(HologramSession s, String op) {
        if ("openController".equals(op)) return true;
        if (s.selectionController != null && s.virtualPlacement
            && ("confirmBlueprintPlacement".equals(op) || "rotateVirtual".equals(op)
                || "orderMissingMaterials".equals(op)))
            return false;
        if (s.virtual && s.virtualPlacement) return switch (op) {
            case "build", "start", "native", "confirmBlueprintPlacement", "lockVirtual", "rotateVirtual", "scan", "configure", "settings", "orderMissingMaterials" -> true;
            default -> false;
        };
        if (!HologramEditorWorkspaceRegistry.physicalProjection(s)) return false;
        return switch (op) {
            case "build", "start", "native", "confirmBlueprintPlacement", "calibrateCurrent", "orderMissingMaterials", "scan", "captureIntent", "configure", "removePosition", "resetDraft" -> true;
            default -> false;
        };
    }

    /** Selection and scope changes refresh the diff without redistributing existing automatic targets. */
    static boolean configure(HologramSession s, NBTTagCompound action) {
        return configure(s, action, false);
    }

    private static boolean configure(HologramSession s, NBTTagCompound action, boolean operationPreflight) {
        String activeStructure = s.virtual ? s.blueprintActiveStructure : s.areaStructureId;
        if (action.hasKey("structureId", 8) && !activeStructure.equals(action.getString("structureId"))) {
            s.status = "结构选择已变化，请重新打开参数面板";
            return false;
        }
        if (s.virtual && action.getInteger("mode") == 2) {
            s.status = "虚拟预设不支持拆除；请先建立实体控制器";
            return false;
        }
        int requestedFacing = action.getInteger("facing");
        if (!action.hasKey("main", 3) || action.getInteger("main") < 1
            || !HologramSessionPolicy.validChannels(action.getCompoundTag("channels"))
            || (s.capabilities != null
                && !s.capabilities.validConfiguration(action.getInteger("main"), action.getCompoundTag("channels")))
            || action.getInteger("mode") < 0
            || action.getInteger("mode") > 2
            || action.getInteger("scope") < 0
            || action.getInteger("scope") > 3
            || action.getInteger("layer") < -128
            || action.getInteger("layer") > 128
            || (s.machine != null && requestedFacing != s.machine.getExtendedFacing()
                .ordinal())) {
            s.status = "参数无效，配置未修改";
            return false;
        }
        if (action.hasKey(HologramStockNativeWire.HATCH_PLACEMENT_CHOICES)) {
            if (operationPreflight || !action.hasKey(HologramStockNativeWire.HATCH_PLACEMENT_CHOICES, 9)
                || !action.hasKey("planRevision", 4)
                || action.getLong("planRevision") != s.planRevision
                || action.getInteger("main") != s.main
                || !action.getCompoundTag("channels")
                    .equals(s.channels)
                || s.mode == 2
                || action.hasKey("applyHatchPreset")
                || action.hasKey("hatchProfile")) {
                s.status = "结构目标已变化，请重新打开仓室预设后应用";
                return false;
            }
            try {
                HologramBlueprintEditor
                    .applyHatchPlacement(s, action.getTagList(HologramStockNativeWire.HATCH_PLACEMENT_CHOICES, 10));
            } catch (java.io.IOException invalid) {
                s.status = invalid.getMessage();
                return false;
            }
            s.configurationAcceptedSequence = action.getLong("uiSequence");
            return true;
        }
        java.util.Map<Integer, ItemStack> hatchTargets = null;
        String selectionResult = null;
        if (action.hasKey("hatchProfile", 10) || action.hasKey("applyHatchPreset", 1)) {
            if (action.getInteger("main") != s.main || !action.getCompoundTag("channels")
                .equals(s.channels)
                || action.getInteger("mode") != s.mode
                || s.capture == null
                || s.capture.incomplete
                || s.capturePending) {
                s.status = "结构参数已变化，请重新打开仓室预设后应用";
                return false;
            }
            int tier = action.getInteger("hatchTier");
            if (tier < 0 || tier >= gregtech.api.enums.GTValues.VN.length || s.virtual || s.mode == 2) {
                s.status = "此模式或仓室等级不能应用预设";
                return false;
            }
            if (action.hasKey("hatchProfile", 10)) {
                try {
                    NBTTagCompound profile = action.getCompoundTag("hatchProfile");
                    var selection = HologramHatchProfiles.selection(s, profile);
                    hatchTargets = selection.targets();
                    selectionResult = selection.reason();
                } catch (java.io.IOException invalid) {
                    s.status = "仓室搭配未应用：" + invalid.getMessage();
                    return false;
                }
            } else if (!s.presetAvailable) {
                s.status = "此结构没有完整声明的仓室配额，不能生成基础预设";
                return false;
            }
        }
        boolean geometryChanged = s.main != action.getInteger("main")
            || !s.channels.equals(action.getCompoundTag("channels"))
            || s.noHatches != action.getBoolean("noHatches")
            || (s.machine != null && s.facing != s.machine.getExtendedFacing()
                .ordinal());
        if (geometryChanged && s.virtual
            && !HologramVirtualStructureEditing.prepare(
                s,
                action.getInteger("main"),
                action.getCompoundTag("channels"),
                action.getBoolean("noHatches")))
            return false;
        if (geometryChanged) {
            s.allocationsFrozen = false;
            s.frozenAutoTargets.clear();
        }
        if (s.main != action.getInteger("main")) s.mainExplicit = true;
        s.main = action.getInteger("main");
        s.channels = HologramSessionPolicy.boundedChannels(action.getCompoundTag("channels"));
        s.noHatches = action.getBoolean("noHatches");
        HologramBlueprintData.saveStructureConfiguration(s);
        if (s.virtual && !s.blueprintActiveStructure.isEmpty())
            HologramBlueprintData.loadStructureConfiguration(s, s.blueprintActiveStructure);
        if (action.hasKey("materialMain")) s.materialSettings.main = action.getBoolean("materialMain");
        if (action.hasKey("materialContainers"))
            s.materialSettings.containers = action.getBoolean("materialContainers");
        if (action.hasKey("materialMe")) s.materialSettings.me = action.getBoolean("materialMe");
        if (action.hasKey("materialPriority"))
            s.materialSettings.priority = HologramValues.clamp(action.getInteger("materialPriority"), 0, 2);
        s.materialContext = null;
        s.mode = HologramValues.clamp(action.getInteger("mode"), 0, 2);
        s.scope = HologramValues.clamp(action.getInteger("scope"), 0, 3);
        s.layer = HologramValues.clamp(action.getInteger("layer"), -128, 128);
        s.selected = action.getInteger("selected");
        if (action.hasKey("hatchProfile", 10) || action.getBoolean("applyHatchPreset")) {
            s.hatchTier = action.getInteger("hatchTier");
            s.hatchDowngrade = action.getBoolean("hatchDowngrade");
            s.presetEnabled = true;
            s.presetPaused = false;
            s.noHatches = false;
            s.scope = 0;
            s.suppressedAuto.clear();
            s.autoTargets.clear();
            s.frozenAutoTargets.clear();
            s.allocationsFrozen = hatchTargets != null;
            for (HologramCapture.Cell cell : s.capture.cells) cell.candidates = null;
            if (hatchTargets != null) {
                hatchTargets.forEach(
                    (index, target) -> s.frozenAutoTargets
                        .put(HologramValues.position(s.capture.cells.get(index)), target.copy()));
            }
        }
        if (action.hasKey("selectedIndices", 11)) {
            s.selectedIndices.clear();
            for (int index : action.getIntArray("selectedIndices"))
                if (s.capture != null && index >= 0 && index < s.capture.cells.size()) s.selectedIndices.add(index);
        }
        if (operationPreflight) return true; // The native operation review recaptures once with these settings.
        if (geometryChanged || s.capturePending) HologramBuildPreparation.scan(s);
        else {
            s.job = 0;
            HologramResourcePlanner.refreshPlan(s);
        }
        if (hatchTargets != null) {
            s.presetSupported = true;
            s.presetReason = selectionResult == null ? "自定义仓室搭配已满足声明配额；原机成型约束仍由原机判断，施工时仍核对权限、材料与现场" : selectionResult;
            s.status = s.presetReason;
        }
        if (!action.getBoolean("applyHatchPreset") || s.presetSupported)
            s.configurationAcceptedSequence = action.getLong("uiSequence");
        if (action.getBoolean("applyHatchPreset")) s.status = s.presetReason;
        return true;
    }

    static void resetDraft(HologramSession s) {
        HologramAuthoringWorkflow.clearSourceSwitch(s);
        s.processingSource = null;
        s.processingPolicy = null;
        s.processingReviewed = false;
        s.processingWorkflowStarted = false;
        s.blueprintDirty = true;
        s.decorLedger = new HologramDecorMaterials.Ledger();
        HologramDraftPersistence.clearDraft(s);
        if (s.virtual) HologramBlueprintProjection.populateVirtual(s);
        else HologramBuildPreparation.scan(s);
        s.status = "已恢复默认规划；现场方块、设备和库存保持现状";
    }

    static void applySettings(HologramSession s, NBTTagCompound action) {
        if (action.hasKey("materialMain")) s.materialSettings.main = action.getBoolean("materialMain");
        if (action.hasKey("materialContainers"))
            s.materialSettings.containers = action.getBoolean("materialContainers");
        if (action.hasKey("materialMe")) s.materialSettings.me = action.getBoolean("materialMe");
        if (action.hasKey("materialPriority"))
            s.materialSettings.priority = HologramValues.clamp(action.getInteger("materialPriority"), 0, 2);
        if (action.hasKey("hatchDowngrade")) s.hatchDowngrade = action.getBoolean("hatchDowngrade");
        if (action.hasKey("recoveryDestination")) s.materialSettings.recoveryDestination = HologramValues
            .clamp(action.getInteger("recoveryDestination"), 0, 2);
        if (action.hasKey("selectedPresetId")) try {
            String id = action.getString("selectedPresetId");
            if (!id.isEmpty() && HologramLibraryFacade.get(s.player, id) == null)
                throw new java.io.IOException("预设不存在");
            boolean changed = !id.equals(HologramSessionPolicy.selectedPreset(s));
            HologramSessionPolicy.currentTool(s)
                .getTagCompound()
                .setString(HologramSessionKeys.SELECTED_PRESET, id);
            if (changed && !id.isEmpty()) HologramPresetWorkflow.presetGuidance(s, "蓝图已选定；点击放置进入位置预览，或打开蓝图继续编辑。");
        } catch (java.io.IOException invalid) {
            s.status = "预设选择未保存：" + invalid.getMessage();
            return;
        }
        ItemStack tool = HologramSessionPolicy.currentTool(s);
        // This Settings action explicitly changes the tool's default; a hatch plan has its own copy.
        if (tool != null && action.hasKey("hatchDowngrade")) {
            if (!tool.hasTagCompound()) tool.setTagCompound(new NBTTagCompound());
            tool.getTagCompound()
                .setBoolean("gtitHologramDowngrade", s.hatchDowngrade);
        }
        if (tool != null && tool.hasTagCompound()
            && tool.getTagCompound()
                .hasKey(HologramSessionKeys.DRAFT, 10)) {
            NBTTagCompound draft = HologramDraftPersistence.storedDraft(s, tool);
            HologramDraftPersistence.updateDraftSettings(draft, s.materialSettings, s.hatchDowngrade);
            if (draft.hasKey("controllerType", 8)) HologramDraftStorage.get(s.player.worldObj)
                .put(
                    HologramDraftPersistence.legacyDraftKey(s) + ":"
                        + draft.getInteger("dimension")
                        + ":"
                        + draft.getInteger("x")
                        + ":"
                        + draft.getInteger("y")
                        + ":"
                        + draft.getInteger("z")
                        + ":"
                        + draft.getString("controllerType"),
                    draft);
        }
        s.materialContext = null;
        if (s.capture != null && !HologramEditorWorkspaceRegistry.physicalProjection(s))
            HologramResourcePlanner.refreshPlan(s);
        s.status = "设置已保存到当前投影仪";
    }
}
