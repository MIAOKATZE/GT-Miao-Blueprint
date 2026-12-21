简体中文 · [English](./README.en.md)

<p align="center">
  <a href="README/GTMB.png"><img src="README/GTMB.png" width="640" alt="猫猫蓝图 GTMB"></a>
</p>

<h1 align="center">GT-Miao-Blueprint</h1>
<p align="center"><strong><em>猫猫蓝图 · GTNH 等距视角编辑、多方块结构预览、图文蓝图与生存施工模组</em></strong></p>

<p align="center">
  <a href="LICENSE"><img alt="代码许可 AGPL-3.0" src="https://img.shields.io/badge/License-AGPL--3.0-blue.svg"></a>
  <img alt="Minecraft 1.7.10" src="https://img.shields.io/badge/Minecraft-1.7.10-blue.svg">
  <img alt="Forge 10.13.4.1614" src="https://img.shields.io/badge/Forge-10.13.4.1614-blue.svg">
  <img alt="GTMB 最新版本" src="https://img.shields.io/github/v/release/MIAOKATZE/GT-Miao-Blueprint?label=GTMB&amp;color=green">
  <a href="https://github.com/GTNewHorizons/GT-New-Horizons-Modpack"><img alt="GTNH 2.9.0-2.9.3" src="https://img.shields.io/badge/GTNH-2.9.0--2.9.3-orange.svg"></a>
</p>

<p align="center">
  <a href="https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases/latest">下载最新版</a> ·
  <a href="https://miaokatze.com/guide/gtmb">中文 Wiki（完整用法）</a> ·
  <a href="https://miaokatze.com/blueprints">喵猫蓝图站</a> ·
  <a href="API.md">公开 API</a>
</p>

## 基本信息

| 项目 | 说明 |
| --- | --- |
| **当前版本** | `v1.0.35` |
| **目标整包** | GTNH **2.9.0–2.9.3**（主测 **2.9.3**；2.9.0–2.9.2 静态兼容核对） |
| **游戏与加载器** | Minecraft **1.7.10** · Forge **10.13.4.1614** |
| **安装要求** | **客户端与服务端均需安装**普通运行包（勿放入 `-dev.jar` / `-sources.jar`） |
| **必需前置** | **[MIAOKATZE Core 1.0.17+](https://github.com/MIAOKATZE/MIAOKATZE-Core)**，以及 GregTech、StructureLib、Applied Energistics 2、GTNHLib、ModularUI、ModularUI2 |
| **可选联动** | [GT-Interesting-Thing (GTIT)](https://github.com/MIAOKATZE/GT-Interesting-Thing)（猫猫售货机兑换投影仪） |
| **详细教程** | 按键、施工步骤与管理员命令请查看 [中文 Wiki](https://miaokatze.com/guide/gtmb) |

---

## 核心道具与三档投影模式

<p align="center">
  <a href="README/items/neko_hologram_projector.webp"><img src="README/items/neko_hologram_projector.webp" height="68" alt="猫猫蓝图全息投影仪"></a>&nbsp;&nbsp;&nbsp;&nbsp;
  <a href="README/items/decoration_voucher.webp"><img src="README/items/decoration_voucher.webp" height="68" alt="猫猫装饰抵用券"></a><br>
  <em>猫猫蓝图全息投影仪 · 猫猫装饰抵用券</em>
</p>

**GT-Miao-Blueprint (GTMB)** 将 GTNH 多方块结构预览、区域蓝图采集、**等距视角三维编辑**、图文蓝图、材料核对与 AE 下单以及带数据搬家整合进同一把**猫猫蓝图全息投影仪**：

- **蓝图模式**：导入任意多方块控制器结构或框选已有建筑，在普通视角或等距视角下预览、旋转、编辑、材料核对与生存施工。
- **剪切模式**：完整保留机器 NBT 数据、配置与库存连续剪切，进入每玩家/每存档最多 **64 项**的独立暂存队列，专为整机或整片厂区搬家设计。
- **拆除模式**：按选区规则安全拆除旧结构并自动回收全部掉落物品。
- **猫猫装饰抵用券**：施工时可抵扣建筑装饰类方块用料；工业机器、管道、流体与能量仍严格按实扣料。

---

## 等距视角：选区、落位、多边形与透视切片

手持投影仪，用等距视角键（默认 **V**）进入，再按同一键返回。顶部显示的是你实际绑定的按键。中键拖动平移，右键拖动旋转，滚轮缩放。用 **R** 水平旋转投影，**Ctrl + R** 垂直旋转。**Ctrl + 左键** 锁定，再按一次核对材料。锁定后用方向键微调，**Alt + 上下键** 调整高度。

拖动悬浮面板的标题栏可以换位置。点击箭头收起，点击状态条展开。窄屏默认收起。鼠标移到面板上时，投影停在最后显示的落点。点击「锁定位置」，再点击「核对材料」。从材料清单返回后可以继续调整。只想改高度时，先固定高度，再把鼠标放在高度按钮上滚动。按住 **Ctrl** 点击旋转按钮可垂直转向。

**在等距视角调整投影**　锁定蓝图后点「调整」。拖投影平移，拖彩色轴沿一个方向移动，拖金环旋转。也可以双击锁定投影开始调整。按 **F** 聚焦。点「吸附」让外边缘贴齐区块，按住 **Shift** 微调。拖回面板松开可取消本次移动。**Esc** 依次取消当前操作、清除选中、结束调整。等距视角键直接退出镜头。

**排布同一份蓝图**　可核验且未封存的本地蓝图支持 **Ctrl+C** 复制朝向和高度，**Ctrl+V** 预览，左键定位。含原件最多 8 份，投影外框可以相接，不能重叠。点击切换当前投影，**Delete** 移除选中项，至少保留一份。**Ctrl+Z** 撤销，**Ctrl+Y** 重做。点「完成」保留布局并清空编辑历史，接下来逐份核对材料。副本只保留在本次放置中。

**编组与吸附**　在「调整」中按住 **Shift** 点选多份投影，按 **Ctrl+G** 编组。拖动或旋转时，组内投影一起移动。开启「吸附」可把外缘贴齐附近投影。按 **Ctrl+Shift+G** 解组。

**量尺寸与居中**　顶部按世界 **X×Y×Z** 显示方块尺寸，按 **X×Z** 显示实际跨过的区块数；落点是当前投影的放置坐标，不一定在外框的角上。移动或转向时读数会变，多选时量整组外框。在「调整」中选中投影，可把中心对准区块中心或四个区块的交点。切换步长可按 1、10、16 格微调，或沿移动方向跨一个选区的长度，另可多留 2 格作为间距。奇数宽度对齐时向 X 或 Z 负方向偏半格。按住 **Shift** 可逐格移动。屏幕较矮时，调整工具会暂时替换镜头预设。

**结构编辑**　用随身控制器生成单台投影，锁定后点「结构编辑」。点选外壳，切换材料或仓室，拖动选择朝向。也可以切换结构信道，调整等级。点「更新投影」后在原位查看结果，再核对材料。

**再次放置**　施工后镜头留在等距视角。有副本待建时，顶部会显示下一份的编号和新落点；先核对材料，再确认施工。最后一份完成后投影和尺寸提示一起收起。如果蓝图仍可用，点侧栏的「再次放置」，重新选址并核对材料。用随身控制器施工时，最后一台用完就结束本次放置，可以直接改选其他结构。

把鼠标移到想看的细节上，滚轮会围绕该点缩放。**F** 聚焦当前投影或选区，没有目标时回到玩家。**Home** 恢复标准等距角度，**End** 切到正俯视。按 **G** 固定当前落点的高度，**Alt + 滚轮** 逐层升降，再按 **G** 恢复沿视线调整深度。

在仓室预设里先选仓室，单击外壳沿用默认朝向。也可以按住外壳，沿高亮箭头拖动，松开确认朝向。拖回起点或移出预览再松开可取消。

在第一人称下首次锁定投影时，顶部会短暂提示等距视角键。按该键，镜头会对准投影中心。建筑较大时会自动拉远。未锁定投影时，镜头以玩家为中心。

第一人称下按 **V**，镜头会拉升到高空。再按 **V** 或 **Esc** 会平滑回到玩家视角，拉升途中也能提前返回。要同时关闭进出动画，请在客户端 `config/gtmb-animation.cfg` 的 `camera` 分组中将 `B:isometricEntry` 设为 `false`，然后重启游戏。

<p align="center">
  <a href="README/screenshots/20261025/isometric-selection.png"><img src="README/screenshots/20261025/isometric-selection.png" width="720" alt="等距视角选区"></a><br>
  <em>等距视角选区 · 正交俯视定位两点，大范围厂区一眼看清</em>
</p>

原生**等距正交视角**让你无需搭脚手架或反复飞来飞去，像建筑 CAD 一样在俯视图中精准完成大范围厂区框选。

<p align="center">
  <a href="README/screenshots/20261025/isometric-placement.png"><img src="README/screenshots/20261025/isometric-placement.png" width="720" alt="等距视角落位"></a><br>
  <em>等距视角落位 · 精准对齐朝向、高度与相邻产线位置</em>
</p>

在等距视角下直接微调建筑朝向、高度与相邻产线间距，落位所见即所得。

<p align="center">
  <a href="README/screenshots/20261025/polygon-selection.png"><img src="README/screenshots/20261025/polygon-selection.png" width="640" alt="连续多边形选区"></a><br>
  <em>连续多边形选区 · 沿外墙转弯、精准绕开中庭与无关区域</em>
</p>

支持非矩形的连续多边形框选，贴合异形厂房外墙并轻松绕开中庭或邻近机器。

<p align="center">
  <a href="README/screenshots/20261025/xray-slicing.png"><img src="README/screenshots/20261025/xray-slicing.png" width="720" alt="透视切片"></a><br>
  <em>透视切片 · 按层剥离外墙，直接检视内部机器、管道与线缆布局</em>
</p>

逐层透视切片可直接剥离外部装饰层，检视复杂厂房内部的机器、管道与 ME 线缆排布。

---

### 巴黎圣母院与中世纪街区

[圣母院蓝图](examples/Notre-Dame/Notre-Dame.json) · [配套预览图](examples/Notre-Dame/Notre-Dame.png) · [街区存档](examples/Notre-Dame/Paris-Notre-Dame-World.zip)

街区围绕一块空地展开。你可以沿塞纳河散步，穿过市集，再把双塔、玫瑰窗和飞扶壁一起投影到广场北面。教堂为方块比例改编，宽 41 格、高 57 格、长 79 格。

1. 将街区存档解压到 `.minecraft/saves/`，将 JSON 和 PNG 原样放入 `.minecraft/MiaoBlueprints/`。
2. 进入 **Paris - Notre-Dame**，从创造物品栏取出投影仪。在本地蓝图库刷新目录，选中 **Notre-Dame de Paris**，点击「转换为原生蓝图」，再点「放置所选蓝图」。
3. 找到空地西北角有青金石折线的金块。瞄准金块顶面，锁定在 **(160, 7, 176)**，保持默认朝向。按 **V** 检查双塔是否朝南正对广场。教堂使用 Chisel、工匠方块和 LittleTiles。

<p align="center">
  <img src="examples/Notre-Dame/Notre-Dame.png" width="34%" alt="巴黎圣母院蓝图">
  <img src="examples/Notre-Dame/Paris-Empty.png" width="61%" alt="街区俯视图，左上方的蓝金色标记是投影起点">
</p>

## 真实玩家蓝图展示

以下均为玩家实造并导入 GTMB 蓝图库的真实工程蓝图，每组左侧为游戏实拍图，右侧为 GTMB 自动生成的等距预览图：

<p align="center">
  <a href="README/blueprints/tech-base.png"><img src="README/blueprints/tech-base.png" height="260" alt="简约科技风主基地实拍"></a>&nbsp;&nbsp;&nbsp;
  <a href="README/blueprints/tech-base-iso.png"><img src="README/blueprints/tech-base-iso.png" height="260" alt="简约科技风主基地等距预览"></a><br>
  <em>简约科技风主基地（四分之一单层） · Nxer 制作</em>
</p>

<p align="center">
  <a href="README/blueprints/tech-living-room.png"><img src="README/blueprints/tech-living-room.png" height="260" alt="简约科技风客厅实拍"></a>&nbsp;&nbsp;&nbsp;
  <a href="README/blueprints/tech-living-room-iso.png"><img src="README/blueprints/tech-living-room-iso.png" height="260" alt="简约科技风客厅等距预览"></a><br>
  <em>简约科技风客厅 · Nxer 制作</em>
</p>

<p align="center">
  <a href="README/blueprints/cherry-tree.png"><img src="README/blueprints/cherry-tree.png" height="260" alt="樱花树实拍"></a>&nbsp;&nbsp;&nbsp;
  <a href="README/blueprints/cherry-tree-iso.png"><img src="README/blueprints/cherry-tree-iso.png" height="260" alt="樱花树等距预览"></a><br>
  <em>樱花树 · Nxer 团建服</em>
</p>

<p align="center">
  <a href="README/blueprints/mini-forge.png"><img src="README/blueprints/mini-forge.png" height="260" alt="超维度迷你锻炉实拍"></a>&nbsp;&nbsp;&nbsp;
  <a href="README/blueprints/mini-forge-iso.png"><img src="README/blueprints/mini-forge-iso.png" height="260" alt="超维度迷你锻炉等距预览"></a><br>
  <em>超维度迷你锻炉 · Nxer 团建服</em>
</p>

<p align="center">
  更多社区精选蓝图可前往 <a href="https://miaokatze.com/blueprints">喵猫蓝图站</a> 浏览、收藏与分享。
</p>

---

## 新版 MUI2 工作台与蓝图编辑器

<p align="center">
  <a href="README/ui/controller-picker-zh.png"><img src="README/ui/controller-picker-zh.png" width="760" alt="多方块控制器选择界面"></a><br>
  <em>新版 MUI2 控制器选择面板 · 分类筛选、搜索与一键结构导入</em>
</p>

直接检索全整合包的多方块机器控制器，按材质档位与通道自动生成标准结构投影。

**调整整机等级**　打开结构，按 **O** 或点击左侧工具栏的「结构等级 / 信道」。用行尾的 **− / +** 切换相邻候选，点行名查看全部选项。改过的信道会联动同一结构里的相关部件。要随主值变化，请选回继承项。替换已有机器时，可选回现场值。

**核对线圈和仓室**　电力高炉的线圈选项会标出受影响的格子和隐藏数量。标为参考时只代表材质匹配。数量只统计主背包。多选仓室后点候选，查看型号和朝向是否兼容。全部通过后再点带 ✓ 的同一行，一起应用并返回预览。冲突时保留选区和候选列表。

**只改一格**　选中外壳按 **B** 打开「更换目标」。如果发现需要调整整条信道，可从这里或选中格快捷栏打开信道。单格材质只匹配一条信道时，直接进入对应选项。多选或匹配不唯一时，先显示信道列表。调整仓室朝向时，在仓室预设中按住兼容外壳，沿亮线拖动后松开，拖回起点取消。

工作台的「教程」中可查看「ISO 入门」和「信道与仓室」。

<p align="center">
  <a href="README/ui/bridge-editor-zh.png"><img src="README/ui/bridge-editor-zh.png" width="760" alt="蓝图三维编辑器"></a><br>
  <em>新版 MUI2 蓝图编辑器 · 实时预览、属性配置与保存入库</em>
</p>

在工作台内直接微调蓝图结构、替换方块材质、核对分享属性并保存入库。

<p align="center">
  <a href="README/ui/stored-cuts-zh.png"><img src="README/ui/stored-cuts-zh.png" width="760" alt="剪切暂存队列"></a><br>
  <em>剪切暂存列表 · 最多保留 64 项带数据的建筑与机器搬家记录</em>
</p>

独立的剪切暂存队列完整记录每项搬家蓝图的数据与库存，支持随时预览、切换或恢复。

<p align="center">
  <a href="README/ui/lettering-zh.png"><img src="README/ui/lettering-zh.png" width="760" alt="文字转蓝图编辑器"></a><br>
  <em>文字转蓝图 · 自定义字体、字号、配色与立体排版</em>
</p>

<p align="center">
  <a href="README/ui/picture-zh.png"><img src="README/ui/picture-zh.png" width="760" alt="图片转蓝图编辑器"></a><br>
  <em>图片转蓝图 · 本地像素画、厂区招牌与图标直接生成蓝图</em>
</p>

内置 **LittleTiles 小瓷砖图文引擎**，将自定义文字标牌与本地像素图片直接转化为高精度三维装饰蓝图，可随厂房一起保存、分享与搬迁。

---

## 材料核对、AE 自动下单与蓝图共享

- **多源生存供料**：施工前自动清点背包、相邻容器与已绑定的 Applied Energistics 2 ME 网络库存，逐项标明缺料与可替代项。
- **AE 自动合成下单**：材料审查页内置一键下单接口，对缺失部件直接发起 ME 自动合成，等待期间可自由返回世界继续操作。
- **隐私与分享安全**：区分私用蓝图与公开分享蓝图，导出分享时自动核查并剥离敏感坐标、玩家身份与私有网络配置；剪切暂存严格绑定原存档，不会上传泄露。
- **领地权限与安全回收**：支持领地保护与服务端施工回执核验，异常中断时可安全回收已扣材料与暂存状态。

---

## 第一人称现场工具

放置前可以选择**常规、现场、等距**。常规保留第一人称操作和左上角小图。现场会放开鼠标并显示侧栏。等距适合从上方给大建筑选址。勾选「记住且不再提示」后，按住 Shift 发起放置可以重新选择。

手持投影仪，**Shift + 右键**点击已安装的控制器，在原位查看投影。放置时用 **Shift + V** 开关现场工具，用 **V** 进入完整等距视角，再按一次返回。改过键位时请用实际绑定的等距键。切换视角会保留同一台机器的预览。

现场模式下点击左上角的小图放大，按 **Esc** 缩回。拖动旋转，滚轮缩放，把鼠标移到层数上滚动可上下剖层。**Home** 恢复全图，**End** 俯视。选「单格仓室」后，从小图上的方块拖出选择朝向，右键拖动仍可转动小图。点「定位」或按 **F** 查看所选仓室或首个差异。

用随身控制器生成单台投影并锁定后，手持投影仪左击投影选格。也可以把投影仪留在快捷栏，手持仓室右击投影，切回投影仪并预选匹配的仓室。左栏可直接选择信道档位或替换型号。点「更新投影」查看效果，核对材料后再决定是否施工。

自由投影锁定后，可将小图从「观察」切到「移动」，拖动并松开调整水平位置，方向键沿世界坐标每次移一格。右栏 **− / +** 调整高度。已有控制器固定在原位。信道和仓室修改需要先点「应用预览」，最后在材料窗确认施工。

## 在已放好的控制器上看投影

手持投影仪，按等距视角键（默认 **V**），靠近并单击画面里已经放好的 GT 控制器。小窗显示它的坐标；投影沿用机器的实际朝向，镜头不跳转。正在放置、拖动或框选时，先结束当前操作。

点「整组信道」调整这一组的值，或点「单格仓室」选择一个投影格、切换型号并拖动定向。「应用预览」只改这台机器这一次的预览，不动方块、不扣材料。退出后草案不保留，也不会带到另一台同型机器。「现场差异」会标明缺失、冲突和读不准的格子。准备施工时再点「核对材料」。材料窗直接显示在等距现场上，不会打开蓝图工作台；点「返回」只关闭核对，保留当前目标和镜头。以服务器核对为准。按 Esc 退出现场；再按一次才退出等距视角。背包里不必另外携带这台控制器。

差异页的黄框表示缺失，红框表示冲突，紫框表示暂时读不准。每类最多画八个示例，计数仍覆盖整份预览；鼠标移到「现场差异」可以看刚才那次调整的范围。选仓室时，青框只标当前那一格。

## 许可与来源

代码采用 [AGPLv3](LICENSE) 及[合理附加条款](AGPL-ADDITIONAL-TERMS.zh-CN.md)，指定独立素材采用 [CC BY-NC-ND 4.0](ASSET-LICENSE.zh-CN.md)。两项许可自 v0.3.21 起分别适用，既有有效授权不受影响。[署名、第三方例外与合规声明](NOTICE.zh-CN.md) · [素材范围](LICENSES/asset-scope.json)

猫猫蓝图源自 [GT-Interesting-Thing](https://github.com/MIAOKATZE/GT-Interesting-Thing)，现由 GTMB 独立维护。感谢 Nxer 及团建服玩家提供蓝图作品与实拍图。

[社区扩展与公开 API](API.md) · [版本记录](https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases)
