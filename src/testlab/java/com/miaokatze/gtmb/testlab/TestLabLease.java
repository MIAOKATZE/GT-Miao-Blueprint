// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.Set;

import net.minecraft.world.ChunkCoordIntPair;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.common.ForgeChunkManager;

import com.miaokatze.gtmb.main.GTMiaoBlueprint;
import com.miaokatze.gtmb.util.ProbeChunkTickets;
import com.miaokatze.miaokatzecore.testlab.LabWorldPolicy;
import com.miaokatze.miaokatzecore.testlab.runtime.ChunkTicketGuard;

/** Own transient tickets only via Core ChunkTicketGuard. Never deletes region files or touches other dimensions. */
public final class TestLabLease {

    /** Keep the original private world instance alive through a round trip to another dimension. */
    public static Runnable pinReturn(WorldServer world, int x, int z) {
        if (!LabWorldPolicy.owns(world)) throw new IllegalStateException("Foreign return world");
        ProbeChunkTickets.ensureRegistered();
        ChunkTicketGuard<WorldServer, ForgeChunkManager.Ticket> ticket = new ChunkTicketGuard<>(
            createForgeBridge(null, System.getProperty("miaotest.host.runId")),
            1,
            "gtmb");
        ticket.ensureAnchor(world, x >> 4, z >> 4);
        return () -> {
            ticket.releaseAll();
            if (ticket.activeTicketCount() != 0) throw new IllegalStateException("Leaked return ticket");
        };
    }

    private final ChunkTicketGuard<WorldServer, ForgeChunkManager.Ticket> guard;
    private final Set<ChunkCoordIntPair> chunks = new LinkedHashSet<>();
    private final WorldServer world;
    private final int maxChunks;

    TestLabLease(WorldServer world, TestLabConfig config, TestLabOwnership ownership, String run) {
        this(world, config, ownership, run, config.maxChunks);
    }

    TestLabLease(WorldServer world, TestLabConfig config, final TestLabOwnership ownership, final String run,
        int maxChunks) {
        this.world = world;
        this.maxChunks = maxChunks;
        this.guard = new ChunkTicketGuard<WorldServer, ForgeChunkManager.Ticket>(
            createForgeBridge(ownership, run),
            Integer.MAX_VALUE,
            "gtmb");
    }

    static ChunkTicketGuard.ChunkBridge<WorldServer, ForgeChunkManager.Ticket> createForgeBridge(
        final TestLabOwnership ownership, final String run) {
        return new ChunkTicketGuard.ChunkBridge<WorldServer, ForgeChunkManager.Ticket>() {

            @Override
            public ForgeChunkManager.Ticket requestTicket(WorldServer target) {
                if (target == null) return null;
                ForgeChunkManager.Ticket ticket = ForgeChunkManager
                    .requestTicket(GTMiaoBlueprint.instance, target, ForgeChunkManager.Type.NORMAL);
                if (ticket != null && ticket.getModData() != null) {
                    ticket.getModData()
                        .setBoolean("gtmbTestLab", true);
                    ticket.getModData()
                        .setString("miaoOwner", "gtmb");
                    if (ownership != null && ownership.owner != null) {
                        ticket.getModData()
                            .setString("labOwner", ownership.owner.toString());
                    }
                    if (run != null) {
                        ticket.getModData()
                            .setString("run", run);
                    }
                }
                return ticket;
            }

            @Override
            public void releaseTicket(ForgeChunkManager.Ticket ticket) {
                if (ticket != null) ForgeChunkManager.releaseTicket(ticket);
            }

            @Override
            public int maxChunkDepth(ForgeChunkManager.Ticket ticket) {
                return ticket == null ? 0 : ticket.getMaxChunkListDepth();
            }

            @Override
            public void forceChunk(ForgeChunkManager.Ticket ticket, ChunkCoordIntPair chunk) {
                ForgeChunkManager.forceChunk(ticket, chunk);
            }

            @Override
            public void unforceChunk(ForgeChunkManager.Ticket ticket, ChunkCoordIntPair chunk) {
                ForgeChunkManager.unforceChunk(ticket, chunk);
            }

            @Override
            public Chunk loadChunk(WorldServer target, int chunkX, int chunkZ) {
                if (target == null || target.theChunkProviderServer == null) return null;
                return target.theChunkProviderServer.loadChunk(chunkX, chunkZ);
            }
        };
    }

    void acquire(TestLabZone... zones) throws IOException {
        release();
        Set<ChunkCoordIntPair> requested = new LinkedHashSet<>();
        for (TestLabZone zone : zones) {
            for (int x = zone.x >> 4; x <= (zone.x + zone.sizeX - 1) >> 4; x++) {
                for (int z = zone.z >> 4; z <= (zone.z + zone.sizeZ - 1) >> 4; z++) {
                    requested.add(new ChunkCoordIntPair(x, z));
                    if (requested.size() > maxChunks) throw new IOException("Lab chunk lease budget exceeded");
                }
            }
        }
        try {
            for (ChunkCoordIntPair point : requested) {
                guard.loadAndVerifyChunk(world, point.chunkXPos, point.chunkZPos);
            }
            guard.forceChunks(world, requested);
            chunks.addAll(requested);
        } catch (RuntimeException failure) {
            release();
            throw new IOException("Lab chunk lease failed: " + failure.getMessage(), failure);
        }
    }

    int size() {
        return Math.max(chunks.size(), guard.forcedChunkCount());
    }

    int activeTicketCount() {
        return guard.activeTicketCount();
    }

    boolean covers(int x, int z, int sx, int sz) {
        for (int cx = x >> 4; cx <= (x + sx - 1) >> 4; cx++) for (int cz = z >> 4; cz <= (z + sz - 1) >> 4; cz++)
            if (!chunks.contains(new ChunkCoordIntPair(cx, cz))) return false;
        return true;
    }

    void onWorldUnload(boolean isRemote, boolean serverRunning) {
        guard.onWorldUnload(isRemote, serverRunning);
        if (!isRemote) {
            chunks.clear();
        }
    }

    void release() {
        guard.releaseAll();
        if (!guard.isServerShuttingDown()) {
            for (ChunkCoordIntPair chunk : chunks)
                world.theChunkProviderServer.unloadChunksIfNotNearSpawn(chunk.chunkXPos, chunk.chunkZPos);
        }
        chunks.clear();
    }
}
