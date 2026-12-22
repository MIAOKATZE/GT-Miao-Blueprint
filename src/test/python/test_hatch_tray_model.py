"""Headless behavioral test of the production tray model. Peers record calls; no game or stock service is started."""
import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parents[3]
PACKAGE = "com.miaokatze.gtmb.client.hologram"
MODEL = REPO / "src/main/java" / PACKAGE.replace(".", "/") / "HologramHatchTrayModel.java"

# Tiny inputs and spies for the three UI entry points. The real peer signatures are checked by normal Java compilation.
SOURCES = {
    "net.minecraft.item.ItemStack": """
        public class ItemStack {
            public String id, tag; public int stackSize, damage; public boolean hatch;
            public ItemStack(String id, String tag, int n, int damage, boolean hatch) {
                this.id=id; this.tag=tag; stackSize=n; this.damage=damage; this.hatch=hatch;
            }
            public String getDisplayName(){return id;}
            public ItemStack copy(){return new ItemStack(id,tag,stackSize,damage,hatch);}
        }""",
    "com.cleanroommc.modularui.api.MCHelper": """
        public class MCHelper {
            public static boolean advanced;
            public static java.util.List<String> getItemToolTip(net.minecraft.item.ItemStack item) {
                return advanced ? java.util.Arrays.asList(item.id, "tier " + item.damage)
                    : java.util.Collections.singletonList(item.id);
            }
        }""",
    "net.minecraft.client.Minecraft": """
        import net.minecraft.item.ItemStack;
        public class Minecraft {
            static final Minecraft MC=new Minecraft(); public static Minecraft getMinecraft(){return MC;}
            public Object currentScreen; public Player thePlayer=new Player();
            public static class Player { public ItemStack held; public ItemStack getHeldItem(){return held;} }
        }""",
    "net.minecraft.client.gui.GuiScreen": """
        public class GuiScreen { public static boolean ctrl; public static boolean isCtrlKeyDown(){return ctrl;} }""",
    "org.lwjgl.opengl.Display": """
        public class Display { public static boolean active=true; public static boolean isActive(){return active;} }""",
    "com.miaokatze.gtmb.main.GTMiaoBlueprint": """
        public class GTMiaoBlueprint {
            public static final Log LOG=new Log(); public static class Log { public void warn(String m,Throwable t){} }
        }""",
    PACKAGE + ".Peers": """
        import java.util.*; import java.io.IOException;
        import net.minecraft.client.Minecraft; import net.minecraft.item.ItemStack;
        class HologramUiText {
            static String projector(String key,Object... args){return key+Arrays.toString(args);}
        }
        class HologramClient {static boolean hatchRecords=true; static String notice; static void selectionNotice(String msg){notice=msg;}}
        class HologramPaletteDetail {
            static final ItemStack[] display=new ItemStack[36];
            static ItemStack inventory(Minecraft mc,int at){return display[at];}
        }
        class HologramLocalControllerEdits {
            static boolean isNativeHatch(ItemStack s){return s!=null && s.hatch;}
            static boolean matchesCandidate(ItemStack a,ItemStack b){
                return a!=null && b!=null && a.id.equals(b.id) && a.damage==b.damage && a.tag.equals(b.tag);
            }
        }
        class HologramHatchTray {
            interface Model {boolean records(); ItemStack item(int i); long count(int i); boolean selected(int i);
                void choose(int i); void mark(int from,int marker); void remove(int marker);}
        }
        class HologramHatchBar {
            static final int SIZE=36; static HologramHatchBar current;
            enum Source { MAIN("main"),CONTAINERS("containers"),AE("ae"),PREPAID("prepaid");
                final String key; Source(String key){this.key=key;} }
            final Map<Source,Long[]> detail=new EnumMap<>(Source.class);
            boolean enabled=true,closed; int ticks; final ItemStack[] saved=new ItemStack[36];
            final Boolean[] ae=new Boolean[36]; final Long[] stock=new Long[36]; HologramHatchBar(){current=this; for(Source s:Source.values()) detail.put(s,new Long[SIZE]);}
            boolean enabled(){return enabled;}
            ItemStack sample(int i){return !enabled||saved[i]==null?null:saved[i].copy();}
            boolean put(int i,ItemStack s) throws IOException {saved[i]=s.copy();saved[i].stackSize=1;return true;}
            boolean swap(int i,int j) throws IOException {ItemStack a=saved[i];saved[i]=saved[j];saved[j]=a;return true;}
            boolean remove(int i) throws IOException {boolean had=saved[i]!=null;saved[i]=null;return had;}
            OptionalLong available(int i){return stock[i]==null?OptionalLong.empty():OptionalLong.of(stock[i]);}
            Optional<Boolean> aeAccessible(int i){return Optional.ofNullable(ae[i]);}
            OptionalLong available(int i,Source source){Long value=detail.get(source)[i];
                return value==null?OptionalLong.empty():OptionalLong.of(value);}
            void close(){closed=true;} void tick(){if(closed) throw new AssertionError("closed observer tick");ticks++;}
        }
        class HologramState { static class Cell {int index;} int base; final String data; HologramState(String key){data=key;} }
        class HologramDraftNameMemory { static boolean sameSource(String a,String b){return a.equals(b);} }
        class Session { HologramState state=new HologramState("a"); HologramState state(){return state;} }
        class Cells { int n, index; void pickCell(HologramState state,int i,boolean add){index=i;n=1;} int size(){return n;} }
        class HologramControllerSelection {void pick(int i,boolean same,boolean add){cells.index=i;cells.n=1;} final Cells cells=new Cells();}
        class Tx {
            int calls, facing; ItemStack last; boolean ok=true, ready=true; boolean sampleReady(){return ready;}
            boolean replaceSample(ItemStack stack,int side){calls++;last=stack;facing=side;return ok;}
        }
        class Preview extends Tx { void selectionChangedByPlayer(){} final Cells cells=new Cells(); Cells selection(){return cells;} }
        class HologramUiModules { final Session session=new Session(); final Preview preview=new Preview(); }
        class Editor extends Tx { final HologramControllerSelection picked=new HologramControllerSelection();
            HologramControllerSelection selection(){return picked;} }
        class HologramWorldTools { static boolean changed(HologramIsoSite site){return true;} }
        class HologramIsoSite { HologramState displayed(){return new HologramState("site");} static HologramIsoSite cur; final Editor editor=new Editor();
            static HologramIsoSite get(){return cur;} }
        class HologramIsoDeclaration { Object history=new Object();
            static HologramState.Cell selectedAt(HologramState s, int x, int y, int z) {
                if(x<0)return null;
                HologramState.Cell c=new HologramState.Cell();c.index=x+10*y+100*z+s.base;return c;
            }
        }
        class HologramIsoStructure extends Editor { HologramState state(){return new HologramState("iso");}
            static final HologramIsoStructure INSTANCE=new HologramIsoStructure();
            boolean open; Object token; HologramIsoDeclaration source=new HologramIsoDeclaration();
            boolean active(){return open;} Object paletteOwner(){return token!=null?token:source;}
        }""",
    PACKAGE + ".Scenario": """
        import java.util.*; import net.minecraft.client.Minecraft; import net.minecraft.item.ItemStack;
        import net.minecraft.client.gui.GuiScreen; import org.lwjgl.opengl.Display;
        public class Scenario {
            static void ok(boolean yes,String what){if(!yes)throw new AssertionError(what);}
            static ItemStack sample(String tag,int n){return new ItemStack("hatch",tag,n,123,true);}
            public static void main(String[] args){
                HologramUiModules ui=new HologramUiModules(); HologramHatchTrayModel m=new HologramHatchTrayModel(ui);
                ItemStack[] bag=HologramPaletteDetail.display; bag[0]=sample("a",41); bag[35]=sample("b",8);
                bag[7]=new ItemStack("stone","",4,0,false);
                ok(m.records() && m.item(0)==bag[0] && m.item(35)==bag[35] && m.count(0)==41,"display numbering");
                HologramHatchBar bar=HologramHatchBar.current;
                for(int i=0;i<36;i++){m.mark(35,i);ok("b".equals(m.item(36+i).tag),"marker local "+i);}
                m.mark(0,0);m.mark(36,35);
                ok("b".equals(m.item(36).tag) && "a".equals(m.item(71).tag),"swap uses display to local");
                m.mark(7,35); m.mark(0,36);m.mark(-1,0);m.mark(72,0);m.remove(36);
                ok("a".equals(m.item(71).tag) && m.item(-1)==null && m.item(72)==null,"hatches and bounds");
                m.remove(17);m.mark(71,17);ok(m.item(71)==null && "a".equals(m.item(53).tag),"move to hole");
                ok(m.count(53)==-1 && m.count(34)==-1 && bag[0].stackSize==41 && bag[35].stackSize==8,"unknown/no debit");
                ok(m.tooltip(53).get(0).equals("hatch") && m.tooltip(53).get(1).contains("unknown"),"unknown tip");
                Minecraft mc=Minecraft.getMinecraft();bar.stock[17]=0L;
                ok(m.tooltip(53).size()==2,"old server: no synthetic source rows");
                bar.detail.get(HologramHatchBar.Source.MAIN)[17]=0L;
                bar.detail.get(HologramHatchBar.Source.PREPAID)[17]=0L;
                List<String> tip=m.tooltip(53);
                ok(tip.size()==4 && tip.get(0).equals("hatch") && tip.get(1).equals("native.tray.total[0]")
                  && tip.get(2).equals("native.tray.source.main[0]") && tip.get(3).equals("native.tray.source.prepaid[0]"),
                  "observed zero and absent sources differ");
                bar.ae[17]=false;ok(m.tooltip(53).contains("native.tray.ae_offline[]"),"explicitly denied AE");
                bar.ae[17]=true;bar.stock[17]=13L;bar.detail.get(HologramHatchBar.Source.MAIN)[17]=7L;
                bar.detail.get(HologramHatchBar.Source.CONTAINERS)[17]=2L;bar.detail.get(HologramHatchBar.Source.AE)[17]=4L;
                tip=m.tooltip(53);ok(tip.size()==6 && tip.get(1).equals("native.tray.total[13]")
                    && tip.contains("native.tray.source.ae[4]") && tip.contains("native.tray.source.containers[2]"),
                    "per-source non-zero readings, including AE");
                bar.stock[17]=0L;
                ok(m.tooltip(35).equals(Collections.singletonList("hatch")) && m.tooltip(71).isEmpty(),"bag/empty tip");
                com.cleanroommc.modularui.api.MCHelper.advanced=true;
                ok(m.tooltip(35).get(1).equals("tier "+m.item(35).damage)
                    && m.tooltip(53).get(1).equals("tier "+m.item(53).damage)
                    && m.tooltip(53).get(2).equals("native.tray.total[0]"), "native lines before stock");
                System.out.println("PASS 36 slots; drag/swap/remove; NBT markers; observed source counts; zero vs unread");

                HologramClient.hatchRecords=false;
                int before=bar.ticks;
                m.tick();m.remove(17);m.mark(35,17);m.choose(53);
                ok(!m.records() && !m.armed() && m.item(53)==null && m.count(53)==-1
                    && bar.ticks==before && m.item(35)==bag[35],"hidden records leave inventory available");
                HologramClient.hatchRecords=true;
                ok(m.records() && "a".equals(m.item(53).tag),"saved markers survive disabling records");
                m.choose(53);ok(m.selected(53) && !m.selected(-1) && ui.preview.calls==0,"arm without selection");
                ui.preview.cells.n=2;ok(!m.apply(3) && ui.preview.calls==0,"sample first cannot paint a group");
                ui.preview.cells.n=1;ok(m.apply(3) && !m.armed() && ui.preview.calls==1 && ui.preview.facing==3
                    && ui.preview.last.stackSize==1 && ui.preview.last.tag.equals("a"),"zero-stock single click");
                ui.preview.cells.n=3;m.choose(35);
                ok(ui.preview.calls==2 && ui.preview.facing==-1 && ui.preview.last.tag.equals("b")
                    && ui.preview.last!=bag[35] && !m.armed(),"group first uses one transaction");
                GuiScreen.ctrl=true;m.choose(0);ok(m.armed() && ui.preview.calls==3,"ctrl retains");
                ui.preview.cells.n=1;ok(m.apply(5) && m.armed() && ui.preview.calls==4,"ctrl repeat");
                GuiScreen.ctrl=false;ok(!m.apply(2) && ui.preview.calls==4 && !m.armed(),"release before next tick");
                GuiScreen.ctrl=true;m.choose(0);GuiScreen.ctrl=false;m.tick();
                ok(!m.armed() && ui.preview.calls==5,"release on tick");
                ui.preview.cells.n=0;m.choose(0);bag[0].stackSize=3;ok(m.armed(),"quantity-only change");
                bag[0].tag="changed";ui.preview.cells.n=1;ok(!m.apply(-1) && ui.preview.calls==5,"in-place NBT change");
                ui.preview.cells.n=0;m.choose(35);bag[35]=null;m.tick();ok(!m.armed(),"inventory slot removed");
                m.choose(0);bag[0].damage++;ok(!m.armed(),"metadata changed");
                m.choose(0);ui.preview.cells.n=1;ui.preview.ok=false;ok(!m.apply(0) && !m.armed(),"rejection propagated");
                System.out.println("PASS immediate batch / deferred single / Ctrl hold-release / changed identity / rejected edit");

                ui.preview.ok=true; GuiScreen.ctrl=true; m.choose(0); ui.preview.ready=false;
                ok(m.defer(1,2,3) && m.defer(4,5,6),"two clicks during replay");
                GuiScreen.ctrl=false; m.tick();ok(!m.armed() && ui.preview.calls==7,"no new stroke after release");
                ui.session.state=new HologramState("a");ui.session.state.base=10;ui.preview.ready=true;
                m.tick();ok(ui.preview.cells.index==331 && ui.preview.calls==8,"first remapped by xyz");
                m.tick();ok(ui.preview.cells.index==664 && ui.preview.calls==9 && !m.armed(),"drain in order");
                GuiScreen.ctrl=true;m.choose(0);ui.preview.ready=false;ok(m.defer(2,1,0),"busy");
                mc.currentScreen=new Object();ui.preview.ready=true;m.tick();
                ok(!m.armed() && ui.preview.calls==10,"queued click does not cross screen");
                GuiScreen.ctrl=false;
                ui.preview.cells.n=0;m.choose(0);ui.session.state=new HologramState("a");ok(m.armed(),"same draft refresh");
                ui.session.state=new HologramState("b");ok(!m.armed(),"switch draft");
                m.choose(0);mc.currentScreen=new Object();ok(!m.armed(),"switch screen");
                m.choose(0);int ticks=bar.ticks;Display.active=false;m.tick();ok(!m.armed() && bar.ticks==ticks,"blur");
                Display.active=true;m.choose(0);m.remove(23);ok(!m.armed(),"right click elsewhere");
                m.choose(0);m.cancel();ok(!m.armed(),"explicit cancel");m.close();ok(bar.closed,"dispose");
                HologramHatchTrayModel w=HologramHatchTrayModel.WORLD;HologramIsoStructure iso=HologramIsoStructure.INSTANCE;
                w.choose(0);ok(!w.armed(),"no world editor");
                iso.open=true;iso.picked.cells.n=1;GuiScreen.ctrl=true;w.choose(0);ok(iso.calls==1 && w.armed(),"ISO route");
                Object history=iso.source.history;iso.source=new HologramIsoDeclaration();iso.source.history=history;
                ok(w.apply(4) && iso.calls==2 && iso.facing==4,"same ISO draft after rebuild");
                iso.token=history;ok(w.armed(),"stable owner token");iso.token=null;
                iso.source=new HologramIsoDeclaration();ok(!w.armed(),"different ISO draft");
                iso.picked.cells.n=0;w.choose(0);HologramIsoSite site=new HologramIsoSite();HologramIsoSite.cur=site;
                site.editor.picked.cells.n=1;ok(!w.apply(2) && site.editor.calls==0 && !w.armed(),"no cross-draft apply");
                w.choose(0);ok(site.editor.calls==1 && iso.calls==2 && w.armed(),"site route");
                w.tick();HologramHatchBar old=HologramHatchBar.current;w.close();w.close();ok(old.closed && !w.armed(),"WORLD close");
                w.tick();ok(HologramHatchBar.current!=old && HologramHatchBar.current.ticks==1 && !w.armed(),"WORLD reopened");
                System.out.println("PASS blueprint/site/ISO; focus/draft/target fences; cancellation; WORLD observer reopened");
            }
        }""",
}


class HatchTrayModelTest(unittest.TestCase):
    def test_production_model(self):
        javac, java = shutil.which("javac"), shutil.which("java")
        if not javac or not java:
            self.skipTest("offline contract fixture requires a JDK")
        with tempfile.TemporaryDirectory(prefix="gtmb-hatch-tray-") as temp:
            base = Path(temp)
            sources = []
            for fqcn, body in SOURCES.items():
                package, name = fqcn.rsplit(".", 1)
                source = base / package.replace(".", "/") / (name + ".java")
                source.parent.mkdir(parents=True, exist_ok=True)
                source.write_text("package " + package + ";\n" + body, encoding="utf-8")
                sources.append(str(source))
            output = base / "classes"
            output.mkdir()
            # The normal production build uses Jabel/Java 8; the fixture uses the host JDK (including newer JDKs).
            subprocess.run([javac, "-proc:none", "-encoding", "UTF-8", "-d", str(output),
                            str(MODEL), *sources], check=True, cwd=base, timeout=90)
            proc = subprocess.run([java, "-cp", str(output), PACKAGE + ".Scenario"],
                                  cwd=base, capture_output=True, text=True, timeout=30)
            self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
            self.assertEqual(proc.stdout.count("PASS "), 3)
            if os.environ.get("HATCH_TRAY_VERBOSE"):
                print(proc.stdout, end="")


if __name__ == "__main__":
    unittest.main()
