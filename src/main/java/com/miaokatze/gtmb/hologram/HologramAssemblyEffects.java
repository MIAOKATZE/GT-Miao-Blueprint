// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.ForgeDirection;
import net.minecraftforge.event.world.ChunkWatchEvent;
import net.minecraftforge.event.world.WorldEvent;

import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.miaokatze.gtmb.hologram.HologramAssemblyLayout.Change;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Cell;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Clock;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Frame;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Mask;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Operation;
import com.miaokatze.gtmb.main.GTMiaoBlueprint;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import gregtech.api.GregTechAPI;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.BaseMetaPipeEntity;
import gregtech.api.metatileentity.implementations.MTEHatch;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** Public appearance after committed writes, kept apart from payment, harvesting and undo. Server thread owns sites. */
public final class HologramAssemblyEffects {

    private static final int MAX_SITES = 64;
    // Two maximum-size blueprint jobs fit concurrently. On overload the normal world update always wins.
    private static final int MAX_RETAINED = 2 * HologramBlueprintLimits.MAX_CELLS;
    private static int retained;
    // The network thread may only acknowledge a job and player already admitted by the world thread.
    private static final Map<UUID, Map<EntityPlayerMP, Long>> awaiting = new ConcurrentHashMap<>();

    static void ready(EntityPlayerMP peer, Clock clock) {
        Map<EntityPlayerMP, Long> peers = awaiting.get(clock.job());
        if (peers != null && clock.tick() >= 0 && peer.dimension == clock.dimension())
            peers.replace(peer, -1L, clock.tick());
    }

    private static final Map<UUID, Site> sites = new LinkedHashMap<>();
    // At most one frozen layout per admitted site. The worker receives only scalar snapshots.
    private static final ExecutorService worker = Executors.newSingleThreadExecutor(runnable -> {
        var thread = new Thread(runnable, "GTMB assembly layout");
        thread.setDaemon(true);
        return thread;
    });

    static Site begin(World world, UUID actor, UUID id, Operation operation, ForgeDirection front) {
        return begin(world, actor, id, operation, front, 0);
    }

    static Site begin(World world, UUID actor, UUID request, Operation operation, ForgeDirection front,
        long generation) {
        if (!(world instanceof WorldServer ws) || world.provider == null
            || !HologramAnimationConfig.enabled()
            || !HologramAssemblyWire.registered()
            || world.playerEntities == null
            || ws.getPlayerManager() == null
            || sites.size() >= MAX_SITES) return null;
        // Client request IDs belong to individual players. A concurrent or repeated nonce must not replace a live show.
        UUID id = HologramAssemblyWire.visualJob(actor, request, generation, world.provider.dimensionId, operation);
        UUID key = sites.containsKey(id) ? UUID.randomUUID() : id;
        Site site = new Site(ws, actor, request, key, operation, front);
        sites.put(key, site);
        return site;
    }

    static Cell visual(int x, int y, int z, Block block, int meta, TileEntity tile) {
        int id = Math.max(0, Block.getIdFromBlock(block));
        if (block == GregTechAPI.sBlockMachines && tile instanceof IGregTechTileEntity gt) {
            try {
                int machine = gt.getMetaTileID(), color = gt.getColorization();
                ForgeDirection front = gt.getFrontFacing();
                int texture = -1;
                if (gt.getMetaTileEntity() instanceof MTEHatch hatch) {
                    var display = new NBTTagCompound();
                    HologramDisplaySnapshot.captureHatchTextures(hatch, display);
                    texture = hatchTexture(display);
                }
                return new Cell(
                    x,
                    y,
                    z,
                    id,
                    meta,
                    Math.max(0, machine),
                    front != null && front.ordinal() < 6 ? front.ordinal() : -1,
                    color >= 0 && color < 16 ? color : -1,
                    tile instanceof BaseMetaPipeEntity pipe ? pipe.getConnections() & 63 : -1,
                    texture);
            } catch (RuntimeException | LinkageError unavailableAppearance) {
                // A custom tile's visual getter cannot fail an admitted edit.
            }
        }
        return new Cell(x, y, z, id, meta, 0, -1, -1, -1);
    }

    static int hatchTexture(NBTTagCompound appearance) {
        if (!appearance.hasKey("texturePage", 3) || !appearance.hasKey("textureIndex", 3)) return -1;
        int page = appearance.getInteger("texturePage"), index = appearance.getInteger("textureIndex");
        return page >= 0 && page < 128 && index >= 0 && index < 128 ? page << 7 | index : -1;
    }

    static Cell read(World world, int x, int y, int z) {
        try {
            Block block = world.getBlock(x, y, z);
            return visual(
                x,
                y,
                z,
                block,
                world.getBlockMetadata(x, y, z),
                block == GregTechAPI.sBlockMachines ? world.getTileEntity(x, y, z) : null);
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    /** Hold just the public before-images of the approved redo. Only the durable caller may start their animation. */
    static Site prepareClipboard(WorldServer world, NBTTagCompound authorization, NBTTagCompound before,
        NBTTagCompound changed, int x, int y, int z, boolean cut) {
        if (changed == null || !HologramAnimationConfig.enabled() || "undo".equals(authorization.getString("action")))
            return null;
        Site site = begin(
            world,
            UUID.fromString(authorization.getString("actor")),
            UUID.fromString(authorization.getString("requestId")),
            cut ? Operation.CUT : Operation.PASTE,
            ForgeDirection.SOUTH);
        if (site == null) return null;
        try {
            collectClipboard(site, before, changed, x, y, z, cut);
            site.flush();
            return site;
        } catch (RuntimeException | LinkageError unavailableVisual) {
            site.abort();
            GTMiaoBlueprint.LOG.debug("Clipboard appearance unavailable", unavailableVisual);
            return null;
        }
    }

    private static void collectClipboard(Site site, NBTTagCompound before, NBTTagCompound changed, int x, int y, int z,
        boolean cut) {
        NBTTagList old = before.getTagList("cells", 10), rows = changed.getTagList("cells", 10);
        // recoveryChanges preserves the original order, including sparse selections and transformed placement.
        int cursor = 0;
        for (int i = 0; i < rows.tagCount(); i++) {
            var next = rows.getCompoundTagAt(i);
            int dx = next.getInteger("x"), dy = next.getInteger("y"), dz = next.getInteger("z");
            while (cursor < old.tagCount()) {
                var previous = old.getCompoundTagAt(cursor++);
                if (previous.getInteger("x") != dx || previous.getInteger("y") != dy || previous.getInteger("z") != dz)
                    continue;
                var from = HologramCutPreviewModel.appearance(x + dx, y + dy, z + dz, previous);
                var to = cut ? from.air() : HologramCutPreviewModel.appearance(x + dx, y + dy, z + dz, next);
                site.changed(from, to);
                break;
            }
        }
    }

    static final class Site {

        final WorldServer world;
        final UUID actor, request, id;
        final Operation operation;
        final ForgeDirection front;
        final int dimension;
        private Long2ObjectOpenHashMap<Change> changes = new Long2ObjectOpenHashMap<>();
        private final LongOpenHashSet unchanged = new LongOpenHashSet();
        private final Map<Long, Long2ObjectOpenHashMap<Cell>> holding = new HashMap<>();
        private final Map<Long, List<Cell>> dirty = new HashMap<>(), releases = new HashMap<>();
        private final Map<Long, List<Frame>> showing = new HashMap<>();
        private final ArrayDeque<Frame> playing = new ArrayDeque<>();
        private final Map<Frame, Set<EntityPlayerMP>> delivered = new IdentityHashMap<>();
        private CompletableFuture<List<Frame>> layout;
        private List<Frame> frames;
        private int cursor, admittedCells;
        private long origin, expires, nextHeartbeat;
        private final Map<Frame, Set<EntityPlayerMP>> prepared = new IdentityHashMap<>();
        private final Set<EntityPlayerMP> warmPeers = Collections.newSetFromMap(new IdentityHashMap<>());
        private Map<EntityPlayerMP, Long> replies;
        private int warmCursor;
        private EntityPlayerMP operator;
        private long sealedAt;
        private int previousGroup = -1;
        private long groupStart;
        private boolean disposed;

        Site(WorldServer world, UUID actor, UUID request, UUID id, Operation operation, ForgeDirection front) {
            this.world = world;
            this.actor = actor;
            this.request = request;
            this.id = id;
            this.operation = operation;
            this.front = front;
            dimension = world.provider.dimensionId;
            nextHeartbeat = world.getTotalWorldTime() + 500;
            if (!request.equals(id) && world.playerEntities != null) {
                for (Object p : world.playerEntities)
                    if (p instanceof EntityPlayerMP player && !(player instanceof FakePlayer)
                        && player.worldObj == world
                        && actor.equals(player.getUniqueID())) {
                            operator = player;
                            break;
                        }
            }
        }

        void changed(Cell before, Cell after) {
            if (disposed || before == null || after == null || before.equals(after)) return;
            long key = CoordinatePacker.pack(before.x(), before.y(), before.z());
            Change known = changes.get(key);
            if (known != null) {
                changes.put(key, new Change(known.before(), after));
                if (known.before()
                    .equals(after)) unchanged.add(key);
                else unchanged.remove(key);
                return;
            }
            if (!hold(before)) return;
            changes.put(key, new Change(before, after));
        }

        private boolean hold(Cell before) {
            long chunk = HologramAssemblyLayout.chunk(before);
            long key = CoordinatePacker.pack(before.x(), before.y(), before.z());
            var local = holding.computeIfAbsent(chunk, ignored -> new Long2ObjectOpenHashMap<>());
            if (local.containsKey(key)) return true;
            if (retained >= MAX_RETAINED) {
                abort();
                return false;
            }
            admittedCells++;
            retained++;
            local.put(key, before);
            dirty.computeIfAbsent(chunk, ignored -> new ArrayList<>())
                .add(before);
            return true;
        }

        /** Flush at the end of the committing server slice, before vanilla's next player-manager block update. */
        void flush() {
            if (!disposed) {
                flush(dirty, false);
                flush(releases, true);
            }
        }

        private void flush(Map<Long, List<Cell>> chunks, boolean release) {
            for (List<Cell> list : chunks.values()) {
                Cell at = list.get(0);
                for (int i = 0; i < list.size(); i += HologramAssemblyWire.PAGE) {
                    var message = new Mask(
                        id,
                        dimension,
                        world.getTotalWorldTime(),
                        at.x() >> 4,
                        at.z() >> 4,
                        release,
                        list.subList(i, Math.min(i + HologramAssemblyWire.PAGE, list.size())));
                    broadcast(message);
                }
            }
            chunks.clear();
        }

        void finish() {
            if (disposed || layout != null || frames != null) return;
            try {
                finishLayout();
            } catch (RuntimeException | LinkageError failed) {
                abort();
                GTMiaoBlueprint.LOG.warn("Committed construction visual unavailable", failed);
            }
        }

        private void finishLayout() {
            // Coalesce successive writes to their actual visible net result, including a removal without replacement.
            var entries = unchanged.iterator();
            while (entries.hasNext()) {
                Change change = changes.remove(entries.nextLong());
                Cell c = change.before();
                release(c);
                releases.computeIfAbsent(HologramAssemblyLayout.chunk(c), ignored -> new ArrayList<>())
                    .add(c);
            }
            unchanged.clear();
            flush();
            if (changes.isEmpty()) {
                endPrefix();
                dispose();
                return;
            }
            var frozen = changes;
            changes = null;
            int dim = dimension;
            UUID job = id;
            Operation op = operation;
            ForgeDirection direction = front;
            if (frozen.size() > HologramAssemblyWire.PAGE) {
                layout = CompletableFuture
                    .supplyAsync(() -> HologramAssemblyLayout.build(job, dim, op, direction, frozen.values()), worker);
            } else start(HologramAssemblyLayout.build(job, dim, op, direction, frozen.values()));
        }

        private void start(List<Frame> relative) {
            frames = relative;
            HologramAssemblyWire.timing(id, "layout", world.getTotalWorldTime());
        }

        private boolean warm(long now, long deadline) {
            int from = warmCursor;
            while (warmCursor < frames.size() && frames.get(warmCursor)
                .group() == 0 && (warmCursor == from || System.nanoTime() < deadline)) {
                Frame frame = frames.get(warmCursor++);
                if (warmCursor == 1) HologramAssemblyWire.timing(id, "firstPage", now);
                var peers = Collections.newSetFromMap(new IdentityHashMap<EntityPlayerMP, Boolean>());
                prepared.put(frame, peers);
                audience(frame.chunkX(), frame.chunkZ(), peer -> {
                    HologramAssemblyWire.preview(peer, frame);
                    peers.add(peer);
                    warmPeers.add(peer);
                });
            }
            if (warmCursor < frames.size() && frames.get(warmCursor)
                .group() == 0) return false;
            if (replies == null) {
                replies = new ConcurrentHashMap<>();
                for (var peer : warmPeers) if (!(peer instanceof FakePlayer)) replies.put(peer, -1L);
                awaiting.put(id, replies);
                sealedAt = now;
                HologramAssemblyWire.timing(id, "pagesSealed", now);
                for (var peer : warmPeers) sendClock(peer, -1);
            }
            replies.keySet()
                .removeIf(peer -> peer.worldObj != world || !world.playerEntities.contains(peer));
            Long ownerTick = operator == null ? null : replies.get(operator);
            origin = HologramAssemblyLayout.origin(now, sealedAt, ownerTick, replies.values());
            if (origin == 0) return false;
            if (ownerTick != null && ownerTick > 0) HologramAssemblyWire.timing(id, "operatorReady", now);
            if (!replies.containsValue(-1L)) HologramAssemblyWire.timing(id, "ready", now);
            expires = origin;
            HologramAssemblyWire.timing(id, "clock", origin);
            for (var peer : warmPeers) sendClock(peer, origin);
            awaiting.remove(id);
            return true;
        }

        private void sendClock(EntityPlayerMP peer, long tick) {
            try {
                HologramAssemblyWire.clock(peer, new Clock(id, dimension, tick));
            } catch (RuntimeException | LinkageError unavailable) {
                GTMiaoBlueprint.LOG.debug("Assembly clock peer unavailable", unavailable);
            }
        }

        private void release(Cell c) {
            long chunk = HologramAssemblyLayout.chunk(c);
            var inChunk = holding.get(chunk);
            if (inChunk != null) {
                inChunk.remove(CoordinatePacker.pack(c.x(), c.y(), c.z()));
                if (inChunk.isEmpty()) holding.remove(chunk);
            }
        }

        private void tick(long deadline) {
            if (disposed) return;
            long now = world.getTotalWorldTime();
            if (now >= nextHeartbeat) {
                for (var chunk : holding.values()) if (!chunk.isEmpty()) {
                    Cell at = chunk.values()
                        .iterator()
                        .next();
                    broadcast(new Mask(id, dimension, now, at.x() >> 4, at.z() >> 4, false, Collections.emptyList()));
                }
                nextHeartbeat = now + 500;
            }
            if (layout != null && layout.isDone()) {
                start(layout.join());
                layout = null;
            }
            if (frames == null || origin == 0 && !warm(now, deadline)) return;
            while (!playing.isEmpty() && playing.peekFirst()
                .endTick() <= now) {
                Frame ended = playing.removeFirst();
                long chunk = ChunkCoordIntPair.chunkXZ2Int(ended.chunkX(), ended.chunkZ());
                var local = showing.get(chunk);
                local.remove(ended);
                delivered.remove(ended);
                if (local.isEmpty()) showing.remove(chunk);
            }
            int sliceStart = cursor;
            while (cursor < frames.size() && (cursor == sliceStart || System.nanoTime() < deadline)) {
                Frame relative = frames.get(cursor);
                if (relative.group() != previousGroup) {
                    groupStart = origin + relative.startTick();
                    if (now + 84 < groupStart) break;
                    previousGroup = relative.group();
                }
                Frame frame = at(relative, id, dimension, origin);
                long chunk = ChunkCoordIntPair.chunkXZ2Int(frame.chunkX(), frame.chunkZ());
                showing.computeIfAbsent(chunk, ignored -> new ArrayList<>())
                    .add(frame);
                playing.addLast(frame);
                var cached = prepared.remove(relative);
                if (cached == null) broadcast(frame);
                else audience(frame.chunkX(), frame.chunkZ(), peer -> {
                    if (cached.contains(peer)) {
                        delivered.computeIfAbsent(frame, unused -> Collections.newSetFromMap(new IdentityHashMap<>()))
                            .add(peer);
                        HologramAssemblyWire.observed(peer, frame);
                    } else deliver(peer, frame);
                });
                for (Cell c : frame.cells()) release(c);
                frames.set(cursor, null);
                cursor++;
                expires = Math.max(expires, frame.endTick());
            }
            if (cursor == frames.size() && now >= expires) dispose();
        }

        private boolean permits(EntityPlayerMP player, int cx, int cz) {
            return player != null && player.worldObj == world
                && player.dimension == dimension
                && (player.getUniqueID()
                    .equals(actor)
                    || world.getPlayerManager()
                        .isPlayerWatchingChunk(player, cx, cz));
        }

        private void broadcast(Frame frame) {
            audience(frame.chunkX(), frame.chunkZ(), peer -> deliver(peer, frame));
        }

        private void deliver(EntityPlayerMP peer, Frame frame) {
            var recipients = delivered
                .computeIfAbsent(frame, ignored -> Collections.newSetFromMap(new IdentityHashMap<>()));
            if (!recipients.contains(peer) && send(peer, frame)) recipients.add(peer);
        }

        private void broadcast(Mask mask) {
            audience(mask.chunkX(), mask.chunkZ(), peer -> send(peer, mask));
        }

        private void audience(int cx, int cz, Consumer<EntityPlayerMP> receive) {
            try {
                for (Object p : world.playerEntities) {
                    if (p instanceof EntityPlayerMP peer && permits(peer, cx, cz)) receive.accept(peer);
                }
            } catch (RuntimeException | LinkageError unavailableWorld) {
                GTMiaoBlueprint.LOG.debug("Assembly watchers unavailable", unavailableWorld);
            }
        }

        private void watch(EntityPlayerMP player, int cx, int cz) {
            if (!permits(player, cx, cz)) return;
            long key = ChunkCoordIntPair.chunkXZ2Int(cx, cz), now = world.getTotalWorldTime();
            var hidden = holding.get(key);
            if (hidden != null) {
                List<Cell> page = new ArrayList<>(HologramAssemblyWire.PAGE);
                for (Cell cell : hidden.values()) {
                    page.add(cell);
                    if (page.size() == HologramAssemblyWire.PAGE) {
                        send(player, new Mask(id, dimension, now, cx, cz, false, page));
                        page = new ArrayList<>(HologramAssemblyWire.PAGE);
                    }
                }
                if (!page.isEmpty()) send(player, new Mask(id, dimension, now, cx, cz, false, page));
            }
            var visible = showing.get(key);
            if (visible != null) for (Frame f : visible) if (now < f.endTick()) deliver(player, f);
        }

        private void unwatch(EntityPlayerMP player, int cx, int cz) {
            for (var entry : prepared.entrySet()) {
                Frame part = entry.getKey();
                if (part.chunkX() == cx && part.chunkZ() == cz) entry.getValue()
                    .remove(player);
            }
            var visible = showing.get(ChunkCoordIntPair.chunkXZ2Int(cx, cz));
            if (visible != null) for (Frame f : visible) {
                var recipients = delivered.get(f);
                if (recipients != null) recipients.remove(player);
            }
        }

        private void dispose() {
            if (disposed) return;
            disposed = true;
            retained -= admittedCells;
            sites.remove(id, this);
            if (layout != null) layout.cancel(false);
            if (changes != null) changes.clear();
            holding.clear();
            dirty.clear();
            releases.clear();
            showing.clear();
            playing.clear();
            awaiting.remove(id);
            warmPeers.clear();
            prepared.clear();
            delivered.clear();
            frames = null;
        }

        private void endPrefix() {
            // A net-zero site or failed worker may never have sent a first page or a seal.
            if (operator != null && !warmPeers.contains(operator)
                && operator.worldObj == world
                && world.playerEntities.contains(operator)) sendClock(operator, -2);
        }

        void abort() {
            if (disposed) return;
            endPrefix();
            for (var peer : warmPeers) sendClock(peer, -2);
            for (var chunk : holding.values()) if (!chunk.isEmpty()) {
                Cell at = chunk.values()
                    .iterator()
                    .next();
                broadcast(
                    new Mask(
                        id,
                        dimension,
                        world.getTotalWorldTime(),
                        at.x() >> 4,
                        at.z() >> 4,
                        true,
                        Collections.emptyList()));
            }
            dispose();
        }
    }

    private static Frame at(Frame f, UUID id, int dimension, long offset) {
        return f.shifted(id, dimension, offset);
    }

    static void replay(WorldServer world, UUID actor, List<Frame> recorded) {
        if (recorded.isEmpty()) return;
        Frame first = recorded.get(0);
        Site site = begin(world, actor, UUID.randomUUID(), first.operation(), ForgeDirection.SOUTH);
        if (site == null) return;
        long start = recorded.stream()
            .mapToLong(Frame::startTick)
            .min()
            .getAsLong();
        List<Frame> sorted = new ArrayList<>(recorded.size());
        for (Frame f : recorded) sorted.add(at(f, site.id, site.dimension, -start));
        sorted.sort(
            java.util.Comparator.comparingInt(Frame::group)
                .thenComparingLong(Frame::startTick));
        for (Frame f : sorted) for (Cell cell : f.cells()) {
            if (!site.hold(f.motion() == HologramAssemblyWire.Motion.CRUSH ? cell : cell.air())) return;
        }
        site.flush();
        site.start(sorted);
    }

    private static boolean send(EntityPlayerMP peer, Frame frame) {
        try {
            HologramAssemblyWire.send(peer, frame);
            return true;
        } catch (RuntimeException | LinkageError unavailable) {
            GTMiaoBlueprint.LOG.debug("Assembly peer unavailable", unavailable);
            return false;
        }
    }

    private static void send(EntityPlayerMP peer, Mask mask) {
        try {
            HologramAssemblyWire.send(peer, mask);
        } catch (RuntimeException | LinkageError unavailable) {
            GTMiaoBlueprint.LOG.debug("Assembly mask peer unavailable", unavailable);
        }
    }

    static void tick() {
        if (sites.isEmpty()) return;
        long deadline = System.nanoTime() + 2_000_000L;
        for (Site site : new ArrayList<>(sites.values())) {
            try {
                if (HologramAnimationConfig.enabled()) site.tick(deadline);
                else site.abort();
            } catch (RuntimeException | LinkageError failed) {
                site.abort();
                GTMiaoBlueprint.LOG.warn("Construction visual ended early", failed);
            }
        }
    }

    static void clear() {
        // /gtmb restart can run after the transaction ended while observers still hold later modules.
        // Release those chunks on their ordered connection before discarding the site's before-images.
        for (Site site : new ArrayList<>(sites.values())) {
            if (site.world.playerEntities.isEmpty()) site.dispose();
            else site.abort();
        }
    }

    static boolean active(UUID job) {
        if (sites.containsKey(job)) return true;
        for (Site site : sites.values()) if (site.request.equals(job)) return true;
        return false;
    }

    @SubscribeEvent
    public void watch(ChunkWatchEvent.Watch e) {
        for (Site site : sites.values())
            if (e.player.worldObj == site.world) site.watch(e.player, e.chunk.chunkXPos, e.chunk.chunkZPos);
    }

    @SubscribeEvent
    public void unwatch(ChunkWatchEvent.UnWatch e) {
        for (Site site : sites.values())
            if (e.player.worldObj == site.world) site.unwatch(e.player, e.chunk.chunkXPos, e.chunk.chunkZPos);
    }

    @SubscribeEvent
    public void unload(WorldEvent.Unload e) {
        if (!e.world.isRemote)
            for (Site site : new ArrayList<>(sites.values())) if (site.world == e.world) site.dispose();
    }
}
