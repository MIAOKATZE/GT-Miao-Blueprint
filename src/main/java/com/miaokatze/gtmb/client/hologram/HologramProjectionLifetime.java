// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

/** Terminal receipts start one monotonic deadline; repeated snapshots never extend it. */
final class HologramProjectionLifetime {

    static final long RETENTION_NANOS = 15_000_000_000L;
    static final long SNAPSHOT_TTL_NANOS = 300_000_000_000L;
    private String session = "";
    private long deadline;

    /** An open workstation owns its session; the idle world-preview TTL is not an editor lease. */
    static boolean retireSnapshot(String session, String workspaceSession, boolean contextValid, long age,
        boolean backgroundBusy) {
        return !contextValid || age > SNAPSHOT_TTL_NANOS && !backgroundBusy && !session.equals(workspaceSession);
    }

    void observe(HologramState state) {
        if (state != null) visible(state.session, state.data.getInteger("job"), System.nanoTime());
    }

    boolean visible(String id, int job, long now, boolean activeSelection) {
        return activeSelection || visible(id, job, now);
    }

    boolean visible(String id, int job, long now) {
        if (!session.equals(id)) {
            session = id;
            deadline = 0;
        }
        if (job == 4) return false;
        if (job != 3 && job != 5) {
            deadline = 0;
            return true;
        }
        if (deadline == 0) deadline = now + RETENTION_NANOS;
        return now < deadline;
    }
}
