package miaotest.host;

import static miaotest.host.ClientAccess.call;
import static miaotest.host.ClientAccess.field;

import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.miaokatze.gtmb.client.hologram.GtmbEbfActionsProbe;

import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

/** Bounded real GUI/native construction scene inside the host's existing owned integrated lifecycle. */
public final class GtmbEbfActionsController {
    private final HostClientQa host;
    private final boolean firstFrameRecovery;
    private final boolean ebfPreviewRecovery;
    private final boolean ebfDisconnectRecovery;
    private boolean begun;
    private boolean demolitionReopened;
    private boolean recoveryRegistered;
    private volatile boolean recoveryDone;
    private Object recoveryReport;
    private Throwable recoveryFailure;
    private int readyTicks;

    public GtmbEbfActionsController(HostClientQa host) {
        this.host = host;
        if (!"gtmb".equals(host.module) || !("ebf-actions".equals(host.profile) || GtmbEbfActionsProbe.ebfSlice(host.profile)
            || "preview-performance".equals(host.profile) || "center-construction-timing".equals(host.profile)
            || GtmbEbfActionsProbe.NATIVE_STRUCTURE_PROFILE.equals(host.profile)))
            throw new IllegalArgumentException("Explicit GTMB integrated profile required");
        firstFrameRecovery = Boolean.getBoolean("gtmb.testlab.firstFrameRecovery");
        ebfPreviewRecovery = Boolean.getBoolean("gtmb.testlab.ebfPreviewRecovery");
        ebfDisconnectRecovery = Boolean.getBoolean("gtmb.testlab.ebfDisconnectRecovery");
        if (ebfPreviewRecovery && (!firstFrameRecovery || !GtmbEbfActionsProbe.EBF_DEMOLITION_PREVIEW_PROFILE.equals(host.profile)))
            throw new IllegalArgumentException("Explicit GTMB unformed EBF preview recovery required");
        if (ebfDisconnectRecovery && (!firstFrameRecovery
            || !GtmbEbfActionsProbe.EBF_DEMOLITION_DISCONNECT_PROFILE.equals(host.profile)
            || System.getProperty("gtmb.testlab.ebfDisconnectRecoveryWitness") == null
            || !System.getProperty("gtmb.testlab.ebfDisconnectRecoveryWitnessSha256", "").matches("[0-9a-f]{64}")))
            throw new IllegalArgumentException("Explicit GTMB EBF disconnect recovery requires the original reconnect witness");
        if (firstFrameRecovery && (!(ebfPreviewRecovery || ebfDisconnectRecovery || "center-construction-timing".equals(host.profile))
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
                String check = "center.first-frame-recovery";
                String proof = "centerFirstFrameRecoveryPassed";
                if (ebfPreviewRecovery) {
                    check = "ebf.unformed-preview-recovery";
                    proof = "ebfDemolitionPreviewRecoveryPassed";
                } else if (ebfDisconnectRecovery) {
                    check = "ebf.disconnect-recovery";
                    proof = "ebfDemolitionDisconnectRecoveryPassed";
                }
                host.check(check, report.get(proof).getAsBoolean()
                    && report.get("fixtureRestored").getAsBoolean() && report.get("actorRestored").getAsBoolean()
                    && report.get("restored").getAsBoolean() && !report.get("cleanupPending").getAsBoolean()
                    && report.get("recoveryClear").getAsBoolean(), "Reopened exact owned actor and fixtures restored by server END tick");
            }
            host.finish(recoveryFailure);
            return;
        }
        if (!demolitionReopened && GtmbEbfActionsProbe.shouldReopenDemolitionWorld()) {
            demolitionReopened = reopenOwnedDemolitionWorld(mc);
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
            } else if (GtmbEbfActionsProbe.NATIVE_STRUCTURE_PROFILE.equals(host.profile)) {
                host.check(host.profile, report.has("nativeStructureActionsPassed")
                    && report.get("nativeStructureActionsPassed").getAsBoolean() && report.get("passed").getAsBoolean(),
                    "Real controller opens, rendered action row, casing replacement and demolition settlement on both machines");
            } else if (GtmbEbfActionsProbe.EBF_COLD_PROFILE.equals(host.profile)) {
                host.check(host.profile, report.has("ebfFormedColdTimingPassed")
                    && report.get("ebfFormedColdTimingPassed").getAsBoolean() && report.get("passed").getAsBoolean(),
                    "First workbench in a fresh JVM, opened by right-click on a naturally formed EBF");
            } else if (GtmbEbfActionsProbe.EBF_REOPEN_PROFILE.equals(host.profile)) {
                host.check(host.profile, report.has("ebfFormedReopenTimingPassed")
                    && report.get("ebfFormedReopenTimingPassed").getAsBoolean()
                    && report.get("passed").getAsBoolean(),
                    "Native world right-click and complete material draw on the same naturally formed EBF");
            } else if (GtmbEbfActionsProbe.EBF_SHARED_PROFILE.equals(host.profile)) {
                host.check(host.profile, report.has("ebfSharedCoilRefusalPassed")
                    && report.get("ebfSharedCoilRefusalPassed").getAsBoolean()
                    && report.get("passed").getAsBoolean(),
                    "Two formed idle EBFs share coils; native PREPARE refuses with both machines and resources intact");
            } else if (GtmbEbfActionsProbe.EBF_DEMOLITION_PREVIEW_PROFILE.equals(host.profile)) {
                host.check(host.profile, report.has("ebfDemolitionPreviewPassed")
                    && report.get("ebfDemolitionPreviewPassed").getAsBoolean()
                    && report.get("passed").getAsBoolean(),
                    "Native formed EBF demolition previews for both facings, no world writes and expired confirmation refused");
            } else if (GtmbEbfActionsProbe.EBF_DEMOLITION_EXECUTION_PROFILE.equals(host.profile)) {
                host.check(host.profile, report.has("ebfDemolitionExecutionPassed")
                    && report.get("ebfDemolitionExecutionPassed").getAsBoolean()
                    && report.get("passed").getAsBoolean(),
                    "Real formed EBF demolition, protected/changed members, cancellation and native drop settlement");
            } else if (GtmbEbfActionsProbe.EBF_DEMOLITION_DISCONNECT_PROFILE.equals(host.profile)) {
                host.check(host.profile, demolitionReopened && report.has("ebfDemolitionDisconnectPassed")
                    && report.get("ebfDemolitionDisconnectPassed").getAsBoolean() && report.get("passed").getAsBoolean(),
                    "Ordinary logout after seven real removals, same actor with a new connection, no replay or delivery");
            } else if (GtmbEbfActionsProbe.coilProfile(host.profile)) {
                boolean baseline = "ebf-coil-replace-baseline".equals(host.profile);
                String proof = baseline ? "ebfCoilBaselineRefusalPassed" : "ebfCoilReplacementPassed";
                host.check(host.profile, report.has(proof) && report.get(proof).getAsBoolean()
                    && report.get("passed").getAsBoolean(), baseline
                        ? "Formed native coil edit and native shortcut refusal with zero business writes"
                        : "15 coils refused without writes; 16 replaced exactly with recovery, preservation and native formation");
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

    private boolean reopenOwnedDemolitionWorld(Object mc) throws Exception {
        if (field(mc, "theWorld|field_71441_e") != null && GtmbEbfActionsProbe.observedDemolitionLogout()) {
            call(mc, "loadWorld|func_71403_a", (Object) null);
        }
        if (field(mc, "theWorld|field_71441_e") != null || field(mc, "thePlayer|field_71439_g") != null
            || call(mc, "getIntegratedServer|func_71401_C") != null || !host.integratedStopped
            || host.integratedThread == null || host.integratedThread.isAlive()) return false;
        JsonObject environment = new JsonParser().parse(new String(
            Files.readAllBytes(host.out.resolve("environment.json")), StandardCharsets.UTF_8)).getAsJsonObject();
        Path requested = Paths.get(System.getProperty("miaotest.host.worldPath"));
        Path save = OwnedClientScope.save(requested, requested, host.run);
        host.check("ebf.disconnect-original-server-stopped", host.run.equals(environment.get("runId").getAsString())
            && save.equals(Paths.get(environment.get("ownedSave").getAsString()).toRealPath())
            && environment.get("serverStopped").getAsBoolean() && !environment.get("registered").getAsBoolean(),
            "Exact old integrated server thread stopped and Core environment unregistered before relaunch");
        call(mc, "launchIntegratedServer|func_71371_a", host.world, "Owned GTMB EBF disconnect QA", (Object) null);
        return true;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void recoverOnServer(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || recoveryDone) return;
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
            if (ebfDisconnectRecovery) recoveryReport = recovery.getMethod("restoreInterruptedEbf", Object.class,
                Object.class, String.class, String.class, String.class, String.class, String.class, String.class,
                String.class).invoke(null, world, actor, host.run, expected.toString(), save.toString(), checkpoint,
                    checkpointSha, System.getProperty("gtmb.testlab.ebfDisconnectRecoveryWitness"),
                    System.getProperty("gtmb.testlab.ebfDisconnectRecoveryWitnessSha256"));
            else if (center == null) recoveryReport = recovery.getMethod(ebfPreviewRecovery ? "restoreUnformedEbfPreview" : "restore", Object.class, Object.class,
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

    public void cleanup() throws Exception {
        if (firstFrameRecovery) {
            if (recoveryRegistered) {
                FMLCommonHandler.instance().bus().unregister(this);
                recoveryRegistered = false;
            }
        } else if (begun && GtmbEbfActionsProbe.done()) GtmbEbfActionsProbe.cleanup();
    }
}
