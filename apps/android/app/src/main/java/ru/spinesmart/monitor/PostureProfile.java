package ru.spinesmart.monitor;

import java.nio.ByteBuffer;

final class PostureProfile {
    static final int NEEDS_REFERENCE = 0, SAVED = 1, CALIBRATING = 2,
            UNSTABLE = 3, STORAGE_ERROR = 4, SENSOR_LOST = 5;
    final int calibration, result, tenths, holdMs;
    final long counter;

    private PostureProfile(int calibration, int result, int tenths, int holdMs, long counter) {
        this.calibration = calibration;
        this.result = result;
        this.tenths = tenths;
        this.holdMs = holdMs;
        this.counter = counter;
    }

    static PostureProfile decode(byte[] data) {
        if (data == null || data.length != 11 || data[0] != 1) return null;
        int angle = (data[3] & 255) | ((data[4] & 255) << 8);
        int hold = (data[5] & 255) | ((data[6] & 255) << 8);
        if (data[1] < 0 || data[1] > SENSOR_LOST || data[2] < 0 || data[2] > 5
                || angle < 50 || angle > 450 || hold < 2000 || hold > 60000) return null;
        return new PostureProfile(data[1], data[2], angle, hold,
                Integer.toUnsignedLong(ByteBuffer.wrap(data, 7, 4).getInt()));
    }

    static boolean inRange(int degrees, int seconds) {
        return degrees >= 5 && degrees <= 45 && seconds >= 2 && seconds <= 60;
    }
}
