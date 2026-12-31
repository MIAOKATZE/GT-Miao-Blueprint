// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;
import net.minecraft.util.MovingObjectPosition;

import com.miaokatze.gtmb.hologram.HologramControllerFormation;
import com.miaokatze.gtmb.hologram.HologramLocalControllerCapture;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Phase;
import com.miaokatze.gtmb.hologram.HologramWorldFlow;

/** A camera inspection owns a real installed controller, never a stack or a synthetic placement. */
final class HologramIsoSite {

    enum Page {
        OVERVIEW,
        CHANNEL,
        HATCH,
        DIFFERENCE
    }

    private static HologramIsoSite active;
    private final HologramLockedProjectionLifetime lifetime = new HologramLockedProjectionLifetime();
    final HologramClientStockNative.DeclarationSite declaration;
    final HologramClientStockNative.Context context;
    final HologramScreen screen;
    final int x, y, z, side;
    final long formation;
    Page page = Page.OVERVIEW;
    boolean dirty;
    private String result = "";
    private Phase resultPhase;
    final HologramIsoSiteEditor editor = new HologramIsoSiteEditor(this);
    final HologramIsoSiteDifference difference = new HologramIsoSiteDifference();
    final HologramIsoSiteImpact impact = new HologramIsoSiteImpact();

    private HologramIsoSite(Minecraft mc, HologramClientStockNative.DeclarationSite site, MovingObjectPosition hit) {
        declaration = site;
        context = HologramClientStockNative.context(mc);
        x = hit.blockX;
        y = hit.blockY;
        z = hit.blockZ;
        side = hit.sideHit;
        formation = HologramControllerFormation.revision(site.controller());
        screen = HologramScreen.isoSiteController(site.controller(), context.dimension(), side);
        lifetime.start(System.nanoTime());
    }

    static boolean idleInput() {
        return HologramClient.worldStage() == HologramWorldFlow.Stage.WORKSPACE && !HologramClient.blueprintInputBusy()
            && !HologramCutClient.INSTANCE.active()
            && HologramCutClient.INSTANCE.mode() == HologramCutInput.Mode.BLUEPRINT
            && !HologramAdjust.INSTANCE.active()
            && !HologramIsoStructure.INSTANCE.active()
            && !HologramBackgroundTasks.busy();
    }

    static boolean select() {
        var mc = Minecraft.getMinecraft();
        if (!idleInput() || mc.currentScreen != null || !HologramIsometricCamera.INSTANCE.active()) return false;
        return selectTarget(HologramIsometricCamera.INSTANCE.hit());
    }

    static boolean selectTarget(net.minecraft.util.MovingObjectPosition hit) {
        if (!idleInput() || HologramLocalPlacement.INSTANCE.active() && HologramLocalPlacement.INSTANCE.locked())
            return false;
        var mc = Minecraft.getMinecraft();
        if (hit == null || mc.theWorld == null
            || mc.thePlayer == null
            || !mc.theWorld.blockExists(hit.blockX, hit.blockY, hit.blockZ)) return false;
        var tile = mc.theWorld.getTileEntity(hit.blockX, hit.blockY, hit.blockZ);
        if (!HologramLocalControllerCapture.supports(tile)) return false;
        var site = HologramClientStockNative.DeclarationSite.read(mc.theWorld, tile);
        if (site == null || !site.current(mc.theWorld)) return false;
        if (active != null && active.current() && active.declaration.equals(site)) {
            active.interacted();
            return true;
        }
        if (!near(mc, hit.blockX, hit.blockY, hit.blockZ)) {
            HologramClient.selectionNotice(tr("far", "靠近控制器，再点选它。"));
            return true;
        }
        if (active != null && active.current() && (active.dirty || active.editor.pending())) {
            HologramClient.selectionNotice(tr("draft", "请先核对当前草案，或退出现场后再选择另一台。"));
            return true;
        }
        var next = new HologramIsoSite(mc, site, hit);
        clear(false);
        active = next;
        return true;
    }

    static boolean near(double distanceSquared, double reach) {
        return reach > 0 && Double.isFinite(reach)
            && Double.isFinite(distanceSquared)
            && distanceSquared >= 0
            && distanceSquared <= reach * reach;
    }

    static boolean near(Minecraft mc, int x, int y, int z) {
        if (mc.thePlayer == null || mc.playerController == null) return false;
        double dx = x + .5 - mc.thePlayer.posX,
            dy = y + .5 - (mc.thePlayer.boundingBox.minY + mc.thePlayer.getEyeHeight()),
            dz = z + .5 - mc.thePlayer.posZ;
        return near(dx * dx + dy * dy + dz * dz, mc.playerController.getBlockReachDistance());
    }

    enum Presence {
        PRESENT,
        UNLOADED,
        INVALID
    }

    Presence presence(Minecraft mc) {
        if (!sameWorld(mc)) return Presence.INVALID;
        if (!mc.theWorld.blockExists(x, y, z)) return Presence.UNLOADED;
        return sameController(mc) ? Presence.PRESENT : Presence.INVALID;
    }

    private boolean sameWorld(Minecraft mc) {
        return context != null && context.same(HologramClientStockNative.context(mc)) && !mc.thePlayer.isDead;
    }

    private boolean sameController(Minecraft mc) {
        return declaration.controller().xCoord == x && declaration.controller().yCoord == y
            && declaration.controller().zCoord == z
            && declaration.current(mc.theWorld)
            && HologramControllerFormation.revision(declaration.controller()) == formation;
    }

    /** Readiness for interaction, not the lifetime of the retained client geometry. */
    boolean current() {
        var mc = Minecraft.getMinecraft();
        return lifetime.visible(System.nanoTime()) && sameWorld(mc)
            && (mc.currentScreen == null || HologramFieldScreen.retainsSite()
                || mc.currentScreen instanceof HologramIsoMaterialReviewScreen review && review.site() == this
                || HologramIsometricCamera.INSTANCE.active())
            && near(mc, x, y, z)
            && (screen.siteToolCurrent() || HologramFieldScreen.emptyDraft() && screen.storedProjector() != null)
            && sameController(mc);
    }

    /** A first-person picker may inspect this display off-hand. It is never a material/editor owner. */
    static HologramState retainedDisplay() {
        return active == null ? null : active.displayed();
    }

    static HologramIsoSiteDifference differenceFor(HologramState state) {
        return active != null && active.difference.covers(state) ? active.difference : null;
    }

    /** 6F: renew only the exact geometry which received an accepted gesture, never on gaze/render. */
    static boolean interacted(HologramState expected) {
        return expected != null && expected == retainedDisplay() && active.interacted();
    }

    private boolean interacted() {
        var mc = Minecraft.getMinecraft();
        return active == this && presence(mc) == Presence.PRESENT && lifetime.interact(System.nanoTime());
    }

    /** The stock transport has already matched the request. A mere ACK or partial stop is not completion. */
    static void constructionReply(HologramScreen owner, Phase phase) {
        if (phase == Phase.COMPLETE && owns(owner)) clear(false);
    }

    /** Keep the actual receipt on its own preview only. Never derive skipped counts from a client scan. */
    static void rememberResult(HologramScreen owner, Phase phase, String status) {
        if (!owns(owner)) return;
        active.result = phase == Phase.COMPLETE ? "" : status;
        active.resultPhase = phase;
    }

    static String result() {
        return !ownsGuide() || active.screen.stockNativePending() ? "" : active.result;
    }

    static Phase resultPhase() {
        return active == null ? null : active.resultPhase;
    }

    static boolean hatchAt(HologramState state, HologramAdjustPick.Pick hit) {
        int rank = new HologramRenderGeometry(state).ordinalAt(hit.x, hit.y, hit.z);
        return rank >= 0 && HologramLocalControllerEdits.isNativeHatch(state.cells.get(rank).targetStack);
    }

    static boolean canEditEmpty() {
        return active != null && active.screen.storedProjector() != null && active.displayed() != null;
    }

    static boolean interactCell(HologramState state, HologramAdjustPick.Pick hit, boolean hatch) {
        var site = active;
        var mc = Minecraft.getMinecraft();
        if (site == null || state == null
            || state != site.displayed()
            || !near(mc, site.x, site.y, site.z)
            || !mc.thePlayer.capabilities.allowEdit
            || !mc.theWorld.canMineBlock(mc.thePlayer, site.x, site.y, site.z)
            || !mc.thePlayer.canPlayerEdit(site.x, site.y, site.z, site.side, mc.thePlayer.getHeldItem())
            || site.screen.nativeControllerState()
                .formedReadOnly())
            return false;
        int rank = new HologramRenderGeometry(state).ordinalAt(hit.x, hit.y, hit.z);
        if (rank < 0 || state.cells.get(rank).anchor) return false;
        if (!hatch) {
            if (!site.editable()) return false;
            if (!HologramFieldScreen.open()) HologramFieldScreen.begin();
            if (!HologramFieldScreen.open()) return false;
            site.editor.action(HologramDockFace.Action.SITE_HATCH);
            site.editor.pickRank(rank, 0, 0, 0);
            site.editor.cancel();
        } else if (site.editor.pending()) {
            HologramClient.selectionNotice(tr("unapplied", "请先应用信道或仓室的选择，再核对材料。"));
        } else {
            try {
                var before = site.screen.isoSiteSettings();
                if (!site.screen.reviseHeldHatch(state, rank, mc.thePlayer.getHeldItem()))
                    throw HologramIsoDeclaration.invalidChoice();
                if (!site.screen.heldPending()) site.editor.rememberDirect(before);
                site.dirty = true;
                site.impact.begin(state);
                site.interacted();
            } catch (java.io.IOException | RuntimeException unavailable) {
                HologramWorldTools.reject(state, hit);
                HologramClient.selectionNotice(tr("recheck", "候选或现场已变化，请重新选择。"));
            }
        }
        return true;
    }

    static boolean hasTarget() {
        return active != null;
    }

    /** A parked preview can be dismissed even outside block reach. Never use this to grant editing. */
    static boolean ownsGuide() {
        return active != null && idleInput() && !HologramLibraryClient.INSTANCE.quickInProgress();
    }

    /** Esc releases only the client preview. Reach, the selected slot and jobs govern interaction, not release. */
    static boolean dismiss() {
        if (active == null) return false;
        clear(false);
        return true;
    }

    static boolean outOfReach() {
        return active != null && !near(Minecraft.getMinecraft(), active.x, active.y, active.z);
    }

    enum Guide {
        NONE,
        DISTANT,
        TOOL,
        PREPARING,
        PENDING,
        READ_ONLY,
        READY
    }

    static Guide guideState() {
        if (!ownsGuide()) return Guide.NONE;
        var site = get();
        if (site == null) return outOfReach() ? Guide.DISTANT : Guide.TOOL;
        if (site.editor.pending()) return Guide.PENDING;
        if (!site.screen.siteReady()) return Guide.PREPARING;
        return site.editable() ? Guide.READY : Guide.READ_ONLY;
    }

    static void guide(java.util.List<String> lines, boolean panel) {
        var state = guideState();
        if (state == Guide.NONE) return;
        if (result().isEmpty()) {
            var frame = active.screen.siteFrame();
            String name = frame == null ? "" : frame.data.getString("title");
            String label = HologramUiText.projectorOr("view.onsite", "In-place preview");
            lines.add(
                com.miaokatze.miaokatzecore.api.ui.hud.MiaoTopHUD.Tone.TITLE
                    .paint(name.isEmpty() ? label : name + " · " + label));
        }
        String warning = switch (state) {
            case DISTANT -> HologramClient.text("guide.siteFar", "Move closer to the controller to check materials");
            case TOOL -> HologramClient.text("guide.siteTool", "Check the active projector and controller");
            case PREPARING -> HologramClient.text("guide.preparing", "Preparing preview…");
            case PENDING -> tr("unapplied", "Apply your channel or hatch changes before checking materials.");
            case READ_ONLY -> HologramClient.text("guide.siteReadOnly", "This preview is read-only");
            default -> "";
        };
        if (!warning.isEmpty())
            lines.add(com.miaokatze.miaokatzecore.api.ui.hud.MiaoTopHUD.Tone.WARNING.paint(warning));
        if (panel) return;
        if (state == Guide.READY) lines
            .add(HologramClient.text("guide.siteRetained", "Shift+right-click: check materials · Esc: leave preview"));
        else lines.add(HologramClient.text("guide.siteExit", "Esc: leave preview"));
        if (get() != null) HologramIsometricCamera.INSTANCE.guide(lines);
    }

    static HologramIsoSite get() {
        return active != null && active.current() ? active : null;
    }

    static boolean owns(HologramScreen view) {
        return active != null && active.screen == view;
    }

    static HologramScreen reader() {
        var s = get();
        if (s == null) return null;
        var current = Minecraft.getMinecraft().currentScreen;
        return current == null || HologramFieldScreen.open()
            || current instanceof HologramIsoMaterialReviewScreen review && review.site() == s ? s.screen : null;
    }

    static void tick() {
        var s = active;
        if (s == null) return;
        var mc = Minecraft.getMinecraft();
        if (s.presence(mc) == Presence.INVALID) {
            clear(true); // A changed tile is invalid. An unloaded chunk is unknown, not proof of destruction.
            return;
        }
        if (s.screen.heldPending()) {
            var before = s.screen.isoSiteSettings();
            s.screen.advanceHeldPlan(s.presence(mc) == Presence.PRESENT && near(mc, s.x, s.y, s.z));
            if (!s.screen.heldPending() && before != null
                && !HologramScreen.sameControllerTargetInput(before, s.screen.isoSiteSettings()))
                s.editor.rememberDirect(before);
        }
        boolean protectedWork = HologramFieldScreen.open() || s.screen.stockNativePending()
            || mc.currentScreen instanceof HologramIsoMaterialReviewScreen review && review.site() == s
            || (s.page == Page.CHANNEL || s.page == Page.HATCH) && HologramDock.INSTANCE.visible() && s.current();
        switch (s.lifetime.tick(System.nanoTime(), protectedWork)) {
            case RELEASE -> {
                clear(false);
                return;
            }
            case WARN -> HologramLockedProjectionLifetime.warn(mc);
            default -> {}
        }
        // Away from the real tool/reach, keep only the last verified geometry, not a background observation.
        if (!s.current() || mc.currentScreen != null && !HologramFieldScreen.open() || !idleInput()) return;
        s.screen.advanceIsoSitePreview();
        var shown = s.displayed();
        s.difference.step(mc.theWorld, shown);
        s.impact.step(shown);
    }

    static void clear(boolean notify) {
        var s = active;
        active = null;
        if (s == null) return;
        s.lifetime.end();
        s.screen.retireIsoSitePreview();
        if (notify) HologramClient.selectionNotice(tr("retired", "玩家、世界或控制器已变化，现场投影已收起。"));
    }

    boolean editable() {
        var mc = Minecraft.getMinecraft();
        return current() && mc.thePlayer.capabilities.allowEdit
            && mc.theWorld.canMineBlock(mc.thePlayer, x, y, z)
            && mc.thePlayer.canPlayerEdit(x, y, z, side, mc.thePlayer.getHeldItem())
            && screen.siteReady()
            && !screen.nativeControllerState()
                .formedReadOnly();
    }

    HologramState displayed() {
        var mc = Minecraft.getMinecraft();
        if (presence(mc) != Presence.PRESENT || !lifetime.visible(System.nanoTime())) return null;
        return preparedDisplay();
    }

    private HologramState preparedDisplay() {
        var target = screen.siteFrame();
        return target != null && !target.cells.isEmpty()
            && sameAnchor(target.data, context.dimension(), x, y, z, declaration.facing()) ? target : null;
    }

    static boolean sameAnchor(net.minecraft.nbt.NBTTagCompound d, int dimension, int x, int y, int z, int facing) {
        return d != null && d.getBoolean("localStandardController")
            && !d.getBoolean("virtual")
            && d.hasKey("dimension", 3)
            && d.getInteger("dimension") == dimension
            && d.hasKey("x", 3)
            && d.getInteger("x") == x
            && d.hasKey("y", 3)
            && d.getInteger("y") == y
            && d.hasKey("z", 3)
            && d.getInteger("z") == z
            && d.hasKey("facing", 3)
            && d.getInteger("facing") == facing;
    }

    String summary() {
        var target = displayed();
        if (target == null) return screen.nativeStatusCaption();
        return difference.caption();
    }

    static boolean render(boolean enabled, float partialTicks) {
        var s = active;
        if (s == null || !s.lifetime.visible(System.nanoTime())) return false;
        var mc = Minecraft.getMinecraft();
        if (s.presence(mc) != Presence.PRESENT || mc.currentScreen != null && !HologramFieldScreen.open()
            && !(mc.currentScreen instanceof HologramIsoMaterialReviewScreen review && review.site() == s))
            return false;
        var target = s.preparedDisplay();
        if (target != null && enabled) {
            HologramRenderer.world(target, partialTicks);
            HologramIsoSiteOverlay.draw(s, partialTicks);
        }
        // Even while a new observation is in flight, never show an unrelated retained controller.
        return true;
    }

    void openReview() {
        if (!screen.siteToolCurrent()) return;
        if (editor.pending()) {
            HologramClient.selectionNotice(tr("unapplied", "请先应用信道或仓室的选择，再核对材料。"));
            return;
        }
        if (!editable()) {
            HologramClient.selectionNotice(tr("readonly", "重新核对控制器后再编辑。"));
            return;
        }
        var client = Minecraft.getMinecraft();
        if (client.currentScreen != null && !HologramFieldScreen.open()) return;
        interacted();
        HologramFieldScreen.review(() -> new HologramIsoMaterialReviewScreen(this).openFrom(client.currentScreen));
    }

    static String tr(String key, String fallback, Object... args) {
        return HologramUiText.projectorOr("native.iso.site." + key, fallback, args);
    }
}
