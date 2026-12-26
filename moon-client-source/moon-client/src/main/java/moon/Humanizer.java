package moon;

import java.util.Random;

/** Camera easing and placement rhythm. */
public final class Humanizer {
    public enum Style {
        RELAXED("Relaxed", 20f, 4.5f, 3, 6),
        NORMAL("Normal", 30f, 6.5f, 2, 4),
        FOCUSED("Focused", 42f, 9.5f, 1, 2);

        public final String label;
        final float maxTurn, accel;
        final int minDelay, maxDelay;

        Style(String label, float maxTurn, float accel, int minDelay, int maxDelay) {
            this.label = label; this.maxTurn = maxTurn; this.accel = accel;
            this.minDelay = minDelay; this.maxDelay = maxDelay;
        }
    }

    private final Random random = new Random();
    public Style style = Style.NORMAL;
    private float yawSpeed, pitchSpeed;
    private float tremorYaw, tremorPitch;
    private double pace = 1.0;

    public void reset() { yawSpeed = 0; pitchSpeed = 0; tremorYaw = 0; tremorPitch = 0; pace = 1.0; }

    public static float wrap(float degrees) {
        float d = degrees % 360f;
        if (d >= 180f) d -= 360f;
        if (d < -180f) d += 360f;
        return d;
    }

    private float ease(float speed, float error) {
        float wanted = Math.max(-style.maxTurn, Math.min(style.maxTurn, error * 0.5f));
        float change = Math.max(-style.accel, Math.min(style.accel, wanted - speed));
        float next = speed + change;
        if (Math.abs(next) > Math.abs(error)) next = error;
        return next;
    }

    /** Returns {yaw, pitch} one tick closer to the target. */
    public float[] turn(float yaw, float pitch, float targetYaw, float targetPitch) {
        float yawError = wrap(targetYaw - yaw);
        float pitchError = targetPitch - pitch;
        yawSpeed = ease(yawSpeed, yawError);
        pitchSpeed = ease(pitchSpeed, pitchError);
        float nextYaw = yaw + yawSpeed;
        float nextPitch = pitch + pitchSpeed;
        // A hand is never perfectly still once it's roughly on target - a faint, slowly drifting tremor
        // instead of a dead lock, too small to spoil where the click actually lands.
        if (Math.abs(yawError) < 2f && Math.abs(pitchError) < 2f) {
            tremorYaw = Math.max(-0.5f, Math.min(0.5f, tremorYaw + (float) random.nextGaussian() * 0.12f));
            tremorPitch = Math.max(-0.5f, Math.min(0.5f, tremorPitch + (float) random.nextGaussian() * 0.12f));
            nextYaw += tremorYaw;
            nextPitch += tremorPitch;
        } else {
            tremorYaw *= 0.8f;
            tremorPitch *= 0.8f;
        }
        return new float[] {nextYaw, Math.max(-90f, Math.min(90f, nextPitch))};
    }

    /** Ticks to wait before a click. The pace drifts so speed changes gradually. */
    public int delay(boolean switchedItem, boolean fiddly, boolean newLayer) {
        pace = Math.max(0.7, Math.min(1.4, pace + random.nextGaussian() * 0.05));
        double ticks = style.minDelay + random.nextInt(style.maxDelay - style.minDelay + 1);
        if (fiddly) ticks += 1 + random.nextInt(3);
        if (switchedItem) ticks += 1 + random.nextInt(3);
        if (newLayer) ticks += 6 + random.nextInt(10);
        return (int) Math.max(1, Math.round(ticks * pace));
    }

    /** A point within [min, max], biased toward the middle but not dead on it. */
    public double spot(double min, double max) {
        double mid = (min + max) / 2.0;
        double spread = (max - min) * 0.28;
        double v = mid + random.nextGaussian() * spread;
        return Math.max(min + (max - min) * 0.08, Math.min(max - (max - min) * 0.08, v));
    }

    /** A spot on a full block face, in roughly the middle 60%. */
    public double spot() {
        return spot(0.22, 0.78);
    }
}
