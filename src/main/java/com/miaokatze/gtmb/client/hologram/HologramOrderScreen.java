// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;

import com.miaokatze.gtmb.client.hologram.HologramOrderLayout.Order;

/** A client-only view. Closing it releases the subscription without cancelling any AE jobs. */
public final class HologramOrderScreen extends HologramMuiScreen {

    private final int panelWidth, panelHeight;
    private final HologramOrderLayout layout;
    private Runnable closeListener;
    private Consumer<String> selectionListener;

    public HologramOrderScreen(List<Order> mine, List<Order> network, List<Order> history,
        BiConsumer<String, String> action, boolean canTeleport) {
        this(resolution(), mine, network, history, action, canTeleport);
    }

    private HologramOrderScreen(ScaledResolution viewport, List<Order> mine, List<Order> network, List<Order> history,
        BiConsumer<String, String> action, boolean canTeleport) {
        super("ae_order_center", width(viewport), height(viewport));
        panelWidth = width(viewport);
        panelHeight = height(viewport);
        layout = new HologramOrderLayout(
            HologramEditorTheme.SKIN,
            Minecraft.getMinecraft().gameSettings.language.startsWith("zh"),
            mine,
            network,
            history,
            (intent, id) -> deferAction(() -> action.accept(intent, id)),
            canTeleport);
    }

    private static ScaledResolution resolution() {
        Minecraft mc = Minecraft.getMinecraft();
        return new ScaledResolution(mc, mc.displayWidth, mc.displayHeight);
    }

    private static int width(ScaledResolution viewport) {
        return Math.max(364, Math.min(540, viewport.getScaledWidth() - 16));
    }

    private static int height(ScaledResolution viewport) {
        return viewport.getScaledHeight() >= 330 && width(viewport) >= 500 ? 312 : 228;
    }

    public void open() {
        openFrom(Minecraft.getMinecraft().currentScreen);
        if (Minecraft.getMinecraft().currentScreen == this) layout.onSelection(selectionListener);
    }

    public void update(List<Order> mine, List<Order> network, List<Order> history, boolean canTeleport) {
        layout.update(mine, network, history, canTeleport);
    }

    void progress(String id, int percent) {
        layout.progress(id, percent);
    }

    public void select(String id) {
        layout.select(id);
    }

    public void onClose(Runnable listener) {
        closeListener = listener;
    }

    public void onSelection(Consumer<String> listener) {
        selectionListener = listener;
        if (Minecraft.getMinecraft().currentScreen == this) layout.onSelection(listener);
    }

    @Override
    protected void buildPanel() {
        HologramMuiTheme.header(panel(), () -> HologramUiText.projector("orders.title"), panelWidth);
        layout.mount(panel(), panelWidth, panelHeight);
    }

    @Override
    protected void onMuiClose() {
        Runnable listener = closeListener;
        layout.onSelection(null);
        selectionListener = null;
        closeListener = null;
        if (listener != null) listener.run();
    }
}
