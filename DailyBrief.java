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

    private static Map<String,Map<String,String>> selections(List<PlateNotes.Dish> menu){
        var day=mealPeriods(menu);
        var groups=new LinkedHashMap<String,Map<String,String>>();
        var servings=new LinkedHashMap<String,Map<String,List<PlateNotes.Dish>>>();
        for(var dish:menu)if(featuredDish(dish))
            servings.computeIfAbsent(group(dish),key->new LinkedHashMap<>())
                .computeIfAbsent(dish.id(),key->new ArrayList<>()).add(dish);
        servings.forEach((station,items)->{
            var labels=new LinkedHashMap<String,String>();
            items.forEach((id,entries)->labels.put(id,entries.getFirst().name()+" — "+timing(mealPeriods(entries),day)));
            groups.put(station,labels);
        });
        return groups;
    }

    private static String chefProfile(List<PlateNotes.Dish> day){
        var meals=new LinkedHashSet<String>();
        for(String meal:mealPeriods(day)){
            var dishes=day.stream().filter(d->d.station().equalsIgnoreCase("Chef's Corner")&&d.meal().equals(meal)).toList();
            String names=PlateNotes.recipes(dishes).values().toString().toLowerCase(Locale.ROOT);
            if(names.contains("yogurt")&&names.contains("granola")&&names.matches(".*(berry|melon|grapes|pineapple|fruit).*"))meals.add(meal);
        }
        return meals.isEmpty()?"":"Yogurt, fruit and granola — "+timing(meals,mealPeriods(day));
    }

    private static String examples(Map<String,String> from,Map<String,String> other,Map<String,Integer> frequency){
        return from.entrySet().stream().filter(e->!e.getValue().equals(other.get(e.getKey())))
            .sorted(Comparator.comparingInt(e->frequency.getOrDefault(e.getKey(),0)))
            .limit(2).map(Map.Entry::getValue).collect(java.util.stream.Collectors.joining("\n"));
    }

    private static void side(StringBuilder out,String label,String dishes,String empty){
        out.append("<div><small>").append(label).append("</small><p>")
            .append(PlateNotes.esc(dishes.isEmpty()?empty:dishes)).append("</p></div>");
    }

    private static void card(StringBuilder out,String title,String before,String after){
        out.append("<article><h2>").append(PlateNotes.esc(title)).append("</h2><div class=menu-shift>");
        side(out,"Yesterday",before,"No featured removal");
        out.append("<span aria-hidden=true>→</span>");
        side(out,"Today",after,"No featured addition");
        out.append("</div></article>");
    }

    static void render(StringBuilder body,LocalDate today,List<PlateNotes.Dish> menu,List<PlateNotes.Dish> yesterday,boolean demo){
        body.append("<section class=brief-cover><small>YAHENTAMITSI · ").append(today.format(DateTimeFormatter.ofPattern("EEEE, MMMM d",Locale.US)))
            .append("</small><h1>New day summary</h1></section>");
        if(demo||menu.isEmpty()){body.append("<p>The daily summary needs a live menu and recent menu history.</p>");return;}
        load(today,yesterday);
        var prior=week.get(today.minusDays(1));
        if(prior==null){body.append("<p>Yesterday’s menu is unavailable for comparison.</p>");return;}
        var cards=new StringBuilder();
        var unchanged=new StringBuilder();
        var oldGroups=selections(prior);
        var newGroups=selections(menu);
        var frequency=new HashMap<String,Map<String,Integer>>();
        for(var day:week.values())selections(day).forEach((station,items)->{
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
            String before=examples(oldItems,newItems,counts);
            String after=examples(newItems,oldItems,counts);
            String title=station;
            if(station.equals("Chef's Corner")){
                String oldProfile=chefProfile(prior),newProfile=chefProfile(menu);
                if(!oldProfile.equals(newProfile)){
                    if(!oldProfile.isEmpty())before=oldProfile;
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
                unchanged.append("<article><h3>").append(PlateNotes.esc(station)).append("</h3>");
                for(String dish:stable)unchanged.append("<p>").append(PlateNotes.esc(dish)).append("</p>");
                unchanged.append("</article>");
            }
            if(!before.isEmpty()||!after.isEmpty())card(cards,title,before,after);
        }
        body.append("<p>Changes since yesterday · ").append(week.size()).append(" of 7 previous menus available</p>");
        if(!cards.isEmpty())body.append("<div class=brief>").append(cards).append("</div>");
        if(!unchanged.isEmpty()||cards.isEmpty()){
            body.append("<section class=stable-menu><h2>No changes</h2>");
            if(unchanged.isEmpty())body.append("<p>No featured dishes were listed for either day.</p>");
            else body.append("<div class=stable-grid>").append(unchanged).append("</div>");
            body.append("</section>");
        }
        body.append("<p><a href='/menu'>Explore the full menu</a> · <a href='/updates'>All station updates</a></p>");
    }
}
