// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.ChatComponentText;
import net.minecraftforge.fluids.FluidStack;

import org.lwjgl.input.Keyboard;

import com.miaokatze.gtmb.client.hologram.HologramOrderLayout.Material;
import com.miaokatze.gtmb.client.hologram.HologramOrderLayout.Order;
import com.miaokatze.gtmb.hologram.HologramOrderCenter;
import com.miaokatze.gtmb.hologram.HologramOrderCenter.Command;

import cpw.mods.fml.client.registry.ClientRegistry;

/** One foreground order centre per connection. Only the expanded order receives material details. */
public final class HologramOrderClient {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
        .withZone(ZoneId.systemDefault());
    private static KeyBinding key;
    private static int pending;
    private static HologramOrderClient current;

    private final long session;
    private NBTTagCompound index;
    private NBTTagCompound detail;
    private List<Material> expandedMaterials;
    private String selected;
    private HologramOrderScreen screen;

    private HologramOrderClient(NBTTagCompound data) {
        session = data.getLong("session");
        selected = data.getString("focus");
        index = data;
        detail = data.getCompoundTag("detail");
        expandedMaterials = materials(detail.getTagList("rows", 10));
    }

    public static void install() {
        key = new KeyBinding("gtmb.key.orders", Keyboard.KEY_O, "gtmb.hologram.camera.category");
        ClientRegistry.registerKeyBinding(key);
        HologramOrderCenter.listen((reply, inbound) -> {
            Minecraft mc = Minecraft.getMinecraft();
            mc.func_152344_a(() -> { if (mc.getNetHandler() == inbound && mc.thePlayer != null) receive(mc, reply); });
        });
    }

    static void disconnected() {
        current = null;
        pending = 0;
    }

    static String hint() {
        String name = GameSettings.getKeyDisplayString(key == null ? Keyboard.KEY_O : key.getKeyCode());
        return pending == 0 ? projectorOr("orders.hint", "%s  AE orders", name)
            : projectorOr("orders.pendingHint", "%s  AE orders · %s ready", name, pending);
    }

    static boolean keyInput() {
        if (key == null || !Keyboard.isCreated()
            || !Keyboard.getEventKeyState()
            || Keyboard.isRepeatEvent()
            || key.getKeyCode() <= 0
            || Keyboard.getEventKey() != key.getKeyCode()
            || !HologramClient.projectorWorld()
            || HologramKeyBindings.modifiers() != 0) return false;
        HologramOrderCenter.request(Command.OPEN, 0, null, null);
        return true;
    }

    private static void receive(Minecraft mc, NBTTagCompound data) {
        if (data.hasKey("pending", 3) && pending != data.getInteger("pending")) {
            pending = data.getInteger("pending");
            HologramClient.invalidateHudCache();
        }
        if (data.hasKey("statusKey", 8)) {
            mc.thePlayer.addChatMessage(
                new ChatComponentText(
                    projectorOr(data.getString("statusKey"), "Order unavailable. Reopen the order center.")));
        }
        if (data.hasKey("resumeSnapshot", 10) || data.hasKey("discardSnapshot", 10) || data.hasKey("statusKey", 8)) {
            if (data.hasKey("resumeSnapshot", 10) && mc.currentScreen instanceof HologramOrderScreen)
                mc.displayGuiScreen(null);
            long ticket = data.getLong("session");
            HologramOrderSnapshot
                .receive(data, (id, token) -> HologramOrderCenter.request(Command.ACK, ticket, id, token));
        }
        if (data.getBoolean("open")) {
            current = new HologramOrderClient(data);
            current.open();
        } else if (current != null && current.session == data.getLong("session")) {
            current.refresh(data);
        }
    }

    private void open() {
        screen = new HologramOrderScreen(
            orders("mine"),
            orders("network"),
            orders("history"),
            this::act,
            index.getBoolean("canTeleport"));
        screen.onClose(() -> {
            if (current == this) {
                current = null;
                HologramOrderCenter.request(Command.CLOSE, session, null, null);
            }
        });
        screen.open();
        if (!selected.isEmpty()) screen.select(selected);
        screen.onSelection(id -> {
            if (id.equals(selected)) return;
            selected = id;
            if (id.isEmpty()) HologramOrderCenter.request(Command.COLLAPSE, session, null, null);
            else HologramOrderCenter.request(Command.DETAILS, session, id, null);
        });
    }

    private void applyProgress(String source, NBTTagCompound changes) {
        NBTTagList orders = index.getTagList(source, 10);
        for (int i = 0; i < orders.tagCount(); i++) {
            NBTTagCompound row = orders.getCompoundTagAt(i);
            String id = row.getString("orderId");
            if (!row.getBoolean("active") || !changes.hasKey(id, 4)) continue;
            long done = changes.getLong(id);
            row.setLong("done", done);
            screen.progress(id, percent(done, row.getLong("total"), false));
        }
    }

    private void refresh(NBTTagCompound data) {
        if (data.hasKey("increments", 10)) {
            NBTTagCompound changes = data.getCompoundTag("increments");
            applyProgress("mine", changes);
            applyProgress("network", changes);
            return;
        }
        if (data.hasKey("mine", 9)) index = data;
        else if (!data.hasKey("detail", 10)) return;
        NBTTagCompound expanded = data.getCompoundTag("detail");
        if (selected.equals(expanded.getString("orderId"))) {
            detail = expanded;
            expandedMaterials = materials(detail.getTagList("rows", 10));
            if (detail.getBoolean("active")) {
                NBTTagCompound initial = new NBTTagCompound();
                initial.setLong(selected, detail.getLong("done"));
                applyProgress("mine", initial);
                applyProgress("network", initial);
            }
        }
        screen.update(orders("mine"), orders("network"), orders("history"), index.getBoolean("canTeleport"));
    }

    private void act(String operation, String id) {
        if (current != this || id.isEmpty()) return;
        if ("archive".equals(operation)) {
            HologramOrderCenter.request(Command.ARCHIVE, session, id, null);
            return;
        }
        if (!"teleport".equals(operation) && !"review".equals(operation)) return;
        NBTTagList rows = index.getTagList("mine", 10);
        for (int i = 0; i < rows.tagCount(); i++) {
            NBTTagCompound order = rows.getCompoundTagAt(i);
            if (!id.equals(order.getString("orderId")) || !"complete".equals(order.getString("state"))) continue;
            NBTTagCompound snapshot = order.getCompoundTag("context")
                .getCompoundTag("snapshot");
            HologramOrderSnapshot.prepare(snapshot, () -> {
                if (current == this && id.equals(selected))
                    HologramOrderCenter.request(Command.RESUME, session, id, null);
                else HologramOrderSnapshot.cancelPrepare();
            });
            return;
        }
    }

    private List<Order> orders(String source) {
        NBTTagList input = index.getTagList(source, 10);
        List<Order> result = new ArrayList<>(input.tagCount());
        for (int i = 0; i < input.tagCount(); ++i) {
            NBTTagCompound row = input.getCompoundTagAt(i);
            NBTTagCompound context = row.getCompoundTag("context");
            NBTTagCompound snapshot = context.getCompoundTag("snapshot");
            String id = row.getString("orderId");
            boolean shared = !row.getBoolean("mine");
            boolean locked = context.getBoolean("locked") || snapshot.getBoolean("locked");
            boolean blueprint = "blueprint".equals(context.getString("kind"));
            String site = shared ? row.getString("ownerName") : position(context, locked);
            String name = context.getString("name");
            if (name.isEmpty()) name = projectorOr("orders.unnamed", "Material order");
            String time = TIME.format(Instant.ofEpochMilli(row.getLong("created")));
            int state = "history".equals(source) ? 4 : status(row.getString("state"));
            if (state == 1 && !snapshot.hasKey("id", 8)) state = 5;
            int percent = percent(row.getLong("done"), row.getLong("total"), "complete".equals(row.getString("state")));
            List<Material> materials = id.equals(detail.getString("orderId")) ? expandedMaterials
                : java.util.Collections.emptyList();
            ItemStack icon = item(context.getCompoundTag("icon"));
            if (icon == null) icon = Minecraft.getMinecraft().thePlayer.getHeldItem();
            result.add(
                new Order(
                    id,
                    name,
                    site,
                    shared,
                    time,
                    !locked,
                    blueprint,
                    Math.max(1, context.getInteger("count")),
                    state,
                    percent,
                    icon,
                    materials));
        }
        return result;
    }

    static int percent(long done, long total, boolean complete) {
        if (complete) return 100;
        if (total <= 0 || done <= 0) return 0;
        return (int) Math.min(99, 100.0 * done / total);
    }

    private static int status(String value) {
        switch (value) {
            case "crafting":
                return 0;
            case "complete":
                return 1;
            case "planning":
                return 6;
            case "waiting_cpu":
                return 2;
            case "waiting_player":
                return 7;
            default:
                return 3;
        }
    }

    private static String position(NBTTagCompound context, boolean locked) {
        if (!locked || !context.hasKey("x", 3)) return projectorOr("orders.noSite", "No site yet");
        int dimension = context.getInteger("dimension");
        String place;
        switch (dimension) {
            case 0:
                place = projectorOr("orders.overworld", "Overworld");
                break;
            case -1:
                place = projectorOr("orders.nether", "Nether");
                break;
            case 1:
                place = projectorOr("orders.end", "The End");
                break;
            default:
                place = projectorOr("orders.dimension", "DIM %s", dimension);
        }
        return place + "  " + context.getInteger("x") + ", " + context.getInteger("y") + ", " + context.getInteger("z");
    }

    private static ItemStack item(NBTTagCompound tag) {
        return tag.hasKey("id", 99) ? ItemStack.loadItemStackFromNBT(tag) : null;
    }

    private static List<Material> materials(NBTTagList rows) {
        List<Material> result = new ArrayList<>(rows.tagCount());
        for (int i = 0; i < rows.tagCount(); ++i) {
            NBTTagCompound row = rows.getCompoundTagAt(i);
            String label = row.getString("label");
            int state = status(row.getString("state"));
            long count = row.getLong("amount");
            if ("fluid".equals(row.getString("kind"))) {
                FluidStack fluid = FluidStack.loadFluidStackFromNBT(row.getCompoundTag("fluid"));
                result.add(new Material(fluid, fluid == null ? label : fluid.getLocalizedName(), count, state));
            } else {
                ItemStack item = item(row.getCompoundTag("item"));
                result.add(
                    new Material(
                        item,
                        item == null ? label : HologramMaterialRowPresentation.itemName(item, ""),
                        count,
                        state));
            }
        }
        return result;
    }
}
