package com.yangyun.processor;

import com.squareup.javapoet.*;
import com.yangyun.llmai.annotation.Agent;
import com.yangyun.llmai.annotation.SystemMessage;

import javax.annotation.processing.AbstractProcessor;
import javax.annotation.processing.RoundEnvironment;
import javax.annotation.processing.SupportedAnnotationTypes;
import javax.annotation.processing.SupportedSourceVersion;
import javax.lang.model.SourceVersion;
import javax.lang.model.element.*;
import javax.lang.model.type.TypeMirror;
import javax.tools.Diagnostic;
import java.io.IOException;
import java.util.List;
import java.util.Set;

@SupportedAnnotationTypes("com.yangyun.llmai.annotation.Agent")
@SupportedSourceVersion(SourceVersion.RELEASE_21)
public class AgentAnnotationProcessor extends AbstractProcessor {

    private static final String CLIENT_PACKAGE = "com.yangyun.app.client";
    private static final String CLIENT_CLASS_NAME = "OpenAiApiClient";
    private static final String TOOL_PACKAGE = "com.yangyun.app.tool";
    private static final String TOOL_CLASS_NAME = "Tool";

    @Override
    public boolean process(Set<? extends TypeElement> annotations, RoundEnvironment roundEnv) {
        for (TypeElement anno : annotations) {
            Set<? extends Element> agentInterfaces = roundEnv.getElementsAnnotatedWith(anno);
            for (Element element : agentInterfaces) {
                if (!(element instanceof TypeElement interfaceEl)) {
                    continue;
                }
                if (!interfaceEl.getKind().isInterface()) {
                    processingEnv.getMessager().printMessage(Diagnostic.Kind.WARNING, "@Agent 仅允许标注在接口上", element);
                    continue;
                }

                String packageName = processingEnv.getElementUtils().getPackageOf(interfaceEl).getQualifiedName().toString();
                String interfaceSimpleName = interfaceEl.getSimpleName().toString();
                String implClassName = interfaceSimpleName + "Impl";

                Agent agentAnno = interfaceEl.getAnnotation(Agent.class);
                String rawBeanValue = agentAnno.value();
                String componentBeanName = rawBeanValue.isBlank() ? null : rawBeanValue + "Agent";

                TypeSpec.Builder classBuilder = TypeSpec.classBuilder(implClassName)
                        .addModifiers(Modifier.PUBLIC)
                        .addSuperinterface(TypeName.get(interfaceEl.asType()));

                AnnotationSpec componentAnno = AnnotationSpec.builder(
                                ClassName.get("org.springframework.stereotype", "Component"))
                        .addMember("value", "$S", componentBeanName)
                        .build();
                classBuilder.addAnnotation(componentAnno);

                ClassName clientClass = ClassName.get(CLIENT_PACKAGE, CLIENT_CLASS_NAME);
                ClassName toolClass = ClassName.get(TOOL_PACKAGE, TOOL_CLASS_NAME);
                TypeName listToolParamType = ParameterizedTypeName.get(ClassName.get(List.class), toolClass);

                FieldSpec clientField = FieldSpec.builder(clientClass, "openAiApiClient", Modifier.PRIVATE, Modifier.FINAL)
                        .build();
                classBuilder.addField(clientField);

                MethodSpec constructor = MethodSpec.constructorBuilder()
                        .addModifiers(Modifier.PUBLIC)
                        .addAnnotation(ClassName.get("org.springframework.beans.factory.annotation", "Autowired"))
                        .addParameter(clientClass, "openAiApiClient")
                        .addStatement("this.openAiApiClient = openAiApiClient")
                        .build();
                classBuilder.addMethod(constructor);

                for (Element enclosed : interfaceEl.getEnclosedElements()) {
                    if (!(enclosed instanceof ExecutableElement methodEl)) {
                        continue;
                    }
                    Set<Modifier> mods = methodEl.getModifiers();
                    if (mods.contains(Modifier.DEFAULT) || mods.contains(Modifier.STATIC)) {
                        continue;
                    }
                    generateSingleAgentMethod(classBuilder, methodEl, listToolParamType, toolClass, componentBeanName);
                }

                JavaFile javaFile = JavaFile.builder(packageName, classBuilder.build())
                        .indent("    ")
                        .build();
                try {
                    javaFile.writeTo(processingEnv.getFiler());
                } catch (IOException e) {
                    processingEnv.getMessager().printMessage(Diagnostic.Kind.ERROR,
                            "生成实现类失败：" + e.getMessage(), interfaceEl);
                }
            }
        }
        return true;
    }

    private void generateSingleAgentMethod(TypeSpec.Builder classBuilder,
                                           ExecutableElement methodEl,
                                           TypeName listToolType,
                                           ClassName toolCls,
                                           String agentKey) {
        SystemMessage sysMsgAnno = methodEl.getAnnotation(SystemMessage.class);
        String methodName = methodEl.getSimpleName().toString();
        TypeMirror returnTypeMirror = methodEl.getReturnType();
        TypeName returnTypeName = TypeName.get(returnTypeMirror);
        List<? extends VariableElement> params = methodEl.getParameters();

        MethodSpec.Builder methodBuilder = MethodSpec.methodBuilder(methodName)
                .addModifiers(Modifier.PUBLIC)
                .addAnnotation(Override.class)
                .returns(returnTypeName);

        VariableElement inputParam = null;
        boolean hasToolsParam = false;
        String toolsParamName = "tools";

        for (VariableElement param : params) {
            TypeName paramType = TypeName.get(param.asType());
            String paramName = param.getSimpleName().toString();
            methodBuilder.addParameter(paramType, paramName);

            String rawTypeStr = param.asType().toString();
            if ("java.lang.String".equals(rawTypeStr)) {
                inputParam = param;
            }

            String typeFullStr = paramType.toString();
            final String EXPECT_LIST_TOOL = "java.util.List<com.yangyun.app.tool.Tool>";
            if (EXPECT_LIST_TOOL.equals(typeFullStr)) {
                hasToolsParam = true;
                toolsParamName = paramName;
            }
        }

        if (sysMsgAnno == null) {
            methodBuilder.addStatement("throw new $T(\"AI方法必须标注@SystemMessage注解\")", UnsupportedOperationException.class);
            classBuilder.addMethod(methodBuilder.build());
            return;
        }

        boolean validParam = false;
        if (params.size() == 1 && inputParam != null) {
            validParam = true;
        }
        if (params.size() == 2 && inputParam != null && hasToolsParam) {
            validParam = true;
        }
        if (!validParam) {
            methodBuilder.addStatement("throw new $T(\"AI方法仅支持两种入参：(String input) 或 (String input, List<Tool> tools)\")", IllegalArgumentException.class);
            classBuilder.addMethod(methodBuilder.build());
            return;
        }

        String inputParamName = inputParam.getSimpleName().toString();
        String rawPrompt = sysMsgAnno.value();
        String safePrompt = rawPrompt
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");

        boolean returnTypeIsString = returnTypeMirror.toString().equals("java.lang.String");
        String escapedAgentKey = agentKey != null ? agentKey.replace("\"", "\\\"") : "";

        methodBuilder.beginControlFlow("try");

        if (returnTypeIsString) {
            if (hasToolsParam) {
                methodBuilder.addStatement("return openAiApiClient.chat($S, $L, $L, $S)", safePrompt, inputParamName, toolsParamName, escapedAgentKey);
            } else {
                methodBuilder.addStatement("return openAiApiClient.chat($S, $L, $S)", safePrompt, inputParamName, escapedAgentKey);
            }
        } else {
            if (hasToolsParam) {
                methodBuilder.addStatement(
                        "return openAiApiClient.<$T>chat($S, $L, $T.class, $L, $S)",
                        returnTypeName, safePrompt, inputParamName, returnTypeName, toolsParamName, escapedAgentKey
                );
            } else {
                methodBuilder.addStatement(
                        "return openAiApiClient.<$T>chat($S, $L, $T.class, $S)",
                        returnTypeName, safePrompt, inputParamName, returnTypeName, escapedAgentKey
                );
            }
        }

        methodBuilder.nextControlFlow("catch ($T e)", Exception.class);
        methodBuilder.addStatement("throw new $T(\"AI调用执行异常\", e)", RuntimeException.class);
        methodBuilder.endControlFlow();

        classBuilder.addMethod(methodBuilder.build());
    }
}
