// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.hologram.HologramPreviewPose;

/** Disposable local display intent. It never grants a server session, material quote or construction permission. */
final class HologramLocalPlacement {

    static final HologramLocalPlacement INSTANCE = new HologramLocalPlacement();
    private HologramState display, carriedDraft;
    private long reviewIntent;
    private com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintDefinition.Lease nativeLease;
    private HologramLibraryClient.DisplaySource source;
    private HologramLibraryClient library;
    private Object world, connection, player;
    private boolean locked, submitting;
    private long lockGeneration;
    private HologramHeldProjectionLifetime lifetime = new HologramHeldProjectionLifetime();
    private int toolSlot;
    private String toolId = "";
    private ItemStack unlinkedTool;
    private int[] anchor, carriedPivot;
    private int[] lastAim;
    private HologramPreviewPose pose = new HologramPreviewPose();
    private final com.miaokatze.gtmb.hologram.HologramWorldFlow.KeyRepeat[] nudgeKeys = {
        new com.miaokatze.gtmb.hologram.HologramWorldFlow.KeyRepeat(),
        new com.miaokatze.gtmb.hologram.HologramWorldFlow.KeyRepeat(),
        new com.miaokatze.gtmb.hologram.HologramWorldFlow.KeyRepeat(),
        new com.miaokatze.gtmb.hologram.HologramWorldFlow.KeyRepeat() };

    void input(boolean inWorld, boolean contextChanged) {
        Minecraft mc = Minecraft.getMinecraft();
        boolean enabled = inWorld && locked && !submitting && anchor != null;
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
        boolean alt = HologramClient.altHeld();
        com.miaokatze.gtmb.hologram.HologramWorldFlow.Nudge direction = fired == 0
            ? alt ? com.miaokatze.gtmb.hologram.HologramWorldFlow.Nudge.UP
                : com.miaokatze.gtmb.hologram.HologramWorldFlow.Nudge.FORWARD
            : fired == 1
                ? alt ? com.miaokatze.gtmb.hologram.HologramWorldFlow.Nudge.DOWN
                    : com.miaokatze.gtmb.hologram.HologramWorldFlow.Nudge.BACKWARD
                : fired == 2 ? com.miaokatze.gtmb.hologram.HologramWorldFlow.Nudge.LEFT
                    : com.miaokatze.gtmb.hologram.HologramWorldFlow.Nudge.RIGHT;
        var camera = mc.renderViewEntity == null ? mc.thePlayer : mc.renderViewEntity;
        int[] step = com.miaokatze.gtmb.hologram.HologramWorldFlow.nudgeOffset(camera.rotationYaw, direction);
        int x = anchor[0] + step[0], y = anchor[1] + step[1], z = anchor[2] + step[2];
        if (com.miaokatze.gtmb.hologram.HologramWorldFlow
            .worldPosition(x, y, z, Minecraft.getMinecraft().theWorld.getHeight())) {
            anchor = new int[] { x, y, z };
            lockGeneration++;
        }
    }

    boolean active() {
        return display != null;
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
        return lifetime.visible(now) ? display : null;
    }

    void reviewClosed(Submission frozen) {
        if (frozen.current(this, Minecraft.getMinecraft())) tick();
    }

    boolean locked() {
        return locked;
    }

    int[] anchor() {
        if (locked) return anchor == null ? null : anchor.clone();
        Minecraft client = Minecraft.getMinecraft();
        if (!currentContext(client)) return null;
        if (client.currentScreen != null || !holdsStartingTool(client)) return lastAim == null ? null : lastAim.clone();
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
        return carriedPivot == null ? localPivot(display) : carriedPivot.clone();
    }

    HologramPreviewPose previewPose() {
        return pose;
    }

    void rotateGl() {
        org.lwjgl.opengl.GL11.glTranslated(.5, .5, .5);
        int[] turns = pose.recipe();
        for (int i = turns.length - 1; i >= 0; i--)
            org.lwjgl.opengl.GL11.glRotatef(turns[i] == 1 ? 90 : -90, turns[i] == 1 ? 1 : 0, turns[i] == 0 ? 1 : 0, 0);
        int[] origin = pivot();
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
        clear();
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.theWorld == null || mc.thePlayer == null) return;
        nativeLease = prepared.pinNative();
        source = prepared;
        this.library = library;
        bind(mc, prepared.state);
        HologramClientRemoteNativePlacement.prepare(library, prepared, mc);
    }

    void installCarried(HologramState draft) {
        clear();
        carriedDraft = draft;
        var sample = draft.cells.get(0);
        carriedPivot = new int[] { sample.x - sample.dx, sample.y - sample.dy, sample.z - sample.dz };
        bind(Minecraft.getMinecraft(), draft);
    }

    private void bind(Minecraft mc, HologramState model) {
        world = mc.theWorld;
        connection = mc.getNetHandler();
        player = mc.thePlayer;
        toolSlot = mc.thePlayer.inventory.currentItem;
        ItemStack held = mc.thePlayer.getHeldItem();
        toolId = heldToolId(held);
        unlinkedTool = toolId.isEmpty() ? held : null;
        display = displayForPlacement(model, mc.thePlayer.dimension);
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
        if (!currentContext(mc) || carried()
            && (!HologramCarriedEditor.sameDraft(carriedDraft, HologramClient.state) || !holdsStartingTool(mc))) {
            clear();
            return;
        }
        if (!lifetime.observe(holdsStartingTool(mc), System.nanoTime())) clear();
    }

    private boolean holdsStartingTool(Minecraft client) {
        ItemStack held = client.thePlayer.getHeldItem();
        return com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector.isProjector(held)
            && client.thePlayer.inventory.currentItem == toolSlot
            && (toolId.isEmpty() ? held == unlinkedTool : toolId.equals(heldToolId(held)));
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
            && mc.thePlayer == player;
    }

    void turn(boolean vertical) {
        if (!active() || submitting) return;
        pose = pose.turn(vertical);
        lockGeneration++;
    }

    void use(boolean shift) {
        if (display == null || submitting) return;
        if (shift && locked) {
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
        } else if (carried()) {
            reviewCarried();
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
        if (submitting || !active() || !currentContext() || !holdsStartingTool(Minecraft.getMinecraft())) return;
        lastAim = anchor = aim.clone();
        locked = true;
        lockGeneration++;
    }

    boolean carried() {
        return carriedDraft != null;
    }

    void cancel() {
        if (carried() && HologramCarriedEditor.held(carriedDraft)) {
            HologramCarriedEditor.sendWorld("cancelBlueprintPlacement", new NBTTagCompound());
        }
        clear();
    }

    void quick() {
        Minecraft mc = Minecraft.getMinecraft();
        if (!carried() || submitting
            || mc.currentScreen != null
            || !HologramCarriedEditor.held(carriedDraft)
            || !HologramCarriedEditor.sameDraft(carriedDraft, HologramClient.state)) return;
        var visible = MiaoVisonLiteRenderer.lastWorldRenderWitness();
        int[] at = locked ? anchor : visible != null && visible.state == display ? visible.anchor() : null;
        if (at == null) {
            HologramClient.invalidCameraTarget();
            return;
        }
        var intent = new QuickIntent(
            display,
            lockGeneration,
            HologramClient.state.data.getLong("planRevision"),
            at[0],
            at[1],
            at[2],
            pose);
        if (HologramEditorPreferences.get(mc.mcDataDir)
            .quickControllerPlacementSuppressed()) submitQuick(intent, false);
        else new HologramQuickControllerScreen(intent).openFrom(null);
    }

    @Desugar
    record QuickIntent(HologramState display, long generation, long revision, int x, int y, int z,
        HologramPreviewPose pose) {

        boolean current(HologramLocalPlacement owner) {
            HologramState server = HologramClient.state;
            return owner.display == display && owner.lockGeneration == generation
                && !owner.submitting
                && owner.currentContext()
                && owner.holdsStartingTool(Minecraft.getMinecraft())
                && owner.carried()
                && HologramCarriedEditor.held(owner.carriedDraft)
                && HologramCarriedEditor.sameDraft(owner.carriedDraft, server)
                && server.data.getLong("planRevision") == revision
                && server.data.getBoolean("virtualPlacement");
        }
    }

    void submitQuick(QuickIntent intent, boolean remember) {
        if (!intent.current(this)) return;
        var request = new NBTTagCompound();
        request.setInteger("x", intent.x());
        request.setInteger("y", intent.y());
        request.setInteger("z", intent.z());
        request.setIntArray(
            "previewPose",
            intent.pose()
                .recipe());
        anchor = new int[] { intent.x(), intent.y(), intent.z() };
        locked = true;
        if (remember) HologramEditorPreferences.get(Minecraft.getMinecraft().mcDataDir)
            .suppressQuickControllerPlacement();
        sendCarriedIntent("quickControllerPlacement", request);
    }

    private void reviewCarried() {
        Submission frozen = freeze(reviewOptions());
        if (frozen == null || !frozen.current() || !HologramCarriedEditor.held(carriedDraft)) return;
        sendCarriedIntent("reviewControllerPlacement", frozen.intent());
    }

    private void sendCarriedIntent(String op, NBTTagCompound request) {
        reviewIntent = ++lockGeneration;
        request.setLong("intentId", reviewIntent);
        submitting = true;
        HologramCarriedEditor.sendWorld(op, request);
    }

    void carriedSnapshot(HologramState state) {
        if (!carried()) return;
        if (!HologramCarriedEditor.sameDraft(carriedDraft, state) || !state.data.getBoolean("virtualPlacement")
            || state.data.getBoolean("blueprintAwaitingConfirmation")
            || state.data.getInteger("job") == 1) clear();
        else if (submitting && state.data.getLong("controllerIntentId") == reviewIntent
            && !state.data.getBoolean("placementValidating")
            && !state.data.getBoolean("controllerQuickPending")) submitting = false;
    }

    boolean submitFrozen(Submission submission, boolean direct) {
        if (submitting || !submission.current()) return false;
        submitting = library.submitLocalPlacement(submission, direct);
        return submitting;
    }

    void retry() {
        submitting = false;
        if (source != null && currentContext())
            HologramClientRemoteNativePlacement.prepare(library, source, Minecraft.getMinecraft());
    }

    /** A settled task may change only the exact projection frozen for that submission. */
    void finish(Submission submission, boolean retire) {
        if (!submission.owns(this)) return;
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
        if (display != null) HologramRenderer.releaseWorldFor(display);
        if (source != null) HologramClientRemoteNativePlacement.release(source);
        display = carriedDraft = null;
        carriedPivot = null;
        reviewIntent = 0;
        lifetime = new HologramHeldProjectionLifetime();
        toolSlot = -1;
        toolId = "";
        unlinkedTool = null;
        source = null;
        library = null;
        if (nativeLease != null) {
            nativeLease.close();
            nativeLease = null;
        }
        world = connection = player = null;
        locked = submitting = false;
        lockGeneration++;
        anchor = null;
        lastAim = null;
        pose = new HologramPreviewPose();
        for (com.miaokatze.gtmb.hologram.HologramWorldFlow.KeyRepeat key : nudgeKeys) key.sample(false, false, true, 0);
    }
}
