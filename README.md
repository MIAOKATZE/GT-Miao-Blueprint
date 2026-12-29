English · [简体中文](./README.zh-CN.md)

<p align="center">
  <a href="README/GTMB.png"><img src="README/GTMB.png" width="640" alt="GT-Miao-Blueprint"></a>
</p>

<h1 align="center">GT-Miao-Blueprint</h1>
<p align="center"><strong><em>GTMB · Isometric Editing, Multiblock Projection, Text/Image Blueprints &amp; Survival Construction for GTNH</em></strong></p>

<p align="center">
  <a href="LICENSE"><img alt="License AGPL-3.0" src="https://img.shields.io/badge/License-AGPL--3.0-blue.svg"></a>
  <img alt="Minecraft 1.7.10" src="https://img.shields.io/badge/Minecraft-1.7.10-blue.svg">
  <img alt="Forge 10.13.4.1614" src="https://img.shields.io/badge/Forge-10.13.4.1614-blue.svg">
  <img alt="GTMB Latest Release" src="https://img.shields.io/github/v/release/MIAOKATZE/GT-Miao-Blueprint?label=GTMB&amp;color=green">
  <a href="https://github.com/GTNewHorizons/GT-New-Horizons-Modpack"><img alt="GTNH 2.9.0-2.9.3" src="https://img.shields.io/badge/GTNH-2.9.0--2.9.3-orange.svg"></a>
</p>

<p align="center">
  <a href="https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases/latest">Latest Release</a> ·
  <a href="https://miaokatze.com/en/guide/gtmb">Wiki</a> ·
  <a href="https://miaokatze.com/en/blueprints">Blueprint Gallery</a> ·
  <a href="API.md">Public API</a>
</p>

## Basic Information

| Item | Details |
| --- | --- |
| **Source version** | [`v1.0.48`](https://github.com/MIAOKATZE/GT-Miao-Blueprint/tree/v1.0.48) |
| **Target Modpack** | GTNH **2.9.0–2.9.3** (tested on **2.9.3**, 2.9.0–2.9.2 statically verified) |
| **Minecraft / Forge** | Minecraft **1.7.10** · Forge **10.13.4.1614** |
| **Environment** | Client and server |
| **Required Dependencies** | **[MIAOKATZE Core 1.0.35+](https://github.com/MIAOKATZE/MIAOKATZE-Core)**, GregTech, StructureLib, Applied Energistics 2, GTNHLib, ModularUI, ModularUI2 |
| **Optional Integrations** | [GT-Interesting-Thing (GTIT)](https://github.com/MIAOKATZE/GT-Interesting-Thing) (exchangeable in the Neko Vending Machine), **BetterQuesting** (34 quests) |

---

## The projector and its three modes

<p align="center">
  <a href="README/items/neko_hologram_projector.webp"><img src="README/items/neko_hologram_projector.webp" height="68" alt="Neko Blueprint Hologram Projector"></a>&nbsp;&nbsp;&nbsp;&nbsp;
  <a href="README/items/decoration_voucher.webp"><img src="README/items/decoration_voucher.webp" height="68" alt="Neko Decoration Voucher"></a><br>
  <em>Neko Blueprint Hologram Projector · Neko Decoration Voucher</em>
</p>

**GT-Miao-Blueprint (GTMB)** brings multiblock design, factory planning and survival construction into one hologram projector. Its previews compare a plan with the world block by block, from a single Electric Blast Furnace to an entire base.

| Mode | Purpose |
| --- | --- |
| **Blueprint** | Captures builds, edits multiblocks and checks materials for new construction or retrofits. |
| **Cut** | Stores a selection with its machine settings and inventories for relocation or restoration. |
| **Demolition** | Dismantles a selection from the top down and routes drops to a chosen destination. |

<p align="center">
  <a href="README/scenes/campus.png"><img src="README/scenes/campus.png" width="840" alt="Site layout and roads (main base blueprint by Nxer)"></a><br>
  <em>Site layout and roads (main base blueprint by Nxer)</em>
</p>

## Area blueprints and isometric view

First-person and isometric views share the same projection. An independent inset keeps the wider site in view during close work. The orthographic camera shows the footprint against roads and chunk boundaries, while X-ray slices reveal machinery, pipes and cables behind walls.

Open the **gear in the upper right** to change the placement view, automatic cutaway, material sources and recovery destination. When terrain or a broad ceiling blocks the player and the surrounding area, the camera cuts across the entire view at one height. In a small room only the roof fades. You can limit this to terrain or turn it off. **X** takes over with a manual world slice. **Shift+X** resumes automatic cutaways.

The projection panel has a separate **blueprint layer ruler**. Drag it or scroll over it to fade higher layers. Click the layer mode to isolate the selected layer, or **All** to restore the full blueprint.

<p align="center">
  <a href="README/scenes/large-first.png"><img src="README/scenes/large-first.png" width="48%" alt="Multi-chunk projection"></a>
  <a href="README/scenes/large-slice.png"><img src="README/scenes/large-slice.png" width="48%" alt="Interior layout in X-ray view"></a><br>
  <em>Multi-chunk projection · Interior layout in X-ray view</em>
</p>

<p align="center">
  <a href="README/scenes/small-first.png"><img src="README/scenes/small-first.png" width="48%" alt="First-person placement"></a>
  <a href="README/scenes/small-iso.png"><img src="README/scenes/small-iso.png" width="48%" alt="The same projection in isometric view"></a><br>
  <em>First-person placement · The same projection in isometric view</em>
</p>

- **Compound selections** combine boxes and polygons to follow an irregular building or leave a production line untouched. They support addition, subtraction, overlap removal, undo and redo.
- **3D editing** includes multi-selection, marquee selection, cut and copy, movement along each axis, horizontal and vertical rotation, and bulk block or material replacement.
- **Grouped layouts** support up to **eight** instances of a verifiable, unsealed local blueprint, including the original. Groups move, rotate, align at even intervals and snap to edges. Rulers show dimensions and chunk spans. Each instance tracks its own materials and construction progress.

## Multiblock structures and hatches

The MUI2 workbench lists controllers by category and name and can inspect an installed machine. An in-place projection follows the controller’s position and facing, distinguishes missing blocks from conflicts and unresolved cells, and lists the materials needed for a retrofit.

<p align="center">
  <a href="README/ui/controller-picker-zh.png"><img src="README/ui/controller-picker-zh.png" width="840" alt="Multiblock controllers"></a><br>
  <em>Multiblock controllers</em>
</p>

### Structure channels

Component channels can inherit the main tier or use independent settings. On the Electric Blast Furnace, the heating coil channel covers **16 blocks** across two rings. The preview shows the material and highlights every affected position.

<p align="center">
  <a href="README/scenes/coil.png"><img src="README/scenes/coil.png" width="840" alt="Heating coil options for the Electric Blast Furnace"></a><br>
  <em>Heating coil options for the Electric Blast Furnace</em>
</p>

### In-world projection editing in event mode

In first person, clicking a position on a locked projection lets players replace or clear a hatch or bus. A compatible component held in hand can be applied directly to that position. In isometric view, the inventory and **36-slot hatch tray** support repeated replacements. Edits appear in the projection before construction changes the machine.

<p align="center">
  <a href="README/scenes/world-hatch.png"><img src="README/scenes/world-hatch.png" width="840" alt="Hatch selection and facing on the Electric Blast Furnace projection"></a><br>
  <em>Hatch selection and facing on the Electric Blast Furnace projection</em>
</p>

### Hatches, buses and presets

Filters group hatches and buses by function, including ME input, steam output and wireless links. Individual positions support facing changes and replacements from inventory. Batch edits check model and facing compatibility and preserve each facing. Up to **64 presets** store recurring layouts, each with up to **512 hatches and buses** across **128 types**.

<p align="center">
  <a href="README/scenes/hatches.png"><img src="README/scenes/hatches.png" width="48%" alt="Bulk hatch replacement"></a>
  <a href="README/scenes/furnace.png"><img src="README/scenes/furnace.png" width="48%" alt="Preserved hatch facings"></a><br>
  <em>Bulk hatch replacement · Preserved hatch facings</em>
</p>

## Relocation and demolition

**Cut storage** holds up to **64 entries** per player per save. Each entry has a 3D preview and retains block entity data, machine settings and inventories. Pasting overwrites the destination even where the cut contains air. A successful paste or restoration consumes the entry.

<p align="center">
  <a href="README/scenes/storage.png"><img src="README/scenes/storage.png" width="840" alt="Stored cuts and 3D preview"></a><br>
  <em>Stored cuts and 3D preview</em>
</p>

<p align="center">
  <a href="README/scenes/original.png"><img src="README/scenes/original.png" width="48%" alt="Before relocation"></a>
  <a href="README/scenes/relocated.png"><img src="README/scenes/relocated.png" width="48%" alt="Orange module moved to the opposite end of the row"></a><br>
  <em>Before relocation · Orange module moved to the opposite end of the row</em>
</p>

**Demolition** leaves unbreakable blocks in place. Drops go to the player inventory, a backpack or an AE network. A disconnected network pauses the job and holds undelivered items. Remaining work can be cancelled.

<p align="center">
  <a href="README/scenes/destination.png"><img src="README/scenes/destination.png" width="48%" alt="Drop destination"></a>
  <a href="README/scenes/salvaged.png"><img src="README/scenes/salvaged.png" width="48%" alt="Adjacent module left intact"></a><br>
  <em>Drop destination · Adjacent module left intact</em>
</p>

## Materials and survival construction

- **Supply and crafting** account for items in the player inventory, adjacent containers and the linked ME network. The bill lists shortages and substitutes, with AE2 crafting requests for missing craftable items.
- **Neko Decoration Vouchers** cover eligible decorative materials. Machines, pipes, fluids and energy still count toward the full cost.
- **Construction feedback** follows server checks for permissions and materials. Animation starts on acceptance, blocked positions are marked, and the camera stays in place between builds. Transaction records support recovery of materials or stored cuts after interruptions.

## Text, images and the blueprint library

LittleTiles microblocks turn lettering and pixel art into signs, logos and three-dimensional decorations. Text supports custom fonts, sizes, colours and layout. Both text and image blueprints can be saved and moved with the building.

<p align="center">
  <a href="README/ui/lettering-zh.png"><img src="README/ui/lettering-zh.png" width="48%" alt="Text blueprints"></a>
  <a href="README/ui/picture-zh.png"><img src="README/ui/picture-zh.png" width="48%" alt="Image blueprints"></a><br>
  <em>Text blueprints · Image blueprints</em>
</p>

The library supports local collections, 3D previews and server sharing. Public exports filter out sensitive coordinates, player identities and private network settings. Stored cuts stay separate in the original save.

## BetterQuesting

<p align="center">
  <a href="README/quests/main-en.webp"><img src="README/quests/main-en.webp" width="100%" alt="Miao Blueprint · 34 quests"></a><br>
  <em>Miao Blueprint · 34 quests</em>
</p>

## Developer testing

Maintainers use regular JARs with the private suite in `MiaoTestLab/README.md`. Linux sessions support script hot reload. Resubmit edits without restarting the client or server. Capture frames on demand and verify changes independently from a clean starting state.

## License &amp; Origin

Code is licensed under [AGPLv3](LICENSE) with [reasonable additional terms](AGPL-ADDITIONAL-TERMS.md); designated standalone assets are licensed under [CC BY-NC-ND 4.0](ASSET-LICENSE.md). Both licenses apply separately starting from v0.3.21; existing valid grants remain unaffected. [Attribution, Third-Party Exceptions &amp; Compliance Notice](NOTICE.md) · [Asset Scope](LICENSES/asset-scope.json)

GT-Miao-Blueprint originated in [GT-Interesting-Thing](https://github.com/MIAOKATZE/GT-Interesting-Thing) and is now maintained independently.

[Community Extensions &amp; Public API](API.md) · [Release History](https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases)
