package cn.directunzip.mobile;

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
        check(engine, root, "plain.7z", null, false, "包/示例 [1].txt", "7z integration fixture\n");
        check(engine, root, "encrypted.7z", Files.readAllLines(root.resolve("fixture-code.txt")).get(0), true, "包/示例 [1].txt", "7z integration fixture\n");
        check(engine, root, "plain-rar5.rar", null, false, "helloworld.txt", "hello libarchive test suite!\n");
        check(engine, root, "encrypted-rar4.rar", "12345678", false, "foo.txt", "data of foo.txt\n");
        check(engine, root, "headers-rar4.rar", "12345678", true, "bar.txt", "data of bar.txt\n");
        check(engine, root, "headers-rar5.rar", "Demo-Code-For-Test", true, "secure.txt", "RAR5 integration fixture\n");
        System.out.println("Android adapter extracted plain and encrypted RAR and 7z and rejected incorrect codes.");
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
