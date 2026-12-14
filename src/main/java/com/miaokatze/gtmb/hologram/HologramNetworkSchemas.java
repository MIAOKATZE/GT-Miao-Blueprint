// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.block.Block;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;

import gregtech.api.GregTechAPI;

/**
 * AE2 IGridProxyable host capability detection and strict proxy sanitization.
 * Covers GT sBlockMachines (via registered mID prototype) and verified standalone hosts
 * (e.g. GoodGenerator BlockTEContainer index 3 -> MTEEssentiaOutputHatchME) without
 * trusting untrusted NBT "id", instantiating world TileEntities, or hard-linking optional mods.
 */
final class HologramNetworkSchemas {

    private static final String IGRID_PROXYABLE = "appeng.me.helpers.IGridProxyable";
    private static final String META_TILE_ENTITY = "gregtech.api.metatileentity.MetaTileEntity";
    private static final String BLOCK_TE_CONTAINER = "goodgenerator.blocks.regularBlock.BlockTEContainer";
    private static final int ESSENTIA_OUTPUT_HATCH_ME_INDEX = 3;

    private static final Map<Class<?>, Boolean> PROXYABLE_META_CACHE = new ConcurrentHashMap<>();
    private static final Map<Class<?>, Field> CONTAINER_INDEX_FIELD_CACHE = new ConcurrentHashMap<>();

    private HologramNetworkSchemas() {}

    static boolean isGridProxyableHost(Block block, int fallbackId, NBTTagCompound payload) {
        if (block == null) return false;
        if (block == GregTechAPI.sBlockMachines) {
            int id = payload != null && payload.hasKey("mID", 99) ? payload.getInteger("mID") : fallbackId;
            return isGridProxyableMetaTileId(id);
        }
        return isEssentiaOutputHatchMeBlock(block) || is(block.getClass(), IGRID_PROXYABLE);
    }

    static boolean isGridProxyableMetaTileId(int id) {
        if (GregTechAPI.METATILEENTITIES == null || id < 0
            || id >= GregTechAPI.METATILEENTITIES.length
            || GregTechAPI.METATILEENTITIES[id] == null) return false;
        return isGridProxyableMetaTile(GregTechAPI.METATILEENTITIES[id].getClass());
    }

    static boolean hasExternalReferences(Block block, int fallbackId, NBTTagCompound payload) {
        return payload != null && payload.hasKey("proxy") && isGridProxyableHost(block, fallbackId, payload);
    }

    /** Removes only verified AE2 proxy payloads; unknown proxy formats are left for strict rejection. */
    static boolean removeExternalReferences(Block block, int fallbackId, NBTTagCompound payload) {
        if (!hasExternalReferences(block, fallbackId, payload)) return false;
        if (!isKnownProxyTag(payload.getTag("proxy"))) return false;
        payload.removeTag("proxy");
        return true;
    }

    /**
     * Strict public-share sanitization: removes verified AE2 proxy payloads (proxy.{p,k,g} or
     * proxy.proxy.{p,k,g}) and explicitly rejects unknown proxy formats without mutating payload.
     */
    static boolean sanitizeExternalReferencesStrict(Block block, int fallbackId, NBTTagCompound payload)
        throws IOException {
        if (!hasExternalReferences(block, fallbackId, payload)) return false;
        if (!isKnownProxyTag(payload.getTag("proxy"))) {
            throw new IOException("Unknown AE2 proxy format on IGridProxyable host; cannot sanitize safely");
        }
        payload.removeTag("proxy");
        return true;
    }

    private static boolean isKnownProxyTag(NBTBase tag) {
        if (!(tag instanceof NBTTagCompound)) return false;
        NBTTagCompound compound = (NBTTagCompound) tag;
        if (isKnownFlatProxy(compound)) return true;
        if (compound.func_150296_c()
            .size() == 1 && compound.hasKey("proxy", 10)) {
            return isKnownFlatProxy(compound.getCompoundTag("proxy"));
        }
        return false;
    }

    private static boolean isKnownFlatProxy(NBTTagCompound compound) {
        for (Object raw : compound.func_150296_c()) {
            String key = (String) raw;
            if (!"p".equals(key) && !"k".equals(key) && !"g".equals(key)) return false;
            if (!(compound.getTag(key) instanceof NBTBase.NBTPrimitive)) return false;
        }
        return true;
    }

    private static boolean isGridProxyableMetaTile(Class<?> type) {
        return PROXYABLE_META_CACHE.computeIfAbsent(type, HologramNetworkSchemas::computeGridProxyableMetaTile);
    }

    private static boolean computeGridProxyableMetaTile(Class<?> type) {
        if (is(type, IGRID_PROXYABLE)) return true;
        for (Class<?> cursor = type; cursor != null && cursor != Object.class
            && !META_TILE_ENTITY.equals(cursor.getName()); cursor = cursor.getSuperclass()) {
            try {
                cursor.getDeclaredMethod("getProxy");
                return true;
            } catch (NoSuchMethodException ignored) {
                // Continue up to MetaTileEntity base class.
            } catch (LinkageError ignored) {
                // Optional AE2 class absent on classpath.
            }
        }
        return false;
    }

    private static boolean isEssentiaOutputHatchMeBlock(Block block) {
        Class<?> type = block.getClass();
        if (!is(type, BLOCK_TE_CONTAINER)) return false;
        try {
            Field indexField = CONTAINER_INDEX_FIELD_CACHE
                .computeIfAbsent(type, HologramNetworkSchemas::findIndexField);
            return indexField != null && indexField.getInt(block) == ESSENTIA_OUTPUT_HATCH_ME_INDEX;
        } catch (IllegalAccessException ignored) {
            return false;
        }
    }

    private static Field findIndexField(Class<?> type) {
        for (Class<?> cursor = type; cursor != null && cursor != Object.class; cursor = cursor.getSuperclass()) {
            if (BLOCK_TE_CONTAINER.equals(cursor.getName())) {
                try {
                    Field field = cursor.getDeclaredField("index");
                    if (field.getType() == int.class) {
                        field.setAccessible(true);
                        return field;
                    }
                } catch (NoSuchFieldException ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    private static boolean is(Class<?> type, String name) {
        if (type == null) return false;
        if (name.equals(type.getName())) return true;
        for (Class<?> contract : type.getInterfaces()) if (is(contract, name)) return true;
        return is(type.getSuperclass(), name);
    }
}
