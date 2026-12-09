package com.yangyun.llmai.ai.tool;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.annotation.AgentTool;
import java.util.Arrays;
import java.util.Map;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.stereotype.Component;
import org.springframework.util.ReflectionUtils;

/**
 * 扫描 Spring Bean 中带 {@link AgentTool} 注解的方法， 解析元数据 + 反射 handler 后统一收进 {@link ToolFactory}（函数工厂）。
 */
@Component
public class AgentToolAnnotationProcessor implements BeanPostProcessor {

  private static final org.slf4j.Logger log =
      org.slf4j.LoggerFactory.getLogger(AgentToolAnnotationProcessor.class);

  private final ToolFactory toolFactory;
  private final ObjectMapper objectMapper;

  /**
   * 依赖加 @Lazy：BeanPostProcessor 必须先于普通 Bean 创建，若构造器直接注入会造成 ToolFactory/ObjectMapper
   * 及其依赖链提前实例化、跳过后置处理（启动期 BeanPostProcessorChecker 警告）。延迟到首次扫描回调时再解析。
   */
  public AgentToolAnnotationProcessor(
      @Lazy ToolFactory toolFactory, @Lazy ObjectMapper objectMapper) {
    this.toolFactory = toolFactory;
    this.objectMapper = objectMapper;
  }

  @Override
  public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
    ReflectionUtils.doWithMethods(
        bean.getClass(),
        method -> {
          AgentTool annotation = AnnotationUtils.findAnnotation(method, AgentTool.class);
          if (annotation == null) {
            return;
          }
          try {
            Map<String, Object> schema =
                objectMapper.readValue(
                    annotation.schema(), new TypeReference<Map<String, Object>>() {});

            toolFactory.register(
                ToolDefinition.builder(annotation.name(), annotation.description())
                    .schema(schema)
                    .allowedAgents(Arrays.asList(annotation.agents()))
                    .sync(annotation.sync())
                    .executor(annotation.executor())
                    .cacheable(annotation.cacheable())
                    .handler(toolFactory.reflectionHandler(bean, method))
                    .build());
            log.info("注解扫描注册工具: {} -> {}.{}", annotation.name(), beanName, method.getName());
          } catch (Exception e) {
            throw new RuntimeException("解析 @AgentTool 注解失败: " + annotation.name(), e);
          }
        });
    return bean;
  }
}
