package cn.directunzip.mobile;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

final class VideoFilePackagingSmoke {
    public static void main(String[] inputArgs) throws Exception {
        String[] args = Files.readAllLines(Paths.get(inputArgs[0], "packaging-args.txt")).toArray(new String[0]);
        Path root = Paths.get(args[0]);
        Path cover = root.resolve("cover.mp4");
        String code = args[1];
        long[] samples = { 0 };
        ArchiveEngine.Cancellation cancel = new ArchiveEngine.Cancellation() {
            public void check() { }
            public void bytes(long done, long total) {
                if (done < 0 || done > total) throw new AssertionError("Invalid byte totals");
                samples[0]++;
            }
        };

        for (int index = 3; index < args.length; index++) {
            String name = args[index];
            Path original = root.resolve(name);
            Path windows = root.resolve("windows-" + (index - 3) + ".mp4");
            Path android = root.resolve("android-" + (index - 3) + ".mp4");
            ByteArrayOutputStream restored = new ByteArrayOutputStream();
            try (FileChannel input = FileChannel.open(windows)) {
                ArchiveEngine.Package archive = ArchiveEngine.inspect(input, cancel);
                if (!archive.mp4 || !archive.encrypted || archive.items.size() != 1) {
                    throw new AssertionError("Expected one encrypted entry in the MP4");
                }
                ArchiveEngine.extract(input, archive, code, new ArchiveEngine.OutputTree() {
                    public void directory(String path) {
                        throw new AssertionError("Unexpected directory");
                    }

                    public OutputStream file(String path) {
                        if (!name.equals(path)) throw new AssertionError("File name changed");
                        return restored;
                    }
                }, percent -> {}, cancel);
            }
            if (!Arrays.equals(Files.readAllBytes(original), restored.toByteArray())) {
                throw new AssertionError("Windows-to-Android file contents changed");
            }

            try (FileChannel source = FileChannel.open(original);
                    FileChannel video = FileChannel.open(cover);
                    OutputStream output = Files.newOutputStream(android)) {
                VideoEngine.create(source, video, name, code, output, percent -> {}, cancel);
            }
        }
        System.out.println("Android restored every Windows-generated file with its original name and bytes.");
        testFolder(root, args[2], cover, code, cancel);
        try (FileChannel input = FileChannel.open(root.resolve("combined.mp4"))) {
            ArchiveEngine.Package combined = ArchiveEngine.inspect(input, cancel);
            if (combined.items.size() != 2) throw new AssertionError("Combined input lost files");
            ArchiveEngine.select(combined, java.util.Collections.singleton(args[3]));
            if (combined.items.size() != 1 || combined.total != Files.size(root.resolve(args[3])))
                throw new AssertionError("Selection size mismatch");
            ByteArrayOutputStream restored = new ByteArrayOutputStream();
            ArchiveEngine.extract(input, combined, code, new ArchiveEngine.OutputTree() {
                public void directory(String path) { throw new AssertionError(path); }
                public OutputStream file(String path) {
                    if (!path.equals(args[3])) throw new AssertionError(path);
                    return restored;
                }
            }, percent -> {}, cancel);
            if (!Arrays.equals(restored.toByteArray(), Files.readAllBytes(root.resolve(args[3]))))
                throw new AssertionError("Selected file bytes changed");
        }
        try (FileChannel input = FileChannel.open(root.resolve("Nested.zip"))) {
            ArchiveEngine.Package nested = ArchiveEngine.inspect(input, cancel);
            if (!"Nested".equals(ArchiveEngine.matchingRoot(nested, "Nested")) ||
                    ArchiveEngine.matchingRoot(nested, "Other") != null)
                throw new AssertionError("Incorrect smart root");
        }
        try (FileChannel input = FileChannel.open(root.resolve("windows-0.mp4"))) {
            if (ArchiveEngine.verifyVideo(input, code, percent -> {}, cancel).items.size() != 1)
                throw new AssertionError("Wrong verification result for file packaging");
        }
        try (FileChannel input = FileChannel.open(root.resolve("android-folder.mp4"))) {
            if (ArchiveEngine.verifyVideo(input, code, percent -> {}, cancel).items.size() < 2)
                throw new AssertionError("Wrong verification result for folder packaging");
        }
        try (FileChannel input = FileChannel.open(root.resolve("unicode.mp4"))) {
            ArchiveEngine.verifyVideo(input,"兼容性テスト🌙",percent -> {},cancel);
        }
        assertRejected(root.resolve("windows-0.mp4"), "wrong code", cancel);
        assertRejected(root.resolve("corrupt.mp4"), code, cancel);
        if (samples[0] == 0) throw new AssertionError("No mobile speed samples");
        System.out.println("Android verified file and folder packages and rejected wrong codes and damaged data.");
    }

    private static void assertRejected(Path path, String code, ArchiveEngine.Cancellation cancel) throws Exception {
        try (FileChannel input = FileChannel.open(path)) {
            try { ArchiveEngine.verifyVideo(input, code, percent -> {}, cancel); }
            catch (IOException expected) { return; }
        }
        throw new AssertionError("Verification accepted invalid data or a wrong code: " + path);
    }

    private static void testFolder(Path root, String folderName, Path cover, String code,
            ArchiveEngine.Cancellation cancel) throws Exception {
        Path folder = root.resolve(folderName);
        List<VideoEngine.SourceEntry> entries = new ArrayList<>();
        Set<String> expected = new HashSet<>();
        try (Stream<Path> walk = Files.walk(folder)) {
            Iterator<Path> paths = walk.iterator();
            while (paths.hasNext()) {
                Path path = paths.next();
                String name = root.relativize(path).toString().replace('\\', '/');
                expected.add(name);
                if (Files.isDirectory(path))
                    entries.add(new VideoEngine.SourceEntry(name + "/", 0, null));
                else
                    entries.add(new VideoEngine.SourceEntry(name, Files.size(path), () -> Files.newInputStream(path)));
            }
        }

        Path restored = Files.createDirectory(root.resolve("from-windows"));
        Set<String> found = new HashSet<>();
        try (FileChannel input = FileChannel.open(root.resolve("windows-folder.mp4"))) {
            ArchiveEngine.Package archive = ArchiveEngine.inspect(input, cancel);
            if (!archive.mp4 || !archive.encrypted || archive.items.size() != expected.size()) {
                throw new AssertionError("Unexpected folder archive entries");
            }
            ArchiveEngine.extract(input, archive, code, new ArchiveEngine.OutputTree() {
                public boolean direct() { return true; }
                public void directory(String path) throws java.io.IOException {
                    found.add(path);
                    Files.createDirectories(restored.resolve(path));
                }

                public OutputStream file(String path) throws java.io.IOException {
                    found.add(path);
                    Files.createDirectories(restored.resolve(path).getParent());
                    return Files.newOutputStream(restored.resolve(path));
                }
            }, percent -> {}, cancel);
        }
        if (!expected.equals(found)) throw new AssertionError("Folder paths changed");
        for (String name : found) {
            Path original = root.resolve(name);
            Path result = restored.resolve(name);
            if (Files.isDirectory(original)) {
                if (!Files.isDirectory(result)) throw new AssertionError("Missing directory: " + name);
            } else if (!Arrays.equals(Files.readAllBytes(original), Files.readAllBytes(result))) {
                throw new AssertionError("Changed file: " + name);
            }
        }
        System.out.println("Android restored the Windows-generated directory tree and original file bytes.");
        try (FileChannel video = FileChannel.open(cover);
                OutputStream output = Files.newOutputStream(root.resolve("android-folder.mp4"))) {
            VideoEngine.create(entries, video, code, output, percent -> {}, cancel);
        }
    }
}
