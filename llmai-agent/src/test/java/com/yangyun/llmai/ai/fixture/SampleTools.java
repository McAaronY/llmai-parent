package com.yangyun.llmai.ai.fixture;

import com.yangyun.llmai.annotation.AgentTool;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 测试夹具：带 @AgentTool 注解的示例工具 Bean。
 * 覆盖：String 返回 / POJO 返回 / 同步标记 / 无参工具 / List 参数（双重编码场景）。
 */
public class SampleTools {

    public final AtomicInteger echoCount = new AtomicInteger();
    public volatile String lastEchoMsg;
    public volatile Thread lastSyncThread;

    @AgentTool(
            name = "echo",
            description = "原样返回消息",
            schema = """
                    {"type":"object","properties":{"msg":{"type":"string","description":"消息内容"}},"required":["msg"]}
                    """,
            agents = {"chatAgent"}
    )
    public String echo(String msg) {
        echoCount.incrementAndGet();
        lastEchoMsg = msg;
        return "ECHO: " + msg;
    }

    @AgentTool(
            name = "weatherPojo",
            description = "查询天气并返回 POJO",
            schema = """
                    {"type":"object","properties":{"city":{"type":"string"}},"required":["city"]}
                    """
    )
    public WeatherReport weather(String city) {
        return new WeatherReport(city, "晴", 25.0);
    }

    @AgentTool(
            name = "syncTask",
            description = "必须同步执行的任务",
            schema = """
                    {"type":"object","properties":{"name":{"type":"string"}}}
                    """,
            sync = true
    )
    public String syncTask(String name) {
        lastSyncThread = Thread.currentThread();
        return "SYNC-DONE: " + name;
    }

    @AgentTool(
            name = "ping",
            description = "无参全局工具"
    )
    public String ping() {
        return "PONG";
    }

    /** 大模型可能把 List 参数输出为 JSON 字符串（双重编码），验证工厂能二次反序列化 */
    public String joinList(List<String> items) {
        return String.join(",", items);
    }
}
