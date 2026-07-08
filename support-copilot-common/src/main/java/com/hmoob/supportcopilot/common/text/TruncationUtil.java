package com.hmoob.supportcopilot.common.text;

/**
 * 文本截断工具。
 *
 * <p><b>关键设计:</b>截断 LLM 可见的文本时,绝不能用"…"或"..."结尾 ——
 * 中文省略号会被 LLM 解释为"消息未说完",触发它"续写"上一段文本,
 * 而不是响应当前问题(实测会导致多轮对话回复错位)。
 * 应在句子边界截断,或硬截断后补句号"。"。</p>
 */
public final class TruncationUtil {

    private TruncationUtil() {}

    /**
     * 在句子边界截断文本,确保截断后的文本是完整句子,不会触发 LLM"续写"。
     *
     * <p>策略:在 {@code maxLength} 字符内找最后一个句子结束符(。！？!?\n),
     * 在那里截断。找不到则在 {@code maxLength} 处硬截断并补句号"。"。</p>
     *
     * @param text     原始文本
     * @param maxLength 最大字符数
     * @return 截断后的文本,保证不以"…"或"..."结尾
     */
    public static String truncateAtSentenceBoundary(String text, int maxLength) {
        if (text == null || text.length() <= maxLength) {
            return text;
        }
        String head = text.substring(0, Math.min(maxLength, text.length()));
        int cut = -1;
        for (int i = head.length() - 1; i >= 0; i--) {
            char c = head.charAt(i);
            if (c == '。' || c == '！' || c == '？' || c == '!' || c == '?' || c == '\n') {
                cut = i + 1;
                break;
            }
        }
        if (cut > 0) {
            return head.substring(0, cut);
        }
        return head + "。";
    }
}
