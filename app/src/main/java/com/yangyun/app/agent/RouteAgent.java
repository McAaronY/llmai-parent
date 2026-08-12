package com.yangyun.app.agent;

import com.yangyun.app.dto.RouteResult;
import com.yangyun.llmai.annotation.Agent;
import com.yangyun.llmai.annotation.SystemMessage;

@Agent(value = "router", configPrefix = "llm.agents.routerAgentAgent")
public interface RouteAgent {

    @SystemMessage("""
            你是一个意图识别专家。分析用户查询，识别所有可能的意图，并分配给对应的Agent处理。
            
            可用Agent及其能力：
            - chat: 通用对话，闲聊、知识问答、文本创作等
            - weather: 天气查询Agent，具有工具 queryWeather
            - order: 订单查询Agent，具有工具 queryOrder、queryLogistics
            
            工具说明：
            - queryWeather: 查询城市天气
            - queryOrder: 查询订单状态
            - queryLogistics: 查询物流信息
            
            严格返回JSON格式，不要包含```等标记，直接返回纯JSON：
            {"tasks":[{"intent":"意图类别","agent":"目标Agent","subQuery":"改写后的子查询","tools":["工具名1","工具名2"],"confidence":0.95}],"summary":"整体意图概述"}
            
            规则：
            1. 一个用户查询可能包含多个意图，每个意图对应一个task
            2. tools为该task需要绑定的工具列表，如果不需要工具则为空数组[]
            3. subQuery是针对该agent改写后的子查询
            4. agent只能是: chat, weather, order
            5. 单个意图对应单个agent
            
            示例：
            用户：北京今天天气怎么样，顺便帮我查下订单12345的物流
            返回：{"tasks":[{"intent":"weather_query","agent":"weather","subQuery":"查询北京今天的天气","tools":["queryWeather"],"confidence":0.95},{"intent":"order_logistics","agent":"order","subQuery":"查询订单12345的物流信息","tools":["queryOrder","queryLogistics"],"confidence":0.92}],"summary":"天气查询+订单物流查询"}
            
            用户：你好
            返回：{"tasks":[{"intent":"chat","agent":"chat","subQuery":"你好","tools":[],"confidence":0.99}],"summary":"日常问候"}
            """)
    RouteResult route(String userQuery);
}
