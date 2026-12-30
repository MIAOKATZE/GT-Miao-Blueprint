// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.UUID;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.nbt.NBTTagList;

import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Confirmation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.HatchChoice;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Key;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Operation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Phase;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Projection;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Reply;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.ServerObservation;
import com.miaokatze.gtmb.hologram.HologramStockNativeWire.Stage;
import com.miaokatze.gtmb.testutil.SimpleAssert;

/** Native action intent is bounded data, never a client-supplied structure or an old machine profile. */
final class HologramNativeProjectionWireRegression {

    private static void demolitionUsesTheServerFootprint() {
        for (int destination = 0; destination <= 2; destination++) {
            var replacement = new Projection(
                1000,
                Operation.REPLACE,
                Collections.emptyMap(),
                Collections.emptyList(),
                destination,
                1);
            SimpleAssert
                .that(replacement.valid(), "replacement accepts every recovery location shown in the material pane");
            var projection = new Projection(
                1000,
                Operation.DEMOLISH,
                Collections.emptyMap(),
                Collections.emptyList(),
                destination,
                27);
            var confirmation = Confirmation.projection(
                new Key(UUID.randomUUID(), 1),
                0,
                UUID.randomUUID(),
                10,
                80,
                -20,
                2,
                0,
                0,
                1,
                false,
                false,
                21,
                projection);
            var packet = HologramStockNativeWire.prepare(confirmation);
            var prepare = HologramStockNativeWire.readRequest(packet);
            SimpleAssert.that(
                prepare != null && prepare.confirmation()
                    .equals(confirmation),
                "demolition carries the selected recovery destination");
            var begin = HologramStockNativeWire.readRequest(HologramStockNativeWire.confirm(confirmation));
            SimpleAssert.that(
                begin != null && begin.confirmation()
                    .equals(confirmation),
                "demolition confirms the reviewed revision");
            packet.setIntArray("projectionHatches", new int[] { -1, 0, 1, 44, 2 });
            SimpleAssert.that(
                HologramStockNativeWire.readRequest(packet) == null,
                "a demolition client cannot specify its own hatch locations");
        }
    }

    static void run() {
        demolitionUsesTheServerFootprint();
        formationRepliesAreBounded();
        materialChoicesBindOnlyPreparation();
        for (Operation operation : Arrays.asList(Operation.BUILD, Operation.REPLACE)) {
            var channels = new LinkedHashMap<String, Integer>();
            channels.put("coil", 3);
            channels.put("casing", 4);
            channels.put("glass", 2);
            var settings = new NBTTagCompound();
            settings.setBoolean("presetActive", true);
            settings.setInteger("hatchTier", 2);
            settings.setBoolean("hatchDowngrade", true);
            var target = new Projection(
                1000,
                operation,
                channels,
                Collections.singletonList(new HatchChoice(-1, 0, 1, 44, 2)),
                1,
                27,
                settings);
            channels.clear();
            settings.setInteger("hatchTier", 9);
            SimpleAssert.that(
                target.channels()
                    .size() == 3
                    && target.configuration()
                        .getInteger("hatchTier") == 2,
                "confirmed target owns a copy of all channels and preset settings");
            var cold = Confirmation.projection(
                new Key(UUID.randomUUID(), operation.ordinal() + 1),
                7,
                UUID.randomUUID(),
                10,
                80,
                -20,
                2,
                0,
                0,
                1,
                true,
                false,
                21,
                target);
            var packet = HologramStockNativeWire.prepare(cold);
            var decoded = HologramStockNativeWire.readRequest(packet);
            SimpleAssert.that(
                decoded != null && decoded.confirmation()
                    .projection()
                    .equals(target),
                "every action carries the complete named-channel/preset/hatch/recovery intent");
            var warm = Confirmation.projection(
                cold.key(),
                cold.dimension(),
                cold.tool(),
                cold.x(),
                cold.y(),
                cold.z(),
                cold.side(),
                cold.slot(),
                cold.facing(),
                1,
                false,
                false,
                cold.sources(),
                new Projection(
                    target.controller(),
                    operation,
                    Collections.emptyMap(),
                    Collections.emptyList(),
                    target.destination(),
                    target.targetRevision()));
            SimpleAssert.that(
                HologramStockNativeWire.readRequest(HologramStockNativeWire.confirm(warm))
                    .confirmation()
                    .equals(warm),
                "confirmed action survives the actual native codec");
            String choice = HologramStockNativeWire.USE_DECORATION_VOUCHER;
            var voucher = HologramStockNativeWire.confirm(warm);
            voucher.getCompoundTag("projectionConfiguration")
                .setBoolean(choice, true);
            var admitted = HologramStockNativeWire.readRequest(voucher);
            if (operation == Operation.BUILD) {
                SimpleAssert.that(
                    admitted != null && admitted.confirmation()
                        .projection()
                        .usesDecorationVoucher(),
                    "explicit voucher selection survives the native construction codec");
                voucher.getCompoundTag("projectionConfiguration")
                    .setByte(choice, (byte) 2);
                SimpleAssert.that(HologramStockNativeWire.readRequest(voucher) == null, "voucher bit is exact");
            } else SimpleAssert.that(admitted == null, "voucher cannot change replacement or demolition payment");
            var voucherProbe = HologramStockNativeWire.probe(cold);
            voucherProbe.getCompoundTag("projectionConfiguration")
                .setBoolean(choice, true);
            SimpleAssert.that(
                HologramStockNativeWire.readRequest(voucherProbe) == null,
                "a voucher may only be selected in the mutation confirmation");
            var begin = HologramStockNativeWire.confirm(warm);
            SimpleAssert.that(
                !begin.hasKey("nativeTargetDigest") && !begin.hasKey("projectionChannels")
                    && !begin.hasKey("projectionHatches")
                    && !begin.hasKey("main"),
                "confirmation carries revision and payment choices only");
            begin.setString("nativeTargetDigest", String.join("", Collections.nCopies(64, "a")));
            SimpleAssert.that(HologramStockNativeWire.readRequest(begin) == null, "old digest is rejected");
            if (operation == Operation.BUILD) {
                var directBuild = HologramStockNativeWire.confirm(cold);
                var parsedDirect = HologramStockNativeWire.readRequest(directBuild);
                SimpleAssert.that(
                    parsedDirect != null && parsedDirect.command() == HologramStockNativeWire.Command.BEGIN
                        && parsedDirect.confirmation()
                            .equals(cold),
                    "BUILD BEGIN carries full build configuration without requiring a prior PREPARE");
            } else {
                try {
                    HologramStockNativeWire.confirm(cold);
                    throw new AssertionError("A configuration was accepted in BEGIN for " + operation);
                } catch (HologramStockNativeWire.InvalidConfirmation expected) {
                    // REPLACE/DEMOLISH configuration belongs to PREPARE; BEGIN consumes only the prepared version.
                }
            }
            SimpleAssert.eq(
                operation.wireId(),
                packet.getInteger("projectionOperation"),
                "wire action IDs remain stable independently of the UI index");
            SimpleAssert.eq(operation, Operation.fromUiIndex(operation.uiIndex()), "UI action mapping is explicit");
            var retiredRepair = (NBTTagCompound) packet.copy();
            retiredRepair.setInteger("projectionOperation", 1);
            SimpleAssert.that(
                HologramStockNativeWire.readRequest(retiredRepair) == null,
                "retired repair ID is rejected even when a packet claims the current version");
            var oldVersion = (NBTTagCompound) packet.copy();
            oldVersion.setInteger("nativeStockVersion", HologramStockNativeWire.VERSION - 1);
            SimpleAssert.that(
                HologramStockNativeWire.readRequest(oldVersion) == null,
                "retired native protocol cannot acquire new-operation authority");
            var geometry = (NBTTagCompound) packet.copy();
            geometry.setTag("cells", new NBTTagCompound());
            SimpleAssert.that(
                HologramStockNativeWire.readRequest(geometry) == null,
                "client geometry is not accepted alongside native intent");
            var duplicate = (NBTTagCompound) packet.copy();
            duplicate.setIntArray("projectionHatches", new int[] { -1, 0, 1, 44, 2, -1, 0, 1, 45, 2 });
            SimpleAssert.that(
                HologramStockNativeWire.readRequest(duplicate) == null,
                "two hatch choices cannot own the same native position");
            var missing = (NBTTagCompound) packet.copy();
            missing.removeTag("projectionController");
            SimpleAssert.that(
                HologramStockNativeWire.readRequest(missing) == null,
                "missing projection identity never falls back to a per-machine implementation");
            for (Stage stage : Stage.values()) {
                var site = new NBTTagCompound();
                site.setInteger("main", 4);
                var siteChannels = new NBTTagCompound();
                siteChannels.setInteger("ore_center_sectors", 6);
                site.setTag("channels", siteChannels);
                var observation = new ServerObservation(1000, 10, 80, -20, stage, 27, "", site);
                site.setInteger("main", 1);
                SimpleAssert.eq(
                    4,
                    observation.siteSettings()
                        .getInteger("main"),
                    "the published native site owns its configuration");
                var detached = observation.siteSettings();
                detached.getCompoundTag("channels")
                    .setInteger("ore_center_sectors", 1);
                SimpleAssert.eq(
                    6,
                    observation.siteSettings()
                        .getCompoundTag("channels")
                        .getInteger("ore_center_sectors"),
                    "consumer edits cannot mutate a server site result");
                var reply = new Reply(warm.key(), Phase.CAPABLE, 0, "", observation);
                SimpleAssert.eq(
                    reply,
                    HologramStockNativeWire.readReply(HologramStockNativeWire.writeReply(reply)),
                    "observation preserves its exact action request and target revision without an observation authorization token");
            }
        }
        var forged = new Projection(
            1000,
            Operation.BUILD,
            Collections.emptyMap(),
            Arrays.asList(new HatchChoice(1, 0, 0, 44, 2), new HatchChoice(1, 0, 0, 45, 3)),
            0,
            1);
        SimpleAssert.that(!forged.valid(), "duplicate positions are rejected before any server work");
        blueprintLegacyModesRejected();
    }

    private static void formationRepliesAreBounded() {
        var settings = new NBTTagCompound();
        settings.setBoolean(HologramStockNativeWire.FORMED_READ_ONLY, true);
        settings.setLong(HologramStockNativeWire.FORMATION_REVISION, 7);
        var pieces = new NBTTagList();
        pieces.appendTag(formedPiece("ring", -4096, 0, 5));
        pieces.appendTag(formedPiece("ring", -4096, 0, 10));
        settings.setTag(HologramStockNativeWire.FORMED_PIECES, pieces);
        var reply = formationReply(Stage.FORMED, settings);
        SimpleAssert.eq(
            reply,
            HologramStockNativeWire.readReply(HologramStockNativeWire.writeReply(reply)),
            "distinct native anchors and their formation version round-trip together");

        var falseStage = formationReply(Stage.UNFORMED, settings);
        SimpleAssert.eq(
            null,
            HologramStockNativeWire.readReply(HologramStockNativeWire.writeReply(falseStage)),
            "unformed replies cannot attach a formed structure");
        pieces.appendTag(formedPiece("ring", -4096, 0, 10));
        SimpleAssert.that(
            !HologramStockNativeWire.validFormationSettings(Stage.FORMED, settings),
            "repeated piece anchors cannot multiply the rendered shape");

        var outOfRange = new NBTTagList();
        outOfRange.appendTag(formedPiece("ring", 4097, 0, 5));
        settings.setTag(HologramStockNativeWire.FORMED_PIECES, outOfRange);
        SimpleAssert.that(
            !HologramStockNativeWire.validFormationSettings(Stage.FORMED, settings),
            "out-of-range native anchors cannot reach the renderer");

        var oversized = new NBTTagList();
        String wide = String.join("", Collections.nCopies(256, "墙"));
        for (int i = 0; i < 163; i++) oversized.appendTag(formedPiece(wide, i, 0, 0));
        settings.setTag(HologramStockNativeWire.FORMED_PIECES, oversized);
        var tooBig = formationReply(Stage.FORMED, settings);
        SimpleAssert.eq(
            null,
            HologramStockNativeWire.readReply(HologramStockNativeWire.writeReply(tooBig)),
            "the piece budget also bounds modified UTF-8 bytes per observation");
    }

    private static Reply formationReply(Stage stage, NBTTagCompound settings) {
        return new Reply(
            new Key(UUID.randomUUID(), 1),
            Phase.CAPABLE,
            0,
            "",
            new ServerObservation(1000, 10, 80, -20, stage, 27, "", settings));
    }

    private static NBTTagCompound formedPiece(String name, int a, int b, int c) {
        var piece = new NBTTagCompound();
        piece.setString("name", name);
        piece.setInteger("a", a);
        piece.setInteger("b", b);
        piece.setInteger("c", c);
        return piece;
    }

    private static void materialChoicesBindOnlyPreparation() {
        String key = HologramStockNativeWire.REPLACEMENT_CHOICES;
        var choice = new NBTTagCompound();
        choice.setInteger("x", 1);
        choice.setInteger("y", 2);
        choice.setInteger("z", 3);
        choice.setString("item", "minecraft:stone");
        choice.setInteger("meta", 0);
        var choices = new NBTTagList();
        choices.appendTag(choice);
        var configuration = new NBTTagCompound();
        configuration.setTag(key, choices);
        for (var operation : Arrays.asList(Operation.BUILD, Operation.REPLACE)) {
            var projection = new Projection(
                1000,
                operation,
                Collections.emptyMap(),
                Collections.emptyList(),
                0,
                27,
                configuration);
            var confirm = Confirmation.projection(
                new Key(UUID.randomUUID(), 1),
                0,
                UUID.randomUUID(),
                10,
                80,
                -20,
                2,
                0,
                0,
                1,
                false,
                false,
                21,
                projection);
            var packet = HologramStockNativeWire.prepare(confirm);
            SimpleAssert.eq(
                confirm,
                HologramStockNativeWire.readRequest(packet)
                    .confirmation(),
                "an admitted material choice preserves its exact coordinate and item");
            var collision = (NBTTagCompound) packet.copy();
            collision.setIntArray("projectionHatches", new int[] { 1, 2, 3, 44, -1 });
            SimpleAssert.eq(null, HologramStockNativeWire.readRequest(collision), "only one choice may own a position");
            var payload = (NBTTagCompound) packet.copy();
            payload.getCompoundTag("projectionConfiguration")
                .getTagList(key, 10)
                .getCompoundTagAt(0)
                .setTag("tag", new NBTTagCompound());
            SimpleAssert
                .eq(null, HologramStockNativeWire.readRequest(payload), "material choices cannot carry tile data");
            try {
                HologramStockNativeWire.confirm(confirm);
                throw new AssertionError("BEGIN accepted material choices");
            } catch (HologramStockNativeWire.InvalidConfirmation expected) {}
        }
    }

    private static void blueprintLegacyModesRejected() {
        try {
            var field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
            field.setAccessible(true);
            var unsafe = (sun.misc.Unsafe) field.get(null);
            // No world or player is installed: rejection must precede scanning, material checks or writing.
            for (int mode : new int[] { 1, 2 }) {
                var session = (HologramSession) unsafe.allocateInstance(HologramSession.class);
                session.virtual = true;
                session.virtualPlacement = true;
                session.virtualLocked = true;
                session.mode = mode;
                session.forcePlacementReady = true;
                session.buildAfterCapture = true;
                HologramBuildPreparation.directBuild(session, true);
                SimpleAssert.that(
                    session.status.contains("蓝图仅支持建造") && session.job == 0
                        && !session.forcePlacementReady
                        && !session.buildAfterCapture,
                    "legacy blueprint mode is rejected before direct-build side effects: " + mode);
                session.status = "";
                HologramBuildPreparation.reviewedBuild(session, new NBTTagCompound());
                SimpleAssert.that(
                    session.status.contains("蓝图仅支持建造") && session.job == 0,
                    "old reviewed blueprint requests cannot acquire destructive mode authority: " + mode);
                HologramPlacementJobs.begin(session, new NBTTagCompound());
                SimpleAssert.that(
                    session.status.contains("蓝图仅支持建造") && session.job == 0,
                    "the authoritative captured-job adapter refuses legacy blueprint mode: " + mode);
                SimpleAssert.that(
                    !HologramPlanPolicy.constructionAllowed(session),
                    "final blueprint admission rejects legacy mode: " + mode);
                SimpleAssert.eq(
                    "protected",
                    HologramPlanPolicy.classify(session, null, 0, false, null, 0, null),
                    "blueprint differential classification cannot prepare destructive work: " + mode);
            }
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("blueprint legacy operation fixture", failure);
        }
    }
}
