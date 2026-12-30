// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import net.minecraft.nbt.NBTTagCompound;

import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.ServerObservation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Stage;

/** One editable native target and an independently server-observed machine state. */
final class HologramNativeControllerState {

    private static final java.util.concurrent.atomic.AtomicLong NEXT_TARGET_REVISION = new java.util.concurrent.atomic.AtomicLong();
    private long targetRevision = NEXT_TARGET_REVISION.incrementAndGet();
    private long formationRevision;
    private boolean observed;
    private boolean targetReady;
    private boolean formedReadOnly;
    private Stage stage = Stage.UNKNOWN;
    private Operation action = Operation.BUILD;
    private String reason = projectorOr("native.ui.reading_server_structure_state", "正在读取服务器结构状态。");
    private String formedActionReason = "";
    private String targetReason = projectorOr("native.ui.updating_the_complete_target", "正在更新当前完整目标。");

    long targetRevision() {
        return targetRevision;
    }

    Operation action() {
        return action;
    }

    Stage stage() {
        return stage;
    }

    boolean hasVerifiedStage() {
        return observed && stage != Stage.UNKNOWN && reason.isEmpty();
    }

    boolean formedReadOnly() {
        return formedReadOnly;
    }

    void targetChanged() {
        targetRevision = NEXT_TARGET_REVISION.incrementAndGet();
        targetReady = false;
        targetReason = projectorOr("native.ui.updating_the_complete_target", "正在更新当前完整目标。");
    }

    void targetReady() {
        targetReady = true;
        targetReason = "";
        if (!observed) reason = projectorOr("native.ui.reading_server_structure_state", "正在读取服务器结构状态。");
    }

    void targetFailed(String failure) {
        targetReady = false;
        targetReason = failure;
    }

    void assumeLocalUnformed() {
        observed = true;
        stage = Stage.UNFORMED;
        action = Operation.BUILD;
        formedReadOnly = false;
        formationRevision = 0;
        formedActionReason = "";
        reason = "";
        targetReady = false;
        targetReason = projectorOr("native.ui.reading_the_local_native_structure", "正在读取本地标准结构…");
    }

    void invalidateObservation() {
        observed = false;
        targetReady = false;
        formedReadOnly = false;
        formationRevision = 0;
        formedActionReason = "";
        stage = Stage.UNKNOWN;
        action = Operation.BUILD;
        reason = projectorOr("native.ui.reading_server_structure_state", "正在读取服务器结构状态。");
    }

    void observationFailed(String failure) {
        invalidateObservation();
        reason = failure.isEmpty()
            ? projectorOr("native.ui.server_structure_state_unavailable_please_retry_shortly", "未取得服务器结构状态，请稍候重试。")
            : failure;
    }

    boolean observe(ServerObservation observation) {
        return observation != null && observe(observation, observation.siteSettings());
    }

    boolean observe(ServerObservation observation, NBTTagCompound siteSettings) {
        if (observation == null || observation.targetRevision() != targetRevision) return false;
        observed = true;
        stage = observation.stage();
        formedReadOnly = stage == Stage.FORMED && siteSettings.getBoolean(HologramStockNativeWire.FORMED_READ_ONLY);
        formationRevision = stage == Stage.FORMED ? siteSettings.getLong(HologramStockNativeWire.FORMATION_REVISION)
            : 0;
        formedActionReason = stage == Stage.FORMED ? observation.formedActionReason() : "";
        reason = observation.reason();
        if (!allowed(stage, action)) action = stage == Stage.FORMED ? Operation.REPLACE : Operation.BUILD;
        return true;
    }

    boolean select(Operation next) {
        if (!selectionBlocker(next).isEmpty()) return false;
        action = next;
        return true;
    }

    String selectionBlocker(Operation next) {
        if (!observed || stage == Stage.UNKNOWN) return reason.isEmpty()
            ? projectorOr("native.ui.server_structure_state_has_not_been_received", "尚未取得服务器结构状态。")
            : HologramNativeUiText.reason(reason);
        if (!reason.isEmpty()) return HologramNativeUiText.reason(reason);
        if (allowed(stage, next)) return "";
        return stage == Stage.FORMED ? projectorOr("native.ui.the_structure_is_formed_use_replace", "结构已成型，请使用替换。")
            : projectorOr("native.ui.the_structure_is_incomplete_use_build", "结构尚未成型，请使用建造。");
    }

    String blocker(Operation next) {
        String selection = selectionBlocker(next);
        if (selection.isEmpty() && next == Operation.REPLACE && formedReadOnly)
            return projectorOr("native_common.preview.read_only", "只读预览");
        if (!selection.isEmpty() || targetReady) return selection;
        return targetReason.isEmpty() ? projectorOr("native.ui.updating_the_complete_target", "正在更新当前完整目标。")
            : HologramNativeUiText.reason(targetReason);
    }

    static boolean allowed(Stage stage, Operation action) {
        return switch (stage) {
            case CONTROLLER_ONLY, UNFORMED -> action == Operation.BUILD;
            case FORMED -> action == Operation.REPLACE || action == Operation.DEMOLISH;
            default -> false;
        };
    }

    boolean canPrepareBuild() {
        return observed && reason.isEmpty() && allowed(stage, Operation.BUILD);
    }

    static String label(Operation action) {
        return switch (action) {
            case BUILD -> projectorOr("native.ui.build", "建造");
            case REPLACE -> projectorOr("native.ui.replace", "替换");
            case DEMOLISH -> projectorOr("native.ui.demolish", "拆除");
        };
    }

    static String confirmationLabel(Operation action) {
        return projectorOr("native.confirm_action", "确认%1$s", label(action));
    }

    static String reviewLabel(Operation action) {
        return projectorOr("native.review_action", "核对并确认%1$s", label(action));
    }

    String confirmationLabel() {
        return confirmationLabel(action);
    }

    String reviewLabel() {
        return reviewLabel(action);
    }

    String statusCaption() {
        if (stage == Stage.UNKNOWN && !reason.isEmpty()) return HologramNativeUiText.reason(reason);
        String status = switch (stage) {
            case CONTROLLER_ONLY -> projectorOr("native.ui.controller_only", "仅控制器");
            case UNFORMED -> projectorOr("native.ui.structure_incomplete", "结构未成型");
            case FORMED -> projectorOr("native.ui.structure_formed", "结构已成型");
            default -> projectorOr("native.ui.reading_server_structure_state_14", "正在读取服务器结构状态");
        };
        if (!formedActionReason.isEmpty()) status += " · " + HologramNativeUiText.reason(formedActionReason);
        if (action != Operation.DEMOLISH) {
            if (formedReadOnly) status += " · " + projectorOr("native_common.preview.read_only", "只读预览");
            else if (!targetReason.isEmpty()) status += " · " + HologramNativeUiText.reason(targetReason);
        }
        if (!reason.isEmpty() && (stage != Stage.UNKNOWN
            || !projectorOr("native.ui.reading_server_structure_state", "正在读取服务器结构状态。").equals(reason)))
            status += " · " + HologramNativeUiText.reason(reason);
        return status;
    }

    static int legacyMode(Operation action) {
        return action == Operation.REPLACE ? 1 : action == Operation.DEMOLISH ? 2 : 0;
    }

    NBTTagCompound metadata() {
        NBTTagCompound result = new NBTTagCompound();
        result.setInteger("nativeAction", action.uiIndex());
        result.setInteger("mode", legacyMode(action));
        result.setString("nativeStage", stage.name());
        result.setBoolean(HologramStockNativeWire.FORMED_READ_ONLY, formedReadOnly);
        result.setLong(HologramStockNativeWire.FORMATION_REVISION, formationRevision);
        result.setLong("nativeTargetRevision", targetRevision);
        result.setBoolean("nativeTargetReady", targetReady);
        result.setString("nativeObservationReason", reason);
        result.setString("nativeTargetReason", targetReason);
        return result;
    }
}
