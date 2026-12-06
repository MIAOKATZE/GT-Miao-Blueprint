// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.read;
import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.require;
import static com.miaokatze.gtmb.hologram.HologramDedicatedConstructionProbe.write;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import net.minecraft.entity.player.EntityPlayerMP;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;
import net.minecraft.world.WorldServer;

import com.github.bsideup.jabel.Desugar;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.gtnewhorizon.gtnhlib.util.CoordinatePacker;
import com.gtnewhorizon.structurelib.alignment.enumerable.ExtendedFacing;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Key;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Phase;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Reply;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.ServerObservation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Stage;

import gregtech.api.metatileentity.BaseMetaTileEntity;
import gregtech.api.metatileentity.implementations.MTEEnhancedMultiBlockBase;
import it.unimi.dsi.fastutil.longs.LongArrayList;

/** Owns all continuation arms after the real paid center fixture. */
public final class HologramDedicatedTopologyScenario implements AutoCloseable {

    private static final String ROUNDTRIP = "shape-center-roundtrip", MAIN = "shape-center-main", TOWER = "shape-tower";
    private static final String DIFF = "nativeReplacementDiff", TARGET_REVISION = "nativeTargetRevision";
    private static final String COMPLETE = "complete", SHORT = "insufficient-stock", BLOCKED = "blocked-add";
    private static final String CANCEL = "cancel-after-harvest";
    private static final String[] DIFF_KEYS = { "sourceCells", "targetCells", "added", "removed", "changed" };
    private static final int FACING = ExtendedFacing.NORTH_NORMAL_NONE.ordinal(), AE_SOURCES = 4;
    private static final long ARM_TIMEOUT = 420_000_000_000L;
    private static HologramDedicatedTopologyScenario current;

    @Desugar
    private record Formation(long revision, JsonObject geometry, long sampledNanos) {

        JsonObject report() {
            var evidence = new JsonObject();
            evidence.addProperty("formationRevision", revision);
            evidence.addProperty("sampledNanos", sampledNanos);
            evidence.add("geometry", geometry);
            return evidence;
        }
    }

    @Desugar
    private record SourceReply(Key key, long targetRevision, long packetFormationRevision, Formation formation) {

        JsonObject report() {
            var evidence = formation.report();
            evidence.addProperty(
                "request",
                key.request()
                    .toString());
            evidence.addProperty("sequence", key.sequence());
            evidence.addProperty("targetRevision", targetRevision);
            evidence.addProperty("packetFormationRevision", packetFormationRevision);
            return evidence;
        }
    }

    private final WorldServer world;
    private final EntityPlayerMP actor;
    private final HologramFourMachineWorldFixture fixture;
    private final Path output;
    private final String run, action;
    private final int[] anchor;
    private final int armCount, destination;
    private final String channel;
    private final JsonArray completed = new JsonArray();
    private final LongArrayList serverTicks = new LongArrayList();
    private final Map<UUID, SourceReply> observed = new LinkedHashMap<>(), prepared = new LinkedHashMap<>();
    private final HologramDedicatedCenterTopologyFixture center;
    private HologramDedicatedDistillationFixture tower;
    private HologramDedicatedTopologyAudit audit;
    private JsonObject earlyTowerCap;
    private Thread earlyCapThread;
    private int earlyCapWrites;
    private JsonObject ready, execution;
    private int arm = 1;
    private long startedAt = System.nanoTime(), readyNanos, terminalNanos;
    private String expectedCase, issue = "";
    private UUID confirmed, confirmedPrepare;
    private Formation fixtureFormation, firstReformed, reformedAfterWrite;
    private long firstFormationSample, lastFormationSample, longestFormationInterval, matchedWrite;
    private int formationSamples;
    private SourceReply confirmedSource, admittedSource;
    private Reply terminal;

    public static boolean selected(String action) {
        return ROUNDTRIP.equals(action) || MAIN.equals(action) || TOWER.equals(action);
    }

    HologramDedicatedTopologyScenario(WorldServer world, EntityPlayerMP actor, HologramFourMachineWorldFixture fixture,
        HologramDedicatedPaidTarget paid, Path output, String run, String action) throws Exception {
        require(current == null && selected(action), "Expected one registered dedicated native topology scenario");
        this.world = world;
        this.actor = actor;
        this.fixture = fixture;
        this.output = output;
        this.run = run;
        this.action = action;
        anchor = fixture.anchor();
        armCount = TOWER.equals(action) ? 4 : ROUNDTRIP.equals(action) ? 2 : 1;
        destination = TOWER.equals(action) ? 0 : 1;
        channel = TOWER.equals(action) ? "height" : HologramDedicatedPreviewSpec.SECTOR_CHANNEL;
        if (TOWER.equals(action)) {
            center = null;
            paid.clear();
            tower = newTower();
        } else {
            center = new HologramDedicatedCenterTopologyFixture(world, paid, anchor, targetMain(), targetChannel());
        }
        current = this;
    }

    private HologramDedicatedDistillationFixture newTower() throws Exception {
        int slot = fixture.toolSlot();
        var next = new HologramDedicatedDistillationFixture(world, actor, fixture);
        try {
            if (HologramDedicatedAssemblyProbe.expected()) {
                fixture.standAt(anchor[0] - 4, anchor[1] + 5, anchor[2] - 8);
                actor.playerNetServerHandler.setPlayerLocation(actor.posX, actor.posY, actor.posZ, -23, 24);
            }
            var settings = new HologramMaterials.Settings();
            settings.main = false;
            settings.containers = false;
            settings.me = true;
            var tool = actor.inventory.getStackInSlot(slot);
            HologramMaterials.write(tool, settings);
            HologramService.initializeHeldProjectorIdentity(actor, world, slot, tool);
            actor.inventoryContainer.detectAndSendChanges();
            return next;
        } catch (RuntimeException | LinkageError failure) {
            try {
                next.close();
            } catch (RuntimeException | LinkageError restoring) {
                failure.addSuppressed(restoring);
            }
            throw failure;
        }
    }

    private BaseMetaTileEntity controller() {
        return tower == null ? center.controller() : tower.controller();
    }

    private int sourceMain() {
        return tower == null ? 6 : 1;
    }

    private int targetMain() {
        return MAIN.equals(action) ? 5 : sourceMain();
    }

    private int sourceChannel() {
        return tower != null ? 4 : arm == 1 ? 6 : 5;
    }

    private int targetChannel() {
        return TOWER.equals(action) ? 3 : ROUNDTRIP.equals(action) && arm == 1 ? 5 : 6;
    }

    private Formation nativeFormation(int main, int setting, boolean edited) throws Exception {
        if (tower != null && !(edited ? tower.formedAfterEdit() : tower.formedBeforeEdit())) return null;
        var base = controller();
        var machine = (MTEEnhancedMultiBlockBase<?>) base.getMetaTileEntity();
        if (world.getTileEntity(anchor[0], anchor[1], anchor[2]) != base || !machine.mMachine) return null;
        // The native layout yields the already checked pieces. It does not recheck or walk their block members.
        HologramFormedStructure.Layout layout;
        try {
            layout = HologramFormedStructure.layout(machine);
        } catch (IOException pending) {
            return null;
        }
        if (layout.facing()
            .ordinal() != FACING) return null;
        var settings = new NBTTagCompound();
        var proof = layout.proof();
        long revision;
        if (tower == null) {
            if (proof == null || !proof.configurationExact()
                || proof.main() != main
                || proof.channels()
                    .getInteger(channel) != setting)
                return null;
            revision = proof.revision();
            settings.setBoolean(HologramStockNativeWire.CACHED_FORMATION_PARAMETERS, true);
            settings.setInteger("main", proof.main());
            settings.setTag("channels", proof.channels());
        } else {
            if (proof != null || !(machine instanceof HologramFormedStructure.Tracked tracked)) return null;
            var tracker = tracked.gtmbFormationTracker();
            revision = tracker.revision(layout.facing());
            if (tracker.pieces(layout.facing()) != layout.pieces()) return null;
        }
        if (revision <= 0) return null;
        long sampledNanos = System.nanoTime();
        HologramFormedStructure.registeredHatches(machine, base, settings);
        var geometry = publicGeometry(settings);
        geometry.addProperty(
            "facing",
            layout.facing()
                .ordinal());
        var ordered = new java.util.ArrayList<>(layout.pieces());
        ordered.sort(
            Comparator.comparing(HologramFormedStructure.Piece::name)
                .thenComparingInt(HologramFormedStructure.Piece::a)
                .thenComparingInt(HologramFormedStructure.Piece::b)
                .thenComparingInt(HologramFormedStructure.Piece::c));
        var pieces = new JsonArray();
        for (var piece : ordered) {
            var row = new JsonObject();
            row.addProperty("name", piece.name());
            row.add("offset", new Gson().toJsonTree(new int[] { piece.a(), piece.b(), piece.c() }));
            pieces.add(row);
        }
        geometry.add("pieces", pieces);
        return new Formation(revision, geometry, sampledNanos);
    }

    private static JsonObject publicGeometry(NBTTagCompound settings) {
        var geometry = new JsonObject();
        boolean exact = settings.getBoolean(HologramStockNativeWire.CACHED_FORMATION_PARAMETERS);
        geometry.addProperty("exactParameters", exact);
        if (settings.hasKey("main", 3)) geometry.addProperty("main", settings.getInteger("main"));
        var channels = new JsonObject();
        var signals = settings.getCompoundTag("channels");
        for (Object key : signals.func_150296_c()) {
            require(signals.hasKey((String) key, 3), "The native source channel is not an integer");
            channels.addProperty((String) key, signals.getInteger((String) key));
        }
        geometry.add("channels", channels);
        var packed = settings.getIntArray(HologramStockNativeWire.FORMED_HATCHES);
        var hatches = new TreeMap<Long, int[]>();
        require(
            packed.length % 5 == 0 && !settings.getBoolean("formedHatchesIncomplete"),
            "Native source witness has incomplete hatch identities");
        for (int i = 0; i < packed.length; i += 5) {
            var row = java.util.Arrays.copyOfRange(packed, i, i + 5);
            require(
                hatches.put(CoordinatePacker.pack(row[0], row[1], row[2]), row) == null,
                "Native source witness repeated a registered hatch position");
        }
        geometry.add("registeredHatches", new Gson().toJsonTree(hatches.values()));
        return geometry;
    }

    private Formation currentSource() throws Exception {
        var formation = nativeFormation(sourceMain(), sourceChannel(), false);
        require(
            formation != null && fixtureFormation.geometry()
                .equals(formation.geometry()),
            "A player request no longer refers to the independently witnessed source layout or hatches");
        if (center != null) center.verifyRetained();
        else tower.verifyRetainedEquipment();
        return formation;
    }

    private void publishReady(Formation formation) throws Exception {
        expectedCase = tower == null ? COMPLETE : switch (arm) {
            case 2 -> SHORT;
            case 3 -> BLOCKED;
            case 4 -> CANCEL;
            default -> COMPLETE;
        };
        if (tower != null) {
            tower.verifyRetainedEquipment();
            audit = tower.prepareSurvivalEdit(!SHORT.equals(expectedCase), CANCEL.equals(expectedCase));
        } else {
            center.verifyRetained();
            audit = new HologramDedicatedTopologyAudit(
                world,
                actor,
                fixture,
                center.origin(),
                center.source(arm),
                center.target(arm),
                destination,
                true,
                false);
        }
        fixtureFormation = formation;
        var report = audit.difference();
        report.addProperty("runId", run);
        report.addProperty("action", action);
        report.addProperty("arm", arm);
        report.addProperty("armCount", armCount);
        report.addProperty("case", expectedCase);
        report.addProperty(
            "actor",
            actor.getUniqueID()
                .toString());
        report.add("anchor", new Gson().toJsonTree(anchor));
        report.addProperty("metaId", controller().getMetaTileID());
        report.addProperty("slot", fixture.toolSlot());
        report.addProperty("facing", FACING);
        report.addProperty("sources", AE_SOURCES);
        report.addProperty("sourceMain", sourceMain());
        report.addProperty("targetMain", targetMain());
        report.add("sourceChannels", tower == null ? channels(sourceChannel()) : new JsonObject());
        if (tower != null) report.addProperty("sourceHeight", tower.sourceHeight());
        report.add("targetChannels", channels(targetChannel()));
        report.addProperty("destination", destination);
        report.addProperty("fixtureReadyFormationRevision", formation.revision());
        readyNanos = System.nanoTime();
        write(output.resolve("server-" + arm + ".json"), report);
        ready = report;
    }

    private JsonObject channels(int setting) {
        var result = new JsonObject();
        result.addProperty(channel, setting);
        return result;
    }

    public static void beforeBegin(Object raw, Object frozen) {
        var scenario = current;
        if (scenario == null || raw == null) return;
        var submission = (HologramStockNativeEntry.Submission) raw;
        if (submission.endpoint.player != scenario.actor || submission.intent.projection()
            .operation() != Operation.REPLACE) return;
        try {
            require(submission.refusal() == null && !submission.creative, "Only the owned survival actor may confirm");
            scenario.confirm(submission, (HologramNativeProjectionJob.PreparedTarget) frozen);
        } catch (Exception | LinkageError failure) {
            scenario.refuse(failure);
        }
    }

    private static HologramDedicatedTopologyScenario ownedEndpoint(Object raw) {
        var scenario = current;
        return scenario != null && scenario.ready != null
            && raw instanceof HologramWorkspace.ActionEndpoint endpoint
            && endpoint.player == scenario.actor
            && endpoint.world == scenario.world ? scenario : null;
    }

    public static void smallReplySubmitted(Object endpoint, Reply reply) {
        var scenario = ownedEndpoint(endpoint);
        if (scenario == null || reply == null) return;
        try {
            if (reply.phase() == Phase.CAPABLE && reply.siteSnapshot() == null
                && scenario.sameSite(reply.observation())) scenario.observeSource(reply);
            else scenario.reply(reply);
        } catch (Exception | LinkageError failure) {
            scenario.refuse(failure);
        }
    }

    public static void snapshotSubmitted(Object endpoint, Reply reply) {
        var scenario = ownedEndpoint(endpoint);
        if (scenario == null || reply == null
            || reply.phase() != Phase.CAPABLE
            || reply.observation() == null
            || reply.siteSnapshot() == null) return;
        try {
            scenario.observePrepared(reply);
        } catch (Exception | LinkageError failure) {
            scenario.refuse(failure);
        }
    }

    private boolean sameSite(ServerObservation observation) {
        return observation != null && observation.stage() == Stage.FORMED
            && observation.x() == anchor[0]
            && observation.y() == anchor[1]
            && observation.z() == anchor[2]
            && observation.controller() == controller().getMetaTileID();
    }

    private void observeSource(Reply reply) throws Exception {
        var observation = reply.observation();
        var packet = observation.siteSettings();
        long stamp = packet.getLong(HologramStockNativeWire.FORMATION_REVISION);
        // Only the actual formation observation carries this proof. Other small CAPABLEs are not an opening.
        if (stamp <= 0) return;
        var live = currentSource();
        require(stamp == live.revision(), "PROBE published a different native formation revision");
        var transmitted = publicGeometry(packet);
        for (var entry : transmitted.entrySet()) require(
            entry.getValue()
                .equals(
                    live.geometry()
                        .get(entry.getKey())),
            "The published formation differs from the request-time native source");
        remember(observed, new SourceReply(reply.key(), observation.targetRevision(), stamp, live));
    }

    private void observePrepared(Reply reply) throws Exception {
        var observation = reply.observation();
        if (!sameSite(observation)) return;
        var settings = observation.siteSettings();
        var snapshot = reply.siteSnapshot();
        require(
            settings.hasKey(DIFF, 10) && snapshot.hasKey(DIFF, 10)
                && snapshot.getBoolean(HologramStockNativeWire.REPLACEMENT_FULL),
            "Native replacement CAPABLE must publish its full workbench model and matching delta");
        long revision = observation.targetRevision();
        require(
            revision > 0 && snapshot.getLong(TARGET_REVISION) == revision,
            "CAPABLE and workbench target revisions disagree");
        var diff = settings.getCompoundTag(DIFF);
        require(
            snapshot.getCompoundTag(DIFF)
                .equals(diff),
            "CAPABLE and workbench difference heads disagree");
        for (String key : DIFF_KEYS) require(
            diff.hasKey(key, 3) && diff.getInteger(key) == ready.get(key)
                .getAsInt(),
            "Native publication differs from independently decoded cell counts for " + key);
        long preparedSource = settings.getLong(HologramStockNativeWire.FORMATION_REVISION);
        require(preparedSource > 0, "PREPARE did not publish the source formation revision used for the full delta");
        remember(prepared, new SourceReply(reply.key(), revision, preparedSource, currentSource()));
    }

    private static void remember(Map<UUID, SourceReply> replies, SourceReply next) {
        var prior = replies.putIfAbsent(
            next.key()
                .request(),
            next);
        require(
            replies.size() <= 8 && (prior == null || prior.key()
                .equals(next.key()) && prior.targetRevision() == next.targetRevision()
                && prior.packetFormationRevision() == next.packetFormationRevision()),
            "Unexpected repeated native source requests or a changed publication");
    }

    private void confirm(HologramStockNativeEntry.Submission submission,
        HologramNativeProjectionJob.PreparedTarget target) throws Exception {
        require(
            ready != null && confirmed == null && !prepared.isEmpty() && target != null,
            "Actual BEGIN arrived before a native target was prepared or after an already confirmed arm");
        var intent = submission.intent;
        var projection = intent.projection();
        var publicationIntent = target.publisher().intent;
        var publication = prepared.get(
            publicationIntent.request()
                .request());
        require(
            intent.x() == anchor[0] && intent.y() == anchor[1]
                && intent.z() == anchor[2]
                && intent.slot() == fixture.toolSlot()
                && intent.facing() == FACING
                && (intent.sources() & 7) == AE_SOURCES
                && projection.controller() == controller().getMetaTileID()
                && projection.destination() == destination
                && projection.channels()
                    .isEmpty()
                && projection.hatches()
                    .isEmpty()
                && projection.configuration()
                    .hasNoTags()
                && target.controller() == controller()
                && target.main() == targetMain()
                && target.settings()
                    .getCompoundTag("channels")
                    .getInteger(channel) == targetChannel()
                && (tower == null || Integer.valueOf(targetChannel())
                    .equals(
                        publicationIntent.projection()
                            .channels()
                            .get(channel)))
                && publication != null
                && publication.key()
                    .equals(publicationIntent.request())
                && target.replacement() != null
                && target.replacement()
                    .topologyChange()
                && target.replacement()
                    .formationRevision() == publication.packetFormationRevision()
                && projection.targetRevision() == publication.targetRevision()
                && target.matches(submission, controller()),
            "Actual BEGIN did not bind the selected native target, tool, limited source and destination");
        confirmedSource = new SourceReply(
            intent.request(),
            projection.targetRevision(),
            publication.packetFormationRevision(),
            currentSource());
        confirmed = intent.request()
            .request();
        confirmedPrepare = publication.key()
            .request();
        audit.begin(confirmed);
        if (center != null) center.expectWrites();
        if (BLOCKED.equals(expectedCase)) tower.prepareObstruction(audit);
    }

    private void reply(Reply reply) throws Exception {
        if (confirmed == null || !confirmed.equals(
            reply.key()
                .request()))
            return;
        require(
            confirmedSource.key()
                .equals(reply.key()),
            "The native reply sequence differs from the real BEGIN");
        if (reply.phase() == Phase.ACCEPTED) {
            require(admittedSource == null, "A second ACCEPTED was sent for the same confirmation");
            admittedSource = new SourceReply(reply.key(), confirmedSource.targetRevision(), 0, currentSource());
            audit.admit(confirmed);
        }
        if (reply.phase() == Phase.COMPLETE || reply.phase() == Phase.STOPPED
            || reply.phase() == Phase.REFUSED
            || reply.phase() == Phase.RECOVERY_PENDING) {
            if (terminal == null) {
                terminal = reply;
                terminalNanos = System.nanoTime();
            } else require(
                terminal.phase() == reply.phase() && terminal.placed() == reply.placed(),
                "The native terminal reply changed for the same confirmation");
        }
    }

    public static void earlyCapNativeCheck(Object machine, String name, int a, int b, int c) {
        var scope = current;
        if (scope != null && scope.earlyCapThread == Thread.currentThread())
            scope.tower.observeDetachedCapCheck(machine, name, a, b, c);
    }

    void worldWrite(World observed, int x, int y, int z) {
        if (observed == world && earlyCapThread == Thread.currentThread()) earlyCapWrites++;
        if (audit != null) audit.worldWrite(observed, x, y, z);
    }

    void serverTick(long start, long end) {
        if (confirmedSource != null && (terminalNanos == 0 || start < terminalNanos)) serverTicks.add(end - start);
    }

    private void sampleReformation() throws Exception {
        if (!COMPLETE.equals(expectedCase) || admittedSource == null) return;
        long lastWrite = audit.lastWriteNanos();
        if (lastWrite == 0 || (reformedAfterWrite != null && matchedWrite == lastWrite)) return;
        reformedAfterWrite = null;
        long now = System.nanoTime();
        if (formationSamples++ == 0) firstFormationSample = now;
        else longestFormationInterval = Math.max(longestFormationInterval, now - lastFormationSample);
        lastFormationSample = now;
        var candidate = nativeFormation(targetMain(), targetChannel(), true);
        if (candidate == null || candidate.revision() == admittedSource.formation()
            .revision()) return;
        if (firstReformed == null) firstReformed = candidate;
        matchedWrite = lastWrite;
        reformedAfterWrite = candidate;
    }

    boolean advance(HologramDedicatedAssemblyProbe assembly) throws Exception {
        require(issue.isEmpty(), issue);
        require(
            System.nanoTime() - startedAt < ARM_TIMEOUT,
            "Timed out waiting for native topology arm " + diagnostics());
        if (ready == null) {
            var formation = nativeFormation(sourceMain(), sourceChannel(), false);
            if (formation != null && tower != null && earlyTowerCap == null) {
                earlyTowerCap = tower
                    .verifyEarlyCap(observing -> earlyCapThread = observing ? Thread.currentThread() : null);
                require(earlyCapWrites == 0, "The actual read-only tower preparation wrote to the world");
                earlyTowerCap.addProperty("preparationWorldWrites", earlyCapWrites);
                return false;
            }
            if (formation != null) publishReady(formation);
            return false;
        }
        sampleReformation();
        var receipt = output.resolve("client-" + arm + ".json");
        if (terminal == null || !Files.isRegularFile(receipt)
            || !fixture.recoveryState()
                .getBoolean("clear")
            || HologramConstructionJobs.active(actor)) return false;
        boolean success = COMPLETE.equals(expectedCase);
        boolean cancelled = CANCEL.equals(expectedCase);
        validateTerminal(success, cancelled);
        var client = read(receipt);
        var sourceObservation = verifyClient(client);
        if (execution == null) {
            execution = success ? audit.verifyComplete() : audit.verifyStopped(cancelled);
            if (success) require(
                execution.get("actualPaidItems")
                    .getAsLong() > 0
                    && execution.get("actualRecoveredItems")
                        .getAsLong() > 0,
                "Successful shape change must exhibit nonzero actual material debit and old-part recovery");
        }
        var resultFormation = success ? nativeFormation(targetMain(), targetChannel(), true) : null;
        if (success && (firstReformed == null || reformedAfterWrite == null || resultFormation == null)) return false;
        // Keep the committed blocks present through the last rendered group before another arm resets this tower.
        if (success && tower != null && assembly != null && !assembly.settledPaid(confirmed)) return false;
        if (resultFormation != null) require(
            firstReformed.geometry()
                .equals(resultFormation.geometry())
                && reformedAfterWrite.geometry()
                    .equals(resultFormation.geometry())
                && matchedWrite == audit.lastWriteNanos(),
            "The first or post-write native formation differed from the fully audited result");
        var result = new JsonObject();
        result.add("ready", ready);
        result.add("client", client);
        result.add("execution", execution);
        result.addProperty("readyNanos", readyNanos);
        result.addProperty("nativeTerminalNanos", terminalNanos);
        result.add(
            "serverMspt",
            HologramDedicatedConstructionProbe.serverMspt(
                serverTicks.toLongArray(),
                "FML ServerTick HIGHEST START to LOWEST END, shape BEGIN through native terminal reply"));
        result.addProperty(
            "terminalPhase",
            terminal.phase()
                .name());
        result.addProperty("terminalPlaced", terminal.placed());
        result.addProperty("terminalReason", terminal.reason());
        result.addProperty("targetRevision", confirmedSource.targetRevision());
        result.addProperty("nativeReformed", success);
        result.addProperty("formationRevisionAfter", firstReformed == null ? 0 : firstReformed.revision());
        var sources = new JsonObject();
        sources.add("ready", fixtureFormation.report());
        sources.add("observed", sourceObservation.report());
        sources.add(
            "prepared",
            prepared.get(confirmedPrepare)
                .report());
        sources.add("begin", confirmedSource.report());
        if (admittedSource != null) sources.add("admitted", admittedSource.report());
        if (resultFormation != null) {
            sources.add("reformed", firstReformed.report());
            sources.add("reformedAfterLastWrite", reformedAfterWrite.report());
            sources.add("verifiedAfterAudit", resultFormation.report());
        }
        result.add("sourceWitnesses", sources);
        if (success) reportFormation(result);
        else tower.verifyRetainedEquipment();
        completed.add(result);
        audit.close();
        audit = null;
        if (arm == armCount) return true;
        resetArm();
        return false;
    }

    private void validateTerminal(boolean success, boolean cancelled) {
        int touched = ready.get("added")
            .getAsInt()
            + ready.get("removed")
                .getAsInt()
            + ready.get("changed")
                .getAsInt();
        if (success) require(
            terminal.phase() == Phase.COMPLETE && terminal.placed() == touched,
            "Actual native terminal result did not complete the full unique difference");
        else if (cancelled) require(
            terminal.phase() == Phase.STOPPED && terminal.placed() == 1,
            "The native cancellation did not stop after exactly one completed removal");
        else require(
            (terminal.phase() == Phase.REFUSED || terminal.phase() == Phase.STOPPED) && terminal.placed() == 0,
            "A blocked or unfunded native edit did not reject before any completed change");
    }

    private SourceReply verifyClient(JsonObject client) {
        require(
            run.equals(
                client.get("runId")
                    .getAsString())
                && action.equals(
                    client.get("action")
                        .getAsString())
                && arm == client.get("arm")
                    .getAsInt()
                && expectedCase.equals(
                    client.get("case")
                        .getAsString())
                && ready.get("actor")
                    .equals(client.get("actor"))
                && ready.get("anchor")
                    .equals(client.get("anchor"))
                && ready.get("destination")
                    .equals(client.get("destination"))
                && fixtureFormation.revision() == client.get("fixtureReadyFormationRevision")
                    .getAsLong()
                && confirmed.toString()
                    .equals(
                        client.get("request")
                            .getAsString())
                && confirmedSource.key()
                    .sequence()
                    == client.get("beginSequence")
                        .getAsLong()
                && confirmedSource.targetRevision() == client.get("targetRevision")
                    .getAsLong()
                && terminal.phase()
                    .name()
                    .equals(
                        client.get("phase")
                            .getAsString())
                && terminal.placed() == client.get("placed")
                    .getAsInt()
                && (admittedSource != null) == client.get("accepted")
                    .getAsBoolean()
                && client.get("previewCanceledBeforeBegin")
                    .getAsBoolean()
                && client.get("beginsBeforeConfirm")
                    .getAsInt() == 0,
            "The real client receipt disagrees with the independent fixture, continuation or exact native job");
        var prepare = UUID.fromString(
            client.get("prepareRequest")
                .getAsString());
        var preparation = prepared.get(prepare);
        require(
            !prepare.equals(confirmed) && prepare.equals(confirmedPrepare)
                && preparation != null
                && preparation.key()
                    .sequence()
                    == client.get("prepareSequence")
                        .getAsLong()
                && preparation.packetFormationRevision() == client.get("preparedPacketFormationRevision")
                    .getAsLong(),
            "The client confirmation did not use the same published workbench target");
        var observedId = UUID.fromString(
            client.get("observationRequest")
                .getAsString());
        var source = observed.get(observedId);
        require(
            source != null && !observedId.equals(prepare)
                && !observedId.equals(confirmed)
                && source.key()
                    .sequence()
                    == client.get("observationSequence")
                        .getAsLong()
                && source.targetRevision() == client.get("observationTargetRevision")
                    .getAsLong()
                && source.packetFormationRevision() == client.get("observedFormationRevision")
                    .getAsLong()
                && source.packetFormationRevision() > 0
                && source.key()
                    .sequence()
                    < preparation.key()
                        .sequence()
                && preparation.key()
                    .sequence()
                    < confirmedSource.key()
                        .sequence(),
            "The real initial right-click did not account for the same observed formation and action sequence");
        for (String key : new String[] { "added", "removed", "swapped", "turned" }) require(
            ready.get(key)
                .equals(client.get(key)),
            "Client did not observe independently counted " + key);
        return source;
    }

    private void reportFormation(JsonObject result) throws Exception {
        var proof = center == null ? tower.verifyReformed() : center.verifyRetained();
        result.add("retained", proof);
        result.add("reformedChannels", channels(targetChannel()));
        result.addProperty("reformedMain", targetMain());
        var sampling = new JsonObject();
        sampling
            .addProperty("scope", "Natural cached-formation reads at server END after actual writes, until matching");
        sampling.addProperty("samples", formationSamples);
        sampling.addProperty("firstCheckNanos", firstFormationSample);
        sampling.addProperty("matchingCheckNanos", lastFormationSample);
        sampling.addProperty("maxIntervalNanos", longestFormationInterval);
        result.add("formationSampling", sampling);
        result.addProperty("nativeFormedNanos", firstReformed.sampledNanos());
        result.addProperty("nativeFormedAfterLastWriteNanos", reformedAfterWrite.sampledNanos());
    }

    private void resetArm() throws Exception {
        ready = execution = null;
        terminal = null;
        terminalNanos = 0;
        serverTicks.clear();
        confirmed = null;
        confirmedPrepare = null;
        fixtureFormation = firstReformed = reformedAfterWrite = null;
        formationSamples = 0;
        firstFormationSample = lastFormationSample = longestFormationInterval = matchedWrite = 0;
        confirmedSource = admittedSource = null;
        observed.clear();
        prepared.clear();
        startedAt = System.nanoTime();
        arm++;
        if (tower != null) {
            tower.close();
            tower = newTower();
        }
    }

    JsonObject earlyTowerCap() {
        return earlyTowerCap;
    }

    JsonArray evidence() {
        return completed;
    }

    JsonObject diagnostics() {
        var report = new JsonObject();
        report.addProperty("action", action);
        report.addProperty("arm", arm);
        report.addProperty("issue", issue);
        report.addProperty("confirmed", confirmed == null ? "" : confirmed.toString());
        report.addProperty(
            "terminal",
            terminal == null ? ""
                : terminal.phase()
                    .name());
        report.addProperty("reason", terminal == null ? "" : terminal.reason());
        report.addProperty("prepared", prepared.size());
        report.addProperty("observed", observed.size());
        if (confirmedSource != null) report.add("beginSource", confirmedSource.report());
        if (admittedSource != null) report.add("admittedSource", admittedSource.report());
        if (ready != null) report.add("ready", ready);
        if (earlyTowerCap != null) report.add("earlyTowerCap", earlyTowerCap);
        report.add("completed", completed);
        return report;
    }

    private void refuse(Throwable cause) {
        if (issue.isEmpty()) issue = cause.toString();
    }

    @Override
    public void close() throws IOException {
        if (current == this) current = null;
        if (confirmed != null && HologramConstructionJobs.active(actor))
            HologramConstructionJobs.cancel(actor, confirmed);
        if (audit != null) audit.close();
        audit = null;
        if (HologramConstructionJobs.active(actor)) throw new IOException("Still owns a live native topology job");
        if (!fixture.recoveryState()
            .getBoolean("clear"))
            throw new IOException("Native topology settlement or recovery still owns the fixture");
        if (center != null) center.close();
        if (tower != null) tower.close();
    }
}
