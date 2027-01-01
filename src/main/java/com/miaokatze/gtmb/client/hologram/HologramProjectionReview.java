// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.util.UUID;
import java.util.function.BooleanSupplier;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import com.cleanroommc.modularui.value.StringValue;
import com.miaokatze.gtmb.client.hologram.HologramLocalPlacement.Submission;
import com.miaokatze.gtmb.client.hologram.HologramMaterialConfirmationDialog.LocalFrame;
import com.miaokatze.gtmb.hologram.HologramMaterials;
import com.miaokatze.gtmb.hologram.HologramProjectionRequests;

/** A read-only bill for one frozen pose. The server resolves the source again when ordering. */
final class HologramProjectionReview {

    private static final NBTTagCompound EMPTY = new NBTTagCompound();
    private final Submission frozen;
    private final HologramLibraryClient library;
    private final HologramMaterials.Settings settings;
    private final HologramClientMaterialStock stock = new HologramClientMaterialStock();
    final boolean preview;
    private final boolean locked;
    final StringValue amount;
    private String text;
    private int copies;
    private boolean shortage;
    private boolean preparePending = true;
    private UUID source;
    private NBTTagCompound request, quote;
    private long changed, started = System.nanoTime();
    private String failure = "";

    HologramProjectionReview(Submission frozen, ItemStack tool, HologramLibraryClient library) {
        this.frozen = frozen;
        this.library = library;
        settings = HologramMaterials.read(tool);
        var intent = frozen.intent();
        preview = intent.getBoolean("previewOnly");
        locked = !preview || intent.getBoolean("siteLocked");
        copies = preview ? intent.getInteger("previewCopies") : 1;
        text = Integer.toString(copies);
        amount = new StringValue(text);
    }

    static int parseCopies(String value) {
        if (value == null || value.isEmpty() || value.length() > 10) return 0;
        int result = 0;
        for (int i = 0; i < value.length(); i++) {
            int digit = value.charAt(i) - '0';
            if (digit < 0 || digit > 9 || result > (Integer.MAX_VALUE - digit) / 10) return 0;
            result = result * 10 + digit;
        }
        return result;
    }

    void refresh() {
        if (stock.ordering()) return;
        stock.refresh();
        request = quote = null;
        shortage = false;
        started = System.nanoTime();
        failure = "";
    }

    void refreshSource() {
        if (stock.ordering()) return;
        refresh();
        preparePending = true;
    }

    void tick(Minecraft client, boolean voucher, java.util.function.Supplier<int[]> bindings) {
        if (preview && !text.equals(amount.getStringValue()) && !stock.ordering()) {
            text = amount.getStringValue();
            copies = parseCopies(text);
            refresh();
            changed = System.nanoTime();
        }
        if (copies == 0 || !failure.isEmpty() || changed != 0 && System.nanoTime() - changed < 180_000_000L) return;
        // A locked ghost survives a hotbar switch. The server's unconfirmed pin does not.
        // Reuse a live upload or start one on entry/restore or an explicit refresh, never on idle ticks.
        if (preparePending) {
            preparePending = false;
            if (!client.isIntegratedServerRunning()) {
                source = null;
                HologramClientRemoteNativePlacement.prepare(library, frozen.source(), client);
            }
        }
        if (source == null) {
            var view = frozen.display().nativeViewport;
            if (view == null || view.placement == null) {
                failure = view != null && !view.placementFailure.isEmpty()
                    ? HologramNativeUiText.reason(view.placementFailure)
                    : projectorOr("stock.sources_unavailable", "材料来源不可用");
                return;
            }
            var input = frozen.source();
            source = client.isIntegratedServerRunning()
                ? HologramProjectionRequests
                    .offer(view.placement.bound(input.nativeVersion), input.nativeReceipt.physicalHash)
                : HologramClientRemoteNativePlacement.previewId(input);
            if (source == null) {
                if (System.nanoTime() - started > 180_000_000_000L
                    || !client.isIntegratedServerRunning() && library.config()
                        .hasKey("nativeSavedProtocol") && !HologramClientRemoteNativePlacement.preparing(input))
                    failure = projectorOr("stock.sources_unavailable", "材料来源不可用");
                return;
            }
        }
        if (request == null) {
            var intent = frozen.intent();
            var projection = new NBTTagCompound();
            projection.setString("source", source.toString());
            projection.setString("sha", frozen.source().nativeReceipt.physicalHash);
            projection.setIntArray(
                "anchor",
                locked ? new int[] { intent.getInteger("x"), intent.getInteger("y"), intent.getInteger("z") }
                    : new int[0]);
            projection.setIntArray("pose", intent.getIntArray("previewPose"));
            projection.setIntArray("bindings", bindings.get());
            projection.setBoolean("voucher", voucher);
            projection.setBoolean("preview", preview);
            projection.setInteger("copies", copies);
            request = new NBTTagCompound();
            request.setTag("projection", projection);
        }
        stock.tickReadOnly(request, settings);
        var result = stock.observation(client);
        if (result == null) return;
        var priced = result.getCompoundTag("quote");
        if (quote == priced || !priced.getBoolean("complete")) return;
        quote = priced;
        shortage = false;
        var rows = quote.getTagList("rows", 10);
        for (int i = 0; i < rows.tagCount(); i++) {
            var row = rows.getCompoundTagAt(i);
            String kind = row.getString("kind");
            if (row.getLong("missing") > 0 && ("item".equals(kind) || "fluid".equals(kind))) {
                shortage = true;
                break;
            }
        }
    }

    void close() {
        stock.close();
        HologramProjectionRequests.release(source);
    }

    NBTTagCompound quote() {
        return quote;
    }

    boolean ordering() {
        return stock.ordering();
    }

    boolean canOrder() {
        return stock.ready() && settings.me && shortage && text.equals(amount.getStringValue());
    }

    String orderBlocker() {
        if (!settings.me) return projectorOr("stock.enable_ae", "请启用 AE 材料来源。");
        if (!stock.ready()) return status();
        return shortage ? "" : projectorOr("stock.no_craft", "没有需要向 AE 下单的物品或流体。");
    }

    void order(BooleanSupplier current) {
        if (!canOrder()) return;
        var p = request.getCompoundTag("projection");
        var intent = frozen.intent();
        intent.setInteger("previewCopies", copies);
        var choice = new Submission(frozen.source(), frozen.display(), frozen.lockGeneration(), intent);
        stock.order(
            request,
            settings,
            HologramOrderSnapshot.placement(choice, p.getBoolean("voucher")),
            () -> current.getAsBoolean() && text.equals(amount.getStringValue()));
    }

    String title() {
        return preview ? projectorOr("stock.preview_title", "提前核对材料") : projectorOr("stock.review_title", "核对材料");
    }

    String hint() {
        return locked ? projectorOr("stock.locked_hint", "只扣除当前地点已放好的方块。多份共用现有库存。")
            : projectorOr("stock.moving_hint", "尚未锁定位置，按整份投影计算。多份共用现有库存。");
    }

    private String status() {
        if (copies == 0) return projectorOr("stock.invalid_copies", "请输入 1 到 2147483647 之间的整数。");
        if (!failure.isEmpty()) return failure;
        if (!stock.message()
            .isEmpty()) return stock.message();
        if (quote == null) return projectorOr("stock.checking", "正在核对投影和库存…");
        String vouchers = quote.getBoolean("voucherEligible")
            ? projectorOr(
                "stock.voucher_count",
                "装饰抵用券需要 %1$s 张，背包有 %2$s 张。",
                quote.getInteger("voucherRequired"),
                quote.getLong("voucherAvailable"))
            : "";
        if (quote.getLong("unaccounted") > 0)
            return projectorOr("stock.unaccounted", "还有 %1$s 格无法核对，未计入订单。", quote.getLong("unaccounted")) + vouchers;
        return vouchers.isEmpty() ? projectorOr("stock.recheck", "下单或施工时会重新核对库存。") : vouchers;
    }

    String details() {
        return quote != null && quote.getBoolean("cacheReviewRequired")
            ? projectorOr("stock.cache_hint", "设备缓存将在施工时单独核对。")
            : projectorOr("stock.no_reserve", "核对不会占用材料。AE 只制作所选方案中缺少的物品和流体。");
    }

    LocalFrame frame() {
        String scope = locked && quote != null
            ? projectorOr("stock.locked_scope", "%1$s 份 · 现场已有 %2$s 格", copies, quote.getInteger("matched"))
            : projectorOr("stock.scope", "投影用料 · %1$s 份", copies);
        var status = status();
        return new LocalFrame(
            quote == null ? EMPTY : quote,
            scope,
            status,
            quote == null ? status : projectorOr("stock.no_demand", "没有需要补充的材料。"),
            !ordering() && (quote != null || !failure.isEmpty()
                || !stock.message()
                    .isEmpty()));
    }

    String notice() {
        if (quote == null || ordering()) return status();
        return switch (quote.getString("color")) {
            case "red" -> projectorOr("stock.short", "材料不足");
            case "orange" -> projectorOr("stock.with_voucher", "勾选装饰抵扣后材料足够");
            case "green" -> projectorOr("stock.enough", "材料足够");
            default -> projectorOr("stock.unverified", "部分用料尚未核实");
        };
    }

    int ink() {
        if (quote == null || ordering()) return HologramEditorTheme.MUTED;
        return switch (quote.getString("color")) {
            case "red" -> HologramEditorTheme.PAPER_WARNING;
            case "orange" -> 0xffa64b00;
            case "green" -> HologramEditorTheme.PAPER_NEXT;
            default -> HologramEditorTheme.MUTED;
        };
    }
}
