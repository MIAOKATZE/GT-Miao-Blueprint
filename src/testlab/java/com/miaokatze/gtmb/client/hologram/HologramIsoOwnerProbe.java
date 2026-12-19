// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;

import org.lwjgl.input.Keyboard;

import com.google.gson.JsonObject;
import com.miaokatze.miaokatzecore.api.camera.CameraPose;
import com.miaokatze.miaokatzecore.api.camera.OrthographicProjection;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;
import com.miaokatze.miaokatzecore.client.camera.WorldCameras;

import cpw.mods.fml.relauncher.ReflectionHelper;

/** Exercise Core's live binding lookup with test sources. No downstream mod or OS keyboard is involved. */
final class HologramIsoOwnerProbe implements AutoCloseable {

    private enum Owner {

        ENGINEERING("gtswn:engineering", Keyboard.KEY_F12, Keyboard.KEY_J, 20),
        BATTLEFIELD("gtmd:battlefield", Keyboard.KEY_N, Keyboard.KEY_K, 70);

        final String id;
        final int original, rebound, priority;

        Owner(String id, int original, int rebound, int priority) {
            this.id = id;
            this.original = original;
            this.rebound = rebound;
            this.priority = priority;
        }
    }

    private static final WorldCameras.Source SOURCE = (partial, width, height) -> {
        var player = Minecraft.getMinecraft().thePlayer;
        var pose = new CameraPose(player.posX, player.posY, player.posZ, 315, 35);
        return new WorldCameras.View(pose, OrthographicProjection.scaled(width, height, 8, 256), true);
    };

    private enum Stage {
        START,
        DIRECT,
        ENTER,
        EXIT
    }

    private Stage stage = Stage.START;
    private WorldCameras.Lease lease;
    private int index;
    private boolean sawFlight;

    boolean advance(JsonObject receipt) throws Exception {
        var owner = Owner.values()[index];
        var frame = WorldCameraHooks.frame();
        if (stage == Stage.START) {
            silent(owner, owner.original, true, false);
            silent(owner, owner.rebound, false, false);
            silent(owner, owner.rebound, true, true);
            event(owner, owner.original, owner.original, true, false, () -> open(owner));
            require(WorldCameraHooks.transitioning(owner.id), "No transition on default key " + owner.id);
            var old = lease;
            lease = WorldCameras
                .tryAcquire("gtmb:preempt", Minecraft.getMinecraft().theWorld, owner.priority + 1, SOURCE, null);
            require(
                lease != null && !old.active() && !WorldCameraHooks.transitioning(owner.id),
                "Stale flight after preemption");
            close();
            open(owner);
            require(!WorldCameraHooks.transitioning(owner.id), "Programmatic activation animated");
            stage = Stage.DIRECT;
            return false;
        }
        if (stage == Stage.DIRECT) {
            if (frame == null || !frame.pickReady()) return false;
            close();
            require(!WorldCameraHooks.transitioning(owner.id), "Programmatic release animated");
            event(owner, owner.rebound, owner.rebound, true, false, () -> open(owner));
            require(WorldCameraHooks.transitioning(owner.id), "Remapped key ignored " + owner.id);
            sawFlight = false;
            stage = Stage.ENTER;
            return false;
        }
        if (stage == Stage.ENTER) {
            if (WorldCameraHooks.transitioning(owner.id)) {
                if (frame != null) {
                    require(!frame.pickReady() && owner.id.equals(frame.ownerId()), "Key entry accepted picking");
                    sawFlight = true;
                }
                return false;
            }
            if (frame == null || !frame.pickReady()) return false;
            require(sawFlight && lease.active(), "No in-flight frame " + owner.id);
            event(owner, owner.rebound, owner.rebound, true, false, this::close);
            require(
                WorldCameraHooks.transitioning(owner.id) && !WorldCameras.ownedBy(owner.id)
                    && WorldCameraHooks.frame() == null,
                "Keyboard return kept ownership " + owner.id);
            stage = Stage.EXIT;
            return false;
        }
        if (WorldCameraHooks.transitioning(owner.id)) return false;
        require(frame == null && !WorldCameraHooks.orthographicActive(), "Return did not complete " + owner.id);
        receipt.addProperty("syntheticBinding." + owner.id, true);
        System.out.println("GTMB_ISO synthetic binding PASS " + owner.id);
        stage = Stage.START;
        return ++index == Owner.values().length;
    }

    private void silent(Owner owner, int code, boolean pressed, boolean repeat) throws Exception {
        event(owner, owner.rebound, code, pressed, repeat, () -> open(owner));
        require(!WorldCameraHooks.transitioning(owner.id), "Unrelated key activated a flight " + owner.id);
        close();
    }

    private void open(Owner owner) {
        lease = WorldCameras.tryActivate(owner.id, Minecraft.getMinecraft().theWorld, owner.priority, SOURCE, null);
        require(lease != null && lease.active(), "Test source rejected " + owner.id);
    }

    // Reuse one existing binding within synchronous dispatch. A new KeyBinding would register globally.
    private static void event(Owner owner, int bindingCode, int code, boolean pressed, boolean repeat, Runnable change)
        throws Exception {
        var settings = Minecraft.getMinecraft().gameSettings;
        var bindings = settings.keyBindings;
        var binding = settings.keyBindInventory;
        var field = ReflectionHelper.findField(KeyBinding.class, "keyDescription", "field_74515_c");
        String saved = binding.getKeyDescription();
        int savedCode = binding.getKeyCode();
        try {
            field.set(binding, "key." + owner.id.replace(':', '.'));
            binding.setKeyCode(bindingCode);
            settings.keyBindings = new KeyBinding[] { binding };
            WorldCameraHooks.beginKeyEvent(code, pressed, repeat);
            try {
                change.run();
            } finally {
                WorldCameraHooks.endKeyEvent();
            }
        } finally {
            settings.keyBindings = bindings;
            binding.setKeyCode(savedCode);
            field.set(binding, saved);
        }
    }

    @Override
    public void close() {
        if (lease != null) lease.close();
        lease = null;
    }
}
