package cn.directunzip.mobile;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;

final class NativeArchiveSmoke {
    public static void main(String[] args) throws Exception {
        File engine = new File(args[0]);
        Path root = Paths.get(args[1]);
        Path input=Files.createDirectories(root.resolve("create/input"));
        Files.write(input.resolve("说明.txt"),"created".getBytes("UTF-8"));
        File created=root.resolve("create/new.7z").toFile();
        new NativeArchiveReader(engine,created,"7z").create7z(()->{});
        check(engine, root.resolve("create"), "new.7z", null, false, "说明.txt", "created");
        check(engine, root, "plain.7z", null, false, "包/示例 [1].txt", "7z integration fixture\n");
        check(engine, root, "encrypted.7z", Files.readAllLines(root.resolve("fixture-code.txt")).get(0), true, "包/示例 [1].txt", "7z integration fixture\n");
        check(engine, root, "plain-rar5.rar", null, false, "helloworld.txt", "hello libarchive test suite!\n");
        check(engine, root, "encrypted-rar4.rar", "12345678", false, "foo.txt", "data of foo.txt\n");
        check(engine, root, "headers-rar4.rar", "12345678", true, "bar.txt", "data of bar.txt\n");
        check(engine, root, "headers-rar5.rar", "Demo-Code-For-Test", true, "secure.txt", "RAR5 integration fixture\n");
        for (String[] group : new String[][] {{"demo.part2.rar","demo.part1.rar"}, {"demo.zip","demo.z01"}})
            checkVolumes(engine, root, group);
        for (String type : new String[]{"zip","7z"}) {
            String[] group = root.toFile().list((dir, name) -> name.startsWith("pieces." + type + "."));
            checkVolumes(engine, root, group);
        }
        for (String[] bad : new String[][] {{"demo.z01","other.zip"},{"x.001","x.003"},{"x.part1.rar","x.part1.rar"}}) {
            try { new VolumeSet(Arrays.asList(bad)); throw new AssertionError("Invalid volumes accepted"); }
            catch (IOException expected) { }
        }
        System.out.println("Android adapter extracted plain and encrypted RAR and 7z and rejected incorrect codes.");
    }

    private static void checkVolumes(File engine, Path root, String[] group) throws Exception {
        VolumeSet set = new VolumeSet(Arrays.asList(group));
        Path folder = Files.createTempDirectory(root, "parts");
        long total = 0;
        for (int i = 0; i < group.length; i++)
            total += Files.size(Files.copy(root.resolve(group[set.indices.get(i)]), folder.resolve(set.names.get(i))));
        File lead = folder.resolve(set.names.get(set.lead)).toFile();
        NativeArchiveReader reader = new NativeArchiveReader(engine, lead, set.type.equals("RAR") ? "Rar" : set.type,
                group.length, total);
        ArchiveEngine.Package archive = reader.inspect(null, () -> {});
        if (archive.end != total || archive.unsupported || archive.items.size() != 1) throw new AssertionError("Volume index");
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        reader.extract(archive, null, new ArchiveEngine.OutputTree() {
            public void directory(String path) { throw new AssertionError(path); }
            public OutputStream file(String path) { return bytes; }
        }, percent -> {}, () -> {});
        if (!bytes.toString("UTF-8").equals("hello volumes!")) throw new AssertionError("Split data mismatch");
    }

    private static void check(File engine, Path root, String name, String code, boolean hidden,
            String member, String expected) throws Exception {
        Path source = root.resolve(name);
        ArchiveEngine.Cancellation cancel = () -> {};
        try (FileChannel input = FileChannel.open(source)) {
            NativeArchiveReader reader = new NativeArchiveReader(engine, source.toFile(), NativeArchiveReader.detect(input));
            ArchiveEngine.Package preview = reader.inspect(null, cancel);
            if (preview.encrypted != (code != null) || preview.hiddenDirectory != hidden) {
                throw new AssertionError("Unexpected password status: " + name);
            }
            ArchiveEngine.Package archive = reader.inspect(code, cancel);
            if (code != null) {
                reader.verify(code, cancel);
                try {
                    reader.verify("different fixture password", cancel);
                    throw new AssertionError("Incorrect code was accepted: " + name);
                } catch (ArchiveEngine.WrongCode rejected) { }
            }
            ArchiveEngine.Package fresh = reader.inspect(code, cancel);
            String target = fresh.items.stream().filter(item -> item.name.replace('\\','/').equals(member))
                    .findFirst().get().name;
            FilePreview view = new FilePreview(fresh, target, code == null ? "" : code);
            reader.extract(fresh,code,view,p -> {},cancel);
            if (!view.text().equals(expected)) throw new AssertionError("Native preview mismatch");
            Path destination = Files.createDirectory(root.resolve("java-" + name));
            reader.extract(archive, code, new ArchiveEngine.OutputTree() {
                public void directory(String path) throws IOException {
                    Files.createDirectories(destination.resolve(path));
                }

                public OutputStream file(String path) throws IOException {
                    Path output = destination.resolve(path);
                    Files.createDirectories(output.getParent());
                    return Files.newOutputStream(output);
                }
            }, percent -> {}, cancel);
            if (!expected.equals(new String(Files.readAllBytes(destination.resolve(member)), "UTF-8"))) {
                throw new AssertionError("Decompressed bytes differ: " + name);
            }
        }
    }
}
