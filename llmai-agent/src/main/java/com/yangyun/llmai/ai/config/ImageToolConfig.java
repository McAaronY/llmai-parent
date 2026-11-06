package com.yangyun.llmai.ai.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.ai.tool.builtin.ImageGateway;
import com.yangyun.llmai.ai.tool.builtin.OkHttpImageGateway;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 图片生成工具的装配：配置绑定（{@code llm.image.*}）+ 出图 HTTP 通道。
 *
 * <p>工具本体 {@code ImageTools} 靠 {@code @Component} + {@code @AgentTool} 自动注册进函数工厂，
 * 这里只需要把它的两个依赖准备好。</p>
 */
@Configuration
@EnableConfigurationProperties(ImageToolProperties.class)
public class ImageToolConfig {

    /**
     * 出图通道单独成一个 Bean：单测里换成桩实现就能验证「成功 / 5xx / 超大图 / 外链下载失败」
     * 各条分支，不用联网。
     */
    @Bean
    public ImageGateway imageGateway(ImageToolProperties props, ObjectMapper objectMapper) {
        return new OkHttpImageGateway(props, objectMapper);
    }
}
