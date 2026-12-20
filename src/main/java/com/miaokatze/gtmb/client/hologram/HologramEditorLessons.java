// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Domain lessons contain intent and stable control identities, never drawing or screen coordinates. */
final class HologramEditorLessons {

    enum Operation {
        CONTROL,
        HOVER,
        HOVER_NATIVE,
        OPEN_TOOL,
        OPEN_CAPABILITY,
        SELECT_CANDIDATE,
        SELECT_CELL,
        SELECT_STRUCTURE,
        HANDLES,
        MOVE_X,
        MOVE_XZ,
        COPY_X,
        CLOSE_PANEL,
        CONFIRM_DISCARD,
        CANCEL_DISCARD,
        CLOSE_MATERIAL,
        LIBRARY,
        EDITOR,
        SETTINGS,
        OPEN_DOCK,
        CLOSE_TARGET,
        OPEN_TARGET,
        CLOSE_SOURCE,
        OPEN_SOURCE,
        OPEN_MATERIAL,
        TYPE_CAPABILITY,
        APPLY_CAPABILITY,
        PROMPT,
        MATERIALS,
        WORLD_MODE,
        FIRST_CORNER,
        SECOND_CORNER,
        WORLD_MOVE_XZ,
        WORLD_ADJUST_CORNER,
        BOX_SUBMIT,
        CUT_SOURCE_REVIEW,
        CUT_STORE,
        CUT_OPEN_STORAGE,
        CUT_TAKE,
        CUT_LOCK,
        CUT_PLACE_REVIEW,
        CUT_CANCEL,
        CUT_PLACE,
        CUT_LIST_CLICK,
        CUT_LIST_ORBIT,
        ATTACHMENT_CLICK,
        TYPE_ATTACHMENT,
        SELECT_PICTURE,
        POSITION_ATTACHMENT,
        SELECT_ATTACHMENT
    }

    static final class Action {

        final Operation operation;
        final int control;
        final String target;

        private Action(Operation operation, int control, String target) {
            this.operation = operation;
            this.control = control;
            this.target = target;
        }

        boolean drag() {
            return operation == Operation.MOVE_X || operation == Operation.MOVE_XZ
                || operation == Operation.COPY_X
                || operation == Operation.WORLD_MOVE_XZ
                || operation == Operation.CUT_LIST_ORBIT;
        }

        boolean hover() {
            return operation == Operation.HOVER || operation == Operation.HOVER_NATIVE
                || operation == Operation.WORLD_MODE;
        }
    }

    static final class Step {

        final String title, description, focus;
        final List<Action> actions;

        private Step(String title, String description, String focus, Action... actions) {
            this.title = title;
            this.description = description;
            this.focus = focus;
            this.actions = Collections.unmodifiableList(new ArrayList<>(Arrays.asList(actions)));
        }
    }

    private HologramEditorLessons() {}

    static List<Step> course(String topic, HologramEditorCommands commands) {
        List<Step> steps = new ArrayList<>();
        if (topic.equals("projection")) projection(steps);
        else if (topic.equals("blueprint")) blueprint(steps, commands);
        else if (topic.equals("structure")) structure(steps);
        else if (topic.equals("iso")) iso(steps);
        else if (topic.equals("cut")) cut(steps);
        else if (topic.equals("text") || topic.equals("picture")) attachment(steps, topic.equals("picture"));
        else if (topic.equals("box-fps") || topic.equals("box-iso")
            || topic.equals("cut-fps")
            || topic.equals("cut-iso")) world(steps, topic);
        else throw new IllegalArgumentException("Unknown editor lesson: " + topic);
        return Collections.unmodifiableList(steps);
    }

    static List<Step> course(String topic, HologramEditorCommands commands, HologramState observed) {
        List<Step> steps = new ArrayList<>(course(topic, commands));
        if (topic.equals("projection") || topic.equals("structure")) {
            boolean direct = !hasDeclaredStructure(observed);
            if (direct) {
                for (int i = 0; i < steps.size(); i++) {
                    Step old = steps.get(i);
                    List<Action> actions = new ArrayList<>();
                    for (Action action : old.actions)
                        if (action.operation != Operation.SELECT_STRUCTURE && action.control != 163
                            && action.control != 165) actions.add(action);
                    steps.set(i, new Step(old.title, old.description, old.focus, actions.toArray(new Action[0])));
                }
                int sourceStep = topic.equals("projection") ? 1 : 0;
                Step source = steps.get(sourceStep);
                steps.set(
                    sourceStep,
                    new Step(
                        projectorOr("native.lesson.channels.single", "单控制器来源"),
                        projectorOr("native.lesson.channels.single_help", "本课使用一台电力高炉的采集规划。单个控制器可以直接编辑信道。"),
                        source.focus,
                        source.actions.toArray(new Action[0])));
            }
            boolean details = false;
            for (HologramState.Cell cell : observed.cells) if (!cell.candidates.isEmpty()) details = true;
            if (!details) {
                int candidateStep = topic.equals("projection") ? 3 : 2;
                Step old = steps.get(candidateStep);
                List<Action> actions = new ArrayList<>();
                for (Action action : old.actions)
                    if (action.operation != Operation.SELECT_CANDIDATE) actions.add(action);
                steps.set(
                    candidateStep,
                    new Step(
                        projectorOr("native.lesson.channels.missing", "查看候选入口"),
                        projectorOr("native.lesson.channels.missing_help", "这份样例没有逐格候选详情。实际更换目标时，可从窗口打开信道。"),
                        old.focus,
                        actions.toArray(new Action[0])));
            }
        }
        if (topic.equals("blueprint")) {
            int networkStep = stepIndex(steps, "量子组与网络"), nbtStep = stepIndex(steps, "NBT 审阅");
            if (observed.data.getCompoundTag("networkBindings")
                .getTagList("groups", 10)
                .tagCount() > 0) {
                Step old = steps.get(networkStep);
                steps.set(
                    networkStep,
                    new Step(
                        old.title,
                        "从视图与工作区打开真实网络绑定入口，查看本例已有的网络组；演示不会修改真实网络。",
                        "modal",
                        action(Operation.CLOSE_PANEL, "modal.close"),
                        action(Operation.OPEN_TOOL, "viewWorkspace"),
                        control(HologramEditorControlIds.TOOLS + 400 + commands.index("networkBindings"))));
            }
            boolean canNbt = !observed.data.getBoolean("blueprintProcessingRequired")
                || observed.data.getBoolean("blueprintProcessingComplete")
                || observed.data.getBoolean("blueprintSaved");
            if (canNbt) {
                Step old = steps.get(nbtStep);
                steps.set(
                    nbtStep,
                    new Step(
                        old.title,
                        "该样例从已保存的教学库载入，NBT 工具沿用已有来源门禁。本课只悬停真实入口，不打开或编辑窗口，也不编造逐格 NBT 原值。",
                        "control.166",
                        action(Operation.CLOSE_PANEL, "modal.close"),
                        action(Operation.HOVER_NATIVE, "control.166")));
            }
        }
        return Collections.unmodifiableList(steps);
    }

    /** The empty membership bucket contains loose/controller cells, and is never a declared area member. */
    static boolean hasDeclaredStructure(HologramState observed) {
        net.minecraft.nbt.NBTTagList declarations = observed.data.getTagList("structures", 10);
        for (int i = 0; i < declarations.tagCount(); i++) {
            String id = declarations.getCompoundTagAt(i)
                .getString("id");
            if (!id.isEmpty() && !observed.structureMembers.getOrDefault(id, Collections.emptyList())
                .isEmpty()) return true;
        }
        return false;
    }

    private static Action control(int id) {
        return new Action(Operation.CONTROL, id, "control." + id);
    }

    private static int stepIndex(List<Step> steps, String title) {
        for (int i = 0; i < steps.size(); i++) if (title.equals(steps.get(i).title)) return i;
        throw new IllegalStateException("Missing lesson step: " + title);
    }

    private static Action action(Operation operation, String target) {
        return new Action(operation, -1, target);
    }

    private static void add(List<Step> list, String title, String text, String focus, Action... actions) {
        List<Action> routed = new ArrayList<>();
        for (Action action : actions) {
            String page = null;
            switch (action.operation) {
                case CLOSE_TARGET:
                case OPEN_TARGET:
                    page = "launcher.0";
                    break;
                case CLOSE_SOURCE:
                case OPEN_SOURCE:
                    page = "launcher.3";
                    break;
                case OPEN_MATERIAL:
                    page = "launcher.4";
                    break;
                default:
                    break;
            }
            if (page != null) routed.add(action(Operation.OPEN_DOCK, page));
            routed.add(action);
        }
        list.add(new Step(title, text, focus, routed.toArray(new Action[0])));
    }

    private static void projection(List<Step> s) {
        add(
            s,
            "从真实控制器取得投影",
            "手持投影仪右击真实控制器，导入其结构；右击空气返回已有工作区。本课用一台电力高炉的采集规划演示，控制器是锚点，不是已成型证明。",
            "viewport",
            action(Operation.SELECT_CELL, "viewport"));
        add(
            s,
            "进入来源结构",
            "点轮廓整选，再进入结构编辑。各来源成员独立保存参数。",
            "inspector",
            action(Operation.SELECT_STRUCTURE, "viewport"),
            action(Operation.CLOSE_TARGET, "properties.target"),
            action(Operation.OPEN_SOURCE, "properties.source"),
            control(163));
        add(
            s,
            "声明参数与信道",
            "只编辑机器实际声明的能力；仓室电压与结构主值分开。",
            "modal",
            control(60),
            action(Operation.OPEN_CAPABILITY, "config.capability"),
            action(Operation.TYPE_CAPABILITY, "config.option.value"),
            action(Operation.APPLY_CAPABILITY, "control.68"));
        add(
            s,
            "具体设备候选",
            "类型与等级负责筛选，最终目标仍是具体设备及其精确 NBT。",
            "modal",
            action(Operation.CLOSE_PANEL, "modal.close"),
            action(Operation.SELECT_CELL, "viewport"),
            action(Operation.CLOSE_SOURCE, "properties.source"),
            action(Operation.OPEN_TARGET, "properties.target"),
            control(95),
            action(Operation.SELECT_CANDIDATE, "config.candidate.row.0"));
        add(
            s,
            "实体仓室预设",
            HologramUiText
                .projectorOr("native.lesson.projection_preset_target", "预设更新完整目标中所有可替换外壳位置，保留声明必需仓室；手选和精确混搭作为显式目标。"),
            "modal",
            action(Operation.CLOSE_PANEL, "modal.close"),
            control(94),
            control(105));
        add(s, "本机命名搭配", "自定义搭配保存具体设备及数量。这里只查看入口，不命名写盘。", "modal", control(1711));
        add(
            s,
            "材料核验",
            "先核对来源与精确需求，最后只确认一次。示例库存不代表实时库存。",
            "materials",
            action(Operation.CLOSE_PANEL, "modal.close"),
            action(Operation.CLOSE_TARGET, "properties.target"),
            action(Operation.OPEN_MATERIAL, "properties.material"),
            control(78),
            action(Operation.CLOSE_PANEL, "modal.close"),
            action(Operation.MATERIALS, "viewport"));
        add(s, "返回工作区", "结束后恢复原控件树、草稿、相机与选区。", "viewport", action(Operation.CLOSE_MATERIAL, "materials.cancel"));
    }

    private static void attachment(List<Step> s, boolean picture) {
        String noun = picture ? "图片" : "文字", editor = picture ? "picture" : "text";
        String tool = picture ? "image" : "text";
        String panel = "attachment." + editor + ".panel";
        add(s, "准备附加内容", "本课的隔离石台用于展示与承托附件。直接从工具打开编辑器，生成后才在画布选择位置并确认，无需预先选格。", "viewport");
        add(s, "打开" + noun + "浮窗", "从左侧工具打开工作台内的" + noun + "浮窗，原规划保留在背后。", panel, action(Operation.OPEN_TOOL, tool));
        if (picture) {
            add(
                s,
                "读取本地示例图",
                "将自己的图片放入 MiaoBlueprintPicture 后，点击文件行读取。本课只读取临时生成的 8×8 示例图；不会读取你的其他图片。",
                panel,
                action(Operation.SELECT_PICTURE, "attachment.picture.file.0"));
            add(
                s,
                "控制像素规模",
                "将短边设为 8 像素，保留纵横比。像素大小与厚度决定生成的小瓷砖体积。",
                "attachment.picture.field.shortSide",
                action(Operation.TYPE_ATTACHMENT, "attachment.picture.field.shortSide"));
            add(
                s,
                "预览滤镜",
                "打开滤镜页并切换一次黑白滤镜，真实预览会重新计算。抠图和色彩参数可在同页调整，本课保持其余默认值。",
                panel,
                action(Operation.ATTACHMENT_CLICK, "attachment.picture.filters"),
                action(Operation.ATTACHMENT_CLICK, "attachment.picture.filter"));
        } else {
            add(
                s,
                "输入短文字",
                "在真实多行输入框键入 GT。字体、像素宽高、厚度和颜色可以调整，本课沿用默认值。",
                "attachment.text.input",
                action(Operation.TYPE_ATTACHMENT, "attachment.text.input"));
        }
        add(
            s,
            "生成" + noun + "草稿",
            "点击生成，沿真实生成器计算小瓷砖。预设询问中选择不保存，本课不写入本地预设库。",
            "viewport",
            action(Operation.ATTACHMENT_CLICK, "attachment." + editor + ".generate"),
            action(Operation.ATTACHMENT_CLICK, "attachment.preset.skip"));
        add(
            s,
            "在石台上选位",
            "移动演示鼠标并点击石台顶面，为附件选定实际位置。此时仍是可调整的预览；R / Alt+R 可旋转，小键盘或手柄可微调。",
            "viewport",
            action(Operation.POSITION_ATTACHMENT, "viewport"));
        add(s, "确认附加到规划", "再次点击左侧确认放置，把生成结果加入本课的隔离规划。真实使用时也要经过这次明确确认。", "viewport", action(Operation.OPEN_TOOL, tool));
        add(
            s,
            "整体选择附件",
            "点附件轮廓整体选中。文字与图片保留为可编辑的整体，再次点击对应工具可以编辑内容。",
            "viewport",
            action(Operation.SELECT_ATTACHMENT, "viewport"));
        add(
            s,
            "用手柄移动附件",
            "显示手柄，沿 X 移动 2 格。附件整体移动，原石台保持原位。",
            "viewport",
            action(Operation.HANDLES, "viewport"),
            action(Operation.MOVE_X, "gizmo.x"));
        add(s, "返回原工作区", "完成、跳过或返回都会清理本课的临时附件与示例图片，并恢复进入前的工作区；上一步和重播恢复对应的教学状态。", "viewport");
    }

    private static void blueprint(List<Step> s, HologramEditorCommands commands) {
        add(
            s,
            "空白草稿与蓝图库",
            "从空白工作区开始。右侧两行是教学内存中的规划，首次载入前中央画布没有结构。",
            "library",
            action(Operation.LIBRARY, "header.library"));
        add(s, "首次载入规划", "点击第一行，载入两台电力高炉规划：一台在地面，一台在左后方有支柱的平台上。地面空位留给后续移动与复制；首次空稿载入无需丢弃确认。", "library", control(14000));
        add(
            s,
            "精确选格",
            "按住中键拖动平移镜头，左键拖动旋转，滚轮缩放；左键单击选格。Ctrl 增减选格；" + commands.shortcut("sameType") + " 扩展同类。点结构轮廓可整选成员。",
            "viewport",
            action(Operation.SELECT_CELL, "viewport"));
        add(
            s,
            "完整结构与手柄",
            commands.shortcut("moveHandles") + " 显示三轴与三平面；世界坐标轴不会随镜头改变。",
            "viewport",
            action(Operation.SELECT_STRUCTURE, "viewport"),
            action(Operation.HANDLES, "viewport"));
        add(
            s,
            "沿轴移动",
            "按住 X 手柄向正 X 移动 2 格，地面高炉仍落在地基上；平台高炉保持原位。模型按整格吸附。",
            "viewport",
            action(Operation.MOVE_X, "gizmo.x"));
        add(
            s,
            "换行时保留未保存修改",
            "返回库并点另一行会先询问是否丢弃。点击保留当前规划，保留刚才向 X 移动 2 格的结果；当前仍是两台高炉。",
            "library",
            action(Operation.LIBRARY, "header.library"),
            control(14001),
            action(Operation.CANCEL_DISCARD, "control.225"));
        add(
            s,
            "确认后切换来源",
            "再次点另一行，明确点击丢弃并载入，撤回刚才的轴向移动，恢复原始两台规划。随后整选地面高炉，为新的地面布局作准备。",
            "viewport",
            control(14001),
            action(Operation.CONFIRM_DISCARD, "control.224"),
            action(Operation.SELECT_CELL, "viewport"),
            action(Operation.SELECT_STRUCTURE, "viewport"));
        add(
            s,
            "平面布置地面高炉",
            "拖 XZ 平面向正 X 移动 3 格、正 Z 移动 1 格，将地面高炉移入地基右侧空位；高度保持不变。XY、YZ 使用同样的原生逆解。",
            "viewport",
            action(Operation.MOVE_XZ, "gizmo.xz"));
        add(
            s,
            "复制到另一空位",
            "起拖时按 Ctrl 锁定复制意图，沿 X 向负方向拖动 5 格。原高炉保留在右侧，副本落在左侧空位，两台之间留出通道；此时共三台：两台地面、一台平台。",
            "viewport",
            action(Operation.COPY_X, "gizmo.x"));
        add(
            s,
            "来源成员参数",
            "先进入实际来源成员，再编辑其声明参数与具名信道。",
            "modal",
            action(Operation.CLOSE_TARGET, "properties.target"),
            action(Operation.OPEN_SOURCE, "properties.source"),
            control(163),
            control(60));
        add(
            s,
            "输入与应用",
            "字段是本地输入；点击应用才交给隔离会话处理。",
            "modal",
            action(Operation.OPEN_CAPABILITY, "config.capability"),
            action(Operation.TYPE_CAPABILITY, "config.option.value"),
            action(Operation.APPLY_CAPABILITY, "control.68"));
        add(
            s,
            "设备、默认壳与朝向",
            "候选保留具体设备身份、合法范围与配置 NBT。",
            "modal",
            action(Operation.CLOSE_PANEL, "modal.close"),
            action(Operation.SELECT_CELL, "viewport"),
            action(Operation.CLOSE_SOURCE, "properties.source"),
            action(Operation.OPEN_TARGET, "properties.target"),
            control(95),
            action(Operation.SELECT_CANDIDATE, "config.candidate.row.0"));
        add(
            s,
            "作者蓝图的边界",
            "仓室预设只用于完整实体结构，作者蓝图保持禁用。这里只悬停查看真实限制；仍可逐格选择设备或编辑来源声明。",
            "control.94",
            action(Operation.CLOSE_PANEL, "modal.close"),
            action(Operation.HOVER_NATIVE, "control.94"));
        add(
            s,
            "材料来源",
            "背包、物品容器和 ME 是独立来源；ME 仍须满足绑定与权限。",
            "modal",
            action(Operation.CLOSE_PANEL, "modal.close"),
            action(Operation.CLOSE_TARGET, "properties.target"),
            action(Operation.OPEN_MATERIAL, "properties.material"),
            control(78));
        add(
            s,
            "文字工具入口",
            "文字工具打开工作台内浮窗。完整输入、生成和附加操作见教程列表的「文字附加」独立课；本课继续演示结构与蓝图处理。",
            "control." + (HologramEditorControlIds.TOOLS + commands.index("text")),
            action(Operation.CLOSE_PANEL, "modal.close"),
            action(Operation.HOVER, "text"));
        add(
            s,
            "图片工具入口",
            "图片工具打开工作台内浮窗。读取本地图、滤镜、生成和附加操作见教程列表的「图片附加」独立课。",
            "control." + (HologramEditorControlIds.TOOLS + commands.index("image")),
            action(Operation.HOVER, "image"));
        add(
            s,
            "注释与区域",
            "提示词、提示区和排除区按对象保存，不代替世界过滤执行。",
            "modal",
            action(Operation.SETTINGS, "launcher.1"),
            action(Operation.PROMPT, "control.146"));
        add(
            s,
            "NBT 审阅",
            "NBT 入口沿用实际来源与处理门禁。本课只悬停查看，不打开或编辑窗口，也不编造未录入的逐格 NBT 原值。",
            "control.166",
            action(Operation.CLOSE_PANEL, "modal.close"),
            action(Operation.HOVER_NATIVE, "control.166"));
        add(
            s,
            "量子组与网络",
            "在视图与工作区查看真实网络入口。本例没有已登记量子类群，因此绑定入口不开放。",
            "tools.network.unavailable",
            action(Operation.CLOSE_PANEL, "modal.close"),
            action(Operation.OPEN_TOOL, "viewWorkspace"),
            action(Operation.HOVER_NATIVE, "tools.network.unavailable"));
        add(
            s,
            "倾向自用",
            "从实际处理入口选择自用倾向；这是处理策略，不是仓室搭配。",
            "processing",
            action(Operation.CLOSE_PANEL, "modal.close"),
            action(Operation.SETTINGS, "launcher.1"),
            control(220),
            control(232));
        add(s, "倾向分享", "切换分享倾向，查看去标识、量子重绑与外部关系策略。", "processing", control(233));
        add(
            s,
            "保存与覆盖",
            "名称与保存按钮在独立保存侧栏。这里只悬停查看保存和覆盖入口；是否可用以当前实际门禁为准，不执行保存，也不写文件。",
            "library.save",
            action(Operation.CLOSE_PANEL, "modal.close"),
            action(Operation.OPEN_DOCK, "header.save"),
            action(Operation.HOVER_NATIVE, "library.name"),
            action(Operation.HOVER_NATIVE, "control.140"),
            action(Operation.HOVER_NATIVE, "library.save.overwrite"));
        add(
            s,
            "施工前的材料核验",
            "真实放置须在世界先移动并锁定 ghost。本课只查看同一个材料核验窗口，不执行世界定位或施工，也不把样例标记为已锁定。",
            "materials",
            action(Operation.MATERIALS, "viewport"));
        add(s, "唯一最终确认", "逐项核对需求、已有与缺失；本次 NBT、缓存和补料各有原有门禁。", "materials");
        add(
            s,
            "返回蓝图库",
            "完成或跳过都恢复原窗口、字段、布局与选区。",
            "library",
            action(Operation.CLOSE_MATERIAL, "materials.cancel"),
            action(Operation.LIBRARY, "header.library"));
    }

    private static void structure(List<Step> s) {
        add(
            s,
            projectorOr("native.lesson.channels.source", "选择来源结构"),
            projectorOr("native.lesson.channels.source_help", "选结构轮廓，进入对应成员再编辑。每个来源的信道独立保存。"),
            "inspector",
            action(Operation.SELECT_CELL, "viewport"),
            action(Operation.SELECT_STRUCTURE, "viewport"),
            action(Operation.CLOSE_TARGET, "properties.target"),
            action(Operation.OPEN_SOURCE, "properties.source"),
            control(163));
        add(
            s,
            projectorOr("native.lesson.channels.edit", "打开信道"),
            projectorOr("native.lesson.channels.edit_help", "在工作区按 O，或从结构工具栏、选中格快捷栏打开信道。只调整该来源声明的参数。"),
            "modal",
            control(60),
            action(Operation.OPEN_CAPABILITY, "config.capability"),
            action(Operation.TYPE_CAPABILITY, "config.option.value"),
            action(Operation.APPLY_CAPABILITY, "control.68"));
        add(
            s,
            projectorOr("native.lesson.channels.choice", "更换目标"),
            projectorOr("native.lesson.channels.choice_help", "更换目标时也能打开信道。材质只匹配一个信道时直接显示选项，匹配不唯一时从列表选择。"),
            "modal",
            action(Operation.CLOSE_PANEL, "modal.close"),
            action(Operation.SELECT_CELL, "viewport"),
            action(Operation.CLOSE_SOURCE, "properties.source"),
            action(Operation.OPEN_TARGET, "properties.target"),
            control(95),
            action(Operation.SELECT_CANDIDATE, "config.candidate.row.0"));
        add(
            s,
            projectorOr("native.lesson.iso.hatch", "调整仓室"),
            projectorOr("native.lesson.iso.hatch_help", "在实体结构的仓室预设里点「自定义应用」，选仓室后点兼容外壳。沿亮线拖动定向，拖回起点取消。"),
            "modal",
            action(Operation.CLOSE_PANEL, "modal.close"),
            control(94),
            control(1711));
        add(
            s,
            projectorOr("native.lesson.channels.back", "返回工作区"),
            projectorOr("native.lesson.channels.back_help", "关闭窗口后保留已应用的设置。返回工作区，先核对材料再确认施工。"),
            "inspector",
            action(Operation.CLOSE_PANEL, "modal.close"),
            action(Operation.CLOSE_TARGET, "properties.target"),
            action(Operation.OPEN_SOURCE, "properties.source"),
            control(165));
        add(
            s,
            projectorOr("native.lesson.channels.scope", "核对线圈范围"),
            projectorOr("native.lesson.channels.scope_help", "切换高炉线圈等级前查看描边和隐藏格数。背包数量只算主背包。标为参考时请先核对范围。"),
            "viewport",
            action(Operation.WORLD_MODE, "viewport"));
    }

    private static void cut(List<Step> s) {
        add(
            s,
            "电力高炉教学列表",
            "共用工作台剪切列表和原样渲染引擎；两行来自同一份电力高炉采集规划，仅在教学内存中。",
            "cut.list",
            action(Operation.HOVER, "cut.list"));
        add(
            s,
            "切换条目预览",
            "点击另一行，左侧立即显示该条目的原样预览；切换条目重置预览相机。",
            "cut.preview",
            action(Operation.CUT_LIST_CLICK, "cut.row.tutorial-cut-b"));
        add(
            s,
            "旋转预览相机",
            "在预览中按住左键拖动旋转；滚轮缩放也只影响此预览，不移动世界目标。",
            "cut.preview",
            action(Operation.CUT_LIST_ORBIT, "cut.preview"));
        add(
            s,
            "同步列表入口",
            "真实窗口会请求服务器目录；本段只刷新教学内存，不发送请求。放置与撤回留在世界操作课程。",
            "cut.sync",
            action(Operation.CUT_LIST_CLICK, "cut.sync"));
        add(
            s,
            "返回原列表",
            "点击完成回到原工作台；真实选择、滚动与预览相机保留。教学预览显示规划，不证明机器已经成型。",
            "cut.browser",
            action(Operation.HOVER, "cut.list"));
    }

    /** Only selection gestures mutate the isolated furnace. Camera and placement advice stays explanatory. */
    private static void iso(List<Step> s) {
        String cameraKey = HologramClient.lessonIsoKey();
        add(
            s,
            projectorOr("native.lesson.iso.enter", "进入等距视角"),
            cameraKey == null ? projectorOr("native.lesson.iso.enter_unbound", "在按键设置中绑定投影仪的等距视角键，用同一键进入和返回。")
                : projectorOr("native.lesson.iso.enter_help", "手持投影仪，按 %s 进入等距视角，再按同一键返回。本课只演示高炉，不改动世界。")
                    .replace("%s", cameraKey),
            "viewport",
            action(Operation.WORLD_MODE, "viewport"));
        add(
            s,
            projectorOr("native.lesson.iso.move", "移动镜头"),
            projectorOr("native.lesson.iso.move_help", "中键拖动平移，右键拖动旋转，滚轮缩放。F 聚焦目标，Home 恢复等距，End 切到俯视。"),
            "viewport",
            action(Operation.WORLD_MODE, "viewport"));
        add(
            s,
            projectorOr("native.lesson.iso.plane", "固定工作面"),
            projectorOr("native.lesson.iso.plane_help", "指向目标按 G 定高。Alt+滚轮调层，也可在定高按钮上滚动。再按 G 解除定高。"),
            "viewport",
            action(Operation.WORLD_MODE, "viewport"));
        add(
            s,
            projectorOr("native.lesson.iso.panel", "使用悬浮面板"),
            projectorOr("native.lesson.iso.panel_help", "拖标题移位，点箭头收起，点小条展开。小屏默认收起，锁定、核料和返回键仍在顶部；点面板不会选中后面的方块。"),
            "viewport",
            action(Operation.WORLD_MODE, "viewport"));
        add(
            s,
            projectorOr("native.lesson.iso.first", "框选第一角"),
            projectorOr("native.lesson.iso.first_help", "进入区域框选后，用 Ctrl+左键点第一角。这里演示选中高炉的一角。"),
            "viewport",
            action(Operation.FIRST_CORNER, "world.corner.first"));
        add(
            s,
            projectorOr("native.lesson.iso.second", "框选第二角"),
            projectorOr("native.lesson.iso.second_help", "用 Ctrl+右键点对角。两端都包含在选区内。需要修正时，再用 Ctrl+右键选一次。"),
            "viewport",
            action(Operation.SECOND_CORNER, "world.corner.second"));
        add(
            s,
            projectorOr("native.lesson.iso.submit", "导入选区"),
            projectorOr("native.lesson.iso.submit_help", "松开 Ctrl，再按 Shift+左键导入，也可点面板上的导入选区。教学结果只留在本课中。"),
            "viewport",
            action(Operation.BOX_SUBMIT, "viewport"));
        add(
            s,
            projectorOr("native.lesson.iso.lock", "锁定蓝图投影"),
            projectorOr("native.lesson.iso.lock_help", "Ctrl+左键锁定，再按一次核对材料。顶部显示投影在世界 X、Y、Z 三轴上的尺寸、跨过的区块和落点。"),
            "viewport",
            action(Operation.WORLD_MODE, "viewport"));
        add(
            s,
            projectorOr("native.lesson.iso.hatch", "调整仓室"),
            projectorOr("native.lesson.iso.hatch_help", "在实体结构的仓室预设里点「自定义应用」，选仓室后点兼容外壳。沿亮线拖动定向，拖回起点取消。"),
            "viewport",
            action(Operation.WORLD_MODE, "viewport"));
        add(
            s,
            projectorOr("native.lesson.iso.adjust", "拖动投影"),
            projectorOr("native.lesson.iso.adjust_help", "锁定后点「调整」。拖彩色轴移动，拖金环旋转。选中投影，可将中心对准区块中心或四个区块的交点。"),
            "viewport",
            action(Operation.WORLD_MODE, "viewport"));
        add(
            s,
            projectorOr("native.lesson.iso.copy", "复制与撤销"),
            projectorOr(
                "native.lesson.iso.copy_help",
                "可复制的本地蓝图用 Ctrl+C、Ctrl+V，左键定位，Esc 取消。Ctrl+Z 撤销，Ctrl+Y 重做。完成后逐份核对。"),
            "viewport",
            action(Operation.WORLD_MODE, "viewport"));
        add(
            s,
            projectorOr("native.lesson.iso.batch", "批量调整仓室"),
            projectorOr("native.lesson.iso.batch_help", "多选后点仓室检查型号和朝向。全部兼容时点 ✓ 应用。若有冲突，选区会保留。"),
            "viewport",
            action(Operation.WORLD_MODE, "viewport"));
        add(
            s,
            projectorOr("native.lesson.iso.group", "编组与吸附"),
            projectorOr(
                "native.lesson.iso.group_help",
                "Shift+点击多选，Ctrl+G 编组，Ctrl+Shift+G 解组。顶部量整组外框。步长可选 1、10、16 格、选区长度或长度加 2 格。"),
            "viewport",
            action(Operation.WORLD_MODE, "viewport"));
        add(
            s,
            projectorOr("native.lesson.iso.structure", "在投影上改结构"),
            projectorOr("native.lesson.iso.structure_help", "锁定单台控制器的投影，点「结构编辑」，再点外壳选仓室。拖动定向，点应用更新投影，再核对材料。"),
            "viewport",
            action(Operation.WORLD_MODE, "viewport"));
        add(
            s,
            projectorOr("native.lesson.iso.repeat", "再次放置"),
            projectorOr("native.lesson.iso.repeat_help", "每建完一份，看顶部下一份的编号和新坐标，再核对材料。最后一份建完后投影收起；点「再次放置」可重新选址。"),
            "viewport",
            action(Operation.WORLD_MODE, "viewport"));
    }

    private static void world(List<Step> s, String topic) {
        boolean iso = topic.endsWith("iso"), cut = topic.startsWith("cut-");
        add(
            s,
            cut ? "剪切选择前提" : "区域框选前提",
            (cut ? "正常先 Shift + 右击打开模式选择器，选择剪切。" : "正常从区域框选入口或 Shift + 右击开始框选。")
                + (iso ? "使用相机切换键进入等距视角。" : "保持普通透视视角。")
                + "本课从该上下文演示电力高炉采集规划，仅改变教学内存，不证明机器已成型。",
            "viewport",
            action(Operation.WORLD_MODE, "viewport"));
        add(
            s,
            "第一角",
            iso ? "Ctrl + 左键设置第一角，角点按世界格记录。" : "左键设置来源第一角。",
            "viewport",
            action(Operation.FIRST_CORNER, "world.corner.first"));
        add(
            s,
            "第二角",
            iso ? "Ctrl + 右键设置第二角；提交前先松 Ctrl。" : "右键设置第二角，两角围成包含边界的体积。",
            "viewport",
            action(Operation.SECOND_CORNER, "world.corner.second"));
        add(
            s,
            "重选第二角",
            (iso ? "再次 Ctrl + 右键" : "重新瞄准后右键") + "调整第二角，扩大选区；两角按整数格包含边界，始终保留完整高炉规划。世界选区没有编辑器的 XZ 拖动手柄。",
            "viewport",
            action(Operation.WORLD_ADJUST_CORNER, "world.corner.adjusted"));
        if (!cut) {
            add(
                s,
                "提交框选",
                (iso ? "松开 Ctrl 后 Shift + 左键提交。" : "Shift + 右键提交。") + "读取框内电力高炉采集格，验证非空；完整选区包含空气，结果仅保留于教学内存。",
                "viewport",
                action(Operation.BOX_SUBMIT, "viewport"));
            return;
        }
        add(
            s,
            "提交来源并查看命名",
            (iso ? "松开 Ctrl 后 Shift + 左键" : "Shift + 右键") + "打开命名与剪切确认。此时原格仍在，尚未入库；下步明确点击保存才剪切。",
            "cut.lesson.source",
            action(Operation.CUT_SOURCE_REVIEW, "viewport"));
        add(
            s,
            "明确保存教学剪切",
            "核对范围与名称，点击保存才将完整选区移到教学暂存，空气也保留在体积中；真实世界与真实目录不变。正常剪切成功后可从剪切列表取出条目。",
            "viewport",
            action(Operation.CUT_STORE, "cut.lesson.source.save"));
        add(
            s,
            "打开已保存剪切列表",
            "正常剪切完成后，Shift + 右击打开列表。这里显示刚才保存的同一条教学暂存，尚未取出或消费。",
            "cut.browser",
            action(Operation.CUT_OPEN_STORAGE, "viewport"));
        add(
            s,
            "取出并锁定",
            "正常操作从剪切列表点击放置所选。" + (iso ? "按住 Ctrl 定位，Ctrl + 左键锁定；松开 Ctrl 操作镜头。" : "移动视角定位，右键锁定。") + "锁定不会消费条目。",
            "viewport",
            action(Operation.CUT_TAKE, "cut.place"),
            action(Operation.CUT_LOCK, "viewport"));
        add(
            s,
            "再次操作打开确认",
            (iso ? "再次 Ctrl + 左键" : "再次右键") + "打开独立放置确认。核对坐标后点击取消，保留同一条未消费暂存；Esc 在真实操作中会退出剪切模式。",
            "viewport",
            action(Operation.CUT_PLACE_REVIEW, "viewport"),
            action(Operation.CUT_CANCEL, "cut.lesson.placement.cancel"));
        add(
            s,
            "重新打开同一条目",
            "取消放置保留原条目；再次打开剪切列表，从同一行的放置所选继续。",
            "cut.browser",
            action(Operation.CUT_OPEN_STORAGE, "viewport"));
        add(
            s,
            "重新取出与核对",
            "取消后从列表重新取出同一条目，定位并锁定，再次操作打开放置确认；原始设备数据保持不变。",
            "cut.lesson.placement",
            action(Operation.CUT_TAKE, "cut.place"),
            action(Operation.CUT_LOCK, "viewport"),
            action(Operation.CUT_PLACE_REVIEW, "viewport"));
        add(
            s,
            "明确确认后消费",
            "点击独立确认按钮，核对移动后的完整数据才消费教学暂存。真实剪切目录要在服务器成功回执后消费；本课只改变教学内存。",
            "viewport",
            action(Operation.CUT_PLACE, "cut.lesson.placement.confirm"));
    }
}
