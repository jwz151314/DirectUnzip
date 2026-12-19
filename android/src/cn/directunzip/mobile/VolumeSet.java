package cn.directunzip.mobile;

import java.io.*;
import java.util.*;
import java.util.regex.*;

// Android grants access to individual documents. Never treat a provider label as a local path.
final class VolumeSet {
    private static final Pattern PART = Pattern.compile(
            "^(.+?)(?:\\.part([0-9]+)\\.rar|\\.z([0-9]{2,})|\\.([0-9]{3,})|\\.zip)$", Pattern.CASE_INSENSITIVE);
    final List<String> names = new ArrayList<>();
    final List<Integer> indices = new ArrayList<>();
    final String stem, type;
    final int lead;

    VolumeSet(List<String> labels) throws IOException {
        String base = null;
        int group = 0, last = -1, width = 0;
        Map<Integer,Integer> byNumber = new HashMap<>();
        for (int i = 0; i < labels.size(); i++) {
            Matcher m = PART.matcher(labels.get(i));
            if (!m.matches()) throw new IOException("请选择同一组分卷。多个独立压缩包请用「批量解压」。");
            int kind = m.group(2) != null ? 2 : m.group(4) != null ? 4 : 3;
            if (base != null && (group != kind || !base.equalsIgnoreCase(m.group(1))))
                throw new IOException("不能混选不同的分卷。");
            base = m.group(1);
            group = kind;
            if (m.group(kind) == null) {
                if (last != -1) throw new IOException("重复的 ZIP 末卷。");
                last = i;
            } else {
                int n;
                try { n = Integer.parseInt(m.group(kind)); }
                catch (NumberFormatException e) { throw new IOException("分卷编号过大。"); }
                if (n < 1 || byNumber.put(n, i) != null) throw new IOException("分卷编号重复或无效。");
                if (n == 1) width = m.group(kind).length();
            }
        }
        if (base == null || labels.size() < 2) throw new IOException("请一次选齐全部分卷。");
        if (group == 3 && last == -1) throw new IOException("缺少末卷 " + base + ".zip");
        for (int i = 1; i <= byNumber.size(); i++) {
            Integer index = byNumber.get(i);
            if (index == null) throw new IOException("缺少第 " + i + " 卷。");
            String number = String.format(Locale.ROOT, "%0" + width + "d", i);
            names.add(group == 3 ? "data.z" + number : group == 2 ? "data.part" + number + ".rar"
                    : "data" + (base.toLowerCase(Locale.ROOT).endsWith(".zip") ? ".zip" : ".7z") + "." + number);
            indices.add(index);
        }
        if (last >= 0) { names.add("data.zip"); indices.add(last); }
        lead = last >= 0 ? names.size() - 1 : 0;
        stem = group == 4 ? base.replaceFirst("(?i)\\.(zip|7z)$", "") : base;
        type = group == 4 ? "Split" : group == 3 ? "zip" : "RAR";
    }
}
