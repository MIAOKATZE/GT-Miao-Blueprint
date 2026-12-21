// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;
import net.minecraft.util.MovingObjectPosition;

import com.miaokatze.gtmb.hologram.HologramControllerFormation;
import com.miaokatze.gtmb.hologram.HologramLocalControllerCapture;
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
    final HologramClientStockNative.DeclarationSite declaration;
    final HologramClientStockNative.Context context;
    final HologramScreen screen;
    final int x, y, z, side;
    final long formation;
    Page page = Page.OVERVIEW;
    boolean dirty;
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
        if (!idleInput()) return false;
        var mc = Minecraft.getMinecraft();
        if (hit == null || mc.theWorld == null
            || mc.thePlayer == null
            || !mc.theWorld.blockExists(hit.blockX, hit.blockY, hit.blockZ)) return false;
        var tile = mc.theWorld.getTileEntity(hit.blockX, hit.blockY, hit.blockZ);
        if (!HologramLocalControllerCapture.supports(tile)) return false;
        var site = HologramClientStockNative.DeclarationSite.read(mc.theWorld, tile);
        if (site == null || !site.current(mc.theWorld)) return false;
        if (active != null && active.current() && active.declaration.equals(site)) return true;
        if (!near(mc, hit.blockX, hit.blockY, hit.blockZ)) {
            HologramClient.selectionNotice(tr("far", "靠近现场控制器后再点选，当前投影未改动。"));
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

    boolean current() {
        var mc = Minecraft.getMinecraft();
        return mc != null && context != null
            && context.same(HologramClientStockNative.context(mc))
            && (mc.currentScreen == null || HologramFieldScreen.retainsSite()
                || mc.currentScreen instanceof HologramIsoMaterialReviewScreen review && review.site() == this
                || HologramIsometricCamera.INSTANCE.active())
            && !mc.thePlayer.isDead
            && near(mc, x, y, z)
            && screen.siteToolCurrent()
            && declaration.current(mc.theWorld)
            && declaration.controller().xCoord == x
            && declaration.controller().yCoord == y
            && declaration.controller().zCoord == z
            && HologramControllerFormation.revision(declaration.controller()) == formation;
    }

    static boolean hasTarget() {
        return active != null;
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
        if (!s.current()) {
            clear(true);
            return;
        }
        if (mc.currentScreen != null && !HologramFieldScreen.open()) return;
        if (!idleInput()) {
            clear(true);
            return;
        }
        s.screen.advanceIsoSitePreview();
        var shown = s.displayed();
        s.difference.step(mc.theWorld, shown);
        s.impact.step(shown);
    }

    static void clear(boolean notify) {
        var s = active;
        active = null;
        if (s == null) return;
        s.screen.retireIsoSitePreview();
        if (notify) HologramClient.selectionNotice(tr("invalid", "现场或手持投影仪已变化，未执行施工。"));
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
        if (!current() || !screen.siteReady()) return null;
        var target = screen.ui.session.state();
        return !target.cells.isEmpty() && sameAnchor(target.data, context.dimension(), x, y, z, declaration.facing())
            ? target
            : null;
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
        var s = get();
        if (s == null || reader() != s.screen) return false;
        var target = s.displayed();
        if (target != null && enabled) {
            HologramRenderer.world(target, partialTicks);
            HologramIsoSiteOverlay.draw(s, partialTicks);
        }
        // Even while a new observation is in flight, never show an unrelated retained controller.
        return true;
    }

    void openReview() {
        if (editor.pending()) {
            HologramClient.selectionNotice(tr("unapplied", "请先应用信道或仓室的选择，再核对材料。"));
            return;
        }
        if (!editable()) {
            HologramClient.selectionNotice(tr("readonly", "尚无可信可编辑的现场，请重新核对。"));
            return;
        }
        var client = Minecraft.getMinecraft();
        if (client.currentScreen != null && !HologramFieldScreen.open()) return;
        HologramFieldScreen.review(() -> new HologramIsoMaterialReviewScreen(this).openFrom(client.currentScreen));
    }

    static String tr(String key, String fallback, Object... args) {
        return HologramUiText.projectorOr("native.iso.site." + key, fallback, args);
    }
}
