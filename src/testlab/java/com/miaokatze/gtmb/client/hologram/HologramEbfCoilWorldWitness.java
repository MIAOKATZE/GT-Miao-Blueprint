// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.client.Minecraft;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.common.MinecraftForge;

import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;

import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;

/** Positive coil replacement observes actual world frames with the world projection setting enabled. */
public final class HologramEbfCoilWorldWitness implements AutoCloseable {

    private static final int CLOSED_FRAME_SAMPLE = 4;
    private static volatile boolean holdAfterWrite, reachedAfterWrite;

    private final Minecraft mc;
    private final HologramClientStockNative.Context context;
    private final boolean originalWorldPreview = HologramClient.worldPreview;
    private final long worldCalls = HologramRenderer.worldDrawCalls();
    private HologramScreen workbench;
    private long replacementGuiFrame, replacementRevision = -1;
    private int previewWorldFrames, activeWorldFrames, completedWorldFrames;
    private boolean resumed, samplingCompletion;

    HologramEbfCoilWorldWitness(Minecraft mc) {
        this.mc = mc;
        context = HologramClientStockNative.context(mc);
        if (context == null) throw new IllegalStateException("Coil test requires the real world and connection");
        HologramClient.worldPreview = true;
        MinecraftForge.EVENT_BUS.register(this);
    }

    void observeWorkbenchFrame(HologramScreen screen, long frame, long revision) {
        if (workbench == screen && replacementRevision == revision) return;
        workbench = screen;
        replacementGuiFrame = frame;
        replacementRevision = revision;
        previewWorldFrames = 0;
    }

    boolean previewObserved(long revision) {
        requireUndrawnWorld();
        return replacementRevision == revision && replacementGuiFrame != 0 && previewWorldFrames > 0;
    }

    void armAfterFirstWrite() {
        reachedAfterWrite = false;
        holdAfterWrite = true;
    }

    /** Invoked only for the execution cursor which has already written its first native coil. */
    public static boolean pauseAfterFirstWrite() {
        if (!holdAfterWrite) return false;
        reachedAfterWrite = true;
        return true;
    }

    boolean resumeAfterActiveFrames() {
        requireUndrawnWorld();
        if (activeWorldFrames < CLOSED_FRAME_SAMPLE) return false;
        holdAfterWrite = false;
        resumed = true;
        return true;
    }

    boolean observeAfterCompletion() {
        requireUndrawnWorld();
        samplingCompletion = true;
        return completedWorldFrames >= CLOSED_FRAME_SAMPLE;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void worldPost(RenderWorldLastEvent event) {
        if (!context.same(HologramClientStockNative.context(mc))) return;
        if (workbench != null && mc.currentScreen == workbench
            && workbench.nativeControllerState()
                .action() == Operation.REPLACE)
            previewWorldFrames++;
        if (mc.currentScreen != null) return;
        if (!resumed && reachedAfterWrite && workbench != null && workbench.stockNativePending()) activeWorldFrames++;
        if (samplingCompletion) completedWorldFrames++;
    }

    Map<String, Object> receipt() {
        requireUndrawnWorld();
        if (!reachedAfterWrite || previewWorldFrames == 0
            || activeWorldFrames < CLOSED_FRAME_SAMPLE
            || completedWorldFrames < CLOSED_FRAME_SAMPLE)
            throw new IllegalStateException("The formed coil test did not observe all three render windows");
        var result = new LinkedHashMap<String, Object>();
        result.put("worldPreviewEnabled", HologramClient.worldPreview);
        result.put("replacementWorkbenchGuiFrame", replacementGuiFrame);
        result.put("replacementRevision", replacementRevision);
        result.put("workbenchWorldFrames", previewWorldFrames);
        result.put("firstNativeWriteObserved", reachedAfterWrite);
        result.put("activeClosedWorkbenchWorldFrames", activeWorldFrames);
        result.put("completedClosedWorkbenchWorldFrames", completedWorldFrames);
        result.put("worldModelDrawCalls", HologramRenderer.worldDrawCalls() - worldCalls);
        return result;
    }

    private void requireUndrawnWorld() {
        if (!HologramClient.worldPreview || HologramRenderer.worldDrawCalls() != worldCalls)
            throw new IllegalStateException(
                "The formed coil action drew a world model or disabled the preview setting");
    }

    @Override
    public void close() {
        holdAfterWrite = false;
        reachedAfterWrite = false;
        MinecraftForge.EVENT_BUS.unregister(this);
        HologramClient.worldPreview = originalWorldPreview;
    }
}
