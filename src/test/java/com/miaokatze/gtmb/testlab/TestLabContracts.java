// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.

package com.miaokatze.gtmb.testlab;

import net.minecraftforge.event.world.BlockEvent;
import net.minecraftforge.event.world.WorldEvent;

import com.miaokatze.gtmb.testutil.MinecraftTestBootstrap;
import com.miaokatze.gtmb.testutil.SimpleAssert;

import cpw.mods.fml.common.eventhandler.ASMEventHandler;
import cpw.mods.fml.common.eventhandler.Event;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;

/** Focused source-set, bounds, ownership and public contract regression; no game/server process is started. */
public final class TestLabContracts {

    private TestLabContracts() {}

    private static void verifyNativeDispatch() throws Exception {
        // Use the real Forge-generated cross-loader invoker. An unbound observer must ignore unrelated
        // worlds. A marker check for a public method alone will not detect a package-private owner.
        Class<?> owner = Class.forName("com.miaokatze.gtmb.client.hologram.HologramOwnedLargeBlueprintProbe");
        var create = owner.getDeclaredMethod("retainedNbt", java.nio.file.Path.class, java.util.UUID.class);
        create.setAccessible(true);
        Object observer = create.invoke(null, java.nio.file.Paths.get("."), new java.util.UUID(0, 1));
        var place = owner.getMethod("retainedPlace", BlockEvent.PlaceEvent.class);
        SimpleAssert.that(place.isAnnotationPresent(SubscribeEvent.class), "FML retained placement subscription");
        var field = sun.misc.Unsafe.class.getDeclaredField("theUnsafe");
        field.setAccessible(true);
        var eventWithoutWorld = (Event) ((sun.misc.Unsafe) field.get(null))
            .allocateInstance(BlockEvent.PlaceEvent.class);
        new ASMEventHandler(observer, place, null).invoke(eventWithoutWorld);
        TestLabRuntime runtime = new TestLabRuntime(TestLabRegression.config(4096));
        for (Event event : new Event[] { new TickEvent.ServerTickEvent(TickEvent.Phase.START),
            new WorldEvent.Unload(null) }) {
            String name = event instanceof WorldEvent ? "onWorldUnload" : "tick";
            var method = TestLabRuntime.class.getMethod(name, event.getClass());
            SimpleAssert.that(method.isAnnotationPresent(SubscribeEvent.class), "FML subscription " + name);
            // Reflection alone misses cross-loader access failures in Forge's generated invoker.
            new ASMEventHandler(runtime, method, null).invoke(event);
            SimpleAssert.that(
                !runtime.active() && runtime.ticks() == 0 && runtime.activeTicketCount() == 0,
                "idle event changed the lab: " + name);
        }
    }

    private static void verifyPermissionGate() throws Exception {
        java.lang.reflect.Field configured = TestLab.class.getDeclaredField("config");
        java.lang.reflect.Field registered = TestLab.class.getDeclaredField("dimensionRegistered");
        configured.setAccessible(true);
        registered.setAccessible(true);
        Object original = configured.get(null);
        boolean previous = registered.getBoolean(null);
        try {
            configured.set(
                null,
                new TestLabConfig(true, false, 1048578, 1048578, 4096, 4096, 4096, 80, 8, 512, 5, 60, 64, 512));
            registered.setBoolean(null, true);
            TestLabCommand command = new TestLabCommand(null);
            for (int level = 0; level <= 4; level++) {
                final int permissions = level;
                net.minecraft.command.ICommandSender sender = (net.minecraft.command.ICommandSender) java.lang.reflect.Proxy
                    .newProxyInstance(
                        TestLabContracts.class.getClassLoader(),
                        new Class<?>[] { net.minecraft.command.ICommandSender.class },
                        (proxy, method, arguments) -> "canCommandSenderUseCommand".equals(method.getName())
                            ? (Integer) arguments[0] <= permissions
                            : null);
                SimpleAssert.that(
                    command.canCommandSenderUseCommand(sender) == (level >= 2),
                    "configured test command OP2 gate at level " + level);
            }
        } finally {
            configured.set(null, original);
            registered.setBoolean(null, previous);
        }
    }

    private static void verifyRecoveryGuard() throws Exception {
        java.nio.file.Path root = java.nio.file.Files.createTempDirectory("gtmb-reset-recovery-guard-");
        java.nio.file.Path directory = java.nio.file.Files.createDirectory(root.resolve("gtmb-construction-recovery"));
        java.util.UUID actor = TestLabRecoveryGuard.recoveryActor(root);
        java.nio.file.Path file = directory.resolve(actor.toString() + ".nbt");
        net.minecraft.nbt.NBTTagCompound journal = new net.minecraft.nbt.NBTTagCompound();
        journal.setString("player", actor.toString());
        journal.setString("phase", "world-uncertain");
        byte[] original = com.miaokatze.gtmb.hologram.HologramSnapshotCodec.compress(journal);
        java.nio.file.Files.write(file, original);
        for (String action : new String[] { "reset", "refresh", "minimal", "construction-performance" }) {
            boolean rejected = false;
            try {
                TestLabRecoveryGuard.verify(root, TestLabRegression.config(4096), java.util.UUID.randomUUID(), action);
            } catch (java.io.IOException expected) {
                rejected = true;
            }
            SimpleAssert.that(rejected, "pending production recovery rejects " + action);
        }
        TestLabRecoveryGuard
            .verify(root, TestLabRegression.config(4096), java.util.UUID.randomUUID(), "recovery-resume");
        SimpleAssert.that(
            java.util.Arrays.equals(original, java.nio.file.Files.readAllBytes(file)),
            "recovery guard never rewrites evidence");
        journal.setString("phase", "settled");
        java.nio.file.Files.write(file, com.miaokatze.gtmb.hologram.HologramSnapshotCodec.compress(journal));
        TestLabRecoveryGuard.verify(root, TestLabRegression.config(4096), java.util.UUID.randomUUID(), "reset");
    }

    private static void verifyDefaultSuiteDispatch() throws Exception {
        TestLabModule module = TestLabModule.INSTANCE;
        String[] requested = { "run", "all" };
        String[] forwarded = module.commandArguments(requested);
        SimpleAssert.eq("minimal", forwarded[1], "canonical all selects the declared default task");
        SimpleAssert.eq("all", requested[1], "suite alias does not mutate caller arguments");
        SimpleAssert.that(forwarded != requested, "suite alias owns its forwarded array");
        for (String[] unchanged : new String[][] { { "run", "stress" }, { "run", "legacy-HologramSmokeTest" },
            { "status" }, { "run", "all", "unexpected" } })
            SimpleAssert.that(module.commandArguments(unchanged) == unchanged, "other arguments remain untouched");

        java.lang.reflect.Field configured = TestLab.class.getDeclaredField("config");
        java.lang.reflect.Field registered = TestLab.class.getDeclaredField("dimensionRegistered");
        java.lang.reflect.Field activeRuntime = TestLab.class.getDeclaredField("runtime");
        java.lang.reflect.Field activeTask = TestLabRuntime.class.getDeclaredField("task");
        for (java.lang.reflect.Field field : new java.lang.reflect.Field[] { configured, registered, activeRuntime,
            activeTask }) field.setAccessible(true);
        Object previousConfig = configured.get(null), previousRuntime = activeRuntime.get(null);
        boolean previousRegistration = registered.getBoolean(null);
        TestLabConfig config = new TestLabConfig(
            true,
            false,
            1048578,
            1048578,
            4096,
            4096,
            4096,
            80,
            8,
            512,
            5,
            60,
            64,
            512);
        TestLabRuntime runtime = new TestLabRuntime(config);
        TestLabTasks.Task existing = () -> TestLabTasks.WAIT;
        activeTask.set(runtime, existing);
        net.minecraft.command.ICommandSender sender = (net.minecraft.command.ICommandSender) java.lang.reflect.Proxy
            .newProxyInstance(
                TestLabContracts.class.getClassLoader(),
                new Class<?>[] { net.minecraft.command.ICommandSender.class },
                (proxy, method, arguments) -> "canCommandSenderUseCommand".equals(method.getName())
                    ? (Integer) arguments[0] <= 2
                    : null);
        try {
            configured.set(null, config);
            registered.setBoolean(null, true);
            activeRuntime.set(null, runtime);
            boolean reachedRuntime = false;
            try {
                module.execute(sender, requested, "024af89c-6ad9-49ab-95b2-937bd4fd502a");
            } catch (net.minecraft.command.CommandException expected) {
                reachedRuntime = expected.getMessage()
                    .contains("Another lab run is active; stop it first");
            }
            SimpleAssert.that(reachedRuntime, "canonical all passes the real parser and reaches runtime admission");
            SimpleAssert.that(activeTask.get(runtime) == existing, "suite dispatch preserves the active task");
            SimpleAssert.eq("all", requested[1], "request-aware dispatch preserves caller arguments");
            boolean rejectedExtra = false;
            try {
                module.execute(
                    sender,
                    new String[] { "run", "all", "unexpected" },
                    "a6c9de28-c0a1-4cb7-8c44-4cbaf584479e");
            } catch (net.minecraft.command.WrongUsageException expected) {
                rejectedExtra = true;
            }
            SimpleAssert.that(rejectedExtra, "real parser still rejects extra arguments instead of dropping them");
        } finally {
            configured.set(null, previousConfig);
            registered.setBoolean(null, previousRegistration);
            activeRuntime.set(null, previousRuntime);
        }
    }

    public static void main(String[] args) throws Exception {
        int status = 0;
        try {
            if (!MinecraftTestBootstrap.enter(TestLabContracts.class, args)) return;
            TestLabRegression.run();
            com.miaokatze.gtmb.client.hologram.HologramGiantApplyWitnessRegression.run();
            com.miaokatze.gtmb.client.hologram.HologramEbfFixedControlsRegression.run();
            com.miaokatze.gtmb.client.hologram.HologramEbfPreparedStockRegression.run();
            com.miaokatze.gtmb.client.hologram.HologramGiantCrossHistoryRegression.run();
            com.miaokatze.gtmb.client.hologram.HologramGiantIndexedPairRegression.run();
            com.miaokatze.gtmb.client.hologram.HologramLocalSaveTraceRegression.run();
            SimpleAssert.eq(2, new TestLabCommand(null).getRequiredPermissionLevel(), "test operations require OP2");
            java.util.Set<String> ids = new java.util.LinkedHashSet<String>();
            int defaults = 0;
            for (com.miaokatze.miaokatzecore.api.testlab.LabCase entry : TestLabModule.INSTANCE.cases()) {
                SimpleAssert.that(ids.add(entry.id()), "catalog IDs remain unique");
                if (entry.defaultSuite()) defaults++;
                if (entry.id()
                    .startsWith("legacy-"))
                    SimpleAssert.that(!entry.defaultSuite(), "legacy probes never join the default suite");
            }
            SimpleAssert.eq(1, defaults, "minimal is the only default case");
            SimpleAssert.that(
                ids.containsAll(
                    java.util.Arrays.asList(
                        "minimal",
                        "stress",
                        "composite",
                        "native-build",
                        "native-test",
                        "recovery-stage",
                        "recovery-resume",
                        "construction-performance",
                        "reset",
                        "refresh")),
                "all ten existing kinds remain discoverable");
            SimpleAssert.that(!TestLabModule.INSTANCE.ownsWorld(null), "null world never gains ownership");
            verifyNativeDispatch();
            verifyPermissionGate();
            verifyDefaultSuiteDispatch();
            verifyRecoveryGuard();
            com.miaokatze.gtmb.client.hologram.HologramEditorTutorialPlaybackRegression.testLabPreparationIsReadOnly();
            com.miaokatze.gtmb.client.hologram.HologramNativeWidgetDiagnosticsRegression.run();
            TestLabReport evidence = new TestLabReport("contract-run", "minimal", TestLabRegression.config(4096));
            SimpleAssert.that(evidence.data.getBoolean("notNetty"), "common test does not claim network dispatch");
            SimpleAssert.eq(
                "NOT_RUN",
                evidence.data.getCompoundTag("coverage")
                    .getString("render"),
                "no GL evidence fabricated");
            SimpleAssert.that(
                !evidence.data.getCompoundTag("artifact")
                    .getString("codeSource")
                    .isEmpty(),
                "actual loaded code source recorded");
            System.out.println(
                "GTMB testlab contracts PASS: ownership/config/native catalogs, OP2, ten kinds, legacy discovery, artifact/coverage");
        } catch (Throwable failure) {
            failure.printStackTrace(System.err);
            status = 1;
        }
        System.exit(status);
    }
}
