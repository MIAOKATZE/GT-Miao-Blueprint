// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Directory reads never lock editing. Unknown write outcomes are resolved by a read, never replayed. */
final class HologramCutRequests {

    static final long READ_TIMEOUT_NS = 15000000000L, WRITE_TIMEOUT_NS = 60000000000L;
    private final Map<String, Request> requests = new LinkedHashMap<>();
    private long activityGeneration;
    private boolean held;

    boolean observeStorageContext(boolean holding) {
        boolean entered = holding && !held;
        held = holding;
        return entered;
    }

    static final class Request {

        final String id, action, target;
        final long sentAt, activityGeneration;
        boolean expired;

        Request(String id, String action, String target, long sentAt, long activityGeneration) {
            this.id = id;
            this.action = action;
            this.target = target;
            this.sentAt = sentAt;
            this.activityGeneration = activityGeneration;
        }

        boolean writesWorld() {
            return "cut".equals(action) || "paste".equals(action) || "undo".equals(action) || "demolish".equals(action);
        }
    }

    void begin(String id, String action, String target, long now) {
        requests.entrySet()
            .removeIf(
                entry -> entry.getValue().expired && !entry.getValue()
                    .writesWorld());
        requests.put(id, new Request(id, action, target, now, activityGeneration));
    }

    /** Retire only local preview work; authoritative writes and directory reconciliation remain owned. */
    void exitActivity() {
        activityGeneration++;
        requests.entrySet()
            .removeIf(entry -> "preview".equals(entry.getValue().action));
    }

    boolean currentActivity(Request request) {
        return request.activityGeneration == activityGeneration;
    }

    Request acknowledge(String id) {
        return requests.remove(id);
    }

    boolean active(String action) {
        for (Request request : requests.values()) if (!request.expired && action.equals(request.action)) return true;
        return false;
    }

    boolean busy() {
        for (Request request : requests.values())
            if (request.writesWorld() || !request.expired && !"list".equals(request.action)) return true;
        return false;
    }

    boolean writing() {
        for (Request request : requests.values()) if (request.writesWorld()) return true;
        return false;
    }

    /** An expired operation still owns writes, but must leave its manual verification control reachable. */
    boolean writingInFlight() {
        for (Request request : requests.values()) if (!request.expired && request.writesWorld()) return true;
        return false;
    }

    Request current(boolean includeDirectory) {
        Request directory = null;
        for (Request request : requests.values()) {
            if (request.expired) continue;
            if (!"list".equals(request.action)) return request;
            if (includeDirectory || !request.target.isEmpty()) directory = request;
        }
        return directory;
    }

    List<Request> expire(long now) {
        List<Request> expired = new ArrayList<>();
        for (Request request : requests.values()) {
            long timeout = request.writesWorld() ? WRITE_TIMEOUT_NS : READ_TIMEOUT_NS;
            if (!request.expired && now - request.sentAt >= timeout) {
                request.expired = true;
                expired.add(request);
            }
        }
        return expired;
    }

    Request reconcile(String id) {
        Request request = requests.get(id);
        if (request == null || !request.writesWorld() || !request.expired) return null;
        requests.remove(id);
        return request;
    }

    String unresolvedWrite() {
        for (Request request : requests.values()) if (request.writesWorld() && request.expired) return request.id;
        return "";
    }

    String unresolvedDemolition() {
        for (Request request : requests.values())
            if ("demolish".equals(request.action) && request.expired) return request.id;
        return "";
    }

    void clear() {
        requests.clear();
        activityGeneration++;
        held = false;
    }
}
