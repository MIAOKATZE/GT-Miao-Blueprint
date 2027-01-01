// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.HologramPrivateNativeWire.*;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.LinkOption;
import java.nio.file.StandardOpenOption;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import net.minecraft.client.Minecraft;
import net.minecraft.network.INetHandler;

import com.miaokatze.gtmb.client.hologram.HologramOwnedPlacementProgress.CommitReceipt;
import com.miaokatze.gtmb.client.hologram.HologramOwnedPlacementProgress.Outcome;
import com.miaokatze.gtmb.client.hologram.HologramOwnedPlacementProgress.Phase;
import com.miaokatze.gtmb.client.hologram.HologramOwnedPlacementProgress.Ticket;
import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.hologram.HologramPlacementTiming;
import com.miaokatze.gtmb.hologram.HologramPrivateNativeWire;
import com.miaokatze.gtmb.hologram.HologramPrivateNativeWire.Reply;
import com.miaokatze.gtmb.hologram.HologramPrivateNativeWire.Request;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintPairStore;

/** Submit a saved version to a dedicated server. No compressed source frame exists until its explicit cache miss. */
public final class HologramClientRemoteNativePlacement {

    private static volatile Task active;
    private static Consumer<Request> wire;

    private HologramClientRemoteNativePlacement() {}

    public static void install() {
        install(HologramPrivateNativeWire::send);
        HologramPrivateNativeWire.listen(HologramClientRemoteNativePlacement::receive);
    }

    static void install(Consumer<Request> sender) {
        wire = sender;
    }

    static boolean available() {
        return wire != null;
    }

    static UUID previewId(HologramLibraryClient.DisplaySource source) {
        Task task = active;
        return task != null && task.sourceFiles == source
            && task.ready
            && !task.cancelled
            && !task.retired
            && task.ticket == null
            && task.version.getAsBoolean() ? task.prepare.id : null;
    }

    static boolean preparing(HologramLibraryClient.DisplaySource source) {
        Task task = active;
        return task != null && task.sourceFiles == source
            && !task.ready
            && !task.cancelled
            && !task.retired
            && task.ticket == null
            && task.version.getAsBoolean();
    }

    static void prepare(HologramLibraryClient owner, HologramLibraryClient.DisplaySource source, Minecraft client) {
        if (wire == null || active != null
            || source.nativeReceipt == null
            || source.nativeVersion == null
            || !source.nativeVersion.getAsBoolean()
            || source.state == null
            || source.state.nativeViewport == null
            || source.state.nativeViewport.placement == null
            || client.isIntegratedServerRunning()
            || client.getNetHandler() == null
            || owner.config()
                .getInteger("nativeSavedProtocol") != HologramPrivateNativeWire.VERSION)
            return;
        UUID tool;
        try {
            tool = UUID.fromString(HologramLibraryClient.projectorId(client.thePlayer.getHeldItem()));
        } catch (RuntimeException bad) {
            return;
        }
        Request req = new Request();
        req.op = PREPARE;
        req.id = UUID.randomUUID();
        req.tool = tool;
        req.dimension = client.thePlayer.dimension;
        var receipt = source.nativeReceipt;
        req.sha = receipt.physicalHash;
        Task task = new Task(owner, req, client.getNetHandler(), client.theWorld, source);
        active = task;
        owner.projectedWork(() -> {
            FileChannel channel = FileChannel.open(receipt.source, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
            try {
                req.length = Math.toIntExact(channel.size());
                if (req.length < 1 || req.length > com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintLimits.FILE_BYTES)
                    throw new IOException("原生文件过大");
                synchronized (task) {
                    if (task.retired) {
                        channel.close();
                        return;
                    }
                    task.file = channel;
                }
                owner.projectedMain(() -> {
                    if (task.retired) return;
                    if (task.cancelled || !task.version.getAsBoolean() || client.getNetHandler() != task.connection) {
                        task.finish(Outcome.CANCELLED, 0, 0, 0, "已取消或保存版本已改变");
                        return;
                    }
                    task.preparedRequestSent = true;
                    HologramPlacementTiming.clientPhase("blueprint", req.id, "prepare_send");
                    wire.accept(req);
                    task.sendBegin();
                });
            } catch (IOException | RuntimeException e) {
                channel.close();
                throw e;
            }
        }, failure -> task.finish(Outcome.FAILED, 0, 0, 0, "无法打开指定的已保存版本"));
    }

    static boolean start(HologramLocalPlacement.Submission source, Minecraft client) {
        Task task = active;
        if (task == null || task.sourceFiles != source.source()
            || task.ticket != null
            || task.retired
            || task.cancelled
            || task.world != client.theWorld
            || task.connection != client.getNetHandler()
            || !task.version.getAsBoolean()
            || !source.current()) return false;
        Request req = new Request();
        req.op = BEGIN;
        req.id = task.prepare.id;
        req.tool = task.prepare.tool;
        req.intent = HologramNetwork.nextConstructionIntentSequence();
        if (req.intent <= 0) return false;
        var opts = source.intent();
        req.x = opts.getInteger("x");
        req.y = opts.getInteger("y");
        req.z = opts.getInteger("z");
        req.dimension = client.thePlayer.dimension;
        req.pose = opts.getIntArray("previewPose");
        req.sources = opts.getInteger("reviewedSources");
        req.voucher = opts.getBoolean("voucherRequested");
        req.strictPayment = opts.getBoolean("strictPayment");
        req.bindingSlots = opts.getIntArray("savedBindingSlots");
        task.ticket = HologramBackgroundTasks
            .beginOwnedPlacement(req.id, HologramNativeUiText.reason("原生蓝图施工"), task::cancel);
        if (task.ticket == null) return false;
        HologramLocalPlacement.INSTANCE.bindTransport(source, task.ticket);
        HologramPlacementTiming.clientRequest("blueprint", req.id);
        task.source = source;
        task.begin = req;
        task.sendBegin();
        return true;
    }

    static void release(HologramLibraryClient.DisplaySource source) {
        Task task = active;
        if (task == null || task.sourceFiles != source || task.ticket != null) return;
        try {
            task.cancel();
        } finally {
            task.retire();
        }
    }

    /** Net thread only transfers the bounded decoded reply to the owner thread. Old connections cannot revive a job. */
    static void receive(Reply m, INetHandler connection) {
        Task t = active;
        if (t != null && !t.retired && t.connection == connection && t.prepare.id.equals(m.id)) t.inbox.offer(m);
    }

    static void tick(Minecraft client) {
        Task t = active;
        if (t == null) return;
        if (client == null || client.theWorld != t.world || client.getNetHandler() != t.connection) {
            t.finish(Outcome.CANCELLED, 0, 0, 0, "连接已关闭；服务器按已落方块结算");
            return;
        }
        Reply m;
        while (t == active && (m = t.inbox.poll()) != null) t.accept(m);
        if (t == active && System.nanoTime() - t.last > TimeUnit.MINUTES.toNanos(3)) {
            if (t.beginSent) t.waitingForServer = true;
            else if (t.ticket != null || !t.ready) {
                t.cancel();
                t.finish(Outcome.FAILED, 0, 0, 0, "等待服务器施工回执超时，不能确认结果");
            }
        }
    }

    static boolean waitingForServer(Ticket ticket) {
        Task t = active;
        return t != null && t.ticket == ticket && t.waitingForServer;
    }

    static void show() {
        Task t = active;
        if (t != null && t.ticket != null) HologramBackgroundTasks.showOwnedPlacement(t.ticket);
    }

    private static final class Task {

        final HologramLibraryClient owner;
        final Request prepare;
        final INetHandler connection;
        final Object world;
        final HologramLibraryClient.DisplaySource sourceFiles;
        final NativeBlueprintPairStore.AdmissionVersion version;
        final ArrayBlockingQueue<Reply> inbox = new ArrayBlockingQueue<>(64);
        HologramLocalPlacement.Submission source;
        Request begin;
        Ticket ticket;
        FileChannel file;
        volatile boolean retired;
        boolean preparedRequestSent, beginSent, cancelled, reading, started, ready, waitingForServer;
        long seen, last = System.nanoTime();

        Task(HologramLibraryClient owner, Request prepare, INetHandler connection, Object world,
            HologramLibraryClient.DisplaySource sourceFiles) {
            this.owner = owner;
            this.prepare = prepare;
            this.connection = connection;
            this.world = world;
            this.sourceFiles = sourceFiles;
            version = sourceFiles.nativeVersion;
        }

        void sendBegin() {
            if (!preparedRequestSent || begin == null || beginSent || retired || cancelled) return;
            if (!source.canSend(HologramLocalPlacement.INSTANCE, Minecraft.getMinecraft(), ticket)
                || !version.getAsBoolean()) {
                cancel();
                finish(Outcome.CANCELLED, 0, 0, 0, "已取消或保存版本已改变");
                return;
            }
            beginSent = true;
            last = System.nanoTime();
            HologramPlacementTiming.clientPhase("blueprint", begin.id, "begin");
            try {
                wire.accept(begin);
            } catch (RuntimeException | LinkageError uncertain) {
                // The packet may already have entered transport. Keep its owner and await an exact reply.
                waitingForServer = true;
                return;
            }
            if (!retired && !cancelled && active == this)
                HologramAssemblyAnimation.approach(begin.id, begin.intent, source.display(), true);
        }

        boolean cancel() {
            if (retired || cancelled) return false;
            cancelled = true;
            if (preparedRequestSent) {
                Request m = new Request();
                m.id = prepare.id;
                m.op = CANCEL;
                wire.accept(m);
            }
            return true;
        }

        void accept(Reply m) {
            if (m.seq <= seen || m.offset > prepare.length) return;
            seen = m.seq;
            last = System.nanoTime();
            waitingForServer = false;
            if (!started && (m.op == COMPLETE
                || m.op == PROGRESS && !HologramPrivateNativeWire.PREPARING_PROGRESS.equals(m.message))) {
                started = true;
                HologramLibraryMaterialReviewScreen.closeSubmitted(Minecraft.getMinecraft(), source);
            }
            switch (m.op) {
                case NEED -> {
                    if (cancelled || reading) return;
                    if (!version.getAsBoolean()) {
                        cancel();
                        return;
                    }
                    if (m.offset >= prepare.length) {
                        cancel();
                        finish(Outcome.FAILED, 0, 0, 0, "无效的服务器上传偏移");
                        return;
                    }
                    if (ticket != null) HologramBackgroundTasks
                        .observeOwnedPlacement(ticket, Phase.PREFLIGHT, m.seq, m.offset, prepare.length);
                    reading = true;
                    owner.projectedWork(() -> {
                        ByteBuffer bytes = ByteBuffer.allocate(Math.min(FRAME, prepare.length - m.offset));
                        long at = m.offset;
                        while (bytes.hasRemaining()) {
                            int n = file.read(bytes, at);
                            if (n <= 0) throw new EOFException();
                            at += n;
                        }
                        owner.projectedMain(() -> {
                            reading = false;
                            if (retired || cancelled) return;
                            if (!version.getAsBoolean()) {
                                cancel();
                                return;
                            }
                            Request data = new Request();
                            data.op = DATA;
                            data.id = prepare.id;
                            data.offset = m.offset;
                            data.bytes = bytes.array();
                            wire.accept(data);
                        });
                    }, failure -> {
                        cancel();
                        finish(Outcome.FAILED, 0, 0, 0, "原生源读取失败");
                    });
                }
                case READY -> {
                    ready = true;
                    HologramPlacementTiming.clientPhase("blueprint", prepare.id, "prepare_ready");
                    closeFile();
                }
                case PROGRESS -> {
                    if (ticket == null) return;
                    Phase phase = HologramPrivateNativeWire.PREPARING_PROGRESS.equals(m.message) ? Phase.ADMISSION
                        : Phase.EXECUTING;
                    HologramBackgroundTasks
                        .observeOwnedPlacement(ticket, phase, m.seq, (long) m.placed + m.satisfied, m.total);
                }
                case COMPLETE -> {
                    if (ticket == null) return;
                    if (m.placed == 0) HologramAssemblyAnimation.withdraw(begin.id, begin.intent);
                    HologramPlacementTiming.clientPhase("blueprint", begin.id, "complete_seen");
                    var receipt = new CommitReceipt(
                        m.id,
                        m.seq,
                        m.placed == 0 ? Outcome.NO_WORK : Outcome.SUCCESS,
                        m.placed,
                        m.satisfied,
                        m.total);
                    HologramBackgroundTasks
                        .acceptOwnedPlacementCommit(ticket, receipt, HologramNativeUiText.reason(m.message));
                    retire();
                    HologramLocalPlacement.INSTANCE.committed(source, ticket, receipt, m.offset > 0);
                }
                case FAILED, CANCELLED -> finish(
                    m.op == FAILED ? Outcome.FAILED : Outcome.CANCELLED,
                    m.placed,
                    m.satisfied,
                    m.total,
                    m.message);
                default -> {}
            }
        }

        void finish(Outcome outcome, int placed, int satisfied, int total, String why) {
            if (active != this || retired) return;
            if (ticket == null) {
                retire();
                return;
            }
            if (begin != null && placed == 0) HologramAssemblyAnimation.withdraw(begin.id, begin.intent);
            HologramBackgroundTasks.finishOwnedPlacement(
                ticket,
                seen + 1,
                outcome,
                placed,
                satisfied,
                total,
                HologramNativeUiText.reason(why));
            retire();
            HologramLocalPlacement.INSTANCE.stopped(source, ticket, outcome == Outcome.CANCELLED);
        }

        synchronized void retire() {
            retired = true;
            if (active == this) active = null;
            closeFile();
        }

        synchronized void closeFile() {
            if (file != null) try {
                file.close();
            } catch (IOException ignored) {} finally {
                file = null;
            }
        }
    }
}
