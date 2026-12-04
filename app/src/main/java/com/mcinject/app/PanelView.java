package com.mcinject.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * 主面板：左侧导航（材质 / MCP / PY / JS / 设置）+ 右侧内容。
 * 主界面（全屏）和悬浮窗共用同一个面板，差别由 Host 决定。
 *
 * 资源页是网格：材质包显示自带图标；长按进入多选，选中后底部出现“注入 / 删除”操作条。
 */
final class PanelView extends LinearLayout implements Library.Listener, Injector.Listener {

    interface Host {
        boolean isOverlay();

        /** 悬浮窗：收起为悬浮球。 */
        void collapse();

        /** 悬浮窗：关闭悬浮窗。 */
        void closeOverlay();

        /** 主界面：开启悬浮窗。 */
        void openOverlay();
    }

    private static final String[] TAB_TYPE = {"tex", "mcp", "py", "js", null};
    private static final String[] TAB_LABEL = {"材质", "MCP", "PY", "JS", "设置"};
    private static final String[] TAB_TITLE = {"我的资源包", "我的MCP", "我的PY脚本", "我的JS脚本", "设置"};
    private static final int SUB_NONE = 0;
    private static final int SUB_BROWSER = 1;
    private static final int SUB_LOG = 2;

    private static final HashMap<String, Bitmap> ICONS = new HashMap<String, Bitmap>();

    private final Host host;
    private final boolean overlay;

    private TextView avatar;
    private TextView title;
    private TextView chip;
    private TextView importBtn;
    private TextView backBtn;
    private TextView closeBtn;
    private TextView selInfo;
    private TextView bStart;
    private TextView bNow;
    private TextView bDel;
    private TextView bClear;
    private final TextView[] tabViews = new TextView[5];
    private FrameLayout pageHolder;
    private LinearLayout selBar;
    private TextView logText;
    private ScrollView logScroll;

    private int tab = 0;
    private int sub = SUB_NONE;
    private boolean delPending = false;

    // 文件浏览器状态
    private String bType = "mcp";
    private String bDir = null;
    private List<String> bEntries = new ArrayList<String>();
    private final LinkedHashSet<String> bSel = new LinkedHashSet<String>();
    private boolean bLoading = false;
    private boolean bBusy = false;
    private String bError = null;
    private int bSeq = 0;

    PanelView(Context ctx, Host host) {
        super(ctx);
        this.host = host;
        this.overlay = host.isOverlay();
        build();
    }

    // ===================== 对外 =====================
    /** 悬浮窗里用来拖动窗口的把手。 */
    View[] dragHandles() {
        return new View[]{avatar, title};
    }

    /** 返回键：在子页面（浏览器/日志）里先退回上一层。返回 true 表示已处理。 */
    boolean handleBack() {
        if (sub != SUB_NONE) {
            goBack();
            return true;
        }
        return false;
    }

    // ===================== 生命周期 =====================
    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        Library.addListener(this);
        Injector.addListener(this);
        refreshAll();
    }

    @Override
    protected void onDetachedFromWindow() {
        Library.removeListener(this);
        Injector.removeListener(this);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w != oldw && sub == SUB_NONE && tab < 4) {
            // 宽度变了，网格列数要重新算（不要在布局过程里直接改视图，延后一拍）
            post(new Runnable() {
                @Override
                public void run() {
                    if (sub == SUB_NONE && tab < 4) {
                        refreshPage();
                    }
                }
            });
        }
    }

    @Override
    public void onLibraryChanged() {
        refreshAll();
    }

    /** 注入状态/日志变化（比较频繁，只刷新轻量部分）。 */
    @Override
    public void onChanged() {
        refreshHeader();
        refreshSelBar();
        if (sub == SUB_LOG) {
            updateLogText();
        }
    }

    // ===================== 搭建界面 =====================
    private int dp(float v) {
        return Ui.dp(getContext(), v);
    }

    private void build() {
        final Context c = getContext();
        setOrientation(HORIZONTAL);
        setBackground(Ui.rounded(Ui.CARD, dp(22)));

        // ---- 左侧导航 ----
        LinearLayout rail = new LinearLayout(c);
        rail.setOrientation(VERTICAL);
        rail.setGravity(Gravity.CENTER_HORIZONTAL);
        rail.setPadding(dp(8), dp(14), dp(8), dp(14));

        avatar = Ui.text(c, "注", 20, 0xFF5A4300, true);
        avatar.setGravity(Gravity.CENTER);
        avatar.setBackground(Ui.circle(0xFFFFD866));
        rail.addView(avatar, new LinearLayout.LayoutParams(dp(48), dp(48)));

        LinearLayout tabs = new LinearLayout(c);
        tabs.setOrientation(VERTICAL);
        tabs.setPadding(dp(6), dp(8), dp(6), dp(8));
        tabs.setBackground(Ui.rounded(Ui.RAIL, dp(22)));
        for (int i = 0; i < 5; i++) {
            final int idx = i;
            TextView t = Ui.text(c, TAB_LABEL[i], 13, Ui.TEXT, false);
            t.setGravity(Gravity.CENTER);
            t.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectTab(idx);
                }
            });
            tabViews[i] = t;
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(58), dp(42));
            tlp.topMargin = dp(4);
            tabs.addView(t, tlp);
        }
        LinearLayout.LayoutParams tabsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tabsLp.topMargin = dp(16);
        rail.addView(tabs, tabsLp);
        addView(rail, new LinearLayout.LayoutParams(dp(76), ViewGroup.LayoutParams.MATCH_PARENT));

        View divider = new View(c);
        divider.setBackgroundColor(Ui.LINE);
        addView(divider, new LinearLayout.LayoutParams(dp(1), ViewGroup.LayoutParams.MATCH_PARENT));

        // ---- 右侧内容 ----
        LinearLayout content = new LinearLayout(c);
        content.setOrientation(VERTICAL);
        content.setPadding(dp(16), dp(12), dp(14), dp(10));
        addView(content, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        LinearLayout header = new LinearLayout(c);
        header.setOrientation(HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        backBtn = Ui.text(c, "‹", 28, Ui.PRIMARY, true);
        backBtn.setPadding(0, 0, dp(10), dp(2));
        backBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                goBack();
            }
        });
        header.addView(backBtn);

        title = Ui.text(c, "", 20, Ui.PRIMARY, true);
        title.setSingleLine(true);
        title.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        chip = Ui.text(c, "", 11, 0xFFFFFFFF, true);
        chip.setPadding(dp(10), dp(5), dp(10), dp(5));
        chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openLog();
            }
        });
        LinearLayout.LayoutParams chipLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        chipLp.leftMargin = dp(6);
        header.addView(chip, chipLp);

        importBtn = Ui.button(c, "＋ 导入", false);
        importBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
        importBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (tab < 4) {
                    openBrowser(TAB_TYPE[tab]);
                }
            }
        });
        LinearLayout.LayoutParams impLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        impLp.leftMargin = dp(6);
        header.addView(importBtn, impLp);

        closeBtn = Ui.text(c, "✕", 20, 0xFF8A3B55, true);
        closeBtn.setPadding(dp(12), dp(2), dp(4), dp(2));
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                host.collapse();
            }
        });
        header.addView(closeBtn);
        content.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        pageHolder = new FrameLayout(c);
        LinearLayout.LayoutParams pageLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        pageLp.topMargin = dp(8);
        content.addView(pageHolder, pageLp);

        // ---- 多选操作条 ----
        selBar = new LinearLayout(c);
        selBar.setOrientation(VERTICAL);
        selBar.setPadding(dp(10), dp(8), dp(10), dp(8));
        selBar.setBackground(Ui.rounded(Ui.TONAL, dp(16)));
        selBar.setVisibility(GONE);
        selInfo = Ui.text(c, "", 12, Ui.TEXT, true);
        selBar.addView(selInfo);
        LinearLayout actions = new LinearLayout(c);
        actions.setOrientation(HORIZONTAL);
        bStart = Ui.button(c, "扫描注入", true);
        bNow = Ui.button(c, "立即注入", false);
        bDel = Ui.button(c, "删除", false);
        bClear = Ui.button(c, "取消", false);
        bDel.setTextColor(Ui.DANGER);
        View[] bs = {bStart, bNow, bDel, bClear};
        for (View b : bs) {
            b.setPadding(dp(4), dp(8), dp(4), dp(8));
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            alp.leftMargin = dp(3);
            alp.rightMargin = dp(3);
            actions.addView(b, alp);
        }
        LinearLayout.LayoutParams actionsLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actionsLp.topMargin = dp(6);
        selBar.addView(actions, actionsLp);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        barLp.topMargin = dp(8);
        content.addView(selBar, barLp);

        bStart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                InjectService.send(getContext(),
                        Injector.isRunning() ? InjectService.ACTION_STOP : InjectService.ACTION_START);
            }
        });
        bNow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                InjectService.send(getContext(), InjectService.ACTION_NOW);
            }
        });
        bDel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onDeleteClicked();
            }
        });
        bClear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Library.clearSelection();
            }
        });
    }

    // ===================== 刷新 =====================
    private void refreshAll() {
        refreshRail();
        refreshHeader();
        refreshPage();
        refreshSelBar();
    }

    private void refreshRail() {
        for (int i = 0; i < 5; i++) {
            boolean on = (i == tab);
            tabViews[i].setBackground(on ? Ui.rounded(Ui.PILL, dp(18)) : null);
            tabViews[i].setTextColor(on ? 0xFF3B3A8C : Ui.TEXT);
            tabViews[i].setTypeface(on ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
    }

    private void refreshHeader() {
        boolean inSub = sub != SUB_NONE;
        backBtn.setVisibility(inSub ? VISIBLE : GONE);
        if (sub == SUB_BROWSER) {
            title.setText("导入" + Library.typeName(bType));
        } else if (sub == SUB_LOG) {
            title.setText("日志");
        } else {
            title.setText(TAB_TITLE[tab]);
        }
        importBtn.setVisibility(!inSub && tab < 4 ? VISIBLE : GONE);
        closeBtn.setVisibility(overlay ? VISIBLE : GONE);
        chip.setText("● " + Injector.stateShort());
        chip.setBackground(Ui.rounded(Injector.stateColor(), dp(12)));
    }

    private void refreshSelBar() {
        int n = Library.selectedCount();
        boolean show = n > 0 && sub == SUB_NONE;
        selBar.setVisibility(show ? VISIBLE : GONE);
        if (!show) {
            return;
        }
        selInfo.setText("已选 " + n + " 项  " + Library.selectedSummary(getContext()));
        boolean run = Injector.isRunning();
        bStart.setText(run ? "停止" : "扫描注入");
        Ui.enable(bNow, !run);
        bDel.setText(delPending ? "再点确认" : "删除");
        Ui.enable(bDel, !run);
    }

    private void refreshPage() {
        pageHolder.removeAllViews();
        logText = null;
        logScroll = null;
        View v;
        if (sub == SUB_BROWSER) {
            v = buildBrowser();
        } else if (sub == SUB_LOG) {
            v = buildLog();
        } else if (tab == 4) {
            v = buildSettings();
        } else {
            v = buildLibrary(TAB_TYPE[tab]);
        }
        pageHolder.addView(v, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void toast(String msg) {
        Toast.makeText(getContext(), msg, Toast.LENGTH_SHORT).show();
    }

    private void selectTab(int i) {
        tab = i;
        sub = SUB_NONE;
        delPending = false;
        refreshAll();
    }

    private void goBack() {
        sub = SUB_NONE;
        bSeq++;   // 丢弃还没回来的目录列表
        refreshAll();
    }

    // ===================== 资源网格 =====================
    private ScrollView scrollOf(View inner) {
        ScrollView sv = new ScrollView(getContext());
        sv.addView(inner, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    private View buildLibrary(final String type) {
        final Context c = getContext();
        List<Library.Item> items = Library.items(c, type);
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(VERTICAL);

        if (items.isEmpty()) {
            LinearLayout empty = new LinearLayout(c);
            empty.setOrientation(VERTICAL);
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPadding(0, dp(36), 0, 0);
            empty.addView(Ui.text(c, "还没有" + Library.typeName(type), 16, Ui.TEXT, true));
            TextView hint = Ui.text(c, "点右上角“＋ 导入”，从手机里选择要导入的文件", 12, Ui.SUB, false);
            hint.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hlp.topMargin = dp(6);
            empty.addView(hint, hlp);
            TextView go = Ui.button(c, "＋ 导入" + Library.typeName(type), true);
            go.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openBrowser(type);
                }
            });
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            glp.topMargin = dp(14);
            empty.addView(go, glp);
            col.addView(empty, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            return scrollOf(col);
        }

        int total = getWidth() > 0 ? getWidth() : dp(520);
        int contentW = Math.max(dp(160), total - dp(77) - dp(30));
        int cols = Math.max(2, contentW / dp(92));
        int cellW = contentW / cols;
        LinearLayout row = null;
        for (int i = 0; i < items.size(); i++) {
            if (i % cols == 0) {
                row = new LinearLayout(c);
                row.setOrientation(HORIZONTAL);
                col.addView(row, new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            row.addView(buildCell(items.get(i)), new LinearLayout.LayoutParams(
                    cellW, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        if ("tex".equals(type) && items.size() > 1) {
            TextView tip = Ui.text(c, "同名文件以排在前面的材质包为准，可在 设置 里调整优先级", 11, Ui.SUB, false);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = dp(8);
            col.addView(tip, tlp);
        }
        return scrollOf(col);
    }

    private View buildCell(final Library.Item it) {
        final Context c = getContext();
        boolean sel = Library.isSelected(it.id);

        LinearLayout cell = new LinearLayout(c);
        cell.setOrientation(VERTICAL);
        cell.setGravity(Gravity.CENTER_HORIZONTAL);
        cell.setPadding(dp(4), dp(8), dp(4), dp(6));
        cell.setBackground(sel
                ? Ui.stroke(0x1F2F6FDB, Ui.PRIMARY, dp(2), dp(14))
                : Ui.pressable(0x00000000, dp(14)));

        FrameLayout box = new FrameLayout(c);
        box.addView(makeIcon(it), new FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER));
        if (sel) {
            TextView ck = Ui.text(c, "✓", 12, 0xFFFFFFFF, true);
            ck.setGravity(Gravity.CENTER);
            ck.setBackground(Ui.circle(Ui.PRIMARY));
            box.addView(ck, new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.TOP | Gravity.END));
        }
        cell.addView(box, new LinearLayout.LayoutParams(dp(72), dp(64)));

        TextView name = Ui.text(c, it.name, 11.5f, Ui.TEXT, false);
        name.setGravity(Gravity.CENTER);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = dp(5);
        cell.addView(name, nlp);

        cell.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (Library.selectedCount() > 0) {
                    Library.toggle(it.id);
                } else {
                    toast("长按选择，可多选后注入：" + it.name);
                }
            }
        });
        cell.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                if (Library.isSelected(it.id)) {
                    Library.toggle(it.id);
                } else {
                    Library.select(it.id);
                }
                return true;
            }
        });
        return cell;
    }

    /** 材质包用它自带的图标；其余（或没有图标）用类型方块。 */
    private View makeIcon(Library.Item it) {
        Context c = getContext();
        if ("tex".equals(it.type)) {
            Bitmap b = loadIcon(it);
            if (b != null) {
                return Ui.roundedImage(c, b, dp(14));
            }
        }
        return Ui.tile(c, it.type, it.name);
    }

    private Bitmap loadIcon(Library.Item it) {
        File f = Library.iconFile(getContext(), it);
        if (f == null) {
            return null;
        }
        String key = it.id + ":" + f.lastModified();
        Bitmap b = ICONS.get(key);
        if (b == null) {
            b = BitmapFactory.decodeFile(f.getAbsolutePath());
            if (b != null) {
                ICONS.put(key, b);
            }
        }
        return b;
    }

    // ===================== 多选操作：删除 =====================
    private void onDeleteClicked() {
        if (!delPending) {
            delPending = true;
            refreshSelBar();
            postDelayed(new Runnable() {
                @Override
                public void run() {
                    delPending = false;
                    refreshSelBar();
                }
            }, 3000);
            return;
        }
        delPending = false;
        final List<String> ids = Library.selectedIds();
        final Context app = getContext().getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                Library.delete(app, ids);
            }
        }).start();
    }

    // ===================== 设置页 =====================
    private LinearLayout card() {
        LinearLayout l = new LinearLayout(getContext());
        l.setOrientation(VERTICAL);
        l.setPadding(dp(12), dp(10), dp(12), dp(12));
        l.setBackground(Ui.card(getContext()));
        return l;
    }

    private TextView sectionTitle(String s) {
        TextView t = Ui.text(getContext(), s, 13, Ui.SUB, true);
        t.setPadding(dp(4), dp(14), 0, dp(6));
        return t;
    }

    private LinearLayout.LayoutParams fullWidth(int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(topDp);
        return lp;
    }

    private View buildSettings() {
        final Context c = getContext();
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(VERTICAL);

        // ---- 导入 ----
        col.addView(sectionTitle("导入到资源库"), fullWidth(0));
        LinearLayout imp = card();
        String[] types = Library.TYPES;
        String[] labels = {"导入材质包（文件夹）", "导入 MCP（.mcp 文件或文件夹）",
                "导入 PY 脚本", "导入 JS 脚本"};
        for (int i = 0; i < types.length; i++) {
            final String type = types[i];
            TextView b = Ui.button(c, labels[i], false);
            b.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openBrowser(type);
                }
            });
            imp.addView(b, fullWidth(i == 0 ? 0 : 6));
        }
        col.addView(imp, fullWidth(0));

        // ---- 材质包优先级 ----
        col.addView(sectionTitle("材质包优先级（越靠上越优先，同名文件以它为准）"), fullWidth(0));
        LinearLayout pri = card();
        List<Library.Item> tex = Library.items(c, "tex");
        if (tex.isEmpty()) {
            pri.addView(Ui.text(c, "还没有材质包", 12, Ui.SUB, false));
        }
        for (int i = 0; i < tex.size(); i++) {
            final Library.Item it = tex.get(i);
            LinearLayout row = new LinearLayout(c);
            row.setOrientation(HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.addView(Ui.text(c, String.valueOf(i + 1), 12, Ui.SUB, true),
                    new LinearLayout.LayoutParams(dp(18), ViewGroup.LayoutParams.WRAP_CONTENT));
            Bitmap b = loadIcon(it);
            View icon = b != null ? Ui.roundedImage(c, b, dp(8)) : Ui.tile(c, "tex", it.name);
            row.addView(icon, new LinearLayout.LayoutParams(dp(36), dp(36)));
            TextView nm = Ui.text(c, it.name, 13, Ui.TEXT, false);
            nm.setSingleLine(true);
            nm.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            nlp.leftMargin = dp(10);
            row.addView(nm, nlp);
            TextView up = Ui.button(c, "↑", false);
            TextView down = Ui.button(c, "↓", false);
            up.setPadding(dp(12), dp(6), dp(12), dp(6));
            down.setPadding(dp(12), dp(6), dp(12), dp(6));
            Ui.enable(up, i > 0);
            Ui.enable(down, i < tex.size() - 1);
            up.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Library.move(getContext(), it.id, -1);
                }
            });
            down.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Library.move(getContext(), it.id, 1);
                }
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.leftMargin = dp(6);
            row.addView(up, blp);
            row.addView(down, blp);
            pri.addView(row, fullWidth(i == 0 ? 0 : 8));
        }
        col.addView(pri, fullWidth(0));

        // ---- 运行方式 ----
        col.addView(sectionTitle("运行方式"), fullWidth(0));
        LinearLayout run = card();
        final boolean direct = "direct".equals(Prefs.style(c));
        LinearLayout chips = new LinearLayout(c);
        chips.setOrientation(HORIZONTAL);
        chips.addView(styleChip("循环注入", !direct, "loop"),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams c2 = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        c2.leftMargin = dp(8);
        chips.addView(styleChip("直接注入", direct, "direct"), c2);
        run.addView(chips);
        run.addView(Ui.text(c, direct
                ? "直接注入：先清旧缓存并自动启动游戏，再等新目录出现后注入"
                : "循环注入：先点“扫描注入”，再进游戏触发下载，出现新目录自动注入",
                11, Ui.SUB, false), fullWidth(8));
        col.addView(run, fullWidth(0));

        // ---- 悬浮窗 ----
        col.addView(sectionTitle("悬浮窗"), fullWidth(0));
        LinearLayout ov = card();
        if (overlay) {
            TextView fold = Ui.button(c, "收起为悬浮球", false);
            fold.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    host.collapse();
                }
            });
            ov.addView(fold, fullWidth(0));
            TextView close = Ui.button(c, "关闭悬浮窗", false);
            close.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    host.closeOverlay();
                }
            });
            ov.addView(close, fullWidth(6));
        } else {
            TextView open = Ui.button(c, "开启悬浮窗", true);
            open.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    host.openOverlay();
                }
            });
            ov.addView(open, fullWidth(0));
            TextView close = Ui.button(c, "关闭悬浮窗", false);
            close.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    InjectService.send(getContext(), InjectService.ACTION_HIDE);
                }
            });
            ov.addView(close, fullWidth(6));
        }
        col.addView(ov, fullWidth(0));

        // ---- 排查 ----
        col.addView(sectionTitle("排查问题"), fullWidth(0));
        LinearLayout dg = card();
        TextView check = Ui.button(c, "检测缓存目录", false);
        check.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (Injector.diagnose(getContext())) {
                    openLog();
                } else {
                    toast("正在运行中，请先停止");
                }
            }
        });
        dg.addView(check, fullWidth(0));
        TextView log = Ui.button(c, "查看日志", false);
        log.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openLog();
            }
        });
        dg.addView(log, fullWidth(6));
        dg.addView(Ui.text(c, "一直“扫描中”没反应时，先点“检测缓存目录”，看是否有root、目录路径对不对。",
                11, Ui.SUB, false), fullWidth(8));
        col.addView(dg, fullWidth(0));

        View pad = new View(c);
        col.addView(pad, new LinearLayout.LayoutParams(1, dp(12)));
        return scrollOf(col);
    }

    private TextView styleChip(String label, boolean on, final String style) {
        Context c = getContext();
        TextView t = Ui.text(c, label, 13, on ? 0xFFFFFFFF : Ui.PRIMARY, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(8), dp(10), dp(8), dp(10));
        t.setBackground(Ui.pressable(on ? Ui.PRIMARY : Ui.TONAL, dp(20)));
        t.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Prefs.setStyle(getContext(), style);
                refreshPage();
            }
        });
        return t;
    }

    // ===================== 日志页 =====================
    private void openLog() {
        sub = SUB_LOG;
        refreshAll();
    }

    private View buildLog() {
        Context c = getContext();
        logText = new TextView(c);
        logText.setTypeface(Typeface.MONOSPACE);
        logText.setTextSize(11.5f);
        logText.setTextColor(0xFFE0E0E0);
        logText.setTextIsSelectable(true);
        logText.setPadding(dp(10), dp(10), dp(10), dp(10));
        logText.setBackground(Ui.rounded(0xFF101418, dp(14)));
        logScroll = scrollOf(logText);
        updateLogText();
        return logScroll;
    }

    private void updateLogText() {
        if (logText == null) {
            return;
        }
        logText.setText(Injector.render(Injector.lastLines(400)));
        if (logScroll != null) {
            logScroll.post(new Runnable() {
                @Override
                public void run() {
                    if (logScroll != null) {
                        logScroll.fullScroll(View.FOCUS_DOWN);
                    }
                }
            });
        }
    }

    // ===================== 文件浏览器（用 root 列目录，不需要存储权限） =====================
    private void openBrowser(String type) {
        bType = type;
        bSel.clear();
        bEntries = new ArrayList<String>();
        bError = null;
        bBusy = false;
        sub = SUB_BROWSER;
        for (int i = 0; i < TAB_TYPE.length; i++) {
            if (type.equals(TAB_TYPE[i])) {
                tab = i;
            }
        }
        if (bDir == null) {
            bDir = "/storage/emulated/0";
        }
        refreshAll();
        browseTo(bDir);
    }

    private void browseTo(final String dir) {
        bDir = dir;
        bLoading = true;
        bError = null;
        final int seq = ++bSeq;
        refreshPage();
        final String type = bType;
        new Thread(new Runnable() {
            @Override
            public void run() {
                RootShell.Result r = RootShell.run("ls -1Ap " + RootShell.q(dir) + " 2>/dev/null");
                final List<String> out = parseListing(type, r.text());
                final String err = r.code == -1 ? "无法获取Root权限（没有找到 su）" : null;
                post(new Runnable() {
                    @Override
                    public void run() {
                        if (seq != bSeq || sub != SUB_BROWSER) {
                            return;   // 已经离开或又点了别的目录
                        }
                        bEntries = out;
                        bError = err;
                        bLoading = false;
                        refreshPage();
                    }
                });
            }
        }).start();
    }

    /** 目录排前面；材质包只看文件夹；其它只看对应扩展名的文件；隐藏以 . 开头的。 */
    private static List<String> parseListing(String type, String text) {
        List<String> dirs = new ArrayList<String>();
        List<String> files = new ArrayList<String>();
        for (String line : text.split("\n")) {
            String n = line.trim();
            if (n.length() == 0 || n.startsWith(".")) {
                continue;
            }
            if (n.endsWith("/")) {
                dirs.add(n);
            } else if (!"tex".equals(type) && n.toLowerCase().endsWith("." + type)) {
                files.add(n);
            }
        }
        Comparator<String> byName = new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return a.toLowerCase().compareTo(b.toLowerCase());
            }
        };
        Collections.sort(dirs, byName);
        Collections.sort(files, byName);
        List<String> all = new ArrayList<String>(dirs);
        all.addAll(files);
        return all;
    }

    private static String join(String dir, String entry) {
        String e = entry.endsWith("/") ? entry.substring(0, entry.length() - 1) : entry;
        return dir.endsWith("/") ? dir + e : dir + "/" + e;
    }

    private static String parentOf(String dir) {
        String d = Library.stripSlash(dir);
        int i = d.lastIndexOf('/');
        return i <= 0 ? "/" : d.substring(0, i);
    }

    private View buildBrowser() {
        final Context c = getContext();
        LinearLayout col = new LinearLayout(c);
        col.setOrientation(VERTICAL);

        // 路径栏
        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        TextView up = Ui.button(c, "↑ 上级", false);
        up.setPadding(dp(12), dp(6), dp(12), dp(6));
        up.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                browseTo(parentOf(bDir));
            }
        });
        bar.addView(up);
        TextView path = Ui.text(c, bDir, 11, Ui.SUB, false);
        path.setSingleLine(true);
        path.setEllipsize(TextUtils.TruncateAt.START);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        plp.leftMargin = dp(8);
        bar.addView(path, plp);
        col.addView(bar, fullWidth(0));

        TextView tip = Ui.text(c, "tex".equals(bType)
                ? "点文件夹进入；勾选右侧方框选择材质包文件夹（含 manifest.json）"
                : "点文件夹进入；勾选要导入的 ." + bType + " 文件或文件夹", 11, Ui.SUB, false);
        col.addView(tip, fullWidth(6));

        // 列表
        LinearLayout list = new LinearLayout(c);
        list.setOrientation(VERTICAL);
        if (bLoading) {
            list.addView(Ui.text(c, "加载中……", 13, Ui.SUB, false), fullWidth(16));
        } else if (bError != null) {
            list.addView(Ui.text(c, bError, 13, Ui.DANGER, true), fullWidth(16));
        } else if (bEntries.isEmpty()) {
            list.addView(Ui.text(c, "这里没有可选的内容", 13, Ui.SUB, false), fullWidth(16));
        }
        for (String e : bEntries) {
            list.addView(browserRow(e), fullWidth(2));
        }
        LinearLayout.LayoutParams listLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        listLp.topMargin = dp(4);
        col.addView(scrollOf(list), listLp);

        // 底部按钮
        LinearLayout foot = new LinearLayout(c);
        foot.setOrientation(HORIZONTAL);
        TextView cancel = Ui.button(c, "取消", false);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                goBack();
            }
        });
        TextView go = Ui.button(c, bBusy ? "正在导入……" : "导入所选 (" + bSel.size() + ")", true);
        Ui.enable(go, !bSel.isEmpty() && !bBusy);
        go.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doImport();
            }
        });
        foot.addView(cancel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f);
        glp.leftMargin = dp(8);
        foot.addView(go, glp);
        col.addView(foot, fullWidth(8));
        return col;
    }

    private View browserRow(final String entry) {
        final Context c = getContext();
        final boolean isDir = entry.endsWith("/");
        final String full = join(bDir, entry);

        LinearLayout row = new LinearLayout(c);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(2), dp(2), dp(2));
        row.setBackground(Ui.pressable(bSel.contains(full) ? Ui.TONAL : 0x00000000, dp(10)));

        row.addView(Ui.text(c, isDir ? "📁" : "📄", 20, Ui.TEXT, false),
                new LinearLayout.LayoutParams(dp(30), ViewGroup.LayoutParams.WRAP_CONTENT));
        TextView nm = Ui.text(c, isDir ? entry.substring(0, entry.length() - 1) : entry, 13, Ui.TEXT, false);
        nm.setSingleLine(true);
        nm.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        nlp.leftMargin = dp(6);
        row.addView(nm, nlp);

        TextView check = Ui.text(c, bSel.contains(full) ? "☑" : "☐", 24,
                bSel.contains(full) ? Ui.PRIMARY : Ui.SUB, false);
        check.setPadding(dp(14), dp(8), dp(12), dp(8));
        check.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleBrowserSel(full);
            }
        });
        row.addView(check);

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (isDir) {
                    browseTo(full);
                } else {
                    toggleBrowserSel(full);
                }
            }
        });
        return row;
    }

    private void toggleBrowserSel(String full) {
        if (!bSel.remove(full)) {
            bSel.add(full);
        }
        refreshPage();
    }

    private void doImport() {
        if (bSel.isEmpty() || bBusy) {
            return;
        }
        bBusy = true;
        refreshPage();
        final List<String> paths = new ArrayList<String>(bSel);
        final String type = bType;
        final Context app = getContext().getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final Library.ImportResult r = Library.importPaths(app, type, paths);
                post(new Runnable() {
                    @Override
                    public void run() {
                        bBusy = false;
                        bSel.clear();
                        sub = SUB_NONE;
                        StringBuilder msg = new StringBuilder("已导入 " + r.ok + " 项");
                        if (!r.errors.isEmpty()) {
                            msg.append("；失败 ").append(r.errors.size()).append(" 项：");
                            msg.append(r.errors.get(0));
                            if (r.errors.size() > 1) {
                                msg.append(" 等");
                            }
                        }
                        Toast.makeText(app, msg.toString(), Toast.LENGTH_LONG).show();
                        refreshAll();
                    }
                });
            }
        }).start();
    }
}
