package miaotest.host;

import static miaotest.host.ClientAccess.call;
import static miaotest.host.ClientAccess.field;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import cpw.mods.fml.common.FMLCommonHandler;

/**
 * Disposable survival gallery. Only the viaduct uses actual construction transactions.
 * The ISO scene uses a separate, empty cathedral plot surrounded by temporary scenery.
 */
final class GtmbViaductSite {
    static final String COMMON = "com.miaokatze.gtmb.hologram.";
    static final String CLIENT = "com.miaokatze.gtmb.client.hologram.";
    static final int X = 160, Y = 7, Z = 176;
    static final int[] MARKS = {0, 347, 672, 952, 1077, 1077};
    static final String[] SHOTS = {"projection", "piers", "deck", "canopy", "viaduct", "front"};
    static final class Cell {
        final int x, y, z, meta;
        final String key;
        Cell(int a, int b, int c, String id) {
            x = X + a; y = Y + b; z = Z + c; key = id;
            meta = "stained_glass".equals(key) ? 3 : 0;
        }
    }

    private final HostClientQa host;
    private final boolean paris;
    final List<Cell> cells = new ArrayList<Cell>();
    final JsonArray ledger = new JsonArray();
    final Map<String, Integer> bill = new LinkedHashMap<String, Integer>();
    private final Map<String, Object> materials = new LinkedHashMap<String, Object>();
    private final Map<String, Object> targets = new LinkedHashMap<String, Object>();
    private final List<int[]> background = new ArrayList<int[]>();
    private final List<Integer> borrowed = new ArrayList<Integer>();
    private Object player, world, inventory, session, tool, registry;
    private double originalX, originalY, originalZ;
    private float originalYaw, originalPitch;
    private int slot, cursor;
    private boolean borrowedActor, moved;
    volatile int requested, ready = -1;
    volatile boolean stop, restored;
    volatile Throwable failure;

    private final PersonalRoad plot;
    volatile boolean plotReady;
    private volatile int dimension;

    boolean atPlot(Object localPlayer) throws Exception {
        return dimension != 0 && n(field(localPlayer,"dimension|field_71093_bK")) == dimension;
    }

    GtmbViaductSite(HostClientQa owner, boolean editorOnly) {
        plot=editorOnly ? new PersonalRoad(owner) : null;
        host = owner;
        paris="iso-projection".equals(host.profile);
        if(paris)return;
        for (int y = 0; y < 14; y++) for (int x = 0; x < 27; x++) for (int z = 0; z < 7; z++) {
            String id = block(x, y, z);
            if (id != null) {
                cells.add(new Cell(x, y, z, id));
                bill.put(id, bill.containsKey(id) ? bill.get(id)+1 : 1);
            }
        }
        require(cells.size() == 1077 && bill.get("stonebrick") == 711 && bill.get("stone") == 189
            && bill.get("glowstone") == 16 && bill.get("stained_glass") == 161, "Unexpected drawing or materials");
    }

    // The same three-span roofed footbridge as the MUI2 viaduct blueprint.
    private static String block(int x, int y, int z) {
        int offset = Math.abs(x % 8 - 1);
        int pier = Math.min(offset, 8 - offset);
        int edge = Math.abs(z - 3);
        if (y < 7) {
            if (y == 0 && pier <= 1) return "stonebrick";
            if (edge > 2 || (pier >= 2 && y < (pier == 2 ? 4 : pier == 3 ? 5 : 6))) return null;
            return edge == 2 && pier == 0 && y == 5 ? "glowstone" : "stonebrick";
        }
        if (y == 7) return "stone";
        if (y < 12) {
            if (edge != 2) return null;
            if (pier == 0) return y == 10 ? "glowstone" : "stonebrick";
            return y == 8 ? "stained_glass" : null;
        }
        if (y == 13 && edge > 1) return null;
        if (pier == 0 || edge == 3) return "stonebrick";
        return (y == 13) == (edge <= 1) ? "stained_glass" : null;
    }

    static Class<?> type(String name) throws Exception { return Class.forName(name); }
    static int n(Object value) { return ((Number)value).intValue(); }
    static void require(boolean ok, String reason) { if (!ok) throw new IllegalStateException(reason); }
    static void set(Object owner, String aliases, Object value) throws Exception {
        for (String name : aliases.split("\\|")) for (Class<?> c=owner.getClass(); c!=null; c=c.getSuperclass())
            try {
                Field f=c.getDeclaredField(name); f.setAccessible(true); f.set(owner, value); return;
            } catch (NoSuchFieldException ignored) {}
        throw new NoSuchFieldException(aliases);
    }
    static Object ctor(String name, Object... pair) throws Exception {
        Class<?>[] types = new Class<?>[pair.length / 2]; Object[] args = new Object[types.length];
        for (int i=0; i<types.length; i++) { types[i]=(Class<?>)pair[2*i]; args[i]=pair[2*i+1]; }
        Constructor<?> c=type(name).getDeclaredConstructor(types); c.setAccessible(true); return c.newInstance(args);
    }
    static Object stack(Object block, int count, int meta) throws Exception {
        return ctor("net.minecraft.item.ItemStack", type("net.minecraft.block.Block"), block, int.class, count, int.class, meta);
    }
    private Object material(String id) throws Exception {
        if (!materials.containsKey(id)) {
            Object block=call(registry,"getObject|func_82594_a","minecraft:"+id);
            require(block!=null && ("minecraft:"+id).equals(call(registry,"getNameForObject|func_148750_c",block)), "Unknown "+id);
            materials.put(id,block);
        }
        return materials.get(id);
    }
    private void scenery(int x, int y, int z, String id) throws Exception {
        int a=X+x,b=Y+y,c=Z+z;
        require(Boolean.TRUE.equals(call(world,"isAirBlock|func_147437_c",a,b,c)), "Origin not air at "+a+","+b+","+c);
        Object block=material(id);
        require(Boolean.TRUE.equals(call(world,"setBlock|func_147465_d",a,b,c,block,0,2)), "Could not lay the empty canal");
        background.add(new int[]{a,b,c});
    }

    private boolean authority() {
        try {
            return player != null && world == field(player,"worldObj|field_70170_p")
                && call(host.integratedServer,"worldServerForDimension|func_71218_a",dimension)==world
                && Boolean.TRUE.equals(call(type("com.miaokatze.miaokatzecore.testlab.LabWorldPolicy"),"owns",world))
                && UUID.fromString(System.getProperty("miaotest.host.actorUuid")).equals(call(player,"getUniqueID|func_110124_au"))
                && !Boolean.TRUE.equals(field(field(player,"capabilities|field_71075_bZ"),"isCreativeMode|field_75098_d"))
                && call(player,"getHeldItem|func_70694_bm")==tool;
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    // The held item is a copy of the compatible model verified by the batch test.
    private volatile Object requestedHatch;
    private double[] viewpoint;
    volatile int hatchSlot=-1;
    private int projectorSlot;
    private Object sample;

    void requestHatch(Object stack,double x,double y,double z,float yaw,float pitch) {
        viewpoint=new double[]{x,y,z,yaw,pitch};
        requestedHatch=stack;
    }

    private void supplyHatch() throws Exception {
        require(plot!=null && authority() && sample==null,"Invalid hatch fixture owner");
        projectorSlot=n(field(inventory,"currentItem|field_70461_c"));
        int target=free(true);
        sample=requestedHatch;
        call(inventory,"setInventorySlotContents|func_70299_a",target,sample);
        call(inventory,"markDirty|func_70296_d");
        call(field(player,"playerNetServerHandler|field_71135_a"),"setPlayerLocation|func_147364_a",
            viewpoint[0],viewpoint[1],viewpoint[2],(float)viewpoint[3],(float)viewpoint[4]);
        requestedHatch=null;
        hatchSlot=target;
    }

    void advance() throws Exception {
        if (restored) return;
        if (stop) { restore(); return; }
        if (world==null) { setup(); return; }
        if (plot!=null && !borrowedActor) {
            if (!plotReady)return;
            equip();
            return;
        }
        if (requestedHatch!=null) { supplyHatch(); return; }
        if (requested==ready) return;
        require(authority(), "Owned actor no longer holds the registered projector");
        int end=Math.min(cursor+12,MARKS[requested]);
        while(cursor<end) {
            Cell cell=cells.get(cursor);
            Object outcome=call(type(COMMON+"HologramNativeConstruction"),"place",session,targets.get(cell.key),
                cell.x,cell.y,cell.z,(java.util.function.BooleanSupplier)this::authority);
            require("PLACED".equals(String.valueOf(outcome)), "Placement "+cursor+" ("+cell.key+"): "+outcome+" / "+field(session,"status"));
            cursor++;
            require(call(world,"getBlock|func_147439_a",cell.x,cell.y,cell.z)==material(cell.key)
                && n(call(world,"getBlockMetadata|func_72805_g",cell.x,cell.y,cell.z))==cell.meta, "Final target differs");
        }
        if (cursor!=MARKS[requested]) return;
        if (requested==5) camera(true);
        int remaining=stock();
        require(remaining==cells.size()-cursor, "Material debit differs: "+remaining+" at "+cursor);
        require(!Boolean.TRUE.equals(call(type(COMMON+"HologramConstructionJournal"),"pending",player)), "Outstanding native transaction");
        JsonObject step=new JsonObject(); step.addProperty("shot",SHOTS[requested]);step.addProperty("placed",cursor);
        step.addProperty("remaining",remaining); step.addProperty("journalClear",true);ledger.add(step);
        ready=requested;
    }

    private int free(boolean hotbar) throws Exception {
        for (int i=0; i<(hotbar?9:36); i++) if (call(inventory,"getStackInSlot|func_70301_a",i)==null) {
            borrowed.add(i);return i;
        }
        throw new IllegalStateException("No free slot in owned actor inventory");
    }
    private int stock() throws Exception {
        int count=0;
        for (int i:borrowed) {
            Object item=call(inventory,"getStackInSlot|func_70301_a",i);
            if(item!=null && item!=tool) count+=n(field(item,"stackSize|field_77994_a"));
        }
        return count;
    }
    private void setup() throws Exception {
        Object server=host.integratedServer;
        List<?> list=(List<?>)field(call(server,"getConfigurationManager|func_71203_ab"),"playerEntityList|field_72404_b");
        if(list.size()!=1 || n(field(list.get(0),"ticksExisted|field_70173_aa"))<90)return;
        player=list.get(0);world=call(server,"worldServerForDimension|func_71218_a",0);
        host.ownedSave(world);
        require(FMLCommonHandler.instance().getMinecraftServerInstance()==server && field(player,"worldObj|field_70170_p")==world
            && UUID.fromString(System.getProperty("miaotest.host.actorUuid")).equals(call(player,"getUniqueID|func_110124_au"))
            && Boolean.TRUE.equals(call(type("com.miaokatze.miaokatzecore.testlab.LabWorldPolicy"),"owns",world)), "Different world or actor");
        registry=field(type("net.minecraft.block.Block"),"blockRegistry|field_149771_c");
        originalX=((Number)field(player,"posX|field_70165_t")).doubleValue();originalY=((Number)field(player,"posY|field_70163_u")).doubleValue();
        originalZ=((Number)field(player,"posZ|field_70161_v")).doubleValue();
        originalYaw=((Number)field(player,"rotationYaw|field_70177_z")).floatValue();originalPitch=((Number)field(player,"rotationPitch|field_70125_A")).floatValue();
        inventory=field(player,"inventory|field_71071_by");slot=n(field(inventory,"currentItem|field_70461_c"));
        if(plot!=null) {
            Object target=plot.create(player);
            plot.enter(165,7,183);
            world=target;
            dimension=plot.dimension();
            moved=true;
            return;
        }
        equip();
    }

    private void equip() throws Exception {
        require(field(player,"worldObj|field_70170_p")==world && inventory==field(player,"inventory|field_71071_by"),
            "World or inventory changed while joining the plot");
        int project=free(true);
        tool=ctor("net.minecraft.item.ItemStack",type("net.minecraft.item.Item"),field(type("com.miaokatze.gtmb.register.ProjectorRegistry"),"projector"),int.class,1,int.class,0);
        call(inventory,"setInventorySlotContents|func_70299_a",project,tool);
        set(inventory,"currentItem|field_70461_c",project); borrowedActor=true;
        call(field(player,"playerNetServerHandler|field_71135_a"),"sendPacket|func_147359_a",
            ctor("net.minecraft.network.play.server.S09PacketHeldItemChange",int.class,project));
        require(authority(),"Non-survival or untied actor");
        for(Map.Entry<String,Integer> e:bill.entrySet()) for(int left=e.getValue();left>0;left-=64)
            call(inventory,"setInventorySlotContents|func_70299_a",free(false),
                stack(material(e.getKey()),Math.min(64,left),e.getKey().equals("stained_glass")?3:0));
        call(inventory,"markDirty|func_70296_d");
        if(plot!=null)return;
        call(world,"setWorldTime|func_72877_b",4200L);
        if(paris) {
            // The owned integrated save is discarded in its entirety after the client disconnects.
            call(type(CLIENT+"HologramIsoProjectionProbe"),"prepareStreets",world,player,X,Y,Z);
            scenery(52,28,123,"stone");
            camera(false);
            return;
        }
        Object chunks=call(world,"getChunkProvider|func_72863_F");
        for(int i=(X-14)>>4;i<=((X+42)>>4);i++)for(int j=(Z-25)>>4;j<=((Z+36)>>4);j++)call(chunks,"loadChunk|func_73158_c",i,j);
        for(int x=-34;x<=42;x++)for(int z=-60;z<=32;z++){
            boolean channel=x>1&&x<25&&z>-60&&z<32;
            if(channel)scenery(x,-2,z,"stone");
            else scenery(x,-1,z,(x==1||x==25||z%9==0)?"stonebrick":"stone");
        }
        for(int x=2;x<25;x++)for(int z=-59;z<32;z++)scenery(x,-1,z,"water");
        scenery(28,16,32,"stone");scenery(13,9,34,"stone");
        camera(false);
        session=ctor(COMMON+"HologramSession",type("net.minecraft.entity.player.EntityPlayerMP"),player,
            int.class,X,int.class,Y,int.class,Z,boolean.class,false,int.class,1,boolean.class,true);
        for(String flag:new String[]{"stockNativePrivate","virtual","virtualPlacement","virtualLocked","open"})set(session,flag,true);
        Object preset=ctor(COMMON+"HologramPresets$Preset");set(preset,"retainNbt",false);
        set(session,"virtualPreset",preset);
        Object settings=field(session,"materialSettings");set(settings,"main",true);set(settings,"containers",false);set(settings,"me",false);
        set(session,"materialContext",ctor(COMMON+"HologramMaterials$Context",type("net.minecraft.entity.player.EntityPlayerMP"),player,
            settings.getClass(),settings,int.class,project));
        for(String id:bill.keySet()){
            Object block=material(id);int meta=id.equals("stained_glass")?3:0;
            targets.put(id,call(type(COMMON+"HologramNativeConstruction"),"saved",session,block,meta,stack(block,1,meta),-1,"",""));
        }
    }

    private void camera(boolean front) throws Exception {
        double x=X+(front?13.5:28.5), y=Y+(front?10:17), z=Z+(front?34.5:32.5);
        float yaw=front?180f:152.65f,pitch=front?8.8f:19.8f;
        if(paris) {
            x=X+52.5;y=Y+29;z=Z+123.5;
            yaw=180f-(float)Math.toDegrees(Math.atan2(32,59));
            pitch=(float)Math.toDegrees(Math.atan2(11.62,Math.hypot(32,59)));
        }
        call(field(player,"playerNetServerHandler|field_71135_a"),"setPlayerLocation|func_147364_a",x,y,z,yaw,pitch);
        moved=true;
    }
    private void restore() throws Exception {
        if(world!=null && borrowedActor) {
            if(sample!=null && field(player,"inventory|field_71071_by")==inventory
                && call(player,"getHeldItem|func_70694_bm")==sample
                && call(inventory,"getStackInSlot|func_70301_a",projectorSlot)==tool)
                set(inventory,"currentItem|field_70461_c",projectorSlot);
            require(authority(),"Unexpected actor in cleanup");
            if (dimension!=0) {
                plot.leave((int)Math.floor(originalX),(int)Math.floor(originalY),(int)Math.floor(originalZ));
                dimension=0;
                world=call(host.integratedServer,"worldServerForDimension|func_71218_a",0);
                require(authority(),"Unexpected actor after leaving PersonalSpace");
            }
            if (moved) call(field(player,"playerNetServerHandler|field_71135_a"),"setPlayerLocation|func_147364_a",
                originalX,originalY,originalZ,originalYaw,originalPitch);
            for(int i=0;i<cursor;i++) {
                Cell c=cells.get(i);
                require(call(world,"getBlock|func_147439_a",c.x,c.y,c.z)==material(c.key),"Foreign bridge cell at teardown");
                call(world,"setBlockToAir|func_147468_f",c.x,c.y,c.z);
            }
            for(int i=background.size()-1;i>=0;i--) {
                int[] c=background.get(i);
                call(world,"setBlock|func_147465_d",c[0],c[1],c[2],material("air"),0,2);
            }
            for(int i:borrowed)call(inventory,"setInventorySlotContents|func_70299_a",i,null);
            set(inventory,"currentItem|field_70461_c",slot);call(inventory,"markDirty|func_70296_d");
            require(!Boolean.TRUE.equals(call(type(COMMON+"HologramConstructionJournal"),"pending",player)), "Unsettled production journal");
        }
        restored=true;
    }
}
