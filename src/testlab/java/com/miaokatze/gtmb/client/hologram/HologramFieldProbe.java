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
        REOPEN_READY,
        PAN_START,
        PAN_DRAG,
        TURN_START,
        TURN_DRAG,
        WHEEL,
        ZOOMED,
        SLICED,
        UNSLICED,
        FOLD,
        UNFOLD,
        UNFOLDED,
        ENLARGE,
        ENLARGED,
        LARGE_FOLDED,
        LARGE_RESTORED,
        COMPACT,
        LOOK,
        LOOK_BACK,
        MOVEMENT,
        NUDGE,
        RAISED,
        LOWERED,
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
        SAMPLE_OPEN,
        SAMPLE_USE,
        CENTER_READY,
        CENTER_CLICK,
        CENTER_CLOSE,
        CENTER_RETURNED,
        SAMPLE_CLEAR,
        SAMPLE_LIST,
        AIM_B,
        CLICK_B,
        PICKED_B,
        B_ENLARGE,
        B_TARGET,
        B_SEEN,
        B_CELL,
        CLOSE_B,
        CLEAR_B,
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
    private HologramFieldViewportPick viewportPick;
    private boolean initialIsoRequest, systemFocusSimulated, closed;
    private int turnSteps;
    private JsonObject secondInput, bPick;
    private long bRevision;
    private double largeYaw, largePitch;
    private JsonObject viewBefore;
    private net.minecraft.nbt.NBTTagCompound planBefore;
    private final JsonArray monitorInputs = new JsonArray(), movements = new JsonArray();
    private final JsonObject insetOrientations = new JsonObject();
    private int maskIndex, hotbar, timingIndex, dragStep;
    private int[] firstAnchor, expectedAnchor;
    private CaptureDrag captureDrag;
    private JsonObject returnView;
    private int returnArmFrame, returnFirstFrame = -1;
    private long returnFirstNs;
    private ItemStack held;
    private long unfoldClick, lastPresentation;
    private boolean seenStable;
    private boolean maskQueued;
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
                firstAnchor != null && fixtures.largeState().cells.size() == 15937,
                "Not the registered 15937-cell cathedral");
            evidence.add("largeAnchor", coordinates(firstAnchor));
            if (!timing) {
                evidence.add("siteModes", modes);
                evidence.add("insetOrientations", insetOrientations);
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
                if (!firstPerson() || !worldPresented(large) || !read.visible(large)) return null;
                var sr = new net.minecraft.client.gui.ScaledResolution(mc, mc.displayWidth, mc.displayHeight);
                evidence.add(
                    "passiveLayout",
                    read.compactLayout(read.sharedMini(), sr.getScaledWidth(), sr.getScaledHeight()));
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
                evidence.add("layout", read.compactLayout(largeMini, opened.width, opened.height));
                evidence.add("defaultScale", read.scale(largeMini, large, firstAnchor, (float) largeYaw));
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
                return transition(Stage.REOPEN_READY, null);
            }
            case REOPEN_READY -> {
                if (!read.presented(large)) return null;
                reopened = read.owner();
                require(
                    reopened != opened && read.mini() == largeMini,
                    "Expected a new Field owner reusing the held placement's miniature");
                evidence.addProperty("sharedInsetReused", true);
                sameLarge(firstAnchor);
                expectedAnchor = firstAnchor.clone();
                viewBefore = read.view(largeMini);
                planBefore = (net.minecraft.nbt.NBTTagCompound) large.data.copy();
                evidence.add("monitorInputs", monitorInputs);
                evidence.add("initialView", viewBefore);
                return transition(Stage.PAN_START, "field-reopen");
            }
            case PAN_START, TURN_START -> {
                boolean pan = stage == Stage.PAN_START;
                var b = read.bounds(largeMini);
                require(!HologramDock.INSTANCE.contains(b.cx(), b.cy()), "Dock obscures the test pixel");
                beginCaptureDrag(pan ? "panGesture" : "rightGesture", b.cx(), b.cy(), 18, 8, pan ? 2 : 1, rawFrame);
                return transition(pan ? Stage.PAN_DRAG : Stage.TURN_DRAG, null, 0);
            }
            case PAN_DRAG, TURN_DRAG -> {
                boolean pan = stage == Stage.PAN_DRAG;
                verifyMonitor(large);
                if (!captureDrag.fresh(rawFrame, rawFrameNs, now)) return null;
                if (captureDrag.step < DRAG_STEPS)
                    return moveCaptureDrag(rawFrame, pan ? "field-pan-held" : "field-right-held");
                endCaptureDrag();
                observeMonitor(pan ? "pan" : "turn", large);
                return transition(
                    pan ? Stage.TURN_START : Stage.WHEEL,
                    pan ? "field-pan-release" : "field-right-release");
            }
            case WHEEL -> {
                var b = read.bounds(largeMini);
                input.pointer(b.cx(), b.cy(), -1, false, 1);
                return transition(Stage.ZOOMED, null);
            }
            case ZOOMED -> {
                observeMonitor("wheel", large);
                return transition(Stage.SLICED, "field-zoomed");
            }
            case SLICED, UNSLICED -> {
                boolean enable = stage == Stage.SLICED;
                String name = enable ? "sliceOn" : "sliceOff";
                if (!evidence.has(name + "Key")) {
                    evidence.add(name + "Key", input.key(Keyboard.KEY_X, false));
                    return null;
                }
                if (Double.isFinite(
                    Double.parseDouble(
                        read.view(largeMini)
                            .get("ceiling")
                            .getAsString()))
                    != enable) return null;
                observeMonitor(name, large);
                return transition(enable ? Stage.UNSLICED : Stage.FOLD, enable ? "field-xray-on" : "field-xray-off");
            }
            case FOLD -> {
                var b = read.bounds(largeMini);
                require(
                    !read.folded(largeMini) && !HologramDock.INSTANCE.contains(b.foldX(), b.foldY()),
                    "Fold button hidden");
                input.click(b.foldX(), b.foldY());
                return transition(Stage.UNFOLD, null);
            }
            case UNFOLD -> {
                var box = (HologramMiniature) largeMini;
                var b = read.bounds(largeMini);
                require(
                    read.folded(largeMini) && !read.visible(large)
                        && !box.contains(b.cx(), b.cy())
                        && box.contains(b.foldX(), b.foldY()),
                    "Fold did not collapse content while retaining the title");
                sameLarge(firstAnchor);
                if (!evidence.has("folded")) {
                    evidence.addProperty("folded", true);
                    nextAction = now + SETTLE_NS;
                    return mark("field-folded");
                }
                evidence.addProperty("filmUnfoldClickNs", input.click(b.foldX(), b.foldY()));
                return transition(Stage.UNFOLDED, "field-unfold-first", 0);
            }
            case UNFOLDED -> {
                if (!read.presented(large) || !read.cameraReady(evidence, "unfoldCamera")) return null;
                observeMonitor("unfold", large);
                evidence.add("unfoldedLayout", read.compactLayout(largeMini, reopened.width, reopened.height));
                return transition(Stage.ENLARGE, "field-unfolded");
            }
            case ENLARGE -> {
                title(2);
                return transition(Stage.ENLARGED, null);
            }
            case ENLARGED -> {
                if (!read.presented(large) || !read.settled(largeMini)) return null;
                evidence.add("enlargedLayout", read.layout(largeMini, reopened.width, reopened.height, true));
                return transition(Stage.LARGE_FOLDED, "field-enlarged");
            }
            case LARGE_FOLDED -> {
                if (!read.folded(largeMini)) {
                    title(1);
                    nextAction = now + SETTLE_NS;
                    return null;
                }
                var b = read.bounds(largeMini);
                require(
                    !read.visible(large) && !((HologramMiniature) largeMini).contains(b.cx(), b.cy()),
                    "Expanded image still accepts content when folded");
                var folded = b.evidence(reopened.width, reopened.height);
                folded.addProperty("imageHit", ((HologramMiniature) largeMini).contains(b.cx(), b.cy()));
                folded.addProperty("titleHit", ((HologramMiniature) largeMini).contains(b.foldX(), b.foldY()));
                evidence.add("largeFoldedBounds", folded);
                return transition(Stage.LARGE_RESTORED, "field-large-folded");
            }
            case LARGE_RESTORED -> {
                if (read.folded(largeMini)) {
                    title(1);
                    return null;
                }
                if (!read.presented(large) || !read.settled(largeMini)) return null;
                evidence.add("reopenedLarge", read.layout(largeMini, reopened.width, reopened.height, true));
                return transition(Stage.COMPACT, "field-large-restored");
            }
            case COMPACT -> {
                if (read.bounds(largeMini)
                    .top() != 8) {
                    title(2);
                    nextAction = now + SETTLE_NS;
                    return null;
                }
                if (!read.presented(large) || !read.settled(largeMini)) return null;
                evidence.add("restoredLayout", read.compactLayout(largeMini, reopened.width, reopened.height));
                evidence.add("beforePlayerTurn", read.view(largeMini));
                evidence.addProperty("beforePlayerPresents", read.presentations(largeMini));
                return transition(Stage.LOOK, "field-compact");
            }
            case LOOK -> {
                if (Math.floor((mc.thePlayer.rotationYaw + 180) / 90) == Math.floor((largeYaw + 180) / 90)) {
                    require(++turnSteps <= 250, "World pointer never crossed an entry-heading sector");
                    freeTurn(false);
                    return null;
                }
                if (!evidence.has("turnedPlayer")) {
                    evidence.add("turnedPlayer", firstPersonEvidence());
                    nextAction = now + SETTLE_NS;
                    return null;
                }
                evidence.add("turnedPlayer", firstPersonEvidence());
                evidence.add("whilePlayerTurned", read.view(largeMini));
                evidence.addProperty("turnedPlayerPresents", read.presentations(largeMini));
                return transition(Stage.LOOK_BACK, "field-independent");
            }
            case LOOK_BACK -> {
                if (turnSteps > 0) {
                    freeTurn(true);
                    turnSteps--;
                    return null;
                }
                sameLook();
                title(3);
                return transition(Stage.MOVEMENT, null);
            }
            case MOVEMENT -> {
                // Holding the pointer over the inset must not swallow movement or edit the plan.
                verifyMonitor(large);
                var b = read.bounds(largeMini);
                require(
                    ((HologramMiniature) largeMini).contains(b.cx(), b.cy())
                        && !HologramDock.INSTANCE.contains(b.cx(), b.cy()),
                    "Movement test requires the inset interior");
                var settings = mc.gameSettings;
                int i = movements.size();
                String[] names = { "forward", "back", "left", "right", "jump", "sneak" };
                int[] codes = { settings.keyBindForward.getKeyCode(), settings.keyBindBack.getKeyCode(),
                    settings.keyBindLeft.getKeyCode(), settings.keyBindRight.getKeyCode(),
                    settings.keyBindJump.getKeyCode(), settings.keyBindSneak.getKeyCode() };
                var proof = input.movement(names[i], codes[i], b.cx(), b.cy());
                if (proof == null) return null;
                movements.add(proof);
                if (movements.size() != names.length) return mark("field-move-" + names[i]);
                evidence.add("movement", movements);
                return transition(Stage.NUDGE, "field-move-" + names[i]);
            }
            case NUDGE -> {
                sameOpenField();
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
                return transition(Stage.FROM_ISO, "field-dock");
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
                double full = frame.pose()
                    .yawDegrees(),
                    fullPitch = frame.pose()
                        .pitchDegrees();
                double snapped = 90 * Math.floor((largeYaw + 180) / 90) + 45;
                require(
                    Math.abs(Math.IEEEremainder(full - snapped, 360)) < .01,
                    "Actual main ISO heading differs from player-entry heading");
                sameOrientation(full, fullPitch, viewBefore, "reopened Field");
                for (String shot : new String[] { "field-first-person", "field-open" }) {
                    require(insetOrientations.has(shot), "Missing rendered inset orientation at " + shot);
                    var witness = insetOrientations.getAsJsonObject(shot);
                    sameOrientation(full, fullPitch, witness.getAsJsonObject("view"), shot);
                }
                iso.addProperty("yawDeg", full);
                iso.addProperty("pitchDeg", fullPitch);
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
                evidence.add("siteLayout", read.compactLayout(read.mini(), read.owner().width, read.owner().height));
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
                    bounds = read.bounds(read.mini());
                    int x = bounds.cx(), y = bounds.cy();
                    require(
                        ((HologramMiniature) read.mini()).contains(x, y) && !HologramDock.INSTANCE.contains(x, y),
                        "Mask challenges require a pixel inside the miniature image");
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
                row.addProperty("x", bounds.cx());
                row.addProperty("y", bounds.cy());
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
                if (site.siteCleared()) return transition(Stage.SAMPLE_OPEN, shot);
                return mark(shot);
            }
            case SAMPLE_OPEN -> {
                if (!firstPerson() || HologramFieldFixtures.rayOnA(mc) == null) return null;
                require(HologramIsoSite.selectTarget(mc.objectMouseOver), "Could not open fresh controller A");
                return transition(Stage.SAMPLE_USE, null);
            }
            case SAMPLE_USE -> {
                var target = HologramIsoSite.get();
                if (target == null || !target.editable() || !read.visible(target.displayed())) return null;
                sampleHatch(target);
                boundSite = target;
                viewportPick = new HologramFieldViewportPick(target, input, read);
                viewportPick.open(key);
                return transition(Stage.CENTER_READY, null);
            }
            case CENTER_READY -> {
                if (!viewportPick.ready()) return null;
                worldInteractions.set(0);
                maskArmed = true;
                return transition(Stage.CENTER_CLICK, "field-center-ready");
            }
            case CENTER_CLICK -> {
                var proof = viewportPick.click();
                if (proof == null) return null;
                maskArmed = false;
                proof.addProperty("worldInteractions", worldInteractions.get());
                require(worldInteractions.get() == 0, "Field viewport pick leaked a world interaction");
                evidence.add("centerPick", proof);
                return transition(Stage.CENTER_CLOSE, "field-center-pick");
            }
            case CENTER_CLOSE -> {
                input.key(key, true);
                return transition(Stage.CENTER_RETURNED, null);
            }
            case CENTER_RETURNED -> {
                if (!firstPerson()) return null;
                viewportPick.close();
                return transition(Stage.SAMPLE_CLEAR, null);
            }
            case SAMPLE_CLEAR, SAMPLE_LIST -> {
                if (!firstPerson() || !read.visible(boundSite.displayed())) return null;
                boolean clear = stage == Stage.SAMPLE_CLEAR;
                emptyHand(boundSite, clear);
                if (clear) return transition(Stage.SAMPLE_LIST, null);
                HologramIsoSite.clear(false);
                boundSite = null;
                return transition(Stage.AIM_B, null);
            }
            case AIM_B -> {
                if (!firstPerson()) return null;
                // Only stage the view, like the A rig. The acceptance below needs the actual vanilla hit
                // and a later native press/release, not the angles or a direct selectTarget() call.
                var actor = mc.thePlayer;
                var eye = actor.getPosition(1f);
                double dx = HologramIsoSiteRig.BX + .5 - eye.xCoord, dz = HologramIsoSiteRig.BZ + .5 - eye.zCoord;
                actor.prevRotationYaw = actor.rotationYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
                actor.prevRotationPitch = actor.rotationPitch = (float) Math
                    .toDegrees(-Math.atan2(HologramIsoSiteRig.Y + .5 - eye.yCoord, Math.hypot(dx, dz)));
                mc.entityRenderer.getMouseOver(1f);
                if (HologramFieldFixtures.rayOn(mc, true) == null) return null;
                return transition(Stage.CLICK_B, "field-b-aim");
            }
            case CLICK_B -> {
                input.queueSiteUse(held, hotbar, true);
                return transition(Stage.PICKED_B, null);
            }
            case PICKED_B -> {
                if (secondInput == null) secondInput = input.takeWorldResult();
                boundSite = HologramIsoSite.get();
                if (secondInput == null || boundSite == null
                    || !boundSite.editable()
                    || !read.presented(boundSite.displayed())) return null;
                require(
                    boundSite == input.selectedByWorldInput() && boundSite.x == HologramIsoSiteRig.BX
                        && boundSite.y == HologramIsoSiteRig.Y
                        && boundSite.z == HologramIsoSiteRig.BZ
                        && boundSite.declaration.facing() == secondInput.getAsJsonObject("ray")
                            .get("facing")
                            .getAsInt(),
                    "Native click on controller B selected the wrong site");
                evidence.add("secondPick", read.modeEvidence("b-selected-field", "field", boundSite, secondInput));
                return transition(Stage.B_ENLARGE, "field-b-pick");
            }
            case B_ENLARGE -> {
                var b = read.bounds(read.mini());
                input.click(b.titleControl(2), b.foldY());
                return transition(Stage.B_TARGET, null);
            }
            case B_TARGET -> {
                if (!read.presented(boundSite.displayed()) || !read.settled(read.mini())) return null;
                var owner = read.owner();
                evidence.add("bLargeLayout", read.layout(read.mini(), owner.width, owner.height, true));
                bPick = read.topCell(boundSite);
                input.pointer(
                    bPick.get("px")
                        .getAsInt(),
                    bPick.get("py")
                        .getAsInt(),
                    -1,
                    false,
                    0);
                return transition(Stage.B_SEEN, null);
            }
            case B_SEEN -> {
                var hit = HologramFieldScreen.insetHover(boundSite.displayed());
                if (hit == null || hit.x != bPick.get("x")
                    .getAsInt()
                    || hit.y != bPick.get("y")
                        .getAsInt()
                    || hit.z != bPick.get("z")
                        .getAsInt())
                    return null;
                bRevision = boundSite.screen.nativeControllerState()
                    .targetRevision();
                return transition(Stage.B_CELL, "field-b-cell-hover");
            }
            case B_CELL -> {
                if (!bPick.has("releaseNs")) {
                    worldInteractions.set(0);
                    maskArmed = true;
                    bPick.addProperty(
                        "releaseNs",
                        input.click(
                            bPick.get("px")
                                .getAsInt(),
                            bPick.get("py")
                                .getAsInt()));
                    return null;
                }
                var cell = boundSite.editor.selectedCell();
                if (cell == null || cell.index != bPick.get("expectedRank")
                    .getAsInt()) return null;
                maskArmed = false;
                require(
                    worldInteractions.get() == 0 && bRevision == boundSite.screen.nativeControllerState()
                        .targetRevision()
                        && mc.thePlayer.getHeldItem() == held
                        && mc.thePlayer.inventory.currentItem == hotbar,
                    "Viewport selection edited the furnace or leaked a world interaction");
                bPick.addProperty("selectedRank", cell.index);
                bPick.addProperty("worldInteractions", worldInteractions.get());
                evidence.add("bCellPick", bPick);
                return transition(Stage.CLOSE_B, "field-b-cell-pick");
            }
            case CLOSE_B -> {
                input.key(key, true);
                return transition(Stage.CLEAR_B, null);
            }
            case CLEAR_B -> {
                if (!firstPerson()) return null;
                if (HologramIsoSite.get() == boundSite && !evidence.has("bEscapeQueued")) {
                    input.queueSiteEscape(held, hotbar, boundSite);
                    evidence.addProperty("bEscapeQueued", true);
                    return null;
                }
                var cleared = input.takeWorldResult();
                if (cleared == null || HologramIsoSite.hasTarget()) return null;
                evidence.add("bEscaped", cleared);
                return transition(Stage.SITE_WORLD, null);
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

    /** Exercise the real picker with an isolated client sample. No network input or server inventory loan. */
    private void sampleHatch(HologramIsoSite target) throws Exception {
        var before = target.displayed();
        var actor = mc.thePlayer;
        var inventory = actor.inventory;
        int original = inventory.currentItem;
        int slot = 0;
        while (slot < 9 && inventory.mainInventory[slot] != null) slot++;
        require(slot < 9 && slot != original, "No empty client sample slot");
        var eye = actor.getPosition(1f);
        float yaw = actor.rotationYaw, pitch = actor.rotationPitch;
        var previousHit = mc.objectMouseOver;
        var previousEntity = mc.pointedEntity;
        try {
            // Controller A faces east. Its front row spans Z.
            int x = target.x, y = target.y + 3, z = target.z + 1;
            int rank = new HologramRenderGeometry(before).ordinalAt(x, y, z);
            require(rank >= 0, "Fixed front corner absent");
            var cell = target.screen.nativeDeclarationRow(before.cells.get(rank));
            ItemStack sample = null;
            for (var candidate : cell.candidates)
                if (candidate.getItemDamage() == 12737 && HologramLocalControllerEdits.isNativeHatch(candidate)) {
                    sample = candidate.copy();
                    break;
                }
            require(sample != null, "Missing real GT 12737 sample");
            var originalSample = sample.copy();
            double dx = x + .5 - eye.xCoord, dy = y + .5 - eye.yCoord, dz = z + .5 - eye.zCoord;
            actor.rotationYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            actor.rotationPitch = (float) Math.toDegrees(Math.atan2(-dy, Math.hypot(dx, dz)));
            mc.entityRenderer.getMouseOver(1f);
            inventory.mainInventory[slot] = sample;
            inventory.currentItem = slot;
            require(
                HologramIsoSite.get() == null && HologramIsoSite.retainedDisplay() == before,
                "Switching to a sample granted full editor permissions or lost the lock");
            var aimed = HologramProjectionInput.aim(mc, before, true);
            require(
                aimed != null && aimed.x == x && aimed.y == y && aimed.z == z,
                "Real reach failed at fixed hatch, hit="
                    + (aimed == null ? "none" : aimed.x + "," + aimed.y + "," + aimed.z)
                    + ", eye="
                    + eye
                    + ", focused="
                    + mc.inGameHasFocus);
            require(HologramProjectionInput.firstPerson(mc, 1), "Sample right click not routed");
            for (int i = 0; i < 128 && target.screen.heldPending(); i++) target.screen.advanceHeldPlan(true);
            var after = target.displayed();
            require(after != null && after != before, "No draft applied for the held hatch");
            var changed = after.cells.get(new HologramRenderGeometry(after).ordinalAt(x, y, z));
            require(
                changed.targetStack != null && changed.targetStack.isItemEqual(originalSample)
                    && inventory.currentItem == slot
                    && inventory.mainInventory[slot] == sample
                    && ItemStack.areItemStacksEqual(sample, originalSample)
                    && mc.currentScreen == null
                    && !target.screen.stockNativePending(),
                "Wrong sample, unexpected debit, slot change, screen or submission");
            evidence.addProperty("firstPersonHatch", changed.targetStack.getItemDamage());
            evidence.addProperty("firstPersonHatchDistance", aimed.distance);
        } finally {
            inventory.currentItem = original;
            inventory.mainInventory[slot] = null;
            actor.rotationYaw = yaw;
            actor.rotationPitch = pitch;
            mc.objectMouseOver = previousHit;
            mc.pointedEntity = previousEntity;
        }
    }

    private void emptyHand(HologramIsoSite target, boolean clear) throws Exception {
        var before = target.displayed();
        var actor = mc.thePlayer;
        var inventory = actor.inventory;
        int original = inventory.currentItem;
        int slot = 0;
        while (slot < 9 && inventory.mainInventory[slot] != null) slot++;
        require(slot < 9 && slot != original, "No empty client sample slot");
        var eye = actor.getPosition(1f);
        float yaw = actor.rotationYaw, pitch = actor.rotationPitch;
        var previousHit = mc.objectMouseOver;
        var previousEntity = mc.pointedEntity;
        try {
            // Controller A faces east. Its front row spans Z.
            int x = target.x, y = target.y + 3, z = target.z + 1;
            int rank = new HologramRenderGeometry(before).ordinalAt(x, y, z);
            require(rank >= 0, "Fixed front corner absent");
            double dx = x + .5 - eye.xCoord, dy = y + .5 - eye.yCoord, dz = z + .5 - eye.zCoord;
            actor.rotationYaw = (float) Math.toDegrees(Math.atan2(-dx, dz));
            actor.rotationPitch = (float) Math.toDegrees(Math.atan2(-dy, Math.hypot(dx, dz)));
            mc.entityRenderer.getMouseOver(1f);
            inventory.currentItem = slot;
            var hit = HologramProjectionInput.aim(mc, before, true);
            require(
                hit != null && hit.x == x && hit.y == y && hit.z == z && HologramIsoSite.hatchAt(before, hit) == clear,
                "Empty hand aim or projected hatch identity changed, clear=" + clear);
            require(HologramProjectionInput.firstPerson(mc, 1), "Empty hand not routed, clear=" + clear);
            if (clear) {
                for (int i = 0; i < 128 && target.screen.heldPending(); i++) target.screen.advanceHeldPlan(true);
                var after = target.displayed();
                require(
                    before != after && !HologramIsoSite.hatchAt(after, hit) && mc.currentScreen == null,
                    "Clearing a projected hatch must restore the native casing");
                evidence.addProperty("emptyHandCleared", true);
            } else {
                var selected = target.editor.selectedCell();
                require(
                    HologramFieldScreen.emptyDraft() && HologramIsoSite.get() == target
                        && target.page == HologramIsoSite.Page.HATCH
                        && selected != null
                        && selected.index == rank
                        && target.displayed() == before,
                    "Empty hand did not open the selected cell in the left palette");
                evidence.addProperty("emptyHandPalette", true);
            }
            require(
                inventory.currentItem == slot && inventory.mainInventory[slot] == null
                    && !target.screen.stockNativePending(),
                "Empty hand edited inventory or submitted a build");
        } finally {
            if (HologramFieldScreen.open()) mc.displayGuiScreen(null);
            inventory.currentItem = original;
            actor.rotationYaw = yaw;
            actor.rotationPitch = pitch;
            mc.objectMouseOver = previousHit;
            mc.pointedEntity = previousEntity;
        }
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

    private static void sameOrientation(double worldYaw, double worldPitch, JsonObject view, String label) {
        require(
            Math.abs(
                Math.IEEEremainder(
                    worldYaw + Math.toDegrees(
                        view.get("yawRad")
                            .getAsDouble()),
                    360))
                < .01
                && Math.abs(
                    worldPitch - Math.toDegrees(
                        view.get("pitchRad")
                            .getAsDouble()))
                    < .01,
            label + ": submitted inset heading/pitch differs from actual main ISO");
    }

    /** Called at RenderTick END before the host copies this exact marked frame, never from timing. */
    public void observeInsetFrame(String shot, int index, long now) throws IllegalAccessException {
        boolean panel = "field-open".equals(shot);
        require(
            !timing && index >= 0
                && !insetOrientations.has(shot)
                && (panel ? stage == Stage.ESCAPE && read.foreground() && read.owner() == opened && !mc.inGameHasFocus
                    : "field-first-person".equals(shot) && stage == Stage.OPEN
                        && input.ordinary()
                        && read.owner() == null)
                && !camera.active()
                && !WorldCameraHooks.orthographicActive()
                && !mc.gameSettings.hideGUI
                && mc.gameSettings.thirdPersonView == 0
                && mc.renderViewEntity == mc.thePlayer,
            "Wrong first-person viewport or panel for captured frame " + shot);
        var large = fixtures.largeState();
        sameLarge(firstAnchor);
        sameLook();
        require(read.visible(large), "No presented WorldInset in captured frame " + shot);
        var row = new JsonObject();
        row.addProperty("frame", index);
        row.addProperty("ns", now);
        row.addProperty("panelOpen", read.foreground());
        row.addProperty("playerYawDeg", mc.thePlayer.rotationYaw);
        row.addProperty("playerPitchDeg", mc.thePlayer.rotationPitch);
        row.add("view", read.view(read.sharedMini()));
        insetOrientations.add(shot, row);
    }

    private void verifyMonitor(HologramState plan) throws IllegalAccessException {
        sameOpenField();
        sameLarge(firstAnchor);
        sameLook();
        require(
            read.presented(plan) && read.mini() == largeMini && planBefore.equals(plan.data),
            "Inset input changed the draft, source, owner or world anchor");
    }

    private void observeMonitor(String input, HologramState plan) throws IllegalAccessException {
        verifyMonitor(plan);
        var row = new JsonObject();
        row.addProperty("input", input);
        row.add("anchor", coordinates(local.anchor()));
        row.add("view", read.view(largeMini));
        row.addProperty("planUnchanged", planBefore.equals(plan.data));
        monitorInputs.add(row);
    }

    private void title(int control) throws Exception {
        var b = read.bounds(largeMini);
        int x = b.titleControl(control);
        require(!HologramDock.INSTANCE.contains(x, b.foldY()), "Dock obscures miniature title action");
        input.click(x, b.foldY());
    }

    private void freeTurn(boolean reverse) throws Exception {
        int x = reopened.width / 2, y = reopened.height - 54, dx = Math.min(70, reopened.width / 9);
        require(
            dx > 3 && !((HologramMiniature) largeMini).contains(x, y) && !HologramDock.INSTANCE.contains(x, y),
            "No unobscured field for independent look");
        int end = x + (reverse ? -dx : dx);
        input.pointer(x, y, 1, true, 0);
        input.pointer(end, y, -1, false, 0);
        input.pointer(end, y, 1, false, 0);
    }

    private boolean timingWindow(long now) throws Exception {
        require(
            read.foreground() && read.owner() == opened && read.mini() == largeMini,
            "Timing changed the measured owner/source");
        Object box = read.mini();
        boolean drag = timingIndex % 2 == 1;
        boolean loading = timingIndex == 2 && !evidence.has("unfold");
        String segment = loading ? "unfold" : HologramFieldTrace.WINDOWS[timingIndex];
        if (!trace.measuring()) {
            require(timingIndex == 0 && !read.folded(box), "Timing windows must follow the previous Render END");
            sameLarge(firstAnchor);
            timingBox = box;
            lastPresentation = read.presentations(box);
            bounds = read.bounds(box);
            evidence.add("beforeFold", read.cameraStats(box));
            input.click(bounds.foldX(), bounds.foldY());
            require(read.folded(box), "Expected first header click to fold the inset");
            beginTimingWindow("collapsed-idle", read.cameraStats(box));
            return false;
        }
        if (drag) {
            // Same grid path folded and expanded. When folded, that space is empty and must not regenerate the inset.
            int step = dragStep++ % 8;
            int offset = step < 4 ? -12 + step * 8 : 20 - (step - 4) * 8;
            input.pointer(bounds.cx() + offset, bounds.cy() + step % 3, -1, false, 0);
            trace.deliveredDrag();
        }
        // Stop on a real stable presentation, not on a period free of legitimate world changes.
        // On timeout serialize the entire failed timeline rather than restarting or dropping slow frames.
        if (loading && !seenStable && now - unfoldClick < 12_000_000_000L) return false;
        if (!trace.enough()) return false;
        var edge = read.cameraStats(box);
        trace.end(loading);
        evidence.add(segment + "End", edge);
        if (loading) {
            beginTimingWindow("expanded-idle", edge);
        } else {
            if (drag) input.pointer(bounds.cx(), bounds.cy(), 1, false, 0);
            sameLarge(firstAnchor);
            if (++timingIndex == HologramFieldTrace.WINDOWS.length) return true;
            boolean unfold = timingIndex == 2;
            beginTimingWindow(unfold ? "unfold" : HologramFieldTrace.WINDOWS[timingIndex], edge);
            if (unfold) {
                require(read.folded(box), "Missing physical unfold edge");
                unfoldClick = input.click(bounds.foldX(), bounds.foldY());
                evidence.addProperty("unfoldClickNs", unfoldClick);
            } else if (timingIndex % 2 == 1) {
                input.pointer(bounds.cx(), bounds.cy(), 1, true, 0);
            }
        }
        started = now;
        return false;
    }

    private void beginTimingWindow(String name, JsonObject snapshot) {
        // Consecutive windows share this tick boundary; no unmeasured Render END between them.
        dragStep = 0;
        evidence.add(name + "Start", snapshot);
        trace.begin(HologramFieldTrace.WINDOWS[timingIndex]);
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
            var frame = trace.nextInsetFrame();
            read.sampleInset(timingBox, frame);
            if (timingIndex == 2 && !evidence.has("unfold")
                && frame.missing == null
                && frame.openReady
                && frame.settled
                && frame.presentations == lastPresentation + 1) seenStable = true;
            if (frame.presentations >= 0) lastPresentation = frame.presentations;
            trace.render(now, read.redraws(timingBox));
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
                if (viewportPick != null) viewportPick.close();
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
