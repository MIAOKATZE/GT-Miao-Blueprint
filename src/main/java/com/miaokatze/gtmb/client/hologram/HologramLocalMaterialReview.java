// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.client.hologram;

import static com.miaokatze.gtmb.client.hologram.HologramUiText.projectorOr;

import java.math.BigInteger;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.github.bsideup.jabel.Desugar;
import com.miaokatze.gtmb.hologram.HologramControllerMaterialCounts;
import com.miaokatze.gtmb.hologram.HologramMaterialQuote;
import com.miaokatze.gtmb.hologram.HologramMaterials;

/** Explicit bounded source pricing and detached stock comparison owned by the existing material pane. */
final class HologramLocalMaterialReview {

    private final HologramState source;
    private final NBTTagCompound settings;
    private final int selected, scope, layer;
    private final int[] selection;
    private final boolean sealedWholeTarget;
    final HologramNativeTargetReview hatchDelta;
    private int targetCount, unaccounted;
    private NBTTagCompound ordinaryTheory, theory, visible = new NBTTagCompound();
    private boolean voucherSelected;
    private ItemStack[] observed;
    private int observedSlot = -1;
    private HologramLocalMaterialIndex.Builder compactBuilder;
    private HologramLocalMaterialIndex.Review compactReview;
    private final java.util.IdentityHashMap<Object, NBTTagCompound> retainedTiles = new java.util.IdentityHashMap<>();
    private java.util.Iterator<it.unimi.dsi.fastutil.ints.Int2IntMap.Entry> compactAmounts;
    private java.util.PrimitiveIterator.OfInt compactReplacements;
    private int compactCursor;
    private String compactFamily;
    private final long compactNativeGeneration = com.miaokatze.gtmb.hologram.HologramStaticMaterials.nativeGeneration();
    private final long compactResourceGeneration = com.miaokatze.gtmb.api.ResourceContainers.generation();

    HologramLocalMaterialReview(HologramState source, NBTTagCompound settings) {
        this(source, settings, null);
    }

    HologramLocalMaterialReview(HologramState source, NBTTagCompound settings, HologramSelection selectedMaterials) {
        this(source, settings, selectedMaterials, false);
    }

    HologramLocalMaterialReview(HologramState source, NBTTagCompound settings, HologramSelection selectedMaterials,
        boolean sealedWholeTarget) {
        this.source = source;
        this.sealedWholeTarget = sealedWholeTarget;
        this.settings = (NBTTagCompound) settings.copy();
        selected = settings.hasKey("selected", 3) ? settings.getInteger("selected") : -1;
        scope = settings.getInteger("scope");
        layer = settings.getInteger("layer");
        selection = this.settings.getIntArray("selectedIndices");
        hatchDelta = source.data.getBoolean("localStandardController") ? new HologramNativeTargetReview(source) : null;
        if (hatchDelta != null) {
            if (hatchDelta.ready()) {
                targetCount = hatchDelta.exchanges + hatchDelta.turns + hatchDelta.removals;
                ordinaryTheory = hatchDelta.theory;
                applyVoucherChoice();
            }
            return;
        }
        if (source.nativeViewport != null) {
            var result = scope == 2 && selection.length > 1 && selectedMaterials != null
                ? selectedMaterials.materialResult(source)
                : source.nativeViewport.material(scope, layer, selected, selection);
            if (result != null) {
                ordinaryTheory = theory = result.theory();
                targetCount = result.targets();
                unaccounted = theory.getInteger("unaccounted");
            }
        } else if (source.compactViewport != null) {
            compactBuilder = new HologramLocalMaterialIndex.Builder(source.data, false);
            var amounts = source.compactViewport.materialAmounts(scope, layer);
            if (scope != 2 && amounts != null) {
                compactReplacements = source.compactMaterialReplacements();
                if (compactReplacements != null) compactAmounts = amounts.int2IntEntrySet()
                    .iterator();
            }
        } else if (source.localMaterialIndex != null && source.localMaterialIndex.current()) {
            HologramLocalMaterialIndex.Result result = source.localMaterialIndex.select(
                source.cells,
                scope,
                layer,
                selected,
                selection,
                scope == 0 || selectedMaterials == null ? null : selectedMaterials.materialResult(source));
            if (result == null) return;
            ordinaryTheory = theory = result.theory();
            targetCount = result.targets();
            unaccounted = theory.getInteger("unaccounted");
        }
    }

    private final HologramClientMaterialStock stock = new HologramClientMaterialStock();
    private boolean closed;

    void close() {
        closed = true;
        stock.close();
        compactBuilder = null;
        compactReview = null;
        compactAmounts = null;
        compactReplacements = null;
        retainedTiles.clear();
    }

    boolean current(HologramState state, int layer) {
        if (hatchDelta != null) return !closed && source.cells == state.cells
            && source.session.equals(state.session)
            && source.data.getString("generation")
                .equals(state.data.getString("generation"))
            && !state.data.getBoolean("targetClosed")
            && source.data.getLong("nativeTargetRevision") == state.data.getLong("nativeTargetRevision")
            && source.data.getInteger("nativeAction") == state.data.getInteger("nativeAction")
            && (state.data.getBoolean("nativeTargetReady")
                || HologramPlacementConfirmation.nativeDemolitionReview(state.data));
        if (source.nativeViewport != null)
            return !closed && source == state && this.layer == layer && source.nativeViewport.currentProviders();
        if (source.compactViewport != null) return !closed && compactCurrent(state, layer);
        return !closed && source.localMaterialIndex == state.localMaterialIndex
            && state.localMaterialIndex != null
            && state.localMaterialIndex.current()
            && (sealedWholeTarget || !state.data.getBoolean("capturePending"))
            && sameScope(state, layer);
    }

    private boolean compactCurrent(HologramState state, int layer) {
        return source.cells == state.cells && source.compactViewport == state.compactViewport
            && sameScope(state, layer)
            && compactNativeGeneration == com.miaokatze.gtmb.hologram.HologramStaticMaterials.nativeGeneration()
            && compactResourceGeneration == com.miaokatze.gtmb.api.ResourceContainers.generation();
    }

    boolean matchesConfiguration(NBTTagCompound active) {
        return settings.equals(active);
    }

    boolean wholeLedgerStillSelected(NBTTagCompound active) {
        return sealedWholeTarget && matchesConfiguration(active);
    }

    private boolean sameScope(HologramState state, int layer) {
        return source.session.equals(state.session) && source.data.getString("generation")
            .equals(state.data.getString("generation"))
            && source.data.getLong("planRevision") == state.data.getLong("planRevision")
            && source.data.getInteger("mode") == state.data.getInteger("mode")
            && source.data.getString("activeStructure")
                .equals(state.data.getString("activeStructure"))
            && !state.data.getBoolean("localPlanPending")
            && !state.data.getBoolean("targetClosed")
            && this.layer == layer;
    }

    NBTTagCompound settings() {
        return (NBTTagCompound) settings.copy();
    }

    boolean ready() {
        return !closed && theory != null;
    }

    NBTTagCompound visible() {
        NBTTagCompound local = visible;
        if (sourceSettings().containers || sourceSettings().me) {
            local = (NBTTagCompound) visible.copy();
            var rows = local.getTagList("rows", 10);
            for (int i = 0; i < rows.tagCount(); i++) {
                var row = rows.getCompoundTagAt(i);
                // An exact count that covers demand bounds the shortfall even while other sources are unknown.
                if (row.getBoolean("availableKnown") && "0".equals(row.getString("missingExact")))
                    row.setBoolean("localInventoryCoversDemand", true);
                row.setBoolean("availableKnown", false);
            }
        }
        return stock.overlay(local);
    }

    String scopeLabel() {
        return scope == 2 ? projectorOr("native.ui.target_materials_in_the_selected_scope", "已选范围的目标材料")
            : projectorOr("native.ui.target_materials_in_the_current_scope", "当前范围的目标材料");
    }

    String status() {
        if (hatchDelta != null) return hatchDelta.status();
        if (!ready() && source.compactViewport != null)
            return projectorOr("native.ui.updating_the_complete_target", "正在更新当前完整目标。");
        if (!ready() && source.nativeViewport != null)
            return projectorOr("native.ui.this_scope_is_not_calculated_it_cannot", "此范围尚未核算，不能作为零用量");
        if (!ready())
            return projectorOr("native.ui.this_source_has_not_supplied_material_totals", "当前来源尚未提供材料汇总，请重新读取结构");
        String status = targetCount + (" " + projectorOr("native.ui.target_cells", "个目标格"));
        if (unaccounted > 0)
            status += " · " + unaccounted + (" " + projectorOr("native.ui.uncalculated_cells", "格未核算"));
        if (theory.getBoolean("alternatives") || theory.getBoolean("cacheReviewRequired")) status += (" " + projectorOr(
            "native.ui.alternatives_or_device_caches_require_construction_verification",
            "· 替代料或设备缓存待施工核验"));
        return status;
    }

    boolean empty() {
        return ready() && targetCount == 0;
    }

    private int compactWorkSize() {
        return scope == 2 ? selection.length > 0 ? selection.length : selected >= 0 ? 1 : 0 : source.cells.size();
    }

    void advance(long deadline, int maxCells) {
        if (closed) return;
        if (hatchDelta != null) return;
        if (compactBuilder != null) {
            int work = 0;
            if (scope == 3 && compactFamily == null)
                compactFamily = selected >= 0 && selected < source.cells.size() ? source.cells.get(selected).family
                    : "";
            var view = source.compactViewport;
            if (compactAmounts != null) {
                while (compactAmounts.hasNext() && work++ < maxCells && System.nanoTime() < deadline) {
                    var row = compactAmounts.next();
                    var example = view.materialExample(row.getIntKey());
                    if (compactInScope(example, false)) addCompactMaterial(
                        example,
                        example,
                        row.getIntValue(),
                        () -> view.compactMaterial(row.getIntKey()));
                }
                if (compactAmounts.hasNext()) return;
                while (compactReplacements.hasNext() && work++ < maxCells && System.nanoTime() < deadline) {
                    int rank = compactReplacements.nextInt();
                    var before = view.descriptorAt(rank);
                    var after = source.cells.get(rank);
                    if (compactInScope(before, false) && (scope != 1 || view.materialLayer(rank) == layer))
                        addCompactMaterial(before, before, -1, () -> view.privateMaterial(rank));
                    if (compactInScope(after, true))
                        addCompactMaterial(after, before, 1, () -> view.privateMaterial(rank));
                }
                if (compactReplacements.hasNext()) return;
                compactAmounts = null;
                compactReplacements = null;
            } else {
                // Explicit selections contain their own ordinals. Recover old overlay topologies through the same rows.
                while (compactCursor < compactWorkSize() && work++ < maxCells && System.nanoTime() < deadline) {
                    int offset = compactCursor++;
                    int rank = scope == 2 ? selection.length > 0 ? selection[offset] : selected : offset;
                    if (rank < 0 || rank >= source.cells.size()) continue;
                    var cell = source.cells.get(rank);
                    if (!compactInScope(cell, true)) continue;
                    var base = rank < view.size() ? view.descriptorAt(rank) : cell;
                    addCompactMaterial(cell, base, 1, () -> rank < view.size() ? view.privateMaterial(rank) : null);
                }
                if (compactCursor < compactWorkSize()) return;
            }
            compactReview = compactBuilder.review();
            compactBuilder = null;
            retainedTiles.clear();
        }
        if (compactReview != null && compactReview.advance(deadline, maxCells)) {
            var result = compactReview.result();
            compactReview = null;
            ordinaryTheory = theory = result.theory();
            targetCount = result.targets();
            unaccounted = theory.getInteger("unaccounted");
            visible = stockRows(theory, null, -1);
        }
    }

    private boolean compactInScope(HologramState.Cell cell, boolean coordinate) {
        return (scope != 1 || !coordinate || cell.dy == layer)
            && (scope != 3 || !compactFamily.isEmpty() && compactFamily.equals(cell.family));
    }

    private void addCompactMaterial(HologramState.Cell cell, HologramState.Cell descriptor, int count,
        java.util.function.Supplier<NBTTagCompound> payload) {
        Object identity = descriptor.descriptorIdentity();
        if (!retainedTiles.containsKey(identity)) {
            NBTTagCompound material = payload.get();
            retainedTiles.put(
                identity,
                material != null && material.hasKey("previewTile", 10) ? material.getCompoundTag("previewTile") : null);
        }
        NBTTagCompound retained = retainedTiles.get(identity);
        boolean selective = source.data.hasKey("retainedNbtKeys")
            || source.data.hasKey("retainNbt") && !source.data.getBoolean("retainNbt")
            || source.data.hasKey("retainCovers") && !source.data.getBoolean("retainCovers")
            || source.data.hasKey("processingNbt")
            || source.data.hasKey("semanticNbt")
            || source.data.hasKey("quantumGroupingNbt");
        compactBuilder.add(
            cell,
            count,
            retained,
            selective && (retained != null || cell.targetStack != null && cell.targetStack.hasTagCompound()));
    }

    void tick(ItemStack[] inventory, int protectedSlot) {
        if (closed) return;
        advance(System.nanoTime() + 3_000_000L, 8192);
        refresh(inventory, protectedSlot);
        if (theory != null) stock.tick(theory, sourceSettings());
    }

    HologramMaterials.Settings sourceSettings() {
        var selected = new HologramMaterials.Settings();
        selected.main = !settings.hasKey("materialMain") || settings.getBoolean("materialMain");
        selected.containers = !settings.hasKey("materialContainers") || settings.getBoolean("materialContainers");
        selected.me = !settings.hasKey("materialMe") || settings.getBoolean("materialMe");
        selected.priority = settings.getInteger("materialPriority");
        selected.recoveryDestination = settings.getInteger("demolitionDestination");
        return selected;
    }

    void refreshSources() {
        stock.refresh();
    }

    boolean hasVoucherDemand() {
        if (closed || ordinaryTheory == null) return false;
        if (ordinaryTheory.hasKey("voucherDemand", 1)) return ordinaryTheory.getBoolean("voucherDemand");
        NBTTagList rows = ordinaryTheory.getTagList("rows", 10);
        for (int i = 0; i < rows.tagCount(); i++) if (rows.getCompoundTagAt(i)
            .getLong("voucherWaivable") > 0) return true;
        return false;
    }

    void setVoucherSelected(boolean selected) {
        selected &= hasVoucherDemand();
        if (voucherSelected == selected) return;
        voucherSelected = selected;
        applyVoucherChoice();
        stock.invalidateDemand();
    }

    private void applyVoucherChoice() {
        theory = ordinaryTheory;
        if (voucherSelected) {
            theory = (NBTTagCompound) theory.copy();
            NBTTagList rows = theory.getTagList("rows", 10);
            for (int i = 0; i < rows.tagCount(); i++) {
                var row = rows.getCompoundTagAt(i);
                long covered = row.getLong("voucherWaivable");
                if (covered <= 0) continue;
                var need = new BigInteger(HologramMaterialReview.amount(row, "required"))
                    .subtract(BigInteger.valueOf(covered))
                    .max(BigInteger.ZERO);
                row.setBoolean("voucherEligible", true);
                row.setString("requiredExact", need.toString());
                row.setString("missingExact", need.toString());
                row.setLong(
                    "required",
                    need.min(BigInteger.valueOf(Long.MAX_VALUE))
                        .longValue());
                row.setLong("missing", row.getLong("required"));
            }
        }
        visible = stockRows(theory, observed, observedSlot);
    }

    boolean orderAvailable() {
        return ready() && sourceSettings().me && stock.ready();
    }

    String orderLabel() {
        return stock.orderLabel();
    }

    void order(HologramOrderSnapshot.Source source, java.util.function.BooleanSupplier current) {
        if (orderAvailable()) stock.order(theory, sourceSettings(), source, current);
    }

    String sourceNotice() {
        return stock.message();
    }

    void refresh(ItemStack[] inventory, int protectedSlot) {
        if (closed || theory == null) return;
        if (!settings.getBoolean("materialMain")) inventory = null;
        if (visible.hasKey("rows", 9) && observedSlot == protectedSlot
            && sameInventory(observed, inventory, protectedSlot)) return;
        if (observedSlot >= 0) stock.invalidateDemand();
        observedSlot = protectedSlot;
        observed = copyInventory(inventory, protectedSlot);
        visible = stockRows(theory, observed, protectedSlot);
    }

    static HologramControllerMaterialCounts.Contribution contribution(HologramState state, HologramState.Cell cell) {
        int x = state.data.getInteger("x"), y = state.data.getInteger("y"), z = state.data.getInteger("z");
        if (cell.excluded || !cell.inScope
            || cell.anchor
            || "minecraft:air".equals(cell.wantId)
            || cell.x == x && cell.y == y && cell.z == z
            || HologramControllerMaterialCounts.sourceWater(cell.capturedNativeTarget(), x, y, z))
            return HologramControllerMaterialCounts.EXCLUDED;
        return HologramControllerMaterialCounts
            .material(cell.targetStack, cell.missingBlock || cell.iconOnly || cell.block(false) == null);
    }

    private static boolean sameInventory(ItemStack[] old, ItemStack[] current, int protectedSlot) {
        if (old == null || current == null) return old == current;
        if (old.length != current.length) return false;
        for (int i = 0; i < old.length; i++)
            if (i != protectedSlot && !ItemStack.areItemStacksEqual(old[i], current[i])) return false;
        return true;
    }

    private static ItemStack[] copyInventory(ItemStack[] inventory, int protectedSlot) {
        if (inventory == null) return null;
        ItemStack[] copy = new ItemStack[inventory.length];
        for (int i = 0; i < inventory.length; i++)
            if (i != protectedSlot && inventory[i] != null) copy[i] = inventory[i].copy();
        return copy;
    }

    @Desugar
    private record ItemIdentity(Item item, int damage, NBTTagCompound tag) {

        static ItemIdentity of(ItemStack stack) {
            return new ItemIdentity(stack.getItem(), stack.getItemDamage(), stack.getTagCompound());
        }
    }

    /** Detached exact counts only. An unavailable/disabled source is not measured as zero. */
    static NBTTagCompound stockRows(NBTTagCompound theory, ItemStack[] inventory, int protectedSlot) {
        return stockRows(theory, inventory, protectedSlot, HologramMaterialQuote::readItem);
    }

    /** Same exact local stock arithmetic for rows that already have a client-owned item identity. */
    static NBTTagCompound stockRows(NBTTagCompound theory, ItemStack[] inventory, int protectedSlot,
        Function<NBTTagCompound, ItemStack> rowIdentity) {
        NBTTagCompound visible = (NBTTagCompound) theory.copy();
        visible.removeTag("complete");
        visible.setBoolean("localEstimate", true);
        Map<ItemIdentity, Long> stock = new HashMap<>();
        if (inventory != null) for (int i = 0; i < inventory.length; i++) {
            ItemStack stack = inventory[i];
            if (i != protectedSlot && stack != null && stack.getItem() != null && stack.stackSize > 0)
                stock.merge(ItemIdentity.of(stack), (long) stack.stackSize, Long::sum);
        }
        NBTTagList rows = visible.getTagList("rows", 10);
        for (int i = 0; i < rows.tagCount(); i++) {
            NBTTagCompound row = rows.getCompoundTagAt(i);
            row.setBoolean("availableKnown", false);
            if (inventory == null || !"item".equals(row.getString("kind"))) continue;
            ItemStack item = rowIdentity.apply(row);
            if (item == null) continue;
            long available = stock.getOrDefault(ItemIdentity.of(item), 0L);
            String required = HologramMaterialReview.amount(row, "required");
            row.setBoolean("availableKnown", true);
            row.setLong("available", available);
            row.setString(
                "missingExact",
                new BigInteger(required).subtract(BigInteger.valueOf(available))
                    .max(BigInteger.ZERO)
                    .toString());
        }
        return visible;
    }
}
