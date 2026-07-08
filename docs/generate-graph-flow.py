"""
Generate the support-copilot graph module flow diagram (v2 - cleaned).

Key insight from GraphConfiguration.java:
- OOD and CLARIFY are NOT real nodes. They are conditional-edge keys that
  route directly from INTENT to FINALIZE (intentRoutes.put(NODE_OOD, NODE_FINALIZE)).
- So the "short-circuit" is a single arrow INTENT -> FINALIZE.

Real nodes: LOAD_HISTORY, INTENT, RAG_{AFTERSALES,TECH,PRODUCT},
            WEB_SEARCH, GENERATE_DRAFT, REFLECT, FINALIZE.
"""

from pathlib import Path

lines = []

# ---------- <svg> head ----------
lines.append('<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1320 940" width="1320" height="940">')
lines.append('  <style>')
lines.append('    text { font-family: "Helvetica Neue", Helvetica, Arial, "PingFang SC", "Microsoft YaHei", "Microsoft JhengHei", "SimHei", sans-serif; }')
lines.append('    .title    { font-size: 20px; font-weight: 700; fill: #111827; }')
lines.append('    .subtitle { font-size: 12px; fill: #6b7280; }')
lines.append('    .nlabel   { font-size: 14px; font-weight: 600; fill: #111827; }')
lines.append('    .nsub     { font-size: 11px; fill: #6b7280; }')
lines.append('    .edge     { font-size: 11px; fill: #374151; }')
lines.append('    .legend   { font-size: 12px; fill: #374151; }')
lines.append('  </style>')

# ---------- <defs> ----------
lines.append('  <defs>')
for mid, color in [
    ('arrow-blue',   '#2563eb'),
    ('arrow-orange', '#ea580c'),
    ('arrow-purple', '#7c3aed'),
    ('arrow-red',    '#dc2626'),
    ('arrow-green',  '#16a34a'),
]:
    lines.append(f'    <marker id="{mid}" markerWidth="10" markerHeight="7" refX="9" refY="3.5" orient="auto">')
    lines.append(f'      <polygon points="0 0, 10 3.5, 0 7" fill="{color}"/>')
    lines.append('    </marker>')
lines.append('    <filter id="shadow" x="-20%" y="-20%" width="140%" height="140%">')
lines.append('      <feDropShadow dx="0" dy="2" stdDeviation="2" flood-color="#000000" flood-opacity="0.08"/>')
lines.append('    </filter>')
lines.append('  </defs>')

# ---------- background ----------
lines.append('  <rect width="1320" height="940" fill="#ffffff"/>')

# ---------- title ----------
lines.append('  <text x="660" y="34" text-anchor="middle" class="title">support-copilot · Graph 模块运转流程</text>')
lines.append('  <text x="660" y="54" text-anchor="middle" class="subtitle">ChatRunner 驱动 CompiledGraph · 实线=主流程 / 橙=条件路由 / 紫=重试 / 红虚线=短路</text>')

# ---------- helpers ----------
def node_box(x, y, w, h, title, sub, fill='#ffffff', stroke='#d1d5db', accent=None):
    lines.append(f'  <rect x="{x}" y="{y}" width="{w}" height="{h}" rx="8" ry="8" fill="{fill}" stroke="{stroke}" stroke-width="1.5" filter="url(#shadow)"/>')
    if accent:
        lines.append(f'  <rect x="{x}" y="{y}" width="6" height="{h}" rx="3" ry="3" fill="{accent}"/>')
    cx = x + w / 2
    lines.append(f'  <text x="{cx}" y="{y + 22}" text-anchor="middle" class="nlabel">{title}</text>')
    if sub:
        lines.append(f'  <text x="{cx}" y="{y + 40}" text-anchor="middle" class="nsub">{sub}</text>')

def diamond(cx, cy, half_w, half_h, label, fill='#fff7ed', stroke='#ea580c'):
    pts = f'{cx},{cy - half_h} {cx + half_w},{cy} {cx},{cy + half_h} {cx - half_w},{cy}'
    lines.append(f'  <polygon points="{pts}" fill="{fill}" stroke="{stroke}" stroke-width="1.5" filter="url(#shadow)"/>')
    lines.append(f'  <text x="{cx}" y="{cy + 4}" text-anchor="middle" class="nlabel" font-size="12">{label}</text>')

def terminal(cx, cy, r=13, final=False):
    lines.append(f'  <circle cx="{cx}" cy="{cy}" r="{r}" fill="#111827"/>')
    if final:
        lines.append(f'  <circle cx="{cx}" cy="{cy}" r="{r + 5}" fill="none" stroke="#111827" stroke-width="2"/>')

def edge_label(x, y, text, color='#374151'):
    safe = text.replace('&', '&amp;').replace('<', '&lt;').replace('>', '&gt;')
    tw = len(text) * 7 + 10
    lines.append(f'  <rect x="{x - tw/2}" y="{y - 11}" width="{tw}" height="16" rx="3" ry="3" fill="#ffffff" opacity="0.95"/>')
    lines.append(f'  <text x="{x}" y="{y + 1}" text-anchor="middle" class="edge" fill="{color}">{safe}</text>')

# ============================================================
# Nodes
# ============================================================

# START
terminal(660, 80, r=13)
lines.append('  <text x="660" y="108" text-anchor="middle" class="nsub">START</text>')

# ChatRunner.run  (entry wrapper)
node_box(540, 124, 240, 64,
         'ChatRunner.run(bo)',
         'trackUser → graph.invoke → trackAssistant',
         fill='#eff6ff', stroke='#bfdbfe', accent='#2563eb')

# LOAD_HISTORY
node_box(560, 216, 200, 54,
         'LOAD_HISTORY',
         '加载 DialogHistory 上下文',
         fill='#ffffff', stroke='#d1d5db')

# INTENT
node_box(560, 296, 200, 54,
         'INTENT',
         'L1→L2→L3→L4 意图识别',
         fill='#ffffff', stroke='#d1d5db')

# ----- 3 RAG nodes (parallel, only one runs based on domain) -----
node_box(200, 386, 200, 54,
         'RAG_AFTERSALES',
         'VectorRetrieval · top5',
         fill='#f0fdf4', stroke='#bbf7d0', accent='#16a34a')
node_box(560, 386, 200, 54,
         'RAG_TECH',
         'VectorRetrieval · top5',
         fill='#f0fdf4', stroke='#bbf7d0', accent='#16a34a')
node_box(920, 386, 200, 54,
         'RAG_PRODUCT',
         'VectorRetrieval · top5',
         fill='#f0fdf4', stroke='#bbf7d0', accent='#16a34a')

# ----- routeAfterRag decision diamond -----
diamond(660, 510, 70, 30, 'needsWebSearch?')

# WEB_SEARCH (SEARCH branch, right of diamond)
node_box(900, 560, 200, 54,
         'WEB_SEARCH',
         'WebSearchRouter · 联网检索',
         fill='#faf5ff', stroke='#e9d5ff', accent='#7c3aed')

# GENERATE_DRAFT
node_box(560, 650, 200, 54,
         'GENERATE_DRAFT',
         'retryCount++ · LLM 生成草稿',
         fill='#ffffff', stroke='#d1d5db')

# REFLECT
node_box(560, 732, 200, 54,
         'REFLECT',
         'ReflectionStrategy.evaluate',
         fill='#fff7ed', stroke='#fed7aa', accent='#ea580c')

# routeByScore decision diamond
diamond(660, 830, 70, 30, 'needsRewrite?')

# FINALIZE (right side, where PASS and OOD/CLARIFY short-circuit converge)
node_box(1040, 800, 200, 60,
         'FINALIZE',
         '组装 IntentMatchVO 返回',
         fill='#eff6ff', stroke='#bfdbfe', accent='#2563eb')

# END
terminal(1140, 910, r=13, final=True)
lines.append('  <text x="1140" y="935" text-anchor="middle" class="nsub">END</text>')

# "异常兜底" callout (upper right, ChatRunner's catch block)
node_box(1130, 140, 130, 50,
         '异常兜底',
         'OOD VO + errorMsg',
         fill='#fef2f2', stroke='#fecaca', accent='#dc2626')

# ============================================================
# Edges
# ============================================================

# START -> ChatRunner
lines.append('  <line x1="660" y1="93" x2="660" y2="122" stroke="#2563eb" stroke-width="2" marker-end="url(#arrow-blue)"/>')
# ChatRunner -> LOAD_HISTORY
lines.append('  <line x1="660" y1="188" x2="660" y2="214" stroke="#2563eb" stroke-width="2" marker-end="url(#arrow-blue)"/>')
# LOAD_HISTORY -> INTENT
lines.append('  <line x1="660" y1="270" x2="660" y2="294" stroke="#2563eb" stroke-width="2" marker-end="url(#arrow-blue)"/>')

# ChatRunner -> 异常兜底 (dashed red, the catch block)
lines.append('  <path d="M 780,165 L 1128,165" fill="none" stroke="#dc2626" stroke-width="1.5" stroke-dasharray="5,3" marker-end="url(#arrow-red)"/>')
edge_label(980, 157, 'graph 抛异常时', '#dc2626')

# INTENT -> fan-out common stem
lines.append('  <line x1="660" y1="350" x2="660" y2="364" stroke="#ea580c" stroke-width="1.8"/>')

# INTENT -> RAG_AFTERSALES (left, solid orange)
lines.append('  <path d="M 660,364 L 300,364 L 300,384" fill="none" stroke="#ea580c" stroke-width="1.8" marker-end="url(#arrow-orange)"/>')
edge_label(470, 356, 'domain=AFTERSALES', '#ea580c')

# INTENT -> RAG_TECH (center, solid orange)
lines.append('  <line x1="660" y1="364" x2="660" y2="384" stroke="#ea580c" stroke-width="1.8" marker-end="url(#arrow-orange)"/>')
edge_label(735, 374, 'domain=TECH', '#ea580c')

# INTENT -> RAG_PRODUCT (right, solid orange)
lines.append('  <path d="M 660,364 L 1020,364 L 1020,384" fill="none" stroke="#ea580c" stroke-width="1.8" marker-end="url(#arrow-orange)"/>')
edge_label(870, 356, 'domain=PRODUCT', '#ea580c')

# INTENT -> FINALIZE short-circuit (OOD / CLARIFY routing keys, dashed red)
# Routed on a separate y=370 rail to avoid overlapping the PRODUCT rail at y=364
lines.append('  <path d="M 660,364 L 660,370 L 1140,370 L 1140,798" fill="none" stroke="#dc2626" stroke-width="1.8" stroke-dasharray="6,3" marker-end="url(#arrow-red)"/>')
edge_label(1140, 560, 'OOD / clarify=true', '#dc2626')
edge_label(1140, 590, '(短路直达 FINALIZE)', '#dc2626')

# ----- 3 RAG nodes -> routeAfterRag diamond -----
# RAG_AFTERSALES (center 300, bottom 440) -> diamond left vertex (590, 510)
lines.append('  <path d="M 300,440 L 300,510 L 588,510" fill="none" stroke="#2563eb" stroke-width="1.8" marker-end="url(#arrow-blue)"/>')
# RAG_TECH (center 660, bottom 440) -> diamond top vertex (660, 480)
lines.append('  <line x1="660" y1="440" x2="660" y2="478" stroke="#2563eb" stroke-width="1.8" marker-end="url(#arrow-blue)"/>')
# RAG_PRODUCT (center 1020, bottom 440) -> diamond right vertex (730, 510)
lines.append('  <path d="M 1020,440 L 1020,510 L 732,510" fill="none" stroke="#2563eb" stroke-width="1.8" marker-end="url(#arrow-blue)"/>')

# diamond -> WEB_SEARCH (SEARCH branch)
lines.append('  <path d="M 730,510 L 1000,510 L 1000,558" fill="none" stroke="#ea580c" stroke-width="1.8" marker-end="url(#arrow-orange)"/>')
edge_label(840, 502, 'SEARCH', '#ea580c')

# diamond -> GENERATE_DRAFT (SKIP branch)
lines.append('  <line x1="660" y1="540" x2="660" y2="648" stroke="#ea580c" stroke-width="1.8" marker-end="url(#arrow-orange)"/>')
edge_label(710, 595, 'SKIP', '#ea580c')

# WEB_SEARCH -> GENERATE_DRAFT (joins the spine from the right)
lines.append('  <path d="M 1000,614 L 1000,677 L 762,677" fill="none" stroke="#2563eb" stroke-width="1.8" marker-end="url(#arrow-blue)"/>')

# GENERATE_DRAFT -> REFLECT
lines.append('  <line x1="660" y1="704" x2="660" y2="730" stroke="#2563eb" stroke-width="2" marker-end="url(#arrow-blue)"/>')

# REFLECT -> routeByScore diamond
lines.append('  <line x1="660" y1="786" x2="660" y2="798" stroke="#2563eb" stroke-width="2" marker-end="url(#arrow-blue)"/>')

# routeByScore -> FINALIZE (PASS branch, goes right)
lines.append('  <path d="M 730,830 L 1038,830" fill="none" stroke="#16a34a" stroke-width="1.8" marker-end="url(#arrow-green)"/>')
edge_label(880, 822, 'PASS (score达标 / retry≥2)', '#16a34a')

# routeByScore -> GENERATE_DRAFT (RETRY loop, curves up on the left)
lines.append('  <path d="M 590,830 L 440,830 L 440,677 L 558,677" fill="none" stroke="#7c3aed" stroke-width="1.8" stroke-dasharray="5,3" marker-end="url(#arrow-purple)"/>')
edge_label(440, 750, 'RETRY (retry<2)', '#7c3aed')

# FINALIZE -> END
lines.append('  <line x1="1140" y1="860" x2="1140" y2="895" stroke="#2563eb" stroke-width="2" marker-end="url(#arrow-blue)"/>')

# ============================================================
# Legend (left side, in empty zone below RAG_AFTERSALES)
# ============================================================
lines.append('  <g transform="translate(40, 540)">')
lines.append('    <rect x="0" y="0" width="280" height="170" rx="8" ry="8" fill="#f9fafb" stroke="#e5e7eb" stroke-width="1"/>')
lines.append('    <text x="14" y="22" class="nlabel" font-size="13">图例 · Legend</text>')
# blue solid
lines.append('    <line x1="16" y1="46" x2="50" y2="46" stroke="#2563eb" stroke-width="2" marker-end="url(#arrow-blue)"/>')
lines.append('    <text x="58" y="50" class="legend">主流程 · 顺序边 (addEdge)</text>')
# orange solid
lines.append('    <line x1="16" y1="70" x2="50" y2="70" stroke="#ea580c" stroke-width="1.8" marker-end="url(#arrow-orange)"/>')
lines.append('    <text x="58" y="74" class="legend">条件路由 (addConditionalEdges)</text>')
# green solid
lines.append('    <line x1="16" y1="94" x2="50" y2="94" stroke="#16a34a" stroke-width="1.8" marker-end="url(#arrow-green)"/>')
lines.append('    <text x="58" y="98" class="legend">PASS · 反思通过</text>')
# purple dashed
lines.append('    <line x1="16" y1="118" x2="50" y2="118" stroke="#7c3aed" stroke-width="1.8" stroke-dasharray="5,3" marker-end="url(#arrow-purple)"/>')
lines.append('    <text x="58" y="122" class="legend">RETRY · 重试循环 (max=2)</text>')
# red dashed
lines.append('    <line x1="16" y1="142" x2="50" y2="142" stroke="#dc2626" stroke-width="1.8" stroke-dasharray="6,3" marker-end="url(#arrow-red)"/>')
lines.append('    <text x="58" y="146" class="legend">短路 / 异常兜底</text>')
lines.append('  </g>')

# ============================================================
# Annotation box (key invariants)
# ============================================================
lines.append('  <g transform="translate(40, 730)">')
lines.append('    <rect x="0" y="0" width="280" height="180" rx="8" ry="8" fill="#fffbeb" stroke="#fde68a" stroke-width="1"/>')
lines.append('    <text x="14" y="22" class="nlabel" font-size="13">关键约束</text>')
lines.append('    <text x="14" y="44" class="legend" fill="#6b7280">· OOD / CLARIFY 不是真实节点,</text>')
lines.append('    <text x="14" y="60" class="legend" fill="#6b7280">  是 INTENT 条件边的路由 key,</text>')
lines.append('    <text x="14" y="76" class="legend" fill="#6b7280">  直达 FINALIZE 复用 reply</text>')
lines.append('    <text x="14" y="98" class="legend" fill="#6b7280">· 3 个 RAG 节点按 domain 单选</text>')
lines.append('    <text x="14" y="120" class="legend" fill="#6b7280">· Reflection 失败默认 passthrough</text>')
lines.append('    <text x="14" y="142" class="legend" fill="#6b7280">· retry≥2 强制 PASS 防死循环</text>')
lines.append('    <text x="14" y="164" class="legend" fill="#6b7280">· ChatRunner 异常 → OOD VO 兜底</text>')
lines.append('  </g>')

lines.append('</svg>')

out = Path(__file__).parent / 'graph-flow.svg'
out.write_text('\n'.join(lines), encoding='utf-8')
print(f'SVG written: {out} ({out.stat().st_size} bytes)')
