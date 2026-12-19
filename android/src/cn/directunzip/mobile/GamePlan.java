package cn.directunzip.mobile;

import java.io.IOException;
import java.util.Locale;
import java.util.regex.Pattern;

final class GamePlan {
    String folder, prefix = "", launcher;
    private static final Pattern TOOL = Pattern.compile("^(unins|setup|install|redist|vcredist|vc_redist|dxsetup|config|setting|crash|update|patch|bhvc)|卸载|安装|补丁|配置");
    private static final Pattern CN = Pattern.compile("(^|[._ -])(cn|chs|zh|sc)([._ -]|$)|汉化|中文|简体");
    private static final Pattern START = Pattern.compile("^(game|start|launch|play|启动)");

    static boolean risky(String path) {
        return path.length() > 160 || !path.matches("[A-Za-z0-9._:/-]*");
    }

    private static int rank(String path) {
        String name = path.substring(path.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        if ((!name.endsWith(".apk") && !name.endsWith(".exe")) || TOOL.matcher(name).find()) return -1;
        int score = CN.matcher(name).find() ? 100 : 0;
        if (START.matcher(name).find()) score += 15;
        if (name.contains("append") || name.contains("extra")) score -= 10;
        for (int i = 0; i < path.length(); i++) if (path.charAt(i) == '/') score--;
        return Math.max(0, 30 + score);
    }

    private static String shared(String a, String b) {
        if (a == null || a.equals(b)) return b;
        if (a.startsWith(b + "/")) return b;
        if (b.startsWith(a + "/")) return a;
        int last = 0;
        for (int i = 0; i < Math.min(a.length(),b.length()) && a.charAt(i) == b.charAt(i); i++)
            if (a.charAt(i) == '/') last = i;
        return a.substring(0,last);
    }

    GamePlan(ArchiveEngine.Package archive, String stem, boolean english, boolean compact) throws IOException {
        folder = stem;
        int best = -1;
        String common = null;
        for (ArchiveEngine.Entry entry : archive.items) {
            String path = ArchiveEngine.safeName(entry);
            if (entry.directory) continue;
            int score = rank(path);
            if (score > best) { launcher = path; best = score; }
            if (compact) common = shared(common, path.substring(0, Math.max(0,path.lastIndexOf('/'))));
        }
        if (common != null && !common.isEmpty()) {
            for (ArchiveEngine.Entry entry : archive.items) if (entry.directory) {
                String path = ArchiveEngine.safeName(entry);
                if (!common.startsWith(path + "/")) common = shared(common, path);
            }
            prefix = common;
            if (!prefix.isEmpty()) folder = prefix.substring(prefix.lastIndexOf('/') + 1);
        }
        if (!compact && !english) {
            String match = ArchiveEngine.matchingRoot(archive, stem);
            if (match != null) folder = prefix = match;
        }
        if (launcher != null && !prefix.isEmpty()) launcher = launcher.substring(prefix.length() + 1);
        if (english) {
            String basis = launcher == null ? folder : launcher.substring(launcher.lastIndexOf('/') + 1, launcher.lastIndexOf('.'));
            String slug = basis.replaceAll("[^a-zA-Z0-9]+", "_").replaceAll("^_|_$", "");
            folder = slug.isEmpty() ? "Game" : "Game_" + slug.substring(0, Math.min(32,slug.length()));
        }
    }

    static String prepend(String line, String previous) {
        StringBuilder result = new StringBuilder(line.replaceAll("[\\r\\n\\t]", " "));
        int count = 1;
        for (String row : previous.split("\n")) {
            if (!row.isEmpty() && count++ < 30) result.append('\n').append(row);
        }
        return result.toString();
    }
}
