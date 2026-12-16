package com.handbreaker.game;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.SoundPool;

/** Plays the beeps from tools/make_sounds.py. */
final class Sounds {
    private static final int[] FILES = {R.raw.bounce, R.raw.brick, R.raw.laser, R.raw.boom, R.raw.capsule, R.raw.life, R.raw.lose};
    private final SoundPool pool = new SoundPool.Builder().setMaxStreams(6).setAudioAttributes(new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build();
    private final int[] ids = new int[FILES.length];

    /** FILES is in the order of GameEngine.Sound. */
    Sounds(Context c) { for (int i = 0; i < FILES.length; i++) ids[i] = pool.load(c, FILES[i], 1); }

    /** One bit per GameEngine.Sound. */
    void play(int mask) { for (int i = 0; i < ids.length; i++) if ((mask >> i & 1) != 0) pool.play(ids[i], 1, 1, 1, 0, 1); }

    void close() { pool.release(); }
}
