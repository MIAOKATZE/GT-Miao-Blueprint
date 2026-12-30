// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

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

    private static final int LEGACY = 1;
    private static final int DEFERRED = 2;
    private static final String DEFERRED_PHASE = "deferred";
    private static final String SETTLED = "settled";

    private final Path file;
    private final int version;
    private final String owner;
    private final UUID request;
    private final int originalDimension;
    private final NBTTagCompound receipt;
    private byte[] storedBytes;
    private byte[] unverifiedBytes;
    private boolean unverifiedSettlement;
    private long revision;
    private boolean settled;

    private HologramPrepaidJournal(Path file, NBTTagCompound receipt, byte[] storedBytes) {
        this.file = file;
        this.receipt = receipt;
        this.storedBytes = storedBytes;
        version = receipt.getInteger("version");
        owner = receipt.getString("player");
        request = UUID.fromString(receipt.getString("id"));
        originalDimension = receipt.getInteger("dimension");
        revision = receipt.getLong("revision");
        settled = SETTLED.equals(receipt.getString("phase"));
    }

    static HologramPrepaidJournal open(EntityPlayerMP player, UUID request) {
        HologramPrepaidJournal journal = prepare(player, request, LEGACY);
        journal.ensureDirectory(player);
        journal.persist();
        return journal;
    }

    static HologramPrepaidJournal deferred(EntityPlayerMP player, UUID request) {
        return prepare(player, request, DEFERRED);
    }

    private static HologramPrepaidJournal prepare(EntityPlayerMP player, UUID request, int version) {
        HologramPrepaidJournal previous = load(player);
        if (previous != null && (!previous.settled() || previous.request()
            .equals(request))) throw new IllegalStateException("预扣凭据已存在，请先核对原施工与材料结算。");
        Path file = path(player);
        if (previous != null && !previous.file.equals(file))
            throw unavailable(new IOException("Construction save changed"));
        byte[] expected = previous == null ? null : previous.storedBytes;
        NBTTagCompound receipt = new NBTTagCompound();
        receipt.setInteger("version", version);
        receipt.setString("id", request.toString());
        receipt.setString(
            "player",
            player.getUniqueID()
                .toString());
        receipt.setInteger("dimension", player.dimension);
        receipt.setLong("revision", 0L);
        receipt.setString("phase", version == LEGACY ? "opened" : DEFERRED_PHASE);
        receipt.setTag("balance", new NBTTagList());
        receipt.setLong("spent", 0L);
        return new HologramPrepaidJournal(file, receipt, expected);
    }

    static Path path(EntityPlayerMP player) {
        try {
            return HologramConstructionJournal.prepaidPath(player, false);
        } catch (IOException | RuntimeException failure) {
            throw unavailable(failure);
        }
    }

    void ensureDirectory(EntityPlayerMP player) {
        try {
            if (!file.equals(path(player))) throw new IOException("Construction save changed");
            if (!file.equals(HologramConstructionJournal.prepaidPath(player, true)))
                throw new IOException("Construction save changed");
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

    Path file() {
        return file;
    }

    boolean legacy() {
        return version == LEGACY;
    }

    boolean published() {
        reconcilePublication();
        return revision > 0;
    }

    void requireCurrent() {
        reconcilePublication();
        try {
            if (!Arrays.equals(storedBytes, HologramConstructionJournal.readBytes(file)))
                throw new IOException("Prepaid receipt revision changed");
        } catch (IOException | RuntimeException failure) {
            throw unavailable(failure);
        }
    }

    boolean settled() {
        return settled;
    }

    NBTTagCompound receipt() {
        return receipt;
    }

    void persist() {
        reconcilePublication();
        if (settled || SETTLED.equals(receipt.getString("phase"))) throw new IllegalStateException("预扣凭据已结清。");
        publish((NBTTagCompound) receipt.copy());
    }

    void settle() {
        reconcilePublication();
        if (settled) return;
        if (!clearToSettle()) throw new IllegalStateException("预扣凭据尚有余额或待确认操作。");
        NBTTagCompound marker = new NBTTagCompound();
        marker.setInteger("version", version);
        marker.setString("id", request.toString());
        marker.setString("player", owner);
        marker.setInteger("dimension", originalDimension);
        marker.setLong("revision", revision);
        marker.setString("phase", SETTLED);
        marker.setTag("balance", new NBTTagList());
        marker.setLong("spent", receipt.getLong("spent"));
        publish(marker);
    }

    private boolean validReceipt() {
        String phase = receipt.getString("phase");
        return receipt.hasKey("version", 3) && receipt.getInteger("version") == version
            && (version == LEGACY && !phase.isEmpty()
                || version == DEFERRED && (DEFERRED_PHASE.equals(phase) || SETTLED.equals(phase)))
            && request.toString()
                .equals(receipt.getString("id"))
            && owner.equals(receipt.getString("player"))
            && receipt.hasKey("dimension", 3)
            && receipt.getInteger("dimension") == originalDimension
            && receipt.hasKey("revision", 4)
            && receipt.getLong("revision") == revision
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

    /** A failed publication can have reached the file before its acknowledgement failed. */
    private void reconcilePublication() {
        if (unverifiedBytes == null) return;
        try {
            byte[] actual = HologramConstructionJournal.readBytes(file);
            if (Arrays.equals(actual, unverifiedBytes)) acknowledgePublication(Math.addExact(revision, 1L));
            else if (Arrays.equals(actual, storedBytes)) {
                unverifiedBytes = null;
                unverifiedSettlement = false;
            } else throw new IOException("Prepaid receipt path or revision changed");
        } catch (IOException | RuntimeException failure) {
            throw unavailable(failure);
        }
    }

    private void acknowledgePublication(long updated) {
        storedBytes = unverifiedBytes;
        revision = updated;
        receipt.setLong("revision", revision);
        if (unverifiedSettlement) {
            receipt.setString("phase", SETTLED);
            settled = true;
        }
        unverifiedBytes = null;
        unverifiedSettlement = false;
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
            unverifiedBytes = bytes;
            unverifiedSettlement = SETTLED.equals(next.getString("phase"));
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
            acknowledgePublication(updated);
        } catch (IOException | RuntimeException failure) {
            throw unavailable(failure);
        }
    }

    private static IllegalStateException unavailable(Exception cause) {
        return new IllegalStateException("无法核对或保存预扣凭据，原件已保留。", cause);
    }
}
