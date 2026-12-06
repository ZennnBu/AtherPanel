package dev.zennbu.aetherpanel;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.RegisteredListener;
import org.bukkit.scheduler.BukkitTask;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

public final class AetherProfiler implements Listener {
    private enum Screen { OVERVIEW, DETAIL }
    private static final class Holder implements InventoryHolder {
        final Screen screen; final int page; final String pluginName; Inventory inventory;
        Holder(Screen screen,int page,String pluginName){this.screen=screen;this.page=page;this.pluginName=pluginName;}
        @Override public Inventory getInventory(){return inventory;}
    }
    private record Footprint(Plugin plugin,int listeners,int tasks,int commands) {
        int score(){return listeners+tasks*2+commands;}
    }
    private final AetherPanel owner;
    private final Deque<Long> tickIntervals = new ArrayDeque<>();
    private BukkitTask sampler;
    private long lastTickNanos;
    private long mainThreadId=-1;
    private long lastCpuNanos=-1;
    private long lastCpuWallNanos=-1;
    private double mainThreadCpuPercent=-1;
    private long lastCpuSampleTick;
    private long tickCount;

    public AetherProfiler(AetherPanel owner){this.owner=owner;}

    public void start(){
        if(sampler!=null) sampler.cancel();
        lastTickNanos=0;tickCount=0;
        sampler=Bukkit.getScheduler().runTaskTimer(owner,()->{
            long now=System.nanoTime();
            if(lastTickNanos!=0){
                long interval=now-lastTickNanos;
                tickIntervals.addLast(interval);
                while(tickIntervals.size()>1200)tickIntervals.removeFirst();
            }
            lastTickNanos=now;tickCount++;
            if(mainThreadId<0){
                mainThreadId=Thread.currentThread().getId();
                ThreadMXBean bean=ManagementFactory.getThreadMXBean();
                try{if(bean.isThreadCpuTimeSupported()&&!bean.isThreadCpuTimeEnabled())bean.setThreadCpuTimeEnabled(true);}catch(SecurityException ignored){}
                try{lastCpuNanos=bean.isThreadCpuTimeSupported()?bean.getThreadCpuTime(mainThreadId):-1;}catch(Exception ignored){lastCpuNanos=-1;}
                lastCpuWallNanos=now;
            }
            if(tickCount-lastCpuSampleTick>=20){
                sampleCpu(now);lastCpuSampleTick=tickCount;
            }
        },1L,1L);
    }
    public void stop(){if(sampler!=null){sampler.cancel();sampler=null;}}

    private void sampleCpu(long now){
        try{
            ThreadMXBean bean=ManagementFactory.getThreadMXBean();
            if(!bean.isThreadCpuTimeSupported()||!bean.isThreadCpuTimeEnabled()||mainThreadId<0)return;
            long cpu=bean.getThreadCpuTime(mainThreadId);
            if(cpu>=0&&lastCpuNanos>=0&&lastCpuWallNanos>0&&now>lastCpuWallNanos){
                mainThreadCpuPercent=Math.max(0,Math.min(100,((cpu-lastCpuNanos)*100.0)/(now-lastCpuWallNanos)));
            }
            lastCpuNanos=cpu;lastCpuWallNanos=now;
        }catch(Exception ignored){mainThreadCpuPercent=-1;}
    }

    private static String color(String s){return ChatColor.translateAlternateColorCodes('&',s);}
    private static void put(Inventory inv,int slot,Material material,String name,String... lore){
        ItemStack item=new ItemStack(material);ItemMeta meta=item.getItemMeta();
        if(meta!=null){meta.setDisplayName(color(name));meta.setLore(Arrays.stream(lore).map(AetherProfiler::color).toList());item.setItemMeta(meta);}inv.setItem(slot,item);
    }
    private Inventory menu(Screen screen,int page,String plugin,String title){
        Holder holder=new Holder(screen,page,plugin);Inventory inv=Bukkit.createInventory(holder,54,color(title));holder.inventory=inv;
        for(int i=0;i<54;i++)put(inv,i,Material.BLACK_STAINED_GLASS_PANE,"&8 ");
        return inv;
    }
    private boolean authorized(Player player){
        if(player.isOp()&&owner.getConfig().getBoolean("settings.require-op",true))return true;
        player.closeInventory();player.sendMessage(color("&8[&bAetherPanel&8] &cOP permission required."));return false;
    }
    private List<Footprint> footprints(){
        List<Footprint> result=new ArrayList<>();
        for(Plugin plugin:Bukkit.getPluginManager().getPlugins()){
            int listeners=0,tasks=0,commands=plugin.getDescription().getCommands()==null?0:plugin.getDescription().getCommands().size();
            for(HandlerList handlers:HandlerList.getHandlerLists()){
                for(RegisteredListener listener:handlers.getRegisteredListeners())if(listener.getPlugin().equals(plugin))listeners++;
            }
            for(BukkitTask task:Bukkit.getScheduler().getPendingTasks())if(task.getOwner().equals(plugin))tasks++;
            result.add(new Footprint(plugin,listeners,tasks,commands));
        }
        result.sort(Comparator.comparingInt(Footprint::score).reversed().thenComparing(x->x.plugin().getName(),String.CASE_INSENSITIVE_ORDER));
        return result;
    }
    private double averageMspt(){
        if(tickIntervals.isEmpty())return 0;
        long total=0;for(long value:tickIntervals)total+=value;
        return total/(double)tickIntervals.size()/1_000_000.0;
    }
    private double percentileMspt(double percentile){
        if(tickIntervals.isEmpty())return 0;
        long[] values=tickIntervals.stream().mapToLong(Long::longValue).sorted().toArray();
        int index=(int)Math.ceil(percentile*values.length)-1;
        return values[Math.max(0,Math.min(values.length-1,index))]/1_000_000.0;
    }
    private double maxMspt(){
        long max=0;for(long value:tickIntervals)max=Math.max(max,value);return max/1_000_000.0;
    }
    private String ms(double value){return String.format(Locale.US,"%.2f ms",value);}
    private void openOverview(Player player,int page){
        if(!authorized(player))return;
        Inventory inv=menu(Screen.OVERVIEW,page,null,"&8AetherPanel » Plugin Profiler");
        double[] tps=Bukkit.getTPS();
        Runtime runtime=Runtime.getRuntime();
        long used=(runtime.totalMemory()-runtime.freeMemory())/1_048_576;
        long max=runtime.maxMemory()/1_048_576;
        put(inv,45,Material.CLOCK,"&bServer Tick Analysis","&7Observed avg: &f"+ms(averageMspt()),"&7P95 interval: &f"+ms(percentileMspt(.95)),"&7Peak interval: &f"+ms(maxMspt()),"&7Samples: &f"+tickIntervals.size()+" / 1200");
        put(inv,46,Material.REDSTONE,"&dMain Thread CPU","&7Estimated CPU: &f"+(mainThreadCpuPercent<0?"Unavailable":String.format(Locale.US,"%.1f%%",mainThreadCpuPercent)),"&8Main server thread only");
        put(inv,47,Material.LAPIS_BLOCK,"&aHeap Snapshot","&7Used: &f"+used+" MB","&7Max: &f"+max+" MB");
        put(inv,48,Material.BEACON,"&bTPS Snapshot","&71m: &f"+String.format(Locale.US,"%.2f",tps[0]),"&75m: &f"+String.format(Locale.US,"%.2f",tps[1]),"&715m: &f"+String.format(Locale.US,"%.2f",tps[2]));
        List<Footprint> list=footprints();
        int start=page*36;
        for(int i=0;i<36&&start+i<list.size();i++){
            Footprint f=list.get(start+i);Plugin p=f.plugin();
            put(inv,i,p.isEnabled()?Material.LIME_DYE:Material.GRAY_DYE,(p.isEnabled()?"&a":"&c")+p.getName(),
                    "&7Listeners: &f"+f.listeners(),"&7Scheduled tasks: &f"+f.tasks(),"&7Commands: &f"+f.commands(),
                    "&7Footprint score: &f"+f.score(),"&eClick for details");
        }
        int pages=Math.max(1,(int)Math.ceil(list.size()/36.0));
        put(inv,49,Material.ARROW,"&eBack to Dashboard");
        put(inv,50,Material.MAP,"&bPage "+(page+1)+"/"+pages,"&7Plugins: "+list.size(),"&7Sorted by structural footprint");
        put(inv,51,Material.SUNFLOWER,"&eRefresh Snapshot","&7Recalculate plugin footprint");
        if(page>0)put(inv,52,Material.ARROW,"&ePrevious Page");
        if(page+1<pages)put(inv,53,Material.ARROW,"&eNext Page");
        player.openInventory(inv);
    }
    private void openDetail(Player player,String pluginName){
        if(!authorized(player))return;
        Plugin target=Bukkit.getPluginManager().getPlugin(pluginName);
        if(target==null){player.sendMessage(color("&cPlugin is no longer loaded."));openOverview(player,0);return;}
        Footprint f=footprints().stream().filter(x->x.plugin().equals(target)).findFirst().orElse(null);
        if(f==null)return;
        Inventory inv=menu(Screen.DETAIL,0,pluginName,"&8Profiler » "+pluginName);
        put(inv,10,target.isEnabled()?Material.LIME_DYE:Material.GRAY_DYE,"&b"+target.getName(),
                "&7Version: &f"+target.getDescription().getVersion(),
                "&7State: "+(target.isEnabled()?"&aEnabled":"&cDisabled"));
        put(inv,12,Material.COMPARATOR,"&dEvent Listener Footprint","&7Registered listeners: &f"+f.listeners(),"&8Count of registered event handlers");
        put(inv,14,Material.REPEATER,"&eScheduled Task Footprint","&7Pending tasks: &f"+f.tasks(),"&8Includes currently queued/repeating tasks");
        put(inv,16,Material.COMMAND_BLOCK,"&bCommand Footprint","&7Declared commands: &f"+f.commands());
        put(inv,20,Material.BOOK,"&eDependencies","&7Hard: &f"+String.join(", ",target.getDescription().getDepend()),"&7Soft: &f"+String.join(", ",target.getDescription().getSoftDepend()));
        put(inv,22,Material.CLOCK,"&dServer Tick Context","&7Observed avg interval: &f"+ms(averageMspt()),"&7P95: &f"+ms(percentileMspt(.95)),"&7Peak: &f"+ms(maxMspt()));
        put(inv,24,Material.PAPER,"&cCPU Attribution","&7Per-plugin CPU is not exposed reliably","&7by the Bukkit/Paper plugin API.","&8No fabricated percentages shown");
        put(inv,49,Material.ARROW,"&eBack to Profiler");
        player.openInventory(inv);
    }
    public void open(Player player){openOverview(player,0);}

    @EventHandler public void onClick(InventoryClickEvent event){
        if(!(event.getWhoClicked() instanceof Player player)||!(event.getView().getTopInventory().getHolder() instanceof Holder holder))return;
        event.setCancelled(true);
        if(!authorized(player)||event.getClickedInventory()!=event.getView().getTopInventory())return;
        int slot=event.getRawSlot();
        if(holder.screen==Screen.DETAIL){if(slot==49)openOverview(player,holder.page);return;}
        if(slot==49){player.performCommand("aetherpanel");return;}
        if(slot==51){openOverview(player,holder.page);return;}
        if(slot==52&&holder.page>0){openOverview(player,holder.page-1);return;}
        if(slot==53){int pages=Math.max(1,(int)Math.ceil(Bukkit.getPluginManager().getPlugins().length/36.0));if(holder.page+1<pages)openOverview(player,holder.page+1);return;}
        if(slot>=0&&slot<36){List<Footprint> list=footprints();int index=holder.page*36+slot;if(index<list.size())openDetail(player,list.get(index).plugin().getName());}
    }
    @EventHandler public void onDrag(InventoryDragEvent event){if(event.getView().getTopInventory().getHolder() instanceof Holder)event.setCancelled(true);}
}