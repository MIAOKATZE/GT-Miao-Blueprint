// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.nbt.NBTTagCompound;

import com.miaokatze.gtmb.hologram.HologramWorldFlow;

/** Keeps an already opened review on screen; this presentation state never authorizes construction. */
final class HologramPlacementReviewContext {

    private String session = "";
    private long nonce;

    /** A terminal execution owns only the screen still displaying that exact server request. */
    static boolean cancelledExecutionView(NBTTagCompound terminal, HologramState foreground) {
        if (foreground == null || !terminal.getBoolean("cancelled")) return false;
        String request = terminal.getString("executionRequestId");
        return !request.isEmpty() && !foreground.session.isEmpty()
            && foreground.session.equals(terminal.getString("session"))
            && foreground.session.equals(terminal.getString("generation"))
            && request.equals(foreground.data.getString("executionRequestId"));
    }

    static boolean returnToWorld(NBTTagCompound state) {
        // Terminal jobs keep their placement flags for results; they no longer own world-preview navigation.
        return state.getBoolean("virtual") && state.getBoolean("virtualPlacement")
            && !state.getBoolean("open")
            && HologramWorldFlow.stage(false, true, true, state.getBoolean("virtualLocked"), state.getInteger("job"))
                != HologramWorldFlow.Stage.WORKSPACE;
    }

    /** A legacy server quote may be viewed in ISO; this does not make a retired lock command legal. */
    static boolean isoWorldQuote(NBTTagCompound state) {
        return "placementReview".equals(state.getString("openPurpose")) && state.getBoolean("open")
            && state.getBoolean("virtual")
            && state.getBoolean("virtualPlacement")
            && state.getBoolean("virtualLocked")
            && state.getBoolean("blueprintAwaitingConfirmation")
            && state.getLong("placementReviewNonce") > 0
            && isoWorldStillLocked(state);
    }

    static boolean isoWorldStillLocked(NBTTagCompound state) {
        return !state.getBoolean("cancelled") && HologramWorldFlow.stage(
            false,
            state.getBoolean("virtual"),
            state.getBoolean("virtualPlacement"),
            state.getBoolean("virtualLocked"),
            state.getInteger("job")) == HologramWorldFlow.Stage.LOCKED;
    }

    void accept(String session, long nonce, boolean open, boolean lockedPlacement, boolean awaitingConfirmation) {
        if (!open || !lockedPlacement || !awaitingConfirmation || nonce <= 0 || session.isEmpty()) return;
        this.session = session;
        this.nonce = nonce;
    }

    boolean retain(String session, long nonce, boolean lockedPlacement, boolean moving) {
        return this.nonce > 0 && this.session.equals(session) && nonce >= this.nonce && lockedPlacement && !moving;
    }
}
