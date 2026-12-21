package it.smg.hu.projection;

/** UI thread scratch space. JNI copies x, y, pointer id before onTouch returns. */
final class TouchPoints {
    static final int LIMIT = 32;
    final int[] data = new int[3 * LIMIT];
    private final int width, height, targetWidth, targetHeight;

    TouchPoints(int width, int height, int targetWidth, int targetHeight) {
        this.width = width;
        this.height = height;
        this.targetWidth = targetWidth;
        this.targetHeight = targetHeight;
    }

    boolean accepts(int count, int index) {
        return count > 0 && count <= LIMIT && index >= 0 && index < count
                && width > 0 && height > 0 && targetWidth > 0 && targetHeight > 0;
    }

    void set(int index, float x, float y, int id) {
        int offset = 3 * index;
        data[offset] = scale(x, width, targetWidth);
        data[offset + 1] = scale(y, height, targetHeight);
        data[offset + 2] = id;
    }

    // A drag may end outside the surface. Keep RELEASE within the last pixel.
    private static int scale(float position, int source, int target) {
        int pixel = (int) (source == target ? position : position * target / source);
        return Math.max(0, Math.min(target - 1, pixel));
    }
}
