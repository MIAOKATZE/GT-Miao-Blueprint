// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.nio.file.Files;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.hologram.HologramDecorationVoucher;
import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.gtmb.hologram.HologramWorldFlow;

/** Disposable local display intent. Unified across saved blueprints and carried-controller native blueprints. */
final class HologramLocalPlacement {

    static final HologramLocalPlacement INSTANCE = new HologramLocalPlacement();
    private HologramState display;
    private com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintDefinition.Lease nativeLease;
    private HologramLibraryClient.DisplaySource source;
    private HologramLibraryClient library;
    private Object world, connection, player;
    private int dimension;
    private boolean locked, submitting;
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
        boolean enabled = inWorld && locked && !submitting && anchor != null && holdsStartingTool(mc);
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
            lockGeneration++;
        }
    }

    boolean active() {
        return display != null;
    }

    boolean activeHeld() {
        return active() && currentContext() && holdsStartingTool(Minecraft.getMinecraft());
    }

    boolean submitting() {
        return submitting;
    }

    HologramState display() {
        return display;
    }

    HologramState heldPreview(Minecraft client) {
        return currentContext(client) && holdsStartingTool(client) ? display : null;
    }

    HologramState worldDisplay(long now) {
        Minecraft client = Minecraft.getMinecraft();
        return worldDisplay(client != null && currentContext(client) && holdsStartingTool(client));
    }

    HologramState worldDisplay(boolean held) {
        return display != null && held ? display : null;
    }

    void reviewClosed(Submission frozen) {
        if (frozen.current(this, Minecraft.getMinecraft())) tick();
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
        lockGeneration++;
    }

    boolean canCopy() {
        return locked && !submitting && source != null && activeHeld() && copyableSource();
    }

    private boolean copyableSource() {
        return source.draft == null && !source.localId.isEmpty()
            && source.publicId.isEmpty()
            && source.nativeReceipt != null
            && source.nativeVersion != null
            && source.nativeVersion.getAsBoolean()
            && display.nativeViewport != null
            && display.nativeViewport.copyable
            && !com.miaokatze.gtmb.hologram.HologramRecovery.hasSeal(continuousController);
    }

    int[] anchor() {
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
        nativeLease = prepared.pinNative();
        source = prepared;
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
        unlinkedTool = toolId.isEmpty() ? held : null;
        display = displayForPlacement(model, dimension);
        mc.displayGuiScreen(null);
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
        if (!active()) return;
        Minecraft mc = Minecraft.getMinecraft();
        if (!currentContext(mc)) {
            clear();
            return;
        }
        // Switching away from the projector pauses input and hides the ghost without tearing down placement.
        // Returning to the same projector in the same world seamlessly resumes placement.
    }

    private boolean holdsStartingTool(Minecraft client) {
        if (client == null || client.thePlayer == null) return false;
        ItemStack held = client.thePlayer.getHeldItem();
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
            && mc.theWorld == world
            && mc.getNetHandler() == connection
            && mc.thePlayer == player
            && mc.thePlayer.dimension == dimension;
    }

    void turn(boolean vertical) {
        if (!activeHeld() || submitting) return;
        if (HologramAdjust.INSTANCE.rotate(vertical)) return;
        pose = pose.turn(vertical);
        lockGeneration++;
    }

    void use(boolean shift) {
        if (!activeHeld() || submitting || HologramAdjust.INSTANCE.active()) return;
        if (shift && locked) {
            if (!queue.others()
                .isEmpty()) {
                HologramClient.localPlacementNotice("请先在调整中移除副本，再解锁投影。");
                return;
            }
            locked = false;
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
            if (client.currentScreen != null) return;
            Submission frozen = freeze(reviewOptions());
            if (frozen == null) return;
            try {
                new HologramLibraryMaterialReviewScreen(this, library, frozen, client).openFrom(null);
            } catch (RuntimeException failure) {
                HologramClient.selectionNotice("未打开本地材料窗口，请返回预览重试。");
            }
        }
    }

    void lock(int[] aim) {
        if (submitting || !activeHeld()) return;
        lastAim = anchor = aim.clone();
        locked = true;
        lockGeneration++;
    }

    boolean carried() {
        return continuousController != null;
    }

    void cancel() {
        clear();
    }

    void quick() {
        Minecraft mc = Minecraft.getMinecraft();
        if (!carried() || submitting || mc.currentScreen != null || !activeHeld()) return;
        if (HologramAdjust.INSTANCE.active()) return;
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
            locked = false;
            anchor = null;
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
        submitting = library.submitLocalPlacement(submission, direct);
        return submitting;
    }

    void retry() {
        submitting = false;
        if (source != null && world != null && currentContext())
            HologramClientRemoteNativePlacement.prepare(library, source, Minecraft.getMinecraft());
    }

    /** A settled task may change only the exact projection frozen for that submission. */
    void finish(Submission submission, boolean retire) {
        if (!submission.owns(this)) return;
        if (retire) clear();
        else retry();
    }

    /** Completed construction: carried controllers continue placing until stock runs out or Esc is pressed. */
    void finish(Submission submission, boolean retire, boolean controllerRemaining) {
        if (!submission.owns(this)) return;
        if (retire) completed++;
        if (retire && !queue.others()
            .isEmpty() && (!carried() || controllerRemaining)) {
            if (world != null && (!currentContext() || source == null || !copyableSource())) {
                clear();
                HologramClient.localPlacementNotice("放置来源已改变，已停止后续副本。");
                return;
            }
            queuedReview = true;
            retry();
            adjust(queue.advance());
            if (world != null) HologramClient.localPlacementNotice("已切换至下一份投影，请重新审核材料。");
            return;
        }
        if (retire && continuousController != null) {
            if (controllerRemaining && (world == null || currentContext())) {
                queuedReview = false;
                locked = false;
                anchor = null;
                lockGeneration++;
                retry();
            } else {
                boolean live = world != null;
                clear();
                if (live) HologramClient.localPlacementNotice("库存已无剩余控制器，已结束放置。");
            }
            return;
        }
        if (retire) clear();
        else retry();
    }

    static NBTTagCompound reviewOptions() {
        NBTTagCompound options = new NBTTagCompound();
        options.setBoolean("openReview", true);
        options.setBoolean("executeIntent", false);
        return options;
    }

    Submission freeze(NBTTagCompound options) {
        if (HologramClientMaterialStock.preferencesPending()) return null;
        if (!active() || !locked || anchor == null || !currentContext()) return null;
        NBTTagCompound request = (NBTTagCompound) options.copy();
        int[] at = anchor;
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
            return owns(owner) && owner.locked
                && owner.currentContext(client)
                && (owner.toolId.isEmpty() && owner.unlinkedTool == null || owner.holdsStartingTool(client))
                && display.data.getInteger("dimension") == client.thePlayer.dimension;
        }

        private boolean owns(HologramLocalPlacement owner) {
            return owner.display == display && owner.source == source && owner.lockGeneration == lockGeneration;
        }

        @Override
        public NBTTagCompound intent() {
            return (NBTTagCompound) intent.copy();
        }
    }

    void clear() {
        completed = 0;
        queuedReview = false;
        queue.setOthers(java.util.Collections.emptyList());
        var dying = source;
        if (display != null) HologramRenderer.releaseWorldFor(display);
        if (dying != null) HologramClientRemoteNativePlacement.release(dying);
        display = null;
        continuousController = null;
        toolId = "";
        unlinkedTool = null;
        source = null;
        library = null;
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
        world = connection = player = null;
        dimension = 0;
        locked = submitting = false;
        lockGeneration++;
        anchor = null;
        lastAim = null;
        pose = new HologramPreviewPose();
        for (HologramWorldFlow.KeyRepeat key : nudgeKeys) key.sample(false, false, true, 0);
    }
}
