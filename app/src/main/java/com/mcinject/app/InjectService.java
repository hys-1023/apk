package com.mcinject.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.IBinder;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 前台服务：
 * 1) 注入运行期间保活（切到游戏后 App 不会被系统杀掉）；
 * 2) 管理悬浮窗：平时是一个可拖动的“注”字悬浮球，轻点展开成完整面板（同主界面一样的 PanelView）。
 */
public class InjectService extends Service implements Injector.Listener {

    static final String ACTION_START = "com.mcinject.app.START";
    static final String ACTION_NOW = "com.mcinject.app.NOW";
    static final String ACTION_STOP = "com.mcinject.app.STOP";
    static final String ACTION_SHOW = "com.mcinject.app.SHOW";
    static final String ACTION_HIDE = "com.mcinject.app.HIDE";

    private static final String CHANNEL_ID = "mc_inject";
    private static final int NOTIF_ID = 1001;

    private static volatile boolean overlayOn = false;

    private WindowManager wm;
    private WindowManager.LayoutParams lp;
    private FrameLayout root;
    private TextView bubble;
    private PanelView panel;
    private boolean expanded = false;
    private int bubbleX;
    private int bubbleY;
    private String lastLabel = "";

    /** 悬浮窗当前是否开启。 */
    static boolean isOverlayOn() {
        return overlayOn;
    }

    /** 向服务发指令（Android 8+ 必须用 startForegroundService）。 */
    static void send(Context ctx, String action) {
        Intent i = new Intent(ctx, InjectService.class);
        i.setAction(action);
        if (Build.VERSION.SDK_INT >= 26) {
            ctx.startForegroundService(i);
        } else {
            ctx.startService(i);
        }
    }

    // ===================== 悬浮窗里的面板需要的宿主接口 =====================
    private final PanelView.Host panelHost = new PanelView.Host() {
        @Override
        public boolean isOverlay() {
            return true;
        }

        @Override
        public void collapse() {
            setExpanded(false);
        }

        @Override
        public void closeOverlay() {
            hideOverlay();
            maybeStop();
        }

        @Override
        public void openOverlay() {
            // 已经在悬浮窗里了
        }
    };

    // ===================== 生命周期 =====================
    @Override
    public void onCreate() {
        super.onCreate();
        wm = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(
                    CHANNEL_ID, "注入服务", NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) {
                nm.createNotificationChannel(ch);
            }
        }
        Injector.addListener(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // 被 startForegroundService 拉起后必须尽快 startForeground
        startForeground(NOTIF_ID, buildNotification());
        String action = intent != null ? intent.getAction() : null;
        if (ACTION_SHOW.equals(action)) {
            showOverlay();
        } else if (ACTION_HIDE.equals(action)) {
            hideOverlay();
        } else if (ACTION_START.equals(action)) {
            Injector.start(this, null);
        } else if (ACTION_NOW.equals(action)) {
            Injector.start(this, "now");
        } else if (ACTION_STOP.equals(action)) {
            Injector.stop(this);
        }
        updateBubble();
        maybeStop();
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        Injector.removeListener(this);
        hideOverlay();
        super.onDestroy();
    }

    /** 注入状态/日志变化时回调（主线程）。 */
    @Override
    public void onChanged() {
        updateBubble();
        String label = Injector.stateLabel();
        if (!label.equals(lastLabel)) {
            lastLabel = label;
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIF_ID, buildNotification());
            }
        }
        maybeStop();
    }

    /** 既没有悬浮窗、也没有在注入时，服务自己退出。 */
    private void maybeStop() {
        if (!overlayOn && !Injector.isRunning()) {
            stopForeground(true);
            stopSelf();
        }
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(
                this, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        b.setSmallIcon(android.R.drawable.ic_menu_manage)
                .setContentTitle("MC注入工具")
                .setContentText(Injector.stateLabel())
                .setContentIntent(pi)
                .setOngoing(true);
        return b.build();
    }

    // ===================== 悬浮窗 =====================
    private int dp(int v) {
        return Ui.dp(this, v);
    }

    /** 拖动窗口；toggleOnTap=true 时（悬浮球）轻点展开面板。 */
    private final class DragListener implements View.OnTouchListener {
        private final boolean toggleOnTap;
        private int startX;
        private int startY;
        private float touchX;
        private float touchY;
        private boolean moved;
        private final int slop = ViewConfiguration.get(InjectService.this).getScaledTouchSlop();

        DragListener(boolean toggleOnTap) {
            this.toggleOnTap = toggleOnTap;
        }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    startX = lp.x;
                    startY = lp.y;
                    touchX = e.getRawX();
                    touchY = e.getRawY();
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - touchX;
                    float dy = e.getRawY() - touchY;
                    if (Math.abs(dx) > slop || Math.abs(dy) > slop) {
                        moved = true;
                    }
                    if (moved) {
                        DisplayMetrics dm = getResources().getDisplayMetrics();
                        lp.x = Math.max(0, Math.min(startX + (int) dx, dm.widthPixels - dp(48)));
                        lp.y = Math.max(0, Math.min(startY + (int) dy, dm.heightPixels - dp(48)));
                        wm.updateViewLayout(root, lp);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moved && toggleOnTap) {
                        setExpanded(true);
                    }
                    return true;
                default:
                    return false;
            }
        }
    }

    private void showOverlay() {
        if (root != null) {
            return;
        }
        if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "请先授予“显示在其他应用上层”权限", Toast.LENGTH_LONG).show();
            return;
        }
        root = new FrameLayout(this);

        bubble = new TextView(this);
        bubble.setText("注");
        bubble.setTextColor(0xFFFFFFFF);
        bubble.setTextSize(17);
        bubble.setGravity(Gravity.CENTER);
        bubble.setAlpha(0.92f);
        bubble.setOnTouchListener(new DragListener(true));
        root.addView(bubble, new FrameLayout.LayoutParams(dp(46), dp(46)));

        panel = new PanelView(this, panelHost);
        panel.setVisibility(View.GONE);
        DragListener handleDrag = new DragListener(false);
        for (View h : panel.dragHandles()) {
            h.setOnTouchListener(handleDrag);
        }
        root.addView(panel, new FrameLayout.LayoutParams(dp(300), dp(300)));

        int type = Build.VERSION.SDK_INT >= 26
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                : WindowManager.LayoutParams.TYPE_PHONE;
        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.x = dp(8);
        lp.y = dp(140);
        try {
            wm.addView(root, lp);
            overlayOn = true;
            expanded = false;
            updateBubble();
        } catch (RuntimeException e) {
            root = null;
            panel = null;
            bubble = null;
            Toast.makeText(this, "悬浮窗创建失败：" + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void hideOverlay() {
        if (root != null) {
            try {
                wm.removeView(root);
            } catch (RuntimeException ignored) {
                // 视图已经不在窗口上
            }
            root = null;
            panel = null;
            bubble = null;
        }
        overlayOn = false;
        expanded = false;
    }

    /** 展开成面板 / 收起成悬浮球。 */
    private void setExpanded(boolean on) {
        if (root == null) {
            return;
        }
        DisplayMetrics dm = getResources().getDisplayMetrics();
        if (on) {
            bubbleX = lp.x;
            bubbleY = lp.y;
            int pw = Math.min(dm.widthPixels - dp(24), dp(720));
            int ph = Math.min(dm.heightPixels - dp(24), dp(460));
            panel.setLayoutParams(new FrameLayout.LayoutParams(pw, ph));
            bubble.setVisibility(View.GONE);
            panel.setVisibility(View.VISIBLE);
            lp.x = Math.max(0, (dm.widthPixels - pw) / 2);
            lp.y = Math.max(0, (dm.heightPixels - ph) / 3);
        } else {
            panel.setVisibility(View.GONE);
            bubble.setVisibility(View.VISIBLE);
            lp.x = bubbleX;
            lp.y = bubbleY;
        }
        expanded = on;
        wm.updateViewLayout(root, lp);
    }

    /** 悬浮球颜色跟随注入状态。 */
    private void updateBubble() {
        if (bubble == null) {
            return;
        }
        bubble.setBackground(Ui.circle(Injector.stateColor()));
    }
}
