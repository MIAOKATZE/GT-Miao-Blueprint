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
import com.miaokatze.miaokatzecore.api.camera.ViewportCoordinates;
import com.miaokatze.miaokatzecore.client.camera.CameraOverlay;

/** One list for the two native declaration editors. Actions always go back through their live receipt. */
final class HologramChoicePanel implements CameraOverlay {

    static final HologramChoicePanel INSTANCE = new HologramChoicePanel();
    private static final int CHANNELS = -2, CELLS = -3, GROUP = -4, PREV = -5, NEXT = -6, APPLY = -7;
    private static final int ROLE = -8, TIER = -9, MODELS = -10, SAMPLES = -11, PRESETS = -12, DISCARD = -13;
    private static final int INVENTORY = -14;
    private static final HologramHatchTrayModel INVENTORY_MODEL = HologramHatchTrayModel.WORLD;
    private final HologramHatchTray tray = new HologramHatchTray();
    private HologramHoldMenu menu;
    private int[] directions;
    private boolean inventory;
    private final HologramChannelInput input = new HologramChannelInput();
    private ItemStack casing;
    private ItemStack chest;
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
    private boolean hatch, ready, dirty, batch, inputSuspended;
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
        input.clear();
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
            if (source != state || replace != hatch) input.clear();
            selectionVersion = version;
            selectedCount = size;
            batch = size > 1;
            site = target;
            if (source != state) casing = null;
            source = state;
            cell = selection;
            cap = channel;
            hatch = replace;
            rebuild();
        }
        ready = state != null && (site == null ? carried.ready() : site.editable());
        dirty = ready && (detailed() ? detail.kind != HologramPaletteDetail.Kind.NONE
            : site == null ? carried.dirty() : site.editor.dirtyChoice());
        int selected = site == null ? carried.selected(!hatch) : site.editor.selected(!hatch);
        if (detailed()) selected = detail.kind == HologramPaletteDetail.Kind.RESTORE ? -2 : detail.chosen;
        int previous = current;
        current = -1;
        if (selected >= 0 || detailed() && selected == -2) for (int i = 0; i < count; i++) if (indices[i] == selected) {
            current = i;
            break;
        }
        var dock = HologramDock.INSTANCE;
        if (!layout(
            w,
            h,
            HologramFieldScreen.panelTop(),
            dock.x(),
            dock.y(),
            dock.shownHeight(),
            dock.sliceBar(),
            dock.minimapBounds())) return false;
        HologramWorldGuide.reserve(left, top, width, height);
        if (!keepPage && (hatch || !input.focused()) && (changed || previous != current))
            offset = current < 0 ? 0 : current / rows * rows;
        offset = Math.max(0, Math.min(offset, Math.max(0, count - rows)));
        if (inventory) {
            HologramDockPainter.withTheme(() -> {
                paint(x, y);
                if (contains(x, y)) HologramDockPainter.trayTip(tray.tooltip(INVENTORY_MODEL), x, y, w, h);
            });
            return site != null;
        }
        int facing = site == null ? carried.facing() : site.editor.facing();
        caption = hatch
            ? batch ? HologramUiText.projectorOr("native.palette.batch", "%s 格 · 保留各自朝向", size)
                : HologramIsoStructure.faceName(facing)
            : "";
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
        HologramDockPainter.withTheme(() -> {
            paint(x, y);
            if (menu != null) menu.draw(x, y, System.nanoTime());
        });
        return site != null;
    }

    static int columnWidth(int w) {
        return Math.min(Math.min(214, Math.max(176, w / 3)), Math.max(100, w - HologramDockFace.WIDTH - 28));
    }

    boolean layout(int w, int h, int inset, int dockX, int dockY, int dockHeight) {
        return layout(w, h, inset, dockX, dockY, dockHeight, null, null);
    }

    boolean layout(int w, int h, int inset, int dockX, int dockY, int dockHeight, ViewportCoordinates bar,
        ViewportCoordinates map) {
        // The palette owns clicks before Core. Keep the height strip out of its entire hit rectangle.
        left = bar == null ? 8 : (int) Math.ceil(bar.x() + bar.width()) + 4;
        width = Math.min(columnWidth(w), w - left - 8);
        if (width < 100) {
            height = 0;
            return false;
        }
        top = Math.max(40, inset);
        if (inventory && inset == 0)
            top = Math.min(top, Math.max(4, h - 36 - 47 - tray.height(INVENTORY_MODEL.records())));
        int bottom = h - 36;
        final int overhead = (hatch ? 98 : 60) + (fitsTray() ? 19 : 0);
        if (dockHeight > 0 && dockX < left + width
            && dockX + HologramDockFace.WIDTH > left
            && dockY < bottom
            && dockY + dockHeight > top) {
            int above = dockY - 4;
            int below = dockY + dockHeight + 4;
            int minimum = inventory ? 47 + tray.height(INVENTORY_MODEL.records()) : overhead + 19;
            // A full-height dock dragged to the left can leave neither vertical gap usable.
            int right = w - width - 8;
            if (Math.max(above - top, bottom - below) < minimum && right >= dockX + HologramDockFace.WIDTH + 4) {
                left = right;
                if (map != null && map.x() + map.width() > left && map.x() < left + width) {
                    int under = (int) Math.ceil(map.y() + map.height()) + 4;
                    if (bottom - under >= minimum) top = Math.max(top, under);
                }
            } else if (above - top >= bottom - below) bottom = above;
            else top = below;
        }
        if (inventory && width >= HologramHatchTray.WIDTH + 8) {
            int needed = 47 + tray.height(INVENTORY_MODEL.records());
            if (bottom - top >= needed) {
                height = needed;
                rows = 1;
                return true;
            }
        }
        if (inventory) closeInventory();
        if (bottom - top < overhead + 19) {
            // Do not cover the hotbar or slide over the miniature when no row fits.
            height = 0;
            return false;
        }
        rows = Math.min(9, (bottom - top - overhead) / 19);
        height = overhead + rows * 19;
        return true;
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
        } else {
            var caps = source.data.getTagList("capabilities", 10);
            indices = new int[caps.tagCount()];
            for (int i = 0; i < indices.length; i++) {
                var c = caps.getCompoundTagAt(i);
                if (site == null ? carried.allowed(c) : site.editor.allowed(c)) indices[count++] = i;
            }
            if (casing == null) casing = HologramChannelInput.casing(source);
        }
    }

    private boolean detailed() {
        return hatch && detail.page != HologramPaletteDetail.Page.MODELS;
    }

    private boolean presetsAllowed() {
        return source != null && (site == null ? carried.palettePresets() : site.editor.palettePresets());
    }

    private int listTop() {
        return hatch ? 41 : 23;
    }

    int inventoryY() {
        return top + height - 13;
    }

    int channelX(int step) {
        return left + width - (step < 0 ? 69 : step > 0 ? 13 : 41);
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
            return top + listTop() + 8 + (i - offset) * 19;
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
        return top + footer() - 13;
    }

    private int footer() {
        return height - (fitsTray() ? 19 : 0);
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
        if (y < 21) return x < width / 2 ? CHANNELS : CELLS;
        if (fitsTray() && y >= height - 21) return INVENTORY;
        if (inventory) return -1;
        if (hatch && y >= 23 && y < 40) {
            if (hatch && !detailed() && x < width / 3) return ROLE;
            if (hatch && !detailed() && x >= width - width / 3) return TIER;
            return GROUP;
        }
        if (hatch && y >= toolsY() && y < toolsY() + 17) return toolId(x);
        if (y >= listTop() && y < listTop() + rows * 19) {
            if ((y - listTop()) % 19 >= 17) return -1;
            int row = offset + (y - listTop()) / 19;
            return row < count ? row : -1;
        }
        if (y >= footer() - 21) return x < 24 ? PREV : x >= width - 24 ? NEXT : APPLY;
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
            case APPLY -> detailed() && dirty;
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
        int split = width / 2;
        button(CHANNELS, 4, 4, split - 5, text("channel", "信道"), null, hover, !hatch && !inventory);
        button(CELLS, split, 4, width - split - 4, text("replace", "替换"), null, hover, hatch && !inventory);
        if (chest == null) chest = new ItemStack(net.minecraft.init.Blocks.chest);
        if (fitsTray()) button(
            INVENTORY,
            4,
            height - 21,
            width - 8,
            HologramUiText.projectorOr("native.tray.inventory", "物品栏"),
            chest,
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
        } else if (hatch) {
            String title = detail.page == HologramPaletteDetail.Page.SAMPLES ? text("detail.samples", "样品")
                : text("detail.presets", "仓室预设") + " · "
                    + (detail.downgrade ? text("detail.down", "可降级") : text("detail.exact", "指定等级"));
            button(GROUP, 4, 23, width - 8, title, null, hover, false);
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
            } else {
                drawChannel(i, index, hover, x);
                continue;
            }
            button(i, 4, 41 + (i - offset) * 19, width - 8, name, item, hover, i == current);
        }
        if (count == 0) HologramDockPainter.label(
            hatch && cell == null ? text("pick", "点选投影中的仓室位置") : text("none", "没有可选项"),
            left + 8,
            top + listTop() + 1,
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
        HologramDockPainter.label(status, left + 6, top + footer() - 35, width - 12, 12, HologramEditorTheme.MUTED);
        button(PREV, 4, footer() - 21, 18, "<", null, hover, false);
        if (detailed()) button(APPLY, 24, footer() - 21, width - 48, text("apply", "更新投影"), null, hover, false);
        else {
            String line;
            if (cycles(hover) && enabled(hover)) line = text("detail.hold", "长按展开，滑动选择");
            else if (!hatch) line = HologramUiText.projectorOr("native.channel.quick", "右键恢复继承");
            else if (cell == null) line = "";
            else if (batch) line = caption;
            else if (HologramFieldScreen.open() && HologramLocalControllerEdits.isNativeHatch(cell.targetStack))
                line = HologramUiText.projectorOr("native.palette.restore_shortcut", "Delete 或右键还原外壳");
            else if (HologramFieldScreen.open())
                line = HologramUiText.projectorOr("native.palette.deselect", "再点一次取消选中");
            else line = HologramUiText.projectorOr("native.palette.drag_face", "按住仓室拖动定向");
            HologramDockPainter.label(line, left + 27, top + footer() - 21, width - 54, 17, HologramEditorTheme.TEXT);
        }
        button(NEXT, width - 22, footer() - 21, 18, ">", null, hover, false);
    }

    private HologramChannelDraft channels() {
        return site == null ? carried.channels : site.editor.channels;
    }

    private NBTTagCompound channel(int index) {
        return source.data.getTagList("capabilities", 10)
            .getCompoundTagAt(index);
    }

    private void drawChannel(int row, int index, int hover, int mouse) {
        var c = channel(index);
        int selected = channels().selected(c);
        int value = HologramChannelChoices.value(c, selected);
        boolean main = "main".equals(c.getString("id"));
        boolean inherited = selected >= 0 && !c.getTagList("options", 10)
            .getCompoundTagAt(selected)
            .getBoolean("present");
        int material = inherited ? HologramChannelChoices.effective(c) : selected;
        var stack = main ? casing
            : material < 0 ? null
                : HologramChannelScope.material(
                    c.getTagList("options", 10)
                        .getCompoundTagAt(material));
        String label = main ? HologramUiText.projectorOr("native.ui.main_value", "主值")
            : HologramNativeUiText.capabilityLabel(c);
        int y = listTop() + 19 * (row - offset);
        int field = width - 60;
        button(row, 4, y, field - 23, label, stack, mouse < left + field - 19 ? hover : -1, row == current);
        button(row, field - 18, y, 17, "-", null, Math.abs(mouse - channelX(-1)) < 9 ? hover : -1, false);
        button(row, width - 21, y, 17, "+", null, Math.abs(mouse - channelX(1)) < 9 ? hover : -1, false);
        HologramEditorTheme.INPUT.draw((float) (left + field), top + y, 38, 17);
        boolean editing = input.active(c);
        int ink = editing && input.invalid() ? HologramEditorTheme.ERROR
            : inherited && !editing ? HologramEditorTheme.MUTED : HologramEditorTheme.TEXT;
        String shown = editing ? input.text() : (inherited ? "=" : "") + value;
        HologramDockPainter.label(shown, left + field + 4, top + y, 31, 17, ink);
        if (editing || selected != HologramChannelChoices.selected(c)) Gui.drawRect(
            left + field + 2,
            top + y + 15,
            left + field + 36,
            top + y + 16,
            editing && input.invalid() ? ink : 0xff37b5af);
    }

    private void editChannel(int row, int x, int button) {
        int index = indices[row];
        if (site == null) carried.choose(true, index);
        else site.editor.choose(true, index);
        var c = channel(index);
        int selected = channels().selected(c);
        input.clear();
        int col = x - left;
        if (button == 1) {
            if (!c.getTagList("options", 10)
                .getCompoundTagAt(0)
                .getBoolean("present")) channels().choose(c, 0);
            else channels().choose(c, HologramChannelChoices.selected(c));
        } else if (col >= width - 78) {
            if (col >= width - 60 && col < width - 22) input.focus(c, selected);
            else channels().choose(c, HologramChannelChoices.adjacentValue(c, selected, col < width - 60 ? -1 : 1));
        }
        if (channels().selected(c) != selected) applyEdit();
    }

    private void applyEdit() {
        if (site == null) carried.control(true);
        else site.editor.action(HologramDockFace.Action.SITE_APPLY);
    }

    void tick() {
        if (input.due()) blur();
        if (inventoryVisible()) INVENTORY_MODEL.tick();
    }

    boolean key(char c, int key) {
        if (!input.focused()) return false;
        if (!live() || hatch || inventory || !ready) {
            input.clear();
            return false;
        }
        var active = site == null ? carried.capability() : site.editor.capability();
        if (!input.active(active)) {
            input.clear();
            return false;
        }
        int option = input.key(c, key);
        if (option >= 0) {
            channels().choose(active, option);
            if (channels().dirty()) applyEdit();
        }
        return true;
    }

    void blur() {
        if (input.focused()) key((char) 0, org.lwjgl.input.Keyboard.KEY_RETURN);
    }

    private void button(int id, int col, int row, int w, String name, ItemStack item, int hover, boolean active) {
        boolean enabled = enabled(id), primary = enabled && (id == APPLY || id == INVENTORY);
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

    private boolean cycles(int id) {
        return id == ROLE || id == TIER
            || id == GROUP && hatch && (!detailed() || detail.page == HologramPaletteDetail.Page.PRESETS);
    }

    private void openCycle(int id) {
        var labels = new ArrayList<String>();
        int active;
        if (id == ROLE) {
            active = detail.role;
            labels.add(choices.roles.get(0));
            for (int i = 1; i < choices.roles.size(); i++)
                labels.add(HologramUiConfiguration.roleLabel(choices.roles.get(i)));
        } else if (id == TIER) {
            active = levels.indexOf(detail.tier) + 1;
            labels.add(text("detail.tier", "等级"));
            for (int level : levels) labels.add(HologramPaletteChoices.tierName(level));
        } else if (detailed()) {
            active = detail.downgrade ? 1 : 0;
            labels.add(text("detail.exact", "指定等级"));
            labels.add(text("detail.down", "可降级"));
        } else {
            try {
                directions = site == null ? carried.facingOptions() : site.editor.facingOptions();
            } catch (java.io.IOException invalid) {
                HologramClient.selectionNotice(HologramNativeUiText.reason(invalid.getMessage()));
                return;
            }
            if (directions.length == 0) return;
            int facing = site == null ? carried.facing() : site.editor.facing();
            active = 0;
            labels.add(HologramIsoStructure.faceName(-1));
            for (int side : directions) {
                if (side == facing) active = labels.size();
                labels.add(HologramIsoStructure.faceName(side));
            }
        }
        menu = new HologramHoldMenu(labels, active, left + 4, top + 42, width - 8, height - 46, System.nanoTime());
    }

    private void commitCycle(int id, int index) {
        if (index < 0 || index == menu.current) return;
        if (id == GROUP) {
            if (detailed()) detail.downgrade = index == 1;
            else {
                int face = index == 0 ? -1 : directions[index - 1];
                if (site == null) carried.chooseFacing(face);
                else site.editor.chooseFacing(face);
                applyEdit();
            }
            return;
        }
        if (id == ROLE) {
            detail.role = index;
            detail.tier = -1;
        } else detail.tier = index == 0 ? -1 : levels.get(index - 1);
        offset = 0;
        rebuild();
    }

    @Override
    public void press(int x, int y, int button) {
        if (button == 1 && inventory) INVENTORY_MODEL.cancel();
        int id = hit(x, y);
        pressed = live() && (button == 0 || button == 1 && (cycles(id) || !hatch && !inventory && id >= 0)) ? id : -1;
        if (cycles(pressed) && enabled(pressed)) openCycle(pressed);
        if (input.focused()) blur();
        if (inventory && live() && y >= top + 23) tray.press(INVENTORY_MODEL, x - trayX(), y - top - 23, button);
    }

    @Override
    public void drag(int x, int y) {
        if (inventory) tray.drag(x - trayX(), y - top - 23);
    }

    @Override
    public void cancel() {
        menu = null;
        directions = null;
        tray.cancel();
        pressed = -1;
    }

    @Override
    public void scroll(int x, int y, int delta) {
        if (menu != null) {
            menu.scroll(delta);
            return;
        }
        cancel();
        if (inventory) {
            if (INVENTORY_MODEL.records()) tray.scroll(x - trayX(), y - top - 23, delta);
            return;
        }
        blur();
        if (live()) offset = Math.max(0, Math.min(offset - Integer.signum(delta), count - rows));
    }

    @Override
    public void release(int x, int y, int button) {
        int id = pressed;
        if (cycles(id)) {
            try {
                if (menu != null && live() && enabled(id)) {
                    HologramDockActions.interacted();
                    commitCycle(id, menu.release(x, y, button, id == hit(x, y), System.nanoTime()));
                }
            } finally {
                cancel();
            }
            return;
        }
        if (inventory && id == -1 && live()) {
            tray.release(INVENTORY_MODEL, x - trayX(), y - top - 23, button);
            HologramDockActions.interacted();
        }
        cancel();
        if (button != 0 && !(button == 1 && !hatch && id >= 0) || !live() || id != hit(x, y) || !enabled(id)) return;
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
        } else if (id == APPLY && detailed()) {
            boolean accepted = site == null ? carried.paletteApply(detail) : site.editor.paletteApply(detail);
            if (accepted) detail.clear();
        } else if (id >= 0 && detailed()) {
            int row = indices[id];
            if (detail.page == HologramPaletteDetail.Page.PRESETS) detail.pickPreset(row, source);
            else detail.pickSample(row, source);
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
        } else if (!hatch) editChannel(id, x, button);
        else {
            if (site == null) carried.choose(false, indices[id]);
            else site.editor.choose(false, indices[id]);
            applyEdit();
        }
    }
}
