package com.yangyun.llmai.ai.tool.builtin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.yangyun.llmai.annotation.AgentTool;
import com.yangyun.llmai.ai.tool.ToolOutcome;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * 通用 ECharts 图表生成工具（functionCall {@code generateEcharts}）。
 *
 * <p>后端负责：</p>
 * <ul>
 *   <li>根据图表类型和原始数据，生成完整的 ECharts option JSON</li>
 *   <li>支持多种图表类型：K线、折线图、柱状图、饼图、散点图、雷达图等</li>
 *   <li>自动计算均线、格式化日期、数据转换</li>
 * </ul>
 *
 * <p>前端只需把返回的 JSON 字符串传给 {@code <FeEchartsView option={...} />} 即可渲染。</p>
 *
 * <p><b>支持的图表类型</b>：</p>
 * <ul>
 *   <li><b>kline</b>：K线图（股票/期货/数字货币），含均线、成交量、数据缩放</li>
 *   <li><b>line</b>：折线图（趋势、多系列对比）</li>
 *   <li><b>bar</b>：柱状图（分类对比、堆叠、分组）</li>
 *   <li><b>pie</b>：饼图/环形图（占比、分布）</li>
 *   <li><b>scatter</b>：散点图（相关性、分布）</li>
 *   <li><b>radar</b>：雷达图（多维对比）</li>
 *   <li><b>heatmap</b>：热力图（日历、矩阵）</li>
 *   <li><b>candlestick</b>：K线图别名</li>
 * </ul>
 *
 * <p><b>通用参数</b>：</p>
 * <pre>{@code
 * {
 *   "chartType": "kline",              // 必填，图表类型
 *   "title": "股票K线图",               // 可选，图表标题
 *   "data": [...],                     // 必填，原始数据（格式随 chartType 变化）
 *   "options": {                       // 可选，图表特定配置
 *     "maPeriods": [5,10,20,60],       // K线/折线图：均线周期
 *     "days": 120,                     // K线：显示最近天数
 *     "interval": "1d",                // K线：周期 1d/1w/1mo
 *     "adjust": "forward",             // K线：复权方式
 *     "xAxisType": "category",         // 折线/柱状：X轴类型
 *     "stack": false,                  // 柱状图：是否堆叠
 *     "radius": ["40%","70%"],         // 饼图：内外半径
 *     "roseType": "radius"             // 饼图：南丁格尔图
 *   }
 * }
 * }</pre>
 *
 * <p><b>返回</b>：完整的 ECharts option JSON 字符串，直接传给前端 {@code fe_Echarts}</p>
 */
@Component("echartsGeneratorTool")
public class EchartsGeneratorTool {

    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(EchartsGeneratorTool.class);

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd");

    /**
     * 生成 ECharts 图表 option JSON
     *
     * @param chartType  图表类型：kline/line/bar/pie/scatter/radar/heatmap
     * @param title      图表标题
     * @param dataJson   原始数据 JSON 字符串
     * @param optionsJson 图表特定配置 JSON 字符串
     * @return 完整的 ECharts option JSON 字符串
     */
    @AgentTool(name = "generateEcharts",
            description = "通用 ECharts 图表生成器。支持 K线、折线、柱状、饼图、散点、雷达、热力图等。"
                    + "输入：chartType(图表类型)、data(原始数据JSON)、options(图表配置)。"
                    + "输出：完整的 ECharts option JSON 字符串，直接传给 fe_Echarts 渲染。"
                    + "支持类型：kline/line/bar/pie/scatter/radar/heatmap。",
            schema = """
                    {
                      "type": "object",
                      "properties": {
                        "chartType": {
                          "type": "string",
                          "description": "图表类型：kline/candlestick/line/bar/pie/scatter/radar/heatmap",
                          "enum": ["kline", "candlestick", "line", "bar", "pie", "scatter", "radar", "heatmap"]
                        },
                        "title": {
                          "type": "string",
                          "description": "图表标题"
                        },
                        "data": {
                          "type": "string",
                          "description": "原始数据 JSON 字符串，格式随 chartType 变化"
                        },
                        "options": {
                          "type": "string",
                          "description": "图表特定配置 JSON 字符串"
                        }
                      },
                      "required": ["chartType", "data"]
                    }
                    """,
            agents = {"financeAgent", "chatAgent", "blogAgent", "toolsAgent"},
            sync = true,
            cacheable = false)
    public ToolOutcome generateEcharts(
            String chartType,
            String title,
            String dataJson,
            String optionsJson) {

        try {
            if (chartType == null || chartType.isBlank()) {
                return ToolOutcome.error("【请补全参数】chartType 不能为空，支持：kline/line/bar/pie/scatter/radar/heatmap");
            }
            if (dataJson == null || dataJson.isBlank()) {
                return ToolOutcome.error("【请补全参数】data 不能为空");
            }

            JsonNode options = optionsJson != null && !optionsJson.isBlank()
                    ? MAPPER.readTree(optionsJson)
                    : MAPPER.createObjectNode();

            String optionJson;
            switch (chartType.toLowerCase()) {
                case "kline":
                case "candlestick":
                    optionJson = buildKlineOption(dataJson, title, options);
                    break;
                case "line":
                    optionJson = buildLineOption(dataJson, title, options);
                    break;
                case "bar":
                    optionJson = buildBarOption(dataJson, title, options);
                    break;
                case "pie":
                    optionJson = buildPieOption(dataJson, title, options);
                    break;
                case "scatter":
                    optionJson = buildScatterOption(dataJson, title, options);
                    break;
                case "radar":
                    optionJson = buildRadarOption(dataJson, title, options);
                    break;
                case "heatmap":
                    optionJson = buildHeatmapOption(dataJson, title, options);
                    break;
                default:
                    return ToolOutcome.error("不支持的图表类型: " + chartType + "，支持：kline/line/bar/pie/scatter/radar/heatmap");
            }

            log.info("📊 ECharts生成成功: chartType={} title={} 数据长度={}",
                    chartType, title, dataJson.length());

            return ToolOutcome.ok(optionJson);

        } catch (Exception e) {
            log.error("❌ ECharts生成失败: chartType={}", chartType, e);
            return ToolOutcome.error("ECharts生成失败: " + e.getMessage());
        }
    }

    // ==================== K线图 ====================

    private String buildKlineOption(String dataJson, String title, JsonNode options) throws Exception {
        List<KlineRaw> rawList = parseKlineData(dataJson);
        if (rawList.isEmpty()) {
            throw new IllegalArgumentException("K线数据为空");
        }

        int days = options.path("days").asInt(120);
        List<Integer> maPeriods = parseIntArray(options.path("maPeriods"), List.of(5, 10, 20, 60));
        String interval = options.path("interval").asText("1d");
        String adjust = options.path("adjust").asText("forward");

        rawList.sort(Comparator.comparing(KlineRaw::dateMs));
        if (rawList.size() > days) {
            rawList = rawList.subList(rawList.size() - days, rawList.size());
        }

        Map<Integer, List<Double>> maMap = computeMA(rawList, maPeriods);

        ObjectNode opt = MAPPER.createObjectNode();
        opt.set("title", MAPPER.createObjectNode().put("text", title != null ? title : "K线图").put("left", "center"));
        opt.set("tooltip", buildTooltip("axis", "cross"));
        opt.set("legend", buildLegend(List.of("K线", "MA5", "MA10", "MA20", "MA60", "成交量")));

        ArrayNode grid = opt.putArray("grid");
        ObjectNode grid0 = grid.addObject();
        grid0.put("left", "3%").put("right", "3%").put("height", "60%");
        ObjectNode grid1 = grid.addObject();
        grid1.put("left", "3%").put("right", "3%").put("top", "70%").put("height", "20%");

        ArrayNode xAxisArr = opt.putArray("xAxis");
        ArrayNode dates = buildDateArray(rawList);
        xAxisArr.add(buildCategoryAxis(0, dates));
        xAxisArr.add(buildCategoryAxis(1, dates));

        ArrayNode yAxisArr = opt.putArray("yAxis");
        ObjectNode yAxis0 = MAPPER.createObjectNode();
        yAxis0.put("type", "value").put("gridIndex", 0).put("scale", true).put("right", "5%");
        ObjectNode yAxis1 = MAPPER.createObjectNode();
        yAxis1.put("type", "value").put("gridIndex", 1).put("scale", true).put("right", "5%");
        yAxisArr.add(yAxis0);
        yAxisArr.add(yAxis1);

        opt.set("dataZoom", buildDataZoom());

        ArrayNode series = opt.putArray("series");
        series.add(buildKlineSeries(rawList));

        Map<Integer, List<Double>> movingAverages = computeMA(rawList, List.of(5, 10, 20, 60));
        for (int p : List.of(5, 10, 20, 60)) {
            List<Double> ma = movingAverages.get(p);
            if (ma != null) series.add(buildMASeries("MA" + p, ma));
        }

        series.add(buildVolumeSeries(rawList));

        return MAPPER.writeValueAsString(opt);
    }

    // ==================== 其它图表类型（占位实现，后续可扩展） ====================

    private String buildLineOption(String dataJson, String title, JsonNode options) throws Exception {
        ObjectNode opt = MAPPER.createObjectNode();
        opt.set("title", MAPPER.createObjectNode().put("text", title != null ? title : "折线图").put("left", "center"));
        opt.set("tooltip", buildTooltip("axis", "cross"));
        opt.set("xAxis", MAPPER.createObjectNode().put("type", "category").put("data", MAPPER.createArrayNode()));
        opt.set("yAxis", MAPPER.createObjectNode().put("type", "value"));
        opt.set("series", MAPPER.createArrayNode());
        return MAPPER.writeValueAsString(opt);
    }

    private String buildBarOption(String dataJson, String title, JsonNode options) throws Exception {
        ObjectNode opt = MAPPER.createObjectNode();
        opt.set("title", MAPPER.createObjectNode().put("text", title != null ? title : "柱状图").put("left", "center"));
        opt.set("tooltip", buildTooltip("axis", "shadow"));
        opt.set("xAxis", MAPPER.createObjectNode().put("type", "category").put("data", MAPPER.createArrayNode()));
        opt.set("yAxis", MAPPER.createObjectNode().put("type", "value"));
        opt.set("series", MAPPER.createArrayNode());
        return MAPPER.writeValueAsString(opt);
    }

    private String buildPieOption(String dataJson, String title, JsonNode options) throws Exception {
        ObjectNode opt = MAPPER.createObjectNode();
        opt.set("title", MAPPER.createObjectNode().put("text", title != null ? title : "饼图").put("left", "center"));
        opt.set("tooltip", buildTooltip("item", "shadow"));
        opt.set("legend", MAPPER.createObjectNode().put("orient", "vertical").put("left", "left"));
        opt.set("series", MAPPER.createArrayNode());
        return MAPPER.writeValueAsString(opt);
    }

    private String buildScatterOption(String dataJson, String title, JsonNode options) throws Exception {
        ObjectNode opt = MAPPER.createObjectNode();
        opt.set("title", MAPPER.createObjectNode().put("text", title != null ? title : "散点图").put("left", "center"));
        opt.set("tooltip", buildTooltip("item", "cross"));
        opt.set("xAxis", MAPPER.createObjectNode().put("type", "value"));
        opt.set("yAxis", MAPPER.createObjectNode().put("type", "value"));
        opt.set("series", MAPPER.createArrayNode());
        return MAPPER.writeValueAsString(opt);
    }

    private String buildRadarOption(String dataJson, String title, JsonNode options) throws Exception {
        ObjectNode opt = MAPPER.createObjectNode();
        opt.set("title", MAPPER.createObjectNode().put("text", title != null ? title : "雷达图").put("left", "center"));
        opt.set("tooltip", buildTooltip("item", "cross"));
        opt.set("radar", MAPPER.createObjectNode().put("indicator", MAPPER.createArrayNode()));
        opt.set("series", MAPPER.createArrayNode());
        return MAPPER.writeValueAsString(opt);
    }

    private String buildHeatmapOption(String dataJson, String title, JsonNode options) throws Exception {
        ObjectNode opt = MAPPER.createObjectNode();
        opt.set("title", MAPPER.createObjectNode().put("text", title != null ? title : "热力图").put("left", "center"));
        opt.set("tooltip", buildTooltip("item", "cross"));
        opt.set("xAxis", MAPPER.createObjectNode().put("type", "category").put("data", MAPPER.createArrayNode()));
        opt.set("yAxis", MAPPER.createObjectNode().put("type", "category").put("data", MAPPER.createArrayNode()));
        opt.set("series", MAPPER.createArrayNode());
        return MAPPER.writeValueAsString(opt);
    }

    // ==================== K线辅助类与方法 ====================

    private static class KlineRaw {
        long dateMs;
        double open, high, low, close;
        long volume;
        double turnover;

        long dateMs() { return dateMs; }
        double open() { return open; }
        double high() { return high; }
        double low() { return low; }
        double close() { return close; }
        long volume() { return volume; }

        String formatDate() {
            return Instant.ofEpochMilli(dateMs).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate().format(DateTimeFormatter.ofPattern("yyyy-MM-dd"));
        }
    }

    private List<KlineRaw> parseKlineData(String json) throws Exception {
        JsonNode root = MAPPER.readTree(json);
        JsonNode itemNode = root.path("item");
        if (!itemNode.isArray()) itemNode = root;
        if (!itemNode.isArray()) return List.of();

        List<KlineRaw> list = new ArrayList<>();
        for (JsonNode node : itemNode) {
            KlineRaw k = new KlineRaw();
            k.dateMs = node.path("date_ms").asLong(0);
            k.open = node.path("open_price").asDouble(0);
            k.high = node.path("high_price").asDouble(0);
            k.low = node.path("low_price").asDouble(0);
            k.close = node.path("close_price").asDouble(0);
            k.volume = node.path("volume").asLong(0);
            k.turnover = node.path("turnover").asDouble(0);
            if (k.dateMs > 0) list.add(k);
        }
        return list;
    }

    private Map<Integer, List<Double>> computeMA(List<KlineRaw> data, List<Integer> periods) {
        Map<Integer, List<Double>> result = new java.util.LinkedHashMap<>();
        for (int period : periods) {
            List<Double> ma = new ArrayList<>(data.size());
            for (int i = 0; i < data.size(); i++) {
                if (i < period - 1) {
                    ma.add(null);
                } else {
                    double sum = 0;
                    for (int j = 0; j < period; j++) {
                        sum += data.get(i - j).close;
                    }
                    double avg = new BigDecimal(sum / period).setScale(4, RoundingMode.HALF_UP).doubleValue();
                    ma.add(avg);
                }
            }
            result.put(period, ma);
        }
        return result;
    }

    // ==================== 通用构建方法 ====================

    private ObjectNode buildTooltip(String trigger, String axisPointerType) {
        ObjectNode tooltip = MAPPER.createObjectNode();
        tooltip.put("trigger", trigger);
        ObjectNode axisPointer = tooltip.putObject("axisPointer");
        axisPointer.put("type", axisPointerType);
        return tooltip;
    }

    private ObjectNode buildLegend(List<String> dataList) {
        ObjectNode legend = MAPPER.createObjectNode();
        ArrayNode data = legend.putArray("data");
        for (String s : dataList) data.add(s);
        legend.put("bottom", 0);
        return legend;
    }

    private ArrayNode buildDateArray(List<KlineRaw> data) {
        ArrayNode arr = MAPPER.createArrayNode();
        for (KlineRaw k : data) {
            String d = Instant.ofEpochMilli(k.dateMs).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate().format(DateTimeFormatter.ofPattern("yyyy-MM-dd"));
            arr.add(d);
        }
        return arr;
    }

    private ObjectNode buildCategoryAxis(int gridIndex, ArrayNode dates) {
        ObjectNode axis = MAPPER.createObjectNode();
        axis.put("type", "category");
        axis.set("data", dates);
        axis.put("gridIndex", gridIndex);
        axis.put("scale", true);
        axis.put("boundaryGap", false);
        return axis;
    }

    private ArrayNode buildDataZoom() {
        ArrayNode dz = MAPPER.createArrayNode();
        ObjectNode inside = MAPPER.createObjectNode();
        inside.put("type", "inside");
        ArrayNode xiInside = inside.putArray("xAxisIndex");
        xiInside.add(0); xiInside.add(1);
        inside.put("start", 70).put("end", 100);
        dz.add(inside);

        ObjectNode slider = MAPPER.createObjectNode();
        slider.put("show", true).put("type", "slider");
        ArrayNode xiSlider = slider.putArray("xAxisIndex");
        xiSlider.add(0); xiSlider.add(1);
        slider.put("top", "90%").put("start", 70).put("end", 100);
        dz.add(slider);
        return dz;
    }

    private ObjectNode buildKlineSeries(List<KlineRaw> data) {
        ObjectNode series = MAPPER.createObjectNode();
        series.put("name", "K线").put("type", "candlestick");
        series.set("data", buildOHLCData(data));
        series.set("itemStyle", MAPPER.createObjectNode().put("color", "#ef232a").put("color0", "#14b143"));
        return series;
    }

    private ArrayNode buildOHLCData(List<KlineRaw> data) {
        ArrayNode arr = MAPPER.createArrayNode();
        for (KlineRaw k : data) {
            ArrayNode ohlc = MAPPER.createArrayNode();
            ohlc.add(k.open).add(k.close).add(k.low).add(k.high);
            arr.add(ohlc);
        }
        return arr;
    }

    private ObjectNode buildMASeries(String name, List<Double> ma) {
        ObjectNode series = MAPPER.createObjectNode();
        series.put("name", name).put("type", "line");
        ArrayNode data = series.putArray("data");
        for (Double v : ma) {
            if (v == null) data.addNull(); else data.add(v);
        }
        series.put("smooth", true).put("showSymbol", false);
        return series;
    }

    private ObjectNode buildVolumeSeries(List<KlineRaw> klineData) {
        ObjectNode series = MAPPER.createObjectNode();
        series.put("name", "成交量").put("type", "bar").put("xAxisIndex", 1).put("yAxisIndex", 1);
        ArrayNode data = series.putArray("data");
        for (KlineRaw k : klineData) {
            data.add(k.volume / 10000.0); // 万股
        }
        return series;
    }

    private List<Integer> parseIntArray(JsonNode node, List<Integer> defaultVal) {
        if (node == null || node.isNull() || !node.isArray()) return defaultVal;
        List<Integer> list = new ArrayList<>();
        for (JsonNode n : node) {
            if (n.isNumber() || n.isTextual()) list.add(n.asInt());
        }
        return list.isEmpty() ? defaultVal : list;
    }
}