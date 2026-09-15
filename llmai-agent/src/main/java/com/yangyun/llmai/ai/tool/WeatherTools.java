package com.yangyun.llmai.ai.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.annotation.AgentTool;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.net.http.HttpClient;

import java.time.Duration;
import java.util.Map;

@Component("weatherTools")
public class WeatherTools {
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    @Value("${he.key}")
    private String heKey;

    public WeatherTools(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(30))
                .build();
    }


    @AgentTool(
        name = "queryWeather",
        description = "根据城市名称查询当日天气，如果出现地名重复需要询问用户是哪一个, 注意需要把中文转换成拼音，"+
        "例子：北京：beijing; 广州：guangzhou",
        schema = """
            {
              "type": "object",
              "properties": {
                "city": {
                  "type": "string",
                  "description": "城市中文名(包含城市的全名,例如北京市),函数可以获取城市一周以内的天气情况,这是拼音字段，不是中文，不能出现非法字符，例如空格"
                }
              },
              "required": ["city"]
            }
            """,
        agents = {"chatAgent"} // 直接声明绑定给哪些 Agent
    )
    public String queryWeather(String city) {
        JsonNode map = Tools.getLotAndAtr(httpClient,objectMapper,city);

        if (map == null || map.isEmpty()) {
            // 城市未匹配到地理信息，直接返回友好提示，避免 NPE
            return "没有找到城市[" + city + "]的地理信息，无法查询天气";
        }
        if(map.size()!=1){
          // JsonNode 的 asText() 对数组返回空串，必须用 toString() 才能把候选城市带给大模型
          return  "以下多个城市:" +map+"哪一个是你需要的呢？";
        }
        JsonNode first = map.path(0);
        // path() 取不到的字段返回 null，用 asText(null) 兜底，避免大模型参数异常时后端 NPE
        String latitude = first.path("latitude").asText(null);
        String longitude = first.path("longitude").asText(null);
        if (latitude == null || latitude.isBlank() || longitude == null || longitude.isBlank()) {
            return "城市[" + city + "]的地理信息缺少经纬度，无法查询天气";
        }
        return Tools.getWeatherApi(httpClient, latitude, longitude);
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