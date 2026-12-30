// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.init.Blocks;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.LongHashMap;
import net.minecraft.world.WorldServer;
import net.minecraft.world.chunk.Chunk;

import com.github.bsideup.jabel.Desugar;
import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;

import gregtech.api.interfaces.IHeatingCoil;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.common.data.GTCoilTracker;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

/** Execution proof for the specific original positions changed by one prepared replacement. */
final class HologramNativeReplacementPlan {

    static final String EXPIRED = "替换清单已失效，请重新预览。";

    enum Action {
        ADD,
        REMOVE,
        REPLACE,
        TURN,
        RETAIN
    }

    @Desugar
    record Difference(int sourceCells, int targetCells, int removed, int added, int changed) {

        NBTTagCompound tag() {
            var result = new NBTTagCompound();
            result.setInteger("sourceCells", sourceCells);
            result.setInteger("targetCells", targetCells);
            result.setInteger("removed", removed);
            result.setInteger("added", added);
            result.setInteger("changed", changed);
            return result;
        }
    }

    /** Built only by PREPARE. Coordinates stay tied to the loaded chunks that supplied the originals. */
    static final class GuardSet {

        private final Long2ObjectOpenHashMap<HologramFormedMember> originals = new Long2ObjectOpenHashMap<>();
        private final Long2ObjectOpenHashMap<Action> actions = new Long2ObjectOpenHashMap<>();
        private final Map<Chunk, List<HologramFormedMember>> outside = new IdentityHashMap<>();

        void add(HologramFormedMember member, Action action, boolean outsideSource) {
            long key = key(member.x(), member.y(), member.z());
            if (originals.putIfAbsent(key, member) != null)
                throw new IllegalArgumentException("A replacement guard already owns this coordinate");
            if (action != Action.RETAIN) actions.put(key, action);
            if (outsideSource) outside.computeIfAbsent(member.chunk(), chunk -> new ArrayList<>())
                .add(member);
        }

        int size() {
            return originals.size();
        }
    }

    private final HologramFormedStructure.Layout layout;
    private final HologramFormedMember controller;
    private final WorldServer world;
    private final LongHashMap chunks;
    private final GuardSet guards;
    private final HologramEbfCoilReplacement coilGuard;
    private final Difference difference;
    private final NBTTagCompound settings;
    private final long formationRevision;
    private final boolean topologyChange;
    private final long preparedTick = HologramWorkBudget.serverTickSerial();

    HologramNativeReplacementPlan(HologramFormedStructure.Layout layout, HologramFormedMember controller,
        WorldServer world, LongHashMap chunks, GuardSet guards, HologramEbfCoilReplacement coilGuard,
        Difference difference, NBTTagCompound settings, long formationRevision, boolean topologyChange) {
        this.layout = layout;
        this.controller = controller;
        this.world = world;
        this.chunks = chunks;
        this.guards = guards;
        this.coilGuard = coilGuard;
        this.difference = difference;
        this.settings = (NBTTagCompound) settings.copy();
        this.formationRevision = formationRevision;
        this.topologyChange = topologyChange;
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
        layout.requireDefinition((MTEEnhancedMultiBlockBase<?>) controller.metaTile());
        if (coilGuard != null) {
            coilGuard.requireIntact();
            coilGuard.requireUnshared();
        }
        requireOutsideOccupancies();
    }

    void requireOutsideOccupancies() throws IOException {
        for (var group : guards.outside.values()) {
            var first = group.get(0);
            if (!first.chunkCurrent(world, chunks)) throw at(
                first,
                HologramFormedMember.unloaded()
                    .getMessage());
            for (var member : group) if (!sameOccupancy(member)) throw at(member, "目标位置已变化，请重新预览。");
        }
    }

    void requireIdleCoil(HologramFormedMember member) throws IOException {
        if (!(member.block() instanceof IHeatingCoil)) return;
        var tracker = GTCoilTracker.getTracker(world);
        if (tracker != null && tracker.activeBlocks.get(CoordinatePacker.pack(member.x(), member.y(), member.z())) > 0)
            throw new IOException("线圈还在运行，停机后再换件。");
    }

    Iterable<HologramFormedMember> originals() {
        return guards.originals.values();
    }

    void requireSmallPlanCurrent() throws IOException {
        if (guards.size() <= HologramStockNativeWire.MAX_EXPLICIT_CHOICES)
            for (var original : originals()) requireOccupancy(original);
    }

    void requireGuard(HologramFormedMember member, EntityPlayerMP actor) throws IOException {
        if (member == null || original(member.x(), member.y(), member.z()) != member) throw new IOException(EXPIRED);
        requireOccupancy(member);
        if (action(member.x(), member.y(), member.z()) != Action.RETAIN && !member.accessAllowed(actor))
            throw at(member, "该部件已锁定，请让部件主人解锁。");
    }

    private void requireOccupancy(HologramFormedMember member) throws IOException {
        if (!member.chunkCurrent(world, chunks)) throw at(
            member,
            HologramFormedMember.unloaded()
                .getMessage());
        if (!sameOccupancy(member)) throw at(member, "目标位置已变化，请重新预览。");
    }

    private static boolean sameOccupancy(HologramFormedMember member) {
        return member.block() == Blocks.air && member.tile() == null ? member.emptyInChunk() : member.originalInChunk();
    }

    static IOException at(HologramFormedMember member, String reason) {
        return at(member.x(), member.y(), member.z(), reason);
    }

    static IOException at(int x, int y, int z, String reason) {
        return new IOException(reason + " (" + x + ", " + y + ", " + z + ")");
    }

    boolean controllerCurrent() {
        return current(controller);
    }

    HologramFormedMember original(int x, int y, int z) {
        return guards.originals.get(key(x, y, z));
    }

    Action action(int x, int y, int z) {
        long key = key(x, y, z);
        var action = guards.actions.get(key);
        return action != null || !guards.originals.containsKey(key) ? action : Action.RETAIN;
    }

    boolean current(HologramFormedMember member) {
        return member != null && member.chunkCurrent(world, chunks) && sameOccupancy(member);
    }

    boolean needsMaterial(int x, int y, int z) {
        var action = action(x, y, z);
        return action == Action.ADD || action == Action.REPLACE;
    }

    boolean topologyChange() {
        return topologyChange;
    }

    int guardCount() {
        return 1 + guards.size();
    }

    long formationRevision() {
        return formationRevision;
    }

    NBTTagCompound difference() {
        return difference.tag();
    }

    NBTTagCompound settings() {
        return (NBTTagCompound) settings.copy();
    }

    private static long key(int x, int y, int z) {
        return CoordinatePacker.pack(x, y, z);
    }
}
