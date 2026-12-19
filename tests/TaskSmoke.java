package cn.directunzip.mobile;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import javax.crypto.*;

final class TaskSmoke {
    static void require(boolean condition) { if (!condition) throw new AssertionError(); }
    static String identity(Path file) throws Exception {
        LocalVault hash = new LocalVault();
        try (FileChannel in = FileChannel.open(file)) { hash.add(in,() -> {}); }
        return hash.finish();
    }
    static void pauseTest(Path path, boolean cancel) throws Exception {
        CountDownLatch reached = new CountDownLatch(1);
        TaskControl job = new TaskControl() {
            public void bytes(long bytes, long total) {
                if (reached.getCount() > 0) { pause(true); reached.countDown(); }
            }
        };
        FutureTask<Void> reading = new FutureTask<>(() -> {
            try (FileChannel in = FileChannel.open(path)) {
                ArchiveEngine.Package archive = ArchiveEngine.inspect(in,job);
                require(ArchiveEngine.formatHint("game.png",archive).contains("ZIP"));
                require(ArchiveEngine.formatHint("game.ZIP",archive).isEmpty());
                ArchiveEngine.verifyContents(in,archive,"",p -> {},job);
            }
            return null;
        });
        Thread worker = new Thread(reading);
        worker.setDaemon(true);
        worker.start();
        require(reached.await(5,TimeUnit.SECONDS));
        Thread.sleep(125);
        require(!reading.isDone());
        if (cancel) job.cancel(); else job.pause(false);
        try { reading.get(10,TimeUnit.SECONDS); require(!cancel); }
        catch (ExecutionException error) { require(cancel && error.getCause() instanceof InterruptedIOException); }
    }
    public static void main(String[] args) throws Exception {
        Path root = Paths.get(args[0]), plain = root.resolve("game.png"), damaged = root.resolve("broken.zip");
        pauseTest(plain,false);
        pauseTest(plain,true);
        try (FileChannel in = FileChannel.open(damaged)) {
            ArchiveEngine.Package archive = ArchiveEngine.inspect(in,() -> {});
            try {
                ArchiveEngine.verifyContents(in,archive,"",p -> {},() -> {});
                throw new AssertionError("Bad CRC accepted");
            } catch (IOException expected) {}
        }
        TaskQueue<String> queue = new TaskQueue<>();
        queue.append("a"); queue.append("b"); queue.append("b");
        queue.move("b",-1);
        require("b".equals(queue.take()) && !queue.remove("b"));
        queue.append("c"); queue.move("a",1);
        require(queue.snapshot().equals(Arrays.asList("c","a")));
        require(queue.remove("a") && queue.take().equals("c") && queue.take() == null);
        SecretKey key = KeyGenerator.getInstance("AES").generateKey();
        String id = identity(plain), changed = identity(damaged), secret = "test-only 密码";
        require(id.equals(identity(root.resolve("copy.zip"))) && !id.equals(changed));
        String encrypted = LocalVault.protect(key,id,secret);
        require(LocalVault.read(key,id,encrypted).equals(secret));
        try { LocalVault.read(key,changed,encrypted); throw new AssertionError("Unrelated archive matched"); }
        catch (AEADBadTagException expected) {}
        System.out.println("Android pause, cancellation, ordering, detection, verification and vault binding passed.");
    }
}
