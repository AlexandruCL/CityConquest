package cityconquest.ledger.hex;

/** The H3 resolution-6 parent of a cell, by bit operations on the 64-bit index (no H3 library). */
public final class Region {

    private static final int REGION_RESOLUTION = 6;
    private static final int RESOLUTION_SHIFT = 52;
    private static final long RESOLUTION_MASK = 0xFL << RESOLUTION_SHIFT;
    /** Digits 7 to 15 are 3 bits each, in bits 0 to 26. A parent has them all set to 7. */
    private static final long UNUSED_DIGITS = (1L << 27) - 1;

    private Region() {}

    public static String of(String h3) {
        long index = Long.parseUnsignedLong(h3, 16);
        long resolution = (index & RESOLUTION_MASK) >>> RESOLUTION_SHIFT;
        if (resolution < REGION_RESOLUTION) {
            throw new IllegalArgumentException("h3 resolution " + resolution + " is coarser than the region: " + h3);
        }
        long parent = (index & ~RESOLUTION_MASK) | ((long) REGION_RESOLUTION << RESOLUTION_SHIFT) | UNUSED_DIGITS;
        return Long.toHexString(parent);
    }
}
