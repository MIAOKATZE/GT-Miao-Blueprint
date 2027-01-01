// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Supplier;

import net.minecraft.client.gui.FontRenderer;
import net.minecraft.item.ItemStack;
import net.minecraftforge.fluids.FluidStack;

import com.cleanroommc.modularui.api.UpOrDown;
import com.cleanroommc.modularui.api.drawable.IDrawable;
import com.cleanroommc.modularui.api.layout.IViewportStack;
import com.cleanroommc.modularui.api.widget.IGuiAction;
import com.cleanroommc.modularui.api.widget.IParentWidget;
import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.drawable.FluidDrawable;
import com.cleanroommc.modularui.drawable.GuiDraw;
import com.cleanroommc.modularui.drawable.ItemDrawable;
import com.cleanroommc.modularui.drawable.text.TextRenderer;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.screen.viewport.ModularGuiContext;
import com.cleanroommc.modularui.theme.WidgetTheme;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.widget.AbstractScrollWidget;
import com.cleanroommc.modularui.widget.scroll.VerticalScrollData;
import com.miaokatze.miaoui.core.UiBehaviors;
import com.miaokatze.miaoui.skin.UiSkin;
import com.miaokatze.miaoui.widget.MiaoButton;
import com.miaokatze.miaoui.widget.MiaoControls.MiaoSegmentedControl;
import com.miaokatze.miaoui.widget.MiaoDraw;

import codegt.mui2.v7.modules.V7ModuleSkinAssets;
import codegt.mui2.v7.modules.V8ControlSurfaces;
import codegt.mui2.v7.modules.V8ControlSurfaces.Surface;

/** Inline order details. Only the visible rows are mounted, even for an order with a thousand materials. */
public final class HologramOrderLayout {

    private static final int MINE = 0, NETWORK = 1, HISTORY = 2;
    private static final int CRAFTING = 0, READY = 1, WAITING = 2, CHECK = 3, COMPLETED = 5, PLANNING = 6,
        WAITING_PLAYER = 7;
    private static final int GUTTER = 9;

    public static final class Material {

        private final IDrawable icon;
        private final String name, quantity;
        private final int status;

        public Material(ItemStack icon, String name, long count, int status) {
            this(itemIcon(icon), name, text("items", count), status);
        }

        public Material(FluidStack fluid, String name, long count, int status) {
            this(fluid == null ? IDrawable.EMPTY : new FluidDrawable(fluid), name, count + " mB", status);
        }

        private Material(IDrawable icon, String name, String quantity, int status) {
            this.icon = icon;
            this.name = name;
            this.quantity = quantity;
            this.status = status == PLANNING || status == WAITING_PLAYER ? WAITING : status;
        }

        private int priority() {
            return status == READY ? 4 : status;
        }
    }

    public static final class Order {

        private final String id, name, site, time, quantity;
        private final boolean unplaced, blueprint, shared;
        private final int status;
        private int percent;
        private final IDrawable icon;
        private final List<Material> materials;

        public Order(String id, String name, String site, boolean shared, String time, boolean unplaced,
            boolean blueprint, int count, int status, int percent, ItemStack icon, List<Material> materials) {
            this.id = id;
            this.name = name;
            this.site = shared ? text("owner", site) : site;
            this.time = time;
            this.unplaced = unplaced;
            this.blueprint = blueprint;
            this.quantity = text("copies", count);
            this.status = status;
            this.percent = Math.max(0, Math.min(100, percent));
            this.icon = itemIcon(icon);
            this.shared = shared;
            this.materials = new ArrayList<>(materials);
            this.materials.sort(Comparator.comparingInt(Material::priority));
        }
    }

    private static IDrawable itemIcon(ItemStack stack) {
        return stack == null || stack.getItem() == null ? IDrawable.EMPTY : new ItemDrawable(stack);
    }

    private static String text(String key, Object... args) {
        return HologramUiText.projector("orders." + key, args);
    }

    private final UiSkin.Context ctx;
    private final UiSkin.UiPalette ink;
    private final boolean zh;
    private final BiConsumer<String, String> handler;
    private List<Order> mine = Collections.emptyList(), network, history;
    private final List<Order> personalArchive = new ArrayList<>(), networkArchive = new ArrayList<>();
    private final List<Band> detailBands = new ArrayList<>();
    private Band orderBand;
    private Consumer<String> selectionListener;
    private String notifiedId;
    private int tab, scope, pending, selected = -1, first, materialRow;
    private boolean narrow, canTeleport;

    HologramOrderLayout(UiSkin.Context ctx, boolean zh, List<Order> mine, List<Order> network, List<Order> history,
        BiConsumer<String, String> handler, boolean canTeleport) {
        this.ctx = ctx;
        this.ink = ctx.skin()
            .palette();
        this.zh = zh;
        this.handler = handler;
        update(mine, network, history, canTeleport);
        changeTab(MINE);
    }

    void update(List<Order> mine, List<Order> network, List<Order> history, boolean canTeleport) {
        Order previous = current();
        this.mine = mine;
        this.network = network;
        this.history = history;
        this.canTeleport = canTeleport;
        pending = 0;
        for (Order order : mine) if (order.status == READY || order.status == COMPLETED) pending++;
        personalArchive.clear();
        networkArchive.clear();
        for (Order order : history) (order.shared ? networkArchive : personalArchive).add(order);
        // A completion, new order or network change can reorder the snapshot. Never retarget an open confirmation.
        if (previous != null) {
            selected = indexOf(rows(), previous.id);
            if (selected < 0) materialRow = 0;
        }
        syncScroll();
    }

    private static int indexOf(List<Order> rows, String id) {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).id.equals(id)) return i;
        }
        return -1;
    }

    void progress(String id, int percent) {
        int personal = indexOf(mine, id);
        int shared = indexOf(network, id);
        if (personal >= 0) mine.get(personal).percent = percent;
        if (shared >= 0) network.get(shared).percent = percent;
    }

    void select(String id) {
        if (id == null || id.isEmpty()) return;
        int index = indexOf(mine, id);
        int target = MINE;
        if (index < 0) {
            target = NETWORK;
            index = indexOf(network, id);
        }
        if (index < 0) {
            target = HISTORY;
            index = indexOf(history, id);
        }
        if (index < 0) return;
        tab = target;
        scope = 0;
        first = selected = index;
        materialRow = 0;
        syncScroll();
    }

    private List<Order> rows() {
        if (tab == MINE) return mine;
        if (tab == NETWORK) return network;
        return scope == 1 ? personalArchive : scope == 2 ? networkArchive : history;
    }

    private Order current() {
        return selected < 0 || selected >= rows().size() ? null : rows().get(selected);
    }

    private boolean canArchive(Order row) {
        return row != null && !row.shared && (row.status == READY || row.status == CHECK || row.status == COMPLETED);
    }

    private boolean actionable() {
        return tab == MINE && canArchive(current());
    }

    private boolean ready() {
        return actionable() && current().status == READY;
    }

    private void confirm(boolean restore) {
        if (!actionable() || restore && !ready()) return;
        Order row = current();
        handler.accept(restore ? (row.unplaced ? "review" : "teleport") : "archive", row.id);
    }

    private void changeTab(int next) {
        tab = next;
        first = materialRow = 0;
        selected = tab == MINE && !mine.isEmpty() ? 0 : -1;
        syncScroll();
    }

    private int visible() {
        return selected < 0 ? (narrow ? 3 : 5) : (narrow ? 1 : 3);
    }

    private void toggle(int index) {
        if (index >= rows().size()) return;
        selected = selected == index ? -1 : index;
        materialRow = 0;
        syncScroll();
    }

    private void scrollOrders(int index) {
        if (selected < 0) first = index;
        else {
            selected = index;
            materialRow = 0;
        }
        syncScroll();
    }

    void onSelection(Consumer<String> listener) {
        selectionListener = listener;
        notifiedId = null;
        notifySelection();
    }

    private void notifySelection() {
        if (selectionListener == null) return;
        Order row = current();
        String id = row == null ? "" : row.id;
        if (!id.equals(notifiedId)) {
            notifiedId = id;
            selectionListener.accept(notifiedId);
        }
    }

    private void syncScroll() {
        if (orderBand == null) return;
        int visible = visible();
        if (selected >= 0) first = Math.min(selected, Math.max(first, selected - visible + 1));
        first = Math.max(0, Math.min(first, rows().size() - visible));
        // With details open the wheel advances the selected order, including the last visible entries.
        orderBand.range(rows().size(), selected < 0 ? visible : 1, selected < 0 ? first : selected);
        int count = current() == null ? 0 : current().materials.size();
        int lines = narrow ? count : (count + 1) / 2;
        int shown = narrow ? 3 : 2;
        materialRow = Math.min(materialRow, Math.max(0, lines - shown));
        for (Band band : detailBands) band.range(lines, shown, materialRow);
        if (!orderBand.getScrollArea()
            .getScrollY()
            .isDragging()) notifySelection();
    }

    /** MUI owns hit testing, clipping, drag capture and the thumb. Rebind fixed slots in whole-row steps. */
    private final class Band extends AbstractScrollWidget<IWidget, Band> implements IParentWidget<IWidget, Band> {

        private final IntConsumer move;
        private final int height;
        private int index, limit, pitch;

        Band(String name, int x, int y, int width, int height, IntConsumer move) {
            super(null, new VerticalScrollData(false, GUTTER - 3));
            this.height = height;
            this.move = move;
            name(name).pos(x, y)
                .size(width, height);
            showScrollShadows(false);
            getScrollArea().setScrollBarBackgroundColor(V7ModuleSkinAssets.tokens(ctx).insetBg);
            getScrollArea().getScrollY()
                .texture(V8ControlSurfaces.texture(ctx, Surface.SCROLLBAR_THUMB));
        }

        void range(int total, int visible, int index) {
            this.index = index;
            limit = Math.max(0, total - visible);
            pitch = height / visible;
            VerticalScrollData scroll = getScrollArea().getScrollY();
            scroll.setScrollSize(height + limit * pitch);
            scroll.scrollTo(getScrollArea(), index * pitch);
        }

        @Override
        public boolean addChild(IWidget child, int index) {
            return super.addChild(child, index);
        }

        @Override
        public void transformChildren(IViewportStack stack) {
            // Only the bound order/material indices change. No partial cards or clipped click targets.
        }

        @Override
        public boolean onMouseScroll(UpOrDown direction, int amount) {
            int next = index + (direction == UpOrDown.UP ? -1 : 1);
            if (next >= 0 && next <= limit) move.accept(next);
            return true; // The inner list never hands a wheel event to another order at its edge.
        }

        @Override
        public Result onMousePressed(int button) {
            Result result = super.onMousePressed(button);
            if (result == Result.SUCCESS) onMouseDrag(button, 0);
            return result;
        }

        @Override
        public void onMouseDrag(int button, long elapsed) {
            super.onMouseDrag(button, elapsed);
            int next = Math.min(limit, (getScrollY() + pitch / 2) / pitch);
            if (next != index) move.accept(next);
        }
    }

    private void withOrderFont(Runnable draw) {
        FontRenderer font = TextRenderer.getFontRenderer();
        boolean local = zh && font.getUnicodeFlag();
        if (local) font.setUnicodeFlag(false);
        try {
            draw.run();
        } finally {
            if (local) font.setUnicodeFlag(true);
        }
    }

    private MiaoDraw.Canvas orderCanvas(MiaoDraw.Painter painter) {
        return MiaoDraw.canvas((c, w, h, theme) -> withOrderFont(() -> painter.paint(c, w, h, theme)));
    }

    private static void txt(String text, int x, int y, int w, int h, int color, Alignment align) {
        if (w > 0) UiBehaviors.drawFittedSingleLine(text, x, y, w, h, color, false, align);
    }

    private String status(int state) {
        switch (state) {
            case CRAFTING:
                return text("crafting");
            case READY:
                return text("ready");
            case WAITING:
                return text(narrow ? "waiting_short" : "waiting");
            case PLANNING:
                return text("planning");
            case WAITING_PLAYER:
                return text(narrow ? "waiting_player_short" : "waiting_player");
            case CHECK:
                return text(narrow ? "check_short" : "check");
            case COMPLETED:
                return text("completed");
            default:
                return text("archived");
        }
    }

    private int color(int state) {
        switch (state) {
            case PLANNING:
            case CRAFTING:
                return ink.statusInfo();
            case READY:
            case COMPLETED:
                return ink.statusOnline();
            case WAITING_PLAYER:
            case WAITING:
                return ink.statusWarn();
            case CHECK:
                return ink.statusError();
            default:
                return ink.textMuted();
        }
    }

    private MiaoButton button(String key, Supplier<String> label, int x, int y, int w, int h, Runnable action) {
        return new MiaoButton(ctx).name(key)
            .label(label)
            .action(action)
            .pos(x, y)
            .size(w, h);
    }

    void mount(ModularPanel panel, int w, int h) {
        narrow = h < 300 || w < 500;
        int left = 12, inner = w - 24, bottom = h - 31;
        panel.child(
            orderCanvas(
                (c, a, b, theme) -> txt(
                    header(),
                    0,
                    0,
                    a,
                    b,
                    tab == MINE ? ink.statusOnline() : ink.textMuted(),
                    Alignment.CenterRight)).pos(w - 164, 9)
                        .size(150, 18));
        panel.child(
            new MiaoSegmentedControl(ctx, () -> tab, this::changeTab).option("mine", text("mine"), "paper")
                .option("network", text("network"), "grid")
                .option("history", text("history"), "undo")
                .pos(left, 35)
                .size(inner, 23));

        int pitch = narrow ? 42 : 43, detail = narrow ? 92 : 86;
        orderBand = new Band("orders", left, 62, inner, bottom - 65, this::scrollOrders);
        // Avoid requesting every intermediate order while the user drags the thumb.
        orderBand.listenGuiAction((IGuiAction.MouseReleased) button -> {
            notifySelection();
            return false;
        });
        int rowWidth = inner - GUTTER;
        for (int slot = 0; slot < (narrow ? 3 : 5); slot++) {
            mountRow(slot, pitch * slot, rowWidth, pitch - 3, false);
            if (!narrow && slot > 0 && slot < 3) {
                mountRow(slot, pitch * slot + detail, rowWidth, pitch - 3, true);
            }
            if (slot < (narrow ? 1 : 3)) {
                mountDetails(slot, pitch * (slot + 1) - 1, rowWidth - 4, detail - 4);
            }
        }
        panel.child(orderBand);
        panel.child(
            orderCanvas((c, a, b, theme) -> txt(emptyMessage(), 0, 0, a, b, ink.textMuted(), Alignment.Center))
                .pos(left, 62)
                .size(inner, 60)
                .setEnabledIf(v -> rows().isEmpty()));
        mountFooter(panel, w, bottom);
        syncScroll();
    }

    private String header() {
        if (narrow && ready()) {
            if (current().unplaced) return text("restore_short");
            return text(canTeleport ? "lock_short" : "restore_lock_short");
        }
        if (tab == MINE) return text("pending", pending);
        return text(tab == NETWORK ? "readonly" : "limit");
    }

    private String emptyMessage() {
        return text(tab == MINE ? "empty_mine" : tab == NETWORK ? "empty_network" : "empty_history");
    }

    private String footer() {
        if (tab == NETWORK) return text("network_hint");
        if (current() == null) return text("select_hint");
        if (current().status == WAITING_PLAYER) return text("reconnect_hint");
        return text("continue_hint");
    }

    private String orderPosition() {
        int total = rows().size();
        if (total == 0) return "";
        String position = selected >= 0 ? String.valueOf(selected + 1)
            : (first + 1) + "–" + Math.min(first + visible(), total);
        return text("position", position, total);
    }

    private void mountFooter(ModularPanel panel, int w, int y) {
        int bw = narrow ? 104 : 118;
        panel.child(
            orderCanvas((c, a, b, theme) -> txt(orderPosition(), 0, 0, a, b, ink.textLabel(), Alignment.CenterLeft))
                .pos(15, y)
                .size(116, 20));
        panel.child(
            orderCanvas((c, a, b, theme) -> txt(footer(), 0, 0, a, b, ink.textMuted(), Alignment.CenterRight))
                .pos(136, y)
                .size(w - 150, 20)
                .setEnabledIf(v -> tab != HISTORY && !actionable() && !rows().isEmpty()));
        int filters = narrow ? 211 : 246;
        panel.child(new MiaoSegmentedControl(ctx, () -> scope, n -> {
            scope = n;
            changeTab(HISTORY);
        }).option("allArchive", text("filter_all"), null)
            .option("mineArchive", text("filter_mine"), null)
            .option("netArchive", text("filter_network"), null)
            .pos(w - 12 - filters, y - 2)
            .size(filters, 23)
            .setEnabledIf(v -> tab == HISTORY));
        panel.child(
            button("standby", () -> text("archive"), w - 16 - 2 * bw, y, bw, 20, () -> confirm(false)).icon("check")
                .setEnabledIf(v -> actionable()));
        panel.child(
            button("return", this::restoreLabel, w - 12 - bw, y, bw, 20, () -> confirm(true))
                .variant(MiaoButton.Variant.PRIMARY)
                .icon("pin")
                .setEnabledIf(v -> ready()));
    }

    private String restoreLabel() {
        if (current() != null && current().unplaced) return text("review");
        return text(canTeleport ? "teleport" : "restore");
    }

    private String note(Order row) {
        if (tab == NETWORK) return text("owner_only");
        if (tab == HISTORY) return text("history_hint");
        switch (row.status) {
            case READY:
                if (row.unplaced) return text("review_hint");
                return text(canTeleport ? "teleport_hint" : "restore_hint");
            case CHECK:
                return text("failed_hint");
            case WAITING:
                return text("waiting_hint");
            case PLANNING:
                return text("planning_hint");
            case WAITING_PLAYER:
                return text("waiting_player_hint");
            case COMPLETED:
                return text("archive_hint");
            default:
                return text("sort_hint");
        }
    }

    private String materialStatus(int state) {
        switch (state) {
            case CRAFTING:
                return text("crafting");
            case READY:
                return text("done");
            case WAITING:
                return text("queued");
            default:
                return text("check_short");
        }
    }

    private void mountDetails(int slot, int y, int width, int height) {
        Band details = new Band("details" + slot, 2, y, width, height, index -> {
            materialRow = index;
            syncScroll();
        });
        detailBands.add(details);
        details.setEnabledIf(v -> selected >= 0 && selected == first + slot);
        int w = width - GUTTER;
        details.child(orderCanvas((c, a, b, theme) -> {
            Order order = current();
            if (order == null) return;
            ctx.skin()
                .surfaces()
                .inset()
                .draw(c, 0, 0, a, b, theme);
            int types = order.materials.size();
            if (types == 0) {
                boolean waiting = tab == MINE && (order.status == PLANNING || order.status == WAITING_PLAYER);
                txt(waiting ? note(order) : text("no_details"), 8, 0, a - 16, b, ink.textMuted(), Alignment.Center);
                return;
            }
            int start = zh ? 100 : 146;
            String title = text(tab == HISTORY ? "ordered" : "details", types);
            txt(title, 8, 0, start - 10, 20, ink.textTitle(), Alignment.CenterLeft);
            txt(note(order), start, 0, a - start - 8, 20, ink.textMuted(), Alignment.CenterRight);
        }).pos(0, 0)
            .size(w, height));
        int cw = narrow ? w - 8 : (w - 14) / 2;
        for (int i = 0; i < (narrow ? 3 : 4); i++) {
            int x = 4 + (narrow ? 0 : i % 2 * (cw + 6));
            int top = 20 + (narrow ? 22 * i : 30 * (i / 2));
            mountCell(details, i, x, top, cw, narrow ? 20 : 27);
        }
        orderBand.child(details);
    }

    private Material material(int slot) {
        Order order = current();
        int index = materialRow * (narrow ? 1 : 2) + slot;
        return order == null || index >= order.materials.size() ? null : order.materials.get(index);
    }

    private void mountCell(Band details, int slot, int x, int y, int width, int height) {
        MiaoDraw.Canvas card = orderCanvas((c, w, h, theme) -> {
            Material item = material(slot);
            if (item == null) return;
            ctx.skin()
                .surfaces()
                .card()
                .draw(c, 0, 0, w, h, theme);
            drawItem(c, theme, item, w, h);
        }).pos(x, y)
            .size(width, height);
        card.tooltipBuilder(tip -> {
            Material item = material(slot);
            if (item != null) tip.addLine(item.name + "  " + item.quantity);
        })
            .tooltipAutoUpdate(true);
        details.child(card);
    }

    private void drawItem(ModularGuiContext c, WidgetTheme theme, Material item, int w, int h) {
        int iy = (h - 18) / 2;
        V8ControlSurfaces.texture(ctx, Surface.SLOT_READ_ONLY)
            .draw(c, 4, iy, 18, 18, theme);
        item.icon.draw(c, 5, iy + 1, 16, 16, theme);
        int statusWidth = zh ? 49 : 62, statusX = w - statusWidth;
        int qtyWidth = Math.max(
            36,
            Math.min(
                w / 2,
                TextRenderer.getFontRenderer()
                    .getStringWidth(item.quantity) + 2));
        int qtyX = statusX - 8 - qtyWidth;
        txt(item.name, 27, 0, qtyX - 30, h, ink.textBody(), Alignment.CenterLeft);
        txt(item.quantity, qtyX, 0, qtyWidth, h, ink.textTitle(), Alignment.CenterRight);
        GuiDraw.drawRect(statusX, (h - 12) / 2, 1, 12, ink.divider());
        txt(materialStatus(item.status), statusX, 0, statusWidth, h, color(item.status), Alignment.Center);
    }

    private int progressWidth() {
        return !narrow ? 151 : zh ? 101 : 92;
    }

    private int orderTextInset() {
        return narrow && !zh ? 36 : 40;
    }

    private void mountRow(int slot, int top, int width, int height, boolean after) {
        MiaoButton row = button(
            "order" + slot + (after ? "b" : ""),
            () -> "",
            0,
            top,
            width,
            height,
            () -> toggle(first + slot)).variant(MiaoButton.Variant.ROW)
                .selectedIf(() -> selected == first + slot)
                .setEnabledIf(
                    v -> slot < visible() && first + slot < rows().size()
                        && after == (selected >= 0 && selected < first + slot));
        row.overlay((c, x, y, w, h, theme) -> withOrderFont(() -> {
            if (first + slot >= rows().size()) return;
            Order order = rows().get(first + slot);
            int band = progressWidth(), bx = x + w - band - 28, x0 = x + orderTextInset();
            order.icon.draw(c, x + 8, y + (h - 24) / 2, 24, 24, theme);
            int qty = TextRenderer.getFontRenderer()
                .getStringWidth(order.quantity) + 2;
            int name = Math.min(
                bx - x0 - 51 - qty,
                TextRenderer.getFontRenderer()
                    .getStringWidth(order.name) + 2);
            txt(order.name, x0, y + 3, name, 17, ink.textTitle(), Alignment.CenterLeft);
            txt(order.quantity, x0 + name + 5, y + 3, qty, 17, ink.textLabel(), Alignment.CenterLeft);
            txt(order.time, bx - 47, y + 3, 39, 17, ink.textMuted(), Alignment.CenterRight);
            int tw = zh ? 26 : 52;
            txt(
                text(order.blueprint ? "blueprint" : "structure"),
                x0,
                y + 20,
                tw,
                16,
                ink.textLabel(),
                Alignment.CenterLeft);
            txt(order.site, x0 + tw + 3, y + 20, bx - x0 - tw - 5, 16, ink.textBody(), Alignment.CenterLeft);
            if (tab == HISTORY) {
                txt(
                    text(order.shared ? "shared" : "personal"),
                    bx,
                    y + 4,
                    band,
                    15,
                    order.shared ? ink.statusInfo() : ink.statusOnline(),
                    Alignment.CenterRight);
                String id = order.id.substring(0, Math.min(order.id.length(), 8));
                txt("#" + id, bx, y + 20, band, 15, ink.textMuted(), Alignment.CenterRight);
            } else {
                int pct = order.status == CRAFTING ? 37 : 31;
                String progress = (order.status == CRAFTING ? "≈" : "") + order.percent + "%";
                txt(status(order.status), bx, y + 3, band - pct, 16, color(order.status), Alignment.CenterLeft);
                txt(progress, bx + band - pct, y + 3, pct, 16, ink.textLabel(), Alignment.CenterRight);
                V8ControlSurfaces.progressBar(
                    ctx,
                    bx,
                    y + 23,
                    band,
                    8,
                    order.percent / 100f,
                    order.status == READY || order.status == COMPLETED ? ink.statusOnline() : ink.progressA(),
                    ink.progressB());
            }
            MiaoDraw.drawTintedIcon(
                ctx.skin(),
                c,
                selected == first + slot ? "arrow_up" : "chevron_down",
                x + w - 19,
                y + (h - 11) / 2,
                11,
                ink.iconTint(),
                theme);
        }));
        row.tooltipBuilder(tip -> withOrderFont(() -> {
            if (first + slot >= rows().size()) return;
            Order order = rows().get(first + slot);
            int room = width - progressWidth() - 28 - orderTextInset();
            FontRenderer font = TextRenderer.getFontRenderer();
            if (font.getStringWidth(order.name) + font.getStringWidth(order.quantity) + 55 > room)
                tip.addLine(order.name);
            if (font.getStringWidth(order.site) + (zh ? 31 : 58) > room) tip.addLine(order.site);
            if (tab == HISTORY && order.id.length() > 8) tip.addLine("#" + order.id);
        }))
            .tooltipAutoUpdate(true);
        orderBand.child(row);
    }
}
