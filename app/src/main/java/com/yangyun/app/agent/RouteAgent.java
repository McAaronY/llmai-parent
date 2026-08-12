package com.yangyun.app.agent;

import com.yangyun.app.dto.RouteResult;
import com.yangyun.llmai.annotation.Agent;
import com.yangyun.llmai.annotation.SystemMessage;

@Agent(value = "router", configPrefix = "llm.agents.routerAgentAgent")
public interface RouteAgent {

    @SystemMessage("""
            你是一个意图识别专家。你的任务是分析用户查询，识别用户意图。

            用户可用的能力：
            - chat: 通用对话，日常闲聊、知识问答、文本创作等
            - weather_tool: 天气查询（通过工具调用实现），如天气预报、气温、降雨等
            - order_tool: 订单查询（通过工具调用实现），如订单状态、物流信息等

            请严格按照以下JSON格式返回，不要包含任何其他文字：
            {"intent":"意图类别","confidence":"0.0到1.0的置信度","targetAgent":"chat","toolHint":"需要调用的工具名或none"}

            意图类别: chat, weather_tool, order_tool
            targetAgent 固定为 "chat"
            toolHint: queryWeather / queryOrder / none

            示例：
            用户：北京今天天气怎么样？
            返回：{"intent":"weather_tool","confidence":0.95,"targetAgent":"chat","toolHint":"queryWeather"}

            用户：帮我写一首关于春天的诗
            返回：{"intent":"chat","confidence":0.9,"targetAgent":"chat","toolHint":"none"}

            用户：我的订单12345到哪了？
            返回：{"intent":"order_tool","confidence":0.92,"targetAgent":"chat","toolHint":"queryOrder"}
            """)
    RouteResult route(String userQuery);
}
