package com.mcinject.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.List;

/** 运行方式等设置，以及把“当前选中的资源库条目”生成交给核心脚本的配置文本。 */
final class Prefs {
    private Prefs() {
    }

    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("mc_inject", Context.MODE_PRIVATE);
    }

    /** loop（循环注入）或 direct（直接注入）。 */
    static String style(Context c) {
        return sp(c).getString("style", "loop");
    }

    static void setStyle(Context c, String style) {
        sp(c).edit().putString("style", style).apply();
    }

    private static boolean addAll(StringBuilder sb, Context c, String type, String key) {
        List<Library.Item> list = Library.selectedOf(c, type);
        for (Library.Item it : list) {
            sb.append(key).append('=').append(Library.file(c, it).getAbsolutePath()).append('\n');
        }
        return !list.isEmpty();
    }

    /**
     * styleOverride 非空时覆盖保存的运行方式（loop / direct / now / diag）。
     * 材质包按“低优先级在前”写入，核心脚本按顺序复制，所以优先级高的最后复制、同名文件以它为准。
     */
    static String buildConfig(Context c, String styleOverride) {
        StringBuilder sb = new StringBuilder();
        boolean mcp = addAll(sb, c, "mcp", "MCP");
        boolean tex = addAll(sb, c, "tex", "TEX");
        boolean py = addAll(sb, c, "py", "PY");
        boolean js = addAll(sb, c, "js", "JS");
        sb.append("DO_MCP=").append(mcp ? 1 : 0).append('\n');
        sb.append("DO_TEX=").append(tex ? 1 : 0).append('\n');
        sb.append("DO_PY=").append(py ? 1 : 0).append('\n');
        sb.append("DO_JS=").append(js ? 1 : 0).append('\n');
        sb.append("STYLE=").append(styleOverride != null ? styleOverride : style(c)).append('\n');
        return sb.toString();
    }
}
