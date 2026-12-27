// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import net.minecraft.client.Minecraft;

import com.google.gson.JsonObject;
import com.miaokatze.miaokatzecore.client.camera.CameraFrame;
import com.miaokatze.miaokatzecore.client.camera.WorldCameraHooks;

/** Continue with the two actual EBF hatches from the batch readback. Only the anchor is seeded. */
final class HologramIsoWorldEditProbe implements AutoCloseable {

    private final HologramLocalPlacement local = HologramLocalPlacement.INSTANCE;
    private final HologramIsometricCamera camera = HologramIsometricCamera.INSTANCE;
    private final HologramIsoStructure panel = HologramIsoStructure.INSTANCE;
    private final JsonObject log = new JsonObject();
    private final Minecraft mc = Minecraft.getMinecraft();
    private HologramIsoPointer pointer;
    private HologramPlacementQueue.Spot spot;
    private HologramState source;
    private int step, turns, oldFacing, newFacing;
    private HologramState.Cell hatch;
    private long start = System.nanoTime();
    private boolean focused;

    HologramIsoWorldEditProbe(JsonObject editor, HologramScreen screen) {
        editor.add("worldEdit", log);
        require(screen.prepareCarriedPlacement(), "Cannot prepare reopened EBF");
    }

    private Object read(String name) throws ReflectiveOperationException {
        var field = panel.getClass()
            .getDeclaredField(name);
        field.setAccessible(true);
        return field.get(panel);
    }

    private void click() throws Exception {
        pointer.event(0, true, 0);
        require(WorldCameraHooks.pointerCaptured(), "World editor missed press " + step);
        pointer.event(0, false, 0);
        require(!WorldCameraHooks.pointerCaptured(), "World editor retained press " + step);
    }

    private boolean aimAtHatch(CameraFrame frame, HologramIsoDeclaration.Plan plan) throws Exception {
        int[] pivot = local.pivot(), at = local.anchor();
        for (var cell : plan.state.cells) {
            if (!HologramLocalControllerEdits.isNativeHatch(cell.targetStack) || cell.dy != 0 || cell.dz != 2) continue;
            // On a second visit the order of the two EBF hatches can change after rebuilding the plan.
            if (hatch != null && (cell.dx != hatch.dx || cell.dy != hatch.dy || cell.dz != hatch.dz)) continue;
            var delta = local.previewPose()
                .apply(cell.dx - pivot[0], cell.dy - pivot[1], cell.dz - pivot[2]);
            var projected = frame.project(at[0] + delta[0] + .5, at[1] + delta[1] + .5, at[2] + delta[2] + .5);
            int x = (int) ((1 + projected.ndcX()) * frame.scaledWidth() / 2);
            int y = (int) ((1 - projected.ndcY()) * frame.scaledHeight() / 2);
            var ray = WorldCameraHooks.pixelRayInterval(
                HologramIsometricCamera.OWNER,
                mc.theWorld,
                (int) ((x + .5) * frame.displayWidth() / frame.scaledWidth()),
                frame.displayHeight() - 1 - (int) ((y + .5) * frame.displayHeight() / frame.scaledHeight()));
            var hit = HologramAdjustPick.pick(local.display(), at, local.previewPose(), ray, frame.displayedSlice());
            if (hit == null || hit.x != cell.dx || hit.y != cell.dy || hit.z != cell.dz) continue;
            pointer.gui(frame, x, y);
            click();
            boolean revisit = hatch != null;
            hatch = (HologramState.Cell) read("cell");
            require(
                hatch != null && hatch.dx == hit.x && hatch.dy == hit.y && hatch.dz == hit.z,
                "Picked wrong EBF hatch " + hit.x + "/" + hit.y + "/" + hit.z + " " + read("message"));
            if (revisit) return true;
            oldFacing = (int) read("facing");
            log.addProperty("oldFacing", oldFacing);
            log.addProperty("offset", hatch.dx + "/" + hatch.dy + "/" + hatch.dz);
            return true;
        }
        return false;
    }

    String advance() throws Exception {
        long age = (System.nanoTime() - start) / 1000000;
        if (age > 12000) throw new IllegalStateException("EBF ISO edit stalled at " + step + " " + read("message"));
        if (age < 750) return null;
        if (step == 0) {
            if (mc.currentScreen != null || !local.activeHeld()) return null;
            focused = mc.inGameHasFocus;
            HologramIsoProjectionProbe.editFocus(true);
            pointer = new HologramIsoPointer(log);
            local.lock(new int[] { 160, 7, 176 });
            spot = local.spot();
            source = local.display();
            camera.open();
            return next("worldEdit");
        }
        var frame = camera.navigationFrame();
        if (frame == null || !frame.pickReady() || !HologramDock.INSTANCE.visible()) return null;
        require(spot.equals(local.spot()) && !local.submitting(), "ISO structure edit moved or submitted the EBF");
        if (step == 1) {
            camera.controls()
                .zoom(2.2);
            pointer.dockPoint(frame, HologramDockFace.Action.STRUCTURE);
            click();
            return next(null);
        }
        require(panel.active(), "Closed EBF world editor " + step + " " + read("message"));
        var plan = (HologramIsoDeclaration.Plan) read("plan");
        if (plan == null || plan.state == null) return null;
        var palette = HologramChoicePanel.INSTANCE;
        if (step == 2) {
            if (!aimAtHatch(frame, plan)) {
                require(++turns < 4, "EBF hatch not visible from any corner");
                camera.controls()
                    .rotate(90, 0);
                start = System.nanoTime();
                return null;
            }
            return next(null);
        }
        if (step == 3) {
            require(palette.contains(palette.centerX(), palette.facingY()), "EBF facing control hidden by dock");
            pointer.gui(frame, palette.centerX(), palette.facingY());
            click();
            newFacing = (int) read("facing");
            require(newFacing >= 0 && newFacing != oldFacing, "No legal change to EBF facing");
            return next("world-selected");
        }
        if (step == 4) {
            if (local.display() == source) return null;
            return next("world-facing");
        }
        if (step == 5) {
            if (local.display() == source) return null;
            var result = plan.at(hatch.dx, hatch.dy, hatch.dz);
            require(
                result != null && result.targetFacing == newFacing
                    && HologramLocalControllerEdits.matchesCandidate(hatch.targetStack, result.targetStack),
                "World edit did not replay");
            log.addProperty("newFacing", newFacing);
            log.addProperty("replayedInPlace", true);
            return next("world-updated");
        }
        return "worldDone";
    }

    private String next(String shot) {
        System.out.println("GTMB_ISO world edit " + step + " " + shot);
        step++;
        start = System.nanoTime();
        return shot;
    }

    @Override
    public void close() throws Exception {
        if (!HologramIsoProjectionProbe.rendering()) return;
        try {
            panel.finish();
            camera.close();
            local.clear();
            if (pointer != null) pointer.close();
        } finally {
            HologramIsoProjectionProbe.editFocus(false);
            mc.inGameHasFocus = focused;
        }
    }
}
