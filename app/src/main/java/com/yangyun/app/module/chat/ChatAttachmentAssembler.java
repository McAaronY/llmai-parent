package com.yangyun.app.module.chat;

import com.yangyun.llmai.ai.client.model.ContentPart;
import com.yangyun.llmai.common.web.BusinessException;
import com.yangyun.llmai.file.TextDetector;
import com.yangyun.llmai.file.storage.FileRecordService;
import com.yangyun.llmai.file.storage.FileStorage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

/**
 * 对话附件装配器：把「用户描述 + 可选上传文件」组装成提交给会话服务的正文与多模态附件。
 *
 * <p>为什么要从 Controller 里抽出来：同步接口 {@code POST /api/ai/chat}、流式接口 {@code /api/ai/chat/stream}、异步接口
 * {@code /api/ai/chat/async} 三个入口都需要这套装配逻辑， 复制三份会让「附件怎么处理」出现三处可能漂移的实现（项目规范禁止同一逻辑多处实现）。
 *
 * <p>处理策略按文件类型分派：图片转 base64 多模态附件（超 2MB 只留存储键）， 文本截断后作为 text 附件，PDF / 视频 / 二进制只落存储键（服务未内置对应解析库）。
 */
@Component
public class ChatAttachmentAssembler {

  /** 附件在对象存储里的目录前缀（与出图目录 ai_image_files 区分开） */
  static final String CHAT_FILES_DIR = "ai_chat_files";

  /** 文本附件最多提交多少字符：再长会把上下文记忆撑爆，且对回答质量没有增益 */
  private static final int TEXT_ATTACHMENT_CHARS = 20_000;

  /** 图片内联上限（字节）：超过就只留存储键，避免一次请求把几十 MB base64 塞进模型上下文 */
  private static final long IMAGE_INLINE_LIMIT_BYTES = 2L * 1024 * 1024;

  private final FileStorage fileStorage;
  private final FileRecordService fileRecordService;
  private final TextDetector textDetector;

  public ChatAttachmentAssembler(
      FileStorage fileStorage, FileRecordService fileRecordService, TextDetector textDetector) {
    this.fileStorage = fileStorage;
    this.fileRecordService = fileRecordService;
    this.textDetector = textDetector;
  }

  /**
   * 装配本轮提问的正文与附件。
   *
   * @param description 用户输入的文字描述（可为空，但只传文件时也要有内容）
   * @param file 上传的文件，可为 null
   * @param operator 当前登录用户，未登录传 null（审计记录里 uploader 留空）
   * @return 装配结果
   * @throws IOException 读取上传文件失败
   */
  public Assembled assemble(
      String description, MultipartFile file, ChatHistoryService.ChatUser operator)
      throws IOException {
    String desc = description == null ? "" : description;
    if (file == null || file.isEmpty()) {
      return new Assembled(desc, List.of(), desc, null);
    }
    return assembleWithFile(desc, file, operator);
  }

  /**
   * 带附件的装配：落存储 → 按类型造附件 → 拼正文。
   *
   * @param desc 用户原始描述
   * @param file 上传文件
   * @param operator 当前登录用户
   * @return 装配结果
   * @throws IOException 读取上传文件失败
   */
  private Assembled assembleWithFile(
      String desc, MultipartFile file, ChatHistoryService.ChatUser operator) throws IOException {
    byte[] bytes = file.getBytes();
    String storedKey = storeFile(file, bytes, operator);
    String originalName = safeFileName(file.getOriginalFilename());
    long size = bytes.length;

    List<ContentPart> attachments = new ArrayList<>();
    StringBuilder text = new StringBuilder();
    if (!desc.isBlank()) {
      text.append(desc).append("\n\n");
    }
    text.append("[文件上传]\n")
        .append("文件名: ")
        .append(originalName)
        .append("\n")
        .append("存储位置: ")
        .append(fileStorage.type())
        .append("\n")
        .append("存储对象键: ")
        .append(storedKey)
        .append("\n")
        .append("大小: ")
        .append(size)
        .append(" bytes");
    appendTypeHandling(originalName, size, bytes, text, attachments);
    text.append("\n[文件上传结束]");

    // 入库用的人话版本：只记用户原话 + 文件名，不记服务器存储细节
    String historyText = (desc.isBlank() ? "" : desc + "\n") + "[附件: " + originalName + "]";
    return new Assembled(text.toString(), attachments, historyText.trim(), originalName);
  }

  /**
   * 按文件类型决定「怎么处理」，并把说明写进正文。
   *
   * @param originalName 文件名
   * @param size 字节数
   * @param bytes 文件内容
   * @param text 正文追加目标
   * @param attachments 多模态附件收集目标
   */
  private void appendTypeHandling(
      String originalName,
      long size,
      byte[] bytes,
      StringBuilder text,
      List<ContentPart> attachments) {
    if (isImage(originalName)) {
      appendImage(originalName, size, bytes, text, attachments);
    } else if (textDetector.isText(bytes)) {
      appendTextAttachment(bytes, text, attachments);
    } else if (isPdf(originalName)) {
      text.append("\n类型: pdf\n处理结果: 已保存存储对象键；当前服务未内置 PDF 解析库，未提取正文");
    } else if (isVideo(originalName)) {
      text.append("\n类型: video\n处理结果: 已保存存储对象键；当前服务未内置视频解析库，未提取内容");
    } else {
      text.append("\n类型: binary\n处理结果: 已保存存储对象键；二进制文件未提交给模型");
    }
  }

  /** 图片：未超限转 base64 多模态附件，超限只留存储键 */
  private void appendImage(
      String originalName,
      long size,
      byte[] bytes,
      StringBuilder text,
      List<ContentPart> attachments) {
    if (size <= IMAGE_INLINE_LIMIT_BYTES) {
      attachments.add(
          new ContentPart(
              "image_url",
              null,
              new ContentPart.ImageUrl(dataUrlOf(bytes, imageMime(originalName)), "auto"),
              null));
      text.append("\n类型: image\n处理结果: 图片已转成 image_url 多模态附件提交给模型");
    } else {
      text.append("\n类型: image\n处理结果: 图片过大，只保留存储对象键（未提交二进制内容）")
          .append("\n大小限制: ")
          .append(IMAGE_INLINE_LIMIT_BYTES)
          .append(" bytes");
    }
  }

  /** 文本：截断后作为 text 附件 */
  private void appendTextAttachment(
      byte[] bytes, StringBuilder text, List<ContentPart> attachments) {
    String fullText = readTextFromBytes(bytes, TEXT_ATTACHMENT_CHARS);
    if (!fullText.isBlank()) {
      attachments.add(new ContentPart("text", fullText, null, null));
    }
    text.append("\n类型: text\n处理结果: 文本已作为 text 附件提交给模型");
  }

  /**
   * 附件落主存储并写一条审计记录。
   *
   * @param file 上传文件
   * @param bytes 文件内容
   * @param operator 当前登录用户，可为 null
   * @return 存储对象键
   * @throws IOException 读取失败
   */
  private String storeFile(MultipartFile file, byte[] bytes, ChatHistoryService.ChatUser operator)
      throws IOException {
    String simpleName = safeFileName(file.getOriginalFilename());
    String key = CHAT_FILES_DIR + "/" + java.util.UUID.randomUUID() + "_" + simpleName;
    fileStorage.put(key, bytes, file.getContentType() == null ? "" : file.getContentType());
    fileRecordService.recordUpload(
        key,
        simpleName,
        bytes.length,
        file.getContentType(),
        fileStorage.type(),
        FileRecordService.SOURCE_AI_CHAT,
        operator == null ? null : operator.userId(),
        operator == null ? null : operator.username(),
        null);
    return key;
  }

  /**
   * 去掉路径部分只留文件名。
   *
   * <p>浏览器可能传完整路径（老 IE 会传 {@code C:\dir\a.png}），必须截成纯文件名， 否则拼进对象键会带上级目录。
   *
   * @param originalFilename 原始文件名
   * @return 纯文件名；空值兜底为 upload.bin
   */
  static String safeFileName(String originalFilename) {
    String name =
        originalFilename == null || originalFilename.isBlank() ? "upload.bin" : originalFilename;
    return Paths.get(name).getFileName().toString();
  }

  private static boolean isImage(String filename) {
    String lower = filename.toLowerCase(Locale.ROOT);
    return lower.endsWith(".png")
        || lower.endsWith(".jpg")
        || lower.endsWith(".jpeg")
        || lower.endsWith(".gif")
        || lower.endsWith(".bmp")
        || lower.endsWith(".webp");
  }

  private static boolean isPdf(String filename) {
    return filename.toLowerCase(Locale.ROOT).endsWith(".pdf");
  }

  private static boolean isVideo(String filename) {
    String lower = filename.toLowerCase(Locale.ROOT);
    return lower.endsWith(".mp4")
        || lower.endsWith(".mov")
        || lower.endsWith(".avi")
        || lower.endsWith(".mkv")
        || lower.endsWith(".webm");
  }

  private static String imageMime(String filename) {
    String lower = filename.toLowerCase(Locale.ROOT);
    if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "image/jpeg";
    if (lower.endsWith(".gif")) return "image/gif";
    if (lower.endsWith(".bmp")) return "image/bmp";
    if (lower.endsWith(".webp")) return "image/webp";
    return "image/png";
  }

  private static String dataUrlOf(byte[] bytes, String mime) {
    return "data:" + mime + ";base64," + Base64.getEncoder().encodeToString(bytes);
  }

  /**
   * 从内存字节截出可读文本。
   *
   * @param bytes 文件内容
   * @param maxChars 最多截多少字符
   * @return 可读文本；含替换符（说明是二进制）时返回空串
   */
  private static String readTextFromBytes(byte[] bytes, int maxChars) {
    int maxBytes = Math.max(maxChars * 4, 4096);
    String text = new String(bytes, 0, Math.min(bytes.length, maxBytes), StandardCharsets.UTF_8);
    if (text.contains("\uFFFD")) {
      return "";
    }
    return text.length() <= maxChars ? text : text.substring(0, maxChars);
  }

  /**
   * 装配结果。
   *
   * @param userQuery 送给模型的正文（含「[文件上传] … 存储对象键」，供工具按存储读回文件）
   * @param attachments 多模态附件
   * @param historyText 写入会话历史的正文（用户原话 + 文件名，不含存储细节）
   * @param attachmentNames 附件文件名（入库 attachments 列），无附件时为 null
   */
  public record Assembled(
      String userQuery, List<ContentPart> attachments, String historyText, String attachmentNames) {

    /**
     * 提问正文为空时拒掉。
     *
     * <p>同步 / 流式 / 异步三个入口都要过这一关，放在这里而不是各自写一遍，避免三处校验口径不一。
     */
    public void requireText() {
      if (userQuery == null || userQuery.isBlank()) {
        throw BusinessException.badRequest("description/query/file 不能同时为空");
      }
    }
  }
}
