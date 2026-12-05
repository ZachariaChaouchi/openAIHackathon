import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Predicate;

final class DailyBrief {
    private static LocalDate date;
    private static Instant retry=Instant.MIN;
    private static final Map<LocalDate,List<PlateNotes.Dish>> week=new TreeMap<>();

    private static void load(LocalDate today,List<PlateNotes.Dish> yesterday){
        if(!today.equals(date)){week.clear();date=today;retry=Instant.MIN;}
        if(!yesterday.isEmpty()) week.put(today.minusDays(1),yesterday);
        if(week.size()==7||Instant.now().isBefore(retry))return;
        try(var pool=Executors.newFixedThreadPool(3)){
            var pending=new LinkedHashMap<LocalDate,CompletableFuture<List<PlateNotes.Dish>>>();
            for(int i=1;i<=7;i++){
                var day=today.minusDays(i);
                if(!week.containsKey(day))pending.put(day,CompletableFuture.supplyAsync(()->PlateNotes.historicalMenu(day),pool));
            }
            pending.forEach((day,task)->{var menu=task.join();if(!menu.isEmpty())week.put(day,menu);});
        }
        retry=Instant.now().plusSeconds(900);
    }

    private static boolean entree(PlateNotes.Dish d){
        String name=d.name().toLowerCase(Locale.ROOT);
        if(d.station().endsWith("Sides")||name.matches(".*( sauce| dressing| broth)$"))return false;
        return name.matches(".*(sandwich|burger|melt|biscuit|chicken|steak|salmon|shrimp|fried rice|pad thai|teriyaki tofu|casserole|quesadilla|pizza|paneer|lasagna).*");
    }

    private static List<String> highlights(List<PlateNotes.Dish> today,List<PlateNotes.Dish> prior,
                                          Predicate<PlateNotes.Dish> select,int limit){
        var old=PlateNotes.recipes(prior.stream().filter(select).toList()).keySet();
        var current=PlateNotes.recipes(today.stream().filter(select).toList());
        var frequency=new HashMap<String,Integer>();
        for(var day:week.values())
            for(var id:PlateNotes.recipes(day.stream().filter(select).toList()).keySet()) frequency.merge(id,1,Integer::sum);
        return current.entrySet().stream().filter(e->!old.contains(e.getKey()))
            .filter(e->frequency.getOrDefault(e.getKey(),0)*2<=week.size())
            .sorted(Comparator.comparingInt(e->frequency.getOrDefault(e.getKey(),0)))
            .limit(limit).map(Map.Entry::getValue).toList();
    }

    private static String chefProfile(List<PlateNotes.Dish> day){
        var dishes=day.stream().filter(d->d.station().equalsIgnoreCase("Chef's Corner")).toList();
        String names=PlateNotes.recipes(dishes).values().toString().toLowerCase(Locale.ROOT);
        if(names.contains("yogurt")&&names.contains("granola")&&names.matches(".*(berry|melon|grapes|pineapple|fruit).*"))
            return "yogurt, fruit and granola";
        return String.join(" and ",dishes.stream().filter(DailyBrief::entree).map(PlateNotes.Dish::name).distinct().limit(2).toList());
    }

    private static void card(StringBuilder out,String title,String description){
        out.append("<article><h2>").append(PlateNotes.esc(title)).append("</h2><p>")
           .append(PlateNotes.esc(description)).append("</p></article>");
    }

    private static Map<String,List<PlateNotes.Dish>> stations(List<PlateNotes.Dish> menu){
        var result=new LinkedHashMap<String,List<PlateNotes.Dish>>();
        for(var dish:menu)result.computeIfAbsent(PlateNotes.menuStation(dish),key->new ArrayList<>()).add(dish);
        return result;
    }

    private static void changeLine(StringBuilder out,String label,List<String> names){
        if(names.isEmpty())return;
        out.append("<p><strong>").append(label).append("</strong> ")
            .append(PlateNotes.esc(names.getFirst()));
        if(names.size()>1)out.append(" <small>+").append(names.size()-1).append(" more</small>");
        out.append("</p>");
    }

    private static void stationRoundup(StringBuilder out,List<PlateNotes.Dish> menu,List<PlateNotes.Dish> prior){
        // Preserve source order within each group, putting entrées first for the short examples.
        var priority=Comparator.comparing(DailyBrief::entree).reversed();
        var current=stations(menu.stream().sorted(priority).toList());
        var previous=stations(prior.stream().sorted(priority).toList());
        var names=new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
        names.addAll(current.keySet());
        names.addAll(previous.keySet());
        var rows=new StringBuilder();
        int count=0;
        for(String name:names){
            var now=current.getOrDefault(name,List.of());
            var before=previous.getOrDefault(name,List.of());
            var added=PlateNotes.difference(now,before);
            var removed=PlateNotes.difference(before,now);
            if(added.isEmpty()&&removed.isEmpty())continue;
            count++;
            rows.append("<article><h3>").append(PlateNotes.esc(name)).append("</h3><div>");
            changeLine(rows,"Added",added);
            changeLine(rows,"Off today",removed);
            rows.append("</div></article>");
        }
        out.append("<section class=roundup><header><h2>Around the hall</h2><span>")
            .append(count).append(count==1?" station changed":" stations changed").append("</span></header>")
            .append(rows).append("</section>");
    }

    static void render(StringBuilder body,LocalDate today,List<PlateNotes.Dish> menu,List<PlateNotes.Dish> yesterday,boolean demo){
        body.append("<section class=brief-cover><small>YAHENTAMITSI · ").append(today.format(DateTimeFormatter.ofPattern("EEEE, MMMM d",Locale.US)))
            .append("</small><h1>New day summary</h1></section>");
        if(demo||menu.isEmpty()){body.append("<p>The daily summary needs a live menu and recent menu history.</p>");return;}
        load(today,yesterday);
        var prior=week.get(today.minusDays(1));
        if(prior==null){body.append("<p>Yesterday’s menu is unavailable for comparison.</p>");return;}
        var cards=new StringBuilder();
        for(String section:List.of("Joe's Grill","Smoothies","Woks")){
            Predicate<PlateNotes.Dish> select=section.equals("Smoothies")
                ? d->d.name().toLowerCase(Locale.ROOT).contains("smoothie")
                : d->d.station().equalsIgnoreCase(section)&&entree(d);
            var names=highlights(menu,prior,select,section.equals("Smoothies")?1:2);
            if(!names.isEmpty())card(cards,section,String.join(" · ",names));
        }
        String before=chefProfile(prior),now=chefProfile(menu);
        var priorChef=PlateNotes.recipes(prior.stream().filter(d->d.station().equalsIgnoreCase("Chef's Corner")).toList()).keySet();
        var currentChef=PlateNotes.recipes(menu.stream().filter(d->d.station().equalsIgnoreCase("Chef's Corner")).toList()).keySet();
        long shared=currentChef.stream().filter(priorChef::contains).count();
        if(!now.isEmpty()&&!before.isEmpty()&&!before.equals(now)&&shared*2<Math.min(priorChef.size(),currentChef.size())){
            boolean weekend=today.getDayOfWeek().getValue()>=6;
            card(cards,weekend?"Weekend at Chef’s Corner":"Chef’s Corner","From "+before+" yesterday to "+now+" today.");
        }
        if(cards.isEmpty()){
            var other=highlights(menu,prior,DailyBrief::entree,2);
            if(!other.isEmpty())card(cards,"Entrée changes",String.join(" · ",other));
        }
        body.append("<p>Changes since yesterday · ").append(week.size()).append(" of 7 previous menus available</p>");
        if(cards.isEmpty())body.append("<p>No major entrée or smoothie changes stood out today.</p>");
        else body.append("<div class=brief>").append(cards).append("</div>");
        stationRoundup(body,menu,prior);
        body.append("<p><a href='/menu'>Explore the full menu</a> · <a href='/updates'>All station updates</a></p>");
    }
}
