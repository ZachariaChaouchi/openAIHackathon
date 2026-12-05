import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.*;
import javax.swing.text.html.*;
import javax.swing.text.html.parser.ParserDelegator;
import javax.swing.text.MutableAttributeSet;

public class PlateNotes {
    static final ZoneId ZONE=ZoneId.of("America/New_York");
    static final String SOURCE="https://nutrition.umd.edu/";
    static final HttpClient client=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    static final Path data=Path.of(System.getenv().getOrDefault("DATA_DIR","plate-data"));
    static final Properties reviews=new Properties();
    static List<Dish> dishes=List.of();
    static String date="", updated="", warning="";
    static Instant retry=Instant.MIN;
    static boolean demo;
    record Dish(String meal,String station,String id,String name) {}
    static String get(String url)throws Exception {
        var response=client.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build(),HttpResponse.BodyHandlers.ofString());
        if(response.statusCode()!=200) throw new IOException("Menu unavailable");
        return response.body();
    }
    static String attr(String tag,String key){
        var m=Pattern.compile("(?i)\\s"+key+"\\s*=\\s*['\"]([^'\"]*)['\"]").matcher(tag);
        return m.find()?m.group(1):"";
    }
    static String plain(String html)throws IOException {
        var out=new StringBuilder();
        new ParserDelegator().parse(new StringReader(html),new HTMLEditorKit.ParserCallback(){
            public void handleText(char[] t,int pos){out.append(t);}
        },true);
        return out.toString().trim();
    }
    static List<Dish> parse(String html)throws Exception {
        var meals=new HashMap<String,String>();
        var links=Pattern.compile("(?is)<a\\b([^>]*)>(.*?)</a>").matcher(html);
        while(links.find()){
            String id=attr(" "+links.group(1),"id");
            if(id.startsWith("tab-")) meals.put(attr(" "+links.group(1),"href").replace("#",""),plain(links.group(2)));
            if(id.matches("meal_\\d+_tab")) meals.put(id.replace("_tab","_content"),plain(links.group(2)));
        }
        var tokens=Pattern.compile("(?is)<div\\b[^>]*\\bid=['\"](?:meal_\\d+_content|pane-\\d+)['\"][^>]*>|<h[1-6]\\b[^>]*>.*?</h[1-6]>|<a\\b[^>]*href=['\"][^'\"]*label\\.aspx[^'\"]*['\"][^>]*>.*?</a>").matcher(html);
        var found=new LinkedHashSet<Dish>();
        String meal="Menu",station="Menu";
        while(tokens.find()){
            String token=tokens.group(),lower=token.toLowerCase(Locale.ROOT);
            if(lower.startsWith("<div")){
                String id=attr(token,"id");
                meal=meals.getOrDefault(id,"Meal "+id);station="Menu";
            }else if(lower.startsWith("<h")){station=plain(token);}
            else{
                var code=Pattern.compile("(?i)RecNumAndPort=([0-9A-Za-z-]+)").matcher(token);
                String name=plain(token);
                if(code.find()&&!name.isBlank())found.add(new Dish(meal,station,code.group(1),name));
            }
        }
        return List.copyOf(found);
    }
    static void save(Properties p,Path dest)throws IOException{
        Path tmp=Files.createTempFile(data,"save",".tmp");
        try(var os=Files.newOutputStream(tmp)){p.store(os,null);}
        Files.move(tmp,dest,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }
    static Properties read(Path file)throws IOException{
        var p=new Properties();
        if(Files.exists(file))try(var in=Files.newInputStream(file)){p.load(in);}
        return p;
    }
    static List<Dish> previous=List.of();
    static String notes="";
    static String menuUrl(LocalDate day){
        return SOURCE+"?locationNum=19&dtdate="+day.format(DateTimeFormatter.ofPattern("M/d/yyyy"));
    }
    static Map<String,String> recipes(List<Dish> menu){
        var result=new LinkedHashMap<String,String>();
        for(Dish dish:menu) result.putIfAbsent(dish.id,dish.name);
        return result;
    }
    static List<String> difference(List<Dish> left,List<Dish> right){
        var result=recipes(left);
        result.keySet().removeAll(recipes(right).keySet());
        return List.copyOf(result.values());
    }
    static List<Dish> historicalMenu(LocalDate day){
        Path cache=data.resolve(day+".properties");
        try{
            var cached=parse(read(cache).getProperty("html",""));
            if(!cached.isEmpty()) return cached;
            String html=get(menuUrl(day));
            var menu=parse(html);
            if(!menu.isEmpty()){
                var saved=new Properties(); saved.setProperty("html",html); save(saved,cache);
            }
            return menu;
        }catch(Exception unavailable){return List.of();}
    }
    static void loadPrevious(LocalDate day){previous=historicalMenu(day);}
    record StationChange(String station,List<String> added,List<String> removed) {}
    static List<StationChange> changes=List.of();
    static Map<String,List<Dish>> byStation(List<Dish> menu){
        var stations=new LinkedHashMap<String,List<Dish>>();
        for(Dish dish:menu) stations.computeIfAbsent(dish.station,k->new ArrayList<>()).add(dish);
        return stations;
    }
    static List<StationChange> stationChanges(){
        var today=byStation(dishes);
        var yesterday=byStation(previous);
        var stations=new LinkedHashSet<>(today.keySet());
        stations.addAll(yesterday.keySet());
        var result=new ArrayList<StationChange>();
        for(String station:stations){
            var current=today.getOrDefault(station,List.of());
            var baseline=yesterday.getOrDefault(station,List.of());
            var added=difference(current,baseline);
            var removed=difference(baseline,current);
            if(!added.isEmpty()||!removed.isEmpty()) result.add(new StationChange(station,added,removed));
        }
        return result;
    }
    static void showChanges(StringBuilder body){
        body.append("<h1>Menu updates</h1><p>").append(LocalDate.parse(date).minusDays(1)).append(" → ").append(date).append("</p>");
        if(previous.isEmpty()||dishes.isEmpty()){
            body.append("<p>Waiting for both menus.</p>");
            return;
        }
        if(!notes.isBlank()) body.append("<p>").append(esc(notes)).append("</p>");
        if(changes.isEmpty()) body.append("<p>Every station has the same dishes as yesterday.</p>");
        body.append("<div class=controls><label>Find a station or dish <input id=find type=search placeholder='Search updates'></label><div class=filters role=group aria-label='Filter updates'>");
        for(String label:List.of("All changes","Added","Removed"))
            body.append("<button type=button aria-pressed='").append(label.equals("All changes")).append("' data-filter='").append(label).append("'>").append(label).append("</button>");
        body.append("</div></div><p id=match aria-live=polite></p>");
        for(var change:changes){
            body.append("<section class=station><h2>").append(esc(change.station)).append("</h2><div class=columns>");
            changeCards(body,"Added",change.added);
            changeCards(body,"Removed",change.removed);
            body.append("</div></section>");
        }
    }
    static void changeCards(StringBuilder body,String kind,List<String> names){
        if(names.isEmpty()) return;
        body.append("<div class=group data-kind='").append(kind).append("'><h3>").append(kind).append(" <small>").append(names.size()).append("</small></h3>");
        for(String name:names)body.append("<div class=dish>").append(esc(name)).append("</div>");
        body.append("</div>");
    }
    static synchronized void refresh(){
        String today=LocalDate.now(ZONE).toString();
        if(today.equals(date)&&Instant.now().isBefore(retry))return;
        if(!today.equals(date)){date=today;previous=List.of();notes="";dishes=List.of();updated="";}
        if(demo){
            dishes=List.of(new Dish("Lunch","Grill","sample1","Grilled chicken sandwich"),new Dish("Lunch","Garden","sample2","Roasted vegetable bowl"),new Dish("Lunch","Grill Sides","sample4","Seasoned fries"),new Dish("Dinner","Grill","sample3","Black bean burger"));
            warning="Sample menu for testing";retry=Instant.now().plusSeconds(300);return;
        }
        loadPrevious(LocalDate.parse(today).minusDays(1));
        Path cache=data.resolve(today+".properties");
        try{
            Properties cached=read(cache);
            String html=cached.getProperty("html","");
            if(!html.isEmpty()&&dishes.isEmpty()){dishes=parse(html);updated=cached.getProperty("time","");}
            if(dishes.isEmpty()){
                try(var snapshot=PlateNotes.class.getResourceAsStream("/"+today+".properties")){
                    if(snapshot!=null){
                        var bundled=new Properties();
                        bundled.load(snapshot);
                        dishes=parse(bundled.getProperty("html",""));
                        updated=bundled.getProperty("time","");
                    }
                }
            }
            String page=get(menuUrl(LocalDate.parse(today)));
            var fresh=parse(page);
            if(fresh.isEmpty())throw new IOException("No dishes found");
            String time=Instant.now().toString();
            var next=new Properties();next.setProperty("html",page);next.setProperty("time",time);save(next,cache);
            dishes=fresh;updated=time;warning="";retry=Instant.now().plusSeconds(1800);
        }catch(Exception e){
            warning=dishes.isEmpty()?"Today's menu is unavailable. Try again shortly.":"Showing the last saved menu for today.";
            retry=Instant.now().plusSeconds(120);
        }
        if(!previous.isEmpty()&&!dishes.isEmpty()){
            changes=stationChanges();
            var facts=new StringBuilder();
            for(var c:changes) facts.append(c.station).append(" | New: ").append(c.added)
                .append(" | Only yesterday: ").append(c.removed).append("\n");
            notes=changes.isEmpty()?"":MenuSummary.describe(facts.toString(),data);
        }else retry=Instant.now().plusSeconds(120);
    }
    static String esc(String s){return s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;");}
    static void filterLink(StringBuilder body,String label,String meal,String type,boolean active){
        body.append("<a class='").append(active?"active":"").append("' href='/menu?meal=").append(enc(meal))
            .append("&amp;type=").append(enc(type)).append("'>").append(esc(label)).append("</a>");
    }
    static String dishType(Dish d){
        String station=d.station.toLowerCase(Locale.ROOT), name=d.name.toLowerCase(Locale.ROOT);
        if(station.matches(".*\\b(sides?|condiments?|toppings?|dressings?|ingredients?|desserts?|beverages?)\\b.*")) return "Sides & ingredients";
        if(name.matches(".*\\b(burger|sandwich|bowl|pizza|wrap|taco|burrito|stew|soup)\\b.*")) return "Mains";
        if(station.contains("salad bar") || name.matches(".*\\b(sauce|syrup|fries|ketchup|mustard|butter|dressing|rolls?|potatoes|broccoli|rice|lettuce|salsa|croutons|shredded|diced|sliced)\\b.*")) return "Sides & ingredients";
        return "Mains";
    }
    static String key(Dish d){return date+"|"+d.meal+"|"+d.station+"|"+d.id;}
    static Map<String,String> fields(String s){
        var map=new HashMap<String,String>();
        for(String pair:s.split("&")){var parts=pair.split("=",2);if(parts.length==2)map.put(parts[0],URLDecoder.decode(parts[1],StandardCharsets.UTF_8));}
        return map;
    }
    static String enc(String s){return URLEncoder.encode(s,StandardCharsets.UTF_8);}
    static final List<String> pages=List.of("/","/menu","/ingredients","/updates","/recipes");
    static final List<String> labels=List.of("Home","Full menu","Ingredients","Updates","Create recipes with AI");
    static final Map<String,String> halls=Map.of("19","Yahentamitsi","16","South Campus","51","251 North");
    static StringBuilder navigation(String page,String hall){
        var body=new StringBuilder("<header><div class=mast><a href=/>Hungry Terps<span class=dot>.</span></a><span>COLLEGE PARK, MD</span></div></header><main>");
        body.append("<form class=hall method=get><label for=hall>Dining hall</label> <select id=hall name=hall onchange='this.form.submit()'>");
        for(String id:List.of("19","16","51")) body.append("<option value='").append(id)
            .append(id.equals(hall)?"' selected>":"'>").append(halls.get(id)).append("</option>");
        body.append("</select><noscript><button>Switch hall</button></noscript></form><nav aria-label='Pages'>");
        for(int i=0;i<pages.size();i++)body.append("<a ").append(page.equals(pages.get(i))?"class=active aria-current=page ":"")
            .append("href='").append(pages.get(i)).append("?hall=").append(hall).append("'>").append(labels.get(i)).append("</a>");
        return body.append("</nav>");
    }
    static void handle(HttpExchange x)throws Exception{
        if(x.getRequestURI().getPath().equals("/recipe-research")){
            RecipeResearch.handle(x);
            return;
        }
        synchronized(PlateNotes.class){handlePage(x);}
    }
    static void handlePage(HttpExchange x)throws Exception{
        String page=x.getRequestURI().getPath();
        if(!pages.contains(page)){respond(x,404,"Page unavailable");return;}
        var q=fields(Objects.toString(x.getRequestURI().getRawQuery(),""));
        if(page.equals("/")&&(q.containsKey("dish")||q.containsKey("meal")||x.getRequestMethod().equals("POST"))) page="/menu";
        String hall=q.getOrDefault("hall","19");
        if(!halls.containsKey(hall)){respond(x,404,"Unknown dining hall");return;}
        StringBuilder body=navigation(page,hall);
        if(!hall.equals("19")||page.equals("/recipes")||!page.equals("/menu")&&x.getRequestMethod().equals("POST")){
            if(!x.getRequestMethod().equals("GET")){respond(x,405,"Method unavailable");return;}
            if(hall.equals("19")){
                refresh();
                body.append(recipePage).append("<div hidden id=inventory>");
                for(var d:dishes) body.append("<span data-station='").append(esc(d.station).replace("'","&#39;")).append("' data-meal='").append(esc(d.meal).replace("'","&#39;")).append("'>").append(esc(d.name)).append("</span>");
                body.append("</div>");
            }
            respond(x,200,layout+body+"</main>");return;
        }
        refresh();
        String cookie=Optional.ofNullable(x.getRequestHeaders().getFirst("Cookie")).orElse("");
        var match=Pattern.compile("(?:^|;\\s*)plate=([a-f0-9-]{36})(?:;|$)").matcher(cookie);
        String user=match.find()?match.group(1):UUID.randomUUID().toString();
        x.getResponseHeaders().add("Set-Cookie","plate="+user+"; Path=/; HttpOnly; SameSite=Strict; Max-Age=31536000");
        String selected=q.getOrDefault("dish","");
        if(x.getRequestMethod().equals("POST")){
            byte[] bytes=x.getRequestBody().readNBytes(8193);
            if(bytes.length>8192){respond(x,413,"Review too long");return;}
            var form=fields(new String(bytes,StandardCharsets.UTF_8));
            selected=form.getOrDefault("dish","");
            String rating=form.getOrDefault("rating",""),note=form.getOrDefault("note","").strip();
            String target=selected;
            if(!rating.matches("[1-5]")||note.length()>500||dishes.stream().noneMatch(d->key(d).equals(target))){respond(x,400,"Invalid review or serving");return;}
            var next=new Properties();next.putAll(reviews);next.setProperty(selected+"|"+user,rating+note);
            save(next,data.resolve(demo?"demo-reviews.properties":"reviews.properties"));reviews.putAll(next);
            x.getResponseHeaders().set("Location","/menu?dish="+enc(selected));x.sendResponseHeaders(303,-1);x.close();return;
        }
        if(!x.getRequestMethod().equals("GET")){respond(x,405,"Method unavailable");return;}
        if(page.equals("/")){
            DailyBrief.render(body,LocalDate.parse(date),dishes,previous,demo);
            respond(x,200,layout+body+"</main>");return;
        }
        if(page.equals("/updates")){
            showChanges(body);
            respond(x,200,layout+body+"</main>");return;
        }
        if(page.equals("/ingredients")){
            showIngredients(body);
            respond(x,200,layout+body+"</main>");return;
        }
        Dish chosen=null;
        for(Dish d:dishes)if(key(d).equals(selected))chosen=d;
        if(chosen==null){
            body.append("<section class=cover><small>DINING GUIDE &nbsp;/&nbsp; ").append(date).append("</small><h1>Yahentamitsi</h1><p>Dining hall menu &amp; student reviews</p><div class=napkin aria-hidden=true><i></i></div></section>");
            if(!warning.isBlank())body.append("<aside>").append(esc(warning)).append("</aside>");
            if(!updated.isBlank())body.append("<small>Updated ").append(Instant.parse(updated).atZone(ZONE).format(DateTimeFormatter.ofPattern("h:mm a z"))).append("</small>");

            var meals=new LinkedHashSet<String>();
            meals.add("All meals");
            for(Dish d:dishes) meals.add(d.meal);
            String meal=q.getOrDefault("meal","All meals");
            String type=q.getOrDefault("type","All items");
            body.append("<nav aria-label='Choose meal'>");
            for(String m:meals) filterLink(body,m,m,type,m.equals(meal));
            body.append("</nav><nav aria-label='Choose item type'>");
            for(String t:List.of("All items","Mains","Sides & ingredients")) filterLink(body,t,meal,t,t.equals(type));
            body.append("</nav>");
            var visibleDishes=dishes.stream()
                .filter(d->meal.equals("All meals")||meal.equals(d.meal))
                .filter(d->type.equals("All items")||type.equals(dishType(d)))
                .toList();
            renderMenuStations(body,visibleDishes);
            if(visibleDishes.isEmpty()) body.append("<p>No items match these filters.</p>");
        }else{
            String prefix=key(chosen)+"|",mine=reviews.getProperty(prefix+user,"");
            body.append("<a href='/menu?meal=").append(enc(chosen.meal)).append("'>← Menu</a><p>").append(esc(chosen.meal+" · "+chosen.station)).append("</p><h1>").append(esc(chosen.name)).append("</h1><form method=post><input type=hidden name=dish value=\"").append(esc(selected)).append("\"><fieldset><legend>Your rating</legend>");
            for(int n=1;n<=5;n++)body.append("<label><input required type=radio name=rating value=").append(n).append(mine.startsWith(""+n)?" checked":"").append(">").append(n).append("★</label>");
            body.append("</fieldset><label>Your review (optional)<textarea maxlength=500 name=note>").append(esc(mine.isEmpty()?"":mine.substring(1))).append("</textarea></label><button>Save review</button></form><h2>Student reviews</h2>");
            int count=0;
            for(String k:reviews.stringPropertyNames()){
                var parts=k.split("\\|",-1);
                if(parts[3].equals(chosen.id)){count++;String v=reviews.getProperty(k);body.append("<article><b>").append(v.charAt(0)).append(" / 5 ★</b> · ").append(esc(parts[0]+" · "+parts[1])).append("<p>").append(esc(v.substring(1))).append("</p></article>");}
            }
            if(count==0)body.append("<p>Be the first to review this dish.</p>");
        }
        body.append("</main>");
        respond(x,200,layout+body);
    }
    static String menuStation(Dish dish){
        return dish.station.equals("Good Food GF Sides") ? "Good Food Gluten Free" : dish.station.replaceFirst(" Sides$", "");
    }
    static void renderMenuStations(StringBuilder body,List<Dish> visibleDishes){
        var menuStations=new LinkedHashMap<String,List<Dish>>();
        for(Dish d:visibleDishes){
            String station=menuStation(d);
            menuStations.computeIfAbsent(station,k->new ArrayList<>()).add(d);
        }
        for(var station:menuStations.entrySet()){
            body.append("<details class=menu-station><summary>").append(esc(station.getKey())).append("</summary>");
            var stationMeals=new LinkedHashMap<String,List<Dish>>();
            for(Dish d:station.getValue()) stationMeals.computeIfAbsent(d.meal,k->new ArrayList<>()).add(d);
            for(var stationMeal:stationMeals.entrySet()){
                body.append("<div class=station-meal><h3>").append(esc(stationMeal.getKey())).append("</h3>");
                for(Dish d:stationMeal.getValue()){
                    var scores=new IntSummaryStatistics();
                    for(String k:reviews.stringPropertyNames())if(k.split("\\|",-1)[3].equals(d.id))scores.accept(reviews.getProperty(k).charAt(0)-'0');
                    body.append("<a class=row href='/menu?dish=").append(enc(key(d))).append("'><b>").append(esc(d.name)).append("</b><span>").append(scores.getCount()==0?"Rate dish":String.format(Locale.US,"★ %.1f (%d)",scores.getAverage(),scores.getCount())).append(" ›</span></a>");
                }
                body.append("</div>");
            }
            body.append("</details>");
        }
    }
    static final Map<String,String> pantryStaples=Map.ofEntries(
        Map.entry("Hot sauces","(?:.*\\b)?hot sauces?"),
        Map.entry("Cinnamon","(?:ground )?cinnamon"),
        Map.entry("Honey","(?:pure |clover |wildflower )?honey"),
        Map.entry("Peanut butter","(?:creamy |crunchy )?peanut butter(?: packets?)?"),
        Map.entry("Jelly or jam","(?:grape |strawberry |raspberry |mixed fruit )?(?:jelly|jam)(?: packets?)?"),
        Map.entry("Cereal","cereal(?: .+)?"),
        Map.entry("White bread","(?:pullman )?white bread(?: sliced)?"),
        Map.entry("Wheat or grain bread","(?:pullman )?(?:whole wheat|whole grain|multigrain|wheat) bread(?: sliced)?")
    );
    static boolean isIngredient(Dish dish){
        if(dishType(dish).equals("Sides & ingredients")) return true;
        String name=dish.name.toLowerCase(Locale.ROOT);
        return pantryStaples.values().stream().anyMatch(name::matches);
    }
    static void showIngredients(StringBuilder body){
        body.append("<h1>Ingredients</h1><p>Yahentamitsi · ").append(date).append("</p>");
        if(!warning.isBlank())body.append("<aside>").append(esc(warning)).append("</aside>");
        var ingredients=dishes.stream().filter(PlateNotes::isIngredient).toList();
        if(ingredients.isEmpty()) body.append("<p>No ingredients are listed for this menu.</p>");
        renderMenuStations(body,ingredients);
        var unlisted=pantryStaples.entrySet().stream()
            .filter(staple->ingredients.stream().noneMatch(d->d.name.toLowerCase(Locale.ROOT).matches(staple.getValue())))
            .map(Map.Entry::getKey).sorted().toList();
        if(!unlisted.isEmpty()){
            body.append("<details class=menu-station><summary>Pantry staples to check</summary>")
                .append("<p class=pantry-note>These staples are unconfirmed for this menu. Ask at the dining hall about availability.</p>");
            for(String staple:unlisted)body.append("<div class=dish>").append(esc(staple)).append("</div>");
            body.append("</details>");
        }
    }
    static String layout,recipePage;
    static void respond(HttpExchange x,int status,String html)throws IOException{
        byte[] b=html.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type","text/html; charset=utf-8");x.getResponseHeaders().set("Cache-Control","no-store");
        x.sendResponseHeaders(status,b.length);try(var out=x.getResponseBody()){out.write(b);}
    }
    public static void main(String[] args)throws Exception{
        demo=Arrays.asList(args).contains("--demo");Files.createDirectories(data);
        reviews.putAll(read(data.resolve(demo?"demo-reviews.properties":"reviews.properties")));
        try(var in=PlateNotes.class.getResourceAsStream("/layout.html")){layout=new String(in.readAllBytes(),StandardCharsets.UTF_8);}
        try(var in=PlateNotes.class.getResourceAsStream("/recipes.html")){recipePage=new String(in.readAllBytes(),StandardCharsets.UTF_8);}
        int port=Integer.parseInt(System.getenv().getOrDefault("PORT","8080"));
        var server=HttpServer.create(new InetSocketAddress(port),32);
        server.createContext("/",x->{try{handle(x);}catch(Exception e){e.printStackTrace();respond(x,500,"Could not complete request");}});
        server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
        server.start();System.out.println("Hungry Terps: http://localhost:"+port);
    }
}
