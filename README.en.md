[简体中文](./README.md) · English

<p align="center">
  <a href="README/GTMB.png"><img src="README/GTMB.png" width="640" alt="GT-Miao-Blueprint GTMB"></a>
</p>

<h1 align="center">GT-Miao-Blueprint</h1>
<p align="center"><strong><em>Structure previews, isometric editing, blueprint sharing &amp; material-checked building for GTNH</em></strong></p>

<p align="center">
  <a href="LICENSE"><img alt="Code license AGPL-3.0" src="https://img.shields.io/badge/License-AGPL--3.0-blue.svg"></a>
  <img alt="Minecraft 1.7.10" src="https://img.shields.io/badge/Minecraft-1.7.10-blue.svg">
  <img alt="Forge 10.13.4.1614" src="https://img.shields.io/badge/Forge-10.13.4.1614-blue.svg">
  <img alt="GTMB latest release" src="https://img.shields.io/github/v/release/MIAOKATZE/GT-Miao-Blueprint?label=GTMB&amp;color=green">
  <a href="https://github.com/GTNewHorizons/GT-New-Horizons-Modpack"><img alt="GTNH 2.9.0-2.9.3" src="https://img.shields.io/badge/GTNH-2.9.0--2.9.3-orange.svg"></a>
  <a href="https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases"><img alt="Downloads" src="https://img.shields.io/badge/Downloads-Releases-green.svg"></a>
</p>

<p align="center">
  <a href="https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases/tag/v1.0.25">Download v1.0.25</a> ·
  <a href="https://miaokatze.com/guide/gtmb">Wiki (ZH)</a> ·
  <a href="https://miaokatze.com/blueprints">Blueprint Site</a> ·
  <a href="API.md">Public API</a>
</p>

## Overview

**GT-Miao-Blueprint (GTMB)** brings GTNH multiblock structure previews, region blueprint import, **isometric 3D editing &amp; selection**, text/picture blueprints, AE-backed material review, and queued cut-and-move into a single **Neko Blueprint Hologram Projector**.

| Projector Mode | Core Capabilities | Typical Use |
| --- | --- | --- |
| **Blueprint** | Import controllers or select regions, isometric selection/placement, 3D editing, material review &amp; survival building | Preview lines, build from blueprints, share designs |
| **Cut** | Queue up to **64** cuts per player/save while preserving machine data &amp; inventories | Relocate machines or whole sections |
| **Demolish** | Safely clear selected regions and recover drops | Tear down old lines |

**How to Get**: Shapeless craft `1 StructureLib Hologram Projector` → `1 Neko Blueprint Hologram Projector`. With compatible GTIT installed, it can also be traded for **1 ordinary Neko Coin** at the Neko Vending Machine.

## Isometric View: Selection, Slicing &amp; Placement

**Isometric view** is the signature workflow of GTMB: select irregular footprints, slice through walls and ceilings, align placement height and rotation, and review materials without scaffolding.

<table>
  <tr>
    <td align="center" width="50%"><a href="README/screenshots/20261025/isometric-selection.png"><img src="README/screenshots/20261025/isometric-selection.png" width="100%" alt="Isometric Selection"></a><br><sub><b>Isometric Selection</b> · `Ctrl+LMB/RMB` corners, `Shift+LMB` confirm</sub></td>
    <td align="center" width="50%"><a href="README/screenshots/20261025/isometric-placement.png"><img src="README/screenshots/20261025/isometric-placement.png" width="100%" alt="Isometric Placement"></a><br><sub><b>Isometric Placement</b> · Align pose &amp; height, LMB to lock &amp; confirm</sub></td>
  </tr>
  <tr>
    <td align="center" width="50%"><a href="README/screenshots/20261025/polygon-selection.png"><img src="README/screenshots/20261025/polygon-selection.png" width="100%" alt="Polygon Selection"></a><br><sub><b>Polygon Selection</b> · Follow outer walls, skip courtyards</sub></td>
    <td align="center" width="50%"><a href="README/screenshots/20261025/xray-slicing.png"><img src="README/screenshots/20261025/xray-slicing.png" width="100%" alt="X-Ray Slicing"></a><br><sub><b>X-Ray Slicing</b> · Inspect interior machines &amp; pipes layer by layer</sub></td>
  </tr>
</table>

<table>
  <tr>
    <td align="center" width="50%"><a href="README/screenshots/20261025/selection-guidance.png"><img src="README/screenshots/20261025/selection-guidance.png" width="100%" alt="Selection Guidance"></a><br><sub><b>Selection Guidance</b> · Live prompts for add, subtract &amp; merge</sub></td>
    <td align="center" width="50%"><a href="README/screenshots/20261025/material-review.png"><img src="README/screenshots/20261025/material-review.png" width="100%" alt="Material Review"></a><br><sub><b>Material Review</b> · Check inventory, chests &amp; ME stock; order missing parts</sub></td>
  </tr>
</table>

## Real Blueprint Showcase

Real player builds imported into the GTMB blueprint library — in-world photos on the left, matching isometric previews on the right:

<table>
  <tr>
    <td align="center" width="60%"><a href="README/blueprints/tech-base.png"><img src="README/blueprints/tech-base.png" width="100%" alt="Minimalist Tech Base"></a><br><sub><b>Minimalist Tech Base (Quarter Floor)</b> · by Nxer</sub></td>
    <td align="center" width="40%"><a href="README/blueprints/tech-base-iso.png"><img src="README/blueprints/tech-base-iso.png" width="220" alt="Tech Base Isometric Preview"></a><br><sub>Isometric preview</sub></td>
  </tr>
  <tr>
    <td align="center" width="60%"><a href="README/blueprints/tech-living-room.png"><img src="README/blueprints/tech-living-room.png" width="100%" alt="Minimalist Tech Living Room"></a><br><sub><b>Minimalist Tech Living Room</b> · by Nxer</sub></td>
    <td align="center" width="40%"><a href="README/blueprints/tech-living-room-iso.png"><img src="README/blueprints/tech-living-room-iso.png" width="220" alt="Living Room Isometric Preview"></a><br><sub>Isometric preview</sub></td>
  </tr>
  <tr>
    <td align="center" width="60%"><a href="README/blueprints/cherry-tree.png"><img src="README/blueprints/cherry-tree.png" width="100%" alt="Cherry Blossom Tree"></a><br><sub><b>Cherry Blossom Tree</b> · Nxer Community Server</sub></td>
    <td align="center" width="40%"><a href="README/blueprints/cherry-tree-iso.png"><img src="README/blueprints/cherry-tree-iso.png" width="220" alt="Cherry Blossom Tree Isometric Preview"></a><br><sub>Isometric preview</sub></td>
  </tr>
  <tr>
    <td align="center" width="60%"><a href="README/blueprints/mini-forge.png"><img src="README/blueprints/mini-forge.png" width="100%" alt="Transdimensional Mini Forge"></a><br><sub><b>Transdimensional Mini Forge</b> · Nxer Community Server</sub></td>
    <td align="center" width="40%"><a href="README/blueprints/mini-forge-iso.png"><img src="README/blueprints/mini-forge-iso.png" width="220" alt="Mini Forge Isometric Preview"></a><br><sub>Isometric preview</sub></td>
  </tr>
</table>

<p align="center">
  Browse and share more community builds on the <a href="https://miaokatze.com/blueprints">Miao Blueprint Site</a>.
</p>

## Workspaces, Text/Image Blueprints &amp; Materials

Right-click with the projector to open the workspace and switch between **Blueprint**, **Cut**, and **Projection**. Toolbars are collapsible and include a built-in tutorial.

<table>
  <tr>
    <td align="center" width="33%"><a href="README/screenshots/20261025/blueprint-workspace.png"><img src="README/screenshots/20261025/blueprint-workspace.png" width="100%" alt="Blueprint Workspace"></a><br><sub><b>Blueprint Workspace</b><br>Library, properties &amp; export</sub></td>
    <td align="center" width="33%"><a href="README/screenshots/20261025/cut-workspace.png"><img src="README/screenshots/20261025/cut-workspace.png" width="100%" alt="Cut Workspace"></a><br><sub><b>Cut Workspace</b><br>Up to 64 queued cuts</sub></td>
    <td align="center" width="33%"><a href="README/screenshots/20261025/projection-workspace.png"><img src="README/screenshots/20261025/projection-workspace.png" width="100%" alt="Projection Workspace"></a><br><sub><b>Projection Workspace</b><br>Multiblock preview &amp; alignment</sub></td>
  </tr>
</table>

### Text &amp; Picture Blueprints

Convert **signage text** and **pixel images** into LittleTiles blueprints that move right along with your base.

<table>
  <tr>
    <td align="center" width="50%"><a href="README/screenshots/20261025/text-editor.png"><img src="README/screenshots/20261025/text-editor.png" width="100%" alt="Text to Blueprint"></a><br><sub><b>Text to Blueprint</b> · Custom fonts, sizing &amp; layout</sub></td>
    <td align="center" width="50%"><a href="README/screenshots/20261025/picture-editor.png"><img src="README/screenshots/20261025/picture-editor.png" width="100%" alt="Picture to Blueprint"></a><br><sub><b>Picture to Blueprint</b> · Pixel art &amp; signs saved as blueprints</sub></td>
  </tr>
</table>

### Material Supply &amp; Decoration Voucher

<table>
  <tr>
    <td align="center" width="25%"><a href="README/items/neko_hologram_projector.webp"><img src="README/items/neko_hologram_projector.webp" width="72" alt="Neko Blueprint Hologram Projector"></a><br><sub><b>Hologram Projector</b><br>Blueprint / Cut / Demolish</sub></td>
    <td align="center" width="25%"><a href="README/items/decoration_voucher.webp"><img src="README/items/decoration_voucher.webp" width="72" alt="Miao Decoration Voucher"></a><br><sub><b>Decoration Voucher</b><br>Offsets eligible decor blocks</sub></td>
    <td align="center" width="50%" align="left">
      <sub>
        • <b>Material Sources</b>: Reads inventory, containers, and linked ME networks.<br>
        • <b>AE Autocrafting</b>: Request missing parts directly from the review dialog and return to the world while waiting.<br>
        • <b>Cost Policy</b>: Vouchers offset eligible decorative blocks only; industrial parts, inventories, fluids, and energy are counted in full.<br>
        • <b>Privacy</b>: Private and shared blueprints review identity, coordinates, and network settings separately; cut queues stay bound to the world.
      </sub>
    </td>
  </tr>
</table>

## Quick Start

| Step | Action |
| --- | --- |
| **1. Import** | Right-click with the projector to open the workspace; import a controller structure or select a region |
| **2. Edit** | Adjust structure properties, review private/shared settings, and save to the library |
| **3. Position** | Select a blueprint to preview in-world and adjust pose; RMB locks in normal view, LMB in isometric view |
| **4. Build** | RMB again (or LMB in isometric) to review materials; resolve missing stock and confirm (`Esc` cancels) |

> Confirm actual completion from the server chat receipt. Check chat messages (coordinates, claim protection) and dialog blockers if construction is prevented.

## Controls &amp; Admin Commands

| Action | Normal View | Isometric View |
| --- | --- | --- |
| **Set Selection Corners** | LMB corner 1, RMB corner 2 (`Alt+RMB` floating corner 2) | `Ctrl+LMB` corner 1, `Ctrl+RMB` corner 2 |
| **Confirm Selection / Cut** | `Shift+RMB` on a complete selection | `Shift+LMB` |
| **Add / Subtract / Merge** | `Z` add, `Alt+Z` subtract, `Shift+Z` merge | Same |
| **Polygon Selection** | Bind `C` in Controls: LMB points, click first point to close, click block for height, `V` finish | Same |
| **Undo / Redo / Move** | `Ctrl+Z` / `Ctrl+Y` / `Delete` / arrows to shift / `Alt+Up/Down` height | Same |
| **Pose &amp; Rotation** | `R` (Y axis), `Ctrl+R` (X axis), `Alt+R` pose panel | `R` controls camera |
| **Stored Cuts** | `Ctrl+Shift+RMB` outside selection; `Alt+A/D` cycle; `Esc` exits | Same |

**OP 4 Admin Commands**: `/gtmb restart` (resets runtime queues while keeping placed blocks, recovery queues, and cuts), `/gtmb recovery <player>` (inspects pending construction journals), `/gtmblibrary` (server library bandwidth &amp; quota).

## Download &amp; Requirements

[GTMB v1.0.25](https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases/tag/v1.0.25) · [Latest Release](https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases/latest) · [Wiki (ZH)](https://miaokatze.com/guide/gtmb)

| Requirement | Version / Notes |
| --- | --- |
| **Target Pack** | GTNH **2.9.0–2.9.3** (tested on **2.9.3**; 2.9.0–2.9.2 statically verified) |
| **Game &amp; Loader** | Minecraft **1.7.10** · Forge **10.13.4.1614** |
| **Install On** | **Both client and server** |
| **Required Mods** | [MIAOKATZE Core](https://github.com/MIAOKATZE/MIAOKATZE-Core) **1.0.9** (min), GregTech, StructureLib, Applied Energistics 2, GTNHLib, ModularUI, ModularUI2 |
| **Optional** | **GTIT** (adds Neko Coin exchange for the projector) |

> Install the regular runtime JARs `gtmb-v1.0.25.jar` and `miaokatzecore-v1.0.9.jar` (never `-dev.jar` or `-sources.jar`).

## License &amp; Origins

Code is licensed under [AGPLv3](LICENSE) with [reasonable additional terms](AGPL-ADDITIONAL-TERMS.md). Designated independent assets are licensed under [CC BY-NC-ND 4.0](ASSET-LICENSE.md). Applies from v0.3.21. See [NOTICE](NOTICE.md) and [asset-scope.json](LICENSES/asset-scope.json).

Originated in [GT-Interesting-Thing](https://github.com/MIAOKATZE/GT-Interesting-Thing) and independently maintained as GTMB. Thanks to Nxer and community server players for the showcase blueprints.

[Public API](API.md) · [Releases](https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases)
