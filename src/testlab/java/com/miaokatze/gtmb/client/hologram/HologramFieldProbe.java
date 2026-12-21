// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongConsumer;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraftforge.client.event.GuiOpenEvent;
import net.minecraftforge.client.event.MouseEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;

import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.Display;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.client.hologram.HologramDockFace.Action;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.InputEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

/** Independent 5D chapter inside the existing registered, owned ISO gallery. No direct business actions. */
public final class HologramFieldProbe implements AutoCloseable {

    private enum Stage {
        PROJECTED,
        OPEN,
        FIELD_READY,
        ESCAPE,
        BACK,
        REOPENED,
        MOVE,
        MOVED,
        MOVE_DRAG,
        NUDGE_AFTER_DRAG,
        RAISED,
        LOWERED,
        ZOOMED,
        TURNED,
        LAYERED,
        TURN_DRAG,
        TURN_VERIFIED,
        MAIN_ISO,
        FROM_ISO,
        RETURN_FIELD,
        HOLD_RETURNED_FIELD,
        LEAVE_LARGE,
        SITE_READY,
        SITE_UNSELECTED,
        SITE_BACK,
        SITE_AIMED,
        SITE_CLICK,
        SITE_OPEN,
        MASK,
        SITE_EDITS,
        SITE_MODES,
        SITE_WORLD,
        RESTORED,
        TIMING,
        TIMING_RESTORED,
        DONE
    }

    private static final String[] MASKS = { "attack", "use", "wheel", "slot" };
    private static final int STAGE_SITE = 1, READ_SITE = 2, RESTORE_SITE = 3;
    private static final long SETTLE_NS = 350_000_000L;
    private static final long RETURN_DWELL_NS = 600_000_000L, DRAG_SPACING_NS = 75_000_000L;
    private static final int DRAG_STEPS = 6;
    private final Minecraft mc = Minecraft.getMinecraft();
    private final UUID actor = mc.thePlayer.getUniqueID();
    private final Object world = mc.theWorld, player = mc.thePlayer;
    private final HologramLocalPlacement local = HologramLocalPlacement.INSTANCE;
    private final HologramIsometricCamera camera = HologramIsometricCamera.INSTANCE;
    private final HologramFieldReadback read = new HologramFieldReadback();
    private final HologramFieldInput input;
    private final HologramFieldFixtures fixtures;
    private final HologramFieldTrace trace;
    private final JsonObject evidence;
    private final boolean timing;
    private final int key;
    private final AtomicInteger worldInteractions = new AtomicInteger();
    private final JsonArray maskProof = new JsonArray(), modes = new JsonArray();

    private Stage stage = Stage.PROJECTED;
    private long started = System.nanoTime(), nextAction;
    private HologramFieldScreen opened, reopened, emptyField;
    private JsonObject siteInput;
    private HologramFieldReadback.Bounds bounds;
    private HologramIsoSite boundSite;
    private HologramFieldSite site;
    private boolean initialIsoRequest, systemFocusSimulated, closed;
    private double zoom, yaw, largeYaw, largePitch;
    private int layer, maskIndex, hotbar, timingIndex, dragStep, serial;
    private int[] firstAnchor, expectedAnchor, moveDelta;
    private CaptureDrag captureDrag;
    private JsonObject returnView;
    private int returnArmFrame, returnFirstFrame = -1;
    private long returnFirstNs;
    private ItemStack held;
    private long warmUntil, quietSince;
    private int quietSerial = -1;
    private boolean maskQueued, foldSent;
    private volatile boolean maskArmed;
    private Object largeMini, timingBox;
    private volatile int serverRequest, serverComplete;
    private volatile JsonObject serverResult, recoveredOnAbort;

    public HologramFieldProbe(JsonObject evidence, Path out) throws Exception {
        this.evidence = evidence;
        String mode = System.getProperty("gtmb.testlab.field5d", "");
        timing = "timing".equals(mode);
        trace = new HologramFieldTrace(mode, System.getProperty("miaotest.host.runId"), evidence);
        evidence.add("maskActions", maskProof);
        key = HologramFieldReadback.isoKey();
        evidence.addProperty("isoKeyCode", key);
        evidence.addProperty("isoKeyName", Keyboard.getKeyName(key));
        fixtures = new HologramFieldFixtures(actor, evidence);
        input = new HologramFieldInput(evidence);
        try {
            require(
                firstPerson() && !HologramIsoSite.hasTarget(),
                "Expected a stable unselected first-person client before installing the large fixture");
            fixtures.installLarge(out, 160, 7, 176);
            firstAnchor = local.anchor();
            require(
                firstAnchor != null && fixtures.largeState().cells.size() >= 4000,
                "Not the existing large cathedral");
            evidence.add("largeAnchor", coordinates(firstAnchor));
            if (!timing) {
                evidence.add("siteModes", modes);
                MinecraftForge.EVENT_BUS.register(this);
                FMLCommonHandler.instance()
                    .bus()
                    .register(this);
            }
        } catch (Exception | Error failure) {
            try {
                close();
            } catch (Exception | Error cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    public static boolean privateDesktop() {
        return HologramFieldInput.owned() && Display.isCreated() && !Display.isActive();
    }

    public static boolean privateWorldFocus() {
        if (!privateDesktop()) return false;
        var client = Minecraft.getMinecraft();
        return client.currentScreen == null && client.inGameHasFocus;
    }

    private boolean firstPerson() throws IllegalAccessException {
        input.worldFocus();
        return input.ordinary() && read.owner() == null;
    }

    private JsonObject firstPersonEvidence() {
        var proof = new JsonObject();
        proof.addProperty("guiClosed", mc.currentScreen == null);
        proof.addProperty("orthographicActive", WorldCameraHooks.orthographicActive());
        proof.addProperty("playerCamera", mc.renderViewEntity == mc.thePlayer && mc.gameSettings.thirdPersonView == 0);
        proof.addProperty("hudVisible", !mc.gameSettings.hideGUI);
        proof.addProperty("gameFocus", mc.inGameHasFocus);
        proof.addProperty("systemWindowActive", Display.isActive());
        proof.addProperty("nativeMouseGrabbed", Mouse.isGrabbed());
        proof.addProperty("yaw", mc.thePlayer.rotationYaw);
        proof.addProperty("pitch", mc.thePlayer.rotationPitch);
        return proof;
    }

    private String transition(Stage next, String shot) {
        return transition(next, shot, SETTLE_NS);
    }

    private String transition(Stage next, String shot, long delay) {
        stage = next;
        started = System.nanoTime();
        nextAction = started + delay;
        evidence.addProperty("stage", next.name());
        return mark(shot);
    }

    private String mark(String shot) {
        if (timing || shot == null) return null;
        trace.mark(shot);
        return shot;
    }

    private boolean worldPresented(HologramState state) {
        var shown = MiaoVisonLiteRenderer.lastWorldRenderWitness();
        return shown != null && shown.state == state
            && shown.lists > 0
            && shown.geometry == state.cells.size()
            && Arrays.equals(shown.anchor(), local.anchor());
    }

    private void sameLarge(int[] anchor) {
        require(
            local.locked() && local.display() == fixtures.largeState() && Arrays.equals(anchor, local.anchor()),
            "Different blueprint, lock or world anchor");
    }

    public String advance(int rawFrame, long rawFrameNs) throws Exception {
        require(timing ? rawFrame == -1 : rawFrame >= 0, "5D capture/timing frame source mismatch");
        long now = System.nanoTime();
        require(!closed && world == mc.theWorld && player == mc.thePlayer && !mc.thePlayer.isDead, "5D actor changed");
        input.checkWorldFailure();
        systemFocusSimulated |= privateDesktop();
        input.worldFocus();
        if (now < nextAction) return null;
        if (now - started > 45_000_000_000L) throw new IllegalStateException(
            "5D timed out in " + stage
                + (stage == Stage.SITE_EDITS || stage == Stage.SITE_MODES ? "/" + site.stepName() : ""));
        var large = fixtures.largeState();
        switch (stage) {
            case PROJECTED -> {
                if (!firstPerson() || !worldPresented(large)) return null;
                largeYaw = mc.thePlayer.rotationYaw;
                largePitch = mc.thePlayer.rotationPitch;
                evidence.add("firstPerson", firstPersonEvidence());
                return transition(Stage.OPEN, "field-first-person");
            }
            case OPEN -> {
                input.key(key, true);
                return transition(Stage.FIELD_READY, null);
            }
            case FIELD_READY -> {
                if (!read.presented(large) || !HologramDock.INSTANCE.visible()
                    || !read.cameraReady(evidence, "largeCamera")) return null;
                opened = read.owner();
                sameLarge(firstAnchor);
                require(
                    !camera.active() && !WorldCameraHooks.orthographicActive(),
                    "Field obtained a second camera lease");
                largeMini = read.mini();
                evidence.add("layout", read.compactLayout(read.bounds(largeMini), opened.width, opened.height));
                return transition(timing ? Stage.TIMING : Stage.ESCAPE, "field-open");
            }
            case ESCAPE -> {
                input.key(Keyboard.KEY_ESCAPE, false);
                return transition(Stage.BACK, null);
            }
            case BACK -> {
                if (!firstPerson()) return null;
                sameLarge(firstAnchor);
                sameLook();
                require(
                    read.sharedMini() == largeMini && read.source(largeMini) == large,
                    "Closing Field did not retain the held placement's shared miniature");
                evidence.add("escaped", firstPersonEvidence());
                return transition(Stage.REOPENED, "field-esc");
            }
            case REOPENED -> {
                require(firstPerson(), "Expected the ordinary world before second Shift+ISO");
                input.key(key, true);
                return transition(Stage.MOVE, null);
            }
            case MOVE -> {
                if (!read.presented(large)) return null;
                reopened = read.owner();
                require(
                    reopened != opened && read.mini() == largeMini,
                    "Expected a new Field owner reusing the held placement's miniature");
                evidence.addProperty("sharedInsetReused", true);
                sameLarge(firstAnchor);
                expectedAnchor = firstAnchor.clone();
                return transition(Stage.MOVED, "field-reopen");
            }
            case MOVED -> {
                var box = read.mini();
                if (!read.presented(large)) return null;
                var b = read.bounds(box);
                input.click(b.moveX(), b.footerY());
                require(read.moving(box), "Bottom native move control did not capture a locked placement");
                int dx = Math.min(18, b.width() / 5), dy = 8;
                moveDelta = read.movement(box, b, dx, dy);
                require(moveDelta[0] != 0 || moveDelta[2] != 0, "No measurable move from the fixed drag");
                beginCaptureDrag("moveGesture", b.cx(), b.cy(), dx, dy, 0, rawFrame);
                return transition(Stage.MOVE_DRAG, null, 0);
            }
            case MOVE_DRAG -> {
                sameOpenField();
                require(read.moving(read.mini()), "Move gesture lost its native mode");
                sameLarge(expectedAnchor); // the fixed anchor must not commit before release
                if (!captureDrag.fresh(rawFrame, rawFrameNs, now)) return null;
                if (captureDrag.step < DRAG_STEPS) return moveCaptureDrag(rawFrame, "field-move-held");
                endCaptureDrag();
                for (int i = 0; i < 3; i++) expectedAnchor[i] += moveDelta[i];
                sameLarge(expectedAnchor);
                evidence.add("dragAnchor", coordinates(local.anchor()));
                return transition(Stage.NUDGE_AFTER_DRAG, "field-move-release");
            }
            case NUDGE_AFTER_DRAG -> {
                sameOpenField();
                var box = read.mini();
                if (!read.presented(large)) return null;
                var b = read.bounds(box);
                input.click(b.moveX(), b.footerY());
                require(!read.moving(box), "Move toggle did not return to orbit");
                input.key(Keyboard.KEY_UP, false);
                expectedAnchor[2]--;
                sameLarge(expectedAnchor);
                evidence.add("nudgedAnchor", coordinates(local.anchor()));
                return transition(Stage.RAISED, null);
            }
            case RAISED -> {
                if (!HologramFieldSite.dock(input, Action.RAISE)) return null;
                expectedAnchor[1]++;
                sameLarge(expectedAnchor);
                evidence.add("raisedAnchor", coordinates(local.anchor()));
                return transition(Stage.LOWERED, null);
            }
            case LOWERED -> {
                if (!HologramFieldSite.dock(input, Action.LOWER)) return null;
                expectedAnchor[1]--;
                sameLarge(expectedAnchor);
                evidence.add("loweredAnchor", coordinates(local.anchor()));
                return transition(Stage.ZOOMED, "field-dock");
            }
            case ZOOMED -> {
                if (!read.presented(large)) return null;
                var box = read.mini();
                var b = read.bounds(box);
                zoom = read.zoom(box);
                serial = read.redraws(box);
                input.pointer(b.cx(), b.cy(), -1, false, 1);
                return transition(Stage.TURNED, null);
            }
            case TURNED -> {
                if (!read.presented(large)) return null;
                var box = read.mini();
                require(
                    read.zoom(box) > zoom && read.redraws(box) > serial,
                    "Wheel did not zoom and redraw the same inset");
                sameLarge(expectedAnchor);
                evidence.add("zoom", change(zoom, read.zoom(box)));
                return transition(Stage.LAYERED, "field-zoom");
            }
            case LAYERED -> {
                var box = read.mini();
                if (!read.presented(large)) return null;
                var b = read.bounds(box);
                require(!read.moving(box), "Orbit test unexpectedly in move mode");
                yaw = read.yaw(box);
                serial = read.redraws(box);
                beginCaptureDrag("turnGesture", b.cx(), b.cy(), 18, 4, 1, rawFrame);
                return transition(Stage.TURN_DRAG, null, 0);
            }
            case TURN_DRAG -> {
                sameOpenField();
                sameLarge(expectedAnchor);
                if (!captureDrag.fresh(rawFrame, rawFrameNs, now)) return null;
                if (captureDrag.step < DRAG_STEPS) return moveCaptureDrag(rawFrame, "field-turn-held");
                require(read.yaw(read.mini()) > yaw, "Rightward orbit did not turn while the button was held");
                endCaptureDrag();
                return transition(Stage.TURN_VERIFIED, null, 0);
            }
            case TURN_VERIFIED -> {
                if (!read.presented(large)) return null;
                var box = read.mini();
                require(
                    read.yaw(box) > yaw && read.redraws(box) > serial,
                    "Right drag did not turn in the expected direction and redraw the inset");
                sameLarge(expectedAnchor);
                evidence.add("turn", change(yaw, read.yaw(box)));
                return transition(Stage.MAIN_ISO, "field-turn");
            }
            case MAIN_ISO -> {
                if (!read.presented(large)) return null;
                var box = read.mini();
                var b = read.bounds(box);
                if (!evidence.has("layerRequested")) {
                    layer = read.layer(box);
                    serial = read.redraws(box);
                    input.click(b.lowerX(), b.footerY());
                    evidence.addProperty("layerRequested", true);
                    return null;
                }
                require(
                    read.layer(box) == layer - 1 && read.redraws(box) > serial,
                    "Real layer control did not cut one layer");
                sameLarge(expectedAnchor);
                evidence.add("layer", change(layer, read.layer(box)));
                return transition(Stage.FROM_ISO, "field-layer");
            }
            case FROM_ISO -> {
                if (!initialIsoRequest) {
                    initialIsoRequest = true;
                    input.key(key, false);
                    return null;
                }
                var frame = WorldCameraHooks.frame(HologramIsometricCamera.OWNER, mc.theWorld);
                if (mc.currentScreen != null || !camera.active()
                    || camera.transitioning()
                    || frame == null
                    || !frame.pickReady()
                    || !worldPresented(large)) return null;
                sameLarge(expectedAnchor);
                require(
                    HologramIsometricCamera.OWNER.equals(frame.ownerId()) && read.owner() == reopened,
                    "Main ISO lost the same parent screen/owner");
                var iso = new JsonObject();
                iso.addProperty("owner", frame.ownerId());
                iso.addProperty("ownerEpoch", frame.ownerEpoch());
                iso.addProperty("sameBlueprintInstance", local.display() == large);
                iso.add("anchor", coordinates(local.anchor()));
                evidence.add("mainIso", iso);
                return transition(Stage.RETURN_FIELD, "field-iso");
            }
            case RETURN_FIELD -> {
                if (!evidence.has("isoReturnRequested")) {
                    input.key(Keyboard.KEY_ESCAPE, false);
                    evidence.addProperty("isoReturnRequested", true);
                    return null;
                }
                if (!read.presented(large) || camera.active() || camera.transitioning()) return null;
                sameOpenField();
                sameLarge(expectedAnchor);
                returnArmFrame = rawFrame;
                returnView = new JsonObject();
                returnView.addProperty("sameField", true);
                returnView.add("anchor", coordinates(local.anchor()));
                evidence.add("isoReturnedField", returnView);
                return transition(Stage.HOLD_RETURNED_FIELD, "field-iso-return", 0);
            }
            case HOLD_RETURNED_FIELD -> {
                sameOpenField();
                sameLarge(expectedAnchor);
                require(
                    read.presented(large) && !camera.active() && !camera.transitioning(),
                    "Returned Field lost its projection");
                if (rawFrame <= returnArmFrame) return null;
                if (returnFirstFrame < 0) {
                    returnFirstFrame = rawFrame;
                    returnFirstNs = rawFrameNs;
                    returnView.addProperty("firstFrame", rawFrame);
                }
                if (rawFrame - returnFirstFrame < 5 || rawFrameNs - returnFirstNs < RETURN_DWELL_NS) return null;
                returnView.addProperty("lastFrame", rawFrame);
                returnView.addProperty("closeNs", System.nanoTime());
                input.key(Keyboard.KEY_ESCAPE, false);
                evidence.addProperty("isoReturn", true);
                return transition(Stage.LEAVE_LARGE, null);
            }
            case LEAVE_LARGE -> {
                if (!firstPerson()) return null;
                sameLook();
                fixtures.closeLarge();
                require(!local.active(), "Large fixture still held");
                request(STAGE_SITE);
                return transition(Stage.SITE_READY, null);
            }
            case SITE_READY -> {
                if (serverComplete != STAGE_SITE || !firstPerson()) return null;
                var ray = syncedRayOnA();
                if (ray == null) return null;
                require(
                    !HologramIsoSite.hasTarget() && HologramIsoSite.idleInput() && !local.active(),
                    "Site challenge must start idle and unselected");
                evidence.add("beforeWorld", serverResult);
                hotbar = mc.thePlayer.inventory.currentItem;
                held = mc.thePlayer.getHeldItem();
                require(
                    hotbar == serverResult.get("selectedSlot")
                        .getAsInt(),
                    "Wrong original projector slot");
                siteInput = input.key(key, true);
                siteInput.add("ray", ray);
                boundSite = HologramIsoSite.get(); // Retire an unintended selection even when this regression fails.
                require(
                    boundSite == null && !HologramIsoSite.hasTarget(),
                    "Shift+V incorrectly selected controller A from the vanilla ray");
                return transition(Stage.SITE_UNSELECTED, null);
            }
            case SITE_UNSELECTED -> {
                if (!read.foreground()) return null;
                emptyField = read.owner();
                recordEmpty("a-unselected-field", "field");
                return transition(Stage.SITE_BACK, "field-site-unselected");
            }
            case SITE_BACK -> {
                require(
                    read.foreground() && read.owner() == emptyField && HologramIsoSite.get() == null,
                    "Unselected Field changed before the second Shift+V");
                siteInput = input.key(key, true);
                return transition(Stage.SITE_AIMED, null);
            }
            case SITE_AIMED -> {
                if (!firstPerson() || syncedRayOnA() == null) return null;
                recordEmpty("a-unselected-ordinary", "ordinary");
                return transition(Stage.SITE_CLICK, "field-site-ordinary");
            }
            case SITE_CLICK -> {
                if (!firstPerson() || syncedRayOnA() == null) return null;
                input.queueSiteUse(held, hotbar);
                return transition(Stage.SITE_OPEN, null);
            }
            case SITE_OPEN -> {
                if (siteInput == null) siteInput = input.takeWorldResult();
                if (siteInput == null) return null;
                var s = HologramIsoSite.get();
                if (s == null || !s.editable() || s.displayed() == null || !read.presented(s.displayed())) return null;
                require(
                    s.x == HologramIsoSiteRig.X && s.y == HologramIsoSiteRig.Y
                        && s.z == HologramIsoSiteRig.Z
                        && s.declaration.facing() == evidence.getAsJsonObject("beforeWorld")
                            .getAsJsonObject("A")
                            .get("extendedFacing")
                            .getAsInt(),
                    "Field did not acquire the independently placed real EBF");
                require(
                    s == input.selectedByWorldInput() && read.owner() != emptyField
                        && s.side == siteInput.getAsJsonObject("ray")
                            .get("side")
                            .getAsInt(),
                    "Field did not originate from the observed vanilla Shift+right press on A");
                if (!read.cameraReady(evidence, "siteCamera")) return null;
                boundSite = s;
                JsonObject target = new JsonObject();
                target.add("anchor", coordinates(new int[] { s.x, s.y, s.z }));
                target.addProperty("facing", s.declaration.facing());
                target.addProperty("controllerId", 1000); // Checked independently by the integrated server fixture.
                target.addProperty("firstPerson", !camera.active() && !WorldCameraHooks.orthographicActive());
                evidence.add("site", target);
                require(
                    mc.thePlayer.inventory.currentItem == hotbar && mc.thePlayer.getHeldItem() == held,
                    "Selection changed the original projector");
                var mode = read.modeEvidence("a-selected-field", "field", s, siteInput);
                mode.addProperty("ns", System.nanoTime());
                modes.add(mode);
                site = new HologramFieldSite(input, read, s, evidence, modes, held, hotbar, key);
                return transition(Stage.MASK, "field-site");
            }
            case MASK -> {
                if (maskIndex == MASKS.length) return transition(Stage.SITE_EDITS, "field-mask");
                require(
                    read.foreground() && HologramIsoSite.get() == boundSite
                        && !camera.active()
                        && !mc.inGameHasFocus
                        && mc.thePlayer.inventory.currentItem == hotbar
                        && mc.thePlayer.getHeldItem() == held
                        && !mc.thePlayer.isSwingInProgress,
                    "World camera, focus, inventory or attack changed while the Field had pointer ownership");
                String action = MASKS[maskIndex];
                if (!maskQueued) {
                    var screen = read.owner();
                    int x = screen.width / 2, y = 24;
                    require(
                        !((HologramMiniature) read.mini()).contains(x, y) && !HologramDock.INSTANCE.contains(x, y),
                        "Negative clicks require unoccupied transparent screen pixels");
                    worldInteractions.set(0);
                    maskArmed = true;
                    input.queueMask(x, y, action);
                    maskQueued = true;
                    return null;
                }
                if (!input.maskDelivered(action)) return null;
                int attempted = worldInteractions.get();
                maskArmed = false;
                require(attempted == 0, "Masked input created a world interaction: " + action);
                var row = new JsonObject();
                row.addProperty("name", action);
                row.addProperty("nativeDrained", true);
                row.addProperty("worldInteractions", attempted);
                row.addProperty("selectedSlot", hotbar);
                maskProof.add(row);
                maskQueued = false;
                maskIndex++;
                return null;
            }
            case SITE_EDITS -> {
                var shot = site.advance();
                if ("site-edits-done".equals(shot)) {
                    site.beginModes();
                    return transition(Stage.SITE_MODES, "field-site-edited");
                }
                return mark(shot);
            }
            case SITE_MODES -> {
                var shot = site.advanceModes();
                if (site.siteCleared()) return transition(Stage.SITE_WORLD, shot);
                return mark(shot);
            }
            case SITE_WORLD -> {
                if (!firstPerson()) return null;
                require(HologramIsoSite.get() == null, "Physical site reappeared before unpaid server readback");
                if (serverRequest < READ_SITE) request(READ_SITE);
                if (serverComplete != READ_SITE) return null;
                evidence.add("afterWorld", serverResult);
                request(RESTORE_SITE);
                return transition(Stage.RESTORED, null);
            }
            case RESTORED -> {
                if (serverComplete != RESTORE_SITE || !firstPerson()) return null;
                evidence.add("restoration", serverResult);
                evidence.add("finalFirstPerson", firstPersonEvidence());
                return transition(Stage.DONE, "field-restored");
            }
            case TIMING -> {
                if (!timingWindow(now)) return null;
                input.key(Keyboard.KEY_ESCAPE, false);
                return transition(Stage.TIMING_RESTORED, null);
            }
            case TIMING_RESTORED -> {
                if (!firstPerson()) return null;
                sameLarge(firstAnchor);
                sameLook();
                fixtures.closeLarge();
                require(!local.active(), "Timing fixture still held");
                evidence.add("finalFirstPerson", firstPersonEvidence());
                return transition(Stage.DONE, null);
            }
            case DONE -> {
                return "done";
            }
        }
        throw new IllegalStateException("Unknown 5D stage " + stage);
    }

    private JsonObject syncedRayOnA() {
        var ray = HologramFieldFixtures.rayOnA(mc);
        return ray != null && ray.get("facing")
            .getAsInt()
            == serverResult.getAsJsonObject("A")
                .get("extendedFacing")
                .getAsInt() ? ray : null;
    }

    private void recordEmpty(String step, String mode) throws IllegalAccessException {
        var proof = read.modeEvidence(step, mode, null, siteInput);
        proof.addProperty("ns", System.nanoTime());
        modes.add(proof);
        siteInput = null;
    }

    private void sameLook() {
        require(
            Math.abs(mc.thePlayer.rotationYaw - largeYaw) < .01
                && Math.abs(mc.thePlayer.rotationPitch - largePitch) < .01,
            "First-person look changed across Field/ISO");
    }

    private boolean timingWindow(long now) throws Exception {
        require(
            read.foreground() && read.owner() == opened && read.source(read.mini()) == fixtures.largeState(),
            "Timing changed the measured owner/source");
        Object box = read.mini();
        boolean folded = timingIndex < 2, drag = timingIndex % 2 == 1;
        boolean loading = timingIndex == 2 && !evidence.has("unfold");
        String segment = loading ? "unfold" : HologramFieldTrace.WINDOWS[timingIndex];
        if (!trace.measuring()) {
            if (read.folded(box) != folded) {
                require(!foldSent, "Fold control did not change view");
                var p = read.bounds(box);
                input.click(p.foldX(), p.foldY());
                foldSent = true;
                return false;
            }
            if (!folded && !read.presented(fixtures.largeState())) return false;
            if (warmUntil == 0) warmUntil = now + SETTLE_NS;
            if (now < warmUntil) return false;
            timingBox = box;
            bounds = read.bounds(box);
            dragStep = 0;
            if (drag) input.pointer(bounds.cx(), bounds.cy(), 1, true, 0);
            evidence.add(segment + "Start", read.cameraStats(box));
            trace.begin(HologramFieldTrace.WINDOWS[timingIndex]);
        }
        if (drag) {
            // Same grid path folded and expanded. When folded, that space is empty and must not regenerate the inset.
            int step = dragStep++ % 8;
            int offset = step < 4 ? -12 + step * 8 : 20 - (step - 4) * 8;
            input.pointer(bounds.cx() + offset, bounds.cy() + step % 3, -1, false, 0);
            trace.deliveredDrag();
        }
        // Preserve every frame from the former 350 ms cut. Do not restart a failed steady window.
        if (loading) {
            int serial = read.redraws(box);
            if (!read.settled(box) || serial != quietSerial) {
                quietSince = 0;
                quietSerial = serial;
            } else if (quietSince == 0) quietSince = now;
            if ((quietSince == 0 || now - quietSince < SETTLE_NS) && now - warmUntil < 12_000_000_000L) return false;
        }
        if (!trace.enough()) return false;
        trace.end(loading);
        evidence.add(segment + "End", read.cameraStats(box));
        if (loading) {
            evidence.addProperty("quietNs", quietSince == 0 ? 0 : now - quietSince);
            evidence.add("expanded-idleStart", read.cameraStats(box));
            trace.begin("expanded-idle");
            return false;
        }
        if (drag) input.pointer(bounds.cx(), bounds.cy(), 1, false, 0);
        sameLarge(firstAnchor);
        warmUntil = 0;
        foldSent = false;
        started = now;
        return ++timingIndex == HologramFieldTrace.WINDOWS.length;
    }

    public LongConsumer timingObserver() {
        require(timing, "Do not use capture as a performance measurement");
        return this::renderEnd;
    }

    private void renderEnd(long now) {
        if (!trace.measuring()) return;
        try {
            require(
                read.foreground() && read.mini() == timingBox && read.folded(timingBox) == (timingIndex < 2),
                "Inset detached or changed fold state inside timing window");
            trace.render(now, read.redraws(timingBox), read.terrainSerial(timingBox));
        } catch (ReflectiveOperationException failed) {
            throw new IllegalStateException("Redraw readback binding changed", failed);
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void beforeCameraTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) input.observeIsoFieldIntent();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void nativeWorldTick(TickEvent.ClientTickEvent event) {
        input.worldTick(event.phase == TickEvent.Phase.START);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void nativeWorldKey(InputEvent.KeyInputEvent event) {
        input.observeWorldKey();
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void nativeWorldMouse(MouseEvent event) {
        input.observeWorldMouse(event);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void nativeWorldMenu(GuiOpenEvent event) {
        input.observeWorldMenu(event);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void worldInput(PlayerInteractEvent event) {
        if (event.entityPlayer == null || !actor.equals(event.entityPlayer.getUniqueID())) return;
        if (maskArmed) worldInteractions.incrementAndGet();
        input.observeWorldInteraction();
    }

    private void request(int action) {
        require(
            serverRequest == serverComplete && action == serverRequest + 1,
            "Out of order 5D server fixture request");
        serverRequest = action;
    }

    public void serverTick(boolean stopping) {
        if (stopping) {
            var restored = fixtures.restoreServer();
            if (restored != null) recoveredOnAbort = restored;
            return;
        }
        int work = serverRequest;
        if (work == serverComplete) return;
        serverResult = switch (work) {
            case STAGE_SITE -> fixtures.stageServer();
            case READ_SITE -> fixtures.verifyUnpaidServer();
            case RESTORE_SITE -> fixtures.restoreServer();
            default -> throw new IllegalStateException("Unknown 5D server operation");
        };
        serverComplete = work;
    }

    private void sameOpenField() throws IllegalAccessException {
        require(read.foreground() && read.owner() == reopened, "Original Field is not the active capture screen");
    }

    private static final class CaptureDrag {

        final int x, y, dx, dy, button;
        final JsonObject evidence = new JsonObject();
        final JsonArray motions = new JsonArray();
        int step, lastBeforeFrame;
        long lastInputNs;

        CaptureDrag(int x, int y, int dx, int dy, int button, int frame) {
            this.x = x;
            this.y = y;
            this.dx = dx;
            this.dy = dy;
            this.button = button;
            lastBeforeFrame = frame;
            lastInputNs = System.nanoTime();
            evidence.addProperty("button", button);
            evidence.addProperty("startX", x);
            evidence.addProperty("startY", y);
            evidence.addProperty("pressNs", lastInputNs);
            evidence.add("motions", motions);
        }

        boolean fresh(int frame, long frameNs, long now) {
            return frame > lastBeforeFrame && frameNs >= lastInputNs && now - lastInputNs >= DRAG_SPACING_NS;
        }
    }

    private void beginCaptureDrag(String name, int x, int y, int dx, int dy, int button, int frame) throws Exception {
        require(!timing && captureDrag == null, "Cannot begin a second capture gesture or record timing");
        captureDrag = new CaptureDrag(x, y, dx, dy, button, frame);
        evidence.add(name, captureDrag.evidence);
        input.pointer(x, y, button, true, 0);
    }

    private String moveCaptureDrag(int frame, String heldShot) throws Exception {
        var drag = captureDrag;
        int step = ++drag.step;
        int x = drag.x + Math.round(drag.dx * step / (float) DRAG_STEPS);
        int y = drag.y + Math.round(drag.dy * step / (float) DRAG_STEPS);
        drag.lastBeforeFrame = frame;
        drag.lastInputNs = System.nanoTime();
        input.pointer(x, y, -1, false, 0);
        var point = new JsonObject();
        point.addProperty("ns", drag.lastInputNs);
        point.addProperty("x", x);
        point.addProperty("y", y);
        drag.motions.add(point);
        return step == DRAG_STEPS / 2 ? mark(heldShot) : null;
    }

    private void endCaptureDrag() throws Exception {
        var drag = captureDrag;
        long ns = System.nanoTime();
        input.pointer(drag.x + drag.dx, drag.y + drag.dy, drag.button, false, 0);
        drag.evidence.addProperty("releaseNs", ns);
        captureDrag = null;
    }

    private static JsonArray coordinates(int[] p) {
        var a = new JsonArray();
        for (int v : p) a.add(new com.google.gson.JsonPrimitive(v));
        return a;
    }

    private static JsonObject change(double before, double after) {
        var row = new JsonObject();
        row.addProperty("before", before);
        row.addProperty("after", after);
        return row;
    }

    public void finish(int rgbaFrames) throws Exception {
        require(
            stage == Stage.DONE && firstPerson()
                && !local.active()
                && !HologramIsoSite.hasTarget()
                && read.sharedMini() == null,
            "5D proof/witness or inset recovery incomplete");
        evidence.addProperty("retiredSharedInset", true);
        trace.finish(rgbaFrames);
        evidence.addProperty("restoredLocalFixture", true);
        close();
    }

    @Override
    public void close() throws Exception {
        if (closed) return;
        closed = true;
        maskArmed = false;
        if (!timing) {
            FMLCommonHandler.instance()
                .bus()
                .unregister(this);
            MinecraftForge.EVENT_BUS.unregister(this);
        }
        try {
            if (HologramFieldInput.owned()) {
                // Failure cleanup only. The normal exit was driven by Esc and already asserted.
                try {
                    if (initialIsoRequest && camera.active()) camera.close();
                    if (!maskQueued && read.foreground()) mc.displayGuiScreen(null);
                    var ownedSite = boundSite != null ? boundSite : input.selectedByWorldInput();
                    if (ownedSite != null && HologramIsoSite.get() == ownedSite) HologramIsoSite.clear(false);
                } finally {
                    fixtures.closeLarge();
                }
            }
        } finally {
            evidence.addProperty("syntheticDesktopFocus", systemFocusSimulated);
            if (recoveredOnAbort != null) evidence.add("failureRestoration", recoveredOnAbort);
            input.close();
        }
    }
}
