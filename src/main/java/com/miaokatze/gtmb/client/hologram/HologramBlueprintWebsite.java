// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.net.URI;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiConfirmOpenLink;
import net.minecraft.client.gui.GuiYesNoCallback;
import net.minecraft.client.resources.I18n;

import org.lwjgl.input.Keyboard;

import com.cleanroommc.modularui.utils.Alignment;
import com.miaokatze.gtmb.common.util.BlueprintWebsite;
import com.miaokatze.gtmb.main.GTMiaoBlueprint;
import com.miaokatze.miaoui.core.UiBehaviors;

/** Client navigation only. Called by explicit website buttons, never by saves or screen initialization. */
final class HologramBlueprintWebsite {

    private HologramBlueprintWebsite() {}

    static void open(HologramScreen parent) {
        Minecraft minecraft = Minecraft.getMinecraft();
        if (minecraft.currentScreen != parent || parent.ui.session.pendingSequence() >= 0
            || HologramBackgroundTasks.busy()
            || HologramLibraryClient.INSTANCE.busy()) return;
        if (!minecraft.gameSettings.chatLinksPrompt) {
            browse();
            return;
        }
        GuiYesNoCallback callback = (confirmed, id) -> {
            if (id != 0) return;
            if (confirmed) browse();
            // Mark only the actual return; unrelated initialization must still follow its ordinary path.
            parent.resumeAfterWebsiteConfirmation();
            minecraft.displayGuiScreen(parent);
        };
        // MUI2 keeps its panel stack across a non-null vanilla screen. Resume without a library refresh.
        minecraft.displayGuiScreen(new WebsiteConfirmation(callback));
    }

    /** Exercise the real vanilla No-button callback in client smoke checks without opening a browser. */
    static boolean cancelConfirmationForSmoke() {
        return Boolean.TRUE.equals(
            com.miaokatze.gtmb.main.OptionalTestLab
                .call("com.miaokatze.gtmb.client.hologram.HologramUiActionProbe", "cancelWebsite"));
    }

    private static final class WebsiteConfirmation extends GuiConfirmOpenLink {

        private final GuiYesNoCallback callback;

        WebsiteConfirmation(GuiYesNoCallback callback) {
            super(callback, BlueprintWebsite.URL, 0, false);
            this.callback = callback;
        }

        private boolean narrow() {
            return width < 470;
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
            int y = (height + panelHeight()) / 2 - 29;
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
                    backWidth,
                    21,
                    confirmButtonText));
            buttonList.add(new GuiButton(2, left, narrow() ? y - 25 : y, copyWidth, 21, I18n.format("chat.copy")));
            buttonList
                .add(new GuiButton(1, narrow() ? left : left + copyWidth + 4, y, backWidth, 21, cancelButtonText));
        }

        @Override
        public void drawScreen(int mouseX, int mouseY, float partialTicks) {
            drawDefaultBackground();
            int w = panelWidth(), h = panelHeight();
            int x = (width - w) / 2, y = (height - h) / 2;
            var palette = HologramEditorTheme.PALETTE;
            HologramEditorTheme.PANEL.draw((float) x, y, w, h);
            HologramEditorTheme.INPUT.draw((float) x + 8, y + 25, w - 16, 20);
            UiBehaviors.drawFittedSingleLine(
                field_146351_f,
                x + 8,
                y + 5,
                w - 16,
                16,
                palette.textTitle(),
                false,
                Alignment.CenterLeft,
                false);
            UiBehaviors.drawFittedSingleLine(
                BlueprintWebsite.URL,
                x + 13,
                y + 25,
                w - 26,
                20,
                palette.textBody(),
                false,
                Alignment.CenterLeft,
                false);
            UiBehaviors.drawFittedSingleLine(
                I18n.format("chat.link.warning"),
                x + 8,
                y + 48,
                w - 16,
                15,
                palette.statusWarn(),
                false,
                Alignment.CenterLeft,
                false);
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

    private static void browse() {
        try {
            // Same Desktop browsing path as Minecraft 1.7.10 GuiChat, after the player's explicit action.
            Class<?> desktopClass = Class.forName("java.awt.Desktop");
            Object desktop = desktopClass.getMethod("getDesktop")
                .invoke(null);
            desktopClass.getMethod("browse", URI.class)
                .invoke(desktop, URI.create(BlueprintWebsite.URL));
        } catch (Exception failure) {
            GTMiaoBlueprint.LOG.warn("Could not open blueprint website: " + BlueprintWebsite.URL, failure);
        }
    }
}
