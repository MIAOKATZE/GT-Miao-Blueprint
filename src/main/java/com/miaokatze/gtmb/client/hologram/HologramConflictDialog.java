// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.util.LinkedHashMap;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.network.INetHandler;

import org.lwjgl.input.Keyboard;

import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;
import com.miaokatze.gtmb.hologram.HologramConflictWire;
import com.miaokatze.gtmb.hologram.HologramConflictWire.Notice;
import com.miaokatze.miaoui.widget.MiaoControls.MiaoSegmentedControl;

/** A separate click authorizes the server's reviewed cells. Closing the panel grants no authority. */
public final class HologramConflictDialog extends HologramMuiScreen {

    private static final int WIDTH = 330, BODY = WIDTH - 28;
    private static final Receipts RECEIPTS = new Receipts();
    private final Notice notice;
    private final INetHandler connection;
    private final Object world, player;
    private final String tool;
    private final int slot;
    private final boolean creative;
    private boolean answered;
    private int destination;

    public static void install() {
        HologramConflictWire.listen((notice, from) -> {
            var client = Minecraft.getMinecraft();
            client.func_152344_a(() -> { receive(client, from, notice); });
        });
    }

    static boolean declined(UUID request) {
        return RECEIPTS.declined(request);
    }

    /** Keep only identifiers, including the player's decision until the separate placement receipt arrives. */
    static final class Receipts {

        private enum State {
            ASKED,
            DECLINED,
            CLOSED
        }

        private final LinkedHashMap<UUID, State> recent = new LinkedHashMap<>();

        boolean accept(Notice notice) {
            var previous = recent.get(notice.request());
            boolean question = notice.reason()
                .isEmpty();
            if (previous != null && (question || previous != State.ASKED)) return false;
            recent.put(notice.request(), question ? State.ASKED : State.CLOSED);
            if (recent.size() > 64) recent.remove(
                recent.keySet()
                    .iterator()
                    .next());
            return true;
        }

        void decline(UUID request) {
            recent.replace(request, State.ASKED, State.DECLINED);
        }

        boolean declined(UUID request) {
            return recent.get(request) == State.DECLINED;
        }
    }

    private static void receive(Minecraft client, INetHandler from, Notice notice) {
        if (client.getNetHandler() != from || client.theWorld == null
            || client.thePlayer == null
            || client.thePlayer.isDead
            || client.thePlayer.dimension != notice.dimension()
            || !RECEIPTS.accept(notice)) return;
        if (client.currentScreen instanceof HologramConflictDialog previous && previous.notice.request()
            .equals(notice.request())) {
            previous.answered = true;
            if ("dismiss".equals(notice.reason())) client.displayGuiScreen(null);
        }
        if ("dismiss".equals(notice.reason())) return;
        if (notice.reason()
            .isEmpty() && !ItemNekoHologramProjector.isProjector(client.thePlayer.getHeldItem())) {
            HologramConflictWire.reply(notice, -1);
            return;
        }
        new HologramConflictDialog(client, from, notice).openFrom(client.currentScreen);
    }

    private HologramConflictDialog(Minecraft client, INetHandler from, Notice notice) {
        super(
            "placement_conflict",
            WIDTH,
            notice.reason()
                .isEmpty() && notice.total() > 0 ? 214 : 151);
        this.notice = notice;
        connection = from;
        world = client.theWorld;
        player = client.thePlayer;
        slot = client.thePlayer.inventory.currentItem;
        creative = client.thePlayer.capabilities.isCreativeMode;
        tool = HologramLibraryClient.projectorId(client.thePlayer.getHeldItem());
    }

    @Override
    protected void buildPanel() {
        if (!notice.reason()
            .isEmpty()) {
            stopped();
            return;
        }
        boolean demolish = notice.total() > 0;
        HologramMuiTheme.header(panel(), () -> projectorOr("conflict.title", "放置位置有冲突"), WIDTH);
        panel().child(HologramMuiTheme.label(this::scope, 14, 36, BODY, 16, HologramMuiTheme.TEXT))
            .child(HologramMuiTheme.label(this::location, 14, 52, BODY, 16, HologramMuiTheme.MUTED));
        int footer = demolish ? 180 : 117;
        if (demolish) {
            panel().child(
                HologramMuiTheme.label(
                    () -> projectorOr("conflict.warning", "拆完后自动放置。若中途停止，已拆的方块不会还原。"),
                    14,
                    69,
                    BODY,
                    26,
                    HologramMuiTheme.ERROR));
            if (creative) panel().child(
                HologramMuiTheme.label(
                    () -> projectorOr("conflict.creative", "创造模式拆除不回收物品。"),
                    14,
                    106,
                    BODY,
                    25,
                    HologramMuiTheme.TEXT));
            else destinations();
        } else panel().child(
            HologramMuiTheme.label(
                () -> projectorOr("conflict.adjust", "原地调整朝向后自动放置，无需拆除。"),
                14,
                71,
                BODY,
                29,
                HologramMuiTheme.TEXT));
        panel().child(
            HologramMuiTheme.button(() -> projectorOr("native.ui.cancel", "取消"), 12, footer, 112, 22, this::cancel)
                .name("conflict_cancel"));
        Runnable confirm = () -> deferNativeCommand(() -> answer(destination));
        panel().child(
            (demolish
                ? HologramMuiTheme
                    .destructiveButton(() -> projectorOr("conflict.confirm", "拆除并放置"), 132, footer, 186, 22, confirm)
                : HologramMuiTheme
                    .primaryButton(() -> projectorOr("conflict.turn", "调整并放置"), 132, footer, 186, 22, confirm))
                        .name("conflict_confirm"));
    }

    private String scope() {
        if (notice.turns() == 0) return projectorOr("conflict.remove", "待拆除 %1$s 格", notice.total());
        if (notice.total() == 0) return projectorOr("conflict.rotate", "待转向 %1$s 格", notice.turns());
        return projectorOr("conflict.both", "待拆除 %1$s 格 · 待转向 %2$s 格", notice.total(), notice.turns());
    }

    private String location() {
        String point = notice.x() + ", " + notice.y() + ", " + notice.z();
        return switch (notice.reason()) {
            case "", "materials", "recovery", "timeout" -> projectorOr("conflict.first", "首个冲突位置  %1$s", point);
            default -> projectorOr("conflict.at", "受阻位置  %1$s", point);
        };
    }

    private void destinations() {
        panel().child(
            HologramMuiTheme.label(
                () -> HologramCutClient.text("confirmDemolitionDestination"),
                14,
                98,
                BODY,
                15,
                HologramMuiTheme.TITLE));
        var choices = new MiaoSegmentedControl(
            HologramEditorTheme.SKIN,
            () -> destination,
            value -> destination = value)
                .option("conflict_inventory", HologramCutClient.text("confirmDemolitionInventory"), null)
                .option("conflict_ae", HologramCutClient.text("confirmDemolitionAe"), null)
                .option("conflict_backpack", HologramCutClient.text("confirmDemolitionBackpack"), null);
        panel().child(
            choices.pos(12, 115)
                .size(WIDTH - 24, 24))
            .child(
                HologramMuiTheme.label(
                    () -> HologramCutClient.text("confirmDemolitionOverflow"),
                    14,
                    144,
                    BODY,
                    24,
                    HologramMuiTheme.MUTED));
    }

    private void stopped() {
        HologramMuiTheme.header(panel(), () -> projectorOr("conflict.stopped", "放置已停止"), WIDTH);
        panel()
            .child(
                HologramMuiTheme.label(
                    () -> projectorOr("conflict." + notice.reason(), "施工受阻，请核对现场。"),
                    14,
                    35,
                    BODY,
                    31,
                    HologramMuiTheme.ERROR))
            .child(HologramMuiTheme.label(this::location, 14, 68, BODY, 16, HologramMuiTheme.TEXT))
            .child(
                HologramMuiTheme.label(
                    () -> projectorOr("conflict.removed", "已拆除 %1$s / %2$s 格", notice.removed(), notice.total()),
                    14,
                    85,
                    BODY,
                    16,
                    HologramMuiTheme.MUTED))
            .child(
                HologramMuiTheme.primaryButton(() -> projectorOr("dialog.close", "关闭"), 202, 117, 116, 22, this::cancel)
                    .name("conflict_close"));
    }

    private void cancel() {
        deferEscapeAction(() -> answer(-1));
    }

    private void answer(int choice) {
        if (answered || mc.currentScreen != this) return;
        try {
            respond(choice);
        } finally {
            if (mc.currentScreen == this) mc.displayGuiScreen(null);
        }
    }

    private void respond(int choice) {
        if (answered) return;
        answered = true;
        var client = Minecraft.getMinecraft();
        if (!notice.reason()
            .isEmpty() || client.getNetHandler() != connection
            || client.theWorld != world
            || client.thePlayer != player
            || client.thePlayer.dimension != notice.dimension()) return;
        var held = client.thePlayer.getHeldItem();
        if (choice < 0) RECEIPTS.decline(notice.request());
        if (client.thePlayer.isDead || client.thePlayer.inventory.currentItem != slot
            || client.thePlayer.capabilities.isCreativeMode != creative
            || !ItemNekoHologramProjector.isProjector(held)
            || !tool.equals(HologramLibraryClient.projectorId(held))) choice = -1;
        HologramConflictWire.reply(notice, choice);
    }

    @Override
    protected boolean muiKeyBefore(char character, int key) {
        if (key == Keyboard.KEY_ESCAPE || key == Keyboard.KEY_E) cancel();
        return true;
    }

    @Override
    protected void onMuiClose() {
        respond(-1);
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }
}
