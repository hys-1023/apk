package com.mcinject.app;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 资源库：提前导入的 材质包 / MCP / py / js。
 * 文件复制进应用私有目录 lib/<类型>/<id>/ 下，索引存 lib/index.tsv；
 * 同时保存“当前选中”的条目（长按多选），供注入使用。
 */
final class Library {
    static final class Item {
        final String type;
        final String id;
        final String rel;   // 相对 lib 根目录的路径（文件或文件夹）
        final String icon;  // 相对 lib 根目录的图标路径，没有则为空
        String name;
        int prio;           // 材质包优先级：数字越小优先级越高

        Item(String type, String id, String name, String rel, String icon, int prio) {
            this.type = type;
            this.id = id;
            this.name = name;
            this.rel = rel;
            this.icon = icon;
            this.prio = prio;
        }
    }

    interface Listener {
        void onLibraryChanged();
    }

    static final class ImportResult {
        int ok = 0;
        final List<String> errors = new ArrayList<String>();
    }

    static final String[] TYPES = {"tex", "mcp", "py", "js"};

    private static final Object LOCK = new Object();
    private static final List<Item> ITEMS = new ArrayList<Item>();
    private static final LinkedHashSet<String> SELECTED = new LinkedHashSet<String>();
    private static final CopyOnWriteArrayList<Listener> LISTENERS = new CopyOnWriteArrayList<Listener>();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static boolean loaded = false;

    private Library() {
    }

    // ===================== 基本信息 =====================
    static String typeName(String type) {
        if ("tex".equals(type)) {
            return "材质包";
        } else if ("mcp".equals(type)) {
            return "MCP";
        } else if ("py".equals(type)) {
            return "PY脚本";
        }
        return "JS脚本";
    }

    static File root(Context c) {
        return new File(c.getFilesDir(), "lib");
    }

    static File file(Context c, Item it) {
        return new File(root(c), it.rel);
    }

    /** 图标文件，没有则返回 null。 */
    static File iconFile(Context c, Item it) {
        if (it.icon.length() == 0) {
            return null;
        }
        File f = new File(root(c), it.icon);
        return f.exists() ? f : null;
    }

    // ===================== 监听 =====================
    static void addListener(Listener l) {
        if (!LISTENERS.contains(l)) {
            LISTENERS.add(l);
        }
    }

    static void removeListener(Listener l) {
        LISTENERS.remove(l);
    }

    private static void notifyChanged() {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                for (Listener l : LISTENERS) {
                    l.onLibraryChanged();
                }
            }
        });
    }

    // ===================== 读写索引 =====================
    static void ensureLoaded(Context c) {
        synchronized (LOCK) {
            if (loaded) {
                return;
            }
            loaded = true;
            File idx = new File(root(c), "index.tsv");
            if (!idx.exists()) {
                return;
            }
            try {
                BufferedReader br = new BufferedReader(
                        new InputStreamReader(new FileInputStream(idx), StandardCharsets.UTF_8));
                try {
                    String line;
                    while ((line = br.readLine()) != null) {
                        String[] f = line.split("\t", -1);
                        if (f.length < 6) {
                            continue;
                        }
                        int prio = 0;
                        try {
                            prio = Integer.parseInt(f[5].trim());
                        } catch (NumberFormatException ignored) {
                            // 保持 0
                        }
                        ITEMS.add(new Item(f[0], f[1], f[2], f[3], f[4], prio));
                    }
                } finally {
                    br.close();
                }
            } catch (IOException ignored) {
                // 索引读不出来就当空库
            }
        }
    }

    private static void save(Context c) {
        File root = root(c);
        root.mkdirs();
        StringBuilder sb = new StringBuilder();
        synchronized (LOCK) {
            for (Item it : ITEMS) {
                sb.append(it.type).append('\t').append(it.id).append('\t')
                        .append(clean(it.name)).append('\t').append(it.rel).append('\t')
                        .append(it.icon).append('\t').append(it.prio).append('\n');
            }
        }
        try {
            Writer w = new OutputStreamWriter(new FileOutputStream(new File(root, "index.tsv")),
                    StandardCharsets.UTF_8);
            try {
                w.write(sb.toString());
            } finally {
                w.close();
            }
        } catch (IOException ignored) {
            // 写失败：下次启动会丢失新导入的索引，但本次运行不受影响
        }
    }

    private static String clean(String s) {
        return s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ');
    }

    // ===================== 查询 =====================
    /** 某类条目；材质包按优先级从高到低排序。 */
    static List<Item> items(Context c, String type) {
        ensureLoaded(c);
        List<Item> out = new ArrayList<Item>();
        synchronized (LOCK) {
            for (Item it : ITEMS) {
                if (it.type.equals(type)) {
                    out.add(it);
                }
            }
        }
        if ("tex".equals(type)) {
            Collections.sort(out, new Comparator<Item>() {
                @Override
                public int compare(Item a, Item b) {
                    return a.prio - b.prio;
                }
            });
        }
        return out;
    }

    // ===================== 选择 =====================
    static boolean isSelected(String id) {
        synchronized (LOCK) {
            return SELECTED.contains(id);
        }
    }

    static void toggle(String id) {
        synchronized (LOCK) {
            if (!SELECTED.remove(id)) {
                SELECTED.add(id);
            }
        }
        notifyChanged();
    }

    static void select(String id) {
        synchronized (LOCK) {
            SELECTED.add(id);
        }
        notifyChanged();
    }

    static void clearSelection() {
        synchronized (LOCK) {
            SELECTED.clear();
        }
        notifyChanged();
    }

    static int selectedCount() {
        synchronized (LOCK) {
            return SELECTED.size();
        }
    }

    static List<String> selectedIds() {
        synchronized (LOCK) {
            return new ArrayList<String>(SELECTED);
        }
    }

    /** 选中的某类条目。材质包按“低优先级在前”排序：靠后复制的会覆盖前面的同名文件。 */
    static List<Item> selectedOf(Context c, String type) {
        ensureLoaded(c);
        List<Item> out = new ArrayList<Item>();
        synchronized (LOCK) {
            for (String id : SELECTED) {
                for (Item it : ITEMS) {
                    if (it.id.equals(id) && it.type.equals(type)) {
                        out.add(it);
                    }
                }
            }
        }
        if ("tex".equals(type)) {
            Collections.sort(out, new Comparator<Item>() {
                @Override
                public int compare(Item a, Item b) {
                    return b.prio - a.prio;
                }
            });
        }
        return out;
    }

    /** 例如 “材质包2 MCP1 PY脚本1”。 */
    static String selectedSummary(Context c) {
        StringBuilder sb = new StringBuilder();
        for (String t : TYPES) {
            int n = selectedOf(c, t).size();
            if (n > 0) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(typeName(t)).append(n);
            }
        }
        return sb.toString();
    }

    // ===================== 导入 =====================
    /** 阻塞方法，请在后台线程调用。paths 是用户在文件浏览器里选的路径。 */
    static ImportResult importPaths(Context ctx, String type, List<String> paths) {
        Context app = ctx.getApplicationContext();
        ensureLoaded(app);
        ImportResult res = new ImportResult();
        File root = root(app);
        new File(root, "icons").mkdirs();
        int uid = android.os.Process.myUid();
        for (String raw : paths) {
            String src = stripSlash(raw);
            String base = baseName(src);
            String kind = RootShell.run("if [ -d " + RootShell.q(src) + " ]; then echo D; elif [ -f "
                    + RootShell.q(src) + " ]; then echo F; else echo N; fi").text().trim();
            String err = validate(type, src, kind);
            if (err != null) {
                res.errors.add(base + "：" + err);
                continue;
            }
            String id = UUID.randomUUID().toString().substring(0, 8);
            String dest = new File(new File(root, type), id).getAbsolutePath();
            String cmd = "mkdir -p " + RootShell.q(dest) + " && cp -r " + RootShell.q(src) + " "
                    + RootShell.q(dest) + "/ ; chown -R " + uid + ":" + uid + " " + RootShell.q(dest)
                    + " 2>/dev/null; chmod -R u+rwX " + RootShell.q(dest) + " 2>/dev/null; [ -e "
                    + RootShell.q(dest + "/" + base) + " ] && echo OK";
            if (!RootShell.run(cmd).text().contains("OK")) {
                res.errors.add(base + "：复制失败（没有Root权限或空间不足）");
                RootShell.run("rm -rf " + RootShell.q(dest));
                continue;
            }
            String itemPath = dest + "/" + base;
            String name = displayName(type, itemPath, base, kind);
            String icon = "tex".equals(type) ? saveIcon(root, id, itemPath) : "";
            int prio = 0;
            synchronized (LOCK) {
                for (Item it : ITEMS) {
                    if (it.type.equals(type) && it.prio >= prio) {
                        prio = it.prio + 1;   // 新导入的排在最后（优先级最低）
                    }
                }
                ITEMS.add(new Item(type, id, name, type + "/" + id + "/" + base, icon, prio));
            }
            res.ok++;
        }
        save(app);
        notifyChanged();
        return res;
    }

    private static String validate(String type, String src, String kind) {
        if ("N".equals(kind)) {
            return "路径不存在";
        }
        String qs = RootShell.q(src);
        if ("tex".equals(type)) {
            if (!"D".equals(kind)) {
                return "材质包需要是文件夹";
            }
            if (!RootShell.run("[ -f " + qs + "/manifest.json ] && echo Y").text().contains("Y")) {
                return "不是材质包（缺少 manifest.json）";
            }
            return null;
        }
        String ext = type;   // mcp / py / js 正好是扩展名
        if ("F".equals(kind)) {
            return src.toLowerCase().endsWith("." + ext) ? null : "不是 ." + ext + " 文件";
        }
        String depth = "mcp".equals(type) ? "-maxdepth 1 " : "";
        String found = RootShell.run("find " + qs + " " + depth + "-type f -name '*." + ext
                + "' 2>/dev/null | head -1").text().trim();
        return found.length() > 0 ? null : "文件夹里没有 ." + ext + " 文件";
    }

    private static String displayName(String type, String itemPath, String base, String kind) {
        if ("tex".equals(type)) {
            String json = RootShell.run("cat " + RootShell.q(itemPath + "/manifest.json")
                    + " 2>/dev/null").text();
            String n = manifestName(json);
            if (n != null && n.length() > 0) {
                return n;
            }
            return base;
        }
        if ("F".equals(kind)) {
            int dot = base.lastIndexOf('.');
            return dot > 0 ? base.substring(0, dot) : base;
        }
        return base;
    }

    /** 从 manifest.json 里取 header.name；去掉 §x 颜色码；像本地化键(pack.name)的当作没有。 */
    static String manifestName(String json) {
        if (json == null) {
            return null;
        }
        int h = json.indexOf("\"header\"");
        Matcher m = Pattern.compile("\"name\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(json);
        if (!m.find(h >= 0 ? h : 0)) {
            return null;
        }
        String s = unescape(m.group(1)).replaceAll("§.", "").trim();
        if (s.length() == 0 || s.matches("[A-Za-z0-9_]+\\.[A-Za-z0-9_.]+")) {
            return null;
        }
        return s;
    }

    private static String unescape(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch != '\\' || i + 1 >= s.length()) {
                sb.append(ch);
                continue;
            }
            char n = s.charAt(++i);
            if (n == 'u' && i + 4 < s.length()) {
                try {
                    sb.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                    i += 4;
                } catch (NumberFormatException e) {
                    sb.append('u');
                }
            } else if (n == 'n') {
                sb.append(' ');
            } else if (n == 't') {
                sb.append(' ');
            } else {
                sb.append(n);   // \" \\ \/
            }
        }
        return sb.toString();
    }

    /** 用 root 读出材质包自带的图标（pack_icon.png 等），存成应用自己的文件。 */
    private static String saveIcon(File root, String id, String packDir) {
        String[] names = {"pack_icon.png", "pack_icon.jpg", "pack_icon.jpeg", "icon.png"};
        for (String n : names) {
            byte[] data = RootShell.run("cat " + RootShell.q(packDir + "/" + n) + " 2>/dev/null").out;
            if (data.length > 64) {
                try {
                    FileOutputStream os = new FileOutputStream(new File(new File(root, "icons"), id + ".png"));
                    try {
                        os.write(data);
                    } finally {
                        os.close();
                    }
                    return "icons/" + id + ".png";
                } catch (IOException ignored) {
                    return "";
                }
            }
        }
        return "";
    }

    // ===================== 删除 / 优先级 =====================
    /** 阻塞方法（会调用 su），请在后台线程调用。 */
    static void delete(Context ctx, Collection<String> ids) {
        Context app = ctx.getApplicationContext();
        ensureLoaded(app);
        StringBuilder cmd = new StringBuilder();
        synchronized (LOCK) {
            Iterator<Item> it = ITEMS.iterator();
            while (it.hasNext()) {
                Item i = it.next();
                if (ids.contains(i.id)) {
                    cmd.append("rm -rf ").append(RootShell.q(
                            new File(new File(root(app), i.type), i.id).getAbsolutePath())).append("; ");
                    if (i.icon.length() > 0) {
                        new File(root(app), i.icon).delete();
                    }
                    SELECTED.remove(i.id);
                    it.remove();
                }
            }
        }
        if (cmd.length() > 0) {
            RootShell.run(cmd.toString());
        }
        renumberTex(app);
        save(app);
        notifyChanged();
    }

    /** 材质包优先级上移(delta=-1)或下移(+1)。 */
    static void move(Context ctx, String id, int delta) {
        Context app = ctx.getApplicationContext();
        List<Item> list = items(app, "tex");
        int pos = -1;
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).id.equals(id)) {
                pos = i;
            }
        }
        int to = pos + delta;
        if (pos < 0 || to < 0 || to >= list.size()) {
            return;
        }
        synchronized (LOCK) {
            Item a = list.get(pos);
            Item b = list.get(to);
            int tmp = a.prio;
            a.prio = b.prio;
            b.prio = tmp;
        }
        save(app);
        notifyChanged();
    }

    private static void renumberTex(Context app) {
        List<Item> list = items(app, "tex");
        synchronized (LOCK) {
            for (int i = 0; i < list.size(); i++) {
                list.get(i).prio = i;
            }
        }
    }

    // ===================== 路径小工具 =====================
    static String stripSlash(String p) {
        while (p.length() > 1 && p.endsWith("/")) {
            p = p.substring(0, p.length() - 1);
        }
        return p;
    }

    static String baseName(String p) {
        int i = p.lastIndexOf('/');
        return i >= 0 ? p.substring(i + 1) : p;
    }
}
