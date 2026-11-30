// SPDX-License-Identifier: AGPL-3.0-only
// Additional terms: see AGPL-ADDITIONAL-TERMS.md in the project root.
package com.miaokatze.gtmb.hologram;

import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.JarURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.jar.JarFile;

import net.minecraft.nbt.NBTTagCompound;

import com.github.bsideup.jabel.Desugar;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import cpw.mods.fml.common.Loader;
import gregtech.api.metatileentity.BaseMetaTileEntity;

/** Versioned consumption of the public GTSR center status and structure contracts. */
final class HologramOreCenterSiteAccess {

    private static final String CENTER = "com.miaokatze.gtsr.common.machine.orecenter.MTEMineralIntegrationCenter";
    private static final String SOURCE_92 = "94bebbf397f87ce65882302ba9ac268133a3ebb9";
    static final int PORT_LIMIT_92 = 64;

    private enum Contract {
        ORIGINAL,
        PORTS_92
    }

    @Desugar
    record State(int tier, int mask, int ports) {

        int main() {
            return tier + 1;
        }

        int sectorCount() {
            return Integer.bitCount(mask);
        }

        boolean includesPortCount() {
            return ports >= 0;
        }
    }

    private static final ClassValue<Method> STATUS = new ClassValue<Method>() {

        @Override
        protected Method computeValue(Class<?> type) {
            try {
                Method method = type.getMethod("operationStatus");
                if (method.getDeclaringClass() != type || method.getReturnType() != NBTTagCompound.class)
                    throw new IllegalArgumentException("NATIVE_SITE_CENTER_STATUS_SIGNATURE");
                return method;
            } catch (ReflectiveOperationException failure) {
                throw new IllegalArgumentException("NATIVE_SITE_CENTER_STATUS_SIGNATURE", failure);
            }
        }
    };

    private static final ClassValue<Boolean> TAGGED_SOURCE_92 = new ClassValue<Boolean>() {

        @Override
        protected Boolean computeValue(Class<?> type) {
            // Production needs only the tagged source identity. Do not hash a multi-megabyte dependency on open.
            try (var jar = new JarFile(classSource(type), false)) {
                var manifest = jar.getManifest();
                if (manifest == null) return false;
                var attributes = manifest.getMainAttributes();
                return SOURCE_92.equals(attributes.getValue("Miaokatze-Source-Commit"))
                    && "false".equals(attributes.getValue("Miaokatze-Source-Dirty"));
            } catch (IOException unavailable) {
                return false;
            }
        }
    };

    private static final ClassValue<Method> CASING_TEXTURE = new ClassValue<Method>() {

        @Override
        protected Method computeValue(Class<?> type) {
            try {
                Class<?> base = Class.forName(
                    "com.miaokatze.gtsr.common.machine.cluster.MTEClusterUnitBase",
                    false,
                    type.getClassLoader());
                return base.getMethod("tierCasingTextureId", int.class);
            } catch (ReflectiveOperationException failure) {
                throw new IllegalArgumentException("NATIVE_SITE_CENTER_TEXTURE_SIGNATURE", failure);
            }
        }
    };

    private HologramOreCenterSiteAccess() {}

    static boolean supports(Object machine) {
        return machine != null && machine.getClass()
            .getName()
            .equals(CENTER);
    }

    static boolean stablePorts(Object machine) {
        if (!supports(machine)) return false;
        try {
            return reviewedVersion(machine.getClass()) == Contract.PORTS_92;
        } catch (IOException ignored) {
            return false;
        }
    }

    static int casingTexture(Object machine, int tier) throws IOException {
        try {
            return (Integer) CASING_TEXTURE.get(machine.getClass())
                .invoke(null, tier);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            throw new IOException("矿物处理集成中心未提供当前原生外壳纹理。", failure);
        }
    }

    static State read(BaseMetaTileEntity controller) throws IOException {
        Object machine = controller.getMetaTileEntity();
        if (!supports(machine)) throw new IOException("NATIVE_SITE_CENTER_CLASS");
        Contract contract = reviewedVersion(machine.getClass());
        NBTTagCompound status;
        try {
            status = (NBTTagCompound) STATUS.get(machine.getClass())
                .invoke(machine);
        } catch (InvocationTargetException failure) {
            throw new IOException("NATIVE_SITE_CENTER_STATUS_FAILED", failure.getCause());
        } catch (ReflectiveOperationException | RuntimeException failure) {
            throw new IOException("NATIVE_SITE_CENTER_STATUS_UNAVAILABLE", failure);
        }
        if (status == null || !status.hasKey("Tier", 3)
            || !status.hasKey("Sectors", 3)
            || !status.hasKey("Formed", 1)
            || !status.hasKey("CheckingFormation", 1)
            || !status.hasKey("Installed", 3)
            || contract == Contract.PORTS_92 && !status.hasKey("ModuleMigrationPending", 1))
            throw new IOException("NATIVE_SITE_CENTER_FORMATION_UNAVAILABLE");
        if (status.getBoolean("ModuleMigrationPending")) throw new IOException("NATIVE_SITE_CENTER_MODULE_MIGRATION");
        if (status.getBoolean("CheckingFormation")) throw new IOException("NATIVE_SITE_CENTER_FORMATION_CHECKING");
        if (!status.getBoolean("Formed")) throw new IOException("NATIVE_SITE_UNFORMED");
        int tier = status.getInteger("Tier"), mask = status.getInteger("Sectors");
        if (tier < 0 || tier > 3 || mask < 1 || mask > 63 || (mask & (mask + 1)) != 0)
            throw new IOException("NATIVE_SITE_CENTER_NON_PREFIX_OR_UNKNOWN_LAYOUT");
        // Current native construction emits the center and wings, not installed module buildings.
        if (status.getInteger("Installed") != 0) throw new IOException("NATIVE_SITE_CENTER_MODULE_EXTENT_UNSUPPORTED");
        int ports = -1;
        if (contract == Contract.PORTS_92) {
            if (!status.hasKey("Ports", 3) || !status.hasKey("PortLimit", 3)
                || status.getInteger("PortLimit") != PORT_LIMIT_92)
                throw new IOException("NATIVE_SITE_CENTER_PORT_STATUS_UNAVAILABLE");
            ports = status.getInteger("Ports");
            if (ports < 4 || ports > PORT_LIMIT_92) throw new IOException("NATIVE_SITE_CENTER_PORT_COUNT_INVALID");
        }
        return new State(tier, mask, ports);
    }

    private static Contract reviewedVersion(Class<?> type) throws IOException {
        var loaded = Loader.instance()
            .getIndexedModList();
        if (loaded != null && loaded.containsKey("gtsr")) {
            var mod = loaded.get("gtsr");
            Contract contract = reviewedVersion(mod.getVersion());
            if (contract == Contract.PORTS_92 && (mod.getSource() == null || !mod.getSource()
                .getCanonicalFile()
                .equals(classSource(type)))) throw new IOException("NATIVE_SITE_CENTER_SOURCE_MISMATCH");
            return requireTaggedSource(type, contract);
        }
        // Detached fixtures do not run Forge discovery. Read metadata from this actual class's
        // source jar, rather than accepting a similarly named method from an arbitrary classpath.
        var resource = type.getResource("MTEMineralIntegrationCenter.class");
        if (resource == null || !(resource.openConnection() instanceof JarURLConnection connection))
            throw new IOException("NATIVE_SITE_CENTER_SOURCE_UNAVAILABLE");
        connection.setUseCaches(false);
        if (!canonicalSource(connection.getJarFileURL()).equals(classSource(type)))
            throw new IOException("NATIVE_SITE_CENTER_SOURCE_MISMATCH");
        try (var jar = connection.getJarFile()) {
            var entry = jar.getJarEntry("mcmod.info");
            if (entry == null) throw new IOException("NATIVE_SITE_CENTER_SOURCE_VERSION_UNAVAILABLE");
            try (var reader = new InputStreamReader(jar.getInputStream(entry), StandardCharsets.UTF_8)) {
                JsonElement parsed = new JsonParser().parse(reader);
                JsonElement mods = parsed.isJsonObject() ? parsed.getAsJsonObject()
                    .get("modList") : parsed;
                if (mods == null || !mods.isJsonArray())
                    throw new IOException("NATIVE_SITE_CENTER_SOURCE_VERSION_UNAVAILABLE");
                for (JsonElement value : mods.getAsJsonArray()) {
                    if (!value.isJsonObject()) continue;
                    JsonObject metadata = value.getAsJsonObject();
                    if (metadata.has("modid") && "gtsr".equals(
                        metadata.get("modid")
                            .getAsString())) {
                        if (!metadata.has("version"))
                            throw new IOException("NATIVE_SITE_CENTER_SOURCE_VERSION_UNAVAILABLE");
                        return requireTaggedSource(
                            type,
                            reviewedVersion(
                                metadata.get("version")
                                    .getAsString()));
                    }
                }
            } catch (RuntimeException malformed) {
                throw new IOException("NATIVE_SITE_CENTER_SOURCE_VERSION_UNAVAILABLE", malformed);
            }
        }
        throw new IOException("NATIVE_SITE_CENTER_SOURCE_VERSION_UNAVAILABLE");
    }

    private static File classSource(Class<?> type) throws IOException {
        var origin = type.getProtectionDomain()
            .getCodeSource();
        if (origin == null) throw new IOException("NATIVE_SITE_CENTER_SOURCE_UNAVAILABLE");
        URL location = origin.getLocation();
        // LaunchWrapper can name the exact class entry. Normalize its containing jar just as for a Forge file source.
        if (location.openConnection() instanceof JarURLConnection sourceConnection) {
            sourceConnection.setUseCaches(false);
            String entry = sourceConnection.getEntryName();
            if (entry != null && !entry.equals(
                type.getName()
                    .replace('.', '/') + ".class"))
                throw new IOException("NATIVE_SITE_CENTER_SOURCE_MISMATCH");
            location = sourceConnection.getJarFileURL();
        }
        return canonicalSource(location);
    }

    private static File canonicalSource(URL source) throws IOException {
        try {
            return new File(source.toURI()).getCanonicalFile();
        } catch (java.net.URISyntaxException | IllegalArgumentException invalid) {
            throw new IOException("NATIVE_SITE_CENTER_SOURCE_UNAVAILABLE", invalid);
        }
    }

    private static Contract requireTaggedSource(Class<?> type, Contract contract) throws IOException {
        if (contract == Contract.PORTS_92 && !TAGGED_SOURCE_92.get(type))
            throw new IOException("NATIVE_SITE_CENTER_SOURCE_UNREVIEWED_COMMIT");
        return contract;
    }

    private static Contract reviewedVersion(String version) throws IOException {
        if ("2.1.92".equals(version) || "v2.1.92".equals(version)) return Contract.PORTS_92;
        if ("2.1.89".equals(version) || "v2.1.89".equals(version)
            || "2.1.90".equals(version)
            || "v2.1.90".equals(version)) return Contract.ORIGINAL;
        throw new IOException("NATIVE_SITE_CENTER_UNREVIEWED_VERSION");
    }
}
