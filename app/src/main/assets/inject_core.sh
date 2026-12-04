#!/system/bin/sh
# MC注入核心脚本（由App以root身份调用）：sh inject_core.sh <配置文件>
# 只用POSIX sh语法，兼容 Android 自带的 mksh / toybox
# 输出里以 ##STATE: 开头的行是给App读的状态，不会显示在日志里

trap '' HUP PIPE   # App退到后台或管道断开时不要被信号杀掉

CR=$(printf '\r')
NL='
'
IND=""
log(){   printf '%s\n' "$1"; }
state(){ printf '##STATE:%s\n' "$1"; }
ok(){    printf '%s[ OK ] %s\n' "$IND" "$1"; }
warn(){  printf '%s[WARN] %s\n' "$IND" "$1"; }
fail(){  printf '%s[FAIL] %s\n' "$IND" "$1"; }
info(){  printf '%s[INFO] %s\n' "$IND" "$1"; }

CFG="$1"
if [ -z "$CFG" ] || [ ! -f "$CFG" ]; then
    fail "找不到配置文件：$CFG"
    state failed
    exit 1
fi

WORKDIR=$(dirname "$CFG")
STOPFILE="$WORKDIR/stop.flag"
TARGET_PARENT="${MC_TARGET_PARENT:-/data/data/com.netease.x19/files/games/com.netease/packcache/}"
GAME_PACKAGE="com.netease.x19"

# 路径列表一律用「换行」分隔的字符串保存（所以路径里可以有空格）
MCP_SRCS=""; TEX_SRCS=""; PY_SRCS=""; JS_SRCS=""
OK_MCP="";   OK_TEX="";   OK_PY="";   OK_JS=""
DO_MCP=0; DO_TEX=0; DO_PY=0; DO_JS=0; STYLE="loop"

# 往列表变量末尾追加一行：$1=变量名 $2=内容
list_add(){
    eval "_cur=\${$1}"
    if [ -n "$_cur" ]; then _cur="${_cur}${NL}$2"; else _cur="$2"; fi
    eval "$1=\$_cur"
}

# 统计列表有几项：$1=列表内容
list_count(){
    lc_n=0
    while IFS= read -r lc_l; do
        [ -n "$lc_l" ] && lc_n=$((lc_n + 1))
    done <<EOF
$1
EOF
    echo "$lc_n"
}

# ---------- 找缓存目录 packcache ----------
# 默认路径不存在时，依次尝试常见的备用位置（多开/分身/不同存储位置）
resolve_target(){
    [ -d "$TARGET_PARENT" ] && return 0
    for rt_d in \
        "/data/user/0/com.netease.x19/files/games/com.netease/packcache/" \
        "/storage/emulated/0/Android/data/com.netease.x19/files/games/com.netease/packcache/" \
        /data/data/*/files/games/com.netease/packcache/ \
        /data/user/0/*/files/games/com.netease/packcache/; do
        if [ -d "$rt_d" ]; then
            TARGET_PARENT="$rt_d"
            info "默认缓存目录不存在，已自动改用：$rt_d"
            return 0
        fi
    done
    return 1
}

# 预检：没有root或找不到缓存目录就直接报错，不再傻等
precheck_target(){
    if [ "$(id -u)" != "0" ]; then
        warn "当前不是root（uid=$(id -u)），读不到游戏数据目录，注入会失败"
    fi
    if ! resolve_target; then
        fail "找不到缓存目录 packcache：游戏没安装、包名不是 com.netease.x19，或没有root权限"
        fail "已尝试：$TARGET_PARENT 等路径（可在 设置 → 检测缓存目录 看详情）"
        state failed
        exit 1
    fi
    info "缓存目录：$TARGET_PARENT"
}

# ---------- 读取配置 ----------
state prepare
while IFS= read -r line || [ -n "$line" ]; do
    line=${line%$CR}
    case "$line" in
        MCP=*)    [ -n "${line#MCP=}" ] && list_add MCP_SRCS "${line#MCP=}" ;;
        TEX=*)    [ -n "${line#TEX=}" ] && list_add TEX_SRCS "${line#TEX=}" ;;
        PY=*)     [ -n "${line#PY=}" ]  && list_add PY_SRCS "${line#PY=}" ;;
        JS=*)     [ -n "${line#JS=}" ]  && list_add JS_SRCS "${line#JS=}" ;;
        DO_MCP=*) DO_MCP=${line#DO_MCP=} ;;
        DO_TEX=*) DO_TEX=${line#DO_TEX=} ;;
        DO_PY=*)  DO_PY=${line#DO_PY=} ;;
        DO_JS=*)  DO_JS=${line#DO_JS=} ;;
        STYLE=*)  STYLE=${line#STYLE=} ;;
    esac
done < "$CFG"

case "$STYLE" in
    diag)   info "检测缓存目录" ;;
    direct) info "运行方式：直接注入（清缓存 + 自动开游戏 + 扫描）" ;;
    now)    info "运行方式：立即注入（注入到最近变动的缓存目录）" ;;
    *)      STYLE="loop"; info "运行方式：循环注入（持续扫描新缓存目录）" ;;
esac

# ---------- 检测缓存目录：只看不改 ----------
if [ "$STYLE" = "diag" ]; then
    info "uid=$(id -u)（0 表示已获得root）"
    if resolve_target; then
        info "缓存目录：$TARGET_PARENT"
        dg_total=$(ls -1 "$TARGET_PARENT" 2>/dev/null | wc -l | tr -d ' ')
        info "共 $dg_total 个条目；最近变动的前15个："
        ls -t "$TARGET_PARENT" 2>/dev/null | head -15 | while IFS= read -r dg_n; do
            dg_c=$(find "$TARGET_PARENT$dg_n" -maxdepth 1 -type f -name '*.mcp' 2>/dev/null | wc -l | tr -d ' ')
            if [ -f "$TARGET_PARENT$dg_n/记录" ]; then dg_m="已标记"; else dg_m="未标记"; fi
            info "  $dg_n   .mcp:$dg_c   $dg_m"
        done
        ok "检测完成。循环注入只会处理“含.mcp且未标记”的新目录"
    else
        fail "找不到缓存目录 packcache（已尝试：$TARGET_PARENT 等）"
        warn "可能原因：没有root权限 / 游戏没安装 / 包名不是 com.netease.x19"
    fi
    state done
    exit 0
fi

# ---------- 路径校验（逐项，无效项跳过） ----------
# MCP / py / js：$1=显示名 $2=扩展名 $3=top/deep $4=源列表变量名 $5=有效列表变量名
validate_files(){
    vf_label="$1"; vf_ext="$2"; vf_depth="$3"; vf_ok_var="$5"
    eval "vf_list=\${$4}"
    while IFS= read -r vf_p; do
        [ -z "$vf_p" ] && continue
        vf_q="${vf_p%/}"
        if [ -d "$vf_q" ]; then
            if [ "$vf_depth" = "top" ]; then
                vf_c=$(find "$vf_q" -maxdepth 1 -type f -name "*.$vf_ext" 2>/dev/null | wc -l | tr -d ' ')
            else
                vf_c=$(find "$vf_q" -type f -name "*.$vf_ext" 2>/dev/null | wc -l | tr -d ' ')
            fi
            if [ "$vf_c" -gt 0 ]; then
                list_add "$vf_ok_var" "$vf_q"
                ok "$vf_label 目录·${vf_c}个.${vf_ext}：$vf_q"
            else
                warn "目录内无.${vf_ext}文件，已跳过：$vf_q"
            fi
        elif [ -f "$vf_q" ]; then
            case "$vf_q" in
                *."$vf_ext") list_add "$vf_ok_var" "$vf_q"; ok "$vf_label 文件：$vf_q" ;;
                *)           warn "不是.${vf_ext}文件，已跳过：$vf_p" ;;
            esac
        else
            warn "$vf_label 路径不存在，已跳过：$vf_p"
        fi
    done <<EOF
$vf_list
EOF
}

validate_tex(){
    while IFS= read -r vt_p; do
        [ -z "$vt_p" ] && continue
        vt_q="${vt_p%/}"
        if [ -d "$vt_q" ] && [ -f "$vt_q/manifest.json" ] && [ -n "$(ls -A "$vt_q" 2>/dev/null)" ]; then
            list_add OK_TEX "$vt_q"
            ok "材质包：$vt_q"
        else
            warn "材质包无效/为空（需含manifest.json），已跳过：$vt_p"
        fi
    done <<EOF
$TEX_SRCS
EOF
}

validate_files "MCP" "mcp" top MCP_SRCS OK_MCP
validate_tex
validate_files "py脚本" "py" deep PY_SRCS OK_PY
validate_files "js脚本" "js" deep JS_SRCS OK_JS

# ---------- 决定本次注入内容 ----------
RUN_MCP=0; RUN_TEX=0; RUN_PY=0; RUN_JS=0
if [ "$DO_MCP" = "1" ]; then
    if [ "$(list_count "$OK_MCP")" -gt 0 ]; then RUN_MCP=1; else warn "已勾选MCP，但没有有效的MCP路径，本次跳过"; fi
fi
if [ "$DO_TEX" = "1" ]; then
    if [ "$(list_count "$OK_TEX")" -gt 0 ]; then RUN_TEX=1; else warn "已勾选材质包，但没有有效的材质包路径，本次跳过"; fi
fi
if [ "$DO_PY" = "1" ]; then
    if [ "$(list_count "$OK_PY")" -gt 0 ]; then RUN_PY=1; else warn "已勾选py脚本，但没有有效的py路径，本次跳过"; fi
fi
if [ "$DO_JS" = "1" ]; then
    if [ "$(list_count "$OK_JS")" -gt 0 ]; then RUN_JS=1; else warn "已勾选js脚本，但没有有效的js路径，本次跳过"; fi
fi
if [ $((RUN_MCP + RUN_TEX + RUN_PY + RUN_JS)) -eq 0 ]; then
    fail "没有可注入的内容，请检查勾选项和路径"
    state failed
    exit 1
fi
LABEL=""
[ "$RUN_MCP" = "1" ] && LABEL="MCP"
[ "$RUN_TEX" = "1" ] && LABEL="${LABEL:+$LABEL+}材质包"
[ "$RUN_PY" = "1" ]  && LABEL="${LABEL:+$LABEL+}py脚本"
[ "$RUN_JS" = "1" ]  && LABEL="${LABEL:+$LABEL+}js脚本"
info "本次注入：$LABEL"
if [ "$RUN_TEX" = "1" ] && [ "$(list_count "$OK_TEX")" -gt 1 ]; then
    warn "多个材质包按顺序合并复制，同名文件后者会覆盖前者"
fi

# ---------- 注入函数 ----------
# 复制单个源：目录=复制其中全部内容，文件=只复制该文件
copy_item(){
    ci_src="$1"; ci_target="$2"
    if [ -d "$ci_src" ]; then
        cp -r "$ci_src"/* "$ci_target"/ 2>/dev/null || return 1
        for ci_f in "$ci_src"/*; do
            chmod -R 777 "$ci_target/$(basename "$ci_f")" 2>/dev/null
        done
    else
        cp "$ci_src" "$ci_target"/ 2>/dev/null || return 1
        chmod 777 "$ci_target/$(basename "$ci_src")" 2>/dev/null
    fi
    return 0
}

# 校验：目录=其中每个条目都应在目标目录；文件=该文件应在目标目录
verify_item(){
    vi_src="$1"; vi_target="$2"
    if [ -d "$vi_src" ]; then
        for vi_f in "$vi_src"/*; do
            [ -e "$vi_target/$(basename "$vi_f")" ] || return 1
        done
    else
        [ -f "$vi_target/$(basename "$vi_src")" ] || return 1
    fi
    return 0
}

# 逐项复制并校验一类资源：$1=名称 $2=目标目录 $3=有效列表；单项失败不影响其他项
inject_list(){
    il_failed=0
    IND="    "
    while IFS= read -r il_src; do
        [ -z "$il_src" ] && continue
        if ! copy_item "$il_src" "$2"; then
            fail "$1复制失败：$il_src ，请检查Root权限"
            il_failed=1
        elif ! verify_item "$il_src" "$2"; then
            fail "$1校验失败（复制后目标目录里找不到）：$il_src"
            il_failed=1
        else
            ok "校验通过：$il_src"
        fi
    done <<EOF
$3
EOF
    IND=""
    return $il_failed
}

inject_to(){
    it_target="$1"; it_failed=0; it_step=0
    it_total=$((RUN_MCP + RUN_TEX + RUN_PY + RUN_JS))
    if [ "$RUN_MCP" = "1" ]; then
        it_step=$((it_step + 1)); info "[$it_step/$it_total] 注入 MCP"
        inject_list "MCP" "$it_target" "$OK_MCP" || it_failed=1
    fi
    if [ "$RUN_TEX" = "1" ]; then
        it_step=$((it_step + 1)); info "[$it_step/$it_total] 注入 材质包"
        inject_list "材质" "$it_target" "$OK_TEX" || it_failed=1
    fi
    if [ "$RUN_PY" = "1" ]; then
        it_step=$((it_step + 1)); info "[$it_step/$it_total] 注入 py脚本"
        inject_list "py脚本" "$it_target" "$OK_PY" || it_failed=1
    fi
    if [ "$RUN_JS" = "1" ]; then
        it_step=$((it_step + 1)); info "[$it_step/$it_total] 注入 js脚本"
        inject_list "js脚本" "$it_target" "$OK_JS" || it_failed=1
    fi
    return $it_failed
}

# 清除旧缓存目录（名称含 = 且长度为11/12），仅直接注入使用
clean_cache(){
    info "清理旧缓存目录"
    find "$TARGET_PARENT" -maxdepth 1 -type d -name "*=*" 2>/dev/null | while IFS= read -r cache_dir; do
        dir_name=$(basename "$cache_dir")
        name_len=${#dir_name}
        if [ "$name_len" -eq 11 ] || [ "$name_len" -eq 12 ]; then
            rm -rf "$cache_dir"
            ok "已清除旧缓存目录：$cache_dir"
        else
            info "跳过超长名称目录，不删除：$cache_dir"
        fi
    done
}

# 给现有含.mcp的目录打【记录】标记，之后只处理未标记的新目录
mark_existing(){
    find "$TARGET_PARENT" -type f -name "*.mcp" 2>/dev/null | while IFS= read -r mf; do
        touch "$(dirname "$mf")/记录"
    done
}

# 最近变动的、含.mcp的缓存目录（立即注入用）
latest_target(){
    ls -t "$TARGET_PARENT" 2>/dev/null | while IFS= read -r lt_n; do
        if [ -d "$TARGET_PARENT$lt_n" ] && [ -n "$(find "$TARGET_PARENT$lt_n" -maxdepth 1 -type f -name '*.mcp' 2>/dev/null | head -1)" ]; then
            printf '%s\n' "$TARGET_PARENT$lt_n"
            break
        fi
    done
}

start_game(){
    info "正在启动网易我的世界..."
    sg_out=$(am start -p "$GAME_PACKAGE" 2>&1)
    case "$sg_out" in
        *rror*) monkey -p "$GAME_PACKAGE" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 ;;
    esac
    ok "启动指令已发出，请确认游戏已打开"
}

precheck_target

# ---------- 立即注入：不扫描，直接注入最近变动的缓存目录 ----------
if [ "$STYLE" = "now" ]; then
    state injecting
    NEW_TARGET=$(latest_target)
    if [ -z "$NEW_TARGET" ]; then
        fail "没找到含.mcp的缓存目录（先在游戏里加载一次地图）"
        state failed
        exit 1
    fi
    info "目标目录：$NEW_TARGET"
    if inject_to "$NEW_TARGET"; then
        info "目标目录内容："
        ls -A "$NEW_TARGET" 2>/dev/null | head -40 | sed 's/^/  /'
        ok "注入完成"
        state done
        exit 0
    fi
    fail "注入未完全成功，见上面的失败项"
    state failed
    exit 1
fi

# ---------- 运行前准备 ----------
if [ "$STYLE" = "direct" ]; then clean_cache; fi
mark_existing
if [ "$STYLE" = "direct" ]; then start_game; fi

# ---------- 扫描循环 ----------
state scanning
info "扫描中……在游戏里触发地图下载，出现新目录会自动注入"
T0=$(date +%s)
HB=$T0
HINTED=0
FAIL_COUNT=0
while true; do
    if [ -f "$STOPFILE" ]; then
        warn "收到停止指令，已终止"
        state stopped
        exit 0
    fi

    NEW_TARGET=""
    MCP_LIST=$(find "$TARGET_PARENT" -type f -name "*.mcp" 2>/dev/null)
    while IFS= read -r mf; do
        [ -z "$mf" ] && continue
        d=$(dirname "$mf")
        if [ ! -f "$d/记录" ]; then NEW_TARGET="$d"; break; fi
    done <<EOF
$MCP_LIST
EOF

    if [ -n "$NEW_TARGET" ]; then
        state injecting
        info "发现新缓存目录：$NEW_TARGET"
        if inject_to "$NEW_TARGET"; then
            touch "$NEW_TARGET/记录"
            info "目标目录内容："
            ls -A "$NEW_TARGET" 2>/dev/null | head -40 | sed 's/^/  /'
            ok "注入完成"
            state done
            exit 0
        fi
        FAIL_COUNT=$((FAIL_COUNT + 1))
        if [ "$FAIL_COUNT" -ge 5 ]; then
            fail "连续5次注入失败，已停止"
            state failed
            exit 1
        fi
        warn "注入未完全成功，1秒后重试（第 $FAIL_COUNT/5 次）"
        state scanning
        sleep 1   # 目录可能还在被游戏写入，稍等重试
    fi

    now=$(date +%s)
    if [ "$HINTED" = "0" ] && [ $((now - T0)) -ge 20 ]; then
        HINTED=1
        info "提示：20秒了还没出现新缓存目录。游戏如果已缓存过该地图/服务器就不会再下载，"
        info "可改用“直接注入”（会清旧缓存），或进入一个没缓存过的地图，或用“立即注入”。"
    fi
    if [ $((now - HB)) -ge 15 ]; then
        HB=$now
        sc_tot=$(find "$TARGET_PARENT" -type f -name "*.mcp" 2>/dev/null | wc -l | tr -d ' ')
        info "仍在扫描……已等待 $((now - T0)) 秒；缓存里共 $sc_tot 个.mcp，都已处理过，暂无新的"
    fi
    sleep 0.3 2>/dev/null || sleep 1
done
