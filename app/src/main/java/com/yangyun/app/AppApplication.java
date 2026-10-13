package com.yangyun.app;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Web 应用启动类。
 *
 * <p>多模块架构：app 仅保留 web 层（Controller / Security / Web 配置），
 * 业务实现在 llmai-common / llmai-auth / llmai-bot / llmai-git / llmai-file / llmai-agent 模块，
 * 因此扫描范围扩大到 com.yangyun 根包。</p>
 */
@SpringBootApplication(scanBasePackages = "com.yangyun")
@MapperScan(basePackages = {"com.yangyun.llmai.common.db.mapper"})
public class AppApplication {

    public static void main(String[] args) {

        SpringApplication.run(AppApplication.class, args);
    }
}
