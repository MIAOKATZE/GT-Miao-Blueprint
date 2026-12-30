// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Command;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Key;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Phase;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Reply;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Request;
import com.miaokatze.gtmb.hologram.HologramWorkspace.ActionEndpoint;

/** Bounded transport inbox, sliced observations and replies. World-changing work belongs to ConstructionJobs. */
final class HologramStockNativeServer {

    private static final int PROGRESS_INTERVAL_TICKS = 5;

    @FunctionalInterface
    interface ReplySink {

        void send(ActionEndpoint endpoint, Reply reply);
    }

    private static final class Waiting implements AutoCloseable {

        final ActionEndpoint endpoint;
        final Request request;
        final HologramRequestGate.Lease slot;
        final HologramNativeProjectionJob.TargetOffer offer;
        HologramStockNativeEntry.Submission submission;
        boolean beginOnReady;
        HologramNativeProjectionJob.Observation observation;
        HologramNativeProjectionJob.Preparation preparation;

        Waiting(ActionEndpoint endpoint, Request request, HologramRequestGate.Lease slot,
            HologramNativeProjectionJob.TargetOffer offer) {
            this.endpoint = endpoint;
            this.request = request;
            this.slot = slot;
            this.offer = offer;
        }

        public void close() {
            try {
                if (observation != null) {
                    observation.close();
                    observation = null;
                }
                if (preparation != null) preparation.close();
            } finally {
                slot.close();
            }
        }
    }

    @com.github.bsideup.jabel.Desugar
    private record Identity(UUID actor, Key request) {}

    private static final class Owned {

        final ActionEndpoint endpoint;
        final Key key;
        final HologramStockNativeEntry entry;
        private long progressTick = HologramWorkBudget.serverTickSerial();
        private int reportedPlaced;
        private String reportedReason = "";

        Owned(ActionEndpoint endpoint, Key key, HologramStockNativeEntry entry) {
            this.endpoint = endpoint;
            this.key = key;
            this.entry = entry;
        }

        boolean updateProgress(long tick, int placed, String reason) {
            if (tick - progressTick < PROGRESS_INTERVAL_TICKS
                || placed == reportedPlaced && Objects.equals(reason, reportedReason)) return false;
            progressTick = tick;
            reportedPlaced = placed;
            reportedReason = reason;
            return true;
        }
    }

    private final ReplySink sink;
    private final HologramRequestGate requests = new HologramRequestGate(2, 64),
        controls = new HologramRequestGate(2, 64);
    private final ArrayDeque<Waiting> inbox = new ArrayDeque<>(), stops = new ArrayDeque<>();
    private final AtomicBoolean hasPendingInbox = new AtomicBoolean();
    private final Map<UUID, Owned> reporting = new LinkedHashMap<>();
    private final Map<Identity, Reply> results = new LinkedHashMap<>();
    private final Map<UUID, Waiting> preparing = new LinkedHashMap<>();
    private final Map<UUID, HologramNativeProjectionJob.PreparedTarget> prepared = new LinkedHashMap<>();
    private int preparedCells;
    private boolean draining;

    HologramStockNativeServer(ReplySink sink) {
        this.sink = sink;
    }

    boolean enqueue(ActionEndpoint endpoint, Request request) {
        return enqueue(endpoint, request, null);
    }

    boolean enqueue(ActionEndpoint endpoint, Request request, HologramNativeProjectionJob.TargetOffer offer) {
        if (request == null || endpoint == null || !HologramWorkspace.currentActionEndpoint(endpoint)) return false;
        boolean stop = request.command() == Command.STOP;
        var slot = (stop ? controls : requests).acquire(endpoint.connection);
        if (slot == null) return false;
        synchronized (inbox) {
            if ((stop ? stops : inbox).size() >= 64) {
                slot.close();
                return false;
            }
            (stop ? stops : inbox).addLast(new Waiting(endpoint, request, slot, offer));
            hasPendingInbox.set(true);
        }
        return true;
    }

    void tick(long deadline) {
        if (draining) return;
        boolean pending = hasPendingInbox.get();
        if (!pending && reporting.isEmpty()) return;
        draining = true;
        try {
            long tick = HologramWorkBudget.serverTickSerial();
            if (pending) {
                int sleeping = 0;
                for (int work = 0; work < 64 && (work == 0 || System.nanoTime() < deadline); work++) {
                    Waiting waiting;
                    synchronized (inbox) {
                        if (!stops.isEmpty()) {
                            waiting = stops.removeFirst();
                            if (stops.isEmpty() && inbox.isEmpty()) hasPendingInbox.set(false);
                        } else {
                            waiting = inbox.peekFirst();
                            if (waiting == null) {
                                hasPendingInbox.set(false);
                                break;
                            }
                            if (waiting.observation != null && !waiting.observation.readyAt(tick)) {
                                if (++sleeping >= inbox.size()) break;
                                inbox.addLast(inbox.removeFirst());
                                continue;
                            }
                            inbox.removeFirst();
                            if (stops.isEmpty() && inbox.isEmpty()) hasPendingInbox.set(false);
                        }
                    }
                    sleeping = 0;
                    boolean complete = true;
                    try {
                        if (waiting.slot.active() && HologramWorkspace.currentActionEndpoint(waiting.endpoint))
                            complete = dispatch(waiting, deadline);
                    } finally {
                        if (complete) finish(waiting);
                        else if (waiting.slot.active() && HologramWorkspace.currentActionEndpoint(waiting.endpoint)) {
                            synchronized (inbox) {
                                inbox.addLast(waiting);
                                hasPendingInbox.set(true);
                            }
                        } else finish(waiting);
                    }
                }
            }
            if (!reporting.isEmpty()) {
                for (Owned owned : new ArrayList<>(reporting.values())) {
                    var state = owned.entry.state();
                    var phase = state == HologramNativeProjectionJob.State.COMPLETE ? Phase.COMPLETE
                        : state == HologramNativeProjectionJob.State.RECOVERY_PENDING ? Phase.RECOVERY_PENDING
                            : state == HologramNativeProjectionJob.State.STOPPED ? Phase.STOPPED : Phase.ACTIVE;
                    int placed = owned.entry.placed();
                    String reason = owned.entry.reason();
                    if (phase != Phase.ACTIVE) {
                        reporting.remove(owned.endpoint.actor, owned);
                        remember(owned.endpoint, new Reply(owned.key, phase, placed, reason));
                    } else if (owned.updateProgress(tick, placed, reason))
                        emit(owned.endpoint, new Reply(owned.key, phase, placed, reason));
                }
            }
        } finally {
            draining = false;
        }
    }

    private boolean dispatch(Waiting waiting, long deadline) {
        if (waiting.observation != null) return advanceObservation(waiting, deadline);
        if (waiting.preparation != null) return advancePreparation(waiting, deadline);
        var endpoint = waiting.endpoint;
        var request = waiting.request;
        var key = request.key();
        var known = results.get(new Identity(endpoint.actor, key));
        if (known != null) {
            emit(endpoint, known);
            return true;
        }
        var owned = reporting.get(endpoint.actor);
        boolean exact = owned != null && owned.endpoint == endpoint && owned.key.equals(key);
        if (request.command() == Command.STATUS) {
            emit(
                endpoint,
                exact ? new Reply(key, Phase.ACTIVE, owned.entry.placed(), owned.entry.reason())
                    : new Reply(key, Phase.UNKNOWN, -1, "没有当前可核实的施工结果。"));
            return true;
        }
        if (request.command() == Command.STOP) {
            if (exact) owned.entry.stopFromPlayer(endpoint, key);
            else {
                var ready = prepared.get(endpoint.actor);
                if (ready != null && ready.publisher().endpoint == endpoint
                    && ready.publisher().intent.request()
                        .equals(key)) {
                    forgetTarget(endpoint.actor);
                    emit(endpoint, new Reply(key, Phase.STOPPED, 0, "原生目标已释放。"));
                    return true;
                }
                // A cancel may overtake only its exact buffered construction or observation.
                synchronized (inbox) {
                    for (var iterator = inbox.iterator(); iterator.hasNext();) {
                        var queued = iterator.next();
                        if (queued.endpoint == endpoint
                            && (queued.request.command() == Command.BEGIN || queued.request.command() == Command.PROBE
                                || queued.request.command() == Command.PREPARE)
                            && queued.request.key()
                                .equals(key)) {
                            iterator.remove();
                            if (stops.isEmpty() && inbox.isEmpty()) hasPendingInbox.set(false);
                            finish(queued);
                            if (queued.request.command() == Command.BEGIN) {
                                HologramConstructionJobs.retire(endpoint.connection, key.sequence());
                                remember(endpoint, new Reply(key, Phase.STOPPED, 0, "施工已取消，未开始执行。"));
                            } else emit(endpoint, new Reply(key, Phase.STOPPED, 0, "原生观察已取消。"));
                            return true;
                        }
                    }
                }
                emit(endpoint, new Reply(key, Phase.UNKNOWN, -1, "没有当前可核实的施工结果。"));
            }
            return true;
        }
        if (request.command() == Command.BEGIN && exact) {
            emit(endpoint, new Reply(key, Phase.ACTIVE, owned.entry.placed(), owned.entry.reason()));
            return true;
        }
        var ingress = HologramStockNativeEntry.inspect(endpoint, request.confirmation(), request.command());
        if (ingress.submission() == null) {
            HologramStockActionTrace.event("server.reject", key, ingress.refusal());
            emit(endpoint, new Reply(key, Phase.REFUSED, 0, ingress.refusal()));
            return true;
        }
        if (request.command() == Command.PROBE) {
            try {
                waiting.observation = HologramStockNativeEntry.beginObservation(ingress.submission());
                return advanceObservation(waiting, deadline);
            } catch (IOException | RuntimeException | LinkageError failure) {
                emit(endpoint, new Reply(key, Phase.REFUSED, 0, detail(key, failure)));
                return true;
            }
        }
        if (request.command() == Command.PREPARE) {
            forgetTarget(endpoint.actor);
            preparing.remove(endpoint.actor);
            try {
                if (request.confirmation()
                    .projection()
                    .operation() == HologramStockNativeWire.Operation.BUILD && request.confirmation()
                        .projection()
                        .configuration()
                        .getBoolean("readSiteSettings")) {
                    waiting.observation = HologramStockNativeEntry.beginObservation(ingress.submission());
                    preparing.put(endpoint.actor, waiting);
                    return advanceObservation(waiting, deadline);
                }
                waiting.preparation = new HologramNativeProjectionJob.Preparation(ingress.submission(), waiting.offer);
                preparing.put(endpoint.actor, waiting);
                return advancePreparation(waiting, deadline);
            } catch (IOException | RuntimeException | LinkageError failure) {
                emit(endpoint, new Reply(key, Phase.REFUSED, 0, detail(key, failure)));
                return true;
            }
        }
        if (!HologramConstructionJobs.retire(endpoint.connection, key.sequence())) {
            emit(endpoint, new Reply(key, Phase.UNKNOWN, -1, "施工请求已处理，未重复执行。"));
            return true;
        }
        try {
            var target = prepared.get(endpoint.actor);
            if (ingress.submission().intent.projection()
                .operation() == HologramStockNativeWire.Operation.BUILD
                && (target == null || !target.matchesConfirmation(ingress.submission()))) {
                forgetTarget(endpoint.actor);
                waiting.submission = ingress.submission();
                waiting.beginOnReady = true;
                waiting.preparation = new HologramNativeProjectionJob.Preparation(
                    ingress.submission(),
                    waiting.offer,
                    false);
                preparing.put(endpoint.actor, waiting);
                return advancePreparation(waiting, deadline);
            }
            var entry = HologramStockNativeEntry.begin(ingress.submission(), target);
            forgetTarget(endpoint.actor);
            reporting.put(endpoint.actor, new Owned(endpoint, key, entry));
            emit(endpoint, new Reply(key, Phase.ACCEPTED, 0, ""));
        } catch (IOException | RuntimeException | LinkageError failure) {
            remember(endpoint, new Reply(key, Phase.REFUSED, 0, detail(key, failure)));
        }
        return true;
    }

    private boolean advancePreparation(Waiting waiting, long deadline) {
        var endpoint = waiting.endpoint;
        var key = waiting.request.key();
        if (preparing.get(endpoint.actor) != waiting) return true;
        try {
            if (!waiting.preparation.advance(deadline)) return false;
            if (!waiting.slot.active()) return true;
            if (waiting.beginOnReady) {
                var readyTarget = waiting.preparation.target();
                if (!HologramBlueprintLimits.accepts(readyTarget.cellCount())) throw new IOException("确认范围超出单次施工上限。");
                var entry = HologramStockNativeEntry.begin(waiting.submission, readyTarget);
                forgetTarget(endpoint.actor);
                reporting.put(endpoint.actor, new Owned(endpoint, key, entry));
                emit(endpoint, new Reply(key, Phase.ACCEPTED, 0, ""));
                return true;
            }
            var observation = waiting.preparation.observation();
            publishPrepared(waiting, waiting.preparation.target(), observation, waiting.preparation.snapshot());
        } catch (IOException | RuntimeException | LinkageError failure) {
            if (waiting.beginOnReady) remember(endpoint, new Reply(key, Phase.REFUSED, 0, detail(key, failure)));
            else emit(endpoint, new Reply(key, Phase.REFUSED, 0, detail(key, failure)));
        }
        return true;
    }

    private void publishPrepared(Waiting waiting, HologramNativeProjectionJob.PreparedTarget target,
        HologramStockNativeWire.ServerObservation observation, net.minecraft.nbt.NBTTagCompound snapshot)
        throws IOException {
        int cells = target.cellCount();
        if (!HologramBlueprintLimits.accepts(cells)) throw new IOException("确认范围超出单次施工上限。");
        while (!prepared.isEmpty() && (long) preparedCells + cells > HologramBlueprintLimits.MAX_CELLS) forgetTarget(
            prepared.keySet()
                .iterator()
                .next());
        prepared.put(waiting.endpoint.actor, target);
        preparedCells += cells;
        emit(waiting.endpoint, new Reply(waiting.request.key(), Phase.CAPABLE, 0, "", observation, snapshot));
    }

    private void finish(Waiting waiting) {
        if (waiting.endpoint != null) preparing.remove(waiting.endpoint.actor, waiting);
        waiting.close();
    }

    private void forgetTarget(UUID actor) {
        var previous = prepared.remove(actor);
        if (previous != null) preparedCells -= previous.cellCount();
    }

    void release(ActionEndpoint endpoint) {
        var target = prepared.get(endpoint.actor);
        if (target != null && target.publisher().endpoint == endpoint) forgetTarget(endpoint.actor);
        var pending = preparing.get(endpoint.actor);
        if (pending != null && pending.endpoint == endpoint) preparing.remove(endpoint.actor);
        synchronized (inbox) {
            for (var iterator = inbox.iterator(); iterator.hasNext();) {
                var waiting = iterator.next();
                if (waiting.endpoint == endpoint && waiting.observation != null) {
                    iterator.remove();
                    finish(waiting);
                }
            }
            if (stops.isEmpty() && inbox.isEmpty()) hasPendingInbox.set(false);
        }
    }

    private boolean advanceObservation(Waiting waiting, long deadline) {
        try {
            boolean preparingTarget = waiting.request.command() == Command.PREPARE;
            if (preparingTarget && preparing.get(waiting.endpoint.actor) != waiting) return true;
            if (!waiting.observation.advance(deadline)) return false;
            if (!waiting.slot.active()) return true;
            emit(
                waiting.endpoint,
                new Reply(waiting.request.key(), Phase.CAPABLE, 0, "", waiting.observation.result()));
        } catch (IOException | RuntimeException | LinkageError failure) {
            emit(
                waiting.endpoint,
                new Reply(waiting.request.key(), Phase.REFUSED, 0, detail(waiting.request.key(), failure)));
        }
        return true;
    }

    private static String detail(HologramStockNativeWire.Key key, Throwable failure) {
        // External exception messages can include inventory or player data. Log only the failing call site.
        for (var frame : failure.getStackTrace()) {
            if (!frame.getClassName()
                .startsWith("com.miaokatze.gtmb.hologram.")) continue;
            HologramStockActionTrace.event("server.reject", key, frame.toString());
            break;
        }
        return failure.getMessage() == null ? "无法开始施工。" : failure.getMessage();
    }

    private void remember(ActionEndpoint endpoint, Reply reply) {
        results.put(new Identity(endpoint.actor, reply.key()), reply);
        while (results.size() > 128) results.remove(
            results.keySet()
                .iterator()
                .next());
        emit(endpoint, reply);
    }

    private void emit(ActionEndpoint endpoint, Reply reply) {
        if (!HologramWorkspace.currentActionEndpoint(endpoint)) return;
        try {
            sink.send(endpoint, reply);
        } catch (RuntimeException | LinkageError unavailable) {
            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.debug("Construction reply unavailable", unavailable);
        }
    }

    boolean owns(HologramSession session) {
        var job = HologramConstructionJobs.find(session.player);
        return job != null && job.session == session;
    }

    void reset() {
        for (var owned : reporting.values()) owned.entry.interrupt();
        reporting.clear();
        results.clear();
        preparing.clear();
        prepared.clear();
        preparedCells = 0;
        synchronized (inbox) {
            for (var waiting : inbox) waiting.close();
            for (var waiting : stops) waiting.close();
            inbox.clear();
            stops.clear();
            hasPendingInbox.set(false);
        }
        requests.clear();
        controls.clear();
    }
}
