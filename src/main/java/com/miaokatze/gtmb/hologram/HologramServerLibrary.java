// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTBase;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.network.NetHandlerPlayServer;
import net.minecraft.network.NetworkManager;

import com.google.gson.Gson;
import com.miaokatze.gtmb.main.GTMiaoBlueprint;

import io.netty.channel.Channel;
import io.netty.util.Attribute;
import io.netty.util.AttributeKey;

/** One IO worker, bounded mailboxes and aggregate fair transfer budgets; never sleeps on a server tick. */
final class HologramServerLibrary {

    private static final Gson GSON = new Gson();
    private static final int MAX_ENTRIES = 1024;
    private static final int MAX_PEERS = 64;
    private static final AttributeKey<PublicCopyHistory> PUBLIC_COPY_HISTORY = new AttributeKey<>(
        "gtmb.hologram.publicCopyHistory");
    private static final long MAX_STORED_BYTES = 64L * 1024 * 1024;
    static final long MAX_PUBLIC_DTO_BYTES = 512L * 1024 * 1024;
    private static final long MAX_RESERVED_BYTES = 2L * HologramBlueprintArtifact.MAX_BYTES;
    private static final Field LIST_FIELD = listField();
    private static final long PUMP_INTERVAL_NANOS = TimeUnit.MILLISECONDS.toNanos(50);
    private static final long UPGRADE_SLICE_NANOS = TimeUnit.MILLISECONDS.toNanos(15);
    private static final int IDLE_HEARTBEAT_INTERVAL = 20;
    private final Path directory;
    private final HologramNativePublicStore nativePublic;
    private final ScheduledThreadPoolExecutor worker;
    private final Map<UUID, Peer> peers = new LinkedHashMap<>();
    private final HologramTrustedBlueprintCache trusted = new HologramTrustedBlueprintCache();
    private final ArrayBlockingQueue<Runnable> tasks = new ArrayBlockingQueue<>(16);
    private volatile Map<String, Entry> published = Collections.emptyMap();
    private volatile HologramLibraryConfig config;
    private volatile boolean closed;
    private volatile boolean ready;
    private volatile boolean hasPeers;
    private volatile long runtimeEpoch;
    private volatile String loadFailure;
    private long storedBytes, publicDtoBytes, reservedBytes, downloadBytes, catalogRevision = 1;
    private volatile int activeDownloads;
    private volatile int activeUploads;
    private int cursor;
    private int idleHeartbeatTicks;
    // Guarded by this. The server wakes the worker; active transfers renew their own next round.
    private volatile boolean peerWork;
    private ScheduledFuture<?> scheduledPump;
    private long scheduledPumpAtNanos;
    private volatile UpgradeTask upgradeTask;
    private boolean inPump;
    private final HologramLibraryProtocol.FairBudget uploadBudget = new HologramLibraryProtocol.FairBudget(true);
    private final HologramLibraryProtocol.FairBudget downloadBudget = new HologramLibraryProtocol.FairBudget();

    HologramServerLibrary(Path directory, Path configFile) {
        this.directory = directory;
        nativePublic = new HologramNativePublicStore(directory);
        worker = new ScheduledThreadPoolExecutor(1, runnable -> {
            Thread thread = new Thread(runnable, "gtmb-blueprint-library");
            thread.setDaemon(true);
            return thread;
        });
        worker.setRemoveOnCancelPolicy(true);
        worker.execute(() -> {
            try {
                config = new HologramLibraryConfig(configFile.toFile());
                load();
                ready = true;
                synchronized (this) {
                    if (peerWork || !tasks.isEmpty() || activeUploads > 0 || activeDownloads > 0 || upgradeTask != null)
                        schedulePump(0L);
                }
            } catch (IOException | RuntimeException failure) {
                GTMiaoBlueprint.LOG.error("Server blueprint library could not load", failure);
                loadFailure = failure.getMessage() == null ? failure.getClass()
                    .getSimpleName() : failure.getMessage();
                closed = true;
            }
        });
    }

    private synchronized void schedulePump(long delayNanos) {
        if (closed || worker.isShutdown()) return;
        long clampedDelay = Math.max(0L, delayNanos);
        long targetAt = System.nanoTime() + clampedDelay;
        if (scheduledPump != null && !scheduledPump.isDone()) {
            if (scheduledPumpAtNanos - targetAt <= 0L) return;
            scheduledPump.cancel(false);
        }
        scheduledPumpAtNanos = targetAt;
        scheduledPump = worker.schedule(this::pumpSafely, clampedDelay, TimeUnit.NANOSECONDS);
    }

    synchronized void submit(EntityPlayerMP player, NBTTagCompound request, boolean admin) {
        if (!available()) {
            HologramLibraryFacade.error(player, unavailableMessage(), request.getLong("clientTaskToken"));
            HologramNetwork.sendLibraryReply(player, statusTag(admin));
            return;
        }
        peerWork = true;
        String op = request.getString("op");
        boolean cancelling = "cancel".equals(op) || "cancelTransfer".equals(op);
        long clientTask = request.getLong("clientTaskToken");
        if (cancelling && request.hasKey("clientTaskToken", 4) && clientTask > 0) {
            // Cancellation must outlive an evicted mailbox, including when its control queue is already full.
            PublicCopyConnection copy = PublicCopyConnection.capture(player);
            if (copy != null) copy.history.retire(clientTask);
        }
        Peer peer = peers.get(HologramLibraryFacade.actorId(player));
        if (peer == null || peer.player != player) {
            if (peer != null) {
                peer.online = false;
                trusted.retire(peer);
                schedulePump(0L);
                HologramLibraryFacade
                    .error(player, "Server library connection changed; retry", request.getLong("clientTaskToken"));
                return;
            }
            if (peers.size() >= MAX_PEERS) {
                java.util.Iterator<Peer> idle = peers.values()
                    .iterator();
                while (idle.hasNext()) {
                    Peer candidate = idle.next();
                    if (candidate.upload == null && candidate.download == null
                        && candidate.upgradeReport == null
                        && candidate.requests.isEmpty()) {
                        candidate.online = false;
                        trusted.retire(candidate);
                        idle.remove();
                        hasPeers = !peers.isEmpty();
                        break;
                    }
                }
                if (peers.size() >= MAX_PEERS) {
                    HologramLibraryFacade.error(
                        player,
                        "Server library transfer queue is busy; retry later",
                        request.getLong("clientTaskToken"));
                    return;
                }
            }
            peer = new Peer(player);
            peers.put(peer.owner, peer);
            hasPeers = true;
        }
        peer.admin = admin;
        if (cancelling) {
            // Retire on the server thread even when the sole IO worker is compressing a public copy.
            peer.retiredThrough = Math.max(peer.retiredThrough, clientTask);
            if (peer.download != null && (clientTask == 0 || peer.download.clientTaskToken == clientTask))
                peer.download.valid = false;
        }
        if (!peer.requests.offer(request, admitted(peer, request))) {
            error(peer, "Server library request queue is busy; retry later", request.getLong("clientTaskToken"));
        }
        schedulePump(0L);
    }

    /** Immutable transfer identity plus volatile admission, without native world access on Netty. */
    synchronized boolean uploadAdmitted(EntityPlayerMP player, NBTTagCompound request) {
        if (!available()) return false;
        Peer peer = peers.get(HologramLibraryFacade.actorId(player));
        return peer != null && peer.player == player && admitted(peer, request);
    }

    private boolean admitted(Peer peer, NBTTagCompound request) {
        Upload upload = peer.upload;
        if (closed || !peer.online
            || upload == null
            || !upload.valid
            || !HologramLibraryProtocol.uploadChunk(request)
            || !upload.transfer.equals(request.getString("transfer"))
            || upload.request.getLong("clientTaskToken") != request.getLong("clientTaskToken")) return false;
        return true;
    }

    void heartbeat() {
        if (!hasPeers) {
            idleHeartbeatTicks = 0;
            return;
        }
        boolean busy = activeUploads > 0 || activeDownloads > 0 || upgradeTask != null || peerWork;
        if (busy) {
            idleHeartbeatTicks = 0;
        } else {
            int tick = idleHeartbeatTicks++;
            if (idleHeartbeatTicks >= IDLE_HEARTBEAT_INTERVAL) idleHeartbeatTicks = 0;
            if (tick != 0) return;
        }
        synchronized (this) {
            if (peers.isEmpty()) {
                hasPeers = false;
                return;
            }
            boolean disconnected = false;
            for (Peer peer : peers.values()) {
                peer.online = peer.player.playerNetServerHandler != null
                    && peer.player.playerNetServerHandler.netManager != null
                    && peer.player.playerNetServerHandler.netManager.isChannelOpen();
                if (!peer.online) {
                    peerWork = true;
                    disconnected = true;
                    trusted.retire(peer);
                }
                peer.admin = HologramLibraryFacade.isAdmin(peer.player);
            }
            if (disconnected) schedulePump(0L);
        }
    }

    void playerLoggedOut(EntityPlayerMP player) {
        if (!hasPeers || player == null) return;
        UUID owner = HologramLibraryFacade.actorId(player);
        synchronized (this) {
            Peer peer = peers.get(owner);
            if (peer == null || peer.player != player) return;
            peer.online = false;
            peerWork = true;
            trusted.retire(peer);
            schedulePump(0L);
        }
    }

    HologramPresets.Preset get(String id) throws IOException {
        checkAvailable();
        Entry entry = published.get(id);
        if (entry == null) return null;
        if (entry.nativeSlot != null) throw new IOException("请下载原生蓝图的本地副本后使用");
        if (!entry.compactSource) throw new HologramCompactRequiredException();
        return HologramPresets.copy(entry.blueprint);
    }

    HologramLibraryConfig.View config() {
        return config == null ? null : config.view();
    }

    HologramLibraryPermissions.Group policy(UUID owner) {
        HologramLibraryConfig.View view = config();
        return view == null ? HologramLibraryPermissions.defaults(10)
            .effective(owner) : view.permissions.effective(owner);
    }

    boolean canDownload(UUID owner) {
        return !HologramLibraryFacade.enabled() || config() != null && policy(owner).download;
    }

    void requireDownload(UUID owner) throws IOException {
        if (!canDownload(owner)) throw new IOException("你所在的权限组不允许下载或读取服务器公共蓝图");
    }

    private void requirePublish(UUID owner) throws IOException {
        if (HologramLibraryFacade.enabled() && !policy(owner).publish) throw new IOException("你所在的权限组不允许发布服务器公共蓝图");
    }

    boolean available() {
        return ready && !closed;
    }

    String unavailableMessage() {
        String failure = loadFailure;
        if (failure != null) return "Server blueprint library unavailable; operator must repair storage: "
            + failure.substring(0, Math.min(160, failure.length()));
        return closed ? "Server blueprint library has stopped" : "Server blueprint library is still loading; retry";
    }

    NBTTagCompound statusTag(boolean admin) {
        HologramLibraryConfig.View view = config();
        if (view == null) view = new HologramLibraryConfig.View(
            HologramLibraryConfig.DEFAULT_UPLOAD_KIB_PER_SECOND,
            HologramLibraryConfig.DEFAULT_DOWNLOAD_KIB_PER_SECOND,
            10,
            0);
        NBTTagCompound tag = view.tag(admin && available());
        tag.setBoolean("readOnly", !available() || !admin);
        tag.setInteger("publicNativeVersion", HologramNativePublicArtifact.VERSION);
        tag.setString("libraryError", available() ? "" : unavailableMessage());
        return tag;
    }

    private void checkAvailable() throws IOException {
        if (!available()) throw new IOException(unavailableMessage());
    }

    boolean consumeDownload(UUID owner, int bytes) {
        HologramLibraryConfig.View view = config();
        return view != null && downloadBudget.take(owner, bytes, view.downloadKiB * 1024, System.nanoTime());
    }

    boolean downloadWaiting(UUID owner) {
        return downloadBudget.waiting(owner);
    }

    void cancelDownload(UUID owner) {
        downloadBudget.cancel(owner);
    }

    private void pumpSafely() {
        synchronized (this) {
            scheduledPump = null;
            scheduledPumpAtNanos = 0L;
        }
        try {
            if (!closed && config != null) pump();
        } catch (RuntimeException failure) {
            GTMiaoBlueprint.LOG.warn("Server library worker failure", failure);
            loadFailure = failure.getMessage() == null ? failure.getClass()
                .getSimpleName() : failure.getMessage();
            closed = true;
            List<Peer> failed;
            synchronized (this) {
                upgradeTask = null;
                if (scheduledPump != null) {
                    scheduledPump.cancel(false);
                    scheduledPump = null;
                    scheduledPumpAtNanos = 0L;
                }
                failed = new ArrayList<>(peers.values());
            }
            for (Peer peer : failed) {
                long clientTaskToken = taskToken(peer);
                abort(peer);
                clearDownload(peer);
                if (peer.online) {
                    HologramLibraryFacade.error(peer.player, unavailableMessage(), clientTaskToken);
                    HologramNetwork.sendLibraryReply(peer.player, statusTag(peer.admin));
                }
            }
        }
    }

    private void pump() {
        inPump = true;
        try {
            Runnable task = tasks.poll();
            if (task != null) task.run();
            List<Peer> round;
            int start;
            synchronized (this) {
                if (peers.isEmpty()) {
                    if (upgradeTask != null && !upgradeTask.valid(closed, runtimeEpoch)) upgradeTask = null;
                    if (!tasks.isEmpty() || upgradeTask != null) schedulePump(0L);
                    return;
                }
                start = Math.floorMod(cursor++, peers.size());
                if (task == null && !peerWork && activeUploads == 0 && activeDownloads == 0 && upgradeTask == null) {
                    if (!tasks.isEmpty()) schedulePump(0L);
                    return;
                }
                // Consume before processing: a concurrent submit or disconnect cannot be erased on exit.
                peerWork = false;
                round = new ArrayList<>(peers.values());
            }
            long now = System.nanoTime();
            for (int n = 0; n < round.size(); n++) {
                Peer peer = round.get((start + n) % round.size());
                if (!peer.online || peer.upload != null
                    && (!peer.upload.valid || now - peer.upload.lastActivity > HologramLibraryProtocol.TIMEOUT_NANOS)) {
                    long clientTaskToken = taskToken(peer);
                    abort(peer);
                    clearDownload(peer);
                    if (peer.online) error(peer, "Upload timed out; retry", clientTaskToken);
                    else synchronized (this) {
                        peers.remove(peer.owner, peer);
                        hasPeers = !peers.isEmpty();
                    }
                    continue;
                }
                NBTTagCompound control;
                synchronized (this) {
                    control = peer.requests.pollControl();
                }
                if (control != null) process(peer, control);
            }
            // Every peer gets one opportunity per round; no UUID can drain the shared bucket first.
            boolean uploadThrottled = false;
            for (int pass = 0; pass < 4; pass++) {
                boolean progressed = false;
                for (int n = 0; n < round.size(); n++) {
                    Peer peer = round.get((start + n) % round.size());
                    NBTTagCompound request;
                    synchronized (this) {
                        request = peer.requests.peekChunk();
                    }
                    if (request == null || !peer.online) continue;
                    int length = request.getByteArray("data").length;
                    if (length > 0 && length <= HologramLibraryProtocol.CHUNK_BYTES
                        && !uploadBudget.take(peer.owner, length, config.view().uploadKiB * 1024, System.nanoTime())) {
                        uploadThrottled = true;
                        continue;
                    }
                    synchronized (this) {
                        request = peer.requests.pollChunk();
                    }
                    if (request != null) {
                        process(peer, request);
                        progressed = true;
                    }
                }
                if (!progressed) break;
            }
            for (Peer peer : round) {
                flushUploadAck(peer);
                sendUpgradeReport(peer);
            }
            // A single 16 KiB slice per 50ms caps throughput at 320 KiB/s regardless
            // of configuration. Drain a bounded number of fair rounds instead.
            for (int pass = 0; pass < 4; pass++) {
                for (int n = 0; n < round.size(); n++) {
                    Peer peer = round.get((start + n) % round.size());
                    try {
                        sendDownload(peer, now);
                    } catch (RuntimeException failure) {
                        long clientTaskToken = taskToken(peer);
                        clearDownload(peer);
                        error(peer, failure.getMessage(), clientTaskToken);
                    }
                }
            }
            // Advance at most one bounded upgrade slice after servicing all peers' control/upload/download.
            advanceUpgradeTask();
            synchronized (this) {
                boolean hasReport = false;
                boolean hasPending = false;
                for (Peer peer : round) {
                    if (peer.upgradeReport != null) hasReport = true;
                    if (!peer.requests.isEmpty()) hasPending = true;
                }
                boolean concurrentWake = peerWork;
                if (hasReport || hasPending || upgradeTask != null) peerWork = true;
                if (!tasks.isEmpty() || upgradeTask != null
                    || hasReport
                    || concurrentWake
                    || (hasPending && !uploadThrottled)) {
                    schedulePump(0L);
                } else if (hasPending || activeUploads > 0 || activeDownloads > 0) {
                    schedulePump(PUMP_INTERVAL_NANOS);
                }
            }
        } finally {
            inPump = false;
        }
    }

    private void process(Peer peer, NBTTagCompound request) {
        try {
            handle(peer, request);
        } catch (IOException | RuntimeException invalid) {
            String op = request.getString("op");
            if (HologramLibraryProtocol.uploadChunk(request) || "uploadBegin".equals(op)) abort(peer);
            error(peer, invalid.getMessage(), request.getLong("clientTaskToken"));
        }
    }

    private void flushUploadAck(Peer peer) {
        Upload upload = peer.upload;
        if (upload == null || !upload.valid || !upload.ackPending) return;
        upload.ackPending = false;
        NBTTagCompound ack = HologramLibraryProtocol.reply("chunkAck");
        ack.setLong("clientTaskToken", upload.request.getLong("clientTaskToken"));
        ack.setString("transfer", upload.transfer);
        ack.setInteger("index", upload.index - 1);
        ack.setInteger("nextIndex", upload.index);
        send(peer, ack);
    }

    private void handle(Peer peer, NBTTagCompound request) throws IOException {
        String op = request.getString("op");
        if ("uploadBegin".equals(op) || "uploadChunk".equals(op)) requirePublish(peer.owner);
        if ("list".equals(op)) list(peer, request.getInteger("page"));
        else if ("upgradeLibrary".equals(op)) upgradeLibrary(peer, request);
        else if ("configGet".equals(op)) send(peer, statusTag(peer.admin));
        else if ("configSet".equals(op)) {
            if (!peer.admin) throw new IOException("Operator level 4 required");
            if (request.hasKey("permissionGroupsVersion")) {
                if (request.getInteger("permissionGroupsVersion") != HologramLibraryPermissions.VERSION
                    || !request.hasKey("permissionGroups", 9)) throw new IOException("权限组协议版本不支持");
                config.update(
                    peer.admin,
                    request.getLong("expectedRevision"),
                    request.getInteger("uploadKiB"),
                    request.getInteger("downloadKiB"),
                    HologramLibraryPermissions.read(request.getTagList("permissionGroups", 10)),
                    request.hasKey("privateNativeCacheSlots", 3) ? request.getInteger("privateNativeCacheSlots")
                        : config.view().nativeCacheSlots);
            } else config.update(
                peer.admin,
                request.getLong("expectedRevision"),
                request.getInteger("uploadKiB"),
                request.getInteger("downloadKiB"),
                request.getInteger("maxUploads"));
            HologramPrivateNativeServer.configChanged(this, config.view().nativeCacheSlots);
            broadcastConfig();
            NBTTagCompound confirmed = statusTag(peer.admin);
            confirmed.setString("configRequestId", request.getString("configRequestId"));
            send(peer, confirmed);
        } else if ("delete".equals(op)) {
            String id = request.getString("id");
            Entry entry = owned(peer.owner, id);
            if (entry.nativeSlot == null) HologramBlueprintFiles.delete(directory, id);
            else nativePublic.delete(entry.nativeSlot);
            Map<String, Entry> next = new LinkedHashMap<>(published);
            next.remove(id);
            publishIndex(next);
            storedBytes -= entry.bytes;
            publicDtoBytes -= entry.dtoBytes;
            catalogRevision++;
            NBTTagCompound deleted = HologramLibraryProtocol.reply("deleted");
            deleted.setString("id", id);
            send(peer, deleted);
        } else if ("uploadBegin".equals(op)) begin(peer, request);
        else if ("uploadChunk".equals(op)) append(peer, request);
        else if ("download".equals(op)) {
            requirePublicCopy(peer, request);
            long task = request.getLong("clientTaskToken");
            if (!peer.copyConnection.history.claim(task)) throw new IOException("旧复制请求不会重新传送蓝图，请明确重新复制");
            Entry entry = publicEntry(request);
            if (request.hasKey("sourceRevision") || request.hasKey("sourceHash")) requirePublicRevision(entry, request);
            // This operation transfers a complete usable file; a browse label never authorizes releasing it.
            if (!entry.compactSource) throw new HologramCompactRequiredException();
            NBTTagCompound identity = (NBTTagCompound) request.copy();
            identity.setString("sourceHash", entry.hash);
            identity.setLong("sourceRevision", entry.revision);
            byte[] bundle;
            if (entry.nativeSlot != null) {
                if (!request.getBoolean("acceptNative")) throw new IOException("此原生蓝图需要支持原生公开图库的客户端");
                bundle = nativePublic.download(entry.nativeSlot);
            } else {
                HologramBlueprintArtifact.Artifact artifact = storedArtifact(entry);
                HologramBlueprintArtifact.Artifact download = HologramBlueprintArtifact
                    .transfer(sanitizePublicDownloadJson(artifact.json), artifact);
                bundle = HologramBlueprintArtifact.encode(download.json, download.png);
            }
            queueDownload(
                peer,
                bundle,
                entry.name(),
                identity,
                entry.id(),
                entry.nativeSlot == null ? HologramBlueprintArtifact.VERSION : HologramNativePublicArtifact.VERSION);
        } else if ("exportDraft".equals(op)) {
            HologramLibraryFacade.exportDraft(peer.player, request);
        } else if ("cancelTransfer".equals(op) || "cancel".equals(op)) {
            String transfer = request.getString("transfer");
            long task = request.getLong("clientTaskToken");
            if (peer.upload != null && (task == 0 || task == peer.upload.request.getLong("clientTaskToken"))
                && (transfer.isEmpty() || transfer.equals(peer.upload.transfer))) abort(peer);
            if (peer.download != null && (task == 0 || task == peer.download.clientTaskToken)
                && (transfer.isEmpty() || transfer.equals(peer.download.transfer))) clearDownload(peer);
        } else throw new IOException("Unknown library operation");
    }

    private void requirePublicCopy(Peer peer, NBTTagCompound request) throws IOException {
        requireDownload(peer.owner);
        if (HologramBusinessWirePolicy.libraryRequest(
            request,
            HologramBusinessWirePolicy.Owner.NONE,
            HologramBusinessWirePolicy.Origin.NETWORK_INGRESS) != HologramBusinessWirePolicy.Intent.LIBRARY_DOWNLOAD)
            throw new IOException("完整蓝图仅在明确复制到本地时下载");
        if (!publicCopyCurrent(peer, request.getLong("clientTaskToken")))
            throw new IOException("服务器蓝图复制已取消或连接已变更，请重新确认复制");
        if (peer.download != null) throw new IOException("A download is already active");
    }

    private boolean publicCopyCurrent(Peer peer, long token) {
        PublicCopyConnection copy = peer.copyConnection;
        return !closed && peer.online
            && token > peer.retiredThrough
            && copy != null
            && token > copy.history.retiredThrough
            && copy.current(peer.player);
    }

    private static void requirePublicRevision(Entry entry, NBTTagCompound request) throws IOException {
        if (!entry.hash.equals(request.getString("sourceHash")) || !String.valueOf(entry.revision)
            .equals(
                request.hasKey("sourceRevision", 8) ? request.getString("sourceRevision")
                    : String.valueOf(request.getLong("sourceRevision"))))
            throw new IOException("Server blueprint changed; reopen its preview");
    }

    private Entry publicEntry(NBTTagCompound request) throws IOException {
        Entry entry = published.get(HologramLibraryService.publicId(request.getString("id")));
        if (entry == null) throw new IOException("Blueprint no longer exists");
        return entry;
    }

    private void begin(Peer peer, NBTTagCompound request) throws IOException {
        if (!HologramNativePublicArtifact.supported(request.getInteger("artifactVersion")))
            throw new IOException("Unsupported blueprint artifact version");
        if (request.getInteger("artifactVersion") == HologramNativePublicArtifact.VERSION
            && HologramBusinessWirePolicy.libraryRequest(
                request,
                HologramBusinessWirePolicy.Owner.NONE,
                HologramBusinessWirePolicy.Origin.NETWORK_INGRESS) != HologramBusinessWirePolicy.Intent.LIBRARY_UPLOAD)
            throw new IOException("当前请求不是明确的原生蓝图发布");
        if (peer.upload != null) throw new IOException("An upload is already active");
        HologramLibraryProtocol
            .header(request.getString("transfer"), request.getInteger("total"), request.getString("hash"));
        String replace = request.getString("replaceId");
        requirePublish(peer.owner);
        if (!replace.isEmpty()) checkReplacement(peer, request);
        else checkQuota(peer.owner, countOwned(peer.owner), policy(peer.owner).quota);
        if (activeUploads >= HologramLibraryProtocol.ACTIVE_UPLOADS
            || request.getInteger("total") > MAX_RESERVED_BYTES - reservedBytes)
            throw new IOException("Server upload queue is busy; retry later");
        if (request.getInteger("artifactVersion") == HologramNativePublicArtifact.VERSION) {
            long task = request.getLong("clientTaskToken");
            if (!publicCopyCurrent(peer, task) || !peer.copyConnection.history.claimUpload(task))
                throw new IOException("原生发布请求已取消或结束，请重新确认发布");
        }
        Files.createDirectories(directory);
        Path temp = Files.createTempFile(directory, "incoming-", ".tmp");
        Upload upload;
        try {
            upload = new Upload(request, temp, Files.newOutputStream(temp));
        } catch (IOException failure) {
            Files.deleteIfExists(temp);
            throw failure;
        }
        synchronized (this) {
            peer.upload = upload;
        }
        reservedBytes += upload.total;
        activeUploads++;
        NBTTagCompound ready = HologramLibraryProtocol.reply("uploadReady");
        ready.setLong("clientTaskToken", request.getLong("clientTaskToken"));
        ready.setString("transfer", upload.transfer);
        ready.setInteger("nextIndex", 0);
        ready.setInteger("uploadWindow", HologramLibraryProtocol.MAX_UPLOAD_WINDOW);
        send(peer, ready);
    }

    private void append(Peer peer, NBTTagCompound request) throws IOException {
        Upload upload = peer.upload;
        if (upload == null || !admitted(peer, request)) throw new IOException("Unknown upload");
        byte[] bytes = request.getByteArray("data");
        HologramLibraryProtocol
            .chunk(upload.total, upload.offset, upload.index, request.getInteger("index"), bytes.length);
        upload.output.write(bytes);
        upload.digest.update(bytes);
        upload.offset += bytes.length;
        upload.index++;
        upload.lastActivity = System.nanoTime();
        if (upload.offset == upload.total) {
            upload.output.close();
            if (!upload.hash.equals(HologramLibraryProtocol.hex(upload.digest.digest())))
                throw new IOException("Upload hash mismatch");
            byte[] bundle = HologramBlueprintSharing.readBytes(upload.temp, HologramLibraryProtocol.MAX_BYTES);
            if (upload.request.getInteger("artifactVersion") == HologramNativePublicArtifact.VERSION)
                publishNative(peer, upload, bundle);
            else {
                HologramBlueprintArtifact.Artifact artifact = HologramBlueprintArtifact.decode(bundle);
                HologramPresets.Preset blueprint = canonical(HologramBlueprintSharing.decodeStored(artifact.json));
                publish(peer, upload, blueprint, artifact);
            }
            abort(peer);
        } else upload.ackPending = true;
    }

    private Entry checkReplacement(Peer peer, NBTTagCompound request) throws IOException {
        Entry prior = owned(peer.owner, request.getString("replaceId"));
        boolean nativeFormat = request.getInteger("artifactVersion") == HologramNativePublicArtifact.VERSION;
        if (nativeFormat != (prior.nativeSlot != null)) throw new IOException("不能用另一种格式覆盖已发布版本；请在本地另存原生副本后发布，原公库条目不变");
        if (nativeFormat) requirePublicRevision(prior, request);
        return prior;
    }

    private void publishNative(Peer peer, Upload upload, byte[] bytes) throws IOException {
        requirePublish(peer.owner);
        Entry previous = upload.replace.isEmpty() ? null : checkReplacement(peer, upload.request);
        if (previous == null) {
            checkQuota(peer.owner, countOwned(peer.owner), policy(peer.owner).quota);
            if (published.size() >= MAX_ENTRIES) throw new IOException("Server library is full");
        }
        long nextBytes = storedBytes - (previous == null ? 0 : previous.bytes) + bytes.length;
        if (nextBytes > MAX_STORED_BYTES) throw new IOException("Server library byte budget is full");
        String id = previous == null ? "public_" + UUID.randomUUID() : previous.id();
        long revision = Math.addExact(catalogRevision, 1);
        var stored = nativePublic.prepare(id, peer.owner, peer.name, revision, bytes);
        String cleanupWarning = nativePublic
            .commit(stored, bytes, previous == null ? null : previous.nativeSlot, () -> {
                requirePublish(peer.owner);
                if (!upload.valid || peer.upload != upload
                    || !publicCopyCurrent(peer, upload.request.getLong("clientTaskToken")))
                    throw new IOException("Public native upload was retired");
            });
        Map<String, Entry> next = new LinkedHashMap<>(published);
        next.put(id, new Entry(stored));
        publishIndex(next);
        storedBytes = nextBytes;
        catalogRevision = revision;
        sendUploaded(peer, upload, id, cleanupWarning);
    }

    private void publish(Peer peer, Upload upload, HologramPresets.Preset blueprint,
        HologramBlueprintArtifact.Artifact original) throws IOException {
        requirePublish(peer.owner);
        Entry previous = upload.replace.isEmpty() ? null : checkReplacement(peer, upload.request);
        if (previous == null) checkQuota(peer.owner, countOwned(peer.owner), policy(peer.owner).quota);
        if (previous == null && published.size() >= MAX_ENTRIES) throw new IOException("Server library is full");
        blueprint.id = previous == null ? "public_" + UUID.randomUUID() : previous.blueprint.id;
        if (blueprint.authorName == null || blueprint.authorName.isEmpty()) {
            blueprint.authorName = peer.name;
            blueprint.authorUuid = peer.owner.toString();
        }
        if (blueprint.createdAt <= 0) blueprint.createdAt = System.currentTimeMillis();
        Envelope envelope = new Envelope();
        envelope.owner = peer.owner.toString();
        envelope.uploadedBy = peer.name;
        envelope.blueprint = blueprint;
        byte[] bytes = HologramBlueprintCompactCodec.encodeEnvelope(blueprint, envelope.owner, envelope.uploadedBy);
        HologramBlueprintArtifact.Artifact publication = HologramBlueprintArtifact.transfer(bytes, original);
        bytes = publication.json;
        byte[] boundPreview = publication.png;
        long nextBytes = storedBytes - (previous == null ? 0 : previous.bytes) + bytes.length + boundPreview.length;
        if (nextBytes > MAX_STORED_BYTES) throw new IOException("Server library byte budget is full");
        Entry replacement = new Entry(
            envelope,
            bytes.length + boundPreview.length,
            HologramBlueprintContentHash.of(blueprint),
            catalogRevision + 1,
            bytes);
        long nextDtoBytes = publicDtoBytes - (previous == null ? 0 : previous.dtoBytes) + replacement.dtoBytes;
        if (nextDtoBytes > MAX_PUBLIC_DTO_BYTES)
            throw new IOException("Server library expanded DTO memory budget is full");
        String cleanupWarning = writePublicPair(
            blueprint.id,
            bytes,
            boundPreview,
            () -> peer.online && !closed
                && (upload.request.getLong("clientTaskToken") == 0
                    || upload.request.getLong("clientTaskToken") > peer.retiredThrough));
        Map<String, Entry> next = new LinkedHashMap<>(published);
        next.put(blueprint.id, replacement);
        publishIndex(next);
        storedBytes = nextBytes;
        publicDtoBytes = nextDtoBytes;
        catalogRevision++;
        sendUploaded(peer, upload, blueprint.id, cleanupWarning);
    }

    private void sendUploaded(Peer peer, Upload upload, String id, String cleanupWarning) {
        NBTTagCompound result = HologramLibraryProtocol.reply("uploaded");
        result.setLong("clientTaskToken", upload.request.getLong("clientTaskToken"));
        result.setString("id", id);
        result.setString("transfer", upload.transfer);
        result.setString("cleanupWarning", cleanupWarning);
        send(peer, result);
    }

    private void list(Peer peer, int requestedPage) {
        List<Entry> entries = new ArrayList<>(published.values());
        int pages = Math
            .max(1, (entries.size() + HologramLibraryProtocol.PAGE_SIZE - 1) / HologramLibraryProtocol.PAGE_SIZE);
        int page = Math.max(0, Math.min(requestedPage, pages - 1));
        NBTTagList labels = new NBTTagList();
        for (int i = page * HologramLibraryProtocol.PAGE_SIZE; i
            < Math.min(entries.size(), (page + 1) * HologramLibraryProtocol.PAGE_SIZE); i++) {
            Entry entry = entries.get(i);
            NBTTagCompound label = new NBTTagCompound();
            label.setString("id", entry.id());
            label.setString("name", entry.name());
            label.setBoolean(
                "fullyVoucherCovered",
                entry.nativeSlot == null && Boolean.TRUE.equals(entry.blueprint.fullyVoucherCovered));
            label.setString("gtmbVersion", entry.version());
            if (entry.nativeSlot != null) label.setInteger("artifactVersion", HologramNativePublicArtifact.VERSION);
            label.setString("sourceHash", entry.hash);
            label.setLong("sourceRevision", entry.revision);
            label.setBoolean("needsCompaction", !entry.compactSource);
            label.setString("authorName", entry.author());
            label.setString("owner", entry.owner.toString());
            label.setString("uploadedBy", entry.uploadedBy);
            label.setBoolean("mine", peer.owner.equals(entry.owner));
            label.setInteger("cells", entry.cells());
            label.setInteger("structures", entry.structures());
            label.setInteger("bytes", entry.bytes);
            labels.appendTag(label);
        }
        NBTTagCompound result = HologramLibraryProtocol.reply("list");
        result.setBoolean("enabled", true);
        result.setBoolean("admin", peer.admin);
        result.setTag("entries", labels);
        result.setInteger("page", page);
        result.setInteger("pages", pages);
        result.setInteger("total", entries.size());
        result.setLong("revision", catalogRevision);
        send(peer, result);
    }

    private Entry owned(UUID owner, String id) throws IOException {
        Entry entry = published.get(id);
        if (entry == null) throw new IOException("Blueprint no longer exists");
        checkOwner(owner, entry.owner);
        return entry;
    }

    static void checkOwner(UUID actor, UUID owner) throws IOException {
        if (actor == null || !actor.equals(owner))
            throw new IOException("Only the uploader can delete or replace this blueprint");
    }

    static void checkQuota(UUID actor, int count, int max) throws IOException {
        if (actor == null || count >= max) throw new IOException("Your server blueprint upload quota is full");
    }

    private int countOwned(UUID owner) {
        int count = 0;
        for (Entry entry : published.values()) if (owner.equals(entry.owner)) count++;
        return count;
    }

    private void load() throws IOException {
        Files.createDirectories(directory);
        try (DirectoryStream<Path> files = Files.newDirectoryStream(directory, "incoming-*.tmp")) {
            for (Path path : files) Files.deleteIfExists(path);
        }
        Map<String, Entry> loaded = new LinkedHashMap<>();
        for (Map.Entry<String, Path> member : HologramBlueprintFiles.managedPublic(directory)
            .entrySet()) {
            String id = HologramLibraryService.publicId(member.getKey());
            if (loaded.size() >= MAX_ENTRIES) throw new IOException("Server blueprint index entry budget");
            HologramBlueprintArtifact.Artifact artifact = HologramBlueprintArtifact.readPair(member.getValue());
            byte[] bytes = artifact.json;
            if (bytes.length + artifact.png.length > MAX_STORED_BYTES - storedBytes)
                throw new IOException("Server blueprint index byte budget");
            var original = HologramBlueprintCompactCodec.parseStored(bytes, HologramBlueprintArtifact.MAX_JSON_BYTES);
            com.google.gson.JsonObject root = original.root();
            HologramBlueprintVersions.validateJson(root.get("blueprint"));
            Envelope envelope = GSON.fromJson(root, Envelope.class);
            if (envelope == null || envelope.schema != 1
                || envelope.blueprint == null
                || !id.equals(envelope.blueprint.id)
                || envelope.uploadedBy == null
                || envelope.uploadedBy.length() > 64) throw new IOException("Invalid server blueprint envelope");
            UUID.fromString(envelope.owner);
            envelope.blueprint = canonical(envelope.blueprint);
            Entry entry = new Entry(
                envelope,
                bytes.length + artifact.png.length,
                HologramBlueprintContentHash.of(bytes),
                1,
                bytes,
                original.compact());
            if (entry.dtoBytes > MAX_PUBLIC_DTO_BYTES - publicDtoBytes)
                throw new IOException("Server library expanded DTO memory budget exceeded");
            loaded.put(id, entry);
            publicDtoBytes += entry.dtoBytes;
            storedBytes += bytes.length + artifact.png.length;
        }
        nativePublic.initialize();
        try (var paths = Files.newDirectoryStream(nativePublic.directory(), "*" + HologramNativePublicStore.SUFFIX)) {
            for (Path path : paths) {
                if (loaded.size() >= MAX_ENTRIES) throw new IOException("Server blueprint index entry budget");
                var slot = nativePublic.load(path);
                if (loaded.containsKey(slot.id()) || slot.bytes() > MAX_STORED_BYTES - storedBytes)
                    throw new IOException("Server native blueprint index collision or byte budget");
                loaded.put(slot.id(), new Entry(slot));
                storedBytes += slot.bytes();
                catalogRevision = Math.max(catalogRevision, slot.revision());
            }
        }
        publishIndex(loaded);
    }

    private HologramBlueprintArtifact.Artifact storedArtifact(Entry entry) throws IOException {
        HologramBlueprintArtifact.Artifact artifact = HologramBlueprintArtifact
            .readPair(HologramBlueprintFiles.resolve(directory, entry.blueprint.id));
        if (!entry.storedJsonHash.equals(artifact.jsonSha256))
            throw new IOException("Server blueprint original changed after catalog loading; reload before using it");
        return artifact;
    }

    /** The pair and logical filename mapping share one receipt. Cleanup warnings follow an accepted commit. */
    private String writePublicPair(String id, byte[] json, byte[] png, java.util.function.BooleanSupplier current)
        throws IOException {
        Path target = HologramBlueprintFiles.target(directory, id, json);
        HologramBlueprintArtifact.PairWrite receipt = HologramBlueprintArtifact
            .writePairPending(target, json, png, current);
        try {
            HologramBlueprintArtifact.Artifact actual = HologramBlueprintArtifact.readPair(target);
            if (!receipt.jsonSha256.equals(actual.jsonSha256) || !receipt.pngSha256.equals(actual.pngSha256))
                throw new IOException("Published blueprint pair failed readback verification");
            if (!current.getAsBoolean()) throw new IOException("Blueprint storage operation was retired");
            HologramBlueprintFiles.track(directory, id, receipt);
        } catch (IOException | RuntimeException failure) {
            try {
                receipt.rollback();
            } catch (IOException rollback) {
                failure.addSuppressed(rollback);
            }
            throw failure;
        }
        // commit accepts the new pair/index even if old recovery files cannot be cleaned up.
        receipt.commit();
        return receipt.cleanupWarning();
    }

    private void upgradeLibrary(Peer peer, NBTTagCompound request) throws IOException {
        requireUpgradeAdmin(peer.admin);
        long token = request.getLong("clientTaskToken");
        if (token <= 0) throw new IOException("Invalid library upgrade task");
        if (peer.upgradeReport != null && peer.upgradeReport.token > peer.retiredThrough)
            throw new IOException("A library upgrade report is already active");
        if (upgradeTask != null && upgradeTask.valid(closed, runtimeEpoch))
            throw new IOException("A library upgrade is already active");
        upgradeTask = new UpgradeTask(peer, token, runtimeEpoch, new ArrayList<>(published.values()));
        if (!inPump) advanceUpgradeTask();
    }

    private void advanceUpgradeTask() {
        UpgradeTask task = upgradeTask;
        if (task == null) return;
        if (!task.valid(closed, runtimeEpoch)) {
            upgradeTask = null;
            return;
        }
        long deadline = System.nanoTime() + UPGRADE_SLICE_NANOS;
        int processed = 0;
        while (!task.done()) {
            if (!task.valid(closed, runtimeEpoch)) {
                upgradeTask = null;
                return;
            }
            if (processed > 0 && System.nanoTime() >= deadline) break;
            Entry previous = task.entries.get(task.index++);
            upgradeSingleEntry(task, previous);
            processed++;
        }
        if (task.done()) {
            upgradeTask = null;
            if (task.valid(closed, runtimeEpoch)) {
                task.peer.upgradeReport = new UpgradeReport(
                    task.token,
                    task.report,
                    task.upgraded,
                    task.current,
                    task.skipped);
            }
        }
    }

    private void upgradeSingleEntry(UpgradeTask task, Entry previous) {
        Peer peer = task.peer;
        long token = task.token;
        long epoch = task.epoch;
        NBTTagCompound row = new NBTTagCompound();
        row.setString("id", previous.id());
        Entry live = published.get(previous.id());
        if (live == null || live != previous || live.revision != previous.revision) {
            row.setString("state", "skipped");
            row.setString("reason", "Blueprint changed or was deleted during library upgrade");
            task.skipped++;
            task.report.add(row);
            return;
        }
        if (previous.nativeSlot != null) {
            row.setString("state", "current");
            task.report.add(row);
            task.current++;
            return;
        }
        try {
            requireUpgradeAdmin(peer.admin);
            if (!task.valid(closed, runtimeEpoch)) throw new IOException("Library connection or runtime changed");
            HologramBlueprintArtifact.Artifact original = storedArtifact(previous);
            byte[] source = HologramBlueprintPreviewBinding.sourceJson(original.json);
            byte[] compact = HologramBlueprintUpgrade.migrate(
                source,
                HologramBlueprintArtifact.MAX_JSON_BYTES,
                () -> peer.online && peer.admin && token > peer.retiredThrough && !closed && epoch == runtimeEpoch,
                true);
            if (source == compact) {
                row.setString("state", "current");
                task.current++;
            } else {
                HologramBlueprintArtifact.Artifact migratedPair = HologramBlueprintArtifact.transfer(compact, original);
                compact = migratedPair.json;
                byte[] bound = migratedPair.png;
                Envelope envelope = new Envelope();
                envelope.owner = previous.owner.toString();
                envelope.uploadedBy = previous.uploadedBy;
                // Reuse already admitted immutable cells; the IO worker must not re-resolve registries.
                HologramPresets.Preset migrated = previous.blueprint;
                boolean metadataUpgraded = HologramBlueprintUpgrade
                    .status(migrated.nativeBlueprint == null ? "" : migrated.nativeBlueprint.gtmbVersion) > 0;
                boolean levelUpgraded = HologramDeidentification.level(migrated)
                    < HologramDeidentification.PUBLIC_SHARE_FLOOR;
                if (metadataUpgraded || levelUpgraded) {
                    migrated = HologramSnapshotMetadataSource.copyMetadata(previous.blueprint);
                    migrated.cells.addAll(previous.blueprint.cells);
                    migrated.palette.addAll(previous.blueprint.palette);
                    migrated.deidentificationLevel = Math
                        .max(HologramDeidentification.PUBLIC_SHARE_FLOOR, HologramDeidentification.level(migrated));
                    migrated.deidentificationVersion = HologramDeidentification.VERSION;
                    com.google.gson.JsonObject header = HologramBlueprintCompactCodec.displayRows(compact).blueprint;
                    if (header.has("nativeBlueprint") && header.get("nativeBlueprint")
                        .isJsonObject())
                        migrated.nativeBlueprint = GSON
                            .fromJson(header.get("nativeBlueprint"), HologramBlueprintVersions.Metadata.class);
                    if (header.has("modVersions") && header.get("modVersions")
                        .isJsonObject()
                        && header.getAsJsonObject("modVersions")
                            .has("gtmb"))
                        migrated.modVersions.put(
                            "gtmb",
                            header.getAsJsonObject("modVersions")
                                .get("gtmb")
                                .getAsString());
                    if (header.has("fullyVoucherCovered") && header.get("fullyVoucherCovered")
                        .isJsonPrimitive())
                        migrated.fullyVoucherCovered = header.get("fullyVoucherCovered")
                            .getAsBoolean();
                }
                envelope.blueprint = migrated;
                Entry replacement = new Entry(
                    envelope,
                    compact.length + bound.length,
                    HologramBlueprintContentHash.of(compact),
                    previous.revision + 1,
                    compact);
                if (!task.valid(closed, runtimeEpoch)) throw new IOException("Library connection or runtime changed");
                Entry latest = published.get(previous.blueprint.id);
                if (latest == null || latest != previous || latest.revision != previous.revision)
                    throw new IOException("Blueprint changed during library upgrade");
                long nextBytes = storedBytes - previous.bytes + replacement.bytes;
                long nextDtoBytes = publicDtoBytes - previous.dtoBytes + replacement.dtoBytes;
                if (nextBytes > MAX_STORED_BYTES) throw new IOException("Server library byte budget is full");
                if (nextDtoBytes > MAX_PUBLIC_DTO_BYTES)
                    throw new IOException("Server library expanded DTO memory budget is full");
                String warning = writePublicPair(
                    previous.blueprint.id,
                    compact,
                    bound,
                    () -> peer.online && peer.admin && token > peer.retiredThrough && !closed && epoch == runtimeEpoch);
                Map<String, Entry> next = new LinkedHashMap<>(published);
                next.put(previous.blueprint.id, replacement);
                publishIndex(next);
                storedBytes = nextBytes;
                publicDtoBytes = nextDtoBytes;
                catalogRevision++;
                row.setString("state", "upgraded");
                row.setString("reason", warning.substring(0, Math.min(512, warning.length())));
                task.upgraded++;
            }
        } catch (IOException | RuntimeException failure) {
            row.setString("state", "skipped");
            String reason = failure.getMessage() == null ? failure.getClass()
                .getSimpleName() : failure.getMessage();
            row.setString("reason", reason.substring(0, Math.min(512, reason.length())));
            task.skipped++;
        }
        task.report.add(row);
    }

    private static final class UpgradeTask {

        final Peer peer;
        final long token;
        final long epoch;
        final List<Entry> entries;
        final List<NBTTagCompound> report;
        int index;
        int upgraded, current, skipped;

        UpgradeTask(Peer peer, long token, long epoch, List<Entry> entries) {
            this.peer = peer;
            this.token = token;
            this.epoch = epoch;
            this.entries = entries;
            this.report = new ArrayList<>(entries.size());
        }

        boolean valid(boolean closed, long runtimeEpoch) {
            return peer.online && peer.admin && token > peer.retiredThrough && !closed && epoch == runtimeEpoch;
        }

        boolean done() {
            return index >= entries.size();
        }
    }

    private void sendUpgradeReport(Peer peer) {
        UpgradeReport report = peer.upgradeReport;
        if (report == null) return;
        if (!peer.online || report.token <= peer.retiredThrough) {
            peer.upgradeReport = null;
            return;
        }
        NBTTagCompound reply = report.next();
        send(peer, reply);
        if (reply.getBoolean("complete")) {
            peer.upgradeReport = null;
            list(peer, 0);
        }
    }

    static final class UpgradeReport {

        final long token;
        final List<NBTTagCompound> entries;
        final int upgraded, current, skipped, pages;
        int page;

        UpgradeReport(long token, List<NBTTagCompound> entries, int upgraded, int current, int skipped) {
            this.token = token;
            this.entries = entries;
            this.upgraded = upgraded;
            this.current = current;
            this.skipped = skipped;
            pages = Math
                .max(1, (entries.size() + HologramLibraryProtocol.PAGE_SIZE - 1) / HologramLibraryProtocol.PAGE_SIZE);
        }

        NBTTagCompound next() {
            if (page >= pages) throw new IllegalStateException("Library upgrade report already completed");
            NBTTagCompound result = HologramLibraryProtocol.reply("upgradeLibraryResult");
            result.setLong("clientTaskToken", token);
            result.setInteger("upgraded", upgraded);
            result.setInteger("current", current);
            result.setInteger("skipped", skipped);
            result.setInteger("page", page);
            result.setInteger("pages", pages);
            result.setBoolean("complete", page == pages - 1);
            NBTTagList rows = new NBTTagList();
            for (int index = page * HologramLibraryProtocol.PAGE_SIZE; index
                < Math.min(entries.size(), (page + 1) * HologramLibraryProtocol.PAGE_SIZE); index++)
                rows.appendTag(entries.get(index));
            result.setTag("entries", rows);
            result.setString(
                "message",
                "Server blueprint upgrade: " + upgraded
                    + " upgraded, "
                    + current
                    + " current, "
                    + skipped
                    + " skipped");
            page++;
            return result;
        }
    }

    static void requireUpgradeAdmin(boolean admin) throws IOException {
        if (!admin) throw new IOException("Only a server library administrator can upgrade public blueprint storage");
    }

    private void publishIndex(Map<String, Entry> entries) {
        published = Collections.unmodifiableMap(entries);
    }

    static byte[] sanitizePublicDownloadJson(byte[] storedJson) throws IOException {
        byte[] shareJson = HologramBlueprintCompactCodec.publicShare(storedJson);
        HologramPresets.Preset decoded = HologramBlueprintSharing.decodeStored(shareJson);
        if (needsPublicResanitization(decoded)) {
            HologramPresets.Preset sanitized = canonical(decoded);
            return HologramBlueprintCompactCodec.encode(sanitized, (done, total) -> {});
        }
        return shareJson;
    }

    static boolean needsPublicResanitization(HologramPresets.Preset preset) throws IOException {
        if (preset == null) return true;
        int level = HologramDeidentification.level(preset);
        if (level < HologramDeidentification.PUBLIC_SHARE_FLOOR) return true;
        for (List<HologramPresets.Cell> cells : java.util.Arrays.asList(preset.cells, preset.palette)) {
            if (cells == null) continue;
            for (HologramPresets.Cell cell : cells) {
                NBTTagCompound tile = HologramBlueprintNbt.decode(cell.tileNbt);
                NBTTagCompound item = HologramBlueprintNbt.decode(cell.itemNbt);
                rejectDropPayload(tile);
                rejectDropPayload(item);
                if (HologramNetworkSchemas.hasExternalReferences(cell.block(), cell.damage, tile)
                    || HologramNetworkSchemas.hasExternalReferences(cell.block(), cell.damage, item)) return true;
                if (tile != null && (tile.hasKey(HologramNetworkBindings.CAPTURE_ANCHOR)
                    || tile.hasKey("GTSWN_IncorporationIdentity")
                    || HologramNetworkBindings.node(cell.block()) && (tile.hasKey("anchorDim") || tile.hasKey("proxy")
                        || tile.hasKey("linked")
                        || tile.hasKey("anchorGeneration")
                        || tile.hasKey("lastAppliedMigration")
                        || tile.hasKey("placerUUID")
                        || tile.hasKey("placerName"))))
                    return true;
                if (HologramDeidentification.needsProjection(cell.block(), tile, level)
                    || HologramDeidentification.needsProjection(cell.block(), item, level)) return true;
            }
        }
        return false;
    }

    static HologramPresets.Preset canonical(HologramPresets.Preset source) throws IOException {
        HologramPresets.Preset copy = HologramPresets.copy(source);
        HologramPresets.validate(copy);
        // Public library canonicalization never trusts the uploader's self-reported deidentificationLevel.
        copy.deidentificationLevel = Math
            .max(HologramDeidentification.PUBLIC_SHARE_FLOOR, HologramDeidentification.level(copy));
        for (List<HologramPresets.Cell> cells : java.util.Arrays.asList(copy.cells, copy.palette)) {
            if (cells == null) continue;
            for (HologramPresets.Cell cell : cells) {
                NBTTagCompound tile = HologramBlueprintNbt.decode(cell.tileNbt);
                NBTTagCompound item = HologramBlueprintNbt.decode(cell.itemNbt);
                rejectDropPayload(tile);
                rejectDropPayload(item);
                if (HologramNetworkSchemas.sanitizeExternalReferencesStrict(cell.block(), cell.damage, tile)
                    && tile != null) cell.tileNbt = HologramBlueprintNbt.encodeCanonical(tile);
                if (HologramNetworkSchemas.sanitizeExternalReferencesStrict(cell.block(), cell.damage, item)
                    && item != null) cell.itemNbt = HologramBlueprintNbt.encodeCanonical(item);
            }
        }
        // Portable library data has no live-world context, including while canonicalizing on the I/O worker.
        HologramAePolicy.Draft draft = HologramAePolicy.sanitizeOwned(
            copy,
            Collections.emptyMap(),
            Collections.emptyMap(),
            HologramAePolicy.PreparationProgress.NONE);
        if (draft.blocking) throw new IOException("Blueprint contains unresolved AE payloads; repair before upload");
        // Sanitization only removes or normalizes admitted payloads; full validation ran once above.
        return draft.preset;
    }

    private static Field listField() {
        for (Field field : NBTTagList.class.getDeclaredFields()) if (List.class.isAssignableFrom(field.getType())) {
            field.setAccessible(true);
            return field;
        }
        throw new IllegalStateException("NBT list field unavailable");
    }

    @SuppressWarnings("unchecked")
    static void rejectDropPayload(NBTBase tag) throws IOException {
        if (tag instanceof NBTTagCompound) {
            NBTTagCompound compound = (NBTTagCompound) tag;
            for (Object raw : compound.func_150296_c()) {
                String key = (String) raw;
                if (key.toLowerCase(Locale.ROOT)
                    .equals("dropitem")) throw new IOException("Uploaded dropItem payload is forbidden");
                rejectDropPayload(compound.getTag(key));
            }
        } else if (tag instanceof NBTTagList) {
            try {
                for (NBTBase value : (List<NBTBase>) LIST_FIELD.get(tag)) rejectDropPayload(value);
            } catch (IllegalAccessException failure) {
                throw new IOException(failure);
            }
        }
    }

    static byte[] encodeShare(HologramPresets.Preset blueprint) throws IOException {
        return HologramDraftEncoding.encode(blueprint, (done, total) -> {});
    }

    synchronized String savedContentCommitted(EntityPlayerMP player, NBTTagCompound proof) {
        Peer peer = peers.get(HologramLibraryFacade.actorId(player));
        if (closed || peer == null || peer.player != player || !peer.online) return "";
        String hash = trusted.commitSaved(
            peer,
            proof.getString("saveReceipt"),
            proof.hasKey("reviewedJsonSha256", 8) ? proof.getString("reviewedJsonSha256")
                : proof.getString("jsonSha256"));
        if (!hash.isEmpty()) return hash;
        hash = proof.getString("contentHash");
        return trusted.contains(peer.owner, peer, peer.world, runtimeEpoch, hash) ? hash : "";
    }

    synchronized void discardSavedContent(EntityPlayerMP player, NBTTagCompound request) {
        Peer peer = peers.get(HologramLibraryFacade.actorId(player));
        if (peer != null && peer.player == player) trusted.discardPending(peer, request.getString("saveReceipt"));
    }

    boolean enqueue(Runnable task) {
        long epoch = runtimeEpoch;
        if (closed || !tasks.offer(() -> { if (epoch == runtimeEpoch && !closed) task.run(); })) return false;
        synchronized (this) {
            schedulePump(0L);
        }
        return true;
    }

    /** Retire capabilities immediately; serialize temporary-file cleanup with the existing writer. */
    synchronized void restartRuntime() {
        runtimeEpoch++;
        HologramPresets.clearContentCache();
        trusted.clear();
        List<Peer> retired = new ArrayList<>(peers.values());
        for (Peer peer : retired) {
            peer.online = false;
            if (peer.upload != null) peer.upload.valid = false;
            if (peer.download != null) peer.download.valid = false;
        }
        peers.clear();
        hasPeers = false;
        upgradeTask = null;
        tasks.clear();
        if (scheduledPump != null) {
            scheduledPump.cancel(false);
            scheduledPump = null;
            scheduledPumpAtNanos = 0L;
        }
        worker.execute(() -> {
            for (Peer peer : retired) {
                abort(peer);
                clearDownload(peer);
            }
        });
    }

    void changeConfig(boolean admin, long revision, int up, int down, int max) throws IOException {
        checkAvailable();
        config.update(admin, revision, up, down, max);
        broadcastConfig();
    }

    private void queueDownload(Peer peer, byte[] bytes, String name, NBTTagCompound request, String id,
        int artifactVersion) throws IOException {
        // Only an explicit public copy may reserve a download. Server draft export is a notice, never a transfer.
        requirePublicCopy(peer, request);
        if (activeDownloads >= 4 || bytes.length > MAX_RESERVED_BYTES - downloadBytes)
            throw new IOException("Server download queue is busy; retry later");
        long task = request.getLong("clientTaskToken");
        var encoded = HologramLibraryDownload.encode(bytes, () -> publicCopyCurrent(peer, task));
        requirePublicCopy(peer, request);
        peer.download = new Download(encoded, task);
        peer.download.publicId = id;
        peer.download.publicEntry = published.get(id);
        downloadBytes += bytes.length;
        activeDownloads++;
        NBTTagCompound begin = HologramLibraryProtocol.reply("downloadBegin");
        begin.setLong("clientTaskToken", peer.download.clientTaskToken);
        begin.setString("transfer", peer.download.transfer);
        begin.setString("hash", peer.download.payload.hash);
        begin.setInteger("total", peer.download.bytes.length);
        begin.setString("encoding", peer.download.payload.encoding);
        begin.setInteger("decodedTotal", bytes.length);
        begin.setString("id", id);
        begin.setString("name", name == null ? "" : name);
        begin.setString("purpose", "public");
        begin.setInteger("artifactVersion", artifactVersion);
        begin.setString("sourceHash", request.getString("sourceHash"));
        begin.setLong("sourceRevision", request.getLong("sourceRevision"));
        begin.setBoolean("capturePreview", false);
        begin.setBoolean("localSaveReceipt", false);
        begin.setString("localId", request.getString("replaceLocalId"));
        begin.setString("session", request.getString("session"));
        begin.setLong("planRevision", request.getLong("planRevision"));
        send(peer, begin);
        peer.download.startedAt = System.nanoTime();
    }

    private void sendDownload(Peer peer, long now) {
        if (peer.download != null && !canDownload(peer.owner)) {
            long token = peer.download.clientTaskToken;
            clearDownload(peer);
            error(peer, "权限组已变更，公共蓝图读取已取消", token);
            return;
        }
        Download download = peer.download;
        if (download == null || !peer.online) return;
        if (!download.valid || !publicCopyCurrent(peer, download.clientTaskToken)
            || published.get(download.publicId) != download.publicEntry) {
            clearDownload(peer);
            error(peer, "Blueprint session changed; transfer cancelled", download.clientTaskToken);
            return;
        }
        if (now - download.lastActivity > HologramLibraryProtocol.TIMEOUT_NANOS) {
            clearDownload(peer);
            error(peer, "Download timed out; retry", download.clientTaskToken);
            return;
        }
        int length = Math.min(HologramLibraryProtocol.CHUNK_BYTES, download.bytes.length - download.offset);
        download.budgetPolls++;
        if (!downloadBudget.take(peer.owner, length, config.view().downloadKiB * 1024, now)) return;
        NBTTagCompound chunk = HologramLibraryProtocol.reply("downloadChunk");
        chunk.setLong("clientTaskToken", download.clientTaskToken);
        chunk.setString("transfer", download.transfer);
        chunk.setInteger("index", download.index++);
        chunk.setByteArray(
            "data",
            java.util.Arrays.copyOfRange(download.bytes, download.offset, download.offset + length));
        send(peer, chunk);
        download.lastActivity = now;
        download.offset += length;
        if (download.offset == download.bytes.length) {
            NBTTagCompound done = HologramLibraryProtocol.reply("downloadDone");
            done.setLong("clientTaskToken", download.clientTaskToken);
            done.setString("transfer", download.transfer);
            send(peer, done);
            clearDownload(peer);
        }
    }

    private void broadcastConfig() {
        List<Peer> copy;
        synchronized (this) {
            copy = new ArrayList<>(peers.values());
        }
        for (Peer peer : copy) if (peer.online) send(peer, statusTag(peer.admin));
    }

    private void send(Peer peer, NBTTagCompound tag) {
        if ("config".equals(tag.getString("op"))) {
            HologramLibraryPermissions.Group group = policy(peer.owner);
            tag.setString("permissionGroup", group.name);
            tag.setBoolean("canPublish", group.publish);
            tag.setBoolean("canDownload", group.download);
            tag.setInteger("memberQuota", group.quota);
        }
        if (peer.online && !closed) HologramNetwork.sendLibraryReply(peer.player, tag);
    }

    private static long taskToken(Peer peer) {
        if (peer.download != null) return peer.download.clientTaskToken;
        return peer.upload == null ? 0L : peer.upload.request.getLong("clientTaskToken");
    }

    private void error(Peer peer, String message, long clientTaskToken) {
        NBTTagCompound tag = HologramLibraryProtocol.reply("error");
        tag.setLong("clientTaskToken", clientTaskToken);
        tag.setString(
            "message",
            message == null ? "Library operation failed" : message.substring(0, Math.min(256, message.length())));
        send(peer, tag);
        if (config != null) send(peer, statusTag(peer.admin));
    }

    private void abort(Peer peer) {
        Upload upload;
        synchronized (this) {
            upload = peer.upload;
            if (upload == null) return;
            upload.valid = false;
            peer.upload = null;
            peer.requests.discard(upload.transfer, upload.request.getLong("clientTaskToken"));
        }
        try {
            upload.output.close();
            Files.deleteIfExists(upload.temp);
        } catch (IOException failure) {
            GTMiaoBlueprint.LOG.warn("Library temporary upload cleanup failed", failure);
        }
        reservedBytes -= upload.total;
        activeUploads--;
        uploadBudget.cancel(peer.owner);
    }

    private void clearDownload(Peer peer) {
        if (peer.download == null) return;
        downloadBytes -= peer.download.payload.decodedTotal;
        activeDownloads--;
        peer.download = null;
        downloadBudget.cancel(peer.owner);
    }

    void stop() {
        closed = true;
        trusted.clear();
        synchronized (this) {
            upgradeTask = null;
            if (scheduledPump != null) {
                scheduledPump.cancel(false);
                scheduledPump = null;
                scheduledPumpAtNanos = 0L;
            }
        }
        worker.execute(() -> {
            List<Peer> copy;
            synchronized (this) {
                copy = new ArrayList<>(peers.values());
                peers.clear();
                hasPeers = false;
            }
            for (Peer peer : copy) {
                peer.online = false;
                abort(peer);
                clearDownload(peer);
            }
        });
        worker.shutdown();
    }

    private static final class Envelope {

        int schema = 1;
        String owner, uploadedBy;
        HologramPresets.Preset blueprint;
    }

    private static final class Entry {

        final UUID owner;
        final String uploadedBy;
        final HologramPresets.Preset blueprint;
        final int bytes;
        final String hash;
        final long revision, dtoBytes;
        final String storedJsonHash;
        final boolean compactSource;
        final HologramNativePublicStore.Slot nativeSlot;

        Entry(HologramNativePublicStore.Slot slot) {
            nativeSlot = slot;
            owner = slot.owner();
            uploadedBy = slot.uploader();
            blueprint = null;
            bytes = slot.bytes();
            hash = slot.digest();
            revision = slot.revision();
            dtoBytes = 0;
            storedJsonHash = null;
            compactSource = true;
        }

        String id() {
            return nativeSlot == null ? blueprint.id : nativeSlot.id();
        }

        String name() {
            return nativeSlot == null ? blueprint.name
                : nativeSlot.label()
                    .name();
        }

        String author() {
            return nativeSlot == null ? (blueprint.authorName == null ? "" : blueprint.authorName)
                : nativeSlot.label()
                    .author();
        }

        int cells() {
            return nativeSlot == null ? blueprint.cells.size()
                : nativeSlot.label()
                    .cells();
        }

        int structures() {
            return nativeSlot == null ? blueprint.structures.size()
                : nativeSlot.label()
                    .structures();
        }

        String version() {
            return nativeSlot == null ? (blueprint.nativeBlueprint == null ? "" : blueprint.nativeBlueprint.gtmbVersion)
                : nativeSlot.label()
                    .version();
        }

        /** Publication and explicit migration use the compact writers; loading binds the observed original format. */
        Entry(Envelope envelope, int bytes, String hash, long revision, byte[] json) throws IOException {
            this(envelope, bytes, hash, revision, json, true);
        }

        Entry(Envelope envelope, int bytes, String hash, long revision, byte[] json, boolean compactSource)
            throws IOException {
            this.compactSource = compactSource;
            nativeSlot = null;
            dtoBytes = HologramTrustedBlueprintCache.dtoWeight(envelope.blueprint, json.length);
            storedJsonHash = HologramBlueprintArtifact.hash(json);
            this.hash = hash;
            this.revision = revision;
            owner = UUID.fromString(envelope.owner);
            uploadedBy = envelope.uploadedBy;
            blueprint = envelope.blueprint;
            this.bytes = bytes;
        }
    }

    /** Mailboxes can be evicted; exactly one small watermark lives on the authenticated transport itself. */
    private static final class PublicCopyHistory {

        final UUID owner;
        volatile long retiredThrough;
        private long claimedThrough, publishedThrough;

        PublicCopyHistory(UUID owner) {
            this.owner = owner;
        }

        synchronized void retire(long token) {
            retiredThrough = Math.max(retiredThrough, token);
        }

        synchronized boolean claimUpload(long token) {
            if (token <= retiredThrough || token <= publishedThrough) return false;
            publishedThrough = token;
            return true;
        }

        synchronized boolean claim(long token) {
            if (token <= retiredThrough || token <= claimedThrough) return false;
            claimedThrough = token;
            return true;
        }
    }

    private static final class PublicCopyConnection {

        final NetHandlerPlayServer handler;
        final NetworkManager network;
        final Channel channel;
        final PublicCopyHistory history;

        private PublicCopyConnection(NetHandlerPlayServer handler, NetworkManager network, Channel channel,
            PublicCopyHistory history) {
            this.handler = handler;
            this.network = network;
            this.channel = channel;
            this.history = history;
        }

        boolean current(EntityPlayerMP player) {
            return current(player, handler, network, channel);
        }

        private static boolean current(EntityPlayerMP player, NetHandlerPlayServer handler, NetworkManager network,
            Channel channel) {
            return channel != null && channel.isOpen()
                && player.playerNetServerHandler == handler
                && handler.playerEntity == player
                && handler.netManager == network
                && network.getNetHandler() == handler
                && network.channel() == channel;
        }

        static PublicCopyConnection capture(EntityPlayerMP player) {
            NetHandlerPlayServer handler = player.playerNetServerHandler;
            NetworkManager network = handler == null ? null : handler.netManager;
            Channel channel = network == null ? null : network.channel();
            if (!current(player, handler, network, channel)) return null;
            UUID owner = HologramLibraryFacade.actorId(player);
            Attribute<PublicCopyHistory> attribute = channel.attr(PUBLIC_COPY_HISTORY);
            PublicCopyHistory history = attribute.get();
            if (history == null) {
                PublicCopyHistory fresh = new PublicCopyHistory(owner);
                history = attribute.setIfAbsent(fresh);
                if (history == null) history = fresh;
            }
            // No player, world, or library is retained by the attribute after the channel closes.
            return owner.equals(history.owner) && current(player, handler, network, channel)
                ? new PublicCopyConnection(handler, network, channel, history)
                : null;
        }
    }

    private static final class Peer {

        final EntityPlayerMP player;
        final Object world;
        final UUID owner;
        final String name;
        final PublicCopyConnection copyConnection;
        final HologramLibraryProtocol.RequestQueue requests = new HologramLibraryProtocol.RequestQueue();
        volatile boolean online = true, admin;
        volatile Upload upload;
        volatile Download download;
        UpgradeReport upgradeReport;
        volatile long retiredThrough;

        Peer(EntityPlayerMP player) {
            this.player = player;
            world = net.minecraft.server.MinecraftServer.getServer();
            owner = HologramLibraryFacade.actorId(player);
            name = player.getCommandSenderName();
            copyConnection = PublicCopyConnection.capture(player);
        }
    }

    private static final class Upload {

        final String transfer, hash, replace;
        final int total;
        final NBTTagCompound request;
        final Path temp;
        final OutputStream output;
        final MessageDigest digest = HologramLibraryProtocol.digest();
        int offset, index;
        boolean ackPending;
        long lastActivity = System.nanoTime();
        volatile boolean valid = true;

        Upload(NBTTagCompound request, Path temp, OutputStream output) {
            this.request = request;
            transfer = request.getString("transfer");
            hash = request.getString("hash");
            total = request.getInteger("total");
            replace = request.getString("replaceId");
            this.temp = temp;
            this.output = output;
        }
    }

    private static final class Download {

        String publicId;
        Entry publicEntry;
        final String transfer = UUID.randomUUID()
            .toString();
        final byte[] bytes;
        final HologramLibraryDownload.Encoded payload;
        final long clientTaskToken;
        int offset, index;
        int budgetPolls;
        long startedAt;
        long lastActivity = System.nanoTime();
        volatile boolean valid = true;

        Download(HologramLibraryDownload.Encoded payload, long clientTaskToken) {
            this.payload = payload;
            this.clientTaskToken = clientTaskToken;
            this.bytes = payload.bytes;
        }
    }
}
