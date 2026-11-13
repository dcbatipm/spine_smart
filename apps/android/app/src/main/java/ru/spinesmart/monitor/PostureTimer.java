package ru.spinesmart.monitor;

/** Timed episodes use monotonic time and reset when fresh sensor data is unavailable. */
final class PostureTimer {
    private long since = -1, lastSample = -1;
    private boolean vibrated;
    void reset() { since = -1; lastSample = -1; vibrated = false; }
    boolean sample(long now, float angle, boolean valid, int vibrationSeconds, float reference, float tolerance) {
        if (!valid || Float.isNaN(angle) || Float.isInfinite(angle) || Math.abs(angle - reference) < tolerance) { reset(); return false; }
        if (lastSample >= 0 && (now < lastSample || now - lastSample > 3500)) reset();
        if (since < 0) since = now;
        lastSample = now;
        if (!vibrated && now - since >= vibrationSeconds * 1000L) { vibrated = true; return true; }
        return false;
    }
    boolean alert(long now) { return since >= 0 && lastSample >= 0 && now - lastSample <= 3500 && now - since >= 3000; }
}
