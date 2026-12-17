简体中文 · [English](./README.en.md)

<p align="center">
  <a href="README/GTMB.png"><img src="README/GTMB.png" width="290" alt="猫猫蓝图"></a>
</p>

<h1 align="center">GT-Miao-Blueprint</h1>
<p align="center"><strong><em>猫猫蓝图 · GTNH 结构预览、蓝图编辑与材料施工</em></strong></p>

<p align="center">
  <a href="LICENSE"><img alt="代码许可 AGPL-3.0" src="https://img.shields.io/badge/License-AGPL--3.0-blue.svg"></a>
  <img alt="Minecraft 1.7.10" src="https://img.shields.io/badge/Minecraft-1.7.10-blue.svg">
  <img alt="Forge 10.13.4.1614" src="https://img.shields.io/badge/Forge-10.13.4.1614-blue.svg">
  <img alt="GTMB 最新版本" src="https://img.shields.io/github/v/release/MIAOKATZE/GT-Miao-Blueprint?label=GTMB&amp;color=green">
  <a href="https://github.com/GTNewHorizons/GT-New-Horizons-Modpack"><img alt="GTNH 2.9.0-2.9.3" src="https://img.shields.io/badge/GTNH-2.9.0--2.9.3-orange.svg"></a>
  <a href="https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases"><img alt="版本下载" src="https://img.shields.io/badge/Downloads-Releases-green.svg"></a>
</p>

从一台多方块机器到整片工厂，猫猫蓝图把结构投影、区域导入、三维编辑与材料施工放进同一把投影仪。既可以设计下一条产线，也可以把已经建好的机器排队搬走。

<p align="center">
  <a href="README/scenes/viaduct.png"><img src="README/scenes/viaduct.png" alt="淡蓝色玻璃顶下的三跨石拱廊桥"></a>
</p>

<p align="center">
  <a href="https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases/tag/v1.0.25">下载 GTMB</a> ·
  <a href="https://miaokatze.com/guide/gtmb">中文 Wiki</a> ·
  <a href="https://miaokatze.com/blueprints">蓝图站</a> ·
  <a href="https://miaokatze.com/">主页</a>
</p>

## 投影、剪切与拆除

<p align="center">
  <a href="README/items/neko_hologram_projector.webp"><img src="README/items/neko_hologram_projector.webp" width="120" alt="猫猫蓝图全息投影仪"></a><br>
  <em>猫猫蓝图全息投影仪 · 蓝图、剪切、拆除三档模式</em>
</p>

主控、仓室和层层机壳错落在半透明的投影里。连厂房的天花板会不会矮一格，也看得清。

<p align="center">
  <a href="README/screenshots/projector-preview.png"><img src="README/screenshots/projector-preview.png" alt="机器局部的半透明结构投影"></a>
</p>

<p align="center">
  <a href="https://miaokatze.com/entry/gtmb-b077d8a567bc">投影仪与蓝图</a>
</p>

<a id="regions"></a>

## 从一台机器到整片区域

选区能沿厂房外墙转弯，绕开中庭。设备、楼体和过道都能放在同一份蓝图里。

### 蓝图工作区

<p align="center">
  <a href="README/ui/bridge-editor-zh.png"><img src="README/ui/bridge-editor-zh.png" alt="廊桥的等距视图，桥面一格已选中"></a><br>
  <em>1,077 格的廊桥。萤石嵌在桥墩里，桥栏和顶棚都是淡蓝色玻璃。</em>
</p>

一小格石砖、一排桥墩、一整座桥，都能在三维蓝图里挪动。正视、俯视和侧视共用同一份草稿。

### 文字和图片也是蓝图的一部分

<p align="center">
  <a href="README/ui/lettering-zh.png"><img src="README/ui/lettering-zh.png" alt="文字转蓝图中的两行加粗白字预览：GTNH，LV-01"></a>
</p>

<p align="center">
  <a href="README/ui/picture-zh.png"><img src="README/ui/picture-zh.png" alt="图片转蓝图中的像素猫"></a><br>
  <em>LittleTiles 小瓷砖拼成的招牌和像素画，能跟着厂房一起搬家。</em>
</p>

## 落位与施工

同一座桥，在蓝图里是模型，在河面上是投影。桥头的朝向和桥面高度在落位前就看得清。

<p align="center">
  <a href="README/scenes/projection.png"><img src="README/scenes/projection.png" alt="廊桥落位时的投影"></a><br>
  <em>落位预览</em>
</p>

<p align="center">
  <a href="README/scenes/piers.png"><img src="README/scenes/piers.png" width="48%" alt="水面上的四座桥墩"></a>
  <a href="README/scenes/deck.png"><img src="README/scenes/deck.png" width="48%" alt="连起两岸的桥面"></a><br>
  <em>桥墩出水，石拱连成桥面。</em>
</p>

<p align="center">
  <a href="README/scenes/canopy.png"><img src="README/scenes/canopy.png" width="48%" alt="廊桥立柱和施工中的顶棚"></a>
  <a href="README/scenes/front.png"><img src="README/scenes/front.png" width="48%" alt="完工廊桥的正面全景"></a><br>
  <em>最后几格玻璃，让天光照进长廊。</em>
</p>

生存施工消耗自己的材料。背包、容器与 ME 网络都能供料，缺少的零件还可以交给 AE 自动合成。

<p align="center">
  <a href="README/items/decoration_voucher.webp"><img src="README/items/decoration_voucher.webp" width="110" alt="猫猫装饰抵用券"></a><br>
  <em>猫猫装饰抵用券能抵一部分建筑装饰用料。工业部件、库存、流体和能量仍按实计。</em>
</p>

<p align="center">
  <a href="https://miaokatze.com/entry/gtmb-58e0abeb262e">材料与回收</a>
</p>

## 连续剪切，排队搬家

搬走的机器带着自己的数据和库存。一份存档里，每位玩家都有独立的剪切暂存队列，最多 64 项。

<p align="center">
  <a href="README/ui/stored-cuts-zh.png"><img src="README/ui/stored-cuts-zh.png" alt="剪切暂存库里的三份构件，选中的是一跨廊桥"></a><br>
  <em>整桥、单跨、桥墩，三份独立预览。</em>
</p>

<p align="center">
  <a href="https://miaokatze.com/entry/gtmb-5e57546b0c60">剪切与搬迁</a>
</p>

<a id="sharing"></a>

## 蓝图的收藏与分享

蓝图库里，一份设计配一张预览图。私用和分享有各自的身份、坐标和网络设置。和存档绑定的剪切暂存留在原世界，[蓝图站](https://miaokatze.com/blueprints)上流转的是设计。

## 下载与版本需求

[GTMB v1.0.25](https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases/tag/v1.0.25) · [最新发布版](https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases/latest) · [中文 Wiki](https://miaokatze.com/guide/gtmb)

| 前置 | 版本 |
| --- | --- |
| GTNH | 2.9.0–2.9.3（主测 2.9.3） |
| [MIAOKATZE Core](https://github.com/MIAOKATZE/MIAOKATZE-Core) | 1.0.9（最低） |

另需 GregTech、StructureLib、Applied Energistics 2 和 ModularUI 2。GTNH 2.9.0–2.9.2 经静态兼容核对。

GTNH 非官方模组。发行版含本体和 Core 的客户端与服务端共用运行包。

## 许可与来源

代码采用 [AGPLv3](LICENSE) 及[合理附加条款](AGPL-ADDITIONAL-TERMS.zh-CN.md)，指定独立素材采用 [CC BY-NC-ND 4.0](ASSET-LICENSE.zh-CN.md)。两项许可自 v0.3.21 起分别适用，既有有效授权不受影响。[署名、第三方例外与合规声明](NOTICE.zh-CN.md) · [素材范围](LICENSES/asset-scope.json)

猫猫蓝图源自 [GT-Interesting-Thing](https://github.com/MIAOKATZE/GT-Interesting-Thing)，现由 GTMB 独立维护。感谢玩家提供世界投影实拍。

[社区扩展与公开 API](API.md) · [版本记录](https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases)
