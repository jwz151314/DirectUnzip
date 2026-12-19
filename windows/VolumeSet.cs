using System;
using System.IO;
using System.Threading;
using System.Collections.Generic;
using System.Text.RegularExpressions;

namespace DirectUnzip
{
    // A numbered stream starts at 001. A spanned ZIP opens at its final directory (.zip).
    internal sealed class VolumeSet
    {
        internal string Lead, Format, Stem;
        internal int Count;
        internal long Bytes;
        internal readonly List<string> Files = new List<string>();
        private static readonly Regex Pattern = new Regex(
            @"^(.+?)(?:\.part([0-9]+)\.rar|\.z([0-9]{2,})|\.([0-9]{3,})|\.zip)$",
            RegexOptions.IgnoreCase | RegexOptions.CultureInvariant);

        internal static string[] Group(string[] files, CancellationToken token)
        {
            var seen = new HashSet<string>(StringComparer.OrdinalIgnoreCase);
            var result = new List<string>();
            foreach (string file in files)
            {
                token.ThrowIfCancellationRequested();
                string full = Path.GetFullPath(file);
                if (seen.Contains(full)) continue;
                VolumeSet group = Find(full, seen, token);
                result.Add(group.Lead);
                seen.Add(full);
            }
            return result.ToArray();
        }

        internal static VolumeSet Find(string path, HashSet<string> seen = null, CancellationToken token = default(CancellationToken))
        {
            path = Path.GetFullPath(path);
            var input = new FileInfo(path);
            var single = new VolumeSet { Lead = path, Count = 1, Bytes = input.Length,
                Stem = Path.GetFileNameWithoutExtension(path) };
            single.Files.Add(path);
            var match = Pattern.Match(input.Name);
            if (!match.Success) return single;
            string stem = match.Groups[1].Value;
            int group = match.Groups[2].Success ? 2 : match.Groups[4].Success ? 4 : 3;
            string prefix = stem + (group == 2 ? ".part" : group == 3 ? ".z" : ".");
            if (group == 3 && !match.Groups[3].Success && !File.Exists(Path.Combine(input.DirectoryName, stem + ".z01")))
                return single;
            var parts = new Dictionary<int, FileInfo>();
            FileInfo end = null;
            long bytes = 0;
            foreach (var file in input.Directory.EnumerateFiles())
            {
                token.ThrowIfCancellationRequested();
                if (group == 3 && string.Equals(file.Name, stem + ".zip", StringComparison.OrdinalIgnoreCase))
                    end = file;
                else
                {
                    if (!file.Name.StartsWith(prefix, StringComparison.OrdinalIgnoreCase)) continue;
                    var m = Pattern.Match(file.Name);
                    if (!m.Groups[group].Success || !string.Equals(stem, m.Groups[1].Value, StringComparison.OrdinalIgnoreCase)) continue;
                    int index;
                    if (!int.TryParse(m.Groups[group].Value, out index) || index < 1 || parts.ContainsKey(index))
                        throw new InvalidDataException("分卷编号重复或无效：" + file.Name);
                    parts.Add(index, file);
                }
                if ((file.Attributes & FileAttributes.ReparsePoint) != 0 || file.Length == 0)
                    throw new InvalidDataException("分卷为空或是链接：" + file.Name);
                if (seen != null) seen.Add(file.FullName);
                bytes = checked(bytes + file.Length);
            }
            if (group == 3 && end == null) throw new InvalidDataException("缺少末卷 " + stem + ".zip");
            for (int i = 1; i <= Math.Max(1, parts.Count); i++)
                if (!parts.ContainsKey(i)) throw new InvalidDataException("缺少第 " + i + " 卷，请将所有分卷放在同一目录。");
            if (parts.Count == 1 && group != 3) throw new InvalidDataException("只找到一卷，请将全部分卷放在同一目录。");
            var result = new VolumeSet { Lead = (end ?? parts[1]).FullName, Count = parts.Count + (end == null ? 0 : 1),
                Bytes = bytes, Stem = group == 4 ? Regex.Replace(stem, @"\.(zip|7z)$", "", RegexOptions.IgnoreCase) : stem,
                Format = group == 4 ? "Split" : group == 3 ? "zip" : "RAR" };
            for (int i = 1; i <= parts.Count; i++) result.Files.Add(parts[i].FullName);
            if (end != null) result.Files.Add(end.FullName);
            return result;
        }
    }
}
