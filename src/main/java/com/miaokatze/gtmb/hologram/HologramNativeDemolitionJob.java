// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.LongHashMap;
import net.minecraft.world.WorldServer;

import com.miaokatze.gtmb.hologram.HologramConstructionJobs.Target;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;

import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;

/** Executes the original members of a formed machine through the shared native harvest scheduler. */
final class HologramNativeDemolitionJob implements HologramConstructionJobs.Source {

    private final HologramStockNativeEntry.Submission submission;
    private final HologramSession session;
    private final WorldServer world;
    private final LongHashMap chunks;
    private final BaseMetaTileEntity controller;
    private final MTEEnhancedMultiBlockBase<?> machine;
    private final HologramFormedMember anchor;
    private final HologramNativeDemolitionPlan plan;
    private final List<HologramFormedMember> members;
    private final int destination;
    private final HologramMaterials.Context recovery;
    private final long started = System.nanoTime();
    private int next, validation;
    private Target selected;
    private HologramFormedMember member;
    private boolean removedAny;

    HologramNativeDemolitionJob(HologramStockNativeEntry.Submission submission, HologramSession session,
        HologramNativeProjectionJob.PreparedTarget target) throws IOException {
        this.submission = submission;
        this.session = session;
        world = (WorldServer) submission.endpoint.world;
        chunks = HologramFormedMember.loadedIndex(world);
        controller = target.controller();
        machine = (MTEEnhancedMultiBlockBase<?>) controller.getMetaTileEntity();
        plan = target.demolition();
        members = plan.members();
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
        return controllerCurrent() && (removedAny || plan.formationCurrent(machine));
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
    public boolean prepare(long deadline) throws IOException {
        while (validation < members.size() && System.nanoTime() < deadline) {
            var original = members.get(validation++);
            HologramNativeDemolitionPlan.requireOriginal(original, world, chunks);
            original.requireAccess(submission.endpoint.player);
        }
        return validation == members.size();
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
        if (!removedAny) plan.requireFirstWrite(machine);
        if (selected != cell || !member.chunkCurrent(world, chunks) || !member.originalInChunk())
            throw new IOException("机器有部件已变化，拆除已停止。");
        member.requireAccess(submission.endpoint.player);
    }

    @Override
    public boolean permitsRemoval(Target cell, Block block, int meta, TileEntity tile) {
        return selected == cell && member.block() == block
            && member.metadata() == meta
            && member.tile() == tile
            && member.chunkCurrent(world, chunks)
            && member.originalInChunk()
            && member.accessAllowed(submission.endpoint.player);
    }

    @Override
    public void removed(Target cell) {
        removedAny = true;
    }

    @Override
    public void finished(HologramConstructionJobs.Job job) {}
}
