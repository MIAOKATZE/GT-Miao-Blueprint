// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

/** Joins the selection receipt and its complete baseline in either delivery order. Client thread only. */
final class HologramControllerPickerPublication {

    private final long request;
    private String acceptedSession = "", stagedSession = "";
    private Runnable staged;
    private boolean discarded;

    HologramControllerPickerPublication(long request) {
        this.request = request;
    }

    boolean hold(long id, String session, boolean complete, Runnable install) {
        if (discarded || id != request || !complete || session.isEmpty()) return true;
        if (acknowledged()) return !acceptedSession.equals(session);
        staged = install;
        stagedSession = session;
        return true;
    }

    void accepted(String session) {
        if (discarded || session.isEmpty() || acknowledged()) return;
        acceptedSession = session;
        Runnable install = staged;
        staged = null;
        if (install != null && stagedSession.equals(session)) install.run();
    }

    boolean acknowledged() {
        return !acceptedSession.isEmpty();
    }

    boolean matches(long id, String session) {
        return !discarded && id == request && acknowledged() && acceptedSession.equals(session);
    }

    void discard() {
        discarded = true;
        staged = null;
        acceptedSession = stagedSession = "";
    }
}
