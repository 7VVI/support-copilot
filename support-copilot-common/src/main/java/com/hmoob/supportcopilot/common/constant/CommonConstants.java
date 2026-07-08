package com.hmoob.supportcopilot.common.constant;

public final class CommonConstants {

    private CommonConstants() {}

    /** HTTP Header */
    public static final String HEADER_SESSION_ID = "X-Session-Id";

    /** 内部接口路径前缀 */
    public static final String INTERNAL_PATH_PREFIX = "/internal";

    /** Redis Key 前缀 */
    public static final String REDIS_SESSION_PREFIX = "session:";
    public static final String REDIS_SESSION_TURNS_SUFFIX = ":turns";

    /** 默认分页 */
    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;
}
