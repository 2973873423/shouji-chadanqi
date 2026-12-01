package com.daohuo.app;

import java.util.Arrays;
import org.junit.Test;

public class ScannerFrameTest {
    @Test public void rotatesRectangularLuminanceWithoutChroma() {
        byte[] original = {1, 2, 3, 4, 5, 6, 99, 99, 99};
        check(original);
    }

    private static void check(byte[] original) {
        byte[] rotated = ScannerFrame.rotateClockwise(original, 3, 2);
        if (!Arrays.equals(rotated, new byte[]{4, 1, 5, 2, 6, 3}))
            throw new AssertionError("90 degree luminance rotation");
        rotated = ScannerFrame.rotateClockwise(rotated, 2, 3);
        rotated = ScannerFrame.rotateClockwise(rotated, 3, 2);
        rotated = ScannerFrame.rotateClockwise(rotated, 2, 3);
        if (!Arrays.equals(rotated, new byte[]{1, 2, 3, 4, 5, 6}))
            throw new AssertionError("four rotations restore image");
    }
}
