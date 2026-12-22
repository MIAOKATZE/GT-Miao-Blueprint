// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import net.minecraft.client.Minecraft;

import org.lwjgl.input.Mouse;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.client.hologram.HologramDockFace.Action;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;

/** Substitute only the current LWJGL3ify event in the private client. Never enqueue input or move the OS cursor. */
public final class HologramIsoPointer implements AutoCloseable {

    private final Class<?> shim = Class.forName("org.lwjglx.input.Mouse", false, Mouse.class.getClassLoader());
    private final Field x = field("x"), y = field("y"), latestX = field("latestX"), latestY = field("latestY"),
        flags = field("sdlMouseButtonFlags");
    private final int originalX = x.getInt(null), originalY = y.getInt(null), oldLatestX = latestX.getInt(null),
        oldLatestY = latestY.getInt(null), oldButtons = flags.getInt(null);
    private final Object queue = field("queue").get(null);
    private final Method current = queue.getClass()
        .getDeclaredMethod("getCurrentPos");
    private final int[] buttons = (int[]) field("buttonEvents").get(null), xs = (int[]) field("xEvents").get(null),
        ys = (int[]) field("yEvents").get(null), wheel = (int[]) field("wheelEvents").get(null);
    private final boolean[] states = (boolean[]) field("buttonEventStates").get(null);
    private final JsonArray trace;
    private int held = -1;

    HologramIsoPointer(JsonObject receipt) throws ReflectiveOperationException {
        require(
            (HologramIsoProjectionProbe.rendering() || HologramFieldInput.owned()) && oldButtons == 0,
            "Expected idle private pointer");
        current.setAccessible(true);
        trace = receipt == null ? null : new JsonArray();
        if (trace != null) receipt.add("pointer", trace);
    }

    private boolean dragging;

    void hold() throws ReflectiveOperationException {
        event(0, true, 0);
        cpw.mods.fml.common.FMLCommonHandler.instance()
            .bus()
            .register(this);
        dragging = true;
    }

    private void endDrag() {
        if (!dragging) return;
        dragging = false;
        cpw.mods.fml.common.FMLCommonHandler.instance()
            .bus()
            .unregister(this);
    }

    // SDL polls real buttons every frame. Send the held synthetic motion on every game tick too,
    // so the camera sees the same physical button until the recorded release.
    @cpw.mods.fml.common.eventhandler.SubscribeEvent
    public void holdDrag(cpw.mods.fml.common.gameevent.TickEvent.ClientTickEvent event)
        throws ReflectiveOperationException {
        if (dragging && event.phase == cpw.mods.fml.common.gameevent.TickEvent.Phase.END
            && HologramIsoProjectionProbe.inputFocused()) this.event(-1, false, 0);
    }

    private Field field(String name) throws ReflectiveOperationException {
        var field = shim.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    int[] dockPoint(CameraFrame frame, Action action) throws Exception {
        var dock = HologramDock.INSTANCE;
        var face = dock.face();
        require(face.enabled(action), "Unavailable dock action " + action + " in " + face.context);
        int fromX = dock.x() + face.left(action) + face.width(action) / 2;
        int fromY = dock.y() + face.top(action) + face.height(action) / 2;
        gui(frame, fromX, fromY);
        return new int[] { fromX, fromY };
    }

    void gui(CameraFrame frame, double x, double y) throws IllegalAccessException {
        at(
            (int) ((x + .5) * frame.displayWidth() / frame.scaledWidth()),
            frame.displayHeight() - 1 - (int) ((y + .5) * frame.displayHeight() / frame.scaledHeight()));
    }

    void at(int px, int py) throws IllegalAccessException {
        x.setInt(null, px);
        y.setInt(null, py);
        latestX.setInt(null, px);
        latestY.setInt(null, py);
        record(0);
    }

    private void record(int delta) {
        if (trace == null) return;
        var point = new JsonObject();
        point.addProperty("ns", System.nanoTime());
        point.addProperty("x", Mouse.getX());
        point.addProperty("y", Mouse.getY());
        point.addProperty("button", held);
        point.addProperty("wheel", delta);
        trace.add(point);
    }

    void event(int button, boolean down, int delta) throws ReflectiveOperationException {
        if (button == 0 && !down) endDrag();
        post(button, down, delta, false, false);
    }

    /** World clicks first traverse Core; unlike a captured dock event they may rightly reach Forge. */
    void worldButton(boolean down) throws ReflectiveOperationException {
        post(0, down, 0, true, false);
    }

    void eventWithGui(int button, boolean down, int delta) throws ReflectiveOperationException {
        require(Minecraft.getMinecraft().currentScreen != null, "Expected an actual foreground modal");
        post(button, down, delta, false, true);
    }

    private void post(int button, boolean down, int delta, boolean allowForge, boolean gui)
        throws ReflectiveOperationException {
        post(button, down, delta, allowForge, gui, false);
    }

    void deliverToScreen(int button, boolean down, int delta) throws ReflectiveOperationException {
        require(HologramFieldInput.owned(), "No 5D input owner");
        post(button, down, delta, false, true, true);
    }

    private void post(int button, boolean down, int delta, boolean allowForge, boolean gui, boolean deliver)
        throws ReflectiveOperationException {
        require(HologramIsoProjectionProbe.rendering() || HologramFieldInput.owned(), "Lost private pointer owner");
        int i = (int) current.invoke(queue);
        int oldButton = buttons[i], oldWheel = wheel[i], oldX = xs[i], oldY = ys[i];
        boolean oldState = states[i];
        try {
            if (button >= 0) {
                require(button == 0 || button == 1 || button == 2, "Unsupported pointer button");
                held = down ? button : -1;
            }
            // LWJGL3ify refreshes the physical SDL mask every display poll. Supply the held button on
            // each synthetic motion, too, before Core reconciles the drained event queue at tick end.
            flags.setInt(null, held == 0 ? 1 : held == 1 ? 4 : held == 2 ? 2 : 0);
            if (held >= 0) require(Mouse.isButtonDown(held), "Unexpected SDL button mapping");
            xs[i] = Mouse.getX();
            ys[i] = Mouse.getY();
            buttons[i] = button;
            states[i] = down;
            wheel[i] = delta;
            boolean consumed = WorldCameraHooks.rawMouseEvent(Minecraft.getMinecraft());
            if (!consumed && allowForge) {
                net.minecraftforge.client.event.MouseEvent world = new net.minecraftforge.client.event.MouseEvent();
                require(
                    world.button == button && world.buttonstate == down,
                    "Forge event did not match the staged native button");
                consumed = net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(world);
            }
            if (gui) require(
                !consumed && !WorldCameraHooks.pointerCaptured(),
                "Core camera captured a GUI-owned mouse event");
            else require(
                consumed,
                "Unconsumed ISO navigation event button=" + button + " held=" + held + " wheel=" + delta);
            if (deliver) Minecraft.getMinecraft().currentScreen.handleMouseInput();
            if (button >= 0 || delta != 0) record(delta);
        } finally {
            xs[i] = oldX;
            ys[i] = oldY;
            buttons[i] = oldButton;
            states[i] = oldState;
            wheel[i] = oldWheel;
        }
    }

    @Override
    public void close() throws IllegalAccessException {
        endDrag();
        flags.setInt(null, oldButtons);
        x.setInt(null, originalX);
        y.setInt(null, originalY);
        latestX.setInt(null, oldLatestX);
        latestY.setInt(null, oldLatestY);
    }
}
