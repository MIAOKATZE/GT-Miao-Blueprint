// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;

import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraftforge.common.util.ForgeDirection;

import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.screen.viewport.LocatedWidget;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.client.hologram.HologramDockFace.Action;
import com.miaokatze.gtmb.hologram.HologramMaterialQuote;
import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.gtmb.util.ServerTaskScheduler;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;

/**
 * Tenth gallery chapter. Only fixtures/readback run on the server. All ISO interactions go through Core mouse events.
 */
public final class HologramIsoSiteProbe implements AutoCloseable {

    private final Minecraft mc = Minecraft.getMinecraft();
    private final HologramIsometricCamera camera = HologramIsometricCamera.INSTANCE;
    private final HologramDock dock = HologramDock.INSTANCE;
    private final HologramIsoPointer pointer;
    private final HologramIsoSiteRig rig;
    private final JsonObject log = new JsonObject();
    private CompletableFuture<JsonObject> future;
    private HologramIsoSite site;
    private CameraFrame entered, quotePose, restoredLayoutFrame;
    private HologramState before, afterChannel;
    private HologramScreen abandoned;
    private NBTTagCompound ordinaryWitness;
    private String cleanDifferenceTip;
    private int dragFrames, stage, groups, coilValue, models, clickX, clickY;
    private long since = System.nanoTime(), pause;
    private int wheelSteps, navX, navY, navShift, savedGuiScale = -1, beforeCompactWidth, beforeCompactHeight;
    private double initialHalfWidth, initialYaw;
    private boolean mounted, closed, invalidated, framedQuote, checkedUntouchedTabs, abandonedA, paidPass;
    private HologramState reviewedPlan;
    private int reviewAttempts;
    private boolean openedFrame;

    HologramIsoSiteProbe(JsonObject result) throws Exception {
        require(
            mc.isIntegratedServerRunning() && HologramIsoProjectionProbe.rendering() && mc.currentScreen == null,
            "Expected private focused integrated host");
        result.add("physicalSite", log);
        rig = new HologramIsoSiteRig(mc.thePlayer.getUniqueID());
        pointer = new HologramIsoPointer(log);
        future = server(rig::stage);
        cpw.mods.fml.common.FMLCommonHandler.instance()
            .bus()
            .register(this);
    }

    // SDL polls real buttons every frame. Send the held synthetic motion on every game tick too,
    // so the camera sees the same physical button until the recorded release.
    @cpw.mods.fml.common.eventhandler.SubscribeEvent
    public void holdDrag(cpw.mods.fml.common.gameevent.TickEvent.ClientTickEvent event)
        throws ReflectiveOperationException {
        if (dragFrames > 0 && event.phase == cpw.mods.fml.common.gameevent.TickEvent.Phase.END
            && HologramIsoProjectionProbe.inputFocused()) pointer.event(-1, false, 0);
    }

    private static <T> CompletableFuture<T> server(Callable<T> fn) {
        var f = new CompletableFuture<T>();
        ServerTaskScheduler.scheduleServerTask(() -> {
            try {
                f.complete(fn.call());
            } catch (Throwable e) {
                f.completeExceptionally(e);
            }
        });
        return f;
    }

    private String next(int i, String shot) {
        stage = i;
        since = System.nanoTime();
        pause = since + 320_000_000L;
        log.addProperty("stage", i);
        System.out.println("GTMB_ISO physical-site " + i);
        return shot;
    }

    private int[] projected(CameraFrame f, double x, double y, double z) {
        var p = f.project(x, y, z);
        return new int[] { (int) ((1 + p.ndcX()) * f.scaledWidth() / 2),
            (int) ((1 - p.ndcY()) * f.scaledHeight() / 2) };
    }

    private void click(CameraFrame frame, int x, int y) throws Exception {
        pointer.gui(frame, x, y);
        pointer.worldButton(true);
        pointer.worldButton(false);
    }

    private boolean button(CameraFrame frame, Action a) throws Exception {
        if (frame == null) return false;
        if (!dock.visible() || !dock.face()
            .enabled(a)) return false;
        pointer.dockPoint(frame, a);
        pointer.event(0, true, 0);
        require(WorldCameraHooks.pointerCaptured(), "HUD click missed: " + a);
        pointer.event(0, false, 0);
        require(!WorldCameraHooks.pointerCaptured(), "HUD click leaked to the world");
        return true;
    }

    private boolean paletteButton(CameraFrame frame, int x, int y) throws Exception {
        if (frame == null || !HologramChoicePanel.INSTANCE.contains(x, y)) return false;
        pointer.gui(frame, x, y);
        pointer.event(0, true, 0);
        require(WorldCameraHooks.pointerCaptured(), "Left palette did not capture the click");
        pointer.event(0, false, 0);
        require(!WorldCameraHooks.pointerCaptured(), "Left palette kept the pointer");
        return true;
    }

    private boolean paletteRow(CameraFrame frame, int index) throws Exception {
        var panel = HologramChoicePanel.INSTANCE;
        int y = panel.rowY(index);
        if (y < 0) {
            paletteButton(frame, panel.pageX(y == -2), panel.applyY());
            return false;
        }
        return y > 0 && paletteButton(frame, panel.centerX(), y);
    }

    private boolean pickAnchor(CameraFrame f) throws Exception {
        return pickAnchor(f, HologramIsoSiteRig.X, HologramIsoSiteRig.Z);
    }

    private boolean pickB(CameraFrame f) throws Exception {
        return pickAnchor(f, HologramIsoSiteRig.BX, HologramIsoSiteRig.BZ);
    }

    private boolean pickAnchor(CameraFrame f, int x, int z) throws Exception {
        if (f == null) return false;
        int[] p = projected(f, x + .5, HologramIsoSiteRig.Y + .5, z + .5);
        if (dock.contains(p[0], p[1])) return false;
        pointer.gui(f, p[0], p[1]);
        var nativeHit = camera.hit();
        if (nativeHit == null || nativeHit.blockX != x
            || nativeHit.blockY != HologramIsoSiteRig.Y
            || nativeHit.blockZ != z) return false;
        click(f, p[0], p[1]);
        return true;
    }

    String advance() throws Exception {
        if (System.nanoTime() < pause) return null;
        if (System.nanoTime() - since > 30_000_000_000L) throw new IllegalStateException(
            "Physical site stage " + stage
                + " timed out: "
                + (site == null ? "no bound site" : site.screen.nativeStatusCaption()));
        var f = camera.navigationFrame();
        switch (stage) {
            case 0 -> {
                if (!future.isDone()) return null;
                log.add("initialWorld", future.get());
                mounted = true;
                return next(1, null);
            }
            case 1 -> {
                var t = mc.theWorld.getTileEntity(HologramIsoSiteRig.X, HologramIsoSiteRig.Y, HologramIsoSiteRig.Z);
                if (t == null || !mc.thePlayer.capabilities.allowEdit
                    || mc.thePlayer.getDistanceSqToEntity(mc.thePlayer) != 0
                    || mc.thePlayer
                        .getDistanceSq(HologramIsoSiteRig.X + .5, HologramIsoSiteRig.Y + .5, HologramIsoSiteRig.Z + .5)
                        > 23)
                    return null;
                if (!camera.active()) camera.openFromKey();
                return next(2, null);
            }
            case 2 -> {
                if (f == null || camera.transitioning() || !pickAnchor(f)) return null;
                entered = f;
                return next(3, null);
            }
            case 3 -> {
                site = HologramIsoSite.get();
                if (site == null || !site.editable() || site.displayed() == null) return null;
                require(
                    site.declaration.facing() == log.getAsJsonObject("initialWorld")
                        .get("extendedFacing")
                        .getAsInt(),
                    "Wrong orientation");
                // Capture a server-verified, populated projection, not the press frame while chunks load.
                // One real, temporary restriction on the isolated survival player. Do not forge the client flag.
                next(37, "site-picked");
                pause = since + 750_000_000L;
                return "site-picked";
            }
            case 37 -> {
                future = server(rig::restrictToAdventure);
                return next(33, null);
            }
            case 33 -> {
                if (!future.isDone()) return null;
                var restricted = future.get();
                if (mc.thePlayer.capabilities.allowEdit || dock.face().siteCanEdit) return null;
                require(
                    site.current() && !site.editable()
                        && !dock.face()
                            .enabled(Action.SITE_REVIEW),
                    "Adventure player could still edit or quote the site");
                var face = dock.face();
                int x = dock.x() + face.left(Action.SITE_REVIEW) + face.width(Action.SITE_REVIEW) / 2;
                int y = dock.y() + face.top(Action.SITE_REVIEW) + face.height(Action.SITE_REVIEW) / 2;
                require(face.hit(x - dock.x(), y - dock.y()) == Action.SITE_REVIEW, "Wrong read-only click target");
                pointer.gui(f, x, y);
                pointer.event(0, true, 0);
                require(WorldCameraHooks.pointerCaptured(), "Disabled site button leaked a world press");
                pointer.event(0, false, 0);
                require(
                    mc.currentScreen == null && camera.active() && !WorldCameraHooks.pointerCaptured(),
                    "Disabled site button opened a quote or leaked the release");
                log.add("permissionDenied", restricted);
                next(38, "site-readonly");
                pause = since + 750_000_000L;
                return "site-readonly";
            }
            case 38 -> {
                future = server(rig::returnToOriginalSurvival);
                return next(34, null);
            }
            case 34 -> {
                if (!future.isDone()) return null;
                var restored = future.get();
                require(
                    restored.get("solids")
                        .getAsInt() == 1
                        && restored.get("controllerInventory")
                            .getAsInt() == 0,
                    "Attempting a restricted operation changed the site");
                if (!mc.thePlayer.capabilities.allowEdit || !site.editable() || !dock.face().siteCanEdit) return null;
                log.add("permissionRestored", restored);
                return next(28, null);
            }
            case 28 -> {
                if (!button(f, Action.SITE_LEAVE)) return null;
                require(
                    HologramIsoSite.get() == null && camera.active(),
                    "Leave did not release the site independently");
                return next(4, "site-return");
            }
            case 4 -> {
                if (!pickAnchor(f)) return null;
                return next(5, null);
            }
            case 5 -> {
                site = HologramIsoSite.get();
                if (site == null || !site.editable() || site.displayed() == null) return null;
                if (!invalidated) {
                    future = server(() -> rig.turnFixture(net.minecraftforge.common.util.ForgeDirection.NORTH));
                    return next(30, null);
                }
                if (!button(f, Action.SITE_CHANNEL)) return null;
                before = site.displayed();
                require(
                    defaultCoils(before) == 16 && explicitHatches(before) == 0,
                    "A opened with someone else's options instead of its own initial plan");
                if (paidPass) log.add("AReenteredPlan", recordPlan(before));
                groups = models = 0;
                return next(checkedUntouchedTabs ? 6 : 47, "site-channel");
            }
            case 6 -> {
                var cap = (net.minecraft.nbt.NBTTagCompound) invoke(site.editor, "capability");
                if (cap == null || !cap.getString("id")
                    .equals("coil")) {
                    require(groups++ < 50, "No editable coil group on physical EBF");
                    var caps = site.displayed().data.getTagList("capabilities", 10);
                    for (int i = 0; i < caps.tagCount(); i++) if ("coil".equals(
                        caps.getCompoundTagAt(i)
                            .getString("id"))) {
                                paletteRow(f, i);
                                break;
                            }
                    return null;
                }
                if (!site.editable()) return null;
                int value = cap.getInteger("current");
                if (!log.has("initialCoil")) log.addProperty("initialCoil", value);
                if (value != 3) {
                    var panel = HologramChoicePanel.INSTANCE;
                    int row = site.editor.selected(true), y = panel.rowY(row);
                    if (y < 0) paletteRow(f, row);
                    else if (y > 0) paletteButton(f, panel.channelX(value > 3 ? -1 : 1), y);
                    return null;
                }
                coilValue = 3;
                log.addProperty("requestedCoil", coilValue);
                return next(8, null);
            }
            case 8 -> {
                afterChannel = site.displayed();
                if (afterChannel == null || afterChannel == before || !site.editable()) return null;
                if (!afterChannel.data.getCompoundTag("channels")
                    .hasKey("coil", 3)
                    || afterChannel.data.getCompoundTag("channels")
                        .getInteger("coil") != coilValue)
                    return null;
                var projected = new HologramRenderGeometry(afterChannel);
                int diff = 0;
                for (var c : before.cells) {
                    if (c.anchor) continue;
                    int idx = projected.ordinalAt(c.x, c.y, c.z);
                    if (idx < 0 || idx >= afterChannel.cells.size()) continue;
                    var newCell = afterChannel.cells.get(idx);
                    if (c.block(false) != newCell.block(false) || c.wantMeta != newCell.wantMeta
                        || c.targetStack != null && newCell.targetStack != null
                            && !c.targetStack.isItemEqual(newCell.targetStack))
                        diff++;
                }
                require(diff == 16, "The changed EBF coil group must cover its two whole rings; received " + diff);
                log.addProperty("groupChangedCells", diff);
                return next(27, "site-group-applied");
            }
            case 27 -> {
                if (!button(f, Action.SITE_HATCH)) return null;
                return next(9, null);
            }
            case 9 -> {
                if (f == null || !pickVisibleHatch(f)) return null;
                return next(10, "site-cell");
            }
            case 10 -> {
                var intended = HologramIsoSiteRig.INTENDED_HATCH;
                var model = (net.minecraft.item.ItemStack) invoke(site.editor, "model");
                var cell = (HologramState.Cell) field(site.editor, "cell");
                if (model == null || cell == null) return null;
                if (model.getItemDamage() != intended.id()) {
                    require(models++ < cell.candidates.size(), "Fixed GT hatch model 12737 not available");
                    for (int i = 0; i < cell.candidates.size(); i++) {
                        if (cell.candidates.get(i)
                            .getItemDamage() != intended.id()) continue;
                        paletteRow(f, i);
                        break;
                    }
                    return null;
                }
                require(
                    cell.x == intended.x() && cell.y == intended.y() && cell.z == intended.z(),
                    "Real pick targeted a different cell than the fixed physical slot");
                var legal = site.screen.siteFacings(cell, model);
                require(
                    Arrays.stream(legal)
                        .anyMatch(i -> i == intended.facing()),
                    "DOWN not a native option");
                // In an unrolled pitched ISO view -Y projects straight down; do not select the
                // expected world direction with the production projection or score function.
                require(
                    f.pose()
                        .pitchDegrees() > 0
                        && f.pose()
                            .pitchDegrees() < 80,
                    "Expected visible vertical world axis in this camera");
                int[] counter = counterDrag(f, legal);
                if (!paidPass) {
                    drag(f, counter[1], counter[2]);
                    int actualCounter = (Integer) field(site.editor, "facing");
                    require(
                        actualCounter == counter[0] && Arrays.stream(legal)
                            .anyMatch(i -> i == actualCounter)
                            && !intended.matches(cell.x, cell.y, cell.z, model.getItemDamage(), actualCounter),
                        "Alternative hatch drag expected " + counter[0] + ", received " + actualCounter);
                    var negative = new JsonObject();
                    negative.addProperty("observedLegalFront", actualCounter);
                    negative.addProperty("screenDx", counter[1]);
                    negative.addProperty("screenDy", counter[2]);
                    negative.addProperty("rejectedByIntendedFacingOracle", true);
                    log.add("hatchNegative", negative);
                    return next(61, "site-facing-counterexample");
                }
                return next(61, null);
            }
            case 61 -> {
                var intended = HologramIsoSiteRig.INTENDED_HATCH;
                var model = (net.minecraft.item.ItemStack) invoke(site.editor, "model");
                var cell = (HologramState.Cell) field(site.editor, "cell");
                require(model != null && cell != null, "Fixed slot was unexpectedly reset");
                if (!site.editable()) return null;
                if (dragFrames == 0) {
                    pointer.gui(f, clickX, clickY);
                    pointer.event(0, true, 0);
                    pointer.gui(f, clickX, clickY + 25);
                    pointer.event(-1, false, 0);
                }
                if (++dragFrames < 6) return null;
                dragFrames = 0;
                pointer.event(0, false, 0);
                int selected = (Integer) field(site.editor, "facing");
                require(
                    intended.matches(cell.x, cell.y, cell.z, model.getItemDamage(), selected),
                    "Screen down must select world DOWN at A's exact slot; observed " + selected);
                log.add("intendedHatch", intended.evidence());
                log.addProperty("hatchFacing", selected);
                log.addProperty("hatchDragScreenDx", 0);
                log.addProperty("hatchDragScreenDy", 25);
                log.addProperty("hatchAt", cell.x + "," + cell.y + "," + cell.z);
                log.addProperty("hatchModel", model.getItemDamage());
                return next(11, "site-facing");
            }
            case 11 -> {
                if (!site.editable()) return null;
                return next(12, null);
            }
            case 12 -> {
                var s = site.displayed();
                if (s == null || s == afterChannel || !site.editable() || !button(f, Action.SITE_DIFFERENCE))
                    return null;
                var plan = new ArrayList<HologramIsoSiteRig.Target>();
                for (var c : s.cells) if (!c.anchor && !c.excluded
                    && c.block(false) != null
                    && c.block(false) != Blocks.air
                    && c.targetStack != null)
                    plan.add(
                        new HologramIsoSiteRig.Target(
                            c.x,
                            c.y,
                            c.z,
                            c.block(false),
                            c.wantMeta,
                            c.targetFacing,
                            c.targetStack.copy()));
                var intent = HologramIsoSiteRig.INTENDED_HATCH;
                var selected = s.cells.stream()
                    .filter(c -> c.x == intent.x() && c.y == intent.y() && c.z == intent.z())
                    .findFirst()
                    .orElseThrow(
                        () -> new IllegalStateException("Fixed hatch coordinate missing from the native plan"));
                require(
                    selected.targetStack != null && intent.matches(
                        selected.x,
                        selected.y,
                        selected.z,
                        selected.targetStack.getItemDamage(),
                        selected.targetFacing),
                    "Published plan disagreed with independent hatch intent");
                var planned = new HologramIsoSiteRig.HatchIntent(
                    selected.x,
                    selected.y,
                    selected.z,
                    selected.targetStack.getItemDamage(),
                    selected.targetFacing);
                log.add(paidPass ? "paidPlanHatch" : "unpaidPlanHatch", planned.evidence());
                if (!paidPass) {
                    log.add("APreviewedPlan", recordPlan(s));
                    return next(52, "site-A-unpaid-difference");
                }
                future = server(() -> rig.stock(plan, coilValue));
                return next(13, "site-difference");
            }
            case 13 -> {
                if (!future.isDone()) return null;
                log.add("beforePayment", future.get());
                var a = entered.pose();
                var b = f.pose();
                require(
                    entered.ownerEpoch() == f.ownerEpoch() && Math.abs(a.anchorX() - b.anchorX()) < .02
                        && Math.abs(a.anchorY() - b.anchorY()) < .02
                        && Math.abs(a.anchorZ() - b.anchorZ()) < .02
                        && Math.abs(a.yawDegrees() - b.yawDegrees()) < .02,
                    "Site selection/editing moved the camera");
                log.addProperty("cameraHeld", true);
                initialHalfWidth = f.projection()
                    .halfWidth();
                initialYaw = f.pose()
                    .yawDegrees();
                return next(20, "site-overview-wide");
            }
            case 14 -> {
                var modal = currentModal();
                if (modal == null) return null;
                var frame = site.screen.ui.review.localFrame();
                var point = materialPoint(modal, 55);
                if (!openedFrame && frame != null) {
                    if (WorldCameraHooks.frame(HologramIsometricCamera.OWNER, mc.theWorld) == null
                        || materialPoint(modal, 54) == null) return null;
                    assertOnlyQuote(modal);
                    openedFrame = true;
                    log.addProperty("firstQuoteReadyAttempt" + reviewAttempts, frame.ready());
                    log.addProperty("firstQuoteStatusAttempt" + reviewAttempts, frame.status());
                    return reviewAttempts == 1 ? "site-modal-first-open" : "site-modal-reopened";
                }
                if (frame == null || !frame.ready() || point == null || !site.screen.ui.review.localSubmitAvailable())
                    return null;
                assertOnlyQuote(modal);
                if (reviewAttempts == 1) {
                    var raw = WorldCameraHooks.frame(HologramIsometricCamera.OWNER, mc.theWorld);
                    int px = 4, py = 80;
                    pointer.at(px, mc.displayHeight - py);
                    pointer.eventWithGui(0, true, 0);
                    HologramMuiProbeInput.click(modal, px, py, 0);
                    pointer.eventWithGui(0, false, 0);
                    pointer.eventWithGui(-1, false, 1);
                    HologramMuiProbeInput.scroll(modal, px, py, 1);
                    pointer.eventWithGui(1, true, 0);
                    pointer.at(px + 12, mc.displayHeight - py - 7);
                    pointer.eventWithGui(-1, false, 0);
                    pointer.eventWithGui(1, false, 0);
                    require(
                        raw != null && camera.pickFrame() == null
                            && !WorldCameraHooks.pointerCaptured()
                            && HologramIsoSite.get() == site
                            && site.displayed() == reviewedPlan
                            && !site.screen.stockNativePending(),
                        "Outside click/wheel consumed the world draft or camera");
                    log.addProperty("modalWorldInputMasked", true);
                    return next(67, "site-modal-masked");
                }
                if (!framedQuote) {
                    pointer.at(
                        (int) ((point[0] + .5) * mc.displayWidth / modal.width),
                        mc.displayHeight - 1 - (int) ((point[1] + .5) * mc.displayHeight / modal.height));
                    framedQuote = true;
                    next(14, "site-review");
                    pause = since + 1_600_000_000L;
                    return "site-review";
                }
                HologramMuiProbeInput.click(modal, point[0], point[1], 0);
                var context = HologramClientStockNative.context(mc);
                var key = HologramClientStockNative.OWNER.requestFor(site.screen, context);
                require(key != null, "Confirmation did not admit exactly one native request");
                if (mc.currentScreen == modal) HologramMuiProbeInput.click(modal, point[0], point[1], 0);
                require(
                    key.equals(HologramClientStockNative.OWNER.requestFor(site.screen, context)),
                    "Two native confirmation clicks created different requests");
                log.addProperty("singleNativeRequestAfterTwoClicks", true);
                return next(15, "site-confirm");
            }
            case 67 -> {
                var modal = currentModal();
                if (modal == null) return null;
                var back = materialPoint(modal, 54);
                if (back == null) return null;
                HologramMuiProbeInput.click(modal, back[0], back[1], 0);
                return next(68, "site-modal-cancel");
            }
            case 68 -> {
                if (mc.currentScreen != null || f == null) return null;
                require(
                    HologramIsoSite.get() == site && site.displayed() == reviewedPlan
                        && !site.screen.stockNativePending(),
                    "Returning from material modal discarded the same site or admitted a placement");
                assertSameCamera(f);
                log.addProperty("cancelKeptSitePlanAndCamera", true);
                future = server(rig::snapshot);
                return next(69, "site-modal-cancelled-world");
            }
            case 69 -> {
                if (!future.isDone()) return null;
                var unpaid = future.get();
                require(
                    unpaid.equals(log.getAsJsonObject("beforePayment")),
                    "Cancelled A quote modified inventory or world");
                log.add("AAfterQuoteCancel", unpaid);
                return next(66, null);
            }
            case 15 -> {
                if (mc.currentScreen != null || !camera.active()) return null;
                int count = 0;
                for (int x = rig.X - 3; x <= rig.X + 3; x++) for (int y = rig.Y; y <= rig.Y + 4; y++)
                    for (int z = rig.Z - 3; z <= rig.Z + 3; z++) if (!mc.theWorld.isAirBlock(x, y, z)) count++;
                if (count != 34 || f == null) return null;
                require(HologramIsoSite.get() == null, "Paid quote retained its old editable lock");
                assertSameCamera(f);
                log.addProperty("paidReturnedToSameIsoCameraAndRetiredSite", true);
                future = server(rig::verifyPaid);
                return next(16, null);
            }
            case 16 -> {
                if (!future.isDone()) return null;
                log.add("paidWorld", future.get());
                // Actual receipt precedes the normal chunk mesh settling. Do not redraw the world manually.
                next(35, "site-receipt");
                pause = since + 4_500_000_000L;
                return "site-receipt";
            }
            case 35 -> {
                require(camera.active() && mc.currentScreen == null, "Paid site lost its ISO view");
                log.addProperty("sliceAtPaidView", camera.sliceEnabled());
                next(36, "site-built");
                pause = since + 2_000_000_000L;
                return "site-built";
            }
            case 36 -> {
                camera.close();
                future = server(rig::restore);
                return next(17, null);
            }
            case 17 -> {
                if (!future.isDone()) return null;
                log.add("restoration", future.get());
                mounted = false;
                return next(18, "physicalDone");
            }
            case 20 -> {
                if (f == null) return null;
                var p = projected(f, site.x + .5, site.y + .8, site.z + .5);
                if (dock.contains(p[0], p[1])) return null;
                pointer.gui(f, p[0], p[1]);
                if (wheelSteps++ < 4) {
                    pointer.event(-1, false, 1);
                    pause = System.nanoTime() + 220_000_000L;
                    return null;
                }
                if (f.projection()
                    .halfWidth() >= initialHalfWidth * .9) return null;
                log.addProperty(
                    "nearHalfWidth",
                    f.projection()
                        .halfWidth());
                navX = f.displayWidth() / 2 - 110;
                navY = f.displayHeight() / 2;
                return next(21, "site-near");
            }
            case 21 -> {
                if (f == null) return null;
                double t = Math.min(1, (System.nanoTime() - since) / 1_350_000_000.0);
                // The recorder advances on game ticks; SDL legitimately drops synthetic held state between
                // them. Frame the alternate view using short genuine RMB drag gestures, never injected poses.
                int shift = (int) Math.round(530 * t * t * (3 - 2 * t));
                int dx = shift - navShift;
                if (dx >= 12 || t == 1 && dx > 0) {
                    pointer.at(navX, navY);
                    pointer.event(1, true, 0);
                    require(WorldCameraHooks.pointerCaptured(), "RMB camera drag was not captured");
                    pointer.at(navX + dx, navY - Math.max(1, (int) Math.round(dx * 48.0 / 530)));
                    pointer.event(-1, false, 0);
                    pointer.event(1, false, 0);
                    require(!WorldCameraHooks.pointerCaptured(), "RMB camera drag did not release");
                    navShift = shift;
                }
                if (t < 1) return null;
                return next(22, null);
            }
            case 22 -> {
                if (f == null || Math.abs(
                    Math.IEEEremainder(
                        f.pose()
                            .yawDegrees() - initialYaw,
                        360))
                    < 25) return null;
                log.addProperty(
                    "alternateYaw",
                    f.pose()
                        .yawDegrees());
                savedGuiScale = mc.gameSettings.guiScale;
                beforeCompactWidth = f.scaledWidth();
                beforeCompactHeight = f.scaledHeight();
                return next(23, "site-oblique");
            }
            case 23 -> {
                mc.gameSettings.guiScale = 3;
                return next(24, null);
            }
            case 24 -> {
                if (f == null || f.scaledWidth() > 500 || !dock.visible()) return null;
                if (dock.face().collapsed) {
                    if (button(f, Action.FOLD)) pause = System.nanoTime() + 260_000_000L;
                    return null;
                }
                pointer.dockPoint(f, Action.SITE_DIFFERENCE);
                log.addProperty("compactGui", f.scaledWidth() + "x" + f.scaledHeight());
                next(32, null);
                pause = since + 650_000_000L;
                return null;
            }
            case 32 -> {
                return next(25, "site-compact");
            }
            case 25 -> {
                mc.gameSettings.guiScale = savedGuiScale;
                savedGuiScale = -1;
                return next(26, null);
            }
            case 26 -> {
                if (f == null || f.scaledWidth() != beforeCompactWidth || f.scaledHeight() != beforeCompactHeight)
                    return null;
                // GUI scale restoration and the preceding orbit are fixture actions, not effects of the modal.
                // Take two matching rendered camera frames before measuring the opening click itself.
                if (!HologramMuiProbeInput.sameIsoGeometry(restoredLayoutFrame, f)) {
                    restoredLayoutFrame = f;
                    pause = System.nanoTime() + 250_000_000L;
                    return null;
                }
                reviewedPlan = site.displayed();
                return next(66, "site-modal-before");
            }
            case 66 -> {
                if (f == null || !button(f, Action.SITE_REVIEW)) return null;
                if (reviewAttempts == 0) quotePose = f;
                else assertSameCamera(f);
                openedFrame = false;
                reviewAttempts++;
                return next(14, null);
            }
            case 30 -> {
                if (!future.isDone()) return null;
                var changed = future.get();
                if (HologramIsoSite.get() != null || site.current() || site.displayed() != null) return null;
                require(
                    !site.editable() && camera.active()
                        && mc.currentScreen == null
                        && changed.get("solids")
                            .getAsInt() == 1,
                    "Stale physical source remained usable");
                log.add("invalidatedWorld", changed);
                future = server(() -> rig.turnFixture(net.minecraftforge.common.util.ForgeDirection.EAST));
                return next(31, "site-invalid");
            }
            case 31 -> {
                if (!future.isDone()) return null;
                var restored = future.get();
                var actual = HologramClientStockNative.DeclarationSite
                    .read(mc.theWorld, mc.theWorld.getTileEntity(rig.X, rig.Y, rig.Z));
                if (actual == null || actual.facing() != restored.get("extendedFacing")
                    .getAsInt()) return null;
                require(HologramIsoSite.get() == null, "A superseded request reopened by itself");
                invalidated = true;
                return next(40, null);
            }
            case 40 -> {
                if (!pickB(f)) return null;
                return next(41, null);
            }
            case 41 -> {
                site = HologramIsoSite.get();
                if (site == null || !site.editable() || site.displayed() == null) return null;
                require(
                    site.x == HologramIsoSiteRig.BX && site.z == HologramIsoSiteRig.BZ
                        && site.declaration.controllerId() == 1000
                        && site.declaration.facing() == log.getAsJsonObject("initialWorld")
                            .getAsJsonObject("pair")
                            .getAsJsonObject("B")
                            .get("extendedFacing")
                            .getAsInt(),
                    "Wrong B identity or orientation");
                var plan = recordPlan(site.displayed());
                require(
                    defaultCoils(site.displayed()) == 16 && explicitHatches(site.displayed()) == 0
                        && !hasModel(site.displayed(), HologramIsoSiteRig.INTENDED_HATCH.id()),
                    "B has A's draft instead of sixteen default coils and no chosen hatch");
                if (!abandonedA) {
                    require(
                        typePreference(site.declaration).equals(new NBTTagCompound()),
                        "Expected blank workbench cache");
                    log.add("BBaselinePlan", plan);
                } else {
                    require(plan.equals(log.getAsJsonObject("BBaselinePlan")), "B plan changed after abandoning A");
                    require(
                        ordinaryWitness.equals(typePreference(site.declaration)),
                        "A close overwrote a later workbench preference");
                    require(
                        abandoned != null && !HologramIsoSite.owns(abandoned)
                            && !abandoned.siteReady()
                            && ((HologramState) field(abandoned, "localControllerTarget")) == null,
                        "A's retired in-flight declaration came back during B");
                    log.add("BAfterPlan", plan);
                    if (!button(f, Action.SITE_DIFFERENCE)) return null;
                    return next(63, "site-B-after");
                }
                if (!button(f, Action.SITE_REVIEW)) return null;
                return next(42, null);
            }
            case 42 -> {
                var modal = currentModal();
                if (modal == null) return null;
                var frame = site.screen.ui.review.localFrame();
                var back = materialPoint(modal, 54);
                if (frame == null || !frame.ready() || back == null) {
                    var waiting = new JsonObject();
                    waiting.addProperty("model", site.screen.ui.review.localMaterials() != null);
                    waiting.addProperty("frame", frame != null);
                    waiting.addProperty("ready", frame != null && frame.ready());
                    waiting.addProperty("backWidget", back != null);
                    log.add("lastWaitingBQuote", waiting);
                    return null;
                }
                assertOnlyQuote(modal);
                var quote = currentQuote(frame.rows());
                String name = abandonedA ? "BAfterQuote" : "BBaselineQuote";
                log.add(name, quote);
                if (abandonedA) require(
                    quote.equals(log.getAsJsonObject("BBaselineQuote")),
                    "B's priced items or quantities changed");
                next(43, null);
                pause = since + 1_450_000_000L;
                return abandonedA ? "site-B-after-quote" : "site-B-baseline-quote";
            }
            case 43 -> {
                var modal = currentModal();
                if (modal == null) return null;
                var back = materialPoint(modal, 54);
                if (back == null) return null;
                HologramMuiProbeInput.click(modal, back[0], back[1], 0);
                return next(45, null);
            }
            case 45 -> {
                if (mc.currentScreen != null || f == null) return null;
                require(
                    HologramIsoSite.get() == site && site.screen.ui.review.localMaterials() == null,
                    "Closing B's quote failed to preserve B's unsubmitted view or retire the quote");
                if (!abandonedA) return next(4, "site-B-quote-cancelled");
                future = server(rig::verifyBothUnpaid);
                return next(56, "site-B-quote-cancelled-after");
            }
            case 47 -> {
                require(!dock.face().siteAux.isEmpty() && !dock.face().siteCanApply, "Expected untouched channel");
                log.addProperty("channelLabelBeforeDifference", dock.face().siteAux);
                if (!button(f, Action.SITE_DIFFERENCE)) return null;
                return next(48, null);
            }
            case 48 -> {
                var tip = differenceTip(f);
                if (tip == null) return null;
                require(
                    dock.face().siteAux.isEmpty() && dock.face().siteImpactExtent == null
                        && !tip.equals(
                            log.get("channelLabelBeforeDifference")
                                .getAsString()),
                    "Difference incorrectly displays untouched channel label");
                cleanDifferenceTip = tip;
                log.addProperty("differenceFromUntouchedChannel", tip);
                return next(49, "site-tip-channel");
            }
            case 49 -> {
                if (!button(f, Action.SITE_HATCH)) return null;
                return next(50, null);
            }
            case 50 -> {
                if (!pickVisibleHatch(f)) return null;
                return next(64, null);
            }
            case 64 -> {
                require(!dock.face().siteAux.isEmpty(), "Expected hatch coordinate on its own tab");
                log.addProperty("hatchLabelBeforeDifference", dock.face().siteAux);
                if (!button(f, Action.SITE_DIFFERENCE)) return null;
                return next(51, null);
            }
            case 51 -> {
                var tip = differenceTip(f);
                if (tip == null) return null;
                require(
                    tip.equals(cleanDifferenceTip) && dock.face().siteAux.isEmpty(),
                    "Difference borrowed the previous hatch label");
                log.addProperty("differenceFromHatch", tip);
                return next(62, "site-tip-hatch");
            }
            case 62 -> {
                checkedUntouchedTabs = true;
                if (!button(f, Action.SITE_CHANNEL)) return null;
                return next(6, null);
            }
            case 52 -> {
                var tip = differenceTip(f);
                if (tip == null || site.impact.extent() == null) return null;
                require(
                    tip.equals(site.impact.extent()) && !tip.equals(cleanDifferenceTip) && tip.contains("169,19,184"),
                    "Real adjustment lost its physical impact tooltip");
                log.addProperty("differenceRealImpact", tip);
                return next(53, "site-tip-real-impact");
            }
            case 53 -> {
                if (!pickB(f)) return null;
                require(HologramIsoSite.get() == site && site.dirty, "Clicking B silently lost an unpaid A draft");
                log.addProperty("blockedSwitchWithDraft", true);
                return next(54, "site-A-switch-guard");
            }
            case 54 -> {
                if (!button(f, Action.SITE_CHANNEL)) return null;
                return next(58, null);
            }
            case 58 -> {
                var cap = (NBTTagCompound) invoke(site.editor, "capability");
                var panel = HologramChoicePanel.INSTANCE;
                int index = site.editor.selected(true);
                int y = panel.rowY(index);
                if (y < 0) paletteRow(f, index);
                if (y <= 0) return null;
                require(
                    typePreference(site.declaration).equals(new NBTTagCompound()),
                    "A's fully applied preview created a previously absent workbench preference");
                log.addProperty("noEntryAfterUnpaidApply", true);
                var settings = new NBTTagCompound();
                var channels = new NBTTagCompound();
                channels.setInteger("coil", 2);
                settings.setTag("channels", channels);
                HologramControllerPreferences.Scope.WORKBENCH.remember(site.declaration, settings);
                ordinaryWitness = typePreference(site.declaration);
                require(
                    ordinaryWitness.getCompoundTag("channels")
                        .getInteger("coil") == 2,
                    "Could not seed a newer normal preference in the private test fixture");
                log.addProperty("ordinaryPreferenceSeededWhileAOpen", 2);
                // Queue another preview, then leave before that capture is eligible for a display tick.
                require(
                    paletteButton(
                        f,
                        panel.channelX(
                            HologramChannelChoices.adjacentValue(cap, site.editor.selected(false), 1) >= 0 ? 1 : -1),
                        y),
                    "No inline control in A");
                abandoned = site.screen;
                require(!abandoned.siteReady(), "Expected an unresolved local draft");
                require(button(f, Action.SITE_LEAVE), "Could not leave pending A");
                require(HologramIsoSite.get() == null && camera.active(), "A did not release its private draft");
                log.addProperty("inFlightDraftRetired", true);
                abandonedA = true;
                return next(40, "site-A-unpaid-leave");
            }
            case 63 -> {
                var tip = differenceTip(f);
                if (tip == null) return null;
                require(
                    tip.equals(cleanDifferenceTip) && dock.face().siteImpactExtent == null,
                    "A's adjustment tooltip survived on B");
                log.addProperty("differenceNewTarget", tip);
                return next(65, "site-tip-new-target");
            }
            case 65 -> {
                if (!button(f, Action.SITE_REVIEW)) return null;
                return next(42, null);
            }
            case 56 -> {
                if (!future.isDone()) return null;
                log.add("pairAfterUnpaid", future.get());
                log.addProperty("pairAndInventoryUnchanged", true);
                paidPass = true;
                return next(4, "site-pair-unpaid");
            }
            default -> {
                return null;
            }
        }
    }

    private HologramIsoMaterialReviewScreen currentModal() {
        return mc.currentScreen instanceof HologramIsoMaterialReviewScreen modal && modal.site() == site ? modal : null;
    }

    private int[] materialPoint(HologramIsoMaterialReviewScreen modal, int id) throws Exception {
        var dialog = field(modal, "dialog");
        if (dialog == null) return null;
        var widget = (IWidget) ((Map<?, ?>) field(dialog, "controlWidgets")).get(id);
        if (widget == null || !widget.isValid()) return null;
        var area = widget.getArea();
        var matrix = LocatedWidget.of(widget)
            .getTransformationMatrix();
        int x = Math.round(matrix.transformX(area.width / 2, area.height / 2));
        int y = Math.round(matrix.transformY(area.width / 2, area.height / 2));
        require(x >= 0 && x < modal.width && y >= 0 && y < modal.height, "Material control offscreen");
        return new int[] { x, y };
    }

    private void assertOnlyQuote(HologramIsoMaterialReviewScreen modal) {
        require(
            camera.active() && camera.pickFrame() == null
                && !site.screen.ui.shell.built()
                && HologramIsoSite.get() == site,
            "A full editor was built or the world camera received picking");
        var panels = new JsonArray();
        for (var p : modal.getScreen()
            .getPanelManager()
            .getOpenPanels()) {
            var name = p.getName();
            require(
                "gtmb_local_material_review".equals(name) || "gtmb_iso_material_review".equals(name),
                "Non-material panel mounted: " + name);
            panels.add(new com.google.gson.JsonPrimitive(name));
        }
        require(panels.size() == 2, "Expected only invisible owner and material panel");
        log.add("mountedMaterialPanels", panels);
        if (quotePose != null) assertSameCamera(WorldCameraHooks.frame(HologramIsometricCamera.OWNER, mc.theWorld));
    }

    private static String cameraGeometry(CameraFrame frame) {
        if (frame == null) return "not yet rendered";
        var p = frame.pose();
        return "epoch=" + frame.ownerEpoch()
            + ", anchor="
            + p.anchorX()
            + "/"
            + p.anchorY()
            + "/"
            + p.anchorZ()
            + ", yaw/pitch="
            + p.yawDegrees()
            + "/"
            + p.pitchDegrees()
            + ", halfWidth="
            + frame.projection()
                .halfWidth()
            + ", slice="
            + frame.displayedSlice()
            + ", gui="
            + frame.scaledWidth()
            + "x"
            + frame.scaledHeight();
    }

    private void assertSameCamera(CameraFrame frame) {
        if (!HologramMuiProbeInput.sameIsoGeometry(quotePose, frame)) throw new IllegalStateException(
            "Opening or closing material review changed the ISO camera at stage " + stage
                + ": reference{"
                + cameraGeometry(quotePose)
                + "}, actual{"
                + cameraGeometry(frame)
                + "}");
    }

    private static NBTTagCompound typePreference(HologramClientStockNative.DeclarationSite site) {
        return HologramControllerPreferences.Scope.WORKBENCH.recall(site, new NBTTagCompound());
    }

    private static int explicitHatches(HologramState s) {
        return s.data.getTagList("nativeHatchChoices", 10)
            .tagCount();
    }

    private static int defaultCoils(HologramState s) {
        int n = 0;
        for (var cell : s.cells) if (cell.block(false) instanceof gregtech.api.interfaces.IHeatingCoil coil
            && coil.getCoilHeat(cell.wantMeta)
                .getTier() + 1 == 1)
            n++;
        return n;
    }

    private static boolean hasModel(HologramState s, int id) {
        return s.cells.stream()
            .anyMatch(
                c -> c.targetStack != null && c.targetStack.getItem() instanceof gregtech.common.blocks.ItemMachines
                    && c.targetStack.getItemDamage() == id);
    }

    private static JsonObject recordPlan(HologramState s) {
        var result = new JsonObject();
        result.addProperty(
            "anchor",
            s.data.getInteger("x") + "," + s.data.getInteger("y") + "," + s.data.getInteger("z"));
        result.addProperty("extendedFacing", s.data.getInteger("facing"));
        result.addProperty(
            "coilSetting",
            s.data.getCompoundTag("channels")
                .getInteger("coil"));
        result.addProperty("defaultCoils", defaultCoils(s));
        result.addProperty("explicitHatches", explicitHatches(s));
        var cells = new TreeMap<String, JsonObject>();
        for (var c : s.cells) {
            var row = new JsonObject();
            row.addProperty("anchor", c.anchor);
            row.addProperty("excluded", c.excluded);
            row.addProperty(
                "block",
                String.valueOf(net.minecraft.block.Block.blockRegistry.getNameForObject(c.block(false))));
            row.addProperty("meta", c.wantMeta);
            row.addProperty("front", c.targetFacing);
            if (c.targetStack != null) {
                row.addProperty(
                    "registry",
                    String.valueOf(Item.itemRegistry.getNameForObject(c.targetStack.getItem())));
                row.addProperty(
                    "stack",
                    c.targetStack.writeToNBT(new NBTTagCompound())
                        .toString());
            }
            cells.put(c.x + "," + c.y + "," + c.z, row);
        }
        var rows = new JsonObject();
        cells.forEach(rows::add);
        result.add("cells", rows);
        return result;
    }

    private static JsonObject currentQuote(NBTTagCompound data) {
        var result = new JsonObject();
        var rows = data.getTagList("rows", 10);
        var seen = new TreeMap<String, JsonObject>();
        int total = 0;
        for (int i = 0; i < rows.tagCount(); i++) {
            var row = rows.getCompoundTagAt(i);
            require("item".equals(row.getString("kind")), "Expected a bounded ordinary EBF item quote");
            var stack = HologramMaterialQuote.readItem(row);
            require(stack != null, "Material row has no native identity");
            int quantity = Integer.parseInt(HologramMaterialReview.amount(row, "required"));
            if (quantity == 0) continue;
            total += quantity;
            require(
                !(stack.getItem() instanceof gregtech.common.blocks.ItemMachines)
                    || stack.getItemDamage() != HologramIsoSiteRig.INTENDED_HATCH.id(),
                "B quote leaked the A-only hatch model");
            var entry = new JsonObject();
            entry.addProperty("label", row.getString("label"));
            entry.addProperty("registry", row.getString("itemRegistry"));
            entry.addProperty("meta", stack.getItemDamage());
            entry.addProperty("required", quantity);
            entry.addProperty("available", HologramMaterialReview.amount(row, "available"));
            entry.addProperty("missing", HologramMaterialReview.amount(row, "missing"));
            var key = row.getString("itemRegistry") + ":" + stack.getItemDamage() + ":" + stack.getTagCompound();
            require(seen.put(key, entry) == null, "Duplicate native item quote identity");
        }
        require(total == 33, "B quote should price 33 non-controller items; received " + total);
        result.addProperty("total", total);
        var quote = new JsonArray();
        seen.values()
            .forEach(quote::add);
        result.add("rows", quote);
        return result;
    }

    private String differenceTip(CameraFrame f) throws Exception {
        if (f == null || !dock.visible()
            || !dock.face()
                .enabled(Action.SITE_DIFFERENCE))
            return null;
        pointer.dockPoint(f, Action.SITE_DIFFERENCE);
        return dock.face().hover == Action.SITE_DIFFERENCE && dock.showingTip() ? HologramDockPainter.help(dock.face())
            : null;
    }

    private void drag(CameraFrame f, int dx, int dy) throws Exception {
        require(!dock.contains(clickX + dx, clickY + dy), "Expected visible hatch drag outside dock");
        pointer.gui(f, clickX, clickY);
        pointer.event(0, true, 0);
        pointer.gui(f, clickX + dx, clickY + dy);
        pointer.event(-1, false, 0);
        pointer.event(0, false, 0);
    }

    private int[] counterDrag(CameraFrame f, int[] legal) {
        // The separate oracle uses signed camera yaw/pitch and orthographic scale, never frame.project(),
        // the selected facing or dragFacing(). Prefer UP, otherwise use a legal horizontal cardinal axis.
        double yaw = Math.toRadians(
            f.pose()
                .yawDegrees()),
            pitch = Math.toRadians(
                f.pose()
                    .pitchDegrees());
        for (int d : legal) {
            if (d == ForgeDirection.DOWN.ordinal()) continue;
            var dir = ForgeDirection.getOrientation(d);
            double nx = Math.cos(yaw) * dir.offsetX + Math.sin(yaw) * dir.offsetZ;
            double ny = Math.cos(pitch) * dir.offsetY
                + Math.sin(pitch) * (Math.sin(yaw) * dir.offsetX - Math.cos(yaw) * dir.offsetZ);
            double sx = nx * f.scaledWidth()
                / f.projection()
                    .halfWidth();
            double sy = -ny * f.scaledHeight()
                / f.projection()
                    .halfHeight();
            double length = Math.hypot(sx, sy);
            if (length < 2) continue;
            int dx = (int) Math.round(25 * sx / length), dy = (int) Math.round(25 * sy / length);
            if (!dock.contains(clickX + dx, clickY + dy)) return new int[] { d, dx, dy };
        }
        throw new IllegalStateException("No alternative valid world axis for negative control");
    }

    private boolean pickVisibleHatch(CameraFrame f) throws Exception {
        var s = site.displayed();
        var wanted = HologramIsoSiteRig.INTENDED_HATCH;
        for (var c : s.cells) {
            if (c.anchor || c.x != wanted.x()
                || c.y != wanted.y()
                || c.z != wanted.z()
                || HologramNativeDifference.removedFromTarget(c)) continue;
            var row = site.screen.nativeDeclarationRow(c);
            boolean suitable = false;
            for (var stack : row.candidates) if (HologramLocalControllerEdits.isNativeHatch(stack)
                && site.screen.siteFacings(row, stack).length > 0) {
                    suitable = true;
                    break;
                }
            if (!suitable) continue;
            var p = projected(f, c.x + .5, c.y + .5, c.z + .5);
            if (p[0] < 4 || p[1] < 4
                || p[0] + 4 >= f.scaledWidth()
                || p[1] + 4 >= f.scaledHeight()
                || dock.contains(p[0], p[1])) continue;
            var ray = HologramAdjust.interval(f, p[0], p[1]);
            var hit = HologramAdjustPick
                .pick(s, new int[] { site.x, site.y, site.z }, new HologramPreviewPose(), ray, f.displayedSlice());
            if (hit == null || hit.x != c.x
                || hit.y != c.y
                || hit.z != c.z
                || !camera.visibleSiteCell(f, ray, hit, p[0], p[1])) continue;
            clickX = p[0];
            clickY = p[1];
            click(f, clickX, clickY);
            return field(site.editor, "cell") != null;
        }
        return false;
    }

    private static Object field(Object owner, String name) throws Exception {
        var f = owner.getClass()
            .getDeclaredField(name);
        f.setAccessible(true);
        return f.get(owner);
    }

    private static Object invoke(Object owner, String name) throws Exception {
        var m = owner.getClass()
            .getDeclaredMethod(name);
        m.setAccessible(true);
        return m.invoke(owner);
    }

    @Override
    public void close() throws Exception {
        if (closed) return;
        closed = true;
        cpw.mods.fml.common.FMLCommonHandler.instance()
            .bus()
            .unregister(this);
        if (mc.currentScreen instanceof HologramIsoMaterialReviewScreen modal && modal.site() == site)
            modal.returnToWorld();
        if (savedGuiScale >= 0) {
            mc.gameSettings.guiScale = savedGuiScale;
            savedGuiScale = -1;
        }
        try {
            if (mounted) log.add("restoration", server(rig::restore).get(10, java.util.concurrent.TimeUnit.SECONDS));
        } finally {
            pointer.close();
        }
    }
}
