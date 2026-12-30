// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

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
import net.minecraft.item.Item;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.util.LongHashMap;
import net.minecraft.world.WorldServer;

import com.github.bsideup.jabel.Desugar;
import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.gtnewhorizon.structurelib.structure.IStructureElement;
import com.gtnewhorizon.structurelib.structure.StructureUtility;
import com.miaokatze.gtmb.hologram.HologramControllerTarget.TargetKind;
import com.miaokatze.gtmb.hologram.HologramNativeReplacementPlan.Action;
import com.miaokatze.gtmb.hologram.HologramNativeReplacementPlan.Difference;
import com.miaokatze.gtmb.hologram.HologramNativeReplacementPlan.GuardSet;
import com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Cell;
import com.miaokatze.gtmb.hologram.HologramNativeTargetPlan.Offset;
import com.miaokatze.gtmb.hologram.HologramProjectorSimulation.Position;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.HatchChoice;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;

import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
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
        TARGET,
        TARGET_ROWS,
        SOURCE_ROWS,
        ORDER,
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
    private final ItemStack sourceSignal, signal;
    private final NBTTagCompound effective;
    private final long formationRevision;
    private final boolean nativeSourceCheck, topology;
    private final Map<Offset, HatchChoice> hatches = new HashMap<>();
    private final Map<Offset, NBTTagCompound> shells = new HashMap<>();
    private final Set<String> requestedChannels;
    private final Set<String> foundChannels = new HashSet<>();
    private final Map<IStructureElement<?>, Role> roles = new IdentityHashMap<>();
    private final Map<IStructureElement<?>, String> hatchRoles = new IdentityHashMap<>();
    private final LongOpenHashSet positions = new LongOpenHashSet();
    private final ArrayList<Slot> slots = new ArrayList<>();
    private final ArrayList<HologramFormedMember> demolitionMembers = new ArrayList<>();
    private final ArrayList<Edit> edits = new ArrayList<>();
    private final GuardSet guards = new GuardSet();
    private final Long2ObjectOpenHashMap<HologramFormedMember> provedMembers;
    private final LongOpenHashSet targetPositions;
    private final ArrayList<Cell> placementOrder;
    private final HologramNativeExecutionRows rows = new HologramNativeExecutionRows();
    private final HologramNativeMaterialDelta.Builder demand = new HologramNativeMaterialDelta.Builder();
    private final HologramNativeTargetSnapshot snapshot;
    private final Iterator<HologramFormedStructure.Piece> pieces;

    private HologramProjectorSimulation detached;
    private HologramNativeTargetPlan nativeTarget;
    private Iterator<Cell> targetRows;
    private IStructureElement<?>[] elements;
    private HologramStructureCursor cursor;
    private int next;
    private int sourceCells = 1, targetCells = 1, removed, added, changed;
    private Stage stage = Stage.READ;
    private HologramNativeDemolitionPlan demolition;
    private HologramNativeReplacementPlan replacement;
    private HologramEbfCoilReplacement coilGuard;
    private HologramNativeMaterialDelta materialDemand;
    private NBTTagCompound publication;

    HologramFormedActionPreparation(BaseMetaTileEntity controller, MTEEnhancedMultiBlockBase<?> machine,
        HologramStockNativeEntry.Intent request, NBTTagCompound settings) throws IOException {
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
        var proof = layout.proof();
        nativeSourceCheck = proof == null;
        if (operation == Operation.REPLACE && proof != null && !proof.configurationExact())
            throw new IOException("当前机器的尺寸或档位未能确认，暂不能改造。");
        formationRevision = HologramFormedStructure.revision(machine, layout);
        if (formationRevision <= 0) throw new IOException(HologramFormedStructure.UNAVAILABLE);
        var coil = projection.channels()
            .get(GTStructureChannels.HEATING_COIL.get());
        if (coil != null && !HologramCoilTiers.valid(coil)) throw new IOException("请选择可用的线圈档位。");
        int sourceMain = proof == null ? 1 : proof.main();
        int main = request.mainExplicit() ? request.main() : sourceMain;
        var sourceChannels = proof == null ? new NBTTagCompound()
            : (NBTTagCompound) proof.channels()
                .copy();
        int installedCoil = HologramFormedStructure.coilSetting(machine);
        if (HologramCoilTiers.valid(installedCoil))
            sourceChannels.setInteger(GTStructureChannels.HEATING_COIL.get(), installedCoil);
        var channels = (NBTTagCompound) sourceChannels.copy();
        requestedChannels = new HashSet<>();
        projection.channels()
            .forEach((name, value) -> {
                if (!sourceChannels.hasKey(name, 3) || sourceChannels.getInteger(name) != value) {
                    channels.setInteger(name, value);
                    requestedChannels.add(name);
                }
            });
        topology = operation == Operation.REPLACE
            && (request.mainExplicit() && (proof == null || main != sourceMain) || requestedChannels.stream()
                .anyMatch(
                    name -> !GTStructureChannels.HEATING_COIL.get()
                        .equals(name)));
        effective = (NBTTagCompound) settings.copy();
        effective.setInteger("main", main);
        effective.setBoolean("mainExplicit", request.mainExplicit() || proof != null);
        effective.setTag("channels", channels);
        effective.setBoolean("noHatches", false);
        sourceSignal = HologramNativeTargetPlan.canonicalTrigger(sourceMain, sourceChannels);
        signal = HologramNativeTargetPlan.canonicalTrigger(main, channels);
        provedMembers = topology ? new Long2ObjectOpenHashMap<>() : null;
        targetPositions = topology ? new LongOpenHashSet() : null;
        placementOrder = topology ? new ArrayList<>() : null;
        for (var choice : projection.hatches()) hatches.put(new Offset(choice.dx(), choice.dy(), choice.dz()), choice);
        var choices = projection.configuration()
            .getTagList(HologramStockNativeWire.REPLACEMENT_CHOICES, 10);
        for (int index = 0; index < choices.tagCount(); index++) {
            var choice = choices.getCompoundTagAt(index);
            shells.put(new Offset(choice.getInteger("x"), choice.getInteger("y"), choice.getInteger("z")), choice);
        }
        if (operation == Operation.REPLACE && !topology
            && hatches.isEmpty()
            && shells.isEmpty()
            && requestedChannels.isEmpty()) throw new IOException("请先选要换的部件或档位。");
        snapshot = operation == Operation.REPLACE
            ? new HologramNativeTargetSnapshot(projection.targetRevision(), anchor.x(), anchor.y(), anchor.z())
            : null;
    }

    boolean advance(long deadline) throws IOException {
        requireCurrent();
        if (stage == Stage.DONE) return true;
        if (System.nanoTime() >= deadline) return false;
        if (detached == null && stage == Stage.READ) initialize();
        var source = detached;
        var previousWorld = source == null ? null : source.controller.getWorldObj();
        boolean updates = HologramGtMachineUpdates.isCurrentThreadEnabled();
        if (updates) HologramGtMachineUpdates.setCurrentThreadEnabled(false);
        if (source != null) source.controller.setWorldObj(source.world);
        try {
            while (stage != Stage.DONE && System.nanoTime() < deadline) {
                switch (stage) {
                    case READ -> {
                        if (!readNext()) {
                            if (slots.isEmpty()) throw new IOException(HologramFormedStructure.UNAVAILABLE);
                            // Stock checks bind stateful declarations, including each distillation output layer.
                            if (nativeSourceCheck) HologramFormedStructure.requireSameStockLayout(detached, layout);
                            stage = Stage.PROVE;
                        }
                    }
                    case PROVE -> {
                        if (next < slots.size()) prove(slots.get(next++));
                        else if (operation == Operation.DEMOLISH) finishDemolition();
                        else if (topology) {
                            stage = Stage.TARGET;
                            return false;
                        } else {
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
                    case TARGET -> {
                        if (nativeTarget == null) nativeTarget = HologramNativeTargetPlan
                            .beginTopology(anchor, layout, signal, effective, provedMembers);
                        if (!nativeTarget.advance(deadline)) return false;
                        requireRequestedChannels(nativeTarget.channels());
                        targetRows = nativeTarget.cells()
                            .iterator();
                        stage = Stage.TARGET_ROWS;
                    }
                    case TARGET_ROWS -> {
                        if (targetRows.hasNext()) compareTarget(targetRows.next());
                        else {
                            if (!hatches.isEmpty() || !shells.isEmpty()) throw new IOException("有选中的位置不属于新结构，请重新选择。");
                            nativeTarget.close();
                            nativeTarget = null;
                            targetRows = null;
                            next = 0;
                            stage = Stage.SOURCE_ROWS;
                        }
                    }
                    case SOURCE_ROWS -> {
                        if (next < slots.size()) removeSourceOnly(slots.get(next++));
                        else {
                            appendAnchor();
                            next = 0;
                            stage = Stage.ORDER;
                        }
                    }
                    case ORDER -> {
                        if (next < placementOrder.size()) rows.add(placementOrder.get(next++));
                        else finishReplacement();
                    }
                    default -> throw new IllegalStateException("Invalid native action preparation stage");
                }
            }
        } finally {
            try {
                if (source != null) {
                    source.controller.setWorldObj(previousWorld);
                    if (stage == Stage.TARGET) {
                        detached = null;
                        source.close();
                    }
                }
            } finally {
                if (HologramGtMachineUpdates.isCurrentThreadEnabled() != updates)
                    HologramGtMachineUpdates.setCurrentThreadEnabled(updates);
            }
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
            sourceSignal,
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
        if (role.air() && !topology && !nativeSourceCheck
            || role.unbound() && operation == Operation.DEMOLISH && !nativeSourceCheck) return true;
        var position = new Position(
            Math.addExact(anchor.x(), offset.x()),
            Math.addExact(anchor.y(), offset.y()),
            Math.addExact(anchor.z(), offset.z()));
        if (!positions.add(key(position))) return true;
        HologramBlueprintLimits.require(1L + positions.size());
        var member = occupant(position);
        if (role.air()) {
            if (member.block() != Blocks.air || member.tile() != null)
                throw HologramNativeReplacementPlan.at(member, "现场原生空位已被占用。");
            return true;
        }
        if (!role.unbound() && member.metaTile() instanceof MTEEnhancedMultiBlockBase<?>)
            throw new IOException("结构里有另一台控制器，请分开机器后再试。");
        seed(member, detached.world, actionable(role, member));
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

    private static void seed(HologramFormedMember member, HologramNativePreviewWorld shadow, boolean copyTileState)
        throws IOException {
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
        } else if (member.tile() != null && copyTileState) {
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
        if (!nativeSourceCheck && !((IStructureElement) slot.element())
            .check(detached.context, detached.world, member.x(), member.y(), member.z()))
            throw HologramFormedMember.changed();
        if (!actionable(slot)) return;
        sourceCells++;
        if (operation == Operation.DEMOLISH) demolitionMembers.add(member);
        else if (topology) provedMembers.put(key(slot.position()), member);
    }

    private static boolean actionable(Slot slot) {
        return actionable(slot.role(), slot.original());
    }

    private static boolean actionable(Role role, HologramFormedMember member) {
        return !role.unbound() && member.block() != Blocks.air
            && !member.block()
                .getMaterial()
                .isLiquid()
            && !HologramNativeSourceWater.optionalWater(member.block());
    }

    private void compareTarget(Cell target) throws IOException {
        var offset = new Offset(target.dx(), target.dy(), target.dz());
        if (offset.x() == 0 && offset.y() == 0 && offset.z() == 0) return;
        var position = new Position(
            Math.addExact(anchor.x(), offset.x()),
            Math.addExact(anchor.y(), offset.y()),
            Math.addExact(anchor.z(), offset.z()));
        long key = key(position);
        if (!targetPositions.add(key)) throw new IOException("原生目标重复声明了同一位置。");
        var owned = provedMembers.get(key);
        var actual = owned == null ? occupant(position) : owned;
        boolean outside = owned == null;
        boolean empty = actual.block() == Blocks.air && actual.tile() == null;
        String role = hatchRole(target.element());
        if (target.requiredAir()) {
            if (outside && !empty) throw obstruction(actual);
            if (outside) remember(actual, Action.RETAIN, true);
            else appendRemoval(actual, offset, role);
            return;
        }
        var material = target.executionMaterial();
        if (target.block() == Blocks.air || material == null
            || material.getItem() == null
            || material.getItem() instanceof ItemMachines
                && ItemMachines.getMetaTileEntity(material) instanceof MTEEnhancedMultiBlockBase<?>)
            throw HologramNativeReplacementPlan.at(actual, "该原生目标不能用于改造。");
        requireSelectedMaterial(actual, offset, target, material);
        targetCells++;
        boolean sameBody = !empty && sameTargetMaterial(actual, target, material, outside);
        boolean sameFacing = target.facing() < 0 || target.facing() == actual.facing();
        if (outside && !empty && (!sameBody || !sameFacing)) throw obstruction(actual);
        Action action;
        if (empty) action = Action.ADD;
        else if (sameBody) action = sameFacing ? Action.RETAIN : Action.TURN;
        else action = Action.REPLACE;
        if (action == Action.ADD) added++;
        if (action == Action.REPLACE || action == Action.TURN) changed++;
        if (action != Action.RETAIN) {
            if (coilGuard == null && !outside) coilGuard = HologramEbfCoilReplacement
                .guardChangedMember(machine, world, anchor, actual, target.block(), target.metadata());
            placementOrder.add(target.execution());
            demand.addExecutionMaterial(action == Action.TURN, material);
        }
        remember(actual, action, outside);
        appendVisual(actual, offset, target, role, action, false);
    }

    private void requireRequestedChannels(HologramChannelTrace.Report report) throws IOException {
        var channels = effective.getCompoundTag("channels");
        for (String name : requestedChannels) {
            var observed = report == null ? null : report.observations.get(name);
            if (observed == null || !observed.explicit || observed.effective != channels.getInteger(name))
                throw new IOException("原生结构未采用所选档位，请重新选择。");
        }
    }

    private HologramFormedMember occupant(Position at) throws IOException {
        try {
            return HologramFormedMember.read(world, chunks, at.x(), at.y(), at.z(), false);
        } catch (IOException unavailable) {
            throw HologramNativeReplacementPlan.at(at.x(), at.y(), at.z(), unavailable.getMessage());
        }
    }

    private void requireSelectedMaterial(HologramFormedMember actual, Offset offset, Cell target, ItemStack material)
        throws IOException {
        var hatch = hatches.remove(offset);
        if (hatch != null && (!(material.getItem() instanceof ItemMachines) || material.getItemDamage() != hatch.id()
            || hatch.facing() >= 0 && target.facing() != hatch.facing()))
            throw HologramNativeReplacementPlan.at(actual, "新结构不接受所选仓室或朝向。");
        var shell = shells.remove(offset);
        if (shell != null && (!shell.getString("item")
            .equals(Item.itemRegistry.getNameForObject(material.getItem()))
            || shell.getInteger("meta") != material.getItemDamage()))
            throw HologramNativeReplacementPlan.at(actual, "新结构不接受所选方块。");
    }

    private boolean sameTargetMaterial(HologramFormedMember actual, Cell target, ItemStack material, boolean outside)
        throws IOException {
        if (!HologramBlockIdentity.same(actual.block(), actual.metadata(), target.block(), target.metadata()))
            return false;
        if (!(material.getItem() instanceof ItemMachines)) {
            if (actual.tile() == null) return target.executionTileData() == null;
            if (!outside && nativeTarget.retainedTileAt(target.dx(), target.dy(), target.dz())) return true;
            if (!outside) throw HologramNativeReplacementPlan.at(actual, "不能确认这件设备可原样保留。");
            return false;
        }
        var expected = ItemMachines.getMetaTileEntity(material);
        return expected != null && actual.metaTile() != null
            && actual.metaId() == material.getItemDamage()
            && actual.metaTile()
                .getClass() == expected.getClass()
            && (!outside || HologramGtNativeItemState.matches(actual.tile(), material));
    }

    private void removeSourceOnly(Slot slot) throws IOException {
        if (actionable(slot) && !targetPositions.contains(key(slot.position())))
            appendRemoval(slot.original(), slot.offset(), hatchRole(slot.element()));
    }

    private String hatchRole(IStructureElement<?> element) {
        return element == null ? "" : hatchRoles.computeIfAbsent(element, HologramElementCatalog::hatchRole);
    }

    private void appendRemoval(HologramFormedMember original, Offset offset, String role) throws IOException {
        if (coilGuard == null)
            coilGuard = HologramEbfCoilReplacement.guardChangedMember(machine, world, anchor, original, Blocks.air, 0);
        remember(original, Action.REMOVE, false);
        var air = new Cell(offset.x(), offset.y(), offset.z(), Blocks.air, 0, null, -1, null, null, null, null, true);
        // Old-only members and occupied required air come before the new program's placement order.
        rows.add(air);
        demand.addExecutionMaterial(true, null);
        removed++;
        appendVisual(original, offset, air, role, Action.REMOVE, false);
    }

    private void appendAnchor() throws IOException {
        if (targetCells <= 1 || sourceCells <= 1) throw new IOException(HologramFormedStructure.UNAVAILABLE);
        var cell = new Cell(
            0,
            0,
            0,
            anchor.block(),
            anchor.metadata(),
            anchor.material(),
            anchor.facing(),
            null,
            null,
            null,
            null,
            false);
        appendVisual(anchor, new Offset(0, 0, 0), cell, "", Action.RETAIN, true);
    }

    private void remember(HologramFormedMember member, Action action, boolean outside) throws IOException {
        HologramBlueprintLimits.require(2L + guards.size());
        guards.add(member, action, outside);
    }

    private static IOException obstruction(HologramFormedMember member) {
        return HologramNativeReplacementPlan.at(member, "新结构的位置已被其他方块占用。");
    }

    private void appendVisual(HologramFormedMember actual, Offset offset, Cell target, String role, Action action,
        boolean controller) {
        var material = actual.block() == Blocks.air ? null : actual.material();
        var display = actual.tile() == null ? null : HologramDisplaySnapshot.projection(actual.tile());
        var targetBlock = action == Action.RETAIN ? actual.block() : target.block();
        var targetMaterial = action == Action.RETAIN ? material : target.executionMaterial();
        var renderMaterial = action == Action.REMOVE ? material : targetMaterial;
        int targetMeta = action == Action.RETAIN ? actual.metadata() : target.metadata();
        int facing = action == Action.RETAIN ? actual.facing() : target.facing();
        var cell = new HologramControllerTarget.Cell(
            actual.x(),
            actual.y(),
            actual.z(),
            offset.x(),
            offset.y(),
            offset.z(),
            blockName(actual.block()),
            blockName(targetBlock),
            actual.metadata(),
            targetMeta,
            actual.block(),
            targetBlock,
            material,
            targetMaterial,
            display,
            action == Action.RETAIN ? display : target.display(),
            controller,
            false,
            false,
            switch (action) {
            case ADD -> HologramStockNativeWire.REPLACEMENT_ADD;
            case REMOVE -> HologramStockNativeWire.REPLACEMENT_REMOVE;
            case REPLACE, TURN -> HologramStockNativeWire.REPLACEMENT_CHANGE;
            case RETAIN -> "ok";
            },
            role,
            "",
            renderMaterial != null && renderMaterial.getItem() instanceof ItemMachines ? "item" : "block",
            "",
            actual.facing(),
            facing,
            null,
            null,
            -1,
            false,
            action == Action.REMOVE ? TargetKind.REQUIRED_AIR : TargetKind.MATERIAL);
        demand.addReplacement(cell, action);
        snapshot.append(cell);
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
            if (target != member.block() || meta != member.metadata()) seed(member, detached.world, true);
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
        layout.requireDefinition(machine);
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
        var oldItem = member.material();
        boolean turn = HologramValues.same(oldItem, material) && member.facing() >= 0
            && facing >= 0
            && member.facing() != facing;
        var action = turn ? Action.TURN : Action.REPLACE;
        remember(member, action, false);
        changed++;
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
        demand.addReplacement(cell, action);
        demand.addExecutionMaterial(turn, material);
        snapshot.append(cell);
    }

    private static String blockName(Block block) {
        Object name = Block.blockRegistry.getNameForObject(block);
        return name == null ? "" : name.toString();
    }

    private void finishReplacement() throws IOException {
        layout.requireDefinition(machine);
        requireCurrent();
        var difference = new Difference(sourceCells, topology ? targetCells : sourceCells, removed, added, changed);
        var counts = difference.tag();
        if (!HologramStockNativeWire.validReplacementDiff(counts))
            throw new IOException(HologramFormedStructure.UNAVAILABLE);
        replacement = new HologramNativeReplacementPlan(
            layout,
            anchor,
            world,
            chunks,
            guards,
            coilGuard,
            difference,
            effective,
            formationRevision,
            topology);
        materialDemand = demand.seal();
        var metadata = new NBTTagCompound();
        metadata.setBoolean("nativeTargetReady", true);
        metadata.setBoolean("nativeExecutionSupported", true);
        metadata.setTag(HologramStockNativeWire.REPLACEMENT_DIFF, counts);
        if (topology) {
            metadata.setBoolean(HologramStockNativeWire.REPLACEMENT_FULL, true);
            for (String key : new String[] { "main", "mainExplicit", "channels", "noHatches" }) metadata.setTag(
                key,
                effective.getTag(key)
                    .copy());
        }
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
        if (nativeTarget != null) nativeTarget.close();
        nativeTarget = null;
        if (detached != null) detached.close();
        detached = null;
    }
}
