package com.yangyun.llmai.ai.memory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 语义记忆与大模型之间的「协议层」：负责把语义记忆渲染成 prompt 片段，
 * 以及把大模型回复里的语义记忆块解析回实体。
 *
 * <p>协议：要求大模型在回答正文结束后，原样附上一段被
 * {@code <semantic_memory> ... </semantic_memory>} 包裹的 JSON：</p>
 * <pre>
 * &lt;semantic_memory&gt;{"task":"查询北京天气","status":"已完成","userIntent":"想知道北京天气",
 *   "assistantSummary":"已给出北京晴 25 度","summary":"用户问北京天气，助手已答复晴 25 度",
 *   "facts":["城市=北京","天气=晴","气温=25℃"],"nextActions":[],"error":null}&lt;/semantic_memory&gt;
 * </pre>
 *
 * <p>这段内容后端会剥掉，不会展示给最终用户（需求3）。模型没照做时，
 * 由 {@link SemanticMemorySummarizer} 异步补一次（需求4）。</p>
 */
@Component
@Slf4j
public class SemanticMemoryCodec {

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
     * 需求2：把已有语义记忆连同「本轮必须回带语义记忆」的指令一起提交给大模型。
     *
     * @param semantic 当前语义记忆；为 null 表示本会话还没有语义记忆
     */
    public String renderPrompt(SemanticMemory semantic, String sessionId) {
        StringBuilder sb = new StringBuilder();
        sb.append("【语义记忆 · sessionId=").append(sessionId).append("】\n");
        if (semantic == null) {
            sb.append("本会话还没有语义记忆，本轮任务视为「开始」状态。\n");
        } else {
            sb.append(renderMemory(semantic)).append('\n');
        }
        sb.append(INSTRUCTION);
        return sb.toString();
    }

    /** 只渲染语义记忆本身（异步总结时作为「已有记忆」上下文） */
    public String renderMemory(SemanticMemory semantic) {
        StringBuilder sb = new StringBuilder();
        sb.append("当前任务：").append(textOrEmpty(semantic.getTask())).append('\n');
        sb.append("任务状态：").append(semantic.getStatus() == null
                ? TaskStatus.PROCESSING.label() : semantic.getStatus().label()).append('\n');
        if (notBlank(semantic.getUserIntent())) {
            sb.append("用户意图：").append(semantic.getUserIntent()).append('\n');
        }
        if (notBlank(semantic.getSummary())) {
            sb.append("语义摘要：").append(semantic.getSummary()).append('\n');
        }
        if (notBlank(semantic.getAssistantSummary())) {
            sb.append("助手上次回复：").append(semantic.getAssistantSummary()).append('\n');
        }
        if (!semantic.getFacts().isEmpty()) {
            sb.append("已确认事实：\n");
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

            【语义记忆协议 · 必须遵守】
            1. 上面是本会话已经确认过的语义记忆，回答时要与它保持一致：已知信息不要重复追问，
               用户换了要求就以最新一轮用户提问为准。
            2. 每次回答结束后，必须在消息最后原样附上一段「更新后的语义记忆」，格式：
               <semantic_memory>{"task":"当前任务","status":"开始|处理中|异常|已完成|未完成","userIntent":"用户本轮想达到的目的","assistantSummary":"本轮你回复的要点","summary":"把用户提问与你的回复合成一句连贯的语义描述","facts":["已确认的关键事实，如参数、数据、结论"],"nextActions":["还没做完需要继续做的事"],"error":"异常原因，没有则填 null"}</semantic_memory>
            3. status 只能按「开始 → 处理中/异常 → 已完成/未完成」流转；
               本轮就能给最终答案时填「已完成」，还要继续追问或等工具结果时填「处理中」。
            4. 标签内的内容只给系统记录，不会展示给用户；标签外的正文才是给用户的回答。
            5. 标签内只写一个 JSON，不要加 ```json 代码块、不要写注释。
            """;

    // ==================== 入口：模型回复 → 语义记忆 ====================

    /**
     * 解析大模型回复：剥掉语义记忆标签，返回「给用户的正文 + 语义记忆」。
     *
     * @param semantic 为 null 表示模型没按协议回带语义记忆（调用方需要走异步补写）
     */
    public ParsedReply parseReply(String sessionId, String agentName, String reply) {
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

        SemanticMemory parsed = parseJson(sessionId, agentName, block);
        if (parsed == null) {
            log.warn("🧩 模型回带了 {} 但内容解析失败（sessionId={}）：{}", OPEN_TAG, sessionId, abbreviate(block));
            return new ParsedReply(answer, null);
        }
        return new ParsedReply(answer, parsed);
    }

    /** 异步补写（需求4）用的整理指令：只准输出 JSON */
    public String renderSummarizePrompt(SemanticMemory current, String userQuery, String assistantReply) {
        return """
                你是「语义记忆整理器」。请阅读下面的对话，输出本轮结束后的语义记忆，用于下一轮对话延续上下文。

                %s
                本轮用户提问：
                %s

                本轮助手回复：
                %s

                要求：
                1. 只输出一个 JSON，不要任何解释文字、不要代码块围栏。
                2. JSON 字段：{"task":"当前任务","status":"开始|处理中|异常|已完成|未完成","userIntent":"用户想达到的目的","assistantSummary":"助手回复的要点","summary":"用户提问与助手回复的连贯语义描述","facts":["已确认的关键事实"],"nextActions":["还没做完的事"],"error":"异常原因或null"}
                3. status 按「开始 → 处理中/异常 → 已完成/未完成」流转；回答已经满足用户需求就填「已完成」。
                4. 语义要一致：不要编造对话里没有出现过的信息；facts 只写确定结论，控制在 %d 条以内。
                """.formatted(
                current == null ? "（本会话还没有历史语义记忆）" : renderMemory(current),
                textOrEmpty(userQuery),
                textOrEmpty(assistantReply),
                props.getMaxFacts());
    }

    /** 把大模型返回的 JSON 文本转成语义记忆实体；解析不出来返回 null */
    public SemanticMemory parseJson(String sessionId, String agentName, String jsonText) {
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
        memory.trimTo(props.getMaxFacts(), props.getMaxChars());
        if (!memory.hasContent()) {
            return null;
        }
        return memory;
    }

    /** 解析结果：给用户的正文 + 语义记忆（可能为 null） */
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

    private static boolean notBlank(String text) {
        return text != null && !text.isBlank();
    }

    private static String textOrEmpty(String text) {
        return text == null ? "" : text;
    }

    private static String abbreviate(String text) {
        if (text == null) {
            return "";
        }
        String one = text.replace('\n', ' ');
        return one.length() <= 200 ? one : one.substring(0, 200) + "...";
    }
}
