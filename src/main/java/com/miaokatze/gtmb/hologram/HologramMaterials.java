// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.Predicate;

import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.inventory.IInventory;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.CompressedStreamTools;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;
import net.minecraft.world.storage.SaveHandler;
import net.minecraftforge.fluids.FluidStack;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import com.gtnewhorizon.structurelib.structure.IItemSource;
import com.gtnewhorizon.structurelib.util.InventoryUtility;
import com.gtnewhorizon.structurelib.util.InventoryUtility.ItemStackExtractor;
import com.gtnewhorizon.structurelib.util.InventoryUtility.ItemStackExtractor.APIType;
import com.gtnewhorizon.structurelib.util.ItemStackPredicate;
import com.miaokatze.gtmb.hologram.HologramMaterialSources.NativeInventory;

import appeng.api.AEApi;
import appeng.api.config.Actionable;
import appeng.api.config.FuzzyMode;
import appeng.api.config.PowerMultiplier;
import appeng.api.config.SecurityPermissions;
import appeng.api.features.IWirelessTermHandler;
import appeng.api.networking.IGrid;
import appeng.api.networking.IGridNode;
import appeng.api.networking.energy.IEnergySource;
import appeng.api.networking.security.BaseActionSource;
import appeng.api.networking.security.ISecurityGrid;
import appeng.api.networking.security.PlayerSource;
import appeng.api.storage.IMEInventory;
import appeng.api.storage.IMEMonitor;
import appeng.api.storage.data.IAEFluidStack;
import appeng.api.storage.data.IAEItemStack;
import appeng.api.storage.data.IAEStack;
import appeng.api.storage.data.IAEStackType;
import appeng.core.stats.Stats;
import appeng.helpers.WirelessTerminalGuiObject;
import appeng.util.Platform;
import appeng.util.item.AEFluidStack;
import appeng.util.item.AEItemStack;
import gregtech.common.blocks.ItemMachines;
import gregtech.common.misc.WirelessNetworkManager;

/** One batch's native container adapters and authenticated wireless terminal material source. */
public final class HologramMaterials {

    private static final String SETTINGS = "gtitHologramMaterials";
    private static final String RECOVERY = "gtmbHologramMaterialRecovery";
    private static final String RECOVERY_ME = "gtmbRecoveryMeFirst";
    private static final String RECOVERY_DROP = "gtmbRecoveryDropAtPlayer";
    private static final String RECOVERY_VERIFY_DROP = "gtmbRecoveryVerifyDrop";
    private static final String RECOVERY_COUNT = "gtmbRecoveryCount";
    private static final String RECOVERY_CURSOR = "gtmbRecoveryCursor";
    private static final String RECOVERY_PENDING = "gtmbRecoveryPendingDrops";
    private static final String RECOVERY_BYTES = "gtmbRecoveryBytes";
    private static final String RECOVERY_SCAN = "gtmbRecoveryIndexCursor";
    private static final String DEMOLITION_DESTINATION = "gtmbDemolitionDestination";
    private static final String RECOVERY_UNCERTAIN = "gtmbRecoveryInjectionUncertain";
    static final int RECOVERY_VISITS = 96;
    static final int RECOVERY_BACKLOG_ENTRIES = 1024;
    static final long RECOVERY_BACKLOG_BYTES = 8L * 1024 * 1024;
    private static final long RECOVERY_BATCH_BYTES = 1024 * 1024;
    private static final String RECOVERY_FLUID = "gtmbHologramFluidRecovery";
    private static final String RECOVERY_ENERGY = "gtmbHologramEnergyRecovery";
    private static final String RECOVERY_ESSENTIA = "gtmbHologramEssentiaRecovery";
    private static final String ESSENTIA_SOURCE = "gtmbEssentiaSourceKey";
    private static final String ESSENTIA_UNCERTAIN = "gtmbEssentiaRefundUncertain";
    static final long CATALOG_TICK_BUDGET_NANOS = 2_000_000L;
    static final long CATALOG_SYNC_BUDGET_NANOS = 500_000_000L;
    static final long NATIVE_CALL_BUDGET_NANOS = 2_000_000L;
    private static final java.util.concurrent.atomic.AtomicLong nativeCallOverruns = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong maxNativeCallNanos = new java.util.concurrent.atomic.AtomicLong();
    private static final Logger LOG = LogManager.getLogger("gtmb");

    private HologramMaterials() {}

    static int clampInt(long value) {
        return (int) Math.min(Integer.MAX_VALUE, Math.max(0L, value));
    }

    static long nativeCallOverruns() {
        return nativeCallOverruns.get();
    }

    static long maxNativeCallNanos() {
        return maxNativeCallNanos.get();
    }

    static void resetNativeCallMetrics() {
        nativeCallOverruns.set(0L);
        maxNativeCallNanos.set(0L);
    }

    private static void recordNativeCall(long startedAtNanos) {
        long elapsed = System.nanoTime() - startedAtNanos;
        if (elapsed > NATIVE_CALL_BUDGET_NANOS) nativeCallOverruns.incrementAndGet();
        long current = maxNativeCallNanos.get();
        while (elapsed > current && !maxNativeCallNanos.compareAndSet(current, elapsed)) {
            current = maxNativeCallNanos.get();
        }
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private static <T extends IAEStack> T timedExtractItems(IMEInventory<T> inventory, T request, Actionable mode,
        BaseActionSource source) {
        long start = System.nanoTime();
        try {
            return inventory.extractItems(request, mode, source);
        } finally {
            recordNativeCall(start);
        }
    }

    private static IAEItemStack timedPoweredExtraction(IEnergySource energy, IMEInventory<IAEItemStack> inventory,
        IAEItemStack request, BaseActionSource source, Actionable mode) {
        long start = System.nanoTime();
        try {
            return Platform.poweredExtraction(energy, inventory, request, source, mode);
        } finally {
            recordNativeCall(start);
        }
    }

    private static int timedTakeFromStack(ItemStackExtractor adapter, Predicate<ItemStack> predicate, boolean simulate,
        int count, InventoryUtility.ItemStackCounter counter, ItemStack source, ItemStack exact,
        EntityPlayerMP player) {
        long start = System.nanoTime();
        try {
            return adapter.takeFromStack(predicate, simulate, count, counter, source, exact, player);
        } finally {
            recordNativeCall(start);
        }
    }

    /** AE's additive ceilDiv overflows at Long.MAX_VALUE even for a unit divisor of one. */
    static long transferUnits(long amount, int unit) {
        if (amount < 0 || unit <= 0) throw new IllegalArgumentException("Invalid native transfer quantity/unit");
        return amount / unit + (amount % unit == 0 ? 0 : 1);
    }

    /** Native AE simulation semantics with overflow-safe long fee division; one storage simulation, no debit. */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    static <T extends IAEStack> T simulatePoweredExtraction(IEnergySource energy, IMEInventory<T> inventory, T request,
        BaseActionSource source) {
        long amount = request.getStackSize();
        if (amount <= 0) return null;
        int unit = request.getAmountPerUnit();
        double available = energy
            .extractAEPower(transferUnits(amount, unit), Actionable.SIMULATE, PowerMultiplier.CONFIG);
        long powered = Math.min(amount, Math.max(0L, (long) (available * unit + 0.9)));
        if (powered <= 0) return null;
        T bounded = (T) request.copy();
        bounded.setStackSize(powered);
        return timedExtractItems(inventory, bounded, Actionable.SIMULATE, source);
    }

    private static boolean coordinatePayment(ItemStack expected) {
        return HologramCoordinatePolicies.reviewedCoordinateItem(expected);
    }

    static Predicate<ItemStack> paymentPredicate(ItemStack expected) {
        if (HologramGtswnPlacementMaterials.supplyKind(expected) >= 0) return shellPredicate(expected);
        return coordinatePayment(expected)
            ? candidate -> HologramCoordinatePolicies.paymentEquivalent(expected, candidate)
            : ItemStackPredicate.from(expected, ItemStackPredicate.NBTMode.EXACT);
    }

    public static final class Settings {

        public boolean main = true, containers = true, me = true;
        public int priority;
        public int recoveryDestination;
    }

    private static NBTTagCompound settingsTag(ItemStack tool) {
        if (tool == null || !tool.hasTagCompound()) return null;
        NBTTagCompound root = tool.getTagCompound();
        return root.hasKey(SETTINGS, 10) ? root.getCompoundTag(SETTINGS) : null;
    }

    /** Compare the live tool at a placement fence without creating an intermediate Settings. */
    static boolean matchesSettings(ItemStack tool, boolean main, boolean containers, boolean me, int priority,
        int recoveryDestination) {
        NBTTagCompound tag = settingsTag(tool);
        if (tag == null) return main && containers && me && priority == 0 && recoveryDestination == 0;
        return main == (!tag.hasKey("main") || tag.getBoolean("main"))
            && containers == (!tag.hasKey("containers") || tag.getBoolean("containers"))
            && me == (!tag.hasKey("me") || tag.getBoolean("me"))
            && priority == Math.max(0, Math.min(2, tag.getInteger("priority")))
            && recoveryDestination == Math.max(0, Math.min(2, tag.getInteger("recoveryDestination")));
    }

    public static Settings read(ItemStack tool) {
        Settings result = new Settings();
        NBTTagCompound tag = settingsTag(tool);
        if (tag == null) return result;
        result.main = !tag.hasKey("main") || tag.getBoolean("main");
        result.containers = !tag.hasKey("containers") || tag.getBoolean("containers");
        result.me = !tag.hasKey("me") || tag.getBoolean("me");
        result.priority = Math.max(0, Math.min(2, tag.getInteger("priority")));
        result.recoveryDestination = Math.max(0, Math.min(2, tag.getInteger("recoveryDestination")));
        return result;
    }

    public static void write(ItemStack tool, Settings settings) {
        if (tool == null) return;
        if (!tool.hasTagCompound()) tool.setTagCompound(new NBTTagCompound());
        NBTTagCompound tag = new NBTTagCompound();
        tag.setBoolean("main", settings.main);
        tag.setBoolean("containers", settings.containers);
        tag.setBoolean("me", settings.me);
        tag.setInteger("priority", Math.max(0, Math.min(2, settings.priority)));
        tag.setInteger("recoveryDestination", Math.max(0, Math.min(2, settings.recoveryDestination)));
        tool.getTagCompound()
            .setTag(SETTINGS, tag);
    }

    public static final class Context implements IItemSource {

        private final EntityPlayerMP player;
        private final Settings settings;
        private final int protectedSlot;
        private final int demolitionDestination;
        private final World recoveryWorld;
        private final List<ItemStackExtractor> adapters = new ArrayList<>();
        private final boolean nativeSources;
        private List<InventoryUtility.InventoryProvider<?>> providerOrder;
        private boolean extractorsDiscovered;

        private List<InventoryUtility.InventoryProvider<?>> nativeProviders() {
            if (providerOrder == null) providerOrder = HologramMaterialSources.inventoryProviders(player);
            return providerOrder;
        }

        private final Map<Integer, ItemStack> retainedContainers = new LinkedHashMap<>();
        private ItemStack terminalStack;
        private WirelessTerminalGuiObject terminal;
        private IWirelessTermHandler terminalHandler;
        private String terminalKey;
        private boolean terminalInfiniteRange, terminalInfinitePower;
        private int terminalSlot = -1;
        private long terminalRefreshTick = Long.MIN_VALUE, terminalUnavailableTick = Long.MIN_VALUE;
        private HologramMaterialReservations reservations;

        public Context(EntityPlayerMP player, Settings settings) {
            this(player, settings, null, player.inventory.currentItem);
        }

        public Context(EntityPlayerMP player, Settings settings, int protectedSlot) {
            this(player, settings, null, protectedSlot);
        }

        Context(EntityPlayerMP player, Settings settings, List<ItemStackExtractor> suppliedAdapters) {
            this(player, settings, suppliedAdapters, player.inventory.currentItem);
        }

        private Context(EntityPlayerMP player, Settings settings, List<ItemStackExtractor> suppliedAdapters,
            int protectedSlot) {
            this(player, settings, suppliedAdapters, protectedSlot, -2);
        }

        Context(EntityPlayerMP player, Settings settings, int protectedSlot, int demolitionDestination) {
            this(player, settings, null, protectedSlot, demolitionDestination);
        }

        private Context(EntityPlayerMP player, Settings settings, List<ItemStackExtractor> suppliedAdapters,
            int protectedSlot, int demolitionDestination) {
            this.player = player;
            this.settings = settings;
            this.protectedSlot = protectedSlot;
            this.demolitionDestination = demolitionDestination;
            recoveryWorld = player.worldObj;
            nativeSources = suppliedAdapters == null;
            if (settings.containers) {
                if (suppliedAdapters != null) adapters.addAll(suppliedAdapters);
            }
            refreshTerminal();
        }

        /** Providers own equipped/Baubles discovery and conditional Ender access, in native player order. */
        private List<InventoryContainers> discoverContainers(Transaction transaction) {
            List<InventoryContainers> inventories = new ArrayList<>();
            if (!settings.containers) return inventories;
            java.util.Set<ItemStack> seen = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            java.util.Set<String> backpackIds = new java.util.HashSet<>();
            if (nativeSources) {
                if (!extractorsDiscovered) {
                    Iterator<? extends ItemStackExtractor> extractors = InventoryUtility.getStackExtractors(player);
                    while (extractors.hasNext()) adapters.add(extractors.next());
                    if (HologramBackpackMaterials.adapter() != null)
                        adapters.add(0, HologramBackpackMaterials.adapter());
                    extractorsDiscovered = true;
                }
                for (var provider : nativeProviders()) {
                    if (transaction != null) transaction.checkGuard();
                    NativeInventory inventory = new NativeInventory(provider, player);
                    if (transaction != null) transaction.checkGuard();
                    if (inventory.inventory == null) continue;
                    var candidates = new InventoryContainers(inventory);
                    inventories.add(candidates);
                    for (ItemStack source : inventory.inventory)
                        discoverContainer(source, candidates, seen, backpackIds, transaction);
                }
            } else {
                var candidates = new InventoryContainers(null);
                inventories.add(candidates);
                for (int slot = 0; slot < player.inventory.mainInventory.length; slot++) {
                    discoverContainer(player.inventory.mainInventory[slot], candidates, seen, backpackIds, transaction);
                }
            }
            return inventories;
        }

        private boolean protectedStack(ItemStack stack) {
            return stack != null && protectedSlot >= 0
                && protectedSlot < player.inventory.mainInventory.length
                && stack == player.inventory.mainInventory[protectedSlot];
        }

        private void discoverContainer(ItemStack source, InventoryContainers candidates, java.util.Set<ItemStack> seen,
            java.util.Set<String> backpackIds, Transaction transaction) {
            if (source == null || source.stackSize <= 0 || protectedStack(source) || !seen.add(source)) return;
            int slot = -1;
            for (int i = 0; i < player.inventory.mainInventory.length; i++)
                if (player.inventory.mainInventory[i] == source) slot = i;
            String backpackId = nativeSources ? HologramBackpackMaterials.identity(source) : "";
            if (!backpackId.isEmpty() && !backpackIds.add(backpackId)) return;
            for (ItemStackExtractor adapter : adapters) {
                if (transaction != null) transaction.checkGuard();
                boolean valid = adapter.isValidSource(source, player);
                if (transaction != null) transaction.checkGuard();
                if (!valid) continue;
                // Only a real container candidate needs the terminal exclusion. Do not initialize
                // unrelated native source registries merely because a plain stack occupies a slot.
                if (nativeSources && AEApi.instance()
                    .registries()
                    .wireless()
                    .isWirelessTerminal(source)) break;
                candidates.add(new Container(slot, source, adapter));
                if (adapter.isAPIImplemented(APIType.IS_VALID_SOURCE)) break;
            }
        }

        private void refreshTerminal() {
            refreshTerminal(null, SecurityPermissions.EXTRACT);
        }

        private void refreshTerminal(String requiredKey, SecurityPermissions permission) {
            terminal = null;
            terminalStack = null;
            terminalHandler = null;
            terminalSlot = -1;
            terminalUnavailableTick = Long.MIN_VALUE;
            terminalRefreshTick = Long.MIN_VALUE;
            if (!settings.me) return;
            for (ItemStack candidate : HologramCarriedTerminals.candidates(player)) {
                try {
                    IWirelessTermHandler handler = AEApi.instance()
                        .registries()
                        .wireless()
                        .getWirelessTerminalHandler(candidate);
                    if (handler == null) continue;
                    String key = handler.getEncryptionKey(candidate);
                    if (key == null || key.isEmpty() || requiredKey != null && !requiredKey.equals(key)) continue;
                    WirelessTerminalGuiObject probe = new WirelessTerminalGuiObject(
                        handler,
                        candidate.copy(),
                        player,
                        player.worldObj,
                        -1,
                        0,
                        0);
                    if (!probe.rangeCheck()) continue;
                    IGridNode node = probe.getActionableNode();
                    if (node == null || !node.isActive() || node.getGrid() == null) continue;
                    ISecurityGrid security = node.getGrid()
                        .getCache(ISecurityGrid.class);
                    boolean unlimited = handler.hasInfinityPower(candidate);
                    if (security == null || !security.hasPermission(player, permission)
                        || !unlimited && !handler.hasPower(player, 0.5, candidate)) continue;
                    WirelessTerminalGuiObject live = new WirelessTerminalGuiObject(
                        handler,
                        candidate,
                        player,
                        player.worldObj,
                        -1,
                        0,
                        0);
                    boolean range = handler.hasInfinityRange(candidate);
                    terminal = live;
                    terminalStack = candidate;
                    terminalHandler = handler;
                    terminalKey = key;
                    terminalInfinitePower = unlimited;
                    terminalInfiniteRange = range;
                    for (int slot = 0; slot < player.inventory.mainInventory.length; slot++)
                        if (player.inventory.mainInventory[slot] == candidate) terminalSlot = slot;
                    return;
                } catch (RuntimeException | LinkageError unavailable) {
                    // An unavailable integration must not hide a subsequent native terminal.
                }
            }
        }

        public Transaction begin() {
            return new Transaction(this);
        }

        Prepayment beginPrepay(List<HologramPrepaidMaterials.Request> requests,
            HologramPrepaidMaterials.ExternalDebits debit) {
            return new Prepayment(requests, debit);
        }

        final class Prepayment {

            private final List<PrepaidDemand> demands = new ArrayList<>();
            private final HologramPrepaidMaterials.ExternalDebits debit;
            private final int[] order;
            private final java.util.Set<ItemStack> carriedSeen = Collections
                .newSetFromMap(new java.util.IdentityHashMap<>());
            private Iterator<InventoryContainers> groups;
            private InventoryContainers group;
            private int provider, container, demandIndex, unfilled;
            private boolean nextInventory;
            private Iterator<IAEItemStack> meRequests;
            private IAEItemStack repeatMeRequest;

            private Prepayment(List<HologramPrepaidMaterials.Request> requests,
                HologramPrepaidMaterials.ExternalDebits debit) {
                this.debit = debit;
                order = settings.priority == 1 ? new int[] { 1, 0, 2 }
                    : settings.priority == 2 ? new int[] { 2, 0, 1 } : new int[] { 0, 1, 2 };
                for (var request : requests) demands.add(new PrepaidDemand(request));
                // Protect precise assets before a wider shell rule can spend the same native identity.
                demands.sort(java.util.Comparator.comparingInt(PrepaidDemand::specificity));
                unfilled = demands.size();
            }

            boolean advance(long deadline) {
                while (unfilled > 0 && provider < order.length && System.nanoTime() < deadline) {
                    boolean finished = switch (order[provider]) {
                        case 0 -> prepayMain();
                        case 1 -> !settings.containers || prepayContainers();
                        default -> !settings.me || prepayMe();
                    };
                    if (finished) {
                        provider++;
                        demandIndex = 0;
                    }
                }
                return unfilled == 0 || provider == order.length;
            }

            private void record(PrepaidDemand demand, int count) {
                if (count == 0) return;
                demand.record(count);
                if (demand.remaining == 0) unfilled--;
            }

            private boolean prepayMain() {
                if (settings.main && (!nativeSources || HologramMaterialSources.mainInventoryEnabled(player))) {
                    var inventory = HologramMaterialSources
                        .filtered(HologramMaterialSources.mainInventory(player), stack -> !protectedStack(stack));
                    prepayInventory("main", inventory, Context.this::syncPrepaidMainInventory);
                }
                return true;
            }

            private boolean prepayContainers() {
                if (groups == null) groups = discoverContainers(null).iterator();
                if (group == null) {
                    if (!groups.hasNext()) return true;
                    group = groups.next();
                    nextInventory = true;
                    container = 0;
                }
                if (nextInventory) {
                    nextInventory = false;
                    if (group.inventory != null && !group.inventory.main) {
                        var current = new NativeInventory(group.inventory.provider, player);
                        if (current.inventory != null) {
                            java.util.Set<ItemStack> allowed = Collections
                                .newSetFromMap(new java.util.IdentityHashMap<>());
                            for (ItemStack candidate : current.inventory) {
                                if (candidate == null || protectedStack(candidate) || !carriedSeen.add(candidate))
                                    continue;
                                boolean main = false;
                                for (ItemStack stack : player.inventory.mainInventory)
                                    if (stack == candidate) main = true;
                                if (!main) allowed.add(candidate);
                            }
                            prepayInventory(
                                "inventory-provider",
                                HologramMaterialSources.filtered(current.inventory, allowed::contains),
                                current::markDirty);
                        }
                    }
                    return false;
                }
                if (container >= group.candidates.size()) {
                    group = null;
                    return false;
                }
                Container source = group.candidates.get(container);
                if (!source.current(player, group.inventory) || !source.adapter.isValidSource(source.source, player)) {
                    demandIndex = 0;
                    container++;
                    return false;
                }
                if (source.adapter == HologramBackpackMaterials.adapter()) {
                    prepayBackpack(source);
                    container++;
                } else if (demandIndex < demands.size()) {
                    prepayGeneric(source, demands.get(demandIndex++));
                } else {
                    demandIndex = 0;
                    container++;
                }
                return false;
            }

            /** Inventory simulation uses a detached copy so competing exact and fuzzy demands can be staged once. */
            private void prepayInventory(String kind, Iterable<ItemStack> inventory, Runnable markDirty) {
                List<ItemStack> detached = new ArrayList<>();
                for (ItemStack stack : inventory)
                    if (stack != null && stack.getItem() != null && stack.stackSize > 0) detached.add(stack.copy());
                if (detached.isEmpty()) return;
                Map<PrepaidDemand, Map<ItemStack, Integer>> allocations = new LinkedHashMap<>();
                List<ItemStack> requested = new ArrayList<>();
                for (PrepaidDemand demand : demands) {
                    if (demand.remaining == 0 || detached.isEmpty()) continue;
                    Map<ItemStack, Integer> selected = InventoryUtility
                        .takeFromInventory(detached, demand.predicate, false, demand.limit(), false);
                    if (selected.isEmpty()) continue;
                    allocations.put(demand, selected);
                    selected.forEach((stack, count) -> requested.add(copy(stack, count)));
                }
                if (requested.isEmpty()) return;
                debit.before(kind, "", requested);
                Map<ItemStack, Integer> actual = new LinkedHashMap<>();
                for (var allocation : allocations.entrySet()) {
                    for (var entry : allocation.getValue()
                        .entrySet()) {
                        var key = HologramValues.stackKey(entry.getKey());
                        Map<ItemStack, Integer> withdrawn = InventoryUtility
                            .takeFromInventory(inventory, key::matches, false, entry.getValue(), false);
                        record(allocation.getKey(), amount(withdrawn));
                        withdrawn.forEach((stack, count) -> add(actual, stack, count));
                    }
                }
                if (!actual.isEmpty()) markDirty.run();
                confirmed(actual);
            }

            private void prepayBackpack(Container source) {
                List<PrepaidDemand> pending = new ArrayList<>();
                List<HologramPrepaidMaterials.Request> requests = new ArrayList<>();
                for (PrepaidDemand demand : demands) {
                    if (demand.remaining <= 0) continue;
                    pending.add(demand);
                    requests.add(demand.request());
                }
                if (pending.isEmpty()) return;
                String id = HologramBackpackMaterials.identity(source.source);
                var result = HologramBackpackMaterials
                    .takeBatch(source.source, player, requests, requested -> debit.before("backpack", id, requested));
                if (result.items()
                    .isEmpty()) return;
                for (int index = 0; index < pending.size(); index++) {
                    record(
                        pending.get(index),
                        result.takenByRequest()
                            .get(index));
                }
                confirmed(result.items());
            }

            private void prepayGeneric(Container source, PrepaidDemand demand) {
                if (demand.remaining == 0) return;
                boolean reportsStacks = source.adapter.isAPIImplemented(APIType.MAIN);
                if (!reportsStacks
                    && (demand.exact == null || !source.adapter.isAPIImplemented(APIType.EXTRACT_ONE_STACK))) return;
                int limit = demand.limit();
                ItemStack exact = demand.exact == null ? null : copy(demand.exact, limit);
                int possible = reportsStacks
                    ? timedTakeFromStack(
                        source.adapter,
                        demand.predicate,
                        true,
                        limit,
                        (stack, count) -> {},
                        source.source,
                        exact,
                        player)
                    : source.adapter.getItem(source.source, exact, true, player);
                if (possible <= 0) return;
                if (possible > limit) throw new IllegalStateException("Invalid native container simulation amount");
                Map<ItemStack, Integer> actual = new LinkedHashMap<>();
                int[] remaining = { possible };
                InventoryUtility.ItemStackCounter counter = (stack, count) -> {
                    if (count == 0) return;
                    if (count < 0 || count > remaining[0]
                        || stack == null
                        || stack.getItem() == null
                        || !demand.predicate.test(stack))
                        throw new IllegalStateException("Invalid native container prepayment evidence");
                    add(actual, stack, count);
                    remaining[0] -= count;
                };
                debit.before("container", "", Collections.singletonList(copy(demand.sample, possible)));
                if (reportsStacks) {
                    timedTakeFromStack(
                        source.adapter,
                        demand.predicate,
                        false,
                        possible,
                        counter,
                        source.source,
                        exact == null ? null : copy(exact, possible),
                        player);
                } else {
                    counter.add(exact, source.adapter.getItem(source.source, copy(exact, possible), false, player));
                }
                if (!actual.isEmpty() && group.inventory != null && !group.inventory.main) group.inventory.markDirty();
                record(demand, possible - remaining[0]);
                confirmed(actual);
            }

            private boolean prepayMe() {
                if (demandIndex >= demands.size() || !terminalAvailable()) return true;
                IMEMonitor<IAEItemStack> monitor = terminal.getItemInventory();
                if (monitor == null) return true;
                PrepaidDemand demand = demands.get(demandIndex);
                if (demand.remaining == 0 || meRequests != null && !meRequests.hasNext() && repeatMeRequest == null) {
                    demandIndex++;
                    meRequests = null;
                    repeatMeRequest = null;
                    return false;
                }
                if (meRequests == null) {
                    meRequests = materialRequests(monitor, demand.predicate, demand.exact, demand.sample).iterator();
                    if (!meRequests.hasNext()) return false;
                }
                IAEItemStack request = repeatMeRequest == null ? meRequests.next() : repeatMeRequest;
                long prior = demand.remaining;
                withdrawMe(monitor, request, demand);
                // Keep a proven exact identity for the next bounded native request only after a full-size debit.
                repeatMeRequest = prior > Integer.MAX_VALUE && prior - demand.remaining == Integer.MAX_VALUE ? request
                    : null;
                return false;
            }

            private void withdrawMe(IMEMonitor<IAEItemStack> monitor, IAEItemStack request, PrepaidDemand demand) {
                request.setStackSize(demand.limit());
                int offered = poweredCount(request);
                if (offered <= 0) return;
                request.setStackSize(offered);
                ItemStack requested = request.getItemStack();
                debit.before("me", terminalKey, Collections.singletonList(copy(requested, offered)));
                IAEItemStack extracted = timedExtractItems(
                    monitor,
                    request,
                    Actionable.MODULATE,
                    new PlayerSource(player, terminal));
                long returned = extracted == null ? 0 : extracted.getStackSize();
                if (returned < 0 || returned > offered)
                    throw new IllegalStateException("Invalid native AE prepayment amount");
                Map<ItemStack, Integer> actual = new LinkedHashMap<>();
                int returnedClamped = clampInt(returned);
                if (returnedClamped > 0) add(actual, extracted.getItemStack(), returnedClamped);
                confirmed(actual);
                if (returned == 0) return;
                if (!HologramValues.stackKey(requested)
                    .matches(extracted.getItemStack()))
                    throw new IllegalStateException("Native AE returned a different material identity");
                record(demand, returnedClamped);
                charge(returned, extracted.getAmountPerUnit(), null);
                Stats.ItemsExtracted.addToPlayer(player, returnedClamped);
            }

            private void confirmed(Map<ItemStack, Integer> actual) {
                debit.confirmed(actual);
            }
        }

        void assetsCommitted(Map<HologramBlueprintResources.ExactKey, Long> costs) {
            if (reservations != null) reservations.committed(costs);
        }

        void resetAssetReservations() {
            reservations = null;
        }

        public int count(ItemStack stack, int limit) {
            if (stack == null || stack.getItem() == null || limit <= 0) return 0;
            int kind = HologramGtswnPlacementMaterials.supplyKind(stack);
            int prepaid = kind < 0 ? 0 : Math.min(limit, HologramGtswnPlacementMaterials.supplyCount(player, kind));
            return prepaid + amount(take(paymentPredicate(stack), stack, true, limit - prepaid, null));
        }

        /** Construction shell only: retain item/damage identity, and enumerate real tagged variants in ME. */
        public int countFuzzy(ItemStack stack, int limit) {
            if (stack == null || stack.getItem() == null || limit <= 0) return 0;
            if (HologramRecovery.hasSeal(stack)) return count(stack, limit);
            return amount(take(shellPredicate(stack), null, true, limit, null, stack, true));
        }

        /** Long ME quantities use one native long extraction simulation; simulations are never repeated and added. */
        public long countLong(ItemStack stack, long limit) {
            if (limit <= Integer.MAX_VALUE) return count(stack, (int) Math.max(0L, limit));
            return countLong(stack, limit, false);
        }

        public long countFuzzyLong(ItemStack stack, long limit) {
            if (limit <= Integer.MAX_VALUE) return countFuzzy(stack, (int) Math.max(0L, limit));
            return HologramRecovery.hasSeal(stack) ? countLong(stack, limit) : countLong(stack, limit, true);
        }

        private long countLong(ItemStack stack, long limit, boolean fuzzy) {
            return countLong(stack, limit, fuzzy, false);
        }

        private long countRawLong(ItemStack stack, long limit) {
            if (limit <= Integer.MAX_VALUE) return amount(
                take(
                    ItemStackPredicate.from(stack, ItemStackPredicate.NBTMode.EXACT),
                    stack,
                    true,
                    (int) Math.max(0L, limit),
                    null));
            return countLong(stack, limit, false, true);
        }

        private long countLong(ItemStack stack, long limit, boolean fuzzy, boolean raw) {
            return countLong(stack, limit, fuzzy, raw, false);
        }

        long availableControllers(ItemStack stack) {
            return countLong(stack, Long.MAX_VALUE, false, false, true);
        }

        private long countLong(ItemStack stack, long limit, boolean fuzzy, boolean raw, boolean fullLocalStock) {
            return countLong(stack, limit, fuzzy, raw, fullLocalStock, null);
        }

        /** The carried-stock quote observes the same capped, simulated passes, never a second inventory read. */
        long stockCount(ItemStack stack, NBTTagCompound sources) {
            return countLong(stack, Long.MAX_VALUE, false, false, false, sources);
        }

        private long countLong(ItemStack stack, long limit, boolean fuzzy, boolean raw, boolean fullLocalStock,
            NBTTagCompound sources) {
            if (stack == null || stack.getItem() == null || limit <= 0) return 0;
            Predicate<ItemStack> predicate = fuzzy ? shellPredicate(stack)
                : raw ? ItemStackPredicate.from(stack, ItemStackPredicate.NBTMode.EXACT) : paymentPredicate(stack);
            int kind = fuzzy || raw ? -1 : HologramGtswnPlacementMaterials.supplyKind(stack);
            long total = kind < 0 ? 0 : Math.min(limit, HologramGtswnPlacementMaterials.supplyCount(player, kind));
            if (sources != null && kind >= 0) sources.setLong("prepaid", total);
            if (total >= limit) return total;
            Map<ItemStack, Integer> local = new LinkedHashMap<>();
            long localLimit = fullLocalStock ? limit - total : Math.min(Integer.MAX_VALUE, limit - total);
            if (settings.main) fromMain(predicate, true, (int) Math.min(Integer.MAX_VALUE, localLimit), local);
            int carried = amount(local);
            if (sources != null && settings.main) sources.setLong("main", carried);
            total += carried;
            if (settings.containers && carried < localLimit) {
                long containers = fromContainers(
                    predicate,
                    !raw && (fuzzy || coordinatePayment(stack) || kind >= 0) ? null : stack,
                    true,
                    localLimit - carried,
                    null,
                    null,
                    null);
                if (sources != null) sources.setLong("containers", containers);
                total += containers;
            }
            if (total >= limit || !settings.me) return total;
            IMEMonitor<IAEItemStack> monitor = terminalAvailable() ? terminal.getItemInventory() : null;
            if (sources != null) sources.setBoolean("aeAccessible", monitor != null);
            if (monitor == null) return total;
            long beforeMe = total;
            List<IAEItemStack> requests = new ArrayList<>();
            java.util.Set<HologramBlueprintResources.ExactKey> unique = new java.util.HashSet<>();
            boolean exact = raw || !fuzzy && !coordinatePayment(stack) && kind < 0;
            if (exact) requests.add(AEItemStack.create(stack));
            else for (IAEItemStack entry : monitor.getStorageList()
                .findFuzzy(AEItemStack.create(stack), FuzzyMode.IGNORE_ALL))
                if (entry.getStackSize() > 0 && predicate.test(entry.getItemStack())
                    && unique.add(HologramValues.stackKey(entry.getItemStack()))) requests.add(entry.copy());
            for (IAEItemStack request : requests) {
                if (request == null) return total; // No measurable AE row for this identity.
                if (total >= limit) break;
                if (!terminalAvailable()) {
                    if (sources != null) sources.setBoolean("aeAccessible", false);
                    return total;
                }
                request.setStackSize(limit - total);
                IAEItemStack simulated = simulatePoweredExtraction(
                    energySource(null),
                    monitor,
                    request,
                    new PlayerSource(player, terminal));
                if (simulated != null) total += Math.max(0L, Math.min(limit - total, simulated.getStackSize()));
            }
            if (sources != null) sources.setLong("ae", total - beforeMe);
            return total;
        }

        public BigInteger energyAvailable() {
            return WirelessNetworkManager.getUserEU(player.getUniqueID());
        }

        /** Device-buffer preview is server authoritative and never queries carried item charge. */
        public HologramEnergy.Quote cachedEnergyQuote(HologramEnergy.Demand demand) {
            return HologramEnergy.quote(demand, new HologramEnergyNetwork(player));
        }

        public long fluidCount(FluidStack stack, long limit) {
            return simulateFluid(fluidAccess(null), stack, limit);
        }

        public long essentiaCount(String aspect, long limit) {
            if (limit <= 0 || !HologramEssentia.knownAspect(aspect)) return 0;
            long available = localEssentia(aspect, limit, true);
            if (available < limit) available += HologramEssentia.quote(essentiaAccess(null), aspect, limit - available);
            return available;
        }

        private long localEssentia(String aspect, long limit, boolean simulate) {
            return localEssentia(aspect, limit, simulate, null);
        }

        private long localEssentia(String aspect, long limit, boolean simulate, Transaction transaction) {
            if (!settings.main || limit <= 0 || nativeSources && !HologramMaterialSources.mainInventoryEnabled(player))
                return 0;
            long result = 0;
            for (int slot = 0; slot < player.inventory.mainInventory.length && result < limit; slot++) {
                if (slot == protectedSlot) continue;
                ItemStack source = player.inventory.mainInventory[slot];
                int amount = (int) Math.min(limit - result, HologramEssentia.jarAmount(source, aspect));
                if (amount <= 0) continue;
                if (!simulate) {
                    if (transaction != null) {
                        transaction.checkGuard();
                        transaction.watchLocal(source);
                    }
                    ItemStack drained = HologramEssentia.drainJar(source, aspect, amount);
                    if (transaction != null) transaction.checkGuard();
                    if (drained == null || player.inventory.mainInventory[slot] != source) continue;
                    player.inventory.mainInventory[slot] = drained;
                    if (transaction != null) transaction.observeLocal();
                    player.inventory.markDirty();
                }
                result += amount;
            }
            return result;
        }

        @SuppressWarnings({ "rawtypes", "unchecked" })
        private HologramEssentia.Access essentiaAccess(Transaction transaction) {
            return new HologramEssentia.Access() {

                private IMEMonitor monitor() {
                    IAEStackType<?> type = HologramEssentia.stackType();
                    return type != null && terminalAvailable() ? terminal.getMEMonitor(type) : null;
                }

                @Override
                public boolean available() {
                    return settings.me && monitor() != null;
                }

                @Override
                public IAEStack<?> request(String aspect, long amount) {
                    return HologramEssentia.request(aspect, amount);
                }

                @Override
                public long poweredCount(IAEStack<?> stack) {
                    if (!available()) return 0;
                    double power = networkPower(
                        transferUnits(stack.getStackSize(), stack.getAmountPerUnit()),
                        Actionable.SIMULATE,
                        PowerMultiplier.CONFIG,
                        transaction);
                    return Math.min(stack.getStackSize(), (long) (power * stack.getAmountPerUnit() + 0.9));
                }

                @Override
                public IAEStack<?> extract(IAEStack<?> stack, Actionable mode) {
                    IMEMonitor monitor = monitor();
                    if (monitor == null) return null;
                    if (mode == Actionable.MODULATE && transaction != null) return transaction.extract(
                        "essentia",
                        stack,
                        () -> (IAEStack<?>) timedExtractItems(
                            monitor,
                            stack,
                            mode,
                            new PlayerSource(player, terminal)));
                    return (IAEStack<?>) timedExtractItems(monitor, stack, mode, new PlayerSource(player, terminal));
                }

                @Override
                public IAEStack<?> inject(IAEStack<?> stack) {
                    IMEMonitor monitor = monitor();
                    return monitor == null ? stack
                        : monitor.injectItems(stack, Actionable.MODULATE, new PlayerSource(player, terminal));
                }

                @Override
                public void charge(long amount, int unit) {
                    Context.this.charge(amount, unit, transaction);
                }
            };
        }

        private boolean takeEssentia(String aspect, long amount, Transaction transaction) {
            if (amount == 0) return true;
            if (amount < 0 || essentiaCount(aspect, amount) < amount) return false;
            long remaining = amount;
            try {
                if (settings.priority == 2) {
                    long fromMe = HologramEssentia.quote(essentiaAccess(transaction), aspect, remaining);
                    if (fromMe > 0 && !reserveEssentia(aspect, fromMe, transaction)) return false;
                    remaining -= fromMe;
                }
                remaining -= localEssentia(aspect, remaining, false, transaction);
                return remaining == 0 || reserveEssentia(aspect, remaining, transaction);
            } finally {
                if (terminalSlot >= 0) {
                    transaction.terminalSlot = terminalSlot;
                    transaction.terminalState = terminalStack.copy();
                    transaction.paymentChanged();
                }
            }
        }

        private boolean reserveEssentia(String aspect, long amount, Transaction transaction) {
            return HologramEssentia.reserve(essentiaAccess(transaction), aspect, amount, stack -> {
                NBTTagCompound receipt = new NBTTagCompound();
                stack.writeToNBT(receipt);
                receipt.setString(ESSENTIA_SOURCE, terminalKey == null ? "" : terminalKey);
                transaction.external().meEssentia.add(receipt);
                transaction.acknowledged();
            });
        }

        private void refundEssentia(NBTTagCompound receipt) {
            if (receipt.getBoolean(ESSENTIA_UNCERTAIN)) return;
            IAEStackType<?> type = HologramEssentia.stackType();
            if (type == null || !receipt.getString(ESSENTIA_SOURCE)
                .equals(terminalKey)) return;
            IAEStack<?> stack = type.loadStackFromNBT(receipt);
            if (stack == null || stack.getStackSize() <= 0) return;
            try {
                HologramEssentia.refund(essentiaAccess(null), stack);
            } catch (RuntimeException | LinkageError failure) {
                // An insertion adapter can throw after accepting points. Preserve the real receipt for
                // review, but never automatically inject its unacknowledged original amount a second time.
                receipt.setBoolean(ESSENTIA_UNCERTAIN, true);
                throw failure;
            } finally {
                // Native ThE serializes the long count in Cnt; retain source identity across retry.
                receipt.setLong("Cnt", stack.getStackSize());
            }
        }

        private void recoverEssentia(NBTTagCompound receipt) {
            if (receipt.getLong("Cnt") <= 0) return;
            NBTTagCompound owner = HologramConstructionJournal.owner(player);
            NBTTagList stored = owner.getTagList(RECOVERY_ESSENTIA, 10);
            stored.appendTag(receipt.copy());
            owner.setTag(RECOVERY_ESSENTIA, stored);
        }

        private FluidAccess fluidAccess(Transaction transaction) {
            return new FluidAccess() {

                @Override
                public boolean available() {
                    return terminalAvailable() && terminal.getFluidInventory() != null;
                }

                @Override
                public long poweredCount(IAEFluidStack stack) {
                    if (!available()) return 0;
                    double power = networkPower(
                        transferUnits(stack.getStackSize(), stack.getAmountPerUnit()),
                        Actionable.SIMULATE,
                        PowerMultiplier.CONFIG,
                        transaction);
                    return Math.min(stack.getStackSize(), (long) (power * stack.getAmountPerUnit() + 0.9));
                }

                @Override
                public IAEFluidStack extract(IAEFluidStack stack, Actionable mode) {
                    if (!available()) return null;
                    if (mode == Actionable.MODULATE && transaction != null) return transaction.extract(
                        "fluid",
                        stack,
                        () -> timedExtractItems(
                            terminal.getFluidInventory(),
                            stack,
                            mode,
                            new PlayerSource(player, terminal)));
                    return timedExtractItems(
                        terminal.getFluidInventory(),
                        stack,
                        mode,
                        new PlayerSource(player, terminal));
                }

                @Override
                public IAEFluidStack inject(IAEFluidStack stack) {
                    if (!available()) return stack;
                    return terminal.getFluidInventory()
                        .injectItems(stack, Actionable.MODULATE, new PlayerSource(player, terminal));
                }

                @Override
                public void charge(long amount, int unit) {
                    Context.this.charge(amount, unit, transaction);
                }
            };
        }

        private boolean takeFluid(FluidStack stack, long amount, Transaction transaction) {
            try {
                return reserveFluid(fluidAccess(transaction), stack, amount, taken -> {
                    transaction.external().meFluids.add(taken);
                    transaction.acknowledged();
                });
            } finally {
                if (terminalSlot >= 0) {
                    transaction.terminalSlot = terminalSlot;
                    transaction.terminalState = terminalStack.copy();
                    transaction.paymentChanged();
                }
            }
        }

        private void returnFluid(IAEFluidStack stack, NBTTagCompound receipt) {
            refundFluid(fluidAccess(null), stack, receipt);
        }

        private void recoverFluid(NBTTagCompound entry) {
            if (entry.getLong("gtmbRecoveryAmount") <= 0) return;
            NBTTagCompound owner = HologramConstructionJournal.owner(player);
            NBTTagList stored = owner.getTagList(RECOVERY_FLUID, 10);
            stored.appendTag(entry);
            owner.setTag(RECOVERY_FLUID, stored);
        }

        private void recoverEnergy(BigInteger amount) {
            if (amount.signum() <= 0) return;
            NBTTagCompound owner = HologramConstructionJournal.owner(player);
            BigInteger prior = owner.hasKey(RECOVERY_ENERGY, 8) ? new BigInteger(owner.getString(RECOVERY_ENERGY))
                : BigInteger.ZERO;
            owner.setString(
                RECOVERY_ENERGY,
                prior.add(amount)
                    .toString());
        }

        private void flushResourceRecovery() {
            HologramEnergyNetwork.flushPending(player);
            NBTTagCompound owner = HologramConstructionJournal.owner(player);
            if (owner.hasKey(RECOVERY_ENERGY, 8)) {
                try {
                    BigInteger amount = new BigInteger(owner.getString(RECOVERY_ENERGY));
                    if (amount.signum() > 0
                        && WirelessNetworkManager.addEUToGlobalEnergyMap(player.getUniqueID(), amount))
                        owner.removeTag(RECOVERY_ENERGY);
                } catch (RuntimeException | LinkageError failure) {
                    LOG.warn("Hologram wireless energy refund remains queued", failure);
                }
            }
            owner.setTag(
                RECOVERY_FLUID,
                HologramResourceRecovery.retry(owner.getTagList(RECOVERY_FLUID, 10), RECOVERY_VISITS, receipt -> {
                    try {
                        FluidStack fluid = FluidStack.loadFluidStackFromNBT(receipt);
                        long amount = receipt.getLong("gtmbRecoveryAmount");
                        if (fluid == null || amount <= 0 || !supportsFluidNbt(fluid)) return true;
                        IAEFluidStack stack = AEFluidStack.create(fluid);
                        stack.setStackSize(amount);
                        try {
                            returnFluid(stack, receipt);
                        } finally {
                            receipt.setLong("gtmbRecoveryAmount", stack.getStackSize());
                        }
                        return stack.getStackSize() > 0;
                    } catch (RuntimeException | LinkageError failure) {
                        LOG.warn("Hologram AE fluid return failed; preserving known remainder", failure);
                        return true;
                    }
                }));
            owner.setTag(
                RECOVERY_ESSENTIA,
                HologramResourceRecovery.retry(owner.getTagList(RECOVERY_ESSENTIA, 10), RECOVERY_VISITS, receipt -> {
                    try {
                        refundEssentia(receipt);
                    } catch (RuntimeException | LinkageError failure) {
                        LOG.warn("Hologram native essentia refund remains queued", failure);
                    }
                    return receipt.getLong("Cnt") > 0;
                }));
        }

        /** Enabled main inventory stock. Disabled sources are not inspected; the held tool slot is excluded. */
        public int mainCount(ItemStack stack, int limit) {
            if (!settings.main || nativeSources && !HologramMaterialSources.mainInventoryEnabled(player)) return 0;
            return HologramMaterials.mainCount(player.inventory.mainInventory, protectedSlot, stack, limit);
        }

        /** Complete lazy source discovery for the controller picker. Each advance visits one source record. */
        final class ControllerCatalog {

            private final HologramCarriedController.Resolver resolver = new HologramCarriedController.Resolver();
            private final java.util.Set<HologramBlueprintResources.ExactKey> seen = new java.util.HashSet<>();
            private final List<Iterator<ItemStack>> inventories = new ArrayList<>();
            private final List<InventoryContainers> groups = discoverContainers(null);
            private int inventory, group, container, registeredIndex;
            private boolean exactOnly, meStarted;
            private Iterator<IAEItemStack> network;
            private HologramCarriedController.Registered registered;

            ControllerCatalog() {
                if (settings.main && (!nativeSources || HologramMaterialSources.mainInventoryEnabled(player)))
                    inventories.add(
                        java.util.Arrays.asList(player.inventory.mainInventory)
                            .iterator());
                for (var source : groups) if (source.inventory != null && !source.inventory.main)
                    inventories.add(source.inventory.inventory.iterator());
            }

            private boolean unseenController(ItemStack stack) {
                return stack != null && stack.stackSize > 0
                    && !protectedStack(stack)
                    && resolver.resolve(stack) != null
                    && !seen.contains(HologramValues.lookupKey(stack));
            }

            private void offer(ItemStack stack, Consumer<ItemStack> output) {
                if (unseenController(stack) && seen.add(HologramValues.stackKey(stack))) output.accept(copy(stack, 1));
            }

            boolean advance(Consumer<ItemStack> output) {
                if (inventory < inventories.size()) {
                    var stacks = inventories.get(inventory);
                    if (stacks.hasNext()) offer(stacks.next(), output);
                    else inventory++;
                    return false;
                }
                if (group < groups.size()) {
                    var source = groups.get(group);
                    if (container >= source.candidates.size()) {
                        group++;
                        container = 0;
                        return false;
                    }
                    var bag = source.candidates.get(container);
                    if (bag.current(player, source.inventory) && bag.adapter.isValidSource(bag.source, player)) {
                        if (bag.adapter.isAPIImplemented(APIType.MAIN)) {
                            int before = seen.size();
                            timedTakeFromStack(
                                bag.adapter,
                                this::unseenController,
                                true,
                                1,
                                (stack, count) -> { if (count > 0) offer(stack, output); },
                                bag.source,
                                null,
                                player);
                            if (seen.size() > before) return false;
                        } else if (bag.adapter.isAPIImplemented(APIType.EXTRACT_ONE_STACK)) exactOnly = true;
                    }
                    container++;
                    return false;
                }
                if (!meStarted) {
                    meStarted = true;
                    var monitor = controllerMonitor();
                    if (monitor != null) {
                        // Sorted AE lists can expose a live tree iterator. Only hold the index's identity
                        // references across ticks. Every count still uses authenticated powered simulation.
                        network = java.util.Arrays.asList(
                            monitor.getStorageList()
                                .toArray(new IAEItemStack[0]))
                            .iterator();
                    }
                }
                if (network != null && network.hasNext()) {
                    var entry = network.next();
                    if (entry != null && entry.getStackSize() > 0) offer(entry.getItemStack(), output);
                    return false;
                }
                // Exact-only adapters cannot enumerate themselves. Quote registered native controller identities.
                if (!exactOnly) return true;
                if (registered == null) registered = HologramCarriedController.Registered.get();
                var sample = registered.get(registeredIndex);
                if (sample != null) {
                    registeredIndex++;
                    offer(sample, output);
                }
                return registered.exhausted(registeredIndex);
            }
        }

        IMEMonitor<IAEItemStack> controllerMonitor() {
            if (!settings.me || !terminalAvailable()) return null;
            var node = terminal.getActionableNode();
            if (node == null || !node.isActive()
                || node.getGrid() == null
                || !terminalInfinitePower && !terminalHandler.hasPower(player, 0.5, terminalStack)) return null;
            ISecurityGrid security = node.getGrid()
                .getCache(ISecurityGrid.class);
            return security != null && security.hasPermission(player, SecurityPermissions.EXTRACT)
                ? terminal.getItemInventory()
                : null;
        }

        /** Bounded, read-only UI samples. Optimized-only container APIs cannot enumerate their inventory. */
        public List<ItemStack> catalog(int limit) {
            return catalog(limit, true);
        }

        List<ItemStack> catalog(int limit, boolean browseMe) {
            return catalog(limit, browseMe, CATALOG_SYNC_BUDGET_NANOS);
        }

        List<ItemStack> catalog(int limit, boolean browseMe, long budgetNanos) {
            CatalogCursor cursor = beginCatalog(limit, browseMe);
            cursor.advance(budgetNanos);
            return cursor.items();
        }

        CatalogCursor beginCatalog(int limit, boolean browseMe) {
            return new CatalogCursor(limit, browseMe);
        }

        /** Resumable bounded catalog cursor with O(1) exact-key deduplication and a 2 ms default tick budget. */
        final class CatalogCursor {

            private final int maximum;
            private final boolean browseMe;
            private final int[] order;
            private final List<ItemStack> result = new ArrayList<>();
            private final java.util.Set<HologramBlueprintResources.ExactKey> seen = new java.util.HashSet<>();
            private int phase;
            private int mainSlot;
            private List<InventoryContainers> inventories;
            private int directGroup;
            private Iterator<ItemStack> directStacks;
            private int containerGroup;
            private int containerIndex;
            private boolean directDone;
            private Iterator<IAEItemStack> meEntries;
            private IMEMonitor<IAEItemStack> meMonitor;

            CatalogCursor(int limit, boolean browseMe) {
                this.maximum = Math.min(96, Math.max(0, limit));
                this.browseMe = browseMe;
                this.order = settings.priority == 1 ? new int[] { 1, 0, 2 }
                    : settings.priority == 2 ? new int[] { 2, 0, 1 } : new int[] { 0, 1, 2 };
            }

            boolean done() {
                return result.size() >= maximum || phase >= order.length;
            }

            boolean isDone() {
                return done();
            }

            List<ItemStack> items() {
                return result;
            }

            boolean advance() {
                return advance(CATALOG_TICK_BUDGET_NANOS);
            }

            boolean advance(long budgetNanos) {
                if (done()) return true;
                long clampedBudget = Math.min(Long.MAX_VALUE / 4L, Math.max(0L, budgetNanos));
                long deadline = System.nanoTime() + clampedBudget;
                boolean stepped = false;
                while (!done() && (!stepped || System.nanoTime() - deadline <= 0L)) {
                    stepped = true;
                    int type = order[phase];
                    if (type == 0) {
                        if (advanceMain(deadline)) phase++;
                    } else if (type == 1) {
                        if (advanceContainers(deadline)) phase++;
                    } else {
                        if (advanceMe(deadline)) phase++;
                    }
                }
                return done();
            }

            private boolean advanceMain(long deadline) {
                if (!settings.main || nativeSources && !HologramMaterialSources.mainInventoryEnabled(player))
                    return true;
                boolean stepped = false;
                while (mainSlot < player.inventory.mainInventory.length && result.size() < maximum
                    && (!stepped || System.nanoTime() - deadline <= 0L)) {
                    stepped = true;
                    int slot = mainSlot++;
                    if (slot != protectedSlot) addChoice(result, seen, player.inventory.mainInventory[slot]);
                }
                return mainSlot >= player.inventory.mainInventory.length || result.size() >= maximum;
            }

            private boolean advanceContainers(long deadline) {
                if (!settings.containers) return true;
                if (inventories == null) inventories = discoverContainers(null);
                boolean steppedDirect = false;
                while (!directDone && result.size() < maximum
                    && (!steppedDirect || System.nanoTime() - deadline <= 0L)) {
                    steppedDirect = true;
                    if (directStacks == null) {
                        if (directGroup >= inventories.size()) {
                            directDone = true;
                            break;
                        }
                        var inventory = inventories.get(directGroup++).inventory;
                        if (inventory == null || inventory.main) continue;
                        directStacks = inventory.inventory.iterator();
                    }
                    if (directStacks.hasNext()) {
                        ItemStack stack = directStacks.next();
                        if (!protectedStack(stack)) addChoice(result, seen, stack);
                    } else {
                        directStacks = null;
                    }
                }
                if (!directDone) return result.size() >= maximum;
                boolean steppedContainers = false;
                while (containerGroup < inventories.size() && result.size() < maximum
                    && (!steppedContainers || System.nanoTime() - deadline <= 0L)) {
                    steppedContainers = true;
                    InventoryContainers group = inventories.get(containerGroup);
                    if (containerIndex >= group.candidates.size()) {
                        containerGroup++;
                        containerIndex = 0;
                        continue;
                    }
                    Container container = group.candidates.get(containerIndex);
                    if (!container.current(player, group.inventory) || !container.adapter.isAPIImplemented(APIType.MAIN)
                        || !container.adapter.isValidSource(container.source, player)) {
                        containerIndex++;
                        continue;
                    }
                    int before = result.size();
                    timedTakeFromStack(
                        container.adapter,
                        stack -> placeable(stack) && !seen.contains(HologramValues.lookupKey(stack)),
                        true,
                        1,
                        (stack, number) -> {
                            if (number > 0 && result.size() < maximum) addChoice(result, seen, stack);
                        },
                        container.source,
                        null,
                        player);
                    if (result.size() == before) containerIndex++;
                }
                return containerGroup >= inventories.size() || result.size() >= maximum;
            }

            private boolean advanceMe(long deadline) {
                if (!browseMe || !settings.me || !terminalAvailable()) return true;
                if (meEntries == null) {
                    meMonitor = terminal.getItemInventory();
                    if (meMonitor == null) return true;
                    meEntries = java.util.Arrays.asList(
                        meMonitor.getStorageList()
                            .toArray(new IAEItemStack[0]))
                        .iterator();
                }
                boolean stepped = false;
                while (meEntries.hasNext() && result.size() < maximum
                    && (!stepped || System.nanoTime() - deadline <= 0L)) {
                    stepped = true;
                    IAEItemStack entry = meEntries.next();
                    if (entry == null || entry.getStackSize() <= 0) continue;
                    ItemStack sample = entry.getItemStack();
                    if (!placeable(sample) || seen.contains(HologramValues.lookupKey(sample))) continue;
                    IAEItemStack request = entry.copy();
                    request.setStackSize(1);
                    if (terminalAvailable() && timedPoweredExtraction(
                        energySource(null),
                        meMonitor,
                        request,
                        new PlayerSource(player, terminal),
                        Actionable.SIMULATE) != null) addChoice(result, seen, sample);
                }
                return !meEntries.hasNext() || result.size() >= maximum;
            }
        }

        @Override
        public Map<ItemStack, Integer> take(Predicate<ItemStack> predicate, boolean simulate, int count) {
            return take(predicate, null, simulate, count, null);
        }

        @Override
        public boolean takeOne(ItemStack stack, boolean simulate) {
            requireOne(stack);
            return exact(stack, simulate, null);
        }

        @Override
        public boolean takeAll(ItemStack stack, boolean simulate) {
            return exact(stack, simulate, null);
        }

        private boolean exact(ItemStack stack, boolean simulate, Transaction transaction) {
            if (stack == null || stack.getItem() == null || stack.stackSize < 1) return false;
            Predicate<ItemStack> predicate = paymentPredicate(stack);
            if (simulate) return count(stack, stack.stackSize) >= stack.stackSize;
            // Standalone multi-item IItemSource calls retain their all-or-nothing preflight. Actions already simulated.
            if (transaction == null && stack.stackSize > 1 && count(stack, stack.stackSize) < stack.stackSize)
                return false;
            if (transaction != null) transaction.checkGuard();
            int kind = HologramGtswnPlacementMaterials.supplyKind(stack);
            int prepaid = kind < 0 ? 0
                : Math.min(stack.stackSize, HologramGtswnPlacementMaterials.supplyCount(player, kind));
            if (prepaid > 0) {
                HologramGtswnPlacementMaterials
                    .setSupply(player, kind, HologramGtswnPlacementMaterials.supplyCount(player, kind) - prepaid);
                if (transaction != null) {
                    transaction.external().terminalSupplies[kind] += prepaid;
                    transaction.external().terminalSupplyReferences[kind] = stack.copy();
                    transaction.paymentChanged();
                }
            }
            int remaining = stack.stackSize - prepaid;
            return remaining == 0 || amount(take(predicate, stack, false, remaining, transaction)) == remaining;
        }

        private boolean fuzzyOne(ItemStack stack, boolean simulate, Transaction transaction) {
            requireOne(stack);
            if (HologramRecovery.hasSeal(stack)) return exact(stack, simulate, transaction);
            Predicate<ItemStack> predicate = shellPredicate(stack);
            // A null exact sample is essential: AE must extract the actual matching tag, and the refund ledger
            // must record that actual identity. Exact-only container APIs cannot impersonate fuzzy support.
            return amount(take(predicate, null, simulate, 1, transaction, stack, true)) == 1;
        }

        private Map<ItemStack, Integer> take(Predicate<ItemStack> predicate, ItemStack exact, boolean simulate,
            int count, Transaction transaction) {
            return take(predicate, exact, simulate, count, transaction, exact, false);
        }

        private Map<ItemStack, Integer> take(Predicate<ItemStack> predicate, ItemStack exact, boolean simulate,
            int count, Transaction transaction, ItemStack hint, boolean fuzzy) {
            Map<ItemStack, Integer> result = new LinkedHashMap<>();
            // Anonymous predicates retain the construction batch budget. Explicit exact identities can pay
            // large GT inventory slots through one bounded adapter call without millions of takeOne calls.
            if (predicate == null || count < 1 || !simulate && exact == null && count > 4096) return result;
            // A reviewed relocated card keeps its exact item/meta and other NBT, but must enumerate the
            // actual coordinate variant. Never send a synthetic payment marker to an AE exact extractor.
            ItemStack nativeExact = coordinatePayment(exact) || HologramGtswnPlacementMaterials.supplyKind(exact) >= 0
                ? null
                : exact;
            int[] order = settings.priority == 1 ? new int[] { 1, 0, 2 }
                : settings.priority == 2 ? new int[] { 2, 0, 1 } : new int[] { 0, 1, 2 };
            HologramMaterialReservations.Selection allocation = transaction == null
                || transaction.protectedAssets == null
                || reservations == null
                || !fuzzy && !coordinatePayment(hint) ? null
                    : reservations.selection(transaction.currentAssets, hint, fuzzy);
            try {
                for (int type : order) {
                    if (!simulate && transaction != null) transaction.checkGuard();
                    int remaining = count - amount(result);
                    if (remaining <= 0) break;
                    if (type == 0 && settings.main)
                        fromMain(predicate, simulate, remaining, result, allocation, transaction);
                    else if (type == 1 && settings.containers)
                        fromContainers(predicate, nativeExact, simulate, remaining, result, transaction, allocation);
                    else if (type == 2 && settings.me)
                        fromMe(predicate, nativeExact, simulate, remaining, result, transaction, hint, allocation);
                    if (!simulate && transaction != null) transaction.checkGuard();
                }
            } finally {
                if (!simulate && reservations != null) for (Map.Entry<ItemStack, Integer> entry : result.entrySet())
                    reservations.extracted(entry.getKey(), entry.getValue());
            }
            if (!simulate) player.inventory.markDirty();
            return result;
        }

        private void fromMain(Predicate<ItemStack> predicate, boolean simulate, int count,
            Map<ItemStack, Integer> result) {
            fromMain(predicate, simulate, count, result, null);
        }

        private void fromMain(Predicate<ItemStack> predicate, boolean simulate, int count,
            Map<ItemStack, Integer> result, HologramMaterialReservations.Selection allocation) {
            fromMain(predicate, simulate, count, result, allocation, null);
        }

        private void fromMain(Predicate<ItemStack> predicate, boolean simulate, int count,
            Map<ItemStack, Integer> result, HologramMaterialReservations.Selection allocation,
            Transaction transaction) {
            if (nativeSources && !HologramMaterialSources.mainInventoryEnabled(player)) return;
            Iterable<ItemStack> inventory = HologramMaterialSources
                .filtered(HologramMaterialSources.mainInventory(player), stack -> !protectedStack(stack));
            if (!simulate && transaction != null) transaction.checkGuard();
            try {
                takeNativeInventory(inventory, stack -> {
                    if (!predicate.test(stack)) return false;
                    if (!simulate && transaction != null) transaction.watchLocal(stack);
                    return true;
                }, simulate, count, result, allocation);
            } finally {
                if (!simulate && transaction != null) transaction.observeLocal();
            }
            if (!simulate && transaction != null) transaction.checkGuard();
        }

        private void takeNativeInventory(Iterable<ItemStack> inventory, Predicate<ItemStack> predicate,
            boolean simulate, int count, Map<ItemStack, Integer> result,
            HologramMaterialReservations.Selection allocation) {
            boolean guarded = allocation != null && allocation.guarded;
            java.util.Set<HologramBlueprintResources.ExactKey> attempted = guarded ? new java.util.HashSet<>()
                : Collections.emptySet();
            do {
                Predicate<ItemStack> selected = predicate;
                int permitted = count;
                if (guarded) {
                    Map<ItemStack, Integer> probe = InventoryUtility.takeFromInventory(
                        inventory,
                        stack -> predicate.test(stack) && !attempted.contains(HologramValues.lookupKey(stack)),
                        true,
                        1,
                        false);
                    if (probe.isEmpty()) return;
                    ItemStack identity = probe.keySet()
                        .iterator()
                        .next();
                    HologramBlueprintResources.ExactKey key = HologramValues.stackKey(identity);
                    attempted.add(key);
                    permitted = (int) allocation.allowance(identity, count);
                    selected = stack -> key.matches(stack) && predicate.test(stack);
                }
                if (permitted > 0) {
                    Map<ItemStack, Integer> extracted = InventoryUtility
                        .takeFromInventory(inventory, selected, simulate, permitted, false);
                    for (Map.Entry<ItemStack, Integer> entry : extracted.entrySet()) {
                        add(result, entry.getKey(), entry.getValue());
                        if (allocation != null) allocation.extracted(entry.getKey(), entry.getValue());
                        count -= entry.getValue();
                    }
                }
            } while (count > 0 && guarded && attempted.size() < 96);
        }

        private void fromContainers(Predicate<ItemStack> predicate, ItemStack exact, boolean simulate, int count,
            Map<ItemStack, Integer> result, Transaction transaction) {
            fromContainers(predicate, exact, simulate, count, result, transaction, null);
        }

        private long fromContainers(Predicate<ItemStack> predicate, ItemStack exact, boolean simulate, long requested,
            Map<ItemStack, Integer> accumulated, Transaction transaction,
            HologramMaterialReservations.Selection allocation) {
            if (requested <= 0) return 0;
            long remaining = requested;
            var inventories = discoverContainers(simulate ? null : transaction);
            java.util.Set<ItemStack> direct = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            for (InventoryContainers group : inventories) {
                var inventory = group.inventory;
                if (inventory != null && !inventory.main) {
                    var result = accumulated == null ? new LinkedHashMap<ItemStack, Integer>() : accumulated;
                    int before = amount(result);
                    fromNativeInventory(
                        inventory,
                        predicate,
                        simulate,
                        (int) Math.min(Integer.MAX_VALUE, remaining),
                        result,
                        transaction,
                        allocation,
                        direct);
                    remaining -= amount(result) - before;
                    if (remaining <= 0) return requested;
                }
                for (Container container : group.candidates) {
                    if (!simulate && transaction != null) transaction.checkGuard();
                    boolean current = container.current(player, inventory);
                    if (!simulate && transaction != null) transaction.checkGuard();
                    if (!current) continue;
                    boolean valid = container.adapter.isValidSource(container.source, player);
                    if (!simulate && transaction != null) transaction.checkGuard();
                    if (!valid) continue;
                    // Each distinct native adapter accepts one int-sized SIMULATE request. Sum its
                    // returned evidence into the long quote without ever simulating the same stock twice.
                    int count = (int) Math.min(Integer.MAX_VALUE, remaining);
                    var result = accumulated == null ? new LinkedHashMap<ItemStack, Integer>() : accumulated;
                    final int before = amount(result);
                    final int requestedCount = count;
                    final Container source = container;
                    final ItemStack beforeSource = simulate || transaction != null && transaction.sparseLocal ? null
                        : container.source.copy();
                    // MAIN reports actual stack identities as they are extracted, including before a thrown exception.
                    InventoryUtility.ItemStackCounter counter = (stack, number) -> {
                        if (number == 0) return;
                        if (number < 0 || number > requestedCount - (amount(result) - before)
                            || stack == null
                            || stack.getItem() == null
                            || !predicate.test(stack))
                            throw new IllegalStateException("Native container returned invalid material evidence");
                        add(result, stack, number);
                        if (allocation != null) allocation.extracted(stack, number);
                        if (!simulate && transaction != null) {
                            transaction.external().containerItems.add(copy(stack, number));
                            transaction.paymentChanged();
                        }
                    };
                    Transaction extraction = simulate ? null : transaction;
                    boolean invoked = false;
                    try {
                        ItemStack supplied = container.source;
                        boolean mainApi = container.adapter.isAPIImplemented(APIType.MAIN);
                        if (extraction != null) extraction.checkGuard();
                        if (allocation != null && allocation.guarded && mainApi) {
                            java.util.Set<HologramBlueprintResources.ExactKey> attempted = new java.util.HashSet<>();
                            while (amount(result) - before < count && attempted.size() < 96) {
                                ItemStack[] choice = { null };
                                if (extraction != null) extraction.checkGuard();
                                timedTakeFromStack(
                                    container.adapter,
                                    candidate -> predicate.test(candidate)
                                        && !attempted.contains(HologramValues.lookupKey(candidate))
                                        && allocation.allowance(candidate, 1) > 0,
                                    true,
                                    1,
                                    (candidate, number) -> {
                                        if (number > 0 && choice[0] == null) choice[0] = candidate.copy();
                                    },
                                    supplied,
                                    null,
                                    player);
                                if (extraction != null) extraction.checkGuard();
                                if (choice[0] == null) break;
                                HologramBlueprintResources.ExactKey identity = HologramValues.stackKey(choice[0]);
                                attempted.add(identity);
                                int permitted = (int) allocation
                                    .allowance(choice[0], count - (amount(result) - before));
                                if (permitted <= 0) continue;
                                ItemStack request = copy(choice[0], permitted);
                                if (extraction != null) {
                                    extraction.checkGuard();
                                    if (!invoked) extraction.requestedContainer(exact, count, supplied);
                                }
                                invoked = true;
                                timedTakeFromStack(
                                    container.adapter,
                                    candidate -> identity.matches(candidate),
                                    simulate,
                                    permitted,
                                    counter,
                                    supplied,
                                    request,
                                    player);
                                if (extraction != null) extraction.checkGuard();
                            }
                        } else if (mainApi) {
                            ItemStack request = exact == null ? null : copy(exact, count);
                            if (extraction != null) extraction.requestedContainer(exact, count, supplied);
                            invoked = true;
                            timedTakeFromStack(
                                container.adapter,
                                predicate,
                                simulate,
                                count,
                                counter,
                                supplied,
                                request,
                                player);
                        } else if (exact != null && container.adapter.isAPIImplemented(APIType.EXTRACT_ONE_STACK)) {
                            ItemStack request = copy(exact, count);
                            if (extraction != null) extraction.requestedContainer(exact, count, supplied);
                            invoked = true;
                            int taken = container.adapter.getItem(supplied, request, simulate, player);
                            if (taken > 0) counter.add(exact, taken);
                        } else if (extraction != null) extraction.checkGuard();
                    } finally {
                        if (invoked && extraction != null
                            && !extraction.sparseLocal
                            && source.slot >= 0
                            && (amount(result) > before
                                || !ItemStack.areItemStacksEqual(beforeSource, source.source))) {
                            extraction.external().containerStates.put(source.slot, source.source.copy());
                            extraction.paymentChanged();
                        }
                        if (invoked && !simulate && inventory != null && !inventory.main) {
                            if (extraction != null) extraction.checkGuard();
                            inventory.markDirty();
                            if (extraction != null) extraction.checkGuard();
                        }
                    }
                    if (invoked && extraction != null) extraction.acknowledged();
                    remaining -= amount(result) - before;
                    if (remaining <= 0) return requested;
                }
            }
            return requested - remaining;
        }

        private void fromNativeInventory(NativeInventory inventory, Predicate<ItemStack> predicate, boolean simulate,
            int count, Map<ItemStack, Integer> result, Transaction transaction,
            HologramMaterialReservations.Selection allocation, java.util.Set<ItemStack> seen) {
            if (count <= 0) return;
            java.util.Set<ItemStack> allowed = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
            for (ItemStack stack : inventory.inventory) {
                if (stack == null || protectedStack(stack) || !seen.add(stack)) continue;
                boolean main = false;
                for (ItemStack carried : player.inventory.mainInventory) if (carried == stack) main = true;
                if (!main) allowed.add(stack);
            }
            if (allowed.isEmpty()) return;
            Iterable<ItemStack> selected = HologramMaterialSources.filtered(inventory.inventory, allowed::contains);
            Map<ItemStack, Integer> extracted = new LinkedHashMap<>();
            if (!simulate && transaction != null) transaction.requestedInventory(count);
            takeNativeInventory(selected, predicate, simulate, count, extracted, allocation);
            for (Map.Entry<ItemStack, Integer> entry : extracted.entrySet()) {
                add(result, entry.getKey(), entry.getValue());
                if (!simulate && transaction != null) {
                    transaction.external().containerItems.add(copy(entry.getKey(), entry.getValue()));
                    transaction.paymentChanged();
                }
            }
            if (!simulate) {
                if (transaction != null) transaction.checkGuard();
                if (!extracted.isEmpty()) inventory.markDirty();
                if (transaction != null) transaction.acknowledged();
            }
        }

        private boolean terminalAvailable() {
            if (terminal == null) return false;
            if (!java.util.Objects.equals(terminalKey, terminalHandler.getEncryptionKey(terminalStack))
                || terminalInfiniteRange != terminalHandler.hasInfinityRange(terminalStack)
                || terminalInfinitePower != terminalHandler.hasInfinityPower(terminalStack)) return false;
            // A cached GUI object must never keep access after the carried terminal is removed.
            if (!HologramCarriedTerminals.contains(player, terminalStack)) return false;
            long tick = player.worldObj.getTotalWorldTime();
            if (terminalUnavailableTick == tick) return false;
            if (!terminal.rangeCheck()) {
                if (terminalRefreshTick == tick) {
                    terminalUnavailableTick = tick;
                    return false;
                }
                terminalRefreshTick = tick;
                // Native rangeCheck keeps a previous WAP even when a different WAP now covers the player.
                terminal = new WirelessTerminalGuiObject(
                    terminalHandler,
                    terminalStack,
                    player,
                    player.worldObj,
                    -1,
                    0,
                    0);
                if (!terminal.rangeCheck()) {
                    terminalUnavailableTick = tick;
                    return false;
                }
            }
            return terminal.getActionableNode() != null;
        }

        /** A crafting order must use the same carried, range-checked terminal and the player's AE permissions. */
        IGrid craftingGrid() {
            if (!settings.me || !terminalAvailable()
                || !terminal.getActionableNode()
                    .isActive()
                || !terminalInfinitePower && !terminalHandler.hasPower(player, 0.5, terminalStack)) return null;
            IGrid grid = terminal.getActionableNode()
                .getGrid();
            if (grid == null) return null;
            ISecurityGrid security = grid.getCache(ISecurityGrid.class);
            return security != null && security.hasPermission(player, SecurityPermissions.CRAFT)
                && security.hasPermission(player, SecurityPermissions.EXTRACT) ? grid : null;
        }

        PlayerSource craftingSource() {
            return craftingGrid() == null ? null : new PlayerSource(player, terminal);
        }

        /** Server-only reconnect hint. It does not authorize exposing orders to other players. */
        String craftingTerminalIdentity() {
            IGrid grid = craftingGrid();
            return grid != null && terminal.getGrid() == grid && terminalKey != null ? terminalKey : "";
        }

        /** Same network as the actual order. An unavailable security grid can grant permissions by default. */
        String craftingNetwork() {
            IGrid grid = craftingGrid();
            if (grid == null || terminal.getGrid() != grid) return "";
            ISecurityGrid security = grid.getCache(ISecurityGrid.class);
            if (!security.isAvailable() || security.getOwner() < 0) return "";
            return security.getOwner() + "_" + Long.parseLong(terminalKey);
        }

        appeng.api.networking.IGridNode craftingNode() {
            return craftingGrid() == null ? null : terminal.getActionableNode();
        }

        private static List<IAEItemStack> materialRequests(IMEMonitor<IAEItemStack> monitor,
            Predicate<ItemStack> predicate, ItemStack exact, ItemStack hint) {
            if (exact != null) return Collections.singletonList(AEItemStack.create(exact));
            List<IAEItemStack> requests = new ArrayList<>();
            java.util.Set<HologramBlueprintResources.ExactKey> unique = new java.util.HashSet<>();
            for (IAEItemStack entry : hint == null ? monitor.getStorageList()
                : monitor.getStorageList()
                    .findFuzzy(AEItemStack.create(hint), FuzzyMode.IGNORE_ALL))
                if (entry.getStackSize() > 0 && predicate.test(entry.getItemStack())
                    && unique.add(HologramValues.stackKey(entry.getItemStack()))) requests.add(entry.copy());
            return requests;
        }

        private void fromMe(Predicate<ItemStack> predicate, ItemStack exact, boolean simulate, int count,
            Map<ItemStack, Integer> result, Transaction transaction, ItemStack hint,
            HologramMaterialReservations.Selection allocation) {
            if (!terminalAvailable()) return;
            IMEMonitor<IAEItemStack> monitor = terminal.getItemInventory();
            if (monitor == null) return;
            PlayerSource action = new PlayerSource(player, terminal);
            for (IAEItemStack request : materialRequests(monitor, predicate, exact, hint)) {
                if (count <= 0 || !terminalAvailable()) break;
                int permitted = allocation == null ? count : (int) allocation.allowance(request.getItemStack(), count);
                if (permitted <= 0) continue;
                request.setStackSize(permitted);
                IAEItemStack extracted;
                try {
                    if (simulate) extracted = timedPoweredExtraction(
                        energySource(transaction),
                        monitor,
                        request,
                        action,
                        Actionable.SIMULATE);
                    else {
                        int offered = poweredCount(request);
                        if (offered <= 0) continue;
                        request.setStackSize(offered);
                        extracted = transaction == null
                            ? timedExtractItems(monitor, request, Actionable.MODULATE, action)
                            : transaction.extract(
                                "item",
                                request,
                                () -> timedExtractItems(monitor, request, Actionable.MODULATE, action));
                        // Record the actual extraction before energy charging, which may throw in an adapter.
                        if (extracted != null && extracted.getStackSize() > 0) {
                            if (transaction != null) {
                                transaction.extractedItem(extracted);
                            }
                            charge(extracted.getStackSize(), extracted.getAmountPerUnit(), transaction);
                            Stats.ItemsExtracted.addToPlayer(player, clampInt(extracted.getStackSize()));
                        }
                    }
                } finally {
                    if (!simulate && transaction != null && terminalSlot >= 0) {
                        transaction.terminalSlot = terminalSlot;
                        transaction.terminalState = terminalStack.copy();
                        transaction.paymentChanged();
                    }
                }
                if (extracted == null || extracted.getStackSize() <= 0) {
                    if (!simulate && transaction != null) transaction.acknowledged();
                    continue;
                }
                int taken = clampInt(extracted.getStackSize());
                add(result, extracted.getItemStack(), taken);
                if (allocation != null) allocation.extracted(extracted.getItemStack(), taken);
                count -= taken;
            }
        }

        private int poweredCount(IAEItemStack stack) {
            double available = networkPower(
                transferUnits(stack.getStackSize(), stack.getAmountPerUnit()),
                Actionable.SIMULATE,
                PowerMultiplier.CONFIG,
                null);
            return (int) Math.min(stack.getStackSize(), (long) (available * stack.getAmountPerUnit() + 0.9));
        }

        private void charge(long items, int amountPerUnit, Transaction transaction) {
            networkPower(transferUnits(items, amountPerUnit), Actionable.MODULATE, PowerMultiplier.CONFIG, transaction);
        }

        private IEnergySource energySource(Transaction transaction) {
            return (amount, mode, multiplier) -> networkPower(amount, mode, multiplier, transaction);
        }

        /**
         * Material transfer fees and cache restoration share real banks; the carried terminal supplies identity only.
         */
        private double networkPower(double amount, Actionable mode, PowerMultiplier multiplier,
            Transaction transaction) {
            if (!Double.isFinite(amount) || amount <= 0) return 0;
            double physical = multiplier.multiply(amount);
            if (!Double.isFinite(physical) || physical <= 0) return 0;
            if (mode == Actionable.SIMULATE)
                return multiplier.divide(HologramEnergyNetwork.transferCapacity(player, terminalKey, physical));
            if (transaction == null) {
                if (!HologramEnergyNetwork.payTransfer(player, terminalKey, physical)) throw new IllegalStateException(
                    "Authenticated network energy is insufficient for material transfer");
                return amount;
            }
            HologramEnergyNetwork bank = new HologramEnergyNetwork(player, terminalKey);
            HologramEnergy.Demand demand = new HologramEnergy.Demand();
            demand.ae = BigDecimal.valueOf(physical);
            HologramEnergy.Quote quote = HologramEnergy.quote(demand, bank);
            transaction.checkGuard();
            HologramEnergy.Receipt receipt = quote.consume();
            if (receipt == null)
                throw new IllegalStateException("Authenticated network energy is insufficient for material transfer");
            transaction.external().cachedEnergyReceipts.add(receipt);
            transaction.paymentChanged();
            transaction.checkGuard();
            return amount;
        }

        /** Update the known remainder before charging so later failures cannot refund already inserted items. */
        private void returnToMe(ItemStack stack, NBTTagCompound receipt) {
            returnToMe(stack, receipt, null, null);
        }

        private int returnToMe(ItemStack stack, NBTTagCompound receipt, IntConsumer beforeInjection,
            IntConsumer confirmedInjection) {
            if (receipt.hasKey(RECOVERY_UNCERTAIN)) throw new IllegalStateException("AE 注入结果未确认，回收记录已保留，需核查后再交付");
            if (!settings.me || !terminalAvailable()) return 0;
            IMEMonitor<IAEItemStack> monitor = terminal.getItemInventory();
            if (monitor == null) return 0;
            IAEItemStack offered = AEItemStack.create(stack);
            int count = poweredCount(offered);
            if (count <= 0) return 0;
            offered.setStackSize(count);
            if (beforeInjection != null) beforeInjection.accept(count);
            int inserted = refundItem(
                stack,
                offered,
                receipt,
                request -> monitor.injectItems(request, Actionable.MODULATE, new PlayerSource(player, terminal)));
            if (confirmedInjection != null) confirmedInjection.accept(inserted);
            if (inserted > 0) {
                charge(inserted, offered.getAmountPerUnit(), null);
                Stats.ItemsInserted.addToPlayer(player, inserted);
            }
            return inserted;
        }

        /** Called on the refund context, whose enabled sources are independent of the debit settings. */
        String prepaidMeDestination(String preferredKey) {
            refreshTerminal(
                preferredKey == null || preferredKey.isEmpty() ? null : preferredKey,
                SecurityPermissions.INJECT);
            return terminalAvailable() && terminal.getItemInventory() != null ? terminalKey : "";
        }

        int returnPrepaidMe(String source, ItemStack stack, NBTTagCompound receipt, IntConsumer beforeInjection,
            IntConsumer confirmedInjection) {
            if (source == null || source.isEmpty() || !source.equals(terminalKey)) return 0;
            return returnToMe(stack, receipt, beforeInjection, confirmedInjection);
        }

        List<ItemStack> prepaidBackpackDestinations() {
            return recoveryBackpacks();
        }

        int returnPrepaidMain(ItemStack stack, NBTTagCompound receipt, boolean legacyDurable) {
            int before = stack.stackSize;
            insertRecovery(
                player.inventory.mainInventory,
                protectedSlot,
                player.inventory.getInventoryStackLimit(),
                stack);
            if (before != stack.stackSize) {
                if (legacyDurable) saveLegacyPrepaidMainInventory();
                else syncPrepaidMainInventory();
            }
            receipt.setInteger(RECOVERY_COUNT, stack.stackSize);
            return before - stack.stackSize;
        }

        private void syncPrepaidMainInventory() {
            player.inventory.markDirty();
            if (player.inventoryContainer != null) player.inventoryContainer.detectAndSendChanges();
        }

        /** Existing durable receipts must retain the original player-save confirmation contract. */
        private void saveLegacyPrepaidMainInventory() {
            player.inventory.markDirty();
            var save = player.worldObj.getSaveHandler();
            // Detached regression worlds redirect the journal and deliberately hold inventory only in memory.
            if (save == null && HologramConstructionJournal.STORAGE_ROOT.get() != null) return;
            if (save == null || !(save.getSaveHandler() instanceof SaveHandler nativeSave))
                throw new IllegalStateException("Native prepaid player save is unavailable");
            NBTTagList expected = player.inventory.writeToNBT(new NBTTagList());
            nativeSave.writePlayerData(player);
            NBTTagCompound saved = nativeSave.getPlayerNBT(player);
            if (saved == null || !expected.equals(saved.getTag("Inventory")))
                throw new IllegalStateException("Native player save did not confirm the prepaid inventory");
            MinecraftServer server = MinecraftServer.getServer();
            if (server == null || !player.getCommandSenderName()
                .equals(server.getServerOwner())) return;
            // The integrated owner reloads level.dat's Player entry before the separate playerdata file.
            WorldServer overworld = server.worldServerForDimension(0);
            if (overworld == null) throw new IllegalStateException("Integrated prepaid player save is unavailable");
            var worldSave = overworld.getSaveHandler();
            NBTTagCompound host = new NBTTagCompound();
            player.writeToNBT(host);
            worldSave.saveWorldInfoWithPlayer(overworld.getWorldInfo(), host);
            try (InputStream input = Files.newInputStream(
                worldSave.getWorldDirectory()
                    .toPath()
                    .resolve("level.dat"))) {
                NBTTagCompound written = CompressedStreamTools.readCompressed(input)
                    .getCompoundTag("Data")
                    .getCompoundTag("Player");
                if (!expected.equals(written.getTag("Inventory")))
                    throw new IOException("Integrated owner save did not confirm the prepaid inventory");
            } catch (IOException failure) {
                throw new IllegalStateException("Cannot confirm integrated prepaid owner save", failure);
            }
        }

        private void requireDemolitionMe() {
            if (!settings.me || !terminalAvailable()) throw new IllegalStateException("所选 AE 终端不可访问");
            IGridNode node = terminal.getActionableNode();
            if (node == null || !node.isActive()) throw new IllegalStateException("所选 AE 网络未运行或未供电");
            IGrid grid = node.getGrid();
            ISecurityGrid security = grid == null ? null : grid.getCache(ISecurityGrid.class);
            if (security == null || !security.hasPermission(player, SecurityPermissions.INJECT))
                throw new IllegalStateException("没有向所选 AE 网络存入物品的权限");
            if (!terminalInfinitePower && !terminalHandler.hasPower(player, 0.5, terminalStack))
                throw new IllegalStateException("所选 AE 终端电量不足");
            if (terminal.getItemInventory() == null) throw new IllegalStateException("所选 AE 物品存储不可用");
        }

        /** Readiness failures are distinct from a usable destination's capacity overflow. */
        void requireDemolitionDestination(int destination) {
            if (destination == 2) {
                if (recoveryBackpacks().isEmpty())
                    throw new IllegalStateException("Selected Backpack recovery destination is unavailable");
                return;
            }
            if (destination != 1) return;
            requireDemolitionMe();
            if (networkPower(1, Actionable.SIMULATE, PowerMultiplier.CONFIG, null) < 1)
                throw new IllegalStateException("所选 AE 回收的传输电量不足");
        }

        /** The native providers decide which carried inventories are accessible; UUID aliases share one save. */
        private List<ItemStack> recoveryBackpacks() {
            List<ItemStack> result = new ArrayList<>();
            ItemStackExtractor adapter = HologramBackpackMaterials.adapter();
            if (adapter == null) return result;
            java.util.Set<String> ids = new java.util.HashSet<>();
            List<Iterable<ItemStack>> inventories = new ArrayList<>();
            if (nativeSources) {
                for (var provider : nativeProviders()) {
                    NativeInventory inventory = new NativeInventory(provider, player);
                    if (inventory.inventory != null) inventories.add(inventory.inventory);
                }
            } else inventories.add(HologramMaterialSources.mainInventory(player));
            for (Iterable<ItemStack> inventory : inventories) for (ItemStack source : inventory) {
                String id = HologramBackpackMaterials.identity(source);
                if (!id.isEmpty() && !protectedStack(source) && ids.add(id) && adapter.isValidSource(source, player))
                    result.add(source);
            }
            return result;
        }

        private void deliverToBackpacks(ItemStack stack, NBTTagCompound receipt) {
            if (receipt.hasKey(RECOVERY_UNCERTAIN))
                throw new IllegalStateException("Backpack insertion result is unresolved; retain recovery evidence");
            List<ItemStack> destinations = recoveryBackpacks();
            if (destinations.isEmpty())
                throw new IllegalStateException("Selected Backpack recovery destination is unavailable");
            for (ItemStack source : destinations) {
                if (stack.stackSize <= 0) break;
                // A save may have succeeded before an external callback throws. Never replay that offered amount.
                setRecoveryUncertain(receipt, stack.stackSize);
                int remaining = HologramBackpackMaterials.insert(source, player, stack);
                stack.stackSize = remaining;
                receipt.setInteger(RECOVERY_COUNT, remaining);
                setRecoveryUncertain(receipt, 0);
            }
        }

        private DemolitionItemAccess demolitionMe() {
            return new DemolitionItemAccess() {

                @Override
                public void requireAvailable() {
                    requireDemolitionMe();
                }

                @Override
                public IAEItemStack create(ItemStack stack) {
                    return AEItemStack.create(stack);
                }

                @Override
                public int poweredCount(IAEItemStack stack) {
                    return Context.this.poweredCount(stack);
                }

                @Override
                public IAEItemStack inject(IAEItemStack stack, Actionable mode) {
                    return terminal.getItemInventory()
                        .injectItems(stack, mode, new PlayerSource(player, terminal));
                }

                @Override
                public void charge(int amount, int unit) {
                    Context.this.charge(amount, unit, null);
                    Stats.ItemsInserted.addToPlayer(player, amount);
                }
            };
        }

        /** Identity-only scope fence. Provider access still authenticates on each native extraction. */
        boolean scopedSelected(EntityPlayerMP actor, Settings exactSettings, int slot) {
            return player == actor && actor.worldObj == recoveryWorld
                && settings == exactSettings
                && protectedSlot == slot;
        }

        boolean scopedMain(EntityPlayerMP actor, Settings exactSettings, int slot) {
            return actor == player && actor.worldObj == recoveryWorld
                && exactSettings == settings
                && slot == protectedSlot
                && settings.main
                && !settings.containers
                && !settings.me
                && terminal == null
                && terminalStack == null;
        }

        /** Must follow the service's main inventory snapshot restore, before returning fallback materials. */
        public void afterInventoryRestore() {
            if (reservations != null) reservations.invalidateStock();
            for (Map.Entry<Integer, ItemStack> entry : retainedContainers.entrySet())
                player.inventory.mainInventory[entry.getKey()] = entry.getValue()
                    .copy();
            retainedContainers.clear();
            refreshTerminal();
            flushRecovery();
        }

        /** Enqueue only committed world drops. Delivery must never trigger a world/inventory rollback. */
        public void recoverWorld(List<ItemStack> stacks) {
            for (ItemStack stack : stacks) if (stack != null && stack.stackSize > 0) {
                if (settings.recoveryDestination != 2) recover(stack.copy(), settings.recoveryDestination == 1);
                else {
                    NBTTagCompound entry = itemReceipt(stack);
                    entry.setInteger(DEMOLITION_DESTINATION, 2);
                    enqueueRecovery(entry);
                }
            }
        }

        /** Compatibility entrypoint: committed drops retain AE, backpack, then feet delivery. */
        public void recoverWorldAtPlayer(List<ItemStack> stacks) {
            recoverWorldAtPlayer(stacks, -1);
        }

        /** Explicit demolition destinations never fall through to the other inventory. */
        public void recoverWorldAtPlayer(List<ItemStack> stacks, int destination) {
            requireRecoveryDestination(destination);
            for (ItemStack stack : stacks) if (stack != null && stack.stackSize > 0) {
                enqueueRecovery(worldDropReceipt(stack, destination));
            }
        }

        void recoverFormedDrops(List<ItemStack> stacks, int destination) {
            requireRecoveryDestination(destination);
            NBTTagCompound owner = HologramConstructionJournal.owner(player);
            NBTTagList stored = recoveryQueue(owner);
            // These drops are already grouped. Transfer all native item records before sizing or delivery callbacks.
            // The existing incremental index starts at this suffix and preserves any older indexed receipts.
            for (ItemStack stack : stacks) if (stack != null && stack.stackSize > 0) {
                NBTTagCompound entry = worldDropReceipt(stack, destination);
                entry.setBoolean(RECOVERY_VERIFY_DROP, true);
                if (!owner.hasKey(RECOVERY_SCAN, 3)) owner.setInteger(RECOVERY_SCAN, stored.tagCount());
                stored.appendTag(entry);
            }
        }

        private static NBTTagCompound worldDropReceipt(ItemStack stack, int destination) {
            NBTTagCompound entry = itemReceipt(stack);
            entry.setBoolean(RECOVERY_ME, true);
            entry.setBoolean(RECOVERY_DROP, true);
            if (destination >= 0) entry.setInteger(DEMOLITION_DESTINATION, destination);
            return entry;
        }

        private static void requireRecoveryDestination(int destination) {
            if (destination < -1 || destination > 2)
                throw new IllegalArgumentException("Invalid demolition destination");
        }

        public boolean pendingWorldRecovery() {
            return pendingWorldRecovery(player);
        }

        static boolean pendingWorldRecovery(EntityPlayerMP player) {
            NBTTagCompound data = player.getEntityData();
            if (!(data.getTag(EntityPlayer.PERSISTED_NBT_TAG) instanceof NBTTagCompound owner)) return false;
            // Old ledgers have no summary. Keep them attached until bounded indexing proves no drops remain.
            if (!owner.hasKey(RECOVERY_BYTES, 4) || owner.hasKey(RECOVERY_SCAN, 3))
                return owner.getTagList(RECOVERY, 10)
                    .tagCount() > 0;
            return owner.getInteger(RECOVERY_PENDING) > 0;
        }

        /** A native removal's committed drops are always retained, even if that one block exceeds the limit. */
        boolean recoveryBacklogged() {
            NBTTagCompound owner = HologramConstructionJournal.owner(player);
            NBTTagList stored = recoveryQueue(owner);
            return owner.hasKey(RECOVERY_SCAN, 3) || stored.tagCount() >= RECOVERY_BACKLOG_ENTRIES
                || owner.getLong(RECOVERY_BYTES) >= RECOVERY_BACKLOG_BYTES;
        }

        /** Only demolition receipts permit world drops; other real materials remain queued when destinations fill. */
        public void flushRecovery() {
            flushRecoveryUntil(Long.MAX_VALUE);
        }

        /** False means the world refused a real item entity. Budget exhaustion leaves a resumable receipt. */
        boolean flushRecoveryUntil(long limit) {
            try {
                return flushRecoveryItems(limit);
            } finally {
                player.inventory.markDirty();
                if (player.inventoryContainer != null) player.inventoryContainer.detectAndSendChanges();
            }
        }

        private boolean flushRecoveryItems(long limit) {
            if (demolitionDestination < 0) flushResourceRecovery();
            NBTTagCompound owner = HologramConstructionJournal.owner(player);
            NBTTagList stored = recoveryQueue(owner);
            long deadline = Math.min(limit, System.nanoTime() + 10_000_000L);
            boolean accepted = true;
            long indexedBytes = owner.getLong(RECOVERY_BYTES);
            int visits = indexRecovery(owner, stored, deadline);
            if (owner.hasKey(RECOVERY_SCAN, 3)) return true;
            int available = stored.tagCount();
            long bytes = owner.getLong(RECOVERY_BYTES) - indexedBytes;
            while (available-- > 0 && visits < RECOVERY_VISITS
                && bytes < RECOVERY_BATCH_BYTES
                && System.nanoTime() < deadline) {
                int index = Math.floorMod(owner.getInteger(RECOVERY_CURSOR), stored.tagCount());
                NBTTagCompound receipt = stored.getCompoundTagAt(index);
                visits++;
                bytes += receipt.getLong(RECOVERY_BYTES);
                // Advance before external ME/spawn callbacks: a failing head cannot starve the rest on retry.
                owner.setInteger(RECOVERY_CURSOR, (index + 1) % stored.tagCount());
                if (demolitionDestination != -2 && (demolitionDestination == -1 ? receipt.hasKey(DEMOLITION_DESTINATION)
                    : !receipt.hasKey(DEMOLITION_DESTINATION, 3)
                        || receipt.getInteger(DEMOLITION_DESTINATION) != demolitionDestination))
                    continue;
                ItemStack stack = recoveryItem(receipt);
                if (stack == null || stack.stackSize <= 0) {
                    removeRecovery(owner, stored, index, receipt);
                    continue;
                }
                if (receipt.hasKey(DEMOLITION_DESTINATION) && !receipt.hasKey(DEMOLITION_DESTINATION, 3))
                    throw new IllegalStateException("Invalid persisted demolition destination; receipt retained");
                boolean explicit = receipt.hasKey(DEMOLITION_DESTINATION, 3);
                int destination = explicit ? receipt.getInteger(DEMOLITION_DESTINATION) : -1;
                if (explicit && (destination < 0 || destination > 2))
                    throw new IllegalStateException("Invalid persisted demolition destination; receipt retained");
                boolean dropAtPlayer = receipt.getBoolean(RECOVERY_DROP);
                boolean verifyDrop = dropAtPlayer && receipt.getBoolean(RECOVERY_VERIFY_DROP);
                if (verifyDrop && receipt.hasKey(RECOVERY_UNCERTAIN))
                    throw new IllegalStateException("Native recovery delivery is unconfirmed; receipt retained");
                long beforeBytes = receipt.getLong(RECOVERY_BYTES);
                try {
                    if (destination == 1) deliverDemolitionToMe(demolitionMe(), stack, receipt);
                    else if (destination == 2) deliverToBackpacks(stack, receipt);
                    else {
                        boolean meFirst = receipt.getBoolean(RECOVERY_ME);
                        if (!explicit && meFirst) {
                            try {
                                returnToMe(stack, receipt);
                            } catch (RuntimeException | LinkageError failure) {
                                if (receipt.hasKey(RECOVERY_UNCERTAIN)) throw failure;
                                LOG.warn("Hologram ME recovery failed; preserving known remainder", failure);
                            }
                        }
                        HologramMaterials.insertRecovery(
                            player.inventory.mainInventory,
                            protectedSlot,
                            player.inventory.getInventoryStackLimit(),
                            stack);
                    }
                    if (verifyDrop && !dropWholeMachineRemainder(stack, receipt, deadline)) accepted = false;
                } finally {
                    // Keep each confirmed remainder even if a later destination/save callback fails.
                    receipt.setInteger(RECOVERY_COUNT, stack.stackSize);
                    // Only the small quarantine tag changes size; never reserialize a large existing item payload.
                    owner.setLong(
                        RECOVERY_BYTES,
                        owner.getLong(RECOVERY_BYTES) + receipt.getLong(RECOVERY_BYTES) - beforeBytes);
                }
                if (dropAtPlayer && !verifyDrop && stack.stackSize > 0) dropAtPlayer(stack, receipt, deadline);
                if (stack.stackSize == 0) removeRecovery(owner, stored, index, receipt);
            }
            return accepted;
        }

        /** The existing list stays authoritative; legacy summaries are built without touching the unvisited tail. */
        private int indexRecovery(NBTTagCompound owner, NBTTagList stored, long deadline) {
            if (!owner.hasKey(RECOVERY_SCAN, 3)) return 0;
            int index = owner.getInteger(RECOVERY_SCAN), visits = 0;
            long bytes = 0;
            while (index < stored.tagCount() && visits < RECOVERY_VISITS
                && bytes < RECOVERY_BATCH_BYTES
                && System.nanoTime() < deadline) {
                NBTTagCompound receipt = stored.getCompoundTagAt(index++);
                long size = recoveryBytes(receipt);
                bytes += size;
                visits++;
                owner.setLong(RECOVERY_BYTES, owner.getLong(RECOVERY_BYTES) + size);
                if (receipt.getBoolean(RECOVERY_DROP))
                    owner.setInteger(RECOVERY_PENDING, owner.getInteger(RECOVERY_PENDING) + 1);
                owner.setInteger(RECOVERY_SCAN, index);
            }
            if (index == stored.tagCount()) owner.removeTag(RECOVERY_SCAN);
            return visits;
        }

        private static NBTTagList recoveryQueue(NBTTagCompound owner) {
            NBTTagList stored = owner.getTagList(RECOVERY, 10);
            owner.setTag(RECOVERY, stored);
            if (!owner.hasKey(RECOVERY_BYTES, 4)) {
                owner.setLong(RECOVERY_BYTES, 0L);
                owner.setInteger(RECOVERY_PENDING, 0);
                owner.setInteger(RECOVERY_CURSOR, 0);
                if (stored.tagCount() > 0) owner.setInteger(RECOVERY_SCAN, 0);
            }
            return stored;
        }

        private static void removeRecovery(NBTTagCompound owner, NBTTagList stored, int index, NBTTagCompound receipt) {
            int last = stored.tagCount() - 1;
            if (index != last) stored.func_150304_a(index, stored.getCompoundTagAt(last));
            stored.removeTag(last);
            owner.setLong(RECOVERY_BYTES, owner.getLong(RECOVERY_BYTES) - receipt.getLong(RECOVERY_BYTES));
            if (receipt.getBoolean(RECOVERY_DROP))
                owner.setInteger(RECOVERY_PENDING, owner.getInteger(RECOVERY_PENDING) - 1);
            owner.setInteger(RECOVERY_CURSOR, stored.tagCount() == 0 ? 0 : (index + 1) % stored.tagCount());
        }

        private void enqueueRecovery(NBTTagCompound entry) {
            NBTTagCompound owner = HologramConstructionJournal.owner(player);
            NBTTagList stored = recoveryQueue(owner);
            // A small recent window joins exact receipts without scanning or copying a large old backlog.
            for (int i = stored.tagCount() - 1; i >= Math.max(0, stored.tagCount() - 8); i--) {
                NBTTagCompound previous = stored.getCompoundTagAt(i);
                int count = previous.getInteger(RECOVERY_COUNT);
                long total = (long) count + entry.getInteger(RECOVERY_COUNT);
                if (count <= 0 || total > Integer.MAX_VALUE
                    || entry.hasKey(RECOVERY_UNCERTAIN)
                    || previous.hasKey(RECOVERY_UNCERTAIN)
                    || !sameRecovery(previous, entry)) continue;
                previous.setInteger(RECOVERY_COUNT, (int) total);
                previous.setByte("Count", (byte) total);
                return;
            }
            long size = recoveryBytes(entry);
            stored.appendTag(entry);
            if (!owner.hasKey(RECOVERY_SCAN, 3)) {
                owner.setLong(RECOVERY_BYTES, owner.getLong(RECOVERY_BYTES) + size);
                if (entry.getBoolean(RECOVERY_DROP))
                    owner.setInteger(RECOVERY_PENDING, owner.getInteger(RECOVERY_PENDING) + 1);
            }
        }

        private void dropAtPlayer(ItemStack stack, NBTTagCompound receipt, long deadline) {
            if (!canDropAtPlayer()) return;
            while (stack.stackSize > 0 && System.nanoTime() < deadline) {
                int amount = dropStackSize(stack);
                EntityItem drop = itemAtPlayer(stack, amount);
                if (!player.worldObj.spawnEntityInWorld(drop)) return;
                stack.stackSize -= amount;
                receipt.setInteger(RECOVERY_COUNT, stack.stackSize);
            }
        }

        private boolean dropWholeMachineRemainder(ItemStack stack, NBTTagCompound receipt, long deadline) {
            // Record the inventory remainder before offering any of it to the native spawn callback.
            receipt.setInteger(RECOVERY_COUNT, stack.stackSize);
            while (stack.stackSize > 0 && System.nanoTime() < deadline) {
                int dropped = dropVerifiedStackAtPlayer(
                    stack,
                    amount -> setRecoveryUncertain(receipt, amount),
                    amount -> {
                        stack.stackSize -= amount;
                        receipt.setInteger(RECOVERY_COUNT, stack.stackSize);
                        setRecoveryUncertain(receipt, 0);
                    });
                if (dropped == 0) return false;
            }
            return true;
        }

        /** Attempts one legal item entity. An unconfirmed attempt leaves only this stack in flight. */
        int dropPrepaidStackAtPlayer(ItemStack stack, IntConsumer beforeSpawn, IntConsumer confirmedSpawn) {
            return dropVerifiedStackAtPlayer(stack, beforeSpawn, confirmedSpawn);
        }

        private int dropVerifiedStackAtPlayer(ItemStack stack, IntConsumer beforeSpawn, IntConsumer confirmedSpawn) {
            if (stack.stackSize <= 0 || !canDropVerifiedAtPlayer()) return 0;
            int amount = dropStackSize(stack);
            EntityItem drop = itemAtPlayer(stack, amount);
            beforeSpawn.accept(amount);
            if (!canDropVerifiedAtPlayer()) {
                confirmedSpawn.accept(0);
                return 0;
            }
            if (!recoveryWorld.spawnEntityInWorld(drop)) {
                // Forge can cancel the original spawn, kill this entity and spawn the item's replacement.
                if (drop.isDead) throw new IllegalStateException("Native item spawn result is unconfirmed");
                confirmedSpawn.accept(0);
                return 0;
            }
            // EntityItem#getEntityItem substitutes stone for a cleared native stack.
            ItemStack spawned = drop.getDataWatcher()
                .getWatchableObjectItemStack(10);
            if (drop.isDead || spawned == null
                || spawned.stackSize != amount
                || !stack.isItemEqual(spawned)
                || !ItemStack.areItemStackTagsEqual(stack, spawned))
                throw new IllegalStateException("Native item spawn did not confirm the offered stack");
            confirmedSpawn.accept(amount);
            // Adding an entity alone can leave a chunk clean if it was already saved in this tick.
            recoveryWorld.getChunkFromChunkCoords(drop.chunkCoordX, drop.chunkCoordZ)
                .setChunkModified();
            return amount;
        }

        private boolean canDropVerifiedAtPlayer() {
            return canDropAtPlayer() && HologramWorkspace.actionPlayer(player.getUniqueID()) == player
                && player.isEntityAlive();
        }

        private boolean canDropAtPlayer() {
            return !player.isDead && player.worldObj != null
                && player.worldObj == recoveryWorld
                && !recoveryWorld.isRemote
                && recoveryWorld.playerEntities.contains(player);
        }

        private static int dropStackSize(ItemStack stack) {
            return Math.min(stack.stackSize, Math.max(1, stack.getMaxStackSize()));
        }

        private EntityItem itemAtPlayer(ItemStack stack, int amount) {
            return new EntityItem(player.worldObj, player.posX, player.posY, player.posZ, copy(stack, amount));
        }

        private void recover(ItemStack stack) {
            recover(stack, false);
        }

        private void recover(ItemStack stack, boolean meFirst) {
            if (stack == null || stack.stackSize <= 0) return;
            NBTTagCompound entry = itemReceipt(stack);
            entry.setBoolean(RECOVERY_ME, meFirst);
            enqueueRecovery(entry);
            stack.stackSize = 0;
        }
    }

    public static final class Transaction implements IItemSource {

        private final Context context;
        private BigInteger energyTaken = BigInteger.ZERO;
        private External external;

        // A prepaid cell is not another AE or terminal extraction. It needs ownership and a journal, not eight ledgers.
        private static final class External {

            private final List<ItemStack> containerItems = new ArrayList<>();
            private final List<IAEItemStack> meItems = new ArrayList<>();
            private final List<IAEFluidStack> meFluids = new ArrayList<>();
            private final List<NBTTagCompound> meEssentia = new ArrayList<>();
            private final List<HologramEnergy.Receipt> cachedEnergyReceipts = new ArrayList<>();
            private final int[] terminalSupplies = new int[2];
            private final ItemStack[] terminalSupplyReferences = new ItemStack[2];
            private final Map<Integer, ItemStack> containerStates = new LinkedHashMap<>();

            boolean empty() {
                return meItems.isEmpty() && meFluids.isEmpty()
                    && meEssentia.isEmpty()
                    && containerItems.isEmpty()
                    && containerStates.isEmpty()
                    && cachedEnergyReceipts.isEmpty()
                    && terminalSupplyReferences[0] == null
                    && terminalSupplyReferences[1] == null;
            }
        }

        private External external() {
            if (external == null) external = new External();
            return external;
        }

        private int terminalSlot = -1;
        private ItemStack terminalState;
        private boolean closed;
        private boolean unknownExternal;
        private boolean containerFenceFailed;
        private boolean sparseLocal;
        private boolean localSlotsDirty;
        private ItemStack[] localInventory;
        private Map<Integer, LocalSlot> localSlots = Collections.emptyMap();
        private static final java.util.Set<Integer> UNOBSERVED = Collections.emptySet();
        private java.util.Set<Integer> observingLocal = UNOBSERVED;

        private static final class LocalSlot {

            final ItemStack before;
            ItemStack after, reference;

            LocalSlot(ItemStack before, ItemStack after, ItemStack reference) {
                this.before = before;
                this.after = after;
                this.reference = reference;
            }
        }

        /** Observe only slots used by this action; unrelated inventory changes are permitted. */
        Transaction trackLocalInventory() {
            sparseLocal = true;
            localInventory = context.player.inventory.mainInventory;
            if (journal != null) {
                journal.setBoolean("sparseLocal", true);
                journal.removeTag("heldInventory");
                journal.removeTag("beforeInventory");
            }
            return this;
        }

        void watchLocal(ItemStack stack) {
            if (!sparseLocal || stack == null) return;
            if (context.player.inventory.mainInventory != localInventory)
                throw new IllegalStateException("Action inventory binding changed");
            for (int slot = 0; slot < localInventory.length; slot++) if (localInventory[slot] == stack) {
                LocalSlot existing = localSlots.get(slot);
                if (existing == null) {
                    if (localSlots.isEmpty()) localSlots = new LinkedHashMap<>();
                    localSlots.put(slot, new LocalSlot(stack.copy(), stack.copy(), stack));
                    localSlotsDirty = true;
                } else if (!currentLocal(slot, existing))
                    throw new IllegalStateException("Action material slot changed before extraction");
                if (observingLocal == UNOBSERVED) observingLocal = new java.util.HashSet<>();
                observingLocal.add(slot);
                return;
            }
            throw new IllegalStateException("Action material source is no longer in the player inventory");
        }

        void observeLocal() {
            if (!sparseLocal) return;
            if (context.player.inventory.mainInventory != localInventory)
                throw new IllegalStateException("Action inventory binding changed");
            for (int slot : observingLocal) {
                LocalSlot receipt = localSlots.get(slot);
                ItemStack current = localInventory[slot];
                receipt.reference = current;
                receipt.after = current == null ? null : current.copy();
                localSlotsDirty = true;
            }
            observingLocal.clear();
            paymentChanged();
            snapshotPayment();
        }

        private boolean currentLocal(int slot, LocalSlot receipt) {
            return localInventory[slot] == receipt.reference
                && ItemStack.areItemStacksEqual(localInventory[slot], receipt.after);
        }

        boolean localInventoryCurrent() {
            if (!sparseLocal) return true;
            if (context.player.inventory.mainInventory != localInventory || !observingLocal.isEmpty()) return false;
            for (Map.Entry<Integer, LocalSlot> entry : localSlots.entrySet())
                if (!currentLocal(entry.getKey(), entry.getValue())) return false;
            return true;
        }

        /** Refund confirmed local deductions without overwriting later listeners or player edits. */
        boolean rollbackAction() {
            if (closed) return true;
            if (uncertain()) throw new IllegalStateException("Cannot refund unresolved extraction");
            if (!localInventoryCurrent())
                throw new IllegalStateException("Action material slots changed; retain recovery evidence");
            if (journal != null && journal.getBoolean("durable")
                && !journal.getBoolean("settlementStarted")
                && (!localSlots.isEmpty() || energyTaken.signum() > 0 || external != null && !external.empty())) {
                snapshot();
                HologramConstructionJournal.beginSettlement(context.player, journal);
            }
            if (sparseLocal) {
                for (Map.Entry<Integer, LocalSlot> entry : localSlots.entrySet()) {
                    ItemStack original = entry.getValue().before;
                    localInventory[entry.getKey()] = original == null ? null : original.copy();
                }
                localSlots.clear();
                localSlotsDirty = true;
                paymentChanged();
                snapshotPayment();
                context.player.inventory.markDirty();
            }
            rollbackExternal();
            // Sparse actions never restored container/terminal source stacks, so those native mutations stay live.
            context.retainedContainers.clear();
            context.flushRecovery();
            if (journal != null) {
                checkGuard();
                if (uncertain() || HologramConstructionJournal.owner(context.player)
                    .getTag(HologramConstructionJournal.KEY) != journal)
                    throw new IllegalStateException("Action inventory binding changed");
                HologramConstructionJournal.clear(context.player);
                // A failed initial publication can have encountered an older receipt. No native call ran,
                // and clearing our nondurable receipt must never hide the on-disk blocker from admission.
                if (containerFenceFailed && !journal.getBoolean("durable"))
                    HologramConstructionJournal.reload(context.player);
            }
            if (prepaid != null) prepaid.rollback();
            return true;
        }

        boolean reserveVoucherMain() {
            if (!sparseLocal) return HologramDecorationVoucher.reserveMain(context.player);
            for (ItemStack stack : localInventory) if (HologramDecorationVoucher.isVoucher(stack)) {
                watchLocal(stack);
                break;
            }
            try {
                return HologramDecorationVoucher.reserveMain(context.player);
            } finally {
                observeLocal();
            }
        }

        private boolean paymentDirty = true;
        private BooleanSupplier guard;
        private NBTTagCompound journal;
        private Map<HologramBlueprintResources.ExactKey, Long> protectedAssets, currentAssets;
        private HologramPrepaidMaterials.Cell prepaid;

        private Transaction(Context context) {
            this.context = context;
        }

        void usePrepaid(HologramPrepaidMaterials.Cell value) {
            prepaid = value;
        }

        private boolean hasPrepaid(ItemStack stack) {
            return prepaid != null && stack != null && HologramGtswnPlacementMaterials.supplyKind(stack) < 0;
        }

        long prepaidCount(ItemStack sample, long limit) {
            return prepaid.count(sample, limit);
        }

        void freezePrepaid() {
            if (prepaid != null) prepaid.freeze();
        }

        Transaction journal(NBTTagCompound value) {
            journal = value;
            snapshot(true);
            if (journal.getBoolean("durable")) HologramConstructionJournal.persist(context.player, journal);
            return this;
        }

        void scopedJournal(NBTTagCompound value) {
            journal = value;
            if (value.getBoolean("sparseLocal")) trackLocalInventory();
            else journal.setTag("heldInventory", journal.getTagList("beforeInventory", 10));
        }

        void beforeScopedWorldMutation() {
            journal.setString("phase", "world-pending");
        }

        boolean hasJournal() {
            return journal != null;
        }

        boolean uncertain() {
            return unknownExternal || journal != null && journal.hasKey("operation");
        }

        <T extends IAEStack<?>> T extract(String kind, T request, java.util.function.Supplier<T> nativeCall) {
            checkGuard();
            requested(kind, request);
            checkGuard();
            long offered = request.getStackSize();
            T result = nativeCall.get();
            if (result != null && (result.getStackSize() < 0 || result.getStackSize() > offered))
                throw new IllegalStateException(
                    "Native extraction returned an invalid amount; retain unresolved evidence");
            if (result == null || result.getStackSize() == 0) acknowledged();
            return result;
        }

        void requested(String kind, IAEStack<?> request) {
            if (uncertain()) throw new IllegalStateException("Previous native extraction is unresolved");
            unknownExternal = true;
            if (journal == null) return;
            checkGuard();
            snapshot();
            checkGuard();
            NBTTagCompound operation = new NBTTagCompound();
            operation.setString("kind", kind);
            operation.setString("source", context.terminalKey == null ? "" : context.terminalKey);
            operation.setLong("requested", request.getStackSize());
            NBTTagCompound payload = new NBTTagCompound();
            request.writeToNBT(payload);
            checkGuard();
            operation.setTag("request", payload);
            journal.setTag("operation", operation);
            journal.setString("phase", "external-pending");
            HologramConstructionJournal.persist(context.player, journal);
        }

        /** Generic SL extractors have no atomic receipt or inverse; a thrown call stays isolated. */
        void requestedContainer(ItemStack request, int count, ItemStack source) {
            if (uncertain()) throw new IllegalStateException("Previous native extraction is unresolved");
            checkGuard();
            if (journal != null) {
                snapshot();
                NBTTagCompound operation = new NBTTagCompound();
                operation.setString("kind", "container");
                operation.setLong("requested", count);
                if (request != null) operation.setTag("request", itemReceipt(request));
                operation.setTag("sourceStack", itemReceipt(source));
                checkGuard();
                try {
                    HologramConstructionJournal.publishContainerOperation(context.player, journal, operation);
                } catch (RuntimeException | LinkageError failure) {
                    containerFenceFailed = true;
                    throw failure;
                }
            }
            unknownExternal = true;
        }

        void requestedInventory(int count) {
            if (uncertain()) throw new IllegalStateException("Previous native extraction is unresolved");
            unknownExternal = true;
            if (journal == null) return;
            snapshot();
            NBTTagCompound operation = new NBTTagCompound();
            operation.setString("kind", "inventory-provider");
            operation.setLong("requested", count);
            journal.setTag("operation", operation);
            journal.setString("phase", "external-pending");
            HologramConstructionJournal.persist(context.player, journal);
        }

        /** Bind only the original actor/world/inventory/receipt; full permissions stay at cell fences. */
        Transaction guard(BooleanSupplier value) {
            guard = value;
            checkGuard();
            return this;
        }

        void checkGuard() {
            if (guard != null && !guard.getAsBoolean()) {
                snapshotPayment();
                throw new IllegalStateException("Material transaction binding changed during native access");
            }
        }

        void paymentChanged() {
            paymentDirty = true;
        }

        /** Record the known native result before fees or another source callback can fail. */
        void extractedItem(IAEItemStack actual) {
            external().meItems.add(actual.copy());
            acknowledged();
        }

        void acknowledged() {
            unknownExternal = false;
            if (journal == null) {
                checkGuard();
                return;
            }
            paymentChanged();
            journal.removeTag("operation");
            journal.setString("phase", "paid");
            snapshotPayment();
            checkGuard();
            if (!sparseLocal) journal.setTag(
                "heldInventory",
                HologramConstructionJournal.inventory(context.player.inventory.mainInventory, journal));
            checkGuard();
        }

        void checkpoint() {
            snapshot();
            if (journal != null && journal.getBoolean("durable"))
                HologramConstructionJournal.persist(context.player, journal);
        }

        void snapshot() {
            snapshot(false);
        }

        void snapshotPayment() {
            if (journal == null) return;
            if (sparseLocal && (localSlotsDirty || !journal.hasKey("localSlots", 9))) {
                NBTTagList slots = new NBTTagList();
                for (Map.Entry<Integer, LocalSlot> entry : localSlots.entrySet()) {
                    NBTTagCompound tag = new NBTTagCompound();
                    tag.setInteger("slot", entry.getKey());
                    LocalSlot slot = entry.getValue();
                    if (slot.before != null) tag.setTag("before", itemReceipt(slot.before));
                    if (slot.after != null) tag.setTag("after", itemReceipt(slot.after));
                    slots.appendTag(tag);
                }
                journal.setTag("localSlots", slots);
                localSlotsDirty = false;
            }
            if (paymentDirty || !journal.hasKey("payment", 10)) {
                NBTTagCompound ledger = new NBTTagCompound();
                ledger.setString("energy", energyTaken.toString());
                ledger.setString("source", context.terminalKey == null ? "" : context.terminalKey);
                ledger.setIntArray("supplies", external == null ? new int[2] : external.terminalSupplies.clone());
                ledger.setInteger("terminalSlot", terminalSlot);
                // Ordinary local/creative cells have no attachment to an external payment source.
                // Keep the resume defaults and emit child receipts only when a source was actually used.
                if (terminalState == null && (external == null || external.empty())) {
                    journal.setTag("payment", ledger);
                    paymentDirty = false;
                    return;
                }
                NBTTagList items = new NBTTagList(), fluids = new NBTTagList(), essentia = new NBTTagList();
                for (IAEItemStack stack : external().meItems) {
                    NBTTagCompound tag = new NBTTagCompound();
                    stack.writeToNBT(tag);
                    items.appendTag(tag);
                }
                for (IAEFluidStack stack : external().meFluids) {
                    NBTTagCompound tag = new NBTTagCompound();
                    stack.writeToNBT(tag);
                    fluids.appendTag(tag);
                }
                for (NBTTagCompound tag : external().meEssentia) essentia.appendTag(tag.copy());
                ledger.setTag("items", items);
                ledger.setTag("fluids", fluids);
                ledger.setTag("essentia", essentia);
                NBTTagList containers = new NBTTagList();
                for (ItemStack stack : external().containerItems) containers.appendTag(itemReceipt(stack));
                ledger.setTag("containerItems", containers);
                NBTTagList states = new NBTTagList();
                for (Map.Entry<Integer, ItemStack> entry : external().containerStates.entrySet()) {
                    NBTTagCompound tag = new NBTTagCompound();
                    tag.setInteger("slot", entry.getKey());
                    tag.setTag("stack", itemReceipt(entry.getValue()));
                    states.appendTag(tag);
                }
                ledger.setTag("containerStates", states);
                NBTTagList energy = new NBTTagList();
                for (HologramEnergy.Receipt receipt : external().cachedEnergyReceipts) {
                    NBTTagCompound tag = new NBTTagCompound();
                    tag.setString("eu", receipt.eu.toString());
                    tag.setDouble("ae", receipt.ae);
                    tag.setString("source", receipt.source);
                    tag.setString("network", receipt.networkKey);
                    energy.appendTag(tag);
                }
                ledger.setTag("cachedEnergy", energy);
                NBTTagList references = new NBTTagList();
                for (int i = 0; i < external().terminalSupplyReferences.length; i++) {
                    NBTTagCompound tag = new NBTTagCompound();
                    tag.setInteger("kind", i);
                    if (external().terminalSupplyReferences[i] != null)
                        tag.setTag("stack", external().terminalSupplyReferences[i].writeToNBT(new NBTTagCompound()));
                    references.appendTag(tag);
                }
                ledger.setTag("supplyReferences", references);
                if (terminalState != null)
                    ledger.setTag("terminalState", terminalState.writeToNBT(new NBTTagCompound()));
                journal.setTag("payment", ledger);
                paymentDirty = false;
            }
        }

        private void snapshot(boolean initialInventory) {
            if (journal == null) return;
            checkGuard();
            snapshotPayment();
            checkGuard();
            if (!sparseLocal) journal.setTag(
                "heldInventory",
                initialInventory ? journal.getTagList("beforeInventory", 10)
                    : HologramConstructionJournal.inventory(context.player.inventory.mainInventory, journal));
            checkGuard();
        }

        NBTTagCompound journalReceipt() {
            return journal;
        }

        void beforeWorldMutation() {
            if (journal != null) journal.setString("phase", "world-pending");
            checkpoint();
        }

        boolean commitStarted() {
            return journal != null && journal.getBoolean("commitStarted");
        }

        static Transaction resume(EntityPlayerMP player, NBTTagCompound journal) {
            Context context = new Context(player, new Settings(), -1);
            Transaction result = new Transaction(context);
            if (journal.getBoolean("sparseLocal")) {
                result.trackLocalInventory();
                NBTTagList slots = journal.getTagList("localSlots", 10);
                for (int i = 0; i < slots.tagCount(); i++) {
                    NBTTagCompound tag = slots.getCompoundTagAt(i);
                    int index = tag.getInteger("slot");
                    if (index < 0 || index >= player.inventory.mainInventory.length
                        || result.localSlots.containsKey(index))
                        throw new IllegalStateException("Invalid sparse inventory receipt");
                    ItemStack before = tag.hasKey("before", 10) ? recoveryItem(tag.getCompoundTag("before")) : null;
                    ItemStack after = tag.hasKey("after", 10) ? recoveryItem(tag.getCompoundTag("after")) : null;
                    if (tag.hasKey("before", 10) && before == null || tag.hasKey("after", 10) && after == null)
                        throw new IllegalStateException("Unresolved sparse inventory identity");
                    if (result.localSlots.isEmpty()) result.localSlots = new LinkedHashMap<>();
                    result.localSlots.put(index, new LocalSlot(before, after, player.inventory.mainInventory[index]));
                }
            }
            result.journal = journal;
            NBTTagCompound ledger = journal.getCompoundTag("payment");
            if (!ledger.getString("source")
                .isEmpty()
                && !ledger.getString("source")
                    .equals(context.terminalKey))
                throw new IllegalStateException(
                    "Restore the original authenticated wireless terminal before settlement");
            result.energyTaken = new BigInteger(ledger.getString("energy"));
            for (int i = 0; i < ledger.getTagList("items", 10)
                .tagCount(); i++) {
                IAEItemStack stack = AEItemStack.loadItemStackFromNBT(
                    ledger.getTagList("items", 10)
                        .getCompoundTagAt(i));
                if (stack == null) throw new IllegalStateException("Unresolved persisted item identity");
                result.external().meItems.add(stack);
            }
            for (int i = 0; i < ledger.getTagList("fluids", 10)
                .tagCount(); i++) {
                IAEFluidStack stack = AEFluidStack.loadFluidStackFromNBT(
                    ledger.getTagList("fluids", 10)
                        .getCompoundTagAt(i));
                if (stack == null) throw new IllegalStateException("Unresolved persisted fluid identity");
                result.external().meFluids.add(stack);
            }
            for (int i = 0; i < ledger.getTagList("essentia", 10)
                .tagCount(); i++)
                result.external().meEssentia.add(
                    (NBTTagCompound) ledger.getTagList("essentia", 10)
                        .getCompoundTagAt(i)
                        .copy());
            for (int i = 0; i < ledger.getTagList("containerItems", 10)
                .tagCount(); i++) {
                ItemStack stack = recoveryItem(
                    ledger.getTagList("containerItems", 10)
                        .getCompoundTagAt(i));
                if (stack == null) throw new IllegalStateException("Unresolved persisted container item");
                result.external().containerItems.add(stack);
            }
            for (int i = 0; i < ledger.getTagList("containerStates", 10)
                .tagCount(); i++) {
                NBTTagCompound tag = ledger.getTagList("containerStates", 10)
                    .getCompoundTagAt(i);
                ItemStack stack = recoveryItem(tag.getCompoundTag("stack"));
                if (stack == null || tag.getInteger("slot") < 0
                    || tag.getInteger("slot") >= player.inventory.mainInventory.length)
                    throw new IllegalStateException("Unresolved persisted container state");
                result.external().containerStates.put(tag.getInteger("slot"), stack);
            }
            for (int i = 0; i < ledger.getTagList("cachedEnergy", 10)
                .tagCount(); i++) {
                NBTTagCompound tag = ledger.getTagList("cachedEnergy", 10)
                    .getCompoundTagAt(i);
                result.external().cachedEnergyReceipts.add(
                    HologramEnergy.resumeReceipt(
                        new HologramEnergyNetwork(player, tag.getString("network")),
                        new BigInteger(tag.getString("eu")),
                        tag.getDouble("ae"),
                        tag.getString("source")));
            }
            int[] supplies = ledger.getIntArray("supplies");
            if (supplies.length != result.external().terminalSupplies.length)
                throw new IllegalStateException("Invalid persisted supply ledger");
            System.arraycopy(supplies, 0, result.external().terminalSupplies, 0, supplies.length);
            NBTTagList refs = ledger.getTagList("supplyReferences", 10);
            for (int i = 0; i < refs.tagCount(); i++) {
                NBTTagCompound tag = refs.getCompoundTagAt(i);
                int kind = tag.getInteger("kind");
                if (kind < 0 || kind >= supplies.length)
                    throw new IllegalStateException("Invalid persisted supply kind");
                if (tag.hasKey("stack", 10)) result.external().terminalSupplyReferences[kind] = ItemStack
                    .loadItemStackFromNBT(tag.getCompoundTag("stack"));
                if (supplies[kind] > 0 && result.external().terminalSupplyReferences[kind] == null)
                    throw new IllegalStateException("Missing supply identity");
            }
            result.terminalSlot = ledger.getInteger("terminalSlot");
            result.terminalState = ledger.hasKey("terminalState", 10)
                ? ItemStack.loadItemStackFromNBT(ledger.getCompoundTag("terminalState"))
                : null;
            return result;
        }

        static void adjudicateExtraction(NBTTagCompound journal, long actual) {
            if (!journal.hasKey("operation", 10) || journal.getBoolean("settlementStarted"))
                throw new IllegalStateException("No unresolved extraction, or settlement already started");
            NBTTagCompound operation = journal.getCompoundTag("operation");
            if (actual < 0 || actual > operation.getLong("requested"))
                throw new IllegalStateException("Actual amount must be between zero and the requested amount");
            String kind = operation.getString("kind");
            NBTTagCompound request = operation.getCompoundTag("request");
            String target;
            if ("item".equals(kind)) {
                if (actual > Integer.MAX_VALUE || ItemStack.loadItemStackFromNBT(request) == null)
                    throw new IllegalStateException("Original item identity no longer resolves");
                target = "items";
            } else if ("fluid".equals(kind)) {
                if (FluidStack.loadFluidStackFromNBT(request) == null)
                    throw new IllegalStateException("Original fluid identity no longer resolves");
                target = "fluids";
            } else if ("essentia".equals(kind)) {
                if (actual > 0 && HologramEssentia.stackType() == null)
                    throw new IllegalStateException("Original essentia channel unavailable");
                target = "essentia";
            } else throw new IllegalStateException("Unsupported extraction kind; retain evidence");
            if (actual > 0) {
                NBTTagCompound payload = (NBTTagCompound) request.copy();
                payload.setLong("Cnt", actual);
                if ("essentia".equals(kind)) payload.setString(ESSENTIA_SOURCE, operation.getString("source"));
                NBTTagCompound payment = journal.getCompoundTag("payment");
                NBTTagList ledger = payment.getTagList(target, 10);
                ledger.appendTag(payload);
                payment.setTag(target, ledger);
            }
            NBTTagList audit = journal.getTagList("adjudicatedOperations", 10);
            NBTTagCompound resolved = (NBTTagCompound) operation.copy();
            resolved.setLong("actual", actual);
            audit.appendTag(resolved);
            journal.setTag("adjudicatedOperations", audit);
            journal.removeTag("operation");
        }

        void afterInventoryRestore() {
            context.afterInventoryRestore();
        }

        /** Remaining whole-plan budgets are shared; the already-paid current cell must not be protected twice. */
        Transaction protectAssets(Map<HologramBlueprintResources.ExactKey, Long> pending,
            Map<HologramBlueprintResources.ExactKey, Long> current) {
            protectedAssets = pending;
            currentAssets = current == null ? Collections.emptyMap() : current;
            if (context.reservations == null || !context.reservations.owns(pending))
                context.reservations = new HologramMaterialReservations(
                    pending,
                    (sample, strict) -> strict ? context.countRawLong(sample, Long.MAX_VALUE)
                        : context.countLong(sample, Long.MAX_VALUE));
            return this;
        }

        @Override
        public Map<ItemStack, Integer> take(Predicate<ItemStack> predicate, boolean simulate, int count) {
            if (!simulate) checkGuard();
            var result = closed ? Collections.<ItemStack, Integer>emptyMap()
                : prepaid != null ? prepaid.take(predicate, count, simulate, false, true)
                    : context.take(predicate, null, simulate, count, this);
            if (!simulate) checkGuard();
            return result;
        }

        @Override
        public boolean takeOne(ItemStack stack, boolean simulate) {
            requireOne(stack);
            if (!simulate) checkGuard();
            boolean result = !closed
                && (hasPrepaid(stack) ? prepaid.take(stack, false, simulate) : context.exact(stack, simulate, this));
            if (!simulate) checkGuard();
            return result;
        }

        /** Explicit shell payment; takeAll and retained internal resource payments stay exact. */
        public boolean takeOneFuzzy(ItemStack stack, boolean simulate) {
            if (!simulate) checkGuard();
            boolean result = !closed
                && (hasPrepaid(stack) ? prepaid.take(stack, true, simulate) : context.fuzzyOne(stack, simulate, this));
            if (!simulate) checkGuard();
            return result;
        }

        @Override
        public boolean takeAll(ItemStack stack, boolean simulate) {
            if (!simulate) checkGuard();
            boolean result = !closed
                && (hasPrepaid(stack) ? prepaid.take(stack, false, simulate) : context.exact(stack, simulate, this));
            if (!simulate) checkGuard();
            return result;
        }

        public boolean takeFluid(FluidStack stack, long amount, boolean simulate) {
            if (!simulate) checkGuard();
            boolean result = !closed
                && (simulate ? context.fluidCount(stack, amount) >= amount : context.takeFluid(stack, amount, this));
            if (!simulate) checkGuard();
            return result;
        }

        public boolean takeEssentia(String aspect, long amount, boolean simulate) {
            if (!simulate) checkGuard();
            boolean result = !closed && amount >= 0
                && (simulate ? amount == 0 || context.essentiaCount(aspect, amount) >= amount
                    : context.takeEssentia(aspect, amount, this));
            if (!simulate) checkGuard();
            return result;
        }

        public boolean takeEnergy(BigInteger amount, boolean simulate) {
            if (!simulate) checkGuard();
            if (closed || amount == null || amount.signum() < 0) return false;
            if (amount.signum() == 0) return true;
            if (simulate) return context.energyAvailable()
                .compareTo(amount) >= 0;
            if (!WirelessNetworkManager.addEUToGlobalEnergyMap(context.player.getUniqueID(), amount.negate()))
                return false;
            energyTaken = energyTaken.add(amount);
            paymentChanged();
            checkGuard();
            return true;
        }

        /** Optional retained device buffers are paid separately from the existing construction EU budget. */
        public boolean takeCachedEnergy(HologramEnergy.Demand demand) {
            checkGuard();
            if (closed || demand == null) return false;
            HologramEnergy.Quote quote = context.cachedEnergyQuote(demand);
            checkGuard();
            HologramEnergy.Receipt receipt = quote.consume();
            if (receipt == null) {
                checkGuard();
                return false;
            }
            external().cachedEnergyReceipts.add(receipt);
            paymentChanged();
            checkGuard();
            return true;
        }

        public void commit() {
            commitWithWorldRecovery(Collections.emptyList());
        }

        /** Only a successful scoped replacement transfers the sealed original to player recovery. */
        void commitWithWorldRecovery(List<ItemStack> committedDrops) {
            if (uncertain()) throw new IllegalStateException("Cannot commit unresolved extraction");
            if (journal != null) {
                snapshot();
                journal.setTag("commitPayment", journal.getCompoundTag("payment"));
                journal.setBoolean("commitStarted", true);
            }
            if (external != null) for (HologramEnergy.Receipt receipt : external.cachedEnergyReceipts) receipt.commit();
            closed = true;
            external = null;
            energyTaken = BigInteger.ZERO;
            terminalState = null;
            if (!committedDrops.isEmpty()) context.recoverWorld(committedDrops);
            if (journal != null) HologramConstructionJournal.clear(context.player);
            if (prepaid != null) prepaid.commit();
        }

        /** Main items are restored by the service snapshot; only external deductions are handled here. */
        public void rollbackExternal() {
            if (uncertain()) throw new IllegalStateException("Cannot refund unresolved extraction");
            if (closed) return;
            checkGuard();
            closed = true;
            for (int kind = 0; kind < external().terminalSupplies.length; kind++) {
                int paid = external().terminalSupplies[kind];
                if (paid <= 0) continue;
                int current = HologramGtswnPlacementMaterials.supplyCount(context.player, kind);
                int returned = HologramGtswnPlacementMaterials.supplyRefundRoom(current, paid);
                HologramGtswnPlacementMaterials.setSupply(context.player, kind, current + returned);
                external().terminalSupplies[kind] = 0;
                if (returned < paid) {
                    ItemStack overflow = external().terminalSupplyReferences[kind].copy();
                    overflow.stackSize = paid - returned;
                    context.recover(overflow);
                }
                external().terminalSupplyReferences[kind] = null;
            }
            for (HologramEnergy.Receipt receipt : external().cachedEnergyReceipts) {
                checkGuard();
                receipt.refund();
                checkGuard();
            }
            external().cachedEnergyReceipts.clear();
            for (NBTTagCompound receipt : external().meEssentia) {
                checkGuard();
                try {
                    context.refundEssentia(receipt);
                } catch (RuntimeException | LinkageError failure) {
                    LOG.warn("Hologram native essentia refund queued", failure);
                } finally {
                    context.recoverEssentia(receipt);
                }
                checkGuard();
            }
            context.retainedContainers.putAll(external().containerStates);
            if (energyTaken.signum() > 0) {
                try {
                    if (!WirelessNetworkManager.addEUToGlobalEnergyMap(context.player.getUniqueID(), energyTaken))
                        context.recoverEnergy(energyTaken);
                } catch (RuntimeException | LinkageError failure) {
                    context.recoverEnergy(energyTaken);
                    LOG.warn("Hologram wireless energy refund queued", failure);
                }
            }
            for (IAEFluidStack stack : external().meFluids) {
                checkGuard();
                IAEFluidStack left = stack.copy();
                NBTTagCompound receipt = fluidReceipt(left);
                try {
                    context.returnFluid(left, receipt);
                } catch (RuntimeException | LinkageError failure) {
                    LOG.warn("Hologram AE fluid refund queued", failure);
                } finally {
                    receipt.setLong("gtmbRecoveryAmount", left.getStackSize());
                    context.recoverFluid(receipt);
                }
                checkGuard();
            }
            // SL's generic extractor has no insertion API. Keep its actual post-extraction state and
            // return its actual reported items to the player, rather than guessing its storage NBT.
            for (ItemStack stack : external().containerItems) context.recover(stack.copy());
            for (IAEItemStack stack : external().meItems) {
                checkGuard();
                ItemStack left = stack.getItemStack();
                NBTTagCompound receipt = itemReceipt(left);
                try {
                    context.returnToMe(left, receipt);
                } catch (RuntimeException | LinkageError failure) {
                    // A broken third-party insertion must not discard later ledger entries.
                    LOG.warn(
                        "Hologram ME material return failed; preserving remaining ledger in player recovery",
                        failure);
                } finally {
                    if (left != null && left.stackSize > 0) {
                        if (receipt.hasKey(RECOVERY_UNCERTAIN)) {
                            receipt.setBoolean(RECOVERY_ME, true);
                            context.enqueueRecovery(receipt);
                        } else context.recover(left);
                    }
                }
                checkGuard();
            }
            if (terminalState != null && terminalSlot >= 0) {
                // Main snapshots must not undo extraction/refund energy already charged by AE.
                ItemStack latest = context.player.inventory.mainInventory[terminalSlot] == context.terminalStack
                    ? context.terminalStack.copy()
                    : terminalState;
                context.retainedContainers.put(terminalSlot, latest);
            }
            external = null;
            energyTaken = BigInteger.ZERO;
            terminalState = null;
        }
    }

    private static final class InventoryContainers {

        final NativeInventory inventory;
        List<Container> candidates = Collections.emptyList();

        InventoryContainers(NativeInventory inventory) {
            this.inventory = inventory;
        }

        void add(Container candidate) {
            if (candidates.isEmpty()) candidates = new ArrayList<>();
            candidates.add(candidate);
        }
    }

    private static final class PrepaidDemand {

        final ItemStack sample, exact;
        final Predicate<ItemStack> predicate;
        final boolean fuzzy;
        long remaining;

        PrepaidDemand(HologramPrepaidMaterials.Request request) {
            if (request.sample() == null || request.sample()
                .getItem() == null || request.quantity() <= 0)
                throw new IllegalArgumentException("Invalid construction prepayment item");
            sample = copy(request.sample(), 1);
            remaining = request.quantity();
            fuzzy = request.fuzzy() && !HologramRecovery.hasSeal(sample);
            predicate = fuzzy ? shellPredicate(sample) : paymentPredicate(sample);
            exact = fuzzy || coordinatePayment(sample) || HologramGtswnPlacementMaterials.supplyKind(sample) >= 0 ? null
                : sample;
        }

        int specificity() {
            return exact != null ? 0 : fuzzy ? 2 : 1;
        }

        int limit() {
            return (int) Math.min(remaining, Integer.MAX_VALUE);
        }

        HologramPrepaidMaterials.Request request() {
            return new HologramPrepaidMaterials.Request(sample, remaining, fuzzy);
        }

        void record(int count) {
            if (count < 0 || count > remaining)
                throw new IllegalStateException("Native prepayment exceeded the requested amount");
            remaining -= count;
        }
    }

    private static final class Container {

        final int slot;
        final ItemStack source;
        final ItemStackExtractor adapter;

        Container(int slot, ItemStack source, ItemStackExtractor adapter) {
            this.slot = slot;
            this.source = source;
            this.adapter = adapter;
        }

        boolean current(EntityPlayerMP player, NativeInventory inventory) {
            return inventory == null ? slot >= 0 && player.inventory.mainInventory[slot] == source
                : inventory.contains(player, source);
        }
    }

    private static int amount(Map<ItemStack, Integer> stacks) {
        int total = 0;
        for (int count : stacks.values()) total += count;
        return total;
    }

    /** AE returns only the unaccepted portion of the offered amount; unoffered items remain ours. */
    static int recoveryRemainder(int requested, int offered, long unaccepted) {
        int bounded = Math.min(Math.max(0, requested), Math.max(0, offered));
        return Math.max(0, requested) - bounded + (int) Math.min(bounded, Math.max(0, unaccepted));
    }

    interface DemolitionItemAccess {

        void requireAvailable();

        IAEItemStack create(ItemStack stack);

        int poweredCount(IAEItemStack stack);

        IAEItemStack inject(IAEItemStack stack, Actionable mode);

        void charge(int amount, int unit);
    }

    /** Shared ordinary-refund boundary: an unacknowledged injection may never fall through to another destination. */
    static int refundItem(ItemStack stack, IAEItemStack offered, NBTTagCompound receipt,
        java.util.function.Function<IAEItemStack, IAEItemStack> inject) {
        if (receipt.hasKey(RECOVERY_UNCERTAIN)) throw new IllegalStateException("AE 注入结果未确认，回收记录已保留，需核查后再交付");
        int count = (int) Math.min(stack.stackSize, offered.getStackSize());
        if (count <= 0) return 0;
        offered = offered.copy();
        offered.setStackSize(count);
        setRecoveryUncertain(receipt, count);
        IAEItemStack left = inject.apply(offered.copy());
        int previous = stack.stackSize;
        stack.stackSize = recoveryRemainder(previous, count, checkedItemRemainder(offered, left));
        receipt.setInteger(RECOVERY_COUNT, stack.stackSize);
        setRecoveryUncertain(receipt, 0);
        return previous - stack.stackSize;
    }

    /** Only an authenticated, fully powered storage refusal authorizes dropping the capacity remainder. */
    static void deliverDemolitionToMe(DemolitionItemAccess access, ItemStack stack, NBTTagCompound receipt) {
        if (receipt.hasKey(RECOVERY_UNCERTAIN)) throw new IllegalStateException("AE 注入结果未确认，回收记录已保留，需核查后再交付");
        access.requireAvailable();
        IAEItemStack offered = access.create(stack);
        int count = stack.stackSize;
        if (access.poweredCount(offered) < count) throw new IllegalStateException("所选 AE 回收的传输电量不足，物品已保留");
        IAEItemStack simulatedLeft = access.inject(offered.copy(), Actionable.SIMULATE);
        int capacity = count - checkedItemRemainder(offered, simulatedLeft);
        access.requireAvailable();
        if (capacity == 0) return;
        offered.setStackSize(capacity);
        // A provider may accept items before throwing. Persist that uncertainty before the external mutation.
        setRecoveryUncertain(receipt, capacity);
        IAEItemStack left = access.inject(offered.copy(), Actionable.MODULATE);
        int accepted = capacity - checkedItemRemainder(offered, left);
        stack.stackSize -= accepted;
        receipt.setInteger(RECOVERY_COUNT, stack.stackSize);
        setRecoveryUncertain(receipt, 0);
        if (accepted > 0) access.charge(accepted, offered.getAmountPerUnit());
        // Permission/power loss must not turn a known unaccepted portion into an alleged full-network drop.
        if (stack.stackSize > 0) access.requireAvailable();
    }

    private static int checkedItemRemainder(IAEItemStack offered, IAEItemStack left) {
        if (left == null) return 0;
        ItemStack expected = offered.getItemStack(), actual = left.getItemStack();
        long amount = left.getStackSize();
        if (actual == null || !expected.isItemEqual(actual)
            || !ItemStack.areItemStackTagsEqual(expected, actual)
            || amount < 0
            || amount > offered.getStackSize()) throw new IllegalStateException("Invalid native AE recovery remainder");
        return (int) amount;
    }

    private static void setRecoveryUncertain(NBTTagCompound receipt, int amount) {
        boolean previous = receipt.hasKey(RECOVERY_UNCERTAIN);
        if (amount > 0) receipt.setInteger(RECOVERY_UNCERTAIN, amount);
        else receipt.removeTag(RECOVERY_UNCERTAIN);
        if (previous != (amount > 0) && receipt.hasKey(RECOVERY_BYTES, 4)) receipt.setLong(
            RECOVERY_BYTES,
            receipt.getLong(RECOVERY_BYTES) + (amount > 0 ? 1 : -1) * (7 + RECOVERY_UNCERTAIN.length()));
    }

    static long fluidRecoveryRemainder(long requested, long offered, long unaccepted) {
        long bounded = Math.min(Math.max(0, requested), Math.max(0, offered));
        return Math.max(0, requested) - bounded + Math.min(bounded, Math.max(0, unaccepted));
    }

    /** One implementation is used by the authenticated production terminal and bounded regression fixtures. */
    interface FluidAccess {

        boolean available();

        long poweredCount(IAEFluidStack stack);

        IAEFluidStack extract(IAEFluidStack stack, Actionable mode);

        IAEFluidStack inject(IAEFluidStack stack);

        void charge(long amount, int unit);
    }

    static long simulateFluid(FluidAccess access, FluidStack stack, long amount) {
        if (stack == null || stack.getFluid() == null || amount <= 0 || !access.available() || !supportsFluidNbt(stack))
            return 0;
        IAEFluidStack request = AEFluidStack.create(stack);
        request.setStackSize(amount);
        long powered = Math.max(0, Math.min(amount, access.poweredCount(request)));
        if (powered == 0) return 0;
        request.setStackSize(powered);
        IAEFluidStack result = access.extract(request, Actionable.SIMULATE);
        return result == null ? 0 : Math.max(0, Math.min(amount, result.getStackSize()));
    }

    static boolean reserveFluid(FluidAccess access, FluidStack stack, long amount, Consumer<IAEFluidStack> ledger) {
        if (amount == 0) return true;
        if (amount < 0 || simulateFluid(access, stack, amount) < amount || !access.available()) return false;
        IAEFluidStack request = AEFluidStack.create(stack);
        request.setStackSize(amount);
        long offered = Math.max(0, Math.min(amount, access.poweredCount(request)));
        if (offered == 0) return false;
        request.setStackSize(offered);
        IAEFluidStack taken = access.extract(request, Actionable.MODULATE);
        if (taken == null || taken.getStackSize() <= 0) return false;
        ledger.accept(taken.copy());
        access.charge(taken.getStackSize(), taken.getAmountPerUnit());
        return taken.getStackSize() == amount;
    }

    static void refundFluid(FluidAccess access, IAEFluidStack stack, NBTTagCompound receipt) {
        if (receipt.hasKey(RECOVERY_UNCERTAIN)) throw new IllegalStateException("AE 流体注入结果未确认，回收记录已保留，需核查后再交付");
        if (stack == null || stack.getStackSize() <= 0 || !access.available()) return;
        long previous = stack.getStackSize();
        long offered = Math.max(0, Math.min(previous, access.poweredCount(stack)));
        if (offered == 0) return;
        IAEFluidStack request = stack.copy();
        request.setStackSize(offered);
        receipt.setLong(RECOVERY_UNCERTAIN, offered);
        IAEFluidStack left = access.inject(request.copy());
        if (left != null && (left.getStackSize() < 0 || left.getStackSize() > offered || !request.equals(left)))
            throw new IllegalStateException("Invalid native AE fluid recovery remainder");
        stack.setStackSize(fluidRecoveryRemainder(previous, offered, left == null ? 0 : left.getStackSize()));
        receipt.setLong("gtmbRecoveryAmount", stack.getStackSize());
        receipt.removeTag(RECOVERY_UNCERTAIN);
        if (previous > stack.getStackSize()) access.charge(previous - stack.getStackSize(), stack.getAmountPerUnit());
    }

    static NBTTagCompound fluidReceipt(IAEFluidStack stack) {
        NBTTagCompound entry = stack.getFluidStack()
            .writeToNBT(new NBTTagCompound());
        entry.setLong("gtmbRecoveryAmount", stack.getStackSize());
        return entry;
    }

    static boolean supportsFluidNbt(FluidStack stack) {
        if (stack == null || stack.getFluid() == null) return false;
        if (stack.tag == null || stack.tag.hasNoTags()) return true;
        try {
            // Do not initialize AE's static API before FML has a usable loaded-mod registry. Offline review and
            // incomplete native initialization cannot prove exact tagged-fluid support.
            if (!cpw.mods.fml.common.Loader.isModLoaded("appliedenergistics2")) return false;
            IAEFluidStack converted = AEFluidStack.create(stack);
            // Probe the real adapter; tagged fluid must never be silently replaced by its plain variant.
            return converted != null && converted.hasTagCompound()
                && converted.getTagCompound() != null
                && stack.tag.equals(
                    converted.getTagCompound()
                        .getNBTTagCompoundCopy());
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    static NBTTagCompound itemReceipt(ItemStack stack) {
        NBTTagCompound entry = stack.writeToNBT(new NBTTagCompound());
        entry.setInteger(RECOVERY_COUNT, stack.stackSize);
        return entry;
    }

    static ItemStack recoveryItem(NBTTagCompound receipt) {
        ItemStack stack = ItemStack.loadItemStackFromNBT(receipt);
        if (stack != null && receipt.hasKey(RECOVERY_COUNT, 3)) stack.stackSize = receipt.getInteger(RECOVERY_COUNT);
        return stack;
    }

    private static boolean sameRecovery(NBTTagCompound first, NBTTagCompound second) {
        for (Object raw : first.func_150296_c()) {
            String key = (String) raw;
            if (recoveryQuantityKey(key)) continue;
            if (!first.getTag(key)
                .equals(second.getTag(key))) return false;
        }
        for (Object raw : second.func_150296_c()) {
            String key = (String) raw;
            if (!recoveryQuantityKey(key) && !first.hasKey(key)) return false;
        }
        return true;
    }

    private static boolean recoveryQuantityKey(String key) {
        return "Count".equals(key) || RECOVERY_COUNT.equals(key) || RECOVERY_BYTES.equals(key);
    }

    /** Measure each persisted receipt once, without allocating another serialized copy of a large item tag. */
    private static long recoveryBytes(NBTTagCompound receipt) {
        if (receipt.hasKey(RECOVERY_BYTES, 4)) return receipt.getLong(RECOVERY_BYTES);
        ReceiptSizeOutput counter = new ReceiptSizeOutput();
        try {
            CompressedStreamTools.write(receipt, new DataOutputStream(counter));
        } catch (IOException invalidReceipt) {
            throw new IllegalStateException("Cannot measure persisted recovery receipt", invalidReceipt);
        }
        // The added ASCII long-tag field contributes its type, UTF key header/name and eight-byte value.
        long size = counter.bytes + 11 + RECOVERY_BYTES.length();
        receipt.setLong(RECOVERY_BYTES, size);
        return size;
    }

    private static final class ReceiptSizeOutput extends OutputStream {

        long bytes;

        @Override
        public void write(int value) {
            bytes++;
        }

        @Override
        public void write(byte[] values, int offset, int length) {
            bytes += length;
        }
    }

    private static ItemStack copy(ItemStack stack, int count) {
        ItemStack copied = stack.copy();
        copied.stackSize = count;
        return copied;
    }

    private static void add(Map<ItemStack, Integer> result, ItemStack stack, int count) {
        result.put(copy(stack, count), count);
    }

    /** Display only: a controller's own inventory never becomes a construction material source. */
    public static int controllerCount(IInventory controller, ItemStack stack, int limit) {
        if (controller == null || stack == null || stack.getItem() == null || limit <= 0) return 0;
        int maximum = limit;
        int total = 0;
        for (int slot = 0; slot < controller.getSizeInventory() && total < maximum; slot++) {
            if (controller instanceof gregtech.api.interfaces.tileentity.IGregTechTileEntity) {
                gregtech.api.interfaces.metatileentity.IMetaTileEntity machine = ((gregtech.api.interfaces.tileentity.IGregTechTileEntity) controller)
                    .getMetaTileEntity();
                if (machine == null || !machine.isValidSlot(slot)) continue;
            }
            total += matchingCount(controller.getStackInSlot(slot), stack, maximum - total);
        }
        return total;
    }

    static int mainCount(ItemStack[] inventory, int heldSlot, ItemStack stack, int limit) {
        if (inventory == null || stack == null || stack.getItem() == null || limit <= 0) return 0;
        int maximum = limit;
        int total = 0;
        for (int slot = 0; slot < inventory.length && total < maximum; slot++) {
            if (slot == heldSlot) continue;
            total += matchingCount(inventory[slot], stack, maximum - total);
        }
        return total;
    }

    private static int matchingCount(ItemStack candidate, ItemStack stack, int remaining) {
        return candidate != null && candidate.stackSize > 0
            && candidate.isItemEqual(stack)
            && ItemStack.areItemStackTagsEqual(candidate, stack) ? Math.min(remaining, candidate.stackSize) : 0;
    }

    static void insertRecovery(ItemStack[] inventory, int heldSlot, int inventoryLimit, ItemStack stack) {
        // InventoryPlayer's creative overflow path discards leftovers. Refunds must retain them.
        for (int slot = 0; slot < inventory.length && stack.stackSize > 0; slot++) {
            if (slot == heldSlot) continue;
            ItemStack target = inventory[slot];
            if (target == null || !target.isStackable()
                || !target.isItemEqual(stack)
                || !ItemStack.areItemStackTagsEqual(target, stack)) continue;
            int space = Math.min(target.getMaxStackSize(), inventoryLimit) - target.stackSize;
            int moved = Math.min(stack.stackSize, Math.max(0, space));
            target.stackSize += moved;
            stack.stackSize -= moved;
        }
        for (int slot = 0; slot < inventory.length && stack.stackSize > 0; slot++) {
            if (slot == heldSlot || inventory[slot] != null) continue;
            int moved = Math.min(stack.stackSize, Math.min(Math.max(1, stack.getMaxStackSize()), inventoryLimit));
            inventory[slot] = copy(stack, moved);
            stack.stackSize -= moved;
        }
    }

    private static void requireOne(ItemStack stack) {
        if (stack == null || stack.getItem() == null || stack.stackSize != 1) throw new IllegalArgumentException();
    }

    static Predicate<ItemStack> shellPredicate(ItemStack sample) {
        if (HologramRecovery.hasSeal(sample)) return candidate -> candidate != null && candidate.stackSize > 0
            && candidate.isItemEqual(sample)
            && ItemStack.areItemStackTagsEqual(candidate, sample);
        return candidate -> candidate != null && candidate.stackSize > 0
            && candidate.isItemEqual(sample)
            && !HologramRecovery.hasSeal(candidate)
            && HologramEssentia.allowsFuzzyShell(candidate);
    }

    private static boolean placeable(ItemStack stack) {
        return stack != null && stack.stackSize > 0
            && (stack.getItem() instanceof ItemBlock || stack.getItem() instanceof ItemMachines);
    }

    private static boolean addChoice(List<ItemStack> items, java.util.Set<HologramBlueprintResources.ExactKey> seen,
        ItemStack stack) {
        if (!placeable(stack) || seen.contains(HologramValues.lookupKey(stack))) return false;
        if (!seen.add(HologramValues.stackKey(stack))) return false;
        items.add(copy(stack, 1));
        return true;
    }
}
