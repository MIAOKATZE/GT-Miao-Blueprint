// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.main.GTMiaoBlueprint;
import com.miaokatze.miaokatzecore.api.io.AtomicFilePublisher;

/** Server-thread order records. One atomic replacement changes a live order into a stripped history entry. */
final class HologramOrderBook {

    private static final int HISTORY_LIMIT = 99;
    private static final Comparator<Entry> NEWEST = Comparator.comparingLong((Entry e) -> e.summary.getLong("created"))
        .reversed()
        .thenComparing(e -> e.id);
    private static Store current;

    private HologramOrderBook() {}

    static void clear() {
        current = null;
    }

    private static Store store() throws IOException {
        Path root = HologramCutService.saveRoot()
            .toAbsolutePath()
            .normalize();
        if (current == null || !current.root.equals(root)) current = new Store(root);
        return current;
    }

    static String network(HologramMaterials.Context context) {
        try {
            return context.craftingNetwork();
        } catch (RuntimeException | LinkageError unavailable) {
            return "";
        }
    }

    static String network(EntityPlayerMP viewer) {
        try {
            return network(new HologramMaterials.Context(viewer, new HologramMaterials.Settings()));
        } catch (RuntimeException | LinkageError unavailable) {
            return "";
        }
    }

    static void save(UUID owner, NBTTagCompound record) throws IOException {
        store().save(owner, record);
    }

    static List<NBTTagCompound> active(UUID owner) throws IOException {
        return store().active(owner);
    }

    static NBTTagCompound find(UUID owner, String orderId) throws IOException {
        return store().find(owner, orderId);
    }

    /** Private server data for attaching a native CPU progress listener, never a wire payload. */
    static NBTTagCompound watched(EntityPlayerMP viewer, String orderId) throws IOException {
        return store().watched(viewer.getUniqueID(), network(viewer), orderId);
    }

    static boolean confirm(UUID owner, String orderId) throws IOException {
        Store book = store();
        Entry entry = book.owner(owner)
            .get(orderId);
        if (entry == null || !book.confirm(owner, orderId)) return false;
        HologramOrderCenter.changed(owner, entry.network);
        return true;
    }

    static View view(EntityPlayerMP viewer) {
        return new View(viewer);
    }

    /** Scope one native permission check to one synchronous server response. Never retained by the store. */
    static final class View {

        private final EntityPlayerMP viewer;
        private String scope;

        private View(EntityPlayerMP viewer) {
            this.viewer = viewer;
        }

        String network() {
            if (scope == null) scope = HologramOrderBook.network(viewer);
            return scope;
        }

        List<NBTTagCompound> list(boolean history, boolean shared) throws IOException {
            return store().list(viewer.getUniqueID(), history, shared ? network() : null);
        }

        NBTTagCompound detail(boolean history, boolean shared, String orderId) throws IOException {
            return store().detail(viewer.getUniqueID(), history, shared ? network() : null, orderId);
        }
    }

    static List<NBTTagCompound> list(EntityPlayerMP viewer, boolean history, boolean network) throws IOException {
        return view(viewer).list(history, network);
    }

    static NBTTagCompound detail(EntityPlayerMP viewer, boolean history, boolean network, String orderId)
        throws IOException {
        return view(viewer).detail(history, network, orderId);
    }

    /** The two lazy indices contain summaries only. No world, player, machine, link or private stack is cached. */
    static final class Store {

        private final Path root, directory;
        private final Map<UUID, Map<String, Entry>> owners = new HashMap<>();
        private final Map<String, Map<String, Entry>> networks = new HashMap<>();
        // CPU progress only changes counters. Each persisted transition replaces the Entry and invalidates the key.
        private final Map<Entry, NBTTagList> displayed = new LinkedHashMap<>(16, 0.75f, true);

        Store(Path root) {
            this.root = root;
            directory = root.resolve("gtmb-ae-orders");
        }

        private Map<String, Entry> owner(UUID player) throws IOException {
            Map<String, Entry> index = owners.get(player);
            if (index == null) {
                index = load(player + ".*.nbt");
                owners.put(player, index);
                trim(index);
            }
            return index;
        }

        private Map<String, Entry> load(String pattern) throws IOException {
            Map<String, Entry> index = new HashMap<>();
            if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) return index;
            if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Invalid order directory");
            try (var files = Files.newDirectoryStream(directory, pattern)) {
                for (Path file : files) {
                    NBTTagCompound tag = read(file);
                    Entry entry = new Entry(directory, tag.getCompoundTag("record"), tag.getBoolean("history"));
                    if (!entry.file.equals(file) || index.put(entry.id, entry) != null)
                        throw new IOException("Order identity mismatch");
                }
            }
            return index;
        }

        private NBTTagCompound read(Path file) throws IOException {
            if (Files.isSymbolicLink(directory) || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                || Files.size(file) > HologramSnapshotAssembly.MAX_BYTES) throw new IOException("Invalid order file");
            NBTTagCompound tag = HologramSnapshotCodec.decode(Files.readAllBytes(file));
            if (tag.getInteger("version") != 1 || !tag.hasKey("history", 1) || !tag.hasKey("record", 10))
                throw new IOException("Invalid order format");
            return tag;
        }

        private NBTTagCompound record(Entry entry) throws IOException {
            NBTTagCompound tag = read(entry.file);
            NBTTagCompound record = tag.getCompoundTag("record");
            if (entry.history != tag.getBoolean("history") || !entry.id.equals(record.getString("orderId"))
                || !entry.owner.toString()
                    .equals(record.getString("owner"))
                || !entry.network.equals(record.getString("network"))) throw new IOException("Order identity changed");
            return record;
        }

        List<NBTTagCompound> active(UUID player) throws IOException {
            List<NBTTagCompound> result = new ArrayList<>();
            for (Entry entry : entries(player, false, null)) result.add(record(entry));
            return result;
        }

        NBTTagCompound find(UUID player, String id) throws IOException {
            Entry entry = owner(player).get(id);
            return entry == null || entry.history ? null : record(entry);
        }

        NBTTagCompound watched(UUID viewer, String scope, String id) throws IOException {
            Entry entry = shared(scope).get(id);
            return entry == null || entry.history || entry.owner.equals(viewer) || !entry.summary.getBoolean("active")
                ? null
                : record(entry);
        }

        void save(UUID player, NBTTagCompound record) throws IOException {
            Entry entry = new Entry(directory, record, false);
            if (!player.equals(entry.owner)) throw new IOException("Order owner mismatch");
            Entry previous = owner(player).get(entry.id);
            if (previous != null && (previous.history || !previous.network.equals(entry.network)
                || previous.summary.getLong("created") != record.getLong("created")
                || previous.summary.getLong("sequence") > record.getLong("sequence")))
                throw new IOException("Stale order update");
            publish(entry, record);
        }

        boolean confirm(UUID player, String id) throws IOException {
            NBTTagCompound record = find(player, id);
            if (record == null || record.getBoolean("active")) return false;
            switch (record.getString("state")) {
                case "unverified", "failed", "cancelled", "complete" -> {}
                default -> {
                    return false;
                }
            }
            NBTTagCompound archived = summary(record, true);
            archived.setString("owner", player.toString());
            archived.setString("network", record.getString("network"));
            archived.setTag("rows", rows(record, false));
            publish(new Entry(directory, archived, true), archived);
            trim(owners.get(player));
            return true;
        }

        private void publish(Entry entry, NBTTagCompound record) throws IOException {
            if (Files.isSymbolicLink(directory)) throw new IOException("Invalid order directory");
            Files.createDirectories(directory);
            NBTTagCompound data = new NBTTagCompound();
            data.setInteger("version", 1);
            data.setBoolean("history", entry.history);
            data.setTag("record", record);
            AtomicFilePublisher.publishAtomic(entry.file, HologramSnapshotCodec.compress(data));
            displayed.remove(
                owners.get(entry.owner)
                    .put(entry.id, entry));
            Map<String, Entry> network = networks.get(entry.network);
            if (network != null) displayed.remove(network.put(entry.id, entry));
        }

        private void trim(Map<String, Entry> index) {
            if (index.size() <= HISTORY_LIMIT) return;
            List<Entry> history = sorted(index, true);
            for (int i = HISTORY_LIMIT; i < history.size(); i++) {
                Entry expired = history.get(i);
                try {
                    Files.deleteIfExists(expired.file);
                    displayed.remove(index.remove(expired.id));
                    Map<String, Entry> network = networks.get(expired.network);
                    if (network != null) displayed.remove(network.remove(expired.id));
                } catch (IOException failure) {
                    // Confirmation already committed. Keep the UI capped and retry on next confirmation or load.
                    GTMiaoBlueprint.LOG.warn("Could not remove expired AE order", failure);
                }
            }
        }

        private static List<Entry> sorted(Map<String, Entry> index, boolean history) {
            List<Entry> entries = new ArrayList<>();
            for (Entry entry : index.values()) if (entry.history == history) entries.add(entry);
            entries.sort(NEWEST);
            return entries;
        }

        private Map<String, Entry> shared(String scope) throws IOException {
            if (scope.isEmpty()) return java.util.Collections.emptyMap();
            Map<String, Entry> index = networks.get(scope);
            if (index == null) {
                if (!scope.matches("[0-9]+_-?[0-9]+")) return java.util.Collections.emptyMap();
                index = load("*." + scope + ".nbt");
                networks.put(scope, index);
            }
            return index;
        }

        /** Null scope means personal, empty scope means no authorized network. */
        private List<Entry> entries(UUID viewer, boolean history, String scope) throws IOException {
            List<Entry> entries = sorted(scope == null ? owner(viewer) : shared(scope), history);
            return history && entries.size() > HISTORY_LIMIT ? entries.subList(0, HISTORY_LIMIT) : entries;
        }

        List<NBTTagCompound> list(UUID viewer, boolean history, String scope) throws IOException {
            List<NBTTagCompound> result = new ArrayList<>();
            for (Entry entry : entries(viewer, history, scope)) result.add(entry.view(viewer, null));
            return result;
        }

        NBTTagCompound detail(UUID viewer, boolean history, String scope, String id) throws IOException {
            for (Entry entry : entries(viewer, history, scope)) {
                if (!entry.id.equals(id)) continue;
                NBTTagList visible = displayed.get(entry);
                if (visible == null) {
                    visible = rows(record(entry), history);
                    if (displayed.size() >= 16) displayed.remove(
                        displayed.keySet()
                            .iterator()
                            .next());
                    displayed.put(entry, visible);
                }
                return entry.view(viewer, visible);
            }
            return null;
        }
    }

    private static final class Entry {

        final Path file;
        final UUID owner;
        final String id, network;
        final boolean history;
        final NBTTagCompound summary;

        Entry(Path directory, NBTTagCompound record, boolean history) throws IOException {
            owner = uuid(record.getString("owner"));
            id = uuid(record.getString("orderId")).toString();
            network = record.getString("network");
            if (!network.matches("[0-9_-]{0,40}") || !record.hasKey("network", 8)
                || !record.hasKey("active", 1)
                || !record.hasKey("rows", 9)
                || !record.hasKey("created", 4)
                || record.getLong("sequence") < 0) throw new IOException("Invalid order record");
            file = directory.resolve(owner + "." + id + "." + network + ".nbt");
            this.history = history;
            summary = summary(record, history);
        }

        NBTTagCompound view(UUID viewer, NBTTagList rows) {
            boolean mine = owner.equals(viewer);
            NBTTagCompound value = (NBTTagCompound) summary.copy();
            if (rows != null) value.setTag("rows", rows.copy());
            if (!history) value = HologramAeCraftingOrders.progress(value);
            value.setBoolean("mine", mine);
            if (!mine) {
                NBTTagCompound context = value.getCompoundTag("context");
                for (String key : new String[] { "snapshot", "x", "y", "z", "dimension", "px", "py", "pz", "yaw",
                    "pitch" }) context.removeTag(key);
            }
            return value;
        }
    }

    private static UUID uuid(String text) throws IOException {
        try {
            UUID id = UUID.fromString(text);
            if (id.toString()
                .equals(text)) return id;
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid order identity", invalid);
        }
        throw new IOException("Noncanonical order identity");
    }

    private static NBTTagCompound select(NBTTagCompound source, String... keys) {
        NBTTagCompound target = new NBTTagCompound();
        for (String key : keys) if (source.hasKey(key)) target.setTag(
            key,
            source.getTag(key)
                .copy());
        return target;
    }

    private static NBTTagCompound icon(NBTTagCompound stack) {
        NBTTagCompound icon = new NBTTagCompound();
        if (stack.hasKey("id", 99)) {
            icon.setShort("id", stack.getShort("id"));
            icon.setShort("Damage", stack.getShort("Damage"));
            icon.setByte("Count", (byte) 1);
        }
        return icon;
    }

    private static String bounded(String value, int limit) {
        return value.length() > limit ? value.substring(0, limit) : value;
    }

    private static NBTTagCompound summary(NBTTagCompound record, boolean history) {
        NBTTagCompound result = select(
            record,
            "orderId",
            "state",
            "active",
            "created",
            "updated",
            "done",
            "total",
            "completedRows",
            "totalRows",
            "sequence");
        result.setString("ownerName", bounded(record.getString("ownerName"), 64));
        NBTTagCompound source = record.getCompoundTag("context");
        NBTTagCompound snapshot = source.getCompoundTag("snapshot");
        NBTTagCompound anchor = source.hasKey("snapshot", 10) ? snapshot : source;
        NBTTagCompound context = select(source, "kind", "count", "dimension");
        context.setString("name", bounded(source.getString("name"), 96));
        context.setBoolean("locked", anchor.getBoolean("locked"));
        context.setTag("icon", icon(source.getCompoundTag("icon")));
        if (!history || context.getBoolean("locked")) for (String key : new String[] { "x", "y", "z" })
            if (anchor.hasKey(key, 3)) context.setInteger(key, anchor.getInteger(key));
        if (!history) {
            if (HologramOrderRecovery.valid(snapshot)) context.setTag("snapshot", snapshot.copy());
            for (String key : new String[] { "px", "py", "pz", "yaw", "pitch" })
                if (source.hasKey(key, 99)) context.setTag(
                    key,
                    source.getTag(key)
                        .copy());
        }
        result.setTag("context", context);
        return result;
    }

    private static NBTTagList rows(NBTTagCompound record, boolean history) {
        NBTTagList input = record.getTagList("rows", 10), output = new NBTTagList();
        for (int i = 0; i < input.tagCount(); i++) {
            NBTTagCompound source = input.getCompoundTagAt(i);
            NBTTagCompound row = select(source, "kind", "amount", "state", "progress");
            row.setString("label", bounded(source.getString("label"), 128));
            String kind = source.getString("kind");
            NBTTagCompound stack = source.getCompoundTag(history ? kind : "stack");
            if ("item".equals(kind)) row.setTag("item", icon(stack));
            if ("fluid".equals(kind)) {
                NBTTagCompound fluid = new NBTTagCompound();
                fluid.setString("FluidName", stack.getString("FluidName"));
                fluid.setInteger("Amount", 1);
                row.setTag("fluid", fluid);
            }
            output.appendTag(row);
        }
        return output;
    }
}
