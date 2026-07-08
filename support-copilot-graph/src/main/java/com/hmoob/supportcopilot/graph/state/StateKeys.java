package com.hmoob.supportcopilot.graph.state;

public final class StateKeys {

    private StateKeys() {}

    public static final String SESSION_ID = "sessionId";
    public static final String USER_QUERY = "userQuery";
    public static final String INTENT_RESULT = "intentResult";
    public static final String CLARIFY_QUESTION = "clarifyQuestion";
    public static final String RAG_CONTEXT = "ragContext";
    public static final String WEB_CONTEXT = "webContext";
    public static final String DRAFT_ANSWER = "draftAnswer";
    public static final String FINAL_ANSWER = "finalAnswer";
    public static final String FINAL_LAYER = "finalLayer";
    public static final String NEED_USER_RESPONSE = "needUserResponse";
    public static final String REFLECTION_SCORE = "reflectionScore";
    public static final String REFLECTION_FEEDBACK = "reflectionFeedback";
    public static final String REFLECTION_NEEDS_REWRITE = "reflectionNeedsRewrite";
    public static final String REWRITTEN_QUERY = "rewrittenQuery";
    public static final String REWRITTEN_QUERIES = "rewrittenQueries";
    public static final String RETRY_COUNT = "retryCount";
}
