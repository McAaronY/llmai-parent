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


    /** 单入参重载（不做中文名比对），便于旧代码与测试直接调用 */
    public String queryWeather(String city) {
        return queryWeather(city, null, null, null);
    }

    /** 不带 cityCn 的旧签名，保留兼容 */
    public String queryWeather(String city, Integer seq, String admin1) {
        return queryWeather(city, null, seq, admin1);
    }

    /**
     * 天气查询主流程（大模型 functionCall 入口）：拼音+中文写法 → 地理编码候选 → 消歧 → 经纬度查天气。
     *
     * @param city   城市名拼音
     * @param cityCn 用户原文里的中文地名，用来在同名/近名候选里锁定写法一致的那个（关键消歧信息）
     * @param seq    用户从候选清单里选的编号（清单里括号中那个数），未选时传 null
     * @param admin1 省份/地市中文名（候选清单里的原文），未指定时传 null
     */
    @AgentTool(
        name = "queryWeather",
        description = "按城市名查询当日与未来一周天气。city 填城市名拼音（不带「市/县」后缀、不带空格），"
                + "例：北京→beijing、广州→guangzhou、信宜→xinyi；"
                + "cityCn 必须照抄用户原文里的中文地名（如「信宜」「珠海」），"
                + "它是区分同名地点最有效的依据（查信宜时中文接口还会返回新安/信义/新义等近名地方）；"
                + "漏传 cityCn 时工具会回「【请补全参数】」要求你照抄用户原文的中文地名重调一次。"
                + "若返回值以「【需要用户选择】」开头，说明存在多个写法相同、量级相当的地点："
                + "本轮必须把候选清单（含每行括号里的 seq）列给用户、请他回复编号，然后结束回答，"
                + "禁止用相同参数重复调用本工具（只会拿回同一份清单）；"
                + "用户选定后调 queryWeather(city=同一个拼音, cityCn=同一个中文地名, seq=用户回复的那个编号) 即可拿到天气。"
                + "返回值以「【查询地点】」开头时表示已自动锁定城市：必须按返回值里的【回答要求】，"
                + "在回答开头写明完整地点（省 市 + 地名，如「广东 茂名市 信宜」），"
                + "不能只复述用户输入的写法，否则用户无法确认查的是哪一处。",
        schema = """
            {
              "type": "object",
              "properties": {
                "city": {
                  "type": "string",
                  "description": "城市名拼音，不带市/县等行政后缀、不带空格。例：北京市→beijing，广州市→guangzhou"
                },
                "cityCn": {
                  "type": "string",
                  "description": "用户原文里的中文地名，照抄即可（如「信宜」「珠海」「广州」），用来区分同名/近名地点；不带市/县后缀"
                },
                "seq": {
                  "type": "integer",
                  "description": "上一步【需要用户选择】清单里用户挑的那个编号（每行括号里的 seq 值）。只在用户已做过选择时传"
                },
                "admin1": {
                  "type": "string",
                  "description": "省份或地市名，用于排除同名地点（可选）。必须照抄候选清单里的中文原文，如「广东」，不要写拼音"
                }
              },
              "required": ["city", "cityCn"]
            }
            """,
        agents = {"chatAgent"} // 直接声明绑定给哪些 Agent
    )
    public String queryWeather(String city, String cityCn, Integer seq, String admin1) {
        if (city == null || city.isBlank()) {
            return "参数 city 不能为空，请填城市名的拼音（例如北京=beijing）";
        }
        String keyword = city.trim();
        JsonNode results = Tools.getLotAndAtr(httpClient, objectMapper, keyword);
        // 用用户原文的中文写法标同名度：查「信宜」时中文接口会把「新安/信义/新义」等近名地方一起返回，
        // 只有中文写法能分出哪个才是用户说的那个
        List<GeoCandidates.Candidate> ranked = GeoCandidates.ranked(results, cityCn);
        if (ranked.isEmpty()) {
            // 城市未匹配到地理信息，直接返回友好提示，避免 NPE
            return "没有找到城市[" + keyword + "]的地理信息，请确认拼音拼写或换一个城市名";
        }

        GeoCandidates.Outcome outcome = GeoCandidates.decide(ranked, seq, admin1);

        // 唯一能区分「信宜 / 新安 / 新义」的就是用户原文的中文写法。它没传、而系统又只能靠人口硬猜时，
        // 先要一次 cityCn（同时也给出候选与 seq，模型不补参数也能直接问用户，不会卡在这里）
        boolean cnMissing = cityCn == null || cityCn.isBlank();
        if (cnMissing && seq == null && ranked.size() > 1 && !outcome.confident()) {
            log.warn("🌏 天气查询[{}]缺 cityCn：候选 {} 条且只能靠人口/级别硬猜，要求模型带上用户原文的中文地名重查",
                    keyword, ranked.size());
            return GeoCandidates.askParamText(keyword, GeoCandidates.numbered(ranked));
        }

        if (outcome.needUserChoice()) {
            log.info("🌏 天气查询[{}|{}]有 {} 个量级相当的同名候选，返回编号清单让用户选择（参数 seq={}, admin1={}）：{}",
                    keyword, cityCn, outcome.choices().size(), seq, admin1,
                    outcome.choices().stream().map(n -> n.seq() + "." + n.candidate().name()).toList());
            return GeoCandidates.askUserText(keyword, outcome.choices(), outcome.note());
        }

        GeoCandidates.Candidate picked = outcome.picked();
        log.info("🌏 天气查询[{}|{}]锁定地点: {}（{}）候选 {} 条，seq={}, admin1={}",
                keyword, cityCn, picked.describe(), picked.latitude() + "," + picked.longitude(),
                ranked.size(), seq, admin1);
        return GeoCandidates.locatedText(picked, cityCn != null ? cityCn : keyword, outcome.note())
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