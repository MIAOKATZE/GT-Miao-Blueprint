// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.nbt.NBTTagCompound;

/** Local visual intent only. The server snapshot remains the sole placement authority. */
final class HologramPendingPositionLock {

    private final HologramUiTicket ticket = new HologramUiTicket();
    private String session = "", issuedSession = "";
    private long revision = -1, issuedSequence = -1;
    private String dismissedSession = "";
    private long cancelTicket = -1;
    private boolean dismissedArea;
    private int x, y, z;

    boolean begin(NBTTagCompound state, int[] anchor, long watermark, NBTTagCompound request) {
        if (pending(state) || dismissed(state)) return false;
        String nextSession = state.getString("session");
        if (!issuedSession.equals(nextSession)) issuedSequence = -1;
        issuedSession = session = nextSession;
        revision = state.getLong("planRevision");
        issuedSequence = Math.max(Math.max(issuedSequence, watermark), state.getLong("uiSequence")) + 1;
        ticket.begin(session, issuedSequence);
        x = anchor[0];
        y = anchor[1];
        z = anchor[2];
        request.setString("action", "confirmVirtualPosition");
        request.setString("session", session);
        request.setLong("planRevision", revision);
        request.setLong("uiSequence", issuedSequence);
        request.setInteger("x", x);
        request.setInteger("y", y);
        request.setInteger("z", z);
        request.setInteger("side", state.getInteger("side"));
        return true;
    }

    boolean pending(NBTTagCompound state) {
        return ticket.sequence() >= 0 && state != null
            && session.equals(state.getString("session"))
            && revision == state.getLong("planRevision");
    }

    int[] anchor() {
        return new int[] { x, y, z };
    }

    void snapshot(NBTTagCompound state) {
        // A later lock ACK (even with a higher UI watermark) still belongs to the abandoned view.
        if (!dismissedSession.isEmpty() && (!dismissedSession.equals(state.getString("session"))
            || !state.getBoolean(dismissedArea ? "areaSelecting" : "virtualPlacement")
            || state.getBoolean("cancelled"))) {
            dismissedSession = "";
            cancelTicket = -1;
        }
        if (ticket.sequence() < 0) return;
        if (!pending(state) || !state.getBoolean("virtual")
            || !state.getBoolean("virtualPlacement")
            || state.getBoolean("cancelled")) clear();
        else if (!"PREPARE".equals(state.getString("phase")))
            ticket.acknowledge(state.getString("session"), state.getLong("uiSequence"));
    }

    boolean rejected(NBTTagCompound event) {
        if (event.hasKey("uiSequence", 4) && cancelTicket >= 0
            && dismissedSession.equals(event.getString("session"))
            && cancelTicket == event.getLong("uiSequence")) {
            // Refusing a wire request cannot restore an already closed local view.
            cancelTicket = -1;
            return true;
        }
        return event.hasKey("uiSequence", 4)
            && ticket.rejectExact(event.getString("session"), event.getLong("uiSequence"));
    }

    void cancel(NBTTagCompound request) {
        dismissedArea = "cancelAreaSelection".equals(request.getString("action"));
        dismissedSession = request.getString("session");
        if (dismissedSession.isEmpty()) dismissedSession = session;
        cancelTicket = ticket.sequence();
        if (!dismissedArea && cancelTicket >= 0 && dismissedSession.equals(session)) {
            request.setLong("positionLockSequence", ticket.sequence());
            request.setLong("uiSequence", ticket.sequence());
        }
        ticket.clear();
        session = "";
        revision = -1;
    }

    boolean dismissed(NBTTagCompound state) {
        return !dismissedSession.isEmpty() && state != null && dismissedSession.equals(state.getString("session"));
    }

    void clear() {
        dismissedSession = "";
        cancelTicket = -1;
        ticket.clear();
        session = "";
        revision = -1;
        // Keep the watermark: a rejected request must not share an identity with its retry.
    }
}
