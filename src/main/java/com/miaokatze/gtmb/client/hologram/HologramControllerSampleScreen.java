// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramControllerPicker.word;
import static com.miaokatze.gtmb.client.hologram.HologramEditorTheme.SKIN;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.inventory.Container;
import net.minecraft.item.ItemStack;

import org.lwjgl.input.Keyboard;

import com.cleanroommc.modularui.api.IMuiScreen;
import com.cleanroommc.modularui.api.UpOrDown;
import com.cleanroommc.modularui.drawable.GuiDraw;
import com.cleanroommc.modularui.factory.ClientGUI;
import com.cleanroommc.modularui.screen.ModularScreen;
import com.cleanroommc.modularui.screen.RecipeViewerSettingsImpl;
import com.cleanroommc.modularui.utils.Alignment;
import com.cleanroommc.modularui.widget.Widget;
import com.miaokatze.gtmb.hologram.HologramCarriedController;
import com.miaokatze.miaoui.core.UiBehaviors;
import com.miaokatze.miaoui.widget.MiaoButton;
import com.miaokatze.miaoui.widget.MiaoDisplay.MiaoCard;

import codechicken.nei.LayoutManager;
import codechicken.nei.NEIClientConfig;
import codegt.mui2.v7.modules.V8ControlSurfaces;
import codegt.mui2.v7.modules.V8ControlSurfaces.Surface;

/** A narrow, client-only container leaves both NEI side panels and its native search field usable at 320×240. */
final class HologramControllerSampleScreen extends ModularScreen {

    private final Minecraft mc = Minecraft.getMinecraft();
    private final HologramControllerPicker picker;
    private final Container inventory;
    private final Widget<?> marker = new Widget<>();
    private ItemStack selected, dragging;
    private String originalSearch;
    private int originalPage;
    private boolean invalid, searchClick, returning;

    HologramControllerSampleScreen(HologramControllerPicker picker) {
        super("gtmb", HologramMuiTheme.panel("controller_sample", 154, 120));
        HologramEditorNativeTheme.apply(this);
        this.picker = picker;
        inventory = mc.thePlayer.openContainer;
        var card = new MiaoCard(SKIN).title(() -> word("nei_title"))
            .sizeRel(1f);
        getMainPanel().child(card);
        card.child(HologramMuiTheme.label(() -> word("nei_drop"), 9, 22, 136, 14, HologramMuiTheme.TEXT));
        marker.name("picker.marker")
            .pos(8, 38)
            .size(138, 34)
            .background(V8ControlSurfaces.texture(SKIN, Surface.INSET))
            .overlay((context, x, y, w, h, theme) -> {
                GuiDraw.drawRect(x + 2, y + 2, w - 4, h - 4, 0xffcccccc);
                V8ControlSurfaces.texture(SKIN, Surface.SLOT)
                    .draw(context, x + 6, y + 8, 18, 18, theme);
                if (selected == null) return;
                GuiDraw.drawItem(selected, x + 7, y + 9, 16, 16, 0);
                UiBehaviors.drawFittedSingleLine(
                    selected.getDisplayName(),
                    x + 28,
                    y + 4,
                    w - 34,
                    13,
                    HologramEditorTheme.TEXT,
                    false,
                    Alignment.CenterLeft,
                    false);
                UiBehaviors.drawFittedSingleLine(
                    "×0  " + word("available"),
                    x + 28,
                    y + 17,
                    w - 34,
                    13,
                    HologramEditorTheme.MUTED,
                    false,
                    Alignment.CenterLeft,
                    false);
            })
            .tooltipBuilder(t -> {
                if (selected != null) t.addLine(selected.getDisplayName());
                t.addLine(word("nei_help"));
            })
            .tooltipAutoUpdate(true);
        card.child(marker);
        card.child(HologramMuiTheme.label(this::notice, 9, 74, 136, 14, HologramMuiTheme.TEXT));
        card.child(
            new MiaoButton(SKIN).name("picker.nei.back")
                .label(() -> word("cancel"))
                .action(() -> finish(null))
                .pos(8, 92)
                .size(56, 19));
        card.child(
            new MiaoButton(SKIN).name("picker.nei.load")
                .variant(MiaoButton.Variant.PRIMARY)
                .label(() -> word("load"))
                .availableIf(() -> selected != null)
                .action(() -> finish(selected))
                .pos(68, 92)
                .size(78, 19));
    }

    static HologramControllerSampleScreen from(GuiScreen gui) {
        return gui instanceof IMuiScreen wrapper && wrapper.getScreen() instanceof HologramControllerSampleScreen screen
            ? screen
            : null;
    }

    static boolean ownedBy(GuiScreen gui, HologramControllerPicker owner) {
        var browser = from(gui);
        return browser != null && browser.picker == owner;
    }

    private String notice() {
        if (!NEIClientConfig.isEnabled() || NEIClientConfig.isHidden()) return word("nei_hidden");
        return word(invalid ? "nei_invalid" : "nei_check");
    }

    void open() {
        HologramAeNeiIntegration.register();
        var viewer = new RecipeViewerSettingsImpl();
        viewer.enable();
        ClientGUI.open(this, viewer, HologramAeGhostContainer::new);
    }

    private void finish(ItemStack stack) {
        if (returning) return;
        returning = true;
        picker.returnFromBrowser(stack);
    }

    @Override
    public void onResize(int width, int height) {
        // GuiContainer temporarily binds its window during init. Keep the actual inventory authoritative.
        if (mc.thePlayer != null && mc.thePlayer.openContainer == getContainer())
            mc.thePlayer.openContainer = inventory;
        super.onResize(width, height);
    }

    @Override
    public void onOpen() {
        if (LayoutManager.searchField != null) originalSearch = LayoutManager.searchField.text();
        if (LayoutManager.itemPanel != null) originalPage = Math.max(0, LayoutManager.itemPanel.getPage() - 1);
    }

    @Override
    public void onClose() {
        dragging = null;
        HologramAeNeiIntegration.releaseSearchFocus();
        if (originalSearch != null && LayoutManager.searchField != null
            && !originalSearch.equals(LayoutManager.searchField.text()))
            LayoutManager.searchField.setText(originalSearch);
        if (LayoutManager.itemPanel != null && LayoutManager.itemPanel.getPage() != originalPage + 1)
            LayoutManager.itemPanel.getGrid()
                .setPage(originalPage);
    }

    @Override
    public void onUpdate() {
        super.onUpdate();
        if (from(mc.currentScreen) == this && !picker.ownerCurrent()) ClientGUI.close();
    }

    boolean acceptDrop(int x, int y, ItemStack stack, int button) {
        if (button == 0 && stack != null
            && marker.getArea()
                .contains(x, y)) {
            selected = HologramCarriedController.template(stack);
            invalid = selected == null;
        }
        return true;
    }

    @Override
    public boolean onMousePressed(int button) {
        int x = getContext().getAbsMouseX(), y = getContext().getAbsMouseY();
        if (getMainPanel().getArea()
            .contains(x, y)) {
            super.onMousePressed(button);
            return true;
        }
        if (!NEIClientConfig.isEnabled() || NEIClientConfig.isHidden()) return true;
        // MUI2 unfocuses NEI after every consumed mouse event. Leave only the search field to NEI itself.
        if (LayoutManager.searchField != null && LayoutManager.searchField.isVisible()
            && LayoutManager.searchField.contains(x, y)) {
            searchClick = true;
            return false;
        }
        if (button == 0) dragging = HologramAeNeiIntegration.sampleAt(x, y);
        if (dragging == null) HologramAeNeiIntegration.safeClick(x, y, button);
        return true;
    }

    @Override
    public boolean onMouseDrag(int button, long elapsed) {
        return !searchClick;
    }

    @Override
    public boolean onMouseRelease(int button) {
        if (searchClick) {
            searchClick = false;
            return false;
        }
        super.onMouseRelease(button);
        if (dragging != null) {
            acceptDrop(getContext().getAbsMouseX(), getContext().getAbsMouseY(), dragging, button);
            dragging = null;
        }
        return true;
    }

    @Override
    public boolean onMouseScroll(UpOrDown direction, int amount) {
        HologramAeNeiIntegration
            .safeScroll(getContext().getAbsMouseX(), getContext().getAbsMouseY(), direction == UpOrDown.DOWN ? -1 : 1);
        return true;
    }

    @Override
    public boolean onKeyPressed(char character, int key) {
        if (HologramAeNeiIntegration.safeKey(character, key)) return true;
        if (key == Keyboard.KEY_ESCAPE || key == mc.gameSettings.keyBindInventory.getKeyCode()) finish(null);
        return true;
    }

    @Override
    public void drawForeground() {
        super.drawForeground();
        if (dragging != null)
            GuiDraw.drawItem(dragging, getContext().getAbsMouseX() + 6, getContext().getAbsMouseY() + 6, 16, 16, 500);
    }
}
