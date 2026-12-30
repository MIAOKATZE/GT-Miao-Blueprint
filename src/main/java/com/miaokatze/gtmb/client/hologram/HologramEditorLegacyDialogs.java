// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.IntPredicate;

import net.minecraft.util.StatCollector;

import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.GL11;

import com.cleanroommc.modularui.api.IPanelHandler;
import com.cleanroommc.modularui.api.UpOrDown;
import com.cleanroommc.modularui.api.drawable.IDrawable;
import com.cleanroommc.modularui.api.drawable.IKey;
import com.cleanroommc.modularui.drawable.GuiDraw;
import com.cleanroommc.modularui.screen.ModularPanel;
import com.cleanroommc.modularui.screen.viewport.GuiContext;
import com.cleanroommc.modularui.screen.viewport.ModularGuiContext;
import com.cleanroommc.modularui.theme.WidgetTheme;
import com.cleanroommc.modularui.theme.WidgetThemeEntry;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.widget.ParentWidget;
import com.cleanroommc.modularui.widget.ScrollWidget;
import com.cleanroommc.modularui.widget.Widget;
import com.cleanroommc.modularui.widget.scroll.HorizontalScrollData;
import com.cleanroommc.modularui.widget.scroll.VerticalScrollData;
import com.cleanroommc.modularui.widgets.ButtonWidget;
import com.cleanroommc.modularui.widgets.Dialog;
import com.miaokatze.miaokatzecore.api.ui.CanvasTransform;
import com.miaokatze.miaoui.widget.MiaoDisplay.MiaoCard;

import codegt.mui2.v7.modules.CompactStudioFrame;
import codegt.mui2.v7.modules.DomainIconButton;
import codegt.mui2.v7.modules.HeroReadoutCard;
import codegt.mui2.v7.modules.V8ControlSurfaces;
import codegt.mui2.v7.modules.V8ControlSurfaces.Surface;

/**
 * Advanced domain bodies retained inside independent native modal panels during the layout migration.
 * Each panel owns its buttons and draft fields. The main scene never paints these bodies.
 */
final class HologramEditorLegacyDialogs {

    private final HologramUiModules ui;
    private final List<Domain> domains = new ArrayList<>();
    private boolean attached;

    HologramEditorLegacyDialogs(HologramUiModules ui) {
        this.ui = ui;
        domain(
            "position",
            "添加位置",
            77,
            157,
            59,
            248,
            198,
            ui.position::positionDrawer,
            ui.position::drawPosition,
            (c, key) -> {
                if (key == Keyboard.KEY_ESCAPE) ui.router.activate(77);
                else if (key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER) ui.router.activate(76);
            },
            null);
        domain(
            "prompt",
            "提示词与施工排除",
            151,
            50,
            77,
            378,
            191,
            ui.annotations::promptDrawer,
            ui.annotations::drawPromptEditor,
            ui.annotations::consumeAnnotationModalKey,
            null);
        domain(
            "versions",
            "来源与版本",
            151,
            50,
            58,
            378,
            221,
            ui.annotations::versionsDrawer,
            ui.annotations::drawVersions,
            ui.annotations::consumeAnnotationModalKey,
            ui.annotations::consumeVersionsWheel);
        domain(
            "nbt",
            "NBT 条目",
            172,
            50,
            58,
            498,
            246,
            ui.nbt::nbtDrawer,
            ui.nbt::drawNbtEditor,
            ui.nbt::consumeEditorKey,
            ui.nbt::consumeEditorWheel);
        domain(
            "ae",
            "蓝图综合告知",
            182,
            30,
            42,
            620,
            260,
            () -> ui.ae.aeReview() != null,
            ui.ae::drawAeReview,
            ui.ae::consumeReviewKey,
            ui.ae::consumeReviewWheel);
        domain(
            "ae-navigation",
            "定位相关结构",
            194,
            90,
            96,
            500,
            152,
            () -> ui.ae.aeReviewNavigation() != null,
            ui.ae::drawAeReviewNavigation,
            ui.ae::consumeNavigationKey,
            null);
        domain(
            "network",
            "量子网络类群",
            201,
            35,
            50,
            610,
            249,
            ui.bindings::networkDrawer,
            ui.bindings::drawNetworkBindings,
            ui.bindings::consumeBindingsKey,
            null);
        domain(
            "preparing",
            "蓝图准备",
            193,
            30,
            62,
            620,
            220,
            () -> ui.session.areaImporting() || ui.session.state().data.getBoolean("snapshotPending")
                || ui.session.state().data.getBoolean("placementValidating"),
            ui.router::drawImportBusy,
            (c, key) -> { if (key == Keyboard.KEY_ESCAPE || key == Keyboard.KEY_E) ui.router.activate(193); },
            null);
    }

    private void domain(String id, String title, int cancelControl, int x, int y, int width, int height,
        BooleanSupplier visible, BiConsumer<Integer, Integer> paint, BiConsumer<Character, Integer> key,
        IntPredicate wheel) {
        domains.add(new Domain(id, title, cancelControl, x, y, width, height, visible, paint, key, wheel));
    }

    void attach(ModularPanel host, boolean deferClosedDialogs) {
        if (attached) return;
        attached = true;
        if (!deferClosedDialogs) for (Domain domain : domains) domain.mount(host);
    }

    /** Called by the native shell after its domain tick, never from a legacy scene render. */
    void refresh() {
        if (!attached) return;
        for (Domain domain : domains) {
            boolean visible = domain.active();
            if (domain.panel == null) {
                if (!visible) continue;
                domain.mount(ui.shell.host());
            }
            domain.panel.fit();
            if (!visible) domain.panel.retireContent();
            if (visible && !domain.handler.isPanelOpen()) domain.handler.openPanel();
            else if (!visible && domain.handler.isPanelOpen()) domain.panel.closeIfOpen();
        }
    }

    private static String importText(String key, Object... args) {
        return StatCollector.translateToLocalFormatted("gtmb.hologram.import_wait." + key, args);
    }

    private final class Domain {

        final String id, title;
        final int cancelControl, x, y, width, height;
        final BooleanSupplier visible;
        final BiConsumer<Integer, Integer> paint;
        final BiConsumer<Character, Integer> key;
        final IntPredicate wheel;
        IPanelHandler handler;
        LegacyDialog panel;

        Domain(String id, String title, int cancelControl, int x, int y, int width, int height, BooleanSupplier visible,
            BiConsumer<Integer, Integer> paint, BiConsumer<Character, Integer> key, IntPredicate wheel) {
            this.id = id;
            this.title = title;
            this.cancelControl = cancelControl;
            this.x = x;
            this.y = y;
            this.width = width;
            this.height = height;
            this.visible = visible;
            this.paint = paint;
            this.key = key;
            this.wheel = wheel;
        }

        boolean active() {
            return !ui.tutorial.active() && visible.getAsBoolean();
        }

        void mount(ModularPanel host) {
            panel = new LegacyDialog(this);
            handler = IPanelHandler.simple(host, (parent, player) -> panel, true);
            ui.shell.registerTarget(id, panel);
        }
    }

    private final class LegacyDialog extends Dialog<Void> {

        private final Domain domain;
        private final ParentWidget<?> content = new ParentWidget<>();
        private final ParentWidget<?> buttons = new NativeLayer();
        private final ParentWidget<?> fields = new NativeLayer();
        private final Widget<?> heading;
        private final Map<Integer, NativeControl> controls = new LinkedHashMap<>();
        private final LegacyViewport viewport;
        private HologramProgress areaProgress;
        private int fittedWidth = -1, fittedHeight = -1;

        LegacyDialog(Domain domain) {
            super(ui.panelName("gtmb_editor_advanced_" + domain.id));
            this.domain = domain;
            setDisablePanelsBelow(true);
            setCloseOnOutOfBoundsClick(false);
            setDraggable(false);
            background(CompactStudioFrame.attachedBackdrop(HologramEditorTheme.SKIN));
            heading = HologramMuiTheme.label(() -> domain.title, 10, 8, domain.width, 16, HologramEditorTheme.TITLE);
            child(heading);
            content.pos(0, 0)
                .size(domain.width, domain.height)
                .background(IDrawable.NONE);
            content.child(
                new LegacyPaint().size(domain.width, domain.height)
                    .background(IDrawable.NONE));
            content.child(
                buttons.size(domain.width, domain.height)
                    .background(IDrawable.NONE));
            content.child(
                fields.size(domain.width, domain.height)
                    .background(IDrawable.NONE));
            viewport = new LegacyViewport();
            viewport.pos(8, 30)
                .child(content)
                .background(IDrawable.NONE);
            child(viewport);
            if ("preparing".equals(domain.id)) child(areaImportCard());
            fit();
        }

        private MiaoCard areaImportCard() {
            var skin = HologramEditorTheme.SKIN;
            MiaoCard card = new MiaoCard(skin).title(() -> importText("prepare"))
                .sizeRel(1f)
                .name("wait.card")
                .setEnabledIf(widget -> areaProgress != null);
            card.child(
                IKey.dynamic(
                    () -> importText(
                        "elapsed",
                        areaProgress == null ? 0 : areaProgress.elapsedSeconds(System.nanoTime())))
                    .asWidget()
                    .name("wait.secondary")
                    .textAlign(Alignment.CenterRight)
                    .right(10)
                    .top(2)
                    .size(102, 15));
            card.child(
                new HeroReadoutCard(skin, "wait.progress").title(this::importPhase)
                    .currentText(() -> areaProgress == null ? "" : areaProgress.percent() + "%")
                    .ratio(() -> areaProgress == null ? 0 : areaProgress.percent() / 100d)
                    .nextText(this::importAmount)
                    .hoverSummary(this::importAmount)
                    .left(9)
                    .right(9)
                    .top(23)
                    .height(64)
                    .setEnabledIf(widget -> areaProgress != null && areaProgress.total > 0));
            MiaoCard waiting = new MiaoCard(skin).title(this::importPhase)
                .name("wait.unmeasured")
                .left(9)
                .right(9)
                .top(23)
                .height(64)
                .setEnabledIf(widget -> areaProgress != null && areaProgress.total == 0);
            waiting.child(
                IKey.dynamic(() -> importText("noTotal"))
                    .asWidget()
                    .name("wait.primary")
                    .textAlign(Alignment.CenterLeft)
                    .left(9)
                    .right(9)
                    .top(24)
                    .height(22));
            card.child(waiting);
            card.child(IKey.dynamic(() -> {
                String status = ui.session.state().data.getString("status");
                return importText(HologramBackgroundTasks.busy() ? "background_help" : "import_help")
                    + (status.isEmpty() ? "" : "  " + status);
            })
                .asWidget()
                .name("wait.detail")
                .textAlign(Alignment.TopLeft)
                .left(10)
                .right(10)
                .top(93)
                .height(28));
            card.child(
                DomainIconButton
                    .create(
                        skin,
                        "control.193",
                        null,
                        () -> areaProgress != null,
                        null,
                        null,
                        () -> ui.router.activate(193))
                    .label(() -> importText(HologramBackgroundTasks.busy() ? "background" : "cancel"))
                    .right(9)
                    .bottom(7)
                    .size(176, 19));
            return card;
        }

        private String importPhase() {
            return areaProgress == null ? "" : HologramProgressView.phase(areaProgress.phase);
        }

        private String importAmount() {
            return areaProgress == null ? "" : HologramProgressView.detail(areaProgress);
        }

        void fit() {
            boolean wasImporting = areaProgress != null;
            boolean importing = "preparing".equals(domain.id) && ui.session.areaImporting();
            areaProgress = importing ? ui.router.preparationProgress() : null;
            if (wasImporting != importing) {
                heading.setEnabled(!importing);
                viewport.setEnabled(!importing);
            }
            int screenWidth = ui.host.screenWidth();
            int width = importing ? Math.max(32, Math.min(screenWidth - 16, screenWidth < 470 ? 318 : 388))
                : Math.max(32, Math.min(domain.width + 16, screenWidth - 12));
            int availableHeight = ui.host.screenHeight()
                - (ui.session.isTutorial() ? HologramEditorTutorialOverlay.RESERVED_HEIGHT : 0);
            int height = Math.max(48, Math.min(importing ? 152 : domain.height + 38, availableHeight - 12));
            if (width == fittedWidth && height == fittedHeight) return;
            fittedWidth = width;
            fittedHeight = height;
            size(width, height).center();
            if (ui.session.isTutorial()) top(Math.max(6, (availableHeight - height) / 2));
            heading.size(Math.max(1, width - 20), 16);
            viewport.size(Math.max(1, width - 16), Math.max(1, height - 38));
            scheduleResize();
        }

        /** MUI2 retains a closing panel through animation and safe input dispatch. Its business may already be gone. */
        private void retireContent() {
            for (NativeControl control : controls.values()) {
                control.visible = false;
                control.widget.setEnabled(false);
            }
            buttons.setEnabled(false);
            fields.setEnabled(false);
            if (isValid()) {
                var located = getContext().getFocusedWidget();
                var focused = located == null ? null : located.getElement();
                if (focused != null && focused.isValid() && focused.getPanel() == this) getContext().removeFocus();
            }
        }

        private boolean retireIfInactive() {
            if (domain.active()) return false;
            retireContent();
            return true;
        }

        private final class NativeLayer extends ParentWidget<NativeLayer> {

            @Override
            public boolean isEnabled() {
                return super.isEnabled() && domain.active();
            }

            @Override
            public boolean canHover() {
                return false;
            }

            @Override
            public boolean canClickThrough() {
                return true;
            }
        }

        @Override
        public boolean onKeyPressed(char character, int key) {
            if (retireIfInactive()) return true;
            // Enter/Escape keep the domain's existing intent and RPC gates; ordinary text stays native.
            if (key == Keyboard.KEY_ESCAPE || key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER) {
                domain.key.accept(character, key);
                return true;
            }
            if (super.onKeyPressed(character, key)) return true;
            if (key == Keyboard.KEY_E) domain.key.accept(character, key);
            return true;
        }

        @Override
        public boolean onMousePressed(int button) {
            return retireIfInactive() || super.onMousePressed(button);
        }

        @Override
        public boolean onMouseRelease(int button) {
            return retireIfInactive() || super.onMouseRelease(button);
        }

        @Override
        public boolean onMouseDrag(int button, long timeSinceClick) {
            return retireIfInactive() || super.onMouseDrag(button, timeSinceClick);
        }

        @Override
        public boolean onMouseScroll(UpOrDown direction, int amount) {
            return retireIfInactive() || super.onMouseScroll(direction, amount);
        }

        private final class LegacyViewport extends ScrollWidget<LegacyViewport> {

            private final HorizontalScrollData horizontal = new HorizontalScrollData();
            private final VerticalScrollData vertical = new VerticalScrollData();

            LegacyViewport() {
                getScrollArea().setScrollDataX(horizontal);
                getScrollArea().setScrollDataY(vertical);
                showScrollShadows(false);
                IDrawable thumb = V8ControlSurfaces.texture(HologramEditorTheme.SKIN, Surface.SCROLLBAR_THUMB);
                horizontal.texture(thumb);
                vertical.texture(thumb);
            }

            private boolean overflow() {
                return domain.width > Math.max(1, fittedWidth - 16) || domain.height > Math.max(1, fittedHeight - 38);
            }

            @Override
            public void beforeResize(boolean onOpen) {
                horizontal.setScrollSize(overflow() ? domain.width : 0);
                vertical.setScrollSize(overflow() ? domain.height : 0);
                super.beforeResize(onOpen);
            }

            @Override
            public boolean onMouseScroll(UpOrDown direction, int amount) {
                if (retireIfInactive()) return true;
                boolean page = !overflow() || Keyboard.isKeyDown(Keyboard.KEY_LCONTROL)
                    || Keyboard.isKeyDown(Keyboard.KEY_RCONTROL);
                if (page && domain.wheel != null && domain.wheel.test(direction.isUp() ? 1 : -1)) return true;
                return super.onMouseScroll(direction, amount);
            }
        }

        private final class LegacyPaint extends Widget<LegacyPaint> {

            @Override
            public boolean canHover() {
                return false;
            }

            @Override
            public boolean canClickThrough() {
                return true;
            }

            @Override
            public void draw(ModularGuiContext context, WidgetThemeEntry<?> theme) {
                if (retireIfInactive()) return;
                buttons.setEnabled(true);
                fields.setEnabled(true);
                HologramMuiCanvasScreen owner = ui.host.parent();
                List<HologramUiCanvas.Control> previous = new ArrayList<>(ui.canvas.controls());
                List<String> previousTooltip = ui.canvas.tooltip;
                CanvasTransform space = new CanvasTransform(domain.x, domain.y, 0, 0, 1);
                int mx = context.getMouseX() + domain.x, my = context.getMouseY() + domain.y;
                GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
                try (var graph = owner.fieldGraph(ui);
                    var mount = owner.legacyFieldMount(fields);
                    HologramUiCanvas.Space canvas = ui.canvas.space(space)) {
                    canvas.useDialogInk();
                    ui.canvas.controls()
                        .clear();
                    ui.canvas.tooltip = null;
                    for (NativeControl control : controls.values()) control.visible = false;
                    GL11.glDisable(GL11.GL_DEPTH_TEST);
                    domain.paint.accept(mx, my);
                    for (HologramUiCanvas.Control source : ui.canvas.controls()) {
                        NativeControl control = controls.computeIfAbsent(source.id, NativeControl::new);
                        control.update(source);
                        if (mx - domain.x >= source.x && mx - domain.x < source.x + source.w
                            && my - domain.y >= source.y
                            && my - domain.y < source.y + source.h
                            && ui.canvas.tooltip != null) control.help = String.join("\n", ui.canvas.tooltip);
                    }
                    for (NativeControl control : controls.values()) control.widget.setEnabled(control.visible);
                } finally {
                    // Restore the descriptor buffer without invoking its legacy clear-field side effect.
                    ui.canvas.controls()
                        .subList(
                            0,
                            ui.canvas.controls()
                                .size())
                        .clear();
                    ui.canvas.controls()
                        .addAll(previous);
                    ui.canvas.tooltip = previousTooltip;
                    GL11.glPopAttrib();
                }
            }
        }

        private final class NativeControl {

            final ButtonWidget<?> widget;
            final IDrawable normalBackground, hoverBackground;
            String label = "", help = "";
            boolean enabled, visible, selected;
            int accent;
            int x = Integer.MIN_VALUE, y, width, height;

            NativeControl(int id) {
                // The native action is deferred; recheck the business at execution, not just the last painted frame.
                // The descriptor buffer is restored after painting. Dispatch network buttons to the
                // modal that owns their retained, validated widget (201 is also a library button).
                widget = ui.shell.nativeAction(
                    id,
                    HologramEditorIcons.forControl(id, ""),
                    () -> label,
                    () -> domain.active() && enabled && visible,
                    () -> help,
                    false,
                    "network".equals(domain.id) ? ui.bindings::activateNetworkBinding : ui.router::activate);
                if (id == domain.cancelControl) {
                    ui.shell.registerTarget(domain.id + ".cancel", widget);
                    // These exits may leave the editor, cancel a save review, or apply a placement strategy.
                    // Keep their original buttons, but never reuse them as an automatic tutorial modal close.
                    if (!"preparing".equals(domain.id) && !"ae".equals(domain.id) && !"identity".equals(domain.id))
                        ui.shell.registerTarget("modal.close", widget);
                }
                HologramEditorNativeTheme.guided(widget, () -> accent, () -> enabled && visible && !label.isEmpty());
                normalBackground = widget.getBackground();
                hoverBackground = widget.getHoverBackground();
                // Item slots are painted by their domain body. Their native hit target must not cover the item.
                widget.background((context, x, y, w, h, theme) -> paintButton(context, x, y, w, h, theme, false))
                    .hoverBackground((context, x, y, w, h, theme) -> paintButton(context, x, y, w, h, theme, true));
                buttons.child(widget);
            }

            private void paintButton(GuiContext context, int x, int y, int w, int h, WidgetTheme theme, boolean hover) {
                if (!label.isEmpty()) {
                    IDrawable background = hover ? hoverBackground : normalBackground;
                    if (background != null) background.draw(context, x, y, w, h, theme);
                } else if (hover || selected) {
                    int color = enabled ? 0xffd8b779 : 0xff786956;
                    GuiDraw.drawRect(x, y, w, 1, color);
                    GuiDraw.drawRect(x, y + h - 1, w, 1, color);
                    GuiDraw.drawRect(x, y, 1, h, color);
                    GuiDraw.drawRect(x + w - 1, y, 1, h, color);
                }
            }

            void update(HologramUiCanvas.Control source) {
                visible = true;
                enabled = source.enabled;
                label = source.label;
                help = label;
                accent = source.accent;
                selected = source.selected;
                if (x == source.x && y == source.y && width == source.w && height == source.h) return;
                x = source.x;
                y = source.y;
                width = source.w;
                height = source.h;
                widget.pos(x, y)
                    .size(width, height)
                    .scheduleResize();
            }
        }
    }
}
