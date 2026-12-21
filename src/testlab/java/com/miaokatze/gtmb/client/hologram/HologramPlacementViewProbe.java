// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestLabCommonOps.require;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.function.BooleanSupplier;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ScreenShotHelper;

import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.widget.WidgetTree;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe;

/** Only for the carried controller's first placement. All actions go through the live MUI widgets. */
final class HologramPlacementViewProbe {

    private enum Step {
        OPEN_CANCEL,
        DRAFT,
        CANCEL,
        CHECK_CANCEL,
        REOPEN,
        SELECT_NORMAL,
        CONFIRM,
        WORLD,
        DONE
    }

    private static final String PANEL = "gtmb_placement_view";
    private final Minecraft mc;
    private final HologramScreen owner;
    private final Path output, guide;
    private final JsonObject receipt = new JsonObject();
    private final JsonArray inputs = new JsonArray();
    private final HologramEditorPreferences prefs, diskBefore;
    private final HologramPlacementView original, alternate;
    private final boolean fixed;
    private final ItemStack controller, before;
    private final String session;
    private final long revision;
    private Step step = Step.OPEN_CANCEL;
    private long frame, prepareAt, confirmAt, firstPanelFrame, changedFrame, editorFrame, worldFrame;
    private boolean observedWorldTick;

    HologramPlacementViewProbe(Minecraft mc, HologramScreen owner, Path output, String run, JsonObject parent)
        throws Exception {
        this.mc = mc;
        this.owner = owner;
        this.output = output;
        guide = mc.mcDataDir.toPath()
            .toAbsolutePath()
            .normalize()
            .resolve("config/gtmb-editor-guide.properties");
        // Confirm really saves NORMAL, even with "remember" off. The registered host, not a probe setter,
        // owns exact pre-run bytes/existence and restores them after this client exits, including on failure.
        requireProtectedPreferences(run);
        prefs = HologramEditorPreferences.get(mc.mcDataDir);
        diskBefore = new HologramEditorPreferences(guide.toFile());
        original = prefs.view();
        fixed = prefs.fixedView();
        alternate = original == HologramPlacementView.NORMAL ? HologramPlacementView.FIELD
            : HologramPlacementView.NORMAL;
        controller = (ItemStack) HologramTestLabUiDiagnostics.readDiagnosticField(owner, "carriedControllerStack");
        require(controller != null, "No selected controller in the live editor");
        before = controller.copy();
        var state = owner.ui.session.state();
        session = state.session;
        revision = state.data.getLong("planRevision");
        receipt.addProperty("runId", run);
        receipt.addProperty("originalMode", original.name());
        receipt.addProperty("originalFixed", fixed);
        receipt.addProperty("controllerDamage", before.getItemDamage());
        receipt.addProperty("preferenceRecoveryInventory", "client-config/prepare-configs/inventory.json");
        receipt.add("inputs", inputs);
        parent.add("placementView", receipt);
    }

    private void requireProtectedPreferences(String run) throws Exception {
        var inventory = HologramDedicatedConstructionProbe
            .read(output.resolve("client-config/prepare-configs/inventory.json"));
        require(
            "PREPARED".equals(
                inventory.get("state")
                    .getAsString())
                && run.equals(
                    inventory.getAsJsonObject("lease")
                        .get("runId")
                        .getAsString())
                && Files.isSameFile(
                    mc.mcDataDir.toPath(),
                    Paths.get(
                        inventory.get("root")
                            .getAsString())),
            "Placement preference recovery is not armed for this client/run");
        boolean main = false, pending = false;
        for (var row : inventory.getAsJsonArray("files")) {
            var entry = row.getAsJsonObject();
            if (!entry.has("kind")) continue;
            var path = Paths.get(
                entry.get("path")
                    .getAsString())
                .toAbsolutePath()
                .normalize();
            String kind = entry.get("kind")
                .getAsString();
            main |= path.equals(guide) && "gtmb-guide-seen".equals(kind);
            pending |= path.equals(guide.resolveSibling(guide.getFileName() + ".pending"))
                && "gtmb-guide-pending".equals(kind);
        }
        require(main && pending, "Original placement preference or pending file is not protected by the host");
    }

    /** First open stays at the old case 4 boundary; case 5 drives the modal before running its existing checks. */
    boolean open() throws ReflectiveOperationException {
        unchangedController();
        boolean shifted = HologramClient.shiftHeld();
        String pass = step == Step.OPEN_CANCEL ? "cancel" : "normal";
        boolean temporarilyShift = prefs.fixedView();
        try (var key = temporarilyShift ? HologramTestLabKey.bind(HologramTestLabKey.Key.SHIFT) : null) {
            if (key != null) key.set(true);
            if (!click("picker.prepare")) return false;
            prepareAt = System.nanoTime(); // Same boundary as the original picker.prepare timing.
            receipt.addProperty(pass + "ShiftDown", HologramClient.shiftHeld());
        }
        require(HologramClient.shiftHeld() == shifted, "Temporary Shift was not restored after " + pass);
        firstPanelFrame = 0;
        step = step == Step.OPEN_CANCEL ? Step.DRAFT : Step.SELECT_NORMAL;
        return true;
    }

    boolean advance() throws Exception {
        if (step == Step.DONE) return true; // Later sites reuse the installed controller, not a fresh picker.
        if (step != Step.WORLD) unchangedController();
        switch (step) {
            case DRAFT, SELECT_NORMAL -> {
                if (firstPanelFrame == 0) return false;
                require(selection(original) && !checked(), "Reopened picker kept a draft or lost the saved choice");
                boolean cancel = step == Step.DRAFT;
                var mode = cancel ? alternate : HologramPlacementView.NORMAL;
                // A no-op NORMAL handler must not pass just because this user already prefers NORMAL.
                if (!cancel && original == mode) require(
                    click(key(alternate)) && selection(alternate),
                    "Could not move the visible selection away from its initial NORMAL value");
                require(click(key(mode)) && selection(mode), "Mode row did not change the visible selection");
                if (cancel && !fixed) require(click("view.remember"), "Missing native remember checkbox");
                require(checked() == (cancel && !fixed), "Unexpected draft remember flag");
                changedFrame = frame;
                step = cancel ? Step.CANCEL : Step.CONFIRM;
            }
            case CANCEL, CONFIRM -> {
                if (frame - changedFrame < 2) return false;
                boolean cancel = step == Step.CANCEL;
                require(
                    selection(cancel ? alternate : HologramPlacementView.NORMAL) && checked() == (cancel && !fixed),
                    "Displayed choice changed before answering");
                screenshot(cancel ? "cancel" : "normal");
                require(click(cancel ? "view.cancel" : "view.confirm"), "Missing native modal answer");
                if (!cancel) confirmAt = System.nanoTime();
                step = cancel ? Step.CHECK_CANCEL : Step.WORLD;
            }
            case CHECK_CANCEL -> {
                if (editorFrame == 0 || modal() != null) return false;
                var disk = new HologramEditorPreferences(guide.toFile());
                require(
                    prefs.view() == original && prefs.fixedView() == fixed
                        && disk.view() == diskBefore.view()
                        && disk.fixedView() == diskBefore.fixedView(),
                    "Cancel changed the live or saved placement preference");
                receipt.addProperty("cancelledEditorFrame", editorFrame);
                receipt.addProperty("cancelKeptControllerRevision", revision);
                receipt.addProperty("cancelKeptPreference", true);
                receipt.addProperty("cancelLeftNoPlacement", true);
                checkpoint();
                step = Step.REOPEN;
            }
            case REOPEN -> open();
            case WORLD -> {
                require(
                    !(mc.currentScreen instanceof HologramFieldScreen) && !HologramIsometricCamera.INSTANCE.active(),
                    "Confirmed NORMAL opened a field or ISO view");
                if (worldFrame == 0 || !normalWorld()) return false;
                // Allow the next production client tick to consume the deferred placement-view request.
                if (!observedWorldTick) {
                    observedWorldTick = true;
                    return false;
                }
                var carried = (ItemStack) HologramTestLabUiDiagnostics
                    .readDiagnosticField(HologramLocalPlacement.INSTANCE, "continuousController");
                require(
                    ItemStack.areItemStacksEqual(before, carried),
                    "World placement installed a different controller");
                require(
                    prefs.view() == HologramPlacementView.NORMAL && !prefs.fixedView(),
                    "Native confirmation did not store the selected, non-fixed NORMAL view");
                receipt.addProperty("normalWorldFrame", worldFrame);
                checkpoint();
                step = Step.DONE;
                return true;
            }
            default -> throw new IllegalStateException("Unexpected placement picker step " + step);
        }
        return false;
    }

    /** Caller supplies actual RenderTick.END, never a forced or offscreen fixture render. */
    void frame(long serial) {
        if (step == Step.DONE) return;
        frame = serial;
        if ((step == Step.DRAFT || step == Step.SELECT_NORMAL) && firstPanelFrame == 0 && modal() != null) {
            firstPanelFrame = serial;
            String pass = step == Step.DRAFT ? "cancel" : "normal";
            receipt.addProperty(pass + "OpenFrame", serial);
            receipt.addProperty(pass + "OpenNanos", System.nanoTime() - prepareAt);
        } else if (step == Step.CHECK_CANCEL && editorFrame == 0
            && mc.currentScreen == owner
            && !owner.ui.shell.hasModalPanel()
            && modal() == null) {
                editorFrame = serial;
            } else if (step == Step.WORLD && worldFrame == 0 && normalWorld()) {
                worldFrame = serial;
                receipt.addProperty("confirmToFirstNormalWorldFrameNanos", System.nanoTime() - confirmAt);
            }
    }

    long prepareAt() {
        return prepareAt; // The successful second picker.prepare, never the cancelled first pass.
    }

    void movingFrame(long now) {
        if (!receipt.has("confirmToMovingNanos")) receipt.addProperty("confirmToMovingNanos", now - confirmAt);
    }

    private void unchangedController() throws ReflectiveOperationException {
        var local = HologramLocalPlacement.INSTANCE;
        var state = owner.ui.session.state();
        require(
            mc.currentScreen == owner && owner.carriedControllerMode()
                && owner.canPrepareCarriedPlacement()
                && session.equals(state.session)
                && revision == state.data.getLong("planRevision")
                && HologramTestLabUiDiagnostics.readDiagnosticField(owner, "carriedControllerStack") == controller
                && ItemStack.areItemStacksEqual(before, controller)
                && !local.active()
                && !local.carried()
                && !local.submitting(),
            "Before confirmation the original editable controller was lost, modified or prepared");
    }

    private boolean normalWorld() {
        var local = HologramLocalPlacement.INSTANCE;
        var camera = HologramIsometricCamera.INSTANCE;
        return mc.currentScreen == null && local.carried()
            && local.activeHeld()
            && local.display() != null
            && !local.locked()
            && !local.submitting()
            && !camera.active()
            && !camera.blocksWorldInput();
    }

    private ModularPanel modal() {
        if (mc.currentScreen == owner) for (var panel : owner.getScreen()
            .getPanelManager()
            .getOpenPanels())
            if (PANEL.equals(panel.getName()) && panel.isOpen()
                && panel.disablePanelsBelow()
                && owner.ui.shell.nativeWidgetBounds(panel) != null) return panel;
        return null;
    }

    private static String key(HologramPlacementView mode) {
        return "view." + mode.name()
            .toLowerCase(Locale.ROOT);
    }

    private boolean selection(HologramPlacementView mode) throws ReflectiveOperationException {
        return displayedFlag(key(mode), "selected");
    }

    private boolean checked() throws ReflectiveOperationException {
        return displayedFlag("view.remember", "getter");
    }

    private boolean displayedFlag(String name, String field) throws ReflectiveOperationException {
        var panel = modal();
        require(panel != null, "Native placement picker is not visible");
        var widget = WidgetTree.findFirstWithName(panel, name, IWidget.class);
        require(widget != null && owner.ui.shell.nativeWidgetBounds(widget) != null, "Not a visible control: " + name);
        return ((BooleanSupplier) HologramTestLabUiDiagnostics.readDiagnosticField(widget, field)).getAsBoolean();
    }

    private boolean click(String name) throws ReflectiveOperationException {
        var event = new LinkedHashMap<String, Object>();
        if (!HologramMuiProbeInput.clickNamed(owner, name, event)) return false;
        if (!"picker.prepare".equals(name)) require(PANEL.equals(event.get("panelName")), "Wrong modal for " + name);
        event.put("stage", step.name());
        inputs.add(new Gson().toJsonTree(event));
        return true;
    }

    private void screenshot(String pass) {
        String file = "carried-view-" + pass + ".png";
        String status = pass + "ScreenshotStatus";
        try {
            if (Files.exists(
                output.resolve("screenshots")
                    .resolve(file))) {
                receipt.addProperty(status, "pre-existing; not attributed to this open");
                return;
            }
            ScreenShotHelper
                .saveScreenshot(output.toFile(), file, mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
            receipt.addProperty(status, "requested; file not yet verified");
            receipt.addProperty(pass + "ScreenshotFrame", frame);
        } catch (RuntimeException failure) {
            receipt.addProperty(
                status,
                "unavailable: " + failure.getClass()
                    .getSimpleName());
        }
    }

    private void checkpoint() throws Exception {
        for (String pass : new String[] { "cancel", "normal" }) {
            if (!receipt.has(pass + "ScreenshotFrame") || receipt.has(pass + "Screenshot")) continue;
            String file = "screenshots/carried-view-" + pass + ".png";
            try {
                Path path = output.resolve(file);
                if (Files.isRegularFile(path) && Files.size(path) > 0) {
                    receipt.addProperty(pass + "Screenshot", file);
                    receipt.addProperty(pass + "ScreenshotStatus", "saved");
                }
            } catch (IOException | SecurityException failure) {
                receipt.addProperty(
                    pass + "ScreenshotStatus",
                    "unavailable: " + failure.getClass()
                        .getSimpleName());
            }
        }
        HologramDedicatedConstructionProbe.write(output.resolve("carried-placement-view.json"), receipt);
    }
}
