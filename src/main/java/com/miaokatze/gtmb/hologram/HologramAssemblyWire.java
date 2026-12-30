// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.network.INetHandler;

import com.github.bsideup.jabel.Desugar;

import cpw.mods.fml.common.network.ByteBufUtils;
import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper;
import cpw.mods.fml.relauncher.Side;
import io.netty.buffer.ByteBuf;

/** Server-authoritative visible block shapes. The connection's Forge block registry supplies the block IDs. */
public final class HologramAssemblyWire {

    static final int VERSION = 1, PAGE = 512;
    private static final int CHUNK_PAGES = 16 * 16 * 256 / PAGE;

    /** A presentation key, not an authorization token. Keep the business nonce off observer packets. */
    public static UUID visualJob(UUID actor, UUID request, long sequence, int dimension, Operation operation) {
        if (sequence <= 0 || operation != Operation.BLUEPRINT && operation != Operation.STRUCTURE) return request;
        return UUID.nameUUIDFromBytes(
            java.nio.ByteBuffer.allocate(48)
                .putLong(actor.getMostSignificantBits())
                .putLong(actor.getLeastSignificantBits())
                .putLong(request.getMostSignificantBits())
                .putLong(request.getLeastSignificantBits())
                .putLong(sequence)
                .putInt(dimension)
                .putInt(operation.ordinal())
                .array());
    }

    public enum Motion {
        DROP,
        CRUSH
    }

    public enum Operation {
        STRUCTURE,
        BLUEPRINT,
        PASTE,
        AREA_DEMOLISH,
        STRUCTURE_DEMOLISH,
        CUT,
        REPLACE
    }

    @Desugar
    public record Cell(int x, int y, int z, int blockId, int meta, int machine, int facing, int color, int connections,
        int texture) {

        public Cell(int x, int y, int z, int blockId, int meta, int machine, int facing, int color, int connections) {
            this(x, y, z, blockId, meta, machine, facing, color, connections, -1);
        }

        Cell air() {
            return new Cell(x, y, z, 0, 0, 0, -1, -1, -1);
        }

        boolean sameAppearance(Cell other) {
            return blockId == other.blockId && meta == other.meta
                && machine == other.machine
                && facing == other.facing
                && color == other.color
                && connections == other.connections
                && texture == other.texture;
        }
    }

    @Desugar
    public record Bounds(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {

        boolean contains(int x, int y, int z) {
            return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
        }
    }

    @Desugar
    public record Contact(int x, int y, int z, int side, int footX, int footZ, int shoeSide) {}

    @Desugar
    public record Frame(UUID job, int dimension, Operation operation, int group, int groups, Motion motion,
        long startTick, long contactTick, long endTick, Bounds bounds, Bounds overall, int chunkX, int chunkZ, int part,
        List<Cell> cells, List<Contact> contacts) {

        public Frame(UUID job, int dimension, Operation operation, int group, int groups, Motion motion, long startTick,
            long contactTick, long endTick, Bounds bounds, Bounds overall, int chunkX, int chunkZ, int part,
            List<Cell> cells) {
            this(
                job,
                dimension,
                operation,
                group,
                groups,
                motion,
                startTick,
                contactTick,
                endTick,
                bounds,
                overall,
                chunkX,
                chunkZ,
                part,
                cells,
                Collections.emptyList());
        }

        public Frame shifted(UUID id, int dim, long offset) {
            return new Frame(
                id,
                dim,
                operation,
                group,
                groups,
                motion,
                startTick + offset,
                contactTick + offset,
                endTick + offset,
                bounds,
                overall,
                chunkX,
                chunkZ,
                part,
                cells,
                contacts);
        }

        public int minX() {
            return bounds.minX;
        }

        public int minY() {
            return bounds.minY;
        }

        public int minZ() {
            return bounds.minZ;
        }

        public int maxX() {
            return bounds.maxX;
        }

        public int maxY() {
            return bounds.maxY;
        }

        public int maxZ() {
            return bounds.maxZ;
        }

        public int overallMinX() {
            return overall.minX;
        }

        public int overallMinY() {
            return overall.minY;
        }

        public int overallMinZ() {
            return overall.minZ;
        }

        public int overallMaxX() {
            return overall.maxX;
        }

        public int overallMaxY() {
            return overall.maxY;
        }

        public int overallMaxZ() {
            return overall.maxZ;
        }
    }

    @Desugar
    public record Mask(UUID job, int dimension, long worldTick, int chunkX, int chunkZ, boolean release,
        List<Cell> cells) {}

    private static volatile BiConsumer<Frame, INetHandler> receiver;
    private static volatile BiConsumer<Mask, INetHandler> masks;
    private static volatile BiConsumer<EntityPlayerMP, Frame> observer;
    private static volatile BiConsumer<EntityPlayerMP, Mask> maskObserver;
    private static volatile BiConsumer<Frame, INetHandler> previews;
    private static volatile BiConsumer<Clock, INetHandler> clocks;
    private static volatile Timing timing;
    private static SimpleNetworkWrapper channel;

    @Desugar
    public record Clock(UUID job, int dimension, long tick) {}

    public interface Timing {

        void record(UUID job, String phase, long worldTick);
    }

    public static void observeTiming(Timing observer) {
        timing = observer;
    }

    static void timing(UUID job, String phase, long tick) {
        var listener = timing;
        if (listener != null) listener.record(job, phase, tick);
    }

    public static void listenPreparation(BiConsumer<Frame, INetHandler> preview, BiConsumer<Clock, INetHandler> clock) {
        previews = preview;
        clocks = clock;
    }

    private HologramAssemblyWire() {}

    public static void listen(BiConsumer<Frame, INetHandler> listener) {
        receiver = listener;
    }

    public static void listenMasks(BiConsumer<Mask, INetHandler> listener) {
        masks = listener;
    }

    /** Observes the selected recipient after the normal transport accepts the frame. */
    public static void observe(BiConsumer<EntityPlayerMP, Frame> listener) {
        observer = listener;
    }

    public static void observeMasks(BiConsumer<EntityPlayerMP, Mask> listener) {
        maskObserver = listener;
    }

    static void register(SimpleNetworkWrapper wire) {
        channel = wire;
        wire.registerMessage(FrameHandler.class, FramePacket.class, 16, Side.CLIENT);
        wire.registerMessage(MaskHandler.class, MaskPacket.class, 17, Side.CLIENT);
        wire.registerMessage(ClockHandler.class, ClockPacket.class, 18, Side.CLIENT);
        wire.registerMessage(ReadyHandler.class, ReadyPacket.class, 19, Side.SERVER);
    }

    static boolean registered() {
        return channel != null;
    }

    static void send(EntityPlayerMP to, Frame value) {
        if (channel == null) return;
        channel.sendTo(new FramePacket(value), to);
        observed(to, value);
    }

    static void preview(EntityPlayerMP to, Frame value) {
        var packet = new FramePacket(value);
        packet.preview = true;
        channel.sendTo(packet, to);
    }

    static void clock(EntityPlayerMP to, Clock clock) {
        channel.sendTo(new ClockPacket(clock), to);
    }

    public static void ready(Clock clock) {
        if (channel != null) channel.sendToServer(new ReadyPacket(clock));
    }

    static void observed(EntityPlayerMP to, Frame value) {
        var hook = observer;
        if (hook != null) hook.accept(to, value);
    }

    static void send(EntityPlayerMP to, Mask value) {
        if (channel == null) return;
        channel.sendTo(new MaskPacket(value), to);
        var hook = maskObserver;
        if (hook != null) hook.accept(to, value);
    }

    private static void header(ByteBuf b, UUID id, int dimension) {
        b.writeByte(VERSION)
            .writeLong(id.getMostSignificantBits())
            .writeLong(id.getLeastSignificantBits())
            .writeInt(dimension);
    }

    private static UUID header(ByteBuf b) {
        if (b.readUnsignedByte() != VERSION) throw new IllegalArgumentException("assembly version");
        return new UUID(b.readLong(), b.readLong());
    }

    private static Bounds readBounds(ByteBuf b) {
        var bounds = new Bounds(
            b.readInt(),
            b.readUnsignedByte(),
            b.readInt(),
            b.readInt(),
            b.readUnsignedByte(),
            b.readInt());
        if (!bounds.contains(bounds.maxX, bounds.maxY, bounds.maxZ) || bounds.minX < -30000000
            || bounds.maxX >= 30000000
            || bounds.minZ < -30000000
            || bounds.maxZ >= 30000000) throw new IllegalArgumentException("assembly bounds");
        return bounds;
    }

    private static void bounds(ByteBuf b, Bounds v) {
        b.writeInt(v.minX)
            .writeByte(v.minY)
            .writeInt(v.minZ)
            .writeInt(v.maxX)
            .writeByte(v.maxY)
            .writeInt(v.maxZ);
    }

    private static List<Cell> readCells(ByteBuf b, int cx, int cz, Bounds bounds, boolean allowAir) {
        int count = b.readUnsignedShort();
        if (count > PAGE || b.readableBytes() > count * 15
            || Math.abs((long) cx) > 1875000
            || Math.abs((long) cz) > 1875000) throw new IllegalArgumentException("assembly cells");
        List<Cell> result = new ArrayList<>(count);
        while (result.size() < count) {
            int run = b.readUnsignedShort(), block = b.readUnsignedShort(), meta = b.readUnsignedShort(),
                machine = b.readUnsignedShort();
            int facing = -1, color = -1, connections = -1, texture = -1;
            if (machine != 0) {
                facing = b.readByte();
                color = b.readByte();
                connections = b.readByte();
                texture = b.readShort();
            }
            if (run == 0 || run > count - result.size()
                || block == 0 && (!allowAir || machine != 0)
                || machine > Short.MAX_VALUE
                || facing < -1
                || facing > 5
                || color < -1
                || color > 15
                || connections < -1
                || connections > 63
                || texture < -1
                || texture > 16383) throw new IllegalArgumentException("assembly appearance");
            for (int i = 0; i < run; i++) {
                int pos = b.readUnsignedShort();
                var c = new Cell(
                    (cx << 4) + (pos & 15),
                    pos >>> 8,
                    (cz << 4) + ((pos >>> 4) & 15),
                    block,
                    meta,
                    machine,
                    facing,
                    color,
                    connections,
                    texture);
                if (bounds != null && !bounds.contains(c.x, c.y, c.z))
                    throw new IllegalArgumentException("assembly cell bounds");
                result.add(c);
            }
        }
        if (b.isReadable()) throw new IllegalArgumentException("trailing assembly cells");
        return Collections.unmodifiableList(result);
    }

    private static void cells(ByteBuf b, List<Cell> cells) {
        b.writeShort(cells.size());
        for (int i = 0; i < cells.size();) {
            Cell c = cells.get(i);
            int end = i + 1;
            while (end < cells.size() && c.sameAppearance(cells.get(end))) end++;
            b.writeShort(end - i)
                .writeShort(c.blockId)
                .writeShort(c.meta)
                .writeShort(c.machine);
            if (c.machine != 0) b.writeByte(c.facing)
                .writeByte(c.color)
                .writeByte(c.connections)
                .writeShort(c.texture);
            while (i < end) {
                Cell at = cells.get(i++);
                b.writeShort(at.y << 8 | (at.z & 15) << 4 | at.x & 15);
            }
        }
    }

    public static final class FramePacket implements IMessage {

        public Frame value;
        boolean preview;

        public FramePacket() {}

        FramePacket(Frame value) {
            this.value = value;
        }

        @Override
        public void fromBytes(ByteBuf b) {
            UUID id = header(b);
            int dim = b.readInt(), operation = b.readUnsignedByte(), group = b.readUnsignedShort(),
                groups = b.readUnsignedShort(), motion = b.readUnsignedByte();
            long start = b.readLong(), contact = b.readLong(), end = b.readLong();
            Bounds bounds = readBounds(b), overall = readBounds(b);
            int cx = b.readInt(), cz = b.readInt(), part = b.readUnsignedShort();
            boolean hasContacts = (operation & 128) != 0;
            preview = (operation & 64) != 0;
            operation &= 63;
            if (operation >= Operation.values().length || motion >= Motion.values().length
                || group >= groups
                || groups > 1024
                || part >= CHUNK_PAGES
                || start < 0
                || contact < start
                || end < contact
                || end - start > 200
                || !overall.contains(bounds.minX, bounds.minY, bounds.minZ)
                || !overall.contains(bounds.maxX, bounds.maxY, bounds.maxZ))
                throw new IllegalArgumentException("assembly frame");
            List<Contact> contacts = hasContacts ? readContacts(b, overall) : Collections.emptyList();
            List<Cell> cells = readCells(b, cx, cz, bounds, false);
            if (cells.isEmpty()) throw new IllegalArgumentException("empty assembly frame");
            value = new Frame(
                id,
                dim,
                Operation.values()[operation],
                group,
                groups,
                Motion.values()[motion],
                start,
                contact,
                end,
                bounds,
                overall,
                cx,
                cz,
                part,
                cells,
                contacts);
        }

        @Override
        public void toBytes(ByteBuf b) {
            Frame f = value;
            header(b, f.job, f.dimension);
            b.writeByte(f.operation.ordinal() | (f.contacts.isEmpty() ? 0 : 128) | (preview ? 64 : 0))
                .writeShort(f.group)
                .writeShort(f.groups)
                .writeByte(f.motion.ordinal())
                .writeLong(f.startTick)
                .writeLong(f.contactTick)
                .writeLong(f.endTick);
            bounds(b, f.bounds);
            bounds(b, f.overall);
            b.writeInt(f.chunkX)
                .writeInt(f.chunkZ)
                .writeShort(f.part);
            if (!f.contacts.isEmpty()) {
                b.writeByte(f.contacts.size());
                for (Contact c : f.contacts) {
                    ByteBufUtils.writeVarInt(b, c.x - f.overall.minX, 4);
                    b.writeByte(c.y);
                    ByteBufUtils.writeVarInt(b, c.z - f.overall.minZ, 4);
                    b.writeByte(c.side | c.shoeSide << 2);
                    ByteBufUtils.writeVarInt(b, c.footX - f.overall.minX, 4);
                    ByteBufUtils.writeVarInt(b, c.footZ - f.overall.minZ, 4);
                }
            }
            cells(b, f.cells);
        }
    }

    private static List<Contact> readContacts(ByteBuf b, Bounds overall) {
        int count = b.readUnsignedByte();
        if (count == 0 || count > 12) throw new IllegalArgumentException("assembly contacts");
        List<Contact> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int x = overall.minX + ByteBufUtils.readVarInt(b, 4), y = b.readUnsignedByte();
            int z = overall.minZ + ByteBufUtils.readVarInt(b, 4), sides = b.readUnsignedByte();
            int fx = overall.minX + ByteBufUtils.readVarInt(b, 4), fz = overall.minZ + ByteBufUtils.readVarInt(b, 4);
            if (sides >= 16 || !overall.contains(x, y, z) || !overall.contains(fx, overall.minY, fz))
                throw new IllegalArgumentException("assembly contact bounds");
            result.add(new Contact(x, y, z, sides & 3, fx, fz, sides >> 2));
        }
        return Collections.unmodifiableList(result);
    }

    public static final class MaskPacket implements IMessage {

        public Mask value;

        public MaskPacket() {}

        MaskPacket(Mask value) {
            this.value = value;
        }

        @Override
        public void fromBytes(ByteBuf b) {
            UUID id = header(b);
            int dim = b.readInt();
            long now = b.readLong();
            int cx = b.readInt(), cz = b.readInt();
            boolean release = b.readBoolean();
            List<Cell> cells = readCells(b, cx, cz, null, true);
            value = new Mask(id, dim, now, cx, cz, release, cells);
        }

        @Override
        public void toBytes(ByteBuf b) {
            Mask m = value;
            header(b, m.job, m.dimension);
            b.writeLong(m.worldTick)
                .writeInt(m.chunkX)
                .writeInt(m.chunkZ)
                .writeBoolean(m.release);
            cells(b, m.cells);
        }
    }

    public static class ClockPacket implements IMessage {

        public Clock value;

        public ClockPacket() {}

        ClockPacket(Clock value) {
            this.value = value;
        }

        @Override
        public void fromBytes(ByteBuf b) {
            value = new Clock(header(b), b.readInt(), b.readLong());
            if (value.tick() < -2 || b.isReadable()) throw new IllegalArgumentException("assembly clock");
        }

        @Override
        public void toBytes(ByteBuf b) {
            header(b, value.job(), value.dimension());
            b.writeLong(value.tick());
        }
    }

    public static final class ReadyPacket extends ClockPacket {

        public ReadyPacket() {}

        ReadyPacket(Clock value) {
            super(value);
        }
    }

    public static final class ClockHandler implements IMessageHandler<ClockPacket, IMessage> {

        @Override
        public IMessage onMessage(ClockPacket m, MessageContext ctx) {
            var listener = clocks;
            if (listener != null) listener.accept(m.value, ctx.netHandler);
            return null;
        }
    }

    public static final class ReadyHandler implements IMessageHandler<ReadyPacket, IMessage> {

        @Override
        public IMessage onMessage(ReadyPacket m, MessageContext ctx) {
            HologramAssemblyEffects.ready(ctx.getServerHandler().playerEntity, m.value);
            return null;
        }
    }

    public static final class FrameHandler implements IMessageHandler<FramePacket, IMessage> {

        @Override
        public IMessage onMessage(FramePacket m, MessageContext ctx) {
            var listener = m.preview ? previews : receiver;
            if (listener != null) listener.accept(m.value, ctx.netHandler);
            return null;
        }
    }

    public static final class MaskHandler implements IMessageHandler<MaskPacket, IMessage> {

        @Override
        public IMessage onMessage(MaskPacket m, MessageContext ctx) {
            var listener = masks;
            if (listener != null) listener.accept(m.value, ctx.netHandler);
            return null;
        }
    }
}
