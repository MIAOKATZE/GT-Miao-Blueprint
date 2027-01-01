// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.network.INetHandler;

import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;
import com.miaokatze.gtmb.main.GTMiaoBlueprint;
import com.miaokatze.gtmb.util.ServerTaskScheduler;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import cpw.mods.fml.relauncher.Side;
import io.netty.buffer.ByteBuf;

/** Projector order views. Only the server selects the player, grid, saved snapshot and return destination. */
public final class HologramOrderCenter {

    public enum Command {
        OPEN,
        CLOSE,
        DETAILS,
        ARCHIVE,
        RESUME,
        ACK,
        COLLAPSE
    }

    private static final HologramRequestGate gate = new HologramRequestGate(8, 128);
    private static final Map<UUID, View> views = new HashMap<>();
    private static final Map<String, UUID> increments = new HashMap<>();
    private static final Set<String> changedGrids = new HashSet<>();
    private static final Set<UUID> dirty = new HashSet<>();
    private static final Map<UUID, Integer> badges = new HashMap<>();
    private static volatile SimpleNetworkWrapper wire;
    private static volatile BiConsumer<NBTTagCompound, INetHandler> receiver;
    private static long sequence;

    private HologramOrderCenter() {}

    private static final class View {

        final long session = ++sequence;
        final EntityPlayerMP player;
        final Set<String> history = new HashSet<>();
        final Set<String> shared = new HashSet<>();
        final Map<String, NBTTagCompound> counters = new HashMap<>();
        String grid = "";
        final Set<String> visible = new HashSet<>();
        String selected = "";

        View(EntityPlayerMP player) {
            this.player = player;
        }
    }

    static void register(SimpleNetworkWrapper network) {
        network.registerMessage(Server.class, Request.class, 22, Side.SERVER);
        network.registerMessage(Client.class, Reply.class, 23, Side.CLIENT);
        wire = network;
    }

    static void reset() {
        views.clear();
        dirty.clear();
        badges.clear();
        changedGrids.clear();
        gate.clear();
        increments.clear();
    }

    public static void listen(BiConsumer<NBTTagCompound, INetHandler> listener) {
        receiver = listener;
    }

    public static void request(Command command, long session, String orderId, String token) {
        if (wire == null) return;
        Request request = new Request();
        request.command = command;
        request.session = session;
        if (orderId != null && !orderId.isEmpty()) request.order = UUID.fromString(orderId);
        if (token != null && !token.isEmpty()) request.token = UUID.fromString(token);
        wire.sendToServer(request);
    }

    /** Fixed-length requests contain no caller-provided NBT, inventory, position or owner. */
    public static final class Request implements IMessage {

        Command command;
        long session;
        UUID order, token;

        @Override
        public void fromBytes(ByteBuf buf) {
            int index = buf.readUnsignedByte();
            if (index >= Command.values().length) throw new IllegalArgumentException("order operation");
            command = Command.values()[index];
            session = buf.readLong();
            if (command != Command.OPEN && command != Command.CLOSE && command != Command.COLLAPSE)
                order = new UUID(buf.readLong(), buf.readLong());
            if (command == Command.ACK) token = new UUID(buf.readLong(), buf.readLong());
            if (buf.isReadable()) throw new IllegalArgumentException("order request length");
        }

        @Override
        public void toBytes(ByteBuf buf) {
            buf.writeByte(command.ordinal())
                .writeLong(session);
            if (order != null) buf.writeLong(order.getMostSignificantBits())
                .writeLong(order.getLeastSignificantBits());
            if (token != null) buf.writeLong(token.getMostSignificantBits())
                .writeLong(token.getLeastSignificantBits());
        }
    }

    public static final class Reply extends HologramNetwork.Packet {

        public Reply() {}

        Reply(NBTTagCompound tag) {
            super(tag);
        }
    }

    public static final class Server implements IMessageHandler<Request, IMessage> {

        @Override
        public IMessage onMessage(Request request, MessageContext ctx) {
            var endpoint = HologramWorkspace.captureActionEndpoint(ctx.getServerHandler());
            if (endpoint == null) return null;
            var permit = gate.acquire(endpoint);
            if (permit != null) ServerTaskScheduler.scheduleServerTask(
                () -> HologramNetwork.runQueuedAction(endpoint, permit, () -> handle(endpoint.player, request)));
            return null;
        }
    }

    public static final class Client implements IMessageHandler<Reply, IMessage> {

        @Override
        public IMessage onMessage(Reply reply, MessageContext ctx) {
            var target = receiver;
            if (target != null) target.accept(reply.tag, ctx.netHandler);
            return null;
        }
    }

    static void disconnected(EntityPlayerMP player) {
        UUID id = player.getUniqueID();
        if (views.remove(id) != null) HologramAeCraftingOrders.dismiss(player);
        badges.remove(id);
        dirty.remove(id);
    }

    static void changed(EntityPlayerMP player) {
        if (player != null) changed(player.getUniqueID());
    }

    /** Coalesce multiple transitions from a single crafting callback. There is no idle list polling. */
    static void progress(UUID owner, String id) {
        if (views.isEmpty()) return;
        boolean first = increments.isEmpty();
        increments.put(id, owner);
        if (first) ServerTaskScheduler.scheduleServerTask(HologramOrderCenter::sendProgress);
    }

    /** CPU updates carry only changed numbers. They never load the history or material files. */
    private static void sendProgress() {
        if (increments.isEmpty()) return;
        Map<String, UUID> updates = new HashMap<>(increments);
        increments.clear();
        for (View view : new ArrayList<>(views.values())) {
            EntityPlayerMP player = view.player;
            if (player != HologramWorkspace.actionPlayer(player.getUniqueID())
                || !HologramNetwork.progressConnected(player)) continue;
            var access = HologramOrderBook.view(player);
            NBTTagCompound delta = new NBTTagCompound();
            for (Map.Entry<String, UUID> entry : updates.entrySet()) {
                String id = entry.getKey();
                NBTTagCompound counter = view.counters.get(id);
                if (counter == null) continue;
                if (!entry.getValue()
                    .equals(player.getUniqueID()) && !view.grid.equals(access.network())) {
                    render(view, false, access);
                    delta = new NBTTagCompound();
                    break;
                }
                long done = HologramAeCraftingOrders.progress(counter)
                    .getLong("done");
                if (counter.getLong("sent") != done) {
                    delta.setLong(id, done);
                    counter.setLong("sent", done);
                }
            }
            if (!delta.hasNoTags()) {
                NBTTagCompound reply = new NBTTagCompound();
                reply.setLong("session", view.session);
                reply.setTag("increments", delta);
                send(player, reply);
            }
        }
    }

    static void changed(UUID owner, String network) {
        if (network != null && !network.isEmpty() && !views.isEmpty()) changedGrids.add(network);
        changed(owner);
    }

    static void changed(UUID owner) {
        if (owner == null || !dirty.add(owner) || dirty.size() != 1) return;
        ServerTaskScheduler.scheduleServerTask(HologramOrderCenter::flush);
    }

    private static void flush() {
        Set<UUID> owners = new HashSet<>(dirty);
        dirty.clear();
        Set<String> grids = new HashSet<>(changedGrids);
        changedGrids.clear();
        for (UUID id : owners) {
            EntityPlayerMP player = HologramWorkspace.actionPlayer(id);
            if (player == null || !HologramNetwork.progressConnected(player)) continue;
            try {
                if (!views.isEmpty()) {
                    String grid = HologramOrderBook.network(player);
                    if (!grid.isEmpty()) grids.add(grid);
                }
                if (!views.containsKey(id)) {
                    int count = pending(HologramOrderBook.list(player, false, false));
                    if (!Integer.valueOf(count)
                        .equals(badges.put(id, count))) {
                        NBTTagCompound reply = new NBTTagCompound();
                        reply.setInteger("pending", count);
                        send(player, reply);
                    }
                }
            } catch (IOException | RuntimeException e) {
                GTMiaoBlueprint.LOG.warn("Could not refresh AE order count", e);
            }
        }
        for (View view : new ArrayList<>(views.values())) {
            EntityPlayerMP viewer = view.player;
            if (HologramWorkspace.actionPlayer(viewer.getUniqueID()) != viewer
                || !HologramNetwork.progressConnected(viewer)) {
                disconnected(viewer);
                continue;
            }
            var access = HologramOrderBook.view(viewer);
            if (owners.contains(viewer.getUniqueID()) || grids.contains(view.grid) || grids.contains(access.network()))
                render(view, false, access);
        }
    }

    static void open(EntityPlayerMP player, UUID orderId) {
        if (!HologramNetwork.progressConnected(player)) return;
        View view = new View(player);
        if (orderId != null) view.selected = orderId.toString();
        views.put(player.getUniqueID(), view);
        HologramAeCraftingOrders.inspect(player);
        render(view, true, HologramOrderBook.view(player));
    }

    private static void handle(EntityPlayerMP player, Request request) {
        UUID owner = player.getUniqueID();
        if (request.command == Command.OPEN) {
            if (ItemNekoHologramProjector.isProjector(player.getHeldItem())) open(player, null);
            return;
        }
        View view = views.get(owner);
        // The successful return may have already closed the screen or changed dimension.
        boolean ack = request.command == Command.ACK;
        if (!ack && (view == null || view.player != player || view.session != request.session)) return;
        if (request.command == Command.CLOSE) {
            views.remove(owner);
            HologramAeCraftingOrders.dismiss(player);
            return;
        }
        if (request.command == Command.COLLAPSE) {
            view.selected = "";
            HologramAeCraftingOrders.watch(player, "");
            return;
        }
        String id = request.order.toString();
        NBTTagCompound reply = new NBTTagCompound();
        reply.setLong("session", request.session);
        try {
            if (request.command == Command.DETAILS) {
                if (!view.visible.contains(id)) return;
                HologramAeCraftingOrders.watch(player, id);
                view.selected = id;
                detail(view, reply, HologramOrderBook.view(player));
            } else if (request.command == Command.ARCHIVE) {
                NBTTagCompound order = HologramOrderBook.find(owner, id);
                if (order != null && HologramOrderBook.confirm(owner, id)) {
                    reply.setTag(
                        "discardSnapshot",
                        order.getCompoundTag("context")
                            .getCompoundTag("snapshot"));
                    view.selected = "";
                    changed(player);
                } else reply.setString("statusKey", "orders.unavailable");
            } else {
                if (!ack && !ItemNekoHologramProjector.isProjector(player.getHeldItem())) {
                    reply.setString("statusKey", "orders.held");
                } else HologramOrderRecovery
                    .handle(player, ack ? "resumeAck" : "resume", id, ack ? request.token.toString() : "", reply);
                if (reply.hasKey("discardSnapshot")) changed(player);
            }
        } catch (IOException | RuntimeException e) {
            failure(reply, e);
        }
        send(player, reply);
    }

    private static void detail(View view, NBTTagCompound reply, HologramOrderBook.View access) throws IOException {
        String id = view.selected;
        if (!view.visible.contains(id)) return;
        NBTTagCompound selected = access.detail(view.history.contains(id), view.shared.contains(id), id);
        if (selected != null) reply.setTag("detail", selected);
    }

    private static int pending(List<NBTTagCompound> rows) {
        int count = 0;
        for (NBTTagCompound row : rows) if ("complete".equals(row.getString("state"))) count++;
        return count;
    }

    static List<NBTTagCompound> recent(List<NBTTagCompound> personal, List<NBTTagCompound> network) {
        Map<String, NBTTagCompound> unique = new LinkedHashMap<>();
        for (NBTTagCompound row : personal) unique.put(row.getString("orderId"), row);
        for (NBTTagCompound row : network) unique.putIfAbsent(row.getString("orderId"), row);
        List<NBTTagCompound> result = new ArrayList<>(unique.values());
        result.sort(
            Comparator.comparingLong((NBTTagCompound row) -> row.getLong("created"))
                .reversed()
                .thenComparing(row -> row.getString("orderId")));
        return result.subList(0, Math.min(99, result.size()));
    }

    private static NBTTagList index(View view, List<NBTTagCompound> rows, boolean history) {
        NBTTagList list = new NBTTagList();
        for (NBTTagCompound row : rows) {
            String id = row.getString("orderId");
            view.visible.add(id);
            if (!history && row.getBoolean("active") && !view.counters.containsKey(id)) {
                NBTTagCompound counter = new NBTTagCompound();
                counter.setString("orderId", id);
                counter.setBoolean("active", true);
                counter.setLong("done", row.getInteger("completedRows") * 100L);
                counter.setLong("total", row.getLong("total"));
                counter.setLong("sent", row.getLong("done"));
                view.counters.put(id, counter);
            }
            if (history) view.history.add(id);
            if (!row.getBoolean("mine")) view.shared.add(id);
            list.appendTag(row);
        }
        return list;
    }

    private static void render(View view, boolean open, HologramOrderBook.View access) {
        NBTTagCompound reply = new NBTTagCompound();
        EntityPlayerMP player = view.player;
        try {
            List<NBTTagCompound> mine = access.list(false, false);
            List<NBTTagCompound> network = access.list(false, true);
            List<NBTTagCompound> history = recent(access.list(true, false), access.list(true, true));
            view.grid = access.network();
            view.counters.clear();
            view.visible.clear();
            view.shared.clear();
            view.history.clear();
            reply.setTag("mine", index(view, mine, false));
            reply.setTag("network", index(view, network, false));
            reply.setTag("history", index(view, history, true));
            reply.setBoolean("canTeleport", HologramOrderTeleport.enabled());
            reply.setBoolean("open", open);
            reply.setLong("session", view.session);
            if (open && view.selected.isEmpty() && !mine.isEmpty()) view.selected = mine.get(0)
                .getString("orderId");
            if (open) reply.setString("focus", view.selected);
            detail(view, reply, access);
            int count = pending(mine);
            badges.put(player.getUniqueID(), count);
            reply.setInteger("pending", count);
        } catch (IOException | RuntimeException e) {
            reply = new NBTTagCompound();
            failure(reply, e);
            if (open) {
                views.remove(player.getUniqueID());
                HologramAeCraftingOrders.dismiss(player);
            }
        }
        send(player, reply);
    }

    private static void failure(NBTTagCompound reply, Exception failure) {
        GTMiaoBlueprint.LOG.warn("AE order view unavailable", failure);
        reply.setString("statusKey", "orders.unavailable");
    }

    private static void send(EntityPlayerMP player, NBTTagCompound reply) {
        if (wire != null && HologramNetwork.progressConnected(player)) wire.sendTo(new Reply(reply), player);
    }
}
