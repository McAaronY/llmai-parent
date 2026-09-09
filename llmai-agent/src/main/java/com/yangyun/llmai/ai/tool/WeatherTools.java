package com.yangyun.llmai.ai.tool;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.annotation.AgentTool;
import org.springframework.stereotype.Component;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

@Component("weatherTools")
public class WeatherTools {
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public WeatherTools(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(30))
                .build();
    }


    @AgentTool(
        name = "queryWeather",
        description = "根据城市名称查询当日天气",
        schema = """
            {
              "type": "object",
              "properties": {
                "city": {
                  "type": "string",
                  "description": "城市中文名(包含城市的全名,例如北京市),只能函数可以获取城市一周以内的天气情况"
                }
              },
              "required": ["city"]
            }
            """,
        agents = {"chatAgent"} // 直接声明绑定给哪些 Agent
    )
    public String queryWeather(String city) {
        Map<String,String> map = Tools.getLotAndAtr(httpClient,objectMapper,city);

        if (map == null || map.isEmpty()) {
            // 城市未匹配到地理信息，直接返回友好提示，避免 NPE
            return "没有找到城市[" + city + "]的地理信息，无法查询天气";
        }
        return Tools.getWeatherApi(httpClient,map.get("latitude"),map.get("longitude"));
    }

    @AgentTool(
            name = "dayNews",
            description = "根据用户输入的内容获取相关的新闻",
            schema = """
            {
              "type": "object",
              "properties": {
                "category": {
                  "type": "string",
                  "description": "新闻的分类,例如: baidu,bilibili-hot-search,chongbuluo-hot,cls-hot,coolapk,douban,douyin,freebuf,github-trending-today,hackernews,hupu,ifeng,iqiyi-hot-ranklist,juejin,nowcoder,producthunt,qqvideo-tv-hotsearch,sspai,steam,tencent-hot,thepaper,tieba,toutiao,wallstreetcn-hot,weibo,xueqiu-hotstock,zhihu"
                },
                "content": {
                  "type": "string",
                  "description": "分类的相关内容"
                }
              },
              "required": ["category"]
            }
            """,
            agents = {"chatAgent"} // 直接声明绑定给哪些 Agent
    )
    public String dayNews(String category,String content) {
        return Tools.getNew(httpClient,category);
    }



}