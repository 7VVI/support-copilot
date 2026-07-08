package com.hmoob.supportcopilot.common.text;

import java.util.HashMap;
import java.util.Map;

/**
 * 64-bit SimHash 实现,用于文本近似去重。
 *
 * <p>分词策略:按 {@code [\s,，。、;；!！?？]+} 简单切分,适配中英混合。
 * 不引入 IKAnalyzer 等分词依赖,牺牲少量精度换零依赖。</p>
 *
 * <p>哈希:JDK {@link String#hashCode()} 扩展到 64-bit。
 * 权重:词频,不区分词性。</p>
 */
public final class SimhashUtil {

    private SimhashUtil() {}

    /**
     * 计算文本的 64-bit SimHash 指纹。
     *
     * @param text 输入文本,blank 时返回 0
     * @return 64-bit 指纹
     */
    public static long simhash(String text) {
        if (text == null || text.isBlank()) {
            return 0L;
        }
        String[] tokens = text.split("[\\s,，。、;；!！?？]+");
        Map<String, Integer> freq = new HashMap<>();
        for (String t : tokens) {
            if (t.isBlank()) continue;
            freq.merge(t, 1, Integer::sum);
        }
        if (freq.isEmpty()) {
            return 0L;
        }

        int[] bits = new int[64];
        for (Map.Entry<String, Integer> e : freq.entrySet()) {
            long hash = hash64(e.getKey());
            int weight = e.getValue();
            for (int i = 0; i < 64; i++) {
                if (((hash >> i) & 1L) == 1L) {
                    bits[i] += weight;
                } else {
                    bits[i] -= weight;
                }
            }
        }

        long fingerprint = 0L;
        for (int i = 0; i < 64; i++) {
            if (bits[i] > 0) {
                fingerprint |= (1L << i);
            }
        }
        return fingerprint;
    }

    /** 64-bit hash:基于 String.hashCode() 做位混合,避免高/低 32 位同源导致有效熵减半。 */
    private static long hash64(String s) {
        long h = s.hashCode();
        h ^= (h >>> 32) * 0x9E3779B97F4A7C15L;
        h ^= (h << 17) * 0xC2B2AE3D27D4EB4FL;
        return h;
    }
}
