// SPDX-License-Identifier: LicenseRef-MIAOKATZE-BSD-3-Clause-Additional-Terms
// See LICENSE in the project root for all seven terms.

package com.miaokatze.gtmb.testutil;

/** Real Forge and vanilla registry bootstrap in an isolated class loader. */
public final class MinecraftTestBootstrap {

    private MinecraftTestBootstrap() {}

    public static boolean enter(Class<?> suite, String[] args) throws Exception {
        if (!(suite.getClassLoader() instanceof net.minecraft.launchwrapper.LaunchClassLoader)) {
            String[] paths = System.getProperty("java.class.path")
                .split(java.io.File.pathSeparator);
            java.net.URL[] urls = new java.net.URL[paths.length];
            for (int i = 0; i < paths.length; i++) urls[i] = new java.io.File(paths[i]).toURI()
                .toURL();
            net.minecraft.launchwrapper.LaunchClassLoader loader = new net.minecraft.launchwrapper.LaunchClassLoader(
                urls);
            net.minecraft.launchwrapper.Launch.classLoader = loader;
            net.minecraft.launchwrapper.Launch.minecraftHome = new java.io.File(".");
            Thread.currentThread()
                .setContextClassLoader(loader);
            Class<?> injection = loader.loadClass("cpw.mods.fml.relauncher.FMLInjectionData");
            java.lang.reflect.Method build = injection
                .getDeclaredMethod("build", java.io.File.class, net.minecraft.launchwrapper.LaunchClassLoader.class);
            build.setAccessible(true);
            build.invoke(null, new java.io.File("."), loader);
            Object[] data = (Object[]) injection.getMethod("data")
                .invoke(null);
            loader.loadClass("cpw.mods.fml.common.Loader")
                .getMethod("injectData", Object[].class)
                .invoke(null, new Object[] { data });
            loader.loadClass(suite.getName())
                .getMethod("main", String[].class)
                .invoke(null, new Object[] { args });
            return false;
        }
        java.lang.reflect.Field side = cpw.mods.fml.relauncher.FMLRelaunchLog.class.getDeclaredField("side");
        side.setAccessible(true);
        side.set(null, cpw.mods.fml.relauncher.Side.SERVER);
        java.lang.reflect.Field home = cpw.mods.fml.relauncher.FMLRelaunchLog.class.getDeclaredField("minecraftHome");
        home.setAccessible(true);
        home.set(null, new java.io.File("."));
        net.minecraft.init.Bootstrap.func_151354_b();
        return true;
    }
}
