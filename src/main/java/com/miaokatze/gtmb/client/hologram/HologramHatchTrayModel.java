// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projector;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.OptionalLong;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.item.ItemStack;

import org.lwjgl.opengl.Display;

import com.cleanroommc.modularui.api.MCHelper;
import com.miaokatze.gtmb.main.GTMiaoBlueprint;

/** Binds display slots to one pane's read-only stock observer and the current draft's own transaction. */
final class HologramHatchTrayModel implements HologramHatchTray.Model, AutoCloseable {

    static final HologramHatchTrayModel WORLD = new HologramHatchTrayModel(null);
    private static final int BAG = HologramHatchBar.SIZE;

    private final HologramUiModules ui;
    private HologramHatchBar bar;
    private int chosen = -1;
    private ItemStack sample;
    private Object owner, screen;
    private HologramState draft;
    private boolean repeating, released;
    private final ArrayDeque<int[]> pending = new ArrayDeque<>();

    HologramHatchTrayModel(HologramUiModules ui) {
        this.ui = ui;
    }

    private HologramHatchBar bar() {
        if (bar == null) bar = new HologramHatchBar();
        return bar;
    }

    @Override
    public boolean records() {
        return HologramClient.hatchRecords && bar().enabled();
    }

    @Override
    public ItemStack item(int index) {
        if (index < 0 || index >= 2 * BAG) return null;
        if (index < BAG) {
            ItemStack stack = HologramPaletteDetail.inventory(Minecraft.getMinecraft(), index);
            return stack == null || stack.stackSize <= 0 ? null : stack;
        }
        if (!HologramClient.hatchRecords) return null;
        ItemStack stack = bar().sample(index - BAG);
        return HologramLocalControllerEdits.isNativeHatch(stack) ? stack : null;
    }

    @Override
    public long count(int index) {
        if (index < 0 || index >= 2 * BAG) return -1;
        if (index >= BAG) return HologramClient.hatchRecords ? bar().available(index - BAG)
            .orElse(-1L) : -1;
        ItemStack stack = item(index);
        return stack == null ? -1 : stack.stackSize;
    }

    @Override
    public void mark(int from, int marker) {
        if (!HologramClient.hatchRecords || marker < 0 || marker >= BAG) return;
        ItemStack stack = item(from);
        if (!HologramLocalControllerEdits.isNativeHatch(stack)) return;
        try {
            if (from < BAG) bar().put(marker, stack);
            else bar().swap(from - BAG, marker);
            if (chosen == from || chosen == BAG + marker) armed();
        } catch (IOException e) {
            saveFailed(e);
        }
    }

    @Override
    public void remove(int marker) {
        if (!HologramClient.hatchRecords || marker < 0 || marker >= BAG) return;
        cancel(); // A marker removal is also a right-click dismissal of the current choice.
        try {
            bar().remove(marker);
        } catch (IOException e) {
            saveFailed(e);
        }
    }

    private static void saveFailed(IOException e) {
        GTMiaoBlueprint.LOG.warn("Could not persist hatch tray markers", e);
        HologramClient.selectionNotice(projector("native.tray.save_failed"));
    }

    private HologramIsoSite site() {
        return ui == null ? HologramIsoSite.get() : null;
    }

    private Object owner(HologramIsoSite site) {
        if (ui != null) return ui;
        if (site != null) return site;
        HologramIsoStructure iso = HologramIsoStructure.INSTANCE;
        if (!iso.active()) return null;
        // An accepted edit rebuilds the ISO declaration but carries this draft's undo history forward.
        Object palette = iso.paletteOwner();
        return palette instanceof HologramIsoDeclaration ? ((HologramIsoDeclaration) palette).history : palette;
    }

    private int cells(HologramIsoSite site) {
        if (ui != null) return ui.preview.selection()
            .size();
        HologramControllerSelection selection = site != null ? site.editor.selection()
            : HologramIsoStructure.INSTANCE.selection();
        return selection == null ? 0 : selection.cells.size();
    }

    @Override
    public void choose(int index) {
        cancel();
        ItemStack picked = item(index);
        if (picked == null || !Display.isActive() || ui != null && ui.session.state() == null) return;
        HologramIsoSite site = site();
        owner = owner(site);
        if (owner == null) return;
        chosen = index;
        sample = picked.copy();
        sample.stackSize = 1;
        screen = Minecraft.getMinecraft().currentScreen;
        draft = ui == null ? null : ui.session.state();
        if (cells(site) > 0) replace(site, -1); // Only a sample picked after the selection may replace a group.
    }

    @Override
    public boolean selected(int index) {
        return index >= 0 && chosen == index && armed();
    }

    ItemStack armedSample() {
        return armed() ? sample : null;
    }

    boolean armed() {
        return chosen >= 0 && current(site()) && !released;
    }

    private boolean current(HologramIsoSite site) {
        if (repeating && !GuiScreen.isCtrlKeyDown()) released = true;
        HologramState next = ui == null ? null : ui.session.state();
        if (!Display.isActive() || screen != Minecraft.getMinecraft().currentScreen
            || owner != owner(site)
            || released && pending.isEmpty()
            || next != draft
                && (draft == null || next == null || !HologramDraftNameMemory.sameSource(draft.data, next.data))
            || !HologramLocalControllerEdits.matchesCandidate(sample, item(chosen))) {
            cancel();
            return false;
        }
        draft = next;
        return true;
    }

    boolean apply(int facing) {
        if (chosen < 0) return false;
        HologramIsoSite site = site();
        return current(site) && !released && cells(site) == 1 && replace(site, facing);
    }

    private boolean replace(HologramIsoSite site, int facing) {
        boolean ctrl = GuiScreen.isCtrlKeyDown();
        ItemStack unit = sample.copy();
        boolean applied = ui != null ? ui.preview.replaceSample(unit, facing)
            : site != null ? site.editor.replaceSample(unit, facing)
                : HologramIsoStructure.INSTANCE.replaceSample(unit, facing);
        if (ctrl && !released || !pending.isEmpty()) repeating = true;
        else cancel();
        return applied;
    }

    private boolean ready(HologramIsoSite site) {
        return ui != null ? ui.preview.sampleReady()
            : site != null ? site.editor.sampleReady() : HologramIsoStructure.INSTANCE.sampleReady();
    }

    // A controller rebuild can reorder its cells. Retain only coordinates, never the old selection or its rank.
    boolean defer(int dx, int dy, int dz) {
        if (!repeating || pending.isEmpty() && ready(site())) return false;
        int[] last = pending.peekLast();
        if (last == null || last[0] != dx || last[1] != dy || last[2] != dz) pending.addLast(new int[] { dx, dy, dz });
        return true;
    }

    private void resume(HologramIsoSite site) {
        if (!ready(site)) return;
        int[] offset = pending.removeFirst();
        HologramState state = ui != null ? ui.session.state()
            : site != null ? site.displayed() : HologramIsoStructure.INSTANCE.state();
        HologramState.Cell cell = HologramIsoDeclaration.selectedAt(state, offset[0], offset[1], offset[2]);
        if (cell == null) {
            cancel();
            return;
        }
        if (ui != null) {
            ui.preview.selection()
                .pickCell(state, cell.index, false);
            ui.preview.selectionChangedByPlayer();
        } else {
            HologramControllerSelection selection = site != null ? site.editor.selection()
                : HologramIsoStructure.INSTANCE.selection();
            selection.pick(cell.index, false, false);
            if (!HologramWorldTools.changed(site)) {
                cancel();
                return;
            }
        }
        if (cells(site) == 1) replace(site, -1);
        else cancel();
    }

    void tick() {
        if (!Display.isActive()) {
            cancel();
            return;
        }
        HologramIsoSite site = site();
        if (chosen >= 0 && current(site) && !pending.isEmpty()) resume(site);
        if (HologramClient.hatchRecords) bar().tick();
    }

    void cancel() {
        chosen = -1;
        sample = null;
        owner = screen = draft = null;
        repeating = released = false;
        pending.clear();
    }

    List<String> tooltip(int index) {
        ItemStack stack = item(index);
        if (stack == null) return Collections.emptyList();
        List<String> lines = new ArrayList<>(MCHelper.getItemToolTip(stack));
        if (lines.isEmpty()) lines.add(stack.getDisplayName());
        if (index < BAG) return lines;
        long total = count(index);
        lines.add(total < 0 ? projector("native.tray.unknown") : projector("native.tray.total", total));
        if (total >= 0) {
            int marker = index - BAG;
            for (HologramHatchBar.Source source : HologramHatchBar.Source.values()) {
                OptionalLong amount = bar().available(marker, source);
                if (amount.isPresent()) lines.add(projector("native.tray.source." + source.key, amount.getAsLong()));
            }
            if (!bar().aeAccessible(marker)
                .orElse(true)) lines.add(projector("native.tray.ae_offline"));
        }
        return lines;
    }

    @Override
    public void close() {
        cancel();
        if (bar != null) bar.close();
        bar = null;
    }
}
