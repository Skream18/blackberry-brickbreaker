package com.handbreaker.game;

import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.Size;
import androidx.activity.ComponentActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.content.ContextCompat;
import com.google.common.util.concurrent.ListenableFuture;
import com.google.mediapipe.framework.image.BitmapImageBuilder;
import com.google.mediapipe.tasks.components.containers.NormalizedLandmark;
import com.google.mediapipe.tasks.core.BaseOptions;
import com.google.mediapipe.tasks.vision.core.RunningMode;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker;
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Front or back camera -> hand landmarks. Everything stays in memory on the phone. */
final class HandTracker {
    interface Listener {
        /** Main thread. points = 21 x,y pairs in the preview (0..1), or null when no hand is visible. */
        void onFrame(Bitmap preview, float[] points, float paddle, boolean pinchStarted, boolean pinching);
        void onTrackerError(String message);
    }

    private static final String TAG = "HandTracker", NO_MODEL = "Hand tracking could not start on this phone";
    private final ComponentActivity activity;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final HandMapper mapper = new HandMapper();
    private HandLandmarker landmarker;
    private long lastStamp, frames, busyMs;
    private boolean modelAsked, running, front;
    private volatile boolean modelFailed;

    HandTracker(ComponentActivity activity, Listener listener) {
        this.activity = activity;
        this.listener = listener;
    }

    /** Needs the camera permission. Call again with the other camera to flip. CameraX follows the activity's lifecycle. */
    void start(boolean frontCamera) {
        running = true;
        front = frontCamera;
        if (modelFailed) { listener.onTrackerError(NO_MODEL); return; }
        if (!modelAsked) {
            modelAsked = true;
            worker.execute(this::loadModel);
        }
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(activity);
        future.addListener(() -> {
            if (!running || front != frontCamera) return;       // switched again in the meantime
            try {
                ProcessCameraProvider provider = future.get();
                provider.unbindAll();
                CameraSelector cam = frontCamera ? CameraSelector.DEFAULT_FRONT_CAMERA : CameraSelector.DEFAULT_BACK_CAMERA;
                if (!provider.hasCamera(cam)) {
                    listener.onTrackerError("This phone has no " + (frontCamera ? "front" : "back") + " camera");
                    return;
                }
                ImageAnalysis analysis = new ImageAnalysis.Builder()
                        .setResolutionSelector(new ResolutionSelector.Builder().setResolutionStrategy(new ResolutionStrategy(
                                new Size(640, 480), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                        .build();
                analysis.setAnalyzer(worker, image -> analyze(image, frontCamera));
                provider.bindToLifecycle(activity, cam, analysis);
            } catch (Throwable e) {
                fail("The camera could not be opened", e);
            }
        }, ContextCompat.getMainExecutor(activity));
    }

    /** Turns the camera off. */
    void stop() {
        if (!running) return;
        running = false;
        ListenableFuture<ProcessCameraProvider> future = ProcessCameraProvider.getInstance(activity);
        future.addListener(() -> {
            if (running) return;
            try { future.get().unbindAll(); } catch (Throwable e) { Log.e(TAG, "camera did not stop", e); }
        }, ContextCompat.getMainExecutor(activity));
    }

    private void loadModel() {
        try {
            landmarker = HandLandmarker.createFromOptions(activity, HandLandmarker.HandLandmarkerOptions.builder()
                    .setBaseOptions(BaseOptions.builder().setModelAssetPath("hand_landmarker.task").build())
                    .setRunningMode(RunningMode.VIDEO)
                    .setNumHands(1)
                    .setMinHandDetectionConfidence(0.5f)
                    .setMinHandPresenceConfidence(0.5f)
                    .setMinTrackingConfidence(0.5f)
                    .build());
            Log.i(TAG, "hand model loaded");
        } catch (Throwable e) {
            modelFailed = true;
            fail(NO_MODEL, e);
        }
    }

    void close() {
        worker.execute(() -> {
            if (landmarker != null) landmarker.close();
            landmarker = null;
        });
        worker.shutdown();
    }

    private void fail(String message, Throwable e) {
        Log.e(TAG, message, e);
        main.post(() -> listener.onTrackerError(message));
    }

    private void analyze(ImageProxy proxy, boolean mirror) {
        try (ImageProxy image = proxy) {
            if (landmarker == null) return;
            long t0 = SystemClock.uptimeMillis(), stamp = Math.max(lastStamp + 1, t0);
            lastStamp = stamp;
            Bitmap raw = image.toBitmap();
            // Upright. The front camera is mirrored like a looking glass; the back one already matches what you see.
            Matrix m = new Matrix();
            m.postRotate(image.getImageInfo().getRotationDegrees());
            if (mirror) m.postScale(-1, 1);
            Bitmap frame = Bitmap.createBitmap(raw, 0, 0, raw.getWidth(), raw.getHeight(), m, true);
            HandLandmarkerResult result = landmarker.detectForVideo(new BitmapImageBuilder(frame).build(), stamp);

            float[] points = null;
            float paddle = 0;
            boolean pinch = false;
            if (!result.landmarks().isEmpty()) {
                List<NormalizedLandmark> hand = result.landmarks().get(0);
                points = new float[hand.size() * 2];
                for (int i = 0; i < hand.size(); i++) {
                    points[2 * i] = hand.get(i).x();
                    points[2 * i + 1] = hand.get(i).y();
                }
                // palm centre = wrist + the four knuckles; steadier than any fingertip
                float palm = (points[0] + points[10] + points[18] + points[26] + points[34]) / 5;
                paddle = mapper.smooth(HandMapper.toPaddle(palm), stamp);
                float w = frame.getWidth(), h = frame.getHeight();
                pinch = mapper.pinchStarted(dist(points, 4, 8, w, h) / Math.max(1, dist(points, 0, 9, w, h)));
            }
            busyMs += SystemClock.uptimeMillis() - t0;
            if (++frames % 100 == 0) { Log.i(TAG, "frames " + frames + ", average " + busyMs / 100 + " ms"); busyMs = 0; }
            final float[] p = points;
            final float f = paddle;
            final boolean pinched = pinch, held = p != null && mapper.isPinching();
            main.post(() -> listener.onFrame(frame, p, f, pinched, held));
        } catch (Throwable e) {
            Log.e(TAG, "frame skipped", e);
        }
    }

    private static float dist(float[] p, int a, int b, float w, float h) {
        return (float) Math.hypot((p[2 * a] - p[2 * b]) * w, (p[2 * a + 1] - p[2 * b + 1]) * h);
    }
}
