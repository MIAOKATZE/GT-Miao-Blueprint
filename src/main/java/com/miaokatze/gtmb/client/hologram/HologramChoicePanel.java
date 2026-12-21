// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.client.hologram;

import net.minecraft.client.Minecraft;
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
    private final RenderItem icon = new RenderItem();
    private final HologramIsoStructure carried = HologramIsoStructure.INSTANCE;
    private HologramIsoSite site;
    private HologramState source;
    private HologramState.Cell cell;
    private NBTTagCompound cap;
    private boolean hatch, groups, ready, dirty, batch;
    private int selectedCount;
    private int left, top, width, height, rows, offset, count, current, pressed = -1;
    private int[] indices = new int[0];
    private String caption, hint;

    private HologramChoicePanel() {}

    void hide() {
        cancel();
        source = null;
        cell = null;
        cap = null;
        site = null;
        height = 0;
        groups = false;
    }

    private boolean live() {
        return height > 0 && (site == null ? carried.active() && carried.state() == source
            : site == HologramIsoSite.get() && source == site.displayed()
                && site.page == (hatch ? HologramIsoSite.Page.HATCH : HologramIsoSite.Page.CHANNEL));
    }

    private static String text(String suffix, String fallback) {
        return HologramUiText.projectorOr("native.palette." + suffix, fallback);
    }

    void draw(int w, int h, int x, int y) {
        var target = HologramIsoSite.get();
        if (target == null ? !carried.active()
            : target.page != HologramIsoSite.Page.CHANNEL && target.page != HologramIsoSite.Page.HATCH) {
            hide();
            return;
        }
        var state = target == null ? carried.state() : target.displayed();
        boolean replace = target == null ? carried.hatchTab : target.page == HologramIsoSite.Page.HATCH;
        var selection = target == null ? carried.selectedCell() : target.editor.selectedCell();
        var channel = state == null ? null : target == null ? carried.capability() : target.editor.capability();
        var editing = target == null ? carried.selection() : target.editor.presented(state);
        int size = editing == null ? 0 : editing.cells.size();
        boolean changed = size != selectedCount || height == 0
            || source != state
            || site != target
            || replace != hatch
            || (replace ? selection != cell : channel != cap);
        if (changed) {
            cancel();
            groups = false;
            offset = 0;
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
        dirty = ready && (site == null ? carried.dirty() : site.editor.dirtyChoice());
        int selected = site == null ? carried.selected(groups) : site.editor.selected(groups);
        int previous = current;
        current = -1;
        if (selected >= 0) for (int i = 0; i < count; i++) if (indices[i] == selected) {
            current = i;
            break;
        }
        var dock = HologramDock.INSTANCE;
        int inset = HologramFieldScreen.panelTop();
        width = Math.min(Math.min(214, Math.max(144, w / 3)), Math.max(100, w - HologramDockFace.WIDTH - 28));
        left = inset == 0 && dock.x() < w / 2 ? w - width - 8 : 8;
        top = Math.max(40, inset);
        rows = Math.max(1, Math.min(9, (h - top - 123) / 19));
        height = 79 + rows * 19;
        top = Math.max(3, Math.min(top, h - height - 40));
        if (changed || previous != current) offset = current < 0 ? 0 : current / rows * rows;
        offset = Math.max(0, Math.min(offset, Math.max(0, count - rows)));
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
                    .projectorOr("native.channel.reference", "材质匹配 %1$s 格 · 隐藏 %2$s 格（仅供参考）", scope.total(), hidden);
        }
        HologramDockPainter.withTheme(() -> paint(x, y));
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
            if (cell == null) return;
            indices = new int[cell.candidates.size()];
            for (int i = 0; i < indices.length; i++)
                if (site == null && !batch || HologramLocalControllerEdits.isNativeHatch(cell.candidates.get(i)))
                    indices[count++] = i;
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

    private int hit(int x, int y) {
        x -= left;
        y -= top;
        if (x < 4 || x >= width - 4 || y < 4 || y >= height - 4) return -1;
        if (y < 21) return x < width / 2 ? CHANNELS : CELLS;
        if (y >= 23 && y < 39) return GROUP;
        if (y >= 41 && y < 41 + rows * 19) {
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
            case GROUP -> !hatch || cell != null && !batch;
            case APPLY -> dirty && !groups;
            default -> action != -1;
        };
    }

    private void paint(int x, int y) {
        HologramEditorTheme.PANEL.draw((float) left, top, width, height);
        int hover = hit(x, y);
        button(CHANNELS, 4, 4, width / 2 - 5, text("channel", "信道"), null, hover, !hatch);
        button(CELLS, width / 2 + 1, 4, width / 2 - 5, text("replace", "替换"), null, hover, hatch);
        button(
            GROUP,
            4,
            23,
            width - 8,
            groups ? "<  " + text("groups", "选择信道") : caption + (hatch && batch ? "" : "  >"),
            null,
            hover,
            groups);
        for (int i = offset; i < count && i < offset + rows; i++) {
            int index = indices[i];
            ItemStack item = null;
            String name;
            if (hatch) {
                item = cell.candidates.get(index);
                name = (HologramLocalControllerEdits.matchesCandidate(item, cell.targetStack) ? "✓ " : "")
                    + item.getDisplayName();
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
        HologramEditorNativeTheme.background(enabled, active || pressed == id, enabled && id == hover, primary)
            .draw((float) x, y, w, 17);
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

    @Override
    public boolean contains(int x, int y) {
        return height > 0 && x >= left && x < left + width && y >= top && y < top + height;
    }

    @Override
    public void press(int x, int y, int button) {
        pressed = button == 0 && live() ? hit(x, y) : -1;
    }

    @Override
    public void cancel() {
        pressed = -1;
    }

    @Override
    public void scroll(int x, int y, int delta) {
        cancel();
        if (live()) offset = Math.max(0, Math.min(offset - Integer.signum(delta), count - rows));
    }

    @Override
    public void release(int x, int y, int button) {
        int id = pressed;
        cancel();
        if (button != 0 || !live() || id != hit(x, y) || !enabled(id)) return;
        HologramDockActions.interacted();
        if (id == PREV || id == NEXT) {
            offset = Math.max(0, Math.min(offset + (id == NEXT ? rows : -rows), count - rows));
        } else if (id == GROUP && !hatch) {
            groups = !groups;
            current = -1;
            offset = 0;
            rebuild();
        } else if (id == CELLS || id == CHANNELS) {
            if (site == null) carried.openTool(id == CHANNELS);
            else site.editor
                .action(id == CELLS ? HologramDockFace.Action.SITE_HATCH : HologramDockFace.Action.SITE_CHANNEL);
            hide();
        } else if (id == APPLY || id == GROUP) {
            if (site == null) carried.control(id == APPLY);
            else site.editor
                .action(id == APPLY ? HologramDockFace.Action.SITE_APPLY : HologramDockFace.Action.SITE_GROUP);
        } else {
            if (site == null) carried.choose(groups, indices[id]);
            else site.editor.choose(groups, indices[id]);
            if (groups) hide();
        }
    }
}
