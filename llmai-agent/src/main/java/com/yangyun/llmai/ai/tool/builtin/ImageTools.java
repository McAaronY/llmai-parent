package com.yangyun.llmai.ai.tool.builtin;

import com.fasterxml.jackson.databind.JsonNode;
import com.yangyun.llmai.ai.client.ModelNames;
import com.yangyun.llmai.ai.config.AgentConfigProperties;
import com.yangyun.llmai.ai.config.HttpToolProperties;
import com.yangyun.llmai.ai.config.ImageToolProperties;
import com.yangyun.llmai.ai.tool.ToolOutcome;
import com.yangyun.llmai.annotation.AgentTool;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 图片生成工具（functionCall {@code generateImage} / {@code generateImageFromImage}）。
 *
 * <p>两条链路：</p>
 * <ul>
 *   <li><b>文生图</b>：用户一句话描述 → 出图；</li>
 *   <li><b>图生图</b>：再带一张参考图（{@code POST /ai/chat} 上传的文件，或上一轮生成的图）→ 出图。
 *       参考图在本机时转成 data URL 提交（供应商读不到我们的磁盘），是网络地址时原样交给供应商。</li>
 * </ul>
 *
 * <p>产物统一落到 {@code llm.image.save-dir}，回喂给模型的是一段带 Markdown 图片链接的文案，
 * 由模型原样转述给用户，前端拿到 {@code /api/ai/images/xxx.png} 直接 {@code <img>} 就能显示。</p>
 *
 * <p><b>模型名</b>：出图用的是 {@code llm.image.model} 里的真实模型，但本工具产生的每一句文案
 * 只写「YYL 模型」（需求3），真名只进服务端日志。这里刻意不复用 {@code ModelNames.mask()}
 * 之外的写法，是为了让「对外名字」只有一个来源。</p>
 */
//  (临时禁用 Lombok，手动声明 log)
@Component("imageTools")
public class ImageTools {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(ImageTools.class);

    public static final String TOOL_GENERATE = "generateImage";
    public static final String TOOL_GENERATE_FROM_IMAGE = "generateImageFromImage";

    /** 参考图支持的扩展名（其它类型直接拒：既省流量，也避免把 pdf/zip 当图片发过去） */
    private static final Set<String> IMAGE_EXTENSIONS = Set.of("png", "jpg", "jpeg", "webp");
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmssSSS");
    /** 文件名后缀的随机部分（同一个类共用一个随机源） */
    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();

    private final ImageToolProperties props;
    private final AgentConfigProperties agentProps;
    private final ImageGateway gateway;
    /** 复用 HTTP 工具的 SSRF 规则：模型可以自由拼 URL，这里挡掉本机/内网/元数据地址 */
    private final HttpUrlGuard urlGuard;
    private final HttpToolProperties httpToolProperties;

    public ImageTools(ImageToolProperties props, AgentConfigProperties agentProps,
                      ImageGateway gateway, HttpToolProperties httpToolProperties) {
        this.props = props;
        this.agentProps = agentProps;
        this.gateway = gateway;
        this.httpToolProperties = httpToolProperties;
        this.urlGuard = new HttpUrlGuard(httpToolProperties);
        log.info("🖼️ 图片生成工具就绪: 开关={} 出图模型={} 目录={} 单张上限={}MB 尺寸={}",
                props.isEnabled(), props.getModel().isBlank() ? "(未配置)" : "<内部名>",
                props.getSaveDir(), props.getMaxImageBytes() / 1024 / 1024, props.getAllowedSizes());
    }

    // ==================== functionCall 入口 ====================

    @AgentTool(name = TOOL_GENERATE,
            description = "按文字描述生成图片（文生图）。prompt 用中文或英文写清楚「画什么 + 风格」，"
                    + "size 不填就用默认尺寸，只能取固定几档（写错会要求你改回来）；n 是张数（默认 1）。"
                    + "成功时返回值里带 Markdown 图片链接，必须在回答里原样带上，不要改成纯文本或自己编造地址。"
                    + "失败时按返回值说明原因，不要反复换词重试。",
            schema = """
                    {
                      "type": "object",
                      "properties": {
                        "prompt": {
                          "type": "string",
                          "description": "画面描述：主体 + 场景 + 风格 + 构图，例如「一只柴犬戴着宇航员头盔，深蓝星空背景，扁平插画风格」"
                        },
                        "size": {
                          "type": "string",
                          "description": "图片尺寸，只能填 512x512 / 1024x1024 / 1024x1536 / 1536x1024 / 768x1024 / 1024x768（竖版海报用 1024x1536）"
                        },
                        "n": {
                          "type": "integer",
                          "description": "生成几张，默认 1，最多 2"
                        }
                      },
                      "required": ["prompt"]
                    }
                    """,
            agents = {"imageAgent", "blogAgent", "toolsAgent"},  // 图片助手出图 + 博客配图
            sync = true,              // 出图几十秒，同步跑在当前线程，不占工具线程池
            cacheable = false)        // 按张计费 + 每次结果都不同，绝不能复用上一次的结果
    public ToolOutcome generateImage(String prompt, String size, Integer n) {
        return generate(prompt, size, n, List.of());
    }

    @AgentTool(name = TOOL_GENERATE_FROM_IMAGE,
            description = "以一张参考图为基础生成新图片（图生图），用于改风格、改背景、把上传的图重绘。"
                    + "参考图二选一：imageUrl 填公网图片地址；filePath 填之前通过 /ai/chat 上传或本工具生成的图片路径"
                    + "（形如 ai_chat_files/xxx.png 或 ai_image_files/xxx.png）。"
                    + "prompt 写清楚「要在参考图基础上改成什么」。"
                    + "用户只想聊天、没提到要改图时不要调本工具。",
            schema = """
                    {
                      "type": "object",
                      "properties": {
                        "prompt": {
                          "type": "string",
                          "description": "改动要求 + 目标画面描述，例如「保留这只柴犬的姿势，把背景换成赛博朋克夜景，写实风格」"
                        },
                        "imageUrl": {
                          "type": "string",
                          "description": "参考图的公网 http(s) 地址；与 filePath 二选一"
                        },
                        "filePath": {
                          "type": "string",
                          "description": "本机图片路径：用户上传到 ai_chat_files 的文件、或上一轮生成到 ai_image_files 的图片（必须是这两个目录内的相对路径）；与 imageUrl 二选一"
                        },
                        "size": {
                          "type": "string",
                          "description": "图片尺寸，同 generateImage；不填按默认值"
                        }
                      },
                      "required": ["prompt"]
                    }
                    """,
            agents = {"imageAgent", "blogAgent", "toolsAgent"},
            sync = true,
            cacheable = false)
    public ToolOutcome generateImageFromImage(String prompt, String imageUrl, String filePath, String size) {
        String url = trimToNull(imageUrl);
        String local = trimToNull(filePath);

        if (url == null && local == null) {
            return ToolOutcome.error("【请补全参数】图生图必须带一张参考图："
                    + "用户如果已经上传过图片，请把上传信息里的「本地路径」填进 filePath；"
                    + "如果是网络图片，把地址填进 imageUrl。两者二选一，不要都不填。");
        }

        // OpenAI 官方形态：参考图以文件字节提交给 /images/edits（multipart）
        if (props.isEditsMultipart()) {
            RefResult ref = resolveReferenceForEdits(url, local);
            return ref.error() != null ? ref.error() : generateImageEdits(prompt, size, ref.reference());
        }

        // 默认形态：参考图（URL 或 data URL）塞进 /images/generations 的 image 数组
        List<String> references = new ArrayList<>();
        if (url != null) {
            String reject = rejectRemoteUrl(url);
            if (reject != null) {
                return ToolOutcome.terminal(reject);
            }
            references.add(url);
        }
        if (local != null) {
            ToolOutcome loaded = readLocalImageAsDataUrl(local);
            if (loaded.error()) {
                return loaded;
            }
            references.add(loaded.text());
        }
        return generate(prompt, size, 1, references);
    }

    // ==================== 主流程 ====================

    /** 前置校验结果：{@code error != null} 表示直接把它返回给模型/用户 */
    private Prepared prepare(String prompt, String size, Integer n) {
        if (!props.isEnabled()) {
            log.warn("🖼️ 出图被开关拦下（llm.image.enabled=false）");
            return new Prepared(ToolOutcome.terminal("图片生成功能现在没有开启。请直接告诉用户「当前不能出图」，"
                    + "可以让他先把想要的画面描述发过来，等开启后再画。不要重复调用本工具。"), null, null, null, 1);
        }
        String realModel = props.getModel() == null ? "" : props.getModel().trim();
        String url = props.resolveEndpointUrl(agentProps.getBaseUrl());
        if (realModel.isEmpty() || url.isEmpty()) {
            log.warn("🖼️ 出图未配置完整: 模型={} 地址={}", realModel.isEmpty() ? "空" : "已配",
                    url.isEmpty() ? "空" : "已配");
            return new Prepared(ToolOutcome.terminal("图片生成还没配置好（服务端没有设置出图模型与地址）。"
                    + "请把「现在还不能出图，需要管理员配置出图模型」这句话告诉用户，不要重复调用本工具。"), null, null, null, 1);
        }
        String text = prompt == null ? "" : prompt.trim();
        if (text.isEmpty()) {
            return new Prepared(ToolOutcome.error("【请补全参数】prompt 不能为空，请填写具体画面描述（主体+场景+风格）。"), null, null, null, 1);
        }
        if (text.length() > props.getMaxPromptChars()) {
            return new Prepared(ToolOutcome.error("提示词太长（" + text.length() + " 字，上限 " + props.getMaxPromptChars()
                    + " 字）。请把画面描述精简到上限以内再调一次，不要整篇文档原样塞进来。"), null, null, null, 1);
        }
        String pickedSize = resolveSize(size);
        if (pickedSize == null) {
            return new Prepared(ToolOutcome.error("尺寸 " + size + " 不支持。请从这些里选一个再调："
                    + String.join(", ", props.getAllowedSizes()) + "（默认 " + props.getDefaultSize() + "）"), null, null, null, 1);
        }
        int count = resolveCount(n);
        return new Prepared(null, realModel, url, pickedSize, count);
    }

    private record Prepared(ToolOutcome error, String realModel, String url, String size, int count) {}

    /** 参考图（图生图 multipart 需要的是字节，而不是 URL） */
    private record Reference(byte[] bytes, String mime, String fileName) {}

    /** 文生图 / 图生图（JSON image 数组）共用这条链路 */
    private ToolOutcome generate(String prompt, String size, Integer n, List<String> references) {
        Prepared prep = prepare(prompt, size, n);
        if (prep.error() != null) {
            return prep.error();
        }
        String text = prompt == null ? "" : prompt.trim();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", prep.realModel());
        body.put("prompt", text);
        body.put("n", prep.count());
        body.put("size", prep.size());
        if (props.getResponseFormat() != null && !props.getResponseFormat().isBlank()) {
            body.put("response_format", props.getResponseFormat().trim());
        }
        if (!references.isEmpty() && props.getReferenceImageField() != null
                && !props.getReferenceImageField().isBlank()) {
            body.put(props.getReferenceImageField().trim(),
                    props.isReferenceImageAsArray() ? references : references.get(0));
        }
        log.info("🖼️ 出图请求: model={} size={} n={} 参考图={} prompt={}",
                prep.realModel(), prep.size(), prep.count(), references.size(),
                text.length() <= 80 ? text : text.substring(0, 80) + "…");
        return postJsonAndFinish(prep.url(), body);
    }

    /** 图生图走 multipart /images/edits（OpenAI 官方形态）时的链路 */
    private ToolOutcome generateImageEdits(String prompt, String size, Reference reference) {
        Prepared prep = prepare(prompt, size, 1);
        if (prep.error() != null) {
            return prep.error();
        }
        String url = props.resolveEditsEndpointUrl(agentProps.getBaseUrl());
        if (url.isEmpty()) {
            return ToolOutcome.terminal("图片生成还没配置好（缺少出图地址）。请让用户稍后再说，不要重复调用本工具。");
        }
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("model", prep.realModel());
        fields.put("prompt", prompt == null ? "" : prompt.trim());
        fields.put("n", 1);
        fields.put("size", prep.size());
        if (props.getResponseFormat() != null && !props.getResponseFormat().isBlank()) {
            fields.put("response_format", props.getResponseFormat().trim());
        }
        log.info("🖼️ 出图请求(edits): model={} size={} 参考图={}字节 mime={}",
                prep.realModel(), prep.size(), reference.bytes().length, reference.mime());
        try {
            return finish(gateway.postMultipart(url, props.resolveApiKey(agentProps.getApiKey()),
                    fields, reference.bytes(), reference.fileName(), reference.mime()));
        } catch (ImageGateway.ImageGatewayException e) {
            log.error("🖼️ 出图(edits)服务返回错误: {}", e.getMessage());
            return classifyGatewayError(e);
        } catch (Exception e) {
            log.error("🖼️ 出图(edits)请求异常: {}", e.toString(), e);
            return ToolOutcome.error("出图这次没成功（" + safeReason(e) + "）。请让用户稍后再试一次，不要立刻换参数重调。");
        }
    }

    /** JSON 出图：发请求 + 错误归类 */
    private ToolOutcome postJsonAndFinish(String url, Map<String, Object> body) {
        try {
            return finish(gateway.postJson(url, props.resolveApiKey(agentProps.getApiKey()), body));
        } catch (ImageGateway.ImageGatewayException e) {
            log.error("🖼️ 出图服务返回错误: {}", e.getMessage());
            return classifyGatewayError(e);
        } catch (IOException | RuntimeException e) {
            log.error("🖼️ 出图请求发不出去: {}", e.toString());
            return ToolOutcome.error("连不上出图服务（" + safeReason(e) + "）。请让用户稍后再试一次，"
                    + "不要立刻换参数重调。");
        } catch (Exception e) {
            log.error("🖼️ 出图请求异常: {}", e.toString(), e);
            return ToolOutcome.error("出图这次没成功（" + safeReason(e) + "）。请让用户稍后再试一次，"
                    + "不要立刻换参数重调。");
        }
    }

    private ToolOutcome classifyGatewayError(ImageGateway.ImageGatewayException e) {
        return e.retryable()
                ? ToolOutcome.error("出图服务这次没响应好（" + safeReason(e) + "）。可以稍等重试一次；"
                + "还失败就把原因如实告诉用户，不要换词硬试。")
                : ToolOutcome.terminal("出图服务拒绝了这个请求（" + safeReason(e) + "）。"
                + "请把原因告诉用户；如果是内容审核类提示，请让用户换一种描述。");
    }

    /** 解析响应 → 落盘 → 组织给用户的文案（JSON 与 multipart 两条链路共用） */
    private ToolOutcome finish(JsonNode response) {
        List<String> links = new ArrayList<>();
        List<String> files = new ArrayList<>();
        try {
            for (JsonNode item : imageItems(response)) {
                String remoteUrl = firstNonBlank(item.path("url").asText(""),
                        item.path("image_url").asText(""));
                String b64 = item.path("b64_json").asText("");
                if (!b64.isBlank()) {
                    byte[] bytes = Base64.getDecoder().decode(b64.replace("\n", "").replace("\r", ""));
                    String fileName = writeImage(bytes, "png");
                    files.add(fileName);
                    links.add(publicUrl(fileName));
                } else if (!remoteUrl.isBlank()) {
                    String fileName = tryPersistRemote(remoteUrl);
                    if (fileName != null) {
                        files.add(fileName);
                        links.add(publicUrl(fileName));
                    } else {
                        links.add(remoteUrl);   // 存不下来就把外链给用户，至少图还在
                    }
                }
            }
        } catch (Exception e) {
            log.error("🖼️ 出图结果保存失败: {}", e.toString(), e);
            return ToolOutcome.error("图片生成了但保存失败（" + safeReason(e) + "）。"
                    + "请告诉用户稍后重试，不要重复调用本工具。");
        }

        if (links.isEmpty()) {
            log.warn("🖼️ 出图响应里没有图片数据: {}", response == null ? "null" : response.toString());
            return ToolOutcome.terminal("出图服务没有返回图片（可能是内容被审核拦下，或这次没画出来）。"
                    + "请把这句话转告用户，并请他换一种画面描述。");
        }

        StringBuilder sb = new StringBuilder();
        sb.append("【图片已生成】共 ").append(links.size()).append(" 张（模型：")
                .append(ModelNames.PUBLIC_MODEL).append("）。\n");
        for (int i = 0; i < links.size(); i++) {
            sb.append(i + 1).append(". ![" ).append(ModelNames.PUBLIC_MODEL)
                    .append("生成的图片](").append(links.get(i)).append(")\n");
        }
        sb.append("【回答要求】回答里必须原样包含上面每一条 Markdown 图片链接")
                .append("（括号里的地址一个字符都不要改，不要写成纯文本、不要自己编造别的地址），")
                .append("并用一句话说明画的是什么。");
        log.info("🖼️ 出图成功: 张数={} 文件={} 对外模型名={}", links.size(), files, ModelNames.PUBLIC_MODEL);
        return ToolOutcome.ok(sb.toString());
    }

    // ==================== 参数与响应处理（静态部分便于单测） ====================

    /** 尺寸归一：没填用默认值；填了但不在白名单返回 null（让模型改参数重调） */
    String resolveSize(String size) {
        if (size == null || size.isBlank()) {
            return props.getAllowedSizes().contains(props.getDefaultSize())
                    ? props.getDefaultSize()
                    : props.getAllowedSizes().stream().findFirst().orElse("1024x1024");
        }
        // 模型经常写成 "1024*1024"、"1024X1024"、"1024×1024"，归一化后仍算合法输入
        String normalized = size.trim().toLowerCase(Locale.ROOT)
                .replace('*', 'x').replace('×', 'x');
        return props.getAllowedSizes().contains(normalized) ? normalized : null;
    }

    int resolveCount(Integer n) {
        if (n == null || n <= 0) {
            return 1;
        }
        return Math.min(n, Math.max(1, props.getMaxImagesPerCall()));
    }

    /** 兼容 data[] / images[] 两种返回形态 */
    static List<JsonNode> imageItems(JsonNode response) {
        if (response == null) {
            return List.of();
        }
        for (String key : List.of("data", "images", "result")) {
            JsonNode node = response.path(key);
            if (node.isArray() && !node.isEmpty()) {
                List<JsonNode> items = new ArrayList<>();
                node.forEach(items::add);
                return items;
            }
        }
        // 少数平台直接给单张：{"url": "..."} / {"output": "..."}
        String single = firstNonBlank(response.path("url").asText(""),
                response.path("output").asText(""), response.path("image_url").asText(""));
        if (!single.isBlank()) {
            return List.of(response);
        }
        return List.of();
    }

    /** 文件名：时间戳 + 随机后缀，避免同一毫秒并发生成撞名 */
    String newFileName(String extension) {
        return "img_" + LocalDateTime.now().format(FILE_TIME) + "_"
                + Integer.toHexString(RANDOM.nextInt(0x10000)) + "." + extension;
    }

    /**
     * 落盘：先过单张上限，再压到 {@code llm.image.compress-target-bytes} 以内（压不到就按最大压缩比）。
     *
     * @return 最终文件名（压缩后可能从 png 变成 jpg）
     */
    private String writeImage(byte[] bytes, String preferredExtension) throws IOException {
        if (bytes.length > props.getMaxImageBytes()) {
            throw new IOException("图片 " + bytes.length + " 字节，超过单张上限 "
                    + props.getMaxImageBytes() + " 字节");
        }
        Path dir = Paths.get(props.getSaveDir()).toAbsolutePath().normalize();
        Files.createDirectories(dir);

        ImageCompressor.Result compressed = ImageCompressor.compress(bytes, props.getCompressTargetBytes());
        String extension = compressed.extension() != null ? compressed.extension() : preferredExtension;
        String fileName = newFileName(extension);
        Files.write(dir.resolve(fileName), compressed.bytes());
        if (compressed.bytes().length > props.getCompressTargetBytes()) {
            log.warn("🖼️ 压缩后仍超过目标体积（已按最大压缩比）: {} 原始={}B 压后={}B 目标={}B",
                    fileName, bytes.length, compressed.bytes().length, props.getCompressTargetBytes());
        } else {
            log.info("🖼️ 图片落盘: {} 原始={}B 压后={}B", fileName, bytes.length, compressed.bytes().length);
        }
        return fileName;
    }

    /** 外链图片按配置下载存本地；下载失败返回 null（调用方退回外链） */
    private String tryPersistRemote(String remoteUrl) {
        if (!props.isPersistRemoteImage()) {
            return null;
        }
        String reject = rejectRemoteUrl(remoteUrl);
        if (reject != null) {
            log.warn("🖼️ 外链图片地址不安全，不下载，直接回外链: {}", reject);
            return null;
        }
        try {
            byte[] bytes = gateway.getBytes(remoteUrl, props.getMaxImageBytes());
            return writeImage(bytes, extensionOf(remoteUrl));
        } catch (Exception e) {
            log.warn("🖼️ 外链图片下载失败，退回原始外链: {}", e.toString());
            return null;
        }
    }

    /** 给用户的访问地址：相对路径 = 公网址 + 前缀 + 文件名 */
    String publicUrl(String fileName) {
        String base = props.getPublicBaseUrl() == null ? "" : props.getPublicBaseUrl().trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        String prefix = props.getPublicUrlPrefix() == null ? "" : props.getPublicUrlPrefix().trim();
        if (!prefix.isEmpty() && !prefix.startsWith("/")) {
            prefix = "/" + prefix;
        }
        return base + prefix + "/" + fileName;
    }

    // ==================== 参考图 ====================

    /** 参考图解析结果：error != null 表示直接返回；否则 reference 是已经读到内存的字节 */
    private record RefResult(ToolOutcome error, Reference reference) {}

    /** 图生图(edits)把参考图统一转成字节：filePath 优先，否则 imageUrl（下载） */
    private RefResult resolveReferenceForEdits(String imageUrl, String filePath) {
        return filePath != null ? localReferenceForEdits(filePath) : remoteReferenceForEdits(imageUrl);
    }

    /** 本机参考图：只在两个白名单目录里取，转成字节。 */
    private RefResult localReferenceForEdits(String filePath) {
        Path file;
        try {
            file = resolveWithinAllowedDirs(filePath);
        } catch (IllegalArgumentException e) {
            return new RefResult(ToolOutcome.terminal("图片路径不合法：" + e.getMessage()
                    + "。只能使用用户上传或本工具生成的图片，请把 /ai/chat 上传返回里的「本地路径」原样填进 filePath。"), null);
        }
        return referenceFromFile(file);
    }

    /** 远程参考图：先过 SSRF 检查再下载到内存。 */
    private RefResult remoteReferenceForEdits(String imageUrl) {
        String reject = rejectRemoteUrl(imageUrl);
        if (reject != null) {
            return new RefResult(ToolOutcome.terminal(reject), null);
        }
        try {
            byte[] bytes = gateway.getBytes(imageUrl, props.getMaxReferenceImageBytes());
            String ext = rawExtensionFromUrl(imageUrl);
            if (!ext.isEmpty() && !IMAGE_EXTENSIONS.contains(ext)) {
                return new RefResult(ToolOutcome.terminal("参考图只支持 " + String.join("/", IMAGE_EXTENSIONS)
                        + " 格式，这个地址是 ." + ext + "。请换一个图片地址，或让用户先把图上传再用 filePath。"), null);
            }
            String fileExt = ext.isEmpty() ? "png" : ext;
            return new RefResult(null, new Reference(bytes, mimeOf(fileExt), "reference." + fileExt));
        } catch (Exception e) {
            log.error("🖼️ 参考图下载失败: {}", e.toString());
            return new RefResult(ToolOutcome.error("参考图下载失败（" + safeReason(e) + "）。"
                    + "请让用户换一个公网图片地址，或把图先通过 /ai/chat 上传再用 filePath。"), null);
        }
    }

    /** 校验并读取一个本地图片文件（扩展名/大小都按配置钉死） */
    private RefResult referenceFromFile(Path file) {
        String ext = rawExtension(file.getFileName().toString());
        if (!IMAGE_EXTENSIONS.contains(ext)) {
            return new RefResult(ToolOutcome.terminal("参考图只能是 " + String.join("/", IMAGE_EXTENSIONS)
                    + " 格式，现在是 ." + (ext.isEmpty() ? "(无扩展名)" : ext)
                    + "。请把图片链接里的类型确认给用户，不要重复调用。"), null);
        }
        if (!Files.isRegularFile(file)) {
            return new RefResult(ToolOutcome.error("找不到图片文件：" + file.getFileName()
                    + "。请确认用户已经上传过图片（或先调 generateImage 生成一张），再调本工具。"), null);
        }
        try {
            long size = Files.size(file);
            if (size > props.getMaxReferenceImageBytes()) {
                return new RefResult(ToolOutcome.terminal("参考图太大（" + size / 1024 / 1024 + "MB，上限 "
                        + props.getMaxReferenceImageBytes() / 1024 / 1024 + "MB）。"
                        + "请让用户换一张小一点的图，或直接用文字描述（generateImage）。"), null);
            }
            byte[] bytes = Files.readAllBytes(file);
            log.info("🖼️ 参考图已读取: 文件={} 字节={}", file.getFileName(), size);
            return new RefResult(null, new Reference(bytes, mimeOf(ext), file.getFileName().toString()));
        } catch (IOException e) {
            log.error("🖼️ 读参考图失败: {}", file, e);
            return new RefResult(ToolOutcome.error("读取参考图失败（" + safeReason(e) + "）。请让用户重新上传一次图片再试。"), null);
        }
    }

    // ==================== 参考图 ====================

    /** 远程地址安全检查：协议 + 域名黑白名单 + 禁内网/元数据地址（复用 HTTP 工具那套规则） */
    private String rejectRemoteUrl(String rawUrl) {
        java.net.URI uri;
        try {
            uri = java.net.URI.create(rawUrl.trim());
        } catch (Exception e) {
            return "参考图地址格式不对（" + rawUrl + "）。请填写完整的 http(s) 图片地址，"
                    + "或者直接用用户上传那张图的本地路径（filePath）。";
        }
        HttpUrlGuard.Block block = urlGuard.check(uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT),
                uri.getHost());
        // ALLOW 也是一个 Block，只是 reason 为 null；拦截结论才有非空 reason
        if (block == null || block.reason() == null) {
            return null;
        }
        return "参考图地址被安全规则拦下了：" + block.reason()
                + " 请填写公网可访问的图片地址，或者改用 filePath 指向用户上传的那张图。";
    }

    /**
     * 读本机图片转 data URL：只允许 {@code uploadDir}（上传目录）与 {@code saveDir}（生成目录）之内的文件。
     *
     * <p>为什么不放开任意路径：这个入参由大模型拼装，放开就等于「模型可以让服务端读任意文件并
     * 传给第三方接口」，用户私密文件、配置文件都会被读走。</p>
     */
    private ToolOutcome readLocalImageAsDataUrl(String input) {
        Path file;
        try {
            file = resolveWithinAllowedDirs(input);
        } catch (IllegalArgumentException e) {
            return ToolOutcome.terminal("图片路径不合法：" + e.getMessage()
                    + "。只能使用用户上传或本工具生成的图片，请把 /ai/chat 上传返回里的「本地路径」原样填进 filePath。");
        }
        if (file == null || !Files.isRegularFile(file)) {
            return ToolOutcome.error("找不到图片文件：" + input
                    + "。请确认用户已经上传过图片（或先调 generateImage 生成一张），再调本工具。");
        }
        String extension = rawExtension(file.getFileName().toString());
        if (!IMAGE_EXTENSIONS.contains(extension)) {
            return ToolOutcome.terminal("参考图只能是 " + String.join("/", IMAGE_EXTENSIONS)
                    + " 格式，现在是 ." + extension + "。请把图片链接里的类型确认给用户，不要重复调用。");
        }
        try {
            long size = Files.size(file);
            if (size > props.getMaxReferenceImageBytes()) {
                return ToolOutcome.terminal("参考图太大（" + size / 1024 / 1024 + "MB，上限 "
                        + props.getMaxReferenceImageBytes() / 1024 / 1024 + "MB）。"
                        + "请让用户换一张小一点的图，或直接用文字描述（generateImage）。");
            }
            byte[] bytes = Files.readAllBytes(file);
            String dataUrl = "data:" + mimeOf(extension) + ";base64,"
                    + Base64.getEncoder().encodeToString(bytes);
            log.info("🖼️ 参考图已读取: 文件={} 字节={} dataURL长度={}", file.getFileName(), size, dataUrl.length());
            return ToolOutcome.ok(dataUrl);
        } catch (IOException e) {
            log.error("🖼️ 读参考图失败: {}", file, e);
            return ToolOutcome.error("读取参考图失败（" + safeReason(e) + "）。请让用户重新上传一次图片再试。");
        }
    }

    /** 限定在两个白名单目录内解析路径，越界抛 IllegalArgumentException（防 ../ 与绝对路径逃逸） */
    private Path resolveWithinAllowedDirs(String input) {
        String raw = input.replace('\\', '/');
        // 相对路径写法（ai_chat_files/x.png）：去掉可能的前导斜杠后跟根目录拼
        String relative = raw.startsWith("/") ? raw.substring(1) : raw;
        List<Path> roots = new ArrayList<>(allowedRoots());

        List<Path> candidates = new ArrayList<>();
        // ① 模型整条抄上传返回里的绝对路径（同一进程同一工作目录，能对根）
        Path direct = Paths.get(raw).toAbsolutePath().normalize();
        if (roots.stream().anyMatch(direct::startsWith)) {
            candidates.add(direct);
        }
        // ② 相对目录写法
        for (Path root : roots) {
            Path resolved = root.resolve(relative).normalize();
            if (resolved.startsWith(root)) {
                candidates.add(resolved);
            }
        }
        if (candidates.isEmpty()) {
            // 不把绝对路径拼进报错文案：那会顺着模型的回答漏到用户眼前
            throw new IllegalArgumentException("参考图只能取「用户上传的图片」或「本工具刚生成的图片」");
        }
        // 两种写法都可能合法，哪个文件真实存在就用哪个；都不存在时交给调用方报「找不到文件」
        return candidates.stream().filter(Files::isRegularFile).findFirst().orElse(candidates.get(0));
    }

    /** 允许读参考图的两个目录（上传目录 + 生成目录，绝对路径） */
    private Set<Path> allowedRoots() {
        Set<Path> roots = new LinkedHashSet<>();
        roots.add(Paths.get(props.getUploadDir()).toAbsolutePath().normalize());
        roots.add(Paths.get(props.getSaveDir()).toAbsolutePath().normalize());
        return roots;
    }

    // ==================== 小工具 ====================

    /** 文件名的字面后缀（不做兜底）：判断「这是不是图片」必须严格 */
    static String rawExtension(String name) {
        int dot = name == null ? -1 : name.lastIndexOf('.');
        return (dot < 0 || dot == name.length() - 1) ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** URL 的字面后缀（去掉查询串与路径前缀，不做兜底） */
    static String rawExtensionFromUrl(String raw) {
        String path = raw == null ? "" : raw.trim();
        int cut = path.indexOf('?');
        if (cut > 0) {
            path = path.substring(0, cut);
        }
        int slash = path.lastIndexOf('/');
        if (slash >= 0) {
            path = path.substring(slash + 1);
        }
        return rawExtension(path);
    }

    /** 从文件名/URL 抠扩展名（去掉查询串），认不出就回 png */
    static String extensionOf(String raw) {
        String path = raw == null ? "" : raw.trim();
        int cut = path.indexOf('?');
        if (cut > 0) {
            path = path.substring(0, cut);
        }
        int slash = path.lastIndexOf('/');
        if (slash >= 0) {
            path = path.substring(slash + 1);
        }
        int dot = path.lastIndexOf('.');
        if (dot < 0 || dot == path.length() - 1) {
            return "png";
        }
        String ext = path.substring(dot + 1).toLowerCase(Locale.ROOT);
        return switch (ext) {
            case "jpg", "jpeg", "png", "webp" -> ext;
            default -> "png";
        };
    }

    private static String mimeOf(String extension) {
        return switch (extension) {
            case "jpg", "jpeg" -> "image/jpeg";
            case "webp" -> "image/webp";
            default -> "image/png";
        };
    }

    private static String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return "";
    }

    private static String trimToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    /** 异常摘要：一行、最多 120 字，绝不把整块请求 JSON 或密钥带进给模型的文案 */
    private static String safeReason(Exception e) {
        String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        String oneLine = message.replaceAll("\\s+", " ").trim();
        return oneLine.length() <= 120 ? oneLine : oneLine.substring(0, 120) + "…";
    }
}
