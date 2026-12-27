// A headless comparison of extracted Linux builds, including the original 1.0.
// Only the bundled examples and a temporary database are used. See docs/performance.md.
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import kotlin.Unit;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import lilyflower.LinuxPlatform;
import lilyflower.Media;
import lilyflower.MediaKt;
import lilyflower.Native;
import lilyflower.Progress;
import lilyflower.VisualIndex;

class GalleryBenchmark {
    private static final EmptyCoroutineContext CONTEXT = EmptyCoroutineContext.INSTANCE;

    private static void elapsed(String label, long start, int count) {
        System.out.printf(Locale.ROOT, "%s %.3f ms%n", label, (System.nanoTime() - start) / 1e6 / count);
    }

    private static List<Media> scan(LinuxPlatform platform) throws Exception {
        return BuildersKt.runBlocking(CONTEXT, (scope, c) -> platform.scan(c));
    }

    private static void buildIndex(VisualIndex index, List<Media> items) throws Exception {
        Progress[] last = new Progress[1];
        BuildersKt.<Unit>runBlocking(CONTEXT, (scope, c) -> index.index(items, progress -> {
            last[0] = progress;
            return Unit.INSTANCE;
        }, c));
        if (last[0] == null || last[0].getReady() != items.size()) {
            throw new AssertionError("Failed to index the sample: " + last[0]);
        }
    }

    private static float[] search(VisualIndex index, String description) throws Exception {
        return BuildersKt.runBlocking(CONTEXT, (scope, c) -> index.text(description, c));
    }

    public static void main(String[] args) throws Exception {
        var dir = Files.createTempDirectory("lilyflower-benchmark").toFile();
        try {
            var root = new File(dir, "gallery");
            var data = new File(dir, "private");
            var platform = new LinuxPlatform(root, data);
            var sample = MediaKt.samples(platform);
            for (int i = 0; i < 8; i++) {
                var folder = Files.createDirectories(root.toPath().resolve("album-" + i));
                for (var item : sample) {
                    // Use the same source folder when comparing different distributions.
                    var source = args.length == 0 ? platform.sampleFile(item.getName()).toPath()
                            : Path.of(args[0], item.getName());
                    Files.copy(source, folder.resolve(item.getName()));
                }
            }
            long t = System.nanoTime();
            if (scan(platform).size() != 128) throw new AssertionError("Missing fixtures");
            elapsed("Scan 128 files", t, 1);
            t = System.nanoTime();
            if (scan(platform).size() != 128) throw new AssertionError("Refresh lost files");
            elapsed("Refresh 128 files", t, 1);
            var index = new VisualIndex(platform, true);
            t = System.nanoTime();
            buildIndex(index, sample);
            elapsed("Index 16 samples", t, 1);
            t = System.nanoTime();
            var query = search(index, "a dog in a blanket");
            elapsed("First text embedding", t, 1);
            float[] matches = index.scores(sample, query);
            int best = 0;
            for (int i = 1; i < matches.length; i++) if (matches[i] > matches[best]) best = i;
            if (!sample.get(best).getName().equals("photo_1025.jpg") || !(matches[best] >= 0.19f)) {
                throw new AssertionError("Incorrect top result in the packaged gallery");
            }
            var labels = List.of("a person outside", "red flowers", "deer in a forest", "a boat on water",
                    "a city at sunset", "waves on a beach", "strawberries", "a long road", "a bicycle", "yellow flowers");
            for (int i = 0; i < 2; i++) {
                t = System.nanoTime();
                for (String label : labels) search(index, label);
                elapsed(i == 0 ? "New description" : "Repeated description", t, labels.size());
            }
            measureIndex(data, query);
            // Decode uncached thumbnails, independently of search and grid caching.
            t = System.nanoTime();
            for (int pass = 0; pass < 3; pass++) {
                int photos = 0;
                for (var item : sample) {
                    if (item.getVideo()) continue;
                    var preview = platform.decode(item, 336, false);
                    if (preview == null || Math.max(preview.getWidth(), preview.getHeight()) != 336) {
                        throw new AssertionError("Invalid preview for " + item.getName());
                    }
                    photos++;
                }
                if (photos != 15) throw new AssertionError("Missing sample photos");
            }
            elapsed("Decode 15 JPEGs", t, 3);
        } finally {
            kotlin.io.FilesKt.deleteRecursively(dir);
        }
    }

    private static void measureIndex(File data, float[] query) {
        var db = new File(data, "vectors.db");
        var keys = new String[2048];
        var random = new Random(1);
        var vector = new float[512];
        var pixels = new int[] {0xffcc2200};
        for (int i = 0; i < keys.length; i++) {
            keys[i] = "content://media/external/images/media/" + (i + 99) + "|1770837559000|1048576";
            for (int j = 0; j < vector.length; j++) vector[j] = random.nextFloat() * 2 - 1;
            Native.INSTANCE.save(db.getPath(), keys[i], vector, pixels);
        }
        var all = String.join("\0", keys);
        if (Native.INSTANCE.reconcile(db.getPath(), all).length != keys.length) throw new AssertionError();
        var t = System.nanoTime();
        for (int i = 0; i < 30; i++) Native.INSTANCE.scores(db.getPath(), all, query);
        elapsed("Score 2048 items", t, 30);
        // Switching databases closes SQLite and checkpoints any remaining WAL pages.
        Native.INSTANCE.reconcile(new File(data, "empty.db").getPath(), "");
        System.out.println("Database " + db.length() / 1024 + " KiB");
    }
}
