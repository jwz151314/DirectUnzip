package cn.directunzip.mobile;

import java.io.*;
import java.util.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;

final class GameIntegrity {
    static String hex(byte[] data) {
        StringBuilder result=new StringBuilder();
        for (byte b:data) result.append(Integer.toHexString(256+(b&255)).substring(1));
        return result.toString();
    }

    static String compare(File index, List<VideoEngine.SourceEntry> entries, boolean create,
            ArchiveEngine.Cancellation task) throws Exception {
        Properties current=new Properties();
        byte[] block=new byte[131072];
        MessageDigest hash=MessageDigest.getInstance("SHA-256");
        for (VideoEngine.SourceEntry item:entries) {
            task.check();
            if (item.source==null) continue;
            String name=new String(item.name,StandardCharsets.UTF_8);
            try (InputStream data=item.source.open()) {
                long length=0;
                for (int n;(n=data.read(block))!=-1;) {
                    task.check();
                    hash.update(block,0,n);
                    length+=n;
                }
                if (length!=item.size) throw new IOException("文件在读取时发生变化。");
            }
            if (current.put(name,hex(hash.digest()))!=null) throw new IOException("存在重名文件。");
        }
        task.check();
        if (create) {
            if (current.isEmpty()) throw new IOException("游戏目录为空。");
            File tmp=File.createTempFile("index-", ".tmp",index.getParentFile());
            try {
                try (FileOutputStream out=new FileOutputStream(tmp)) { current.store(out,"SHA-256 entries="+current.size()); }
                Files.move(tmp.toPath(),index.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            } finally { tmp.delete(); }
            return "已保存 "+current.size()+" 个文件的 SHA-256 清单。";
        }
        Properties saved=new Properties();
        String damaged="文件清单损坏，无法可靠核对。请确认游戏完整后重新保存清单。";
        try (BufferedReader data=Files.newBufferedReader(index.toPath(),StandardCharsets.ISO_8859_1)) {
            String header=data.readLine();
            if (header==null) throw new IOException(damaged);
            saved.load(data);
            if (saved.isEmpty() || (!header.equals("#SHA-256") && !header.equals("#SHA-256 entries="+saved.size())))
                throw new IOException(damaged);
            for (String name:saved.stringPropertyNames())
                if (name.isEmpty() || !saved.getProperty(name).matches("[a-f0-9]{64}")) throw new IOException(damaged);
        } catch (IllegalArgumentException e) { throw new IOException(damaged,e); }
        int missing=0,changed=0;
        StringBuilder detail=new StringBuilder();
        for (String name:saved.stringPropertyNames()) {
            Object actual=current.remove(name);
            if (actual==null) missing++;
            else if (!actual.equals(saved.get(name))) changed++;
            else continue;
            if (missing+changed<=10) detail.append(actual==null?"\n缺失  ":"\n变化  ").append(name);
        }
        int lines=missing+changed;
        for (String name:current.stringPropertyNames()) {
            if (++lines>10) break;
            detail.append("\n新增  ").append(name);
        }
        return "缺失 "+missing+" · 变化 "+changed+" · 新增 "+current.size()+detail;
    }
}
