// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Queue;
import java.util.concurrent.atomic.AtomicInteger;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiIngameMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.item.ItemStack;
import net.minecraft.util.IntHashMap;
import net.minecraftforge.client.event.GuiOpenEvent;
import net.minecraftforge.client.event.MouseEvent;

import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;
import org.lwjgl.opengl.Display;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.relauncher.ReflectionHelper;

/** Real screen/input dispatch in one private client. No physical desktop input or OS focus override. */
final class HologramFieldInput implements AutoCloseable {

    private static HologramFieldInput active;
    private final Thread owner = Thread.currentThread();
    private final Minecraft mc = Minecraft.getMinecraft();
    private final Object world = mc.theWorld, player = mc.thePlayer;
    private final boolean oldFocus = mc.inGameHasFocus;
    private final JsonObject evidence;
    private final JsonArray keys = new JsonArray();
    private final HologramIsoPointer pointer;
    private final Class<?> shim = Class.forName("org.lwjglx.input.Keyboard");
    private final Class<?> rowType = Class.forName("org.lwjglx.input.Keyboard$KeyEvent");
    private final Class<?> stateType = Class.forName("org.lwjglx.input.Keyboard$KeyState");
    private final Object press = stateType.getField("PRESS")
        .get(null),
        release = stateType.getField("RELEASE")
            .get(null);
    private final Constructor<?> row = rowType.getConstructor(int.class, int.class, int.class, stateType, long.class);
    private final Method queueKey = shim.getMethod("addRawKeyEvent", rowType);
    private final Queue<?> queue = (Queue<?>) shim.getField("eventQueue")
        .get(null);
    private final Class<?> mouse = Class.forName("org.lwjglx.input.Mouse");
    private final Method mouseButton = mouse.getMethod("addButtonEvent", int.class, boolean.class);
    private final Method mouseWheel = mouse.getMethod("addWheelEvent", double.class);
    private final Object mouseQueue = field(mouse, "queue").get(null);
    private final Method mouseCount = mouseMethod("getEventCount"), lastWritten = mouseMethod("getLastWrittenPos"),
        mouseCurrent = mouseMethod("getCurrentPos");
    private final Field wheelTotals = field(mouse, "totalScrollAmount"),
        wheelFraction = field(mouse, "fractionalWheelPosition"), wheelAccum = field(mouse, "dwheel");
    private int privateFocusReturns, targetMouseRead;
    private boolean closed, savedWheel;
    private int oldWheelAccum;
    private double oldWheelTotal, oldWheelFraction;
    private long targetKeyNs;
    private String mask;
    private MoveKey movement;
    private long clientTick;
    private volatile WorldAction worldAction;
    private Throwable worldFailure;
    private HologramIsoSite selectedByWorldInput;

    private static final int RIGHT_BUTTON = 1;

    private enum WorldGesture {
        SITE_USE,
        SITE_ESCAPE,
        ISO_FIELD
    }

    private static final class WorldAction {

        final WorldGesture gesture;
        final ItemStack tool;
        final HologramIsoSite site; // null only for the right-click from an empty ordinary view
        final int slot, key;
        final long requestedTick, requestedNs = System.nanoTime();
        final AtomicInteger interactions = new AtomicInteger();
        final int[] mousePositions = { -1, -1 };
        final long[] mouseTimes = new long[2];
        final Object[] keyRows = new Object[2];
        HologramTestLabKey shift;
        BindingState keyBinding, useBinding;
        long pressNs, releaseNs;
        volatile long dispatchTick;
        boolean mouseReleased, pauseCancelled, leakedIsoKey, fieldIntent;
        boolean second;
        JsonObject ray, result;

        WorldAction(WorldGesture gesture, ItemStack tool, int slot, HologramIsoSite site, int key, long requestedTick) {
            this.gesture = gesture;
            this.tool = tool;
            this.slot = slot;
            this.site = site;
            this.key = key;
            this.requestedTick = requestedTick;
        }

        boolean usesController() {
            return gesture == WorldGesture.SITE_USE;
        }

        boolean toFieldFromIso() {
            return gesture == WorldGesture.ISO_FIELD;
        }

        boolean shifted() {
            return gesture != WorldGesture.SITE_ESCAPE;
        }
    }

    /** Undo the repeat count left by a real vanilla press, including when the code was rebound. */
    private static final class BindingState {

        final KeyBinding binding;
        final Field queued;

        BindingState(int code) throws IllegalAccessException {
            var index = ReflectionHelper.findField(KeyBinding.class, "hash", "field_74514_b");
            binding = (KeyBinding) ((IntHashMap) index.get(null)).lookup(code);
            queued = ReflectionHelper.findField(KeyBinding.class, "pressTime", "field_151474_i");
            require(
                idle() && (binding == null || queued.getInt(binding) == 0),
                "Queued world gesture would replace a live key binding");
        }

        boolean idle() {
            return binding == null || !binding.getIsKeyPressed();
        }

        void restore(int code) throws IllegalAccessException {
            if (binding == null) return;
            KeyBinding.setKeyBindState(code, false);
            queued.setInt(binding, 0);
        }
    }

    HologramFieldInput(JsonObject receipt) throws ReflectiveOperationException {
        evidence = receipt;
        String mode = System.getProperty("gtmb.testlab.field5d", "");
        require(
            active == null && ("capture".equals(mode) || "timing".equals(mode))
                && "iso-projection".equals(System.getProperty("miaotest.host.profile"))
                && Boolean.getBoolean("miaotest.host.environment")
                && mc.isIntegratedServerRunning()
                && world != null
                && player != null
                && mc.thePlayer.getUniqueID()
                    .toString()
                    .equals(System.getProperty("miaotest.host.actorUuid"))
                && HologramClient.projectorWorld()
                && mc.currentScreen == null
                && !mc.gameSettings.hideGUI
                && mc.gameSettings.thirdPersonView == 0
                && Display.isCreated(),
            "5D needs the registered private first-person client and a real display");
        evidence.addProperty("initialSystemWindowActive", Display.isActive());
        evidence.add("keys", keys);
        active = this;
        try {
            pointer = new HologramIsoPointer("timing".equals(mode) ? null : receipt);
        } catch (ReflectiveOperationException | RuntimeException | Error error) {
            active = null;
            throw error;
        }
    }

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private Method mouseMethod(String name) throws ReflectiveOperationException {
        Method method = mouseQueue.getClass()
            .getDeclaredMethod(name);
        method.setAccessible(true);
        return method;
    }

    static boolean owned() {
        var input = active;
        return input != null && input.ownsClient();
    }

    private boolean ownsClient() {
        return !closed && owner == Thread.currentThread()
            && world == mc.theWorld
            && player == mc.thePlayer
            && !mc.thePlayer.isDead
            && mc.isIntegratedServerRunning();
    }

    private void checkOwner() {
        require(active == this && ownsClient() && Display.isCreated(), "Private input target lost identity");
    }

    /** Hidden desktop vanilla skips the GUI-to-world game focus handback. Do not activate the OS window. */
    void worldFocus() {
        checkOwner();
        if (mc.currentScreen == null && !Display.isActive() && !mc.inGameHasFocus) {
            mc.inGameHasFocus = true;
            privateFocusReturns++;
        }
    }

    /**
     * Scope the current native event as HologramIsoPointer does for a mouse edge.
     * Client event bus in world, vanilla GuiScreen input in GUI. No business key handler calls.
     */
    JsonObject key(int code, boolean shift) throws Exception {
        checkOwner();
        require(
            code > 0 && !Keyboard.isKeyDown(code)
                && HologramKeyBindings.modifiers() == 0
                && queue.size() == 1
                && mask == null
                && worldAction == null,
            "Expected idle native keyboard");
        GuiScreen initial = mc.currentScreen;
        var witness = new JsonObject();
        witness.addProperty("ns", System.nanoTime());
        witness.addProperty("key", code);
        witness.addProperty("shift", shift);
        witness.addProperty("route", initial == null ? "FML" : "GuiScreen");
        keys.add(witness);
        try (var mod = HologramTestLabKey.bind(HologramTestLabKey.Key.SHIFT)) {
            if (shift) mod.set(true);
            keyEdge(initial, code, true);
            keyEdge(mc.currentScreen, code, false);
        }
        require(HologramKeyBindings.modifiers() == 0, "Native key scope leaked a modifier");
        witness.addProperty("released", true);
        return witness;
    }

    private void keyEdge(GuiScreen screen, int code, boolean down) throws Exception {
        Object current = queue.element();
        String[] names = { "key", "keyNonScancode", "codepoint", "state", "nano" };
        Object[] saved = new Object[names.length], value = { code, code, down && code == Keyboard.KEY_3 ? (int) '3' : 0,
            down ? press : release, System.nanoTime() };
        Field[] fields = new Field[names.length];
        for (int i = 0; i < names.length; i++) {
            fields[i] = rowType.getField(names[i]);
            saved[i] = fields[i].get(current);
        }
        try {
            for (int i = 0; i < fields.length; i++) fields[i].set(current, value[i]);
            require(
                Keyboard.getEventKey() == code && Keyboard.getEventKeyState() == down && !Keyboard.isRepeatEvent(),
                "LWJGL did not expose the intended key edge");
            if (screen == null) {
                worldFocus();
                WorldCameraHooks.beginKeyEvent(code, down, false);
                try {
                    FMLCommonHandler.instance()
                        .fireKeyInput();
                } finally {
                    WorldCameraHooks.endKeyEvent();
                }
            } else screen.handleKeyboardInput();
        } finally {
            for (int i = 0; i < fields.length; i++) fields[i].set(current, saved[i]);
        }
    }

    void pointer(int x, int y, int button, boolean down, int delta) throws Exception {
        checkOwner();
        GuiScreen screen = mc.currentScreen;
        require(
            screen != null && x >= 0 && y >= 0 && x < screen.width && y < screen.height,
            "No on-screen pointer target");
        position(screen, x, y);
        pointer.deliverToScreen(button, down, delta);
    }

    void isoClick(com.miaokatze.miaokatzecore.client.camera.CameraFrame frame, int x, int y) throws Exception {
        checkOwner();
        require(
            stableMainIso() && frame == HologramIsometricCamera.INSTANCE.navigationFrame()
                && x >= 0
                && y >= 0
                && x < frame.scaledWidth()
                && y < frame.scaledHeight()
                && !HologramDock.INSTANCE.contains(x, y),
            "No current native ISO world target");
        pointer.gui(frame, x, y);
        pointer.worldButton(true);
        pointer.worldButton(false);
    }

    long click(int x, int y) throws Exception {
        pointer(x, y, 0, true, 0);
        long release = System.nanoTime(); // The header acts on release, not on press or on the next client tick.
        pointer(x, y, 0, false, 0);
        return release;
    }

    private void position(GuiScreen screen, int x, int y) throws IllegalAccessException {
        // Ensure the injected pixel maps back to the selected GUI coordinate under vanilla's integer conversion.
        pointer.at(
            (int) Math.ceil(x * (double) mc.displayWidth / screen.width),
            (int) Math.ceil((screen.height - 1 - y) * (double) mc.displayHeight / screen.height));
        require(
            Mouse.getX() * screen.width / mc.displayWidth == x
                && screen.height - 1 - Mouse.getY() * screen.height / mc.displayHeight == y,
            "Physical pointer did not map back to the requested GUI pixel");
    }

    void queueSiteUse(ItemStack tool, int slot) throws ReflectiveOperationException {
        queueSiteUse(tool, slot, false);
    }

    void queueSiteUse(ItemStack tool, int slot, boolean second) throws ReflectiveOperationException {
        WorldAction action = new WorldAction(WorldGesture.SITE_USE, tool, slot, null, Keyboard.KEY_LSHIFT, clientTick);
        action.second = second;
        queueWorld(action);
    }

    void queueSiteEscape(ItemStack tool, int slot, HologramIsoSite site) throws ReflectiveOperationException {
        require(site != null, "Escape challenge needs the original physical site");
        queueWorld(new WorldAction(WorldGesture.SITE_ESCAPE, tool, slot, site, Keyboard.KEY_ESCAPE, clientTick));
    }

    void queueIsoReturn(ItemStack tool, int slot, HologramIsoSite site, int isoKey)
        throws ReflectiveOperationException {
        require(
            site != null && HologramIsometricCamera.INSTANCE.toggleKey(isoKey)
                && isoKey != Keyboard.KEY_LSHIFT
                && isoKey != Keyboard.KEY_ESCAPE,
            "Missing original site or ISO key");
        queueWorld(new WorldAction(WorldGesture.ISO_FIELD, tool, slot, site, isoKey, clientTick));
    }

    private void queueWorld(WorldAction action) throws ReflectiveOperationException {
        require(worldAction == null && mask == null, "Two native input challenges would overlap");
        worldPreconditions(action);
        worldAction = action;
    }

    boolean ordinary() {
        var camera = HologramIsometricCamera.INSTANCE;
        return mc.currentScreen == null && mc.inGameHasFocus
            && !camera.active()
            && !camera.transitioning()
            && !WorldCameraHooks.orthographicActive()
            && !mc.gameSettings.hideGUI
            && mc.gameSettings.thirdPersonView == 0
            && mc.renderViewEntity == mc.thePlayer;
    }

    private void worldPreconditions(WorldAction action) throws ReflectiveOperationException {
        checkOwner();
        require(
            (action.toFieldFromIso() ? stableMainIso() : ordinary())
                && mc.thePlayer.inventory.currentItem == action.slot
                && mc.thePlayer.getHeldItem() == action.tool
                && HologramClient.projectorWorld()
                && HologramIsoSite.get() == action.site
                && HologramKeyBindings.modifiers() == 0
                && !Keyboard.isKeyDown(action.key)
                && !Mouse.isButtonDown(RIGHT_BUTTON)
                && queue.size() == 1
                && (int) mouseCount.invoke(mouseQueue) == 0,
            "World input requires the original projector, expected focused mode and idle native queues");
        if (action.usesController()) require(
            HologramIsoSite.idleInput() && !HologramIsoSite.hasTarget()
                && HologramFieldFixtures.rayOn(mc, action.second) != null
                && mc.gameSettings.keyBindUseItem.getKeyCode() == RIGHT_BUTTON - 100,
            "Expected idle projector with its actual right button and the vanilla ray on the requested controller");
    }

    private boolean stableMainIso() {
        var camera = HologramIsometricCamera.INSTANCE;
        var frame = WorldCameraHooks.frame(HologramIsometricCamera.OWNER, mc.theWorld);
        return mc.currentScreen == null && mc.inGameHasFocus
            && camera.active()
            && !camera.transitioning()
            && frame != null
            && frame.pickReady();
    }

    /** Only stage edges at START. Minecraft.runTick owns the mouse and keyboard dispatch and their order. */
    void worldTick(boolean start) {
        if (start) {
            clientTick++;
            // SDL refreshes modifier state on the private desktop. Hold the physical sample until
            // release, leaving the player's movementInput and game key bindings to vanilla.
            if (movement != null && movement.up == null && ownsClient()) {
                movement.physical.put(movement.index, (byte) 1);
            }
        }
        var action = worldAction;
        if (action == null || action.result != null || worldFailure != null) return;
        try {
            if (start) {
                worldPreconditions(action);
                require(clientTick == action.requestedTick + 1, "World input missed the next client tick");
                action.keyBinding = new BindingState(action.key);
                if (action.usesController()) action.useBinding = new BindingState(RIGHT_BUTTON - 100);
                if (action.shifted()) {
                    // LWJGL drains mouse before keys; queued KeyEvents do not change SDL's isKeyDown state.
                    // Hold Shift for the actual Forge/Core dispatch of this one tick, then restore its byte.
                    action.shift = HologramTestLabKey.bind(HologramTestLabKey.Key.SHIFT);
                    action.shift.set(true);
                }
                action.dispatchTick = clientTick;
                action.pressNs = System.nanoTime();
                action.releaseNs = Math.max(System.nanoTime(), action.pressNs + 1);
                action.keyRows[0] = row.newInstance(action.key, action.key, 0, press, action.pressNs);
                action.keyRows[1] = row.newInstance(action.key, action.key, 0, release, action.releaseNs);
                queueKey.invoke(null, action.keyRows[0]);
                queueKey.invoke(null, action.keyRows[1]);
                require(queue.size() == 3, "Native keyboard queue did not admit both world edges");
                if (action.usesController()) for (int i = 0; i < 2; i++) {
                    mouseButton.invoke(null, RIGHT_BUTTON, i == 0);
                    action.mousePositions[i] = (int) lastWritten.invoke(mouseQueue);
                    action.mouseTimes[i] = mouseEventTimes()[action.mousePositions[i]];
                    require((int) mouseCount.invoke(mouseQueue) == i + 1, "Native mouse queue lost a world edge");
                }
            } else if (action.dispatchTick != 0) {
                finishWorldTick(action);
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            failWorld(action, failure);
        }
    }

    private void failWorld(WorldAction action, Throwable failure) {
        worldFailure = failure;
        try {
            restoreWorld(action);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError cleanup) {
            failure.addSuppressed(cleanup);
        }
    }

    /** At END, before the production camera tick consumes its raw flag, read only the distinct Shift+V intent. */
    void observeIsoFieldIntent() {
        var action = worldAction;
        if (action == null || !action.toFieldFromIso()
            || action.dispatchTick == 0
            || action.dispatchTick != clientTick
            || action.result != null
            || worldFailure != null) return;
        try {
            action.fieldIntent = HologramFieldReadback.isoFieldQueued();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failure) {
            failWorld(action, failure);
        }
    }

    /** Read the exact Forge edges dequeued by Minecraft, after production's cancelable handler. */
    void observeWorldMouse(MouseEvent event) {
        var action = worldAction;
        if (action == null || action.dispatchTick != clientTick
            || action.dispatchTick == 0
            || action.result != null
            || !action.usesController()
            || event.button != RIGHT_BUTTON) return;
        if (Mouse.getEventNanoseconds() != action.mouseTimes[event.buttonstate ? 0 : 1]) return;
        if (event.buttonstate) {
            if (event.isCanceled()) selectedByWorldInput = HologramIsoSite.get(); // owned failure cleanup, too
            if (event.isCanceled() && HologramClient.shiftHeld())
                action.ray = HologramFieldFixtures.rayOn(mc, action.second);
        } else action.mouseReleased = true;
    }

    /** A drained keyboard queue alone would not prove that ordinary Esc reached the vanilla menu hook. */
    void observeWorldMenu(GuiOpenEvent event) {
        var action = worldAction;
        if (action != null && action.gesture == WorldGesture.SITE_ESCAPE
            && action.result == null
            && action.dispatchTick != 0
            && action.dispatchTick == clientTick
            && event.gui instanceof GuiIngameMenu
            && Keyboard.getEventKey() == Keyboard.KEY_ESCAPE
            && Keyboard.getEventKeyState()
            && Keyboard.getEventNanoseconds() == action.pressNs) action.pauseCancelled |= event.isCanceled();
    }

    /** A main ISO toggle must be consumed before Forge/FML can forward it to other bindings. */
    void observeWorldKey() {
        var action = worldAction;
        if (action == null || !action.toFieldFromIso()
            || action.result != null
            || action.dispatchTick == 0
            || action.dispatchTick != clientTick
            || Keyboard.getEventKey() != action.key) return;
        long eventNs = Keyboard.getEventNanoseconds();
        if (eventNs == action.pressNs || eventNs == action.releaseNs) action.leakedIsoKey = true;
    }

    void observeWorldInteraction() {
        var action = worldAction;
        if (action != null && action.dispatchTick != 0) action.interactions.incrementAndGet();
    }

    private void finishWorldTick(WorldAction action) throws ReflectiveOperationException {
        require(
            queue.size() == 1 && queue.peek() == action.keyRows[1]
                && Keyboard.getEventKey() == action.key
                && !Keyboard.getEventKeyState()
                && Keyboard.getEventNanoseconds() == action.releaseNs
                && action.keyBinding.idle(),
            "Vanilla did not drain the matching world key press and release");
        if (action.usesController()) {
            require(
                action.ray != null && action.mouseReleased
                    && (int) mouseCount.invoke(mouseQueue) == 0
                    && (int) mouseCurrent.invoke(mouseQueue) == action.mousePositions[1]
                    && action.useBinding.idle(),
                "Missing canceled native Shift+right press, matching release or requested controller ray");
        } else if (action.toFieldFromIso()) {
            require(
                action.fieldIntent && !action.leakedIsoKey && HologramKeyBindings.modifiers() == 2,
                "Core did not latch the distinct ISO Shift+V route, or leaked it to vanilla/FML");
        } else require(action.pauseCancelled, "Ordinary Esc did not reach the canceled vanilla pause menu");
        require(
            action.interactions.get() == 0 && mc.thePlayer.getHeldItem() == action.tool
                && mc.thePlayer.inventory.currentItem == action.slot,
            "Native input leaked a world interaction or tool");
        restoreWorld(action);
        require(
            HologramKeyBindings.modifiers() == 0 && !Mouse.isButtonDown(RIGHT_BUTTON),
            "Native world gesture leaked a held input");
        var proof = new JsonObject();
        proof.addProperty("route", "vanilla-tick");
        proof.addProperty("requestedNs", action.requestedNs);
        proof.addProperty("drainedNs", System.nanoTime());
        proof.addProperty("requestedTick", action.requestedTick);
        proof.addProperty("drainedTick", action.dispatchTick);
        proof.addProperty("key", action.key);
        proof.addProperty("keyPressNs", action.pressNs);
        proof.addProperty("keyReleaseNs", action.releaseNs);
        proof.addProperty("released", true);
        proof.addProperty("originalTool", true);
        proof.addProperty("gameFocusBefore", true);
        proof.addProperty("selectedSlot", action.slot);
        proof.addProperty("worldInteractions", action.interactions.get());
        if (action.usesController()) {
            proof.addProperty("button", RIGHT_BUTTON);
            proof.addProperty("shiftAtPress", true);
            proof.addProperty("pressCancelled", true);
            proof.addProperty("mouseReleased", action.mouseReleased);
            proof.add("ray", action.ray);
        } else if (action.toFieldFromIso()) {
            proof.addProperty("exclusiveCore", !action.leakedIsoKey);
            proof.addProperty("fieldIntent", action.fieldIntent);
            proof.addProperty("shift", true);
        } else proof.addProperty("pauseCancelled", action.pauseCancelled);
        action.result = proof;
    }

    void checkWorldFailure() {
        if (worldFailure != null) throw new IllegalStateException("5D native world input failed", worldFailure);
    }

    JsonObject takeWorldResult() {
        checkWorldFailure();
        var action = worldAction;
        if (action == null || action.result == null) return null;
        require(action.interactions.get() == 0, "A delayed interaction escaped the native world gesture");
        worldAction = null;
        return action.result;
    }

    HologramIsoSite selectedByWorldInput() {
        return selectedByWorldInput;
    }

    private long[] mouseEventTimes() throws ReflectiveOperationException {
        return (long[]) field(mouse, "nanoTimeEvents").get(null);
    }

    /** On abort neutralize only our still-unread edges, never clear another source's queue. */
    private void discardWorldEdges(WorldAction action) throws ReflectiveOperationException {
        Object currentKey = queue.peek();
        for (Object edge : action.keyRows) if (edge != null && edge != currentKey) queue.remove(edge);
        int count = (int) mouseCount.invoke(mouseQueue);
        if (count == 0 || action.mousePositions[0] < 0) return;
        int currentMouse = (int) mouseCurrent.invoke(mouseQueue);
        long[] times = mouseEventTimes();
        int[] buttons = (int[]) field(mouse, "buttonEvents").get(null);
        boolean[] states = (boolean[]) field(mouse, "buttonEventStates").get(null);
        for (int i = 0; i < action.mousePositions.length; i++) {
            int index = action.mousePositions[i];
            if (index < 0) continue;
            int distance = Math.floorMod(index - currentMouse, times.length);
            if (distance > 0 && distance <= count
                && times[index] == action.mouseTimes[i]
                && buttons[index] == RIGHT_BUTTON
                && states[index] == (i == 0)) {
                buttons[index] = -1;
                states[index] = false;
            }
        }
    }

    private void restoreWorld(WorldAction action) throws ReflectiveOperationException {
        try {
            discardWorldEdges(action);
        } finally {
            try {
                if (action.shift != null) {
                    var shift = action.shift;
                    action.shift = null;
                    shift.close();
                }
            } finally {
                try {
                    if (action.keyBinding != null) {
                        action.keyBinding.restore(action.key);
                        action.keyBinding = null;
                    }
                } finally {
                    if (action.useBinding != null) {
                        action.useBinding.restore(RIGHT_BUTTON - 100);
                        action.useBinding = null;
                    }
                }
            }
        }
    }

    /** Observe vanilla's actual player input on different ticks, rather than setting a KeyBinding to obtain a pass. */
    private static final class MoveKey {

        final int code, index, startTick;
        final java.nio.ByteBuffer physical;
        final BindingState binding;
        final JsonObject proof = new JsonObject();
        final long startNs = System.nanoTime();
        Object down, up;
        int pressedTick = -1;
        long edgeNs;

        MoveKey(int code, int index, java.nio.ByteBuffer physical, int tick) throws IllegalAccessException {
            this.code = code;
            this.index = index;
            this.physical = physical;
            this.startTick = tick;
            this.binding = new BindingState(code);
        }
    }

    private void moveEdge(MoveKey m, boolean pressed) throws ReflectiveOperationException {
        m.physical.put(m.index, (byte) (pressed ? 1 : 0));
        require(Keyboard.isKeyDown(m.code) == pressed, "Physical movement binding did not change");
        m.edgeNs = System.nanoTime();
        Object edge = row.newInstance(m.code, m.code, 0, pressed ? press : release, m.edgeNs);
        if (pressed) m.down = edge;
        else m.up = edge;
        queueKey.invoke(null, edge);
    }

    JsonObject movement(String direction, int code, int x, int y) throws Exception {
        checkOwner();
        var actor = mc.thePlayer;
        require(mc.currentScreen != null && worldAction == null && mask == null, "Movement outside an isolated panel");
        if (movement == null) {
            require(
                code > 0 && queue.size() == 1
                    && !Keyboard.isKeyDown(code)
                    && actor.movementInput.moveForward == 0
                    && actor.movementInput.moveStrafe == 0
                    && !actor.movementInput.jump
                    && !actor.movementInput.sneak,
                "Expected idle physical and player movement inputs");
            position(mc.currentScreen, x, y);
            var physical = (java.nio.ByteBuffer) shim.getField("sdlKeyPressedArray")
                .get(null);
            int i = (int) Class.forName("org.lwjglx.input.KeyCodes")
                .getMethod("lwjglToSdlScancode", int.class)
                .invoke(null, code);
            require(
                i > 0 && i < physical.limit() && physical.get(i) == 0 && !physical.isReadOnly(),
                "Unexpected movement binding/scancode");
            movement = new MoveKey(code, i, physical, actor.ticksExisted);
            movement.proof.addProperty("name", direction);
            movement.proof.addProperty("key", code);
            movement.proof.addProperty("x", x);
            movement.proof.addProperty("y", y);
            movement.proof.addProperty("startTick", movement.startTick);
            movement.proof.addProperty("startY", actor.posY);
            movement.proof.addProperty("startX", actor.posX);
            movement.proof.addProperty("startZ", actor.posZ);
            moveEdge(movement, true);
            movement.proof.addProperty("pressNs", movement.edgeNs);
            return null;
        }
        MoveKey m = movement;
        if (m.code != code || System.nanoTime() - m.startNs >= 3_000_000_000L) {
            throw new IllegalStateException(
                "Field input timeout " + direction
                    + " key="
                    + code
                    + " down="
                    + Keyboard.isKeyDown(code)
                    + " tick="
                    + actor.ticksExisted
                    + "/"
                    + m.pressedTick
                    + " released="
                    + (m.up != null)
                    + " queue="
                    + queue.size()
                    + " observed="
                    + (Keyboard.getEventNanoseconds() == m.edgeNs)
                    + " jump="
                    + actor.movementInput.jump
                    + " sneak="
                    + actor.movementInput.sneak);
        }
        // SDL can append a modifier event after our Shift edge in the same tick.
        // Wait for the queue to drain, then check the held key and vanilla player input together.
        if (queue.size() != 1) return null;
        float f = actor.movementInput.moveForward, s = actor.movementInput.moveStrafe;
        boolean jump = actor.movementInput.jump, sneak = actor.movementInput.sneak;
        if (m.up == null) {
            if (actor.ticksExisted <= m.startTick || (f == 0 && s == 0 && !jump && !sneak)) return null;
            boolean expected = switch (direction) {
                case "forward" -> f > 0 && s == 0;
                case "back" -> f < 0 && s == 0;
                case "left" -> s > 0 && f == 0;
                case "right" -> s < 0 && f == 0;
                case "jump" -> jump && !sneak && f == 0 && s == 0;
                case "sneak" -> sneak && !jump && f == 0 && s == 0;
                default -> false;
            };
            require(expected && Keyboard.isKeyDown(code), "Incorrect native player movement for " + direction);
            if (m.pressedTick < 0) m.pressedTick = actor.ticksExisted;
            // Hold across actual ticks and at least one video sampling interval.
            if (actor.ticksExisted - m.pressedTick < 3) return null;
            m.proof.addProperty("heldTick", actor.ticksExisted);
            m.proof.addProperty("heldY", actor.posY);
            m.proof.addProperty("heldX", actor.posX);
            m.proof.addProperty("heldZ", actor.posZ);
            m.proof.addProperty("jump", jump);
            m.proof.addProperty("sneak", sneak);
            m.proof.addProperty("downTick", m.pressedTick);
            m.proof.addProperty("forward", f);
            m.proof.addProperty("strafe", s);
            moveEdge(m, false);
            m.proof.addProperty("releaseNs", m.edgeNs);
            return null;
        }
        if (actor.ticksExisted <= m.proof.get("heldTick")
            .getAsInt() || f != 0 || s != 0 || jump || sneak || Keyboard.isKeyDown(code)) return null;
        m.proof.addProperty("releasedJump", jump);
        m.proof.addProperty("releasedSneak", sneak);
        m.proof.addProperty("upTick", actor.ticksExisted);
        m.proof.addProperty("releasedForward", f);
        m.proof.addProperty("releasedStrafe", s);
        restoreMovement();
        return m.proof;
    }

    private void restoreMovement() throws ReflectiveOperationException {
        MoveKey m = movement;
        if (m == null) return;
        try {
            for (Object edge : new Object[] { m.down, m.up })
                if (edge != null && edge != queue.peek()) queue.remove(edge);
        } finally {
            m.physical.put(m.index, (byte) 0);
            m.binding.restore(m.code);
            movement = null;
        }
    }

    /** Negative actions go through the next actual Minecraft tick rather than forced GUI-only dispatch. */
    void queueMask(int x, int y, String action) throws Exception {
        checkOwner();
        require(
            mc.currentScreen != null && queue.size() == 1
                && mask == null
                && worldAction == null
                && (int) mouseCount.invoke(mouseQueue) == 0,
            "Masking challenge requires a foreground screen and idle event queues");
        mask = action;
        position(mc.currentScreen, x, y);
        if ("slot".equals(action)) {
            int slot = (mc.thePlayer.inventory.currentItem + 1) % 9;
            int key = mc.gameSettings.keyBindsHotbar[slot].getKeyCode();
            require(key > 0 && !Keyboard.isKeyDown(key), "No available distinct keyboard hotbar binding");
            queueKey.invoke(null, row.newInstance(key, key, 0, press, System.nanoTime()));
            targetKeyNs = System.nanoTime();
            queueKey.invoke(null, row.newInstance(key, key, 0, release, targetKeyNs));
            require(queue.size() == 3, "Native keyboard queue did not accept the two edges");
        } else {
            if ("wheel".equals(action)) {
                oldWheelTotal = wheelTotals.getDouble(null);
                oldWheelFraction = wheelFraction.getDouble(null);
                oldWheelAccum = wheelAccum.getInt(null);
                savedWheel = true;
                mouseWheel.invoke(null, 1D);
            } else if ("attack".equals(action) || "use".equals(action)) {
                int button = "attack".equals(action) ? 0 : 1;
                mouseButton.invoke(null, button, true);
                mouseButton.invoke(null, button, false);
            } else throw new IllegalArgumentException("Unknown mask challenge " + action);
            int expected = "wheel".equals(action) ? 1 : 2;
            require((int) mouseCount.invoke(mouseQueue) == expected, "Native mouse queue did not accept " + action);
            targetMouseRead = (int) lastWritten.invoke(mouseQueue);
        }
    }

    boolean maskDelivered(String action) throws ReflectiveOperationException {
        checkOwner();
        require(action.equals(mask), "Wrong masking challenge");
        boolean delivered = "slot".equals(action) ? queue.size() == 1 && Keyboard.getEventNanoseconds() == targetKeyNs
            : (int) mouseCount.invoke(mouseQueue) == 0 && (int) mouseCurrent.invoke(mouseQueue) == targetMouseRead;
        if (delivered) {
            restoreWheel();
            mask = null;
        }
        return delivered;
    }

    private void restoreWheel() throws IllegalAccessException {
        if (!savedWheel) return;
        wheelTotals.setDouble(null, oldWheelTotal);
        wheelFraction.setDouble(null, oldWheelFraction);
        wheelAccum.setInt(null, oldWheelAccum);
        savedWheel = false;
    }

    @Override
    public void close() throws ReflectiveOperationException {
        if (closed) return;
        require(owner == Thread.currentThread(), "Cross-thread input recovery");
        try {
            try {
                var action = worldAction;
                worldAction = null;
                if (action != null) restoreWorld(action);
            } finally {
                try {
                    try {
                        restoreMovement();
                    } finally {
                        restoreWheel();
                    }
                } finally {
                    pointer.close();
                }
            }
        } finally {
            if (mc.theWorld == world && mc.thePlayer == player) mc.inGameHasFocus = oldFocus;
            evidence.addProperty("privateFocusReturns", privateFocusReturns);
            evidence.addProperty(
                "restoredOriginalGameFocus",
                mc.theWorld == world && mc.thePlayer == player && mc.inGameHasFocus == oldFocus);
            closed = true;
            if (active == this) active = null;
        }
    }
}
