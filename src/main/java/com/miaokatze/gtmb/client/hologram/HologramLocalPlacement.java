// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.nio.file.Files;
import java.util.function.BooleanSupplier;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.client.hologram.HologramOwnedPlacementProgress.CommitReceipt;
import com.miaokatze.gtmb.client.hologram.HologramOwnedPlacementProgress.Outcome;
import com.miaokatze.gtmb.client.hologram.HologramOwnedPlacementProgress.Ticket;
import com.miaokatze.gtmb.hologram.HologramDecorationVoucher;
import com.miaokatze.gtmb.hologram.HologramMaterials;
import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.gtmb.hologram.HologramProjectedMainPolicy;
import com.miaokatze.gtmb.hologram.HologramWorldFlow;

/** Disposable local display intent. Unified across saved blueprints and carried-controller native blueprints. */
final class HologramLocalPlacement {

    static final HologramLocalPlacement INSTANCE = new HologramLocalPlacement();
    private HologramState display;
    private com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintDefinition.Lease nativeLease;
    private HologramLibraryClient.DisplaySource source;
    private BooleanSupplier installedVersion;
    private HologramLibraryClient library;
    private Object world, connection, player;
    private int dimension, toolSlot = -1;
    private boolean locked, submitting, restoredVoucher;
    private final HologramLockedProjectionLifetime lifetime = new HologramLockedProjectionLifetime();
    // Once admitted, the transport owns this exact attempt. A review/layout revision is not a job ID.
    private Submission admitted;
    private Ticket transportTicket;
    private long dockGeneration = -1;
    private Object dockIdentity;
    // Pose edits retire a captured gesture, but keep the same blueprint layer selection.
    private Object layerIdentity;
    // A completed item may retain its pinned source, never its anchor, review or payment authorization.
    private boolean parked, repeatRevoked;
    private int reviewedSources;
    private long lockGeneration;
    private final HologramPlacementQueue queue = new HologramPlacementQueue(() -> lockGeneration++);
    private int completed;
    private boolean queuedReview;
    private String toolId = "";
    private ItemStack unlinkedTool;
    private ItemStack continuousController;
    private int[] anchor;
    private int[] lastAim;
    private HologramPreviewPose pose = new HologramPreviewPose();
    private final HologramWorldFlow.KeyRepeat[] nudgeKeys = { new HologramWorldFlow.KeyRepeat(),
        new HologramWorldFlow.KeyRepeat(), new HologramWorldFlow.KeyRepeat(), new HologramWorldFlow.KeyRepeat() };

    void input(boolean inWorld, boolean contextChanged) {
        Minecraft mc = Minecraft.getMinecraft();
        boolean enabled = inWorld && locked
            && !submitting
            && anchor != null
            && holdsStartingTool(mc)
            && !HologramIsoStructure.INSTANCE.active();
        int[] keys = { org.lwjgl.input.Keyboard.KEY_UP, org.lwjgl.input.Keyboard.KEY_DOWN,
            org.lwjgl.input.Keyboard.KEY_LEFT, org.lwjgl.input.Keyboard.KEY_RIGHT };
        int fired = -1, pressed = 0;
        for (int i = 0; i < keys.length; i++) {
            boolean held = org.lwjgl.input.Keyboard.isCreated() && org.lwjgl.input.Keyboard.isKeyDown(keys[i]);
            if (held) pressed++;
            if (nudgeKeys[i]
                .sample(held, enabled, contextChanged, mc.theWorld == null ? 0 : mc.theWorld.getTotalWorldTime()))
                fired = i;
        }
        if (!enabled || fired < 0 || pressed != 1) return;
        double yaw = HologramClient.nudgeYaw(mc);
        if (!Double.isFinite(yaw)) return;
        int[] step = HologramWorldFlow
            .nudgeOffset(yaw, HologramCutInput.nudgeDirection(fired, HologramClient.altHeld()));
        if (HologramAdjust.INSTANCE.nudge(step)) return;
        int x = anchor[0] + step[0], y = anchor[1] + step[1], z = anchor[2] + step[2];
        if (HologramWorldFlow.worldPosition(x, y, z, mc.theWorld.getHeight())) {
            anchor = new int[] { x, y, z };
            lifetime.interact(System.nanoTime());
            lockGeneration++;
        }
    }

    boolean active() {
        return display != null && !parked;
    }

    boolean activeHeld() {
        return active() && currentContext() && holdsStartingTool(Minecraft.getMinecraft());
    }

    boolean submitting() {
        return submitting;
    }

    HologramState display() {
        return active() ? display : null;
    }

    HologramState heldPreview(Minecraft client) {
        return active() && currentContext(client) && holdsStartingTool(client) ? display : null;
    }

    HologramState worldDisplay(long now) {
        return worldDisplay(Minecraft.getMinecraft(), now);
    }

    HologramState worldDisplay(Minecraft client, long now) {
        if (!active() || !currentContext(client)) return null;
        // Display only. Review, local input and transport still require the original tool.
        if (locked && (!sourceCurrent() || !lifetime.visible(now))) return null;
        return worldDisplay(!locked && holdsStartingTool(client));
    }

    HologramState worldDisplay(boolean held) {
        return active() && (held || locked) ? display : null;
    }

    /** 6F: call only after accepted input with the lock identity from the hit, never from a ray or render tick. */
    boolean interacted(Object expectedLock) {
        return expectedLock != null && locked
            && active()
            && expectedLock == dockIdentity()
            && currentContext()
            && sourceCurrent()
            && lifetime.interact(System.nanoTime());
    }

    void reviewClosed(Submission frozen) {
        if (frozen.current(this, Minecraft.getMinecraft())) tick();
    }

    boolean ownsRequest(Submission sent) {
        return sent != null && admitted == sent;
    }

    void bindTransport(Submission sent, Ticket ticket) {
        if (ownsRequest(sent)) transportTicket = ticket;
    }

    Ticket transport(Submission sent) {
        return ownsRequest(sent) ? transportTicket : null;
    }

    long flightToken(HologramState preview) {
        return admitted != null && admitted.display() == preview && transportTicket != null ? transportTicket.token : 0;
    }

    Object layerIdentity() {
        return active() ? layerIdentity : null;
    }

    Object dockIdentity() {
        if (dockGeneration != lockGeneration) {
            dockGeneration = lockGeneration;
            dockIdentity = new Object();
        }
        return dockIdentity;
    }

    boolean locked() {
        return locked;
    }

    HologramPlacementQueue queue() {
        return queue;
    }

    int completed() {
        return completed;
    }

    HologramPlacementQueue.Spot spot() {
        return locked && anchor != null ? new HologramPlacementQueue.Spot(anchor[0], anchor[1], anchor[2], pose) : null;
    }

    void adjust(HologramPlacementQueue.Spot spot) {
        if (!locked || submitting) return;
        lastAim = anchor = spot.anchor();
        pose = spot.pose();
        lifetime.interact(System.nanoTime());
        lockGeneration++;
    }

    boolean canCopy() {
        return locked && !submitting && source != null && activeHeld() && copyableSource();
    }

    private boolean copyableSource() {
        return source != null && display != null
            && source.draft == null
            && !source.localId.isEmpty()
            && source.publicId.isEmpty()
            && source.nativeReceipt != null
            && installedVersion != null
            && installedVersion.getAsBoolean()
            && source.nativeVersion != null
            && source.nativeVersion.getAsBoolean()
            && display.nativeViewport != null
            && display.nativeViewport.copyable
            && !com.miaokatze.gtmb.hologram.HologramRecovery.hasSeal(continuousController);
    }

    /** The dock can only show/re-arm a source from a completed, still valid intent. */
    boolean canRepeat() {
        if (!parked) return false;
        Minecraft mc = Minecraft.getMinecraft();
        return repeatSourceCurrent(mc) && carriedStockPossible(mc)
            && !HologramClientMaterialStock.preferencesPending()
            && !HologramBackgroundTasks.busy()
            && library != null
            && !library.busy();
    }

    private boolean carriedStockPossible(Minecraft mc) {
        if (!carried() || mc.thePlayer.capabilities.isCreativeMode) return true;
        var settings = HologramMaterials.read(mc.thePlayer.getHeldItem());
        // The client cannot count containers or ME. Their stock is checked by the server for each new construction.
        if (settings.containers || settings.me) return true;
        if (!settings.main) return false;
        for (ItemStack stack : mc.thePlayer.inventory.mainInventory) if (stack != null && stack.stackSize > 0
            && continuousController.isItemEqual(stack)
            && ItemStack.areItemStackTagsEqual(continuousController, stack)) return true;
        return false;
    }

    void repeat() {
        if (!parked) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (!repeatSourceCurrent(mc)) {
            clear();
            return;
        }
        if (!canRepeat()) return;
        parked = false;
        completed = 0;
        lockGeneration++;
        // A new aim and a new construction review are required; the previous transaction is never replayed.
        HologramClientRemoteNativePlacement.prepare(library, source, mc);
    }

    private boolean repeatSourceCurrent(Minecraft mc) {
        if (repeatRevoked || !currentContext(mc)
            || !holdsStartingTool(mc)
            || toolId.isEmpty()
            || mc.thePlayer.inventory.currentItem != toolSlot
            || mc.thePlayer.isDead
            || !mc.thePlayer.capabilities.allowEdit
            || !copyableSource()) return false;
        var settings = HologramMaterials.read(mc.thePlayer.getHeldItem());
        boolean creative = mc.thePlayer.capabilities.isCreativeMode;
        return (creative || HologramProjectedMainPolicy.eligibleSelected(settings))
            && reviewedSources == HologramProjectedMainPolicy.savedPlacementKey(settings, creative);
    }

    void initializeAim() {
        if (!locked && lastAim == null) anchor();
    }

    /** Last resolved target, read-only. A survey must not cast another placement ray through the cut. */
    int[] presentedAnchor() {
        return locked ? anchor : lastAim;
    }

    int[] anchor() {
        if (!active()) return null;
        if (locked) return anchor == null ? null : anchor.clone();
        Minecraft client = Minecraft.getMinecraft();
        if (!currentContext(client)) return null;
        if (client.currentScreen != null || !holdsStartingTool(client)
            || HologramIsometricCamera.INSTANCE.transitioning()) return lastAim == null ? null : lastAim.clone();
        int[] aim = HologramClient.localPlacementAnchor();
        if (aim != null) lastAim = aim;
        return aim;
    }

    /** Pixel centers and spatial tests share the exact authored pivot the server subtracts. */
    static int[] localPivot(HologramState state) {
        if (state == null || state.nativeViewport == null) return new int[3];
        var frame = state.nativeViewport.geometry.definition()
            .frame();
        return new int[] { frame.anchorX, frame.anchorY, frame.anchorZ };
    }

    int[] pivot() {
        return localPivot(display);
    }

    HologramPreviewPose previewPose() {
        return pose;
    }

    /** Compute horizontal turns from NORTH so the structure front faces the player on initial placement. */
    static HologramPreviewPose poseFacingPlayer(float rotationYaw) {
        int turns = Math.floorMod((int) Math.floor((rotationYaw % 360.0F + 45.0F) / 90.0F), 4);
        HologramPreviewPose result = new HologramPreviewPose();
        for (int i = 0; i < turns; i++) result = result.turn(false);
        return result;
    }

    void rotateGl() {
        rotateGl(pose, pivot());
    }

    static void rotateGl(HologramPreviewPose pose, int[] origin) {
        org.lwjgl.opengl.GL11.glTranslated(.5, .5, .5);
        int[] turns = pose.recipe();
        for (int i = turns.length - 1; i >= 0; i--)
            org.lwjgl.opengl.GL11.glRotatef(turns[i] == 1 ? 90 : -90, turns[i] == 1 ? 1 : 0, turns[i] == 0 ? 1 : 0, 0);
        org.lwjgl.opengl.GL11.glTranslated(-.5 - origin[0], -.5 - origin[1], -.5 - origin[2]);
    }

    double[] bounds(int x, int y, int z) {
        double[] bounds = { Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY };
        int[] origin = pivot();
        for (int dx = 0; dx <= 16; dx += 16) for (int dy = 0; dy <= 16; dy += 16) for (int dz = 0; dz <= 16; dz += 16) {
            int[] turned = pose
                .apply(2 * (x + dx - origin[0]) - 1, 2 * (y + dy - origin[1]) - 1, 2 * (z + dz - origin[2]) - 1);
            for (int axis = 0; axis < 3; axis++) {
                double value = (turned[axis] + 1) * .5;
                bounds[axis] = Math.min(bounds[axis], value);
                bounds[axis + 3] = Math.max(bounds[axis + 3], value);
            }
        }
        return bounds;
    }

    void install(HologramLibraryClient library, HologramLibraryClient.DisplaySource prepared) {
        install(library, prepared, null, new HologramPreviewPose());
    }

    void restoreOrder(HologramLibraryClient.DisplaySource prepared, HologramPreviewPose orientation,
        HologramIsoDeclaration declaration, int[] fixed, boolean voucher) {
        install(
            HologramLibraryClient.INSTANCE,
            prepared,
            declaration == null ? null : declaration.controller.copy(),
            orientation);
        restoredVoucher = voucher;
        if (declaration != null) HologramIsoStructure.INSTANCE.bind(display, prepared, declaration);
        if (fixed != null) lock(fixed);
    }

    void installCarriedBlueprint(HologramLibraryClient library, HologramLibraryClient.DisplaySource prepared,
        ItemStack controller) {
        Minecraft mc = Minecraft.getMinecraft();
        HologramPreviewPose initialPose = mc != null && mc.thePlayer != null
            ? poseFacingPlayer(mc.thePlayer.rotationYaw)
            : new HologramPreviewPose();
        install(library, prepared, controller == null ? null : controller.copy(), initialPose);
    }

    private void install(HologramLibraryClient library, HologramLibraryClient.DisplaySource prepared,
        ItemStack controller, HologramPreviewPose initialPose) {
        clear();
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || mc.thePlayer == null) return;
        HologramIsoSite.clear(false); // The newly installed projection replaces the previous site, not its transaction.
        nativeLease = prepared.pinNative();
        source = prepared;
        installedVersion = prepared.nativeVersion;
        this.library = library;
        continuousController = controller;
        pose = initialPose == null ? new HologramPreviewPose() : initialPose;
        bind(mc, prepared.state);
        if (!mc.isIntegratedServerRunning() && library != null) library.ensureServerConfig();
        HologramClientRemoteNativePlacement.prepare(library, prepared, mc);
    }

    void onServerConfigReady(HologramLibraryClient owner) {
        if (!active() || source == null || library != owner) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (!currentContext(mc)) return;
        HologramClientRemoteNativePlacement.prepare(owner, source, mc);
    }

    private void bind(Minecraft mc, HologramState model) {
        world = mc.theWorld;
        connection = mc.getNetHandler();
        player = mc.thePlayer;
        dimension = mc.thePlayer.dimension;
        ItemStack held = mc.thePlayer.getHeldItem();
        toolId = heldToolId(held);
        toolSlot = mc.thePlayer.inventory.currentItem;
        unlinkedTool = toolId.isEmpty() ? held : null;
        display = displayForPlacement(model, dimension);
        layerIdentity = new Object();
        // Applying a new declaration in Field replaces the locked ghost under the existing pointer lease.
        if (!HologramFieldScreen.open()) mc.displayGuiScreen(null);
    }

    static HologramState displayForPlacement(HologramState artifact, int dimension) {
        NBTTagCompound metadata = new NBTTagCompound();
        metadata.setString("session", "local-preview");
        metadata.setBoolean("localPreview", true);
        metadata.setBoolean("virtual", true);
        metadata.setBoolean("virtualPlacement", true);
        metadata.setBoolean("moving", true);
        metadata.setInteger("dimension", dimension);
        metadata.setInteger("x", 0);
        metadata.setInteger("y", 0);
        metadata.setInteger("z", 0);
        return artifact.withMetadata(metadata);
    }

    void tick() {
        tick(Minecraft.getMinecraft(), System.nanoTime());
    }

    void tick(Minecraft mc, long now) {
        if (display == null) return;
        if (!currentContext(mc) || locked && !sourceCurrent()) {
            clear();
            return;
        }
        if (parked && !repeatSourceCurrent(mc)) {
            clear();
        } else if (submitting && !repeatSourceCurrent(mc)) {
            // Swapping back before the terminal callback must not resurrect the old repeat intent.
            repeatRevoked = true;
        }
        if (!locked || !active()) return; // Keep the old unlocked aim and parked repeat behavior.
        boolean protectedWork = submitting || queuedReview
            || HologramFieldScreen.open()
            || mc.currentScreen instanceof HologramLibraryMaterialReviewScreen
            || mc.currentScreen instanceof HologramQuickControllerScreen
            || mc.currentScreen instanceof HologramSettingsScreen
            || HologramIsoStructure.INSTANCE.active()
            || HologramAdjust.INSTANCE.active();
        switch (lifetime.tick(now, protectedWork)) {
            case RELEASE -> clear();
            case WARN -> HologramLockedProjectionLifetime.warn(mc);
            default -> {}
        }
    }

    private boolean sourceCurrent() {
        // The original watcher cannot be replaced by a later (valid) catalog version.
        // Immutable non-native snapshots have no watcher. Held item and material stock are not the source.
        return source != null
            && (source.nativeReceipt == null || installedVersion != null && installedVersion.getAsBoolean()
                && source.nativeVersion != null
                && source.nativeVersion.getAsBoolean());
    }

    private boolean holdsStartingTool(Minecraft client) {
        if (client == null || client.thePlayer == null) return false;
        return matchesProjector(client.thePlayer.getHeldItem());
    }

    boolean hatchAt(HologramState state, HologramAdjustPick.Pick hit) {
        int rank = new HologramRenderGeometry(state).ordinalAt(hit.x, hit.y, hit.z);
        if (rank < 0) return false;
        var cell = state.cells.get(rank);
        return HologramLocalControllerEdits.isNativeHatch(cell.targetStack)
            || HologramLocalControllerEdits.isNativeHatch(cell.actualStack);
    }

    boolean hatchShortcut(Minecraft client) {
        return locked && !submitting
            && active()
            && carried()
            && completed() == 0
            && currentContext(client)
            && (client.currentScreen == null || HologramFieldScreen.emptyDraft())
            && client.gameSettings.thirdPersonView == 0
            && toolSlot >= 0
            && toolSlot < 9
            && queue.others()
                .isEmpty()
            && (client.thePlayer.getHeldItem() == null
                || HologramLocalControllerEdits.isNativeHatch(client.thePlayer.getHeldItem()))
            && matchesProjector(client.thePlayer.inventory.getStackInSlot(toolSlot));
    }

    ItemStack draftProjector() {
        var mc = Minecraft.getMinecraft();
        if (activeHeld()) return mc.thePlayer.getHeldItem();
        return hatchShortcut(mc) ? mc.thePlayer.inventory.getStackInSlot(toolSlot) : null;
    }

    int projectorSlot() {
        return toolSlot;
    }

    private boolean matchesProjector(ItemStack held) {
        if (!com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector.isProjector(held)) return false;
        String currentId = heldToolId(held);
        if (toolId.isEmpty()) {
            if (!currentId.isEmpty() && unlinkedTool != null
                && HologramScreen.sameToolWithFirstIdentity(unlinkedTool, held)) {
                toolId = currentId;
                unlinkedTool = null;
                return true;
            }
            return held == unlinkedTool;
        }
        return toolId.equals(currentId);
    }

    private static String heldToolId(ItemStack stack) {
        return stack == null || !stack.hasTagCompound() ? ""
            : stack.getTagCompound()
                .getString("gtitHologramToolId");
    }

    private boolean currentContext() {
        return currentContext(Minecraft.getMinecraft());
    }

    private boolean currentContext(Minecraft mc) {
        return mc != null && mc.theWorld != null
            && mc.thePlayer != null
            && !mc.thePlayer.isDead
            && mc.theWorld == world
            && connection != null
            && mc.getNetHandler() == connection
            && mc.thePlayer == player
            && mc.thePlayer.dimension == dimension;
    }

    void turn(boolean vertical) {
        if (!activeHeld() || submitting || HologramIsoStructure.INSTANCE.active()) return;
        if (HologramAdjust.INSTANCE.rotate(vertical)) return;
        pose = pose.turn(vertical);
        if (locked) lifetime.interact(System.nanoTime());
        lockGeneration++;
    }

    boolean previewMaterials() {
        return previewMaterials(1, false);
    }

    /** A material survey captures a pose but never locks the moving ghost or produces a payable submission. */
    boolean previewMaterials(int copies, boolean voucher) {
        Minecraft client = Minecraft.getMinecraft();
        if (copies < 1 || !activeHeld()
            || submitting
            || HologramAdjust.INSTANCE.active()
            || HologramIsoStructure.INSTANCE.active()
            || !sourceCurrent()
            || source.nativeReceipt == null
            || client.currentScreen != null && !HologramFieldScreen.open()
            || HologramClientMaterialStock.preferencesPending()) return false;
        NBTTagCompound options = new NBTTagCompound();
        options.setBoolean("previewOnly", true);
        options.setBoolean("siteLocked", locked);
        options.setBoolean("voucherRequested", voucher);
        options.setInteger("previewCopies", copies);
        int[] at = presentedAnchor();
        if (at == null) at = new int[] { (int) Math.floor(client.thePlayer.posX),
            (int) Math.floor(client.thePlayer.posY), (int) Math.floor(client.thePlayer.posZ) };
        return openMaterials(client, capture(options, at));
    }

    private boolean openMaterials(Minecraft client, Submission frozen) {
        if (frozen == null) return false;
        try {
            HologramFieldScreen.review(
                () -> new HologramLibraryMaterialReviewScreen(this, library, frozen, client)
                    .openFrom(client.currentScreen));
            return client.currentScreen instanceof HologramLibraryMaterialReviewScreen;
        } catch (RuntimeException failure) {
            HologramClient.selectionNotice("未打开本地材料窗口，请返回预览重试。");
            return false;
        }
    }

    void use(boolean shift) {
        if (!activeHeld() || submitting || HologramAdjust.INSTANCE.active() || HologramIsoStructure.INSTANCE.active())
            return;
        if (shift && locked) {
            if (!queue.others()
                .isEmpty()) {
                HologramClient.localPlacementNotice("请先在调整中移除副本，再解锁投影。");
                return;
            }
            locked = false;
            lifetime.end();
            anchor = null;
            lockGeneration++;
        } else if (!locked) {
            int[] aim = HologramClient.localPlacementAnchor();
            if (aim == null) {
                HologramClient.invalidCameraTarget();
                return;
            }
            lock(aim);
        } else {
            Minecraft client = Minecraft.getMinecraft();
            if (client.currentScreen != null && !HologramFieldScreen.open()) return;
            var options = reviewOptions();
            if (restoredVoucher) options.setBoolean("voucherRequested", true);
            if (openMaterials(client, freeze(options))) restoredVoucher = false;
        }
    }

    void lock(int[] aim) {
        if (submitting || !activeHeld()) return;
        lastAim = anchor = aim.clone();
        lifetime.start(System.nanoTime());
        locked = true;
        lockGeneration++;
    }

    boolean carried() {
        return continuousController != null;
    }

    /** Dismissing a ghost never cancels an admitted construction, including a pending remote BEGIN. */
    boolean dismissPreview() {
        if (!active()) return false;
        if (admitted == null) clear();
        else releasePreview();
        return true;
    }

    void quick() {
        Minecraft mc = Minecraft.getMinecraft();
        if (!carried() || submitting || mc.currentScreen != null || !activeHeld()) return;
        if (HologramAdjust.INSTANCE.active() || HologramIsoStructure.INSTANCE.active()) return;
        if (!queue.others()
            .isEmpty() || queuedReview) {
            if (!locked) {
                HologramClient.localPlacementNotice("请先锁定副本，再审核材料。");
                return;
            }
            use(false);
            return;
        }
        var visible = MiaoVisonLiteRenderer.lastWorldRenderWitness();
        int[] at = locked ? anchor
            : visible != null && visible.state == display ? visible.anchor() : HologramClient.localPlacementAnchor();
        if (at == null) {
            HologramClient.invalidCameraTarget();
            return;
        }
        var intent = new QuickIntent(display, lockGeneration, at[0], at[1], at[2], pose);
        if (HologramEditorPreferences.get(mc.mcDataDir)
            .quickControllerPlacementSuppressed()) submitQuick(intent, false);
        else new HologramQuickControllerScreen(intent).openFrom(null);
    }

    @Desugar
    record QuickIntent(HologramState display, long generation, int x, int y, int z, HologramPreviewPose pose) {

        boolean current(HologramLocalPlacement owner) {
            return owner.display == display && owner.lockGeneration == generation
                && !owner.submitting
                && owner.activeHeld()
                && owner.carried();
        }
    }

    void submitQuick(QuickIntent intent, boolean remember) {
        if (!intent.current(this)) return;
        Minecraft mc = Minecraft.getMinecraft();
        anchor = new int[] { intent.x(), intent.y(), intent.z() };
        lifetime.start(System.nanoTime());
        locked = true;
        pose = intent.pose();
        lockGeneration++;
        if (remember) HologramEditorPreferences.get(mc.mcDataDir)
            .suppressQuickControllerPlacement();
        NBTTagCompound options = reviewOptions();
        options.setBoolean("strictPayment", true);
        options.setBoolean("voucherRequested", autoVoucher(mc));
        Submission frozen = freeze(options);
        if (frozen == null || !submitFrozen(frozen, true)) {
            // Refused before admission: keep the attempted site for a fresh review or manual unlock.
            lockGeneration++;
            HologramClient.selectionNotice("未能提交快放施工，请检查权限、材料来源或稍后重试。");
        }
    }

    private boolean autoVoucher(Minecraft mc) {
        if (mc == null || mc.thePlayer == null || mc.thePlayer.capabilities.isCreativeMode) return false;
        NBTTagCompound cfg = library == null ? new NBTTagCompound() : library.config();
        boolean enabled = mc.isIntegratedServerRunning() ? HologramDecorationVoucher.enabled()
            : !cfg.hasKey("nativeDecorationVoucher", 1) || cfg.getBoolean("nativeDecorationVoucher");
        if (!enabled) return false;
        return java.util.Arrays.stream(mc.thePlayer.inventory.mainInventory)
            .anyMatch(HologramDecorationVoucher::isVoucher);
    }

    boolean submitFrozen(Submission submission, boolean direct) {
        if (submitting || !submission.current()) return false;
        repeatRevoked = false;
        reviewedSources = submission.intent()
            .getInteger("reviewedSources");
        admitted = submission;
        transportTicket = null;
        submitting = true;
        boolean started = false;
        try {
            started = library.submitLocalPlacement(submission, direct);
            return started;
        } finally {
            // The local transport may synchronously cancel while starting. Never restore a retired ticket.
            if (!started && ownsRequest(submission)) {
                admitted = null;
                transportTicket = null;
                submitting = false;
                lockGeneration++;
                if (display == null) clear();
                else prepareNext(); // A failed/expired remote PREPARE has no live task to send a later BEGIN.
            }
        }
    }

    private void prepareNext() {
        if (source != null && world != null && currentContext())
            HologramClientRemoteNativePlacement.prepare(library, source, Minecraft.getMinecraft());
    }

    /** Display progress may be gone. Only the original admitted job and its complete physical receipt can settle. */
    void committed(Submission submission, Ticket ticket, CommitReceipt receipt, boolean controllerRemaining) {
        if (ticket == null || transport(submission) != ticket
            || receipt == null
            || !ticket.request()
                .equals(receipt.request())
            || receipt.sequence() < 0
            || receipt.placed() < 0
            || receipt.total() < receipt.placed()
            || receipt.total() - receipt.placed() != receipt.alreadySatisfied()) return;
        if (receipt.outcome() == (receipt.placed() > 0 ? Outcome.SUCCESS : Outcome.NO_WORK))
            finish(submission, true, controllerRemaining);
    }

    void stopped(Submission submission, Ticket ticket, boolean cancelled) {
        if (ticket != null && transport(submission) == ticket)
            finish(submission, cancelled && !HologramConflictDialog.declined(ticket.request()));
    }

    private boolean takeSettlement(Submission submission) {
        if (submission == null) return false;
        // Admitted attempts outlive their preview. Never settle by matching file or coordinates alone.
        if (admitted != null ? !ownsRequest(submission) : !submission.owns(this)) return false;
        admitted = null;
        transportTicket = null;
        submitting = false;
        if (display == null) {
            // Transport has settled. Release its source without preparing, repeating or advancing a sibling.
            clear();
            return false;
        }
        lockGeneration++;
        return true;
    }

    /** A settled task may change only the exact projection frozen for that submission. */
    void finish(Submission submission, boolean retire) {
        if (!takeSettlement(submission)) return;
        if (retire) clear();
        else prepareNext(); // Keep the failed site, not its old review or payment authorization.
    }

    /** Only a confirmed completion can advance a sibling or create a hidden repeat candidate. */
    void finish(Submission submission, boolean retire, boolean controllerRemaining) {
        if (!retire) {
            finish(submission, false);
            return;
        }
        if (!takeSettlement(submission)) return;
        // The completed coordinates are never actionable, even when no copy or reusable source survives.
        locked = queuedReview = false;
        lifetime.end();
        anchor = lastAim = null;
        ++completed;
        boolean mayReuseStock = !carried() || controllerRemaining;
        var intent = submission.intent();
        reviewedSources = intent.getInteger("reviewedSources");
        boolean validSource = world != null && intent.hasKey("reviewedSources", 3)
            && repeatSourceCurrent(Minecraft.getMinecraft());
        if (!queue.others()
            .isEmpty() && mayReuseStock) {
            if (!validSource) {
                boolean live = world != null;
                clear();
                if (live) HologramClient.localPlacementNotice(
                    HologramUiText.projectorOr(
                        "placement.repeat_source_changed",
                        "Placement source changed. Remaining copies were cleared."));
                return;
            }
            queuedReview = locked = true;
            lifetime.start(System.nanoTime());
            adjust(queue.advance());
            prepareNext();
            HologramClient.localPlacementNotice(
                HologramUiText.projectorOr(
                    "placement.review_next",
                    "Next projection selected. Review its materials before building."));
            return;
        }
        if (mayReuseStock && validSource) {
            parked = true;
            queue.setOthers(java.util.Collections.emptyList());
            HologramRenderer.releaseWorldFor(display);
        } else {
            boolean exhausted = carried() && !controllerRemaining && world != null;
            clear();
            if (exhausted) HologramClient.localPlacementNotice(
                HologramUiText
                    .projectorOr("placement.controller_exhausted", "No controllers left. Placement has ended."));
        }
    }

    static NBTTagCompound reviewOptions() {
        NBTTagCompound options = new NBTTagCompound();
        options.setBoolean("openReview", true);
        options.setBoolean("executeIntent", false);
        return options;
    }

    Submission freeze(NBTTagCompound options) {
        if (HologramClientMaterialStock.preferencesPending()) return null;
        if (submitting || !active() || !locked || anchor == null || !currentContext()) return null;
        return capture(options, anchor);
    }

    private Submission capture(NBTTagCompound options, int[] at) {
        NBTTagCompound request = (NBTTagCompound) options.copy();
        request.setInteger("x", at[0]);
        request.setInteger("y", at[1]);
        request.setInteger("z", at[2]);
        request.setInteger("placementX", at[0]);
        request.setInteger("placementY", at[1]);
        request.setInteger("placementZ", at[2]);
        request.setInteger("side", 1);
        request.setIntArray("previewPose", pose.recipe());
        if (carried()) request.setBoolean("strictPayment", true);
        if (source != null && source.nativeReceipt != null) {
            var held = Minecraft.getMinecraft().thePlayer.getHeldItem();
            request.setInteger(
                "reviewedSources",
                com.miaokatze.gtmb.hologram.HologramProjectedMainPolicy.savedPlacementKey(
                    com.miaokatze.gtmb.hologram.HologramMaterials.read(held),
                    Minecraft.getMinecraft().thePlayer.capabilities.isCreativeMode));
        }
        if (!options.hasKey("openReview", 1)) request.setBoolean("openReview", true);
        return new Submission(source, display, lockGeneration, request);
    }

    /** The exact source and locked intent outlive asynchronous validation only while this ghost remains current. */
    @Desugar
    record Submission(HologramLibraryClient.DisplaySource source, HologramState display, long lockGeneration,
        NBTTagCompound intent) {

        boolean current() {
            return current(INSTANCE, Minecraft.getMinecraft());
        }

        boolean current(HologramLocalPlacement owner, Minecraft client) {
            return !intent.getBoolean("previewOnly") && owns(owner) && owner.locked && validContext(owner, client);
        }

        boolean reviewCurrent(HologramLocalPlacement owner, Minecraft client) {
            return intent.getBoolean("previewOnly")
                ? owns(owner) && validContext(owner, client)
                    && owner.sourceCurrent()
                    && owner.locked == intent.getBoolean("siteLocked")
                : current(owner, client);
        }

        // An accepted click can precede file preparation. Only its original ticket can send after dismissal.
        boolean canSend(HologramLocalPlacement owner, Minecraft client, Ticket ticket) {
            if (ticket == null || owner.transport(this) != ticket) return false;
            return owner.display == null ? validContext(owner, client) : current(owner, client);
        }

        private boolean validContext(HologramLocalPlacement owner, Minecraft client) {
            return owner.currentContext(client)
                && (owner.toolId.isEmpty() && owner.unlinkedTool == null || owner.holdsStartingTool(client))
                && display.data.getInteger("dimension") == client.thePlayer.dimension;
        }

        // This guard can install a replacement preview only. Submission.current() still requires a held projector.
        boolean draftCurrent() {
            var owner = INSTANCE;
            return owns(owner) && owner.locked
                && !owner.submitting
                && owner.draftProjector() != null
                && owner.worldDisplay(System.nanoTime()) == display;
        }

        private boolean owns(HologramLocalPlacement owner) {
            return owner.active() && owner.display == display
                && owner.source == source
                && owner.lockGeneration == lockGeneration;
        }

        @Override
        public NBTTagCompound intent() {
            return (NBTTagCompound) intent.copy();
        }
    }

    void replaceDraft(HologramLibraryClient.DisplaySource prepared, java.util.Set<HologramRegionCache.Key> changed) {
        var next = displayForPlacement(prepared.state, dimension);
        var lease = prepared.pinNative();
        HologramRenderer.replaceDraft(display, next, changed);
        retireSource();
        source = prepared;
        nativeLease = lease;
        installedVersion = prepared.nativeVersion;
        display = next;
        lifetime.interact(System.nanoTime());
        lockGeneration++;
        HologramClientRemoteNativePlacement.prepare(library, prepared, Minecraft.getMinecraft());
    }

    void clear() {
        admitted = null;
        transportTicket = null;
        submitting = false;
        repeatRevoked = false;
        reviewedSources = 0;
        releasePreview();
        retireSource();
        toolId = "";
        toolSlot = -1;
        unlinkedTool = null;
        source = null;
        installedVersion = null;
        library = null;
        world = connection = player = null;
        dimension = 0;
    }

    private void releasePreview() {
        completed = 0;
        restoredVoucher = false;
        parked = queuedReview = locked = false;
        queue.setOthers(java.util.Collections.emptyList());
        if (display != null) HologramRenderer.releaseWorldFor(display);
        display = null;
        layerIdentity = null;
        continuousController = null;
        lifetime.end();
        lockGeneration++;
        anchor = null;
        lastAim = null;
        pose = new HologramPreviewPose();
        for (HologramWorldFlow.KeyRepeat key : nudgeKeys) key.sample(false, false, true, 0);
    }

    private void retireSource() {
        var dying = source;
        if (dying != null) HologramClientRemoteNativePlacement.release(dying);
        if (nativeLease != null) {
            nativeLease.close();
            nativeLease = null;
        }
        if (dying != null && dying.temporary && dying.nativeReceipt != null) {
            try {
                Files.deleteIfExists(dying.nativeReceipt.source);
                Files.deleteIfExists(dying.nativeReceipt.png);
            } catch (java.io.IOException | SecurityException failure) {
                com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG
                    .warn("Could not delete temporary native placement receipt files", failure);
            }
        }
    }
}
