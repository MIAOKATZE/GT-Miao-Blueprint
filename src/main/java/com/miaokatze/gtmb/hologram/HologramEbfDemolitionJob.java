// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.LongHashMap;
import net.minecraft.world.WorldServer;

import com.miaokatze.gtmb.hologram.HologramConstructionJobs.Target;
import com.miaokatze.gtmb.hologram.HologramEbfDemolition.Member;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;

import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.common.tileentities.machines.multi.MTEElectricBlastFurnace;

/** Executes an authenticated list of original EBF members through the shared native harvest scheduler. */
final class HologramEbfDemolitionJob implements HologramConstructionJobs.Source {

    private final HologramStockNativeEntry.Submission submission;
    private final HologramSession session;
    private final WorldServer world;
    private final LongHashMap chunks;
    private final BaseMetaTileEntity controller;
    private final MTEElectricBlastFurnace machine;
    private final Member anchor;
    private final List<Member> members;
    private final int destination;
    private final HologramMaterials.Context recovery;
    private final long started = System.nanoTime();
    private int next;
    private Target selected;
    private Member member;
    private boolean removedAny;

    HologramEbfDemolitionJob(HologramStockNativeEntry.Submission submission, HologramSession session,
        HologramNativeProjectionJob.PreparedTarget target) throws IOException {
        this.submission = submission;
        this.session = session;
        world = (WorldServer) submission.endpoint.world;
        chunks = HologramEbfDemolition.loadedIndex(world);
        controller = target.controller();
        machine = (MTEElectricBlastFurnace) controller.getMetaTileEntity();
        members = target.demolition()
            .members();
        anchor = members.get(members.size() - 1);
        destination = submission.intent.projection()
            .destination();
        recovery = HologramDemolition.recoveryContext(submission.endpoint.player, session.slot, destination);
    }

    @Override
    public HologramSession session() {
        return session;
    }

    @Override
    public Operation operation() {
        return Operation.DEMOLISH;
    }

    @Override
    public boolean wholeMachineDemolition() {
        return true;
    }

    @Override
    public int destination() {
        return destination;
    }

    @Override
    public HologramMaterials.Context recoveryContext() {
        return recovery;
    }

    @Override
    public long startedAt() {
        return started;
    }

    @Override
    public long total() {
        return members.size();
    }

    @Override
    public boolean current() {
        return controllerCurrent() && (removedAny || machine.mMachine);
    }

    private boolean controllerCurrent() {
        int facing = submission.intent.facing();
        return submission.current() && anchor.chunkCurrent(world, chunks)
            && anchor.originalInChunk()
            && machine.getExtendedFacing()
                .ordinal() == facing
            && HologramNativeProjectionJob.controllerAccessAllowed(submission.endpoint.player, controller, machine)
            && machine.getExtendedFacing()
                .ordinal() == facing
            && anchor.chunkCurrent(world, chunks)
            && anchor.originalInChunk()
            && submission.current();
    }

    @Override
    public boolean removalCurrent(Target cell) {
        if (selected != cell || !submission.current() || !member.chunkCurrent(world, chunks)) return false;
        // Native harvest may begin after removedByPlayer has emptied this cell. Its own identity fence still
        // accepts only the original source or the air left by that successful transition.
        if (cell.controller && member.emptyInChunk()) return true;
        return controllerCurrent();
    }

    @Override
    public boolean prepare(long deadline) {
        return true;
    }

    @Override
    public boolean exhausted() {
        return next == members.size();
    }

    @Override
    public Target next(long deadline) {
        member = members.get(next++);
        selected = new Target(member.x(), member.y(), member.z(), null, true, member.controller());
        return selected;
    }

    @Override
    public void before(Target cell) throws IOException {
        if (selected != cell || !member.chunkCurrent(world, chunks) || !member.originalInChunk())
            throw new IOException("高炉有部件已变化，拆除已停止。");
    }

    @Override
    public boolean permitsRemoval(Target cell, Block block, int meta, TileEntity tile) {
        return selected == cell && member.block() == block
            && member.metadata() == meta
            && member.tile() == tile
            && member.chunkCurrent(world, chunks)
            && member.originalInChunk();
    }

    @Override
    public void removed(Target cell) {
        removedAny = true;
    }

    @Override
    public void finished(HologramConstructionJobs.Job job) {}
}
