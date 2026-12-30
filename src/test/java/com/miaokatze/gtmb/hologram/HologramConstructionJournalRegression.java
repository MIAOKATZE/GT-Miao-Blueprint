// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import static com.miaokatze.gtmb.hologram.TestSupport.require;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.UUID;

import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;

import appeng.api.storage.data.IAEItemStack;

/** Actual forced/atomic files, native NBT and shared production extraction/restore boundaries. */
public final class HologramConstructionJournalRegression {

    public static void main(String[] args) throws Exception {
        if (!MinecraftTestBootstrap.enter(HologramConstructionJournalRegression.class, args)) return;
        run();
        System.out.println("HologramConstructionJournalRegression PASS");
        System.exit(0);
    }

    public static void run() {
        Path previous = HologramConstructionJournal.STORAGE_ROOT.get();
        try (AutoCloseable scope = HologramDemolitionDestinationRegression.nativeClassScope()) {
            Path root = Files.createTempDirectory("gtmb-durable-recovery-");
            HologramConstructionJournal.STORAGE_ROOT.set(root);
            HologramRecoveryDeliveryRegression.Fixture f = new HologramRecoveryDeliveryRegression.Fixture();
            nonDurableCleanup(f);
            nativeProviderCoverage();
            containerFenceCoverage(root);
            callbackBindingCoverage();
            sparseLocalCoverage();
            retiredAdmission(root);
            legacySettledCompaction(root);
            prepaidStoreCoverage(root);
            Field identity = TestSupport.field(net.minecraft.entity.Entity.class, "entityUniqueID");
            identity.set(f.player, java.util.UUID.randomUUID());
            ItemStack[] original = HologramMaterialAccess.copyInventory(f.player);
            NBTTagCompound journal = HologramConstructionJournal
                .begin(f.player, 1, 64, 1, Blocks.stone, 2, null, original);
            HologramMaterials.Transaction payment = f.context.begin()
                .journal(journal);
            require(
                journal.getTag("heldInventory") == journal.getTag("beforeInventory"),
                "initial held inventory reuses immutable initial evidence");
            Object initialPayment = journal.getTag("payment");
            payment.beforeWorldMutation();
            require(
                journal.getTag("payment") == initialPayment,
                "unchanged payment stage reuses its existing NBT tree");
            Path file = root.resolve("gtmb-construction-recovery")
                .resolve(f.player.getUniqueID() + ".nbt");
            int[] removed = { 0 };
            IAEItemStack request = (IAEItemStack) java.lang.reflect.Proxy.newProxyInstance(
                IAEItemStack.class.getClassLoader(),
                new Class<?>[] { IAEItemStack.class },
                (proxy, method, arguments) -> {
                    if ("getStackSize".equals(method.getName())) return 7L;
                    if ("writeToNBT".equals(method.getName())) {
                        NBTTagCompound encoded = (NBTTagCompound) arguments[0];
                        new ItemStack(Items.apple, 1).writeToNBT(encoded);
                        encoded.setLong("Cnt", 7);
                        return null;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
            failure(() -> payment.extract("item", request, () -> {
                try {
                    NBTTagCompound disk = HologramSnapshotCodec.decode(Files.readAllBytes(file));
                    require(
                        disk.getCompoundTag("operation")
                            .getLong("requested") == 7,
                        "write-ahead operation reaches disk before native effect");
                } catch (Exception error) {
                    throw new AssertionError(error);
                }
                removed[0] += 3;
                throw new IllegalStateException("provider removed three then threw");
            }));
            require(removed[0] == 3 && payment.uncertain(), "unknown native result remains unresolved");
            failure(payment::rollbackExternal);
            HologramSession session = session(f);
            HologramConstructionJournal
                .suspend(session, payment, new IllegalStateException("injected extraction failure"));
            require(session.job == 4 && session.stopTick, "unknown result stops this batch");
            verifyPublicationCache(f, root, file, journal);
            HologramConstructionJournal.owner(f.player)
                .removeTag(HologramConstructionJournal.KEY);
            HologramConstructionJournal.reload(f.player);
            NBTTagCompound reloaded = HologramConstructionJournal.owner(f.player)
                .getCompoundTag(HologramConstructionJournal.KEY);
            require(
                reloaded.getCompoundTag("operation")
                    .getLong("requested") == 7,
                "durable file restores newer evidence over stale player data");
            try {
                HologramConstructionJobs.start(java.util.UUID.randomUUID(), 0, new HologramConstructionJobs.Source() {

                    public HologramSession session() {
                        return session;
                    }

                    public HologramStockNativeWire.Operation operation() {
                        return HologramStockNativeWire.Operation.BUILD;
                    }

                    public boolean current() {
                        throw new AssertionError("recovery must block before source admission");
                    }

                    public boolean prepare(long deadline) {
                        throw new AssertionError("unresolved recovery reached preparation");
                    }

                    public HologramConstructionJobs.Target next(long deadline) {
                        throw new AssertionError("unresolved recovery reached world work");
                    }

                    public boolean exhausted() {
                        return true;
                    }

                    public long total() {
                        return 0;
                    }

                    public void finished(HologramConstructionJobs.Job job) {
                        throw new AssertionError("unresolved recovery admitted a job");
                    }
                });
                throw new AssertionError("unresolved recovery admitted construction");
            } catch (java.io.IOException blocked) {
                require(
                    blocked.getMessage()
                        .contains("待核定"),
                    "persisted recovery blocks the real common admission before world/payment");
            }
            failure(() -> HologramConstructionJournal.resolve(f.player, reloaded.getString("id"), "rollback"));
            failure(() -> HologramMaterials.Transaction.adjudicateExtraction(reloaded, 8));
            HologramMaterials.Transaction.adjudicateExtraction(reloaded, 3);
            HologramConstructionJournal.persist(f.player, reloaded);
            require(
                reloaded.getCompoundTag("payment")
                    .getTagList("items", 10)
                    .tagCount() == 1,
                "only adjudicated actual extraction enters sole payment ledger");
            failure(() -> HologramMaterials.Transaction.adjudicateExtraction(reloaded, 3));
            failure(() -> HologramConstructionJournal.resolve(f.player, "wrong-receipt", "accept"));
            HologramConstructionJournal.resolve(f.player, reloaded.getString("id"), "accept");
            HologramConstructionJournal.reload(f.player);
            require(
                !HologramConstructionJournal.pending(f.player),
                "durable settlement tombstone prevents stale NBT resurrection");

            NBTTagCompound second = HologramConstructionJournal
                .begin(f.player, 1, 64, 1, Blocks.stone, 2, null, original);
            HologramMaterials.Transaction secondPayment = f.context.begin()
                .journal(second);
            // The deleted restoreCell lambda seam only tested a legacy wrapper. Exercise the retained production
            // suspend/resolve contract directly; native writer restoration failures belong to writer tests.
            HologramConstructionJournal
                .suspend(session, secondPayment, new IllegalStateException("injected explicit recovery suspension"));
            require(
                session.job == 4 && second.hasKey("beforeInventory", 9) && second.hasKey("payment", 10),
                "production suspension preserves legacy world/payment evidence and stops the session");
            HologramConstructionJournal.resolve(f.player, second.getString("id"), "accept");

            // A directory at the destination makes strict publication fail before calling the native provider.
            Files.delete(file);
            Files.createDirectory(file);
            int[] called = { 0 };
            failure(() -> {
                NBTTagCompound blocked = HologramConstructionJournal
                    .begin(f.player, 1, 64, 1, Blocks.stone, 0, null, original);
                f.context.begin()
                    .journal(blocked)
                    .extract("item", request, () -> {
                        called[0]++;
                        return null;
                    });
            });
            require(called[0] == 0, "journal write failure prevents external mutation");
        } catch (Exception error) {
            throw new AssertionError("Durable construction journal", error);
        } finally {
            if (previous == null) HologramConstructionJournal.STORAGE_ROOT.remove();
            else HologramConstructionJournal.STORAGE_ROOT.set(previous);
        }
    }

    private static void prepaidStoreCoverage(Path root) throws Exception {
        var fixture = new HologramRecoveryDeliveryRegression.Fixture();
        var player = fixture.player;
        UUID request = UUID.randomUUID();
        var journal = HologramPrepaidJournal.open(player, request);
        var stale = HologramPrepaidJournal.load(player);
        require(
            stale.request()
                .equals(request) && HologramPrepaidJournal.pending(player),
            "open writes unpaid receipt");
        failure(() -> HologramPrepaidJournal.open(player, UUID.randomUUID()));

        var balance = new NBTTagList();
        var entry = new NBTTagCompound();
        entry.setTag(
            "stack",
            fixture.stack(1)
                .writeToNBT(new NBTTagCompound()));
        entry.setLong("amount", (long) Integer.MAX_VALUE + 10L);
        balance.appendTag(entry);
        journal.receipt()
            .setTag("balance", balance);
        journal.receipt()
            .setTag("cellPending", new NBTTagCompound());
        journal.persist();
        failure(stale::persist);
        failure(journal::settle);

        int originalDimension = player.dimension;
        player.dimension = originalDimension + 1;
        var recovered = HologramPrepaidJournal.load(player);
        require(
            recovered.receipt()
                .getInteger("dimension") == originalDimension,
            "another dimension in the same save loads the original receipt identity");
        require(
            recovered.receipt()
                .getTagList("balance", 10)
                .getCompoundTagAt(0)
                .equals(entry)
                && recovered.receipt()
                    .hasKey("cellPending", 10),
            "reload preserves long quantity, exact NBT and pending evidence");

        Path otherSave = Files.createTempDirectory(root, "prepaid-other-save-");
        HologramConstructionJournal.STORAGE_ROOT.set(otherSave);
        try {
            require(
                HologramPrepaidJournal.load(player) == null && !HologramPrepaidJournal.pending(player),
                "a different save cannot load this owner's prepaid receipt");
        } finally {
            HologramConstructionJournal.STORAGE_ROOT.set(root);
            player.dimension = originalDimension;
        }

        recovered.receipt()
            .removeTag("cellPending");
        failure(recovered::settle);
        recovered.receipt()
            .setTag("balance", new NBTTagList());
        recovered.receipt()
            .setTag("refundPending", new NBTTagCompound());
        recovered.persist();
        failure(HologramPrepaidJournal.load(player)::settle);
        recovered.receipt()
            .removeTag("refundPending");
        recovered.receipt()
            .setLong("spent", (long) Integer.MAX_VALUE + 5L);
        recovered.settle();
        recovered.settle();
        var settled = HologramPrepaidJournal.load(player);
        require(
            settled.settled() && !HologramPrepaidJournal.pending(player)
                && settled.receipt()
                    .getLong("spent") == (long) Integer.MAX_VALUE + 5L,
            "settled receipt keeps long spent count");
        failure(() -> HologramPrepaidJournal.open(player, request));
        var next = HologramPrepaidJournal.open(player, UUID.randomUUID());
        failure(journal::persist);
        next.settle();
    }

    private static void retiredAdmission(Path root) throws Exception {
        var f = new HologramRecoveryDeliveryRegression.Fixture();
        f.world.provider.dimensionId = 180;
        var owner = HologramConstructionJournal.owner(f.player);
        var old = HologramConstructionJournal.beginAction(f.player, 4, 64, 9, Blocks.air, 0, null, 0);
        var operation = new NBTTagCompound();
        operation.setString("kind", "container");
        operation.setLong("requested", 1);
        HologramConstructionJournal.publishContainerOperation(f.player, old, operation);
        Path file = root.resolve("gtmb-construction-recovery")
            .resolve(f.player.getUniqueID() + ".nbt");
        byte[] original = Files.readAllBytes(file);
        // Reproduce a failed second scoped publication without changing the original disk evidence.
        old.setString("phase", "suspended");
        old.setString("scopeUncertainReason", "container callback returned no result");
        old.setBoolean("scopePublicationFailed", true);
        old.setLong("revision", old.getLong("revision") + 3);
        NBTTagCompound stalePlayer = (NBTTagCompound) old.copy();
        Path witness = file.resolveSibling(file.getFileName() + "." + old.getString("id") + ".retired.nbt");

        expectPreparedRefusal(f, false, "上下文已变化");
        require(!Files.exists(witness), "invalid prepared request cannot retire an old journal");

        f.world.provider.dimensionId = 0;
        Path unrelated = Files.createTempDirectory(root, "other-save-");
        HologramConstructionJournal.STORAGE_ROOT.set(unrelated);
        try {
            HologramConstructionJournal.reload(f.player);
            expectPreparedRefusal(f, true, "当前存档");
            require(
                !Files.exists(unrelated.resolve("gtmb-construction-recovery")),
                "wrong save cannot create evidence");
        } finally {
            HologramConstructionJournal.STORAGE_ROOT.set(root);
            HologramConstructionJournal.reload(f.player);
        }
        f.context.recoverWorldAtPlayer(Collections.singletonList(f.stack(3)), 0);
        expectPreparedRefusal(f, true, "旧施工凭据已关闭，仍有待交付");
        require(
            Files.isRegularFile(witness) && !HologramConstructionJournal.pending(f.player) && f.pending() == 3,
            "retiring the old journal unblocks independent delivery without consuming it or starting construction");
        expectPreparedRefusal(f, true, "存在待交付");
        f.context.flushRecovery();
        require(f.pending() == 0, "fixture delivery has completed independently");

        int worldWrites = f.world.drops.size();
        var inventory = HologramMaterialAccess.copyInventory(f.player);
        var job = HologramConstructionJobs.startPrepared(java.util.UUID.randomUUID(), 0, preparedSource(f, true));
        require(!HologramConstructionJournal.pending(f.player), "once delivery completes, construction may start");
        require(HologramConstructionJobs.cancel(f.player, job.request), "fixture releases the accepted job");
        require(f.world.drops.size() == worldWrites && f.pending() == 0, "retirement emits no drops or refund");
        for (int slot = 0; slot < inventory.length; slot++) require(
            ItemStack.areItemStacksEqual(inventory[slot], f.player.inventory.mainInventory[slot]),
            "retirement leaves the material inventory unchanged");

        var storedHistory = HologramSnapshotCodec
            .decode(Files.readAllBytes(witness.resolveSibling(witness.getFileName() + ".stored")));
        var playerHistory = HologramSnapshotCodec
            .decode(Files.readAllBytes(witness.resolveSibling(witness.getFileName() + ".player")));
        require(
            storedHistory.equals(HologramSnapshotCodec.decode(original)) && playerHistory.equals(stalePlayer),
            "the two verified versions survive retirement with no invented result");
        var next = HologramConstructionJournal.beginAction(f.player, 1, 64, 1, Blocks.air, 0, null, 0);
        HologramConstructionJournal.publishContainerOperation(f.player, next, operation);
        owner.setTag(HologramConstructionJournal.KEY, stalePlayer.copy());
        HologramConstructionJournal.reload(f.player);
        require(
            HologramConstructionJournal.pending(f.player)
                && next.equals(owner.getCompoundTag(HologramConstructionJournal.KEY)),
            "an exact retired marker ignores stale player data without hiding the new active receipt");
        HologramConstructionJournal.clear(f.player);
        owner.setTag(HologramConstructionJournal.KEY, stalePlayer.copy());
        HologramConstructionJournal.reload(f.player);
        require(!HologramConstructionJournal.pending(f.player), "the retired receipt stays closed after slot reuse");
    }

    private static void legacySettledCompaction(Path root) throws Exception {
        var f = new HologramRecoveryDeliveryRegression.Fixture();
        var old = HologramConstructionJournal.beginAction(f.player, 1, 64, 1, Blocks.stone, 0, new NBTTagCompound(), 0);
        old.setString("phase", "settled");
        old.setString("scopeUncertainReason", "old finished recovery");
        HologramConstructionJournal.persist(f.player, old);
        Path file = root.resolve("gtmb-construction-recovery")
            .resolve(f.player.getUniqueID() + ".nbt");
        HologramConstructionJournal.compactSettled(f.player);
        byte[] legacy = Files.readAllBytes(file);
        var compact = HologramSnapshotCodec.decode(legacy);
        require(
            "settled".equals(compact.getString("phase")) && compact.getString("id")
                .equals(old.getString("id"))
                && compact.getLong("revision") == old.getLong("revision")
                && compact.hasKey("scopeUncertainReason", 8)
                && !compact.hasKey("tile")
                && !compact.hasKey("localSlots"),
            "legacy terminal compaction preserves its revision and guard");

        var future = (NBTTagCompound) compact.copy();
        future.setInteger("version", 99);
        var mistyped = (NBTTagCompound) compact.copy();
        mistyped.setLong("version", (1L << 32) + 1); // getInteger alone narrows this to version 1.
        var intRevision = (NBTTagCompound) compact.copy();
        intRevision.setInteger("revision", 1);
        var intDurable = (NBTTagCompound) compact.copy();
        intDurable.setInteger("durable", 1);
        for (var invalid : new NBTTagCompound[] { future, mistyped, intRevision, intDurable }) {
            HologramConstructionJournal.reload(f.player);
            var next = HologramConstructionJournal.beginAction(f.player, 2, 64, 1, Blocks.air, 0, null, 0);

            // The slot changed between admission and the first publication.
            byte[] unknown = HologramSnapshotCodec.compress(invalid);
            Files.write(file, unknown);
            failure(() -> HologramConstructionJournal.persist(f.player, next));
            require(!next.getBoolean("durable") && next.getLong("revision") == 0, "refused write stays unpublished");

            HologramConstructionJournal.compactSettled(f.player);
            HologramConstructionJournal.reload(f.player);
            require(HologramConstructionJournal.pending(f.player), "unknown settled receipt blocks admission");
            failure(() -> HologramConstructionJournal.beginAction(f.player, 2, 64, 1, Blocks.air, 0, null, 0));
            require(java.util.Arrays.equals(unknown, Files.readAllBytes(file)), "unknown receipt bytes preserved");
            Files.write(file, legacy);
        }
        HologramConstructionJournal.reload(f.player);
        var retry = HologramConstructionJournal.beginAction(f.player, 2, 64, 1, Blocks.air, 0, null, 0);
        HologramConstructionJournal.persist(f.player, retry);
        require(retry.getLong("revision") == 1, "known settled receipt allows a different construction");
        HologramConstructionJournal.clear(f.player);
    }

    private static void expectPreparedRefusal(HologramRecoveryDeliveryRegression.Fixture f, boolean valid,
        String reason) throws Exception {
        try {
            HologramConstructionJobs.startPrepared(java.util.UUID.randomUUID(), 0, preparedSource(f, valid));
            throw new AssertionError("Expected construction admission refusal");
        } catch (java.io.IOException blocked) {
            require(
                blocked.getMessage()
                    .contains(reason),
                "unexpected admission refusal: " + blocked.getMessage());
        }
    }

    private static HologramConstructionJobs.Source preparedSource(HologramRecoveryDeliveryRegression.Fixture f,
        boolean valid) throws Exception {
        var seat = session(f);
        return new HologramConstructionJobs.Source() {

            public HologramSession session() {
                return seat;
            }

            public HologramStockNativeWire.Operation operation() {
                return HologramStockNativeWire.Operation.BUILD;
            }

            public boolean current() {
                return valid;
            }

            public boolean prepare(long deadline) {
                throw new AssertionError("test request must not reach world work");
            }

            public HologramConstructionJobs.Target next(long deadline) {
                throw new AssertionError("test request must not reach world work");
            }

            public boolean exhausted() {
                return true;
            }

            public long total() {
                return 0;
            }

            public void finished(HologramConstructionJobs.Job job) {}
        };
    }

    private static void nonDurableCleanup(HologramRecoveryDeliveryRegression.Fixture f) {
        NBTTagCompound journal = new NBTTagCompound() {

            @Override
            public net.minecraft.nbt.NBTBase copy() {
                throw new AssertionError("Undurable cleanup copied the complete journal");
            }
        };
        journal.setString("phase", "reserved");
        HologramConstructionJournal.owner(f.player)
            .setTag(HologramConstructionJournal.KEY, journal);
        HologramConstructionJournal.clear(f.player);
        require(
            !HologramConstructionJournal.owner(f.player)
                .hasKey(HologramConstructionJournal.KEY) && "reserved".equals(journal.getString("phase")),
            "undurable settlement removes the receipt without copying or mutating its full tree");
    }

    private static void sparseLocalCoverage() throws Exception {
        var f = new HologramRecoveryDeliveryRegression.Fixture();
        var settings = new HologramMaterials.Settings();
        settings.me = settings.containers = false;
        var context = new HologramMaterials.Context(f.player, settings, java.util.Collections.emptyList());
        // A prepaid/simple cell has no external extraction. Sparse local ownership and durable defaults must survive.
        var empty = HologramConstructionJournal.beginAction(f.player, 1, 64, 1, Blocks.air, 0, null, 0);
        var simple = context.begin();
        simple.scopedJournal(empty);
        simple.beforeScopedWorldMutation();
        simple.snapshot();
        var ledger = empty.getCompoundTag("payment");
        require(
            empty.hasKey("localSlots", 9) && empty.getTagList("localSlots", 10)
                .tagCount() == 0
                && java.util.Arrays.equals(ledger.getIntArray("supplies"), new int[2])
                && !ledger.hasKey("items")
                && !ledger.hasKey("fluids")
                && !ledger.hasKey("containerItems"),
            "empty sparse payment keeps resume defaults");
        require(simple.localInventoryCurrent(), "ordinary cell still owns the inventory array");
        simple.commit();
        require(
            !HologramConstructionJournal.pending(f.player) && empty.getBoolean("commitStarted")
                && empty.getTag("commitPayment") == ledger,
            "ordinary commit consumes one exact payment");
        f.player.inventory.mainInventory[1] = new ItemStack(Items.apple, 5);
        ItemStack unrelated = f.player.inventory.mainInventory[5];
        var journal = HologramConstructionJournal.beginAction(f.player, 1, 64, 1, Blocks.air, 0, null, 0);
        var payment = context.begin()
            .journal(journal)
            .trackLocalInventory();
        require(
            payment.takeAll(new ItemStack(Items.apple, 2), false),
            "native local extraction pays the requested amount");
        payment.snapshot();
        require(
            !journal.hasKey("beforeInventory") && !journal.hasKey("heldInventory")
                && journal.getTagList("localSlots", 10)
                    .tagCount() == 1,
            "modern payment stores only the one used slot, without whole-inventory evidence");
        f.player.inventory.mainInventory[6] = new ItemStack(Items.feather, 17);
        require(payment.localInventoryCurrent(), "unrelated inventory edits do not invalidate the action");
        var resumed = HologramMaterials.Transaction.resume(f.player, journal);
        require(
            resumed.localInventoryCurrent() && resumed.rollbackAction(),
            "persisted sparse receipt refunds native deductions");
        require(
            f.player.inventory.mainInventory[1].stackSize == 5 && f.player.inventory.mainInventory[5] == unrelated
                && f.player.inventory.mainInventory[6].stackSize == 17,
            "rollback restores only its owned material slot and preserves unrelated edits");
        require(
            !HologramConstructionJournal.pending(f.player),
            "confirmed world/payment rollback retires its action and permits the next cell");

        journal = HologramConstructionJournal.beginAction(f.player, 1, 64, 1, Blocks.air, 0, null, 0);
        payment = context.begin()
            .journal(journal)
            .trackLocalInventory();
        require(payment.takeOne(new ItemStack(Items.apple), false), "second action pays one native item");
        ItemStack replacement = new ItemStack(Items.apple, 4);
        f.player.inventory.mainInventory[1] = replacement;
        require(!payment.localInventoryCurrent(), "even an equal replacement loses live slot ownership");
        failure(payment::rollbackAction);
        require(
            f.player.inventory.mainInventory[1] == replacement && replacement.stackSize == 4
                && HologramConstructionJournal.owner(f.player)
                    .getTag(HologramConstructionJournal.KEY) == journal,
            "a later replacement is never overwritten or refunded twice, and its unresolved action stays attached");
        HologramConstructionJournal.clear(f.player);
    }

    private static void nativeProviderCoverage() throws Exception {
        // This contract intentionally exercises native registries, unlike the injected extractor fixtures.
        // AE's real registry constructor requires its real config even when no network source is selected.
        HologramNativeSavedWorldRegression.withOfflineRegistries(() -> {
            try {
                nativeProviderCoverageInitialized();
                manualRollback();
                unreadableDelivery(false);
                unreadableDelivery(true);
            } catch (Exception failure) {
                throw new AssertionError("Native provider fixture", failure);
            }
        });
    }

    private static void unreadableDelivery(boolean explicitRetry) throws Exception {
        long previousTick = HologramWorkBudget.serverTickSerial();
        Field field = TestSupport.field(sun.misc.Unsafe.class, "theUnsafe");
        try (var f = new HologramNativeSavedWorldRegression.Fixture((sun.misc.Unsafe) field.get(null), 5)) {
            var player = f.player;
            TestSupport
                .set(net.minecraft.world.World.class, f.world, "playerEntities", Collections.singletonList(player));
            f.login();
            var journal = HologramConstructionJournal.beginAction(player, 1, 64, 1, Blocks.air, 0, null, 0);
            HologramConstructionJournal.persist(player, journal);
            HologramConstructionJournal.clear(player);
            Path file = HologramConstructionJournal.STORAGE_ROOT.get()
                .resolve("gtmb-construction-recovery")
                .resolve(player.getUniqueID() + ".nbt");
            byte[] settled = Files.readAllBytes(file);
            Files.write(file, new byte[] { 1, 2, 3 });
            HologramConstructionJournal.reload(player);
            HologramDemolition.recoveryContext(player, 0, 0)
                .recoverWorldAtPlayer(Collections.singletonList(new ItemStack(Blocks.stone, 2)), 0);
            HologramDemolition.resumeRecovery(player);
            var owner = HologramConstructionJournal.owner(player);
            int failures = 0;
            for (int tick = 0; tick < 200; tick++) {
                if (tick == 10) {
                    require(failures == 1 && f.stock() == 5, "bad receipt must not be reread on every tick");
                    if (explicitRetry) {
                        Files.delete(file);
                        require(HologramConstructionJournal.pending(player), "missing replacement is not clearance");
                    }
                    Files.write(file, settled);
                    if (explicitRetry)
                        require(!HologramConstructionJournal.pending(player), "explicit retry reads now");
                }
                var before = owner.getTag(HologramConstructionJournal.KEY);
                HologramWorkBudget.startServerTick();
                try {
                    HologramDemolition.tick();
                } finally {
                    HologramWorkBudget.endServerTick();
                }
                // A failed read installs a fresh blocker. Count replacements without production instrumentation.
                if (before != owner.getTag(HologramConstructionJournal.KEY)
                    && owner.hasKey(HologramConstructionJournal.KEY)) failures++;
                if (explicitRetry && tick == 15) require(f.stock() == 7, "manual confirmation bypasses backoff");
            }
            require(f.stock() == 7 && !HologramMaterials.Context.pendingWorldRecovery(player), "repair delivers once");
        } finally {
            // A nonzero tick enables per-tick controller caching in otherwise unticked fixtures.
            TestSupport.set(HologramWorkBudget.class, null, "serverTickSerial", previousTick);
        }
    }

    private static void manualRollback() throws Exception {
        Field field = TestSupport.field(sun.misc.Unsafe.class, "theUnsafe");
        try (var f = new HologramNativeSavedWorldRegression.Fixture((sun.misc.Unsafe) field.get(null), 5)) {
            f.login();
            f.world.armWithTiles();
            var player = f.player;
            String id = interruptedPayment(f);
            Path file = HologramConstructionJournal.STORAGE_ROOT.get()
                .resolve("gtmb-construction-recovery")
                .resolve(player.getUniqueID() + ".nbt");
            byte[] original = Files.readAllBytes(file);
            var changed = HologramSnapshotCodec.decode(original);
            changed.setLong("revision", changed.getLong("revision") + 1);
            Files.write(file, HologramSnapshotCodec.compress(changed));
            failure(() -> HologramConstructionJournal.resolve(player, id, "rollback"));
            require(
                f.stock() == 4 && f.world.writes()
                    .isEmpty(),
                "newer disk evidence blocks all rollback effects");
            changed.setLong("revision", changed.getLong("revision") - 1);
            changed.setBoolean("settlementStarted", true);
            Files.write(file, HologramSnapshotCodec.compress(changed));
            failure(() -> HologramConstructionJournal.resolve(player, id, "rollback"));
            Files.delete(file);
            Files.createDirectory(file);
            failure(() -> HologramConstructionJournal.resolve(player, id, "rollback"));
            require(
                f.stock() == 4 && f.world.writes()
                    .isEmpty(),
                "conflicting or unavailable storage blocks all rollback effects");
            Files.delete(file);
            Files.write(file, original);
            HologramConstructionJournal.reload(player);

            f.world.setBlock(1, 64, 1, Blocks.chest, 2, 3);
            var chest = (net.minecraft.tileentity.TileEntityChest) f.world.getTileEntity(1, 64, 1);
            var stack = new ItemStack(Items.apple, 3);
            chest.setInventorySlotContents(0, stack);
            failure(() -> HologramConstructionJournal.resolve(player, id, "rollback"));
            require(java.util.Arrays.equals(original, Files.readAllBytes(file)), "replacement keeps disk evidence");
            HologramConstructionJournal.resolve(player, id, "accept");
            require(f.stock() == 4 && f.world.getTileEntity(1, 64, 1) == chest, "accept keeps deductions and chest");

            String next = interruptedPayment(f);
            stack.stackSize++;
            failure(() -> HologramConstructionJournal.resolve(player, next, "rollback"));
            require(f.stock() == 3 && chest.getStackInSlot(0).stackSize == 4, "changed chest blocks refund");
            stack.stackSize--;
            HologramConstructionJournal.resolve(player, next, "rollback");
            HologramConstructionJournal.reload(player);
            failure(() -> HologramConstructionJournal.resolve(player, next, "rollback"));
            require(
                f.stock() == 4 && f.world.getTileEntity(1, 64, 1) == chest
                    && f.world.writes()
                        .size() == 1,
                "matching original permits one refund without recreating the tile");

            var legacy = HologramConstructionJournal
                .begin(player, 2, 64, 1, Blocks.air, 0, null, HologramMaterialAccess.copyInventory(player, 0), 0);
            String legacyId = legacy.getString("id");
            var payment = new HologramMaterials.Context(player, HologramMaterials.read(player.getHeldItem()), 0).begin()
                .journal(legacy);
            require(payment.takeOne(new ItemStack(Blocks.stone), false), "legacy payment");
            payment.requested("item", nativeItemReceipt(1));
            HologramMaterials.Transaction.adjudicateExtraction(legacy, 0);
            HologramConstructionJournal.persist(player, legacy);
            HologramConstructionJournal.reload(player);
            player.inventory.mainInventory[1].stackSize--;
            failure(() -> HologramConstructionJournal.resolve(player, legacyId, "rollback"));
            player.inventory.mainInventory[1].stackSize++;
            HologramConstructionJournal.resolve(player, legacyId, "rollback");
            HologramConstructionJournal.reload(player);
            failure(() -> HologramConstructionJournal.resolve(player, legacyId, "rollback"));
            require(
                f.stock() == 4 && f.world.writes()
                    .size() == 1,
                "adjudicated legacy payment refunds once");
        }
    }

    private static String interruptedPayment(HologramNativeSavedWorldRegression.Fixture f) throws Exception {
        var player = f.player;
        var tile = f.world.getTileEntity(1, 64, 1);
        var journal = HologramConstructionJournal.beginAction(
            player,
            1,
            64,
            1,
            f.world.getBlock(1, 64, 1),
            f.world.getBlockMetadata(1, 64, 1),
            tile == null ? null : HologramNativeCapture.capture(tile),
            0);
        var payment = new HologramMaterials.Context(player, HologramMaterials.read(player.getHeldItem()), 0).begin();
        payment.scopedJournal(journal);
        payment.requestedInventory(1);
        payment.acknowledged();
        require(payment.takeOne(new ItemStack(Blocks.stone), false), "known single material deduction");
        payment.beforeWorldMutation();
        HologramConstructionJournal.reload(player);
        return journal.getString("id");
    }

    private static void nativeProviderCoverageInitialized() throws Exception {
        var f = new HologramRecoveryDeliveryRegression.Fixture();
        var first = new net.minecraft.inventory.InventoryBasic("first", false, 3);
        var second = new net.minecraft.inventory.InventoryBasic("second", false, 2);
        first.setInventorySlotContents(0, new ItemStack(Items.apple, 3));
        second.setInventorySlotContents(0, new ItemStack(Items.apple, 7));
        // A provider alias of the active tool must never expose its contents as a material source.
        first.setInventorySlotContents(1, f.player.inventory.mainInventory[0]);
        ItemStack bag = new ItemStack(Items.writable_book);
        bag.setTagCompound(new NBTTagCompound());
        bag.getTagCompound()
            .setInteger("gtmbProviderFixture", 4);
        second.setInventorySlotContents(1, bag);
        int[] dirty = new int[2];
        boolean[] enabled = { true };
        boolean[] throwAfterExtracting = { false }, durableBeforeExtraction = { false };
        String prefix = "gtmb-contract-" + f.player.getUniqueID();
        for (int i = 0; i < 2; i++) {
            final int index = i;
            com.gtnewhorizon.structurelib.util.InventoryUtility.registerInventoryProvider(
                prefix + i,
                new com.gtnewhorizon.structurelib.util.InventoryUtility.InventoryProvider<com.gtnewhorizon.structurelib.util.InventoryIterable<net.minecraft.inventory.InventoryBasic>>() {

                    public com.gtnewhorizon.structurelib.util.InventoryIterable<net.minecraft.inventory.InventoryBasic> getInventory(
                        net.minecraft.entity.player.EntityPlayerMP player) {
                        return player == f.player && (index != 0 || enabled[0])
                            ? new com.gtnewhorizon.structurelib.util.InventoryIterable<>(index == 0 ? first : second)
                            : null;
                    }

                    public void markDirty(
                        com.gtnewhorizon.structurelib.util.InventoryIterable<net.minecraft.inventory.InventoryBasic> inv) {
                        dirty[index]++;
                        inv.getInventory()
                            .markDirty();
                    }
                });
        }
        com.gtnewhorizon.structurelib.util.InventoryUtility.registerStackExtractor(
            prefix,
            new com.gtnewhorizon.structurelib.util.InventoryUtility.ItemStackExtractor() {

                public boolean isAPIImplemented(APIType type) {
                    return type == APIType.MAIN || type == APIType.IS_VALID_SOURCE;
                }

                public boolean isValidSource(ItemStack stack, net.minecraft.entity.player.EntityPlayerMP player) {
                    return stack.hasTagCompound() && stack.getTagCompound()
                        .hasKey("gtmbProviderFixture");
                }

                public int takeFromStack(java.util.function.Predicate<ItemStack> predicate, boolean simulate, int count,
                    com.gtnewhorizon.structurelib.util.InventoryUtility.ItemStackCounter counter, ItemStack source,
                    ItemStack filter, net.minecraft.entity.player.EntityPlayerMP player) {
                    require(
                        source == bag && player == f.player,
                        "native extractors receive the actual provider source and authenticated player even in simulation");
                    ItemStack stone = new ItemStack(Blocks.stone);
                    if (!predicate.test(stone)) return 0;
                    int taken = Math.min(
                        count,
                        source.getTagCompound()
                            .getInteger("gtmbProviderFixture"));
                    if (!simulate && throwAfterExtracting[0]) {
                        NBTTagCompound receipt = HologramConstructionJournal.owner(player)
                            .getCompoundTag(HologramConstructionJournal.KEY);
                        durableBeforeExtraction[0] = receipt.getBoolean("durable") && "container".equals(
                            receipt.getCompoundTag("operation")
                                .getString("kind"));
                        taken = Math.min(1, taken);
                    }
                    if (!simulate) source.getTagCompound()
                        .setInteger(
                            "gtmbProviderFixture",
                            source.getTagCompound()
                                .getInteger("gtmbProviderFixture") - taken);
                    counter.add(stone, taken);
                    if (!simulate && throwAfterExtracting[0])
                        throw new IllegalStateException("native container removed a partial stack then threw");
                    return taken;
                }
            });
        var registry = com.gtnewhorizon.structurelib.SortedRegistry.getRegistry("inventoryProviders");
        registry.registerOrdering(
            f.player,
            java.util.Arrays.asList(prefix + 1, prefix + 0),
            java.util.Arrays.asList("5000-main-inventory", "7000-ender-inventory"));
        var settings = new HologramMaterials.Settings();
        settings.main = settings.me = false;
        var context = new HologramMaterials.Context(f.player, settings, 0);
        ItemStack apple = new ItemStack(Items.apple);
        require(
            context.count(apple, 20) == 10 && dirty[0] == 0 && dirty[1] == 0,
            "native provider simulation includes equipped-like inventories without saving or extracting");
        require(
            context.count(new ItemStack(Items.feather), 20) == 0,
            "an equipped alias cannot consume the protected tool slot");
        enabled[0] = false;
        require(
            context.count(apple, 20) == 7,
            "native provider conditions are re-evaluated instead of caching Ender-like permission");
        enabled[0] = true;
        var payment = context.begin();
        require(
            payment.takeAll(new ItemStack(Items.apple, 4), false) && first.getStackInSlot(0).stackSize == 3
                && second.getStackInSlot(0).stackSize == 3
                && dirty[1] == 1
                && dirty[0] == 0,
            "actual direct extraction follows player provider ordering and invokes native persistence");
        require(
            context.count(new ItemStack(Blocks.stone), 20) == 4,
            "native extractors inspect carried containers outside the main inventory");
        require(
            payment.takeAll(new ItemStack(Blocks.stone, 2), false) && bag.getTagCompound()
                .getInteger("gtmbProviderFixture") == 2 && dirty[1] == 2,
            "container extraction saves its native equipped provider");
        payment.rollbackExternal();
        require(
            f.pending() == 6 && second.getStackInSlot(0).stackSize == 3
                && bag.getTagCompound()
                    .getInteger("gtmbProviderFixture") == 2,
            "rollback refunds actual external items without restoring external sources and duplicating them");
        NBTTagCompound journal = HologramConstructionJournal
            .begin(f.player, 1, 64, 1, Blocks.air, 0, null, HologramMaterialAccess.copyInventory(f.player, 0), 0);
        HologramMaterials.Transaction unresolved = context.begin()
            .journal(journal);
        throwAfterExtracting[0] = true;
        failure(() -> unresolved.takeAll(new ItemStack(Blocks.stone, 2), false));
        unresolved.snapshotPayment();
        require(
            journal.getCompoundTag("payment")
                .getTagList("containerItems", 10)
                .tagCount() == 1,
            "partial counter report remains in the known ledger when the native adapter throws");
        Object unknown = journal.getTag("operation");
        failure(() -> unresolved.requestedContainer(new ItemStack(Blocks.stone), 1, bag));
        require(journal.getTag("operation") == unknown, "another request cannot replace unresolved native evidence");
        require(
            durableBeforeExtraction[0] && unresolved.uncertain()
                && bag.getTagCompound()
                    .getInteger("gtmbProviderFixture") == 1,
            "generic extractor has durable evidence before side effects and isolates partial unknown results");
        failure(unresolved::rollbackExternal);
        HologramConstructionJournal.resolve(f.player, journal.getString("id"), "accept");
        throwAfterExtracting[0] = false;
        interruptedRefund(f, context, second, apple);
        settings.containers = false;
        require(
            context.count(apple, 20) == 0 && context.count(new ItemStack(Blocks.stone), 20) == 0,
            "container mask disables direct and nested provider sources");
        settings.main = true;
        require(
            context.mainCount(new ItemStack(Items.stick), 20) == 0,
            "a disabled native main provider cannot be bypassed by the explicit main mask");
    }

    private static void interruptedRefund(HologramRecoveryDeliveryRegression.Fixture f,
        HologramMaterials.Context context, net.minecraft.inventory.InventoryBasic source, ItemStack apple)
        throws Exception {
        // Stop after a direct provider refund reached the queue, before the journal could be cleared.
        long pending = f.pending();
        var interrupted = HologramConstructionJournal.beginAction(f.player, 1, 64, 1, Blocks.air, 0, null, 0);
        var refund = context.begin();
        refund.scopedJournal(interrupted);
        require(refund.takeOne(apple, false) && source.getStackInSlot(0).stackSize == 2, "one external debit");
        refund.beforeWorldMutation();
        Path file = HologramConstructionJournal.STORAGE_ROOT.get()
            .resolve("gtmb-construction-recovery")
            .resolve(f.player.getUniqueID() + ".nbt");
        byte[] active = Files.readAllBytes(file);
        Files.delete(file);
        Files.createDirectory(file);
        failure(refund::rollbackAction);
        require(
            f.pending() == pending && interrupted.equals(HologramSnapshotCodec.decode(active)),
            "failed settlement publication leaves the debit and receipt intact");
        Files.delete(file);
        Files.write(file, active);
        refund.guard(() -> f.pending() == pending);
        failure(refund::rollbackAction);
        require(f.pending() == pending + 1, "first refund delivered before interruption");
        Field field = TestSupport.field(sun.misc.Unsafe.class, "theUnsafe");
        var world = HologramPlacementFixtureWorld.create((sun.misc.Unsafe) field.get(null));
        world.armWithTiles();
        f.player.worldObj = world;
        try {
            HologramConstructionJournal.reload(f.player);
            String id = interrupted.getString("id");
            var saved = HologramConstructionJournal.owner(f.player)
                .getCompoundTag(HologramConstructionJournal.KEY);
            require(
                saved.getBoolean("settlementStarted") && saved.getCompoundTag("settlementPayment")
                    .getTagList("containerItems", 10)
                    .tagCount() == 1,
                "the actual debit was frozen for settlement before the interruption");
            try {
                HologramConstructionJournal.resolve(f.player, id, "rollback");
                throw new AssertionError("the same external debit was refunded twice");
            } catch (IllegalStateException blocked) {
                require(
                    blocked.getMessage()
                        .contains("已开始退款"),
                    "rejected because settlement had started");
            }
            HologramConstructionJournal.resolve(f.player, id, "accept");
            require(f.pending() == pending + 1, "restart cannot refund the same external debit again");
        } finally {
            f.player.worldObj = f.world;
        }
    }

    private static void containerFenceCoverage(Path root) throws Exception {
        var f = new HologramRecoveryDeliveryRegression.Fixture();
        ItemStack bag = new ItemStack(Items.writable_book);
        f.player.inventory.mainInventory[1] = bag;
        var settings = new HologramMaterials.Settings();
        settings.main = settings.me = false;
        String[] behavior = { "capability" };
        int[] reads = { 0 }, writes = { 0 };
        var adapter = new com.gtnewhorizon.structurelib.util.InventoryUtility.ItemStackExtractor() {

            public boolean isAPIImplemented(APIType type) {
                if (type == APIType.MAIN && "capability".equals(behavior[0]))
                    throw new IllegalStateException("provider capability check failed");
                return type == APIType.IS_VALID_SOURCE || (type == APIType.MAIN && !"unsupported".equals(behavior[0]));
            }

            public boolean isValidSource(ItemStack source, net.minecraft.entity.player.EntityPlayerMP player) {
                return source == bag;
            }

            public int takeFromStack(java.util.function.Predicate<ItemStack> predicate, boolean simulate, int count,
                com.gtnewhorizon.structurelib.util.InventoryUtility.ItemStackCounter counter, ItemStack source,
                ItemStack filter, net.minecraft.entity.player.EntityPlayerMP player) {
                if (simulate) {
                    reads[0]++;
                    if ("simulation".equals(behavior[0])) throw new IllegalStateException("provider simulation failed");
                } else writes[0]++;
                return 0;
            }
        };
        var context = new HologramMaterials.Context(f.player, settings, java.util.Collections.singletonList(adapter));
        ItemStack stone = new ItemStack(Blocks.stone);
        Path file = root.resolve("gtmb-construction-recovery")
            .resolve(f.player.getUniqueID() + ".nbt");
        for (String mode : new String[] { "capability", "simulation", "unsupported", "empty-selection" }) {
            behavior[0] = mode;
            NBTTagCompound receipt = HologramConstructionJournal
                .beginAction(f.player, 1, 64, 1, Blocks.air, 0, null, 0);
            var payment = context.begin();
            payment.scopedJournal(receipt);
            payment.protectAssets(java.util.Collections.emptyMap(), java.util.Collections.emptyMap());
            if ("capability".equals(mode) || "simulation".equals(mode))
                failure(() -> payment.takeOneFuzzy(stone, false));
            else require(
                !payment.takeOneFuzzy(stone, false),
                "unsupported provider or empty choice supplies no material");
            require(
                !payment.uncertain() && !receipt.hasKey("operation") && !Files.exists(file),
                "provider reads before extraction never publish a debit receipt: " + mode);
            require(
                payment.rollbackAction() && !HologramConstructionJournal.pending(f.player),
                "nonmutating provider failure leaves no pending debit: " + mode);
        }
        require(reads[0] == 2 && writes[0] == 0, "guarded reads ran without calling the extractor mutator");

        behavior[0] = "publication";
        NBTTagCompound receipt = HologramConstructionJournal.beginAction(f.player, 1, 64, 1, Blocks.air, 0, null, 0);
        NBTTagCompound older = (NBTTagCompound) receipt.copy();
        older.setString(
            "id",
            java.util.UUID.randomUUID()
                .toString());
        older.setLong("revision", 19);
        older.setBoolean("durable", true);
        older.setString("phase", "suspended");
        byte[] original = HologramSnapshotCodec.compress(older);
        Files.createDirectories(file.getParent());
        Files.write(file, original);
        var payment = context.begin();
        payment.scopedJournal(receipt);
        failure(() -> payment.takeOne(stone, false));
        require(
            writes[0] == 0 && !payment.uncertain() && !receipt.hasKey("operation") && receipt.getLong("revision") == 0,
            "failed pre-provider publication leaves live debit evidence untouched");
        require(
            payment.rollbackAction() && HologramConstructionJournal.pending(f.player)
                && HologramConstructionJournal.owner(f.player)
                    .getCompoundTag(HologramConstructionJournal.KEY)
                    .equals(older)
                && java.util.Arrays.equals(original, Files.readAllBytes(file)),
            "rollback hands admission back to the unchanged older receipt");

        HologramConstructionJournal.resolve(f.player, older.getString("id"), "accept");
        receipt = HologramConstructionJournal.beginAction(f.player, 1, 64, 1, Blocks.air, 0, null, 0);
        String originalCause = "IllegalStateException: container adapter failed\n"
            + String.join("", java.util.Collections.nCopies(230, "x"));
        require(
            HologramConstructionJournal.retainScopedUncertainty(f.player, receipt, f.world, originalCause),
            "fixture writes a scoped receipt through the production durable publisher");
        byte[] scopedBytes = Files.readAllBytes(file);
        String status = HologramConstructionJournal.scopedStatus(f.player, receipt);
        require(
            status.contains("originalReceipt=VERIFIED") && status.contains("container adapter failed ")
                && !status.contains("\n")
                && status.endsWith("…"),
            "administrator status explains exact original receipt and bounded cause");
        f.world.provider.dimensionId++;
        require(
            HologramConstructionJournal.scopedStatus(f.player, receipt)
                .contains("originalReceipt=WRONG_DIMENSION"),
            "administrator status distinguishes the target actor's current dimension");
        f.world.provider.dimensionId--;
        NBTTagCompound mismatch = (NBTTagCompound) receipt.copy();
        mismatch.setString("scopeUncertainReason", "different data");
        Files.write(file, HologramSnapshotCodec.compress(mismatch));
        require(
            HologramConstructionJournal.scopedStatus(f.player, receipt)
                .contains("originalReceipt=MISMATCH"),
            "administrator status distinguishes same-identity content mismatch");
        Files.delete(file);
        require(
            HologramConstructionJournal.scopedStatus(f.player, receipt)
                .contains("originalReceipt=MISSING"),
            "administrator status distinguishes absent evidence");
        Files.write(file, scopedBytes);
        receipt.setBoolean("scopePublicationFailed", true);
        require(
            HologramConstructionJournal.scopedStatus(f.player, receipt)
                .contains("originalReceipt=PUBLICATION_FAILED"),
            "administrator status distinguishes failure to publish the original evidence");
        receipt.removeTag("scopePublicationFailed");
        HologramConstructionJournal.resolve(f.player, receipt.getString("id"), "accept");
    }

    private static void callbackBindingCoverage() throws Exception {
        var other = new HologramRecoveryDeliveryRegression.Fixture();
        for (boolean moveWorld : new boolean[] { true, false }) {
            var f = new HologramRecoveryDeliveryRegression.Fixture();
            var originalInventory = f.player.inventory;
            ItemStack first = new ItemStack(Items.writable_book), second = first.copy();
            for (ItemStack source : new ItemStack[] { first, second }) {
                source.setTagCompound(new NBTTagCompound());
                source.getTagCompound()
                    .setInteger("bindingFixture", 3);
            }
            originalInventory.mainInventory[1] = first;
            originalInventory.mainInventory[2] = second;
            int[] calls = { 0 };
            var adapter = new com.gtnewhorizon.structurelib.util.InventoryUtility.ItemStackExtractor() {

                public boolean isAPIImplemented(APIType type) {
                    return type == APIType.MAIN || type == APIType.IS_VALID_SOURCE;
                }

                public boolean isValidSource(ItemStack source, net.minecraft.entity.player.EntityPlayerMP player) {
                    return source.hasTagCompound() && source.getTagCompound()
                        .hasKey("bindingFixture");
                }

                public int takeFromStack(java.util.function.Predicate<ItemStack> predicate, boolean simulate, int count,
                    com.gtnewhorizon.structurelib.util.InventoryUtility.ItemStackCounter counter, ItemStack source,
                    ItemStack filter, net.minecraft.entity.player.EntityPlayerMP player) {
                    require(
                        (source == first || source == second) && player == f.player,
                        "native extractors receive the actual provider source and authenticated player even in simulation");
                    ItemStack stone = new ItemStack(Blocks.stone);
                    if (!predicate.test(stone)) return 0;
                    int taken = Math.min(
                        simulate ? count : 1,
                        source.getTagCompound()
                            .getInteger("bindingFixture"));
                    if (!simulate) {
                        calls[0]++;
                        source.getTagCompound()
                            .setInteger("bindingFixture", 3 - taken);
                    }
                    counter.add(stone, taken);
                    if (!simulate) {
                        if (moveWorld) player.worldObj = other.world;
                        else player.inventory = new net.minecraft.entity.player.InventoryPlayer(player);
                    }
                    return taken;
                }
            };
            var settings = new HologramMaterials.Settings();
            settings.main = settings.me = false;
            var context = new HologramMaterials.Context(
                f.player,
                settings,
                java.util.Collections.singletonList(adapter));
            NBTTagCompound journal = HologramConstructionJournal
                .begin(f.player, 1, 64, 1, Blocks.air, 0, null, HologramMaterialAccess.copyInventory(f.player, 0), 0);
            var payment = context.begin()
                .journal(journal);
            payment.guard(
                () -> f.player.worldObj == f.world && f.player.inventory == originalInventory
                    && HologramConstructionJournal.owner(f.player)
                        .getTag(HologramConstructionJournal.KEY) == journal);
            failure(() -> payment.takeAll(new ItemStack(Blocks.stone, 2), false));
            require(
                calls[0] == 1 && second.getTagCompound()
                    .getInteger("bindingFixture") == 3,
                "callback rebinding stops before another material source can debit");
            Object held = journal.getTag("heldInventory");
            f.player.inventory = null;
            payment.paymentChanged();
            payment.snapshotPayment();
            require(
                journal.getTag("heldInventory") == held && journal.getCompoundTag("payment")
                    .getTagList("containerItems", 10)
                    .tagCount() == 1
                    && journal.getCompoundTag("payment")
                        .getTagList("containerStates", 10)
                        .tagCount() == 1,
                "known partial receipt survives without reading replacement inventory");
            f.player.inventory = originalInventory;
            f.player.worldObj = f.world;
            HologramConstructionJournal.resolve(f.player, journal.getString("id"), "accept");
        }

        var f = new HologramRecoveryDeliveryRegression.Fixture();
        NBTTagCompound journal = HologramConstructionJournal
            .begin(f.player, 1, 64, 1, Blocks.air, 0, null, HologramMaterialAccess.copyInventory(f.player, 0), 0);
        var payment = f.context.begin()
            .journal(journal);
        payment.guard(() -> f.player.worldObj == f.world);
        IAEItemStack actual = nativeItemReceipt(3);
        IAEItemStack result = payment.extract("item", actual, () -> {
            f.player.worldObj = other.world;
            return actual;
        });
        failure(() -> payment.extractedItem(result));
        f.player.inventory = null;
        payment.paymentChanged();
        payment.snapshotPayment();
        require(
            !payment.uncertain() && journal.getCompoundTag("payment")
                .getTagList("items", 10)
                .getCompoundTagAt(0)
                .getLong("Cnt") == 3,
            "known ME result is retained before changed binding reaches fees or another source");
        f.player.worldObj = f.world;
        HologramConstructionJournal.resolve(f.player, journal.getString("id"), "accept");
    }

    private static IAEItemStack nativeItemReceipt(int amount) {
        final IAEItemStack[] reference = { null };
        reference[0] = (IAEItemStack) java.lang.reflect.Proxy.newProxyInstance(
            IAEItemStack.class.getClassLoader(),
            new Class<?>[] { IAEItemStack.class },
            (proxy, method, arguments) -> {
                if ("getStackSize".equals(method.getName())) return (long) amount;
                if ("copy".equals(method.getName())) return reference[0];
                if ("writeToNBT".equals(method.getName())) {
                    NBTTagCompound encoded = (NBTTagCompound) arguments[0];
                    new ItemStack(Items.apple).writeToNBT(encoded);
                    encoded.setLong("Cnt", amount);
                    return null;
                }
                throw new UnsupportedOperationException(method.getName());
            });
        return reference[0];
    }

    private static void verifyPublicationCache(HologramRecoveryDeliveryRegression.Fixture fixture, Path root, Path file,
        NBTTagCompound journal) throws Exception {
        long hits = HologramConstructionJournal.publicationCacheHits;
        HologramConstructionJournal.persist(fixture.player, journal);
        require(
            HologramConstructionJournal.publicationCacheHits == hits + 1,
            "identical disk bytes avoid old NBT decode");

        // An external writer can change content without changing the journal identity/revision. Such bytes
        // must use the original decoder and conflict checks, even when the destination path stays the same.
        NBTTagCompound changed = HologramSnapshotCodec.decode(Files.readAllBytes(file));
        changed.setString("failure", "external same-revision edit");
        Files.write(file, HologramSnapshotCodec.compress(changed));
        hits = HologramConstructionJournal.publicationCacheHits;
        HologramConstructionJournal.persist(fixture.player, journal);
        require(
            HologramConstructionJournal.publicationCacheHits == hits,
            "changed bytes require original NBT validation");

        byte[] accepted = Files.readAllBytes(file);
        long revision = journal.getLong("revision");
        changed = HologramSnapshotCodec.decode(accepted);
        changed.setLong("revision", revision + 1);
        byte[] conflict = HologramSnapshotCodec.compress(changed);
        Files.write(file, conflict);
        failure(() -> HologramConstructionJournal.persist(fixture.player, journal));
        require(journal.getLong("revision") == revision, "conflict cannot advance in-memory revision");
        require(java.util.Arrays.equals(conflict, Files.readAllBytes(file)), "conflict preserves external evidence");
        Files.write(file, accepted);
        HologramConstructionJournal.persist(fixture.player, journal);
        require(
            HologramConstructionJournal.publicationCacheHits == hits + 1,
            "failed publication retains last successful bytes");

        // The same actor and exact bytes in another save root must not inherit this root's cache hit.
        Path otherRoot = Files.createTempDirectory("gtmb-durable-cache-root-");
        Path otherFile = otherRoot.resolve("gtmb-construction-recovery")
            .resolve(file.getFileName());
        Files.createDirectories(otherFile.getParent());
        Files.write(otherFile, Files.readAllBytes(file));
        NBTTagCompound other = (NBTTagCompound) journal.copy();
        hits = HologramConstructionJournal.publicationCacheHits;
        try {
            HologramConstructionJournal.STORAGE_ROOT.set(otherRoot);
            HologramConstructionJournal.persist(fixture.player, other);
            require(
                HologramConstructionJournal.publicationCacheHits == hits,
                "publication cache is bound to exact save root");
        } finally {
            HologramConstructionJournal.STORAGE_ROOT.set(root);
        }
        HologramConstructionJournal.persist(fixture.player, journal);
        require(
            HologramConstructionJournal.publicationCacheHits == hits,
            "returning roots validates the original file again");
    }

    private static HologramSession session(HologramRecoveryDeliveryRegression.Fixture fixture) throws Exception {
        Field field = TestSupport.field(sun.misc.Unsafe.class, "theUnsafe");
        HologramSession session = (HologramSession) ((sun.misc.Unsafe) field.get(null))
            .allocateInstance(HologramSession.class);
        Field player = TestSupport.field(HologramSession.class, "player");
        player.set(session, fixture.player);
        session.job = 1;
        return session;
    }

    private static void failure(Runnable action) {
        try {
            action.run();
        } catch (IllegalStateException expected) {
            return;
        }
        throw new AssertionError("Expected fail-closed rejection");
    }

}
