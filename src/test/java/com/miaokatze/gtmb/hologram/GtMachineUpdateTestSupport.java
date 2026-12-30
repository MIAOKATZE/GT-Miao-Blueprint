// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.hologram;

import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.Map;

import net.minecraft.world.World;

import gregtech.GTMod;
import gregtech.api.threads.RunnableMachineUpdate;
import gregtech.common.GTProxy;

/**
 * Test-only private queue observer distinguishing 2.9.0-2.9.2 static perWorldHandler and 2.9.3+ instance
 * machineUpdates.
 */
final class GtMachineUpdateTestSupport {

    private GtMachineUpdateTestSupport() {}

    static Scope open() throws Exception {
        GTProxy previousProxy = GTMod.proxy;
        boolean replacedProxy = false;
        Object manager = null;
        if (HologramGtMachineUpdates.usesManager()) {
            manager = HologramGtMachineUpdates.currentManagerOrNull();
            if (manager == null) {
                Field unsafeField = TestSupport.field(sun.misc.Unsafe.class, "theUnsafe");
                sun.misc.Unsafe unsafe = (sun.misc.Unsafe) unsafeField.get(null);
                GTProxy proxy = (GTProxy) unsafe.allocateInstance(GTProxy.class);
                Class<?> managerClass = Class.forName("gregtech.api.threads.RunnableUpdateManager");
                manager = managerClass.getDeclaredConstructor()
                    .newInstance();
                Field managerField = TestSupport.field(GTProxy.class, "runnableUpdateManager");
                managerField.set(proxy, manager);
                GTMod.proxy = proxy;
                replacedProxy = true;
            }
        }
        Map<World, RunnableMachineUpdate> handlers = machineQueue(manager);
        Map<World, Object> cables = cableQueue(manager);
        return new Scope(previousProxy, replacedProxy, handlers, cables);
    }

    @SuppressWarnings("unchecked")
    private static Map<World, RunnableMachineUpdate> machineQueue(Object manager) throws Exception {
        if (manager != null) {
            Field field = TestSupport.field(manager.getClass(), "machineUpdates");
            return (Map<World, RunnableMachineUpdate>) field.get(manager);
        }
        Field field = TestSupport.field(RunnableMachineUpdate.class, "perWorldHandler");
        return (Map<World, RunnableMachineUpdate>) field.get(null);
    }

    @SuppressWarnings("unchecked")
    private static Map<World, Object> cableQueue(Object manager) throws Exception {
        if (manager != null) {
            Field field = TestSupport.field(manager.getClass(), "cableUpdates");
            return (Map<World, Object>) field.get(manager);
        }
        Class<?> cableClass = Class.forName("gregtech.api.threads.RunnableCableUpdate");
        Field field = TestSupport.field(cableClass, "perWorldHandler");
        return (Map<World, Object>) field.get(null);
    }

    static final class Scope implements AutoCloseable {

        private final GTProxy previousProxy;
        private final boolean replacedProxy;
        final Map<World, RunnableMachineUpdate> handlers;
        final Map<World, Object> cables;
        private final Map<World, RunnableMachineUpdate> savedHandlers;
        private final Map<World, Object> savedCables;
        private final boolean savedGlobal;
        private final boolean savedThread;

        private Scope(GTProxy previousProxy, boolean replacedProxy, Map<World, RunnableMachineUpdate> handlers,
            Map<World, Object> cables) {
            this.previousProxy = previousProxy;
            this.replacedProxy = replacedProxy;
            this.handlers = handlers;
            this.cables = cables;
            this.savedHandlers = new HashMap<>(handlers);
            this.savedCables = new HashMap<>(cables);
            this.savedGlobal = HologramGtMachineUpdates.isEnabled();
            this.savedThread = HologramGtMachineUpdates.isCurrentThreadEnabled();
            handlers.clear();
            HologramGtMachineUpdates.setEnabled(true);
            HologramGtMachineUpdates.setCurrentThreadEnabled(true);
        }

        @Override
        public void close() {
            handlers.clear();
            handlers.putAll(savedHandlers);
            cables.clear();
            cables.putAll(savedCables);
            HologramGtMachineUpdates.setEnabled(savedGlobal);
            HologramGtMachineUpdates.setCurrentThreadEnabled(savedThread);
            if (replacedProxy) GTMod.proxy = previousProxy;
        }
    }
}
