// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;

import org.lwjgl.input.Keyboard;

/** Only the stock material tree owns input; the site screen is an unmounted declaration/transaction owner. */
final class HologramIsoMaterialReviewScreen extends HologramMuiScreen {

    private final HologramIsoSite site;
    private final HologramUiBuildReview review;
    private HologramMaterialConfirmationDialog dialog;
    private boolean opened, retired;

    HologramIsoMaterialReviewScreen(HologramIsoSite site) {
        super("iso_material_review", 1, 1);
        this.site = site;
        review = site.screen.ui.review;
    }

    HologramIsoSite site() {
        return site;
    }

    @Override
    protected void buildPanel() {
        panel().invisible();
        dialog = new HologramMaterialConfirmationDialog(panel(), review);
    }

    @Override
    public void updateScreen() {
        if (retired || Minecraft.getMinecraft().currentScreen != this) return;
        if (HologramIsoSite.get() != site) {
            returnToWorld();
            return;
        }
        if (!opened) {
            opened = true;
            if (!site.editable() || !review.openNativeLocalMaterials() || review.localMaterials() == null) {
                returnToWorld();
                return;
            }
            // Mount the real pending quote immediately. Pricing starts on the next UI tick,
            // not while MUI is attaching the dialog or routing its opening click.
            dialog.tick(true);
            return;
        }
        review.tickWorldMaterialQuote();
        if (review.localMaterials() == null && review.localFrame() == null) {
            // An expired owner must never leave an invisible window consuming ISO input.
            returnToWorld();
            return;
        }
        dialog.tick(true);
    }

    @Override
    protected boolean muiKeyBefore(char character, int key) {
        if (key == Keyboard.KEY_ESCAPE || key == Keyboard.KEY_E) deferAction(this::returnToWorld);
        return true; // Neither a camera shortcut nor Enter can confirm a transaction.
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }

    void returnToWorld() {
        var client = Minecraft.getMinecraft();
        if (client.currentScreen == this) client.displayGuiScreen(null);
    }

    @Override
    protected void onMuiClose() {
        retire();
    }

    @Override
    public void onGuiClosed() {
        retire();
        super.onGuiClosed();
    }

    private void retire() {
        if (retired) return;
        retired = true;
        review.closeLocalMaterials();
        HologramClientStockNative.OWNER.close(site.screen, HologramClientStockNative.context(Minecraft.getMinecraft()));
    }
}
