package com.yangyun.llmai.ai.tool;

import com.yangyun.llmai.ai.config.HttpToolProperties;
import lombok.extern.slf4j.Slf4j;
import okhttp3.HttpUrl;
import okhttp3.Request;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * HTTP 工具的目标地址校验（SSRF 防线）。
 *
 * <p>大模型可以自己拼 URL，如果不设限，一句「帮我看下本机接口」就能让服务端去访问
 * {@code http://127.0.0.1:8081/api/admin/...}、云主机的
 * {@code http://169.254.169.254/latest/meta-data/}（偷凭据的套路），或者用
 * {@code file://} 读本地文件。这里把可访问范围钉成三条规则：</p>
 * <ol>
 *   <li>协议必须在 {@code llm.http-tool.allowed-schemes} 里（默认只有 http/https）；</li>
 *   <li>域名过黑白名单（{@code allow-hosts} / {@code deny-hosts}）；</li>
 *   <li>解析出来的 IP 不能是回环/内网/链路本地/任意地址（{@code allow-private-network=true} 才放开）。</li>
 * </ol>
 *
 * <p>重定向由 {@link OkHttpTool} 手工逐跳走，每一跳都会再进来查一遍，
 * 免得「公网地址 302 到 169.254.169.254」绕过第一道检查。</p>
 *
 * <p>已知边界：解析与真实连接之间理论上存在 DNS rebinding 的时间窗；
 * 本工具不做「锁定 IP 连接」处理，需要更强隔离时请把出网收敛到网关侧，
 * 或者用 {@code allow-hosts} 白名单只放行可信域名。</p>
 */
@Slf4j
public class HttpUrlGuard {

    private final HttpToolProperties props;

    public HttpUrlGuard(HttpToolProperties props) {
        this.props = props;
    }

    /**
     * 校验一个请求地址。
     *
     * @param request 待发出的请求（用它的 scheme/host 做判断）
     * @return {@link #ALLOW} 表示放行；否则是拦截结论（原因 + 是否还值得重试）
     */
    public Block check(Request request) {
        HttpUrl url = request.url();
        return check(url.scheme(), url.host());
    }

    /** 字符串版本，便于「重定向 Location 尚未拼成 Request」时复用同一套判断 */
    public Block check(String scheme, String host) {
        if (scheme == null || scheme.isBlank()) {
            return Block.stopped("缺少协议，只能用 " + joinLower(props.getAllowedSchemes()) + "。");
        }
        String lowerScheme = scheme.toLowerCase(Locale.ROOT);
        if (!containsIgnoreCase(props.getAllowedSchemes(), lowerScheme)) {
            return Block.stopped("协议 " + lowerScheme + ":// 不在允许列表里，只能用 "
                    + joinLower(props.getAllowedSchemes()) + "。");
        }
        if (host == null || host.isBlank()) {
            return Block.stopped("地址里没有主机名。");
        }
        String lowerHost = host.toLowerCase(Locale.ROOT);

        if (matchesAny(props.getDenyHosts(), lowerHost)) {
            return Block.stopped("主机 " + lowerHost + " 在黑名单（llm.http-tool.deny-hosts）里，"
                    + "这是运维明确禁止访问的地址，换域名重试也没有用。");
        }
        List<String> allow = props.getAllowHosts();
        if (allow != null && !allow.isEmpty() && !matchesAny(allow, lowerHost)) {
            return Block.stopped("主机 " + lowerHost + " 不在白名单里，当前只允许访问 "
                    + joinLower(allow) + "。请改用白名单内的地址，或把情况告诉用户。");
        }
        if (props.isAllowPrivateNetwork()) {
            return ALLOW;
        }
        Resolution resolution = resolve(lowerHost);
        if (resolution.unknownHost()) {
            // 单独一类：以前这里和「内网被拦」共用一句文案，模型照文案去换 bing/google/whois 绕了 9 轮
            return Block.stopped("域名 " + lowerHost + " 解析不到地址（" + resolution.detail()
                    + "）。这几乎肯定是网址写错了，不要改用搜索引擎、whois 或 DNS 查询站点绕路，"
                    + "请直接请用户核对网址后重新提供。");
        }
        if (resolution.privateAddress() != null) {
            return Block.stopped("主机 " + lowerHost + " 解析到内网/回环地址 " + resolution.privateAddress()
                    + "，本工具禁止访问（防 SSRF）。确实要访问本机接口时，"
                    + "由运维把配置 llm.http-tool.allow-private-network 设为 true。");
        }
        return ALLOW;
    }

    /** 拦截结论：原因（null=放行）+ 是否还值得重试 */
    public record Block(String reason, boolean retryable) {
        boolean blocked() {
            return reason != null;
        }

        static Block stopped(String reason) {
            return new Block(reason, false);
        }
    }

    private static final Block ALLOW = new Block(null, false);

    /** DNS 解析结果：解析失败与「解析到内网」要分开处理，见 {@link #check(String, String)} */
    private record Resolution(String privateAddress, boolean unknownHost, String detail) {
    }

    /** 解析域名：返回第一个「内网味」的地址；解析失败时 unknownHost=true */
    private Resolution resolve(String host) {
        try {
            for (InetAddress addr : InetAddress.getAllByName(host)) {
                if (addr.isLoopbackAddress() || addr.isAnyLocalAddress()
                        || addr.isLinkLocalAddress() || addr.isSiteLocalAddress()
                        || addr.isMulticastAddress()) {
                    return new Resolution(host + " → " + addr.getHostAddress(), false, null);
                }
            }
            return new Resolution(null, false, null);
        } catch (UnknownHostException e) {
            return new Resolution(null, true,
                    e.getMessage() == null ? "域名不存在" : e.getMessage());
        }
    }

    // ==================== 内部 ====================

    /**
     * 域名模式匹配：{@code example.com} 命中 example.com 本身和它的所有子域名；
     * 也接受 {@code *.example.com} / {@code .example.com} 两种写法。
     */
    static boolean matchesAny(List<String> patterns, String hostInput) {
        if (patterns == null || patterns.isEmpty() || hostInput == null) {
            return false;
        }
        String host = hostInput.toLowerCase(Locale.ROOT);
        for (String raw : patterns) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            if (matches(raw.trim().toLowerCase(Locale.ROOT), host)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matches(String pattern, String host) {
        String p = pattern.startsWith("*.") ? pattern.substring(2)
                : pattern.startsWith(".") ? pattern.substring(1) : pattern;
        if (p.isEmpty()) {
            return false;
        }
        return host.equals(p) || host.endsWith("." + p);
    }

    /** 列表里是否有与 {@code value} 完全相等的项（忽略大小写与首尾空白）：给请求头黑名单用 */
    public static boolean containsAny(List<String> values, String value) {
        if (values == null || value == null) {
            return false;
        }
        for (String v : values) {
            if (v != null && v.trim().equalsIgnoreCase(value)) {
                return true;
            }
        }
        return false;
    }

    /** {@code value} 是否以列表中任一项开头（忽略大小写）：给 content-type 白名单用，如 {@code text/} */
    public static boolean matchesAnyPrefix(List<String> prefixes, String value) {
        if (prefixes == null || value == null) {
            return false;
        }
        for (String p : prefixes) {
            if (p != null && !p.isBlank() && value.startsWith(p.trim().toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsIgnoreCase(List<String> values, String value) {
        return containsAny(values, value);
    }

    private static String joinLower(List<String> values) {
        List<String> copy = new ArrayList<>();
        if (values != null) {
            values.forEach(v -> {
                if (v != null && !v.isBlank()) {
                    copy.add(v.trim().toLowerCase(Locale.ROOT));
                }
            });
        }
        return copy.isEmpty() ? "(未配置)" : String.join("、", copy);
    }
}
