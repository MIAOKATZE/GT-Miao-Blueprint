// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.hologram;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.init.Blocks;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.LongHashMap;
import net.minecraft.world.WorldServer;

import com.github.bsideup.jabel.Desugar;
import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.StructureUtility;
import com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Offset;
import com.miaokatze.gtmb.hologram.HologramProjectorSimulation.Position;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.HatchChoice;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;

import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.api.threads.RunnableMachineUpdate;
import gregtech.common.blocks.ItemMachines;
import gregtech.common.misc.GTStructureChannels;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/** Reads only the pieces accepted by native formation. Validation and edits run on a detached copy. */
final class HologramFormedActionPreparation implements AutoCloseable {

    private enum Stage {
        READ,
        PROVE,
        EDIT,
        CHECK,
        PUBLISH,
        DONE
    }

    @Desugar
    private record Role(boolean air, boolean unbound, Set<String> channels) {}

    @Desugar
    private record Slot(Offset offset, Position position, IStructureElement<?> element, Role role,
        HologramFormedMember original) {}

    @Desugar
    private record Edit(Slot slot, ItemStack material) {}

    private final MTEEnhancedMultiBlockBase<?> machine;
    private final BaseMetaTileEntity controller;
    private final WorldServer world;
    private final LongHashMap chunks;
    private final HologramFormedStructure.Layout layout;
    private final HologramFormedMember anchor;
    private final Operation operation;
    private final ItemStack signal;
    private final Map<Offset, HatchChoice> hatches = new HashMap<>();
    private final Map<Offset, NBTTagCompound> shells = new HashMap<>();
    private final Set<String> requestedChannels;
    private final Set<String> foundChannels = new HashSet<>();
    private final Map<IStructureElement<?>, Role> roles = new IdentityHashMap<>();
    private final LongOpenHashSet positions = new LongOpenHashSet();
    private final ArrayList<Slot> slots = new ArrayList<>();
    private final ArrayList<HologramFormedMember> demolitionMembers = new ArrayList<>();
    private final ArrayList<Edit> edits = new ArrayList<>();
    private final Long2ObjectOpenHashMap<HologramFormedMember> replacements = new Long2ObjectOpenHashMap<>();
    private final LongOpenHashSet facingOnly = new LongOpenHashSet();
    private final HologramNativeExecutionRows rows = new HologramNativeExecutionRows();
    private final HologramNativeMaterialDelta.Builder demand = new HologramNativeMaterialDelta.Builder();
    private final HologramNativeTargetSnapshot snapshot;
    private final Iterator<HologramFormedStructure.Piece> pieces;

    private HologramProjectorSimulation detached;
    private IStructureElement<?>[] elements;
    private HologramStructureCursor cursor;
    private int next;
    private Stage stage = Stage.READ;
    private HologramNativeDemolitionPlan demolition;
    private HologramNativeReplacementPlan replacement;
    private HologramEbfCoilReplacement coilGuard;
    private HologramNativeMaterialDelta materialDemand;
    private NBTTagCompound publication;

    HologramFormedActionPreparation(BaseMetaTileEntity controller, MTEEnhancedMultiBlockBase<?> machine,
        HologramStockNativeEntry.Intent request) throws IOException {
        this.machine = machine;
        this.controller = controller;
        if (!(controller.getWorldObj() instanceof WorldServer server)) throw HologramFormedMember.unloaded();
        world = server;
        chunks = HologramFormedMember.loadedIndex(world);
        anchor = HologramFormedMember
            .read(world, chunks, controller.xCoord, controller.yCoord, controller.zCoord, true);
        if (anchor.tile() != controller || anchor.metaTile() != machine) throw HologramFormedMember.changed();
        layout = HologramFormedStructure.layout(machine);
        pieces = layout.pieces()
            .iterator();
        var projection = request.projection();
        operation = projection.operation();
        var coil = projection.channels()
            .get(GTStructureChannels.HEATING_COIL.get());
        if (coil != null && !HologramCoilTiers.valid(coil)) throw new IOException("请选择可用的线圈档位。");
        int main = layout.proof() == null ? request.main()
            : layout.proof()
                .main();
        if (operation == Operation.REPLACE && request.mainExplicit() && request.main() != main)
            throw new IOException("换件时请保留这台机器的主尺寸。");
        var channels = layout.proof() == null ? new NBTTagCompound()
            : (NBTTagCompound) layout.proof()
                .channels()
                .copy();
        projection.channels()
            .forEach(channels::setInteger);
        signal = HologramNativeTargetPlan.canonicalTrigger(main, channels);
        requestedChannels = projection.channels()
            .keySet();
        for (var choice : projection.hatches()) hatches.put(new Offset(choice.dx(), choice.dy(), choice.dz()), choice);
        var choices = projection.configuration()
            .getTagList(HologramStockNativeWire.REPLACEMENT_CHOICES, 10);
        for (int index = 0; index < choices.tagCount(); index++) {
            var choice = choices.getCompoundTagAt(index);
            shells.put(new Offset(choice.getInteger("x"), choice.getInteger("y"), choice.getInteger("z")), choice);
        }
        if (operation == Operation.REPLACE && hatches.isEmpty() && shells.isEmpty() && requestedChannels.isEmpty())
            throw new IOException("请先选要换的部件或档位。");
        snapshot = operation == Operation.REPLACE
            ? new HologramNativeTargetSnapshot(projection.targetRevision(), anchor.x(), anchor.y(), anchor.z())
            : null;
    }

    boolean advance(long deadline) throws IOException {
        requireCurrent();
        if (stage == Stage.DONE) return true;
        if (System.nanoTime() >= deadline) return false;
        if (detached == null) initialize();
        var previousWorld = detached.controller.getWorldObj();
        boolean updates = RunnableMachineUpdate.isCurrentThreadEnabled();
        if (updates) RunnableMachineUpdate.setCurrentThreadEnabled(false);
        detached.controller.setWorldObj(detached.world);
        try {
            while (stage != Stage.DONE && System.nanoTime() < deadline) {
                switch (stage) {
                    case READ -> {
                        if (!readNext()) {
                            if (slots.isEmpty()) throw new IOException(HologramFormedStructure.UNAVAILABLE);
                            stage = Stage.PROVE;
                        }
                    }
                    case PROVE -> {
                        if (next < slots.size()) prove(slots.get(next++));
                        else if (operation == Operation.DEMOLISH) finishDemolition();
                        else {
                            next = 0;
                            stage = Stage.EDIT;
                        }
                    }
                    case EDIT -> {
                        if (next < slots.size()) edit(slots.get(next++));
                        else {
                            if (!hatches.isEmpty() || !shells.isEmpty()) throw new IOException("有选中的位置不属于这台机器，请重新选部件。");
                            if (!foundChannels.containsAll(requestedChannels))
                                throw new IOException("该档位无法原位更换，请保留当前尺寸和档位。");
                            stage = Stage.CHECK;
                        }
                    }
                    case CHECK -> {
                        if (!edits.isEmpty() && !detached.checkStructure()) throw new IOException("换完后机器无法成型，请调整所选部件。");
                        next = 0;
                        stage = Stage.PUBLISH;
                    }
                    case PUBLISH -> {
                        if (next < edits.size()) append(edits.get(next++));
                        else finishReplacement();
                    }
                    default -> throw new IllegalStateException("Invalid native action preparation stage");
                }
            }
        } finally {
            detached.controller.setWorldObj(previousWorld);
            if (RunnableMachineUpdate.isCurrentThreadEnabled() != updates)
                RunnableMachineUpdate.setCurrentThreadEnabled(updates);
        }
        return stage == Stage.DONE;
    }

    private void requireCurrent() throws IOException {
        HologramNativeDemolitionPlan.requireOriginal(anchor, world, chunks);
        if (!layout.current(machine)) throw HologramFormedMember.changed();
        if (operation == Operation.REPLACE && (machine.getMaxProgresstime() > 0 || controller.isActive()))
            throw new IOException("机器正在运行，停机后再换件。");
    }

    private void initialize() throws IOException {
        var portable = new NBTTagCompound();
        HologramNativeConfiguration.capture(controller, null, portable);
        BaseMetaTileEntity fresh = HologramNativeTargetPlan.freshController(anchor.metaId(), layout.facing(), portable);
        fresh.xCoord = anchor.x();
        fresh.yCoord = anchor.y();
        fresh.zCoord = anchor.z();
        detached = new HologramProjectorSimulation(
            fresh,
            fresh.getMetaTileEntity(),
            null,
            signal,
            null,
            layout.facing(),
            false);
    }

    private boolean readNext() throws IOException {
        if (cursor == null || cursor.done() == cursor.total()) {
            if (!pieces.hasNext()) return false;
            var piece = pieces.next();
            elements = layout.definition()
                .getStructureFor(piece.name());
            if (elements == null || elements.length == 0) throw new IOException(HologramFormedStructure.UNAVAILABLE);
            cursor = new HologramStructureCursor(elements, piece.a(), piece.b(), piece.c());
        }
        var element = elements[cursor.done()];
        var offset = cursor.declarationOffset(layout.facing());
        if (offset == null || offset.x() == 0 && offset.y() == 0 && offset.z() == 0) return true;
        var role = roles.computeIfAbsent(element, HologramFormedActionPreparation::role);
        if (role.air() || operation == Operation.DEMOLISH && role.unbound()) return true;
        var position = new Position(
            Math.addExact(anchor.x(), offset.x()),
            Math.addExact(anchor.y(), offset.y()),
            Math.addExact(anchor.z(), offset.z()));
        if (!positions.add(key(position))) return true;
        HologramBlueprintLimits.require(1L + positions.size());
        var member = HologramFormedMember.read(world, chunks, position.x(), position.y(), position.z(), false);
        if (member.metaTile() instanceof MTEEnhancedMultiBlockBase<?>) throw new IOException("结构里有另一台控制器，请分开机器后再试。");
        seed(member, detached.world);
        detached.elements.put(position, element);
        slots.add(new Slot(new Offset(offset.x(), offset.y(), offset.z()), position, element, role, member));
        return true;
    }

    private static Role role(IStructureElement<?> element) {
        if (HologramElementCatalog.nativeAir(element)) return new Role(true, false, Collections.emptySet());
        boolean unbound = false;
        var channels = new HashSet<String>();
        for (var part : HologramElementCatalog.parts(element, false)) {
            if (part == StructureUtility.notAir()) unbound = true;
            var declared = part.getChannels();
            if (declared != null) channels.addAll(declared);
        }
        return new Role(false, unbound, channels);
    }

    private static long key(Position position) {
        return CoordinatePacker.pack(position.x(), position.y(), position.z());
    }

    private static void seed(HologramFormedMember member, HologramNativePreviewWorld shadow) throws IOException {
        Block block = member.block();
        if (block == Blocks.air) return;
        int x = member.x(), y = member.y(), z = member.z();
        if (!shadow.setBlock(x, y, z, block, member.metadata(), 0)) throw HologramFormedMember.changed();
        var tile = shadow.getTileEntity(x, y, z);
        if (member.metaTile() != null && tile instanceof BaseMetaTileEntity base) {
            base.setInitialValuesAsNBT(null, (short) member.metaId());
            if (member.facing() >= 0)
                base.setFrontFacing(net.minecraftforge.common.util.ForgeDirection.getOrientation(member.facing()));
            if (base.getMetaTileEntity() == null || base.getMetaTileEntity()
                .getClass()
                != member.metaTile()
                    .getClass()
                || HologramBlockIdentity.front(base) != member.facing()) throw HologramFormedMember.changed();
        } else if (member.tile() != null) {
            if (tile == null || tile.getClass() != member.tile()
                .getClass()) throw HologramFormedMember.changed();
            var state = new NBTTagCompound();
            member.tile()
                .writeToNBT(state);
            tile.readFromNBT(state);
        }
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    private void prove(Slot slot) throws IOException {
        var member = slot.original();
        if (!((IStructureElement) slot.element())
            .check(detached.context, detached.world, member.x(), member.y(), member.z()))
            throw HologramFormedMember.changed();
        if (operation == Operation.DEMOLISH && actionable(slot)) demolitionMembers.add(member);
    }

    private static boolean actionable(Slot slot) {
        var member = slot.original();
        return !slot.role()
            .unbound() && member.block() != Blocks.air
            && !member.block()
                .getMaterial()
                .isLiquid()
            && !HologramNativeSourceWater.optionalWater(member.block());
    }

    private void edit(Slot slot) throws IOException {
        Offset at = slot.offset();
        var member = slot.original();
        var hatch = hatches.remove(at);
        var shell = shells.remove(at);
        boolean channel = false;
        for (String name : slot.role()
            .channels()) if (requestedChannels.contains(name)) {
                foundChannels.add(name);
                channel = true;
            }
        if (hatch == null && shell == null && !channel) return;
        if (!actionable(slot)) {
            if (hatch == null && shell == null) return;
            throw new IOException("该位置没有可换的机器部件，请重新选择。");
        }
        var oldMaterial = member.material();
        if (oldMaterial == null) throw new IOException("无法读取这个部件的材料，请重新选择。");
        var probe = detached.probe;
        var position = slot.position();
        ItemStack material;
        if (hatch != null) {
            material = probe.selectFormedHatch(slot.element(), position, hatch.id(), hatch.facing(), member.facing());
        } else if (shell != null) {
            material = probe.selectShell(slot.element(), position, signal, shell);
        } else {
            if (member.tile() != null) return;
            material = channelMaterial(slot);
            if (HologramValues.same(material, oldMaterial)) return;
            if (!probe.place(material, position)) throw new IOException("机器用不了所选档位，请换一个档位。");
        }
        var tile = detached.world.getTileEntity(position.x(), position.y(), position.z());
        int facing = tile instanceof BaseMetaTileEntity base ? HologramBlockIdentity.front(base) : -1;
        var target = detached.world.getBlock(position.x(), position.y(), position.z());
        int meta = detached.world.getBlockMetadata(position.x(), position.y(), position.z());
        if (HologramValues.same(oldMaterial, material) && member.facing() == facing) {
            if (target != member.block() || meta != member.metadata()) seed(member, detached.world);
            return;
        }
        if (coilGuard == null)
            coilGuard = HologramEbfCoilReplacement.guardChangedMember(machine, world, anchor, member, target, meta);
        edits.add(new Edit(slot, material));
    }

    private ItemStack channelMaterial(Slot slot) throws IOException {
        var offered = detached.probe.query(slot.element(), slot.position(), signal);
        if (offered != null && offered.getStacks() != null) for (var item : offered.getStacks()) {
            if (item != null && item.getItem() instanceof ItemBlock
                && !(item.getItem() instanceof ItemMachines)
                && item.getItemDamage() >= 0
                && item.getItemDamage() < 32767) {
                var selected = item.copy();
                selected.stackSize = 1;
                return selected;
            }
        }
        throw new IOException("这个部件没有可用的档位材料，请换一个档位。");
    }

    private void finishDemolition() throws IOException {
        requireCurrent();
        if (demolitionMembers.isEmpty()) throw new IOException(HologramFormedStructure.UNAVAILABLE);
        demolitionMembers.add(anchor);
        demolition = new HologramNativeDemolitionPlan(demolitionMembers, layout);
        stage = Stage.DONE;
    }

    private void append(Edit edit) throws IOException {
        var member = edit.slot()
            .original();
        var p = edit.slot()
            .position();
        var offset = edit.slot()
            .offset();
        var block = detached.world.getBlock(p.x(), p.y(), p.z());
        int meta = detached.world.getBlockMetadata(p.x(), p.y(), p.z());
        if (block == Blocks.air || Block.getBlockFromItem(
            edit.material()
                .getItem())
            != block) throw new IOException("所选部件无法留在原位，请重新选择。");
        var tile = detached.world.getTileEntity(p.x(), p.y(), p.z());
        int facing = tile instanceof BaseMetaTileEntity base ? HologramBlockIdentity.front(base) : -1;
        var display = tile == null ? null : HologramDisplaySnapshot.projection(tile);
        var material = edit.material();
        rows.add(
            new HologramNativeTargetPlan.Cell(
                offset.x(),
                offset.y(),
                offset.z(),
                block,
                meta,
                material,
                facing,
                display,
                display,
                null,
                null,
                false));
        replacements.put(key(p), member);
        var oldItem = member.material();
        boolean turn = HologramValues.same(oldItem, material) && member.facing() >= 0
            && facing >= 0
            && member.facing() != facing;
        if (turn) facingOnly.add(key(p));
        var cell = new HologramControllerTarget.Cell(
            p.x(),
            p.y(),
            p.z(),
            offset.x(),
            offset.y(),
            offset.z(),
            blockName(member.block()),
            blockName(block),
            member.metadata(),
            meta,
            member.block(),
            block,
            oldItem,
            material,
            member.tile() == null ? null : HologramDisplaySnapshot.projection(member.tile()),
            display,
            false,
            false,
            false,
            turn ? "turn" : "replace",
            HologramElementCatalog.hatchRole(
                edit.slot()
                    .element()),
            "",
            material.getItem() instanceof ItemMachines ? "item" : "block",
            "",
            member.facing(),
            facing,
            null,
            null,
            -1,
            false,
            HologramControllerTarget.TargetKind.MATERIAL);
        demand.add(cell);
        snapshot.append(cell);
    }

    private static String blockName(Block block) {
        Object name = Block.blockRegistry.getNameForObject(block);
        return name == null ? "" : name.toString();
    }

    private void finishReplacement() throws IOException {
        requireCurrent();
        replacement = new HologramNativeReplacementPlan(
            layout,
            anchor,
            world,
            chunks,
            replacements,
            facingOnly,
            coilGuard);
        materialDemand = demand.seal();
        var metadata = new NBTTagCompound();
        metadata.setBoolean("nativeTargetReady", true);
        metadata.setBoolean("nativeExecutionSupported", true);
        publication = snapshot.finish(metadata, materialDemand.forOperation(Operation.REPLACE));
        stage = Stage.DONE;
    }

    HologramNativeDemolitionPlan demolition() {
        return demolition;
    }

    HologramNativeReplacementPlan replacement() {
        return replacement;
    }

    HologramNativeExecutionRows.View rows() {
        return rows.view();
    }

    HologramNativeMaterialDelta materialDemand() {
        return materialDemand;
    }

    NBTTagCompound snapshot() {
        return publication;
    }

    @Override
    public void close() {
        if (detached != null) detached.close();
        detached = null;
    }
}
