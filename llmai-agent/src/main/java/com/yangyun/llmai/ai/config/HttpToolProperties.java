package com.yangyun.llmai.ai.config;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * HTTP 工具（functionCall {@code httpGet} / {@code httpRequest}）的配置，前缀 {@code llm.http-tool}。
 *
 * <p>为什么需要这一层配置：这个工具是「让大模型自己去发网络请求」，输入完全由模型拼装， 所以必须把能出事的三件事全部钉死在配置里，而不是写死在代码里：
 *
 * <ol>
 *   <li><b>能访问哪里</b>：只允许 http/https；默认禁掉回环/内网/链路本地地址（防 SSRF 打 {@code 169.254.169.254}
 *       这类元数据服务和本机管理接口），黑白名单可再收窄；
 *   <li><b>能占多少资源</b>：连接/读取/整体超时、请求体上限、响应读取字节上限与回喂字符上限 （正文不限长度就会像天气事故那样把 prompt 顶到两万 token）；
 *   <li><b>能看什么内容</b>：只有文本类 content-type 才把正文回喂大模型，图片/二进制只回类型。
 * </ol>
 *
 * <p>代码默认值已经是「安全侧」：不开关任何东西都能直接跑。本地开发确实要访问 {@code 127.0.0.1} 时，显式把 {@code allow-private-network} 设为
 * true。
 */
@ConfigurationProperties(prefix = "llm.http-tool")
public class HttpToolProperties {

  /** 总开关：false 时两个工具都在（占提示词位置），但拒绝执行任何请求 */
  private boolean enabled = true;

  public boolean isEnabled() {
    return enabled;
  }

  public void setEnabled(boolean enabled) {
    this.enabled = enabled;
  }

  /** 建连超时（秒） */
  private int connectTimeoutSeconds = 10;

  /** 单次读超时（秒） */
  private int readTimeoutSeconds = 15;

  /** 单次写超时（秒） */
  private int writeTimeoutSeconds = 15;

  /** 整次调用（含重定向、重试）的总超时（秒）；0 = 不限制 */
  private int callTimeoutSeconds = 30;

  public int getConnectTimeoutSeconds() {
    return connectTimeoutSeconds;
  }

  public void setConnectTimeoutSeconds(int connectTimeoutSeconds) {
    this.connectTimeoutSeconds = connectTimeoutSeconds;
  }

  public int getReadTimeoutSeconds() {
    return readTimeoutSeconds;
  }

  public void setReadTimeoutSeconds(int readTimeoutSeconds) {
    this.readTimeoutSeconds = readTimeoutSeconds;
  }

  public int getWriteTimeoutSeconds() {
    return writeTimeoutSeconds;
  }

  public void setWriteTimeoutSeconds(int writeTimeoutSeconds) {
    this.writeTimeoutSeconds = writeTimeoutSeconds;
  }

  public int getCallTimeoutSeconds() {
    return callTimeoutSeconds;
  }

  public void setCallTimeoutSeconds(int callTimeoutSeconds) {
    this.callTimeoutSeconds = callTimeoutSeconds;
  }

  /** 回喂给大模型的响应正文最多多少字符（0 = 不限制，不建议） */
  private int maxResponseChars = 4000;

  /** 响应正文最多读取多少字节，超出立即停止读取（防大包打爆内存，0 = 不限制） */
  private long maxResponseBytes = 2_000_000L;

  /** 请求体（JSON/表单序列化后）最多多少字符，超出直接拒绝（防模型吐一坨超长 body） */
  private int maxRequestChars = 8000;

  public int getMaxResponseChars() {
    return maxResponseChars;
  }

  public void setMaxResponseChars(int maxResponseChars) {
    this.maxResponseChars = maxResponseChars;
  }

  public long getMaxResponseBytes() {
    return maxResponseBytes;
  }

  public void setMaxResponseBytes(long maxResponseBytes) {
    this.maxResponseBytes = maxResponseBytes;
  }

  public int getMaxRequestChars() {
    return maxRequestChars;
  }

  public void setMaxRequestChars(int maxRequestChars) {
    this.maxRequestChars = maxRequestChars;
  }

  /** 是否允许访问回环/内网/链路本地地址。默认 false；dev 里要调本机接口时才打开 */
  private boolean allowPrivateNetwork = false;

  public boolean isAllowPrivateNetwork() {
    return allowPrivateNetwork;
  }

  public void setAllowPrivateNetwork(boolean allowPrivateNetwork) {
    this.allowPrivateNetwork = allowPrivateNetwork;
  }

  /** 允许的协议（小写），不在列表里一律拒绝——同时挡掉 file://、gopher:// 等花样 */
  private List<String> allowedSchemes = new ArrayList<>(List.of("http", "https"));

  public List<String> getAllowedSchemes() {
    return allowedSchemes;
  }

  public void setAllowedSchemes(List<String> allowedSchemes) {
    this.allowedSchemes = allowedSchemes;
  }

  /** 域名白名单：非空时，只有命中的 host 才允许访问（支持尾部 {@code *}） */
  private List<String> allowHosts = new ArrayList<>();

  public List<String> getAllowHosts() {
    return allowHosts;
  }

  public void setAllowHosts(List<String> allowHosts) {
    this.allowHosts = allowHosts;
  }

  /** 域名黑名单：命中的 host 一律拒绝（支持尾部 {@code *}），与白名单同时生效 */
  private List<String> denyHosts = new ArrayList<>();

  public List<String> getDenyHosts() {
    return denyHosts;
  }

  public void setDenyHosts(List<String> denyHosts) {
    this.denyHosts = denyHosts;
  }

  /** 只有 content-type 命中这些前缀的工具才把正文回喂大模型（其余只回类型与长度） */
  private List<String> textContentTypes =
      new ArrayList<>(
          List.of(
              "text/",
              "application/json",
              "application/xml",
              "application/javascript",
              "application/x-www-form-urlencoded",
              "application/yaml",
              "application/x-yaml"));

  public List<String> getTextContentTypes() {
    return textContentTypes;
  }

  public void setTextContentTypes(List<String> textContentTypes) {
    this.textContentTypes = textContentTypes;
  }

  /** 请求头黑名单（小写）：这些头由框架或不安全地使用，模型传了就直接丢弃 */
  private List<String> blockedHeaders =
      new ArrayList<>(
          List.of(
              "host",
              "content-length",
              "connection",
              "transfer-encoding",
              "upgrade",
              "keep-alive",
              "proxy-connection",
              "te",
              "trailer"));

  public List<String> getBlockedHeaders() {
    return blockedHeaders;
  }

  public void setBlockedHeaders(List<String> blockedHeaders) {
    this.blockedHeaders = blockedHeaders;
  }

  /** 默认请求头（模型没传同名头时补上），例如统一 User-Agent 方便对端排查 */
  private String userAgent = "llmai-agent-http-tool/1.0";

  public String getUserAgent() {
    return userAgent;
  }

  public void setUserAgent(String userAgent) {
    this.userAgent = userAgent;
  }

  /** 是否跟随 3xx 重定向。跟随与否都会对每一跳做安全校验（见 HttpUrlGuard） */
  private boolean followRedirects = true;

  public boolean isFollowRedirects() {
    return followRedirects;
  }

  public void setFollowRedirects(boolean followRedirects) {
    this.followRedirects = followRedirects;
  }

  /** 跟随时最多经过几跳（OkHttp 默认 20，这里收紧，防止重定向环把轮次烧光） */
  private int maxRedirects = 5;

  public int getMaxRedirects() {
    return maxRedirects;
  }

  public void setMaxRedirects(int maxRedirects) {
    this.maxRedirects = maxRedirects;
  }
}
