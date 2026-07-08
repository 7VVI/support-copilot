package com.hmoob.supportcopilot.graph.draft;

import cn.hutool.core.collection.CollUtil;
import cn.hutool.core.util.ObjectUtil;
import cn.hutool.core.util.StrUtil;
import com.hmoob.supportcopilot.domain.entity.DocChunk;
import com.hmoob.supportcopilot.domain.entity.WebResult;
import com.hmoob.supportcopilot.domain.enums.BusinessDomainEnum;
import lombok.extern.slf4j.Slf4j;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.messages.Message;
import org.springframework.ai.chat.messages.MessageType;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * LLM draft 生成策略(默认)。按 {@link BusinessDomainEnum} 路由到对应 domain ChatClient,
 * system prompt 已固化角色(售后/技术/产品)。
 *
 * <p><b>多轮上下文:</b>从 {@link ChatMemory} 读最近 N 条 (UserMessage=原始 query, AssistantMessage=reply),
 * 作为<b>真正的消息对象</b>(不是文本拼接到 user prompt)传入 ChatClient —— 这样 LLM 看到的是
 * 清晰的 SystemMessage + 历史 user/assistant 消息 + 当前 UserMessage 结构,而不是
 * "用户:... 客服:..." 这种文本前缀(后者容易让 LLM 模式混乱、注意力被分散)。</p>
 *
 * <p>memory 写入由 {@link com.hmoob.supportcopilot.graph.node.FinalizeNode} 负责,
 * 只写原始 query + 最终 reply,不污染。</p>
 *
 * <p>无 ChatClient(没配 api-key)或 LLM 异常时,内部回退到 stub 拼接逻辑,保证可用。</p>
 */
@Slf4j
@Component
@ConditionalOnProperty(prefix = "agent.draft", name = "strategy",
        havingValue = "llm", matchIfMissing = true)
public class LlmDraftStrategy implements DraftStrategy {

    /** 历史消息上限(双向,user+assistant 各算一条)。10 条 = 5 轮,够消解指代又不顶爆 token。 */
    private static final int MAX_HISTORY_MESSAGES = 10;
    /** AssistantMessage 截断长度 —— 防止 Turn 1 的长回复"污染"Turn 2 的注意力(详见 OodHandler 同类处理)。 */
    private static final int ASSISTANT_TRUNCATE = 160;

    private final ObjectProvider<ChatClient> aftersalesProvider;
    private final ObjectProvider<ChatClient> techProvider;
    private final ObjectProvider<ChatClient> productProvider;
    private final ObjectProvider<ChatMemory> chatMemoryProvider;
    private final StubDraftStrategy stubFallback = new StubDraftStrategy();

    public LlmDraftStrategy(
            @Qualifier("chatClientAftersales") ObjectProvider<ChatClient> aftersalesProvider,
            @Qualifier("chatClientTech") ObjectProvider<ChatClient> techProvider,
            @Qualifier("chatClientProduct") ObjectProvider<ChatClient> productProvider,
            ObjectProvider<ChatMemory> chatMemoryProvider) {
        this.aftersalesProvider = aftersalesProvider;
        this.techProvider = techProvider;
        this.productProvider = productProvider;
        this.chatMemoryProvider = chatMemoryProvider;
    }

    @Override
    public String generate(DraftInput input) {
        ChatClient client = selectClient(input.getDomain());
        if (client == null) {
            log.info("LlmDraftStrategy no ChatClient for domain={}, stub fallback", input.getDomain());
            return stubFallback.generate(input);
        }
        try {
            // 重构:手动构建完整的 Message 列表,包括 history + 当前 userPrompt
            // 避免 .messages(history).user(userPrompt) 链式调用可能存在的 bug
            List<Message> history = loadHistory(input.getSessionId());
            String userPrompt = buildUserPrompt(input);

            log.info("LlmDraftStrategy START - sessionId={}, userQuery={}, historySize={}, isMetaQuestion={}, historyTypes={}",
                    input.getSessionId(), input.getUserQuery(), history.size(), isMetaQuestion(input.getUserQuery()),
                    history.stream().map(m -> m.getMessageType().name()).collect(Collectors.joining(",")));

            // 构建完整的消息列表:history + 当前 userPrompt(作为 UserMessage)
            List<Message> messages = new ArrayList<>(history);
            messages.add(new org.springframework.ai.chat.messages.UserMessage(userPrompt));

            // 详细日志:显示每条消息的类型和前 50 字符
            StringBuilder msgLog = new StringBuilder();
            for (int i = 0; i < messages.size(); i++) {
                Message m = messages.get(i);
                String text = m.getText();
                String preview = text != null && text.length() > 50 ? text.substring(0, 50) + "..." : text;
                msgLog.append(String.format("[%d]%s:%s ", i, m.getMessageType().name(), preview));
            }
            log.info("LlmDraftStrategy - messages[{}]={}", messages.size(), msgLog.toString());

            String reply = client.prompt()
                    .messages(messages)
                    .call()
                    .chatResponse().getResult().getOutput().getText();

            log.info("LlmDraftStrategy LLM ok, domain={}, sessionId={}, historySize={}, reply_len={}, reply_preview={}",
                    input.getDomain(), input.getSessionId(), history.size(),
                    reply == null ? 0 : reply.length(),
                    reply != null && reply.length() > 80 ? reply.substring(0, 80) + "..." : reply);
            return reply == null ? stubFallback.generate(input) : reply.trim();
        } catch (Exception e) {
            log.warn("LlmDraftStrategy LLM failed, stub fallback, err={}", e.getMessage());
            return stubFallback.generate(input);
        }
    }

    private ChatClient selectClient(BusinessDomainEnum domain) {
        ObjectProvider<ChatClient> provider;
        if (domain == BusinessDomainEnum.TECH) {
            provider = techProvider;
        } else if (domain == BusinessDomainEnum.PRODUCT) {
            provider = productProvider;
        } else {
            provider = aftersalesProvider;  // null 也兜底到 aftersales
        }
        return provider.getIfAvailable();
    }

    /**
     * 从 ChatMemory 读最近 N 条消息(user/assistant 交替)。
     * FinalizeNode 只写原始 query + reply,不含 RAG chunks,所以内容干净。
     *
     * <p><b>截断策略:</b>AssistantMessage 超过 {@link #ASSISTANT_TRUNCATE} 字符则截断,
     * 防止前一轮的长回复"吸引"LLM 注意力。截断后仍保留为 AssistantMessage 对象,
     * 符合 Spring AI 的 Message 结构。</p>
     */
    private List<Message> loadHistory(String sessionId) {
        if (chatMemoryProvider == null || StrUtil.isBlank(sessionId)) {
            return List.of();
        }
        ChatMemory chatMemory = chatMemoryProvider.getIfAvailable();
        if (chatMemory == null) {
            return List.of();
        }
        try {
            List<Message> all = chatMemory.get(sessionId);
            if (CollUtil.isEmpty(all)) {
                return List.of();
            }
            int from = Math.max(0, all.size() - MAX_HISTORY_MESSAGES);
            List<Message> recent = all.subList(from, all.size());
            List<Message> result = new ArrayList<>(recent.size());
            for (Message m : recent) {
                if (m.getMessageType() == MessageType.ASSISTANT) {
                    String text = m.getText();
                    if (StrUtil.isNotBlank(text) && text.length() > ASSISTANT_TRUNCATE) {
                        text = com.hmoob.supportcopilot.common.text.TruncationUtil
                                .truncateAtSentenceBoundary(text, ASSISTANT_TRUNCATE);
                        result.add(new org.springframework.ai.chat.messages.AssistantMessage(text));
                        continue;
                    }
                }
                result.add(m);
            }
            return result;
        } catch (Exception e) {
            log.warn("LlmDraftStrategy - load chat memory failed, skip, err={}", e.getMessage());
            return List.of();
        }
    }

    private String buildUserPrompt(DraftInput input) {
        StringBuilder sb = new StringBuilder();

        // 检测元问题(关于对话历史的问题),这类问题不需要 RAG/web 检索,直接从 history 回答
        boolean isMetaQuestion = isMetaQuestion(input.getUserQuery());
        if (isMetaQuestion) {
            sb.append("【重要】这是一个关于对话历史的问题。请根据上面的对话历史直接回答,忽略下面的【参考信息】。\n\n");
        }

        // 明确标识"当前问题",让 LLM 清楚这是需要回答的问题,不是历史对话的一部分
        sb.append("═══════════════════════════════════════\n");
        sb.append("【当前问题】(请回答这个问题,不要延续或复述上面的历史对话)\n");
        sb.append("═══════════════════════════════════════\n");
        sb.append(input.getUserQuery()).append("\n\n");

        sb.append("═══════════════════════════════════════\n");
        sb.append("【参考信息】(仅供回答当前问题使用)\n");
        sb.append("═══════════════════════════════════════\n\n");

        List<DocChunk> chunks = CollUtil.isEmpty(input.getRagContext())
                ? List.of() : input.getRagContext();
        if (!chunks.isEmpty()) {
            sb.append("■ 产品官方信息(权威性高):\n");
            String refs = IntStream.range(0, chunks.size())
                    .mapToObj(i -> {
                        DocChunk c = chunks.get(i);
                        String title = ObjectUtil.isNotNull(c.getMetadata()) && ObjectUtil.isNotNull(c.getMetadata().getTitleH1())
                                ? c.getMetadata().getTitleH1() : "";
                        return "[" + (i + 1) + "] " + title + ":" + c.getContent();
                    })
                    .collect(Collectors.joining("\n"));
            sb.append(refs).append("\n\n");
        }

        List<WebResult> webResults = CollUtil.isEmpty(input.getWebContext())
                ? List.of() : input.getWebContext();
        if (!webResults.isEmpty()) {
            sb.append("■ 外部检索信息:\n");
            String webRefs = IntStream.range(0, webResults.size())
                    .mapToObj(i -> {
                        WebResult w = webResults.get(i);
                        String title = ObjectUtil.isNotNull(w.getTitle()) ? w.getTitle() : "";
                        String content = ObjectUtil.isNotNull(w.getContent()) ? w.getContent() : "";
                        String url = ObjectUtil.isNotNull(w.getUrl()) ? w.getUrl() : "";
                        return "[" + (i + 1) + "] " + title + ":" + content + "(来源:" + url + ")";
                    })
                    .collect(Collectors.joining("\n"));
            sb.append(webRefs).append("\n");
        }

        boolean retry = StrUtil.isNotBlank(input.getPreviousDraft());
        if (retry) {
            sb.append("\n上一版草稿:\n").append(input.getPreviousDraft()).append("\n\n");
            sb.append("评审反馈:\n").append(input.getReflectionFeedback()).append("\n\n");
            sb.append("请根据反馈改进回答。");
        } else {
            sb.append("\n回答要求:\n");
            sb.append("1. 直接回答用户的核心问题,开门见山给结论或方案,不铺垫、不复述问题。\n");
            sb.append("2. 综合采用 A、B 两类信息中能回答用户问题的部分。即使 A 没覆盖用户问题,B 覆盖了就用 B;反之亦然。不要因为某类信息存在或缺失就决定用或不用。\n");
            sb.append("3. 仅当 A 和 B 在同一具体事实上给出相互冲突的答案时,以 A 为准。\n");
            sb.append("4. 回复中禁止出现资料编号(不写 [1][2]、不写\"根据 [3]\")。\n");
            sb.append("5. 禁止逐条罗列信息核查结果,把信息合并成自然陈述。\n");
            sb.append("6. 输出硬约束(违反则重写整个回复):回复中绝不允许出现\"知识库\"、\"资料\"、\"文档\"、\"网络\"、\"网络搜索\"、\"检索\"、\"数据库\"、\"根据...提供\"、\"依据...\"等任何指代信息来源的词。如果发现自己要写\"知识库未包含\"、\"根据资料\"、\"参考文档\"这类话,立即改成等价的事实陈述(例如\"目前没有相关信息\")或直接省略。\n");
            sb.append("7. 仅当完全没有任何相关信息能回答用户问题时,才用一句话说明并建议联系人工客服。只要能基于信息作答,就不要附加\"如需 X 详情请 Y\"、\"建议拨打...\"、\"详情请咨询...\"这种收尾话术。\n");
            sb.append("8. 比较类问题(\"A有什么X是B没有的\"/\"A相比B\")必须主动从 A、B 各自的特性描述中作对比,不要因为没看到显式对比就回退\"目前没有相关信息\"。\n");
            sb.append("9. 回答语言与用户提问语言一致。\n");
            sb.append("10. 聚焦【用户问题】本身,不要延续或复述历史对话中的话题。如果用户问题是\"农机产品呢\",就回答农机产品,不要回复海洋产品或其他历史话题。\n");
            sb.append("11. 如果用户询问历史对话内容(如\"上上个问题是什么\"/\"我之前问了什么\"),请根据对话历史直接回答,不要说\"无法回溯\"或\"没有相关信息\"。\n");
        }
        return sb.toString();
    }

    /**
     * 检测是否为元问题(关于对话历史的问题)。
     * 这类问题不需要 RAG/web 检索,直接从 ChatMemory 中的 history 回答。
     */
    private boolean isMetaQuestion(String query) {
        if (StrUtil.isBlank(query)) {
            return false;
        }
        return query.contains("上上个问题") ||
               query.contains("上个问题") ||
               query.contains("之前问了什么") ||
               query.contains("我之前问") ||
               query.contains("刚才的问题") ||
               query.contains("刚才问") ||
               query.contains("历史对话") ||
               query.contains("对话历史");
    }

    @Override
    public String strategyName() {
        return "llm";
    }
}
