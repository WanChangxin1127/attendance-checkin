using System.Buffers.Binary;

// 只读取 JPEG APP1 或 PNG eXIf 中的定位目录，所有偏移均相对于当前 TIFF 数据段
internal static class PhotoGps
{
    internal static (double Lat, double Lng) Read(byte[] bytes)
    {
        try
        {
            ReadOnlySpan<byte> data = bytes, tiff = default;
            var jpeg = data.StartsWith(new byte[] { 255, 216 });
            int pos = jpeg ? 2 : 8;
            while (pos < data.Length)
            {
                ReadOnlySpan<byte> part;
                if (jpeg)
                {
                    if (data[pos++] != 255) break;
                    while (data[pos] == 255) pos++;
                    var tag = data[pos++];
                    if (tag is 0xda or 0xd9) break;
                    if (tag == 1 || tag is >= 0xd0 and <= 0xd7) continue;
                    int size = BinaryPrimitives.ReadUInt16BigEndian(data[pos..]);
                    part = data.Slice(pos + 2, size - 2);
                    pos += size;
                    if (tag != 0xe1 || !part.StartsWith("Exif\0\0"u8)) continue;
                    part = part[6..];
                }
                else
                {
                    int size = BinaryPrimitives.ReadInt32BigEndian(data[pos..]);
                    var tag = data.Slice(pos + 4, 4);
                    part = data.Slice(pos + 8, size);
                    pos = checked(pos + 12 + size);
                    if (tag.SequenceEqual("IEND"u8)) break;
                    if (!tag.SequenceEqual("eXIf"u8)) continue;
                }
                Need(tiff.IsEmpty && !part.IsEmpty, 422, 4012);
                tiff = part;
            }
            Need(!tiff.IsEmpty, 422, 4011);
            return Parse(tiff);
        }
        catch (Exception ex) when (ex is ArgumentOutOfRangeException or IndexOutOfRangeException or OverflowException)
        {
            throw new Fault(422, 4012);
        }
    }

    private static (double, double) Parse(ReadOnlySpan<byte> input)
    {
        var data = input.ToArray();
        try
        {
            bool little = data[0] == 'I';
            Need((little || data[0] == 'M') && data[1] == data[0], 422, 4012);
            int Short(int p) => little ? BinaryPrimitives.ReadUInt16LittleEndian(data.AsSpan(p)) : BinaryPrimitives.ReadUInt16BigEndian(data.AsSpan(p));
            uint Long(int p) => little ? BinaryPrimitives.ReadUInt32LittleEndian(data.AsSpan(p)) : BinaryPrimitives.ReadUInt32BigEndian(data.AsSpan(p));
            int Offset(int p) => checked((int)Long(p));
            Need(Short(2) == 42, 422, 4012);
            int Entry(int directory, int tag, int type, int count)
            {
                int total = Short(directory), found = -1;
                Need(total <= (data.Length - directory - 2) / 12, 422, 4012);
                for (int i = 0; i < total; i++)
                {
                    int e = directory + 2 + 12 * i;
                    if (Short(e) != tag) continue;
                    Need(found < 0 && Short(e + 2) == type && Long(e + 4) == count, 422, 4012);
                    found = e + 8;
                }
                Need(found >= 0, 422, tag == 0x8825 ? 4011 : 4012);
                return found;
            }
            int gps = Offset(Entry(Offset(4), 0x8825, 4, 1));
            double Coordinate(int tag, char positive, char negative, int limit)
            {
                int r = Entry(gps, tag, 2, 2);
                var sign = data[r];
                Need((sign == positive || sign == negative) && data[r + 1] == 0, 422, 4012);
                int start = Offset(Entry(gps, tag + 1, 5, 3));
                Need(start <= data.Length - 24, 422, 4012);
                double Number(int p) => (double)Long(p) / Long(p + 4);
                double d = Number(start), m = Number(start + 8), s = Number(start + 16);
                double value = d + m / 60 + s / 3600;
                Need(m < 60 && s < 60 && double.IsFinite(value) && value <= limit, 422, 4012);
                return sign == positive ? value : -value;
            }
            return (Coordinate(1, 'N', 'S', 90), Coordinate(3, 'E', 'W', 180));
        }
        finally { CryptographicOperations.ZeroMemory(data); }
    }
}
