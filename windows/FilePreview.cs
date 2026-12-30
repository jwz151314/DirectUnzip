using System;
using System.Drawing;
using System.IO;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace DirectUnzip
{
    internal static class FilePreview
    {
        internal static bool Picture(string name) { return Regex.IsMatch(name, @"\.(png|jpe?g|webp)\z", RegexOptions.IgnoreCase); }

        internal static void Check(string name, long size)
        {
            bool picture = Picture(name);
            if (!picture && !Regex.IsMatch(name, @"\.(txt|md|log|ini|csv|json)\z", RegexOptions.IgnoreCase))
                throw new InvalidDataException("可预览 TXT、MD、LOG、INI、CSV、JSON 文本和 PNG、JPEG、WebP 图片。");
            if (size < 0 || size > (picture ? 8 : 1) * 1048576)
                throw new InvalidDataException("预览上限为文本 1 MiB、图片 8 MiB。");
        }

        internal static string Decode(byte[] bytes)
        {
            Encoding encoding = new UTF8Encoding(false, true);
            if (bytes.Length >= 2 && bytes[0] == 255 && bytes[1] == 254) encoding = Encoding.Unicode;
            if (bytes.Length >= 2 && bytes[0] == 254 && bytes[1] == 255) encoding = Encoding.BigEndianUnicode;
            string text;
            try { text = encoding.GetString(bytes); }
            catch (DecoderFallbackException) { text = Encoding.GetEncoding(936).GetString(bytes); }
            if (text.IndexOf('\0') >= 0) throw new InvalidDataException("文件不是可预览的文本。");
            return text.TrimStart('\ufeff').Replace("\r\n","\n").Replace("\n","\r\n");
        }

        // Reject oversized dimensions before handing a compressed image to GDI+.
        private static int Word(byte[] data, int p) { return (data[p] << 8) + data[p+1]; }
        internal static void CheckPicture(byte[] data)
        {
            int w = 0, h = 0;
            if (data.Length >= 24 && BitConverter.ToUInt64(data,0) == 0x0A1A0A0D474E5089UL &&
                BitConverter.ToUInt32(data,12) == 0x52444849 && Word(data,16) == 0 && Word(data,20) == 0)
            { w = Word(data,18); h = Word(data,22); }
            else if (data.Length >= 4 && Word(data,0) == 0xffd8)
            {
                int p = 2;
                while (p + 9 <= data.Length && data[p] == 255)
                {
                    if (data[p+1] == 255) { p++; continue; }
                    int kind = data[p+1], length = Word(data,p+2);
                    if (length < 2 || p + length + 2 > data.Length) break;
                    if (kind >= 0xc0 && kind <= 0xc2 && length >= 8)
                    { h = Word(data,p+5); w = Word(data,p+7); break; }
                    if (kind == 0xda) break;
                    p += 2 + length;
                }
            }
            if (w == 0 || h == 0 || (long)w*h > 12000000)
                throw new InvalidDataException("图片格式无效或超过 1200 万像素。");
        }

        internal static void Show(Form parent, string source, string member, string code)
        {
            using (var dialog = new Form { Text = "预览 · " + member, Font = parent.Font,
                BackColor = AppTheme.Canvas, ForeColor = AppTheme.Ink, StartPosition = FormStartPosition.CenterParent,
                ClientSize = new Size(630, 460), MinimizeBox = false })
            using (var stop = new CancellationTokenSource())
            {
                var message = new TextBox { ReadOnly = true, Multiline = true, ScrollBars = ScrollBars.Vertical,
                    Text = "正在读取并校验文件…", Dock = DockStyle.Fill, BackColor = AppTheme.Field, ForeColor = AppTheme.Ink };
                dialog.Controls.Add(message);
                bool busy = true;
                Bitmap bitmap = null;
                dialog.FormClosing += delegate(object s, FormClosingEventArgs e) {
                    if (busy) { e.Cancel = true; stop.Cancel(); message.Text = "正在取消…"; }
                };
                dialog.Shown += async delegate {
                    try {
                        var bytes = await Task.Run(() => ArchiveReader.Preview(source, member, code, stop.Token));
                        if (Picture(member))
                        {
                            if(WebPicture.Matches(bytes))bitmap=WebPicture.Read(bytes,12000000,2048);
                            else {
                                CheckPicture(bytes);
                                using (var stream = new MemoryStream(bytes))
                                using (var image = Image.FromStream(stream, false, true)) bitmap = new Bitmap(image);
                            }
                            var box = new PictureBox { Image = bitmap, SizeMode = PictureBoxSizeMode.Zoom, Dock = DockStyle.Fill };
                            dialog.Controls.Add(box);
                            box.BringToFront();
                        }
                        else message.Text = Decode(bytes);
                    }
                    catch (ArchivePasswordException) {
                        dialog.Text = "解压码错误";
                        message.ForeColor = AppTheme.Error;
                        message.Text = ArchivePasswordException.Hint + "请返回解压设置重新输入。";
                    }
                    catch (Exception error) { message.Text = "无法预览。 " + error.Message; }
                    finally { busy = false; if (stop.IsCancellationRequested) dialog.Close(); }
                };
                try { dialog.ShowDialog(parent); } finally { if (bitmap != null) bitmap.Dispose(); }
            }
        }
    }
}
