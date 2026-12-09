package ru.spinesmart.monitor;

import java.util.Arrays;
import javax.crypto.spec.SecretKeySpec;

public final class MotorControlTest {
    public static void main(String[] args) throws Exception {
        byte[] key = new byte[32];
        for (int i = 0; i < key.length; ++i) key[i] = (byte)i;
        byte[] info = new byte[21];
        info[0] = 2;
        for (int i = 0; i < 16; ++i) info[i + 1] = (byte)i;
        MotorControl state = MotorControl.decode(info);
        byte[] actual = state.command(false, new SecretKeySpec(key, "HmacSHA256"));
        // Independent reference vector also exercised by the firmware verifier.
        byte[] expected = {2, 0, 0, 0, 1, 0x05, 0x51, 0x45, 0x38, (byte)0xc0, (byte)0x9e,
                0x02, (byte)0xad, (byte)0xf3, (byte)0xa1, 0x0e, (byte)0xe9};
        if (!state.ready() || !state.enabled() || !Arrays.equals(actual, expected))
            throw new AssertionError("Firmware compatibility vector failed");
        info[20] = 1;
        if (MotorControl.decode(info).counter != 1 || MotorControl.decode(new byte[20]) != null)
            throw new AssertionError("Invalid status parsing");

        SecretKeySpec signKey = new SecretKeySpec(key, "HmacSHA256");
        vector(state.command(3, 0, 0, signKey), "03000000012D65FAE15138CFEC53F275ED");
        vector(state.command(4, 5, 2, signKey), "040000000105028B80EF0AB04DF018CDC277BB");
        vector(state.command(4, 45, 60, signKey), "04000000012D3C0D359CE5CE6760ABF90981C7");
        int[][] invalid = {{4, 10}, {46, 10}, {15, 1}, {15, 61}};
        for (int[] values : invalid) {
            try {
                state.command(4, values[0], values[1], signKey);
                throw new AssertionError("Accepted invalid settings");
            } catch (IllegalArgumentException expectedRangeError) { }
        }
        byte[] preset = {1, 2, 1, (byte)0xc2, 1, 0x60, (byte)0xea, 0, 0, 0, 2};
        PostureProfile profile = PostureProfile.decode(preset);
        if (profile == null || profile.calibration != PostureProfile.CALIBRATING || profile.counter != 2
                || profile.tenths != 450 || profile.holdMs != 60000)
            throw new AssertionError("Invalid settings frame decoding");
        preset[0] = 2;
        if (PostureProfile.decode(preset) != null || PostureProfile.decode(new byte[10]) != null)
            throw new AssertionError("Accepted unsupported settings frame");
        System.out.println("MotorControl and posture profile tests passed");
    }

    private static void vector(byte[] actual, String hex) {
        byte[] reference = new byte[hex.length() / 2];
        for (int i = 0; i < reference.length; ++i)
            reference[i] = (byte)Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        if (!Arrays.equals(actual, reference)) throw new AssertionError("Cross-platform packet mismatch");
    }
}
