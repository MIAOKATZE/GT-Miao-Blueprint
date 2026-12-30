// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.block.Block;
import net.minecraft.block.ITileEntityProvider;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;

import cpw.mods.fml.relauncher.ReflectionHelper;
import gregtech.api.GregTechAPI;

/**
 * AE2 IGridProxyable host capability detection and strict proxy sanitization.
 * Covers GT sBlockMachines (via registered mID prototype) and verified standalone hosts
 * (e.g. GoodGenerator BlockTEContainer index 3 -> MTEEssentiaOutputHatchME, AE2/ThaumicEnergistics/
 * AE2FC/ExtraCells standalone TileEntity hosts) without trusting untrusted NBT "id" on ordinary blocks,
 * instantiating world TileEntities, or hard-linking optional mods.
 */
final class HologramNetworkSchemas {

    private static final String IGRID_PROXYABLE = "appeng.me.helpers.IGridProxyable";
    private static final String META_TILE_ENTITY = "gregtech.api.metatileentity.MetaTileEntity";
    private static final String BLOCK_TE_CONTAINER = "goodgenerator.blocks.regularBlock.BlockTEContainer";
    private static final int ESSENTIA_OUTPUT_HATCH_ME_INDEX = 3;
    private static final Set<String> GENERIC_PACKAGE_PREFIXES = new HashSet<>(
        Arrays.asList("com", "net", "org", "io", "de", "cn", "gtnh", "me"));
    private static final Object ABSENT_CLASS = new Object();

    private static final Map<Class<?>, Boolean> PROXYABLE_META_CACHE = new ConcurrentHashMap<>();
    private static final Map<Class<?>, Boolean> PROXYABLE_TILE_CACHE = new ConcurrentHashMap<>();
    private static final Map<Class<?>, Object> BLOCK_TILE_CLASS_METHOD_CACHE = new ConcurrentHashMap<>();
    private static final Map<Class<?>, Field> CONTAINER_INDEX_FIELD_CACHE = new ConcurrentHashMap<>();
    private static volatile Field tileNameToClassField;
    private static volatile boolean tileNameToClassResolved;

    private HologramNetworkSchemas() {}

    static boolean isGridProxyableHost(Block block, int fallbackId, NBTTagCompound payload) {
        if (block == null) return false;
        if (block == GregTechAPI.sBlockMachines) {
            int id = payload != null && payload.hasKey("mID", 99) ? payload.getInteger("mID") : fallbackId;
            return isGridProxyableMetaTileId(id);
        }
        if (isEssentiaOutputHatchMeBlock(block) || is(block.getClass(), IGRID_PROXYABLE)) return true;
        return isStandaloneGridProxyableBlock(block, payload);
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

    private static boolean isGridProxyableTileClass(Class<?> type) {
        return type != null
            && PROXYABLE_TILE_CACHE.computeIfAbsent(type, HologramNetworkSchemas::computeGridProxyableTile);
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

    private static boolean computeGridProxyableTile(Class<?> type) {
        if (is(type, IGRID_PROXYABLE)) return true;
        for (Class<?> cursor = type; cursor != null && cursor != Object.class
            && cursor != TileEntity.class; cursor = cursor.getSuperclass()) {
            try {
                cursor.getDeclaredMethod("getProxy");
                return true;
            } catch (NoSuchMethodException ignored) {
                // Continue up to TileEntity base class.
            } catch (LinkageError ignored) {
                // Optional AE2 class absent on classpath.
            }
        }
        return false;
    }

    private static boolean isStandaloneGridProxyableBlock(Block block, NBTTagCompound payload) {
        Class<?> blockClass = block.getClass();
        if (blockClass.getName()
            .startsWith("net.minecraft.")) return false;
        if (!canHostTileEntity(block)) return false;
        Class<?> declaredTile = declaredTileEntityClass(block);
        if (declaredTile != null) return isGridProxyableTileClass(declaredTile);
        if (payload == null || !payload.hasKey("id", 8)) return false;
        String tileId = payload.getString("id");
        if (tileId.isEmpty()) return false;
        Class<?> registeredTile = registeredTileEntityClass(tileId);
        return registeredTile != null && sameModOwner(blockClass, registeredTile)
            && isGridProxyableTileClass(registeredTile);
    }

    private static boolean canHostTileEntity(Block block) {
        if (block instanceof ITileEntityProvider) return true;
        try {
            return block.hasTileEntity(0);
        } catch (LinkageError | RuntimeException ignored) {
            try {
                return block.hasTileEntity();
            } catch (LinkageError | RuntimeException ignoredAgain) {
                return false;
            }
        }
    }

    private static Class<?> declaredTileEntityClass(Block block) {
        Object cached = BLOCK_TILE_CLASS_METHOD_CACHE
            .computeIfAbsent(block.getClass(), HologramNetworkSchemas::findTileEntityClassGetter);
        if (!(cached instanceof Method)) return null;
        try {
            Object result = ((Method) cached).invoke(block);
            return result instanceof Class<?> ? (Class<?>) result : null;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException ignored) {
            return null;
        }
    }

    private static Object findTileEntityClassGetter(Class<?> blockClass) {
        for (Class<?> cursor = blockClass; cursor != null && cursor != Object.class
            && cursor != Block.class; cursor = cursor.getSuperclass()) {
            try {
                Method method = cursor.getDeclaredMethod("getTileEntityClass");
                if (Class.class.isAssignableFrom(method.getReturnType())) {
                    method.setAccessible(true);
                    return method;
                }
            } catch (NoSuchMethodException ignored) {
                // Continue up to Block base class.
            } catch (LinkageError | RuntimeException ignored) {
                return ABSENT_CLASS;
            }
        }
        return ABSENT_CLASS;
    }

    private static Class<?> registeredTileEntityClass(String tileId) {
        Field field = tileNameToClassField;
        if (!tileNameToClassResolved) {
            try {
                field = ReflectionHelper.findField(TileEntity.class, "nameToClassMap", "field_145855_i");
                tileNameToClassField = field;
            } catch (RuntimeException | LinkageError ignored) {
                field = null;
            } finally {
                tileNameToClassResolved = true;
            }
        }
        if (field == null) return null;
        try {
            Object map = field.get(null);
            if (!(map instanceof Map<?, ?>)) return null;
            Object entry = ((Map<?, ?>) map).get(tileId);
            return entry instanceof Class<?> ? (Class<?>) entry : null;
        } catch (IllegalAccessException | RuntimeException ignored) {
            return null;
        }
    }

    private static boolean sameModOwner(Class<?> blockClass, Class<?> tileClass) {
        String blockPrefix = modPackagePrefix(blockClass.getName());
        String tilePrefix = modPackagePrefix(tileClass.getName());
        return blockPrefix != null && blockPrefix.equals(tilePrefix);
    }

    private static String modPackagePrefix(String className) {
        int firstDot = className.indexOf('.');
        if (firstDot <= 0) return null;
        String first = className.substring(0, firstDot);
        if (!GENERIC_PACKAGE_PREFIXES.contains(first)) return first;
        int secondDot = className.indexOf('.', firstDot + 1);
        if (secondDot <= firstDot + 1) return null;
        return className.substring(0, secondDot);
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
