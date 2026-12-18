using System;
using System.IO;
using System.Threading;

namespace DirectUnzip
{
    internal sealed class VideoCover
    {
        private static readonly byte[] PayloadId =
        {
            0x38, 0x6e, 0x81, 0xef, 0x1d, 0xb0, 0x4e, 0x20,
            0xaf, 0x0d, 0x29, 0xe0, 0x52, 0xa0, 0x73, 0x65
        };

        internal long Length { get; private set; }
        private long openEndedBox = -1;

        internal static VideoCover Inspect(FileStream input, CancellationToken token)
        {
            var cover = new VideoCover();
            var header = new byte[16];
            bool videoTrack = false;
            bool mediaData = false;
            long fileLength = input.Length;
            while (cover.Length < fileLength)
            {
                token.ThrowIfCancellationRequested();
                if (videoTrack && mediaData && fileLength - cover.Length >= 4 &&
                    BitConverter.ToUInt32(ArchiveReader.ReadAt(input, cover.Length, 4), 0) == 0x04034b50)
                {
                    // Older wrapped videos place the ZIP directly after the last video box.
                    ZipPackage package = ArchiveReader.ReadDirectory(input, token);
                    if (package.Items.Exists(item => item.LocalOffset == cover.Length)) break;
                }

                Mp4Metadata.Box box;
                if (!Mp4Metadata.TryReadBox(input, cover.Length, fileLength, header, out box)
                    || (cover.Length == 0 && box.Type != "ftyp"))
                    throw new InvalidDataException("无法识别封面视频的 MP4 结构。请选择原始 MP4 或可识别的封装视频。");
                if (box.Type == "uuid" && box.End == fileLength && videoTrack && mediaData && IsPayloadBox(input, box))
                    break;
                if (box.Type == "moov")
                    videoTrack |= HasVideoTrack(input, box, token);
                if (box.Type == "mdat" && box.Length > 0)
                    mediaData = true;
                if (box.ExtendsToEnd)
                {
                    if (box.End - cover.Length > uint.MaxValue)
                        throw new InvalidDataException("封面视频的最后一个数据块超过 4 GiB 且没有显式长度，请先另存为标准 MP4。");
                    cover.openEndedBox = cover.Length;
                }
                cover.Length = box.End;
            }
            if (!videoTrack || !mediaData)
                throw new InvalidDataException("封面 MP4 缺少视频轨道或媒体数据。");
            return cover;
        }

        internal void CopyTo(FileStream input, Stream output, Action<int> onBytes, CancellationToken token)
        {
            input.Position = 0;
            byte[] buffer = new byte[1024 * 1024];
            long remaining = Length;
            while (remaining > 0)
            {
                token.ThrowIfCancellationRequested();
                int count = (int)Math.Min(buffer.Length, remaining);
                ArchiveReader.ReadExactly(input, buffer, 0, count);
                // Write the final header in one pass so a resumed prefix is identical.
                for (int i = 0; openEndedBox >= 0 && i < 4; i++)
                {
                    long index = openEndedBox + i - (Length - remaining);
                    if (index >= 0 && index < count)
                        buffer[index] = (byte)((Length - openEndedBox) >> ((3 - i) * 8));
                }
                output.Write(buffer, 0, count);
                remaining -= count;
                onBytes(count);
            }
        }

        internal static void WritePayloadHeader(Stream output, long payloadSize)
        {
            bool extended = payloadSize > uint.MaxValue - 24;
            WriteBigEndian(output, extended ? 1UL : (ulong)payloadSize + 24, 4);
            output.WriteByte((byte)'u');
            output.WriteByte((byte)'u');
            output.WriteByte((byte)'i');
            output.WriteByte((byte)'d');
            if (extended) WriteBigEndian(output, (ulong)payloadSize + 32, 8);
            output.Write(PayloadId, 0, PayloadId.Length);
        }

        private static bool IsPayloadBox(FileStream input, Mp4Metadata.Box box)
        {
            if (box.Length < PayloadId.Length + 4) return false;
            byte[] id = ArchiveReader.ReadAt(input, box.Offset, PayloadId.Length);
            for (int i = 0; i < id.Length; i++)
                if (id[i] != PayloadId[i]) return false;
            return true;
        }

        private static bool HasVideoTrack(FileStream input, Mp4Metadata.Box movie, CancellationToken token)
        {
            foreach (Mp4Metadata.Box track in Mp4Metadata.Boxes(input, movie.Offset, movie.End, token))
            {
                if (track.Type != "trak") continue;
                foreach (Mp4Metadata.Box media in Mp4Metadata.Boxes(input, track.Offset, track.End, token))
                {
                    if (media.Type != "mdia") continue;
                    foreach (Mp4Metadata.Box child in Mp4Metadata.Boxes(input, media.Offset, media.End, token))
                    {
                        if (child.Type == "hdlr" && child.Length >= 12 &&
                            Mp4Metadata.ReadUInt32(ArchiveReader.ReadAt(input, child.Offset + 8, 4), 0) == 0x76696465)
                            return true;
                    }
                }
            }
            return false;
        }

        private static void WriteBigEndian(Stream output, ulong value, int size)
        {
            for (int shift = (size - 1) * 8; shift >= 0; shift -= 8)
                output.WriteByte((byte)(value >> shift));
        }
    }
}
