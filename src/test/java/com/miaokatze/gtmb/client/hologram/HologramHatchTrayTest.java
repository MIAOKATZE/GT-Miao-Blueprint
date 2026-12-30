// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.hologram.TestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.util.UUID;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.EntityClientPlayerMP;
import net.minecraft.entity.player.InventoryPlayer;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;

import org.junit.jupiter.api.Test;

import com.cleanroommc.modularui.api.UpOrDown;
import com.cleanroommc.modularui.screen.viewport.ModularGuiContext;
import com.miaokatze.gtmb.hologram.HologramNativeSavedWorldRegression;
import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;

import gregtech.api.GregTechAPI;
import gregtech.api.metatileentity.implementations.MTEHatchOutput;
import gregtech.common.blocks.ItemMachines;

public class HologramHatchTrayTest {

    @Test
    void eachCellOwnsItsEdgesButNotTheHotbarGap() {
        var tray = new HologramHatchTray();
        for (boolean records : new boolean[] { false, true }) {
            int top = records ? 53 : 14;
            assertEquals(top + 75, tray.height(records));
            for (int row = 0; row < 4; row++) for (int col = 0; col < 9; col++) {
                int x = col * 18, y = top + row * 18 + (row == 3 ? 3 : 0), slot = 9 * row + col;
                assertEquals(slot, tray.hit(x, y, records));
                assertEquals(slot, tray.hit(x + 17, y + 17, records));
                assertEquals(row == 3 ? col : slot + 9, HologramPaletteChoices.inventorySlot(slot));
            }
            for (int y = top + 54; y < top + 57; y++) assertEquals(-1, tray.hit(81, y, records));
            assertEquals(-1, tray.hit(-1, top, records));
            assertEquals(-1, tray.hit(162, top, records));
            assertEquals(-1, tray.hit(0, top + 75, records));
        }
    }

    // Only the pointer coordinates normally supplied by MUI are synthetic; use the real widget callbacks.
    private static final class Pointer extends ModularGuiContext {

        int x, y;

        Pointer() {
            super(null);
        }

        void at(int x, int y) {
            this.x = x;
            this.y = y;
        }

        @Override
        public int getMouseX() {
            return x;
        }

        @Override
        public int getMouseY() {
            return y;
        }
    }

    private static <T> T fieldsOnly(Class<T> type) throws Exception {
        Class<?> u = Class.forName("sun.misc.Unsafe");
        return type.cast(
            u.getMethod("allocateInstance", Class.class)
                .invoke(field(u, "theUnsafe").get(null), type));
    }

    /** Standalone Forge registry fixture; uses an isolated account directory. Opens no client or display. */
    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(HologramHatchTrayTest.class, args)) return;
        HologramNativeSavedWorldRegression.withOfflineRegistries(() -> {
            try {
                var directory = java.nio.file.Files.createTempDirectory(new File(".").toPath(), "tray-")
                    .toFile();
                try {
                    callbacks(directory);
                } finally {
                    org.apache.commons.io.FileUtils.deleteDirectory(directory);
                }
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        });
        System.out.println("PASS: workstation drag, stock identity, stale/disabled drops, panel wheel and thumb edges");
    }

    private static void callbacks(File dir) throws Exception {
        var client = fieldsOnly(Minecraft.class);
        client.thePlayer = fieldsOnly(EntityClientPlayerMP.class);
        client.thePlayer.inventory = new InventoryPlayer(client.thePlayer);
        var block = new Block(Material.iron) {};
        Block.blockRegistry.addObject(4060, "gtmb:offline_tray_sample", block);
        var item = new ItemMachines(block);
        Item.itemRegistry.addObject(4060, "gtmb:offline_tray_sample", item); // private registry loader
        int meta = GregTechAPI.METATILEENTITIES.length - 1;
        assertNull(GregTechAPI.METATILEENTITIES[meta]);
        var singleton = field(Minecraft.class, "theMinecraft");
        Object previous = singleton.get(null);
        var account = HologramConfigurationPresets.forPlayer(dir, new UUID(0, 390));
        try (var bar = new HologramHatchBar(() -> account); var model = new HologramHatchTrayModel(null)) {
            singleton.set(null, client);
            GregTechAPI.METATILEENTITIES[meta] = fieldsOnly(MTEHatchOutput.class);
            var held = new ItemStack(item, 11, meta);
            held.setTagCompound(nbtString("batch", "A"));
            client.thePlayer.inventory.currentItem = 8;
            client.thePlayer.inventory.mainInventory[8] = held;
            set(model, "bar", bar);
            assertNull(model.item(71), "fixture must start with an empty last marker");
            var widget = new HologramHatchTrayWidget(model);
            var mouse = new Pointer();
            set(widget, "context", mouse);
            set(widget, "valid", true);
            widget.getArea().width = 202; // tray begins at local x=20
            var tray = (HologramHatchTray) get(widget, "tray");

            mouse.at(181, 108);
            widget.onMousePressed(0); // gap above the hotbar
            mouse.at(20, 14);
            widget.onMouseRelease(0);
            assertNull(model.item(36));
            mouse.at(181, 127);
            widget.onMousePressed(0);
            mouse.at(20, 14);
            widget.onMouseRelease(0);
            assertEquals(
                "A",
                model.item(36)
                    .getTagCompound()
                    .getString("batch"));

            mouse.at(20, 32);
            assertEquals(36, tray.hit(0, 14, true));
            widget.onMousePressed(0);
            mouse.x = 900;
            widget.onMouseDrag(0, 1);
            widget.onMouseRelease(0);
            assertEquals(71, tray.hit(161, 31, true));
            mouse.at(181, 127);
            widget.onMousePressed(0); // last hotbar stack, not slot 35 of mainInventory
            mouse.y = 31;
            widget.onMouseDrag(0, 2);
            widget.onMouseRelease(0); // last marker
            assertSame(held, client.thePlayer.inventory.getCurrentItem());
            assertEquals(11, held.stackSize);
            var saved = model.item(71);
            assertNotNull(saved);
            assertSame(item, saved.getItem());
            assertEquals(meta, saved.getItemDamage());
            assertTrue(ItemStack.areItemStackTagsEqual(held, saved));
            assertEquals(1, saved.stackSize);

            mouse.y = 127;
            widget.onMousePressed(0);
            held.getTagCompound()
                .setString("batch", "B");
            mouse.at(163, 31);
            widget.onMouseRelease(0);
            assertNull(model.item(70), "changed source must not complete the old drag");
            assertEquals(
                "A",
                model.item(71)
                    .getTagCompound()
                    .getString("batch"));

            var panel = HologramChoicePanel.INSTANCE;
            set(HologramHatchTrayModel.WORLD, "bar", bar);
            set(panel, "inventory", true);
            assertTrue(panel.layout(800, 480, 94, 0, 0, 0));
            assertEquals(28 + tray.height(true) + 19, (int) get(panel, "height"));
            assertTrue(panel.inventoryY() < 480 - 36);
            var worldTray = (HologramHatchTray) get(panel, "tray");
            int x = 8 + (HologramChoicePanel.columnWidth(800) - 162) / 2, y = 94 + 23;
            panel.scroll(x - 1, y + 14, -120);
            assertEquals(36, worldTray.hit(0, 14, true));
            for (int i = 0; i < 30; i++) panel.scroll(x + 161, y + 38, -120);
            assertEquals(71, worldTray.hit(161, 31, true));
            panel.scroll(x, y + 39, 120);
            assertEquals(63, worldTray.hit(0, 14, true));
            for (int i = 0; i < 30; i++) panel.scroll(x, y, 120);
            assertEquals(36, worldTray.hit(0, 14, true));

            mouse.at(181, 127);
            widget.onMousePressed(0);
            bar.setEnabled(false);
            mouse.y = 31;
            widget.onMouseRelease(0);
            assertFalse(widget.onMouseScroll(UpOrDown.UP, 1));
            panel.scroll(x, y, -120);
            assertEquals(36, worldTray.hit(0, 14, true));
            assertEquals(0, tray.hit(0, 14, model.records()));
            assertNull(model.item(71));
            bar.setEnabled(true);
            assertTrue(bar.enabled());
            boolean original = HologramClient.hatchRecords;
            try {
                HologramClient.hatchRecords = false;
                assertFalse(model.records(), "client switch must hide records for an enabled account");
                assertEquals(89, tray.height(model.records()));
                assertEquals(0, tray.hit(0, 14, model.records()));
                assertTrue(panel.layout(800, 480, 94, 0, 0, 0));
                assertEquals(28 + 89 + 19, (int) get(panel, "height"));
                assertTrue(panel.inventoryY() > y + tray.height(false), "Inventory toggle must be below the last row");
                panel.scroll(x, y + 14, -120);
                assertEquals(0, worldTray.hit(0, 14, HologramHatchTrayModel.WORLD.records()));
            } finally {
                HologramClient.hatchRecords = original;
            }
            assertEquals(36, worldTray.hit(0, 14, model.records()), "hidden wheel must not scroll the saved row");
            assertEquals(
                "A",
                model.item(71)
                    .getTagCompound()
                    .getString("batch"));
            assertEquals(11, held.stackSize);
            panel.hide();
        } finally {
            singleton.set(null, previous);
            GregTechAPI.METATILEENTITIES[meta] = null;
        }
    }
}
