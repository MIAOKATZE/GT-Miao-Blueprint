// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.INetHandler;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.util.ServerTaskScheduler;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import cpw.mods.fml.relauncher.Side;
import io.netty.buffer.ByteBuf;

/** The server owns the exact conflict set. A client can only accept that set or decline it. */
public final class HologramConflictWire {

    private static final HologramRequestGate GATE = new HologramRequestGate(2, 128);
    private static final List<String> REASONS = java.util.Arrays
        .asList("", "protected", "changed", "materials", "recovery", "failed", "timeout", "placement", "dismiss");
    private static volatile SimpleNetworkWrapper channel;
    private static volatile BiConsumer<Notice, INetHandler> receiver;
    static BiConsumer<EntityPlayerMP, Notice> sender;

    private HologramConflictWire() {}

    @Desugar
    public record Notice(UUID request, UUID nonce, int dimension, int total, int removed, int x, int y, int z,
        String reason, int turns) {}

    static void register(SimpleNetworkWrapper wire) {
        wire.registerMessage(Client.class, Prompt.class, 20, Side.CLIENT);
        wire.registerMessage(Server.class, Answer.class, 21, Side.SERVER);
        channel = wire;
        sender = (player, notice) -> wire.sendTo(new Prompt(notice), player);
    }

    static void reset() {
        GATE.clear();
    }

    public static void listen(BiConsumer<Notice, INetHandler> handler) {
        receiver = handler;
    }

    public static void reply(Notice notice, int destination) {
        if (channel == null || !notice.reason()
            .isEmpty() || destination < -1 || destination > 2) return;
        var answer = new Answer();
        answer.request = notice.request();
        answer.nonce = notice.nonce();
        answer.destination = destination;
        channel.sendToServer(answer);
    }

    static void answer(EntityPlayerMP player, UUID request, UUID nonce, int destination) {
        var job = HologramConstructionJobs.find(player);
        if (job != null && job.player == player && job.request.equals(request) && job.conflicts != null)
            job.conflicts.answer(nonce, destination);
    }

    private static UUID readId(ByteBuf buf) {
        return new UUID(buf.readLong(), buf.readLong());
    }

    private static void writeId(ByteBuf buf, UUID id) {
        buf.writeLong(id.getMostSignificantBits())
            .writeLong(id.getLeastSignificantBits());
    }

    public static final class Answer implements IMessage {

        UUID request, nonce;
        int destination;

        @Override
        public void fromBytes(ByteBuf buf) {
            if (buf.readableBytes() != 33) throw new IllegalArgumentException("Invalid conflict reply");
            request = readId(buf);
            nonce = readId(buf);
            destination = buf.readByte();
            if (destination < -1 || destination > 2) throw new IllegalArgumentException("Invalid recovery destination");
        }

        @Override
        public void toBytes(ByteBuf buf) {
            writeId(buf, request);
            writeId(buf, nonce);
            buf.writeByte(destination);
        }
    }

    public static final class Prompt implements IMessage {

        Notice notice;

        public Prompt() {}

        Prompt(Notice notice) {
            this.notice = notice;
        }

        @Override
        public void fromBytes(ByteBuf buf) {
            if (buf.readableBytes() != 61) throw new IllegalArgumentException("Invalid conflict notice");
            UUID request = readId(buf), nonce = readId(buf);
            int dimension = buf.readInt(), total = buf.readInt(), removed = buf.readInt();
            int x = buf.readInt(), y = buf.readInt(), z = buf.readInt(), turns = buf.readInt();
            int reason = buf.readUnsignedByte();
            if (reason >= REASONS.size() || removed < 0 || removed > total || turns < 0)
                throw new IllegalArgumentException("Invalid conflict notice");
            notice = new Notice(request, nonce, dimension, total, removed, x, y, z, REASONS.get(reason), turns);
        }

        @Override
        public void toBytes(ByteBuf buf) {
            writeId(buf, notice.request());
            writeId(buf, notice.nonce());
            buf.writeInt(notice.dimension())
                .writeInt(notice.total())
                .writeInt(notice.removed())
                .writeInt(notice.x())
                .writeInt(notice.y())
                .writeInt(notice.z())
                .writeInt(notice.turns())
                .writeByte(REASONS.indexOf(notice.reason()));
        }
    }

    public static final class Client implements IMessageHandler<Prompt, IMessage> {

        @Override
        public IMessage onMessage(Prompt message, MessageContext context) {
            var listener = receiver;
            if (listener != null) listener.accept(message.notice, context.netHandler);
            return null;
        }
    }

    public static final class Server implements IMessageHandler<Answer, IMessage> {

        @Override
        public IMessage onMessage(Answer message, MessageContext context) {
            var handler = context.getServerHandler();
            var permit = GATE.acquire(handler);
            if (permit == null) return null;
            ServerTaskScheduler.scheduleServerTask(() -> {
                try (permit) {
                    if (!permit.active()) return;
                    var endpoint = HologramWorkspace.captureActionEndpoint(handler);
                    if (endpoint != null && HologramWorkspace.currentActionEndpoint(endpoint))
                        answer(endpoint.player, message.request, message.nonce, message.destination);
                }
            });
            return null;
        }
    }
}
