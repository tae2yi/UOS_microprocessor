package sm9.gpubench;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.PixelFormat;
import android.os.Bundle;
import android.util.Log;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.WindowManager;

/**
 * GPU/Dalvik 성능 측정 앱. 실행하면 측정을 차례로 돌리고 결과를 logcat(GPUBENCH)과
 * /data/data/sm9.gpubench/files/gpubench.txt 에 쓴 뒤 스스로 종료한다.
 *
 * adb shell am start -n sm9.gpubench/.MainActivity [-e tests java,fill,alu,tris,draw,tex,scene] [--ei msaa 4] [--ei vsync 1] [-e orient land]
 * 기본은 수직 동기화를 끄고(처리량 측정) 잰다. --ei vsync 1 이면 끄지 않음(실제 60Hz 장면 측정용).
 */
public class MainActivity extends Activity implements SurfaceHolder.Callback {
    static final String TAG = "GPUBENCH";
    volatile boolean stop;
    private Thread worker;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        boolean land = "land".equals(getIntent().getStringExtra("orient"));
        setRequestedOrientation(land ? ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        SurfaceView sv = new SurfaceView(this);
        sv.getHolder().setFormat(PixelFormat.RGBX_8888);
        sv.getHolder().addCallback(this);
        setContentView(sv);
    }

    @Override public void surfaceCreated(SurfaceHolder h) {}

    @Override public void surfaceChanged(final SurfaceHolder h, int fmt, int w, int hh) {
        if (worker != null) return;
        final Intent it = getIntent();
        worker = new Thread(new Runnable() {
            public void run() {
                Bench bn = new Bench(MainActivity.this, h.getSurface(), it.getIntExtra("msaa", 0), it.getIntExtra("vsync", 0) == 1,
                        it.getStringExtra("tests"), it.getStringExtra("orient"));
                try {
                    bn.runAll();
                } catch (Throwable t) {
                    Log.e(TAG, "error", t);
                    bn.log("ERROR %s", t.toString());
                }
                bn.finish();
                runOnUiThread(new Runnable() { public void run() { finish(); } });
            }
        }, "bench");
        worker.start();
    }

    @Override public void surfaceDestroyed(SurfaceHolder h) {
        stop = true;
        if (worker != null) {
            try { worker.join(3000); } catch (InterruptedException e) { /* 무시 */ }
        }
    }
}
