// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.ByteBuffer;

import net.minecraft.nbt.NBTTagCompound;

import org.lwjgl.input.Keyboard;

/** Changes the keyboard state read by native input handlers and restores the original byte when closed. */
final class HologramTestLabKey implements AutoCloseable {

    enum Key {

        CONTROL(Keyboard.KEY_LCONTROL, "LCONTROL", "LCTRL"),
        ALT(Keyboard.KEY_LMENU, "LMENU", "LALT"),
        ROTATE(Keyboard.KEY_R, "R", "R"),
        UP(Keyboard.KEY_UP, "UP", "UP"),
        DOWN(Keyboard.KEY_DOWN, "DOWN", "DOWN"),
        LEFT(Keyboard.KEY_LEFT, "LEFT", "LEFT"),
        RIGHT(Keyboard.KEY_RIGHT, "RIGHT", "RIGHT");

        final int code;
        final String lwjgl, sdl;

        Key(int code, String lwjgl, String sdl) {
            this.code = code;
            this.lwjgl = lwjgl;
            this.sdl = sdl;
        }
    }

    private final Key key;
    private final ByteBuffer keys;
    private final int index;
    private final byte previous;
    final NBTTagCompound witness = new NBTTagCompound();

    static HologramTestLabKey bind(Key key) throws ReflectiveOperationException {
        Field field;
        int index = key.code;
        String mapping = "LWJGL2 key code";
        try {
            field = Keyboard.class.getDeclaredField("keyDownBuffer");
        } catch (NoSuchFieldException modernDelegate) {
            ClassLoader loader = Keyboard.class.getClassLoader();
            Class<?> shim = Class.forName("org.lwjglx.input.Keyboard", false, loader);
            require(
                shim.getField("KEY_" + key.lwjgl)
                    .getInt(null) == key.code,
                "Mismatched LWJGL key " + key);
            field = shim.getField("sdlKeyPressedArray");
            var translate = Class.forName("org.lwjglx.input.KeyCodes", false, loader)
                .getMethod("lwjglToSdlScancode", int.class);
            require(
                Modifier.isStatic(translate.getModifiers()) && translate.getReturnType() == int.class,
                "Unexpected SDL key mapping");
            index = (Integer) translate.invoke(null, key.code);
            int expected = Class.forName("org.lwjgl.sdl.SDLScancode", false, loader)
                .getField("SDL_SCANCODE_" + key.sdl)
                .getInt(null);
            require(index == expected, "Unexpected SDL scancode for " + key);
            mapping = "org.lwjglx.input.KeyCodes.lwjglToSdlScancode";
        }
        require(
            Modifier.isStatic(field.getModifiers()) && field.getType() == ByteBuffer.class,
            "Native keyboard state must be a static ByteBuffer");
        field.setAccessible(true);
        ByteBuffer keys = (ByteBuffer) field.get(null);
        require(
            keys != null && !keys.isReadOnly() && index > 0 && index < keys.limit(),
            "Native keyboard has no writable state for " + key);
        return new HologramTestLabKey(key, keys, index, field, mapping);
    }

    private HologramTestLabKey(Key key, ByteBuffer keys, int index, Field field, String mapping) {
        this.key = key;
        this.keys = keys;
        this.index = index;
        previous = keys.get(index);
        verify(previous != 0);
        witness.setString(
            "stateField",
            field.getDeclaringClass()
                .getName() + "."
                + field.getName());
        witness.setString("indexMapping", mapping);
        witness.setInteger("stateIndex", index);
        witness.setInteger("bufferLimit", keys.limit());
        if (key == Key.CONTROL) witness.setBoolean("controlBefore", previous != 0);
    }

    void set(boolean pressed) {
        keys.put(index, (byte) (pressed ? 1 : 0));
        verify(pressed);
        if (key == Key.CONTROL) witness.setBoolean(pressed ? "nativeControlPressed" : "nativeControlReleased", true);
    }

    @Override
    public void close() {
        keys.put(index, previous);
        verify(previous != 0);
        if (key == Key.CONTROL) witness.setBoolean("nativeControlRestored", true);
    }

    private void verify(boolean pressed) {
        require(Keyboard.isKeyDown(key.code) == pressed, "Native Keyboard did not observe " + key + "=" + pressed);
    }

    private static void require(boolean value, String message) {
        if (!value) throw new IllegalStateException(message);
    }
}
