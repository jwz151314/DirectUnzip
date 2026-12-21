package cn.directunzip.mobile;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Environment;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;
import android.system.StructStatVfs;
import android.provider.DocumentsContract;
import android.os.Build;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;

import java.io.*;
import java.util.HashMap;
import java.util.Map;

final class TransferPolicy {
    final Context context;
    final boolean enabled;
    static final int FAST = 0, STABLE = 1, SMART = 2;
    final int mode;
    final File videoCache;
    private final boolean useLegacyPart;
    boolean canResume;
    boolean videoSpaceUnknown;
    final AndroidFiles.Tree.Expansion budget = new AndroidFiles.Tree.Expansion();

    TransferPolicy(Context context, SharedPreferences prefs) {
        this.context = context;
        enabled = "cn.directunzip.publicapp".equals(context.getPackageName());
        videoCache = enabled && prefs.getBoolean("resume", false) ? directory(context) : null;
        useLegacyPart = enabled && !prefs.contains("resume");
        mode = prefs.getInt("extractionMode", FAST);
        if (!enabled) return;
        budget.depth = prefs.getInt("depth", 3);
        budget.videoDepth = prefs.getInt("videoDepth", 64);
        budget.bytes = prefs.getBoolean("unlimited", false) ? Long.MAX_VALUE :
                prefs.getInt("capacity", 4) * 1024L * ResumeOutput.MIB;
        budget.policy = this;
    }

    static File directory(Context context) { return new File(context.getNoBackupFilesDir(), "resume"); }

    static long usage(Context context) {
        File[] parts = directory(context).listFiles();
        long total = 0;
        if (parts != null) for (File file : parts) {
            if (!file.getName().matches("[0-9a-f]{64}[.](part|du2)")) continue;
            if (file.lastModified() < System.currentTimeMillis() - 7L * 86400000 && file.delete()) continue;
            total += file.length();
        }
        return total;
    }

    static boolean clear(Context context) {
        File[] parts = directory(context).listFiles();
        boolean cleared = true;
        if (parts != null) for (File f : parts)
            if (f.getName().matches("[0-9a-f]{64}[.](part|du2)") && !f.delete()) cleared = false;
        return cleared;
    }

    // A document URI can refer to removable storage or a provider with no local path.
    private File volume(Uri destination) {
        String auth = destination.getAuthority();
        if ("com.android.providers.downloads.documents".equals(auth))
            return Environment.getExternalStorageDirectory();
        if (!"com.android.externalstorage.documents".equals(auth)) return null;
        String id = DocumentsContract.isTreeUri(destination)
                ? DocumentsContract.getTreeDocumentId(destination) : DocumentsContract.getDocumentId(destination);
        String key = id.split(":", 2)[0];
        if ("primary".equalsIgnoreCase(key)) return Environment.getExternalStorageDirectory();
        if (Build.VERSION.SDK_INT >= 30) {
            for (StorageVolume drive : context.getSystemService(StorageManager.class).getStorageVolumes())
                if (key.equalsIgnoreCase(drive.getUuid())) return drive.getDirectory();
        }
        for (File dir : context.getExternalFilesDirs(null))
            if (dir != null && dir.getAbsolutePath().contains("/" + key + "/")) return dir;
        return null;
    }

    void check(Uri destination, long size, long extra) throws IOException {
        if (!enabled) return;
        File drive = volume(destination);
        if (drive == null) throw new IOException("无法检测目标剩余空间，请选择本机存储或可识别的存储卡。");
        boolean primary = drive.equals(Environment.getExternalStorageDirectory());
        ResumeOutput.requireSpace(drive.getUsableSpace(), primary ? Math.addExact(size, extra) : size);
        if (extra > 0) ResumeOutput.requireSpace(context.getNoBackupFilesDir().getUsableSpace(), extra);
    }

    private static boolean sameDevice(File directory, long device) {
        try {
            return Os.stat(directory.getAbsolutePath()).st_dev == device;
        } catch (ErrnoException | SecurityException ignored) {
            return false;
        }
    }

    private void checkVideo(OutputStream stream, Uri destination, long size, long extra) throws IOException {
        File cache = context.getNoBackupFilesDir();
        File primary = Environment.getExternalStorageDirectory();
        long available = VideoSpace.UNKNOWN;
        boolean shared = false;
        // Inspect the already open file. Reopening a document can truncate it or fail on a pipe.
        if (stream instanceof FileOutputStream) {
            try {
                FileDescriptor fd = ((FileOutputStream)stream).getFD();
                StructStat stat = Os.fstat(fd);
                if (OsConstants.S_ISREG(stat.st_mode)) {
                    StructStatVfs fs = Os.fstatvfs(fd);
                    available = VideoSpace.availableBytes(fs.f_blocks, fs.f_bavail, fs.f_frsize, fs.f_bsize);
                    shared = extra > 0 && (sameDevice(cache, stat.st_dev) || sameDevice(primary, stat.st_dev));
                }
            } catch (IOException | ErrnoException | SecurityException | UnsupportedOperationException ignored) {
                // Fall back to the document's storage volume.
            }
        }
        if (available == VideoSpace.UNKNOWN || (extra > 0 && !shared)) {
            try {
                File drive = volume(destination);
                if (drive != null) {
                    shared |= drive.equals(primary);
                    if (available == VideoSpace.UNKNOWN) available = drive.getUsableSpace();
                }
            } catch (IllegalArgumentException | SecurityException | UnsupportedOperationException ignored) {
                // The provider can still support writing without exposing a volume.
            }
        }
        VideoSpace.check(available, extra > 0 ? cache.getUsableSpace() : 0, shared, size, extra);
        if (available == VideoSpace.UNKNOWN) videoSpaceUnknown = true;
    }

    OutputStream video(OutputStream stream, Uri destination, String identity, ArchiveEngine.Cancellation task) {
        OutputStream buffered = new BufferedOutputStream(stream, 32768);
        File cache = videoCache;
        if (useLegacyPart && ResumeOutput.location(directory(context),"pack\n"+identity).isFile())
            cache = directory(context);
        canResume = cache != null;
        return enabled ? new ResumeOutput(buffered, cache, "pack\n" + identity,
                (size, extra) -> checkVideo(stream, destination, size, extra), task) : buffered;
    }

    ArchiveEngine.OutputTree extraction(AndroidFiles.Tree tree, ArchiveEngine.Package archive,
            String identity, Uri destination, ArchiveEngine.Cancellation task) throws IOException {
        check(destination, archive.total, 0);
        canResume = false;
        if (!enabled || mode == FAST) return tree;
        File cache = directory(context);
        String prefix = "extract\n" + identity + "\n" + destination + "\n";
        Map<String, Long> sizes = new HashMap<>();
        for (ArchiveEngine.Entry entry : archive.items) {
            task.check();
            if (entry.directory || entry.size < ResumeOutput.MINIMUM) continue;
            String path = ArchiveEngine.safeName(entry);
            if (mode == SMART && !ResumeOutput.location(cache, prefix + path).isFile()) {
                if (entry.size < (4L << 30)) continue;
                try {
                    long overhead = (entry.size / (512 * 1024) + 1) * 28;
                    check(destination, archive.total, Math.addExact(entry.size, overhead));
                } catch (IOException | ArithmeticException insufficient) {
                    continue; // Destination was already checked. Skip the optional cache.
                }
            }
            sizes.put(path, entry.size);
        }
        if (sizes.isEmpty()) return tree;
        canResume = true;
        return new ArchiveEngine.OutputTree() {
            @Override public void directory(String path) throws IOException { tree.directory(path); }
            @Override public OutputStream file(String path) throws IOException {
                OutputStream target = tree.file(path);
                Long bytes = sizes.get(path);
                if (bytes == null) return target;
                ResumeOutput output = new ResumeOutput(target, cache, prefix + path,
                        (size, extra) -> check(destination, size, extra), task);
                try {
                    output.prepare(bytes);
                    return output;
                } catch (IOException | RuntimeException failure) {
                    output.close();
                    throw failure;
                }
            }
        };
    }
}
