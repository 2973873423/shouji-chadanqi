package com.daohuo.app;

final class ScannerFrame {
    private ScannerFrame() {}

    static byte[] rotateClockwise(byte[] data, int width, int height) {
        byte[] rotated = new byte[width * height];
        for (int y = 0; y < height; y++)
            for (int x = 0; x < width; x++)
                rotated[x * height + height - 1 - y] = data[y * width + x];
        return rotated;
    }
}
