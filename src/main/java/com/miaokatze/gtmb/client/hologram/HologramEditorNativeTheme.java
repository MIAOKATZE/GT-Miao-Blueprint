// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.cleanroommc.modularui.api.GuiAxis;
import com.cleanroommc.modularui.api.IThemeApi;
import com.cleanroommc.modularui.api.drawable.IDrawable;
import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.api.widget.IWidget;
import com.cleanroommc.modularui.drawable.GuiDraw;
import com.cleanroommc.modularui.drawable.Rectangle;
import com.cleanroommc.modularui.drawable.UITexture;
import com.cleanroommc.modularui.drawable.text.TextRenderer;
import com.cleanroommc.modularui.screen.ModularScreen;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.value.StringValue;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.cleanroommc.modularui.widgets.TextWidget;
import com.cleanroommc.modularui.widgets.layout.Flow;
import com.cleanroommc.modularui.widgets.textfield.TextFieldWidget;
import com.miaokatze.miaoui.core.UiBehaviors;
import com.miaokatze.miaoui.core.UiClock;

import codegt.mui2.v7.modules.DomainIconButton.KeyTone;
import codegt.mui2.v7.modules.OptionalActionLight;
import codegt.mui2.v7.modules.PixelActionMark;
import codegt.mui2.v7.modules.V8ControlSurfaces;

/** Applies the shared V9 cat skin to GTMB's retained workspace controls. */
public final class HologramEditorNativeTheme {

    static final String ID = HologramEditorTheme.SKIN.skin()
        .themeId();
    static final int TEXT = HologramEditorTheme.TEXT, TITLE = HologramEditorTheme.TITLE,
        MUTED = HologramEditorTheme.MUTED;
    static final int DARK_TEXT = HologramEditorTheme.BUTTON_TEXT;
    static final int ICON_SIZE = HologramEditorIcons.DISPLAY_SIZE, ICON_BUTTON = 16, TEXT_BUTTON_HEIGHT = 18,
        PRIMARY_BUTTON_HEIGHT = 22, TOOL_RAIL_WIDTH = 20;

    static final UITexture PAPER = HologramEditorTheme.PAPER;
    static final IDrawable PANEL = HologramEditorTheme.SKIN.skin()
        .surfaces()
        .panelBackground();
    static final UITexture INPUT = HologramEditorTheme.INPUT;
    static final IDrawable SCRIM = new Rectangle().color(HologramEditorTheme.PALETTE.scrim());
    static final IDrawable DIVIDER = new Rectangle().color(HologramEditorTheme.PALETTE.divider());
    private static final BooleanSupplier YES = () -> true, NO = () -> false;
    private static final PixelActionMark ACTION_MARK = new PixelActionMark(HologramEditorTheme.SKIN);

    private HologramEditorNativeTheme() {}

    /** The workbench can register the production theme without starting Forge's Core client proxy. */
    public static void install() {
        if (IThemeApi.get()
            .getJavaDefaultThemes(ID)
            .isEmpty())
            HologramEditorTheme.SKIN.skin()
                .registerMuiTheme();
    }

    static void apply(ModularScreen screen) {
        screen.useTheme(ID);
        screen.getMainPanel()
            .themeOverride(ID);
    }

    static UITexture background(boolean enabled, boolean selected, boolean hover, boolean primary) {
        if (primary && enabled && !selected) {
            var surfaces = HologramEditorTheme.SKIN.skin()
                .surfaces();
            return hover ? surfaces.buttonPrimaryHover() : surfaces.buttonPrimary();
        }
        return HologramEditorTheme.button(enabled, selected, hover);
    }

    static TextWidget<?> label(Supplier<String> text) {
        return label(text, TEXT);
    }

    static TextWidget<?> label(Supplier<String> text, int color) {
        return IKey.dynamic(text)
            .color(color)
            .shadow(false)
            .asWidget()
            .textAlign(Alignment.CenterLeft);
    }

    /** Recalculate descendants after a hidden slot changes the space assigned to an expanded sibling. */
    static Flow collapsingFlow(GuiAxis axis) {
        return new Flow(axis) {

            @Override
            public void onChildChangeEnabled(IWidget child, boolean enabled) {
                super.onChildChangeEnabled(child, enabled);
                // 2.3.92 Flow only relays out its immediate children here. The viewport scene and labels also
                // depend on the new expanded width, so they need the normal full resize pass on the next frame.
                scheduleResize();
            }
        }.collapseDisabledChild(true);
    }

    static ButtonWidget<?> button(Supplier<String> text, Runnable action) {
        return button(text, null, action);
    }

    static ButtonWidget<?> button(Supplier<String> text, String icon, Runnable action) {
        return button(text, icon, action, YES, NO, false);
    }

    static ButtonWidget<?> primaryButton(Supplier<String> text, Runnable action) {
        return button(text, null, action, YES, NO, true);
    }

    static ButtonWidget<?> button(Supplier<String> text, String icon, Runnable action, BooleanSupplier enabled,
        BooleanSupplier selected, boolean primary) {
        return new PaperButton(text, icon, action, enabled, selected, primary, false);
    }

    static ButtonWidget<?> iconButton(String icon, Supplier<String> tooltip, Runnable action, BooleanSupplier enabled,
        BooleanSupplier selected) {
        return new PaperButton(tooltip, icon, action, enabled, selected, false, true);
    }

    /** Compact selectable row for tags, structures and library entries. */
    static ButtonWidget<?> rowButton(Supplier<String> text, String icon, Runnable action, BooleanSupplier enabled,
        BooleanSupplier selected) {
        return new PaperButton(text, icon, action, enabled, selected, false, false, Surface.ROW);
    }

    static ButtonWidget<?> rowButton(Supplier<String> text, Runnable action, BooleanSupplier selected) {
        return rowButton(text, null, action, YES, selected);
    }

    static IDrawable rowFace(BooleanSupplier selected, boolean hover) {
        return (context, x, y, width, height,
            theme) -> drawRow(x, y, width, height, true, selected.getAsBoolean(), hover, Surface.ROW);
    }

    /** Flat controls for visibility and disclosure. */
    static ButtonWidget<?> flatIconButton(String icon, Supplier<String> tooltip, Runnable action,
        BooleanSupplier enabled, BooleanSupplier selected) {
        return new PaperButton(tooltip, icon, action, enabled, selected, false, true, Surface.FLAT);
    }

    static TextFieldWidget textField(StringValue value, int maxLength) {
        TextFieldWidget field = new TextFieldWidget();
        return V8ControlSurfaces.skinInput(HologramEditorTheme.SKIN, field)
            .value(value)
            .setMaxLength(maxLength)
            .autoUpdateOnChange(true);
    }

    private enum Surface {
        BUTTON,
        ROW,
        FLAT
    }

    private static void drawRow(int x, int y, int width, int height, boolean enabled, boolean selected, boolean hover,
        Surface surface) {
        var palette = HologramEditorTheme.PALETTE;
        if (surface == Surface.FLAT) {
            if (enabled && (hover || selected)) GuiDraw.drawRect(x, y, width, height, palette.rowHover());
            return;
        }
        int color = selected ? palette.rowSelected() : hover && enabled ? palette.rowHover() : palette.rowNormal();
        GuiDraw.drawRect(x, y, width, height, color);
        GuiDraw.drawBorderInsideXYWH(x, y, width, height, palette.rowBorder());
    }

    /** Paint the original action's optional backlight while leaving input and hit areas intact. */
    static IDrawable light(IDrawable content, IntSupplier signal, BooleanSupplier enabled) {
        return new OptionalActionLight(HologramEditorTheme.SKIN, DARK_TEXT, UiClock::nowMs)
            .around(content, () -> enabled.getAsBoolean() ? signal.getAsInt() : 0, HologramUiAccent::color);
    }

    static ButtonWidget<?> guided(ButtonWidget<?> button, IntSupplier accent, BooleanSupplier enabled) {
        if (button instanceof PaperButton paper) {
            paper.accent = () -> enabled.getAsBoolean() ? accent.getAsInt() : 0;
            return button;
        }
        return button.overlay(light(button.getOverlay(), accent, enabled));
    }

    static ButtonWidget<?> wrapLabel(ButtonWidget<?> button) {
        if (button instanceof PaperButton paper) paper.wrapLabel = true;
        return button;
    }

    private static final class PaperButton extends ButtonWidget<PaperButton> {

        private boolean active = true;
        private boolean wrapLabel;
        private final BooleanSupplier available;
        private IntSupplier accent = () -> 0;
        private BooleanSupplier expandedLabel;

        PaperButton(Supplier<String> text, String icon, Runnable action, BooleanSupplier enabled,
            BooleanSupplier selected, boolean primary, boolean iconOnly) {
            this(text, icon, action, enabled, selected, primary, iconOnly, Surface.BUTTON);
        }

        PaperButton(Supplier<String> text, String icon, Runnable action, BooleanSupplier enabled,
            BooleanSupplier selected, boolean primary, boolean iconOnly, Surface surface) {
            available = enabled;
            disableThemeBackground(true);
            disableHoverThemeBackground(true);
            if (surface == Surface.BUTTON) {
                IDrawable face = V8ControlSurfaces.buttonFace(
                    HologramEditorTheme.SKIN,
                    this,
                    this::available,
                    selected,
                    primary ? KeyTone.PRIMARY : KeyTone.STANDARD);
                background(face);
                hoverBackground(face);
            } else {
                background(
                    (context, x, y, width, height, theme) -> {
                        drawRow(x, y, width, height, available(), selected.getAsBoolean(), false, surface);
                    });
                hoverBackground(
                    (context, x, y, width, height, theme) -> {
                        drawRow(x, y, width, height, available(), selected.getAsBoolean(), true, surface);
                    });
            }
            IDrawable lettering = (context, x, y, width, height, theme) -> {
                var palette = HologramEditorTheme.PALETTE;
                boolean onPrimary = primary && available() && !selected.getAsBoolean();
                int ink = !available() ? palette.textDisabled()
                    : onPrimary ? palette.textOnPrimary() : surface == Surface.ROW ? palette.textBody() : DARK_TEXT;
                int inset = surface == Surface.ROW ? 4 : 2;
                String caption = text.get();
                int split = wrapLabel && caption != null ? caption.indexOf(' ', caption.length() / 2) : -1;
                if (split > 0 && height >= 20
                    && TextRenderer.getFontRenderer()
                        .getStringWidth(caption) > width - 2 * inset) {
                    int top = y + (height - 18) / 2;
                    UiBehaviors.drawFittedSingleLine(
                        caption.substring(0, split),
                        x + inset,
                        top,
                        width - 2 * inset,
                        9,
                        ink,
                        onPrimary,
                        Alignment.Center,
                        false);
                    UiBehaviors.drawFittedSingleLine(
                        caption.substring(split + 1),
                        x + inset,
                        top + 9,
                        width - 2 * inset,
                        9,
                        ink,
                        onPrimary,
                        Alignment.Center,
                        false);
                    return;
                }
                UiBehaviors.drawFittedSingleLine(
                    caption,
                    x + inset,
                    y,
                    width - 2 * inset,
                    height,
                    ink,
                    onPrimary,
                    surface == Surface.ROW ? Alignment.CenterLeft : Alignment.Center,
                    false);
            };
            if (HologramEditorIcons.contains(icon)) {
                IDrawable glyph = (context, x, y, width, height, theme) -> HologramEditorIcons.draw(
                    icon,
                    x,
                    y,
                    width,
                    !ACTION_MARK.isLightSurface(),
                    available(),
                    selected.getAsBoolean(),
                    isHovering());
                lettering = ACTION_MARK
                    .overlay(glyph, lettering, () -> expandedLabel == null ? !iconOnly : expandedLabel.getAsBoolean());
            }
            overlay(light(lettering, () -> accent.getAsInt(), this::available));
            tooltipBuilder(
                t -> t.addLine(
                    IKey.str(text.get())
                        .color(DARK_TEXT)
                        .shadow(false))).tooltipAutoUpdate(true);
            onMousePressed(mouse -> {
                if (mouse != 0 || !available()) return false;
                action.run();
                return true;
            });
        }

        private boolean available() {
            return active && available.getAsBoolean();
        }

        @Override
        public PaperButton setEnabledIf(Predicate<PaperButton> condition) {
            return onUpdateListener(button -> active = condition.test(button), true);
        }

        @Override
        public Result onMousePressed(int button) {
            return available() ? super.onMousePressed(button) : Result.SUCCESS;
        }
    }

    /** One retained rail button; collapsing changes its presentation, never its action identity. */
    static ButtonWidget<?> toolButton(Supplier<String> text, String icon, Runnable action, BooleanSupplier enabled,
        BooleanSupplier selected, BooleanSupplier expanded) {
        PaperButton button = new PaperButton(text, icon, action, enabled, selected, false, false);
        button.expandedLabel = expanded;
        return button;
    }

    static ButtonWidget<?> railPresentation(ButtonWidget<?> button, BooleanSupplier expanded) {
        if (button instanceof PaperButton) ((PaperButton) button).expandedLabel = expanded;
        return button;
    }
}
