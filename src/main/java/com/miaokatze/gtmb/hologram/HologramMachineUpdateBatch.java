// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.hologram;

import java.util.IdentityHashMap;
import java.util.Map;

import net.minecraft.world.World;

import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;

import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** Native updates are suppressed per slice and published from the owning job's terminal boundary. */
public final class HologramMachineUpdateBatch implements AutoCloseable {

    private static final ThreadLocal<HologramMachineUpdateBatch> CURRENT = new ThreadLocal<>();
    private static final ThreadLocal<Drain> DRAIN = new ThreadLocal<>();
    static long requestedSeeds, coalescedSeeds;
    private final HologramMachineUpdateBatch previous;
    private final Updates updates;
    private final boolean enabled, temporary;
    private boolean closed;

    static final class Updates {

        private final Map<World, LongOpenHashSet> seeds = new IdentityHashMap<>();
        private boolean finishing;

        HologramMachineUpdateBatch open() {
            return new HologramMachineUpdateBatch(this, false);
        }

        void changed(World world, int x, int y, int z) {
            if (!HologramGtMachineUpdates.isEnabled()) return;
            var scope = CURRENT.get();
            if (scope != null && !scope.enabled) return;
            var recorded = seeds.get(world);
            // Native block callbacks already requested the real coordinate, including any external updates.
            if (recorded != null && recorded.contains(CoordinatePacker.pack(x, y, z))) return;
            if (machineBlock(world, x, y, z)) add(world, x, y, z);
        }

        void removed(World world, int x, int y, int z, boolean wasMachine) {
            if (!wasMachine || !HologramGtMachineUpdates.isEnabled()) return;
            var scope = CURRENT.get();
            if (scope != null && !scope.enabled) return;
            var recorded = seeds.get(world);
            if (recorded != null && recorded.contains(CoordinatePacker.pack(x, y, z))) return;
            add(world, x, y, z);
            for (var side : net.minecraftforge.common.util.ForgeDirection.VALID_DIRECTIONS) {
                int nx = x + side.offsetX, ny = y + side.offsetY, nz = z + side.offsetZ;
                if (machineBlock(world, nx, ny, nz)) add(world, nx, ny, nz);
            }
        }

        private void add(World world, int x, int y, int z) {
            requestedSeeds++;
            if (!seeds.computeIfAbsent(world, ignored -> new LongOpenHashSet())
                .add(CoordinatePacker.pack(x, y, z))) coalescedSeeds++;
        }

        void finish() {
            finishing = true;
            if (CURRENT.get() == null) flush();
        }

        private void flush() {
            if (!HologramGtMachineUpdates.isEnabled() || !HologramGtMachineUpdates.isCurrentThreadEnabled()) return;
            for (var entry : seeds.entrySet()) {
                var positions = entry.getValue()
                    .iterator();
                while (positions.hasNext()) {
                    long p = positions.nextLong();
                    int x = CoordinatePacker.unpackX(p), y = CoordinatePacker.unpackY(p),
                        z = CoordinatePacker.unpackZ(p);
                    if (entry.getKey()
                        .blockExists(x, y, z)) HologramGtMachineUpdates.setMachineUpdateValues(entry.getKey(), x, y, z);
                }
            }
            seeds.clear();
        }
    }

    static boolean machineBlock(World world, int x, int y, int z) {
        return world.blockExists(x, y, z)
            && (world.getTileEntity(x, y, z) instanceof gregtech.api.interfaces.tileentity.IGregTechTileEntity
                || gregtech.api.GregTechAPI.isMachineBlock(world.getBlock(x, y, z), world.getBlockMetadata(x, y, z)));
    }

    private HologramMachineUpdateBatch(Updates updates, boolean temporary) {
        previous = CURRENT.get();
        this.updates = previous == null ? updates : previous.updates;
        this.temporary = temporary && previous == null;
        enabled = previous == null ? HologramGtMachineUpdates.isCurrentThreadEnabled() : previous.enabled;
        CURRENT.set(this);
        if (DRAIN.get() == null) HologramGtMachineUpdates.setCurrentThreadEnabled(false);
    }

    static HologramMachineUpdateBatch open() {
        return new HologramMachineUpdateBatch(new Updates(), true);
    }

    public static boolean suppressDuplicate(World world, int x, int y, int z) {
        var scope = CURRENT.get();
        if (scope == null || DRAIN.get() != null) return false;
        if (scope.enabled && HologramGtMachineUpdates.isEnabled()) scope.updates.add(world, x, y, z);
        return true;
    }

    public static Drain pauseForDrain() {
        return new Drain();
    }

    public static final class Drain implements AutoCloseable {

        private final Drain previous = DRAIN.get();
        private final boolean enabled = HologramGtMachineUpdates.isCurrentThreadEnabled();
        private boolean closed;

        private Drain() {
            DRAIN.set(this);
            var scope = CURRENT.get();
            if (scope != null && scope.enabled) {
                HologramGtMachineUpdates.setCurrentThreadEnabled(true);
                scope.updates.flush();
            }
        }

        public void close() {
            if (closed) return;
            closed = true;
            HologramGtMachineUpdates.setCurrentThreadEnabled(enabled);
            if (previous == null) DRAIN.remove();
            else DRAIN.set(previous);
        }
    }

    public void close() {
        if (closed) return;
        if (CURRENT.get() != this) throw new IllegalStateException("Machine update scopes must close in order");
        closed = true;
        if (previous == null) {
            CURRENT.remove();
            HologramGtMachineUpdates.setCurrentThreadEnabled(enabled);
            if (temporary || updates.finishing) updates.flush();
        } else CURRENT.set(previous);
    }
}
