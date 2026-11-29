// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

/** Exact native construction identity; each side computes its own digest. */
public final class HologramNativeTargetDigest {

    private static final java.lang.reflect.Field NBT_ROWS = cpw.mods.fml.relauncher.ReflectionHelper
        .findField(NBTTagList.class, "tagList", "field_74747_a");

    private HologramNativeTargetDigest() {}

    public static java.security.MessageDigest begin(int controllerId, int facing) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            append(digest, controllerId + ":" + facing + "\n");
            return digest;
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public static void append(java.security.MessageDigest digest, String value) {
        digest.update(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    public static String finish(java.security.MessageDigest digest) {
        StringBuilder hex = new StringBuilder();
        for (byte b : digest.digest()) hex.append(String.format(java.util.Locale.ROOT, "%02x", b & 255));
        return hex.toString();
    }

    public static String material(ItemStack stack) {
        return stack == null ? "air" : canonical(stack.writeToNBT(new NBTTagCompound()));
    }

    public static String cell(int dx, int dy, int dz, String block, int metadata, String material, int facing,
        boolean requiredAir, NBTTagCompound display) {
        StringBuilder value = new StringBuilder();
        value.append(dx)
            .append(',')
            .append(dy)
            .append(',')
            .append(dz)
            .append('|')
            .append(block)
            .append('|')
            .append(metadata)
            .append('|')
            .append(material)
            .append('|')
            .append(facing)
            .append('|')
            .append(requiredAir);
        if (display != null)
            for (String key : new String[] { "texturePage", "textureIndex", "color" }) value.append('|')
                .append(key)
                .append('=')
                .append(display.getInteger(key));
        return value.append('\n')
            .toString();
    }

    private static String canonical(net.minecraft.nbt.NBTBase tag) {
        if (tag instanceof NBTTagCompound compound) {
            List<String> keys = new ArrayList<>();
            for (Object key : compound.func_150296_c()) keys.add((String) key);
            Collections.sort(keys);
            StringBuilder value = new StringBuilder("{");
            for (String key : keys) value.append(key.length())
                .append(':')
                .append(key)
                .append('=')
                .append(canonical(compound.getTag(key)))
                .append(';');
            return value.append('}')
                .toString();
        }
        if (tag instanceof NBTTagList list) {
            StringBuilder value = new StringBuilder("[");
            try {
                for (Object entry : (List<?>) NBT_ROWS.get(list))
                    value.append(canonical((net.minecraft.nbt.NBTBase) entry))
                        .append(';');
            } catch (IllegalAccessException inaccessible) {
                throw new IllegalStateException(inaccessible);
            }
            return value.append(']')
                .toString();
        }
        return tag.getId() + ":" + tag;
    }

}
