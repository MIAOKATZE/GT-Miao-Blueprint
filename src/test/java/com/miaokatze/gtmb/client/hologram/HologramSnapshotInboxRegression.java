// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.hologram.HologramRuntimeMetrics;
import com.miaokatze.gtmb.testutil.SimpleAssert;

/** Actual worker scheduling with controlled gates; no client world, registries or graphics context. */
public final class HologramSnapshotInboxRegression {

    private HologramSnapshotInboxRegression() {}

    public static void run() {
        fifoAndBackpressure();
        epochCancellation();
        failedDecodeRetainsOrder();
        errorDecodeRetiresWorker();
        closeDuringDecode();
        explicitRootCloseFence();
        controllerOpening();
        loadTiming();
    }

    private static void controllerOpening() {
        HologramControllerOpenIntent opening = new HologramControllerOpenIntent();
        HologramState waiting = HologramScreen.controllerWaitingState(0, 1, 64, 2);
        SimpleAssert.eq(
            HologramEditorWorkspaces.Mode.PROJECTION,
            HologramEditorWorkspaces.domain(waiting),
            "first frame belongs to the normal projection workspace");
        SimpleAssert.that(
            waiting.data.getBoolean("snapshotPending") && !waiting.completeBaseline()
                && waiting.session.isEmpty()
                && waiting.cells.isEmpty(),
            "local waiting state cannot supply a session or edit authority");
        long first = opening.begin(0, 1, 64, 2);
        SimpleAssert.that(opening.accepts(first), "first click can take its workspace");
        opening.dismiss(first);
        SimpleAssert.that(!opening.accepts(first), "Esc before the first reply retires the opening");
        SimpleAssert.that(!opening.acceptsLegacy(0, 1, 64, 2), "Esc also fences an untagged legacy controller reply");
        long second = opening.begin(0, 2, 64, 2);
        SimpleAssert.that(
            !opening.acceptsLegacy(0, 1, 64, 2) && opening.acceptsLegacy(0, 2, 64, 2),
            "only the current legacy target may open");
        opening.dismiss(first);
        SimpleAssert.that(
            !opening.accepts(first) && opening.accepts(second),
            "late reply or dismissal for A cannot replace B, including a fresh click on the same controller");
        NBTTagCompound reply = new NBTTagCompound();
        reply.setString("session", "controller-session");
        reply.setBoolean("open", true);
        reply.setString("openPurpose", "controllerStructure");
        reply.setInteger("x", 2);
        reply.setInteger("y", 64);
        reply.setInteger("z", 2);
        reply.setLong("controllerOpenId", first);
        SimpleAssert.that(!opening.answers(reply, second), "an earlier ID cannot open the same controller");
        reply.setLong("controllerOpenId", second);
        reply.setInteger("dimension", 0);
        reply.setBoolean("target", true);
        reply.setBoolean("workspaceUiOnly", true);
        reply.setBoolean("areaSelectionOnly", true);
        SimpleAssert.that(
            opening.answers(reply, second) && !opening.completedAnswer(reply, second),
            "the matching modern workspace shell requests its full reply but cannot release a local operation");
        NBTTagCompound full = (NBTTagCompound) reply.copy();
        full.removeTag("areaSelectionOnly");
        full.removeTag("workspaceUiOnly");
        full.setTag("cells", new NBTTagList());
        SimpleAssert
            .that(opening.completedAnswer(full, second), "the same ID and live controller can install a full reply");
        full.setInteger("x", 1);
        SimpleAssert.that(!opening.answers(full, second), "the new ID cannot open the previous controller's geometry");
        full.setInteger("x", 2);
        full.setInteger("dimension", -1);
        SimpleAssert.that(!opening.answers(full, second), "the new ID cannot open a controller in another dimension");
        full.setInteger("dimension", 0);
        full.setBoolean("virtual", true);
        SimpleAssert
            .that(!opening.answers(full, second), "a virtual position cannot satisfy a live controller opening");

        reply.setInteger("x", 1);
        reply.setString("openPurpose", "");
        reply.setBoolean("discardConfirmationRequired", true);
        NBTTagCompound proposal = new NBTTagCompound();
        proposal.setString("op", "openController");
        proposal.setString("session", reply.getString("session"));
        proposal.setString("sourceSwitchNonce", "pending-discard");
        proposal.setInteger("x", 2);
        proposal.setInteger("y", 64);
        proposal.setInteger("z", 2);
        reply.setTag("discardTargetAction", proposal);
        SimpleAssert.that(
            opening.sourceSwitchRequired(reply, second) && !opening.answers(reply, second),
            "an old-source discard proposal is presentable but cannot complete the new opening");
        proposal.setInteger("z", 3);
        SimpleAssert
            .that(!opening.sourceSwitchRequired(reply, second), "another pending switch cannot interrupt this opening");

        reply.removeTag("controllerOpenId");
        reply.setInteger("x", 2);
        reply.setString("openPurpose", "controllerStructure");
        reply.removeTag("areaSelectionOnly");
        reply.removeTag("workspaceUiOnly");
        SimpleAssert.that(opening.answers(reply, second), "an older server can reply for the exact clicked target");
        opening.expectLegacyBaseline(reply);
        reply.setBoolean("open", false);
        reply.setString("openPurpose", "");
        reply.setTag("cells", new NBTTagList());
        SimpleAssert.that(opening.answers(reply, second), "a matching legacy resync can supply the complete baseline");
        opening.dismiss(second);
        SimpleAssert
            .that(opening.hidesLegacyBaseline(reply), "Esc also fences a legacy resync which carries no open flag");
    }

    private static void loadTiming() {
        boolean enabled = HologramRuntimeMetrics.isEnabled();
        HologramRuntimeMetrics.setEnabled(true);
        HologramRuntimeMetrics.reset();
        try (HologramSnapshotInbox<NBTTagCompound> inbox = new HologramSnapshotInbox<>(1, 4, bytes -> {
            NBTTagCompound value = new NBTTagCompound();
            value.setString("session", "decoded-session");
            value.setLong("planRevision", 4);
            value.setLong("uiSequence", 5);
            return value;
        })) {
            inbox.offer(new byte[] { 1 }, 42);
            SimpleAssert.eq(
                "decoded-session",
                inbox.awaitNext().value.getString("session"),
                "timing does not alter FIFO decode publication");
            NBTTagList rows = HologramRuntimeMetrics.snapshot()
                .getTagList("loadStages", 10);
            SimpleAssert.eq(3, rows.tagCount(), "one decode records queue, begin and completion once");
            SimpleAssert.eq(
                "CLIENT_DECODE_QUEUED",
                rows.getCompoundTagAt(0)
                    .getString("stage"),
                "client queue wait has an independent marker");
            SimpleAssert.eq(
                "CLIENT_DECODE_BEGIN",
                rows.getCompoundTagAt(1)
                    .getString("stage"),
                "client execution begins on the real worker");
            NBTTagCompound end = rows.getCompoundTagAt(2);
            SimpleAssert.eq("CLIENT_DECODE_END", end.getString("stage"), "worker marks completion before publication");
            SimpleAssert.eq(42L, end.getLong("transportSequence"), "decoded identity binds to its incoming transport");
            SimpleAssert.eq(
                "decoded-session",
                end.getString("session"),
                "session identity is resolved from the decoded metadata only");
        } finally {
            HologramRuntimeMetrics.setEnabled(false);
            HologramRuntimeMetrics.reset();
            HologramRuntimeMetrics.setEnabled(enabled);
        }
    }

    private static void fifoAndBackpressure() {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicReference<Thread> decodingThread = new AtomicReference<>();
        try (HologramSnapshotInbox<String> inbox = new HologramSnapshotInbox<>(2, 4, bytes -> {
            decodingThread.set(Thread.currentThread());
            entered.countDown();
            waitFor(release);
            return "PREPARE";
        })) {
            SimpleAssert.that(inbox.offer(new byte[3], 7), "first snapshot admitted");
            waitFor(entered);
            SimpleAssert.that(decodingThread.get() != Thread.currentThread(), "pure decode leaves client thread");
            SimpleAssert.that(!inbox.offer(new byte[2]), "active bytes count toward compressed budget");
            SimpleAssert.that(inbox.offerValue("ACK"), "inline ACK admitted behind compressed PREPARE");
            SimpleAssert.that(!inbox.offerValue("next"), "decoded and undecoded entries share a bounded capacity");
            SimpleAssert.that(inbox.poll() == null, "ready ACK never overtakes blocked PREPARE");
            release.countDown();
            HologramSnapshotInbox.Result<String> decoded = inbox.awaitNext();
            SimpleAssert.eq("PREPARE", decoded.value, "PREPARE publishes first");
            SimpleAssert.eq(7L, decoded.transportSequence, "decode completion retains its exact transport owner");
            HologramSnapshotInbox.Result<String> inline = inbox.poll();
            SimpleAssert.eq("ACK", inline.value, "ACK is retained and publishes second");
            SimpleAssert.eq(-1L, inline.transportSequence, "inline ACK cannot complete an unrelated transport");
            SimpleAssert.that(inbox.offerValue("next"), "consumption relieves backpressure for retry");
            SimpleAssert.eq("next", inbox.poll().value, "rejected input can be retried without loss");
            boolean rejected = false;
            try {
                inbox.offer(new byte[5]);
            } catch (IllegalArgumentException expected) {
                rejected = true;
            }
            SimpleAssert.that(rejected, "single oversized snapshot rejected before decode");
        } finally {
            release.countDown();
        }
    }

    private static void epochCancellation() {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        try (HologramSnapshotInbox<String> inbox = new HologramSnapshotInbox<>(2, 4, bytes -> {
            if (bytes[0] == 1) {
                entered.countDown();
                waitFor(release);
                return "old-world";
            }
            return "new-world";
        })) {
            SimpleAssert.that(inbox.offer(new byte[] { 1, 0, 0 }), "old-world snapshot admitted");
            waitFor(entered);
            SimpleAssert.that(inbox.offerValue("old queued ACK"), "old ACK queued");
            inbox.clear();
            SimpleAssert.that(!inbox.offer(new byte[2]), "cancelled active decode still reserves physical bytes");
            SimpleAssert.that(inbox.offer(new byte[] { 2 }), "new epoch fits beside cancelled active work");
            SimpleAssert.that(!inbox.offerValue("excess"), "stale active work still counts toward capacity");
            release.countDown();
            SimpleAssert.eq("new-world", inbox.awaitNext().value, "old result and queued old ACK cannot cross epoch");
            SimpleAssert.that(inbox.poll() == null, "old result never reappears");
            SimpleAssert.that(inbox.offer(new byte[4]), "cancelled reservation released after decode exits");
            SimpleAssert.eq("new-world", inbox.awaitNext().value, "worker continues after cancellation");
        } finally {
            release.countDown();
        }
    }

    private static void failedDecodeRetainsOrder() {
        try (HologramSnapshotInbox<String> inbox = new HologramSnapshotInbox<>(
            2,
            4,
            bytes -> { throw new IOException("malformed compressed snapshot"); })) {
            SimpleAssert.that(inbox.offer(new byte[] { 1 }), "malformed snapshot admitted for validation");
            SimpleAssert.that(inbox.offerValue("ACK"), "ACK queued after malformed snapshot");
            String preview = "previous complete preview";
            HologramSnapshotInbox.Result<String> failed = inbox.awaitNext();
            if (failed.failure == null) preview = failed.value;
            SimpleAssert.that(failed.failure instanceof IOException, "failure reported to client caller");
            SimpleAssert.eq("previous complete preview", preview, "failed decode leaves installed preview intact");
            SimpleAssert.eq("ACK", inbox.poll().value, "failure never drops the later ACK");
            inbox.offerValue("cancelled session");
            inbox.offerValue("new session");
            SimpleAssert.eq("cancelled session", inbox.poll().value, "cancellation arrives in FIFO order");
            SimpleAssert.eq("new session", inbox.poll().value, "later session survives an ordinary cancelled message");
        }
    }

    private static void waitFor(CountDownLatch gate) {
        try {
            if (!gate.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("snapshot worker gate timed out");
        } catch (InterruptedException e) {
            Thread.currentThread()
                .interrupt();
            throw new IllegalStateException(e);
        }
    }

    private static void errorDecodeRetiresWorker() {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicReference<Thread> failedWorker = new AtomicReference<>(), recoveredWorker = new AtomicReference<>();
        try (HologramSnapshotInbox<String> inbox = new HologramSnapshotInbox<>(2, 4, bytes -> {
            if (bytes[0] == 1) {
                failedWorker.set(Thread.currentThread());
                entered.countDown();
                waitFor(release);
                throw new AssertionError("decoder fixture error");
            }
            recoveredWorker.set(Thread.currentThread());
            return "reconnected";
        })) {
            inbox.offer(new byte[] { 1, 0, 0 });
            waitFor(entered);
            inbox.offerValue("ordered ACK");
            release.countDown();
            HologramSnapshotInbox.Result<String> failure = inbox.awaitNext();
            SimpleAssert.that(failure.failure instanceof AssertionError, "Error is a visible terminal decode result");
            SimpleAssert.eq("ordered ACK", inbox.poll().value, "Error does not swallow the following ACK");
            SimpleAssert.that(inbox.idle(), "failed active entry and its byte reservation are released");
            SimpleAssert.that(inbox.offer(new byte[] { 2, 0, 0, 0 }), "full byte budget is usable after Error");
            SimpleAssert.eq("reconnected", inbox.awaitNext().value, "fresh decode proceeds after Error");
            SimpleAssert.that(failedWorker.get() != recoveredWorker.get(), "Error retires its actual worker thread");
        } finally {
            release.countDown();
        }

        CountDownLatch oldEntered = new CountDownLatch(1), oldRelease = new CountDownLatch(1);
        try (HologramSnapshotInbox<String> inbox = new HologramSnapshotInbox<>(2, 4, bytes -> {
            if (bytes[0] == 1) {
                oldEntered.countDown();
                waitFor(oldRelease);
                throw new LinkageError("old world failed after clear");
            }
            return "new connection";
        })) {
            inbox.offer(new byte[] { 1, 0, 0 });
            waitFor(oldEntered);
            inbox.clear();
            SimpleAssert.that(!inbox.offer(new byte[2]), "old epoch retains its physical bytes until finally");
            inbox.offer(new byte[] { 2 });
            oldRelease.countDown();
            SimpleAssert.eq("new connection", inbox.awaitNext().value, "old Error cannot leak into new epoch");
            SimpleAssert.that(inbox.idle(), "old Error and new publication leave no stranded reservation");
        } finally {
            oldRelease.countDown();
        }
    }

    private static void closeDuringDecode() {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicReference<Thread> worker = new AtomicReference<>();
        HologramSnapshotInbox<String> inbox = new HologramSnapshotInbox<>(1, 4, bytes -> {
            worker.set(Thread.currentThread());
            entered.countDown();
            waitFor(release);
            return "closed world";
        });
        try {
            inbox.offer(new byte[4]);
            waitFor(entered);
            inbox.close();
            SimpleAssert.that(!inbox.idle(), "closing never pretends an active decode has freed its physical bytes");
            release.countDown();
            try {
                worker.get()
                    .join(5000);
            } catch (InterruptedException failure) {
                Thread.currentThread()
                    .interrupt();
                throw new AssertionError(failure);
            }
            SimpleAssert.that(
                !worker.get()
                    .isAlive() && inbox.idle(),
                "close retires worker and reservation in finally");
            SimpleAssert.that(inbox.poll() == null, "closed epoch never publishes its delayed result");
        } finally {
            release.countDown();
            inbox.close();
        }
    }

    private static void explicitRootCloseFence() {
        HologramRootCloseFence fence = new HologramRootCloseFence();
        SimpleAssert
            .that(!fence.suppress("session", 7, true, false), "child return and resize have no explicit close fence");
        fence.close("session", 8);
        SimpleAssert
            .that(fence.suppress("session", 7, true, false), "ordinary queued open cannot undo explicit root exit");
        SimpleAssert
            .that(fence.suppress("session", 7, false, false), "older closed snapshot cannot acknowledge a newer exit");
        SimpleAssert.that(fence.suppress("session", 8, true, false), "same-sequence queued open is still suppressed");
        SimpleAssert.that(
            fence.suppress("session", 9, false, true),
            "import progress cannot acknowledge close while still busy");
        SimpleAssert
            .that(fence.suppress("session", 8, false, false), "exact close ACK retires fence without routing GUI");
        SimpleAssert.that(
            !fence.suppress("session", 8, true, false),
            "later actual right-click can reopen at the same server UI sequence");
        SimpleAssert
            .that(!fence.suppress("session", 9, true, false), "later higher-sequence open remains normal after ACK");
        fence.close("ghost", 4);
        SimpleAssert.that(
            fence.suppress("ghost", 4, true, false),
            "world Escape rejects a queued material review at the current UI sequence");
        SimpleAssert.that(
            fence.suppress("ghost", 4, false, false),
            "world cancellation ACK stays closed without requiring a synthetic UI edit sequence");
        SimpleAssert.that(
            !fence.suppress("ghost", 4, true, false),
            "ordinary air right-click can reopen the retained draft after world cancellation ACK");
        fence.close("session", 10);
        fence.close("session", 12);
        SimpleAssert
            .that(fence.suppress("session", 10, false, false), "first close ACK cannot retire a later explicit exit");
        SimpleAssert.that(fence.suppress("session", 12, true, false), "later exit still blocks queued open");
        SimpleAssert
            .that(!fence.suppress("new-session-uuid", 0, true, false), "a new server UUID is never permanently hidden");
        fence.close("new-session-uuid", 1);
        fence.clear();
        SimpleAssert.that(
            !fence.suppress("new-session-uuid", 1, true, false),
            "disconnect/clear projection releases old fence");

        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        try (HologramSnapshotInbox<Opening> inbox = new HologramSnapshotInbox<>(2, 4, bytes -> {
            entered.countDown();
            waitFor(release);
            return new Opening(7, true);
        })) {
            fence.close("session", 8);
            inbox.offer(new byte[] { 1 });
            waitFor(entered);
            inbox.offerValue(new Opening(8, false));
            SimpleAssert.that(inbox.poll() == null, "close ACK cannot overtake a queued compressed old opening");
            release.countDown();
            Opening old = inbox.awaitNext().value;
            SimpleAssert.that(
                fence.suppress("session", old.sequence, old.open, false),
                "actual FIFO-decoded old open is suppressed");
            Opening ack = inbox.poll().value;
            SimpleAssert.that(fence.suppress("session", ack.sequence, ack.open, false), "FIFO close ACK retires fence");
            inbox.offerValue(new Opening(8, true));
            Opening deliberate = inbox.poll().value;
            SimpleAssert.that(
                !fence.suppress("session", deliberate.sequence, deliberate.open, false),
                "actual later right-click snapshot follows the retained ACK despite unchanged sequence");
        } finally {
            release.countDown();
        }
    }

    private static final class Opening {

        final long sequence;
        final boolean open;

        Opening(long sequence, boolean open) {
            this.sequence = sequence;
            this.open = open;
        }
    }
}
