// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.client.event.GuiScreenEvent;
import net.minecraftforge.common.MinecraftForge;

import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.DisplayMode;

import com.cleanroommc.modularui.widget.AbstractScrollWidget;
import com.cleanroommc.modularui.widget.scroll.ScrollArea;
import com.cleanroommc.modularui.widget.scroll.ScrollData;
import com.cleanroommc.modularui.widgets.textfield.BaseTextFieldWidget;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.miaokatze.gtmb.hologram.HologramEditorIssueFixture;
import com.miaokatze.miaokatzecore.api.testlab.ArtifactIdentity;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.Loader;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

/** Drives the same attachment editor on the original and candidate builds. */
public final class HologramTextEditorPilotProbe {

    private static final String INPUT = "attachment.text.input";
    private static final String GLYPHS = "attachment.text.glyphs";
    private static final String[] LINES = { "Gate", "Depot", "North", "Pump", "Boiler", "Steam", "Return", "End" };
    private static final String DRAFT = String.join("\n", LINES) + "8";

    private final Minecraft mc = Minecraft.getMinecraft();
    private final MinecraftServer server = mc.getIntegratedServer();
    private final UUID actor = mc.thePlayer.getUniqueID();
    private final Path output;
    private final Path world;
    private final String runId;
    private final HologramEditorIssueFixture fixture = new HologramEditorIssueFixture();
    private final List<Map<String, Object>> inputs = new ArrayList<>();
    private final Map<String, Object> results = new LinkedHashMap<>();
    private final DisplayMode originalMode = Display.getDisplayMode();
    private final int originalWidth = mc.displayWidth, originalHeight = mc.displayHeight;
    private final boolean originalInventoryHint = mc.gameSettings.showInventoryAchievementHint;
    private volatile boolean prepared, restoreRequested, restored;
    private volatile Throwable serverFailure;
    private Throwable failure;
    private HologramScreen screen;
    private Stage stage = Stage.IMPORT;
    private long lastStage = System.nanoTime();
    private int guiFrames, actionFrame;
    private long revision, sequence;
    private String session, pendingScreenshot;
    private boolean v8;

    public HologramTextEditorPilotProbe(Path output, String runId) throws Exception {
        this.output = output;
        this.runId = runId;
        world = Paths.get(System.getProperty("miaotest.host.worldPath"))
            .toRealPath();
        require(server != null && server.isSinglePlayer(), "Expected the owned integrated server");
        Files.createDirectories(output.resolve("screenshots"));
        Display.setDisplayMode(new DisplayMode(760, 480));
        mc.resize(760, 480);
        mc.gameSettings.showInventoryAchievementHint = false;
        mc.guiAchievement.func_146257_b();
        FMLCommonHandler.instance()
            .bus()
            .register(this);
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void serverTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || restored) return;
        try {
            if (prepared && !restoreRequested) return;
            MinecraftServer active = FMLCommonHandler.instance()
                .getMinecraftServerInstance();
            require(
                active == server && world.equals(
                    server.worldServerForDimension(0)
                        .getSaveHandler()
                        .getWorldDirectory()
                        .toPath()
                        .toRealPath()),
                "Refusing an unowned world");
            EntityPlayerMP player = null;
            for (Object entry : server.getConfigurationManager().playerEntityList) {
                EntityPlayerMP candidate = (EntityPlayerMP) entry;
                if (actor.equals(candidate.getUniqueID())) player = candidate;
            }
            require(player != null && !player.capabilities.isCreativeMode, "Expected the owned survival actor");
            if (restoreRequested) {
                if (prepared) fixture.restore(player);
                restored = true;
            } else {
                prepared = true;
                String property = "gtmb.testlab.editorIssues";
                String original = System.getProperty(property);
                System.setProperty(property, "true");
                try {
                    fixture.prepare(player);
                } finally {
                    if (original == null) System.clearProperty(property);
                    else System.setProperty(property, original);
                }
            }
        } catch (Throwable error) {
            serverFailure = error;
        }
    }

    @SubscribeEvent
    public void afterGui(GuiScreenEvent.DrawScreenEvent.Post event) {
        if (screen != null && event.gui == screen) guiFrames++;
    }

    @SubscribeEvent
    public void afterRender(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.END || pendingScreenshot == null || mc.currentScreen != screen) return;
        try {
            require(
                mc.displayWidth == 760 && mc.displayHeight == 480
                    && mc.gameSettings.guiScale == 2
                    && screen.width == 380
                    && screen.height == 240,
                "The paired client viewport changed");
            ScreenShotHelper.saveScreenshot(
                output.toFile(),
                pendingScreenshot,
                mc.displayWidth,
                mc.displayHeight,
                mc.getFramebuffer());
            mc.getFramebuffer()
                .unbindFramebuffer();
            require(
                Files.isRegularFile(screenshot(pendingScreenshot)),
                "Native client screenshot is missing: " + pendingScreenshot);
            pendingScreenshot = null;
        } catch (RuntimeException error) {
            failure = error;
            restoreRequested = true;
            move(Stage.RESTORE);
        }
    }

    public void tick() {
        if (stage == Stage.DONE) return;
        try {
            if (stage == Stage.RESTORE) {
                if (!restored && serverFailure == null && System.nanoTime() - lastStage < 15_000_000_000L) return;
                require(restored, "Server actor restoration did not complete");
                finish();
                return;
            }
            if (serverFailure != null) throw new IllegalStateException("Owned blueprint fixture", serverFailure);
            require(System.nanoTime() - lastStage < 45_000_000_000L, "Timed out in " + stage);
            if (stage == Stage.IMPORT) {
                if (!prepared || !(mc.currentScreen instanceof HologramScreen)) return;
                screen = (HologramScreen) mc.currentScreen;
                if (screen.ui.session.state().cells.size() != 3 || screen.ui.canvas.renderGeneration() == 0
                    || !screen.ui.workspaces.blueprint()
                    || !available(tool())
                    || !screen.ui.textBoxes.allowed(false)) return;
                revision = screen.ui.session.revision();
                sequence = screen.ui.session.sequence();
                session = screen.ui.session.state().session;
                click(tool());
                move(Stage.EDIT);
            } else if (stage == Stage.EDIT) {
                if (!available(INPUT) || guiFrames <= actionFrame) return;
                require(mc.currentScreen == screen, "The editor opened over a different workbench");
                if (!capture("01-workspace-and-editor.png")) return;
                v8 = available("attachment.text.expand");
                String version = Loader.instance()
                    .getIndexedModList()
                    .get("gtmb")
                    .getVersion();
                require(v8 || "v0.3.94".equals(version), "The candidate did not mount the narrow V8 editor");
                selectMiaoFont();
                if (v8) {
                    click(INPUT);
                    HologramMuiProbeInput.key(screen.getScreen(), (char) 1, Keyboard.KEY_A);
                    type("Gate");
                    key(Keyboard.KEY_RETURN);
                    type("Depot");
                    move(Stage.SHORT_PREVIEW);
                } else move(Stage.EXPANDED);
            } else if (stage == Stage.SHORT_PREVIEW) {
                if (guiFrames <= actionFrame || !capture("06-short-full-preview.png")) return;
                ScrollArea area = preview();
                require(
                    !area.getScrollX()
                        .isScrollBarActive(area)
                        && !area.getScrollY()
                            .isScrollBarActive(area),
                    "A short document should be previewed in full");
                results.put("shortPreviewFits", true);
                click("attachment.text.expand");
                move(Stage.EXPANDED);
            } else if (stage == Stage.EXPANDED) {
                if (guiFrames <= actionFrame) return;
                if (v8) {
                    var document = (BaseTextFieldWidget<?>) HologramMuiProbeInput.nativeVisibleWidget(screen, INPUT);
                    if (document.getArea().height < 84 || !document.isFocused() || !capture("06b-expanded-focus.png"))
                        return;
                    require("Gate\nDepot".equals(state().getString("text")), "Expanding changed the existing document");
                    requireExpandedLayout();
                    results.put("focusKeptOnExpand", true);
                    key(Keyboard.KEY_DOWN);
                    key(Keyboard.KEY_END);
                    appendDraftLines(2);
                } else {
                    click(INPUT);
                    typeDraft();
                }
                results.put("observedEightLineDraft", state().getString("text"));
                require(
                    DRAFT.equals(state().getString("text")),
                    "Eight lines and the final caret edit must reach the document");
                move(Stage.TYPED);
            } else if (stage == Stage.TYPED) {
                if (guiFrames <= actionFrame || !capture("02-eight-lines.png")) return;
                if (v8) {
                    click("attachment.text.expand");
                    move(Stage.HEIGHT_TEST);
                } else move(Stage.CANCEL);
            } else if (stage == Stage.HEIGHT_TEST) {
                if (guiFrames <= actionFrame) return;
                require(
                    available("attachment.text.materials") && available("attachment.text.field.pixelX"),
                    "Collapsing should restore the property sheet actions");
                for (int remainingFonts = 4; remainingFonts > 0; remainingFonts--) click("attachment.text.font");
                require(
                    "minecraft".equals(
                        state().getCompoundTag("definition")
                            .getString("font")),
                    "The height check must exercise the game font");
                click("attachment.text.generate");
                move(Stage.HEIGHT_REJECTED);
            } else if (stage == Stage.HEIGHT_REJECTED) {
                if (guiFrames <= actionFrame || !capture("14-invalid-eight-lines.png")) return;
                require(
                    state().getBoolean("open") && DRAFT.equals(state().getString("text"))
                        && !screen.ui.textBoxes.active()
                        && !available("attachment.preset.skip"),
                    "The tall draft must stay in the editor with its original text");
                results.put("tallDraftRejected", true);
                selectMiaoFont();
                move(Stage.VERTICAL_ENABLE);
            } else if (stage == Stage.VERTICAL_ENABLE) {
                if (guiFrames <= actionFrame) return;
                click("attachment.text.vertical");
                move(Stage.VERTICAL_START);
            } else if (stage == Stage.VERTICAL_START) {
                if (guiFrames <= actionFrame || !capture("07-vertical-start.png")) return;
                ScrollArea area = preview();
                require(
                    area.getScrollY()
                        .isScrollBarActive(area)
                        && area.getScrollY()
                            .getScroll() == 0,
                    "A long vertical document should start at the top of the native preview");
                dragPreviewEnd(false);
                move(Stage.VERTICAL_END);
            } else if (stage == Stage.VERTICAL_END) {
                if (guiFrames <= actionFrame || !atPreviewEnd(false) || !capture("08-vertical-end.png")) return;
                results.put("verticalPreviewReachedEnd", true);
                click("attachment.text.expand");
                move(Stage.EDIT_AFTER_SCROLL);
            } else if (stage == Stage.EDIT_AFTER_SCROLL) {
                if (guiFrames <= actionFrame) return;
                requireExpandedLayout();
                click(INPUT);
                for (int line = 0; line < LINES.length; line++) key(Keyboard.KEY_DOWN);
                key(Keyboard.KEY_END);
                type("!");
                require(
                    (DRAFT + "!").equals(state().getString("text")),
                    "The original document must accept input after preview scrolling");
                results.put("typedAfterPreviewScroll", true);
                move(Stage.EDITED_CAPTURE);
            } else if (stage == Stage.EDITED_CAPTURE) {
                if (guiFrames <= actionFrame || !capture("09-edit-after-preview-scroll.png")) return;
                click("attachment.text.expand");
                move(Stage.WIDE_DRAFT);
            } else if (stage == Stage.WIDE_DRAFT) {
                if (guiFrames <= actionFrame) return;
                click("attachment.text.vertical");
                click("attachment.text.field.pixelX");
                HologramMuiProbeInput.key(screen.getScreen(), (char) 1, Keyboard.KEY_A);
                type("16");
                move(Stage.HORIZONTAL_START);
            } else if (stage == Stage.HORIZONTAL_START) {
                if (guiFrames <= actionFrame) return;
                ScrollArea area = preview();
                require(
                    area.getScrollX()
                        .isScrollBarActive(area),
                    "A wide glyph mask should be horizontally scrollable");
                dragPreviewEnd(true);
                move(Stage.HORIZONTAL_END);
            } else if (stage == Stage.HORIZONTAL_END) {
                if (guiFrames <= actionFrame || !atPreviewEnd(true) || !capture("10-horizontal-end.png")) return;
                results.put("horizontalPreviewReachedEnd", true);
                move(Stage.CANCEL);
            } else if (stage == Stage.CANCEL) {
                if (guiFrames <= actionFrame) return;
                click("attachment.text.close");
                move(Stage.REOPEN);
            } else if (stage == Stage.REOPEN) {
                if (state().getBoolean("open") || guiFrames <= actionFrame) return;
                unchanged();
                require(!screen.ui.textBoxes.active(), "Returning from the editor left a placement draft");
                results.put("cancelReturnedToSameBlueprintWithoutWrite", true);
                if (!capture("03-cancelled.png")) return;
                click(tool());
                move(Stage.RETYPE);
            } else if (stage == Stage.RETYPE) {
                if (!available(INPUT) || guiFrames <= actionFrame) return;
                selectMiaoFont();
                if (v8) click("attachment.text.expand");
                move(Stage.RETYPE_INPUT);
            } else if (stage == Stage.RETYPE_INPUT) {
                if (guiFrames <= actionFrame) return;
                click(INPUT);
                typeDraft();
                results.put("observedReopenedDraft", state().getString("text"));
                require(DRAFT.equals(state().getString("text")), "Reopening lost the eight-line document workflow");
                if (v8) click("attachment.text.expand");
                move(Stage.SHAPE);
            } else if (stage == Stage.SHAPE) {
                if (guiFrames <= actionFrame) return;
                if (v8) click("attachment.text.bold");
                click("attachment.text.field.yaw");
                HologramMuiProbeInput.key(screen.getScreen(), (char) 1, Keyboard.KEY_A);
                type("17");
                require("17".equals(state().getString("field.yaw")), "Shape input did not update the production draft");
                click("attachment.text.materials");
                move(Stage.MATERIALS);
            } else if (stage == Stage.MATERIALS) {
                if (guiFrames <= actionFrame) return;
                require(state().getBoolean("materials"), "Material tab did not show its own sheet");
                if (v8) {
                    click("attachment.text.material.wool");
                    click("attachment.text.metadata.14");
                    require(
                        "minecraft:wool".equals(state().getString("field.material"))
                            && "14".equals(state().getString("field.metadata")),
                        "Material sample did not update the draft");
                    replaceField("attachment.text.field.color", "-1");
                    click("attachment.text.generate");
                    move(Stage.INVALID_DYE);
                } else move(Stage.MATERIALS_CAPTURE);
            } else if (stage == Stage.INVALID_DYE) {
                if (guiFrames <= actionFrame || !capture("11-invalid-dye.png")) return;
                require(
                    state().getBoolean("open") && "-1".equals(state().getString("field.color"))
                        && !screen.ui.textBoxes.active()
                        && !available("attachment.preset.skip"),
                    "The negative dye must leave the draft in the original editor");
                results.put("negativeDyeRejected", true);
                replaceField("attachment.text.field.color", "FFFFFF");
                click("attachment.text.color.picker");
                move(Stage.PICKER_HSV);
            } else if (stage == Stage.PICKER_HSV) {
                if (!available("attachment.text.color.hsv")) return;
                click("attachment.text.color.hsv");
                move(Stage.PICKER_CANCEL);
            } else if (stage == Stage.PICKER_CANCEL) {
                if (guiFrames <= actionFrame || !capture("12-picker-hsv.png")) return;
                replaceField("attachment.text.color.hex", "#7FFFFF");
                click("attachment.text.color.cancel");
                move(Stage.PICKER_REOPEN);
            } else if (stage == Stage.PICKER_REOPEN) {
                if (available("attachment.text.color.cancel") || guiFrames <= actionFrame) return;
                require("FFFFFF".equals(state().getString("field.color")), "Cancel changed the material dye");
                results.put("cancelledDyeKeptWhite", true);
                click("attachment.text.color.picker");
                move(Stage.PICKER_RGB);
            } else if (stage == Stage.PICKER_RGB) {
                if (!available("attachment.text.color.rgb")) return;
                click("attachment.text.color.rgb");
                move(Stage.PICKER_APPLY);
            } else if (stage == Stage.PICKER_APPLY) {
                if (guiFrames <= actionFrame || !capture("13-picker-rgb.png")) return;
                replaceField("attachment.text.color.hex", "#4AC2A8");
                click("attachment.text.color.apply");
                move(Stage.DYE_WRITTEN);
            } else if (stage == Stage.DYE_WRITTEN) {
                if (available("attachment.text.color.apply") || guiFrames <= actionFrame) return;
                require(
                    "4AC2A8".equals(state().getString("field.color")),
                    "Applying a focused hex edit lost the new color");
                results.put("appliedDyePreservedHex", true);
                move(Stage.MATERIALS_CAPTURE);
            } else if (stage == Stage.MATERIALS_CAPTURE) {
                if (guiFrames <= actionFrame || !capture("04-materials.png")) return;
                click("attachment.text.generate");
                move(Stage.PRESET);
            } else if (stage == Stage.PRESET) {
                if (available("attachment.preset.skip")) {
                    click("attachment.preset.skip");
                    move(Stage.PLACING);
                } else if (!state().getBoolean("open")) {
                    move(Stage.PLACING);
                }
            } else if (stage == Stage.PLACING) {
                if (!screen.ui.textBoxes.placementReady() || guiFrames <= actionFrame) return;
                unchanged();
                require(
                    screen.ui.textBoxes.choosingPosition(),
                    "A nonempty blueprint must wait for placement position");
                NBTTagCompound attachment = state().getCompoundTag("draft");
                require(
                    DRAFT.equals(attachment.getString("text")) && attachment.getDouble("yaw") == 17,
                    "The native placement draft lost text or shape");
                if (v8) require(
                    attachment.getBoolean("bold") && "minecraft:wool".equals(attachment.getString("material"))
                        && attachment.getInteger("metadata") == 14
                        && attachment.getInteger("color") == 0x4AC2A8,
                    "The native placement draft lost style, material or dye");
                if (!capture("05-native-placement.png")) return;
                results.put("confirmedIntoNativePlacement", true);
                key(Keyboard.KEY_ESCAPE);
                move(Stage.CANCEL_PLACEMENT);
            } else if (stage == Stage.CANCEL_PLACEMENT) {
                if (screen.ui.textBoxes.active()) return;
                unchanged();
                results.put("cancelledPlacementWithoutWrite", true);
                restoreRequested = true;
                move(Stage.RESTORE);
            }
        } catch (Throwable error) {
            if (failure == null) failure = error;
            if (stage == Stage.RESTORE) finish();
            else {
                restoreRequested = true;
                move(Stage.RESTORE);
            }
        }
    }

    private void unchanged() {
        require(
            mc.currentScreen == screen && session.equals(screen.ui.session.state().session)
                && screen.ui.session.revision() == revision
                && screen.ui.session.sequence() == sequence
                && screen.ui.session.state().cells.size() == 3,
            "Blueprint identity, revision or contents changed before placement");
    }

    private void requireExpandedLayout() {
        int[] documentBounds = screen.ui.shell.targetBounds(INPUT);
        int[] styles = screen.ui.shell.targetBounds("attachment.text.font");
        require(
            documentBounds != null && styles != null
                && styles[1] >= documentBounds[1] + documentBounds[3]
                && available("attachment.text.expand")
                && available(GLYPHS)
                && !available("attachment.text.materials")
                && !available("attachment.text.field.pixelX"),
            "Expanded document must stay clear of the style controls and keep its preview and collapse button");
        results.put("expandedDocumentClearOfControls", true);
    }

    private void selectMiaoFont() throws Exception {
        if ("minecraft".equals(
            state().getCompoundTag("definition")
                .getString("font")))
            click("attachment.text.font");
        require(
            "miao".equals(
                state().getCompoundTag("definition")
                    .getString("font")),
            "The paired eight-line document uses Miao Wiki Pixel");
    }

    private ScrollArea preview() {
        return ((AbstractScrollWidget<?, ?>) HologramMuiProbeInput.nativeVisibleWidget(screen, GLYPHS)).getScrollArea();
    }

    private boolean atPreviewEnd(boolean horizontal) {
        ScrollArea area = preview();
        ScrollData axis = horizontal ? area.getScrollX() : area.getScrollY();
        int end = axis.getScrollSize() - axis.getFullVisibleSize(area);
        return end > 0 && axis.getScroll() >= end;
    }

    private void dragPreviewEnd(boolean horizontal) {
        int[] bounds = screen.ui.shell.targetBounds(GLYPHS);
        int right = bounds[0] + bounds[2] - 2, bottom = bounds[1] + bounds[3] - 2;
        int startX = horizontal ? bounds[0] + 2 : right;
        int startY = horizontal ? bottom : bounds[1] + 2;
        HologramMuiProbeInput.press(screen, startX, startY, 0);
        screen.getScreen()
            .getContext()
            .updateState(right, bottom, 0);
        screen.getScreen()
            .onFrameUpdate();
        screen.getScreen()
            .onMouseDrag(0, 250);
        HologramMuiProbeInput.release(screen, right, bottom, 0);
    }

    private void typeDraft() {
        HologramMuiProbeInput.key(screen.getScreen(), (char) 1, Keyboard.KEY_A);
        appendDraftLines(0);
    }

    private void appendDraftLines(int start) {
        for (int line = start; line < LINES.length; line++) {
            if (line != 0) key(Keyboard.KEY_RETURN);
            type(LINES[line]);
        }
        key(Keyboard.KEY_UP);
        key(Keyboard.KEY_DOWN);
        key(Keyboard.KEY_END);
        type("8");
    }

    private void type(String text) {
        for (int index = 0; index < text.length(); index++)
            HologramMuiProbeInput.key(screen.getScreen(), text.charAt(index), Keyboard.KEY_NONE);
    }

    private void replaceField(String target, String text) throws Exception {
        click(target);
        HologramMuiProbeInput.key(screen.getScreen(), (char) 1, Keyboard.KEY_A);
        type(text);
    }

    private void key(int key) {
        HologramMuiProbeInput.key(screen.getScreen(), '\0', key);
    }

    private void click(String key) throws Exception {
        Map<String, Object> hit = new LinkedHashMap<>();
        HologramMuiProbeInput.nativeTarget(screen, key, hit);
        inputs.add(hit);
    }

    private boolean available(String key) {
        return screen.ui.shell.targetBounds(key) != null;
    }

    private String tool() {
        return "control." + (HologramEditorControlIds.TOOLS + screen.ui.tools.commands()
            .index("text"));
    }

    private NBTTagCompound state() {
        return screen.ui.textBoxes.editorState();
    }

    private boolean capture(String name) {
        if (Files.isRegularFile(screenshot(name))) return true;
        pendingScreenshot = name;
        return false;
    }

    private Path screenshot(String name) {
        return output.resolve("screenshots")
            .resolve(name);
    }

    private void move(Stage next) {
        stage = next;
        actionFrame = guiFrames;
        lastStage = System.nanoTime();
        System.out.println("[GTMB-TEXT-EDITOR] " + next);
    }

    private void finish() {
        MinecraftForge.EVENT_BUS.unregister(this);
        FMLCommonHandler.instance()
            .bus()
            .unregister(this);
        try {
            if (mc.currentScreen == screen) mc.displayGuiScreen(null);
            mc.gameSettings.showInventoryAchievementHint = originalInventoryHint;
            Display.setDisplayMode(originalMode);
            mc.resize(originalWidth, originalHeight);
        } catch (Exception error) {
            if (failure == null) failure = error;
        }
        stage = Stage.DONE;
    }

    public boolean done() {
        return stage == Stage.DONE;
    }

    public Throwable failure() {
        return failure;
    }

    public JsonObject report() {
        results.put("runId", runId);
        results.put("v8", v8);
        results.put("cleanupPending", !restored);
        results.put("restored", restored);
        results.put("recoveryClear", restored);
        results.put("input", inputs);
        results.put("renderedGuiFrames", guiFrames);
        results.put(
            "artifact",
            ArtifactIdentity.capture(HologramTextEditorScreen.class)
                .asMap());
        return new Gson().toJsonTree(results)
            .getAsJsonObject();
    }

    private static void require(boolean condition, String reason) {
        if (!condition) throw new IllegalStateException(reason);
    }

    private enum Stage {
        IMPORT,
        EDIT,
        SHORT_PREVIEW,
        EXPANDED,
        TYPED,
        HEIGHT_TEST,
        HEIGHT_REJECTED,
        VERTICAL_ENABLE,
        VERTICAL_START,
        VERTICAL_END,
        EDIT_AFTER_SCROLL,
        EDITED_CAPTURE,
        WIDE_DRAFT,
        HORIZONTAL_START,
        HORIZONTAL_END,
        CANCEL,
        REOPEN,
        RETYPE,
        RETYPE_INPUT,
        SHAPE,
        MATERIALS,
        INVALID_DYE,
        PICKER_HSV,
        PICKER_CANCEL,
        PICKER_REOPEN,
        PICKER_RGB,
        PICKER_APPLY,
        DYE_WRITTEN,
        MATERIALS_CAPTURE,
        PRESET,
        PLACING,
        CANCEL_PLACEMENT,
        RESTORE,
        DONE
    }
}
