#!/bin/sh
# 局域网验收模式放行手机来源写请求（CORS_ALLOWED_ORIGINS）的核对测试（bash 路径）。
# 背景：《02》21.2 的 v3.2 注记（2026-12-10）；提交 2182066 在 start.sh 的局域网模式放行。
# 覆盖：
#   1) 默认模式不设置该变量——结构性检查：start.sh 里所有含 CORS_ALLOWED_ORIGINS 的行都
#      落在顶层 if [ "$LAN_MODE" = "1" ] 块内部，且 export 行恰好一处；
#   2) 放行值正确——export 行与预期逐字一致（默认两来源原样保留 + 唯一局域网来源）；
#   3) 取不到局域网地址是安全的——detect_lan_ipv4 桩件行为测试（非私有地址不返回），
#      且按脚本同样的分支写法，取址失败时 CORS_ALLOWED_ORIGINS 保持未设置。
# 运行：sh scripts/tests/start-lan-cors.test.sh
set -u

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
START_SH="$SCRIPT_DIR/../start.sh"

fail() { echo "FAIL: $1" >&2; exit 1; }
ok() { echo "PASS: $1"; }

sh -n "$START_SH" || fail "start.sh 语法检查（sh -n）不通过"
ok "start.sh 语法检查（sh -n）通过"

# —— 1) 结构性检查：CORS_ALLOWED_ORIGINS 只出现在 LAN_MODE 条件块内 ——
awk_output=$(awk '
  { lines[NR] = $0 }
  END {
    # 第一遍：按 if/fi 全词配对收集顶层 LAN_MODE 条件块的行范围
    depth = 0; inlan = 0; startline = 0; nrange = 0
    for (i = 1; i <= NR; i++) {
      l = lines[i]; sub(/#.*/, "", l)
      n = split(l, t, /[^A-Za-z0-9_]+/)
      for (j = 1; j <= n; j++) {
        if (t[j] == "if") {
          depth++
          if (depth == 1 && lines[i] ~ /^if \[ "\$LAN_MODE" = "1" \]; then$/) { inlan = 1; startline = i }
        } else if (t[j] == "fi") {
          depth--
          if (depth == 0 && inlan) { inlan = 0; nrange++; R1[nrange] = startline; R2[nrange] = i }
        }
      }
    }
    # 第二遍：含 CORS_ALLOWED_ORIGINS 的行必须全部落在某个块内；export 行恰好一处
    nexport = 0; ncors = 0; bad = 0
    for (i = 1; i <= NR; i++) {
      if (lines[i] ~ /CORS_ALLOWED_ORIGINS/) {
        ncors++
        if (lines[i] ~ /^([[:space:]]*)export CORS_ALLOWED_ORIGINS=/) nexport++
        inside = 0
        for (r = 1; r <= nrange; r++) {
          if (i >= R1[r] && i <= R2[r]) inside = 1
        }
        if (! inside) { print "OUTSIDE-LAN-BLOCK line " i ": " lines[i]; bad = 1 }
      }
    }
    if (nexport != 1) { print "EXPORT-COUNT=" nexport; bad = 1 }
    if (nrange == 0) { print "NO-LAN-BLOCKS-FOUND"; bad = 1 }
    if (bad == 0) print "STRUCT-OK cors_lines=" ncors " export=1 lan_blocks=" nrange
    else print "STRUCT-BAD"
  }
' "$START_SH")
case "$awk_output" in
  *STRUCT-OK*) ok "默认模式不设置该变量（结构性检查）：$awk_output" ;;
  *) fail "结构性检查未通过：$awk_output" ;;
esac

# —— 2) 放行值正确：export 行与预期逐字一致 ——
# 后端 CrossSiteWriteFilter.DEFAULT_DEV_ORIGINS 是 http://localhost:5173 与 http://127.0.0.1:5173，
# 且配置非空时覆盖默认来源（不再合并），所以这两个本机来源必须原样保留在值里，再加上唯一一个
# 局域网来源；没有通配、没有别的端口与主机。局域网地址取自 detect_lan_ipv4 的结果。
expected_export='    export CORS_ALLOWED_ORIGINS="http://localhost:5173,http://127.0.0.1:5173,http://${lan_ip_pre}:5173"'
grep -Fxq "$expected_export" "$START_SH" || fail "export 行与预期不一致（放行值必须=默认两来源+唯一局域网来源）"
ok "放行值逐字一致：默认两来源原样保留 + 唯一局域网来源"

expected_fetch='  lan_ip_pre=$(detect_lan_ipv4) || lan_ip_pre='
grep -Fxq "$expected_fetch" "$START_SH" || fail "取址行与预期不一致（放行的地址必须来自 detect_lan_ipv4）"
ok "放行地址取自 detect_lan_ipv4 的结果"

# —— 3) 取不到局域网地址是安全的（桩件行为测试）——
# 提取 start.sh 里 detect_lan_ipv4 函数原文，放到 PATH 桩件前头跑：
#   a) 返回私有网段地址时原样返回；
#   b) 两路都只有非私有地址时不返回地址（返回失败）；
#   c) 主路失败走备路 ipconfig，挑出私有网段地址（链路本地被排除）。
work=$(mktemp -d) || fail "无法创建临时目录"
trap 'rm -rf "$work"' EXIT
sed -n '/^detect_lan_ipv4() {/,/^}/p' "$START_SH" > "$work/fn.sh"
grep -q '^detect_lan_ipv4() {' "$work/fn.sh" || fail "未能从 start.sh 提取 detect_lan_ipv4 函数原文"

cat > "$work/powershell.exe" <<'EOF'
#!/bin/sh
if [ -n "${FAKE_PS_OUT:-}" ]; then printf '%s\n' "$FAKE_PS_OUT"; fi
exit "${FAKE_PS_RC:-0}"
EOF
cat > "$work/ipconfig" <<'EOF'
#!/bin/sh
if [ -n "${FAKE_IPCONFIG_OUT:-}" ]; then printf '%s\n' "$FAKE_IPCONFIG_OUT"; fi
exit 0
EOF
chmod +x "$work/powershell.exe" "$work/ipconfig"

# 在子 shell 里按 start.sh 的原样分支跑一遍，输出 <取到的地址>|<变量是否设置>
run_branch() {
  PATH="$work:$PATH" FAKE_PS_OUT="$1" FAKE_PS_RC="$2" FAKE_IPCONFIG_OUT="$3" \
  sh -c '
    . "$1"
    unset CORS_ALLOWED_ORIGINS
    lan_ip_pre=$(detect_lan_ipv4) || lan_ip_pre=
    if [ -n "$lan_ip_pre" ]; then
      export CORS_ALLOWED_ORIGINS="http://localhost:5173,http://127.0.0.1:5173,http://${lan_ip_pre}:5173"
    fi
    varset=no
    if [ -n "${CORS_ALLOWED_ORIGINS:-}" ]; then varset=yes; fi
    printf "%s|%s\n" "${lan_ip_pre:-}" "$varset"' \
  sh "$work/fn.sh" 2>/dev/null
}

# a) 主路（UDP socket）拿到私有地址：原样返回，变量被设置
out=$(run_branch "192.168.1.5" 0 "")
[ "$out" = "192.168.1.5|yes" ] || fail "主路私有地址分支：got [$out]"
ok "主路私有地址 → 原样返回并放行该来源（http://192.168.1.5:5173）"

# b) 两路都只有非私有地址（公网 8.8.8.8 / 公网 168.63.x / 链路本地 169.254.x）：
#    不返回地址、不设置变量——取不到局域网地址时是安全的
out=$(run_branch "8.8.8.8" 0 "168.63.129.16
169.254.1.2
")
[ "$out" = "|no" ] || fail "非私有地址分支：got [$out]"
ok "只有非私有地址 → 不返回地址、不设置变量（取不到地址时安全）"

# c) 主路失败走备路 ipconfig：链路本地被排除，挑出私有网段地址
out=$(run_branch "" 1 "169.254.5.6
192.168.0.100
")
[ "$out" = "192.168.0.100|yes" ] || fail "备路挑私有地址：got [$out]"
ok "主路失败走备路 ipconfig → 排除链路本地、挑出私有网段地址"

# d) 备路里的 172.16-31 私有段照常识别
out=$(run_branch "" 1 "172.20.5.6
")
[ "$out" = "172.20.5.6|yes" ] || fail "172 私有段：got [$out]"
ok "备路 172.16-31 私有段照常识别"

echo ""
echo "start-lan-cors.test.sh 全部通过"
