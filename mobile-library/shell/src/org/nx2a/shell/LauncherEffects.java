package org.nx2a.shell;

import android.animation.ValueAnimator;
import android.app.NotificationManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.SoundPool;
import android.provider.Settings;
import android.view.InputDevice;
import android.view.KeyEvent;

final class LauncherEffects {
    static final String SOUNDS = "interface_sounds", VOLUME = "interface_volume", FOLLOW_TOUCH = "follow_touch_sounds";
    static final String REDUCED_MOTION = "reduced_motion", OPENING = "opening_animation", NINTENDO_BUTTONS = "nintendo_buttons";
    static final int DEFAULT_VOLUME = 35;
    private final Context context;
    private final AudioManager audio;
    private final SoundPool pool;
    private final int[] samples;
    private final boolean[] loaded;

    enum Cue {
        FOCUS(R.raw.s2_focus), CONFIRM(R.raw.s2_confirm), OPEN(R.raw.s2_panel_open), BOOT(R.raw.s2_boot);

        final int resource;
        Cue(int resource) { this.resource = resource; }
    }

    LauncherEffects(Context context) {
        this.context = context;
        audio = context.getSystemService(AudioManager.class);
        AudioAttributes attributes = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
        pool = new SoundPool.Builder().setMaxStreams(2).setAudioAttributes(attributes).build();
        samples = new int[Cue.values().length];
        loaded = new boolean[samples.length];
        pool.setOnLoadCompleteListener((source, id, status) -> {
            for (int i = 0; i < samples.length; i++) if (samples[i] == id) loaded[i] = status == 0;
        });
        for (Cue cue : Cue.values()) samples[cue.ordinal()] = pool.load(context, cue.resource, 1);
    }

    static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("shell_options", Context.MODE_PRIVATE);
    }

    static boolean motion(Context context) {
        return ValueAnimator.areAnimatorsEnabled() && !preferences(context).getBoolean(REDUCED_MOTION, false);
    }

    static KeyEvent labelGamepad(Context context, KeyEvent event) {
        if (!event.isFromSource(InputDevice.SOURCE_GAMEPAD)
                || !preferences(context).getBoolean(NINTENDO_BUTTONS, false)) return event;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_BUTTON_A: return withKeyCode(event, KeyEvent.KEYCODE_BUTTON_B);
            case KeyEvent.KEYCODE_BUTTON_B: return withKeyCode(event, KeyEvent.KEYCODE_BUTTON_A);
            case KeyEvent.KEYCODE_BUTTON_X: return withKeyCode(event, KeyEvent.KEYCODE_BUTTON_Y);
            case KeyEvent.KEYCODE_BUTTON_Y: return withKeyCode(event, KeyEvent.KEYCODE_BUTTON_X);
            default: return event;
        }
    }

    static KeyEvent withKeyCode(KeyEvent event, int code) {
        return new KeyEvent(event.getDownTime(), event.getEventTime(), event.getAction(), code,
            event.getRepeatCount(), event.getMetaState(), event.getDeviceId(), event.getScanCode(),
            event.getFlags(), event.getSource());
    }

    int volume() { return Math.max(0, Math.min(100, preferences(context).getInt(VOLUME, DEFAULT_VOLUME))); }

    String state() {
        int mute = mutedReason();
        return mute != 0 ? context.getString(mute) : context.getString(R.string.s2_global_audio_on, mediaPercent());
    }

    String test() {
        int mute = mutedReason();
        if (mute != 0) return context.getString(mute);
        return play(Cue.CONFIRM) ? context.getString(R.string.s2_global_audio_tested, mediaPercent())
            : context.getString(R.string.s2_global_audio_unavailable);
    }

    boolean play(Cue cue) {
        if (mutedReason() != 0 || !loaded[cue.ordinal()]) return false;
        float gain = volume() * (cue == Cue.FOCUS ? 0.003f : 0.005f);
        return pool.play(samples[cue.ordinal()], gain, gain, 1, 0, 1f) != 0;
    }

    void pause() { pool.autoPause(); }
    void release() { pool.release(); }

    private int mutedReason() {
        SharedPreferences prefs = preferences(context);
        if (!prefs.getBoolean(SOUNDS, true)) return R.string.s2_global_audio_off;
        if (volume() == 0) return R.string.s2_global_audio_zero;
        if (audio == null) return R.string.s2_global_audio_unavailable;
        if (audio.getRingerMode() != AudioManager.RINGER_MODE_NORMAL) return R.string.s2_global_audio_silent;
        NotificationManager notifications = context.getSystemService(NotificationManager.class);
        if (notifications != null) {
            int policy = notifications.getCurrentInterruptionFilter();
            if (policy != NotificationManager.INTERRUPTION_FILTER_ALL
                    && policy != NotificationManager.INTERRUPTION_FILTER_UNKNOWN) return R.string.s2_global_audio_dnd;
        }
        if (prefs.getBoolean(FOLLOW_TOUCH, false)
                && Settings.System.getInt(context.getContentResolver(), Settings.System.SOUND_EFFECTS_ENABLED, 0) == 0)
            return R.string.s2_global_audio_touch;
        return mediaPercent() == 0 || audio.isStreamMute(AudioManager.STREAM_MUSIC)
            ? R.string.s2_global_audio_media : 0;
    }

    private int mediaPercent() {
        int stream = AudioManager.STREAM_MUSIC;
        int max = audio.getStreamMaxVolume(stream);
        return max == 0 ? 0 : Math.round(audio.getStreamVolume(stream) * 100f / max);
    }
}
