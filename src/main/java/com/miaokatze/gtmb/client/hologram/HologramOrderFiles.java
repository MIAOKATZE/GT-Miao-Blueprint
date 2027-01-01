// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.UUID;

import net.minecraft.nbt.NBTTagCompound;

import com.miaokatze.gtmb.hologram.HologramBlueprintArtifact;
import com.miaokatze.gtmb.hologram.HologramOrderRecovery;
import com.miaokatze.gtmb.hologram.HologramSnapshotCodec;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintLimits;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintPairStore;
import com.miaokatze.miaokatzecore.api.io.AtomicFilePublisher;

/** Immutable private copies. Neither the source library nor the server's evictable construction cache owns them. */
final class HologramOrderFiles {

    private static final int SETTINGS_LIMIT = 8 << 20;
    private final Path root;
    private final String server, owner;

    HologramOrderFiles(Path data, String address, UUID actor) {
        root = data;
        server = HologramBlueprintArtifact.hash(address.getBytes(StandardCharsets.UTF_8));
        owner = actor.toString();
    }

    private static Path child(Path directory, String name) throws IOException {
        var next = directory.resolve(name);
        if (Files.notExists(next, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(next);
        if (!Files.isDirectory(next, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid preview directory");
        return next;
    }

    Path directory() throws IOException {
        return child(child(child(child(root.toRealPath(), "gtmb-cache"), "ae-orders"), server), owner);
    }

    private Path file(String id, String suffix) throws IOException {
        if (!HologramLibraryClient.canonicalProjectorId(id)) throw new IOException("Invalid order ID");
        return directory().resolve(id + suffix);
    }

    /** Only the final atomic metadata publication makes the independently verified copy usable. */
    void store(NBTTagCompound snapshot, NBTTagCompound options, byte[] data) throws IOException {
        String id = snapshot.getString("id");
        if (data != null) {
            if (data.length == 0 || data.length > NativeBlueprintLimits.FILE_BYTES)
                throw new IOException("Invalid GTNB");
            String actual = HologramBlueprintArtifact.hash(data);
            if (!snapshot.getString("sha")
                .isEmpty() && !actual.equals(snapshot.getString("sha")))
                throw new IOException("Source changed during order");
            snapshot.setString("sha", actual);
        }
        if (!HologramOrderRecovery.valid(snapshot) || (data == null) != "site".equals(snapshot.getString("kind")))
            throw new IOException("Invalid order metadata");
        options.setTag("snapshot", snapshot.copy());
        var encoded = HologramSnapshotCodec.compress(options);
        if (encoded.length > SETTINGS_LIMIT) throw new IOException("Preview too large");
        Path meta = file(id, ".nbt");
        Path source = file(id, ".gtnb");
        if (Files.exists(meta, LinkOption.NOFOLLOW_LINKS) || Files.exists(source, LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Duplicate order");
        if (data != null) AtomicFilePublisher.publishAtomic(source, data);
        try {
            AtomicFilePublisher.publishAtomic(meta, encoded);
        } catch (IOException failure) {
            Files.deleteIfExists(source);
            throw failure;
        }
    }

    NBTTagCompound load(NBTTagCompound summary) throws IOException {
        var path = file(summary.getString("id"), ".nbt");
        var details = HologramSnapshotCodec.decode(NativeBlueprintPairStore.readRegular(path, SETTINGS_LIMIT));
        var saved = details.getCompoundTag("snapshot");
        if (!HologramOrderRecovery.valid(saved) || !saved.getString("id")
            .equals(summary.getString("id"))
            || !saved.getString("kind")
                .equals(summary.getString("kind"))
            || !saved.getString("sha")
                .equals(summary.getString("sha"))
            || saved.getInteger("x") != summary.getInteger("x")
            || saved.getInteger("y") != summary.getInteger("y")
            || saved.getInteger("z") != summary.getInteger("z")
            || saved.getBoolean("voucher") != summary.getBoolean("voucher")
            || saved.getBoolean("locked") != summary.getBoolean("locked"))
            throw new IOException("Order does not match this preview");
        return details;
    }

    /** Archive may remove the order files while the restored projection is still visible. Give it its own pair. */
    NativeBlueprintPairStore.Receipt liveCopy(NBTTagCompound saved) throws IOException {
        var data = NativeBlueprintPairStore
            .readRegular(file(saved.getString("id"), ".gtnb"), NativeBlueprintLimits.FILE_BYTES);
        if (!HologramBlueprintArtifact.hash(data)
            .equals(saved.getString("sha"))) throw new IOException("Order preview changed");
        return NativeBlueprintPairStore.writeTemporary(
            child(directory(), "active"),
            "local_" + UUID.randomUUID(),
            data,
            com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintPng.blankPreview());
    }

    void discard(String id) throws IOException {
        Files.deleteIfExists(file(id, ".gtnb"));
        Files.deleteIfExists(file(id, ".nbt"));
    }
}
