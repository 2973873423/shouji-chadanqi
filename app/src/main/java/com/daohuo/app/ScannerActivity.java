package com.daohuo.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.hardware.Camera;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.common.HybridBinarizer;

import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

// ponytail: Camera keeps the APK small and supports older devices; upgrade to Camera2
// if vendor preview/focus behavior needs per-device control. No camera wrapper dependency.
@SuppressWarnings("deprecation")
public final class ScannerActivity extends Activity implements SurfaceHolder.Callback {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService decoder = Executors.newSingleThreadExecutor();
    private final AtomicBoolean decoding = new AtomicBoolean();
    private Camera camera;
    private SurfaceView preview;
    private FrameLayout previewBox;
    private Button torch;
    private boolean resumed, surfaceReady, done, failed, torchOn;
    private int generation, width, height, displayRotation;
    private String continuousFocus;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setResult(RESULT_CANCELED);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);
        root.setFitsSystemWindows(true);
        TextView instructions = new TextView(this);
        instructions.setText("将条码放在画面中央\n保持清晰，轻点画面重新对焦");
        instructions.setTextColor(Color.WHITE);
        instructions.setTextSize(18);
        instructions.setGravity(Gravity.CENTER);
        instructions.setPadding(16, 24, 16, 24);
        root.addView(instructions);
        previewBox = new FrameLayout(this);
        preview = new SurfaceView(this);
        preview.setContentDescription("相机预览，轻点重新对焦");
        previewBox.addView(preview, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        root.addView(previewBox, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout controls = new LinearLayout(this);
        torch = new Button(this);
        torch.setText("打开补光");
        torch.setEnabled(false);
        torch.setOnClickListener(v -> toggleTorch());
        controls.addView(torch, new LinearLayout.LayoutParams(0, -2, 1));
        Button manual = new Button(this);
        manual.setText("返回手动输入");
        manual.setOnClickListener(v -> finish());
        controls.addView(manual, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(controls);
        setContentView(root);
        preview.getHolder().addCallback(this);
        preview.setOnClickListener(v -> focus());
        previewBox.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> fitPreview());
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        openCamera();
    }

    @Override protected void onPause() {
        resumed = false;
        closeCamera();
        super.onPause();
    }

    @Override protected void onDestroy() {
        decoder.shutdownNow();
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(requestCode, permissions, grants);
        if (requestCode == 1) {
            if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) openCamera();
            else fail("没有相机权限。请返回主界面，手动输入条码或搜索商品。");
        }
    }

    @Override public void surfaceCreated(SurfaceHolder holder) { surfaceReady = true; openCamera(); }
    @Override public void surfaceChanged(SurfaceHolder holder, int format, int w, int h) { }
    @Override public void surfaceDestroyed(SurfaceHolder holder) { surfaceReady = false; closeCamera(); }

    private void openCamera() {
        if (!resumed || !surfaceReady || camera != null || done || failed
                || checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) return;
        try {
            int id = -1;
            Camera.CameraInfo info = new Camera.CameraInfo();
            for (int i = 0; i < Camera.getNumberOfCameras(); i++) {
                Camera.getCameraInfo(i, info);
                if (info.facing == Camera.CameraInfo.CAMERA_FACING_BACK) { id = i; break; }
            }
            if (id < 0) { fail("没有可用的后置相机，请返回手动输入。"); return; }
            camera = Camera.open(id);
            Camera.Parameters params = camera.getParameters();
            params.setPreviewFormat(ImageFormat.NV21);
            Camera.Size chosen = null;
            for (Camera.Size size : params.getSupportedPreviewSizes()) {
                if (size.width <= 1280 && size.height <= 960
                        && (chosen == null || size.width * size.height > chosen.width * chosen.height)) chosen = size;
            }
            if (chosen != null) params.setPreviewSize(chosen.width, chosen.height);
            List<String> focuses = params.getSupportedFocusModes();
            continuousFocus = null;
            if (focuses != null) {
                if (focuses.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE))
                    continuousFocus = Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE;
                else if (focuses.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO))
                    continuousFocus = Camera.Parameters.FOCUS_MODE_CONTINUOUS_VIDEO;
                if (continuousFocus != null) params.setFocusMode(continuousFocus);
                else if (focuses.contains(Camera.Parameters.FOCUS_MODE_AUTO)) params.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
            }
            List<String> flashes = params.getSupportedFlashModes();
            torch.setEnabled(flashes != null && flashes.contains(Camera.Parameters.FLASH_MODE_TORCH)
                    && flashes.contains(Camera.Parameters.FLASH_MODE_OFF));
            if (torch.isEnabled()) params.setFlashMode(Camera.Parameters.FLASH_MODE_OFF);
            camera.setParameters(params);
            Camera.Size actual = camera.getParameters().getPreviewSize();
            width = actual.width;
            height = actual.height;
            int rotation = getWindowManager().getDefaultDisplay().getRotation();
            int degrees = rotation == Surface.ROTATION_90 ? 90 : rotation == Surface.ROTATION_180 ? 180
                    : rotation == Surface.ROTATION_270 ? 270 : 0;
            displayRotation = (info.orientation - degrees + 360) % 360;
            camera.setDisplayOrientation(displayRotation);
            camera.setPreviewDisplay(preview.getHolder());
            camera.setErrorCallback((error, source) -> {
                if (source == camera) fail("相机已中断，请返回手动输入或重新扫码。");
            });
            camera.startPreview();
            fitPreview();
            if (continuousFocus == null) focus();
            nextFrame(generation);
        } catch (Exception e) { fail("无法启动相机，请返回手动输入或重新扫码。"); }
    }

    private void fitPreview() {
        if (width == 0 || height == 0 || previewBox.getWidth() == 0 || previewBox.getHeight() == 0) return;
        boolean rotated = displayRotation == 90 || displayRotation == 270;
        int w = rotated ? height : width, h = rotated ? width : height;
        float scale = Math.min((float) previewBox.getWidth() / w, (float) previewBox.getHeight() / h);
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) preview.getLayoutParams();
        int newWidth = Math.round(w * scale), newHeight = Math.round(h * scale);
        if (p.width != newWidth || p.height != newHeight) {
            p.width = newWidth; p.height = newHeight;
            preview.setLayoutParams(p);
        }
    }

    private void nextFrame(int token) {
        if (token != generation || camera == null || !resumed || done || failed) return;
        try {
            camera.setOneShotPreviewCallback((data, source) -> {
                if (token != generation || source != camera || done) return;
                if (!decoding.compareAndSet(false, true)) {
                    main.postDelayed(() -> nextFrame(token), 120);
                    return;
                }
                final int w = width, h = height;
                if (data == null || data.length < w * h) {
                    decoding.set(false);
                    fail("相机画面不可用，请返回手动输入。");
                    return;
                }
                byte[] luminance = Arrays.copyOf(data, w * h);
                decoder.execute(() -> {
                    String code = null;
                    try { code = decode(luminance, w, h); }
                    catch (RuntimeException e) {
                        main.post(() -> {
                            if (token == generation && resumed)
                                fail("无法识别相机画面，请返回手动输入。");
                        });
                        return;
                    }
                    finally { decoding.set(false); }
                    final String result = code;
                    main.post(() -> {
                        if (token != generation || !resumed || done || isFinishing() || isDestroyed()) return;
                        if (result != null) {
                            done = true;
                            closeCamera();
                            setResult(RESULT_OK, new Intent().putExtra("barcode", result));
                            finish();
                        } else main.postDelayed(() -> nextFrame(token), 120);
                    });
                });
            });
        } catch (RuntimeException e) { fail("相机画面不可用，请返回手动输入。"); }
    }

    private static String decode(byte[] data, int w, int h) {
        MultiFormatReader reader = new MultiFormatReader();
        EnumMap<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);
        hints.put(DecodeHintType.POSSIBLE_FORMATS, Arrays.asList(BarcodeFormat.EAN_13, BarcodeFormat.EAN_8,
                BarcodeFormat.UPC_A, BarcodeFormat.UPC_E, BarcodeFormat.CODE_128,
                BarcodeFormat.CODE_39, BarcodeFormat.ITF, BarcodeFormat.CODABAR));
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        reader.setHints(hints);
        // ZXing's 1D reader checks each row in both directions; the second image covers vertical bars.
        for (int orientation = 0; orientation < 2; orientation++) {
            try {
                PlanarYUVLuminanceSource source = new PlanarYUVLuminanceSource(data, w, h, 0, 0, w, h, false);
                return reader.decodeWithState(new BinaryBitmap(new HybridBinarizer(source))).getText();
            } catch (ReaderException ignored) {
                if (orientation == 0) {
                    data = ScannerFrame.rotateClockwise(data, w, h);
                    int oldWidth = w; w = h; h = oldWidth;
                }
            } finally { reader.reset(); }
        }
        return null;
    }

    private void focus() {
        Camera active = camera;
        if (active == null) return;
        try {
            Camera.Parameters p = active.getParameters();
            List<String> modes = p.getSupportedFocusModes();
            if (modes == null || !modes.contains(Camera.Parameters.FOCUS_MODE_AUTO)) return;
            active.cancelAutoFocus();
            p.setFocusMode(Camera.Parameters.FOCUS_MODE_AUTO);
            active.setParameters(p);
            active.autoFocus((success, source) -> {
                if (source != camera || continuousFocus == null) return;
                try {
                    source.cancelAutoFocus();
                    Camera.Parameters restore = source.getParameters();
                    restore.setFocusMode(continuousFocus);
                    source.setParameters(restore);
                } catch (RuntimeException ignored) { /* Camera can close during focus. */ }
            });
        } catch (RuntimeException ignored) {
            Toast.makeText(this, "暂时无法对焦，请调整距离后再试", Toast.LENGTH_SHORT).show();
        }
    }

    private void toggleTorch() {
        if (camera == null) return;
        try {
            Camera.Parameters p = camera.getParameters();
            p.setFlashMode(torchOn ? Camera.Parameters.FLASH_MODE_OFF : Camera.Parameters.FLASH_MODE_TORCH);
            camera.setParameters(p);
            torchOn = !torchOn;
            torch.setText(torchOn ? "关闭补光" : "打开补光");
        } catch (RuntimeException e) { Toast.makeText(this, "此设备暂时无法开启补光", Toast.LENGTH_SHORT).show(); }
    }

    private void closeCamera() {
        generation++;
        Camera active = camera;
        camera = null;
        torchOn = false;
        torch.setText("打开补光");
        torch.setEnabled(false);
        if (active != null) {
            try { active.setPreviewCallback(null); } catch (RuntimeException ignored) { }
            try { active.stopPreview(); } catch (RuntimeException ignored) { }
            try { active.release(); } catch (RuntimeException ignored) { }
        }
    }

    private void fail(String message) {
        if (failed || done || isFinishing() || isDestroyed()) return;
        failed = true;
        closeCamera();
        new AlertDialog.Builder(this).setTitle("可以手动输入").setMessage(message)
                .setPositiveButton("返回手动输入", (dialog, which) -> finish())
                .setOnCancelListener(dialog -> finish()).show();
    }
}
