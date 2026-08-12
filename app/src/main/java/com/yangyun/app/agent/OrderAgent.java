package com.yangyun.app.agent;
import com.yangyun.app.tool.Tool;
import com.yangyun.llmai.annotation.Agent;
import com.yangyun.llmai.annotation.SystemMessage;

import java.util.List;

@Agent(value = "order", configPrefix = "llm.agents.orderAgentAgent")
public interface OrderAgent {

    @SystemMessage("你是订单查询助手，回答订单、物流相关问题，简洁专业")
    String chat(String input);

    @SystemMessage("你是订单查询助手，回答订单、物流相关问题，简洁专业")
    String chat(String input, List<Tool> tools);
}
