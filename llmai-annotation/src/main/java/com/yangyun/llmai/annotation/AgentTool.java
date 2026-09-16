package com.yangyun.llmai.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface AgentTool {
    /** 工具名称 */
    String name();

    /** 工具描述 */
    String description();

    /** JSON Schema 格式的参数定义 */
    String schema() default "{}";

    /** 需要绑定此工具的 Agent 名称列表 */
    String[] agents() default {};

    /**
     * 是否同步执行：默认 false 异步执行（线程池），个别任务可设为 true 同步执行
     */
    boolean sync() default false;

    /**
     * 是否允许结果缓存（{@code llm.tool-cache}）。默认 true。
     *
     * <p>有副作用的工具（写数据、发请求、下单等）必须设为 false：
     * 缓存会让 TTL 内的同参数调用直接拿到上一次的旧结果，既看不到真实结果，
     * 也会让模型误以为「已经做过了」。</p>
     */
    boolean cacheable() default true;

    /**
     * 工具执行位置：默认 {@code BACKEND}（后端 Java 反射调用）。 设为 {@code FRONTEND} 表示该工具由前端执行（如
     * navigator.clipboard、localStorage、 浏览器 API 等），大模型发起调用时不会后端真正执行，而是把 (id, name, args)
     * 透传给前端，等前端把结果回喂后端。
     *
     * <p>
     * 可取值：{@code BACKEND} / {@code FRONTEND}
     * </p>
     */
    String executor() default "BACKEND";

}
