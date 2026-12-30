// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
// Independent native API implementation; flow references GTNL ProjectorHatchProbe/ProjectorPlanApplier at
// ea917993f634158bc65945b7a58d69257936712c.
package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.World;
import net.minecraftforge.common.util.ForgeDirection;

import com.gtnewhorizon.structurelib.alignment.constructable.ChannelDataAccessor;
import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;
import com.gtnewhorizon.structurelib.structure.AutoPlaceEnvironment;
import com.gtnewhorizon.structurelib.structure.IStructureElement;

import gregtech.api.GregTechAPI;
import gregtech.api.interfaces.IHatchElement;
import gregtech.api.interfaces.INEIPreviewModifier;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.api.metatileentity.implementations.MTEHatch;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.common.blocks.ItemMachines;
import gregtech.common.tileentities.machines.multi.beamcrafting.MTELargeHadronCollider;

/** Per-position native query, place/check, default casing restoration and requested-choice application. */
final class HologramProjectorProbe {

    private final HologramProjectorSimulation simulation;
    private java.util.Iterator<HologramProjectorSimulation.Position> discovery;
    private final Set<HologramProjectorSimulation.Position> validated = new LinkedHashSet<>();
    private final Map<IStructureElement<?>, Map<String, ItemStack>> casingProposals = new IdentityHashMap<>();
    private final Map<IStructureElement<?>, List<ItemStack>> inheritedVariants = new IdentityHashMap<>();
    private int applyStage, pinCursor;
    private int materialCursor;
    private Set<HologramProjectorSimulation.Position> selectedShells;
    private final HologramDeclarationCollector materialDeclarations = new HologramDeclarationCollector();
    private java.util.Iterator<Map.Entry<HologramProjectorSimulation.Position, ItemStack>> casingCursor;
    private java.util.Iterator<HologramProjectorSimulation.Position> slotCursor, rawCursor;
    private java.util.Iterator<HologramNativePreviewWorld.Placement> mandatoryCursor;
    private final Set<String> mandatory = new LinkedHashSet<>();
    private final Map<IHatchElement<?>, Integer> selectionRequirements = new LinkedHashMap<>();
    private final Set<IStructureElement<?>> selectionDeclarations = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Set<HologramProjectorSimulation.Position> pinnedPositions = new LinkedHashSet<>();
    private final Set<HologramProjectorSimulation.Position> rawPinned = new LinkedHashSet<>();
    private final Set<HologramProjectorSimulation.Position> explicitPositions = new HashSet<>();
    private java.util.function.Function<HologramNativeTargetPlan.Offset, InstalledHatch> installedHatch;
    private boolean siteOnlyRawPins;
    private HologramNativePreviewItems selectedSource;
    private java.util.Iterator<HologramProjectorSimulation.Position> requiredCursor;
    private boolean requiredFilled;
    private long requiredBefore;
    private final Map<HologramProjectorSimulation.Position, ItemStack> casings = new LinkedHashMap<>();
    private final Map<HologramProjectorSimulation.Position, List<ItemStack>> slots = new LinkedHashMap<>();
    private final Map<HologramProjectorSimulation.Position, ItemStack> rawSeeds = new LinkedHashMap<>();
    private final Map<HologramProjectorSimulation.Position, ForgeDirection> rawFacings = new LinkedHashMap<>();
    // Per-run native declaration proposals only; every coordinate is still checked against its actual context.
    private final Map<IStructureElement<?>, Map<String, List<ItemStack>>> proposals = new IdentityHashMap<>();
    private final Map<IStructureElement<?>, Map<ItemStack, Boolean>> nativePortKinds = new IdentityHashMap<>();
    private List<ItemStack> presetModels;
    private List<HologramProjectorSimulation.Position> presetPositions;
    private int presetCursor, installedCursor;
    private Map<HologramProjectorSimulation.Position, SavedPlacement> presetRollback;

    @com.github.bsideup.jabel.Desugar
    private record SavedPlacement(Block block, int meta, NBTTagCompound tile, ItemStack material) {}

    @com.github.bsideup.jabel.Desugar
    record InstalledHatch(ItemStack stack, int facing) {}

    HologramProjectorProbe(HologramProjectorSimulation simulation) {
        this.simulation = simulation;
    }

    void installedHatchSource(java.util.function.Function<HologramNativeTargetPlan.Offset, InstalledHatch> source) {
        installedHatch = source;
    }

    private static boolean hatch(ItemStack stack) {
        return HologramCellPolicy.hatchTier(stack) != Integer.MAX_VALUE;
    }

    private ItemStack material(HologramProjectorSimulation.Position p) {
        ItemStack paid = simulation.world.materialAt(p.x(), p.y(), p.z());
        if (paid != null) return paid;
        TileEntity tile = simulation.world.getTileEntity(p.x(), p.y(), p.z());
        if (tile instanceof IGregTechTileEntity gt)
            return new ItemStack(simulation.world.getBlock(p.x(), p.y(), p.z()), 1, gt.getMetaTileID());
        return HologramBlockIdentity.materialStack(
            simulation.world.getBlock(p.x(), p.y(), p.z()),
            simulation.world.getBlockMetadata(p.x(), p.y(), p.z()));
    }

    boolean fillRequiredSpots(long deadline) {
        if (requiredCursor == null) {
            requiredCursor = new ArrayList<>(simulation.elements.keySet()).iterator();
            requiredFilled = false;
            requiredBefore = simulation.world.contentSignature();
        }
        while (requiredCursor.hasNext() && System.nanoTime() < deadline) {
            var p = requiredCursor.next();
            var element = simulation.elements.get(p);
            if (!simulation.world.isAirBlock(p.x(), p.y(), p.z()) || acceptsAir(element, p)) continue;
            List<ItemStack> candidates = offers(element, p, simulation.signalAt(p));
            if (!candidates.isEmpty() && place(candidates.get(0), p)) requiredFilled = true;
        }
        if (requiredCursor.hasNext()) return false;
        requiredFilled = simulation.world.contentSignature() != requiredBefore;
        requiredCursor = null;
        return true;
    }

    boolean requiredFilled() {
        return requiredFilled;
    }

    ItemStack casingAt(HologramProjectorSimulation.Position p) {
        return casings.get(p);
    }

    boolean hatchSlot(HologramProjectorSimulation.Position p) {
        return slots.containsKey(p);
    }

    boolean keepsShell(HologramProjectorSimulation.Position p) {
        return selectedShells != null && selectedShells.contains(p) && casings.containsKey(p);
    }

    boolean acceptsHatchChoice(HologramProjectorSimulation.Position p, ItemStack stack) {
        IStructureElement<?> element = simulation.elements.get(p);
        if (!hatch(stack)) return false;
        if (element == null) return rawModelMatches(p, stack);
        return (simulation.nativePreset == null || slots.containsKey(p)) && accepts(element, p, stack);
    }

    Set<HologramNativeTargetPlan.Offset> hatchPlacementCandidates(ItemStack stack) {
        Set<HologramNativeTargetPlan.Offset> result = new HashSet<>();
        if (!hatch(stack)) return result;
        // Reuse discovered declarations for drawing. A click still proves the exact coordinate.
        Map<IStructureElement<?>, Map<String, Boolean>> declarations = new IdentityHashMap<>();
        for (var entry : slots.entrySet()) {
            var position = entry.getKey();
            if (!casings.containsKey(position)) continue;
            boolean candidate;
            if (rawSeeds.containsKey(position)) {
                candidate = rawModelMatches(position, stack);
            } else if (entry.getValue()
                .stream()
                .anyMatch(value -> HologramValues.sameMaterial(value, stack))) {
                    candidate = true;
                } else if (validated.contains(position)) {
                    candidate = false;
                } else {
                    var element = simulation.elements.get(position);
                    candidate = declarations.computeIfAbsent(element, ignored -> new HashMap<>())
                        .computeIfAbsent(
                            signature(simulation.signalAt(position)),
                            ignored -> accepts(element, position, stack));
                }
            if (candidate) result.add(
                new HologramNativeTargetPlan.Offset(
                    position.x() - simulation.controller.xCoord,
                    position.y() - simulation.controller.yCoord,
                    position.z() - simulation.controller.zCoord));
        }
        return result;
    }

    boolean discover(long deadline) throws IOException {
        if (simulation.nativePreset != null) return discoverNativeSlots(deadline);
        if (discovery == null) discovery = new ArrayList<>(simulation.elements.keySet()).iterator();
        while (discovery.hasNext() && System.nanoTime() < deadline) {
            var p = discovery.next();
            IStructureElement<?> element = simulation.elements.get(p);
            Block block = simulation.world.getBlock(p.x(), p.y(), p.z());
            // The collider also checks unselected modules. Their first failed checks are not free hatch slots.
            if (block == Blocks.air && simulation.context instanceof MTELargeHadronCollider) continue;
            if (block.getMaterial() == net.minecraft.block.material.Material.water
                && HologramNativeSourceWater.optionalWater(block)
                && acceptsAir(element, p)) {
                simulation.optionalWater.add(p);
                simulation.world.setBlockToAir(p.x(), p.y(), p.z());
                continue;
            }
            if (simulation.option("footprintOnly")) continue;
            ItemStack actual = material(p);
            ItemStack signal = simulation.signalAt(p);
            String signature = signature(signal);
            Map<String, List<ItemStack>> bySignal = proposals.computeIfAbsent(element, key -> new LinkedHashMap<>());
            List<ItemStack> candidates = bySignal.get(signature);
            if (candidates == null) {
                var offered = query(element, p, signal);
                ItemStack casing = null;
                if (offered != null && offered.getStacks() != null) for (ItemStack stack : offered.getStacks()) {
                    if (stack != null && stack.getItem() != null
                        && !hatch(stack)
                        && stack.getItem() instanceof ItemBlock) {
                        casing = stack.copy();
                        break;
                    }
                }
                casingProposals.computeIfAbsent(element, key -> new LinkedHashMap<>())
                    .put(signature, casing);
                candidates = proposals(element, p, offered);
                bySignal.put(signature, candidates);
            }
            if (!candidates.isEmpty()) {
                slots.put(p, candidates);
                ItemStack casing = casingProposals.getOrDefault(element, Collections.emptyMap())
                    .get(signature);
                if (actual != null && !hatch(actual)) casings.put(p, actual);
                else if (hatch(actual)) {
                    // A shared declaration can choose its casing from this exact coordinate/context.
                    // Only positions that actually need restoration pay for a fresh native query.
                    var offered = query(element, p, signal);
                    if (offered != null && offered.getStacks() != null) for (ItemStack stack : offered.getStacks()) {
                        if (stack != null && !hatch(stack)
                            && stack.getItem() instanceof ItemBlock
                            && accepts(element, p, stack)) {
                            casings.put(p, stack.copy());
                            break;
                        }
                    }
                } else if (casing != null) casings.put(p, casing.copy());
            }
        }
        if (discovery.hasNext()) return false;
        if (simulation.construction && !simulation.option("footprintOnly")) discoverRawSeeds();
        discovery = null;
        return true;
    }

    private boolean discoverNativeSlots(long deadline) {
        if (simulation.option("footprintOnly")) return true;
        if (discovery == null) discovery = simulation.elements.keySet()
            .iterator();
        while (discovery.hasNext() && System.nanoTime() < deadline) {
            var p = discovery.next();
            var element = simulation.elements.get(p);
            var signal = simulation.signals.getOrDefault(p, simulation.trigger);
            var bySignal = nativePortKinds.computeIfAbsent(element, unused -> new IdentityHashMap<>());
            Boolean available = bySignal.get(signal);
            if (available == null) {
                available = acceptsNativeSample(element, p);
                bySignal.put(signal, available);
            }
            if (available) {
                ItemStack casing = material(p);
                if (casing != null && !hatch(casing)) {
                    slots.put(p, Collections.emptyList());
                    casings.put(p, casing);
                }
            }
        }
        if (discovery.hasNext()) return false;
        discovery = null;
        return true;
    }

    private boolean acceptsNativeSample(IStructureElement<?> element, HologramProjectorSimulation.Position p) {
        if (simulation.world.isAirBlock(p.x(), p.y(), p.z())) return false;
        for (ItemStack sample : simulation.nativePreset.requiredModels()) if (accepts(element, p, sample)) return true;
        return false;
    }

    private String signature(ItemStack signal) {
        return signal.stackSize + ":" + String.valueOf(signal.getTagCompound());
    }

    private List<ItemStack> proposals(IStructureElement<?> element, HologramProjectorSimulation.Position p,
        IStructureElement.BlocksToPlace offered) {
        List<ItemStack> result = new ArrayList<>();
        if (offered != null) {
            if (offered.getStacks() != null)
                for (ItemStack stack : offered.getStacks()) if (stack != null && hatch(stack)) add(result, stack);
            if (offered.getPredicate() != null) for (ItemStack candidate : simulation.items.hatches()) {
                if (result.size() >= 128) break;
                try {
                    ItemStack sample = HologramNativePreviewItems.match(offered.getPredicate(), candidate);
                    if (sample != null) add(result, sample);
                } catch (RuntimeException | LinkageError ignored) {}
            }
        }
        ItemStack actual = material(p);
        if (result.isEmpty() && hatch(actual)) add(result, actual);
        // Legacy no-placement hatch adders have no usable predicate. Only unresolved required
        // positions or an explicit preset need the expensive native place/check fallback here.
        if (result.isEmpty() && element != null
            && (simulation.option("presetActive")
                || simulation.world.isAirBlock(p.x(), p.y(), p.z()) && !acceptsAir(element, p))) {
            for (ItemStack candidate : simulation.items.hatches()) {
                if (result.size() >= 128) break;
                if (accepts(element, p, candidate)) add(result, candidate);
            }
        }
        return result;
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    IStructureElement.BlocksToPlace query(IStructureElement<?> element, HologramProjectorSimulation.Position p,
        ItemStack signal) {
        if (element == null) return null;
        try {
            if (simulation.context instanceof MTEMultiBlockBase machine) machine.clearHatches();
            return ((IStructureElement) element).getBlocksToPlace(
                simulation.context,
                simulation.world,
                p.x(),
                p.y(),
                p.z(),
                simulation.probeSignal(signal),
                AutoPlaceEnvironment.fromLegacy(new HologramNativePreviewItems(), simulation.actor(), message -> {}));
        } catch (RuntimeException | LinkageError unavailable) {
            return null;
        }
    }

    List<ItemStack> offers(IStructureElement<?> element, HologramProjectorSimulation.Position p, ItemStack signal) {
        if (simulation.nativePreset != null && slots.containsKey(p)) return nativeOffers(element, p);
        List<ItemStack> known = slots.get(p);
        if (validated.contains(p)) return copies(known);
        if (element == null) {
            ItemStack seed = rawSeeds.get(p);
            return seed == null ? Collections.emptyList() : Collections.singletonList(seed.copy());
        }
        if (known == null) known = proposals(element, p, query(element, p, signal));
        List<ItemStack> result = new ArrayList<>();
        for (ItemStack candidate : known) if (accepts(element, p, candidate)) add(result, candidate);
        return result;
    }

    private List<ItemStack> nativeOffers(IStructureElement<?> element, HologramProjectorSimulation.Position p) {
        if (!validated.contains(p)) {
            // Builder proposals are bounded and can exclude legal manual placements. Pay for an
            // exhaustive native check once at the selected coordinate, never per cell during discovery.
            List<ItemStack> candidates = new ArrayList<>();
            for (ItemStack stack : simulation.items.hatches()) if (accepts(element, p, stack)) candidates.add(stack);
            for (ItemStack stack : slots.get(p))
                if (stack.hasTagCompound() && accepts(element, p, stack)) add(candidates, stack);
            slots.put(p, candidates);
            validated.add(p);
        }
        return copies(slots.get(p));
    }

    List<ItemStack> selectedOffers(IStructureElement<?> element, HologramProjectorSimulation.Position at,
        ItemStack signal) {
        var result = element != null && slots.containsKey(at) ? nativeOffers(element, at)
            : new ArrayList<>(offers(element, at, signal));
        ItemStack casing = casings.get(at);
        if (casing != null && casing.getItem() instanceof ItemBlock
            && !(casing.getItem() instanceof ItemMachines)
            && !casing.hasTagCompound()) {
            add(result, casing);
        }
        if (element == null || !(simulation.context instanceof MTEEnhancedMultiBlockBase<?>machine)) return result;
        for (var candidate : materialDeclarations(element, at, signal, machine).stacks) {
            if (candidate.getItem() instanceof ItemBlock && !(candidate.getItem() instanceof ItemMachines)
                && accepts(element, at, candidate)) add(result, candidate);
        }
        return result;
    }

    private static List<ItemStack> copies(List<ItemStack> stacks) {
        List<ItemStack> out = new ArrayList<>();
        for (ItemStack stack : stacks) out.add(stack.copy());
        return out;
    }

    private static void add(List<ItemStack> out, ItemStack stack) {
        for (ItemStack old : out) if (HologramValues.same(old, stack)) return;
        ItemStack copy = stack.copy();
        copy.stackSize = 1;
        out.add(copy);
    }

    private NBTTagCompound savedTile(HologramProjectorSimulation.Position p) {
        TileEntity tile = simulation.world.getTileEntity(p.x(), p.y(), p.z());
        if (tile == null) return null;
        NBTTagCompound nbt = new NBTTagCompound();
        tile.writeToNBT(nbt);
        return nbt;
    }

    private void restore(HologramProjectorSimulation.Position p, Block block, int meta, NBTTagCompound tile,
        ItemStack material) {
        simulation.world.setBlockToAir(p.x(), p.y(), p.z());
        if (material != null) simulation.world.materialSelected(material, true);
        simulation.world.setBlock(p.x(), p.y(), p.z(), block, meta, 2);
        if (tile != null) {
            TileEntity restored = simulation.world.getTileEntity(p.x(), p.y(), p.z());
            if (restored != null) restored.readFromNBT(tile);
        }
        if (material != null) simulation.world.materialSelected(material, false);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private boolean accepts(IStructureElement element, HologramProjectorSimulation.Position p, ItemStack stack) {
        return accepts(element, p, stack, -1);
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private boolean accepts(IStructureElement element, HologramProjectorSimulation.Position p, ItemStack stack,
        int direction) {
        Block original = simulation.world.getBlock(p.x(), p.y(), p.z());
        int meta = simulation.world.getBlockMetadata(p.x(), p.y(), p.z());
        NBTTagCompound tile = savedTile(p);
        ItemStack paid = material(p);
        try {
            return placeChecked(element, p, stack, direction);
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        } finally {
            restore(p, original, meta, tile, paid);
        }
    }

    // StructureLib's hatch adder assigns the casing texture to the tile it actually checks.
    // Publish that tile, rather than replacing it with a second, unconfigured copy.
    @SuppressWarnings({ "rawtypes", "unchecked" })
    private boolean placeChecked(IStructureElement element, HologramProjectorSimulation.Position p, ItemStack stack,
        int direction) {
        if (simulation.context instanceof MTEMultiBlockBase machine) machine.clearHatches();
        if (!place(stack, p)) return false;
        if (direction >= 0) {
            if (!(simulation.world.getTileEntity(p.x(), p.y(), p.z()) instanceof IGregTechTileEntity gt)
                || direction > 5
                || gt.getMetaTileEntity() == null
                || !gt.getMetaTileEntity()
                    .isFacingValid(ForgeDirection.getOrientation(direction)))
                return false;
            gt.setFrontFacing(ForgeDirection.getOrientation(direction));
        }
        return element.check(simulation.context, simulation.world, p.x(), p.y(), p.z());
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private boolean acceptsAir(IStructureElement element, HologramProjectorSimulation.Position p) {
        if (element == null) return false;
        Block block = simulation.world.getBlock(p.x(), p.y(), p.z());
        int meta = simulation.world.getBlockMetadata(p.x(), p.y(), p.z());
        NBTTagCompound tile = savedTile(p);
        ItemStack paid = material(p);
        try {
            simulation.world.setBlockToAir(p.x(), p.y(), p.z());
            return element.check(simulation.context, simulation.world, p.x(), p.y(), p.z());
        } catch (RuntimeException | LinkageError unavailable) {
            return false;
        } finally {
            restore(p, block, meta, tile, paid);
        }
    }

    boolean place(ItemStack stack, HologramProjectorSimulation.Position p) {
        if (stack == null || !(stack.getItem() instanceof ItemBlock block)) return false;
        simulation.world.setBlockToAir(p.x(), p.y(), p.z());
        simulation.world.materialSelected(stack, true);
        boolean placed = block.placeBlockAt(
            stack.copy(),
            simulation.actor(),
            simulation.world,
            p.x(),
            p.y(),
            p.z(),
            ForgeDirection.UP.ordinal(),
            .5f,
            .5f,
            .5f,
            block.getMetadata(stack.getItemDamage()));
        simulation.world.materialSelected(stack, false);
        return placed;
    }

    boolean applyMaterialChoices(NBTTagCompound configuration, long deadline) throws IOException {
        var choices = configuration.getTagList(HologramStockNativeWire.REPLACEMENT_CHOICES, 10);
        while (materialCursor < choices.tagCount() && System.nanoTime() < deadline) {
            var choice = choices.getCompoundTagAt(materialCursor++);
            var at = position(choice);
            var element = simulation.elements.get(at);
            selectShell(element, at, simulation.signalAt(at), choice);
        }
        return materialCursor == choices.tagCount();
    }

    ItemStack selectShell(IStructureElement<?> element, HologramProjectorSimulation.Position at, ItemStack signal,
        NBTTagCompound choice) throws IOException {
        String registryName = choice.getString("item");
        Object registered = Item.itemRegistry.getObject(registryName);
        if (!(registered instanceof ItemBlock block) || block instanceof ItemMachines
            || !registryName.equals(Item.itemRegistry.getNameForObject(block))) throw invalidShell();
        int damage = choice.getInteger("meta");
        if (damage < 0 || damage >= 32767) throw invalidShell();
        ItemStack casing = casings.get(at);
        ItemStack target = casing != null && casing.getItem() == block && casing.getItemDamage() == damage ? casing
            : null;
        // For a raw constructor, the native base casing is the only proved shell.
        if (element == null && (target == null || !rawSeeds.containsKey(at))) throw invalidShell();
        if (target == null) {
            if (!(simulation.context instanceof MTEEnhancedMultiBlockBase<?>machine)) throw invalidShell();
            var candidates = materialDeclarations(element, at, signal, machine);
            for (ItemStack sample : candidates.stacks) {
                if (sample.getItem() != block || sample.getItemDamage() != damage) continue;
                if (target != null && !ItemStack.areItemStackTagsEqual(target, sample)) throw invalidShell();
                target = sample;
            }
            if (target == null) {
                var known = query(element, at, signal);
                if (known != null && known.getPredicate() != null)
                    target = HologramNativePreviewItems.match(known.getPredicate(), new ItemStack(block, 1, damage));
            }
        }
        if (target == null || element != null && !accepts(element, at, target) || !place(target, at))
            throw invalidShell();
        var result = material(at);
        if (!HologramValues.sameMaterial(target, result)) throw invalidShell();
        return target;
    }

    private HologramDeclarationCandidates materialDeclarations(IStructureElement<?> element,
        HologramProjectorSimulation.Position at, ItemStack signal, MTEEnhancedMultiBlockBase<?> machine) {
        return materialDeclarations.collect(
            element,
            machine,
            simulation.world,
            at.x(),
            at.y(),
            at.z(),
            relative(at),
            signal,
            AutoPlaceEnvironment.fromLegacy(new HologramNativePreviewItems(), simulation.actor(), message -> {}));
    }

    private static IOException invalidShell() {
        return new IOException("这个位置用不了所选外壳，请换一个候选。");
    }

    boolean inheritTopologyMember(HologramProjectorSimulation.Position at, HologramFormedMember member)
        throws IOException {
        var element = simulation.elements.get(at);
        if (element == null || HologramElementCatalog.nativeAir(element)) return false;
        ItemStack sample = member.material();
        if (sample == null) return false;
        boolean hatch = member.metaTile() instanceof MTEHatch;
        if (hatch && simulation.nativePreset != null) {
            if (!slots.containsKey(at) || !accepts(element, at, sample, member.facing())) return false;
        } else if (!offersTopologyMember(element, at, sample) && !(hatch && slots.containsKey(at))
            && !(member.tile() == null && inheritsMaterial(element, at, sample))) return false;
        var world = simulation.world;
        if (member.tile() != null && !hatch) return inheritTopologyTile(element, at, member);
        world.materialSelected(sample, true);
        try {
            if (!world.setBlock(at.x(), at.y(), at.z(), member.block(), member.metadata(), 0))
                throw HologramFormedMember.changed();
            if (hatch) {
                if (!(world.getTileEntity(
                    at.x(),
                    at.y(),
                    at.z()) instanceof gregtech.api.metatileentity.BaseMetaTileEntity base))
                    throw HologramFormedMember.changed();
                base.setInitialValuesAsNBT(null, (short) member.metaId());
                if (member.facing() >= 0) base.setFrontFacing(ForgeDirection.getOrientation(member.facing()));
                if (base.getMetaTileEntity() == null || base.getMetaTileEntity()
                    .getClass()
                    != member.metaTile()
                        .getClass()
                    || HologramBlockIdentity.front(base) != member.facing()) throw HologramFormedMember.changed();
            }
        } finally {
            world.materialSelected(sample, false);
        }
        return false;
    }

    /**
     * The stock formation tracker knows pieces, not the installed material tiers. A default master of one
     * must not downgrade an unrelated tiered slot. Keep only variants of this very declaration, on the
     * detached target, before its whole-machine check. No inferred value is written back to the trigger.
     */
    private boolean inheritsMaterial(IStructureElement<?> element, HologramProjectorSimulation.Position at,
        ItemStack installed) {
        if (simulation.option("mainExplicit") || simulation.world.getTileEntity(at.x(), at.y(), at.z()) != null)
            return false;
        var variants = inheritedVariants.computeIfAbsent(element, this::unselectedVariants);
        if (variants.isEmpty()) return false;
        var proposed = material(at);
        boolean source = false, target = false;
        for (var variant : variants) {
            source |= HologramValues.sameMaterial(variant, installed);
            target |= HologramValues.sameMaterial(variant, proposed);
            if (source && target) return true;
        }
        return false;
    }

    private List<ItemStack> unselectedVariants(IStructureElement<?> element) {
        // getChannels on the outer wrapper alone misses e.g. GT's transformed glass trigger.
        try {
            for (var part : HologramElementCatalog.parts(element, false)) {
                var channel = HologramDeclarationWrappers.channel(part);
                if (channel != null && ChannelDataAccessor.hasSubChannel(simulation.trigger, channel))
                    return Collections.emptyList();
            }
            return HologramDeclarationWrappers.materials(element);
        } catch (ReflectiveOperationException unavailable) {
            return Collections.emptyList();
        }
    }

    @SuppressWarnings("unchecked")
    private boolean inheritTopologyTile(IStructureElement<?> element, HologramProjectorSimulation.Position at,
        HologramFormedMember member) throws IOException {
        var world = simulation.world;
        var tile = world.getTileEntity(at.x(), at.y(), at.z());
        if (member.metaTile() != null || tile == null
            || tile.getClass() != member.tile()
                .getClass()
            || world.getBlock(at.x(), at.y(), at.z()) != member.block()
            || world.getBlockMetadata(at.x(), at.y(), at.z()) != member.metadata()) return false;
        var payload = new NBTTagCompound();
        member.tile()
            .writeToNBT(payload);
        payload.setInteger("x", at.x());
        payload.setInteger("y", at.y());
        payload.setInteger("z", at.z());
        tile.readFromNBT(payload);
        if (tile.isInvalid() || tile.getWorldObj() != world
            || tile.xCoord != at.x()
            || tile.yCoord != at.y()
            || tile.zCoord != at.z()
            || !((IStructureElement<Object>) element).check(simulation.context, world, at.x(), at.y(), at.z()))
            throw HologramFormedMember.changed();
        return true;
    }

    private boolean offersTopologyMember(IStructureElement<?> element, HologramProjectorSimulation.Position at,
        ItemStack sample) {
        var offered = query(element, at, simulation.signalAt(at));
        if (offered == null) return false;
        if (offered.getStacks() != null) for (ItemStack declared : offered.getStacks())
            if (HologramValues.sameMaterial(declared, sample)) return true;
        return offered.getPredicate() != null
            && HologramNativePreviewItems.match(offered.getPredicate(), sample) != null;
    }

    ItemStack selectFormedHatch(IStructureElement<?> element, HologramProjectorSimulation.Position at, int id,
        int requestedFacing, int originalFacing) throws IOException {
        var wanted = new ItemStack(gregtech.api.GregTechAPI.sBlockMachines, 1, id);
        if (!(ItemMachines.getMetaTileEntity(wanted) instanceof MTEHatch) || !accepts(element, at, wanted)
            || !place(wanted, at)) throw new IOException("这个位置用不了所选仓室，请换一个候选。");
        boolean oriented = requestedFacing >= 0 ? directionAccepted(at, requestedFacing)
            : originalFacing >= 0 && directionAccepted(at, originalFacing) || orientOutward(at);
        if (!oriented) throw new IOException("这个仓室用不了所选朝向，请换一个方向。");
        return wanted;
    }

    private void discoverRawSeeds() throws IOException {
        if (simulation.factory == null || simulation.facing == null) return;
        TileEntity fresh = simulation.factory.create();
        Object context = HologramStructureDiscovery.context(fresh);
        if (!(context instanceof INEIPreviewModifier hooks)) return;
        IConstructable constructable = HologramStructureDiscovery.localConstructable(fresh, context, simulation.facing);
        if (constructable == null) return;
        World old = fresh.getWorldObj();
        HologramNativePreviewWorld preview = HologramNativePreviewWorld.open(fresh);
        fresh.setWorldObj(preview);
        try {
            hooks.onPreviewConstruct(simulation.trigger.copy());
            hooks.onPreviewStructureComplete(simulation.trigger.copy());
            for (var it = preview.currentPlacements(); it.hasNext();) {
                var cell = it.next();
                if (!(cell.tile() instanceof IGregTechTileEntity gt)) continue;
                var p = new HologramProjectorSimulation.Position(cell.x(), cell.y(), cell.z());
                ItemStack casing = material(p);
                ItemStack seed = new ItemStack(cell.block(), 1, gt.getMetaTileID());
                if (casing == null || hatch(casing) || !hatch(seed) || slots.containsKey(p)) continue;
                rawFacings.put(p, gt.getFrontFacing());
                // A seed is only a proposal. The single configured native replay below, and its
                // exact result validation, decide whether a requested raw hatch survives.
                casings.put(p, casing.copy());
                rawSeeds.put(p, seed.copy());
                slots.put(p, Collections.singletonList(seed.copy()));
            }
        } finally {
            fresh.setWorldObj(old);
        }
    }

    private boolean rawModelMatches(HologramProjectorSimulation.Position p, ItemStack candidate) {
        ItemStack seed = rawSeeds.get(p);
        var original = seed == null ? null : gregtech.common.blocks.ItemMachines.getMetaTileEntity(seed);
        var selected = gregtech.common.blocks.ItemMachines.getMetaTileEntity(candidate);
        return original != null && selected != null
            && original.getClass()
                .isInstance(selected);
    }

    private boolean placeRaw(ItemStack stack, HologramProjectorSimulation.Position p) {
        if (!place(stack, p)) return false;
        ForgeDirection facing = rawFacings.get(p);
        if (facing != null && simulation.world.getTileEntity(p.x(), p.y(), p.z()) instanceof IGregTechTileEntity gt)
            gt.setFrontFacing(facing);
        return true;
    }

    boolean apply(NBTTagCompound config, long deadline) throws IOException {
        if (config.getBoolean("footprintOnly")) return true;
        if (selectedShells == null) {
            selectedShells = new HashSet<>();
            var shells = config.getTagList(HologramStockNativeWire.REPLACEMENT_CHOICES, 10);
            for (int i = 0; i < shells.tagCount(); i++) selectedShells.add(position(shells.getCompoundTagAt(i)));
        }
        var pins = config.getTagList("nativeHatchChoices", 10);
        if (simulation.nativePreset != null) return applyNativePreset(config, pins, deadline);
        boolean selecting = HologramHatchPreferences.applyingProfile(config);
        while (System.nanoTime() < deadline) {
            switch (applyStage) {
                case 0 -> {
                    if (casingCursor == null) casingCursor = casings.entrySet()
                        .iterator();
                    if (simulation.construction && casingCursor.hasNext()) {
                        var e = casingCursor.next();
                        if (!HologramValues.sameMaterial(material(e.getKey()), e.getValue())
                            && !place(e.getValue(), e.getKey())) throw new IOException("原生默认外壳无法放置。");
                    } else applyStage++;
                }
                case 1 -> {
                    if (slotCursor == null) slotCursor = slots.keySet()
                        .iterator();
                    if (simulation.construction && slotCursor.hasNext()) {
                        var p = slotCursor.next();
                        if (!casings.containsKey(p) && simulation.world.isAirBlock(p.x(), p.y(), p.z())) {
                            List<ItemStack> choices = offers(simulation.elements.get(p), p, simulation.signalAt(p));
                            if (!choices.isEmpty() && !place(choices.get(0), p))
                                throw new IOException("当前原生仓位没有接受所选等级的仓室。");
                        }
                    } else {
                        slotCursor = null;
                        applyStage++;
                    }
                }
                case 2 -> {
                    if (mandatoryCursor == null) mandatoryCursor = simulation.world.currentPlacements();
                    if (mandatoryCursor.hasNext()) {
                        var cell = mandatoryCursor.next();
                        var p = new HologramProjectorSimulation.Position(cell.x(), cell.y(), cell.z());
                        if (hatch(material(p)) && !casings.containsKey(p)) mandatory.add(relative(p));
                    } else applyStage++;
                }
                case 3 -> {
                    if (config.getBoolean("presetActive")) {
                        com.gtnewhorizon.structurelib.alignment.constructable.ChannelDataAccessor
                            .setChannelData(simulation.trigger, "gt_hatch", 1);
                        if (slotCursor == null) slotCursor = slots.keySet()
                            .iterator();
                        if (selecting && explicitPositions.isEmpty()) for (int i = 0; i < pins.tagCount(); i++)
                            explicitPositions.add(position(pins.getCompoundTagAt(i)));
                        if (slotCursor.hasNext()) {
                            var p = slotCursor.next();
                            if (keepsShell(p)) break;
                            if (selecting) collectSelectionRequirements(simulation.elements.get(p));
                            if (selecting && !explicitPositions.contains(p) && retainInstalledHatch(p))
                                pinnedPositions.add(p);
                            else if (!rawSeeds.containsKey(p)) simulation.world.setBlockToAir(p.x(), p.y(), p.z());
                            break;
                        }
                    }
                    applyStage++;
                }
                case 4 -> {
                    if (pinCursor < pins.tagCount()) {
                        var row = pins.getCompoundTagAt(pinCursor++);
                        var p = position(row);
                        ItemStack wanted = pinnedStack(row);
                        IStructureElement<?> element = simulation.elements.get(p);
                        boolean raw = element == null && material(p) != null;
                        // A raw custom constructor has no StructureLib element. Placement is only a proposal;
                        // the native replay and exact-result validation below must retain it.
                        boolean valid = raw ? rawSeeds.containsKey(p) || row.getBoolean("siteNativeAccepted")
                            : element != null
                                && accepts(element, p, wanted, row.hasKey("facing", 3) ? row.getInteger("facing") : -1);
                        if (!valid) throw new IOException("所选仓室未被该位置的原生建造流程接受。");
                        pinnedPositions.add(p);
                        if (raw) {
                            if (!rawSeeds.containsKey(p)) siteOnlyRawPins = true;
                            rawPinned.add(p);
                            if (row.hasKey("facing", 3) && row.getInteger("facing") >= 0)
                                rawFacings.put(p, ForgeDirection.getOrientation(row.getInteger("facing")));
                            if (!placeRaw(wanted, p)) throw new IOException("所选仓室未被该位置的原生建造流程接受。");
                        } else {
                            if (!place(wanted, p)) throw new IOException("现场仓室物品不能原生放置。");
                            if (row.hasKey("facing", 3) && row.getInteger("facing") >= 0)
                                orient(p, row.getInteger("facing"));
                        }
                    } else applyStage++;
                }
                case 5 -> {
                    if (selectedSource == null)
                        selectedSource = new HologramNativePreviewItems(config, mandatory, this::installed);
                    if (rawCursor == null) rawCursor = rawSeeds.keySet()
                        .iterator();
                    if (config.getBoolean("presetActive") && rawCursor.hasNext()) {
                        var p = rawCursor.next();
                        if (pinnedPositions.contains(p) || keepsShell(p)) break;
                        selectedSource.position(relative(p));
                        ItemStack selected = null;
                        var offers = selectedSource.selectingHatches() ? selectedSource.selectedHatches()
                            : selectedSource.hatches();
                        for (ItemStack candidate : offers)
                            if (rawModelMatches(p, candidate) && selectedSource.takeOne(candidate, true)) {
                                selected = candidate;
                                break;
                            }
                        if ((selected == null || !placeRaw(selected, p)) && !selectedSource.selectingHatches())
                            throw new IOException("当前原生仓位没有接受所选等级的仓室。");
                    } else {
                        // A plain default target is already complete. Do not reconstruct it just to
                        // prove that the native constructor still accepts its own unchanged output.
                        if (config.getBoolean("presetActive") || pins.tagCount() > 0) {
                            simulation.beginReplay(selectedSource);
                            applyStage++;
                        } else applyStage = 7;
                    }
                }
                case 6 -> {
                    if (simulation.replayStep()) applyStage++;
                }
                case 7 -> {
                    if (siteOnlyRawPins && simulation.replayNativeResult != -1)
                        throw new IOException("现场仓室未被本次原生生存流程完整接受。");
                    if (pinCursor > 0) pinCursor = 0;
                    applyStage++;
                }
                case 8 -> {
                    if (pinCursor < pins.tagCount()) {
                        var row = pins.getCompoundTagAt(pinCursor++);
                        var p = position(row);
                        if (!(simulation.world.getTileEntity(p.x(), p.y(), p.z()) instanceof IGregTechTileEntity gt)
                            || gt.getMetaTileID() != row.getInteger("id")) throw new IOException("所选仓室未被原生建造流程保留。");
                        if (row.hasKey("facing", 3) && row.getInteger("facing") >= 0)
                            orient(position(row), row.getInteger("facing"));
                    } else if (selecting) {
                        casingCursor = casings.entrySet()
                            .iterator();
                        applyStage++;
                    } else return true;
                }
                case 9 -> {
                    if (!casingCursor.hasNext()) return true;
                    var entry = casingCursor.next();
                    var p = entry.getKey();
                    ItemStack target = material(p);
                    // Direct constructors can write a hatch without going through the replay's item source.
                    boolean surplus = !pinnedPositions.contains(p) && hatch(target)
                        && selectedSource.selectedHatch(target.getItemDamage())
                        && installed().getOrDefault(target.getItemDamage(), 0) > 1;
                    if ((surplus || simulation.world.isAirBlock(p.x(), p.y(), p.z())) && !place(entry.getValue(), p))
                        throw new IOException("原生默认外壳无法放置。");
                }
                default -> throw new IllegalStateException("LOCAL_NATIVE_PREVIEW_APPLY_STAGE");
            }
        }
        return false;
    }

    private static ItemStack pinnedStack(NBTTagCompound row) throws IOException {
        ItemStack wanted = new ItemStack(gregtech.api.GregTechAPI.sBlockMachines, 1, row.getInteger("id"));
        if (!hatch(wanted)) throw new IOException("所选型号不是已登记的原生仓室。");
        if (!row.hasKey("item", 10)) return wanted;
        ItemStack saved = ItemStack.loadItemStackFromNBT(row.getCompoundTag("item"));
        if (saved == null || saved.getItem() != wanted.getItem() || saved.getItemDamage() != wanted.getItemDamage())
            throw new IOException("现场仓室物品身份无效。");
        saved.stackSize = 1;
        return saved;
    }

    private boolean applyNativePreset(NBTTagCompound config, NBTTagList pins, long deadline) throws IOException {
        boolean preset = config.getBoolean("presetActive");
        if (!preset && pins.tagCount() == 0) return true;
        while (System.nanoTime() < deadline) {
            switch (applyStage) {
                case 0 -> {
                    if (pins.tagCount() > simulation.nativePreset.slotLimit()) throw new IOException("仓室数量超过原生结构限制。");
                    sortPresetPositions();
                    applyStage++;
                }
                case 1 -> {
                    if (pinCursor == pins.tagCount()) {
                        selectedSource = new HologramNativePreviewItems(config, mandatory, this::installed);
                        applyStage++;
                        break;
                    }
                    var row = pins.getCompoundTagAt(pinCursor++);
                    var p = position(row);
                    int direction = row.hasKey("facing", 3) ? row.getInteger("facing") : -1;
                    ItemStack wanted = pinnedStack(row);
                    if (!slots.containsKey(p) || !pinnedPositions.add(p) || !placeNativeHatch(p, wanted, direction))
                        throw new IOException("原生仓位 " + relative(p) + " 未接受型号 " + wanted.getItemDamage() + " 或朝向。");
                }
                case 2 -> {
                    if (preset && selectedSource.selectingHatches()
                        && installedHatch != null
                        && installedCursor < presetPositions.size()) {
                        var p = presetPositions.get(installedCursor++);
                        if (!pinnedPositions.contains(p) && !keepsShell(p) && retainInstalledHatch(p))
                            pinnedPositions.add(p);
                        break;
                    }
                    presetModels = preset ? nativePresetModels(config) : Collections.emptyList();
                    applyStage++;
                }
                case 3 -> {
                    if (presetCursor == presetModels.size()) return true;
                    ItemStack wanted = presetModels.get(presetCursor++);
                    if (!placePresetModel(wanted) && !selectedSource.selectingHatches()
                        && !hasReservedPresetSlot(wanted))
                        throw new IOException("没有可用的原生仓位接受型号 " + wanted.getItemDamage() + "。");
                }
                default -> throw new IllegalStateException("LOCAL_NATIVE_PRESET_STAGE");
            }
        }
        return false;
    }

    @FunctionalInterface
    interface PresetPatch {

        void accept(Set<HologramProjectorSimulation.Position> positions) throws IOException;
    }

    private void remember(HologramProjectorSimulation.Position at) {
        presetRollback.put(
            at,
            new SavedPlacement(
                simulation.world.getBlock(at.x(), at.y(), at.z()),
                simulation.world.getBlockMetadata(at.x(), at.y(), at.z()),
                savedTile(at),
                material(at)));
    }

    private boolean reviseSlots(Map<HologramNativeTargetPlan.Offset, NBTTagCompound> changes) throws IOException {
        for (var entry : changes.entrySet()) {
            var at = entry.getKey();
            var p = new HologramProjectorSimulation.Position(
                simulation.controller.xCoord + at.x(),
                simulation.controller.yCoord + at.y(),
                simulation.controller.zCoord + at.z());
            var element = simulation.elements.get(p);
            var casing = casings.get(p);
            if (element == null || casing == null || rawSeeds.containsKey(p) || !slots.containsKey(p)) return false;
            remember(p);
            var row = entry.getValue();
            if (row == null || !row.hasKey("id", 3)) {
                if (row != null) selectShell(element, p, simulation.signalAt(p), row);
                else if (!accepts(element, p, casing) || !place(casing, p)) return false;
                pinnedPositions.remove(p);
            } else {
                var stack = pinnedStack(row);
                int face = row.hasKey("facing", 3) ? row.getInteger("facing") : -1;
                if (!placeChecked(element, p, stack, face)) return false;
                if (!(simulation.world.getTileEntity(p.x(), p.y(), p.z()) instanceof IGregTechTileEntity gt)
                    || gt.getMetaTileID() != stack.getItemDamage()
                    || face >= 0 && gt.getFrontFacing()
                        .ordinal() != face
                    || !HologramValues.sameMaterial(material(p), stack)) return false;
                pinnedPositions.add(p);
            }
        }
        return true;
    }

    boolean reviseChoices(NBTTagCompound config, Map<HologramNativeTargetPlan.Offset, NBTTagCompound> changes,
        PresetPatch patch) throws IOException {
        if (presetRollback != null) throw new IllegalStateException("Native preset already being revised");
        Set<HologramProjectorSimulation.Position> previous = new LinkedHashSet<>(pinnedPositions);
        presetRollback = new LinkedHashMap<>();
        long started = HologramStockActionTrace.detailed() ? System.nanoTime() : 0L;
        boolean accepted = false;
        try {
            if (changes != null) {
                if (!reviseSlots(changes)) return false;
            } else {
                for (var at : previous) {
                    remember(at);
                    if (!place(casings.get(at), at)) throw new IOException("原生仓位无法还原为外壳 " + relative(at) + "。");
                }
                pinnedPositions.clear();
                applyStage = pinCursor = presetCursor = installedCursor = 0;
                if (!applyNativePreset(config, config.getTagList("nativeHatchChoices", 10), Long.MAX_VALUE))
                    throw new IOException("原生仓室预设未完整应用。");
            }
            patch.accept(presetRollback.keySet());
            accepted = true;
            return true;
        } finally {
            if (started != 0L) HologramStockActionTrace.checkpoint(
                "preset.local",
                0,
                started,
                "accepted=" + accepted + " changed=" + presetRollback.size() + " installed=" + pinnedPositions.size());
            if (!accepted) {
                for (var entry : presetRollback.entrySet()) {
                    var value = entry.getValue();
                    restore(entry.getKey(), value.block(), value.meta(), value.tile(), value.material());
                }
                pinnedPositions.clear();
                pinnedPositions.addAll(previous);
            }
            presetRollback = null;
        }
    }

    private boolean retainInstalledHatch(HologramProjectorSimulation.Position p) throws IOException {
        if (installedHatch == null) return false;
        var at = new HologramNativeTargetPlan.Offset(
            p.x() - simulation.controller.xCoord,
            p.y() - simulation.controller.yCoord,
            p.z() - simulation.controller.zCoord);
        InstalledHatch existing = installedHatch.apply(at);
        if (existing == null) return false;
        if (simulation.nativePreset != null) return placeNativeHatch(p, existing.stack(), existing.facing());
        if (rawSeeds.containsKey(p)) {
            if (!rawModelMatches(p, existing.stack())) return false;
            rawFacings.put(p, ForgeDirection.getOrientation(existing.facing()));
            return placeRaw(existing.stack(), p);
        }
        var element = simulation.elements.get(p);
        if (element == null || !accepts(element, p, existing.stack(), existing.facing())) return false;
        if (!place(existing.stack(), p)) throw new IOException("无法保留现场仓室。");
        orient(p, existing.facing());
        return true;
    }

    private void sortPresetPositions() {
        if (presetPositions != null) return;
        presetPositions = new ArrayList<>(slots.keySet());
        presetPositions.sort(
            java.util.Comparator.comparingInt(
                p -> Math.abs(p.x() - simulation.controller.xCoord) + Math.abs(p.y() - simulation.controller.yCoord)
                    + Math.abs(p.z() - simulation.controller.zCoord)));
    }

    private boolean placePresetModel(ItemStack model) {
        for (var p : presetPositions) {
            if (pinnedPositions.contains(p) || !casings.containsKey(p) || keepsShell(p) || hatch(material(p))) continue;
            if (placeNativeHatch(p, model, -1)) {
                pinnedPositions.add(p);
                return true;
            }
        }
        return false;
    }

    private boolean hasReservedPresetSlot(ItemStack model) {
        for (var p : selectedShells) if (keepsShell(p) && accepts(simulation.elements.get(p), p, model)) return true;
        return false;
    }

    private List<ItemStack> nativePresetModels(NBTTagCompound config) throws IOException {
        var result = new ArrayList<ItemStack>();
        var installed = installed();
        if (selectedSource.selectingHatches()) return modelsForSelection(installed);
        {
            int tier = config.getInteger("hatchTier");
            for (ItemStack sample : simulation.nativePreset.requiredModels()) {
                var prototype = ItemMachines.getMetaTileEntity(sample);
                if (prototype == null) throw new IOException("原生投影提供了无效的必需仓室型号。");
                Class<?> type = prototype.getClass();
                if (installed.keySet()
                    .stream()
                    .anyMatch(id -> type.isInstance(gregtech.api.GregTechAPI.METATILEENTITIES[id]))) continue;
                var compatible = new ArrayList<ItemStack>();
                for (ItemStack candidate : simulation.items.hatches()) {
                    int candidateTier = HologramCellPolicy.hatchTier(candidate);
                    var candidateType = ItemMachines.getMetaTileEntity(candidate);
                    if (candidateType != null && type.isInstance(candidateType)
                        && (candidateTier == tier || config.getBoolean("hatchDowngrade") && candidateTier < tier))
                        compatible.add(candidate);
                }
                compatible
                    .sort(java.util.Comparator.comparingInt(candidate -> -HologramCellPolicy.hatchTier(candidate)));
                ItemStack choice = null;
                for (ItemStack candidate : compatible) {
                    if (nativeCandidate(candidate)) {
                        choice = candidate;
                        break;
                    }
                }
                if (choice == null) throw new IOException("所选等级没有原生结构接受的必需仓室型号 " + sample.getItemDamage() + "。");
                requireNativePortCapacity(result.size());
                result.add(choice);
            }
        }
        return result;
    }

    private List<ItemStack> modelsForSelection(Map<Integer, Integer> installed) {
        List<ItemStack> result = new ArrayList<>();
        Map<Integer, Integer> remaining = new LinkedHashMap<>(installed);
        Set<Integer> assigned = new HashSet<>(installed.keySet());
        int limit = Math.max(0, simulation.nativePreset.slotLimit() - pinnedPositions.size());
        for (ItemStack required : simulation.nativePreset.requiredModels()) {
            if (result.size() >= limit) return result;
            Integer fixed = null;
            for (var entry : remaining.entrySet())
                if (entry.getValue() > 0 && HologramHatchPreferences.sameFamily(required, hatchStack(entry.getKey()))) {
                    fixed = entry.getKey();
                    break;
                }
            if (fixed != null) {
                remaining.computeIfPresent(fixed, (id, count) -> count - 1);
                continue;
            }
            for (ItemStack selected : selectedSource.selectedHatches()) {
                if (assigned.contains(selected.getItemDamage())
                    || !HologramHatchPreferences.sameFamily(required, selected)
                    || !nativeCandidate(selected)) continue;
                result.add(selected);
                assigned.add(selected.getItemDamage());
                break;
            }
        }
        for (ItemStack selected : selectedSource.selectedHatches()) {
            if (result.size() >= limit) break;
            if (!assigned.contains(selected.getItemDamage()) && nativeCandidate(selected)) result.add(selected);
        }
        return result;
    }

    private static ItemStack hatchStack(int id) {
        return new ItemStack(GregTechAPI.sBlockMachines, 1, id);
    }

    private boolean nativeCandidate(ItemStack wanted) {
        Set<IStructureElement<?>> tried = Collections.newSetFromMap(new IdentityHashMap<>());
        for (var p : presetPositions) {
            if (pinnedPositions.contains(p) || !casings.containsKey(p)) continue;
            var element = simulation.elements.get(p);
            if (tried.add(element) && accepts(element, p, wanted)) return true;
        }
        return false;
    }

    private void requireNativePortCapacity(int planned) throws IOException {
        if (pinnedPositions.size() + planned >= simulation.nativePreset.slotLimit())
            throw new IOException("仓室数量超过原生结构限制。");
    }

    private boolean placeNativeHatch(HologramProjectorSimulation.Position p, ItemStack stack, int direction) {
        if (!hatch(stack) || !slots.containsKey(p) || direction > 5) return false;
        Block original = simulation.world.getBlock(p.x(), p.y(), p.z());
        int meta = simulation.world.getBlockMetadata(p.x(), p.y(), p.z());
        NBTTagCompound tile = savedTile(p);
        ItemStack paid = material(p);
        boolean installed = false;
        try {
            if (!place(stack, p)
                || !(simulation.world.getTileEntity(p.x(), p.y(), p.z()) instanceof IGregTechTileEntity gt)
                || !(gt.getMetaTileEntity() instanceof MTEHatch hatch)) return false;
            if (direction < 0 ? !orientOutward(p) : !directionAccepted(p, direction)) return false;
            hatch.updateTexture(simulation.nativePreset.casingTexture());
            if (presetRollback != null) presetRollback.putIfAbsent(p, new SavedPlacement(original, meta, tile, paid));
            installed = true;
            return true;
        } finally {
            if (!installed) restore(p, original, meta, tile, paid);
        }
    }

    private boolean orientOutward(HologramProjectorSimulation.Position p) {
        ForgeDirection facing = simulation.facing == null ? ForgeDirection.UNKNOWN : simulation.facing.getDirection();
        if (facing != ForgeDirection.UNKNOWN && exposed(p, facing) && directionAccepted(p, facing.ordinal()))
            return true;
        for (ForgeDirection side : ForgeDirection.VALID_DIRECTIONS)
            if (side != facing && exposed(p, side) && directionAccepted(p, side.ordinal())) return true;
        return false;
    }

    private boolean exposed(HologramProjectorSimulation.Position p, ForgeDirection side) {
        return simulation.world.getBlock(p.x() + side.offsetX, p.y() + side.offsetY, p.z() + side.offsetZ)
            == Blocks.air;
    }

    private String relative(HologramProjectorSimulation.Position p) {
        return HologramNativeTargetPlan.position(
            p.x() - simulation.controller.xCoord,
            p.y() - simulation.controller.yCoord,
            p.z() - simulation.controller.zCoord);
    }

    private HologramProjectorSimulation.Position position(NBTTagCompound row) {
        return new HologramProjectorSimulation.Position(
            simulation.controller.xCoord + row.getInteger("x"),
            simulation.controller.yCoord + row.getInteger("y"),
            simulation.controller.zCoord + row.getInteger("z"));
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private boolean directionAccepted(HologramProjectorSimulation.Position p, int direction) {
        if (!(simulation.world.getTileEntity(p.x(), p.y(), p.z()) instanceof IGregTechTileEntity gt)
            || gt.getMetaTileEntity() == null) return false;
        ForgeDirection facing = ForgeDirection.getOrientation(direction);
        if (!gt.getMetaTileEntity()
            .isFacingValid(facing)) return false;
        gt.setFrontFacing(facing);
        IStructureElement element = simulation.elements.get(p);
        if (element == null) return rawSeeds.containsKey(p) || rawPinned.contains(p);
        if (simulation.context instanceof MTEMultiBlockBase machine) machine.clearHatches();
        return element.check(simulation.context, simulation.world, p.x(), p.y(), p.z())
            && gt.getFrontFacing() == facing;
    }

    private void orient(HologramProjectorSimulation.Position p, int direction) throws IOException {
        if (rawSeeds.containsKey(p) || rawPinned.contains(p)) {
            if (!(simulation.world.getTileEntity(p.x(), p.y(), p.z()) instanceof IGregTechTileEntity gt)
                || gt.getFrontFacing()
                    .ordinal() != direction
                || !gt.getMetaTileEntity()
                    .isFacingValid(ForgeDirection.getOrientation(direction)))
                throw new IOException("所选仓室方向未被原生建造流程保留。");
            return;
        }
        if (direction < 0 || direction > 5 || !directionAccepted(p, direction))
            throw new IOException("所选仓室方向不被原生位置接受。");
    }

    int facingMask(HologramProjectorSimulation.Position p, ItemStack sample) {
        return probeFacing(p, sample, false);
    }

    // The default is what placement produced before exploring valid rotations, not the first allowed side.
    int defaultFacing(HologramProjectorSimulation.Position p, ItemStack sample) {
        return probeFacing(p, sample, true);
    }

    private int probeFacing(HologramProjectorSimulation.Position p, ItemStack sample, boolean automatic) {
        int missing = automatic ? -1 : 0;
        if (!hatch(sample)) return missing;
        boolean candidate = !HologramValues.sameMaterial(material(p), sample);
        if (candidate && simulation.elements.get(p) == null && !(automatic && rawSeeds.containsKey(p))) return missing;
        Block block = candidate ? simulation.world.getBlock(p.x(), p.y(), p.z()) : null;
        int meta = candidate ? simulation.world.getBlockMetadata(p.x(), p.y(), p.z()) : 0;
        NBTTagCompound tile = candidate ? savedTile(p) : null;
        ItemStack paid = candidate ? material(p) : null;
        IGregTechTileEntity placed = null;
        ForgeDirection original = null;
        World previousWorld = simulation.controller.getWorldObj();
        boolean recording = simulation.world.edit(true);
        boolean updates = HologramGtMachineUpdates.isCurrentThreadEnabled();
        int mask = 0;
        try {
            if (updates) HologramGtMachineUpdates.setCurrentThreadEnabled(false);
            simulation.controller.setWorldObj(simulation.world);
            if (candidate) {
                boolean raw = automatic && simulation.elements.get(p) == null;
                if (!(raw ? placeRaw(sample, p) : place(sample, p))) return missing;
                if (automatic && simulation.nativePreset != null && !orientOutward(p)) return missing;
            }
            if (!(simulation.world.getTileEntity(p.x(), p.y(), p.z()) instanceof IGregTechTileEntity gt))
                return missing;
            if (automatic) {
                int face = gt.getFrontFacing()
                    .ordinal();
                return face < 6 ? face : -1;
            }
            placed = gt;
            original = gt.getFrontFacing();
            for (int direction = 0; direction < 6; direction++)
                if (directionAccepted(p, direction)) mask |= 1 << direction;
            return mask;
        } finally {
            try {
                if (candidate) restore(p, block, meta, tile, paid);
                else if (placed != null) placed.setFrontFacing(original);
            } finally {
                simulation.world.edit(recording);
                simulation.controller.setWorldObj(previousWorld);
                if (HologramGtMachineUpdates.isCurrentThreadEnabled() != updates)
                    HologramGtMachineUpdates.setCurrentThreadEnabled(updates);
            }
        }
    }

    private Map<Integer, Integer> installed() {
        return simulation.world.installedHatches();
    }

    private void collectSelectionRequirements(IStructureElement<?> element) {
        if (element == null || !selectionDeclarations.add(element)
            || !HologramHatchPolicy.globalRequirementsComplete(element)) return;
        for (IStructureElement<?> part : HologramElementCatalog.parts(element)) HologramHatchPolicy.requirements(part)
            .forEach((role, count) -> selectionRequirements.merge(role, count, Math::max));
    }

    String selectionResult(NBTTagCompound profile) {
        Map<Integer, Integer> found = installed();
        int missing;
        if (simulation.nativePreset == null) {
            Map<IHatchElement<?>, Integer> remaining = new LinkedHashMap<>(selectionRequirements);
            found.forEach((id, count) -> HologramHatchPreferences.credit(remaining, hatchStack(id), count));
            missing = remaining.values()
                .stream()
                .mapToInt(Integer::intValue)
                .sum();
        } else {
            Map<Integer, Integer> credits = new LinkedHashMap<>(found);
            missing = 0;
            for (ItemStack required : simulation.nativePreset.requiredModels()) {
                var match = credits.entrySet()
                    .stream()
                    .filter(
                        row -> row.getValue() > 0
                            && HologramHatchPreferences.sameFamily(required, hatchStack(row.getKey())))
                    .findFirst();
                if (match.isPresent()) match.get()
                    .setValue(
                        match.get()
                            .getValue() - 1);
                else missing++;
            }
        }
        return HologramHatchPreferences.result(profile, found.keySet(), missing);
    }
}
