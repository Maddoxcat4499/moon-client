package moon;

/** Litematica stores block indices tightly packed; an entry may span two longs. */
public final class BitUnpack {
    public static int bitsFor(int paletteSize) {
        return Math.max(2, 32 - Integer.numberOfLeadingZeros(Math.max(1, paletteSize - 1)));
    }

    public static int get(long[] data, int bits, long index) {
        long startBit = index * bits;
        int word = (int) (startBit >>> 6);
        int offset = (int) (startBit & 63);
        long value = data[word] >>> offset;
        if (offset + bits > 64) value |= data[word + 1] << (64 - offset);
        return (int) (value & ((1L << bits) - 1));
    }
}
