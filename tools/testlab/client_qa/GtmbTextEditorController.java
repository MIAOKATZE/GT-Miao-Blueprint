package miaotest.host;

import static miaotest.host.ClientAccess.call;
import static miaotest.host.ClientAccess.field;

import java.nio.file.Path;
import java.nio.file.Paths;

import com.google.gson.JsonObject;

/** Launches the project text-editor probe in the shared host's marker-owned integrated save. */
public final class GtmbTextEditorController {

    private final HostClientQa host;
    private Object probe;

    public GtmbTextEditorController(HostClientQa host) {
        this.host = host;
        if (!"gtmb".equals(host.module) || !"text-editor-v8".equals(host.profile))
            throw new IllegalArgumentException("The GTMB text editor requires its explicit native client profile");
    }

    @SuppressWarnings({ "rawtypes", "unchecked" })
    public void tick() throws Exception {
        Object mc = host.mc;
        if (!host.launchedIntegrated) {
            Object menu = field(mc, "currentScreen|field_71462_r");
            if (menu == null || !(Class.forName("net.minecraft.client.gui.GuiMainMenu").isInstance(menu)
                || "lumien.custommainmenu.gui.GuiCustom".equals(menu.getClass().getName()))) return;
            host.check("world.no-preexisting-client-world", field(mc, "theWorld|field_71441_e") == null
                && call(mc, "getIntegratedServer|func_71401_C") == null, "Never replace an existing world");
            Path save = Paths.get(System.getProperty("miaotest.host.worldPath"));
            OwnedClientScope.save(save, save, host.run);
            Class<?> settings = Class.forName("net.minecraft.world.WorldSettings");
            Class<?> gameType = Class.forName("net.minecraft.world.WorldSettings$GameType");
            Class<?> worldType = Class.forName("net.minecraft.world.WorldType");
            Object world = settings.getConstructor(long.class, gameType, boolean.class, boolean.class, worldType)
                .newInstance(61312138L, Enum.valueOf((Class) gameType, "SURVIVAL"), false, false,
                    field(worldType, "FLAT|field_77138_c"));
            host.launchedIntegrated = true;
            call(mc, "launchIntegratedServer|func_71371_a", host.world, "Owned GTMB text-editor QA", world);
            return;
        }
        if (probe == null) {
            Object player = field(mc, "thePlayer|field_71439_g");
            if (player == null || host.integratedServer == null || ((Number) field(player, "ticksExisted|field_70173_aa")).intValue() < 60)
                return;
            host.ownedSave(call(host.integratedServer, "worldServerForDimension|func_71218_a", 0));
            Class<?> type = Class.forName("com.miaokatze.gtmb.client.hologram.HologramTextEditorPilotProbe");
            probe = type.getConstructor(Path.class, String.class).newInstance(host.out, host.run);
        }
        call(probe, "tick");
        if (!Boolean.TRUE.equals(call(probe, "done"))) return;
        JsonObject report = (JsonObject) call(probe, "report");
        host.result.add("nativeProfile", report);
        Throwable failure = (Throwable) call(probe, "failure");
        if (failure == null) {
            host.check("gtmb.text-editor-cancel", proved(report, "cancelReturnedToSameBlueprintWithoutWrite"),
                "The native editor returned to the same blueprint without writing an attachment");
            host.check("gtmb.text-editor-confirm", proved(report, "confirmedIntoNativePlacement"),
                "Text, shape and material reached the native placement preview");
            host.check("gtmb.text-editor-placement-cancel", proved(report, "cancelledPlacementWithoutWrite"),
                "Canceling placement left the source blueprint revision intact");
        }
        host.finish(failure);
    }

    private static boolean proved(JsonObject report, String key) {
        return report.has(key) && report.get(key).getAsBoolean();
    }
}
