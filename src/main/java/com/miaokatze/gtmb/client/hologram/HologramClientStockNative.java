// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import net.minecraft.client.Minecraft;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.hologram.HologramPlacementTiming;
import com.miaokatze.gtmb.hologram.HologramStockActionTrace;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Command;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Confirmation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Key;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Phase;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Reply;

import gregtech.api.metatileentity.BaseMetaTileEntity;

/** One existing local confirmation, one exact client owner. Preview/material browsing never touches this writer. */
public final class HologramClientStockNative {

    static final long RESULT_NANOS = TimeUnit.SECONDS.toNanos(35);

    interface Wire {

        boolean begin(Confirmation value);

        boolean stop(Key key);
    }

    @Desugar
    record Context(Object handler, Object world, Object player, int dimension) {

        boolean same(Context other) {
            return other != null && handler != null
                && world != null
                && player != null
                && handler == other.handler
                && world == other.world
                && player == other.player
                && dimension == other.dimension;
        }
    }

    @Desugar
    record Owner(Object view, BooleanSupplier exactBeforeStart, BooleanSupplier visible, Consumer<String> notice,
        Consumer<Reply> terminal, BooleanSupplier detachedBeforeStart, Runnable started) {

        Owner(Object view, BooleanSupplier exactBeforeStart, BooleanSupplier visible, Consumer<String> notice,
            Consumer<Reply> terminal, BooleanSupplier detachedBeforeStart) {
            this(view, exactBeforeStart, visible, notice, terminal, detachedBeforeStart, () -> {});
        }

        Owner(Object view, BooleanSupplier exactBeforeStart, BooleanSupplier visible, Consumer<String> notice,
            Consumer<Reply> terminal) {
            this(view, exactBeforeStart, visible, notice, terminal, () -> false);
        }

        Owner(Object view, BooleanSupplier exactBeforeStart, BooleanSupplier visible, Consumer<String> notice,
            Runnable terminal) {
            this(view, exactBeforeStart, visible, notice, reply -> terminal.run());
        }
    }

    @Desugar
    record DeclarationSite(BaseMetaTileEntity controller,
        gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase<?> machine, int controllerId,
        int facing) {

        static DeclarationSite read(World world, TileEntity target) {
            if (world == null || !(target instanceof BaseMetaTileEntity base)
                || base.isInvalid()
                || base.getWorldObj() != world
                || base.getMetaTileID() <= 0
                || !(base
                    .getMetaTileEntity() instanceof gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase<?>machine))
                return null;
            return new DeclarationSite(
                base,
                machine,
                base.getMetaTileID(),
                machine.getExtendedFacing()
                    .ordinal());
        }

        boolean current(World world) {
            int x = controller.xCoord, y = controller.yCoord, z = controller.zCoord;
            return world != null && world.blockExists(x, y, z)
                && world.getTileEntity(x, y, z) == controller
                && equals(read(world, controller));
        }

        String description() {
            return projectorOr("stock.retain_matching", "保留现场已匹配的方块和仓室");
        }
    }

    /** Translate known vanilla-stock protocol reasons client-side. Older or external reasons stay intact. */
    private static String serverReason(String reason) {
        return HologramNativeUiText.reason(reason);
    }

    private static final class Attempt {

        boolean started;

        final Confirmation original;
        final Context context;
        final Owner owner;
        final BooleanSupplier customBegin;
        Key key;
        long deadline;
        int placed = -1;

        boolean placing() {
            return original.projection()
                .operation() == HologramStockNativeWire.Operation.BUILD;
        }

        boolean dismantling() {
            return original.projection()
                .operation() == HologramStockNativeWire.Operation.DEMOLISH;
        }

        String operationLabel() {
            if (dismantling()) return projectorOr("native.demolition.operation_label", "整机拆除");
            return HologramNativeControllerState.label(
                original.projection()
                    .operation());
        }

        boolean beginSent, stopSent, waitingForServer, detached;

        boolean retiredSite() {
            return owner.view instanceof HologramScreen screen && screen.retiredIsoSite();
        }

        boolean visible() {
            return !retiredSite() && owner.visible.getAsBoolean();
        }

        boolean canStart() {
            return !retiredSite() && (detached ? owner.detachedBeforeStart : owner.exactBeforeStart).getAsBoolean();
        }

        Attempt(Confirmation original, Context context, Owner owner, long deadline, BooleanSupplier customBegin) {
            this.original = original;
            this.context = context;
            this.owner = owner;
            this.deadline = deadline;
            this.customBegin = customBegin;
        }
    }

    static final class Flow {

        private final Wire wire;
        private Attempt active;
        private String terminalHud = "";
        private Phase terminalPhase;

        Phase hudPhase() {
            return active == null ? terminalPhase : Phase.ACTIVE;
        }

        boolean stopping() {
            return active != null && active.stopSent;
        }

        private Context terminalContext;
        private long terminalAt;

        Flow(Wire wire) {
            this.wire = wire;
        }

        boolean submit(Confirmation original, Context context, Owner owner, long now) {
            return submit(original, context, owner, now, null);
        }

        boolean submit(Confirmation original, Context context, Owner owner, long now, BooleanSupplier customBegin) {
            retireChangedContext(context);
            if (active != null) {
                owner.notice.accept(projectorOr("stock.request_busy", "另一个原生施工请求尚未结束，请先核对现场。"));
                return false;
            }
            if (context == null || !context.same(context) || !owner.exactBeforeStart.getAsBoolean()) {
                owner.notice.accept(projectorOr("stock.request_stale", "当前确认已变化，未发送施工指令。"));
                return false;
            }
            var attempt = new Attempt(original, context, owner, now + RESULT_NANOS, customBegin);
            active = attempt;
            terminalHud = "";
            HologramPlacementTiming.clientRequest(
                "structure",
                original.key()
                    .request());
            return begin(attempt, now);
        }

        private boolean begin(Attempt attempt, long now) {
            if (active != attempt || attempt.beginSent || !attempt.canStart()) {
                if (active == attempt) discard(attempt);
                if (attempt.visible()) attempt.owner.notice.accept(projectorOr("stock.start_stale", "当前确认已变化，未开始施工。"));
                return false;
            }
            Confirmation issued = attempt.original;
            attempt.key = issued.key();
            attempt.beginSent = true; // A thrown transport may already have handed the frame off; do not retry.
            attempt.deadline = now + RESULT_NANOS;
            try {
                HologramPlacementTiming.clientPhase(
                    "structure",
                    issued.key()
                        .request(),
                    "begin");
                boolean sent = attempt.customBegin != null ? attempt.customBegin.getAsBoolean() : wire.begin(issued);
                if (!sent) {
                    discard(attempt); // Production writer returns false only before any wire send.
                    if (attempt.visible())
                        attempt.owner.notice.accept(projectorOr("stock.server_connection", "未提交施工：服务器连接不可用。"));
                    return false;
                }
            } catch (RuntimeException | LinkageError uncertain) {
                waitForServer(attempt);
                return true;
            }
            HologramStockActionTrace.event("client.sent", issued.key(), "BEGIN");
            if (active == attempt && !attempt.started && attempt.visible()) attempt.owner.notice
                .accept(projectorOr("stock.submitted", "已提交%1$s请求，等待服务器确认。", attempt.operationLabel()));
            return true;
        }

        void receive(Reply reply, Object from, Context current, long now) {
            retireChangedContext(current);
            Attempt attempt = active;
            if (attempt == null || current.handler != from
                || !attempt.context.same(current)
                || !attempt.original.key()
                    .request()
                    .equals(
                        reply.key()
                            .request())
                || attempt.original.key()
                    .sequence()
                    != reply.key()
                        .sequence())
                return;
            if (reply.phase() != Phase.ACTIVE) HologramStockActionTrace.event(
                "client.reply",
                reply.key(),
                reply.phase()
                    .name());
            if (!attempt.key.equals(reply.key()) || reply.phase() == Phase.CAPABLE
                || reply.placed() >= 0 && reply.placed() < attempt.placed) return;
            if (reply.phase() == Phase.UNKNOWN) {
                waitForServer(attempt);
                return;
            }
            if (!attempt.started && (reply.phase() == Phase.ACCEPTED || reply.phase() == Phase.ACTIVE
                || reply.phase() == Phase.COMPLETE)) {
                attempt.started = true;
                // Retain the preview before the acceptance callback closes the material window.
                // BEGIN alone can still be refused, in which case nothing should appear to move.
                if (reply.phase() == Phase.ACCEPTED && !attempt.stopSent
                    && attempt.placing()
                    && attempt.owner.view instanceof HologramScreen screen
                    && attempt.visible())
                    HologramAssemblyAnimation
                        .approach(attempt.key.request(), attempt.key.sequence(), screen.ui.session.state(), false);
                if (!attempt.retiredSite()) attempt.owner.started.run();
            }
            int previous = attempt.placed;
            attempt.placed = reply.placed();
            if (reply.phase() == Phase.ACCEPTED || reply.phase() == Phase.ACTIVE) {
                if (previous < attempt.placed && !attempt.stopSent) {
                    attempt.deadline = now + RESULT_NANOS;
                    attempt.waitingForServer = false;
                }
                return;
            }
            if (attempt.placing() && attempt.placed <= 0)
                HologramAssemblyAnimation.withdraw(attempt.key.request(), attempt.key.sequence());
            if (reply.phase() == Phase.COMPLETE) HologramLocalControllerGhost.complete(
                attempt.original.key()
                    .request());
            discard(attempt);
            if (reply.phase() == Phase.COMPLETE) HologramPlacementTiming.clientPhase(
                "structure",
                reply.key()
                    .request(),
                "complete_seen");
            // The transaction above must settle even after Esc. Never publish a retired site's result over a new one.
            if (attempt.retiredSite()) return;
            String reason = serverReason(reply.reason());
            String status = switch (reply.phase()) {
                case COMPLETE -> (attempt.placing()
                    ? projectorOr(
                        "stock.done_placement",
                        "%1$s完成，实际放置 %2$s 格。",
                        attempt.operationLabel(),
                        attempt.placed)
                    : projectorOr(
                        "stock.done_changes",
                        "%1$s完成，实际变更 %2$s 格。",
                        attempt.operationLabel(),
                        attempt.placed))
                    + (reason.isEmpty() ? "" : " " + reason);
                case STOPPED -> attempt.placing() && attempt.placed > 0 && "施工受阻，已提交结果保留。".equals(reply.reason())
                    ? projectorOr("stock.partial", "施工受阻，已建 %s 格保留。跳过数量见聊天栏。", attempt.placed)
                    : projectorOr("stock.stopped", "%1$s已停止，已确认 %2$s 格。", attempt.operationLabel(), attempt.placed)
                        + (reason.isEmpty() ? "" : " " + reason);
                case RECOVERY_PENDING -> projectorOr(
                    "stock.recovery_pending",
                    "%1$s结果待核定，已确认 %2$s 格。",
                    attempt.operationLabel(),
                    attempt.placed) + (reason.isEmpty() ? "" : " " + reason);
                case REFUSED -> reason.isEmpty() ? projectorOr("stock.submit_failed", "未提交施工，请检查当前状态后重试。") : reason;
                default -> reason;
            };
            // A retained site's own result must disappear immediately when the player switches tools or dismisses it.
            if (reply.phase() != Phase.COMPLETE && attempt.owner.view instanceof HologramScreen owner
                && HologramIsoSite.owns(owner)) {
                HologramIsoSite.rememberResult(owner, reply.phase(), status);
            } else rememberTerminal(attempt.context, reply.phase(), status, now);
            if (attempt.visible()) attempt.owner.notice.accept(status);
            if (attempt.placed > 0 || reply.phase() == Phase.COMPLETE
                || reply.phase() == Phase.STOPPED && attempt.placing() && !reason.isEmpty())
                attempt.owner.terminal.accept(reply);
        }

        void tick(Object view, Context context, long now) {
            retireChangedContext(context);
            Attempt attempt = active;
            if (attempt == null || view != null && attempt.owner.view != view) return;
            if (!attempt.beginSent && (!attempt.canStart() || now >= attempt.deadline)) {
                discard(attempt);
                if (attempt.visible()) attempt.owner.notice.accept(
                    now >= attempt.deadline ? projectorOr("stock.probe_no_confirmation", "服务器未确认支持此短请求；未发送施工指令。")
                        : projectorOr("stock.request_stale", "当前确认已变化，未发送施工指令。"));
            } else if (attempt.beginSent && now >= attempt.deadline) {
                waitForServer(attempt);
            }
        }

        void close(Object view, Context context) {
            retireChangedContext(context);
            Attempt attempt = active;
            if (attempt == null || attempt.owner.view != view) return;
            if (attempt.beginSent || attempt.owner.detachedBeforeStart.getAsBoolean()) attempt.detached = true;
            else discard(attempt);
        }

        UUID requestFor(Object view, Context context) {
            retireChangedContext(context);
            return active != null && active.owner.view == view ? active.original.key()
                .request() : null;
        }

        boolean pendingHere(Context context) {
            retireChangedContext(context);
            return active != null;
        }

        boolean cancelHere(Context context, long now) {
            if (!pendingHere(context)) return false;
            if (active.beginSent) return stopOnce(active);
            rememberTerminal(
                context,
                Phase.STOPPED,
                projectorOr("stock.reason_cancelled", "Cancelled before placement."),
                now);
            discard(active);
            return true;
        }

        String worldStatus(Context context, long now) {
            if (pendingHere(context)) {
                if (active.stopSent) return active.dismantling() ? projectorOr("native.demolition.stopping", "正在停止拆除")
                    : projectorOr("stock.hud_stopping", "Stopping placement");
                if (active.waitingForServer) return projectorOr("stock.hud_waiting", "Waiting for the server result");
                if (!active.beginSent) return projectorOr("stock.hud_preparing", "Confirming placement");
                return projectorOr(
                    "stock.confirmed_cells",
                    "%1$s: %2$s cells confirmed.",
                    active.operationLabel(),
                    Math.max(0, active.placed));
            }
            return terminalContext != null && terminalContext.same(context)
                && now - terminalAt < TimeUnit.SECONDS.toNanos(3) ? terminalHud : "";
        }

        private void rememberTerminal(Context context, Phase phase, String status, long now) {
            terminalContext = context;
            terminalPhase = phase;
            terminalHud = status;
            terminalAt = now;
        }

        void cancelCurrent() {
            if (active != null) cancelHere(active.context, System.nanoTime());
        }

        boolean pending(Object view) {
            return active != null && active.owner.view == view;
        }

        private void waitForServer(Attempt attempt) {
            if (attempt.waitingForServer || attempt.stopSent) return;
            attempt.waitingForServer = true;
            if (attempt.visible())
                attempt.owner.notice.accept(projectorOr("stock.hud_waiting", "Waiting for the server result"));
        }

        private boolean stopOnce(Attempt attempt) {
            if (attempt.stopSent) return false;
            attempt.stopSent = true;
            try {
                return wire.stop(attempt.key);
            } catch (RuntimeException | LinkageError unavailable) {
                return false;
            }
        }

        private void discard(Attempt attempt) {
            HologramLocalControllerGhost.finish(
                attempt.original.key()
                    .request());
            if (active == attempt) active = null;
        }

        private void retireChangedContext(Context current) {
            if (active != null && !active.context.same(current)) discard(active);
        }
    }

    static final Flow OWNER = new Flow(new Wire() {

        @Override
        public boolean begin(Confirmation value) {
            return HologramNetwork.sendStockNativeConfirmation(value);
        }

        @Override
        public boolean stop(Key key) {
            return HologramNetwork.sendStockNativeControl(key, Command.STOP);
        }
    });

    private HologramClientStockNative() {}

    public static void install() {
        HologramNetwork.setStockNativeReplies((reply, from) -> {
            Minecraft client = Minecraft.getMinecraft();
            client.func_152344_a(() -> {
                if (client.currentScreen instanceof HologramScreen screen
                    && screen.receiveNativeObservation(reply, from)) return;
                var siteReader = HologramIsoSite.reader();
                if (siteReader != null && siteReader.receiveNativeObservation(reply, from)) return;
                OWNER.receive(reply, from, context(client), System.nanoTime());
            });
        });
    }

    static Context context(Minecraft client) {
        return client == null || client.thePlayer == null || client.theWorld == null || client.getNetHandler() == null
            ? null
            : new Context(client.getNetHandler(), client.theWorld, client.thePlayer, client.thePlayer.dimension);
    }

    static UUID canonicalTool(String id) {
        if (id == null || id.length() != 36) return null;
        try {
            UUID value = UUID.fromString(id);
            return value.toString()
                .equals(id) && (value.getMostSignificantBits() != 0 || value.getLeastSignificantBits() != 0) ? value
                    : null;
        } catch (IllegalArgumentException bad) {
            return null;
        }
    }

}
