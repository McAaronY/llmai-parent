package com.yangyun.llmai.ai.tool;

import com.yangyun.llmai.ai.config.HttpToolProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * SSRF 闸门测试：协议、域名黑白名单、内网地址。
 *
 * <p>这些用例都用 IP 字面量或先放行内网，避免测试依赖真实 DNS。</p>
 */
class HttpUrlGuardTest {

    private static HttpToolProperties privateAllowed() {
        HttpToolProperties p = new HttpToolProperties();
        p.setAllowPrivateNetwork(true);
        return p;
    }

    @Test
    @DisplayName("回环、内网、链路本地地址默认全部拦住，并给出放开方式")
    void blocksPrivateAddressesByDefault() {
        HttpUrlGuard guard = new HttpUrlGuard(new HttpToolProperties());

        assertThat(guard.check("http", "127.0.0.1")).contains("内网/回环");
        assertThat(guard.check("http", "10.0.8.9")).contains("内网/回环");
        assertThat(guard.check("http", "192.168.1.1")).contains("内网/回环");
        assertThat(guard.check("http", "169.254.169.254")).contains("内网/回环");
        assertThat(guard.check("http", "0.0.0.0")).contains("内网/回环");
        assertThat(guard.check("http", "::1")).contains("内网/回环");
        assertThat(guard.check("http", "127.0.0.1")).contains("allow-private-network");
    }

    @Test
    @DisplayName("allow-private-network=true 时直接放行（dev 调本机接口）")
    void allowsPrivateAddressesWhenConfigured() {
        assertThat(new HttpUrlGuard(privateAllowed()).check("http", "127.0.0.1")).isNull();
    }

    @Test
    @DisplayName("黑名单优先于放行开关：metadata 地址即使开了内网也拦得住")
    void denyListWinsOverAllowPrivate() {
        HttpToolProperties p = privateAllowed();
        p.setDenyHosts(List.of("169.254.169.254"));

        assertThat(new HttpUrlGuard(p).check("http", "169.254.169.254")).contains("黑名单");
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

        assertThat(guard.check("https", "api.example.com")).isNull();
        assertThat(guard.check("https", "evil.com")).contains("白名单");
    }

    @Test
    @DisplayName("协议白名单：file/gopher 这类直接拒绝，空协议也拒绝")
    void schemeMustBeAllowed() {
        HttpUrlGuard guard = new HttpUrlGuard(privateAllowed());

        assertThat(guard.check("file", "localhost")).contains("协议");
        assertThat(guard.check("", "localhost")).contains("协议");
        assertThat(guard.check("HTTPS", "localhost")).isNull();
    }

    @Test
    @DisplayName("请求头黑名单用完全匹配（不受域名式前后缀规则影响）")
    void headerBlacklistIsExactMatch() {
        assertThat(HttpUrlGuard.containsAny(List.of("content-length"), "Content-Length".toLowerCase()))
                .isTrue();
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

    /** 域名解析失败也必须拒绝（不能当成公网放行） */
    @Test
    @DisplayName("域名解析不了 = 不放行")
    void unknownHostIsBlocked() {
        HttpToolProperties p = new HttpToolProperties();
        p.setAllowPrivateNetwork(false);
        HttpUrlGuard guard = new HttpUrlGuard(p);

        assertThat(guard.check("http", "this-host-should-not-resolve.invalid")).contains("解析失败");
    }
}
