package com.hmoob.supportcopilot.common.text;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SimhashUtilTest {

    @Test
    void simhash_identicalText_sameFingerprint() {
        String text = "中海达 SLAM RTK 是一款高精度测绘设备";
        long fp1 = SimhashUtil.simhash(text);
        long fp2 = SimhashUtil.simhash(text);
        assertEquals(fp1, fp2, "identical text must produce identical fingerprint");
    }

    @Test
    void simhash_wordReorder_smallHammingDistance() {
        String a = "中海达 SLAM RTK 高精度测绘设备";
        String b = "高精度测绘设备 中海达 SLAM RTK";
        long fpA = SimhashUtil.simhash(a);
        long fpB = SimhashUtil.simhash(b);
        int distance = Long.bitCount(fpA ^ fpB);
        assertTrue(distance <= 3,
                "word-reordered text should have Hamming distance <= 3, got " + distance);
    }

    @Test
    void simhash_completelyDifferentText_largeHammingDistance() {
        String a = "中海达 SLAM RTK 高精度测绘设备";
        String b = "今天天气不错适合出去玩";
        long fpA = SimhashUtil.simhash(a);
        long fpB = SimhashUtil.simhash(b);
        int distance = Long.bitCount(fpA ^ fpB);
        assertTrue(distance > 10,
                "unrelated text should have large Hamming distance, got " + distance);
    }

    @Test
    void simhash_blankText_returnsZero() {
        assertEquals(0L, SimhashUtil.simhash(""));
        assertEquals(0L, SimhashUtil.simhash("   "));
    }

    @Test
    void simhash_chinesePunctuation_splitsOnFullWidthDelimiters() {
        // 同样的 token,用空格 vs 全角逗号分隔,SimHash 应该一致
        long fpSpaced = SimhashUtil.simhash("中海达 RTK 价格");
        long fpComma = SimhashUtil.simhash("中海达，RTK，价格");
        assertEquals(0, Long.bitCount(fpSpaced ^ fpComma),
                "full-width comma must split like space");
    }

    @Test
    void simhash_onlyDelimiters_returnsZero() {
        assertEquals(0L, SimhashUtil.simhash("。。。"));
        assertEquals(0L, SimhashUtil.simhash("，；！？"));
    }
}
