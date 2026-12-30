// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.StatCollector;

import org.lwjgl.opengl.GL11;

import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.value.StringValue;
import com.cleanroommc.modularui.widget.ParentWidget;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.miaokatze.gtmb.hologram.HologramPictureBox;
import com.miaokatze.gtmb.hologram.HologramTextBox;
import com.miaokatze.miaoui.core.UiBehaviors;

import codegt.mui2.v7.modules.CompactStudioFrame;
import codegt.mui2.v7.modules.StatusFooterDock;

/** Local image catalog and material-pixel proof sheet, sharing the existing attachment placement intent. */
final class HologramPictureEditorScreen extends HologramAttachmentEditor {

    private final HologramUiModules ui;
    private final boolean tutorial;
    private final String tutorialFilename;
    private final HologramTextBox original;
    private HologramPictureBox source;
    private final Path folder = Minecraft.getMinecraft().mcDataDir.toPath()
        .resolve("MiaoBlueprintPicture");
    private final List<String> files = new ArrayList<>();
    private final Map<String, StringValue> values = new LinkedHashMap<>();
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(
        1,
        1,
        0,
        TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(1),
        task -> {
            Thread thread = new Thread(task, "GTMB picture conversion");
            thread.setDaemon(true);
            return thread;
        },
        new ThreadPoolExecutor.DiscardOldestPolicy());
    private boolean filters, keepAspect, removeBackground, dither, loading;
    private volatile boolean closed;
    private int page, palette, filter;
    private long generation, previewGeneration;
    private String notice = "";
    private String previewSignature = "";
    private byte[] preview;
    private final HologramPictureTexture previewTexture = new HologramPictureTexture();
    private HologramPictureBox previewPicture;

    HologramPictureEditorScreen(HologramUiModules ui, HologramTextBox value) {
        super(ui, "picture", studioWidth(ui.host.parent().width), studioHeight(ui));
        this.ui = ui;
        tutorial = ui.session.isTutorial();
        tutorialFilename = tutorial ? ui.session.state().data.getString("tutorialPictureFilename") : "";
        original = value;
        source = value.picture == null ? new HologramPictureBox() : value.picture;
        keepAspect = source.keepAspect;
        removeBackground = source.removeBackground;
        dither = source.dither;
        palette = source.palette;
        filter = source.filter;
        value("shortSide", source.shortSide);
        value("width", source.width);
        value("height", source.height);
        value("pixel", value.pixelX);
        value("thickness", value.thickness);
        value("brightness", source.brightness);
        value("contrast", source.contrast);
        value("saturation", source.saturation);
        value("tolerance", source.backgroundTolerance);
    }

    @Override
    boolean retainAttachmentEditor(HologramState next) {
        return ui.textBoxes.retainEditor(next);
    }

    private static int studioWidth(int width) {
        return Math.max(340, Math.min(528, width - (width >= 560 ? 80 : 12)));
    }

    private static int studioHeight(HologramUiModules ui) {
        int available = ui.host.parent().height;
        if (ui.session.isTutorial()) available -= HologramEditorTutorialOverlay.RESERVED_HEIGHT;
        return Math.max(226, Math.min(286, available - (available >= 330 ? 54 : 12)));
    }

    @Override
    protected void buildPanel() {
        int width = editorWidth(), height = editorHeight();
        int catalogWidth = width < 480 ? 124 : 138, bodyY = 32, bodyHeight = height - 63;
        int settingsX = catalogWidth + 13, settingsWidth = width - settingsX - 8;
        int rasterHeight = bodyHeight - 110;
        var skin = HologramEditorTheme.SKIN;
        panel().disableThemeBackground(true)
            .background(CompactStudioFrame.floatingBackdrop(skin));
        panel().child(
            HologramMuiTheme.label(() -> headerTitle(tr("title")), 9, 5, width - 46, 14, HologramMuiTheme.TITLE));
        panel().child(catalog(catalogWidth, bodyHeight).pos(8, bodyY));
        panel().child(
            new PixelPreview().name("gtmb-picture-raster")
                .pos(settingsX, bodyY)
                .size(settingsWidth, rasterHeight)
                .background(HologramMuiTheme.PANEL));
        int tabsY = bodyY + rasterHeight + 3, half = (settingsWidth - 3) / 2;
        panel().child(
            target(
                "dimensions",
                key(() -> tr("dimensions"), () -> filters = false, () -> !filters).pos(settingsX, tabsY)
                    .size(half, 17)));
        panel().child(
            target(
                "filters",
                key(() -> tr("filters"), () -> filters = true, () -> filters).pos(settingsX + half + 3, tabsY)
                    .size(settingsWidth - half - 3, 17)));
        addProperties(settingsX, tabsY + 20, settingsWidth);
        addFooter(width, height);
        refresh();
    }

    private ParentWidget<?> catalog(int width, int height) {
        ParentWidget<?> catalog = new ParentWidget<>().size(width, height)
            .background(HologramMuiTheme.PANEL);
        int half = (width - 13) / 2, refreshX = 8 + half;
        catalog.child(
            HologramMuiTheme.label(() -> tr("files", files.size()), 7, 3, width - 14, 13, HologramMuiTheme.TITLE)
                .tooltipBuilder(
                    t -> t.addLine(
                        folder.toAbsolutePath()
                            .toString())));
        catalog.child(HologramMuiTheme.button(() -> tr("presets"), 5, 17, half, 16, this::openPresets));
        catalog.child(
            target(
                "refresh",
                HologramMuiTheme.button(() -> tr("refresh"), refreshX, 17, width - refreshX - 5, 16, this::refresh)));
        int rowHeight = (height - 55) / 9;
        for (int i = 0; i < 9; i++) {
            final int row = i;
            ButtonWidget<?> file = HologramEditorNativeTheme.rowButton(
                () -> filename(row),
                null,
                () -> load(filename(row)),
                () -> !loading,
                () -> source.filename.equals(filename(row)));
            ParentWidget<?> rowPanel = new ParentWidget<>().pos(5, 36 + i * rowHeight)
                .size(width - 10, rowHeight)
                .setEnabledIf(w -> !filename(row).isEmpty());
            rowPanel.child(
                target(
                    "file." + row,
                    file.sizeRel(1f)
                        .tooltipBuilder(t -> t.addLine(filename(row)))));
            catalog.child(rowPanel);
        }
        catalog.child(
            HologramMuiTheme.label(() -> tr("folder"), 7, 38, width - 14, height - 62, HologramMuiTheme.MUTED)
                .textAlign(Alignment.TopLeft)
                .setEnabledIf(w -> files.isEmpty()));
        int y = height - 19;
        catalog.child(HologramMuiTheme.button(() -> "‹", 5, y, 18, 15, () -> page = Math.max(0, page - 1)));
        catalog.child(
            HologramMuiTheme
                .label(
                    () -> (page + 1) + " / " + Math.max(1, (files.size() + 8) / 9),
                    25,
                    y,
                    width - 50,
                    15,
                    HologramMuiTheme.MUTED)
                .textAlign(Alignment.Center));
        catalog.child(
            HologramMuiTheme.button(
                () -> "›",
                width - 23,
                y,
                18,
                15,
                () -> page = Math.min(Math.max(0, (files.size() - 1) / 9), page + 1)));
        return catalog;
    }

    private ButtonWidget<?> key(Supplier<String> label, Runnable action, BooleanSupplier selected) {
        return HologramEditorNativeTheme.button(label, null, action, () -> true, selected, false);
    }

    private void addProperties(int x, int y, int width) {
        int column = (width - 10) / 3;
        int middle = column + 5, right = 2 * middle;
        ParentWidget<?> dimensions = new ParentWidget<>().pos(x, y)
            .size(width, 88)
            .setEnabledIf(w -> !filters);
        field(dimensions, "shortSide", 0, 0, column, () -> keepAspect);
        field(dimensions, "width", middle, 0, column, () -> !keepAspect);
        field(dimensions, "height", right, 0, column, () -> !keepAspect);
        dimensions.child(
            HologramMuiTheme.label(() -> axis("width"), middle, 11, column, 16, HologramMuiTheme.MUTED)
                .setEnabledIf(w -> keepAspect));
        dimensions.child(
            HologramMuiTheme.label(() -> axis("height"), right, 11, column, 16, HologramMuiTheme.MUTED)
                .setEnabledIf(w -> keepAspect));
        field(dimensions, "pixel", 0, 28, column, () -> true);
        field(dimensions, "thickness", middle, 28, column, () -> true);
        dimensions.child(HologramMuiTheme.label(() -> tr("palette"), right, 28, column, 11, HologramMuiTheme.MUTED));
        dimensions.child(
            HologramMuiTheme
                .button(
                    () -> tr("palette" + palette),
                    right,
                    39,
                    column,
                    16,
                    () -> palette = (palette + 1) % HologramPictureBox.PALETTE_NAMES.length)
                .tooltipBuilder(
                    tooltip -> tooltip.addLine(
                        tr(palette == HologramPictureBox.DEFAULT_PALETTE ? "palette3_help" : "palette" + palette)))
                .tooltipAutoUpdate(true));
        int half = (width - 4) / 2;
        dimensions.child(
            key(() -> tr("keepAspect"), this::toggleAspect, () -> keepAspect).pos(0, 61)
                .size(half, 17));
        dimensions.child(
            key(() -> tr("dither"), () -> dither = !dither, () -> dither).pos(half + 4, 61)
                .size(half, 17));
        panel().child(dimensions);

        ParentWidget<?> effects = new ParentWidget<>().pos(x, y)
            .size(width, 88)
            .setEnabledIf(w -> filters);
        field(effects, "brightness", 0, 0, column, () -> true);
        field(effects, "contrast", middle, 0, column, () -> true);
        field(effects, "saturation", right, 0, column, () -> true);
        effects.child(
            target(
                "filter",
                HologramMuiTheme.button(
                    () -> tr("filter", tr("filter" + filter)),
                    0,
                    34,
                    half,
                    17,
                    () -> filter = (filter + 1) % HologramPictureBox.FILTER_NAMES.length)));
        effects.child(
            target(
                "removeBackground",
                key(() -> tr("removeBackground"), () -> removeBackground = !removeBackground, () -> removeBackground)
                    .pos(half + 4, 34)
                    .size(half, 17)));
        field(effects, "tolerance", 0, 55, half, () -> removeBackground);
        effects.child(
            HologramMuiTheme.label(() -> tr("cutoutHint"), half + 4, 55, half, 28, HologramMuiTheme.MUTED)
                .textAlign(Alignment.TopLeft));
        panel().child(effects);
    }

    private void field(ParentWidget<?> panel, String key, int x, int y, int width, BooleanSupplier enabled) {
        panel.child(HologramMuiTheme.label(() -> tr(key), x, y, width, 11, HologramMuiTheme.MUTED));
        panel.child(
            target("field." + key, HologramMuiTheme.textField(values.get(key), x, y + 11, width, 16, 6))
                .setEnabledIf(w -> enabled.getAsBoolean()));
    }

    private String axis(String key) {
        if (previewPicture == null) return values.get(key)
            .getStringValue() + " px";
        return ("width".equals(key) ? previewPicture.width : previewPicture.height) + " px";
    }

    private void addFooter(int width, int height) {
        int w = width - 16, right = w - 4, acceptWidth = width < 480 ? 98 : 112;
        StatusFooterDock footer = new StatusFooterDock(HologramEditorTheme.SKIN, "gtmb-picture-status")
            .message(() -> notice)
            .actionReserveWidth(acceptWidth + 64)
            .pos(8, height - 27)
            .size(w, 22);
        footer.tooltipBuilder(t -> { if (!notice.isEmpty()) t.addLine(notice); })
            .tooltipAutoUpdate(true);
        footer.child(
            HologramMuiTheme.button(() -> tr("back"), right - acceptWidth - 52, 3, 48, 16, this::returnToWorkbench));
        footer.child(
            target(
                "generate",
                HologramMuiTheme.primaryButton(
                    () -> loading ? tr("loading") : ui.session.state().cells.isEmpty() ? tr("create") : tr("place"),
                    right - acceptWidth,
                    3,
                    acceptWidth,
                    16,
                    this::confirm)));
        panel().child(footer);
    }

    private static String tr(String key, Object... args) {
        return StatCollector.translateToLocalFormatted("gtmb.hologram.picture_editor." + key, args);
    }

    private void value(String key, int initial) {
        values.put(key, new StringValue(Integer.toString(initial)));
    }

    private int number(String key) {
        return Integer.parseInt(
            values.get(key)
                .getStringValue());
    }

    private String filename(int row) {
        int at = page * 9 + row;
        return at >= files.size() ? "" : files.get(at);
    }

    private void toggleAspect() {
        if (keepAspect) try {
            HologramPictureBox current = settings();
            values.get("width")
                .setStringValue(Integer.toString(current.width));
            values.get("height")
                .setStringValue(Integer.toString(current.height));
        } catch (java.io.IOException | IllegalArgumentException invalidInput) {
            // Expected degradation: mid-edit numeric fields may be blank or out of range while toggling aspect lock.
        }
        keepAspect = !keepAspect;
    }

    private void refresh() {
        if (loading) return;
        loading = true;
        long token = ++generation;
        worker.execute(() -> {
            try {
                List<String> names = tutorial ? tutorialFilename.isEmpty() ? java.util.Collections.emptyList()
                    : java.util.Collections.singletonList(tutorialFilename) : HologramPictureFiles.scan(folder);
                main(() -> {
                    if (token != generation || closed) return;
                    files.clear();
                    files.addAll(names);
                    page = 0;
                    loading = false;
                    if (source.source.length == 0 && !files.isEmpty()) load(files.get(0));
                    else notice = names.isEmpty() ? "" : tr("choose", files.size());
                });
            } catch (Exception failure) {
                failed(token, failure);
            }
        });
    }

    private void load(String filename) {
        if (loading || filename.isEmpty()) return;
        if (tutorial && !tutorialFilename.equals(filename)) return;
        loading = true;
        long token = ++generation;
        ++previewGeneration;
        notice = tr("reading", filename);
        worker.getQueue()
            .clear();
        worker.execute(() -> {
            try {
                HologramPictureBox image = HologramPictureFiles.load(folder, filename);
                main(() -> {
                    if (token != generation || closed) return;
                    source = image;
                    loading = false;
                    previewSignature = "";
                    notice = tr("loaded", filename);
                });
            } catch (Exception failure) {
                failed(token, failure);
            }
        });
    }

    private HologramPictureBox settings() throws java.io.IOException {
        HologramPictureBox result = new HologramPictureBox();
        result.filename = source.filename;
        result.originalWidth = source.originalWidth;
        result.originalHeight = source.originalHeight;
        result.sourceWidth = source.sourceWidth;
        result.sourceHeight = source.sourceHeight;
        result.source = source.source;
        result.keepAspect = keepAspect;
        result.shortSide = number("shortSide");
        if (keepAspect) {
            result.resizeShortSide(result.shortSide);
            values.get("width")
                .setStringValue(Integer.toString(result.width));
            values.get("height")
                .setStringValue(Integer.toString(result.height));
        } else {
            result.width = number("width");
            result.height = number("height");
        }
        result.palette = palette;
        result.filter = filter;
        result.brightness = number("brightness");
        result.contrast = number("contrast");
        result.saturation = number("saturation");
        result.backgroundTolerance = number("tolerance");
        result.removeBackground = removeBackground;
        result.dither = dither;
        result.validate();
        return result;
    }

    private void confirm() {
        if (loading || closed) return;
        try {
            HologramTextBox draft = new HologramTextBox();
            draft.id = original.id;
            draft.x = original.x;
            draft.y = original.y;
            draft.z = original.z;
            draft.yaw = original.yaw;
            draft.pitch = original.pitch;
            draft.roll = original.roll;
            draft.turns = original.turns.clone();
            draft.picture = settings();
            draft.pixelX = draft.pixelY = number("pixel");
            draft.thickness = number("thickness");
            draft.validate();
            HologramAttachmentPresetDialogs.confirm(
                this,
                true,
                com.miaokatze.gtmb.hologram.HologramAttachmentPresets.settings(draft),
                () -> place(draft));
        } catch (Exception failure) {
            notice = message(failure);
        }
    }

    private void place(HologramTextBox draft) {
        try {
            ui.textBoxes.begin(draft);
            returnToWorkbench();
        } catch (java.io.IOException failure) {
            notice = failure.getMessage();
        }
    }

    private void openPresets() {
        HologramAttachmentPresetDialogs.open(this, true, settings -> {
            try {
                HologramTextBox base = new HologramTextBox();
                base.id = original.id;
                base.picture = source;
                HologramTextBox applied = com.miaokatze.gtmb.hologram.HologramAttachmentPresets.apply(base, settings);
                HologramPictureBox picture = applied.picture;
                keepAspect = picture.keepAspect;
                removeBackground = picture.removeBackground;
                dither = picture.dither;
                palette = picture.palette;
                filter = picture.filter;
                String[] keys = { "shortSide", "width", "height", "pixel", "thickness", "brightness", "contrast",
                    "saturation", "tolerance" };
                int[] numbers = { picture.shortSide, picture.width, picture.height, applied.pixelX, applied.thickness,
                    picture.brightness, picture.contrast, picture.saturation, picture.backgroundTolerance };
                for (int i = 0; i < keys.length; i++) values.get(keys[i])
                    .setStringValue(Integer.toString(numbers[i]));
                previewSignature = "";
                notice = tr("presetApplied");
            } catch (java.io.IOException failure) {
                throw new IllegalArgumentException(failure.getMessage(), failure);
            }
        });
    }

    private void failed(long token, Exception failure) {
        String message = message(failure);
        main(() -> {
            if (!closed && token == generation) {
                loading = false;
                notice = message;
            }
        });
    }

    String tutorialPictureTarget(String filename) {
        if (!ui.session.isTutorial() || loading) return "";
        int index = files.indexOf(filename);
        if (index < 0) return "";
        page = index / 9;
        return "attachment.picture.file." + index % 9;
    }

    @Override
    NBTTagCompound editorState() {
        NBTTagCompound state = new NBTTagCompound();
        state.setTag("definition", original.write());
        state.setTag("source", source.write());
        state.setBoolean("filters", filters);
        state.setBoolean("keepAspect", keepAspect);
        state.setBoolean("removeBackground", removeBackground);
        state.setBoolean("dither", dither);
        state.setInteger("palette", palette);
        state.setInteger("filter", filter);
        state.setInteger("page", page);
        state.setBoolean("loading", loading);
        state.setBoolean("previewReady", preview != null && previewPicture != null);
        state.setString("filename", source.filename);
        for (Map.Entry<String, StringValue> entry : values.entrySet()) state.setString(
            "field." + entry.getKey(),
            entry.getValue()
                .getStringValue());
        return state;
    }

    @Override
    void restoreEditorState(NBTTagCompound state) {
        try {
            NBTTagCompound savedSource = state.getCompoundTag("source");
            source = savedSource.getIntArray("source").length == 0 ? new HologramPictureBox()
                : HologramPictureBox.read(savedSource);
        } catch (java.io.IOException failure) {
            notice = failure.getMessage();
        }
        filters = state.getBoolean("filters");
        keepAspect = state.getBoolean("keepAspect");
        removeBackground = state.getBoolean("removeBackground");
        dither = state.getBoolean("dither");
        palette = state.getInteger("palette");
        filter = state.getInteger("filter");
        page = state.getInteger("page");
        for (Map.Entry<String, StringValue> entry : values.entrySet())
            if (state.hasKey("field." + entry.getKey())) entry.getValue()
                .setStringValue(state.getString("field." + entry.getKey()));
        previewSignature = "";
    }

    private static String message(Exception failure) {
        return failure.getMessage() == null ? "图片参数无效，请检查后重试" : failure.getMessage();
    }

    @Override
    protected void onMuiActionFailure(RuntimeException failure) {
        notice = message(failure);
    }

    private static void main(Runnable callback) {
        Minecraft.getMinecraft()
            .func_152344_a(callback);
    }

    @Override
    protected void onMuiClose() {
        closed = true;
        previewTexture.clear();
        generation++;
        worker.shutdownNow();
    }

    private final class PixelPreview extends com.cleanroommc.modularui.widget.Widget<PixelPreview> {

        @Override
        public void draw(com.cleanroommc.modularui.screen.viewport.ModularGuiContext context,
            com.cleanroommc.modularui.theme.WidgetThemeEntry<?> theme) {
            String signature = generation + ":" + keepAspect + removeBackground + dither + palette + ":" + filter;
            for (StringValue value : values.values()) signature += ":" + value.getStringValue();
            if (!loading && !closed && source.source.length > 0 && !signature.equals(previewSignature)) {
                previewSignature = signature;
                long token = ++previewGeneration;
                try {
                    HologramPictureBox candidate = settings();
                    worker.execute(() -> {
                        try {
                            byte[] pixels = candidate.rasterize();
                            main(() -> {
                                if (!closed && token == previewGeneration) {
                                    preview = pixels;
                                    previewPicture = candidate;
                                }
                            });
                        } catch (Exception failure) {
                            main(() -> {
                                if (!closed && token == previewGeneration) {
                                    preview = null;
                                    notice = message(failure);
                                }
                            });
                        }
                    });
                } catch (Exception failure) {
                    preview = null;
                    notice = message(failure);
                }
            }
            net.minecraft.client.gui.FontRenderer font = Minecraft.getMinecraft().fontRenderer;
            String title = previewPicture == null ? tr("preview")
                : tr("previewSize", previewPicture.width, previewPicture.height);
            font.drawString(title, 8, 6, HologramEditorTheme.TITLE);
            int viewWidth = getArea().width - 16;
            int viewHeight = getArea().height - 24;
            if (source.source.length == 0) {
                HologramEditorTheme.INPUT.draw(context, 8, 18, viewWidth, viewHeight, theme.getTheme());
                UiBehaviors.drawFittedSingleLine(
                    tr("previewEmpty"),
                    12,
                    18,
                    viewWidth - 8,
                    viewHeight,
                    HologramEditorTheme.MUTED,
                    false,
                    Alignment.Center,
                    false);
                return;
            }
            GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
            try {
                GL11.glDisable(GL11.GL_TEXTURE_2D);
                GL11.glDisable(GL11.GL_DEPTH_TEST);
                Tessellator t = Tessellator.instance;
                t.startDrawingQuads();
                for (int y = 18; y < viewHeight + 18; y += 10) for (int x = 8; x < viewWidth + 8; x += 10) {
                    t.setColorOpaque_I(((x / 10 + y / 10) & 1) == 0 ? 0x35414a : 0x253039);
                    quad(t, x, y, Math.min(10, 8 + viewWidth - x), Math.min(10, 18 + viewHeight - y));
                }
                t.draw();
                if (preview != null && previewPicture != null) {
                    double scale = Math
                        .min(viewWidth / (double) previewPicture.width, viewHeight / (double) previewPicture.height);
                    double left = 8 + (viewWidth - previewPicture.width * scale) / 2,
                        top = 18 + (viewHeight - previewPicture.height * scale) / 2;
                    double width = previewPicture.width * scale, height = previewPicture.height * scale;
                    previewTexture.update(previewPicture, preview);
                    previewTexture.bind();
                    GL11.glEnable(GL11.GL_TEXTURE_2D);
                    GL11.glEnable(GL11.GL_BLEND);
                    GL11.glBlendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
                    t.startDrawingQuads();
                    t.setColorOpaque_I(0xffffff);
                    t.addVertexWithUV(left, top + height, 0, 0, 1);
                    t.addVertexWithUV(left + width, top + height, 0, 1, 1);
                    t.addVertexWithUV(left + width, top, 0, 1, 0);
                    t.addVertexWithUV(left, top, 0, 0, 0);
                    t.draw();
                }
            } finally {
                GL11.glPopAttrib();
            }
        }
    }

    private static void quad(Tessellator t, double x, double y, double width, double height) {
        t.addVertex(x, y + height, 0);
        t.addVertex(x + width, y + height, 0);
        t.addVertex(x + width, y, 0);
        t.addVertex(x, y, 0);
    }
}
