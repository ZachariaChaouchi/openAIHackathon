import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.*;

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

    private static boolean featuredDish(PlateNotes.Dish dish){
        String name=dish.name().toLowerCase(Locale.ROOT);
        if(PlateNotes.pantryStaples.values().stream().anyMatch(name::matches))return false;
        if(name.matches("^(chopped|diced|shredded|sliced|grated|julienne) .*")
            ||name.matches(".* (bits|crumbles|sauce|dressing|syrup|seasoning|topping)$"))return false;
        return entree(dish)||name.matches(".*(smoothie|pancake|french toast|omelet|scrambled egg|waffle|pasta|ravioli|lasagna|linguine|noodle salad|stir fry|baked fish|fried fish|curry|panini|enchilada|taco|soup|stew|cake|pudding|sorbet|ice cream).*");
    }

    private static String group(PlateNotes.Dish dish){
        return dish.name().toLowerCase(Locale.ROOT).contains("smoothie")?"Smoothies":PlateNotes.menuStation(dish);
    }

    private static String timing(Set<String> served,Set<String> day){
        if(served.size()>1&&served.equals(day))return "All day";
        if(served.size()==1){
            String meal=served.iterator().next();
            if(meal.equalsIgnoreCase("Breakfast"))return "Breakfast only";
            if(meal.equalsIgnoreCase("Brunch"))return "Breakfast only (brunch)";
            if(meal.equalsIgnoreCase("Lunch")||meal.equalsIgnoreCase("Dinner"))return "Afternoon only ("+meal.toLowerCase(Locale.ROOT)+")";
        }
        if(served.contains("Lunch")&&served.contains("Dinner")&&served.size()==2)return "Afternoon only (lunch and dinner)";
        return String.join(" and ",served);
    }

    private static Set<String> mealPeriods(List<PlateNotes.Dish> menu){
        var result=new LinkedHashSet<String>();
        for(var d:menu)result.add(d.meal());
        return result;
    }

    private static Map<String,Map<String,String>> selections(List<PlateNotes.Dish> menu,String label){
        var groups=new LinkedHashMap<String,Map<String,String>>();
        var servings=new LinkedHashMap<String,Map<String,List<PlateNotes.Dish>>>();
        for(var dish:menu)if(featuredDish(dish)&&!PlateNotes.Catalogue.fixture(dish.id()))
            servings.computeIfAbsent(group(dish),key->new LinkedHashMap<>())
                .computeIfAbsent(dish.id(),key->new ArrayList<>()).add(dish);
        servings.forEach((station,items)->{
            var labels=new LinkedHashMap<String,String>();
            items.forEach((id,entries)->labels.put(id,entries.getFirst().name()+" — "+label));
            groups.put(station,labels);
        });
        return groups;
    }

    static boolean yogurtCombo(List<PlateNotes.Dish> menu,String service){
        return !chefProfile(daypartMenu(menu,service),service).isEmpty();
    }

    private static String chefProfile(List<PlateNotes.Dish> day,String service){
        var meals=new LinkedHashSet<String>();
        for(String meal:mealPeriods(day)){
            var dishes=day.stream().filter(d->d.station().equalsIgnoreCase("Chef's Corner")&&d.meal().equals(meal)).toList();
            String names=PlateNotes.recipes(dishes).values().toString().toLowerCase(Locale.ROOT);
            if(names.contains("yogurt")&&names.contains("granola")&&names.matches(".*(berry|melon|grapes|pineapple|fruit).*"))meals.add(meal);
        }
        return meals.isEmpty()?"":"Yogurt, fruit and granola — "+service;
    }

    private static String examples(Map<String,String> from,Map<String,String> other,Map<String,Integer> frequency){
        return from.entrySet().stream().filter(e->!e.getValue().equals(other.get(e.getKey())))
            .sorted(Comparator.comparingInt(e->frequency.getOrDefault(e.getKey(),0)))
            .map(Map.Entry::getValue).collect(java.util.stream.Collectors.joining("\n"));
    }

    private static List<PlateNotes.Dish> daypartMenu(List<PlateNotes.Dish> menu,String part){
        if(menu==null) return List.of();
        return menu.stream().filter(d->PlateNotes.servedAt(d,part)).toList();
    }
    private static List<PlateNotes.Dish> visible(List<PlateNotes.Dish> menu,LocalDate day,String part){
        if(menu==null||day==null) return List.of();
        return daypartMenu(menu,part).stream().filter(d->!PlateNotes.hiddenAt(day.toString(),part,d.id())).toList();
    }

    private static int cards(String dishes){
        int count=0;
        for(String line:dishes.split("\n",-1)){
            if(line.isBlank()) continue;
            int cut=line.indexOf(" — ");
            String name=cut<0?line:line.substring(0,cut);
            if(name.equalsIgnoreCase("Yogurt, fruit and granola")){count++;continue;}
            var dish=PlateNotes.findNamed(name);
            if(dish!=null&&PlateNotes.eatenAlone(dish)) count++;
        }
        return count;
    }
    private static void plates(StringBuilder out,String dishes,String user,String back,int cols){
        out.append("<div class='plate-grid cols-").append(cols).append("'>");
        for(String line:dishes.split("\n",-1)){
            if(line.isBlank()) continue;
            int cut=line.indexOf(" — ");
            String name=cut<0?line:line.substring(0,cut);
            if(name.equalsIgnoreCase("Yogurt, fruit and granola")){
                PlateNotes.comboCard(out,name,cut<0?"":line.substring(cut+3),"combo-yogurt",user,back);
                continue;
            }
            var dish=PlateNotes.findNamed(name);
            if(dish==null||!PlateNotes.eatenAlone(dish)){
                if(dish==null) out.append("<p>").append(PlateNotes.esc(line)).append("</p>");
                continue;
            }
            PlateNotes.plateCard(out,dish,cut<0?"":line.substring(cut+3),user,back);
        }
        out.append("</div>");
    }

    private static void card(StringBuilder out,String title,String dishes,String user,String back,int span,int cols){
        out.append("<article class=span-").append(span).append("><h2>").append(PlateNotes.esc(title)).append("</h2>");
        plates(out,dishes,user,back,cols);
        out.append("</article>");
    }

    static void render(StringBuilder body,LocalDate today,List<PlateNotes.Dish> menu,List<PlateNotes.Dish> yesterday,boolean demo,String user,String meal){
        String selected=PlateNotes.service(meal);
        body.append("<section class=brief-cover><small>YAHENTAMITSI · ").append(today.format(DateTimeFormatter.ofPattern("EEEE, MMMM d",Locale.US)))
            .append("</small><h1>New day summary</h1></section>");
        PlateNotes.mealTabs(body,selected,"/");
        if(demo||menu.isEmpty()){body.append("<p>The daily summary needs a live menu and recent menu history.</p>");return;}
        load(today,yesterday);
        if(week.get(today.minusDays(1))==null){body.append("<p>Yesterday’s menu is unavailable for comparison.</p>");return;}
        for(var entry:week.entrySet()) PlateNotes.Catalogue.note(entry.getValue(),entry.getKey().toString());
        PlateNotes.Catalogue.note(menu,today.toString());
        try{PlateNotes.Catalogue.save();}catch(java.io.IOException ignored){}
        String label=today.equals(LocalDate.now(PlateNotes.ZONE))?"Today":today.format(DateTimeFormatter.ofPattern("EEEE, MMMM d",Locale.US));
        body.append("<p>").append(label).append(" · ").append(week.size()).append(" of 7 previous menus checked</p>");
        for(String service:List.of("Breakfast","Lunch","Dinner")){
            body.append("<div class=meal-panel data-meal=").append(service).append(service.equals(selected)?">":" hidden>");
            serviceSummary(body,today,menu,service,user);
            body.append("</div>");
        }
    }
    private static void serviceSummary(StringBuilder body,LocalDate today,List<PlateNotes.Dish> menu,String selected,String user){
        String back=PlateNotes.withDay("/?meal="+selected);
        var prior=visible(week.get(today.minusDays(1)),today.minusDays(1),selected);
        var todayMenu=visible(menu,today,selected);
        var changedTitles=new ArrayList<String>();
        var changedDishes=new ArrayList<String>();
        var stableTitles=new ArrayList<String>();
        var stableDishes=new ArrayList<String>();
        var oldGroups=selections(prior,selected);
        var newGroups=selections(todayMenu,selected);
        var frequency=new HashMap<String,Map<String,Integer>>();
        for(var entry:week.entrySet())selections(visible(entry.getValue(),entry.getKey(),selected),selected).forEach((station,items)->{
            var counts=frequency.computeIfAbsent(station,key->new HashMap<>());
            items.keySet().forEach(id->counts.merge(id,1,Integer::sum));
        });
        var groups=new LinkedHashSet<>(List.of("Joe's Grill","Smoothies","Woks","Chef's Corner"));
        groups.addAll(newGroups.keySet());
        groups.addAll(oldGroups.keySet());
        for(String station:groups){
            var oldItems=oldGroups.getOrDefault(station,Map.of());
            var newItems=newGroups.getOrDefault(station,Map.of());
            var counts=frequency.getOrDefault(station,Map.of());
            String after=examples(newItems,oldItems,counts);
            String title=station;
            if(station.equals("Chef's Corner")){
                String oldProfile=chefProfile(prior,selected),newProfile=chefProfile(todayMenu,selected);
                if(!oldProfile.equals(newProfile)){
                    if(!newProfile.isEmpty())after=newProfile;
                    if(today.getDayOfWeek().getValue()>=6)title="Weekend at Chef’s Corner";
                }else if(!newProfile.isEmpty()){
                    newItems=new LinkedHashMap<>(newItems);
                    oldItems=new LinkedHashMap<>(oldItems);
                    newItems.put("chef-breakfast",newProfile);
                    oldItems.put("chef-breakfast",oldProfile);
                }
            }
            var stable=new ArrayList<String>();
            for(var item:newItems.entrySet())
                if(item.getValue().equals(oldItems.get(item.getKey())))stable.add(item.getValue());
            if(!stable.isEmpty()){
                String listed=String.join("\n",stable);
                if(cards(listed)>0){stableTitles.add(station);stableDishes.add(listed);}
            }
            if(!after.isEmpty()&&cards(after)>0){changedTitles.add(title);changedDishes.add(after);}
        }
        if(!changedTitles.isEmpty()){
            body.append("<div class=brief>");
            writePacked(body,changedTitles,changedDishes,user,back,true);
            body.append("</div>");
        }
        if(!stableTitles.isEmpty()||changedTitles.isEmpty()){
            body.append("<section class=stable-menu><h2>No changes</h2>");
            if(stableTitles.isEmpty())body.append("<p>No featured dishes were listed for either day.</p>");
            else{
                body.append("<div class=stable-grid>");
                writePacked(body,stableTitles,stableDishes,user,back,false);
                body.append("</div>");
            }
            body.append("</section>");
        }
        body.append("<p><a href='").append(PlateNotes.esc(PlateNotes.withDay("/menu?meal="+selected))).append("'>Explore the full menu</a></p>");
    }
    private static void writePacked(StringBuilder out,List<String> titles,List<String> dishes,String user,String back,boolean changed){
        int[] counts=new int[dishes.size()];
        for(int i=0;i<dishes.size();i++) counts[i]=cards(dishes.get(i));
        int[][] layout=PlateNotes.packSpans(counts);
        for(int[] place:layout){
            int src=place[0];
            if(changed) card(out,titles.get(src),dishes.get(src),user,back,place[1],place[2]);
            else{
                out.append("<article class=span-").append(place[1]).append("><h3>").append(PlateNotes.esc(titles.get(src))).append("</h3>");
                plates(out,dishes.get(src),user,back,place[2]);
                out.append("</article>");
            }
        }
    }
}
