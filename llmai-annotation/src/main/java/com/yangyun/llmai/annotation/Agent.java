package com.yangyun.llmai.annotation;

import java.lang.annotation.*;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Agent {
    String value();

    String configPrefix() default "";

    String baseUrl() default "";

    String apiKey() default "";

    String model() default "";

    double temperature() default -1;

    int maxTokens() default -1;

    boolean memoryEnabled() default true;

    String desc() default "";
}
