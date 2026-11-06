package com.yangyun.llmai.ai.tool.builtin;

import com.yangyun.llmai.ai.config.HttpToolProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SSRF 闸门测试：协议、域名黑白名单、内网地址、解析失败。
 *
 * <p>用例都用 IP 字面量或先放行内网，避免测试依赖真实 DNS（唯一例外是 .invalid 域名，
 * 它按定义不可能解析成功）。</p>
 */
class HttpUrlGuardTest {

    private static HttpToolProperties privateAllowed() {
        HttpToolProperties p = new HttpToolProperties();
        p.setAllowPrivateNetwork(true);
        return p;
    }

    private static String reason(HttpToolProperties props, String scheme, String host) {
        return new HttpUrlGuard(props).check(scheme, host).reason();
    }

    private static HttpToolProperties denyPrivate() {
        return new HttpToolProperties(); // allowPrivateNetwork 默认 false
    }

    @Test
    @DisplayName("回环、内网、链路本地、任意地址默认全部拦住，并说明怎么放开")
    void blocksPrivateAddressesByDefault() {
        HttpToolProperties p = denyPrivate();

        assertThat(reason(p, "http", "127.0.0.1")).contains("内网/回环").contains("allow-private-network");
        assertThat(reason(p, "http", "10.0.8.9")).contains("内网/回环");
        assertThat(reason(p, "http", "192.168.1.1")).contains("内网/回环");
        assertThat(reason(p, "http", "169.254.169.254")).contains("内网/回环");
        assertThat(reason(p, "http", "0.0.0.0")).contains("内网/回环");
        assertThat(reason(p, "http", "::1")).contains("内网/回环");
    }

    @Test
    @DisplayName("域名解析不了要单独成一类，且文案禁止模型绕路重试")
    void unknownHostIsSeparateFromPrivateBlock() {
        String why = reason(denyPrivate(), "http", "this-host-should-not-resolve.invalid");

        assertThat(why).contains("解析不到地址").contains("核对网址");
        assertThat(why).as("旧文案把解析失败写成「换一个公网地址」，模型真去绕了 9 轮")
                .doesNotContain("换一个公网地址").doesNotContain("内网/回环");
    }

    @Test
    @DisplayName("allow-private-network=true 时直接放行（dev 调本机接口）")
    void allowsPrivateAddressesWhenConfigured() {
        assertThat(new HttpUrlGuard(privateAllowed()).check("http", "127.0.0.1").blocked()).isFalse();
    }

    @Test
    @DisplayName("黑名单优先于放行开关：metadata 地址即使开了内网也拦得住")
    void denyListWinsOverAllowPrivate() {
        HttpToolProperties p = privateAllowed();
        p.setDenyHosts(List.of("169.254.169.254"));

        assertThat(new HttpUrlGuard(p).check("http", "169.254.169.254").reason()).contains("黑名单");
    }

    @Test
    @DisplayName("域名写法：example.com 同时命中子域名；*.example.com 与 .example.com 等价")
    void hostPatternMatching() {
        assertThat(HttpUrlGuard.matchesAny(List.of("example.com"), "example.com")).isTrue();
        assertThat(HttpUrlGuard.matchesAny(List.of("example.com"), "a.b.example.com")).isTrue();
        assertThat(HttpUrlGuard.matchesAny(List.of("*.example.com"), "api.EXAMPLE.com")).isTrue();
        assertThat(HttpUrlGuard.matchesAny(List.of(".example.com"), "x.example.com")).isTrue();
        // 不能被前后缀混过去
        assertThat(HttpUrlGuard.matchesAny(List.of("example.com"), "notexample.com")).isFalse();
        assertThat(HttpUrlGuard.matchesAny(List.of("example.com"), "example.com.evil.net")).isFalse();
        assertThat(HttpUrlGuard.matchesAny(List.of(), "example.com")).isFalse();
    }

    @Test
    @DisplayName("白名单非空时是「只允许」，没列出的一律拒绝")
    void allowListIsExclusive() {
        HttpToolProperties p = privateAllowed();
        p.setAllowHosts(List.of("api.example.com"));
        HttpUrlGuard guard = new HttpUrlGuard(p);

        assertThat(guard.check("https", "api.example.com").blocked()).isFalse();
        assertThat(guard.check("https", "evil.com").reason()).contains("白名单");
    }

    @Test
    @DisplayName("协议白名单：file/gopher 这类直接拒绝，空协议也拒绝")
    void schemeMustBeAllowed() {
        HttpUrlGuard guard = new HttpUrlGuard(privateAllowed());

        assertThat(guard.check("file", "localhost").reason()).contains("协议");
        assertThat(guard.check("", "localhost").reason()).contains("协议");
        assertThat(guard.check("HTTPS", "localhost").blocked()).isFalse();

        HttpToolProperties httpsOnly = privateAllowed();
        httpsOnly.setAllowedSchemes(List.of("https"));
        assertThat(new HttpUrlGuard(httpsOnly).check("http", "localhost").reason()).contains("协议");
    }

    @Test
    @DisplayName("拦截结论默认都是「不可重试」，只有放行才是 retryable=false 且未拦")
    void blocksAreNotRetryable() {
        HttpToolProperties p = denyPrivate();
        HttpUrlGuard.Block block = new HttpUrlGuard(p).check("http", "127.0.0.1");

        assertThat(block.blocked()).isTrue();
        assertThat(block.retryable()).isFalse();
    }

    @Test
    @DisplayName("请求头黑名单用完全匹配（不受域名式前后缀规则影响）")
    void headerBlacklistIsExactMatch() {
        assertThat(HttpUrlGuard.containsAny(List.of("content-length"), "content-length")).isTrue();
        assertThat(HttpUrlGuard.containsAny(List.of("content-length"), "x-content-length-ish")).isFalse();
    }

    @Test
    @DisplayName("content-type 前缀表：text/ 命中所有文本，图片与二进制不命中")
    void textContentTypePrefixes() {
        List<String> text = privateAllowed().getTextContentTypes();

        assertThat(HttpUrlGuard.matchesAnyPrefix(text, "text/html")).isTrue();
        assertThat(HttpUrlGuard.matchesAnyPrefix(text, "application/json")).isTrue();
        assertThat(HttpUrlGuard.matchesAnyPrefix(text, "image/png")).isFalse();
        assertThat(HttpUrlGuard.matchesAnyPrefix(text, "application/octet-stream")).isFalse();
    }
}
