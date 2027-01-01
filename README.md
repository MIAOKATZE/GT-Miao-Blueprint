English · [简体中文](./README.zh-CN.md)　|　[AGPL-3.0](LICENSE) · [CC BY-NC-ND 4.0](LICENSE-CC-BY-NC-ND.txt)

<p align="center">
  <a href="README/GTMB.png"><img src="README/GTMB.png" width="640" alt="GT-Miao-Blueprint"></a>
</p>

<h1 align="center">GT-Miao-Blueprint</h1>
<p align="center"><strong><em>GTMB · Isometric Editing, Multiblock Projection, Text/Image Blueprints &amp; Survival Construction for GTNH</em></strong></p>

<p align="center">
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
| **Source version** | [`v1.0.62`](https://github.com/MIAOKATZE/GT-Miao-Blueprint/tree/v1.0.62) |
| **Target Modpack** | GTNH **2.9.0–2.9.3** (tested on **2.9.3**, 2.9.0–2.9.2 statically verified) |
| **Minecraft / Forge** | Minecraft **1.7.10** · Forge **10.13.4.1614** |
| **Environment** | Client and server |
| **Required Dependencies** | **[MIAOKATZE Core 1.0.46+](https://github.com/MIAOKATZE/MIAOKATZE-Core)**, GregTech, StructureLib, Applied Energistics 2, GTNHLib, ModularUI, ModularUI2 |
| **Optional Integrations** | [GT-Interesting-Thing (GTIT)](https://github.com/MIAOKATZE/GT-Interesting-Thing) (exchangeable in the Neko Vending Machine), **BetterQuesting** (34 quests) |

---

## The projector and its three modes

<p align="center">
  <a href="README/items/neko_hologram_projector.webp"><img src="README/items/neko_hologram_projector.webp" height="68" alt="Neko Blueprint Hologram Projector"></a>&nbsp;&nbsp;&nbsp;&nbsp;
  <a href="README/items/decoration_voucher.webp"><img src="README/items/decoration_voucher.webp" height="68" alt="Miao Decoration Voucher"></a><br>
  <em>Neko Blueprint Hologram Projector · Miao Decoration Voucher</em>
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

Use the **gear** in isometric view to set placement, material sources, recovery and automatic cutaway. Terrain clears across the whole view. Indoors, only the part of the roof blocking your character fades. Press **X** for a manual slice or **Shift+X** to resume automatic cutaway.

<p align="center">
  <a href="README/scenes/cutaway-nether.png"><img src="README/scenes/cutaway-nether.png" width="48%" alt="Full-view cutaway in the Nether"></a>
  <a href="README/scenes/cutaway-roof.png"><img src="README/scenes/cutaway-roof.png" width="48%" alt="Local roof fading"></a><br>
  <em>Full-view cutaway in the Nether · Local roof fading</em>
</p>

Drag or scroll the **blueprint layer ruler** to fade higher layers. Switch to a single layer for precise selection, or click **All** to show the full blueprint.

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

Open **Choose structure** to search for available controllers. To plan a machine before you craft its controller, click **NEI**, search for the machine and drag its controller into the slot. The grey **×0** marks a design template. Click **Load structure** to edit channels and hatches. You'll still need the controller and materials to build it.

Hold the projector and **Shift + right-click** an installed controller to inspect the structure in place. The projection follows the controller's facing and shows only missing blocks. Red outlines mark conflicts and purple outlines mark positions the projector cannot yet verify.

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

Press **M** in the workbench to choose material sources from your inventory, carried containers and linked ME network. In the placement preview for a structure or blueprint, click **Precheck** to check the current design without starting construction.

| Colour | Meaning |
| --- | --- |
| **Red** | Materials are missing. |
| **Orange** | A Miao Decoration Voucher would cover the shortage. Select it to apply the discount. |
| **Green** | You have enough materials with the current settings. |

Precheck lets you order materials for multiple copies at once. At placement, you can order only for the current copy. AE2 requests cover craftable shortages and skip items covered by a selected voucher. Keep the voucher in your main inventory when building in Survival. Machines, pipes, fluids and energy still count toward the full cost.

**If placement encounters a conflict**, check the number of blocks to remove and the drop destination. Choose **Remove and build** to dismantle only the conflicting blocks and build automatically once the site is clear. Blocks that only need turning can be rotated in place. A protected or unbreakable block stops the job and the projector shows its location. **Stopping the job won't restore removed blocks. Creative mode discards drops.**

Construction animations start once the server checks permissions and materials and accepts the job. In first person, press **Esc** to hide a projection while a submitted build continues. During demolition, **Esc** cancels the remaining work. If construction stops partway through, the preview stays open so you can inspect the site. Transaction records support recovery of materials or stored cuts after interruptions.

### AE Order Center

The center opens after you place an order. To reopen it in the world, hold the **Neko Blueprint Hologram Projector** and press **O**. You can rebind this key in Controls. The top HUD shows the shortcut and the number of orders awaiting confirmation. Select an order to see crafting progress and material details. The mouse wheel scrolls one row at a time. AE2 keeps crafting when you close the window.

<p align="center">
  <a href="README/ui/order-center-zh.png"><img src="README/ui/order-center-zh.png" width="840" alt="Crafting progress and material details in the AE Order Center"></a>
</p>

Completed orders stay in **My orders** until you confirm them.

| Action | Result |
| --- | --- |
| **Archive** | Moves the order directly to history. |
| **Recheck** | If you ordered before choosing a site, restore the design and check supplies again. |
| **Teleport back** | If you chose a site, return near the spot where you ordered. The projection locks back into its original position. Hold the projector and **Shift + right-click** to check materials again. |
| **Restore** | With teleportation disabled, return to the original dimension yourself. Restore the locked projection without moving your character. |

**Network** is read-only and lets you see other players' GTMB orders on the same ME network. **History** keeps the latest **99** order records and lets you filter by **All**, **Mine** or **Network**. The client you ordered from temporarily stores the projection until confirmation. Archived orders contain no structure data.

By default, Survival players can return for free, even across dimensions. To disable order teleportation, set `B:allowTeleport` to `false` in the `orders` section of `config/gtmb/server-orders.cfg` and restart the server.

## Text, images and the blueprint library

LittleTiles microblocks turn lettering and pixel art into signs, logos and three-dimensional decorations. Text supports custom fonts, sizes, colours and layout. Both text and image blueprints can be saved and moved with the building.

<p align="center">
  <a href="README/ui/lettering-zh.png"><img src="README/ui/lettering-zh.png" width="48%" alt="Text blueprints"></a>
  <a href="README/ui/picture-zh.png"><img src="README/ui/picture-zh.png" width="48%" alt="Image blueprints"></a><br>
  <em>Text blueprints · Image blueprints</em>
</p>

The library supports local collections, 3D previews and server sharing. Click **Open Folder** in the title bar to open this game instance's `MiaoBlueprints` folder. Public exports filter out sensitive coordinates, player identities and private network settings. Stored cuts stay separate in the original save.

## BetterQuesting

<p align="center">
  <a href="README/quests/main-en.webp"><img src="README/quests/main-en.webp" width="100%" alt="Miao Blueprint · 34 quests"></a><br>
  <em>Miao Blueprint · 34 quests</em>
</p>

## Developer testing

Maintainers use regular JARs with the private suite in `MiaoTestLab/README.md`. Linux sessions support script hot reload. Resubmit edits without restarting the client or server. Capture frames on demand and verify changes independently from a clean starting state.

## License &amp; Origin

Code uses [AGPL-3.0](LICENSE) with [additional terms](AGPL-ADDITIONAL-TERMS.md). Designated independent assets use [CC BY-NC-ND 4.0](LICENSE-CC-BY-NC-ND.txt). See the [asset rules](legal/asset-scope.json), [asset notice](legal/asset-notice.md) and [credits and exceptions](NOTICE.md).

GT-Miao-Blueprint originated in [GT-Interesting-Thing](https://github.com/MIAOKATZE/GT-Interesting-Thing) and is now maintained independently.

[Community Extensions &amp; Public API](API.md) · [Release History](https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases)
