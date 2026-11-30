package miaotest.host;

import static miaotest.host.ClientAccess.call;
import static miaotest.host.ClientAccess.field;

import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.google.gson.JsonObject;
import com.miaokatze.gtmb.client.hologram.GtmbEbfActionsProbe;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

/** Bounded real GUI/native construction scene inside the host's existing owned integrated lifecycle. */
public final class GtmbEbfActionsController {
    private final HostClientQa host;
    private final boolean firstFrameRecovery;
    private final String savedCenterCheckpoint;
    private final String savedCenterSha;
    private Object savedCenter;
    private boolean begun;
    private boolean recoveryRegistered;
    private volatile boolean recoveryDone;
    private Object recoveryReport;
    private Throwable recoveryFailure;
    private int readyTicks;

    public GtmbEbfActionsController(HostClientQa host) {
        this.host = host;
        if (!"gtmb".equals(host.module) || !("ebf-actions".equals(host.profile)
            || "preview-performance".equals(host.profile) || "center-construction-timing".equals(host.profile)))
            throw new IllegalArgumentException("Explicit GTMB integrated profile required");
        firstFrameRecovery = Boolean.getBoolean("gtmb.testlab.firstFrameRecovery");
        savedCenterCheckpoint = System.getProperty("gtmb.testlab.savedCenterCheckpoint");
        savedCenterSha = System.getProperty("gtmb.testlab.savedCenterCheckpointSha256");
        if ((savedCenterCheckpoint != null || savedCenterSha != null)
            && (!"center-construction-timing".equals(host.profile) || firstFrameRecovery
                || Boolean.getBoolean("gtmb.testlab.firstFrameAB") || savedCenterCheckpoint == null
                || savedCenterSha == null || !savedCenterSha.matches("[0-9a-f]{64}")))
            throw new IllegalArgumentException("Explicit GTMB saved center requires a checkpoint directory and SHA-256");
        if (firstFrameRecovery && (!"center-construction-timing".equals(host.profile)
            || Boolean.getBoolean("gtmb.testlab.firstFrameAB")
            || System.getProperty("gtmb.testlab.firstFrameRecoveryCheckpoint") == null
            || !System.getProperty("gtmb.testlab.firstFrameRecoveryCheckpointSha256", "").matches("[0-9a-f]{64}")))
            throw new IllegalArgumentException("Explicit GTMB first-frame recovery requires original checkpoint identity");
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    public void tick() throws Exception {
        Object mc = host.mc;
        if (!host.launchedIntegrated) {
            Object menu = field(mc, "currentScreen|field_71462_r");
            if (menu == null || !(Class.forName("net.minecraft.client.gui.GuiMainMenu").isInstance(menu)
                || "lumien.custommainmenu.gui.GuiCustom".equals(menu.getClass().getName()))) return;
            host.check("ebf.no-preexisting-world", field(mc, "theWorld|field_71441_e") == null
                && call(mc, "getIntegratedServer|func_71401_C") == null, "Never replace an existing client world");
            Path requested = Paths.get(System.getProperty("miaotest.host.worldPath"));
            OwnedClientScope.save(requested, requested, host.run);
            if (savedCenterCheckpoint != null) {
                Class<?> fixture = Class.forName("com.miaokatze.gtmb.client.hologram.HologramSavedCenterIntegratedProbe");
                savedCenter = fixture.getMethod("prepare", Object.class, Path.class, Path.class, String.class,
                    String.class, String.class).invoke(null, mc, requested, host.out, host.run, savedCenterCheckpoint,
                        savedCenterSha);
                FMLCommonHandler.instance().bus().register(this);
                host.launchedIntegrated = true;
                try {
                    call(mc, "launchIntegratedServer|func_71371_a", host.world, "Owned GTMB saved center QA", null);
                } catch (Exception failure) {
                    try {
                        closeSavedCenter();
                    } catch (Exception restoring) {
                        failure.addSuppressed(restoring);
                    }
                    throw failure;
                }
                return;
            }
            Class<?> settings = Class.forName("net.minecraft.world.WorldSettings");
            Class<?> gameType = Class.forName("net.minecraft.world.WorldSettings$GameType");
            Class<?> worldType = Class.forName("net.minecraft.world.WorldType");
            Object config = settings.getConstructor(long.class, gameType, boolean.class, boolean.class, worldType)
                .newInstance(61312138L, Enum.valueOf((Class) gameType, "SURVIVAL"), false, false,
                    field(worldType, "FLAT|field_77138_c"));
            host.launchedIntegrated = true;
            call(mc, "launchIntegratedServer|func_71371_a", host.world, "Owned GTMB three-action QA",
                firstFrameRecovery ? null : config);
            return;
        }
        if (savedCenter != null) {
            if (!Boolean.TRUE.equals(call(savedCenter, "tickClient"))) return;
            Throwable failure = closeSavedCenter();
            if (failure == null) host.check("center.saved-six-sector-first-open", true,
                "The first integrated structure screen opened before native proof and showed the same proved site");
            host.finish(failure);
            return;
        }
        if (!begun) {
            Object world = field(mc, "theWorld|field_71441_e"), player = field(mc, "thePlayer|field_71439_g");
            if (world == null || player == null || host.integratedServer == null
                || field(mc, "currentScreen|field_71462_r") != null || ++readyTicks < 20) return;
            host.check("ebf.real-integrated-login", call(mc, "getIntegratedServer|func_71401_C") == host.integratedServer
                && call(mc, "getNetHandler|func_147114_u") != null, "Exact owned integrated server and real play connection");
            host.ownedSave(call(host.integratedServer, "worldServerForDimension|func_71218_a", 0));
            if (firstFrameRecovery) {
                FMLCommonHandler.instance().bus().register(this);
                recoveryRegistered = true;
                begun = true;
                return;
            }
            host.check("ebf.survival-actor", !Boolean.TRUE.equals(field(field(player, "capabilities|field_71075_bZ"),
                "isCreativeMode|field_75098_d")), "No creative actor or permission bypass");
            GtmbEbfActionsProbe.begin(mc, host.run, host.out);
            begun = true;
        }
        if (firstFrameRecovery) {
            if (!recoveryDone) return;
            cleanup();
            if (recoveryFailure == null) {
                JsonObject report = host.gson.toJsonTree(recoveryReport).getAsJsonObject();
                host.result.add("nativeProfile", report);
                host.check("center.first-frame-recovery", report.get("centerFirstFrameRecoveryPassed").getAsBoolean()
                    && report.get("fixtureRestored").getAsBoolean() && report.get("actorRestored").getAsBoolean()
                    && report.get("restored").getAsBoolean() && !report.get("cleanupPending").getAsBoolean()
                    && report.get("recoveryClear").getAsBoolean(), "Reopened exact owned actor and fixtures restored by server END tick");
            }
            host.finish(recoveryFailure);
            return;
        }
        GtmbEbfActionsProbe.tick();
        if (!GtmbEbfActionsProbe.done()) return;
        JsonObject report = GtmbEbfActionsProbe.report();
        host.result.add("nativeProfile", report);
        Throwable failure = GtmbEbfActionsProbe.failure();
        GtmbEbfActionsProbe.cleanup();
        if (failure == null) {
            if ("center-construction-timing".equals(host.profile)
                && Boolean.getBoolean("gtmb.testlab.firstFrameAB")) {
                host.check("center.first-frame-ab", report.has("firstFrameABPassed")
                    && report.get("firstFrameABPassed").getAsBoolean()
                    && report.get("passed").getAsBoolean(),
                    "Native five-sector preview, first actionable material frame and paired A/B evidence");
            } else if ("center-construction-timing".equals(host.profile)) {
                host.check("center.four-construction-phases", report.has("centerConstructionTimingPassed")
                    && report.get("centerConstructionTimingPassed").getAsBoolean()
                    && report.get("passed").getAsBoolean(),
                    "Physical structure and saved blueprint writes, preview frames and applicable client confirmation contract");
            } else if (("ebf-actions".equals(host.profile) || "preview-performance".equals(host.profile))
                && Boolean.getBoolean("gtmb.testlab.survivalPreflight")) {
                host.check("ebf.survival-preflight", report.has("survivalPreflightPassed")
                    && report.get("survivalPreflightPassed").getAsBoolean()
                    && report.get("passed").getAsBoolean(),
                    "Real non-OP funding upper bound, exact success and pre-write refusal");
            } else {
                host.check("ebf.three-native-actions", report.has("ebfActionsSlicePassed")
                    && report.get("ebfActionsSlicePassed").getAsBoolean() && report.get("passed").getAsBoolean(),
                    report.toString());
            }
            host.check("ebf.business-restored", report.get("restored").getAsBoolean()
                && !report.get("cleanupPending").getAsBoolean() && report.get("recoveryClear").getAsBoolean(),
                "Actor restored; no pending native journal, delivery or recovery before world unload");
            if ("preview-performance".equals(host.profile)) {
                host.check("preview.natural-measurements", report.has("previewMeasurementPassed")
                    && report.get("previewMeasurementPassed").getAsBoolean(),
                    "Three warm center reopens, native/compact/expanded 40k and camera residency observations completed");
                if (!Boolean.getBoolean("gtmb.testlab.dedupTiming"))
                    host.check("blueprint.retained-nbt-paid-build", report.has("retainedBlueprintPassed")
                        && report.get("retainedBlueprintPassed").getAsBoolean(),
                        "Saved retained-NBT blueprint completed real finite payment, veto/refund retry and actor restoration");
            }
        }
        host.finish(failure);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void recoverOnServer(TickEvent.ServerTickEvent event) {
        if (!firstFrameRecovery || event.phase != TickEvent.Phase.END || recoveryDone) return;
        try {
            Object server = host.integratedServer;
            if (server == null || Thread.currentThread() != host.integratedThread
                || FMLCommonHandler.instance().getMinecraftServerInstance() != server)
                throw new IllegalStateException("First-frame recovery requires the exact integrated server thread");
            Object world = call(server, "worldServerForDimension|func_71218_a", 0);
            Path save = host.ownedSave(world);
            List<?> players = (List<?>) field(call(server, "getConfigurationManager|func_71203_ab"),
                "playerEntityList|field_72404_b");
            if (players.size() != 1) throw new IllegalStateException("First-frame recovery requires the sole real actor");
            Object actor = players.get(0);
            UUID expected = UUID.fromString(System.getProperty("miaotest.host.actorUuid"));
            OwnedClientScope.actor(Paths.get(System.getProperty("miaotest.host.worldPath")), save, host.run, expected,
                (UUID) call(actor, "getUniqueID|func_110124_au"), players.size());
            Class<?> recovery = Class.forName("com.miaokatze.gtmb.hologram.HologramCenterFirstFrameRecovery");
            String checkpoint = System.getProperty("gtmb.testlab.firstFrameRecoveryCheckpoint");
            String checkpointSha = System.getProperty("gtmb.testlab.firstFrameRecoveryCheckpointSha256");
            String center = System.getProperty("gtmb.testlab.centerRecoveryCheckpoint");
            if (center == null) recoveryReport = recovery.getMethod("restore", Object.class, Object.class,
                String.class, String.class, String.class, String.class, String.class)
                .invoke(null, world, actor, host.run, expected.toString(), save.toString(), checkpoint, checkpointSha);
            else recoveryReport = recovery.getMethod("restore", Object.class, Object.class, String.class,
                String.class, String.class, String.class, String.class, String.class, String.class)
                .invoke(null, world, actor, host.run, expected.toString(), save.toString(), checkpoint, checkpointSha,
                    center, System.getProperty("gtmb.testlab.centerRecoveryCheckpointSha256"));
            if (!(recoveryReport instanceof Map)) throw new IllegalStateException("Missing native recovery receipt");
        } catch (InvocationTargetException failure) {
            recoveryFailure = failure.getCause();
        } catch (Throwable failure) {
            recoveryFailure = failure;
        } finally {
            recoveryDone = true;
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void restoreSavedCenterOnStop(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || savedCenter == null
            || !Files.isRegularFile(host.out.resolve("stop.json"))) return;
        try {
            closeSavedCenter();
        } catch (Exception failure) {
            host.finish(failure);
        }
    }

    private Throwable closeSavedCenter() throws Exception {
        Object fixture = savedCenter;
        savedCenter = null;
        FMLCommonHandler.instance().bus().unregister(this);
        try {
            call(fixture, "close");
        } finally {
            host.result.add("nativeProfile", (JsonObject) call(fixture, "report"));
        }
        return (Throwable) call(fixture, "failure");
    }

    public void cleanup() throws Exception {
        if (firstFrameRecovery) {
            if (recoveryRegistered) {
                FMLCommonHandler.instance().bus().unregister(this);
                recoveryRegistered = false;
            }
        } else if (begun && GtmbEbfActionsProbe.done()) GtmbEbfActionsProbe.cleanup();
    }
}
