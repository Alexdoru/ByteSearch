package bytesearch.index;

import java.util.Arrays;

/** A growable byte buffer with the primitive encodings of the binary index format. */
final class ByteWriter {

    private byte[] data = new byte[4096];
    private int size;

    void writeByte(int value) {
        ensure(1);
        data[size++] = (byte) value;
    }

    void writeBytes(byte[] bytes) {
        ensure(bytes.length);
        System.arraycopy(bytes, 0, data, size, bytes.length);
        size += bytes.length;
    }

    /** Unsigned LEB128; negative values take five bytes. */
    void writeVarInt(int value) {
        int remaining = value;
        while ((remaining & ~0x7F) != 0) {
            writeByte((remaining & 0x7F) | 0x80);
            remaining >>>= 7;
        }
        writeByte(remaining);
    }

    void writeVarLong(long value) {
        long remaining = value;
        while ((remaining & ~0x7FL) != 0) {
            writeByte((int) (remaining & 0x7F) | 0x80);
            remaining >>>= 7;
        }
        writeByte((int) remaining);
    }

    /** Zigzag encoding, so small negative values stay small. */
    void writeSignedVarInt(int value) {
        writeVarInt((value << 1) ^ (value >> 31));
    }

    void writeSignedVarLong(long value) {
        writeVarLong((value << 1) ^ (value >> 63));
    }

    void writeInt(int value) {
        writeByte(value >>> 24);
        writeByte(value >>> 16);
        writeByte(value >>> 8);
        writeByte(value);
    }

    void writeLong(long value) {
        writeInt((int) (value >>> 32));
        writeInt((int) value);
    }

    void writeBoolean(boolean value) {
        writeByte(value ? 1 : 0);
    }

    /**
     * A string as its UTF-16 code units, each a varint. Unlike UTF-8 this keeps unpaired surrogates, which string
     * constants in class files may contain, and ASCII still takes one byte per character.
     */
    void writeChars(String value) {
        writeVarInt(value.length());
        for (int i = 0; i < value.length(); i++) {
            writeVarInt(value.charAt(i));
        }
    }

    /** A string that may be null. */
    void writeNullableChars(String value) {
        writeBoolean(value != null);
        if (value != null) {
            writeChars(value);
        }
    }

    byte[] toByteArray() {
        return Arrays.copyOf(data, size);
    }

    private void ensure(int extra) {
        if (size + extra > data.length) {
            data = Arrays.copyOf(data, Math.max(data.length * 2, size + extra));
        }
    }
}
