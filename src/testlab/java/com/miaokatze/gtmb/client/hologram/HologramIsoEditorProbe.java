// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.util.LinkedHashMap;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import org.lwjgl.input.Keyboard;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import gregtech.api.enums.ItemList;

/** The read-only editor tour and a separately recorded batch edit of a real carried EBF. */
public final class HologramIsoEditorProbe implements AutoCloseable {

    private enum Step {
        OPEN,
        READY,
        RAIL,
        LIST,
        OPTIONS,
        BACK,
        GUIDE,
        LESSON,
        INTRO,
        NEXT,
        RETURN,
        END,
        BATCH
    }

    private final Minecraft client = Minecraft.getMinecraft();
    private final ItemStack previous = HologramControllerPicker.rememberedController(client);
    private final NBTTagCompound settings = HologramControllerPicker.rememberedSettings(client);
    private final JsonObject receipt;
    private JsonArray pointer = new JsonArray();
    private HologramIsoHatchBatchProbe batch;
    private HologramIsoWorldEditProbe world;
    private HologramIsoControllerProbe controller;
    private HologramIsoSiteProbe physical;
    private HologramIsoHatchTrayProbe trayProbe;
    private JsonObject trayRun;
    private HologramScreen screen;
    private String session;
    private long revision;
    private NBTTagCompound channels;
    private Step step = Step.OPEN;
    private long started = System.nanoTime();
    private String progress;
    private boolean dismissed, siteOnly, savedFocus;

    public HologramIsoEditorProbe(JsonObject receipt) {
        this.receipt = receipt;
        receipt.add("pointer", pointer);
    }

    /** Optional targeted rerun, only from the registered physical-case host and its current disposable world. */
    public void beginPhysicalOnly() throws Exception {
        require(
            "1".equals(System.getenv("GTMB_TESTLAB_ISO_SITE_ONLY"))
                && "iso-projection".equals(System.getProperty("miaotest.host.profile"))
                && Boolean.getBoolean("miaotest.host.environment")
                && client.isIntegratedServerRunning()
                && client.currentScreen == null
                && client.thePlayer != null
                && HologramClient.projectorWorld(),
            "Expected registered physical-site-only case");
        siteOnly = true;
        savedFocus = client.inGameHasFocus;
        HologramIsoProjectionProbe.editFocus(true);
        physical = new HologramIsoSiteProbe(receipt);
        receipt.addProperty("scope", "physical-site-only");
    }

    public String advance() throws Exception {
        if (physical != null) {
            try {
                if (trayProbe != null) {
                    if (!trayProbe.advance()) return trayProbe.takeShot();
                    closeTraySite();
                    trayRun.addProperty("restored", true);
                    return "physicalDone";
                }
                if (trayRun != null) return null;
                String shot = physical.advance();
                if ("physicalDone".equals(shot) && "1".equals(System.getenv("GTMB_TESTLAB_ISO_HATCH_TRAY"))) {
                    // The original chapter (including cleanup) really finished. Keep its own film and receipts.
                    physical.close();
                    trayRun = new JsonObject();
                    receipt.add("hatchTray", trayRun);
                    trayProbe = new HologramIsoHatchTrayProbe(trayRun);
                    return null;
                }
                return shot;
            } catch (Exception | Error failure) {
                try {
                    try {
                        closeTraySite();
                    } finally {
                        physical.close();
                    }
                } catch (Exception | Error cleanup) {
                    failure.addSuppressed(cleanup);
                }
                throw failure;
            }
        }
        long ms = (System.nanoTime() - started) / 1_000_000;
        if (step == Step.OPEN) {
            require(
                "iso-projection".equals(System.getProperty("miaotest.host.profile"))
                    && client.isIntegratedServerRunning()
                    && client.currentScreen == null
                    && HologramClient.projectorWorld()
                    && !HologramIsometricCamera.INSTANCE.active()
                    && !HologramLocalPlacement.INSTANCE.active(),
                "Expected an idle private workbench");
            progress = HologramEditorPreferences.get(client.mcDataDir)
                .outcome("iso");
            if ("1".equals(System.getenv("GTMB_TESTLAB_TURBINE"))) HologramTurbineProbe.verify(receipt);
            screen = HologramScreen.localWorkspace(client.thePlayer.getHeldItem(), client.thePlayer.dimension);
            screen.openFrom(null);
            screen.openCarriedController(ItemList.Machine_Multi_BlastFurnace.get(1), null);
            return next(Step.READY, null);
        }
        if (controller != null) {
            String shot = controller.advance();
            if ("controllerQuickDone".equals(shot)) {
                controller.close();
                physical = new HologramIsoSiteProbe(receipt);
            }
            return shot;
        }
        if (world != null) {
            String shot = world.advance();
            if ("worldDone".equals(shot)) controller = new HologramIsoControllerProbe(receipt);
            return shot;
        }
        require(client.currentScreen == screen, "Editor closed in " + step);
        if (step == Step.BATCH) {
            String shot = batch.advance();
            if ("batchDone".equals(shot)) world = new HologramIsoWorldEditProbe(receipt, screen);
            return shot;
        }
        var ui = screen.ui;
        var config = ui.config;
        if (ms > 9000) throw new IllegalStateException(
            "Editor stalled at " + step
                + " modal="
                + ui.shell.tutorialModalIdentity()
                + " notice="
                + ui.session.notice
                + " tutorial="
                + ui.tutorial.diagnosticState());
        if (step == Step.READY) {
            // Skip an automatic first-visit projection lesson via Escape, without writing its outcome.
            if (ui.tutorial.active()) {
                if (!dismissed) HologramMuiProbeInput.key(screen, (char) 0, Keyboard.KEY_ESCAPE);
                dismissed = true;
                return null;
            }
            if (ms < 800 || !screen.canPrepareCarriedPlacement()
                || ui.shell.hasModalPanel()
                || ui.shell.targetBounds("rail.channels") == null) return null;
            var original = ui.session.state();
            require(Math.cos(ui.preview.yaw) < -.6, "First carried furnace preview faces away");
            receipt.addProperty("initialYaw", ui.preview.yaw);
            session = original.session;
            revision = original.data.getLong("planRevision");
            channels = (NBTTagCompound) original.data.getCompoundTag("channels")
                .copy();
            receipt.addProperty("cells", original.cells.size());
            return next(Step.RAIL, "editor");
        }
        if (ms < 1050) return null;
        switch (step) {
            case RAIL -> {
                if (!click("rail.channels")) return null;
                return next(Step.LIST, "rail");
            }
            case LIST -> {
                if (!config.drawer || !config.optionChannel.isEmpty()) return null;
                var caps = config.capabilities();
                for (int slot = 0; slot < 4 && config.drawerOffset + slot < caps.tagCount(); slot++) {
                    var cap = caps.getCompoundTagAt(config.drawerOffset + slot);
                    if (!"coil".equals(cap.getString("id"))) continue;
                    if (!click("config.capability.row." + slot)) return null;
                    receipt.addProperty(
                        "coilOptions",
                        cap.getTagList("options", 10)
                            .tagCount());
                    return next(Step.OPTIONS, "channels");
                }
                throw new AssertionError("Carried EBF has no coil on the first channels page");
            }
            case OPTIONS -> {
                if (ms < 1700 || !"coil".equals(config.optionChannel)
                    || ui.shell.targetBounds("config.option.row.0") == null
                    || ui.shell.targetBounds("config.option.value") == null
                    || !click("config.options.back")) return null;
                return next(Step.BACK, "coil");
            }
            case BACK -> {
                if (!config.drawer || !config.optionChannel.isEmpty() || !click("config.channels.close")) return null;
                return next(Step.GUIDE, "channel-list");
            }
            case GUIDE -> {
                if (config.drawer || ui.shell.hasModalPanel() || !click("header.tutorial")) return null;
                return next(Step.LESSON, "workbench");
            }
            case LESSON -> {
                if (!click("guide.lesson.iso")) return null;
                return next(Step.INTRO, "lessons");
            }
            case INTRO, NEXT -> {
                if (ms < 1800 || !ui.tutorial.active()) return null;
                var lesson = ui.tutorial.diagnosticState();
                require("iso".equals(lesson.getString("topic")), "Wrong lesson");
                require(!"blocked".equals(lesson.getString("phase")), lesson.getString("unavailable"));
                if (!"complete".equals(lesson.getString("phase")) || lesson.getBoolean("actionPending")
                    || lesson.getInteger("action") != lesson.getInteger("actionCount")) return null;
                if (step == Step.INTRO) {
                    receipt.addProperty("stepCount", lesson.getInteger("stepCount"));
                    require(
                        lesson.getInteger("step") == 0 && lesson.getInteger("stepCount") >= 2,
                        "ISO introduction missing");
                    if (!click("tutorial.next")) return null;
                    return next(Step.NEXT, "lesson-intro");
                }
                if (lesson.getInteger("step") != 1) return null;
                HologramMuiProbeInput.key(screen, (char) 0, Keyboard.KEY_ESCAPE);
                return next(Step.RETURN, "lesson-next");
            }
            case RETURN -> {
                if (ui.tutorial.active() || ui.shell.hasModalPanel()) return null;
                var returned = ui.session.state();
                require(
                    session.equals(returned.session) && revision == returned.data.getLong("planRevision")
                        && channels.equals(returned.data.getCompoundTag("channels"))
                        && screen.canPrepareCarriedPlacement(),
                    "Channel browsing or lesson replaced the original EBF");
                require(
                    progress.equals(
                        HologramEditorPreferences.get(client.mcDataDir)
                            .outcome("iso")),
                    "Escape recorded tutorial progress");
                receipt.addProperty("returnedUnchanged", true);
                return next(Step.END, "editor-return");
            }
            case END -> {
                var observations = new JsonObject();
                receipt.add("hatchBatch", observations);
                pointer = new JsonArray();
                observations.add("pointer", pointer);
                batch = new HologramIsoHatchBatchProbe(screen, this::click, observations);
                return next(Step.BATCH, "editorDone");
            }
            default -> throw new AssertionError(step);
        }
    }

    private boolean click(String key) throws ReflectiveOperationException {
        var evidence = new LinkedHashMap<String, Object>();
        long pressed = System.nanoTime();
        if (screen.ui.shell.targetBounds(key) != null) HologramMuiProbeInput.nativeTarget(screen, key, evidence);
        else if (!HologramMuiProbeInput.clickNamed(screen, key, evidence)) return false;
        // The MUI dispatcher already checked the actual hit. Convert its GUI position to the film coordinate system.
        int[] point = (int[]) evidence.get("pointer");
        for (int button = 0; button >= -1; button--) {
            var hit = new JsonObject();
            hit.addProperty("target", key);
            hit.addProperty("ns", button == 0 ? pressed : System.nanoTime());
            hit.addProperty("button", button);
            hit.addProperty("wheel", 0);
            hit.addProperty("x", (int) ((point[0] + .5) * client.displayWidth / screen.width));
            hit.addProperty(
                "y",
                client.displayHeight - 1 - (int) ((point[1] + .5) * client.displayHeight / screen.height));
            pointer.add(hit);
        }
        return true;
    }

    private String next(Step next, String shot) {
        step = next;
        started = System.nanoTime();
        receipt.addProperty("step", step.name());
        System.out.println("GTMB_ISO editor " + step);
        return shot;
    }

    public static void observeNativeControllerSubmit(java.util.UUID request) {
        HologramIsoControllerProbe.nativeSubmit(request);
    }

    public boolean observeControllerFrame() {
        if (controller == null || physical != null) return false;
        controller.observeFrame();
        return controller.captureEveryFrame();
    }

    private void closeTraySite() throws Exception {
        if (trayProbe != null) trayProbe.close();
        trayProbe = null;
    }

    @Override
    public void close() throws Exception {
        try {
            try {
                closeTraySite();
            } finally {
                if (physical != null) physical.close();
            }
            if (controller != null) controller.close();
        } finally {
            if (world != null) world.close();
            if (siteOnly) {
                HologramIsoProjectionProbe.editFocus(false);
                client.inGameHasFocus = savedFocus;
                siteOnly = false;
            }
        }
        if (screen == null) return;
        try {
            if (client.currentScreen == screen) {
                screen.ui.tutorial.closeWithoutProgress();
                client.displayGuiScreen(null);
            }
        } finally {
            HologramControllerPicker.rememberCarried(previous, settings);
            screen = null;
        }
    }
}
