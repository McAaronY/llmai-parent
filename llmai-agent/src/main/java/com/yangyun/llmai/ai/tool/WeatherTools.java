package com.yangyun.llmai.ai.tool;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yangyun.llmai.annotation.AgentTool;
import lombok.extern.slf4j.Slf4j;

@Slf4j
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


    /** 【已废弃对外签名】保留单入参重载，便于旧代码/测试直接调用；对外工具方法见下面的三参重载 */
    public String queryWeather(String city) {
        return queryWeather(city, null, null);
    }

    /**
     * 天气查询主流程（大模型 functionCall 入口）：拼音 → 地理编码候选 → 消歧 → 经纬度查天气。
     *
     * @param city   城市名拼音
     * @param seq    用户从候选清单里选的编号（1 起），未选时传 null
     * @param admin1 省份/地市中文名（候选清单里的原文），未指定时传 null
     */
    @AgentTool(
        name = "queryWeather",
        description = "按城市名查询当日与未来一周天气。city 只填城市名的拼音（不带「市/县」后缀、不带空格），"
                + "例：北京→beijing、广州→guangzhou、珠海→zhuhai。"
                + "若返回值以「【需要用户选择】」开头，说明存在多个同量级的同名地点："
                + "本轮必须直接把候选清单用中文列给用户、请他回复编号，然后结束回答，"
                + "禁止用相同参数重复调用本工具（只会拿回同一份清单）；"
                + "用户选定后再用 city+seq（编号）或 city+admin1（照抄候选里的省份原文）调一次即可得到天气。"
                + "返回值以「【查询地点】」开头时表示已自动锁定城市，回答时顺便说清是哪座城市。",
        schema = """
            {
              "type": "object",
              "properties": {
                "city": {
                  "type": "string",
                  "description": "城市名拼音，不带市/县等行政后缀、不带空格。例：北京市→beijing，广州市→guangzhou"
                },
                "seq": {
                  "type": "integer",
                  "description": "上一步【需要用户选择】清单里用户挑的编号（从 1 开始）。只在用户已做过选择时传，没选则不传"
                },
                "admin1": {
                  "type": "string",
                  "description": "省份或地市名，用于排除同名地点（可选）。必须照抄候选清单里的中文原文，如「广东」，不要写拼音"
                }
              },
              "required": ["city"]
            }
            """,
        agents = {"chatAgent"} // 直接声明绑定给哪些 Agent
    )
    public String queryWeather(String city, Integer seq, String admin1) {
        if (city == null || city.isBlank()) {
            return "参数 city 不能为空，请填城市名的拼音（例如北京=beijing）";
        }
        String keyword = city.trim();
        JsonNode results = Tools.getLotAndAtr(httpClient, objectMapper, keyword);
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(results);
        if (ranked.isEmpty()) {
            // 城市未匹配到地理信息，直接返回友好提示，避免 NPE
            return "没有找到城市[" + keyword + "]的地理信息，请确认拼音拼写或换一个城市名";
        }

        GeoCandidates.Outcome outcome = GeoCandidates.decide(ranked, seq, admin1);
        if (outcome.needUserChoice()) {
            log.info("🌏 天气查询[{}]有 {} 个同级同名候选，返回编号清单让用户选择（参数 seq={}, admin1={}）",
                    keyword, outcome.choices().size(), seq, admin1);
            return GeoCandidates.askUserText(keyword, outcome.choices(), outcome.note());
        }

        GeoCandidates.Candidate picked = outcome.picked();
        String note = outcome.note() != null ? outcome.note() : GeoCandidates.autoPickNote(ranked, picked);
        log.info("🌏 天气查询[{}]锁定地点: {}（{}）候选 {} 条，seq={}, admin1={}",
                keyword, picked.describe(), picked.latitude() + "," + picked.longitude(),
                ranked.size(), seq, admin1);
        return GeoCandidates.locatedText(picked, note)
                + Tools.getWeatherApi(httpClient, picked.latitude(), picked.longitude());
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