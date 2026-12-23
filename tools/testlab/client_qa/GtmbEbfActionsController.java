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
    private boolean respawnRequested;

    private boolean settledRecovery() {
        String value = System.getProperty("gtmb.testlab.centerRecoveryCheckpoint");
        return firstFrameRecovery && value != null
            && "settled-preview-actor.json".equals(Paths.get(value).getFileName().toString());
    }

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
            if (settledRecovery() && world != null && player != null && host.integratedServer != null
                && Class.forName("net.minecraft.client.gui.GuiGameOver").isInstance(field(mc, "currentScreen|field_71462_r"))) {
                if (!respawnRequested) {
                    host.ownedSave(call(host.integratedServer, "worldServerForDimension|func_71218_a", 0));
                    if (!UUID.fromString(System.getProperty("miaotest.host.actorUuid")).equals(
                            call(player, "getUniqueID|func_110124_au"))) throw new IllegalStateException("Wrong respawn actor");
                    call(player, "respawnPlayer|func_71004_bE");
                    respawnRequested = true;
                } else if (((Number) call(player, "getHealth|func_110143_aJ")).floatValue() > 0)
                    call(mc, "displayGuiScreen|func_147108_a", (Object) null);
                return;
            }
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
                if (settledRecovery()) {
                    check = "preview.settled-actor-recovery";
                    proof = "settledPreviewRecoveryPassed";
                } else if (ebfPreviewRecovery) {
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
            } else if ("gtnl-steam-extruder".equals(host.profile)) {
                host.check(host.profile, report.has("gtnlBuildPassed") && report.get("gtnlBuildPassed").getAsBoolean()
                    && report.get("passed").getAsBoolean(), "Existing controller, 155 paid blocks including 36 reinforced glass");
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
            if (settledRecovery()) recoveryReport = restoreSettled(world, actor, expected, save, recovery,
                checkpoint, checkpointSha, center, System.getProperty("gtmb.testlab.centerRecoveryCheckpointSha256"));
            else if (ebfDisconnectRecovery) recoveryReport = recovery.getMethod("restoreInterruptedEbf", Object.class,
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

    private static void require(boolean valid, String reason) {
        if (!valid) throw new IllegalStateException(reason);
    }

    private static byte[] verified(Path path, String digest) throws Exception {
        require(Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)
            && path.toAbsolutePath().equals(path.toRealPath()) && Files.size(path) <= 1048576L, "Recovery input scope");
        byte[] input = Files.readAllBytes(path);
        byte[] hash = java.security.MessageDigest.getInstance("SHA-256").digest(input);
        require(String.format("%064x", new java.math.BigInteger(1, hash)).equals(digest), "Recovery input changed");
        return input;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> restoreSettled(Object world, Object actor, UUID expected, Path save, Class<?> recovery,
        String checkpoint, String checkpointSha, String proof, String proofSha) throws Exception {
        Path data = Paths.get(proof), source = Paths.get(checkpoint);
        require(source.getFileName().toString().equals("four-machine-actor-recovery.snbt")
            && source.getParent().equals(data.getParent()) && source.getParent().getFileName().toString().equals(host.run)
            && save.getFileName().toString().equals("MiaoHost-" + host.run), "Recovery path mismatch");
        JsonObject receipt = new JsonParser().parse(new String(verified(data, proofSha), StandardCharsets.UTF_8))
            .getAsJsonObject();
        require(receipt.get("actor").getAsString().equals(expected.toString())
            && receipt.get("world").getAsString().equals(save.toString())
            && receipt.get("runId").getAsString().equals(host.run)
            && receipt.get("checkpointSHA256").getAsString().equals(checkpointSha)
            && receipt.get("originalSlots").getAsInt() == 2, "Unverified actor, world or checkpoint");
        String tomb = receipt.get("tomb").getAsString();
        require(tomb.matches("inventory-MiaoHostQA-[0-9_.-]+-grave-0[.]dat"), "Unexpected grave receipt");
        verified(save.resolve("data").resolve(tomb), receipt.get("tombSHA256").getAsString());
        String snbt = new String(verified(source, checkpointSha), StandardCharsets.UTF_8);
        Object initial = call(Class.forName("net.minecraft.nbt.JsonToNBT"), "func_150315_a", snbt);
        require(expected.toString().equals(call(initial, "getString|func_74779_i", "actor"))
            && save.toString().equals(call(initial, "getString|func_74779_i", "ownedSave")), "Checkpoint owner");
        Object original = call(initial, "getTagList|func_150295_c", "inventory", 10);
        require((Integer) call(original, "tagCount|func_74745_c") == 2, "Unexpected pre-run slots");
        Object fixture = Class.forName("com.miaokatze.gtmb.hologram.HologramFourMachineWorldFixture");
        Object clear = call(fixture, "recoveryState", world, actor);
        require(Boolean.TRUE.equals(call(clear, "getBoolean|func_74767_n", "clear"))
            && Boolean.TRUE.equals(call(actor, "isEntityAlive|func_70089_S"))
            && !Boolean.TRUE.equals(field(field(actor, "capabilities|field_71075_bZ"), "isCreativeMode|field_75098_d"))
            && !Boolean.TRUE.equals(call(actor, "canCommandSenderUseCommand|func_70003_b", 2, "miaotest")),
            "Expected a settled survival actor without pending work");
        com.google.gson.JsonArray pos = receipt.getAsJsonArray("grave");
        int x = pos.get(0).getAsInt(), y = pos.get(1).getAsInt(), z = pos.get(2).getAsInt();
        Object tile = call(world, "getTileEntity|func_147438_o", x, y, z);
        require(Class.forName("openblocks.common.tileentity.TileEntityGrave").isInstance(tile)
            && Boolean.TRUE.equals(call(tile, "isOwner", actor))
            && "MiaoHostQA".equals(call(tile, "getUsername")), "Foreign or missing fixture grave");
        Object inventory = field(actor, "inventory|field_71071_by"), slots = call(tile, "getInventory");
        int length = (Integer) call(inventory, "getSizeInventory|func_70302_i_");
        for (int i = 0; i < length; i++)
            require(call(inventory, "getStackInSlot|func_70301_a", i) == null, "Unexpected post-respawn inventory");
        Object registry = field(Class.forName("net.minecraft.item.Item"), "itemRegistry|field_150901_e");
        Class<?> stack = Class.forName("net.minecraft.item.ItemStack");
        com.google.gson.JsonArray items = receipt.getAsJsonArray("items");
        require((Integer) call(slots, "getSizeInventory|func_70302_i_") == 21 && items.size() == 21,
            "Grave layout changed");
        Object[] owned = new Object[2];
        for (int i = 0; i < items.size(); i++) {
            com.google.gson.JsonArray row = items.get(i).getAsJsonArray();
            Object found = call(slots, "getStackInSlot|func_70301_a", i);
            require(found != null && row.get(0).getAsString().equals(
                call(registry, "getNameForObject|func_148750_c", call(found, "getItem|func_77973_b")))
                && row.get(1).getAsInt() == (Integer) call(found, "getItemDamage|func_77960_j")
                && row.get(2).getAsInt() == (Integer) field(found, "stackSize|field_77994_a"), "Grave slot " + i);
            if (i < 2) {
                Object entry = call(original, "getCompoundTagAt|func_150305_b", i);
                require(((Number) call(entry, "getByte|func_74771_c", "Slot")).intValue() == i
                    && Boolean.TRUE.equals(call(stack, "areItemStacksEqual|func_77989_b",
                        call(stack, "loadItemStackFromNBT|func_77949_a", entry), found)), "Original asset mismatch");
                owned[i] = found;
            }
        }
        // Move only the two exact original stacks. Settled fixture stock stays in the owned, disposable world.
        for (int i = 0; i < 2; i++) {
            Object before = call(slots, "getStackInSlot|func_70301_a", i);
            require(before == owned[i], "Grave slot identity changed");
            Object returned = call(slots, "decrStackSize|func_70298_a", i, 1);
            require(returned != null && call(slots, "getStackInSlot|func_70301_a", i) == null, "Asset not withdrawn");
            call(inventory, "setInventorySlotContents|func_70299_a", i, returned);
        }
        call(tile, "markDirty|func_70296_d");
        Map<String, Object> result = (Map<String, Object>) call(recovery, "restore", world, actor, host.run,
            expected.toString(), save.toString(), checkpoint, checkpointSha);
        require(Boolean.TRUE.equals(result.get("actorRestored")) && Boolean.TRUE.equals(result.get("recoveryClear"))
            && Boolean.TRUE.equals(result.get("fixtureRestored")), "Native postcondition failed");
        result.remove("centerFirstFrameRecoveryPassed");
        result.put("settledPreviewRecoveryPassed", true);
        result.put("centerCheckpointSha256", proofSha);
        result.put("originalStacksReturned", 2);
        result.put("graveSlotsBefore", items.size());
        return result;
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
