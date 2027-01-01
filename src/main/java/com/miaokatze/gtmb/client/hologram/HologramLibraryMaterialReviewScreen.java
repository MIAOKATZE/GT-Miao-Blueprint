// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.util.Arrays;
import java.util.Collections;
import java.util.Locale;
import java.util.StringJoiner;
import java.util.function.BiPredicate;
import java.util.function.Supplier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import org.lwjgl.input.Keyboard;

import com.miaokatze.gtmb.client.hologram.HologramLibraryClient.PlainAvailability;
import com.miaokatze.gtmb.client.hologram.HologramLocalPlacement.Submission;
import com.miaokatze.gtmb.client.hologram.HologramMaterialConfirmationDialog.LocalAction;
import com.miaokatze.gtmb.client.hologram.HologramMaterialConfirmationDialog.LocalFrame;
import com.miaokatze.gtmb.client.hologram.HologramMaterialConfirmationDialog.LocalView;
import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;
import com.miaokatze.gtmb.hologram.HologramDecorationVoucher;
import com.miaokatze.gtmb.hologram.HologramMaterials;
import com.miaokatze.gtmb.hologram.HologramPlacementTiming;

/** Lightweight local modal over the already-present world ghost; no second workspace or source read. */
final class HologramLibraryMaterialReviewScreen extends HologramMuiScreen implements LocalView {

    private final HologramLocalPlacement placement;
    private final HologramLibraryClient library;
    private final Ticket ticket;
    private final CapturedDescription description;
    private final HologramProjectionReview projection;
    private HologramMaterialConfirmationDialog dialog;
    private PlainAvailability availability;
    private boolean voucherSelected;
    private final java.util.List<Integer> bindGroups;
    private int groupCursor;
    private Submission submitted;
    private LocalFrame submittedFrame;
    private final java.util.SortedMap<Integer, Integer> choices = new java.util.TreeMap<>();

    private int group() {
        return groupCursor == 0 ? 0 : bindGroups.get(groupCursor - 1);
    }

    @Override
    public boolean hasBindingChoices() {
        return !bindGroups.isEmpty();
    }

    @Override
    public String bindingGroupLabel() {
        return group() == 0 ? projectorOr("library.review.groupDefault", "量子组：默认槽")
            : projectorOr("library.review.group", "量子组：q%1$s", group());
    }

    @Override
    public String bindingSlotLabel() {
        Integer slot = choices.get(group());
        if (slot != null) return projectorOr("library.review.terminal", "终端：背包槽 %1$s", slot + 1);
        return group() == 0 ? projectorOr("library.review.terminalNone", "终端：未选择")
            : projectorOr("library.review.terminalDefault", "终端：沿用默认槽");
    }

    private void nextTerminal(ItemStack[] inventory) {
        int group = group(), start = choices.getOrDefault(group, -1);
        for (int i = start + 1; i < Math.min(36, inventory.length); i++) {
            if (com.miaokatze.gtmb.hologram.HologramSavedBindingChoices.terminal(inventory[i])) {
                if (!choices.containsKey(group)
                    && choices.size() >= com.miaokatze.gtmb.hologram.HologramSavedBindingChoices.MAX_CHOICES) {
                    HologramClient
                        .selectionNotice(projectorOr("library.review.groupLimit", "单独指定的量子组已达上限，请为其余组设置默认槽。"));
                    return;
                }
                choices.put(group, i);
                return;
            }
        }
        choices.remove(group);
        if (start < 0)
            HologramClient.selectionNotice(projectorOr("library.review.terminalMissing", "请先把已绑定的量子终端放进物品栏。"));
    }

    private int[] bindingChoices() {
        return choices.entrySet()
            .stream()
            .mapToInt(e -> (e.getKey() << 6) | e.getValue())
            .toArray();
    }

    HologramLibraryMaterialReviewScreen(HologramLocalPlacement placement, HologramLibraryClient library,
        Submission frozen, Minecraft client) {
        super("library_material_review", 1, 1);
        this.placement = placement;
        this.library = library;
        var view = frozen.display().nativeViewport;
        bindGroups = frozen.source().nativeReceipt != null && view != null ? view.bindingGroups
            : java.util.Collections.emptyList();
        ticket = new Ticket(placement, frozen, client, this);
        voucherSelected = frozen.intent()
            .getBoolean("voucherRequested");
        availability = library.plainPlacementAvailability(frozen, client);
        projection = frozen.source().nativeReceipt == null ? null
            : new HologramProjectionReview(frozen, client.thePlayer.getHeldItem(), library);
        description = projection == null
            ? new CapturedDescription(HologramLibraryMaterialForecast.fromCapture(frozen.source()))
            : null;
    }

    @Override
    public HologramProjectionReview projection() {
        return projection;
    }

    @Override
    protected void buildPanel() {
        panel().invisible();
        dialog = new HologramMaterialConfirmationDialog(panel(), this);
    }

    @Override
    public boolean doesGuiPauseGame() {
        // Integrated stock surveys are serviced by the server tick too.
        return false;
    }

    @Override
    public void updateScreen() {
        Minecraft client = Minecraft.getMinecraft();
        if (submitted != null) {
            if (!placement.ownsRequest(submitted)
                || HologramAssemblyAnimation.previewInFlight(ticket.frozen.display())) {
                returnToWorld(client);
                return;
            }
            if (dialog != null) dialog.tick(true);
            return;
        }
        if (!ticket.current(client)) returnToWorld(client);
        else {
            if (projection != null) projection.tick(client, voucherSelected, this::bindingChoices);
            if (dialog != null) dialog.tick(true);
        }
    }

    @Override
    public LocalFrame localFrame() {
        if (submitted != null) return submittedFrame;
        Minecraft client = Minecraft.getMinecraft();
        if (!ticket.current(client)) return null;
        availability = library.plainPlacementAvailability(ticket.frozen, client);
        LocalFrame frame = projection == null
            ? description.frame(() -> client.thePlayer.inventory.mainInventory, ticket.slot)
            : projection.frame();
        return availability == PlainAvailability.READY || projection != null && projection.preview ? frame
            : new LocalFrame(
                frame.rows(),
                frame.scope(),
                frame.status() + " · " + localSubmitBlocker(),
                frame.emptyLabel(),
                frame.ready(),
                frame.description());
    }

    @Override
    public boolean localOrderAvailable() {
        return submitted == null && ticket.current(Minecraft.getMinecraft())
            && projection != null
            && projection.canOrder();
    }

    @Override
    public String localOrderLabel() {
        return projectorOr("stock.order_ae", "AE 缺料下单");
    }

    @Override
    public String localSubmitLabel() {
        return submitted != null ? projectorOr("stock.cancel_construction", "取消施工")
            : projectorOr("stock.confirm_build", "确认施工");
    }

    @Override
    public boolean localSubmitAvailable() {
        if (projection != null && (projection.preview || projection.ordering())) return false;
        if (submitted == null) return ticket.current(Minecraft.getMinecraft()) && localSubmitBlocker().isEmpty();
        return HologramBackgroundTasks.ownedPlacementContinuing(placement.transport(submitted))
            && HologramBackgroundTasks.canCancel();
    }

    @Override
    public boolean localVoucherAvailable() {
        if (projection != null && projection.ordering()) return false;
        return voucherSelected ? ticket.current(Minecraft.getMinecraft()) : localVoucherBlocker().isEmpty();
    }

    @Override
    public String localSubmitBlocker() {
        if (projection != null && projection.preview) return projectorOr("stock.preview_title", "提前核对材料");
        var view = ticket.frozen.display().nativeViewport;
        if (availability == PlainAvailability.VERSION && view != null && !view.placementFailure.isEmpty())
            return HologramNativeUiText.reason(view.placementFailure);
        if (availability != PlainAvailability.READY) return projectorOr(
            "library.review." + availability.name()
                .toLowerCase(Locale.ROOT),
            availability.reason);
        return voucherSelected ? localVoucherBlocker() : "";
    }

    @Override
    public String localVoucherBlocker() {
        Minecraft client = Minecraft.getMinecraft();
        if (!ticket.current(client)) return projectorOr("library.review.expired", "投影已失效");
        if (ticket.frozen.source().nativeReceipt == null) return projectorOr("library.review.saveNative", "请先保存原生蓝图");
        if (!client.thePlayer.capabilities.allowEdit) return projectorOr("library.review.mode", "需要编辑权限");
        // Selecting payment is a local preference, not a placement request or stock reservation.
        // Older compatible servers did not advertise this option; admission still checks its live policy.
        NBTTagCompound config = HologramLibraryClient.INSTANCE.config();
        boolean enabled = client.isIntegratedServerRunning() ? HologramDecorationVoucher.enabled()
            : !config.hasKey("nativeDecorationVoucher", 1) || config.getBoolean("nativeDecorationVoucher");
        if (!enabled) return projectorOr("library.review.disabled", "服务器已停用装饰券");
        var quote = projection == null ? null : projection.quote();
        if (quote == null) return projectorOr("stock.checking", "正在核对投影和库存…");
        if (!quote.getBoolean("voucherEnabled")) return projectorOr("library.review.disabled", "服务器已停用装饰券");
        return quote.getBoolean("voucherEligible") ? ""
            : projectorOr("native.ui.this_request_has_no_eligible_building_material", "本次没有可抵扣的建筑材料需求。");
    }

    @Override
    public boolean localVoucherSelected() {
        return voucherSelected && ticket.current(Minecraft.getMinecraft());
    }

    @Override
    public String localVoucherLabel() {
        return localVoucherSelected() ? projectorOr("native.ui.decorative_discount_146", "✓ 装饰抵扣")
            : projectorOr("native.ui.decorative_discount", "装饰抵扣");
    }

    @Override
    public String localSourcesLabel() {
        Minecraft client = Minecraft.getMinecraft();
        if (!ticket.current(client)) return projectorOr("library.review.expired", "投影已失效");
        var settings = HologramMaterials.read(client.thePlayer.getHeldItem());
        if (!settings.main && !settings.containers && !settings.me)
            return projectorOr("library.review.noSources", "未选择材料来源");
        String main = projectorOr("settings.source_name_0", "物品栏");
        String containers = projectorOr("settings.source_name_1", "背包容器");
        String me = projectorOr("settings.source_name_2", "AE");
        var sources = new StringJoiner("/");
        if (settings.main) sources.add(main);
        if (settings.containers) sources.add(containers);
        if (settings.me) sources.add(me);
        String first = settings.priority == 1 ? containers : settings.priority == 2 ? me : main;
        return projectorOr("library.review.sources", "所选料源：%1$s · 优先%2$s", sources, first);
    }

    /** A choice belongs to this exact confirmation, never mutates the tool or the frozen source. */
    static Submission paymentChoice(Submission frozen, boolean voucherSelected) {
        return paymentChoice(frozen, voucherSelected, new int[0]);
    }

    static Submission paymentChoice(Submission frozen, boolean voucherSelected, int[] bindingSlots) {
        if (frozen == null) return null;
        NBTTagCompound intent = frozen.intent();
        if (bindingSlots.length > 0) intent.setIntArray("savedBindingSlots", bindingSlots.clone());
        intent.setBoolean("voucherRequested", voucherSelected);
        return new Submission(frozen.source(), frozen.display(), frozen.lockGeneration(), intent);
    }

    @Override
    public void localAction(LocalAction action) {
        if (projection != null && projection.preview && action == LocalAction.SUBMIT) return;
        long clicked = action == LocalAction.SUBMIT ? HologramPlacementTiming.clickNanos() : 0;
        deferAction(() -> {
            Minecraft client = Minecraft.getMinecraft();
            if (submitted != null && action == LocalAction.SUBMIT) {
                if (client.currentScreen == this)
                    HologramBackgroundTasks.cancelOwnedPlacement(placement.transport(submitted));
                return;
            }
            if (action == LocalAction.BACK) returnToWorld(client);
            else if (projection != null && projection.ordering()) return;
            else if (action == LocalAction.BIND_GROUP && hasBindingChoices() && ticket.current(client))
                groupCursor = (groupCursor + 1) % (bindGroups.size() + 1);
            else if (action == LocalAction.BIND_SLOT && hasBindingChoices() && ticket.current(client)) {
                nextTerminal(client.thePlayer.inventory.mainInventory);
                if (projection != null) projection.refresh();
            } else if (action == LocalAction.VOUCHER) {
                if (projection != null && localVoucherAvailable()) {
                    voucherSelected = !voucherSelected;
                    projection.refresh();
                }
            } else if (action == LocalAction.ORDER) {
                if (localOrderAvailable()) projection.order(() -> ticket.current(client));
            } else if (action == LocalAction.REFRESH) {
                if (!ticket.current(client)) return;
                if (projection != null) projection.refreshSource();
                else description.refresh(() -> client.thePlayer.inventory.mainInventory, ticket.slot);
            } else if (action == LocalAction.SUBMIT && ticket.current(client)) {
                try (var ignored = HologramPlacementTiming.clientClick(clicked)) {
                    availability = library.plainPlacementAvailability(ticket.frozen, client);
                    String blocker = localSubmitBlocker();
                    if (!blocker.isEmpty()) {
                        HologramClient.selectionNotice(projectorOr("library.review.blocked", "未开始施工：%1$s", blocker));
                    } else {
                        // Consume retires the screen ticket. Snapshot the validated choice first.
                        boolean payWithVoucher = localVoucherSelected();
                        if (payWithVoucher && !client.thePlayer.capabilities.isCreativeMode
                            && Arrays.stream(client.thePlayer.inventory.mainInventory)
                                .noneMatch(HologramDecorationVoucher::isVoucher)) {
                            HologramClient.selectionNotice(
                                projectorOr(
                                    "native.ui.discount_shown_add_one_decorative_voucher_to",
                                    "生存施工前请在主背包补充一张猫猫装饰抵用券，或取消勾选。"));
                            return;
                        }
                        LocalFrame confirmedFrame = localFrame();
                        if (dispatchRefused(
                            action,
                            () -> paymentChoice(ticket.consume(client), payWithVoucher, bindingChoices()),
                            (frozen, direct) -> {
                                if (!placement.submitFrozen(frozen, direct)) return false;
                                submittedFrame = confirmedFrame;
                                submitted = frozen;
                                // In the hot path the borrowed mesh is already bound to this ticket.
                                // Do not leave an opaque review in front of its first world render for another tick.
                                if (HologramAssemblyAnimation.previewInFlight(ticket.frozen.display()))
                                    returnToWorld(client);
                                return true;
                            })) {
                            returnToWorld(client);
                            HologramClient.selectionNotice(projectorOr("library.review.kept", "施工未开始，已保留投影"));
                        }
                    }
                }
            }
        });
    }

    static boolean dispatchRefused(LocalAction action, Supplier<Submission> consume,
        BiPredicate<Submission, Boolean> submit) {
        if (action != LocalAction.SUBMIT) return false;
        Submission frozen = consume.get();
        return frozen != null && !submit.test(frozen, true);
    }

    @Override
    protected boolean muiKeyBefore(char character, int key) {
        if (key == Keyboard.KEY_ESCAPE || key == Keyboard.KEY_E) {
            localAction(LocalAction.BACK);
            return true;
        }
        return projection == null || !projection.preview || projection.ordering();
    }

    static void closeSubmitted(Minecraft client, Submission source) {
        if (source != null && client.currentScreen instanceof HologramLibraryMaterialReviewScreen review
            && review.submitted == source) review.returnToWorld(client);
    }

    private void returnToWorld(Minecraft client) {
        ticket.retire();
        if (client != null && client.currentScreen == this) client.displayGuiScreen(null);
    }

    @Override
    public void onGuiClosed() {
        ticket.retire();
        placement.reviewClosed(ticket.frozen);
        if (projection != null) projection.close();
    }

    @Override
    protected void onMuiClose() {
        ticket.retire();
        placement.reviewClosed(ticket.frozen);
        if (projection != null) projection.close();
    }

    /** The frozen source projection survives local stock refresh; only an owned sample reads slots. */
    static final class CapturedDescription {

        private static final int MAIN_SLOTS = 36;
        private final HologramLibraryMaterialForecast forecast;
        private final HologramLocalMaterialReview nativeReview;
        private final boolean nativeMain;
        private LocalFrame cached;

        CapturedDescription(HologramLibraryMaterialForecast forecast) {
            this.forecast = forecast;
            this.nativeReview = null;
            this.nativeMain = false;
        }

        CapturedDescription(HologramState state, ItemStack tool) {
            this.forecast = null;
            NBTTagCompound settings = new NBTTagCompound();
            nativeMain = HologramMaterials.read(tool).main;
            var selected = HologramMaterials.read(tool);
            settings.setBoolean("materialMain", selected.main);
            settings.setBoolean("materialContainers", selected.containers);
            settings.setBoolean("materialMe", selected.me);
            settings.setInteger("materialPriority", selected.priority);
            settings.setInteger("demolitionDestination", selected.recoveryDestination);
            nativeReview = new HologramLocalMaterialReview(state, settings);
        }

        LocalFrame frame(Supplier<ItemStack[]> mainInventory, int toolSlot) {
            if (cached == null) refresh(mainInventory, toolSlot);
            if (nativeReview != null) return new LocalFrame(
                nativeReview.visible(),
                cached.scope(),
                nativeReview.sourceNotice()
                    .isEmpty() ? cached.status() : nativeReview.sourceNotice(),
                cached.emptyLabel(),
                nativeReview.ready(),
                null);
            return cached;
        }

        void refresh(Supplier<ItemStack[]> mainInventory, int toolSlot) {
            if (nativeReview != null) {
                nativeReview.refresh(nativeMain ? mainInventory.get() : null, toolSlot);
                cached = new LocalFrame(
                    nativeReview.visible(),
                    projectorOr("library.review.scope", "已锁定蓝图 · 整份范围"),
                    nativeReview.status() + " · " + projectorOr("library.review.estimate", "仅为图内用量"),
                    projectorOr("library.review.empty", "图内没有可列明的材料"),
                    nativeReview.ready(),
                    null);
                return;
            }
            boolean canObserve = forecast != null && !forecast.candidates()
                .isEmpty();
            if (!canObserve && cached != null) return;
            ItemStack[] source = canObserve ? mainInventory.get() : null;
            ItemStack[] observed = source == null || source.length < MAIN_SLOTS ? null
                : source.length == MAIN_SLOTS ? source : Arrays.copyOf(source, MAIN_SLOTS);
            HologramLibraryMaterialDescription.Description result = HologramLibraryMaterialDescription
                .describe(forecast, observed, toolSlot);
            String status = forecast != null && forecast.unpriced()
                .cells() == 0 ? projectorOr("library.review.recorded", "图内目标用量 · 现场及所选来源待核验")
                    : projectorOr("library.review.unknown", "施工用量未核算");
            if (result == null) status += " · " + projectorOr("library.review.noRecords", "本机没有可核对的来源记录");
            else if (result.unlistedCells() > 0)
                status += " · " + projectorOr("library.review.unlisted", "%1$s 格未列明", result.unlistedCells());
            cached = new LocalFrame(
                new NBTTagCompound(),
                projectorOr("library.review.scope", "已锁定蓝图 · 整份范围"),
                status,
                projectorOr("library.review.emptyRecords", "本机没有可列明的蓝图材料记录"),
                canObserve,
                result == null ? Collections.emptyList() : result.rows());
        }
    }

    static final class Ticket {

        private final HologramLocalPlacement placement;
        private final Submission frozen;
        private final GuiScreen owner;
        private final int slot, dimension;
        private final ItemStack tool;
        private final String toolId;
        private final int reviewedSources;
        private final boolean creative;
        private boolean retired;

        Ticket(HologramLocalPlacement placement, Submission frozen, Minecraft client, GuiScreen owner) {
            this.placement = placement;

            this.frozen = frozen;
            this.owner = owner;
            slot = client.thePlayer.inventory.currentItem;
            dimension = client.thePlayer.dimension;
            tool = client.thePlayer.getHeldItem();
            toolId = id(tool);
            creative = client.thePlayer.capabilities.isCreativeMode;
            var intent = frozen.intent();
            reviewedSources = intent.hasKey("reviewedSources", 3) ? intent.getInteger("reviewedSources")
                : Integer.MIN_VALUE;
        }

        boolean current(Minecraft client) {
            return !retired && client != null
                && client.currentScreen == owner
                && !placement.submitting()
                && frozen.reviewCurrent(placement, client)
                && !client.thePlayer.isDead
                && client.thePlayer.capabilities.isCreativeMode == creative
                && ItemNekoHologramProjector.isProjector(tool)
                && client.thePlayer.dimension == dimension
                && client.thePlayer.inventory.currentItem == slot
                && client.thePlayer.getHeldItem() == tool
                && toolId.equals(id(tool))
                && (reviewedSources == Integer.MIN_VALUE
                    || reviewedSources == com.miaokatze.gtmb.hologram.HologramProjectedMainPolicy
                        .savedPlacementKey(HologramMaterials.read(tool), client.thePlayer.capabilities.isCreativeMode));
        }

        Submission consume(Minecraft client) {
            boolean usable = current(client) && !frozen.intent()
                .getBoolean("previewOnly");
            // A rejected deferred click cannot be retried by restoring the previous slot or screen.
            retire();
            return usable ? frozen : null;
        }

        void retire() {
            retired = true;
        }

        private static String id(ItemStack stack) {
            return stack != null && stack.hasTagCompound() ? stack.getTagCompound()
                .getString("gtitHologramToolId") : "";
        }
    }
}
