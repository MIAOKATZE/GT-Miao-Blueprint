// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.net.URI;
import java.util.function.Consumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiConfirmOpenLink;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiYesNoCallback;
import net.minecraft.client.resources.I18n;

import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.GL11;

import com.cleanroommc.modularui.drawable.GuiDraw;
import com.cleanroommc.modularui.utils.Alignment;
import com.miaokatze.gtmb.common.util.BlueprintWebsite;
import com.miaokatze.gtmb.main.GTMiaoBlueprint;
import com.miaokatze.miaoui.client.V9TextInk;
import com.miaokatze.miaoui.core.UiBehaviors;
import com.miaokatze.miaoui.template.MiaoTemplates;

import codegt.mui2.v7.modules.ConsequenceTelemetryBar;
import codegt.mui2.v7.modules.V7ModuleSkinAssets;
import codegt.mui2.v7.modules.V8ControlSurfaces;
import codegt.mui2.v7.modules.V8ControlSurfaces.Surface;

/** Client navigation only. Called by explicit website buttons, never by saves or screen initialization. */
final class HologramBlueprintWebsite {

    private HologramBlueprintWebsite() {}

    static void open(HologramScreen parent) {
        open(parent, HologramBlueprintWebsite::browse, GuiScreen::setClipboardString);
    }

    static void open(HologramScreen parent, Consumer<String> browse, Consumer<String> clipboard) {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (minecraft.currentScreen != parent || parent.ui.session.pendingSequence() >= 0
            || HologramBackgroundTasks.busy()
            || HologramLibraryClient.INSTANCE.busy()) return;
        if (!minecraft.gameSettings.chatLinksPrompt) {
            browse.accept(BlueprintWebsite.URL);
            return;
        }
        GuiYesNoCallback callback = (confirmed, id) -> {
            if (id != 0) return;
            if (confirmed) browse.accept(BlueprintWebsite.URL);
            // Mark only the actual return; unrelated initialization must still follow its ordinary path.
            parent.resumeAfterWebsiteConfirmation();
            minecraft.displayGuiScreen(parent);
        };
        // MUI2 keeps its panel stack across a non-null vanilla screen. Resume without a library refresh.
        minecraft.displayGuiScreen(new WebsiteConfirmation(callback, clipboard));
    }

    /** Exercise the real vanilla No-button callback in client smoke checks without opening a browser. */
    static boolean cancelConfirmationForSmoke() {
        return Boolean.TRUE.equals(
            com.miaokatze.gtmb.main.OptionalTestLab
                .call("com.miaokatze.gtmb.client.hologram.HologramUiActionProbe", "cancelWebsite"));
    }

    private static final class WebsiteConfirmation extends GuiConfirmOpenLink {

        private final GuiYesNoCallback callback;
        private final Consumer<String> clipboard;
        private final ConsequenceTelemetryBar address = new ConsequenceTelemetryBar(
            HologramEditorTheme.SKIN,
            "website-address").primaryTag(() -> I18n.format("gtmb.hologram.website.address"))
                .consequence(() -> BlueprintWebsite.URL);

        WebsiteConfirmation(GuiYesNoCallback callback, Consumer<String> clipboard) {
            super(callback, BlueprintWebsite.URL, 0, false);
            this.callback = callback;
            this.clipboard = clipboard;
        }

        private boolean narrow() {
            return width < 480;
        }

        private int panelWidth() {
            return Math.min(width - 12, narrow() ? 320 : 394);
        }

        private int panelHeight() {
            return narrow() ? 140 : 116;
        }

        @Override
        public void initGui() {
            int w = panelWidth();
            int left = (width - w) / 2 + 8;
            int y = (height + panelHeight()) / 2 - 28;
            int row = w - 16;
            int half = (row - 4) / 2;
            int copyWidth = narrow() ? row : row * 2 / 5;
            int backWidth = narrow() ? half : (row - copyWidth - 8) / 2;
            // Keep vanilla's Yes, Copy and No IDs and the real clipboard/link callbacks.
            buttonList.add(
                new GuiButton(
                    0,
                    left + (narrow() ? half + 4 : copyWidth + backWidth + 8),
                    y,
                    narrow() ? row - half - 4 : row - copyWidth - backWidth - 8,
                    21,
                    confirmButtonText));
            buttonList.add(new GuiButton(2, left, narrow() ? y - 25 : y, copyWidth, 21, I18n.format("chat.copy")));
            buttonList
                .add(new GuiButton(1, narrow() ? left : left + copyWidth + 4, y, backWidth, 21, cancelButtonText));
            address.getArea()
                .setSize(row, 28);
        }

        @Override
        public void copyLinkToClipboard() {
            clipboard.accept(BlueprintWebsite.URL);
        }

        @Override
        public void drawScreen(int mouseX, int mouseY, float partialTicks) {
            // This vanilla screen draws its own V9 controls outside the ModularUI panel painter.
            V9TextInk.withWeight("zh_CN".equals(mc.gameSettings.language), () -> drawConfirmation(mouseX, mouseY));
        }

        private void drawConfirmation(int mouseX, int mouseY) {
            int w = panelWidth(), h = panelHeight();
            int x = (width - w) / 2, y = (height - h) / 2;
            var skin = HologramEditorTheme.SKIN;
            var colors = V7ModuleSkinAssets.tokens(skin);
            var palette = HologramEditorTheme.PALETTE;
            V8ControlSurfaces.texture(skin, Surface.PANEL_BODY)
                .draw(0f, 0f, width, height);
            MiaoTemplates.drawThemedPanelChrome(null, skin.skin(), x, y, w, h, true, null);
            V8ControlSurfaces.drawAnimatedEarPair(null, skin.skin(), x + 6, x + w - 20, y - 6);
            GuiDraw.drawRect(x + 6, y + 19, w - 12, 1, colors.divider);
            UiBehaviors.drawFittedSingleLine(
                field_146351_f,
                x + 9,
                y + 3,
                w - 16,
                15,
                colors.textPrimary,
                false,
                Alignment.CenterLeft);
            // Reuse the Core address readout inside the vanilla confirmation's coordinate space.
            GL11.glPushMatrix();
            try {
                GL11.glTranslatef(x + 8, y + 24, 0);
                address.draw(null, null);
            } finally {
                GL11.glPopMatrix();
            }
            UiBehaviors.drawFittedSingleLine(
                I18n.format("chat.link.warning"),
                x + 10,
                y + 56,
                w - 20,
                narrow() ? 24 : 26,
                colors.textPrimary,
                false,
                Alignment.CenterLeft);
            for (Object element : buttonList) {
                GuiButton button = (GuiButton) element;
                if (!button.visible) continue;
                int left = button.xPosition, top = button.yPosition, size = button.getButtonWidth();
                boolean hover = mouseX >= left && mouseX < left + size && mouseY >= top && mouseY < top + 21;
                boolean primary = button.id == 0;
                HologramEditorNativeTheme.background(button.enabled, false, hover, primary)
                    .draw((float) left, top, size, 21);
                int ink = !button.enabled ? palette.textDisabled()
                    : primary ? palette.textOnPrimary() : palette.textOnButton();
                UiBehaviors.drawFittedSingleLine(
                    button.displayString,
                    left + 3,
                    top,
                    size - 6,
                    21,
                    ink,
                    primary && button.enabled,
                    Alignment.Center);
            }
        }

        @Override
        protected void keyTyped(char character, int key) {
            // Vanilla Escape otherwise closes to null, which would dispose the retained MUI stack.
            if (key == Keyboard.KEY_ESCAPE) callback.confirmClicked(false, 0);
            else super.keyTyped(character, key);
        }

        void cancel() {
            super.actionPerformed(new GuiButton(1, 0, 0, ""));
        }
    }

    private static void browse(String url) {
        try {
            // Same Desktop browsing path as Minecraft 1.7.10 GuiChat, after the player's explicit action.
            Class<?> desktopClass = Class.forName("java.awt.Desktop");
            Object desktop = desktopClass.getMethod("getDesktop")
                .invoke(null);
            desktopClass.getMethod("browse", URI.class)
                .invoke(desktop, URI.create(url));
        } catch (Exception failure) {
            GTMiaoBlueprint.LOG.warn("Could not open blueprint website: " + url, failure);
        }
    }
}
