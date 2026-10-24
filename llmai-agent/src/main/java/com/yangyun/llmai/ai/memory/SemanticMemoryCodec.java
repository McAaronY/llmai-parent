package com.yangyun.llmai.ai.memory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.log.LogText;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 语义记忆与大模型之间的「协议层」。
 *
 * <p><b>提交给大模型的消息固定三条</b>（由 {@code LlmChatClient.buildMessageList} 拼装）：</p>
 * <ol>
 *   <li>{@code system} —— Agent 人设 + 技能目录 + {@link #systemInstruction 语义记忆协议指令}</li>
 *   <li>{@code assistant} —— {@link #renderHistoryMessage 本会话到目前为止的全部历史语义总结}
 *       （用户问过什么、助手答过什么，逐轮 + 累计摘要）</li>
 *   <li>{@code user} —— 用户本轮的提问</li>
 * </ol>
 *
 * <p><b>取回协议</b>：要求大模型在回答正文结束后，原样附上一段被
 * {@code <semantic_memory> ... </semantic_memory>} 包裹的 JSON：</p>
 * <pre>
 * &lt;semantic_memory&gt;{"task":"查询北京天气","status":"已完成","userIntent":"想知道北京天气",
 *   "assistantSummary":"已给出北京晴 25 度","summary":"用户先问北京天气，助手答晴 25 度；随后追问穿衣建议，助手给了三条建议",
 *   "facts":["城市=北京","天气=晴","气温=25℃"],"nextActions":[],"error":null}&lt;/semantic_memory&gt;
 * </pre>
 *
 * <p>这段内容后端会剥掉，不展示给最终用户（需求3）；解析出来后由
 * {@link SemanticMemory#accumulateFrom} <b>累加</b>到会话记忆里（不是整条替换），
 * 所以即使模型只总结了本轮，历史也不会丢。模型没照做时由
 * {@link SemanticMemorySummarizer} 异步补一次（需求4），异步也没产出时系统直接按原文落一条逐轮要点。</p>
 */
@Component
// @Slf4j (临时禁用 Lombok，手动声明 log)
public class SemanticMemoryCodec {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(SemanticMemoryCodec.class);

    public static final String OPEN_TAG = "<semantic_memory>";
    public static final String CLOSE_TAG = "</semantic_memory>";

    private final ObjectMapper objectMapper;
    private final SemanticMemoryProperties props;

    public SemanticMemoryCodec(ObjectMapper objectMapper, SemanticMemoryProperties props) {
        this.objectMapper = objectMapper;
        this.props = props;
    }

    // ==================== 出口：语义记忆 → prompt ====================

    /**
     * 拼进 system 消息的协议指令（需求2/需求3）：告诉模型消息结构、以及必须回带累计语义记忆。
     */
    public String systemInstruction(String sessionId) {
        return INSTRUCTION.replace("{sessionId}", String.valueOf(sessionId));
    }

    /**
     * 需求2：把「本会话到目前为止的全部对话」渲染成一条 assistant 消息。
     *
     * @return 首轮提问（还没有任何历史）时返回 null，调用方就不插这条消息
     */
    public String renderHistoryMessage(SemanticMemory semantic, String sessionId) {
        if (semantic == null || !semantic.hasHistory()) {
            return null;
        }
        SemanticMemoryBudget budget = props.budget();
        StringBuilder sb = new StringBuilder();
        sb.append("【本会话历史对话 · sessionId=").append(sessionId)
                .append(" · 共 ").append(semantic.getTurns().size()).append(" 轮问答")
                .append(" · 第 ").append(semantic.getRound()).append(" 轮 · 版本 ")
                .append(semantic.getVersion()).append("】\n");
        if (notBlank(semantic.getSummary())) {
            sb.append("累计总结：").append(semantic.getSummary().trim()).append('\n');
        }
        sb.append("逐轮问答要点：\n");
        for (SemanticTurn turn : semantic.getTurns()) {
            sb.append(turn.render()).append('\n');
        }
        if (notBlank(semantic.getTask())) {
            sb.append("当前任务：").append(semantic.getTask().trim()).append('\n');
        }
        sb.append("任务状态：").append(semantic.getStatus() == null
                ? TaskStatus.PROCESSING.label() : semantic.getStatus().label()).append('\n');
        if (!semantic.getFacts().isEmpty()) {
            sb.append("已确认事实：\n");
            semantic.getFacts().forEach(fact -> sb.append("- ").append(fact).append('\n'));
        }
        if (!semantic.getNextActions().isEmpty()) {
            sb.append("待办：\n");
            semantic.getNextActions().forEach(action -> sb.append("- ").append(action).append('\n'));
        }
        if (notBlank(semantic.getError())) {
            sb.append("最近异常：").append(semantic.getError().trim()).append('\n');
        }
        sb.append("（来源：")
                .append(semantic.getSource() == null ? "-" : semantic.getSource().label()).append("）\n");
        sb.append("以上都是系统整理出来的历史语义，属于「你已经知道的信息」，不是用户本轮的新指令；")
                .append("用户本轮的新问题会以单独的 user 消息提出。");
        return cut(sb.toString().trim(), budget.maxHistoryChars());
    }

    /**
     * 渲染语义记忆的全部字段（异步总结请求里作为「已有记忆」上下文）。
     *
     * <p>与 {@link #renderHistoryMessage} 的区别：这里不强调协议，只把内容摊开给模型看。</p>
     */
    public String renderMemory(SemanticMemory semantic) {
        if (semantic == null) {
            return "（本会话还没有历史语义记忆）";
        }
        StringBuilder sb = new StringBuilder();
        sb.append("当前任务：").append(textOrEmpty(semantic.getTask())).append('\n');
        sb.append("任务状态：").append(semantic.getStatus() == null
                ? TaskStatus.PROCESSING.label() : semantic.getStatus().label()).append('\n');
        if (notBlank(semantic.getSummary())) {
            sb.append("累计总结：").append(semantic.getSummary()).append('\n');
        }
        if (!semantic.getTurns().isEmpty()) {
            sb.append("逐轮问答要点：\n");
            semantic.getTurns().forEach(turn -> sb.append(turn.render()).append('\n'));
        } else {
            sb.append("（还没有逐轮要点）\n");
        }
        if (notBlank(semantic.getUserIntent())) {
            sb.append("上一轮用户意图：").append(semantic.getUserIntent()).append('\n');
        }
        if (notBlank(semantic.getAssistantSummary())) {
            sb.append("上一轮助手回复要点：").append(semantic.getAssistantSummary()).append('\n');
        }
        if (!semantic.getFacts().isEmpty()) {
            sb.append("已确认事实（累计）：\n");
            semantic.getFacts().forEach(fact -> sb.append("- ").append(fact).append('\n'));
        }
        if (!semantic.getNextActions().isEmpty()) {
            sb.append("待办：\n");
            semantic.getNextActions().forEach(action -> sb.append("- ").append(action).append('\n'));
        }
        if (notBlank(semantic.getError())) {
            sb.append("最近异常：").append(semantic.getError()).append('\n');
        }
        sb.append("（第 ").append(semantic.getRound()).append(" 轮 / 版本 ")
                .append(semantic.getVersion()).append("，来源：")
                .append(semantic.getSource() == null ? "-" : semantic.getSource().label()).append("）");
        return sb.toString();
    }

    private static final String INSTRUCTION = """

            【语义记忆协议 · sessionId={sessionId} · 必须遵守】
            1. 每次请求的消息顺序固定为三条：
               system = 你的人设与规则；
               assistant = 本会话到目前为止的全部历史对话（用户问过什么、你答过什么，系统已整理好）；
               user = 用户本轮的新提问。
            2. 回答必须与 assistant 里的历史保持一致：已经确认过的参数不要重复追问；
               用户换了要求时，以本轮 user 提问为准。
            3. 每次回答结束后，必须在消息最后原样附上一段「更新后的语义记忆」，格式：
               <semantic_memory>{"task":"当前任务","status":"开始|处理中|异常|已完成|未完成","userIntent":"用户本轮想达到的目的","assistantSummary":"本轮你回复的要点","summary":"整场对话的累计总结：在 assistant 历史总结的基础上追加本轮后重写一遍","facts":["到目前为止全部已确认的关键事实，如参数、数据、结论"],"nextActions":["还没做完需要继续做的事"],"error":"异常原因，没有则填 null"}</semantic_memory>
            4. 累计语义由系统自动合并，你只要保证：
               - userIntent、assistantSummary 只写本轮；
               - summary 必须覆盖整场对话（含以前所有轮次），绝不能只写本轮、也不能删掉以前的内容；
               - facts 写全部已确认事实（系统会去重累加）。
            5. status 只能按「开始 → 处理中/异常 → 已完成/未完成」流转；
               本轮就能给最终答案时填「已完成」，还要继续追问或等工具结果时填「处理中」。
            6. 标签外的正文才是给用户的回答：<semantic_memory> 块不能代替正文，
               必须先完整回答用户的问题，再在消息最后附上语义记忆块（只输出标签块、不写正文是错误的）。
            7. 标签内的内容只给系统记录，不会展示给用户。
            8. 标签内只写一个 JSON，不要加 ```json 代码块、不要写注释。
            """;

    // ==================== 入口：模型回复 → 语义记忆 ====================

    /**
     * 解析大模型回复：剥掉语义记忆标签，返回「给用户的正文 + 本轮语义记忆」。
     *
     * @param round 本轮提问的轮号（逐轮要点按它归位，同一轮只保留一条）
     * @return semantic 为 null 表示模型没按协议回带语义记忆（调用方需要走异步补写）
     */
    public ParsedReply parseReply(String sessionId, String agentName, int round, String reply) {
        if (reply == null || reply.isBlank()) {
            return new ParsedReply("", null);
        }
        int from = indexOfTag(reply, true);
        if (from < 0) {
            return new ParsedReply(reply.trim(), null);
        }
        int contentStart = from + OPEN_TAG.length();
        int end = reply.indexOf(CLOSE_TAG, contentStart);
        String block = end < 0 ? reply.substring(contentStart) : reply.substring(contentStart, end);
        String answer = stripAllTags(reply).trim();

        SemanticMemory parsed = parseJson(sessionId, agentName, round, block);
        if (parsed == null) {
            log.warn("🧩 模型回带了 {} 但内容解析失败（sessionId={}）：{}", OPEN_TAG, sessionId, abbreviate(block));
            return new ParsedReply(answer, null);
        }
        return new ParsedReply(answer, parsed);
    }

    /** 异步补写（需求4）用的整理指令：只准输出 JSON，且必须输出累计总结 */
    public String renderSummarizePrompt(SemanticMemory current, int round,
                                        String userQuery, String assistantReply) {
        return """
                你是「语义记忆整理器」。下面给出本会话已有的累计语义记忆，以及刚刚结束的这一轮问答，
                请把本轮并入累计语义记忆，输出一个 JSON（用于下一轮对话延续上下文）。

                %s

                第 %d 轮用户提问：
                %s

                第 %d 轮助手回复：
                %s

                要求：
                1. 只输出一个 JSON，不要任何解释文字、不要代码块围栏。
                2. JSON 字段：{"task":"当前任务","status":"开始|处理中|异常|已完成|未完成","userIntent":"本轮用户想达到的目的","assistantSummary":"本轮助手回复的要点","summary":"整场对话的累计总结","facts":["到目前为止全部已确认的关键事实"],"nextActions":["还没做完的事"],"error":"异常原因或null"}
                3. summary 必须是累计的：在上面「累计总结」的基础上追加本轮（用户问了什么、助手答了什么），
                   再通顺地重写成一段话；以前轮次的内容一句都不能丢，不能只写本轮。
                4. userIntent、assistantSummary 只写本轮；facts 写全部已确认事实，控制在 %d 条以内。
                5. status 按「开始 → 处理中/异常 → 已完成/未完成」流转；回答已经满足用户需求就填「已完成」。
                6. 语义要一致：不要编造对话里没有出现过的信息。
                """.formatted(
                renderMemory(current),
                round, textOrEmpty(userQuery),
                round, textOrEmpty(assistantReply),
                props.getMaxFacts());
    }

    /**
     * 正文兜底：模型只回带了 {@code <semantic_memory>} 块、标签外没写正文时，
     * 用本轮的语义记忆（助手回复要点 + 已确认事实）组织一段给用户看的回答。
     *
     * @return 兜底回答；本轮没有任何可用语义时返回空串（由上层决定提示语）
     */
    public String renderAnswerFallback(SemanticMemory semantic) {
        if (semantic == null) {
            return "";
        }
        // 只拿本轮的要点，避免把上一轮的回答当成本轮结果输出给用户
        SemanticTurn turn = semantic.turnFor(semantic.getRound());
        String head = turn != null && notBlank(turn.assistant())
                ? turn.assistant().trim() : textOrEmpty(semantic.getAssistantSummary()).trim();
        List<String> facts = semantic.getFacts();
        if (head.isBlank() && facts.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(head.isBlank() ? "本轮已确认的信息：" : head);
        if (!facts.isEmpty()) {
            facts.forEach(fact -> sb.append("\n- ").append(fact));
        }
        return sb.toString().trim();
    }

    /** 把大模型返回的 JSON 文本转成语义记忆实体；解析不出来返回 null */
    public SemanticMemory parseJson(String sessionId, String agentName, int round, String jsonText) {
        JsonNode node = readJson(jsonText);
        if (node == null) {
            return null;
        }
        if (node.isArray() && !node.isEmpty()) {
            node = node.get(0);
        }
        // 容忍模型把 JSON 再包一层：{"semantic_memory":{...}}
        if (node.isObject() && node.hasNonNull("semantic_memory")) {
            node = node.path("semantic_memory");
        }
        if (!node.isObject()) {
            return null;
        }

        SemanticMemory memory = new SemanticMemory(sessionId, agentName);
        memory.setRound(round);
        memory.setTask(firstText(node, "task", "当前任务", "title"));
        memory.setUserIntent(firstText(node, "userIntent", "user_intent", "intent", "用户意图"));
        memory.setAssistantSummary(firstText(node, "assistantSummary", "assistant_summary", "reply",
                "assistantReply", "助手回复"));
        memory.setSummary(firstText(node, "summary", "语义摘要", "content"));
        memory.setError(firstText(node, "error", "lastError", "异常", "异常原因"));
        memory.setFacts(stringList(node, "facts", "keyFacts", "事实", "已确认事实"));
        memory.setNextActions(stringList(node, "nextActions", "next_actions", "todo", "待办", "下一步"));
        TaskStatus status = TaskStatus.parseOr(firstText(node, "status", "状态", "任务状态"),
                TaskStatus.PROCESSING, sessionId);
        memory.setStatus(status);
        memory.setSource(SemanticMemorySource.MODEL_IN_REPLY);
        // 「异常」状态必须带上异常原因；没有 error 字段但状态是异常时，用 summary 兜底
        if (status == TaskStatus.EXCEPTION && !notBlank(memory.getError())) {
            memory.setError(notBlank(memory.getSummary()) ? memory.getSummary() : "模型报告任务异常，未给出原因");
        }
        memory.applyBudget(props.budget());
        if (!memory.hasContent()) {
            return null;
        }
        return memory;
    }

    /**
     * 模型没提炼本轮语义时，用本轮原文兜底，保证「逐轮要点」一定不缺。
     *
     * <p>典型场景：模型回带了 JSON 但 userIntent/assistantSummary 是空的；
     * 或者模型完全没按协议走、异步补写也没产出。</p>
     *
     * @param round 本轮轮号
     * @return 兜底出来的语义记忆（source=SYSTEM，逐轮要点由 userQuery/assistantReply 原文压缩而来）
     */
    public SemanticMemory fallbackMemory(String sessionId, String agentName, int round,
                                         String userQuery, String assistantReply) {
        SemanticMemory memory = new SemanticMemory(sessionId, agentName);
        memory.setRound(round);
        memory.setUserIntent(brief(userQuery, props.getMaxChars()));
        memory.setAssistantSummary(brief(assistantReply, props.getMaxChars()));
        memory.setTask(brief(userQuery, props.getMaxChars()));
        memory.setStatus(TaskStatus.PROCESSING);
        memory.setSource(SemanticMemorySource.SYSTEM);
        memory.applyBudget(props.budget());
        return memory;
    }

    /**
     * 本轮要点缺内容时用原文补齐（模型回带了记忆但没写 userIntent / assistantSummary 的情况）。
     *
     * @return 是否改动过字段（改动过需要重新落库）
     */
    public boolean backfillRound(SemanticMemory memory, String userQuery, String assistantReply) {
        if (memory == null) {
            return false;
        }
        boolean changed = false;
        if (!notBlank(memory.getUserIntent()) && notBlank(userQuery)) {
            memory.setUserIntent(brief(userQuery, props.getMaxChars()));
            changed = true;
        }
        if (!notBlank(memory.getAssistantSummary()) && notBlank(assistantReply)) {
            memory.setAssistantSummary(brief(assistantReply, props.getMaxChars()));
            changed = true;
        }
        return changed;
    }

    /** 解析结果：给用户的正文 + 本轮语义记忆（可能为 null） */
    public record ParsedReply(String answer, SemanticMemory semantic) {
        public boolean updated() {
            return semantic != null;
        }
    }

    // ==================== 内部工具 ====================

    private int indexOfTag(String text, boolean openTag) {
        return text.toLowerCase().indexOf((openTag ? OPEN_TAG : CLOSE_TAG).toLowerCase());
    }

    /** 去掉所有语义记忆块（容忍模型把标签写在正文中间、或漏了闭合标签） */
    private String stripAllTags(String reply) {
        String lower = reply.toLowerCase();
        int open = lower.indexOf(OPEN_TAG.toLowerCase());
        if (open < 0) {
            return reply;
        }
        StringBuilder sb = new StringBuilder(reply.substring(0, open));
        int close = lower.indexOf(CLOSE_TAG.toLowerCase(), open);
        if (close >= 0) {
            sb.append(stripAllTags(reply.substring(close + CLOSE_TAG.length())));
        }
        return sb.toString();
    }

    /** 容忍 ```json 围栏、前后解释文字：先直接解析，失败再截取第一个 { 到最后一个 } */
    private JsonNode readJson(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String text = raw.trim();
        JsonNode node = tryRead(text);
        if (node != null) {
            return node;
        }
        int brace = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (brace >= 0 && end > brace) {
            return tryRead(text.substring(brace, end + 1));
        }
        return null;
    }

    private JsonNode tryRead(String json) {
        try {
            JsonNode node = objectMapper.readTree(json);
            return node == null || node.isNull() ? null : node;
        } catch (Exception e) {
            return null;
        }
    }

    private JsonNode nodeAt(JsonNode root, String path) {
        if (path == null) {
            return null;
        }
        JsonNode node = root.path(path);
        return node.isMissingNode() || node.isNull() ? null : node;
    }

    private String firstText(JsonNode root, String... keys) {
        for (String key : keys) {
            JsonNode node = nodeAt(root, key);
            if (node != null && node.isValueNode()) {
                String value = node.asText().trim();
                if (!value.isEmpty() && !"null".equalsIgnoreCase(value)) {
                    return value;
                }
            }
        }
        return null;
    }

    private List<String> stringList(JsonNode root, String... keys) {
        List<String> list = new ArrayList<>();
        for (String key : keys) {
            JsonNode node = nodeAt(root, key);
            if (node == null) {
                continue;
            }
            if (node.isArray()) {
                node.forEach(item -> {
                    String value = item.isValueNode() ? item.asText().trim() : item.toString();
                    if (!value.isEmpty()) {
                        list.add(value);
                    }
                });
            } else if (node.isTextual() && !node.asText().isBlank()) {
                list.add(node.asText().trim());
            }
            if (!list.isEmpty()) {
                break;
            }
        }
        return list;
    }

    /** 把一段原文压成一句话（去换行、限长度），用于兜底的逐轮要点 */
    private static String brief(String text, int maxChars) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String one = text.replaceAll("\\s+", " ").trim();
        return one.length() <= maxChars ? one : one.substring(0, maxChars) + "...";
    }

    private static boolean notBlank(String text) {
        return text != null && !text.isBlank();
    }

    private static String textOrEmpty(String text) {
        return text == null ? "" : text;
    }

    private static String cut(String text, int maxChars) {
        if (text == null || maxChars <= 0 || text.length() <= maxChars) {
            return text;
        }
        return text.substring(0, maxChars) + "...";
    }

    private static String abbreviate(String text) {
        // 日志专用：不再任意截断（长度上限统一由 llm.log.max-payload-chars 控制，dev=0 即全量）
        return LogText.cut(text == null ? "" : text.replace('\n', ' '), 200);
    }
}
