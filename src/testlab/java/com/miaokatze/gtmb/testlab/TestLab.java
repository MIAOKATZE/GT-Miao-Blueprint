// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab;

import java.io.File;
import java.io.IOException;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.World;
import net.minecraftforge.common.DimensionManager;
import net.minecraftforge.common.MinecraftForge;

import com.miaokatze.gtmb.hologram.HologramRuntimeMetrics;
import com.miaokatze.gtmb.main.GTMiaoBlueprint;
import com.miaokatze.miaokatzecore.testlab.base.TestLabDimensionBase;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.event.FMLServerStartingEvent;

/** Configuration-only lifecycle facade. Disabled calls do not initialize dimensions, worlds, handlers or probes. */
public final class TestLab {

    private static TestLabConfig config;
    private static TestLabDimensionBase dimension;
    private static TestLabRuntime runtime;
    private static boolean dimensionRegistered, providerRegistered, handlerRegistered;
    private static volatile boolean serverLifecycleActive;
    private static final TestLabClientMapping clientMapping = new TestLabClientMapping();
    private static String reason = "Local config opt-in has not been loaded";

    private TestLab() {}

    public static void preInit(File configurationDirectory) {
        try {
            config = TestLabConfig.load(configurationDirectory);
            reason = config.enabled ? "Configured; awaiting dimension registration" : "Disabled in gtmb-testlab.cfg";
        } catch (Exception failure) {
            config = null;
            reason = "Config rejected: " + failure.getMessage();
            GTMiaoBlueprint.LOG.error("GTMB testlab stays disabled", failure);
        }
    }

    public static void init() {
        if (config == null || !config.enabled || providerRegistered) return;
        TestLabDimensionBase candidate = new TestLabDimensionBase(
            config.dimension,
            config.provider,
            TestLabWorldProvider.class,
            false,
            "GTMB Agent TestLab");
        if (!candidate.registerProviderOnly(true)) {
            reason = candidate.problem() != null ? candidate.problem()
                : "Dimension/Provider ID occupied; lab disabled";
            return;
        }
        dimension = candidate;
        providerRegistered = dimension.isProviderRegistered();
        com.miaokatze.miaokatzecore.api.testlab.LabRegistry.register(TestLabModule.INSTANCE);
        try {
            com.miaokatze.gtmb.util.ProbeChunkTickets.ensureRegistered();
            // Registering the dimension during init would make loadAllWorlds eagerly create it.
            reason = "Provider configured; awaiting save ownership validation after normal worlds load";
        } catch (RuntimeException failure) {
            dimension.rollbackProvider("Registration failed: " + failure);
            dimensionRegistered = dimension.isRegistered();
            providerRegistered = dimension.isProviderRegistered();
            dimension = null;
            reason = "Registration failed: " + failure;
            GTMiaoBlueprint.LOG.error("GTMB testlab registration rolled back", failure);
        }
    }

    /** Integrated startup must not see a pending remote client's transient mapping in loadAllWorlds. */
    public static void beforeServerWorldsLoad() {
        serverLifecycleActive = true;
        clientMapping.beforeServerWorldsLoad(dimensionRegistered);
    }

    public static void serverStarting(FMLServerStartingEvent event) {
        if (config == null || !config.enabled || !providerRegistered || dimension == null || dimensionRegistered)
            return;
        try {
            if (DimensionManager.isDimensionRegistered(config.dimension))
                throw new IOException("Dimension ID became occupied; lab disabled for this save");
            if (MinecraftServer.getServer() == null || MinecraftServer.getServer()
                .worldServerForDimension(0) == null)
                throw new IOException("Overworld unavailable for save ownership validation");
            new TestLabOwnership(
                MinecraftServer.getServer()
                    .worldServerForDimension(0)
                    .getSaveHandler()
                    .getWorldDirectory()
                    .toPath(),
                config);
            // FMLServerStarting follows loadAllWorlds. Register only after the actual save was validated.
            if (!dimension.registerDimensionOnServerStart()) {
                providerRegistered = dimension.isProviderRegistered();
                dimensionRegistered = dimension.isRegistered();
                throw new IOException(
                    dimension.problem() != null ? dimension.problem() : "Dimension registration refused");
            }
            dimensionRegistered = dimension.isRegistered();
            runtime = new TestLabRuntime(config);
            FMLCommonHandler.instance()
                .bus()
                .register(runtime);
            MinecraftForge.EVENT_BUS.register(runtime);
            handlerRegistered = true;
            TestLabModule.registerOpisHold();
            if (config.performance) HologramRuntimeMetrics.setEnabled(true);
            event.registerServerCommand(new TestLabCommand(runtime));
            com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.install();
            reason = "Enabled for the validated save; world remains unloaded until an operation or durable cut redo";
        } catch (Exception failure) {
            TestLabModule.unregisterOpisHold();
            if (handlerRegistered && runtime != null) {
                FMLCommonHandler.instance()
                    .bus()
                    .unregister(runtime);
                MinecraftForge.EVENT_BUS.unregister(runtime);
            }
            handlerRegistered = false;
            runtime = null;
            if (config.performance) HologramRuntimeMetrics.setEnabled(false);
            if (dimension != null && dimension.isRegistered()) dimension.unregisterDimensionOnServerStop();
            dimensionRegistered = dimension != null && dimension.isRegistered();
            providerRegistered = dimension != null && dimension.isProviderRegistered();
            reason = "Save registration refused: " + failure.getMessage();
            GTMiaoBlueprint.LOG.error("GTMB testlab stays unavailable for this save", failure);
        }
    }

    public static void serverStopping() {
        com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.stop();
        TestLabModule.unregisterOpisHold();
        if (runtime == null) return;
        runtime.stop("Server stopping");
        FMLCommonHandler.instance()
            .bus()
            .unregister(runtime);
        MinecraftForge.EVENT_BUS.unregister(runtime);
        handlerRegistered = false;
        runtime = null;
        if (config.performance) HologramRuntimeMetrics.setEnabled(false);
        // The dimension is unregistered only after Forge has stopped/unloaded the server worlds.
    }

    public static void serverStopped() {
        serverLifecycleActive = false;
        if (!dimensionRegistered || config == null) return;
        if (dimension != null) {
            dimension.unregisterDimensionOnServerStop();
            dimensionRegistered = dimension.isRegistered();
        } else {
            dimensionRegistered = false;
        }
        reason = "Server stopped; provider retained, next save requires a fresh ownership validation";
    }

    /** Local opt-in/provider readiness only. Does not grant server admission or create a world. */
    public static boolean clientMappingAvailable() {
        return config != null && config.enabled && providerRegistered;
    }

    /** Physical-client connection lifecycle only; no property, remote packet or dedicated-server path opts in. */
    public static void clientConnected(Object connection, boolean local) {
        if (!clientMappingAvailable() || !FMLCommonHandler.instance()
            .getSide()
            .isClient()) return;
        clientMapping.connected(
            connection,
            local,
            true,
            providerRegistered,
            dimensionRegistered || serverLifecycleActive,
            config.dimension,
            config.provider);
    }

    public static void clientDisconnected(Object connection) {
        if (!clientMappingAvailable() || !FMLCommonHandler.instance()
            .getSide()
            .isClient()) return;
        clientMapping.disconnected(connection, dimensionRegistered);
    }

    /** Provider spawn hints are read-only on the client, where server save admission never runs. */
    static TestLabZone configuredEntrance() {
        return clientMappingAvailable() ? config.zones.get(0) : null;
    }

    public static boolean isEnabled() {
        return config != null && config.enabled
            && (dimensionRegistered || (dimension != null && dimension.isRegistered()));
    }

    /** Exact 4-layer world ownership verification delegated to Core {@link TestLabDimensionBase}. */
    public static boolean ownsWorld(World world) {
        if (!isEnabled() || world == null) return false;
        if (dimension != null) return dimension.ownsWorld(world);
        return TestLabDimensionBase.ownsWorld(world, config.dimension, config.provider, TestLabWorldProvider.class);
    }

    static TestLabRuntime runtime() {
        return runtime;
    }

    static TestLabConfig rawConfig() {
        return config;
    }

    static TestLabConfig configuration() {
        if (!isEnabled()) throw new IllegalStateException("Testlab is disabled");
        return config;
    }

    public static NBTTagCompound status() {
        NBTTagCompound n = runtime == null ? new NBTTagCompound() : runtime.status();
        n.setBoolean("configEnabled", config != null && config.enabled);
        n.setBoolean("enabled", isEnabled());
        n.setBoolean("dimensionRegistered", dimensionRegistered);
        n.setBoolean("providerRegistered", providerRegistered);
        n.setBoolean("providerReady", providerRegistered);
        n.setBoolean("clientDimensionMapped", clientMapping.owned());
        n.setBoolean("handlerRegistered", handlerRegistered);
        n.setString("reason", reason);
        n.setInteger("dimensionId", config == null ? TestLabConfig.DEFAULT_DIMENSION : config.dimension);
        n.setInteger("providerId", config == null ? TestLabConfig.DEFAULT_DIMENSION : config.provider);
        n.setInteger("maxOwnedChunks", config == null ? 0 : config.maxChunks);
        n.setBoolean("nativePlatformsConfigured", config != null && config.nativePlatforms);
        n.setInteger("nativePlatformMaxOwnedChunks", config == null ? 0 : config.nativeMaxChunks);
        n.setInteger(
            "activeMaxOwnedChunks",
            config == null ? 0
                : n.getString("runKind")
                    .startsWith("native-") ? config.nativeMaxChunks : config.maxChunks);
        if (runtime == null) {
            n.setString("state", isEnabled() ? "IDLE" : "DISABLED");
            n.setString("runId", "");
            n.setString("runKind", "");
        }
        if (config != null) {
            NBTTagList zones = new NBTTagList();
            for (TestLabZone zone : config.zones) zones.appendTag(zone.tag());
            n.setTag("zones", zones);
        }
        return n;
    }

    public static NBTTagCompound report() {
        return runtime == null ? new NBTTagCompound() : runtime.report();
    }

    /** Detached coordinates for the current configured composite run; never enables or loads the lab. */
    public static NBTTagCompound compositeManifest() {
        return runtime == null ? new NBTTagCompound() : runtime.compositeManifest();
    }

    /** Detached current native catalog/session evidence. Reading never loads a dimension or selects a facility. */
    public static NBTTagCompound nativeManifest() {
        return runtime == null ? new NBTTagCompound() : runtime.nativeManifest();
    }

    public static NBTTagCompound nativePageManifest(String id) throws IOException {
        if (!isEnabled() || runtime == null) throw new IOException("Native platform session is not active");
        return runtime.nativePageManifest(id);
    }

    /** Fixed owned page only, for the admitted connected survival actor of the active native-test session. */
    public static void useNativeFacility(World world, EntityPlayerMP actor, String id) throws IOException {
        if (!isEnabled() || runtime == null) throw new IOException("Native platform session is not active");
        runtime.useNativeFacility(world, actor, id);
    }

    /** Fixed owned facility switch for the active configured actor. No arbitrary coordinates or world authority. */
    public static void useCompositeFacility(World world, EntityPlayerMP actor, String facility) throws IOException {
        if (!isEnabled() || runtime == null) throw new IOException("Composite lab is not active");
        runtime.useCompositeFacility(world, actor, facility);
    }

    public static ItemStack testItem() {
        return runtime == null || runtime.actor() == null ? null
            : runtime.actor()
                .tool();
    }

    /** Narrow read-only admission for a common-side native fixture bridge; does not load chunks or grant permission. */
    public static boolean isOwnedFixture(World world, EntityPlayerMP actor, int x, int y, int z, int sx, int sy,
        int sz) {
        return isEnabled() && runtime != null && runtime.ownsFixture(world, actor, x, y, z, sx, sy, sz);
    }

    /** Actual special-effect entry: ordinary projector behavior is separate, and is never made unlimited. */
    public static boolean useTestItem(ItemStack item, EntityPlayerMP actor, World world, int x, int y, int z) {
        return isEnabled() && runtime != null
            && runtime.active()
            && runtime.actor() != null
            && runtime.ownsFixture(world, actor, x, y, z, 1, 1, 1)
            && runtime.actor()
                .use(item, actor, world, x, y, z);
    }
}
