package cityconquest.engine;

import java.util.regex.Pattern;

/**
 * The two H3 operations the engine needs, on the 64-bit index itself (no native library on the hot path).
 * Layout: bit 63 reserved, bits 59-62 mode (1 = cell), bits 52-55 resolution, then 15 digits of 3 bits,
 * digit 1 in bits 42-44; unused digits are 7.
 */
public final class H3Cells {
    public static final int GAME_RES = 9;
    public static final int REGION_RES = 6;
    private static final Pattern HEX = Pattern.compile("^[0-9a-f]{15}$");

    private H3Cells() {}

    /** True for a 15-character lower-case H3 cell index at resolution 9. */
    public static boolean isGameCell(String h3) {
        if (h3 == null || !HEX.matcher(h3).matches()) return false;
        long h = Long.parseUnsignedLong(h3, 16);
        return mode(h) == 1 && resolution(h) == GAME_RES;
    }

    /** The region key: the resolution-6 parent of a cell (contracts/topics.md). */
    public static String region(String h3) {
        return parent(h3, REGION_RES);
    }

    public static String parent(String h3, int res) {
        long h = Long.parseUnsignedLong(h3, 16);
        int current = resolution(h);
        if (res < 0 || res > current) {
            throw new IllegalArgumentException("resolution " + res + " is not coarser than " + current + " for " + h3);
        }
        long p = (h & ~(0xFL << 52)) | ((long) res << 52);
        for (int digit = res + 1; digit <= current; digit++) {
            p |= 7L << ((15 - digit) * 3);
        }
        return Long.toHexString(p);
    }

    private static int mode(long h) {
        return (int) ((h >>> 59) & 0xF);
    }

    private static int resolution(long h) {
        return (int) ((h >>> 52) & 0xF);
    }
}
