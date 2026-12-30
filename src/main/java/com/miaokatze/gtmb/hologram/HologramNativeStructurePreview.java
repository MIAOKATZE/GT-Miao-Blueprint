// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import java.util.function.Supplier;

import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;

import com.gtnewhorizon.structurelib.StructureEvent.StructureElementVisitedEvent;
import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.gtnewhorizon.structurelib.structure.IStructureDefinition;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.IStructureElementChain;

import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;

/** Compatibility boundary for capture/render consumers; generation belongs to the projector simulation. */
public final class HologramNativeStructurePreview implements AutoCloseable {

    private static final int MAX_CANDIDATES = 128;
    private final HologramProjectorSimulation simulation;

    HologramNativeStructurePreview(TileEntity controller, Object context, IConstructable constructable,
        boolean structureCompat, ItemStack trigger) throws IOException {
        this(controller, context, constructable, structureCompat, trigger, null, null);
    }

    HologramNativeStructurePreview(TileEntity controller, Object context, IConstructable constructable,
        boolean structureCompat, ItemStack trigger, ControllerFactory factory) throws IOException {
        this(controller, context, constructable, structureCompat, trigger, factory, null);
    }

    HologramNativeStructurePreview(TileEntity controller, Object context, IConstructable constructable,
        boolean structureCompat, ItemStack trigger, ControllerFactory factory,
        com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing facing) throws IOException {
        this(controller, context, constructable, structureCompat, trigger, factory, facing, false);
    }

    HologramNativeStructurePreview(TileEntity controller, Object context, IConstructable constructable,
        boolean structureCompat, ItemStack trigger, ControllerFactory factory,
        com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing facing, boolean construction)
        throws IOException {
        simulation = new HologramProjectorSimulation(
            controller,
            context,
            constructable,
            trigger,
            factory,
            facing,
            construction);
    }

    public static void install() {
        HologramProjectorSimulation.install();
    }

    boolean advance(long deadline) throws IOException {
        return simulation.step(deadline);
    }

    void configure(net.minecraft.nbt.NBTTagCompound settings) {
        simulation.configure(settings);
    }

    void useFormedPieces(List<HologramFormedStructure.Piece> pieces,
        Long2ObjectMap<HologramLocalControllerCapture.FormedHatch> hatches) throws IOException {
        simulation.useFormedPieces(pieces, hatches);
    }

    void collectTopologyAir() {
        simulation.collectTopologyAir();
    }

    IStructureElement<?> topologyAirAt(int x, int y, int z) {
        return simulation.topologyAirAt(new HologramProjectorSimulation.Position(x, y, z));
    }

    static void piece(IStructureDefinition<?> definition, Object context, ItemStack signal, World world) {
        HologramProjectorSimulation.piece(definition, context, signal, world);
    }

    static void piece(Object context, ItemStack signal) {
        HologramProjectorSimulation.piece(null, context, signal, null);
    }

    static boolean consumesHint(World world) {
        return HologramProjectorSimulation.consumesHint(world);
    }

    HologramNativePreviewWorld targetWorld() {
        return simulation.world;
    }

    TileEntity targetController() {
        return simulation.controller;
    }

    Object targetContext() {
        return simulation.context;
    }

    boolean checkTargetStructure() {
        return simulation.checkStructure();
    }

    boolean hasNativePreset() {
        return simulation.nativePreset != null;
    }

    String selectionResult(NBTTagCompound profile) {
        return simulation.probe.selectionResult(profile);
    }

    void installedHatchSource(
        java.util.function.Function<HologramNativeTargetPlan.Offset, HologramProjectorProbe.InstalledHatch> source) {
        simulation.probe.installedHatchSource(source);
    }

    boolean hasRequiredPresetHatches() {
        var installed = simulation.world.installedHatches();
        for (ItemStack model : simulation.nativePreset.requiredModels()) {
            var required = gregtech.common.blocks.ItemMachines.getMetaTileEntity(model);
            if (required == null || installed.keySet()
                .stream()
                .noneMatch(
                    id -> required.getClass()
                        .isInstance(gregtech.api.GregTechAPI.METATILEENTITIES[id])))
                return false;
        }
        return true;
    }

    boolean inheritTopologyMember(int x, int y, int z, HologramFormedMember member) throws IOException {
        World previous = simulation.controller.getWorldObj();
        boolean recording = simulation.world.edit(true);
        boolean updates = HologramGtMachineUpdates.isCurrentThreadEnabled();
        try {
            simulation.controller.setWorldObj(simulation.world);
            if (updates) HologramGtMachineUpdates.setCurrentThreadEnabled(false);
            return simulation.probe.inheritTopologyMember(new HologramProjectorSimulation.Position(x, y, z), member);
        } finally {
            simulation.world.edit(recording);
            simulation.controller.setWorldObj(previous);
            if (HologramGtMachineUpdates.isCurrentThreadEnabled() != updates)
                HologramGtMachineUpdates.setCurrentThreadEnabled(updates);
        }
    }

    String diagnostics() {
        return "construct=" + simulation.constructCalls
            + " survival="
            + simulation.survivalCalls
            + " replay="
            + simulation.replayCalls
            + " result="
            + simulation.nativeResult;
    }

    boolean hatchSlotAt(int x, int y, int z) {
        return simulation.probe.hatchSlot(new HologramProjectorSimulation.Position(x, y, z));
    }

    ItemStack defaultCasingAt(int dx, int dy, int dz) {
        var anchor = simulation.controller;
        var casing = simulation.probe.casingAt(
            new HologramProjectorSimulation.Position(anchor.xCoord + dx, anchor.yCoord + dy, anchor.zCoord + dz));
        return casing == null ? null : casing.copy();
    }

    boolean acceptsHatchChoice(int dx, int dy, int dz, ItemStack stack) {
        var controller = simulation.controller;
        var position = new HologramProjectorSimulation.Position(
            controller.xCoord + dx,
            controller.yCoord + dy,
            controller.zCoord + dz);
        return inspectDeclaration(() -> simulation.probe.acceptsHatchChoice(position, stack));
    }

    java.util.Set<HologramNativeTargetPlan.Offset> hatchPlacementCandidates(ItemStack stack) {
        return inspectDeclaration(() -> simulation.probe.hatchPlacementCandidates(stack));
    }

    boolean reviseChoices(net.minecraft.nbt.NBTTagCompound configuration,
        java.util.Map<HologramNativeTargetPlan.Offset, net.minecraft.nbt.NBTTagCompound> changes,
        HologramProjectorProbe.PresetPatch patch) throws IOException {
        World previous = simulation.controller.getWorldObj();
        boolean recording = simulation.world.edit(true);
        boolean updates = HologramGtMachineUpdates.isCurrentThreadEnabled();
        try {
            simulation.controller.setWorldObj(simulation.world);
            if (updates) HologramGtMachineUpdates.setCurrentThreadEnabled(false);
            return simulation.probe.reviseChoices(configuration, changes, patch);
        } finally {
            simulation.world.edit(recording);
            simulation.controller.setWorldObj(previous);
            if (updates) HologramGtMachineUpdates.setCurrentThreadEnabled(true);
        }
    }

    int passes() {
        return simulation.rounds;
    }

    int nativeResult() {
        return simulation.nativeResult;
    }

    int retainedMaterialCount() {
        return simulation.world.retainedMaterialCount();
    }

    int extraDisplayCells() {
        return 0;
    }

    boolean optionalWaterAt(int x, int y, int z) {
        return !simulation.optionalWater.isEmpty()
            && simulation.optionalWater.contains(new HologramProjectorSimulation.Position(x, y, z));
    }

    java.util.Set<HologramNativeTargetPlan.Offset> visitedOffsets() {
        java.util.Set<HologramNativeTargetPlan.Offset> result = new java.util.LinkedHashSet<>();
        for (var p : simulation.elements.keySet()) result.add(
            new HologramNativeTargetPlan.Offset(
                p.x() - simulation.controller.xCoord,
                p.y() - simulation.controller.yCoord,
                p.z() - simulation.controller.zCoord));
        return result;
    }

    Iterator<HologramProjectorSimulation.Position> visitedPositions() {
        return simulation.elements.keySet()
            .iterator();
    }

    int defaultFacing(int x, int y, int z, ItemStack sample) {
        return simulation.probe.defaultFacing(new HologramProjectorSimulation.Position(x, y, z), sample);
    }

    int facingMask(int x, int y, int z, ItemStack sample) {
        World previous = simulation.controller.getWorldObj();
        boolean recording = simulation.world.edit(true);
        simulation.controller.setWorldObj(simulation.world);
        boolean updates = HologramGtMachineUpdates.isCurrentThreadEnabled();
        try {
            if (updates) HologramGtMachineUpdates.setCurrentThreadEnabled(false);
            return simulation.probe.facingMask(new HologramProjectorSimulation.Position(x, y, z), sample);
        } finally {
            simulation.world.edit(recording);
            simulation.controller.setWorldObj(previous);
            if (updates) HologramGtMachineUpdates.setCurrentThreadEnabled(true);
        }
    }

    IStructureElement<?> elementAt(int x, int y, int z) {
        return simulation.elements.get(new HologramProjectorSimulation.Position(x, y, z));
    }

    ItemStack triggerAt(int x, int y, int z) {
        return simulation.signalAt(new HologramProjectorSimulation.Position(x, y, z));
    }

    Iterator<HologramNativePreviewWorld.Placement> placements() {
        return simulation.world.placements();
    }

    HologramChannelTrace.Report channels() {
        return simulation.channels;
    }

    IStructureDefinition<?> definition() {
        return simulation.definition;
    }

    NBTTagList description() {
        return simulation.description;
    }

    HologramCapture.Cell targetCell(HologramNativePreviewWorld.Placement p) {
        return HologramCapture.nativePreviewCell(p, elementAt(p.x(), p.y(), p.z()), triggerAt(p.x(), p.y(), p.z()));
    }

    HologramCapture.Cell cell(HologramNativePreviewWorld.Placement p) {
        HologramCapture.Cell cell = targetCell(p);
        World previous = simulation.controller.getWorldObj();
        simulation.controller.setWorldObj(simulation.world);
        try {
            readCandidates(
                cell,
                simulation.probe.query(
                    cell.element,
                    new HologramProjectorSimulation.Position(p.x(), p.y(), p.z()),
                    cell.elementTrigger),
                isChain(cell.element),
                simulation.items::catalog,
                Collections::emptyList);
        } finally {
            simulation.controller.setWorldObj(previous);
        }
        return cell;
    }

    HologramCapture.Cell candidateCell(int x, int y, int z, String role) {
        HologramCapture.Cell cell = new HologramCapture.Cell(elementAt(x, y, z), x, y, z, triggerAt(x, y, z), true);
        cell.role = role;
        cell.candidates = nativeOffers(cell.element, x, y, z, cell.elementTrigger);
        return cell;
    }

    List<ItemStack> nativeOffers(IStructureElement<?> element, int x, int y, int z, ItemStack signal) {
        return inspectDeclaration(
            () -> simulation.probe.selectedOffers(element, new HologramProjectorSimulation.Position(x, y, z), signal));
    }

    private <T> T inspectDeclaration(java.util.function.Supplier<T> inspect) {
        World previous = simulation.controller.getWorldObj();
        boolean recording = simulation.world.edit(true);
        boolean updates = HologramGtMachineUpdates.isCurrentThreadEnabled();
        simulation.controller.setWorldObj(simulation.world);
        try {
            if (updates) HologramGtMachineUpdates.setCurrentThreadEnabled(false);
            return inspect.get();
        } finally {
            simulation.world.edit(recording);
            if (updates) HologramGtMachineUpdates.setCurrentThreadEnabled(true);
            simulation.controller.setWorldObj(previous);
        }
    }

    @FunctionalInterface
    interface ControllerFactory {

        TileEntity create() throws IOException;
    }

    public static final class VisitedListener {

        @SubscribeEvent
        public void elementVisited(StructureElementVisitedEvent event) {
            HologramProjectorSimulation.visited(event);
        }
    }

    static boolean isChain(IStructureElement<?> element) {
        for (IStructureElement<?> part : HologramElementCatalog.parts(element))
            if (part instanceof IStructureElementChain) return true;
        return false;
    }

    static void readCandidates(HologramCapture.Cell cell, IStructureElement.BlocksToPlace blocks, boolean chain,
        Supplier<List<ItemStack>> catalog, Supplier<List<ItemStack>> coldOffers) {
        Map<HologramBlueprintResources.ExactKey, ItemStack> stacks = new LinkedHashMap<>();
        boolean complete = false;
        if (blocks != null) try {
            complete = readSettledOffers(stacks, blocks, chain, catalog);
        } catch (RuntimeException | LinkageError unavailable) {
            // A bad settled predicate still must not erase independently proved manual options or lift auto
            // eligibility.
            stacks.clear();
        }
        int nativeCount = stacks.size();
        if (nativeCount < MAX_CANDIDATES) for (ItemStack candidate : coldOffers.get()) {
            add(stacks, candidate);
            if (stacks.size() == MAX_CANDIDATES) break;
        }
        boolean supplemental = stacks.size() > nativeCount;
        cell.nativeCandidateCount = supplemental ? nativeCount : -1;
        cell.candidates = new ArrayList<>(stacks.values());
        cell.candidateComplete = complete && !supplemental;
        cell.candidateBoundary = supplemental ? "本地目录含空结构的仓室候选，不代表自动补仓"
            : complete ? "" : blocks == null ? "原生结构元素未提供可读取选项" : "选项来自本地物品目录";
    }

    private static boolean readSettledOffers(Map<HologramBlueprintResources.ExactKey, ItemStack> stacks,
        IStructureElement.BlocksToPlace blocks, boolean chain, Supplier<List<ItemStack>> catalog) {
        Iterable<ItemStack> listed = blocks.getStacks();
        // StructureLib chains can return a partial stack iterable alongside the full combined predicate.
        boolean complete = listed != null && !chain;
        if (listed != null) {
            int count = 0;
            for (ItemStack stack : listed) {
                if (count++ >= MAX_CANDIDATES || stack == null || stack.getItem() == null) {
                    complete = false;
                    break;
                }
                if (stack.getItemDamage() < 0 || stack.getItemDamage() == 32767) {
                    complete = false;
                    continue;
                }
                add(stacks, stack);
            }
        }
        if (!complete) {
            Predicate<ItemStack> predicate = blocks.getPredicate();
            if (predicate != null) for (ItemStack candidate : catalog.get()) {
                if (stacks.size() >= MAX_CANDIDATES) break;
                ItemStack sample = HologramNativePreviewItems.match(predicate, candidate);
                if (sample != null && sample.getItemDamage() >= 0 && sample.getItemDamage() != 32767)
                    add(stacks, sample);
                if (stacks.size() == MAX_CANDIDATES) break;
            }
        }
        return complete;
    }

    private static void add(Map<HologramBlueprintResources.ExactKey, ItemStack> stacks, ItemStack stack) {
        ItemStack copy = stack.copy();
        copy.stackSize = 1;
        stacks.putIfAbsent(HologramValues.stackKey(copy), copy);
    }

    @Override
    public void close() {
        simulation.close();
    }
}
