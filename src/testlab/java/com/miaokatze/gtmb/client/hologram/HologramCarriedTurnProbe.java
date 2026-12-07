// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.nio.file.Path;
import java.util.Arrays;

import net.minecraft.client.Minecraft;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.common.util.ForgeDirection;

import com.google.gson.JsonObject;
import com.miaokatze.gtmb.hologram.HologramPreviewPose;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

/** Holds R across the production client tick. Waits for the turned world frame before photographing the front. */
public final class HologramCarriedTurnProbe {

    private static Thread inputOwner;
    private final Minecraft mc;
    private final JsonObject receipt;
    private final Path output;
    private HologramTestLabKey key;
    private HologramPreviewPose expected;
    private int beat = -1, turns;
    private long lastFrame;
    private boolean done;

    HologramCarriedTurnProbe(Minecraft mc, JsonObject receipt, Path output) {
        this.mc = mc;
        this.receipt = receipt;
        this.output = output;
    }

    static boolean samplingInput() {
        return inputOwner == Thread.currentThread();
    }

    boolean advance(HologramLocalPlacement local, MiaoVisonLiteRenderer.WorldRenderWitness drawn, int[] anchor) {
        if (done) return true;
        if (expected == null) {
            expected = local.previewPose();
            require(expected.recipe().length == 0, "Second quick preview already rotated");
            FMLCommonHandler.instance()
                .bus()
                .register(this);
        } else {
            if (beat >= 0 || drawn.generation <= lastFrame) return false;
            require(
                Arrays.equals(
                    expected.recipe(),
                    local.previewPose()
                        .recipe()),
                "R did not turn the locked preview");
            require(renderedPose() == local.previewPose(), "The world renderer did not submit the new R orientation");
            if (turns == 1 || turns == 4) {
                var pivot = local.pivot();
                var cell = drawn.state.regions.at(pivot[0], pivot[1], pivot[2]);
                require(cell != null && cell.anchor, "Missing locked controller face");
                var front = ForgeDirection.getOrientation(cell.targetFacing);
                int[] facing = local.previewPose()
                    .apply(front.offsetX, front.offsetY, front.offsetZ);
                if (turns == 1) {
                    require(
                        Arrays.equals(facing, new int[] { 1, 0, 0 }) && mc.thePlayer.posX > anchor[0] + 3,
                        "East-facing rotated controller is not facing the camera");
                    receipt.addProperty("quickRotatedFacing", ForgeDirection.EAST.ordinal());
                    receipt.addProperty("quickRotatedScreenshot", "screenshots/carried-second-rotated-front.png");
                    ScreenShotHelper.saveScreenshot(
                        output.toFile(),
                        "carried-second-rotated-front.png",
                        mc.displayWidth,
                        mc.displayHeight,
                        mc.getFramebuffer());
                } else {
                    require(
                        local.previewPose()
                            .recipe().length == 0 && front == ForgeDirection.NORTH,
                        "Four R presses did not restore the original placement");
                    receipt.addProperty("quickNativeRPresses", turns);
                    receipt.addProperty("quickRestoredFacing", front.ordinal());
                    FMLCommonHandler.instance()
                        .bus()
                        .unregister(this);
                    done = true;
                    return true;
                }
            }
        }
        expected = expected.turn(false);
        beat = 0;
        return false;
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void begin(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || beat < 0) return;
        try {
            key = HologramTestLabKey.bind(HologramTestLabKey.Key.ROTATE);
            inputOwner = Thread.currentThread();
            key.set(beat == 1);
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot bind native R input", failure);
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void end(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || key == null) return;
        try {
            key.close();
        } finally {
            key = null;
            inputOwner = null;
        }
        if (++beat != 3) return;
        turns++;
        beat = -1;
        var drawn = MiaoVisonLiteRenderer.lastWorldRenderWitness();
        lastFrame = drawn == null ? -1 : drawn.generation;
    }

    private static HologramPreviewPose renderedPose() {
        try {
            var world = MiaoVisonLiteRenderer.class.getDeclaredField("nativeWorldMesh");
            world.setAccessible(true);
            var transform = (MiaoVisonLiteRenderer.WorldTransform) HologramTestLabUiDiagnostics
                .readDiagnosticField(world.get(null), "transform");
            return transform.pose;
        } catch (ReflectiveOperationException failure) {
            throw new IllegalStateException("Cannot read the submitted world transform", failure);
        }
    }

    private static void require(boolean value, String message) {
        if (!value) throw new IllegalStateException(message);
    }
}
