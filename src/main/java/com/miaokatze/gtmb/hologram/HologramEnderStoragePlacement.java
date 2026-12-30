// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

/**
 * Pure class-name/NBT soft dependency adapter for CodeChicken EnderStorage (chests and tanks).
 * Never imports {@code codechicken.enderstorage.*}, never invokes {@code validate()}/{@code setFreq()}/
 * {@code setOwner()} on detached tiles, and never touches global {@code EnderStorageManager} or channel inventories.
 */
public final class HologramEnderStoragePlacement implements HologramNativePlacement.FamilyPolicy {

    static final String BLOCK_ENDER_STORAGE = "codechicken.enderstorage.common.BlockEnderStorage";
    static final String ITEM_ENDER_STORAGE = "codechicken.enderstorage.common.ItemEnderStorage";
    static final String TILE_FREQUENCY_OWNER = "codechicken.enderstorage.common.TileFrequencyOwner";
    static final String PUBLIC_OWNER = "global";

    static final int META_CHEST = 0;
    static final int META_TANK = 1;
    static final int MAX_FREQ = 4095;
    static final int MAX_ROT = 3;

    private static final Set<String> TILE_IDS = Collections
        .unmodifiableSet(new HashSet<>(Arrays.asList("Ender Chest", "Ender Tank", "EnderChest", "EnderTank")));

    private static final Set<String> COMMON_ALLOWED_FIELDS = Collections
        .unmodifiableSet(new HashSet<>(Arrays.asList("id", "x", "y", "z", "freq", "owner", "rot")));

    HologramEnderStoragePlacement() {}

    public static boolean isEnderStorageBlock(Block block) {
        return hasClassInHierarchy(block, BLOCK_ENDER_STORAGE);
    }

    public static boolean isEnderStorageItem(Item item) {
        return hasClassInHierarchy(item, ITEM_ENDER_STORAGE);
    }

    public static boolean isEnderStorageTile(TileEntity tile) {
        return hasClassInHierarchy(tile, TILE_FREQUENCY_OWNER);
    }

    public static boolean isEnderStorageTag(NBTTagCompound tag) {
        return tag != null && tag.hasKey("id", 8) && TILE_IDS.contains(tag.getString("id"));
    }

    public static boolean isPrivateOwner(NBTTagCompound tag) {
        if (tag == null || !tag.hasKey("owner", 8)) return false;
        String owner = tag.getString("owner");
        return !owner.isEmpty() && !PUBLIC_OWNER.equals(owner);
    }

    public static boolean isProtectedKey(Block block, NBTTagCompound source, String key) {
        if (key == null) return false;
        if (!isEnderStorageBlock(block) && !isEnderStorageTag(source)) return false;
        return "freq".equals(key) || "owner".equals(key) || "rot".equals(key) || "ir".equals(key);
    }

    public static void rejectPrivatePublicShare(Block block, NBTTagCompound tag, int level) throws IOException {
        if (level < HologramDeidentification.PUBLIC_SHARE_FLOOR || tag == null) return;
        if ((isEnderStorageBlock(block) || isEnderStorageTag(tag)) && isPrivateOwner(tag)) {
            throw new IOException("私有锁定的 EnderStorage 不可公开分享");
        }
    }

    public static int encodeDamage(int metadata, int freq) throws IOException {
        validateMetadata(metadata);
        validateFreq(freq);
        return (metadata << 12) + freq;
    }

    public static int decodeMeta(int damage) throws IOException {
        if (damage < 0 || (damage & ~0x1FFF) != 0) throw unsupported("invalid EnderStorage damage: " + damage);
        int meta = damage >>> 12;
        validateMetadata(meta);
        return meta;
    }

    public static int decodeFreq(int damage) throws IOException {
        decodeMeta(damage);
        return damage & 0xFFF;
    }

    public static boolean isAllowedField(int metadata, String key) {
        if (key == null) return false;
        if (COMMON_ALLOWED_FIELDS.contains(key)) return true;
        return metadata == META_TANK && "ir".equals(key);
    }

    /**
     * Copies strictly whitelisted structural/channel metadata fields and validates their bounds.
     * Channel inventory, fluid buffers, and unknown keys are never copied.
     */
    public static NBTTagCompound sanitizePayload(int metadata, NBTTagCompound source) throws IOException {
        validateMetadata(metadata);
        if (source == null) throw unsupported("EnderStorage payload is missing");

        int freq = 0;
        if (source.hasKey("freq")) {
            if (!source.hasKey("freq", 99)) throw unsupported("EnderStorage freq must be numeric");
            freq = source.getInteger("freq");
            validateFreq(freq);
        }

        String owner = PUBLIC_OWNER;
        if (source.hasKey("owner")) {
            if (!source.hasKey("owner", 8)) throw unsupported("EnderStorage owner must be a string");
            owner = source.getString("owner");
            if (owner.trim()
                .isEmpty()) throw unsupported("EnderStorage owner cannot be empty");
        }

        int rot = 0;
        if (source.hasKey("rot")) {
            if (!source.hasKey("rot", 99)) throw unsupported("EnderStorage rot must be numeric");
            rot = source.getInteger("rot");
            if (rot < 0 || rot > MAX_ROT) throw unsupported("invalid EnderStorage rot: " + rot);
        }

        Byte ir = null;
        if (metadata == META_TANK && source.hasKey("ir")) {
            if (!source.hasKey("ir", 99)) throw unsupported("EnderStorage tank ir must be numeric");
            int rawIr = source.getInteger("ir");
            if (rawIr != 0 && rawIr != 1) throw unsupported("invalid EnderStorage tank ir: " + rawIr);
            ir = (byte) rawIr;
        }

        NBTTagCompound clean = new NBTTagCompound();
        if (source.hasKey("id", 8)) clean.setString("id", source.getString("id"));
        clean.setInteger("x", source.getInteger("x"));
        clean.setInteger("y", source.getInteger("y"));
        clean.setInteger("z", source.getInteger("z"));
        clean.setInteger("freq", freq);
        clean.setString("owner", owner);
        clean.setByte("rot", (byte) rot);
        if (ir != null) clean.setByte("ir", ir.byteValue());
        return clean;
    }

    /**
     * Production authorization check for rebinding another player's private EnderStorage lock.
     * Creative-mode players and server operators are explicitly authorized; regular survival players are not.
     */
    public static boolean isAuthorizedRebind(EntityPlayerMP actor) {
        if (actor == null) return false;
        if (actor.capabilities != null && actor.capabilities.isCreativeMode) return true;
        try {
            if (actor.mcServer != null && actor.mcServer.getConfigurationManager() != null
                && actor.getGameProfile() != null
                && actor.mcServer.getConfigurationManager()
                    .func_152596_g(actor.getGameProfile())) {
                return true;
            }
        } catch (RuntimeException | LinkageError ignored) {
            // Plain-JVM stubs or partial server instances default to unauthorized.
        }
        return false;
    }

    /**
     * Detached ownership preparation shared with {@link HologramBlueprintOwnership}.
     * Public locks always remain {@code "global"}. Same-owner private locks stay bound to that owner.
     * Another player's private lock is rebound to the actor's name only when {@code authorizedRebind} is true
     * and a valid actor is supplied; unauthorized third-party locks are rejected and never silently downgraded.
     */
    static NBTTagCompound prepareOwnership(TileEntity target, NBTTagCompound data, EntityPlayerMP actor,
        boolean authorizedRebind) throws IOException {
        NBTTagCompound prepared;
        if (data == null) {
            if (target == null) return null;
            prepared = new NBTTagCompound();
            target.writeToNBT(prepared);
        } else {
            prepared = (NBTTagCompound) data.copy();
        }
        if (!prepared.hasKey("owner")) {
            prepared.setString("owner", PUBLIC_OWNER);
            return prepared;
        }
        if (!prepared.hasKey("owner", 8)) throw unsupported("EnderStorage owner must be a string");
        String owner = prepared.getString("owner");
        if (owner.isEmpty() || PUBLIC_OWNER.equals(owner)) {
            prepared.setString("owner", PUBLIC_OWNER);
            return prepared;
        }
        if (owner.trim()
            .isEmpty()) throw unsupported("EnderStorage owner cannot be empty");
        if (actor == null) throw new IOException("EnderStorage 私有锁需要有效的当前玩家身份");
        String actorName = actor.getCommandSenderName();
        if (actorName == null || actorName.trim()
            .isEmpty() || PUBLIC_OWNER.equals(actorName)) {
            throw new IOException("EnderStorage 当前玩家名称无效，禁止降级为公共频道");
        }
        if (owner.equals(actorName)) return prepared;
        if (!authorizedRebind) throw new IOException("EnderStorage 私有锁未授权重绑，禁止静默降级为公共频道");
        prepared.setString("owner", actorName);
        return prepared;
    }

    static void prepareActor(TileEntity detachedTile, EntityPlayerMP actor, boolean authorizedRebind)
        throws IOException {
        if (!isEnderStorageTile(detachedTile)) throw unsupported("tile is not a TileFrequencyOwner");
        NBTTagCompound current = new NBTTagCompound();
        detachedTile.writeToNBT(current);
        NBTTagCompound updated = prepareOwnership(detachedTile, current, actor, authorizedRebind);
        if (updated != null && !updated.equals(current)) {
            // Detached NBT reload only; never calls setOwner(), setFreq(), or validate().
            detachedTile.readFromNBT(updated);
        }
    }

    @Override
    public boolean supports(Block block) {
        return isEnderStorageBlock(block);
    }

    @Override
    public boolean requiresPayload() {
        return true;
    }

    @Override
    public TileEntity create(Block block, int metadata, NBTTagCompound tag, World detachedWorld) throws Exception {
        if (!supports(block)) throw unsupported("block is not BlockEnderStorage");
        NBTTagCompound clean = sanitizePayload(metadata, tag);
        // createDetached binds the detached world and invokes readFromNBT only (never validate/setFreq/setOwner).
        TileEntity tile = HologramNativePlacement.createDetached(block, metadata, clean, detachedWorld);
        if (!isEnderStorageTile(tile)) throw unsupported("block factory did not produce TileFrequencyOwner");
        return tile;
    }

    /** Pure detached material stack from a validated EnderStorage payload, without allocating a World. */
    static ItemStack sampleStack(Block block, int metadata, NBTTagCompound payload) throws IOException {
        if (!isEnderStorageBlock(block)) throw unsupported("block is not BlockEnderStorage");
        NBTTagCompound clean = sanitizePayload(metadata, payload);
        int freq = clean.getInteger("freq");
        int damage = encodeDamage(metadata, freq);

        Item item = Item.getItemFromBlock(block);
        if (item == null || !isEnderStorageItem(item)) throw unsupported("missing ItemEnderStorage for block");

        ItemStack stack = new ItemStack(item, 1, damage);
        String owner = clean.getString("owner");
        if (!PUBLIC_OWNER.equals(owner)) {
            NBTTagCompound itemTag = new NBTTagCompound();
            itemTag.setString("owner", owner);
            stack.setTagCompound(itemTag);
        }
        return stack;
    }

    /**
     * Actor-aligned material stack: public/unlocked bills with no owner NBT; own private lock bills with actor's
     * owner; unauthorized third-party private lock throws; authorized rebind bills with the actor's post-rebind owner.
     */
    static ItemStack sampleStackForActor(Block block, int metadata, NBTTagCompound payload, EntityPlayerMP actor,
        boolean authorizedRebind) throws IOException {
        if (!isEnderStorageBlock(block)) throw unsupported("block is not BlockEnderStorage");
        NBTTagCompound clean = sanitizePayload(metadata, payload);
        NBTTagCompound effective = prepareOwnership(null, clean, actor, authorizedRebind);
        return sampleStack(block, metadata, effective);
    }

    static ItemStack sampleStackForActor(Block block, int metadata, NBTTagCompound payload, EntityPlayerMP actor)
        throws IOException {
        return sampleStackForActor(block, metadata, payload, actor, isAuthorizedRebind(actor));
    }

    @Override
    public List<ItemStack> materials(Block block, int metadata, TileEntity detachedTile) throws Exception {
        if (!supports(block)) throw unsupported("block is not BlockEnderStorage");
        if (!isEnderStorageTile(detachedTile)) throw unsupported("tile is not TileFrequencyOwner");
        NBTTagCompound tag = new NBTTagCompound();
        detachedTile.writeToNBT(tag);
        return Collections.singletonList(sampleStack(block, metadata, tag));
    }

    List<ItemStack> materials(Block block, int metadata, TileEntity detachedTile, EntityPlayerMP actor,
        boolean authorizedRebind) throws Exception {
        if (!supports(block)) throw unsupported("block is not BlockEnderStorage");
        if (!isEnderStorageTile(detachedTile)) throw unsupported("tile is not TileFrequencyOwner");
        NBTTagCompound tag = new NBTTagCompound();
        detachedTile.writeToNBT(tag);
        return Collections.singletonList(sampleStackForActor(block, metadata, tag, actor, authorizedRebind));
    }

    List<ItemStack> materials(Block block, int metadata, TileEntity detachedTile, EntityPlayerMP actor)
        throws Exception {
        return materials(block, metadata, detachedTile, actor, isAuthorizedRebind(actor));
    }

    @Override
    public void prepareActor(Block block, TileEntity detachedTile, EntityPlayerMP actor) throws Exception {
        if (!supports(block)) throw unsupported("block is not BlockEnderStorage");
        prepareActor(detachedTile, actor, isAuthorizedRebind(actor));
    }

    @Override
    public boolean matchesMaterial(Block block, ItemStack cost, ItemStack sample) {
        if (cost == null || sample == null || !cost.isItemEqual(sample)) return false;
        String costOwner = normalizedStackOwner(cost);
        String sampleOwner = normalizedStackOwner(sample);
        return costOwner != null && costOwner.equals(sampleOwner);
    }

    private static String normalizedStackOwner(ItemStack stack) {
        NBTTagCompound tag = stack.getTagCompound();
        if (tag == null || tag.hasNoTags()) return PUBLIC_OWNER;
        for (Object key : tag.func_150296_c()) {
            if (!"owner".equals(key)) return null;
        }
        if (!tag.hasKey("owner", 8)) return null;
        String owner = tag.getString("owner");
        if (owner.isEmpty() || PUBLIC_OWNER.equals(owner)) return PUBLIC_OWNER;
        if (owner.trim()
            .isEmpty()) return null;
        return owner;
    }

    private static void validateMetadata(int metadata) throws IOException {
        if (metadata != META_CHEST && metadata != META_TANK) {
            throw unsupported("unsupported EnderStorage metadata: " + metadata);
        }
    }

    private static void validateFreq(int freq) throws IOException {
        if (freq < 0 || freq > MAX_FREQ) throw unsupported("EnderStorage freq out of range [0, 4095]: " + freq);
    }

    private static boolean hasClassInHierarchy(Object instance, String className) {
        if (instance == null) return false;
        for (Class<?> type = instance.getClass(); type != null; type = type.getSuperclass()) {
            if (className.equals(type.getName())) return true;
        }
        return false;
    }

    private static IOException unsupported(String detail) {
        return new IOException("Unsupported native blueprint: " + detail);
    }
}
