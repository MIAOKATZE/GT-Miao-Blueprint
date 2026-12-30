// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import org.lwjgl.input.Keyboard;

/** Captures the visible anchor before this modal takes ownership of the mouse. */
final class HologramQuickControllerScreen extends HologramMuiScreen {

    private final HologramLocalPlacement.QuickIntent intent;
    private boolean answered;

    HologramQuickControllerScreen(HologramLocalPlacement.QuickIntent intent) {
        super("carried_quick_confirmation", 306, 154);
        this.intent = intent;
    }

    @Override
    protected void buildPanel() {
        HologramCutDialogContent.confirmation(
            panel(),
            () -> HologramControllerPicker.word("quick_title"),
            () -> HologramUiText.projector(
                "controller_selection.quick_detail",
                intent.display().data.getString("title"),
                intent.x(),
                intent.y(),
                intent.z()),
            true,
            () -> HologramControllerPicker.word("quick_skip"),
            this::answer);
    }

    private void answer(boolean accepted, boolean remember) {
        if (answered) return;
        answered = true;
        deferAction(() -> {
            if (mc.currentScreen != this) return;
            mc.displayGuiScreen(null);
            if (accepted) HologramLocalPlacement.INSTANCE.submitQuick(intent, remember);
        });
    }

    @Override
    protected boolean muiKey(char c, int key) {
        if (key != Keyboard.KEY_ESCAPE) return false;
        answer(false, false);
        return true;
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }
}
