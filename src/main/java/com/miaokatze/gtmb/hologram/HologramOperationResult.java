// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.hologram;

import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ChatComponentTranslation;

import com.github.bsideup.jabel.Desugar;

/** One localized chat receipt per operation, measured from request/task creation through its terminal state. */
public final class HologramOperationResult {

    private static final Pattern REPLACEMENT_POSITION = Pattern.compile(" ([(]-?[0-9]+, -?[0-9]+, -?[0-9]+[)])[。]?$");

    private final String operation;
    private final long started;
    private boolean finished;
    private String blockedPosition;

    private HologramOperationResult(String operation, UUID id, long started) {
        this.operation = operation;
        this.started = started;
    }

    public static HologramOperationResult start(String operation, UUID id) {
        return start(operation, id, System.nanoTime());
    }

    public static HologramOperationResult start(String operation, UUID id, long started) {
        return new HologramOperationResult(operation, id == null ? UUID.randomUUID() : id, started);
    }

    void blockedAt(int x, int y, int z) {
        blockedPosition = x + ", " + y + ", " + z;
    }

    /** Call on the owning game thread. Replayed terminal packets/queries must reuse the original request UUID. */
    public void finish(EntityPlayer player, String outcome, long completed, long satisfied, long skipped, long total) {
        finish(player, outcome, completed, satisfied, skipped, total, "");
    }

    public void finish(EntityPlayer player, String outcome, long completed, long satisfied, long skipped, long total,
        String detail) {
        finish(player, outcome, completed, satisfied, skipped, total, detail, -1, -1);
    }

    void finish(EntityPlayer player, String outcome, long completed, long satisfied, long skipped, long total,
        String detail, long removed, long placed) {
        if (finished || player == null) return;
        finished = true;
        try {
            net.minecraft.util.IChatComponent summary = new ChatComponentTranslation(
                "gtmb.hologram.result.summary",
                new ChatComponentTranslation("gtmb.hologram.result.operation." + operation),
                new ChatComponentTranslation("gtmb.hologram.result.outcome." + outcome),
                completed,
                satisfied,
                skipped,
                total,
                String.format(Locale.ROOT, "%.2f", Math.max(0, System.nanoTime() - started) / 1_000_000_000.0));
            if (detail != null && !detail.isEmpty())
                summary = new ChatComponentTranslation("gtmb.hologram.result.detail", summary, reason(detail));
            if ("replace".equals(operation) && removed >= 0) summary.appendText(" ")
                .appendSibling(new ChatComponentTranslation("gtmb.hologram.result.replacement", removed, placed));
            if (blockedPosition != null) summary.appendText(" ")
                .appendSibling(new ChatComponentTranslation("gtmb.hologram.result.blocked_at", blockedPosition));
            player.addChatMessage(summary);
        } catch (RuntimeException unavailable) {
            // A terminal notification cannot change a committed operation or prevent its cleanup on disconnect.
            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.debug("Operation result chat unavailable", unavailable);
        }
    }

    /** Wire refusals and the terminal receipt use the same translation. */
    public static String coilReasonKey(String detail) {
        return switch (detail) {
            case "请重新打开投影仪，只选要换的线圈档位。" -> "native.coil.reselect";
            case "请等高炉完成当前配方，再换线圈档位。" -> "native.coil.running";
            case "这些线圈正在运行，请等使用它们的设备停机。" -> "native.coil.active";
            case "两台高炉共用这些线圈。请先把两台高炉分开。" -> "native.coil.shared";
            case "无法检查高炉周边的区块。请走近高炉后重试。" -> "native.coil.unloaded";
            case "电力高炉的线圈已变化，请重新读取现场。" -> "native.coil.changed";
            case "旧方块已经移动，改建已停止。" -> "native.coil.missing_old";
            default -> "";
        };
    }

    @Desugar
    public record ReplacementReason(String key, String position) {}

    /** The preparation reply and terminal receipt share the same reasons and unchanged coordinates. */
    public static ReplacementReason replacementReason(String detail) {
        if ("现场结构范围已变化，请重新预览。".equals(detail)) return new ReplacementReason("native.replace.source_changed", "");
        if ("现场结构未通过原生成型检查，请重新预览。".equals(detail)) return new ReplacementReason("native.replace.source_unverified", "");
        if (detail == null) return null;
        var at = REPLACEMENT_POSITION.matcher(detail);
        if (!at.find()) return null;
        String key = switch (detail.substring(0, at.start())) {
            case "新增位置已被占用", "新结构的位置已被其他方块占用。", "现场原生空位已被占用。" -> "native.replace.occupied_at";
            case "目标位置已变化，请重新预览。" -> "native.replace.target_changed_at";
            default -> "";
        };
        return key.isEmpty() ? null : new ReplacementReason(key, at.group(1));
    }

    private static net.minecraft.util.IChatComponent reason(String detail) {
        String coilKey = coilReasonKey(detail);
        if (!coilKey.isEmpty()) return new ChatComponentTranslation("gtmb.hologram.projector." + coilKey);
        var replacement = replacementReason(detail);
        if (replacement != null)
            return new ChatComponentTranslation("gtmb.hologram.projector." + replacement.key(), replacement.position());
        if ("装饰抵用券不足，本格未施工。".equals(detail))
            return new ChatComponentTranslation("gtmb.hologram.projector.native.reason.construction.voucher_missing");
        // Decode historical receipts only; current actions require a freshly proved complete scope.
        String limited = "按本次原生已知范围处理；更早参数丢失的范围外残留无法识别。";
        if (detail.endsWith(limited)) {
            var warning = new ChatComponentTranslation("gtmb.hologram.projector.native.reason.job.scope_limited");
            String cause = detail.substring(0, detail.length() - limited.length())
                .trim();
            return cause.isEmpty() ? warning
                : reason(cause).appendText(" ")
                    .appendSibling(warning);
        }
        String key = switch (detail) {
            case "施工完成。" -> "complete";
            case "施工请求已处理，未重复执行。" -> "replayed";
            case "已有施工任务，请先取消或等待结束。" -> "busy";
            case "存在待核定或待交付施工记录。" -> "recovery";
            case "施工上下文已变化。", "施工上下文已变化，未执行部分已停止。" -> "changed";
            case "施工已取消，已提交结果保留。" -> "cancelled";
            case "施工区块已卸载。" -> "unloaded";
            case "关闭施工界面失败，未开始施工。" -> "close_failed";
            case "目标被占用，未替换原方块。" -> "occupied";
            case "回收队列尚未交付。" -> "delivery";
            case "原生拆除回调失败，实际掉落已保留。" -> "removal_failed";
            case "施工异常，已提交结果保留。" -> "failed";
            case "施工受阻，已提交结果保留。" -> "blocked";
            default -> "";
        };
        return key.isEmpty() ? new net.minecraft.util.ChatComponentText(detail)
            : new ChatComponentTranslation("gtmb.hologram.projector.native.reason.job." + key);
    }
}
