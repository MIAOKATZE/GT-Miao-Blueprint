// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import java.io.IOException;
import java.nio.file.Files;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;

import com.miaokatze.gtmb.common.items.hologram.ItemNekoHologramProjector;
import com.miaokatze.gtmb.hologram.HologramLocalBlueprintInputs;
import com.miaokatze.gtmb.hologram.HologramPreviewPose;
import com.miaokatze.gtmb.hologram.HologramWorldFlow;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintDefinition;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintLimits;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintMigration;
import com.miaokatze.gtmb.hologram.gtnb.NativeBlueprintPairStore;
import com.miaokatze.gtmb.main.GTMiaoBlueprint;

/** A detached display copy survives world changes. Never persist a server quote, construction ticket or paid state. */
final class HologramOrderSnapshot {

    private static final HologramLibraryClient LIBRARY = HologramLibraryClient.INSTANCE;
    private static volatile Restore pending;

    private HologramOrderSnapshot() {}

    private static HologramOrderFiles files(Minecraft mc) {
        String address = mc.isIntegratedServerRunning() && mc.getIntegratedServer() != null
            ? "save:" + mc.getIntegratedServer()
                .getFolderName()
            : "server:" + (mc.func_147104_D() == null ? "" : mc.func_147104_D().serverIP);
        return new HologramOrderFiles(mc.mcDataDir.toPath(), address, mc.thePlayer.getUniqueID());
    }

    interface Source {

        void save(Consumer<NBTTagCompound> ready, Runnable failed);
    }

    private interface Payload {

        byte[] read(HologramOrderFiles files) throws IOException;
    }

    private static Source source(NBTTagCompound info, NBTTagCompound options, Payload payload) {
        return (ready, failed) -> {
            Minecraft mc = Minecraft.getMinecraft();
            var storage = files(mc);
            var owner = HologramClientStockNative.context(mc);
            var metadata = (NBTTagCompound) info.copy();
            String id = UUID.randomUUID()
                .toString();
            metadata.setString("id", id);
            LIBRARY.orderWork(() -> {
                storage.store(metadata, (NBTTagCompound) options.copy(), payload.read(storage));
                LIBRARY.projectedMain(() -> {
                    if (owner.same(HologramClientStockNative.context(mc))) ready.accept(metadata);
                    else erase(storage, id);
                });
            }, error -> {
                GTMiaoBlueprint.LOG.warn("Could not preserve an order preview", error);
                failed.run();
            });
        };
    }

    static NBTTagCompound metadata(String kind, String name, ItemStack icon, boolean voucher, int[] anchor) {
        var out = new NBTTagCompound();
        out.setString("kind", kind);
        String text = name.replaceAll("§.|[\\p{Cntrl}]", "")
            .trim();
        out.setString("name", text.substring(0, Math.min(96, text.length())));
        var item = new NBTTagCompound();
        if (icon != null && icon.getItem() != null)
            new ItemStack(icon.getItem(), 1, icon.getItemDamage()).writeToNBT(item);
        out.setTag("icon", item);
        out.setBoolean("locked", anchor != null);
        out.setInteger("x", anchor == null ? 0 : anchor[0]);
        out.setInteger("y", anchor == null ? 0 : anchor[1]);
        out.setInteger("z", anchor == null ? 0 : anchor[2]);
        out.setBoolean("voucher", voucher);
        out.setString("sha", "");
        out.setInteger("previewCopies", 1);
        out.setBoolean("previewOnly", false);
        return out;
    }

    private static NBTTagCompound settings(HologramIsoDeclaration declaration, int[] recipe) {
        var options = new NBTTagCompound();
        options.setIntArray("pose", recipe.clone());
        if (declaration != null) {
            options.setTag("controller", declaration.controller.writeToNBT(new NBTTagCompound()));
            options.setTag("choices", declaration.settings.copy());
        }
        return options;
    }

    static Source placement(HologramLocalPlacement.Submission frozen, boolean voucher) {
        var input = frozen.source();
        if (input == null || input.nativeReceipt == null) return null;
        var declaration = HologramIsoStructure.INSTANCE.orderDeclaration(input);
        var intent = frozen.intent();
        boolean locked = !intent.getBoolean("previewOnly") || intent.getBoolean("siteLocked");
        int[] fixed = locked ? new int[] { intent.getInteger("x"), intent.getInteger("y"), intent.getInteger("z") }
            : null;
        var icon = declaration == null ? Minecraft.getMinecraft().thePlayer.getHeldItem() : declaration.controller;
        var name = declaration == null ? frozen.display().data.getString("virtualPresetName") : icon.getDisplayName();
        var info = metadata(declaration == null ? "blueprint" : "structure", name, icon, voucher, fixed);
        info.setBoolean("previewOnly", intent.getBoolean("previewOnly"));
        info.setInteger("previewCopies", Math.max(1, intent.getInteger("previewCopies")));
        var receipt = input.nativeReceipt;
        info.setString("sha", receipt.physicalHash);
        var options = settings(declaration, intent.getIntArray("previewPose"));
        return source(
            info,
            options,
            files -> NativeBlueprintPairStore.readRegular(receipt.source, NativeBlueprintLimits.FILE_BYTES));
    }

    static Source editor(HologramScreen screen, boolean voucher) {
        if (screen == null) return null;
        var state = screen.ui.session.state();
        var declaration = screen.orderDeclaration();
        if (declaration != null) {
            var item = declaration.controller;
            var info = metadata("structure", item.getDisplayName(), item, voucher, null);
            return source(
                info,
                settings(declaration, new int[0]),
                files -> HologramLocalBlueprintInputs.encodeCarriedController(
                    state.data,
                    state.cells.size(),
                    i -> state.cells.get(i)
                        .tag(),
                    item,
                    () -> true).bytes);
        }
        var document = screen.ui.session.document();
        if (document != null) {
            var info = metadata(
                "blueprint",
                state.data.getString("virtualPresetName"),
                Minecraft.getMinecraft().thePlayer.getHeldItem(),
                voucher,
                null);
            if (document.nativeDraft() == null) {
                var frozen = document.freeze();
                return source(
                    info,
                    new NBTTagCompound(),
                    files -> NativeBlueprintMigration.convert(frozen.artifact()).bytes);
            }
            var edits = document.nativeDraft()
                .revision();
            return source(info, new NBTTagCompound(), files -> {
                try (var lease = edits.source()
                    .retain()) {
                    var temp = Files.createTempFile(files.directory(), "draft-", ".gtnb");
                    try {
                        edits.write(temp);
                        return NativeBlueprintPairStore.readRegular(temp, NativeBlueprintLimits.FILE_BYTES);
                    } finally {
                        Files.deleteIfExists(temp);
                    }
                }
            });
        }
        var site = screen.stockNativeSite();
        var choices = screen.isoSiteSettings();
        if (site == null || choices == null) return null;
        var tile = site.controller();
        var item = site.machine()
            .getStackForm(1);
        var info = metadata(
            "site",
            state.data.getString("title"),
            item,
            voucher,
            new int[] { tile.xCoord, tile.yCoord, tile.zCoord });
        var options = new NBTTagCompound();
        options.setInteger("machine", site.controllerId());
        options.setInteger("facing", site.facing());
        options.setTag("choices", choices);
        return source(info, options, files -> null);
    }

    static void discard(NBTTagCompound snapshot) {
        var mc = Minecraft.getMinecraft();
        String id = snapshot.getString("id");
        if (mc.thePlayer != null && HologramLibraryClient.canonicalProjectorId(id)) erase(files(mc), id);
    }

    private static void erase(HologramOrderFiles storage, String id) {
        LIBRARY.orderWork(
            () -> storage.discard(id),
            error -> GTMiaoBlueprint.LOG.warn("Could not remove archived order preview", error));
    }

    /** Resolve the local copy before asking the server to move anyone. */
    static void prepare(NBTTagCompound snapshot, Runnable ready) {
        var mc = Minecraft.getMinecraft();
        if (mc.thePlayer == null || mc.theWorld == null
            || pending != null
            || HologramLocalPlacement.INSTANCE.submitting()
            || HologramBackgroundTasks.busy()) {
            notice("busy");
            return;
        }
        var storage = files(mc);
        var request = new Restore(mc, snapshot);
        pending = request;
        LIBRARY.orderWork(() -> {
            var details = storage.load(request.snapshot);
            var saved = details.getCompoundTag("snapshot");
            if (!"site".equals(saved.getString("kind"))) {
                var receipt = storage.liveCopy(saved);
                try {
                    var index = new HologramNativeViewport.Index();
                    java.util.function.BooleanSupplier live = () -> pending == request;
                    try (var nativeFile = NativeBlueprintPairStore.openExact(
                        receipt.source,
                        receipt.png,
                        receipt.physicalHash,
                        receipt.pngHash,
                        null,
                        frame -> index.collect(frame, live))) {
                        var state = HologramLibraryClient
                            .nativeDisplayModel(nativeFile, receipt.logicalId, receipt, index, live);
                        if (state.nativeViewport == null || state.nativeViewport.placement == null)
                            throw new IOException("Stored blueprint cannot be reviewed");
                        request.source = HologramLibraryClient.transientSource(receipt, state);
                        request.lease = request.source.pinNative();
                    }
                } catch (Exception failure) {
                    HologramLibraryClient.discardCarriedTemporary(receipt);
                    throw failure;
                }
            }
            LIBRARY.projectedMain(() -> {
                request.details = details;
                if (pending != request || !request.connected(mc) || request.screen != mc.currentScreen) {
                    request.close();
                    return;
                }
                request.expires = deadline();
                ready.run();
            });
        }, error -> {
            if (pending == request) {
                request.close();
                GTMiaoBlueprint.LOG.warn("Could not reopen an order preview", error);
                notice("unavailable");
            }
        });
    }

    static void cancelPrepare() {
        if (pending != null && pending.ack == null) pending.close();
    }

    static void receive(NBTTagCompound reply, BiConsumer<String, String> ack) {
        if (reply.hasKey("discardSnapshot", 10)) discard(reply.getCompoundTag("discardSnapshot"));
        var request = pending;
        if (request == null || request.details == null || request.ack != null) return;
        if (!reply.hasKey("resumeSnapshot", 10)) {
            if (!reply.getString("statusKey")
                .isEmpty()) request.close();
            return;
        }
        if (!request.snapshot.getString("id")
            .equals(
                reply.getCompoundTag("resumeSnapshot")
                    .getString("id")))
            return;
        request.dimension = reply.getInteger("resumeDimension");
        request.token = reply.getString("resumeToken");
        request.order = reply.getString("resumeOrder");
        request.ack = ack;
        request.expires = deadline();
    }

    static void tick(Minecraft mc) {
        var request = pending;
        if (request == null) return;
        if (!request.connected(mc) || System.nanoTime() - request.expires >= 0) {
            boolean waiting = request.ack != null;
            request.close();
            if (waiting && mc.thePlayer != null) notice("not_ready");
            return;
        }
        if (request.ack == null || !LIBRARY.orderWorldReady(mc)
            || mc.thePlayer.isDead
            || mc.thePlayer.dimension != request.dimension
            || mc.theWorld.provider.dimensionId != request.dimension
            || mc.currentScreen != null
            || !ItemNekoHologramProjector.isProjector(mc.thePlayer.getHeldItem())
            || HologramBackgroundTasks.busy()
            || HologramLocalPlacement.INSTANCE.submitting()) return;
        try {
            if (!request.restore(mc)) return;
            request.close();
            request.ack.accept(request.order, request.token);
        } catch (RuntimeException | IOException unavailable) {
            request.close();
            GTMiaoBlueprint.LOG.warn("Order preview was not restored", unavailable);
            notice("not_ready");
        }
    }

    private static long deadline() {
        return System.nanoTime() + TimeUnit.SECONDS.toNanos(90);
    }

    private static void notice(String key) {
        HologramClient.selectionNotice(HologramUiText.projector("order.snapshot." + key));
    }

    static HologramPreviewPose orientation(int[] recipe) throws IOException {
        if (recipe.length > HologramPreviewPose.MAX_RECIPE_LENGTH) throw new IOException("Invalid pose");
        var pose = new HologramPreviewPose();
        for (int turn : recipe) {
            if (turn != 0 && turn != 1) throw new IOException("Invalid pose");
            pose = pose.turn(turn == 1);
        }
        return pose;
    }

    private static final class Restore {

        final UUID player;
        final Object connection, screen;
        final NBTTagCompound snapshot;
        NBTTagCompound details;
        HologramLibraryClient.DisplaySource source;
        NativeBlueprintDefinition.Lease lease;
        HologramIsoSite site;
        int dimension;
        String token, order;
        BiConsumer<String, String> ack;
        long expires = deadline();
        boolean installed;

        Restore(Minecraft mc, NBTTagCompound snapshot) {
            player = mc.thePlayer.getUniqueID();
            connection = mc.getNetHandler();
            screen = mc.currentScreen;
            this.snapshot = (NBTTagCompound) snapshot.copy();
        }

        boolean connected(Minecraft mc) {
            return connection != null && mc.getNetHandler() == connection
                && (mc.thePlayer == null || player.equals(mc.thePlayer.getUniqueID()));
        }

        boolean restore(Minecraft mc) throws IOException {
            var saved = details.getCompoundTag("snapshot");
            int x = saved.getInteger("x"), y = saved.getInteger("y"), z = saved.getInteger("z");
            boolean locked = saved.getBoolean("locked");
            if (locked && !HologramWorldFlow.worldPosition(x, y, z, mc.theWorld.getHeight()))
                throw new IOException("Original anchor is outside this world");
            if ("site".equals(saved.getString("kind"))) return restoreSite(mc, x, y, z);
            var placement = HologramLocalPlacement.INSTANCE;
            if (!installed) {
                HologramIsoDeclaration declaration = null;
                if ("structure".equals(saved.getString("kind"))) {
                    var item = ItemStack.loadItemStackFromNBT(details.getCompoundTag("controller"));
                    if (item == null) throw new IOException("Controller unavailable");
                    declaration = new HologramIsoDeclaration(item, details.getCompoundTag("choices"));
                }
                placement.restoreOrder(
                    source,
                    orientation(details.getIntArray("pose")),
                    declaration,
                    locked ? new int[] { x, y, z } : null,
                    saved.getBoolean("voucher"));
                installed = true;
            }
            if (placement.display() == null || !placement.activeHeld()) throw new IOException("Preview retired");
            return locked ? placement.locked()
                : placement
                    .previewMaterials(Math.max(1, snapshot.getInteger("previewCopies")), saved.getBoolean("voucher"));
        }

        private boolean restoreSite(Minecraft mc, int x, int y, int z) throws IOException {
            if (site != null) {
                if (!HologramIsoSite.owns(site.screen)) throw new IOException("Controller changed");
                if (!site.screen.siteReady()) return false;
                if (!HologramScreen
                    .sameControllerTargetInput(details.getCompoundTag("choices"), site.screen.isoSiteSettings()))
                    throw new IOException("Controller options changed");
                return site.current();
            }
            if (!mc.theWorld.blockExists(x, y, z)) return false;
            var current = HologramClientStockNative.DeclarationSite
                .read(mc.theWorld, mc.theWorld.getTileEntity(x, y, z));
            if (current == null || !HologramIsoSite.near(mc, x, y, z)) return false;
            if (current.controllerId() != details.getInteger("machine")
                || current.facing() != details.getInteger("facing")) throw new IOException("Controller changed");
            var hit = new MovingObjectPosition(x, y, z, 1, Vec3.createVectorHelper(x + .5, y + .5, z + .5));
            if (!HologramIsoSite.idleInput()) return false;
            HologramLocalPlacement.INSTANCE.clear();
            HologramIsoSite.clear(false);
            if (!HologramIsoSite.selectTarget(hit)) return false;
            site = HologramIsoSite.get();
            if (site != null)
                site.screen.restoreOrderChoices(details.getCompoundTag("choices"), snapshot.getBoolean("voucher"));
            return false;
        }

        void close() {
            if (pending == this) pending = null;
            if (details == null) return; // The worker owns its pair until handoff.
            if (lease != null) {
                lease.close();
                lease = null;
            }
            if (source != null && !installed) HologramLibraryClient.discardCarriedTemporary(source.nativeReceipt);
        }
    }
}
