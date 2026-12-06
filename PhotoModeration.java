import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

final class PhotoModeration {
    record ReviewPhoto(String item, String photo, String name, String mime, byte[] bytes) {}
    private static final Properties jobs = new Properties();

    private static Path file() {
        return PlateNotes.data.resolve(PlateNotes.demo ? "demo-image-reviews.properties" : "image-reviews.properties");
    }

    static void load() throws IOException {
        jobs.clear();
        jobs.putAll(PlateNotes.read(file()));
    }

    private static void save(Properties next) throws IOException {
        PlateNotes.save(next, file());
        jobs.clear();
        jobs.putAll(next);
    }

    private static Properties copy() {
        var next = new Properties();
        next.putAll(jobs);
        return next;
    }

    static void queue(String id) throws IOException {
        var next = copy();
        String reviewed = "reviewed:" + PlateNotes.photoDish(id);
        for (var photo : PlateNotes.Items.photosOf(id)) {
            String key = id + "|" + photo.id();
            String state = next.getProperty(key, "");
            if (!state.equals("pending") && !state.equals(reviewed)) next.setProperty(key, "pending");
        }
        if (!next.equals(jobs)) save(next);
    }

    static void forgetItem(String id) throws IOException {
        var next = copy();
        String prefix = id + "|";
        if (next.keySet().removeIf(key -> key.toString().startsWith(prefix))) save(next);
    }

    static String status(String id) {
        String prefix = id + "|";
        boolean retry = false;
        for (String key : jobs.stringPropertyNames()) {
            if (!key.startsWith(prefix)) continue;
            if (jobs.getProperty(key).equals("pending")) return "pending";
            retry |= jobs.getProperty(key).equals("retry");
        }
        return retry ? "unavailable" : "finished";
    }

    private static ReviewPhoto next() throws IOException {
        for (String key : jobs.stringPropertyNames()) {
            if (!jobs.getProperty(key).equals("pending")) continue;
            String[] parts = key.split("\\|", 2);
            String item = parts[0], photo = parts[1];
            var entry = PlateNotes.Items.find(item, photo);
            Path path = PlateNotes.Items.file(item, photo);
            String name = PlateNotes.photoDish(item);
            if (entry != null && "published".equals(entry.status()) && !name.isBlank()
                && PlateNotes.readablePhoto(path)) {
                byte[] bytes = Files.readAllBytes(path);
                String mime = PlateNotes.imageType(bytes);
                if (mime != null) return new ReviewPhoto(item, photo, name, mime, bytes);
            }
            var next = copy();
            next.remove(key);
            save(next);
            break;
        }
        return null;
    }

    static void reviewNext(Function<ReviewPhoto,String> classify) throws Exception {
        ReviewPhoto photo;
        synchronized (PlateNotes.class) {
            if (!jobs.containsValue("pending")) return;
            photo = PlateNotes.withCloudData(PhotoModeration::next);
        }
        if (photo == null) return;
        String verdict = classify.apply(photo);
        if (verdict.equals("busy")) return;
        synchronized (PlateNotes.class) {
            PlateNotes.withCloudData(() -> {
                finish(photo, verdict);
                return null;
            });
        }
    }

    private static void finish(ReviewPhoto photo, String verdict) throws IOException {
        String key = photo.item + "|" + photo.photo;
        if (!"pending".equals(jobs.getProperty(key))) return;
        if (!photo.name.equals(PlateNotes.photoDish(photo.item))) return;
        var next = copy();
        switch (verdict) {
            case "OTHER", "NONFOOD" -> {
                if (PlateNotes.Items.removePhoto(photo.item, photo.photo)) PlateNotes.mirrorCover(photo.item);
                next.remove(key);
            }
            case "MATCH", "UNCLEAR" -> next.setProperty(key, "reviewed:" + photo.name);
            default -> next.setProperty(key, "retry");
        }
        save(next);
    }

    static void start() {
        var worker = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().factory());
        worker.scheduleWithFixedDelay(() -> {
            try {
                reviewNext(photo -> PlateNotes.checkPhoto(photo.name, photo.mime, photo.bytes));
            } catch (Exception e) {
                System.err.println("Reported photo review failed: " + e.getClass().getSimpleName());
            }
        }, 1, 2, TimeUnit.SECONDS);
    }
}
