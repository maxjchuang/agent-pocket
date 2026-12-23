package io.github.maxjchuang.agentpocket;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.hardware.Camera;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.Result;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

import java.util.List;

/**
 * 扫一扫：用后置摄像头对准电脑上 Codex 监控服务打印的二维码，扫到就直接连。
 *
 * 只用 ZXing 的解码核心（不引 camera 库），摄像头走系统 Camera API。
 */
public class ScanActivity extends Activity implements SurfaceHolder.Callback, Camera.PreviewCallback {

    public static final String EXTRA_RESULT = "scan_result";

    private static final String TAG = "CodexMonitorScan";
    private static final int REQ_CAMERA = 2001;

    private SurfaceView preview;
    private SurfaceHolder holder;
    private Camera camera;
    private FrameLayout root;
    private TextView hint;

    private final Handler ui = new Handler(Looper.getMainLooper());
    // 只用 QRCodeReader：比 MultiFormatReader 少走一遍格式轮询，也便于裁掉其他码制
    private final QRCodeReader reader = new QRCodeReader();
    // 单线程解码：每帧新建线程会拖垮 GC
    private final java.util.concurrent.ExecutorService decoder =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    private volatile boolean decoding = false;
    private volatile boolean done = false;
    private long lastAttempt = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        setContentView(root);

        preview = new SurfaceView(this);
        root.addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        holder = preview.getHolder();
        holder.addCallback(this);

        hint = new TextView(this);
        hint.setText("把电脑上 Codex 监控的二维码对准取景框");
        hint.setTextColor(Color.WHITE);
        hint.setTextSize(15);
        hint.setGravity(Gravity.CENTER);
        hint.setBackgroundColor(0x99000000);
        int pad = (int) (getResources().getDisplayMetrics().density * 16);
        hint.setPadding(pad, pad, pad, pad);
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hp.gravity = Gravity.BOTTOM;
        hp.bottomMargin = (int) (getResources().getDisplayMetrics().density * 80);
        root.addView(hint, hp);

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        if (requestCode == REQ_CAMERA) {
            boolean ok = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
            if (!ok) {
                hint.setText("没有相机权限，无法扫码。\n可以在设置里授权，或返回后手动输入地址。");
            } else {
                openCamera();
            }
        }
    }

    // ------------------------------------------------------------- 相机

    private void openCamera() {
        try {
            camera = Camera.open();
        } catch (Exception e) {
            Log.w(TAG, "open camera failed", e);
            hint.setText("打不开相机：" + e.getMessage());
            return;
        }
        if (camera == null) {
            hint.setText("没有可用的相机");
            return;
        }
        try {
            Camera.Parameters p = camera.getParameters();
            // 预览尺寸选一个不太大的，解码够用且省电
            Camera.Size best = null;
            for (Camera.Size s : p.getSupportedPreviewSizes()) {
                if (s.width >= 640 && s.height >= 480) {
                    if (best == null || s.width * s.height < best.width * best.height) best = s;
                }
            }
            if (best != null) p.setPreviewSize(best.width, best.height);
            List<String> focus = p.getSupportedFocusModes();
            if (focus != null && focus.contains(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE)) {
                p.setFocusMode(Camera.Parameters.FOCUS_MODE_CONTINUOUS_PICTURE);
            }
            camera.setParameters(p);
            camera.setDisplayOrientation(90);
            camera.setPreviewDisplay(holder);
            camera.setPreviewCallback(this);
            camera.startPreview();
        } catch (Exception e) {
            Log.w(TAG, "start preview failed", e);
            hint.setText("相机启动失败：" + e.getMessage());
        }
    }

    private void releaseCamera() {
        if (camera != null) {
            try {
                camera.setPreviewCallback(null);
                camera.stopPreview();
                camera.release();
            } catch (Exception ignored) {
            }
            camera = null;
        }
    }

    @Override
    public void surfaceCreated(SurfaceHolder h) {
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            openCamera();
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder h, int format, int w, int hh) {
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder h) {
        releaseCamera();
    }

    // ------------------------------------------------------------- 解码

    @Override
    public void onPreviewFrame(byte[] data, Camera cam) {
        if (done || decoding || data == null || cam == null) return;
        long now = System.currentTimeMillis();
        if (now - lastAttempt < 250) return; // 限流，避免占满 CPU
        lastAttempt = now;

        Camera.Size size;
        try {
            size = cam.getParameters().getPreviewSize();
        } catch (Exception e) {
            return;
        }
        decoding = true;

        final int w = size.width, h = size.height;
        // 复制一份数据交给解码线程：Camera 会复用这个 buffer
        final byte[] frame = data.clone();
        decoder.execute(() -> {
            try {
                // 注意：这里假设预览是 NV21（Android 默认）
                PlanarYUVLuminanceSource src =
                        new PlanarYUVLuminanceSource(frame, w, h, 0, 0, w, h, false);
                BinaryBitmap bmp = new BinaryBitmap(new HybridBinarizer(src));
                Result r = reader.decode(bmp);
                if (r != null && r.getText() != null) {
                    onDecoded(r.getText());
                }
            } catch (Exception ignored) {
                // 没扫到是常态，忽略
            } finally {
                decoding = false;
            }
        });
    }

    private void onDecoded(String text) {
        if (done) return;
        done = true;
        releaseCamera();
        runOnUiThread(() -> {
            Intent out = new Intent();
            out.putExtra(EXTRA_RESULT, text);
            setResult(RESULT_OK, out);
            finish();
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        releaseCamera();
    }

    @Override
    protected void onDestroy() {
        releaseCamera();
        decoder.shutdownNow();
        super.onDestroy();
    }
}
