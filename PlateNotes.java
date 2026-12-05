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
            if(id.matches("meal_\\d+_tab")) meals.put(id.replace("_tab","_content"),plain(links.group(2)));
        }
        var tokens=Pattern.compile("(?is)<div\\b[^>]*\\bid=['\"]meal_\\d+_content['\"][^>]*>|<h[1-6]\\b[^>]*>.*?</h[1-6]>|<a\\b[^>]*href=['\"][^'\"]*label\\.aspx[^'\"]*['\"][^>]*>.*?</a>").matcher(html);
        var found=new LinkedHashSet<Dish>();
        String meal="Menu",station="Menu";
        while(tokens.find()){
            String token=tokens.group(),lower=token.toLowerCase(Locale.ROOT);
            if(lower.startsWith("<div")){
                String id=attr(token,"id");
                meal=meals.getOrDefault(id,"Meal "+id.split("_")[1]);station="Menu";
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
    static synchronized void refresh(){
        String today=LocalDate.now(ZONE).toString();
        if(today.equals(date)&&Instant.now().isBefore(retry))return;
        if(!today.equals(date)){date=today;dishes=List.of();updated="";}
        if(demo){
            dishes=List.of(new Dish("Lunch","Grill","sample1","Grilled chicken sandwich"),new Dish("Lunch","Garden","sample2","Roasted vegetable bowl"),new Dish("Dinner","Grill","sample3","Black bean burger"));
            warning="Sample menu for testing";retry=Instant.now().plusSeconds(300);return;
        }
        Path cache=data.resolve(today+".properties");
        try{
            Properties cached=read(cache);
            String html=cached.getProperty("html","");
            if(!html.isEmpty()&&dishes.isEmpty()){dishes=parse(html);updated=cached.getProperty("time","");}
            String home=get(SOURCE);
            var options=Pattern.compile("(?is)<option\\b([^>]*)>(.*?)</option>").matcher(home);
            String hall="";
            while(options.find())if(plain(options.group(2)).toLowerCase(Locale.ROOT).contains("yahentamitsi")){
                hall=attr(" "+options.group(1),"value");break;
            }
            if(!hall.matches("\\d+"))throw new IOException("Hall selector unavailable");
            String day=LocalDate.parse(today).format(DateTimeFormatter.ofPattern("MM/dd/yyyy"));
            String page=get(SOURCE+"?locationNum="+hall+"&dtdate="+URLEncoder.encode(day,StandardCharsets.UTF_8));
            var fresh=parse(page);
            if(fresh.isEmpty())throw new IOException("No dishes found");
            String time=Instant.now().toString();
            var next=new Properties();next.setProperty("html",page);next.setProperty("time",time);save(next,cache);
            dishes=fresh;updated=time;warning="";retry=Instant.now().plusSeconds(1800);
        }catch(Exception e){
            warning=dishes.isEmpty()?"Today's menu is unavailable. Check the official menu or try again shortly.":"Showing the last saved menu for today.";
            retry=Instant.now().plusSeconds(120);
        }
    }
    static String esc(String s){return s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;");}
    static String key(Dish d){return date+"|"+d.meal+"|"+d.station+"|"+d.id;}
    static Map<String,String> fields(String s){
        var map=new HashMap<String,String>();
        for(String pair:s.split("&")){var parts=pair.split("=",2);if(parts.length==2)map.put(parts[0],URLDecoder.decode(parts[1],StandardCharsets.UTF_8));}
        return map;
    }
    static String enc(String s){return URLEncoder.encode(s,StandardCharsets.UTF_8);}
    static synchronized void handle(HttpExchange x)throws Exception{
        refresh();
        String cookie=Optional.ofNullable(x.getRequestHeaders().getFirst("Cookie")).orElse("");
        var match=Pattern.compile("(?:^|;\\s*)plate=([a-f0-9-]{36})(?:;|$)").matcher(cookie);
        String user=match.find()?match.group(1):UUID.randomUUID().toString();
        x.getResponseHeaders().add("Set-Cookie","plate="+user+"; Path=/; HttpOnly; SameSite=Strict; Max-Age=31536000");
        var q=fields(Objects.toString(x.getRequestURI().getRawQuery(),""));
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
            x.getResponseHeaders().set("Location","/?dish="+enc(selected));x.sendResponseHeaders(303,-1);x.close();return;
        }
        if(!x.getRequestMethod().equals("GET")){respond(x,405,"Method unavailable");return;}
        StringBuilder body=new StringBuilder("<header><div class=mast><a href=/>Hungry Terps<span class=dot>.</span></a><span>COLLEGE PARK, MD</span></div></header><main>");
        Dish chosen=null;
        for(Dish d:dishes)if(key(d).equals(selected))chosen=d;
        if(chosen==null){
            body.append("<section class=cover><small>DINING GUIDE &nbsp;/&nbsp; ").append(date).append("</small><h1>Yahentamitsi</h1><p>Dining hall menu &amp; student reviews</p><div class=napkin aria-hidden=true><i></i></div></section>");
            if(!warning.isBlank())body.append("<aside>").append(esc(warning)).append("</aside>");
            if(!updated.isBlank())body.append("<small>Updated ").append(Instant.parse(updated).atZone(ZONE).format(DateTimeFormatter.ofPattern("h:mm a z"))).append("</small>");
            var meals=new LinkedHashSet<String>();for(Dish d:dishes)meals.add(d.meal);
            String meal=q.getOrDefault("meal",meals.stream().findFirst().orElse(""));
            body.append("<nav>");for(String m:meals)body.append("<a class='").append(m.equals(meal)?"active":"").append("' href='/?meal=").append(enc(m)).append("'>").append(esc(m)).append("</a>");body.append("</nav>");
            String station="";
            for(Dish d:dishes)if(d.meal.equals(meal)){
                if(!station.equals(d.station)){station=d.station;body.append("<h2>").append(esc(station)).append("</h2>");}
                var scores=new IntSummaryStatistics();
                for(String k:reviews.stringPropertyNames())if(k.split("\\|",-1)[3].equals(d.id))scores.accept(reviews.getProperty(k).charAt(0)-'0');
                body.append("<a class=row href='/?dish=").append(enc(key(d))).append("'><b>").append(esc(d.name)).append("</b><span>").append(scores.getCount()==0?"Rate dish":String.format(Locale.US,"★ %.1f (%d)",scores.getAverage(),scores.getCount())).append(" ›</span></a>");
            }
        }else{
            String prefix=key(chosen)+"|",mine=reviews.getProperty(prefix+user,"");
            body.append("<a href='/?meal=").append(enc(chosen.meal)).append("'>← Menu</a><p>").append(esc(chosen.meal+" · "+chosen.station)).append("</p><h1>").append(esc(chosen.name)).append("</h1><form method=post><input type=hidden name=dish value=\"").append(esc(selected)).append("\"><fieldset><legend>Your rating</legend>");
            for(int n=1;n<=5;n++)body.append("<label><input required type=radio name=rating value=").append(n).append(mine.startsWith(""+n)?" checked":"").append(">").append(n).append("★</label>");
            body.append("</fieldset><label>Your review (optional)<textarea maxlength=500 name=note>").append(esc(mine.isEmpty()?"":mine.substring(1))).append("</textarea></label><button>Save review</button></form><h2>Student reviews</h2>");
            int count=0;
            for(String k:reviews.stringPropertyNames()){
                var parts=k.split("\\|",-1);
                if(parts[3].equals(chosen.id)){count++;String v=reviews.getProperty(k);body.append("<article><b>").append(v.charAt(0)).append(" / 5 ★</b> · ").append(esc(parts[0]+" · "+parts[1])).append("<p>").append(esc(v.substring(1))).append("</p></article>");}
            }
            if(count==0)body.append("<p>Be the first to review this dish.</p>");
        }
        body.append("<footer><a href='https://nutrition.umd.edu/'>Official UMD menu ↗</a></footer></main>");
        respond(x,200,layout+body);
    }
    static String layout;
    static void respond(HttpExchange x,int status,String html)throws IOException{
        byte[] b=html.getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type","text/html; charset=utf-8");x.getResponseHeaders().set("Cache-Control","no-store");
        x.sendResponseHeaders(status,b.length);try(var out=x.getResponseBody()){out.write(b);}
    }
    public static void main(String[] args)throws Exception{
        demo=Arrays.asList(args).contains("--demo");Files.createDirectories(data);
        reviews.putAll(read(data.resolve(demo?"demo-reviews.properties":"reviews.properties")));
        try(var in=PlateNotes.class.getResourceAsStream("/layout.html")){layout=new String(in.readAllBytes(),StandardCharsets.UTF_8);}
        int port=Integer.parseInt(System.getenv().getOrDefault("PORT","8080"));
        var server=HttpServer.create(new InetSocketAddress(port),32);
        server.createContext("/",x->{try{handle(x);}catch(Exception e){e.printStackTrace();respond(x,500,"Could not complete request");}});
        server.start();System.out.println("Hungry Terps: http://localhost:"+port);
    }
}
