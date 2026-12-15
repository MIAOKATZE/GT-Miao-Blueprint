// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.nio.DoubleBuffer;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.culling.Frustrum;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraft.entity.Entity;
import net.minecraft.network.INetHandler;
import net.minecraft.world.World;
import net.minecraftforge.client.event.RenderWorldEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.hologram.HologramAnimationConfig;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Cell;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Clock;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Frame;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Mask;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Motion;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Operation;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteRenderScope;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

/** Public world events share a clock across all fragments and never touch the client's gameplay world. */
public final class HologramAssemblyAnimation {

    @Desugar
    public record View(UUID job, Operation operation, Motion motion, int group, long startTick, long contactTick,
        long endTick, double ageTicks, int pieces, int cells, int drawnBatches, double lift, double remaining,
        long sequence, int activeGroups, long receivedParts, boolean postApplied, int fieldFaces, int standbyFaces,
        int wakeFaces, int floorFaces, int landedBatches, int terrainReadyParts, int casingFaces, int receiverFaces,
        int electrodes, long firstPartTick, long partsSealedTick, long nativeReadyTick, long clockReceivedTick,
        int nativeReadyParts, long maskReadyTick, int heldMeshes) {}

    @Desugar
    private record ChunkJob(UUID job, int x, int z) {}

    @Desugar
    private record GroupId(UUID job, int group, Motion motion) {}

    @Desugar
    private record PartId(int chunkX, int chunkZ, int part) {}

    @Desugar
    public record PrepareTimingSnapshot(long meshNanos, long geometryNanos, long linkRimNanos, long casingSelectNanos,
        long terrainWaitNanos, long ackNanos, long meshCalls, long geometryCalls, long linkRimCalls,
        long casingSelectCalls, long terrainWaitCalls, long ackCalls) {}

    private static final class PrepareTiming {

        long meshNanos, geometryNanos, linkRimNanos, casingSelectNanos, terrainWaitNanos, ackNanos;
        long meshCalls, geometryCalls, linkRimCalls, casingSelectCalls, terrainWaitCalls, ackCalls;

        void recordMesh(long nanos) {
            meshNanos += nanos;
            meshCalls++;
        }

        void recordField(long geometry, long linkRim, long casingSelect) {
            if (geometry > 0L) {
                geometryNanos += geometry;
                geometryCalls++;
            }
            if (linkRim > 0L) {
                linkRimNanos += linkRim;
                linkRimCalls++;
            }
            if (casingSelect > 0L) {
                casingSelectNanos += casingSelect;
                casingSelectCalls++;
            }
        }

        void recordTerrainWait(long nanos) {
            terrainWaitNanos += nanos;
            terrainWaitCalls++;
        }

        void recordAck(long nanos) {
            ackNanos += nanos;
            ackCalls++;
        }

        void reset() {
            meshNanos = geometryNanos = linkRimNanos = casingSelectNanos = terrainWaitNanos = ackNanos = 0L;
            meshCalls = geometryCalls = linkRimCalls = casingSelectCalls = terrainWaitCalls = ackCalls = 0L;
        }

        PrepareTimingSnapshot snapshot() {
            return new PrepareTimingSnapshot(
                meshNanos,
                geometryNanos,
                linkRimNanos,
                casingSelectNanos,
                terrainWaitNanos,
                ackNanos,
                meshCalls,
                geometryCalls,
                linkRimCalls,
                casingSelectCalls,
                terrainWaitCalls,
                ackCalls);
        }
    }

    private static final HologramAssemblyAnimation INSTANCE = new HologramAssemblyAnimation();
    private final PrepareTiming prepareTiming = new PrepareTiming();
    private final Map<ChunkJob, Hold> holds = new LinkedHashMap<>();
    private final Claims<ChunkJob> claimed = new Claims<>();
    private final Map<UUID, Warmup> warmups = new HashMap<>();

    // Keep optional renderer types out of the outer class. A section omitted from the native visible lists
    // may never produce a mesh. It cannot hold the operator's start, but it still cannot acknowledge landing.
    private static final class NativeSections {

        static boolean request(Cell c, boolean important) {
            var renderer = com.gtnewhorizons.angelica.rendering.celeritas.CeleritasWorldRenderer.getInstanceOrNull();
            if (renderer == null || renderer.getRenderSectionManager() == null) return false;
            renderer.scheduleRebuildForChunk(c.x() >> 4, c.y() >> 4, c.z() >> 4, important);
            return true;
        }

        static boolean shown(int x, int y, int z) {
            var renderer = com.gtnewhorizons.angelica.rendering.celeritas.CeleritasWorldRenderer.getInstanceOrNull();
            return renderer == null || renderer.getRenderSectionManager() == null
                || renderer.getRenderSectionManager()
                    .isSectionVisible(x >> 4, y >> 4, z >> 4);
        }
    }

    private final class Warmup {

        final boolean angelica = cpw.mods.fml.common.Loader.isModLoaded("angelica");

        final List<Group> groups = new ArrayList<>();
        final Map<HologramAssemblyLanding, Cell> terrain = new LinkedHashMap<>();
        long sealed = -1, nativeReady = -1, maskReady = -1, lastTerrainRequest = -1;
        boolean acknowledged;
        int sectionCount;

        void seal() {
            if (sealed >= 0) return;
            sealed = world.getTotalWorldTime();
            lastTerrainRequest = sealed;
            var sections = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
            for (Group g : groups) for (Piece p : g.parts.values()) for (Cell c : p.cells) {
                if (world.isAirBlock(c.x(), c.y(), c.z())) continue;
                long section = HologramAssemblyMask.section(c.x(), c.y(), c.z());
                if (!sections.add(section)) continue;
                terrain.put(new HologramAssemblyLanding(Collections.singletonList(c)), c);
                sectionCount++;
            }
            publishMask(world);
            for (Cell c : terrain.values()) requestTerrain(c, false);
        }

        void requestTerrain(Cell c, boolean important) {
            int x = c.x() & ~15, y = c.y() & ~15, z = c.z() & ~15;
            if (!angelica || !NativeSections.request(c, important))
                world.markBlockRangeForRenderUpdate(x, y, z, x + 15, y + 15, z + 15);
        }

        void close() {
            for (var receipt : terrain.keySet()) receipt.close();
            terrain.clear();
        }
    }

    private final Map<GroupId, Group> groups = new LinkedHashMap<>();
    private final Map<GroupId, SoundCue> soundCues = new HashMap<>();
    private final Map<UUID, Shape> shapes = new HashMap<>();
    private final List<Piece> finishing = new ArrayList<>();
    private long nextRelease = Long.MAX_VALUE, checkedUpload = -1;
    private final DoubleBuffer clip = BufferUtils.createDoubleBuffer(4);
    private volatile World world;
    private boolean maskDirty;
    private HologramAssemblyApproach approach;
    private static boolean installed;

    static boolean previewInFlight(HologramState owner) {
        return INSTANCE.approach != null && INSTANCE.approach.owns(owner);
    }

    static void approach(UUID request, long sequence, HologramState preview, boolean blueprint) {
        if (!installed || !HologramAnimationConfig.enabled() || preview == null || sequence <= 0) return;
        HologramNativeMesh.Flight flight = null;
        try {
            Minecraft client = Minecraft.getMinecraft();
            var owner = HologramClientStockNative.context(client);
            if (owner == null || owner.dimension() != preview.data.getInteger("dimension")) return;
            var local = HologramLocalPlacement.INSTANCE;
            if (blueprint && (preview != local.display() || !local.locked())) return;
            int[] anchor = blueprint ? local.anchor() : null;
            if (blueprint && anchor == null) return;
            var position = new MiaoVisonLiteRenderer.WorldTransform(
                blueprint ? anchor[0] - preview.data.getInteger("x") : 0,
                blueprint ? anchor[1] - preview.data.getInteger("y") : 0,
                blueprint ? anchor[2] - preview.data.getInteger("z") : 0,
                blueprint ? local.previewPose() : null,
                blueprint ? local.pivot() : new int[3]);
            if (INSTANCE.world != client.theWorld) INSTANCE.clear(client.theWorld);
            if (INSTANCE.approach != null && INSTANCE.approach.matches(request, sequence)
                && INSTANCE.approach.current(client, System.nanoTime())) return;
            INSTANCE.releaseApproach();
            flight = MiaoVisonLiteRenderer.retainFlight(preview, position);
            if (flight == null) return;
            INSTANCE.approach = new HologramAssemblyApproach(
                request,
                sequence,
                blueprint ? Operation.BLUEPRINT : Operation.STRUCTURE,
                owner,
                preview,
                position,
                flight);
        } catch (RuntimeException | LinkageError unavailable) {
            if (flight != null) {
                try {
                    flight.close();
                } catch (RuntimeException | LinkageError ignored) {
                    unavailable.addSuppressed(ignored);
                }
            }
            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.debug("Preview unavailable; waiting for assembly", unavailable);
        }
    }

    static void withdraw(UUID request, long sequence) {
        var current = INSTANCE.approach;
        if (current != null && current.matches(request, sequence)) current.withdraw(System.nanoTime());
    }

    private void releaseApproach() {
        var old = approach;
        approach = null;
        if (old != null) {
            try {
                old.close();
            } catch (RuntimeException | LinkageError unavailable) {
                com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.debug("Flight display list unavailable", unavailable);
            }
        }
    }

    private void drawApproach(double now, Minecraft client, double x, double y, double z) {
        if (approach == null) return;
        long at = System.nanoTime();
        try {
            if (!approach.current(client, at)) {
                releaseApproach();
                return;
            }
            Group group = groups.get(new GroupId(approach.job, 0, Motion.DROP));
            if (group != null && !group.warming
                && group.header.operation() == approach.operation
                && now >= group.header.startTick()) {
                group.advance = approach.advance();
                approach.mark("authoritative_handoff");
                releaseApproach();
                return;
            }
            approach.draw(x, y, z, at);
        } catch (RuntimeException | LinkageError unavailable) {
            releaseApproach();
        }
    }

    private long sequence, received, duplicates;
    private long projectionRevision = 1;
    private View view;

    public static void install() {
        HologramAssemblyWire
            .listen((f, connection) -> INSTANCE.schedule(connection, f.dimension(), () -> INSTANCE.accept(f, false)));
        HologramAssemblyWire
            .listenMasks((m, connection) -> INSTANCE.schedule(connection, m.dimension(), () -> INSTANCE.mask(m)));
        HologramAssemblyWire.listenPreparation(
            (f, connection) -> INSTANCE.schedule(connection, f.dimension(), () -> INSTANCE.accept(f, true)),
            (clock, connection) -> {
                if (clock.tick() == -1 && !HologramAnimationConfig.enabled()) {
                    HologramAssemblyWire.ready(new Clock(clock.job(), clock.dimension(), 0));
                    return;
                }
                INSTANCE.schedule(connection, clock.dimension(), () -> INSTANCE.clock(clock));
            });
        MinecraftForge.EVENT_BUS.register(INSTANCE);
        installed = true;
        FMLCommonHandler.instance()
            .bus()
            .register(INSTANCE);
        if (Minecraft.getMinecraft()
            .getResourceManager() instanceof IReloadableResourceManager manager)
            manager.registerReloadListener(resources -> INSTANCE.reload());
    }

    public static View lastDraw() {
        return INSTANCE.view;
    }

    public static PrepareTimingSnapshot prepareTimingSnapshot() {
        return INSTANCE.prepareTiming.snapshot();
    }

    public static void resetPrepareTiming() {
        INSTANCE.prepareTiming.reset();
    }

    public static long prepareMeshNanos() {
        return INSTANCE.prepareTiming.meshNanos;
    }

    public static long prepareGeometryNanos() {
        return INSTANCE.prepareTiming.geometryNanos;
    }

    public static long prepareLinkRimNanos() {
        return INSTANCE.prepareTiming.linkRimNanos;
    }

    public static long prepareCasingSelectNanos() {
        return INSTANCE.prepareTiming.casingSelectNanos;
    }

    public static long prepareTerrainWaitNanos() {
        return INSTANCE.prepareTiming.terrainWaitNanos;
    }

    public static long prepareAckNanos() {
        return INSTANCE.prepareTiming.ackNanos;
    }

    /** Apply the workbench recoil to the current render pass without moving the player's aim. */
    public static void applyCameraRecoil(float partialTicks) {
        var animation = INSTANCE;
        if (animation.world == null || animation.groups.isEmpty() || !HologramAnimationConfig.enabled()) return;
        var mc = Minecraft.getMinecraft();
        var eye = mc.renderViewEntity;
        if (mc.theWorld != animation.world || eye == null) return;
        double now = animation.world.getTotalWorldTime() + partialTicks;
        double kick = 0;
        for (var group : animation.groups.values()) {
            if (group.warming) continue;
            double age = (now - group.header.contactTick()) / 20;
            if (age < 0 || age >= .46) continue;
            double range = eye.getDistance(group.cx(), group.header.minY(), group.cz());
            double impulse = cameraImpulse(group.header.motion(), age, group.cellCount, range);
            if (Math.abs(impulse) > Math.abs(kick)) kick = impulse;
        }
        if (kick == 0) return;
        GL11.glRotated(Math.toDegrees(.106 * kick), 1, 0, 0);
        GL11.glTranslated(.10 * kick, .20 * kick, -.78 * kick);
    }

    static double cameraImpulse(Motion motion, double age, int cells, double range) {
        if (age < 0 || age >= .46 || cells <= 0) return 0;
        double gain = Math.min(1, 12 / Math.max(1, range));
        if (motion == Motion.CRUSH) return age < .28 ? gain * .94 * Math.exp(-18 * age) * Math.cos(25 * age) : 0;
        double mass = 1 - Math.exp(-Math.cbrt(cells) / 6);
        double finish = Math.max(0, Math.min(1, (age - .32) / .14));
        return gain * 1.16
            * mass
            * Math.exp(-11.5 * age)
            * Math.sin(27 * age + .16)
            * (1 - finish * finish * (3 - 2 * finish));
    }

    public static long receivedParts() {
        return INSTANCE.received;
    }

    public static long duplicateParts() {
        return INSTANCE.duplicates;
    }

    static long projectionRevision() {
        return INSTANCE.shapes.isEmpty() ? 0 : INSTANCE.projectionRevision;
    }

    static boolean previewColumn(int minX, int minZ, int maxX, int maxZ) {
        for (Shape shape : INSTANCE.shapes.values()) {
            for (int x = minX >> 4; x <= maxX >> 4; x++) for (int z = minZ >> 4; z <= maxZ >> 4; z++) {
                if (shape.chunks.containsKey(chunk(x, z))
                    || INSTANCE.claimed.byChunk.containsKey(new ChunkJob(shape.job, x, z))) return true;
            }
        }
        return false;
    }

    static boolean previewCell(int x, int y, int z) {
        if (y < 0 || y > 255) return false;
        for (Shape shape : INSTANCE.shapes.values()) {
            if (shape.contains(x, y, z)) return true;
            Claim claim = INSTANCE.claimed.byChunk.get(new ChunkJob(shape.job, x >> 4, z >> 4));
            if (claim != null && claim.cells.get(y << 8 | (z & 15) << 4 | (x & 15))) return true;
        }
        return false;
    }

    private void schedule(INetHandler connection, int dimension, Runnable operation) {
        Minecraft mc = Minecraft.getMinecraft();
        mc.func_152344_a(() -> {
            World incoming = mc.theWorld;
            if (!HologramAnimationConfig.enabled() || incoming == null
                || incoming.provider == null
                || dimension != incoming.provider.dimensionId
                || connection != mc.getNetHandler()) return;
            if (world != incoming) clear(incoming);
            operation.run();
        });
    }

    private static long pos(int x, int y, int z) {
        return ((long) x & 0x3ffffffL) << 34 | ((long) z & 0x3ffffffL) << 8 | y & 255;
    }

    private static long pos(Cell c) {
        return pos(c.x(), c.y(), c.z());
    }

    private static void cover(Cell c, int delta) {
        INSTANCE.maskDirty = true;
        HologramAssemblyMask.change(c.x(), c.y(), c.z(), delta, INSTANCE.world);
    }

    private void publishMask(World target) {
        maskDirty = false;
        HologramAssemblyMask.publish(target);
    }

    private void mask(Mask mask) {
        ChunkJob key = new ChunkJob(mask.job(), mask.chunkX(), mask.chunkZ());
        if (mask.release()) {
            Hold hold = holds.get(key);
            if (hold == null) return;
            if (mask.cells()
                .isEmpty()) {
                holds.remove(key)
                    .close();
            } else release(key, mask.cells());
            invalidate(key.job);
            return;
        }
        if (mask.worldTick() + 1200 <= world.getTotalWorldTime() || unloaded(key)) return;
        if (mask.cells()
            .isEmpty() && !holds.containsKey(key)) return;
        Claim claim = claimed.byChunk.get(key);
        Hold hold = holds.get(key);
        if (hold != null) hold.last = Math.max(hold.last, mask.worldTick());
        for (Cell cell : mask.cells()) {
            if (claim != null && claim.cells.get(chunkIndex(cell))) continue;
            if (hold == null) {
                hold = new Hold(shape(key.job));
                hold.last = mask.worldTick();
                holds.put(key, hold);
            }
            if (hold.cells.putIfAbsent(pos(cell), cell) == null) {
                cover(cell, 1);
                hold.shape.change(cell, 1);
                if (cell.blockId() != 0) {
                    HologramAssemblyMask.oldSurface(cell, 1);
                    hold.add(cell);
                }
            }
        }
        if (!mask.cells()
            .isEmpty()) invalidate(key.job);
    }

    private void release(ChunkJob key, List<Cell> cells) {
        Hold hold = holds.get(key);
        if (hold == null) return;
        for (Cell cell : cells) {
            Cell previous = hold.cells.remove(pos(cell));
            if (previous != null) {
                cover(previous, -1);
                hold.shape.change(previous, -1);
                if (previous.blockId() != 0) {
                    HologramAssemblyMask.oldSurface(previous, -1);
                    hold.remove(previous);
                }
            }
        }
        if (hold.cells.isEmpty()) holds.remove(key)
            .close();
    }

    private void clock(Clock clock) {
        if (clock.tick() == -2 && approach != null && approach.job.equals(clock.job()))
            approach.withdraw(System.nanoTime());
        if (clock.tick() == -1) {
            warmups.computeIfAbsent(clock.job(), ignored -> new Warmup())
                .seal();
            return;
        }
        Warmup warm = warmups.remove(clock.job());
        if (warm == null) return;
        if (approach != null && approach.job.equals(clock.job())
            && !groups.containsKey(new GroupId(clock.job(), 0, Motion.DROP))) approach.withdraw(System.nanoTime());
        if (Boolean.getBoolean("gtmb.hologram.placementTiming")) com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.info(
            "GTMB launch job={} sectionsPending={}/{} nativeVisible={} nativeReady={} maskReady={} acknowledged={} sealed={} clock={}",
            clock.job(),
            warm.terrain.size(),
            warm.sectionCount,
            warm.terrain.values()
                .stream()
                .filter(c -> !warm.angelica || NativeSections.shown(c.x(), c.y(), c.z()))
                .count(),
            warm.nativeReady,
            warm.maskReady,
            warm.acknowledged,
            warm.sealed,
            clock.tick());
        warm.close();
        for (Group group : warm.groups) {
            if (clock.tick() == -2) {
                groups.remove(new GroupId(clock.job(), group.header.group(), group.header.motion()));
                group.close(false);
                continue;
            }
            group.header = group.header.shifted(clock.job(), clock.dimension(), clock.tick());
            group.warming = false;
            group.partsSealedTick = warm.sealed;
            group.nativeReadyTick = warm.nativeReady;
            group.maskReadyTick = warm.maskReady;
            group.clockReceivedTick = world.getTotalWorldTime();
            group.activate();
            for (var part : group.parts.values()) {
                Cell c = part.cells.get(0);
                claim(new ChunkJob(clock.job(), c.x() >> 4, c.z() >> 4), group.header, part.cells);
                if (world.getTotalWorldTime() < group.releaseTick()) part.cover(true);
            }
        }
    }

    private void claim(ChunkJob key, Frame frame, List<Cell> cells) {
        Claim claim = claimed.keep(key, frame.endTick() + 1200);
        for (Cell c : cells) claim.cells.set(chunkIndex(c));
        release(key, cells);
    }

    private void accept(Frame frame, boolean preparing) {
        ChunkJob key = new ChunkJob(frame.job(), frame.chunkX(), frame.chunkZ());
        if (unloaded(key)) return;
        long now = world.getTotalWorldTime();
        if (!preparing) {
            claim(key, frame, frame.cells());
            if (now >= frame.endTick()) return;
        }
        var group = groups.computeIfAbsent(
            new GroupId(frame.job(), frame.group(), frame.motion()),
            unused -> new Group(frame, preparing));
        group.shape.standby.bind(frame.contacts());
        PartId id = new PartId(key.x, key.z, frame.part());
        if (group.parts.containsKey(id)) {
            duplicates++;
            return;
        }
        for (Cell c : frame.cells()) group.materials.put(pos(c), c);
        var part = new Piece(frame.cells(), group.field.casing, group::material, frame.motion() == Motion.CRUSH);
        group.parts.put(id, part);
        group.cellCount += part.cells.size();
        if (preparing || frame.motion() != Motion.CRUSH || now < group.releaseTick()) group.members(part, true);
        if (preparing || now < group.releaseTick()) part.cover(true);
        group.field.add(part.cells);
        invalidate(frame.job());
        received++;
    }

    private void prepare(long deadline, Frustrum frustum) {
        if (warmups.isEmpty()) return;
        for (var entry : warmups.entrySet()) {
            Warmup warm = entry.getValue();
            if (warm.acknowledged || warm.sealed < 0) continue;
            if (warm.nativeReady < 0) {
                for (Group group : warm.groups) {
                    for (Piece part : group.parts.values()) {
                        if (part.mesh.complete()) continue;
                        long t0 = System.nanoTime();
                        part.mesh.prepare(deadline);
                        prepareTiming.recordMesh(System.nanoTime() - t0);
                        if (!part.mesh.complete()) return;
                    }
                    if (!group.field.ready()) {
                        if (System.nanoTime() >= deadline) return;
                        boolean prepared = group.field.prepare(deadline);
                        prepareTiming.recordField(
                            group.field.lastPrepareGeometryNanos(),
                            group.field.lastPrepareLinkRimNanos(),
                            group.field.lastPrepareCasingSelectNanos());
                        if (!prepared) return;
                        if (!group.field.ready()) return;
                    }
                }
                warm.nativeReady = world.getTotalWorldTime();
            }
            // Off-camera terrain can remain uncompiled indefinitely. Wait for currently visible sections.
            // Landing separately requires actual upload receipts even when the camera turns.
            long tTerrain = System.nanoTime();
            warm.terrain.keySet()
                .removeIf(receipt -> receipt.pending() == 0);
            Clip sectionVisible = (x, y, z, mx, my, mz) -> frustum.isBoxInFrustum(x, y, z, mx, my, mz)
                && (!warm.angelica || NativeSections.shown((int) x, (int) y, (int) z));
            if (visible(warm.terrain.values(), sectionVisible)) {
                long now = world.getTotalWorldTime();
                if (now - warm.lastTerrainRequest >= 10L) {
                    for (Cell c : warm.terrain.values()) {
                        int x = c.x() & ~15, y = c.y() & ~15, z = c.z() & ~15;
                        if (sectionVisible.intersects(x, y, z, x + 16, y + 16, z + 16)) warm.requestTerrain(c, true);
                    }
                    warm.lastTerrainRequest = now;
                }
                prepareTiming.recordTerrainWait(System.nanoTime() - tTerrain);
                continue;
            }
            prepareTiming.recordTerrainWait(System.nanoTime() - tTerrain);
            long tAck = System.nanoTime();
            warm.maskReady = world.getTotalWorldTime();
            warm.acknowledged = true;
            HologramAssemblyWire
                .ready(new Clock(entry.getKey(), world.provider.dimensionId, world.getTotalWorldTime()));
            prepareTiming.recordAck(System.nanoTime() - tAck);
        }
    }

    interface Clip {

        boolean intersects(double x, double y, double z, double maxX, double maxY, double maxZ);
    }

    static boolean visible(Iterable<Cell> pending, Clip frustum) {
        for (Cell c : pending) {
            int x = c.x() & ~15, y = c.y() & ~15, z = c.z() & ~15;
            if (frustum.intersects(x, y, z, x + 16, y + 16, z + 16)) return true;
        }
        return false;
    }

    private boolean unloaded(ChunkJob key) {
        // ChunkProviderClient.chunkExists always returns true. Its read path returns EmptyChunk for an unwatched
        // column.
        // Forge sends the actual column before posting the server Watch event that replays these frames.
        return world.getChunkFromChunkCoords(key.x, key.z)
            .isEmpty();
    }

    private Shape shape(UUID job) {
        return shapes.computeIfAbsent(job, Shape::new);
    }

    private void invalidate(UUID job) {
        projectionRevision++;
        Shape shape = shapes.get(job);
        if (shape != null && shape.standby != null) shape.standby.invalidate();
        for (Group g : groups.values()) if (g.header.job()
            .equals(job) && !g.released) g.field.invalidate();
    }

    private boolean occupied(UUID job, int x, int y, int z) {
        if (y < 0 || y >= 256) return false;
        var shape = shapes.get(job);
        if (shape != null && shape.contains(x, y, z)) return true;
        return terrainOccupied(x, y, z);
    }

    private boolean terrainOccupied(int x, int y, int z) {
        return y >= 0 && y < 256
            && world != null
            && !HologramAssemblyMask.hidden(x, y, z)
            && !world.isAirBlock(x, y, z);
    }

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || world == null) return;
        if (world != Minecraft.getMinecraft().theWorld || !HologramAnimationConfig.enabled()) {
            clear(null);
            return;
        }
        if (approach != null && !approach.current(Minecraft.getMinecraft(), System.nanoTime())) releaseApproach();
        boolean activeEmpty = groups.isEmpty() && holds
            .isEmpty() && finishing.isEmpty() && soundCues.isEmpty() && shapes.isEmpty() && warmups.isEmpty();
        if (activeEmpty && claimed.byChunk.isEmpty()) {
            if (!maskDirty && !HologramAssemblyMask.hasLightSnapshots() && !HologramAssemblyMask.lightActive()) return;
            publishMask(world);
            return;
        }
        long now = world.getTotalWorldTime();
        claimed.expire(now);
        if (activeEmpty) {
            if (maskDirty || HologramAssemblyMask.hasLightSnapshots() || HologramAssemblyMask.lightActive())
                publishMask(world);
            return;
        }
        holds.entrySet()
            .removeIf(entry -> {
                if (now < entry.getValue().last + 1200) return false;
                entry.getValue()
                    .close();
                invalidate(entry.getKey().job);
                return true;
            });
        soundCues.values()
            .removeIf(cue -> now >= cue.until);
        List<Group> orphanSiblings = null;
        Iterator<Group> iterator = groups.values()
            .iterator();
        while (iterator.hasNext()) {
            Group group = iterator.next();
            if (orphanSiblings != null && orphanSiblings.contains(group)) continue;
            if (group.warming) {
                if (now < group.firstPartTick + 1200) continue;
                group.close(false);
                iterator.remove();
                projectionRevision++;
                Warmup warm = warmups.remove(group.header.job());
                if (warm != null) {
                    for (Group sibling : warm.groups) if (sibling != group) {
                        if (orphanSiblings == null) orphanSiblings = new ArrayList<>();
                        orphanSiblings.add(sibling);
                    }
                    warm.close();
                }
            } else if (now >= group.header.endTick()) {
                group.close(true);
                iterator.remove();
                projectionRevision++;
            } else {
                if (!group.released && now >= group.releaseTick()) {
                    for (Piece p : group.parts.values()) {
                        if (p.covered && group.header.motion() == Motion.DROP)
                            p.landing = new HologramAssemblyLanding(p.cells);
                        p.cover(false);
                        if (group.header.motion() == Motion.CRUSH) group.members(p, false);
                    }
                    group.released = true;
                    // A settled DROP stays in Shape, which occupied() consults before the terrain mask.
                    if (group.header.motion() == Motion.CRUSH) invalidate(group.header.job());
                    else projectionRevision++;
                }
                group.sounds(now);
            }
        }
        if (orphanSiblings != null) {
            for (Group sibling : orphanSiblings) {
                GroupId siblingId = new GroupId(sibling.header.job(), sibling.header.group(), sibling.header.motion());
                if (groups.remove(siblingId, sibling)) {
                    sibling.close(false);
                    projectionRevision++;
                }
            }
        }
        discardFinishedShapes();
        if (!finishing.isEmpty() && (now >= nextRelease || checkedUpload != HologramAssemblyLanding.uploads())) {
            nextRelease = Long.MAX_VALUE;
            checkedUpload = HologramAssemblyLanding.uploads();
            finishing.removeIf(p -> {
                if (p.landing.pending() != 0 && now < p.releaseBy) {
                    nextRelease = Math.min(nextRelease, p.releaseBy);
                    return false;
                }
                p.close();
                return true;
            });
        }
        publishMask(world);
    }

    @SubscribeEvent
    public void renderTick(TickEvent.RenderTickEvent event) {
        if (event.phase == TickEvent.Phase.START) HologramAssemblyLanding.beginRenderTick();
    }

    /** Vanilla's synchronous section display list is complete before this frame's terrain pass. */
    @SubscribeEvent
    public void sectionCompiled(RenderWorldEvent.Post event) {
        if (world != null && Minecraft.getMinecraft()
            .func_152345_ab())
            HologramAssemblyLanding.uploaded(
                HologramAssemblyLanding.buildSerial(),
                event.renderer.posX,
                event.renderer.posY,
                event.renderer.posZ);
    }

    @SubscribeEvent
    public void unload(ChunkEvent.Unload event) {
        if (event.world != world) return;
        int x = event.getChunk().xPosition, z = event.getChunk().zPosition;
        finishing.removeIf(p -> {
            Cell c = p.cells.get(0);
            if (c.x() >> 4 != x || c.z() >> 4 != z) return false;
            p.close();
            return true;
        });
        holds.entrySet()
            .removeIf(e -> {
                if (e.getKey().x != x || e.getKey().z != z) return false;
                e.getValue()
                    .close();
                return true;
            });
        claimed.byChunk.keySet()
            .removeIf(k -> k.x == x && k.z == z);
        groups.values()
            .removeIf(group -> {
                group.parts.entrySet()
                    .removeIf(e -> {
                        if (e.getKey().chunkX != x || e.getKey().chunkZ != z) return false;
                        var p = e.getValue();
                        group.field.remove(p.cells);
                        for (Cell c : p.cells) group.materials.remove(pos(c));
                        group.cellCount -= p.cells.size();
                        group.members(p, false);
                        p.close();
                        return true;
                    });
                if (!group.parts.isEmpty()) return false;
                Warmup warm = warmups.get(group.header.job());
                if (warm != null) warm.groups.remove(group);
                group.close(false);
                return true;
            });
        for (Shape s : shapes.values()) {
            s.chunks.remove(chunk(x, z));
            invalidate(s.job);
        }
        discardFinishedShapes();
        publishMask(world);
    }

    @SubscribeEvent
    public void unload(WorldEvent.Unload event) {
        if (event.world == world) clear(null);
    }

    private void reload() {
        releaseApproach();
        for (Hold h : holds.values()) h.invalidateMeshes();
        for (Group g : groups.values()) g.field.casing.clear();
        for (Group g : groups.values()) for (Piece p : g.parts.values()) {
            p.mesh.close();
            p.mesh = new HologramAssemblyMesh(p.cells, g.field.casing, g::material, g.header.motion() == Motion.CRUSH);
        }
        for (Piece p : finishing) {
            p.mesh.close();
            p.mesh = new HologramAssemblyMesh(p.cells);
        }
        HologramAssemblyPost.reload();
        HologramAssemblyFieldDraw.reload();
    }

    private void clear(World next) {
        releaseApproach();
        for (Hold h : holds.values()) h.close();
        for (Group g : groups.values()) g.close(false);
        for (Piece p : finishing) p.close();
        finishing.clear();
        nextRelease = Long.MAX_VALUE;
        checkedUpload = -1;
        if (world != null && world == Minecraft.getMinecraft().theWorld) publishMask(world);
        HologramAssemblyMask.clear();
        maskDirty = false;
        if (world != null) {
            HologramAssemblyFieldDraw.reload();
            HologramAssemblyPost.reload();
        }
        holds.clear();
        claimed.clear();
        groups.clear();
        soundCues.clear();
        shapes.clear();
        for (Warmup warm : warmups.values()) warm.close();
        warmups.clear();
        HologramAssemblyLanding.worldClosed();
        view = null;
        received = duplicates = 0;
        prepareTiming.reset();
        world = next;
        projectionRevision++;
    }

    static double lift(double age, Motion motion) {
        double time = Math.min(1.4, Math.max(0, (age / (motion == Motion.CRUSH ? 8 : 28) + 1) * 1.4));
        return Math.round(16 * (1.4 - time) * (16 + 44 * (1.4 + time))) / 16.0;
    }

    static double remaining(double age, Motion motion) {
        if (motion == Motion.DROP) return 1;
        double u = Math.max(0, Math.min(1, (age + 1) / 3));
        return Math.pow(1 - u * u * (3 - 2 * u), 1.4);
    }

    static int fallbackPieces() {
        return INSTANCE.finishing.size();
    }

    static boolean rendering() {
        return INSTANCE.approach != null || !INSTANCE.groups.isEmpty()
            || !INSTANCE.holds.isEmpty()
            || !INSTANCE.finishing.isEmpty()
            || !INSTANCE.warmups.isEmpty();
    }

    @SubscribeEvent(priority = EventPriority.LOW)
    public void draw(RenderWorldLastEvent event) {
        if (world == null || world != Minecraft.getMinecraft().theWorld
            || !HologramAnimationConfig.enabled()
            || !rendering()) return;
        Minecraft client = Minecraft.getMinecraft();
        Entity eye = client.renderViewEntity;
        if (eye == null) return;
        float pt = event.partialTicks;
        double x = eye.lastTickPosX + (eye.posX - eye.lastTickPosX) * pt;
        double y = eye.lastTickPosY + (eye.posY - eye.lastTickPosY) * pt;
        double z = eye.lastTickPosZ + (eye.posZ - eye.lastTickPosZ) * pt;
        Frustrum frustum = new Frustrum();
        frustum.setPosition(x, y, z);
        double now = world.getTotalWorldTime() + pt;
        long deadline = System.nanoTime() + 4_000_000L;
        publishMask(world);
        Group sample = null, shock = null;
        int batches = 0, active = 0;
        try (MiaoVisonLiteRenderScope ignored = MiaoVisonLiteRenderScope.enter()) {
            client.entityRenderer.enableLightmap(pt);
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glEnable(GL11.GL_ALPHA_TEST);
            GL11.glAlphaFunc(GL11.GL_GREATER, .01f);
            GL11.glPushMatrix();
            try {
                drawApproach(now, client, x, y, z);
                prepare(holds.isEmpty() ? deadline : deadline - 1_500_000L, frustum);
                for (Hold h : holds.values()) h.draw(x, y, z, pt, deadline, frustum);
                for (Piece p : finishing) p.drawLanding(world, x, y, z, pt, deadline, frustum);
                for (Group g : groups.values()) {
                    if (g.warming) continue;
                    Frame f = g.header;
                    double age = g.flightAge(now);
                    int drawn = g.drawNative(age, x, y, z, pt, deadline, frustum);
                    if (now < f.startTick() || now >= f.endTick()) continue;
                    active++;
                    if (sample == null || Math.abs(age) < Math.abs(now - sample.header.contactTick())) {
                        sample = g;
                        batches = drawn;
                    }
                    if (age >= 0 && age < 8.8 && (shock == null || shock.header.contactTick() < f.contactTick()))
                        shock = g;
                }
            } finally {
                GL11.glPopMatrix();
            }
            for (Shape shape : shapes.values()) {
                shape.lastStandby = 0;
                if (shape.standby == null || shape.drops.isEmpty()) continue;
                shape.lastStandby = shape.standby.draw(shape.firstDrop, shape.drops, now, x, y, z);
            }
            for (Group g : groups.values()) {
                if (g.warming) continue;
                Frame f = g.header;
                if (now < f.startTick() || now >= f.endTick()) continue;
                double age = g.flightAge(now);
                g.fieldFaces = g.field.draw(age, lift(age, f.motion()), remaining(age, f.motion()), x, y, z, deadline);
            }
            boolean post = shock != null && HologramAssemblyPost.draw(
                (now - shock.header.contactTick()) * (shock.header.motion() == Motion.CRUSH ? 1.62 : 1) / 20,
                shock.cx() - x,
                shock.header.minY() - y,
                shock.cz() - z);
            if (sample != null) {
                Frame f = sample.header;
                double age = sample.flightAge(now);
                view = new View(
                    f.job(),
                    f.operation(),
                    f.motion(),
                    f.group(),
                    f.startTick(),
                    f.contactTick(),
                    f.endTick(),
                    age,
                    sample.parts.size(),
                    sample.cellCount,
                    batches,
                    lift(age, f.motion()),
                    remaining(age, f.motion()),
                    ++sequence,
                    active,
                    received,
                    post,
                    sample.fieldFaces,
                    sample.shape.lastStandby,
                    sample.field.wakeFaces(),
                    sample.field.floorFaces(),
                    sample.landedBatches,
                    sample.terrainReadyParts,
                    sample.field.casingFaces,
                    sample.field.receiverFaces,
                    sample.field.electrodes(),
                    sample.firstPartTick,
                    sample.partsSealedTick,
                    sample.nativeReadyTick,
                    sample.clockReceivedTick,
                    sample.readyParts(),
                    sample.maskReadyTick,
                    holds.size());
            }
        }
    }

    private final class Group {

        Frame header;
        final HologramAssemblyField field;
        final Shape shape;
        final Map<PartId, Piece> parts = new LinkedHashMap<>();
        final Long2ObjectOpenHashMap<Cell> materials = new Long2ObjectOpenHashMap<>();

        Cell material(int x, int y, int z) {
            return materials.get(pos(x, y, z));
        }

        SoundCue sound;
        long listeningSince;
        final long firstPartTick = world.getTotalWorldTime();
        long partsSealedTick = -1, nativeReadyTick = -1, clockReceivedTick = -1, maskReadyTick = -1;
        boolean warming;
        double advance;

        double flightAge(double now) {
            return HologramAssemblyApproach.reconnect(now - header.contactTick(), advance);
        }

        int readyParts() {
            int count = 0;
            for (Piece p : parts.values()) if (p.mesh.complete()) count++;
            return count;
        }

        int cellCount, fieldFaces, landedBatches, terrainReadyParts;
        boolean released;

        Group(Frame header, boolean preparing) {
            this.header = header;
            shape = shape(header.job());
            shape.network();
            warming = preparing;
            if (warming) warmups.computeIfAbsent(header.job(), unused -> new Warmup()).groups.add(this);
            else activate();
            field = new HologramAssemblyField(header, new HologramAssemblyField.Occupied() {

                public boolean at(int x, int y, int z) {
                    return occupied(header.job(), x, y, z);
                }

                public boolean terrainAt(int x, int y, int z) {
                    return terrainOccupied(x, y, z);
                }

                public boolean supports(int x, int y, int z) {
                    return y >= 0 && y < 256
                        && world.blockExists(x, y, z)
                        && !HologramAssemblyMask.hidden(x, y, z)
                        && world.isSideSolid(x, y, z, net.minecraftforge.common.util.ForgeDirection.UP);
                }
            }, shape.standby);
        }

        void activate() {
            listeningSince = world.getTotalWorldTime();
            if (header.motion() == Motion.DROP) shape.drop(header);
            var id = new GroupId(header.job(), header.group(), header.motion());
            sound = soundCues.computeIfAbsent(id, unused -> new SoundCue(header.endTick()));
        }

        double cx() {
            return ((double) header.minX() + header.maxX() + 1) / 2;
        }

        double cz() {
            return ((double) header.minZ() + header.maxZ() + 1) / 2;
        }

        long releaseTick() {
            return header.contactTick() + (header.motion() == Motion.CRUSH ? 2 : 0);
        }

        void sounds(long now) {
            long charge = header.contactTick() - HologramAssemblyAudio.chargeTicks(header.group());
            if (!sound.charged && now >= charge) {
                sound.charged = true;
                if (now < charge + 2 || listeningSince <= charge && now < header.contactTick())
                    HologramAssemblyAudio.charge(world, cx(), header.minY(), cz(), header.group());
            }
            if (!sound.impacted && now >= header.contactTick()) {
                sound.impacted = true;
                if (now < header.contactTick() + 2)
                    HologramAssemblyAudio.impact(world, cx(), header.minY(), cz(), header.group());
            }
        }

        int drawNative(double age, double x, double y, double z, float pt, long deadline, Frustrum frustum) {
            boolean drop = header.motion() == Motion.DROP;
            landedBatches = terrainReadyParts = 0;
            if (drop && age >= 0) {
                for (Piece p : parts.values()) {
                    if (p.landing != null) {
                        landedBatches += p.drawLanding(world, x, y, z, pt, deadline, frustum);
                        if (p.landing.pending() == 0) terrainReadyParts++;
                    } else if (p.covered && p.mesh.visible(frustum, 0)) {
                        p.mesh.prepare(deadline);
                        landedBatches += p.mesh.draw(x, y, z, pt);
                    }
                }
                return landedBatches;
            }
            if (!drop && age >= 2) return 0;
            // All queued withdrawals keep their original shell until their own pressure wave reaches them.
            if (drop && age < -28) {
                for (Piece p : parts.values()) p.mesh.prepare(deadline);
                return 0;
            }
            double amount = remaining(age, header.motion());
            if (amount <= 0) return 0;
            boolean clipped = !drop && amount < 1;
            double dy = drop ? lift(age, Motion.DROP) : 0;
            GL11.glPushMatrix();
            try {
                if (clipped) {
                    GL11.glPushAttrib(GL11.GL_TRANSFORM_BIT | GL11.GL_ENABLE_BIT);
                    double plane = header.minY() + (header.maxY() - header.minY() + 1) * amount;
                    clip.clear();
                    clip.put(0)
                        .put(-1)
                        .put(0)
                        .put(plane - y)
                        .flip();
                    GL11.glClipPlane(GL11.GL_CLIP_PLANE5, clip);
                    GL11.glEnable(GL11.GL_CLIP_PLANE5);
                }
                int count = 0;
                for (Piece p : parts.values()) {
                    p.mesh.prepare(deadline);
                    if (p.mesh.visible(frustum, dy)) count += p.mesh.draw(x, y - dy, z, pt);
                }
                return count;
            } finally {
                if (clipped) GL11.glPopAttrib();
                GL11.glPopMatrix();
            }
        }

        void members(Piece p, boolean next) {
            if (p.member == next) return;
            for (Cell c : p.cells) shape.change(c, next ? 1 : -1);
            p.member = next;
        }

        void close(boolean landed) {
            for (Piece p : parts.values()) {
                if (!landed || header.motion() != Motion.DROP) members(p, false);
                if (landed && p.landing != null && p.landing.pending() != 0) {
                    p.releaseBy = header.endTick() + 1200;
                    finishing.add(p);
                    nextRelease = Math.min(nextRelease, p.releaseBy);
                } else p.close();
            }
            if (header.motion() == Motion.DROP) shape.drops.remove(header);
            field.close();
            parts.clear();
        }
    }

    private void discardFinishedShapes() {
        if (shapes.isEmpty()) return;
        var active = new HashSet<UUID>();
        for (ChunkJob hold : holds.keySet()) active.add(hold.job);
        for (GroupId g : groups.keySet()) active.add(g.job);
        shapes.keySet()
            .retainAll(active);
    }

    private static long chunk(int x, int z) {
        return ((long) x << 32) | (z & 0xffffffffL);
    }

    private static final class OccupiedChunk {

        final Int2ObjectOpenHashMap<Cell> cells = new Int2ObjectOpenHashMap<>();
        final Int2IntOpenHashMap owners = new Int2IntOpenHashMap();
    }

    private final class Shape {

        final UUID job;
        final Long2ObjectOpenHashMap<OccupiedChunk> chunks = new Long2ObjectOpenHashMap<>();
        final List<Frame> drops = new ArrayList<>();
        HologramAssemblyField.Standby standby;
        Frame firstDrop;
        int lastStandby;

        Shape(UUID job) {
            this.job = job;
        }

        void drop(Frame frame) {
            drops.add(frame);
            if (firstDrop == null || firstDrop.startTick() > frame.startTick()) firstDrop = frame;
        }

        void network() {
            if (standby == null) standby = new HologramAssemblyField.Standby(
                (x, y, z) -> occupied(job, x, y, z),
                () -> () -> chunks.values()
                    .stream()
                    .flatMap(
                        c -> c.cells.values()
                            .stream())
                    .iterator());
        }

        void change(Cell c, int delta) {
            long key = chunk(c.x() >> 4, c.z() >> 4);
            OccupiedChunk part = chunks.computeIfAbsent(key, unused -> new OccupiedChunk());
            int at = chunkIndex(c);
            if (part.owners.addTo(at, delta) + delta == 0) {
                part.cells.remove(at);
                part.owners.remove(at);
                if (part.cells.isEmpty()) chunks.remove(key);
            } else if (delta > 0) part.cells.put(at, c);
        }

        boolean contains(int x, int y, int z) {
            OccupiedChunk part = chunks.get(chunk(x >> 4, z >> 4));
            return part != null && part.cells.containsKey(y << 8 | (z & 15) << 4 | (x & 15));
        }
    }

    private static final class Piece {

        final List<Cell> cells;
        HologramAssemblyMesh mesh;
        HologramAssemblyLanding landing;
        long releaseBy;
        boolean covered, member;
        final boolean oldSurface;

        Piece(List<Cell> cells, HologramAssemblyCasing casing, HologramBlockAccess.AssemblyCells neighbors,
            boolean oldSurface) {
            this.oldSurface = oldSurface;
            this.cells = cells;
            this.mesh = new HologramAssemblyMesh(cells, casing, neighbors, oldSurface);
        }

        void cover(boolean next) {
            if (covered == next) return;
            for (Cell c : cells) {
                int delta = next ? 1 : -1;
                HologramAssemblyAnimation.cover(c, delta);
                if (oldSurface) HologramAssemblyMask.oldSurface(c, delta);
            }
            covered = next;
        }

        void close() {
            cover(false);
            if (landing != null) landing.close();
            mesh.close();
        }

        int drawLanding(World world, double x, double y, double z, float pt, long deadline, Frustrum frustum) {
            int pending = landing.pending();
            if (pending == 0 || !mesh.visible(frustum, 0)) return 0;
            int sections = landing.drawable(world, cells, pending);
            if (sections == 0) return 0;
            mesh.prepare(deadline);
            return mesh.draw(x, y, z, pt, sections, landing);
        }
    }

    private static int chunkIndex(Cell c) {
        return c.y() << 8 | (c.z() & 15) << 4 | (c.x() & 15);
    }

    // A replay tombstone is not an animation. Wake on the earliest possible expiry, not on each quiet tick.
    static final class Claims<K> {

        final Map<K, Claim> byChunk = new HashMap<>();
        private long wake = Long.MAX_VALUE;

        Claim keep(K key, long deadline) {
            var claim = byChunk.computeIfAbsent(key, unused -> new Claim());
            claim.until = Math.max(claim.until, deadline);
            wake = Math.min(wake, claim.until);
            return claim;
        }

        int expire(long now) {
            if (now < wake) return 0;
            wake = Long.MAX_VALUE;
            int checked = byChunk.size();
            byChunk.values()
                .removeIf(claim -> {
                    if (claim.until <= now) return true;
                    wake = Math.min(wake, claim.until);
                    return false;
                });
            return checked;
        }

        void clear() {
            byChunk.clear();
            wake = Long.MAX_VALUE;
        }
    }

    private static final class Claim {

        final BitSet cells = new BitSet();
        long until;
    }

    private static final class SoundCue {

        final long until;
        boolean charged, impacted;

        SoundCue(long until) {
            this.until = until;
        }
    }

    private static final class Hold {

        final Shape shape;
        final Map<Long, Cell> cells = new LinkedHashMap<>();
        final HeldBand[] sections = new HeldBand[16];
        long last;

        Hold(Shape shape) {
            this.shape = shape;
        }

        void add(Cell c) {
            int section = c.y() >> 4;
            if (sections[section] == null) sections[section] = new HeldBand();
            sections[section].incoming.add(c);
        }

        void remove(Cell c) {
            HeldBand band = sections[c.y() >> 4];
            if (band != null) band.prune = true;
        }

        void invalidateMeshes() {
            for (HeldBand band : sections) if (band != null) band.close();
            for (Cell c : cells.values()) if (c.blockId() != 0) add(c);
        }

        void draw(double x, double y, double z, float pt, long deadline, Frustrum frustum) {
            for (HeldBand band : sections) if (band != null) band.draw(cells, x, y, z, pt, deadline, frustum);
        }

        void close() {
            for (Cell c : cells.values()) {
                cover(c, -1);
                if (c.blockId() != 0) HologramAssemblyMask.oldSurface(c, -1);
                shape.change(c, -1);
            }
            cells.clear();
            for (HeldBand band : sections) if (band != null) band.close();
        }
    }

    private static final class HeldPage {

        final List<Cell> cells;
        final HologramAssemblyMesh mesh;

        HeldPage(List<Cell> cells) {
            this.cells = cells;
            mesh = new HologramAssemblyMesh(cells);
        }
    }

    /** Append paid before-images without evicting a visible old shell. Merge resident batches in spare render time. */
    private static final class HeldBand {

        final List<HeldPage> pages = new ArrayList<>();
        List<Cell> incoming = new ArrayList<>();
        HeldPage merge;
        int merging;
        boolean prune;

        void draw(Map<Long, Cell> retained, double x, double y, double z, float pt, long deadline, Frustrum frustum) {
            if (prune) {
                if (merge != null) merge.mesh.close();
                merge = null;
                incoming.removeIf(c -> !retained.containsKey(pos(c)));
                var iter = pages.listIterator();
                while (iter.hasNext()) {
                    HeldPage old = iter.next();
                    if (!old.cells.removeIf(c -> !retained.containsKey(pos(c)))) continue;
                    old.mesh.close();
                    if (old.cells.isEmpty()) iter.remove();
                    else iter.set(new HeldPage(old.cells));
                }
                prune = false;
            }
            if (!incoming.isEmpty()) {
                pages.add(new HeldPage(incoming));
                incoming = new ArrayList<>();
            }
            boolean ready = true;
            for (HeldPage p : pages) {
                if (!p.mesh.visible(frustum, 0)) continue;
                p.mesh.prepare(deadline);
                p.mesh.draw(x, y, z, pt);
                ready &= p.mesh.complete();
            }
            if (!ready || System.nanoTime() >= deadline) return;
            if (merge == null && pages.size() > 8) {
                List<Cell> snapshot = new ArrayList<>();
                for (HeldPage p : pages) snapshot.addAll(p.cells);
                merge = new HeldPage(snapshot);
                merging = pages.size();
            }
            if (merge == null || !merge.mesh.visible(frustum, 0)) return;
            merge.mesh.prepare(deadline);
            if (!merge.mesh.complete()) return;
            var old = pages.subList(0, merging);
            for (HeldPage p : old) p.mesh.close();
            old.clear();
            pages.add(0, merge);
            merge = null;
        }

        void close() {
            if (merge != null) merge.mesh.close();
            merge = null;
            for (HeldPage p : pages) p.mesh.close();
            pages.clear();
            incoming.clear();
            prune = false;
        }
    }
}
