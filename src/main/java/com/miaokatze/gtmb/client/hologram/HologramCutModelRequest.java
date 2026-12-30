// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.UUID;

import net.minecraft.nbt.NBTTagCompound;

import com.miaokatze.gtmb.client.hologram.HologramCutClient.ClipBounds;
import com.miaokatze.gtmb.hologram.HologramCutProtocol;

/** One selected model and its in-flight read for the current clipboard proof. */
final class HologramCutModelRequest {

    static final long REPLY_TIMEOUT_NS = 30_000_000_000L;
    private static final long BUSY_RETRY_NS = 300_000_000L;

    private ClipBounds selected;
    private UUID capability;
    private String pending;
    private HologramCutModel model;
    private long sentAt, retryAt;
    private boolean retried, timedOut;

    NBTTagCompound select(ClipBounds row, UUID proof, long now) {
        if (row == null || proof == null) {
            clear();
            return null;
        }
        if (matches(row, proof)) return null;
        clear();
        selected = row;
        capability = proof;
        return request(now);
    }

    private NBTTagCompound request(long now) {
        sentAt = now;
        timedOut = false;
        pending = UUID.randomUUID()
            .toString();
        NBTTagCompound packet = new NBTTagCompound();
        packet.setString("action", "previewModel");
        packet.setString("requestId", pending);
        packet.setString("id", selected.id);
        packet.setLong("entrySequence", selected.sequence);
        HologramCutProtocol.writeBoundsProof(packet, capability);
        return packet;
    }

    String selectedId() {
        return selected == null ? "" : selected.id;
    }

    HologramCutModel model(String id) {
        return selected != null && selected.id.equals(id) ? model : null;
    }

    void retain(ClipBounds row, UUID proof) {
        if (!matches(row, proof)) clear();
    }

    void retry(String id) {
        if (model == null && selectedId().equals(id)) clear();
    }

    boolean reject(NBTTagCompound reply, long now) {
        expire(now);
        if (reply.getBoolean("success") || !pending(reply)) return false;
        pending = null;
        if (!retried && "preview_busy".equals(reply.getString("code"))) {
            retried = true;
            retryAt = now + BUSY_RETRY_NS;
        }
        return true;
    }

    boolean retryDue(long now) {
        return retryAt != 0 && now - retryAt >= 0;
    }

    NBTTagCompound retryBusy(ClipBounds row, UUID proof, long now) {
        if (row == null || !retryDue(now)) return null;
        retryAt = 0;
        return matches(row, proof) ? request(now) : null;
    }

    void receive(NBTTagCompound reply, ClipBounds row, UUID proof, long now) {
        expire(now);
        if (!pending(reply) || !matches(row, proof)) return;
        if (!selected.id.equals(reply.getString("id")) || selected.sequence != reply.getLong("entrySequence")
            || selected.sx != reply.getInteger("sizeX")
            || selected.sy != reply.getInteger("sizeY")
            || selected.sz != reply.getInteger("sizeZ")) return;
        pending = null;
        model = HologramCutModel.decode(reply);
    }

    void expire(long now) {
        if (pending == null || now - sentAt < REPLY_TIMEOUT_NS) return;
        pending = null;
        timedOut = true;
    }

    boolean timedOut(String id) {
        return timedOut && selectedId().equals(id);
    }

    void clear() {
        selected = null;
        capability = null;
        pending = null;
        model = null;
        retryAt = 0;
        retried = false;
        timedOut = false;
    }

    private boolean pending(NBTTagCompound reply) {
        return pending != null && pending.equals(reply.getString("requestId"));
    }

    private boolean matches(ClipBounds row, UUID proof) {
        return selected != null && selected.sameEntry(row) && capability.equals(proof);
    }
}
