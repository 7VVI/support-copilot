#!/bin/bash
# E2E 多轮对话验证脚本 —— 验证"…"修复后,10 轮对话 × 3 次都回答当前问题
#
# 用法:
#   1. 启动应用:mvn spring-boot:run -pl support-copilot-web
#   2. 运行此脚本:bash verify-multi-turn.sh
#
# 退出码:0=全部通过,1=有失败

set -e

BASE_URL="${BASE_URL:-http://localhost:8080}"
PASS=0
FAIL=0

# 10 个不同主题的 query + 每轮回复必须包含的强特征关键词
# 如果 LLM 回答了上一轮的答案,关键词不会出现
declare -a QUERIES=(
  "你是谁"
  "中海达有哪些海洋产品"
  "基准站连接不了怎么排查"
  "退货流程是什么"
  "V700S SLAM RTK有什么功能特点"
  "多波束测深仪有哪些型号"
  "iRTK5怎么校准"
  "VNET8下午固定不稳定怎么办"
  "Hi-Survey Boat软件是什么"
  "上上个问题我问了什么"
)

# 对应的强特征关键词(每轮回复必须包含至少一个)
declare -a KEYWORDS=(
  "售后|技术|产品"
  "海洋"
  "基准站"
  "退货"
  "SLAM"
  "多波束"
  "校准"
  "VNET"
  "Hi-Survey"
  "VNET"
)

run_round() {
  local round=$1
  local session="verify-round-${round}-$$"
  echo ""
  echo "============================================"
  echo "  第 ${round} 次验证 (共 3 次)  session=${session}"
  echo "============================================"

  for i in "${!QUERIES[@]}"; do
    local turn=$((i + 1))
    local query="${QUERIES[$i]}"
    local keyword="${KEYWORDS[$i]}"

    echo ""
    echo "[Turn ${turn}] Q: ${query}"

    local resp
    resp=$(curl -s --max-time 120 -X POST "${BASE_URL}/api/chat/sync" \
      -H "Content-Type: application/json" \
      -d "{\"sessionId\":\"${session}\",\"query\":\"${query}\"}" 2>/dev/null)

    if [ -z "$resp" ]; then
      echo "  ❌ FAIL: 空响应"
      FAIL=$((FAIL + 1))
      continue
    fi

    # 提取 reply 字段(简陋的 JSON 解析,不依赖 jq)
    local reply
    reply=$(echo "$resp" | python3 -c "import sys,json; d=json.load(sys.stdin); print(d.get('data',{}).get('reply','') if d.get('data') else '')" 2>/dev/null)

    if [ -z "$reply" ]; then
      echo "  ❌ FAIL: 无法提取 reply 字段. Raw: ${resp:0:200}"
      FAIL=$((FAIL + 1))
      continue
    fi

    # 截取预览
    local preview="${reply:0:80}..."
    echo "  Reply: ${preview}"

    # 检查关键词(支持 | 分隔的多个候选)
    local matched=false
    IFS='|' read -ra KW_ARRAY <<< "$keyword"
    for kw in "${KW_ARRAY[@]}"; do
      if echo "$reply" | grep -q "$kw"; then
        matched=true
        break
      fi
    done

    if [ "$matched" = true ]; then
      echo "  ✅ PASS: 包含关键词 [$keyword]"
      PASS=$((PASS + 1))
    else
      echo "  ❌ FAIL: 未包含关键词 [$keyword] —— 可能回答了上一轮的问题"
      FAIL=$((FAIL + 1))
    fi
  done
}

echo "=== E2E 多轮对话验证 ==="
echo "目标: ${BASE_URL}/api/chat/sync"
echo "规则: 10 轮对话 × 3 次重复, 每轮回复必须包含当前 query 主题的关键词"

run_round 1
run_round 2
run_round 3

echo ""
echo "============================================"
echo "  验证结果"
echo "============================================"
echo "  通过: ${PASS} / $(( PASS + FAIL ))"
echo "  失败: ${FAIL} / $(( PASS + FAIL ))"
echo ""

echo ""
echo "===== Phase 2: 降级场景验证 ====="
echo "(手动执行:每个场景启动一次应用,~30s 启动 + 1 次请求 + 关闭)"

# 场景 1: DashScope api-key 改无效值,验证降级到 OpenAI-compat
echo "--- 场景 1: DashScope 401 → 降级 ---"
echo "运行: AI_DASHSCOPE_API_KEY=sk-invalid FALLBACK_OPENAI_API_KEY=\$FALLBACK_OPENAI_API_KEY mvn spring-boot:run -pl support-copilot-web"
echo "验证:启动日志应含 'candidate=dashscope/qwen-max attempt=0 failed' WARN,curl /api/chat/sync 应返回真实回复(非 stub 模板)"

# 场景 2: DashScope baseUrl 改不可达,验证 timeout → 降级
echo "--- 场景 2: DashScope 不可达 → 降级 ---"
echo "运行: AI_DASHSCOPE_BASE_URL=https://10.255.255.1 FALLBACK_OPENAI_API_KEY=\$FALLBACK_OPENAI_API_KEY mvn spring-boot:run -pl support-copilot-web"
echo "验证:启动后 curl /api/chat/sync 应有响应(经 timeout → 切档),日志应含 'candidate=dashscope/... switching' WARN"

# 场景 3: 所有 provider api-key 都置空,验证 stub fallback 兜底
echo "--- 场景 3: 所有 provider 不可用 → stub fallback ---"
echo "运行: AI_DASHSCOPE_API_KEY=sk-invalid FALLBACK_OPENAI_API_KEY= mvn spring-boot:run -pl support-copilot-web"
echo "验证:curl /api/chat/sync 应返回 StubDraftStrategy 拼接的回复(含参考信息片段,不是空回复,不是 500)"

echo ""
echo "===== 降级场景说明完成 ====="
echo "上述 3 个场景需手动执行,因为需要重启应用并设置不同的环境变量。"
echo "失败的排查:/tmp/sc-degrade-*.log 中的 'FallbackChatModel candidate=...' WARN 行"

if [ "$FAIL" -eq 0 ]; then
  echo "✅ 全部通过 —— 10 轮 × 3 次均回答当前问题,无偏差"
  exit 0
else
  echo "❌ 有 ${FAIL} 个回复不匹配 —— 仍存在回答上一轮问题的 bug"
  exit 1
fi
