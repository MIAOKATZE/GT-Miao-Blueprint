[简体中文](./README.md) · English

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
  <a href="https://miaokatze.com/guide/gtmb">Wiki (Full Usage Guide)</a> ·
  <a href="https://miaokatze.com/blueprints">Blueprint Gallery</a> ·
  <a href="API.md">Public API</a>
</p>

## Basic Information

| Item | Details |
| --- | --- |
| **Current Version** | `v1.0.37` |
| **Target Modpack** | GTNH **2.9.0–2.9.3** (tested on **2.9.3**; 2.9.0–2.9.2 statically verified) |
| **Minecraft / Forge** | Minecraft **1.7.10** · Forge **10.13.4.1614** |
| **Installation** | Required on **both client and server** (use standard runtime JARs, not `-dev.jar` or `-sources.jar`) |
| **Required Dependencies** | [MIAOKATZE Core](https://github.com/MIAOKATZE/MIAOKATZE-Core) **1.0.19+**, GregTech, StructureLib, Applied Energistics 2, GTNHLib, ModularUI, ModularUI2 |
| **Optional Integration** | [GT-Interesting-Thing (GTIT)](https://github.com/MIAOKATZE/GT-Interesting-Thing) (exchangeable in the Neko Vending Machine) |
| **Usage &amp; Controls** | Keybindings, build steps, and admin commands are documented on the [Wiki](https://miaokatze.com/guide/gtmb) |

---

## Core Items &amp; Three Projector Modes

<p align="center">
  <a href="README/items/neko_hologram_projector.webp"><img src="README/items/neko_hologram_projector.webp" height="68" alt="Neko Blueprint Hologram Projector"></a>&nbsp;&nbsp;&nbsp;&nbsp;
  <a href="README/items/decoration_voucher.webp"><img src="README/items/decoration_voucher.webp" height="68" alt="Neko Decoration Voucher"></a><br>
  <em>Neko Blueprint Hologram Projector · Neko Decoration Voucher</em>
</p>

**GT-Miao-Blueprint (GTMB)** combines GTNH multiblock structure projection, region capture, **isometric 3D editing**, text &amp; image blueprints, material review with AE autocrafting, and NBT-preserving relocation into a single **Neko Blueprint Hologram Projector**:

- **Blueprint Mode**: Import any multiblock controller or capture existing structures, then preview, rotate, edit, verify materials, and construct in survival from normal or isometric view.
- **Cut Mode**: Relocate entire machines or factory sections while preserving NBT data, configurations, and inventories inside a per-player, per-world queue of up to **64 entries**.
- **Demolition Mode**: Safely dismantle selected regions and return all recovered blocks and items.
- **Neko Decoration Voucher**: Covers decorative architectural blocks during survival construction while keeping industrial machines, pipes, fluids, and energy strictly accounted for.

---

## Isometric View: Selection, Placement, Polygons &amp; X-Ray Slicing

Hold the projector and press the isometric view key (default **V**) to enter or leave ISO. The top guide follows your key binding. Drag with the middle button to pan, drag with the right button to orbit, and scroll to zoom. Use **R** to rotate the projection horizontally or **Ctrl + R** to rotate vertically. **Ctrl + left-click** locks it in place. Repeat to review materials. While locked, use the arrow keys to nudge and **Alt + Up/Down** to adjust height.

Drag the floating panel by its title bar. Click the arrow to fold it or the status strip to reopen it. Narrow screens start folded. Moving the pointer onto the panel holds the last preview position. Lock the projection, review materials, then return to the same view. Fix the height and scroll over the height control to move one layer at a time. Hold **Ctrl** while clicking the rotation button to tilt the projection.

**Measure and align.** The top guide shows the projected size in world X, Y and Z and the number of chunks spanned along X and Z. In **Adjust**, select one projection or a group. **Center** moves its center to the nearest chunk center. **Corner** centers it on the nearest meeting point of four chunks. Height stays fixed. Odd widths land half a block toward negative X or Z. Undo with **Ctrl + Z**.

Click the step control to cycle through 1, 10 or 16 blocks, one building span (Span), or a span plus a two-block gap (+2). Use the arrow keys to move the selection, or hold Shift to move one block. A group uses its full rotated span including gaps. On short screens the layout tools replace the camera presets while adjusting.

**Adjust a locked projection.** Click **Adjust** in isometric view. Drag the body to slide it, an axis to move along it, or the gold ring to rotate. Double-click a locked projection to start adjusting. Press **F** to focus. **Snap** aligns edges to chunk boundaries. Hold **Shift** for fine control. Release over the panel to cancel a drag. **Esc** cancels a gesture, clears selection, then ends adjustment on successive presses. **V** exits the camera directly.

**Arrange copies.** For a verified local blueprint without seals, use **Ctrl+C** to copy the orientation and height, **Ctrl+V** to preview, then click to set the position. Up to eight previews including the original can share a session. Their bounding boxes may touch but cannot overlap. Click to select, **Delete** to remove a selected copy (one must remain), **Ctrl+Z** to undo and **Ctrl+Y** to redo. **Done** keeps positions and clears edit history. Review materials for each copy separately. Copies last only for this placement session.

**Group and snap.** In Adjust, Shift+click previews and press **Ctrl+G** to move or rotate them together. Enable Snap to align their edges with nearby previews. Press **Ctrl+Shift+G** to ungroup.

**Edit blocks.** Lock a single preview made from a controller in your inventory. Choose Edit blocks, select a casing and switch materials or hatch models. Drag to set the facing. You can also select a structure channel and change its tier. Apply to update the preview in place, then check materials.

**Place again.** Stay in ISO after building. For queued copies, check the next number and location before reviewing materials. Once the last preview clears, choose Place again to pick another location if the source is still available. Using up your last carried controller ends placement and frees you to select a different structure.

Scroll over a detail to keep it under the pointer. **F** frames the projection or selection, or returns to the player if neither is active. **Home** restores the standard isometric angle. **End** looks straight down. Press **G** to fix the target height, use **Alt + scroll** to move one layer at a time, then press **G** again to adjust depth along the sightline.

In hatch presets, select a hatch and click a casing for the default facing. To choose a facing, press on the casing, drag along a highlighted arrow and release. Drag back to the start or outside the preview before releasing to cancel.

If you lock the projection before entering isometric view, the camera centers on it and zooms out for large builds. Otherwise it starts over your character.

Press **V** in first person to rise into the overhead view. Press **V** or **Esc** to glide back, even during the ascent. To skip both transitions, set `B:isometricEntry=false` under `camera` in your client configuration file `config/gtmb-animation.cfg` and restart the game.

<p align="center">
  <a href="README/screenshots/20261025/isometric-selection.png"><img src="README/screenshots/20261025/isometric-selection.png" width="720" alt="Isometric Selection"></a><br>
  <em>Isometric Selection · Pin corners from an unobstructed top-down orthographic perspective</em>
</p>

Native **orthographic isometric view** lets you select large factory zones like architectural CAD without scaffolding or awkward camera angles.

<p align="center">
  <a href="README/screenshots/20261025/isometric-placement.png"><img src="README/screenshots/20261025/isometric-placement.png" width="720" alt="Isometric Placement"></a><br>
  <em>Isometric Placement · Align orientation, elevation, and adjacent production lines precisely</em>
</p>

Fine-tune orientation, elevation, and spacing against neighboring production lines directly in orthographic view.

<p align="center">
  <a href="README/screenshots/20261025/polygon-selection.png"><img src="README/screenshots/20261025/polygon-selection.png" width="640" alt="Polygon Selection"></a><br>
  <em>Continuous Polygon Selection · Follow outer walls and route cleanly around courtyards</em>
</p>

Trace non-rectangular polygonal boundaries to follow irregular walls while cleanly excluding courtyards and neighboring builds.

<p align="center">
  <a href="README/screenshots/20261025/xray-slicing.png"><img src="README/screenshots/20261025/xray-slicing.png" width="720" alt="X-Ray Slicing"></a><br>
  <em>X-Ray Slicing · Peel back outer layers to inspect interior machines, pipes, and cabling</em>
</p>

Slice away exterior shells layer-by-layer to inspect interior machinery, pipes, and ME cabling.

---

### Notre-Dame de Paris and its medieval quarter

[Cathedral blueprint](examples/Notre-Dame/Notre-Dame.json) · [Matching preview](examples/Notre-Dame/Notre-Dame.png) · [Street scene save](examples/Notre-Dame/Paris-Notre-Dame-World.zip)

Walk along the Seine and through the market to an empty site north of the square. This interpretation of Notre-Dame spans 41 blocks across, 57 high and 79 deep, with twin towers, rose windows and flying buttresses.

1. Extract the street scene into `.minecraft/saves/`. Keep the JSON and PNG together in `.minecraft/MiaoBlueprints/` with their original names.
2. Open **Paris - Notre-Dame** and take a projector from the creative inventory. Refresh the local library, select **Notre-Dame de Paris**, convert it to a native blueprint and select it for placement.
3. Aim at the top of the gold block marked with a lapis L at the northwest corner. Lock the projection at **(160, 7, 176)** without rotating it. Press **V** to check that the twin towers face south toward the square. The cathedral uses Chisel, Carpenter’s Blocks and LittleTiles.

<p align="center">
  <img src="examples/Notre-Dame/Notre-Dame.png" width="34%" alt="Notre-Dame de Paris">
  <img src="examples/Notre-Dame/Paris-Empty.png" width="61%" alt="Empty plot with a blue and gold anchor at the upper left">
</p>

## Community Blueprint Showcase

Real player builds imported into the GTMB blueprint library, pairing each **in-game screenshot** (left) with its **auto-generated isometric preview** (right):

<p align="center">
  <a href="README/blueprints/tech-base.png"><img src="README/blueprints/tech-base.png" height="260" alt="Minimalist Tech Base"></a>&nbsp;&nbsp;&nbsp;
  <a href="README/blueprints/tech-base-iso.png"><img src="README/blueprints/tech-base-iso.png" height="260" alt="Minimalist Tech Base Isometric Preview"></a><br>
  <em>Minimalist Tech Base (Quarter Floor) · by Nxer</em>
</p>

<p align="center">
  <a href="README/blueprints/tech-living-room.png"><img src="README/blueprints/tech-living-room.png" height="260" alt="Minimalist Tech Living Room"></a>&nbsp;&nbsp;&nbsp;
  <a href="README/blueprints/tech-living-room-iso.png"><img src="README/blueprints/tech-living-room-iso.png" height="260" alt="Minimalist Tech Living Room Isometric Preview"></a><br>
  <em>Minimalist Tech Living Room · by Nxer</em>
</p>

<p align="center">
  <a href="README/blueprints/cherry-tree.png"><img src="README/blueprints/cherry-tree.png" height="260" alt="Cherry Blossom Tree"></a>&nbsp;&nbsp;&nbsp;
  <a href="README/blueprints/cherry-tree-iso.png"><img src="README/blueprints/cherry-tree-iso.png" height="260" alt="Cherry Blossom Tree Isometric Preview"></a><br>
  <em>Cherry Blossom Tree · Nxer Community Server</em>
</p>

<p align="center">
  <a href="README/blueprints/mini-forge.png"><img src="README/blueprints/mini-forge.png" height="260" alt="Hyper-Dimensional Mini Forge"></a>&nbsp;&nbsp;&nbsp;
  <a href="README/blueprints/mini-forge-iso.png"><img src="README/blueprints/mini-forge-iso.png" height="260" alt="Hyper-Dimensional Mini Forge Isometric Preview"></a><br>
  <em>Hyper-Dimensional Mini Forge · Nxer Community Server</em>
</p>

<p align="center">
  Browse, bookmark, and share more builds on the <a href="https://miaokatze.com/blueprints">Miao Blueprint Gallery</a>.
</p>

---

## New ModularUI2 Workbench &amp; Blueprint Editors

<p align="center">
  <a href="README/ui/controller-picker-en.png"><img src="README/ui/controller-picker-en.png" width="760" alt="Controller Picker UI"></a><br>
  <em>ModularUI2 Controller Picker · Category filtering, instant search, and structure import</em>
</p>

Search every multiblock controller in the pack and generate accurate structure projections with tier and channel presets.

**Change the structure tier.** Open the structure and press **O** or use **Structure tier / Channels** on the left toolbar. Use **− / +** to step between available choices, or click the row to see all options. A channel affects all linked parts of that structure. Choose the inherited setting to follow the main value. In replacement mode you can restore the value found on site.

**Check coils and hatches.** Before changing Electric Blast Furnace coils, check the outlines and hidden count. Channel outlines show linked cells; material matches help you find cells to inspect. Stock counts cover your main inventory. Select several hatches and click a candidate to check models and facings. When all fit, click the row marked ✓ again to apply. A conflict leaves the selection open so you can choose another candidate.

**Change one block.** Select a casing and press **B** to change its target. To switch to channel settings, use the button in that window or the selection toolbar. A single material that matches exactly one channel opens its options directly. Multiple selections or ambiguous matches open the list. In hatch presets, drag from a compatible casing along a highlighted direction and release to set the facing. Drag back to cancel.

Open **Tutorial** in the workbench for **ISO basics** and **Channels & hatches**.

<p align="center">
  <a href="README/ui/bridge-editor-en.png"><img src="README/ui/bridge-editor-en.png" width="760" alt="Blueprint Editor UI"></a><br>
  <em>ModularUI2 Blueprint Editor · Live preview, metadata settings, and library saving</em>
</p>

Inspect and edit blueprint structures, swap materials, verify sharing privacy rules, and save directly into your library.

<p align="center">
  <a href="README/ui/stored-cuts-en.png"><img src="README/ui/stored-cuts-en.png" width="760" alt="Stored Cuts Queue UI"></a><br>
  <em>Stored Cuts Queue · Manage up to 64 NBT-preserved machine and building relocations</em>
</p>

Dedicated stored-cut queue preserving machine data and inventories for up to 64 saved relocations.

<p align="center">
  <a href="README/ui/lettering-en.png"><img src="README/ui/lettering-en.png" width="760" alt="Text-to-Blueprint Editor"></a><br>
  <em>Text-to-Blueprint · Custom fonts, sizing, colors, and 3D layout</em>
</p>

<p align="center">
  <a href="README/ui/picture-en.png"><img src="README/ui/picture-en.png" width="760" alt="Picture-to-Blueprint Editor"></a><br>
  <em>Picture-to-Blueprint · Turn pixel art, logos, and factory signage directly into blueprints</em>
</p>

Built-in **LittleTiles** lettering and pixel-art engines convert custom signage and local images into high-precision 3D decorative blueprints that move and save right alongside your factory.

---

### First-person and isometric placement

Choose **Normal** or **Isometric** when starting placement. In first person, aim at the spot and **right-click to lock** the green preview. Choose **Unlock** in the sidebar to pick a new spot. Press **V** for full isometric view and press it again to return. Use your bound ISO key if you changed it. Hold **Shift** when starting placement to choose the view again.

**First-person action panel:** **Shift + V** toggles it. You can walk and select cells with the panel open. The arrow keys nudge one block at a time; the sidebar’s **− / +** adjusts height. Use the arrow on the inset to fold or unfold it, **+ / −** to resize it, and **Ctrl + mouse wheel** over its picture to zoom.

**Edit hatches:** lock a single-machine projection, keep the projector in its original hotbar slot, and **right-click a projected cell with a compatible hatch** to swap it in. With an empty hand or the projector, right-click a hatch to clear it or another eligible cell to open the left sidebar. Equip the projector and **Shift + right-click to check materials**. Changing dimension or leaving the preview idle for three minutes dismisses it, with a warning fifteen seconds before timeout.

**Full isometric view:** left-click a cell, then press **O** for channels or **B** for replacements. Hold **Ctrl** to add cells, or press **T** to select similar parts. Batch changes preserve each facing; if one cell conflicts, the selection stays unchanged. Drag a single hatch to aim it. After **Update preview**, use **Ctrl + Z / Y** to undo or redo. To move a locked projection from above, double-click it and drag an axis handle.

With the projector equipped, a **plain right-click on an installed controller** opens its structure workbench. Closing the workbench dismisses the projection. To inspect the machine where it stands, use the controls below.

### Inspect an installed controller in place

With the projector equipped, **Shift + right-click** an installed GT controller in first person, or **left-click the controller** in full isometric view. Finish any placement, drag or box selection first. The projection aligns with the machine’s position and facing.

Use **Channels** to change a whole group, or **Hatches** to pick one cell, swap its model and drag its facing. Click **Apply**. Choose **Check stock** for the materials list; **Back** returns to the same machine. **Leaving discards this controller’s preview draft.** In ISO, press Esc to leave the controller, then Esc again to return to first person.

**Diff** marks missing cells in yellow, conflicts in red and unknown cells in purple. Cyan marks your selection. Up to eight examples per category are drawn; the count covers the whole preview. Hover over **Diff** to see the area affected by your edit.

## Material Verification, AE Autocrafting &amp; Safe Sharing

- **Multi-Source Survival Supply**: Automatically tallies player inventory, adjacent containers, and linked Applied Energistics 2 ME networks before construction, highlighting missing items and valid substitutes.
- **One-Click AE Autocrafting**: Order missing components directly from the material review screen and keep playing while the ME system crafts.
- **Privacy-Aware Sharing**: Separates private and shared blueprints—automatically stripping coordinates, player identity, and private network bindings on export. Stored cuts stay bound to their origin world.
- **Claim Protection &amp; Recovery**: Respects land claims with server-confirmed completion receipts and safe recovery of materials and queues if a build is interrupted.

---

## License &amp; Origin

Code is licensed under [AGPLv3](LICENSE) with [reasonable additional terms](AGPL-ADDITIONAL-TERMS.md); designated standalone assets are licensed under [CC BY-NC-ND 4.0](ASSET-LICENSE.md). Both licenses apply separately starting from v0.3.21; existing valid grants remain unaffected. [Attribution, Third-Party Exceptions &amp; Compliance Notice](NOTICE.md) · [Asset Scope](LICENSES/asset-scope.json)

GT-Miao-Blueprint originated in [GT-Interesting-Thing](https://github.com/MIAOKATZE/GT-Interesting-Thing) and is now independently maintained here. Thanks to Nxer and community server players for contributing showcase builds and screenshots.

[Community Extensions &amp; Public API](API.md) · [Release History](https://github.com/MIAOKATZE/GT-Miao-Blueprint/releases)
