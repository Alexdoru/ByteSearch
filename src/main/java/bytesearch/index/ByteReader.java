package bytesearch.index;

/** Reads what {@link ByteWriter} writes. Throws {@link IndexCorruptException} on truncated data. */
final class ByteReader {

    private final byte[] data;
    private int position;

    ByteReader(byte[] data) {
        this.data = data;
    }

    int readByte() {
        if (position >= data.length) {
            throw new IndexCorruptException("unexpected end of data");
        }
        return data[position++] & 0xFF;
    }

    byte[] readBytes(int length) {
        if (length < 0 || position + length > data.length) {
            throw new IndexCorruptException("unexpected end of data");
        }
        final byte[] result = new byte[length];
        System.arraycopy(data, position, result, 0, length);
        position += length;
        return result;
    }

    int readVarInt() {
        int result = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            final int b = readByte();
            result |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return result;
            }
        }
        throw new IndexCorruptException("malformed varint");
    }

    long readVarLong() {
        long result = 0;
        for (int shift = 0; shift < 70; shift += 7) {
            final int b = readByte();
            result |= (long) (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return result;
            }
        }
        throw new IndexCorruptException("malformed varint");
    }

    int readSignedVarInt() {
        final int raw = readVarInt();
        return (raw >>> 1) ^ -(raw & 1);
    }

    long readSignedVarLong() {
        final long raw = readVarLong();
        return (raw >>> 1) ^ -(raw & 1);
    }

    int readInt() {
        return readByte() << 24 | readByte() << 16 | readByte() << 8 | readByte();
    }

    long readLong() {
        return (long) readInt() << 32 | readInt() & 0xFFFFFFFFL;
    }

    boolean readBoolean() {
        return readByte() != 0;
    }

    /** A count that must fit in the remaining data, so corrupt input can't make us allocate huge arrays. */
    int readCount() {
        final int count = readVarInt();
        if (count < 0 || count > data.length - position) {
            throw new IndexCorruptException("invalid count " + count);
        }
        return count;
    }

    String readChars() {
        final int length = readCount();
        final char[] chars = new char[length];
        for (int i = 0; i < length; i++) {
            chars[i] = (char) readVarInt();
        }
        return new String(chars);
    }

    String readNullableChars() {
        return readBoolean() ? readChars() : null;
    }

    boolean atEnd() {
        return position == data.length;
    }
}
