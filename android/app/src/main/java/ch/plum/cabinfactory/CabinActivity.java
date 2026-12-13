package ch.plum.cabinfactory;

import android.content.SharedPreferences;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.os.Build;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.RelativeLayout;

import org.libsdl.app.SDLActivity;

/**
 * Runs The Cabin Factory via Clean-Room Cranelift Lazy JIT (or Self-Build AOT bundle):
 * SDL3 hosts the Vulkan surface, input and audio; libmain.so hosts the Win64 runtime,
 * Cranelift ARM64 JIT, XAudio2.9 mixer, and Direct3D 11 via DXVK Native.
 */
public class CabinActivity extends SDLActivity implements SensorEventListener {
    /** Longest side of the render surface unless the player asked for full resolution. */
    static final int RENDER_MAX = 1280;

    @Override protected String[] getLibraries() {
        return new String[] { "SDL3", "main" };
    }

    @Override protected String[] getArguments() {
        return new String[] { Launcher.gameDir(this).getAbsolutePath(), Launcher.userDir(this).getAbsolutePath() };
    }

    static native void nativeSetPad(int buttons, int lt, int rt, int lx, int ly, int rx, int ry);
    static native void nativeTap(float x, float y);
    static native void nativeLook(float dx, float dy);

    private PadView padView;
    private SensorManager sensorManager;
    private Sensor gyroSensor;
    private String gyroMode = "off";
    private float gyroSens = 1.0f;
    private long lastGyroNs = 0L;
    private boolean hwLeftTriggerHeld = false;
    private static final float GYRO_DEADZONE_RAD_S = 0.03f;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (getWindow() != null) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
                getWindow().setAttributes(lp);
            }
        }
        if (mSurface == null) return;
        if (mLayout != null) {
            padView = new PadView(this);
            mLayout.addView(padView, new RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }

        SharedPreferences prefs = getSharedPreferences(Launcher.PREFS, MODE_PRIVATE);

        gyroMode = prefs.getString(Launcher.PREF_GYRO_MODE, "off");
        gyroSens = Math.max(25, Math.min(300, prefs.getInt(Launcher.PREF_GYRO_SENS, 100))) / 100f;
        if (!"off".equals(gyroMode)) {
            sensorManager = (SensorManager) getSystemService(SENSOR_SERVICE);
            if (sensorManager != null) {
                gyroSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
            }
        }

        CustomDriverManager drvMgr = new CustomDriverManager(this, prefs);
        String drvMode = drvMgr.getMode();
        nativeSetenv("HP_VK_DRIVER", drvMode);
        nativeSetenv("HP_CACHE_DIR", getCacheDir().getAbsolutePath());
        if (drvMgr.hasDdTurnip()) {
            nativeSetenv("HP_VK_DD_DIR", drvMgr.getDdDir());
            nativeSetenv("HP_VK_DD_LIB", drvMgr.getDdLib());
            nativeSetenv("HP_VK_DD_NAME", drvMgr.getDdName());
            nativeSetenv("HP_VK_DD_DESC", drvMgr.getDdDescription());
        } else {
            nativeSetenv("HP_VK_DD_DIR", "");
            nativeSetenv("HP_VK_DD_LIB", "");
            nativeSetenv("HP_VK_DD_NAME", "");
            nativeSetenv("HP_VK_DD_DESC", "");
        }
        if ("custom".equals(drvMode) && drvMgr.hasInstalled()) {
            nativeSetenv("HP_VK_DRIVER_DIR", drvMgr.getDir());
            nativeSetenv("HP_VK_DRIVER_LIB", drvMgr.getLib());
            nativeSetenv("HP_VK_DRIVER_NAME", drvMgr.getName());
        } else {
            nativeSetenv("HP_VK_DRIVER_DIR", "");
            nativeSetenv("HP_VK_DRIVER_LIB", "");
            nativeSetenv("HP_VK_DRIVER_NAME", "");
        }

        if (prefs.getBoolean(Launcher.PREF_FULL_RES, false)) return;
        DisplayMetrics dm = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(dm);
        int w = Math.max(dm.widthPixels, dm.heightPixels), h = Math.min(dm.widthPixels, dm.heightPixels);
        if (w <= RENDER_MAX) return;
        int sw = RENDER_MAX, sh = Math.round((float) h * RENDER_MAX / w / 16f) * 16;
        Log.i("CabinFactory", "render surface " + sw + "x" + sh + " (display " + w + "x" + h + ")");
        mSurface.setLayoutParams(new RelativeLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        mSurface.getHolder().setFixedSize(sw, sh);
        nativeSetenv("W64_RENDER_SIZE", sw + "x" + sh);
    }

    @Override protected void onResume() {
        super.onResume();
        if (sensorManager != null && gyroSensor != null && !"off".equals(gyroMode)) {
            lastGyroNs = 0L;
            sensorManager.registerListener(this, gyroSensor, SensorManager.SENSOR_DELAY_GAME);
        }
    }

    @Override protected void onPause() {
        if (sensorManager != null && gyroSensor != null) {
            sensorManager.unregisterListener(this);
        }
        lastGyroNs = 0L;
        hwLeftTriggerHeld = false;
        super.onPause();
    }

    @Override public void onSensorChanged(SensorEvent event) {
        if (event == null || event.sensor == null || event.sensor.getType() != Sensor.TYPE_GYROSCOPE) return;
        if (lastGyroNs == 0L) {
            lastGyroNs = event.timestamp;
            return;
        }
        float dt = (event.timestamp - lastGyroNs) * 1e-9f;
        lastGyroNs = event.timestamp;
        if (dt <= 0f || dt > 0.05f) return;

        if ("aim".equals(gyroMode)) {
            boolean aiming = hwLeftTriggerHeld || (padView != null && padView.isLeftTriggerHeld());
            if (!aiming) return;
        }

        float gx = event.values[0];
        float gy = event.values[1];
        float gz = event.values[2];

        /* Map hardware sensor axes into screen-relative coordinates (sx=right, sy=up, sz=out). */
        int rot = getWindowManager().getDefaultDisplay().getRotation();
        float sx, sy, sz = gz;
        if (rot == Surface.ROTATION_90) {
            sx = -gy; sy = gx;
        } else if (rot == Surface.ROTATION_180) {
            sx = -gx; sy = -gy;
        } else if (rot == Surface.ROTATION_270) {
            sx = gy; sy = -gx;
        } else {
            sx = gx; sy = gy;
        }

        float yawRate = -(sy * 0.75f + sz * 0.65f);
        float pitchRate = -sx;
        if (Math.abs(yawRate) < GYRO_DEADZONE_RAD_S) yawRate = 0f;
        if (Math.abs(pitchRate) < GYRO_DEADZONE_RAD_S) pitchRate = 0f;
        if (yawRate == 0f && pitchRate == 0f) return;

        float scale = gyroSens * 0.16f * dt;
        nativeLook(yawRate * scale, pitchRate * scale);
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int kc = e.getKeyCode();
        if (kc == KeyEvent.KEYCODE_BUTTON_L2) {
            hwLeftTriggerHeld = (e.getAction() == KeyEvent.ACTION_DOWN);
        }
        if (padView != null && e.getDeviceId() > 0) {
            if (kc != KeyEvent.KEYCODE_BACK && kc != KeyEvent.KEYCODE_VOLUME_UP
                    && kc != KeyEvent.KEYCODE_VOLUME_DOWN && kc != KeyEvent.KEYCODE_VOLUME_MUTE) {
                InputDevice dev = e.getDevice();
                if (PadView.isRealGamepadDevice(dev)) padView.onHardwareGamepadInput();
            }
        }
        return super.dispatchKeyEvent(e);
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (e.getDeviceId() > 0 && PadView.isRealGamepadDevice(e.getDevice())) {
            float lt = Math.max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER),
                    e.getAxisValue(MotionEvent.AXIS_BRAKE));
            hwLeftTriggerHeld = lt > 0.2f;
            if (padView != null) {
                float ax = Math.abs(e.getAxisValue(MotionEvent.AXIS_X));
                float ay = Math.abs(e.getAxisValue(MotionEvent.AXIS_Y));
                float rx = Math.abs(e.getAxisValue(MotionEvent.AXIS_Z));
                float ry = Math.abs(e.getAxisValue(MotionEvent.AXIS_RZ));
                if (ax > 0.25f || ay > 0.25f || rx > 0.25f || ry > 0.25f) {
                    padView.onHardwareGamepadInput();
                }
            }
        }
        return super.dispatchGenericMotionEvent(e);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        /* Dedicated :game process terminates cleanly so re-launch never needs Force Stop. */
        android.os.Process.killProcess(android.os.Process.myPid());
    }
}
