// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.awt.Point;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.StatCollector;

import com.cleanroommc.modularui.api.widget.Interactable;
import com.cleanroommc.modularui.drawable.GuiDraw;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.screen.viewport.LocatedWidget;
import com.cleanroommc.modularui.screen.viewport.ModularGuiContext;
import com.cleanroommc.modularui.theme.WidgetThemeEntry;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.value.ObjectValue;
import com.cleanroommc.modularui.value.StringValue;
import com.cleanroommc.modularui.widget.ParentWidget;
import com.cleanroommc.modularui.widget.ScrollWidget;
import com.cleanroommc.modularui.widget.Widget;
import com.cleanroommc.modularui.widget.scroll.HorizontalScrollData;
import com.cleanroommc.modularui.widget.scroll.ScrollArea;
import com.cleanroommc.modularui.widget.scroll.VerticalScrollData;
import com.cleanroommc.modularui.widgets.Dialog;
import com.cleanroommc.modularui.widgets.ItemDisplayWidget;
import com.cleanroommc.modularui.widgets.textfield.TextEditorWidget;
import com.miaokatze.gtmb.hologram.HologramPictureBox;
import com.miaokatze.gtmb.hologram.HologramTextBox;
import com.miaokatze.miaoui.core.UiBehaviors;
import com.miaokatze.miaoui.skin.BuiltinSkins;
import com.miaokatze.miaoui.skin.UiSkin;
import com.miaokatze.miaoui.skin.V8Skins;
import com.miaokatze.miaoui.widget.MiaoButton;
import com.miaokatze.miaoui.widget.MiaoDraw;
import com.miaokatze.miaoui.widget.MiaoNavigation.MiaoFolderTabs;

import codegt.mui2.v7.modules.CompactStudioFrame;
import codegt.mui2.v7.modules.V8ControlSurfaces;
import codegt.mui2.v7.modules.V8ControlSurfaces.Surface;

/** Multiline document input with two compact property sheets; changes remain local until placement confirmation. */
final class HologramTextEditorScreen extends HologramAttachmentEditor {

    private static final String[] FONTS = { "minecraft", "miao", "fusion", "dejavu", "dejavu_serif" };
    private static final int[] COLORS = { 0xf0f0f0, 0xf9801d, 0xc74ebd, 0x70b9da, 0xfed83d, 0x80c71f, 0xf38baa,
        0x474f52, 0x9d9d97, 0x169c9c, 0x8932b8, 0x3c44aa, 0x835432, 0x5e7c16, 0xb02e26, 0x1d1d21 };
    private static final int INSET = 8, GAP = 4;
    private static final Pattern HEX_COLOR = Pattern.compile("[0-9A-Fa-f]{1,6}");
    private final HologramUiModules ui;
    private final UiSkin.Context skin = new UiSkin.Context(V8Skins.of(BuiltinSkins.NEKO));
    private final boolean editing;
    private HologramTextBox text;
    private final Map<String, StringValue> values = new LinkedHashMap<>();
    private final Document document;
    private boolean materials, expanded;
    private String notice = "";

    HologramTextEditorScreen(HologramUiModules ui, HologramTextBox text) {
        super(ui, "text", studioWidth(ui.host.parent().width), studioHeight(ui));
        this.ui = ui;
        this.text = text;
        NBTTagCompound selected = ui.textBoxes.selectedDefinition();
        editing = selected != null && text.id.equals(selected.getString("id"));
        document = new Document(text.text);
        value("material", text.material);
        value("metadata", Integer.toString(text.metadata));
        value("color", hex(text.color));
    }

    private static int studioWidth(int width) {
        return Math.max(340, Math.min(524, width - (width >= 560 ? 80 : 12)));
    }

    private static int studioHeight(HologramUiModules ui) {
        int height = ui.host.parent().height;
        if (ui.session.isTutorial()) height -= HologramEditorTutorialOverlay.RESERVED_HEIGHT;
        return Math.max(220, Math.min(286, height - (height >= 330 ? 54 : 12)));
    }

    static String tr(String key) {
        return StatCollector.translateToLocal("gtmb.hologram.text_editor." + key);
    }

    @Override
    boolean retainAttachmentEditor(HologramState next) {
        return ui.textBoxes.retainEditor(next);
    }

    @Override
    protected void buildPanel() {
        ModularPanel panel = panel();
        skin.attachPanel(panel);
        panel.disableThemeBackground(true)
            .background(CompactStudioFrame.floatingBackdrop(skin));
        int width = editorWidth();
        int height = editorHeight();
        int inner = width - INSET * 2;
        boolean compact = width < 480 || height < 270;
        int documentWidth = inner * 59 / 100, documentHeight = compact ? 54 : 84;
        int stageY = 23, styleY = stageY + documentHeight + 3, styleHeight = 17;
        int glyphX = INSET + documentWidth + GAP, glyphWidth = width - INSET - glyphX;
        int tabY = styleY + styleHeight + GAP, tabHeight = 16, sheetY = tabY + tabHeight;
        int footerY = height - 24, sheetHeight = footerY - sheetY - 6;

        panel.child(MiaoDraw.canvas((context, w, h, theme) -> {
            GuiDraw.drawRect(
                0,
                0,
                w,
                h,
                skin.skin()
                    .palette()
                    .iconTintAccent());
            GuiDraw.drawBorderInsideXYWH(
                0,
                0,
                w,
                h,
                skin.skin()
                    .palette()
                    .textTitle());
        })
            .pos(8, 6)
            .size(6));
        panel.child(label(() -> tr("title"), 18, 3, width - 168, 14));
        ParentWidget<?> styles = new ParentWidget<>().pos(INSET, styleY)
            .size(documentWidth, styleHeight);
        addStyles(styles, documentWidth, styleHeight, compact);
        panel.child(styles);
        panel.child(
            CompactStudioFrame.sectionMat(skin, "gtmb-text-glyph-stage", null, null)
                .pos(glyphX, stageY)
                .size(glyphWidth, styleY + styleHeight - stageY));
        panel.child(MiaoDraw.canvas((context, w, h, theme) -> {
            V8ControlSurfaces.texture(skin, Surface.CARD)
                .draw(context, 0, 0, w, h, theme);
            UiBehaviors.drawFittedSingleLine(
                tr("glyphs"),
                4,
                0,
                w - 8,
                h,
                skin.skin()
                    .palette()
                    .textTitle(),
                false,
                Alignment.CenterLeft,
                false);
        })
            .pos(glyphX + 4, stageY + 3)
            .size(glyphWidth - 8, 12));
        int previewWidth = glyphWidth - 8, previewHeight = styleY + styleHeight - stageY - 21;
        GlyphViewport glyphs = new GlyphViewport(previewWidth, previewHeight);
        panel.child(
            target(
                "glyphs",
                glyphs.name("gtmb-text-glyphs")
                    .pos(glyphX + 4, stageY + 16)));
        Supplier<String> feedback = () -> feedback(glyphs.font.error);
        panel.child(
            HologramEditorNativeTheme.label(
                feedback,
                skin.skin()
                    .palette()
                    .statusError())
                .name("gtmb-text-feedback")
                .textAlign(Alignment.TopLeft)
                .padding(5, 4)
                .pos(glyphX + 4, stageY + 16)
                .size(previewWidth, previewHeight)
                .background(V8ControlSurfaces.texture(skin, Surface.INSET))
                .setEnabledIf(
                    widget -> !feedback.get()
                        .isEmpty()));

        MiaoFolderTabs tabs = new MiaoFolderTabs(skin, () -> materials ? 1 : 0, index -> materials = index == 1)
            .addTab("gtmb-text-shape-tab", () -> tr("shape"), null)
            .addTab("gtmb-text-sheet", () -> tr("materials"), null)
            .pos(INSET, tabY)
            .size(compact ? inner : 220, tabHeight)
            .setEnabledIf(widget -> !expanded);
        target(
            "materials",
            tabs.getChildren()
                .get(1));
        panel.child(tabs);
        ParentWidget<?> sheet = new ParentWidget<>().pos(INSET, sheetY)
            .size(inner, sheetHeight)
            .background(V8ControlSurfaces.texture(skin, Surface.CARD))
            .setEnabledIf(widget -> !expanded);
        ParentWidget<?> shape = new ParentWidget<>().pos(5, 4)
            .size(inner - 10, sheetHeight - 8)
            .setEnabledIf(widget -> !materials);
        ParentWidget<?> material = new ParentWidget<>().pos(5, 4)
            .size(inner - 10, sheetHeight - 8)
            .setEnabledIf(widget -> materials);
        buildShape(shape, inner - 10, compact);
        buildMaterials(material, inner - 10, sheetHeight - 8);
        panel.child(
            sheet.child(shape)
                .child(material));
        int footerWidth = (inner - GAP * 2) / 3;
        panel.child(
            button("back", () -> tr("back"), this::returnToWorkbench).pos(INSET, footerY)
                .size(footerWidth, 18));
        panel.child(
            button("presets", () -> tr("presets"), this::openPresets).pos(INSET + footerWidth + GAP, footerY)
                .size(footerWidth, 18));
        panel.child(
            target(
                "generate",
                button("generate", this::generateLabel, this::confirm).variant(MiaoButton.Variant.SUCCESS)
                    .pos(INSET + (footerWidth + GAP) * 2, footerY)
                    .size(inner - (footerWidth + GAP) * 2, 18)));
        // The narrow editor keeps one document and makes the lower controls yield while it expands.
        V8ControlSurfaces.skinInput(skin, document);
        document.setTextAlignment(Alignment.TopLeft)
            .padding(5, 3);
        int expandedHeight = Math.min(height - 76, 108);
        panel.child(
            target(
                "input",
                document.name("gtmb-text-document")
                    .pos(INSET, stageY)
                    .size(documentWidth, documentHeight)));
        if (compact) panel.child(
            target(
                "expand",
                button(
                    "expand",
                    () -> expanded ? "▴" : "▾",
                    () -> toggleDocument(documentWidth, documentHeight, expandedHeight, styles, styleY))
                        .pos(INSET + documentWidth - 16, stageY + 2)
                        .size(14, 13)
                        .tooltipBuilder(tooltip -> tooltip.addLine(tr(expanded ? "collapse" : "expand")))
                        .tooltipAutoUpdate(true)));
    }

    @Override
    protected void buildFloatingHeader(ModularPanel panel, boolean lessonEntry) {
        int width = editorWidth();
        addTitleDrag(panel, width - (lessonEntry ? 148 : 23), 19);
        if (lessonEntry) panel.child(
            target(
                "tutorial",
                button(
                    "tutorial",
                    () -> ui.tutorial.attachmentLessonLabel(false),
                    () -> deferAction(() -> ui.tutorial.startAttachmentLesson(false))).pos(width - 144, 2)
                        .size(120, 15)
                        .tooltipBuilder(tooltip -> tooltip.addLine(tr("tutorial_help")))));
        panel.child(
            target(
                "close",
                button("close", () -> "", this::returnToWorkbench).variant(MiaoButton.Variant.TOOL_SQUARE)
                    .icon("close")
                    .pos(width - 20, 1)
                    .size(16)
                    .tooltipBuilder(tooltip -> tooltip.addLine(tr("back_help")))));
    }

    private void toggleDocument(int width, int collapsedHeight, int expandedHeight, ParentWidget<?> styles,
        int styleY) {
        boolean focused = document.isFocused();
        document.retainCaret = focused;
        expanded = !expanded;
        document.size(width, expanded ? expandedHeight : collapsedHeight);
        styles.pos(INSET, styleY + (expanded ? expandedHeight - collapsedHeight : 0));
        panel().scheduleResize();
        if (focused) deferAction(
            () -> document.getContext()
                .focus(LocatedWidget.of(document)));
    }

    private void addStyles(ParentWidget<?> row, int width, int height, boolean compact) {
        int fontWidth = compact ? 96 : 108;
        row.child(
            target(
                "font",
                button("font", this::fontName, this::cycleFont).pos(0, 0)
                    .size(fontWidth, height)));
        int x = fontWidth + GAP, remaining = width - fontWidth - GAP * 3;
        int boldWidth = remaining / 3, underlineWidth = remaining / 3;
        int bold = styleCaptionWidth("bold"), underline = styleCaptionWidth("underline");
        int preferred = bold + underline + styleCaptionWidth("vertical");
        boolean captions = !compact && remaining >= preferred;
        if (captions) {
            boldWidth = remaining * bold / preferred;
            underlineWidth = remaining * underline / preferred;
        }
        addStyle(row, "bold", captions ? "" : "B", () -> text.bold, () -> text.bold = !text.bold, x, boldWidth, height);
        x += boldWidth + GAP;
        addStyle(
            row,
            "underline",
            captions ? "" : "U",
            () -> text.underline,
            () -> text.underline = !text.underline,
            x,
            underlineWidth,
            height);
        x += underlineWidth + GAP;
        addStyle(
            row,
            "vertical",
            captions ? "" : "↕",
            () -> text.vertical,
            () -> text.vertical = !text.vertical,
            x,
            width - x,
            height);
    }

    private int styleCaptionWidth(String key) {
        return ui.host.minecraft().fontRenderer.getStringWidth(tr(key)) + 17;
    }

    private void addStyle(ParentWidget<?> row, String name, String glyph, BooleanSupplier selected, Runnable action,
        int x, int width, int height) {
        row.child(
            target(
                name,
                new CompactStudioFrame.InlineStyleToggle(
                    skin,
                    "gtmb-text-" + name,
                    glyph,
                    () -> glyph.isEmpty() ? tr(name) : "",
                    selected,
                    action).pos(x, 0)
                        .size(width, height)
                        .tooltipBuilder(tooltip -> tooltip.addLine(tr(name)))));
    }

    private void buildShape(ParentWidget<?> shape, int width, boolean compact) {
        int column = (width + GAP) / 5;
        int fieldWidth = column - GAP;
        int row = compact ? 24 : 28;
        shapeField(shape, "pixelX", text.pixelX, 0, 0, fieldWidth);
        shapeField(shape, "pixelY", text.pixelY, column, 0, fieldWidth);
        shapeField(shape, "thickness", text.thickness, column * 2, 0, fieldWidth);
        shapeField(shape, "yaw", text.yaw, column * 3, 0, fieldWidth);
        shapeField(shape, "pitch", text.pitch, column * 4, 0, fieldWidth);
        shapeField(shape, "roll", text.roll, 0, row, fieldWidth);
        shapeField(shape, "arc", text.arc, column, row, fieldWidth);
        shapeField(shape, "bend", text.bend, column * 2, row, fieldWidth);
        shapeField(shape, "twist", text.twist, column * 3, row, fieldWidth);
        shapeField(shape, "shear", text.shear, column * 4, row, fieldWidth);
        shape.child(label(() -> tr("shape_range"), 0, row * 2, width, 10));
    }

    private void shapeField(ParentWidget<?> parent, String key, double initial, int x, int y, int width) {
        value(key, initial == Math.rint(initial) ? Long.toString((long) initial) : Double.toString(initial));
        parent.child(label(() -> tr("shape." + key), x, y, width, 10));
        field(parent, key, x, y + 10, width, 13, 10);
    }

    private void field(ParentWidget<?> parent, String key, int x, int y, int width, int height, int length) {
        parent.child(
            target(
                "field." + key,
                V8ControlSurfaces
                    .skinInput(skin, HologramMuiTheme.textField(values.get(key), x, y, width, height, length))
                    .name("gtmb-text-field-" + key)));
    }

    private Widget<?> label(Supplier<String> text, int x, int y, int width, int height) {
        return MiaoDraw
            .canvas(
                (context, w, h, theme) -> UiBehaviors.drawFittedSingleLine(
                    text.get(),
                    0,
                    0,
                    w,
                    h,
                    skin.skin()
                        .palette()
                        .textTitle(),
                    false,
                    Alignment.CenterLeft,
                    false))
            .pos(x, y)
            .size(width, height);
    }

    private MiaoButton button(String id, Supplier<String> label, Runnable action) {
        return new MiaoButton(skin).name("gtmb-text-" + id)
            .label(label)
            .action(action);
    }

    private String generateLabel() {
        if (editing) return tr("apply");
        return tr(ui.session.state().cells.isEmpty() ? "generate" : "pick_position");
    }

    private StringValue value(String key, String initial) {
        return values.computeIfAbsent(key, ignored -> new StringValue(initial));
    }

    private void cycleFont() {
        int at = java.util.Arrays.asList(FONTS)
            .indexOf(text.font);
        text.font = FONTS[(at + 1) % FONTS.length];
    }

    private void buildMaterials(ParentWidget<?> sheet, int width, int height) {
        int baseWidth = (width - GAP) * 56 / 100, dyeX = baseWidth + GAP, dyeWidth = width - dyeX;
        MaterialSample baseSample = sampleWidget(this::selectedMaterial, this::openInventory, () -> false);
        sheet.child(
            label(() -> tr(baseSample.getStackForRecipeViewer() == null ? "base_empty" : "base"), 0, 0, baseWidth, 10));
        sheet.child(label(() -> tr("dye"), dyeX, 0, dyeWidth - 20, 10));
        sheet.child(
            MiaoDraw.canvas((context, w, h, theme) -> drawDye(0, 0, w, h, tint()))
                .pos(width - 16, 1)
                .size(16, 8));
        int inputY = 10, inputHeight = 15, paletteY = 27, paletteHeight = 14;
        sheet.child(
            target(
                "sample",
                baseSample.name("gtmb-text-sample")
                    .pos(0, inputY)
                    .size(inputHeight)));
        field(sheet, "material", 19, inputY, baseWidth - 46, inputHeight, 192);
        field(sheet, "metadata", baseWidth - 24, inputY, 24, inputHeight, 5);
        field(sheet, "color", dyeX, inputY, dyeWidth - 49, inputHeight, 6);
        sheet.child(
            button("color-reset", () -> tr("no_dye"), () -> setField("color", "FFFFFF")).pos(width - 45, inputY)
                .size(45, inputHeight));
        int clay = paletteTextWidth("woolen_clay"), tile = paletteTextWidth("terracotta"),
            wool = paletteTextWidth("wool");
        int available = baseWidth - GAP * 3, total = clay + tile + wool + paletteTextWidth("bag");
        int clayWidth = available * clay / total, tileWidth = available * tile / total,
            woolWidth = available * wool / total;
        addPalette(sheet, "woolen_clay", HologramPictureBox.WOOLEN_CLAY, 0, paletteY, clayWidth, paletteHeight);
        addPalette(
            sheet,
            "terracotta",
            "minecraft:stained_hardened_clay",
            clayWidth + GAP,
            paletteY,
            tileWidth,
            paletteHeight);
        addPalette(
            sheet,
            "wool",
            "minecraft:wool",
            clayWidth + tileWidth + GAP * 2,
            paletteY,
            woolWidth,
            paletteHeight);
        int bagX = clayWidth + tileWidth + woolWidth + GAP * 3;
        sheet.child(
            target(
                "material.inventory",
                button("material-inventory", () -> tr("bag"), this::openInventory).pos(bagX, paletteY)
                    .size(baseWidth - bagX, paletteHeight)));
        sheet.child(
            target(
                "color.picker",
                button("color-picker", () -> tr("color_picker"), this::openColorPicker).pos(dyeX, paletteY)
                    .size(dyeWidth, paletteHeight)));
        int gridY = 43, cellHeight = Math.max(9, Math.min(16, (height - gridY - 4) / 2));
        for (int index = 0; index < COLORS.length; index++) {
            int metadata = index, column = index % 8;
            String variant = Integer.toString(metadata);
            int y = gridY + index / 8 * (cellHeight + 2);
            int base = column * baseWidth / 8, dye = column * dyeWidth / 8;
            BooleanSupplier selected = () -> variant.equals(
                values.get("metadata")
                    .getStringValue());
            MaterialSample item = sampleWidget(() -> variant(metadata), () -> setField("metadata", variant), selected);
            item.name("gtmb-text-metadata-" + metadata)
                .pos(base, y)
                .size((column + 1) * baseWidth / 8 - base - 2, cellHeight)
                .setEnabledIf(widget -> coloredMaterial())
                .tooltipBuilder(
                    tooltip -> tooltip.addLine(tr("color." + metadata) + " · " + tr("variant") + " " + variant));
            item.overlay((context, x, top, w, h, theme) -> {
                if (item.getStackForRecipeViewer() == null) UiBehaviors.drawFittedSingleLine(
                    variant,
                    x,
                    top,
                    w,
                    h,
                    skin.skin()
                        .palette()
                        .textTitle(),
                    false,
                    Alignment.Center,
                    false);
                if (selected.getAsBoolean()) GuiDraw.drawBorderInsideXYWH(
                    x + 1,
                    top + 1,
                    w - 2,
                    h - 2,
                    skin.skin()
                        .palette()
                        .iconTintAccent());
            });
            sheet.child(target("metadata." + metadata, item));
            MiaoButton dyeKey = button("dye-" + index, () -> "", () -> setField("color", hex(COLORS[metadata])))
                .selectedIf(
                    () -> Integer.valueOf(COLORS[metadata])
                        .equals(draftTint()))
                .pos(dyeX + dye, y)
                .size((column + 1) * dyeWidth / 8 - dye - 2, cellHeight);
            dyeKey.overlay((context, x, top, w, h, theme) -> drawDye(x + 3, top + 3, w - 6, h - 6, COLORS[metadata]));
            dyeKey.tooltipBuilder(tooltip -> tooltip.addLine(tr("color." + metadata) + " · #" + hex(COLORS[metadata])));
            sheet.child(target("dye." + metadata, dyeKey));
        }
        sheet.child(label(() -> tr("sample_help"), 0, gridY, baseWidth, 12).setEnabledIf(widget -> !coloredMaterial()));
    }

    private int paletteTextWidth(String key) {
        return ui.host.minecraft().fontRenderer.getStringWidth(tr(key)) + 12;
    }

    private void drawDye(int x, int y, int width, int height, int color) {
        GuiDraw.drawRect(x, y, width, height, 0xff000000 | color);
        GuiDraw.drawBorderInsideXYWH(
            x,
            y,
            width,
            height,
            skin.skin()
                .palette()
                .textTitle());
    }

    private void addPalette(ParentWidget<?> parent, String id, String material, int x, int y, int width, int height) {
        parent.child(
            target(
                "material." + id,
                button("material-" + id, () -> tr(id), () -> setField("material", material))
                    .selectedIf(
                        () -> material.equals(
                            values.get("material")
                                .getStringValue()))
                    .pos(x, y)
                    .size(width, height)));
    }

    private void setField(String key, String value) {
        values.get(key)
            .setStringValue(value);
    }

    static String hex(int color) {
        return String.format(Locale.ROOT, "%06X", color & 0xffffff);
    }

    private MaterialSample sampleWidget(Supplier<ItemStack> stack, Runnable action, BooleanSupplier selected) {
        MaterialSample material = new MaterialSample(stack, action);
        material.disableHoverBackground()
            .background(
                (context, x, y, w, h, theme) -> V8ControlSurfaces
                    .texture(
                        skin,
                        selected.getAsBoolean() ? Surface.SLOT_SELECTED
                            : material.isHovering() ? Surface.SLOT_HOVER : Surface.SLOT)
                    .draw(context, x, y, w, h, theme));
        return material;
    }

    private boolean coloredMaterial() {
        String material = values.get("material")
            .getStringValue();
        return "minecraft:wool".equals(material) || "minecraft:stained_hardened_clay".equals(material)
            || HologramPictureBox.WOOLEN_CLAY.equals(material);
    }

    private ItemStack selectedMaterial() {
        try {
            net.minecraft.block.Block block = net.minecraft.block.Block.getBlockFromName(
                values.get("material")
                    .getStringValue());
            return block == null || block == net.minecraft.init.Blocks.air ? null
                : new ItemStack(block, 1, integerField("metadata"));
        } catch (RuntimeException invalidDraft) {
            return null;
        }
    }

    private ItemStack variant(int metadata) {
        ItemStack stack = selectedMaterial();
        if (stack != null) stack.setItemDamage(metadata);
        return stack;
    }

    private Integer draftTint() {
        String value = values.get("color")
            .getStringValue();
        return HEX_COLOR.matcher(value)
            .matches() ? Integer.parseInt(value, 16) : null;
    }

    private int tint() {
        Integer color = draftTint();
        return color == null ? text.color & 0xffffff : color;
    }

    private String feedback(String glyphError) {
        if (draftTint() == null) return tr("error.color");
        return glyphError.isEmpty() ? notice : glyphError;
    }

    private int previewColor() {
        return HologramTextColors.preview(
            values.get("material")
                .getStringValue(),
            selectedMaterial(),
            tint());
    }

    private void openColorPicker() {
        openDialog(
            "gtmb_text_color",
            (parent, player) -> new HologramTextColorPicker(
                this,
                skin,
                0xff000000 | tint(),
                color -> setField("color", hex(color))));
    }

    @Override
    protected void onMuiActionFailure(RuntimeException failure) {
        notice = tr("error.action");
    }

    private void openInventory() {
        openDialog("gtmb_text_material_inventory", (parent, player) -> {
            Dialog<ItemStack> inventory = new HologramAttachmentPopup<>("gtmb_text_material_inventory", this::sample);
            inventory.themeOverride(
                skin.skin()
                    .themeId());
            inventory.size(202, 166)
                .background(CompactStudioFrame.attachedBackdrop(skin));
            inventory.child(label(() -> tr("sample_help"), 12, 3, 178, 14));
            for (int i = 0; i < 36; i++) {
                final int slot = i < 27 ? i + 9 : i - 27;
                inventory.child(sampleWidget(() -> player.inventory.mainInventory[slot], () -> {
                    ItemStack stack = player.inventory.mainInventory[slot];
                    if (stack != null
                        && net.minecraft.block.Block.getBlockFromItem(stack.getItem()) != net.minecraft.init.Blocks.air)
                        inventory.closeWith(stack.copy());
                }, () -> false).pos(20 + i % 9 * 18, i < 27 ? 37 + i / 9 * 18 : 99)
                    .size(18));
            }
            inventory.child(
                button("inventory-back", () -> tr("materials"), inventory::closeIfOpen).pos(20, 136)
                    .size(162, 18));
            return inventory;
        });
    }

    /** Native item rendering and slot backgrounds; sampling never moves or edits the real inventory. */
    private static final class MaterialSample extends ItemDisplayWidget implements Interactable {

        private final Runnable select;

        MaterialSample(java.util.function.Supplier<ItemStack> supplier, Runnable select) {
            this.select = select;
            item(new ObjectValue.Dynamic<>(ItemStack.class, supplier, ignored -> {}));
            tooltipBuilder(t -> {
                ItemStack stack = supplier.get();
                if (stack != null) t.addLine(stack.getDisplayName());
            }).tooltipAutoUpdate(true);
        }

        @Override
        public Result onMousePressed(int button) {
            if (button == 0) select.run();
            return Result.SUCCESS;
        }
    }

    private void sample(ItemStack stack) {
        if (stack == null
            || net.minecraft.block.Block.getBlockFromItem(stack.getItem()) == net.minecraft.init.Blocks.air) return;
        values.get("material")
            .setStringValue(net.minecraft.item.Item.itemRegistry.getNameForObject(stack.getItem()));
        values.get("metadata")
            .setStringValue(Integer.toString(stack.getItemDamage()));
    }

    private String fontName() {
        int at = java.util.Arrays.asList(FONTS)
            .indexOf(text.font);
        return tr("font." + FONTS[Math.max(0, at)]);
    }

    private double previewPixel(String key) {
        try {
            return Math.max(1, Math.min(16, integerField(key)));
        } catch (RuntimeException incomplete) {
            return 1;
        }
    }

    private double number(String key) {
        return Double.parseDouble(
            values.get(key)
                .getStringValue());
    }

    private int integerField(String key) {
        return (int) number(key);
    }

    private void confirm() {
        notice = "";
        Integer color = draftTint();
        if (color == null) return;
        try {
            text.text = document.content();
            text.pixelX = integerField("pixelX");
            text.pixelY = integerField("pixelY");
            text.thickness = integerField("thickness");
            text.yaw = number("yaw");
            text.pitch = number("pitch");
            text.roll = number("roll");
            text.arc = number("arc");
            text.bend = number("bend");
            text.twist = number("twist");
            text.shear = number("shear");
            text.material = values.get("material")
                .getStringValue();
            text.metadata = integerField("metadata");
            text.color = color;
            HologramTextRasterizer.rasterize(text);
            HologramAttachmentPresetDialogs.confirm(
                this,
                false,
                com.miaokatze.gtmb.hologram.HologramAttachmentPresets.settings(text),
                this::place);

        } catch (HologramTextRasterizer.GlyphFailure failure) {
            notice = failure.getMessage();
        } catch (NumberFormatException failure) {
            notice = tr("error.number");
        } catch (Exception failure) {
            notice = tr("error.shape");
        }
    }

    private void place() {
        try {
            ui.textBoxes.begin(text);
            returnToWorkbench();
        } catch (java.io.IOException failure) {
            notice = tr("error.shape");
        }
    }

    private void openPresets() {
        HologramAttachmentPresetDialogs.open(this, false, settings -> {
            try {
                text = com.miaokatze.gtmb.hologram.HologramAttachmentPresets.apply(text, settings);
                String[] integers = { "pixelX", "pixelY", "thickness", "metadata" };
                int[] numbers = { text.pixelX, text.pixelY, text.thickness, text.metadata };
                for (int i = 0; i < integers.length; i++) values.get(integers[i])
                    .setStringValue(Integer.toString(numbers[i]));
                String[] decimals = { "yaw", "pitch", "roll", "arc", "bend", "twist", "shear" };
                double[] angles = { text.yaw, text.pitch, text.roll, text.arc, text.bend, text.twist, text.shear };
                for (int i = 0; i < decimals.length; i++) values.get(decimals[i])
                    .setStringValue(Double.toString(angles[i]));
                values.get("material")
                    .setStringValue(text.material);
                values.get("color")
                    .setStringValue(hex(text.color));
                notice = tr("preset_applied");
            } catch (java.io.IOException failure) {
                throw new IllegalArgumentException(failure.getMessage(), failure);
            }
        });
    }

    @Override
    NBTTagCompound editorState() {
        NBTTagCompound state = new NBTTagCompound();
        NBTTagCompound definition = text.write();
        state.setTag("definition", definition);
        state.setString("text", document.content());
        state.setBoolean("materials", materials);
        for (Map.Entry<String, StringValue> entry : values.entrySet()) state.setString(
            "field." + entry.getKey(),
            entry.getValue()
                .getStringValue());
        return state;
    }

    @Override
    void restoreEditorState(NBTTagCompound state) {
        materials = state.getBoolean("materials");
        for (Map.Entry<String, StringValue> entry : values.entrySet())
            if (state.hasKey("field." + entry.getKey())) entry.getValue()
                .setStringValue(state.getString("field." + entry.getKey()));
    }

    private static final class Document extends TextEditorWidget {

        private boolean retainCaret;

        Document(String text) {
            handler.setMaxLines(8);
            handler.setMaxCharacters(512);
            handler.getText()
                .addAll(java.util.Arrays.asList(text.split("\n", -1)));
        }

        @Override
        public void onRemoveFocus(ModularGuiContext context) {
            if (!retainCaret) {
                super.onRemoveFocus(context);
                return;
            }
            retainCaret = false;
            Point head = new Point(handler.getMainCursor()), tail = new Point(handler.getOffsetCursor());
            super.onRemoveFocus(context);
            handler.setMainCursor(head, false);
            handler.setOffsetCursor(tail);
        }

        String content() {
            return handler.getTextAsString();
        }
    }

    private final class GlyphViewport extends ScrollWidget<GlyphViewport> {

        private static final int BAR = 5;
        private final int viewWidth, viewHeight;
        private final FontPreview font = new FontPreview(this);
        private int ink;

        GlyphViewport(int width, int height) {
            super(new VerticalScrollData(false, BAR));
            viewWidth = width;
            viewHeight = height;
            ScrollArea scroll = getScrollArea();
            scroll.setScrollDataX(new HorizontalScrollData(false, BAR));
            scroll.getScrollX()
                .texture(V8ControlSurfaces.texture(skin, Surface.SCROLLBAR_THUMB))
                .setScrollSpeed(18);
            scroll.getScrollY()
                .texture(V8ControlSurfaces.texture(skin, Surface.SCROLLBAR_THUMB))
                .setScrollSpeed(18);
            size(width, height);
            child(
                font.pos(0, 0)
                    .size(width, height));
            tooltipBuilder(
                tooltip -> {
                    if (scroll.isScrollBarXActive() || scroll.isScrollBarYActive())
                        tooltip.addLine(tr("preview_scroll"));
                }).tooltipAutoUpdate(true);
        }

        @Override
        public void draw(ModularGuiContext context, WidgetThemeEntry<?> theme) {
            font.prepare();
            if (font.mask == null) {
                V8ControlSurfaces.texture(skin, Surface.INSET)
                    .draw(context, 0, 0, viewWidth, viewHeight, theme.getTheme());
                return;
            }
            ink = previewColor();
            int brightness = ((ink >> 16 & 255) * 299 + (ink >> 8 & 255) * 587 + (ink & 255) * 114) / 1000;
            GuiDraw.drawRect(0, 0, viewWidth, viewHeight, brightness >= 145 ? 0xff382b20 : 0xffe6d3a7);
        }
    }

    /** The production glyph mask is shared by the fitted view and the native scroll viewport. */
    private final class FontPreview extends Widget<FontPreview> {

        private static final int PAD = 3;
        private final GlyphViewport viewport;
        private String signature = "", error = "";
        private HologramTextBox mask;
        private double sx, sy, pixelX, pixelY;

        FontPreview(GlyphViewport viewport) {
            this.viewport = viewport;
        }

        void prepare() {
            String content = document.content();
            String current = content + '\u0000' + text.font + text.bold + text.underline + text.vertical;
            boolean changed = !signature.equals(current);
            if (changed) {
                signature = current;
                if (notice.equals(error)) notice = "";
                error = "";
                mask = null;
                try {
                    HologramTextBox candidate = new HologramTextBox();
                    candidate.text = content;
                    candidate.font = text.font;
                    candidate.bold = text.bold;
                    candidate.underline = text.underline;
                    candidate.vertical = text.vertical;
                    HologramTextRasterizer.rasterize(candidate);
                    mask = candidate;
                } catch (HologramTextRasterizer.GlyphFailure failure) {
                    error = failure.getMessage();
                } catch (Exception failure) {
                    error = tr("error.glyph");
                }
            }
            double pixelWidth = previewPixel("pixelX"), pixelHeight = previewPixel("pixelY");
            if (!changed && pixelWidth == pixelX && pixelHeight == pixelY) return;
            pixelX = pixelWidth;
            pixelY = pixelHeight;
            resizePreview();
        }

        private void resizePreview() {
            int viewWidth = viewport.viewWidth, viewHeight = viewport.viewHeight;
            int width = viewWidth, height = viewHeight;
            if (mask != null) {
                double fullWidth = mask.width * pixelX, fullHeight = mask.height * pixelY;
                double fit = Math
                    .min(3, Math.min((viewWidth - PAD * 2) / fullWidth, (viewHeight - PAD * 2) / fullHeight));
                double scale = Math.max(fit, 1 / Math.min(pixelX, pixelY));
                sx = scale * pixelX;
                sy = scale * pixelY;
                width = (int) Math.ceil(mask.width * sx) + PAD * 2;
                height = (int) Math.ceil(mask.height * sy) + PAD * 2;
            }
            ScrollArea scroll = viewport.getScrollArea();
            boolean vertical = height > viewHeight;
            boolean horizontal = width > viewWidth - (vertical ? GlyphViewport.BAR : 0);
            vertical |= height > viewHeight - (horizontal ? GlyphViewport.BAR : 0);
            int visibleWidth = viewWidth - (vertical ? GlyphViewport.BAR : 0);
            int visibleHeight = viewHeight - (horizontal ? GlyphViewport.BAR : 0);
            scroll.getScrollX()
                .setScrollSize(horizontal ? width : 0);
            scroll.getScrollY()
                .setScrollSize(vertical ? height : 0);
            scroll.getScrollX()
                .clamp(scroll);
            scroll.getScrollY()
                .clamp(scroll);
            pos(Math.max(0, (visibleWidth - width) / 2), Math.max(0, (visibleHeight - height) / 2)).size(width, height);
            viewport.scheduleResize();
        }

        @Override
        public void draw(ModularGuiContext context, WidgetThemeEntry<?> theme) {
            if (mask == null) return;
            int cutX = viewport.getScrollX() - getArea().rx - PAD;
            int cutY = viewport.getScrollY() - getArea().ry - PAD;
            int startX = Math.max(0, (int) Math.floor(cutX / sx));
            int startY = Math.max(0, (int) Math.floor(cutY / sy));
            int endX = Math.min(mask.width, (int) Math.ceil((cutX + viewport.viewWidth) / sx));
            int endY = Math.min(mask.height, (int) Math.ceil((cutY + viewport.viewHeight) / sy));
            org.lwjgl.opengl.GL11.glPushAttrib(org.lwjgl.opengl.GL11.GL_ALL_ATTRIB_BITS);
            try {
                org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_TEXTURE_2D);
                org.lwjgl.opengl.GL11.glDisable(org.lwjgl.opengl.GL11.GL_DEPTH_TEST);
                net.minecraft.client.renderer.Tessellator buffer = net.minecraft.client.renderer.Tessellator.instance;
                buffer.startDrawingQuads();
                buffer.setColorOpaque_I(viewport.ink);
                for (int y = startY; y < endY; y++) for (int x = startX; x < endX; x++) if (mask.pixel(x, y)) {
                    double xx = PAD + x * sx, yy = PAD + y * sy;
                    buffer.addVertex(xx, yy + sy, 0);
                    buffer.addVertex(xx + sx, yy + sy, 0);
                    buffer.addVertex(xx + sx, yy, 0);
                    buffer.addVertex(xx, yy, 0);
                }
                buffer.draw();
            } finally {
                org.lwjgl.opengl.GL11.glPopAttrib();
            }
        }
    }
}
