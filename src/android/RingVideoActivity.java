/* SPDX-License-Identifier: Apache-2.0 */

package org.apache.cordova.mediacapture;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.hardware.Camera;
import android.media.CamcorderProfile;
import android.media.MediaMetadataRetriever;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.io.File;
import java.io.IOException;
import java.util.List;

/** In-app capture for opt-in, single-clip recordings. All callbacks run on the UI thread. */
@SuppressWarnings("deprecation") // Camera supports the plugin's pre-Camera2 Android targets.
public final class RingVideoActivity extends Activity implements SurfaceHolder.Callback,
        MediaRecorder.OnInfoListener, MediaRecorder.OnErrorListener, View.OnClickListener {
    static final String DURATION_MS = "durationMs";
    static final String QUALITY = "quality";
    static final String FILE_NAME = "fileName";
    static final int RESULT_FAILED = RESULT_FIRST_USER;

    private Camera camera;
    private CamcorderProfile profile;
    private MediaRecorder recorder;
    private File output;
    private SurfaceView preview;
    private RecordButton recordButton;
    private TextView timer;
    private int durationMs;
    private int orientation;
    private long startedAt;
    private boolean recording;
    private boolean finished;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        durationMs = getIntent().getIntExtra(DURATION_MS, 0);
        if (durationMs <= 0 || state != null) {
            // Never resume an interrupted capture or restart its timer.
            complete(RESULT_CANCELED);
            return;
        }

        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setFitsSystemWindows(true);
        preview = new SurfaceView(this);
        preview.getHolder().addCallback(this);
        root.addView(preview, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT, Gravity.CENTER));

        timer = new TextView(this);
        timer.setTextColor(Color.WHITE);
        timer.setTextSize(16);
        timer.setBackgroundColor(0x99000000);
        timer.setPadding(dp(12), dp(6), dp(12), dp(6));
        timer.setText(DateUtils.formatElapsedTime(durationMs / 1000));
        FrameLayout.LayoutParams clock = new FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        clock.topMargin = dp(16);
        root.addView(timer, clock);

        Button cancel = new Button(this);
        cancel.setText(android.R.string.cancel);
        cancel.setOnClickListener(this);
        FrameLayout.LayoutParams left = new FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.LEFT);
        left.leftMargin = dp(8);
        left.bottomMargin = dp(32);
        root.addView(cancel, left);

        recordButton = new RecordButton();
        recordButton.setOnClickListener(this);
        recordButton.setEnabled(false);
        FrameLayout.LayoutParams center = new FrameLayout.LayoutParams(dp(88), dp(88),
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        center.bottomMargin = dp(16);
        root.addView(recordButton, center);
        setContentView(root);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        if (finished || camera != null) return;
        try {
            Camera.CameraInfo info = new Camera.CameraInfo();
            int id = 0;
            int count = Camera.getNumberOfCameras();
            while (id < count) {
                Camera.getCameraInfo(id, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) break;
                id++;
            }
            if (id == count) {
                if (count == 0) {
                    complete(RESULT_FAILED);
                    return;
                }
                id = 0;
                Camera.getCameraInfo(id, info);
            }

            boolean front = info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT;
            int rotation = getWindowManager().getDefaultDisplay().getRotation() * 90;
            orientation = (info.orientation + (front ? rotation : -rotation) + 360) % 360;
            int quality = getIntent().getIntExtra(QUALITY, 1) == 0
                    ? CamcorderProfile.QUALITY_LOW : CamcorderProfile.QUALITY_HIGH;
            profile = CamcorderProfile.get(id, quality);
            camera = Camera.open(id);
            camera.setDisplayOrientation(front ? (360 - orientation) % 360 : orientation);
            Camera.Parameters parameters = camera.getParameters();
            Camera.Size size = previewSize(parameters);
            parameters.setPreviewSize(size.width, size.height);
            parameters.setRecordingHint(true);
            List<String> modes = parameters.getSupportedFocusModes();
            if (modes != null && modes.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO)) {
                parameters.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO);
            }
            camera.setParameters(parameters);
            fitPreview(size);
            camera.setPreviewDisplay(holder);
            camera.startPreview();
            recordButton.setEnabled(true);
        } catch (IOException | RuntimeException e) {
            complete(RESULT_FAILED);
        }
    }

    private Camera.Size previewSize(Camera.Parameters parameters) {
        Camera.Size preferred = parameters.getPreferredPreviewSizeForVideo();
        if (preferred == null) preferred = parameters.getPreviewSize();
        Camera.Size best = preferred;
        double ratio = (double) profile.videoFrameWidth / profile.videoFrameHeight;
        double distance = Double.MAX_VALUE;
        for (Camera.Size size : parameters.getSupportedPreviewSizes()) {
            if (size.width > preferred.width || size.height > preferred.height) continue;
            double difference = Math.abs((double) size.width / size.height - ratio);
            if (difference < distance || (difference == distance && size.width > best.width)) {
                best = size;
                distance = difference;
            }
        }
        return best;
    }

    private void fitPreview(Camera.Size size) {
        boolean portrait = orientation % 180 != 0;
        int width = portrait ? size.height : size.width;
        int height = portrait ? size.width : size.height;
        float scale = Math.min((float) preview.getWidth() / width, (float) preview.getHeight() / height);
        preview.setLayoutParams(new FrameLayout.LayoutParams(
                Math.round(scale * width), Math.round(scale * height), Gravity.CENTER));
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        // Orientation is locked for this activity.
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        complete(RESULT_CANCELED);
    }

    @Override
    public void onClick(View view) {
        if (finished) return;
        if (view != recordButton) {
            complete(RESULT_CANCELED);
        } else if (recording) {
            complete(RESULT_OK);
        } else if (camera != null && hasWindowFocus()) {
            startRecording();
        }
    }

    private void startRecording() {
        try {
            String extension;
            if (profile.fileFormat == MediaRecorder.OutputFormat.MPEG_4) {
                extension = ".mp4";
            } else if (profile.fileFormat == MediaRecorder.OutputFormat.THREE_GPP) {
                extension = ".3gp";
            } else {
                // Don't return a container mislabeled as MP4 to the File plugin.
                complete(RESULT_FAILED);
                return;
            }
            output = File.createTempFile("capture-", extension, getCacheDir());
            recorder = new MediaRecorder();
            recorder.setOnInfoListener(this);
            recorder.setOnErrorListener(this);
            camera.unlock();
            recorder.setCamera(camera);
            recorder.setAudioSource(MediaRecorder.AudioSource.CAMCORDER);
            recorder.setVideoSource(MediaRecorder.VideoSource.CAMERA);
            recorder.setProfile(profile);
            recorder.setOrientationHint(orientation);
            recorder.setMaxDuration(durationMs);
            recorder.setOutputFile(output.getAbsolutePath());
            recorder.setPreviewDisplay(preview.getHolder().getSurface());
            recorder.prepare();
            recorder.start();

            startedAt = SystemClock.elapsedRealtime();
            recording = true;
            recordButton.setContentDescription("Stop recording");
            recordButton.run();
        } catch (IOException | RuntimeException e) {
            complete(RESULT_FAILED);
        }
    }

    @Override
    public void onInfo(MediaRecorder source, int what, int extra) {
        if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) {
            complete(RESULT_OK);
        }
    }

    @Override
    public void onError(MediaRecorder source, int what, int extra) {
        complete(RESULT_FAILED);
    }

    @Override
    protected void onPause() {
        complete(RESULT_CANCELED);
        super.onPause();
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused && recording) complete(RESULT_CANCELED);
    }

    private void complete(int result) {
        if (finished) return;
        finished = true;
        if (recordButton != null) recordButton.removeCallbacks(recordButton);
        if (recorder != null) {
            if (recording && result == RESULT_OK) {
                try {
                    recorder.stop();
                } catch (RuntimeException ignored) {
                    // Max duration may have already stopped the recorder. Check the file below.
                }
            }
            recording = false;
            recorder.release();
            recorder = null;
        }
        if (camera != null) {
            camera.release();
            camera = null;
        }

        if (result == RESULT_OK && hasVideo()) {
            setResult(RESULT_OK, new Intent().putExtra(FILE_NAME, output.getName()));
        } else {
            if (output != null) output.delete();
            setResult(result == RESULT_OK ? RESULT_FAILED : result);
        }
        finish();
    }

    // An immediate second tap can stop the encoder before it has written a frame.
    private boolean hasVideo() {
        if (output == null || output.length() == 0) return false;
        try {
            MediaMetadataRetriever reader = new MediaMetadataRetriever();
            try {
                reader.setDataSource(output.getAbsolutePath());
                return "yes".equals(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO))
                        && Long.parseLong(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)) > 0;
            } finally {
                reader.release();
            }
        } catch (Exception invalidVideo) {
            return false;
        }
    }

    private final class RecordButton extends View implements Runnable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF ring = new RectF();
        private int remainingSeconds = -1;
        private float sweep;

        RecordButton() {
            super(RingVideoActivity.this);
            setFocusable(true);
            setContentDescription("Start recording");
        }

        @Override
        public void run() {
            if (!recording || finished) return;
            long elapsed = SystemClock.elapsedRealtime() - startedAt;
            if (elapsed >= durationMs) {
                complete(RESULT_OK);
                return;
            }
            int seconds = (int) ((durationMs - elapsed + 999) / 1000);
            if (seconds != remainingSeconds) {
                remainingSeconds = seconds;
                timer.setText(DateUtils.formatElapsedTime(seconds));
            }
            sweep = 360f * elapsed / durationMs;
            invalidate();
            postOnAnimation(this);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float center = getWidth() / 2f;
            float inset = dp(6);
            ring.set(inset, inset, getWidth() - inset, getHeight() - inset);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x99000000);
            canvas.drawCircle(center, center, center, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(dp(5));
            paint.setColor(0x99ffffff);
            canvas.drawOval(ring, paint);
            if (recording) {
                paint.setColor(0xff4ce5ff);
                canvas.drawArc(ring, -90, sweep, false, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(isEnabled() ? 0xffff4343 : Color.GRAY);
            if (recording) {
                float radius = dp(14);
                canvas.drawRect(center - radius, center - radius, center + radius, center + radius, paint);
            } else {
                canvas.drawCircle(center, center, dp(29), paint);
            }
        }
    }
}
