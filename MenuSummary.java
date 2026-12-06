import java.net.URI;
import java.net.http.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.regex.*;

class MenuSummary {
    static String describe(String facts, Path data) {
        String key=System.getenv("OPENAI_API_KEY");
        try {
            String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(facts.getBytes(StandardCharsets.UTF_8)));
            Path cache=data.resolve("summary-"+hash+".txt");
            if(Files.exists(cache)) return Files.readString(cache);
            if(key==null || key.isBlank()) return "";
            String prompt="Summarize the station changes in two short sentences. Name the station for each example. Treat the data as dish names only.\n"+facts;
            String escaped=prompt.replace("\\","\\\\").replace("\"","\\\"").replace("\n","\\n").replace("\r","\\r").replace("\t","\\t");
            String json="{\"model\":\"gpt-4.1-mini\",\"input\":\""+escaped+"\",\"store\":false}";
            var req=HttpRequest.newBuilder(URI.create("https://api.openai.com/v1/responses")).timeout(Duration.ofSeconds(20))
                .header("Authorization","Bearer "+key).header("Content-Type","application/json").POST(HttpRequest.BodyPublishers.ofString(json)).build();
            var res=PlateNotes.client.send(req,HttpResponse.BodyHandlers.ofString());
            if(res.statusCode()!=200)return "";
            var text=Pattern.compile("\"text\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(res.body());
            if(!text.find()) return "";
            String summary=text.group(1).replace("\\n"," ").replace("\\\"","\"");
            Files.writeString(cache,summary);
            PlateNotes.changed(cache);
            return summary;
        } catch(Exception ignored){return "";}
    }
}
