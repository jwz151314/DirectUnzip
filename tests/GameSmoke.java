package cn.directunzip.mobile;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;

final class GameSmoke {
    static void require(boolean ok) { if (!ok) throw new AssertionError(); }
    public static void main(String[] args) throws Exception {
        Path work = Paths.get(args[0]);
        ArchiveEngine.Cancellation cancel = () -> {};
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
