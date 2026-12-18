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
| **当前版本** | `v1.0.25` |
| **目标整包** | GTNH **2.9.0–2.9.3**（主测 **2.9.3**；2.9.0–2.9.2 静态兼容核对） |
| **游戏与加载器** | Minecraft **1.7.10** · Forge **10.13.4.1614** |
| **安装要求** | **客户端与服务端均需安装**普通运行包（勿放入 `-dev.jar` / `-sources.jar`） |
| **必需前置** | [MIAOKATZE Core](https://github.com/MIAOKATZE/MIAOKATZE-Core) **1.0.9+**，以及 GregTech、StructureLib、Applied Energistics 2、GTNHLib、ModularUI、ModularUI2 |
| **可选联动** | [GT-Interesting-Thing (GTIT)](https://github.com/MIAOKATZE/GT-Interesting-Thing)（猫猫售货机兑换投影仪） |
| **详细教程** | 按键、施工步骤与管理员命令请查看 [中文 Wiki](https://miaokatze.com/guide/gtmb) |

---

## 核心道具与三档投影模式

**GT-Miao-Blueprint (GTMB)** 将 GTNH 多方块结构预览、区域蓝图采集、**等距视角三维编辑**、图文蓝图、材料核对与 AE 下单、以及带数据搬家整合进同一把**猫猫蓝图全息投影仪**，并配套**猫猫装饰抵用券**减轻大型建筑的装饰用料负担。

<p align="center">
  <a href="README/items/neko_hologram_projector.webp"><img src="README/items/neko_hologram_projector.webp" height="68" alt="猫猫蓝图全息投影仪"></a>&nbsp;&nbsp;&nbsp;&nbsp;
  <a href="README/items/decoration_voucher.webp"><img src="README/items/decoration_voucher.webp" height="68" alt="猫猫装饰抵用券"></a><br>
  <em>猫猫蓝图全息投影仪 · 猫猫装饰抵用券</em>
</p>

- **蓝图模式**：导入任意多方块控制器结构或框选已有建筑，在普通视角或等距视角下自由预览、旋转、编辑、材料核对与生存施工。
- **剪切模式**：完整保留机器 NBT 数据、配置与库存进行连续剪切，进入每玩家/每存档最多 **64 项**的独立暂存队列，专为整机或整片厂区搬家设计。
- **拆除模式**：按选区规则安全拆除旧结构并自动回收全部掉落物品。
- **猫猫装饰抵用券**：施工时可抵扣建筑装饰类方块用料；工业机器、管道、流体与能量仍严格按实扣料。

---

## 等距视角：选区、落位、多边形与透视切片

GTMB 的核心亮点是原生**等距正交视角**：无需搭脚手架或反复飞来飞去，像使用建筑 CAD 一样俯视整片厂区，精准完成框选、多边形勾勒、分层透视切片与落位对齐。

<p align="center">
  <a href="README/screenshots/20261025/isometric-selection.png"><img src="README/screenshots/20261025/isometric-selection.png" width="760" alt="等距视角选区"></a><br>
  <em>等距视角选区 · 正交俯视定位两点，大范围厂区一眼看清</em>
</p>

<p align="center">
  <a href="README/screenshots/20261025/isometric-placement.png"><img src="README/screenshots/20261025/isometric-placement.png" width="760" alt="等距视角落位"></a><br>
  <em>等距视角落位 · 精准对齐朝向、高度与相邻产线位置</em>
</p>

<p align="center">
  <a href="README/screenshots/20261025/polygon-selection.png"><img src="README/screenshots/20261025/polygon-selection.png" width="760" alt="连续多边形选区"></a><br>
  <em>连续多边形选区 · 沿外墙转弯、精准绕开中庭与无关区域</em>
</p>

<p align="center">
  <a href="README/screenshots/20261025/xray-slicing.png"><img src="README/screenshots/20261025/xray-slicing.png" width="760" alt="透视切片"></a><br>
  <em>透视切片 · 按层剥离外墙，直接检视内部机器、管道与线缆布局</em>
</p>

---

## 真实玩家蓝图展示

以下均为玩家实造并导入 GTMB 蓝图库的真实工程蓝图，每组同时展示**游戏内实拍图**与 **GTMB 自动生成的等距预览图**：

### 简约科技风主基地（四分之一单层） · Nxer 制作

<p align="center">
  <a href="README/blueprints/tech-base.png"><img src="README/blueprints/tech-base.png" height="270" alt="简约科技风主基地实拍"></a>&nbsp;&nbsp;&nbsp;
  <a href="README/blueprints/tech-base-iso.png"><img src="README/blueprints/tech-base-iso.png" height="270" alt="简约科技风主基地等距预览"></a>
</p>

### 简约科技风客厅 · Nxer 制作

<p align="center">
  <a href="README/blueprints/tech-living-room.png"><img src="README/blueprints/tech-living-room.png" height="270" alt="简约科技风客厅实拍"></a>&nbsp;&nbsp;&nbsp;
  <a href="README/blueprints/tech-living-room-iso.png"><img src="README/blueprints/tech-living-room-iso.png" height="270" alt="简约科技风客厅等距预览"></a>
</p>

### 樱花树 · Nxer 团建服

<p align="center">
  <a href="README/blueprints/cherry-tree.png"><img src="README/blueprints/cherry-tree.png" height="270" alt="樱花树实拍"></a>&nbsp;&nbsp;&nbsp;
  <a href="README/blueprints/cherry-tree-iso.png"><img src="README/blueprints/cherry-tree-iso.png" height="270" alt="樱花树等距预览"></a>
</p>

### 超维度迷你锻炉 · Nxer 团建服

<p align="center">
  <a href="README/blueprints/mini-forge.png"><img src="README/blueprints/mini-forge.png" height="270" alt="超维度迷你锻炉实拍"></a>&nbsp;&nbsp;&nbsp;
  <a href="README/blueprints/mini-forge-iso.png"><img src="README/blueprints/mini-forge-iso.png" height="270" alt="超维度迷你锻炉等距预览"></a>
</p>

<p align="center">
  更多社区精选蓝图可前往 <a href="https://miaokatze.com/blueprints">喵猫蓝图站</a> 浏览、收藏与分享。
</p>

---

## 新版 MUI2 工作台与蓝图编辑器

GTMB 全面采用新版 **ModularUI2** 界面体系，覆盖多方块控制器检索、桥体与三维结构编辑、剪切暂存管理以及文字/图片转小瓷砖蓝图。

### 多方块控制器检索与结构导入

直接检索全整合包的多方块机器控制器，按材质档位与通道自动生成标准结构投影。

<p align="center">
  <a href="README/ui/controller-picker-zh.png"><img src="README/ui/controller-picker-zh.png" width="760" alt="多方块控制器选择界面"></a><br>
  <em>新版 MUI2 控制器选择面板 · 分类筛选、搜索与一键结构导入</em>
</p>

### 三维蓝图编辑器与剪切暂存队列

支持在工作台内直接微调蓝图结构、替换方块材质与调整属性，并在独立的剪切暂存列表中随时预览、切换或恢复已剪切的建筑与产线。

<p align="center">
  <a href="README/ui/bridge-editor-zh.png"><img src="README/ui/bridge-editor-zh.png" width="760" alt="蓝图三维编辑器"></a><br>
  <em>新版 MUI2 蓝图编辑器 · 实时预览、属性配置与保存入库</em>
</p>

<p align="center">
  <a href="README/ui/stored-cuts-zh.png"><img src="README/ui/stored-cuts-zh.png" width="760" alt="剪切暂存队列"></a><br>
  <em>剪切暂存列表 · 最多保留 64 项带数据的建筑与机器搬家记录</em>
</p>

### 文字转蓝图与图片转蓝图

内置 **LittleTiles 小瓷砖图文引擎**，将自定义文字标牌与像素图片直接转化为高精度三维装饰蓝图，可随厂房一起保存、分享与搬迁。

<p align="center">
  <a href="README/ui/lettering-zh.png"><img src="README/ui/lettering-zh.png" width="760" alt="文字转蓝图编辑器"></a><br>
  <em>文字转蓝图 · 自定义字体、字号、配色与立体排版</em>
</p>

<p align="center">
  <a href="README/ui/picture-zh.png"><img src="README/ui/picture-zh.png" width="760" alt="图片转蓝图编辑器"></a><br>
  <em>图片转蓝图 · 本地像素画、厂区招牌与图标直接生成蓝图</em>
</p>

---

## 材料核对、AE 自动下单与蓝图共享

- **多源生存供料**：施工前自动清点背包、相邻容器与已绑定的 Applied Energistics 2 ME 网络库存，逐项标明缺料与可替代项。
- **AE 自动合成下单**：材料审查页内置一键下单接口，对缺失部件直接发起 ME 自动合成，等待期间可自由返回世界继续操作。
- **隐私与分享安全**：区分私用蓝图与公开分享蓝图，导出分享时自动核查并剥离敏感坐标、玩家身份与私有网络配置；剪切暂存严格绑定原存档，不会上传泄露。
- **领地权限与安全回收**：支持领地保护与服务端施工回执核验，异常中断时可安全回收已扣材料与暂存状态。

---

## 许可与来源

代码采用 [AGPLv3](LICENSE) 及[合理附加条款](AGPL-ADDITIONAL-TERMS.zh-CN.md)，指定独立素材采用 [CC BY-NC-ND 4.0](ASSET-LICENSE.zh-CN.md)。两项许可自 v0.3.21 起分别适用，既有有效授权不受影响。[署名、第三方例外与合规声明](NOTICE.zh-CN.md) · [素材范围](LICENSES/asset-scope.json)

猫猫蓝图源自 [GT-Interesting-Thing](https://github.com/MIAOKATZE/GT-Interesting-Thing)，现由 GTMB 独立维护。感谢 Nxer 及团建服玩家提供蓝图作品与实拍图。

[社区扩展与公开 API](API.md) · [版本记录](https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases)
