// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.client.hologram;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTSizeTracker;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.util.Session;

import com.miaokatze.gtmb.hologram.HologramHatchPreferences;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintNbt;

/** A player's client-local hatch presets, shared across worlds and servers in this instance. */
final class HologramConfigurationPresets {

    private static final int MAX_FILE_BYTES = 1024 * 1024, MAX_EXPANDED_BYTES = 16 * 1024 * 1024, MAX_PRESETS = 64,
        MAX_NAME = 32;
    private final Path file;
    private final Path legacy;
    private NBTTagCompound data = new NBTTagCompound();
    private long hatchBarRevision;

    long hatchBarRevision() {
        return hatchBarRevision;
    }

    NBTTagCompound hatchBar() {
        return (NBTTagCompound) data.getCompoundTag("hatchBar")
            .copy();
    }

    void saveHatchBar(NBTTagCompound bar) throws IOException {
        NBTTagCompound next = (NBTTagCompound) data.copy();
        next.setTag("hatchBar", bar);
        persist(next);
        hatchBarRevision++;
    }

    HologramConfigurationPresets(File file) {
        this(file.toPath(), null);
    }

    private static HologramConfigurationPresets presetStore;
    private static Session presetStoreSession;
    private static UUID presetStoreOwner;
    private static Path presetStoreDirectory;

    static HologramConfigurationPresets forClient(Minecraft minecraft) {
        if (minecraft == null) return null;
        var session = minecraft.getSession();
        if (session == null) return null;
        if (session == presetStoreSession) return presetStore;
        UUID owner = session.func_148256_e()
            .getId();
        if (owner == null) return null;
        Path directory = minecraft.mcDataDir.toPath()
            .toAbsolutePath()
            .normalize();
        if (presetStore == null || !owner.equals(presetStoreOwner) || !directory.equals(presetStoreDirectory)) {
            presetStore = HologramConfigurationPresets.forPlayer(directory.toFile(), owner);
            presetStoreOwner = owner;
            presetStoreDirectory = directory;
        }
        presetStoreSession = session;
        return presetStore;
    }

    static HologramConfigurationPresets forPlayer(File instance, UUID player) {
        Path config = instance.toPath()
            .resolve("config");
        Path directory = config.resolve("gtmb-hologram-presets");
        return new HologramConfigurationPresets(
            directory.resolve(player + ".nbt"),
            config.resolve("gtmb-hologram-presets.nbt"));
    }

    private HologramConfigurationPresets(Path file, Path legacy) {
        this.file = file;
        this.legacy = legacy;
        if (!Files.isRegularFile(file)) return;
        try {
            data = read(file);
        } catch (IOException | RuntimeException ignored) {
            // A damaged local preference cannot block construction or replace authoritative server state.
        }
    }

    private static NBTTagCompound read(Path path) throws IOException {
        if (Files.size(path) > MAX_FILE_BYTES) throw invalid("file_size", "预设文件过大。");
        byte[] compressed = Files.readAllBytes(path);
        if (compressed.length > MAX_FILE_BYTES) throw invalid("file_size", "预设文件过大。");
        byte[] raw = NativeBlueprintNbt.gunzip(compressed, MAX_FILE_BYTES, MAX_EXPANDED_BYTES, -1);
        try (DataInputStream input = new DataInputStream(new ByteArrayInputStream(raw))) {
            NBTTagCompound root = CompressedStreamTools.func_152456_a(input, new NBTSizeTracker(MAX_EXPANDED_BYTES));
            if (input.read() != -1) throw new IOException("Preset NBT has trailing bytes");
            return root;
        }
    }

    List<String> names() {
        List<String> names = new ArrayList<>();
        NBTTagList rows = data.getTagList("hatches", 10);
        for (int i = 0; i < Math.min(MAX_PRESETS, rows.tagCount()); i++) names.add(
            rows.getCompoundTagAt(i)
                .getString("name"));
        return names;
    }

    boolean containsName(String name) {
        // A matching row also counts when get() would return the empty-compound fallback for its profile.
        return namedRow(name) != null;
    }

    NBTTagCompound get(String name) {
        NBTTagCompound row = namedRow(name);
        return row == null ? null
            : (NBTTagCompound) row.getCompoundTag("profile")
                .copy();
    }

    private NBTTagCompound namedRow(String name) {
        return namedRow(data.getTagList("hatches", 10), name);
    }

    private static NBTTagCompound namedRow(NBTTagList rows, String name) {
        for (int i = 0; i < rows.tagCount(); i++) {
            NBTTagCompound row = rows.getCompoundTagAt(i);
            if (name.equals(row.getString("name"))) return row;
        }
        return null;
    }

    void save(String name, NBTTagCompound profile, boolean overwrite) throws IOException {
        name = validName(name);
        save(overwrite && containsName(name) ? name : "", name, profile);
    }

    void save(String previous, String name, NBTTagCompound profile) throws IOException {
        name = validName(name);
        validate(profile);
        NBTTagCompound next = (NBTTagCompound) data.copy();
        NBTTagList rows = next.getTagList("hatches", 10);
        NBTTagCompound row = previous.isEmpty() ? null : namedRow(rows, previous);
        if (row == null && !previous.isEmpty()) throw invalid("missing_preset", "预设已不存在。");
        validateDestination(rows, row, name);
        if (row == null) {
            row = new NBTTagCompound();
            rows.appendTag(row);
        }
        row.setString("name", name);
        row.setTag("profile", profile.copy());
        next.setTag("hatches", rows);
        persist(next);
    }

    void rename(String previous, String name) throws IOException {
        name = validName(name);
        NBTTagCompound next = (NBTTagCompound) data.copy();
        NBTTagList rows = next.getTagList("hatches", 10);
        NBTTagCompound row = namedRow(rows, previous);
        if (row == null) throw invalid("missing_preset", "预设已不存在。");
        validateDestination(rows, row, name);
        if (previous.equals(name)) return;
        row.setString("name", name);
        persist(next);
    }

    private static String validName(String name) throws IOException {
        String result = name.trim();
        if (result.isEmpty() || result.length() > MAX_NAME) throw invalid("invalid_name", "请输入 1–32 个字符的预设名称。");
        return result;
    }

    private static void validateDestination(NBTTagList rows, NBTTagCompound row, String name) throws IOException {
        NBTTagCompound existing = namedRow(rows, name);
        if (existing != null && existing != row) throw invalid("name_taken", "这个名称已被使用，请换一个。");
        if (row == null && rows.tagCount() >= MAX_PRESETS) throw invalid("preset_limit", "最多保存 64 套预设。");
    }

    private static void validate(NBTTagCompound profile) throws IOException {
        if (HologramHatchPreferences.isSelection(profile)) {
            try {
                HologramHatchPreferences.decode(profile);
                return;
            } catch (IllegalArgumentException invalid) {
                throw invalid("invalid_selection", "选型表无效，请重新选择仓室。");
            }
        }
        NBTTagList entries = profile.getTagList("entries", 10);
        if (entries.tagCount() == 0) throw invalid("empty_exact", "先配置仓室，再保存当前搭配。");
        if (entries.tagCount() > 128) throw invalid("exact_limit", "一套搭配最多保存 128 种、512 个仓室。");
        int machines = 0;
        for (int i = 0; i < entries.tagCount(); i++) {
            int count = entries.getCompoundTagAt(i)
                .getInteger("count");
            if (count < 1 || count > 512) throw invalid("invalid_amount", "仓室数量无效。");
            machines += count;
        }
        if (machines > 512) throw invalid("exact_limit", "一套搭配最多保存 128 种、512 个仓室。");
    }

    void delete(String name) throws IOException {
        NBTTagCompound next = (NBTTagCompound) data.copy();
        NBTTagList rows = next.getTagList("hatches", 10);
        for (int i = rows.tagCount() - 1; i >= 0; i--) if (name.equals(
            rows.getCompoundTagAt(i)
                .getString("name")))
            rows.removeTag(i);
        next.setTag("hatches", rows);
        persist(next);
    }

    boolean canImport() {
        return legacy != null && !data.getBoolean("legacyImported") && Files.isRegularFile(legacy);
    }

    int importLegacy() throws IOException {
        if (!canImport()) return 0;
        NBTTagList original;
        try {
            original = read(legacy).getTagList("hatches", 10);
        } catch (IOException | RuntimeException failure) {
            throw invalid("legacy_unreadable", "旧预设读取失败，请检查存档。");
        }
        NBTTagCompound next = (NBTTagCompound) data.copy();
        NBTTagList rows = next.getTagList("hatches", 10);
        int imported = 0;
        for (int i = 0; i < original.tagCount(); i++) {
            NBTTagCompound old = original.getCompoundTagAt(i);
            String name = validName(old.getString("name"));
            NBTTagCompound profile = old.getCompoundTag("profile");
            validate(profile);
            NBTTagCompound existing = namedRow(rows, name);
            if (existing != null && existing.getCompoundTag("profile")
                .equals(profile)) continue;
            for (int n = 2; namedRow(rows, name) != null; n++) {
                String suffix = " (" + n + ")";
                String base = old.getString("name")
                    .trim();
                name = base.substring(0, Math.min(base.length(), MAX_NAME - suffix.length())) + suffix;
            }
            validateDestination(rows, null, name);
            NBTTagCompound copy = (NBTTagCompound) old.copy();
            copy.setString("name", name);
            rows.appendTag(copy);
            imported++;
        }
        next.setTag("hatches", rows);
        next.setBoolean("legacyImported", true);
        persist(next);
        return imported;
    }

    private void persist(NBTTagCompound next) throws IOException {
        Path directory = file.toAbsolutePath()
            .getParent();
        Files.createDirectories(directory);
        Path pending = Files.createTempFile(directory, "gtmb-presets-", ".pending");
        try {
            try (OutputStream output = Files.newOutputStream(pending)) {
                CompressedStreamTools.writeCompressed(next, output);
            }
            if (Files.size(pending) > MAX_FILE_BYTES) throw invalid("file_size", "预设文件过大。");
            try {
                Files.move(pending, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(pending, file, StandardCopyOption.REPLACE_EXISTING);
            }
            data = next;
        } finally {
            Files.deleteIfExists(pending);
        }
    }

    private static IOException invalid(String key, String fallback) {
        return new IOException(HologramUiText.projectorOr("native.hatch_presets." + key, fallback));
    }
}
