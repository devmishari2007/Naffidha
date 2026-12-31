package com.defha.naffidha;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.widget.Toast;

/**
 * Transparent trampoline that shows Android's own screen-capture
 * consent dialog. The system asks every session; there is no silent
 * or remembered capture. On grant, the foreground capture service
 * starts disarmed and Executor/Demo decides when playing begins.
 */
public class CapturePermissionActivity extends Activity {
    private static final int REQUEST_CAPTURE = 4712;
    private String mode = PianoCaptureService.MODE_GAME;
    private boolean asked;

    public static void request(Context ctx, String mode) {
        Intent intent = new Intent(ctx, CapturePermissionActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        intent.putExtra(PianoCaptureService.EXTRA_MODE, mode);
        ctx.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Executor.init(this);
        String extra = getIntent().getStringExtra(PianoCaptureService.EXTRA_MODE);
        if (extra != null) mode = extra;
        if (!asked) {
            asked = true;
            MediaProjectionManager manager = (MediaProjectionManager)
                    getSystemService(Context.MEDIA_PROJECTION_SERVICE);
            try {
                startActivityForResult(
                        manager.createScreenCaptureIntent(), REQUEST_CAPTURE);
            } catch (Exception e) {
                Toast.makeText(this,
                        "تعذّر طلب إذن التقاط الشاشة على هذا الهاتف.",
                        Toast.LENGTH_LONG).show();
                Executor.onCaptureDenied(mode);
                finish();
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_CAPTURE) {
            finish();
            return;
        }
        if (resultCode != RESULT_OK || data == null) {
            Toast.makeText(this,
                    "ألغيت إذن التقاط الشاشة، فما بدأت اللعب. "
                            + "الإطارات لا تُحفظ ولا تُرسل أبدًا.",
                    Toast.LENGTH_LONG).show();
            Executor.onCaptureDenied(mode);
            finish();
            return;
        }
        Intent service = new Intent(this, PianoCaptureService.class);
        service.setAction(PianoCaptureService.ACTION_START);
        service.putExtra(PianoCaptureService.EXTRA_RESULT_CODE, resultCode);
        service.putExtra(PianoCaptureService.EXTRA_RESULT_DATA, data);
        service.putExtra(PianoCaptureService.EXTRA_MODE, mode);
        try {
            startForegroundService(service);
        } catch (Exception e) {
            Toast.makeText(this, "تعذّر بدء جلسة اللعب.", Toast.LENGTH_LONG).show();
            Executor.onCaptureDenied(mode);
        }
        finish();
    }
}
