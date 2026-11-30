// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.lang.reflect.Constructor;
import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.world.ChunkPosition;
import net.minecraft.world.chunk.Chunk;

import com.gtnewhorizon.structurelib.alignment.constructable.IConstructable;

import gregtech.api.GregTechAPI;
import gregtech.api.interfaces.tileentity.IGregTechTileEntity;
import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import gregtech.api.metatileentity.implementations.MTEMultiBlockBase;
import gregtech.api.threads.RunnableMachineUpdate;

/**
 * Real GTSR constructor and native formation with or without the optional native footprint publisher.
 * Detached registries, no game started.
 */
public final class HologramOreCenterSiteRegression {

    private HologramOreCenterSiteRegression() {}

    public static void main(String[] args) {
        int status = 0;
        try {
            Class<?> bootstrap = Class.forName("com.miaokatze.gtmb.testutil.MinecraftTestBootstrap");
            if (!(Boolean) bootstrap.getMethod("enter", Class.class, String[].class)
                .invoke(null, HologramOreCenterSiteRegression.class, args)) return;
            Thread.currentThread()
                .setName("Server thread");
            net.minecraft.launchwrapper.Launch.classLoader
                .registerTransformer("com.miaokatze.gtmb.hologram.HologramNativeSiteEventFixtureTransformer");
            Class.forName("com.miaokatze.gtmb.hologram.HologramNativeSavedWorldRegression")
                .getMethod("withOfflineRegistries", Runnable.class)
                .invoke(null, (Runnable) () -> {
                    try {
                        run(args);
                    } catch (Exception failure) {
                        throw new RuntimeException(failure);
                    }
                });
        } catch (Throwable failure) {
            failure.printStackTrace();
            status = 1;
        }
        System.exit(status);
    }

    static void run(String[] args) throws Exception {
        HologramOreCenterStallInvestigation.registry();
        initializeNativeStatusMaterials();
        Class<?> type = Class.forName("com.miaokatze.gtsr.common.machine.orecenter.MTEMineralIntegrationCenter");
        // Detached fixture factory only. Runtime production access remains public operationStatus.
        Constructor<?> ctor = type.getDeclaredConstructor(String.class);
        ctor.setAccessible(true);
        HologramOreCenterStallInvestigation.prototype(ctor);
        System.out.println(
            "FIXTURE_SCOPE GTSR sourceJar=" + type.getProtectionDomain()
                .getCodeSource()
                .getLocation() + " nativeChecks=true forcedFormedFlag=false game=false");
        if (args.length == 1 && args[0].equals("gapped")) {
            verify(ctor, 1, 0b101101, false);
            return;
        }
        if (args.length == 2) {
            int tier = Integer.parseInt(args[0]), sectors = Integer.parseInt(args[1]);
            verify(ctor, tier, (1 << sectors) - 1, true);
            return;
        }
        if (args.length != 0)
            throw new IllegalArgumentException("Expected no arguments, gapped, or tier and sector count");
        for (int tier : new int[] { 1, 4 })
            for (int sectors : new int[] { 1, 5, 6 }) verify(ctor, tier, (1 << sectors) - 1, true);
        verify(ctor, 1, 0b101101, false);
        System.out.println("CENTER_PUBLIC_STATUS_CONTRACTS_PASSED samplesOnly=true jointModLayouts=NOT_COVERED");
    }

    private static void initializeNativeStatusMaterials() throws Exception {
        // Public operationStatus resolves an optional BW booster fluid. As in existing isolated
        // material fixtures, supply its actual mod-owner context while native declarations initialize.
        var loader = cpw.mods.fml.common.Loader.instance();
        var field = cpw.mods.fml.common.Loader.class.getDeclaredField("modController");
        field.setAccessible(true);
        Object previous = field.get(loader);
        var controller = new cpw.mods.fml.common.LoadController(loader);
        var active = cpw.mods.fml.common.LoadController.class.getDeclaredField("activeContainer");
        active.setAccessible(true);
        var metadata = new cpw.mods.fml.common.ModMetadata();
        metadata.modId = "bartworks";
        metadata.name = "BartWorks";
        active.set(controller, new cpw.mods.fml.common.DummyModContainer(metadata));
        field.set(loader, controller);
        try {
            Class.forName("bartworks.system.material.WerkstoffLoader");
        } finally {
            field.set(loader, previous);
        }
    }

    private static HologramNativePreviewWorld geometry(Constructor<?> ctor, int tier, int sectors) throws Exception {
        var base = new BaseMetaTileEntity();
        Object machine = HologramOreCenterStallInvestigation.center(ctor, base);
        var initial = HologramResourceWorld.declarations(GregTechAPI.sBlockMachines, 0);
        base.yCoord = 128;
        base.setWorldObj(initial);
        initial.tile = base;
        var result = HologramNativePreviewWorld.open(base);
        base.setWorldObj(result);
        boolean updates = RunnableMachineUpdate.isCurrentThreadEnabled();
        try {
            RunnableMachineUpdate.setCurrentThreadEnabled(false);
            ItemStack signal = HologramOreCenterStallInvestigation.signal(tier, sectors);
            ((IConstructable) machine).construct(signal, false);
            machine.getClass()
                .getMethod("onPreviewStructureComplete", ItemStack.class)
                .invoke(machine, signal);
        } finally {
            RunnableMachineUpdate.setCurrentThreadEnabled(updates);
        }
        return result;
    }

    private static void formNatively(BaseMetaTileEntity base, int tier, int mask) throws Exception {
        base.disableWorking();
        var machine = (MTEMultiBlockBase) base.getMetaTileEntity();
        var provider = (MTEEnhancedMultiBlockBase<?>) machine;
        var method = machine.getClass()
            .getMethod("operationStatus");
        for (int tick = 1; tick <= 10000; tick++) {
            base.getWorld()
                .getWorldInfo()
                .incrementTotalWorldTime(tick);
            machine.onPostTick(base, tick);
            NBTTagCompound status = (NBTTagCompound) method.invoke(machine);
            if (status.getInteger("Tier") == tier - 1 && status.getInteger("Sectors") == mask
                && status.getBoolean("Formed")
                && !status.getBoolean("CheckingFormation")) {
                if (HologramFormedStructure.supported(provider)) try {
                    HologramFormedStructure.current(provider);
                } catch (java.io.IOException nativePending) {
                    continue;
                }
                System.out.println("CENTER_NATIVE_FORMATION tier=" + tier + " mask=" + mask + " nativeTicks=" + tick);
                return;
            }
        }
        throw new AssertionError(
            "Native center did not establish the requested public formation status: " + method.invoke(machine));
    }

    private static void verify(Constructor<?> ctor, int tier, int mask, boolean prefix) throws Exception {
        HologramNativePreviewWorld generated;
        BaseMetaTileEntity live;
        if (prefix) {
            generated = geometry(ctor, tier, Integer.bitCount(mask));
            live = (BaseMetaTileEntity) generated.getTileEntity(0, 128, 0);
        } else {
            live = new BaseMetaTileEntity();
            HologramOreCenterStallInvestigation.center(ctor, live);
            var initial = HologramResourceWorld.declarations(GregTechAPI.sBlockMachines, 0);
            live.yCoord = 128;
            live.setWorldObj(initial);
            initial.tile = live;
            generated = HologramNativePreviewWorld.open(live);
            live.setWorldObj(generated);
            Object shape = Class.forName("com.miaokatze.gtsr.common.machine.orecenter.CenterStructure")
                .getConstructor()
                .newInstance();
            if (!(Boolean) shape.getClass()
                .getMethod("construct", IGregTechTileEntity.class, int.class, int.class, boolean.class)
                .invoke(shape, live, tier - 1, mask, false)) throw new AssertionError("Native gapped geometry failed");
            // Port positions come from the public native preview, not private center fields.
            var template = geometry(ctor, tier, 1);
            for (var cursor = template.currentPlacements(); cursor.hasNext();) {
                var cell = cursor.next();
                if (!(cell.tile() instanceof IGregTechTileEntity)) continue;
                generated.setBlock(cell.x(), cell.y(), cell.z(), cell.block(), cell.meta(), 2);
                TileEntity placed = generated.getTileEntity(cell.x(), cell.y(), cell.z());
                placed.readFromNBT(HologramNativeCapture.capture(cell.tile()));
                placed.setWorldObj(generated);
            }
        }
        HologramResourceWorld.create(() -> new Scene(generated));
        formNatively(live, tier, mask);
        var machine = (MTEEnhancedMultiBlockBase<?>) live.getMetaTileEntity();
        if (!HologramFormedStructure.supported(machine)) {
            System.out.println("CENTER_LEGACY_NO_CACHED_PARAMETERS mask=" + mask);
            return;
        }
        var found = HologramFormedStructure.current(machine);
        if (found.main() != tier || found.configurationExact() != prefix
            || prefix && found.channels()
                .getInteger("ore_center_sectors") != Integer.bitCount(mask))
            throw new AssertionError("Cached formation parameters disagree with native formation: " + found);
        System.out.println("CENTER_CACHED_PARAMETERS_PASS tier=" + tier + " mask=" + mask + " exact=" + prefix);
    }

    /** Native hatch enumeration reads actual chunk TE maps; the old generation world has no chunks. */
    private static final class Scene extends HologramResourceWorld {

        private final HologramNativePreviewWorld generated;
        private final Map<Long, Chunk> chunks = new LinkedHashMap<>();

        Scene(HologramNativePreviewWorld generated) {
            super(GregTechAPI.sBlockMachines, 0);
            this.generated = generated;
            tile = generated.tile;
            tile.setWorldObj(this);
            for (var cursor = generated.currentPlacements(); cursor.hasNext();) {
                var p = cursor.next();
                if (p.tile() != null) {
                    p.tile()
                        .setWorldObj(this);
                    getChunkFromChunkCoords(p.x() >> 4, p.z() >> 4).chunkTileEntityMap
                        .put(new ChunkPosition(p.x() & 15, p.y(), p.z() & 15), p.tile());
                }
            }
            getChunkFromChunkCoords(tile.xCoord >> 4, tile.zCoord >> 4).chunkTileEntityMap
                .put(new ChunkPosition(tile.xCoord & 15, tile.yCoord, tile.zCoord & 15), tile);
        }

        @Override
        public Chunk getChunkFromChunkCoords(int cx, int cz) {
            long key = ((long) cx << 32) ^ (cz & 0xffffffffL);
            return chunks.computeIfAbsent(key, ignored -> new Chunk(this, cx, cz));
        }

        @Override
        public Block getBlock(int x, int y, int z) {
            return generated.getBlock(x, y, z);
        }

        @Override
        public int getBlockMetadata(int x, int y, int z) {
            return generated.getBlockMetadata(x, y, z);
        }

        @Override
        public TileEntity getTileEntity(int x, int y, int z) {
            return generated.getTileEntity(x, y, z);
        }

        @Override
        public boolean blockExists(int x, int y, int z) {
            return generated.blockExists(x, y, z);
        }

        @Override
        boolean previewChunkExists(int x, int z) {
            return true;
        }

        @Override
        public boolean setBlock(int x, int y, int z, Block block, int meta, int flags) {
            boolean result = generated.setBlock(x, y, z, block, meta, flags);
            TileEntity placed = generated.getTileEntity(x, y, z);
            var chunk = getChunkFromChunkCoords(x >> 4, z >> 4);
            var at = new ChunkPosition(x & 15, y, z & 15);
            if (placed == null) chunk.chunkTileEntityMap.remove(at);
            else {
                placed.setWorldObj(this);
                chunk.chunkTileEntityMap.put(at, placed);
            }
            return result;
        }

    }
}
