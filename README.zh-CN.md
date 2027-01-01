[English](./README.md) · 简体中文　|　[AGPL-3.0](LICENSE) · [CC BY-NC-ND 4.0](LICENSE-CC-BY-NC-ND.txt)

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
  <a href="https://miaokatze.com/guide/gtmb">中文 Wiki</a> ·
  <a href="https://miaokatze.com/blueprints">喵猫蓝图站</a> ·
  <a href="API.md">公开 API</a>
</p>

## 基本信息

| 项目 | 说明 |
| --- | --- |
| **源码版本** | [`v1.0.62`](https://github.com/MIAOKATZE/GT-Miao-Blueprint/tree/v1.0.62) |
| **目标整包** | GTNH **2.9.0–2.9.3**（主测 **2.9.3**，2.9.0–2.9.2 静态兼容核对） |
| **游戏与加载器** | Minecraft **1.7.10** · Forge **10.13.4.1614** |
| **运行环境** | 客户端与服务端 |
| **必需前置** | **[MIAOKATZE Core 1.0.46+](https://github.com/MIAOKATZE/MIAOKATZE-Core)**，以及 GregTech、StructureLib、Applied Energistics 2、GTNHLib、ModularUI、ModularUI2 |
| **可选联动** | [GT-Interesting-Thing (GTIT)](https://github.com/MIAOKATZE/GT-Interesting-Thing)（猫猫售货机兑换投影仪）、**BetterQuesting**（34 项任务） |

---

## 投影仪与三种工作模式

<p align="center">
  <a href="README/items/neko_hologram_projector.webp"><img src="README/items/neko_hologram_projector.webp" height="68" alt="猫猫蓝图全息投影仪"></a>&nbsp;&nbsp;&nbsp;&nbsp;
  <a href="README/items/decoration_voucher.webp"><img src="README/items/decoration_voucher.webp" height="68" alt="猫猫装饰抵用券"></a><br>
  <em>猫猫蓝图全息投影仪 · 猫猫装饰抵用券</em>
</p>

**猫猫蓝图（GTMB）** 用一把全息投影仪完成多方块设计、厂区规划和生存施工。从一台工业高炉到整座基地，投影都能与现场方块逐格对照。

| 模式 | 用途 |
| --- | --- |
| **蓝图** | 采集建筑、编辑多方块结构、核对材料，按投影建造或改建。 |
| **剪切** | 连同机器配置和库存暂存选区，整片搬迁或恢复原位。 |
| **拆除** | 自上而下拆解选区，按指定去向回收掉落物。 |

<p align="center">
  <a href="README/scenes/campus.png"><img src="README/scenes/campus.png" width="840" alt="厂区与道路布局（主基地蓝图由 Nxer 制作）"></a><br>
  <em>厂区与道路布局（主基地蓝图由 Nxer 制作）</em>
</p>

## 区域蓝图与等距视角

点击等距视角右上角的**齿轮**，可设置自动避挡、放置方式、取料和回收。山体挡住视野时全屏切层，进屋时只淡化挡住人物的屋顶。按 **X** 手动切层，**Shift+X** 恢复自动避挡。

<p align="center">
  <a href="README/scenes/cutaway-nether.png"><img src="README/scenes/cutaway-nether.png" width="48%" alt="下界全屏切层"></a>
  <a href="README/scenes/cutaway-roof.png"><img src="README/scenes/cutaway-roof.png" width="48%" alt="屋顶局部淡化"></a><br>
  <em>下界全屏切层 · 屋顶局部淡化</em>
</p>

拖动或滚动**蓝图层尺**，可淡化上层投影或只看当前层。点击「全部」恢复整份蓝图。

<p align="center">
  <a href="README/scenes/large-first.png"><img src="README/scenes/large-first.png" width="48%" alt="跨区块蓝图投影"></a>
  <a href="README/scenes/large-slice.png"><img src="README/scenes/large-slice.png" width="48%" alt="透视切片下的内部布局"></a><br>
  <em>跨区块蓝图投影 · 透视切片下的内部布局</em>
</p>

<p align="center">
  <a href="README/scenes/small-first.png"><img src="README/scenes/small-first.png" width="48%" alt="第一人称落位"></a>
  <a href="README/scenes/small-iso.png"><img src="README/scenes/small-iso.png" width="48%" alt="等距视角下的同一投影"></a><br>
  <em>第一人称落位 · 等距视角下的同一投影</em>
</p>

- **复合选区**　长方体与多边形选区支持连续加选、减选、合并去重、撤销和重做，可单独保留不规则厂房或绕开已有产线。
- **三维编辑**　支持多选、框选、剪切复制、沿轴移动、水平和垂直旋转，以及批量替换方块与材质。
- **编组排布**　可核验且未封存的本地蓝图可同时排布最多 **8 份**（含原件）。整组支持移动、旋转、等距排列和边缘吸附，标尺显示尺寸与区块跨度。各份投影独立核对材料和施工进度。

## 多方块结构与仓室

在「选择结构」中搜索可取的控制器。还没做出控制器时，点 **NEI**，搜索机器并把控制器拖入标记槽。灰底的 **×0** 表示这只是设计样本。点击「载入结构」即可调整信道和仓室，施工前仍需备齐控制器和材料。

手持投影仪对着已放置的控制器按 **Shift + 右击**，可按原位和朝向查看结构。投影只补出缺少的方块，红框标出冲突，紫框标出暂时无法判定的位置。

<p align="center">
  <a href="README/ui/controller-picker-zh.png"><img src="README/ui/controller-picker-zh.png" width="840" alt="多方块控制器"></a><br>
  <em>多方块控制器</em>
</p>

### 结构信道

整机等级与各部件信道可以联动，也能分别指定。工业高炉的加热线圈信道覆盖两层共 **16 格**线圈，预览同步显示材质与影响范围。

<p align="center">
  <a href="README/scenes/coil.png"><img src="README/scenes/coil.png" width="840" alt="工业高炉的加热线圈信道"></a><br>
  <em>工业高炉的加热线圈信道</em>
</p>

### 事件模式下的投影交互

第一人称下，锁定的结构投影支持点选仓位、更换或清除仓室。手持兼容仓室时，可以直接把它应用到投影格。等距视角支持从物品栏或 **36 格仓室记录栏** 取用仓室，连续替换多个位置。变更先显示在投影中，现场机器在施工前保持原状。

<p align="center">
  <a href="README/scenes/world-hatch.png"><img src="README/scenes/world-hatch.png" width="840" alt="工业高炉投影上的仓室选择与朝向调整"></a><br>
  <em>工业高炉投影上的仓室选择与朝向调整</em>
</p>

### 仓室与预设

仓室可按 ME 输入、蒸汽输出、无线链路等用途筛选，支持从背包直接替换和单格定向。批量替换会检查型号与朝向是否兼容，并保留每个仓室原有的朝向。常用搭配可保存为 **64 套**预设，每套最多 **128 种、512 个**仓室。

<p align="center">
  <a href="README/scenes/hatches.png"><img src="README/scenes/hatches.png" width="48%" alt="批量替换仓室"></a>
  <a href="README/scenes/furnace.png"><img src="README/scenes/furnace.png" width="48%" alt="保留各仓室的朝向"></a><br>
  <em>批量替换仓室 · 保留各仓室的朝向</em>
</p>

## 剪切搬迁与拆除回收

**剪切暂存**按玩家和存档独立保存，最多 **64 项**。每项都有独立的三维预览，机器的方块实体数据、配置和库存随结构保留。粘贴时，选区中的空气也会覆盖目标方块，成功放置或恢复原位后消耗这份暂存。

<p align="center">
  <a href="README/scenes/storage.png"><img src="README/scenes/storage.png" width="840" alt="剪切暂存与三维预览"></a><br>
  <em>剪切暂存与三维预览</em>
</p>

<p align="center">
  <a href="README/scenes/original.png"><img src="README/scenes/original.png" width="48%" alt="搬迁前"></a>
  <a href="README/scenes/relocated.png"><img src="README/scenes/relocated.png" width="48%" alt="橙色模块从左侧移到右侧"></a><br>
  <em>搬迁前 · 橙色模块从左侧移到右侧</em>
</p>

**拆除**保留不可破坏的方块，掉落物可送往物品栏、背包容器或 AE 网络。网络断开时拆除暂停，未送达的物品会保留。剩余任务可随时取消。

<p align="center">
  <a href="README/scenes/destination.png"><img src="README/scenes/destination.png" width="48%" alt="回收去向"></a>
  <a href="README/scenes/salvaged.png"><img src="README/scenes/salvaged.png" width="48%" alt="拆除后保留相邻模块"></a><br>
  <em>回收去向 · 拆除后保留相邻模块</em>
</p>

## 材料核对与生存施工

在工作台按 **M** 选择取料来源，可用物品栏、背包容器和已连接的 ME 网络。在结构或蓝图的放置预览中点**「预核材料」**，即可按当前设计核对用料，不会开始施工。

| 提示颜色 | 含义 |
| --- | --- |
| **红色** | 仍有材料缺口。 |
| **橙色** | 尚未勾选猫猫装饰抵用券，勾选后材料就够了。 |
| **绿色** | 按当前选择，材料已备齐。 |

预核时可一次向 AE2 下单多份，实际放置时只为当前一份下单。AE2 只合成能制作的缺料，勾选抵用券后会跳过已抵扣的部分。生存施工时请把券放在主背包里。机器、管道、流体与能量仍按实际需求消耗。

**放置遇到冲突时**，先核对待拆格数和回收去向。确认「拆除并放置」后，投影仪只拆除冲突的方块，拆完自动放置。仅需调整朝向时可原地转向。遇到受保护或无法拆除的方块，施工会停止并提示位置。**中途停止不会还原已拆的方块，创造模式拆除不回收物品。**

服务器核验权限和材料并受理施工后，才会播放建造动画。第一人称下按 **Esc** 可收起投影，已提交的建造会继续。执行拆除时按 **Esc** 会取消剩余拆除。施工受阻时，小窗会保留，方便核对现场。异常中断时可核对施工记录，恢复已扣材料或剪切暂存。

### AE 下单管理中心

下单后会自动打开管理中心。也可以在世界中手持**猫猫蓝图全息投影仪**按 **O** 打开，按键可在控制设置中更改。屏幕顶部会提示快捷键和待确认的订单数。点选订单查看合成进度和材料明细，滚轮逐条浏览。关闭窗口后 AE2 继续合成。

<p align="center">
  <a href="README/ui/order-center-zh.png"><img src="README/ui/order-center-zh.png" width="840" alt="AE 下单管理中心的订单进度和合成明细"></a>
</p>

订单完成后会保留在「我的订单」中，等待下单人确认。

| 操作 | 结果 |
| --- | --- |
| **确认并待机** | 直接移入历史记录。 |
| **确认并核对** | 未选定位置时，恢复下单时的设计，重新核对材料。 |
| **确认并传送** | 已选定位置时，返回下单地点附近，投影重新锁定在原位。手持投影仪按 **Shift + 右击** 再次核对材料。 |
| **确认并恢复** | 服务器关闭传送时，在下单维度恢复已锁定的投影，玩家留在原地。 |

「网络订单」只读，可查看同一 ME 网络上其他玩家通过猫猫蓝图提交的订单。「历史记录」可按「全部」「本人」「同网」筛选，保留最近 **99** 笔下单信息。待确认的投影暂存在下单的客户端，归档后无法从历史记录恢复结构。

生存模式默认可免费跨维度传送。服主可将 `config/gtmb/server-orders.cfg` 中 `orders` 分组的 `B:allowTeleport` 设为 `false` 并重启服务器，关闭订单传送。

## 图文蓝图与蓝图库

LittleTiles 小瓷砖支持立体文字、厂区标牌和像素画。文字蓝图可调整字体、字号、颜色与排版，图片蓝图保留像素细节。两者都可随建筑保存与搬迁。

<p align="center">
  <a href="README/ui/lettering-zh.png"><img src="README/ui/lettering-zh.png" width="48%" alt="文字蓝图"></a>
  <a href="README/ui/picture-zh.png"><img src="README/ui/picture-zh.png" width="48%" alt="图片蓝图"></a><br>
  <em>文字蓝图 · 图片蓝图</em>
</p>

蓝图库支持本地收藏、三维预览和服务器共享。点击标题栏的「打开蓝图文件夹」可直接访问当前游戏实例的 `MiaoBlueprints` 目录。私用蓝图与公开蓝图分开管理，公开导出会过滤敏感坐标、玩家身份与私有网络配置。剪切暂存独立保存在原存档中。

## BetterQuesting 任务线

<p align="center">
  <a href="README/quests/main-zh.webp"><img src="README/quests/main-zh.webp" width="100%" alt="猫猫蓝图 · 34 项任务"></a><br>
  <em>猫猫蓝图 · 34 项任务</em>
</p>

## 开发测试

维护者按 `MiaoTestLab/README.md` 使用独立私有套件和普通 Jar。Linux 会话中测试脚本支持热重载，重新提交无需重启客户端或服务器。按需取帧，独立复验从干净初态开始。

## 许可与来源

代码采用 [AGPL-3.0](LICENSE) 及[附加条款](AGPL-ADDITIONAL-TERMS.zh-CN.md)，指定独立素材采用 [CC BY-NC-ND 4.0](LICENSE-CC-BY-NC-ND.txt)。详见[素材范围](legal/asset-scope.json)、[素材许可说明](legal/asset-notice.zh-CN.md)和[署名与例外](NOTICE.zh-CN.md)。

猫猫蓝图源自 [GT-Interesting-Thing](https://github.com/MIAOKATZE/GT-Interesting-Thing)，现由 GTMB 独立维护。

[社区扩展与公开 API](API.md) · [版本记录](https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases)
