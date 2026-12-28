// Run against an extracted 1.0.1 Linux distribution. See docs/performance.md.
import java.nio.file.Files;
import java.util.HashMap;
import java.util.Locale;
import kotlin.Unit;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import lilyflower.Access;
import lilyflower.FileAction;
import lilyflower.FileTask;
import lilyflower.Gallery;
import lilyflower.LinuxPlatform;
import lilyflower.Media;
import lilyflower.MediaKt;
import lilyflower.Preferences;

class AlbumCopyBenchmark {
    private static final EmptyCoroutineContext CONTEXT = EmptyCoroutineContext.INSTANCE;

    private static void sync(Gallery app) throws Exception {
        BuildersKt.<Unit>runBlocking(CONTEXT, (scope, c) -> app.syncIndex(c));
        if (app.getProgress().getReady() != app.getItems().size()) throw new AssertionError(app.getProgress());
    }

    private static void load(Gallery app) throws Exception {
        BuildersKt.<Unit>runBlocking(CONTEXT, (scope, c) -> app.load(c));
    }

    public static void main(String[] args) throws Exception {
        var tmp = Files.createTempDirectory("lilyflower-copy");
        try {
            var library = Files.createDirectory(tmp.resolve("gallery"));
            var source = Files.createDirectory(library.resolve("Camera"));
            var destination = library.resolve("Prints");
            var desktop = new LinuxPlatform(library.toFile(), tmp.resolve("data").toFile());
            for (var item : MediaKt.samples(desktop)) {
                Files.copy(desktop.sampleFile(item.getName()).toPath(), source.resolve(item.getName()));
            }
            var app = new Gallery(desktop, Access.Full, new Preferences(desktop));
            load(app);
            sync(app);
            var originals = app.getItems();
            if (originals.size() != 16) throw new AssertionError("Missing fixtures");
            var task = new FileTask(FileAction.Copy, originals, destination.toString(), null);
            long start = System.nanoTime();
            app.submit(task);
            BuildersKt.<Unit>runBlocking(CONTEXT, (scope, c) -> app.execute(task, c));
            long copied = System.nanoTime();
            load(app);
            if (app.getItems().size() != 32) throw new AssertionError("Missing copies");
            long scanned = System.nanoTime();
            sync(app);
            long indexed = System.nanoTime();

            for (var item : originals) {
                var name = item.getName();
                if (Files.mismatch(source.resolve(name), destination.resolve(name)) != -1) {
                    throw new AssertionError("Copy differs: " + name);
                }
            }
            var index = app.getIndex();
            var query = BuildersKt.<float[]>runBlocking(CONTEXT, (s, c) -> index.text("a dog in a blanket", c));
            var scores = index.scores(app.getItems(), query);
            BuildersKt.<Unit>runBlocking(CONTEXT, (s, c) -> index.releaseText(c));
            var seen = new HashMap<String, Integer>();
            for (int i = 0; i < scores.length; i++) {
                Media item = app.getItems().get(i);
                var first = seen.putIfAbsent(item.getName(), i);
                if (!Float.isFinite(scores[i])) throw new AssertionError("Missing score: " + item.getName());
                if (first != null && (scores[first] != scores[i] ||
                        index.colors(app.getItems().get(first)) != index.colors(item))) {
                    throw new AssertionError("Different search results: " + item.getName());
                }
            }
            if (scores.length != 32 || seen.size() != 16) throw new AssertionError("Missing pairs");
            System.out.printf(Locale.ROOT, "Copy %.3f ms, scan %.3f ms, index %.3f ms, total %.3f ms%n",
                    (copied - start) / 1e6, (scanned - copied) / 1e6, (indexed - scanned) / 1e6,
                    (indexed - start) / 1e6);
        } finally {
            kotlin.io.FilesKt.deleteRecursively(tmp.toFile());
        }
    }
}
