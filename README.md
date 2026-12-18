简体中文 · [English](./README.en.md)

<p align="center">
  <a href="README/GTMB.png"><img src="README/GTMB.png" width="640" alt="猫猫蓝图 GTMB"></a>
</p>

<h1 align="center">GT-Miao-Blueprint</h1>
<p align="center"><strong><em>猫猫蓝图 · GTNH 结构预览、等距编辑、蓝图共享与材料施工模组</em></strong></p>

<p align="center">
  <a href="LICENSE"><img alt="代码许可 AGPL-3.0" src="https://img.shields.io/badge/License-AGPL--3.0-blue.svg"></a>
  <img alt="Minecraft 1.7.10" src="https://img.shields.io/badge/Minecraft-1.7.10-blue.svg">
  <img alt="Forge 10.13.4.1614" src="https://img.shields.io/badge/Forge-10.13.4.1614-blue.svg">
  <img alt="GTMB 最新版本" src="https://img.shields.io/github/v/release/MIAOKATZE/GT-Miao-Blueprint?label=GTMB&amp;color=green">
  <a href="https://github.com/GTNewHorizons/GT-New-Horizons-Modpack"><img alt="GTNH 2.9.0-2.9.3" src="https://img.shields.io/badge/GTNH-2.9.0--2.9.3-orange.svg"></a>
  <a href="https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases"><img alt="版本下载" src="https://img.shields.io/badge/Downloads-Releases-green.svg"></a>
</p>

<p align="center">
  <a href="https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases/tag/v1.0.25">下载 v1.0.25</a> ·
  <a href="https://miaokatze.com/guide/gtmb">中文 Wiki</a> ·
  <a href="https://miaokatze.com/blueprints">蓝图站</a> ·
  <a href="API.md">公开 API</a>
</p>

## 模组简介

**GT-Miao-Blueprint (GTMB)** 将 GTNH 多方块结构投影、区域蓝图导入、**等距视角三维编辑与框选**、图文蓝图、材料核对/AE 自动下单与连续剪切搬迁整合进同一把**猫猫蓝图全息投影仪**。

| 投影仪档位 | 核心能力 | 常见用途 |
| --- | --- | --- |
| **蓝图模式** | 导入多方块控制器或框选区域、等距视角选区/落位、三维编辑、材料审查与生存施工 | 预览产线、照蓝图建造、分享设计 |
| **剪切模式** | 保留机器数据与库存连续剪切，进入独立暂存队列（每玩家/存档最多 **64 项**） | 整机或整片厂区搬家 |
| **拆除模式** | 框选后按规则安全拆除并回收物品 | 清理旧产线与腾出场地 |

**获取方式**：无序合成 `1 个 StructureLib 多方块结构全息投影仪` → `1 个猫猫蓝图全息投影仪`；同装兼容版本 GTIT 时，也可在猫猫售货机用 **1 枚普通猫猫币**兑换。

## 等距视角：选区、切片与落位

GTMB 的核心特色是**等距视角**操作：不需要搭脚手架或反复切换视角，即可在清晰的正交等距视图中完成多边形选区、透视切片、落位对齐与材料审查。

<table>
  <tr>
    <td align="center" width="50%"><a href="README/screenshots/20261025/isometric-selection.png"><img src="README/screenshots/20261025/isometric-selection.png" width="100%" alt="等距视角选区"></a><br><sub><b>等距视角选区</b> · `Ctrl+左/右` 固定两点，`Shift+左` 确认</sub></td>
    <td align="center" width="50%"><a href="README/screenshots/20261025/isometric-placement.png"><img src="README/screenshots/20261025/isometric-placement.png" width="100%" alt="等距视角落位"></a><br><sub><b>等距视角落位</b> · 俯视对齐朝向与高度，左键锁定并确认</sub></td>
  </tr>
  <tr>
    <td align="center" width="50%"><a href="README/screenshots/20261025/polygon-selection.png"><img src="README/screenshots/20261025/polygon-selection.png" width="100%" alt="多边形选区"></a><br><sub><b>连续多边形选区</b> · 沿外墙转弯、绕开中庭</sub></td>
    <td align="center" width="50%"><a href="README/screenshots/20261025/xray-slicing.png"><img src="README/screenshots/20261025/xray-slicing.png" width="100%" alt="透视切片"></a><br><sub><b>透视切片</b> · 分层查看内部机器与管道结构</sub></td>
  </tr>
</table>

<table>
  <tr>
    <td align="center" width="50%"><a href="README/screenshots/20261025/selection-guidance.png"><img src="README/screenshots/20261025/selection-guidance.png" width="100%" alt="选区引导"></a><br><sub><b>选区引导</b> · 实时提示加选、减选与合并操作</sub></td>
    <td align="center" width="50%"><a href="README/screenshots/20261025/material-review.png"><img src="README/screenshots/20261025/material-review.png" width="100%" alt="材料审查"></a><br><sub><b>材料审查</b> · 自动核对背包、容器与 ME 库存，缺料一键下单</sub></td>
  </tr>
</table>

## 真实蓝图展示

以下为玩家实造并导入 GTMB 蓝图库的真实作品，左侧为游戏实拍图，右侧为对应的等距预览图：

<table>
  <tr>
    <td align="center" width="60%"><a href="README/blueprints/tech-base.png"><img src="README/blueprints/tech-base.png" width="100%" alt="简约科技风主基地实拍"></a><br><sub><b>简约科技风主基地（四分之一单层）</b> · Nxer 制作</sub></td>
    <td align="center" width="40%"><a href="README/blueprints/tech-base-iso.png"><img src="README/blueprints/tech-base-iso.png" width="220" alt="简约科技风主基地等距预览"></a><br><sub>等距预览图</sub></td>
  </tr>
  <tr>
    <td align="center" width="60%"><a href="README/blueprints/tech-living-room.png"><img src="README/blueprints/tech-living-room.png" width="100%" alt="简约科技风客厅实拍"></a><br><sub><b>简约科技风客厅</b> · Nxer 制作</sub></td>
    <td align="center" width="40%"><a href="README/blueprints/tech-living-room-iso.png"><img src="README/blueprints/tech-living-room-iso.png" width="220" alt="简约科技风客厅等距预览"></a><br><sub>等距预览图</sub></td>
  </tr>
  <tr>
    <td align="center" width="60%"><a href="README/blueprints/cherry-tree.png"><img src="README/blueprints/cherry-tree.png" width="100%" alt="樱花树实拍"></a><br><sub><b>樱花树</b> · Nxer 团建服</sub></td>
    <td align="center" width="40%"><a href="README/blueprints/cherry-tree-iso.png"><img src="README/blueprints/cherry-tree-iso.png" width="220" alt="樱花树等距预览"></a><br><sub>等距预览图</sub></td>
  </tr>
  <tr>
    <td align="center" width="60%"><a href="README/blueprints/mini-forge.png"><img src="README/blueprints/mini-forge.png" width="100%" alt="超维度迷你锻炉实拍"></a><br><sub><b>超维度迷你锻炉</b> · Nxer 团建服</sub></td>
    <td align="center" width="40%"><a href="README/blueprints/mini-forge-iso.png"><img src="README/blueprints/mini-forge-iso.png" width="220" alt="超维度迷你锻炉等距预览"></a><br><sub>等距预览图</sub></td>
  </tr>
</table>

<p align="center">
  更多社区蓝图可前往 <a href="https://miaokatze.com/blueprints">喵猫蓝图站</a> 浏览、收藏与分享。
</p>

## 工作区、图文蓝图与施工规则

手持投影仪右键打开工作台，可在**蓝图、剪切、投影**三个工作区之间切换。工具栏支持折叠，并提供内置图文教学。

<table>
  <tr>
    <td align="center" width="33%"><a href="README/screenshots/20261025/blueprint-workspace.png"><img src="README/screenshots/20261025/blueprint-workspace.png" width="100%" alt="蓝图工作区"></a><br><sub><b>蓝图工作区</b><br>管理蓝图库、属性与导出</sub></td>
    <td align="center" width="33%"><a href="README/screenshots/20261025/cut-workspace.png"><img src="README/screenshots/20261025/cut-workspace.png" width="100%" alt="剪切工作区"></a><br><sub><b>剪切工作区</b><br>最多 64 项独立暂存队列</sub></td>
    <td align="center" width="33%"><a href="README/screenshots/20261025/projection-workspace.png"><img src="README/screenshots/20261025/projection-workspace.png" width="100%" alt="投影工作区"></a><br><sub><b>投影工作区</b><br>多方块结构预览与定位</sub></td>
  </tr>
</table>

### 文字转蓝图与图片转蓝图

支持将**文字标牌**与**像素图片**转为 LittleTiles 小瓷砖蓝图，直接随厂房保存与搬迁。

<table>
  <tr>
    <td align="center" width="50%"><a href="README/screenshots/20261025/text-editor.png"><img src="README/screenshots/20261025/text-editor.png" width="100%" alt="文字转蓝图编辑器"></a><br><sub><b>文字转蓝图</b> · 自定义字体、字号与排版</sub></td>
    <td align="center" width="50%"><a href="README/screenshots/20261025/picture-editor.png"><img src="README/screenshots/20261025/picture-editor.png" width="100%" alt="图片转蓝图编辑器"></a><br><sub><b>图片转蓝图</b> · 像素画与招牌直接入库</sub></td>
  </tr>
</table>

### 材料供料与装饰抵用券

<table>
  <tr>
    <td align="center" width="25%"><a href="README/items/neko_hologram_projector.webp"><img src="README/items/neko_hologram_projector.webp" width="72" alt="猫猫蓝图全息投影仪"></a><br><sub><b>全息投影仪</b><br>蓝图 / 剪切 / 拆除</sub></td>
    <td align="center" width="25%"><a href="README/items/decoration_voucher.webp"><img src="README/items/decoration_voucher.webp" width="72" alt="猫猫装饰抵用券"></a><br><sub><b>猫猫装饰抵用券</b><br>抵扣部分建筑装饰用料</sub></td>
    <td align="center" width="50%" align="left">
      <sub>
        • <b>生存供料</b>：自动读取背包、容器与已绑定 ME 网络。<br>
        • <b>AE 自动合成</b>：缺料时可在材料确认页一键下单，等待期间可返回世界继续操作。<br>
        • <b>计价原则</b>：装饰抵用券仅抵扣建筑装饰方块；工业部件、库存、流体与能量仍按实计。<br>
        • <b>隐私与分享</b>：私用蓝图与分享蓝图分别核对身份、坐标和网络设置；剪切暂存绑定原存档，不会上传。
      </sub>
    </td>
  </tr>
</table>

## 快速上手

| 步骤 | 操作 |
| --- | --- |
| **1. 导入** | 手持投影仪右键打开工作台，对准控制器导入结构，或直接框选区域 |
| **2. 编辑** | 在「属性」修改结构，「蓝图设置」核对自用/分享处理，保存到「蓝图库」 |
| **3. 定位** | 从蓝图库选中蓝图进入世界预览，调整朝向；普通视角右键锁定，等距视角左键锁定 |
| **4. 施工** | 普通视角再右键 / 等距视角左键打开材料审查；处理缺料后确认，`Esc` 取消 |

> 施工完成以服务端聊天回执为准。遇到无法施工/拆除时，先查看聊天坐标、领地权限提示与材料确认页阻塞说明。

## 常用快捷键与管理员命令

| 操作 | 普通视角 | 等距视角 |
| --- | --- | --- |
| **设置选区两点** | 左键点 1，右键点 2（`Alt+右键` 悬空定第二点） | `Ctrl+左键` 点 1，`Ctrl+右键` 点 2 |
| **确认选区 / 剪切** | 选区完整时 `Shift+右键` | `Shift+左键` |
| **加选 / 减选 / 合并** | 完成后 `Z` 加选，`Alt+Z` 减选，`Shift+Z` 合并 | 同左 |
| **连续多边形选区** | 在控制设置绑定 `C`：左键绘点、点首点闭合、再点调高、`V` 完成 | 同左 |
| **撤销 / 重做 / 平移** | `Ctrl+Z` / `Ctrl+Y` / `Delete` / 方向键平移 / `Alt+上下` 调高 | 同左 |
| **姿态与旋转** | `R` 绕 Y 轴、`Ctrl+R` 绕 X 轴、`Alt+R` 姿态面板 | `R` 用于镜头控制 |
| **暂存列表与切换** | 非框选时 `Ctrl+Shift+右键` 打开列表；`Alt+A/D` 切换；`Esc` 退出 | 同左 |

**OP 4 管理员命令**：`/gtmb restart`（安全重置运行时队列，保留已施工方块、回收暂存与剪切记录）、`/gtmb recovery <player>`（核查待核定施工凭据）、`/gtmblibrary`（调整服务器蓝图库限速与配额）。

## 下载与依赖

[GTMB v1.0.25](https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases/tag/v1.0.25) · [最新发布版](https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases/latest) · [中文 Wiki](https://miaokatze.com/guide/gtmb)

| 项目 | 要求 |
| --- | --- |
| **目标整包** | GTNH **2.9.0–2.9.3**（主测 **2.9.3**；2.9.0–2.9.2 经静态兼容核对） |
| **游戏与加载器** | Minecraft **1.7.10** · Forge **10.13.4.1614** |
| **安装位置** | **客户端与服务端均需安装** |
| **必需前置** | [MIAOKATZE Core](https://github.com/MIAOKATZE/MIAOKATZE-Core) **1.0.9**（最低），以及 GregTech、StructureLib、Applied Energistics 2、GTNHLib、ModularUI、ModularUI2 |
| **可选联动** | **GTIT**（兼容版本提供猫猫售货机兑换投影仪） |

> 安装时请使用普通运行包 `gtmb-v1.0.25.jar` 与 `miaokatzecore-v1.0.9.jar`（切勿放入 `-dev.jar` 或 `-sources.jar`）。

## 许可与来源

代码采用 [AGPLv3](LICENSE) 及[合理附加条款](AGPL-ADDITIONAL-TERMS.zh-CN.md)，指定独立素材采用 [CC BY-NC-ND 4.0](ASSET-LICENSE.zh-CN.md)。两项许可自 v0.3.21 起分别适用，既有有效授权不受影响。[署名、第三方例外与合规声明](NOTICE.zh-CN.md) · [素材范围](LICENSES/asset-scope.json)

猫猫蓝图源自 [GT-Interesting-Thing](https://github.com/MIAOKATZE/GT-Interesting-Thing)，现由 GTMB 独立维护。感谢 Nxer 及团建服玩家提供蓝图作品与实拍图。

[社区扩展与公开 API](API.md) · [版本记录](https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases)
