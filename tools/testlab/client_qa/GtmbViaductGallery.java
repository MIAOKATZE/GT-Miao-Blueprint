package miaotest.host;

import static miaotest.host.ClientAccess.call;
import static miaotest.host.ClientAccess.field;
import static miaotest.host.GtmbViaductSite.*;

import java.awt.image.BufferedImage;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.LongConsumer;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;
import org.lwjgl.opengl.GL11;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import cpw.mods.fml.common.FMLCommonHandler;
import cpw.mods.fml.common.eventhandler.EventPriority;
import cpw.mods.fml.common.eventhandler.SubscribeEvent;
import cpw.mods.fml.common.gameevent.TickEvent;
import net.minecraftforge.client.event.RenderWorldLastEvent;
import net.minecraftforge.common.MinecraftForge;

/** In-world native GTMB projection and construction witness. No display capture or desktop input. */
public final class GtmbViaductGallery {
    private final HostClientQa host;
    private final GtmbViaductSite site;
    private final boolean iso;
    private Object isoProbe, editorProbe;
    private final String fieldMode;
    private volatile Object fieldProbe;
    private LongConsumer fieldTiming;
    private String fieldShot;
    private final List<String> fieldShots=new ArrayList<String>();
    private static final long FIELD_RAW_LIMIT=1280L*720*4*900; // fixed registered client, existing 900-frame ceiling
    private final List<Long> framesNs=new ArrayList<Long>();
    private static final String[] FLIGHT={"rise","settled","descent","exit"};
    private static final String[] NAVIGATION={"zoom","rotate","pan","focus","standard","overhead","plane","lift","nudge"};
    private static final String[] PANEL={"expanded","collapsed","docked","top","unlocked","raised","hover","locked","materials","back"};
    private static final String[] ADJUST={"selected","axis-x","axis-y","axis-z","cancelled","undo","redo","copied","paste","pair","grouped","moved-group","returned-group","ungrouped","single","chunk-center","chunk-crossing","undo-crossing","step-ten","undo-step","restored-anchor","adjust-return"};
    private static final String[] REPEAT={"repeat-review","repeat-modal-cancelled","repeat-modal-reopened","repeat-hidden","repeat-visible"};
    private static final String[] EDITOR={"rail","channels","coil","channel-list","workbench","lessons","lesson-intro","lesson-next","editor-return"};
    private static final String[] HATCH_BATCH={"batch-selection","batch-conflict","batch-confirm","batch-applied","batch-readback"};
    private static final String[] CONTROLLER={"ebf-before","ebf-review-before-cancel","ebf-modal-cancelled","ebf-review","ebf-completed","ebf-repeat","ebf-new-lock","ebf-review-again","ebf-exhausted"};
    private JsonObject clip;
    private String film;
    private FileChannel recording;
    private ByteBuffer pixels;
    private int width,height,texture,denseFrames;
    private long nextFrame,openAfter,frameInterval;
    private boolean reviewOpen;
    private int privateFocusReturns, materialRenderTicks, materialWorldTicks, materialUiTicks;
    private String materialStartOwner, lastMaterialFrame;
    private JsonArray materialTransitions;
    private final JsonArray photos = new JsonArray();
    private Object preview, oldHud, oldFov, oldClouds, oldDistance;
    private int index, settle, renders, surveyTicks;
    private boolean attached;
    private final boolean hatchEdit = "hatches".equals(System.getenv("GTMB_TESTLAB_ISO_EDITOR_ONLY"));
    private volatile Object cutawayProbe;
    private final boolean cutaway = "cutaway".equals(System.getenv("GTMB_TESTLAB_ISO_EDITOR_ONLY"));
    private final boolean motion = cutaway && "1".equals(System.getenv("GTMB_TESTLAB_MOTION"));
    private int motionClips;
    private final boolean editorOnly = cutaway || hatchEdit || "1".equals(System.getenv("GTMB_TESTLAB_ISO_EDITOR_ONLY"));

    public GtmbViaductGallery(HostClientQa qa) {
        host=qa;
        iso="iso-projection".equals(host.profile);
        fieldMode=iso?System.getProperty("gtmb.testlab.field5d",""):"";
        require(!editorOnly || iso && fieldMode.isEmpty() && !"1".equals(System.getenv("GTMB_TESTLAB_ISO_SITE_ONLY")),
            "Select one ISO chapter");
        require(fieldMode.isEmpty() || ("capture".equals(fieldMode) || "timing".equals(fieldMode))
            && !"1".equals(System.getenv("GTMB_TESTLAB_ISO_SITE_ONLY")), "Invalid 5D mode");
        require("gtmb".equals(host.module) && (iso || "viaduct-showcase".equals(host.profile)) && host.ownedIntegrated(),
            "Only the registered integrated viaduct gallery may enter this driver");
        site=new GtmbViaductSite(host,editorOnly);
    }

    @SuppressWarnings({"unchecked","rawtypes"})
    private void launch() throws Exception {
        Object mc=host.mc, menu=field(mc,"currentScreen|field_71462_r");
        if(menu==null || !(type("net.minecraft.client.gui.GuiMainMenu").isInstance(menu)
            || "lumien.custommainmenu.gui.GuiCustom".equals(menu.getClass().getName())))return;
        host.check("gallery.empty-client",field(mc,"theWorld|field_71441_e")==null
            && call(mc,"getIntegratedServer|func_71401_C")==null,"Do not replace an existing world");
        Path save=Paths.get(System.getProperty("miaotest.host.worldPath"));
        OwnedClientScope.save(save,save,host.run);
        Class<?> mode=type("net.minecraft.world.WorldSettings$GameType"),terrain=type("net.minecraft.world.WorldType");
        Object settings=type("net.minecraft.world.WorldSettings").getConstructor(long.class,mode,boolean.class,boolean.class,terrain)
            .newInstance(61312138L,Enum.valueOf((Class)mode,"SURVIVAL"),false,false,field(terrain,"FLAT|field_77138_c"));
        host.launchedIntegrated=true;
        call(mc,"launchIntegratedServer|func_71371_a",host.world,"Owned GTMB viaduct gallery",settings);
    }

    public void tick() throws Exception {
        if(!host.launchedIntegrated){launch();return;}
        Object mc=host.mc, player=field(mc,"thePlayer|field_71439_g"), world=field(mc,"theWorld|field_71441_e");
        if(!attached) {
            if(world==null || player==null || host.integratedServer==null || field(mc,"currentScreen|field_71462_r")!=null)return;
            host.check("gallery.play",call(mc,"getIntegratedServer|func_71401_C")==host.integratedServer
                && call(mc,"getNetHandler|func_147114_u")!=null,"Actual integrated connection");
            host.ownedSave(call(host.integratedServer,"worldServerForDimension|func_71218_a",0));
            Object settings=field(mc,"gameSettings|field_71474_y");
            oldHud=field(settings,"hideGUI|field_74319_N");oldFov=field(settings,"fovSetting|field_74334_X");
            oldClouds=field(settings,"clouds|field_74345_l");
            set(settings,"hideGUI|field_74319_N",true);set(settings,"fovSetting|field_74334_X",iso ? 82f : 46f);
            if(iso) {
                oldDistance=field(settings,"renderDistanceChunks|field_151451_c");
                set(settings,"renderDistanceChunks|field_151451_c",14);
            }
            set(settings,"clouds|field_74345_l",false);
            MinecraftForge.EVENT_BUS.register(this);
            FMLCommonHandler.instance().bus().register(this);attached=true;return;
        }
        if(site.restored) {
            Throwable error=site.failure; cleanup();
            host.result.add("bridgeBill",host.gson.toJsonTree(site.bill));
            host.result.add("placementLedger",site.ledger);
            host.result.add("frames",photos);
            if(error==null && !iso)host.check("gallery.native-build",photos.size()==SHOTS.length && site.ledger.size()==SHOTS.length,
                "Client projection of fixed blueprint + actual survival placement kernel. No claim about GUI commands, throughput or automation.");
            host.finish(error);return;
        }
        // The respawn packet resets the active slot. Equip only after the client has joined the new world.
        if(editorOnly && !site.plotReady && player!=null && world!=null && site.atPlot(player)
            && field(mc,"currentScreen|field_71462_r")==null)site.plotReady=true;
        if(site.stop || site.ready!=index || world==null || player==null)return;
        try {
            if(editorOnly && editorProbe==null && (!site.atPlot(player) || ++settle<60))return;
            if(!fieldMode.isEmpty()) { fieldTick(); return; }
            if(editorProbe!=null) { editorTick(); return; }
            if(iso && index==0 && (editorOnly || "1".equals(System.getenv("GTMB_TESTLAB_ISO_SITE_ONLY")))) {
                Object settings=field(host.mc,"gameSettings|field_71474_y");
                set(settings,"hideGUI|field_74319_N",false);
                if(!Boolean.TRUE.equals(call(type(CLIENT+"HologramClient"),"projectorWorld")))return;
                JsonObject editor=new JsonObject();host.result.add("editor",editor);
                if(cutaway) {
                    editorProbe=ctor(CLIENT+"HologramCutawayProbe",JsonObject.class,editor);
                    cutawayProbe=editorProbe;
                } else editorProbe=ctor(CLIENT+"HologramIsoEditorProbe",JsonObject.class,editor);
                if(editorOnly) {
                    call(field(host.mc,"guiAchievement|field_71458_u"),"clearAchievements|func_146257_b");
                    return;
                }
                call(editorProbe,"beginPhysicalOnly");
                beginFilm("iso-site-controller");
                JsonObject physical=editor.getAsJsonObject("physicalSite");
                clip.add("pointer",physical.get("pointer"));clip.add("physicalSite",physical);
                return;
            }
            if(field(mc,"currentScreen|field_71462_r")!=null && !"iso-panel".equals(film) && !"iso-repeat".equals(film))return;
            if(iso) { isoTick(); return; }
            if(++settle==1 && index==0) preview=projection();
            // Let the vanilla first-inventory notification leave before capturing either language.
            if(settle<(index==0?450:index==5?50:45))return;
            boolean front=index==5;
            require(Math.abs(((Number)field(player,"posX|field_70165_t")).doubleValue()-(X+(front?13.5:28.5)))<.1
                && Math.abs(((Number)field(player,"posZ|field_70161_v")).doubleValue()-(Z+(front?34.5:32.5)))<.1,
                "Camera did not reach the surveyed position");
            int seen=0;
            for(Cell cell:site.cells) {
                if(!Boolean.TRUE.equals(call(world,"isAirBlock|func_147437_c",cell.x,cell.y,cell.z)))seen++;
            }
            if(seen!=MARKS[index] && settle<180)return;
            require(seen==MARKS[index],"Client world contains "+seen+" of "+MARKS[index]+" paid blocks");
            capture(seen);
            if(preview!=null){call(type(CLIENT+"HologramRenderer"),"releaseWorldFor",preview);preview=null;}
            settle=0;
            if(++index==SHOTS.length)site.stop=true;
            else site.requested=index;
        }catch(Throwable t){fail(t);}
    }

    /** Separate opt-in chapter. The old ISO sequence and film names are never entered. */
    private void fieldTick() throws Exception {
        boolean capture="capture".equals(fieldMode);
        if(fieldProbe==null) {
            Object settings=field(host.mc,"gameSettings|field_71474_y");
            set(settings,"hideGUI|field_74319_N",false);
            restoreIsoDistance(settings);
            if(++settle<300)return; // same real scene/chunk warmup as the original ISO gallery
            require(settle<1200,"5D street chunks/projector did not reach the client");
            if(!Boolean.TRUE.equals(call(type(CLIENT+"HologramIsoProjectionProbe"),"streetsReady",X,Y,Z))
                || !Boolean.TRUE.equals(call(type(CLIENT+"HologramClient"),"projectorWorld")))return;
            call(field(host.mc,"guiAchievement|field_71458_u"),"clearAchievements|func_146257_b");
            JsonObject log=new JsonObject();host.result.add("field5d",log);
            fieldProbe=ctor(CLIENT+"HologramFieldProbe",JsonObject.class,log,Path.class,host.out);
            if(capture){beginFilm("field-5d");clip.addProperty("runId",host.run);}
            else fieldTiming=(LongConsumer)call(fieldProbe,"timingObserver");
            return;
        }
        if(capture && (framesNs.isEmpty() || fieldShot!=null))return;
        int latest=capture?framesNs.size()-1:-1;
        long latestNs=capture?framesNs.get(latest):0L;
        String shot=(String)call(fieldProbe,"advance",latest,latestNs);
        if(shot==null)return;
        if("done".equals(shot)){
            call(fieldProbe,"finish",capture?framesNs.size():0);
            if(capture)finishFilm(fieldShots.toArray(new String[0]));
            host.check("gallery.field5d",true,"5D probe reached its postconditions and recovered actors/site; old ISO regression not run.");
            site.stop=true;
        }else if(capture){
            require(!fieldShots.contains(shot),"Duplicate field milestone "+shot);
            fieldShots.add(shot);fieldShot=shot; // bind to the next actual frame, never the previous capture
        }
    }

    private void restoreIsoDistance(Object settings) throws Exception {
        int distance=n(field(settings,"renderDistanceChunks|field_151451_c"));
        if(distance!=14) {
            // A delayed options reload after joining can undo the initial render distance.
            set(settings,"renderDistanceChunks|field_151451_c",14);
            set(settings,"fovSetting|field_74334_X",82f);
            set(settings,"clouds|field_74345_l",false);
            call(settings,"sendSettingsToServer|func_82879_c");
            call(field(host.mc,"renderGlobal|field_71438_f"),"loadRenderers|func_72712_a");
            System.out.println("GTMB_ISO render distance restored from "+distance+" to 14");
        }
    }

    private void isoTick() throws Exception {
        Object settings=field(host.mc,"gameSettings|field_71474_y");
        restoreIsoDistance(settings);
        if(settle==220)call(field(host.mc,"guiAchievement|field_71458_u"),"clearAchievements|func_146257_b");
        if(++settle<300)return;
        if(isoProbe==null) {
            require(settle<1200,"Street chunks did not reach the client");
            if(!Boolean.TRUE.equals(call(type(CLIENT+"HologramIsoProjectionProbe"),"streetsReady",X,Y,Z)))return;
            // Dismiss vanilla's persistent first-inventory tutorial on this disposable actor.
            call(field(host.mc,"guiAchievement|field_71458_u"),"clearAchievements|func_146257_b");
            JsonObject observations=new JsonObject();
            host.result.add("iso",observations);
            isoProbe=ctor(CLIENT+"HologramIsoProjectionProbe",JsonObject.class,observations);
            host.captureFramebuffer("iso-empty.png");
            photo("iso-empty.png");
            call(isoProbe,"survey",X,Y,Z);
            return;
        }
        if(++surveyTicks<60)return;
        if(surveyTicks==60) {
            call(isoProbe,"verifySurvey");
            host.captureFramebuffer("iso-empty-aerial.png");
            photo("iso-empty-aerial.png");
            call(isoProbe,"close");
            return;
        }
        if(surveyTicks<80)return;
        if(surveyTicks==80)call(isoProbe,"start",host.out,X,Y,Z);
        if(recording!=null && System.nanoTime()<openAfter)return;
        String shot=(String)call(isoProbe,"advance");
        if(shot==null)return;
        if("panel".equals(shot)) {
            beginFilm("iso-panel");
            return;
        }
        if("panelDone".equals(shot)) {
            clip.add("pointer",host.result.getAsJsonObject("iso").getAsJsonObject("panel").get("pointer"));
            finishFilm(PANEL);
            return;
        }
        if("adjust".equals(shot)) {
            beginFilm("iso-adjust");
            return;
        }
        if("adjustDone".equals(shot)) {
            clip.add("pointer",host.result.getAsJsonObject("iso").getAsJsonObject("adjust").get("pointer"));
            finishFilm(ADJUST);
            return;
        }
        if("repeat".equals(shot)) {
            beginFilm("iso-repeat");
            return;
        }
        if("repeatDone".equals(shot)) {
            JsonObject repeated=host.result.getAsJsonObject("iso").getAsJsonObject("isoRepeat");
            clip.add("pointer",repeated.get("pointer"));
            finishFilm(REPEAT);
            host.check("gallery.saved-material-only",materialFilmWitnessed()
                && repeated.get("materialOnlyWorld").getAsBoolean()
                && repeated.get("cancelKeptLockedTargetAndCamera").getAsBoolean(),
                "Saved blueprint: the entire render interval stayed world or materials; cancellation retained the target and camera.");
            return;
        }
        if("navigation".equals(shot)) {
            beginFilm("iso-navigation");
            return;
        }
        if("navigated".equals(shot)) {
            clip.add("pointer",host.result.getAsJsonObject("iso").get("pointer"));
            finishFilm(NAVIGATION);
            return;
        }
        if("recorded".equals(shot)) {
            set(settings,"hideGUI|field_74319_N",false);
            clip.addProperty("exit",framesNs.size()-1);
            finishFilm(FLIGHT);
            return;
        }
        if("done".equals(shot)) {
            call(isoProbe,"close");
            isoProbe=null;
            archiveNativePair();
            host.check("gallery.iso",photos.size()==3+FLIGHT.length+NAVIGATION.length+PANEL.length+ADJUST.length+REPEAT.length && site.ledger.size()==1,
                "Empty plot, furnace, round-trip ISO cathedral showcase, navigation, dock, material review and axis adjustments. Repeat uses an isolated one-cell fixture after discarding the cathedral.");
            JsonObject editor=new JsonObject();
            host.result.add("editor",editor);
            editorProbe=ctor(CLIENT+"HologramIsoEditorProbe",JsonObject.class,editor);
            return;
        }
        if(recording!=null) {
            require(!framesNs.isEmpty(),"No recorded frames");
            clip.addProperty(shot,framesNs.size()-1);
            return;
        }
        require("before".equals(shot),"Unexpected ISO milestone: "+shot);
        host.captureFramebuffer("iso-before.png");
        photo("iso-before.png");
        beginFilm("iso");
        openAfter=System.nanoTime()+900000000L;
    }

    private void editorTick() throws Exception {
        if(heldStep!=0) { heldTick(); return; }
        String shot=(String)call(editorProbe,"advance");
        if(shot==null)return;
        if(cutaway) {
            if(motion && shot.startsWith("roll-")) {
                require(recording==null && shot.matches("roll-[a-z0-9][a-z0-9-]{0,47}"),"Invalid motion film: "+shot);
                beginFilm("motion-"+shot.substring(5));
                clip.addProperty("runId",host.run);
            } else if(motion && "cut".equals(shot)) {
                require(recording!=null && framesNs.size()>1,"Missing motion frames");
                finishFilm(new String[0]);
                motionClips++;
            } else if("done".equals(shot)) {
                if(motion) require(recording==null && motionClips>0,"Incomplete motion recording");
                else verifyCutawayTextures();
                host.check("gallery.cutaway",host.result.getAsJsonObject("editor").get("verified").getAsBoolean(),
                    motion?"Player movement and camera rotation in recorded cutaway scenes":
                        "Player occlusion, settings, independent layer selection and mesh reuse");
                site.stop=true;
            } else {
                String path="cutaway-"+shot+".png";
                host.captureFramebuffer(path);
                photo(path);
            }
            return;
        }
        if("editor".equals(shot)) {
            beginFilm("iso-editor");
            clip.add("pointer",host.result.getAsJsonObject("editor").get("pointer"));
        } else if("editorDone".equals(shot)) {
            int before=photos.size();
            finishFilm(EDITOR);
            host.check("gallery.editor",photos.size()==before+EDITOR.length && site.ledger.size()==1,
                "Carried EBF channel list, coil choices, back, ISO lesson and Escape. No edit or placement requested.");
            if(editorOnly && !hatchEdit) {
                site.stop=true;
                return;
            }
            beginFilm("iso-hatch-batch");
            clip.add("pointer",host.result.getAsJsonObject("editor").getAsJsonObject("hatchBatch").get("pointer"));
        } else if("batchDone".equals(shot)) {
            int before=photos.size();
            finishFilm(HATCH_BATCH);
            host.check("gallery.ebf-hatch-batch",photos.size()==before+HATCH_BATCH.length
                && host.result.getAsJsonObject("editor").getAsJsonObject("hatchBatch").get("verified").getAsBoolean(),
                "Carried EBF batch edit, rejected mixed selection, retained native hatch facings and fresh plan readback.");
        } else if("worldEdit".equals(shot)) {
            beginFilm("iso-world-edit");
            clip.add("pointer",host.result.getAsJsonObject("editor").getAsJsonObject("worldEdit").get("pointer"));
        } else if("worldDone".equals(shot)) {
            finishFilm(new String[]{"world-selected","world-facing","world-updated"});
            host.check("gallery.world-edit",host.result.getAsJsonObject("editor").getAsJsonObject("worldEdit").get("replayedInPlace").getAsBoolean(),
                "ISO clicked a visible hatch, changed its facing and replayed the EBF at the same pose.");
            if(hatchEdit)startHeld();
        } else if("controllerBuild".equals(shot)) {
            beginFilm("iso-controller-build");
            JsonObject build=host.result.getAsJsonObject("editor").getAsJsonObject("controllerBuild");
            clip.add("pointer",build.get("pointer"));
            clip.add("clicks",build.get("clicks"));
            clip.add("controllerBuild",build);
        } else if("controllerDone".equals(shot)) {
            int before=photos.size();
            JsonObject build=host.result.getAsJsonObject("editor").getAsJsonObject("controllerBuild");
            finishFilm(CONTROLLER);
            host.check("gallery.controller-build",photos.size()==before+CONTROLLER.length
                && build.get("restoredServerAir").getAsBoolean() && materialFilmWitnessed()
                && build.get("materialOnlyWorld").getAsBoolean() && build.get("cancelKeptLockedTargetAndCamera").getAsBoolean(),
                "Two real survival EBFs in ISO, materials only at every render, cancellation/reopen, manual repeat, world and inventory readback.");
            beginFilm("ebf-first-person-quick");
            clip.add("pointer",build.get("pointer"));
            clip.add("clicks",build.get("clicks"));
            clip.add("controllerBuild",build);
        } else if("controllerQuickDone".equals(shot)) {
            JsonObject build=host.result.getAsJsonObject("editor").getAsJsonObject("controllerBuild");
            finishFilm(new String[]{"ebf-quick-before","ebf-quick","ebf-quick-paid"});
            host.check("gallery.controller-quick",build.get("restoredQuickAir").getAsBoolean(),
                "Fresh first-person registered-controller declaration, real Alt+right and positive paid settlement; not an ISO shortcut.");
            beginFilm("iso-site-controller");
            JsonObject physical=host.result.getAsJsonObject("editor").getAsJsonObject("physicalSite");
            clip.add("pointer",physical.get("pointer"));
            clip.add("physicalSite",physical);
        } else if("physicalDone".equals(shot)) {
            finishFilm(new String[]{"site-picked","site-readonly","site-return","site-invalid","site-channel","site-group-applied","site-cell","site-facing","site-difference","site-overview-wide","site-near","site-oblique","site-compact","site-review","site-confirm","site-receipt","site-built",
                "site-B-baseline-quote","site-tip-channel","site-tip-hatch","site-facing-counterexample","site-A-unpaid-difference",
                "site-tip-real-impact","site-A-switch-guard","site-A-unpaid-leave","site-B-after","site-tip-new-target",
                "site-B-after-quote","site-pair-unpaid","site-modal-before","site-modal-first-open","site-modal-masked",
                "site-modal-cancel","site-modal-cancelled-world","site-modal-reopened"});
            JsonObject physical=host.result.getAsJsonObject("editor").getAsJsonObject("physicalSite");
            host.check("gallery.physical-controller",physical.get("cameraHeld").getAsBoolean()
                && !physical.getAsJsonObject("permissionDenied").get("serverAllowEdit").getAsBoolean()
                && physical.getAsJsonObject("restoration").get("originalSurvival").getAsBoolean()
                && physical.getAsJsonObject("restoration").get("anchorAir").getAsBoolean()
                && physical.getAsJsonObject("restoration").get("anchorBAir").getAsBoolean(),
                "Existing EBFs, actual ISO mouse and dock/MUI actions, no carried EBF, native survival payment and world readback.");
            host.check("gallery.physical-site-isolation",physical.get("pairAndInventoryUnchanged").getAsBoolean()
                && physical.get("inFlightDraftRetired").getAsBoolean()
                && physical.get("noEntryAfterUnpaidApply").getAsBoolean()
                && physical.get("BBaselinePlan").equals(physical.get("BAfterPlan"))
                && physical.get("BBaselineQuote").equals(physical.get("BAfterQuote")),
                "Abandon A's native edits; B plan and quote, both bare controllers and every inventory slot unchanged.");
            host.check("gallery.physical-site-hatch-intent",physical.getAsJsonObject("hatchNegative")
                .get("rejectedByIntendedFacingOracle").getAsBoolean()
                && physical.get("intendedHatch").equals(physical.get("paidPlanHatch"))
                && physical.get("intendedHatch").equals(physical.getAsJsonObject("paidWorld").get("actualHatch"))
                && physical.get("differenceFromUntouchedChannel").equals(physical.get("differenceFromHatch"))
                && physical.get("differenceFromHatch").equals(physical.get("differenceNewTarget"))
                && !physical.get("differenceNewTarget").equals(physical.get("differenceRealImpact")),
                "Independent world facing/negative oracle and fresh tab/target tooltips.");
            host.check("gallery.iso-modal-only",materialFilmWitnessed() && physical.get("modalWorldInputMasked").getAsBoolean()
                && physical.get("cancelKeptSitePlanAndCamera").getAsBoolean()
                && physical.get("singleNativeRequestAfterTwoClicks").getAsBoolean()
                && physical.get("paidReturnedToSameIsoCameraAndRetiredSite").getAsBoolean()
                && physical.getAsJsonArray("mountedMaterialPanels").size()==2
                && physical.get("beforePayment").equals(physical.get("AAfterQuoteCancel")),
                "Only an invisible host and original materials panel; same world and target after cancel, exactly one admitted request.");
            site.stop=true;
        } else {
            require(recording!=null && !framesNs.isEmpty(),"Missing editor film");
            clip.addProperty(shot,framesNs.size()-1);
        }
    }

    // Same locked camera on the registered 1280 x 720 client. Measure wood grain over a plain floor,
    // unaffected bricks and the projection top over asphalt. Differences remove broad changes in illumination.
    private void verifyCutawayTextures() throws Exception {
        Path folder=host.out.resolve("screenshots");
        BufferedImage solid=ImageIO.read(folder.resolve("cutaway-house-solid.png").toFile());
        BufferedImage fade=ImageIO.read(folder.resolve("cutaway-house-fade.png").toFile());
        // A flat, untextured part of the road beneath the removed stone. A coplanar underside
        // used to leak through in broken one-pixel stripes, including with local fading off.
        for(String scene:new String[]{"mountain-clear","combined"}) {
            BufferedImage ground=ImageIO.read(folder.resolve("cutaway-"+scene+".png").toFile());
            int leaks=0;
            for(int y=185;y<267;y++)for(int x=130;x<325;x++) {
                int here=ground.getRGB(x,y)>>8&255;
                int up=here-(ground.getRGB(x,y-1)>>8&255);
                int down=here-(ground.getRGB(x,y+1)>>8&255);
                if(up*down>0 && Math.min(Math.abs(up),Math.abs(down))>12)leaks++;
            }
            host.result.getAsJsonObject("editor").addProperty(scene+"Leaks",leaks);
            host.check("gallery.cutaway."+scene+".seam",leaks==0,"Unexpected isolated pixels under cut "+leaks);
        }
        texture("roof",solid,fade,584,246,695,327,.16,.62,.64);
        texture("bricks",solid,fade,814,105,927,180,.8,1.2,.9);
        texture("upper",ImageIO.read(folder.resolve("cutaway-blueprint-all.png").toFile()),
            ImageIO.read(folder.resolve("cutaway-blueprint-fade.png").toFile()),432,124,564,218,.09,.45,.4);
    }

    private static int edge(BufferedImage frame,int x,int y) {
        return (frame.getRGB(x,y)>>8&255)-(frame.getRGB(x+1,y)>>8&255);
    }

    private void texture(String id,BufferedImage before,BufferedImage after,int x0,int y0,int x1,int y1,
        double min,double max,double threshold) {
        require(before.getWidth()==1280 && before.getHeight()==720
            && after.getWidth()==1280 && after.getHeight()==720,"Unexpected cutaway fixture resolution");
        double xx=0,xy=0,yy=0;
        for(int y=y0;y<y1;y++)for(int x=x0;x<x1;x++) {
            int a=edge(before,x,y), b=edge(after,x,y);
            xx+=a*a;xy+=a*b;yy+=b*b;
        }
        double gain=xx==0?0:xy/xx, correlation=xx*yy==0?0:xy/Math.sqrt(xx*yy);
        JsonObject row=new JsonObject();
        row.addProperty("gain",gain);row.addProperty("correlation",correlation);
        host.result.getAsJsonObject("editor").add(id+"Texture",row);
        host.check("gallery.cutaway."+id,gain>=min && gain<=max && correlation>=threshold,
            "Retained texture contrast and alignment "+id+" "+row);
    }

    private int heldStep, toolSlot;
    private long heldSince;
    private Object placement, beforeHeld, hatchModel;
    private int hx,hy,hz,inspectionTurns;

    private void heldNext() {
        heldSince=System.nanoTime();
        System.out.println("GTMB held hatch step "+(++heldStep));
    }

    private void startHeld() throws Exception {
        Object probe=field(editorProbe,"world"), cell=field(probe,"hatch");
        placement=field(probe,"local");
        call(field(probe,"panel"),"finish");
        call(field(probe,"camera"),"close");
        beforeHeld=call(placement,"display");
        int[] pivot=(int[])call(placement,"pivot"), at=(int[])call(placement,"anchor");
        hx=n(field(cell,"dx"));hy=n(field(cell,"dy"));hz=n(field(cell,"dz"));
        int[] d=(int[])call(call(placement,"previewPose"),"apply",hx-pivot[0],hy-pivot[1],hz-pivot[2]);
        int[] normal=(int[])call(call(placement,"previewPose"),"apply",0,0,1);
        hatchModel=field(field(editorProbe,"batch"),"oldModel");
        double yaw=Math.toDegrees(Math.atan2(normal[0],-normal[2]));
        site.requestHatch(call(hatchModel,"copy|func_77946_l"),at[0]+d[0]+.5+normal[0]*4.25,
            at[1]+d[1],at[2]+d[2]+.5+normal[2]*4.25,(float)yaw,(float)Math.toDegrees(Math.atan2(.96,4.25)));
        heldNext();
    }

    private void heldTick() throws Exception {
        long ms=(System.nanoTime()-heldSince)/1000000;
        require(ms<12000,"No held hatch progress at "+heldStep);
        Object mc=host.mc, actor=field(mc,"thePlayer|field_71439_g"), bag=field(actor,"inventory|field_71071_by");
        Class<?> input=type(CLIENT+"HologramProjectionInput");
        if(heldStep==1) {
            if(site.hatchSlot<0 || ms<900 || call(bag,"getStackInSlot|func_70301_a",site.hatchSlot)==null)return;
            toolSlot=n(field(bag,"currentItem|field_70461_c"));
            call(type(CLIENT+"HologramIsoProjectionProbe"),"editFocus",true);
            set(field(mc,"gameSettings|field_71474_y"),"fovSetting|field_74334_X",96f);
            beginFilm("held-hatch");
            heldNext();
        } else if(heldStep==2 && ms>1800) {
            set(bag,"currentItem|field_70461_c",site.hatchSlot);
            clip.addProperty("equipped",framesNs.size()-1);
            heldNext();
        } else if(heldStep==3 && ms>2100) {
            Object held=call(actor,"getHeldItem|func_70694_bm");
            require(Boolean.TRUE.equals(call(hatchModel,"isItemEqual|func_77969_a",held)),"Hatch slot changed");
            Object hit=call(input,"aim",mc,call(placement,"worldDisplay",mc,System.nanoTime()),false);
            require(hit!=null && n(field(hit,"x"))==hx && n(field(hit,"y"))==hy && n(field(hit,"z"))==hz,
                "Crosshair missed EBF hatch: "+hit);
            require(Boolean.TRUE.equals(call(input,"firstPerson",mc,1)),"Native right-click was rejected");
            clip.addProperty("applied",framesNs.size()-1);
            heldNext();
        } else if(heldStep==4 && ms>900) {
            Object updated=call(placement,"display");
            if(beforeHeld==updated)return;
            boolean matched=false;
            for(Object c:(List<?>)field(updated,"cells")) {
                if(n(field(c,"dx"))==hx && n(field(c,"dy"))==hy && n(field(c,"dz"))==hz)
                    matched=Boolean.TRUE.equals(call(hatchModel,"isItemEqual|func_77969_a",field(c,"targetStack")));
            }
            host.check("gallery.held-hatch",matched && !Boolean.TRUE.equals(call(placement,"submitting"))
                && Boolean.TRUE.equals(call(placement,"locked")) && call(placement,"spot").equals(field(field(editorProbe,"world"),"spot")),
                "Native first-person right-click changed the aimed EBF cell in the same locked projection.");
            clip.addProperty("verified",framesNs.size()-1);
            heldNext();
        } else if(heldStep==5 && ms>2200) {
            set(bag,"currentItem|field_70461_c",toolSlot);
            heldNext();
        } else if(heldStep>=6 && ms>1100) {
            inspectHeld(ms);
        }
    }

    // Reuse the normal ISO pointer and candidate panel to show the readback on the private desktop.
    private void inspectHeld(long ms) throws Exception {
        Object probe=field(editorProbe,"world"), camera=field(probe,"camera");
        if(heldStep==6) {
            call(camera,"open");
            heldNext();
            return;
        }
        Object frame=call(camera,"navigationFrame");
        if(frame==null || !Boolean.TRUE.equals(call(frame,"pickReady")))return;
        if(heldStep==7) {
            call(call(camera,"controls"),"zoom",2.2);
            call(field(probe,"pointer"),"dockPoint",frame,field(type(CLIENT+"HologramDockFace$Action"),"STRUCTURE"));
            call(probe,"click");
            heldNext();
        } else if(heldStep==8) {
            Object plan=field(field(probe,"panel"),"plan");
            if(plan==null || field(plan,"state")==null)return;
            if (!Boolean.TRUE.equals(call(probe,"aimAtHatch",frame,plan))) {
                require(++inspectionTurns<4,"Replaced hatch hidden from every angle");
                call(call(camera,"controls"),"rotate",90,0);
                heldSince=System.nanoTime();
                return;
            }
            Object c=field(probe,"hatch");
            require(n(field(c,"dx"))==hx && n(field(c,"dy"))==hy && n(field(c,"dz"))==hz
                && Boolean.TRUE.equals(call(hatchModel,"isItemEqual|func_77969_a",field(c,"targetStack"))),
                "Inspected hatch does not match the applied stack");
            heldNext();
        } else if(heldStep==9 && ms>2900) {
            clip.addProperty("inspected",framesNs.size()-1);
            finishFilm(new String[]{"equipped","applied","verified","inspected"});
            site.stop=true;
        }
    }

    private void beginFilm(String name) throws Exception {
        Object frame=call(host.mc,"getFramebuffer|func_147110_a");
        width=n(field(frame,"framebufferTextureWidth|field_147622_a"));
        height=n(field(frame,"framebufferTextureHeight|field_147620_b"));
        texture=n(field(frame,"framebufferTexture|field_147617_g"));
        require(texture>0 && width==n(field(host.mc,"displayWidth|field_71443_c"))
            && height==n(field(host.mc,"displayHeight|field_71440_d")),"Expected an unscaled client framebuffer");
        film=name;
        clip=new JsonObject();
        framesNs.clear();
        denseFrames=0;
        reviewOpen=false;
        privateFocusReturns=0;
        materialRenderTicks=materialWorldTicks=materialUiTicks=0;
        materialStartOwner=lastMaterialFrame=null;
        materialTransitions=new JsonArray();
        clip.addProperty("width",width);clip.addProperty("height",height);
        if(motion)require(width==1280 && height==720,"Expected the registered 1280x720 motion framebuffer");
        int fps=motion?30:slowFilm()?15:36;
        clip.addProperty("targetFps",fps);
        frameInterval=Math.round(1_000_000_000d/fps);
        if("field-5d".equals(name)) {
            require(width>0 && width<=1280 && height>0 && height<=720,"5D RGBA exceeds the registered 1280x720 budget");
            clip.addProperty("rawByteLimit",FIELD_RAW_LIMIT);
        }
        pixels=ByteBuffer.allocateDirect(width*height*4);
        recording=FileChannel.open(host.out.resolve(film+".rgba"),StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE);
    }

    private static boolean displayActive() throws Exception {
        Class<?> display;
        try { display=Class.forName("org.lwjglx.opengl.Display"); }
        catch(ClassNotFoundException legacy) { display=Class.forName("org.lwjgl.opengl.Display"); }
        return Boolean.TRUE.equals(display.getMethod("isActive").invoke(null));
    }

    private boolean controllerFilm() { return "iso-controller-build".equals(film) || "ebf-first-person-quick".equals(film) || "iso-site-controller".equals(film); }

    private boolean worldMaterialFilm() {
        return "iso-controller-build".equals(film) || "iso-site-controller".equals(film) || "iso-repeat".equals(film);
    }

    private boolean materialFilmWitnessed() {
        return materialRenderTicks>0 && materialWorldTicks>0 && materialUiTicks>0;
    }

    private String materialOwner(Object screen) throws Exception {
        if(screen==null)return "world";
        String name=screen.getClass().getSimpleName();
        if("HologramIsoMaterialReviewScreen".equals(name))return "site-materials";
        if("HologramLibraryMaterialReviewScreen".equals(name))return "library-materials";
        if("HologramScreen".equals(name) && Boolean.TRUE.equals(call(screen,"isoServerMaterialOnly")))return "server-materials";
        return "unexpected:"+name;
    }

    private boolean slowFilm() { return "field-5d".equals(film) || "iso-adjust".equals(film) || "iso-hatch-batch".equals(film) || controllerFilm(); }

    private void finishFilm(String[] shots) throws Exception {
        recording.close();
        recording=null;
        clip.add("framesNs",host.gson.toJsonTree(framesNs));
        if(controllerFilm() || "iso-repeat".equals(film))clip.addProperty("privateFocusReturns",privateFocusReturns);
        if(controllerFilm())clip.addProperty("unthrottledFrames",denseFrames);
        if(worldMaterialFilm()){
            clip.addProperty("materialRenderTicks",materialRenderTicks);
            clip.addProperty("materialWorldTicks",materialWorldTicks);
            clip.addProperty("materialUiTicks",materialUiTicks);
            clip.add("materialTransitions",materialTransitions);
        }
        host.writeAtomic(film+".json",clip);
        for(String shot:shots)still(shot);
        pixels=null;
    }

    // The Windows host copies this evidence with MAX_PATH limits. Preserve the original hashed names inside ZIP.
    private void archiveNativePair() throws Exception {
        Path dir=host.out.resolve("showcase/native");
        Path[] paths;
        try(Stream<Path> tree=Files.walk(dir)) {
            paths=tree.sorted(Comparator.reverseOrder()).toArray(Path[]::new);
        }
        try(ZipOutputStream zip=new ZipOutputStream(Files.newOutputStream(dir.resolveSibling("native.zip"),
            StandardOpenOption.CREATE_NEW))) {
            for(Path path:paths) {
                require(!Files.isSymbolicLink(path),"Unexpected link in generated native showcase");
                if(!Files.isRegularFile(path))continue;
                zip.putNextEntry(new ZipEntry(dir.relativize(path).toString().replace('\\','/')));
                Files.copy(path,zip);
                zip.closeEntry();
            }
        }
        for(Path path:paths)Files.delete(path);
    }
    private void photo(String file) {
        require(Files.isRegularFile(host.out.resolve("screenshots").resolve(file)),"Missing "+file);
        JsonObject row=new JsonObject();row.addProperty("id",file);photos.add(row);
        System.out.println("GTMB_ISO_FRAME "+file);
    }

    // Match HologramMaterialVisualSmoke's main color attachment readback. Defer PNG work until after the flight.
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public void record(TickEvent.RenderTickEvent event) {
        if(site.stop)return;
        // A sampled frame and its camera telemetry share the exact same render-end timestamp.
        if(motion && cutawayProbe!=null && event.phase==TickEvent.Phase.START)try {
            call(cutawayProbe,"renderMotion",event.renderTickTime);
        } catch(Throwable error){fail(error);return;}
        long rendered=event.phase==TickEvent.Phase.END && cutawayProbe!=null ? System.nanoTime() : 0L;
        if(cutawayProbe!=null && event.phase==TickEvent.Phase.END)try {
            ((LongConsumer)cutawayProbe).accept(rendered);
        } catch(Throwable error){fail(error);return;}
        if("timing".equals(fieldMode)){
            if(fieldTiming!=null && event.phase==TickEvent.Phase.END)try{fieldTiming.accept(System.nanoTime());}
                catch(Throwable error){fail(error);}
            return; // no texture binding, glGetTexImage, PNG or file write in the timing run
        }
        if(recording==null)return;
        if(event.phase==TickEvent.Phase.START){
            // Vanilla skips setIngameFocus on a hidden desktop. Mirror only the modal-to-world edge.
            if(controllerFilm() || "iso-repeat".equals(film))try {
                Object screen=field(host.mc,"currentScreen|field_71462_r");
                if(reviewOpen && screen==null && !displayActive()
                    && !Boolean.TRUE.equals(field(host.mc,"inGameHasFocus|field_71415_G"))){
                    set(host.mc,"inGameHasFocus|field_71415_G",true);
                    privateFocusReturns++;
                }
                String name=screen==null?"":screen.getClass().getSimpleName();
                reviewOpen=name.equals("HologramLibraryMaterialReviewScreen") || name.equals("HologramQuickControllerScreen")
                    || name.equals("HologramScreen") || name.equals("HologramIsoMaterialReviewScreen");
                if(worldMaterialFilm())materialStartOwner=materialOwner(screen);
            }catch(Throwable t){fail(t);}
            return;
        }
        long now=motion?rendered:System.nanoTime();
        try {
            Throwable frameError=null;
            boolean dense=false;
            if(controllerFilm())try { dense=Boolean.TRUE.equals(call(editorProbe,"observeControllerFrame")); } catch(Throwable t) { frameError=t; }
            if("iso-navigation".equals(film) && !clip.has("zoom"))call(isoProbe,"observeZoom");
            String materialEndOwner=null;
            boolean materialChanged=false;
            if(worldMaterialFilm()){
                materialEndOwner=materialOwner(field(host.mc,"currentScreen|field_71462_r"));
                String start=materialStartOwner==null ? materialEndOwner : materialStartOwner;
                materialRenderTicks++;
                if("world".equals(start) && "world".equals(materialEndOwner))materialWorldTicks++;
                else materialUiTicks++;
                if(start.startsWith("unexpected:") || materialEndOwner.startsWith("unexpected:"))
                    frameError=new IllegalStateException("Full or unrelated GUI in ISO material render tick "+materialRenderTicks
                        +" ("+start+" -> "+materialEndOwner+")",frameError);
                materialChanged=!materialEndOwner.equals(lastMaterialFrame) || !start.equals(materialEndOwner);
                if(materialChanged || frameError!=null){
                    JsonObject transition=new JsonObject();
                    transition.addProperty("frame",framesNs.size());
                    transition.addProperty("renderTick",materialRenderTicks);
                    transition.addProperty("before",start);
                    transition.addProperty("after",materialEndOwner);
                    materialTransitions.add(transition);
                }
                lastMaterialFrame=materialEndOwner;
            }
            // Preserve every GUI transition or unexpected frame, even between sampled world frames.
            if(frameError==null && fieldShot==null && !materialChanged && !dense && !framesNs.isEmpty() && now<nextFrame)return;
            require(framesNs.size()<900,"Unexpected ISO recording duration");
            if("field-5d".equals(film)) require((framesNs.size()+1L)*pixels.capacity()<=FIELD_RAW_LIMIT,
                "5D raw film exceeded its fixed byte budget");
            if("field-first-person".equals(fieldShot) || "field-open".equals(fieldShot))
                call(fieldProbe,"observeInsetFrame",fieldShot,framesNs.size(),now);
            int previous=GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
            GL11.glPushClientAttrib(GL11.GL_CLIENT_PIXEL_STORE_BIT);
            try {
                GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT,1);
                GL11.glPixelStorei(GL11.GL_PACK_ROW_LENGTH,0);
                GL11.glPixelStorei(GL11.GL_PACK_SKIP_ROWS,0);
                GL11.glPixelStorei(GL11.GL_PACK_SKIP_PIXELS,0);
                GL11.glBindTexture(GL11.GL_TEXTURE_2D,texture);
                pixels.clear();
                GL11.glGetTexImage(GL11.GL_TEXTURE_2D,0,GL11.GL_RGBA,GL11.GL_UNSIGNED_BYTE,pixels);
            } finally {
                GL11.glBindTexture(GL11.GL_TEXTURE_2D,previous);
                GL11.glPopClientAttrib();
            }
            while(pixels.hasRemaining())recording.write(pixels);
            framesNs.add(now);
            if(fieldShot!=null){clip.addProperty(fieldShot,framesNs.size()-1);fieldShot=null;}
            if(dense)denseFrames++;
            if(frameError!=null){clip.addProperty("failedFrame",framesNs.size()-1);throw frameError;}
            // The candidate dialog needs settled click/readback frames, not full-rate camera-motion frames.
            nextFrame=dense || framesNs.size()==1?now+frameInterval:Math.max(now,nextFrame+frameInterval);
        } catch(Throwable t){fail(t);}
    }

    private void still(String name) throws Exception {
        int index=clip.get(name).getAsInt();
        try(FileChannel raw=FileChannel.open(host.out.resolve(film+".rgba"),StandardOpenOption.READ)) {
            raw.position((long)index*pixels.capacity());
            pixels.clear();
            while(pixels.hasRemaining())require(raw.read(pixels)>0,"Incomplete video frame");
        }
        BufferedImage image=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
        for(int y=0;y<height;y++)for(int x=0;x<width;x++)
            image.setRGB(x,height-1-y,pixels.getInt((y*width+x)*4)>>>8);
        String file="iso-"+name+".png";
        // A focused chapter need not have captured any of the earlier gallery screenshots.
        Path photosDir=Files.createDirectories(host.out.resolve("screenshots"));
        require(ImageIO.write(image,"png",photosDir.resolve(file).toFile()),"PNG writer refused "+file);
        photo(file);
    }

    private void capture(int seen) throws Exception {
        JsonObject row=new JsonObject();row.addProperty("id",SHOTS[index]);row.addProperty("clientBlocks",seen);
        if(index==0) {
            Object witness=call(type(CLIENT+"MiaoVisonLiteRenderer"),"lastWorldRenderWitness");
            require(renders>20 && witness!=null && field(witness,"state")==preview && n(field(witness,"lists"))>0,
                "No submitted production projection");
            row.addProperty("actualWorldRenders",renders);row.addProperty("lists",n(field(witness,"lists")));
            row.addProperty("projected",((List<?>)field(preview,"cells")).size());
        }
        String file=SHOTS[index]+".png";
        host.captureFramebuffer(file);
        require(Files.isRegularFile(host.out.resolve("screenshots").resolve(file)),"Framebuffer missing: "+file);
        photos.add(row);System.out.println("GTMB_VIADUCT_FRAME "+row);
    }
    private static Object tag() throws Exception {return type("net.minecraft.nbt.NBTTagCompound").newInstance();}
    private static void number(Object row,String key,int value)throws Exception{call(row,"setInteger|func_74768_a",key,value);}
    private static void text(Object row,String key,String value)throws Exception{call(row,"setString|func_74778_a",key,value);}
    private Object projection() throws Exception {
        Object base=tag(),rows=type("net.minecraft.nbt.NBTTagList").newInstance();
        text(base,"session","viaduct-"+host.run);number(base,"dimension",0);
        number(base,"x",X);number(base,"y",Y);number(base,"z",Z);
        call(base,"setBoolean|func_74757_a","virtual",true);
        call(base,"setLong|func_74772_a","planRevision",1L);
        for(Cell c:site.cells) {
            Object row=tag();number(row,"x",c.x);number(row,"y",c.y);number(row,"z",c.z);
            number(row,"dx",c.x-X);number(row,"dy",c.y-Y);number(row,"dz",c.z-Z);
            text(row,"id","minecraft:air");text(row,"wantId","minecraft:"+c.key);
            number(row,"wantMeta",c.meta);number(row,"targetFacing",-1);text(row,"status","missing");
            call(rows,"appendTag|func_74742_a",row);
        }
        call(base,"setTag|func_74782_a","cells",rows);
        Object state=ctor(CLIENT+"HologramState",base.getClass(),base);
        require(((List<?>)field(state,"cells")).size()==1077,"Blueprint projection cell count");
        return state;
    }
    @SubscribeEvent(priority=EventPriority.LOWEST)
    public void render(RenderWorldLastEvent event) {
        if(preview==null || site.stop)return;
        try {call(type(CLIENT+"HologramRenderer"),"world",preview,event.partialTicks);renders++;}
        catch(Throwable t){fail(t);}
    }
    @SubscribeEvent public void server(TickEvent.ServerTickEvent event) {
        if(event.phase!=TickEvent.Phase.END || site.restored)return;
        try {
            if(fieldProbe!=null) {
                try {call(fieldProbe,"serverTick",site.stop);} catch(Throwable error){
                    fail(error);
                    try{call(fieldProbe,"serverTick",true);}catch(Throwable cleanup){error.addSuppressed(cleanup);}
                }
            }
            if(cutawayProbe!=null)call(cutawayProbe,"serverTick",site.stop);
            site.advance();
        }
        catch(Throwable t) {
            boolean cleaning=site.stop;fail(t);
            if(cleaning)site.restored=true;
        }
    }
    private void fail(Throwable error) {
        if(site.failure==null)site.failure=error;else site.failure.addSuppressed(error);
        error.printStackTrace();site.stop=true;
    }
    public void cleanup() throws Exception {
        if(!attached)return;
        FMLCommonHandler.instance().bus().unregister(this);MinecraftForge.EVENT_BUS.unregister(this);attached=false;
        if(preview!=null)call(type(CLIENT+"HologramRenderer"),"releaseWorldFor",preview);
        Object settings=field(host.mc,"gameSettings|field_71474_y");
        set(settings,"hideGUI|field_74319_N",oldHud);set(settings,"fovSetting|field_74334_X",oldFov);
        set(settings,"clouds|field_74345_l",oldClouds);
        if(oldDistance!=null)set(settings,"renderDistanceChunks|field_151451_c",oldDistance);
        if(isoProbe!=null)call(isoProbe,"close");
        if(recording!=null) {
            if(editorProbe!=null || fieldProbe!=null)finishFilm(new String[0]); // Keep timestamps even when an editor assertion fails.
            else recording.close();
        }
        if(fieldProbe!=null)call(fieldProbe,"close");
        if(editorProbe!=null)call(editorProbe,"close");
        if(iso && Files.isDirectory(host.out.resolve("showcase/native"))
            && !Files.exists(host.out.resolve("showcase/native.zip")))archiveNativePair();
    }
}
