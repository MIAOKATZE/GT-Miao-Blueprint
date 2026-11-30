// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.miaokatzecore.api.io.AtomicFilePublisher;

/** Server-thread storage for one player's construction prepayment in one save. */
final class HologramPrepaidJournal {

    private static final int VERSION = 1;
    private static final String SETTLED = "settled";

    private final Path file;
    private final String owner;
    private final UUID request;
    private final int originalDimension;
    private final NBTTagCompound receipt;
    private byte[] storedBytes;
    private long revision;
    private boolean settled;

    private HologramPrepaidJournal(Path file, NBTTagCompound receipt, byte[] storedBytes) {
        this.file = file;
        this.receipt = receipt;
        this.storedBytes = storedBytes;
        owner = receipt.getString("player");
        request = UUID.fromString(receipt.getString("id"));
        originalDimension = receipt.getInteger("dimension");
        revision = receipt.getLong("revision");
        settled = SETTLED.equals(receipt.getString("phase"));
    }

    static HologramPrepaidJournal open(EntityPlayerMP player, UUID request) {
        HologramPrepaidJournal previous = load(player);
        if (previous != null && (!previous.settled() || previous.request()
            .equals(request))) throw new IllegalStateException("预扣凭据已存在，请先核对原施工与材料结算。");
        try {
            Path file = HologramConstructionJournal.prepaidPath(player, true);
            byte[] expected = previous == null ? null : previous.storedBytes;
            if (previous != null && !previous.file.equals(file)) throw new IOException("Construction save changed");
            NBTTagCompound receipt = new NBTTagCompound();
            receipt.setInteger("version", VERSION);
            receipt.setString("id", request.toString());
            receipt.setString(
                "player",
                player.getUniqueID()
                    .toString());
            receipt.setInteger("dimension", player.dimension);
            receipt.setLong("revision", 0L);
            receipt.setString("phase", "opened");
            receipt.setTag("balance", new NBTTagList());
            receipt.setLong("spent", 0L);
            HologramPrepaidJournal journal = new HologramPrepaidJournal(file, receipt, expected);
            journal.persist();
            return journal;
        } catch (IOException failure) {
            throw unavailable(failure);
        }
    }

    /** The save root is shared across dimensions. A different save has its own independent receipts. */
    static HologramPrepaidJournal load(EntityPlayerMP player) {
        try {
            Path file = HologramConstructionJournal.prepaidPath(player, false);
            byte[] bytes = HologramConstructionJournal.readBytes(file);
            if (bytes == null) return null;
            NBTTagCompound receipt = HologramSnapshotCodec.decode(bytes);
            HologramPrepaidJournal journal = new HologramPrepaidJournal(file, receipt, bytes);
            if (!player.getUniqueID()
                .toString()
                .equals(journal.owner) || journal.revision <= 0
                || !journal.validReceipt()
                || journal.settled && !journal.clearToSettle())
                throw new IOException("Invalid prepaid receipt: " + file.getFileName());
            return journal;
        } catch (IOException | RuntimeException failure) {
            throw unavailable(failure);
        }
    }

    /** Unreadable evidence must block a new payment just as an identified unsettled receipt does. */
    static boolean pending(EntityPlayerMP player) {
        try {
            HologramPrepaidJournal journal = load(player);
            return journal != null && !journal.settled();
        } catch (IllegalStateException unreadable) {
            return true;
        }
    }

    UUID request() {
        return request;
    }

    boolean settled() {
        return settled;
    }

    NBTTagCompound receipt() {
        return receipt;
    }

    void persist() {
        if (settled || SETTLED.equals(receipt.getString("phase"))) throw new IllegalStateException("预扣凭据已结清。");
        publish((NBTTagCompound) receipt.copy());
    }

    void settle() {
        if (settled) return;
        if (!clearToSettle()) throw new IllegalStateException("预扣凭据尚有余额或待确认操作。");
        NBTTagCompound marker = new NBTTagCompound();
        marker.setInteger("version", VERSION);
        marker.setString("id", request.toString());
        marker.setString("player", owner);
        marker.setInteger("dimension", originalDimension);
        marker.setLong("revision", revision);
        marker.setString("phase", SETTLED);
        marker.setTag("balance", new NBTTagList());
        marker.setLong("spent", receipt.getLong("spent"));
        publish(marker);
        receipt.setString("phase", SETTLED);
        settled = true;
    }

    private boolean validReceipt() {
        return receipt.hasKey("version", 3) && receipt.getInteger("version") == VERSION
            && request.toString()
                .equals(receipt.getString("id"))
            && owner.equals(receipt.getString("player"))
            && receipt.hasKey("dimension", 3)
            && receipt.getInteger("dimension") == originalDimension
            && receipt.hasKey("revision", 4)
            && receipt.getLong("revision") == revision
            && !receipt.getString("phase")
                .isEmpty()
            && receipt.hasKey("spent", 4)
            && receipt.getLong("spent") >= 0L
            && receipt.getTag("balance") instanceof NBTTagList balance
            && (balance.tagCount() == 0 || balance.func_150303_d() == 10)
            && optionalCompound("debitPending")
            && optionalCompound("refundPending")
            && optionalCompound("cellPending");
    }

    private boolean optionalCompound(String key) {
        return !receipt.hasKey(key) || receipt.hasKey(key, 10);
    }

    private boolean clearToSettle() {
        if (receipt.hasKey("debitPending") || receipt.hasKey("refundPending") || receipt.hasKey("cellPending"))
            return false;
        return receipt.getTag("balance") instanceof NBTTagList balance && balance.tagCount() == 0;
    }

    private void publish(NBTTagCompound next) {
        if (!validReceipt()) throw new IllegalStateException("预扣凭据标识已变化，原件已保留。");
        try {
            Path directory = file.getParent();
            if (!directory.equals(directory.toRealPath())
                || !Arrays.equals(storedBytes, HologramConstructionJournal.readBytes(file)))
                throw new IOException("Prepaid receipt path or revision changed");
            long updated = Math.addExact(revision, 1L);
            next.setLong("revision", updated);
            byte[] bytes = HologramSnapshotCodec.compress(next);
            if (bytes.length > HologramConstructionJournal.FILE_LIMIT)
                throw new IOException("Prepaid receipt exceeds byte budget");
            long started = System.nanoTime();
            try {
                AtomicFilePublisher.publishAtomic(file, bytes);
            } catch (IOException | RuntimeException failure) {
                // A cleanup error can occur after the replacement. Only the exact new revision proves it was written.
                byte[] actual;
                try {
                    actual = HologramConstructionJournal.readBytes(file);
                } catch (IOException | RuntimeException verification) {
                    failure.addSuppressed(verification);
                    throw failure;
                }
                if (!Arrays.equals(bytes, actual)) throw failure;
            }
            HologramConstructionJournal.publishNanos += System.nanoTime() - started;
            HologramConstructionJournal.publications++;
            storedBytes = bytes;
            revision = updated;
            receipt.setLong("revision", revision);
        } catch (IOException | RuntimeException failure) {
            throw unavailable(failure);
        }
    }

    private static IllegalStateException unavailable(Exception cause) {
        return new IllegalStateException("无法核对或保存预扣凭据，原件已保留。", cause);
    }
}
