// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import static com.miaokatze.gtmb.hologram.HologramPrivateNativeWire.*;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.IntSupplier;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;

import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintEdits;
import com.miaokatze.gtmb.util.ServerTaskScheduler;

/**
 * Exact authenticated connection -> per-player private cache -> same world/inventory transaction as single player.
 * The world thread only handles bounded controls and actor validation; source I/O + hashing run on the writer.
 */
final class HologramPrivateNativeServer implements AutoCloseable {

    private static final int PROGRESS_INTERVAL_TICKS = 5;
    private static final String QUEUE_FULL = "服务器原生蓝图队列已满";

    interface Sink {

        void reply(EntityPlayerMP actor, Reply m);
    }

    private static HologramPrivateNativeServer live;
    private final Path saveRoot;
    private final Sink send;
    private final IntSupplier slots;
    private final ThreadPoolExecutor io;
    private HologramPrivateNativeCache cache; // I/O worker only
    private final Map<UUID, Active> requests = new HashMap<>();
    private final java.util.concurrent.atomic.AtomicInteger retiring = new java.util.concurrent.atomic.AtomicInteger();
    private final WeakHashMap<HologramWorkspace.ActionEndpoint, Seen> recent = new WeakHashMap<>();
    private boolean closed;
    private final java.util.concurrent.atomic.AtomicInteger requestedSlots = new java.util.concurrent.atomic.AtomicInteger();

    HologramPrivateNativeServer(Path saveRoot, IntSupplier slots, Sink send) {
        this.saveRoot = saveRoot;
        this.slots = slots;
        this.send = send;
        io = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(48), r -> {
            Thread t = new Thread(r, "GTMB private saved blueprint I/O");
            t.setDaemon(true);
            return t;
        });
    }

    static void receive(HologramWorkspace.ActionEndpoint ep, Request m, boolean busy) {
        if (!HologramWorkspace.currentActionEndpoint(ep)) return;
        if (live == null) {
            if (m == null || m.op != PREPARE || !toolCurrent(ep, m)) {
                if (m != null && (m.op == PREPARE || m.op == BEGIN) && m.id != null)
                    HologramPrivateNativeWire.reply(ep.player, new Reply(FAILED, m.id, 0, 0, 0, 0, 1, "无施工权限或蓝图准备已失效"));
                return;
            }
            var svc = HologramLibraryFacade.backend();
            if (svc == null || svc.config() == null) {
                HologramPrivateNativeWire.reply(ep.player, new Reply(FAILED, m.id, 0, 0, 0, 0, 1, "服务器蓝图服务未就绪"));
                return;
            }
            Path root = ep.world.getSaveHandler()
                .getWorldDirectory()
                .toPath();
            live = new HologramPrivateNativeServer(
                root,
                () -> svc.config().nativeCacheSlots,
                HologramPrivateNativeWire::reply);
        }
        live.accept(ep, m, busy);
    }

    static void tickLive() {
        if (live != null) live.tick();
    }

    /** A quote may borrow the authenticated preview only until a placement begins or the source is retired. */
    static HologramNativeLocalConstruction.Prepared preview(HologramWorkspace.ActionEndpoint endpoint, UUID request,
        String sha) {
        var active = live == null ? null : live.requests.get(endpoint.actor);
        return active != null && active.ep == endpoint
            && !active.retired
            && active.begin == null
            && active.source.id.equals(request)
            && sha.equals(active.source.sha)
            && toolCurrent(endpoint, active.source) ? active.prepared : null;
    }

    /** Admin changes operate on the active world only; directory traversal stays on the cache I/O worker. */
    static void configChanged(HologramServerLibrary origin, int limit) {
        ServerTaskScheduler.scheduleServerTask(() -> {
            HologramPrivateNativeServer s = live;
            if (s == null || s.closed || HologramLibraryFacade.backend() != origin) return;
            if (s.requestedSlots.getAndSet(limit) != 0) return;
            s.io.execute(() -> {
                int value;
                while ((value = s.requestedSlots.getAndSet(0)) != 0) try {
                    if (s.cache != null && s.cache.slots() != value) s.cache.configure(value);
                } catch (IOException failure) {
                    org.apache.logging.log4j.LogManager.getLogger("GTMB")
                        .warn("Private native cache quota update", failure);
                }
            });
        });
    }

    static void stopLive() {
        if (live != null) {
            live.close();
            live = null;
        }
    }

    private static boolean toolCurrent(HologramWorkspace.ActionEndpoint ep, Request request) {
        if (!HologramWorkspace.currentActionEndpoint(ep)) return false;
        var p = ep.player;
        ItemStack tool = p.getHeldItem();
        return !p.isDead && p.capabilities.allowEdit
            && p.dimension == request.dimension
            && ItemNekoHologramProjector.isProjector(tool)
            && tool.hasTagCompound()
            && request.tool != null
            && request.tool.toString()
                .equals(
                    tool.getTagCompound()
                        .getString(HologramSessionKeys.TOOL_ID));
    }

    private static boolean allowed(HologramWorkspace.ActionEndpoint ep, Request begin) {
        return toolCurrent(ep, begin)
            && HologramProjectedMainPolicy.savedPlacementKey(
                HologramMaterials.read(ep.player.getHeldItem()),
                ep.player.capabilities.isCreativeMode) == begin.sources
            && HologramWorldFlow.worldPosition(begin.x, begin.y, begin.z, ep.world.getHeight())
            && ep.world.blockExists(begin.x, begin.y, begin.z);
    }

    private static final class Seen {

        long intent;
        UUID id;
        UUID rejectedPreparation;
        Reply reply;
    }

    private static final class Active {

        final HologramWorkspace.ActionEndpoint ep;
        final Request source;
        Request begin;
        HologramNativeLocalConstruction.Attempt attempt;
        HologramNativeLocalConstruction.Prepared prepared;
        volatile HologramPrivateNativeCache.Pin pin;
        volatile boolean retired;
        boolean loading, executing;
        int offset;
        long sequence, progressTick, last = System.nanoTime();
        HologramNativeLocalConstruction.Result reportedProgress;

        Active(HologramWorkspace.ActionEndpoint ep, Request source) {
            this.ep = ep;
            this.source = source;
        }
    }

    private HologramPrivateNativeCache cache(int limit) throws IOException {
        if (cache == null) cache = new HologramPrivateNativeCache(saveRoot, limit);
        else if (limit != cache.slots()) cache.configure(limit);
        return cache;
    }

    private void accept(HologramWorkspace.ActionEndpoint ep, Request m, boolean busy) {
        if (closed || m == null || m.id == null || !HologramWorkspace.currentActionEndpoint(ep)) return;
        Active a = requests.get(ep.actor);
        if (m.op == PREPARE) {
            if (!toolCurrent(ep, m) || a != null || requests.size() + retiring.get() >= 8) {
                recent.computeIfAbsent(ep, unused -> new Seen()).rejectedPreparation = m.id;
                send.reply(ep.player, new Reply(FAILED, m.id, 0, 0, 0, 0, 1, "过期或已有原生蓝图准备"));
                return;
            }
            Active next = new Active(ep, m);
            requests.put(ep.actor, next);
            int limit = slots.getAsInt();
            work(next, () -> {
                var c = cache(limit);
                c.expire(System.nanoTime());
                var pin = c.find(ep.actor, m.sha, m.length);
                if (pin == null) {
                    c.begin(ep.actor, m.id, m.sha, m.length, System.nanoTime());
                    return null;
                }
                return prepare(next, pin);
            });
            return;
        }
        if (m.op == BEGIN) {
            Seen seen = recent.computeIfAbsent(ep, unused -> new Seen());
            if (m.id.equals(seen.rejectedPreparation)) return;
            if (m.id.equals(seen.id)) {
                if (m.intent == seen.intent && seen.reply != null) send.reply(ep.player, seen.reply);
                return;
            }
            if (a == null || a.ep != ep || !a.source.id.equals(m.id)) {
                send.reply(ep.player, new Reply(FAILED, m.id, 0, 0, 0, 0, 1, busy ? QUEUE_FULL : "原生蓝图准备已失效"));
                return;
            }
            if (a.begin != null) return;
            // Refuse only the exact unconfirmed pin, with a sequence newer than any READY already sent.
            if (busy || !a.source.tool.equals(m.tool) || m.intent <= seen.intent || !allowed(ep, m)) {
                end(a, FAILED, 0, 0, 0, busy ? QUEUE_FULL : "无施工权限、目标越界或料源已改变");
                return;
            }
            seen.intent = m.intent;
            seen.id = m.id;
            seen.reply = null;
            a.begin = m;
            a.attempt = new HologramNativeLocalConstruction.Attempt(m.intent, m.id);
            a.last = System.nanoTime();
            startPrepared(a);
            return;
        }
        if (a == null || a.ep != ep || !a.source.id.equals(m.id)) return;
        if (m.op == CANCEL) {
            if (a.attempt == null) retire(a);
            else {
                a.attempt.stop();
                if (!a.executing) end(a, CANCELLED, 0, 0, 0, "施工已取消");
            }
            return;
        }
        if (a.executing || a.prepared != null) return;
        if (m.op != DATA || a.loading || m.offset != a.offset || !toolCurrent(ep, a.source)) {
            end(a, FAILED, 0, 0, 0, "上传非预期或上下文已变");
            return;
        }
        int limit = slots.getAsInt();
        work(a, () -> {
            var c = cache(limit);
            int next = c.append(ep.actor, m.id, m.offset, m.bytes, System.nanoTime());
            a.offset = next;
            if (next < a.source.length) return null;
            return prepare(a, c.finish(ep.actor, m.id));
        });
    }

    private HologramNativeLocalConstruction.Prepared prepare(Active a, HologramPrivateNativeCache.Pin pin)
        throws IOException {
        a.pin = pin;
        if (pin.entry.plan == null) pin.entry.plan = HologramNativeLocalConstruction.preparePinned(
            new HologramNativeBlueprintDraft(new NativeBlueprintEdits(pin.definition)),
            () -> true,
            () -> !a.retired);
        return pin.entry.plan.bound(() -> !a.retired && !pin.closed);
    }

    private void work(Active a, Callable<HologramNativeLocalConstruction.Prepared> op) {
        a.loading = true;
        a.last = System.nanoTime();
        try {
            io.execute(() -> {
                try {
                    if (a.retired) return;
                    var plan = op.call();
                    ServerTaskScheduler.scheduleServerTask(() -> {
                        if (a.retired) return;
                        a.loading = false;
                        a.last = System.nanoTime();
                        if (!toolCurrent(a.ep, a.source)) {
                            end(a, FAILED, 0, 0, 0, "施工上下文已变化");
                            return;
                        }
                        if (plan == null) {
                            emit(a, NEED, 0, 0, 0, "");
                            return;
                        }
                        a.prepared = plan;
                        emit(a, READY, 0, 0, 0, "");
                        startPrepared(a);
                    });
                } catch (Exception e) {
                    ServerTaskScheduler
                        .scheduleServerTask(() -> { if (!a.retired) end(a, FAILED, 0, 0, 0, e.getMessage()); });
                }
            });
        } catch (RejectedExecutionException full) {
            end(a, FAILED, 0, 0, 0, QUEUE_FULL);
        }
    }

    private void startPrepared(Active a) {
        Request b = a.begin;
        if (a.retired || a.executing || b == null || a.prepared == null) return;
        if (!allowed(a.ep, b)) {
            end(a, FAILED, 0, 0, 0, "施工上下文已变化");
            return;
        }
        a.executing = true;
        HologramNativeLocalConstruction.submit(
            a.attempt,
            a.prepared,
            () -> allowed(a.ep, b) ? a.ep.player : null,
            b.tool.toString(),
            b.dimension,
            new int[] { b.x, b.y, b.z },
            b.pose,
            b.sources,
            b.voucher,
            b.bindingSlots,
            b.strictPayment);
    }

    private void emit(Active a, int op, int placed, int satisfied, int total, String why) {
        Reply m = new Reply(op, a.source.id, a.offset, placed, satisfied, total, ++a.sequence, why);
        var seen = recent.get(a.ep);
        if (seen != null && a.source.id.equals(seen.id)) seen.reply = m;
        if (HologramWorkspace.currentActionEndpoint(a.ep)) send.reply(a.ep.player, m);
    }

    private void end(Active a, int op, int placed, int satisfied, int total, String why) {
        if (a.retired) return;
        if (!a.executing && a.attempt != null) a.attempt.finishResult(
            a.ep.player,
            op == COMPLETE ? HologramNativeLocalConstruction.Phase.COMPLETE
                : op == CANCELLED ? HologramNativeLocalConstruction.Phase.CANCELLED
                    : HologramNativeLocalConstruction.Phase.FAILED,
            placed,
            satisfied,
            total);
        retire(a);
        // Never leak an endpoint, upload, or source pin when the connection disappears during the last reply.
        try {
            emit(a, op, placed, satisfied, total, why);
        } catch (RuntimeException unavailable) {
            org.apache.logging.log4j.LogManager.getLogger("GTMB")
                .debug("Private native terminal reply unavailable", unavailable);
        }
    }

    /** Releasing an unconfirmed preview frees its exact file pin without a construction result. */
    private void retire(Active a) {
        if (a.begin == null) recent.computeIfAbsent(a.ep, unused -> new Seen()).rejectedPreparation = a.source.id;
        requests.remove(a.ep.actor, a);
        a.retired = true;
        if (a.attempt != null) a.attempt.stop();
        retiring.incrementAndGet();
        io.execute(() -> {
            try {
                if (cache != null) {
                    try {
                        if (a.attempt != null && a.attempt.admitted()) cache.promote(a.ep.actor, a.source.id);
                    } finally {
                        try {
                            cache.abort(a.ep.actor, a.source.id);
                        } finally {
                            cache.release(a.pin);
                        }
                    }
                }
            } catch (IOException e) {
                org.apache.logging.log4j.LogManager.getLogger("GTMB")
                    .warn("Private native cache cleanup", e);
            } finally {
                retiring.decrementAndGet();
            }
        });
    }

    void tick() {
        if (requests.isEmpty()) return;
        for (Active a : new ArrayList<>(requests.values())) {
            // Once handed to the common job, its original-slot Source owns execution validity.
            // Upload admission must never rewrite an already committed terminal result after a hand change.
            if (!HologramWorkspace.currentActionEndpoint(a.ep) || !a.executing && !toolCurrent(a.ep, a.source)) {
                if (a.attempt != null) a.attempt.stop();
                if (!a.executing) {
                    end(a, CANCELLED, 0, 0, 0, "原生施工已取消");
                    continue;
                }
            }
            if (!a.executing) {
                if (a.prepared == null && System.nanoTime() - a.last >= HologramPrivateNativeCache.TTL_NANOS)
                    end(a, FAILED, 0, 0, 0, "上传已超时");
                continue;
            }
            var r = a.attempt.result();
            switch (r.phase) {
                case PREPARING, EXECUTING -> progress(a, r);
                case COMPLETE -> {
                    a.offset = r.controllerRemaining ? 1 : 0;
                    end(a, COMPLETE, r.placed, r.satisfied, r.total, r.detail);
                }
                case CANCELLED -> end(a, CANCELLED, r.placed, r.satisfied, r.total, r.detail);
                case FAILED -> end(a, FAILED, r.placed, r.satisfied, r.total, r.detail);
                default -> {}
            }
        }
    }

    private void progress(Active a, HologramNativeLocalConstruction.Result current) {
        var previous = a.reportedProgress;
        long now = System.nanoTime();
        long tick = HologramWorkBudget.serverTickSerial();
        boolean preparing = current.phase == HologramNativeLocalConstruction.Phase.PREPARING;
        boolean phaseChanged = current.sequence > 0 && (previous == null || previous.phase != current.phase);
        boolean changed = previous != null && (previous.total != current.total
            || !preparing && (previous.placed != current.placed || previous.satisfied != current.satisfied
                || !Objects.equals(previous.detail, current.detail)));
        // Preserve the existing heartbeat for peers sharing this wire version.
        if (!phaseChanged && !(changed && tick - a.progressTick >= PROGRESS_INTERVAL_TICKS)
            && now - a.last < TimeUnit.SECONDS.toNanos(5)) return;
        a.reportedProgress = current;
        a.progressTick = tick;
        a.last = now;
        if (preparing) emit(a, PROGRESS, 0, 0, current.total, HologramPrivateNativeWire.PREPARING_PROGRESS);
        else emit(a, PROGRESS, current.placed, current.satisfied, current.total, current.detail);
    }

    @Override
    public void close() {
        if (closed) return;
        closed = true;
        for (Active a : new ArrayList<>(requests.values())) end(a, CANCELLED, 0, 0, 0, "服务器已停止");
        io.execute(() -> {
            if (cache != null) try {
                cache.close();
            } catch (IOException ignored) {}
        });
        io.shutdown();
        recent.clear();
        // The terminal reply precedes the final promote/release. Do not race a normal world reopen,
        // or interrupt an in-progress atomic publish just because storage is slow at shutdown.
        try {
            if (!io.awaitTermination(2, TimeUnit.SECONDS)) org.apache.logging.log4j.LogManager.getLogger("GTMB")
                .warn("Private blueprint I/O still draining after server stop");
        } catch (InterruptedException interrupted) {
            Thread.currentThread()
                .interrupt();
        }
    }
}
