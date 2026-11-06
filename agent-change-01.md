### Agent 重新调整方案

1. routeAgent和chatAgent进行合并
   - chatAgent 会同时做两件事，判断用户的意图能否通过chatAgent自身进行处理，如果不行，需要到什么Agent进行辅助 <br>
   一个简单的例子：<br>
   用户：你好， chatAssisnt : 直接回答 <br>
   用户： 今天天气怎么样,股市今天怎么样，我需要一个中国古代的图片 chatAssisnt: 会返回 imageAgent 和 financeAgent 共同处理 <br>

最后返回agent的格式如下

```json
 {
  "subAgent": [
    {
      "confidence": 0.95,
      "targetAgent": "chatAgent",
      "toolHint": "none",
      "message": "",
      "subAgent":[],
      "calls": [
        {
          "result": {
            "text": "",
            "model": "YYL 模型",
            "usage": {
              "promptTokens": 1298,
              "completionTokens": 412,
              "totalTokens": 1710,
              "cachedTokens": null
            },
            "pendingToolCalls": [],
            "pauseState": null,
            "sessionId": null,
            "paused": false
          }
        }
      ]
    }
  ],
  ## 是最后的结果
  "answer": "**广东 珠海市**今日天气如下：\n\n**当前实况**（6:30）\n- 温度：23.4°C，体感 25.1°C\n- 天气：多云，云量 77%\n- 湿度：81%\n- 风力：东南风 14.9 km/h，阵风 28.4 km/h\n- 气压：1019.7 hPa\n- 降水：无\n\n**今日预报**（10月28日）\n- 气温：22.8°C ~ 28.5°C\n- 天气：轻微毛毛雨，预计降水量 1.9mm\n- 紫外线：中等（最高 6.6）\n\n**未来几天趋势**\n- 10/29（周三）：多云，24~29°C，无雨\n- 10/30（周四）：多云，22.5~30.2°C，无雨\n- 10/31（周五）：晴，23.1~29.3°C，无雨\n- 11/01（周六）：有雨，24.2~28.6°C，降水约 3.9mm\n- 11/02（周日）：多云，24.3~30.7°C，无雨\n\n总体来说今天早晚偏凉，中午升温明显，出门可以带把伞备用～",
  "model": "YYL 模型",
  "usage": {
    "promptTokens": 9310,
    "completionTokens": 1576,
    "totalTokens": 10886,
    "cachedTokens": null
  },
  "calls": [
    {
      "result": {
        "text": "",
        "model": "YYL 模型",
        "usage": {
          "promptTokens": 1298,
          "completionTokens": 412,
          "totalTokens": 1710,
          "cachedTokens": null
        },
        "pendingToolCalls": [],
        "pauseState": null,
        "sessionId": null,
        "paused": false
      }
    }
  ],
  "pendingToolCalls": [],
  "sessionId": null,
  "memorySessionId": "user-1-default"
}
```
2. llmai-agent修改如下
```txt
   用户提问： 查一下珠海市和中山的天气，已经知乎和微博的热点新闻以及 github和hack，  获取一个宇树科技的这个月的日k线图
   assistant: [
   {"intent: "查询一下珠海市和中山的天气"，“target":"toolsAgent","confident":0.95,"toolHint":"查询一下珠海市和中山的天气"},
   {"intent: "查询知乎和微博以及 github和hack的热点新闻"，“target":"toolsAgent","confident":0.95,"toolHint":"查询知乎和微博以及 github和hack的热点新闻"},
   {"intent: "查询宇树科技的这个月的日k线图"，“target":"finaceAgent","confident":0.95,"toolHint":"查询宇树科技的这个月的日k线图"},
   ]
```
流程图下如下：
```mermaid
   graph TB;
   A[用户提问]-->A1[LLM]
   A1-->B1[funCallAgent]
   B1-->|分发|C1[toolAgent]
   B1-->|分发|D1[financeAgent]
   B1-->|分发|E1[chatAgent]
   D1-->|结合|E1[chatAgent]
   C1-->|结合|E1[chatAgent]
   C1-->|执行|F1[funtionCall]
   D1-->|执行|F1
   E1-->E2[输出给用户]
   
```
   
3. 问题
  1. 任务拆分的过细 "知乎和微博的热点新闻以及 github和hack" 这个问题拆分车工 4 次toolsAgent 请求合理，本来只需要一次及可以的，增加LLM的请求压力