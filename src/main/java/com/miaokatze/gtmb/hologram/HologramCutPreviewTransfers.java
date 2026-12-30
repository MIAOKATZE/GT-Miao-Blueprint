// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import net.minecraft.nbt.NBTTagCompound;

import cpw.mods.fml.common.network.simpleimpl.SimpleNetworkWrapper;

/** Main-thread authorization and publication. The worker reads the captured owner's file and encodes its appearance. */
final class HologramCutPreviewTransfers {

    private static final int TRANSFERS = 4;
    private static final ThreadPoolExecutor encoder = new ThreadPoolExecutor(
        1,
        1,
        0,
        TimeUnit.MILLISECONDS,
        new ArrayBlockingQueue<>(TRANSFERS),
        task -> {
            Thread thread = new Thread(task, "GTMB cut model worker");
            thread.setDaemon(true);
            return thread;
        });
    private static final Map<UUID, Transfer> outgoing = new LinkedHashMap<>();
    private static long sequence;

    private HologramCutPreviewTransfers() {}

    static boolean available(HologramWorkspace.ActionEndpoint endpoint) {
        return outgoing.containsKey(endpoint.actor) || outgoing.size() < TRANSFERS;
    }

    static boolean offer(HologramWorkspace.ActionEndpoint endpoint, HologramCutStorage storage, String requestId,
        String id, long entrySequence, BooleanSupplier current) {
        if (!available(endpoint) || !HologramWorkspace.currentActionEndpoint(endpoint) || !current.getAsBoolean())
            return false;
        retire(outgoing.remove(endpoint.actor));
        Transfer transfer = new Transfer(endpoint, storage, requestId, id, entrySequence, ++sequence, current);
        outgoing.put(endpoint.actor, transfer);
        try {
            encoder.execute(transfer);
            return true;
        } catch (RejectedExecutionException full) {
            outgoing.remove(endpoint.actor);
            retire(transfer);
            return false;
        }
    }

    static void cancel(HologramWorkspace.ActionEndpoint endpoint) {
        Transfer transfer = outgoing.get(endpoint.actor);
        if (transfer != null && transfer.endpoint == endpoint) {
            outgoing.remove(endpoint.actor);
            retire(transfer);
        }
    }

    static void clear() {
        outgoing.values()
            .forEach(HologramCutPreviewTransfers::retire);
        outgoing.clear();
    }

    static void tick(SimpleNetworkWrapper channel) {
        if (outgoing.isEmpty()) return;
        Iterator<Transfer> work = outgoing.values()
            .iterator();
        while (work.hasNext()) {
            Transfer transfer = work.next();
            if (!HologramWorkspace.currentActionEndpoint(transfer.endpoint) || !transfer.current.getAsBoolean()) {
                work.remove();
                retire(transfer);
                continue;
            }
            Refusal refusal = transfer.refusal;
            if (refusal != null) {
                work.remove();
                retire(transfer);
                HologramCutService
                    .refuseModelPreview(transfer.endpoint, transfer.requestId, refusal.code, refusal.message);
                continue;
            }
            byte[] bytes = transfer.bytes;
            if (bytes == null) continue;
            int end = Math.min(bytes.length, transfer.offset + HologramSnapshotAssembly.CHUNK_BYTES);
            try {
                channel.sendTo(
                    new HologramNetwork.CutPreviewFragment(
                        transfer.sequence,
                        bytes.length,
                        transfer.offset / HologramSnapshotAssembly.CHUNK_BYTES,
                        Arrays.copyOfRange(bytes, transfer.offset, end)),
                    transfer.endpoint.player);
                transfer.offset = end;
            } catch (RuntimeException disconnected) {
                work.remove();
                retire(transfer);
                continue;
            }
            if (end == bytes.length) {
                work.remove();
                retire(transfer);
            }
        }
    }

    private static void retire(Transfer transfer) {
        if (transfer != null) {
            transfer.active = false;
            encoder.remove(transfer);
        }
    }

    private enum Refusal {

        PENDING("preview_recovery_pending", "该暂存有待恢复的操作，暂时无法预览。"),
        CHANGED("preview_entry_changed", "剪切条目已变化，请同步暂存后重试。"),
        UNAVAILABLE("preview_unavailable", "此剪切模型无法预览，暂存已保留。"),
        BUDGET("preview_budget", "这条剪切的模型超出预览容量或无法读取，仍可按范围操作。");

        final String code, message;

        Refusal(String code, String message) {
            this.code = code;
            this.message = message;
        }
    }

    private static final class Transfer implements Runnable {

        final HologramWorkspace.ActionEndpoint endpoint;
        final HologramCutStorage storage;
        final String requestId, id;
        final long entrySequence, sequence;
        final BooleanSupplier current;
        int offset;
        volatile boolean active = true;
        volatile Refusal refusal;
        volatile byte[] bytes;

        Transfer(HologramWorkspace.ActionEndpoint endpoint, HologramCutStorage storage, String requestId, String id,
            long entrySequence, long sequence, BooleanSupplier current) {
            this.endpoint = endpoint;
            this.storage = storage;
            this.requestId = requestId;
            this.id = id;
            this.entrySequence = entrySequence;
            this.sequence = sequence;
            this.current = current;
        }

        @Override
        public void run() {
            if (!active) return;
            NBTTagCompound model;
            try {
                NBTTagCompound state = storage.load();
                if (!active) return;
                if (state.hasKey("pending")) {
                    refusal = Refusal.PENDING;
                    return;
                }
                if (state.getTagList("entries", 10)
                    .tagCount() > HologramCutProtocol.MAX_ENTRIES) throw new IOException("Invalid Cut directory");
                NBTTagCompound entry = HologramCutService.find(state, id);
                if (entry == null || !entry.hasKey("sequence", 4) || entry.getLong("sequence") != entrySequence) {
                    refusal = Refusal.CHANGED;
                    return;
                }
                model = HologramCutPreviewModel.create(requestId, entry);
            } catch (IOException | RuntimeException rejected) {
                if (active) refusal = Refusal.UNAVAILABLE;
                return;
            }
            try {
                if (active) bytes = HologramCutPreviewModel.encode(model, () -> active);
            } catch (IOException | RuntimeException rejected) {
                if (active) refusal = Refusal.BUDGET;
            }
        }
    }
}
