package com.yangyun.llmai.ai.tool.builtin;

import com.yangyun.llmai.annotation.AgentTool;
import org.springframework.stereotype.Component;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;

@Component
public class SystemTool {

    @AgentTool(
            name = "ProcessSystem",
            description = "系统命令行工具，执行本地 shell 命令并返回标准输出。" +
                    "适用于查询操作系统信息（如 uname -a）、查看当前目录（ls / pwd）、" +
                    "查看进程、磁盘、网络等本机环境。返回结果为命令的标准输出字符串。" +
                    "禁止执行会修改或破坏系统的危险命令（如 rm -rf /、mkfs、shutdown 等）。",
            schema = """
            {
              "type": "object",
              "properties": {
                "command": {
                  "type": "array",
                  "description": "命令及其参数列表，例如 [\\"ls\\", \\"-a\\"] 表示执行 ls -a。第 0 个元素必须是可执行程序名，后续元素是参数。",
                  "items": {
                    "type": "string",
                    "description": "单段命令或参数"
                  }
                }
              },
              "required": ["command"]
            }
            """,
            agents = {"systemAgent", "toolsAgent"} // 直接声明绑定给哪个 Agent
    )
     public String ProcessSystem(List<String> command) throws IOException, InterruptedException {
        if (command == null || command.isEmpty()) {
            return "错误：command 不能为空。请提供合法的 shell 命令及其参数列表。";
        }
        ProcessBuilder pb = new ProcessBuilder(command);
          // 合并错误流到输出流，方便一次读到完整上下文
        pb.redirectErrorStream(true);

        Process process = pb.start();

        String output = readStream(process.getInputStream());

        // 等待执行，带超时（5 秒足以覆盖查询类命令）
        boolean done = process.waitFor(5L, TimeUnit.SECONDS);
        if (!done) {
            process.destroy();
            return "命令执行超时（>5s），已强制终止。部分输出:\n" + output;
        }

        int exitCode = process.exitValue();
        if (exitCode != 0) {
            return "命令退出码 " + exitCode + "，输出:\n" + output;
        }
        return output;
    }
     private static String readStream(InputStream is) throws IOException {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append(System.lineSeparator());
            }
        }
        return sb.toString();
    }
}
