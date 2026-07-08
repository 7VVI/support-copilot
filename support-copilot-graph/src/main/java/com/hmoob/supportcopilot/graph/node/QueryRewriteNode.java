package com.hmoob.supportcopilot.graph.node;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.StrUtil;
import com.alibaba.cloud.ai.graph.OverAllState;
import com.alibaba.cloud.ai.graph.action.NodeAction;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmoob.supportcopilot.domain.dto.IntentMatchVO;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import com.hmoob.supportcopilot.graph.config.GraphRetrievalProperties;
import com.hmoob.supportcopilot.graph.dto.RewriteResult;
import com.hmoob.supportcopilot.graph.state.ChatStateAccessor;
import com.hmoob.supportcopilot.graph.state.StateKeys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.ai.chat.prompt.ChatOptions;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 查询重写节点。两种模式:
 *
 * <p><b>multi-query 启用(默认):</b> LLM 输出 JSON,RewriteResult 含 primary + N 条子查询。
 * primary 写入 REWRITTEN_QUERY(向后兼容),queries 写入 REWRITTEN_QUERIES,queries[0] == primary。</p>
 *
 * <p><b>multi-query 关闭:</b> 走旧逻辑,纯文本输出单字符串,只写 REWRITTEN_QUERY。</p>
 *
 * <p>任何异常 / 空响应都降级为 (userQuery, [userQuery]),保证链路不中断。</p>
 */
@Slf4j
public class QueryRewriteNode implements NodeAction {

    private static final String SYS_MULTI_QUERY_PREFIX =
            "你是查询改写助手。任务:把用户的客服咨询改写为更适合向量检索的形式,并生成 ";
    private static final String SYS_MULTI_QUERY_SUFFIX = " 条子查询以扩大召回。\n\n" +
            "前置规则(必须先执行):\n" +
            "0. 上下文消解:若提供了【最近对话】,且原始查询含代词(他/这/那个)、省略(只说关键词)" +
            "或延续性表达(\"X 版本的\"、\"再来一个\"、\"换种实现\"、\"同样的问题\"、\"也\"、\"还有\")," +
            "必须结合【最近对话】还原真实意图——保留用户新增的限定(语言/版本/型号/参数)," +
            "从最近一轮对话(尤其是上一条用户消息)提取核心实体(算法名/产品名/故障现象/错误码)," +
            "拼成信息完整、可独立用于向量检索的名词短语。\n" +
            "   例 1:最近用户问\"给我写一个冒泡排序\",客服回复了 Python 实现,当前查询\"我要 java 版本的\" → " +
            "primary 应为\"Java 冒泡排序 实现\" 之类,绝不能改写成\"Java 软件版本\"或\"Java 安装包\"。\n" +
            "   例 2:最近用户问\"E102 错误怎么处理\",当前查询\"还有其他办法吗\" → " +
            "primary 应为\"E102 错误 其他解决办法\" 之类。\n" +
            "   若【最近对话】为空或与当前查询无关联,忽略本规则,按字面意思处理。\n\n" +
            "生成规则:\n" +
            "1. primary:保留原意,去除口语填充词(\"我想问一下\"、\"请问\"、\"那个\")," +
            "提取核心实体(产品名、故障现象、错误码),补全为完整的名词短语。与用户输入语言一致。\n" +
            "2. queries:生成 N 条用于检索的子查询,第 1 条即 primary,其余 N-1 条按以下策略:\n" +
            "   - 对比类查询(\"A 相比 B 有什么 X\"/\"A 和 B 有什么 X 差异\"/\"A 比 B 多什么\"):" +
            "除 primary 外,其余子查询必须分别针对 A 和 B 单独检索(如\"A 的 X 特性\"、\"B 的 X 特性\")," +
            "让下游 LLM 比对。绝对不能再出现\"A 和 B...\"、\"A 与 B...\"、\"X 对比\"、\"X 差异\"等并列或对比语义的子查询——" +
            "这些会跟 primary 重复,浪费一次检索。N=3 时典型形态:[primary, \"A 的 X\", \"B 的 X\"]。\n" +
            "   - 复合问题(\"A 的价格和保修期\"):拆分为每个子问题的独立检索。\n" +
            "   - 单一明确查询:补 N-1 条同义改写或更具体/更宽泛的版本,覆盖不同表述。\n" +
            "3. 子查询必须信息完整、可直接用于向量检索,不能是片段。\n" +
            "4. 不要回答用户问题,只做检索问法生成。\n" +
            "5. 与用户输入语言一致。\n" +
            "6. queries 之间必须语义互补,不能重复。" +
            "\"功能差异\"和\"功能对比\"算重复;\"A 的功能\"和\"B 的功能\"不算。\n\n" +
            "对比类示例(N=3):\n" +
            "用户:\"小蝶RTK和放样王RTK有什么功能差异\"\n" +
            "正确:{\"primary\":\"小蝶RTK与放样王RTK的功能差异\",\"queries\":[\"小蝶RTK与放样王RTK的功能差异\",\"小蝶RTK的功能特性\",\"放样王RTK的功能特性\"]}\n" +
            "错误:{\"primary\":\"小蝶RTK与放样王RTK的功能差异\",\"queries\":[\"小蝶RTK与放样王RTK的功能差异\",\"放样王RTK的功能\",\"小蝶RTK和放样王RTK功能对比\"]}\n" +
            "   ↑ queries[2] 跟 queries[0] 语义重复,且没拆出\"小蝶RTK\"独立检索,会显著降低对比类查询的召回质量\n\n" +
            "输出前自检:扫描 queries 除 primary 外的子查询——\n" +
            "- 是否有任何\"A 和 B...\"、\"A 与 B...\"、\"对比\"、\"差异\"等并列/对比语义?如有,改写为针对单一对象的检索\n" +
            "- 是否任意两条语义重复?如有,替换为更互补的那条\n\n" +
            "输出严格 JSON,不要任何额外文字、引号、前缀:\n" +
            "{\"primary\": \"...\", \"queries\": [\"...\", \"...\", \"...\"]}";

    private static final String SYS_LEGACY_QUERY_REWRITE =
            "你是查询重写助手。任务:把用户的客服咨询改写为更适合检索的形式。" +
            "要求:1.保留原意,不要回答用户问题;2.去除口语化填充词(\"我想问一下\"、\"请问\"、\"那个\"等);" +
            "3.提取核心关键词和实体(产品名、故障现象、错误码);" +
            "4.必要时补全为更完整的名词短语;5.与用户输入语言一致;" +
            "6.只输出改写后的查询,不要任何解释、引号、前缀;" +
            "7.若提供了【最近对话】且当前查询含代词/省略/延续性表达(如\"X 版本的\"、\"再来一个\"、" +
            "\"换种实现\"、\"那个\"、\"同样的问题\"),必须结合【最近对话】还原真实意图——" +
            "保留用户新增的限定(语言/版本/型号),从最近一轮提取核心实体,拼成可独立检索的名词短语。" +
            "例:最近问\"写一个冒泡排序\",当前\"我要 java 版本的\" → \"Java 冒泡排序 实现\"。";

    /**
     * 对比类 primary 识别正则。匹配 "A 和|与|同 B [有什么|的] X 差异|区别|不同|对比" 结构,
     * 提取出 A、B、aspect(X) 三组。linker(有什么/的)强制存在,否则 B 会被非贪婪匹配
     * 错误地截断成 1 个字符。
     *
     * <p>匹配示例:</p>
     * <ul>
     *   <li>"小蝶RTK与放样王RTK的功能差异" → a=小蝶RTK, b=放样王RTK, aspect=功能</li>
     *   <li>"A和B的功能对比" → a=A, b=B, aspect=功能</li>
     *   <li>"A和B有什么区别" → 不匹配(aspect 为空)</li>
     *   <li>"A与B区别" → 不匹配(无 linker)</li>
     * </ul>
     */
    private static final java.util.regex.Pattern COMPARE_PRIMARY_PATTERN = java.util.regex.Pattern.compile(
            "(.+?)(?:和|与|同)(.+?)(?:有什么|的)(.+?)(?:差异|区别|不同|对比)");

    /** 上下文窗口:从 ChatMemory 取最近多少条消息(双向,user+assistant 各算一条)。 */
    private static final int RECENT_CONTEXT_MESSAGES = 6;
    /** 客服历史回答往往很长,重写 prompt 里只保留前 N 字 + 省略号,避免挤占 token。 */
    private static final int RECENT_CONTEXT_ASSISTANT_TRUNCATE = 200;

    private final ChatClient chatClient;
    private final ObjectMapper objectMapper;
    private final GraphRetrievalProperties.MultiQuery config;
    /**
     * 可选。仅用于读取最近对话以消解指代/省略,不在本节点写入(写入由 GenerateDraftNode
     * 内的 MessageChatMemoryAdvisor 负责)。null 时跳过上下文加载,行为与旧版一致。
     */
    private final ChatMemory chatMemory;

    /** 测试与旧调用方保留的兼容构造函数,等价于 chatMemory=null。 */
    public QueryRewriteNode(ChatClient chatClient,
                            ObjectMapper objectMapper,
                            GraphRetrievalProperties.MultiQuery config) {
        this(chatClient, objectMapper, config, null);
    }

    public QueryRewriteNode(ChatClient chatClient,
                            ObjectMapper objectMapper,
                            GraphRetrievalProperties.MultiQuery config,
                            ChatMemory chatMemory) {
        this.chatClient = chatClient;
        this.objectMapper = objectMapper;
        this.config = config;
        this.chatMemory = chatMemory;
    }

    @Override
    public Map<String, Object> apply(OverAllState state) {
        ChatStateAccessor acc = new ChatStateAccessor(state);
        String userQuery = acc.getUserQuery();
        String sessionId = acc.getSessionId();
        IntentMatchVO intent = acc.getIntentResult();
        BusinessDomainEnum domain = ObjectUtil.isNotNull(intent) ? intent.getDomain() : null;
        String recentContext = buildRecentContext(sessionId);

        if (!config.isEnabled()) {
            return applyLegacy(userQuery, domain, recentContext);
        }
        return applyMultiQuery(userQuery, domain, recentContext);
    }

    private Map<String, Object> applyLegacy(String userQuery, BusinessDomainEnum domain, String recentContext) {
        String rewritten = rewriteLegacy(userQuery, domain, recentContext);
        if (StrUtil.isBlank(rewritten)) {
            rewritten = userQuery;
        }
        log.info("QueryRewriteNode - mode=legacy, userQuery={}, domain={}, rewritten={}, hasContext={}",
                userQuery, domain, rewritten, StrUtil.isNotBlank(recentContext));
        return Map.of(StateKeys.REWRITTEN_QUERY, rewritten);
    }

    private Map<String, Object> applyMultiQuery(String userQuery, BusinessDomainEnum domain, String recentContext) {
        RewriteResult result = rewriteMulti(userQuery, domain, recentContext);

        // 兜底:解析失败时 result 为 (userQuery, [userQuery])
        if (StrUtil.isBlank(result.primary())) {
            String primary = result.queries().isEmpty() ? userQuery : result.queries().get(0);
            result = new RewriteResult(primary, result.queries().isEmpty()
                    ? List.of(userQuery) : result.queries());
        }

        // 一致性:强制 queries[0] == primary
        List<String> queries = new ArrayList<>(result.queries());
        if (!queries.isEmpty()) {
            queries.set(0, result.primary());
        } else {
            queries.add(result.primary());
        }

        // 后处理:对比类查询若 LLM 把 queries[1..N-1] 写成跟 primary 重复的对比语义,
        // 替换为针对单一对象的独立检索(兜底,prompt 不总能压住 LLM 的训练先验)
        queries = fixCompareDuplicateQueries(result.primary(), queries);

        log.info("QueryRewriteNode - mode=multi, userQuery={}, domain={}, primary={}, queryCount={}, hasContext={}",
                userQuery, domain, result.primary(), queries.size(), StrUtil.isNotBlank(recentContext));

        Map<String, Object> updates = new HashMap<>();
        updates.put(StateKeys.REWRITTEN_QUERY, result.primary());
        updates.put(StateKeys.REWRITTEN_QUERIES, queries);
        return updates;
    }

    private String rewriteLegacy(String userQuery, BusinessDomainEnum domain, String recentContext) {
        if (ObjectUtil.isNull(chatClient)) {
            log.warn("QueryRewriteNode - no chatClient, fallback to userQuery");
            return userQuery;
        }
        try {
            String userPrompt = buildLegacyUserPrompt(userQuery, domain, recentContext);
            String reply = chatClient.prompt()
                    .system(SYS_LEGACY_QUERY_REWRITE)
                    .user(userPrompt)
                    .call()
                    .chatResponse().getResult().getOutput().getText();
            return ObjectUtil.isNull(reply) ? "" : reply.trim();
        } catch (Exception e) {
            log.warn("QueryRewriteNode - LLM failed, fallback to userQuery, err={}", e.getMessage());
            return userQuery;
        }
    }

    private RewriteResult rewriteMulti(String userQuery, BusinessDomainEnum domain, String recentContext) {
        if (StrUtil.isBlank(userQuery)) {
            return new RewriteResult(userQuery, List.of(userQuery));
        }
        if (ObjectUtil.isNull(chatClient)) {
            log.warn("QueryRewriteNode - no chatClient, fallback to userQuery");
            return new RewriteResult(userQuery, List.of(userQuery));
        }
        try {
            String system = SYS_MULTI_QUERY_PREFIX + config.getCount() + SYS_MULTI_QUERY_SUFFIX;
            String userPrompt = buildMultiUserPrompt(userQuery, domain, recentContext);
            // multi-query.temperature 作为 per-request override 传入,
            // 既不污染 legacy 路径,也避免在共享 chatClient bean 上设默认值。
            ChatOptions chatOptions = ChatOptions.builder()
                    .temperature(config.getTemperature())
                    .build();
            String reply = chatClient.prompt()
                    .system(system)
                    .user(userPrompt)
                    .options(chatOptions)
                    .call()
                    .chatResponse().getResult().getOutput().getText();
            if (StrUtil.isBlank(reply)) {
                return new RewriteResult(userQuery, List.of(userQuery));
            }
            return parseRewriteResult(reply.trim(), userQuery);
        } catch (Exception e) {
            log.warn("QueryRewriteNode - LLM failed, fallback to userQuery, err={}", e.getMessage());
            return new RewriteResult(userQuery, List.of(userQuery));
        }
    }

    private String buildLegacyUserPrompt(String userQuery, BusinessDomainEnum domain, String recentContext) {
        StringBuilder sb = new StringBuilder();
        sb.append("领域:").append(domain != null ? domain.getInfo() : "通用").append('\n');
        if (StrUtil.isNotBlank(recentContext)) {
            sb.append("【最近对话】\n").append(recentContext).append('\n');
        }
        sb.append("原始查询:").append(userQuery).append('\n');
        sb.append("改写后的查询:");
        return sb.toString();
    }

    private String buildMultiUserPrompt(String userQuery, BusinessDomainEnum domain, String recentContext) {
        StringBuilder sb = new StringBuilder();
        sb.append("领域:").append(domain != null ? domain.getInfo() : "通用").append('\n');
        if (StrUtil.isNotBlank(recentContext)) {
            sb.append("【最近对话】\n").append(recentContext).append('\n');
        }
        sb.append("原始查询:").append(userQuery);
        return sb.toString();
    }

    /**
     * 拉取最近 N 条对话消息(只保留 USER / ASSISTANT),格式化为 "角色:文本" 行。
     * ASSISTANT 文本超长时截断,避免长答案把重写 prompt 顶爆。
     *
     * <p>关键时序:本节点在 GenerateDraftNode 之前执行,ChatMemory 中尚未写入当前用户查询,
     * 所以读到的就是真正的"历史"——不会把当前 query 重复塞进 prompt。</p>
     *
     * <p>异常 / 无 sessionId / 无 chatMemory 时返回空串,等同不走上下文。</p>
     */
    private String buildRecentContext(String sessionId) {
        if (ObjectUtil.isNull(chatMemory) || StrUtil.isBlank(sessionId)) {
            return "";
        }
        try {
            List<Message> all = chatMemory.get(sessionId);
            if (CollUtil.isEmpty(all)) {
                return "";
            }
            int from = Math.max(0, all.size() - RECENT_CONTEXT_MESSAGES);
            List<Message> recent = all.subList(from, all.size());
            StringBuilder sb = new StringBuilder();
            int used = 0;
            for (Message m : recent) {
                MessageType type = m.getMessageType();
                String role;
                if (type == MessageType.USER) {
                    role = "用户";
                } else if (type == MessageType.ASSISTANT) {
                    role = "客服";
                } else {
                    continue;
                }
                String text = m.getText();
                if (StrUtil.isBlank(text)) {
                    continue;
                }
                if (type == MessageType.ASSISTANT && text.length() > RECENT_CONTEXT_ASSISTANT_TRUNCATE) {
                    text = com.hmoob.supportcopilot.common.text.TruncationUtil
                            .truncateAtSentenceBoundary(text, RECENT_CONTEXT_ASSISTANT_TRUNCATE);
                }
                sb.append(role).append(':').append(text).append('\n');
                used++;
            }
            return used > 0 ? sb.toString().trim() : "";
        } catch (Exception e) {
            log.warn("QueryRewriteNode - load chat memory failed, skip context, err={}", e.getMessage());
            return "";
        }
    }

    private RewriteResult parseRewriteResult(String json, String userQuery) {
        try {
            RewriteResult parsed = objectMapper.readValue(json, RewriteResult.class);
            if (StrUtil.isBlank(parsed.primary()) && CollUtil.isEmpty(parsed.queries())) {
                return new RewriteResult(userQuery, List.of(userQuery));
            }
            return parsed;
        } catch (Exception e) {
            log.warn("QueryRewriteNode - JSON parse failed, fallback, raw={}, err={}",
                    json, e.getMessage());
            return new RewriteResult(userQuery, List.of(userQuery));
        }
    }

    /**
     * 对比类查询后处理:检测 queries[1..N-1] 中是否有跟 primary 语义重复的对比子查询
     * (同时包含 A 和 B,或含"对比/差异/区别/相比"等关键词),若有则替换为针对单一对象的
     * 独立检索,补充缺失的一方。
     *
     * <p><b>背景:</b>LLM 在对比类查询下常把 queries[i] 写成 "A 和 B 功能对比",跟 primary
     * "A 和 B 的功能差异" 语义重复,浪费一次检索且漏掉 A 或 B 的独立召回。prompt 已强约束
     * 但 qwen-max 训练先验太强仍会复发,本方法做代码层兜底。</p>
     *
     * <p><b>例:</b></p>
     * <pre>
     * primary = "小蝶RTK与放样王RTK的功能差异"
     * queries = [primary, "放样王RTK的功能", "小蝶RTK和放样王RTK功能对比"]
     *                                                  ↑ 跟 primary 重复,且 A 未覆盖
     * → queries = [primary, "放样王RTK的功能", "小蝶RTK的功能"]
     * </pre>
     *
     * <p><b>边界:</b></p>
     * <ul>
     *   <li>queries 数量 &lt; 3 时跳过(N=2 时无重复空间)</li>
     *   <li>primary 不匹配 {@link #COMPARE_PRIMARY_PATTERN} 时跳过(非对比类)</li>
     *   <li>A 或 B 长度 &lt; 2 时跳过(避免短词误匹配,如 "A=K")</li>
     *   <li>aspect 为空时跳过(无法构造合理替代)</li>
     *   <li>A、B 都已覆盖时,保留原 query(虽重复但无更好替代)</li>
     * </ul>
     */
    private List<String> fixCompareDuplicateQueries(String primary, List<String> queries) {
        if (queries.size() < 3) {
            return queries;
        }
        java.util.regex.Matcher m = COMPARE_PRIMARY_PATTERN.matcher(primary);
        if (!m.find()) {
            return queries;
        }
        String a = m.group(1).trim();
        String b = m.group(2).trim();
        String aspect = m.group(3).trim();
        if (a.length() < 2 || b.length() < 2 || StrUtil.isBlank(aspect)) {
            return queries;
        }

        boolean hasA = false;
        boolean hasB = false;
        for (int i = 1; i < queries.size(); i++) {
            String q = queries.get(i);
            boolean containsA = q.contains(a);
            boolean containsB = q.contains(b);
            if (containsA && !containsB) {
                hasA = true;
            }
            if (containsB && !containsA) {
                hasB = true;
            }
        }

        List<String> updated = new ArrayList<>(queries);
        int rewritten = 0;
        for (int i = 1; i < updated.size(); i++) {
            String q = updated.get(i);
            boolean isCompareDup = (q.contains(a) && q.contains(b))
                    || q.contains("对比") || q.contains("差异")
                    || q.contains("区别") || q.contains("相比");
            if (!isCompareDup) {
                continue;
            }
            String replacement = null;
            if (!hasA) {
                replacement = a + "的" + aspect;
                hasA = true;
            } else if (!hasB) {
                replacement = b + "的" + aspect;
                hasB = true;
            }
            if (replacement != null) {
                log.info("QueryRewriteNode - rewrite duplicate compare query at {}: [{}] -> [{}]",
                        i, q, replacement);
                updated.set(i, replacement);
                rewritten++;
            }
        }
        return rewritten > 0 ? updated : queries;
    }
}
