package cn.directunzip.mobile;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;
import android.provider.OpenableColumns;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.webkit.MimeTypeMap;

import java.io.*;
import java.nio.channels.FileChannel;
import java.security.GeneralSecurityException;
import java.util.*;

final class AndroidFiles {
    static String name(ContentResolver resolver, Uri uri, String fallback) {
        try (Cursor result = resolver.query(uri, new String[] { OpenableColumns.DISPLAY_NAME }, null, null, null)) {
            if (result != null && result.moveToFirst() && !result.isNull(0)) return result.getString(0);
        } catch (IllegalArgumentException | SecurityException ignored) { }
        return fallback;
    }

    static String fileName(String candidate, String fallback) {
        String sanitized = candidate.replaceAll("[/\\\\\\p{Cntrl}]", "_").trim();
        return sanitized.isEmpty() || sanitized.equals(".") || sanitized.equals("..") ? fallback : sanitized;
    }

    static String withoutExtension(String name) {
        int mark = name.lastIndexOf('.');
        return mark > 0 ? name.substring(0, mark) : name;
    }

    static final class Input implements Closeable {
        final FileInputStream stream;
        final FileChannel channel;
        final File temporary;

        Input(FileInputStream stream, File temporary) {
            this.stream = stream;
            this.channel = stream.getChannel();
            this.temporary = temporary;
        }

        @Override public void close() throws IOException {
            try { stream.close(); }
            finally { if (temporary != null) temporary.delete(); }
        }
    }

    static Input open(Context context, Uri uri, ArchiveEngine.Cancellation cancel) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        ParcelFileDescriptor descriptor = resolver.openFileDescriptor(uri, "r");
        if (descriptor == null) throw new FileNotFoundException("无法读取选择的文件。");
        ParcelFileDescriptor.AutoCloseInputStream stream = new ParcelFileDescriptor.AutoCloseInputStream(descriptor);
        boolean seekable;
        try {
            Os.lseek(descriptor.getFileDescriptor(), 0, OsConstants.SEEK_SET);
            seekable = descriptor.getStatSize() >= 0;
        } catch (ErrnoException unsupported) { seekable = false; }
        if (seekable) return new Input(stream, null);

        File temp = null;
        boolean ready = false;
        try (InputStream input = stream) {
            temp = File.createTempFile("directunzip-input-", ".tmp", context.getCacheDir());
            try (OutputStream copy = new FileOutputStream(temp)) {
                byte[] buffer = new byte[ArchiveEngine.BLOCK];
                while (true) {
                    cancel.check();
                    int count = input.read(buffer);
                    if (count < 0) break;
                    copy.write(buffer, 0, count);
                }
            }
            Input result = new Input(new FileInputStream(temp), temp);
            ready = true;
            return result;
        } finally { if (temp != null && !ready) temp.delete(); }
    }

    static final class ArchiveInput implements Closeable {
        private final Input original;
        private final File snapshot;
        private final NativeArchiveReader nativeReader;
        private File parts;
        private List<String> orderedVolumes;
        String identity(ArchiveEngine.Cancellation task) throws IOException, GeneralSecurityException {
            LocalVault vault = new LocalVault();
            if (parts != null) {
                for (String name : orderedVolumes)
                    try (FileInputStream part = new FileInputStream(new File(parts, name))) { vault.add(part.getChannel(),task); }
            } else if (snapshot != null) {
                try (FileInputStream file = new FileInputStream(snapshot)) { vault.add(file.getChannel(),task); }
            } else vault.add(original.channel,task);
            return vault.finish();
        }

        Set<String> recoverable(String password, ArchiveEngine.Cancellation task) throws IOException, GeneralSecurityException {
            return ArchiveEngine.recoverable(original.channel,inspect(password,task),password,task);
        }

        int verifyAll(String password, ArchiveEngine.Progress progress, ArchiveEngine.Cancellation task)
                throws IOException, GeneralSecurityException {
            ArchiveEngine.Package archive = inspect(password,task);
            if (archive.hiddenDirectory || archive.encrypted && password.isEmpty()) throw new IOException("请先填写整包解压码。");
            if (archive.unsupported) throw new IOException("包内含不支持的条目。");
            if (ArchiveEngine.highExpansion(archive.total,archive.end - archive.start))
                throw new IOException("解压体积异常，已停止检测。");
            if (nativeReader != null) nativeReader.verify(password,task);
            else ArchiveEngine.verifyContents(original.channel,archive,password,progress,task);
            task.check();
            return archive.items.size();
        }

        private ArchiveInput(Input original, File snapshot, NativeArchiveReader nativeReader) {
            this.original = original;
            this.snapshot = snapshot;
            this.nativeReader = nativeReader;
        }

        ArchiveEngine.Package inspect(String code, ArchiveEngine.Cancellation cancel) throws IOException {
            return nativeReader == null ? ArchiveEngine.inspect(original.channel, cancel) : nativeReader.inspect(code, cancel);
        }

        void extract(ArchiveEngine.Package archive, String code, ArchiveEngine.OutputTree target,
                ArchiveEngine.Progress progress, ArchiveEngine.Cancellation cancel) throws IOException, GeneralSecurityException {
            if (nativeReader == null) ArchiveEngine.extract(original.channel, archive, code, target, progress, cancel);
            else nativeReader.extract(archive.hiddenDirectory ? nativeReader.inspect(code, cancel) : archive, code, target, progress, cancel);
        }

        @Override public void close() throws IOException {
            try { original.close(); }
            finally {
                if (snapshot != null && snapshot != original.temporary) snapshot.delete();
                if (parts != null) cleanParts(parts);
            }
        }
    }

    static int splitVideo(Context context, Uri video, Uri tree, long limit, ArchiveEngine.Cancellation task)
            throws IOException {
        ContentResolver resolver = context.getContentResolver();
        List<Uri> parts = new ArrayList<>();
        boolean done = false;
        String prefix = withoutExtension(name(resolver, video, "video")) + "." +
                UUID.randomUUID().toString().substring(0,8) + ".mp4.";
        try (Input input = open(context, video, task)) {
            int count = VideoEngine.split(input.stream, input.channel.size(), limit, number -> {
                String label = prefix + String.format(Locale.ROOT, "%03d", number);
                Uri uri = DocumentsContract.createDocument(resolver, root(tree),"application/octet-stream",label);
                if (uri == null) throw new IOException("无法创建分卷。");
                parts.add(uri);
                if (!label.equals(name(resolver, uri, ""))) throw new IOException("该目录不支持数字分卷后缀。");
                OutputStream out = resolver.openOutputStream(uri,"wt");
                if (out == null) throw new IOException("无法写入分卷。");
                return out;
            },task);
            done = true;
            return count;
        } finally {
            if (!done) for (Uri part : parts) tryDelete(resolver,part);
        }
    }

    private static void cleanParts(File folder) {
        File[] files = folder.listFiles();
        if (files != null) for (File file : files) file.delete();
        folder.delete();
    }

    static ArchiveInput openVolumes(Context context, List<Uri> sources, VolumeSet set,
            ArchiveEngine.Cancellation cancel) throws IOException {
        File folder = new File(context.getCacheDir(), "parts-" + UUID.randomUUID());
        if (!folder.mkdir()) throw new IOException("无法创建分卷缓存。");
        boolean ready = false;
        Input input = null;
        try {
            byte[] buffer = new byte[ArchiveEngine.BLOCK];
            long total = 0;
            boolean movie = "Split".equals(set.type) && set.stem.toLowerCase(Locale.ROOT).endsWith(".mp4");
            for (int i = 0; i < set.names.size(); i++) {
                cancel.check();
                Uri uri = sources.get(set.indices.get(i));
                File part = new File(folder, movie ? "movie.mp4" : set.names.get(i));
                try (InputStream from = context.getContentResolver().openInputStream(uri);
                     OutputStream to = new FileOutputStream(part, movie)) {
                    if (from == null) throw new IOException("无法打开分卷。");
                    long untilCheck = 0;
                    for (int count; (count = from.read(buffer)) >= 0;) {
                        cancel.check();
                        if (untilCheck <= 0) {
                            untilCheck = 8L << 20;
                            ResumeOutput.requireSpace(folder.getUsableSpace(), untilCheck);
                        }
                        to.write(buffer, 0, count);
                        untilCheck -= count;
                    }
                }
                if (part.length() == 0 || movie && part.length() <= total) throw new IOException("分卷为空。");
                total = movie ? part.length() : Math.addExact(total, part.length());
            }
            if (movie) {
                File combined = new File(folder,"movie.mp4");
                input = new Input(new FileInputStream(combined),null);
                ArchiveInput result = new ArchiveInput(input,null,null);
                result.parts = folder;
                result.orderedVolumes = java.util.Collections.singletonList(combined.getName());
                ready = true;
                return result;
            }
            File lead = new File(folder, set.names.get(set.lead));
            input = new Input(new FileInputStream(lead), null);
            String type = "RAR".equals(set.type) ? NativeArchiveReader.detect(input.channel) : set.type;
            if (type == null || ("RAR".equals(set.type) && !type.startsWith("Rar")))
                throw new IOException("分卷 RAR 文件头无效。");
            File engine = new File(context.getApplicationInfo().nativeLibraryDir, "libdirectunzip7z.so");
            ArchiveInput result = new ArchiveInput(input, null,
                    new NativeArchiveReader(engine, lead, type, sources.size(), total));
            result.parts = folder;
            result.orderedVolumes = set.names;
            ready = true;
            return result;
        } finally {
            if (!ready) try { if (input != null) input.close(); } finally { cleanParts(folder); }
        }
    }

    static ArchiveInput openArchive(Context context, Uri uri, ArchiveEngine.Cancellation cancel) throws IOException {
        Input input = open(context, uri, cancel);
        File snapshot = input.temporary;
        boolean ready = false;
        try {
            String type = NativeArchiveReader.detect(input.channel);
            if (type == null) {
                ready = true;
                return new ArchiveInput(input, null, null);
            }
            if (snapshot == null) {
                snapshot = File.createTempFile("directunzip-archive-", ".tmp", context.getCacheDir());
                input.channel.position(0);
                byte[] buffer = new byte[ArchiveEngine.BLOCK];
                try (OutputStream output = new FileOutputStream(snapshot)) {
                    for (int count; (count = input.stream.read(buffer)) >= 0; ) {
                        cancel.check();
                        output.write(buffer, 0, count);
                    }
                }
            }
            File engine = new File(context.getApplicationInfo().nativeLibraryDir, "libdirectunzip7z.so");
            ArchiveInput archive = new ArchiveInput(input, snapshot, new NativeArchiveReader(engine, snapshot, type));
            ready = true;
            return archive;
        } finally {
            if (!ready) {
                try { input.close(); }
                finally { if (snapshot != null && snapshot != input.temporary) snapshot.delete(); }
            }
        }
    }

    // A batch import may point to a child document under the original tree grant.
    static String rootId(Uri tree) {
        return tree.getPathSegments().size()==4 && "document".equals(tree.getPathSegments().get(2))
                ? DocumentsContract.getDocumentId(tree) : DocumentsContract.getTreeDocumentId(tree);
    }

    static Uri root(Uri tree) {
        return DocumentsContract.buildDocumentUriUsingTree(tree, rootId(tree));
    }

    static List<VideoEngine.SourceEntry> folderSources(Context context, Uri tree, Uri output,
            ArchiveEngine.Cancellation cancel) throws IOException {
        return folderSources(context,tree,output,cancel,null,null);
    }

    static List<VideoEngine.SourceEntry> saveSources(Context context, Uri source, Uri destination,
            ArchiveEngine.Cancellation cancel, SaveSearch.Folder match) throws IOException {
        String excluded=Objects.equals(source.getAuthority(),destination.getAuthority())
                ? DocumentsContract.getTreeDocumentId(destination) : null;
        return folderSources(context,source,Uri.EMPTY,cancel,excluded,match);
    }

    private static List<VideoEngine.SourceEntry> folderSources(Context context, Uri tree, Uri output,
            ArchiveEngine.Cancellation cancel, String excludedFolder, SaveSearch.Folder match) throws IOException {
        ContentResolver resolver = context.getContentResolver();
        String treeId = match==null ? rootId(tree) : match.id;
        String rootName = match==null ? name(resolver,root(tree),"文件夹") : match.name;
        checkComponent(rootName);
        String outputId = null;
        if (Objects.equals(tree.getAuthority(), output.getAuthority()) && DocumentsContract.isDocumentUri(context, output))
            outputId = DocumentsContract.getDocumentId(output);

        List<VideoEngine.SourceEntry> entries = new ArrayList<>();
        Deque<String[]> pending = new ArrayDeque<>();
        Set<String> visited = new HashSet<>();
        Set<String> selected=match==null ? null : match.selected;
        boolean filesOnly=selected!=null;
        Set<String> subfolders=new HashSet<>();
        if (filesOnly) for (String file:selected) {
            int split=file.indexOf('/');
            if (split>0) subfolders.add(file.substring(0,split));
        }
        pending.push(new String[] { treeId, rootName + "/" });
        String[] columns = { Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE };
        while (!pending.isEmpty()) {
            cancel.check();
            String[] folder = pending.pop();
            if (folder[0].equals(excludedFolder)) throw new IOException("请将保存位置选在来源文件夹之外。");
            if (!visited.add(folder[0])) throw new IOException("所选文件夹包含重复或循环的子目录。");
            if (!filesOnly) entries.add(new VideoEngine.SourceEntry(folder[1], 0, null));
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, folder[0]);
            Set<String> names = new HashSet<>();
            try (Cursor rows = resolver.query(children, columns, null, null, null)) {
                if (rows == null) throw new IOException("无法读取文件夹：" + folder[1]);
                while (rows.moveToNext()) {
                    cancel.check();
                    String id = rows.getString(0);
                    if (id == null) throw new IOException("文件提供方没有返回文件标识。");
                    Uri doc = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                    if (id.equals(outputId) || doc.equals(output)) continue;
                    String childName = rows.getString(1);
                    if (filesOnly) {
                        // Still check for a nested destination without copying any child directories.
                        if (Document.MIME_TYPE_DIR.equals(rows.getString(2))) {
                            if (treeId.equals(folder[0]) && subfolders.contains(childName))
                                pending.push(new String[]{id,folder[1]+childName+"/"});
                            else if (excludedFolder!=null) pending.push(new String[]{id,""});
                            continue;
                        }
                        if (childName==null || folder[1].isEmpty()) continue;
                        String relative=folder[1].substring(rootName.length()+1)+childName;
                        if (!selected.contains(relative)) continue;
                    }
                    checkComponent(childName);
                    String path = folder[1] + childName;
                    if (!names.add(childName.toLowerCase(Locale.ROOT)))
                        throw new IOException("文件夹内有无法区分的重名路径：" + path);
                    if (Document.MIME_TYPE_DIR.equals(rows.getString(2))) {
                        pending.push(new String[] { id, path + "/" });
                    } else {
                        long size = rows.isNull(3) ? -1 : rows.getLong(3);
                        if (size < 0) {
                            try (Input input = open(context, doc, cancel)) { size = input.channel.size(); }
                        }
                        entries.add(new VideoEngine.SourceEntry(path, size, () -> {
                            InputStream contents = resolver.openInputStream(doc);
                            if (contents == null) throw new FileNotFoundException("无法读取文件：" + path);
                            return contents;
                        }));
                    }
                }
            }
        }
        if (filesOnly && entries.size()!=selected.size()) throw new IOException("存档文件已变化，请重新识别。");
        return entries;
    }

    private static void checkComponent(String name) throws IOException {
        if (name == null || name.isEmpty() || name.equals(".") || name.equals("..")
                || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0 || name.indexOf('\0') >= 0)
            throw new IOException("文件夹包含无效名称：" + name);
    }

    static void tryDelete(ContentResolver resolver, Uri uri) {
        try { DocumentsContract.deleteDocument(resolver, uri); }
        catch (IOException | RuntimeException ignored) { }
    }

    static final class Tree implements ArchiveEngine.OutputTree, Closeable {
        private final ContentResolver resolver;
        private final Uri tree, root, staged;
        private final Map<String, Uri> directories = new HashMap<>();
        private final Set<String> children = new HashSet<>();
        private final List<Uri> created = new ArrayList<>();
        private final List<NestedSource> nested = new ArrayList<>();
        private String flatten;
        private boolean published;
        Uri publishedUri;

        Tree(ContentResolver resolver, Uri tree) throws IOException {
            this(resolver, tree, AndroidFiles.root(tree));
        }

        private Tree(ContentResolver resolver, Uri tree, Uri parent) throws IOException {
            this.resolver = resolver;
            this.tree = tree;
            root = parent;
            staged = create(root, DocumentsContract.Document.MIME_TYPE_DIR, ".解读-" + UUID.randomUUID());
            directories.put("", staged);
        }

        private static final class NestedSource {
            final Uri parent, uri;
            final String name;
            NestedSource(Uri parent, Uri uri, String name) {
                this.parent = parent;
                this.uri = uri;
                this.name = name;
            }
        }

        static final class Expansion {
            int remaining = 64, entries = 20000, expanded, skipped, differentCode;
            int depth = 3, videoDepth = 64, limited, lowSpace;
            TransferPolicy policy;
            boolean hasRunnable;

            void inspect(ArchiveEngine.Package archive) throws IOException {
                if (ArchiveEngine.highExpansion(archive.total, archive.end - archive.start))
                    throw new IOException("解压体积异常，已停止。请检查来源，或仅选择需要的少量文件。");
                for (ArchiveEngine.Entry entry : archive.items)
                    if (!entry.directory && ArchiveEngine.runnable(entry.name)) hasRunnable = true;
            }

            String warning() { return hasRunnable ? " 含可执行文件或安装包，请核对来源后再打开。" : ""; }
            long bytes = 4L * 1024 * 1024 * 1024;

            String summary() {
                return " 内层已解压 " + expanded + " 个，跳过 " + skipped + " 个。"
                        + (limited == 0 ? "" : "达到内层上限 " + limited + " 个。")
                        + (lowSpace == 0 ? "" : "空间不足或无法检测 " + lowSpace + " 个。")
                        + (differentCode == 0 ? "" : "其中 " + differentCode + " 个解压码不同，已保留原包。");
            }
        }

        void applyPlan(GamePlan plan) {
            if (plan.prefix.isEmpty()) return;
            String path = "";
            for (String part : plan.prefix.split("/")) {
                path = path.isEmpty() ? part : path + "/" + part;
                directories.put(path, staged);
            }
        }

        String prepare(ArchiveEngine.Package archive, String name) throws IOException {
            flatten = ArchiveEngine.matchingRoot(archive, name);
            if (flatten == null) return name;
            directories.put(flatten, staged);
            return flatten;
        }

        void expand(Context context, Expansion budget, int depth, String videoCode,
                ArchiveEngine.Cancellation cancel) throws IOException {
            for (NestedSource source : nested) {
                cancel.check();
                if (budget.remaining <= 0) { budget.skipped++; continue; }
                budget.remaining--;
                try (ArchiveInput input = openArchive(context, source.uri, cancel)) {
                    ArchiveEngine.Package archive = input.inspect(null, cancel);
                    String memberCode = archive.mp4 ? videoCode : null;
                    if (archive.unsupported || (archive.encrypted && (memberCode == null || memberCode.isEmpty()))) {
                        budget.skipped++;
                        continue;
                    }
                    if (depth >= (archive.mp4 && archive.encrypted ? budget.videoDepth : budget.depth) ||
                            archive.total > budget.bytes || archive.items.size() > budget.entries) {
                        budget.limited++;
                        budget.skipped++;
                        continue;
                    }
                    budget.inspect(archive);
                    if (budget.policy != null) {
                        try { budget.policy.check(tree, archive.total, 0); }
                        catch (IOException low) { budget.lowSpace++; budget.skipped++; continue; }
                    }
                    budget.bytes -= archive.total;
                    budget.entries -= archive.items.size();
                    try (Tree child = new Tree(resolver, tree, source.parent)) {
                        String name = child.prepare(archive, fileName(withoutExtension(source.name), "解压结果"));
                        input.extract(archive, memberCode, child, percent -> {}, cancel);
                        child.expand(context, budget, depth + 1, videoCode, cancel);
                        cancel.check();
                        child.publish(name);
                        budget.expanded++;
                    }
                } catch (ArchiveEngine.WrongCode wrong) {
                    cancel.check();
                    budget.skipped++;
                    budget.differentCode++;
                } catch (IOException | GeneralSecurityException | SecurityException | IllegalArgumentException error) {
                    cancel.check();
                    budget.skipped++;
                }
            }
        }

        @Override public boolean direct() { return true; }
        @Override public void directory(String path) throws IOException { directoryUri(path); }

        private Uri directoryUri(String path) throws IOException {
            Uri dir = directories.get(path);
            if (dir != null) return dir;
            Uri parent = staged;
            String key = "";
            for (String segment : path.split("/")) {
                key = key.isEmpty() ? segment : key + "/" + segment;
                Uri child = directories.get(key);
                if (child == null) {
                    if (!children.add(key)) throw new IOException("包内文件与文件夹重名：" + key);
                    child = create(parent, DocumentsContract.Document.MIME_TYPE_DIR, segment);
                    directories.put(key, child);
                }
                parent = child;
            }
            return parent;
        }

        @Override public OutputStream file(String path) throws IOException {
            int split = path.lastIndexOf('/');
            Uri parent = split < 0 ? staged : directoryUri(path.substring(0, split));
            String name = path.substring(split + 1);
            if (!children.add(path)) throw new IOException("包内文件重名：" + path);
            int dot = name.lastIndexOf('.');
            String mime = dot < 0 ? null : MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                    name.substring(dot + 1).toLowerCase(Locale.ROOT));
            Uri output = create(parent, mime != null ? mime : "application/octet-stream", name);
            String extension = name.substring(dot + 1).toLowerCase(Locale.ROOT);
            if (dot >= 0 && (extension.equals("zip") || extension.equals("7z") || extension.equals("rar") || extension.equals("mp4")))
                nested.add(new NestedSource(parent, output, name));
            OutputStream stream = resolver.openOutputStream(output, "wt");
            if (stream == null) throw new IOException("无法写入：" + name);
            return new BufferedOutputStream(stream, 32768);
        }

        String publish(String name) throws IOException {
            Uri docs = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(root));
            Set<String> existing = new HashSet<>();
            try (Cursor rows = resolver.query(docs, new String[] { DocumentsContract.Document.COLUMN_DISPLAY_NAME },
                    null, null, null)) {
                if (rows != null) {
                    while (rows.moveToNext())
                        if (!rows.isNull(0)) existing.add(rows.getString(0).toLowerCase(Locale.ROOT));
                }
            }
            String selected = name;
            for (int n = 2; existing.contains(selected.toLowerCase(Locale.ROOT)); n++)
                selected = name + " (" + n + ")";
            Uri result = DocumentsContract.renameDocument(resolver, staged, selected);
            if (result == null) throw new IOException("该目录不支持完成解压。请选择设备上的可写目录。");
            publishedUri = result;
            published = true;
            return AndroidFiles.name(resolver, result, selected);
        }

        private Uri create(Uri parent, String type, String name) throws IOException {
            Uri uri = DocumentsContract.createDocument(resolver, parent, type, name);
            if (uri == null) throw new IOException("无法在所选目录中创建：" + name);
            created.add(uri);
            return uri;
        }

        @Override public void close() {
            if (published) return;
            for (int i = created.size() - 1; i >= 0; i--) tryDelete(resolver, created.get(i));
        }
    }
}
