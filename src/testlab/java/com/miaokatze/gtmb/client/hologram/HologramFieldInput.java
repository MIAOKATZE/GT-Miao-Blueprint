// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Queue;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;

import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.Display;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;

import cpw.mods.fml.common.FMLCommonHandler;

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
    void key(int code, boolean shift) throws Exception {
        checkOwner();
        require(
            code > 0 && !Keyboard.isKeyDown(code)
                && HologramKeyBindings.modifiers() == 0
                && queue.size() == 1
                && mask == null,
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
    }

    private void keyEdge(GuiScreen screen, int code, boolean down) throws Exception {
        Object current = queue.element();
        String[] names = { "key", "keyNonScancode", "codepoint", "state", "nano" };
        Object[] saved = new Object[names.length], value = { code, code, 0, down ? press : release, System.nanoTime() };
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

    void click(int x, int y) throws Exception {
        pointer(x, y, 0, true, 0);
        pointer(x, y, 0, false, 0);
    }

    private void position(GuiScreen screen, int x, int y) throws IllegalAccessException {
        // Ensure the injected pixel maps back to the selected GUI coordinate under vanilla's integer conversion.
        pointer.at(
            (int) Math.ceil(x * (double) mc.displayWidth / screen.width),
            mc.displayHeight - 1 - (int) Math.ceil(y * (double) mc.displayHeight / screen.height));
    }

    /** Negative actions go through the next actual Minecraft tick rather than forced GUI-only dispatch. */
    void queueMask(int x, int y, String action) throws Exception {
        checkOwner();
        require(
            mc.currentScreen != null && queue.size() == 1 && mask == null && (int) mouseCount.invoke(mouseQueue) == 0,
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
    public void close() throws IllegalAccessException {
        if (closed) return;
        require(owner == Thread.currentThread(), "Cross-thread input recovery");
        try {
            try {
                restoreWheel();
            } finally {
                pointer.close();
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
