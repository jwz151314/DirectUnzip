package cn.directunzip.mobile;

import android.content.*;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

final class OrdinaryArchive {
    static String create(Context app, Uri source, boolean folder, Uri destination, boolean seven,
            ArchiveEngine.Cancellation cancel, ArchiveEngine.Progress progress) throws IOException {
        ContentResolver resolver=app.getContentResolver();
        String name=AndroidFiles.fileName(AndroidFiles.name(resolver,folder?AndroidFiles.root(source):source,"文件"),"文件");
        List<VideoEngine.SourceEntry> entries;
        if(folder) entries=AndroidFiles.folderSources(app,source,Uri.EMPTY,cancel);
        else try(AndroidFiles.Input input=AndroidFiles.open(app,source,cancel)) {
            entries=Collections.singletonList(new VideoEngine.SourceEntry(name,input.channel.size(),
                    ()->resolver.openInputStream(source)));
        }
        File work=new File(app.getCacheDir(),"create-"+UUID.randomUUID());
        File input=new File(work,"input"),archive=new File(work,"archive.7z");
        Uri partial=null;
        String ext=seven?".7z":".zip";
        String output=name+ext;
        try {
            if(seven) {
                if(!input.mkdirs())throw new IOException("无法创建压缩缓存。");
                write(entries,input,null,cancel,progress);
                new NativeArchiveReader(new File(app.getApplicationInfo().nativeLibraryDir,"libdirectunzip7z.so"),
                        archive,"7z").create7z(cancel);
                progress.update(85);
            }
            cancel.check();
            partial=DocumentsContract.createDocument(resolver,AndroidFiles.root(destination),
                    "application/octet-stream","compress-"+UUID.randomUUID()+".part");
            if(partial==null)throw new IOException("无法创建目标文件。");
            try(OutputStream raw=resolver.openOutputStream(partial)) {
                if(raw==null)throw new IOException("无法写入目标文件。");
                if(seven)try(InputStream in=new FileInputStream(archive)) {
                    byte[] buffer=new byte[262144];
                    long copied=0;
                    for(int n;(n=in.read(buffer))!=-1;) {
                        cancel.check();
                        raw.write(buffer,0,n);
                        copied+=n;
                        progress.update(85+(int)(14*copied/archive.length()));
                    }
                } else try(ZipOutputStream zip=new ZipOutputStream(new BufferedOutputStream(raw,262144))) {
                    zip.setLevel(3);
                    write(entries,null,zip,cancel,progress);
                }
            }
            cancel.check();
            Uri children=DocumentsContract.buildChildDocumentsUriUsingTree(destination,AndroidFiles.rootId(destination));
            Set<String> used=new HashSet<>();
            try(android.database.Cursor rows=resolver.query(children,new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                    null,null,null)) {
                if(rows==null)throw new IOException("无法检查目标目录中的同名文件。");
                while(rows.moveToNext()) {
                    cancel.check();
                    if(!rows.isNull(0))used.add(rows.getString(0).toLowerCase(Locale.ROOT));
                }
            }
            for(int n=2;used.contains(output.toLowerCase(Locale.ROOT));n++)output=name+" ("+n+")"+ext;
            cancel.check();
            Uri result=DocumentsContract.renameDocument(resolver,partial,output);
            if(result==null)throw new IOException("保存失败，请检查同名文件或更换目录。");
            partial=null;
            return AndroidFiles.name(resolver,result,output);
        } finally {
            if(partial!=null)AndroidFiles.tryDelete(resolver,partial);
            if(seven)clean(work);
        }
    }

    static void write(List<VideoEngine.SourceEntry> entries,File root,ZipOutputStream zip,
            ArchiveEngine.Cancellation cancel,ArchiveEngine.Progress progress) throws IOException {
        byte[] buffer=new byte[262144];
        long total=0,done=0;
        int last=-1;
        for(VideoEngine.SourceEntry e:entries)total=Math.addExact(total,e.size);
        for(VideoEngine.SourceEntry e:entries) {
            cancel.check();
            String path=new String(e.name,StandardCharsets.UTF_8);
            if(path.startsWith("/")||path.contains("\\")||Arrays.asList(path.split("/")).contains(".."))
                throw new IOException("无效路径。");
            File file=root==null?null:new File(root,path);
            if(file!=null) {
                File dir=e.source==null?file:file.getParentFile();
                if(!dir.isDirectory()&&!dir.mkdirs())throw new IOException("创建缓存目录失败。");
            } else zip.putNextEntry(new ZipEntry(path));
            if(e.source!=null) {
                long size=0;
                try(InputStream in=e.source.open();OutputStream disk=file==null?null:new FileOutputStream(file)) {
                    if(in==null)throw new IOException("无法读取原文件。");
                    for(int n;(n=in.read(buffer))!=-1;) {
                        cancel.check();
                        (disk==null?zip:disk).write(buffer,0,n);
                        done+=n;
                        size+=n;
                        int value=(int)((double)done/Math.max(1,total)*(zip==null?50:99));
                        if(value!=last){progress.update(value);last=value;}
                    }
                }
                if(size!=e.size)throw new IOException("文件已变化，请重新压缩。");
            }
            if(zip!=null)zip.closeEntry();
        }
    }

    private static void clean(File file) {
        File[] children=file.listFiles();
        if(children!=null)for(File child:children)clean(child);
        file.delete();
    }
}
