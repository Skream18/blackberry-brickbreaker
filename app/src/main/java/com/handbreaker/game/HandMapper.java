package com.handbreaker.game;

/** Turns hand landmarks into a steady paddle position and a clean pinch. No Android code. */
public final class HandMapper {
    /** Share of the camera picture on each side that is already "all the way over". Set by the paddle speed option. */
    private static volatile float margin = 0.15f;
    private static final float PINCH_ON = 0.28f, PINCH_OFF = 0.42f;

    private boolean has, pinching;
    private float x, dx;
    private long last;

    /** 0 = low, 1 = normal, 2 = high. Higher needs less hand movement for the full width. */
    public static void setSpeed(int speed) { margin = new float[]{0.08f, 0.15f, 0.26f}[speed]; }

    /** Palm position across the mirrored picture (0..1) -> paddle position (0..1). */
    public static float toPaddle(float mirroredX) {
        return Math.max(0, Math.min(1, (mirroredX - margin) / (1 - 2 * margin)));
    }

    /** One Euro filter: heavy smoothing while the hand rests, almost none while it moves. */
    public float smooth(float v, long ms) {
        if (!has || ms - last > 500) {
            has = true;
            x = v;
            dx = 0;
        } else if (ms > last) {
            float dt = (ms - last) / 1000f;
            dx += alpha(1f, dt) * ((v - x) / dt - dx);
            x += alpha(1.6f + 9f * Math.abs(dx), dt) * (v - x);
        }
        last = ms;
        return x;
    }

    private static float alpha(float cutoff, float dt) {
        float tau = (float) (1 / (2 * Math.PI * cutoff));
        return 1 / (1 + tau / dt);
    }

    /** gap = thumb tip to index tip, measured in palm lengths. True only at the moment a pinch starts. */
    public boolean pinchStarted(float gap) {
        if (!pinching && gap < PINCH_ON) return pinching = true;
        if (gap > PINCH_OFF) pinching = false;
        return false;
    }

    public boolean isPinching() { return pinching; }
}
