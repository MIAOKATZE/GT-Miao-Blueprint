// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import java.lang.ref.WeakReference;
import java.util.ArrayList;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.entity.RenderItem;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;

import org.lwjgl.opengl.GL11;

import com.cleanroommc.modularui.utils.Platform;
import com.miaokatze.miaokatzecore.client.camera.CameraOverlay;

/** One list for the two native declaration editors. Actions always go back through their live receipt. */
final class HologramChoicePanel implements CameraOverlay {

    static final HologramChoicePanel INSTANCE = new HologramChoicePanel();
    private static final int CHANNELS = -2, CELLS = -3, GROUP = -4, PREV = -5, NEXT = -6, APPLY = -7;
    private static final int ROLE = -8, TIER = -9, MODELS = -10, SAMPLES = -11, PRESETS = -12, DISCARD = -13;
    private static final int INVENTORY = -14;
    private static final HologramHatchTrayModel INVENTORY_MODEL = HologramHatchTrayModel.WORLD;
    private final HologramHatchTray tray = new HologramHatchTray();
    private boolean inventory;
    private final HologramPaletteDetail detail = new HologramPaletteDetail();
    private WeakReference<Object> owner = new WeakReference<>(null);
    private HologramPaletteChoices choices;
    private java.util.List<Integer> levels = java.util.Collections.emptyList();
    private int selectionVersion = -1;
    private final RenderItem icon = new RenderItem();
    private final HologramIsoStructure carried = HologramIsoStructure.INSTANCE;
    private HologramIsoSite site;
    private HologramState source;
    private HologramState.Cell cell;
    private NBTTagCompound cap;
    private boolean hatch, groups, ready, dirty, batch, inputSuspended;
    private int selectedCount;
    private int left, top, width, height, rows, offset, count, current, pressed = -1;
    private int[] indices = new int[0];
    private String caption, hint;

    private HologramChoicePanel() {}

    boolean inventoryVisible() {
        return inventory && height > 0;
    }

    private void closeInventory() {
        if (inventory) INVENTORY_MODEL.close();
        inventory = false;
    }

    void hide() {
        closeInventory();
        cancel();
        source = null;
        cell = null;
        cap = null;
        site = null;
        height = 0;
        groups = false;
    }

    private boolean live() {
        if (height <= 0 || inputSuspended) return false;
        var editing = site == null ? carried.selection() : site.editor.presented(source);
        return (editing == null ? -1 : editing.cells.version()) == selectionVersion
            && (site == null ? carried.active() && carried.state() == source && carried.hatchTab == hatch
                : site == HologramIsoSite.get() && source == site.displayed()
                    && site.page == (hatch ? HologramIsoSite.Page.HATCH : HologramIsoSite.Page.CHANNEL));
    }

    private static String text(String suffix, String fallback) {
        return HologramUiText.projectorOr("native.palette." + suffix, fallback);
    }

    /** Returns whether the current frame presents the site's edit commands in this card. */
    boolean draw(int w, int h, int x, int y) {
        inputSuspended = false;
        var target = HologramIsoSite.get();
        if (target == null ? !carried.active()
            : target.page != HologramIsoSite.Page.CHANNEL && target.page != HologramIsoSite.Page.HATCH) {
            hide();
            return false;
        }
        var state = target == null ? carried.state() : target.displayed();
        boolean replace = target == null ? carried.hatchTab : target.page == HologramIsoSite.Page.HATCH;
        var selection = target == null ? carried.selectedCell() : target.editor.selectedCell();
        var channel = state == null ? null : target == null ? carried.capability() : target.editor.capability();
        var editing = target == null ? carried.selection() : target.editor.presented(state);
        int size = editing == null ? 0 : editing.cells.size();
        Object identity = target == null ? carried.paletteOwner() : target.screen;
        if (identity instanceof HologramIsoDeclaration) identity = ((HologramIsoDeclaration) identity).history;
        int version = editing == null ? -1 : editing.cells.version();
        if (owner.get() != identity) {
            closeInventory();
            detail.reset();
            owner = new WeakReference<>(identity);
        } else
            if (version != selectionVersion || source != null && state != source || selection != cell && height > 0) {
                if (detail.kind == HologramPaletteDetail.Kind.SAMPLE
                    || detail.kind == HologramPaletteDetail.Kind.RESTORE) detail.clear();
            }
        boolean changed = version != selectionVersion || size != selectedCount
            || height == 0
            || source != state
            || site != target
            || replace != hatch
            || (replace ? selection != cell : channel != cap);
        boolean keepPage = changed && source != null
            && state != null
            && state.follows(source)
            && !state.topologyChanged
            && target == site
            && replace == hatch
            && selectedCount == size
            && cell != null
            && selection != null
            && cell.index == selection.index;
        if (changed) {
            cancel();
            if (!keepPage) groups = false;
            selectionVersion = version;
            selectedCount = size;
            batch = size > 1;
            site = target;
            source = state;
            cell = selection;
            cap = channel;
            hatch = replace;
            rebuild();
        }
        ready = state != null && (site == null ? carried.ready() : site.editable());
        dirty = ready && (detailed() ? detail.kind != HologramPaletteDetail.Kind.NONE
            : site == null ? carried.dirty() : site.editor.dirtyChoice());
        int selected = site == null ? carried.selected(groups) : site.editor.selected(groups);
        if (detailed()) selected = detail.kind == HologramPaletteDetail.Kind.RESTORE ? -2 : detail.chosen;
        int previous = current;
        current = -1;
        if (selected >= 0 || detailed() && selected == -2) for (int i = 0; i < count; i++) if (indices[i] == selected) {
            current = i;
            break;
        }
        var dock = HologramDock.INSTANCE;
        if (!layout(w, h, HologramFieldScreen.panelTop(), dock.x(), dock.y(), dock.shownHeight())) return false;
        if (!keepPage && (changed || previous != current)) offset = current < 0 ? 0 : current / rows * rows;
        offset = Math.max(0, Math.min(offset, Math.max(0, count - rows)));
        if (inventory) {
            HologramDockPainter.withTheme(() -> {
                paint(x, y);
                int slot = tray.hit(x - trayX(), y - top - 23, INVENTORY_MODEL.records());
                if (slot >= 0 && contains(x, y)) {
                    var tip = HologramHatchTray.tooltip(INVENTORY_MODEL, slot);
                    if (!tip.isEmpty()) HologramDockPainter.trayTip(tip, left + width + 3, y, w, h);
                }
            });
            return site != null;
        }
        int facing = site == null ? carried.facing() : site.editor.facing();
        caption = hatch
            ? batch ? HologramUiText.projectorOr("native.palette.batch", "%s 格 · 保留各自朝向", size)
                : HologramIsoStructure.faceName(facing)
            : cap == null ? text("groups", "选择信道") : summary(cap);
        hint = site == null && !carried.message()
            .isEmpty() ? carried.message()
                : hatch ? cell == null ? text("pick", "点选投影中的仓室位置") : cell.dx + ", " + cell.dy + ", " + cell.dz
                    : text("scope", "整组生效");
        if (batch && hatch && !dirty) hint = HologramUiText.projectorOr("native.palette.choose_batch", "选择仓室型号后整批核对");
        if (editing != null && !hatch
            && editing.scope() != null
            && editing.scope()
                .total() > 0) {
            var scope = editing.scope();
            int hidden = scope.total() - scope.visibleCount();
            hint = scope.exact()
                ? HologramUiText.projectorOr("native.channel.impact", "影响 %1$s 格 · 隐藏 %2$s 格", scope.total(), hidden)
                : HologramUiText
                    .projectorOr("native.channel.reference", "材质匹配 %1$s 格 · 隐藏 %2$s 格", scope.total(), hidden);
        }
        if (hatch && detail.page == HologramPaletteDetail.Page.PRESETS) hint = text("detail.all", "作用范围：整张蓝图");
        else if (hatch && size > 0) hint = HologramUiText.projectorOr("native.palette.detail.scope", "作用范围：%s 格", size);
        HologramDockPainter.withTheme(() -> paint(x, y));
        return site != null;
    }

    static int columnWidth(int w) {
        return Math.min(Math.min(214, Math.max(176, w / 3)), Math.max(100, w - HologramDockFace.WIDTH - 28));
    }

    boolean layout(int w, int h, int inset, int dockX, int dockY, int dockHeight) {
        width = columnWidth(w);
        left = 8;
        top = Math.max(40, inset);
        if (inventory && inset == 0)
            top = Math.min(top, Math.max(4, h - 36 - 28 - tray.height(INVENTORY_MODEL.records())));
        int bottom = h - 36;
        if (dockHeight > 0 && dockX < left + width
            && dockX + HologramDockFace.WIDTH > left
            && dockY < bottom
            && dockY + dockHeight > top) {
            int above = dockY - 4;
            int below = dockY + dockHeight + 4;
            if (above - top >= bottom - below) bottom = above;
            else top = below;
        }
        if (inventory && width >= HologramHatchTray.WIDTH + 8) {
            int needed = 28 + tray.height(INVENTORY_MODEL.records());
            if (bottom - top >= needed) {
                height = needed;
                rows = 1;
                return true;
            }
        }
        if (inventory) closeInventory();
        final int overhead = hatch ? 98 : 79;
        if (bottom - top < overhead + 19) {
            // Do not cover the hotbar or slide over the miniature when no row fits.
            height = 0;
            return false;
        }
        rows = Math.min(9, (bottom - top - overhead) / 19);
        height = overhead + rows * 19;
        return true;
    }

    private String summary(NBTTagCompound channel) {
        var config = site == null ? null : site.screen.ui.config;
        int index = HologramChannelChoices.selected(channel);
        String value = config != null ? config.optionLabel(channel)
            : index < 0 ? Integer.toString(channel.getInteger("current"))
                : HologramNativeUiText.optionLabel(
                    channel.getTagList("options", 10)
                        .getCompoundTagAt(index));
        String name = "main".equals(channel.getString("id")) ? HologramUiText.projectorOr("native.ui.main_value", "主值")
            : HologramNativeUiText.capabilityLabel(channel);
        return HologramNativeUiText.channelSummary(
            channel,
            name,
            value,
            config != null && config.replacementEditing(),
            config == null || !source.data.getCompoundTag("siteChannels")
                .hasKey(channel.getString("id"), 3) ? null : source.data.getCompoundTag("siteChannels"));
    }

    private void rebuild() {
        count = 0;
        if (source == null) return;
        if (hatch) {
            if (detail.page == HologramPaletteDetail.Page.PRESETS) {
                count = detail.names.size() + HologramPaletteDetail.maxTier(source) + 2;
                indices = new int[count];
                for (int i = 0; i < count; i++) indices[i] = i;
                return;
            }
            if (cell == null) return;
            if (detail.page == HologramPaletteDetail.Page.SAMPLES) {
                var rows = new ArrayList<Integer>();
                rows.add(-2); // restore this selection, not the whole declaration
                int n = 36 + source.data.getTagList("materialChoices", 10)
                    .tagCount();
                for (int i = 0; i < n; i++) {
                    var stack = HologramPaletteDetail.stack(source, i);
                    if (HologramPaletteDetail.candidate(cell, stack) >= 0) rows.add(i);
                }
                indices = rows.stream()
                    .mapToInt(Integer::intValue)
                    .toArray();
            } else {
                choices = new HologramPaletteChoices(cell, from -> {
                    for (int i = from; i < cell.candidates.size(); i++) if (site == null && !batch
                        || HologramLocalControllerEdits.isNativeHatch(cell.candidates.get(i))) return i;
                    return -1;
                });
                detail.role = Math.floorMod(detail.role, choices.roles.size());
                levels = choices.tiers(detail.role);
                if (detail.tier >= 0 && !levels.contains(detail.tier)) detail.tier = -1;
                indices = choices.filter(detail.role, detail.tier)
                    .stream()
                    .mapToInt(Integer::intValue)
                    .toArray();
            }
            count = indices.length;
        } else if (groups) {
            var caps = source.data.getTagList("capabilities", 10);
            indices = new int[caps.tagCount()];
            for (int i = 0; i < indices.length; i++) {
                var c = caps.getCompoundTagAt(i);
                if (site == null ? carried.allowed(c) : site.editor.allowed(c)) indices[count++] = i;
            }
        } else if (cap != null && (site == null ? carried.allowed(cap) : site.editor.allowed(cap))) {
            count = cap.getTagList("options", 10)
                .tagCount();
            indices = new int[count];
            for (int i = 0; i < count; i++) indices[i] = i;
        }
    }

    private boolean detailed() {
        return hatch && detail.page != HologramPaletteDetail.Page.MODELS;
    }

    private boolean presetsAllowed() {
        return source != null && (site == null ? carried.palettePresets() : site.editor.palettePresets());
    }

    private int toolsY() {
        return 41 + rows * 19;
    }

    private static final int[] TOOLS = { MODELS, SAMPLES, PRESETS, DISCARD };

    private int toolEdge(int i) {
        return 4 + (width - 8) * i / TOOLS.length;
    }

    private int toolId(int col) {
        for (int i = 0; i < TOOLS.length; i++) if (col >= toolEdge(i) && col < toolEdge(i + 1) - 1) return TOOLS[i];
        return -1;
    }

    int rowY(int index) {
        for (int i = 0; i < count; i++) if (indices[i] == index) {
            if (i < offset) return -1;
            if (i >= offset + rows) return -2;
            return top + 49 + (i - offset) * 19;
        }
        return 0;
    }

    int pageX(boolean forward) {
        return left + (forward ? width - 13 : 13);
    }

    int centerX() {
        return left + width / 2;
    }

    int facingY() {
        return top + 31;
    }

    int applyY() {
        return top + height - 13;
    }

    private int trayX() {
        return left + (width - HologramHatchTray.WIDTH) / 2;
    }

    private boolean fitsTray() {
        return width >= HologramHatchTray.WIDTH + 8;
    }

    private int hit(int x, int y) {
        x -= left;
        y -= top;
        if (x < 4 || x >= width - 4 || y < 4 || y >= height - 4) return -1;
        if (y < 21) {
            if (!fitsTray()) return x < width / 2 ? CHANNELS : CELLS;
            return x < width / 3 ? CHANNELS : x < width * 2 / 3 ? CELLS : INVENTORY;
        }
        if (inventory) return -1;
        if (y >= 23 && y < 40) {
            if (hatch && !detailed() && x < width / 3) return ROLE;
            if (hatch && !detailed() && x >= width - width / 3) return TIER;
            return GROUP;
        }
        if (hatch && y >= toolsY() && y < toolsY() + 17) return toolId(x);
        if (y >= 41 && y < 41 + rows * 19) {
            if ((y - 41) % 19 >= 17) return -1;
            int row = offset + (y - 41) / 19;
            return row < count ? row : -1;
        }
        if (y >= height - 21) return x < 24 ? PREV : x >= width - 24 ? NEXT : APPLY;
        return -1;
    }

    private boolean enabled(int action) {
        if (!ready) return false;
        return switch (action) {
            case PREV -> offset > 0;
            case NEXT -> offset + rows < count;
            case GROUP -> !hatch || detail.page == HologramPaletteDetail.Page.PRESETS && presetsAllowed()
                || !detailed() && cell != null && !batch;
            case ROLE -> cell != null && choices != null && choices.roles.size() > 1;
            case TIER -> cell != null && choices != null && !levels.isEmpty();
            case PRESETS -> presetsAllowed();
            case SAMPLES -> cell != null;
            case DISCARD -> dirty || detail.kind != HologramPaletteDetail.Kind.NONE;
            case MODELS -> hatch;
            case APPLY -> dirty && !groups;
            default -> {
                if (action < 0 || !detailed() || action >= count) yield action != -1;
                int row = indices[action];
                if (detail.page == HologramPaletteDetail.Page.SAMPLES) yield row == -2 ? cell != null && !cell.anchor
                    : HologramPaletteDetail.candidate(cell, HologramPaletteDetail.stack(source, row)) >= 0;
                if (row < detail.names.size()) yield presetsAllowed() && detail.presetIcon(row) != null;
                yield presetsAllowed() && (row != detail.names.size() + HologramPaletteDetail.maxTier(source) + 1
                    || source.data.getBoolean("presetActive"));
            }
        };
    }

    private void paint(int x, int y) {
        HologramEditorTheme.PANEL.draw((float) left, top, width, height);
        int hover = hit(x, y);
        int split = fitsTray() ? width / 3 : width / 2;
        int end = fitsTray() ? width * 2 / 3 : width - 4;
        button(CHANNELS, 4, 4, split - 5, text("channel", "信道"), null, hover, !hatch && !inventory);
        button(CELLS, split, 4, end - split - 1, text("replace", "替换"), null, hover, hatch && !inventory);
        if (fitsTray()) button(
            INVENTORY,
            end,
            4,
            width - end - 4,
            HologramUiText.projectorOr("native.tray.inventory", "物品栏"),
            null,
            hover,
            inventory);
        if (inventory) {
            tray.draw(INVENTORY_MODEL, trayX(), top + 23, x, y, 0);
            return;
        }
        if (hatch && !detailed()) {
            int third = width / 3;
            String role = choices == null || cell == null ? text("detail.type", "类型")
                : detail.role == 0 ? text("detail.type", "类型")
                    : HologramUiConfiguration.roleLabel(choices.roles.get(detail.role));
            button(ROLE, 4, 23, third - 5, role, null, hover, false);
            button(GROUP, third, 23, width - 2 * third, caption, null, hover, false);
            button(
                TIER,
                width - third + 1,
                23,
                third - 5,
                detail.tier < 0 ? text("detail.tier", "等级") : HologramPaletteChoices.tierName(detail.tier),
                null,
                hover,
                false);
        } else {
            String title = !detailed() ? groups ? "<  " + text("groups", "选择信道") : caption + "  >"
                : detail.page == HologramPaletteDetail.Page.SAMPLES ? text("detail.samples", "样品")
                    : text("detail.presets", "仓室预设") + " · "
                        + (detail.downgrade ? text("detail.down", "可降级") : text("detail.exact", "指定等级"));
            button(GROUP, 4, 23, width - 8, title, null, hover, groups);
        }
        for (int i = offset; i < count && i < offset + rows; i++) {
            int index = indices[i];
            ItemStack item = null;
            String name;
            if (detailed() && detail.page == HologramPaletteDetail.Page.PRESETS) {
                int t = index - detail.names.size();
                boolean isBasic = t >= 0 && t <= HologramPaletteDetail.maxTier(source);
                name = t < 0 ? detail.names.get(index)
                    : isBasic ? HologramPaletteChoices.tierName(t) : text("detail.clear", "撤销预设");
                if (t < 0) item = detail.presetIcon(index);
                if (source.data.getBoolean("presetActive") && (isBasic
                    ? !source.data.hasKey("hatchProfile", 10) && source.data.getInteger("hatchTier") == t
                        && source.data.getBoolean("hatchDowngrade") == detail.downgrade
                    : t < 0 && detail.currentPreset(index, source.data))) name = "✓ " + name;
            } else if (detailed()) {
                item = index == -2 ? null : HologramPaletteDetail.stack(source, index);
                name = index == -2 ? text("detail.restore", "恢复所选")
                    : item == null ? text("none", "没有可选项")
                        : (index < 36 ? text("detail.bag", "背包") : text("detail.source", "来源")) + " · "
                            + item.getDisplayName();
            } else if (hatch) {
                item = cell.candidates.get(index);
                name = (HologramLocalControllerEdits.matchesCandidate(item, cell.targetStack) ? "✓ " : "")
                    + HologramPaletteChoices.label(item, cell, index, true);
            } else if (groups) {
                var c = source.data.getTagList("capabilities", 10)
                    .getCompoundTagAt(index);
                name = summary(c);
                int effective = HologramChannelChoices.effective(c);
                if (effective >= 0) item = HologramChannelScope.material(
                    c.getTagList("options", 10)
                        .getCompoundTagAt(effective));
            } else {
                var option = cap.getTagList("options", 10)
                    .getCompoundTagAt(index);
                item = HologramChannelScope.material(option);
                name = HologramNativeUiText.optionText(
                    option,
                    site == null ? HologramNativeUiText.optionLabel(option)
                        : site.screen.ui.config.capabilityOptionLabel(option),
                    false,
                    index == HologramChannelChoices.selected(cap));
            }
            button(i, 4, 41 + (i - offset) * 19, width - 8, name, item, hover, i == current);
        }
        if (count == 0) HologramDockPainter.label(
            hatch && cell == null ? text("pick", "点选投影中的仓室位置") : text("none", "没有可选项"),
            left + 8,
            top + 42,
            width - 16,
            16,
            HologramEditorTheme.MUTED);
        if (hatch) {
            String[] titles = { text("detail.models", "型号"), text("detail.samples", "样品"),
                text("detail.presets", "仓室预设"), text("detail.discard", "取消") };
            for (int i = 0; i < TOOLS.length; i++) {
                int col = toolEdge(i);
                button(
                    TOOLS[i],
                    col,
                    toolsY(),
                    toolEdge(i + 1) - col - 1,
                    titles[i],
                    null,
                    hover,
                    i == detail.page.ordinal());
            }
        }
        String status = count <= rows ? hint
            : (offset + 1) + "–" + Math.min(offset + rows, count) + "/" + count + "  " + hint;
        HologramDockPainter.label(status, left + 6, top + height - 35, width - 12, 12, HologramEditorTheme.MUTED);
        button(PREV, 4, height - 21, 18, "<", null, hover, false);
        button(APPLY, 24, height - 21, width - 48, text("apply", "更新投影"), null, hover, false);
        button(NEXT, width - 22, height - 21, 18, ">", null, hover, false);
    }

    private void button(int id, int col, int row, int w, String name, ItemStack item, int hover, boolean active) {
        boolean enabled = enabled(id), primary = enabled && id == APPLY;
        int x = left + col, y = top + row;
        GL11.glColor4f(1, 1, 1, 1);
        HologramEditorNativeTheme.background(enabled, pressed == id, enabled && id == hover, primary)
            .draw((float) x, y, w, 17);
        if (active) Gui.drawRect(x + 1, y + 2, x + 3, y + 15, 0xffb58a32);
        if (item != null) {
            var mc = Minecraft.getMinecraft();
            GL11.glPushAttrib(GL11.GL_ALL_ATTRIB_BITS);
            GL11.glPushMatrix();
            try {
                Platform.setupDrawItem();
                GL11.glTranslatef(x + 3, y + 2, 0);
                GL11.glScalef(.8125f, .8125f, 1);
                icon.renderItemAndEffectIntoGUI(mc.fontRenderer, mc.getTextureManager(), item, 0, 0);
            } finally {
                GL11.glPopMatrix();
                GL11.glPopAttrib();
            }
            x += 15;
            w -= 15;
        }
        var palette = HologramEditorTheme.PALETTE;
        int ink = !enabled ? palette.textDisabled() : primary ? palette.textOnPrimary() : palette.textOnButton();
        HologramDockPainter.label(name, x + 4, y, w - 8, 17, ink);
    }

    void suspendInput() {
        // The frame is still on the screen. Keep owning its rectangle, but never commit stale controls.
        inputSuspended = true;
        cancel();
    }

    @Override
    public boolean contains(int x, int y) {
        return height > 0 && x >= left && x < left + width && y >= top && y < top + height;
    }

    @Override
    public void press(int x, int y, int button) {
        if (button == 1 && inventory) INVENTORY_MODEL.cancel();
        pressed = button == 0 && live() ? hit(x, y) : -1;
        if (inventory && live() && y >= top + 23) tray.press(INVENTORY_MODEL, x - trayX(), y - top - 23, button);
    }

    @Override
    public void drag(int x, int y) {
        if (inventory) tray.drag(x - trayX(), y - top - 23);
    }

    @Override
    public void cancel() {
        tray.cancel();
        pressed = -1;
    }

    @Override
    public void scroll(int x, int y, int delta) {
        cancel();
        if (inventory) {
            if (INVENTORY_MODEL.records()) tray.scroll(x - trayX(), y - top - 23, delta);
            return;
        }
        if (live()) offset = Math.max(0, Math.min(offset - Integer.signum(delta), count - rows));
    }

    @Override
    public void release(int x, int y, int button) {
        int id = pressed;
        if (inventory && id == -1 && live()) {
            tray.release(INVENTORY_MODEL, x - trayX(), y - top - 23, button);
            HologramDockActions.interacted();
        }
        cancel();
        if (button != 0 || !live() || id != hit(x, y) || !enabled(id)) return;
        HologramDockActions.interacted();
        if (id == INVENTORY) {
            if (inventory) closeInventory();
            else {
                if (!hatch) {
                    if (site == null) carried.openTool(false);
                    else site.editor.action(HologramDockFace.Action.SITE_HATCH);
                }
                inventory = true;
                source = null;
            }
            suspendInput();
            return;
        }
        if (inventory) closeInventory();
        if (id == PREV || id == NEXT) {
            offset = Math.max(0, Math.min(offset + (id == NEXT ? rows : -rows), count - rows));
        } else if (id == MODELS || id == SAMPLES || id == PRESETS) {
            detail.open(
                id == PRESETS ? HologramPaletteDetail.Page.PRESETS
                    : id == SAMPLES ? HologramPaletteDetail.Page.SAMPLES : HologramPaletteDetail.Page.MODELS,
                source,
                presetsAllowed());
            offset = 0;
            current = -1;
            rebuild();
            suspendInput();
        } else if (id == DISCARD) {
            if (detailed()) detail.clear();
            else if (site == null) carried.paletteDiscard();
            else site.editor.paletteDiscard();
        } else if (id == ROLE || id == TIER) {
            if (id == ROLE) {
                detail.role = (detail.role + 1) % choices.roles.size();
                detail.tier = -1;
            } else {
                int next = levels.indexOf(detail.tier) + 1;
                detail.tier = next == levels.size() ? -1 : levels.get(next);
            }
            offset = 0;
            rebuild();
        } else if (id == GROUP && detailed()) {
            if (detail.page == HologramPaletteDetail.Page.PRESETS) detail.downgrade = !detail.downgrade;
        } else if (id == APPLY && detailed()) {
            boolean accepted = site == null ? carried.paletteApply(detail) : site.editor.paletteApply(detail);
            if (accepted) detail.clear();
        } else if (id >= 0 && detailed()) {
            int row = indices[id];
            if (detail.page == HologramPaletteDetail.Page.PRESETS) detail.pickPreset(row, source);
            else detail.pickSample(row, source);
        } else if (id == GROUP && !hatch) {
            groups = !groups;
            current = -1;
            offset = 0;
            rebuild();
            suspendInput();
        } else if (id == CELLS || id == CHANNELS) {
            if (site == null) {
                carried.openTool(id == CHANNELS);
                suspendInput();
            } else {
                site.editor
                    .action(id == CELLS ? HologramDockFace.Action.SITE_HATCH : HologramDockFace.Action.SITE_CHANNEL);
                HologramDock.INSTANCE.sitePalettePageChanged();
            }
            source = null; // Rebind next frame even when re-entering the same tool. Keep the old input rectangle.
        } else if (id == APPLY || id == GROUP) {
            if (site == null) carried.control(id == APPLY);
            else site.editor
                .action(id == APPLY ? HologramDockFace.Action.SITE_APPLY : HologramDockFace.Action.SITE_GROUP);
        } else {
            if (site == null) carried.choose(groups, indices[id]);
            else site.editor.choose(groups, indices[id]);
            if (groups) {
                suspendInput();
                source = null;
            }
        }
    }
}
