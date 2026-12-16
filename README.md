<p align="center">
  <img alt="MIAO Blueprint" src="README/GTMB.png" width="320">
</p>

<h1 align="center">GT-Miao-Blueprint</h1>
<p align="center"><strong>猫猫蓝图 · GTNH 结构预览、蓝图编辑与材料施工</strong><br><strong>Miao Blueprint · Preview, edit and build with your materials</strong></p>

<p align="center">
  <a href="LICENSE"><img alt="Code license AGPL-3.0" src="https://img.shields.io/badge/License-AGPL--3.0-blue.svg"></a>
  <img alt="Minecraft 1.7.10" src="https://img.shields.io/badge/Minecraft-1.7.10-blue.svg">
  <img alt="Forge 10.13.4.1614" src="https://img.shields.io/badge/Forge-10.13.4.1614-blue.svg">
  <img alt="GTMB latest release" src="https://img.shields.io/github/v/release/MIAOKATZE/GT-Miao-Blueprint?label=GTMB&amp;color=green">
  <a href="https://github.com/GTNewHorizons/GT-New-Horizons-Modpack"><img alt="GTNH 2.9.0-2.9.3" src="https://img.shields.io/badge/GTNH-2.9.0--2.9.3-orange.svg"></a>
  <a href="https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases"><img alt="Releases" src="https://img.shields.io/badge/Downloads-Releases-green.svg"></a>
</p>

| 前置 / Requirement | 版本 / Version |
| --- | --- |
| GTNH | 2.9.0–2.9.3（主测 2.9.3；2.9.0–2.9.2 经静态兼容核对） / 2.9.0–2.9.3 (tested on 2.9.3; 2.9.0–2.9.2 statically verified) |
| [MIAOKATZE Core](https://github.com/MIAOKATZE/MIAOKATZE-Core) | 最低 1.0.4，随附推荐 1.0.7 / Minimum 1.0.4, bundled recommended 1.0.7 |

**安装与第一步：** 在 [Releases](https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases) 下载普通运行包 `gtmb-v*.jar` 与 `miaokatzecore-v1.0.7.jar`（勿装 `-dev.jar` / `-sources.jar`），**客户端与服务端均须放入 `mods/`**；进服后用 1 个 StructureLib 全息投影仪无序合成**猫猫蓝图全息投影仪**，手持右键即可打开工作台。

*Download the ordinary runtime JARs `gtmb-v*.jar` and `miaokatzecore-v1.0.7.jar` (not `-dev.jar` or `-sources.jar`) and install both on **client and server**. Craft one StructureLib Hologram Projector into a **Neko Blueprint Hologram Projector**, then right-click to open the workspace.*

<p align="center">
  <a href="https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases">下载 / Download</a> ·
  <a href="https://miaokatze.com/wiki?mod=gtmb">使用指南 / Guide</a> ·
  <a href="https://miaokatze.com/blueprints">蓝图站 / Blueprint Library</a> ·
  <a href="https://miaokatze.com/">主页 / Homepage</a>
</p>

从一台多方块机器到整片工厂，**先看清结构，再编辑蓝图，最后用自己的材料施工。** 猫猫蓝图把结构投影、区域导入、三维编辑、精确材料核对与剪切搬家放进同一把投影仪：既可以设计下一条产线，也可以把已经建好的机器排队搬走。

*Preview a multiblock or a factory, edit its blueprint, then build with your own materials—or move existing builds with a persistent Cut queue.*

## 三档投影仪模式 / Three projector modes

手持**猫猫蓝图全息投影仪**，**按住 Shift 连续右键切换，松开 Shift 进入所选模式，Esc 取消选择**。

*Hold the **Neko Blueprint Hologram Projector**, press and hold Shift while right-clicking to cycle modes, release Shift to enter the selected mode, or press Esc to cancel.*

背包里悬停**猫猫蓝图全息投影仪**或**猫猫装饰抵用券**时，按 **[Alt+V]** 轮换常规、详细和简略提示。投影仪显示蓝图站地址，详细档附可扫码的二维码；抵用券的管理说明也在详细档。这是物品悬停操作，与世界中的框选快捷键分开。固定注解按内容调整高度；仅 AE 注解显示“AE 全部详情”，仅资源阻塞注解显示“处理阻塞”。

*While hovering over the **Neko Blueprint Hologram Projector** or **Miao Decoration Voucher** in your inventory, press **[Alt+V]** to cycle Normal, Detailed, and Brief tooltips (separate from world selection hotkeys). Detailed view shows the blueprint site QR code on the projector and admin notes on the voucher.*

区域蓝图按机器自己的存档记录库存。GT 机器保留大堆叠的实际数量，IC2 反应堆按槽位记录元件；连在主机上的反应仓不重复计料。原版物品展示框属于实体：区域导入会记录原选区内最多 1024 个展示框的相对位置、朝向、旋转、展示物注册名与损伤值，作为来源清单保存，不复制实体、展示物或其内部 NBT。

*Region blueprints record machine inventories from native data (preserving large GT stacks and IC2 reactor slots without double-counting attached chambers). Up to 1,024 vanilla Item Frames are recorded as a reference list (position, facing, rotation, item ID/damage) without copying entities or inner NBT.*

抽取 ME 材料时优先查饰品栏，再查背包，跳过未配对、没电、无提取权限或不在范围内的无线终端。社区终端通过 AE 的无线终端注册接口识别。AE 缺料订单由 AE 原生服务计算并分配 CPU；已接受的订单固定使用原网络，产物回网还需要存入权限。

*ME material extraction checks Baubles first, then inventory, skipping unlinked, unpowered, unauthorized, or out-of-range wireless terminals. AE crafting orders use native AE CPU allocation on the original network and require deposit permission to return outputs.*

| 模式 / Mode | 用途 / Purpose |
| --- | --- |
| **蓝图 / Blueprint** | 采集、编辑和保存结构，预览后按材料施工。 / Capture, edit and save structures, then preview and build with your materials. |
| **剪切 / Cut** | 框选并暂存现有设备（确认即从世界移除），再搬运、放置或原位撤销。 / Select and queue existing builds (immediately removed on confirm) to move, place, or undo in place. |
| **拆除 / Demolition** | 框选后核对坐标范围、选择背包或 AE，确认后自上而下按原生掉落规则拆除。所选位置容量不足时，余量才掉到脚下。 / Confirm coordinates and recovery target (inventory or AE) to dismantle top-down with native drops; overflow drops at your feet. |

<p align="center"><img src="README/projector-modes.png" alt="投影仪三档模式：蓝图、剪切、拆除 / Blueprint, Cut and Demolition modes" width="942"></p>

<p align="center">
  <a href="README/screenshots/projector-preview.png"><img src="README/screenshots/projector-preview.png" alt="世界中的半透明结构投影 / Translucent structure projection in the world" width="620"></a><br>
  <strong>把结构直接投到现场：外壳、仓室、控制器与内部空间一眼看清。</strong><br>
  <em>See the structure in place before committing your materials.</em>
</p>

<p align="center">
  <a href="#preview">结构投影 / Projector</a> ·
  <a href="#regions">区域大图 / Regions</a> ·
  <a href="#editing">蓝图编辑 / Editor</a> ·
  <a href="#materials">材料与补料 / Materials</a> ·
  <a href="#cut">剪切搬家 / Cut</a> ·
  <a href="#install">安装与上手 / Install</a>
</p>

## 想完成什么？ / Choose your workflow

| 你的目标 / Your goal | 从这里开始 / Start here |
| --- | --- |
| **建一台机器 / Build a multiblock** | [从库存选择控制器，或右击已放好的控制器](#preview)，查看结构并核对材料。 / Select a controller from storage or right-click one in the world, then review the structure and materials. |
| **规划整片工厂 / Plan a factory** | [框选区域并识别成员结构](#regions)，在三维预览中编辑方块与结构参数。 / Capture a region, recognize its structures and edit the plan. |
| **保存自己的设计 / Save a design** | [进入蓝图工作区](#editing)，用属性侧栏调整结构，在蓝图设置中处理，再到蓝图库命名保存。 / Edit with the Properties sidebar, process in Blueprint Settings, then save in the library. |
| **搬走已经建好的东西 / Move a build** | [切换剪切模式](#cut)，连续暂存多份结构，分别预览、转向与粘贴。 / Queue cuts, preview each entry and place it elsewhere. |
| **准备施工物资 / Prepare supplies** | [查看精确材料与 NBT 需求](#materials)，按需提交 ME 补料订单或使用猫猫装饰抵用券。 / Inspect exact costs, request AE crafting or select a Miao Decoration Voucher. |
| **交流与复用设计 / Share and reuse** | [打开蓝图站](#sharing)浏览、下载与分享，或转交同名 JSON + PNG 文件对。 / Browse the blueprint site or share a JSON + PNG pair. |

<a id="preview"></a>

## 01 · 从控制器开始，看清后再施工 / Preview & inspect

**在空地建第一台机器。** 手持投影仪打开「结构」栏，点中央的「选择结构」。搜索机器名称，选中后点「载入投影」。列表里的件数是物品栏、已启用的背包容器和已连接 ME 网络中合计能取出的控制器数量。瞄准空地，调好朝向，右击锁定位置，再右击查看整机用料。确认施工时才动用材料。

*To build on an empty site, open the projector’s **Structure** tab and click **Choose structure**. Search for the machine, select it and click **Load preview**. The count includes controllers you can take from your inventory, enabled bags and connected ME network. Aim and align the preview, right-click to lock its position, then right-click again to review the materials. Confirm to start building.*

手持投影仪右击控制器即可打开结构预览。旋转模型或切换楼层，选中方块后调整外壳、仓室和朝向。建造前在材料页核对用量。刚载入世界时，保持工作台打开。控制器确认范围后，模型会自动显示实际扇区和已装仓室。

在右侧「结构配置 → 来源与信道」的「范围」下面选择「建造」「替换」或「拆除」。未成型时选「建造」，可以在模型上选中外壳，打开该格候选并选择原结构允许的方块或仓室。

**替换已装部件**时，右击已成型的控制器，选「替换」。模型会按控制器登记的型号和朝向显示现有仓室。点中模型上的外壳，选择要换上的部件。整组换材料可从「结构等级／信道」选择机器声明的档位。在材料页核对新料、旧料和格数，再确认替换。标准电力高炉换档需要 16 个新线圈。若线圈墙与邻炉共用，先分开再换。

**拆除整机**时，点「拆除」直接打开清单，核对机器名称、控制器坐标和机身格数，选回收位置后确认。控制器最后拆。共用部件也会拆掉，相邻机器可能失去成型。按住 Shift 右击可中途停止。拆完、停止或受阻时统一送出实际掉落。等聊天显示「拆除完成」再离开，物品此时已经交付。若有方块拆不动，聊天会给出坐标。已成型机器的预览只在工作台中显示。若机器尚未提供完整的原生结构范围，工作台会显示原因。

**改变机器尺寸与多模块结构**时，在「替换 → 结构等级／信道」选择新值。例如，把已成型的矿物加工集成中心从六扇区改为五扇区，或把蒸馏塔从四层改为三层；像**大型强子对撞机**这类多模块结构也支持 1–4 档模块完整投影与拆除，保留束流仓口并跳过未选模块空位。工作台先显示目标整机，可筛选将拆下、新增或换掉的格子。点一格查看原件与目标，需要保留现场值时选「继承现场」。核对材料后确认，施工会保留未改的仓室、朝向和库存。新增位置被挡住时，按提示坐标腾出空间再试。

GTNL 0.2.7-rc2.1 蒸汽树场的青铜加固木位置可按原机声明手动选用大型蒸汽输入舱、无线蒸汽输入舱或普通蒸汽输入舱，也能识别兼容的蒸汽输入、输出总线。手动选择不会自动补齐这些专用舱；机器是否成型仍以原控制器的结构和仓数检查为准。

*Right-click a controller and open **Structure configuration → Source and channels**. Below the scope, choose **Build** for an incomplete machine, or **Replace** or **Demolish** for a formed machine. Click a casing in the model to choose a block or hatch supported at that position. To replace a material tier, open the structure channels. Review the cost and recovered materials before confirming. If demolition stops at a block, its coordinates appear in chat. When you first load a world, leave the workbench open while the controller checks its structure. The model appears with the confirmed sectors and installed hatches.*

*Choose **Demolish** to open the checklist. Check the controller coordinates and body count, choose a recovery destination and confirm. Shared parts are included and adjacent machines may lose formation. The controller comes out last. Shift-right-click to stop early. Drops are sent together when work finishes or stops. Wait for the completion message before leaving. It confirms delivery. The workbench shows a reason if the controller cannot identify its complete structure.*

*To resize a formed machine or configure multi-module structures, choose **Replace** and edit its structure channels. You can change the sector count on the Mineral Processing Integration Center, the height of a distillation tower, or 1–4 module tiers on the Large Hadron Collider (preserving beam ports and skipping unselected module slots). Inspect the full target or filter the parts being removed, added or changed. Select a cell to see its old and new parts. Review the materials and confirm. Hatches that stay in place keep their facing and contents. If a new position is occupied, clear the indicated coordinates and preview again. On GTNL 0.2.7-rc2.1 Steam Tree Farms, bronze reinforced wood slots allow manual selection of compatible steam hatches/buses; final formation still follows the controller's own structure checks.*

<p align="center">
  <a href="README/screenshots/20261025/projection-workspace.png"><img src="README/screenshots/20261025/projection-workspace.png" alt="固定控制器的投影工作区与属性工具栏 / Controller-anchored Projection workspace and property tools" width="800"></a><br>
  <strong>在工作台中查看完整结构、调整仓室并核对施工目标。</strong><br>
  <em>Inspect the controller structure and adjust its targets before construction.</em>
</p>

**操作要点：**选中模型后用「属性」侧栏修改规划；可通过选区限定施工范围，确认前核对界面显示的范围。手持投影仪空闲时，屏幕顶部 HUD 也会列出当前可执行操作，包括打开工作台、框选区域，以及可用时快速放置上次蓝图或查看剪切暂存。

*Use the Properties sidebar for planning changes. Check the displayed construction scope; the idle top HUD shows available actions and shortcuts.*

<a id="regions"></a>

## 02 · 从一台机器到整片区域 / Capture regions

使用「框选区域」把世界中的一片建设区域导入工作台，**识别其中的成员结构，再在同一张蓝图内查看与编辑**。机器之间的布局、建筑外壳与公共空间可以放在一起规划；识别结果和待处理问题也会在预览中给出提示。

*Capture a world region, recognize its member structures and work on the surrounding layout in one blueprint.*

<table>
  <tr>
    <td width="50%"><a href="README/screenshots/20261025/isometric-selection.png"><img src="README/screenshots/20261025/isometric-selection.png" alt="等距视角中的建筑选区 / Building selection in isometric view" width="400"></a></td>
    <td width="50%"><a href="README/screenshots/20261025/polygon-selection.png"><img src="README/screenshots/20261025/polygon-selection.png" alt="自由多边形与法向厚度框选 / Free polygon and extrusion-depth selection" width="400"></a></td>
  </tr>
  <tr>
    <td align="center"><strong>等距框选：从整体检查建筑与区域边界。</strong><br><em>Inspect the building and selection boundaries together.</em></td>
    <td align="center"><strong>多边形框选：沿轮廓选取，再确定厚度。</strong><br><em>Select an outline, then set its extrusion depth.</em></td>
  </tr>
  <tr>
    <td><a href="README/screenshots/20261025/selection-guidance.png"><img src="README/screenshots/20261025/selection-guidance.png" alt="紫色角点与框选操作提示 / Purple corners and contextual selection hints" width="400"></a></td>
    <td><a href="README/screenshots/20261025/xray-slicing.png"><img src="README/screenshots/20261025/xray-slicing.png" alt="X光高度切片与隐藏上方 / X-ray height slicing with upper layers hidden" width="400"></a></td>
  </tr>
  <tr>
    <td align="center"><strong>角点提示：辨认当前编辑框与可用操作。</strong><br><em>Identify editable corners and available actions.</em></td>
    <td align="center"><strong>透视切层：检查遮挡之下的内部空间。</strong><br><em>Slice through upper layers to inspect the interior.</em></td>
  </tr>
</table>

大图的导入、快照准备与传输按阶段显示状态：总量已知时显示实际进度与百分比，未知时显示动态等待与耗时。**关闭工作台后长任务仍可继续**，再次打开恢复原业务页面、选区与视角。稳定几何上的局部编辑会保留未改动的 16³ 预览分区；几何增删与专门审核在需要时完整刷新。

读取、区域采集与编辑的上限为 **999,999 个实际记录格**；包围盒中的空白位置不计入上限。

*Progress follows the actual task stages. Long tasks can continue after closing the workspace; reopening restores the page, selection and view. Local edits retain unchanged preview regions where applicable.*

*Reading, region capture and editing are limited to **999,999 recorded cells**; empty positions inside the bounding box do not count toward the limit.*

保存准备会跟随实际快照与序列化工作更新进度；传输结束后仍须等待原生预览、JSON + PNG 配对文件和最终保存确认。

*Transfer completion is followed by preview validation, paired files and final save confirmation.*

<a id="editing"></a>

## 03 · 在蓝图库直接切换，在蓝图工作区调整与保存 / Blueprint editing & save

**库行直接切换当前蓝图并更新中央预览。** 有未保存修改时，在切换前只提示一次是否放弃；取消会保留当前草稿。外层工作区分为投影、蓝图与剪切。右侧「属性」用于编辑方块、结构参数与仓室，「蓝图设置」用于处理身份、坐标和资源，「蓝图库」用于文件管理与保存；三页共用中央画布。规划修改不会立刻改动世界。

*Select a blueprint directly in the library. Projection, Blueprint and Cut have separate entries; Properties, Blueprint Settings and Library share the central editing canvas.*

**本机蓝图打开速度（可选）**：如需更快地等待大型私有蓝图的完整重建，在这个游戏实例中新建 `config/gtmb/client-blueprint-performance.properties`，写入 `ordinaryOpenPreset=fast`，然后重启客户端。默认 `regular`（每次 5,120 工作单位 / 5 ms），`fast` 为 51,200 / 10 ms，完整打开时可能有更明显的短时掉帧。预算在工作单位之间检查，不保证单帧上限。只影响从本地私有蓝图库主动进入编辑、且确实需要从当前普通数据生成视图、未进入紧凑索引捷径的情况；原生紧凑视图、自动恢复、局部编辑及服务器不变。缺少或无效配置时使用默认值，Mod 不自动生成或改写此文件。

*Optional local opening speed: create `config/gtmb/client-blueprint-performance.properties` in this game instance, set `ordinaryOpenPreset=fast`, and restart the client. The default `regular` uses 5,120 work units / 5 ms per slice; `fast` uses 51,200 / 10 ms and may cause more noticeable short frame drops. These are cooperative budgets, not frame-time guarantees. This affects explicit Edit of a managed private blueprint only when it needs a cooperative view build from materialized data instead of the compact-index shortcut. Files with an already prepared compact view, automatic resume, local edits, and servers are unchanged. A missing or invalid file uses the default; the mod never writes it.*

<table>
  <tr>
    <td width="50%"><a href="README/screenshots/20261025/collapsible-tools.png"><img src="README/screenshots/20261025/collapsible-tools.png" alt="可收纳的蓝图处理侧栏与蓝图库 / Collapsible blueprint processing and library panels" width="400"></a></td>
    <td width="50%"><a href="README/screenshots/20261025/blueprint-workspace.png"><img src="README/screenshots/20261025/blueprint-workspace.png" alt="收起侧栏后的大型建筑蓝图工作区 / Large building in the Blueprint workspace with panels collapsed" width="400"></a></td>
  </tr>
  <tr>
    <td align="center"><strong>蓝图库：按条目选择，三维旋转与分层检查，再进入世界放置。</strong><br><em>Choose a design, inspect its layers, then place it.</em></td>
    <td align="center"><strong>蓝图工作区：收起侧栏，留出完整画布检查建筑。</strong><br><em>Collapse panels to inspect the design on a larger canvas.</em></td>
  </tr>
</table>

**结构参数也能继续调整。** 蓝图成员的主信号、等级、高度等子信道可重新设置，重新生成所选成员时保留其他成员及其编辑；请核对预览中的实际尺寸。旧蓝图归属不完整时先恢复可确认的范围，无法可靠确定时保留原图并提示重新导入。

蓝图编辑中默认 **G 显示或隐藏移动轴**；拖动彩色轴可实时单轴移动，拖动 XY、XZ、YZ 平面可同时移动两轴。底部指引按当前选择与操作更新，按 ^ 收起后会记住状态；F1 可查看与改绑编辑器快捷键。

与机器等级关联的线圈、分级外壳、框架和玻璃可单独选中；相关外壳显示紫色框及持续的「全选 T」提示，按 **T** 才扩选同一结构的相关外壳，已设置的仓室保持独立。

*Tier-related casings can be selected individually. Purple outlines and the T hint identify related cells in the same structure; press T to select them together while keeping configured hatches independent.*

*Adjust supported member signals and channels while retaining other members. Uncertain legacy boundaries require reimport; check the resulting dimensions. G toggles axis and plane handles; F1 opens editor key bindings.*

顶部「教程」提供分步操作与高亮引导，可跟着界面学习蓝图载入、编辑和放置。

*Open Tutorials from the top bar for step-by-step guidance with highlighted controls.*

<p align="center">
  <a href="README/screenshots/20261025/tutorial.png"><img src="README/screenshots/20261025/tutorial.png" alt="蓝图教程的载入步骤与导航 / Blueprint tutorial loading step and navigation" width="800"></a><br>
  <strong>跟随高亮提示，逐步熟悉工作台。</strong><br>
  <em>Follow highlighted controls to learn the workspace.</em>
</p>

### 让文字与图片成为蓝图的一部分 / Add text & picture art

在空白工作区或蓝图编辑中，从左侧工具栏选择文字或图片工具（默认 F7 / F8），用 **LittleTiles 小瓷砖**制作标牌、立体字与像素画。文字可调整字体、颜色、材料和三维形态；图片从 `.minecraft/MiaoBlueprintPicture` 读取，支持固定材料组合、滤镜与边缘背景抠除。文字和图片都能保存处理预设，并按同色实体体积合并瓷砖及完整方块。

*Create signs, 3D lettering and pixel art with LittleTiles. Choose text fonts and materials, or convert local pictures with fixed palettes, filters and background removal; reuse processing presets and merge solid geometry.*

<p align="center">
  <a href="README/screenshots/text-picture-showcase.png"><img src="README/screenshots/text-picture-showcase.png" alt="小瓷砖文字与图片在世界中的展示 / LittleTiles text and picture art in the world" width="640"></a><br>
  <strong>把标牌、文字和图片放进设计，让蓝图也能表达你的想法。</strong><br>
  <em>Bring lettering and picture art into your designs.</em>
</p>

<table>
  <tr>
    <td width="50%"><a href="README/screenshots/20261025/text-editor.png"><img src="README/screenshots/20261025/text-editor.png" alt="文字编辑浮窗：字形预览与形态参数 / Text editor window with glyph preview and shape controls" width="400"></a></td>
    <td width="50%"><a href="README/screenshots/20261025/picture-editor.png"><img src="README/screenshots/20261025/picture-editor.png" alt="图片编辑浮窗：材料像素预览与尺寸，底部保留空输入提示 / Picture editor window with palette preview, dimensions and a visible empty-input message" width="400"></a></td>
  </tr>
  <tr>
    <td align="center"><strong>文字：字体、颜色、厚度、竖排与居中弧形。</strong><br><em>Fonts, colors, thickness, upright columns and centered curves.</em></td>
    <td align="center"><strong>图片：比例、像素大小、厚度、滤镜与抠图。</strong><br><em>Aspect ratio, pixel size, thickness, filters and background removal.</em></td>
  </tr>
</table>

确认内容后，在已有蓝图中点击选位，再用 **R / Alt+R、方向键或共用的轴线与平面手柄**整体调整；空工作区会直接创建新蓝图。点击高亮「确认放置」后校验冲突，失败保留预览供移动重试。附加对象随蓝图保存，整体选中后可再次编辑；实际建造仍按材料体积核算。详见[文字操作](README/text-blueprints.md)与[图片操作](README/picture-blueprints.md)。

*Pick a position and move or rotate the whole attachment before confirming. Saved attachments remain editable; construction still charges their actual material volume. An empty workspace creates a new blueprint directly. See [Text blueprints](README/text-blueprints.md) and [Picture blueprints](README/picture-blueprints.md).*

### 私用还是分享，由你逐步确认 / Review for private use or sharing

在「蓝图设置」中按「倾向自用」或「倾向分享」核对身份、坐标、网络和资源等处理选项，完成后到「蓝图库」命名保存。倾向自用时可尽量保留原配置；与坐标或去标识选择冲突时，先解决冲突。保存成功后的引导说明处理、保存与属性编辑的入口，也支持不再显示。

自动提示词在私用和分享倾向下均默认轻度。木匠方块的来源所有者不会阻塞蓝图，新放置方块按原生规则归当前放置者，无需为此去标识；形状、饰面、染色与其他配置保留，施工仍需支付相应装饰材料。原版立式、壁挂告示牌按一个告示牌物品计料并保留文字。

*Automatic annotations default to Light for both private and shared designs. Copied Carpenter blocks belong to their installer without requiring deidentification; shape, skins and other settings remain intact and their materials are still charged. Vanilla standing and wall signs consume one sign and retain their text.*

保存时不保留木匠方块的原主人信息；旧版蓝图仍可读取，方块形态与饰面保持。

*Saved blueprints do not retain the original owner information for Carpenter blocks. Older blueprints remain readable with their shapes and skins intact.*

*Blueprint Settings handles processing and saving. Review identity, coordinate, network and resource choices for private use or sharing, resolve conflicts, then save.*

<a id="placement"></a>

## 04 · 把蓝图带回世界，锁定后再确认 / Position in the world

施工时，操作者和附近玩家都能看到整座结构从高处同步落位。剪切和拆除会在原位置蓄压，随后方块整批消散。替换时，先压掉旧件，再整批同步落入新件。16,384 格以内的施工可在点击确认后借用已就绪的预览提前起飞进场，触地与实际写入仍由服务端控制。

**动画出现 ≠ 工程完成：** 看到落位或进场动画开始，并不代表服务端已经完成扣料、落块或结算——若服务端因缺料、无权限或现场受阻而拒单或取消，本机进场动画会撤回且不改动世界。实际结果一律以服务端聊天或状态回执为准；即便施工全部完成，也不代表多方块机器已经成型。

如需关闭动画，在 `config/gtmb-animation.cfg` 的 `construction` 区把 `B:enabled` 改为 `false`，重启后生效。只改客户端会关闭自己看到和听到的效果。服主也可以在服务端关闭全服效果。

*You and nearby players see the whole build drop synchronously in one motion; cut and demolition crush in place and clear together; replacement crushes old blocks first, then drops new blocks synchronously. Jobs up to 16,384 changed blocks may borrow the ready preview for a reversible early approach right after clicking Confirm, while actual placement stays server-controlled.*

***Animation starting ≠ job completed:** Seeing the approach or drop animation start does not mean the server has accepted payment or finished placing blocks—if rejected or cancelled, the early approach withdraws without modifying the world. Always verify actual completion from the server chat/status receipt, and note that completed placement does not certify multiblock formation. Set `B:enabled=false` under `construction` in `config/gtmb-animation.cfg` and restart to disable the effects locally or across the server.*

从蓝图库点击「放置所选蓝图」，在真实环境中检查占地与高度。预览可贴合命中表面，也可悬空；**普通视角下右键立即固定当前位置，边框由绿色切为青色；等距视角改用左键**。调整位置与姿态后，普通视角再右键打开材料确认，等距视角用左键；Esc 取消。

蓝图库浏览使用独立的客户端显示数据。预览区域中的大图可先显示 PNG 或首批方块，再逐步补齐；现有页脚按阶段显示进度，依赖数据的操作在数据就绪后开放，小图不强制等待 PNG。点击「放置所选蓝图」后，先只按内容哈希查找玩家可信缓存和服务器蓝图库；命中时直接复用，不打包或上传整份蓝图。未命中时才打包，并在蓝图库界面底部显示上传与校验进度，完成后进入世界预览。移动、旋转与微调只更新本地预览，不上传蓝图或发起服务器校验，锁定后仍可旋转。服务器蓝图的显示副本按版本缓存在本次连接中；完整下载才取得原件。

*Browsing uses independent client display data. Large previews may first show a PNG or an initial batch of blocks and fill in progressively; the existing footer shows stage progress and data-dependent controls become available when ready, while small previews need not wait for a PNG. Place selected blueprint first probes the player's trusted cache and server library by content hash alone; a hit reuses the content without building or uploading the full bundle. Only a miss builds the bundle and shows upload and validation progress in the library footer before entering the world preview. Moving, turning and nudging update the local preview without upload or server validation; rotation also works while locked. Server-library previews are cached by revision for the current connection; a full download retrieves the original.*

*Place a selected blueprint into the world preview and align it with the site. In ordinary view, right-click to lock the position and right-click again to review materials; in isometric view, use the left mouse button for these actions.*

<p align="center">
  <a href="README/screenshots/20261025/isometric-placement.png"><img src="README/screenshots/20261025/isometric-placement.png" alt="等距视角中的世界蓝图放置预览 / Blueprint world placement preview in isometric view" width="800"></a><br>
  <strong>在世界里看位置、看朝向，确认后再投入材料。</strong><br>
  <em>Check position and orientation at the actual site.</em><br>
  图中保留早期 Ctrl 提示；当前等距视角用左键锁定与确认。<br>
  <em>The screenshot retains an earlier Ctrl hint; current isometric locking and confirmation use left-click.</em>
</p>

| 定位操作 / Placement | 用途 / Result |
| --- | --- |
| **Alt + 滚轮 / Alt + wheel** | 普通视角调整悬空距离 **0–64 格**，0 为脚下；Alt 强制悬空。等距视角相对直接命中方块沿视线偏移 **-64 至 +64 格**，正值朝向相机、负值进入后方。普通视角滚轮保留快捷栏切换，等距视角滚轮缩放镜头。 / In ordinary view, adjust floating distance. Isometric offsets follow the viewing ray from the directly hit block: positive toward the camera, negative behind it (-64 to +64). Plain wheel switches the hotbar in ordinary view and zooms the isometric camera. |
| **R · Ctrl + R · Alt + R** | 普通视角下分别绕 Y 轴、X 轴旋转，或打开旋转／镜像／朝向面板；等距视角中 R 保留为镜头控制。 / In ordinary view, rotate around Y or X, or open pose controls; in isometric view, R remains a camera control. |
| **锁定后方向键 / Arrows after locking** | 水平微调位置，Alt + 上下调高度；Shift + 右键解锁。 / Nudge horizontally, adjust height with Alt + up/down, or unlock with Shift + right-click. |

普通蓝图的**空气空位不参与现场校验、材料核算与施工，也不会清空现场方块**；实际检查与放置针对非空气目标。空位仍保留在结构声明中，可继续调整结构或手动指定方块。忠实剪切粘贴与拆除沿用各自规则。

已确认的施工可在大图范围内继续，走离预览锚点不会单独终止任务；须保持**原工具槽中的同一把投影仪、当前世界与维度**，区块、权限与放置事件仍会检查。停止、部分完成和全部成功分别显示，进度走完不代表机器已经成型。

*Ordinary blueprint placement preserves existing blocks in air gaps. Admitted jobs can continue beyond the preview anchor's range with the same projector in its original slot, world and dimension; site checks still apply. Completion status does not certify multiblock formation.*

<a id="materials"></a>

## 05 · 看清每一笔材料，再开工 / Review exact costs

锁定世界预览后，再次右键打开**材料确认窗口**，按窗口内的核算进度与**需求 / 已有 / 缺失**清单，核对放置位置、NBT 保留选项和当前库存，再确认施工。AE 缺料下单、刷新材料与**猫猫装饰抵用券**也在这个窗口操作；服务器按当前放置者核对真实材料、建筑权限与现场条件。

**权限与失败退款：** 付费施工会校验玩家的建筑权限与 Forge 方块放置/破坏事件。若施工在中途停止、被拒绝或部分失败，未落块的预付材料、流体、源质与能量会按原来源退回；无法立即退回时进入玩家持久回收暂存（若出现待核定的异常凭据，OP4 管理员可用 `/gtmb recovery <player>` 核查与处理）。

*After locking the world preview, right-click again to open the material confirmation dialog. Follow its calculation progress and review required, available and missing quantities, placement, retained NBT and current stock before confirming construction. AE ordering, stock refresh and **Miao Decoration Vouchers** use this dialog; the server checks actual materials, edit permissions, Forge block events and site conditions for the current placing player. If a paid job stops or fails partway, unplaced prepaid items, fluids, essentia and energy are refunded to source or queued in the player's persistent recovery queue (OP4 admins can inspect suspended journals with `/gtmb recovery <player>`).*

蓝图使用无损字典压缩，重复方块描述与 NBT 内容只保存一份，旧格式仍可读取。服务端为每位玩家缓存最多 **10 份、合计 100 MB** 的可信内容，并可直接复用服务器蓝图库中相同哈希的原件；压缩不改变材料、配置与归属信息，实际施工仍绑定当前放置者。

*Lossless dictionaries store repeated block descriptions and NBT once while retaining legacy-file support. Each player can cache up to 10 admitted blueprints totaling 100 MB; matching server-library originals can also be reused. Construction still binds the current placing player.*

施工前打开独立的 **MUI2 材料确认窗口**，逐项查看**需求 / 已有 / 缺失**。每行对应图标、精确物品／NBT 与单位，同名材料不会混成一项；创造模式也显示完整需求。材料整行左右留白一致，表头与各列对齐；没有可处理内容的按钮禁用，悬停可查看原因。

*Review exact required, available and missing quantities by item and NBT identity, including full demand in creative mode.*

<p align="center">
  <a href="README/screenshots/20261025/material-review.png"><img src="README/screenshots/20261025/material-review.png" alt="创造模式材料审核：需求、已有、缺失与装饰抵用标记 / Creative-mode material review with required, available and missing quantities and voucher eligibility" width="800"></a><br>
  <strong>材料需求与装饰抵用范围集中核对；图中为创造模式。</strong><br>
  <em>Review material requirements and voucher eligibility, shown in creative mode.</em>
</p>

**同一材料方案只需确认一次。** 报价或施工条件变化时仍须重新核对；打开清单、切换抵用券复用已核定的材料数据，主动「刷新材料」核对清单中的库存，实际施工前再检查现场与材料。普通按钮使用默认猫猫材质，需要处理的操作与确认才作强调；EU 只有不足时标红。

*Confirm the same material plan once; quote or construction-condition changes require another review. Refresh updates listed stock, and construction checks the site and materials again. EU turns red only when insufficient.*

### 库存与 AE 样板，保留配置也核对成本 / Inventory & pattern configuration

可完整解析材料成本的库存数据可选择「完全保留」，施工时匹配完整物品数据并扣除对应材料。可解析的 AE 编码样板保留配方，并将所需空白样板计入材料；样板输入总成等设备与配置材料分别列出。确实无法解析的信息会指出具体路径，移除后才能保存。

*Keep inventory data whose complete cost can be decoded, paying with matching item data. Supported encoded patterns retain their recipes and account for physical blank patterns; unreadable paths must be removed before saving.*

### 缺料时主动下单，等待时回到世界 / Request missing materials

先按 AE2 的方式把无线终端绑定到目标 ME 网络，随身携带并处于可访问范围；玩家需要合成、提取和存入产物的权限，网络也需要有对应样板和可用的合成 CPU。锁定投影后右键打开材料确认，等报价完成，再对缺料下单。**不用把投影仪绑到量子网络**：量子绑定窗口处理的是蓝图里的 GTSWN 类群，不是 AE 补料网络。自用蓝图可保留原绑定；需要重绑时，选择待绑定类群，再选择背包中对应的量子终端。没有待绑定类群，点「取消 / 返回」或按 Esc 即可；退出窗口不会撤销已提交的服务端操作。

ME 缺料可明确提交**独立的真实 AE 合成订单**；关闭窗口后继续，重新打开可查看总进度和结果。按实际产物交付确认完成，材料进入 ME 网络后，**刷新材料，再确认施工**。取消只取消本次订单；已接管未交付的产物在退出或运行时重置时进入玩家回收暂存。退出游戏结束活动订单。

*Bind a wireless terminal to your target ME network in the usual AE2 way and keep it in range with crafting, extraction, and deposit permissions. **Do not bind the projector to a quantum network**—the quantum binding dialog is only for GTSWN groups inside a blueprint, not AE crafting. Submit missing materials through an independent AE crafting request. Closing the window keeps it running; after delivery to ME storage, refresh and confirm construction. Leaving the game ends the active order, with received but undelivered outputs retained for recovery.*

### 建筑装饰可选猫猫装饰抵用券 / Optional Miao Decoration Voucher

无序合成 **2 个原生 StructureLib 全息投影仪 → 1 张猫猫装饰抵用券**。在材料确认中主动选用，主背包中的一张券可抵扣**本次施工**允许的建筑 Mod 材料；**GT、AE、工业部件、库存、流体与能量仍按实际需求支付**。有可抵扣方块时即可勾选查看方案，不要求其他材料或券已备齐；生存施工仍须主背包备券，只有成功放置抵扣材料后才消耗券。创造模式无需持券即可核对覆盖范围，施工不消耗券。

*Craft a **Miao Decoration Voucher** from two native StructureLib projectors and select it for one construction job. It covers eligible decoration only, is consumed when covered material is placed, and is not consumed in creative mode.*

服务器可在 `config/gtmb-decoration-voucher.cfg` 的 `decorationVoucher.enabled` 与 `allowedModIds` 调整启用状态和建筑 Mod，修改后重启生效。

*Server configuration controls availability and allowed decoration mod IDs; restart after changes.*

抵用券覆盖范围按当前服务端配置计算；列入范围不代表该次施工免支付。

*Voucher coverage follows the current server configuration; inclusion does not promise a payment-free build.*

<a id="cut"></a>

## 06 · 连续剪切，排队搬家 / Queue cuts & move builds

想移动已经建好的机器或建筑，切换到**剪切模式**。它使用当前存档中每位玩家独立的暂存队列（最多 **64** 条），通过原生快照携带方块、机器数据与库存，**与蓝图库、私用／分享处理独立**。先连续剪切需要搬走的内容，再逐项预览并决定放在哪里。

**操作前须知风险与权限：**
- 确认剪切会**立刻从世界移除**选区内的方块、机器与库存；若包含相邻多方块的共用外壳，相邻机器会失去成型。
- 剪切暂存**仅绑定当前存档与当前玩家**，不能导出为蓝图文件；删除存档或丢失玩家数据会永久丢失尚未粘贴的设备。
- 剪切、粘贴与撤销均会校验建筑权限（含领地/Forge 事件）与目标空间，且只有在成功粘贴或原位撤销后才消费该条目。

*Cut stores existing builds in a persistent queue (up to **64** entries per player and save), carrying native block, machine and inventory data separately from blueprint sharing.*

***Risks & permissions before cutting:** Confirming a cut **immediately removes** the selected blocks, machines and inventories from the world (shared casings with adjacent multiblocks will break their formation). Queued cuts are **bound to this player and save only** and cannot be exported as blueprints—deleting the save or player data permanently loses unpasted builds. Cutting, pasting and undoing all enforce edit permissions, Forge block events and target-space checks; only a successful paste or undo consumes an entry.*

**进入与暂存：**蓝图模式下 Shift + 右键打开模式切换器，按住 Shift 继续右键切换，松开 Shift 进入；非框选时 Ctrl + Shift + 右键直接打开剪切列表。选择「剪切」开始框选：普通视角用左、右键设置两角；等距视角用 Ctrl+左键固定点1、Ctrl+右键固定点2，并用 Shift + 左键确认。保存条目后可继续框选；Ctrl + Shift + 右键打开暂存列表。

*Hold Shift and right-click to cycle modes, then release Shift to enter. Outside selection, Ctrl+Shift+right-click opens stored cuts. In ordinary view, set the two cut corners with left- and right-click and confirm with Shift+right-click; in isometric view, Ctrl+left-click fixes corner 1, Ctrl+right-click fixes corner 2, and Shift+left-click submits the selection. Save a cut and continue selecting.*

<p align="center">
  <a href="README/screenshots/20261025/cut-workspace.png"><img src="README/screenshots/20261025/cut-workspace.png" alt="剪切暂存队列、尺寸与独立预览 / Cut queue with dimensions and independent preview" width="800"></a><br>
  <strong>连续剪切多份机器与建筑，暂存队列逐条预览，再旋转、镜像与定位粘贴。</strong><br>
  <em>Choose and preview each queued build before placing it.</em>
</p>

**放置与撤销：**在列表中选择条目，点「放置」进入带方块边框的半透明原生模型预览；Alt + A/D 切换条目。普通视角下可旋转、镜像与调整模型朝向，等距视角中的 R 用于镜头操作。普通视角右键锁定、再右键确认；等距视角改用左键。非框选时 Alt + 右键可撤销剪切。只有成功粘贴或撤销后才消费条目，**Esc 完整退出剪切模式，保留全部暂存**。

可选「确认且以后不提醒」：偏好按当前存档与玩家保存，与剪切命名独立，只跳过放置确认框。确认框展示位置与姿态，姿态须提前调整。

*Preview each entry before confirming. In ordinary view, rotate or mirror the model pose; in isometric view, R controls the camera. Use right-click to lock and confirm in ordinary view, or left-click in isometric view. Only a successful paste or undo consumes an entry; Esc exits Cut mode while retaining every entry. The optional player/save preference skips only the placement prompt.*

<a id="sharing"></a>

## 07 · 保存之后，让设计继续流转 / Save & share

到 [**蓝图站 · 浏览、下载与分享**](https://miaokatze.com/blueprints) 寻找机器与建筑设计，或分享自己的蓝图。游戏内蓝图库入口常态为**橙色**，选中有效的已保存蓝图时显示**渐变流彩**；保存成功后，引导会强调浏览与分享入口，聊天中也提供**青色可点击链接**。

*Browse, download and share on the blueprint site. The in-game entry is orange by default, becomes an animated gradient for a valid saved selection, and is linked from successful-save guidance and chat.*

| 分享方式 / Share through | 操作 / How |
| --- | --- |
| **蓝图站 / Blueprint site** | 在 [miaokatze.com/blueprints](https://miaokatze.com/blueprints) 浏览、下载或分享设计。 / Browse, download or share designs on the site. |
| **游戏内公库 / In-game server library** | 蓝图库「客户端／服务器」切换，完成上传与下载。 / Switch Client/Server for library transfers. |
| **直接转交文件 / Manual transfer** | 将**同名 JSON + PNG 双文件**一起放入对方游戏目录的 `MiaoBlueprints/`。单人档打开或刷新蓝图库也会发现联机保存的独立双文件，无须转交集合清单；保留原文件、作者和版本。 / Copy the same-basename JSON + PNG pair into the recipient's game-directory `MiaoBlueprints/`. |

专用服务器的 OP4 管理员可在蓝图库「设置」中维护权限组：按完整 UUID 登记成员，设置发布、下载和每成员发布配额。未登记玩家使用默认组，每人只属于一组；全服上传/下载总带宽仍共享。权限组不授予管理员权限，也不能删除或替换他人的上传。修改全部设置后等待服务器确认；其他管理员已更新时，先重新载入再编辑。

*Dedicated-server OP4 administrators can manage library groups, UUID membership, publishing/downloading permissions and per-member publication quotas in Settings. Unassigned players use the default group. Global transfer bandwidth remains shared; groups do not grant operator or other uploaders' ownership rights. Wait for the server acknowledgement after saving; reload before editing when another administrator has changed the settings.*

独立蓝图现在以 **蓝图名＋完整内容哈希** 命名，JSON 与 PNG 使用同一个文件名主体。蓝图库中的「升级旧蓝图」会一键重新无损压缩、校准配对文件名，并保留最近蓝图与上传关联；旧文件仍可读取。缺图、配对不明确或写入失败的条目会保留原件并报告原因。服务器公库升级由管理员执行。

*Individual blueprints use their name plus the full content hash, with matching JSON/PNG basenames. Upgrade old blueprints recompresses and renames existing pairs while retaining recent and upload associations. Unreadable or ambiguous pairs remain intact and are reported; server-library upgrades require an administrator.*

普通保存或覆盖保存会重新采集当前蓝图，并生成与 JSON 内容绑定的 PNG 预览。配对校验或写入失败时，原有 JSON 与 PNG 一并保留。旧本地文件读取不会静默升级；上传旧蓝图至蓝图站前请重新保存。站点三个预览位的任一位置都可使用同名配对 PNG，文字与图片附加展示规则不变。

*Every normal save or overwrite recaptures the current blueprint and creates a PNG preview bound to its JSON content. If pair validation or writing fails, both existing files are kept. Reading an older local file does not silently upgrade it; resave it before uploading to the site. Any of the site's three preview slots can use a same-basename paired PNG; text and picture attachment display rules remain unchanged.*

剪切暂存归当前存档与玩家，不参与蓝图分享。保存后的配置、资源与网络选择请按实际用途核对；完整处理规则见 [使用指南](https://miaokatze.com/wiki?mod=gtmb)。

*Stored cuts remain separate from sharing. Review configuration, resource and network choices for the intended use.*

<a id="install"></a>

## 安装、获取与快速上手 / Install & start

| 项目 / Requirement | 版本或说明 / Version or notes |
| --- | --- |
| **目标整包 / Target pack** | **GTNH 2.9.0–2.9.3**（主测 **2.9.3**；2.9.0–2.9.2 经静态兼容核对）；版本见[最新发布版 / Latest release](https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases/latest) |
| **游戏与加载器 / Game & loader** | Minecraft **1.7.10** · Forge **10.13.4.1614** |
| **安装位置 / Install on** | **客户端与服务端均需安装 / Both client and server** |
| **必需依赖 / Required mods** | 最低 **MIAOKATZE Core 1.0.4**（随附推荐 **1.0.7**）；另需目标整包自带的 GregTech、StructureLib、Applied Energistics 2、GTNHLib、ModularUI 与 ModularUI2（如 2.9.3 自带 `2.3.99-1.7.10`）。 / Minimum **MIAOKATZE Core 1.0.4** (bundled recommended **1.0.7**), plus pack-included GregTech, StructureLib, Applied Energistics 2, GTNHLib, ModularUI and ModularUI2 (e.g. `2.3.99-1.7.10` in 2.9.3). |
| **可选模组 / Optional mod** | **GTIT**；兼容版本可提供猫猫机兑换。 / Compatible versions add the vending-machine exchange. |
| **下载与选包 / Download** | 在 [GitHub Releases](https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases) 下载普通运行包 `gtmb-v<版本>.jar` 与 `miaokatzecore-v1.0.7.jar`（切勿安装 `-dev.jar` 或 `-sources.jar`）。 / Download the ordinary runtime JARs `gtmb-v<version>.jar` and `miaokatzecore-v1.0.7.jar` (never `-dev.jar` or `-sources.jar`). |

**获取投影仪：**无序合成 **1 个 StructureLib 多方块结构全息投影仪 → 1 个猫猫蓝图全息投影仪**。同装兼容版本 GTIT 时，也可在猫猫机用 **1 枚普通猫猫币**兑换。

*Shapeless recipe: one StructureLib Hologram Projector → one Neko Blueprint Hologram Projector. Compatible GTIT also offers one projector for one ordinary Neko Coin.*

| 第一次使用 / First use | 操作 / Action |
| --- | --- |
| **1 · 导入 / Import** | 手持投影仪右键打开工作台，对准控制器导入结构，或框选区域。 / Open the workspace and import a controller structure or region. |
| **2 · 编辑 / Edit** | 在「属性」修改结构，「蓝图设置」核对自用／分享处理，再从「蓝图库」保存。 / Adjust properties, review processing and save in the library. |
| **3 · 定位 / Position** | 从蓝图库选择蓝图并放置预览，调整朝向；普通视角右键锁定位置，等距视角用左键。 / Select a blueprint, preview it in the world and adjust its pose; right-click to lock in ordinary view, or left-click in isometric view. |
| **4 · 施工 / Build** | 普通视角再右键核对材料，等距视角用左键；处理缺料或绑定要求后确认，Esc 取消。实际完成以服务端聊天回执为准。 / In ordinary view, right-click again to review materials; use left-click in isometric view. Resolve missing materials or binding requirements, then confirm; Esc cancels. Verify actual completion from the server chat receipt. |

**遇阻查错 / Troubleshooting：** 无法施工或拆不动时，先看聊天提示（坐标、权限或领地拦截）与材料确认页的阻塞说明；ME 无法取料/下单时检查无线终端配对、电量、范围及提取/合成/存入权限。OP4 管理员可用 `/gtmb restart` 安全重置运行时队列（保留已施工方块、回收暂存与剪切记录）、`/gtmb recovery <player>` 核查待核定施工凭据，或 `/gtmblibrary` 调整服务器蓝图库限速与配额。

*If construction or demolition is blocked, check chat messages (coordinates, permissions, or claim protection) and the material dialog blockers; for ME issues, verify wireless terminal linking, power, range, and extract/craft/deposit permissions. OP4 admins can run `/gtmb restart` (resets runtime queues while preserving placed blocks, recovery queues and cuts), `/gtmb recovery <player>` (inspects suspended construction journals), or `/gtmblibrary` (server library bandwidth/quota).*

感谢玩家提供功能展示截图；点击图片可查看原尺寸。工作台、框选、图文编辑与材料审核采用与 Release、Web Wiki 同源的[新版界面素材](README/screenshots/20261025/manifest.json)，世界投影与图文成品展示见[投影素材](README/screenshots/manifest.json)和[图文素材](README/screenshots/attachments-manifest.json)，三档模式见[素材来源](README/projector-modes-source.json)。截图中的旧快捷键提示以本文当前操作说明为准。

## 快捷键与更多说明 / Controls & further reading


<details>
<summary><strong>剪切、选区与旋转 / Cut, selection and rotation controls</strong></summary>

| 操作 / Action | 用途 / Result |
| --- | --- |
| 选区 / Selection | 普通视角用左、右键设置两角；Alt+右键可按悬空光标标记第二点。等距视角用 Ctrl+左键固定点1、Ctrl+右键固定点2，Shift+左键确认。首次完成选区后，Z 开关加选，Alt+Z 开关减选；重复按对应键关闭。Shift+Z 合并、扣负并去重。可在控制设置绑定 C 使用连续多边形：左键逐点绘制，点击首点闭合，再点方块调整高度，按 V 完成；Shift+C 减选。绘制时再按 C 清除点并重画。Ctrl+Z/Y 逐步撤销/重做；Delete 删除当前框，方向键平移，Alt+上下调高低。蓝图与剪切均适用。 / In ordinary view, set two corners with left- and right-click; Alt+right-click can mark the second point at the floating cursor. In isometric view, Ctrl+left-click fixes corner 1, Ctrl+right-click fixes corner 2, and Shift+left-click submits the selection. After the first complete selection, Z toggles add mode and Alt+Z toggles subtract mode; press the same key again to turn it off. Shift+Z merges, subtracts negatives and deduplicates. Bind C in Controls for continuous polygon selection: place points with left-click, click the first point to close, click a block to adjust height, then press V to finish; Shift+C subtracts the selection. Press C while drawing to clear the points and start over. Ctrl+Z/Y undo and redo each step; Delete removes the current box, arrows move it and Alt+up/down changes height. Applies to Blueprint and Cut. |
| 保存剪切 / Store a cut | 普通视角完整选区时 Shift+右键进入剪切确认；等距视角用 Shift+左键确认。保存至当前玩家／存档队列后可继续框选；非框选时 Ctrl+Shift+右键打开暂存列表。 / In ordinary view, Shift+right-click confirms a complete selection; in isometric view, use Shift+left-click. Saving stores it in this player/save queue and allows another selection; outside selection, Ctrl+Shift+right-click opens the stored cuts list. |
| 暂存列表 / Stored cuts | 选择条目查看独立 3D 预览，点「放置」进入世界预览。Alt+A/D 切换条目，非框选时 Alt+右键撤销；仅成功粘贴或撤销后消费条目。 / Select an entry for its independent 3D preview and click Place for the world preview. Alt+A/D switches entries; Alt+right-click outside selection undoes a cut. Only successful paste or undo consumes an entry. |
| 姿态 / Pose | 普通视角下确认前用 R 绕 Y 轴旋转，Ctrl+R 绕 X 轴旋转，Alt+R 打开旋转、镜像和朝向面板；等距视角中 R 用于镜头操作。 / In ordinary view, use R to rotate around Y, Ctrl+R around X, or Alt+R for pose controls; in isometric view, R controls the camera. |
| 剪切放置 / Cut placement | 普通视角右键锁定预览，再右键确认；等距视角改用左键。可选「确认且以后不提醒」。该偏好按当前存档与玩家保存，与剪切命名独立，只跳过放置确认框；确认框显示位置与姿态，姿态须提前调整。 / In ordinary view, right-click to lock the preview and right-click again to confirm; in isometric view, use the left mouse button. Optionally choose Confirm and don't ask again. This player/save preference is separate from cut naming and skips only the placement prompt. The prompt shows position and pose; adjust pose beforehand. |
| 退出剪切 / Exit Cut | **Esc 完整退出剪切模式，保留全部暂存。**剪切放置使用带方块边框的半透明原生模型预览。 / **Esc exits Cut mode and retains every stored entry.** Cut placement uses translucent native models with block outlines. |

</details>

- 完整操作、私用／分享处理与资源规则 / Controls, private/shared processing and resource rules: [GTMB Guide](https://miaokatze.com/wiki?mod=gtmb).
- 查找与分享蓝图 / Find and share blueprints: [Blueprint Library](https://miaokatze.com/blueprints).
- 社区扩展与模块契约 / Community integrations and module contracts: [Public API](API.md).

## License & Origins / 许可与来源

**Code:** [AGPLv3](LICENSE) with [reasonable additional terms](AGPL-ADDITIONAL-TERMS.md). **Designated independent assets:** [CC BY-NC-ND 4.0](ASSET-LICENSE.md). See [NOTICE](NOTICE.md) for project identity, exact scope, third-party exceptions, and independent legal-compliance duties.

**代码：** AGPLv3及合理附加条款；**指定独立素材：** CC BY-NC-ND 4.0。具体范围、第三方例外和独立法律合规义务见NOTICE；既有有效授权不追溯撤回。

This arrangement applies from **v0.3.21**. The two licenses cover different material; they are not alternative choices for the same material.

源自 / Origin: GT-Interesting-Thing · 现独立维护为 / Independently maintained as GTMB · 版本记录 / Changelog: [GitHub Releases](https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases).

本版在 GTNH 2.9.3 实测；GTNH 2.9.0–2.9.2 已通过静态兼容检查。 / Tested on GTNH 2.9.3; GTNH 2.9.0–2.9.2 statically verified.
