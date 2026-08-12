package com.yangyun.app.agent;

import com.yangyun.app.tool.Tool;
import com.yangyun.llmai.annotation.Agent;
import com.yangyun.llmai.annotation.SystemMessage;

import java.util.List;

@Agent(value = "weather", configPrefix = "llm.agents.weatherAgentAgent")
public interface WeatherAgent {

    @SystemMessage("你是天气查询助手，回答天气相关问题，简洁专业")
    String chat(String input);

    @SystemMessage("你是天气查询助手，回答天气相关问题，简洁专业")
    String chat(String input, List<Tool> tools);
}
