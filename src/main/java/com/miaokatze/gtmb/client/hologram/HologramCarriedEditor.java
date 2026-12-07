// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.lang.ref.WeakReference;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Offset;
import com.miaokatze.gtmb.hologram.HologramNetwork;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire;

/** Binds one server-owned inventory declaration to the editor and its temporary local placement. */
final class HologramCarriedEditor {

    private static String session = "";
    private static int slot;
    private static WeakReference<Object> connection = new WeakReference<>(null), player = new WeakReference<>(null),
        world = new WeakReference<>(null);
    private static WeakReference<HologramScreen> prepareScreen = new WeakReference<>(null);
    private static long prepareRevision, prepareSequence;
    private static HologramScreen offerScreen;
    private static int offerIndex = -1;
    private static long offerRevision;
    private static HologramState.Cell offer;

    private HologramCarriedEditor() {}

    static void installed(HologramState draft) {
        Minecraft mc = Minecraft.getMinecraft();
        session = draft.session;
        connection = new WeakReference<>(mc.getNetHandler());
        player = new WeakReference<>(mc.thePlayer);
        world = new WeakReference<>(mc.theWorld);
        slot = mc.thePlayer.inventory.currentItem;
        prepareScreen.clear();
        clearOffers();
    }

    static boolean editing(HologramState view) {
        return view != null && view.data.getBoolean("controllerSelectionEditing");
    }

    static boolean held(HologramState draft) {
        Minecraft mc = Minecraft.getMinecraft();
        return mc.thePlayer != null && mc.theWorld != null
            && draft != null
            && draft.session.equals(session)
            && mc.getNetHandler() == connection.get()
            && mc.thePlayer == player.get()
            && mc.theWorld == world.get()
            && mc.thePlayer.dimension == draft.data.getInteger("dimension")
            && mc.thePlayer.inventory.currentItem == slot
            && draft.data.getString("toolId")
                .equals(HologramLibraryClient.projectorId(mc.thePlayer.getHeldItem()));
    }

    static boolean sameDraft(HologramState first, HologramState second) {
        return first != null && second != null
            && second.data.getBoolean("controllerSelectionPlacement")
            && first.session.equals(second.session)
            && first.data.getLong("controllerEditRevision") == second.data.getLong("controllerEditRevision");
    }

    static boolean canPrepare(HologramUiModules ui) {
        HologramState draft = ui.session.state();
        return editing(draft) && held(draft)
            && sameDraft(draft, HologramClient.state)
            && !draft.cells.isEmpty()
            && ui.session.editable()
            && ui.session.pendingSequence() < 0;
    }

    static void prepare(HologramUiModules ui) {
        if (!canPrepare(ui)) return;
        prepareScreen = new WeakReference<>(ui.host.parent());
        prepareRevision = ui.session.state().data.getLong("controllerEditRevision");
        long before = ui.session.sequence();
        NBTTagCompound request = new NBTTagCompound();
        request.setLong("controllerEditRevision", prepareRevision);
        ui.session.send("prepareControllerPlacement", request, true);
        prepareSequence = ui.session.sequence();
        if (prepareSequence <= before) prepareScreen.clear();
    }

    static boolean snapshot(HologramState next) {
        var local = HologramLocalPlacement.INSTANCE;
        local.carriedSnapshot(next);
        HologramScreen pending = prepareScreen.get();
        if (next.data.getBoolean("controllerSelectionPlacement") && !held(next)) {
            prepareScreen.clear();
            return next.data.getInteger("job") == 0;
        }
        if (pending == null) return false;
        if (pending != Minecraft.getMinecraft().currentScreen
            || next.data.getLong("controllerEditRevision") != prepareRevision) {
            prepareScreen.clear();
            return next.data.getBoolean("controllerSelectionPlacement") && next.data.getBoolean("virtualPlacement");
        }
        if (next.data.getLong("uiSequence") < prepareSequence) return false;
        prepareScreen.clear();
        if (!next.data.getBoolean("virtualPlacement") || next.data.getBoolean("virtualLocked")) return false;
        local.installCarried(next);
        return true;
    }

    static void sendWorld(String op, NBTTagCompound request) {
        HologramState draft = HologramClient.state;
        if (!held(draft)) return;
        request.setString("op", op);
        request.setString("session", draft.session);
        request.setLong("planRevision", draft.data.getLong("planRevision"));
        request.setLong("controllerEditRevision", draft.data.getLong("controllerEditRevision"));
        request.setLong("editorWorkspaceEpoch", draft.data.getLong("editorWorkspaceEpoch"));
        HologramClient.stampSemanticRevision(request);
        HologramNetwork.sendAction(request);
    }

    static void requestOffers(HologramUiModules ui) {
        HologramState draft = ui.session.state();
        int index = ui.preview.selected();
        if (!editing(draft) || !held(draft) || index < 0 || index >= draft.cells.size()) return;
        if (offerScreen == ui.host.parent() && offerIndex == index
            && offerRevision == draft.data.getLong("controllerEditRevision")) return;
        offer = null;
        offerScreen = ui.host.parent();
        offerIndex = index;
        offerRevision = draft.data.getLong("controllerEditRevision");
        NBTTagCompound request = new NBTTagCompound();
        request.setInteger("selected", index);
        sendWorld("carriedCellOffers", request);
    }

    static void offers(NBTTagCompound reply, Object inbound) {
        Minecraft mc = Minecraft.getMinecraft();
        HologramState draft = HologramClient.state;
        if (inbound != mc.getNetHandler() || offerScreen == null
            || offerScreen != mc.currentScreen
            || !held(draft)
            || !editing(draft)
            || !draft.session.equals(reply.getString("session"))
            || reply.getLong("controllerEditRevision") != offerRevision
            || reply.getInteger("selectedIndex") != offerIndex
            || offerScreen.ui.preview.selected() != offerIndex
            || offerIndex >= draft.cells.size()
            || draft.data.getLong("controllerEditRevision") != offerRevision) return;
        offer = new HologramState.Cell(draft.cells.get(offerIndex), reply.getCompoundTag("carriedCellOffers"));
        offerScreen.ui.config.syncTargetSelectors();
    }

    static HologramState.Cell detail(HologramScreen screen, HologramState state, int index) {
        return screen == offerScreen && index == offerIndex
            && session.equals(state.session)
            && state.data.getLong("controllerEditRevision") == offerRevision ? offer : null;
    }

    static void clearOffers() {
        offerScreen = null;
        offer = null;
        offerIndex = -1;
    }

    /** Keep the declaration controls, selected GT hatch and visible facing on the normal editor command path. */
    static NBTTagCompound configuration(HologramUiModules ui, String op, NBTTagCompound input) {
        if (!("configure".equals(op) || "clearHatchPreset".equals(op)
            || "pin".equals(op)
            || "hatchFacing".equals(op)
            || "clearPin".equals(op))) return null;
        HologramState draft = ui.session.state();
        NBTTagCompound request = new NBTTagCompound();
        if (!held(draft) || !ui.session.configurationEditable()) return request;
        request.setLong("controllerEditRevision", draft.data.getLong("controllerEditRevision"));
        if ("clearHatchPreset".equals(op)) {
            request.setBoolean("presetActive", false);
        } else if ("configure".equals(op) && input != null) {
            if (input.hasKey("main", 3)) request.setInteger("main", input.getInteger("main"));
            if (input.hasKey("mainExplicit", 1)) request.setBoolean("mainExplicit", input.getBoolean("mainExplicit"));
            if (input.hasKey("channels", 10)) request.setTag(
                "channels",
                input.getTag("channels")
                    .copy());
            if (input.getBoolean("applyHatchPreset")) {
                request.setBoolean("presetActive", true);
                for (String key : new String[] { "hatchTier", "hatchDowngrade", "hatchProfile" })
                    if (input.hasKey(key)) request.setTag(
                        key,
                        input.getTag(key)
                            .copy());
            }
            if (input.hasKey(HologramStockNativeWire.HATCH_PLACEMENT_CHOICES, 9)) {
                var hatches = HologramLocalControllerEdits.choicesByOffset(draft.data.getTagList("hatches", 10));
                var changes = input.getTagList(HologramStockNativeWire.HATCH_PLACEMENT_CHOICES, 10);
                for (int i = 0; i < changes.tagCount(); i++) {
                    var row = (NBTTagCompound) changes.getCompoundTagAt(i)
                        .copy();
                    row.removeTag("index");
                    hatches.put(new Offset(row.getInteger("x"), row.getInteger("y"), row.getInteger("z")), row);
                }
                HologramLocalControllerEdits.putChoices(request, "hatches", hatches);
            }
        } else {
            var hatches = HologramLocalControllerEdits.choicesByOffset(draft.data.getTagList("hatches", 10));
            var selected = ui.preview.selection()
                .indices();
            if (selected.length == 0 && ui.preview.selected() >= 0) selected = new int[] { ui.preview.selected() };
            if (selected.length == 0 || selected.length > HologramStockNativeWire.MAX_EXPLICIT_CHOICES)
                return new NBTTagCompound();
            for (int index : selected) {
                if (index < 0 || index >= draft.cells.size()) return new NBTTagCompound();
                var cell = draft.cells.get(index);
                if (cell.anchor) return new NBTTagCompound();
                var offset = new Offset(cell.dx, cell.dy, cell.dz);
                ItemStack target = "pin".equals(op) && input != null
                    ? ItemStack.loadItemStackFromNBT(input.getCompoundTag("expectedSample"))
                    : cell.targetStack;
                if ("clearPin".equals(op) || !HologramLocalControllerEdits.isNativeHatch(target))
                    hatches.remove(offset);
                else {
                    var row = new NBTTagCompound();
                    row.setInteger("x", cell.dx);
                    row.setInteger("y", cell.dy);
                    row.setInteger("z", cell.dz);
                    row.setInteger("id", target.getItemDamage());
                    row.setInteger("facing", "hatchFacing".equals(op) ? input.getInteger("facing") : -1);
                    hatches.put(offset, row);
                }
            }
            HologramLocalControllerEdits.putChoices(request, "hatches", hatches);
            if (hatches.isEmpty()) request.setTag("hatches", new NBTTagList());
        }
        return request;
    }
}
