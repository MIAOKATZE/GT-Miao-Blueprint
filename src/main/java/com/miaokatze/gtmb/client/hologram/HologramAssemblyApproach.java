// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.client.Minecraft;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

import com.miaokatze.gtmb.hologram.HologramAssemblyWire;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Bounds;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Cell;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Frame;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Motion;
import com.miaokatze.gtmb.hologram.HologramAssemblyWire.Operation;
import com.miaokatze.gtmb.hologram.HologramPlacementTiming;
import com.miaokatze.miaokatzecore.client.miaovisonlite.MiaoVisonLiteRenderScope;

/** One reversible operator-only prefix. Borrows preview commands, never a world cell, mask, clock or payment. */
final class HologramAssemblyApproach implements AutoCloseable {

    final UUID job;
    final Operation operation;
    private final UUID request;
    private final long sequence, placementToken;
    private final HologramClientStockNative.Context owner;
    private final WeakReference<HologramState> preview;
    private final MiaoVisonLiteRenderer.WorldTransform position;
    private final HologramNativeMesh.Flight flight;
    private final long started = System.nanoTime();
    private long withdrawing;
    private double progress;
    private boolean drawn;
    private final HologramAssemblyField field;

    HologramAssemblyApproach(UUID request, long sequence, Operation operation, HologramClientStockNative.Context owner,
        HologramState state, MiaoVisonLiteRenderer.WorldTransform position, HologramNativeMesh.Flight flight) {
        this.owner = owner;
        this.request = request;
        this.sequence = sequence;
        this.operation = operation;
        this.position = position;
        this.flight = flight;
        preview = new WeakReference<>(state);
        // Siblings and manual repeat reuse the mesh, not the previous construction animation.
        placementToken = operation == Operation.BLUEPRINT ? HologramLocalPlacement.INSTANCE.flightToken(state) : 0;
        job = HologramAssemblyWire.visualJob(
            Minecraft.getMinecraft().thePlayer.getUniqueID(),
            request,
            sequence,
            owner.dimension(),
            operation);
        // The hull starts 108 blocks above the ground. Drive its existing traction field at the target too.
        // The first resident section can be far behind the operator. Probe only the authorized index at the anchor.
        List<Cell> outline = new ArrayList<>(12);
        var geometry = new HologramRenderGeometry(state);
        HologramRenderGeometry.Visitor collect = (ordinal, x, y, z, cell) -> {
            if (cell.anchor || cell.excluded
                || cell.missingBlock
                || cell.sourceMissing
                || cell.completed()
                || "removed".equals(cell.status)
                || "satisfied".equals(cell.status)) return;
            Block block = cell.block(false);
            if (block == null || Block.getIdFromBlock(block) <= 0) return;
            int[] at = position.pose == null ? new int[] { x, y, z }
                : position.pose.apply(x - position.pivot[0], y - position.pivot[1], z - position.pivot[2]);
            outline.add(
                new Cell(
                    at[0] + position.x,
                    at[1] + position.y,
                    at[2] + position.z,
                    Block.getIdFromBlock(block),
                    cell.wantMeta,
                    0,
                    -1,
                    -1,
                    -1));
        };
        int cx = state.data.getInteger("x"), cy = state.data.getInteger("y"), cz = state.data.getInteger("z");
        for (int radius = 1; radius <= 2 && outline.size() < 12; radius++)
            for (int i = 0; i < 75 && outline.size() < 12; i++) {
                int x = cx + i % 5 - 2, y = cy + i / 25, z = cz + i / 5 % 5 - 2;
                int distance = Math.max(Math.abs(x - cx), Math.abs(z - cz));
                if (radius == 1 ? distance > 1 : distance != 2) continue;
                var cell = geometry.at(x, y, z);
                if (cell != null) collect.cell(-1, x, y, z, cell);
            }
        if (outline.isEmpty()) geometry.visit(flight.firstSection(), 0, 12, collect);
        field = outline(job, owner.dimension(), operation, outline);
    }

    static HologramAssemblyField outline(UUID job, int dimension, Operation op, List<Cell> cells) {
        if (cells.isEmpty()) return null;
        Cell a = cells.get(0);
        int x0 = a.x(), x1 = x0, y0 = a.y(), y1 = y0, z0 = a.z(), z1 = z0;
        for (var c : cells) {
            x0 = Math.min(x0, c.x());
            x1 = Math.max(x1, c.x());
            y0 = Math.min(y0, c.y());
            y1 = Math.max(y1, c.y());
            z0 = Math.min(z0, c.z());
            z1 = Math.max(z1, c.z());
        }
        var bounds = new Bounds(x0, y0, z0, x1, y1, z1);
        var local = new Frame(
            job,
            dimension,
            op,
            0,
            1,
            Motion.DROP,
            0,
            28,
            84,
            bounds,
            bounds,
            x0 >> 4,
            z0 >> 4,
            0,
            cells);
        HologramAssemblyField.Occupied empty = (x, y, z) -> false;
        var field = new HologramAssemblyField(local, empty, new HologramAssemblyField.Standby(empty, () -> cells));
        field.add(cells);
        return field;
    }

    boolean owns(HologramState state) {
        return state != null && state == preview.get()
            && (operation != Operation.BLUEPRINT
                || placementToken != 0 && placementToken == HologramLocalPlacement.INSTANCE.flightToken(state));
    }

    boolean matches(UUID id, long generation) {
        return request.equals(id) && sequence == generation;
    }

    boolean current(Minecraft client, long now) {
        if (!owner.same(HologramClientStockNative.context(client))) return false;
        if (now - started > HologramClientStockNative.RESULT_NANOS) withdraw(now);
        return withdrawing == 0 || now - withdrawing < 250_000_000L;
    }

    void withdraw(long now) {
        if (withdrawing == 0) withdrawing = now;
    }

    // Fly at normal speed immediately. Ease out strictly above the ground when the reply stalls.
    static double prefix(long elapsed) {
        double ticks = Math.max(0, elapsed) / 50_000_000.0;
        return ticks <= 20 ? ticks : 24 - 16 / (ticks - 16);
    }

    // A small job can already be in flight on the server. Blend from the last preview position
    // using only the remaining time, never replay the launch or preempt authoritative contact.
    static double reconnect(double age, double advanced, double handoffAge) {
        if (age >= 0 || age < handoffAge || handoffAge >= 0 || advanced <= 0) return age;
        return age * Math.min(1, (28 - Math.min(24, advanced)) / -handoffAge);
    }

    double advance() {
        return drawn && withdrawing == 0 ? progress : 0;
    }

    void mark(String phase) {
        HologramPlacementTiming
            .clientPhase(operation == Operation.BLUEPRINT ? "blueprint" : "structure", request, phase);
    }

    void draw(double x, double y, double z, long now) {
        double fade = withdrawing == 0 ? 1 : Math.max(0, 1 - (now - withdrawing) / 250_000_000.);
        if (withdrawing == 0) progress = prefix(now - started);
        double dy = HologramAssemblyAnimation.lift(-28 + progress * fade, Motion.DROP);
        try (MiaoVisonLiteRenderScope ignored = MiaoVisonLiteRenderScope.enter()) {
            GL11.glMatrixMode(GL11.GL_MODELVIEW);
            GL11.glTranslated(position.x - x, position.y + dy - y, position.z - z);
            if (position.pose != null) HologramLocalPlacement.rotateGl(position.pose, position.pivot);
            GL11.glDisable(GL11.GL_LIGHTING);
            GL11.glEnable(GL11.GL_ALPHA_TEST);
            GL11.glAlphaFunc(GL11.GL_GREATER, .01f);
            GL11.glEnable(GL11.GL_DEPTH_TEST);
            GL11.glDepthMask(false);
            GL11.glEnable(GL11.GL_BLEND);
            GL14.glBlendColor(1, 1, 1, (float) (.62 * fade));
            GL11.glBlendFunc(0x8003, 0x8004);
            if (flight.draw() > 0 && !drawn && dy < 108.625) {
                drawn = true;
                mark("moving_preview_submitted");
            }
        }
        // Start the existing ground pickup already charged: the hull starts outside a level camera.
        // This only biases the reversible field. Never change the hull, contact clock or the handoff pose.
        if (field != null) field.draw(-28 + (7.0 + progress * (17.0 / 24)) * fade, dy, 1, x, y, z);
    }

    @Override
    public void close() {
        flight.close();
    }
}
