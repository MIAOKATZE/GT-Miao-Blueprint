// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiTextField;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import org.lwjgl.input.Keyboard;

import com.miaokatze.gtmb.hologram.HologramControllerMaterialCounts;

/** One focused editor. Values always refer to a real option, never an ordinal in the list. */
final class HologramChannelInput {

    private NBTTagCompound focused;
    private GuiTextField field;
    private boolean invalid, replace;
    private long due;
    private int pending = -1;

    static ItemStack casing(HologramState source) {
        var counts = source.controllerMaterialCounts;
        if (counts == null || counts.rows()
            .isEmpty()) {
            var builder = new HologramControllerMaterialCounts.Builder();
            for (var c : source.cells) if (!c.anchor && c.targetStack != null)
                builder.add(HologramControllerMaterialCounts.material(c.targetStack, false));
            counts = builder.seal();
        }
        long most = 0;
        ItemStack result = null;
        for (var row : counts.rows()) {
            var id = row.identity();
            if (row.cells() <= most || !(id.item() instanceof ItemBlock)
                || id.item() instanceof gregtech.common.blocks.ItemMachines) continue;
            var stack = new ItemStack(id.item(), 1, id.damage());
            if (net.minecraft.block.Block
                .getBlockFromItem(stack.getItem()) instanceof gregtech.api.interfaces.IHeatingCoil) continue;
            most = row.cells();
            result = stack;
        }
        return result;
    }

    boolean focused() {
        return focused != null;
    }

    boolean active(NBTTagCompound cap) {
        return focused == cap;
    }

    void clear() {
        focused = null;
        field = null;
        pending = -1;
        due = 0;
        invalid = false;
    }

    boolean invalid() {
        return invalid;
    }

    void focus(NBTTagCompound cap, int index) {
        focused = cap;
        field = new GuiTextField(Minecraft.getMinecraft().fontRenderer, 0, 0, 40, 17);
        field.setMaxStringLength(11);
        field.setText(Integer.toString(HologramChannelChoices.value(cap, index)));
        field.setFocused(true);
        replace = true;
    }

    String text() {
        String v = field.getText();
        int at = field.getCursorPosition();
        return v.substring(0, at) + "|" + v.substring(at);
    }

    boolean due() {
        return due != 0 && System.nanoTime() >= due;
    }

    int key(char c, int key) {
        if (key == Keyboard.KEY_ESCAPE || key == Keyboard.KEY_RETURN
            || key == Keyboard.KEY_NUMPADENTER
            || key == Keyboard.KEY_TAB) {
            int result = key == Keyboard.KEY_ESCAPE || invalid ? -1 : pending;
            clear();
            return result;
        }
        if (c == 0 && key >= Keyboard.KEY_1 && key <= Keyboard.KEY_0)
            c = (char) ('0' + (key - Keyboard.KEY_1 + 1) % 10);
        if (replace && (c >= '0' && c <= '9' || c == '-')) field.setText(Character.toString(c));
        else if (c >= '0' && c <= '9' || c == '-' || c < 32 || c == 127) field.textboxKeyTyped(c, key);
        replace = false;
        int option = -1;
        try {
            option = HologramChannelChoices.find(focused, Integer.parseInt(field.getText()));
        } catch (NumberFormatException incomplete) {
            // Empty text or a lone minus can be an intermediate keystroke.
        }
        invalid = option < 0;
        pending = option;
        due = invalid ? 0 : System.nanoTime() + 450_000_000L;
        return -1;
    }
}
