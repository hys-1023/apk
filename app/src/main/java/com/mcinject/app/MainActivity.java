package com.mcinject.app;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.Toast;

/** 主界面：全屏显示同一个面板（PanelView）。悬浮窗权限、通知权限在这里申请。 */
public class MainActivity extends Activity implements PanelView.Host {

    private PanelView panel;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);

        panel = new PanelView(this, this);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Ui.BG);
        int pad = Ui.dp(this, 10);
        root.setPadding(pad, pad, pad, pad);
        root.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
    }

    @Override
    public void onBackPressed() {
        if (!panel.handleBack()) {
            super.onBackPressed();
        }
    }

    // ===================== PanelView.Host =====================
    @Override
    public boolean isOverlay() {
        return false;
    }

    @Override
    public void collapse() {
        // 主界面没有“收起”
    }

    @Override
    public void closeOverlay() {
        InjectService.send(this, InjectService.ACTION_HIDE);
    }

    /** 开启悬浮窗：没有“显示在其他应用上层”权限时先跳转到系统设置。 */
    @Override
    public void openOverlay() {
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请允许“显示在其他应用上层”，授权后返回再点一次", Toast.LENGTH_LONG).show();
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
            return;
        }
        InjectService.send(this, InjectService.ACTION_SHOW);
        Toast.makeText(this, "悬浮窗已开启，切到游戏即可看到“注”字悬浮球", Toast.LENGTH_LONG).show();
    }
}
