// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.
package com.miaokatze.gtmb.hologram;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.github.bsideup.jabel.Desugar;

/** Prepared native target configuration and confirmation of one already published revision. */
public final class HologramStockNativeWire {

    public static final int VERSION = 12;
    private static final String VERSION_KEY = "nativeStockVersion", REQUEST = "nativeStockRequest",
        INTENT = "nativeStockIntent", COMMAND = "nativeStockCommand";
    public static final String USE_DECORATION_VOUCHER = "useDecorationVoucher";
    public static final String SITE_DISPLAY_REVISION = "siteDisplayRevision";
    public static final String CACHED_FORMATION_PARAMETERS = "cachedFormationParameters";
    public static final String FORMED_COIL_SETTING = "formedCoilSetting";
    public static final String FORMED_REPLACEMENT_SUPPORTED = "formedReplacementSupported";
    public static final String FORMED_HATCHES = "formedHatches";
    public static final String FORMED_ACTION_REASON = "formedActionReason";
    public static final String FORMED_PIECES = "nativeFormedPieces";
    public static final String FORMATION_REVISION = "nativeFormationRevision";
    public static final String FORMED_READ_ONLY = "nativeFormedReadOnly";
    static final int MAX_FORMED_PIECES = 4096;
    // The 1 MiB observation also carries the compact array of registered hatches.
    static final int FORMED_PIECE_BYTES = 128 * 1024;
    public static final String REPLACEMENT_CHOICES = "replacementChoices";
    public static final String REPLACEMENT_DIFF = "nativeReplacementDiff";
    public static final String REPLACEMENT_FULL = "nativeReplacementFull";
    public static final String REPLACEMENT_REMOVE = "native_remove";
    public static final String REPLACEMENT_ADD = "native_add";
    public static final String REPLACEMENT_CHANGE = "native_change";
    public static final int MAX_EXPLICIT_CHOICES = 128;
    public static final String HATCH_PLACEMENT_CHOICES = "hatchPlacementChoices";
    public static final String COIL_REPLACEMENT_COUNT = "coilReplacementCount";
    public static final String COIL_REPLACEMENT_OFFSETS = "coilReplacementOffsets";
    public static final String FORMED_DEMOLITION_SUPPORTED = "formedDemolitionSupported";
    public static final String DEMOLITION_BODY_COUNT = "demolitionBodyCount";
    public static final String DEMOLITION_CONTROLLER_COUNT = "demolitionControllerCount";
    public static final String DEMOLITION_DESTINATION = "demolitionDestination";

    public enum Command {

        BEGIN,
        STOP,
        STATUS,
        PROBE,
        PREPARE;

        boolean begins() {
            return this == BEGIN;
        }
    }

    /** Native structure actions are independent from the blueprint editor's legacy mode. */
    public enum Operation {

        BUILD(0, 0),
        REPLACE(2, 1),
        DEMOLISH(3, 2);

        private final int wireId;
        private final int uiIndex;

        Operation(int wireId, int uiIndex) {
            this.wireId = wireId;
            this.uiIndex = uiIndex;
        }

        public int wireId() {
            return wireId;
        }

        public int uiIndex() {
            return uiIndex;
        }

        public static Operation fromUiIndex(int index) {
            return switch (index) {
                case 0 -> BUILD;
                case 1 -> REPLACE;
                case 2 -> DEMOLISH;
                default -> null;
            };
        }

        static Operation fromWireId(int id) {
            // Retired REPAIR id 1 must never acquire replacement authority.
            return switch (id) {
                case 0 -> BUILD;
                case 2 -> REPLACE;
                case 3 -> DEMOLISH;
                default -> null;
            };
        }
    }

    public enum Stage {
        CONTROLLER_ONLY,
        UNFORMED,
        FORMED,
        UNKNOWN
    }

    @Desugar
    public record ServerObservation(int controller, int x, int y, int z, Stage stage, long targetRevision,
        String reason, NBTTagCompound siteSettings) {

        public ServerObservation(int controller, int x, int y, int z, Stage stage, long targetRevision, String reason) {
            this(controller, x, y, z, stage, targetRevision, reason, new NBTTagCompound());
        }

        public ServerObservation {
            siteSettings = siteSettings == null ? new NBTTagCompound() : (NBTTagCompound) siteSettings.copy();
        }

        public String formedActionReason() {
            String reason = siteSettings.getString(FORMED_ACTION_REASON);
            return reason.isEmpty() && siteSettings.getBoolean("formedHatchesIncomplete") ? "仓室数量超出预览容量，部分仓室未显示。"
                : reason;
        }

        @Override
        public NBTTagCompound siteSettings() {
            return (NBTTagCompound) siteSettings.copy();
        }
    }

    @Desugar
    public record HatchChoice(int dx, int dy, int dz, int id, int facing) {}

    @Desugar
    public record Projection(int controller, Operation operation, Map<String, Integer> channels,
        List<HatchChoice> hatches, int destination, long targetRevision, NBTTagCompound configuration) {

        public Projection(int controller, Operation operation, Map<String, Integer> channels, List<HatchChoice> hatches,
            int destination, long targetRevision) {
            this(controller, operation, channels, hatches, destination, targetRevision, new NBTTagCompound());
        }

        public Projection {
            configuration = configuration == null ? new NBTTagCompound() : (NBTTagCompound) configuration.copy();
            channels = Collections.unmodifiableMap(new LinkedHashMap<>(channels));
            hatches = Collections.unmodifiableList(new ArrayList<>(hatches));
        }

        public NBTTagCompound configuration() {
            return (NBTTagCompound) configuration.copy();
        }

        public boolean usesDecorationVoucher() {
            return configuration.getBoolean(USE_DECORATION_VOUCHER);
        }

        public Projection withConfiguration(NBTTagCompound config) {
            return new Projection(controller, operation, channels, hatches, destination, targetRevision, config);
        }

        boolean valid() {
            for (Object name : configuration.func_150296_c())
                if (!"presetActive".equals(name) && !"hatchTier".equals(name)
                    && !"hatchDowngrade".equals(name)
                    && !"hatchProfile".equals(name)
                    && !"readSiteSettings".equals(name)
                    && !SITE_DISPLAY_REVISION.equals(name)
                    && !REPLACEMENT_CHOICES.equals(name)
                    && !USE_DECORATION_VOUCHER.equals(name)) return false;
            if (configuration.hasKey(REPLACEMENT_CHOICES)
                && (operation == Operation.DEMOLISH || !configuration.hasKey(REPLACEMENT_CHOICES, 9)
                    || !validMaterialChoices((NBTTagList) configuration.getTag(REPLACEMENT_CHOICES), hatches)))
                return false;
            if (configuration.hasKey("readSiteSettings") && !exactBoolean(configuration, "readSiteSettings"))
                return false;
            if (configuration.hasKey(SITE_DISPLAY_REVISION)
                && (!configuration.getBoolean("readSiteSettings") || !configuration.hasKey(SITE_DISPLAY_REVISION, 4)
                    || configuration.getLong(SITE_DISPLAY_REVISION) <= 0))
                return false;
            if (configuration.hasKey(USE_DECORATION_VOUCHER)
                && (operation != Operation.BUILD || !exactBoolean(configuration, USE_DECORATION_VOUCHER))) return false;
            if (configuration.toString()
                .length() > 65536) return false;
            if (controller <= 0 || controller > Short.MAX_VALUE
                || operation == null
                || targetRevision <= 0
                || destination < 0
                || destination > (operation == Operation.BUILD ? 1 : 2)
                || channels.size() > 64
                || hatches.size() > MAX_EXPLICIT_CHOICES) return false;
            var tag = new NBTTagCompound();
            for (var entry : channels.entrySet()) {
                if (entry.getKey() == null || entry.getValue() == null) return false;
                tag.setInteger(entry.getKey(), entry.getValue());
            }
            if (!HologramSessionPolicy.validChannels(tag)) return false;
            var positions = new HashSet<String>();
            for (var choice : hatches) if (choice == null || choice.id <= 0
                || choice.id > Short.MAX_VALUE
                || choice.facing < -1
                || choice.facing > 5
                || choice.dx == 0 && choice.dy == 0 && choice.dz == 0
                || Math.abs((long) choice.dx) > 4096
                || Math.abs((long) choice.dy) > 4096
                || Math.abs((long) choice.dz) > 4096
                || !positions.add(choice.dx + "," + choice.dy + "," + choice.dz)) return false;
            return true;
        }
    }

    private static boolean validMaterialChoices(NBTTagList choices, List<HatchChoice> hatches) {
        int count = choices.tagCount();
        if (count + hatches.size() > MAX_EXPLICIT_CHOICES || count != 0 && choices.func_150303_d() != 10) return false;
        var occupied = new HashSet<HologramNativeTargetPlan.Offset>();
        for (var hatch : hatches) {
            if (hatch == null) return false;
            occupied.add(new HologramNativeTargetPlan.Offset(hatch.dx(), hatch.dy(), hatch.dz()));
        }
        for (int index = 0; index < count; index++) {
            var row = choices.getCompoundTagAt(index);
            if (row.func_150296_c()
                .size() != 5 || !row.hasKey("x", 3)
                || !row.hasKey("y", 3)
                || !row.hasKey("z", 3)
                || !row.hasKey("item", 8)
                || !row.hasKey("meta", 3)) return false;
            int x = row.getInteger("x"), y = row.getInteger("y"), z = row.getInteger("z");
            int damage = row.getInteger("meta");
            String item = row.getString("item");
            if (x == 0 && y == 0 && z == 0 || Math.abs((long) x) > 4096
                || Math.abs((long) y) > 4096
                || Math.abs((long) z) > 4096
                || damage < 0
                || damage >= 32767
                || item.isEmpty()
                || item.length() > 160
                || !occupied.add(new HologramNativeTargetPlan.Offset(x, y, z))) return false;
        }
        return true;
    }

    public enum Phase {
        ACCEPTED,
        ACTIVE,
        COMPLETE,
        STOPPED,
        REFUSED,
        RECOVERY_PENDING,
        UNKNOWN,
        CAPABLE
    }

    @Desugar
    public record Key(UUID request, long sequence) {

        public boolean valid() {
            return request != null && (request.getMostSignificantBits() != 0 || request.getLeastSignificantBits() != 0)
                && sequence > 0;
        }

        boolean validNonce() {
            return valid();
        }
    }

    @Desugar
    public record Confirmation(Key key, int dimension, UUID tool, int x, int y, int z, int side, int slot, int facing,
        int main, boolean mainExplicit, boolean noHatches, int sources, Projection projection) {

        public static Confirmation projection(Key key, int dimension, UUID tool, int x, int y, int z, int side,
            int slot, int facing, int main, boolean mainExplicit, boolean noHatches, int sources, Projection target) {
            return new Confirmation(
                key,
                dimension,
                tool,
                x,
                y,
                z,
                side,
                slot,
                facing,
                main,
                mainExplicit,
                noHatches,
                sources,
                target);
        }

        public int priority() {
            return (sources >>> 3) & 3;
        }

        public Confirmation withSources(int selected) {
            return new Confirmation(
                key,
                dimension,
                tool,
                x,
                y,
                z,
                side,
                slot,
                facing,
                main,
                mainExplicit,
                noHatches,
                selected,
                projection);
        }

        HologramStockNativeEntry.Intent intent() {
            return new HologramStockNativeEntry.Intent(
                key,
                x,
                y,
                z,
                side,
                slot,
                facing,
                main,
                mainExplicit,
                noHatches,
                sources,
                projection);
        }

        boolean valid(Command command) {
            var config = projection == null ? null : projection.configuration;
            boolean directBuildBegin = command == Command.BEGIN && projection != null
                && projection.operation() == Operation.BUILD;
            return key != null && key.validNonce()
                && tool != null
                && (tool.getMostSignificantBits() != 0 || tool.getLeastSignificantBits() != 0)
                && intent().valid()
                && (projection.operation() != Operation.DEMOLISH
                    || (command == Command.PREPARE || command == Command.BEGIN) && main == 1
                        && !mainExplicit
                        && !noHatches
                        && projection.channels()
                            .isEmpty()
                        && projection.hatches()
                            .isEmpty()
                        && config.hasNoTags())
                && (command != Command.BEGIN ? !config.hasKey(USE_DECORATION_VOUCHER)
                    : directBuildBegin
                        ? !config.hasKey("readSiteSettings") && !config.hasKey(SITE_DISPLAY_REVISION)
                            && !config.hasKey(REPLACEMENT_CHOICES)
                        : projection.channels()
                            .isEmpty()
                            && projection.hatches()
                                .isEmpty()
                            && config.func_150296_c()
                                .size() == (config.hasKey(USE_DECORATION_VOUCHER) ? 1 : 0));
        }

        boolean carriesBuildConfiguration() {
            if (projection == null || projection.operation() != Operation.BUILD) return false;
            var config = projection.configuration();
            return main != 1 || mainExplicit
                || noHatches
                || !projection.channels()
                    .isEmpty()
                || !projection.hatches()
                    .isEmpty()
                || config.hasKey("presetActive")
                || config.hasKey("hatchTier")
                || config.hasKey("hatchDowngrade")
                || config.hasKey("hatchProfile");
        }
    }

    @Desugar
    record Request(Command command, Key key, Confirmation confirmation) {}

    @Desugar
    public record Reply(Key key, Phase phase, int placed, String reason, ServerObservation observation,
        NBTTagCompound siteSnapshot) {

        public Reply(Key key, Phase phase, int placed, String reason, ServerObservation observation) {
            this(key, phase, placed, reason, observation, null);
        }

        public Reply(Key key, Phase phase, int placed, String reason) {
            this(key, phase, placed, reason, null);
        }
    }

    private HologramStockNativeWire() {}

    static boolean recognizes(NBTTagCompound tag) {
        return tag != null && tag.hasKey(VERSION_KEY);
    }

    public static NBTTagCompound confirm(Confirmation value) {
        return preparedAction(value, Command.BEGIN);
    }

    public static NBTTagCompound probe(Confirmation value) {
        return preparedAction(value, Command.PROBE);
    }

    public static NBTTagCompound prepare(Confirmation value) {
        return preparedAction(value, Command.PREPARE);
    }

    public static final class InvalidConfirmation extends IllegalArgumentException {

        private static final long serialVersionUID = 1L;

        private InvalidConfirmation() {
            super("Invalid native projection confirmation");
        }
    }

    private static NBTTagCompound preparedAction(Confirmation value, Command command) {
        if (value == null || !value.valid(command)) throw new InvalidConfirmation();
        var tag = action(value.key(), command);
        tag.setString(
            "tool",
            value.tool()
                .toString());
        tag.setInteger("dimension", value.dimension());
        tag.setInteger("x", value.x());
        tag.setInteger("y", value.y());
        tag.setInteger("z", value.z());
        tag.setInteger("side", value.side());
        tag.setInteger("slot", value.slot());
        tag.setInteger("facing", value.facing());
        tag.setInteger("priority", value.priority());
        tag.setInteger("sources", value.sources());
        var target = value.projection();
        tag.setTag("projectionConfiguration", target.configuration());
        tag.setInteger("projectionController", target.controller());
        tag.setInteger(
            "projectionOperation",
            target.operation()
                .wireId());
        tag.setLong("targetRevision", target.targetRevision());
        tag.setInteger("destination", target.destination());
        if (command == Command.BEGIN && !value.carriesBuildConfiguration()) return tag;
        tag.setInteger("main", value.main());
        tag.setBoolean("mainExplicit", value.mainExplicit());
        tag.setBoolean("noHatches", value.noHatches());
        var channels = new NBTTagCompound();
        target.channels()
            .forEach(channels::setInteger);
        tag.setTag("projectionChannels", channels);
        int[] choices = new int[target.hatches()
            .size() * 5];
        int n = 0;
        for (var choice : target.hatches()) {
            choices[n++] = choice.dx();
            choices[n++] = choice.dy();
            choices[n++] = choice.dz();
            choices[n++] = choice.id();
            choices[n++] = choice.facing();
        }
        tag.setIntArray("projectionHatches", choices);
        return tag;
    }

    public static NBTTagCompound control(Key key, Command command) {
        if (command != Command.STOP && command != Command.STATUS)
            throw new IllegalArgumentException("Expected native control");
        return action(key, command);
    }

    private static NBTTagCompound action(Key key, Command command) {
        var tag = identity(key, command == Command.PROBE);
        tag.setString("action", "serverRules");
        tag.setByte(COMMAND, (byte) command.ordinal());
        return tag;
    }

    static Request readRequest(NBTTagCompound tag) {
        if (tag == null || !tag.hasKey("action", 8)
            || !"serverRules".equals(tag.getString("action"))
            || !tag.hasKey(COMMAND, 1)) return null;
        int index = tag.getByte(COMMAND);
        if (index < 0 || index >= Command.values().length) return null;
        var command = Command.values()[index];
        var key = readIdentity(tag, command == Command.PROBE);
        if (key == null) return null;
        if (command == Command.STOP || command == Command.STATUS) return tag.func_150296_c()
            .size() == 5 ? new Request(command, key, null) : null;
        return readProjectionRequest(tag, command, key);
    }

    private static Request readProjectionRequest(NBTTagCompound tag, Command command, Key key) {
        boolean begin = command == Command.BEGIN;
        int count = tag.func_150296_c()
            .size();
        boolean fullBegin = begin && count == 25;
        if (count != (begin ? fullBegin ? 25 : 20 : 25) || !tag.hasKey("projectionConfiguration", 10)
            || !tag.hasKey("tool", 8)) return null;
        for (String field : new String[] { "dimension", "x", "y", "z", "side", "slot", "facing", "priority", "sources",
            "projectionController", "projectionOperation", "destination" }) if (!tag.hasKey(field, 3)) return null;
        if (!tag.hasKey("targetRevision", 4)
            || (!begin || fullBegin) && (!tag.hasKey("main", 3) || !exactBoolean(tag, "mainExplicit")
                || !exactBoolean(tag, "noHatches")
                || !tag.hasKey("projectionChannels", 10)
                || !tag.hasKey("projectionHatches", 11)))
            return null;
        Operation operation = Operation.fromWireId(tag.getInteger("projectionOperation"));
        if (operation == null || fullBegin && operation != Operation.BUILD) return null;
        var channels = tag.getCompoundTag("projectionChannels");
        if (!HologramSessionPolicy.validChannels(channels)) return null;
        var named = new LinkedHashMap<String, Integer>();
        for (Object name : channels.func_150296_c()) named.put((String) name, channels.getInteger((String) name));
        var edits = tag.getIntArray("projectionHatches");
        if (edits.length % 5 != 0 || edits.length > 128 * 5) return null;
        var choices = new ArrayList<HatchChoice>();
        for (int i = 0; i < edits.length; i += 5)
            choices.add(new HatchChoice(edits[i], edits[i + 1], edits[i + 2], edits[i + 3], edits[i + 4]));
        var target = new Projection(
            tag.getInteger("projectionController"),
            operation,
            named,
            choices,
            tag.getInteger("destination"),
            tag.getLong("targetRevision"),
            tag.getCompoundTag("projectionConfiguration"));
        var confirm = Confirmation.projection(
            key,
            tag.getInteger("dimension"),
            uuid(tag.getString("tool")),
            tag.getInteger("x"),
            tag.getInteger("y"),
            tag.getInteger("z"),
            tag.getInteger("side"),
            tag.getInteger("slot"),
            tag.getInteger("facing"),
            begin && !fullBegin ? 1 : tag.getInteger("main"),
            tag.getBoolean("mainExplicit"),
            tag.getBoolean("noHatches"),
            tag.getInteger("sources"),
            target);
        return confirm.priority() == tag.getInteger("priority") && confirm.valid(command)
            ? new Request(command, key, confirm)
            : null;
    }

    static NBTTagCompound writeReply(Reply reply) {
        var tag = identity(reply.key, false);
        tag.setBoolean("serverRulesOnly", true);
        tag.setByte("nativeStockPhase", (byte) reply.phase.ordinal());
        tag.setInteger("placed", reply.placed);
        String reason = reply.reason;
        tag.setString("reason", reason.substring(0, Math.min(reason.length(), 192)));
        if (reply.observation != null) {
            var observed = reply.observation;
            var data = new NBTTagCompound();
            data.setInteger("controller", observed.controller);
            data.setInteger("x", observed.x);
            data.setInteger("y", observed.y);
            data.setInteger("z", observed.z);
            data.setInteger("stage", observed.stage.ordinal());
            data.setLong("targetRevision", observed.targetRevision);
            data.setString("reason", observed.reason);
            data.setTag("siteSettings", observed.siteSettings());
            tag.setTag("projectionObservation", data);
        }
        return tag;
    }

    static Reply readReply(NBTTagCompound tag) {
        if (tag.func_150296_c()
            .size() != (tag.hasKey("projectionObservation", 10) ? 8 : 7) || !exactBoolean(tag, "serverRulesOnly")
            || !tag.getBoolean("serverRulesOnly")
            || !tag.hasKey("nativeStockPhase", 1)
            || !tag.hasKey("placed", 3)
            || !tag.hasKey("reason", 8)) return null;
        var key = readIdentity(tag, false);
        int phase = tag.getByte("nativeStockPhase"), placed = tag.getInteger("placed");
        String reason = tag.getString("reason");
        if (key == null || phase < 0 || phase >= Phase.values().length || reason.length() > 192) return null;
        Phase state = Phase.values()[phase];
        if (state == Phase.UNKNOWN ? placed != -1
            : placed < 0 || placed > HologramBlueprintLimits.MAX_CELLS || (state == Phase.CAPABLE) && placed != 0)
            return null;
        ServerObservation observation = null;
        if (tag.hasKey("projectionObservation")) {
            if (!tag.hasKey("projectionObservation", 10)) return null;
            var data = tag.getCompoundTag("projectionObservation");
            for (String field : new String[] { "controller", "x", "y", "z", "stage" })
                if (!data.hasKey(field, 3)) return null;
            int stage = data.getInteger("stage");
            if (data.func_150296_c()
                .size() != 8 || stage < 0
                || stage >= Stage.values().length
                || !data.hasKey("targetRevision", 4)
                || data.getLong("targetRevision") <= 0
                || !data.hasKey("reason", 8)
                || !data.hasKey("siteSettings", 10)
                || data.getString("reason")
                    .length() > 192)
                return null;
            var settings = data.getCompoundTag("siteSettings");
            if (!validFormationSettings(Stage.values()[stage], settings)) return null;
            observation = new ServerObservation(
                data.getInteger("controller"),
                data.getInteger("x"),
                data.getInteger("y"),
                data.getInteger("z"),
                Stage.values()[stage],
                data.getLong("targetRevision"),
                data.getString("reason"),
                settings);
        }
        return new Reply(key, state, placed, reason, observation);
    }

    private static NBTTagCompound identity(Key key, boolean probe) {
        if (key == null || !key.valid()) throw new IllegalArgumentException("Invalid stock native request key");
        var tag = new NBTTagCompound();
        tag.setInteger(VERSION_KEY, VERSION);
        tag.setString(REQUEST, key.request.toString());
        tag.setLong(INTENT, key.sequence);
        return tag;
    }

    private static Key readIdentity(NBTTagCompound tag, boolean probe) {
        if (!tag.hasKey(VERSION_KEY, 3) || tag.getInteger(VERSION_KEY) != VERSION
            || !tag.hasKey(REQUEST, 8)
            || !tag.hasKey(INTENT, 4)) return null;
        var key = new Key(uuid(tag.getString(REQUEST)), tag.getLong(INTENT));
        return key.valid() ? key : null;
    }

    static boolean validFormationSettings(Stage stage, NBTTagCompound settings) {
        if (settings.hasKey(REPLACEMENT_DIFF) && (stage != Stage.FORMED || !settings.hasKey(REPLACEMENT_DIFF, 10)
            || !validReplacementDiff(settings.getCompoundTag(REPLACEMENT_DIFF)))) return false;
        if (settings.hasKey(FORMED_READ_ONLY) && (stage != Stage.FORMED || !exactBoolean(settings, FORMED_READ_ONLY)))
            return false;
        if (settings.hasKey(FORMATION_REVISION) && (stage != Stage.FORMED || !settings.hasKey(FORMATION_REVISION, 4)
            || settings.getLong(FORMATION_REVISION) <= 0)) return false;
        if (!settings.hasKey(FORMED_PIECES)) return true;
        if (!settings.hasKey(FORMATION_REVISION, 4) || !settings.hasKey(FORMED_PIECES, 9)) return false;
        var pieces = settings.getTagList(FORMED_PIECES, 10);
        if (pieces.tagCount() == 0 || pieces.tagCount() > MAX_FORMED_PIECES) return false;
        int bytes = 0;
        var unique = new HashSet<NBTTagCompound>();
        for (int i = 0; i < pieces.tagCount(); i++) {
            var piece = pieces.getCompoundTagAt(i);
            if (piece.func_150296_c()
                .size() != 4 || !piece.hasKey("name", 8)
                || !piece.hasKey("a", 3)
                || !piece.hasKey("b", 3)
                || !piece.hasKey("c", 3)) return false;
            int weight = formedPieceWeight(
                piece.getString("name"),
                piece.getInteger("a"),
                piece.getInteger("b"),
                piece.getInteger("c"));
            if (weight == 0 || (bytes += weight) > FORMED_PIECE_BYTES || !unique.add(piece)) return false;
        }
        return true;
    }

    public static boolean validReplacementDiff(NBTTagCompound counts) {
        if (counts.func_150296_c()
            .size() != 5) return false;
        for (String key : new String[] { "sourceCells", "targetCells", "removed", "added", "changed" })
            if (!counts.hasKey(key, 3)) return false;
        int source = counts.getInteger("sourceCells"), target = counts.getInteger("targetCells");
        int removed = counts.getInteger("removed"), added = counts.getInteger("added");
        int changed = counts.getInteger("changed");
        int common = source - removed;
        int targetOnly = target - common;
        // A matching outside occupant joins the target without an ADD or payment.
        return source > 0 && target > 0
            && HologramBlueprintLimits.accepts(source)
            && HologramBlueprintLimits.accepts(target)
            && added >= 0
            && removed >= 0
            && added < target
            && removed < source
            && changed >= 0
            && changed < common
            && added <= targetOnly
            && HologramBlueprintLimits.accepts((long) source + targetOnly);
    }

    static int formedPieceWeight(String name, int a, int b, int c) {
        if (name.isEmpty() || name.length() > 256 || !formedAnchor(a) || !formedAnchor(b) || !formedAnchor(c)) return 0;
        // Named NBT fields plus the worst-case modified UTF-8 length of the piece name.
        return 40 + 3 * name.length();
    }

    private static boolean formedAnchor(int value) {
        return value >= -4096 && value <= 4096;
    }

    private static boolean exactBoolean(NBTTagCompound tag, String key) {
        return tag.hasKey(key, 1) && (tag.getByte(key) == 0 || tag.getByte(key) == 1);
    }

    private static UUID uuid(String text) {
        try {
            return UUID.fromString(text)
                .toString()
                .equals(text) ? UUID.fromString(text) : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
