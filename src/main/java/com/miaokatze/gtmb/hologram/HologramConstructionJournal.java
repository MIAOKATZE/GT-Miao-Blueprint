// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

import net.minecraft.block.Block;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraftforge.common.util.BlockSnapshot;

import com.miaokatze.miaokatzecore.api.io.AtomicFilePublisher;

/** A suspended cell owns both world and payment evidence. Only Transaction may settle its payment. */
final class HologramConstructionJournal {

    static final String KEY = "gtmbConstructionRecovery";
    private static final String SCOPED_UNCERTAINTY = "scopeUncertainReason";
    private static final String SCOPED_PUBLICATION_FAILED = "scopePublicationFailed";
    private static final String RETIRED = "retired-unknown-keep-live-state";
    static final int FILE_LIMIT = 32 * 1024 * 1024;
    private static final Set<EntityPlayer> LOADED = Collections.newSetFromMap(new WeakHashMap<EntityPlayer, Boolean>());
    private static final Map<EntityPlayer, Publication> LAST_PUBLICATION = new WeakHashMap<>();
    // Package-private storage seam for isolated contract fixtures; production always uses the world's save root.
    static final ThreadLocal<Path> STORAGE_ROOT = new ThreadLocal<>();
    static long publications, publishNanos, publicationCacheHits;

    /** Only bytes published successfully by this player in this exact save root can bypass decoding. */
    private static final class Publication {

        final Path file;
        final String player, id;
        final long revision;
        final byte[] bytes;

        Publication(Path file, NBTTagCompound journal, byte[] bytes) {
            this.file = file;
            player = journal.getString("player");
            id = journal.getString("id");
            revision = journal.getLong("revision");
            this.bytes = bytes;
        }

        boolean matches(Path candidate, EntityPlayer actor, NBTTagCompound journal, byte[] current) {
            return file.equals(candidate) && player.equals(
                actor.getUniqueID()
                    .toString())
                && id.equals(journal.getString("id"))
                && revision == journal.getLong("revision")
                && Arrays.equals(bytes, current);
        }
    }

    private HologramConstructionJournal() {}

    static NBTTagCompound owner(EntityPlayer player) {
        NBTTagCompound data = player.getEntityData();
        if (data.getTag(EntityPlayer.PERSISTED_NBT_TAG) instanceof NBTTagCompound owned) return owned;
        var created = new NBTTagCompound();
        data.setTag(EntityPlayer.PERSISTED_NBT_TAG, created);
        return created;
    }

    static boolean unreadable(EntityPlayer player) {
        return owner(player).getTag(KEY) instanceof NBTTagCompound journal
            && "unreadable".equals(journal.getString("phase"));
    }

    static boolean pending(EntityPlayer player) {
        if (!LOADED.contains(player)) {
            NBTTagCompound attached = owner(player).getCompoundTag(KEY);
            try {
                Path file = path(player, player.worldObj, false);
                NBTTagCompound saved = read(file);
                if (saved != null) {
                    if (!identified(player, saved)) throw new IOException("Invalid construction recovery identity");
                    // A different save root cannot erase or replace this player's exact scoped evidence.
                    if (attached.hasKey(SCOPED_UNCERTAINTY, 8)
                        && (attached.getBoolean(SCOPED_PUBLICATION_FAILED) || !saved.hasKey(SCOPED_UNCERTAINTY, 8)
                            || !sameReceipt(attached, saved)
                            || saved.getLong("revision") < attached.getLong("revision"))
                        && (!(isRetirement(saved) || !sameReceipt(attached, saved))
                            || !retired(player, file, attached))) {
                        LOADED.add(player);
                        return true;
                    }
                    if ("settled".equals(saved.getString("phase"))) owner(player).removeTag(KEY);
                    else owner(player).setTag(KEY, saved);
                } else if (attached.hasKey(SCOPED_UNCERTAINTY, 8) && retired(player, file, attached)) {
                    owner(player).removeTag(KEY);
                } else if (unreadable(player)) {
                    // A gap during manual replacement is neither clearance nor a completed load.
                    return true;
                }
                LOADED.add(player);
            } catch (IOException | RuntimeException failure) {
                if (attached.hasKey(SCOPED_UNCERTAINTY, 8)) {
                    LOADED.add(player);
                    return true;
                }
                NBTTagCompound blocked = new NBTTagCompound();
                blocked.setString("phase", "unreadable");
                blocked.setString("failure", failure.toString());
                owner(player).setTag(KEY, blocked);
                return true;
            }
        }
        return owner(player).hasKey(KEY);
    }

    /** Only a validated new construction may relinquish an earlier, durably identified unknown result. */
    static boolean closePrevious(EntityPlayerMP player) throws IOException {
        if (!pending(player)) return false;
        NBTTagCompound owned = owner(player);
        NBTTagCompound journal = owned.getCompoundTag(KEY);
        if ("unreadable".equals(journal.getString("phase")))
            throw new IOException("无法读取原施工凭据，已保留原件：" + journal.getString("failure"));
        if (!identified(player, journal)) throw new IOException("原施工凭据身份或持久发布无法核实，已保留原件。");
        Path file = path(player, player.worldObj, false);
        NBTTagCompound saved = read(file);
        if (saved == null || !identified(player, saved) || !sameReceipt(journal, saved))
            throw new IOException("当前存档中未找到同一份原施工凭据，已保留原件。");
        if (isRetirement(saved) && retired(player, file, journal)) {
            // A slot replacement may have succeeded even though its publication returned an error.
            owned.removeTag(KEY);
            LAST_PUBLICATION.remove(player);
            return true;
        }
        if (!interrupted(journal) || !interrupted(saved) && !"settled".equals(saved.getString("phase")))
            throw new IOException("原施工凭据尚未停止或状态无法核实，已保留原件。");

        NBTTagCompound marker = settled(saved);
        marker.setString("resolution", RETIRED);
        Path witness = witness(file, journal);
        NBTTagCompound previous = read(witness);
        boolean different = !saved.equals(journal);
        if (different) {
            // An older failed scoped publication can leave two versions of this same receipt.
            // Keep both; neither revision implies that the corresponding material/world change happened.
            preserveVersion(witness.resolveSibling(witness.getFileName() + ".stored"), saved);
            preserveVersion(witness.resolveSibling(witness.getFileName() + ".player"), journal);
        }
        if (previous == null) {
            NBTTagCompound proof = (NBTTagCompound) marker.copy();
            proof.setLong("revision", Math.max(saved.getLong("revision"), journal.getLong("revision")));
            if (!different && journal.hasKey("settlementPayment", 10))
                proof.setTag("settlementPayment", journal.getCompoundTag("settlementPayment"));
            write(witness, proof);
        } else if (!retired(player, journal, previous) || !retired(player, saved, previous)) {
            throw new IOException("原施工凭据终态标记发生冲突，已保留原件。");
        }
        try {
            // Keep the ordinary slot reusable only after the original retirement witness is durable.
            persist(player, marker);
        } catch (RuntimeException failure) {
            throw new IOException("无法发布原施工凭据的终态，已保留原件。", failure);
        }
        owned.removeTag(KEY);
        LAST_PUBLICATION.remove(player);
        return true;
    }

    private static void preserveVersion(Path file, NBTTagCompound journal) throws IOException {
        NBTTagCompound previous = read(file);
        if (previous == null) write(file, journal);
        else if (!previous.equals(journal)) throw new IOException("原施工凭据副本发生冲突，已保留原件。");
    }

    private static boolean interrupted(NBTTagCompound journal) {
        return switch (journal.getString("phase")) {
            case "suspended", "external-pending", "world-pending", "paid" -> true;
            default -> false;
        };
    }

    /** Best-effort compaction of this player's legacy settled slot, preserving its revision. */
    static void compactSettled(EntityPlayerMP player) {
        try {
            Path file = path(player, player.worldObj, false);
            NBTTagCompound saved = read(file);
            if (saved == null || !"settled".equals(saved.getString("phase")) || !identified(player, saved)) return;
            NBTTagCompound compact = settled(saved);
            if (!compact.equals(saved)) write(file, compact);
        } catch (IOException | RuntimeException failure) {
            com.miaokatze.gtmb.main.GTMiaoBlueprint.LOG.debug("Settled construction recovery was left intact", failure);
        }
    }

    private static boolean identified(EntityPlayer player, NBTTagCompound journal) {
        return journal.hasKey("version", 3) && journal.getInteger("version") == 1
            && journal.hasKey("dimension", 3)
            && journal.hasKey("durable", 1)
            && journal.getBoolean("durable")
            && journal.hasKey("revision", 4)
            && journal.getLong("revision") > 0
            && player.getUniqueID()
                .toString()
                .equals(journal.getString("player"))
            && journal.getString("id")
                .matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    }

    private static boolean sameReceipt(NBTTagCompound first, NBTTagCompound second) {
        return first.getString("id")
            .equals(second.getString("id")) && first.getInteger("version") == second.getInteger("version")
            && first.getString("player")
                .equals(second.getString("player"))
            && first.getInteger("dimension") == second.getInteger("dimension");
    }

    private static boolean retired(EntityPlayer player, Path file, NBTTagCompound attached) throws IOException {
        if (!identified(player, attached)) return false;
        NBTTagCompound marker = read(witness(file, attached));
        return marker != null && retired(player, attached, marker);
    }

    private static boolean retired(EntityPlayer player, NBTTagCompound attached, NBTTagCompound marker) {
        return identified(player, marker) && isRetirement(marker)
            && sameReceipt(attached, marker)
            && marker.getLong("revision") >= attached.getLong("revision");
    }

    private static boolean isRetirement(NBTTagCompound journal) {
        return "settled".equals(journal.getString("phase")) && RETIRED.equals(journal.getString("resolution"));
    }

    private static Path witness(Path file, NBTTagCompound journal) {
        return file.resolveSibling(file.getFileName() + "." + journal.getString("id") + ".retired.nbt");
    }

    private static NBTTagCompound read(Path file) throws IOException {
        byte[] bytes = readBytes(file);
        return bytes == null ? null : HologramSnapshotCodec.decode(bytes);
    }

    static byte[] readBytes(Path file) throws IOException {
        if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return null;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > FILE_LIMIT)
            throw new IOException("Invalid construction recovery file: " + file.getFileName());
        return Files.readAllBytes(file);
    }

    private static void write(Path file, NBTTagCompound journal) throws IOException {
        byte[] bytes = HologramSnapshotCodec.compress(journal);
        if (bytes.length > FILE_LIMIT) throw new IOException("Construction journal exceeds byte budget");
        AtomicFilePublisher.publishAtomic(file, bytes);
    }

    private static Path path(EntityPlayer player) throws IOException {
        return path(player, player.worldObj);
    }

    private static Path path(EntityPlayer player, World world) throws IOException {
        return path(player, world, true);
    }

    static Path prepaidPath(EntityPlayerMP player, boolean createDirectory) throws IOException {
        Path cell = path(player, player.worldObj, createDirectory);
        return cell.resolveSibling(player.getUniqueID() + ".prepaid.nbt");
    }

    private static Path path(EntityPlayer player, World world, boolean createDirectory) throws IOException {
        Path root = STORAGE_ROOT.get() == null ? world.getSaveHandler()
            .getWorldDirectory()
            .toPath()
            .toRealPath()
            : STORAGE_ROOT.get()
                .toRealPath();
        Path directory = root.resolve("gtmb-construction-recovery");
        if (Files.isSymbolicLink(directory)) throw new IOException("Recovery directory may not be a symbolic link");
        if (createDirectory) Files.createDirectories(directory);
        return directory.resolve(
            player.getUniqueID()
                .toString() + ".nbt");
    }

    static void persist(EntityPlayer player, NBTTagCompound journal) {
        persist(player, journal, player.worldObj, false);
    }

    static void publishContainerOperation(EntityPlayer player, NBTTagCompound journal, NBTTagCompound operation) {
        persist(player, journal, player.worldObj, false, operation);
    }

    private static void persist(EntityPlayer player, NBTTagCompound journal, World world, boolean rejectLink) {
        persist(player, journal, world, rejectLink, null);
    }

    private static void persist(EntityPlayer player, NBTTagCompound journal, World world, boolean rejectLink,
        NBTTagCompound containerOperation) {
        try {
            Path file = path(player, world);
            if (rejectLink && Files.isSymbolicLink(file))
                throw new IOException("Invalid scoped recovery file; no evidence overwritten");
            if (Files.exists(file)) {
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > FILE_LIMIT)
                    throw new IOException("Invalid existing recovery file; no evidence overwritten");
                byte[] currentBytes = Files.readAllBytes(file);
                Publication previous = LAST_PUBLICATION.get(player);
                if (previous != null && previous.matches(file, player, journal, currentBytes)) {
                    publicationCacheHits++;
                } else {
                    NBTTagCompound current = HologramSnapshotCodec.decode(currentBytes);
                    boolean sameId = journal.getString("id")
                        .equals(current.getString("id"));
                    boolean reusable = sameId ? journal.getLong("revision") == current.getLong("revision")
                        : "settled".equals(current.getString("phase"));
                    if (!identified(player, current) || !reusable)
                        throw new IOException(
                            "Construction recovery identity/revision conflict; no evidence overwritten");
                }
            }
            if (containerOperation == null) journal.setBoolean("durable", true);
            NBTTagCompound published = (NBTTagCompound) journal.copy();
            published.setBoolean("durable", true);
            published.setLong("revision", journal.getLong("revision") + 1);
            if (containerOperation != null) {
                published.setTag("operation", containerOperation);
                published.setString("phase", "external-pending");
            }
            byte[] bytes = HologramSnapshotCodec.compress(published);
            if (bytes.length > FILE_LIMIT) throw new IOException("Construction journal exceeds byte budget");
            long started = System.nanoTime();
            try {
                AtomicFilePublisher.publishAtomic(file, bytes);
            } catch (IOException | RuntimeException failure) {
                if (containerOperation != null) {
                    // Cleanup can fail after atomic replacement. Reconcile only the exact bytes we attempted,
                    // so rollback can close that revision while the provider is still refused.
                    try {
                        if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) && Files.size(file) == bytes.length
                            && Arrays.equals(bytes, Files.readAllBytes(file))) {
                            journal.setBoolean("durable", true);
                            journal.setLong("revision", published.getLong("revision"));
                        }
                    } catch (IOException | RuntimeException verification) {
                        failure.addSuppressed(verification);
                    }
                }
                throw failure;
            }
            journal.setBoolean("durable", true);
            journal.setLong("revision", published.getLong("revision"));
            if (containerOperation != null) {
                journal.setTag("operation", containerOperation);
                journal.setString("phase", "external-pending");
            }
            LAST_PUBLICATION.put(player, new Publication(file, published, bytes));
            publishNanos += System.nanoTime() - started;
            publications++;
        } catch (IOException failure) {
            throw new IllegalStateException("Cannot persist construction recovery; external mutation blocked", failure);
        }
    }

    /**
     * Only the abnormal scoped path publishes main-stock evidence. Never follow a callback's replacement
     * world/stock or overwrite a different journal now occupying the actor's recovery slot.
     */
    static boolean retainScopedUncertainty(EntityPlayer player, NBTTagCompound exact, World original, String reason) {
        if (exact == null || original == null) return false;
        NBTTagCompound owned = owner(player);
        if (owned.hasKey(KEY) && owned.getTag(KEY) != exact) return false;
        if (!owned.hasKey(KEY)) owned.setTag(KEY, exact);
        exact.setString(SCOPED_UNCERTAINTY, reason);
        exact.setString("phase", "suspended");
        exact.removeTag(SCOPED_PUBLICATION_FAILED);
        try {
            persist(player, exact, original, true);
            return true;
        } catch (RuntimeException | LinkageError failure) {
            exact.setBoolean(SCOPED_PUBLICATION_FAILED, true);
            return false;
        }
    }

    private enum ScopedReceipt {
        VERIFIED,
        WRONG_DIMENSION,
        PUBLICATION_FAILED,
        NOT_DURABLE,
        MISSING,
        UNSAFE,
        UNREADABLE,
        MISMATCH
    }

    private static ScopedReceipt originalScopedReceipt(EntityPlayerMP player, NBTTagCompound journal) {
        if (player.worldObj.provider.dimensionId != journal.getInteger("dimension"))
            return ScopedReceipt.WRONG_DIMENSION;
        if (journal.getBoolean(SCOPED_PUBLICATION_FAILED)) return ScopedReceipt.PUBLICATION_FAILED;
        if (!journal.getBoolean("durable")) return ScopedReceipt.NOT_DURABLE;
        try {
            Path file = path(player, player.worldObj, false);
            if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) return ScopedReceipt.MISSING;
            if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > FILE_LIMIT)
                return ScopedReceipt.UNSAFE;
            NBTTagCompound saved = HologramSnapshotCodec.decode(Files.readAllBytes(file));
            return saved.equals(journal) ? ScopedReceipt.VERIFIED : ScopedReceipt.MISMATCH;
        } catch (IOException | RuntimeException failure) {
            return ScopedReceipt.UNREADABLE;
        }
    }

    static String scopedStatus(EntityPlayerMP player, NBTTagCompound journal) {
        if (!journal.hasKey(SCOPED_UNCERTAINTY, 8)) return "";
        String cause = journal.getString(SCOPED_UNCERTAINTY);
        if (cause.length() > 160) cause = cause.substring(0, 160) + "…";
        return " currentDim=" + player.worldObj.provider.dimensionId
            + " originalReceipt="
            + originalScopedReceipt(player, journal).name()
            + " cause="
            + cause.replaceAll("\\p{Cntrl}", " ");
    }

    static void reload(EntityPlayer player) {
        LAST_PUBLICATION.remove(player);
        LOADED.remove(player);
        pending(player);
    }

    static NBTTagCompound begin(EntityPlayer player, int x, int y, int z, Block block, int meta, NBTTagCompound tile,
        ItemStack[] inventory) {
        return begin(player, x, y, z, block, meta, tile, inventory, -1);
    }

    static NBTTagCompound begin(EntityPlayer player, int x, int y, int z, Block block, int meta, NBTTagCompound tile,
        ItemStack[] inventory, int untouchedSlot) {
        if (pending(player)) throw new IllegalStateException("存在待核定施工凭据，施工已暂停；请联系管理员 /gtmb recovery");
        NBTTagCompound journal = new NBTTagCompound();
        journal.setInteger("version", 1);
        journal.setString(
            "id",
            UUID.randomUUID()
                .toString());
        journal.setString(
            "player",
            player.getUniqueID()
                .toString());
        journal.setInteger("dimension", player.worldObj.provider.dimensionId);
        journal.setInteger("x", x);
        journal.setInteger("y", y);
        journal.setInteger("z", z);
        journal.setString("block", String.valueOf(Block.blockRegistry.getNameForObject(block)));
        journal.setInteger("meta", meta);
        if (tile != null) journal.setTag("tile", tile.copy());
        if (untouchedSlot >= 0) journal.setInteger("untouchedProjectorSlot", untouchedSlot);
        if (inventory != null) journal.setTag("beforeInventory", inventory(inventory, untouchedSlot));
        journal.setString("phase", "reserved");
        owner(player).setTag(KEY, journal);
        return journal;
    }

    /** Modern actions persist only material slots actually touched by their transaction. */
    static NBTTagCompound beginAction(EntityPlayer player, int x, int y, int z, Block block, int meta,
        NBTTagCompound tile, int untouchedSlot) {
        NBTTagCompound journal = begin(player, x, y, z, block, meta, tile, null, untouchedSlot);
        journal.setBoolean("sparseLocal", true);
        journal.setTag("localSlots", new NBTTagList());
        return journal;
    }

    static NBTTagList inventory(ItemStack[] inventory) {
        return inventory(inventory, -1);
    }

    static NBTTagList inventory(ItemStack[] inventory, NBTTagCompound journal) {
        return inventory(inventory, untouchedSlot(journal));
    }

    private static NBTTagList inventory(ItemStack[] inventory, int untouchedSlot) {
        NBTTagList result = new NBTTagList();
        for (int i = 0; i < inventory.length; i++) {
            NBTTagCompound slot = new NBTTagCompound();
            slot.setInteger("slot", i);
            if (i != untouchedSlot && inventory[i] != null)
                slot.setTag("stack", HologramMaterials.itemReceipt(inventory[i]));
            result.appendTag(slot);
        }
        return result;
    }

    static ItemStack[] inventory(NBTTagList encoded) {
        ItemStack[] result = new ItemStack[encoded.tagCount()];
        for (int i = 0; i < result.length; i++) {
            NBTTagCompound slot = encoded.getCompoundTagAt(i);
            if (slot.getInteger("slot") != i) throw new IllegalStateException("无效库存凭据");
            result[i] = slot.hasKey("stack", 10) ? HologramMaterials.recoveryItem(slot.getCompoundTag("stack")) : null;
            if (slot.hasKey("stack", 10) && result[i] == null) throw new IllegalStateException("库存凭据中的原物品身份已无法解析，保留原件");
        }
        return result;
    }

    static void suspend(HologramSession session, HologramMaterials.Transaction transaction, Throwable failure) {
        transaction.snapshot();
        NBTTagCompound journal = owner(session.player).getCompoundTag(KEY);
        journal.setString("phase", "suspended");
        journal.setString(
            "failure",
            failure.getClass()
                .getName() + ": "
                + String.valueOf(failure.getMessage()));
        NBTTagCompound recovery = new NBTTagCompound();
        for (Object key : owner(session.player).func_150296_c()) {
            String name = String.valueOf(key);
            if (name.startsWith("gtmbHologram")) recovery.setTag(
                name,
                owner(session.player).getTag(name)
                    .copy());
        }
        journal.setTag("recoveryAtSuspend", recovery);
        session.job = 4;
        session.stopTick = true;
        session.defer = false;
        session.phase = "STOPPED";
        session.status = "施工结果待核定，已暂停并保留世界/付款凭据 " + journal.getString("id") + "；请联系管理员 /gtmb recovery";
        persist(session.player, journal);
    }

    /** Preserve every extra native write; generic admin rollback must not settle only the primary cell. */
    static void recordNativeSnapshots(HologramMaterials.Transaction transaction, List<BlockSnapshot> snapshots) {
        recordNativeSnapshots(transaction, snapshots, null);
    }

    static void recordNativeSnapshots(HologramMaterials.Transaction transaction, List<BlockSnapshot> snapshots,
        java.util.function.BooleanSupplier binding) {
        NBTTagCompound journal = transaction.journalReceipt();
        if (journal == null || snapshots == null || snapshots.isEmpty()) return;
        boolean multi = false;
        for (BlockSnapshot snapshot : snapshots)
            if (snapshot.dimId != journal.getInteger("dimension") || snapshot.x != journal.getInteger("x")
                || snapshot.y != journal.getInteger("y")
                || snapshot.z != journal.getInteger("z")) multi = true;
        if (!multi) return;
        NBTTagList evidence = new NBTTagList();
        for (BlockSnapshot snapshot : snapshots) {
            NBTTagCompound entry = new NBTTagCompound(), before = new NBTTagCompound();
            snapshot.writeToNBT(before);
            entry.setTag("before", before);
            evidence.appendTag(entry);
        }
        // Publish all originals in memory before any TE serialization callback can fail/re-enter.
        journal.setTag("nativeSnapshots", evidence);
        journal.setBoolean("nativeMultiCell", true);
        for (int i = 0; i < snapshots.size(); i++) {
            BlockSnapshot snapshot = snapshots.get(i);
            NBTTagCompound entry = evidence.getCompoundTagAt(i);
            World world = snapshot.getWorld();
            NBTTagCompound after = new NBTTagCompound();
            after.setString(
                "block",
                String
                    .valueOf(Block.blockRegistry.getNameForObject(world.getBlock(snapshot.x, snapshot.y, snapshot.z))));
            after.setInteger("meta", world.getBlockMetadata(snapshot.x, snapshot.y, snapshot.z));
            TileEntity tile = world.getTileEntity(snapshot.x, snapshot.y, snapshot.z);
            if (tile != null) {
                NBTTagCompound data = new NBTTagCompound();
                tile.writeToNBT(data);
                after.setTag("tile", data);
            }
            entry.setTag("candidate", after);
        }
        if (binding == null || binding.getAsBoolean()) transaction.checkpoint();
    }

    static void clear(EntityPlayer player) {
        NBTTagCompound journal = owner(player).getCompoundTag(KEY);
        if (journal.getBoolean("durable")) persist(player, settled(journal));
        owner(player).removeTag(KEY);
        LAST_PUBLICATION.remove(player);
    }

    private static NBTTagCompound settled(NBTTagCompound journal) {
        NBTTagCompound marker = new NBTTagCompound();
        marker.setInteger("version", journal.getInteger("version"));
        marker.setString("id", journal.getString("id"));
        marker.setString("player", journal.getString("player"));
        marker.setInteger("dimension", journal.getInteger("dimension"));
        marker.setLong("revision", journal.getLong("revision"));
        marker.setBoolean("durable", true);
        marker.setString("phase", "settled");
        // Scope protection on older attached copies still needs the presence of this field.
        if (journal.hasKey(SCOPED_UNCERTAINTY, 8)) marker.setString(SCOPED_UNCERTAINTY, "");
        if (journal.hasKey("resolution", 8)) marker.setString("resolution", journal.getString("resolution"));
        return marker;
    }

    private static int untouchedSlot(NBTTagCompound journal) {
        return journal.hasKey("untouchedProjectorSlot", 3) ? journal.getInteger("untouchedProjectorSlot") : -1;
    }

    // A single-cell receipt has no durable post-placement identity. Never remove a later occupant.
    private static boolean originalCell(World world, NBTTagCompound journal) {
        if (!journal.hasKey("x", 3) || !journal.hasKey("y", 3) || !journal.hasKey("z", 3)
            || !journal.hasKey("meta", 3)) return false;
        int x = journal.getInteger("x"), y = journal.getInteger("y"), z = journal.getInteger("z");
        if (!journal.getString("block")
            .equals(Block.blockRegistry.getNameForObject(world.getBlock(x, y, z)))
            || world.getBlockMetadata(x, y, z) != journal.getInteger("meta")) return false;
        TileEntity tile = world.getTileEntity(x, y, z);
        if (tile == null) return !journal.hasKey("tile");
        if (!journal.hasKey("tile", 10)) return false;
        try {
            return journal.getCompoundTag("tile")
                .equals(HologramNativeCapture.capture(tile)) && world.getTileEntity(x, y, z) == tile;
        } catch (IOException unavailable) {
            return false;
        }
    }

    /** Keep the exact receipt bound to the transaction until the settlement marker is durable. */
    static void beginSettlement(EntityPlayer player, NBTTagCompound journal) {
        if (owner(player).getTag(KEY) != journal) throw new IllegalStateException("施工凭据已变更，请重新核对凭据编号。");
        NBTTagCompound settlement = (NBTTagCompound) journal.copy();
        settlement.setTag("settlementPayment", settlement.getCompoundTag("payment"));
        settlement.setBoolean("settlementStarted", true);
        persist(player, settlement);
        journal.setTag("settlementPayment", settlement.getCompoundTag("settlementPayment"));
        journal.setBoolean("settlementStarted", true);
        journal.setLong("revision", settlement.getLong("revision"));
    }

    /** Explicit OP4 adjudication. No replay of unknown external calls; inventory must still match the frozen state. */
    static String resolve(EntityPlayerMP player, String id, String action) {
        boolean pending = pending(player);
        NBTTagCompound journal = owner(player).getCompoundTag(KEY);
        if (!pending || journal.getInteger("version") != 1
            || !id.equals(journal.getString("id"))
            || !player.getUniqueID()
                .toString()
                .equals(journal.getString("player")))
            throw new IllegalStateException("凭据版本、玩家或编号不匹配");
        if (journal.hasKey(SCOPED_UNCERTAINTY, 8)) {
            if (!"accept".equals(action)) throw new IllegalStateException("施工绑定或候选结果已变化，禁止自动补偿；请在原存档人工核定后 accept");
            if (originalScopedReceipt(player, journal) != ScopedReceipt.VERIFIED)
                throw new IllegalStateException("请返回原存档与维度并核对同一份持久施工凭据；未解除冻结");
        }
        if ("accept".equals(action)) {
            // The administrator accepts the live world and all existing deductions; no resource is issued.
            journal.setString("resolution", "accept-live-world-and-deductions");
            clear(player);
            return "已核定保留现场与已扣材料；未退款，请重新规划";
        }
        if (!"rollback".equals(action)) throw new IllegalStateException("核定操作仅支持 accept / rollback");
        if (journal.getBoolean("nativeMultiCell"))
            throw new IllegalStateException("原生多格操作需人工核对 nativeSnapshots；禁止仅恢复主格后退款，核定现场后使用 accept");
        if (journal.getBoolean("settlementStarted"))
            throw new IllegalStateException("这笔施工已开始退款，请核对返还记录后用 accept 结案。");
        if (journal.hasKey("operation") || journal.getBoolean("commitStarted"))
            throw new IllegalStateException("原生结果未知或补偿已开始，禁止重放；先核对 operation 并使用 extraction 核定实际量，或人工处理后 accept");
        if (player.worldObj.provider.dimensionId != journal.getInteger("dimension")
            || !player.worldObj.blockExists(journal.getInteger("x"), journal.getInteger("y"), journal.getInteger("z")))
            throw new IllegalStateException("请进入凭据原维度并加载原区块");
        if (!originalCell(player.worldObj, journal))
            throw new IllegalStateException("无法确认现场已恢复，请先核对并恢复原状再 rollback，或用 accept 保留现场且不退款。");
        int untouchedSlot = untouchedSlot(journal);
        boolean sparse = journal.getBoolean("sparseLocal");
        HologramMaterials.Transaction transaction = HologramMaterials.Transaction.resume(player, journal);
        if (sparse ? !transaction.localInventoryCurrent()
            : !inventory(player.inventory.mainInventory, untouchedSlot).equals(journal.getTagList("heldInventory", 10)))
            throw new IllegalStateException("库存已变化；请恢复暂停时完整库存后再核定，禁止覆盖当前物品");
        ItemStack[] before = sparse ? null : inventory(journal.getTagList("beforeInventory", 10));
        if (!sparse && before.length != player.inventory.mainInventory.length)
            throw new IllegalStateException("库存长度不匹配");
        if (!identified(player, journal) || !interrupted(journal)
            || originalScopedReceipt(player, journal) != ScopedReceipt.VERIFIED)
            throw new IllegalStateException("施工凭据与存档不符，请核对原存档中的凭据后重试。");

        beginSettlement(player, journal);
        journal.setString("resolution", "rollback-confirmed-world-and-payment");
        if (sparse) {
            transaction.rollbackAction();
        } else {
            transaction.rollbackExternal();
            for (int i = 0; i < before.length; i++)
                if (i != untouchedSlot) player.inventory.mainInventory[i] = before[i];
            transaction.afterInventoryRestore();
            player.inventory.markDirty();
            clear(player);
        }
        return "已按施工凭据退款，未交付的材料将继续排队返还。";
    }
}
