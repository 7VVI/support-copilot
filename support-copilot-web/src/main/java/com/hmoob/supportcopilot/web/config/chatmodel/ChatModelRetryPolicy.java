package com.hmoob.supportcopilot.web.config.chatmodel;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 判断异常是否可重试。走 fully-qualified 类名名单 + cause 链深 5 层遍历。
 *
 * <p>Spring AI 常把底层 ResourceAccessException 包成 IllegalStateException,
 * 只看表层会误判,因此必须深因。</p>
 */
public class ChatModelRetryPolicy {

    private static final int MAX_CAUSE_DEPTH = 5;

    private final Set<String> retryableClassNames;

    public ChatModelRetryPolicy(List<String> retryableClassNames) {
        this.retryableClassNames = new HashSet<>(retryableClassNames);
    }

    public boolean isRetryable(Throwable t) {
        Throwable cur = t;
        for (int depth = 0; depth < MAX_CAUSE_DEPTH && cur != null; depth++) {
            if (matchesAny(cur)) {
                return true;
            }
            cur = cur.getCause() == cur ? null : cur.getCause();
        }
        return false;
    }

    private boolean matchesAny(Throwable t) {
        Class<?> c = t.getClass();
        while (c != null && c != Object.class) {
            if (retryableClassNames.contains(c.getName())) {
                return true;
            }
            for (Class<?> iface : c.getInterfaces()) {
                if (retryableClassNames.contains(iface.getName())) {
                    return true;
                }
            }
            c = c.getSuperclass();
        }
        return false;
    }
}
