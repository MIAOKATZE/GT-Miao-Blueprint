package miaotest.host;

import static miaotest.host.ClientAccess.call;
import static miaotest.host.ClientAccess.field;
import static miaotest.host.GtmbViaductSite.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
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
    private final JsonArray photos = new JsonArray();
    private Object preview, oldHud, oldFov, oldClouds;
    private int index, settle, renders;
    private boolean attached;

    public GtmbViaductGallery(HostClientQa qa) {
        host=qa;
        require("gtmb".equals(host.module) && "viaduct-showcase".equals(host.profile) && host.ownedIntegrated(),
            "Only the registered integrated viaduct gallery may enter this driver");
        site=new GtmbViaductSite(host);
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
            set(settings,"hideGUI|field_74319_N",true);set(settings,"fovSetting|field_74334_X",46f);
            set(settings,"clouds|field_74345_l",false);
            MinecraftForge.EVENT_BUS.register(this);
            FMLCommonHandler.instance().bus().register(this);attached=true;return;
        }
        if(site.restored) {
            Throwable error=site.failure; cleanup();
            host.result.add("bridgeBill",host.gson.toJsonTree(site.bill));
            host.result.add("placementLedger",site.ledger);
            host.result.add("frames",photos);
            if(error==null)host.check("gallery.native-build",photos.size()==SHOTS.length && site.ledger.size()==SHOTS.length,
                "Client projection of fixed blueprint + actual survival placement kernel. No claim about GUI commands, throughput or automation.");
            host.finish(error);return;
        }
        if(site.stop || site.ready!=index || world==null || player==null)return;
        try {
            if(field(mc,"currentScreen|field_71462_r")!=null)return;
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
        try {site.advance();}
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
    }
}
