// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.field;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.nbt.NBTTagCompound;

import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.hologram.HologramSnapshotPalette;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;

import cpw.mods.fml.relauncher.Side;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;

/** Passive observer: every production request and reply is forwarded unchanged. No request or ACK is manufactured. */
final class HologramFourMachineWireAudit {

    private static final String HANDLER = "gtmb-four-machine-wire-audit";
    private static final int MAX_EVENTS = 4096;
    private final Object connection;
    private final Channel channel;
    private final HologramNetwork.StockNativeReplies original, observer;
    private final List<Map<String, Object>> events = new ArrayList<>();
    private final Map<UUID, HologramStockNativeWire.Reply> latest = new LinkedHashMap<>();
    private boolean closed;
    private String failure = "";
    private int beginCommands;
    private Begin latestBegin;

    static final class Begin {

        final UUID request;
        final int ordinal, operation, sources, destination, version;
        final long targetRevision, time, sequence;
        final boolean hasDigest, hasTargetConfiguration, integrated;

        Begin(HologramStockNativeWire.Confirmation value, int ordinal) {
            var target = value.projection();
            request = value.key()
                .request();
            sequence = value.key()
                .sequence();
            this.ordinal = ordinal;
            operation = target.operation()
                .wireId();
            sources = value.sources();
            destination = target.destination();
            targetRevision = target.targetRevision();
            time = System.nanoTime();
            version = HologramStockNativeWire.VERSION;
            integrated = true;
            hasTargetConfiguration = true;
            hasDigest = false;
        }

        Begin(UUID request, int ordinal, NBTTagCompound payload) {
            this.request = request;
            integrated = false;
            sequence = payload.getLong("nativeStockIntent");
            this.ordinal = ordinal;
            operation = payload.getInteger("projectionOperation");
            sources = payload.getInteger("sources");
            destination = payload.getInteger("destination");
            version = payload.getInteger("nativeStockVersion");
            targetRevision = payload.getLong("targetRevision");
            time = System.nanoTime();
            hasDigest = payload.hasKey("nativeTargetDigest");
            hasTargetConfiguration = payload.hasKey("main") || payload.hasKey("projectionChannels")
                || payload.hasKey("projectionHatches");
        }
    }

    HologramFourMachineWireAudit(Minecraft mc) throws Exception {
        this(mc, true);
    }

    HologramFourMachineWireAudit(Minecraft mc, boolean integrated) throws Exception {
        connection = mc.getNetHandler();
        if (connection == null || mc.isIntegratedServerRunning() != integrated)
            throw new IllegalStateException("Expected the owned player's actual connection topology");
        Object wrapper = field(HologramNetwork.class, "channel").get(null);
        channel = (Channel) ((Map<?, ?>) field(wrapper.getClass(), "channels").get(wrapper)).get(Side.CLIENT);
        if (channel == null || channel.pipeline()
            .get(HANDLER) != null)
            throw new IllegalStateException("Actual GTMB channel unavailable or already observed");
        Field payload = field(HologramNetwork.Packet.class, "tag");
        channel.pipeline()
            .addLast(HANDLER, new ChannelOutboundHandlerAdapter() {

                @Override
                public void write(ChannelHandlerContext context, Object message, ChannelPromise promise)
                    throws Exception {
                    if (message instanceof HologramNetwork.Action) {
                        NBTTagCompound tag = (NBTTagCompound) payload.get(message);
                        var event = new LinkedHashMap<String, Object>();
                        event.put("direction", "C2S");
                        event.put(
                            "payload",
                            tag.copy()
                                .toString());
                        event.put("nanoTime", System.nanoTime());
                        if ("serverRules".equals(tag.getString("action")) && tag.hasKey("nativeStockCommand", 1)) {
                            int command = tag.getByte("nativeStockCommand");
                            event.put("nativeCommand", command);
                            event.put("nativeOperation", tag.getInteger("projectionOperation"));
                            if (command == HologramStockNativeWire.Command.PREPARE.ordinal()) {
                                event.put("sources", tag.getInteger("sources"));
                                event.put("side", tag.getInteger("side"));
                            }
                            event.put("request", tag.getString("nativeStockRequest"));
                            if (command == HologramStockNativeWire.Command.PROBE.ordinal()) {
                                event.put("request", tag.getString("nativeStockRequest"));
                                event.put("controller", tag.getInteger("projectionController"));
                                event.put("x", tag.getInteger("x"));
                                event.put("y", tag.getInteger("y"));
                                event.put("z", tag.getInteger("z"));
                            }
                            if (command == HologramStockNativeWire.Command.BEGIN.ordinal()) synchronized (events) {
                                beginCommands++;
                                try {
                                    latestBegin = new Begin(
                                        UUID.fromString(tag.getString("nativeStockRequest")),
                                        beginCommands,
                                        tag);
                                } catch (IllegalArgumentException malformed) {
                                    failure = "Real native BEGIN omitted a valid request UUID";
                                }
                            }
                        }
                        append(event);
                    }
                    context.write(message, promise);
                }
            });
        original = receiver();
        observer = (reply, inbound) -> {
            if (inbound == connection) {
                var event = new LinkedHashMap<String, Object>();
                event.put("direction", "S2C");
                event.put(
                    "request",
                    reply.key()
                        .request()
                        .toString());
                event.put(
                    "sequence",
                    reply.key()
                        .sequence());
                event.put(
                    "phase",
                    reply.phase()
                        .name());
                event.put("placed", reply.placed());
                event.put("reason", reply.reason());
                NBTTagCompound snapshot = reply.siteSnapshot();
                event.put("siteSnapshot", snapshot != null);
                if (snapshot != null) {
                    event.put("siteCells", HologramSnapshotPalette.cellCount(snapshot));
                    event.put("siteCompact", HologramSnapshotPalette.isCompact(snapshot));
                }
                event.put("nanoTime", System.nanoTime());
                var observation = reply.observation();
                if (observation != null) {
                    var summary = new LinkedHashMap<String, Object>();
                    summary.put("controller", observation.controller());
                    summary.put("x", observation.x());
                    summary.put("y", observation.y());
                    summary.put("z", observation.z());
                    summary.put(
                        "stage",
                        observation.stage()
                            .name());
                    summary.put("targetRevision", observation.targetRevision());
                    summary.put("reason", observation.reason());
                    var site = observation.siteSettings();
                    if (site.hasKey(HologramStockNativeWire.FORMED_DEMOLITION_SUPPORTED, 1)) summary.put(
                        HologramStockNativeWire.FORMED_DEMOLITION_SUPPORTED,
                        site.getBoolean(HologramStockNativeWire.FORMED_DEMOLITION_SUPPORTED));
                    String proof = HologramStockNativeWire.CACHED_FORMATION_PARAMETERS;
                    if (site.getBoolean(proof)) {
                        summary.put(proof, true);
                        summary.put("main", site.getInteger("main"));
                        summary.put(
                            "sectors",
                            site.getCompoundTag("channels")
                                .getInteger("ore_center_sectors"));
                    }
                    for (String measure : new String[] { "siteNativeCalls", "siteCellReads", "siteTileNbtCaptures" })
                        if (site.hasKey(measure, 99)) summary.put(measure, site.getLong(measure));
                    event.put("serverObservation", summary);
                }
                synchronized (events) {
                    latest.put(
                        reply.key()
                            .request(),
                        new HologramStockNativeWire.Reply(
                            reply.key(),
                            reply.phase(),
                            reply.placed(),
                            reply.reason(),
                            reply.observation()));
                    append(event);
                }
            }
            if (original != null) original.accept(reply, inbound);
        };
        HologramNetwork.setStockNativeReplies(observer);
    }

    // Direct integrated BUILD hands the immutable confirmation to the server queue, not the Netty writer.
    // Observe that actual submit only in the absence of a wire fallback. Admission still needs a keyed S2C reply.
    void observeIntegratedBuild(Minecraft mc, HologramScreen screen, int before) throws Exception {
        if (!mc.isIntegratedServerRunning() || mc.getNetHandler() != connection) return;
        var flow = HologramClientStockNative.OWNER;
        Object attempt = field(flow.getClass(), "active").get(flow);
        if (attempt == null || field(attempt.getClass(), "customBegin").get(attempt) == null
            || !field(attempt.getClass(), "beginSent").getBoolean(attempt)) return;
        var value = (HologramStockNativeWire.Confirmation) field(attempt.getClass(), "original").get(attempt);
        if (value.projection()
            .operation() != HologramStockNativeWire.Operation.BUILD
            || !value.key()
                .request()
                .equals(flow.requestFor(screen, HologramClientStockNative.context(mc))))
            throw new IllegalStateException("Integrated submission did not belong to this BUILD");
        synchronized (events) {
            if (beginCommands != before) return;
            latestBegin = new Begin(value, ++beginCommands);
            var event = new LinkedHashMap<String, Object>();
            event.put("direction", "INTEGRATED_SUBMIT");
            event.put("request", latestBegin.request.toString());
            event.put("sequence", latestBegin.sequence);
            event.put("sources", latestBegin.sources);
            event.put("destination", latestBegin.destination);
            event.put("targetRevision", latestBegin.targetRevision);
            event.put("nanoTime", latestBegin.time);
            append(event);
        }
    }

    // Closing the GUI can replace its state object. Match the actual approach, not a disposed view.
    static boolean approaching(Begin begin) {
        try {
            Class<?> animation = HologramAssemblyAnimation.class;
            Object owner = field(animation, "INSTANCE").get(null);
            var approach = (HologramAssemblyApproach) field(animation, "approach").get(owner);
            return approach != null && approach.matches(begin.request, begin.sequence);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot witness submitted preview", failure);
        }
    }

    int eventCount() {
        synchronized (events) {
            return events.size();
        }
    }

    List<Map<String, Object>> snapshot() {
        synchronized (events) {
            return new ArrayList<>(events);
        }
    }

    String failure() {
        synchronized (events) {
            return failure;
        }
    }

    int beginCount() {
        synchronized (events) {
            return beginCommands;
        }
    }

    Begin beginAfter(int ordinal) {
        synchronized (events) {
            return latestBegin != null && latestBegin.ordinal > ordinal ? latestBegin : null;
        }
    }

    HologramStockNativeWire.Reply latest(UUID request) {
        synchronized (events) {
            return latest.get(request);
        }
    }

    boolean admitted(UUID request) {
        String id = request.toString();
        synchronized (events) {
            return events.stream()
                .anyMatch(
                    event -> id.equals(event.get("request"))
                        && ("ACCEPTED".equals(event.get("phase")) || "ACTIVE".equals(event.get("phase"))));
        }
    }

    void close() throws Exception {
        if (closed) return;
        closed = true;
        if (channel.pipeline()
            .get(HANDLER) != null)
            channel.pipeline()
                .remove(HANDLER);
        if (receiver() == observer) HologramNetwork.setStockNativeReplies(original);
    }

    private void append(Map<String, Object> event) {
        synchronized (events) {
            if (events.size() >= MAX_EVENTS) {
                failure = "Four-machine wire trace exceeded its bound; evidence incomplete";
                return;
            }
            events.add(event);
        }
    }

    private static HologramNetwork.StockNativeReplies receiver() throws Exception {
        return (HologramNetwork.StockNativeReplies) field(HologramNetwork.class, "stockNativeReplies").get(null);
    }

}
