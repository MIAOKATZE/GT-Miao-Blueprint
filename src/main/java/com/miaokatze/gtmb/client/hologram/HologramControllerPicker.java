// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import net.minecraft.client.Minecraft;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.cleanroommc.modularui.drawable.ItemDrawable;
import com.cleanroommc.modularui.widgets.Dialog;
import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;
import com.miaokatze.gtmb.hologram.HologramControllerSelection;

/** One read-only catalog belongs to one picker, one connection and one held projector slot. */
final class HologramControllerPicker {

    private static long sequence;
    private static long lastSelection;
    private static java.lang.ref.WeakReference<Object> selectionConnection = new java.lang.ref.WeakReference<>(null);

    @com.github.bsideup.jabel.Desugar
    record Timing(String session, long selectionToDecodedNanos, long decodedToIndexReadyNanos,
        long indexReadyToInstallAckNanos, boolean backgroundIndex) {}

    private static Timing lastTiming;
    private static HologramControllerPicker active;

    static Timing lastTiming() {
        return lastTiming;
    }

    private final HologramScreen parent;
    private final Object connection, world, player;
    private final int slot, dimension;
    private final ItemStack original;
    private final ItemStack unlinked;
    private String tool;
    private final List<HologramControllerPickerLayout.Row> incoming = new ArrayList<>();
    private final Dialog<Void> dialog = new Dialog<>("gtmb_controller_picker");
    private final HologramControllerPickerLayout layout;
    private long catalog, request, deadline;
    private HologramControllerPickerPublication publication;
    private long snapshotSequence = -1, failedSequence = -1, installRequest;
    private String installSession;
    private volatile HologramState.Preparation preparing;
    private long selectedAt, decodedAt, indexReadyAt;
    private boolean backgroundIndex;
    private Consumer<HologramState> onPrepared;
    private Runnable publish;
    private boolean committed, reading;
    private HologramState priorView;
    private final HologramProgress.Tracker progress = new HologramProgress.Tracker();

    private HologramControllerPicker(HologramScreen parent) {
        this.parent = parent;
        Minecraft mc = Minecraft.getMinecraft();
        world = mc.theWorld;
        player = mc.thePlayer;
        connection = mc.getNetHandler();
        slot = mc.thePlayer.inventory.currentItem;
        dimension = mc.thePlayer.dimension;
        original = mc.thePlayer.getHeldItem();
        tool = HologramLibraryClient.projectorId(original);
        unlinked = tool.isEmpty() && original != null ? original.copy() : null;
        layout = new HologramControllerPickerLayout(
            HologramEditorTheme.SKIN,
            HologramControllerPicker::word,
            this::select,
            this::cancel,
            this::reload);
    }

    static void install() {
        HologramControllerSelection.listen((reply, inbound) -> {
            Minecraft mc = Minecraft.getMinecraft();
            mc.func_152344_a(() -> {
                if (reply.hasKey("carriedCellOffers", 10)) HologramCarriedEditor.offers(reply, inbound);
                else if (active != null && active.connection == inbound) active.receive(reply);
            });
        });
    }

    static String word(String key) {
        return HologramUiText.projector("controller_selection." + key);
    }

    static HologramState retainedPreview(Minecraft client) {
        if (client.thePlayer == null) return null;
        HologramState local = HologramLocalPlacement.INSTANCE.heldPreview(client);
        if (local == null) local = HologramLocalControllerGhost.retainedPreview(client);
        if (local != null) return local;
        HologramState server = HologramClient.state;
        String id = HologramLibraryClient.projectorId(client.thePlayer.getHeldItem());
        return server != null && HologramClient.currentSnapshotWorld(client.theWorld)
            && server.data.getInteger("dimension") == client.thePlayer.dimension
            && !id.isEmpty()
            && id.equals(server.data.getString("toolId"))
            && server.data.getBoolean("target")
            && !server.cells.isEmpty() ? server : null;
    }

    static void open(HologramScreen parent) {
        Minecraft mc = Minecraft.getMinecraft();
        if (!parent.canChooseController() || mc.thePlayer == null
            || mc.theWorld == null
            || !ItemNekoHologramProjector.isProjector(mc.thePlayer.getHeldItem())) return;
        parent.openDialog("gtmb_controller_picker", (owner, user) -> {
            HologramControllerPicker picker = new HologramControllerPicker(parent);
            active = picker;
            picker.dialog.onCloseAction(picker::closed);
            picker.layout.mount(
                picker.dialog,
                owner.getScreen()
                    .getScreenArea().width,
                owner.getScreen()
                    .getScreenArea().height);
            picker.reload();
            return picker.dialog;
        }, parent::canChooseController);
    }

    static boolean back(HologramScreen parent) {
        if (active == null || active.parent != parent) return false;
        if (active.reading) {
            if (active.installRequest == 0) active.leaveReading("");
            return true;
        }
        if (!active.dialog.isOpen()) return false;
        active.cancel();
        return true;
    }

    static void tick(HologramScreen parent) {
        if (active == null || active.parent != parent) return;
        if (!active.ownerCurrent()) {
            if (active.reading) active.leaveReading("owner_changed");
            else active.dialog.closeIfOpen();
        } else if (active.request != 0 && System.nanoTime() > active.deadline) {
            if (active.installRequest != 0) active.sendInstalled();
            else active.abort("unavailable");
        } else active.prepareStep();
    }

    private boolean ownerCurrent() {
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.currentScreen != parent || mc.theWorld != world
            || mc.getNetHandler() != connection
            || player == null
            || player != mc.thePlayer
            || slot != mc.thePlayer.inventory.currentItem
            || dimension != mc.thePlayer.dimension) return false;
        ItemStack held = mc.thePlayer.getHeldItem();
        if (!ItemNekoHologramProjector.isProjector(held)) return false;
        String heldId = HologramLibraryClient.projectorId(held);
        if (heldId.isEmpty())
            return unlinked != null && (held == original || ItemStack.areItemStacksEqual(unlinked, held));
        return tool.isEmpty() ? HologramScreen.sameToolWithFirstIdentity(unlinked, held) : tool.equals(heldId);
    }

    private void reload() {
        if (!ownerCurrent() || publication != null) return;
        catalog = ++sequence;
        request = catalog;
        deadline = System.nanoTime() + 60_000_000_000L;
        incoming.clear();
        layout.catalog(java.util.Collections.emptyList());
        layout.status("loading", true);
        if (!HologramControllerSelection.list(catalog, tool, slot, dimension)) failed("unavailable");
    }

    private void select(HologramControllerPickerLayout.Row row) {
        if (publication != null || request != 0 || !ownerCurrent()) return;
        request = ++sequence;
        deadline = System.nanoTime() + 60_000_000_000L;
        publication = new HologramControllerPickerPublication(request);
        lastSelection = request;
        lastTiming = null;
        selectedAt = System.nanoTime();
        backgroundIndex = false;
        selectionConnection = new java.lang.ref.WeakReference<>(connection);
        layout.status("opening", true);
        if (!HologramControllerSelection.select(request, tool, slot, dimension, catalog, row.index)) {
            failed("unavailable");
            return;
        }
        priorView = parent.ui.session.state();
        reading = true;
        progress.update(Long.toString(request), "snapshot.cells", row.name, 0, 0, "cells", false, System.nanoTime());
        dialog.closeIfOpen();
        var shell = HologramScreen.controllerWaitingState(dimension, 0, 0, 0);
        var labels = new NBTTagCompound();
        labels.setString("title", row.name);
        labels.setString("session", priorView.session);
        labels.setBoolean("localWorkspace", true);
        parent.updateState(shell.withMetadata(labels));
    }

    private void receive(NBTTagCompound reply) {
        long id = reply.getLong("id");
        if (!ownerCurrent() || request == 0 || id <= 0 || id != request && id != installRequest) return;
        if (catalog != reply.getLong("catalogId")) return;
        String problem = reply.getString("statusKey");
        if (!problem.isEmpty()) {
            abort(
                problem.startsWith("controller_selection.") ? problem.substring("controller_selection.".length())
                    : "unavailable");
            return;
        }
        if (id == installRequest && installRequest != 0) {
            if (!reply.getBoolean("installed") || request != reply.getLong("selectionRequestId")
                || !installSession.equals(reply.getString("session"))) return;
            committed = true;
            lastTiming = new Timing(
                installSession,
                decodedAt - selectedAt,
                indexReadyAt - decodedAt,
                System.nanoTime() - indexReadyAt,
                backgroundIndex);
            publish.run();
            return;
        }
        String assignedTool = reply.getString("tool");
        if (!assignedTool.isEmpty()) {
            if (!tool.isEmpty() && !tool.equals(assignedTool)) return;
            tool = assignedTool;
            if (!ownerCurrent()) return;
        }
        if (publication != null) {
            String acceptedSession = reply.getString("session");
            if (!reply.getBoolean("selected") || acceptedSession.isEmpty()) {
                abort("unavailable");
                return;
            }
            if (reply.hasKey("snapshotSequence", 4)) snapshotSequence = reply.getLong("snapshotSequence");
            if (snapshotSequence >= 0 && snapshotSequence == failedSequence) {
                abort("unavailable");
                return;
            }
            deadline = System.nanoTime() + 60_000_000_000L;
            publication.accepted(acceptedSession);
            return;
        }
        if (reply.getInteger("offset") != incoming.size()) {
            failed("stale");
            return;
        }
        NBTTagList rows = reply.getTagList("rows", 10);
        for (int i = 0; i < rows.tagCount(); i++) {
            NBTTagCompound row = rows.getCompoundTagAt(i);
            ItemStack stack = ItemStack.loadItemStackFromNBT(row.getCompoundTag("item"));
            long available = row.getLong("available");
            if (stack == null || available <= 0 || row.getInteger("index") != incoming.size()) {
                failed("stale");
                return;
            }
            String identity = Item.itemRegistry.getNameForObject(stack.getItem()) + "@" + stack.getItemDamage();
            identity += " · #" + (row.getInteger("index") + 1);
            incoming.add(
                new HologramControllerPickerLayout.Row(
                    incoming.size(),
                    stack.getDisplayName(),
                    identity,
                    new ItemDrawable(stack),
                    available));
        }
        deadline = System.nanoTime() + 60_000_000_000L;
        if (reply.getBoolean("complete")) {
            request = 0;
            layout.catalog(incoming);
            incoming.clear();
        }
    }

    private void failed(String key) {
        request = 0;
        discardPublication();
        incoming.clear();
        layout.status(key, false);
    }

    private void cancel() {
        if (installRequest == 0) dialog.closeIfOpen();
    }

    private void closed() {
        if (reading) return;
        if (active == this) active = null;
        if (catalog != 0 && Minecraft.getMinecraft()
            .getNetHandler() == connection)
            HologramControllerSelection.cancel(++sequence, tool, slot, dimension, catalog);
        request = catalog = 0;
        discardPublication();
        incoming.clear();
    }

    private void discardPublication() {
        if (publication != null) publication.discard();
        publication = null;
        preparing = null;
        onPrepared = null;
        publish = null;
        installRequest = 0;
        installSession = null;
        committed = false;
        snapshotSequence = failedSequence = -1;
        layout.allowCancel(true);
    }

    private static boolean privateSnapshot(NBTTagCompound snapshot) {
        long id = snapshot.getLong("selectionRequestId");
        String session = snapshot.getString("session");
        return id > 0 && id <= lastSelection
            && selectionConnection.get() == Minecraft.getMinecraft()
                .getNetHandler()
            && (HologramClient.state == null || !HologramClient.state.session.equals(session));
    }

    /** Decode the candidate with the normal frame budget, without displacing a pending update for the old view. */
    static boolean prepareSnapshot(NBTTagCompound snapshot, Consumer<HologramState> ready) {
        if (!privateSnapshot(snapshot)) return false;
        HologramControllerPicker picker = active;
        if (picker == null || picker.publication == null
            || !picker.ownerCurrent()
            || !snapshot.getBoolean("controllerSelectionEditing")) return true;
        long receivedAt = System.nanoTime();
        Runnable start = () -> {
            if (picker.preparing == null && picker.installRequest == 0) {
                try {
                    picker.decodedAt = receivedAt;
                    picker.preparing = new HologramState.Preparation(snapshot);
                    picker.onPrepared = ready;
                } catch (IllegalArgumentException invalid) {
                    picker.abort("unavailable");
                }
            }
        };
        if (!picker.publication.hold(
            snapshot.getLong("selectionRequestId"),
            snapshot.getString("session"),
            HologramState.fullBaseline(snapshot),
            start)) start.run();
        return true;
    }

    private void prepareStep() {
        var candidate = preparing;
        if (candidate == null || candidate.isDetached()) return;
        try {
            if (candidate.canDetachCarriedIndex() && HologramClientPreparation.queueIndex(
                Minecraft.getMinecraft(),
                candidate,
                HologramClient.SNAPSHOT_PREPARE_NANOS,
                () -> preparing == candidate,
                (state, failure) -> prepared(candidate, state, failure))) {
                backgroundIndex |= candidate.isDetached();
                return;
            }
            boolean done = preparing.step(Integer.MAX_VALUE, HologramClient.SNAPSHOT_PREPARE_NANOS);
            progress.update(
                Long.toString(request),
                preparing.phase(),
                preparing.completed(),
                preparing.total(),
                preparing.unit(),
                done,
                System.nanoTime());
            if (!done) return;
            prepared(candidate, candidate.result(), null);
        } catch (RuntimeException failure) {
            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG
                .warn("Controller selection preview preparation failed", failure);
            abort("unavailable");
        }
    }

    private void prepared(HologramState.Preparation candidate, HologramState state, Throwable failure) {
        if (active != this || preparing != candidate) return;
        if (!ownerCurrent()) {
            leaveReading("owner_changed");
            return;
        }
        if (failure != null) {
            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.warn("Controller selection index failed", failure);
            abort("unavailable");
            return;
        }
        indexReadyAt = System.nanoTime();
        Consumer<HologramState> ready = onPrepared;
        preparing = null;
        onPrepared = null;
        ready.accept(state);
    }

    /** Keep the installed client model private until the server acknowledges its final acceptance. */
    static boolean awaitServerCommit(NBTTagCompound snapshot, HologramState candidate, Runnable promote) {
        if (!privateSnapshot(snapshot)) return false;
        HologramControllerPicker picker = active;
        String session = snapshot.getString("session");
        if (picker == null || picker.publication == null
            || !picker.ownerCurrent()
            || candidate == null
            || !picker.publication.matches(snapshot.getLong("selectionRequestId"), session)) return true;
        if (picker.committed) return false;
        if (picker.installRequest != 0) return true;
        if (!candidate.completeBaseline() || candidate.cells.isEmpty()) {
            picker.abort("unavailable");
            return true;
        }
        picker.publish = promote;
        picker.installSession = session;
        picker.installRequest = ++sequence;
        picker.layout.allowCancel(false);
        if (!picker.sendInstalled()) picker.abort("unavailable");
        return true;
    }

    private boolean sendInstalled() {
        deadline = System.nanoTime() + 10_000_000_000L;
        return HologramControllerSelection
            .installed(installRequest, tool, slot, dimension, catalog, request, installSession);
    }

    static void published(HologramState state) {
        HologramControllerPicker picker = active;
        if (picker == null || !picker.committed
            || picker.publication == null
            || !picker.publication.matches(state.data.getLong("selectionRequestId"), state.session)) return;
        picker.reading = false;
        picker.priorView = null;
        active = null;
        picker.request = picker.catalog = 0;
        picker.discardPublication();
        HologramLocalPlacement.INSTANCE.clear();
        HologramLocalControllerGhost.clear();
        picker.dialog.closeIfOpen();
        HologramCarriedEditor.installed(state);
        picker.parent.updateState(state);
    }

    static void decodingFailed(long sequence) {
        if (sequence < 0 || active == null || active.publication == null || active.installRequest != 0) return;
        active.failedSequence = sequence;
        if (active.snapshotSequence == sequence) active.abort("unavailable");
    }

    static HologramProgress readingProgress(HologramScreen parent) {
        return active != null && active.parent == parent && active.reading ? active.progress.view(System.nanoTime())
            : null;
    }

    static void closedScreen(HologramScreen parent) {
        if (active != null && active.parent == parent && active.reading) active.leaveReading("");
    }

    private void leaveReading(String key) {
        reading = false;
        var prior = priorView;
        priorView = null;
        closed();
        if (parent == Minecraft.getMinecraft().currentScreen && prior != null) {
            parent.updateState(prior);
            if (!key.isEmpty()) parent.ui.session.notice(word(key));
        }
    }

    private void abort(String key) {
        if (reading) {
            leaveReading(key);
            return;
        }
        if (catalog != 0 && Minecraft.getMinecraft()
            .getNetHandler() == connection)
            HologramControllerSelection.cancel(++sequence, tool, slot, dimension, catalog);
        catalog = 0;
        failed(key);
    }
}
