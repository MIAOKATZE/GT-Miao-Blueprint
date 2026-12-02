// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;
import static com.miaokatze.gtmb.hologram.HologramStockNativeWire.FORMED_COIL_SETTING;

import net.minecraft.nbt.NBTTagCompound;

import com.miaokatze.gtmb.hologram.HologramCoilTiers;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.ServerObservation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Stage;

/** One editable native target and an independently server-observed machine state. */
final class HologramNativeControllerState {

    private static final java.util.concurrent.atomic.AtomicLong NEXT_TARGET_REVISION = new java.util.concurrent.atomic.AtomicLong();
    private long targetRevision = NEXT_TARGET_REVISION.incrementAndGet();
    private boolean observed;
    private boolean targetReady;
    private int formedCoilSetting;
    private int coilReplacements;
    private Stage stage = Stage.UNKNOWN;
    private Operation action = Operation.BUILD;
    private String reason = projectorOr("native.ui.reading_server_structure_state", "正在读取服务器结构状态。");
    private String targetReason = projectorOr("native.ui.updating_the_complete_target", "正在更新当前完整目标。");

    long targetRevision() {
        return targetRevision;
    }

    Operation action() {
        return action;
    }

    int formedCoilSetting() {
        return formedCoilSetting;
    }

    boolean canSelectCoilReplacement() {
        return observed && stage == Stage.FORMED && formedCoilSetting > 0;
    }

    void coilTargetReady(int replacements) {
        coilReplacements = replacements;
        targetReady();
    }

    static String coilChooseTier() {
        return projectorOr("native.coil.choose_other_tier", "请选择不同的线圈档位。");
    }

    void targetChanged() {
        targetRevision = NEXT_TARGET_REVISION.incrementAndGet();
        targetReady = false;
        coilReplacements = 0;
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

    void invalidateObservation() {
        observed = false;
        stage = Stage.UNKNOWN;
        formedCoilSetting = 0;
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
        if (observation == null || observation.targetRevision() != targetRevision) return false;
        observed = true;
        stage = observation.stage();
        reason = observation.reason();
        var settings = observation.siteSettings();
        int coilSetting = settings.hasKey(FORMED_COIL_SETTING, 3) ? settings.getInteger(FORMED_COIL_SETTING) : 0;
        formedCoilSetting = stage == Stage.FORMED && validCoilSetting(coilSetting) ? coilSetting : 0;
        return true;
    }

    static boolean validCoilSetting(int value) {
        return HologramCoilTiers.valid(value);
    }

    boolean select(Operation next) {
        if (next == Operation.REPLACE ? !canSelectCoilReplacement() : !blocker(next).isEmpty()) return false;
        action = next;
        return true;
    }

    String blocker(Operation next) {
        boolean coil = next == Operation.REPLACE && action == next && canSelectCoilReplacement();
        if (next != Operation.BUILD && !coil) return projectorOr("native.ui.construction_action_paused", "整机替换和拆除已暂停。");
        if (!targetReady)
            return targetReason.isEmpty() ? projectorOr("native.ui.updating_the_complete_target", "正在更新当前完整目标。")
                : HologramNativeUiText.reason(targetReason);
        if (!observed || stage == Stage.UNKNOWN) return reason.isEmpty()
            ? projectorOr("native.ui.server_structure_state_has_not_been_received", "尚未取得服务器结构状态。")
            : HologramNativeUiText.reason(reason);
        if (!reason.isEmpty()) return HologramNativeUiText.reason(reason);
        if (coil) return coilReplacements == 16 ? "" : coilChooseTier();
        if (allowed(stage, next)) return "";
        return projectorOr("native.ui.formed_target_preview", "机器已成型，可查看目标。");
    }

    static boolean allowed(Stage stage, Operation action) {
        return action == Operation.BUILD && (stage == Stage.CONTROLLER_ONLY || stage == Stage.UNFORMED);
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
        return action == Operation.REPLACE && canSelectCoilReplacement() ? projectorOr("native.coil.confirm", "确认替换线圈")
            : confirmationLabel(action);
    }

    String reviewLabel() {
        return action == Operation.REPLACE && canSelectCoilReplacement() ? projectorOr("native.coil.review", "核对线圈材料")
            : reviewLabel(action);
    }

    String statusCaption() {
        String status = switch (stage) {
            case CONTROLLER_ONLY -> projectorOr("native.ui.controller_only", "仅控制器");
            case UNFORMED -> projectorOr("native.ui.structure_incomplete", "结构未成型");
            case FORMED -> projectorOr("native.ui.structure_formed", "结构已成型");
            default -> projectorOr("native.ui.reading_server_structure_state_14", "正在读取服务器结构状态");
        };
        if (!targetReason.isEmpty()) status += " · " + HologramNativeUiText.reason(targetReason);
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
        result.setLong("nativeTargetRevision", targetRevision);
        result.setBoolean("nativeTargetReady", targetReady);
        result.setString("nativeObservationReason", reason);
        result.setString("nativeTargetReason", targetReason);
        return result;
    }
}
