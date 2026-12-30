// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.util.BitSet;

import net.minecraft.init.Blocks;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;
import com.miaokatze.miaokatzecore.api.camera.ViewportCoordinates;

public final class HologramPaletteDetailRegression {

    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(HologramPaletteDetailRegression.class, args)) return;
        filters();
        slots();
        preset();
        namedPreset();
        batch();
        geometry();
        dockOwnership();
        System.out
            .println("PASS palette: filters, samples, presets, atomic restore, probe geometry and Dock ownership");
    }

    private static void filters() {
        BitSet visible = new BitSet();
        for (int i : new int[] { 0, 2, 3, 4 }) visible.set(i);
        var choices = new HologramPaletteChoices(
            java.util.Arrays.asList("out", "hidden", "in", "out", ""),
            new int[] { 4, 8, 2, 2 },
            visible::nextSetBit,
            "*");
        check(choices.roles.equals(java.util.Arrays.asList("*", "out", "in")), "role order and hidden role");
        check(
            choices.filter(1, 2)
                .equals(java.util.Arrays.asList(3)),
            "raw index survives both filters");
        check(
            choices.filter(0, -1)
                .equals(java.util.Arrays.asList(0, 2, 3, 4)),
            "short tier array preserves all-types rows");
        check(
            choices.tiers(1)
                .equals(java.util.Arrays.asList(2, 4)),
            "tier ordering and gaps");
        check(
            choices.filter(-1, -1)
                .equals(java.util.Arrays.asList(2)),
            "wrapped role");
    }

    private static void slots() {
        BitSet indexes = new BitSet();
        for (int i = 0; i < 36; i++) indexes.set(HologramPaletteChoices.inventorySlot(i));
        check(indexes.cardinality() == 36 && indexes.nextClearBit(0) == 36, "inventory and hotbar bijection");
        check(
            HologramPaletteChoices.inventorySlot(0) == 9 && HologramPaletteChoices.inventorySlot(27) == 0,
            "same order as full editor");
        check(
            HologramPaletteChoices.inventorySlot(-1) < 0 && HologramPaletteChoices.inventorySlot(36) < 0,
            "source rows are not inventory slots");
    }

    public static void carriedPreset(ItemStack controller) throws IOException {
        var settings = new NBTTagCompound();
        settings.setInteger("main", 1);
        settings.setTag("channels", new NBTTagCompound());
        var detail = new HologramPaletteDetail();
        var original = replay(controller, settings);
        detail.pickPreset(1, original);
        detail.downgrade = true;
        detail.writePreset(settings, original, true);
        var reopened = replay(controller, settings);
        check(
            reopened.data.getBoolean("presetActive") && reopened.data.getInteger("hatchTier") == 1
                && reopened.data.getBoolean("hatchDowngrade"),
            "reopened carried plan shows the selected tier and policy");
        detail.pickPreset(detail.names.size() + HologramPaletteDetail.maxTier(reopened) + 1, reopened);
        check(detail.kind == HologramPaletteDetail.Kind.CLEAR, "active preset can be cleared");
        detail.writePreset(settings, reopened, true);
        check(!replay(controller, settings).data.getBoolean("presetActive"), "cleared preset stays cleared");
        check(reopened.data.getBoolean("presetActive"), "previous snapshot is detached");
    }

    private static HologramState replay(ItemStack controller, NBTTagCompound settings) throws IOException {
        var declaration = new HologramIsoDeclaration(controller, settings);
        try (var plan = new HologramIsoDeclaration.Plan(declaration, new ItemStack(net.minecraft.init.Items.stick))) {
            for (int i = 0; i < 20000 && plan.state == null; i++) plan.step();
            check(plan.state != null && plan.state.data.getBoolean("nativeTargetReady"), "carried target ready");
            return plan.state;
        }
    }

    private static void preset() throws Exception {
        var state = new NBTTagCompound();
        state.setInteger("hatchTierMax", 4);
        var metadata = new HologramState(state);
        var detail = new HologramPaletteDetail();
        var original = new NBTTagCompound();
        original.setString("original", "untouched");
        original.setTag("nativeHatchChoices", new NBTTagList());
        var before = (NBTTagCompound) original.copy();
        detail.pickPreset(3, metadata);
        check(detail.kind == HologramPaletteDetail.Kind.BASIC && original.equals(before), "browsing is silent");
        detail.clear();
        check(detail.kind == HologramPaletteDetail.Kind.NONE && original.equals(before), "cancel leaves original");
        detail.pickPreset(2, metadata);
        detail.downgrade = true;
        try {
            detail.writePreset(original, metadata, false);
            throw new AssertionError("read-only owner accepted");
        } catch (IOException expected) {
            check(original.equals(before), "denial writes nothing");
        }
        var draft = (NBTTagCompound) original.copy();
        detail.writePreset(draft, metadata, true);
        check(
            !draft.hasKey("applyHatchPreset") && draft.getBoolean("presetActive")
                && draft.getInteger("hatchTier") == 2
                && draft.getBoolean("hatchDowngrade")
                && original.equals(before),
            "native draft only, with tier policy");
        check(
            draft.getString("original")
                .equals("untouched") && draft.hasKey("nativeHatchChoices", 9),
            "unrelated pins retained");
        var custom = new NBTTagCompound();
        custom.setInteger("tier", 3);
        custom.setInteger("custom", 91);
        var full = new NBTTagCompound();
        HologramPaletteChoices.profile(full, custom, false, false);
        HologramPaletteChoices.profile(draft, custom, false, true);
        custom.setInteger("custom", 17);
        check(
            full.getBoolean("applyHatchPreset") && !draft.hasKey("applyHatchPreset")
                && full.getCompoundTag("hatchProfile")
                    .equals(draft.getCompoundTag("hatchProfile"))
                && draft.getCompoundTag("hatchProfile")
                    .getInteger("custom") == 91,
            "full and embedded by-value profile");
        HologramPaletteChoices.profile(draft, custom, true, true);
        check(!draft.hasKey("hatchProfile"), "switching custom to declared tier clears old profile");
        detail.reset();
        check(detail.chosen < 0 && detail.page == HologramPaletteDetail.Page.MODELS, "owner change forgets stage");
    }

    private static void namedPreset() throws Exception {
        final int id = 31572;
        var oldBlock = gregtech.api.GregTechAPI.sBlockMachines;
        var oldTile = gregtech.api.GregTechAPI.METATILEENTITIES[id];
        var tmp = java.nio.file.Files.createDirectories(java.nio.file.Paths.get("build", "tmp"));
        var directory = java.nio.file.Files.createTempDirectory(tmp, "gtmb-palette-preset-");
        var path = directory.resolve("test.nbt");
        try {
            gregtech.api.GregTechAPI.sBlockMachines = Blocks.iron_block;
            var hatch = new gregtech.api.metatileentity.implementations.MTEHatchOutput(
                "palette_fixture",
                2,
                new String[0],
                new gregtech.api.interfaces.ITexture[0][][]);
            gregtech.api.GregTechAPI.METATILEENTITIES[id] = hatch;
            var profile = com.miaokatze.gtmb.hologram.HologramHatchPreferences.encode(
                java.util.Arrays.asList(
                    new com.miaokatze.gtmb.hologram.HologramHatchPreferences.Choice(
                        com.miaokatze.gtmb.hologram.HologramHatchPreferences.kind(hatch),
                        id,
                        com.miaokatze.gtmb.hologram.HologramHatchPreferences.machineItem(),
                        hatch.getMetaName())));
            var store = new HologramConfigurationPresets(path.toFile());
            store.save("", "A", profile);
            // Reopen a real saved selection. World selection must not call either full-screen action.
            store = new HologramConfigurationPresets(path.toFile());
            final int[] calls = new int[2];
            var backend = new HologramHatchPresetBackend(store, p -> p != null, p -> calls[0]++, p -> calls[1]++);
            check(
                backend.names()
                    .equals(java.util.Arrays.asList("A")) && backend.canApply("A"),
                "named preset from NBT");
            var selected = backend.profile("A");
            var draft = new NBTTagCompound();
            check(
                backend.copyToDraft("A", selected, draft) && draft.getBoolean("presetActive")
                    && draft.getCompoundTag("hatchProfile")
                        .equals(selected),
                "real named profile to draft");
            check(calls[0] == 0 && calls[1] == 0, "world action never opened the screen or dispatched construction");
            backend.apply("A");
            check(calls[0] == 1 && calls[1] == 0, "original fullscreen backend callback retained");
            store.delete("A");
            var before = (NBTTagCompound) draft.copy();
            check(
                !backend.copyToDraft("A", selected, draft) && draft.equals(before),
                "deleted between selection and apply: preserve draft");
        } finally {
            gregtech.api.GregTechAPI.sBlockMachines = oldBlock;
            gregtech.api.GregTechAPI.METATILEENTITIES[id] = oldTile;
            java.nio.file.Files.deleteIfExists(path);
            java.nio.file.Files.deleteIfExists(directory);
        }
    }

    private static NBTTagCompound row(int x, ItemStack current, ItemStack option) {
        var row = new NBTTagCompound();
        row.setInteger("x", x);
        row.setInteger("dx", x);
        row.setString("id", "minecraft:stone");
        row.setString("wantId", "minecraft:stone");
        row.setTag("targetStack", current.writeToNBT(new NBTTagCompound()));
        var candidates = new NBTTagList();
        candidates.appendTag(current.writeToNBT(new NBTTagCompound()));
        if (option != null) candidates.appendTag(option.writeToNBT(new NBTTagCompound()));
        row.setTag("candidates", candidates);
        return row;
    }

    private static void batch() throws IOException {
        var input = new ItemStack(Blocks.stone);
        var target = new ItemStack(Blocks.glass);
        var metadata = new NBTTagCompound();
        var rows = new NBTTagList();
        rows.appendTag(row(1, input, target));
        rows.appendTag(row(2, input, null));
        metadata.setTag("cells", rows);
        var mixed = new HologramState(metadata);
        check(
            mixed.cells.size() == 2 && HologramPaletteDetail.candidate(mixed.cells.get(0), target) == 1,
            "hydrated material offer and sample identity");
        var selection = new HologramSelection();
        selection.click(0, false);
        selection.click(1, true);
        var draft = new NBTTagCompound();
        draft.setString("unrelated", "keep");
        var before = (NBTTagCompound) draft.copy();
        try {
            HologramPaletteChoices.material(draft, mixed, selection, target, c -> c);
            throw new AssertionError("partial batch");
        } catch (IOException conflict) {
            check(draft.equals(before), "late conflict preserves all pins");
        }
        rows = new NBTTagList();
        rows.appendTag(row(1, input, target));
        rows.appendTag(row(2, input, target));
        metadata.setTag("cells", rows);
        var valid = new HologramState(metadata);
        HologramPaletteChoices.material(draft, valid, selection, target, c -> c);
        String key = com.miaokatze.gtmb.hologram.HologramStockNativeWire.REPLACEMENT_CHOICES;
        check(
            draft.getTagList(key, 10)
                .tagCount() == 2,
            "two legal cells applied together");
        selection.click(0, false);
        HologramPaletteChoices.restore(
            draft,
            valid,
            selection,
            c -> c,
            offset -> { throw new AssertionError("no casing probe when no preset"); });
        check(
            draft.getTagList(key, 10)
                .tagCount() == 1 && draft.getString("unrelated")
                    .equals("keep"),
            "restore only selected position");
        var other = draft.getTagList(key, 10)
            .getCompoundTagAt(0)
            .copy();
        HologramPaletteChoices.material(draft, valid, selection, target, c -> c);
        draft.setBoolean("presetActive", true);
        draft.setInteger("hatchTier", 2);
        final int[] probes = { 0 };
        HologramPaletteChoices.restore(draft, valid, selection, c -> c, offset -> {
            check(offset.x() == 1 && offset.y() == 0 && offset.z() == 0, "query only the selected offset");
            probes[0]++;
            return new ItemStack(Blocks.stone);
        });
        var restored = draft.getTagList(key, 10);
        check(
            probes[0] == 1 && restored.tagCount() == 2
                && draft.getBoolean("presetActive")
                && draft.getInteger("hatchTier") == 2,
            "single-cell restore retains active preset");
        boolean stone = false, untouched = false;
        for (int i = 0; i < restored.tagCount(); i++) {
            var pin = restored.getCompoundTagAt(i);
            stone |= pin.getInteger("x") == 1 && pin.getString("item")
                .equals("minecraft:stone");
            untouched |= pin.equals(other);
        }
        check(stone && untouched, "declared casing overrides the manual material, unrelated pin stays byte-identical");
    }

    private static void geometry() throws Exception {
        var panel = HologramChoicePanel.INSTANCE;
        var cls = HologramChoicePanel.class;
        var hatch = cls.getDeclaredField("hatch");
        hatch.setAccessible(true);
        hatch.setBoolean(panel, true);
        var indices = cls.getDeclaredField("indices");
        indices.setAccessible(true);
        indices.set(panel, new int[] { 15, 2, 13, 91, 14, 27 });
        var count = cls.getDeclaredField("count");
        count.setAccessible(true);
        count.setInt(panel, 6);
        var hit = cls.getDeclaredMethod("hit", int.class, int.class);
        hit.setAccessible(true);
        for (int inset : new int[] { 0, 161 }) {
            check(panel.layout(640, 360, inset, 640, 0, 0), "space beneath the miniature");
            check(
                panel.rowY(15) >= inset && (int) hit.invoke(panel, panel.centerX(), panel.rowY(15)) == 0,
                "probe row points at actual first hit");
            check((int) hit.invoke(panel, panel.centerX(), panel.facingY()) == -4, "existing facing probe");
            check(
                (int) hit.invoke(panel, panel.pageX(false), panel.applyY()) == -5
                    && (int) hit.invoke(panel, panel.pageX(true), panel.applyY()) == -6
                    && (int) hit.invoke(panel, panel.centerX(), panel.applyY()) == -7,
                "paging and apply probes unchanged");
            check(
                panel.rowY(999) == 0 && panel.applyY() < 360 - 36 && panel.centerX() < 640 / 3,
                "missing row, hotbar and middle-world strip");
        }
        check(
            panel.rowY(27) == -2 && !panel.layout(320, 180, 150, 320, 0, 0),
            "below-page sentinel; no overlay over hotbar");
        check(
            panel.layout(640, 360, 40, 8, 45, 60) && panel.facingY() > 105,
            "left card stays below a dock dragged to the upper left");
        check(
            panel.layout(640, 360, 40, 8, 250, 60) && panel.applyY() < 250,
            "left card stays above a dock dragged to the lower left");
        var bar = new ViewportCoordinates(12, 12, 72, 220);
        var map = new ViewportCoordinates(540, 5, 96, 101);
        check(
            panel.layout(640, 360, 0, 19, 104, 165, null, map) && panel.centerX() > 320
                && panel.facingY() > 106
                && panel.contains(panel.centerX(), panel.facingY()),
            "EBF facing stays clickable after the dock was dragged left");
        for (int dockX : new int[] { 90, 490 }) {
            check(panel.layout(640, 360, 0, dockX, 104, 165, bar, map), "palette fits beside slice controls");
            for (int x = 12; x < 84; x++) check(!panel.contains(x, panel.facingY()), "Core owns its height strip");
        }
    }

    private static void dockOwnership() throws Exception {
        var dock = new HologramDockFace();
        dock.context = "SITE";
        dock.siteCanEdit = dock.siteCanApply = true;
        for (boolean field : new boolean[] { false, true }) {
            dock.field = field;
            for (var page : new HologramIsoSite.Page[] { HologramIsoSite.Page.CHANNEL, HologramIsoSite.Page.HATCH }) {
                dock.beginSitePage(page, null);
                for (var action : HologramDockFace.Action.values()) {
                    if (!HologramDockFace.sitePaletteAction(action)) continue;
                    dock.presentSitePalette(false);
                    int x = dock.left(action) + dock.width(action) / 2, y = dock.top(action) + dock.height(action) / 2;
                    check(dock.enabled(action) && dock.hit(x, y) == action, "legacy fallback " + action + "/" + page);
                    dock.presentSitePalette(true);
                    check(
                        dock.width(action) == 0 && dock.height(action) == 0
                            && !dock.enabled(action)
                            && dock.hit(x, y) == HologramDockFace.Action.NONE,
                        "only one live control " + action);
                    check(
                        dock.enabled(HologramDockFace.Action.SITE_REVIEW)
                            && dock.enabled(HologramDockFace.Action.SITE_HATCH),
                        "keep review and tool entry");
                    dock.presentSitePalette(false);
                    dock.siteToolsStale();
                    check(
                        !dock.enabled(action) && dock.hit(x, y) == HologramDockFace.Action.NONE,
                        "old frame is inert after changing pages");
                    dock.presentSitePalette(false);
                    check(dock.enabled(action) && dock.hit(x, y) == action, "fallback restored on the next frame");
                    dock.collapsed = true;
                    check(!dock.enabled(action), "folded dock has no active edit tools");
                    dock.collapsed = false;
                    check(dock.enabled(action), "unfolded dock can use its fallback");
                }
            }
        }

        var palette = HologramChoicePanel.INSTANCE;
        check(palette.layout(640, 360, 40, 480, 0, 150), "painted card fixture");
        int x = palette.centerX(), y = palette.applyY();
        palette.suspendInput();
        check(palette.contains(x, y), "the old card still captures the pointer until redraw");
        palette.press(x, y, 0);
        var pressed = HologramChoicePanel.class.getDeclaredField("pressed");
        pressed.setAccessible(true);
        check(pressed.getInt(palette) == -1, "no stale action on the old card");
        palette.hide();
        check(!palette.contains(x, y), "hiding releases the rectangle after the old frame");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
