package ru.spinesmart.monitor;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import javax.crypto.Mac;
import javax.crypto.SecretKey;

final class MotorControl {
    private static final byte[] DOMAIN = "SpineSmart-cmd-v1".getBytes(StandardCharsets.US_ASCII);
    final int state;
    final byte[] nonce;
    final long counter;

    private MotorControl(int state, byte[] nonce, long counter) {
        this.state = state;
        this.nonce = nonce;
        this.counter = counter;
    }

    static MotorControl decode(byte[] data) {
        if (data.length != 21 || data[0] < 0 || data[0] > 3) return null;
        return new MotorControl(data[0], Arrays.copyOfRange(data, 1, 17),
                Integer.toUnsignedLong(ByteBuffer.wrap(data, 17, 4).getInt()));
    }

    boolean ready() { return state == 1 || state == 2; }
    boolean enabled() { return state == 2; }

    byte[] command(boolean enabled, SecretKey key) throws GeneralSecurityException {
        return command(enabled ? 1 : 2, 0, 0, key);
    }

    byte[] command(int operation, int degrees, int seconds, SecretKey key) throws GeneralSecurityException {
        if (!ready() || counter == 0xffffffffL) throw new GeneralSecurityException("Motor session unavailable");
        if (operation < 1 || operation > 4 || (operation == 4 && !PostureProfile.inRange(degrees, seconds)))
            throw new IllegalArgumentException("Invalid control values");
        int prefix = operation == 4 ? 7 : 5;
        byte[] packet = new byte[prefix + 12];
        ByteBuffer payload = ByteBuffer.wrap(packet).put((byte)operation).putInt((int)(counter + 1));
        if (operation == 4) payload.put((byte)degrees).put((byte)seconds);
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(key);
        mac.update(DOMAIN);
        mac.update(nonce);
        mac.update(packet, 0, prefix);
        byte[] tag = mac.doFinal();
        System.arraycopy(tag, 0, packet, prefix, 12);
        Arrays.fill(tag, (byte)0);
        return packet;
    }
}
