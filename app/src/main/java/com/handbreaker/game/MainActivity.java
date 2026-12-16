package com.handbreaker.game;

import android.Manifest;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

public final class MainActivity extends ComponentActivity implements HandTracker.Listener {
    private GameView view;
    private HandTracker tracker;
    private SharedPreferences prefs;
    private Sounds sounds;
    private boolean askedOnce, wantFront = true;
    private final ActivityResultLauncher<String> permission =
            registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
                if (granted) useHand(wantFront);
                else {
                    useTouch();
                    view.menuNote("The camera was not allowed, so touch stays on.");
                }
            });

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        prefs = getSharedPreferences("game", MODE_PRIVATE);
        sounds = new Sounds(this);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        view = new GameView(this, LevelRepository.load(this), prefs, sounds, this::choose);
        setContentView(view);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        WindowInsetsControllerCompat bars = WindowCompat.getInsetsController(getWindow(), view);
        bars.setSystemBarsBehavior(WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        bars.hide(WindowInsetsCompat.Type.systemBars());
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() { if (!view.back()) finish(); }
        });
        tracker = new HandTracker(this, this);
        wantFront = prefs.getBoolean("frontCamera", true);
        // Touch unless hand motion was chosen last time and the camera is still allowed.
        if (prefs.getBoolean("hand", false) && hasCamera()) useHand(wantFront);
        else view.setControls(false, wantFront, "");
    }

    private boolean hasCamera() { return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED; }

    /** From the main page's switch or the flip button. The camera is only asked for, and only on, with hand motion. */
    private void choose(boolean hand, boolean front) {
        wantFront = front;
        if (!hand) useTouch();
        else if (hasCamera()) useHand(front);
        else if (askedOnce && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            // Android no longer shows the question after two refusals
            view.menuNote("Allow the camera in settings, then tap Hand motion again.");
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null)));
        } else {
            askedOnce = true;
            permission.launch(Manifest.permission.CAMERA);
        }
    }

    private void useHand(boolean front) {
        prefs.edit().putBoolean("hand", true).putBoolean("frontCamera", front).apply();
        view.setControls(true, front, "Camera starting");
        tracker.start(front);
    }

    private void useTouch() {
        prefs.edit().putBoolean("hand", false).apply();
        tracker.stop();
        view.setControls(false, wantFront, "");
    }

    @Override protected void onPause() {
        view.pause();
        super.onPause();
    }

    @Override protected void onDestroy() {
        tracker.close();
        sounds.close();
        super.onDestroy();
    }

    @Override public void onFrame(Bitmap frame, float[] points, float paddle, boolean pinchStarted, boolean pinching) {
        view.onHandFrame(frame, points, paddle, pinchStarted, pinching);
    }

    @Override public void onTrackerError(String message) { view.cameraNote(message + ". Drag to play."); }
}
