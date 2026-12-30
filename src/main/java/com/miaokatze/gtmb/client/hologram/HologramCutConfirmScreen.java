// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.util.function.IntConsumer;

import net.minecraft.client.Minecraft;

import org.lwjgl.input.Keyboard;

import com.cleanroommc.modularui.value.IntValue;
import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;

/** No mutation occurs until the dedicated confirm button receives a separate click. */
final class HologramCutConfirmScreen extends HologramMuiScreen {

    private final String title, detail;
    private final Runnable confirm, cancel, confirmWithoutPrompt;
    private final Object world, connection;
    private final int dimension, slot;
    private final IntValue demolitionDestination;
    private final int[] demolitionBounds;
    private int demolitionWidth;
    private boolean demolitionWide;
    private boolean finished;

    HologramCutConfirmScreen(String title, String detail, Runnable confirm, Runnable cancel) {
        this(title, detail, confirm, cancel, null);
    }

    HologramCutConfirmScreen(String title, String detail, Runnable confirm, Runnable cancel,
        Runnable confirmWithoutPrompt) {
        this(title, detail, confirm, cancel, confirmWithoutPrompt, null, null);
    }

    static HologramCutConfirmScreen demolition(int[] bounds, int selectedDestination, IntConsumer confirm,
        Runnable cancel) {
        IntValue destination = new IntValue(selectedDestination);
        return new HologramCutConfirmScreen(
            null,
            null,
            () -> confirm.accept(destination.getIntValue()),
            cancel,
            null,
            destination,
            bounds.clone());
    }

    private HologramCutConfirmScreen(String title, String detail, Runnable confirm, Runnable cancel,
        Runnable confirmWithoutPrompt, IntValue demolitionDestination, int[] demolitionBounds) {
        super("cut_confirm", 306, 154);
        this.title = title;
        this.detail = detail;
        this.confirm = confirm;
        this.cancel = cancel;
        this.confirmWithoutPrompt = confirmWithoutPrompt;
        this.demolitionDestination = demolitionDestination;
        this.demolitionBounds = demolitionBounds;
        Minecraft minecraft = Minecraft.getMinecraft();
        world = minecraft.theWorld;
        connection = minecraft.getNetHandler();
        dimension = minecraft.thePlayer == null ? 0 : minecraft.thePlayer.dimension;
        slot = minecraft.thePlayer == null ? -1 : minecraft.thePlayer.inventory.currentItem;
    }

    @Override
    protected void buildPanel() {
        if (demolitionBounds != null) resizePanel(width > 0 ? width : 380, height);
        else HologramCutDialogContent
            .confirmation(panel(), () -> title, () -> detail, confirmWithoutPrompt != null, this::finish);
    }

    @Override
    protected void resizePanel(int width, int height) {
        if (demolitionBounds == null) return;
        boolean wide = width >= 490;
        int fittedWidth = Math.min(width - 16, 465);
        if (fittedWidth == demolitionWidth && wide == demolitionWide) return;
        demolitionWidth = fittedWidth;
        demolitionWide = wide;
        panel().removeAll();
        HologramCutDialogContent
            .demolitionConfirmation(panel(), fittedWidth, wide, demolitionBounds, demolitionDestination, this::finish);
    }

    private void finish(boolean accepted, boolean skipPrompt) {
        deferAction(() -> finishDeferred(accepted, skipPrompt));
    }

    private void finishDeferred(boolean accepted, boolean skipPrompt) {
        if (finished) return;
        accepted = accepted && mc.theWorld == world
            && mc.getNetHandler() == connection
            && mc.thePlayer != null
            && mc.thePlayer.dimension == dimension
            && mc.thePlayer.inventory.currentItem == slot
            && ItemNekoHologramProjector.isProjector(mc.thePlayer.getHeldItem());
        finished = true;
        mc.displayGuiScreen(null);
        if (accepted) {
            if (skipPrompt && confirmWithoutPrompt != null) confirmWithoutPrompt.run();
            else confirm.run();
        } else cancel.run();
    }

    @Override
    protected boolean muiKey(char c, int key) {
        if (key != Keyboard.KEY_ESCAPE) return false;
        finished = true;
        HologramCutClient.INSTANCE.exitCutMode();
        return true;
    }

    @Override
    protected void onMuiClose() {
        if (!finished) {
            finished = true;
            cancel.run();
        }
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }
}
