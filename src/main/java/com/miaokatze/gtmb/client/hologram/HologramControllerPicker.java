// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.cleanroommc.modularui.ModularUI;
import com.cleanroommc.modularui.drawable.ItemDrawable;
import com.cleanroommc.modularui.factory.ClientGUI;
import com.cleanroommc.modularui.widgets.Dialog;
import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;
import com.miaokatze.gtmb.hologram.HologramControllerSelection;

/** The server catalogue and the local NEI template share the same detached controller workbench. */
final class HologramControllerPicker {

    private static long sequence;
    private static HologramControllerPicker active;
    private static ItemStack rememberedController;
    private static NBTTagCompound rememberedSettings;
    private static java.lang.ref.WeakReference<Object> rememberedConnection = new java.lang.ref.WeakReference<>(null);

    private final HologramScreen parent;
    private final Object connection, world, player;
    private final int slot, dimension;
    private final ItemStack original;
    private final ItemStack unlinked;
    private String tool;
    private final List<HologramControllerPickerLayout.Row> incoming = new ArrayList<>();
    private final List<ItemStack> incomingStacks = new ArrayList<>();
    private final List<ItemStack> catalogStacks = new ArrayList<>();
    private final Dialog<Void> dialog = new Dialog<>("gtmb_controller_picker");
    private final HologramControllerPickerLayout layout;
    private long catalog, request, deadline;
    private ItemStack template;

    private HologramControllerPicker(HologramScreen parent) {
        this.parent = parent;
        Minecraft mc = Minecraft.getMinecraft();
        world = mc.theWorld;
        player = mc.thePlayer;
        connection = mc.getNetHandler();
        slot = mc.thePlayer.inventory.currentItem;
        dimension = mc.thePlayer.dimension;
        original = mc.thePlayer.getHeldItem();
        tool = HologramLibraryClient.projectorId(original);
        unlinked = tool.isEmpty() && original != null ? original.copy() : null;
        layout = new HologramControllerPickerLayout(
            HologramEditorTheme.SKIN,
            HologramControllerPicker::word,
            this::select,
            this::cancel,
            this::reload,
            ModularUI.Mods.NEI.isLoaded() ? this::browse : null);
    }

    static void install() {
        HologramControllerSelection.listen((reply, inbound) -> {
            Minecraft mc = Minecraft.getMinecraft();
            mc.func_152344_a(() -> { if (active != null && active.connection == inbound) active.receive(reply); });
        });
    }

    static String word(String key) {
        return HologramUiText.projector("controller_selection." + key);
    }

    static void rememberCarried(ItemStack controller, NBTTagCompound settings) {
        Minecraft mc = Minecraft.getMinecraft();
        if (controller == null || mc == null || mc.getNetHandler() == null) {
            clearRememberedCarried();
            return;
        }
        rememberedController = controller.copy();
        rememberedSettings = settings == null ? null : (NBTTagCompound) settings.copy();
        rememberedConnection = new java.lang.ref.WeakReference<>(mc.getNetHandler());
    }

    static ItemStack rememberedController(Minecraft mc) {
        return mc != null && mc.getNetHandler() == rememberedConnection.get() && rememberedController != null
            ? rememberedController.copy()
            : null;
    }

    static NBTTagCompound rememberedSettings(Minecraft mc) {
        return mc != null && mc.getNetHandler() == rememberedConnection.get() && rememberedSettings != null
            ? (NBTTagCompound) rememberedSettings.copy()
            : null;
    }

    static void clearRememberedCarried() {
        rememberedController = null;
        rememberedSettings = null;
        rememberedConnection.clear();
    }

    static HologramState retainedPreview(Minecraft client) {
        if (client.thePlayer == null) return null;
        HologramState local = HologramLocalPlacement.INSTANCE.heldPreview(client);
        if (local == null) local = HologramLocalControllerGhost.retainedPreview(client);
        if (local != null) return local;
        HologramState server = HologramClient.state;
        String id = HologramLibraryClient.projectorId(client.thePlayer.getHeldItem());
        return server != null && HologramClient.currentSnapshotWorld(client.theWorld)
            && server.data.getInteger("dimension") == client.thePlayer.dimension
            && !id.isEmpty()
            && id.equals(server.data.getString("toolId"))
            && server.data.getBoolean("target")
            && !server.cells.isEmpty() ? server : null;
    }

    static void open(HologramScreen parent) {
        Minecraft mc = Minecraft.getMinecraft();
        if (!parent.canChooseController() || mc.thePlayer == null
            || mc.theWorld == null
            || !ItemNekoHologramProjector.isProjector(mc.thePlayer.getHeldItem())) return;
        parent.openDialog("gtmb_controller_picker", (owner, user) -> {
            HologramControllerPicker picker = new HologramControllerPicker(parent);
            active = picker;
            picker.dialog.onCloseAction(picker::closed);
            picker.layout.mount(
                picker.dialog,
                owner.getScreen()
                    .getScreenArea().width,
                owner.getScreen()
                    .getScreenArea().height);
            picker.reload();
            return picker.dialog;
        }, parent::canChooseController);
    }

    static boolean back(HologramScreen parent) {
        if (active == null || active.parent != parent || !active.dialog.isOpen()) return false;
        active.cancel();
        return true;
    }

    static void tick(HologramScreen parent) {
        if (active == null || active.parent != parent) return;
        if (!active.ownerCurrent()) active.dialog.closeIfOpen();
        else if (Minecraft.getMinecraft().currentScreen == parent) {
            if (active.template != null) active.load(active.template);
            else if (active.request != 0 && System.nanoTime() > active.deadline) active.failed("unavailable");
        }
    }

    private void browse() {
        parent.deferAction(
            () -> { if (ownerCurrent() && dialog.isOpen()) new HologramControllerSampleScreen(this).open(); });
    }

    void returnFromBrowser(ItemStack selected) {
        if (!ownerCurrent()) return;
        template = selected;
        ClientGUI.open(parent);
    }

    boolean ownerCurrent() {
        Minecraft mc = Minecraft.getMinecraft();
        // Server pages can arrive while MUI2 suspends the parent underneath our NEI window.
        if (active != this
            || mc.currentScreen != parent && !HologramControllerSampleScreen.ownedBy(mc.currentScreen, this)
            || mc.theWorld != world
            || mc.getNetHandler() != connection
            || player == null
            || player != mc.thePlayer
            || slot != mc.thePlayer.inventory.currentItem
            || dimension != mc.thePlayer.dimension) return false;
        ItemStack held = mc.thePlayer.getHeldItem();
        if (!ItemNekoHologramProjector.isProjector(held)) return false;
        String heldId = HologramLibraryClient.projectorId(held);
        if (heldId.isEmpty())
            return unlinked != null && (held == original || ItemStack.areItemStacksEqual(unlinked, held));
        return tool.isEmpty() ? HologramScreen.sameToolWithFirstIdentity(unlinked, held) : tool.equals(heldId);
    }

    private void reload() {
        if (!ownerCurrent()) return;
        catalog = ++sequence;
        request = catalog;
        deadline = System.nanoTime() + 60_000_000_000L;
        incoming.clear();
        incomingStacks.clear();
        catalogStacks.clear();
        layout.catalog(java.util.Collections.emptyList());
        layout.status("loading", true);
        if (!HologramControllerSelection.list(catalog, tool, slot, dimension)) failed("unavailable");
    }

    private void select(HologramControllerPickerLayout.Row row) {
        if (request != 0 || !ownerCurrent() || row == null || row.index < 0 || row.index >= catalogStacks.size())
            return;
        ItemStack chosen = catalogStacks.get(row.index);
        if (chosen == null) {
            failed("unavailable");
            return;
        }
        load(chosen);
    }

    private void load(ItemStack chosen) {
        template = null;
        dialog.closeIfOpen();
        if (parent.canChooseController()) parent.openCarriedController(chosen.copy(), null);
    }

    private void receive(NBTTagCompound reply) {
        long id = reply.getLong("id");
        if (!ownerCurrent() || request == 0 || id <= 0 || id != request) return;
        if (catalog != reply.getLong("catalogId")) return;
        String problem = reply.getString("statusKey");
        if (!problem.isEmpty()) {
            failed(
                problem.startsWith("controller_selection.") ? problem.substring("controller_selection.".length())
                    : "unavailable");
            return;
        }
        String assignedTool = reply.getString("tool");
        if (!assignedTool.isEmpty()) {
            if (!tool.isEmpty() && !tool.equals(assignedTool)) return;
            tool = assignedTool;
            if (!ownerCurrent()) return;
        }
        if (reply.getInteger("offset") != incoming.size()) {
            failed("stale");
            return;
        }
        NBTTagList rows = reply.getTagList("rows", 10);
        for (int i = 0; i < rows.tagCount(); i++) {
            NBTTagCompound row = rows.getCompoundTagAt(i);
            ItemStack stack = ItemStack.loadItemStackFromNBT(row.getCompoundTag("item"));
            long available = row.getLong("available");
            if (stack == null || available <= 0 || row.getInteger("index") != incoming.size()) {
                failed("stale");
                return;
            }
            String identity = Item.itemRegistry.getNameForObject(stack.getItem()) + "@" + stack.getItemDamage();
            identity += " · #" + (row.getInteger("index") + 1);
            incoming.add(
                new HologramControllerPickerLayout.Row(
                    incoming.size(),
                    stack.getDisplayName(),
                    identity,
                    new ItemDrawable(stack),
                    available));
            incomingStacks.add(stack);
        }
        deadline = System.nanoTime() + 60_000_000_000L;
        if (reply.getBoolean("complete")) {
            request = 0;
            catalogStacks.clear();
            catalogStacks.addAll(incomingStacks);
            layout.catalog(incoming);
            incoming.clear();
            incomingStacks.clear();
        }
    }

    private void failed(String key) {
        request = 0;
        incoming.clear();
        incomingStacks.clear();
        layout.status(key, false);
    }

    private void cancel() {
        dialog.closeIfOpen();
    }

    private void closed() {
        if (active == this) active = null;
        template = null;
        if (catalog != 0 && Minecraft.getMinecraft()
            .getNetHandler() == connection)
            HologramControllerSelection.cancel(++sequence, tool, slot, dimension, catalog);
        request = catalog = 0;
        incoming.clear();
        incomingStacks.clear();
    }
}
