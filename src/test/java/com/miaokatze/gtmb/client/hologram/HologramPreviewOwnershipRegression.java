// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.lang.reflect.Field;
import java.util.Collections;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.resources.SimpleReloadableResourceManager;
import net.minecraft.client.resources.data.IMetadataSerializer;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.nbt.NBTTagString;

import com.miaokatze.gtmb.testutil.SimpleAssert;

final class HologramPreviewOwnershipRegression {

    private HologramPreviewOwnershipRegression() {}

    static void run() throws Exception {
        var unsafe = (sun.misc.Unsafe) field(sun.misc.Unsafe.class, "theUnsafe").get(null);
        var mc = (Minecraft) unsafe.allocateInstance(Minecraft.class);
        var resources = new SimpleReloadableResourceManager(new IMetadataSerializer());
        field(Minecraft.class, "mcResourceManager").set(mc, resources);
        field(Minecraft.class, "textureMapBlocks").set(mc, unsafe.allocateInstance(Atlas.class));
        Field singleton = field(Minecraft.class, "theMinecraft");
        Object saved = singleton.get(null);
        try {
            singleton.set(null, mc);
            referenceColors();
            lifetime(resources);
        } finally {
            singleton.set(null, saved);
        }
    }

    private static Field field(Class<?> owner, String name) throws ReflectiveOperationException {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static class Atlas extends TextureMap {

        private Atlas() {
            super(0, "blocks");
        }

        @Override
        public TextureAtlasSprite getAtlasSprite(String name) {
            return new TextureAtlasSprite(name) {};
        }
    }

    private static void referenceColors() {
        NBTTagCompound row = new NBTTagCompound();
        row.setString("id", "minecraft:stone");
        row.setString("wantId", "minecraft:stone");
        row.setBoolean("iconOnly", true);
        NBTTagList icons = new NBTTagList();
        for (int i = 0; i < 6; i++) icons.appendTag(new NBTTagString("stone"));
        row.setTag("hintIcons", icons);
        int checks = 0;
        for (int[] tint : new int[][] { {}, { 4, 5 }, { 4, 5, 6 } }) {
            row.setIntArray("hintTint", tint);
            for (String flag : new String[] { "", "excluded", "missingBlock", "sourceMissing" }) {
                if (!flag.isEmpty()) row.setBoolean(flag, true);
                for (String status : new String[] { "planned", "missing", "protected", "unsupported", "satisfied",
                    "placed", "planned" }) {
                    row.setString("status", status);
                    HologramState.Cell cell = new HologramState.Cell(0, row);
                    for (boolean current : new boolean[] { false, true }) {
                        HologramTextures.Material material = HologramTextures.material(cell, current);
                        for (var side : material.sides) {
                            SimpleAssert.eq(1, side.size(), "one icon per face");
                            SimpleAssert.eq(
                                tint.length < 3 ? cell.color() : 0x040506,
                                side.get(0).color,
                                "same icon different semantic color: " + status + "/" + flag + "/" + tint.length);
                            checks++;
                        }
                    }
                }
                if (!flag.isEmpty()) row.removeTag(flag);
            }
        }
        SimpleAssert.eq(1008, checks, "every semantic atlas sample checked");
    }

    private static void lifetime(SimpleReloadableResourceManager resources) {
        HologramPreviewAssets editor = HologramRenderer.editor()
            .assets(),
            browse = HologramRenderer.browse()
                .assets();
        long epoch = HologramPreviewAssets.resourceGeneration();
        HologramPreviewAssets.install(resources);
        SimpleAssert.eq(epoch + 1, HologramPreviewAssets.resourceGeneration(), "initial resource callback");
        for (int i = 0; i < 3; i++) {
            HologramState state = new HologramState(new NBTTagCompound());
            try (var first = editor.enter()) {
                HologramBlockRender.begin(state);
                HologramBlockRender.Cache cache = (HologramBlockRender.Cache) editor.layer;
                cache.compiled = 7;
                try (var second = browse.enter()) {
                    HologramBlockRender.begin(state);
                    SimpleAssert.eq(0, HologramBlockRender.compiled(browse), "view-local layer");
                    SimpleAssert.that(browse.layer != cache, "different preview owners");
                    browse.clear();
                }
                SimpleAssert.that(browse.layer == null && editor.layer == cache, "local close is isolated");
                SimpleAssert.eq(7, HologramBlockRender.compiled(editor), "editor not evicted by browse");
                resources.reloadResources(Collections.emptyList());
                SimpleAssert.eq(epoch + i + 2, HologramPreviewAssets.resourceGeneration(), "one epoch per reload");
                SimpleAssert.that(editor.layer == null && cache.snapshot == null, "release detached the snapshot");
                SimpleAssert.eq(0, cache.compiled, "released layer cannot retain compiled state");
            }
            SimpleAssert.that(HologramPreviewAssets.active() == HologramPreviewAssets.EDITOR, "scope restored");
        }
    }
}
