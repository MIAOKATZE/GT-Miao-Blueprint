// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.function.BooleanSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.cleanroommc.modularui.api.drawable.IDrawable;
import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.drawable.GuiDraw;
import com.cleanroommc.modularui.drawable.Rectangle;
import com.cleanroommc.modularui.drawable.UITexture;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.value.StringValue;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.cleanroommc.modularui.widgets.TextWidget;
import com.cleanroommc.modularui.widgets.textfield.TextFieldWidget;

import codegt.mui2.v7.modules.DomainIconButton;
import codegt.mui2.v7.modules.DomainIconButton.KeyTone;
import codegt.mui2.v7.modules.V8ControlSurfaces;

/** Shared controls for standalone and embedded GTMB panels. */
final class HologramMuiTheme {

    static final int TEXT = 0xffedf1eb, TITLE = 0xffefcb8a, MUTED = 0xff9bacb3, ERROR = 0xffff9891;

    static final UITexture PANEL = HologramEditorTheme.PANEL;
    static final UITexture CLOTH = PANEL;
    static final UITexture BUTTON = HologramEditorTheme.BUTTON;
    static final UITexture PRESSED = HologramEditorTheme.HOVER;
    private static final UITexture CAT = UITexture.builder()
        .location("gtmb", "textures/items/neko_hologram_projector.png")
        .imageSize(16, 96)
        .subAreaXYWH(0, 0, 16, 16)
        .nonOpaque()
        .build()
        .withColorOverride(0xffffffff);

    private HologramMuiTheme() {}

    static ModularPanel panel(String name, int width, int height) {
        return new ModularPanel("gtmb_" + name).size(width, height)
            .background(CLOTH);
    }

    static TextWidget<?> label(Supplier<String> text, int x, int y, int width, int height, int color) {
        return IKey.dynamic(text)
            .color(HologramEditorTheme.textColor(color, false))
            .shadow(false)
            .asWidget()
            .textAlign(Alignment.CenterLeft)
            .pos(x, y)
            .size(width, height);
    }

    static ButtonWidget<?> button(Supplier<String> text, int x, int y, int width, int height, Runnable action) {
        return button(text, x, y, width, height, action, KeyTone.STANDARD);
    }

    static ButtonWidget<?> primaryButton(Supplier<String> text, int x, int y, int width, int height, Runnable action) {
        return button(text, x, y, width, height, action, KeyTone.PRIMARY);
    }

    private static ButtonWidget<?> button(Supplier<String> text, int x, int y, int width, int height, Runnable action,
        KeyTone tone) {
        ProjectorButton result = new ProjectorButton();
        DomainIconButton.skinNative(HologramEditorTheme.SKIN, result, text, () -> result.active, null, tone);
        return result.pos(x, y)
            .size(width, height)
            .onMousePressed(button -> {
                if (button != 0 || !result.active) return false;
                action.run();
                return true;
            });
    }

    static void header(ModularPanel panel, Supplier<String> title, int width) {
        panel.child(
            CAT.asWidget()
                .pos(12, 9)
                .size(16));
        panel.child(label(title, 36, 9, width - 48, 18, TITLE));
        panel.child(
            new Rectangle().color(HologramEditorTheme.PALETTE.divider())
                .asWidget()
                .pos(12, 31)
                .size(width - 24, 1));
    }

    static IDrawable row(BooleanSupplier selected, boolean hover) {
        return (context, x, y, width, height, theme) -> {
            boolean active = selected.getAsBoolean();
            GuiDraw.drawRect(x, y, width, height, active ? 0xff665335 : hover ? 0xff65503a : 0xff4c3c2b);
            GuiDraw.drawRect(x, y + height - 1, width, 1, active ? 0xffd2b17d : 0xff846747);
            if (active) GuiDraw.drawRect(x, y, 2, height, TITLE);
        };
    }

    static TextFieldWidget textField(StringValue value, int x, int y, int width, int height, int maxLength) {
        return V8ControlSurfaces.skinInput(HologramEditorTheme.SKIN, new TextFieldWidget())
            .pos(x, y)
            .size(width, height)
            .value(value)
            .setMaxLength(maxLength)
            .autoUpdateOnChange(true);
    }

    /** MUI's enabled flag also hides a widget; unavailable actions remain visible in this theme. */
    private static final class ProjectorButton extends ButtonWidget<ProjectorButton> {

        private boolean active = true;

        @Override
        public ProjectorButton setEnabledIf(Predicate<ProjectorButton> condition) {
            return onUpdateListener(widget -> active = condition.test(widget), true);
        }

        @Override
        public Result onMousePressed(int button) {
            return active ? super.onMousePressed(button) : Result.SUCCESS;
        }
    }
}
