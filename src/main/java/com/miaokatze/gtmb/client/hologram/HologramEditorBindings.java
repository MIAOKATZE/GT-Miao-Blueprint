// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import net.minecraft.client.Minecraft;

import org.lwjgl.input.Keyboard;

/** Client command metadata and bindings only. Neither matching nor registration executes an action. */
class HologramEditorBindings {

    static final class Command {

        final String name, icon;
        private final String fallbackLabel, fallbackHelp;
        String label, help;
        final int control, defaultKey, defaultModifiers;
        final boolean held;
        int key, modifiers;

        Command(String name, String label, String icon, int control, int key, int modifiers, boolean held,
            String help) {
            this.name = name;
            this.fallbackLabel = label;
            this.icon = icon;
            this.control = control;
            this.key = this.defaultKey = key;
            this.modifiers = this.defaultModifiers = modifiers;
            this.held = held;
            this.fallbackHelp = help;
            localize();
        }

        private void localize() {
            label = projectorOr("native.command." + name + ".label", fallbackLabel);
            help = projectorOr("native.command." + name + ".help", fallbackHelp);
        }
    }

    private static final class State {

        final List<Command> commands = new ArrayList<>();
        final Properties preserved = new Properties();
        File file;
    }

    private static final class Client {

        static final HologramEditorBindings INSTANCE = new HologramEditorBindings();
    }

    private final State state;

    /** World input can be the first consumer, before any editor screen has been constructed. */
    static HologramEditorBindings shared() {
        HologramEditorBindings bindings = Client.INSTANCE;
        if (bindings.state.file == null) {
            Minecraft client = Minecraft.getMinecraft();
            if (client != null && client.mcDataDir != null) bindings.load(client.mcDataDir);
        }
        return bindings;
    }

    /** Editors load through their existing init hook. A detached fixture without a client directory stays isolated. */
    static HologramEditorBindings forEditor(boolean detached) {
        HologramEditorBindings bindings = Client.INSTANCE;
        return detached && bindings.state.file == null ? new HologramEditorBindings() : bindings;
    }

    /** The existing editor facade and the world see exactly the same live binding objects. */
    HologramEditorBindings(HologramEditorBindings bindings) {
        this.state = bindings.state;
    }

    void refreshLabels() {
        for (Command command : state.commands) command.localize();
    }

    HologramEditorBindings() {
        state = new State();
        add("editCut", "剪切目标", "cut", -1, Keyboard.KEY_X, 1, false, "复用规划剪切；不直接拆除世界方块。");
        add("editCopy", "复制目标", "copy", 112, Keyboard.KEY_C, 1, false, "复制当前选择的具体目标和配置。");
        add("editPaste", "粘贴目标", "pin", -1, Keyboard.KEY_V, 1, false, "使用已有剪贴板，仍由原编辑链校验目标。");
        add(
            "restoreCell",
            "删除 / 恢复默认壳",
            "delete",
            66,
            Keyboard.KEY_DELETE,
            0,
            false,
            "作者总览删除可编辑内容；控制器规划恢复声明默认壳。只修改规划。");
        add("rotateCell", "六面转向", "rotate", 113, Keyboard.KEY_R, 0, false, "使用已有目标转向命令及其服务端合法性校验。");
        add("editUndo", "撤销规划", "undo", 108, Keyboard.KEY_Z, 1, false, "只撤销规划编辑，不回滚已施工世界。");
        add("editRedo", "重做规划", "redo", 109, Keyboard.KEY_Y, 1, false, "重做已有规划编辑。");
        add("selectAll", "选择全部", "select", -1, Keyboard.KEY_A, 1, false, "选择当前快照中的全部格。");
        add("sameType", "同种全选 / 同种拾取", "select", -1, Keyboard.KEY_T, 0, true, "按住再点选方块，选中所有同种方块。");
        add("sameTypeAdd", "补选同种", "select", -1, Keyboard.KEY_T, 1, false, "按住再点选，把同种方块加入选区。");
        add("clearSelection", "取消选择", "cancel", 69, Keyboard.KEY_D, 1, false, "清除选择；与取消施工或删除目标不同。");
        add("moveHandles", "显示 / 隐藏移动轴", "move", 147, Keyboard.KEY_G, 0, false, "仅在原几何编辑允许的完整选区使用；控制器坐标不能搬移，不影响其目标编辑。");
        add("air", "空气拾取", "box-select", -1, Keyboard.KEY_LMENU, 0, true, "按住此键，沿原预览拾取空气位置。");
        add("cameraLeft", "镜头向左平移", "pan", -1, Keyboard.KEY_A, 0, true, "只平移独立编辑器镜头，不移动玩家。");
        add("cameraRight", "镜头向右平移", "pan", -1, Keyboard.KEY_D, 0, true, "只平移独立编辑器镜头，不移动玩家。");
        add("cameraForward", "镜头向前平移", "pan", -1, Keyboard.KEY_W, 0, true, "只平移独立编辑器镜头，不移动玩家。");
        add("cameraBack", "镜头向后平移", "pan", -1, Keyboard.KEY_S, 0, true, "只平移独立编辑器镜头，不移动玩家。");
        add("modeBuild", "规划模式：建造", "place", 70, Keyboard.KEY_1, 0, false, "切换建造规划，不执行施工。");
        add("modeReplace", "规划模式：替换", "structure", 71, Keyboard.KEY_2, 0, false, "切换到替换规划。");
        add("modeRemove", "规划模式：拆除", "delete", 72, Keyboard.KEY_3, 0, false, "实体控制器规划专用；虚拟蓝图不开放拆除。");
        add("resetView", "复位编辑视角", "reset-view", 14, Keyboard.KEY_HOME, 0, false, "复用编辑器相机复位，不改变玩家或世界。");
        add("frontView", "正面正交视角", "world", -1, Keyboard.KEY_NUMPAD1, 0, false, "只改变编辑器镜头。");
        add("rightView", "侧面正交视角", "world", -1, Keyboard.KEY_NUMPAD3, 0, false, "只改变编辑器镜头。");
        add("topView", "顶部正交视角", "world", -1, Keyboard.KEY_NUMPAD7, 0, false, "只改变编辑器镜头。");
        add("allLayers", "切换全部层 / 当前层", "layer", 11, Keyboard.KEY_F, 0, false, "复用原预览层高过滤。");
        add("layerDown", "上一层", "layer", 12, Keyboard.KEY_NEXT, 0, false, "向下切换原预览图层。");
        add("layerUp", "下一层", "layer", 13, Keyboard.KEY_PRIOR, 0, false, "向上切换原预览图层。");
        add("inventory", "背包 / 来源选材", "material", 61, Keyboard.KEY_I, 0, false, "打开真实背包与已启用材料来源；不会立即取料。");
        add("candidates", "更换目标", "structure", 95, Keyboard.KEY_B, 0, false, "选出所选格可用的外壳或仓室。");
        add("hatchFacing", "切换仓室朝向", "rotate", 99, Keyboard.KEY_R, 2, false, "单选仓室后切换朝向。");
        add("hatchPreset", "仓室预设", "settings", 94, Keyboard.KEY_P, 0, false, "管理常用仓室搭配，应用到当前结构。");
        add("channels", "结构等级 / 信道", "settings", 60, Keyboard.KEY_O, 0, false, "修改实际来源结构主值与具名信道。");
        add("structure", "进入所选来源结构", "structure", 163, Keyboard.KEY_RETURN, 1, false, "按真实 structureId 进入成员配置。");
        add("overview", "返回区域总览", "back", 165, Keyboard.KEY_BACK, 0, false, "保留各来源成员的当前配置并返回总览。");
        add("sources", "材料来源设置", "material", 78, Keyboard.KEY_M, 0, false, "主背包、容器与 ME 开关和优先级沿用现有配置链。");
        add("library", "蓝图库", "library", 149, Keyboard.KEY_L, 0, false, "进入已有蓝图库，不制造新的世界或会话。");
        add("projectionWorkspace", "投影工作区", "world", -1, Keyboard.KEY_1, 1, false, "查看最近一次控制器投影；没有投影时提示右击控制器。");
        add("blueprintWorkspace", "蓝图工作区", "library", -1, Keyboard.KEY_2, 1, false, "进入作者蓝图；已有投影须先确认放弃，取消则保留原内容。");
        add("cutWorkspace", "剪切工作区", "cut", -1, Keyboard.KEY_3, 1, false, "在当前工作台打开剪切列表与预览。");
        add("process", "蓝图处理", "process", 220, Keyboard.KEY_F4, 0, false, "打开蓝图处理向导。");
        add("save", "保存当前蓝图", "save", 140, Keyboard.KEY_S, 1, false, "直接保存当前编辑蓝图；公库来源另存本地副本，保留服务器审核。");
        add("text", "文字蓝图", "text", 331, Keyboard.KEY_F7, 0, false, "复用文字编辑与附件选位流程。");
        add("image", "图片蓝图", "image", 332, Keyboard.KEY_F8, 0, false, "复用图片编辑与附件选位流程。");
        add("rotateTextVertical", "文字竖向转动", "rotate", -1, Keyboard.KEY_R, 4, false, "只对已有文字附件使用原竖向旋转操作。");
        add("floatingTools", "唤出 / 收起浮动工具", "detach", -1, Keyboard.KEY_SPACE, 0, false, "拖动标题移动工具条；收起后仍可从左侧或此快捷键唤回。");
        add("shortcuts", "编辑器快捷键", "help", 110, Keyboard.KEY_F1, 0, false, "编辑器命令独立于游戏键位；E / Esc 逐级返回，根层才退出。");
        add("viewWorkspace", "视图与工作区", "world", -1, Keyboard.KEY_NONE, 0, false, "打开视图、切片、世界投影和现有工作区入口；不改变当前选择。");
        add("viewCycle", "目标 / 现场 / 差分", "visible", 10, Keyboard.KEY_NONE, 0, false, "切换目标结构、真实现场和施工差分。");
        add("worldPreview", "世界投影显示", "world", 15, Keyboard.KEY_NONE, 0, false, "显示或隐藏世界中的材质预览，不执行施工。");
        add(
            "areaSelection",
            "框选世界区域",
            "box-select",
            178,
            Keyboard.KEY_NONE,
            0,
            false,
            "开始世界框选：左键第一角、右键第二角，Alt使用玩家位置，再次Shift+右击完成，Esc取消。");
        add(
            "clearWorkspace",
            "清空当前工作区",
            "clear",
            330,
            Keyboard.KEY_DELETE,
            3,
            false,
            "清空当前编辑工作区；这不是拆除世界方块，未保存内容沿原放弃确认流程处理。");
        add(
            "networkBindings",
            "已有量子类群绑定",
            "quantum",
            196,
            Keyboard.KEY_NONE,
            0,
            false,
            "打开当前蓝图已登记量子类群的真实网络绑定，不创建虚构节点或网络。");
        add("aeMarking", "AE 容器标记", "storage", 179, Keyboard.KEY_NONE, 0, false, "打开自有AE标记容器；NEI拖入、背包样本仅修改蓝图标记。");
    }

    private void add(String name, String label, String icon, int control, int key, int modifiers, boolean held,
        String help) {
        state.commands.add(new Command(name, label, icon, control, key, modifiers, held, help));
    }

    int size() {
        return state.commands.size();
    }

    Command get(int index) {
        return index >= 0 && index < state.commands.size() ? state.commands.get(index) : null;
    }

    Command get(String name) {
        for (Command command : state.commands) if (command.name.equals(name)) return command;
        return null;
    }

    int index(String name) {
        for (int i = 0; i < state.commands.size(); i++) if (state.commands.get(i).name.equals(name)) return i;
        return -1;
    }

    String shortcut(String name) {
        Command command = get(name);
        if (command == null || command.key == Keyboard.KEY_NONE) return projectorOr("native.ui.unbound", "未绑定");
        String keyName = Keyboard.getKeyName(command.key);
        return ((command.modifiers & 1) != 0 ? "Ctrl+" : "") + ((command.modifiers & 2) != 0 ? "Shift+" : "")
            + ((command.modifiers & 4) != 0 ? "Alt+" : "")
            + (keyName == null ? Integer.toString(command.key) : keyName);
    }

    boolean matches(String name, int key, int modifiers) {
        Command command = get(name);
        return key != Keyboard.KEY_NONE && command != null
            && command.key == key
            && command.modifiers == normalizedModifiers(key, modifiers);
    }

    String match(int key, int modifiers) {
        if (key != Keyboard.KEY_NONE) {
            int normalized = normalizedModifiers(key, modifiers);
            for (Command command : state.commands)
                if (command.key == key && command.modifiers == normalized) return command.name;
        }
        return "";
    }

    static int normalizedModifiers(int key, int modifiers) {
        if (key == Keyboard.KEY_LCONTROL || key == Keyboard.KEY_RCONTROL) return modifiers & ~1;
        if (key == Keyboard.KEY_LSHIFT || key == Keyboard.KEY_RSHIFT) return modifiers & ~2;
        if (key == Keyboard.KEY_LMENU || key == Keyboard.KEY_RMENU) return modifiers & ~4;
        return modifiers;
    }

    boolean bind(int index, int key, int modifiers) {
        Command target = get(index);
        if (target == null || key <= Keyboard.KEY_NONE
            || key >= Keyboard.KEYBOARD_SIZE
            || key == Keyboard.KEY_ESCAPE
            || key == Keyboard.KEY_E
            || modifiers < 0
            || modifiers > 7) return false;
        modifiers = normalizedModifiers(key, modifiers);
        if (HologramKeyBindings.isModifier(key) && !target.held) return false;
        for (Command command : state.commands)
            if (command != target && command.key == key && command.modifiers == modifiers) return false;
        target.key = key;
        target.modifiers = modifiers;
        return true;
    }

    void defaults() {
        for (Command command : state.commands) {
            command.key = command.defaultKey;
            command.modifiers = command.defaultModifiers;
        }
    }

    /** Explicit editor init/reload or first world use only. Matching, held keys and labels never read disk. */
    boolean load(File gameDirectory) {
        File config = new File(gameDirectory, "config");
        File target = new File(config, "gtmb-hologram-editor-keys.properties");
        state.file = target;
        state.preserved.clear();
        defaults();
        boolean legacy = !target.isFile();
        File source = legacy ? new File(config, "gtmb-hologram-keys.properties") : target;
        if (!source.isFile()) return true;
        Properties values = new Properties();
        try (FileInputStream input = new FileInputStream(source)) {
            values.load(input);
            // Validate the complete candidate map before changing any live binding.
            int[] keys = new int[size()], modifiers = new int[size()];
            for (int i = 0; i < size(); i++) {
                Command command = get(i);
                String[] pair = values.getProperty(command.name, command.defaultKey + ":" + command.defaultModifiers)
                    .split(":");
                if (pair.length != 2) throw new IllegalArgumentException("Invalid editor key binding");
                keys[i] = Integer.parseInt(pair[0]);
                modifiers[i] = normalizedModifiers(keys[i], Integer.parseInt(pair[1]));
                if (legacy && keys[i] == Keyboard.KEY_E) {
                    // E now exits the editor. Retire this one legacy binding without losing the player's other keys.
                    keys[i] = Keyboard.KEY_NONE;
                    modifiers[i] = 0;
                }
                if (keys[i] < 0 || keys[i] >= Keyboard.KEYBOARD_SIZE
                    || keys[i] == Keyboard.KEY_E
                    || keys[i] == Keyboard.KEY_ESCAPE
                    || modifiers[i] < 0
                    || modifiers[i] > 7
                    || HologramKeyBindings.isModifier(keys[i]) && !command.held)
                    throw new IllegalArgumentException("Reserved editor key binding");
                for (int j = 0; j < i; j++)
                    if (keys[i] != Keyboard.KEY_NONE && keys[i] == keys[j] && modifiers[i] == modifiers[j]) {
                        if (legacy && i >= HologramKeyBindings.ACTIONS.length) {
                            // Existing user bindings take priority over newly introduced defaults.
                            keys[i] = Keyboard.KEY_NONE;
                            modifiers[i] = 0;
                        } else throw new IllegalArgumentException("Conflicting editor key binding");
                    }
            }
            // Earlier versions saved this command as unbound. Respect any existing owner of its new shortcut.
            int clear = index("clearWorkspace");
            if (!"2".equals(values.getProperty("editorKeySchema")) && keys[clear] == Keyboard.KEY_NONE) {
                Command command = get(clear);
                boolean available = true;
                for (int i = 0; i < size(); i++)
                    if (i != clear && keys[i] == command.defaultKey && modifiers[i] == command.defaultModifiers)
                        available = false;
                if (available) {
                    keys[clear] = command.defaultKey;
                    modifiers[clear] = command.defaultModifiers;
                }
            }
            for (int i = 0; i < size(); i++) {
                get(i).key = keys[i];
                get(i).modifiers = modifiers[i];
            }
            state.preserved.putAll(values);
            return true;
        } catch (IOException | RuntimeException invalid) {
            defaults();
            return false;
        }
    }

    boolean save() {
        File file = state.file;
        if (file == null) return false;
        File parent = file.getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) return false;
        Properties values = new Properties();
        values.putAll(state.preserved);
        values.setProperty("editorKeySchema", "2");
        for (Command command : state.commands) values.setProperty(command.name, command.key + ":" + command.modifiers);
        try (FileOutputStream output = new FileOutputStream(file)) {
            values.store(output, "GTMB independent editor shortcuts (ctrl=1, shift=2, alt=4); E/Esc return one layer");
            return true;
        } catch (IOException failure) {
            return false;
        }
    }
}
