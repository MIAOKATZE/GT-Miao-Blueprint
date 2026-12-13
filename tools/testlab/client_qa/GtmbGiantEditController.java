package miaotest.host;

import static miaotest.host.ClientAccess.call;
import static miaotest.host.ClientAccess.field;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** Lease handshake and terminal readback only. Native input and frame checks stay in the module. */
public final class GtmbGiantEditController {
    private final HostClientQa host;

    public GtmbGiantEditController(HostClientQa host) {
        this.host = host;
        if (!"gtmb".equals(host.module) || !"giant-native-edit".equals(host.profile)
            || !Boolean.getBoolean("gtmb.testlab.giantNativeEdit")) throw new IllegalArgumentException("Explicit giant edit required");
    }

    public void tick() throws Exception {
        if (!host.launchedIntegrated) {
            Object mc = host.mc;
            Object gui = field(mc, "currentScreen|field_71462_r");
            if (gui == null || !(Class.forName("net.minecraft.client.gui.GuiMainMenu").isInstance(gui)
                || "lumien.custommainmenu.gui.GuiCustom".equals(gui.getClass().getName()))) return;
            host.check("giant.no-preexisting-world", field(mc, "theWorld|field_71441_e") == null
                && call(mc, "getIntegratedServer|func_71401_C") == null, "Only start from the title");
            Path requested = Paths.get(System.getProperty("miaotest.host.worldPath"));
            OwnedClientScope.save(requested, requested, host.run);
            host.launchedIntegrated = true;
            System.setProperty("gtmb.testlab.giantNativeEdit.armed", host.run);
            return;
        }
        Path path = host.out.resolve("gtmb-giant-native-edit.json");
        if (!Files.isRegularFile(path)) return;
        JsonObject report = new JsonParser().parse(new String(Files.readAllBytes(path), StandardCharsets.UTF_8)).getAsJsonObject();
        host.result.add("nativeProfile", report);
        host.check("giant.owned", host.run.equals(report.get("runId").getAsString())
            && report.get("sharedLifecycle").getAsBoolean(), "Retain the owned integrated shutdown gate");
        host.check("giant.native-pair-and-inventory", report.get("functionalNativeEditVerified").getAsBoolean()
            && report.get("pairPristine").getAsBoolean() && report.get("actorInventoryUnchanged").getAsBoolean()
            && report.get("loads").getAsJsonArray().size() == 2, "Two actual row opens and final pair readback");
        host.check("giant.host-unload", report.get("readyForHostUnload").getAsBoolean()
            && report.get("cleanupPending").getAsBoolean() && !report.get("worldStopped").getAsBoolean()
            && report.get("materialMetricsScopeRestored").getAsBoolean()
            && Paths.get(System.getProperty("miaotest.host.worldPath")).toRealPath()
                .equals(Paths.get(report.get("ownedSave").getAsString()).toRealPath()),
            "This is a handoff only; require the host's completed integratedLifecycle and menu checks after finish");
        host.check("giant.deadlines", "PASS".equals(report.get("outcome").getAsString()), "20ms first / 200ms complete END");
        host.finish(null);
    }
}
