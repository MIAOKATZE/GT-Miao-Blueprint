// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;

import net.minecraft.util.LongHashMap;
import net.minecraft.world.WorldServer;

import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;

import gregtech.api.interfaces.IHeatingCoil;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.common.data.GTCoilTracker;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** Execution proof for the specific original positions changed by one prepared replacement. */
final class HologramNativeReplacementPlan {

    static final String EXPIRED = "替换清单已失效，请重新预览。";

    private final HologramFormedStructure.Layout layout;
    private final HologramFormedMember controller;
    private final WorldServer world;
    private final LongHashMap chunks;
    private final Long2ObjectOpenHashMap<HologramFormedMember> originals;
    private final LongOpenHashSet facingOnly;
    private final HologramEbfCoilReplacement coilGuard;
    private final long preparedTick = HologramWorkBudget.serverTickSerial();

    HologramNativeReplacementPlan(HologramFormedStructure.Layout layout, HologramFormedMember controller,
        WorldServer world, LongHashMap chunks, Long2ObjectOpenHashMap<HologramFormedMember> originals,
        LongOpenHashSet facingOnly, HologramEbfCoilReplacement coilGuard) {
        this.layout = layout;
        this.controller = controller;
        this.world = world;
        this.chunks = chunks;
        this.originals = originals;
        this.facingOnly = facingOnly;
        this.coilGuard = coilGuard;
    }

    boolean expired() {
        return HologramWorkBudget.serverTickSerial() - preparedTick
            >= HologramNativeDemolitionPlan.PREVIEW_LIFETIME_TICKS;
    }

    boolean formationCurrent(MTEEnhancedMultiBlockBase<?> machine) {
        try {
            var base = machine.getBaseMetaTileEntity();
            return base != null && machine.getMaxProgresstime() <= 0
                && !base.isActive()
                && layout.current(machine)
                && (coilGuard == null || coilGuard.formationMatches());
        } catch (IOException | RuntimeException | LinkageError changed) {
            return false;
        }
    }

    void requireFirstWrite() throws IOException {
        if (coilGuard != null) {
            coilGuard.requireIntact();
            coilGuard.requireUnshared();
        }
    }

    void requireIdleCoil(HologramFormedMember member) throws IOException {
        if (!(member.block() instanceof IHeatingCoil)) return;
        var tracker = GTCoilTracker.getTracker(world);
        if (tracker != null && tracker.activeBlocks.get(CoordinatePacker.pack(member.x(), member.y(), member.z())) > 0)
            throw new IOException("线圈还在运行，停机后再换件。");
    }

    Iterable<HologramFormedMember> originals() {
        return originals.values();
    }

    void requireSmallPlanCurrent() throws IOException {
        if (originals.size() <= HologramStockNativeWire.MAX_EXPLICIT_CHOICES) for (var original : originals.values())
            HologramNativeDemolitionPlan.requireOriginal(original, world, chunks);
    }

    boolean controllerCurrent() {
        return current(controller);
    }

    HologramFormedMember original(int x, int y, int z) {
        return originals.get(CoordinatePacker.pack(x, y, z));
    }

    boolean current(HologramFormedMember member) {
        return member != null && member.chunkCurrent(world, chunks) && member.originalInChunk();
    }

    boolean needsMaterial(int x, int y, int z) {
        return !facingOnly.contains(CoordinatePacker.pack(x, y, z));
    }
}
