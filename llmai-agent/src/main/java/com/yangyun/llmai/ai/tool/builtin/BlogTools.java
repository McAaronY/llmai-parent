package com.yangyun.llmai.ai.tool.builtin;

import com.yangyun.llmai.annotation.AgentTool;
import com.yangyun.llmai.ai.tool.ToolOutcome;
import org.springframework.stereotype.Component;

/**
 * 博客写作工具：供 blogAgent 使用，提供 AI 辅助写作能力。
 *
 * <p>工具本质是「提示词模板 + LLM 调用」的封装，实际生成由大模型完成，
 * 这里只负责组装专业的写作提示词并返回给模型执行。</p>
 */
@Component
public class BlogTools {

    public static final String TOOL_WRITE_BLOG = "writeBlog";
    public static final String TOOL_POLISH_TEXT = "polishText";
    public static final String TOOL_GENERATE_TITLE = "generateTitle";
    public static final String TOOL_GENERATE_SUMMARY = "generateSummary";

    /**
     * 写博客：根据主题/大纲/要求生成完整博客文章。
     */
    @AgentTool(
            name = TOOL_WRITE_BLOG,
            description = "根据用户提供的主题、大纲、关键词、目标受众等要求，生成一篇结构完整、内容充实的技术博客/文章/推文。支持指定字数、风格、SEO 关键词。返回生成的完整 Markdown 正文。",
            schema = """
            {
              "type": "object",
              "properties": {
                "topic": {
                  "type": "string",
                  "description": "博客主题/标题方向，如：Spring Boot 3 新特性实战、如何设计高并发系统"
                },
                "outline": {
                  "type": "string",
                  "description": "可选，用户提供的大纲/结构要点。不填则由模型自动构思结构"
                },
                "keywords": {
                  "type": "string",
                  "description": "可选，SEO 关键词，逗号分隔，如：Spring Boot, 高并发, 微服务"
                },
                "targetAudience": {
                  "type": "string",
                  "description": "可选，目标读者，如：后端开发者、架构师、初学者"
                },
                "wordCount": {
                  "type": "integer",
                  "description": "可选，期望字数（中文字符数），如：3000"
                },
                "style": {
                  "type": "string",
                  "description": "可选，写作风格：technical(技术深度)、practical(实战干货)、popular(科普易懂)、opinion(观点评论)。默认 technical"
                },
                "requirements": {
                  "type": "string",
                  "description": "可选，其它特殊要求，如：必须包含代码示例、对比表格、最佳实践清单"
                }
              },
              "required": ["topic"]
            }
            """,
            agents = {"blogAgent", "toolsAgent"},
            sync = true
    )
    public ToolOutcome writeBlog(String topic, String outline, String keywords,
                                  String targetAudience, Integer wordCount, String style, String requirements) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("你是资深技术博客作者。请根据以下要求写一篇高质量技术博客：\n\n");
        prompt.append("【主题】").append(topic).append("\n");
        if (outline != null && !outline.isBlank()) {
            prompt.append("【大纲】").append(outline).append("\n");
        }
        if (keywords != null && !keywords.isBlank()) {
            prompt.append("【SEO 关键词】").append(keywords).append("\n");
        }
        if (targetAudience != null && !targetAudience.isBlank()) {
            prompt.append("【目标读者】").append(targetAudience).append("\n");
        }
        if (wordCount != null && wordCount > 0) {
            prompt.append("【期望字数】约 ").append(wordCount).append(" 中文字符\n");
        }
        String effectiveStyle = style == null || style.isBlank() ? "technical" : style;
        prompt.append("【写作风格】").append(switch (effectiveStyle) {
            case "practical" -> "实战干货：重代码、重落地、重踩坑避坑";
            case "popular" -> "科普易懂：重类比、重场景、低门槛";
            case "opinion" -> "观点评论：重洞察、重对比、有态度";
            default -> "技术深度：重原理、重架构、重最佳实践";
        }).append("\n");
        if (requirements != null && !requirements.isBlank()) {
            prompt.append("【特殊要求】").append(requirements).append("\n");
        }
        prompt.append("\n【输出要求】\n");
        prompt.append("1. 标题要吸引人、含关键词、利于 SEO\n");
        prompt.append("2. 结构清晰：导语 → 正文分节 → 总结/最佳实践清单\n");
        prompt.append("3. 代码块用 ```language 标注，配合注释\n");
        prompt.append("4. 关键技术点加粗，重要结论用 > 引用块突出\n");
        prompt.append("5. 全文 Markdown 格式，直接可发布\n");
        prompt.append("6. 不要输出任何解释、元信息，只输出博客正文\n");

        return ToolOutcome.ok(prompt.toString());
    }

    /**
     * 润色文本：优化表达、修正语病、提升可读性。
     */
    @AgentTool(
            name = TOOL_POLISH_TEXT,
            description = "润色优化用户提供的文本：修正语病、提升可读性、调整语气风格、增强专业度。支持指定润色目标（如：更专业、更通俗、更简练、更生动）。返回润色后的完整文本。",
            schema = """
            {
              "type": "object",
              "properties": {
                "text": {
                  "type": "string",
                  "description": "待润色的原文"
                },
                "goal": {
                  "type": "string",
                  "description": "润色目标：professional(更专业/学术)、simple(更通俗易懂)、concise(更简练)、vivid(更生动/有画面感)、formal(更正式/商务)。默认 professional"
                },
                "preserveMeaning": {
                  "type": "boolean",
                  "description": "是否严格保持原意（true=只改表达不改含义，false=允许适度扩展/重组）。默认 true"
                },
                "context": {
                  "type": "string",
                  "description": "可选，上下文背景（如：这是技术博客的导语、这是产品介绍文案），帮助模型更精准润色"
                }
              },
              "required": ["text"]
            }
            """,
            agents = {"blogAgent", "toolsAgent"},
            sync = true
    )
    public ToolOutcome polishText(String text, String goal, Boolean preserveMeaning, String context) {
        if (text == null || text.isBlank()) {
            return ToolOutcome.terminal("错误：text 不能为空");
        }
        String effectiveGoal = goal == null || goal.isBlank() ? "professional" : goal;
        boolean keepMeaning = preserveMeaning == null || preserveMeaning;

        StringBuilder prompt = new StringBuilder();
        prompt.append("你是专业编辑。请润色以下文本：\n\n");
        prompt.append("【原文】\n").append(text).append("\n\n");
        prompt.append("【润色目标】").append(switch (effectiveGoal) {
            case "simple" -> "更通俗易懂：降低专业术语密度，用生活化类比，句子更短";
            case "concise" -> "更简练：删冗余、合并同类项、去修饰词，信息密度最大化";
            case "vivid" -> "更生动：增强画面感、用动词、加细节、有代入感";
            case "formal" -> "更正式商务：规范用语、去口语化、增权威感";
            default -> "更专业学术：术语准确、逻辑严密、引用规范、符合技术写作规范";
        }).append("\n");
        prompt.append("【保持原意】").append(keepMeaning ? "严格保持，只改表达不改含义" : "允许适度扩展/重组以达成目标").append("\n");
        if (context != null && !context.isBlank()) {
            prompt.append("【上下文】").append(context).append("\n");
        }
        prompt.append("\n【输出要求】\n");
        prompt.append("1. 只输出润色后的完整文本，不要任何解释\n");
        prompt.append("2. 保持原文的段落结构和格式\n");
        prompt.append("3. 不要添加原文没有的实质性信息\n");

        return ToolOutcome.ok(prompt.toString());
    }

    /**
     * 生成标题：根据内容/主题生成多个备选标题。
     */
    @AgentTool(
            name = TOOL_GENERATE_TITLE,
            description = "根据文章内容、主题或大纲生成多个备选标题。支持指定标题风格（吸睛/专业/提问/数字/悬念）、字数限制、是否含关键词。返回标题列表（每行一个，含简短理由）。",
            schema = """
            {
              "type": "object",
              "properties": {
                "content": {
                  "type": "string",
                  "description": "文章内容/主题/大纲，用于生成标题的素材"
                },
                "style": {
                  "type": "string",
                  "description": "标题风格：catchy(吸睛/标题党)、professional(专业/干货)、question(提问式)、numbered(数字/清单式)、suspense(悬念式)。默认 professional"
                },
                "maxLength": {
                  "type": "integer",
                  "description": "可选，单个标题最大字数。默认 30"
                },
                "count": {
                  "type": "integer",
                  "description": "可选，生成备选标题数量。默认 5"
                },
                "keywords": {
                  "type": "string",
                  "description": "可选，必须包含的关键词，逗号分隔"
                }
              },
              "required": ["content"]
            }
            """,
            agents = {"blogAgent", "toolsAgent"},
            sync = true
    )
    public ToolOutcome generateTitle(String content, String style, Integer maxLength, Integer count, String keywords) {
        if (content == null || content.isBlank()) {
            return ToolOutcome.terminal("错误：content 不能为空");
        }
        String effectiveStyle = style == null || style.isBlank() ? "professional" : style;
        int effectiveMaxLength = maxLength == null || maxLength <= 0 ? 30 : maxLength;
        int effectiveCount = count == null || count <= 0 ? 5 : Math.min(count, 10);

        StringBuilder prompt = new StringBuilder();
        prompt.append("你是标题专家。请根据以下素材生成 ").append(effectiveCount).append(" 个备选标题：\n\n");
        prompt.append("【素材】\n").append(content.length() > 2000 ? content.substring(0, 2000) + "..." : content).append("\n\n");
        prompt.append("【风格】").append(switch (effectiveStyle) {
            case "catchy" -> "吸睛/标题党：夸张、反直觉、强情绪、高点击";
            case "question" -> "提问式：用疑问句激发好奇，如\"为什么...\"、\"如何...\"";
            case "numbered" -> "数字/清单式：含具体数字，如\"5 个技巧\"、\"3 步搞定\"";
            case "suspense" -> "悬念式：留白关键信息，引发探究欲";
            default -> "专业干货：准确概括核心价值，含关键词，利于 SEO";
        }).append("\n");
        prompt.append("【长度限制】每个标题不超过 ").append(effectiveMaxLength).append(" 字\n");
        if (keywords != null && !keywords.isBlank()) {
            prompt.append("【必须包含关键词】").append(keywords).append("\n");
        }
        prompt.append("\n【输出格式】每行一个：标题 | 简短理由（如：Spring Boot 3 实战：从入门到精通 | 含核心关键词、承诺完整路径、适合初学者）\n");
        prompt.append("只输出标题列表，不要任何解释\n");

        return ToolOutcome.ok(prompt.toString());
    }

    /**
     * 生成摘要：提炼文章核心内容，生成适合 SEO/社交分享的摘要。
     */
    @AgentTool(
            name = TOOL_GENERATE_SUMMARY,
            description = "根据文章内容生成摘要/导语。支持指定摘要类型（SEO meta description/社交分享文案/技术要点清单/一句话核心观点）、字数限制。返回生成的摘要文本。",
            schema = """
            {
              "type": "object",
              "properties": {
                "content": {
                  "type": "string",
                  "description": "文章完整内容或主要段落"
                },
                "type": {
                  "type": "string",
                  "description": "摘要类型：seo(SEO meta description，150字内)、social(社交分享文案，吸引点击)、bullets(技术要点清单，3-5条)、one_liner(一句话核心观点)。默认 seo"
                },
                "maxLength": {
                  "type": "integer",
                  "description": "可选，最大字数。默认按类型决定"
                }
              },
              "required": ["content"]
            }
            """,
            agents = {"blogAgent", "toolsAgent"},
            sync = true
    )
    public ToolOutcome generateSummary(String content, String type, Integer maxLength) {
        if (content == null || content.isBlank()) {
            return ToolOutcome.terminal("错误：content 不能为空");
        }
        String effectiveType = type == null || type.isBlank() ? "seo" : type;
        int defaultMax = switch (effectiveType) {
            case "social" -> 200;
            case "bullets" -> 300;
            case "one_liner" -> 50;
            default -> 150; // seo
        };
        int effectiveMaxLength = maxLength == null || maxLength <= 0 ? defaultMax : maxLength;

        StringBuilder prompt = new StringBuilder();
        prompt.append("你是内容运营专家。请为以下文章生成摘要：\n\n");
        prompt.append("【文章内容】\n").append(content.length() > 5000 ? content.substring(0, 5000) + "..." : content).append("\n\n");
        prompt.append("【摘要类型】").append(switch (effectiveType) {
            case "social" -> "社交分享文案：有钩子、有情绪、有行动号召、适合朋友圈/推特/小红书";
            case "bullets" -> "技术要点清单：3-5 条核心结论/技巧/步骤，每条一行，便于快速浏览";
            case "one_liner" -> "一句话核心观点：极度浓缩，一眼看穿文章灵魂";
            default -> "SEO meta description：150 字内，含核心关键词，准确概括，利于搜索引擎收录";
        }).append("\n");
        prompt.append("【长度限制】不超过 ").append(effectiveMaxLength).append(" 字\n");
        prompt.append("\n【输出要求】只输出摘要正文，不要任何解释、标签、前缀\n");

        return ToolOutcome.ok(prompt.toString());
    }
}