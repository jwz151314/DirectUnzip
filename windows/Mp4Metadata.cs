using System.Collections.Generic;
using System.IO;
using System.Text;
using System.Threading;

namespace DirectUnzip
{
    internal static class Mp4Metadata
    {
        private static readonly Encoding FourCc = Encoding.GetEncoding(28591);

        internal struct Box
        {
            internal string Type;
            internal long Offset;
            internal long End;
            internal bool ExtendsToEnd;
            internal long Length { get { return End - Offset; } }
        }

        internal static IEnumerable<Box> Boxes(FileStream input, long start, long end, CancellationToken token)
        {
            var header = new byte[16];
            for (long offset = start; offset < end; )
            {
                token.ThrowIfCancellationRequested();
                Box box;
                if (!TryReadBox(input, offset, end, header, out box)) yield break;
                yield return box;
                offset = box.End;
            }
        }

        internal static bool TryReadBox(FileStream input, long offset, long end, byte[] header, out Box box)
        {
            box = new Box();
            long available = end - offset;
            if (available < 8) return false;
            input.Position = offset;
            ArchiveReader.ReadExactly(input, header, 0, 8);
            uint size32 = ReadUInt32(header, 0);
            int headerSize = 8;
            ulong size = size32 == 0 ? (ulong)available : size32;
            if (size32 == 1)
            {
                if (available < 16) return false;
                ArchiveReader.ReadExactly(input, header, 8, 8);
                size = ((ulong)ReadUInt32(header, 8) << 32) | ReadUInt32(header, 12);
                headerSize = 16;
            }
            if (size < (ulong)headerSize || size > (ulong)available) return false;
            box.Type = FourCc.GetString(header, 4, 4);
            box.Offset = offset + headerSize;
            box.End = offset + (long)size;
            box.ExtendsToEnd = size32 == 0;
            return true;
        }

        internal static uint ReadUInt32(byte[] data, int offset)
        {
            return ((uint)data[offset] << 24) | ((uint)data[offset + 1] << 16)
                | ((uint)data[offset + 2] << 8) | data[offset + 3];
        }
    }
}
