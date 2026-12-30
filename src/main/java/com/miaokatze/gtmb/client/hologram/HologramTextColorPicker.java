// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.function.Consumer;
import java.util.function.IntSupplier;

import com.cleanroommc.modularui.api.drawable.IDrawable;
import com.cleanroommc.modularui.api.layout.IViewportStack;
import com.cleanroommc.modularui.drawable.GuiDraw;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.widget.Widget;
import com.cleanroommc.modularui.widget.WidgetTree;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.cleanroommc.modularui.widgets.ColorPickerDialog;
import com.cleanroommc.modularui.widgets.PagedWidget;
import com.cleanroommc.modularui.widgets.SliderWidget;
import com.cleanroommc.modularui.widgets.TextWidget;
import com.cleanroommc.modularui.widgets.layout.Flow;
import com.cleanroommc.modularui.widgets.textfield.TextFieldWidget;
import com.miaokatze.miaoui.core.UiBehaviors;
import com.miaokatze.miaoui.skin.UiSkin;
import com.miaokatze.miaoui.widget.MiaoNavigation.MiaoFolderTabs;

import codegt.mui2.v7.modules.CompactStudioFrame;
import codegt.mui2.v7.modules.ConsequenceTelemetryBar;
import codegt.mui2.v7.modules.DomainIconButton;
import codegt.mui2.v7.modules.InspectorPropertyGrid;
import codegt.mui2.v7.modules.V8ControlSurfaces;
import codegt.mui2.v7.modules.V8ControlSurfaces.Surface;

/** Shapes MUI2's RGB/HSV picker without replacing its sliders, hex value or dismissal behavior. */
final class HologramTextColorPicker extends ColorPickerDialog {

    HologramTextColorPicker(HologramTextEditorScreen editor, UiSkin.Context skin, int original,
        Consumer<Integer> applyColor) {
        super("gtmb_text_color", applyColor, original, false);
        themeOverride(
            skin.skin()
                .themeId());
        Flow column = (Flow) getChildren().get(0);
        Flow tabs = (Flow) column.getChildren()
            .get(0);
        Flow hex = (Flow) column.getChildren()
            .get(1);
        TextFieldWidget hexInput = V8ControlSurfaces.skinInput(
            skin,
            (TextFieldWidget) hex.getChildren()
                .get(1))
            .name("picker-hex");
        editor.target("color.hex", hexInput);
        Widget<?> preview = (Widget<?>) hex.getChildren()
            .get(2);
        preview.disableThemeBackground(true)
            .background(IDrawable.EMPTY)
            .overlay(V8ControlSurfaces.texture(skin, Surface.SLOT_RIM));

        PagedWidget<?> pages = (PagedWidget<?>) column.getChildren()
            .get(2);
        styleSliders(pages, skin);
        Flow footer = (Flow) column.getChildren()
            .get(3);
        ButtonWidget<?> cancel = (ButtonWidget<?>) footer.getChildren()
            .get(0);
        ButtonWidget<?> apply = (ButtonWidget<?>) footer.getChildren()
            .get(1);
        editor.target(
            "color.cancel",
            DomainIconButton.skinNative(
                skin,
                cancel.name("picker-cancel"),
                () -> tr("picker_cancel"),
                () -> true,
                null,
                DomainIconButton.KeyTone.STANDARD));
        apply.onMousePressed(button -> {
            if (button != 0) return false;
            if (hexInput.isFocused()) hexInput.getContext()
                .removeFocus();
            closeWith(getColor());
            return true;
        });
        editor.target(
            "color.apply",
            DomainIconButton.skinNative(
                skin,
                apply.name("picker-apply"),
                () -> tr("picker_apply"),
                () -> true,
                null,
                DomainIconButton.KeyTone.PRIMARY));
        MiaoFolderTabs mode = new MiaoFolderTabs(skin, pages::getCurrentPageIndex, pages::setPage)
            .addTab("picker-rgb", "RGB", null)
            .addTab("picker-hsv", "HSV", null)
            .height(17)
            .widthRel(1f);
        editor.target(
            "color.rgb",
            mode.getChildren()
                .get(0));
        editor.target(
            "color.hsv",
            mode.getChildren()
                .get(1));
        column.remove(tabs);
        column.addChild(mode, 1);
        column.resizer()
            .resetPosition();
        column.pos(6, 25)
            .size(178, 120);

        remove(column);
        size(316, 151).disableThemeBackground(true)
            .background(CompactStudioFrame.attachedBackdrop(skin));
        child(
            new ConsequenceTelemetryBar(skin, "picker-current-color").primaryTag(() -> tr("color_picker"))
                .consequence(() -> displayHex(getColor()))
                .pos(6, 4)
                .size(304, 17));
        child(column);
        child(
            CompactStudioFrame.sectionMat(skin, "picker-swatches", () -> tr("picker_swatches"), null)
                .pos(190, 25)
                .size(120, 120));
        child(
            swatch(
                skin,
                "picker-before-swatch",
                "picker_before",
                "picker_reset",
                () -> original,
                () -> updateAll(original)).pos(196, 44)
                    .size(108, 19));
        child(
            swatch(
                skin,
                "picker-after-swatch",
                "picker_after",
                "picker_edit",
                this::getColor,
                () -> hexInput.getContext()
                    .focus(hexInput)).pos(196, 66)
                        .size(108, 19));
        child(
            new InspectorPropertyGrid(skin, "picker-samples").addRow(() -> "R", () -> String.valueOf(getRed()))
                .addRow(() -> "G", () -> String.valueOf(getGreen()))
                .addRow(() -> "B", () -> String.valueOf(getBlue()))
                .pos(196, 90)
                .size(108, 49));
    }

    private static void styleSliders(PagedWidget<?> pages, UiSkin.Context skin) {
        IDrawable track = V8ControlSurfaces.texture(skin, Surface.SCROLLBAR_TRACK);
        IDrawable thumb = V8ControlSurfaces.texture(skin, Surface.SCROLLBAR_THUMB);
        WidgetTree.foreachChild(pages, widget -> {
            if (widget instanceof SliderWidget slider) {
                IDrawable gradient = slider.getBackground();
                slider.background((context, x, y, w, h, theme) -> {
                    track.draw(context, x, y + (h - 8) / 2, w, 8, theme);
                    gradient.draw(context, x + 2, y, w - 4, h, theme);
                })
                    .disableHoverBackground()
                    .sliderTexture(thumb)
                    .sliderSize(5, 10);
            }
            if (widget instanceof TextWidget<?>channel) channel.color(
                skin.skin()
                    .palette()
                    .textTitle())
                .shadow(false);
            return true;
        });
    }

    private static ButtonWidget<?> swatch(UiSkin.Context skin, String name, String label, String hint,
        IntSupplier color, Runnable action) {
        ButtonWidget<?> swatch = new ButtonWidget<>().name(name)
            .onMouseTapped(button -> {
                if (button != 0) return false;
                action.run();
                return true;
            });
        DomainIconButton.skinNative(skin, swatch, () -> tr(label), () -> true, null, DomainIconButton.KeyTone.STANDARD);
        swatch.overlay((context, x, y, w, h, theme) -> {
            int chipY = y + (h - 12) / 2, ink = skin.skin()
                .palette()
                .textTitle();
            GuiDraw.drawRect(x + 6, chipY, 12, 12, 0xff000000 | color.getAsInt());
            GuiDraw.drawBorderInsideXYWH(x + 6, chipY, 12, 12, ink);
            UiBehaviors.drawFittedSingleLine(tr(label), x + 24, y, w - 29, h, ink, false, Alignment.CenterLeft, false);
        });
        return swatch.tooltipBuilder(tooltip -> tooltip.addLine(tr(hint)));
    }

    @Override
    public void transform(IViewportStack stack) {
        HologramAttachmentPopup.fit(this, stack);
    }

    @Override
    public boolean shouldAnimate() {
        return false;
    }

    private static String displayHex(int value) {
        return "#" + HologramTextEditorScreen.hex(value);
    }

    private static String tr(String key) {
        return HologramTextEditorScreen.tr(key);
    }
}
