package com.yangyun.app.agent;

import com.yangyun.app.tool.Tool;
import com.yangyun.llmai.annotation.Agent;
import com.yangyun.llmai.annotation.SystemMessage;

import java.util.List;

@Agent(value = "chat", configPrefix = "llm.agents.chatAgentAgent")
public interface ChatAgent {
    @SystemMessage("你是智能助手，简洁回答问题")
    String chat(String input);

    @SystemMessage("你是智能助手，简洁回答问题")
    String chat(String input, List<Tool> tools);
}
