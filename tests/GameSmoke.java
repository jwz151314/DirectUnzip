package cn.directunzip.mobile;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;

final class GameSmoke {
    static void require(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        Path work = Paths.get(args[0]);
        ArchiveEngine.Cancellation cancel = () -> {};
        try (FileChannel channel = FileChannel.open(work.resolve("broken.zip"))) {
            require(ArchiveEngine.recoverable(channel,ArchiveEngine.inspect(channel,cancel),"",cancel)
                    .equals(java.util.Collections.singleton("good.txt")));
        }
        File index = work.resolve("integrity.properties").toFile();
        VideoEngine.SourceEntry one = new VideoEngine.SourceEntry("data",1,()->new ByteArrayInputStream(new byte[]{1}));
        VideoEngine.SourceEntry two = new VideoEngine.SourceEntry("data",1,()->new ByteArrayInputStream(new byte[]{2}));
        VideoEngine.SourceEntry lost = new VideoEngine.SourceEntry("lost",1,one.source);
        VideoEngine.SourceEntry added = new VideoEngine.SourceEntry("new",1,two.source);
        GameIntegrity.compare(index,java.util.Arrays.asList(one,lost),true,cancel);
        require(GameIntegrity.compare(index,java.util.Arrays.asList(two,added),false,cancel).contains("缺失 1 · 变化 1 · 新增 1"));
        String original = new String(Files.readAllBytes(index.toPath()),"ISO-8859-1");
        for (String badIndex:new String[]{"",original.replace("entries=2","entries=3"),"#SHA-256\nfile=broken"}) {
            Files.write(index.toPath(),badIndex.getBytes("ISO-8859-1"));
            try {
                GameIntegrity.compare(index,java.util.Arrays.asList(one,lost),false,cancel);
                throw new AssertionError("accepted malformed file index");
            } catch (IOException expected) {require(expected.getMessage().contains("清单损坏"));}
        }
        Files.write(index.toPath(),original.replace(" entries=2","").getBytes("ISO-8859-1"));
        require(GameIntegrity.compare(index,java.util.Arrays.asList(one,lost),false,cancel).contains("缺失 0 · 变化 0 · 新增 0"));
        byte[] sample = new byte[8199];
        new java.util.Random(5).nextBytes(sample);
        ByteArrayOutputStream joined = new ByteArrayOutputStream();
        require(VideoEngine.split(new ByteArrayInputStream(sample),sample.length,4096,i->joined,cancel)==3);
        require(java.util.Arrays.equals(sample,joined.toByteArray()));
        try {
            VideoEngine.split(new ByteArrayInputStream(sample),sample.length+1,4096,i->joined,cancel);
            throw new AssertionError("short output accepted");
        } catch (IOException expected) {}
        VideoEngine.SourceEntry item=new VideoEngine.SourceEntry("a",12,()->null);
        require(VideoEngine.estimate(java.util.Collections.singletonList(item),100,1)==418);
        try (FileChannel file = FileChannel.open(work.resolve("游戏.zip"))) {
            ArchiveEngine.Package archive = ArchiveEngine.inspect(file, cancel);
            GamePlan plan = new GamePlan(archive, "游戏", true, true);
            require(plan.folder.equals("Game_play_cn") && plan.prefix.equals("外层/作品"));
            require(plan.launcher.equals("play_cn.exe"));
            require(new GamePlan(archive, "游戏", false, false).prefix.isEmpty());
            ArchiveEngine.Entry extra = new ArchiveEngine.Entry();
            extra.directory = true;
            extra.name = "其他/";
            archive.items.add(extra);
            require(new GamePlan(archive, "游戏", true, true).prefix.isEmpty());
            for (String bad : new String[]{"large.txt","play_cn.exe"}) {
                try {
                    new FilePreview(ArchiveEngine.inspect(file,cancel),"外层/作品/" + bad,"");
                    throw new AssertionError("Preview allowed " + bad);
                } catch (IOException expected) { }
            }
            for (String member : new String[]{"说明.txt","image.png"}) {
                archive = ArchiveEngine.inspect(file,cancel);
                FilePreview preview = new FilePreview(archive,"外层/作品/" + member,"");
                ArchiveEngine.extract(file,archive,null,preview, p -> {},cancel);
                if (preview.image) require(preview.bytes.toByteArray()[0] == (byte)137);
                else require(preview.text().equals("使用说明"));
            }
        }
        try (FileChannel file = FileChannel.open(work.resolve("unsafe.zip"))) {
            try {
                new GamePlan(ArchiveEngine.inspect(file,cancel),"unsafe",true,true);
                throw new AssertionError("Unsafe prefix");
            } catch (IOException expected) { }
        }
        String rows = "";
        for (int i = 0; i <= 34; i++) rows = GamePlan.prepend("row\n" + i,rows);
        require(rows.split("\n").length == 30 && rows.startsWith("row 34\n") && rows.endsWith("row 5"));
    }
}
